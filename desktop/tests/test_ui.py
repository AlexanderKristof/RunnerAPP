"""A teljes ablak ablakkezelő nélkül: minden oldal megnyílik, a szerkesztők mentenek, a webes nézetek kirajzolódnak."""
import json
import os
import pathlib
import time

import pytest

os.environ.setdefault("QTWEBENGINE_DISABLE_SANDBOX", "1")
os.environ.setdefault("QTWEBENGINE_CHROMIUM_FLAGS", "--disable-gpu --proxy-server=direct://")
SHOTS = os.environ.get("RUNNERAPP_SHOTS")


@pytest.fixture(scope="module")
def win(tmp_path_factory):
    d = tmp_path_factory.mktemp("ui")
    os.environ["RUNNERAPP_DATA"] = str(d)
    from PySide6.QtWidgets import QApplication
    app = QApplication.instance() or QApplication([])
    import demo
    from runnerapp import config
    from runnerapp.db import Database
    from runnerapp.server import ServerThread, create_app
    from runnerapp.store import Store
    from runnerapp.ui.common import Web
    from runnerapp.ui.window import MainWindow
    st = Store(Database(f"sqlite:///{d / 'u.db'}"))
    ids = demo.everything(st)
    ui = ServerThread(create_app(st.db, "", pathlib.Path(__file__).resolve().parents[1] / "runnerapp/web"), "127.0.0.1", 0)
    ui.start()
    Web.base = f"http://127.0.0.1:{ui.srv.effective_port}/ui/index.html"
    cfg = config.load()
    cfg["theme"] = os.environ.get("RUNNERAPP_TEST_THEME", "light")
    w = MainWindow(st, cfg)
    w.app, w.ids = app, ids
    w.resize(1320, 860)  # a próbaképernyő kisebb
    w.show()
    yield w
    w.hide()
    ui.stop()


def pump(w, cond, timeout=20.0):
    end = time.time() + timeout
    while time.time() < end:
        w.app.processEvents()
        if cond():
            return True
        time.sleep(0.01)
    return False


def shot(w, name):
    if SHOTS:
        t = time.time()
        pump(w, lambda: time.time() - t > 0.8)
        w.grab().save(f"{SHOTS}/{name}.png")


def web_of(p):
    t = p.body.currentWidget() if hasattr(p, "body") else getattr(p, "tab", p)
    return getattr(t, "web", None)


def js_eval(w, web, code):
    out = []
    web.page().runJavaScript(code, out.append)
    assert pump(w, lambda: out)
    return out[0]


def test_minden_oldal_es_ful(win):
    for k, p in win.pages.items():
        win.show_page(k)
        for tab in getattr(p, "make", {None: None}):
            if tab:
                p.select(tab)
            web = web_of(p)
            if web:
                assert pump(win, lambda: web.page().title() == "kész"), (k, tab)
                assert js_eval(win, web, "document.querySelectorAll('.card').length") > 0, (k, tab)
            assert win.isVisible(), (k, tab)
            shot(win, f"{k}_{tab}" if tab else k)


def test_hivatkozasok(win):
    win.show_page("home")
    win.go(f"run/{win.ids[2]}", win.pages["home"])
    assert win.current().objectName() == "runs" and win.current().tab.cur == win.ids[2]
    win.go(f"compare/{win.ids[2]}/{win.ids[5]}", win.pages["runs"].tab)
    assert win.current().objectName() == "compare" and win.current().a.currentData() == win.ids[2]
    win.show_page("coach")
    win.pages["coach"].select("overview")
    t = win.pages["coach"].body.currentWidget()
    win.go("period/WEEK", t)
    assert t.stack[-1][0] == "report" and not t.back.isHidden()
    t.go_back()
    assert len(t.stack) == 1
    win.go("goal/speed", t)
    assert win.st.snapshot().goal["primary_goal"] == "speed"


def test_kattintas_a_webes_nezetben(win):
    win.show_page("home")
    web = win.pages["home"].web
    assert pump(win, lambda: web.page().title() == "kész")
    js_eval(win, web, "document.querySelector('a[href=\"/go/page/training\"]').click(), 1")
    assert pump(win, lambda: win.current().objectName() == "training", 5)


def test_szerkesztok_mentenek(win):
    db = win.st.db
    p = win.pages["training"]
    p.select("templates")
    t = p.tab("templates")
    t.t.item(0, 1).setText("5")
    rid = t.rows()[0]["id"]
    assert db.get("template_items", rid)["sets"] == 5
    t.t.item(0, 1).setText("x")
    assert db.get("template_items", rid)["sets"] == 5
    n = len(t.ids)
    t.copy()
    assert len(t.ids) == n + 1 and len(t.rows()) > 3
    first = t.rows()[0]["id"]
    t.t.selectRow(0)
    t.shift(1)
    assert t.rows()[1]["id"] == first

    f = win.pages["food"]
    f.select("log")
    t = f.tab("log")
    t.t.item(0, 2).setText("123,5")
    assert t.rows()[0]["grams"] == 123.5
    f.select("foods")
    t = f.tab("foods")
    from PySide6.QtCore import Qt
    i = t.t.item(0, 9)
    i.setCheckState(Qt.CheckState.Unchecked)
    assert db.get("foods", i.data(Qt.ItemDataRole.UserRole))["allowed"] == 0
    f.select("menu")
    f.tab("menu").generate(1)
    assert len(f.tab("menu").rows()) > 4

    from runnerapp.core.util import add_days
    from runnerapp.store import monday, today
    p.select("plan")
    t = p.tab("plan")
    t.move(7)
    t.set_day({"date": add_days(monday(), 7)}, "RUN:TEMPO", 6.0)
    d = win.st.week(add_days(monday(), 7))[0]
    assert d["type"] == "RUN" and d["edited"] == 1
    # a naptárban a mai nap van kijelölve; kattintásra a nap részletei nyílnak meg, és minden átírható
    win.show_page("training")
    win.st.set_setting("s:tidy", 1)  # az induláskori javítás ne fusson a teszt közben
    t.go_today()
    tid = win.st.db.rows("workout_templates", "name")[0]["id"]
    t.set_day({"date": today()}, "RUN:EASY", 4.0, [390, 410], [125, 145], "Délelőtt. Séta ebéd után", tid)
    d = win.st.db.rows("plan_days", date=today())[0]
    assert len(t.tiles) == 7 and t.asked == today() and tid in win.st.template_days()
    shot(win, "heti-naptar")
    w = t.editor(d)
    w.v["pace"].setText("gyors")
    assert not w.validate()
    w.v["pace"].setText("6:40–7:00")
    assert w.validate()
    t.save_edit(d, w)
    w.show()
    shot(win, "nap-szerkeszto")
    w.hide()
    d = win.st.db.rows("plan_days", date=today())[0]
    assert '"pace":[400,420]' in d["run_plan"] and "Séta" in d["run_plan"] and d["template_id"] == tid
    other = next(x for x in t.tiles if x != today())
    t.tiles[other].clicked.emit()
    assert pump(win, lambda: t.sel == other, 5)
    t.asked = "2020-01-01"  # éjfél után újra az aktuális nap a kijelölt
    t.refresh()
    assert t.sel is None and today() in t.tiles
    p.select("templates")
    q = p.tab("templates")
    q.refresh(sel=tid)
    assert q.cur == tid and q.ids[0] is None and "A tervben" in q.sub.text()
    shot(win, "sablonok-uj")
    win.resize(700, 700)
    p.select("plan")
    shot(win, "heti-naptar-keskeny")
    win.resize(1320, 860)


def test_profil_mentes_es_ellenorzes(win):
    p = win.pages["profile"]
    p.refresh()
    p.w["height"].setText("20")
    p.save()
    assert win.st.snapshot().profile["height_cm"] == 183
    p.refresh()
    assert p.w["height"].text() == "20"  # a nem mentett módosítás megmarad
    p.w["height"].setText("184,5")
    p.w["ev_km"].setText("10")
    p.w["ev_time"].setText("50:00")
    p.save()
    s = win.st.snapshot()
    assert s.profile["height_cm"] == 184.5 and '"time_s"' in s.goal["target_event"]


def test_szinkron_frissit_es_a_bezaras_csak_elrejt(win):
    from runnerapp.db import now_iso
    win.show_page("runs")
    n = win.pages["runs"].tab.list.count()
    row = {**win.st.db.get("runs", win.ids[0]), "id": "uj-futas", "updated_at": now_iso(), "start_time": "2024-05-01T10:00:00.000000Z"}
    win.activateWindow()
    win.pages["runs"].tab.q.setFocus()  # Windowson magától is ide kerül a fókusz
    pump(win, lambda: win.app.focusWidget() is win.pages["runs"].tab.q, 2)
    win.st.db.sync("", {"runs": [row]})
    assert pump(win, lambda: win.pages["runs"].tab.list.count() == n + 1, 3.5), \
        (win.current(), win.isVisible(), win.blocker(), win.app.focusWidget(), win.wait.isActive(), win.wait.interval(), len(win.st.db.rows("runs")), n, win.pages["runs"].tab.q.text(), win.last_sync)  # 3,5 mp: a halasztott frissítés később jönne
    win.close()
    assert not win.isVisible()
    win.bring_up()
    assert win.isVisible()


def test_hatterfeladat_hibaja_a_felulethez_er(win):
    from runnerapp.ui.common import background
    out = []
    background(lambda: 1 / 0, lambda r, e: out.append(e))
    assert pump(win, lambda: out) and "zero" in out[0]


SIZES = [(640, 480), (900, 700), (1280, 800), (1920, 1080), (2560, 1300)]


@pytest.mark.parametrize("size", SIZES)
def test_minden_oldal_elfer_minden_meretben(win, size):
    """Semmi nem lóg ki az ablakból, és a webes nézetben sincs vízszintes görgetés."""
    win.resize(*size)
    pump(win, lambda: win.width() == size[0], 2)
    assert abs(win.width() - size[0]) <= 2, (win.width(), win.minimumSizeHint())
    bad = []
    for k, p in win.pages.items():
        win.show_page(k)
        for tab in getattr(p, "make", {None: None}):
            if tab:
                p.select(tab)
            for _ in range(5):
                win.app.processEvents()
            if p.minimumSizeHint().width() > win.stackedWidget.width() + 2:
                bad.append((k, tab, p.minimumSizeHint().width(), win.stackedWidget.width()))
            web = web_of(p)
            if web:
                assert pump(win, lambda: web.page().title() == "kész"), (k, tab)
                t = time.time()
                pump(win, lambda: time.time() - t > 0.15)
                code = "JSON.stringify([document.documentElement.scrollWidth - innerWidth, [...document.querySelectorAll('.card')].filter(c => c.scrollWidth > c.clientWidth + 2).map(c => c.innerText.slice(0, 40)).join('|')])"
                over = [0, ""]

                def fits():
                    over[:] = json.loads(js_eval(win, web, code))
                    return over[0] <= 1 and not over[1]
                pump(win, fits, 5)  # a grafikonok az átméretezés után igazodnak; lassú gépen ez tovább tart
                if over[0] > 1 or over[1]:
                    bad.append((k, tab, over))
            shot(win, f"{size[0]}_{k}_{tab}" if tab else f"{size[0]}_{k}")
    win.resize(1320, 860)
    assert not bad, chr(10).join(map(str, bad))


def test_jelentes_ugrik_es_kinyilik(win):
    """A „Mutasd” kijelöli a szakaszt, a „Több megállapítás” előhozza a többit, a terv egy kattintással átírható."""
    import demo  # noqa: F401
    st = win.st
    win.go(f"run/{win.ids[-1]}", win.pages["home"])
    web = win.pages["runs"].tab.web
    assert pump(win, lambda: web.page().title() == "kész" and js_eval(win, web, "!!jump && !!document.querySelector('button.at')"))
    js_eval(win, web, "document.querySelector('button.at').click(), 1")
    t = time.time()
    pump(win, lambda: time.time() - t > 0.6)
    assert js_eval(win, web, "charts[charts.length - 1] && document.querySelectorAll('.run canvas').length") > 0
    assert js_eval(win, web, "charts.some(c => (c.getOption().series[0].markArea?.data || []).length > 0)")
    shot(win, "ugras")
    n = js_eval(win, web, "document.querySelectorAll('.find:not([hidden])').length")
    js_eval(win, web, "document.querySelector('button.more')?.click(), 1")
    assert js_eval(win, web, "document.querySelectorAll('.find:not([hidden])').length") >= n
    from runnerapp.core.util import add_days
    from runnerapp.store import local_date
    d = local_date(st.db.get("runs", win.ids[-1])["start_time"])
    st.set_plan_day(d, "RUN", None, {"kind": "EASY", "distance_km": 5.0, "pace": [430, 470], "hr": [110, 125]})
    st.set_plan_day(add_days(d, 1), "RUN", None, {"kind": "INTERVAL", "distance_km": 6.0, "pace": [300, 320], "hr": [170, 185]})
    if st.fresh_run_report(win.ids[-1])[1]["change"]:
        win.go(f"apply/{win.ids[-1]}", win.pages["runs"].tab)
        assert '"INTERVAL"' not in (st.db.rows("plan_days", date=add_days(d, 1))[0]["run_plan"] or "")


def test_testreszabas(win):
    from runnerapp.core import conf
    p = win.pages["custom"]
    win.show_page("custom")
    i = p.what.findData(("v", "pace"))
    p.what.setCurrentIndex(i)
    r = next(r for r in range(p.t.rowCount()) if p.t.item(r, 0).data(256) == "even_s")
    p.t.item(r, 1).setText("9,5")
    assert conf.v("even_s") == 9.5
    p.t.item(r, 1).setText("-4")
    assert conf.v("even_s") == 9.5
    p.st.set_config("v", "even_s", None)
    for i in range(p.what.count()):
        p.what.setCurrentIndex(i)
        assert p.t.rowCount() > 0, p.what.currentText()
    p.what.setCurrentIndex(p.what.findData(("l", "meal_slots")))
    p.t.selectRow(0)
    first = p.t.item(0, 0).text()
    p.shift(1)
    assert p.t.item(1, 0).text() == first
    p.st.reset_config()


def test_a_fulsor_nem_tartja_szelesen_az_oldalt(win):
    """Széles betűknél is legördülő listára vált a fülsor, ha nem fér ki."""
    win.resize(1320, 860)
    win.show_page("food")
    p = win.pages["food"]
    pump(win, lambda: win.width() == 1320, 2)
    old = p.seg.minimumWidth()
    p.seg.setMinimumWidth(1000)
    p.seg_w = 1000
    try:
        win.resize(700, 600)
        assert pump(win, lambda: p.pick.isVisible() and not p.seg.isVisible(), 3), (p.width(), p.minimumSizeHint())
        assert pump(win, lambda: p.minimumSizeHint().width() <= win.stackedWidget.width() + 2, 3), (p.minimumSizeHint(), win.stackedWidget.width())  # előbb a menü összecsukódik
        win.resize(1320, 860)
        assert pump(win, lambda: p.seg.isVisible() and not p.pick.isVisible(), 3)
    finally:
        p.seg.setMinimumWidth(old)
        p.seg_w = p.seg.sizeHint().width()


def test_a_tablazat_kitoltese_nem_mer_ujra_minden_cellanal(win):
    """Az oszlopszélesség egyszer, a kitöltés végén számolódik, nem cellánként."""
    win.show_page("food")
    p = win.pages["food"]
    p.select("foods")
    t = p.tab("foods").t
    n = []
    d = type(t.itemDelegate())
    orig = d.sizeHint
    d.sizeHint = lambda *a: (n.append(1), orig(*a))[1]  # nem vonjuk vissza: a PySide megjegyzi a függvényt, és a felszabadítottat hívná
    p.refresh()
    win.app.processEvents()
    assert t.rowCount() > 250
    assert len(n) <= 3 * t.rowCount() * t.columnCount(), len(n)
    assert t.horizontalHeader().sectionResizeMode(1) == t.horizontalHeader().ResizeMode.ResizeToContents


def test_a_hosszu_feliratok_tordelhetok(win):
    """Nagyobb betűnél vagy keskeny ablakban egy hosszú, nem tördelhető sor kiszélesítené az egész oldalt."""
    from PySide6.QtWidgets import QLabel
    for k, p in win.pages.items():
        win.show_page(k)
        for tab in getattr(p, "make", {None: None}):
            if tab:
                p.select(tab)
            win.app.processEvents()
        assert not [x.text() for x in p.findChildren(QLabel) if max(map(len, x.text().split(chr(10)))) > 45 and not x.wordWrap()], k


def test_verzio_es_frissites_a_feluleten(win, monkeypatch):
    from qfluentwidgets import PushButton
    from runnerapp import update
    assert update.VERSION in win.windowTitle()
    win.show_page("settings")
    p = win.pages["settings"]
    p.refresh()
    assert p.version.text() == f"RunnerAPP {update.VERSION}"
    monkeypatch.setattr(update, "check", lambda: {"version": "9.1.0", "size": 1})
    monkeypatch.setattr(update, "can_install", lambda: True)
    monkeypatch.setattr(update, "download", lambda r, progress: (progress(50), "x.exe")[1])
    ran = []
    monkeypatch.setattr(update, "install", lambda f: (ran.append(f), (_ for _ in ()).throw(OSError(5, "próba")))[1])  # hibával tér vissza, hogy a teszt ne lépjen ki
    try:
        p.upd.click()
        assert pump(win, lambda: "9.1.0" in p.upd.text(), 5)
        shot(win, "frissites")
        b = next(b for b in win.findChildren(PushButton) if b.text() == "Frissítés most" and b.isVisible())
        assert pump(win, lambda: win.rect().contains(b.mapTo(win, b.rect().bottomRight())), 3), b.mapTo(win, b.rect().bottomRight())
        p.upd.click()
        assert pump(win, lambda: ran and p.upd.isEnabled(), 5) and ran == ["x.exe"]
    finally:
        win.new = None
        p.show_update()


def test_tomor_hatter_mindket_temaban(win):
    """Áttetsző háttérrel a világos téma feketén jelent meg sötét Windowson."""
    from qfluentwidgets import Theme, setTheme
    try:
        for theme, light in ((Theme.DARK, False), (Theme.LIGHT, True)):
            setTheme(theme)
            assert pump(win, lambda: win.backgroundColor.alpha() == 255 and (win.backgroundColor.lightness() > 200) == light, 4), win.backgroundColor.name()
            c = win.grab().toImage().pixelColor(20, win.height() // 2 + 60)
            assert c.alpha() == 255 and (c.lightness() > 200) == light, c.name()
        assert not win.isMicaEffectEnabled()
    finally:
        setTheme(Theme.LIGHT)


def test_ertesites_az_ablakban_marad(win):
    """Eltűnő értesítés közben megjelenő új: a könyvtár az ablakon kívül hagyta."""
    from qfluentwidgets import InfoBar
    from runnerapp.ui.common import info
    old = set(win.findChildren(InfoBar))
    try:
        for t in ("egy", "kettő"):
            info(win, t, False)
            pump(win, lambda: False, 0.4)
        next(b for b in win.findChildren(InfoBar) if b not in old and b.content == "egy").close()
        pump(win, lambda: False, 0.05)
        info(win, "három", False)
        new = next(b for b in win.findChildren(InfoBar) if b.content == "három")
        assert pump(win, lambda: win.rect().contains(new.geometry()), 3), new.geometry()
    finally:
        for b in win.findChildren(InfoBar):
            if b not in old:
                b.close()


def test_excel_terv_a_feluleten(win, tmp_path, monkeypatch):
    import test_life
    from runnerapp.store import today
    from runnerapp.ui import training
    from runnerapp.ui.training import PlanTab
    f = tmp_path / "terv.xlsx"
    f.write_bytes(test_life.book(today()))
    win.show_page("training")
    asked = []
    monkeypatch.setattr(training, "confirm", lambda *a: asked.append(a) or True)
    tab = win.findChild(PlanTab)
    tab.load_file(str(f))
    assert "4 nap terve" in asked[0][2]
    assert win.st.db.rows("plan_days", date=today())[0]["edited"] == 1
    (tmp_path / "rossz.xlsx").write_bytes(b"x")
    tab.load_file(str(tmp_path / "rossz.xlsx"))
    assert len(asked) == 1


def test_qr_parositas(win):
    from runnerapp.ui import life
    t = life.qr_text(["100.64.0.1", "192.168.0.2"], 5000, "titok")
    assert json.loads(t) == {"runnerapp": 1, "urls": ["http://100.64.0.1:5000", "http://192.168.0.2:5000"], "token": "titok"}
    assert life.qr_pixmap(t).width() >= 200


def test_tuzfal_jelzes(win, monkeypatch):
    from runnerapp import firewall
    from runnerapp.ui import life
    state = {"ok": False, "asked": 0}
    monkeypatch.setattr(firewall, "allowed", lambda port, exe="": state["ok"])
    monkeypatch.setattr(firewall, "allow", lambda port, exe="": state.update(ok=True, asked=state["asked"] + 1) or True)
    win.last_sync = ""
    win.show_page("settings")
    page = win.pages["settings"]
    page.refresh()
    assert not page.wall.isHidden() and "tűzfala" in page.sync.text.text()
    d = life.QrDialog(win, ["192.168.0.2"], 5000, "titok")
    assert any("tűzfala" in x.text() for x in d.findChildren(life.CaptionLabel)) and any("Tailscale" in x.text() for x in d.findChildren(life.CaptionLabel))
    d.deleteLater()
    page.wall.click()
    assert state["asked"] == 1 and page.wall.isHidden() and "tűzfala" not in page.sync.text.text()


def test_szinkron_jelzes(win):
    from runnerapp.ui import life
    page = win.pages["settings"]
    win.qr = d = life.QrDialog(win, ["192.168.0.2"], 5000, "titok")
    win.st.db.sync("", {})  # új adat nélküli bejelentkezés is számít
    win.app.processEvents()
    assert page.sync.state == "ok" and "Sikeres szinkronizálás: ma" in page.sync.text.text()
    assert win.cfg["synced"] == win.last_sync and page.qr.text() == "Új telefon párosítása"
    assert d.pic.isHidden() and not d.done.isHidden() and d.done.state == "ok"
    win.qr = None
    d.deleteLater()


def test_ablak_helye():
    from PySide6.QtCore import QRect
    from runnerapp.ui.window import fit
    main, side = QRect(0, 0, 1920, 1032), QRect(1920, 0, 1280, 984)
    r = fit(None, [main])
    assert (r.width(), r.height()) == (1320, 860) and abs(r.center().x() - main.center().x()) <= 1 and abs(r.center().y() - main.center().y()) <= 1
    assert fit([100, 50, 900, 700, False], [main]) == QRect(100, 50, 900, 700)
    assert fit([633, 246, 1320, 860, False], [main]) == QRect(600, 172, 1320, 860)  # kilógott: visszacsúszik
    assert fit([2000, 40, 900, 700, False], [main, side]) == QRect(2000, 40, 900, 700)
    assert main.contains(fit([2000, 40, 900, 700, False], [main]))  # a második képernyőt kihúzták
    small = QRect(0, 0, 1024, 720)
    assert fit(None, [small]) == small


def test_ablak_megjegyzi_a_helyet(win):
    old = win.geometry()
    win.setGeometry(40, 30, 700, 600)
    assert pump(win, lambda: win.cfg["window"] == [40, 30, 700, 600, False], 5)
    win.resize(1320, 860)
    win.put()
    assert win.geometry().getRect() == (40, 30, 700, 600)
    win.cfg["window"] = ["x"]
    win.put()
    assert win.screen().availableGeometry().contains(win.geometry())
    win.setGeometry(old)


def test_kapu(win, monkeypatch):
    from runnerapp.ui.profile import Fold, SmoothScrollArea
    import urllib.error
    import urllib.request
    from runnerapp import gate
    url = "https://gep.tail1.ts.net/mcp"
    state = {"installed": True, "open": False, "leak": False, "url": url}
    monkeypatch.setattr(gate, "look", lambda *a: dict(state))
    win.cfg["gate_port"] = 0
    win.show_page("settings")
    page = win.pages["settings"]
    assert not win.gate.srv and not any(b.isChecked() for b in page.parts.values()), "alapból zárva, minden pipa nélkül"
    page.gate.setChecked(True)
    assert win.gate.srv and len(win.cfg["gate_key"]) > 40 and "Pipáld be" in page.gate_note.text() and page.funnel.isHidden()
    page.parts["sleep"].setChecked(True)
    assert win.cfg["gate_parts"] == ["sleep"]
    assert pump(win, lambda: "Még nem érhető el az internetről" in page.gate_note.text()) and not page.funnel.isHidden()
    state["open"] = True
    page.look_gate()
    assert pump(win, lambda: url in page.gate_note.text()) and page.funnel.isHidden()
    req = urllib.request.Request(f"http://127.0.0.1:{win.gate.srv.srv.effective_port}/api/sleep", headers={"Authorization": f"Bearer {win.cfg['gate_key']}"})
    assert json.loads(urllib.request.urlopen(req).read())["data"]
    page.show_gate()
    assert "Utoljára lekérte" in page.gate_note.text()
    fold = next(f for f in page.findChildren(Fold) if f.isAncestorOf(page.gate))
    fold.head.click()
    pump(win, lambda: False, 0.6)
    page.findChild(SmoothScrollArea).ensureWidgetVisible(page.gate_note, 0, 160)
    shot(win, "kapu")
    state["leak"] = True
    page.look_gate()
    assert pump(win, lambda: "Figyelem" in page.gate_note.text())
    page.gate.setChecked(False)
    with pytest.raises(urllib.error.HTTPError):
        urllib.request.urlopen(req)
    fold.set_open(False, True)
    win.gate.stop()


def test_helyi_modell_kartya(win):
    from PySide6.QtWidgets import QApplication, QScrollArea
    win.show_page("settings")
    p = win.pages["settings"]
    a = p.box_ask
    assert "nincs letöltve" in p.brain_note.text() and not a.send.isEnabled() and not a.mic.isEnabled() and p.brain_del.isHidden()
    p.hw = {"gpus": [("NVIDIA GeForce RTX 3080", 10240)], "ram": 32000, "best": "g12b"}
    p.show_brain()
    assert "RTX 3080 (10 GB)" in p.brain_note.text() and "12B" in p.brain_note.text()
    win.brain.pct = 42
    p.show_brain()
    assert "Letöltés: 42%" in p.brain_note.text() and not p.brain_stop.isHidden() and p.brain_get.isHidden()
    win.brain.pct = None
    asked = []
    win.brain.ready, win.brain.ask = lambda: True, lambda q, more=False, prev="": (asked.append((q, more, prev)), {"answer": "Bővebben is jól." if more else f"Jól haladsz {len(asked)}.", "doubt": len(asked) == 1})[1]
    win.cfg.update(brain=True, brain_model="g12b")
    p.brain_pick.setCurrentIndex(1)
    p.show_brain()
    assert "Kész:" in p.brain_note.text()
    # felismerő nélkül a mikrofon a letöltést ajánlja fel
    a.talk()
    assert "le kell tölteni" in a.note.text() and not a.get_row.isHidden()
    a.q.setText("Hogy haladok?")
    a.go()
    pump(win, lambda: "Jól" in a.out.text())
    assert "Ellenőrizd" in a.out.text() and not a.rate_row.isHidden()
    next(f for f in p.folds if f.title == "Az asszisztens helyi modellje").set_open(True)
    QApplication.processEvents()
    p.findChild(QScrollArea).ensureWidgetVisible(a, 0, 60)
    shot(win, "brain")


def test_tanitas_mikrofonnal(win):
    """A telefon Tanítás fülének párja: felmondás, visszakérdezés, javítás, értékelés."""
    from runnerapp import brain
    from runnerapp.ear import Deaf
    asked = []
    win.brain.ready, win.brain.ask = lambda: True, lambda q, more=False, prev="": (asked.append((q, more, prev)), {"answer": "Bővebben is jól." if more else f"Jól haladsz {len(asked)}.", "doubt": False})[1]
    win.cfg.update(brain=True, brain_model="g12b")
    says, hold = ["hogy haladok a fúrással"], [True]

    def hear():
        win.ear.state, win.ear.level = "listen", 0.1
        while hold[0]:
            time.sleep(0.02)
        win.ear.state = ""
        if not says[0]:
            raise Deaf("Nem hallottam semmit.")
        return says[0]
    win.ear.ready, win.ear.hear = lambda: True, hear
    win.show_page("coach")
    win.pages["coach"].select("teach")
    a = win.pages["coach"].body.currentWidget().ask
    a.talk()
    assert pump(win, lambda: "Hallgatlak" in a.note.text()) and a.mic.text() == "Kész, ennyi" and not a.bar.isHidden()
    shot(win, "teach_listen")
    hold[0] = False
    assert pump(win, lambda: not a.sure_row.isHidden()) and "Jól értettem?" in a.note.text() and a.q.text() == says[0]
    shot(win, "teach_sure")
    a.no()
    assert a.sure_row.isHidden() and not asked
    a.q.setText("hogy haladok a futással")
    a.go()
    assert pump(win, lambda: not a.rate_row.isHidden()) and a.out.text() == "Jól haladsz 1."
    shot(win, "teach_answer")
    a.rate("more")
    assert pump(win, lambda: "Bővebben" in a.out.text()) and asked[-1] == ("hogy haladok a futással", True, "Jól haladsz 1.")
    a.rate("yes")
    c = brain.cards(win.st.db)[0]
    assert (c["heard"], c["meant"], c["rate"], c["ok"], c["answer"]) == ("hogy haladok a fúrással", "hogy haladok a futással", "more", True, "Bővebben is jól.") and a.rate_row.isHidden()
    # a kijavított félrehallást már tudja; a nem hasznos válasz helyett másikat ad
    a.talk()
    assert pump(win, lambda: not a.sure_row.isHidden()) and a.q.text() == "hogy haladok a futással"
    a.yes()
    assert pump(win, lambda: not a.rate_row.isHidden())
    a.rate("no")
    assert not a.other_row.isHidden() and len(brain.cards(win.st.db)) == 2
    says[0] = ""
    a.talk()
    assert pump(win, lambda: "Nem hallottam" in a.note.text()) and a.sure_row.isHidden()


def test_mas_mozgas_es_sebesseg(win, monkeypatch):
    import datetime as dt
    from PySide6.QtCore import QDate
    from runnerapp.ui import window
    tab = win.pages["runs"].tab
    if win.st.db.get("runs", "uj-futas"):  # a szinkron próbájának kétéves futása minden napot elfoglalna
        win.st.delete_run("uj-futas")
    win.show_page("runs")
    seen = {}

    def fill(**vals):
        def go(form):
            for k, v in vals.items():
                f = form.f[k]
                f.setCurrentIndex(f.findData(v)) if k == "k" else f.setDate(v) if k == "d" else f.setText(v)
            seen["err"] = form.check(form)
            return not seen["err"]
        return go
    day = dt.date.today() - dt.timedelta(days=40)
    base = dict(k="TREADMILL", d=QDate(day.year, day.month, day.day), t="06:10", m="30")
    monkeypatch.setattr(window.Form, "exec", fill(**{**base, "k": "EASY"}))
    tab.add()
    assert seen["err"]
    monkeypatch.setattr(window.Form, "exec", fill(**base))
    tab.add()
    assert not seen["err"], seen
    rid = tab.cur
    assert win.st.db.get("runs", rid)["run_type"] == "TREADMILL"
    web = web_of(win.pages["runs"])
    ready = lambda s: pump(win, lambda: web.page().title() == "kész" and js_eval(win, web, f"document.body.innerText.includes('{s}')"))
    assert ready("Mekkora km/órára")
    shot(win, "futopad")
    monkeypatch.setattr(window.Form, "exec", fill(v="9,6"))
    win.go(f"belt/{rid}", tab)
    assert win.st.db.get("runs", rid)["distance_m"] == 4800 and ready("szalagsebesség")
    win.show_page("trends")
    win.pages["trends"].select("trends")
    k = next(r["run_type"] for r in win.st.snapshot().runs if win.st.snapshot().metrics(r).get("top_kmh"))
    win.go(f"top/{k}", win.pages["trends"])
    web = web_of(win.pages["trends"])
    assert pump(win, lambda: web.page().title() == "kész" and js_eval(win, web, "document.body.innerText.includes('Eddigi leggyorsabb futva')"))
    js_eval(win, web, "[...document.querySelectorAll('.card')].find(c => c.innerText.includes('Maximális sebesség')).scrollIntoView() || 1")
    shot(win, "sebesseg")
    b = win.st.add_run("BIKE", dt.datetime.combine(day, dt.time(9)).astimezone(), 60)
    from runnerapp.core import run
    win.st.db.put("run_points", {"id": "bp", "run_id": b, "data": run.pack([{"t": float(i), "lat": 47 + i * 7 / 111194.93, "lon": 19.0, "alt": None, "hr": None, "cad": None, "seg": 0} for i in range(3601)])})
    win.st.process_run(b)
    win.go(f"run/{b}", win.pages["trends"])
    web = web_of(win.pages["runs"])
    assert ready("Sebesség") and "km/h" in js_eval(win, web, "document.body.innerText")
    shot(win, "kerekpar")
    for i in (rid, b):
        win.st.delete_run(i)


def test_figyelsz_a_gepen(win, monkeypatch):
    """A szó után látszik a kis ablak, és hanggal vagy gombbal végig lehet vinni egy edzés beírását."""
    from runnerapp.store import today
    from runnerapp.ui import speech, wake
    li, said, said_by = win.listener, [], iter(["plank 3x45 másodperc", "", "guggolás négyszer tíz", "igen"])
    monkeypatch.setattr(speech, "say", lambda t, done=None: (said.append(t), done and done(), True)[2])
    monkeypatch.setattr(wake, "confirm", lambda *a: True)

    def hear():
        from runnerapp.ear import Deaf
        t = next(said_by, "")
        if not t:
            raise Deaf("Nem hallottam semmit.")
        return t
    win.ear.ready, win.ear.hear = lambda: True, hear
    li.wake.start = lambda: setattr(li.wake, "state", "listen")
    assert li.item.text() == "Nem figyel"
    li.toggle()
    assert win.cfg["wake"] and li.item.text() == "Figyel"
    shot(win, "wake_on")
    n = len(win.st.db.rows("workout_sets"))
    li.wake.state = "talk"
    li.bus.hit.emit()  # a csend nem jóváhagyás: visszakérdez, a további gyakorlat a vázlatba kerül, és csak igenre ment
    assert pump(win, lambda: li.phase == "done") and said[0] == "Igen, figyelek." and said[2] == "Nem hallottam. Beírjam?" and said[-1] == "Beírtam. Szép munka!"
    assert len(win.st.db.rows("workout_sets")) == n + 7 and not li.wake.hold.is_set()
    li.begin()  # gombbal
    assert pump(win, lambda: li.phase == "done")
    li.hear("fekvőtámasz 3x12")
    assert not li.yes.isHidden() and li.isVisible()
    if SHOTS:
        li.grab().save(f"{SHOTS}/wake_card.png")
    li.no.click()
    assert pump(win, lambda: li.phase == "done") and said[-1] == "Rendben, nem írtam be." and len(win.st.db.rows("workout_sets")) == n + 7
    li.hear("mennyi ideig tart az edzés?")
    assert "perc" in said[-1] and li.yes.isHidden()
    li.toggle()
    assert not win.cfg["wake"] and not li.isVisible()
    for x in win.st.db.rows("workout_sessions", date=today()):
        if x["note"] == "Bemondva":
            win.st.db.put("workout_sessions", {"id": x["id"], "deleted": 1})
