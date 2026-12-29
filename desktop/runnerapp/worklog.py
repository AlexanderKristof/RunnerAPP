"""Kimondott vagy beírt edzés a naplóba, és az edzés időigénye. A telefon Work.kt fájljának párja."""
import datetime as dt
import re

from .core import worktalk
from .core.planfile import fold
from .core.util import add_days, num, rint
from .db import iso, now_iso
from .store import js, local_date, parse_time, today

SAID = "Bemondva"
ASK = "Erre a napra nincs edzés a tervben. Mondd el, mit csináltál, például: fekvőtámasz háromszor tizenkettő."


def _amount(s):
    a = s[0]
    reps = [str(x["reps"]) for x in s]
    d = a["duration_s"]
    bits = [f"{len(s)} sorozat", a["reps"] is not None and (reps[0] if len(set(reps)) == 1 else ", ".join(reps)) + " ismétlés", d and (f"{d // 60} perc" if d >= 60 and d % 60 == 0 else f"{d} másodperc"),
            a["distance_m"] and f"{num(a['distance_m'], 0)} méter", a["weight_kg"] and f"{num(a['weight_kg'])} kiló"]
    return ", ".join(b for b in bits if b)


def lines(d) -> list[str]:
    return [f"{e['name']}: {_amount(s)}" for e, s in d["items"]]


def title(d) -> str:
    day = {today(): "Mai", add_days(today(), -1): "Tegnapi"}.get(d["date"], "Tegnapelőtti")
    return f"{day} edzés" + (f": {d['name']}" if d["name"] else "") + (f", {d['minutes']} perc" if d["minutes"] else "")


def reply(d) -> str:
    n = len(d["items"])
    what = f"{n} gyakorlat, {sum(len(s) for _, s in d['items'])} sorozat, {'a legutóbbi számaiddal' if d['from_last'] else 'a terv szerinti számokkal'}." if d["name"] and n > 3 else ". ".join(lines(d)) + "."
    return f"{title(d)}. {what}" + (f" Ezt nem ismertem fel: {', '.join(d['unknown'])}." if d["unknown"] else "") + " Mehet?"


def hear(st, text, old=None) -> tuple:
    """(vázlat, válasz): vázlat, amit jóvá kell hagyni, vagy a válasz, ha nincs mit beírni; (None, None), ha a mondat nem edzésről szólt. old: a még jóvá nem hagyott vázlat, amit kiegészít vagy javít."""
    s = st.snapshot()
    plan = {d["date"]: d for i in range(3) for d in st.db.rows("plan_days", date=add_days(today(), -i)) if d["type"] != "REST" and d["template_id"]}
    items = lambda p: st.db.rows("template_items", "position", template_id=p["template_id"])
    mine = {i["exercise_id"] for p in plan.values() for i in items(p)} | {y["exercise_id"] for x in s.sets.values() for y in x}
    w = worktalk.parse({"text": text, "exercises": [{"id": e["id"], "name": e["name"], "name_en": e["name_en"], "measure": e["measure_type"]} for e in s.exercises.values()], "mine": list(mine)})
    if not w["kind"]:
        return None, None
    date = old["date"] if old and not w["day"] else add_days(today(), w["day"])
    p = plan.get(date)
    its = items(p) if p else []

    def last(k):
        h = s.history(k)
        return h[-1][1] if h else []
    if w["kind"] == "done":
        if not its:
            return None, ASK
        if any(x["date"] == date and x["template_id"] == p["template_id"] and x["id"] in s.sets and x["end_time"] for x in s.sessions):
            return None, "Ez az edzés már be van írva, szép munka!"
        rows = [(e, worktalk.planned({"item": i, "last": last(e["id"]), "measure": e["measure_type"]})) for i in its if (e := s.exercises.get(i["exercise_id"]))]
        return {"date": date, "template_id": p["template_id"], "name": st.db.get("workout_templates", p["template_id"])["name"], "minutes": w["minutes"], "items": rows, "unknown": [], "from_last": all(last(i["exercise_id"]) for i in its)}, None
    rows = []
    for i in w["items"]:
        if e := s.exercises.get(i["id"]):
            goal = next((x for x in its if x["exercise_id"] == e["id"]), {"sets": len(i["sets"]), "rep_min": 0, "rep_max": 0})
            spare = worktalk.planned({"item": goal, "last": last(e["id"]), "measure": e["measure_type"]})
            out = []
            for n, x in enumerate(i["sets"]):
                y = spare[min(n, len(spare) - 1)]
                if x["reps"] is None and x["duration_s"] is None and x["distance_m"] is None:
                    x = {**y, "weight_kg": x["weight_kg"] or y["weight_kg"]}
                elif x["weight_kg"] is None and e["measure_type"] == "weight":
                    x = {**x, "weight_kg": y["weight_kg"]}
                out.append(x)
            rows.append((e, out))
    bad = [i["said"] for i in w["items"] if not i["id"]]
    if old:
        new = {e["id"]: (e, x) for e, x in rows}
        had = {e["id"] for e, _ in old["items"]}
        return {**old, "items": [new.get(e["id"], (e, x)) for e, x in old["items"]] + [r for r in rows if r[0]["id"] not in had], "unknown": bad, "minutes": w["minutes"] or old["minutes"]}, None
    fits = its and sum(any(i["exercise_id"] == e["id"] for i in its) for e, _ in rows) * 2 >= len(its)  # a terv edzése, ha legalább a gyakorlatai felét felsorolta
    return {"date": date, "template_id": p["template_id"] if fits else None, "name": None, "minutes": w["minutes"], "items": rows, "unknown": bad, "from_last": False}, None


def save(st, d) -> str:
    """A nap bemondott gyakorlatai egy edzésbe gyűlnek; a telefonon épp folyamatban lévő edzéshez hozzáíródnak."""
    db = st.db
    same = db.rows("workout_sessions", date=d["date"])
    opened = next((x for x in same if not x["end_time"]), None)
    end = now_iso() if d["date"] == today() else iso(dt.datetime.fromisoformat(d["date"] + "T18:00").astimezone())
    x = opened or next((x for x in same if x["note"] == SAID and not x["template_id"] and not d["name"]), None)
    if not x:
        x = db.put("workout_sessions", {"date": d["date"], "template_id": d["template_id"], "start_time": iso(parse_time(end) - dt.timedelta(minutes=d["minutes"] or 0)), "end_time": end, "note": SAID})
    elif d["template_id"] and not opened:
        db.put("workout_sessions", {"id": x["id"], "template_id": d["template_id"]})
    had = db.rows("workout_sets", session_id=x["id"])
    for e, ss in d["items"]:
        n = max((y["set_no"] for y in had if y["exercise_id"] == e["id"]), default=0)
        for i, y in enumerate(ss):
            db.put("workout_sets", {"session_id": x["id"], "exercise_id": e["id"], "set_no": n + i + 1, **y})
    if opened:
        return "Beírtam a folyamatban lévő edzésedbe."
    if d["template_id"]:
        for p in db.rows("plan_days", date=d["date"]):
            if p["type"] == "WORKOUT" and p["template_id"] == d["template_id"]:
                db.put("plan_days", {"id": p["id"], "status": "done"})
    return "Beírtam. Szép munka!"


def _minutes(x):
    return (parse_time(x["end_time"]) - parse_time(x["start_time"])).total_seconds() / 60 if x["end_time"] else None


def need(st, p) -> dict | None:
    """Mennyi időt vesz el a napból a tervezett edzés, öltözéssel együtt."""
    if not p or p["type"] == "REST":
        return None
    r = (js(p["run_plan"]) or {}) if p["type"] == "RUN" else {}
    items, past = [], []
    if p["template_id"]:
        for i in st.db.rows("template_items", template_id=p["template_id"]):
            e = st.db.get("exercises", i["exercise_id"]) or {}
            items.append({**i, "measure": e.get("measure_type") or "reps", "both": e.get("unilateral") == 1})
        past = [m for x in st.db.rows("workout_sessions", "start_time", template_id=p["template_id"]) if (m := _minutes(x)) is not None]
    return worktalk.time_need({"items": items, "past": past, "km": r.get("distance_km"), "pace": r.get("pace")})


def need_text(n, run) -> str:
    return f"{'Általában' if n['measured'] else 'Kb.'} {n['train']} perc {'futás' if run else 'edzés'}, öltözéssel együtt {n['low']}–{n['high']} perc."


def typical(st) -> str:
    """Az utóbbi négy hét átlagai."""
    s, start = st.snapshot(), add_days(today(), -28)
    w = [m for x in s.sessions if x["date"] >= start and x["id"] in s.sets and (m := _minutes(x)) and 5 <= m <= 240]
    r = [x["duration_s"] / 60 for x in s.runs if local_date(x["start_time"]) >= start]
    bits = [f"egy {n} átlagosan {rint(sum(x) / len(x))} perc" for n, x in (("edzésed", w), ("futásod", r)) if x]
    return f"Az utóbbi négy hétben {', '.join(bits)} volt." if bits else ""


def answer(st, text) -> str | None:
    """Beépített válasz a saját adatokból; None: erre a helyi modell felel."""
    from . import views
    s = fold(text)
    p = next(iter(st.db.rows("plan_days", date=today())), None)
    if re.search(r"\b(ettem|ittam)\b", s) and "?" not in s:
        return "Az étkezést egyelőre a telefonnak mondd el. Onnan ide is átjön."
    if re.search(r"\b(meddig|mennyi ido|mennyi ideig|hany perc)", s) and re.search(r"\b(edz|fut|tart|igenybe)", s) and not re.search(r"\b(futottam|edzettem|alud)", s):
        n = need(st, p)
        return " ".join(x for x in (f"Ma: {need_text(n, p['type'] == 'RUN')}" if n else "Mára nincs edzés a tervben.", typical(st)) if x)
    if re.search(r"^(mi|milyen|mit)\b.*\b(terv|edzes|edzek|edzeni|futni|futas)", s) and re.search(r"\b(ma|mai|mara)\b", s):
        if not p:
            return "Mára még nincs terv."
        a = views.plan_text(p, views.templates(st))
        return f"Ma: {a[0]}{', ' + a[1] if a[1] else ''}." + (" Már megvan, szép munka!" if p["status"] == "done" else "")
    return None
