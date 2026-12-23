"""Alvás: egy éjszaka szakaszai és minősége, valamint a két hét tanulsága. A pontszám a program sajátja, nem az óráé."""
from . import conf
from .util import add_days, mean, rint, sd

LABELS = ((85, "Nagyon jó"), (70, "Jó"), (55, "Közepes"), (0, "Gyengébb éjszaka"))
LONG_WAKE = 5  # ennyi perctől számít külön ébredésnek


def hm(m):
    m = rint(m)
    return f"{m} p" if m < 60 else f"{m // 60} óra" if m % 60 == 0 else f"{m // 60} ó {m % 60} p"


def _minute(t):
    return int(t[11:13]) * 60 + int(t[14:16])


def night(i):
    """sleep_min: az összes alvás percben; sleep: {start, end (helyi idő), minutes, stages [{a, b, s}]} vagy None"""
    m, z = i.get("sleep_min"), i.get("sleep")
    out = {"minutes": m, "start": None, "end": None, "in_bed": None, "awake": None, "rem": None, "light": None, "deep": None, "wakes": None, "eff": None, "nap": None, "score": None, "label": None, "parts": []}
    if not m:
        return out
    goal = conf.v("sleep_goal_min")
    parts = [{"name": "Elég hosszú volt?", "points": rint(50 * min(1.0, m / goal)), "max": 50, "text": f"{hm(m)} alvás, a célod {hm(goal)}."}]
    if z:
        st, bed = z["stages"], z["minutes"]
        tot = {k: sum(x["b"] - x["a"] for x in st if x["s"] == k) for k in ("awake", "rem", "light", "deep", "sleep")}
        out.update(start=z["start"][11:16], end=z["end"][11:16], in_bed=bed)
        if st and bed > 0:
            asleep = bed - tot["awake"]
            seen = [n for n, x in enumerate(st) if x["s"] != "awake"]
            wakes = sum(1 for n, x in enumerate(st) if x["s"] == "awake" and x["b"] - x["a"] >= LONG_WAKE and seen and seen[0] < n < seen[-1])
            eff, good = rint(asleep / bed * 100), conf.v("sleep_eff_pct")
            out.update(awake=tot["awake"], wakes=wakes, eff=eff, nap=m - asleep if m - asleep >= 10 else None)
            parts.append({"name": "Nyugodt volt?", "points": rint(25 * min(1.0, max(0.0, (eff - good + 25) / 25))), "max": 25,
                          "text": f"Az ágyban töltött idő {eff}%-át aludtad át, " + (f"{wakes} hosszabb ébredéssel." if wakes else "hosszabb ébredés nélkül.")})
            if tot["deep"] + tot["rem"] > 0 and asleep > 0:
                share, want = rint((tot["deep"] + tot["rem"]) / asleep * 100), conf.v("sleep_deep_pct")
                out.update({k: tot[k] for k in ("rem", "light", "deep")})
                parts.append({"name": "Elég mély volt?", "points": rint(25 * min(1.0, share / want)), "max": 25, "text": f"Mély és REM alvás együtt {share}%, a jó arány legalább {rint(want)}%."})
    out["parts"] = parts
    if len(parts) > 1:  # csupán az időből nem mondunk minőséget
        out["score"] = rint(sum(p["points"] for p in parts) / sum(p["max"] for p in parts) * 100)
        out["label"] = next(t for lo, t in LABELS if out["score"] >= lo)
    return out


def summary(i):
    """A date napig tartó két hét átlagai és a tanácsok. days: [{date, sleep_min, sleep}]"""
    ds = [d for d in i["days"] if add_days(i["date"], -13) <= d["date"] <= i["date"] and d.get("sleep_min")]
    ns = [night(d) for d in ds]
    clock = lambda xs: f"{(rint(mean(xs)) + 720) // 60 % 24:02d}:{(rint(mean(xs)) + 720) % 60:02d}"
    beds = [float((_minute(d["sleep"]["start"]) - 720) % 1440) for d in ds if d.get("sleep")]  # déltől számolva, hogy az éjfél ne törje ketté
    ends = [float((_minute(d["sleep"]["end"]) - 720) % 1440) for d in ds if d.get("sleep")]
    scores, effs = [float(n["score"]) for n in ns if n["score"] is not None], [float(n["eff"]) for n in ns if n["eff"] is not None]
    avg, goal = mean([float(d["sleep_min"]) for d in ds]), conf.v("sleep_goal_min")
    out = {"nights": len(ds), "avg": rint(avg) if avg else None, "score": rint(mean(scores)) if scores else None, "bed": clock(beds) if beds else None, "wake": clock(ends) if ends else None,
           "spread": rint(sd(beds)) if len(beds) >= 3 else None, "tips": []}
    tip = lambda sev, text: out["tips"].append({"severity": sev, "text": text})
    if len(ds) < 3:
        tip("info", "Három éjszaka után itt látod majd, min érdemes változtatni.")
        return out
    if avg >= goal:
        tip("good", f"Átlagosan {hm(avg)} az alvásod, ezzel megvan a célod. Így tovább!")
    else:
        tip("info", f"Átlagosan {hm(avg)} az alvásod, a célod {hm(goal)}. " + (f"Már {rint(goal - avg)} perccel korábbi lefekvés elég hozzá." if goal - avg <= 45 else "Kezdd azzal, hogy ma fél órával korábban fekszel le."))
    if out["spread"] is not None and out["spread"] > conf.v("sleep_shift_min"):
        tip("info", f"A lefekvésed ideje nagyjából {out['spread']} perccel ingadozik. Egy állandó időpont, például {out['bed']}, sokat segíthet.")
    elif out["spread"] is not None:
        tip("good", f"Rendszeres időben fekszel le, általában {out['bed']} körül.")
    if len(effs) >= 3 and mean(effs) < conf.v("sleep_eff_pct"):
        tip("info", "Éjjel sokat vagy ébren. Segíthet a hűvösebb, sötét szoba, és ha lefekvés előtt fél órával leteszed a telefont.")
    return out
