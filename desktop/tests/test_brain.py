"""A helyi modell: mit lát, hogyan tanul az értékelésekből, és mit nem tehet meg. Maga a modell itt nem fut."""
import hashlib
import http.server
import threading

import pytest

import demo
from runnerapp import brain
from runnerapp.server import create_app
from runnerapp.store import Store, today


@pytest.fixture
def st(db):
    s = Store(db)
    demo.everything(s)
    s.edit_daily(today(), note="titkos megjegyzés")
    return s


@pytest.fixture
def b(st, monkeypatch):
    x = brain.Brain(st.db, {"brain": True, "brain_model": "e4b"})
    x.sent, x.say = [], ["Szép munka."]
    monkeypatch.setattr(x, "ready", lambda: True)
    monkeypatch.setattr(x, "_start", lambda: None)
    monkeypatch.setattr(x, "_chat", lambda m: (x.sent.append(m), x.say.pop(0) if len(x.say) > 1 else x.say[0])[1])
    return x


def card(st, n, meant, rate, answer="Válasz 55 perc.", heard=None, **k):
    st.set_setting(f"brain:2026-12-24T10:00:0{n}Z", {"t": f"2026-12-24T10:00:0{n}Z", "heard": heard or meant, "meant": meant, "answer": answer, "rate": rate, **k})


def test_mit_lat(st):
    c = brain.context(st)
    assert "Napi cél:" in c and "Utóbbi futások" in c and today() in c
    assert "titkos" not in c and "lat" not in c.lower().split() and len(c) < 8000


def test_tanul(st):
    q = "Hogy haladok a futással?"
    s = brain.messages(st, q)[0][0]["content"]
    assert brain.SHORT in s and "félrehallások" not in s
    card(st, 1, "hogy haladok a futással", "more", heard="hogy haladok a fúrással")
    card(st, 2, "mit egyek vacsorára", "yes", "Egyél 40 g túrót.")
    s = brain.messages(st, q)[0][0]["content"]
    assert brain.LONG in s and "„hogy haladok a fúrással” = „hogy haladok a futással”" in s
    assert "Egyél … g túrót." in s  # a régi számot nem veheti át
    card(st, 3, "hogy haladok a futással mostanában", "no", "Rosszul.")
    assert "Rossz válasz: Rosszul." in brain.messages(st, q)[0][0]["content"]
    m = brain.messages(st, q, True, "Jól.")[0]
    assert [x["role"] for x in m] == ["system", "user", "assistant", "user"]


def test_kitalalt_szam(b):
    assert brain.strange("5 km 6:16 tempóval, 1 526 kcal, 88 kg", "5 km 6:16 1526 88,2") == []
    assert brain.strange("a maximumod 120 kg", "88,2 kg") == ["120"]
    b.say = ["A maximumod 987654 kg.", "Erről nincs adatom."]
    assert b.ask("Mennyi a maximumom?") == {"answer": "Erről nincs adatom.", "doubt": False}
    b.say = ["A maximumod 987654 kg."]
    assert b.ask("Mennyi a maximumom?")["doubt"] is True
    assert brain.tidy("<think>hm</think>**Jó** \U0001F600\n- menj") == "Jó menj"


def test_vegpont(st, b):
    c = create_app(st.db, "tok", brain=b).test_client()
    h = {"Authorization": "Bearer tok"}
    assert c.post("/api/ask", json={"text": "x"}).status_code == 401
    assert c.post("/api/ask", json={"text": "Hogy vagyok?"}, headers=h).get_json() == {"answer": "Szép munka.", "doubt": False}
    for bad in ({}, {"text": ""}, {"text": 5}, {"text": "x" * 601}, {"text": "x", "prev": 3}, []):
        assert c.post("/api/ask", json=bad, headers=h).status_code == 400
    b.cfg["brain"] = False
    r = c.post("/api/ask", json={"text": "x"}, headers=h)
    assert r.status_code == 503 and "ki van kapcsolva" in r.get_json()["error"]
    with pytest.raises(Exception):  # a modell oldala írásvédett
        b.st.db.engine.connect().exec_driver_sql("DELETE FROM runs")


def test_ajanlas():
    out = "Available devices:\n  Vulkan0: NVIDIA GeForce RTX 3080 (10240 MiB, 9000 MiB free)\n  Vulkan1: Intel(R) UHD (2048 MiB, 1000 MiB free)\n"
    assert brain.devices(out) == [("NVIDIA GeForce RTX 3080", 10240), ("Intel(R) UHD", 2048)]
    assert [brain.suggest(g, ram) for g, ram in (([("x", 10240)], 8000), ([("x", 8192)], 8000), ([], 16000), ([("x", 2048)], 8000))] == ["g12b", "e4b", "e4b", None]


def test_letoltes_folytatas(tmp_path):
    data = bytes(range(256)) * 4000

    class H(http.server.BaseHTTPRequestHandler):
        def do_GET(self):
            n = int((self.headers.get("Range") or "bytes=0-")[6:-1])
            self.send_response(206 if n else 200)
            self.end_headers()
            self.wfile.write(data[n:])

        def log_message(self, *a):
            pass
    s = http.server.HTTPServer(("127.0.0.1", 0), H)
    threading.Thread(target=s.serve_forever, daemon=True).start()
    url, sha, out = f"http://127.0.0.1:{s.server_port}/m", hashlib.sha256(data).hexdigest(), tmp_path / "m.gguf"
    (tmp_path / "m.gguf.part").write_bytes(data[:1000])
    seen = []
    brain.fetch(url, sha, out, seen.append)
    assert out.read_bytes() == data and seen[-1] == len(data) and not (tmp_path / "m.gguf.part").exists()
    with pytest.raises(ValueError):
        brain.fetch(url, "0" * 64, tmp_path / "n.gguf")
    assert not (tmp_path / "n.gguf").exists() and not (tmp_path / "n.gguf.part").exists()
    s.shutdown()
