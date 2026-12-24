"""Mikrofon és beszédfelismerés a PC-n: mikor áll meg, mit mond, ha nem hall semmit. Mikrofon és modell nélkül."""
import array
import bz2
import hashlib
import io
import math
import queue
import tarfile

import pytest

from runnerapp import brain, ear


def sound(*parts):
    """(hangerő 0…1, tizedmásodperc) részekből álló mikrofon; záráskor feljegyzi."""
    q, closed = queue.Queue(), []
    for v, n in parts:
        for _ in range(n):
            q.put(array.array("h", (int(v * 32767 * math.sin(i / 5)) for i in range(ear.STEP))).tobytes())
    return lambda: (q, lambda: closed.append(1)), closed


@pytest.fixture
def make(tmp_path, monkeypatch):
    monkeypatch.setenv("RUNNERAPP_DATA", str(tmp_path))

    def f(*parts, text="hogy haladok"):
        src, closed = sound(*parts)
        e = ear.Ear(src)
        e.got = []
        e._decode = lambda x: (e.got.append(len(x) / ear.RATE), text)[1]
        return e, closed
    return f


def test_megall_ha_elhallgatsz(make):
    e, closed = make((0.001, 10), (0.2, 15), (0.001, 60))
    assert e.hear() == "hogy haladok" and e.got == [4.5] and closed == [1] and e.state == ""


@pytest.mark.parametrize("parts,text", [([(0.001, 90)], ear.QUIET), ([(0, 90)], ear.BLOCKED)])
def test_nem_hall_semmit(make, parts, text):
    e, closed = make(*parts)
    with pytest.raises(ear.Deaf) as x:
        e.hear()
    assert str(x.value) == text and closed == [1] and not e.lock.locked()


def test_zajban_ures_szoveg(make):
    e, _ = make((0.001, 5), (0.2, 9), (0.001, 30), text="")
    with pytest.raises(ear.Deaf):
        e.hear()


def test_csomag(tmp_path, monkeypatch):
    monkeypatch.setenv("RUNNERAPP_DATA", str(tmp_path))
    b = io.BytesIO()
    with tarfile.open(fileobj=b, mode="w") as t:
        for n in (*ear.FILES, "../kint.txt", "README.md"):
            i = tarfile.TarInfo(n if n.startswith("..") else "csomag/" + n)
            i.size = 3
            t.addfile(i, io.BytesIO(b"abc"))
    data = bz2.compress(b.getvalue())
    monkeypatch.setattr(brain, "fetch", lambda url, sha, out, progress, stop: out.write_bytes(data))
    e = ear.Ear()
    assert not e.ready()
    e.get()
    assert e.ready() and sorted(p.name for p in ear.folder().iterdir()) == sorted(ear.FILES)
    assert not list(tmp_path.parent.glob("kint.txt")) and not (tmp_path / "ful.tar.bz2").exists() and e.pct is None
    e.delete()
    assert not e.ready()
    assert len(ear.SHA) == len(hashlib.sha256().hexdigest())


def test_javitott_felrehallas(db):
    from runnerapp.store import Store
    st = Store(db)
    st.set_setting("brain:1", {"t": "1", "heard": "Hogy haladok a fúrással?", "meant": "hogy haladok a futással", "rate": "yes", "answer": "x"})
    assert brain.fix(db, "hogy haladok a fúrással") == "hogy haladok a futással"
    assert brain.fix(db, "hogy haladok a fúrással ma") == "hogy haladok a fúrással ma"
