"""Felolvasás Imre hangján (Piper, CC0). Az első használatkor letöltődik; addig a gép magyar hangja szól, ha van."""
import bz2
import hashlib
import io
import shutil
import sys
import tarfile
import threading
import time
import urllib.request
import wave

from PySide6.QtCore import QLocale

from ..core import say as spell
from ..paths import data_dir

URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-hu_HU-imre-medium.tar.bz2"
SHA = "7be44b928bb26b03e403660894cd8210828dd8a0e9dccc4bade4a1632fc4f8c4"
MODEL, TOKENS, SPEED = "hu_HU-imre-medium.onnx", "tokens.txt", 0.85

_tts = _engine = None
_turn = 0  # növekszik, ha a folyamatban lévő beszédnek el kell hallgatnia
_loading, _making = threading.Lock(), threading.Lock()


def folder():
    return data_dir() / "imre"


def ready():
    return (folder() / MODEL).is_file()


def download():
    """Egyszer tölti le, és csak az ellenőrzött csomagból a két szükséges fájlt veszi ki."""
    if ready() or not _loading.acquire(blocking=False):
        return
    tmp = data_dir() / "imre.tmp"
    try:
        shutil.rmtree(tmp, ignore_errors=True)
        tmp.mkdir(parents=True)
        with urllib.request.urlopen(urllib.request.Request(URL, headers={"User-Agent": "RunnerAPP"}), timeout=60) as r:
            pack = r.read()
        if hashlib.sha256(pack).hexdigest() != SHA:
            raise ValueError("sérült hangcsomag")
        with tarfile.open(fileobj=io.BytesIO(bz2.decompress(pack))) as t:
            for m in t:
                name = m.name.rsplit("/", 1)[-1]
                if m.isfile() and name in (MODEL, TOKENS):
                    (tmp / name).write_bytes(t.extractfile(m).read())
        if (tmp / MODEL).is_file() and (tmp / TOKENS).is_file():
            shutil.rmtree(folder(), ignore_errors=True)
            tmp.rename(folder())
    except Exception:  # nincs internet: legközelebb újra próbálja
        pass
    finally:
        shutil.rmtree(tmp, ignore_errors=True)
        _loading.release()


def sound(text, speed=SPEED) -> bytes:
    """A szöveg WAV-ban, mondatonként rövid szünettel."""
    global _engine
    import array

    import sherpa_onnx as so
    with _making:
        if _engine is None:
            v = so.OfflineTtsVitsModelConfig(model=str(folder() / MODEL), tokens=str(folder() / TOKENS))
            _engine = so.OfflineTts(so.OfflineTtsConfig(model=so.OfflineTtsModelConfig(vits=v, num_threads=2)))
        out, rate = array.array("h"), 22050
        for p in spell.speak(text):
            g = so.GenerationConfig()
            g.speed, g.phoneme_codepoints = speed, [[ord(c) for c in p]]
            a = _engine.generate("", g)
            rate = int(a.sample_rate) or rate
            out.extend(int(max(-1.0, min(1.0, x)) * 32767) for x in a.samples)
            out.extend([0] * int(rate * 0.3 / speed))
    if sys.byteorder == "big":
        out.byteswap()
    b = io.BytesIO()
    with wave.open(b, "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(rate)
        w.writeframes(out.tobytes())
    return b.getvalue()


def _wait(sec, my):
    end = time.monotonic() + sec
    while my == _turn and time.monotonic() < end:
        time.sleep(0.05)


def _imre(text, my) -> float:
    """Elindítja a beszédet, és visszaadja a hosszát másodpercben."""
    import winsound
    f = data_dir() / "beszed.wav"
    b = sound(text)
    if my != _turn:
        return 0.0
    winsound.PlaySound(None, 0)
    f.write_bytes(b)
    winsound.PlaySound(str(f), winsound.SND_FILENAME | winsound.SND_ASYNC | winsound.SND_NODEFAULT)
    with wave.open(io.BytesIO(b)) as w:
        return w.getnframes() / w.getframerate()


def system():
    """A gép saját magyar hangja; False, ha nincs."""
    global _tts
    if _tts is None:
        try:
            from PySide6.QtTextToSpeech import QTextToSpeech
            t = QTextToSpeech()
            hu = next((x for x in t.availableLocales() if x.language() == QLocale.Language.Hungarian), None)
            if hu:
                t.setLocale(hu)
                t.setRate(-0.15)
            _tts = t if hu else False
        except Exception:  # nincs beszédmotor: a szöveg így is látszik
            _tts = False
    return _tts


def voice() -> bool:
    return sys.platform == "win32" or bool(system())


def say(text, done=None) -> bool:
    """done: a beszéd végén, háttérszálon; hang nélkül is megjön, annyi idő után, amíg a szöveg elolvasható."""
    stop()
    my, guess = _turn, 0.6 + len(text) / 14
    if sys.platform != "win32":
        if done:
            threading.Thread(target=lambda: (_wait(guess, my), done()), daemon=True).start()
        return bool(system()) and system().say(spell.words(text)) is not False
    had = ready()
    if not had and system():
        system().say(spell.words(text))

    def work():
        try:
            if done:  # beszélgetésben a letöltésre nem várunk
                try:
                    _wait(_imre(text, my) if had else guess, my)
                finally:
                    done()
                return download()
            download()
            if my == _turn and ready() and (had or not _tts):
                _imre(text, my)
        except Exception:  # a szöveg így is látszik
            pass
    threading.Thread(target=work, daemon=True).start()
    return True


def stop():
    global _turn
    _turn += 1
    if _tts:
        _tts.stop()
    if sys.platform == "win32":
        import winsound
        winsound.PlaySound(None, 0)
