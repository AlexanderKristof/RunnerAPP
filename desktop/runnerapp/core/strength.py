"""Erőedzés: 1RM-becslés, haladás, kettős progresszió, edzés utáni jelentés."""
from .util import finding, num, rint, rnd

PUSH, PULL = ("h_push", "v_push"), ("h_pull", "v_pull")


def e1rm(weight, reps):
    """Epley."""
    if not weight or not reps:
        return None
    return rnd(weight * (1 + reps / 30) if reps > 1 else weight, 1)


def stats(sets, measure):
    """Egy alkalom összesítése egy gyakorlatból. score: ezt hasonlítjuk össze az alkalmak között."""
    reps = [s.get("reps") or 0 for s in sets]
    w = [s.get("weight_kg") or 0.0 for s in sets]
    dur = [s.get("duration_s") or 0 for s in sets]
    dist = [s.get("distance_m") or 0.0 for s in sets]
    vol = rnd(sum(a * b for a, b in zip(reps, w)), 1)
    rm = max([e1rm(b, a) or 0.0 for a, b in zip(reps, w)] + [0.0])
    if measure == "time":
        score, best = float(sum(dur)), float(max(dur + [0]))
    elif measure == "distance":
        score, best = float(sum(dist)), float(max(dist + [0.0]))
    elif measure == "weight" and vol > 0:
        score, best = vol, rm
    else:
        score, best = float(sum(reps)), float(max(reps + [0]))
    return {"sets": len(sets), "total_reps": sum(reps), "best_reps": max(reps + [0]), "best_weight": max(w + [0.0]),
            "volume_kg": vol, "e1rm": rm if rm > 0 else None, "score": score, "best": best}


def progression(item, last, measure, max_weight=None):
    """Kettős progresszió. item: sets, rep_min, rep_max. last: a legutóbbi alkalom sorozatai."""
    lo, hi, n = item["rep_min"], item["rep_max"], item["sets"]
    timed = measure == "time"
    unit = "mp" if timed else "ismétlés"
    vals = [(s.get("duration_s") if timed else s.get("reps")) or 0 for s in last]
    weight = max([s.get("weight_kg") or 0.0 for s in last] + [0.0])
    shown = "/".join(str(v) for v in vals)
    if not vals:
        return {"action": "start", "weight_kg": None, "target": lo, "text": f"Első alkalom: {n}×{lo} {unit}, tartalékkal.", "why": "Nincs korábbi adat."}
    if len(vals) >= n and min(vals) >= hi:
        why = f"Legutóbb {shown} {unit}: minden sorozat elérte a tartomány tetejét ({hi})."
        if weight > 0:
            step = 1.0 if weight < 10 else 2.0 if weight < 30 else 2.5
            if max_weight and weight + step > max_weight:
                t = min(vals) + (5 if timed else 2)
                return {"action": "reps", "weight_kg": weight, "target": t,
                        "text": f"Maradj {num(weight)} kg-nál, de menj {t} {'mp-ig' if timed else 'ismétlésig'}, vagy engedd le 3–4 mp alatt.", "why": why + " Nehezebb súlyod nincs beállítva."}
            return {"action": "weight", "weight_kg": weight + step, "target": lo, "text": f"Emelj {num(weight + step)} kg-ra, és kezdd újra {lo} ismétléssel.", "why": why}
        t = min(vals) + (5 if timed else 1)
        return {"action": "reps", "weight_kg": None, "target": t, "text": f"Célozz sorozatonként {t} {unit}t, vagy válts nehezebb változatra." if not timed else f"Célozz sorozatonként {t} mp-et, vagy válts nehezebb változatra.", "why": why}
    if vals[0] < lo:
        why = f"Legutóbb {shown} {unit}: az első sorozat a tartomány alja ({lo}) alatt maradt."
        if weight > 0:
            w = rnd(weight * 0.9 * 2) / 2
            return {"action": "reduce", "weight_kg": w, "target": lo, "text": f"Vegyél vissza {num(w)} kg-ra, és érj el legalább {lo} ismétlést.", "why": why}
        return {"action": "reduce", "weight_kg": None, "target": lo, "text": f"Válassz könnyebb változatot, amíg megvan legalább {lo} {unit}.", "why": why}
    t = min(vals) + (5 if timed else 1)
    return {"action": "reps", "weight_kg": weight if weight > 0 else None, "target": min(t, hi),
            "text": f"Ugyanezzel a terheléssel célozz legalább {min(t, hi)} {unit}t minden sorozatban." if not timed else f"Célozz legalább {min(t, hi)} mp-et minden sorozatban.",
            "why": f"Legutóbb {shown} {unit}, a tartomány {lo}–{hi}."}


def muscle_sets(items):
    """items: [{primary, secondary, sets}] -> sorozatok izomcsoportonként (másodlagos: fél)."""
    out = {}
    for i in items:
        for m in i["primary"]:
            out[m] = out.get(m, 0.0) + i["sets"]
        for m in i["secondary"]:
            out[m] = out.get(m, 0.0) + 0.5 * i["sets"]
    return dict(sorted(out.items()))


def balance(items, days=14):
    """Egyensúly-figyelés az utóbbi két hét sorozataiból. items: [{pattern, primary, sets}]"""
    push = sum(i["sets"] for i in items if i["pattern"] in PUSH)
    pull = sum(i["sets"] for i in items if i["pattern"] in PULL)
    ham = sum(i["sets"] for i in items if "hamstrings" in i["primary"])
    quad = sum(i["sets"] for i in items if "quads" in i["primary"])
    out = []
    if push >= 6 and pull < 0.7 * push:
        out.append(finding("W_PULL", "warn", "Kevés a húzó gyakorlat a nyomóhoz képest: tegyél be még evezést vagy húzódzkodást.",
                           f"{days} nap alatt {rint(push)} nyomó és {rint(pull)} húzó sorozat; cél: a húzás legalább a nyomás 70%-a."))
    if quad >= 8 and ham < 0.4 * quad:
        out.append(finding("W_HAM", "warn", "Elhanyagolt combhajlító: végezz román felhúzást vagy csúsztatott combhajlítást, futóként ez sérülés ellen is véd.",
                           f"{days} nap alatt {rint(quad)} sorozat combfeszítőre és {rint(ham)} combhajlítóra; cél: legalább 40%."))
    return out


def workout_report(inp):
    """inp: exercises [{id, name, primary, secondary, pattern, measure, sets[], item?, history[[sorozatok], …] időrendben}],
    recent [{pattern, primary, sets}] (14 nap, a maival együtt), max_weight?"""
    fs, compare, suggestions, prs = [], [], [], 0
    total_sets, volume = 0, 0.0
    for e in inp["exercises"]:
        cur = stats(e["sets"], e["measure"])
        total_sets += cur["sets"]
        volume += cur["volume_kg"]
        hist = [stats(h, e["measure"]) for h in e["history"]]
        unit = {"time": "mp", "distance": "m"}.get(e["measure"], "kg" if e["measure"] == "weight" and cur["volume_kg"] > 0 else "ismétlés")
        if hist:
            prev = hist[-1]
            pct = rnd((cur["score"] - prev["score"]) / prev["score"] * 100, 1) if prev["score"] > 0 else None
            compare.append({"exercise_id": e["id"], "name": e["name"], "score": cur["score"], "prev": prev["score"], "pct": pct})
            if cur["best"] > max(h["best"] for h in hist):
                prs += 1
                what = "becsült 1RM" if unit == "kg" else "legjobb sorozat"
                fs.append(finding("W_PR", "good", f"Új rekord: {e['name']}, {what} {num(cur['best'])} {unit}.",
                                  f"Eddigi legjobb: {num(max(h['best'] for h in hist))} {unit}, {len(hist)} korábbi alkalomból."))
            if len(hist) >= 3 and max(cur["score"], hist[-1]["score"], hist[-2]["score"]) <= hist[-3]["score"]:
                last3 = f"{num(hist[-2]['score'])} → {num(hist[-1]['score'])} → {num(cur['score'])} {unit}"
                fs.append(finding("W_STALL", "warn", f"{e['name']}: 3 alkalom óta nincs fejlődés. Válts egy hétre könnyebbre (40%-kal kevesebb sorozat), vagy cseréld hasonló gyakorlatra.",
                                  f"Összteljesítmény: {last3}; előtte {num(hist[-3]['score'])} {unit}."))
        if e.get("item"):
            suggestions.append({"exercise_id": e["id"], "name": e["name"], **progression(e["item"], e["sets"], e["measure"], inp.get("max_weight"))})
    scored = [c for c in compare if c["pct"] is not None]
    better, worse = [c for c in scored if c["pct"] > 2], [c for c in scored if c["pct"] < -5]
    if better:
        fs.append(finding("W_BETTER", "good", "Jobban ment, mint legutóbb: " + ", ".join(c["name"] for c in better) + ".",
                          "; ".join(f"{c['name']}: +{num(c['pct'])}%" for c in better)))
    if worse:
        fs.append(finding("W_WORSE", "info", "Gyengébben ment: " + ", ".join(c["name"] for c in worse) + ". Egy alkalom még nem trend; figyelj az alvásra és a pihenőidőre.",
                          "; ".join(f"{c['name']}: {num(c['pct'])}%" for c in worse)))
    fs += balance(inp.get("recent", []))
    return {"metrics": {"total_sets": total_sets, "volume_kg": rnd(volume, 1), "prs": prs, "load": rnd(total_sets * 4.0, 1),
                        "muscle_sets": muscle_sets([{"primary": e["primary"], "secondary": e["secondary"], "sets": len(e["sets"])} for e in inp["exercises"]]),
                        "compare": compare, "suggestions": suggestions},
            "findings": fs}
