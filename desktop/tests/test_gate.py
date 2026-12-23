"""A külső asszisztens kapuja: kulcs nélkül semmi, írni sehogy, és csak a kipipált részek."""
import json

import pytest
import sqlalchemy as sa

import demo
from runnerapp import gate
from runnerapp.store import Store, today

KEY = "k" * 43


@pytest.fixture
def st(db):
    s = Store(db)
    demo.everything(s)
    s.edit_daily(today(), note="titkos megjegyzés", weight_kg=80.5)
    return s


@pytest.fixture
def cfg():
    return {"gate": True, "gate_key": KEY, "gate_parts": list(gate.SECTIONS)}


@pytest.fixture
def client(st, cfg):
    return gate.create_gate(st.db, cfg).test_client()


H = {"Authorization": f"Bearer {KEY}"}


def rpc(c, method, id_=1, **params):
    return c.post("/mcp", json={"jsonrpc": "2.0", "id": id_, "method": method, "params": params}, headers=H)


def call(c, name, **a):
    return rpc(c, "tools/call", name=name, arguments=a).get_json()["result"]


def test_kulcs_nelkul_semmi(client, cfg):
    for h in ({}, {"Authorization": "Bearer rossz"}, {"Authorization": KEY}, {"X-Api-Key": "ékezetes"}, {"Authorization": "Bearer "}):
        for r in (client.get("/api", headers=h), client.get("/api/runs", headers=h), client.post("/mcp", json={}, headers=h), client.get("/nincs", headers=h)):
            assert r.status_code == 401 and "runs" not in r.text
    assert client.get("/api", headers={"X-Api-Key": KEY}).status_code == 200
    cfg["gate_key"] = ""
    assert client.get("/api", headers={"Authorization": "Bearer "}).status_code == 401
    cfg.update(gate_key="uj")
    assert client.get("/api", headers=H).status_code == 401, "a régi kulcs azonnal érvénytelen"
    cfg.update(gate_key=KEY, gate=False)
    assert client.get("/api", headers=H).status_code == 401, "kikapcsolva a jó kulcs sem elég"


def test_csak_a_kipipalt_reszek(client, cfg):
    cfg["gate_parts"] = ["sleep"]
    assert [t["name"] for t in rpc(client, "tools/list").get_json()["result"]["tools"]] == ["get_sleep"]
    assert client.get("/api/sleep", headers=H).status_code == 200 and client.get("/api/runs", headers=H).status_code == 404
    assert "error" in rpc(client, "tools/call", name="get_runs", arguments={}).get_json()
    assert len(client.get("/api", headers=H).get_json()["sections"]) == 1


def test_irni_nem_lehet(client, st):
    with pytest.raises(sa.exc.OperationalError):
        with gate._Reader(st.db).engine.begin() as c:
            c.exec_driver_sql("DELETE FROM runs")
    assert client.post("/api/sync", json={"since": "", "changes": {}}, headers=H).status_code in (404, 405)
    for m in ("put", "delete", "patch", "post"):
        assert getattr(client, m)("/api/runs", headers=H).status_code == 405
    before = st.db.rows("runs")
    for k in gate.SECTIONS:
        assert client.get(f"/api/{k}?days=365", headers=H).status_code == 200
    assert st.db.rows("runs") == before


def test_adatok_es_titkok(client, st):
    allof = {k: client.get(f"/api/{k}?days=365", headers=H).get_json()["data"] for k in gate.SECTIONS}
    assert allof["runs"][0]["distance_km"] > 0 and allof["runs"][0]["pace_per_km"] and allof["training"]["plan"] and allof["training"]["workouts"][0]["exercises"][0]["sets"]
    assert allof["sleep"][0]["deep_min"] and allof["sleep"][0]["sleep_score"] and allof["weight"][0] == {"date": today(), "weight_kg": 80.5}
    assert allof["food"]["targets"]["kcal_train"]
    text = json.dumps(allof, ensure_ascii=False)
    for bad in ("titkos", '"lat', '"lon', "note", "injur", "birth", "token"):
        assert bad not in text, bad
    one = client.get("/api/weight?days=1", headers=H).get_json()
    assert one["days"] == 1 and len(one["data"]) == 1
    for d in ("0", "366", "x", "-1"):
        assert client.get(f"/api/runs?days={d}", headers=H).status_code == 400


def test_mcp(client):
    r = rpc(client, "initialize", protocolVersion="2025-06-18", capabilities={}, clientInfo={}).get_json()["result"]
    assert r["protocolVersion"] == "2025-06-18" and r["serverInfo"]["name"] == "RunnerAPP"
    assert rpc(client, "initialize", protocolVersion="1999-01-01").get_json()["result"]["protocolVersion"] == gate.PROTOCOLS[0]
    n = client.post("/mcp", json={"jsonrpc": "2.0", "method": "notifications/initialized"}, headers=H)
    assert n.status_code == 202 and not n.data
    assert client.get("/mcp", headers=H).status_code == 405
    ts = rpc(client, "tools/list").get_json()["result"]["tools"]
    assert len(ts) == 5 and all(t["annotations"]["readOnlyHint"] for t in ts)
    x = call(client, "get_runs", days=365)
    assert not x["isError"] and json.loads(x["content"][0]["text"])["data"]
    for bad in (0, 999, "7", True, 1.5, None):
        assert call(client, "get_runs", days=bad)["isError"]
    assert rpc(client, "tools/call", name="runs").get_json()["error"]["code"] == -32602
    assert rpc(client, "valami").get_json()["error"]["code"] == -32601
    for body in ([], "x", {"id": 1}, {"id": 1, "method": "ping", "params": []}):
        assert client.post("/mcp", json=body, headers=H).status_code == 400
    assert client.post("/mcp", data="x" * 70000, headers={**H, "Content-Type": "application/json"}).status_code in (400, 413)


def test_funnel_allapot():
    me = {"Self": {"DNSName": "gep.tail1.ts.net."}}
    f = lambda port, on=True, host="gep.tail1.ts.net:443": {"AllowFunnel": {host: on}, "Web": {host: {"Handlers": {"/": {"Proxy": f"http://127.0.0.1:{port}"}}}}}
    assert gate.judge({}, {}, 5001, 5000) == {"url": None, "open": False, "leak": False}
    assert gate.judge(me, {}, 5001, 5000) == {"url": "https://gep.tail1.ts.net/mcp", "open": False, "leak": False}
    assert gate.judge(me, f(5001), 5001, 5000)["open"] and not gate.judge(me, f(5001, False), 5001, 5000)["open"]
    assert gate.judge(me, f(5001, host="gep.tail1.ts.net:8443"), 5001, 5000)["url"] == "https://gep.tail1.ts.net:8443/mcp"
    assert gate.judge(me, f(5000), 5001, 5000) == {"url": "https://gep.tail1.ts.net/mcp", "open": False, "leak": True}


def test_leiras_kulcs_nelkul():
    assert "https://a.ts.net/api" in gate.guide("https://a.ts.net/mcp") and KEY not in gate.guide(None)
