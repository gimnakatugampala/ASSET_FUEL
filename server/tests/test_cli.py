import json
import sqlite3

from conftest import at, uid

from assetfuel import cli, jobs
from assetfuel.db import session
from assetfuel.ledger import store_stock_ml
from assetfuel.models import Asset, Movement, StockCount, Store


def legacy_file(path):
    db = sqlite3.connect(path)
    db.execute("CREATE TABLE event(id TEXT PRIMARY KEY, revision INTEGER NOT NULL UNIQUE, data TEXT NOT NULL,"
               " opening_key TEXT UNIQUE, receipt_key TEXT UNIQUE, erp_reference TEXT)")
    events = [
        {"kind": "Opening balance", "site": "Kadawatha", "storage": "Tank 1", "time": at(50), "volume": 500_000, "reference": "", "reading": "", "slip": "OPEN-1"},
        {"kind": "Receipt", "site": "Kadawatha", "storage": "Tank 1", "time": at(40), "volume": 3_300_000, "reference": "PO1", "reading": "", "slip": "GRN-1"},
        {"kind": "Issue", "site": "Kadawatha", "storage": "Tank 1", "time": at(30), "volume": 80_000, "reference": "", "reading": "1200",
         "slip": "GIN-1", "asset": "LN-3374", "ownership": "Company owned"},
        {"kind": "Outside refuelling", "time": at(20), "volume": 40_000, "reference": "R9", "reading": "", "slip": "OUT-1",
         "asset": "PC200", "ownership": "Rented", "station": "Ceypetco"},
        {"kind": "Stock check", "site": "Kadawatha", "storage": "Tank 1", "time": at(10), "expected": 3_720_000, "counted": 3_700_000, "note": ""},
    ]
    for n, e in enumerate(events, 1):
        e["id"] = uid()
        db.execute("INSERT INTO event(id, revision, data, erp_reference) VALUES (?,?,?,?)",
                   (e["id"], n, json.dumps(e), "BC-55" if e["kind"] == "Receipt" else None))
    db.commit()
    db.close()


def test_import_legacy_twice(client, tmp_path, capsys):
    path = tmp_path / "old.sqlite3"
    legacy_file(path)
    assert cli.import_legacy(type("A", (), {"path": str(path)})) == 0
    assert cli.import_legacy(type("A", (), {"path": str(path)})) == 0
    with session() as db:
        store = db.query(Store).one()
        assert store.code == "TANK-1"
        assert store_stock_ml(db, store.id) == 500_000 + 3_300_000 - 80_000
        assert db.query(Movement).count() == 4
        assert db.query(Movement).filter_by(slip_no="GRN-1").one().erp_status == "posted"
        assert {a.plate: a.kind for a in db.query(Asset)} == {"LN-3374": "vehicle", "PC200": "machine"}
        assert db.query(StockCount).one().status == "open"


def test_background_tick_runs_without_bc_or_email(client):
    jobs.tick()
    jobs.tick()  # second run inside 15 minutes is skipped quietly
