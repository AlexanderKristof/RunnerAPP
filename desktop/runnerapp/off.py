"""Open Food Facts (nyílt adatbázis, ODbL)."""
import json
import urllib.error
import urllib.parse
import urllib.request

from .core.util import rnd

BASE, FIELDS = "https://world.openfoodfacts.org", "code,product_name,product_name_hu,brands,nutriments,serving_quantity"


def _f(v):
    try:
        return float(v)
    except (TypeError, ValueError):
        return None


def parse(p: dict) -> dict | None:
    """Termék → étel; ha hiányzik a név vagy a kalória, None."""
    n = p.get("nutriments") or {}
    kcal = _f(n.get("energy-kcal_100g"))
    if kcal is None and _f(n.get("energy_100g")) is not None:
        kcal = _f(n["energy_100g"]) / 4.184
    name = (p.get("product_name_hu") or p.get("product_name") or "").strip()
    if kcal is None or not name:
        return None
    brand = str(p.get("brands") or "").split(",")[0].strip()
    g = lambda k: rnd(min(1000.0, max(0.0, _f(n.get(k)) or 0.0)), 2)
    return {"name": f"{name} ({brand})" if brand and brand.lower() not in name.lower() else name, "category": "bolti termék", "kcal_100g": rnd(min(1000.0, kcal), 2), "protein_100g": g("proteins_100g"), "carbs_100g": g("carbohydrates_100g"),
            "fat_100g": g("fat_100g"), "fiber_100g": g("fiber_100g"), "salt_100g": g("salt_100g"), "barcode": p.get("code"), "source": "OFF", "default_portion_g": _f(p.get("serving_quantity")) or 100.0, "favorite": 0, "allowed": 1}


def _get(url):
    req = urllib.request.Request(url, headers={"User-Agent": "RunnerAPP/1.0 (Windows)"})
    try:
        with urllib.request.urlopen(req, timeout=25) as r:
            return json.load(r)
    except urllib.error.HTTPError as e:
        if e.code == 404:
            return {}
        raise RuntimeError("Túl sok keresés, várj egy percet." if e.code == 429 else f"Az Open Food Facts most nem válaszol ({e.code}).") from None
    except (urllib.error.URLError, TimeoutError):
        raise RuntimeError("Az Open Food Facts nem érhető el.") from None


def search(q: str) -> list[dict]:
    if q.isdigit() and len(q) >= 8:
        p = _get(f"{BASE}/api/v2/product/{q}.json?fields={FIELDS}").get("product")
        return [f for f in [parse(p)] if f] if p else []
    u = urllib.parse.urlencode({"search_terms": q, "search_simple": 1, "action": "process", "json": 1, "page_size": 25, "fields": FIELDS})
    return [f for f in map(parse, _get(f"{BASE}/cgi/search.pl?{u}").get("products") or []) if f]
