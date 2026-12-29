"""Legnagyobb sebesség, kerékpár, úszás és futópad: külön kezelve, a futások átlagai és rekordjai nélkül."""
import datetime as dt
import json

import pytest

from runnerapp import brain, gate, views
from runnerapp.core import conf, run
from runnerapp.db import now_iso
from runnerapp.store import Store, belt_m, iso, parse_time

import demo

B = [99, 119, 139, 158, 178, 198]


def line(speeds, step=1):
    """Egyenes út észak felé, a megadott másodpercenkénti sebességekkel (m/s)."""
    pts, d = [], 0.0
    for i, v in enumerate([0.0] + list(speeds)):
        d += v * step
        pts.append({"t": float(i * step), "lat": 47.0 + d / 111194.93, "lon": 19.0, "alt": None, "hr": None, "cad": None, "seg": 0})
    return pts


def top(pts, sport="run"):
    m = run.analyze(pts, B, sport=sport)
    return m["top_kmh"], m["odd"]


def test_a_legnagyobb_sebesseg_az_ot_masodpercig_tartott():
    assert top(line([3.0] * 300)) == (pytest.approx(10.8, abs=0.1), False)
    assert top(line([3.0] * 120 + [6.0] * 8 + [3.0] * 120)) == (pytest.approx(21.6, abs=0.1), False)
    assert top(line([3.0] * 120 + [6.0] + [3.0] * 120))[0] < 12  # egyetlen másodperc nem számít


def test_gps_ugras_nem_csucs():
    p = line([3.0] * 300)
    one = [{**x, "lat": x["lat"] + (0.001 if i == 150 else 0)} for i, x in enumerate(p)]
    away = [{**x, "lat": x["lat"] + (0.001 if 150 <= i < 160 else 0)} for i, x in enumerate(p)]
    for x in (one, away):
        assert top(x) == (pytest.approx(10.8, abs=0.1), False)


def test_jarmu_nem_futas():
    assert top(line([3.0] * 100 + [14.0] * 60 + [3.0] * 100)) == (None, True)  # autó
    assert top(line([5.8] * 900)) == (None, True)  # kerékpár futásként elmentve
    assert top(line([5.8] * 900), "bike") == (pytest.approx(20.9, abs=0.1), False)
    assert top(line([5.8] * 900), "treadmill") == (None, False)
    assert top(line([5.0] * 60 + [3.0] * 300))[1] is False  # egy erős, de hihető perc


def test_ugralo_magassagbol_nincs_emelkedo(st):
    flat = lambda f: [{**p, "alt": 150.0 + f(i)} for i, p in enumerate(line([3.0] * 600))]
    m = run.analyze(flat(lambda i: -23.0 if 200 <= i < 300 else 0.0), B)
    assert m["alt_bad"] and m["elevation_gain_m"] is None and m["splits"][0]["gain_m"] is None
    m = run.analyze(flat(lambda i: 12.0 if i >= 200 else 0.0), B)  # egyetlen ugrás: eltolás, nem emelkedő
    assert not m["alt_bad"] and m["elevation_gain_m"] == 0
    assert run.analyze(flat(lambda i: i * 0.1), B)["elevation_gain_m"] > 50  # a valódi domb megmarad
    a = parse_time(now_iso()) - dt.timedelta(days=41)
    st.db.put("runs", {"id": "magas", "start_time": iso(a), "end_time": iso(a + dt.timedelta(minutes=10)), "distance_m": 0.0, "duration_s": 0.0, "moving_time_s": 0.0, "run_type": "EASY", "source": "APP_GPS", "hr_matched": 0, "note": "", "elevation_gain_m": 65.7})
    st.db.put("run_points", {"id": "magas-p", "run_id": "magas", "data": run.pack(flat(lambda i: -23.0 if 200 <= i < 300 else 0.0))})
    st.process_run("magas")
    page = txt(views.run_page(st, "magas"))
    assert st.db.get("runs", "magas")["elevation_gain_m"] is None and "magasságadata ugrált" in page and '"emelkedés"' not in page


def test_csucsok():
    m = lambda t: {"best_efforts": {}, "distance_m": 100.0, "top_kmh": t}
    r = run.records([{"id": i, "start_time": "2026-01-01", "metrics": m(t)} for i, t in enumerate((12.0, 17.5, None))])
    assert r["top"]["value"] == 17.5 and r["top"]["run_id"] == 1


def test_tipusok():
    assert [conf.sport(c) for c in ("EASY", "WALK", "TREADMILL", "BIKE", "SWIM", "torolt")] == ["run", "walk", "treadmill", "bike", "swim", "run"]
    conf.apply({"lists": {"run_types": [{"code": "EASY", "name": "Laza"}]}})  # régi, saját lista: az újak akkor is megvannak
    try:
        assert conf.sport("BIKE") == "bike" and not conf.is_run("SWIM") and conf.is_run("TREADMILL")
    finally:
        conf.apply()


@pytest.fixture
def st(db):
    s = Store(db)
    demo.everything(s)
    return s


txt = lambda x: json.dumps(x, ensure_ascii=False)


def test_futopad(st):
    n = len(st.snapshot().runs)
    a = parse_time(now_iso()) - dt.timedelta(days=40)  # a próbaadatok futásai előtt, hogy a napszaktól függetlenül ne ütközzön
    rid = st.add_run("TREADMILL", a, 30)
    s = st.snapshot()
    assert len(s.runs) == n and [r["id"] for r in s.others] == [rid]
    page = txt(views.run_page(st, rid))
    assert "Mekkora km/órára" in page and "/km" not in page and "None" not in page and "0,00 km" not in page
    st.set_belt(rid, 10.0)
    r, s = st.db.get("runs", rid), st.snapshot()
    assert r["distance_m"] == 5000.0 == belt_m(10, 1800) and r["kcal"] and len(s.runs) == n + 1 and not s.others
    page = txt(views.run_page(st, rid))
    assert "szalagsebesség" in page and "10 km/h" in page and "max. sebesség" not in page and "Milyen volt a ruhád" not in page
    with pytest.raises(ValueError):
        st.add_run("SWIM", a, 10)


def test_kerekpar_uszas_nem_futas(st):
    s0 = st.snapshot()
    a = parse_time(now_iso()) - dt.timedelta(hours=3)
    bike, swim = st.add_run("BIKE", a, 60, km=20), st.add_run("SWIM", a + dt.timedelta(minutes=70), 30)
    s = st.snapshot()
    assert len(s.runs) == len(s0.runs) and s.est_5k() == s0.est_5k() and len(s.loads()) == len(s0.loads()) + 2 and not {bike, swim} & {r["id"] for r in s.walks}
    assert views.record_rows(s) == views.record_rows(s0)
    home, b, w = txt(views.home(st, 30)), txt(views.run_page(st, bike)), txt(views.run_page(st, swim))
    assert "1 kerékpár" in home and "20 km/h" in b and "séta" not in b.lower() and "Úszás" in w and "None" not in b + w
    assert views.compare(st, bike, None) and "Kerékpár" in brain.context(st)
    assert {x["type"] for x in gate._runs(st, "2000-01-01")} >= {"Kerékpár", "Úszás"}


def test_sebesseg_grafikon_es_gyanus_meres(st):
    page = views.speed_card(st.snapshot())
    assert "km/h" in txt(page) and any(b["kind"] == "pick" for b in page["parts"] if isinstance(b, dict))
    before = views.record_rows(st.snapshot())
    a = parse_time(now_iso()) - dt.timedelta(hours=2)
    st.db.put("runs", {"id": "auto", "start_time": iso(a), "end_time": iso(a + dt.timedelta(minutes=15)), "distance_m": 0.0, "duration_s": 0.0, "moving_time_s": 0.0, "run_type": "EASY", "source": "APP_GPS", "hr_matched": 0, "note": ""})
    st.db.put("run_points", {"id": "auto-p", "run_id": "auto", "data": run.pack(line([6.5] * 900))})
    st.process_run("auto")
    s = st.snapshot()
    assert views.record_rows(s) == before and "auto" not in {r["id"] for r in s.runs}
    p = txt(views.run_page(st, "auto"))
    assert "Ez nem futásnak tűnik" in p and "sport/auto/BIKE" in p
    st.db.put("runs", {"id": "auto", "run_type": "BIKE"})
    st.process_run("auto")
    assert st.snapshot().metrics(st.db.get("runs", "auto"))["top_kmh"] == pytest.approx(23.4, abs=0.1) and '"kmh": true' in txt(views.run_page(st, "auto"))
