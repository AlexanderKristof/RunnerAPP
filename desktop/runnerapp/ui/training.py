"""Edzés: heti terv, sablonszerkesztő, naplózott edzések, gyakorlatok."""
import datetime as dt
import pathlib
import re

from PySide6.QtCore import Qt, QTimer, Signal
from PySide6.QtGui import QColor
from PySide6.QtWidgets import QFileDialog, QFrame, QGridLayout, QListWidgetItem, QVBoxLayout, QWidget
from qfluentwidgets import (BodyLabel, CaptionLabel, FluentIcon as I, IconWidget, ListWidget, SearchLineEdit, SimpleCardWidget, SmoothScrollArea, StrongBodyLabel, SubtitleLabel, TitleLabel,
                            TransparentToolButton)

from .. import views
from ..core import conf, plan, planfile, profile
from ..core.util import add_days, num, rint
from ..store import js, monday, today
from . import theme
from .common import Bar, Form, Picker, Split, Tab, Tabs, Web, ask_text, combo, confirm, dbl, fill, info, line, selected, spin, table

STATUS = {"done": "kész", "moved": "áttéve", "missed": "kimaradt"}
LIFT = I.TILES


def _field(label, w):
    """Felirat és mező egyben, hogy együtt lehessen elrejteni."""
    f = QWidget()
    v = QVBoxLayout(f)
    v.setContentsMargins(0, 0, 0, 0)
    v.setSpacing(4)
    v.addWidget(BodyLabel(label, f))
    v.addWidget(w)
    return f


class DayTile(QFrame):
    """Egy nap a heti naptárban: csak a dátum és a lényeg; kattintásra nyílnak a részletek."""
    clicked = Signal()

    def __init__(self, parent, d, tn, on):
        super().__init__(parent)
        c, now, rp = theme.colors(), d["date"] == today(), js(d["run_plan"]) or {}
        self.setObjectName("day")
        self.setCursor(Qt.CursorShape.PointingHandCursor)
        self.setFocusPolicy(Qt.FocusPolicy.TabFocus)
        fill = f"qlineargradient(x1:0,y1:0,x2:1,y2:1,stop:0 {c['strong']},stop:1 {c['strong2']})" if now else c["card"]
        edge = c["primary"] if on else "transparent" if now else c["card2"]
        self.setStyleSheet(f"#day{{background:{fill};border:2px solid {edge};border-radius:14px}}#day:hover,#day:focus{{border-color:{c['primary']}}}")
        run, extra = d["type"] == "RUN", d["type"] == "RUN" and d["template_id"] in tn
        kind = conf.run_type(rp.get("kind") or "EASY")
        main = f"{num(rp['distance_km'])} km" if run and rp.get("distance_km") else "Futás" if run else tn.get(d["template_id"], "Edzés").split(" – ")[0] if d["type"] == "WORKOUT" else "Pihenő"
        sub = "+ edzés" if extra else views.cap(kind["name"]) if run and kind["code"] != "EASY" else ""
        done = d["status"] == "done"
        v = QVBoxLayout(self)
        v.setContentsMargins(6, 12, 6, 12)
        v.setSpacing(4)
        name = "Ma" if now else views.cap(views.DAYS[dt.date.fromisoformat(d["date"]).weekday()])
        icon = IconWidget(self)
        icon.setFixedSize(22, 22)
        i = I.ACCEPT if done else I.SPEED_HIGH if run else LIFT if d["type"] == "WORKOUT" else I.CAFE
        icon.setIcon(i.icon(color=QColor("#ffffff" if now else "#27c24c" if done else c["primary"])))
        texts = [CaptionLabel(name, self), TitleLabel(str(int(d["date"][8:])), self), StrongBodyLabel(main, self), CaptionLabel(sub, self)]
        for x in texts:
            x.setAlignment(Qt.AlignmentFlag.AlignCenter)
            x.setAttribute(Qt.WidgetAttribute.WA_TransparentForMouseEvents)
            if now:
                x.setTextColor(QColor("white"), QColor("white"))
        texts[2].setWordWrap(True)
        v.addWidget(texts[0])
        v.addWidget(texts[1])
        v.addWidget(icon, 0, Qt.AlignmentFlag.AlignHCenter)
        v.addWidget(texts[2])
        v.addWidget(texts[3])
        v.addStretch(1)
        self.setAccessibleName(f"{name}, {views.hu(d['date'])}: {views.plan_text(d, tn)[0]}" + (", kész" if done else ""))

    def mouseReleaseEvent(self, e):
        if e.button() == Qt.MouseButton.LeftButton and self.rect().contains(e.position().toPoint()):
            self.clicked.emit()

    def keyPressEvent(self, e):
        if e.key() in (Qt.Key.Key_Return, Qt.Key.Key_Enter, Qt.Key.Key_Space):
            self.clicked.emit()
        else:
            super().keyPressEvent(e)


class PlanTab(Tab):
    """Heti naptár, alatta a kiválasztott nap részletei. A kijelölés alapból a mai nap, és éjfélkor vele lép tovább."""

    def __init__(self, page):
        super().__init__(page)
        self.start, self.sel, self.asked = monday(), None, today()
        for icon, tip, f in ((I.LEFT_ARROW, "Előző hét", lambda: self.move(-7)), (I.RIGHT_ARROW, "Következő hét", lambda: self.move(7))):
            b = TransparentToolButton(icon, self)
            b.setToolTip(tip)
            b.clicked.connect(f)
            self.bar.addWidget(b)
        self.label = SubtitleLabel("", self)
        self.bar.addWidget(self.label)
        self.now = self.button("Ma", self.go_today, I.HOME)
        self.bar.addStretch(1)
        self.button("Excel-terv", self.load, I.FOLDER)
        self.button("Terv készítése", self.generate, I.SYNC, True)
        area = SmoothScrollArea(self)
        area.setWidgetResizable(True)
        area.setStyleSheet("QScrollArea,QScrollArea>QWidget>QWidget{border:none;background:transparent}")
        self.host = QWidget(area)
        self.grid, self.shape = QGridLayout(self.host), None
        self.grid.setContentsMargins(0, 4, 8, 0)
        self.grid.setSpacing(8)
        area.setWidget(self.host)
        self.box.addWidget(area, 1)

    def go_today(self):
        self.start, self.sel = monday(), None
        self.refresh()

    def move(self, n):
        self.start = add_days(self.start, n)
        self.refresh()

    def generate(self):
        w = self.st.generate_week(self.start)
        info(self, "Elkészült a heti terv. A kézzel módosított napok megmaradtak." if w else "Előbb töltsd ki a profilodat és a célodat.", bool(w))
        self.refresh()

    def load(self):
        f, _ = QFileDialog.getOpenFileName(self, "Melyik tervet olvassam be?", "", "Excel-táblázat (*.xlsx)")
        if f:
            self.load_file(f)

    def load_file(self, f):
        try:
            p = planfile.parse(planfile.read(pathlib.Path(f).read_bytes()))
        except (ValueError, OSError) as e:
            return info(self, f"Nem sikerült: {e}", False)
        text = "\n".join(planfile.summary({"data": p, "today": today()}))
        if not p["days"]:
            return info(self, text, False)
        if confirm(self, "Beolvassam ezt a tervet?", text + "\n\nAz érintett napok mostani terve és étrendje erre cserélődik. Az elvégzett napok megmaradnak.", "Beolvasás"):
            self.st.import_plan(p)
            self.sel = None
            self.start = monday(max(today(), p["days"][0]["date"]) if p["days"][-1]["date"] >= today() else p["days"][-1]["date"])
            info(self, "A terv bekerült a naptárba és az étrendbe.")
            self.refresh()

    def set_day(self, d, value, km=None, pace=None, hr=None, note=None, extra=None):
        """value: „RUN:fajta”, „WORKOUT:sablon” vagy „REST:”; extra: edzés a futás mellé."""
        kind, x = value.split(":", 1)
        rp = None
        if kind == "RUN":
            s, old = self.st.snapshot(), js(d.get("run_plan")) or {}
            new = plan.build_run(x, km or old.get("distance_km") or 5.0, profile.pace_zones(s.est_5k()), s.bounds)
            rp = {**old, "distance_km": km or old["distance_km"]} if old.get("kind") == x else new
            rp.update({k: v for k, v in (("pace", pace), ("hr", hr), ("note", note)) if v is not None})
        self.st.edit_plan_day(d["date"], kind, extra if kind == "RUN" else x or None, rp)
        self.refresh()

    def swap(self, a, b):
        for d, x in ((b["date"], a), (a["date"], b)):
            self.st.set_plan_day(d, x["type"], x["template_id"], js(x["run_plan"]))
        self.sel = b["date"]
        self.refresh()

    def ask_swap(self, d, others):
        tn = views.templates(self.st)
        w = Picker(self.window(), "Melyik nappal cseréljem?", [(o, f"{views.cap(views.DAYS[dt.date.fromisoformat(o['date']).weekday()])} · {views.plan_text(o, tn)[0]}") for o in others])
        if w.exec():
            self.swap(d, w.value())

    def edit(self, d):
        w = self.editor(d)
        if w.exec():
            self.save_edit(d, w)

    def editor(self, d):
        tn, rp = sorted(views.templates(self.st).items(), key=lambda x: x[1]), js(d["run_plan"]) or {}
        s = self.st.snapshot()
        zones, clock = profile.pace_zones(s.est_5k()), lambda p: f"{views.pace(p[0])}–{views.pace(p[1])}"
        kinds = [("REST:", "Pihenő")] + [(f"RUN:{k}", n) for k, n in views.run_types() if not conf.is_walk(k)] + [(f"WORKOUT:{k}", n) for k, n in tn]
        kind = combo(None, kinds, f"RUN:{rp.get('kind')}" if d["type"] == "RUN" else f"WORKOUT:{d['template_id']}" if d["type"] == "WORKOUT" else "REST:")
        km = spin(None, rp.get("distance_km") or 5.0, 1, 60, 1, 0.5, " km")
        pace, hr = line(clock(rp["pace"]) if rp.get("pace") else "", "6:30–6:50"), line("–".join(str(rint(x)) for x in rp.get("hr") or []), "125–145")
        extra, note = combo(None, [(None, "Nincs")] + tn, d["template_id"] if d["type"] == "RUN" else None), line(rp.get("note") or "")
        run = [_field("Táv", km), _field("Tempó percben, kilométerenként", pace), _field("Pulzus", hr), _field("Edzés a futás mellé", extra), _field("Megjegyzés", note)]

        def check(f):
            if kind.currentData().startswith("RUN:"):
                if not planfile.pace_in(pace.text()):
                    return "A tempót így írd be: 6:30–6:50"
                g = re.fullmatch(r"\s*(\d{2,3})\s*[-–]\s*(\d{2,3})\s*", hr.text())
                if not g or not 60 <= int(g[1]) < int(g[2]) <= 230:
                    return "A pulzust így írd be: 125–145"
        w = Form(self.window(), f"{views.cap(views.hu(d['date']))} módosítása", [("kind", "Mi legyen aznap?", kind)] + [(str(i), "", x) for i, x in enumerate(run)], check)

        def show(fill=True):
            k = kind.currentData()
            for i, x in enumerate(run):
                x.setVisible(k.startswith("RUN:") and not (i == 0 and k == "RUN:INTERVAL"))
            if fill and k.startswith("RUN:"):
                c = conf.run_type(k[4:])
                same = rp.get("kind") == k[4:]
                pace.setText(clock(rp["pace"] if same and rp.get("pace") else zones[c["pace"]]))
                hr.setText("–".join(str(rint(x)) for x in (rp["hr"] if same and rp.get("hr") else profile.hr_band(k[4:], s.bounds))))
        kind.currentIndexChanged.connect(lambda _: show())
        show(not rp)
        w.v = dict(kind=kind, km=km, pace=pace, hr=hr, extra=extra, note=note)
        return w

    def save_edit(self, d, w):
        v = w.v
        run = v["kind"].currentData().startswith("RUN:")
        self.set_day(d, v["kind"].currentData(), v["km"].value() if v["kind"].currentData() != "RUN:INTERVAL" else None, planfile.pace_in(v["pace"].text()) if run else None,
                     [int(x) for x in re.findall(r"\d+", v["hr"].text())] if run else None, v["note"].text().strip() if run else None, v["extra"].currentData())

    def layout_shape(self):
        """Hány nap fér egymás mellé"""
        return 7 if self.width() >= 700 else 4

    def resizeEvent(self, e):
        super().resizeEvent(e)
        if self.shape and self.shape != self.layout_shape():
            self.refresh()

    def pick(self, date):
        self.sel = None if date == today() else date
        self.refresh()

    def refresh(self, keep=False):
        if self.asked != today():  # új nap: a naptár vele lép
            self.start, self.sel, self.asked = monday(), None, today()
        self.shape = cols = self.layout_shape()
        while self.grid.count():
            i = self.grid.takeAt(0)
            if i.widget():
                i.widget().hide()
                i.widget().deleteLater()
        end = add_days(self.start, 6)
        self.label.setText(f"{views.hu(self.start)} – {views.hu(end)}" + (" · ez a hét" if self.start == monday() else ""))
        self.now.setVisible(self.start != monday())
        tn = views.templates(self.st)
        have = {d["date"]: d for d in self.st.week(self.start)}
        days = [have.get(x) or {"date": x, "type": "REST", "template_id": None, "run_plan": None, "status": "", "edited": 0} for x in (add_days(self.start, i) for i in range(7))]
        cur = self.sel if self.sel and self.start <= self.sel <= end else today() if self.start == monday() else self.start
        self.tiles = {}
        for c in range(7):
            self.grid.setColumnStretch(c, 1 if c < cols else 0)
        for n, d in enumerate(days):
            t = self.tiles[d["date"]] = DayTile(self.host, d, tn, d["date"] == cur)
            t.clicked.connect(lambda x=d["date"]: QTimer.singleShot(0, lambda: self.pick(x)))
            self.grid.addWidget(t, n // cols, n % cols)
        self.detail = self.day_card(next(d for d in days if d["date"] == cur), days, tn)
        self.grid.addWidget(self.detail, 2, 0, 1, cols)
        for r in range(4):
            self.grid.setRowStretch(r, int(r == 3))

    def day_card(self, d, days, tn):
        rp, t = js(d["run_plan"]) or {}, views.plan_text(d, tn)
        c = SimpleCardWidget(self.host)
        v = QVBoxLayout(c)
        v.setContentsMargins(20, 16, 20, 16)
        v.setSpacing(10)
        when = views.cap(views.DAYS[dt.date.fromisoformat(d["date"]).weekday()]) + f", {views.hu(d['date'])}" + (" · ma" if d["date"] == today() else "")
        v.addWidget(CaptionLabel(when + (f" · {STATUS[d['status']]}" if d["status"] in STATUS else ""), c))
        head = SubtitleLabel(t[0], c)
        head.setWordWrap(True)
        v.addWidget(head)
        if d["type"] == "RUN":
            row = Bar(gap=32)
            for label, x in (("Táv", rp.get("distance_km") and f"{num(rp['distance_km'])} km"), ("Tempó", rp.get("pace") and f"{views.pace(rp['pace'][0])}–{views.pace(rp['pace'][1])} /km"), ("Pulzus", rp.get("hr") and f"{rint(rp['hr'][0])}–{rint(rp['hr'][1])}")):
                if x:
                    f = QWidget(c)
                    b = QVBoxLayout(f)
                    b.setContentsMargins(0, 0, 0, 0)
                    b.setSpacing(0)
                    b.addWidget(StrongBodyLabel(x, f))
                    b.addWidget(CaptionLabel(label, f))
                    row.addWidget(f)
            v.addLayout(row)
        for x in re.split(r"\.\s+", rp.get("note") or "") if d["type"] == "RUN" else []:
            if x.strip(" ."):
                w = BodyLabel("•  " + views.cap(x.strip(" .")), c)
                w.setWordWrap(True)
                v.addWidget(w)
        bar = Bar()
        self.button("Módosítás", lambda: self.edit(d), I.EDIT, True, bar)
        if d["type"] != "REST" and d["template_id"] in tn:
            self.button("Edzés megnyitása", lambda: (self.p.select("templates"), self.p.tab("templates").refresh(sel=d["template_id"])), I.VIEW, layout=bar)
        others = [x for x in days if x["date"] != d["date"] and x["date"] >= today() and x["status"] != "done"]
        if d["status"] != "done" and d["date"] >= today() and others:
            self.button("Csere másik nappal", lambda: self.ask_swap(d, others), I.SYNC, layout=bar)
        v.addLayout(bar)
        return c


class TemplateTab(Tab):
    COLS = ("sets", "rep_min", "rep_max", "rir", "rest_s", "superset_group", "note")

    def __init__(self, page):
        super().__init__(page)
        self.button("Új sablon", self.new, I.ADD, True)
        self.button("Másolat", self.copy, I.COPY)
        self.button("Átnevezés", self.rename, I.EDIT)
        self.button("Törlés", self.remove, I.DELETE)
        self.bar.addStretch(1)
        self.button("Gyakorlat", self.add_ex, I.ADD)
        self.button("Fel", lambda: self.shift(-1), I.UP)
        self.button("Le", lambda: self.shift(1), I.DOWN)
        self.button("Gyakorlat törlése", self.remove_ex, I.REMOVE)
        row = Split(self, 230)
        self.box.addWidget(row, 1)
        self.list = ListWidget(self)
        self.list.currentRowChanged.connect(lambda _: self.items())
        row.addWidget(self.list)
        side = QWidget(self)
        v = QVBoxLayout(side)
        v.setContentsMargins(0, 0, 0, 0)
        self.head, self.sub = SubtitleLabel("", side), BodyLabel("", side)
        for x in (self.head, self.sub):
            x.setWordWrap(True)
            v.addWidget(x)
        self.t = table(side, ["Gyakorlat", "Sorozat", "Ismétlés, tól", "Ismétlés, ig", "Tartalék", "Pihenő (mp)", "Páros", "Megjegyzés"])
        for i, tip in ((1, "Hányszor csinálod meg"), (2, "Ennyi ismétlés a cél legalább"), (3, "Ha ennyi megvan minden sorozatban, jöhet nehezebb"), (4, "Hány ismétlés maradjon még benned a sorozat végén (RIR)"), (5, "Két sorozat között, másodpercben"), (6, "Az azonos betűjelű gyakorlatokat felváltva, pihenő nélkül végzed (szuperszett)")):
            self.t.horizontalHeaderItem(i).setToolTip(tip)
        self.t.cellChanged.connect(self.edited)
        v.addWidget(self.t, 1)
        row.addWidget(side)
        self.ids, self.days = [], {}

    @property
    def cur(self):
        i = self.list.currentRow()
        return self.ids[i] if 0 <= i < len(self.ids) else None

    def refresh(self, keep=False, sel=None):
        sel = sel or self.cur
        ts, self.days = self.st.db.rows("workout_templates", "name"), self.st.template_days()
        now, rest = [t for t in ts if t["id"] in self.days], [t for t in ts if t["id"] not in self.days]
        now.sort(key=lambda t: self.days[t["id"]][0])
        self.list.blockSignals(True)
        self.list.clear()
        self.ids = []
        for title, xs in (("A HETI TERVEDBEN", now), ("TOVÁBBI SABLONOK", rest)):
            for x in [None, *xs]:
                i = QListWidgetItem(x["name"] if x else title)
                if not x:
                    i.setFlags(Qt.ItemFlag.NoItemFlags)
                    f = i.font()
                    f.setPixelSize(11)
                    f.setBold(True)
                    i.setFont(f)
                if not x or xs is rest:  # ami most nincs a tervben, az halványabb
                    i.setForeground(QColor(theme.muted()))
                i.setToolTip(i.text())
                self.list.addItem(i)
                self.ids.append(x["id"] if x else None)
            if not xs and xs is now:
                i = QListWidgetItem("Most nincs benne edzés")
                i.setFlags(Qt.ItemFlag.NoItemFlags)
                i.setForeground(QColor(theme.muted()))
                self.list.addItem(i)
                self.ids.append(None)
        first = next((n for n, x in enumerate(self.ids) if x), -1)
        self.list.setCurrentRow(self.ids.index(sel) if sel and sel in self.ids else first)
        self.list.blockSignals(False)
        self.items()

    def rows(self):
        return self.st.db.rows("template_items", "position", template_id=self.cur) if self.cur else []

    def items(self):
        ex = {e["id"]: e["name"] for e in self.st.db.rows("exercises")}
        fill(self.t, [(i["id"], [ex.get(i["exercise_id"], "Törölt gyakorlat")] + [i[c] for c in self.COLS]) for i in self.rows()], range(1, 8))
        self.describe()

    def describe(self):
        t, its = self.cur and self.st.db.get("workout_templates", self.cur), self.rows()
        self.head.setText(t["name"] if t else "")
        mins = round(sum((i["sets"] or 0) * (45 + (i["rest_s"] or 0)) for i in its) / 300) * 5
        on = ", ".join(views.rel(x) for x in self.days.get(self.cur, []))
        self.sub.setText("\n".join(x for x in (f"{len(its)} gyakorlat · {sum(i['sets'] or 0 for i in its)} sorozat · kb. {mins} perc" if its else "Még nincs benne gyakorlat.", f"A tervben: {on}" if on else (t or {}).get("note")) if x))

    def edited(self, r, c):
        x = self.t.item(r, c)
        k, s = self.COLS[c - 1], x.text().strip()
        if k in ("superset_group", "note"):
            v = s or (None if k == "superset_group" else "")
        else:
            n = dbl(s)
            if (n is None or n < 0) and not (k == "rir" and not s) or (k == "sets" and n == 0):
                info(self, "Ide pozitív számot írj.", False)
                return self.items()
            v = None if n is None else int(n)
        self.st.db.put("template_items", {"id": x.data(Qt.ItemDataRole.UserRole), k: v})
        self.describe()

    def new(self):
        if n := ask_text(self, "Új sablon", "Név"):
            self.refresh(sel=self.st.db.put("workout_templates", {"name": n, "note": ""})["id"])

    def copy(self):
        if not self.cur:
            return
        t, its = self.st.db.get("workout_templates", self.cur), self.rows()
        n = self.st.db.put("workout_templates", {"name": t["name"] + " (másolat)", "note": t["note"]})
        for i in its:
            self.st.db.put("template_items", {k: v for k, v in i.items() if k not in ("id", "updated_at", "deleted")} | {"template_id": n["id"]})
        self.refresh(sel=n["id"])

    def rename(self):
        if self.cur and (n := ask_text(self, "Átnevezés", "Név", self.st.db.get("workout_templates", self.cur)["name"])):
            self.st.db.put("workout_templates", {"id": self.cur, "name": n})
            self.refresh()

    def remove(self):
        if self.cur and confirm(self, "Törlöd a sablont?", "A már naplózott edzéseid megmaradnak."):
            for i in self.rows():
                self.st.db.delete("template_items", i["id"])
            self.st.db.delete("workout_templates", self.cur)
            self.refresh()

    def add_ex(self):
        if not self.cur:
            return
        own = {e["code"] for e in self.st.db.rows("equipment") if e["owned"]}
        ex = sorted(self.st.db.rows("exercises"), key=lambda e: (not set(js(e["equipment"], [])) <= own, e["name"]))
        d = Picker(self.window(), "Gyakorlat hozzáadása", [(e, e["name"] + ("" if set(js(e["equipment"], [])) <= own else " (nincs hozzá eszközöd)")) for e in ex])
        if d.exec():
            e, tm = d.value(), d.value()["measure_type"] == "time"
            self.st.db.put("template_items", {"template_id": self.cur, "exercise_id": e["id"], "position": max([i["position"] for i in self.rows()] + [-1]) + 1, "sets": 3, "rep_min": 30 if tm else 8, "rep_max": 45 if tm else 12, "rir": 2, "rest_s": 90, "note": ""})
            self.items()

    def shift(self, d):
        rs, i = self.rows(), self.t.currentRow()
        if 0 <= i < len(rs) and 0 <= i + d < len(rs):
            rs[i], rs[i + d] = rs[i + d], rs[i]
            for n, r in enumerate(rs):
                if r["position"] != n:
                    self.st.db.put("template_items", {"id": r["id"], "position": n})
            self.items()

    def remove_ex(self):
        if i := selected(self.t):
            self.st.db.delete("template_items", i)
            self.items()


class ListWeb(Tab):
    """Bal oldalt lista, jobb oldalt a kiválasztott elem nézete."""

    def __init__(self, page, view, rows, hint):
        super().__init__(page)
        self.view, self.get, self.ids, self.all = view, rows, [], []
        self.q = SearchLineEdit(self)
        self.q.setPlaceholderText(hint)
        self.q.setMaximumWidth(320)
        self.q.textChanged.connect(lambda _: self.filter())
        self.bar.addWidget(self.q)
        self.bar.addStretch(1)
        row = Split(self, 300)
        self.box.addWidget(row, 1)
        self.list = ListWidget(self)
        self.list.currentRowChanged.connect(lambda _: self.show_one())
        row.addWidget(self.list)
        self.web = Web(self)
        self.web.link.connect(self.link)
        row.addWidget(self.web)

    def link(self, x):
        v, _, i = x.partition("/")
        if v == self.view and i in self.ids:
            self.list.setCurrentRow(self.ids.index(i))
        else:
            self.win.go(x, self)

    def select(self, i):
        self.q.clear()
        self.refresh()
        if i in self.ids:
            self.list.setCurrentRow(self.ids.index(i))

    def refresh(self, keep=False):
        self.all = self.get()
        self.filter(keep)

    def filter(self, keep=False):
        i = self.list.currentRow()
        cur, w = self.ids[i] if 0 <= i < len(self.ids) else None, self.q.text().lower().split()
        rs = [x for x in self.all if all(y in x[1].lower() for y in w)]
        self.list.blockSignals(True)
        self.list.clear()
        self.ids = [x[0] for x in rs]
        self.list.addItems([x[1] for x in rs])
        self.list.setCurrentRow(self.ids.index(cur) if cur in self.ids else 0 if rs else -1)
        self.list.blockSignals(False)
        self.show_one(keep)

    def show_one(self, keep=False):
        i = self.list.currentRow()
        self.web.show_cards(views.PAGES[self.view](self.st, self.ids[i]) if 0 <= i < len(self.ids) else [views.card(None, views.muted("Nincs találat."))], keep)


class TrainingPage(Tabs):
    title, icon = "Edzés", I.CALENDAR

    def __init__(self, win):
        super().__init__(win, "training", [("plan", "Heti terv", lambda: PlanTab(self)), ("templates", "Sablonok", lambda: TemplateTab(self)), ("sessions", "Edzésnapló", lambda: ListWeb(self, "workout", self.sessions, "Keresés az edzésekben")),
                                           ("exercises", "Gyakorlatok", lambda: ListWeb(self, "exercise", self.exercises, "Név vagy izomcsoport"))])

    def sessions(self):
        s, tn = self.st.snapshot(), views.templates(self.st)
        return [(x["id"], f"{views.cap(views.rel(x['date']))} · {tn.get(x['template_id'], 'Szabad edzés')}") for x in s.sessions if x["id"] in s.sets]

    def exercises(self):
        return [(e["id"], f"{e['name']} · {', '.join(views.MUSCLES.get(m, m) for m in js(e['primary_muscles'], []))}") for e in self.st.db.rows("exercises", "name")]
