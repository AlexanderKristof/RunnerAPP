"""Bemondott edzés a gépen: vázlat, javítás, mentés, és mennyi időt vesz el az edzés öltözéssel együtt."""
import array
import queue
import time

import pytest

import demo
from runnerapp import ear, views, worklog
from runnerapp.core.util import add_days
from runnerapp.db import Database, uid
from runnerapp.store import Store, parse_time, today


@pytest.fixture
def st(tmp_path):
    s = Store(Database(f"sqlite:///{tmp_path / 't.db'}"))
    demo.onboard(s)
    for d in s.db.rows("plan_days"):
        s.db.put("plan_days", {"id": d["id"], "deleted": 1})
    return s


def tpl(st):
    return next(t["id"] for t in st.db.rows("workout_templates") if t["name"] == "Otthoni teljes test A")


def test_terv_szerint(st):
    d, r = worklog.hear(st, "megvolt az edzés")
    assert d is None and "nincs edzés a tervben" in r
    st.set_plan_day(today(), "WORKOUT", tpl(st), None)
    d, r = worklog.hear(st, "Megcsináltam a mai edzést, 40 perc volt")
    assert r is None and d["minutes"] == 40 and "a terv szerinti számokkal" in worklog.reply(d) and not st.db.rows("workout_sets")
    d, _ = worklog.hear(st, "fekvőtámasz 3x15 volt", d)
    assert "Fekvőtámasz: 3 sorozat, 15 ismétlés" in worklog.lines(d)
    assert worklog.save(st, d) == "Beírtam. Szép munka!"
    x = st.db.rows("workout_sessions")[0]
    assert (parse_time(x["end_time"]) - parse_time(x["start_time"])).total_seconds() == 2400 and x["note"] == worklog.SAID
    assert st.db.get("plan_days", uid("plan_day", today()))["status"] == "done" and st.workout_report(x["id"])["findings"] and views.workout_page(st, x["id"])
    assert "már be van írva" in worklog.hear(st, "megvolt az edzés")[1]
    assert "egy edzésed átlagosan 40 perc" in worklog.typical(st)


def test_gyakorlatok_egy_edzesbe(st):
    for t in ("guggolás négyszer tíz 20 kilóval és zumba 3x12", "plank 3x45 másodperc", "tegnap húsz fekvőtámasz"):
        d, _ = worklog.hear(st, t)
        worklog.reply(d)
        worklog.save(st, d)
    xs = st.db.rows("workout_sessions", "date")
    assert [x["date"] for x in xs] == [add_days(today(), -1), today()] and [len(st.db.rows("workout_sets", session_id=x["id"])) for x in xs] == [1, 7]
    assert st.workout_report(xs[1]["id"])
    # a telefonon épp futó edzéshez hozzáírja, és nem zárja le
    st.db.put("workout_sessions", {"id": "most", "date": today(), "template_id": None, "start_time": xs[1]["start_time"], "end_time": None, "note": ""})
    assert "folyamatban" in worklog.save(st, worklog.hear(st, "plank két perc")[0]) and len(st.db.rows("workout_sets", session_id="most")) == 1
    assert worklog.hear(st, "hogy haladok a futással?") == (None, None)


def test_idoigeny(st):
    assert worklog.need(st, None) is None
    st.set_plan_day(today(), "WORKOUT", tpl(st), None)
    p = st.db.get("plan_days", uid("plan_day", today()))
    n = worklog.need(st, p)
    assert not n["measured"] and n["low"] == n["train"] + 15 and n["high"] == n["train"] + 25
    assert f"öltözéssel együtt {n['low']}–{n['high']} perc" in str(views.home(st))
    assert "öltözéssel együtt" in worklog.answer(st, "mennyi ideig tart az edzés?") and worklog.answer(st, "mi a mai edzés?").startswith("Ma: Otthoni")
    assert worklog.answer(st, "hogy haladok?") is None and "telefonnak" in worklog.answer(st, "ettem két tojást")


def test_figyelo(tmp_path, monkeypatch):
    """A szó után a beszélgetés idejére elengedi a mikrofont, utána újra figyel."""
    monkeypatch.setenv("RUNNERAPP_DATA", str(tmp_path))
    opened, hits = [], []

    def mic():
        q = queue.Queue()
        for v in (0, 1, 0):
            q.put(array.array("h", [v] * 10).tobytes())
        opened.append(1)
        return q, lambda: opened.append(-1)
    w = ear.Wake(lambda: hits.append(1), mic, lambda: lambda x: x[0] == 1)
    w.get = lambda: None

    def until(f):
        end = time.monotonic() + 5
        while not f() and time.monotonic() < end:
            time.sleep(0.01)
        assert f()
    w.start()
    until(lambda: w.state == "talk")
    assert hits == [1] and sum(opened) == 0
    w.hold.clear()
    until(lambda: len(hits) == 2)
    w.stop()
    until(lambda: w.state == "off")
    assert sum(opened) == 0
    bad = ear.Wake(lambda: None, lambda: (_ for _ in ()).throw(ear.Deaf("nincs mikrofon")), lambda: None)
    bad.get = lambda: None
    bad.start()
    until(lambda: bad.state == "error")
    assert bad.error == "nincs mikrofon"
