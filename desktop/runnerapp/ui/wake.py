"""„Figyelsz” a PC-n: jelző a menüben, és egy kis ablak, amelyen látszik, hogy épp hallgat, mit értett, és mit válaszol."""
from PySide6.QtCore import QObject, Qt, QTimer, Signal
from PySide6.QtGui import QGuiApplication
from PySide6.QtWidgets import QFrame, QHBoxLayout, QVBoxLayout
from qfluentwidgets import BodyLabel, CaptionLabel, FluentIcon as I, NavigationItemPosition, ProgressBar, StrongBodyLabel

from .. import worklog
from ..core.planfile import fold
from ..ear import Deaf, Wake
from . import speech, theme
from .common import Page, background, confirm

YES = {"igen", "jo", "jo lesz", "rendben", "oke", "ok", "mehet", "johet", "persze", "igen mehet", "ird be", "beirhatod"}
NO = {"nem", "ne", "megse", "megsem", "nem kell", "nem jo", "hagyd", "hagyjuk"}
LABEL = {"off": "Nem figyel", "load": "Indul a figyelés", "listen": "Figyel", "talk": "Hallgat téged", "error": "Nem hall"}


class _Bus(QObject):
    hit = Signal()
    said = Signal(int)


class Listener(QFrame):
    """A beszélgetés kis ablaka; a program bezárt ablaka mellett is megjelenik."""

    def __init__(self, win, source=None):
        super().__init__(None, Qt.WindowType.Tool | Qt.WindowType.FramelessWindowHint | Qt.WindowType.WindowStaysOnTopHint | Qt.WindowType.WindowDoesNotAcceptFocus)
        self.setAttribute(Qt.WidgetAttribute.WA_ShowWithoutActivating)
        self.win, self.st, self.draft, self.misses, self.turn, self.phase = win, win.st, None, 0, 0, ""  # phase: "", say, hear, think, done
        self.bus = _Bus()
        self.bus.hit.connect(self.begin)
        self.bus.said.connect(lambda n: n == self.turn and self.next())
        self.next = lambda: None
        kw = {"source": source} if source else {}
        self.wake = Wake(self.bus.hit.emit, own=lambda: [w for w in str((win.st.setting("s:wake_words") or {}).get("forms") or "").split("/") if w], **kw)
        self.setObjectName("figyel")
        self.setFixedWidth(420)
        v = QVBoxLayout(self)
        v.setContentsMargins(18, 14, 18, 14)
        v.setSpacing(8)
        self.head, self.heard, self.text = StrongBodyLabel("", self), CaptionLabel("", self), BodyLabel("", self)
        self.bar = ProgressBar(self)
        for w in (self.head, self.bar, self.heard, self.text):
            v.addWidget(w)
        self.heard.setWordWrap(True)
        self.text.setWordWrap(True)
        h = QHBoxLayout()
        v.addLayout(h)
        self.yes = Page.button(self, "Igen, mehet", lambda: self.hear("igen"), I.ACCEPT, True, h)
        self.no = Page.button(self, "Nem kell", lambda: self.hear("nem"), I.CLOSE, layout=h)
        h.addStretch(1)
        self.x = Page.button(self, "Bezárás", self.end, None, layout=h)
        self.tick = QTimer(self, interval=250)
        self.tick.timeout.connect(self.show_state)
        self.bye = QTimer(self, interval=9000, singleShot=True)
        self.bye.timeout.connect(self.end)
        self.item = win.navigationInterface.addItem("figyel", I.MICROPHONE, LABEL["off"], self.toggle, False, NavigationItemPosition.BOTTOM, "Mondd: figyelsz")
        self.shown = ""
        if win.cfg["wake"]:
            self.start()

    # --- be- és kikapcsolás ---
    def toggle(self):
        if self.win.cfg["wake"]:
            self.wake.stop()
            self.end()
            self.win.set_cfg(wake=False)
        else:
            more = "" if self.win.ear.ready() else " A mondatod leírásához egyszer a beszédfelismerőt is letöltöm (487 MB)."
            if not confirm(self.win, "Figyeljek a „figyelsz” szóra?", "Amíg fut a program, a mikrofonon várom a „figyelsz” szót, és válaszolok. A hangot nem mentem, és nem hagyja el ezt a gépet." + more, "Igen, figyelj"):
                return
            self.win.set_cfg(wake=True)
            self.start()
        self.show_state()

    def start(self):
        self.wake.start()
        self.tick.start()
        if not self.win.ear.ready() and self.win.ear.pct is None:
            background(self.win.ear.get, lambda r, e: None)

    def close_down(self):
        self.wake.stop()
        self.tick.stop()
        self.hide()

    # --- beszélgetés ---
    def begin(self):
        self.draft, self.misses, self.turn = None, 0, self.turn + 1
        self.heard.setText("")
        self.say("Igen, figyelek.", self.listen)

    def say(self, text, then):
        my = self.turn
        self.phase = "say"
        self.text.setText(text)
        self.show_state()
        self.pop()
        self.next = then
        speech.say(text, lambda: self.bus.said.emit(my))

    def listen(self):
        my, ear = self.turn, self.win.ear
        if not ear.ready():
            return self.say("A beszédfelismerő még nincs kész, kérlek várj a letöltésre.", self.rest)
        self.phase = "hear"
        self.show_state()

        def done(t, e):
            if my != self.turn:
                return
            if t:
                return self.hear(t)
            self.misses += 1
            if self.draft and self.misses < 2:
                self.say("Nem hallottam. Beírjam?", self.listen)
            else:
                self.say("Nem írtam be semmit." if self.draft else e or "Nem hallottam semmit.", self.rest)
                self.draft = None

        def work():
            try:
                return ear.hear()
            except Deaf:
                raise
            except Exception as e:
                raise Deaf("A beszédfelismerő most nem indult el.") from e
        background(work, done)

    def hear(self, text):
        self.turn += 1
        self.win.ear.finish()
        self.heard.setText(f"„{text}”")
        s = " ".join(w for w in "".join(c if c.isalnum() else " " for c in fold(text)).split())
        if self.draft and s in YES:
            d, self.draft = self.draft, None
            r = worklog.save(self.st, d)
            self.win.soft_refresh()
            return self.say(r, self.rest)
        if self.draft and s in NO:
            self.draft = None
            return self.say("Rendben, nem írtam be.", self.rest)
        self.draft, r = worklog.hear(self.st, text, self.draft)
        if self.draft:
            return self.say(worklog.reply(self.draft), self.listen)
        if r := r or worklog.answer(self.st, text):
            return self.say(r, self.rest)
        if not (self.win.cfg["brain"] and self.win.brain.ready()):
            return self.say("Ezt nem értettem. Mondd például: megvolt az edzés, vagy fekvőtámasz háromszor tizenkettő.", self.rest)
        my, self.phase = self.turn, "think"
        self.text.setText("Gondolkodom…")
        self.show_state()
        background(lambda: self.win.brain.ask(text), lambda r, e: my == self.turn and self.say(r["answer"] if r else e, self.rest))

    def rest(self):
        """A válasz elhangzott: újra a szóra figyel, a szöveg még egy kicsit látszik."""
        self.phase = "done"
        self.wake.hold.clear()
        self.bye.start()
        self.show_state()

    def end(self):
        self.turn += 1
        self.draft, self.phase = None, ""
        self.win.ear.finish()
        speech.stop()
        self.bye.stop()
        self.wake.hold.clear()
        self.hide()

    # --- kinézet ---
    def pop(self):
        self.bye.stop()
        c = theme.colors()
        self.setStyleSheet(f"#figyel{{background:{c['card']};border:2px solid {c['strong']};border-radius:14px}}")
        self.adjustSize()
        r = QGuiApplication.primaryScreen().availableGeometry()
        self.move(r.right() - self.width() - 24, r.bottom() - self.height() - 24)
        self.show()
        self.raise_()

    def show_state(self):
        w, ear = self.wake, self.win.ear
        if self.win.ear.state and self.phase != "hear" and w.state == "listen":
            state = "Hallgat téged"  # a Tanítás fülön beszélsz
        elif w.pct is not None or ear.pct is not None and w.state != "off":
            state = f"Letöltés: {w.pct if w.pct is not None else ear.pct}%"
        else:
            state = LABEL[w.state]
        if state != self.shown:
            self.shown = state
            self.item.setText(state)
            self.item.setIcon(I.MICROPHONE if w.state in ("listen", "talk") else I.MUTE)
            self.item.setToolTip(w.error or ("Mondd: „figyelsz”. Kattintásra kikapcsol." if self.win.cfg["wake"] else "Kattintásra figyelni kezd a „figyelsz” szóra."))
        if w.state == "off" and not self.win.cfg["wake"]:
            self.tick.stop()
        self.head.setText({"say": "Imre válaszol", "hear": "Hallgatlak, beszélj!" if ear.state != "read" else "Leírom, amit mondtál…", "think": "Gondolkodom", "done": "Imre válaszolt"}.get(self.phase, ""))
        self.bar.setVisible(self.phase == "hear")
        self.bar.setValue(min(100, int(ear.level * 600)))
        self.heard.setVisible(bool(self.heard.text()))
        for b in (self.yes, self.no):
            b.setVisible(bool(self.draft))
