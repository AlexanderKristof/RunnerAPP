"""Beépített Flask szinkronszerver: GET /api/health, POST /api/sync."""
import hmac
import socket
import threading

from flask import Flask, jsonify, request, send_from_directory

from .db import Database, now_iso

MAX_ROWS = 500


def addresses() -> list[str]:
    """A gép IPv4-címei, a Tailscale-cím (100.64.0.0/10) elöl."""
    out = set()
    try:
        out = {a[4][0] for a in socket.getaddrinfo(socket.gethostname(), None, socket.AF_INET)}
    except OSError:
        pass
    ts = lambda a: a.startswith("100.") and 64 <= int(a.split(".")[1]) <= 127
    return sorted((a for a in out if not a.startswith(("127.", "169.254."))), key=lambda a: (not ts(a), a))


def create_app(db: Database, token: str, web_dir=None, port: int = 0, brain=None) -> Flask:
    app = Flask(__name__, static_folder=None)
    app.config["MAX_CONTENT_LENGTH"] = 64 * 1024 * 1024

    @app.before_request
    def auth():
        if request.path.startswith("/api"):
            sent = request.headers.get("Authorization", "")
            if not token or not hmac.compare_digest(sent.encode(), f"Bearer {token}".encode()):
                return jsonify(error="hiányzó vagy hibás token"), 401

    @app.get("/api/health")
    def health():
        return jsonify(status="ok", server_time=now_iso(), schema_version=1)

    @app.post("/api/sync")
    def sync():
        body = request.get_json(silent=True)
        if not isinstance(body, dict) or not isinstance(body.get("changes", {}), dict):
            return jsonify(error="hibás kérés"), 400
        changes = body.get("changes", {})
        if any(not isinstance(v, list) for v in changes.values()):
            return jsonify(error="hibás kérés"), 400
        if sum(map(len, changes.values())) > MAX_ROWS:
            return jsonify(error=f"legfeljebb {MAX_ROWS} sor küldhető egyszerre"), 413
        try:
            out = db.sync(body.get("since") or "", changes, MAX_ROWS)
            if port:  # a telefon mindig a friss címlistát jegyzi meg, így elég egyszer párosítani
                out["urls"] = [f"http://{a}:{port}" for a in addresses()]
            return jsonify(out)
        except (ValueError, TypeError) as e:
            return jsonify(error=str(e)), 400

    if brain:  # az asszisztens helyi modellje; a kérdés és a válasz nem naplózódik
        from .brain import Busy

        @app.post("/api/ask")
        def ask():
            b = request.get_json(silent=True)
            b = b if isinstance(b, dict) else {}
            text, prev = b.get("text"), b.get("prev", "")
            if not isinstance(text, str) or not text.strip() or not isinstance(prev, str) or len(text) > 600 or len(prev) > 4000:
                return jsonify(error="hibás kérés"), 400
            try:
                return jsonify(brain.ask(text.strip(), b.get("more") is True, prev))
            except Busy as e:
                return jsonify(error=str(e)), 503

    if web_dir:  # csak statikus sablonok (Leaflet/ECharts); adat nem érhető el rajta
        @app.get("/ui/<path:name>")
        def ui(name):
            return send_from_directory(web_dir, name)

    return app


class ServerThread(threading.Thread):
    def __init__(self, app: Flask, host: str, port: int):
        super().__init__(daemon=True, name="sync-server")
        from waitress import create_server
        self.srv = create_server(app, host=host, port=port, threads=6)

    def run(self):
        self.srv.run()

    def stop(self):
        self.srv.close()


def main():
    """Csak a szerver, ablak nélkül: python -m runnerapp.server"""
    from . import config
    from .paths import data_dir
    cfg = config.load()
    db = Database(f"sqlite:///{data_dir() / 'runnerapp.db'}")
    print(f"Szinkronszerver: http://{cfg['host']}:{cfg['port']}  |  a token itt van: {config.config_path()}")
    ServerThread(create_app(db, cfg["token"], port=cfg["port"]), cfg["host"], cfg["port"]).run()


if __name__ == "__main__":
    main()
