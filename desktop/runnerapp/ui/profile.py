"""Profil és célok, beállítások."""
import datetime as dt
import socket

from PySide6.QtCore import QDate, QUrl
from PySide6.QtGui import QDesktopServices
from PySide6.QtWidgets import QApplication, QGridLayout, QHBoxLayout, QVBoxLayout, QWidget
from qfluentwidgets import BodyLabel, CaptionLabel, CardWidget, CheckBox, DateEdit, FluentIcon as I, FlowLayout, PasswordLineEdit, SmoothScrollArea, StrongBodyLabel, SwitchButton

from .. import autostart, config, paths, views
from ..core import profile
from ..core.plan import GOAL_HU
from ..core.util import clock, num
from ..db import uid
from ..store import dumps, js, today
from .common import Page, combo, dbl, info, line, seconds

MODES = [("RUN", "Csak futás"), ("STRENGTH", "Csak edzés"), ("BOTH", "Futás + edzés")]
GOALS = [(k, views.cap(v)) for k, v in GOAL_HU.items()]
INJURIES = ("térd", "combhajlító", "váll", "hát")
EQ = ("bodyweight", "dumbbell", "pullup_bar", "dip_bar", "band", "bench", "barbell", "kettlebell", "cable", "machine", "rope", "box", "ab_wheel")
DISCLAIMER = "A tanácsok általános edzéselméleti útmutatások, nem orvosi tanácsok. Ha fájdalmad, mellkasi panaszod, szédülésed vagy tartós tüneted van, hagyd abba az edzést, és kérdezz orvost."


class ScrollPage(Page):
    def __init__(self, win, name):
        super().__init__(win, name)
        a = SmoothScrollArea(self)
        a.setWidgetResizable(True)
        a.setStyleSheet("QScrollArea,QScrollArea>QWidget>QWidget{border:none;background:transparent}")
        self.host = QWidget(a)
        self.col = QVBoxLayout(self.host)
        self.col.setContentsMargins(24, 4, 24, 24)
        self.col.setSpacing(12)
        a.setWidget(self.host)
        self.box.addWidget(a, 1)

    def card(self, title, note=None):
        c = CardWidget(self.host)
        v = QVBoxLayout(c)
        v.setContentsMargins(18, 14, 18, 16)
        v.setSpacing(8)
        v.addWidget(StrongBodyLabel(title, c))
        if note:
            self.note(v, note)
        self.col.addWidget(c)
        return v

    def note(self, v, text):
        n = CaptionLabel(text, self.host)
        n.setWordWrap(True)
        v.addWidget(n)
        return n

    def grid(self, v, fields, cols=4):
        g = QGridLayout()
        g.setHorizontalSpacing(14)
        for i, (label, w) in enumerate(fields):
            w.setParent(self.host)
            g.addWidget(BodyLabel(label, self.host), i // cols * 2, i % cols)
            g.addWidget(w, i // cols * 2 + 1, i % cols)
        for i in range(cols):
            g.setColumnStretch(i, 1)
        v.addLayout(g)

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
        v = self.card("Személyes adatok", "A nyugalmi pulzussal pontosabbak a pulzuszónák. Ha a maxpulzust üresen hagyod, az életkorodból becsüljük, és a futásaidban mért nagyobb érték később felülírja.")
        self.grid(v, [("Nem", self.sex), ("Életkor", w["age"]), ("Magasság (cm)", w["height"]), ("Testsúly (kg)", w["weight"]), ("Testzsír (%)", w["fat"]), ("Nyugalmi pulzus", w["rest"]), ("Maxpulzus", w["max"])])
        v = self.card("Edzésmúlt", "A legutóbbi futásodból becsüljük a tempózónáidat, amíg nincs elég futásod az appban.")
        self.grid(v, [("Milyen sportokat űztél?", w["history"]), ("Mióta sportolsz (év)", w["years"]), ("Edzés hetente", w["weekly"])], 3)
        self.grid(v, [("Legutóbbi futás: táv (km)", w["run_km"]), ("Idő", w["run_time"]), ("Átlagpulzus", w["run_hr"])], 3)
        v.addWidget(BodyLabel("Sérülés vagy korlátozás", self.host))
        self.inj = self.checks(v, [(x, x) for x in INJURIES])
        v.addWidget(w["inj_note"])
        v = self.card("Cél")
        self.mode, self.goal = combo(self.host, MODES), combo(self.host, GOALS)
        self.grid(v, [("Mód", self.mode), ("Elsődleges cél", self.goal)], 2)
        v.addWidget(BodyLabel("További célok", self.host))
        self.sec = self.checks(v, GOALS)
        self.ev_date = DateEdit(self.host)
        self.ev_date.setDisplayFormat("yyyy. MM. dd.")
        self.grid(v, [("Célverseny távja (km), ha van", w["ev_km"]), ("Dátum", self.ev_date), ("Célidő (nem kötelező)", w["ev_time"])], 3)
        v = self.card("Mikor érsz rá?")
        self.days = self.checks(v, [(i + 1, d) for i, d in enumerate(views.DAYS)])
        self.grid(v, [("Idő egy napon (perc)", w["minutes"])], 3)
        v = self.card("Napi célértékek", "Kikapcsolva a Mifflin–St Jeor-képletből és a célodból számoljuk.")
        self.manual = SwitchButton("Saját célértékek", self.host)
        self.manual.setOnText("Saját célértékek")
        self.manual.setOffText("Számolt célértékek")
        v.addWidget(self.manual)
        self.nut = [w[k] for k in ("kcal_train", "kcal_rest", "protein_g", "carbs_g", "fat_g")]
        self.grid(v, list(zip(("kcal edzésnapon", "kcal pihenőnapon", "Fehérje (g)", "Szénhidrát (g)", "Zsír (g)"), self.nut)), 5)
        self.manual.checkedChanged.connect(lambda on: [x.setEnabled(on) for x in self.nut])
        v = self.card("Eszközeim", "Az itt bejelölt eszközökhöz ajánlunk gyakorlatokat.")
        self.eq = {}
        eq = sorted(self.st.db.rows("equipment"), key=lambda e: EQ.index(e["code"]) if e["code"] in EQ else 99)
        self.eq = self.checks(v, [(e["id"], e["name"]) for e in eq])
        self.eqnote = line(hint="pl. 2 × 12 kg")
        self.grid(v, [("Kézisúlyok", self.eqnote)], 3)
        self.note(self.col, DISCLAIMER)
        self.col.addStretch(1)
        self.loaded = None

    def state(self):
        return [x.text() for x in self.w.values()] + [x.currentIndex() for x in (self.sex, self.mode, self.goal)] + [c.isChecked() for g in (self.inj, self.sec, self.days, self.eq) for c in g.values()] + [self.manual.isChecked(), self.ev_date.date(), self.eqnote.text()]

    def refresh(self, keep=False):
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


def addresses() -> list[str]:
    """A gép IPv4-címei, a Tailscale-cím (100.64.0.0/10) elöl."""
    out = set()
    try:
        out = {a[4][0] for a in socket.getaddrinfo(socket.gethostname(), None, socket.AF_INET)}
    except OSError:
        pass
    ts = lambda a: a.startswith("100.") and 64 <= int(a.split(".")[1]) <= 127
    return sorted((a for a in out if not a.startswith("127.")), key=lambda a: (not ts(a), a))


class SettingsPage(ScrollPage):
    title, icon = "Beállítások", I.SETTING

    def __init__(self, win):
        super().__init__(win, "settings")
        cfg = win.cfg
        v = self.card("Szinkronizálás a telefonnal", "A telefonon a Beállításokban ezt a címet és tokent add meg. A Tailscale-cím 100-zal kezdődik, és otthonról meg útközben is működik.")
        self.addr = BodyLabel("", self.host)
        v.addWidget(self.addr)
        self.status = self.note(v, "")
        self.token = PasswordLineEdit(self.host)
        self.token.setText(cfg["token"])
        self.token.setReadOnly(True)
        row = QHBoxLayout()
        row.addWidget(self.token, 1)
        v.addLayout(row)
        self.button("Token másolása", lambda: (QApplication.clipboard().setText(win.cfg["token"]), info(self, "A token a vágólapon van.")), I.COPY, layout=row)
        v = self.card("Alkalmazás")
        self.auto = SwitchButton(self.host)
        self.auto.setOnText("Indulás a Windows-zal együtt, a tálcán")
        self.auto.setOffText("Nem indul el a Windows-zal együtt")
        self.auto.setChecked(cfg["autostart"])
        self.auto.checkedChanged.connect(self.set_auto)
        v.addWidget(self.auto)
        self.theme = combo(self.host, [("auto", "A rendszer szerint"), ("light", "Világos"), ("dark", "Sötét")], cfg["theme"], self.set_theme)
        self.grid(v, [("Téma", self.theme)], 3)
        v = self.card("AI-magyarázat (nem kötelező)", "Saját Claude API-kulccsal a Coach szövegesen is elmagyarázza a jelentéseket, és kérdezhetsz tőle. A használatot az Anthropic a te fiókodon számlázza, és az adatokat 30 napig megőrzi. Csak összesített mutatók mennek ki (tempó, pulzus, terhelés, súly, étrend), a GPS-útvonalad soha.")
        self.key, self.model = PasswordLineEdit(self.host), line(cfg["ai_model"])
        self.key.setText(cfg["ai_key"])
        self.grid(v, [("API-kulcs", self.key), ("Modell", self.model)], 2)
        row = QHBoxLayout()
        v.addLayout(row)
        self.button("Mentés", self.save_ai, I.SAVE, layout=row)
        row.addStretch(1)
        v = self.card("Adatok és licencek", f"Az adataid itt vannak: {paths.data_dir()}. A mentéshez elég ezt a mappát átmásolni.\nFelhasznált nyílt forrású elemek: PySide6 (LGPLv3), PySide6-Fluent-Widgets (GPLv3, nem kereskedelmi használatra), Leaflet (BSD-2), Apache ECharts (Apache-2.0). Térkép: © OpenStreetMap közreműködői. Termékadatok: Open Food Facts (ODbL).")
        row = QHBoxLayout()
        v.addLayout(row)
        self.button("Mappa megnyitása", lambda: QDesktopServices.openUrl(QUrl.fromLocalFile(str(paths.data_dir()))), I.FOLDER, layout=row)
        row.addStretch(1)
        self.note(self.col, DISCLAIMER)
        self.col.addStretch(1)

    def refresh(self, keep=False):
        port = self.win.cfg["port"]
        self.addr.setText("\n".join(f"http://{a}:{port}" + ("   (Tailscale)" if a.startswith("100.") else "") for a in addresses()) or f"http://(a gép címe):{port}")
        self.status.setText(self.win.server_error or (f"A szerver fut. Utolsó szinkron: {self.win.last_sync}." if self.win.last_sync else "A szerver fut, még nem jelentkezett be a telefon."))

    def set_auto(self, on):
        if not autostart.set_enabled(on):
            info(self, "Ez csak Windowson állítható be.", False)
        self.win.set_cfg(autostart=on)

    def set_theme(self, t):
        self.win.set_cfg(theme=t)
        self.win.apply_theme()

    def save_ai(self):
        self.win.set_cfg(ai_key=self.key.text().strip(), ai_model=self.model.text().strip() or config.DEFAULTS["ai_model"])
        info(self, "Mentve.")
