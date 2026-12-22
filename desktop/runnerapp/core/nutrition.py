"""Makrók, receptek, napi menü generálása, bevásárlólista."""
from . import conf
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
    """Milyen szerepet tölthet be az étel a generált menüben: a `food_roles` lista első illő sora dönt."""
    part = lambda s: [x for x in (s or "").split("|") if x]
    for r in conf.items("food_roles"):
        cat, names, por = part(r["category"]), part(r["names"]), part(r["portion"])
        if (cat and f["category"] not in cat) or (names and f["name"] not in names) or f["name"] in part(r["not_names"]) or (por and not any(x in (f.get("portion_label") or "") for x in por)):
            continue
        if (cat or names or por) and r["min_protein"] <= f["protein_100g"] <= r["max_protein"] and f["fat_100g"] <= r["max_fat"] and f["kcal_100g"] <= r["max_kcal"]:
            return r["role"]
    return None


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
    meals = {}
    for m in conf.items("menu"):
        meals.setdefault(m["slot"], []).append((m["role"], m["grams"], m["scale"] or None))
    byid = {f["id"]: f for f in foods}
    x = (seed * 7919 + 17) % 2147483648
    best = None
    for _ in range(300):
        picks, used = [], set()
        for slot, parts in meals.items():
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
