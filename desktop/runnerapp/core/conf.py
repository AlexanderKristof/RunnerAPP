"""Küszöbök és listák: shared/coach/config.json + a felhasználó felülírásai. A mag minden része innen olvas, számot nem éget be."""
import json

from ..paths import shared_dir

SPEC = json.loads((shared_dir() / "coach/config.json").read_text("utf-8"))
_values: dict = {}
_lists: dict = {}


def _number(x):
    return isinstance(x, (int, float)) and not isinstance(x, bool) and x == x and abs(x) < 1e12


def clean_items(name, items):
    """Hibás vagy hiányos sorból használható sor: az alapérték tölti ki. A zárolt (beépített) elemek nem tűnhetnek el."""
    spec = SPEC["lists"][name]
    base = {i["code"]: i for i in spec["items"]}
    out, seen = [], set()
    for i in items if isinstance(items, list) else []:
        if not isinstance(i, dict) or not isinstance(i.get("code"), str) or not i["code"] or i["code"] in seen or (spec.get("fixed") and i["code"] not in base):
            continue
        seen.add(i["code"])
        d = {**(base.get(i["code"]) or spec.get("new") or {})}
        for f in spec["fields"]:
            v, k = i.get(f["key"]), f["key"]
            if f["type"] in ("num", "flag") and _number(v) and v >= -1000:
                d[k] = v if f["type"] == "num" else int(v != 0)
            elif f["type"] not in ("num", "flag") and isinstance(v, str) and (v.strip() or k != "name") and (f["type"] != "choice" or v in f["options"]):
                d[k] = v.strip()
        out.append({**d, "code": i["code"]})
    return out + [dict(i) for i in spec["items"] if i.get("locked") and i["code"] not in seen]


def apply(overrides=None):
    """overrides: {"values": {kulcs: szám}, "lists": {név: [elemek]}}. Ismeretlen kulcsot kihagy, a számot a megengedett sávba szorítja."""
    o = overrides if isinstance(overrides, dict) else {}
    vals, lists = o.get("values"), o.get("lists")
    vals, lists = vals if isinstance(vals, dict) else {}, lists if isinstance(lists, dict) else {}
    _values.clear()
    _lists.clear()
    for k, s in SPEC["values"].items():
        _values[k] = min(s["max"], max(s["min"], vals[k])) if _number(vals.get(k)) else s["value"]
    for k, s in SPEC["lists"].items():
        _lists[k] = (clean_items(k, lists[k]) if k in lists else None) or [dict(i) for i in s["items"]]


apply()


def v(key):
    return _values[key]


def values():
    return _values


def items(name):
    return _lists[name]


def find(name, code):
    return next((i for i in _lists[name] if i["code"] == code), None)


def run_type(code):
    """Ismeretlen (pl. törölt saját) típus: könnyű futásként viselkedik."""
    return find("run_types", code) or {**find("run_types", "EASY"), "code": code, "name": "Futás"}


def is_walk(code):
    return bool(run_type(code)["walk"])


def sport(code):
    """run, treadmill, walk, bike vagy swim"""
    t = run_type(code)
    return "walk" if t["walk"] else t.get("sport") or "run"


def is_run(code):
    """Kinti futás vagy futópad: csak ez számít a futások átlagaiba, rekordjaiba és a tervbe."""
    return sport(code) in ("run", "treadmill")
