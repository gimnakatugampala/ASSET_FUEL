"""Demo data, so the flows can be tried before real data exists.

    python -m assetfuel.cli seed-demo            (into an EMPTY database only)

It goes through the real API, so every check and alert works as it will in use:
two locations with three tanks, storekeepers with PINs, vehicles and machines, filling
stations (no logins: their receipts are captured on the tablet), a week of slips (with a few suspicious ones that raise alerts), and a setup
code for a real tablet or an emulator. Never run it on a live database.
"""
from __future__ import annotations

import uuid
from datetime import datetime, timedelta

from fastapi.testclient import TestClient
from sqlalchemy import func, select

from .config import settings
from .db import session
from .models import Movement, User
from .security import hash_secret

ADMIN = ("admin", "demo-admin-1")
OFFICE = ("office", "demo-office-1")
KEEPERS = (("Sunil Perera", "2580", "KDW-FUEL1"), ("Kamal Silva", "1470", "KDW-FUEL2"), ("Nimal Fernando", "3690", "CRSH01-FUEL"))


def _uid() -> str:
    return uuid.uuid4().hex


def _ms(dt: datetime) -> int:
    return int(dt.timestamp() * 1000)


def seed(app) -> dict:
    with session() as db:
        if db.scalar(select(func.count()).select_from(Movement)) or db.scalar(select(func.count()).select_from(User)):
            raise SystemExit("The database is not empty. seed-demo only fills a new, empty database.")
        db.add(User(name="Demo Admin", username=ADMIN[0], email="admin@demo.local", role="admin", password_hash=hash_secret(ADMIN[1])))
        db.add(User(name="Demo Office", username=OFFICE[0], role="office", password_hash=hash_secret(OFFICE[1])))
        db.commit()

    c = TestClient(app)

    def ok(r):
        if r.status_code != 200:
            raise SystemExit(f"Demo data failed: {r.request.method} {r.request.url.path}: {r.text}")
        return r.json()

    token = ok(c.post("/api/v1/auth/login", json={"username": ADMIN[0], "password": ADMIN[1]}))["token"]
    h = {"Authorization": f"Bearer {token}"}
    now = datetime.now(settings.timezone)
    day0 = (now - timedelta(days=7)).date()

    for code, name in (("KDW", "Kadawatha yard"), ("CRSH01", "Crusher site"), ("CEP-BEM", "Bemmulla site"),
                       ("VIC01", "Victoria site"), ("MDL01", "Madolthanna site")):
        ok(c.post("/api/v1/admin/locations", headers=h, json={"code": code, "name": name}))
    stores = {
        "KDW-FUEL1": ok(c.post("/api/v1/admin/stores", headers=h, json={
            "code": "KDW-FUEL1", "name": "Kadawatha main tank", "location_code": "KDW", "capacity_litres": 13200,
            "opening_litres": 9000, "opening_date": day0.isoformat(), "has_meter": True})),
        "KDW-FUEL2": ok(c.post("/api/v1/admin/stores", headers=h, json={
            "code": "KDW-FUEL2", "name": "Kadawatha barrel store", "location_code": "KDW", "capacity_litres": 3300,
            "opening_litres": 1200, "opening_date": day0.isoformat(), "barrel_mode": "tracked"})),
        "CRSH01-FUEL": ok(c.post("/api/v1/admin/stores", headers=h, json={
            "code": "CRSH01-FUEL", "name": "Crusher tank", "location_code": "CRSH01", "capacity_litres": 6600,
            "opening_litres": 4000, "opening_date": day0.isoformat()})),
    }
    keepers = {store: ok(c.post("/api/v1/admin/users", headers=h, json={
        "name": name, "role": "storekeeper", "pin": pin, "store_id": stores[store]["id"]})) for name, pin, store in KEEPERS}

    def asset(kind, plate, kind_name, tank=None, rented="", card=None):
        body = {"kind": kind, "plate": plate, "asset_type": kind_name, "tank_litres": tank, "fuel_card_no": card}
        if rented:
            body.update(ownership="rented", rental_supplier=rented)
        return ok(c.post("/api/v1/admin/assets", headers=h, json=body))

    a = {
        "tipper": asset("vehicle", "LN-3374", "Tipper", 300, card="7001-2233"),
        "lorry": asset("vehicle", "LP-8821", "Lorry", 200),
        "cab": asset("vehicle", "CAB-4512", "Double cab", 80, rented="Lanka Rent a Car", card="7001-4512"),
        "bowser": asset("vehicle", "LK-1190", "Bowser", 150),
        "pc200": asset("machine", "PC200-08", "Excavator", 400),
        "pc350": asset("machine", "PC350-02", "Excavator", 600, rented="Hire Co"),
        "loader": asset("machine", "WA380-01", "Loader", 400),
        "gen": asset("machine", "GEN-45KVA", "Generator", 120),
    }
    ceypetco = ok(c.post("/api/v1/admin/stations", headers=h, json={"name": "Ceypetco Kadawatha", "branch": "Kandy Rd"}))
    ok(c.post("/api/v1/admin/stations", headers=h, json={"name": "LIOC Kiribathgoda", "branch": "Colombo Rd"}))
    ok(c.post(f"/api/v1/admin/barrels", headers=h, json={"store_id": stores["KDW-FUEL2"]["id"], "count": 6}))

    # A history tablet at each location sends a week of slips, as real tablets would.
    def tablet(store_code):
        code = ok(c.post(f"/api/v1/admin/stores/{stores[store_code]['id']}/enroll-code", headers=h))["code"]
        t = ok(c.post("/api/v1/tablet/enroll", json={"code": code, "device_name": f"Demo history {store_code}"}))
        return {"Authorization": f"Bearer {t['token']}"}, t["letter"]

    def send(tab, **lists):
        out = ok(c.post("/api/v1/tablet/sync", headers=tab, json={"cursor": 0, **lists}))
        if out["rejected"]:
            raise SystemExit(f"Demo slip rejected: {out['rejected'][0]}")

    counter = {"n": 0}

    def slip(prefix, store_code, letter):
        counter["n"] += 1
        return f"{prefix}-{store_code}-{letter}{counter['n']:05d}"

    def give(tab, letter, store_code, when, litres, to, reading="", site=None, scan="qr", **extra):
        data = {"id": _uid(), "kind": "issue", "slip_no": slip("GIN", store_code, letter), "occurred_at": _ms(when),
                "litres_ml": int(litres * 1000), "recorded_by": keepers[store_code]["id"], "scan_method": scan,
                "store_id": stores[store_code]["id"], "reading": reading, **extra}
        if site:
            data.update(dest_type="site", dest_location_code=site)
        else:
            data.update(dest_type="asset", asset_id=a[to]["id"])
        return data

    kdw, kl = tablet("KDW-FUEL1")
    crs, cl = tablet("CRSH01-FUEL")
    plan = [  # day offset, hour, store, litres, to / site, odometer or hours
        (0, 7.5, "KDW-FUEL1", 180, "tipper", "48210"), (0, 8, "KDW-FUEL1", 120, "lorry", "112400"),
        (0, 9, "CRSH01-FUEL", 260, "pc200", "6120"), (0, 11, "KDW-FUEL1", 200, None, "", "CEP-BEM"),
        (1, 7.2, "KDW-FUEL1", 150, "tipper", "48390"), (1, 8.5, "CRSH01-FUEL", 300, "loader", "3305"),
        (1, 10, "KDW-FUEL1", 60, "cab", "77120"), (1, 14, "KDW-FUEL2", 100, None, "", "VIC01"),
        (2, 7.4, "KDW-FUEL1", 170, "tipper", "48575"), (2, 9.5, "CRSH01-FUEL", 280, "pc200", "6131"),
        (2, 12, "KDW-FUEL1", 90, "gen", "2201"), (3, 7.3, "KDW-FUEL1", 160, "tipper", "48760"),
        (3, 8, "KDW-FUEL1", 140, "lorry", "112690"), (3, 9, "CRSH01-FUEL", 450, "pc350", "900"),
        (3, 15, "KDW-FUEL1", 200, None, "", "MDL01"), (4, 7.6, "KDW-FUEL1", 175, "tipper", "48940"),
        (4, 9, "CRSH01-FUEL", 270, "pc200", "6142"), (4, 10.5, "KDW-FUEL1", 110, "bowser", "30110"),
        (5, 7.2, "KDW-FUEL1", 165, "tipper", "49120"), (5, 8.2, "CRSH01-FUEL", 310, "loader", "3321"),
        (5, 13, "KDW-FUEL2", 80, None, "", "CEP-BEM"), (6, 7.5, "KDW-FUEL1", 155, "tipper", "49300"),
        (6, 9, "CRSH01-FUEL", 290, "pc200", "6153"),
    ]
    by_tab = {"KDW-FUEL1": (kdw, kl), "KDW-FUEL2": (kdw, kl), "CRSH01-FUEL": (crs, cl)}
    batches: dict[str, list] = {"KDW": [], "CRS": []}

    def at(day, hour):
        base = datetime.combine(day0 + timedelta(days=day), datetime.min.time(), settings.timezone)
        return base + timedelta(hours=hour)

    for row in plan:
        day, hour, store_code, litres, to, reading = row[:6]
        site = row[6] if len(row) > 6 else None
        tab, letter = by_tab[store_code]
        batches["CRS" if store_code.startswith("CRSH") else "KDW"].append(
            give(tab, letter, store_code, at(day, hour), litres, to, reading, site))
    # A bowser delivery with a short count, and outside station fuel for the double cab.
    batches["KDW"].append({"id": _uid(), "kind": "receipt", "slip_no": slip("GRN", "KDW-FUEL1", kl), "occurred_at": _ms(at(2, 15)),
                           "litres_ml": 6_540_000, "expected_ml": 6_600_000, "reference": "PO-24117",
                           "recorded_by": keepers["KDW-FUEL1"]["id"], "store_id": stores["KDW-FUEL1"]["id"],
                           "no_photo_reason": "Demo data: no photo"})
    batches["KDW"].append({"id": _uid(), "kind": "outside", "slip_no": slip("OUT", "KDW-FUEL1", kl), "occurred_at": _ms(at(4, 16)),
                           "litres_ml": 45_000, "asset_id": a["cab"]["id"], "station_id": ceypetco["id"], "reference": "88231",
                           "reading": "77510", "recorded_by": keepers["KDW-FUEL1"]["id"], "no_photo_reason": "Demo data: no photo"})
    # 20 barrels bought at the station this morning, sealed, on the way to KDW-FUEL2: receive them on the tablet (Add fuel).
    batches["KDW"].append({"id": _uid(), "kind": "purchase", "slip_no": slip("TR", "KDW-FUEL1", kl), "occurred_at": _ms(now - timedelta(hours=2)),
                           "litres_ml": 3_960_000, "station_id": ceypetco["id"], "reference": "88402", "dest_store_id": stores["KDW-FUEL2"]["id"],
                           "barrel_count": 20, "barrel_size_ml": 200_000, "seal_from": "S-50121", "seal_to": "S-50140",
                           "note": "For KDW-FUEL2 · 20 × 200 L barrels · seals S-50121 to S-50140",
                           "recorded_by": keepers["KDW-FUEL1"]["id"], "no_photo_reason": "Demo data: no photo"})
    # Suspicious ones, so the Alerts tab has something to review.
    batches["KDW"].append(give(kdw, kl, "KDW-FUEL1", at(5, 9), 340, "tipper", "49150", scan="typed"))   # more than its tank, refuel in 2 h
    batches["KDW"].append(give(kdw, kl, "KDW-FUEL1", at(6, 23.2), 70, "lorry", "113100"))               # late at night
    batches["CRS"].append(give(crs, cl, "CRSH01-FUEL", at(6, 9.5), 120, "pc200", "6154"))              # same machine twice
    send(kdw, movements=sorted(batches["KDW"], key=lambda m: m["occurred_at"]))
    send(crs, movements=sorted(batches["CRS"], key=lambda m: m["occurred_at"]))
    # Pump meter readings on the main tank: one day's gap is 25 L more than the slips.
    send(kdw, meters=[{"id": _uid(), "store_id": stores["KDW-FUEL1"]["id"], "reading_ml": 1_000_000_000, "occurred_at": _ms(at(5, 6.5)),
                       "recorded_by": keepers["KDW-FUEL1"]["id"]},
                      {"id": _uid(), "store_id": stores["KDW-FUEL1"]["id"], "reading_ml": 1_000_000_000 + 505_000 + 25_000,
                       "occurred_at": _ms(at(5, 18)), "recorded_by": keepers["KDW-FUEL1"]["id"]}])
    with session() as db:
        from . import alerts
        from .models import Alert
        alerts.run_periodic(db)
        # The week was loaded in one go today, so every slip looks late; those alerts would only be noise here.
        for alert in db.scalars(select(Alert).where(Alert.rule == "late_upload")):
            alerts.resolve(db, alert, None, "Demo data loaded at once")
        db.commit()

    # The code for a real tablet (or the Android emulator) to join KDW-FUEL1.
    code = ok(c.post(f"/api/v1/admin/stores/{stores['KDW-FUEL1']['id']}/enroll-code", headers=h))
    return {"admin": ADMIN, "office": OFFICE, "keepers": KEEPERS, "tablet_code": code["code"],
            "tablet_code_expires": code["expires_at"]}
