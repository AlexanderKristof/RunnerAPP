"""Heti terv generálása és alkalmazkodása."""
from . import conf, life
from .profile import hr_band
from .util import add_days, days_between, num, rint, rnd

v = conf.v


def quality(goal):
    return bool((conf.find("goals", goal) or {}).get("quality"))


def _counts(mode, goal, n):
    if n == 0:
        return 0, 0
    if mode == "RUN":
        return min(n, 5), 0
    if mode == "STRENGTH":
        return 0, min(n, 5)
    share = (conf.find("goals", goal) or conf.find("goals", "fitness"))["run_share"]
    if n == 1:
        return (1, 0) if share >= 0.6 else (0, 1)
    r = min(n - 1, max(1, rint(n * share) if share > 0.5 else int(n * share)))
    return r, n - r


def weekly_km(h, runs):
    """Következő heti km és az indoklás. h: weeks_km (régi→új), last_run_km, completion (0–1), easy_too_hard, improving, unwell, acwr, week_index"""
    past = [k for k in h["weeks_km"] if k > 0]
    if not past:
        return rnd(max(2.0, min(h.get("last_run_km") or 4.0, 8.0)) * 0.9 * runs, 1), "Kezdő mennyiség a jelenlegi szintedből."
    last = h["weeks_km"][-1] or past[-1]
    base = min(last, 1.15 * sum(past[-4:]) / len(past[-4:]))  # egy kiugró hétre nem építünk
    base = max(base, 0.7 * sum(past[-4:]) / len(past[-4:]))
    if h.get("unwell") and not h.get("soft"):
        f, why = 0.5, "Nem voltál jól: fele mennyiség, csak könnyű futás."
    elif (h.get("acwr") or 1.0) > v("acwr_high"):
        f, why = 0.85, f"A terhelési arány {num(h['acwr'], 2)}, ezért 15%-kal kevesebb."
    elif h.get("completion", 1.0) < 0.5:
        f, why = 0.9, "A múlt heti terv kevesebb mint fele készült el: visszaveszünk, nem pótlunk."
    elif h["week_index"] % int(v("cutback_every")) == int(v("cutback_every")) - 1 and len(past) >= 3:
        f, why = 1 - v("cutback_pct") / 100, f"Minden {num(v('cutback_every'), 0)}. hét könnyebb, hogy regenerálódj."
    elif h.get("easy_too_hard"):
        f, why = 1.0, "A könnyű futásaid túl magas pulzuson mentek: most nem emelünk, több Z2 jön."
    elif h.get("improving"):
        f, why = 1 + v("grow_pct") / 100, f"Jól haladsz: +{num(v('grow_pct'), 0)}%."
    else:
        f, why = 1 + v("grow_slow_pct") / 100, f"Óvatos emelés: +{num(v('grow_slow_pct'), 0)}%."
    return rnd(base * f, 1), why


def _run(kind, km, zones, bounds, wi, strides=0, goal="", max_km=99.0):
    z = conf.run_type(kind)["pace"]
    d = {"kind": kind, "distance_km": 5.0 if kind == "INTERVAL" else max(2.0, rnd(km * 2) / 2), "hr": hr_band(kind, bounds), "pace": zones.get(z) or zones["easy"], "sets": None, "strides": strides, "note": ""}
    if kind == "INTERVAL":
        if goal == "sport":
            d.update(sets={"reps": 10, "distance_m": 100, "rest_s": 30}, note="2 km bemelegítés, 10×100 m gyors futás irányváltással, 30 mp pihenő, levezetés")
        else:
            x = conf.items("intervals")[wi % len(conf.items("intervals"))]
            n, m, rest = (max(1, int(x[k])) for k in ("reps", "distance_m", "rest_s"))
            n = min(n, max(3, rint((max_km - 3) / (m / 1000 * 1.3))))  # kis heti kilométernél kevesebb ismétlés
            if m <= 400:
                d["pace"] = zones["rep"]
            d.update(sets={"reps": n, "distance_m": m, "rest_s": rest}, note=f"2 km bemelegítés, {n}×{m} m, köztük {rest} mp kocogás, 1–2 km levezetés")
            d["distance_km"] = rnd((3 + n * m / 1000 * 1.3) * 2) / 2
    elif kind == "TEMPO":
        core = max(2.0, rnd(d["distance_km"] * 0.55 * 2) / 2)
        d["distance_km"] = max(d["distance_km"], core + 2)
        d["note"] = f"1–2 km bemelegítés, {num(core)} km tempóban, levezetés"
    elif strides:
        d["note"] = f"A végén {strides}×20 mp laza gyorsítás"
    elif kind == "LONG":
        d["note"] = "Végig beszélgetős tempóban"
    return d


def build_run(kind, km, zones, bounds):
    """Kézzel beállított futás a terv szerkesztőjéből."""
    return _run(kind, km, zones, bounds, 0)


def _run_types(goal, n, h, total):
    calm = h.get("unwell") or h.get("easy_too_hard") or (h.get("acwr") or 1.0) > v("acwr_high") or not any(k > 0 for k in h["weeks_km"])
    wi = h["week_index"]
    if h.get("unwell"):
        return ["EASY"] * n
    if n == 0:
        return []
    q = None
    if not calm:
        if quality(goal):
            q = "INTERVAL" if wi % 2 == 0 or n >= 4 else "TEMPO"
        elif wi % 2 == 1:
            q = "TEMPO"
    if n == 1:
        return ["EASY"]
    out = [q or "EASY"] + ["EASY"] * (n - 2) + ["LONG"]
    if n >= 4 and q and quality(goal) and total >= 25:
        out[2] = "TEMPO"
    return out


def generate(inp):
    """inp: week_start (hétfő), mode, goal, available_days [1–7], minutes, zones (tempózónák), bounds, history, templates {kód: id}, breaks [{date_from, date_to, mode}],
    edited [{date, …}] (kézzel módosított napok, ezek maradnak). -> {days, weekly_km, notes}"""
    ws, goal, h = inp["week_start"], inp["goal"], inp["history"]
    avail = sorted(set(inp["available_days"])) or [1, 3, 6]
    notes = []
    breaks = inp.get("breaks") or []
    modes = {i + 1: life.day_factor(add_days(ws, i), breaks) for i in range(7)}
    avail = [d for d in range(1, 8) if modes[d][0] != "OFF" and (d in avail or modes[d][0] == "MORE")]
    f = sum(modes[d][1] for d in avail) / len(avail) if avail else 0.0
    soft = sum(modes[d][0] in life.SOFT for d in avail) * 2 >= max(1, len(avail))
    if soft:
        h = {**h, "unwell": True, "soft": not h.get("unwell")}  # csak könnyű futás, de a mennyiséget a szünet szorzója adja
    if len(avail) == 7:
        avail.remove(5)
        notes.append("Heti egy pihenőnap mindig marad.")
    n_run, n_str = _counts(inp["mode"], goal, len(avail))
    total, why = weekly_km(h, max(1, n_run)) if n_run else (0.0, "")
    if n_run and f != 1:
        total, why = rnd(total * f, 1), f"A megadott időszak miatt a szokásos mennyiség {num(f * 100, 0)}%-a{', csak könnyű futásokkal' if soft else ''}."
    if n_run:
        n_run = max(1, min(n_run, int(total // 2.5)))  # futásonként legalább 2,5 km jusson
    types = _run_types(goal, n_run, h, total)
    # hosszú futás hétvégére (vagy az utolsó napra), minőségi edzés attól a legtávolabb
    slots = {}
    free = list(avail)
    if "LONG" in types:
        d = 6 if 6 in free else 7 if 7 in free else free[-1]
        slots[d] = "LONG"
        free.remove(d)
    rest_types = [t for t in types if t != "LONG"]
    long_day = next((d for d, t in slots.items() if t == "LONG"), None)
    gap = lambda a, b: min((a - b) % 7, (b - a) % 7)
    for t in sorted(rest_types, key=lambda t: t == "EASY"):
        used = list(slots)
        best = max(free, key=lambda d: (min([gap(d, u) for u in used] + [9]), gap(d, long_day) if long_day else 0, -d))
        slots[best] = t
        free.remove(best)
    split = sorted(conf.items("strength_splits"), key=lambda x: x["max_days"])
    codes = [c.strip() for c in next((x for x in split if n_str <= x["max_days"]), split[-1])["codes"].split(",") if c.strip()] or ["A"]
    strength = {}
    for i, d in enumerate(sorted(free[:n_str] if len(free) == n_str else _spread(free, n_str))):
        strength[d] = codes[(i + (h["week_index"] * n_str if n_str % len(codes) else 0)) % len(codes)]
    # előbb a minőségi edzések kapnak távot, a maradék oszlik el a hosszú és a könnyű futások között
    lim = max(5.0, 0.3 * total)
    runs = {}
    for t in ("INTERVAL", "TEMPO"):
        if t in types:
            runs[t] = _run(t, max(4.0, 0.28 * total), inp["zones"], inp["bounds"], h["week_index"], 0, goal, lim)
    left = max(0.0, total - sum(r["distance_km"] for r in runs.values()))
    n_easy = types.count("EASY")
    long_f = 0.0 if "LONG" not in types else {0: 1.0, 1: 0.6, 2: 0.45}.get(n_easy, 0.38)
    easy_f = (1 - long_f) / n_easy if n_easy else 0.0
    easy_pace = sum(inp["zones"]["easy"]) / 2
    cap = inp["minutes"] * 60 / easy_pace
    longest = h.get("longest_km") or 0
    days = []
    for i in range(7):
        wd, date = i + 1, add_days(ws, i)
        day = {"date": date, "type": "REST", "template": None, "template_id": None, "run_plan": None}
        if wd in slots:
            t = slots[wd]
            if t in runs:
                rp = runs[t]
            else:
                km = left * (long_f if t == "LONG" else easy_f)
                km = min(km, cap * 1.5 if t == "LONG" else cap)
                if t == "LONG" and longest > 0:
                    km = min(km, longest * 1.15)
                rp = _run(t, km, inp["zones"], inp["bounds"], h["week_index"], 4 if t == "EASY" and quality(goal) and not h.get("unwell") and wd != min(slots) else 0, goal)
            day.update(type="RUN", run_plan=rp)
        elif wd in strength:
            day.update(type="WORKOUT", template=strength[wd], template_id=inp["templates"].get(strength[wd]))
        days.append(day)
    for e in inp.get("edited", []):
        i = days_between(ws, e["date"])
        if 0 <= i < 7:
            days[i] = {"date": e["date"], "type": e["type"], "template": None, "template_id": e.get("template_id"), "run_plan": e.get("run_plan")}
    km = rnd(sum(d["run_plan"]["distance_km"] for d in days if d["run_plan"]), 1)
    off = sum(m == "OFF" for m, _ in modes.values())
    if off:
        notes.append("Ezen a héten szünetet tartasz." if off == 7 else f"{off} nap szünet: azokra nem kerül edzés.")
    if n_run:
        notes.append(f"Heti terv: {num(km)} km. {why}")
        if km < 0.9 * total and not inp.get("edited"):
            notes.append(f"Az emelés cél szerint {num(total)} km lenne, de egy futás sem nőhet hirtelen, ezért a terv kevesebb.")
    if inp.get("edited"):
        notes.append("A kézzel módosított napokat megtartottam.")
    return {"days": days, "weekly_km": km, "notes": notes}


def _spread(free, n):
    """n nap a szabadokból, a lehető legegyenletesebben."""
    if n <= 0:
        return []
    return [free[min(len(free) - 1, i * len(free) // n)] for i in range(n)]


def reschedule(days, today, done, available):
    """Kimaradt edzések átütemezése a hét hátralévő szabad napjaira. Nem dupláz: ami nem fér el, kimarad.
    days: [{date, type, run_plan?…}], done: [dátum], available: [1–7]"""
    prio = lambda d: 0 if d["type"] == "RUN" and (d.get("run_plan") or {}).get("kind") in ("LONG", "INTERVAL", "TEMPO") else 1 if d["type"] == "WORKOUT" else 2
    out = [dict(d) for d in days]
    missed = [d for d in out if d["date"] < today and d["type"] != "REST" and d["date"] not in done]
    moved, dropped = [], []
    for m in sorted(missed, key=lambda d: (prio(d), d["date"])):
        spot = next((d for i, d in enumerate(out) if d["date"] >= today and d["type"] == "REST" and d["date"] not in done and i + 1 in available), None)
        if spot is None:
            dropped.append(m["date"])
            continue
        for k in ("type", "template", "template_id", "run_plan"):
            spot[k] = m.get(k)
        m.update(type="REST", template=None, template_id=None, run_plan=None)
        moved.append({"from": m["date"], "to": spot["date"]})
    return {"days": out, "moved": sorted(moved, key=lambda x: x["from"]), "dropped": sorted(dropped)}
