"""A közös szabálymotor: a shared/coach/rules.json szabályait értékeli ki tényekre (egymásba ágyazott szótárakra).

Szabály: id, scope, when (kifejezés), severity, section, prio, text (változatok), why; elhagyható: why_key (ha a why több változat), at (hely a futásban), unless (kizáró
szabályok), each (lista, elemenként `it`), todo (teendő szövege), needs. Új szabályhoz elég egy új sor a JSON-ban.
Kifejezés: and or not, összehasonlítás, + - * /, has(x) abs min max in(x, a, b); a cfg.* a beállított küszöb.
Hiányzó adattal a művelet hiányzó, az összehasonlítás hamis. Sablon: {kifejezés|formátum}, [[elhagyható rész, ha nincs adata]].
"""
import json
import re

from ..paths import shared_dir
from . import conf
from .util import clock, day, num, pace, rint

RULES = json.loads((shared_dir() / "coach/rules.json").read_text("utf-8"))["rules"]
TOKEN = re.compile(r"\s*(?:(\d+(?:\.\d+)?)|'([^']*)'|([^\W\d]\w*(?:\.\w+)*)|(==|!=|<=|>=|[-+*/()<>,]))")
ORDER = {"alert": 0, "warn": 1, "good": 1, "info": 1}
_cache: dict = {}


def parse(src):
    """Kifejezés -> fa. Csúcs: ("num", x) ("str", s) ("path", […]) ("call", név, […]) ("op", jel, a, b) ("not", a) ("and"/"or", a, b)"""
    if src in _cache:
        return _cache[src]
    toks, i = [], 0
    while i < len(src.rstrip()):
        m = TOKEN.match(src, i)
        if not m:
            raise ValueError(f"hibás kifejezés: {src} @{i}")
        toks.append(("num", float(m[1])) if m[1] else ("str", m[2]) if m[2] is not None else ("id", m[3]) if m[3] else ("sym", m[4]))
        i = m.end()
    pos = [0]

    def peek(*vals):
        return pos[0] < len(toks) and toks[pos[0]][0] in ("sym", "id") and toks[pos[0]][1] in vals

    def take():
        if pos[0] >= len(toks):
            raise ValueError(f"csonka kifejezés: {src}")
        pos[0] += 1
        return toks[pos[0] - 1]

    def binary(sub, *ops):
        def f():
            a = sub()
            while peek(*ops):
                op = take()[1]
                a = (op, a, sub()) if op in ("and", "or") else ("op", op, a, sub())
            return a
        return f

    def primary():
        k, x = take()
        if k in ("num", "str"):
            return (k, x)
        if (k, x) == ("sym", "("):
            a = expr()
            close()
            return a
        if (k, x) == ("sym", "-"):
            return ("op", "-", ("num", 0.0), primary())
        if k != "id":
            raise ValueError(f"hibás kifejezés: {src}")
        if not peek("("):
            return ("path", x.split("."))
        take()
        args = [expr()]
        while peek(","):
            take()
            args.append(expr())
        close()
        return ("call", x, args)

    def close():
        if take() != ("sym", ")"):
            raise ValueError(f"hiányzó zárójel: {src}")

    def negation():
        if peek("not"):
            take()
            return ("not", negation())
        return compare()
    add = binary(binary(primary, "*", "/"), "+", "-")
    compare = binary(add, "==", "!=", "<=", ">=", "<", ">")
    expr = binary(binary(negation, "and"), "or")
    tree = expr()
    if pos[0] != len(toks):
        raise ValueError(f"fölösleges rész: {src}")
    _cache[src] = tree
    return tree


def truthy(x):
    return x is not None and x is not False and x != 0 and x != "" and x != [] and x != {}


def lookup(facts, path):
    x = facts
    for p in path:
        x = x.get(p) if isinstance(x, dict) else x[int(p)] if isinstance(x, list) and p.isdigit() and int(p) < len(x) else None
        if x is None:
            return None
    return x


def ev(t, facts):
    k = t[0]
    if k in ("num", "str"):
        return t[1]
    if k == "path":
        x = lookup(facts, t[1])
        return float(x) if isinstance(x, int) and not isinstance(x, bool) else x
    if k == "not":
        return not truthy(ev(t[1], facts))
    if k == "and":
        return truthy(ev(t[1], facts)) and truthy(ev(t[2], facts))
    if k == "or":
        return truthy(ev(t[1], facts)) or truthy(ev(t[2], facts))
    if k == "call":
        a = [ev(x, facts) for x in t[2]]
        if t[1] == "has":
            return a[0] is not None
        if t[1] == "in":
            return a[0] is not None and a[0] in a[1:]
        if any(x is None for x in a):
            return None
        return {"abs": lambda: abs(a[0]), "min": lambda: min(a), "max": lambda: max(a), "len": lambda: float(len(a[0]))}[t[1]]()
    a, b = ev(t[2], facts), ev(t[3], facts)
    if t[1] in ("==", "!="):
        return a is not None and b is not None and (a == b) == (t[1] == "==")
    if not isinstance(a, float) or not isinstance(b, float):
        return False if t[1] in ("<", ">", "<=", ">=") else None
    if t[1] == "/":
        return a / b if b != 0 else None
    return {"<": a < b, ">": a > b, "<=": a <= b, ">=": a >= b, "+": a + b, "-": a - b, "*": a * b}[t[1]]


def check(src, facts):
    return truthy(ev(parse(src), facts))


MONTHS = ("jan.", "febr.", "márc.", "ápr.", "máj.", "jún.", "júl.", "aug.", "szept.", "okt.", "nov.", "dec.")
DAYS = ("hétfő", "kedd", "szerda", "csütörtök", "péntek", "szombat", "vasárnap")


def fmt(x, f):
    if isinstance(x, list):
        return ", ".join(fmt(i, f) for i in x)
    if isinstance(x, str):
        if f in ("type", "Type"):
            n = conf.run_type(x)["name"]
            return n[:1].lower() + n[1:] if f == "type" else n
        if f == "date":
            d = day(x)
            return f"{MONTHS[d.month - 1]} {d.day}. ({DAYS[d.weekday()]})"
        return x[:1].upper() + x[1:] if f == "cap" else x
    if f in ("pace", "clock"):
        return pace(x) if f == "pace" else clock(x)
    if f in ("a0", "A0"):  # névelővel: a 2, az 5, az 1, az 1200
        s = num(x, 0)
        return ("a" if f == "a0" else "A") + ("z " if s[0] == "5" or s == "1" or (s[0] == "1" and len(s) == 4) else " ") + s
    if f == "min":
        return num(x / 60, 0)
    if f == "hour":
        return num(x / 60, 1)
    if f == "tens":
        return num(rint(x / 10) * 10, 0)
    if f[:1] == "+":
        s = num(x, int(f[1:]))
        return s if s[0] == "-" or s == "0" else "+" + s
    return num(x, int(f or 1))


def render(tpl, facts):
    """Kitöltött sablon, vagy None, ha egy kötelező adat hiányzik."""
    def fill(s):
        out, i = [], 0
        for m in re.finditer(r"\{([^{}|]+)(?:\|([^{}]*))?\}", s):
            x = ev(parse(m[1]), facts)
            if x is None or x is True or x is False:
                return None
            out += [s[i:m.start()], fmt(x, m[2] or "")]
            i = m.end()
        return "".join(out) + s[i:]
    parts = []
    for n, p in enumerate(re.split(r"\[\[(.*?)\]\]", tpl)):
        x = fill(p)
        if x is None and n % 2 == 0:
            return None
        parts.append(x or "")
    return "".join(parts)


def pick(variants, seed, rule_id):
    """Napról napra más változat, de ugyanarra a napra mindig ugyanaz – mindkét nyelvben azonosan."""
    n = len(variants)
    k = (seed + sum(ord(c) for c in rule_id)) % n
    return variants[k:] + variants[:k]


def run(scope, facts, seed=0, skip=()):
    """Az adott terület összes találata, fontosság szerint. A `main` jelöltek látszanak alapból."""
    facts = {**facts, "cfg": conf.values()}
    hits = []
    for n, r in enumerate(RULES):
        if scope not in r["scope"].split():
            continue
        for x in (lookup(facts, r["each"].split(".")) or []) if r.get("each") else [None]:
            f = facts if x is None else {**facts, "it": x}
            if r.get("when") and not check(r["when"], f):
                continue
            text = next((t for t in (render(t, f) for t in pick(r["text"], seed, r["id"])) if t), None)
            why = r.get("why") or ""
            if isinstance(why, dict):  # a miért egy tény értékétől függ
                why = why.get(ev(parse(r["why_key"]), f)) or ""
            why = render(why, f)
            why = why.strip() if why is not None else None
            if text is None or why is None:
                continue
            at = lookup(f, r["at"].split(".")) if r.get("at") else None
            p = r.get("prio", 50)
            p = p if isinstance(p, (int, float)) else ev(parse(p), f) or 0.0
            hits.append((n, r, {"rule": r["id"], "severity": r["severity"], "text": text, "why": why, "section": r.get("section", "improve"), "prio": rint(p), "at": at, "main": False,
                                "todo": render(r["todo"], f) if r.get("todo") else None}))
    ids = {h["rule"] for _, _, h in hits}
    hits = [h for h in hits if not any(u in ids for u in h[1].get("unless", "").split())]
    hits = [h for h in hits if h[1]["id"] not in skip]  # a nemrég elhangzott is kizárja, amit cáfolna
    out = [h for _, _, h in sorted(hits, key=lambda h: (ORDER[h[2]["severity"]], -h[2]["prio"], h[0]))]
    ranked = [h for h in out if h["section"] in ("good", "improve")]
    top = ranked[:int(conf.v("show_top"))]
    for sec in ("good", "improve"):  # a jót is, a javítanivalót is lássa
        h = next((h for h in ranked if h["section"] == sec), None)
        if h and h not in top and len(top) > 1 and top[-1]["severity"] != "alert":
            top[-1] = h
    for h in top:
        h["main"] = True
    for s, n in (("week", 1), ("food", 1), ("next", 2)):
        for h in [h for h in out if h["section"] == s][:n]:
            h["main"] = True
    return out


def split(hits):
    """(cím, számok, megállapítások) – a cím és a számok is szabályok, csak más helyre kerülnek."""
    title = next((h["text"] for h in hits if h["section"] == "title"), "")
    numbers = [{"text": h["text"], "why": h["why"], "at": h["at"]} for h in hits if h["section"] == "numbers"]
    return title, numbers, [h for h in hits if h["section"] not in ("title", "numbers")]
