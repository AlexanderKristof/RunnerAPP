"""Tények az edzés-, napi, étrend- és időszaki elemzéshez. A szabályok a shared/coach/rules.json-ban vannak."""
from . import conf
from .run import z2_trend
from .runfacts import acwr
from .util import add_days, days_between, mean, rint, rnd, sd

v = conf.v


def baseline(xs):
    return {"mean": mean(xs), "sd": sd(xs), "n": float(len(xs))} if len(xs) >= v("baseline_min") else None


# --- edzés ---
def workout(i, exercises):
    """exercises: [{name, unit, pr, best, old_best, n, score, prev, pct, trail, stall, stall_from, rir, sets}] – strength.workout_report számolja."""
    sets, vol = sum(e["sets"] for e in exercises), sum(e["volume_kg"] for e in exercises)
    past = i.get("past") or []  # [{sets, volume_kg, duration_s?}] ugyanebből a sablonból
    pv, ps = [p["volume_kg"] for p in past if p.get("volume_kg")], [float(p["sets"]) for p in past if p.get("sets")]
    b = baseline(pv)
    better, worse = [e for e in exercises if e["pct"] is not None and e["pct"] > v("better_pct")], [e for e in exercises if e["pct"] is not None and e["pct"] < -v("worse_pct")]
    rir = [r for e in exercises for r in e["rirs"]]
    push = sum(x["sets"] for x in i.get("recent") or [] if x["pattern"] in ("h_push", "v_push"))
    pull = sum(x["sets"] for x in i.get("recent") or [] if x["pattern"] in ("h_pull", "v_pull"))
    ham, quad = (sum(x["sets"] for x in i.get("recent") or [] if m in x["primary"]) for m in ("hamstrings", "quads"))
    planned = sum(e["planned"] for e in exercises)
    return {"title": i.get("title") or "Edzés", "sets": float(sets), "volume": vol, "duration_s": i.get("duration_s"), "exercises": float(len(exercises)), "list": exercises, "prs": [e for e in exercises if e["pr"]], "stalls": [e for e in exercises if e["stall"]],
            "better": [e["name"] for e in better], "worse": [e["name"] for e in worse], "better_n": [f"{e['name']}: +{rint(e['pct'])}%" for e in better], "worse_n": [f"{e['name']}: {rint(e['pct'])}%" for e in worse], "compared": float(sum(e["pct"] is not None for e in exercises)),
            "vol_base": b, "vol_pct": (vol / b["mean"] - 1) * 100 if b and b["mean"] else None, "vol_high": bool(b) and vol > b["mean"] + max(v("baseline_sd") * b["sd"], 0.1 * b["mean"]), "vol_low": bool(b) and vol < b["mean"] - max(v("baseline_sd") * b["sd"], 0.1 * b["mean"]), "sets_base": mean(ps),
            "rir": mean(rir), "no_rir": not rir, "first": not past and all(e["n"] == 0 for e in exercises), "planned": float(planned), "unfinished": planned > 0 and sets < 0.75 * planned, "unwell": bool(i.get("unwell")),
            "push": push, "pull": pull, "need_pull": push >= v("push_min_sets") and pull < v("pull_ratio") * push, "ham": ham, "quad": quad, "need_ham": quad >= v("quad_min_sets") and ham < v("ham_ratio") * quad,
            "protein": rint((i.get("weight_kg") or v("default_weight")) * v("meal_protein_kg") / 5) * 5.0, "run_tomorrow": i.get("run_tomorrow"), "legs": any(m in ("quads", "hamstrings", "glutes") for e in exercises for m in e["primary"])}


# --- napi adatok ---
def daily(i):
    today = i["today"]
    ago = lambda x: days_between(x["date"], today)
    runs, ds = [r for r in i["runs"] if ago(r) >= 0], [d for d in i["daily"] if 0 <= ago(d) <= v("baseline_days")]
    get = lambda k, a, b: [d[k] for d in ds if d.get(k) and a <= ago(d) < b]
    rhr, cur = get("resting_hr", 2, 9999), get("resting_hr", 0, 2)
    lim = max(v("rhr_delta"), v("rhr_sd") * sd(rhr)) if rhr else None
    km = lambda a, b: sum(r["distance_m"] for r in runs if a <= ago(r) < b) / 1000
    km7, prev7 = km(0, 7), km(7, 14)
    a = acwr(i["loads"], today)
    active, streak, k = {r["date"][:10] for r in runs} | {w["date"][:10] for w in i["workouts"] if w["sets"] >= v("workout_day_sets")}, 0, 0
    while add_days(today, -k) in active or (k == 0 and add_days(today, -1) in active):
        streak += add_days(today, -k) in active
        k += 1
    last = min([ago(x) for x in [*runs, *i["workouts"]] if ago(x) >= 0], default=None)
    slp, sbase, night = get("sleep_min", 0, 7), get("sleep_min", 7, 9999), get("sleep_min", 0, 1)
    cads = [r["avg_cadence"] for r in runs if r.get("avg_cadence") and conf.run_type(r["type"])["steady"]][-3:]
    tr = z2_trend(runs, today)
    w7, w14 = mean(get("weight_kg", 0, 7)), mean(get("weight_kg", 7, 14))
    bl, st = get("bloat_1_5", 0, 3), get("steps", 1, 8)
    food = [x for x in i.get("food") or [] if 0 < ago(x) <= 3 and x["kcal"] > 0]
    pt = i.get("protein_target")
    p = i.get("plan") or {}
    kind = (p.get("run_plan") or {}).get("kind") if p.get("type") == "RUN" else None
    out = {"unwell": any(d.get("unwell") for d in ds if ago(d) <= 1), "rhr": cur[-1] if cur else None, "rhr_base": mean(rhr), "rhr_high": bool(cur) and len(rhr) >= v("rhr_min_n") and cur[-1] - mean(rhr) >= lim, "rhr_low": bool(cur) and len(rhr) >= v("rhr_min_n") and mean(rhr) - cur[-1] >= lim,
           "km7": km7, "prev7": prev7, "km_pct": (km7 / prev7 - 1) * 100 if prev7 > 0 else None, "km_jump": prev7 >= v("km_jump_min") and km7 > (1 + v("km_jump_pct") / 100) * prev7, "ratio": a["ratio"], "over": a["ratio"] is not None and a["ratio"] > v("acwr_high"),
           "streak": float(streak), "last_days": float(last) if last is not None else None, "sleep7": mean(slp) if len(slp) >= 3 else None, "sleep_n": float(len(slp)), "sleep_base": mean(sbase), "night": night[-1] if night else None, "sleep_drop": bool(night) and len(sbase) >= 5 and night[-1] <= mean(sbase) - v("sleep_drop_min"),
           "cads": [float(rint(c)) for c in cads] if len(cads) == 3 else None, "cad_low": len(cads) == 3 and max(cads) < v("cadence_low"), "z2_trend": tr, "w7": w7, "w14": w14, "dw": w7 - w14 if w7 and w14 else None, "loss": i.get("goal") == "fat_loss", "bloat": mean(bl), "bloat_high": bool(bl) and mean(bl) >= v("bloat_high"),
           "steps": mean(st), "food_n": float(len(food)), "protein": mean([x["protein"] for x in food]), "protein_target": pt, "protein_low": bool(pt) and len(food) >= 2 and mean([x["protein"] for x in food]) < v("protein_low_pct") / 100 * pt, "plan": p.get("type"), "kind": kind, "plan_hard": bool(kind) and bool(conf.run_type(kind)["hard"]),
           "no_weight": not get("weight_kg", 0, 7), "no_sleep": not slp, "no_rhr": not cur and not rhr, "no_food": not food, "empty": not runs and not i["workouts"]}
    out["tired"] = out["unwell"] or out["rhr_high"] or out["over"] or out["sleep_drop"] or streak >= v("streak_days")
    return out


# --- étrend ---
def food_day(i):
    """i: kcal_target, protein_target, carbs_target?, fat_target?, slots [{code, name, main, kcal, protein, n}], totals, burn?, hour?, goal"""
    t, slots = i["totals"], i["slots"]
    main = [s for s in slots if s["main"]]
    done = [s for s in slots if s["n"]]
    todo = [s for s in main if not s["n"]]
    kt, pt = i.get("kcal_target"), i.get("protein_target")
    tol = v("kcal_tol_pct") / 100
    left, pl = kt - t["kcal"] if kt else None, pt - t["protein"] if pt else None
    top = max(done, key=lambda s: s["protein"], default=None)
    full = bool(done) and not todo
    return {"empty": not done, "kcal": t["kcal"], "protein": t["protein"], "carbs": t["carbs"], "fat": t["fat"], "fiber": t.get("fiber"), "salt": t.get("salt"), "kcal_target": kt, "protein_target": pt, "left": left, "protein_left": pl, "over": bool(kt) and t["kcal"] > kt * (1 + tol), "full": full,
            "on_target": bool(kt) and full and abs(t["kcal"] - kt) <= kt * tol, "under": bool(kt) and full and t["kcal"] < kt * (1 - tol), "protein_ok": bool(pt) and t["protein"] >= pt, "todo": [s["name"].lower() for s in todo], "todo_n": float(len(todo)), "per_kcal": max(0.0, left) / len(todo) if todo and left is not None else None,
            "per_protein": max(0.0, pl) / len(todo) if todo and pl is not None else None, "protein_share": t["protein"] * 4 / t["kcal"] * 100 if t["kcal"] else None, "top_slot": top["name"].lower() if top else None, "top_share": top["protein"] / t["protein"] * 100 if top and t["protein"] else None, "meals": float(len(done)), "burn": i.get("burn"), "loss": i.get("goal") == "fat_loss"}


def food_week(i):
    """i: days [{date, kcal, protein, carbs, fat, fiber?, salt?}] (csak naplózott napok), kcal_target, protein_target, weights [{date, weight_kg}], date, goal"""
    ds = i["days"]
    k, p = [d["kcal"] for d in ds], [d["protein"] for d in ds]
    kt, pt = i.get("kcal_target"), i.get("protein_target")
    we = [d["kcal"] for d in ds if days_between("2024-01-01", d["date"]) % 7 >= 5]  # 2024-01-01 hétfő
    wd = [d["kcal"] for d in ds if days_between("2024-01-01", d["date"]) % 7 < 5]
    w = lambda a, b: mean([x["weight_kg"] for x in i.get("weights") or [] if x.get("weight_kg") and a <= days_between(x["date"], i["date"]) < b])
    w1, w0, tol = w(0, 7), w(7, 14), v("kcal_tol_pct")
    pct = (mean(k) / kt - 1) * 100 if k and kt else None
    return {"n": float(len(ds)), "enough": len(ds) >= v("food_days_min"), "kcal": mean(k), "sd": sd(k) if len(k) >= 3 else None, "protein": mean(p), "fiber": mean([d["fiber"] for d in ds if d.get("fiber") is not None]), "salt": mean([d["salt"] for d in ds if d.get("salt") is not None]), "kcal_target": kt, "protein_target": pt, "pct": pct,
            "over": pct is not None and pct > tol, "under": pct is not None and pct < -tol, "protein_pct": mean(p) / pt * 100 if p and pt else None, "weekend": mean(we) - mean(wd) if we and wd else None, "dw": w1 - w0 if w1 and w0 else None, "w1": w1, "w0": w0, "loss": i.get("goal") == "fat_loss", "protein_missing": rint(max(0.0, pt - mean(p)) / 5) * 5.0 if p and pt else None}


# --- heti és havi ---
def period(i):
    end, n = i["date"], i["days"]
    within = lambda x, a=0: a <= days_between(x["date"], end) < a + n
    runs, wo = [r for r in i["runs"] if within(r)], [w for w in i["workouts"] if within(w)]
    ds, fd = [d for d in i["daily"] if within(d)], [f for f in i["food"] if within(f)]
    km = lambda a: sum(r["distance_m"] for r in i["runs"] if within(r, a)) / 1000
    zs = [0.0] * 5
    for r in runs:
        for j, x in enumerate(r.get("zones_s") or []):
            zs[j] += x
    avg = lambda key, a=0: mean([d[key] for d in i["daily"] if within(d, a) and d.get(key)])
    w1, w0 = avg("weight_kg"), avg("weight_kg", n)
    dw = (w1 - w0) / (n / 7) if w1 and w0 else None  # kg/hét
    g, a, tz = i["goal"], acwr(i["loads"], end), sum(zs)
    past = [km(n * j) for j in range(1, 5)]
    past = past[:max([j + 1 for j, x in enumerate(past) if x > 0], default=0)]
    kcal, prot = mean([f["kcal"] for f in fd]), mean([f["protein"] for f in fd])
    target, pt = (g["kcal_train"] + g["kcal_rest"]) / 2, g["protein_g"]
    rhr, rhr0, slp, vol = avg("resting_hr"), avg("resting_hr", n), avg("sleep_min"), sum(w["volume_kg"] for w in wo)
    vol0 = sum(w["volume_kg"] for w in i["workouts"] if within(w, n))
    planned = [p for p in i.get("plan") or [] if within(p) and p["type"] != "REST"]
    z2, z20 = (mean([r["z2_pace"] for r in i["runs"] if within(r, q) and r.get("z2_pace")]) for q in (0, n))
    food_ok = prot is not None and len(fd) >= min(v("food_days_min"), n)
    return {"week": n <= 14, "days": float(n), "runs": float(len(runs)), "walks": float(sum(within(x) for x in i.get("walks") or [])), "walks_n": float(sum(within(x) for x in i.get("walks") or [])) or None, "walk_km": sum(x["distance_m"] for x in i.get("walks") or [] if within(x)) / 1000, "km": km(0), "km_prev": km(n), "km_base": mean(past), "km_base_n": float(len(past)), "km_pct": (km(0) / km(n) - 1) * 100 if km(n) > 0 else None,
            "workouts": float(len(wo)), "sets": float(sum(w["sets"] for w in wo)), "volume": vol, "volume_prev": vol0, "volume_pct": (vol / vol0 - 1) * 100 if vol0 > 0 else None, "empty": not runs and not wo, "unwell": any(d.get("unwell") for d in ds), "ratio": a["ratio"], "acute": a["acute"], "chronic": a["chronic"], "zones": zs,
            "easy_pct": (zs[0] + zs[1]) / tz * 100 if tz > 0 else None, "hard_runs": float(sum(bool(conf.run_type(r["type"])["hard"]) for r in runs)), "longest": max([r["distance_m"] for r in runs], default=0) / 1000 or None, "w1": w1, "w0": w0, "dw": dw, "loss": g["primary_goal"] == "fat_loss", "too_fast": dw is not None and dw < -v("loss_max_pct") / 100 * w0,
            "gain_goal": g["primary_goal"] == "muscle", "kcal": kcal, "protein": prot, "food_n": float(len(fd)), "food_ok": food_ok, "target": target, "protein_target": pt, "protein_low": food_ok and prot < v("protein_low_pct") / 100 * pt, "protein_add": rint((pt - prot) / 5) * 5.0 if prot is not None else None, "kcal_ok": food_ok and abs(kcal - target) <= v("kcal_tol_pct") / 100 * target,
            "kcal_over": food_ok and kcal > target, "rhr": rhr, "rhr0": rhr0, "d_rhr": rhr - rhr0 if rhr and rhr0 else None, "sleep": slp, "sleep_goal": v("sleep_goal_min"), "bloat": avg("bloat_1_5"), "steps": avg("steps"), "planned": float(len(planned)), "done": float(sum(bool(p.get("done")) for p in planned)), "done_pct": sum(bool(p.get("done")) for p in planned) / len(planned) * 100 if planned else None,
            "z2": z2, "z2_gain": z20 - z2 if z2 and z20 else None, "no_weight": w1 is None, "no_food": not fd, "no_hr": bool(runs) and tz == 0, "no_sleep": slp is None, "acwr": a}
