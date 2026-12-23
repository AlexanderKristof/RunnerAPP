"""Bemutató adatok a tesztekhez és a képernyőképekhez."""
import datetime as dt
import math
import random
import uuid

from runnerapp.core import run
from runnerapp.core.util import add_days
from runnerapp.db import iso, uid
from runnerapp.store import Store, dumps, today


def track(km, pace, hr0, seed=1):
    r, out = random.Random(seed), []
    d = t = q = 0.0
    loop = 2600.0

    def pos(x):
        f = x / loop * 2 * math.pi
        rad = loop / (2 * math.pi) * (1 + 0.25 * math.sin(3 * f))
        return 47.5145 + rad * math.sin(f) / 111195, 19.082 + rad * math.cos(f) * 1.4 / (111195 * math.cos(47.5145 * math.pi / 180)), f
    while d < km * 1000:
        la, lo, f = pos(q)
        part = d / (km * 1000)
        v = 1000 / pace * (1.06 - 0.1 * part + 0.05 * math.sin(d / 400)) * (0.45 if 0.55 <= part <= 0.58 else 1)
        out.append({"t": round(t, 1), "lat": la, "lon": lo, "alt": 110 + 14 * math.sin(f), "hr": None if t < 5 else round(hr0 - 22 * math.exp(-t / 90) + 14 * part + 3 * math.sin(d / 300) + r.uniform(-1.5, 1.5)), "cad": round(158 + 8 * math.sin(d / 700) + r.uniform(-2, 2)), "seg": 0})
        n = pos(q + v * 2)
        t += 2
        d += v * 2
        q += v * 2 * (v * 2 / run.haversine(la, lo, n[0], n[1]))
    return out


def onboard(st: Store):
    p = {"sex": "M", "birth_year": dt.date.today().year - 22, "height_cm": 183.0, "sport_history": "", "years_training": 2.0, "weekly_sessions": 5, "resting_hr": 58.0, "max_hr": 198, "max_hr_measured": 0,
         "last_run": dumps({"distance_m": 5000, "duration_s": 2075, "avg_hr": 150}), "injuries": dumps({"points": [], "note": ""}), "available_days": "[1,2,3,4,6]", "minutes_per_day": 60}
    st.db.put("profile", {"id": uid("profile", "me"), **p})
    st.edit_daily(today(), weight_kg=90.0)
    t = st.compute_targets(p, 90.0, "fat_loss")
    st.save_goal({"mode": "BOTH", "primary_goal": "fat_loss", "secondary_goals": '["endurance"]', "target_event": None, "manual_targets": 0, **{k: t[k] for k in ("kcal_train", "kcal_rest", "protein_g", "carbs_g", "fat_g")}})


def runs(st: Store, n=9):
    ids = []
    for i in range(n):
        ago = 25 - 3 * i
        kind, km, pc, hr = (("EASY", 5.2, 385, 146), ("TEMPO", 5.0, 330, 163), ("LONG", 8.3, 382, 147))[i % 3]
        pts = track(km, pc - i * 2, hr, i)
        a = dt.datetime.now(dt.timezone.utc).replace(hour=16, minute=5, second=0, microsecond=0) - dt.timedelta(days=ago)
        rid = str(uuid.uuid4())
        st.db.put("runs", {"id": rid, "start_time": iso(a), "end_time": iso(a + dt.timedelta(seconds=pts[-1]["t"])), "distance_m": 0.0, "duration_s": 0.0, "moving_time_s": 0.0, "run_type": kind, "source": "APP_GPS", "hr_matched": 1, "note": ""})
        st.db.put("run_points", {"id": uid("points", rid), "run_id": rid, "data": run.pack(pts)})
        st.process_run(rid)
        ids.append(rid)
    return ids


def night(i):
    """Egy éjszaka szakaszai; i-től kicsit más."""
    a, xs = 0, []
    for n, k in ((10 + i % 7, "awake"), (60, "light"), (45 - i % 9, "deep"), (50, "light"), (25, "rem"), (8, "awake"), (70, "light"), (35, "deep"), (40 + i % 20, "rem"), (55, "light"), (15, "awake")):
        xs.append({"a": a, "b": a + n, "s": k})
        a += n
    return a, sum(x["b"] - x["a"] for x in xs if x["s"] != "awake"), xs


def sleep(st: Store, n=10):
    import json
    for i in range(n):
        d = dt.date.today() - dt.timedelta(days=i)
        a, m, xs = night(i)
        s = dt.datetime.combine(d - dt.timedelta(days=1), dt.time(23, 5 + i * 5 % 50))
        st.edit_daily(d.isoformat(), sleep_min=m, sleep=json.dumps({"start": s.isoformat(timespec="minutes"), "end": (s + dt.timedelta(minutes=a)).isoformat(timespec="minutes"), "minutes": a, "stages": xs}))


def rest(st: Store):
    f = {x["name"]: x["id"] for x in st.db.rows("foods")}
    for i in range(27, -1, -1):
        d = add_days(today(), -i)
        st.edit_daily(d, weight_kg=round(88.2 + i * 0.07 + 0.5 * math.sin(i * 1.7), 1), steps=8000 + i * 733 % 4000, sleep_min=400 + i * 37 % 80, resting_hr=57.0 + i % 4, bloat_1_5=1 + i % 3)
        if i < 14:
            for slot, n, g in (("breakfast", "Tojás, egész", 165), ("lunch", "Csirkemell filé, nyers", 250), ("lunch", "Fehér rizs, nyers", 110), ("dinner", "Skyr natúr", 400), ("dinner", "Zabpehely", 100)):
                st.db.put("food_logs", {"date": d, "slot": slot, "food_id": f[n], "grams": float(g)})
    for k in range(8):
        code, d = "AB"[k % 2], add_days(today(), -(24 - 3 * k))
        sid = str(uuid.uuid4())
        st.db.put("workout_sessions", {"id": sid, "date": d, "template_id": uid("template", code), "start_time": f"{d}T17:00:00.000000Z", "end_time": f"{d}T17:52:00.000000Z", "note": ""})
        for it in st.db.rows("template_items", "position", template_id=uid("template", code)):
            e = st.db.get("exercises", it["exercise_id"])
            for n in range(it["sets"]):
                tm = e["measure_type"] == "time"
                st.db.put("workout_sets", {"session_id": sid, "exercise_id": e["id"], "set_no": n + 1, "reps": None if tm else 8 + k // 2, "weight_kg": 10.0 if e["measure_type"] == "weight" else None, "duration_s": 40 + 3 * k if tm else None, "rir": 2})


def everything(st: Store):
    onboard(st)
    ids = runs(st)
    rest(st)
    sleep(st)
    st.generate_week()
    return ids
