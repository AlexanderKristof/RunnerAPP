"""Felolvasás, ha a gépen van magyar hang."""
from PySide6.QtCore import QLocale

_tts = None


def voice():
    global _tts
    if _tts is None:
        try:
            from PySide6.QtTextToSpeech import QTextToSpeech
            t = QTextToSpeech()
            hu = next((x for x in t.availableLocales() if x.language() == QLocale.Language.Hungarian), None)
            if hu:
                t.setLocale(hu)
            _tts = t if hu else False
        except Exception:  # nincs beszédmotor: a szöveg így is látszik
            _tts = False
    return _tts


def say(text) -> bool:
    t = voice()
    if t:
        t.say(text)
    return bool(t)


def stop():
    if _tts:
        _tts.stop()
