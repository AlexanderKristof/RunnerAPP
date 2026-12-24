"""Profil és célok, beállítások."""
import datetime as dt

from PySide6.QtCore import QDate, QEasingCurve, QPropertyAnimation, Qt, QTimer, QUrl
from PySide6.QtGui import QDesktopServices
from PySide6.QtWidgets import QApplication, QFileDialog, QHBoxLayout, QVBoxLayout, QWidget
from qfluentwidgets import BodyLabel, CaptionLabel, CardWidget, CheckBox, DateEdit, LineEdit, FluentIcon as I, FlowLayout, PasswordLineEdit, SmoothScrollArea, StrongBodyLabel, SwitchButton, ToolButton, TransparentPushButton

from .. import autostart, backup, brain, firewall, gate, paths, update, views
from ..core import conf
from ..core.util import add_days, clock, num
from ..db import uid
from ..server import addresses
from ..store import dumps, js, today
from . import life, theme
from .common import Bar, Fields, Page, background, combo, confirm, dbl, info, line, seconds
from .life import MODES

INJURIES = ("térd", "combhajlító", "váll", "hát")
EQ = ("bodyweight", "dumbbell", "pullup_bar", "dip_bar", "band", "bench", "barbell", "kettlebell", "cable", "machine", "rope", "box", "ab_wheel")
DISCLAIMER = "A tanácsok általános edzéselméleti útmutatások, nem orvosi tanácsok. Ha fájdalmad, mellkasi panaszod, szédülésed vagy tartós tüneted van, hagyd abba az edzést, és kérdezz orvost."


class Fold(QWidget):
    """Összecsukható szakasz: fejléc nyíllal, alatta a tartalom."""

    def __init__(self, page, title, outer):
        super().__init__(outer.parentWidget())
        self.page, self.title = page, title
        self.head = TransparentPushButton(title, self)
        f = self.head.font()
        f.setBold(True)
        self.head.setFont(f)
        self.head.clicked.connect(lambda: self.set_open(not self.is_open, True))
        self.head.setCursor(Qt.CursorShape.PointingHandCursor)
        self.body = QWidget(self)
        self.inner = QVBoxLayout(self.body)
        self.inner.setContentsMargins(0, 0, 0, 0)
        self.inner.setSpacing(8)
        v = QVBoxLayout(self)
        v.setContentsMargins(0, 0, 0, 0)
        v.setSpacing(8)
        v.addWidget(self.head, 0, Qt.AlignmentFlag.AlignLeft)
        v.addWidget(self.body)
        outer.addWidget(self)
        self.slide = QPropertyAnimation(self.body, b"maximumHeight", self)
        self.slide.setDuration(260)
        self.slide.setEasingCurve(QEasingCurve.Type.OutCubic)
        self.slide.finished.connect(self.settle)
        self.set_open(title in page.win.cfg["open"])

    def settle(self):
        self.body.setVisible(self.is_open)
        self.body.setMaximumHeight(16777215)

    def set_open(self, on, keep=False):
        self.is_open = on
        if keep:  # kattintásra a tartalom kicsúszik a fejléc alól
            now = self.body.height() if self.body.isVisible() else 0
            self.slide.stop()
            self.body.setMaximumHeight(now)
            self.body.setVisible(True)
            self.slide.setStartValue(now)
            self.slide.setEndValue(max(self.inner.sizeHint().height(), self.inner.heightForWidth(self.width())) if on else 0)
            self.slide.start()
        else:
            self.slide.stop()
            self.settle()
        self.head.setIcon(I.CHEVRON_DOWN_MED if on else I.CHEVRON_RIGHT_MED)
        self.head.setAccessibleDescription("nyitva" if on else "csukva")
        if keep:
            o = [x for x in self.page.win.cfg["open"] if x != self.title]
            self.page.win.set_cfg(open=o + [self.title] if on else o)


class ScrollPage(Page):
    def __init__(self, win, name):
        super().__init__(win, name)
        a = SmoothScrollArea(self)
        a.setWidgetResizable(True)
        a.setStyleSheet("QScrollArea,QScrollArea>QWidget>QWidget{border:none;background:transparent}")
        self.host, self.folds = QWidget(a), []
        self.col = QVBoxLayout(self.host)
        self.col.setContentsMargins(24, 4, 24, 24)
        self.col.setSpacing(12)
        a.setWidget(self.host)
        self.box.addWidget(a, 1)

    def card(self, title, note=None, fold=False):
        """fold: a fejlécre kattintva be- és kicsukható; a program megjegyzi az állapotát."""
        c = CardWidget(self.host)
        self.col.addWidget(c)
        v = QVBoxLayout(c)
        v.setContentsMargins(18, 14, 18, 16)
        v.setSpacing(8)
        if fold:
            self.folds.append(Fold(self, title, v))
            v = self.folds[-1].inner
        else:
            v.addWidget(StrongBodyLabel(title, c))
        if note:
            self.note(v, note)
        return v

    def note(self, v, text):
        n = CaptionLabel(text, self.host)
        n.setWordWrap(True)
        v.addWidget(n)
        return n

    def grid(self, v, fields, cols=4):
        v.addWidget(Fields(self.host, fields, cols))

    def checks(self, v, items):
        f, out = FlowLayout(), {}
        f.setHorizontalSpacing(22)
        for k, t in items:
            out[k] = CheckBox(t, self.host)
            f.addWidget(out[k])
        v.addLayout(f)
        return out


class ProfilePage(ScrollPage):
    title, icon = "Profil és célok", I.PEOPLE

    def __init__(self, win):
        super().__init__(win, "profile")
        self.button("Mentés", self.save, I.SAVE, True)
        w = self.w = {k: line(hint=h) for k, h in (("age", "év"), ("height", "cm"), ("weight", "kg"), ("fat", "nem kötelező"), ("rest", "nem kötelező"), ("max", "220 − életkor"), ("history", "pl. foci, úszás"), ("years", "év"), ("weekly", "db"), ("run_km", "km"), ("run_time", "pl. 32:30"), ("run_hr", "nem kötelező"),
                                                 ("inj_note", "Megjegyzés (nem kötelező)"), ("minutes", "perc"), ("ev_km", "pl. 10"), ("ev_time", "pl. 50:00"), ("kcal_train", ""), ("kcal_rest", ""), ("protein_g", ""), ("carbs_g", ""), ("fat_g", ""))}
        self.sex = combo(self.host, [("M", "Férfi"), ("F", "Nő")])
        v = self.card("Személyes adatok", "A nyugalmi pulzussal pontosabbak a pulzuszónák. Ha a maxpulzust üresen hagyod, az életkorodból becsüljük, és a futásaidban mért nagyobb érték később felülírja.", True)
        self.grid(v, [("Nem", self.sex), ("Életkor", w["age"]), ("Magasság (cm)", w["height"]), ("Testsúly (kg)", w["weight"]), ("Testzsír (%)", w["fat"]), ("Nyugalmi pulzus", w["rest"]), ("Maxpulzus", w["max"])])
        v = self.card("Edzésmúlt", "A legutóbbi futásodból becsüljük a tempózónáidat, amíg nincs elég futásod az appban.", True)
        self.grid(v, [("Milyen sportokat űztél?", w["history"]), ("Mióta sportolsz (év)", w["years"]), ("Edzés hetente", w["weekly"])], 3)
        self.grid(v, [("Legutóbbi futás: táv (km)", w["run_km"]), ("Idő", w["run_time"]), ("Átlagpulzus", w["run_hr"])], 3)
        v.addWidget(BodyLabel("Sérülés vagy korlátozás", self.host))
        self.inj = self.checks(v, [(x, x) for x in INJURIES])
        v.addWidget(w["inj_note"])
        v = self.card("Cél", None, True)
        goals = [(x["code"], views.cap(x["name"])) for x in conf.items("goals")]
        self.mode, self.goal = combo(self.host, MODES), combo(self.host, goals)
        self.grid(v, [("Mód", self.mode), ("Elsődleges cél", self.goal)], 2)
        v.addWidget(BodyLabel("További célok", self.host))
        self.sec = self.checks(v, goals)
        self.ev_date = DateEdit(self.host)
        self.ev_date.setDisplayFormat("yyyy. MM. dd.")
        self.grid(v, [("Célverseny távja (km), ha van", w["ev_km"]), ("Dátum", self.ev_date), ("Célidő (nem kötelező)", w["ev_time"])], 3)
        v = self.card("Mikor érsz rá?", None, True)
        self.days = self.checks(v, [(i + 1, d) for i, d in enumerate(views.DAYS)])
        self.grid(v, [("Idő egy napon (perc)", w["minutes"])], 3)
        v = self.card("Napi célértékek", "Kikapcsolva a Mifflin–St Jeor-képletből és a célodból számoljuk.", True)
        self.manual = SwitchButton("Saját célértékek", self.host)
        self.manual.setOnText("Saját célértékek")
        self.manual.setOffText("Számolt célértékek")
        v.addWidget(self.manual)
        self.nut = [w[k] for k in ("kcal_train", "kcal_rest", "protein_g", "carbs_g", "fat_g")]
        self.grid(v, list(zip(("kcal edzésnapon", "kcal pihenőnapon", "Fehérje (g)", "Szénhidrát (g)", "Zsír (g)"), self.nut)), 5)
        self.manual.checkedChanged.connect(lambda on: [x.setEnabled(on) for x in self.nut])
        v = self.card("Eszközeim", "Az itt bejelölt eszközökhöz ajánlunk gyakorlatokat.", True)
        self.eq = {}
        eq = sorted(self.st.db.rows("equipment"), key=lambda e: EQ.index(e["code"]) if e["code"] in EQ else 99)
        self.eq = self.checks(v, [(e["id"], e["name"]) for e in eq])
        self.eqnote = line(hint="pl. 2 × 12 kg")
        self.grid(v, [("Kézisúlyok", self.eqnote)], 3)
        v = self.card("Szünetek és ünnepek", "Nyaralás, karácsony vagy épp több szabadidő: a terv ehhez igazodik. A magyar ünnepeket magától ismeri, és előttük rákérdez.", True)
        self.breaks = QVBoxLayout()
        v.addLayout(self.breaks)
        row = Bar()
        v.addLayout(row)
        self.button("Új időszak", self.add_break, I.ADD, layout=row)
        self.freq = combo(self.host, [("month", "Havonta"), ("week", "Hetente"), ("off", "Soha")], "month", lambda x: self.st.set_setting("s:plan_freq", x))
        self.grid(v, [("Kérdezzen rá, hogy marad-e a terv", self.freq)], 2)
        v = self.card("Cipőim", "Gyűjtsd a közös kilométereket: a program megünnepli a mérföldköveket és a rekordokat.", True)
        self.shoes = QVBoxLayout()
        v.addLayout(self.shoes)
        row = Bar()
        v.addLayout(row)
        self.button("Új cipő", lambda: self.edit_shoe(None), I.ADD, layout=row)
        self.note(self.col, DISCLAIMER)
        self.col.addStretch(1)
        self.loaded = None

    def lines(self, box, items, empty):
        """items: [(szöveg, [(ikon, felirat, művelet)])]"""
        while box.count():
            if w := box.takeAt(0).widget():
                w.deleteLater()
        for text, acts in items or [(empty, [])]:
            r = QWidget(self.host)
            h = QHBoxLayout(r)
            h.setContentsMargins(0, 0, 0, 0)
            t = BodyLabel(text, r)
            t.setWordWrap(True)
            h.addWidget(t, 1)
            for icon, tip, f in acts:
                b = ToolButton(icon, r)
                b.setToolTip(tip)
                b.setAccessibleName(tip)
                b.clicked.connect(lambda _=0, f=f: f())
                h.addWidget(b)
            box.addWidget(r)

    def show_life(self):
        self.freq.blockSignals(True)
        self.freq.setCurrentIndex(self.freq.findData(self.st.setting("s:plan_freq", "month")))
        self.freq.blockSignals(False)
        old = add_days(today(), -30)
        self.lines(self.breaks, [(f"{views.hu(b['date_from'])} – {views.hu(b['date_to'])}: {views.BREAKS.get(b['mode'], '')}" + (f" ({b['reason']})" if b["reason"] else ""), [(I.DELETE, "Időszak törlése", lambda b=b: self.drop_break(b["id"]))]) for b in self.st.breaks() if b["date_to"] >= old], "Nincs beállított időszak.")
        self.lines(self.shoes, [(f"{x['name']}{' (nyugdíjas)' if x['retired'] else ''}: {num(x['stats']['km'], 0)} km. {' '.join(x['stats']['lines'])}", [(I.EDIT, "Cipő szerkesztése", lambda x=x: self.edit_shoe(x)), (I.HISTORY if x["retired"] else I.ACCEPT, "Újra használom" if x["retired"] else "Nyugdíjba megy", lambda x=x: self.retire(x)), (I.DELETE, "Cipő törlése", lambda x=x: self.drop_shoe(x))]) for x in self.st.shoes()], "Még nincs cipő.")

    def add_break(self):
        if life.new_break(self, self.st):
            info(self, "Mentve, a terv igazodik hozzá.")
            self.show_life()

    def drop_break(self, i):
        self.st.remove_break(i)
        self.show_life()

    def edit_shoe(self, x):
        if life.new_shoe(self, self.st, x):
            self.show_life()

    def retire(self, x):
        self.st.db.put("shoes", {"id": x["id"], "retired": int(not x["retired"])})
        self.show_life()

    def drop_shoe(self, x):
        if confirm(self, "Törlöd a cipőt?", "A futásaid megmaradnak, csak a cipő neve tűnik el róluk."):
            self.st.db.delete("shoes", x["id"])
            self.show_life()

    def state(self):
        return [x.text() for x in self.w.values()] + [x.currentIndex() for x in (self.sex, self.mode, self.goal)] + [c.isChecked() for g in (self.inj, self.sec, self.days, self.eq) for c in g.values()] + [self.manual.isChecked(), self.ev_date.date(), self.eqnote.text()]

    def refresh(self, keep=False):
        self.show_life()
        if self.loaded is not None and self.state() != self.loaded:
            return  # van nem mentett módosítás, nem írjuk felül
        s = self.st.snapshot()
        p, g, w = s.profile or {}, s.goal or {}, self.w
        lr, inj, ev = js(p.get("last_run")) or {}, js(p.get("injuries")) or {}, js(g.get("target_event")) or {}
        f = lambda v, d=1: "" if v is None else num(v, d)
        vals = {"age": f(dt.date.today().year - p["birth_year"] if p else 22, 0), "height": f(p.get("height_cm", 183)), "weight": f(s.weight if p else 90), "fat": f(p.get("body_fat_pct")), "rest": f(p.get("resting_hr"), 0), "max": f(p.get("max_hr"), 0), "history": p.get("sport_history") or "",
                "years": f(p.get("years_training") or None), "weekly": f(p.get("weekly_sessions", 3), 0), "run_km": f(lr["distance_m"] / 1000, 2) if lr else "", "run_time": clock(lr["duration_s"]) if lr else "", "run_hr": f(lr.get("avg_hr"), 0), "inj_note": inj.get("note") or "",
                "minutes": f(p.get("minutes_per_day") or 60, 0), "ev_km": f(ev["distance_m"] / 1000) if ev else "", "ev_time": clock(ev["time_s"]) if ev.get("time_s") else "", **{k: f(g.get(k), 0) for k in ("kcal_train", "kcal_rest", "protein_g", "carbs_g", "fat_g")}}
        for k, v in vals.items():
            w[k].setText(v)
        for c, v in ((self.sex, p.get("sex", "M")), (self.mode, g.get("mode", "BOTH")), (self.goal, g.get("primary_goal", "fat_loss"))):
            c.setCurrentIndex(max(0, c.findData(v)))
        for box, on in ((self.inj, inj.get("points", [])), (self.sec, js(g.get("secondary_goals"), [])), (self.days, js(p.get("available_days"), [1, 2, 3, 4, 6])), (self.eq, [e["id"] for e in self.st.db.rows("equipment") if e["owned"]])):
            for k, c in box.items():
                c.setChecked(k in on)
        d = QDate.fromString(ev["date"], "yyyy-MM-dd") if ev else QDate.currentDate().addDays(84)
        self.ev_date.setDate(d)
        self.manual.setChecked(bool(g.get("manual_targets")))
        for x in self.nut:
            x.setEnabled(self.manual.isChecked())
        self.eqnote.setText(next((e["note"] or "" for e in self.st.db.rows("equipment", code="dumbbell")), ""))
        self.loaded = self.state()

    def check(self, n, t):
        r = lambda v, a, b: v is not None and a <= v <= b
        if not r(n["age"], 10, 100):
            return "Az életkor 10 és 100 év közötti lehet."
        if not r(n["height"], 120, 230):
            return "A magasság 120 és 230 cm közötti lehet."
        if not r(n["weight"], 30, 300):
            return "A testsúly 30 és 300 kg közötti lehet."
        if t["rest"] and not r(n["rest"], 30, 110):
            return "A nyugalmi pulzus 30 és 110 közötti lehet."
        if t["max"] and not r(n["max"], 120, 230):
            return "A maxpulzus 120 és 230 közötti lehet."
        if (t["run_km"] or t["run_time"]) and not ((n["run_km"] or 0) > 0 and (seconds(t["run_time"]) or 0) > 0):
            return "A legutóbbi futásnál add meg a távot és az időt perc:mp alakban, vagy hagyd üresen mindkettőt."
        if not any(c.isChecked() for c in self.days.values()):
            return "Válassz legalább egy napot, amikor ráérsz."
        if not r(n["minutes"], 10, 300):
            return "A napi idő 10 és 300 perc közötti lehet."
        if t["ev_km"] and not (n["ev_km"] or 0) > 0 or t["ev_time"] and not seconds(t["ev_time"]):
            return "A célverseny távja km-ben, a célidő perc:mp alakban legyen."
        if self.goal.currentData() == "race" and not t["ev_km"]:
            return "Versenytáv célhoz add meg a célverseny távját."
        if self.manual.isChecked() and any(not (n[k] or 0) > 0 for k in ("kcal_train", "kcal_rest", "protein_g", "carbs_g", "fat_g")):
            return "A saját célértékekhez minden mezőt tölts ki."

    def save(self):
        t = {k: x.text().strip() for k, x in self.w.items()}
        n = {k: dbl(v) for k, v in t.items()}
        if e := self.check(n, t):
            for f in self.folds:  # a hibás mező ne maradjon becsukva
                f.set_open(True)
            return info(self, e, False)
        s, on = self.st.snapshot(), lambda b: [k for k, c in b.items() if c.isChecked()]
        old, g0 = s.profile or {}, s.goal or {}
        mx = int(n["max"]) if n["max"] else None
        year = dt.date.today().year - int(n["age"])
        p = {"sex": self.sex.currentData(), "birth_year": year, "height_cm": n["height"], "body_fat_pct": n["fat"], "sport_history": t["history"], "years_training": n["years"] or 0.0, "weekly_sessions": int(n["weekly"] or 0), "resting_hr": n["rest"], "max_hr": mx,
             "max_hr_measured": old.get("max_hr_measured") or 0 if mx == old.get("max_hr") else 0, "last_run": dumps({"distance_m": n["run_km"] * 1000, "duration_s": seconds(t["run_time"]), "avg_hr": n["run_hr"]}) if t["run_km"] else None,
             "injuries": dumps({"points": on(self.inj), "note": t["inj_note"]}), "available_days": dumps(on(self.days)), "minutes_per_day": int(n["minutes"])}
        self.st.db.put("profile", {"id": uid("profile", "me"), **p})
        if not any(d["weight_kg"] for d in s.daily) or num(s.weight) != t["weight"].replace(".", ","):
            self.st.edit_daily(today(), weight_kg=n["weight"])
        for e in self.st.db.rows("equipment"):
            note = self.eqnote.text().strip() if e["code"] == "dumbbell" else e["note"]
            own = int(self.eq[e["id"]].isChecked()) if e["id"] in self.eq else e["owned"]
            if own != e["owned"] or note != e["note"]:
                self.st.db.put("equipment", {"id": e["id"], "owned": own, "note": note})
        prim, tg = self.goal.currentData(), None
        if t["ev_km"]:
            tg = dumps({"distance_m": n["ev_km"] * 1000, "date": self.ev_date.date().toString("yyyy-MM-dd"), "time_s": seconds(t["ev_time"]) if t["ev_time"] else None})
        c = self.st.compute_targets(p, n["weight"], prim)
        man = self.manual.isChecked()
        self.st.save_goal({**g0, "mode": self.mode.currentData(), "primary_goal": prim, "secondary_goals": dumps([x for x in on(self.sec) if x != prim]), "target_event": tg, "manual_targets": int(man), **{k: int(n[k]) if man else c[k] for k in ("kcal_train", "kcal_rest", "protein_g", "carbs_g", "fat_g")}})
        self.loaded = None
        self.refresh()
        info(self, "Mentve. A heti tervet az új adatokhoz igazítottuk.")


class SettingsPage(ScrollPage):
    title, icon = "Beállítások", I.SETTING

    def __init__(self, win):
        super().__init__(win, "settings")
        cfg = win.cfg
        v = self.card("Szinkronizálás a telefonnal", "Mutasd meg a QR-kódot a telefonnak, és minden magától beáll. Kézzel is megadható: a Tailscale-cím 100-zal kezdődik, és otthonról meg útközben is működik.")
        row = QHBoxLayout()
        v.addLayout(row)
        self.qr = self.button("QR-kód megjelenítése", win.show_qr, I.QRCODE, True, row)
        row.addStretch(1)
        self.sync = life.SyncState(self.host)
        v.addWidget(self.sync)
        self.status = self.note(v, "")
        self.addr = CaptionLabel("", self.host)
        v.addWidget(self.addr)
        self.wall = self.button("Engedélyezés a tűzfalban", lambda: life.fix_firewall(self, win.cfg["port"], self.refresh), I.CERTIFICATE, layout=v)
        self.token = PasswordLineEdit(self.host)
        self.token.setText(cfg["token"])
        self.token.setReadOnly(True)
        row = QHBoxLayout()
        row.addWidget(self.token, 1)
        v.addLayout(row)
        self.button("Token másolása", lambda: (QApplication.clipboard().setText(win.cfg["token"]), info(self, "A token a vágólapon van.")), I.COPY, layout=row)
        v = self.card("Alkalmazás és megjelenés", None, True)
        self.auto = SwitchButton(self.host)
        self.auto.setOnText("Indulás a Windows-zal együtt, a tálcán")
        self.auto.setOffText("Nem indul el a Windows-zal együtt")
        self.auto.setChecked(cfg["autostart"])
        self.auto.checkedChanged.connect(self.set_auto)
        v.addWidget(self.auto)
        self.theme = combo(self.host, [("auto", "A rendszer szerint"), ("light", "Világos"), ("dark", "Sötét")], cfg["theme"], self.set_theme)
        self.scheme = combo(self.host, theme.names(), cfg["scheme"], self.set_scheme)
        self.grid(v, [("Téma", self.theme), ("Színvilág", self.scheme)], 3)
        self.tell = SwitchButton(self.host)
        self.tell.setOnText("Tálcaértesítés: kérdések, heti összegzés")
        self.tell.setOffText("Nincs tálcaértesítés")
        self.tell.setChecked(cfg["notify"])
        self.tell.checkedChanged.connect(lambda on: self.win.set_cfg(notify=on))
        v.addWidget(self.tell)
        v = self.card("Régi adatok törlése", "Csak a részletes adat törlődik: az útvonal és a másodperces mérések. A távok, idők, részidők, elemzések és rekordok örökre megmaradnak. Ez a beállítás erre a gépre vonatkozik, a telefonon külön állítható.", True)
        self.keep = combo(self.host, [(0, "Soha"), (90, "90 nap után"), (60, "60 nap után"), (30, "30 nap után"), (15, "15 nap után"), (7, "7 nap után")], cfg["keep_days"], lambda n: self.win.set_cfg(keep_days=n))
        self.grid(v, [("Részletes futásadatok törlése", self.keep)], 3)
        v = self.card("Biztonsági mentés", "Naponta egy teljes másolat a választott mappába; a legutóbbi 14 marad meg. Ha a Google Drive, OneDrive vagy Dropbox mappáját választod, a mentés a felhőbe is felkerül.", True)
        self.saved = self.note(v, "")
        row = Bar()
        v.addLayout(row)
        self.button("Mappa választása", self.pick_folder, I.FOLDER_ADD, layout=row)
        self.button("Mentés most", self.backup_now, I.SAVE, layout=row)
        self.button("Visszaállítás", self.restore, I.HISTORY, layout=row)
        self.off = self.button("Kikapcsolás", lambda: (self.win.set_cfg(backup_dir=""), self.show_backup()), I.CLOSE, layout=row)
        v = self.card("Kapcsolat AI-asszisztenssel", "Például a Muse így közvetlenül olvashatja az adataidat, de módosítani semmit sem tud. Amit lekér, az az asszisztens cégéhez kerül, ezért csak azt pipáld be, amit megosztanál. Útvonalat és megjegyzést soha nem adunk ki.", True)
        self.gate = SwitchButton(self.host)
        self.gate.setOnText("A kapu nyitva")
        self.gate.setOffText("A kapu zárva")
        self.gate.setChecked(cfg["gate"])
        self.gate.checkedChanged.connect(self.set_gate)
        v.addWidget(self.gate)
        self.parts = {}
        for k, (name, _, _) in gate.SECTIONS.items():
            c = self.parts[k] = CheckBox(name, self.host)
            c.setChecked(k in cfg["gate_parts"])
            c.toggled.connect(lambda _: (self.win.set_cfg(gate_parts=[x for x, b in self.parts.items() if b.isChecked()]), self.show_gate()))
            v.addWidget(c)
        self.gate_note = self.note(v, "")
        row = Bar()
        v.addLayout(row)
        self.funnel = self.button("Funnel bekapcsolása", self.open_funnel, I.GLOBE, True, layout=row)
        self.button("Állapot frissítése", self.look_gate, I.SYNC, layout=row)
        row = Bar()
        v.addLayout(row)
        self.button("Kulcs másolása", self.copy_key, I.COPY, layout=row)
        self.button("Leírás másolása", lambda: (QApplication.clipboard().setText(gate.guide(self.tail.get("url"))), info(self, "Másolva. Illeszd be az asszisztensnek.")), I.CHAT, layout=row)
        self.button("Új kulcs", self.new_key, I.ROTATE, layout=row)
        self.tail, self.asked = {}, False
        v = self.card("Az asszisztens helyi modellje", "Ezzel a telefonos asszisztens szabad kérdésekre is válaszol. Minden ezen a gépen fut, a kérdés és az adataid nem kerülnek az internetre. Csak akkor válaszol, ha a gép be van kapcsolva és fut a program. 10 perc tétlenség után elengedi a videokártyát.", True)
        self.brain = SwitchButton(self.host)
        self.brain.setOnText("Válaszolhat a telefonnak")
        self.brain.setOffText("Kikapcsolva")
        self.brain.setChecked(cfg["brain"])
        self.brain.checkedChanged.connect(self.set_brain)
        v.addWidget(self.brain)
        self.brain_note = self.note(v, "")
        self.brain_pick = combo(self.host, [(k, f"{m[0]} ({num(m[3] / 1e9)} GB)") for k, m in brain.MODELS.items()], cfg["brain_model"] or next(iter(brain.MODELS)), lambda _: self.show_brain())
        self.grid(v, [("Modell", self.brain_pick)], 2)
        row = Bar()
        v.addLayout(row)
        self.brain_get = self.button("Letöltés", self.get_brain, I.DOWNLOAD, True, layout=row)
        self.brain_stop = self.button("Megszakítás", lambda: setattr(self.win.brain, "quit", True), I.CLOSE, layout=row)
        self.brain_del = self.button("Törlés a gépről", self.del_brain, I.DELETE, layout=row)
        row = QHBoxLayout()
        v.addLayout(row)
        self.brain_q = LineEdit(self.host)
        self.brain_q.setPlaceholderText("Próbáld ki: Hogy haladok a futással?")
        self.brain_q.setMaxLength(600)
        self.brain_q.returnPressed.connect(self.try_brain)
        row.addWidget(self.brain_q, 1)
        self.brain_try = self.button("Kérdezek", self.try_brain, I.SEND, layout=row)
        self.brain_a = self.note(v, "")
        self.hw, self.brain_error, self.asking = None, "", False
        self.brain_tick = QTimer(self, interval=1000)
        self.brain_tick.timeout.connect(self.show_brain)
        self.show_brain()
        v = self.card("Verzió és frissítés")
        self.version = self.note(v, "")
        row = QHBoxLayout()
        v.addLayout(row)
        self.upd = self.button("Frissítés keresése", lambda: win.run_update() if win.new else win.find_update(), I.UPDATE, layout=row)
        row.addStretch(1)
        self.look = SwitchButton(self.host)
        self.look.setOnText("Magától keresi az új verziót a GitHubon")
        self.look.setOffText("Csak gombnyomásra keres új verziót")
        self.look.setChecked(cfg["update_check"])
        self.look.checkedChanged.connect(lambda on: self.win.set_cfg(update_check=on))
        v.addWidget(self.look)
        v = self.card("Adatok és licencek", f"Az adataid itt vannak: {paths.data_dir()}.\nFelhasznált nyílt forrású elemek: PySide6 (LGPLv3), PySide6-Fluent-Widgets (GPLv3, nem kereskedelmi használatra), Leaflet (BSD-2), Apache ECharts (Apache-2.0), segno (BSD-3). Időjárás: Open-Meteo.com (CC BY 4.0). Térkép: © OpenStreetMap közreműködői. Termékadatok: Open Food Facts (ODbL).")
        row = QHBoxLayout()
        v.addLayout(row)
        self.button("Mappa megnyitása", lambda: QDesktopServices.openUrl(QUrl.fromLocalFile(str(paths.data_dir()))), I.FOLDER, layout=row)
        row.addStretch(1)
        self.note(self.col, DISCLAIMER)
        self.col.addStretch(1)

    # --- helyi modell ---
    def set_brain(self, on):
        self.win.set_cfg(brain=on)
        if on and not self.hw:
            self.look_brain()
        elif not on:
            background(self.win.brain.rest, lambda r, e: None)
        self.show_brain()

    def look_brain(self, then=None):
        self.brain_error, self.hw = "", None

        def done(r, e):
            self.hw, self.brain_error = r, f"A motort most nem sikerült letölteni: {e}" if e else ""
            if r and r["best"] and not self.win.cfg["brain_model"]:
                self.brain_pick.setCurrentIndex(list(brain.MODELS).index(r["best"]))
            self.show_brain()
            if r and then:
                then()
        background(self.win.brain.look, done)
        self.brain_note.setText("Megnézem, mit bír a géped…")

    def get_brain(self):
        if not self.hw:
            return self.look_brain(self.get_brain)
        code = self.brain_pick.currentData()

        def done(_, e):
            self.brain_error = "" if not e or self.win.brain.quit else f"Nem sikerült letölteni: {e}"
            self.win.set_cfg()  # a kiválasztott modell mentése
            self.show_brain()
        self.brain_error = ""
        background(lambda: self.win.brain.get(code), done)
        self.brain_tick.start()

    def del_brain(self):
        if confirm(self, "Törlöd a modellt a gépről?", "Az értékeléseid megmaradnak, a modellt később újra letöltheted.", "Törlés"):
            self.win.set_cfg(brain_model="")
            background(self.win.brain.delete, lambda r, e: self.show_brain())

    def try_brain(self):
        q = self.brain_q.text().strip()
        if not q or self.asking:
            return

        def done(r, e):
            self.asking = False
            self.brain_a.setText(e or r["answer"] + ("\nEllenőrizd: olyan szám is van benne, amit nem találok az adataidban." if r["doubt"] else ""))
            self.show_brain()
        self.asking = True
        self.brain_a.setText("Gondolkodik…")
        self.show_brain()
        background(lambda: self.win.brain.ask(q), done)

    def show_brain(self):
        b, c = self.win.brain, self.win.cfg
        ready, pct, pick = b.ready(), b.pct, self.brain_pick.currentData()
        if pct is None:
            self.brain_tick.stop()
        hw = ""
        if self.hw:
            g = max(self.hw["gpus"], key=lambda x: x[1], default=None)
            hw = (f"Videokártya: {g[0]} ({num(g[1] / 1024, 0)} GB)" if g else "Videokártyát nem találtam, a processzoron lassabb lesz") + f", memória: {num(self.hw['ram'] / 1024, 0)} GB. "
            hw += f"Ajánlott: {brain.MODELS[self.hw['best']][0]}. " if self.hw["best"] else "Ehhez a géphez ezek a modellek túl nagyok lehetnek. "
        n = len(brain.cards(self.win.st.db))
        s = self.brain_error or (f"Letöltés: {pct}%" if pct is not None else f"Kész: {brain.MODELS[c['brain_model']][0]}." if ready else "A modell még nincs letöltve.")
        self.brain_note.setText(f"{hw}{s}" + (f" {n} értékelt válaszból tanul." if n else " A telefonon a Coach → Tanítás fülön taníthatod."))
        self.brain_get.setVisible(pct is None and not (ready and pick == c["brain_model"]))
        self.brain_stop.setVisible(pct is not None)
        self.brain_del.setVisible(pct is None and ready)
        self.brain_try.setEnabled(ready and c["brain"] and not self.asking)

    # --- kapu ---
    def set_gate(self, on):
        c = self.win.cfg
        self.win.set_cfg(gate=on, gate_key=c["gate_key"] or gate.new_key())
        self.win.gate.start()
        self.show_gate()
        if on:
            self.look_gate()

    def look_gate(self):
        c = self.win.cfg
        background(lambda: gate.look(c["gate_port"], c["port"]), lambda r, e: (setattr(self, "tail", r or {}), self.show_gate()))

    def show_gate(self):
        c, g, t = self.win.cfg, self.win.gate, self.tail
        if t.get("leak"):
            s = "Figyelem: a Funnel most a szinkront teszi ki az internetre. Nyiss egy rendszergazdai parancssort, és futtasd: tailscale funnel reset"
        elif not c["gate"]:
            s = "Kikapcsolva minden kérést elutasít."
        elif g.error:
            s = g.error
        elif not c["gate_parts"]:
            s = "Pipáld be, mit olvashat az asszisztens."
        elif not t:
            s = "Állapot ellenőrzése…"
        elif not t["installed"]:
            s = "Ezen a gépen nem találom a Tailscale-t."
        elif not t["open"]:
            s = "Még nem érhető el az internetről. Kapcsold be a Funnelt: a megnyíló ablak elsőre egy linket ad, ott hagyd jóvá, aztán frissítsd az állapotot."
        else:
            s = f"Elérhető itt: {t['url']}\n" + (f"Utoljára lekérte: {g.last:%H:%M}" if g.last else "Az asszisztens még nem jelentkezett.")
        self.gate_note.setText(s)
        self.funnel.setVisible(bool(c["gate"] and c["gate_parts"] and not g.error and t.get("installed") and not t.get("open") and not t.get("leak")))

    def open_funnel(self):
        if not gate.open_funnel(self.win.cfg["gate_port"]):
            info(self, "Nem indult el a Tailscale parancsa.", False)

    def copy_key(self):
        if not self.win.cfg["gate_key"]:
            return info(self, "Előbb nyisd ki a kaput.", False)
        QApplication.clipboard().setText(self.win.cfg["gate_key"])
        info(self, "A kulcs a vágólapon van. Csak az asszisztens biztonságos mezőjébe illeszd be, a csevegésbe ne.")

    def new_key(self):
        if confirm(self, "Új kulcsot kérsz?", "A régi kulcs azonnal érvénytelen lesz, az asszisztensnél az újat kell megadnod.", "Új kulcs"):
            self.win.set_cfg(gate_key=gate.new_key())
            self.copy_key()

    def show_backup(self):
        c = self.win.cfg
        self.saved.setText((f"Mappa: {c['backup_dir']}. " + (f"Utolsó mentés: {views.hu(c['backup_done'])}" if c["backup_done"] else "Még nem készült mentés.")) if c["backup_dir"] else "Nincs beállítva mappa.")
        self.off.setVisible(bool(c["backup_dir"]))

    def pick_folder(self):
        if d := QFileDialog.getExistingDirectory(self, "Hova készüljön a mentés?", self.win.cfg["backup_dir"]):
            self.win.set_cfg(backup_dir=d, backup_done="")
            self.backup_now()

    def backup_now(self):
        if not self.win.cfg["backup_dir"]:
            return self.pick_folder()

        def done(p, e):
            if e:
                return info(self, f"A mentés nem sikerült: {e}", False)
            self.win.set_cfg(backup_done=today())
            self.show_backup()
            info(self, f"Elmentve: {p.name}")
        background(lambda: backup.run(paths.data_dir() / "runnerapp.db", self.win.cfg["backup_dir"]), done)

    def restore(self):
        f, _ = QFileDialog.getOpenFileName(self, "Melyik mentést állítsam vissza?", self.win.cfg["backup_dir"], "RunnerAPP-mentés (*.db)")
        if not f or not confirm(self, "Visszaállítod ezt a mentést?", "A program most kilép. A következő indításkor a mentés adatai töltődnek be, a mostaniak pedig megmaradnak „runnerapp-visszaallitas-elott.db” néven. Ami a telefonon van, az a következő szinkronnál visszakerül ide.", "Visszaállítás"):
            return
        try:
            backup.stage(f, paths.data_dir())
        except (ValueError, OSError) as e:
            return info(self, f"Nem sikerült: {e}", False)
        QApplication.quit()

    def set_scheme(self, x):
        self.win.set_cfg(scheme=x)
        self.win.apply_theme()

    def show_update(self):
        w = self.win
        self.version.setText(f"RunnerAPP {update.VERSION}" + (f" · {w.busy}" if w.busy else f" · Elérhető: {w.new['version']}" if w.new else ""))
        self.upd.setText(f"Frissítés erre: {w.new['version']}" if w.new else "Frissítés keresése")
        self.upd.setEnabled(not w.busy)

    def refresh(self, keep=False):
        self.show_update()
        self.show_backup()
        self.show_gate()
        if self.win.cfg["gate"] and not self.asked:
            self.asked = True
            self.look_gate()
        port = self.win.cfg["port"]
        self.addr.setText("\n".join(f"http://{a}:{port}" + ("   (Tailscale)" if a.startswith("100.") else "") for a in addresses()) or f"http://(a gép címe):{port}")
        self.show_sync()

    def show_sync(self):
        err, last, port = self.win.server_error, self.win.last_sync, self.win.cfg["port"]
        shut = not err and not last and not firewall.allowed(port)
        self.wall.setVisible(shut)
        self.qr.setText("Új telefon párosítása" if last else "QR-kód megjelenítése")
        if err:
            self.sync.show_state("bad", "A szinkronizálás nem működik")
        elif shut:
            self.sync.show_state("bad", "A Windows tűzfala nem engedi be a telefont")
        elif last:
            self.sync.show_state("ok", f"Sikeres szinkronizálás: {views.rel(last[:10])} {last[11:]}")
        else:
            self.sync.show_state("wait", "Még nem jelentkezett be a telefon")
        self.status.setText(err or ("Az alábbi gomb csak az otthoni hálózatról és a Tailscale felől engedi be." if shut else "A telefon párosítva van, a szinkronizálás magától megy." if last else "A szerver fut, olvasd be a QR-kódot a telefonnal."))

    def set_auto(self, on):
        if not autostart.set_enabled(on):
            info(self, "Ez csak Windowson állítható be.", False)
        self.win.set_cfg(autostart=on)

    def set_theme(self, t):
        self.win.set_cfg(theme=t)
        self.win.apply_theme()
