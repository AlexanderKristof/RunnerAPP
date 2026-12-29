import copy
import json
import os
import secrets
import time

from .paths import data_dir

DEFAULTS = {"host": "0.0.0.0", "port": 5000, "token": "", "autostart": False, "theme": "dark", "update_check": True,
            "scheme": "blue_purple", "look": 1, "keep_days": 30, "backup_dir": "", "backup_done": "", "place": None, "notify": True, "synced": "", "window": None, "told": {}, "gate": False, "gate_port": 5001, "gate_key": "", "gate_parts": [], "brain": False, "wake": False, "brain_model": "", "open": ["Személyes adatok", "Cél"]}


def config_path():
    return data_dir() / "config.json"


def load() -> dict:
    p = config_path()
    cfg = copy.deepcopy(DEFAULTS)
    if p.exists():
        try:
            old = json.loads(_retry(lambda: p.read_text("utf-8")))
            cfg.update({k: v for k, v in old.items() if k in DEFAULTS})
            if "look" not in old:  # az 1.1.0 új kinézete alapból sötét; utána a saját választás marad
                cfg["theme"] = "dark"
        except (ValueError, AttributeError):  # sérült fájl: félretesszük, és alapbeállításokkal indulunk
            _retry(lambda: os.replace(p, p.with_suffix(".hibas")))
    if not cfg["token"]:
        cfg["token"] = secrets.token_urlsafe(24)
        save(cfg)
    return cfg


def _retry(f, seconds=5.0):
    """Windowson a víruskereső vagy a felhőmentés pár pillanatra zárolhatja a fájlt: ilyenkor újrapróbáljuk."""
    end = time.monotonic() + seconds
    while True:
        try:
            return f()
        except PermissionError:
            if time.monotonic() > end:
                raise
            time.sleep(0.1)


def save(cfg: dict) -> None:
    p = config_path()
    tmp = p.with_suffix(f".{os.getpid()}.tmp")
    fd = _retry(lambda: os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600))
    with os.fdopen(fd, "w", encoding="utf-8") as f:
        json.dump(cfg, f, ensure_ascii=False, indent=2)
    try:
        _retry(lambda: os.replace(tmp, p))
    except OSError:
        tmp.unlink(missing_ok=True)
        raise
