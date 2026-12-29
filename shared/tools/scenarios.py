"""Generált futások, edzések és naplók a coach próbájához: sokféle típus, hossz és hiányos adat. Determinisztikus.

A desktop/tests/test_coach.py mindegyikre ellenőrzi, hogy a jelentés értelmes és ellentmondásmentes; egy részük közös
tesztesetként a Kotlin-oldalon is lefut (build_testdata.py)."""
import copy
import math

from runnerapp.core import run
from runnerapp.core.profile import est_5k, hr_bounds, pace_zones
from runnerapp.core.util import add_days

DATE = "2026-06-26"  # péntek
BOUNDS = hr_bounds(198)


def track(pace, hr=None, minutes=30, cad=164, step=5, alt=None, pause=None, seed=1):
    """pace(perc) mp/km (0 = áll), hr(perc) ütés/perc, alt(méter) magasság. Kör alakú útvonal, enyhe ismételhető zajjal."""
    pts, d, x, seg, t, radius = [], 0.0, 12345 + seed, 0, 0.0, 600
    for i in range(int(minutes * 60 / step) + 1):
        m = i * step / 60
        x = (x * 1103515245 + 12345) % 2147483648
        noise, a = x / 2147483648 - 0.5, d / radius
        pts.append({"t": round(t, 1), "lat": round(47.5 + radius * math.sin(a) / 111195 + noise * 4e-6, 6), "lon": round(19.04 + radius * (1 - math.cos(a)) / (111195 * math.cos(math.radians(47.5))), 6),
                    "alt": round(alt(d) + noise * 0.4, 1) if alt else None, "hr": round(hr(m) + noise * 2) if hr else None, "cad": round(cad + noise * 4) if cad else None, "seg": seg})
        p = pace(m)
        d += step / p * 1000 if p else 0
        t += step
        if pause and i == pause:
            seg, t = seg + 1, t + 90
    return pts


warm = lambda lo, hi: lambda m: lo + (hi - lo) * min(1, m / 6)
flat = lambda p: lambda m: p


def summary(kind, km, pace, hr=None, cad=162, days=3, **kw):
    """Egy korábbi futás mutatói pontok nélkül."""
    s = round(km * pace)
    m = {**run.summary_only({"distance_m": km * 1000, "duration_s": s, "avg_hr": hr, "avg_cadence": cad, "steps": round(cad * s / 60) if cad else None}), **kw}
    return {"id": f"h{days}", "date": add_days(DATE, -days), "type": kind, "metrics": m}


def splits(*xs):
    return [{"km": i + 1, "distance_m": 1000.0, "duration_s": float(p), "avg_hr": h, "avg_cadence": 160.0} for i, (p, h) in enumerate(xs)]


HIST = [summary("EASY" if i % 4 else "LONG", 5 + (i % 3) * 0.5 + (0 if i % 4 else 3), 405 - i % 5 * 3, 138 + i % 4, 161 + i % 3, 30 - i * 3, z2_pace=412.0 - i, decoupling=3.0) for i in range(9)]
for i, h in enumerate(HIST):
    h["metrics"]["splits"] = splits(*[(400 + k * (i % 3) * 2, 138 + k) for k in range(5)])
LOADS = [{"date": add_days(DATE, -d), "load": 60.0 + d % 4 * 8} for d in range(27, 0, -3)]
DAILY = [{"date": add_days(DATE, -d), "resting_hr": 56.0 + d % 3, "sleep_min": 440 + d % 4 * 10, "bloat_1_5": 2, "weight_kg": 88 + d * 0.05} for d in range(27, -1, -1)]
WEEK = [{"date": add_days(DATE, d), "type": t, "run_plan": rp} for d, t, rp in ((1, "WORKOUT", None), (2, "RUN", {"kind": "TEMPO", "distance_km": 6.0, "pace": [345, 360], "hr": [157, 175]}), (3, "REST", None), (4, "RUN", {"kind": "EASY", "distance_km": 5.0, "pace": [400, 440], "hr": [125, 145]}))]


def plan(kind="EASY", km=5.0, pace=(395, 440), hr=(125, 145)):
    return {"kind": kind, "distance_km": km, "pace": list(pace) if pace else None, "hr": list(hr) if hr else None}


def base(**kw):
    d = {"type": "EASY", "date": DATE, "start_min": 1050, "bounds": BOUNDS, "max_hr": 198, "resting_hr": 57.0, "weight_kg": 88.0, "goal": "fat_loss", "has_route": True, "unwell": False, "history": HIST, "records": {"1000": 330.0, "5000": 1980.0}, "loads": LOADS, "daily": DAILY,
         "plan": plan(), "plan_days": WEEK, "walks": [], "food": {"kcal_target": 2300, "protein_target": 175, "train_bonus": 200, "kcal": 1200, "protein": 80}, "zones": pace_zones(est_5k(5000, 2000, 140, 198, 57)), "temp_c": None}
    d.update(kw)
    return d


def pts(*a, **k):
    return run.pack(track(*a, **k))


def runs():
    """{név: bemenet} – a run_report teljes bemenetei."""
    easy = dict(pace=flat(410), hr=warm(120, 138), minutes=35)
    walk = lambda role, hr=112: {"role": role, "gap_min": 3, "distance_m": 1500, "duration_s": 960, "avg_hr": hr, "avg_cadence": 112, "kcal": None}
    rep = lambda fast, slow, on, off, w=8, n=6, out=420: lambda m: (out if m < w or m >= w + n * (on + off) else fast if (m - w) % (on + off) < on else slow)
    hill = lambda d: 120 + 25 * math.sin(d / 260)
    out = {
        "easy": base(points=pts(**easy)),
        "easy_short_1k": base(points=pts(flat(420), warm(118, 132), 7), plan=plan(km=1.0)),
        "easy_90min": base(type="LONG", points=pts(lambda m: 415 + m * 0.2, lambda m: 130 + m * 0.1, 95), plan=plan("LONG", 13.0)),
        "long_drift_hot": base(type="LONG", points=pts(lambda m: 410 + m * 0.5, lambda m: 134 + m * 0.35, 80, pause=300), plan=plan("LONG", 11.0), temp_c=29.0),
        "easy_too_hard": base(points=pts(flat(345), warm(135, 168), 30)),
        "easy_harder_zones_only": base(points=pts(flat(405), warm(130, 156), 32)),
        "easy_high_zone_mixed": base(points=pts(flat(410), lambda m: 138 if m < 13 else 149, 34)),
        "recovery_too_hard": base(type="RECOVERY", plan=plan("RECOVERY", 4.0, (440, 480), (100, 125)), points=pts(flat(400), warm(130, 141), 28)),
        "recovery_in_z2": base(type="RECOVERY", plan=plan("RECOVERY", 4.0, (440, 480), (100, 125)), points=pts(flat(450), warm(128, 138), 30)),
        "slow_but_high_hr": base(points=pts(flat(520), lambda m: 141 if m < 10 else 147, 34), plan=plan(pace=None), history=[]),
        "zones_mixed": base(points=pts(flat(410), lambda m: 137 if m < 21 else 147, 34), plan=plan(hr=None)),
        "tempo_in_z3": base(type="TEMPO", plan=plan("TEMPO", 5.0, (345, 362), (157, 175)), points=pts(flat(362), warm(135, 151), 31)),
        "z2_faster": base(points=pts(flat(398), warm(124, 143), 34), plan=None),
        "faster_same_effort": base(points=pts(flat(384), warm(138, 144.5), 34), plan=None),
        "fast_but_low_hr": base(points=pts(flat(375), warm(118, 138), 32)),
        "fast_start": base(points=pts(lambda m: 340 if m < 11 else 430, lambda m: 150 if m < 11 else 148, 36)),
        "negative_split": base(points=pts(lambda m: 430 if m < 18 else 395, warm(120, 139), 36)),
        "fatigue": base(type="RACE", plan=None, points=pts(lambda m: 330 + m * 2.2, lambda m: 172 + m * 0.2, 32)),
        "tempo": base(type="TEMPO", plan=plan("TEMPO", 6.0, (345, 362), (157, 175)), points=pts(lambda m: 415 if m < 6 or m > 30 else 345, lambda m: 130 if m < 6 else 163, 34)),
        "tempo_too_easy": base(type="TEMPO", plan=plan("TEMPO", 6.0, (345, 362), (157, 175)), points=pts(flat(410), warm(120, 138), 36)),
        "tempo_easy_no_plan": base(type="TEMPO", plan=None, points=pts(flat(410), warm(120, 138), 36)),
        "tempo_too_hard": base(type="TEMPO", plan=plan("TEMPO", 6.0, (345, 362), (157, 175)), points=pts(flat(315), lambda m: 150 if m < 3 else 186, 30)),
        "tempo_little": base(type="TEMPO", plan=plan("TEMPO", 7.0, (345, 362), (157, 175)), points=pts(lambda m: 340 if 12 < m < 27 else 420, lambda m: 165 if 12 < m < 27 else 143, 45)),
        "intervals_even": base(type="INTERVAL", plan=plan("INTERVAL", 8.0, (300, 320), (175, 198)), points=pts(rep(300, 480, 2, 2), rep(182, 178, 2, 2, out=140), 38, step=2)),
        "intervals_fade": base(type="INTERVAL", plan=plan("INTERVAL", 8.0, (300, 320), (175, 198)), points=pts(lambda m: rep(285 + m * 1.8, 490, 2, 2)(m), rep(178, 160, 2, 2, out=140), 38, step=2)),
        "intervals_mixed": base(type="INTERVAL", plan=None, points=pts(lambda m: rep(330 if int((m - 8) // 4) in (2, 3) else 285, 490, 2, 2)(m), rep(176, 160, 2, 2, out=140), 34, step=2)),
        "intervals_unplanned": base(points=pts(rep(300, 480, 2, 2), rep(172, 160, 2, 2, out=140), 38, step=2)),
        "walk_run": base(points=pts(lambda m: 400 if m % 4 < 3 else 690, lambda m: 141 if m % 4 < 3 else 126, 36, step=2)),
        "much_walking": base(points=pts(lambda m: 400 if m < 16 else 700, lambda m: 142 if m < 16 else 118, 28)),
        "stops": base(points=pts(lambda m: 0 if 10 <= m < 11.5 or 20 <= m < 21 else 408, warm(120, 137), 36)),
        "hilly": base(points=pts(lambda m: 430, warm(122, 141), 38, alt=hill)),
        "aborted": base(points=pts(flat(405), warm(120, 137), 14), plan=plan(km=8.0)),
        "shorter": base(points=pts(flat(405), warm(120, 137), 25), plan=plan(km=5.0)),
        "farther": base(points=pts(flat(410), warm(120, 138), 55), plan=plan(km=5.0)),
        "longest_ever": base(points=pts(flat(410), warm(120, 138), 70), plan=None),
        "record_race": base(type="RACE", plan=None, points=pts(flat(318), warm(150, 182), 28)),
        "warm_and_cool": base(points=pts(**easy), walks=[walk("before"), walk("after")]),
        "warm_too_hard": base(points=pts(**easy), walks=[walk("before", 151)]),
        "warm_no_hr": base(points=pts(**easy), walks=[walk("before", None)]),
        "walk_not_near": base(points=pts(**easy), walks=[{**walk("before"), "gap_min": 300}]),
        "warm_inside": base(points=pts(lambda m: 650 if m < 5 else 405, warm(110, 138), 38)),
        "saved_run_but_walk": base(points=pts(flat(640), flat(112), 40, cad=112)),
        "unwell": base(points=pts(**easy), unwell=True),
        "hr_alarm": base(points=pts(flat(415), flat(172), 32)),
        "new_max_hr": base(type="RACE", plan=None, points=pts(flat(330), warm(160, 199), 20)),
        "low_cadence": base(points=pts(**easy, cad=150)),
        "high_cadence": base(points=pts(**easy, cad=176)),
        "bad_night": base(points=pts(**easy), start_min=1290, daily=DAILY[:-1] + [{"date": DATE, "resting_hr": 70.0, "sleep_min": 290, "bloat_1_5": 5}]),
        "overload": base(points=pts(**easy), loads=LOADS + [{"date": add_days(DATE, -1), "load": 260.0}, {"date": DATE, "load": 90.0}]),
        "third_hard": base(type="TEMPO", plan=plan("TEMPO", 6.0, (345, 362), (157, 175)), plan_days=[], points=pts(flat(350), warm(150, 165), 34), history=HIST[:-1] + [summary("TEMPO", 6, 350, 165, days=d) for d in (4, 2)]),
        "hard_no_plan_left": base(points=pts(flat(345), warm(140, 168), 30), plan_days=[]),
        "hard_tomorrow_hard": base(points=pts(flat(345), warm(140, 168), 30), plan_days=[{"date": add_days(DATE, 1), "type": "RUN", "run_plan": plan("INTERVAL", 7.0, None, None)}]),
        "comeback": base(points=pts(**easy), history=HIST[:5]),
        "speed_goal": base(points=pts(**easy), goal="speed"),
        "sleepy_goal": base(points=pts(**easy), goal=""),
        "small_burn": base(points=pts(flat(420), warm(118, 130), 12), plan=plan(km=1.7)),
        "getting_fitter": base(points=pts(flat(385), warm(120, 133), 34), plan=None),
        "less_efficient": base(points=pts(flat(428), warm(128, 143), 34)),
        "same_hr_faster": base(points=pts(flat(388), warm(125, 140), 34), plan=None),
        "even_plan_ok": base(points=pts(flat(408), flat(134), 33)),
        "long_stride": base(points=pts(flat(392), warm(120, 138), 33, cad=158)),
        # --- hiányos adatok ---
        "first_ever": base(points=pts(**easy), history=[], records={}, loads=[], daily=[], plan=None, plan_days=[], food={}, resting_hr=None, zones=None),
        "second_run_faster": base(points=pts(flat(360), warm(120, 150), 32), history=[summary("EASY", 4.3, 395, 139, 152)], records={}, plan=None),
        "no_hr": base(points=pts(flat(410), None, 35)),
        "no_hr_fast": base(points=pts(flat(330), None, 28)),
        "no_hr_no_zones": base(points=pts(flat(410), None, 35), zones=None, history=[], plan=None),
        "hr_partial": base(points=run.pack([{**p, "hr": p["hr"] if p["t"] > 1300 else None} for p in track(**easy)])),
        "hr_most": base(points=run.pack([{**p, "hr": p["hr"] if p["t"] > 800 else None} for p in track(**easy)])),
        "no_cadence": base(points=pts(**easy, cad=None)),
        "treadmill": base(metrics=summary("EASY", 5, 400, 139)["metrics"], has_route=False),
        "treadmill_bare": base(metrics=run.summary_only({"distance_m": 4000, "duration_s": 1600}), has_route=False, plan=None, history=[], zones=None, food={}, daily=[], loads=[], resting_hr=None),
        "splits_only": base(metrics={**summary("EASY", 5, 372, 152)["metrics"], "splits": splits((350, 148), (355, 152), (372, 153), (385, 154), (398, 155))}, has_route=False),
        "tiny": base(metrics=run.summary_only({"distance_m": 60, "duration_s": 30}), plan=None),
        "ultra": base(type="LONG", plan=plan("LONG", 42.0), metrics={**run.summary_only({"distance_m": 43000, "duration_s": 18103, "avg_hr": 141, "avg_cadence": 160}), "splits": splits(*[(400 + k, 135 + k / 4) for k in range(43)])}),
        "custom_type": base(type="DELETED_TYPE", points=pts(**easy), plan=None),
        "changed_thresholds": base(points=pts(lambda m: 398 if m < 11 else 410, warm(130, 139), 36), history=[], config={"values": {"fast_start_s": 6, "show_top": 3, "cadence_low": 175}}),
    }
    w = dict(type="WALK", plan=None, plan_days=[], records={})
    wh = [summary("WALK", 2 + i * 0.2, 620, 108, 112, 20 - i * 4) for i in range(5)]
    out.update({"w_easy": base(**w, points=pts(flat(620), flat(110), 25, cad=112), history=wh), "w_hard": base(**w, points=pts(flat(540), flat(152), 25, cad=122), history=wh), "w_no_hr": base(**w, points=pts(flat(620), None, 25, cad=112), history=[]),
                "w_unwell": base(**{**w, "unwell": True}, points=pts(flat(620), flat(110), 25, cad=112)), "w_far": base(**w, points=pts(flat(615), flat(110), 60, cad=112), history=wh)})
    b = dict(type="BIKE", plan=None, plan_days=[], records={})
    bh = [{**x, "metrics": {**x["metrics"], "top_kmh": 27.0 + i}} for i, x in enumerate(summary("BIKE", 8 + i, 170, 125, None, 20 - i * 4) for i in range(4))]
    sh = [summary("SWIM", 0.8 + i * 0.1, 1500, None, None, 20 - i * 4) for i in range(4)]
    bike = lambda m: 150 if m < 40 else 95
    out.update({"b_far": base(**b, points=pts(bike, flat(135), 45, cad=None), history=bh), "b_first": base(**b, points=pts(flat(170), None, 30, cad=None), history=[]), "b_unwell": base(**{**b, "unwell": True}, points=pts(flat(170), flat(120), 30, cad=None), history=bh),
                "swim": base(**{**b, "type": "SWIM"}, metrics=run.summary_only({"distance_m": 1000, "duration_s": 1600}), history=sh, has_route=False), "swim_bare": base(**{**b, "type": "SWIM"}, metrics=run.summary_only({"distance_m": 1, "duration_s": 1800, "avg_hr": 128}), history=sh, has_route=False),
                "belt": base(type="TREADMILL", plan=None, metrics=run.summary_only({"distance_m": 5000, "duration_s": 1800, "avg_hr": 141, "avg_cadence": 164}), has_route=False),
                "belt_fast": base(type="TREADMILL", plan=None, metrics=run.summary_only({"distance_m": 5600, "duration_s": 1800}), has_route=False),
                "belt_bare": base(type="TREADMILL", plan=None, metrics=run.summary_only({"distance_m": 1, "duration_s": 1800, "avg_hr": 141}), history=[], has_route=False),
                "alt_jumps": base(points=run.pack([{**p, "alt": 127.0 if 100 <= j < 180 else 150.0} for j, p in enumerate(run.unpack(pts(flat(400), flat(140), 25)))])),
                "too_fast": base(points=pts(flat(140), flat(118), 20, cad=None))})
    return copy.deepcopy(out)


# --- edzések ---
def reps(*r, w=None, rir=2, dur=None):
    return [{"reps": x, "weight_kg": w, "duration_s": dur, "distance_m": None, "rir": rir} for x in r]


def ex(name, sets, history=(), primary=("chest",), pattern="h_push", measure="reps", item=(3, 8, 12)):
    return {"id": name, "name": name, "primary": list(primary), "secondary": [], "pattern": pattern, "measure": measure, "sets": sets, "history": list(history), "item": dict(zip(("sets", "rep_min", "rep_max"), item)) if item else None}


def workouts():
    b = dict(date=DATE, title="A edzés", weight_kg=88.0, recent=[], past=[])
    past = [{"sets": 9, "volume_kg": 1500.0 + i * 20} for i in range(4)]
    legs = dict(primary=("quads", "glutes"), pattern="squat", measure="weight")
    return copy.deepcopy({
        "first": {**b, "exercises": [ex("Fekvőtámasz", reps(12, 10, 9))]},
        "record": {**b, "past": past, "exercises": [ex("Guggolás", reps(12, 12, 12, w=60.0), [reps(10, 10, 9, w=55.0), reps(10, 10, 10, w=55.0)], **legs)], "run_tomorrow": "TEMPO"},
        "stall": {**b, "past": past, "exercises": [ex("Húzódzkodás", reps(5, 4, 3), [reps(6, 5, 4), reps(5, 5, 4), reps(5, 4, 4)], ("lats",), "v_pull")]},
        "worse": {**b, "exercises": [ex("Fekvőtámasz", reps(8, 7, 6, rir=0), [reps(12, 11, 10)])]},
        "same": {**b, "exercises": [ex("Fekvőtámasz", reps(12, 11, 10, rir=4), [reps(13, 11, 10), reps(12, 11, 10)])]},
        "big_volume": {**b, "past": past, "exercises": [ex("Guggolás", reps(15, 15, 15, w=60.0), [reps(15, 15, 15, w=60.0)], **legs)]},
        "small_volume": {**b, "past": past, "exercises": [ex("Guggolás", reps(10, w=60.0), [reps(10, 10, 9, w=60.0)], **legs)]},
        "imbalance": {**b, "exercises": [ex("Fekvőtámasz", reps(12, 12, 12), [reps(12, 12, 12)])], "recent": [{"pattern": "h_push", "primary": ["chest"], "sets": 12}, {"pattern": "h_pull", "primary": ["lats"], "sets": 3}, {"pattern": "squat", "primary": ["quads"], "sets": 12}, {"pattern": "hinge", "primary": ["hamstrings"], "sets": 2}]},
        "unwell_plank": {**b, "unwell": True, "exercises": [ex("Plank", reps(None, None, dur=50, rir=None), [reps(None, None, dur=40)], ("abs",), "core", "time", None)]},
        "empty": {**b, "exercises": []},
        "no_context": {"exercises": [ex("Fekvőtámasz", reps(12, 10, 9, rir=None), item=None)]},
    })


# --- napi, étrend, időszak ---
def days():
    q = dict(today=DATE, runs=[], workouts=[], daily=[], loads=[], log=[])
    r = lambda ds, **k: [{"id": str(d), "date": add_days(DATE, -d), "type": "EASY", "distance_m": 5000.0, "avg_cadence": 165.0, "avg_hr": 140.0, "z2_pace": 410.0, **k} for d in ds]
    ok = {**q, "runs": r((26, 22, 19, 15, 12, 8, 5, 2)), "daily": DAILY, "loads": LOADS, "goal": "fat_loss", "protein_target": 175}
    last = lambda **k: DAILY[:-1] + [{**DAILY[-1], **k}]
    return copy.deepcopy({
        "empty": q, "all_fine": ok, "unwell": {**ok, "daily": last(unwell=1)}, "high_rhr": {**ok, "daily": last(resting_hr=68.0), "plan": {"type": "RUN", "run_plan": {"kind": "INTERVAL"}}}, "low_rhr": {**ok, "daily": last(resting_hr=48.0)}, "bad_night": {**ok, "daily": last(sleep_min=300)},
        "sleepless": {**ok, "daily": [{**d, "sleep_min": 340} for d in DAILY]}, "streak": {**ok, "runs": r((10, 4, 3, 2, 1, 0))}, "km_jump": {**ok, "runs": r((9,), distance_m=6000.0) + r((5, 3, 1), distance_m=9000.0)}, "overload": {**ok, "loads": LOADS + [{"date": DATE, "load": 400.0}]},
        "away": {**ok, "runs": r((26, 20, 12))}, "low_cadence": {**ok, "runs": r((12, 8, 5, 2), avg_cadence=150.0)}, "improving": {**ok, "runs": [{**x, "z2_pace": 440.0 - i * 5} for i, x in enumerate(r((26, 22, 19, 15, 12, 8, 5, 2)))]},
        "protein_bloat_steps": {**ok, "daily": [{**d, "bloat_1_5": 5, "steps": 2500} for d in DAILY], "food": [{"date": add_days(DATE, -d), "kcal": 2000.0, "protein": 90.0} for d in (1, 2, 3)]}, "said": {**ok, "daily": last(resting_hr=68.0), "log": [{"date": add_days(DATE, -2), "rule_id": "A_RHR"}]},
    })


def foods():
    S = lambda *k: [{"code": c, "name": n, "main": m, "kcal": x, "protein": p, "n": int(x > 0)} for (c, n, m), (x, p) in zip((("breakfast", "Reggeli", 1), ("lunch", "Ebéd", 1), ("dinner", "Vacsora", 1), ("extra", "Extra", 0)), k)]
    def d(*k, fiber=26.0, salt=4.0, **kw):
        kc, pr = sum(x for x, _ in k), sum(p for _, p in k)
        return {"date": DATE, "slots": S(*k), "totals": {"kcal": float(kc), "protein": float(pr), "carbs": kc * 0.1, "fat": kc * 0.03, "fiber": fiber, "salt": salt}, "kcal_target": 2200, "protein_target": 170, "goal": "fat_loss", "burn": None, **kw}
    return copy.deepcopy({"empty": d((0, 0), (0, 0), (0, 0), (0, 0)), "empty_no_goal": d((0, 0), (0, 0), (0, 0), (0, 0), kcal_target=None, protein_target=None), "half": d((600, 45), (0, 0), (0, 0), (0, 0), burn=420.0), "on_target": d((600, 55), (850, 60), (740, 58), (0, 0)), "over": d((900, 50), (1200, 60), (1100, 60), (400, 5), salt=9.0),
                          "under": d((400, 50), (500, 60), (500, 55), (0, 0)), "low_protein": d((700, 20), (800, 30), (700, 25), (0, 0), fiber=8.0), "protein_done": d((700, 90), (800, 90), (0, 0), (0, 0)), "one_big": d((100, 5), (300, 15), (1750, 150), (0, 0)), "no_goal": d((600, 45), (700, 50), (0, 0), (0, 0), kcal_target=None, protein_target=None)})


def food_weeks():
    D = lambda ks, p=172.0, f=26.0: [{"date": add_days(DATE, i - len(ks) + 1), "kcal": float(k), "protein": p, "carbs": 200.0, "fat": 60.0, "fiber": f, "salt": 5.0} for i, k in enumerate(ks)]
    b = dict(date=DATE, kcal_target=2200, protein_target=175, weights=[{"date": x["date"], "weight_kg": x["weight_kg"]} for x in DAILY], goal="fat_loss")
    return copy.deepcopy({"none": {**b, "days": []}, "few": {**b, "days": D([2200, 2100])}, "good": {**b, "days": D([2150, 2250, 2200, 2180, 2230, 2210, 2190])}, "over_weekend": {**b, "days": D([3300, 3400, 2300, 2300, 2300, 2250, 2300])}, "under": {**b, "days": D([1500, 1600, 1550, 1500, 1580], 110.0, 9.0)}, "swing": {**b, "days": D([1400, 3000, 1500, 2900, 2200])}, "no_goal": {**b, "kcal_target": None, "protein_target": None, "weights": [], "days": D([2200] * 5)}})


def periods():
    g = dict(primary_goal="fat_loss", kcal_train=2300, kcal_rest=2100, protein_g=175)
    r = lambda ds, km=5.0, z=(300.0, 1500.0, 200.0, 0.0, 0.0), z2=410.0, kind="EASY": [{"date": add_days(DATE, -d), "type": kind, "distance_m": km * 1000, "duration_s": km * 410, "zones_s": list(z) if z else None, "z2_pace": z2} for d in ds]
    old = r((27, 24, 20, 17, 13, 10, 8), z2=422.0)
    wo = [{"date": add_days(DATE, -d), "sets": 18, "volume_kg": 2000.0 + (300 if d < 7 else 0)} for d in (20, 16, 12, 9, 5, 1)]
    fd = lambda k, p, n=6: [{"date": add_days(DATE, -d), "kcal": float(k), "protein": float(p)} for d in range(n)]
    pl = lambda done: [{"date": add_days(DATE, -d), "type": "RUN", "done": k < done} for k, d in enumerate((6, 4, 2, 0))]
    b = dict(date=DATE, days=7, runs=old + r((5, 3, 1)), workouts=wo, loads=LOADS, daily=DAILY, food=fd(2200, 172), goal=g, plan=pl(4), walks=r((2,), 2.0))
    wt = lambda k: [{**d, "weight_kg": 88 + k * (DAILY.index(d) - 27) / 7} for d in DAILY]
    return copy.deepcopy({"good_week": b, "good_month": {**b, "days": 30}, "empty": dict(date=DATE, days=7, runs=[], workouts=[], loads=[], daily=[], food=[], goal=g), "overload": {**b, "loads": LOADS + [{"date": DATE, "load": 500.0}], "runs": old + r((5, 3, 1), 9.0, (0.0, 600.0, 900.0, 600.0, 0.0))}, "slack": {**b, "runs": old + r((3,), 3.0), "loads": LOADS[:-3], "plan": pl(1), "workouts": wo[:4]},
                          "unwell": {**b, "daily": DAILY[:-1] + [{**DAILY[-1], "unwell": 1}]}, "no_hr": {**b, "runs": r((5, 3), z=None, z2=None), "daily": [], "food": []}, "losing_fast": {**b, "daily": wt(-1.6)}, "losing_ok": {**b, "daily": wt(-0.5)}, "stalled": {**b, "daily": wt(0.0)}, "gaining": {**b, "daily": wt(0.6)}, "gaining_goal": {**b, "daily": wt(0.4), "goal": {**g, "primary_goal": "muscle"}},
                          "low_protein": {**b, "food": fd(2200, 110)}, "kcal_over": {**b, "food": fd(2700, 175)}, "kcal_low": {**b, "food": fd(1700, 172)}, "tired": {**b, "daily": [{**d, "resting_hr": 64.0 if i > 20 else 56.0, "sleep_min": 350, "bloat_1_5": 5} for i, d in enumerate(DAILY)]}, "rested": {**b, "daily": [{**d, "resting_hr": 52.0 if i > 20 else 57.0} for i, d in enumerate(DAILY)]}, "km_up": {**b, "runs": r((13, 10, 8)) + r((5, 3, 1), 5.4)}})
