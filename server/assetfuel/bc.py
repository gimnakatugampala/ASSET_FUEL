"""Read-only link to Business Central 2019 (BC 14) on-premises through OData V4.

The BC administrator publishes two pages as web services:
  * Location List (page 15)       -> service name BC_LOCATIONS_SERVICE (default AF_Locations)
  * Item Ledger Entries (page 38) -> service name BC_LEDGER_SERVICE (default AF_ItemLedger)

Nothing is ever written to Business Central from here.
Matching rule: the office types the Asset Fuel slip number into External Document No.
(or uses it as Document No.) when posting the GIN or GRN. A posted entry with that
number marks the slip Posted. Entries without a slip number are matched only when
exactly one pending slip has the same location, date and litres ("probable").
"""
from __future__ import annotations

import json
import os
from datetime import datetime, timezone
from decimal import Decimal, InvalidOperation
from urllib.parse import quote

import requests
from sqlalchemy import func, select
from sqlalchemy.orm import Session

from . import alerts
from .config import settings
from .ledger import litres, next_revision, touch
from .models import BcEntry, JobState, Location, Movement, Store

FIELDS = {
    "entry_no": "Entry_No", "posting_date": "Posting_Date", "entry_type": "Entry_Type",
    "document_no": "Document_No", "external_document_no": "External_Document_No", "item_no": "Item_No",
    "description": "Description", "location_code": "Location_Code", "quantity": "Quantity",
    "location_code_field": "Code", "location_name_field": "Name",
}
FIELDS.update(json.loads(os.environ.get("BC_FIELDS", "{}") or "{}"))


class BcError(Exception):
    pass


class BcClient:
    def __init__(self) -> None:
        if not settings.bc_enabled:
            raise BcError("Business Central link is switched off (BC_ODATA_BASE is empty)")
        self.base = settings.bc_odata_base.rstrip("/")
        self.session = requests.Session()
        self.session.headers["Accept"] = "application/json"
        if settings.bc_auth == "ntlm":
            try:
                from requests_ntlm import HttpNtlmAuth  # optional dependency for Windows sign-in
            except ImportError as error:  # pragma: no cover
                raise BcError("Install requests_ntlm for Windows (NTLM) sign-in") from error
            self.session.auth = HttpNtlmAuth(settings.bc_username, settings.bc_password)
        else:
            self.session.auth = (settings.bc_username, settings.bc_password)
        if settings.bc_ca_bundle:
            self.session.verify = settings.bc_ca_bundle

    def get_all(self, service: str, params: dict[str, str]) -> list[dict]:
        url = f"{self.base}/{quote(service)}"
        rows: list[dict] = []
        while url and len(rows) < 20_000:
            try:
                response = self.session.get(url, params=params, timeout=30)
            except requests.RequestException as error:
                raise BcError(f"Business Central could not be reached: {type(error).__name__}") from error
            if response.status_code == 401:
                raise BcError("Business Central refused the sign-in. Check the user name and web service key.")
            if response.status_code == 404:
                raise BcError(f"Web service '{service}' was not found. Check it is published.")
            if response.status_code >= 400:
                raise BcError(f"Business Central returned HTTP {response.status_code}")
            data = response.json()
            rows.extend(data.get("value", []))
            url, params = data.get("@odata.nextLink"), {}
        return rows


def _ml(value) -> int:
    try:
        return int((Decimal(str(value)) * 1000).to_integral_value())
    except (InvalidOperation, ValueError):
        return 0


def sync_locations(db: Session, client: BcClient | None = None) -> int:
    client = client or BcClient()
    rows = client.get_all(settings.bc_locations_service, {})
    changed = 0
    for row in rows:
        code = str(row.get(FIELDS["location_code_field"], "")).strip()
        name = str(row.get(FIELDS["location_name_field"], "")).strip() or code
        if not code:
            continue
        location = db.get(Location, code)
        if location is None:
            location = Location(code=code, name=name, from_bc=True)
            db.add(location)
        elif location.name == name and location.from_bc:
            continue
        location.name, location.from_bc = name, True
        touch(db, location)
        changed += 1
    db.commit()
    return changed


def sync_ledger(db: Session, client: BcClient | None = None) -> int:
    client = client or BcClient()
    state = db.get(JobState, "bc_ledger") or JobState(name="bc_ledger", cursor="0")
    db.add(state)
    last = db.scalar(select(func.max(BcEntry.entry_no))) or 0
    f = FIELDS
    flt = f"{f['item_no']} eq '{settings.bc_item_no}' and {f['entry_no']} gt {last}"
    rows = client.get_all(settings.bc_ledger_service, {"$filter": flt, "$orderby": f["entry_no"]})
    added = 0
    for row in rows:
        entry_no = int(row.get(f["entry_no"], 0) or 0)
        if not entry_no or db.get(BcEntry, entry_no):
            continue
        entry = BcEntry(entry_no=entry_no, posting_date=str(row.get(f["posting_date"], ""))[:10],
                        entry_type=str(row.get(f["entry_type"], "")), document_no=str(row.get(f["document_no"], "")).strip(),
                        external_document_no=str(row.get(f["external_document_no"], "") or "").strip(),
                        description=str(row.get(f["description"], "") or "")[:120],
                        location_code=str(row.get(f["location_code"], "") or "").strip(),
                        quantity_ml=_ml(row.get(f["quantity"], 0)))
        db.add(entry)
        db.flush()
        match_entry(db, entry)
        added += 1
    state.cursor = str(db.scalar(select(func.max(BcEntry.entry_no))) or 0)
    db.commit()
    return added


def _store_location(store: Store | None) -> str:
    return (store.bc_location_code or store.code) if store else ""


def _mark_posted(db: Session, m: Movement, entry: BcEntry, how: str) -> None:
    m.erp_status, m.erp_document_no, m.erp_entry_no, m.erp_linked_by = "posted", entry.document_no, entry.entry_no, how
    m.erp_posted_at = datetime.now(timezone.utc)
    m.revision = next_revision(db)
    entry.movement_id, entry.match = m.id, how
    alerts.resolve_where(db, None, f"Posted in BC as {entry.document_no}", rule="slip_unposted", movement_id=m.id)


def match_entry(db: Session, entry: BcEntry) -> None:
    keys = {k.upper() for k in (entry.external_document_no, entry.document_no) if k}
    m = None
    if keys:
        m = db.scalar(select(Movement).where(func.upper(Movement.slip_no).in_(keys)))
    if m is not None:
        if m.erp_status != "posted":
            _mark_posted(db, m, entry, "slip")
        else:
            entry.movement_id, entry.match = m.id, "slip"
        expected = m.store_delta_ml if m.kind in ("issue", "receipt") else None
        if expected is not None and (entry.quantity_ml != expected or entry.location_code.upper() != _store_location(m.store).upper()):
            alerts.raise_alert(db, "bc_mismatch", "medium", f"{m.slip_no} posted in BC with different details",
                               f"App: {litres(abs(expected))} L at {_store_location(m.store)}. BC {entry.document_no}: "
                               f"{litres(abs(entry.quantity_ml))} L at {entry.location_code}.",
                               str(entry.entry_no), movement_id=m.id, bc_entry_no=entry.entry_no)
        return
    # No slip number: try one unambiguous pending slip with the same place, day and litres.
    kind = "issue" if entry.quantity_ml < 0 else "receipt"
    stores = [s.id for s in db.scalars(select(Store)) if _store_location(s).upper() == entry.location_code.upper()]
    if not stores:
        entry.match = "none"
        return
    candidates = [c for c in db.scalars(select(Movement).where(
        Movement.kind == kind, Movement.erp_status == "pending", Movement.store_id.in_(stores),
        Movement.litres_ml == abs(entry.quantity_ml)))
        if c.occurred_at.astimezone(settings.timezone).date().isoformat() == entry.posting_date]
    if len(candidates) == 1:
        _mark_posted(db, candidates[0], entry, "probable")
    else:
        entry.match = "none"


def run_sync(db: Session) -> dict:
    state = db.get(JobState, "bc") or JobState(name="bc")
    db.add(state)
    state.last_run_at = datetime.now(timezone.utc)
    db.commit()
    try:
        client = BcClient()
        locations = sync_locations(db, client)
        entries = sync_ledger(db, client)
        state = db.get(JobState, "bc")
        state.last_ok_at, state.last_error = datetime.now(timezone.utc), ""
        db.commit()
        return {"ok": True, "locations_changed": locations, "entries_added": entries}
    except BcError as error:
        db.rollback()
        state = db.get(JobState, "bc")
        state.last_error = str(error)
        db.commit()
        return {"ok": False, "error": str(error)}


def link_manually(db: Session, m: Movement, document_no: str) -> None:
    m.erp_status, m.erp_document_no, m.erp_linked_by = "posted", document_no.strip(), "manual"
    m.erp_posted_at = datetime.now(timezone.utc)
    m.revision = next_revision(db)
    alerts.resolve_where(db, None, f"Linked to {document_no}", rule="slip_unposted", movement_id=m.id)
