"""Testreszabás: a Coach küszöbei és a program listái (típusok, étkezések, célok, zónák, …) a shared/coach/config.json leírása alapján.
Új küszöb vagy lista felvételéhez itt semmit nem kell módosítani."""
from PySide6.QtCore import Qt
from PySide6.QtWidgets import QStackedWidget
from qfluentwidgets import CaptionLabel, FluentIcon as I

from ..core import conf
from ..core.util import num
from .common import Bar, Form, Page, combo, confirm, dbl, fill, info, line, selected, table


def show(x):
    return num(x, 2) if isinstance(x, (int, float)) else x or ""


class CustomPage(Page):
    title, icon = "Testreszabás", I.DEVELOPER_TOOLS

    def __init__(self, win):
        super().__init__(win, "custom")
        bar = Bar()
        bar.setContentsMargins(24, 0, 24, 0)
        self.box.addLayout(bar)
        self.what = combo(self, [(("l", k), s["label"]) for k, s in conf.SPEC["lists"].items()] + [(("v", g["key"]), g["label"]) for g in conf.SPEC["groups"]], f=lambda _: self.refresh())
        self.what.setMinimumWidth(260)
        bar.addWidget(self.what)
        self.list_buttons = [self.button(t, f, i, layout=bar) for t, f, i in (("Új", self.new, I.ADD), ("Szerkesztés", self.edit, I.EDIT), ("Törlés", self.remove, I.DELETE), ("Fel", lambda: self.shift(-1), I.UP), ("Le", lambda: self.shift(1), I.DOWN))]
        self.button("Alapérték", self.reset, I.RETURN, layout=bar)
        self.hint = CaptionLabel("", self)
        self.hint.setWordWrap(True)
        self.hint.setContentsMargins(24, 0, 24, 0)
        self.box.addWidget(self.hint)
        self.body = QStackedWidget(self)
        self.body.setContentsMargins(24, 0, 24, 16)
        self.box.addWidget(self.body, 1)
        self.t, self.keys = None, []

    @property
    def cur(self):
        return self.what.currentData()

    def refresh(self, keep=False):
        kind, k = self.cur
        old, spec = self.t, None
        for b in self.list_buttons:
            b.setVisible(kind == "l")
        if kind == "v":
            keys = [x for x, s in conf.SPEC["values"].items() if s["group"] == k]
            self.t = table(self.body, ["Beállítás", "Érték", "Egység", "Alapérték", "Megengedett"], 0)
            fill(self.t, [(x, [(s := conf.SPEC["values"][x])["label"], num(conf.v(x), 2), s["unit"], num(s["value"], 2), f"{num(s['min'], 2)} – {num(s['max'], 2)}"]) for x in keys], (1,))
            self.t.cellChanged.connect(self.edited)
            self.hint.setText("Az Érték oszlopba duplán kattintva írhatsz. A Coach azonnal az új határokkal számol, a telefonon is.")
        else:
            spec = conf.SPEC["lists"][k]
            self.t = table(self.body, [f["label"] for f in spec["fields"]], 0)
            fill(self.t, [(x["code"], [self.cell(f, x.get(f["key"])) for f in spec["fields"]]) for x in conf.items(k)])
            self.t.cellDoubleClicked.connect(lambda *_: self.edit())
            self.list_buttons[0].setEnabled(not spec.get("fixed"))
            self.hint.setText("Duplán kattintva szerkesztheted. A beépített elemek átnevezhetők, de az elemzéshez kellenek, ezért nem törölhetők." if any(x.get("locked") for x in spec["items"]) else "Duplán kattintva szerkesztheted.")
        self.body.addWidget(self.t)
        self.body.setCurrentWidget(self.t)
        if old:
            self.body.removeWidget(old)
            old.deleteLater()

    @staticmethod
    def options(f):
        if f["type"] == "ref":
            return [(x["code"], x["name"]) for x in conf.items(f["list"])]
        return list(zip(f["options"], f["labels"]))

    def cell(self, f, v):
        if f["type"] == "flag":
            return "igen" if v else "nem"
        return dict(self.options(f)).get(v, v) if f["type"] in ("choice", "ref") else show(v)

    def edited(self, r, c):
        k, v = self.t.item(r, c).data(Qt.ItemDataRole.UserRole), dbl(self.t.item(r, c).text())
        s = conf.SPEC["values"][k]
        if v is None or not s["min"] <= v <= s["max"]:
            info(self, f"{num(s['min'], 2)} és {num(s['max'], 2)} közötti számot írj.", False)
        else:
            self.st.set_config("v", k, None if v == s["value"] else v)
        self.refresh()

    def ask(self, title, x):
        spec = conf.SPEC["lists"][self.cur[1]]
        fs = []
        for f in spec["fields"]:
            v = x.get(f["key"])
            w = combo(None, [(1, "igen"), (0, "nem")], v) if f["type"] == "flag" else combo(None, self.options(f), v) if f["type"] in ("choice", "ref") else line(show(v))
            fs.append((f["key"], f["label"], w))
        nums = [f["key"] for f in spec["fields"] if f["type"] == "num"]
        d = Form(self.window(), title, fs, lambda w: "A számmezőkbe számot írj." if any(dbl(w.text(k)) is None for k in nums) else "Adj meg nevet." if "name" in w.f and not w.text("name") else None)
        if not d.exec():
            return None
        return {**x, **{f["key"]: d.f[f["key"]].currentData() if f["type"] in ("flag", "choice", "ref") else dbl(d.text(f["key"])) if f["type"] == "num" else d.text(f["key"]) for f in spec["fields"]}}

    def save(self, items):
        k = self.cur[1]
        self.st.set_config("l", k, None if items == conf.SPEC["lists"][k]["items"] else items)
        self.refresh()

    def new(self):
        k = self.cur[1]
        items = [dict(x) for x in conf.items(k)]
        n = next(i for i in range(1, 999) if f"own{i}" not in {x["code"] for x in items})
        if x := self.ask("Új elem", {**conf.SPEC["lists"][k].get("new", {}), "code": f"own{n}"}):
            self.save([*items, x])

    def edit(self):
        c = selected(self.t)
        if self.cur[0] == "l" and c and (x := self.ask("Szerkesztés", dict(conf.find(self.cur[1], c)))):
            self.save([x if y["code"] == c else dict(y) for y in conf.items(self.cur[1])])

    def remove(self):
        c = selected(self.t)
        x = conf.find(self.cur[1], c) if c else None
        if not x:
            return
        if x.get("locked"):
            return info(self, "Ez beépített elem, az elemzéshez kell. Átnevezni és módosítani lehet.", False)
        if confirm(self, "Törlöd ezt az elemet?", "A már mentett adataid megmaradnak."):
            self.save([dict(y) for y in conf.items(self.cur[1]) if y["code"] != c])

    def shift(self, d):
        xs, c = [dict(x) for x in conf.items(self.cur[1])], selected(self.t)
        i = next((n for n, x in enumerate(xs) if x["code"] == c), -1)
        if 0 <= i and 0 <= i + d < len(xs):
            xs[i], xs[i + d] = xs[i + d], xs[i]
            self.save(xs)
            self.t.selectRow(i + d)

    def reset(self):
        kind, k = self.cur
        if confirm(self, "Vissza az alapértékekre?", f"Ez a rész áll vissza: {self.what.currentText()}.", "Visszaállítás"):
            for x in [k] if kind == "l" else [x for x, s in conf.SPEC["values"].items() if s["group"] == k]:
                self.st.set_config(kind, x, None)
            self.refresh()
