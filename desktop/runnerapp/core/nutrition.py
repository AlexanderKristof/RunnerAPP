"""Makrók, receptek, napi menü generálása, bevásárlólista."""
from .util import rint, rnd

MACROS = ("kcal", "protein", "carbs", "fat", "fiber", "salt")


def macros(food, grams):
    return {m: (food.get(f"{m}_100g") or 0.0) * grams / 100 for m in MACROS}


def total(items):
    """items: [{food, grams}]"""
    s = {m: 0.0 for m in MACROS}
    for i in items:
        for m, v in macros(i["food"], i["grams"]).items():
            s[m] += v
    return {m: rnd(v, 1) for m, v in s.items()}


def recipe_per_100g(items):
    """Recept mint étel: 100 g-ra vetített értékek (nyers összsúlyra)."""
    g = sum(i["grams"] for i in items)
    if g <= 0:
        return {f"{m}_100g": 0.0 for m in MACROS} | {"total_g": 0.0}
    t = {m: sum(macros(i["food"], i["grams"])[m] for i in items) for m in MACROS}
    return {f"{m}_100g": rnd(v / g * 100, 2) for m, v in t.items()} | {"total_g": rnd(g, 1)}


def role(f):
    """Milyen szerepet tölthet be az étel a generált menüben."""
    c, n, p = f["category"], f["name"], f.get("portion_label") or ""
    kcal, prot, fat = f["kcal_100g"], f["protein_100g"], f["fat_100g"]
    if c in ("hús", "hal") and prot >= 15 and fat <= 12:
        return "main"
    if c == "tejtermék" and prot >= 9 and fat <= 6:
        return "dairy"
    if n == "Tojás, egész":
        return "egg"
    if n in ("Burgonya, nyers", "Édesburgonya, nyers") or (c == "gabona" and "szárazon" in p):
        return "garnish"
    if c == "gabona" and fat <= 8 and ("szelet" in p or "darab" in p or "lap" in p or n == "Zabpehely"):
        return "bread"
    if c == "zöldség" and kcal <= 45 and prot < 5:
        return "veg"
    if c == "olajos mag":
        return "nut"
    if c == "gyümölcs" and kcal <= 100:
        return "fruit"
    if n in ("Olívaolaj", "Napraforgóolaj", "Repceolaj"):
        return "oil"
    return None


# étkezésenként: (szerep, kiinduló gramm, melyik szorzó mozgatja: p fehérje / c szénhidrát / None rögzített)
MEALS = {
    "breakfast": [("egg|dairy", 165, "p"), ("bread", 60, "c"), ("veg", 100, None)],
    "snack1": [("dairy", 200, "p"), ("fruit", 120, None), ("nut", 20, None)],
    "lunch": [("main", 180, "p"), ("garnish", 80, "c"), ("veg", 150, None), ("oil", 10, None)],
    "snack2": [("dairy", 150, "p"), ("fruit", 120, None), ("bread", 40, "c")],
    "dinner": [("main", 150, "p"), ("garnish", 70, "c"), ("veg", 150, None), ("oil", 10, None)],
}


def generate_day(foods, kcal, protein, seed, fixed=None):
    """Napi menü az engedélyezett ételekből ±5% kalória- és fehérjepontossággal. Kedvencek előnyben.
    fixed: [{slot, food_id}] – ezeket az ételeket megtartja (csere után)."""
    pools = {}
    for f in sorted((f for f in foods if f.get("allowed", 1)), key=lambda f: f["id"]):
        r = role(f)
        if r:
            pools.setdefault(r, []).append(f)
    for r, fs in pools.items():
        fav = [f for f in fs if f.get("favorite")]
        pools[r] = fav if fav else fs
    byid = {f["id"]: f for f in foods}
    x = (seed * 7919 + 17) % 2147483648
    best = None
    for _ in range(300):
        picks, used = [], set()
        for slot, parts in MEALS.items():
            kept = [byid[k["food_id"]] for k in (fixed or []) if k["slot"] == slot and k["food_id"] in byid]
            for roles, grams, scale in parts:
                have = [r for r in roles.split("|") if r in pools]
                x = (x * 1103515245 + 12345) % 2147483648
                opts = pools[have[(x // 65536) % len(have)]] if have else []
                opts = [f for f in opts if f["id"] not in used] or opts  # egy napon belül lehetőleg ne ismétlődjön
                x = (x * 1103515245 + 12345) % 2147483648
                keep = next((f for f in kept if role(f) in roles.split("|")), None)
                f = keep or (opts[(x // 65536) % len(opts)] if opts else None)
                if f:
                    used.add(f["id"])
                    g = 300 if "urgonya" in f["name"] else 55 if f["category"] == "tojás" and grams < 100 else grams
                    picks.append({"slot": slot, "food": f, "grams": float(g), "scale": scale})
        r = _solve(picks, kcal, protein)
        if r and (best is None or r[0] < best[0]):
            best = r
        if best and best[0] <= 0.05:
            break
    if best is None or best[0] > 0.05:
        return None
    items = [{"slot": p["slot"], "food_id": p["food"]["id"], "name": p["food"]["name"], "grams": g} for p, g in best[1]]
    return {"items": items, "totals": total([{"food": p["food"], "grams": g} for p, g in best[1]])}


def _solve(picks, kcal, protein):
    """Két szorzó (fehérjeforrások, szénhidrátforrások) lineáris egyenletrendszerből, 5 g-ra kerekítve."""
    s = {k: [0.0, 0.0] for k in ("p", "c", None)}
    for p in picks:
        m = macros(p["food"], p["grams"])
        s[p["scale"]][0] += m["kcal"]
        s[p["scale"]][1] += m["protein"]
    a, b, c, d = s["p"][0], s["c"][0], s["p"][1], s["c"][1]
    det = a * d - b * c
    if abs(det) < 1e-6:
        return None
    e, f = kcal - s[None][0], protein - s[None][1]
    fp, fc = (e * d - b * f) / det, (a * f - e * c) / det
    fp, fc = min(1.9, max(0.5, fp)), min(2.2, max(0.4, fc))
    out = []
    for p in picks:
        k = {"p": fp, "c": fc, None: 1.0}[p["scale"]]
        g = p["grams"] * k
        out.append((p, float(max(1, rint(g / 55)) * 55) if p["food"]["name"] == "Tojás, egész" else float(max(1, rint(g / 5)) * 5)))
    t = total([{"food": p["food"], "grams": g} for p, g in out])
    return max(abs(t["kcal"] - kcal) / kcal, abs(t["protein"] - protein) / protein), out


def shopping(items):
    """items: [{food, grams}] -> kategóriánként összesítve."""
    acc = {}
    for i in items:
        f = i["food"]
        k = (f["category"], f["name"])
        acc[k] = acc.get(k, 0.0) + i["grams"]
    return [{"category": c, "name": n, "grams": rnd(g)} for (c, n), g in sorted(acc.items())]
