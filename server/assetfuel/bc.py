"""Link to Business Central 2019 (BC 14) on-premises through OData V4.

The BC administrator publishes pages as web services:
  * Location List (page 15)       -> service name BC_LOCATIONS_SERVICE (default AF_Locations)
  * Item Ledger Entries (page 38) -> service name BC_LEDGER_SERVICE (default AF_ItemLedger)
  * Purchase Lines (page 518)     -> BC_PURCHASE_LINES_SERVICE (optional, read: open diesel POs)
  * Item Journal (page 40)        -> BC_DRAFT_SERVICE (optional, the only write: draft lines)

By default nothing is written to Business Central. With BC_DRAFT_SERVICE set, each slip
is added as an unposted line in one journal batch; the office checks and posts it in BC.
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
from .models import BcDraft, BcEntry, ExpectedDelivery, JobState, Location, Movement, Store

FIELDS = {
    "entry_no": "Entry_No", "posting_date": "Posting_Date", "entry_type": "Entry_Type",
    "document_no": "Document_No", "external_document_no": "External_Document_No", "item_no": "Item_No",
    "description": "Description", "location_code": "Location_Code", "quantity": "Quantity",
    "location_code_field": "Code", "location_name_field": "Name",
    # Purchase Lines (page 518)
    "po_document_type": "Document_Type", "po_document_no": "Document_No", "po_line_no": "Line_No",
    "po_type": "Type", "po_no": "No", "po_vendor": "Buy_from_Vendor_No", "po_location": "Location_Code",
    "po_outstanding": "Outstanding_Quantity", "po_expected_date": "Expected_Receipt_Date",
    # Item Journal (page 40)
    "j_template": "Journal_Template_Name", "j_batch": "Journal_Batch_Name", "j_line_no": "Line_No",
    "j_posting_date": "Posting_Date", "j_entry_type": "Entry_Type", "j_document_no": "Document_No",
    "j_item_no": "Item_No", "j_description": "Description", "j_location": "Location_Code", "j_quantity": "Quantity",
}
# Extra journal fields, e.g. a vehicle dimension: {"Shortcut_Dimension_2_Code": "asset"}
DRAFT_EXTRA = json.loads(os.environ.get("BC_DRAFT_EXTRA", "{}") or "{}")
ENTRY_TYPES = {"issue": os.environ.get("BC_DRAFT_ISSUE_TYPE", "Negative Adjmt."),
               "receipt": os.environ.get("BC_DRAFT_RECEIPT_TYPE", "Positive Adjmt.")}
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

    def post(self, service: str, body: dict) -> dict:
        try:
            response = self.session.post(f"{self.base}/{quote(service)}", json=body, timeout=30)
        except requests.RequestException as error:
            raise BcError(f"Business Central could not be reached: {type(error).__name__}") from error
        if response.status_code >= 400:
            try:
                message = response.json().get("error", {}).get("message", "")
            except ValueError:
                message = ""
            raise BcError(f"Business Central refused the draft line (HTTP {response.status_code}) {message}".strip()[:240])
        return response.json() if response.content else {}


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
        result = {"ok": True, "locations_changed": locations, "entries_added": entries}
        if settings.bc_po_enabled:
            result["purchase_lines"] = sync_purchase_lines(db, client)
        if settings.bc_drafts_enabled:
            result["drafts"] = write_drafts(db, client)
        state = db.get(JobState, "bc")
        state.last_ok_at, state.last_error = datetime.now(timezone.utc), ""
        db.commit()
        return result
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


# ---------------------------------------------------------------- open purchase orders (read only)

def sync_purchase_lines(db: Session, client: BcClient | None = None) -> int:
    """Copy open diesel purchase order lines. Lines gone from BC (fully received or deleted) close."""
    client = client or BcClient()
    f = FIELDS
    flt = (f"{f['po_document_type']} eq 'Order' and {f['po_type']} eq 'Item' and {f['po_no']} eq '{settings.bc_item_no}'"
           f" and {f['po_outstanding']} gt 0")
    rows = client.get_all(settings.bc_purchase_lines_service, {"$filter": flt})
    stores = {_store_location(s).upper(): s for s in db.scalars(select(Store).where(Store.active.is_(True)))}
    seen: set[str] = set()
    changed = 0
    for row in rows:
        doc = str(row.get(f["po_document_no"], "") or "").strip()
        line = int(row.get(f["po_line_no"], 0) or 0)
        if not doc:
            continue
        key = f"{doc}/{line}"
        seen.add(key)
        location = str(row.get(f["po_location"], "") or "").strip().upper()
        store = stores.get(location)
        values = {"document_no": doc, "line_no": line, "vendor": str(row.get(f["po_vendor"], "") or "")[:120],
                  "location_code": location, "store_id": store.id if store else None,
                  "outstanding_ml": _ml(row.get(f["po_outstanding"], 0)),
                  "expected_date": str(row.get(f["po_expected_date"], "") or "")[:10]}
        if values["expected_date"].startswith("0001"):
            values["expected_date"] = ""
        d = db.get(ExpectedDelivery, key)
        if d is None:
            d = ExpectedDelivery(id=key, status="open", **values)
            db.add(d)
        elif all(getattr(d, k) == v for k, v in values.items()) and d.status != "closed":
            continue
        else:
            for k, v in values.items():
                setattr(d, k, v)
            if d.status == "closed":
                d.status = "open"
        d.fetched_at = datetime.now(timezone.utc)
        touch(db, d)
        changed += 1
    for d in db.scalars(select(ExpectedDelivery).where(ExpectedDelivery.status != "closed")):
        if d.id not in seen:
            d.status = "closed"
            touch(db, d)
            changed += 1
    db.commit()
    return changed


def use_expected_delivery(db: Session, m: Movement) -> None:
    """A receipt whose reference is an open PO for this store marks that PO line received in the app."""
    if m.kind != "receipt" or not m.reference:
        return
    d = db.scalar(select(ExpectedDelivery).where(
        func.upper(ExpectedDelivery.document_no) == m.reference.upper(), ExpectedDelivery.store_id == m.store_id,
        ExpectedDelivery.status == "open").order_by(ExpectedDelivery.line_no))
    if d is None:
        return
    d.status, d.movement_id = "received", m.id
    if m.expected_ml is None:
        m.expected_ml = d.outstanding_ml
    touch(db, d)


# ---------------------------------------------------------------- draft journal lines (write, off by default)

def _draft_line(m: Movement, line_no: int) -> dict:
    f = FIELDS
    quantity = abs(m.store_delta_ml) / 1000
    if m.kind == "issue":
        target = m.asset.code if m.asset else (m.dest_location_code or "")
        description = f"Fuel to {target}"
    else:
        description = f"Fuel received {m.reference}".strip()
    body = {f["j_template"]: settings.bc_draft_template, f["j_batch"]: settings.bc_draft_batch, f["j_line_no"]: line_no,
            f["j_posting_date"]: m.occurred_at.astimezone(settings.timezone).date().isoformat(),
            f["j_entry_type"]: ENTRY_TYPES[m.kind], f["j_document_no"]: m.slip_no,
            f["j_item_no"]: settings.bc_item_no, f["j_description"]: description[:50],
            f["j_location"]: _store_location(m.store), f["j_quantity"]: quantity}
    for field_name, source in DRAFT_EXTRA.items():
        if source == "asset":
            body[field_name] = m.asset.code if m.asset else ""
        elif source == "site":
            body[field_name] = m.dest_location_code or m.work_site_code or ""
        elif source == "work_site":
            body[field_name] = m.work_site_code or ""
        else:
            body[field_name] = source
    return body


def drafts_to_write(db: Session) -> list[Movement]:
    kinds = [k for k in settings.bc_draft_kinds if k in ENTRY_TYPES]
    q = select(Movement).where(Movement.kind.in_(kinds), Movement.erp_status == "pending",
                               ~Movement.id.in_(select(BcDraft.movement_id).where(BcDraft.status == "written")))
    if settings.bc_go_live:
        q = q.where(Movement.occurred_at >= datetime.combine(settings.bc_go_live, datetime.min.time(), settings.timezone))
    rows = db.scalars(q.order_by(Movement.occurred_at).limit(200)).all()
    # A receipt against a purchase order is posted through the order in BC, not as a journal line.
    po_receipts = set(db.scalars(select(ExpectedDelivery.movement_id).where(ExpectedDelivery.movement_id.is_not(None))))
    return [m for m in rows if m.id not in po_receipts and m.purchase_id is None]


def write_drafts(db: Session, client: BcClient | None = None) -> dict:
    """Add each new slip as an unposted journal line. Lines already in the batch are not written twice."""
    client = client or BcClient()
    f = FIELDS
    todo = drafts_to_write(db)
    if not todo:
        return {"written": 0, "failed": 0}
    batch_filter = (f"{f['j_template']} eq '{settings.bc_draft_template}' and "
                    f"{f['j_batch']} eq '{settings.bc_draft_batch}'")
    existing = client.get_all(settings.bc_draft_service, {"$filter": batch_filter})
    in_batch = {str(r.get(f["j_document_no"], "")).upper(): int(r.get(f["j_line_no"], 0) or 0) for r in existing}
    line_no = max([0] + list(in_batch.values()))
    written = failed = 0
    for m in todo:
        draft = db.get(BcDraft, m.id) or BcDraft(movement_id=m.id)
        db.add(draft)
        draft.template, draft.batch = settings.bc_draft_template, settings.bc_draft_batch
        if m.slip_no.upper() in in_batch:
            draft.line_no, draft.status, draft.error = in_batch[m.slip_no.upper()], "written", ""
            written += 1
            continue
        line_no += 10000
        try:
            client.post(settings.bc_draft_service, _draft_line(m, line_no))
            draft.line_no, draft.status, draft.error = line_no, "written", ""
            draft.written_at = datetime.now(timezone.utc)
            written += 1
        except BcError as error:
            draft.status, draft.error = "failed", str(error)[:250]
            failed += 1
            if "could not be reached" in str(error):
                break
    db.commit()
    return {"written": written, "failed": failed}
