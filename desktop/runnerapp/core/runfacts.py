"""A futáselemző függvényei. Mindegyik önálló: (bemenet, eddigi tények) -> tények, a REGISTRY sorrendjében futnak.
Hiányzó adatnál None vagy üres tény jön vissza, a rá épülő szabályok ilyenkor egyszerűen nem szólalnak meg."""
from . import conf
from .profile import est_5k, hr_band, pace_zones
from .run import load, pace_at_hr
from .util import add_days, day, days_between, mean, rint, rnd, sd

v = conf.v


def acwr(loads, today):
    """Akut (7 nap) / krónikus (28 nap heti átlaga) terhelés. loads: [{date, load}]"""
    acute = chronic = 0.0
    first = None
    for x in loads:
        a = days_between(x["date"], today)
        if a < 0:
            continue
        first = a if first is None else max(first, a)
        if a < 7:
            acute += x["load"]
        if a < 28:
            chronic += x["load"]
    ok = first is not None and first >= v("acwr_days") and chronic > 0  # rövid múltból félrevezető lenne
    return {"acute": rnd(acute, 1), "chronic": rnd(chronic / 4, 1), "ratio": rnd(acute / (chronic / 4), 2) if ok else None}


def zones_of(m, bounds):
    """(idők zónánként, becsült-e): másodperces pulzus híján a részidők, végül az átlagpulzus alapján becsül."""
    z = m.get("zones_s")
    if z and sum(z) > 0:
        return z, False
    parts = [(s["avg_hr"], s["duration_s"]) for s in m.get("splits") or [] if s.get("avg_hr")] or ([(m["avg_hr"], m["duration_s"])] if m.get("avg_hr") else [])
    if not parts:
        return None, False
    out = [0.0] * 5
    for hr, t in parts:
        out[sum(hr >= b for b in bounds[1:5])] += t
    return out, True


def flat_pace(s):
    """Km-tempó állás nélkül, a szintkülönbség hatását levonva."""
    t = max(1.0, s["duration_s"] - (s.get("stand_s") or 0))
    adj = ((s.get("gain_m") or 0) * v("climb_s") - (s.get("loss_m") or 0) * v("descent_s")) / 10
    return t / s["distance_m"] * 1000 - adj / s["distance_m"] * 1000


def full_splits(m):
    return [s for s in m.get("splits") or [] if s["distance_m"] >= 999]


def fade_of(m):
    """Az utolsó és az első kilométerek átlagtempójának különbsége (pozitív = lassult)."""
    sp = [flat_pace(s) for s in full_splits(m)]
    k = min(int(v("fast_start_kms")), len(sp) // 2)
    return mean(sp[-k:]) - mean(sp[:k]) if k > 0 else None


def base_of(rows, rtype, key, any_run=False):
    """Személyes alapszint: átlag és szórás az utolsó hetek azonos típusú, ha kevés van, hasonló keménységű futásaiból."""
    hard = conf.run_type(rtype)["hard"]
    for same in (True, False):
        xs = [x for r in rows if (r["type"] == rtype if same else conf.run_type(r["type"])["hard"] == hard) and (x := key(r["metrics"])) is not None]
        if len(xs) >= v("baseline_min"):
            return {"mean": mean(xs), "sd": sd(xs), "n": len(xs), "same": same}
    if any_run and not conf.run_type(rtype)["walk"]:  # ami a keménységtől alig függ, az minden futással összevethető
        xs = [x for r in rows if not conf.run_type(r["type"])["walk"] and (x := key(r["metrics"])) is not None]
        if len(xs) >= v("baseline_min"):
            return {"mean": mean(xs), "sd": sd(xs), "n": len(xs), "same": False}
    return None


def km_at(m, km):
    """Egy kilométer helye a futásban – erre ugrik a grafikon és a térkép."""
    t = 0.0
    for s in m.get("splits") or []:
        if s["km"] == km:
            return {"km": km, "from_s": rnd(t, 1), "to_s": rnd(t + s["duration_s"], 1)}
        t += s["duration_s"]
    return None


def span(a, b):
    return {"km": None, "from_s": a["from_s"], "to_s": b["to_s"]} if a and b else None


def pace_for(i, f, hr, ref=None):
    """Várható tempó egy pulzuson: az utóbbi futások közül abból számol, amelyiknek a pulzusa a legközelebb volt hozzá (vagy a ref pulzushoz)."""
    rows = [(f["m"]["pace"], f["m"]["hr"], f["type"]["actual"])] + [((r["metrics"].get("moving_time_s") or r["metrics"]["duration_s"]) / max(1.0, r["metrics"]["distance_m"]) * 1000, r["metrics"].get("avg_hr"), r["type"]) for r in f["hist"][-6:][::-1]]
    rows = [r for r in rows if r[1] and r[2] != "INTERVAL" and not conf.run_type(r[2])["walk"]]
    if not rows:
        return None
    p, h, _ = min(rows, key=lambda r: abs(r[1] - (ref or hr)))
    return pace_at_hr(p, h, hr, i.get("resting_hr"))


def easy_pace(i, f, lo, hi):
    """Könnyű tempósáv: a pulzuszóna felső fele adja, pulzus nélkül a tempózónák."""
    a, b = pace_for(i, f, hi, (lo + hi) / 2), pace_for(i, f, (lo + hi) / 2)
    return [rint(a), rint(b)] if a else None


# --- a futás alapszámai ---
def basics(i, f):
    m = i["metrics"]
    dist, dur = max(1.0, m["distance_m"]), max(1.0, m["duration_s"])
    moving = m.get("moving_time_s") or dur
    hist = [r for r in i.get("history") or [] if 0 <= days_between(r["date"], i["date"]) <= v("baseline_days")]
    return {"distance_m": dist, "km": dist / 1000, "duration_s": dur, "moving_s": moving, "pace": moving / dist * 1000, "raw_pace": dur / dist * 1000, "kmh": dist / moving * 3.6, "hr": m.get("avg_hr"), "max_hr": m.get("max_hr"),
            "cadence": m.get("avg_cadence"), "stride": m.get("stride_m") or (dist / (m["avg_cadence"] * moving / 60) if m.get("avg_cadence") else None), "gain": m.get("elevation_gain_m"), "kcal": m.get("kcal"), "eff": dist / moving * 60 / m["avg_hr"] if m.get("avg_hr") else None,
            "decoupling": m.get("decoupling"), "z2_pace": m.get("z2_pace"), "walk_share": m.get("walk_s", 0) / dur * 100, "walk_s": m.get("walk_s", 0), "top": m.get("top_kmh"), "odd": bool(m.get("odd")), "has_route": bool(i.get("has_route", True)), "splits": len(full_splits(m)), "hist": len(hist)}


# --- 1. futástípus felismerése (a terv-összevetés ezt használja, ezért fut előbb) ---
def run_type(i, f):
    m, b, z = i["metrics"], i["bounds"], f["zones_raw"]
    saved, walk = i["type"], f["m"]["walk_share"]
    reps = m.get("intervals") or []
    slow_walks = bool(reps) and walk >= v("walk_share")
    fast_hr = mean([r["avg_hr"] for r in reps if r.get("avg_hr")])
    walk_run = slow_walks and not (fast_hr and fast_hr >= b[3])
    hard = sum(z[2:]) / sum(z) * 100 if z else None
    kms = [r["metrics"]["distance_m"] for r in i.get("history") or [] if 0 <= days_between(r["date"], i["date"]) <= v("baseline_days") and not conf.run_type(r["type"])["hard"]]
    long = len(kms) >= v("baseline_min") and m["distance_m"] >= v("long_factor") * mean(kms)
    basis, t = "saved", saved
    if not conf.is_run(saved) or m.get("odd"):
        pass
    elif walk > 80:
        basis, t = "pace", "WALK"
    elif reps and not walk_run and (hard is None or hard >= 20):
        basis, t = "intervals", "INTERVAL"
    elif hard is not None:
        basis = "zones"
        t = ("RACE" if saved == "RACE" else saved if conf.run_type(saved)["hard"] else "TEMPO") if hard >= v("tempo_keep_share" if conf.run_type(saved)["hard"] else "tempo_share") else "LONG" if long or saved == "LONG" else "RECOVERY" if z[0] / sum(z) * 100 >= v("recovery_share") and saved == "RECOVERY" else saved if not conf.run_type(saved)["hard"] else "EASY"
    elif i.get("zones"):
        lim = (i["zones"]["tempo"][1] + i["zones"]["easy"][0]) / 2
        basis = "pace"
        fast = f["m"]["pace"] < lim
        t = (saved if conf.run_type(saved)["hard"] else "TEMPO") if fast else ("LONG" if long else "EASY") if conf.run_type(saved)["hard"] else saved
    c = conf.run_type(t)
    if conf.sport(saved) == "treadmill":  # a futópad hely, nem edzéstípus: amilyennek a mérés mutatja, olyan volt
        saved = t
    return {"actual": t, "saved": saved, "basis": basis, "hard": bool(c["hard"]), "hard_share": hard, "walk_run": walk_run, "long": long, "differs": t != saved and bool(c["hard"]) != bool(conf.run_type(saved)["hard"])}


# --- 2. terv kontra valóság ---
def plan_check(i, f):
    p = i.get("plan")
    kind = (p or {}).get("kind") or f["type"]["saved"]
    t, m, c = f["type"], f["m"], conf.run_type(kind)
    out = {"has": bool(p), "type": kind, "source": "plan" if p else "saved", "hard": bool(c["hard"])}
    pc, hr, km = (p or {}).get("pace"), (p or {}).get("hr"), (p or {}).get("distance_km")
    pc, hr = pc if pc and kind != "INTERVAL" else None, hr if hr and kind != "INTERVAL" else None
    out.update(pace_lo=pc and pc[0], pace_hi=pc and pc[1], hr_lo=hr and hr[0], hr_hi=hr and hr[1], km=km or None)
    out["pace_fast"] = max(0.0, pc[0] - m["pace"]) if pc else None
    out["pace_slow"] = max(0.0, m["pace"] - pc[1]) if pc else None
    out["hr_over"] = max(0.0, m["hr"] - hr[1]) if hr and m["hr"] else None
    out["km_pct"] = m["km"] / km * 100 if km else None
    out["aborted"] = out["km_pct"] is not None and out["km_pct"] < v("abort_share")
    out["short"] = out["km_pct"] is not None and not out["aborted"] and out["km_pct"] < 100 - v("plan_km_tol")
    out["far"] = out["km_pct"] is not None and out["km_pct"] > 100 + v("plan_km_tol")
    too_hot = out["hr_over"] is not None and out["hr_over"] > v("plan_hr_tol")
    too_fast = out["pace_fast"] is not None and out["pace_fast"] > v("plan_pace_tol")
    out["harder"] = not c["hard"] and (t["hard"] or (too_hot and too_fast))
    out["easier"] = bool(c["hard"]) and not t["hard"] and t["basis"] != "saved"
    out["type_changed"] = conf.run_type(t["actual"])["hard"] != c["hard"]
    out["ok"] = bool(p) and not (out["harder"] or out["easier"] or too_hot or out["aborted"] or out["short"] or out["far"])
    out["fast_ok"] = too_fast and not too_hot and not out["harder"] and m["hr"] is not None
    out["hot"] = too_hot and not out["harder"]
    return out


# --- 3. zónák ---
def zones(i, f):
    z, est = f["zones_raw"], f["zones_est"]
    if not z:
        return {"has": False}
    c, b, tot = conf.run_type(f["plan"]["type"]), i["bounds"], sum(z)
    lo, hi = int(min(5, max(1, c["zone_lo"]))), int(min(5, max(1, c["zone_hi"])))
    pct = [x / tot * 100 for x in z]
    top = max(range(5), key=lambda k: (pct[k], -k))
    mid = (b[lo - 1] + b[hi]) / 2 if lo == hi else (b[hi - 1] + b[hi]) / 2
    p = pace_for(i, f, mid) if f["m"]["hr"] else None
    return {"has": True, "est": est, "times": z, "pct": pct, "name": f"Z{lo}" if lo == hi else f"Z{lo}–Z{hi}", "lo": float(lo), "hi": float(hi), "from": b[lo - 1], "to": b[hi], "in": sum(pct[lo - 1:hi]), "above": sum(pct[hi:]), "below": sum(pct[:lo - 1]), "main": float(top + 1), "main_pct": pct[top],
            "easy_pct": pct[0] + pct[1], "coverage": min(100.0, tot / f["m"]["duration_s"] * 100), "target_hr": mid, "target_pace": p if p is not None and p <= 3600 / v("walk_kmh") else None, "z2_pace": p, "walk_breaks": p is not None and p > 3600 / v("walk_kmh") - 30, "applies": f["type"]["actual"] != "INTERVAL" and f["plan"]["type"] != "INTERVAL" and not f["type"]["walk_run"]}


# --- 4. tempóbeosztás ---
def pacing(i, f):
    m, sp = i["metrics"], full_splits(i["metrics"])
    steady = conf.run_type(f["plan"]["type"])["steady"] and f["type"]["actual"] != "INTERVAL" and not f["type"]["walk_run"]
    if len(sp) < 3 or not steady:
        return {"has": False}
    pc, k = [flat_pace(s) for s in sp], min(int(v("fast_start_kms")), len(sp) - 1)
    fast, slow = min(range(len(pc)), key=lambda j: (pc[j], j)), max(range(len(pc)), key=lambda j: (pc[j], j))
    fade = fade_of(m)
    b = base_of(f["hist"], f["plan"]["type"], fade_of)
    limit = min(60.0, max(v("fast_start_min_s"), b["mean"] + v("baseline_sd") * b["sd"])) if b else v("fast_start_s")
    hrs = [s.get("avg_hr") for s in sp]
    # magas pulzus: a terv felső határa vagy (terv nélkül) a futás saját átlaga fölött; pulzus nélkül a tempó dönt
    ceil = min([x for x in (f["plan"]["hr_hi"], f["m"]["hr"]) if x], default=None)
    early = [j for j in range(k) if pc[-1] - pc[j] > limit and (hrs[j] is None or ceil is None or hrs[j] > ceil)]
    j = min(early, key=lambda q: (pc[q], q), default=None)
    kind = "fast_start" if j is not None and fade > v("even_s") else "negative" if fade < -v("even_s") else "even" if fade <= v("even_s") else "positive"
    goal = mean(pc)
    start = max(goal, f["plan"]["pace_lo"] or 0) if f["plan"]["harder"] else goal
    return {"has": True, "kind": kind, "fade": fade, "limit": limit, "own": b is not None, "own_n": b and b["n"], "own_mean": b and b["mean"], "first": mean(pc[:k]), "last": mean(pc[-k:]), "kms": float(k),
            "fast_km": sp[fast]["km"], "fast_pace": pc[fast], "slow_km": sp[slow]["km"], "slow_pace": pc[slow], "spread": pc[slow] - pc[fast], "last_pace": pc[-1], "hr_first": hrs[0], "hr_last": hrs[-1],
            "start_km": sp[j]["km"] if j is not None else None, "start_pace": pc[j] if j is not None else None, "start_hr": hrs[j] if j is not None else None, "start_diff": pc[-1] - pc[j] if j is not None else None, "start_goal": rint(start / 5) * 5.0,
            "at_start": km_at(m, sp[j]["km"]) if j is not None else None, "at_fast": km_at(m, sp[fast]["km"]), "at_slow": km_at(m, sp[slow]["km"]), "at_end": span(km_at(m, sp[-k]["km"]), km_at(m, sp[-1]["km"]))}


# --- 5. fáradás ---
def fatigue(i, f):
    m, sp = i["metrics"], [s for s in full_splits(i["metrics"]) if s.get("avg_hr")]
    dec = m.get("decoupling")
    steady = conf.run_type(f["plan"]["type"])["steady"] and f["type"]["actual"] != "INTERVAL" and not f["type"]["walk_run"]
    out = {"has": False, "flag": False, "drift": dec if steady else None}
    if not steady or len(sp) < 3 or conf.run_type(i["type"])["walk"]:
        return out
    rest = i.get("resting_hr") or v("default_rest_hr")
    pc = [flat_pace(s) for s in sp]
    a = min(range(len(sp) - 1), key=lambda j: (pc[j], j))
    # a végén a tempóhoz „járó” pulzus: a sebesség a pulzustartalékkal arányos
    due = rest + (sp[a]["avg_hr"] - rest) * pc[a] / pc[-1]
    out.update(has=True, from_km=sp[a]["km"], to_km=sp[-1]["km"], from_pace=pc[a], to_pace=pc[-1], from_hr=sp[a]["avg_hr"], to_hr=sp[-1]["avg_hr"], slow=pc[-1] - pc[a], due_hr=due, over=sp[-1]["avg_hr"] - due,
               eff=[1000 / p * 60 / s["avg_hr"] for p, s in zip(pc, sp)], at=span(km_at(m, sp[a]["km"]), km_at(m, sp[-1]["km"])))
    out["flag"] = out["slow"] >= v("fatigue_slow_s") and out["over"] >= v("fatigue_hr")
    return out


# --- 6. összevetés a korábbi futásokkal ---
CMP = {"pace": (lambda m: (m.get("moving_time_s") or m["duration_s"]) / max(1.0, m["distance_m"]) * 1000, "cmp_pace_s"), "hr": (lambda m: m.get("avg_hr"), "cmp_hr"), "cadence": (lambda m: m.get("avg_cadence"), "cmp_cad"),
       "stride": (lambda m: m.get("stride_m"), "cmp_stride_m"), "z2": (lambda m: m.get("z2_pace"), "cmp_pace_s"), "km": (lambda m: m["distance_m"] / 1000, None),
       "eff": (lambda m: m["distance_m"] / max(1.0, m.get("moving_time_s") or m["duration_s"]) * 60 / m["avg_hr"] if m.get("avg_hr") else None, None)}


def compare(i, f):
    now = {"pace": f["m"]["pace"], "hr": f["m"]["hr"], "cadence": f["m"]["cadence"], "stride": f["m"]["stride"], "z2": f["m"]["z2_pace"], "km": f["m"]["km"], "eff": f["m"]["eff"]}
    out = {"any": False}
    for k, (key, floor) in CMP.items():
        b = base_of(f["hist"], f["type"]["actual"], key, k == "eff")
        if b and now[k] is not None:
            d = now[k] - b["mean"]
            lim = max(b["sd"] * v("baseline_sd"), v(floor) if floor else b["mean"] * v("cmp_eff_pct") / 100)
            out[k] = {**b, "now": now[k], "diff": d, "pct": d / b["mean"] * 100 if b["mean"] else None, "up": d >= lim, "down": d <= -lim, "z": min(5.0, abs(d) / lim)}
            out["any"] = True
        else:
            out[k] = None
    last = f["hist"][-1] if f["hist"] else None
    p = None
    if last:
        o = {k: key(last["metrics"]) for k, (key, _) in CMP.items()}
        p = {"date": last["date"], "days": float(days_between(last["date"], i["date"])), "type": last["type"], **o, **{f"d_{k}": now[k] - o[k] if now[k] is not None and o[k] is not None else None for k in ("pace", "hr", "cadence", "stride")}}
        p["eff_pct"] = (now["eff"] / o["eff"] - 1) * 100 if now["eff"] and o["eff"] else None
        # gyorsabb és nem rövidebb futás, miközben egy szívverés nem visz rövidebbre: a kondíció többet bír
        p["fitter"] = -p["d_pace"] >= 2 * v("cmp_pace_s") and now["km"] >= 0.95 * o["km"] and p["eff_pct"] is not None and p["eff_pct"] >= -v("cmp_eff_pct") and not f["type"]["walk_run"]
        p["same_kind"] = conf.run_type(last["type"])["hard"] == f["type"]["hard"]
        p["cad_sig"] = p["d_cadence"] is not None and abs(p["d_cadence"]) >= v("cmp_cad")
    out["prev"] = p
    e = out["eff"]
    out["hr_alarm"] = bool(e) and e["pct"] <= -max(v("eff_alarm_pct"), 2 * e["sd"] / e["mean"] * 100) and f["m"]["walk_share"] < v("walk_share") and f["type"]["actual"] != "INTERVAL" and f["stops"]["share"] < 10
    return out


# --- 7. bemelegítő és levezető séta ---
def warmup(i, f):
    b, out = i["bounds"], {"before": None, "after": None, "kcal": 0.0}
    for w in i.get("walks") or []:
        if w["gap_min"] > v("walk_gap_min") or w["role"] not in ("before", "after"):
            continue
        hr = w.get("avg_hr")
        kcal = w.get("kcal") or conf.run_type("WALK")["kcal"] * (i.get("weight_kg") or v("default_weight")) * w["distance_m"] / 1000
        out[w["role"]] = {"km": w["distance_m"] / 1000, "duration_s": w["duration_s"], "hr": hr, "cadence": w.get("avg_cadence"), "easy": hr is not None and hr < b[2], "gap_min": w["gap_min"], "kcal": kcal, "inside": False}
        out["kcal"] += kcal
    seg = i["metrics"].get("segments") or []
    moves = [s for s in seg if s["kind"] != "stand"]
    if len(moves) > 1 and not f["type"]["walk_run"] and not conf.run_type(i["type"])["walk"]:
        for role, s in (("before", moves[0]), ("after", moves[-1])):
            if s["kind"] == "walk" and s["end_s"] - s["start_s"] >= 90 and not out[role]:
                out[role] = {"km": s["distance_m"] / 1000, "duration_s": s["end_s"] - s["start_s"], "hr": None, "cadence": None, "easy": None, "gap_min": 0.0, "kcal": 0.0, "inside": True}
    return out


# --- 8. megállások ---
def stops(i, f):
    m = i["metrics"]
    st = [s for s in m.get("segments") or [] if s["kind"] == "stand"]
    ps = m.get("pauses") or []
    big = max(st, key=lambda s: (s["end_s"] - s["start_s"], -s["start_s"]), default=None)
    tot = m.get("stand_s") or max(0.0, f["m"]["duration_s"] - f["m"]["moving_s"])
    return {"n": float(len(st)), "total_s": tot, "share": tot / f["m"]["duration_s"] * 100, "pauses": float(len(ps)), "paused_s": sum(p["len_s"] for p in ps), "gain_s": f["m"]["raw_pace"] - f["m"]["pace"],
            "longest_s": big["end_s"] - big["start_s"] if big else None, "at": {"km": None, "from_s": big["start_s"], "to_s": big["end_s"]} if big else None}


# --- intervallok, dombok, környezet, rekordok ---
def reps(i, f):
    r = i["metrics"].get("intervals") or []
    if not r or f["type"]["walk_run"]:
        return {"n": None, "run_n": float(len(r)) if r else None, "run_s": mean([x["end_s"] - x["start_s"] for x in r]) if r else None}
    pc, hr = [x["pace"] for x in r], [x["avg_hr"] for x in r if x.get("avg_hr")]
    q, sp = conf.run_type("INTERVAL"), sd(pc) / mean(pc) * 100
    return {"n": float(len(r)), "distance_m": mean([x["distance_m"] for x in r]), "duration_s": mean([x["end_s"] - x["start_s"] for x in r]), "pace": mean(pc), "best": min(pc), "worst": max(pc), "spread_pct": sp, "even": sp <= v("interval_spread_pct") and (pc[-1] - pc[0]) / mean(pc) * 100 <= 2 * v("interval_spread_pct"),
            "fade": pc[-1] - pc[0], "hr": mean(hr), "in_zone": bool(hr) and mean(hr) >= i["bounds"][int(q["zone_lo"]) - 1], "at": {"km": None, "from_s": r[0]["start_s"], "to_s": r[-1]["end_s"]}, "at_last": {"km": None, "from_s": r[-1]["start_s"], "to_s": r[-1]["end_s"]}}


def hills(i, f):
    g = f["m"]["gain"]
    sp = [s for s in full_splits(i["metrics"]) if s.get("gain_m") is not None]
    top = max(sp, key=lambda s: (s["gain_m"], -s["km"]), default=None)
    per = g / f["m"]["km"] if g is not None and f["m"]["km"] >= 1 else None
    return {"per_km": per, "hilly": per is not None and per >= v("hilly_m_km"), "km": top["km"] if top else None, "gain": top["gain_m"] if top else None, "cost_s": per * v("climb_s") / 10 if per is not None else None, "at": km_at(i["metrics"], top["km"]) if top else None}


def body(i, f):
    """Környezet és regeneráció: napszak, időjárás, előző napok terhelése, alvás, nyugalmi pulzus, közérzet, súly."""
    date, ds = i["date"], [d for d in i.get("daily") or [] if 0 <= days_between(d["date"], i["date"]) <= v("baseline_days")]
    get = lambda k, today: [d[k] for d in ds if d.get(k) and (days_between(d["date"], date) == 0) == today]
    sl, slb, rh, rhb = get("sleep_min", True), get("sleep_min", False), get("resting_hr", True), get("resting_hr", False)
    bl, wt, h = get("bloat_1_5", True), [d["weight_kg"] for d in ds if d.get("weight_kg")], i.get("start_min")
    prev = [x["load"] for x in i.get("loads") or [] if 0 < days_between(x["date"], date) <= 2]
    all_ = [x["load"] for x in i.get("loads") or [] if 2 < days_between(x["date"], date) <= 28]
    hist = f["hist"]
    lim = max(v("rhr_delta"), v("rhr_sd") * sd(rhb)) if rhb else None
    return {"unwell": bool(i.get("unwell")), "hour": h / 60 if h is not None else None, "temp": i.get("temp_c"), "hot": i.get("temp_c") is not None and i["temp_c"] >= v("hot_c"), "sleep": sl[-1] if sl else None, "sleep_base": mean(slb),
            "sleep_bad": bool(sl) and (sl[-1] < v("sleep_low_min") or (len(slb) >= 5 and sl[-1] <= mean(slb) - v("sleep_drop_min"))), "rhr": rh[-1] if rh else None, "rhr_base": mean(rhb), "rhr_high": bool(rh) and len(rhb) >= v("rhr_min_n") and rh[-1] - mean(rhb) >= lim,
            "bloat": bl[-1] if bl else None, "bloat_high": bool(bl) and bl[-1] >= v("bloat_high"), "weight": wt[-1] if wt else None, "load2": sum(prev), "load2_high": len(all_) >= 5 and sum(prev) >= 2 * sum(all_) / 26 * 2 and sum(prev) > 0,
            "days_off": float(days_between(hist[-1]["date"], date)) if hist else None}


def records(i, f):
    out = []
    for x in conf.items("race_distances"):
        k = str(int(x["distance_m"]))
        a, b = (i["metrics"].get("best_efforts") or {}).get(k), (i.get("records") or {}).get(k)
        if x["record"] and a and b and a < b:
            out.append({"name": x["name"], "value": a, "old": b, "gain": b - a})
    far = max([r["metrics"]["distance_m"] for r in i.get("history") or []], default=None)
    return {"list": out, "longest": bool(far) and len(i["history"]) >= v("baseline_min") and f["m"]["distance_m"] > far * 1.01, "far_km": far / 1000 if far else None, "max_hr_new": f["m"]["max_hr"] is not None and f["m"]["max_hr"] > i["max_hr"], "max_hr_old": i["max_hr"]}


# --- 9. hatás a heti tervre ---
def easy_plan(i, f, km):
    """Könnyű futás tervként: a tempó a saját zónákból vagy a mostani futás pulzusából."""
    b, c = i["bounds"], conf.run_type("EASY")
    hr = hr_band("EASY", b)
    z = i.get("zones") or pace_zones(est_5k(f["m"]["distance_m"], f["m"]["moving_s"], f["m"]["hr"], i["max_hr"], i.get("resting_hr")))
    return {"kind": "EASY", "distance_km": max(2.0, rnd(km * 2) / 2), "hr": hr, "pace": easy_pace(i, f, *hr) or z[c["pace"]], "sets": None, "strides": 0, "note": ""}


def week(i, f):
    date = i["date"]
    mon = add_days(date, -day(date).weekday())
    wk = [r for r in i.get("history") or [] if r["date"] >= mon]
    hard = float(sum(bool(conf.run_type(r["type"])["hard"]) for r in wk) + f["type"]["hard"])
    ahead = [d for d in i.get("plan_days") or [] if 0 < days_between(date, d["date"]) <= 7 and not d.get("done")]
    nxt = next((d for d in ahead if days_between(date, d["date"]) == 1), None)
    is_hard = lambda d: d["type"] == "RUN" and bool(conf.run_type((d.get("run_plan") or {}).get("kind") or "EASY")["hard"])
    nh = next((d for d in ahead if is_hard(d)), None)
    a = acwr(i.get("loads") or [], date)
    tired = f["body"]["unwell"] or f["compare"]["hr_alarm"]
    why = "unwell" if f["body"]["unwell"] else "alarm" if f["compare"]["hr_alarm"] else "harder" if f["plan"]["harder"] else "acwr" if a["ratio"] is not None and a["ratio"] > v("acwr_high") else "tired" if f["fatigue"]["flag"] and nh and days_between(date, nh["date"]) <= 2 else None
    change = None
    if tired and ahead:
        d = next((x for x in ahead if x["type"] != "REST"), None)
        if d and days_between(date, d["date"]) <= 2:
            change = {"date": d["date"], "from_type": (d.get("run_plan") or {}).get("kind") or d["type"], "to_type": "REST", "run_plan": None}
    elif why and nh and not tired:
        change = {"date": nh["date"], "from_type": nh["run_plan"]["kind"], "to_type": "EASY", "run_plan": easy_plan(i, f, min((nh["run_plan"].get("distance_km") or f["m"]["km"]), f["m"]["km"] * 1.2))}
    if change:
        change["tomorrow"] = days_between(date, change["date"]) == 1
    return {"hard_n": hard, "counts": f["type"]["hard"], "too_many": hard > v("hard_per_week"), "km": (sum(r["metrics"]["distance_m"] for r in wk) + f["m"]["distance_m"]) / 1000, "runs": float(len(wk) + 1), "ratio": a["ratio"], "over": a["ratio"] is not None and a["ratio"] > v("acwr_high"),
            "under": a["ratio"] is not None and a["ratio"] < v("acwr_low"), "tomorrow": (nxt.get("run_plan") or {}).get("kind") or nxt["type"] if nxt else None, "tomorrow_hard": bool(nxt) and is_hard(nxt), "tomorrow_run": bool(nxt) and nxt["type"] == "RUN", "has_plan": bool(ahead), "reason": why, "change": change,
            "load": load(i["metrics"], f["type"]["actual"])}


# --- 10. evés ---
def food(i, f):
    fd, w = i.get("food") or {}, i.get("weight_kg") or v("default_weight")
    run_kcal = f["m"]["kcal"] or conf.run_type(i["type"])["kcal"] * w * f["m"]["km"]
    walk = f["walks"]["kcal"]
    tot, loss = run_kcal + walk, i.get("goal") == "fat_loss"
    target, share = fd.get("kcal_target"), v("eat_back_loss") if loss else v("eat_back")
    bonus = fd.get("train_bonus") or 0  # az edzésnapi cél ennyi mozgást már tartalmaz
    extra = max(0.0, tot - bonus) * share / 100
    out = {"run": run_kcal, "walk": walk, "walk_kcal": walk or None, "total": tot, "loss": loss, "share": share, "bonus": bonus, "extra": extra, "target": target, "eat": target + extra if target else None, "protein_target": fd.get("protein_target"), "protein_meal": rint(w * v("meal_protein_kg") / 5) * 5.0,
           "carbs_meal": rint(w * v("meal_carbs_kg") / 5) * 5.0 if f["type"]["hard"] or f["type"]["actual"] == "LONG" or f["m"]["duration_s"] >= 4500 else None, "logged": bool(fd.get("kcal"))}
    out["left"] = out["eat"] - fd["kcal"] if out["eat"] and fd.get("kcal") else None
    out["protein_left"] = max(0.0, fd["protein_target"] - (fd.get("protein") or 0)) if fd.get("protein_target") and fd.get("kcal") else None
    return out


# --- 11. következő futás ---
def next_run(i, f):
    m, b, t = i["metrics"], i["bounds"], f["type"]["actual"]
    allr = (i.get("history") or []) + [{"date": i["date"], "type": t, "metrics": m}]
    if f["body"]["unwell"] or f["compare"]["hr_alarm"]:
        return {"type": "REST", "km": None, "pace_lo": None, "pace_hi": None, "hr_lo": None, "hr_hi": None, "reason": "safety"}
    avg_km = mean([r["metrics"]["distance_m"] for r in allr[-5:]]) / 1000
    longs = [r["date"] for r in allr if r["type"] == "LONG"]
    since = days_between(longs[-1], i["date"]) if longs else None
    dec = f["fatigue"]["drift"]
    goal = conf.find("goals", i.get("goal") or "") or {}
    if f["week"]["over"]:
        nt, why = "EASY", "over"
    elif f["type"]["hard"] or t == "LONG":
        nt, why = "EASY", "after_hard"
    elif f["fatigue"]["flag"] or (dec is not None and dec > v("drift_high_pct")):
        nt, why = "EASY", "tired"
    elif len(allr) >= v("baseline_min") and (since is None or since >= v("long_gap_days")):
        nt, why = "LONG", "long_due"
    elif goal.get("quality") and not f["week"]["hard_n"] >= v("hard_per_week"):
        nt, why = "TEMPO", "goal"
    else:
        nt, why = "EASY", "base"
    longest = max(r["metrics"]["distance_m"] for r in allr[-10:]) / 1000
    grow = 1 + v("grow_pct") / 100
    km = max(2.0, rnd({"EASY": avg_km * 0.95, "LONG": min(longest * grow, avg_km * 1.5), "TEMPO": avg_km}[nt] * 2) / 2)
    c = conf.run_type(nt)
    lo, hi = hr_band(nt, b)
    p = pace_for(i, f, hi, (lo + hi) / 2) if f["m"]["hr"] and t != "INTERVAL" and not f["type"]["walk_run"] else None
    if p:
        p = [rint(p), rint(pace_for(i, f, lo, (lo + hi) / 2))] if c["hard"] else easy_pace(i, f, lo, hi)
    elif not i.get("zones") and not c["hard"] and not f["type"]["hard"]:
        p = [rint(f["m"]["pace"] * 0.98), rint(f["m"]["pace"] * 1.08)]  # pulzus és zónák nélkül a mostani könnyű tempó a minta
    else:
        p = (i.get("zones") or pace_zones(est_5k(f["m"]["distance_m"], f["m"]["moving_s"], None, i["max_hr"])))[c["pace"]]
    return {"type": nt, "km": km, "pace_lo": p[0], "pace_hi": p[1], "hr_lo": lo, "hr_hi": hi, "reason": why, "since_long": float(since) if since is not None else None}


def missing(i, f):
    m = i["metrics"]
    return {"alt": bool(m.get("alt_bad")), "hr": not m.get("avg_hr"), "route": not i.get("has_route", True), "cadence": not m.get("avg_cadence"), "splits": not m.get("splits"), "plan": not i.get("plan"), "history": len(f["hist"]) < v("baseline_min"), "history_n": v("baseline_min") - len(f["hist"]), "resting": not i.get("resting_hr"),
            "sleep": f["body"]["sleep"] is None, "hr_partial": bool(m.get("avg_hr")) and f["zones"].get("coverage") is not None and f["zones"]["coverage"] < 70, "food": not (i.get("food") or {}).get("kcal_target")}


def sport(i, f):
    """Kerékpár, úszás és a futásnak túl gyors mérés: táv nélkül is értelmes, csak a saját fajtájával mérhető össze."""
    m, ms = f["m"], [r["metrics"] for r in i.get("history") or []]
    far, top = max([x["distance_m"] for x in ms], default=None), max([x["top_kmh"] for x in ms if x.get("top_kmh")], default=None)
    has = m["distance_m"] >= 10
    return {"name": rules_name(i["type"]), "km": m["km"] if has else None, "kmh": m["kmh"] if has else None, "far": bool(far) and has and m["distance_m"] > far * 1.01, "far_km": far / 1000 if far else None,
            "week_km": f["week"]["km"] if (f["week"]["km"] or 0) >= 0.05 else None, "belt": conf.sport(i["type"]) == "treadmill" and not has, "top_new": top is not None and m["top"] is not None and m["top"] > top, "top_old": top}


def rules_name(code):
    n = conf.run_type(code)["name"]
    return n[:1].upper() + n[1:]


# új elemző: egy függvény és egy sor ide; a szabályai a rules.json-ba kerülnek
REGISTRY = [("m", basics), ("type", run_type), ("plan", plan_check), ("zones", zones), ("pacing", pacing), ("fatigue", fatigue), ("stops", stops), ("walks", warmup), ("compare", compare), ("reps", reps), ("hills", hills),
            ("body", body), ("records", records), ("week", week), ("food", food), ("next", next_run), ("missing", missing), ("sport", sport)]


def facts(i, only=None):
    """Minden tény egy futásról. A `hist` a személyes alapszinthez használt, időben közeli futások listája."""
    z, est = zones_of(i["metrics"], i["bounds"])
    f = {"zones_raw": z, "zones_est": est, "goal": i.get("goal") or "", "bounds": i["bounds"], "hist": [r for r in i.get("history") or [] if 0 <= days_between(r["date"], i["date"]) <= v("baseline_days")]}
    for name, fn in REGISTRY:
        f[name] = fn(i, f)
    return f
