"""Mikrofon és magyar beszédfelismerés ezen a gépen, internet nélkül (NVIDIA Parakeet v3, CC BY 4.0). A hangot nem menti és nem küldi sehová."""
import array
import math
import queue
import shutil
import tarfile
import threading

from . import brain
from .paths import data_dir

URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8.tar.bz2"
SHA = "a2bc508667e1016024d4a335627c1f3d866a0b9e70a2279fed299b18e756e3d1"
SIZE = 487_000_000  # a letöltési százalékhoz elég a közelítő méret
FILES = ("encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt")
RATE, STEP = 16000, 1600  # tizedmásodpercenként egy darab
KEEP = 120  # ennyi másodperc után elengedi a felismerő memóriáját
QUIET = "Nem hallottam semmit. Próbáld újra, közelebb a mikrofonhoz."
BLOCKED = "A mikrofonból csak csend jön. Nézd meg, nincs-e lenémítva, és engedélyezve van-e: Windows Gépház → Adatvédelem → Mikrofon → „Az asztali alkalmazások hozzáférhetnek a mikrofonhoz”."


class Deaf(Exception):
    """Érthető ok, amiért nincs szöveg."""


def folder():
    return data_dir() / "ful"


def loud(x) -> float:
    return math.sqrt(sum(v * v for v in x) / len(x)) / 32768 if len(x) else 0.0


def device():
    """A Windows alapértelmezett mikrofonja tizedmásodperces darabokban; a hívó zárja be."""
    try:
        import sounddevice as sd
    except OSError as e:
        raise Deaf("A hangkezelő nem indult el ezen a gépen.") from e
    q = queue.Queue()
    try:
        s = sd.RawInputStream(samplerate=RATE, blocksize=STEP, channels=1, dtype="int16", callback=lambda b, n, t, f: q.put(bytes(b)))
        s.start()
    except (sd.PortAudioError, ValueError) as e:
        raise Deaf("Nem találok használható mikrofont. Nézd meg, csatlakoztatva és engedélyezve van-e: Windows Gépház → Rendszer → Hang → Bemenet.") from e
    return q, lambda: (s.abort(), s.close())


class Ear:
    def __init__(self, source=device):
        self.source, self.state, self.level, self.pct = source, "", 0.0, None  # state: "", start, listen, read
        self.done = self.quit = False
        self.lock, self.load, self.rec, self.timer = threading.Lock(), threading.Lock(), None, None

    def ready(self) -> bool:
        return all((folder() / f).is_file() for f in FILES)

    def get(self):
        if self.ready():
            return
        if not self.load.acquire(blocking=False):
            raise ValueError("Már tölt.")
        tmp, pack = data_dir() / "ful.tmp", data_dir() / "ful.tar.bz2"
        try:
            self.pct, self.quit = 0, False
            if shutil.disk_usage(data_dir()).free < 1_700_000_000:
                raise ValueError("Kevés a szabad hely, kb. 1,7 GB kell.")
            brain.fetch(URL, SHA, pack, lambda n: setattr(self, "pct", min(99, n * 100 // SIZE)), lambda: self.quit)
            shutil.rmtree(tmp, ignore_errors=True)
            tmp.mkdir()
            with tarfile.open(pack, "r|bz2") as t:  # csak a négy szükséges fájl, név szerint
                for m in t:
                    name = m.name.rsplit("/", 1)[-1]
                    if m.isfile() and name in FILES:
                        with open(tmp / name, "wb") as f:
                            shutil.copyfileobj(t.extractfile(m), f, 1 << 20)
            shutil.rmtree(folder(), ignore_errors=True)
            tmp.rename(folder())
            pack.unlink(missing_ok=True)
        finally:
            shutil.rmtree(tmp, ignore_errors=True)
            self.pct = None
            self.load.release()

    def delete(self):
        self.free()
        shutil.rmtree(folder(), ignore_errors=True)
        (data_dir() / "ful.tar.bz2.part").unlink(missing_ok=True)

    def stop(self):
        self.quit = self.done = True

    def finish(self):
        """A beszéd vége: amit eddig hallott, azt értelmezi."""
        self.done = True

    def hear(self) -> str:
        """Egy kimondott gondolat szövege; magától megáll, ha elhallgatsz."""
        if not self.lock.acquire(blocking=False):
            raise Deaf("Már hallgatlak.")
        try:
            self.done, self.state, self.level = False, "start", 0.0
            x = self._record()
            self.state = "read"
            t = self._decode(x)
            if not t:
                raise Deaf(QUIET)
            return t
        finally:
            self.state, self.level = "", 0.0
            self.lock.release()

    def _record(self) -> array.array:
        q, close = self.source()
        out, floor, spoke, quiet, n, top = array.array("h"), 1.0, 0, 0, 0, 0.0
        try:
            while not self.done and n < 450:
                try:
                    x = array.array("h", q.get(timeout=3))
                except queue.Empty:
                    raise Deaf("A mikrofon nem ad hangot. Lehet, hogy más program használja.") from None
                self.state = "listen"
                out.extend(x)
                n += 1
                v = self.level = loud(x)
                top, floor = max(top, v), min(floor * 1.02 + 1e-5, max(v, 1e-4))
                if v > max(floor * 3, 0.006):
                    spoke, quiet = spoke + 1, 0
                else:
                    quiet += 1
                if spoke >= 3 and quiet >= 20 or spoke < 3 and n > 80:
                    break
        finally:
            close()
        if top < 1e-5 and n:
            raise Deaf(BLOCKED)
        if spoke < 3 and not self.done:
            raise Deaf(QUIET)
        return out

    def _decode(self, x) -> str:
        if self.timer:
            self.timer.cancel()
        if self.rec is None:
            import sherpa_onnx as so
            enc, dec, joi, tok = (str(folder() / f) for f in FILES)
            self.rec = so.OfflineRecognizer.from_transducer(enc, dec, joi, tok, num_threads=4, model_type="nemo_transducer")
        s = self.rec.create_stream()
        s.accept_waveform(RATE, [v / 32768 for v in x])
        self.rec.decode_stream(s)
        self.timer = threading.Timer(KEEP, self.free)
        self.timer.daemon = True
        self.timer.start()
        return " ".join(s.result.text.split())

    def free(self):
        if self.lock.acquire(blocking=False):  # beszéd közben nem
            self.rec = None
            self.lock.release()


KWS = "https://github.com/k2-fsa/sherpa-onnx/releases/download/kws-models/sherpa-onnx-kws-zipformer-zh-en-3M-2025-12-20.tar.bz2"
KWS_SHA, KWS_SIZE = "68447f4fbc67e70eee3a93961f36e81e98f47aef73ce7e7ca00885c6cd3616a6", 33_000_000
_M = "epoch-13-avg-2-chunk-16-left-64"
KWS_FILES = (f"encoder-{_M}.int8.onnx", f"decoder-{_M}.onnx", f"joiner-{_M}.int8.onnx", "tokens.txt")
# ahogy a modell a magyar „figyelsz” szót hallja; ugyanaz, mint a telefonon
FORMS = ["F IY1 D EH1 S", "F IY0 D EH1 S", "F IH1 D EH1 S", "F IY1 D AH1 S", "F IY1 D AE1 S", "F IH1 G Y ER0 Z", "F IH1 G Y ER0 S", "F IH1 G EH1 S", "F IH1 G D EH1 S", "F IY0 D AH1 S"]


class Wake:
    """A „figyelsz” szó figyelése ezen a gépen. A hang csak a memóriában van, nem menti és nem küldi sehová. state: off, load, listen, talk, error"""

    def __init__(self, hit, source=device, spotter=None, own=lambda: []):
        self.hit, self.source, self.own, self.state, self.error, self.pct = hit, source, own, "off", "", None
        self.make = spotter or self._spotter
        self.quit, self.hold, self.thread = threading.Event(), threading.Event(), None

    def folder(self):
        return data_dir() / "figyel"

    def ready(self) -> bool:
        return all((self.folder() / f).is_file() for f in KWS_FILES)

    def get(self):
        if self.ready():
            return
        tmp, pack = data_dir() / "figyel.tmp", data_dir() / "figyel.tar.bz2"
        try:
            self.pct = 0
            brain.fetch(KWS, KWS_SHA, pack, lambda n: setattr(self, "pct", min(99, n * 100 // KWS_SIZE)), self.quit.is_set)
            shutil.rmtree(tmp, ignore_errors=True)
            tmp.mkdir()
            with tarfile.open(pack, "r|bz2") as t:
                for m in t:
                    name = m.name.rsplit("/", 1)[-1]
                    if m.isfile() and name in KWS_FILES:
                        with open(tmp / name, "wb") as f:
                            shutil.copyfileobj(t.extractfile(m), f)
            shutil.rmtree(self.folder(), ignore_errors=True)
            tmp.rename(self.folder())
            pack.unlink(missing_ok=True)
        finally:
            shutil.rmtree(tmp, ignore_errors=True)
            self.pct = None

    def _spotter(self):
        """Hangdarabokat kap; igaz, ha elhangzott a szó."""
        import sherpa_onnx as so
        words = data_dir() / "figyelsz.txt"
        words.write_text("\n".join(f"{f} @FIGYELSZ" for f in dict.fromkeys(FORMS + list(self.own()))), "utf-8")
        enc, dec, joi, tok = (str(self.folder() / f) for f in KWS_FILES)
        k = so.KeywordSpotter(tok, enc, dec, joi, str(words), num_threads=1, keywords_score=1.5, keywords_threshold=0.2)
        s = k.create_stream()

        def feed(x):
            s.accept_waveform(RATE, [v / 32768 for v in x])
            got = False
            while k.is_ready(s):
                k.decode_stream(s)
                if k.get_result(s):
                    got = True
                    k.reset_stream(s)
            return got
        return feed

    def start(self):
        if self.thread and self.thread.is_alive():
            return
        self.quit.clear()
        self.hold.clear()
        self.state, self.error = "load", ""
        self.thread = threading.Thread(target=self._run, daemon=True)
        self.thread.start()

    def stop(self):
        self.quit.set()

    def _run(self):
        try:
            self.get()
            feed = self.make()
            while not self.quit.is_set():
                if self.hold.is_set():  # beszélgetés közben a mikrofon a felismerőé
                    self.state = "talk"
                    self.quit.wait(0.2)
                    continue
                q, close = self.source()
                try:
                    while not self.quit.is_set() and not self.hold.is_set():
                        x = array.array("h", q.get(timeout=5))
                        self.state = "listen"
                        if feed(x):
                            self.hold.set()
                            self.hit()
                finally:
                    close()
            self.state = "off"
        except queue.Empty:
            self.state, self.error = "error", "A mikrofon nem ad hangot. Lehet, hogy más program használja."
        except Deaf as e:
            self.state, self.error = "error", str(e)
        except Exception as e:  # letöltési hiba vagy hiányzó natív könyvtár
            self.state, self.error = ("off", "") if self.quit.is_set() else ("error", str(e) or "A jelszófigyelő nem indult el.")
