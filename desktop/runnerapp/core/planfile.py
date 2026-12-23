"""Excel-terv olvasása: a munkafüzet cellái, majd a felismert napok, étkezések és edzések. Nem ment semmit."""
import datetime as dt
import io
import re
import unicodedata
import xml.etree.ElementTree as ET
import zipfile

from .life import hu_date

LIMIT = 30_000_000  # kicsomagolva ennél nagyobb munkafüzetet nem nyitunk meg
SLOTS = {"reggeli": "breakfast", "tizorai": "snack1", "ebed": "lunch", "uzsonna": "snack2", "vacsora": "dinner", "extra": "extra"}
SAME = {"mellhez huzas": "lehuzas csigan"}


def read(data: bytes) -> list:
    """xlsx -> [{name, rows: [[szöveg]]}]. A képletek mentett eredményét adja; a dátum a táblázat napszáma marad."""
    try:
        z = zipfile.ZipFile(io.BytesIO(data))
        if sum(i.file_size for i in z.infolist()) > LIMIT:
            raise ValueError("ez a táblázat túl nagy")

        def xml(name):
            b = z.read(name)
            if b"<!DOCTYPE" in b[:2000]:
                raise ValueError("hibás táblázat")
            return ET.fromstring(b)
        tag = lambda e: e.tag.rpartition("}")[2]
        find = lambda e, n: [x for x in e.iter() if tag(x) == n]
        text = lambda e: "".join(x.text or "" for x in find(e, "t"))
        shared = [text(x) for x in find(xml("xl/sharedStrings.xml"), "si")] if "xl/sharedStrings.xml" in z.namelist() else []
        rel = {x.get("Id"): x.get("Target").lstrip("/") for x in find(xml("xl/_rels/workbook.xml.rels"), "Relationship")}
        out = []
        for s in find(xml("xl/workbook.xml"), "sheet"):
            p = rel[next(v for k, v in s.attrib.items() if k.rpartition("}")[2] == "id" and k != "id")]
            rows = []
            for r in find(xml(p if p.startswith("xl/") else "xl/" + p), "row")[:2000]:
                row = []
                for c in find(r, "c"):
                    n = 0
                    for ch in re.match(r"[A-Z]*", c.get("r") or "").group():
                        n = n * 26 + ord(ch) - 64
                    n = n or len(row) + 1
                    if n > 200:
                        continue
                    v = next((x.text or "" for x in c if tag(x) == "v"), "")
                    row += [""] * (n - len(row))
                    row[n - 1] = (shared[int(v)] if c.get("t") == "s" and v else text(c) if c.get("t") == "inlineStr" else v).strip()
                rows.append(row)
            out.append({"name": s.get("name"), "rows": rows})
        return out
    except (zipfile.BadZipFile, KeyError, ET.ParseError, IndexError, StopIteration, RuntimeError, AttributeError):
        raise ValueError("ez nem olvasható Excel-fájl (.xlsx kell)") from None


def fold(s):
    """Kisbetűs, ékezet nélküli szöveg egységes kötő- és szorzásjelekkel, tizedesponttal."""
    s = "".join(c for c in unicodedata.normalize("NFD", s.lower()) if not unicodedata.combining(c))
    return re.sub(r"(?<=[0-9]),(?=[0-9])", ".", re.sub(r"\s+", " ", re.sub("[–—−]", "-", s.replace("×", "x")))).strip()


def _num(s):
    m = re.fullmatch(r"-?[0-9]+(\.[0-9]+)?([eE]-?[0-9]+)?", fold(s).replace(" ", ""))
    return float(m.group()) if m else None


def _date(s):
    n = _num(s)
    if n is not None and 40000 <= n < 80000:
        return (dt.date(1899, 12, 30) + dt.timedelta(days=int(n))).isoformat()
    m = re.match(r"([0-9]{4})[-./] ?([0-9]{1,2})[-./] ?([0-9]{1,2})", s)
    try:
        return dt.date(*map(int, m.groups())).isoformat() if m else None
    except ValueError:
        return None


def _table(sheets, need):
    """Az első lap és sor, amelynek a fejlécében minden keresett szó megvan: (oszlopnevek, a sorok alatta)"""
    for s in sheets:
        for i, r in enumerate(s["rows"][:30]):
            h = [fold(x) for x in r]
            if all(any(x.startswith(w) for x in h) for w in need):
                return h, s["rows"][i + 1:]
    return [], []


def _col(h, *names, but=()):
    return next((i for i, x in enumerate(h) if any(n in x for n in names) and not any(b in x for b in but)), None)


def _code(texts, codes):
    """Melyik edzésre utal a szöveg: „A edzés”, „edzés: A”, az edzéslap kódja, vagy ha csak egy edzés van, akkor az."""
    for s in texts:
        m = re.search("(?<![A-Za-zÀ-ž0-9])([A-Z])[ -]edzés", s) or re.search("[Ee]dzés:? ?[(]?([A-Z])(?![A-Za-zÀ-ž0-9])", s)
        if m:
            return m.group(1)
    plain = lambda s: " " + re.sub("[^a-z0-9]+", " ", fold(s)).strip() + " "
    for s in texts:
        for c in codes:
            if len(c) > 1 and plain(c) in plain(s):
                return c
    return codes[0] if len(codes) == 1 else None


def pace_in(text):
    """A szövegben megadott tempósáv mp/km-ben, pl. „6:30–6:50/km”."""
    p = re.search(r"([0-9]{1,2}):([0-9]{2}) ?- ?([0-9]{1,2}):([0-9]{2})", fold(text))
    g = [int(x) for x in p.groups()] if p else None
    return sorted([g[0] * 60 + g[1], g[2] * 60 + g[3]]) if g else None


def usual(paces):
    """A leggyakoribb tempósáv; egyenlőségnél a korábbi."""
    return max(paces, key=paces.count) if paces else None


def _training(title, detail, codes):
    """Egy nap edzése a szövegéből: (típus, futás, sablonkód, legfeljebb hány sorozat). Futás mellett is lehet edzés; "" = van, de nem derül ki, melyik."""
    t, d = fold(title), fold(detail)
    n = re.search(r"([0-9]+) ?sorozat", d)
    most = int(n.group(1)) if n else None
    if "futas" in t:
        kind = "INTERVAL" if "szakasz" in t or "interv" in t else "TEMPO" if "tempo" in t else "LONG" if "hosszu" in t else "RECOVERY" if "regener" in t else "EASY"
        km = re.search(r"([0-9]+(?:\.[0-9]+)?) ?km", t)
        h = re.search(r"pulzus[^0-9]{0,12}([0-9]{2,3})(?: ?- ?([0-9]{2,3}))?(?![0-9]| alatt)", d)
        st = re.search(r"([0-9]+) ?x ?[0-9]+ ?mp[^.;]*gyorsit", d)
        too = "nincs edzes" not in d and re.search("edzes(?! utan| elott)|sulyzo", f"{t}. {d}")
        code = (_code((title, detail), codes) or "") if too and codes else None
        return "RUN", {"kind": kind, "km": float(km.group(1)) if km else None, "pace": pace_in(detail),
                       "hr_min": int(h.group(1)) if h and h.group(2) else None, "hr_max": int(h.group(2) or h.group(1)) if h else None, "strides": int(st.group(1)) if st else 0}, code, most if code else None
    if "edzes" in t or "sulyzo" in t or "erosit" in t:
        c = re.match(r"([a-z]) edzes", t)
        return "WORKOUT", None, c.group(1).upper() if c else _code((title, detail), codes), most
    return ("REST" if not t or "piheno" in t or "seta" in t else None), None, None, None


def parse(sheets):
    """-> {days, meals, workouts, problems}. A program által ismert forma: Dátum + Edzés + étkezésoszlopok; Kód + kcal; Edzés + Gyakorlat + Sorozat."""
    problems, days, meals, workouts = [], [], [], []
    h, rows = _table(sheets, ("kod", "kcal"))
    if h:
        code, typ, what, kcal, prot = _col(h, "kod"), _col(h, "tipus", "etkezes"), _col(h, "mit", "nev", "etel", "leiras"), _col(h, "kcal"), _col(h, "feherje")
        for r in rows:
            g = lambda i, r=r: r[i] if i is not None and i < len(r) else ""
            if g(code) and (k := _num(g(kcal))) and k > 0:
                meals.append({"code": g(code), "slot": SLOTS.get(fold(g(typ))), "name": g(what) or g(code), "kcal": k, "protein": _num(g(prot)) or 0.0})
    known = {m["code"].lower(): m["code"] for m in meals}
    h, rows = _table(sheets, ("edzes", "gyakorlat", "sorozat"))
    if h:
        code, ex, sets, note = _col(h, "edzes"), _col(h, "gyakorlat"), _col(h, "sorozat"), _col(h, "megjegyzes")
        by, cur = {}, ""
        for r in rows:
            g = lambda i, r=r: r[i] if i is not None and i < len(r) else ""
            cur = g(code) or cur
            m = re.match(r"([0-9]+) ?x ?([0-9]+)(?: ?- ?([0-9]+))?( ?mp)?", fold(g(sets)))
            if g(ex) and cur and m:
                a, b = int(m.group(2)), int(m.group(3) or m.group(2))
                extra = re.sub(r"^[0-9]+ ?[x×X] ?[0-9]+(?: ?[-–] ?[0-9]+)? ?(?:mp)? ?", "", g(sets)).strip()
                by.setdefault(cur.upper().replace(" EDZÉS", ""), []).append({"name": g(ex), "sets": int(m.group(1)), "rep_min": a, "rep_max": b, "timed": bool(m.group(4)), "note": ". ".join(x for x in (extra, g(note)) if x)})
        workouts = [{"code": k, "items": v} for k, v in by.items()]
    h, rows = _table(sheets, ("datum", "edzes"))
    if not h:
        return {"days": [], "meals": meals, "workouts": workouts, "problems": ["Nem találtam olyan lapot, amelyen van „Dátum” és „Edzés” oszlop."]}
    date, train, detail, move = _col(h, "datum"), _col(h, "edzes", but=("kesz",)), _col(h, "reszlet"), _col(h, "seta", "mozgas")
    done, steps, weight, bloat, note = _col(h, "kesz"), _col(h, "lepes"), _col(h, "suly", but=("sulyzo",)), _col(h, "puffad"), _col(h, "megjegyzes")
    slot_of = [(i, SLOTS[x]) for i, x in enumerate(h) if x in SLOTS]
    for r in rows:
        g = lambda i, r=r: r[i] if i is not None and i < len(r) else ""
        d = _date(g(date))
        if not d or any(x["date"] == d for x in days):
            continue
        typ, rn, code, most = _training(g(train), g(detail), [w["code"] for w in workouts])
        if code == "":
            code = None
            problems.append(f"{d}: nem derült ki, melyik edzés tartozik a futás mellé.")
        if typ is None:
            problems.append(f"{d}: nem ismertem fel az edzést: {g(train)}")
        eat = []
        for i, slot in slot_of:
            cell = g(i)
            for c in [cell] if cell.lower() in known else [x.strip() for x in re.split(r"[,;]| \+ ", cell) if x.strip()]:
                if c.lower() in known:
                    eat.append({"slot": slot, "code": known[c.lower()]})
                else:
                    problems.append(f"{d}: ismeretlen étkezéskód: {c}")
        w, s, b = _num(g(weight)), _num(g(steps)), re.match(r"[1-5]", fold(g(bloat)))
        days.append({"date": d, "type": typ, "title": g(train), "text": ". ".join(x for x in (g(detail), g(move)) if x), "run": rn, "workout": code, "max_sets": most, "meals": eat, "done": fold(g(done)) in ("x", "igen", "kesz", "1", "true"),
                     "steps": int(s) if s is not None and 0 <= s < 200000 else None, "weight": w if w is not None and 30 <= w <= 300 else None, "bloat": int(b.group()) if b else None, "note": g(note)})
    for d in days:  # ahol nincs tempó, ott a terv többi hasonló futásáé érvényes, nem a program becslése
        if d["run"] and not d["run"]["pace"] and d["run"]["kind"] != "INTERVAL":
            d["run"]["pace"] = usual([x["run"]["pace"] for x in days if x["run"] and x["run"]["kind"] == d["run"]["kind"] and x["run"]["pace"] and pace_in(x["text"])])
    if not days:
        problems.append("Nem találtam dátummal kitöltött napot.")
    return {"days": days, "meals": meals, "workouts": workouts, "problems": problems}


def usable(d, today):
    """Átvehető nap: a mai és a későbbi, a múltból csak az, amit elvégzettnek jelöltek."""
    return d["type"] is not None and (d["date"] >= today or d["done"])


def summary(i):
    """Beolvasás előtti összegzés soronként. i: data, today"""
    p, t = i["data"], i["today"]
    use = [d for d in p["days"] if usable(d, t)]
    n = lambda k: sum(d["type"] == k for d in use)
    out = []
    if use:
        both = sum(d["type"] == "RUN" and bool(d["workout"]) for d in use)
        out.append(f"{len(use)} nap terve {hu_date(use[0]['date'])} – {hu_date(max(d['date'] for d in use))} között: {n('RUN')} futás{f' (ebből {both} edzéssel együtt)' if both else ''}, {n('WORKOUT')} edzés, {n('REST')} pihenőnap.")
    if skip := sum(d["type"] is not None for d in p["days"]) - len(use):
        out.append(f"{skip} elmúlt nap kimarad, mert nincs késznek jelölve.")
    if eat := sum(d["date"] >= t and bool(d["meals"]) for d in p["days"]):
        out.append(f"{eat} nap étrendje, {len(p['meals'])} ételkóddal.")
    if p["workouts"]:
        out.append("Edzések: " + ", ".join(f"{w['code']} ({len(w['items'])} gyakorlat)" for w in p["workouts"]) + ".")
    if log := sum(any(d[k] is not None for k in ("steps", "weight", "bloat")) for d in p["days"]):
        out.append(f"{log} nap kitöltött adatai (lépés, súly, közérzet).")
    return out + p["problems"]


def match_exercise(i):
    """A legjobban illő gyakorlat azonosítója vagy None. i: name, exercises [{id, name, name_en}]. „vagy” esetén a jobban illő változat."""
    best = None
    for part in fold(i["name"]).split(" vagy "):
        words = [w for w in re.split("[^a-z0-9]+", SAME.get(part, part)) if w]
        for e in i["exercises"]:
            for name in (e["name"], e.get("name_en") or ""):
                have = [w for w in re.split("[^a-z0-9]+", fold(name)) if w]
                hit = sum(any(w[:6] == x[:6] or min(len(w), len(x)) >= 5 and w[:5] == x[:5] for x in have) for w in words)
                if words and have and hit * 10 >= len(words) * 7:
                    key = (-(hit * 100 // len(words)), have[0][:5] != words[0][:5], abs(len(have) - len(words)), len(name), name, e["id"])
                    best = min(best, key) if best else key
    return best[-1] if best else None


def run_plan(r, base, note):
    """A felismert futás a program saját formájában. base: plan.build_run eredménye."""
    out = {**base, "note": note}
    if r["pace"]:
        out["pace"] = r["pace"]
    if r["hr_max"]:
        out["hr"] = [r["hr_min"] or min(base["hr"][0], r["hr_max"] - 10), r["hr_max"]]
    if r["strides"]:
        out["strides"] = r["strides"]
    return out
