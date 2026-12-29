import datetime as dt
import json

import pytest

import demo
from runnerapp import off, views
from runnerapp.core import conf, nutrition, plan, profile, run
from runnerapp.core.util import add_days
from runnerapp.db import iso, now_iso, uid
from runnerapp.store import Store, local_date, monday, parse_time, slots, today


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


def test_seta_kulon_a_futasoktol(full):
    st, base = full, full.snapshot()
    before = (base.est_5k(), len(base.runs), len(base.loads()))
    a = parse_time(now_iso()) - dt.timedelta(hours=1)
    st.db.put("runs", {"id": "seta", "start_time": iso(a), "end_time": iso(a + dt.timedelta(seconds=1233)), "distance_m": 2010.0, "duration_s": 1233.0, "moving_time_s": 1233.0, "avg_hr": 117.0, "steps": 2365, "run_type": "WALK", "source": "HEALTH_CONNECT", "hr_matched": 1, "note": ""})
    st.process_run("seta")
    s = st.snapshot()
    assert (s.est_5k(), len(s.runs), len(s.loads())) == (before[0], before[1], before[2] + 1) and [r["id"] for r in s.walks] == ["seta"]
    rep = json.loads(st.db.rows("coach_reports", ref_id="seta")[0]["findings"])
    assert rep["next"] is None and rep["findings"]
    page = json.dumps(views.run_page(st, "seta"), ensure_ascii=False)
    assert "5,9 km/h" in page and "Séta" in page and "1 séta" in json.dumps(views.home(st), ensure_ascii=False)
    assert "két séta" in json.dumps(views.compare(st, "seta", None), ensure_ascii=False)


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


def test_open_food_facts():
    f = off.parse({"code": "599", "product_name": "Skyr", "brands": "Milbona, Lidl", "nutriments": {"energy-kcal_100g": 62, "proteins_100g": "11.0"}, "serving_quantity": "150"})
    assert f["name"] == "Skyr (Milbona)" and f["protein_100g"] == 11 and f["default_portion_g"] == 150
    assert off.parse({"product_name": "X", "nutriments": {}}) is None
    assert run.unpack(run.pack([{"t": 0.0, "lat": 1.0, "lon": 2.0}]))[0]["lat"] == 1.0


def test_coach_javaslat_atirja_a_tervet(db):
    """Könnyűnek tervezett, de keményre sikerült futás után a másnapi intervall egy gombbal könnyűre cserélhető."""
    st = Store(db)
    demo.onboard(st)
    rid = demo.runs(st, 6)[-1]
    d = local_date(st.db.get("runs", rid)["start_time"])
    easy, hard = {"kind": "EASY", "distance_km": 5.0, "pace": [430, 470], "hr": [120, 140]}, {"kind": "INTERVAL", "distance_km": 6.0, "pace": [300, 320], "hr": [170, 185]}
    st.set_plan_day(d, "RUN", None, easy)
    st.set_plan_day(add_days(d, 1), "RUN", None, hard)
    rep = st.fresh_run_report(rid)[1]
    assert rep["change"]["to_type"] == "EASY" and rep["change"]["date"] == add_days(d, 1)
    assert st.apply_change(rid) == add_days(d, 1)
    p = json.loads(st.db.rows("plan_days", date=add_days(d, 1))[0]["run_plan"])
    assert p["kind"] == "EASY" and p["pace"][0] < p["pace"][1]
    assert st.fresh_run_report(rid)[1]["change"] is None and st.apply_change(rid) is None


def test_seta_bemelegitesnek_szamit(db):
    st = Store(db)
    demo.onboard(st)
    rid = demo.runs(st, 4)[-1]
    a = parse_time(st.db.get("runs", rid)["start_time"])
    st.db.put("runs", {"id": "s1", "start_time": iso(a - dt.timedelta(minutes=18)), "end_time": iso(a - dt.timedelta(minutes=3)), "distance_m": 1300.0, "duration_s": 900.0, "moving_time_s": 900.0, "avg_hr": 105.0, "run_type": "WALK", "source": "BAND", "hr_matched": 1, "note": ""})
    st.process_run("s1")
    rep = json.loads(st.db.rows("coach_reports", ref_id=rid)[0]["findings"])
    assert any(f["rule"].startswith("R_WARM") for f in rep["findings"]), [f["rule"] for f in rep["findings"]]


def test_sajat_beallitasok(db):
    st = Store(db)
    demo.onboard(st)
    rid = demo.runs(st, 4)[-1]
    try:
        st.set_config("v", "show_top", 3)
        st.set_config("l", "run_types", [*conf.items("run_types"), {"code": "own1", "name": "Fartlek", "load": 5, "zone_lo": 3, "zone_hi": 4, "hard": 1, "steady": 0, "walk": 0, "kcal": 1.0, "pace": "tempo"}])
        st.set_config("l", "meal_slots", [{"code": "breakfast", "name": "Reggeli", "main": 1}, {"code": "late", "name": "Késői falat", "main": 0}])
        assert ("late", "Késői falat") in slots() and len(slots()) == 2
        st.db.put("runs", {"id": rid, "run_type": "own1"})
        st.process_run(rid)
        page = json.dumps(views.run_page(st, rid), ensure_ascii=False)
        assert "Fartlek" in page
        st.set_plan_day(add_days(today(), 1), "RUN", None, plan.build_run("own1", 6.0, profile.pace_zones(1700), st.snapshot().bounds))
        assert "Fartlek" in json.dumps(views.home(st), ensure_ascii=False)
        food = st.db.rows("foods")[0]["id"]
        st.db.put("food_logs", {"date": today(), "slot": "lunch", "food_id": food, "grams": 100.0})  # időközben törölt étkezés
        assert st.food_report(today())
        st.set_config("v", "show_top", None)
        assert conf.v("show_top") == 5 and conf.find("run_types", "own1")
        # más eszközről érkező beállítás azonnal él
        st.db.sync("", {"settings": [{"id": uid("setting", "v:cadence_low"), "key": "v:cadence_low", "value": "150", "updated_at": now_iso()}]})
        assert conf.v("cadence_low") == 150
    finally:
        st.reset_config()
    assert conf.v("cadence_low") == 160 and len(slots()) == 6


def test_hianyos_futasok(db):
    """Útvonal, pulzus, részidő, cél és profil nélkül is van jelentés, és egyik oldal sem hibázik."""
    st = Store(db)
    a = parse_time(now_iso()) - dt.timedelta(days=1)
    base = {"start_time": iso(a), "end_time": iso(a + dt.timedelta(seconds=1800)), "source": "HEALTH_CONNECT", "hr_matched": 0, "note": ""}
    for i, x in enumerate(({"distance_m": 5000.0, "duration_s": 1800.0}, {"distance_m": 0.0, "duration_s": 0.0}, {"distance_m": 5000.0, "duration_s": 1800.0, "avg_hr": 150.0}, {"distance_m": 42195.0, "duration_s": 15000.0, "run_type": "RACE"}, {"distance_m": 900.0, "duration_s": 700.0, "run_type": "WALK"})):
        st.db.put("runs", {**base, "run_type": "EASY", **x, "id": f"h{i}"})
        st.process_run(f"h{i}")
        for onboarded in (False, True):
            rep = st.fresh_run_report(f"h{i}")[1]
            assert rep["title"] and rep["findings"] and any(f["section"] == "missing" for f in rep["findings"]), i
            json.dumps(views.run_page(st, f"h{i}"), allow_nan=False)
    demo.onboard(st)
    for i in range(5):
        assert views.run_page(st, f"h{i}")
    for t, _ in views.TABS:
        assert views.coach_page(st, t)
    st.db.put("workout_sessions", {"id": "w", "date": today(), "template_id": None, "start_time": now_iso(), "end_time": None, "note": ""})
    st.db.put("workout_sets", {"session_id": "w", "exercise_id": "torolt", "set_no": 1, "reps": 5})
    assert views.workout_page(st, "w")


def test_regi_jelentesek_ujraszamolasa(db):
    st = Store(db)
    demo.onboard(st)
    ids = demo.runs(st, 2)
    r = st.db.rows("coach_reports", ref_id=ids[0])[0]
    st.db.put("coach_reports", {"id": r["id"], "findings": json.dumps({"findings": [], "next": None})})
    st.db.put("coach_reports", {"id": uid("report", f"WEEK:{today()}"), "date": today(), "scope": "WEEK", "metrics": "{}", "findings": json.dumps({"metrics": {}, "findings": [], "todo": []})})
    assert st.upgrade_reports() == 1 and st.upgrade_reports() == 0
    assert views.report_page(st, uid("report", f"WEEK:{today()}"))


def test_hianyos_oraadat(db):
    """Az órától félig megérkezett futás: 185 lépés 5 km-re, és a mellette lévő séta pulzusából számolt zónák."""
    import json
    st = Store(db)
    r = db.put("runs", {"start_time": f"{today()}T08:00:00.000Z", "end_time": f"{today()}T08:28:41.000Z", "distance_m": 5070.0, "duration_s": 1721.0, "moving_time_s": 1721.0, "avg_hr": None, "avg_cadence": 6.0, "steps": 185, "kcal": 344.0, "run_type": "EASY", "source": "HEALTH_CONNECT", "hr_matched": 0, "note": ""})
    st.process_run(r["id"])
    rep = next(iter(db.rows("coach_reports", ref_id=r["id"])))
    m = json.loads(rep["metrics"])
    db.put("coach_reports", {**rep, "metrics": json.dumps({**m, "zones_s": [1091, 159, 16, 0, 0]}), "findings": json.dumps({"v": 2})})
    db.put("runs", {"id": r["id"], "avg_cadence": 6.0})
    assert st.upgrade_reports() == 1, "a régi, hibás jelentés magától újraszámolódik"
    rep = next(iter(db.rows("coach_reports", ref_id=r["id"])))
    m, text = json.loads(rep["metrics"]), rep["findings"]
    assert m["zones_s"] is None and m["avg_cadence"] is None and m["stride_m"] is None and db.get("runs", r["id"])["avg_cadence"] is None
    assert "Z1" not in text and "célzónában" not in text and "Nincs pulzusadat" in text and "Nincs kadencia" in text
    db.put("runs", {"id": r["id"], "avg_cadence": 163.0, "steps": 4675, "avg_hr": 141.0})
    m = st.build_run_report(r["id"])[1]
    assert m["avg_cadence"] == 163 and 1.0 < m["stride_m"] < 1.1


def test_partial_hr(db):
    """Töredékes pulzusból nem marad átlag; ha megjön a többi, kiszámolja."""
    from runnerapp.core import run
    from runnerapp.store import uid
    st = Store(db)
    pts = lambda a: run.pack([{"t": float(t), "lat": 47.5 + t * 2.7e-5, "lon": 19.05, "hr": 150.0 if t >= a else None} for t in range(0, 1681, 5)])
    st.db.put("runs", {"id": "resz", "start_time": "2026-12-24T09:38:00Z", "end_time": "2026-12-24T10:06:00Z", "distance_m": 0.0, "duration_s": 0.0, "moving_time_s": 0.0, "run_type": "EASY", "source": "APP_GPS", "hr_matched": 0, "avg_hr": 134.0, "max_hr": 150.0, "note": ""})
    for a, want in ((1320, None), (0, 150.0)):
        st.db.put("run_points", {"id": uid("points", "resz"), "run_id": "resz", "data": pts(a)})
        st.process_run("resz")
        r = st.db.get("runs", "resz")
        assert r["avg_hr"] == want and r["max_hr"] == want


def test_hangos_etkezes_mezoi(tmp_path):
    """A telefon hanggal bevitt sora átjön; a régi telefon hiányzó és az újabb ismeretlen mezője nem hiba."""
    from runnerapp.db import Database
    d = Database(f"sqlite:///{tmp_path / 'x.db'}")
    f = d.rows("foods")[0]["id"]
    row = {"updated_at": "2026-12-24T10:00:00.000000Z", "deleted": 0, "date": "2026-12-24", "slot": "lunch", "food_id": f, "recipe_id": None, "grams": 100.0}
    d.sync("", {"food_logs": [{"id": "uj", **row, "source": "voice", "said": "ettem egy almát", "jovo": 1}, {"id": "regi", **row}]})
    assert (d.get("food_logs", "uj")["source"], d.get("food_logs", "uj")["said"]) == ("voice", "ettem egy almát")
    assert d.get("food_logs", "regi")["source"] is None
    assert [x["kcal"] for x in Store(d).food_days("2026-12-24")][0] > 0


def test_igazolt_futas(full):
    """A jelzés a futás oldalán és a listában is látszik; hiányzó adatnál csak azt írja, mi kell hozzá, kézi vagy betöltött futásnál semmit."""
    s = full.snapshot()
    r = s.runs[0]
    assert s.metrics(r)["proof"]["level"] == "ok" and views.run_row(r, s.metrics(r))["sub"].endswith("igazolt")
    page = lambda: json.dumps(views.run_page(full, r["id"]), ensure_ascii=False)
    assert "✓ Igazolt futás" in page()
    for change, want in (({"source": "GPX"}, None), ({"source_id": "mock"}, None)):
        old = {k: r[k] for k in change}
        full.db.put("runs", {"id": r["id"], **change})
        full.process_run(r["id"])
        assert full.snapshot().metrics(r).get("proof") is want and "Igazolt futás" not in page()
        full.db.put("runs", {"id": r["id"], **old})
    full.process_run(r["id"])
    assert "✓ Igazolt futás" in page()
