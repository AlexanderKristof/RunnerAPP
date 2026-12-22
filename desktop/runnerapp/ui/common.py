"""Közös felületelemek: webes nézet, táblázat, ablakok, háttérfeladat."""
import json

from PySide6.QtCore import QDate, QLocale, QObject, QPoint, QRect, QRunnable, QSize, Qt, QThreadPool, QTimer, QUrl, Signal
from PySide6.QtGui import QColor, QDesktopServices
from PySide6.QtWebEngineCore import QWebEnginePage
from PySide6.QtWebEngineWidgets import QWebEngineView
from PySide6.QtWidgets import QAbstractItemView, QGridLayout, QHBoxLayout, QHeaderView, QLayout, QSplitter, QTableWidgetItem, QVBoxLayout, QWidget, QWidgetItem
from qfluentwidgets import (BodyLabel, CaptionLabel, CheckBox, ComboBox, CompactDoubleSpinBox, DateEdit, FlowLayout, FluentIcon, InfoBar, InfoBarManager, InfoBarPosition, LineEdit, ListWidget, MessageBox, MessageBoxBase, PrimaryPushButton, PushButton, SearchLineEdit,
                            SegmentedWidget, SubtitleLabel, TableWidget, TitleLabel, TransparentToolButton, isDarkTheme)
from PySide6.QtWidgets import QStackedWidget

from .. import views
from . import theme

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
    settle(f("", text, duration=3500 if ok else 7000, position=InfoBarPosition.BOTTOM_RIGHT, parent=w.window()))


def settle(bar):
    """Ha egy másik értesítés épp eltűnik, a könyvtár animációja az ablakon kívül hagyhatja az újat: a végén a helyére tesszük."""
    def place():
        m = InfoBarManager.make(bar.position)
        if bar in m.infoBars.get(bar.parent(), []):
            bar.move(m._pos(bar))
    for ms in (450, 900):
        QTimer.singleShot(ms, bar, place)
    return bar


def confirm(w, title, text, yes="Törlés") -> bool:
    m = MessageBox(title, text, w.window())
    m.yesButton.setText(yes)
    m.cancelButton.setText("Mégse")
    theme.button(m.yesButton)
    theme.button(m.cancelButton)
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
        self.setMinimumSize(200, 120)
        self.setContextMenuPolicy(Qt.ContextMenuPolicy.NoContextMenu)
        self.loadFinished.connect(self._loaded)
        self._bg()
        self.load(QUrl(self.base))

    def _bg(self):
        self.page().setBackgroundColor(QColor(theme.colors()["bg"]))

    def _loaded(self, ok):
        self.ready = ok
        if ok and self.cards is not None:
            self.show_cards(self.cards)

    def show_cards(self, cards, keep=False):
        self.cards = cards
        self._bg()
        if self.ready:
            self.page().runJavaScript("render(%s)" % json.dumps({"dark": isDarkTheme(), "cards": cards, "keep": keep, "colors": theme.colors()}))


class Bar(QLayout):
    """Gombsor, amely keskeny ablaknál több sorba törik. Az addStretch() utáni elemek jobbra kerülnek, amíg egy sorban elférnek."""

    def __init__(self, parent=None, gap=8):
        super().__init__(parent)
        self.xs, self.split, self.gap = [], None, gap
        self.setContentsMargins(0, 0, 0, 0)

    def addItem(self, item):
        self.xs.append(item)

    def insertWidget(self, i, w):
        self.addChildWidget(w)
        self.xs.insert(i, QWidgetItem(w))
        if self.split is not None and i <= self.split:
            self.split += 1
        self.invalidate()

    def addStretch(self, *_):
        self.split = len(self.xs)

    def count(self):
        return len(self.xs)

    def itemAt(self, i):
        return self.xs[i] if 0 <= i < len(self.xs) else None

    def takeAt(self, i):
        return self.xs.pop(i) if 0 <= i < len(self.xs) else None

    def expandingDirections(self):
        return Qt.Orientation(0)

    def hasHeightForWidth(self):
        return True

    def heightForWidth(self, w):
        return self.place(QRect(0, 0, w, 0), False)

    def minimumSize(self):
        m, s = self.contentsMargins(), QSize()
        for x in self.xs:
            if not x.isEmpty():
                s = s.expandedTo(x.minimumSize())
        return s + QSize(m.left() + m.right(), m.top() + m.bottom())

    sizeHint = minimumSize

    def setGeometry(self, r):
        super().setGeometry(r)
        self.place(r, True)

    def place(self, r, move):
        m = self.contentsMargins()
        a = r.adjusted(m.left(), m.top(), -m.right(), -m.bottom())
        lines, w = [[]], 0
        for i, x in enumerate(self.xs):
            if x.isEmpty():
                continue
            z = x.sizeHint()
            if lines[-1] and w + self.gap + z.width() > a.width():
                lines.append([])
                w = 0
            w += (self.gap if lines[-1] else 0) + z.width()
            lines[-1].append((i, x, z))
        y = a.y()
        for ln in lines:
            h = max([z.height() for _, _, z in ln], default=0)
            free = a.width() - sum(z.width() for _, _, z in ln) - self.gap * max(0, len(ln) - 1)
            px, pushed = a.x(), False
            for i, x, z in ln:
                if len(lines) == 1 and self.split is not None and i >= self.split and not pushed:
                    px, pushed = px + max(0, free), True
                if move:
                    x.setGeometry(QRect(QPoint(px, y + (h - z.height()) // 2), QSize(min(z.width(), a.width()), z.height())))
                px += z.width() + self.gap
            y += h + self.gap
        return y - self.gap - r.y() + m.bottom()


class Split(QSplitter):
    """Lista és részletek: széles ablaknál egymás mellett (húzható határral), keskenynél egymás alatt."""
    LIMIT = 760

    def __init__(self, parent, width):
        super().__init__(Qt.Orientation.Horizontal, parent)
        self.w = width
        self.setChildrenCollapsible(False)
        self.setHandleWidth(10)
        self.setStyleSheet("QSplitter::handle{background:transparent}")
        self.moved = False  # amíg nem húzta el a határt, mi osztjuk el a helyet
        self.splitterMoved.connect(lambda *_: setattr(self, "moved", True))

    def resizeEvent(self, e):
        o = Qt.Orientation.Horizontal if self.width() >= self.LIMIT else Qt.Orientation.Vertical
        if o != self.orientation():
            self.moved = False
            self.setOrientation(o)
        super().resizeEvent(e)
        if not self.moved:
            n = self.w if o == Qt.Orientation.Horizontal else max(90, self.height() // 4)
            self.setSizes([n, max(1, (self.width() if o == Qt.Orientation.Horizontal else self.height()) - n - self.handleWidth())])


class Fields(QWidget):
    """Címkézett mezők rácsban; ahány oszlop kényelmesen elfér, legfeljebb cols."""

    def __init__(self, parent, fields, cols):
        super().__init__(parent)
        self.cols, self.now, self.xs = cols, 0, []
        self.g = QGridLayout(self)
        self.g.setContentsMargins(0, 0, 0, 0)
        self.g.setHorizontalSpacing(14)
        for label, w in fields:
            w.setParent(self)
            lb = BodyLabel(label, self)
            lb.setWordWrap(True)
            self.xs.append((lb, w))
        self.arrange(cols)

    def arrange(self, n):
        if n == self.now:
            return
        for i in range(max(n, self.now)):
            self.g.setColumnStretch(i, int(i < n))
        self.now = n
        for i, (lb, w) in enumerate(self.xs):
            self.g.addWidget(lb, i // n * 2, i % n, Qt.AlignmentFlag.AlignBottom)
            self.g.addWidget(w, i // n * 2 + 1, i % n)

    def minimumSizeHint(self):
        return QSize(150, super().minimumSizeHint().height())

    def resizeEvent(self, e):
        self.arrange(max(1, min(self.cols, self.width() // 175)))
        super().resizeEvent(e)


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
        self.head = Bar()
        self.head.setContentsMargins(24, 0, 24, 0)
        self.heading = TitleLabel(self.title, self)
        self.head.addWidget(self.heading)
        self.head.addStretch(1)
        self.box.addLayout(self.head)

    def button(self, text, f, icon=None, primary=False, layout=None):
        cls = PrimaryPushButton if primary else PushButton
        if primary and icon:
            icon = icon.colored(QColor("white"), QColor("white"))
        b = cls(icon, text, self) if icon else cls(text, self)
        theme.button(b).clicked.connect(lambda: f())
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
        self.pick = combo(self, [(k, t) for k, t, _ in tabs], self.cur, lambda k: self.select(k))  # keskeny ablaknál a fülek helyett legördülő lista
        self.seg_w = self.seg.sizeHint().width()
        row = Bar()
        row.setContentsMargins(24, 0, 24, 0)
        row.addWidget(self.seg)
        row.addWidget(self.pick)
        self.pick.hide()
        self.box.addLayout(row)
        self.box.addWidget(self.body, 1)
        self.seg.setCurrentItem(self.cur)

    def resizeEvent(self, e):
        super().resizeEvent(e)
        fits = self.width() >= max(self.seg_w, self.seg.sizeHint().width()) + 48
        self.seg.setVisible(fits)
        self.pick.setVisible(not fits)

    def tab(self, k):
        if k not in self.made:
            self.made[k] = self.make[k]()
            self.body.addWidget(self.made[k])
        return self.made[k]

    def select(self, k):
        self.cur = k
        self.seg.setCurrentItem(k)
        self.pick.blockSignals(True)
        self.pick.setCurrentIndex(self.pick.findData(k))
        self.pick.blockSignals(False)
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
        self.bar = Bar()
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
    t.horizontalHeader().setMinimumSectionSize(60)
    t.setMinimumWidth(200)
    return t


def fill(t, rows, edit=(), checks=()):
    """rows: [(id, [cellák])]; edit: szerkeszthető oszlopok; checks: jelölőnégyzetes oszlopok"""
    keep, pos = selected(t), t.verticalScrollBar().value()
    t.blockSignals(True)
    # az oszlopszélesség csak a végén, egyszer számolódjon: cellánként újramérve több száz sornál percekig tartana
    head = t.horizontalHeader()
    modes = [head.sectionResizeMode(c) for c in range(t.columnCount())]
    head.setSectionResizeMode(QHeaderView.ResizeMode.Fixed)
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
    for c, m in enumerate(modes):
        head.setSectionResizeMode(c, m)
    t.blockSignals(False)
    t.verticalScrollBar().setValue(pos)


def selected(t):
    i = t.currentItem()
    return i.data(Qt.ItemDataRole.UserRole) if i else None


class Dialog(MessageBoxBase):
    """Ablak a színvilág gombjaival."""

    def __init__(self, win):
        super().__init__(win)
        theme.button(self.yesButton)
        theme.button(self.cancelButton)


class Picker(Dialog):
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
        self.list.setMinimumSize(min(520, win.width() - 140), min(340, win.height() - 280))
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
            theme.button(self.ob).clicked.connect(lambda: online(self))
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


class Form(Dialog):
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
        self.widget.setMinimumWidth(min(420, win.width() - 80))
        self.yesButton.setText(yes)
        self.cancelButton.setText("Mégse")

    def text(self, k):
        return self.f[k].text().strip()

    def validate(self):
        e = self.check(self) if self.check else None
        self.err.setVisible(bool(e))
        self.err.setText(e or "")
        return not e


class Checks(QWidget):
    """Több választható elem egy űrlapmezőben."""

    def __init__(self, items, on=()):
        super().__init__()
        f = FlowLayout(self)
        f.setContentsMargins(0, 0, 0, 0)
        f.setHorizontalSpacing(16)
        self.box = {}
        for k, t in items:
            self.box[k] = CheckBox(t, self)
            self.box[k].setChecked(k in on)
            f.addWidget(self.box[k])

    def value(self):
        return [k for k, c in self.box.items() if c.isChecked()]


def date_edit(d=None):
    w = DateEdit()
    w.setDisplayFormat("yyyy. MM. dd.")
    w.setDate(QDate.fromString(d, "yyyy-MM-dd") if d else QDate.currentDate())
    return w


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
