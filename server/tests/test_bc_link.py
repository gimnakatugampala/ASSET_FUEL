"""The Dynamics link an admin saves in the web app, against a pretend Business Central over real HTTP."""
import sqlite3
from datetime import date, timedelta

import pytest
from sqlalchemy import select

from assetfuel import bc, bclink
from assetfuel.db import create_all, init_engine, session
from assetfuel.models import Alert, BcConnection, BcEntry, Movement
from conftest import at, issue, login, sync, uid
from fake_bc import ENTRY_TYPES, FakeBcServer

TEST, LIVE = "Asset Engineering TEST", "Asset Engineering"
URL = "/api/v1/admin/erp/connection"
LAST_WEEK = (date.today() - timedelta(days=7)).isoformat()


@pytest.fixture()
def dynamics():
    server = FakeBcServer().start()
    yield server
    server.stop()


def form(dynamics, **changes) -> dict:
    return {"server_url": dynamics.url, "company": TEST, "username": "ASSETFUEL", "password": "test-key", "go_live": LAST_WEEK,
            "read_orders": True, "send_drafts": True, **changes}


def movement(slip: str) -> Movement:
    with session() as db:
        return db.scalar(select(Movement).where(Movement.slip_no == slip))


def mismatches() -> int:
    with session() as db:
        return db.query(Alert).filter(Alert.rule == "bc_mismatch").count()


@pytest.mark.parametrize("text, expected", [
    ("https://bc01:7048/BC140/ODataV4", ("https://bc01:7048/BC140/ODataV4", "", "")),
    ("bc01:7048/BC140", ("https://bc01:7048/BC140/ODataV4", "", "")),
    ("http://BC01:7048/BC140/ODataV4/Company('Asset%20Engineering')/AF_Locations", ("http://bc01:7048/BC140/ODataV4", "Asset Engineering", "")),
    ("https://bc01:7048/BC140/ODataV4/Company('O''Neil Ltd.')/AF_Locations?tenant=default", ("https://bc01:7048/BC140/ODataV4", "O'Neil Ltd.", "default")),
])
def test_server_link_is_understood_however_it_was_copied(text, expected):
    assert bclink.parse_address(text) == expected


@pytest.mark.parametrize("text", ["http://bc01:8080/BC140/?company=X", "https://bc01:7047/BC140/WS/X/Page/Y", "ftp://bc01/ODataV4",
                                  "https://me:secret@bc01:7048/BC140/ODataV4", "http://bc01:port/BC140/ODataV4", "hello"])
def test_other_links_are_refused(text):
    with pytest.raises(ValueError):
        bclink.parse_address(text)


def test_company_names_are_quoted():
    assert bclink.company_url("https://x/ODataV4", "O'Neil & Co/2") == "https://x/ODataV4/Company('O''Neil%20%26%20Co%2F2')"


def test_try_before_saving(client, admin, office, dynamics):
    r = client.post(f"{URL}/test", headers=admin, json=form(dynamics, company="")).json()
    assert r["ok"] is False and r["companies"] == [TEST, LIVE] and r["steps"][-1]["message"] == "Choose the company"
    r = client.post(f"{URL}/test", headers=admin, json=form(dynamics)).json()
    assert r["ok"] is True and len(r["steps"]) == 6, r
    assert "no posted entry yet for item 800052" in r["steps"][3]["message"]
    r = client.post(f"{URL}/test", headers=admin, json=form(dynamics, password="wrong")).json()
    assert r["ok"] is False and "refused the sign-in" in r["steps"][0]["message"]
    r = client.post(f"{URL}/test", headers=admin, json=form(dynamics, draft_service="AF_Locations")).json()
    assert "has no Journal_Template_Name" in r["steps"][-1]["message"]
    r = client.post(f"{URL}/test", headers=admin, json=form(dynamics, orders_service="AF_Typo")).json()
    assert [s["name"] for s in r["steps"] if not s["ok"]] == ["Purchase orders"] and "'AF_Typo' was not found" in r["steps"][4]["message"]
    assert client.get(URL, headers=admin).json()["source"] == "none"  # nothing saved
    assert dynamics.posts == []                                      # nothing written
    for method, path in (("get", URL), ("put", URL), ("post", f"{URL}/test")):
        kwargs = {} if method == "get" else {"json": form(dynamics)}
        assert getattr(client, method)(path, headers=office, **kwargs).status_code == 403


def test_windows_only_server_says_so(client, admin):
    server = FakeBcServer(offer="Negotiate").start()
    try:
        r = client.post(f"{URL}/test", headers=admin, json=form(server)).json()
        assert "wants a Windows user" in r["steps"][0]["message"]
    finally:
        server.stop()


def test_unreachable_server(client, admin):
    r = client.post(f"{URL}/test", headers=admin, json={"server_url": "http://127.0.0.1:9/BC140/ODataV4", "username": "a", "password": "b"}).json()
    assert "could not be reached" in r["steps"][0]["message"]


def test_password_is_encrypted_never_returned_and_bound_to_its_server(client, admin, dynamics, monkeypatch):
    saved = client.put(URL, headers=admin, json=form(dynamics))
    assert saved.status_code == 200 and "test-key" not in saved.text
    assert "test-key" not in client.get(URL, headers=admin).text and saved.json()["has_password"] is True
    with session() as db:
        assert "test-key" not in db.get(BcConnection, 1).password_enc
    # kept when left empty, for the same server and user
    assert client.post(f"{URL}/test", headers=admin, json=form(dynamics, password="")).json()["ok"] is True
    # never sent anywhere else
    other = FakeBcServer().start()
    try:
        for change in ({"server_url": other.url}, {"username": "SOMEONE"}):
            for r in (client.post(f"{URL}/test", headers=admin, json=form(dynamics, password="", **change)),
                      client.put(URL, headers=admin, json=form(dynamics, password="", **change))):
                assert r.status_code == 400 and "Type the password again" in r.json()["detail"]
    finally:
        other.stop()
    # a changed server key: a clear message, not a crash
    monkeypatch.setattr(bc.settings, "secret_key", "another key, after a restart without ASSET_FUEL_SECRET_KEY")
    admin = login(client)
    assert client.get(URL, headers=admin).json()["password_lost"] is True
    r = client.post("/api/v1/admin/erp/sync", headers=admin).json()
    assert r["ok"] is False and "Type the password again" in r["error"]


def test_slip_goes_over_as_a_draft_and_links_itself_when_posted(client, setup, admin, dynamics):
    long_slip = "GIN-KADAWATHA-FUEL1-A00042"  # longer than the 20 characters BC allows
    old = issue(setup, 10, slip="GIN-KDW-A00001", hours_ago=24 * 20)
    sync(client, setup, movements=[old, issue(setup, 120, slip="GIN-KDW-A00031"), issue(setup, 60, asset="site", slip=long_slip, hours_ago=1),
                                   {"id": uid(), "kind": "receipt", "slip_no": "GRN-KDW-A00003", "occurred_at": at(2), "litres_ml": 500_000,
                                    "reference": "DN-1", "no_photo_reason": "no paper", "recorded_by": setup["keeper"]["id"]}])
    assert client.put(URL, headers=admin, json=form(dynamics)).status_code == 200
    r = client.post("/api/v1/admin/erp/sync", headers=admin).json()
    assert r["ok"] is True and r["drafts"] == {"written": 3, "failed": 0}, r
    lines = {p["External_Document_No"]: p for p in dynamics.posts}
    assert set(lines) == {"GIN-KDW-A00031", long_slip, "GRN-KDW-A00003"}  # not the slip from before the start date
    assert lines["GIN-KDW-A00031"]["Entry_Type"] == ENTRY_TYPES[3] and lines["GRN-KDW-A00003"]["Entry_Type"] == ENTRY_TYPES[2]
    assert lines[long_slip]["Document_No"] == long_slip[-20:]
    assert client.post("/api/v1/admin/erp/sync", headers=admin).json()["drafts"] == {"written": 0, "failed": 0}
    assert movement("GIN-KDW-A00031").erp_status == "pending"  # a draft is not a posting

    dynamics.post_batch(TEST)
    assert client.post("/api/v1/admin/erp/sync", headers=admin).json()["entries_added"] == 3  # read over two pages
    for slip in lines:
        m = movement(slip)
        assert (m.erp_status, m.erp_linked_by) == ("posted", "slip"), slip
    assert client.get("/api/v1/admin/erp", headers=admin).json()["missing_in_app"] == []
    assert mismatches() == 0


def test_corrected_litres_are_the_ones_sent(client, setup, admin, dynamics):
    slip = issue(setup, 120, slip="GIN-KDW-A00050")
    fix = {"id": uid(), "movement_id": slip["id"], "proposed_ml": 100_000, "reason": "typed wrong", "requested_at": at(),
           "requested_by": setup["keeper"]["id"]}
    out = sync(client, setup, movements=[slip], corrections=[fix])
    assert fix["id"] in out["accepted"], out
    assert client.post(f"/api/v1/admin/corrections/{fix['id']}/approve", headers=admin, json={"reason": "ok"}).status_code == 200
    client.put(URL, headers=admin, json=form(dynamics))
    client.post("/api/v1/admin/erp/sync", headers=admin)
    assert [p["Quantity"] for p in dynamics.posts] == [100]
    dynamics.post_batch(TEST)
    client.post("/api/v1/admin/erp/sync", headers=admin)
    assert movement("GIN-KDW-A00050").erp_status == "posted"
    assert mismatches() == 0


def test_moving_from_the_test_company_to_the_live_one(client, setup, admin, dynamics):
    sync(client, setup, movements=[issue(setup, 120, slip="GIN-KDW-A00031"), issue(setup, 75, slip="GIN-KDW-A00032", hours_ago=2)])
    client.put(URL, headers=admin, json=form(dynamics))
    client.post("/api/v1/admin/erp/sync", headers=admin)
    dynamics.post_batch(TEST)
    client.post("/api/v1/admin/erp/sync", headers=admin)
    typed = movement("GIN-KDW-A00032")
    client.post(f"/api/v1/admin/movements/{typed.id}/erp", headers=admin, json={"document_no": "GIN-8877"})
    assert movement("GIN-KDW-A00031").erp_status == "posted"
    before = client.get("/api/v1/admin/stores", headers=admin).json()[0]["stock_ml"]

    live = form(dynamics, company=LIVE, password="")
    asked = client.put(URL, headers=admin, json=live)
    assert asked.status_code == 409 and TEST in asked.json()["detail"]
    assert client.get(URL, headers=admin).json()["company"] == TEST
    assert client.put(URL, headers=admin, json={**live, "switch": "fresh"}).status_code == 200
    assert movement("GIN-KDW-A00031").erp_status == "pending"
    with session() as db:
        assert db.query(BcEntry).count() == 0
    dynamics.posts.clear()
    # entry numbers start again at 1 in the live company and are still read
    dynamics.add_entry(LIVE, "GIN-KDW-A00031", -120, date.today().isoformat())
    r = client.post("/api/v1/admin/erp/sync", headers=admin).json()
    assert r["entries_added"] == 1 and movement("GIN-KDW-A00031").erp_status == "posted"
    assert "GIN-KDW-A00031" not in [p["Document_No"] for p in dynamics.posts]
    assert client.get("/api/v1/admin/stores", headers=admin).json()[0]["stock_ml"] == before


def test_same_company_at_a_new_address_keeps_everything(client, setup, admin, dynamics):
    dynamics.add_entry(TEST, "X-1", -5, date.today().isoformat())
    client.put(URL, headers=admin, json=form(dynamics, send_drafts=False))
    client.post("/api/v1/admin/erp/sync", headers=admin)
    moved = form(dynamics, server_url=dynamics.url.replace("localhost", "127.0.0.1"), switch="keep")
    assert client.put(URL, headers=admin, json=moved).status_code == 200
    with session() as db:
        assert db.query(BcEntry).count() == 1


def test_start_date_limits_what_is_read_and_drafts_never_reach_into_the_past(client, setup, admin, dynamics):
    dynamics.add_entry(TEST, "OLD-1", -5, (date.today() - timedelta(days=60)).isoformat())
    dynamics.add_entry(TEST, "NEW-1", -6, date.today().isoformat())
    client.put(URL, headers=admin, json=form(dynamics, send_drafts=False))
    assert client.post("/api/v1/admin/erp/sync", headers=admin).json()["entries_added"] == 1
    client.put(URL, headers=admin, json=form(dynamics, send_drafts=False, go_live=(date.today() - timedelta(days=90)).isoformat()))
    assert client.post("/api/v1/admin/erp/sync", headers=admin).json()["entries_added"] == 1  # the older one, now wanted
    saved = client.put(URL, headers=admin, json=form(dynamics, go_live=None)).json()
    assert saved["go_live"] == saved["today"]


def test_switched_off_link_does_nothing(client, setup, admin, dynamics):
    client.put(URL, headers=admin, json=form(dynamics, enabled=False))
    sync(client, setup, movements=[issue(setup, 20)])
    assert client.post("/api/v1/admin/erp/sync", headers=admin).json()["ok"] is False
    assert dynamics.posts == [] and client.get("/api/v1/health").json()["bc_enabled"] is False


def test_environment_settings_still_work_and_show_on_the_page(client, setup, admin, dynamics, monkeypatch):
    for name, value in {"bc_odata_base": f"{dynamics.url}/Company('{TEST.replace(' ', '%20')}')", "bc_username": "ASSETFUEL",
                        "bc_password": "test-key", "bc_draft_service": "AF_ItemJournal"}.items():
        monkeypatch.setattr(bc.settings, name, value)
    shown = client.get(URL, headers=admin).json()
    assert shown["source"] == "server" and shown["company"] == TEST and shown["send_drafts"] is True and "test-key" not in str(shown)
    sync(client, setup, movements=[issue(setup, 20)])
    assert client.post("/api/v1/admin/erp/sync", headers=admin).json()["drafts"] == {"written": 1, "failed": 0}


def test_an_existing_database_gets_the_new_table_and_keeps_its_rows(tmp_path):
    path = tmp_path / "old.sqlite3"
    init_engine(f"sqlite:///{path}")
    create_all()
    with sqlite3.connect(path) as raw:  # a database from before this version
        raw.execute("DROP TABLE bc_connection")
        raw.execute("INSERT INTO setting (key, value) VALUES ('quick_litres', '10,20')")
    create_all()
    with sqlite3.connect(path) as raw:
        assert raw.execute("SELECT value FROM setting").fetchall() == [("10,20",)]
        assert raw.execute("SELECT count(*) FROM bc_connection").fetchone() == (0,)
