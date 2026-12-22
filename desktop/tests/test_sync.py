import json

import pytest

from runnerapp.server import create_app

TOKEN = "titok"
H = {"Authorization": f"Bearer {TOKEN}"}


@pytest.fixture
def client(db):
    return create_app(db, TOKEN).test_client()


def post(client, since="", changes=None, **kw):
    r = client.post("/api/sync", json={"since": since, "changes": changes or {}}, headers=H, **kw)
    assert r.status_code == 200, r.text
    return r.get_json()


def food(id_, name, at, **kw):
    return {"id": id_, "name": name, "updated_at": at, "deleted": 0, "kcal_100g": 100, **kw}


def test_auth(client):
    for path, m in (("/api/health", client.get), ("/api/sync", client.post), ("/api/barmi", client.get)):
        assert m(path).status_code == 401
        assert m(path, headers={"Authorization": "Bearer rossz"}).status_code == 401
    assert client.get("/api/health", headers=H).get_json()["status"] == "ok"


def test_seed_is_not_synced(client, db):
    assert len(db.rows("exercises")) >= 150 and len(db.rows("foods")) >= 300
    assert post(client)["changes"] == {}


def test_insert_and_second_device(client):
    r = post(client, changes={"foods": [food("a", "Sajtos pogácsa", "2026-01-01T10:00:00Z")]})
    assert r["changes"] == {}  # a feltöltőnek nem küldi vissza
    other = post(client)
    assert other["changes"]["foods"][0]["name"] == "Sajtos pogácsa"
    assert post(client, since=other["server_time"])["changes"] == {}


def test_newer_wins_both_ways(client, db):
    post(client, changes={"foods": [food("a", "régi", "2026-01-01T10:00:00Z")]})
    post(client, changes={"foods": [food("a", "új", "2026-01-01T10:00:00.5Z")]})
    r = post(client, changes={"foods": [food("a", "elkésett", "2026-01-01T10:00:00.2Z")]})
    assert db.get("foods", "a")["name"] == "új"
    assert r["changes"]["foods"][0]["name"] == "új"  # a vesztes megkapja a győztest


def test_loser_gets_winner_even_with_fresh_since(client):
    r = post(client, changes={"foods": [food("a", "új", "2026-02-01T10:00:00Z")]})
    r = post(client, since=r["server_time"], changes={"foods": [food("a", "elkésett", "2026-01-01T10:00:00Z")]})
    assert r["changes"]["foods"][0]["name"] == "új"


def test_delete_propagates(client, db):
    t = post(client, changes={"foods": [food("a", "x", "2026-01-01T10:00:00Z")]})["server_time"]
    db.delete("foods", "a")
    row = post(client, since=t)["changes"]["foods"][0]
    assert row["deleted"] == 1 and db.rows("foods", id="a") == []


def test_local_edit_beats_fast_phone_clock(client, db):
    post(client, changes={"foods": [food("a", "x", "2099-01-01T10:00:00Z")]})
    db.put("foods", {"id": "a", "name": "PC-n javítva"})
    assert post(client)["changes"]["foods"][0]["updated_at"] > "2099-01-01T10:00:00"


def test_edited_seed_row_is_synced(client, db):
    f = db.rows("foods")[0]
    db.put("foods", {"id": f["id"], "favorite": 1})
    r = post(client)["changes"]["foods"]
    assert len(r) == 1 and r[0]["favorite"] == 1 and r[0]["name"] == f["name"]


def test_download_paging_loses_nothing(client, db):
    for k in range(3):
        post(client, changes={"foods": [food(f"{k}-{i}", "x", "2026-01-01T10:00:00Z") for i in range(400)]})
    seen, since, more, pages = [], "", True, 0
    while more:
        r = post(client, since=since)
        seen += [x["id"] for x in r["changes"].get("foods", [])]
        since, more, pages = r["server_time"], r["has_more"], pages + 1
    assert pages == 3 and len(seen) == len(set(seen)) == 1200


def test_bad_requests(client):
    f = lambda **kw: client.post("/api/sync", headers=H, **kw).status_code
    assert f(data="nem json") == 400
    assert f(json={"changes": {"sqlite_master": []}}) == 400
    assert f(json={"changes": {"foods": [{"id": "a"}]}}) == 400
    assert f(json={"changes": {"foods": [food("a", "x", "tegnap")]}}) == 400
    assert f(json={"changes": {"foods": [food(str(i), "x", "2026-01-01T10:00:00Z") for i in range(501)]}}) == 413


def test_unknown_columns_ignored(client, db):
    post(client, changes={"foods": [food("a", "x", "2026-01-01T10:00:00Z", dirty=1, valami="?")]})
    assert db.get("foods", "a")["name"] == "x"


def test_response_lists_current_addresses(db, monkeypatch):
    from runnerapp import server
    monkeypatch.setattr(server, "addresses", lambda: ["100.64.0.1", "192.168.0.2"])
    assert post(create_app(db, TOKEN, port=5000).test_client())["urls"] == ["http://100.64.0.1:5000", "http://192.168.0.2:5000"]
