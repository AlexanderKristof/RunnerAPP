"""Edzés: heti terv, sablonszerkesztő, naplózott edzések, gyakorlatok."""
import pathlib

from PySide6.QtCore import Qt
from PySide6.QtWidgets import QFileDialog, QGridLayout, QWidget
from qfluentwidgets import BodyLabel, CaptionLabel, CardWidget, FluentIcon as I, ListWidget, SearchLineEdit, SmoothScrollArea, StrongBodyLabel, SubtitleLabel, TransparentToolButton

from .. import views
from ..core import conf, plan, planfile, profile
from ..core.util import add_days
from ..store import js, monday, today
from .common import Picker, Split, Tab, Tabs, Web, ask_text, combo, confirm, dbl, fill, info, selected, spin, table

STATUS = {"done": "kész", "moved": "áttéve", "missed": "kimaradt"}


class PlanTab(Tab):
    def __init__(self, page):
        super().__init__(page)
        self.start = monday()
        for icon, tip, f in ((I.LEFT_ARROW, "Előző hét", lambda: self.move(-7)), (I.RIGHT_ARROW, "Következő hét", lambda: self.move(7))):
            b = TransparentToolButton(icon, self)
            b.setToolTip(tip)
            b.clicked.connect(f)
            self.bar.addWidget(b)
        self.label = SubtitleLabel("", self)
        self.bar.addWidget(self.label)
        self.bar.addStretch(1)
        self.button("Excel-terv", self.load, I.FOLDER)
        self.button("Terv készítése", self.generate, I.SYNC, True)
        area = SmoothScrollArea(self)
        area.setWidgetResizable(True)
        area.setStyleSheet("QScrollArea,QScrollArea>QWidget>QWidget{border:none;background:transparent}")
        self.host = QWidget(area)
        self.grid, self.shape = QGridLayout(self.host), None
        self.grid.setContentsMargins(0, 0, 8, 0)
        self.grid.setSpacing(6)
        area.setWidget(self.host)
        self.box.addWidget(area, 1)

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
            self.start = monday(max(today(), p["days"][0]["date"]) if p["days"][-1]["date"] >= today() else p["days"][-1]["date"])
            info(self, "A terv bekerült a naptárba és az étrendbe.")
            self.refresh()

    def set_day(self, d, value, km):
        kind, x = value.split(":", 1)
        if kind == "RUN":
            s = self.st.snapshot()
            self.st.set_plan_day(d["date"], "RUN", None, plan.build_run(x, km, profile.pace_zones(s.est_5k()), s.bounds))
        else:
            self.st.set_plan_day(d["date"], kind, x or None)
        self.refresh()

    def swap(self, a, b):
        for d, x in ((b["date"], a), (a["date"], b)):
            self.st.set_plan_day(d, x["type"], x["template_id"], js(x["run_plan"]))
        self.refresh()

    def layout_shape(self):
        """(oszlopok száma, a vezérlők a szöveg alá kerülnek-e) az ablak szélességéből"""
        cols = 2 if self.width() >= 1350 else 1
        return cols, self.width() / cols < 700

    def resizeEvent(self, e):
        super().resizeEvent(e)
        if self.shape and self.shape != self.layout_shape():
            self.refresh()

    def refresh(self, keep=False):
        self.shape = cols, narrow = self.layout_shape()
        while self.grid.count():
            i = self.grid.takeAt(0)
            if i.widget():
                i.widget().hide()
                i.widget().deleteLater()
        self.label.setText(f"{views.hu(self.start)} – {views.hu(add_days(self.start, 6))}" + (" · ez a hét" if self.start == monday() else ""))
        tn = views.templates(self.st)
        have = {d["date"]: d for d in self.st.week(self.start)}
        days = [have.get(x) or {"date": x, "type": "REST", "template_id": None, "run_plan": None, "status": "", "edited": 0} for x in (add_days(self.start, i) for i in range(7))]
        opts = [("REST:", "Pihenő")] + [(f"RUN:{k}", n) for k, n in views.run_types() if not conf.is_walk(k)] + [(f"WORKOUT:{k}", n) for k, n in sorted(tn.items(), key=lambda x: x[1])]
        for n, d in enumerate(days):
            rp = js(d["run_plan"]) or {}
            c = CardWidget(self.host)
            g = QGridLayout(c)
            g.setContentsMargins(16, 10, 12, 10)
            g.setColumnStretch(1, 1)
            name = StrongBodyLabel(views.cap(views.DAYS[n]), c)
            name.setFixedWidth(110)
            g.addWidget(name, 0, 0)
            g.addWidget(CaptionLabel(views.hu(d["date"]) + (" · ma" if d["date"] == today() else ""), c), 1, 0)
            t = views.plan_text(d, tn)
            g.addWidget(BodyLabel(t[0] + (f" · {STATUS[d['status']]}" if d["status"] in STATUS else ""), c), 0, 1)
            sub = CaptionLabel(" · ".join(x for x in t[1:] if x) or ("Kézzel módosítva" if d["edited"] else ""), c)
            sub.setWordWrap(True)
            g.addWidget(sub, 1, 1)
            value = f"RUN:{rp.get('kind')}" if d["type"] == "RUN" else f"WORKOUT:{d['template_id']}" if d["type"] == "WORKOUT" else "REST:"
            km = rp.get("distance_km") or 5.0
            if d["type"] == "RUN" and rp.get("kind") != "INTERVAL":  # az intervall távja az ismétlésekből adódik
                g.addWidget(spin(c, km, 1, 60, 1, 0.5, " km", lambda v, d=d, x=value: self.set_day(d, x, v)), *((2, 0) if narrow else (0, 2, 2, 1)))
            box = combo(c, opts, value, lambda v, d=d, km=km: self.set_day(d, v, km))
            box.setMinimumWidth(190)
            g.addWidget(box, *((2, 1) if narrow else (0, 3, 2, 1)))
            sw = TransparentToolButton(I.DOWN, c)
            sw.setToolTip("Csere a következő nappal")
            sw.setEnabled(n < 6 and d["status"] != "done" and days[n + 1]["status"] != "done")
            if n < 6:
                sw.clicked.connect(lambda _=0, a=d, b=days[n + 1]: self.swap(a, b))
            g.addWidget(sw, *((0, 2, 2, 1) if narrow else (0, 4, 2, 1)))
            self.grid.addWidget(c, n % 4 if cols == 2 else n, n // 4 if cols == 2 else 0)
        self.grid.setRowStretch(7, 1)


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
        self.t = table(self, ["Gyakorlat", "Sorozat", "Ism. min.", "Ism. max.", "RIR", "Pihenő (mp)", "Szuperszett", "Megjegyzés"])
        self.t.cellChanged.connect(self.edited)
        row.addWidget(self.t)
        self.ids = []

    @property
    def cur(self):
        i = self.list.currentRow()
        return self.ids[i] if 0 <= i < len(self.ids) else None

    def refresh(self, keep=False, sel=None):
        sel = sel or self.cur
        ts = self.st.db.rows("workout_templates", "name")
        self.list.blockSignals(True)
        self.list.clear()
        self.ids = [t["id"] for t in ts]
        self.list.addItems([t["name"] for t in ts])
        self.list.setCurrentRow(self.ids.index(sel) if sel in self.ids else 0 if ts else -1)
        self.list.blockSignals(False)
        self.items()

    def rows(self):
        return self.st.db.rows("template_items", "position", template_id=self.cur) if self.cur else []

    def items(self):
        ex = {e["id"]: e["name"] for e in self.st.db.rows("exercises")}
        fill(self.t, [(i["id"], [ex.get(i["exercise_id"], "Törölt gyakorlat")] + [i[c] for c in self.COLS]) for i in self.rows()], range(1, 8))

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
