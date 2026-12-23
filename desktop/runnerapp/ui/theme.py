"""Színvilág: a közös shared/coach/themes.json színei a Qt-felületnek és a webes nézeteknek."""
import json

from PySide6.QtGui import QColor
from qfluentwidgets import PrimaryPushButton, isDarkTheme, setCustomStyleSheet

from ..paths import shared_dir

PRESETS = json.loads((shared_dir() / "coach" / "themes.json").read_text("utf-8"))
_now = PRESETS[0]


def names():
    return [(p["code"], p["name"]) for p in PRESETS]


def use(code):
    global _now
    _now = next((p for p in PRESETS if p["code"] == code), PRESETS[0])


def colors(dark=None) -> dict:
    return _now["dark" if (isDarkTheme() if dark is None else dark) else "light"]


def _mix(a, b, f):
    a, b = QColor(a), QColor(b)
    return QColor(*(round(x * (1 - f) + y * f) for x, y in zip(a.getRgb()[:3], b.getRgb()[:3]))).name()


def button(b):
    """Fő gomb: színátmenet fehér felirattal; mellékgomb: a színvilág halvány árnyalata."""
    out = []
    for dark in (False, True):
        c = colors(dark)
        name = "PrimaryPushButton" if isinstance(b, PrimaryPushButton) else "PushButton"
        if isinstance(b, PrimaryPushButton):
            fill = lambda f: f"qlineargradient(x1:0,y1:0,x2:1,y2:0,stop:0 {_mix(c['strong'], '#ffffff', f)},stop:1 {_mix(c['strong2'], '#ffffff', f)})"
            css = [("", fill(0), "white", "transparent"), (":hover", fill(.08), "white", "transparent"), (":pressed", fill(.16), "white", "transparent"), (":disabled", _mix(c["card2"], c["bg"], .3), "#8a8a96", "transparent")]
        else:
            ink = "#ffffff" if dark else "#1b1b2b"
            edge = _mix(c["card2"], c["primary"], .3)
            css = [("", c["card2"], ink, edge), (":hover", _mix(c["card2"], c["primary"], .18), ink, c["primary"]), (":pressed", _mix(c["card2"], c["primary"], .28), ink, edge), (":disabled", c["card"], "#8a8a96", c["card2"])]
        out.append("".join(f"{name}{s}{{background:{bg};color:{fg};border:1px solid {bd};border-radius:8px}}" for s, bg, fg, bd in css))
    setCustomStyleSheet(b, *out)
    return b


def muted() -> str:
    """Halvány felirat színe a mostani témában."""
    return "#9094ad" if isDarkTheme() else "#6b6f85"
