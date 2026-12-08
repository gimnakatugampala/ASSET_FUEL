import sys
import uuid
from datetime import datetime, timedelta, timezone
from pathlib import Path

import pytest
from fastapi.testclient import TestClient

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from assetfuel.config import settings  # noqa: E402
from assetfuel.db import session  # noqa: E402
from assetfuel.main import create_app  # noqa: E402
from assetfuel.models import User  # noqa: E402
from assetfuel.security import hash_secret  # noqa: E402

COLOMBO = settings.timezone


def uid() -> str:
    return uuid.uuid4().hex


def at(hours_ago: float = 0, base: datetime | None = None) -> int:
    """A time in ms. Base is yesterday 10:00 Colombo time, so odd-hours rules stay quiet."""
    base = base or (datetime.now(COLOMBO) - timedelta(days=1)).replace(hour=10, minute=0, second=0, microsecond=0)
    return int((base - timedelta(hours=hours_ago)).timestamp() * 1000)


@pytest.fixture()
def client(tmp_path, monkeypatch):
    monkeypatch.setattr(settings, "photo_dir", str(tmp_path / "photos"))
    app = create_app(f"sqlite:///{tmp_path / 'test.sqlite3'}", run_jobs=False)
    with session() as db:
        db.add(User(name="Admin One", username="admin", email="Admin@Example.com", role="admin", password_hash=hash_secret("correct-horse-1")))
        db.add(User(name="Office One", username="office", role="office", password_hash=hash_secret("correct-horse-2")))
        db.commit()
    with TestClient(app) as c:
        yield c


def login(client, username="admin", password="correct-horse-1") -> dict:
    r = client.post("/api/v1/auth/login", json={"username": username, "password": password})
    assert r.status_code == 200, r.text
    return {"Authorization": f"Bearer {r.json()['token']}"}


@pytest.fixture()
def admin(client):
    return login(client)


@pytest.fixture()
def office(client):
    return login(client, "office", "correct-horse-2")


@pytest.fixture()
def setup(client, admin):
    """One location, one store with 1,000 L, a storekeeper, two assets, a station and an enrolled tablet."""
    ok = lambda r: (r.status_code == 200 or pytest.fail(r.text)) and r.json()
    ok(client.post("/api/v1/admin/locations", headers=admin, json={"code": "KDW-FUEL1", "name": "Kadawatha fuel"}))
    ok(client.post("/api/v1/admin/locations", headers=admin, json={"code": "VIC01", "name": "Victoria site"}))
    store = ok(client.post("/api/v1/admin/stores", headers=admin, json={
        "code": "KDW-FUEL1", "name": "Kadawatha tank", "location_code": "KDW-FUEL1", "opening_litres": 1000,
        "opening_date": (datetime.now(COLOMBO) - timedelta(days=30)).date().isoformat()}))
    keeper = ok(client.post("/api/v1/admin/users", headers=admin, json={
        "name": "Sunil", "role": "storekeeper", "pin": "4821", "store_id": store["id"]}))
    lorry = ok(client.post("/api/v1/admin/assets", headers=admin, json={
        "kind": "vehicle", "plate": "ln-3374", "asset_type": "Tipper", "tank_litres": 300}))
    digger = ok(client.post("/api/v1/admin/assets", headers=admin, json={
        "kind": "machine", "plate": "PC200 08", "ownership": "rented", "rental_supplier": "Hire Co"}))
    station = ok(client.post("/api/v1/admin/stations", headers=admin, json={"name": "Ceypetco Kadawatha"}))
    code = ok(client.post(f"/api/v1/admin/stores/{store['id']}/enroll-code", headers=admin))["code"]
    enrolled = ok(client.post("/api/v1/tablet/enroll", json={"code": code.lower(), "device_name": "Tab 1"}))
    return {"store": store, "keeper": keeper, "lorry": lorry, "digger": digger, "station": station,
            "tablet": {"Authorization": f"Bearer {enrolled['token']}"}, "letter": enrolled["letter"]}


def issue(setup, litres, asset="lorry", hours_ago=0.0, slip=None, **extra):
    data = {"id": uid(), "kind": "issue", "slip_no": slip or f"GIN-KDW-A{uid()[:6]}", "occurred_at": at(hours_ago),
            "litres_ml": int(litres * 1000), "recorded_by": setup["keeper"]["id"], "scan_method": "qr"}
    if asset == "site":
        data.update(dest_type="site", dest_location_code="VIC01")
    else:
        data.update(dest_type="asset", asset_id=setup[asset]["id"])
    data.update(extra)
    return data


def sync(client, setup, cursor=0, **lists):
    r = client.post("/api/v1/tablet/sync", headers=setup["tablet"], json={"cursor": cursor, **lists})
    assert r.status_code == 200, r.text
    return r.json()
