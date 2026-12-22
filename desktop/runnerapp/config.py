import json
import os
import secrets

from .paths import data_dir

DEFAULTS = {"host": "0.0.0.0", "port": 5000, "token": "", "autostart": False, "ai_key": "", "ai_model": "claude-opus-5-6", "theme": "auto"}


def config_path():
    return data_dir() / "config.json"


def load() -> dict:
    p = config_path()
    cfg = dict(DEFAULTS)
    if p.exists():
        cfg.update(json.loads(p.read_text("utf-8")))
    if not cfg["token"]:
        cfg["token"] = secrets.token_urlsafe(24)
        save(cfg)
    return cfg


def save(cfg: dict) -> None:
    p = config_path()
    tmp = p.with_suffix(".tmp")
    fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    with os.fdopen(fd, "w", encoding="utf-8") as f:
        json.dump(cfg, f, ensure_ascii=False, indent=2)
    os.replace(tmp, p)
