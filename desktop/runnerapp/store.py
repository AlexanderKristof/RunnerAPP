"""Az adatbázisra épülő műveletek: elemzés, terv, jelentések – a telefon Repo osztályának megfelelője."""
import datetime as dt
import json
import re
import uuid

from .core import coach, conf, gpx, life, nutrition, plan, planfile, profile, run, strength
from .core.util import add_days, days_between, mean
from .db import Database, iso, uid

HARD_TOL_S = 60  # ennyi másodperc átfedést két felvétel között még elnézünk


def slots() -> list[tuple[str, str]]:
    """Az étkezések (a beállításokban szerkeszthetők)."""
    return [(x["code"], x["name"]) for x in conf.items("meal_slots")]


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


def belt_m(kmh: float, seconds: float) -> float:
    """Futópad: a beállított sebességből és az időből becsült táv méterben."""
    return round(kmh / 3.6 * seconds, 1)


class Snapshot:
    def __init__(self, db: Database):
        self.profile = next(iter(db.rows("profile")), None)
        goals = sorted(db.rows("goals"), key=lambda g: (g["valid_from"] or "", g["updated_at"]))
        self.goal = goals[-1] if goals else None
        every = db.rows("runs", "-start_time")
        self._m = {r["ref_id"]: js(r["metrics"]) for r in db.rows("coach_reports", scope="RUN")}
        self.runs = [r for r in every if self.counts(r)]  # más mozgás és hibás mérés nem torzíthatja a futások átlagait, rekordjait és a tervet
        self.walks = [r for r in every if conf.is_walk(r["run_type"])]
        self.others = [r for r in every if not self.counts(r) and not conf.is_walk(r["run_type"])]  # kerékpár, úszás, táv nélküli futópad, futásnak túl gyors mérés
        self.runs_asc = self.runs[::-1]
        self.sessions = db.rows("workout_sessions", "-start_time")
        self.sets = {}
        for s in db.rows("workout_sets", "set_no"):
            self.sets.setdefault(s["session_id"], []).append(s)
        self.exercises = {e["id"]: e for e in db.rows("exercises")}
        self.daily = db.rows("daily", "date")
        p = self.profile or {}
        self.resting_hr = p.get("resting_hr")
        self.max_hr = p.get("max_hr") or (profile.est_max_hr(dt.date.today().year - p["birth_year"]) if p.get("birth_year") else int(conf.v("default_max_hr")))
        self.bounds = profile.hr_bounds(self.max_hr, self.resting_hr)
        self.weight = next((d["weight_kg"] for d in reversed(self.daily) if d["weight_kg"]), conf.v("default_weight"))

    def counts(self, r) -> bool:
        """Futásnak számít-e: kinti futás vagy megadott sebességű futópad, hihető tempóval."""
        return conf.is_run(r["run_type"]) and not (self._m.get(r["id"]) or {}).get("odd") and (conf.sport(r["run_type"]) == "run" or (r["distance_m"] or 0) >= 10)

    def metrics(self, r) -> dict:
        return self._m.get(r["id"]) or run.summary_only({**r, "distance_m": max(1.0, r["distance_m"] or 0), "duration_s": max(1.0, r["duration_s"] or 0)})

    def actual(self, r) -> str:
        """Amilyennek az elemzés felismerte a futást; amíg nincs elemzés, a mentett típus."""
        return (self._m.get(r["id"]) or {}).get("actual_type") or r["run_type"]

    def loads(self):
        return [{"date": local_date(r["start_time"]), "load": run.load(self.metrics(r), self.actual(r))} for r in self.others[::-1] + self.walks[::-1] + self.runs_asc] + \
               [{"date": s["date"], "load": len(self.sets[s["id"]]) * conf.v("set_load")} for s in self.sessions if s["id"] in self.sets]

    def workout_days(self):
        return [{"date": s["date"], "sets": len(self.sets[s["id"]]), "volume_kg": sum((x["reps"] or 0) * (x["weight_kg"] or 0) for x in self.sets[s["id"]])} for s in self.sessions if s["id"] in self.sets]

    def unwell(self, date=None):
        return any(d["unwell"] and 0 <= days_between(d["date"], date or today()) <= 1 for d in self.daily)

    def est_5k(self) -> float:
        t = sorted(profile.est_5k(r["distance_m"], r["duration_s"], r["avg_hr"], self.max_hr, self.resting_hr) for r in self.runs
                   if 0 <= days_between(local_date(r["start_time"]), today()) <= conf.v("baseline_days") and r["distance_m"] >= 2000)
        if t:
            return t[len(t) // 4]  # nem a legjobb: egy hibás mérés ne torzítson
        last = js((self.profile or {}).get("last_run")) or {}
        if last.get("distance_m") and last.get("duration_s"):
            return profile.est_5k(last["distance_m"], last["duration_s"], last.get("avg_hr"), self.max_hr, self.resting_hr)
        return conf.v("default_5k_s")

    @staticmethod
    def max_dumbbell(db) -> float | None:
        """A megadott kézisúlyokból a legnagyobb, pl. „2 × 12 kg”."""
        e = next(iter(db.rows("equipment", code="dumbbell")), None)
        n = [float(x.replace(",", ".")) for x in re.findall(r"(\d+(?:[.,]\d+)?)\s*kg", (e or {}).get("note") or "")]
        return max(n) if n and not any(x["owned"] for x in db.rows("equipment") if x["code"] in ("barbell", "machine", "cable")) else None

    def muscle_items(self, days=None):
        days = days or conf.v("balance_days")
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


def plan_name(code, most):
    """Az Excel-tervből beolvasott edzés neve; most: a csökkentett sorozatszám vagy 0."""
    code = code if len(code) == 1 else code.capitalize()
    return f"{code} edzés" + (f" – könnyített ({most} sorozat)" if most else " – teljes")


class Store:
    def __init__(self, db: Database):
        self.db = db
        self.apply_config()
        db.listeners.append(lambda tables: "settings" in tables and self.apply_config())

    # --- beállítások: soronként egy felülírt küszöb (v:kulcs) vagy lista (l:név), így két eszköz módosítása nem írja felül egymást ---
    def overrides(self) -> dict:
        o = {"values": {}, "lists": {}}
        for r in self.db.rows("settings"):
            kind, _, k = (r["key"] or "").partition(":")
            if kind in ("v", "l"):
                o["values" if kind == "v" else "lists"][k] = js(r["value"])
        return o

    def apply_config(self) -> None:
        conf.apply(self.overrides())

    def set_config(self, kind: str, key: str, value) -> None:
        """kind: v (küszöb) vagy l (lista); None: vissza az alapértékre."""
        i = uid("setting", f"{kind}:{key}")
        self.db.delete("settings", i) if value is None else self.db.put("settings", {"id": i, "key": f"{kind}:{key}", "value": dumps(value)})
        self.apply_config()

    def reset_config(self) -> None:
        for r in self.db.rows("settings"):
            if r["key"][:2] in ("v:", "l:"):
                self.db.delete("settings", r["id"])
        self.apply_config()

    def setting(self, key: str, default=None):
        """Egyéb közös beállítás és válasz (s:… és q:… kulcsok); ezek is szinkronizálódnak."""
        r = self.db.get("settings", uid("setting", key))
        return js(r["value"], default) if r else default

    def set_setting(self, key: str, value) -> None:
        self.db.put("settings", {"id": uid("setting", key), "key": key, "value": dumps(value)})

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

    def detail_deleted(self, run_id: str) -> bool:
        p = next(iter(self.db.rows("run_points", run_id=run_id)), None)
        return bool(p) and not p["data"]

    def purge_details(self, days: int) -> int:
        """A megadott napoknál régebbi futások útvonala és másodperces adatai; az összesítők, részidők és jelentések megmaradnak. 0: soha."""
        if not days:
            return 0
        done = {r["ref_id"] for r in self.db.rows("coach_reports", scope="RUN") if (js(r["metrics"]) or {}).get("best_efforts") is not None}
        old = [r["id"] for r in self.db.rows("runs") if r["id"] in done and days_between(local_date(r["start_time"]), today()) > days]
        return self.db.drop_points(old)

    def build_run_report(self, run_id: str, s: Snapshot | None = None):
        """(futás, mérőszámok, jelentés) a mostani adatokból, mentés nélkül. Hiányzó adatnál is elkészül."""
        r, gone = self.db.get("runs", run_id), False
        kind = conf.sport(r["run_type"])
        pts, s = [] if kind == "treadmill" else self.points(run_id), s or self.snapshot()  # futópadon a GPS csak zajt mér
        m = run.analyze(pts, s.bounds, s.weight, r["steps"], conf.run_type(r["run_type"])["kcal"], kind) if len(pts) >= 2 else None
        if m:
            r = {**r, **{k: m[k] for k in ("distance_m", "duration_s", "moving_time_s")}, **{k: m[k] if m[k] is not None else r[k] for k in ("avg_hr", "max_hr", "avg_cadence", "elevation_gain_m")}, "kcal": r["kcal"] or m["kcal"]}
            if m["alt_bad"]:
                r["elevation_gain_m"] = None
            if m["avg_hr"] is None and r["source"] in ("APP_GPS", "GPX"):  # itt a pulzus csak a pontokból jöhet: a korábbi töredékes átlag ne maradjon
                r["avg_hr"] = r["max_hr"] = None
        elif gone := self.detail_deleted(run_id) and s.metrics(r).get("best_efforts") is not None:  # a részletes adatot már töröltük: a mentett elemzés számai érvényesek
            m = {**s.metrics(r)}
        else:
            m = {**run.summary_only({**r, "distance_m": max(1.0, r["distance_m"] or 0), "duration_s": max(1.0, r["duration_s"] or 0)}), "zones_s": s.metrics(r).get("zones_s") if r["avg_hr"] else None}
        r["avg_cadence"] = run.real_cadence(r["distance_m"] or 0, r["moving_time_s"] or r["duration_s"], r["avg_cadence"])
        if not gone and (p := run.proof({**r, "sport": kind, "mock": r["source_id"] == "mock", "odd": m.get("odd"), "hr_floor": s.bounds[0]}, pts)):
            m["proof"] = p
        m["kcal"] = r["kcal"] or m.get("kcal")  # amit a karkötő mért, az az igazság
        date, walk, t0 = local_date(r["start_time"]), not conf.is_run(r["run_type"]) or m.get("odd") or (kind == "treadmill" and m["distance_m"] < 10), parse_time(r["start_time"])
        past = [] if m.get("odd") else s.walks[::-1] if kind == "walk" else [x for x in s.others[::-1] if x["run_type"] == r["run_type"]] if walk else s.runs_asc
        before = [x for x in s.runs_asc if x["start_time"] < r["start_time"]]
        recs = run.records([{"id": x["id"], "start_time": x["start_time"], "metrics": s.metrics(x)} for x in before])
        days = [{"date": d["date"], "type": d["type"], "run_plan": js(d["run_plan"]), "done": d["status"] == "done"} for d in self.db.rows("plan_days", "date") if date <= d["date"] <= add_days(date, 7)]
        main = max((x for x in s.runs if local_date(x["start_time"]) == date), key=lambda x: x["distance_m"] or 0, default=r)
        g = s.goal or {}
        food = {}
        if g:
            kt = self.kcal_target(date, g)
            food = {"kcal_target": float(kt), "protein_target": float(g["protein_g"]), "train_bonus": float(max(0, g["kcal_train"] - g["kcal_rest"])) if kt == g["kcal_train"] else 0.0,
                    **next(({"kcal": f["kcal"], "protein": f["protein"]} for f in self.food_days(date) if f["date"] == date), {})}
        rep = coach.run_report({"type": r["run_type"], "date": date, "metrics": m, "bounds": s.bounds, "resting_hr": s.resting_hr, "max_hr": s.max_hr,
                                "history": [{"id": x["id"], "date": local_date(x["start_time"]), "type": s.actual(x), "metrics": s.metrics(x)} for x in past if x["start_time"] < r["start_time"]],
                                "records": {} if walk else {k: v["value"] for k, v in recs.items() if k not in ("longest", "top")}, "unwell": s.unwell(date), "loads": [x for x in s.loads() if x["date"] <= date], "goal": g.get("primary_goal", ""),
                                "plan": next((d["run_plan"] for d in days if d["date"] == date and d["type"] == "RUN" and d["run_plan"]), None) if not walk and main["id"] == run_id else None,
                                "plan_days": [d for d in days if d["date"] > date], "walks": [] if walk else self._walks_near(s, r), "food": food, "weight_kg": s.weight, "daily": [d for d in s.daily if d["date"] <= date],
                                "zones": profile.pace_zones(s.est_5k()) if s.runs or (s.profile or {}).get("last_run") else None, "has_route": len(pts) > 1 or bool(gone), "start_min": t0.hour * 60 + t0.minute})
        return r, {**m, "actual_type": rep["actual"]}, rep

    @staticmethod
    def _walks_near(s: Snapshot, r: dict) -> list[dict]:
        out = []
        for w in s.walks:
            if not w["end_time"] or not r["end_time"]:
                continue
            gap = lambda a, b: (parse_time(b) - parse_time(a)).total_seconds()
            for role, g in (("before", gap(w["end_time"], r["start_time"])), ("after", gap(r["end_time"], w["start_time"]))):
                if -HARD_TOL_S <= g <= conf.v("walk_gap_min") * 60:
                    out.append({"role": role, "gap_min": max(0.0, g / 60), **{k: w[k] for k in ("distance_m", "duration_s", "avg_hr", "avg_cadence", "kcal")}})
        return out

    def _save_run_report(self, run_id, m, rep):
        self.db.put("coach_reports", {"id": uid("report", f"RUN:{run_id}"), "date": local_date(self.db.get("runs", run_id)["start_time"]), "scope": "RUN", "ref_id": run_id, "metrics": dumps(m), "findings": dumps(rep)})

    def process_run(self, run_id: str, around=True) -> None:
        r, m, rep = self.build_run_report(run_id)
        self.db.put("runs", r)
        for x in m["splits"]:
            self.db.put("run_splits", {"id": uid("split", f"{run_id}:{x['km']}"), "run_id": run_id, **x})
        self._save_run_report(run_id, m, rep)
        if around and conf.is_walk(r["run_type"]):  # a séta a mellette lévő futás bemelegítése vagy levezetése is lehet
            s = self.snapshot()
            for x in s.runs:
                if abs(days_between(local_date(x["start_time"]), local_date(r["start_time"]))) <= 1 and self._walks_near(s, x):
                    self.fresh_run_report(x["id"])

    def fresh_run_report(self, run_id: str):
        """A jelentés a mostani adatokkal és beállításokkal; csak akkor ment, ha változott."""
        _, m, rep = self.build_run_report(run_id)
        old = next(iter(self.db.rows("coach_reports", ref_id=run_id, scope="RUN")), None)
        if not old or js(old["findings"]) != json.loads(dumps(rep)):
            self._save_run_report(run_id, m, rep)
        return m, rep

    def upgrade_reports(self) -> int:
        """A régebbi változat által írt futásjelentések újraszámolása, a legrégebbi futástól."""
        old = {r["ref_id"]: (js(r["findings"]) or {}) for r in self.db.rows("coach_reports", scope="RUN")}
        ids = [r["id"] for r in self.db.rows("runs", "start_time") if not isinstance(old.get(r["id"]), dict) or old[r["id"]].get("v", 1) < coach.VERSION]
        for i in ids:
            self.process_run(i, around=False)
        return len(ids)

    def apply_change(self, run_id: str) -> str | None:
        """A Coach javaslatának átvezetése a heti tervbe; visszaadja a megváltozott napot."""
        ch = self.build_run_report(run_id)[2]["change"]
        if not ch:
            return None
        old = next(iter(self.db.rows("plan_days", date=ch["date"])), {})  # a futás melletti edzés marad
        self.set_plan_day(ch["date"], "REST" if ch["to_type"] == "REST" else "RUN", old["template_id"] if old.get("type") == "RUN" else None, ch["run_plan"])
        return ch["date"]

    def workout_report(self, sid: str) -> dict | None:
        """Az edzés jelentése a mostani adatokból."""
        s = self.snapshot()
        x = next((y for y in s.sessions if y["id"] == sid), None)
        if not x or sid not in s.sets:
            return None
        by = {}
        for y in s.sets[sid]:
            by.setdefault(y["exercise_id"], []).append(y)
        items = {i["exercise_id"]: i for i in self.db.rows("template_items", template_id=x["template_id"])} if x["template_id"] else {}
        ex = []
        for k, sets in by.items():
            e = s.exercises.get(k) or {"id": k, "name": "Törölt gyakorlat", "primary_muscles": "[]", "secondary_muscles": "[]", "pattern": "", "measure_type": "reps"}
            it = items.get(k)
            ex.append({"id": k, "name": e["name"], "primary": js(e["primary_muscles"], []), "secondary": js(e["secondary_muscles"], []), "pattern": e["pattern"], "measure": e["measure_type"], "sets": sets, "history": [h for _, h in s.history(k, x)],
                       "item": {q: it[q] for q in ("sets", "rep_min", "rep_max")} if it and it["sets"] and it["rep_max"] else None})
        vol = lambda ss: sum((y["reps"] or 0) * (y["weight_kg"] or 0) for y in ss)
        nxt = next(iter(self.db.rows("plan_days", date=add_days(x["date"], 1))), None)
        n = conf.v("balance_days")
        cnt = {}
        for y in s.sessions:
            if 0 <= days_between(y["date"], x["date"]) < n:
                for z in s.sets.get(y["id"], []):
                    cnt[z["exercise_id"]] = cnt.get(z["exercise_id"], 0) + 1
        return strength.workout_report({"exercises": ex, "recent": [{"pattern": e["pattern"], "primary": js(e["primary_muscles"], []), "sets": float(c)} for k, c in cnt.items() if (e := s.exercises.get(k))], "date": x["date"],
                                        "title": (self.db.get("workout_templates", x["template_id"]) or {}).get("name") if x["template_id"] else None, "max_weight": s.max_dumbbell(self.db),
                                        "past": [{"sets": len(s.sets[y["id"]]), "volume_kg": vol(s.sets[y["id"]])} for y in reversed(s.sessions) if y["id"] in s.sets and y["template_id"] and y["template_id"] == x["template_id"] and y["start_time"] < x["start_time"]],
                                        "duration_s": (parse_time(x["end_time"]) - parse_time(x["start_time"])).total_seconds() if x["end_time"] else None, "unwell": s.unwell(x["date"]), "weight_kg": s.weight,
                                        "run_tomorrow": ((js(nxt["run_plan"]) or {}).get("kind") or "EASY") if nxt and nxt["type"] == "RUN" else None})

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

    def add_run(self, kind: str, start: dt.datetime, minutes: float, km: float | None = None, kmh: float | None = None, hr: float | None = None, note="") -> str:
        """Kézzel felvitt mozgás; futópadnál a távot a szalag sebességéből számolja."""
        a, b, dur = iso(start), iso(start + dt.timedelta(minutes=minutes)), minutes * 60.0
        if any(r["start_time"] < b and r["end_time"] > a for r in self.db.rows("runs")):
            raise ValueError("Erre az időre már van felvett mozgás.")
        dist = km * 1000 if km else belt_m(kmh, dur) if kmh else 0.0
        rid = str(uuid.uuid4())
        self.db.put("runs", {"id": rid, "start_time": a, "end_time": b, "distance_m": dist, "duration_s": dur, "moving_time_s": dur, "avg_hr": hr, "kcal": self._kcal(kind, dist), "run_type": kind, "source": "MANUAL", "hr_matched": 0, "note": note})
        self.process_run(rid)
        return rid

    def set_belt(self, run_id: str, kmh: float) -> None:
        """A futópad beállított sebességéből a megtett táv."""
        r = self.db.get("runs", run_id)
        dist = belt_m(kmh, r["duration_s"])
        self.db.put("runs", {"id": run_id, "distance_m": dist, "moving_time_s": r["duration_s"], **({} if r["source"] == "HEALTH_CONNECT" and r["kcal"] else {"kcal": self._kcal(r["run_type"], dist)})})
        self.process_run(run_id)

    def _kcal(self, kind, dist):
        return round(conf.run_type(kind)["kcal"] * self.snapshot().weight * dist / 1000) or None

    def export_gpx(self, run_id: str) -> str:
        r = self.db.get("runs", run_id)
        return gpx.export(r["start_time"], self.points(run_id), f"Futás {local_date(r['start_time'])}")

    def delete_run(self, run_id: str) -> None:
        self.db.delete("runs", run_id)
        for p in self.db.rows("run_points", run_id=run_id):
            self.db.delete("run_points", p["id"])
        self.db.delete("coach_reports", uid("report", f"RUN:{run_id}"))
        self.db.delete("run_info", uid("run_info", run_id))

    def run_info(self, run_id: str) -> dict:
        """Időjárás, hőérzet és cipő egy futáshoz."""
        return self.db.get("run_info", uid("run_info", run_id)) or {}

    def set_run_info(self, run_id: str, **values) -> None:
        self.db.put("run_info", {"id": uid("run_info", run_id), "run_id": run_id, **values})

    def past_weather(self) -> list[dict]:
        """A korábbi futások időjárása és hőérzete, időrendben."""
        by = {x["run_id"]: x for x in self.db.rows("run_info")}
        return [{"date": local_date(r["start_time"]), "temp": x["temp_c"], "feels": x["feels_c"], "feel": x["feel"]} for r in self.db.rows("runs", "start_time") if conf.sport(r["run_type"]) == "run" and (x := by.get(r["id"])) and x["temp_c"] is not None]

    def outfit(self, now: dict, plan_line: str | None = None) -> dict:
        return life.outfit({"now": now, "past": self.past_weather(), "today": today(), "name": None, "plan": plan_line, "day": now.get("day")})

    def shoes(self) -> list[dict]:
        """A cipők a statisztikáikkal, a legutóbb használt elöl."""
        by = {x["run_id"]: x["shoe_id"] for x in self.db.rows("run_info") if x["shoe_id"]}
        rs, out = self.db.rows("runs", "start_time"), []
        for x in self.db.rows("shoes", "name"):
            mine = [{"date": local_date(r["start_time"]), "distance_m": r["distance_m"], "duration_s": r["duration_s"], "walk": conf.is_walk(r["run_type"])} for r in rs if by.get(r["id"]) == x["id"] and conf.sport(r["run_type"]) not in ("bike", "swim")]
            out.append({**x, "stats": life.shoe({"name": x["name"], "start_km": x["start_km"], "runs": mine}), "last": mine[-1]["date"] if mine else ""})
        return sorted(out, key=lambda x: (-(x["retired"] or 0), x["last"]), reverse=True)

    def same_route(self, r: dict, limit=60) -> list[dict]:
        pts = self.points(r["id"])
        near = [x for x in self.db.rows("runs", "-start_time") if x["id"] != r["id"] and conf.sport(x["run_type"]) == conf.sport(r["run_type"]) and abs(x["distance_m"] - r["distance_m"]) <= 0.1 * max(x["distance_m"], r["distance_m"])]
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
        easy = [z for z in (s.metrics(r).get("zones_s") for r in [r for r in recent if conf.run_type(s.actual(r))["steady"] and not conf.run_type(s.actual(r))["hard"]][-3:]) if z and sum(z) > 0]
        planned = [d for d in prev if d["type"] != "REST"]
        trend = run.z2_trend([{"date": local_date(r["start_time"]), "z2_pace": s.metrics(r).get("z2_pace")} for r in s.runs], start)
        first = monday(local_date(s.runs_asc[0]["start_time"])) if s.runs else start
        last = js(p["last_run"]) or {}
        hist = {"weeks_km": km, "last_run_km": recent[-1]["distance_m"] / 1000 if recent else last["distance_m"] / 1000 if last.get("distance_m") else None,
                "longest_km": max((r["distance_m"] for r in recent), default=0) / 1000 or None, "completion": sum(d["status"] == "done" for d in planned) / len(planned) if planned else 1.0,
                "easy_too_hard": len(easy) >= 2 and sum(sum(z[2:]) / sum(z) > conf.v("zone_high_share") / 100 for z in easy) * 2 > len(easy), "improving": trend is not None and trend <= -1, "unwell": s.unwell(),
                "acwr": coach.acwr(s.loads(), today())["ratio"], "week_index": max(0, days_between(first, start) // 7)}
        w = plan.generate({"week_start": start, "mode": g["mode"], "goal": g["primary_goal"], "available_days": js(p["available_days"], []), "minutes": p["minutes_per_day"] or 60, "zones": profile.pace_zones(s.est_5k()), "bounds": s.bounds,
                           "history": hist, "templates": self._templates(), "breaks": self.breaks(), "edited": [self._core_day(d) for d in keep]})
        kept = {d["date"] for d in keep}
        for d in w["days"]:
            if d["date"] not in kept:
                self.set_plan_day(d["date"], d["type"], d.get("template_id"), d.get("run_plan"), edited=False)
        gid = uid("generated_plan", start)
        old = self.db.get("generated_plans", gid)
        self.db.put("generated_plans", {"id": gid, "week_start": start, "goal_snapshot": dumps({"mode": g["mode"], "goal": g["primary_goal"]}), "days": dumps(w), "version": (old["version"] if old else 0) + 1})
        return w

    def breaks(self) -> list[dict]:
        return self.db.rows("breaks", "date_from")

    def add_break(self, date_from: str, date_to: str, mode: str, reason: str = "") -> None:
        self.db.put("breaks", {"date_from": date_from, "date_to": date_to, "mode": mode, "reason": reason, "note": ""})
        self.replan(date_from, date_to)

    def remove_break(self, id_: str) -> None:
        if b := self.db.get("breaks", id_):
            self.db.delete("breaks", id_)
            self.replan(b["date_from"], b["date_to"])

    def replan(self, date_from: str, date_to: str) -> None:
        """Az érintett, már elkészült hetek terve újra; a későbbiek úgyis az új időszakkal készülnek."""
        for w in (monday(), add_days(monday(), 7)):
            if date_from <= add_days(w, 6) and date_to >= w and (w == monday() or self.week(w)):
                self.generate_week(w)

    def reschedule(self) -> list[dict]:
        """A héten kimaradt edzések áttétele a hátralévő napokra. Csak kérésre fut."""
        ds = self.week(monday())
        if len(ds) != 7 or self.snapshot().unwell():
            return []
        br = self.breaks()
        free = [n for n in js((self.snapshot().profile or {}).get("available_days"), []) or list(range(1, 8)) if life.day_factor(add_days(monday(), n - 1), br)[0] != "OFF"]
        r = plan.reschedule({"days": [self._core_day(d) for d in ds], "today": today(), "done": [d["date"] for d in ds if d["status"] == "done"], "available_days": free})
        new = {d["date"]: d for d in r["days"]}
        for m in r["moved"]:
            for d, status in ((new[m["to"]], "moved"), ({"date": m["from"], "type": "REST"}, "missed")):
                self.set_plan_day(d["date"], d["type"], d.get("template_id"), d.get("run_plan"), edited=False)
                self.db.put("plan_days", {"id": uid("plan_day", d["date"]), "status": status})
        return r["moved"]

    def questions(self) -> list[dict]:
        s = self.snapshot()
        if not s.goal:
            return []
        moves = [local_date(r["start_time"]) for r in s.runs + s.walks + s.others] + [x["date"] for x in s.sessions if x["id"] in s.sets]
        return life.questions({"today": today(), "freq": self.setting("s:plan_freq", "month"), "answered": [r["key"][2:] for r in self.db.rows("settings") if (r["key"] or "").startswith("q:")], "last": max(moves, default=None), "breaks": self.breaks(),
                               "plan": [{"date": d["date"], "type": d["type"], "done": d["status"] in ("done", "missed")} for d in self.db.rows("plan_days", "date") if add_days(today(), -7) <= d["date"] <= add_days(today(), 14)], "since": min(moves + [g["valid_from"] for g in self.db.rows("goals") if g["valid_from"]], default=None)})

    def answer(self, key: str, value: str) -> str | None:
        """Válasz egy kérdésre; visszaadja, mi történt. A terv csak igenre változik."""
        kind, _, date = key.partition(":")
        self.set_setting(f"q:{key}", value)
        if kind == "away" and value in ("ill", "break"):
            self.add_break(today(), add_days(today(), int(conf.v("return_days")) - 1), "RETURN", "betegség után" if value == "ill" else "szünet után")
            return "Rendben, fokozatosan térünk vissza."
        if kind == "missed" and value == "yes":
            return "Átrendeztem a hetet." if self.reschedule() else "Erre a hétre már nem fér be jól, így inkább kihagyjuk."
        if kind == "holiday" and value in ("OFF", "LIGHT"):
            self.add_break(date, date, value, life.holiday(date) or "ünnep")
            return "Átírtam a tervet az ünnepre."
        return "Rendben, marad minden a terv szerint."

    def _templates(self) -> dict:
        """A felosztásokban szereplő kódok sablonjai: beépített kód vagy a saját sablon neve."""
        by = {t["name"]: t["id"] for t in self.db.rows("workout_templates")}
        codes = [c.strip() for x in conf.items("strength_splits") for c in x["codes"].split(",") if c.strip()]
        return {c: by.get(c) or uid("template", c) for c in codes if c in by or self.db.get("workout_templates", uid("template", c))}

    def set_plan_day(self, date, type_, template_id=None, run_plan=None, edited=True) -> None:
        self.db.put("plan_days", {"id": uid("plan_day", date), "date": date, "type": type_, "template_id": template_id if type_ != "REST" else None, "run_plan": dumps(run_plan) if type_ == "RUN" and run_plan else None, "status": "", "edited": int(edited)})

    def edit_plan_day(self, date, type_, template_id=None, run_plan=None) -> None:
        """Kézi módosítás a naptárban; az elvégzett nap kész marad."""
        d = next(iter(self.db.rows("plan_days", date=date)), {})
        self.set_plan_day(date, type_, template_id, run_plan)
        if d.get("status") == "done" and type_ == d["type"]:
            self.db.put("plan_days", {"id": uid("plan_day", date), "status": "done"})

    def tidy_plan(self) -> int:
        """Egyszeri javítás az 1.2.2-höz: az Excel-terv tempó nélküli napjai a terv saját tempóját kapják a becsült helyett, és érthetőbb a beolvasott edzések neve."""
        if self.setting("s:tidy") or not self.snapshot().goal:
            return 0
        n = 0
        for t in self.db.rows("workout_templates", note="Excel-tervből"):
            m = re.fullmatch(r"(.+) edzés \(terv(?:, (\d+) sorozat)?\)", t["name"])
            if m:
                self.db.put("workout_templates", {"id": t["id"], "name": plan_name(m[1], int(m[2] or 0))})
                n += 1
        runs = [(d, js(d["run_plan"]) or {}) for d in self.db.rows("plan_days", "date") if d["type"] == "RUN"]
        zones = profile.pace_zones(self.snapshot().est_5k())
        for d, r in runs:
            k = r.get("kind")
            if d["date"] >= today() and d["status"] != "done" and d["edited"] and r.get("note") and k and k != "INTERVAL" and not planfile.pace_in(r["note"]):
                near = [p for x, y in runs if y.get("kind") == k and abs(days_between(x["date"], d["date"])) <= 10 and (p := planfile.pace_in(y.get("note") or ""))]
                new = planfile.usual(near) or zones[conf.run_type(k)["pace"]]
                if new != r.get("pace"):
                    self.db.put("plan_days", {"id": d["id"], "run_plan": dumps({**r, "pace": new})})
                    n += 1
        self.set_setting("s:tidy", 1)
        return n

    def template_days(self) -> dict:
        """Melyik edzéssablon melyik napokon van a tervben, ettől a héttől: {sablon: [dátum]}"""
        out = {}
        for d in self.db.rows("plan_days", "date"):
            if d["date"] >= monday() and d["type"] != "REST" and d["template_id"]:
                out.setdefault(d["template_id"], []).append(d["date"])
        return out

    def import_plan(self, p: dict) -> None:
        """Beolvasott terv mentése. Ugyanaz a fájl újra beolvasva frissít, nem kettőz; az elvégzett napok maradnak."""
        s, t, tpl = self.snapshot(), today(), {}
        names = [{"id": e["id"], "name": e["name"], "name_en": e["name_en"]} for e in self.db.rows("exercises")]
        known = {e["id"]: e for e in self.db.rows("exercises")}
        work = {w["code"]: w["items"] for w in p["workouts"]}

        def template(code, most):
            items = work.get(code)
            if not items:
                return self._templates().get(code) if code else None
            if not most or most >= max(x["sets"] for x in items):
                most = 0
            if (code, most) in tpl:
                return tpl[code, most]
            tid = tpl[code, most] = uid("planfile", f"workout:{code}:{most}")
            self.db.put("workout_templates", {"id": tid, "name": plan_name(code, most), "note": "Excel-tervből"})
            for old in self.db.rows("template_items", template_id=tid):
                self.db.delete("template_items", old["id"])
            for n, x in enumerate(items):
                eid = planfile.match_exercise({"name": x["name"], "exercises": names})
                if not eid:
                    eid = uid("planfile", "exercise:" + planfile.fold(x["name"]))
                    known[eid] = self.db.put("exercises", {"id": eid, "slug": None, "name": x["name"], "name_en": "", "primary_muscles": "[]", "secondary_muscles": "[]", "equipment": "[]", "pattern": "isolation", "difficulty": 1, "measure_type": "time" if x["timed"] else "reps", "unilateral": 0, "instructions": "[]", "common_mistakes": "[]", "anim": "", "is_custom": 1})
                self.db.put("template_items", {"id": uid("planfile", f"item:{tid}:{n}"), "template_id": tid, "exercise_id": eid, "position": n, "sets": min(x["sets"], most) if most else x["sets"], "rep_min": x["rep_min"], "rep_max": x["rep_max"], "rir": 2, "rest_s": 90 if known[eid]["pattern"] in ("core", "isolation") else 120, "superset_group": None, "note": x["note"]})
            return tid

        have = {x["date"]: x for x in self.db.rows("plan_days")}
        for d in p["days"]:
            if not planfile.usable(d, t) or have.get(d["date"], {}).get("status") == "done":
                continue
            rp = None
            if d["run"]:
                r = d["run"]
                rp = planfile.run_plan(r, plan.build_run(r["kind"], r["km"] or 5.0, profile.pace_zones(s.est_5k()), s.bounds), d["text"])
            self.set_plan_day(d["date"], d["type"], template(d["workout"], d["max_sets"]) if d["type"] == "WORKOUT" or d["workout"] else None, rp)
            if d["done"]:
                self.db.put("plan_days", {"id": uid("plan_day", d["date"]), "status": "done"})

        # az ismert kód hozzávalókra bontva kerül be, a tervben írt kalóriára igazítva; az ismeretlen egy adagként
        foods, meals = {f["id"]: f for f in self.db.rows("foods")}, {m["code"].lower(): m for m in p["meals"]}
        own = {m["code"].lower(): m["id"] for m in self.db.rows("meal_templates")}

        def portion(m):
            its = [i for i in self.db.rows("meal_template_items", meal_template_id=own[m["code"].lower()]) if i["food_id"] in foods] if m["code"].lower() in own else []
            k = sum(foods[i["food_id"]]["kcal_100g"] * i["grams"] / 100 for i in its)
            if k and abs(k / m["kcal"] - 1) <= 0.2:
                return [(i["food_id"], float(round(i["grams"] * m["kcal"] / k))) for i in its]
            fid = uid("planfile", f"food:{m['code']}:{m['name']}")
            self.db.put("foods", {"id": fid, "name": f"{m['code']} – {m['name']}", "category": "saját terv", "kcal_100g": m["kcal"], "protein_100g": m["protein"], "carbs_100g": 0.0, "fat_100g": 0.0, "fiber_100g": 0.0, "salt_100g": 0.0, "source": "USER", "default_portion_g": 100.0, "portion_label": "100 g = 1 adag", "favorite": 0, "allowed": 1})
            return [(fid, 100.0)]
        cache = {}
        for d in p["days"]:
            if d["date"] >= t and d["meals"]:
                for old in self.db.rows("planned_meals", date=d["date"]):
                    self.db.delete("planned_meals", old["id"])
                for x in d["meals"]:
                    c = x["code"].lower()
                    cache[c] = cache.get(c) or portion(meals[c])
                    for fid, g in cache[c]:
                        self.db.put("planned_meals", {"date": d["date"], "slot": x["slot"], "food_id": fid, "grams": g})
            # amit az óra vagy kézzel már felvettünk, azt a táblázat nem írja felül
            now = next(iter(self.db.rows("daily", date=d["date"])), {})
            new = {k: v for k, v in (("steps", d["steps"]), ("weight_kg", d["weight"]), ("bloat_1_5", d["bloat"]), ("note", d["note"] or None)) if v is not None and not now.get(k)}
            if new and d["date"] <= t:
                self.edit_daily(d["date"], **new)

    # --- jelentések és tanács ---
    def period_report(self, scope: str, end: str) -> dict | None:
        s = self.snapshot()
        if not s.goal:
            return None
        n = int(conf.v("week_days" if scope == "WEEK" else "month_days"))
        rep = coach.period_report({"date": end, "days": n, "runs": [{"date": local_date(r["start_time"]), "type": s.actual(r), "distance_m": r["distance_m"], "duration_s": r["duration_s"], "zones_s": s.metrics(r).get("zones_s"), "z2_pace": s.metrics(r).get("z2_pace")} for r in s.runs_asc],
                                   "walks": [{"date": local_date(r["start_time"]), "distance_m": r["distance_m"], "duration_s": r["duration_s"]} for r in s.walks[::-1]], "plan": [{"date": d["date"], "type": d["type"], "done": d["status"] == "done"} for d in self.db.rows("plan_days", "date")],
                                   "workouts": s.workout_days(), "loads": s.loads(), "daily": s.daily, "food": [f for f in self.food_days(add_days(end, 1 - n)) if f["date"] <= end],
                                   "goal": {k: s.goal[k] for k in ("primary_goal", "kcal_train", "kcal_rest", "protein_g")}})
        self.db.put("coach_reports", {"id": uid("report", f"{scope}:{end}"), "date": end, "scope": scope, "ref_id": None, "metrics": dumps(rep["metrics"]), "findings": dumps(rep)})
        return rep

    def advice(self) -> list[dict]:
        s, t = self.snapshot(), today()
        log = [x for x in self.db.rows("advice_log") if x["date"] >= add_days(t, -int(conf.v("repeat_days")))]
        runs = [{"id": r["id"], "date": local_date(r["start_time"]), "type": s.actual(r), "distance_m": r["distance_m"], **{k: s.metrics(r).get(k) for k in ("avg_cadence", "avg_hr", "z2_pace")}} for r in s.runs_asc]
        fs = coach.daily_advice({"today": t, "runs": runs, "workouts": s.workout_days(), "daily": s.daily, "loads": s.loads(), "log": log, "goal": (s.goal or {}).get("primary_goal", ""), "protein_target": (s.goal or {}).get("protein_g"),
                                 "food": self.food_days(add_days(t, -3)), "plan": next(({"type": d["type"], "run_plan": js(d["run_plan"])} for d in self.db.rows("plan_days", date=t)), None)})
        for f in fs:
            if f["section"] != "missing" and not any(x["date"] == t and x["rule_id"] == f["rule"] for x in log):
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
        return [{"date": d, **{k: v for k, v in nutrition.total(i).items() if k in ("kcal", "protein", "carbs", "fat", "fiber", "salt")}} for d, i in sorted(by.items())]

    def food_report(self, date: str) -> list[dict]:
        s, look = self.snapshot(), self.food_lookup()
        by = {}
        for x in self.db.rows("food_logs", date=date):
            if i := look(x):
                by.setdefault(x["slot"], []).append(i)
        known = {c for c, _ in slots()}
        ss = [{"code": x["code"], "name": x["name"], "main": bool(x["main"])} for x in conf.items("meal_slots")] + [{"code": c, "name": "egyéb", "main": False} for c in by if c not in known]
        for x in ss:
            t = nutrition.total(by.get(x["code"], []))
            x.update(kcal=t["kcal"], protein=t["protein"], n=len(by.get(x["code"], [])))
        g = s.goal or {}
        burn = sum(r["kcal"] or 0 for r in s.runs + s.walks + s.others if local_date(r["start_time"]) == date)
        return coach.food_report({"date": date, "slots": ss, "totals": nutrition.total([i for v in by.values() for i in v]), "kcal_target": self.kcal_target(date, g) if g else None, "protein_target": g.get("protein_g"), "burn": burn or None, "goal": g.get("primary_goal", "")})

    def food_week(self, date: str) -> list[dict]:
        s = self.snapshot()
        g = s.goal or {}
        days = [f for f in self.food_days(add_days(date, -6)) if f["date"] <= date and f["kcal"] > 0]
        return coach.food_week({"date": date, "days": days, "kcal_target": mean([self.kcal_target(f["date"], g) for f in days]) if g and days else None, "protein_target": g.get("protein_g"), "weights": s.daily, "goal": g.get("primary_goal", "")})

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

    def day_ideas(self, seed: int) -> dict:
        """Egy teljes nap ötletei a mai célhoz; semmit nem ment."""
        g = self.snapshot().goal
        return life.day_ideas({"foods": self.db.rows("foods"), "kcal": float(self.kcal_target(today(), g)), "protein": float((g or {}).get("protein_g") or 130), "seed": seed})

    def meal_idea(self, slot: str, seed: int, exclude=()) -> dict | None:
        g = self.snapshot().goal
        return life.meal_idea({"foods": self.db.rows("foods"), "slot": slot, "kcal": life.slot_kcal(slot, float(self.kcal_target(today(), g))), "seed": seed, "exclude": list(exclude)})

    def log_idea(self, meal: dict, date: str) -> None:
        for x in meal["items"]:
            self.db.put("food_logs", {"date": date, "slot": meal["slot"], "food_id": x["food_id"], "grams": x["grams"]})

    def shopping(self, start: str, days=7) -> list[dict]:
        foods = {f["id"]: f for f in self.db.rows("foods")}
        return nutrition.shopping([{"food": foods[m["food_id"]], "grams": m["grams"]} for m in self.db.rows("planned_meals") if start <= m["date"] <= add_days(start, days - 1) and m["food_id"] in foods])
