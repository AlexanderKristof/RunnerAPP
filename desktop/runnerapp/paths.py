"""Fájlhelyek fejlesztői futtatáshoz és PyInstaller-csomaghoz."""
import os
import pathlib
import sys


def shared_dir() -> pathlib.Path:
    bundled = getattr(sys, "_MEIPASS", None)
    return pathlib.Path(bundled) / "shared" if bundled else pathlib.Path(__file__).resolve().parents[2] / "shared"


def data_dir() -> pathlib.Path:
    """Adatbázis és config.json helye (Windowson %APPDATA%\\RunnerAPP)."""
    root = os.environ.get("RUNNERAPP_DATA")
    if not root:
        root = pathlib.Path(os.environ.get("APPDATA") or pathlib.Path.home() / ".local/share") / "RunnerAPP"
    p = pathlib.Path(root)
    p.mkdir(parents=True, exist_ok=True)
    return p
