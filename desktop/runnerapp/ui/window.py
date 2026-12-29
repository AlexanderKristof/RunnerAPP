"""Főablak: navigáció, futások, összehasonlítás, trendek, Coach, tálcaikon."""
import datetime as dt
import pathlib
import random
import sys

from PySide6.QtCore import QObject, QRect, Qt, QTimer, Signal
from PySide6.QtGui import QIcon
from PySide6.QtWidgets import QAbstractSpinBox, QApplication, QFileDialog, QLineEdit, QSystemTrayIcon, QTextEdit
from qfluentwidgets import (Action, FluentIcon as I, FluentWindow, InfoBar, InfoBarIcon, InfoBarPosition, NavigationItemPosition, PrimaryPushButton, PushButton, SearchLineEdit, CaptionLabel, StrongBodyLabel,
                            SystemThemeListener, SystemTrayMenu, Theme, setCustomStyleSheet, setTheme, setThemeColor)

from .. import backup, config, gate, paths, update, views
from ..brain import Brain
from ..ear import Ear
from ..core import conf
from ..core.util import num
from ..store import Store, local_date, monday, today
from . import life, theme
from .ask import AskBox
from .common import Form, Page, Tab, Tabs, WebPage, WebTab, background, combo, confirm, date_edit, dbl, info, line, settle
from .custom import CustomPage
from .food import FoodPage
from ..server import addresses
from .profile import ProfilePage, SettingsPage
from .training import ListWeb, TrainingPage
from .wake import Listener

ICON = pathlib.Path(__file__).resolve().parents[1] / "assets" / "icon.png"


class HomePage(WebPage):
    title, icon, view = "Ma", I.HOME, "home"

    def __init__(self, win):
        super().__init__(win, "home")
        self.button("Napi adatok", self.daily, I.EDIT)

    def daily(self):
        d = next(iter(self.st.db.rows("daily", date=today())), {})
        f = lambda v, n=1: "" if v is None else num(v, n)
        opts = [(None, "nincs megadva")] + [(i, f"{i}: {t}") for i, t in enumerate(("nem puffadok", "enyhe", "közepes", "erős", "nagyon erős"), 1)]
        num_ok = lambda s, a, b: not s or ((v := dbl(s)) is not None and a <= v <= b)
        w = Form(self.window(), "Mai adataid", [("w", "Testsúly (kg)", line(f(d.get("weight_kg")))), ("s", "Alvás (óra)", line(f(d["sleep_min"] / 60) if d.get("sleep_min") else "")), ("h", "Nyugalmi pulzus", line(f(d.get("resting_hr"), 0))), ("b", "Puffadás", combo(None, opts, d.get("bloat_1_5"))),
                                                 ("u", "Hogy érzed magad?", combo(None, [(0, "Jól vagyok"), (1, "Beteg vagyok vagy fájdalmam van")], d.get("unwell") or 0)), ("n", "Megjegyzés", line(d.get("note")))],
                 lambda x: None if num_ok(x.text("w"), 30, 300) and num_ok(x.text("s"), 0, 24) and num_ok(x.text("h"), 30, 130) else "Ellenőrizd a számokat.")
        if w.exec():
            sl = dbl(w.text("s"))
            self.st.edit_daily(today(), weight_kg=dbl(w.text("w")), sleep_min=None if sl is None else round(sl * 60), resting_hr=dbl(w.text("h")), bloat_1_5=w.f["b"].currentData(), unwell=w.f["u"].currentData(), note=w.text("n"))
            self.refresh()


class RunList(ListWeb):
    def __init__(self, page):
        super().__init__(page, "run", lambda: [(ok := views.proven(self.st))] and [(r["id"], f"{views.cap(views.rel(local_date(r['start_time'])))}\n{views.run_title(r)} · {views.type_name(r['run_type'])}{' ✓' if r['id'] in ok else ''}") for r in self.st.db.rows("runs", "-start_time")], "Dátum vagy típus")
        self.button("GPX/TCX import", self.load, I.DOWNLOAD)
        self.button("GPX export", self.save, I.SHARE)
        self.button("Felvitel", self.add, I.ADD)
        self.button("Szerkesztés", self.edit, I.EDIT)
        self.button("Törlés", self.remove, I.DELETE)

    @property
    def cur(self):
        i = self.list.currentRow()
        return self.ids[i] if 0 <= i < len(self.ids) else None

    def load(self):
        fs, _ = QFileDialog.getOpenFileNames(self, "Futás importálása", "", "GPX vagy TCX (*.gpx *.tcx)")
        rid = None
        for f in fs:
            try:
                rid = self.st.import_track(pathlib.Path(f).read_text("utf-8-sig"))
            except (ValueError, OSError, KeyError) as e:
                info(self, f"{pathlib.Path(f).name}: {e}", False)
        if rid:
            info(self, "Beimportálva.")
            self.select(rid)

    def save(self):
        if not self.cur or len(self.st.points(self.cur)) < 2:
            return info(self, "Ehhez a futáshoz nincs útvonal.", False)
        f, _ = QFileDialog.getSaveFileName(self, "GPX mentése", f"futas-{local_date(self.st.db.get('runs', self.cur)['start_time'])}.gpx", "GPX (*.gpx)")
        if f:
            pathlib.Path(f).write_text(self.st.export_gpx(self.cur), "utf-8")
            info(self, "Elmentve.")

    def edit(self):
        r = self.st.db.get("runs", self.cur) if self.cur else None
        if not r:
            return
        d = Form(self.window(), "Szerkesztés", [("t", "Típus", combo(None, views.run_types(), r["run_type"])), ("n", "Megjegyzés", line(r["note"]))])
        if d.exec():
            self.st.db.put("runs", {"id": r["id"], "run_type": d.f["t"].currentData(), "note": d.text("n")})
            self.st.process_run(r["id"])
            self.refresh(True)

    def add(self):
        """Kézi felvitel: futópad, úszás vagy bármi, amit a telefon nem rögzített."""
        now = dt.datetime.now()
        when = lambda w: dt.datetime.strptime(f"{w.f['d'].date().toString('yyyy-MM-dd')} {w.text('t')}", "%Y-%m-%d %H:%M").astimezone()

        def check(w):
            try:
                when(w)
            except ValueError:
                return "A kezdést óra:perc alakban add meg, például 18:30."
            m, km, v = dbl(w.text("m")), dbl(w.text("km")), dbl(w.text("v"))
            if not m or not 1 <= m <= 1440:
                return "Add meg, hány percig tartott."
            if (w.text("km") and not km) or (w.text("v") and not (v and 1 <= v <= 30)):
                return "Ellenőrizd a távot és a sebességet."
            return None if km or v or conf.sport(w.f["k"].currentData()) != "run" else "Add meg a távot."
        w = Form(self.window(), "Mozgás felvitele", [("k", "Típus", combo(None, views.run_types(), "TREADMILL")), ("d", "Nap", date_edit(today())), ("t", "Kezdés", line(f"{now - dt.timedelta(hours=1):%H:%M}")), ("m", "Időtartam (perc)", line("", "30")),
                                                     ("v", "Futópad sebessége (km/h)", line("", "10 – ebből számolom a távot")), ("km", "Vagy a táv (km)", line("", "ha tudod")), ("n", "Megjegyzés", line())], check)
        if w.exec():
            try:
                rid = self.st.add_run(w.f["k"].currentData(), when(w), dbl(w.text("m")), dbl(w.text("km")), dbl(w.text("v")), note=w.text("n"))
            except ValueError as e:
                return info(self, str(e), False)
            self.select(rid)

    def remove(self):
        if self.cur and confirm(self, "Törlöd ezt az edzést?", "Az útvonal és az elemzés is törlődik, a telefonról is."):
            self.st.delete_run(self.cur)
            self.refresh()


class HostPage(Page):
    """Egyetlen lapot tartalmazó oldal."""

    def __init__(self, win, name, make):
        super().__init__(win, name)
        self.tab = make(self)
        self.box.addWidget(self.tab, 1)

    def refresh(self, keep=False):
        self.tab.refresh(keep)


class RunsPage(HostPage):
    title, icon = "Futások és séták", I.SPEED_HIGH


class ComparePage(WebPage):
    title, icon, view = "Összehasonlítás", I.TILES, "compare"

    def __init__(self, win):
        super().__init__(win, "compare")
        self.a = combo(self, [])
        self.a.setMinimumWidth(320)
        self.a.currentIndexChanged.connect(lambda _: self.a.currentData() and self.reset("compare", self.a.currentData(), None))
        self.head.addWidget(self.a)
        self.stack = [("compare", "", None)]

    def refresh(self, keep=False):
        rs = self.st.db.rows("runs", "-start_time")
        cur = self.stack[-1][1]
        if rs and cur not in {r["id"] for r in rs}:
            cur = rs[0]["id"]
            self.stack = [("compare", cur, None)]
        self.a.blockSignals(True)
        self.a.clear()
        for r in rs:
            self.a.addItem(f"{views.hu(local_date(r['start_time']))} {views.run_title(r)}", userData=r["id"])
        self.a.setCurrentIndex(self.a.findData(cur))
        self.a.blockSignals(False)
        super().refresh(keep)


class TrendsPage(Tabs):
    title, icon = "Trendek", I.MARKET

    def __init__(self, win):
        super().__init__(win, "trends", [("trends", "Trendek és rekordok", lambda: WebTab(self, "trends")), ("heatmap", "Hőtérkép", lambda: WebTab(self, "heatmap"))])


class SleepPage(WebPage):
    title, icon, view = "Alvás", I.QUIET_HOURS, "sleep"

    def __init__(self, win):
        super().__init__(win, "sleep")
        self.day = today()

    def refresh(self, keep=False):
        if self.day != today():  # új nap: az új éjszaka jön
            self.day, self.stack = today(), [("sleep",)]
        super().refresh(keep)


class TeachTab(Tab):
    def __init__(self, page, win):
        super().__init__(page)
        self.box.addWidget(StrongBodyLabel("Tanítsd az asszisztenst", self))
        n = CaptionLabel("Kérdezz, értékeld a választ, és legközelebb ehhez igazodik. A kiejtésedből is tanul: a kijavított félrehallást megjegyzi. A telefonnal közös a tudása.", self)
        n.setWordWrap(True)
        self.box.addWidget(n)
        self.ask = AskBox(win, self)
        self.box.addWidget(self.ask)
        self.box.addStretch(1)

    def refresh(self, keep=False):
        self.ask.refresh()


class CoachPage(Tabs):
    title, icon = "Coach", I.ROBOT

    def __init__(self, win):
        super().__init__(win, "coach", [(k, t, lambda k=k: WebTab(self, "coach", k)) for k, t in views.TABS] + [("teach", "Tanítás", lambda: TeachTab(self, win))])


class Bus(QObject):
    changed = Signal(list)  # a szerver szálából jön, a felület szálán kezeljük


def fit(saved, screens):
    """Az ablak helye: ahol legutóbb volt, de mindig egészben a képernyőn; elsőre, vagy ha az a képernyő már nincs meg, középen. Az első képernyő a fő."""
    size, area = (1320, 860), screens[0]
    middle = True
    if saved:
        old = QRect(*saved[:4])
        size = (old.width(), old.height())
        seen = [(x.width() * x.height(), -i) for i, s in enumerate(screens) for x in [s.intersected(old)] if not x.isEmpty()]
        if seen:
            area, middle = screens[-max(seen)[1]], False
    r = QRect(0, 0, min(size[0], area.width()), min(size[1], area.height()))
    if middle:
        r.moveCenter(area.center())
    else:
        r.moveTo(old.topLeft())
    r.moveTo(max(area.left(), min(r.left(), area.right() + 1 - r.width())), max(area.top(), min(r.top(), area.bottom() + 1 - r.height())))
    return r


class MainWindow(FluentWindow):
    def setMicaEffectEnabled(self, isEnabled):
        """Az áttetsző Windows 11-háttér helyett mindig tömör színt rajzolunk: sötét rendszeren a világos téma alatt fekete maradna."""

    def __init__(self, st: Store, cfg: dict, server_error="", brain=None):
        super().__init__()
        self.st, self.cfg, self.server_error, self.last_sync, self.told = st, cfg, server_error, cfg["synced"], False
        if sys.platform.startswith("linux"):  # az alkalmazásszintű eseményszűrő ott összeomlasztja a WebEngine-t (Windowson nincs ilyen)
            QApplication.instance().removeEventFilter(self)
        self.setWindowTitle(f"RunnerAPP {update.VERSION}")
        self.setWindowIcon(QIcon(str(ICON)))
        self.apply_theme()
        self.moved = QTimer(self, singleShot=True, interval=800)
        self.moved.timeout.connect(self.keep_place)
        self.brain, self.ear = brain or Brain(st.db, cfg), Ear()
        self.gate = gate.Gate(st.db, cfg)
        self.gate.start()
        self.pages = {p.objectName(): p for p in (HomePage(self), RunsPage(self, "runs", RunList), ComparePage(self), TrendsPage(self), TrainingPage(self), FoodPage(self), SleepPage(self), CoachPage(self), ProfilePage(self), CustomPage(self), SettingsPage(self))}
        for k, p in self.pages.items():
            self.addSubInterface(p, p.icon, p.title, NavigationItemPosition.BOTTOM if k in ("profile", "custom", "settings") else NavigationItemPosition.SCROLL)  # alacsony ablaknál a lista görgethető
        self.listener = Listener(self)
        self.navigationInterface.setExpandWidth(230)
        self.navigationInterface.setMinimumExpandWidth(1100)  # keskenyebb ablaknál a menü ikonokra csukódik
        self.setMinimumSize(480, 420)
        if sys.platform == "win32":  # az első webes nézet új natív ablakot kér: a keretet és a Mica hátteret még megjelenítés előtt vissza kell állítani
            self.updateFrameless()
            self.setMicaEffectEnabled(True)
        self.put()
        self.stackedWidget.currentChanged.connect(lambda _: self.current().refresh())
        self.qr = None
        self.bus = Bus()
        self.bus.changed.connect(self.synced)
        self.wait = QTimer(self, singleShot=True)
        self.wait.timeout.connect(self.soft_refresh)
        st.db.listeners.append(self.bus.changed.emit)
        self.current().refresh()
        self.day = today()
        self.midnight = QTimer(self, interval=60000)
        self.midnight.timeout.connect(self.new_day)
        self.midnight.start()
        QTimer.singleShot(500, self.upgrade)
        QTimer.singleShot(5000, self.daily_chores)
        self.new, self.busy = None, ""  # a talált frissítés, illetve ami épp folyik vele
        self.update_timer = QTimer(self, interval=12 * 3600 * 1000)
        self.update_timer.timeout.connect(self.auto_check)
        if update.can_install():
            self.update_timer.start()
            QTimer.singleShot(8000, self.auto_check)

    # --- frissítés ---
    def auto_check(self):
        if self.cfg["update_check"] and not self.new and not self.busy:
            self.find_update(True)

    def find_update(self, quiet=False):
        """Új kiadás keresése; quiet: csak akkor szól, ha talált."""
        self.set_busy("Keresem az új verziót…")

        def done(r, e):
            self.set_busy("")
            if r:
                self.new = r
                self.offer_update()
            elif not quiet:
                info(self, "Most nem érem el a GitHubot. Próbáld meg később." if e else "Ez a legfrissebb verzió.", not e)
            self.pages["settings"].show_update()
        background(update.check, done)

    def offer_update(self):
        b = InfoBar(InfoBarIcon.INFORMATION, "Új verzió", f"Megjelent a RunnerAPP {self.new['version']}.", duration=-1, position=InfoBarPosition.BOTTOM_RIGHT, parent=self)
        x = PushButton("Frissítés most", b)
        x.clicked.connect(lambda: (b.close(), self.run_update()))
        b.addWidget(x)
        theme.button(x)
        settle(b).show()  # csak a gombbal együtt mérve kerül jó helyre

    def run_update(self):
        if self.busy or not self.new:
            return
        if not update.can_install():
            return info(self, "A frissítés csak a telepített Windows-programból indítható.", False)
        state = {"pct": 0}
        t = QTimer(self, interval=300)
        t.timeout.connect(lambda: self.set_busy(f"Letöltés: {state['pct']}%"))
        t.start()
        self.set_busy("Letöltés: 0%")

        def done(path, e):
            t.stop()
            self.set_busy("")
            if e:
                return info(self, f"A frissítés nem sikerült: {e}", False)
            try:
                update.install(path)
            except OSError as x:
                return info(self, f"A telepítő nem indult el: {x.strerror or x}", False)
            QApplication.quit()  # a telepítő frissít, majd újraindítja a programot
        background(lambda: update.download(self.new, lambda p: state.update(pct=p)), done)

    def set_busy(self, text):
        self.busy = text
        self.pages["settings"].show_update()

    def upgrade(self):
        """A régebbi változat jelentéseinek újraszámolása a háttérben."""
        background(lambda: self.st.tidy_plan() + self.st.upgrade_reports(), lambda n, e: n and self.soft_refresh())

    def current(self) -> Page:
        return self.stackedWidget.currentWidget()

    def show_page(self, k):
        self.switchTo(self.pages[k])

    # --- hivatkozások a webes nézetekből ---
    def go(self, link: str, src):
        k, *a = link.split("/")
        if k == "page" and a[0] in self.pages:
            self.show_page(a[0])
        elif k == "run":
            self.show_page("runs")
            self.pages["runs"].tab.select(a[0])
        elif k == "compare":
            p = self.pages["compare"]
            p.stack = [("compare", a[0], a[1] if len(a) > 1 and a[1] else None)]
            self.show_page("compare")
            p.refresh()
        elif k == "goal":
            self.st.set_primary(a[0])
            info(self, "Megváltozott az elsődleges célod, a heti tervet hozzáigazítottuk.")
            src.refresh(True)
        elif k == "apply":
            d = self.st.apply_change(a[0])
            info(self, f"Átírtam a tervet: {views.hu(d)}" if d else "A terv már rendben van.")
            src.refresh(True)
        elif k == "top":
            views.chosen["top"] = a[0]
            src.refresh(True)
        elif k == "belt":
            r = self.st.db.get("runs", a[0])
            old = r["distance_m"] / r["duration_s"] * 3.6 if r["duration_s"] and r["distance_m"] >= 10 else None
            w = Form(self, "Futópad", [("v", "Mekkora km/órára volt állítva?", line(num(old) if old else "", "10"))], lambda w: None if (v := dbl(w.text("v"))) and 1 <= v <= 30 else "1 és 30 km/h közötti számot adj meg.")
            if w.exec():
                self.st.set_belt(a[0], dbl(w.text("v")))
                src.refresh(True)
        elif k == "sport":
            self.st.db.put("runs", {"id": a[0], "run_type": a[1]})
            self.st.process_run(a[0])
            info(self, f"Átírva: {views.type_name(a[1])}")
            src.refresh(True)
        elif k == "sleep":
            src.reset("sleep", a[0])
        elif k == "range":
            src.stack[-1] = (src.stack[-1][0], int(a[0]))
            src.refresh(True)
        elif k == "answer":
            if a[0].startswith("plan:") and a[1] == "change" and not life.replan(self, self.st):
                return
            told = self.st.answer(a[0], a[1])
            info(self, "Elkészült az új terv." if a[1] == "change" else told)
            src.refresh(True)
        elif k == "runtoday":
            self.st.set_setting("s:run_today", {"date": today(), "run": a[0] == "yes"})
            src.refresh(True)
            if a[0] == "yes":
                life.before_run(self, self.st)
        elif k == "break":
            if life.new_break(self, self.st):
                info(self, "Mentve, a terv igazodik hozzá.")
                src.refresh(True)
        elif k == "qr":
            self.show_qr()
        elif k == "idea":
            d = views.idea.get("day")
            if a[0] == "day" or not d:
                views.idea["day"] = self.st.day_ideas(random.randrange(1 << 30))
            elif new := self.st.meal_idea(d["meals"][int(a[0])]["slot"], random.randrange(1 << 30), [m["code"] for m in d["meals"]]):
                d["meals"][int(a[0])] = new
                d["totals"] = {x: sum(m["totals"][x] for m in d["meals"]) for x in d["totals"]}
            src.refresh(True)
        elif k == "idealog":
            m = views.idea["day"]["meals"][int(a[0])]
            self.st.log_idea(m, today())
            info(self, f"Naplózva: {m['name']}")
            src.refresh(True)
        elif k == "feel":
            self.st.set_run_info(a[0], feel=int(a[1]))
            src.refresh(True)
        elif k == "shoe":
            if a[0] == "new":
                life.new_shoe(self, self.st)
            else:
                off = self.st.run_info(a[0]).get("shoe_id") == a[1]
                self.st.set_run_info(a[0], shoe_id=None if off else a[1])
            src.refresh(True)
        elif k == "tab":
            self.show_page("coach")
            self.pages["coach"].select(a[0])
        elif k == "period":
            if self.st.period_report(a[0], today()):
                self.open_view(src, "report", views.uid("report", f"{a[0]}:{today()}"))
        elif k in views.PAGES:
            self.open_view(src, k, *a)

    def show_qr(self):
        self.qr = life.QrDialog(self, addresses(), self.cfg["port"], self.cfg["token"])
        self.qr.exec()
        self.qr = None

    def open_view(self, src, *view):
        if hasattr(src, "open"):
            src.open(*view)
        else:
            t = self.pages["coach"]
            self.show_page("coach")
            t.select("overview")
            t.tab("overview").open(*view)

    # --- szinkron és idő ---
    def synced(self, tables):
        now = f"{dt.datetime.now():%Y-%m-%dT%H:%M}"
        if now != self.last_sync:
            self.last_sync = now
            self.set_cfg(synced=now)
        self.pages["settings"].show_sync()
        if self.qr:
            self.qr.connected()
        if tables:
            self.wait.start(700)

    def blocker(self):
        """Ami miatt most nem szabad frissíteni: nyitott ablak, vagy mező, amelybe az aktuális oldalon épp gépelnek."""
        w = QApplication.focusWidget()
        if QApplication.activeModalWidget():
            return QApplication.activeModalWidget()
        typing = isinstance(w, (QLineEdit, QAbstractSpinBox, QTextEdit)) and not isinstance(w, SearchLineEdit)  # a kereső szűrése megmarad
        return w if typing and w.isVisible() and self.current().isAncestorOf(w) else None

    def soft_refresh(self):
        """Frissítés szinkron után; gépelés közben megvárjuk a végét."""
        if not self.isVisible():
            return
        if self.blocker():
            self.wait.start(4000)
        else:
            self.current().refresh(True)

    def new_day(self):
        if self.day != today():
            self.day = today()
            self.soft_refresh()
            self.daily_chores()
        self.remind()

    # --- napi teendők a háttérben ---
    def daily_chores(self):
        """Előbb mentés, és csak utána törlődnek a régi részletes adatok."""
        db = paths.data_dir() / "runnerapp.db"

        def work():
            err = ""
            if self.cfg["backup_dir"] and self.cfg["backup_done"] != today():
                try:
                    backup.run(db, self.cfg["backup_dir"])
                except OSError as e:
                    err = str(e.strerror or e)
            return err, 0 if err else self.st.purge_details(self.cfg["keep_days"])

        def done(r, e):
            err = e or r[0]
            if self.cfg["backup_dir"] and not err:
                self.set_cfg(backup_done=today())
            elif err:
                info(self, f"A mai biztonsági mentés nem sikerült: {err}", False)
            self.pages["settings"].show_backup()
        background(work, done)

    def remind(self):
        """Tálcaüzenet: vasárnap este a heti összegzés, napközben a várakozó kérdés. Mindegyik legfeljebb egyszer."""
        if not self.cfg["notify"] or not hasattr(self, "tray") or self.isActiveWindow():
            return
        now, told = dt.datetime.now(), dict(self.cfg["told"])
        if now.weekday() == 6 and now.hour >= 18 and told.get("week") != monday():
            if r := self.st.period_report("WEEK", today()):
                told["week"] = monday()
                m = r["metrics"]
                self.tray.showMessage("A heted", f"{num(m['km'])} km futás, {m['workouts']} edzés. {r['title']}", QIcon(str(ICON)))
        elif 9 <= now.hour < 21 and told.get("ask") != today() and (q := self.st.questions()):
            told["ask"] = today()
            self.tray.showMessage(q[0]["title"], q[0]["text"], QIcon(str(ICON)))
        if told != self.cfg["told"]:
            self.set_cfg(told=told)

    def set_cfg(self, **kw):
        self.cfg.update(kw)
        try:
            config.save(self.cfg)
        except OSError as e:
            info(self, f"A beállítást nem tudtam elmenteni: {e.strerror or e}", False)

    def apply_theme(self):
        setTheme({"light": Theme.LIGHT, "dark": Theme.DARK}.get(self.cfg["theme"], Theme.AUTO))
        theme.use(self.cfg["scheme"])
        setThemeColor(theme.colors()["strong"])
        a, b = theme.colors(False), theme.colors(True)
        self.setCustomBackgroundColor(a["bg"], b["bg"])
        setCustomStyleSheet(self.stackedWidget, *(f"StackedWidget{{background:{x['bg']};border:none}}" for x in (a, b)))
        for w in self.findChildren(PushButton):
            if type(w) in (PushButton, PrimaryPushButton):
                theme.button(w)
        if hasattr(self, "pages"):
            self.current().refresh(True)

    # --- ablak és tálca ---
    def resizeEvent(self, e):
        """Széles ablaknál kinyílik a menü, keskenynél ikonokra csukódik; közte a felhasználó választása marad."""
        super().resizeEvent(e)
        self.later()
        wide = self.width() >= 1200
        if hasattr(self, "pages") and wide != getattr(self, "wide", None):
            self.wide = wide
            self.navigationInterface.panel.expand(False) if wide else self.navigationInterface.panel.collapse()

    def moveEvent(self, e):
        super().moveEvent(e)
        self.later()

    def later(self):
        if hasattr(self, "moved") and self.isVisible():
            self.moved.start()

    def put(self):
        w, main = self.cfg["window"], QApplication.primaryScreen()
        try:
            r = fit(w, [s.availableGeometry() for s in [main] + [s for s in QApplication.screens() if s is not main]])
        except (TypeError, ValueError):  # kézzel elrontott beállítás
            w, r = None, fit(None, [main.availableGeometry()])
        self.setGeometry(r)
        if w and w[4:] == [True]:
            self.setWindowState(Qt.WindowState.WindowMaximized)

    def keep_place(self):
        """Megjegyzi az ablak helyét és méretét; teljes méretnél az előtte lévőt is, hogy vissza lehessen térni rá."""
        if self.isMinimized() or not self.isVisible():
            return
        big = self.isMaximized()
        g = self.normalGeometry() if big else self.geometry()
        new = [g.x(), g.y(), g.width(), g.height(), big]
        if new != self.cfg["window"] and g.width() > 0:
            self.set_cfg(window=new)

    def showEvent(self, e):
        super().showEvent(e)
        if hasattr(self, "pages"):
            self.current().refresh(True)

    def bring_up(self):
        if self.isMinimized():
            self.setWindowState(self.windowState() & ~Qt.WindowState.WindowMinimized)  # a teljes méret megmarad
        self.show()
        self.raise_()
        self.activateWindow()

    def closeEvent(self, e):
        e.ignore()
        self.keep_place()
        self.hide()
        if not self.told and hasattr(self, "tray"):
            self.told = True
            self.tray.showMessage("RunnerAPP", "A háttérben tovább fut, hogy a telefon szinkronizálni tudjon. Kilépni a tálcaikonról tudsz.", QIcon(str(ICON)))

    def add_tray(self):
        self.tray = QSystemTrayIcon(QIcon(str(ICON)), self)
        self.tray.setToolTip("RunnerAPP: " + (self.server_error or f"a szinkronszerver fut (port: {self.cfg['port']})"))
        m = SystemTrayMenu(parent=self)
        m.addActions([Action(I.HOME, "Megnyitás", triggered=self.bring_up), Action(I.CLOSE, "Kilépés", triggered=lambda: (self.listener.close_down(), QApplication.quit()))])
        self.tray.setContextMenu(m)
        self.tray.activated.connect(lambda r: self.bring_up() if r in (QSystemTrayIcon.ActivationReason.Trigger, QSystemTrayIcon.ActivationReason.DoubleClick) else None)
        self.tray.show()


class ThemeWatch(SystemThemeListener):
    """A rendszer világos/sötét váltását követi, ha a téma „auto”."""

    def __init__(self, win):
        super().__init__(win)
        self.win = win
        from qfluentwidgets import qconfig
        qconfig.themeChanged.connect(lambda *_: win.current().refresh(True))

    def _onThemeChanged(self, theme):
        if self.win.cfg["theme"] == "auto":
            super()._onThemeChanged(theme)
