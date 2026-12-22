"""Beállításfájl zárolt fájllal, egy példány, frissítés letöltése."""
import hashlib
import io
import json
import os
import subprocess
import sys
import time
import urllib.error

import pytest

from runnerapp import config, update


@pytest.fixture(autouse=True)
def data(tmp_path, monkeypatch):
    monkeypatch.setenv("RUNNERAPP_DATA", str(tmp_path))
    return tmp_path


def test_atmeneti_fajlzar_nem_hiba(data, monkeypatch):
    real, n = os.replace, []

    def busy(a, b):
        n.append(1)
        if len(n) < 4:
            raise PermissionError(13, "A folyamat nem fér hozzá a fájlhoz")
        real(a, b)
    monkeypatch.setattr(os, "replace", busy)
    t = config.load()["token"]
    monkeypatch.undo()
    monkeypatch.setenv("RUNNERAPP_DATA", str(data))
    assert t and config.load()["token"] == t
    assert [p.name for p in data.iterdir()] == ["config.json"]


def test_serult_beallitasfajl_felreteve(data):
    (data / "config.json").write_text('{"token": "a', "utf-8")
    assert config.load()["token"]
    assert (data / "config.hibas").exists()


def test_egyszerre_inditva_egy_peldany_fut(data):
    env = {**os.environ, "QT_QPA_PLATFORM": "offscreen", "QTWEBENGINE_DISABLE_SANDBOX": "1", "HOME": str(data)}
    root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    ps = [subprocess.Popen([sys.executable, "-m", "runnerapp", "--tray"], env=env, cwd=root, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE) for _ in range(3)]
    try:
        end = time.time() + 40
        while time.time() < end and sum(p.poll() is None for p in ps) > 1:
            time.sleep(0.2)
        assert [p.poll() for p in ps].count(None) == 1
        assert sorted(p.poll() for p in ps if p.poll() is not None) == [0, 0], [p.stderr.read()[-800:] for p in ps if p.poll()]
    finally:
        for p in ps:
            p.kill()
            p.communicate()


class Resp(io.BytesIO):
    def __enter__(self):
        return self

    def __exit__(self, *a):
        self.close()


def serve(monkeypatch, body, **over):
    a = {"name": "RunnerAPP-Setup-9.1.0.exe", "size": len(body), "digest": "sha256:" + hashlib.sha256(body).hexdigest(), "browser_download_url": update.SOURCE + "v9.1.0/RunnerAPP-Setup-9.1.0.exe", **over}
    rel = {"tag_name": "v9.1.0", "assets": [a]}
    monkeypatch.setattr(update, "_open", lambda url, *b, **k: Resp(json.dumps(rel).encode() if url == update.LATEST else body))


def test_verziok():
    p = update.parts
    assert p("1.0.0") == p("v1.0") < p("1.0.1") < p("1.0.10") < p("1.1.0")
    assert update.parts(update.VERSION)


def test_letoltes_es_ellenorzes(data, monkeypatch):
    serve(monkeypatch, b"telepito" * 100000)
    assert update.check("9.1.0") is None and update.check("9.2") is None
    r, pct = update.check("9.0.9"), []
    f = update.download(r, pct.append)
    assert f.endswith("RunnerAPP-Setup-9.1.0.exe") and os.path.getsize(f) == 800000 and pct[-1] == 100
    r["sha256"] = "0" * 64
    with pytest.raises(ValueError, match="sérült"):
        update.download(r)
    assert not list((data / "update").iterdir())


@pytest.mark.parametrize("bad", [{"digest": None}, {"browser_download_url": "https://pelda.hu/RunnerAPP-Setup-9.1.0.exe"}, {"name": "../RunnerAPP-Setup-9.1.0.exe"}])
def test_gyanus_kiadast_nem_fogad_el(monkeypatch, bad):
    serve(monkeypatch, b"x", **bad)
    assert update.check("1.0.0") is None


def test_nincs_meg_kiadas(monkeypatch):
    def no(*a, **k):
        raise urllib.error.HTTPError(update.LATEST, 404, "", {}, None)
    monkeypatch.setattr(update, "_open", no)
    assert update.check() is None
