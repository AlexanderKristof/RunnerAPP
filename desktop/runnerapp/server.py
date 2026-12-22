"""Beépített Flask szinkronszerver: GET /api/health, POST /api/sync."""
import hmac
import threading

from flask import Flask, jsonify, request, send_from_directory

from .db import Database, now_iso

MAX_ROWS = 500


def create_app(db: Database, token: str, web_dir=None) -> Flask:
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
            return jsonify(db.sync(body.get("since") or "", changes, MAX_ROWS))
        except (ValueError, TypeError) as e:
            return jsonify(error=str(e)), 400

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
    ServerThread(create_app(db, cfg["token"]), cfg["host"], cfg["port"]).run()


if __name__ == "__main__":
    main()
