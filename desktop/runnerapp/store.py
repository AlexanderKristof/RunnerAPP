"""Az adatbázisra épülő műveletek: elemzés, terv, jelentések – a telefon Repo osztályának megfelelője."""
import datetime as dt
import json
import uuid

from .core import coach, gpx, nutrition, plan, profile, run, strength
from .core.util import add_days, days_between, rint
from .db import Database, iso, uid

SLOTS = [("breakfast", "Reggeli"), ("snack1", "Tízórai"), ("lunch", "Ebéd"), ("snack2", "Uzsonna"), ("dinner", "Vacsora"), ("extra", "Extra")]
TEMPLATE_CODES = ("A", "B", "PUSH", "PULL", "LEGS", "UPPER", "LOWER")


def today() -> str:
    return dt.date.today().isoformat()


def monday(date: str | None = None) -> str:
    d = dt.date.fromisoformat(date or today())
    return (d - dt.timedelta(days=d.weekday())).isoformat()


def parse_time(s: str) -> dt.datetime:
    t = dt.datetime.fromisoformat(s.replace("Z", "+00:00"))
    return (t if t.tzinfo else t.replace(tzinfo=dt.timezone.utc)).astimezone()


def local_date(s: str) -> str:
    return s if len(s) <= 10 else parse_time(s).date().isoformat()


def js(text, default=None):
    if not text:
        return default
    try:
        return json.loads(text)
    except ValueError:
        return default


def dumps(x) -> str:
    return json.dumps(x, ensure_ascii=False, separators=(",", ":"))


class Snapshot:
    def __init__(self, db: Database):
        self.profile = next(iter(db.rows("profile")), None)
        goals = sorted(db.rows("goals"), key=lambda g: (g["valid_from"] or "", g["updated_at"]))
        self.goal = goals[-1] if goals else None
        every = db.rows("runs", "-start_time")
        self.runs = [r for r in every if r["run_type"] != "WALK"]  # a séta nem torzíthatja a futások átlagait, rekordjait és a tervet
        self.walks = [r for r in every if r["run_type"] == "WALK"]
        self.runs_asc = self.runs[::-1]
        self._m = {r["ref_id"]: js(r["metrics"]) for r in db.rows("coach_reports", scope="RUN")}
        self.sessions = db.rows("workout_sessions", "-start_time")
        self.sets = {}
        for s in db.rows("workout_sets", "set_no"):
            self.sets.setdefault(s["session_id"], []).append(s)
        self.exercises = {e["id"]: e for e in db.rows("exercises")}
        self.daily = db.rows("daily", "date")
        p = self.profile or {}
        self.resting_hr = p.get("resting_hr")
        self.max_hr = p.get("max_hr") or (profile.est_max_hr(dt.date.today().year - p["birth_year"]) if p.get("birth_year") else 190)
        self.bounds = profile.hr_bounds(self.max_hr, self.resting_hr)
        self.weight = next((d["weight_kg"] for d in reversed(self.daily) if d["weight_kg"]), 75.0)

    def metrics(self, r) -> dict:
        return self._m.get(r["id"]) or run.summary_only({**r, "distance_m": max(1.0, r["distance_m"] or 0), "duration_s": max(1.0, r["duration_s"] or 0)})

    def loads(self):
        return [{"date": local_date(r["start_time"]), "load": run.load(self.metrics(r), r["run_type"])} for r in self.walks[::-1] + self.runs_asc] + \
               [{"date": s["date"], "load": len(self.sets[s["id"]]) * 4.0} for s in self.sessions if s["id"] in self.sets]

    def workout_days(self):
        return [{"date": s["date"], "sets": len(self.sets[s["id"]]), "volume_kg": sum((x["reps"] or 0) * (x["weight_kg"] or 0) for x in self.sets[s["id"]])} for s in self.sessions if s["id"] in self.sets]

    def unwell(self, date=None):
        return any(d["unwell"] and 0 <= days_between(d["date"], date or today()) <= 1 for d in self.daily)

    def est_5k(self) -> float:
        t = sorted(profile.est_5k(r["distance_m"], r["duration_s"], r["avg_hr"], self.max_hr, self.resting_hr) for r in self.runs
                   if 0 <= days_between(local_date(r["start_time"]), today()) <= 56 and r["distance_m"] >= 2000)
        if t:
            return t[len(t) // 4]  # nem a legjobb: egy hibás mérés ne torzítson
        last = js((self.profile or {}).get("last_run")) or {}
        if last.get("distance_m") and last.get("duration_s"):
            return profile.est_5k(last["distance_m"], last["duration_s"], last.get("avg_hr"), self.max_hr, self.resting_hr)
        return 1950.0

    def muscle_items(self, days=14):
        n = {}
        for s in self.sessions:
            if 0 <= days_between(s["date"], today()) < days:
                for x in self.sets.get(s["id"], []):
                    n[x["exercise_id"]] = n.get(x["exercise_id"], 0) + 1
        return [{"pattern": e["pattern"], "primary": js(e["primary_muscles"], []), "secondary": js(e["secondary_muscles"], []), "sets": float(c)} for k, c in n.items() if (e := self.exercises.get(k))]

    def history(self, exercise_id, before=None):
        """Korábbi alkalmak időrendben: [(alkalom, sorozatok)]"""
        out = []
        for s in reversed(self.sessions):
            if before is None or s["start_time"] < before["start_time"]:
                x = [y for y in self.sets.get(s["id"], []) if y["exercise_id"] == exercise_id]
                if x:
                    out.append((s, x))
        return out


class Store:
    def __init__(self, db: Database):
        self.db = db

    def snapshot(self) -> Snapshot:
        return Snapshot(self.db)

    # --- cél és profil ---
    def compute_targets(self, p: dict, weight: float, goal: str) -> dict:
        return profile.targets({"sex": p["sex"], "age": dt.date.today().year - p["birth_year"], "weight_kg": weight, "height_cm": p["height_cm"], "weekly_sessions": p["weekly_sessions"], "primary_goal": goal})

    def save_goal(self, g: dict, regenerate=True) -> None:
        s = self.snapshot()
        g = {k: v for k, v in g.items() if k not in ("updated_at", "deleted")}
        self.db.put("goals", {**g, "id": uid("goal", today()), "valid_from": today(), "hr_zones": dumps(s.bounds), "pace_zones": dumps(profile.pace_zones(s.est_5k()))})
        if regenerate:
            self.generate_week()

    def set_primary(self, goal: str) -> None:
        s = self.snapshot()
        g = dict(s.goal)
        sec = [x for x in dict.fromkeys(js(g["secondary_goals"], []) + [g["primary_goal"]]) if x != goal]
        g.update(primary_goal=goal, secondary_goals=dumps(sec))
        if not g["manual_targets"]:
            t = self.compute_targets(s.profile, s.weight, goal)
            g.update({k: t[k] for k in ("kcal_train", "kcal_rest", "protein_g", "carbs_g", "fat_g")})
        self.save_goal(g)

    def edit_daily(self, date: str, **values) -> None:
        old = next(iter(self.db.rows("daily", date=date)), None)
        self.db.put("daily", {**({} if old else {"unwell": 0, "note": ""}), "id": old["id"] if old else uid("daily", date), "date": date, **values})

    # --- futás ---
    def points(self, run_id: str) -> list[dict]:
        p = next(iter(self.db.rows("run_points", run_id=run_id)), None)
        try:
            return run.unpack(p["data"]) if p else []
        except (ValueError, OSError, EOFError):
            return []

    def process_run(self, run_id: str) -> None:
        r = self.db.get("runs", run_id)
        pts = self.points(run_id)
        s = self.snapshot()
        m = run.analyze(pts, s.bounds, s.weight, r["steps"]) if len(pts) >= 2 else None
        if m:
            r = {**r, **{k: m[k] for k in ("distance_m", "duration_s", "moving_time_s")}, **{k: m[k] if m[k] is not None else r[k] for k in ("avg_hr", "max_hr", "avg_cadence", "elevation_gain_m")}, "kcal": r["kcal"] or m["kcal"]}
        else:
            m = {**run.summary_only({**r, "distance_m": max(1.0, r["distance_m"]), "duration_s": max(1.0, r["duration_s"])}), "zones_s": s.metrics(r).get("zones_s")}
        date = local_date(r["start_time"])
        before = [x for x in s.runs_asc if x["start_time"] < r["start_time"]]
        recs = run.records([{"id": x["id"], "start_time": x["start_time"], "metrics": s.metrics(x)} for x in before])
        loads = [x for x in s.loads() if x["date"] <= date]
        rep = coach.run_report({"type": r["run_type"], "date": date, "metrics": m, "bounds": s.bounds, "resting_hr": s.resting_hr, "max_hr": s.max_hr,
                                "history": [{"id": x["id"], "date": local_date(x["start_time"]), "type": x["run_type"], "metrics": s.metrics(x)} for x in before],
                                "records": {k: v["value"] for k, v in recs.items() if k != "longest"}, "unwell": s.unwell(date), "loads": loads, "goal": (s.goal or {}).get("primary_goal", "")})
        self.db.put("runs", r)
        for x in m["splits"]:
            self.db.put("run_splits", {"id": uid("split", f"{run_id}:{x['km']}"), "run_id": run_id, **x})
        self.db.put("coach_reports", {"id": uid("report", f"RUN:{run_id}"), "date": date, "scope": "RUN", "ref_id": run_id, "metrics": dumps(m), "findings": dumps(rep)})

    def import_track(self, text: str) -> str:
        start, pts = gpx.parse(text)
        end = iso(parse_time(start) + dt.timedelta(seconds=pts[-1]["t"]))
        start = iso(parse_time(start))
        if any(r["start_time"] < end and r["end_time"] > start for r in self.db.rows("runs")):
            raise ValueError("ez a futás (vagy egy vele átfedő) már megvan")
        rid = str(uuid.uuid4())
        self.db.put("runs", {"id": rid, "start_time": start, "end_time": end, "distance_m": 0.0, "duration_s": 0.0, "moving_time_s": 0.0, "run_type": "EASY", "source": "GPX", "hr_matched": int(any(p.get("hr") for p in pts)), "note": ""})
        self.db.put("run_points", {"id": uid("points", rid), "run_id": rid, "data": run.pack(pts)})
        self.process_run(rid)
        return rid

    def export_gpx(self, run_id: str) -> str:
        r = self.db.get("runs", run_id)
        return gpx.export(r["start_time"], self.points(run_id), f"Futás {local_date(r['start_time'])}")

    def delete_run(self, run_id: str) -> None:
        self.db.delete("runs", run_id)
        for p in self.db.rows("run_points", run_id=run_id):
            self.db.delete("run_points", p["id"])
        self.db.delete("coach_reports", uid("report", f"RUN:{run_id}"))

    def same_route(self, r: dict, limit=60) -> list[dict]:
        pts = self.points(r["id"])
        near = [x for x in self.db.rows("runs", "-start_time") if x["id"] != r["id"] and (x["run_type"] == "WALK") == (r["run_type"] == "WALK") and abs(x["distance_m"] - r["distance_m"]) <= 0.1 * max(x["distance_m"], r["distance_m"])]
        return [x for x in near[:limit] if run.same_route(pts, self.points(x["id"]))] if len(pts) > 1 else []

    # --- terv ---
    def week(self, start: str) -> list[dict]:
        return [d for d in self.db.rows("plan_days", "date") if start <= d["date"] <= add_days(start, 6)]

    @staticmethod
    def _core_day(d):
        return {"date": d["date"], "type": d["type"], "template": None, "template_id": d["template_id"], "run_plan": js(d["run_plan"])}

    def generate_week(self, start: str | None = None) -> dict | None:
        start = start or monday()
        s = self.snapshot()
        g, p = s.goal, s.profile
        if not g or not p:
            return None
        prev, cur = self.week(add_days(start, -7)), self.week(start)
        keep = [d for d in cur if d["edited"] or d["status"] in ("done", "moved") or (d["date"] < today() and start == monday())]
        km = [sum(r["distance_m"] for r in s.runs if add_days(start, -7 * w) <= local_date(r["start_time"]) < add_days(start, -7 * (w - 1))) / 1000 for w in (4, 3, 2, 1)]
        recent = [r for r in s.runs_asc if 0 <= days_between(local_date(r["start_time"]), start) <= 28]
        easy = [z for z in (s.metrics(r).get("zones_s") for r in [r for r in recent if r["run_type"] in ("EASY", "LONG")][-3:]) if z and sum(z) > 0]
        planned = [d for d in prev if d["type"] != "REST"]
        trend = run.z2_trend([{"date": local_date(r["start_time"]), "z2_pace": s.metrics(r).get("z2_pace")} for r in s.runs], start)
        first = monday(local_date(s.runs_asc[0]["start_time"])) if s.runs else start
        last = js(p["last_run"]) or {}
        hist = {"weeks_km": km, "last_run_km": recent[-1]["distance_m"] / 1000 if recent else last["distance_m"] / 1000 if last.get("distance_m") else None,
                "longest_km": max((r["distance_m"] for r in recent), default=0) / 1000 or None, "completion": sum(d["status"] == "done" for d in planned) / len(planned) if planned else 1.0,
                "easy_too_hard": len(easy) >= 2 and sum(sum(z[2:]) / sum(z) > 0.5 for z in easy) * 2 > len(easy), "improving": trend is not None and trend <= -1, "unwell": s.unwell(),
                "acwr": coach.acwr(s.loads(), today())["ratio"], "week_index": max(0, days_between(first, start) // 7)}
        w = plan.generate({"week_start": start, "mode": g["mode"], "goal": g["primary_goal"], "available_days": js(p["available_days"], []), "minutes": p["minutes_per_day"] or 60, "zones": profile.pace_zones(s.est_5k()), "bounds": s.bounds,
                           "history": hist, "templates": {c: uid("template", c) for c in TEMPLATE_CODES}, "edited": [self._core_day(d) for d in keep]})
        kept = {d["date"] for d in keep}
        for d in w["days"]:
            if d["date"] not in kept:
                self.set_plan_day(d["date"], d["type"], d.get("template_id"), d.get("run_plan"), edited=False)
        gid = uid("generated_plan", start)
        old = self.db.get("generated_plans", gid)
        self.db.put("generated_plans", {"id": gid, "week_start": start, "goal_snapshot": dumps({"mode": g["mode"], "goal": g["primary_goal"]}), "days": dumps(w), "version": (old["version"] if old else 0) + 1})
        return w

    def set_plan_day(self, date, type_, template_id=None, run_plan=None, edited=True) -> None:
        self.db.put("plan_days", {"id": uid("plan_day", date), "date": date, "type": type_, "template_id": template_id if type_ == "WORKOUT" else None, "run_plan": dumps(run_plan) if type_ == "RUN" and run_plan else None, "status": "", "edited": int(edited)})

    # --- jelentések és tanács ---
    def period_report(self, scope: str, end: str) -> dict | None:
        s = self.snapshot()
        if not s.goal:
            return None
        n = 7 if scope == "WEEK" else 30
        rep = coach.period_report({"date": end, "days": n, "runs": [{"date": local_date(r["start_time"]), "type": r["run_type"], "distance_m": r["distance_m"], "duration_s": r["duration_s"], "zones_s": s.metrics(r).get("zones_s")} for r in s.runs_asc],
                                   "workouts": s.workout_days(), "loads": s.loads(), "daily": s.daily, "food": [f for f in self.food_days(add_days(end, 1 - n)) if f["date"] <= end],
                                   "goal": {k: s.goal[k] for k in ("primary_goal", "kcal_train", "kcal_rest", "protein_g")}})
        self.db.put("coach_reports", {"id": uid("report", f"{scope}:{end}"), "date": end, "scope": scope, "ref_id": None, "metrics": dumps(rep["metrics"]), "findings": dumps(rep)})
        return rep

    def advice(self) -> list[dict]:
        s, t = self.snapshot(), today()
        log = [x for x in self.db.rows("advice_log") if x["date"] >= add_days(t, -7)]
        runs = [{"id": r["id"], "date": local_date(r["start_time"]), "type": r["run_type"], "distance_m": r["distance_m"], **{k: s.metrics(r).get(k) for k in ("avg_cadence", "avg_hr", "z2_pace")}} for r in s.runs_asc]
        fs = coach.daily_advice({"today": t, "runs": runs, "workouts": s.workout_days(), "daily": s.daily, "loads": s.loads(), "log": log})
        for f in fs:
            if not any(x["date"] == t and x["rule_id"] == f["rule"] for x in log):
                self.db.put("advice_log", {"id": uid("advice", f"{t}:{f['rule']}"), "date": t, "rule_id": f["rule"], "text": f["text"]})
        return fs

    # --- étrend ---
    def food_lookup(self):
        foods = {f["id"]: f for f in self.db.rows("foods")}
        items = {}
        for i in self.db.rows("recipe_items"):
            items.setdefault(i["recipe_id"], []).append(i)
        rec = {}
        for r in self.db.rows("recipes"):
            its = [{"food": foods[i["food_id"]], "grams": i["grams"]} for i in items.get(r["id"], []) if i["food_id"] in foods]
            rec[r["id"]] = {"id": r["id"], "name": r["name"], "category": "recept", **(nutrition.recipe_per_100g(its) if its else {})}
        return lambda x: (f := foods.get(x.get("food_id")) or rec.get(x.get("recipe_id"))) and {"food": f, "grams": x["grams"]}

    def food_days(self, start: str) -> list[dict]:
        look, by = self.food_lookup(), {}
        for x in self.db.rows("food_logs", "date"):
            if x["date"] >= start and (i := look(x)):
                by.setdefault(x["date"], []).append(i)
        return [{"date": d, **{k: v for k, v in nutrition.total(i).items() if k in ("kcal", "protein", "carbs", "fat")}} for d, i in sorted(by.items())]

    def kcal_target(self, date: str, goal=None) -> int:
        g = goal or self.snapshot().goal or {"kcal_train": 2300, "kcal_rest": 2100}
        d = next(iter(self.db.rows("plan_days", date=date)), None)
        return g["kcal_train"] if d and d["type"] in ("RUN", "WORKOUT") else g["kcal_rest"]

    def generate_menu(self, dates: list[str], seed: int) -> int:
        """Napi menük a megadott napokra; visszaadja, hány nap sikerült."""
        g = self.snapshot().goal
        foods = self.db.rows("foods")
        ok = 0
        for n, d in enumerate(dates):
            m = nutrition.generate_day(foods, float(self.kcal_target(d, g)), float((g or {}).get("protein_g") or 150), seed + n)
            if not m:
                continue
            for old in self.db.rows("planned_meals", date=d):
                self.db.delete("planned_meals", old["id"])
            for i in m["items"]:
                self.db.put("planned_meals", {"date": d, "slot": i["slot"], "food_id": i["food_id"], "grams": i["grams"]})
            ok += 1
        return ok

    def shopping(self, start: str, days=7) -> list[dict]:
        foods = {f["id"]: f for f in self.db.rows("foods")}
        return nutrition.shopping([{"food": foods[m["food_id"]], "grams": m["grams"]} for m in self.db.rows("planned_meals") if start <= m["date"] <= add_days(start, days - 1) and m["food_id"] in foods])
