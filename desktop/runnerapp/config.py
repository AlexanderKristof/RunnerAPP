import json
import os
import secrets
import time

from .paths import data_dir

DEFAULTS = {"host": "0.0.0.0", "port": 5000, "token": "", "autostart": False, "theme": "auto", "update_check": True}


def config_path():
    return data_dir() / "config.json"


def load() -> dict:
    p = config_path()
    cfg = dict(DEFAULTS)
    if p.exists():
        try:
            cfg.update({k: v for k, v in json.loads(_retry(lambda: p.read_text("utf-8"))).items() if k in DEFAULTS})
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
