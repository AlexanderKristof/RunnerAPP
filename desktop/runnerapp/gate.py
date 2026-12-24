"""Csak olvasható kapu egy külső AI-asszisztensnek (pl. Muse): MCP a /mcp címen, sima JSON az /api/<rész> címen.

Alapból ki van kapcsolva, és csak ezen a gépen hallgat; az internet felé a Tailscale Funnel nyitja meg. A szinkrontól független:
saját portja és saját kulcsa van, az adatbázist írásvédetten nyitja meg, és csak a kipipált részeket adja ki. GPS-útvonal, megjegyzés,
sérülés és személyes adat nem kerül bele.
"""
import datetime as dt
import hmac
import json
import os
import secrets
import shutil
import subprocess
import sys

import sqlalchemy as sa
from flask import Flask, jsonify, request

from . import views
from .db import Database
from .core import sleep
from .core.util import add_days, clock, pace
from .server import ServerThread
from .store import Snapshot, Store, js, local_date, parse_time, today
from .update import VERSION

PROTOCOLS = ("2025-11-25", "2025-06-18", "2025-03-26")
MAX_DAYS = 365


class _Reader:
    """Írásvédett kapcsolat: ezen át akkor sem lehet módosítani, ha a program többi része hibázna."""

    def __init__(self, db):
        self.t, self.schema = db.t, db.schema
        self.engine = sa.create_engine(db.engine.url, connect_args={"check_same_thread": False, "timeout": 30})
        sa.event.listen(self.engine, "connect", lambda c, _: c.execute("PRAGMA query_only=ON"))

    rows, get, _public = Database.rows, Database.get, staticmethod(Database._public)


class _ReadStore(Store):
    def __init__(self, db):  # a beállításokat a fő Store már betöltötte
        self.db = db


def _r(x, n=0):
    return None if x is None else round(x, n) if n else round(x)


def _runs(st, since):
    s = Snapshot(st.db)
    splits = {}
    for x in st.db.rows("run_splits", "km"):
        splits.setdefault(x["run_id"], []).append({"km": x["km"], "distance_m": _r(x["distance_m"]), "duration_s": _r(x["duration_s"]), "avg_hr": _r(x["avg_hr"])})
    return [{"date": local_date(r["start_time"]), "start": f"{parse_time(r['start_time']):%H:%M}", "type": views.type_name(r["run_type"]), "distance_km": _r((r["distance_m"] or 0) / 1000, 2), "duration": clock(r["duration_s"] or 0),
             "pace_per_km": pace(r["duration_s"] / r["distance_m"] * 1000) if r["distance_m"] and r["duration_s"] else None, "avg_hr": _r(r["avg_hr"]), "max_hr": _r(r["max_hr"]), "avg_cadence": _r(r["avg_cadence"]),
             "elevation_gain_m": _r(r["elevation_gain_m"]), "max_speed_kmh": s.metrics(r).get("top_kmh"), "kcal": _r(r["kcal"]), "splits": splits.get(r["id"], [])}
            for r in sorted(s.runs + s.walks + s.others, key=lambda r: r["start_time"], reverse=True) if local_date(r["start_time"]) >= since]


def _training(st, since):
    s, names, until = Snapshot(st.db), {t["id"]: t["name"] for t in st.db.rows("workout_templates")}, add_days(today(), 14)
    plan = []
    for d in st.db.rows("plan_days", "date"):
        if since <= d["date"] <= until:
            title, detail, _ = views.plan_text(d, names)
            plan.append({"date": d["date"], "title": title, "detail": detail, "status": d["status"]})
    done = []
    for w in s.sessions:
        if w["date"] >= since and w["id"] in s.sets:
            ex = {}
            for x in s.sets[w["id"]]:
                ex.setdefault((s.exercises.get(x["exercise_id"]) or {"name": "Törölt gyakorlat"})["name"], []).append({k: x[k] for k in ("reps", "weight_kg", "duration_s", "distance_m", "rir") if x[k] is not None})
            done.append({"date": w["date"], "workout": names.get(w["template_id"], "Edzés"), "exercises": [{"name": k, "sets": v} for k, v in ex.items()]})
    return {"plan": plan, "workouts": done}


def _sleep(st, since):
    out = []
    for d in st.db.rows("daily", "-date"):
        if d["date"] >= since and (d["sleep_min"] or d["steps"] or d["resting_hr"]):
            n = sleep.night({"sleep_min": d["sleep_min"], "sleep": js(d["sleep"])})
            out.append({"date": d["date"], "steps": d["steps"], "resting_hr": _r(d["resting_hr"]), "sleep_min": d["sleep_min"], "bedtime": n["start"], "wake_time": n["end"],
                        **{f"{k}_min": n[k] for k in ("awake", "rem", "light", "deep")}, "sleep_score": n["score"]})
    return out


def _weight(st, since):
    return [{"date": d["date"], "weight_kg": d["weight_kg"]} for d in st.db.rows("daily", "-date") if d["date"] >= since and d["weight_kg"]]


def _food(st, since):
    g = Snapshot(st.db).goal or {}
    return {"targets": {k: g.get(k) for k in ("kcal_train", "kcal_rest", "protein_g", "carbs_g", "fat_g")}, "days": [{k: v if k == "date" else _r(v) for k, v in d.items()} for d in st.food_days(since) if d["date"] <= today()]}


# kód: (felirat a beállításokban, leírás az asszisztensnek, függvény)
SECTIONS = {
    "runs": ("Futások és séták", "Futások és séták: táv, idő, tempó, pulzus, részidők. Útvonal nincs benne.", _runs),
    "training": ("Edzésterv és edzések", "Az edzésterv napjai (a következő két hét is) és az elvégzett edzések gyakorlatai, sorozatai.", _training),
    "sleep": ("Alvás, lépés, pulzus", "Naponta: alvás hossza, szakaszai és a RunnerAPP saját alváspontja, lépések, nyugalmi pulzus.", _sleep),
    "weight": ("Testsúly", "A mért testsúly napok szerint, kg-ban.", _weight),
    "food": ("Étrend", "Napi kalória és tápanyagok a naplóból, valamint a napi célok.", _food),
}


def new_key() -> str:
    return secrets.token_urlsafe(32)


def _tools(cfg):
    return [{"name": f"get_{k}", "title": SECTIONS[k][0], "description": SECTIONS[k][1],
             "inputSchema": {"type": "object", "properties": {"days": {"type": "integer", "minimum": 1, "maximum": MAX_DAYS, "default": 30, "description": "Ennyi napra visszamenőleg"}}, "additionalProperties": False},
             "annotations": {"readOnlyHint": True, "destructiveHint": False, "openWorldHint": False}} for k in SECTIONS if k in cfg["gate_parts"]]


def create_gate(db, cfg, seen=lambda: None) -> Flask:
    """cfg az élő beállítás: a kikapcsolás, a pipák és az új kulcs azonnal érvényes."""
    app, st = Flask(__name__, static_folder=None), _ReadStore(_Reader(db))
    app.config["MAX_CONTENT_LENGTH"] = 64 * 1024
    app.json.ensure_ascii = False

    def data(part, days):
        if isinstance(days, bool) or not isinstance(days, int) or not 1 <= days <= MAX_DAYS:
            raise ValueError(f"a days 1 és {MAX_DAYS} közötti egész szám lehet")
        return {"today": today(), "days": days, "data": SECTIONS[part][2](st, add_days(today(), 1 - days))}

    @app.before_request
    def auth():
        # minden kérés kulcsot kér, ezért egy idegen weboldal sem tud a böngészőn át olvasni (DNS rebinding)
        kind, _, sent = request.headers.get("Authorization", "").partition(" ")
        sent = sent.strip() if kind.lower() == "bearer" else request.headers.get("X-Api-Key", "")
        if not cfg["gate"] or not cfg["gate_key"] or not hmac.compare_digest(sent.encode(), cfg["gate_key"].encode()):
            return jsonify(error="hiányzó vagy hibás kulcs"), 401, {"WWW-Authenticate": "Bearer"}
        seen()

    @app.after_request
    def private(r):
        r.headers["Cache-Control"] = "no-store"
        return r

    @app.get("/api")
    def index():
        return jsonify(sections=[{"path": f"/api/{k}?days=30", "description": SECTIONS[k][1]} for k in SECTIONS if k in cfg["gate_parts"]])

    @app.get("/api/<part>")
    def section(part):
        if part not in SECTIONS or part not in cfg["gate_parts"]:
            return jsonify(error="nincs ilyen vagy nincs engedélyezve"), 404
        try:
            return jsonify(data(part, int(request.args.get("days", 30))))
        except ValueError as e:
            return jsonify(error=str(e)), 400

    @app.post("/mcp")
    def mcp():
        m = request.get_json(silent=True)
        fail = lambda code, text, http=200: (jsonify(jsonrpc="2.0", id=m.get("id") if isinstance(m, dict) else None, error={"code": code, "message": text}), http)
        if not isinstance(m, dict) or not isinstance(m.get("method"), str) or not isinstance(m.get("params", {}), dict):
            return fail(-32600, "hibás kérés", 400)
        if "id" not in m:
            return "", 202
        method, p = m["method"], m.get("params", {})
        if method == "initialize":
            v = p.get("protocolVersion")
            out = {"protocolVersion": v if v in PROTOCOLS else PROTOCOLS[0], "capabilities": {"tools": {}}, "serverInfo": {"name": "RunnerAPP", "version": VERSION},
                   "instructions": "Egy ember saját futás-, edzés-, alvás- és étrendnaplója, csak olvasható. Magyarul válaszolj. Hiányzó adatot ne találj ki."}
        elif method == "ping":
            out = {}
        elif method == "tools/list":
            out = {"tools": _tools(cfg)}
        elif method == "tools/call":
            part, a = str(p.get("name", "")).removeprefix("get_"), p.get("arguments") or {}
            if p.get("name") != f"get_{part}" or part not in SECTIONS or part not in cfg["gate_parts"]:
                return fail(-32602, "nincs ilyen eszköz")
            try:
                text, bad = json.dumps(data(part, a.get("days", 30) if isinstance(a, dict) else None), ensure_ascii=False), False
            except ValueError as e:
                text, bad = str(e), True
            out = {"content": [{"type": "text", "text": text}], "isError": bad}
        else:
            return fail(-32601, "ismeretlen kérés")
        return jsonify(jsonrpc="2.0", id=m["id"], result=out)

    return app


class Gate:
    """A kapu indítása. Kikapcsolva minden kérést elutasít, a következő indításkor pedig már a portot sem nyitja meg."""

    def __init__(self, db, cfg):
        self.db, self.cfg, self.srv, self.error, self.last = db, cfg, None, "", None

    def start(self):
        if self.srv or not self.cfg["gate"]:
            return
        try:
            self.srv = ServerThread(create_gate(self.db, self.cfg, lambda: setattr(self, "last", dt.datetime.now())), "127.0.0.1", self.cfg["gate_port"])
            self.srv.start()
            self.error = ""
        except OSError as e:
            self.srv, self.error = None, f"A kapu nem indult el, a(z) {self.cfg['gate_port']}-es port foglalt vagy tiltott ({e.strerror or e})."

    def stop(self):
        if self.srv:
            self.srv.stop()


# --- Tailscale ---
def tailscale() -> str | None:
    p = os.path.join(os.environ.get("ProgramFiles", r"C:\Program Files"), "Tailscale", "tailscale.exe")
    return shutil.which("tailscale") or (p if os.path.exists(p) else None)


def _ask(*args) -> dict:
    exe = tailscale()
    if not exe:
        return {}
    try:
        r = subprocess.run([exe, *args], capture_output=True, timeout=8, creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
        x = json.loads(r.stdout or b"{}")
        return x if isinstance(x, dict) else {}
    except (OSError, ValueError, subprocess.SubprocessError):
        return {}


def judge(status: dict, funnel: dict, port: int, sync_port: int) -> dict:
    """{url, open: a Funnel a kapura mutat, leak: a Funnel az írható szinkront tenné ki}"""
    name = ((status.get("Self") or {}).get("DNSName") or "").rstrip(".")
    out = {"url": f"https://{name}/mcp" if name else None, "open": False, "leak": False}
    for host, on in (funnel.get("AllowFunnel") or {}).items():
        for h in (((funnel.get("Web") or {}).get(host) or {}).get("Handlers") or {}).values():
            to = (h.get("Proxy") or "").rstrip("/").rpartition(":")[2]
            if on and to == str(sync_port):
                out["leak"] = True
            elif on and to == str(port):
                out.update(open=True, url=f"https://{host.removesuffix(':443')}/mcp")
    return out


def look(port: int, sync_port: int) -> dict:
    return {"installed": tailscale() is not None, **judge(_ask("status", "--json"), _ask("funnel", "status", "--json"), port, sync_port)}


def open_funnel(port: int) -> bool:
    """Rendszergazdai ablakban futtatja, és nyitva hagyja: az első alkalommal a Tailscale ott ad egy jóváhagyó linket."""
    exe = tailscale()
    if sys.platform != "win32" or not exe:
        return False
    import ctypes
    return ctypes.windll.shell32.ShellExecuteW(None, "runas", os.path.join(os.environ["SystemRoot"], "System32", "cmd.exe"), f'/k ""{exe}" funnel --bg {port}"', None, 1) > 32


def guide(url: str | None) -> str:
    """Bemásolható kérés az asszisztensnek; a kulcs szándékosan nincs benne."""
    u = url or "https://(a géped neve).ts.net/mcp"
    return (f"Készíts egy saját csatlakozót (custom connector) a RunnerAPP nevű edzésnaplómhoz. MCP-szerver, Streamable HTTP, a címe: {u}. "
            f"Hitelesítés: API-kulcs az Authorization fejlécben, „Bearer <kulcs>” alakban. A kulcsot a biztonságos mezőben kérd be, ne a csevegésben. "
            f"Ha MCP nem megy, sima JSON is elérhető ugyanazzal a kulccsal: {u.removesuffix('/mcp')}/api. A kapcsolat csak olvasható. Ha kész, listázd az eszközöket, és próbáld ki az egyiket.")
