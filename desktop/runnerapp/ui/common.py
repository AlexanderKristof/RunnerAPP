"""Közös felületelemek: webes nézet, táblázat, ablakok, háttérfeladat."""
import json

from PySide6.QtCore import QLocale, QObject, QRunnable, Qt, QThreadPool, QUrl, Signal
from PySide6.QtGui import QColor, QDesktopServices
from PySide6.QtWebEngineCore import QWebEnginePage
from PySide6.QtWebEngineWidgets import QWebEngineView
from PySide6.QtWidgets import QAbstractItemView, QHBoxLayout, QHeaderView, QTableWidgetItem, QVBoxLayout, QWidget
from qfluentwidgets import (BodyLabel, CaptionLabel, ComboBox, CompactDoubleSpinBox, FluentIcon, InfoBar, InfoBarPosition, LineEdit, ListWidget, MessageBox, MessageBoxBase, PrimaryPushButton, PushButton, SearchLineEdit,
                            SegmentedWidget, SubtitleLabel, TableWidget, TitleLabel, TransparentToolButton, isDarkTheme)
from PySide6.QtWidgets import QStackedWidget

from .. import views

QLocale.setDefault(QLocale(QLocale.Language.Hungarian, QLocale.Country.Hungary))  # tizedesvessző a számmezőkben


def dbl(s):
    """Magyar vagy angol tizedesjelű szám; üres vagy hibás szövegre None."""
    try:
        return float(str(s).strip().replace(" ", "").replace(",", "."))
    except ValueError:
        return None


def seconds(s: str):
    """perc:mp vagy óra:perc:mp"""
    try:
        p = [int(x) for x in s.split(":")]
    except ValueError:
        return None
    return p[0] * 60 + p[1] if len(p) == 2 else p[0] * 3600 + p[1] * 60 + p[2] if len(p) == 3 else None


def info(w, text, ok=True):
    f = InfoBar.success if ok else InfoBar.error
    f("", text, duration=3500 if ok else 7000, position=InfoBarPosition.BOTTOM_RIGHT, parent=w.window())


def confirm(w, title, text, yes="Törlés") -> bool:
    m = MessageBox(title, text, w.window())
    m.yesButton.setText(yes)
    m.cancelButton.setText("Mégse")
    return bool(m.exec())


class _Signals(QObject):
    done = Signal(object, object)


class _Job(QRunnable):
    def __init__(self, f, sig):
        super().__init__()
        self.f, self.sig = f, sig

    def run(self):
        try:
            r = (self.f(), None)
        except Exception as e:  # a hiba szövege a felhasználónak megy
            r = (None, str(e) or type(e).__name__)
        self.sig.done.emit(*r)


_jobs = set()


def background(f, done):
    """f() egy háttérszálon fut, done(eredmény, hibaszöveg) a felület szálán."""
    s = _Signals()
    _jobs.add(s)

    def fin(r, e):
        _jobs.discard(s)
        done(r, e)
    s.done.connect(fin, Qt.ConnectionType.QueuedConnection)
    QThreadPool.globalInstance().start(_Job(f, s))


class _Page(QWebEnginePage):
    link = Signal(str)

    def acceptNavigationRequest(self, url: QUrl, kind, main):
        if url.host() == "127.0.0.1" and url.path().startswith("/go/"):
            self.link.emit(url.path()[4:])
            return False
        if url.scheme() in ("http", "https") and url.host() != "127.0.0.1":
            QDesktopServices.openUrl(url)
            return False
        return True


class Web(QWebEngineView):
    """A views.py kártyáit rajzolja ki. A hivatkozások az ablak go() függvényéhez futnak.

    Nem FramelessWebEngineView: az minden példánynál újraállítja a főablak kereteit, ami Windowson elrejti a már látható ablakot.
    Ezt a MainWindow egyszer, a megjelenítés előtt teszi meg."""
    link = Signal(str)
    base = ""  # http://127.0.0.1:<port>/ui/index.html, indításkor állítjuk be

    def __init__(self, parent):
        super().__init__(parent)
        p = _Page(self)
        p.link.connect(self.link)
        self.setPage(p)
        self.cards, self.ready = None, False
        self.setContextMenuPolicy(Qt.ContextMenuPolicy.NoContextMenu)
        self.loadFinished.connect(self._loaded)
        self._bg()
        self.load(QUrl(self.base))

    def _bg(self):
        self.page().setBackgroundColor(QColor("#272727" if isDarkTheme() else "#f9f9f9"))

    def _loaded(self, ok):
        self.ready = ok
        if ok and self.cards is not None:
            self.show_cards(self.cards)

    def show_cards(self, cards, keep=False):
        self.cards = cards
        self._bg()
        if self.ready:
            self.page().runJavaScript("render(%s)" % json.dumps({"dark": isDarkTheme(), "cards": cards, "keep": keep}))


class Page(QWidget):
    """Egy navigációs oldal: cím, gombsor, tartalom."""
    icon = FluentIcon.HOME
    title = ""

    def __init__(self, win, name):
        super().__init__(win)
        self.win, self.st = win, win.st
        self.setObjectName(name)
        self.box = QVBoxLayout(self)
        self.box.setContentsMargins(0, 16, 0, 0)
        self.box.setSpacing(8)
        self.head = QHBoxLayout()
        self.head.setContentsMargins(24, 0, 24, 0)
        self.heading = TitleLabel(self.title, self)
        self.head.addWidget(self.heading)
        self.head.addStretch(1)
        self.box.addLayout(self.head)

    def button(self, text, f, icon=None, primary=False, layout=None):
        cls = PrimaryPushButton if primary else PushButton
        b = cls(icon, text, self) if icon else cls(text, self)
        b.clicked.connect(lambda: f())
        (layout or self.head).addWidget(b)
        return b

    def refresh(self, keep=False):
        pass


class WebPage(Page):
    """Oldal egyetlen webes nézettel és visszalépéssel."""
    view = ""

    def __init__(self, win, name):
        super().__init__(win, name)
        self.back = TransparentToolButton(FluentIcon.LEFT_ARROW, self)
        self.back.setToolTip("Vissza")
        self.back.clicked.connect(self.go_back)
        self.back.hide()
        self.head.insertWidget(0, self.back)
        self.web = Web(self)
        self.web.link.connect(lambda x: win.go(x, self))
        self.box.addWidget(self.web, 1)
        self.stack = [(self.view,)]

    def open(self, *view):
        if self.stack[-1] != view:
            self.stack.append(view)
        self.refresh()

    def go_back(self):
        if len(self.stack) > 1:
            self.stack.pop()
            self.refresh()

    def reset(self, *view):
        self.stack = [view]
        self.refresh()

    def refresh(self, keep=False):
        self.back.setVisible(len(self.stack) > 1)
        v, *a = self.stack[-1]
        self.web.show_cards(views.PAGES[v](self.st, *a), keep)


class Tabs(Page):
    """Oldal fülekkel; a lapoknak refresh() függvényük van, és az első megnyitáskor készülnek el."""

    def __init__(self, win, name, tabs):
        super().__init__(win, name)
        self.seg = SegmentedWidget(self)
        self.body = QStackedWidget(self)
        self.made, self.make, self.cur = {}, {k: f for k, _, f in tabs}, tabs[0][0]
        for k, t, _ in tabs:
            self.seg.addItem(k, t, lambda *_, k=k: self.select(k))
        row = QHBoxLayout()
        row.setContentsMargins(24, 0, 24, 0)
        row.addWidget(self.seg)
        row.addStretch(1)
        self.box.addLayout(row)
        self.box.addWidget(self.body, 1)
        self.seg.setCurrentItem(self.cur)

    def tab(self, k):
        if k not in self.made:
            self.made[k] = self.make[k]()
            self.body.addWidget(self.made[k])
        return self.made[k]

    def select(self, k):
        self.cur = k
        self.seg.setCurrentItem(k)
        self.body.setCurrentWidget(self.tab(k))
        self.refresh()

    def refresh(self, keep=False):
        t = self.tab(self.cur)
        self.body.setCurrentWidget(t)
        t.refresh(keep)


class Tab(QWidget):
    def __init__(self, page):
        super().__init__(page)
        self.p, self.win, self.st = page, page.win, page.st
        self.box = QVBoxLayout(self)
        self.box.setContentsMargins(24, 4, 24, 16)
        self.bar = QHBoxLayout()
        self.box.addLayout(self.bar)

    def button(self, text, f, icon=None, primary=False, layout=None):
        return Page.button(self, text, f, icon, primary, layout or self.bar)

    def refresh(self, keep=False):
        pass


class WebTab(QWidget):
    def __init__(self, page, *view):
        super().__init__(page)
        self.p, self.st, self.stack = page, page.st, [view]
        b = QVBoxLayout(self)
        b.setContentsMargins(0, 0, 0, 0)
        self.back = TransparentToolButton(FluentIcon.LEFT_ARROW, self)
        self.back.setToolTip("Vissza")
        self.back.clicked.connect(self.go_back)
        self.back.hide()
        b.addWidget(self.back)
        b.setAlignment(self.back, Qt.AlignmentFlag.AlignLeft)
        self.web = Web(self)
        self.web.link.connect(lambda x: page.win.go(x, self))
        b.addWidget(self.web, 1)

    open, go_back, reset, refresh = WebPage.open, WebPage.go_back, WebPage.reset, WebPage.refresh


def table(parent, heads, stretch=0) -> TableWidget:
    t = TableWidget(parent)
    t.setBorderVisible(True)
    t.setBorderRadius(8)
    t.setWordWrap(False)
    t.setColumnCount(len(heads))
    t.setHorizontalHeaderLabels(heads)
    t.verticalHeader().hide()
    t.setSelectionBehavior(QAbstractItemView.SelectionBehavior.SelectRows)
    t.setSelectionMode(QAbstractItemView.SelectionMode.SingleSelection)
    t.horizontalHeader().setSectionResizeMode(QHeaderView.ResizeMode.ResizeToContents)
    t.horizontalHeader().setSectionResizeMode(stretch, QHeaderView.ResizeMode.Stretch)
    return t


def fill(t, rows, edit=(), checks=()):
    """rows: [(id, [cellák])]; edit: szerkeszthető oszlopok; checks: jelölőnégyzetes oszlopok"""
    keep, pos = selected(t), t.verticalScrollBar().value()
    t.blockSignals(True)
    t.setRowCount(len(rows))
    for i, (rid, cells) in enumerate(rows):
        for j, v in enumerate(cells):
            x = QTableWidgetItem("" if j in checks else str(v if v is not None else ""))
            fl = Qt.ItemFlag.ItemIsEnabled | Qt.ItemFlag.ItemIsSelectable
            if j in checks:
                fl |= Qt.ItemFlag.ItemIsUserCheckable
                x.setCheckState(Qt.CheckState.Checked if v else Qt.CheckState.Unchecked)
            elif j in edit:
                fl |= Qt.ItemFlag.ItemIsEditable
            x.setFlags(fl)
            x.setData(Qt.ItemDataRole.UserRole, rid)
            t.setItem(i, j, x)
        if rid is not None and rid == keep:
            t.selectRow(i)
    t.blockSignals(False)
    t.verticalScrollBar().setValue(pos)


def selected(t):
    i = t.currentItem()
    return i.data(Qt.ItemDataRole.UserRole) if i else None


class Picker(MessageBoxBase):
    """Kereshető lista; items: [(érték, szöveg)], amount: mennyiségmező (címke, alapérték függvénye)."""

    def __init__(self, win, title, items, amount=None, slots=None, slot=None, online=None):
        super().__init__(win)
        self.items, self.amount = items, amount
        self.viewLayout.addWidget(SubtitleLabel(title, self))
        self.q = SearchLineEdit(self)
        self.q.setPlaceholderText("Keresés")
        self.q.textChanged.connect(self.filter)
        self.viewLayout.addWidget(self.q)
        self.list = ListWidget(self)
        self.list.setMinimumSize(520, 340)
        self.list.itemDoubleClicked.connect(lambda _: self.accept() if not amount else None)
        self.viewLayout.addWidget(self.list, 1)
        row = QHBoxLayout()
        self.viewLayout.addLayout(row)
        self.slot = None
        if slots:
            self.slot = combo(self, slots, slot)
            row.addWidget(self.slot)
        if amount:
            row.addWidget(BodyLabel(amount[0], self))
            self.n = spin(self, 100, 0, 5000, 0)
            row.addWidget(self.n)
            self.list.currentRowChanged.connect(self._amount)
        row.addStretch(1)
        if online:
            self.ob = PushButton(FluentIcon.GLOBE, "Keresés az Open Food Facts-ban", self)
            self.ob.clicked.connect(lambda: online(self))
            row.addWidget(self.ob)
        self.yesButton.setText("Hozzáadás")
        self.cancelButton.setText("Mégse")
        self.filter("")

    def _amount(self, i):
        if 0 <= i < len(self.shown):
            self.n.setValue(self.amount[1](self.shown[i][0]))

    def filter(self, q):
        w = q.lower().split()
        self.shown = [x for x in self.items if all(y in x[1].lower() for y in w)][:300]
        self.list.clear()
        self.list.addItems([x[1] for x in self.shown])
        if self.shown:
            self.list.setCurrentRow(0)

    def value(self):
        i = self.list.currentRow()
        return self.shown[i][0] if 0 <= i < len(self.shown) else None

    def validate(self):
        return self.value() is not None


class Form(MessageBoxBase):
    """Egyszerű űrlap; fields: [(kulcs, címke, widget)]"""

    def __init__(self, win, title, fields, check=None, yes="Mentés"):
        super().__init__(win)
        self.check = check
        self.viewLayout.addWidget(SubtitleLabel(title, self))
        self.f = {}
        for k, label, w in fields:
            w.setParent(self)
            if label:
                self.viewLayout.addWidget(BodyLabel(label, self))
            self.viewLayout.addWidget(w)
            self.f[k] = w
        self.err = CaptionLabel("", self)
        self.err.setTextColor(QColor("#c42b1c"), QColor("#ff99a4"))
        self.err.hide()
        self.viewLayout.addWidget(self.err)
        self.widget.setMinimumWidth(420)
        self.yesButton.setText(yes)
        self.cancelButton.setText("Mégse")

    def text(self, k):
        return self.f[k].text().strip()

    def validate(self):
        e = self.check(self) if self.check else None
        self.err.setVisible(bool(e))
        self.err.setText(e or "")
        return not e


def line(text="", hint=""):
    w = LineEdit()
    w.setText("" if text is None else str(text))
    w.setPlaceholderText(hint)
    return w


def combo(parent, items, value=None, f=None) -> ComboBox:
    """items: [(érték, szöveg)]"""
    c = ComboBox(parent)
    for v, t in items:
        c.addItem(t, userData=v)
    i = c.findData(value)
    c.setCurrentIndex(i if i >= 0 else 0)
    if f:
        c.currentIndexChanged.connect(lambda _: f(c.currentData()))
    return c


def spin(parent, v, lo, hi, dec=1, step=None, suffix="", f=None):
    s = CompactDoubleSpinBox(parent)
    s.setDecimals(dec)
    s.setRange(lo, hi)
    s.setSingleStep(step or (1 if dec else 10))
    s.setSuffix(suffix)
    s.setValue(v)
    s.setKeyboardTracking(False)
    if f:
        s.valueChanged.connect(f)
    return s


def ask_text(w, title, label, text="", yes="Mentés"):
    d = Form(w.window(), title, [("t", label, line(text))], lambda f: None if f.text("t") else "Ez a mező nem lehet üres.", yes)
    return d.text("t") if d.exec() else None
