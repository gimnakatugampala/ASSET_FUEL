"""Link to Business Central 2019 (BC 14) on-premises through OData V4.

The BC administrator publishes pages as web services:
  * Location List (page 15)       -> service name BC_LOCATIONS_SERVICE (default AF_Locations)
  * Item Ledger Entries (page 38) -> service name BC_LEDGER_SERVICE (default AF_ItemLedger)
  * Purchase Lines (page 518)     -> BC_PURCHASE_LINES_SERVICE (optional, read: open diesel POs)
  * Item Journal (page 40)        -> BC_DRAFT_SERVICE (optional, the only write: draft lines)

The address and sign-in come from bclink.py: an admin types them in the admin web app
(Setup > Dynamics), or they are set as BC_* environment variables.

By default nothing is written to Business Central. With draft lines switched on, each slip
is added as an unposted line in one journal batch; the office checks and posts it in BC.
Matching rule: the office types the Asset Fuel slip number into External Document No.
(or uses it as Document No.) when posting the GIN or GRN. A posted entry with that
number marks the slip Posted. Entries without a slip number are matched only when
exactly one pending slip has the same location, date and litres ("probable").
"""
from __future__ import annotations

import json
import os
import re
import threading
import xml.etree.ElementTree as ET
from contextlib import contextmanager
from datetime import datetime, timezone
from decimal import Decimal, InvalidOperation
from urllib.parse import quote, urlsplit, urlunsplit

import requests
from sqlalchemy import func, select
from sqlalchemy.orm import Session

from . import alerts, bclink
from .bclink import BcLink
from .config import settings
from .ledger import effective_ml, litres, next_revision, touch
from .models import Alert, BcDraft, BcEntry, ExpectedDelivery, JobState, Location, Movement, Store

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
    "j_external_document_no": "External_Document_No",
}
# Extra journal fields, e.g. a vehicle dimension: {"Shortcut_Dimension_2_Code": "asset"}
DRAFT_EXTRA = json.loads(os.environ.get("BC_DRAFT_EXTRA", "{}") or "{}")
ENTRY_TYPES = {"issue": os.environ.get("BC_DRAFT_ISSUE_TYPE", "Negative Adjmt."),
               "receipt": os.environ.get("BC_DRAFT_RECEIPT_TYPE", "Positive Adjmt.")}
FIELDS.update(json.loads(os.environ.get("BC_FIELDS", "{}") or "{}"))


class BcError(Exception):
    pass


class BcClient:
    def __init__(self, link: BcLink) -> None:
        if not link.enabled:
            raise BcError("The Dynamics link is switched off")
        if link.password is None:
            raise BcError("The saved Dynamics password can no longer be read, because the server's secret key changed. "
                          "Type the password again in Setup, Dynamics.")
        self.link = link
        self.base = link.base
        self.session = requests.Session()
        self.session.headers["Accept"] = "application/json"
        self._metadata: dict[str, dict[str, list[str] | None]] | None = None
        if link.auth == "ntlm":
            try:
                from requests_ntlm import HttpNtlmAuth  # optional dependency for Windows sign-in
            except ImportError as error:  # pragma: no cover
                raise BcError("Install requests_ntlm for Windows (NTLM) sign-in") from error
            self.session.auth = HttpNtlmAuth(link.username, link.password)
        else:
            # requests would send text as Latin-1; UTF-8 bytes at least reach the server unchanged.
            self.session.auth = (link.username.encode(), link.password.encode())
        if settings.bc_ca_bundle:
            self.session.verify = settings.bc_ca_bundle

    def _send(self, method: str, url: str, what: str = "", **kwargs) -> requests.Response:
        """One request. Raises BcError with a message an office user can act on."""
        if self.link.tenant and "tenant=" not in url:
            kwargs["params"] = {**(kwargs.get("params") or {}), "tenant": self.link.tenant}
        try:
            # A redirect is never followed: it could carry the sign-in to another address.
            response = self.session.request(method, url, timeout=(10, 60), allow_redirects=False, **kwargs)
        except requests.exceptions.SSLError as error:
            raise BcError("The Dynamics server's security certificate is not trusted by this server. "
                          "Ask IT for the company certificate (BC_CA_BUNDLE).") from error
        except requests.RequestException as error:
            raise BcError(f"Business Central could not be reached: {type(error).__name__}. "
                          "Check the server link, and that this server may reach it through the firewall.") from error
        code = response.status_code
        if code < 300:
            return response
        if code < 400:
            raise BcError("The Dynamics server sent us to another address. Check the server link (http or https).")
        if code == 401:
            offered = response.headers.get("WWW-Authenticate", "").lower()
            if self.link.auth == "basic" and "basic" not in offered and ("ntlm" in offered or "negotiate" in offered):
                raise BcError("Business Central refused the sign-in: this server wants a Windows user. "
                              "Choose Windows user as the sign-in type.")
            if self.link.auth == "ntlm" and "basic" in offered and "ntlm" not in offered and "negotiate" not in offered:
                raise BcError("Business Central refused the sign-in: this server wants a Dynamics user. "
                              "Choose Dynamics user as the sign-in type.")
            raise BcError("Business Central refused the sign-in. Check the user name and the password or web service key.")
        message = ""
        try:
            message = str(response.json().get("error", {}).get("message", ""))[:300]
        except (ValueError, AttributeError):
            pass
        if code == 403:
            raise BcError(f"The Dynamics user has no permission for {what or 'this'}. {message}".strip())
        if code == 404:
            raise BcError(f"{what[:1].upper()}{what[1:]} was not found. {message}".strip() if what else "Not found in Business Central")
        if code == 405:
            raise BcError("OData V4 web services are switched off on the Dynamics server. Ask IT to switch them on.")
        raise BcError(f"Business Central returned HTTP {code} for {what or 'a request'}. {message}".strip())

    @staticmethod
    def _json(response: requests.Response) -> dict:
        try:
            data = response.json() if response.content else {}
        except ValueError:
            data = None
        if not isinstance(data, dict):
            raise BcError("The server link answered, but not as Dynamics web services do. Check the link with IT.")
        return data

    def _next(self, link: str | None) -> str | None:
        """BC can name itself by an internal host in paging links. Stay on the address we were given."""
        if not link:
            return None
        base, following = urlsplit(self.base), urlsplit(link)
        return urlunsplit((base.scheme, base.netloc, following.path, following.query, ""))

    def get_all(self, service: str, params: dict[str, str]) -> list[dict]:
        url: str | None = f"{self.base}/{quote(service)}"
        rows: list[dict] = []
        while url and len(rows) < 20_000:
            data = self._json(self._send("GET", url, f"web service '{service}'", params=params))
            rows.extend(data.get("value", []))
            url, params = self._next(data.get("@odata.nextLink")), {}
        return rows

    def post(self, service: str, body: dict) -> dict:
        return self._json(self._send("POST", f"{self.base}/{quote(service)}", f"the draft line in '{service}'", json=body))

    def companies(self) -> list[str]:
        data = self._json(self._send("GET", f"{self.link.root}/Company", "the company list"))
        return [str(row["Name"]) for row in data.get("value", []) if row.get("Name")]

    def metadata(self) -> dict[str, dict[str, list[str] | None]]:
        """{service: {field: allowed values, or None when any text or number goes}} from $metadata."""
        if self._metadata is None:
            if not self.link.root:
                self._metadata = {}
                return self._metadata
            response = self._send("GET", f"{self.link.root}/$metadata", "the web service description",
                                  headers={"Accept": "application/xml"})
            try:
                self._metadata = _read_metadata(response.content)
            except ET.ParseError as error:
                raise BcError("The web service description from Dynamics could not be read") from error
        return self._metadata


def _read_metadata(xml: bytes) -> dict[str, dict[str, list[str] | None]]:
    root = ET.fromstring(xml)
    tag = lambda e: e.tag.rsplit("}", 1)[-1]
    enums: dict[str, list[str]] = {}
    types: dict[str, dict[str, str]] = {}
    sets: dict[str, str] = {}
    for e in root.iter():
        if tag(e) == "EnumType":
            enums[e.get("Name", "")] = [m.get("Name", "") for m in e if tag(m) == "Member"]
        elif tag(e) == "EntityType":
            types[e.get("Name", "")] = {p.get("Name", ""): p.get("Type", "") for p in e if tag(p) == "Property"}
        elif tag(e) == "EntitySet":
            sets[e.get("Name", "")] = e.get("EntityType", "").rsplit(".", 1)[-1]
    return {name: {f: enums.get(t.rsplit(".", 1)[-1]) for f, t in types.get(kind, {}).items()} for name, kind in sets.items()}


def _decode(value) -> str:
    """Some versions send option values as names: 'Negative_x0020_Adjmt_x002E_' is 'Negative Adjmt.'"""
    return re.sub(r"_x([0-9A-Fa-f]{4})_", lambda m: chr(int(m.group(1), 16)), str(value or "")).strip()


def _option(allowed: list[str] | None, value: str) -> str:
    """The spelling this BC version wants for an option value."""
    plain = lambda v: re.sub(r"[^a-z0-9]", "", _decode(v).lower())
    return next((a for a in allowed or [] if plain(a) == plain(value)), value)


def _quoted(value: str) -> str:
    return "'" + value.replace("'", "''") + "'"


def _ml(value) -> int:
    try:
        return int((Decimal(str(value)) * 1000).to_integral_value())
    except (InvalidOperation, ValueError):
        return 0


def sync_locations(db: Session, client: BcClient | None = None) -> int:
    link = bclink.load(db)
    client = client or BcClient(link)
    rows = client.get_all(link.locations_service, {})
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
    link = bclink.load(db)
    client = client or BcClient(link)
    state = db.get(JobState, "bc_ledger") or JobState(name="bc_ledger", cursor="0")
    db.add(state)
    last = int(state.cursor or 0)
    f = FIELDS
    since = f" and {f['posting_date']} ge {link.go_live.isoformat()}" if link.go_live else ""
    flt = f"{f['item_no']} eq {_quoted(link.item_no)}{since} and {f['entry_no']} gt {last}"
    rows = client.get_all(link.ledger_service, {"$filter": flt, "$orderby": f["entry_no"]})
    added = 0
    for row in rows:
        entry_no = int(row.get(f["entry_no"], 0) or 0)
        if not entry_no or db.get(BcEntry, entry_no):
            continue
        entry = BcEntry(entry_no=entry_no, posting_date=str(row.get(f["posting_date"], ""))[:10],
                        entry_type=_decode(row.get(f["entry_type"]))[:40], document_no=str(row.get(f["document_no"], "")).strip(),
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


DOCUMENT_NO_LENGTH = 20  # Code[20] in BC


def document_no(slip_no: str) -> str:
    """The slip number as BC can hold it. A longer one keeps its end, where the running number is."""
    return slip_no[-DOCUMENT_NO_LENGTH:]


def _slip_named(db: Session, entry: BcEntry) -> Movement | None:
    keys = {k.upper() for k in (entry.external_document_no, entry.document_no) if k}
    if not keys:
        return None
    m = db.scalar(select(Movement).where(func.upper(Movement.slip_no).in_(keys)))
    if m is None:
        for key in (k for k in keys if len(k) == DOCUMENT_NO_LENGTH):
            found = db.scalars(select(Movement).where(func.upper(Movement.slip_no).endswith(key, autoescape=True)).limit(2)).all()
            if len(found) == 1:
                return found[0]
    return m


def match_entry(db: Session, entry: BcEntry) -> None:
    m = _slip_named(db, entry)
    if m is not None:
        if m.erp_status != "posted":
            _mark_posted(db, m, entry, "slip")
        else:
            entry.movement_id, entry.match = m.id, "slip"
        expected = {"issue": -1, "receipt": 1}[m.kind] * effective_ml(db, m) if m.kind in ("issue", "receipt") else None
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


_running = threading.Lock()  # the timer and the "Read now" button must not write the same draft twice


@contextmanager
def paused():
    """Hold the timer and the "Read now" button while the link itself changes."""
    if not _running.acquire(timeout=5):
        raise BcError("Dynamics is being read right now. Try again in a minute.")
    try:
        yield
    finally:
        _running.release()


def run_sync(db: Session) -> dict:
    if not _running.acquire(blocking=False):
        return {"ok": False, "error": "Dynamics is being read right now. Look again in a minute."}
    try:
        return _run_sync(db)
    finally:
        _running.release()


def _run_sync(db: Session) -> dict:
    state = db.get(JobState, "bc") or JobState(name="bc")
    db.add(state)
    state.last_run_at = datetime.now(timezone.utc)
    db.commit()
    try:
        link = bclink.load(db)
        client = BcClient(link)
        locations = sync_locations(db, client)
        entries = sync_ledger(db, client)
        result = {"ok": True, "locations_changed": locations, "entries_added": entries}
        if link.orders_enabled:
            result["purchase_lines"] = sync_purchase_lines(db, client)
        if link.drafts_enabled:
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
    link = bclink.load(db)
    client = client or BcClient(link)
    f = FIELDS
    flt = (f"{f['po_document_type']} eq 'Order' and {f['po_type']} eq 'Item' and {f['po_no']} eq {_quoted(link.item_no)}"
           f" and {f['po_outstanding']} gt 0")
    rows = client.get_all(link.orders_service, {"$filter": flt})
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

def _draft_line(link: BcLink, m: Movement, line_no: int, quantity_ml: int, fields: dict[str, list[str] | None]) -> dict:
    f = FIELDS
    if m.kind == "issue":
        target = m.asset.code if m.asset else (m.dest_location_code or "")
        description = f"Fuel to {target}"
    else:
        description = f"Fuel received {m.reference}".strip()
    # The order matters: BC fills the description and unit when it takes the item number.
    body = {f["j_template"]: link.draft_template, f["j_batch"]: link.draft_batch, f["j_line_no"]: line_no,
            f["j_posting_date"]: m.occurred_at.astimezone(settings.timezone).date().isoformat(),
            f["j_entry_type"]: _option(fields.get(f["j_entry_type"]), ENTRY_TYPES[m.kind]),
            f["j_document_no"]: document_no(m.slip_no)}
    if f["j_external_document_no"] in fields:
        body[f["j_external_document_no"]] = m.slip_no[:35]
    body |= {f["j_item_no"]: link.item_no, f["j_description"]: description[:50],
             f["j_location"]: _store_location(m.store), f["j_quantity"]: quantity_ml / 1000}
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


def drafts_to_write(db: Session, link: BcLink) -> list[Movement]:
    kinds = [k for k in link.draft_kinds if k in ENTRY_TYPES]
    q = select(Movement).where(Movement.kind.in_(kinds), Movement.erp_status == "pending", Movement.purchase_id.is_(None),
                               ~Movement.id.in_(select(BcDraft.movement_id).where(BcDraft.status == "written")),
                               # A receipt against a purchase order is posted through the order in BC, not as a journal line.
                               ~Movement.id.in_(select(ExpectedDelivery.movement_id).where(ExpectedDelivery.movement_id.is_not(None))))
    if link.go_live:
        q = q.where(Movement.occurred_at >= datetime.combine(link.go_live, datetime.min.time(), settings.timezone))
    return list(db.scalars(q.order_by(Movement.occurred_at).limit(200)))


def write_drafts(db: Session, client: BcClient | None = None) -> dict:
    """Add each new slip as an unposted journal line. Lines already in the batch are not written twice."""
    link = bclink.load(db)
    client = client or BcClient(link)
    f = FIELDS
    todo = [(m, quantity) for m in drafts_to_write(db, link) if (quantity := effective_ml(db, m))]
    if not todo:
        return {"written": 0, "failed": 0}
    batch_filter = f"{f['j_template']} eq {_quoted(link.draft_template)} and {f['j_batch']} eq {_quoted(link.draft_batch)}"
    existing = client.get_all(link.draft_service, {"$filter": batch_filter})
    in_batch = {str(r.get(f["j_document_no"], "")).upper(): int(r.get(f["j_line_no"], 0) or 0) for r in existing}
    line_no = max([0] + [int(r.get(f["j_line_no"], 0) or 0) for r in existing])
    fields = client.metadata().get(link.draft_service, {})
    written = failed = 0
    for m, quantity in todo:
        draft = db.get(BcDraft, m.id) or BcDraft(movement_id=m.id)
        db.add(draft)
        draft.template, draft.batch = link.draft_template, link.draft_batch
        if document_no(m.slip_no).upper() in in_batch:
            draft.line_no, draft.status, draft.error = in_batch[document_no(m.slip_no).upper()], "written", ""
            written += 1
            db.commit()
            continue
        line_no += 10000
        try:
            saved = client.post(link.draft_service, _draft_line(link, m, line_no, quantity, fields))
            # BC has the last word on where the line went.
            draft.batch = str(saved.get(f["j_batch"]) or link.draft_batch)[:20]
            draft.line_no = int(saved.get(f["j_line_no"]) or line_no)
            draft.status, draft.error, draft.written_at = "written", "", datetime.now(timezone.utc)
            written += 1
        except BcError as error:
            draft.status, draft.error = "failed", str(error)[:250]
            failed += 1
            if "could not be reached" in str(error) or "refused the sign-in" in str(error):
                db.commit()
                break
        db.commit()  # one by one: a stop halfway must not forget a line that is already in BC
    return {"written": written, "failed": failed}


# ---------------------------------------------------------------- trying the link, and moving to another company

NEEDED = {
    "locations": ("location_code_field", "location_name_field"),
    "ledger": ("entry_no", "posting_date", "entry_type", "document_no", "item_no", "location_code", "quantity"),
    "orders": ("po_document_type", "po_document_no", "po_line_no", "po_type", "po_no", "po_location", "po_outstanding"),
    "drafts": ("j_template", "j_batch", "j_line_no", "j_posting_date", "j_entry_type", "j_document_no", "j_item_no",
               "j_description", "j_location", "j_quantity"),
}


def test_link(link: BcLink) -> dict:
    """Read a little through every web service the link needs. Writes nothing to BC."""
    steps: list[dict] = []
    companies: list[str] = []

    def step(name: str, ok: bool, message: str) -> bool:
        steps.append({"name": name, "ok": ok, "message": message})
        return ok

    def result() -> dict:
        return {"ok": all(s["ok"] for s in steps), "steps": steps, "companies": companies}

    client = BcClient(link)
    try:
        companies = client.companies()
    except BcError as error:
        step("Sign in", False, str(error))
        return result()
    step("Sign in", True, "The server answered and accepted the user")
    if not link.company:
        step("Company", False, "Choose the company")
        return result()
    if link.company not in companies:
        step("Company", False, f"There is no company called {link.company} for this user")
        return result()
    step("Company", True, link.company)
    try:
        metadata = client.metadata()
    except BcError:
        metadata = {}  # the reads below still tell whether each service works

    f = FIELDS
    services = [("locations", "Location list", link.locations_service, {"$top": "1"}),
                ("ledger", "Posted diesel entries", link.ledger_service,
                 {"$filter": f"{f['item_no']} eq {_quoted(link.item_no)}", "$top": "1"})]
    if link.orders_service:
        services.append(("orders", "Purchase orders", link.orders_service, {"$top": "1"}))
    if link.draft_service:
        services.append(("drafts", "Draft journal", link.draft_service, {
            "$filter": f"{f['j_template']} eq {_quoted(link.draft_template)} and {f['j_batch']} eq {_quoted(link.draft_batch)}",
            "$top": "1"}))
    for key, name, service, params in services:
        try:
            rows = client.get_all(service, params)
        except BcError as error:
            step(name, False, str(error))
            continue
        missing = [f[n] for n in NEEDED[key] if metadata.get(service) and f[n] not in metadata[service]]
        if missing:
            step(name, False, f"Web service '{service}' works but has no {', '.join(missing)}. Check it is the right page.")
        elif key == "ledger" and not rows:
            step(name, True, f"Works. There is no posted entry yet for item {link.item_no}: check the item number")
        elif key == "drafts":
            step(name, True, f"Can be opened (batch {link.draft_batch}). Permission to add lines shows with the first slip")
        else:
            step(name, True, "Can be read")
    return result()


def has_copied_data(db: Session) -> bool:
    return any(db.scalar(select(column).limit(1)) is not None
               for column in (BcEntry.entry_no, BcDraft.movement_id, ExpectedDelivery.id))


def read_again_from_start(db: Session) -> None:
    state = db.get(JobState, "bc_ledger")
    if state:
        state.cursor = "0"


def forget_company(db: Session, user_id: str | None) -> int:
    """Moving to another company (usually test to live): drop the copies of the old company's entries, and put
    slips that were matched to them back to waiting. Slips and stock never change. Slips the office linked by
    typing a document number stay linked."""
    freed = 0
    for m in db.scalars(select(Movement).where(Movement.erp_status == "posted", Movement.erp_entry_no.is_not(None))):
        m.erp_status, m.erp_document_no, m.erp_entry_no, m.erp_linked_by, m.erp_posted_at = "pending", None, None, None, None
        m.revision = next_revision(db)
        freed += 1
        for alert in db.scalars(select(Alert).where(Alert.rule == "slip_unposted", Alert.movement_id == m.id)):
            alert.dedupe_key = f"old:{alert.id}"
    for alert in db.scalars(select(Alert).where(Alert.rule.in_(("bc_missing_slip", "bc_mismatch")))):
        alerts.resolve(db, alert, user_id, "The Dynamics link was moved to another company")
        alert.dedupe_key = f"old:{alert.id}"  # the new company can have an entry with the same number
    for table in (BcDraft, BcEntry):
        for row in db.scalars(select(table)):
            db.delete(row)
    for d in db.scalars(select(ExpectedDelivery)):  # closed, not deleted, so tablets drop it too
        d.status, d.movement_id = "closed", None
        touch(db, d)
    read_again_from_start(db)
    db.flush()
    return freed
