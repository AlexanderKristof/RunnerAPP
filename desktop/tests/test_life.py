"""1.1.0: Excel-terv, szünetek, kérdések, cipők, időjárás, mentés és a részletes adatok törlése."""
import datetime as dt
import io
import json
import sqlite3
import zipfile
from xml.sax.saxutils import escape

import demo
import pytest
from runnerapp import backup, views, weather
from runnerapp.core import planfile
from runnerapp.core.util import add_days
from runnerapp.store import Store, js, local_date, monday, today

HEAD = ["Dátum", "Nap", "Edzés", "Részletek", "Reggeli", "Ebéd", "Vacsora", "kcal", "Edzés kész? (x)", "Lépésszám", "Reggeli súly (kg)", "Közérzet / puffadás (1–5)", "Megjegyzés"]


def xlsx(sheets) -> bytes:
    """Kis munkafüzet: közös szövegtár, beágyazott szöveg és szám is van benne, ahogy az Excel és más programok írják."""
    out, shared = io.BytesIO(), []

    def cell(r, c, v):
        ref = f"{chr(65 + c)}{r}"
        if isinstance(v, (int, float)):
            return f'<c r="{ref}"><v>{v}</v></c>'
        if c % 2:
            return f'<c r="{ref}" t="inlineStr"><is><t>{escape(v)}</t></is></c>'
        shared.append(v)
        return f'<c r="{ref}" t="s"><v>{len(shared) - 1}</v></c>'
    ns = 'xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"'
    with zipfile.ZipFile(out, "w") as z:
        for n, (_, rows) in enumerate(sheets, 1):
            z.writestr(f"xl/worksheets/sheet{n}.xml", f"<worksheet {ns}><sheetData>" + "".join(f'<row r="{i}">' + "".join(cell(i, c, v) for c, v in enumerate(r) if v != "") + "</row>" for i, r in enumerate(rows, 1)) + "</sheetData></worksheet>")
        z.writestr("xl/sharedStrings.xml", f"<sst {ns}>" + "".join(f"<si><t>{escape(x)}</t></si>" for x in shared) + "</sst>")
        z.writestr("xl/workbook.xml", f'<workbook {ns} xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets>' + "".join(f'<sheet name="{escape(s[0])}" sheetId="{n}" r:id="rId{n}"/>' for n, s in enumerate(sheets, 1)) + "</sheets></workbook>")
        z.writestr("xl/_rels/workbook.xml.rels", '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">' + "".join(f'<Relationship Id="rId{n}" Target="worksheets/sheet{n}.xml"/>' for n in range(1, len(sheets) + 1)) + "</Relationships>")
    return out.getvalue()


def book(start) -> bytes:
    day = lambda n: (dt.date.fromisoformat(add_days(start, n)) - dt.date(1899, 12, 30)).days
    return xlsx([("Napi terv", [["Tervem"], HEAD,
                                [day(-2), "", "Futás 4 km", "", "", "", "", "", "", 9000],
                                [day(-1), "", "Pihenőnap", "", "", "", "", "", "x", 8000, "81,5", 2, "Fáradt"],
                                [day(0), "", "A edzés (könnyített)", "2 sorozat/gyakorlat", "R1", "SAJ", "", 1150],
                                [day(1), "", "Futás 5 km", "6:30–6:50/km, pulzus 130–145", "R1", "R1"],
                                [day(2), "", "Pihenőnap"]]),
                 ("Etkezesek", [["Kód", "Típus", "Mit egyél", "kcal", "Fehérje (g)"], ["R1", "Reggeli", "3 tojás", 450, 26], ["SAJ", "Ebéd", "Nagymama főztje", 700, 40]]),
                 ("Edzesek", [["Edzés", "Gyakorlat", "Sorozat × ismétlés", "Megjegyzés"], ["A", "Fekvenyomás", "3×8"], ["A", "Plank", "3×40 mp"], ["A", "Sárkányrepülés", "2×10", "Otthon"]])])


def seeded(db):
    st = Store(db)
    demo.onboard(st)
    return st


def test_excel_terv_bekerul(db):
    st, t = seeded(db), today()
    p = planfile.parse(planfile.read(book(t)))
    assert not p["problems"] and len(p["days"]) == 5
    before = st.db.rows("plan_days", date=add_days(t, -2))
    for _ in range(2):  # kétszer beolvasva sem kettőződik
        st.import_plan(p)
        d = {x["date"]: x for x in st.db.rows("plan_days")}
        assert st.db.rows("plan_days", date=add_days(t, -2)) == before  # nem jelölte késznek: marad, ami volt
        assert d[add_days(t, -1)]["status"] == "done"
        tpl = st.db.get("workout_templates", d[t]["template_id"])
        items = st.db.rows("template_items", "position", template_id=tpl["id"])
        names = [st.db.get("exercises", i["exercise_id"])["name"] for i in items]
        assert tpl["name"] == "A edzés – könnyített (2 sorozat)" and [i["sets"] for i in items] == [2, 2, 2] and names[1:] == ["Plank", "Sárkányrepülés"] and "Fekvenyomás" in names[0]
        rp = js(d[add_days(t, 1)]["run_plan"])
        assert rp["distance_km"] == 5 and rp["pace"] == [390, 410] and rp["hr"] == [130, 145] and d[add_days(t, 1)]["edited"]
        foods = {f["id"]: f for f in st.db.rows("foods")}
        for date, want in ((t, 1150), (add_days(t, 1), 900)):
            assert abs(sum(foods[m["food_id"]]["kcal_100g"] * m["grams"] / 100 for m in st.db.rows("planned_meals", date=date)) - want) < 12
        assert len([f for f in foods.values() if f["category"] == "saját terv"]) == 1
        y = st.db.rows("daily", date=add_days(t, -1))[0]
        assert (y["steps"], y["weight_kg"], y["bloat_1_5"], y["note"]) == (8000, 81.5, 2, "Fáradt")
    st.edit_daily(add_days(t, -1), steps=12000)
    st.import_plan(p)
    assert st.db.rows("daily", date=add_days(t, -1))[0]["steps"] == 12000  # az óra adata erősebb


@pytest.mark.parametrize("data", [b"", b"nem excel", b"PK\x03\x04", None])
def test_hibas_excel(data):
    if data is None:
        b = io.BytesIO()
        with zipfile.ZipFile(b, "w") as z:
            z.writestr("xl/workbook.xml", '<!DOCTYPE a [<!ENTITY x "y">]><a>&x;</a>')
            z.writestr("xl/_rels/workbook.xml.rels", "<a/>")
        data = b.getvalue()
    with pytest.raises(ValueError):
        planfile.read(data)


def test_reszletes_adat_torlese(db):
    st = seeded(db)
    ids = demo.runs(st, 3)
    days = sorted((dt.date.today() - dt.date.fromisoformat(local_date(st.db.get("runs", i)["start_time"]))).days for i in ids)
    limit = days[-1] - 1
    old = next(i for i in ids if local_date(st.db.get("runs", i)["start_time"]) == add_days(today(), -days[-1]))
    before, stamp = st.build_run_report(old), st.db.rows("run_points", run_id=old)[0]["updated_at"]
    assert st.purge_details(0) == 0 and st.points(old)
    assert st.purge_details(limit) == 1 and not st.points(old) and st.detail_deleted(old)
    assert st.db.rows("run_points", run_id=old)[0]["updated_at"] == stamp  # a telefonon ettől nem törlődik
    after = st.build_run_report(old)
    assert after[1]["best_efforts"] == before[1]["best_efforts"] and after[2]["findings"]
    assert json.dumps(views.run_page(st, old), allow_nan=False)
    assert st.purge_details(limit) == 0


def test_szunet_es_kerdesek(db):
    st = seeded(db)
    st.generate_week()
    st.add_break(today(), add_days(today(), 3), "OFF", "karácsony")
    assert all(d["type"] == "REST" for d in st.db.rows("plan_days") if today() <= d["date"] <= add_days(today(), 3) and d["status"] != "done")
    st.remove_break(st.breaks()[0]["id"])
    assert not st.breaks()
    plan = [x["type"] for x in st.week(monday())]
    st.answer(f"missed:{today()}", "no")
    assert plan == [x["type"] for x in st.week(monday())]  # nemre semmi sem mozdul
    assert f"missed:{today()}" not in [q["key"] for q in st.questions()]
    st.answer(f"away:{today()}", "ill")
    assert st.breaks()[0]["mode"] == "RETURN"


def test_cipo_dicseret_es_ruha(db):
    st = seeded(db)
    ids = demo.runs(st, 3)
    s = st.db.put("shoes", {"name": "Pegasus", "start_km": 490.0, "retired": 0, "note": ""})
    for i in ids:
        st.set_run_info(i, shoe_id=s["id"], temp_c=5.0, feels_c=3.0, feel=-1)
    x = st.shoes()[0]
    assert x["stats"]["runs"] == 3 and x["stats"]["km"] > 490 and x["stats"]["lines"]
    o = st.outfit({"temp": 5.0, "feels": 3.0})
    assert o["shift"] < 0 or o["layers"] >= 2
    assert o["speech"]


def test_idojaras_csak_kerekitett_helyet_kuld(db, monkeypatch):
    st, sent = seeded(db), []
    demo.runs(st, 1)
    lat, lon = weather.place(st)
    assert (lat, lon) == (round(lat, 1), round(lon, 1))

    class R(io.BytesIO):
        pass
    hourly = {"time": [3600 * i for i in range(48)], "temperature_2m": [float(i) for i in range(48)], "apparent_temperature": [0.0] * 48, "precipitation_probability": [10] * 48, "precipitation": [0.0] * 48, "wind_speed_10m": [5.0] * 48}
    monkeypatch.setattr(weather.urllib.request, "urlopen", lambda req, timeout: (sent.append(req.full_url), R(json.dumps({"hourly": hourly}).encode()))[1])
    assert weather.fetch(47.4979, 19.0402, 3600 * 10)["temp"] == 10
    assert "latitude=47.5&longitude=19.0&" in sent[0]


def test_mentes_es_visszaallitas(db, tmp_path):
    st = seeded(db)
    demo.runs(st, 1)
    src, out, data = tmp_path / "t.db", tmp_path / "drive", tmp_path / "data"
    with pytest.raises(OSError):
        backup.run(src, str(out))
    out.mkdir()
    data.mkdir()
    for i in range(20):
        (out / f"RunnerAPP-mentes-2020-01-{i + 1:02}.db").write_bytes(b"x")
    f = backup.run(src, str(out))
    assert f.name.endswith(f"{today()}.db") and len(list(out.iterdir())) == backup.KEEP
    with pytest.raises(ValueError):
        backup.stage(out / "RunnerAPP-mentes-2020-01-20.db", data)
    assert not backup.apply_staged(data)
    (data / "runnerapp.db").write_bytes(b"regi")
    backup.stage(f, data)
    assert backup.apply_staged(data) and (data / "runnerapp-visszaallitas-elott.db").read_bytes() == b"regi"
    c = sqlite3.connect(data / "runnerapp.db")
    assert c.execute("SELECT count(*) FROM runs").fetchone()[0] == 1 and c.execute("PRAGMA user_version").fetchone()[0] != st.db.serial
    c.close()


def test_adatbazis_sorszama(db):
    st = Store(db)
    demo.onboard(st)
    demo.runs(st, 3)
    assert st.db.sync("", {})["db"] == st.db.serial > 0


def test_futas_es_edzes_egy_napon_es_egyszeri_javitas(db):
    st, t = seeded(db), today()
    day = lambda n: (dt.date.fromisoformat(add_days(t, n)) - dt.date(1899, 12, 30)).days
    lift = ("Edzesek", [["Edzés", "Gyakorlat", "Sorozat"], ["A", "Fekvenyomás", "3×8"], ["B", "Plank", "3×40 mp"]])
    st.import_plan(planfile.parse(planfile.read(xlsx([("Terv", [HEAD, [day(0), "", "Futás 4 km", "4 km Z2: 6:30–6:50/km. Otthoni edzés: B, 2 sorozat"], [day(1), "", "Futás 4 km", "Délelőtt, Z2"]]), lift]))))
    a, b = (st.db.rows("plan_days", date=add_days(t, n))[0] for n in (0, 1))
    assert st.db.get("workout_templates", a["template_id"])["name"] == "B edzés – könnyített (2 sorozat)" and js(b["run_plan"])["pace"] == [390, 410]
    assert st.template_days()[a["template_id"]] == [t]
    assert views.plan_text(a, views.templates(st))[0] == "Könnyű futás + B edzés"
    # az 1.2.1-ben beolvasott terv: becsült tempó és nehezen érthető név
    st.db.put("plan_days", {"id": b["id"], "run_plan": json.dumps({**js(b["run_plan"]), "pace": [328, 368]})})
    st.db.put("workout_templates", {"id": a["template_id"], "name": "B edzés (terv, 2 sorozat)"})
    assert st.tidy_plan() == 2 and st.tidy_plan() == 0
    assert js(st.db.get("plan_days", b["id"])["run_plan"])["pace"] == [390, 410] and st.db.get("workout_templates", a["template_id"])["name"] == "B edzés – könnyített (2 sorozat)"
    st.db.put("plan_days", {"id": a["id"], "status": "done"})
    st.edit_plan_day(t, "RUN", None, js(a["run_plan"]))
    assert st.db.get("plan_days", a["id"])["status"] == "done"


def test_regi_gyari_nevek_cserelodnek(db):
    from runnerapp.db import uid
    a, b = uid("template", "A"), uid("template", "PUSH")
    db.put("workout_templates", {"id": a, "name": "A edzés"})
    db.put("workout_templates", {"id": b, "name": "Saját nyomós"})
    db.seed()
    assert db.get("workout_templates", a)["name"] == "Otthoni teljes test A" and db.get("workout_templates", b)["name"] == "Saját nyomós"


def test_alvas_oldal(db):
    st = seeded(db)
    assert "nincs adat" in json.dumps(views.sleep_page(st), ensure_ascii=False)
    demo.sleep(st, 4)
    st.edit_daily(add_days(today(), -5), sleep_min=420)
    page = json.dumps(views.sleep_page(st), ensure_ascii=False, allow_nan=False)
    assert "Mély" in page and "pont a 100-ból" in page and "átlagos pont" in page
    assert "Csak az alvás hossza ismert" in json.dumps(views.sleep_page(st, add_days(today(), -5)), ensure_ascii=False)
    assert "Részletek" in json.dumps(views.sleep_card(st), ensure_ascii=False)


def test_voice(monkeypatch, tmp_path):
    """Imre hangját csak a rögzített ujjlenyomatú csomagból fogadja el, és csak a két ismert fájlt bontja ki."""
    import bz2
    import hashlib
    import io
    import tarfile

    from runnerapp.ui import speech
    monkeypatch.setenv("RUNNERAPP_DATA", str(tmp_path / "adat"))
    b = io.BytesIO()
    with tarfile.open(fileobj=b, mode="w") as t:
        for n in ("x/hu_HU-imre-medium.onnx", "x/tokens.txt", "../../rossz.txt"):
            i = tarfile.TarInfo(n)
            i.size = 3
            t.addfile(i, io.BytesIO(b"abc"))
    pack = bz2.compress(b.getvalue())

    class R(io.BytesIO):
        pass
    monkeypatch.setattr(speech.urllib.request, "urlopen", lambda req, timeout: R(pack))
    speech.download()
    assert not speech.ready() and not (speech.data_dir() / "imre.tmp").exists()
    monkeypatch.setattr(speech, "SHA", hashlib.sha256(pack).hexdigest())
    speech.download()
    assert speech.ready() and sorted(x.name for x in speech.folder().iterdir()) == ["hu_HU-imre-medium.onnx", "tokens.txt"]
    assert not list(tmp_path.glob("rossz.txt"))
