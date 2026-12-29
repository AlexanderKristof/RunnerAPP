"""Kérdés a helyi modellhez gépelve vagy mikrofonnal: „Jól értettem?”, válasz, értékelés. Ugyanaz a menet, mint a telefon Tanítás fülén."""
from PySide6.QtCore import QTimer
from PySide6.QtWidgets import QHBoxLayout, QVBoxLayout, QWidget
from qfluentwidgets import BodyLabel, CaptionLabel, FluentIcon as I, LineEdit, ProgressBar

from .. import brain, worklog
from ..core.util import num
from ..db import now_iso
from ..ear import SIZE, Deaf
from .common import Page, background

DOUBT = "\nEllenőrizd: olyan szám is van benne, amit nem találok az adataidban."


class AskBox(QWidget):
    def __init__(self, win, parent):
        super().__init__(parent)
        self.win, self.ear = win, win.ear
        self.heard, self.meant, self.answer, self.card, self.busy, self.hearing, self.sure, self.note_text, self.want = "", "", "", None, False, False, False, "", False
        v = QVBoxLayout(self)
        v.setContentsMargins(0, 0, 0, 0)
        v.setSpacing(8)

        def row(*items):
            w = QWidget(self)
            h = QHBoxLayout(w)
            h.setContentsMargins(0, 0, 0, 0)
            out = [Page.button(self, t, f, i, p, h) for t, f, i, p in items]
            h.addStretch(1)
            v.addWidget(w)
            return w, out

        def label(cls=CaptionLabel):
            n = cls("", self)
            n.setWordWrap(True)
            v.addWidget(n)
            return n
        h = QHBoxLayout()
        v.addLayout(h)
        self.mic = Page.button(self, "Beszélek", self.talk, I.MICROPHONE, True, h)
        self.q = LineEdit(self)
        self.q.setPlaceholderText("Mondd vagy írd be: Hogy haladok a futással?")
        self.q.setMaxLength(600)
        self.q.returnPressed.connect(self.go)
        self.q.textEdited.connect(lambda _: self.show_state())
        h.addWidget(self.q, 1)
        self.send = Page.button(self, "Kérdezek", self.go, I.SEND, layout=h)
        self.bar = ProgressBar(self)
        v.addWidget(self.bar)
        self.note = label()
        self.get_row, _ = row((f"Letöltöm ({num(SIZE / 1e6, 0)} MB)", self.get, I.DOWNLOAD, True))
        self.stop_row, _ = row(("Megszakítás", lambda: setattr(self.ear, "quit", True), I.CLOSE, False))
        self.sure_row, _ = row(("Igen", self.yes, I.ACCEPT, True), ("Nem", self.no, I.CLOSE, False))
        self.out = label(BodyLabel)
        self.rate_row, _ = row(("Hasznos", lambda: self.rate("yes"), I.ACCEPT, True), ("Hasznos, de több kellene", lambda: self.rate("more"), I.ADD, False), ("Nem hasznos", lambda: self.rate("no"), I.CLOSE, False))
        self.other_row, _ = row(("Kérek másik választ", lambda: self.ask(False, self.answer), I.SYNC, False))
        self.tick = QTimer(self, interval=100)
        self.tick.timeout.connect(self.show_state)
        self.show_state()

    def refresh(self, keep=False):
        self.show_state()

    # --- mikrofon ---
    def talk(self):
        if self.hearing:
            return self.ear.finish()
        if not self.ear.ready():
            self.want = True
            return self.show_state()

        def done(t, e):
            self.hearing = False
            if e:
                self.note_text = e if self.deaf else "A beszédfelismerő most nem indult el. Beírva is kérdezhetsz."
            else:
                self.heard, self.sure = t, True
                self.q.setText(brain.fix(self.win.st.db, t)[:600])
            self.show_state()

        def hear():
            try:
                return self.ear.hear()
            except Deaf:
                self.deaf = True
                raise
        self.deaf, self.hearing, self.sure, self.note_text, self.answer, self.card = False, True, False, "", "", None
        self.heard = ""
        self.tick.start()
        self.show_state()
        background(hear, done)

    def get(self):
        def done(_, e):
            self.note_text = "" if not e or self.ear.quit else f"Nem sikerült letölteni: {e}"
            self.want = bool(e)
            self.show_state()
        self.note_text = ""
        self.ear.pct = 0
        self.tick.start()
        background(self.ear.get, done)
        self.show_state()

    def yes(self):
        if self.draft:
            self.note_text, self.draft, self.sure = worklog.save(self.win.st, self.draft), None, False
            self.q.clear()
            return self.show_state()
        self.go()

    def no(self):
        if self.draft:
            self.note_text, self.draft, self.sure = "Rendben, nem írtam be.", None, False
            return self.show_state()
        self.sure, self.note_text = False, "Javítsd ki a mezőben, majd nyomd meg a Kérdezek gombot, vagy mondd újra."
        self.show_state()
        self.q.setFocus()

    # --- kérdés ---
    def go(self):
        q = self.q.text().strip()
        if q and not self.busy and not self.hearing and self.on():
            self.draft, r = worklog.hear(self.win.st, q, self.draft)
            if r := r or not self.draft and worklog.answer(self.win.st, q):
                self.note_text = r
            if self.draft or r:
                self.sure, self.answer = bool(self.draft), ""
                return self.show_state()
            self.meant, self.heard, self.card, self.answer = q, self.heard or q, None, ""
            self.ask()

    def ask(self, more=False, prev=""):
        def done(r, e):
            self.busy = False
            self.note_text = e or ""
            if r:
                self.answer, self.doubt = r["answer"], r["doubt"]
                self.rated = False
                if not more:
                    self.card = None
            self.show_state()
        self.busy, self.sure, self.rated, self.note_text = True, False, True, ""
        self.show_state()
        q = self.meant
        background(lambda: self.win.brain.ask(q, more, prev), done)

    def rate(self, x):
        first = self.card is None
        c = self.card or {"t": now_iso(), "heard": self.heard, "meant": self.meant, "rate": x, "kind": "", "ok": False}
        c = {**c, "answer": self.answer}
        if x == "yes" and not first:
            c["ok"] = True
        self.card, self.rated = c, True
        self.win.st.set_setting("brain:" + c["t"], c)
        if x == "more":
            return self.ask(True, self.answer)
        self.note_text, self.heard = "Megjegyeztem.", self.heard if x == "no" else ""
        self.show_state()

    # --- állapot ---
    doubt, rated, deaf, draft = False, True, False, None

    def on(self):
        return self.win.cfg["brain"] and self.win.brain.ready()

    def show_state(self):
        ear, on, free = self.ear, self.on(), not self.busy and not self.hearing
        if not self.hearing and ear.pct is None:
            self.tick.stop()
        load = ear.pct is not None
        self.mic.setText("Kész, ennyi" if self.hearing else "Beszélek")
        self.mic.setEnabled(bool(on) and not self.busy and not load and ear.state != "read")
        self.q.setReadOnly(not free)
        self.send.setEnabled(bool(on) and free and bool(self.q.text().strip()))
        self.bar.setVisible(self.hearing or load)
        self.bar.setValue(ear.pct if load else min(100, int(ear.level * 600)))
        text = self.note_text
        if not on:
            text = "Előbb kapcsold be és töltsd le a modellt: Beállítások → Az asszisztens helyi modellje."
        elif load:
            text = f"Beszédfelismerő letöltése: {ear.pct}%"
        elif self.hearing:
            text = {"listen": "Hallgatlak, beszélj! Ha elhallgatsz, magától befejezem.", "read": "Leírom, amit mondtál…"}.get(ear.state, "Bekapcsolom a mikrofont…")
        elif self.busy:
            text = "Gondolkodom… Az első válasz lassabb, amíg a modell betöltődik."
        elif self.draft:
            text = worklog.reply(self.draft)
        elif self.sure:
            text = "Ezt értettem, a mezőben látod. Jól értettem?"
        elif self.want and not ear.ready():
            text = text or "A beszédhez egyszer le kell tölteni a felismerőt. Ezen a gépen fut, a hangod nem kerül az internetre."
        self.note.setText(text)
        self.note.setVisible(bool(text))
        self.get_row.setVisible(bool(on) and self.want and not ear.ready() and not load)
        self.stop_row.setVisible(load)
        self.sure_row.setVisible(self.sure and free)
        shown = bool(self.answer) and not self.hearing and not self.busy
        self.out.setVisible(shown)
        self.out.setText(self.answer + (DOUBT if self.doubt else ""))
        self.rate_row.setVisible(shown and not self.rated)
        self.other_row.setVisible(shown and self.rated and bool(self.card) and self.card["rate"] == "no")
