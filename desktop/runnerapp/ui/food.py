"""Étrend: napló, statisztika, ételek, receptek és étkezés-sablonok, menü, bevásárlólista."""
import random

from PySide6.QtCore import Qt
from PySide6.QtWidgets import QApplication, QGridLayout
from qfluentwidgets import Action, BodyLabel, CaptionLabel, FluentIcon as I, ListWidget, ProgressBar, PushButton, RoundMenu, SearchLineEdit, SubtitleLabel, TransparentToolButton

from .. import off, views
from ..core import nutrition
from ..core.util import add_days, num, rint
from ..store import slots, today
from . import theme
from .common import Dialog, Form, Picker, Split, Tab, Tabs, WebTab, background, combo, confirm, dbl, fill, info, line, selected, spin, table

NUT = ("kcal_100g", "protein_100g", "carbs_100g", "fat_100g", "fiber_100g", "salt_100g")


GUESS = "becslés"  # a telefonon bemondott, el nem mentett étel közelítése: a napló használja, a választó nem mutatja


def slot_name(code):
    return dict(slots()).get(code, "Egyéb")


def slot_order(code):
    return next((i for i, (k, _) in enumerate(slots()) if k == code), 99)


def pick_food(tab, title, recipes=True, slot=None):
    """Étel vagy recept választása grammal: (kulcs, id, gramm, étkezés) vagy None"""
    db = tab.st.db
    foods = sorted((f for f in db.rows("foods") if f["category"] != GUESS), key=lambda f: (-(f["favorite"] or 0), f["name"].lower()))
    items = [(("food_id", f["id"], f["default_portion_g"] or 100), ("★ " if f["favorite"] else "") + f"{f['name']}  ·  {num(f['kcal_100g'], 0)} kcal, {num(f['protein_100g'])} g fehérje") for f in foods]
    if recipes:
        items += [(("recipe_id", r["id"], 300), f"{r['name']}  ·  recept") for r in db.rows("recipes", "name")]

    def online(d):
        q = d.q.text().strip()
        if len(q) < 2:
            return info(tab, "Írj be legalább két betűt vagy egy vonalkódot.", False)
        d.ob.setEnabled(False)

        def done(r, e):
            try:
                d.ob.setEnabled(True)
            except RuntimeError:  # közben bezárták
                return
            if e or not r:
                return info(tab, e or "Nincs találat.", False)
            d.items = [((None, f, f["default_portion_g"]), f"{f['name']}  ·  {num(f['kcal_100g'], 0)} kcal, {num(f['protein_100g'])} g fehérje  ·  Open Food Facts") for f in r] + items
            d.shown = d.items[:len(r)]
            d.list.clear()
            d.list.addItems([x[1] for x in d.shown])
            d.list.setCurrentRow(0)
        background(lambda: off.search(q), done)
    d = Picker(tab.window(), title, items, ("Mennyiség (g)", lambda v: v[2]), slots() if slot else None, slot, online)
    if not d.exec() or d.n.value() <= 0:
        return None
    k, i, _ = d.value()
    if k is None:
        old = next(iter(db.rows("foods", barcode=i["barcode"])), None) if i["barcode"] else None
        k, i = "food_id", (old or db.put("foods", i))["id"]
    return k, i, d.n.value(), d.slot.currentData() if slot else None


class DayTab(Tab):
    """Közös napváltó."""

    def __init__(self, page):
        super().__init__(page)
        self.date = today()
        for icon, tip, n in ((I.LEFT_ARROW, "Előző nap", -1), (I.RIGHT_ARROW, "Következő nap", 1)):
            b = TransparentToolButton(icon, self)
            b.setToolTip(tip)
            b.clicked.connect(lambda _=0, n=n: self.move(n))
            self.bar.addWidget(b)
        self.label = SubtitleLabel("", self)
        self.bar.addWidget(self.label)
        self.bar.addStretch(1)

    def move(self, n):
        self.date = add_days(self.date, n)
        self.refresh()


class Dice(Dialog):
    """Ételötlet egy étkezésre; csak a „Naplózom” gomb ment."""

    def __init__(self, win, st, slot):
        super().__init__(win)
        self.st, self.seen, self.meal = st, [], None
        self.viewLayout.addWidget(SubtitleLabel("Mit ennél?", self))
        self.slot = combo(self, slots(), slot, lambda _: self.roll(True))
        self.viewLayout.addWidget(self.slot)
        self.name, self.what = BodyLabel("", self), CaptionLabel("", self)
        for x in (self.name, self.what):
            x.setWordWrap(True)
            self.viewLayout.addWidget(x)
        again = theme.button(PushButton("🎲 Másikat", self))
        again.clicked.connect(lambda: self.roll())
        self.viewLayout.addWidget(again)
        self.widget.setMinimumWidth(min(440, win.width() - 80))
        self.yesButton.setText("Naplózom")
        self.cancelButton.setText("Csak ötlet volt")
        self.roll()

    def roll(self, fresh=False):
        self.seen = [] if fresh else self.seen
        self.meal = self.st.meal_idea(self.slot.currentData(), random.randrange(1 << 30), self.seen)
        self.yesButton.setEnabled(bool(self.meal))
        if not self.meal:
            self.name.setText("Ehhez az étkezéshez nincs ötletem.")
            return self.what.setText("")
        self.seen = (self.seen + [self.meal["code"]])[-6:]
        t = self.meal["totals"]
        self.name.setText(self.meal["name"])
        self.what.setText(", ".join(f"{x['name']} {num(x['grams'], 0)} g" for x in self.meal["items"]) + f"\n{num(t['kcal'], 0)} kcal, {num(t['protein'], 0)} g fehérje")


class LogTab(DayTab):
    def __init__(self, page):
        super().__init__(page)
        self.button("Étel hozzáadása", self.add, I.ADD, True)
        self.button("🎲 Ötlet", self.dice)
        self.tpl = self.button("Étkezés-sablon", self.template, I.DICTIONARY_ADD)
        self.button("Mentés sablonként", self.save_template, I.SAVE)
        self.button("Tegnapi másolása", self.copy, I.COPY)
        self.button("Törlés", self.remove, I.DELETE)
        g = QGridLayout()
        self.box.addLayout(g)
        self.bars = {}
        for i, k in enumerate(("kcal", "protein", "carbs", "fat")):
            l, b = BodyLabel("", self), ProgressBar(self)
            l.setWordWrap(True)
            l.setMinimumWidth(80)
            g.addWidget(l, 0, i)
            g.setColumnStretch(i, 1)
            g.addWidget(b, 1, i)
            self.bars[k] = l, b
        self.t = table(self, ["Étkezés", "Étel", "Mennyiség (g)", "kcal", "Fehérje", "Szénhidrát", "Zsír"], 1)
        self.t.cellChanged.connect(self.edited)
        self.box.addWidget(self.t, 1)

    def rows(self):
        return sorted(self.st.db.rows("food_logs", date=self.date), key=lambda x: slot_order(x["slot"]))

    def refresh(self, keep=False):
        self.label.setText(views.cap(views.rel(self.date)))
        look, rs, its = self.st.food_lookup(), [], []
        for x in self.rows():
            i = look(x)
            t = nutrition.total([i] if i else [])
            its += [i] if i else []
            rs.append((x["id"], [slot_name(x["slot"]), i["food"]["name"] if i else "Törölt étel", num(x["grams"], 0), num(t["kcal"], 0), num(t["protein"]), num(t["carbs"]), num(t["fat"])]))
        fill(self.t, rs, (2,))
        for r, x in enumerate(self.rows()):  # hanggal bevitt sor: az egérre látszik, hogyan hangzott el
            if x["said"]:
                self.t.item(r, 1).setToolTip(f"Hanggal: „{x['said']}”")
        g = self.st.snapshot().goal
        t, goals = nutrition.total(its), {"kcal": self.st.kcal_target(self.date, g), **{k: (g or {}).get(f"{k}_g") or 1 for k in ("protein", "carbs", "fat")}}
        for (k, (l, b)), n, u in zip(self.bars.items(), ("Kalória", "Fehérje", "Szénhidrát", "Zsír"), ("kcal", "g", "g", "g")):
            l.setText(f"{n}: {num(t[k], 0)} / {num(goals[k], 0)} {u}")
            b.setValue(min(100, rint(t[k] / max(1, goals[k]) * 100)))

    def edited(self, r, c):
        v = dbl(self.t.item(r, c).text())
        if v and v > 0:
            self.st.db.put("food_logs", {"id": self.t.item(r, c).data(Qt.ItemDataRole.UserRole), "grams": v})
        else:
            info(self, "Ide pozitív számot írj.", False)
        self.refresh()

    def slot(self):
        i = selected(self.t)
        x = self.st.db.get("food_logs", i) if i else None
        return x["slot"] if x else slots()[0][0]

    def add(self):
        if r := pick_food(self, "Étel hozzáadása", slot=self.slot()):
            self.st.db.put("food_logs", {"date": self.date, "slot": r[3], r[0]: r[1], "grams": r[2], "source": "manual"})
            self.refresh()

    def dice(self):
        d = Dice(self.window(), self.st, self.slot())
        if d.exec() and d.meal:
            self.st.log_idea(d.meal, self.date)
            self.refresh()

    def template(self):
        m = RoundMenu(parent=self)
        for t in self.st.db.rows("meal_templates", "code"):
            m.addAction(Action(f"{t['code']} · {t['name']}", triggered=lambda _=False, t=t: self.insert(t)))
        m.exec(self.tpl.mapToGlobal(self.tpl.rect().bottomLeft()))

    def insert(self, t):
        for i in self.st.db.rows("meal_template_items", meal_template_id=t["id"]):
            self.st.db.put("food_logs", {"date": self.date, "slot": t["slot"], "food_id": i["food_id"], "grams": i["grams"], "source": "manual"})
        self.refresh()

    def save_template(self):
        d = Form(self.window(), "Mentés étkezés-sablonként", [("slot", "Melyik étkezés?", combo(None, slots(), self.slot())), ("code", "Rövid kód (pl. R3)", line()), ("name", "Név", line())], lambda f: None if f.text("code") and f.text("name") else "Adj meg kódot és nevet.")
        if not d.exec():
            return
        s = d.f["slot"].currentData()
        its = [x for x in self.rows() if x["slot"] == s and x["food_id"]]
        if not its:
            return info(self, "Ebben az étkezésben nincs étel.", False)
        t = self.st.db.put("meal_templates", {"code": d.text("code"), "name": d.text("name"), "slot": s})
        for x in its:
            self.st.db.put("meal_template_items", {"meal_template_id": t["id"], "food_id": x["food_id"], "grams": x["grams"]})
        info(self, "Elmentve.")

    def copy(self):
        xs = self.st.db.rows("food_logs", date=add_days(self.date, -1))
        for x in xs:
            self.st.db.put("food_logs", {"date": self.date, **{k: x[k] for k in ("slot", "food_id", "recipe_id", "grams")}, "source": "manual"})
        info(self, f"{len(xs)} tétel átmásolva." if xs else "Az előző napon nincs naplózott étel.", bool(xs))
        self.refresh()

    def remove(self):
        if i := selected(self.t):
            self.st.db.delete("food_logs", i)
            self.refresh()


class FoodsTab(Tab):
    def __init__(self, page):
        super().__init__(page)
        self.q = SearchLineEdit(self)
        self.q.setPlaceholderText("Keresés név, kategória vagy vonalkód szerint")
        self.q.setMinimumWidth(240)
        self.q.textChanged.connect(lambda _: self.refresh())
        self.bar.addWidget(self.q)
        self.bar.addStretch(1)
        self.button("Új étel", self.new, I.ADD, True)
        self.online = self.button("Open Food Facts", self.search, I.GLOBE)
        self.button("Törlés", self.remove, I.DELETE)
        self.t = table(self, ["Név", "kcal", "Fehérje", "Szénhidrát", "Zsír", "Rost", "Só", "Adag (g)", "Kedvenc", "Menübe kerülhet"])
        self.t.cellChanged.connect(self.edited)
        self.box.addWidget(self.t, 1)
        hint = CaptionLabel("Az értékek 100 g-ra vonatkoznak. Dupla kattintással bármelyik átírható.", self)
        hint.setWordWrap(True)
        self.box.addWidget(hint)

    def refresh(self, keep=False):
        w = self.q.text().lower().split()
        fs = [f for f in self.st.db.rows("foods", "name") if f["category"] != GUESS and all(x in f"{f['name']} {f['category']} {f['barcode'] or ''}".lower() for x in w)]
        fill(self.t, [(f["id"], [f["name"], *[num(f[k] or 0, 2) for k in NUT], num(f["default_portion_g"] or 100, 0), f["favorite"], f["allowed"]]) for f in fs], range(8), (8, 9))

    def edited(self, r, c):
        x = self.t.item(r, c)
        k = ("name", *NUT, "default_portion_g", "favorite", "allowed")[c]
        v = int(x.checkState() == Qt.CheckState.Checked) if c >= 8 else x.text().strip() if c == 0 else dbl(x.text())
        if (c == 0 and not v) or (0 < c < 8 and (v is None or v < 0 or v > 1000)):
            info(self, "Hibás érték, 0 és 1000 közötti számot írj.", False)
        else:
            self.st.db.put("foods", {"id": x.data(Qt.ItemDataRole.UserRole), k: v})
        if c < 8:
            self.refresh()

    def new(self):
        names = ("kcal", "Fehérje (g)", "Szénhidrát (g)", "Zsír (g)")
        d = Form(self.window(), "Új étel (100 g-ra)", [("name", "Név", line(self.q.text())), *[(k, n, line()) for k, n in zip(NUT, names)]], lambda f: None if f.text("name") and all((v := dbl(f.text(k))) is not None and 0 <= v <= 1000 for k in NUT[:4]) else "Adj meg nevet és négy számot.")
        if d.exec():
            self.st.db.put("foods", {"name": d.text("name"), "category": "bolti termék", **{k: dbl(d.text(k)) for k in NUT[:4]}, "fiber_100g": 0.0, "salt_100g": 0.0, "source": "USER", "default_portion_g": 100.0, "favorite": 0, "allowed": 1})
            self.refresh()

    def search(self):
        q = self.q.text().strip()
        if len(q) < 2:
            return info(self, "Írd be a keresőbe a termék nevét vagy vonalkódját.", False)
        self.online.setEnabled(False)

        def done(r, e):
            self.online.setEnabled(True)
            if e or not r:
                return info(self, e or "Nincs találat.", False)
            d = Picker(self.window(), "Találatok (Open Food Facts)", [(f, f"{f['name']}  ·  {num(f['kcal_100g'], 0)} kcal, {num(f['protein_100g'])} g fehérje") for f in r])
            if d.exec():
                f = d.value()
                old = next(iter(self.st.db.rows("foods", barcode=f["barcode"])), None) if f["barcode"] else None
                x = old or self.st.db.put("foods", f)
                self.q.setText(x["name"])
                info(self, "Már az adatbázisodban van." if old else "Hozzáadva.")
        background(lambda: off.search(q), done)

    def remove(self):
        i = selected(self.t)
        if i and confirm(self, "Törlöd az ételt?", "A korábbi naplóbejegyzésekben „Törölt étel” lesz a neve, és nem számít bele a napi összegbe."):
            self.st.db.delete("foods", i)
            self.refresh()


class MixTab(Tab):
    """Receptek vagy étkezés-sablonok szerkesztője."""

    def __init__(self, page, head, items, fk, what):
        super().__init__(page)
        self.head, self.items_t, self.fk, self.meal = head, items, fk, head == "meal_templates"
        self.button(f"Új {what}", self.new, I.ADD, True)
        self.button("Szerkesztés", self.rename, I.EDIT)
        self.button("Törlés", self.remove, I.DELETE)
        self.bar.addStretch(1)
        self.button("Hozzávaló", self.add, I.ADD)
        self.button("Hozzávaló törlése", self.remove_item, I.REMOVE)
        row = Split(self, 260)
        self.box.addWidget(row, 1)
        self.list = ListWidget(self)
        self.list.currentRowChanged.connect(lambda _: self.show_items())
        row.addWidget(self.list)
        self.t = table(self, ["Étel", "Mennyiség (g)", "kcal", "Fehérje"])
        self.t.cellChanged.connect(self.edited)
        row.addWidget(self.t)
        self.sum = BodyLabel("", self)
        self.sum.setWordWrap(True)
        self.box.addWidget(self.sum)
        self.ids = []

    @property
    def cur(self):
        i = self.list.currentRow()
        return self.ids[i] if 0 <= i < len(self.ids) else None

    def refresh(self, keep=False, sel=None):
        sel = sel or self.cur
        hs = self.st.db.rows(self.head, "code" if self.meal else "name")
        self.list.blockSignals(True)
        self.list.clear()
        self.ids = [h["id"] for h in hs]
        self.list.addItems([f"{h['code']} · {h['name']}" if self.meal else h["name"] for h in hs])
        self.list.setCurrentRow(self.ids.index(sel) if sel in self.ids else 0 if hs else -1)
        self.list.blockSignals(False)
        self.show_items()

    def rows(self):
        return self.st.db.rows(self.items_t, **{self.fk: self.cur}) if self.cur else []

    def show_items(self):
        fs, rs, its = {f["id"]: f for f in self.st.db.rows("foods")}, [], []
        for i in self.rows():
            f = fs.get(i["food_id"])
            t = nutrition.total([{"food": f, "grams": i["grams"]}] if f else [])
            its += [{"food": f, "grams": i["grams"]}] if f else []
            rs.append((i["id"], [f["name"] if f else "Törölt étel", num(i["grams"], 0), num(t["kcal"], 0), num(t["protein"])]))
        fill(self.t, rs, (1,))
        t = nutrition.total(its)
        s = f"Összesen {num(t['kcal'], 0)} kcal, {num(t['protein'], 0)} g fehérje, {num(t['carbs'], 0)} g szénhidrát, {num(t['fat'], 0)} g zsír"
        h = self.st.db.get(self.head, self.cur) if self.cur else None
        if h and not self.meal and (n := h["servings"] or 1) != 1:
            s += f"  ·  egy adag ({num(n)}-ből) {num(t['kcal'] / n, 0)} kcal, {num(sum(i['grams'] for i in its) / n, 0)} g"
        self.sum.setText(s if its else "Adj hozzá legalább egy hozzávalót." if h else "")

    def form(self, h):
        fields = [("name", "Név", line(h.get("name")))]
        fields += [("code", "Rövid kód (pl. R3)", line(h.get("code"))), ("slot", "Étkezés", combo(None, slots(), h.get("slot")))] if self.meal else [("servings", "Adagok száma", spin(None, h.get("servings") or 1, 1, 50, 1)), ("note", "Megjegyzés", line(h.get("note")))]
        d = Form(self.window(), h.get("name") or "Új", fields, lambda f: None if f.text("name") and (not self.meal or f.text("code")) else "Töltsd ki a mezőket.")
        if not d.exec():
            return
        v = {"name": d.text("name")} | ({"code": d.text("code"), "slot": d.f["slot"].currentData()} if self.meal else {"servings": d.f["servings"].value(), "note": d.text("note")})
        self.refresh(sel=self.st.db.put(self.head, ({"id": h["id"]} if h else {}) | v)["id"])

    def new(self):
        self.form({})

    def rename(self):
        if self.cur:
            self.form(self.st.db.get(self.head, self.cur))

    def remove(self):
        if self.cur and confirm(self, "Biztosan törlöd?", "Ezt nem lehet visszavonni."):
            for i in self.rows():
                self.st.db.delete(self.items_t, i["id"])
            self.st.db.delete(self.head, self.cur)
            self.refresh()

    def add(self):
        if self.cur and (r := pick_food(self, "Hozzávaló", recipes=False)):
            self.st.db.put(self.items_t, {self.fk: self.cur, "food_id": r[1], "grams": r[2]})
            self.show_items()

    def edited(self, r, c):
        v = dbl(self.t.item(r, c).text())
        if v and v > 0:
            self.st.db.put(self.items_t, {"id": self.t.item(r, c).data(Qt.ItemDataRole.UserRole), "grams": v})
        else:
            info(self, "Ide pozitív számot írj.", False)
        self.show_items()

    def remove_item(self):
        if i := selected(self.t):
            self.st.db.delete(self.items_t, i)
            self.show_items()


class MenuTab(DayTab):
    def __init__(self, page):
        super().__init__(page)
        self.button("Menü erre a napra", lambda: self.generate(1), I.SYNC, True)
        self.button("Következő 7 nap", lambda: self.generate(7), I.CALENDAR)
        self.button("Csere", self.swap, I.ROTATE)
        self.button("Másolás a naplóba", self.to_log, I.COPY)
        self.t = table(self, ["Étkezés", "Étel", "Mennyiség (g)", "kcal", "Fehérje"], 1)
        self.t.cellDoubleClicked.connect(lambda *_: self.swap())
        self.box.addWidget(self.t, 1)
        self.sum = BodyLabel("", self)
        self.sum.setWordWrap(True)
        self.box.addWidget(self.sum)

    def rows(self):
        return sorted(self.st.db.rows("planned_meals", date=self.date), key=lambda x: slot_order(x["slot"]))

    def refresh(self, keep=False):
        self.label.setText(views.cap(views.rel(self.date)))
        look, rs, its = self.st.food_lookup(), [], []
        for x in self.rows():
            i = look(x)
            t = nutrition.total([i] if i else [])
            its += [i] if i else []
            rs.append((x["id"], [slot_name(x["slot"]), i["food"]["name"] if i else "Törölt étel", num(x["grams"], 0), num(t["kcal"], 0), num(t["protein"])]))
        fill(self.t, rs)
        t, g = nutrition.total(its), self.st.snapshot().goal
        self.sum.setText(f"Összesen {num(t['kcal'], 0)} kcal (cél {self.st.kcal_target(self.date, g)}), {num(t['protein'], 0)} g fehérje (cél {(g or {}).get('protein_g') or 150} g)" if its else "Erre a napra még nincs menü.")

    def generate(self, n):
        ds = [add_days(self.date, i) for i in range(n)]
        if any(self.st.db.rows("planned_meals", date=d) for d in ds) and not confirm(self, "Új menüt kérsz?", "A már meglévő menüt lecseréljük ezeken a napokon.", "Új menü"):
            return
        ok = self.st.generate_menu(ds, random.randrange(1, 10 ** 6))
        info(self, "Kész a menü." if ok == n else f"{ok} napra sikerült menüt készíteni. Engedélyezz több ételt az Ételek fülön.", ok == n)
        self.refresh()

    def swap(self):
        i = selected(self.t)
        m = self.st.db.get("planned_meals", i) if i else None
        if not m:
            return info(self, "Előbb jelölj ki egy ételt.", False)
        fs = self.st.db.rows("foods")
        old = next((f for f in fs if f["id"] == m["food_id"]), None)
        if not old:
            return
        kcal, role = old["kcal_100g"] * m["grams"] / 100, nutrition.role(old)
        dens = lambda f: f["protein_100g"] / max(1.0, f["kcal_100g"])
        xs = sorted((f for f in fs if f["id"] != old["id"] and f["allowed"] and nutrition.role(f) == role and f["kcal_100g"] > 0), key=lambda f: abs(dens(f) - dens(old)) - (f["favorite"] or 0))[:40]
        g = lambda f: float(min(600, max(1, rint(kcal / f["kcal_100g"] * 20)) * 5))
        d = Picker(self.window(), f"{old['name']} cseréje", [((f["id"], g(f)), f"{f['name']}  ·  {num(g(f), 0)} g, {num(f['protein_100g'] * g(f) / 100, 0)} g fehérje") for f in xs])
        d.yesButton.setText("Csere")
        if d.exec():
            f, gr = d.value()
            self.st.db.put("planned_meals", {"id": m["id"], "food_id": f, "grams": gr})
            self.refresh()

    def to_log(self):
        rs = self.rows()
        for m in rs:
            self.st.db.put("food_logs", {"date": self.date, "slot": m["slot"], "food_id": m["food_id"], "grams": m["grams"], "source": "manual"})
        info(self, "Bekerült a naplóba." if rs else "Erre a napra még nincs menü.", bool(rs))


class ShoppingTab(DayTab):
    def __init__(self, page):
        super().__init__(page)
        self.button("Másolás a vágólapra", self.copy, I.COPY, True)
        self.t = table(self, ["Megvan", "Étel", "Mennyiség", "Kategória"], 1)
        self.t.cellChanged.connect(self.toggle)
        self.box.addWidget(self.t, 1)
        self.have = set()

    def items(self):
        return self.st.shopping(self.date)

    def refresh(self, keep=False):
        self.label.setText(f"{views.cap(views.rel(self.date))} + 6 nap")
        fill(self.t, [(x["name"], [x["name"] in self.have, x["name"], f"{num(x['grams'], 0)} g", x["category"]]) for x in self.items()], (), (0,))

    def toggle(self, r, c):
        x = self.t.item(r, c)
        (self.have.add if x.checkState() == Qt.CheckState.Checked else self.have.discard)(x.data(Qt.ItemDataRole.UserRole))

    def copy(self):
        xs = [x for x in self.items() if x["name"] not in self.have]
        QApplication.clipboard().setText("\n".join(f"{x['name']}: {num(x['grams'], 0)} g" for x in xs))
        info(self, f"{len(xs)} tétel a vágólapon." if xs else "Üres a lista. Előbb készíts menüt.", bool(xs))


class FoodPage(Tabs):
    title, icon = "Étrend", I.CAFE

    def __init__(self, win):
        super().__init__(win, "food", [("log", "Napló", lambda: LogTab(self)), ("stats", "Statisztika", lambda: WebTab(self, "food_stats")), ("foods", "Ételek", lambda: FoodsTab(self)),
                                       ("recipes", "Receptek", lambda: MixTab(self, "recipes", "recipe_items", "recipe_id", "recept")), ("meals", "Étkezés-sablonok", lambda: MixTab(self, "meal_templates", "meal_template_items", "meal_template_id", "sablon")),
                                       ("menu", "Menü", lambda: MenuTab(self)), ("shopping", "Bevásárlólista", lambda: ShoppingTab(self))])
