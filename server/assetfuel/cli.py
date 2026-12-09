"""Command line tasks. Run from the server folder:

    python -m assetfuel.cli create-admin --username admin --name "Admin name"
    python -m assetfuel.cli bc-sync
    python -m assetfuel.cli import-legacy path/to/old-asset-fuel.sqlite3
    python -m assetfuel.cli run-checks
    python -m assetfuel.cli seed-demo        (demo data into a new, empty database)
"""
from __future__ import annotations

import argparse
import getpass
import json
import re
import sqlite3
import sys
import uuid
from datetime import datetime, timezone

from sqlalchemy import select

from . import alerts, bc
from .config import settings
from .db import create_all, init_engine, session
from .ledger import content_hash, ms_to_dt, new_asset_code, next_revision, find_asset_by_plate, normalise_plate, plate_digits, touch
from .models import Asset, Location, Movement, Station, StockCount, Store, User
from .security import hash_secret, validate_password


def _code(text: str) -> str:
    return re.sub(r"[^A-Z0-9_\-]", "-", text.strip().upper())[:20] or "STORE"


def create_admin(args) -> int:
    password = args.password or getpass.getpass("Password (10+ characters): ")
    try:
        validate_password(password)
    except ValueError as error:
        print(error, file=sys.stderr)
        return 1
    with session() as db:
        username = args.username.strip().lower()
        if db.scalar(select(User).where(User.username == username)):
            print(f"{username} already exists", file=sys.stderr)
            return 1
        user = User(name=args.name, username=username, email=args.email or None, role=args.role,
                    password_hash=hash_secret(password))
        db.add(user)
        touch(db, user)
        db.commit()
    print(f"Created {args.role} {username}")
    return 0


def bc_sync(_args) -> int:
    with session() as db:
        result = bc.run_sync(db)
        alerts.run_periodic(db)
        db.commit()
    print(json.dumps(result, indent=2))
    return 0 if result["ok"] else 1


def run_checks(_args) -> int:
    with session() as db:
        alerts.run_periodic(db)
        db.commit()
    print("Checks done")
    return 0


def import_legacy(args) -> int:
    """Copy entries from the old single-file server into the new tables. Safe to run twice."""
    source = sqlite3.connect(f"file:{args.path}?mode=ro", uri=True)
    source.row_factory = sqlite3.Row
    events = [json.loads(r["data"]) | {"_erp": r["erp_reference"]} for r in source.execute("SELECT data, erp_reference FROM event ORDER BY revision")]
    added = skipped = 0
    with session() as db:
        def location(name: str) -> Location:
            code = _code(name)
            row = db.get(Location, code)
            if row is None:
                row = Location(code=code, name=name.strip() or code)
                db.add(row)
                touch(db, row)
                db.flush()
            return row

        def store(site: str, storage: str) -> Store:
            code = _code(storage)
            row = db.scalar(select(Store).where(Store.code == code))
            if row is None:
                loc = location(site)
                row = Store(code=code, name=storage.strip(), location_code=loc.code, bc_location_code=code)
                db.add(row)
                touch(db, row)
                db.flush()
            return row

        def asset(name: str, ownership: str) -> Asset:
            plate = normalise_plate(name)
            row = find_asset_by_plate(db, plate)
            if row is None:
                kind = "machine" if re.match(r"^(PC|EX|JCB|CAT|GEN)", plate) else "vehicle"
                row = Asset(code=new_asset_code(db, kind), kind=kind, plate=plate, plate_digits=plate_digits(plate),
                            asset_type=kind.title(), ownership="rented" if ownership == "Rented" else "company")
                db.add(row)
                touch(db, row)
                db.flush()
            return row

        def station(name: str) -> Station:
            row = db.scalar(select(Station).where(Station.name == name.strip()))
            if row is None:
                row = Station(name=name.strip())
                db.add(row)
                touch(db, row)
                db.flush()
            return row

        kinds = {"Opening balance": "opening", "Receipt": "receipt", "Issue": "issue",
                 "Outside refuelling": "outside", "Stock adjustment": "adjustment"}
        for e in events:
            if e["kind"] == "Asset":
                asset(e["asset"], e["ownership"])
                continue
            if e["kind"] == "Stock check":
                if db.get(StockCount, e["id"]):
                    skipped += 1
                    continue
                s = store(e["site"], e["storage"])
                db.add(StockCount(id=e["id"], revision=next_revision(db), slip_no=f"CNT-{e['id'][:10].upper()}",
                                  store_id=s.id, expected_ml=e["expected"], counted_ml=e["counted"], note=e.get("note", ""),
                                  status="matched" if e["counted"] == e["expected"] else "open",
                                  occurred_at=ms_to_dt(e["time"]), content_hash=content_hash(e)))
                added += 1
                continue
            kind = kinds.get(e["kind"])
            if kind is None or db.get(Movement, e["id"]):
                skipped += 1
                continue
            volume = int(e["volume"])
            m = Movement(id=e["id"], revision=next_revision(db), kind=kind, slip_no=e.get("slip") or f"OLD-{e['id'][:10]}",
                         litres_ml=abs(volume), reference=e.get("reference", ""), reading=e.get("reading", ""),
                         occurred_at=ms_to_dt(e["time"]) if e.get("time") else datetime.now(timezone.utc),
                         content_hash=content_hash(e), note="Imported from the old server",
                         erp_status="posted" if e["_erp"] else ("not_needed" if kind == "opening" else "pending"),
                         erp_document_no=e["_erp"], erp_linked_by="manual" if e["_erp"] else None)
            if db.scalar(select(Movement.id).where(Movement.slip_no == m.slip_no)):
                m.slip_no = f"{m.slip_no}-{e['id'][:4]}"
            if kind in ("opening", "receipt", "issue", "adjustment"):
                s = store(e["site"], e["storage"])
                m.store_id = s.id
                m.store_delta_ml = -volume if kind == "issue" else volume
            if kind in ("issue", "outside"):
                a = asset(e["asset"], e["ownership"])
                m.dest_type, m.asset_id, m.asset_delta_ml = "asset", a.id, abs(volume)
            if kind == "outside":
                m.station_id = station(e["station"]).id
                m.authorised_ml = e.get("authorised")
            db.add(m)
            added += 1
        db.commit()
    print(f"Imported {added} records ({skipped} already there or not needed)")
    return 0


def seed_demo(_args) -> int:
    from datetime import datetime
    from . import demo
    from .main import create_app
    result = demo.seed(create_app(run_jobs=False))
    expires = datetime.fromtimestamp(result["tablet_code_expires"] / 1000, settings.timezone)
    print("Demo data ready.\n")
    print(f"Admin app:     user {result['admin'][0]}  password {result['admin'][1]}")
    print(f"Office:        user {result['office'][0]}  password {result['office'][1]}")
    print(f"Station login: user {result['station'][0]}  password {result['station'][1]}")
    print("Storekeeper PINs (tablet):")
    for name, pin, store in result["keepers"]:
        print(f"  {name:16} {pin}  ({store})")
    print(f"\nTablet setup code for KDW-FUEL1: {result['tablet_code']}  (until {expires:%d %b %H:%M})")
    print("More codes: admin app > Setup > Stores > KDW-FUEL1 > Set up a tablet.")
    return 0


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(prog="assetfuel")
    sub = parser.add_subparsers(dest="command", required=True)
    p = sub.add_parser("create-admin", help="Create an admin or office account")
    p.add_argument("--username", required=True)
    p.add_argument("--name", required=True)
    p.add_argument("--email")
    p.add_argument("--role", choices=("admin", "office"), default="admin")
    p.add_argument("--password", help="Leave out to be asked (safer: not kept in shell history)")
    p.set_defaults(func=create_admin)
    sub.add_parser("bc-sync", help="Read locations and diesel ledger entries from Business Central now").set_defaults(func=bc_sync)
    sub.add_parser("run-checks", help="Run the time-based alert rules now").set_defaults(func=run_checks)
    sub.add_parser("seed-demo", help="Fill a NEW, empty database with demo data to try the flows").set_defaults(func=seed_demo)
    p = sub.add_parser("import-legacy", help="Copy entries from the old server's SQLite file")
    p.add_argument("path")
    p.set_defaults(func=import_legacy)
    args = parser.parse_args(argv)
    init_engine(settings.database_url)
    create_all()
    return args.func(args)


if __name__ == "__main__":
    raise SystemExit(main())
