"""Indítás: python -m runnerapp [--tray]"""
import pathlib
import sys
import time


def selftest(app, win, out: pathlib.Path):
    """A kész csomag ellenőrzése a buildben: minden oldal megnyílik, a webes nézetek kirajzolódnak. 0-val lép ki, ha rendben."""
    from PySide6.QtCore import QTimer
    out.mkdir(parents=True, exist_ok=True)
    left, t = [(k, x) for k, p in win.pages.items() for x in getattr(p, "make", [None])], QTimer(win, interval=1500)
    state = {"k": None, "bad": []}

    def step():
        k = state["k"]
        if k:
            page, name = win.pages[k[0]], "-".join(x for x in k if x)
            app.primaryScreen().grabWindow(0).save(str(out / f"{name}.png"))
            web = getattr(page.body.currentWidget() if k[1] else getattr(page, "tab", page), "web", None)
            if web and web.page().title() != "kész":
                state["bad"].append(name)
            if not win.isVisible():
                state["bad"].append(name + ": eltűnt az ablak")
                win.show()
        if left:
            state["k"] = left.pop(0)
            win.show_page(state["k"][0])
            if state["k"][1]:
                win.pages[state["k"][0]].select(state["k"][1])
        else:
            t.stop()
            try:  # Imre hangjának motorja is benne van-e a csomagban
                import sherpa_onnx
                sherpa_onnx.GenerationConfig()
                sherpa_onnx.OfflineRecognizer.from_transducer
                import sounddevice
                sounddevice.query_hostapis()
            except Exception as e:
                state["bad"].append(f"hang: {e}")
            (out / "eredmeny.txt").write_text(f"hibás oldalak: {state['bad']}\nszerver: {win.server_error or 'fut'}\n", "utf-8")
            app.exit(1 if state["bad"] or win.server_error else 0)
    t.timeout.connect(step)
    t.start()


def main():
    from PySide6.QtCore import QByteArray, QLockFile
    from PySide6.QtNetwork import QLocalServer, QLocalSocket
    from PySide6.QtWidgets import QApplication

    from . import backup, config
    from .brain import Brain
    from .db import Database
    from .paths import data_dir
    from .server import ServerThread, create_app
    from .store import Store

    app = QApplication(sys.argv)
    app.setApplicationName("RunnerAPP")
    app.setQuitOnLastWindowClosed(False)  # az ablak bezárása után a szerver a tálcán fut tovább
    tray = "--tray" in sys.argv

    # egyszerre egy példány futhat; a zár akkor is dönt, ha kettő ugyanabban a pillanatban indul
    lock = QLockFile(str(data_dir() / "runnerapp.lock"))
    lock.setStaleLockTime(0)  # csak a leállt program zárja évül el, a régóta futóé nem
    if not lock.tryLock(0) and lock.error() == QLockFile.LockError.LockFailedError:
        end = time.monotonic() + 15  # a másik példány lehet, hogy még csak most indul
        while not tray and time.monotonic() < end:
            s = QLocalSocket()  # előhozzuk a már futó ablakát
            s.connectToServer("RunnerAPP")
            if s.waitForConnected(400):
                s.write(QByteArray(b"show"))
                s.waitForBytesWritten(1000)
                break
            time.sleep(0.2)
        return 0
    QLocalServer.removeServer("RunnerAPP")
    single = QLocalServer()
    single.listen("RunnerAPP")

    cfg = config.load()
    backup.apply_staged(data_dir())
    db = Database(f"sqlite:///{data_dir() / 'runnerapp.db'}")
    err, server, brain = "", None, Brain(db, cfg)
    try:
        server = ServerThread(create_app(db, cfg["token"], port=cfg["port"], brain=brain), cfg["host"], cfg["port"])
        server.start()
    except OSError as e:
        err = f"A szinkronszerver nem indult el, a(z) {cfg['port']}-es port foglalt vagy tiltott ({e.strerror or e})."
    # a nézetek sablonjai csak erről a gépről érhetők el, véletlen porton; adat és API ezen nincs
    ui = ServerThread(create_app(db, "", pathlib.Path(__file__).resolve().parent / "web"), "127.0.0.1", 0)
    ui.start()

    from .ui.common import Web
    from .ui.window import MainWindow, ThemeWatch
    Web.base = f"http://127.0.0.1:{ui.srv.effective_port}/ui/index.html"
    win = MainWindow(Store(db), cfg, err, brain)
    win.add_tray()
    single.newConnection.connect(lambda: (single.nextPendingConnection(), win.bring_up()))
    watch = ThemeWatch(win)
    watch.start()
    if not tray:
        win.show()
    if "--selftest" in sys.argv:
        selftest(app, win, pathlib.Path(sys.argv[sys.argv.index("--selftest") + 1]))
    code = app.exec()
    win.keep_place()
    watch.terminate()
    watch.wait(1000)
    for x in (server, ui, win.gate, brain, win.ear):
        if x:
            x.stop()
    lock.unlock()
    return code


if __name__ == "__main__":
    sys.exit(main())
