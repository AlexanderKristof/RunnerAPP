"""Közös tesztesetek előállítása: python shared/tools/build_testdata.py

A bemenetek szintetikusak és determinisztikusak; az elvárt kimenetet a Python-mag adja, a Kotlin-tesztek
ezt ellenőrzik. A Python-mag helyességét külön, kézzel számolt értékekkel nézik a desktop/tests tesztjei.
"""
import datetime as dt
import json, math, pathlib, sys

ROOT = pathlib.Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "desktop"))
sys.path.insert(0, str(ROOT / "shared/tools"))
import scenarios  # noqa: E402
from runnerapp.core import api, conf, gpx, run  # noqa: E402
from runnerapp.core.profile import hr_bounds, pace_zones  # noqa: E402

OUT = ROOT / "shared/testdata"
B = hr_bounds(198)
B_K = hr_bounds(198, 58)


def make(minutes, pace_fn, hr_fn, cad=166, step=5, lat0=47.5, lon0=19.04, radius=600, pause=None, alt=True):
    """Kör alakú útvonal; pace_fn(perc) mp/km, hr_fn(perc) ütés/perc. Enyhe, ismételhető zajjal."""
    pts, d, x, seg, t = [], 0.0, 12345, 0, 0.0
    n = int(minutes * 60 / step)
    for i in range(n + 1):
        m = i * step / 60
        x = (x * 1103515245 + 12345) % 2147483648
        noise = (x / 2147483648 - 0.5)
        a = d / radius
        pts.append({"t": round(t, 1), "lat": round(lat0 + radius * math.sin(a) / 111195 + noise * 6e-6, 6),
                    "lon": round(lon0 + radius * (1 - math.cos(a)) / (111195 * math.cos(math.radians(lat0))), 6),
                    "alt": round(110 + 12 * math.sin(a) + noise, 1) if alt else None,
                    "hr": round(hr_fn(m) + noise * 2) if hr_fn else None, "cad": round(cad + noise * 4) if cad else None, "seg": seg})
        p = pace_fn(m)
        d += step / p * 1000 if p else 0
        t += step
        if pause and i == pause:
            seg += 1
            t += 90
    return pts


RUNS = {
    "easy_ok": (make(40, lambda m: 415, lambda m: 128 + min(m, 8) + m * 0.05), "EASY"),
    "easy_too_fast_start": (make(45, lambda m: 365 + m * 1.6, lambda m: 150 + m * 0.45), "EASY"),
    "tempo": (make(35, lambda m: 400 if m < 8 or m > 29 else 335, lambda m: 135 if m < 8 else 166), "TEMPO"),
    "interval": (make(38, lambda m: 420 if m < 10 or m > 32 else (290 if int(m) % 4 < 2 else 480), lambda m: 140 if m < 10 else 172 if int(m) % 4 < 2 else 155), "INTERVAL"),
    "long_drift": (make(80, lambda m: 410 + m * 0.35, lambda m: 134 + m * 0.3, pause=300), "LONG"),
    "walky": (make(30, lambda m: 430 if int(m) % 5 < 3 else (720 if int(m) % 5 == 3 else 0), lambda m: 148), "EASY"),
    "no_hr": (make(25, lambda m: 380 - m * 1.2, None, cad=None, alt=False), "EASY"),
}


def cases():
    P = {k: run.pack(v) for k, (v, _) in RUNS.items()}
    M = {k: run.analyze(v, B, 90) for k, (v, _) in RUNS.items()}
    yield "targets", "user", dict(sex="M", age=22, weight_kg=90, height_cm=183, weekly_sessions=3, primary_goal="fat_loss")
    yield "targets", "female_muscle", dict(sex="F", age=31, weight_kg=61.5, height_cm=168, weekly_sessions=5, primary_goal="muscle")
    yield "targets", "lean_no_deficit", dict(sex="F", age=25, weight_kg=52, height_cm=168, weekly_sessions=4, primary_goal="fat_loss")
    yield "hr_bounds", "max_only", dict(max_hr=198)
    yield "hr_bounds", "karvonen", dict(max_hr=198, resting_hr=58)
    yield "pace_zones", "hard_5k", dict(distance_m=5000, duration_s=1650, avg_hr=184, max_hr=198)
    yield "pace_zones", "easy_run", dict(distance_m=6000, duration_s=2460, avg_hr=145, max_hr=198, resting_hr=58)
    for k in RUNS:
        yield "analyze", k, dict(points=P[k], bounds=B, weight_kg=90)
    yield "analyze", "karvonen_steps", dict(points=P["easy_ok"], bounds=B_K, weight_kg=72.5, steps=6700)
    ps = run.unpack(P["easy_ok"])
    for n, k in dict(partial_hr=0.79, most_hr=0.3).items():
        yield "analyze", n, dict(points=run.pack([{**p, "hr": p["hr"] if j >= len(ps) * k else None} for j, p in enumerate(ps)]), bounds=B, weight_kg=90)
    yield "analyze", "partial_steps", dict(points=P["easy_ok"], bounds=B, weight_kg=90, steps=185)
    yield "analyze", "partial_cadence", dict(points=run.pack([{**p, "cad": 6.0} for p in run.unpack(P["easy_ok"])]), bounds=B, weight_kg=90, steps=185)
    jump = [{**p, "lat": p["lat"] + 0.002} if j == 200 else p for j, p in enumerate(ps)]
    lift = lambda f: [{**p, "alt": 150.0 + f(j)} for j, p in enumerate(ps)]
    yield "analyze", "alt_jumps", dict(points=run.pack(lift(lambda j: -23.0 if 100 <= j < 180 else 0.0)), bounds=B, weight_kg=90)
    yield "analyze", "alt_step", dict(points=run.pack(lift(lambda j: 18.0 if j >= 100 else 0.0)), bounds=B, weight_kg=90)
    for n, pts, sp in (("top_gps_jump", jump, "run"), ("top_sprint", make(20, lambda m: 400 if int(m * 12) % 60 > 5 else 150, None, step=1), "run"), ("top_car", make(12, lambda m: 80 if 3 < m < 8 else 400, None, step=1), "run"), ("top_bike", make(20, lambda m: 170 if m < 15 else 100, None, cad=None), "bike"),
                       ("top_bike_as_run", make(20, lambda m: 170, None, cad=None), "run"), ("top_belt", ps, "treadmill")):
        yield "analyze", n, dict(points=run.pack(pts), bounds=B, weight_kg=90, sport=sp)
    pf = lambda pts=None, **kw: {**dict(sport="run", source="APP_GPS", distance_m=6000.0, duration_s=2400.0, steps=None, avg_hr=150.0, hr_matched=1, hr_floor=B[0], mock=False, odd=False), **({"points": run.pack(pts)} if pts else {}), **kw}
    cut = lambda a, b: [{**p, "cad": None} if a <= j < b else p for j, p in enumerate(ps)]
    for n, x in dict(ok=pf(ps), no_pulse=pf(ps, avg_hr=None), low_pulse=pf(ps, avg_hr=75.0), mock=pf(ps, mock=True), odd=pf(ps, odd=True), gpx=pf(ps, source="GPX"), walk=pf(ps, sport="walk"), short=pf(ps[:40]),
                     few_steps=pf(cut(0, 200)), some_gaps=pf(cut(100, 150)), bike=pf(make(20, lambda m: 170, None, cad=60)), no_cad=pf(cut(0, 9999)), total_steps=pf(cut(0, 9999), steps=6600), few_total=pf(cut(0, 9999), steps=185),
                     holes=pf([p for j, p in enumerate(ps) if j % 100 < 20 or j % 10 == 0]), watch=pf(source="HEALTH_CONNECT", steps=6500), watch_bare=pf(source="HEALTH_CONNECT", steps=None, avg_hr=None), manual=pf(source="MANUAL", steps=6500),
                     belt=pf(sport="treadmill", source="MANUAL", steps=6500), belt_typed=pf(sport="treadmill", source="MANUAL", steps=6500, hr_matched=0), belt_bare=pf(sport="treadmill", source="MANUAL", avg_hr=None, distance_m=0.0)).items():
        yield "proof", n, x
    yield "predict", "mixed", dict(efforts={"400": 98, "1000": 285.4, "3000": 930, "5000": 1610.2})
    yield "predict", "only_1k", dict(efforts={"400": 98, "1000": 285.4})
    yield "same_route", "same", dict(a=P["easy_ok"], b=run.pack(make(39.5, lambda m: 412, None)))
    yield "same_route", "other_place", dict(a=P["easy_ok"], b=run.pack(make(40, lambda m: 415, None, lat0=47.52)))
    yield "z2_trend", "improving", dict(today="2026-06-28", runs=[dict(date=f"2026-0{5 + (i * 6) // 31}-{(i * 6) % 30 + 1:02d}", z2_pace=430 - i * 3) for i in range(9)])
    yield "load", "zones", dict(metrics=dict(zones_s=[600, 1500, 300, 0, 0], duration_s=2400), type="EASY")
    yield "load", "walk", dict(metrics=dict(zones_s=None, duration_s=1233), type="WALK")
    yield "load", "no_hr", dict(metrics=dict(zones_s=None, duration_s=2400), type="TEMPO")
    slim = lambda m: {k: m[k] for k in ("distance_m", "duration_s", "avg_pace", "avg_hr", "avg_cadence", "stride_m", "z2_pace", "efficiency", "decoupling")}
    base = slim(M["easy_ok"])
    hist = [dict(id=f"r{i}", date=f"2026-06-{2 + i * 3:02d}", type="EASY" if i % 3 else "LONG",
                 metrics={**base, "distance_m": 5000 + i * 300, "z2_pace": 432 - i, "avg_cadence": 160 + i % 2, "efficiency": round(base["efficiency"] * (0.97 + i * 0.002), 4)}) for i in range(8)]
    loads = [dict(date=f"2026-06-{d:02d}", load=60 + d % 5 * 10) for d in range(1, 27, 2)]
    ctx = dict(date="2026-06-26", bounds=B, max_hr=198, history=hist, records={"1000": 330.0, "5000": 2070.0}, loads=loads, goal="fat_loss", unwell=False)
    for k, (_, t) in RUNS.items():
        yield "run_report", k, {**ctx, "type": t, "points": P[k]}
    yield "run_report", "high_hr", {**ctx, "type": "EASY", "points": run.pack(make(35, lambda m: 425, lambda m: 163))}
    yield "run_report", "first_run_unwell", {**ctx, "type": "EASY", "points": P["easy_ok"], "history": [], "records": {}, "loads": loads[-1:], "unwell": True}
    yield "run_report", "speed_goal_overload", {**ctx, "type": "EASY", "points": P["easy_ok"], "goal": "speed", "loads": loads + [dict(date="2026-06-25", load=300)]}
    walk = lambda hr: run.pack(make(20, lambda m: 600, hr, cad=115))
    yield "run_report", "walk_easy", {**ctx, "type": "WALK", "points": walk(lambda m: 117)}
    yield "run_report", "walk_hard_unwell", {**ctx, "type": "WALK", "points": walk(lambda m: 155), "unwell": True}
    yield "run_report", "walk_no_hr", {**ctx, "type": "WALK", "points": walk(None)}
    for n, i in scenarios.runs().items():
        yield "run_report", f"sc_{n}", i
    gold = json.loads((OUT / "run_2026-12-22.json").read_text("utf-8"))["input"]
    yield "run_report", "gold", gold
    yield "run_facts", "gold", gold
    for n in ("intervals_fade", "long_drift_hot", "warm_and_cool", "hilly", "no_hr", "treadmill_bare"):
        yield "run_facts", n, scenarios.runs()[n]
    for fn, xs in (("workout_report", scenarios.workouts()), ("daily_advice", scenarios.days()), ("food_report", scenarios.foods()), ("food_week", scenarios.food_weeks()), ("period_report", scenarios.periods())):
        for n, i in xs.items():
            yield fn, f"sc_{n}", i
    facts = {"a": 5, "b": 2.5, "n": None, "t": "EASY", "l": ["x", "y"], "d": {"k": -3, "flag": True, "s": 754.4}, "day": "2026-12-22"}
    yield "rule_engine", "nyelv", dict(facts=facts, exprs=["a > 3 and b <= 2.5", "a + b * 2 - 1", "(a + b) / 2", "n > 1 or d.flag", "not n", "has(n)", "has(d.k)", "abs(d.k)", "min(a, b)", "max(a, d.k)", "len(l)", "t == 'EASY'", "t != 'LONG'", "a / 0", "missing.key > 1", "n + 1", "d.k < 0 - 2", "in(t, 'EASY', 'LONG')"],
                                       templates=["{a|0} km[[, {n|0} hiányzik]][[ és {b|1}]]", "{n|0}", "{d.s|clock} {d.s|pace}", "{t|type}, {t|Type}", "{day|date}", "{d.k|+0} {b|+1} {b|+2}", "{a|a0} {a|A0} {b * 400|a0} {1|a0} {1000|a0} {2|a0}", "{d.s|min} {453|tens} {90|hour} {l|s}"])
    yield "config", "ures", {}
    yield "config", "felulir", {"values": {"show_top": 99, "even_s": 9, "nincs": 1, "hot_c": "x"}, "lists": {"run_types": [{"code": "EASY", "name": "Laza"}, {"code": "FARTLEK", "name": "Fartlek", "hard": 1, "zone_lo": 3, "zone_hi": 4}, {"code": ""}, 5], "meal_slots": "rossz", "goals": [{"code": "fat_loss", "run_share": 0.7}]}}
    yield "acwr", "normal", dict(loads=loads, today="2026-06-26")
    yield "acwr", "too_short", dict(loads=loads[-3:], today="2026-06-26")
    runs = [dict(id=str(i), date=f"2026-06-{d:02d}", type="EASY", distance_m=km * 1000, avg_cadence=155 + i, avg_hr=140, z2_pace=430 - 4 * i) for i, (d, km) in enumerate([(1, 4), (6, 5), (12, 6), (14, 5), (21, 8), (24, 7), (25, 6)])]
    daily = [dict(date=f"2026-06-{d:02d}", weight_kg=91 - d * 0.06, resting_hr=57 if d < 25 else 66, sleep_min=370 + d, bloat_1_5=4, unwell=0) for d in range(1, 27)]
    wo = [dict(date=f"2026-06-{d:02d}", sets=20, volume_kg=2500.5 + d) for d in (9, 16, 22, 23, 26)]
    adv = dict(today="2026-06-26", runs=runs, workouts=wo, daily=daily, loads=loads + [dict(date="2026-06-26", load=250)], log=[])
    yield "daily_advice", "many", adv
    yield "daily_advice", "not_repeated", {**adv, "log": [dict(date="2026-06-24", rule_id="A_KM_JUMP"), dict(date="2026-06-10", rule_id="A_CADENCE")]}
    yield "daily_advice", "quiet", dict(today="2026-06-26", runs=[], workouts=[], daily=[], loads=[], log=[])
    pr = [dict(date=r["date"], type="EASY", distance_m=r["distance_m"], duration_s=r["distance_m"] * 0.41, zones_s=[300.0, 900.0, 800.0, 200.0, 0.0]) for r in runs]
    food = [dict(date=f"2026-06-{d:02d}", kcal=2150 + d * 5, protein=130 + d % 4) for d in range(20, 27)]
    goal = dict(primary_goal="fat_loss", kcal_train=2300, kcal_rest=2100, protein_g=175)
    rep = dict(date="2026-06-26", days=7, runs=pr, workouts=wo, loads=loads, daily=daily, food=food, goal=goal)
    yield "period_report", "week", rep
    yield "period_report", "month", {**rep, "days": 30}
    yield "period_report", "empty", dict(date="2026-06-26", days=7, runs=[], workouts=[], loads=[], daily=[], food=[], goal=goal)
    st = lambda *r, w=None: [dict(reps=x, weight_kg=w, duration_s=None, distance_m=None, rir=2) for x in r]
    item = lambda s, a, b: dict(sets=s, rep_min=a, rep_max=b)
    ex = [dict(id="sq", name="Goblet guggolás", primary=["quads", "glutes"], secondary=["hamstrings", "abs"], pattern="squat", measure="weight", item=item(3, 15, 20), sets=st(20, 20, 20, w=12.0), history=[st(16, 15, 15, w=12.0), st(18, 17, 16, w=12.0)]),
          dict(id="pu", name="Húzódzkodás", primary=["lats"], secondary=["biceps"], pattern="v_pull", measure="reps", item=item(3, 3, 10), sets=st(5, 4, 3), history=[st(6, 5, 4), st(5, 5, 4), st(5, 4, 4)]),
          dict(id="ps", name="Fekvőtámasz", primary=["chest"], secondary=["triceps", "front_delts"], pattern="h_push", measure="reps", item=item(3, 8, 25), sets=st(22, 20, 18), history=[]),
          dict(id="pl", name="Plank", primary=["abs"], secondary=[], pattern="core", measure="time", item=item(2, 40, 60), sets=[dict(reps=None, weight_kg=None, duration_s=60, distance_m=None, rir=1)] * 2, history=[[dict(reps=None, weight_kg=None, duration_s=50, distance_m=None, rir=1)] * 2])]
    recent = [dict(pattern="h_push", primary=["chest"], sets=9), dict(pattern="v_pull", primary=["lats"], sets=3), dict(pattern="squat", primary=["quads", "glutes"], sets=10), dict(pattern="hinge", primary=["hamstrings"], sets=2)]
    yield "workout_report", "mixed", dict(exercises=ex, recent=recent, max_weight=12.0)
    yield "workout_report", "no_limit", dict(exercises=ex[:1], recent=[])
    for n, (it, last, me, mw) in {"start": (item(3, 8, 12), [], "weight", None), "up": (item(2, 8, 12), st(12, 12, w=20.0), "weight", None), "down": (item(2, 8, 12), st(6, 5, w=22.5), "weight", None),
                                  "bw_top": (item(3, 5, 10), st(10, 10, 10), "reps", None), "bw_low": (item(3, 5, 10), st(3, 2, 2), "reps", None), "mid": (item(3, 8, 12), st(11, 10, 9, w=12.0), "weight", 12.0)}.items():
        yield "progression", n, dict(item=it, last=last, measure=me, max_weight=mw)
    zones = pace_zones(1700)
    tpl = {c: f"id-{c}" for c in ("A", "B", "UPPER", "LOWER", "PUSH", "PULL", "LEGS")}
    H = dict(weeks_km=[12.0, 13.5, 14.0, 15.0], last_run_km=5, longest_km=7.5, completion=1.0, easy_too_hard=False, improving=True, unwell=False, acwr=1.05, week_index=1)
    g0 = dict(week_start="2026-06-29", mode="BOTH", goal="fat_loss", available_days=[1, 2, 3, 4, 6], minutes=60, zones=zones, bounds=B, templates=tpl, history=H, edited=[])
    yield "generate_plan", "fat_loss", g0
    yield "generate_plan", "speed_run_only", {**g0, "mode": "RUN", "goal": "speed", "available_days": [1, 2, 4, 6, 7], "history": {**H, "week_index": 2}}
    yield "generate_plan", "strength_only", {**g0, "mode": "STRENGTH", "goal": "muscle", "available_days": [1, 2, 3, 4, 5, 6, 7]}
    yield "generate_plan", "beginner", {**g0, "goal": "endurance", "history": {**H, "weeks_km": [0, 0, 0, 0], "longest_km": 0, "last_run_km": 3, "week_index": 0, "improving": False}}
    yield "generate_plan", "unwell", {**g0, "goal": "race", "history": {**H, "unwell": True}}
    yield "generate_plan", "sport_edited", {**g0, "goal": "sport", "history": {**H, "week_index": 4, "improving": False, "easy_too_hard": False}, "edited": [dict(date="2026-06-30", type="REST")]}
    yield "generate_plan", "cutback", {**g0, "goal": "endurance", "history": {**H, "week_index": 3}}
    br = lambda a, b, m: dict(date_from=a, date_to=b, mode=m)
    yield "generate_plan", "break_all", {**g0, "breaks": [br("2026-06-20", "2026-07-10", "OFF")]}
    yield "generate_plan", "break_part", {**g0, "breaks": [br("2026-07-01", "2026-07-10", "OFF")]}
    yield "generate_plan", "break_light", {**g0, "goal": "race", "breaks": [br("2026-06-20", "2026-07-10", "LIGHT")]}
    yield "generate_plan", "break_more", {**g0, "breaks": [br("2026-06-29", "2026-07-05", "MORE")]}
    yield "generate_plan", "return", {**g0, "history": {**H, "weeks_km": [15.0, 0, 0, 0]}, "breaks": [br("2026-06-29", "2026-07-12", "RETURN"), br("2026-06-01", "2026-06-30", "OFF")]}
    yield "generate_plan", "return_unwell", {**g0, "history": {**H, "unwell": True}, "breaks": [br("2026-06-29", "2026-07-12", "RETURN")]}
    yield "holidays", "2026", {"from": "2026-01-01", "to": "2027-04-30"}
    yield "holidays", "2038", {"from": "2038-04-20", "to": "2038-06-20"}
    hr0 = 1798000000 // 3600 * 3600
    hourly = dict(time=[hr0 + 3600 * k for k in range(5)], temperature_2m=[3.1, 4.0, 5.2, None, 6.0], apparent_temperature=[0.5, 1.1, 2.9, 3.0, None], precipitation_probability=[5, 10, 55, 20, None], precipitation=[0, 0, 0.3, 0, 0], wind_speed_10m=[10, 12.5, 14, 15, 9])
    for n, t in dict(first=hr0 + 100, middle=hr0 + 3600 + 1700, null_hour=hr0 + 3 * 3600, last=hr0 + 4 * 3600 + 900, outside=hr0 + 9 * 3600).items():
        yield "weather_at", n, dict(hourly=hourly, t=t)
    for n, x in enumerate((
        "Jó reggelt! Ma dec. 24., csütörtök van. Most 3 fok van, 1 foknak érződik.", "Délután eső várható, a legnagyobb esély 56 százalék, 15 óra körül.",
        "Emlékeztető 17:30-kor: hívd fel anyát!", "dec. 24-én, 24-ig, jan. 1., márc. 2-án, 31-én, dec. 25-ig, okt. 6-tól", "-2 fok, 1720 kcal, 156 bpm, 12–18 óra, 3×10, 2 km, 102 g",
        "B edzés + séta · 45 perc (Zóna 2)", "Könnyű futás, 4,5 km, 6:05–6:50 /km, 10,25 km/h", "2026. dec. 24. 12 345 lépés, 1000 m, 100 %, 20%", "0 és 7, 10, 11, 20, 21, 99, 200, 2222, 301",
        "Egészség, vízszintes, edzéstípus, öltözködés, igazság, húzódzkodás, egyensúly, együtt, technológia.", "Állj meg! Menj, hordj sapkát, tudja, látja, adsz, játszik, hosszú, hossza.",
        "Tempófutás; guggolás, mellékgomb... Wellness, xilofon, quinoa?", "Hosszú azonosító: 12345678", "", "😀 ...")):
        yield "say", str(n), dict(text=x)
    d0, z = 1798066800, 3600  # 2026-12-24 00:00 Budapesten
    day = lambda temps, pcts, mms, snow=None: dict(time=[d0 + 3600 * k for k in range(24)], temperature_2m=temps, precipitation_probability=pcts, precipitation=mms, snowfall=snow or [0] * 24)
    curve = [2, 2, 2, 2, 2, 2, 2, 2, 2.6, 3.4, 4.2, 5, 6, 6.1, 6, 5.8, 5, 4.4, 4, 4, 4, 4, 4, 4]
    wet = day(curve, [0] * 11 + [2, 6, 35, 43, 56, 50, 45, 43, 40, 37, 35, 35, 45], [0] * 14 + [0.08, 0.32, 0.29] + [0.1] * 7)
    for n, hr in dict(morning=9, noon=12.5, evening=20, late=23.9).items():
        yield "day_weather", n, dict(hourly=wet, t=d0 + int(hr * 3600), offset=z)
    yield "day_weather", "dry", dict(hourly=day(curve, [5] * 24, [0] * 24), t=d0 + 7 * 3600, offset=z)
    yield "day_weather", "morning_rain", dict(hourly=day(curve, [80] * 10 + [0] * 14, [0.5] * 10 + [0] * 14), t=d0 + 6 * 3600 + 60, offset=z)
    yield "day_weather", "snow", dict(hourly=day([-2] * 24, [70] * 24, [0.4] * 24, [0.3] * 24), t=d0 + 8 * 3600, offset=z)
    yield "day_weather", "outside", dict(hourly=wet, t=d0 + 90000, offset=z)
    wd = api.call("day_weather", dict(hourly=wet, t=d0 + 9 * 3600, offset=z))
    yield "outfit", "day", dict(now=dict(temp=3.4, feels=1.0, wind=10, rain_pct=0, rain=0), past=[], today="2026-12-24", plan="Könnyű futás, 4 km", day=wd)
    now = dict(temp=9.2, feels=7.4, wind=12, rain_pct=10, rain=0)
    old = lambda d, t, f=None: dict(date=d, temp=t, feels=t - 1, feel=f)
    for n, i in dict(first=dict(now=now), yesterday=dict(now=now, past=[old("2026-12-10", 6, 1), old("2026-12-21", 1.0, 1)], name="Alex", plan="Könnyű futás, 5 km"), cold=dict(now=dict(temp=-3, feels=-8, wind=32), past=[old("2026-12-18", 6, -1)]),
                     hot=dict(now=dict(temp=29, feels=31, rain_pct=60), past=[old("2026-12-22", 30)]), rain=dict(now=dict(temp=12, rain=0.4, rain_pct=90), past=[dict(date="2026-12-01", temp=None, feels=None, feel=1), old("2026-12-20", 13, 0)])).items():
        yield "outfit", n, dict(i, today="2026-12-22")
    ALL = [{k: f[k] for k in ("id", "name", "category", "kcal_100g", "protein_100g", "carbs_100g", "fat_100g", "fiber_100g", "salt_100g", "allowed")} for f in json.loads((ROOT / "shared/seed/foods.json").read_text("utf-8"))["foods"]]
    used = " | ".join(x["items"] for x in conf.items("meal_ideas"))
    ALL = [{**f, "allowed": int(f["name"] != "Túró Rudi")} for f in ALL if f["name"] in used]
    for sd, kc, pr in ((1, 2300, 175), (2, 2100, 175), (20261222, 1700, 110), (5, 3200, 150)):
        yield "day_ideas", f"seed{sd}", dict(foods=ALL, kcal=kc, protein=pr, seed=sd)
    yield "day_ideas", "nothing", dict(foods=ALL[:1], kcal=2000, protein=100, seed=1)
    for sd, sl in ((1, "breakfast"), (2, "snack2"), (3, "dinner"), (4, "extra")):
        yield "meal_idea", sl, dict(foods=ALL, slot=sl, kcal=520, seed=sd, exclude=["i1", "i2"])
    sr = lambda d, km, p, w=False: dict(date=d, distance_m=km * 1000, duration_s=km * p, walk=w)
    yield "shoe", "new", dict(name="Pegasus", start_km=0, runs=[])
    yield "shoe", "milestone", dict(name="Pegasus", start_km=80, runs=[sr("2026-12-01", 8.2, 372), sr("2026-12-05", 5, 340), sr("2026-12-07", 3, 700, True), sr("2026-12-20", 6.1, 365)])
    def zz(start, minutes, *st):
        a, xs = 0, []
        for n, k in st:
            xs.append(dict(a=a, b=a + n, s=k))
            a += n
        end = dt.datetime.fromisoformat(start) + dt.timedelta(minutes=minutes)
        return dict(start=start, end=end.isoformat(timespec="minutes"), minutes=minutes, stages=xs)
    good = zz("2026-12-21T23:10", 470, (12, "awake"), (95, "light"), (60, "deep"), (70, "light"), (45, "rem"), (8, "awake"), (80, "light"), (40, "deep"), (55, "rem"), (5, "awake"))
    rough = zz("2026-12-22T01:35", 330, (40, "awake"), (120, "light"), (35, "awake"), (20, "deep"), (4, "awake"), (100, "light"), (11, "rem"))
    plain = zz("2026-12-20T22:58", 400, (380, "sleep"), (20, "awake"))
    for n, m, x in (("good", 445, good), ("rough", 251, rough), ("no_phases", 380, plain), ("nap", 480, good), ("no_stages", 400, zz("2026-12-20T22:58", 400)), ("by_hand", 420, None), ("nothing", None, None), ("all_awake", 5, zz("2026-12-20T22:58", 30, (30, "awake")))):
        yield "sleep_night", n, dict(sleep_min=m, sleep=x)
    dd = lambda n, m, x: dict(date=f"2026-12-{22 - n:02d}", sleep_min=m, sleep=x)
    yield "sleep_summary", "mixed", dict(date="2026-12-22", days=[dd(0, 445, good), dd(1, 251, rough), dd(2, 380, plain), dd(3, 430, None), dd(4, None, None), dd(20, 100, None)])
    yield "sleep_summary", "steady", dict(date="2026-12-22", days=[dd(n, 445 + n, good) for n in range(6)])
    yield "sleep_summary", "rough", dict(date="2026-12-22", days=[dd(n, 251, rough) for n in range(4)])
    yield "sleep_summary", "few", dict(date="2026-12-22", days=[dd(0, 430, None)])
    yield "sleep_summary", "empty", dict(date="2026-12-22", days=[])
    yield "shoe", "one", dict(name="Pegasus", start_km=None, runs=[sr("2026-12-01", 2.5, 372)])
    q = dict(today="2026-12-17", freq="month", answered=[], last="2026-12-16", breaks=[], since="2026-10-02", plan=[dict(date="2026-12-15", type="RUN", done=False), dict(date="2026-12-16", type="RUN", done=True), dict(date="2026-12-26", type="WORKOUT", done=False)])
    yield "questions", "all", q
    yield "questions", "answered", {**q, "answered": ["plan:2026-12-01", "missed:2026-12-15"]}
    yield "questions", "weekly_off", {**q, "freq": "week", "breaks": [br("2026-12-10", "2027-01-05", "OFF")]}
    yield "questions", "away", {**q, "last": "2026-11-20", "freq": "off"}
    yield "questions", "fresh", {**q, "last": None, "since": None, "plan": []}
    week = api.call("generate_plan", g0)["days"]
    yield "reschedule", "moves", dict(days=week, today="2026-07-02", done=["2026-06-30"], available=[1, 2, 3, 4, 5, 6, 7])
    yield "reschedule", "drops", dict(days=week, today="2026-07-05", done=[], available=[1, 2, 3, 4, 6])
    keep = ("id", "name", "category", "kcal_100g", "protein_100g", "carbs_100g", "fat_100g", "fiber_100g", "salt_100g", "portion_label", "favorite", "allowed")
    foods = [{k: f[k] for k in keep} for f in json.loads((ROOT / "shared/seed/foods.json").read_text("utf-8"))["foods"]]
    by = {f["name"]: f for f in foods}
    items = [dict(food=by[n], grams=g) for n, g in (("Csirkemell filé, nyers", 200.0), ("Fehér rizs, nyers", 80.0), ("Brokkoli", 150.0), ("Olívaolaj", 10.0))]
    head = ["Dátum", "Nap", "Edzés", "Részletek", "Séta / mozgás", "Reggeli", "Tízórai", "Ebéd", "Uzsonna", "Vacsora", "Extra", "kcal", "Fehérje (g)", "Edzés kész? (x)", "Lépésszám", "Reggeli súly (kg)", "Közérzet / puffadás (1–5)", "Megjegyzés"]
    book = [dict(name="Napi terv", rows=[["Minta terv"], [], head,
                 ["46400", "Hétfő", "A edzés (könnyített)", "2 sorozat/gyakorlat", "30 perc séta", "X1", "", "x2+", "", "X3 + X1", "BAN", "", "", "x", "10500", "80,4", "2", "Jól ment"],
                 ["2027-01-13", "Kedd", "Futás 4,5 km + gyorsítások", "6:50–6:30/km, pulzus 130–145; a végén 4×20 mp laza gyorsítás", "", "X9"],
                 ["46402.0", "Szerda", "Szakaszos futás ~6 km", "3×(3 perc 5:50–6:00/km, pulzus max ~160)"], ["46403", "", "Pihenőnap"], ["46404", "", "Úszás"], ["46405", "", "Hosszú futás"], ["", "", "", "", "Átlag"]]),
            dict(name="Etkezesek", rows=[["Kód", "Típus", "Mit egyél", "kcal", "Fehérje (g)"], ["X1", "Reggeli", "2 tojás", "300", "20"], ["X2+", "Ebéd", "Csirke rizzsel", "700.5", "50"], ["X3", "Vacsora", "", "400"], ["BAN", "Extra", "Banán", "105", "1"], [], ["Megjegyzés:", "", "becslés"]]),
            dict(name="Edzesek", rows=[["Edzés", "Gyakorlat", "Sorozat × ismétlés", "Megjegyzés"], ["A", "Guggolás vagy lábtoló", "3×8 lábanként", "Lassan"], ["", "Plank", "3×40 mp"], ["B", "Evezés", "3x8-10"], ["Szabályok"], ["Pihenő", "2 perc"]])]
    yield "plan_file", "full", dict(sheets=book)
    for t in ("2027-01-10", "2027-01-16", "2027-02-01"):
        yield "plan_summary", t, dict(data=api.call("plan_file", dict(sheets=book)), today=t)
    both = [dict(name="Terv", rows=[head, ["46400", "", "Futás 4 km + otthoni A edzés", "Futás: 4 km Z2: 6:30–6:50/km. Otthoni edzés: 2 sorozat/gyakorlat", "20 perc séta"], ["46401", "", "Futás 4 km", "Délelőtt, Z2; a végén 4×20 mp laza gyorsítás"],
                 ["46402", "", "Futás 4 km", "4 km Z2: 6:30–6:50/km. Otthoni edzés: B, 3 sorozat"], ["46403", "", "Futás 4 km", "6:45–7:00/km, nincs edzés"], ["46404", "", "Futás 5 km", "Este otthoni edzés"], ["46405", "", "Hosszú futás 8 km", "Séta edzés után"], ["46406", "", "Otthoni edzés", "Edzés (B)"]]), book[2]]
    one = [dict(name="Terv", rows=[head, ["46400", "", "Futás 4 km", "Otthoni edzés: 2 sorozat"], ["46401", "", "Futás és otthoni edzés", ""]]), dict(name="Edzesek", rows=[["Edzés", "Gyakorlat", "Sorozat"], ["Otthoni", "Guggolás", "3×8"]])]
    for n, b in (("run_and_workout", both), ("one_workout", one)):
        yield "plan_file", n, dict(sheets=b)
        yield "plan_summary", n, dict(data=api.call("plan_file", dict(sheets=b)), today="2027-01-10")
    yield "plan_file", "no_plan", dict(sheets=book[1:])
    yield "plan_file", "empty", dict(sheets=[])
    exs = [dict(id=e["id"], name=e["name"], name_en=e["name_en"]) for e in json.loads((ROOT / "shared/seed/exercises.json").read_text("utf-8"))["exercises"]]
    for n in ("Guggolás vagy lábtoló", "Fekvenyomás", "Döntött törzsű evezés", "Román felhúzás", "Vállból nyomás kézisúlyzóval", "Plank", "Bolgár guggolás", "Ferde pados nyomás kézisúlyzóval", "Mellhez húzás", "Hip thrust", "Combhajlítás gépen", "Oldalemelés", "Pallof press", "Sárkányrepülés"):
        yield "match_exercise", n, dict(name=n, exercises=exs)
    me = [dict(id=e["id"], name=e["name"], name_en=e["name_en"], measure=e["measure_type"]) for e in json.loads((ROOT / "shared/seed/exercises.json").read_text("utf-8"))["exercises"]]
    mine = [e["id"] for e in me if e["name"] in ("Goblet guggolás", "Fekvőtámasz", "Plank")]
    for s in ("Megvolt az edzés", "Figyelsz? Megcsináltam a mai edzést!", "tegnap edzettem 45 percet", "fél órát edzettem", "az edzést letudtam, másfél óra volt", "nem csináltam meg az edzést", "mikor volt edzés?", "holnap edzettem volna", "Két tojást ettem",
              "fekvőtámasz háromszor tizenkettő", "3x12 fekvőtámasz", "Csináltam 3 sorozat fekvőtámaszt 12 ismétléssel és 4x10 guggolást 20 kilóval", "fekvő támasz 3x12 guggolás 4x10 20 kilóval plank 3x45 másodperc", "húsz fekvőtámaszt csináltam",
              "fekvőtámasz 12, 10, 8", "plank két perc", "Tegnapelőtt guggolás négyszer tíz 12,5 kg-mal, plank háromszor egy perc", "4x10 guggolás 20 kiló 3x15 fekvőtámasz", "guggolás 3-szor 15 és 3x20 hasprés", "zumba 3x12", "guggolás négyszer tíz 20 kilóval és zumba 3x12", "hát guggoltam", "szólj 5-kor hogy 20 fekvőtámasz",
              "háromszor negyvenöt másodperc plankot nyomtam és tíz burpee-t", "30 perces edzés megvolt", "Farmer séta 3x40 méter 24 kilóval", ""):
        yield "work_talk", s or "ures", dict(text=s, exercises=me, mine=mine)
    it = dict(sets=3, rep_min=8, rep_max=12)
    yield "work_planned", "first", dict(item=it, last=[], measure="reps")
    yield "work_planned", "last", dict(item=it, last=[dict(reps=11, weight_kg=20.0), dict(reps=9, weight_kg=20.0)], measure="weight")
    yield "work_planned", "time", dict(item=dict(sets=2, rep_min=30, rep_max=45), last=[], measure="time")
    yield "work_planned", "distance", dict(item=dict(sets=2, rep_min=30, rep_max=40), last=[dict(distance_m=50.0)], measure="distance")
    its = [dict(it, rest_s=90, measure="reps"), dict(sets=3, rep_min=30, rep_max=45, rest_s=60, measure="time", both=True), dict(sets=2, rep_min=30, rep_max=40, rest_s=60, measure="distance")]
    for n, x in dict(items=dict(items=its), past=dict(items=its, past=[3.0, 41.0, 52.5, 47.0]), one=dict(items=its, past=[41.0]), run=dict(km=5.0, pace=[390, 420]), both=dict(items=its, km=4.0, pace=[390, 420]), nothing=dict()).items():
        yield "time_need", n, x
    yield "food_total", "e1", dict(items=items)
    yield "recipe", "e1", dict(items=items)
    yield "shopping", "twice", dict(items=items + items[:2])
    names = ("Csirkemell filé, nyers", "Tonhal sós lében, lecsöpögtetve", "Pulykamell filé, nyers", "Tojás, egész", "Skyr natúr", "Túró, zsírszegény", "Cottage cheese light", "Fehér rizs, nyers", "Burgonya, nyers", "Bulgur, nyers",
             "Pirítós (toast) kenyér", "Zabpehely", "Paradicsom", "Brokkoli", "Paprika, TV", "Banán", "Alma", "Olívaolaj", "Mandula", "Gulyásleves")
    some = [by[n] for n in names]
    for sd in (1, 2, 20261222):
        yield "generate_day", f"seed{sd}", dict(foods=some, kcal=2200, protein=175, seed=sd)
    yield "generate_day", "fixed", dict(foods=some, kcal=2300, protein=170, seed=5, fixed=[dict(slot="lunch", food_id=by["Pulykamell filé, nyers"]["id"])])
    yield "generate_day", "impossible", dict(foods=some[:3], kcal=2300, protein=170, seed=5)
    yield "gpx_parse", "roundtrip", dict(text=gpx.export("2026-06-26T06:00:00.000000Z", RUNS["long_drift"][0][295:310], "Teszt & futás"))
    yield "gpx_parse", "tcx", dict(text="""<?xml version="1.0"?><TrainingCenterDatabase xmlns="http://www.garmin.com/xmlschemas/TrainingCenterDatabase/v2"><Activities><Activity Sport="Running"><Lap><Track>
<Trackpoint><Time>2026-06-26T06:00:00Z</Time><Position><LatitudeDegrees>47.5</LatitudeDegrees><LongitudeDegrees>19.04</LongitudeDegrees></Position><AltitudeMeters>110.5</AltitudeMeters><HeartRateBpm><Value>131</Value></HeartRateBpm><Cadence>82</Cadence></Trackpoint>
<Trackpoint><Time>2026-06-26T06:00:05Z</Time><Position><LatitudeDegrees>47.5001</LatitudeDegrees><LongitudeDegrees>19.0401</LongitudeDegrees></Position><HeartRateBpm><Value>133</Value></HeartRateBpm></Trackpoint>
</Track></Lap></Activity></Activities></TrainingCenterDatabase>""")


def main():
    OUT.mkdir(exist_ok=True)
    by_fn = {}
    for fn, name, inp in cases():
        inp = json.loads(json.dumps(inp))
        by_fn.setdefault(fn, []).append({"name": name, "input": inp, "expected": json.loads(json.dumps(api.call(fn, inp)))})
    for fn, cs in by_fn.items():
        (OUT / f"{fn}.json").write_text("[\n" + ",\n".join(json.dumps(c, ensure_ascii=False) for c in cs) + "\n]\n", "utf-8")
    print(sum(map(len, by_fn.values())), "eset,", len(by_fn), "függvény")


if __name__ == "__main__":
    main()
