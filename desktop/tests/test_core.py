"""Kézzel számolt értékek az elemző logikára, és a közös esetek visszaellenőrzése."""
import json
import math

import pytest

from runnerapp.core import api, coach, nutrition, plan, profile, run, strength
from runnerapp.paths import shared_dir

DEG = 111194.93  # 1 szélességi fok méterben (R = 6371 km)


def straight(speeds, hr=None, step=1):
    """Egyenes északi útvonal; speeds: m/s másodpercenként."""
    pts, d = [dict(t=0, lat=0.0, lon=0.0, hr=hr and hr(0))], 0.0
    for i, v in enumerate(speeds, 1):
        d += v * step
        pts.append(dict(t=i * step, lat=d / DEG, lon=0.0, hr=hr and hr(i * step)))
    return pts


B = [105, 125, 145, 162, 180, 198]


def test_distance_pace_and_splits():
    m = run.analyze(straight([2.5] * 1000), B)  # 2500 m, 6:40/km
    assert m["distance_m"] == pytest.approx(2500, abs=0.2)
    assert m["avg_pace"] == pytest.approx(400, abs=0.1)
    assert [s["distance_m"] for s in m["splits"]] == pytest.approx([1000, 1000, 500], abs=0.2)
    assert m["splits"][0]["duration_s"] == pytest.approx(400, abs=0.1)


def test_best_effort_finds_fast_section_inside_run():
    m = run.analyze(straight([2.0] * 500 + [4.0] * 250 + [2.0] * 500), B)
    assert m["best_efforts"]["1000"] == pytest.approx(250, abs=0.1)
    assert "3000" not in m["best_efforts"]


def test_decoupling_by_hand():
    # azonos tempó, a pulzus 140-ről 154-re ugrik félidőben: (1/140 − 1/154) / (1/140) = 9,09%
    m = run.analyze(straight([2.5] * 1800, hr=lambda t: 140 if t <= 900 else 154), B)
    assert m["decoupling"] == pytest.approx(9.09, abs=0.02)
    assert m["zones_s"] == [0, 900, 900, 0, 0]


def test_efficiency_and_z2_pace():
    m = run.analyze(straight([2.5] * 1500, hr=lambda t: 150 if t < 600 else 135), B)
    assert m["z2_pace"] == pytest.approx(400, abs=0.1)
    assert run.analyze(straight([2.5] * 1500, hr=lambda t: 150), B)["efficiency"] == 1.0  # 150 m/perc ÷ 150


def test_pause_is_not_counted():
    a = straight([3.0] * 600)
    b = [dict(p, t=p["t"] + 2000, lat=p["lat"] + 0.05, seg=1) for p in straight([3.0] * 600)]
    m = run.analyze(a + b, B)
    assert m["distance_m"] == pytest.approx(3600, abs=1) and m["duration_s"] == 1200


def test_walk_and_stand_detection():
    m = run.analyze(straight([3.0] * 300 + [1.2] * 120 + [0.0] * 60 + [3.0] * 300), B)
    assert [s["kind"] for s in m["segments"]] == ["run", "walk", "stand", "run"]
    assert m["walk_s"] == pytest.approx(120, abs=12) and m["stand_s"] == pytest.approx(60, abs=12)
    assert m["moving_time_s"] == pytest.approx(720, abs=12)


def test_elevation_ignores_noise():
    flat = [dict(p, alt=100 + (i % 2)) for i, p in enumerate(straight([3.0] * 300))]
    assert run.analyze(flat, B)["elevation_gain_m"] == 0
    hill = [dict(p, alt=100 + min(i, 200) * 0.25) for i, p in enumerate(straight([3.0] * 300))]
    assert run.analyze(hill, B)["elevation_gain_m"] == pytest.approx(50, abs=3)


def test_pack_roundtrip_and_degenerate_input():
    p = straight([3.0] * 5, hr=lambda t: 140)
    assert [q["lat"] for q in run.unpack(run.pack(p))] == [q["lat"] for q in p]
    assert run.analyze([], B) is None and run.analyze(p[:1], B) is None
    assert run.analyze([dict(q, lat=0.0) for q in p], B) is None


def test_records():
    mk = lambda i, be, d: dict(id=i, start_time=f"2026-06-0{i}T06:00:00Z", metrics=dict(best_efforts=be, distance_m=d))
    r = run.records([mk(1, {"1000": 300, "5000": 1700}, 6000), mk(2, {"1000": 290}, 4000), mk(3, {"1000": 310}, 9000)])
    assert (r["1000"]["run_id"], r["5000"]["run_id"], r["longest"]["run_id"]) == (2, 1, 3)


def test_calories_and_macros_by_hand():
    t = profile.targets(dict(sex="M", age=22, weight_kg=90, height_cm=183, weekly_sessions=3, primary_goal="fat_loss"))
    assert t["bmr"] == round(900 + 1143.75 - 110 + 5)  # Mifflin–St Jeor
    assert (t["kcal_rest"], t["kcal_train"], t["protein_g"]) == (2100, 2300, 175)
    egg = dict(kcal_100g=143, protein_100g=12.6, carbs_100g=0.7, fat_100g=9.5)
    assert nutrition.total([dict(food=egg, grams=165)]) == dict(kcal=236.0, protein=20.8, carbs=1.2, fat=15.7, fiber=0.0, salt=0.0)


def test_calorie_floor():
    t = profile.targets(dict(sex="F", age=60, weight_kg=60, height_cm=150, weekly_sessions=0, primary_goal="fat_loss"))
    assert t["kcal_rest"] >= 1200 and t["kcal_rest"] >= t["bmr"] - 25


def test_user_zone2():
    b = profile.hr_bounds(198)
    assert (b[1], b[2]) == (125, 145)


def test_epley_and_acwr():
    assert strength.e1rm(60, 10) == 80 and strength.e1rm(60, 1) == 60 and strength.e1rm(None, 10) is None
    days = [dict(date=f"2026-05-{d:02d}", load=100) for d in range(1, 29)]
    assert coach.acwr(days, "2026-05-28") == dict(acute=700, chronic=700, ratio=1.0)


GOALS = ("endurance", "speed", "race", "fat_loss", "muscle", "strength", "fitness", "sport")


@pytest.mark.parametrize("goal", GOALS)
@pytest.mark.parametrize("mode", ("RUN", "STRENGTH", "BOTH"))
def test_plan_invariants(goal, mode):
    z = profile.pace_zones(1700)
    for last in (0, 6, 15, 30, 55):
        for wi in range(5):
            for avail in ([2], [1, 4], [1, 3, 6], [1, 2, 3, 4, 6], [1, 2, 3, 4, 5, 6, 7]):
                h = dict(weeks_km=[last * 0.9] * 3 + [last], last_run_km=5, longest_km=last * 0.45, completion=1.0, improving=True, week_index=wi)
                p = plan.generate(dict(week_start="2026-06-29", mode=mode, goal=goal, available_days=avail, minutes=90, zones=z, bounds=B, history=h, templates={}, edited=[]))
                kinds = [d["type"] for d in p["days"]]
                assert len(kinds) == 7 and "REST" in kinds
                assert all(d["type"] == "REST" or i + 1 in avail for i, d in enumerate(p["days"]))
                assert mode != "RUN" or "WORKOUT" not in kinds
                assert mode != "STRENGTH" or "RUN" not in kinds
                if last >= 15:  # legfeljebb ~10% emelés (plusz a fél km-es kerekítés)
                    assert p["weekly_km"] <= last * 1.1 + 1.5, (goal, mode, last, wi, avail, p)


def test_menu_hits_target_with_full_database():
    foods = json.loads((shared_dir() / "seed/foods.json").read_text("utf-8"))["foods"]
    for seed in range(10):
        r = nutrition.generate_day(foods, 2200, 175, seed)
        assert abs(r["totals"]["kcal"] - 2200) <= 110 and abs(r["totals"]["protein"] - 175) <= 8.75


def same(a, b, path=""):
    if isinstance(a, dict) and isinstance(b, dict):
        assert a.keys() == b.keys(), path
        for k in a:
            same(a[k], b[k], f"{path}.{k}")
    elif isinstance(a, list) and isinstance(b, (list, tuple)):
        assert len(a) == len(b), path
        for i, (x, y) in enumerate(zip(a, b)):
            same(x, y, f"{path}[{i}]")
    elif isinstance(a, (int, float)) and isinstance(b, (int, float)):
        assert math.isclose(a, b, rel_tol=1e-9, abs_tol=1e-6), (path, a, b)
    else:
        assert a == b, path


@pytest.mark.parametrize("f", sorted(p.name for p in (shared_dir() / "testdata").glob("*.json") if not p.name.startswith("run_2")))
def test_shared_cases(f):
    for c in json.loads((shared_dir() / "testdata" / f).read_text("utf-8")):
        same(c["expected"], json.loads(json.dumps(api.call(f[:-5], c["input"]))), c["name"])
