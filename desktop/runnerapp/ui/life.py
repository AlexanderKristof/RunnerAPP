"""Párbeszédek: újratervezés, szünet, futás előtti tanács, QR-párosítás, cipő."""
import json

import segno
from PySide6.QtCore import Qt, QTimer
from PySide6.QtGui import QColor, QImage, QPixmap
from PySide6.QtWidgets import QHBoxLayout, QLabel, QWidget
from qfluentwidgets import BodyLabel, CaptionLabel, FluentIcon as I, PrimaryPushButton, StrongBodyLabel, SubtitleLabel

from .. import firewall, views, weather
from ..core import conf
from ..core.util import add_days
from ..store import dumps, js, today
from . import speech
from .common import Checks, Dialog, Form, background, combo, date_edit, dbl, info, line

MODES = [("RUN", "Csak futás"), ("STRENGTH", "Csak edzés"), ("BOTH", "Futás + edzés")]


def replan(w, st) -> bool:
    """Vezetett újratervezés: cél, mód, napok, idő."""
    s = st.snapshot()
    g, p = s.goal, s.profile
    f = Form(w.window(), "Új terv", [("goal", "Mi legyen most az elsődleges cél?", combo(None, [(x["code"], views.cap(x["name"])) for x in conf.items("goals") if x["code"] != "race" or g["target_event"]], g["primary_goal"])), ("mode", "Mit szeretnél csinálni?", combo(None, MODES, g["mode"])),
                                     ("days", "Mely napokon érsz rá?", Checks([(i + 1, d) for i, d in enumerate(views.DAYS)], js(p["available_days"], []))), ("min", "Idő egy napon (perc)", line(str(p["minutes_per_day"] or 60)))],
             lambda x: "Válassz legalább egy napot." if not x.f["days"].value() else None if 10 <= (dbl(x.text("min")) or 0) <= 300 else "A napi idő 10 és 300 perc közötti lehet.", "Új terv készítése")
    if not f.exec():
        return False
    st.db.put("profile", {"id": p["id"], "available_days": dumps(f.f["days"].value()), "minutes_per_day": int(dbl(f.text("min")))})
    st.save_goal({**g, "mode": f.f["mode"].currentData()}, regenerate=False)
    st.set_primary(f.f["goal"].currentData())
    return True


def new_break(w, st) -> bool:
    """Szünet vagy eltérő terhelésű időszak felvétele."""
    d = lambda x, k: x.f[k].date().toString("yyyy-MM-dd")
    f = Form(w.window(), "Szünet vagy más időszak", [("a", "Mettől", date_edit(today())), ("b", "Meddig", date_edit(add_days(today(), 6))), ("mode", "Mi legyen ilyenkor?", combo(None, [("OFF", "Pihenés, nincs edzés"), ("LIGHT", "Könnyebb edzések"), ("MORE", "Több edzés, most ráérek"), ("RETURN", "Fokozatos visszatérés")])), ("why", "Miért? (nem kötelező)", line(hint="pl. karácsony, nyaralás"))],
             lambda x: None if d(x, "a") <= d(x, "b") else "A vége nem lehet a kezdete előtt.")
    if not f.exec():
        return False
    st.add_break(d(f, "a"), d(f, "b"), f.f["mode"].currentData(), f.text("why"))
    return True


def new_shoe(w, st, old=None):
    old = old or {}
    f = Form(w.window(), "Cipő", [("name", "Név", line(old.get("name"), "pl. Pegasus 41")), ("km", "Eddigi km, ha nem új", line(views.num(old.get("start_km") or 0)))], lambda x: "Adj nevet a cipőnek." if not x.text("name") else None if 0 <= (dbl(x.text("km") or "0") if dbl(x.text("km") or "0") is not None else -1) <= 5000 else "A km 0 és 5000 közötti szám legyen.")
    if not f.exec():
        return None
    return st.db.put("shoes", {**({"id": old["id"]} if old else {"retired": 0, "note": ""}), "name": f.text("name"), "start_km": dbl(f.text("km") or "0")})


class Lines(Dialog):
    """Szöveges ablak felolvasással."""

    def __init__(self, win, title, lines, spoken=""):
        super().__init__(win)
        self.viewLayout.addWidget(SubtitleLabel(title, self))
        for x in lines:
            b = BodyLabel(x, self)
            b.setWordWrap(True)
            self.viewLayout.addWidget(b)
        self.widget.setMinimumWidth(min(460, win.width() - 80))
        self.yesButton.setText("Rendben")
        if spoken and speech.voice():
            self.cancelButton.setText("Felolvasás újra")
            self.cancelButton.clicked.disconnect()
            self.cancelButton.clicked.connect(lambda: speech.say(spoken))
            speech.say(spoken)
        else:
            self.hideCancelButton()
        self.finished.connect(lambda _: speech.stop())


def before_run(win, st):
    """Időjárás lekérése a háttérben, majd öltözési tanács. Internet nélkül kimarad."""
    spot = weather.place(st) or win.cfg["place"]
    if not spot:
        return info(win, "Az időjáráshoz kell egy útvonalas futás, abból tudom, merre jársz. A telefonon már most is működik.", False)
    win.set_cfg(place=list(spot))

    def done(now, e):
        if not now:
            return info(win, "Most nem érem el az időjárást, a ruhatanács ezúttal kimarad. Jó futást!", False)
        p = next(iter(st.db.rows("plan_days", date=today())), None)
        t = views.plan_text(p, {}) if p and p["type"] == "RUN" else None
        r = st.outfit(now, ", ".join(x for x in t[:2] if x) if t else None)
        Lines(win, "Mielőtt elindulsz", r["lines"], r["speech"]).exec()
    background(lambda: weather.fetch(*spot), done)


def qr_text(addresses, port, token) -> str:
    return json.dumps({"runnerapp": 1, "urls": [f"http://{a}:{port}" for a in addresses], "token": token}, separators=(",", ":"))


def qr_pixmap(text, size=300) -> QPixmap:
    m = [list(r) for r in segno.make(text, error="m", micro=False).matrix_iter(scale=1, border=4)]
    img = QImage(len(m), len(m), QImage.Format.Format_RGB32)
    for y, r in enumerate(m):
        for x, v in enumerate(r):
            img.setPixelColor(x, y, QColor("#000000" if v else "#ffffff"))
    n = max(1, size // len(m))
    return QPixmap.fromImage(img.scaled(len(m) * n, len(m) * n, Qt.AspectRatioMode.KeepAspectRatio, Qt.TransformationMode.FastTransformation))


def fix_firewall(w, port, done):
    """Rendszergazdai kérdés után megvárja, amíg a szabály életbe lép."""
    if not firewall.allow(port):
        return info(w, "Nem engedélyezted, így a telefon továbbra sem éri el a gépet.", False)

    def wait(n):
        if firewall.allowed(port):
            info(w, "Kész, a tűzfal beengedi a telefont. Olvasd be újra a QR-kódot.")
            done()
        elif n:
            QTimer.singleShot(500, w, lambda: wait(n - 1))
        else:
            info(w, "A tűzfal szabályát nem sikerült beállítani.", False)
    wait(30)


class SyncState(QWidget):
    """Kör alakú jelzés és felirat: zöld alapon fehér pipa, ha a szinkronizálás rendben van."""
    LOOK = {"ok": ("#0aac23", I.ACCEPT_MEDIUM), "bad": ("#d03b3b", I.CLOSE), "wait": ("#6b7080", I.SYNC)}

    def __init__(self, parent=None):
        super().__init__(parent)
        row = QHBoxLayout(self)
        row.setContentsMargins(0, 4, 0, 4)
        row.setSpacing(12)
        self.dot = QLabel(self)
        self.dot.setFixedSize(36, 36)
        self.dot.setAlignment(Qt.AlignmentFlag.AlignCenter)
        self.text = StrongBodyLabel("", self)
        self.text.setWordWrap(True)
        row.addWidget(self.dot)
        row.addWidget(self.text, 1)
        self.state = ""

    def show_state(self, state, text):
        self.state = state
        color, icon = self.LOOK[state]
        self.dot.setStyleSheet(f"background: {color}; border-radius: 18px;")
        self.dot.setPixmap(icon.icon(color=QColor("white")).pixmap(18, 18))
        self.text.setText(text)


class QrDialog(Dialog):
    def __init__(self, win, addresses, port, token):
        super().__init__(win)
        self.viewLayout.addWidget(SubtitleLabel("Telefon párosítása", self))
        self.done = SyncState(self)
        self.done.hide()
        self.viewLayout.addWidget(self.done)
        self.pic = pic = QLabel(self)
        pic.setAlignment(Qt.AlignmentFlag.AlignCenter)
        pic.setPixmap(qr_pixmap(qr_text(addresses, port, token)))
        self.viewLayout.addWidget(pic)
        if not firewall.allowed(port):
            b = CaptionLabel("A Windows tűzfala most nem engedi be a telefont, ezért a párosítás nem fog sikerülni.", self)
            b.setWordWrap(True)
            go = PrimaryPushButton("Engedélyezés a tűzfalban", self)
            go.clicked.connect(lambda: fix_firewall(self, port, lambda: (b.hide(), go.hide())))
            self.viewLayout.addWidget(b)
            self.viewLayout.addWidget(go)
        far = "" if any(a.startswith("100.") for a in addresses) else " Ezen a gépen nem fut a Tailscale, ezért csak otthon, ugyanazon a Wi-Fin működik."
        for x in ("Fontos: a telefon legyen ugyanazon a Wi-Fin, mint a gép, vagy a Tailscale legyen bekapcsolva mindkettőn." + far, "A telefonon: Beállítások → Szinkronizálás → QR-kód beolvasása. A cím és a token magától kitöltődik, és indul a szinkron.", "A kód jelszóként működik: ne küldd el, és ne tedd ki sehova."):
            b = CaptionLabel(x, self)
            b.setWordWrap(True)
            self.viewLayout.addWidget(b)
        self.yesButton.setText("Kész")
        self.hideCancelButton()

    def connected(self):
        """A telefon bejelentkezett, amíg a kód látszott."""
        self.pic.hide()
        self.done.show_state("ok", "Sikerült, a telefon csatlakozott! Innentől magától szinkronizál.")
        self.done.show()


