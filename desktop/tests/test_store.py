import json

import pytest

import demo
from runnerapp import ai, off, views
from runnerapp.core import nutrition, run
from runnerapp.core.util import add_days
from runnerapp.db import uid
from runnerapp.store import Store, monday, today


@pytest.fixture(scope="module")
def full(tmp_path_factory):
    from runnerapp.db import Database
    st = Store(Database(f"sqlite:///{tmp_path_factory.mktemp('d') / 't.db'}"))
    st.ids = demo.everything(st)
    return st


def pages(st):
    s = st.snapshot()
    rep = st.period_report("WEEK", today())
    assert rep["metrics"]["runs"] >= 1
    yield from (("home", views.home(st)), ("trends", views.trends(st)), ("heatmap", views.heatmap(st)), ("food_stats", views.food_stats(st)), ("run", views.run_page(st, st.ids[-1])), ("compare", views.compare(st, st.ids[-1], None)),
                ("report", views.report_page(st, uid("report", f"WEEK:{today()}"))), ("workout", views.workout_page(st, s.sessions[0]["id"])), ("exercise", views.exercise_page(st, next(iter(s.sets.values()))[0]["exercise_id"])))
    for t, _ in views.TABS:
        yield f"coach_{t}", views.coach_page(st, t)


def test_minden_nezet_elkeszul(full):
    for name, cards in pages(full):
        assert cards, name
        text = json.dumps(cards, ensure_ascii=False, allow_nan=False)
        assert "None" not in text and "nan" not in text.lower().replace("banán", ""), name


def test_ures_adatbazis(db):
    st = Store(db)
    for f in (views.home, views.trends, views.heatmap, views.food_stats, lambda s: views.coach_page(s, "overview"), lambda s: views.compare(s, "x", None), lambda s: views.run_page(s, "x")):
        assert f(st)
    demo.onboard(st)
    for t, _ in views.TABS:
        assert views.coach_page(st, t)


def test_futas_feldolgozasa(full):
    r = full.db.get("runs", full.ids[-1])
    assert abs(r["distance_m"] - 8300) < 100 and r["avg_hr"] > 130
    assert len(full.db.rows("run_splits", run_id=r["id"])) == 9
    assert {x["id"] for x in full.same_route(r)} == {full.ids[2], full.ids[5]}


def test_heti_terv_megtartja_a_szerkesztettet(full):
    nxt = add_days(monday(), 7)
    full.set_plan_day(add_days(nxt, 2), "REST")
    full.generate_week(nxt)
    w = full.week(nxt)
    assert len(w) == 7 and w[2]["type"] == "REST" and w[2]["edited"] == 1
    assert any(d["type"] == "RUN" and json.loads(d["run_plan"])["distance_km"] > 0 for d in w)
    assert any(d["type"] == "WORKOUT" and full.db.get("workout_templates", d["template_id"]) for d in w)


def test_gpx_import_export(db):
    st = Store(db)
    demo.onboard(st)
    rid = demo.runs(st, 1)[0]
    xml = st.export_gpx(rid)
    with pytest.raises(ValueError):
        st.import_track(xml)
    st.delete_run(rid)
    assert not st.points(rid)
    new = st.import_track(xml)
    assert abs(st.db.get("runs", new)["distance_m"] - 5200) < 60


def test_menu_es_bevasarlolista(full):
    ds = [add_days(today(), i) for i in range(3)]
    assert full.generate_menu(ds, 5) == 3
    foods = {f["id"]: f for f in full.db.rows("foods")}
    g = full.snapshot().goal
    for d in ds:
        t = nutrition.total([{"food": foods[m["food_id"]], "grams": m["grams"]} for m in full.db.rows("planned_meals", date=d)])
        assert abs(t["protein"] - g["protein_g"]) <= 0.051 * g["protein_g"] and abs(t["kcal"] - full.kcal_target(d)) <= 0.051 * full.kcal_target(d)
    assert len(full.shopping(today())) > 10


def test_ai_csak_osszesitett_adat(full):
    p = full.points(full.ids[-1])[50]
    for c in (ai.overview(full), ai.report_context(full.db.rows("coach_reports", ref_id=full.ids[-1])[0])):
        t = json.dumps(ai.messages(c, [("user", "?")]))
        assert '\\"lat' not in t and '\\"lon' not in t and str(p["lat"])[:6] not in t


def test_ai_hivas():
    class Block:
        type, text = "text", "Szia"

    class Client:
        def __init__(self, stop):
            self.beta = self.messages = self
            self.stop = stop

        def create(self, **kw):
            self.kw = kw
            return type("R", (), {"content": [Block()], "stop_reason": self.stop})
    c = Client("end_turn")
    assert ai.ask({"ai_model": "m"}, {"a": 1}, [("user", "x")], c) == "Szia"
    assert "temperature" not in c.kw and c.kw["messages"][0]["content"].startswith("Adatok:")
    with pytest.raises(ai.AiError):
        ai.ask({"ai_model": "m"}, {}, [("user", "x")], Client("refusal"))


def test_open_food_facts():
    f = off.parse({"code": "599", "product_name": "Skyr", "brands": "Milbona, Lidl", "nutriments": {"energy-kcal_100g": 62, "proteins_100g": "11.0"}, "serving_quantity": "150"})
    assert f["name"] == "Skyr (Milbona)" and f["protein_100g"] == 11 and f["default_portion_g"] == 150
    assert off.parse({"product_name": "X", "nutriments": {}}) is None
    assert run.unpack(run.pack([{"t": 0.0, "lat": 1.0, "lon": 2.0}]))[0]["lat"] == 1.0
