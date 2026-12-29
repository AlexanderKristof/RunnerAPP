"""Kimondott edzés értelmezése („fekvőtámasz háromszor tizenkettő”, „megvolt az edzés”) és az edzés időigénye öltözéssel együtt."""
import re

from . import conf
from .planfile import fold, match_exercise
from .util import rint

ONES = ["egy", "ketto", "harom", "negy", "ot", "hat", "het", "nyolc", "kilenc"]
NUM = {"ket": 2, "harma": 3, "tiz": 10, "husz": 20, "szaz": 100}
for _i, _u in enumerate(ONES):
    NUM[_u] = _i + 1
    for _t, _n in (("tizen", 10), ("huszon", 20), ("harminc", 30), ("negyven", 40), ("otven", 50), ("hatvan", 60), ("hetven", 70), ("nyolcvan", 80), ("kilencven", 90)):
        NUM[_t + _u] = _n + _i + 1
        if _n >= 30:
            NUM[_t] = _n
for _t in ("tizen", "huszon", "harminc", "negyven", "otven", "hatvan", "hetven", "nyolcvan", "kilencven"):
    NUM[_t + "ket"] = NUM[_t + "ketto"]
UNITS = [("x", r"x|szor|szer|sorozat[a-z]*|szeria[a-z]*|kor|kort|korben"), ("reps", r"ismetles[a-z]*|ism|db|darab[a-z]*"), ("kg", r"kg|kilo[a-z]*"), ("s", r"mp|masodperc[a-z]*"), ("min", r"perc[a-z]*"), ("h", r"ora[a-z]*"), ("m", r"m|meter[a-z]*")]
FILL = set("""a az es is meg majd aztan utana plusz illetve volt voltak ma mai reggel delelott delutan este tegnap tegnapelott csinaltam megcsinaltam nyomtam lenyomtam megvolt megvan kesz letudtam befejeztem vegeztem elvegeztem
 ird irj be naplozd naplo naploba edzes edzest edzeseket edzettem edzesen figyelsz na hat szoval akkor most en ezt azt hogy volt egy osszesen kb korulbelul oldalankent karonkent labankent mindket egyenkent sulyzoval sullyal suly kilos""".split())
DONE = r"\bedzettem\b|\bedzes[a-z]*\b.*\b(megvan|megvolt|kesz|megcsinaltam|letudtam|lenyomtam|befejeztem|elvegeztem|vegeztem|csinaltam)\b|\b(megcsinaltam|megvan|megvolt|kesz|lenyomtam|letudtam|befejeztem|elvegeztem|vegeztem|csinaltam|naplozd|ird be|pipald ki)\b.*\bedzes"
NOT = r"\?|\b(nem|holnap[a-z]*|majd fog[a-z]*|fogok|emlekeztess|emlekezteto[a-z]*|szolj|ebressz|ertesits|naptar[a-z]*|pihenonap[a-z]*|ettem|ittam|futas[a-z]*|futottam)\b|^(mi|mit|mennyi|mennyit|mikor|hany|hogy|hogyan|milyen|mutasd|miert)\b"


def _value(w):
    """Szám szóból: „tizenkettőt”, „tízet” is."""
    for k in (w, *(w[:-len(e)] for e in ("ot", "et", "at", "os", "es", "as", "t") if w.endswith(e))):
        if k in NUM:
            return float(NUM[k])
    return None


def _tokens(text):
    out = []
    s = re.sub(r"\b[Hh]át\b", " ", text)
    for w in re.findall(r"[0-9]+(?:\.[0-9]+)?|[a-z]+|[,;.+]", fold(s)):
        if w[0].isdigit():
            out.append(("n", float(w)))
        elif not w[0].isalpha():
            out.append(("sep", w))
        elif w in ("es", "majd", "aztan", "utana", "plusz", "illetve", "meg"):
            out.append(("sep", w))
        elif w == "fel":
            out.append(("n", 0.5))
        elif w == "masfel":
            out.append(("n", 1.5))
        elif re.fullmatch(".+(szor|szer)", w) and (v := _value(w[:-4])) is not None:
            out += [("n", v), ("u", "x")]
        elif (u := next((k for k, r in UNITS if re.fullmatch(r, w)), None)) and out and out[-1][0] == "n":
            out.append(("u", u))
        elif (v := _value(w)) is not None:
            out.append(("n", v))
        else:
            out.append(("w", w))
    # „egy” névelőként nem szám
    return [t for i, t in enumerate(out) if not (t == ("n", 1.0) and i + 1 < len(out) and out[i + 1][0] == "w")]


def _groups(tokens):
    """Szám- és névcsoportok sorrendben: ("n", [(érték, egység)]), ("w", [szavak]), ("sep", None)."""
    g = []
    for i, (k, v) in enumerate(tokens):
        if k == "n":
            u = tokens[i + 1][1] if i + 1 < len(tokens) and tokens[i + 1][0] == "u" else ""
            if g and g[-1][0] == "n":
                g[-1][1].append((v, u))
            else:
                g.append(("n", [(v, u)]))
        elif k == "sep":
            g.append(("sep", None))
        elif k == "w" and v not in FILL:
            if g and g[-1][0] == "w":
                g[-1][1].append(v)
            else:
                g.append(("w", [v]))
    return g


def _sets(nums, measure):
    """A gyakorlathoz mondott számokból sorozatok."""
    count, reps, kg, sec, dist = None, [], None, None, None
    for v, u in nums:
        if u == "x":
            count = int(v)
        elif u == "kg":
            kg = v
        elif u == "s":
            sec = int(v)
        elif u == "min":
            sec = rint(v * 60)
        elif u == "m":
            dist = v
        elif u != "h":
            reps.append(int(v))
    if reps and not sec and measure == "time":
        reps, sec = [], reps[-1]
    elif reps and dist is None and measure == "distance":
        reps, dist = [], float(reps[-1])
    n = max(1, min(count or max(1, len(reps)), 20))
    out = []
    for i in range(n):
        r = reps[min(i, len(reps) - 1)] if reps else None
        out.append({"reps": r if r is None else min(r, 1000), "weight_kg": kg if kg is None or 0 < kg <= 500 else None, "duration_s": sec, "distance_m": dist})
    return out


def _find(words, exercises, mine):
    """A saját tervben vagy naplóban szereplő gyakorlat elsőbbséget kap; a szétírt név is jó („fekvő támasz”)."""
    names = [" ".join(words), "".join(words)]
    if words[-1][-1] == "t" and len(words[-1]) > 4:
        names.append(" ".join(words)[:-1])
    for pool in ([e for e in exercises if e["id"] in mine], exercises):
        for n in names:
            if x := match_exercise({"name": n, "exercises": pool}):
                return x
    return None


def parse(i):
    """i: text, exercises [{id, name, name_en, measure}], mine [azonosítók].
    → kind: "done" (a tervezett edzés megvan), "sets" (felsorolt gyakorlatok) vagy "", day: 0, -1, -2, minutes, items [{said, id, sets}]"""
    low, none = fold(i["text"]), {"kind": "", "day": 0, "minutes": None, "items": []}
    low = re.sub(r"^(?:(?:he|na)[ ,]+)?figyelsz[ ,.?!]+", "", low)
    if re.search(NOT, low):
        return none
    day = -2 if re.search(r"\btegnapelott\b", low) else -1 if re.search(r"\btegnap\b", low) else 0
    measure = {e["id"]: e.get("measure") or "reps" for e in i["exercises"]}
    g = _groups(_tokens(i["text"]))
    first = next((k for k, _ in g if k != "sep"), "")
    items, held, minutes = [], [], None  # held: a következő gyakorlathoz tartozó számok
    for n, (k, v) in enumerate(g):
        if k == "w":
            x = _find(v, i["exercises"], set(i.get("mine") or []))
            if x or held or n and g[n - 1][0] == "sep" and n + 1 < len(g) and g[n + 1][0] == "n":  # ismeretlen gyakorlat a saját számaival
                items.append({"said": " ".join(v), "id": x, "nums": held})
                held = []
        elif k == "n":
            v = list(v)
            if (t := next(((a, u) for a, u in v if u == "h"), None)) or (len(v) == 1 and v[0][1] == "min" and not items and not (n + 1 < len(g) and g[n + 1][0] == "w" and _find(g[n + 1][1], i["exercises"], set()))):
                minutes = rint(t[0] * 60) + sum(int(a) for a, u in v if u == "min") if t else int(v[0][0])
                continue
            after = n + 1 < len(g) and g[n + 1][0] == "w"  # közvetlenül egy név jön
            if not items:
                held = v if after or first == "n" else []
            elif after and (first == "n" or n and g[n - 1][0] == "sep" and any(u == "x" for _, u in v)):
                own = []
                while v and v[0][1] in ("kg", "reps") and not any(u == v[0][1] for _, u in items[-1]["nums"]):
                    own.append(v.pop(0))
                items[-1]["nums"] += own
                held = v
            else:
                items[-1]["nums"] += v
    items = [{"said": x["said"], "id": x["id"], "sets": _sets(x["nums"], measure.get(x["id"], "reps"))} for x in items if x["nums"]]
    if any(x["id"] for x in items):
        return {"kind": "sets", "day": day, "minutes": minutes, "items": items}
    return {"kind": "done", "day": day, "minutes": minutes, "items": []} if re.search(DONE, low) else none


def planned(i):
    """A terv szerinti sorozatok. i: item {sets, rep_min, rep_max}, last (a legutóbbi alkalom sorozatai), measure. A legutóbb elért számokat veszi, elsőre a terv alsó határát."""
    out = []
    for n in range(max(1, i["item"]["sets"])):
        s = i["last"][min(n, len(i["last"]) - 1)] if i.get("last") else {}
        low = i["item"]["rep_min"] or i["item"]["rep_max"] or None
        m = i["measure"]
        out.append({"reps": s.get("reps") or low if m not in ("time", "distance") else None, "weight_kg": s.get("weight_kg"), "duration_s": s.get("duration_s") or low if m == "time" else None,
                    "distance_m": s.get("distance_m") or (float(low) if low else None) if m == "distance" else None})
    return out


def time_need(i):
    """Mennyi időt vegyél el a napból. i: items [{sets, rep_min, rep_max, rest_s, measure, both}], past (a korábbi alkalmak percei), km, pace [gyors, lassú].
    → train: maga az edzés percben, measured: a saját korábbi edzéseidből, low és high: öltözéssel, átöltözéssel együtt"""
    past = sorted(x for x in (i.get("past") or [])[-7:] if 5 <= x <= 240)
    train, measured = 0.0, False
    if i.get("items"):
        if len(past) >= 2:
            train, measured = past[len(past) // 2], True
        else:
            for x in i["items"]:
                top = (x["rep_min"] + x["rep_max"]) / 2
                work = (top if x["measure"] == "time" else 30 if x["measure"] == "distance" else top * 3) * (2 if x.get("both") else 1)
                train += x["sets"] * (work + x["rest_s"]) / 60
    if i.get("km") and i.get("pace"):
        train += i["km"] * (i["pace"][0] + i["pace"][1]) / 120
    if train <= 0:
        return None
    around, spread = conf.v("prep_before_min") + conf.v("prep_after_min"), conf.v("prep_spread_min")
    return {"train": rint(train), "measured": measured, "low": rint(max(train, train + around - spread)), "high": rint(train + around + spread)}
