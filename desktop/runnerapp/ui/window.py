"""Főablak: navigáció, futások, összehasonlítás, trendek, Coach, tálcaikon."""
import datetime as dt
import pathlib
import sys

from PySide6.QtCore import QObject, QTimer, Signal
from PySide6.QtGui import QIcon
from PySide6.QtWidgets import QAbstractSpinBox, QApplication, QFileDialog, QHBoxLayout, QLineEdit, QSystemTrayIcon, QTextEdit
from qfluentwidgets import Action, FluentIcon as I, FluentWindow, NavigationItemPosition, PlainTextEdit, SearchLineEdit, SystemThemeListener, SystemTrayMenu, Theme, setTheme, setThemeColor

from .. import ai, config, views
from ..core.util import num
from ..store import Store, local_date, today
from .common import Form, Page, Tab, Tabs, Web, WebPage, WebTab, background, combo, confirm, dbl, info, line
from .food import FoodPage
from .profile import ProfilePage, SettingsPage
from .training import ListWeb, TrainingPage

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
        super().__init__(page, "run", lambda: [(r["id"], f"{views.cap(views.rel(local_date(r['start_time'])))}\n{views.run_title(r)} · {views.TYPE_HU.get(r['run_type'], '')}") for r in self.st.db.rows("runs", "-start_time")], "Dátum vagy típus")
        self.button("GPX/TCX import", self.load, I.DOWNLOAD)
        self.button("GPX export", self.save, I.SHARE)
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
        d = Form(self.window(), "Futás szerkesztése", [("t", "Típus", combo(None, [(k, views.TYPE_HU[k]) for k in views.RUN_TYPES], r["run_type"])), ("n", "Megjegyzés", line(r["note"]))])
        if d.exec():
            self.st.db.put("runs", {"id": r["id"], "run_type": d.f["t"].currentData(), "note": d.text("n")})
            self.st.process_run(r["id"])
            self.refresh(True)

    def remove(self):
        if self.cur and confirm(self, "Törlöd a futást?", "Az útvonal és az elemzés is törlődik, a telefonról is."):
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
    title, icon = "Futások", I.SPEED_HIGH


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


class ChatTab(Tab):
    def __init__(self, page):
        super().__init__(page)
        self.turns = []
        self.web = Web(self)
        self.web.link.connect(lambda x: self.win.go(x, self))
        self.box.addWidget(self.web, 1)
        self.q = PlainTextEdit(self)
        self.q.setPlaceholderText("Pl. miért magas a pulzusom könnyű futásnál?")
        self.q.setFixedHeight(76)
        row = QHBoxLayout()
        row.addWidget(self.q, 1)
        self.box.addLayout(row)
        self.send_b = self.button("Kérdés küldése", self.send, I.SEND, True, row)

    def refresh(self, keep=False):
        on = bool(self.win.cfg["ai_key"])
        self.send_b.setEnabled(on)
        cards = [views.card("Te" if r == "user" else "Coach", views.text(*t.split("\n")), accent=r == "user") for r, t in self.turns]
        if not on:
            cards = [views.card("Kérdezd a Coachot", views.text("Ehhez saját Claude API-kulcs kell. Enélkül is minden elemzés és tanács működik."), views.actions(["Beállítások", "page/settings", True]))]
        self.web.show_cards(cards or [views.card("Kérdezd a Coachot", views.muted("A kérdésed mellé az összesített mutatóidat küldjük el, a GPS-útvonalaidat soha."))], keep)

    def send(self):
        t = self.q.toPlainText().strip()
        if not t:
            return
        turns, cfg, ctx = self.turns + [("user", t)], dict(self.win.cfg), ai.overview(self.st)
        self.send_b.setEnabled(False)
        self.send_b.setText("Gondolkodik…")

        def done(r, e):
            self.send_b.setText("Kérdés küldése")
            if e:
                info(self, e, False)
            else:
                self.turns = turns + [("assistant", r)]
                self.q.clear()
            self.refresh()
        background(lambda: ai.ask(cfg, ctx, turns), done)


class CoachPage(Tabs):
    title, icon = "Coach", I.ROBOT

    def __init__(self, win):
        super().__init__(win, "coach", [(k, t, lambda k=k: WebTab(self, "coach", k)) for k, t in views.TABS] + [("chat", "Kérdezd a Coachot", lambda: ChatTab(self))])


class Bus(QObject):
    changed = Signal(list)  # a szerver szálából jön, a felület szálán kezeljük


class MainWindow(FluentWindow):
    def __init__(self, st: Store, cfg: dict, server_error=""):
        super().__init__()
        self.st, self.cfg, self.server_error, self.last_sync, self.told = st, cfg, server_error, "", False
        self.busy = set()
        if sys.platform.startswith("linux"):  # az alkalmazásszintű eseményszűrő ott összeomlasztja a WebEngine-t (Windowson nincs ilyen)
            QApplication.instance().removeEventFilter(self)
        self.setWindowTitle("RunnerAPP")
        self.setWindowIcon(QIcon(str(ICON)))
        self.apply_theme()
        self.resize(1320, 860)
        self.pages = {p.objectName(): p for p in (HomePage(self), RunsPage(self, "runs", RunList), ComparePage(self), TrendsPage(self), TrainingPage(self), FoodPage(self), CoachPage(self), ProfilePage(self), SettingsPage(self))}
        for k, p in self.pages.items():
            self.addSubInterface(p, p.icon, p.title, NavigationItemPosition.BOTTOM if k in ("profile", "settings") else NavigationItemPosition.TOP)
        self.navigationInterface.setExpandWidth(230)
        if sys.platform == "win32":  # az első webes nézet új natív ablakot kér: a keretet és a Mica hátteret még megjelenítés előtt vissza kell állítani
            self.updateFrameless()
            self.setMicaEffectEnabled(True)
        self.stackedWidget.currentChanged.connect(lambda _: self.current().refresh())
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
        elif k == "period":
            if self.st.period_report(a[0], today()):
                self.open_view(src, "report", views.uid("report", f"{a[0]}:{today()}"))
        elif k == "ai":
            self.explain(a[0], src)
        elif k in views.PAGES:
            self.open_view(src, k, *a)

    def open_view(self, src, *view):
        if hasattr(src, "open"):
            src.open(*view)
        else:
            t = self.pages["coach"]
            self.show_page("coach")
            t.select("overview")
            t.tab("overview").open(*view)

    def explain(self, rid, src):
        if not self.cfg["ai_key"]:
            info(self, "Az AI-magyarázathoz add meg a saját Claude API-kulcsodat.", False)
            return self.show_page("settings")
        if rid in self.busy:
            return
        self.busy.add(rid)
        r, cfg = self.st.db.get("coach_reports", rid), dict(self.cfg)
        info(self, "Készül a magyarázat…")

        def done(t, e):
            self.busy.discard(rid)
            if e:
                return info(self, e, False)
            self.st.db.put("coach_reports", {"id": rid, "ai_text": t})
            src.refresh(True)
        background(lambda: ai.ask(cfg, ai.report_context(r), [("user", ai.EXPLAIN)]), done)

    # --- szinkron és idő ---
    def synced(self, tables):
        self.last_sync = f"{dt.datetime.now():%H:%M}"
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

    def set_cfg(self, **kw):
        self.cfg.update(kw)
        config.save(self.cfg)

    def apply_theme(self):
        setTheme({"light": Theme.LIGHT, "dark": Theme.DARK}.get(self.cfg["theme"], Theme.AUTO))
        setThemeColor("#0b6b62")
        if hasattr(self, "pages"):
            self.current().refresh(True)

    # --- ablak és tálca ---
    def showEvent(self, e):
        super().showEvent(e)
        if hasattr(self, "pages"):
            self.current().refresh(True)

    def bring_up(self):
        self.showNormal() if self.isMinimized() else self.show()
        self.raise_()
        self.activateWindow()

    def closeEvent(self, e):
        e.ignore()
        self.hide()
        if not self.told and hasattr(self, "tray"):
            self.told = True
            self.tray.showMessage("RunnerAPP", "A háttérben tovább fut, hogy a telefon szinkronizálni tudjon. Kilépni a tálcaikonról tudsz.", QIcon(str(ICON)))

    def add_tray(self):
        self.tray = QSystemTrayIcon(QIcon(str(ICON)), self)
        self.tray.setToolTip("RunnerAPP: " + (self.server_error or f"a szinkronszerver fut (port: {self.cfg['port']})"))
        m = SystemTrayMenu(parent=self)
        m.addActions([Action(I.HOME, "Megnyitás", triggered=self.bring_up), Action(I.CLOSE, "Kilépés", triggered=QApplication.quit)])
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
