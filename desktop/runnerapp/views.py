"""Nézetek adatai a webes megjelenítőnek (web/app.js): kártyák listája, Qt nélkül, tesztelhetően."""
import datetime as dt

from .core import coach, conf, life, nutrition, profile, run, sleep as zz, strength
from .core.util import add_days, clock, day, days_between, mean, num, pace, rint, slope
from .db import uid  # noqa: F401 (a window.py innen éri el)
from . import worklog
from .store import Snapshot, Store, js, local_date, monday, parse_time, today

MONTHS = ("jan.", "febr.", "márc.", "ápr.", "máj.", "jún.", "júl.", "aug.", "szept.", "okt.", "nov.", "dec.")
DAYS = ("hétfő", "kedd", "szerda", "csütörtök", "péntek", "szombat", "vasárnap")
MUSCLES = {"chest": "mell", "upper_back": "felső hát", "lats": "széles hátizom", "lower_back": "alsó hát", "front_delts": "elülső váll", "side_delts": "oldalsó váll", "rear_delts": "hátsó váll", "biceps": "bicepsz", "triceps": "tricepsz", "forearms": "alkar",
           "abs": "has", "obliques": "ferde has", "glutes": "farizom", "quads": "combfeszítő", "hamstrings": "combhajlító", "adductors": "combközelítő", "abductors": "combtávolító", "calves": "vádli", "hip_flexors": "csípőhajlító", "traps": "csuklyásizom", "neck": "nyak"}
BREAKS = {"OFF": "Szünet, nincs edzés", "LIGHT": "Könnyebb időszak", "MORE": "Több edzés", "RETURN": "Fokozatos visszatérés"}
TABS = (("overview", "Áttekintés"), ("endurance", "Állóképesség"), ("speed", "Gyorsaság"), ("strength", "Erő"), ("fat_loss", "Fogyás"))
SECTIONS = (("good", "Ami jól ment"), ("improve", "Amin javíts"), ("week", "Hatás a hétre"), ("food", "Evés"), ("next", "Következő futás"), ("missing", "Ezek az adatok hiányoznak"))


def run_types() -> list:
    """[(kód, név)] – a beállításokban szerkeszthető."""
    return [(x["code"], x["name"]) for x in conf.items("run_types")]


def type_name(code) -> str:
    return "Pihenő" if code == "REST" else "Edzés" if code == "WORKOUT" else cap(conf.run_type(code)["name"])


def is_walk(r) -> bool:
    return conf.is_walk(r["run_type"])


def sport(r) -> str:
    return conf.sport(r["run_type"])


def hu(d):
    d = day(d)
    return f"{MONTHS[d.month - 1]} {d.day}." + (f" ({d.year})" if d.year != dt.date.today().year else "")


def rel(d):
    n = days_between(today(), d)
    return {0: "ma", 1: "holnap", -1: "tegnap"}.get(n) or f"{hu(d)}, {DAYS[day(d).weekday()]}"


def cap(s):
    return s[:1].upper() + s[1:]


def kmh(m, s):
    return f"{num(m / s * 3.6)} km/h" if s else "–"


def run_title(r):
    if (r["distance_m"] or 0) < 10 and sport(r) != "run":  # úszás, szobakerékpár vagy futópad távolság nélkül
        return clock(r["duration_s"] or 0)
    if sport(r) != "run":  # itt a km/h a beszédesebb
        return f"{num(r['distance_m'] / 1000, 2)} km · {kmh(r['distance_m'], r['duration_s'])}"
    return f"{num(r['distance_m'] / 1000, 2)} km · {pace(r['duration_s'] / r['distance_m'] * 1000) if r['distance_m'] else '–'} /km"


def proven(st) -> set:
    """Az igazolt futások azonosítói."""
    return {r["ref_id"] for r in st.db.rows("coach_reports", scope="RUN") if ((js(r["metrics"]) or {}).get("proof") or {}).get("level") == "ok"}


def run_row(r, m=None):
    return {"title": run_title(r), "sub": f"{cap(rel(local_date(r['start_time'])))} {parse_time(r['start_time']):%H:%M} · {type_name(r['run_type'])}" + (f" · {num(r['avg_hr'], 0)} bpm" if r["avg_hr"] else "") + (f" · max {num(m['top_kmh'])} km/h" if m and m.get("top_kmh") else "") + (" · igazolt" if m and (m.get("proof") or {}).get("level") == "ok" else ""), "right": clock(r["duration_s"]), "link": f"run/{r['id']}"}


def plan_text(d, templates):
    rp = js(d["run_plan"]) or {}
    if d["type"] == "RUN":
        t = type_name(rp.get("kind") or "EASY")
        bits = [f"{num(rp['distance_km'])} km"] if rp.get("distance_km") else []
        if rp.get("pace"):
            bits.append(f"{pace(rp['pace'][0])}–{pace(rp['pace'][1])} /km")
        if rp.get("hr"):
            bits.append(f"{rint(rp['hr'][0])}–{rint(rp['hr'][1])} bpm")
        too = templates.get(d.get("template_id"))  # futás mellé tervezett edzés
        return t + (f" + {too.split(' – ')[0]}" if too else ""), " · ".join(bits), rp.get("note") or ""
    if d["type"] == "WORKOUT":
        return templates.get(d["template_id"], "Edzés"), "", ""
    return "Pihenőnap", "", ""


def templates(st):
    return {t["id"]: t["name"] for t in st.db.rows("workout_templates")}


def card(title=None, *parts, w=12, accent=False):
    return {"title": title, "parts": [p for p in parts if p], "w": w, "accent": accent}


def stats(*items):
    return {"kind": "stats", "items": [i for i in items if i]}


def text(*lines, cls=""):
    return {"kind": "text", "lines": [x for x in lines if x], "cls": cls}


def muted(*lines):
    return text(*lines, cls="muted")


def rows(rs, empty="Még nincs adat."):
    return {"kind": "list", "rows": rs, "empty": empty}


def finds(fs, sections=False, week=(), title=None, numbers=()):
    """Megállapítások. sections: a Coach-jelentés szakaszaira bontva; week: gombok a „Hatás a hétre” rész alá. A kevésbé fontosak a „Több megállapítás” gomb mögé kerülnek."""
    fs = [{"section": "improve", "main": True, "at": None, **f} for f in fs or []]
    if not sections:
        return {"kind": "findings", "items": [f for f in fs if f["section"] != "missing"] + [f for f in fs if f["section"] == "missing"]}
    return {"kind": "report", "title": title, "numbers": list(numbers), "sections": [{"title": n, "items": xs, "actions": [a for a in week if a] if k == "week" else []} for k, n in SECTIONS if (xs := [f for f in fs if f["section"] == k])]}


def report(rep, week=()):
    """Teljes jelentés: cím, számok, szakaszok."""
    return finds(rep["findings"], True, week, rep.get("title"), rep.get("numbers") or ())


def distances(flag):
    """[(kulcs, név, méter)] a beállításokból: record vagy predict jelölésűek."""
    return [(x["code"], x["name"], x["distance_m"]) for x in conf.items("race_distances") if x[flag]]


def actions(*items):
    return {"kind": "actions", "items": [i for i in items if i]}


def line(name, *series, x="time", fmt="num", **kw):
    """series: (név, [[x, y]], szín, dots?, faint?)"""
    return {"kind": "chart", "name": name, "x": x, "fmt": fmt, "series": [dict(zip(("name", "data", "color", "dots", "faint"), s)) for s in series], **kw}


def bars(name, items, fmt="num", color="blue", colors=None, **kw):
    return {"kind": "chart", "name": name, "x": "cat", "fmt": fmt, "series": [{"name": name or "érték", "type": "bar", "data": [list(i) for i in items], "color": color, "colors": colors}], **kw}


def zones_donut(z, bounds):
    t = sum(z)
    return {"kind": "donut", "center": clock(t), "sub": "összesen", "slices": [{"name": f"Z{i + 1} · {bounds[i]}–{bounds[i + 1]}", "value": v, "zone": i, "text": f"{num(v / t * 100, 0)}% · {clock(v)}"} for i, v in enumerate(z)]} if t > 0 else None


def macros_bars(t, kcal, g):
    return {"kind": "bars", "items": [{"label": "Kalória", "value": t["kcal"], "goal": kcal, "unit": "kcal", "color": "blue"}, {"label": "Fehérje", "value": t["protein"], "goal": g["protein_g"], "unit": "g", "color": "orange"},
                                      {"label": "Szénhidrát", "value": t["carbs"], "goal": g["carbs_g"], "unit": "g", "color": "aqua"}, {"label": "Zsír", "value": t["fat"], "goal": g["fat_g"], "unit": "g", "color": "yellow"}]}


def weeks(n=12):
    return [add_days(monday(), -7 * i) for i in range(n - 1, -1, -1)]


def weekly(items, value, n=12, agg=sum):
    """items: [(dátum, elem)] hetente összesítve oszlopdiagramhoz."""
    return [[hu(w), agg([value(x) for d, x in items if monday(d) == w] or [0])] for w in weeks(n)]


def moving_average(xs, n=7):
    return [[d, mean([v for e, v in xs if 0 <= days_between(e, d) < n])] for d, _ in xs]


# --- alvás ---
STAGES = (("awake", "Ébren", "orange"), ("rem", "REM", "aqua"), ("light", "Könnyű", "blue"), ("deep", "Mély", "purple"))


def nights(st: Store) -> dict:
    return {d["date"]: {"date": d["date"], "sleep_min": d["sleep_min"], "sleep": js(d["sleep"])} for d in st.db.rows("daily", "date") if d["sleep_min"]}


def sleep_card(st: Store) -> dict:
    n = zz.night(nights(st).get(today(), {}))
    body = [text(zz.hm(n["minutes"]), cls="big"), text(" · ".join(x for x in (n["label"] and f"{n['label']} · {n['score']} pont", n["start"] and f"{n['start']}–{n['end']}") if x) or "Kézzel megadva.")] if n["minutes"] else [muted("A ma éjszakáról még nincs adat.")]
    return card("Alvás", *body, actions(["Részletek", "page/sleep"]), w=6)


def sleep_page(st: Store, date=None) -> list:
    """Egy éjszaka szakaszai és minősége, alatta a két hét."""
    by, t = nights(st), today()
    date = date or t
    n, z = zz.night(by.get(date, {})), (by.get(date) or {}).get("sleep")
    move = actions(["← Előző", f"sleep/{add_days(date, -1)}"], date < t and ["Következő →", f"sleep/{add_days(date, 1)}"])
    title = "Az elmúlt éjszaka" if date == t else cap(rel(date))
    if not n["minutes"]:
        out = [card(title, text("Erről az éjszakáról nincs adat.", cls="big"), text("Az alvás az óráról a telefonon át érkezik: Samsung Health → Health Connect → RunnerAPP → szinkron."),
                    muted("Ha hiányzik, a telefonon a RunnerAPP Alvás oldala megmutatja, hol akad el."), move)]
    else:
        out = [card(title, text(zz.hm(n["minutes"]), cls="big"), text(n["label"] and f"{n['label']} · {n['score']} pont a 100-ból"),
                    stats(n["start"] and [n["start"], "lefekvés"], n["end"] and [n["end"], "ébredés"], n["wakes"] is not None and [str(n["wakes"]), "hosszabb ébredés"], n["nap"] and [zz.hm(n["nap"]), "napközbeni alvás"]),
                    {"kind": "sleep", "start": n["start"], "end": n["end"], "total": max(1, z["minutes"]), "lanes": [{"name": name, "color": c, "right": f"{zz.hm(n[k])} · {rint(n[k] * 100 / max(1, n['in_bed']))}%" if n[k] is not None else "",
                     "xs": [[x["a"], x["b"]] for x in z["stages"] if x["s"] == k or (k == "light" and x["s"] == "sleep")]} for k, name, c in STAGES]} if z and n["awake"] is not None else None,
                    muted("Csak az alvás hossza ismert, ezért minőséget nem számolok." if not z else "Az óra ehhez az éjszakához nem adott alvásszakaszokat." if n["deep"] is None else ""), move)]
        if n["score"] is not None:
            out.append(card("Miből áll össze a pont?", *[p for x in n["parts"] for p in ({"kind": "bars", "items": [{"label": x["name"], "value": x["points"], "goal": x["max"], "unit": "pont", "color": "blue"}]}, muted(x["text"]))],
                            muted("Ez a RunnerAPP saját pontja, eltérhet a Samsung Health pontszámától. Az óra a szakaszokat becsli."), w=6))
    s = zz.summary({"date": t, "days": list(by.values())})
    days = [add_days(t, -i) for i in range(13, -1, -1)]
    out.append(card("Az utolsó két hét", bars("Alvás hossza órában", [[hu(d), (by.get(d) or {"sleep_min": 0})["sleep_min"] / 60] for d in days], color="aqua") if s["nights"] else None,
                    stats(s["avg"] and [zz.hm(s["avg"]), "átlag"], s["score"] is not None and [str(s["score"]), "átlagos pont"], s["bed"] and [s["bed"], "lefekvés"], s["wake"] and [s["wake"], "ébredés"]), text(*[x["text"] for x in s["tips"]]), w=6 if n["score"] is not None else 12))
    last = [d for d in reversed(by) if d <= t][:14]
    if last:
        rs = [(d, zz.night(by[d])) for d in last]
        out.append(card("Éjszakák", rows([{"title": f"{cap(rel(d))} · {zz.hm(x['minutes'])}", "sub": f"{x['start']}–{x['end']}" if x["start"] else "kézzel megadva", "right": f"{x['score']} pont" if x["score"] is not None else None, "link": f"sleep/{d}"} for d, x in rs])))
    return out


# --- oldalak ---
RANGES = ((7, "Ez a hét"), (30, "Utóbbi 30 nap"))
SLOT = lambda code: next((x["name"] for x in conf.items("meal_slots") if x["code"] == code), "Egyéb")
idea = {}  # a legutóbbi étrendötlet; csak memóriában él


def choice(link, value):
    """Legördülő választó a kártya címe mellett."""
    return {"kind": "select", "value": value, "items": [[t, f"{link}/{n}", n] for n, t in RANGES]}


def summary(st: Store, s: Snapshot, days: int) -> dict:
    """A hét (hétfőtől) vagy az utóbbi 30 nap számai, az előző ugyanilyen hosszú időszakhoz mérve."""
    t = today()
    a = monday() if days == 7 else add_days(t, 1 - days)
    n = days_between(a, t) + 1
    b = add_days(a, -7 if days == 7 else -days)
    inside = lambda d, x: x <= d < add_days(x, n)
    runs, walks, others = ([(local_date(r["start_time"]), r) for r in xs] for xs in (s.runs, s.walks, s.others))
    of = lambda xs, x: [r for d, r in xs if inside(d, x)]
    km = lambda rs: sum(r["distance_m"] for r in rs) / 1000
    r1, w1, o1 = of(runs, a), of(walks, a), of(others, a)
    more = [([r for r in o1 if r["run_type"] == k], type_name(k).lower()) for k in dict.fromkeys(r["run_type"] for r in o1) if not conf.is_run(k) or conf.sport(k) == "treadmill"]
    done = lambda x: [y for y in s.sessions if y["id"] in s.sets and inside(y["date"], x)]
    ses = done(a)
    mins = lambda x: sum(r["duration_s"] for r in of(runs, x) + of(walks, x) + of(others, x)) + sum(min(4 * 3600, max(0, (parse_time(y["end_time"]) - parse_time(y["start_time"])).total_seconds())) for y in done(x) if y["end_time"])
    fd = [f for f in st.food_days(a) if f["kcal"] > 0]
    wt = [(d["date"], d["weight_kg"]) for d in s.daily if d["weight_kg"]]
    m1, m0 = (mean([v for d, v in wt if inside(d, x)] or [0]) for x in (a, b))
    k0, k1 = km(of(runs, b)), km(r1)
    active = {local_date(r["start_time"]) for r in r1 + w1 + o1} | {y["date"] for y in ses}
    planned = [d for d in st.week(monday()) if d["type"] != "REST"]
    good = []
    if k1 > k0 > 0:
        good.append(f"{num(k1 - k0)} km-rel többet futottál, mint az előző időszak ugyanennyi napján.")
    if days == 7 and planned:
        ok = sum(d["status"] == "done" for d in planned)
        if ok:
            good.append(f"A heti tervből {ok}/{len(planned)} edzés megvan." + (" Teljes hét, gratulálok!" if ok == len(planned) else ""))
    if (k := streak(s)) > 1:
        good.append(f"{k} hete minden héten mozogsz.")
    day_km = {}
    for r in r1:
        d = local_date(r["start_time"])
        day_km[d] = day_km.get(d, 0) + r["distance_m"] / 1000
    ds = [add_days(a, i) for i in range(7 if days == 7 else days)]
    kcal = sum(r["kcal"] or 0 for r in r1 + w1 + o1)
    return card(dict(RANGES)[days], choice("range", days),
                stats([f"{num(k1)} km", f"{len(r1)} futás"], [f"{num(km(w1))} km", f"{len(w1)} séta"], *[[f"{num(km(rs))} km" if km(rs) >= 0.05 else str(len(rs)), f"{len(rs)} {n}" if km(rs) >= 0.05 else n] for rs, n in more], [str(len(ses)), "edzés"], [clock(mins(a)), "mozgás"], [str(len(active)), "aktív nap"], kcal and [num(kcal, 0), "elégetett kcal"],
                      fd and [num(mean([f["kcal"] for f in fd]), 0), "átlag kcal"], fd and [f"{num(mean([f['protein'] for f in fd]), 0)} g", "átlag fehérje"], m1 and [f"{num(m1)} kg", "átlagsúly"], m1 and m0 and [f"{'+' if m1 > m0 else ''}{num(m1 - m0)} kg", "súlyváltozás"]),
                bars("Futott km naponta", [[("H", "K", "Sze", "Cs", "P", "Szo", "V")[i] if days == 7 else hu(d), day_km.get(d, 0)] for i, d in enumerate(ds)], height=150, unit=" km") if r1 else None, text(*good) if good else muted("Az első mozgásod után itt gyűlnek a számok."))


def streak(s: Snapshot) -> int:
    """Hány egymást követő héten volt mozgás; a még üres mostani hét nem szakítja meg."""
    ws = {monday(local_date(r["start_time"])) for r in s.runs + s.walks + s.others} | {monday(x["date"]) for x in s.sessions if x["id"] in s.sets}
    w = monday() if monday() in ws else add_days(monday(), -7)
    n = 0
    while w in ws:
        n, w = n + 1, add_days(w, -7)
    return n


ANSWERS = {"away": (("Betegség volt, legyen könnyebb", "ill"), ("Szünet volt, legyen könnyebb", "break"), ("Mehet a rendes terv", "no")), "plan": (("Marad", "keep"), ("Változtatok", "change")),
           "missed": (("Igen, rendezd át", "yes"), ("Nem kell", "no")), "holiday": (("Legyen pihenő", "OFF"), ("Legyen könnyebb", "LIGHT"), ("Marad az edzés", "keep"))}


def question_card(q):
    return card(q["title"], text(q["text"]), actions(*[[t, f"answer/{q['key']}/{v}", i == 0] for i, (t, v) in enumerate(ANSWERS[q["kind"]])]), accent=True)


def run_question(st: Store, planned=False) -> dict:
    a = st.setting("s:run_today") or {}
    if a.get("date") != today():
        return card("Ma futsz?", text("A mai tervben futás van." if planned else "", "Igen esetén megnézem az időjárást, és megmondom, hány réteget érdemes felvenni."), actions(["Igen, futok", "runtoday/yes", True], ["Ma nem", "runtoday/no"]), w=6, accent=True)
    if not a.get("run"):
        return card("Ma futsz?", text("Ma nem futsz, a pihenés is az edzés része."), actions(["Mégis futok", "runtoday/yes"]), w=6)
    return card("Ma futsz", text("Jó futást! Az öltözési tanácsot újra megnézheted."), actions(["Időjárás és ruha", "runtoday/yes", True], ["Mégsem futok", "runtoday/no"]), w=6)


def idea_card(st: Store) -> dict:
    d = idea.get("day")
    if not d:
        return card("Mit ennél ma?", text("Dobj a kockával: egy teljes napnyi ötletet kapsz a kalóriacélodhoz igazítva."), muted("Nem muszáj megenned, csak ötletelni."), actions(["🎲 Napi ötletek", "idea/day", True]), w=6)
    t = d["totals"]
    return card("Mit ennél ma?", rows([{"title": f"{cap(SLOT(m['slot']))}: {m['name']}", "sub": ", ".join(f"{x['name']} {num(x['grams'], 0)} g" for x in m["items"]), "right": f"{num(m['totals']['kcal'], 0)} kcal", "acts": [["🎲", f"idea/{i}", "Másik ötlet"], ["+", f"idealog/{i}", "Naplózom"]]} for i, m in enumerate(d["meals"])]),
                text(f"Összesen {num(t['kcal'], 0)} kcal, {num(t['protein'], 0)} g fehérje."), muted("Ötlet, nem előírás. A + naplózza, a kocka másikat dob."), actions(["🎲 Új nap", "idea/day", True]), w=6)


def record_rows(s: Snapshot) -> list:
    rec = run.records([{"id": r["id"], "start_time": r["start_time"], "metrics": s.metrics(r)} for r in s.runs_asc])
    return [{"title": n, "sub": hu(rec[k]["date"]), "right": f"{num(rec[k]['value'] / 1000, 2)} km" if k == "longest" else f"{num(rec[k]['value'])} km/h" if k == "top" else clock(rec[k]["value"]), "link": f"run/{rec[k]['run_id']}"} for k, n in [(k, n) for k, n, _ in distances("record")] + [("longest", "Leghosszabb"), ("top", "Legnagyobb sebesség")] if k in rec]


def lift_rows(s: Snapshot, n=5) -> list:
    """Erőrekordok: gyakorlatonként a legjobb becsült 1RM (vagy ismétlés, idő)."""
    out = []
    for e in s.exercises.values():
        h = [(ses["date"], strength.stats(x, e["measure_type"])) for ses, x in s.history(e["id"])]
        if h and (b := max(h, key=lambda x: x[1]["best"]))[1]["best"] > 0:
            u = "mp" if e["measure_type"] == "time" else "kg 1RM" if b[1]["e1rm"] else "ism."
            out.append((len(h), {"title": e["name"], "sub": hu(b[0]), "right": f"{num(b[1]['best'])} {u}", "link": f"exercise/{e['id']}"}))
    return [x for _, x in sorted(out, key=lambda x: -x[0])[:n]]


def shoe_card(st: Store, w=6):
    xs = [x for x in st.shoes() if not x["retired"]]
    if not xs:
        return None
    return card("Cipőid", rows([{"title": x["name"], "sub": " ".join(x["stats"]["lines"]), "right": f"{num(x['stats']['km'], 0)} km"} for x in xs[:3]]), actions(["Cipők", "page/profile"]), w=w)


def home(st: Store, days=7) -> list:
    s, t, tn, days = st.snapshot(), today(), templates(st), int(days)
    next_free = life.holidays(t, add_days(t, 45))[:3]
    free = card("Közelgő ünnepek", rows([{"title": cap(h["name"]), "sub": rel(h["date"])} for h in next_free]), actions(["Szünet beállítása", "break/new"]), w=6) if next_free else None
    if not s.goal:
        return [card("Üdv a RunnerAPP-ban", text("Két lépés, és indulhat:", cls="big"), rows([{"title": "1. Párosítsd a telefonodat", "sub": "A telefonos app beolvassa a QR-kódot, és minden adatod átjön.", "link": "qr"}, {"title": "2. Vagy töltsd ki a profilodat itt", "sub": "Ebből számoljuk a tervet, a pulzuszónákat és a kalóriacélt.", "link": "page/profile"}]),
                     actions(["QR-kód a telefonhoz", "qr", True], ["Profil és célok", "page/profile"]), accent=True),
                run_question(st), idea_card(st), card("Mit tud a program?", rows([{"title": "Heti terv", "sub": "Futás és erőedzés a célodhoz, a hetedhez és a szüneteidhez igazítva."}, {"title": "Performance Coach", "sub": "Minden futás után megmondja, mi ment jól és min javíts."}, {"title": "Étrend", "sub": "Napló, menü, bevásárlólista és ötletek."}]), w=6), *([free] if free else [])]
    out = [summary(st, s, days)] + [question_card(q) for q in st.questions()[:2]]
    pl = {d["date"]: d for d in st.week(monday()) + st.week(add_days(monday(), 7))}
    p, nx = pl.get(t), pl.get(add_days(t, 1))
    a = plan_text(p, tn) if p else ("Nincs mára terv", "", "")
    br = life.day_break(t, st.breaks())
    nd = worklog.need(st, p) if p and p["status"] != "done" else None
    out.append(card("Ma", text(a[0], cls="big"), text(a[1], a[2], worklog.need_text(nd, p["type"] == "RUN") if nd else "", "Megvan, szép munka!" if p and p["status"] == "done" else "", "Betegséget vagy fájdalmat jeleztél: ma inkább pihenj." if s.unwell() else "", f"{BREAKS[br['mode']]} {hu(br['date_to'])}-ig." if br else ""), muted(f"Holnap: {plan_text(nx, tn)[0]}" if nx else ""), actions(["Heti terv", "page/training"], ["Szünet beállítása", "break/new"]), w=6, accent=True))
    out.append(run_question(st, bool(p) and p["type"] == "RUN" and p["status"] != "done"))
    look = st.food_lookup()
    tot = nutrition.total([i for x in st.db.rows("food_logs", date=t) if (i := look(x))])
    out.append(card("Mai étkezés", macros_bars(tot, st.kcal_target(t, s.goal), s.goal), finds(st.food_report(t)), actions(["Étrend", "page/food"]), w=6))
    out.append(sleep_card(st))
    out.append(idea_card(st))
    adv = st.advice()
    out.append(card("Napi tanács", finds(adv) if adv else muted("Ma nincs külön teendő, haladj a terv szerint."), w=6))
    if s.runs:
        r = s.runs[0]
        rep = st.fresh_run_report(r["id"])[1]
        out.append(card("Legutóbbi futás", rows([run_row(r, s.metrics(r))]), text(rep["title"], cls="big"), finds([{**f, "at": None} for f in rep["findings"] if f["main"]]), actions(["Teljes elemzés", f"run/{r['id']}"]), w=6))
    if s.sessions:
        out.append(card("Legutóbbi edzések", rows([session_row(x, s, tn) for x in s.sessions if x["id"] in s.sets][:4]), w=6))
    if rs := record_rows(s) + lift_rows(s, 3):
        out.append(card("Egyéni rekordjaid", rows(rs), w=6))
    out += [x for x in (shoe_card(st), free) if x]
    loads = {}
    for x in s.loads():
        loads[x["date"]] = loads.get(x["date"], 0) + x["load"]
    start = add_days(monday(), -7 * 25)
    out.append(card("Edzésnaptár", {"kind": "heat", "days": [[d, loads.get(d, 0)] for d in (add_days(start, i) for i in range(days_between(start, t) + 1))]}, muted("Az utolsó 26 hét napi terhelése. Minél erősebb a szín, annál keményebb volt a nap.")))
    return out


def session_row(x, s, tn):
    ss = s.sets[x["id"]]
    vol = sum((y["reps"] or 0) * (y["weight_kg"] or 0) for y in ss)
    return {"title": tn.get(x["template_id"], "Szabad edzés"), "sub": f"{cap(rel(x['date']))} · {len(ss)} sorozat", "right": f"{num(vol, 0)} kg" if vol else None, "link": f"workout/{x['id']}"}


def series(pts, limit=1500):
    pts = run.clean_alt(pts)[0]
    at, d, v = run.series(pts)
    n, alt = len(pts), [p.get("alt") for p in pts]
    grade, lo, hi = [None] * n, 0, 0
    if any(a is not None for a in alt):
        for i in range(n):
            while d[i] - d[lo] > 40:
                lo += 1
            while hi + 1 < n and d[hi + 1] - d[i] <= 40:
                hi += 1
            if d[hi] - d[lo] > 20 and alt[lo] is not None and alt[hi] is not None:
                grade[i] = round((alt[hi] - alt[lo]) / (d[hi] - d[lo]) * 100, 1)
    idx = list(range(0, n, max(1, -(-n // limit))))
    if idx[-1] != n - 1:
        idx.append(n - 1)
    pc = [round(1000 / x, 1) if x > 0.9 else None for x in v]
    fast = sorted(x for x in pc if x)
    return {"lat": [pts[i]["lat"] for i in idx], "lon": [pts[i]["lon"] for i in idx], "d": [round(d[i] / 1000, 4) for i in idx], "t": [round(at[i] / 60, 3) for i in idx], "pace": [pc[i] for i in idx], "hr": [pts[i].get("hr") for i in idx],
            "cad": [pts[i].get("cad") for i in idx], "alt": [alt[i] for i in idx], "grade": [grade[i] for i in idx], "seg": [pts[i].get("seg") or 0 for i in idx]}, min(900.0, fast[len(fast) * 9 // 10] * 1.15) if fast else 900.0


def pace_hist(pts):
    at, _, v = run.series(pts)
    b = {}
    for i in range(1, len(pts)):
        if v[i] > 0.9 and (k := int(1000 / v[i] / 15) * 15) < 900:
            b[k] = b.get(k, 0) + at[i] - at[i - 1]
    tot = sum(b.values())
    keep = [k for k, x in b.items() if x > tot * 0.004]
    return [[pace(k), round(b.get(k, 0) / 60, 2)] for k in range(min(keep), max(keep) + 15, 15)] if keep else []


FEEL = ((1, "Melegem volt"), (0, "Jó volt"), (-1, "Fáztam"))


def run_extra(st: Store, r) -> dict:
    """Időjárás, hőérzet és cipő; mind utólag is megadható."""
    x, rid, belt = st.run_info(r["id"]), r["id"], sport(r) == "treadmill"
    w = [x.get("temp_c") is not None and [f"{num(x['temp_c'], 0)} °C", "hőmérséklet"], x.get("feels_c") is not None and [f"{num(x['feels_c'], 0)} °C", "hőérzet"], x.get("wind_kmh") is not None and [f"{num(x['wind_kmh'], 0)} km/h", "szél"]]
    shoes = [y for y in st.shoes() if not y["retired"] or y["id"] == x.get("shoe_id")]
    mine = next((y for y in shoes if y["id"] == x.get("shoe_id")), None)
    return card("Cipő" if belt else "Milyen volt a ruhád?", *[] if belt else (stats(*w) if any(w) else None, {"kind": "pick", "items": [[t, f"feel/{rid}/{v}", x.get("feel") == v] for v, t in FEEL]}, muted("Ebből tanulja meg az öltözési tanács, mi való neked.")),
                {"kind": "pick", "label": "Cipő", "items": [[y["name"], f"shoe/{rid}/{y['id']}", y["id"] == x.get("shoe_id")] for y in shoes]} if shoes else actions(["Cipő hozzáadása", "shoe/new"]), text(*mine["stats"]["lines"]) if mine else None)


def run_page(st: Store, rid: str) -> list:
    s, r = st.snapshot(), st.db.get("runs", rid)
    if not r:
        return [card(None, muted("Ez a futás már nincs meg."))]
    kind = sport(r)
    pts, walk = [] if kind == "treadmill" else st.points(rid), kind != "run"
    m, rep = st.fresh_run_report(rid)
    head = f"{type_name(r['run_type'])}, {rel(local_date(r['start_time']))} {parse_time(r['start_time']):%H:%M}"
    out = [card(head, stats(
        m["distance_m"] >= 10 and [f"{num(m['distance_m'] / 1000, 2)} km", "táv"], [clock(m["duration_s"]), "idő"], m["distance_m"] >= 10 and [kmh(m["distance_m"], m["duration_s"]), "szalagsebesség" if kind == "treadmill" else "átlagsebesség"] if walk else [f"{pace(m['avg_pace'])}", "átlagtempó /km"], [clock(m["moving_time_s"]), "mozgási idő"], r["avg_hr"] and [num(r["avg_hr"], 0), "átlagpulzus"], r["max_hr"] and [num(r["max_hr"], 0), "maxpulzus"],
        m.get("top_kmh") and [f"{num(m['top_kmh'])} km/h", "max. sebesség"], r["avg_cadence"] and [num(r["avg_cadence"], 0), "lépés/perc"], m["stride_m"] and [f"{num(m['stride_m'], 2)} m", "lépéshossz"], r["elevation_gain_m"] is not None and [f"{num(r['elevation_gain_m'], 0)} m", "emelkedés"], r["kcal"] and [num(r["kcal"], 0), "kcal"]), muted(r["note"]))]
    if (pr := m.get("proof")) and pr["level"]:
        out.append(card(f"✓ {pr['title']}", text(pr["text"]), w=12))
    ch = rep["change"]
    act = [[f"Terv átírása: {hu(ch['date'])} {type_name(ch['to_type']).lower()}", f"apply/{rid}", True]] if ch and ch["date"] >= today() else []
    out.append(card(None, report(rep, act), accent=True, w=12 if len(pts) < 2 else 5))
    if kind == "treadmill":
        known = m["distance_m"] >= 10
        out.append(card("Futópad", text(f"A szalag {kmh(m['distance_m'], m['duration_s'])} sebességével számoltam a távot." if known else "Mekkora km/órára volt állítva a futópad? Ebből és az időből kiszámolom, nagyjából mennyit futottál."), muted("Beltérben nincs GPS, ezért legnagyobb sebességet itt nem mérek."),
                        actions(["Sebesség módosítása" if known else "Sebesség megadása", f"belt/{rid}", not known]), w=12, accent=not known))
    if pr and not pr["level"]:
        out.append(card(None, muted(pr["text"]), w=12))
    if m.get("odd"):
        out.append(card("Ez nem futásnak tűnik", text("Olyan gyors szakasz van benne, ami futva nem jellemző, ezért nem számít a rekordok és az átlagok közé."), actions(["Kerékpár volt", f"sport/{rid}/BIKE", True]) if kind != "bike" else None, w=12, accent=True))
    if kind not in ("bike", "swim"):
        out.append(run_extra(st, r))
    if st.detail_deleted(rid):
        out.append(card(None, muted("Ennek a futásnak az útvonalát és másodperces adatait már töröltük a beállított idő után. Az összesítők, a részidők és az elemzés megmaradtak."), w=12))
    if len(pts) > 1:
        p, cap_ = series(pts)
        out.append(card(None, {"kind": "run", "pts": p, "cap": cap_, "kmh": kind == "bike", "bounds": s.bounds, "fast": m["fastest_km"], "slow": m["slowest_km"]}, w=7))
    if m.get("zones_s") and sum(m["zones_s"]) > 0:
        out.append(card("Idő a pulzuszónákban", zones_donut(m["zones_s"], s.bounds), w=4))
    full = [x for x in m["splits"] if x["distance_m"] >= 999]
    if m["splits"]:
        sp = (lambda x: 3600 / run.split_pace(x)) if kind == "bike" else run.split_pace
        out.append(card("Km-részidők", bars(None, [[str(x["km"]), sp(x)] for x in full], fmt="num" if kind == "bike" else "pace", colors=["good" if x["km"] == m["fastest_km"] else "warn" if x["km"] == m["slowest_km"] else "blue" for x in full], floor=min(sp(x) for x in full) * 0.85, height=150) if len(full) > 1 else None,
                        {"kind": "table", "head": ["km", "km/h" if kind == "bike" else "tempó", "pulzus", "kadencia"], "keys": [x["km"] for x in m["splits"]], "rows": [[str(x["km"]) if x["distance_m"] >= 999 else num(x["distance_m"] / 1000, 2), num(sp(x)) if kind == "bike" else pace(sp(x)), num(x["avg_hr"], 0) if x["avg_hr"] else "–", num(x["avg_cadence"], 0) if x["avg_cadence"] else "–"] for x in m["splits"]]}, w=4))
    if len(pts) > 1:
        slow = [x for x in m["segments"] if x["kind"] != "run" and not walk]
        if kind != "bike":
            out.append(card("Tempóeloszlás", bars("Percek 15 mp-es sávonként", pace_hist(pts), height=180), text(f"Séta: {clock(m['walk_s'])}, állás: {clock(m['stand_s'])}" if slow else ""), rows([{"title": "Séta" if x["kind"] == "walk" else "Állás", "sub": f"{clock(x['start_s'])}-nál", "right": clock(x["end_s"] - x["start_s"])} for x in slow[:5]]) if slow else None, w=4))
        same, n = st.same_route(r), "sebesség" if kind == "bike" else "tempó"
        out.append(card("Ugyanezen az útvonalon", line(*[f"Átlag{n}", (n, [[local_date(x["start_time"]), 3600 / p if kind == "bike" else p] for x in sorted(same + [r], key=lambda x: x["start_time"]) if (p := x["duration_s"] / x["distance_m"] * 1000)], "blue", True)], fmt="num" if kind == "bike" else "pace", invert=kind != "bike", unit=" km/h" if kind == "bike" else " /km") if same else None,
                        rows([{**run_row(x, s.metrics(x)), "link": f"compare/{rid}/{x['id']}"} for x in same[:6]], f"Még nincs másik {dict(walk='sétád', run='futásod').get(kind, 'köröd')} ezen az útvonalon."), actions(["Összehasonlítás", f"compare/{rid}/"]), w=12))
    return out


def compare(st: Store, a: str, b: str | None) -> list:
    s, ra = st.snapshot(), st.db.get("runs", a)
    others = [r for r in (s.runs if not ra or s.counts(ra) else [x for x in s.walks + s.others if sport(x) == sport(ra)]) if r["id"] != a]
    if not ra or not others:
        return [card(None, muted("Legalább két futás (vagy két séta) kell az összehasonlításhoz."))]
    rb = st.db.get("runs", b) if b else None
    rb = rb or next(iter(st.same_route(ra, 30)), None) or min((r for r in others if r["run_type"] == ra["run_type"]), key=lambda r: abs(r["distance_m"] - ra["distance_m"]), default=others[0])
    pick = card("Másik választása", rows([{**run_row(r), "link": f"compare/{a}/{r['id']}"} for r in others[:25]]), w=4)
    pa, pb, ma, mb = st.points(a), st.points(rb["id"]), s.metrics(ra), s.metrics(rb)
    na, nb = hu(local_date(ra["start_time"])), hu(local_date(rb["start_time"]))
    na, nb = (na, nb) if na != nb else (na + " (ez)", nb + " (másik)")
    out = [card(f"{na}: {run_title(ra)}   |   {nb}: {run_title(rb)}")]
    body = []
    if len(pa) > 1 and len(pb) > 1:
        (xa, ca), (xb, cb) = series(pa, 500), series(pb, 500)
        c = max(ca, cb)
        body.append(line("Tempó táv szerint", *[(n, [[d, v and min(v, c)] for d, v in zip(x["d"], x["pace"])], col) for n, x, col in ((na, xa, "blue"), (nb, xb, "orange"))], x="num", xunit="km", fmt="pace", invert=True, unit=" /km", height=230))
        if ra["avg_hr"] and rb["avg_hr"]:
            body.append(line("Pulzus táv szerint", *[(n, [[d, v] for d, v in zip(x["d"], x["hr"])], col) for n, x, col in ((na, xa, "blue"), (nb, xb, "orange"))], x="num", xunit="km", fmt="num0", unit=" bpm", height=230))
    tb = []
    def add(l, u, v, f):
        if u is not None and v is not None:
            d = u - v
            tb.append([l, f(u), f(v), "=" if f(abs(d)) == f(0) else ("+" if d > 0 else "−") + f(abs(d))])
    for l, k, f in (("Tempó", "avg_pace", pace), ("Átlagpulzus", "avg_hr", lambda x: num(x, 0)), ("Kadencia", "avg_cadence", lambda x: num(x, 0)), ("Lépéshossz (m)", "stride_m", lambda x: num(x, 2)), ("Z2-tempó", "z2_pace", pace), ("Pulzusdrift (%)", "decoupling", num), ("Emelkedés (m)", "elevation_gain_m", lambda x: num(x, 0))):
        add(l, ma.get(k), mb.get(k), f)
    add("Max. sebesség (km/h)", ma.get("top_kmh"), mb.get("top_kmh"), num)
    for k, l, _ in distances("record"):
        add(f"Legjobb {l}", ma["best_efforts"].get(k), mb["best_efforts"].get(k), clock)
    return out + [card(None, *body, {"kind": "table", "head": ["", na, nb, "eltérés"], "rows": tb}, w=8), pick]


chosen = {"top": None}  # melyik mozgás sebességgrafikonja látszik; csak memóriában él


def speed_card(s: Snapshot, w=12):
    """A legnagyobb elért sebesség futásonként, mozgástípusonként külön, és a mindenkori csúcsok."""
    by = {}
    for r in sorted(s.runs + s.walks + s.others, key=lambda r: r["start_time"]):
        if v := s.metrics(r).get("top_kmh"):
            by.setdefault(r["run_type"], []).append((v, r))
    if not by:
        return card("Maximális sebesség", muted("Az első GPS-szel rögzített futás után itt látod, melyiken mekkora volt a legnagyobb sebességed."), w=w)
    kinds = sorted(by, key=lambda k: -len(by[k]))
    k = chosen["top"] if chosen["top"] in by else kinds[0]
    best = lambda xs: max(xs, key=lambda x: x[0])
    row = lambda t, x: {"title": t, "sub": hu(local_date(x[1]["start_time"])), "right": f"{num(x[0])} km/h", "link": f"run/{x[1]['id']}"}
    allruns = [x for c, xs in by.items() if conf.is_run(c) for x in xs]
    top = best(allruns) if allruns else None
    return card("Maximális sebesség", text(f"Eddigi leggyorsabb futva: {num(top[0])} km/h", cls="big") if top else None,
                {"kind": "pick", "items": [[type_name(c), f"top/{c}", c == k] for c in kinds]},
                line(type_name(k), ("max. sebesség", [[local_date(r["start_time"]), v] for v, r in by[k]], "orange", True), unit=" km/h"),
                rows([row(type_name(c), best(by[c])) for c in kinds]),
                muted("A legalább 5 másodpercig tartott sebesség számít. Ami futva nem hihető (kerékpár, autó), az kimarad; futópadon és úszásnál nem mérhető."), w=w)


def trends(st: Store, days=30) -> list:
    s, days = st.snapshot(), int(days)
    ms = [(local_date(r["start_time"]), r, s.metrics(r)) for r in s.runs_asc]
    recent = [x for x in ms if days_between(x[0], today()) <= 365]
    pt = lambda f: [[d, v] for d, r, m in recent if (v := f(r, m)) is not None]
    t = s.est_5k()
    z = run.z2_trend([{"date": d, "z2_pace": m.get("z2_pace")} for d, _, m in ms], today())
    months = {}
    for d, r, _ in ms:
        months[d[:7]] = months.get(d[:7], 0) + r["distance_m"] / 1000
    ends = [(dt.date.today().replace(day=15) - dt.timedelta(days=30 * i)).strftime("%Y-%m") for i in range(11, -1, -1)]
    return [
        summary(st, s, days),
        speed_card(s),
        card("Heti kilométerek", bars(None, weekly([(d, r) for d, r, _ in ms], lambda r: r["distance_m"] / 1000, 16), unit=" km"), w=6),
        card("Havi kilométerek", bars(None, [[MONTHS[int(k[5:]) - 1], months.get(k, 0)] for k in dict.fromkeys(ends)], unit=" km"), w=6),
        card("Aerob hatékonyság", muted(f"Átlagos tempó a Z2-ben ({s.bounds[1]}–{s.bounds[2]} bpm)."), line(None, ("Z2-tempó", pt(lambda r, m: m.get("z2_pace")), "blue", True), fmt="pace", invert=True, unit=" /km"), text(eff_text(z)), w=6),
        card("Becsült versenyidők", stats(*[[clock(profile.riegel(t, 5000, d)), n] for _, n, d in distances("predict")]),
             line("5 km", ("5 km", pt(lambda r, m: profile.est_5k(r["distance_m"], r["duration_s"], r["avg_hr"], s.max_hr, s.resting_hr) if r["distance_m"] >= 2000 else None), "blue", True), fmt="clock", invert=True, height=170), w=6),
        card("Kadencia", line(None, ("lépés/perc", pt(lambda r, m: m.get("avg_cadence")), "aqua", True)), w=4),
        card("Lépéshossz", line(None, ("méter", pt(lambda r, m: m.get("stride_m")), "aqua", True), fmt="num2"), w=4),
        card("Nyugalmi pulzus", line(None, ("bpm", [[d["date"], d["resting_hr"]] for d in s.daily if d["resting_hr"]], "red"), fmt="num0"), w=4),
card("Futórekordok", rows(record_rows(s)), w=6), card("Erőrekordok", rows(lift_rows(s, 10)), w=6), *([c] if (c := shoe_card(st, 12)) else []),
    ]


def eff_text(z):
    if z is None:
        return "Három pulzussal mért futás után itt látod, gyorsulsz-e azonos pulzuson."
    return f"Hetente {num(-z)} mp/km-rel gyorsulsz azonos pulzuson." if z < -0.5 else f"Hetente {num(z)} mp/km-rel lassulsz azonos pulzuson." if z > 0.5 else "Azonos pulzuson nagyjából ugyanolyan gyors vagy."


def heatmap(st: Store) -> list:
    ls = []
    for r in st.snapshot().runs:
        seg = {}
        for i, p in enumerate(st.points(r["id"])):
            if i % 4 == 0:
                seg.setdefault(p.get("seg") or 0, []).append([p["lat"], p["lon"]])
        ls += [x for x in seg.values() if len(x) > 1]
    return [card("Merre futsz a legtöbbet?", {"kind": "heatmap", "lines": ls} if ls else muted("Még nincs útvonalas futásod."))]


def goal_head(st, s, key, kinds):
    g, tn = s.goal, templates(st)
    wk = [d for d in st.week(monday()) + st.week(add_days(monday(), 7)) if d["date"] >= today() and d["status"] != "done"]
    want_w = kinds is None
    nx = next((d for d in wk if (d["type"] == "WORKOUT" if want_w else d["type"] == "RUN" and (not kinds or (js(d["run_plan"]) or {}).get("kind") in kinds))), None)
    p = plan_text(nx, tn) if nx else None
    tone = "first" if g["primary_goal"] == key else "second" if key in js(g["secondary_goals"], []) else None
    return {**card("Következő lépés", text(f"{cap(rel(nx['date']))}: {p[0]}" if nx else "A tervben most nincs ilyen edzés.", cls="big"), text(p[1], p[2]) if nx else None,
                {"kind": "goals", "items": [["Elsődleges cél" if tone == "first" else "Másodlagos cél", tone, "page/profile"]]} if tone else None, actions(["Legyen ez az elsődleges cél", f"goal/{key}", True]) if tone != "first" else None, accent=True), "tone": tone}


def weight_card(s, w=6):
    wt = [(d["date"], d["weight_kg"]) for d in s.daily if d["weight_kg"] and days_between(d["date"], today()) <= 180]
    if len(wt) < 2:
        return card("Súlytrend", muted("Két mérés után jelenik meg."), w=w)
    ma = moving_average(wt)
    last = [x for x in ma if days_between(x[0], today()) <= 28]
    k = slope([days_between(last[0][0], d) for d, _ in last], [v for _, v in last]) if len(last) >= 7 else None
    return card("Súlytrend", line(None, ("mért", [list(x) for x in wt], "blue", False, True), ("7 napos átlag", ma, "orange"), unit=" kg"), text(f"Heti változás: {'+' if k > 0 else ''}{num(k * 7, 2)} kg." if k is not None else ""), w=w)


def coach_page(st: Store, tab: str) -> list:
    s = st.snapshot()
    if not s.goal:
        return home(st)
    ds = [(local_date(r["start_time"]), r) for r in s.runs]
    if tab == "overview":
        loads, lo, hi = s.loads(), conf.v("acwr_low"), conf.v("acwr_high")
        a = coach.acwr(loads, today())["ratio"]
        pts = [[d, coach.acwr([x for x in loads if x["date"] <= d], d)["ratio"]] for d in (add_days(today(), -i) for i in range(27, -1, -1))]
        adv, tn = st.advice(), templates(st)
        reps = [r for r in st.db.rows("coach_reports", "-date") if r["scope"] in ("WEEK", "MONTH")]
        sec = js(s.goal["secondary_goals"], [])
        kind = lambda k: "first" if k == s.goal["primary_goal"] else "second" if k in sec else "none"
        order = sorted(conf.items("goals"), key=lambda x: ("first", "second", "none").index(kind(x["code"])))
        return [card("Céljaid", {"kind": "goals", "items": [[cap(x["name"]) + {"first": " · elsődleges", "second": " · másodlagos", "none": ""}[kind(x["code"])], kind(x["code"]), f"tab/{x['code']}" if x["code"] in dict(TABS) else "page/profile"] for x in order]}, muted("Kék az elsődleges, lila a másodlagos célod.")), card("Mai tanácsok", finds(adv) if adv else muted("Ma nincs külön teendő."), w=6),
                card("Terhelési arány", text(num(a, 2) if a else "–", cls="big"), text("Legalább két hét edzés kell hozzá." if a is None else "Kicsit sok, a hét hátralévő része legyen könnyebb." if a > hi else "Van tartalékod." if a < lo else "Biztonságos sávban vagy."),
                     line(None, ("arány", pts, "blue"), refs=[["felső határ", hi], ["alsó határ", lo]], fmt="num2", height=160), muted(f"Az utolsó 7 nap terhelése a 28 napos átlaghoz képest. {num(lo, 2)} és {num(hi, 2)} között a legkisebb a sérülésveszély."), w=6),
                card("Heti terv", rows([{"title": f"{cap(DAYS[day(d['date']).weekday()])} · {(p := plan_text(d, tn))[0]}", "sub": p[1], "right": {"done": "kész", "moved": "áttéve", "missed": "kimaradt"}.get(d["status"])} for d in st.week(monday())], "Erre a hétre még nincs terv."), actions(["Szerkesztés", "page/training"]), w=6),
                card("Jelentések", rows([{"title": "Heti jelentés" if r["scope"] == "WEEK" else "Havi jelentés", "sub": f"{hu(r['date'])}-ig", "link": f"report/{r['id']}"} for r in reps[:10]], "Még nincs jelentés."), actions(["Heti jelentés most", "period/WEEK", True], ["Havi jelentés most", "period/MONTH"]), w=6)]
    if tab == "endurance":
        z = run.z2_trend([{"date": d, "z2_pace": s.metrics(r).get("z2_pace")} for d, r in ds], today())
        return [goal_head(st, s, tab, [x["code"] for x in conf.items("run_types") if not x["hard"] and conf.is_run(x["code"])]), card("Z2-idő hetente", bars("perc a Z2-ben", weekly(ds, lambda r: (s.metrics(r).get("zones_s") or [0, 0])[1] / 60), fmt="num0", color="aqua"), w=6),
                card("Hosszú futás", bars("a hét leghosszabb futása, km", weekly(ds, lambda r: r["distance_m"] / 1000, agg=max)), w=6),
                card("Aerob hatékonyság", line(None, ("Z2-tempó", [[d, v] for d, r in ds[::-1] if (v := s.metrics(r).get("z2_pace"))], "blue", True), fmt="pace", invert=True, unit=" /km"), text(eff_text(z)))]
    if tab == "speed":
        t = s.est_5k()
        z, ev = profile.pace_zones(t), js(s.goal["target_event"])
        tx = []
        if ev:
            now, left = profile.riegel(t, 5000, ev["distance_m"]), days_between(today(), ev["date"])
            tx = [f"Célverseny: {num(ev['distance_m'] / 1000)} km, {hu(ev['date'])}" + (f" (még {left} nap)" if left >= 0 else ""), f"A becslésed most {clock(now)}" + (f", a célidő {clock(ev['time_s'])}." if ev.get("time_s") else ".")]
        return [goal_head(st, s, tab, [x["code"] for x in conf.items("run_types") if x["hard"] and conf.is_run(x["code"])]), card("Becsült idők most", stats(*[[clock(profile.riegel(t, 5000, d)), n] for _, n, d in distances("predict")]), text(*tx), w=6),
                card("Tempózónáid", {"kind": "table", "head": ["", "tempó /km"], "rows": [[x["name"], f"{pace(z[x['code']][0])}–{pace(z[x['code']][1])}"] for x in conf.items("pace_zones")]}, w=6),
                card("Legjobb 1 km futásonként", line(None, ("1 km", [[d, v] for d, r in ds[::-1] if (v := s.metrics(r)["best_efforts"].get("1000"))], "blue", True), fmt="clock", invert=True), w=6), card("Gyors edzéseid", rows([run_row(r, s.metrics(r)) for _, r in ds if conf.run_type(s.actual(r))["hard"]][:6]), w=6), speed_card(s)]
    if tab == "strength":
        ms = strength.muscle_sets(s.muscle_items(7))
        prog = []
        for e in s.exercises.values():
            h = [strength.stats(x, e["measure_type"]) for ses, x in s.history(e["id"]) if days_between(ses["date"], today()) <= conf.v("baseline_days")]
            if len(h) >= 2 and h[0]["best"] > 0:
                u = "mp" if e["measure_type"] == "time" else "kg 1RM" if h[-1]["e1rm"] else "ism."
                prog.append((len(h), {"title": e["name"], "sub": f"{num(h[0]['best'])} → {num(h[-1]['best'])} {u} · {len(h)} alkalom", "right": f"{'+' if h[-1]['best'] > h[0]['best'] else ''}{num((h[-1]['best'] / h[0]['best'] - 1) * 100, 0)}%", "link": f"exercise/{e['id']}"}))
        return [goal_head(st, s, tab, None), card("Sorozatok izomcsoportonként, 7 nap", {"kind": "bars", "items": [{"label": MUSCLES.get(k, k), "value": v, "goal": conf.v("muscle_goal_sets"), "unit": "sorozat"} for k, v in sorted(ms.items(), key=lambda x: -x[1])]} if ms else muted("Ezen a héten még nem naplóztál edzést."), finds(strength.balance(s.muscle_items())), w=6),
                card(f"Fejlődés gyakorlatonként, {num(conf.v('baseline_days') / 7, 0)} hét", rows([p for _, p in sorted(prog, key=lambda x: -x[0])[:15]]), w=6), card("Heti volumen", bars("sorozat hetente", weekly([(x["date"], x) for x in s.workout_days()], lambda x: x["sets"]), fmt="num0"))]
    fd = [(f["date"], f) for f in st.food_days(add_days(today(), -83)) if f["kcal"] > 0]
    ws = weeks()
    wt = [(d["date"], d["weight_kg"]) for d in s.daily if d["weight_kg"]]
    return [goal_head(st, s, "fat_loss", ()), weight_card(s), card("Kalória és testsúly hetente", bars("napi átlag kcal", weekly(fd, lambda f: f["kcal"], agg=mean), fmt="num0", refs=[["cél", (s.goal["kcal_train"] + s.goal["kcal_rest"]) / 2]], height=170),
            line("heti átlagsúly", ("kg", [[hu(w), mean([v for d, v in wt if monday(d) == w])] for w in ws], "blue", True), x="cat", height=150), muted("Csak a naplózott napok számítanak az átlagba."), w=6)]


def report_page(st: Store, rid: str) -> list:
    r = st.db.get("coach_reports", rid)
    if not r:
        return [card(None, muted("Ez a jelentés már nincs meg."))]
    if r["scope"] == "RUN":
        return run_page(st, r["ref_id"])
    if r["scope"] == "WORKOUT":
        return workout_page(st, r["ref_id"])
    s, x = st.snapshot(), js(r["findings"]) or {}
    if "title" not in x:  # régebbi változat írta
        x = st.period_report(r["scope"], r["date"]) or {"title": "", "todo": [], "findings": [], **x}
    m = x["metrics"]
    return [card(("Heti" if r["scope"] == "WEEK" else "Havi") + f" jelentés, {hu(r['date'])}-ig", text(x["title"], cls="big"), stats([f"{num(m['km'])} km", f"futás (előtte {num(m['km_prev'])})"], [str(m["runs"]), "futás"], [str(m["workouts"]), "edzés"], [f"{num(m['volume_kg'], 0)} kg", "edzésvolumen"], m["acwr"]["ratio"] and [num(m["acwr"]["ratio"], 2), "terhelési arány"],
                 m["weight_avg"] and [f"{num(m['weight_avg'])} kg", "átlagsúly"], m["kcal_avg"] and [num(m["kcal_avg"], 0), "kcal naponta"], m["protein_avg"] and [f"{num(m['protein_avg'], 0)} g", "fehérje naponta"], m["resting_hr"] and [num(m["resting_hr"], 0), "nyugalmi pulzus"], m["sleep_min"] and [f"{num(m['sleep_min'] / 60)} óra", "alvás"], m["bloat"] and [num(m["bloat"]), "puffadás (1–5)"])),
            card("Teendők", rows([{"title": f"{i + 1}. {t}"} for i, t in enumerate(x["todo"])], "Haladj tovább így."), w=6, accent=True), card("Coach", finds(x["findings"], True), w=6), card("Idő a pulzuszónákban", zones_donut(m["zones_s"], s.bounds) or muted("Nem volt pulzussal mért futás."), w=6)]


def workout_page(st: Store, sid: str) -> list:
    s, x = st.snapshot(), st.db.get("workout_sessions", sid)
    if not x or sid not in s.sets:
        return [card(None, muted("Ez az edzés már nincs meg."))]
    by = {}
    for y in s.sets[sid]:
        by.setdefault(y["exercise_id"], []).append(y)
    def f(y):
        return " × ".join(z for z in (f"{y['reps']} ism." if y["reps"] is not None else "", f"{num(y['weight_kg'])} kg" if y["weight_kg"] else "", f"{y['duration_s']} mp" if y["duration_s"] else "", f"{num(y['distance_m'], 0)} m" if y["distance_m"] else "") if z)
    vol = sum((y["reps"] or 0) * (y["weight_kg"] or 0) for y in s.sets[sid])
    tm = (parse_time(x["end_time"]) - parse_time(x["start_time"])).total_seconds() if x["end_time"] else None
    return [card(f"{templates(st).get(x['template_id'], 'Szabad edzés')}, {rel(x['date'])}", stats([str(len(s.sets[sid])), "sorozat"], [f"{num(vol, 0)} kg", "volumen"], tm and [clock(tm), "idő"]), muted(x["note"])),
            card("Sorozatok", rows([{"title": s.exercises.get(k, {}).get("name", "Törölt gyakorlat"), "sub": ", ".join(f(y) for y in v), "link": f"exercise/{k}"} for k, v in by.items()]), w=6),
            card(None, report(st.workout_report(sid)), w=6, accent=True)]


def exercise_page(st: Store, eid: str) -> list:
    s = st.snapshot()
    e = s.exercises.get(eid)
    if not e:
        return [card(None, muted("Ez a gyakorlat már nincs meg."))]
    h = [(ses["date"], strength.stats(x, e["measure_type"])) for ses, x in s.history(eid)]
    lst = lambda v: js(v, []) if v and v.lstrip().startswith("[") else [z for z in (v or "").split("\n") if z]
    names = lambda v: ", ".join(MUSCLES.get(m, m) for m in js(v, []))
    ch = lambda n, k, fmt="num": card(n, line(None, (n, [[d, x[k]] for d, x in h if x[k]], "blue", True), fmt=fmt, height=170), w=6) if any(x[k] for _, x in h) else None
    return [c for c in [card(e["name"], muted(e["name_en"]), text(f"Fő izmok: {names(e['primary_muscles'])}", f"Segítő izmok: {names(e['secondary_muscles'])}" if js(e["secondary_muscles"]) else "")), card("Kivitelezés", rows([{"title": f"{i + 1}. {z}"} for i, z in enumerate(lst(e["instructions"]))]), w=6), card("Gyakori hibák", rows([{"title": z} for z in lst(e["common_mistakes"])]), w=6),
                        ch("Becsült 1RM (kg)", "e1rm"), ch("Volumen (kg)", "volume_kg", "num0"), ch("Legjobb sorozat", "best"), ch("Összes ismétlés", "total_reps", "num0")] if c]


def food_stats(st: Store, days=7) -> list:
    look = [card("A mai nap", finds(st.food_report(today())), w=6), card("Az utóbbi 7 nap", finds(st.food_week(today())), w=6)]
    return look + _food_stats(st, int(days))


def _food_stats(st: Store, n: int) -> list:
    s = st.snapshot()
    by = {f["date"]: f for f in st.food_days(add_days(today(), -29))}
    ds = [add_days(today(), -i) for i in range(max(14, n) - 1, -1, -1)]
    g = s.goal
    last = [by[d] for d in ds[-n:] if d in by and by[d]["kcal"] > 0]
    out = [card(f"Az utolsó {n} nap átlaga", {**choice("range", n), "items": [["Utóbbi 7 nap", "range/7", 7], ["Utóbbi 30 nap", "range/30", 30]]}, stats(*[[f"{num(mean([f[k] for f in last]), 0)}{u}", n] for k, n, u in (("kcal", "kcal", ""), ("protein", "fehérje", " g"), ("carbs", "szénhidrát", " g"), ("fat", "zsír", " g"))]) if last else muted("Ebben az időszakban még nincs naplózott étkezés."))]
    if last:
        a = {k: mean([f[k] for f in last]) for k in ("protein", "carbs", "fat")}
        k = [a["protein"] * 4, a["carbs"] * 4, a["fat"] * 9]
        out.append(card("Miből jön a kalória", {"kind": "donut", "center": num(sum(k), 0), "sub": "kcal", "slices": [{"name": n, "value": v, "color": c, "text": f"{num(v / max(1, sum(k)) * 100, 0)}%"} for n, v, c in zip(("Fehérje", "Szénhidrát", "Zsír"), k, ("orange", "aqua", "yellow"))]}, w=4))
    out.append(card("Napi kalória a célhoz képest", bars("kcal", [[hu(d), by.get(d, {}).get("kcal", 0)] for d in ds], fmt="num0", refs=[["cél", (g["kcal_train"] + g["kcal_rest"]) / 2]] if g else None), w=8 if last else 6))
    out.append(card("Napi fehérje", bars("gramm", [[hu(d), by.get(d, {}).get("protein", 0)] for d in ds], fmt="num0", color="orange", refs=[["cél", g["protein_g"]]] if g else None), w=6))
    return out + [weight_card(s)]


PAGES = {"home": home, "trends": trends, "sleep": sleep_page, "heatmap": heatmap, "food_stats": food_stats, "run": run_page, "compare": compare, "coach": coach_page, "report": report_page, "workout": workout_page, "exercise": exercise_page}
