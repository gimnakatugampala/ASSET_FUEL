"""Admin and office API: dashboard, records, approvals, setup, ERP status, reports.

Roles: `office` can see everything, link BC documents and export. Only `admin`
can approve, change setup, change settings or resolve alerts.
"""
from __future__ import annotations

import secrets
import uuid
from datetime import date, datetime, timedelta, timezone
from pathlib import Path

from fastapi import APIRouter, Depends, File, HTTPException, Query, UploadFile
from fastapi.responses import FileResponse, Response
from pydantic import BaseModel, Field
from sqlalchemy import func, or_, select
from sqlalchemy.orm import Session

from .. import alerts, bc, bclink, excel, health, labels, serialize, statement
from ..config import settings
from ..db import get_db
from ..deps import admin_user, current_user
from ..ledger import (DEFAULT_SETTINGS, TEXT_SETTINGS, all_settings, audit, content_hash, effective_ml, litres, make_adjustment, new_asset_code,
                      next_number, next_revision, find_asset_by_plate, normalise_plate, plate_digits, setting_float, store_stock_ml, touch)
from ..models import (BARREL_STATUSES, Alert, Asset, Barrel, BarrelEvent, Evidence, EvidenceRequest, AuditLog, BcConnection, BcDraft, BcEntry, CorrectionRequest, Device, EnrollCode, ExpectedDelivery, JobState, Location,
                      MeterReading, Movement, Photo, SensorReading, Setting, Signature, Station, StockCount, Store, User)
from ..security import encrypt, hash_pin, hash_secret, new_enroll_code, token_hash, validate_password

router = APIRouter(prefix="/api/v1/admin", tags=["admin"])

MAX_IMPORT = 5 * 1024 * 1024


def _get(db: Session, model, key, what: str):
    row = db.get(model, key)
    if row is None:
        raise HTTPException(404, f"{what} not found")
    return row


def _local_day_start(day: date) -> datetime:
    return datetime.combine(day, datetime.min.time(), settings.timezone).astimezone(timezone.utc)


def _range(start: date | None, end: date | None) -> tuple[datetime | None, datetime | None]:
    return (_local_day_start(start) if start else None, _local_day_start(end + timedelta(days=1)) if end else None)


def _ml(value: float | None) -> int | None:
    return None if value is None else int(round(value * 1000))


def _names(db: Session) -> dict[str, str]:
    return {u.id: u.name for u in db.scalars(select(User))}


# ---------------------------------------------------------------- dashboard

@router.get("/dashboard")
def dashboard(user: User = Depends(current_user), db: Session = Depends(get_db)):
    today = _local_day_start(datetime.now(settings.timezone).date())
    stores = []
    for s in db.scalars(select(Store).where(Store.active.is_(True)).order_by(Store.code)):
        given = db.scalar(select(func.coalesce(func.sum(Movement.litres_ml), 0)).where(
            Movement.store_id == s.id, Movement.kind == "issue", Movement.occurred_at >= today)) or 0
        received = db.scalar(select(func.coalesce(func.sum(Movement.litres_ml), 0)).where(
            Movement.store_id == s.id, Movement.kind == "receipt", Movement.occurred_at >= today)) or 0
        last_seen = db.scalar(select(func.max(Device.last_seen_at)).where(Device.store_id == s.id))
        stores.append({**serialize.store(s, store_stock_ml(db, s.id)), "given_today_ml": given,
                       "received_today_ml": received, "tablet_last_seen": serialize.dt_to_ms(last_seen) if last_seen else None})
    outside_today = db.scalar(select(func.coalesce(func.sum(Movement.litres_ml), 0)).where(
        Movement.kind == "outside", Movement.occurred_at >= today)) or 0
    open_counts = dict(db.execute(select(Alert.severity, func.count()).where(Alert.status == "open").group_by(Alert.severity)).all())
    names = _names(db)
    recent = db.scalars(select(Movement).order_by(Movement.received_at.desc()).limit(20)).all()
    return {
        "stores": stores,
        "outside_today_ml": outside_today,
        "alerts_open": {"high": open_counts.get("high", 0), "medium": open_counts.get("medium", 0), "low": open_counts.get("low", 0)},
        "counts_waiting": db.scalar(select(func.count()).select_from(StockCount).where(StockCount.status == "open")) or 0,
        "corrections_waiting": db.scalar(select(func.count()).select_from(CorrectionRequest).where(CorrectionRequest.status == "open")) or 0,
        "recent": [serialize.movement(m, names) for m in recent],
        "erp": _erp_status(db),
    }


# ---------------------------------------------------------------- movements

@router.get("/movements")
def list_movements(kind: str | None = None, store_id: str | None = None, asset_id: str | None = None,
                   erp_status: str | None = None, start: date | None = None, end: date | None = None,
                   q: str | None = Query(default=None, max_length=40), limit: int = Query(default=50, le=500),
                   offset: int = 0, user: User = Depends(current_user), db: Session = Depends(get_db)):
    query = _movement_query(kind, store_id, asset_id, erp_status, start, end, q)
    total = db.scalar(select(func.count()).select_from(query.subquery()))
    rows = db.scalars(query.order_by(Movement.occurred_at.desc()).limit(limit).offset(offset)).all()
    names = _names(db)
    return {"total": total, "items": [serialize.movement(m, names) for m in rows]}


def _movement_query(kind, store_id, asset_id, erp_status, start, end, q):
    query = select(Movement)
    if kind:
        query = query.where(Movement.kind.in_(kind.split(",")))
    if store_id:
        query = query.where(Movement.store_id == store_id)
    if asset_id:
        query = query.where(Movement.asset_id == asset_id)
    if erp_status:
        query = query.where(Movement.erp_status == erp_status)
    since, until = _range(start, end)
    if since:
        query = query.where(Movement.occurred_at >= since)
    if until:
        query = query.where(Movement.occurred_at < until)
    if q:
        like = f"%{q.strip().upper()}%"
        query = query.outerjoin(Asset, Movement.asset_id == Asset.id).where(or_(
            func.upper(Movement.slip_no).like(like), func.upper(Asset.plate).like(like),
            func.upper(Movement.reference).like(like), func.upper(Movement.dest_location_code).like(like)))
    return query


@router.get("/movements/{movement_id}")
def movement_detail(movement_id: str, user: User = Depends(current_user), db: Session = Depends(get_db)):
    m = _get(db, Movement, movement_id, "Entry")
    names = _names(db)
    linked = db.scalars(select(Movement).where(Movement.corrects_id == m.id).order_by(Movement.occurred_at)).all()
    return {
        "movement": serialize.movement(m, names),
        "asset": serialize.asset(m.asset) if m.asset else None,
        "corrections": [serialize.correction(c) for c in db.scalars(select(CorrectionRequest).where(CorrectionRequest.movement_id == m.id))],
        "adjustments": [serialize.movement(a, names) for a in linked],
        "alerts": [serialize.alert(a) for a in db.scalars(select(Alert).where(Alert.movement_id == m.id))],
        "bc_entries": [serialize.bc_entry(e) for e in db.scalars(select(BcEntry).where(BcEntry.movement_id == m.id))],
        "ocr_text": m.ocr_text,
        # A purchase and the delivery that received it point at each other.
        "purchase": serialize.movement(db.get(Movement, m.purchase_id), names) if m.purchase_id else None,
        "delivery": next((serialize.movement(r, names) for r in db.scalars(
            select(Movement).where(Movement.purchase_id == m.id))), None) if m.kind in ("purchase", "transfer") else None,
        "bought_at_store": m.device.store.code if m.kind == "purchase" and m.device and m.device.store else None,
    }


@router.get("/movements/{movement_id}/photo")
def movement_photo(movement_id: str, user: User = Depends(current_user), db: Session = Depends(get_db)):
    photo = _get(db, Photo, movement_id, "Photo")
    path = Path(photo.path)
    if not path.is_file():
        raise HTTPException(404, "The photo file is missing on the server")
    return FileResponse(path, media_type=photo.mime, headers={"Cache-Control": "private, max-age=86400"})


@router.get("/movements/{movement_id}/evidence")
def evidence_history(movement_id: str, user: User = Depends(current_user), db: Session = Depends(get_db)):
    """Everything kept as proof for one entry, oldest first. Nothing in it is ever replaced."""
    m = _get(db, Movement, movement_id, "Entry")
    names = _names(db)
    original = db.get(Photo, m.id)
    items = db.scalars(select(Evidence).where(Evidence.movement_id == m.id).order_by(Evidence.occurred_at)).all()
    asks = db.scalars(select(EvidenceRequest).where(EvidenceRequest.movement_id == m.id).order_by(EvidenceRequest.requested_at)).all()
    return {
        "original": {"has_photo": original is not None, "no_photo_reason": m.no_photo_reason, "read_litres_ml": m.read_litres_ml,
                     "read_reference": m.read_reference, "read_amount_cents": m.read_amount_cents,
                     "uploaded_at": serialize.dt_to_ms(original.uploaded_at) if original else None},
        "items": [serialize.evidence(e, names) for e in items],
        "requests": [{**serialize.evidence_request(r), "requested_by_name": names.get(r.requested_by or "")} for r in asks],
        "reviewed_at": serialize.dt_to_ms(m.evidence_reviewed_at) if m.evidence_reviewed_at else None,
        "reviewed_by_name": names.get(m.evidence_reviewed_by or ""),
    }


@router.get("/evidence/{evidence_id}/photo")
def evidence_photo(evidence_id: str, user: User = Depends(current_user), db: Session = Depends(get_db)):
    e = _get(db, Evidence, evidence_id, "Photo")
    if not e.path or not Path(e.path).is_file():
        raise HTTPException(404, "The photo has not reached the server yet")
    return FileResponse(e.path, media_type="image/jpeg", headers={"Cache-Control": "private, max-age=86400"})


class EvidenceAskIn(BaseModel):
    note: str = Field(min_length=2, max_length=250)


@router.post("/movements/{movement_id}/evidence-requests")
def ask_for_photo(movement_id: str, body: EvidenceAskIn, user: User = Depends(admin_user), db: Session = Depends(get_db)):
    """Ask the storekeeper for a (clearer) photo. It shows on the store's tablet until a photo is added."""
    m = _get(db, Movement, movement_id, "Entry")
    if db.scalar(select(EvidenceRequest.id).where(EvidenceRequest.movement_id == m.id, EvidenceRequest.status == "open")):
        raise HTTPException(400, "A photo was already asked for")
    r = EvidenceRequest(movement_id=m.id, note=body.note.strip(), requested_by=user.id, revision=next_revision(db))
    db.add(r)
    audit(db, user.id, "evidence.requested", m.slip_no, body.note)
    db.commit()
    return serialize.evidence_request(r)


@router.post("/movements/{movement_id}/evidence-reviewed")
def mark_evidence_reviewed(movement_id: str, body: EvidenceAskIn, user: User = Depends(admin_user), db: Session = Depends(get_db)):
    """The admin checked the photos and values. Closes the "no photo" and "changed by hand" alerts of this entry.
    Litres and stock are never changed by a review; that needs a correction."""
    m = _get(db, Movement, movement_id, "Entry")
    m.evidence_reviewed_by, m.evidence_reviewed_at = user.id, datetime.now(timezone.utc)
    for rule in ("no_photo", "reading_changed"):
        alerts.resolve_where(db, user.id, f"Evidence reviewed: {body.note}", rule=rule, movement_id=m.id)
    audit(db, user.id, "evidence.reviewed", m.slip_no, body.note)
    db.commit()
    return {"reviewed_at": serialize.dt_to_ms(m.evidence_reviewed_at)}


class ErpLinkIn(BaseModel):
    document_no: str = Field(default="", max_length=40)
    not_needed: bool = False
    note: str = Field(default="", max_length=200)


@router.get("/movements/{movement_id}/signatures/{role}")
def movement_signature(movement_id: str, role: str, user: User = Depends(current_user), db: Session = Depends(get_db)):
    signature = db.get(Signature, (movement_id, role))
    if signature is None:
        raise HTTPException(404, "No signature")
    return Response(signature.png, media_type="image/png", headers={"Cache-Control": "private, max-age=86400"})


@router.post("/movements/{movement_id}/erp")
def set_erp(movement_id: str, body: ErpLinkIn, user: User = Depends(current_user), db: Session = Depends(get_db)):
    """Office marks a slip as posted (with the BC document number) or as not needed in BC."""
    m = _get(db, Movement, movement_id, "Entry")
    if body.not_needed:
        m.erp_status, m.erp_linked_by = "not_needed", "manual"
        m.revision = next_revision(db)
        alerts.resolve_where(db, user.id, body.note or "Not needed in BC", rule="slip_unposted", movement_id=m.id)
    elif body.document_no.strip():
        bc.link_manually(db, m, body.document_no)
    else:
        raise HTTPException(400, "Enter the BC document number")
    audit(db, user.id, "erp.linked", m.slip_no, body.document_no or "not needed")
    db.commit()
    return serialize.movement(m)


# ---------------------------------------------------------------- ERP (Business Central)

def _erp_status(db: Session) -> dict:
    state = db.get(JobState, "bc")
    link = bclink.load(db)
    pending = db.scalar(select(func.count()).select_from(Movement).where(
        Movement.kind.in_(("issue", "receipt")), Movement.erp_status == "pending")) or 0
    missing = db.scalar(select(func.count()).select_from(BcEntry).where(BcEntry.movement_id.is_(None))) or 0
    drafted = db.scalar(select(func.count()).select_from(BcDraft).where(BcDraft.status == "written")) or 0
    draft_failed = db.scalar(select(func.count()).select_from(BcDraft).where(BcDraft.status == "failed")) or 0
    return {"enabled": link.enabled, "company": link.company, "go_live": link.go_live.isoformat() if link.go_live else None,
            "purchase_orders": link.orders_enabled, "drafts": link.drafts_enabled,
            "drafts_written": drafted, "drafts_failed": draft_failed,
            "draft_batch": f"{link.draft_template} / {link.draft_batch}" if link.drafts_enabled else "",
            "last_run_at": serialize.dt_to_ms(state.last_run_at) if state and state.last_run_at else None,
            "last_ok_at": serialize.dt_to_ms(state.last_ok_at) if state and state.last_ok_at else None,
            "last_error": state.last_error if state else "", "waiting": pending, "missing_in_app": missing}


@router.get("/erp")
def erp_overview(user: User = Depends(current_user), db: Session = Depends(get_db)):
    names = _names(db)
    waiting = db.scalars(select(Movement).where(Movement.kind.in_(("issue", "receipt")), Movement.erp_status == "pending")
                         .order_by(Movement.occurred_at).limit(200)).all()
    posted = db.scalars(select(Movement).where(Movement.erp_status == "posted")
                        .order_by(Movement.erp_posted_at.desc()).limit(100)).all()
    missing = db.scalars(select(BcEntry).where(BcEntry.movement_id.is_(None)).order_by(BcEntry.entry_no.desc()).limit(200)).all()
    drafts = {d.movement_id: d for d in db.scalars(select(BcDraft).where(BcDraft.movement_id.in_([m.id for m in waiting])))}
    deliveries = db.scalars(select(ExpectedDelivery).where(ExpectedDelivery.status != "closed")
                            .order_by(ExpectedDelivery.expected_date, ExpectedDelivery.document_no)).all()
    stores = {s.id: s.code for s in db.scalars(select(Store))}

    def waiting_row(m):
        row = serialize.movement(m, names)
        d = drafts.get(m.id)
        row["bc_draft"] = {"status": d.status, "line_no": d.line_no, "batch": d.batch, "error": d.error} if d else None
        return row
    return {"status": _erp_status(db), "waiting": [waiting_row(m) for m in waiting],
            "expected_deliveries": [{**serialize.expected_delivery(d), "store_code": stores.get(d.store_id or "")}
                                    for d in deliveries],
            "posted": [serialize.movement(m, names) for m in posted], "missing_in_app": [serialize.bc_entry(e) for e in missing]}


@router.post("/erp/sync")
def erp_sync(user: User = Depends(admin_user), db: Session = Depends(get_db)):
    result = bc.run_sync(db)
    alerts.run_periodic(db)
    db.commit()
    return {**result, "status": _erp_status(db)}


SERVICE = r"^[A-Za-z][A-Za-z0-9_]{0,59}$"


class ConnectionIn(BaseModel):
    """The Dynamics link as the admin typed it. An empty password keeps the saved one."""
    enabled: bool = True
    server_url: str = Field(min_length=4, max_length=500)
    company: str = Field(default="", max_length=120)
    auth: str = Field(default="basic", pattern="^(basic|ntlm)$")
    username: str = Field(min_length=1, max_length=120)
    password: str = Field(default="", max_length=250)
    item_no: str = Field(default="800052", min_length=1, max_length=20)
    locations_service: str = Field(default="AF_Locations", pattern=SERVICE)
    ledger_service: str = Field(default="AF_ItemLedger", pattern=SERVICE)
    read_orders: bool = False
    orders_service: str = Field(default="AF_PurchaseLines", pattern=SERVICE)
    send_drafts: bool = False
    draft_service: str = Field(default="AF_ItemJournal", pattern=SERVICE)
    draft_template: str = Field(default="ITEM", min_length=1, max_length=10)
    draft_batch: str = Field(default="ASSETFUEL", min_length=1, max_length=10)
    draft_issues: bool = True
    draft_receipts: bool = True
    go_live: date | None = None
    # Only when the company or server changes and entries were already copied: "fresh" or "keep".
    switch: str | None = Field(default=None, pattern="^(fresh|keep)$")


def _connection_out(db: Session) -> dict:
    row, link = db.get(BcConnection, 1), bclink.load(db)
    values = {k: getattr(row, k) for k in ConnectionIn.model_fields if row and hasattr(row, k)}
    if row is None:
        values = {"enabled": link.enabled, "server_url": link.root or link.base, "company": link.company, "auth": link.auth,
                  "username": link.username, "item_no": link.item_no,
                  "locations_service": link.locations_service or "AF_Locations", "ledger_service": link.ledger_service or "AF_ItemLedger",
                  "read_orders": bool(link.orders_service), "orders_service": link.orders_service or "AF_PurchaseLines",
                  "send_drafts": bool(link.draft_service), "draft_service": link.draft_service or "AF_ItemJournal",
                  "draft_template": link.draft_template or "ITEM", "draft_batch": link.draft_batch or "ASSETFUEL",
                  "draft_issues": not link.draft_kinds or "issue" in link.draft_kinds,
                  "draft_receipts": not link.draft_kinds or "receipt" in link.draft_kinds,
                  "go_live": link.go_live.isoformat() if link.go_live else ""}
    return {**values, "source": link.source, "has_password": bool(link.password), "password_lost": link.password is None,
            "password_survives_restart": settings.secret_key_is_set,
            "today": datetime.now(settings.timezone).date().isoformat()}


def _connection_row(db: Session, body: ConnectionIn) -> BcConnection:
    """A connection row from the form, not added to the database."""
    try:
        root, company, tenant = bclink.parse_address(body.server_url)
    except ValueError as error:
        raise HTTPException(400, str(error)) from error
    values = body.model_dump(exclude={"password", "server_url", "company", "go_live", "switch"})
    row = BcConnection(id=1, server_url=root, company=body.company.strip() or company, tenant=tenant,
                       go_live=body.go_live.isoformat() if body.go_live else "", **values)
    row.username, row.item_no = row.username.strip(), row.item_no.strip()
    if body.password:
        row.password_enc = encrypt(body.password)
        return row
    # The saved password only ever goes to the server and user it was typed for.
    saved = bclink.load(db)
    if not saved.password:
        raise HTTPException(400, "Type the password")
    if (saved.root.lower(), saved.username) != (root.lower(), row.username):
        raise HTTPException(400, "The server link or user name changed. Type the password again.")
    row.password_enc = encrypt(saved.password)
    return row


@router.get("/erp/connection")
def get_connection(user: User = Depends(admin_user), db: Session = Depends(get_db)):
    return _connection_out(db)


@router.post("/erp/connection/test")
def test_connection(body: ConnectionIn, user: User = Depends(admin_user), db: Session = Depends(get_db)):
    """Try the values in the form without saving them. Nothing is written to BC."""
    link = bclink.from_row(_connection_row(db, body))
    link.enabled = True
    db.rollback()  # do not hold the database while waiting for the other server
    return bc.test_link(link)


@router.put("/erp/connection")
def put_connection(body: ConnectionIn, user: User = Depends(admin_user), db: Session = Depends(get_db)):
    try:
        with bc.paused():
            return _save_connection(db, user, body)
    except bc.BcError as error:
        raise HTTPException(503, str(error)) from error


def _save_connection(db: Session, user: User, body: ConnectionIn) -> dict:
    new, old = _connection_row(db, body), bclink.load(db)
    if not new.company:
        raise HTTPException(400, "Choose the company")
    if new.send_drafts and not (new.draft_issues or new.draft_receipts):
        raise HTTPException(400, "Choose GIN, GRN or both to send as draft entries")
    if new.send_drafts and not new.go_live:
        new.go_live = datetime.now(settings.timezone).date().isoformat()  # never send the whole past by accident
    link = bclink.from_row(new)
    if old.base and old.base.lower() != link.base.lower() and bc.has_copied_data(db):
        if body.switch is None:
            raise HTTPException(409, f"The app already holds entries from {old.company or 'the old link'}. "
                                     "Is this a different company, or the same company at a new address?")
        if body.switch == "fresh":
            freed = bc.forget_company(db, user.id)
            audit(db, user.id, "erp.company_changed", new.company, f"{freed} slips waiting again")
    elif old.go_live != link.go_live and (link.go_live is None or (old.go_live and link.go_live < old.go_live)):
        bc.read_again_from_start(db)  # earlier entries were skipped until now
    new.updated_by = user.id
    db.merge(new)
    state = db.get(JobState, "bc")
    if state:
        state.last_error = ""
    audit(db, user.id, "erp.connection_saved", new.company,
          f"{new.server_url}, user {new.username}, {'on' if new.enabled else 'off'}, drafts {'on' if new.send_drafts else 'off'}"
          + (", new password" if body.password else ""))
    db.commit()
    return {**_connection_out(db), "status": _erp_status(db)}


class BcLinkIn(BaseModel):
    movement_id: str


@router.post("/erp/entries/{entry_no}/link")
def link_bc_entry(entry_no: int, body: BcLinkIn, user: User = Depends(current_user), db: Session = Depends(get_db)):
    entry = _get(db, BcEntry, entry_no, "BC entry")
    m = _get(db, Movement, body.movement_id, "Entry")
    m.erp_status, m.erp_document_no, m.erp_entry_no, m.erp_linked_by = "posted", entry.document_no, entry.entry_no, "manual"
    m.erp_posted_at = datetime.now(timezone.utc)
    m.revision = next_revision(db)
    entry.movement_id, entry.match = m.id, "manual"
    alerts.resolve_where(db, user.id, f"Linked to slip {m.slip_no}", rule="bc_missing_slip", bc_entry_no=entry.entry_no)
    alerts.resolve_where(db, user.id, f"Linked to {entry.document_no}", rule="slip_unposted", movement_id=m.id)
    audit(db, user.id, "erp.entry_linked", str(entry_no), m.slip_no)
    db.commit()
    return {"entry": serialize.bc_entry(entry), "movement": serialize.movement(m)}


# ---------------------------------------------------------------- assets

class AssetIn(BaseModel):
    kind: str = Field(pattern="^(vehicle|machine)$")
    plate: str = Field(min_length=2, max_length=40)
    asset_type: str = Field(default="", max_length=60)
    ownership: str = Field(default="company", pattern="^(company|rented)$")
    rental_supplier: str = Field(default="", max_length=120)
    tank_litres: float | None = Field(default=None, ge=0, le=20000)
    home_location_code: str | None = Field(default=None, max_length=20)
    fuel_card_no: str | None = Field(default=None, max_length=30)


class AssetPatch(BaseModel):
    plate: str | None = Field(default=None, min_length=2, max_length=40)
    asset_type: str | None = Field(default=None, max_length=60)
    ownership: str | None = Field(default=None, pattern="^(company|rented)$")
    rental_supplier: str | None = Field(default=None, max_length=120)
    tank_litres: float | None = Field(default=None, ge=0, le=20000)
    home_location_code: str | None = Field(default=None, max_length=20)
    fuel_card_no: str | None = Field(default=None, max_length=30)
    active: bool | None = None


def _card(value: str | None) -> str | None:
    return "".join(ch for ch in (value or "").upper() if ch.isalnum()) or None


def _check_card(db: Session, card: str | None, asset_id: str | None = None) -> str | None:
    card = _card(card)
    if card:
        other = db.scalar(select(Asset).where(Asset.fuel_card_no == card))
        if other is not None and other.id != asset_id:
            raise HTTPException(400, f"Fuel card {card} belongs to {other.plate}")
    return card


@router.get("/assets")
def list_assets(q: str | None = Query(default=None, max_length=40), kind: str | None = None, active: bool | None = None,
                user: User = Depends(current_user), db: Session = Depends(get_db)):
    query = select(Asset)
    if q:
        like = f"%{q.strip().upper()}%"
        query = query.where(or_(Asset.plate.like(like), Asset.code.like(like), Asset.plate_digits.like(f"%{q.strip()}%"),
                                Asset.fuel_card_no.like(f"%{_card(q) or '-'}%")))
    if kind:
        query = query.where(Asset.kind == kind)
    if active is not None:
        query = query.where(Asset.active.is_(active))
    rows = db.scalars(query.order_by(Asset.plate).limit(1000)).all()
    since = datetime.now(timezone.utc) - timedelta(days=30)
    totals = dict(db.execute(select(Movement.asset_id, func.sum(Movement.asset_delta_ml)).where(
        Movement.asset_id.is_not(None), Movement.occurred_at >= since).group_by(Movement.asset_id)).all())
    return [{**serialize.asset(a), "last_30_days_ml": totals.get(a.id, 0) or 0} for a in rows]


def _check_plate(db: Session, plate: str, asset_id: str | None = None) -> str:
    plate = normalise_plate(plate)
    other = find_asset_by_plate(db, plate)
    if other is not None and other.id != asset_id:
        raise HTTPException(400, f"{plate} is already registered as {other.code}")
    return plate


@router.post("/assets")
def create_asset(body: AssetIn, user: User = Depends(admin_user), db: Session = Depends(get_db)):
    plate = _check_plate(db, body.plate)
    a = Asset(code=new_asset_code(db, body.kind), kind=body.kind, plate=plate, plate_digits=plate_digits(plate),
              asset_type=body.asset_type.strip() or body.kind.title(), ownership=body.ownership,
              rental_supplier=body.rental_supplier.strip() if body.ownership == "rented" else "",
              tank_ml=_ml(body.tank_litres), home_location_code=(body.home_location_code or None),
              fuel_card_no=_check_card(db, body.fuel_card_no))
    db.add(a)
    touch(db, a)
    audit(db, user.id, "asset.created", a.code, plate)
    db.commit()
    return serialize.asset(a)


@router.patch("/assets/{asset_id}")
def update_asset(asset_id: str, body: AssetPatch, user: User = Depends(admin_user), db: Session = Depends(get_db)):
    a = _get(db, Asset, asset_id, "Vehicle or machine")
    changes = body.model_dump(exclude_unset=True)
    if "plate" in changes:
        a.plate = _check_plate(db, body.plate, a.id)
        a.plate_digits = plate_digits(a.plate)
    for name in ("asset_type", "ownership", "rental_supplier", "home_location_code", "active"):
        if name in changes:
            setattr(a, name, changes[name])
    if "tank_litres" in changes:
        a.tank_ml = _ml(body.tank_litres)
    if "fuel_card_no" in changes:
        a.fuel_card_no = _check_card(db, body.fuel_card_no, a.id)
    if a.ownership == "company":
        a.rental_supplier = ""
    touch(db, a)
    audit(db, user.id, "asset.updated", a.code, ", ".join(changes))
    db.commit()
    return serialize.asset(a)


@router.post("/assets/import")
async def import_assets(file: UploadFile = File(...), user: User = Depends(admin_user), db: Session = Depends(get_db)):
    content = await file.read(MAX_IMPORT + 1)
    if len(content) > MAX_IMPORT:
        raise HTTPException(400, "The file is larger than 5 MB")
    name = file.filename or "upload.xlsx"
    if not name.lower().endswith((".xlsx", ".csv")):
        raise HTTPException(400, "Upload an Excel (.xlsx) or CSV file")
    try:
        result = excel.import_assets(db, name, content)
    except (ValueError, KeyError) as error:
        db.rollback()
        raise HTTPException(400, str(error)) from error
    except Exception as error:  # a damaged or unexpected file
        db.rollback()
        raise HTTPException(400, "This file could not be read. Save it again as .xlsx and retry.") from error
    audit(db, user.id, "asset.imported", name, f"{result['created']} new, {result['updated']} updated")
    db.commit()
    return result


@router.post("/stations/{station_id}/statement")
async def check_statement(station_id: str, start: date, end: date, file: UploadFile = File(...),
                          user: User = Depends(admin_user), db: Session = Depends(get_db)):
    """Match a station's statement (Excel or CSV) with the receipts recorded in the app for those dates."""
    station = _get(db, Station, station_id, "Station")
    content = await file.read(MAX_IMPORT + 1)
    if len(content) > MAX_IMPORT:
        raise HTTPException(400, "The file is larger than 5 MB")
    name = file.filename or "statement.xlsx"
    if not name.lower().endswith((".xlsx", ".csv")):
        raise HTTPException(400, "Upload an Excel (.xlsx) or CSV file")
    try:
        lines = statement.read_lines(name, content)
    except ValueError as error:
        raise HTTPException(400, str(error)) from error
    except Exception as error:
        raise HTTPException(400, "This file could not be read. Save it again as .xlsx and retry.") from error
    result = statement.check(db, station, lines, start, end)
    audit(db, user.id, "station.statement_checked", station.name,
          f"{len(lines)} lines, {len(result['not_recorded'])} not recorded, {len(result['not_on_statement'])} not on statement")
    db.commit()
    return result


@router.get("/assets/template.xlsx")
def asset_template(user: User = Depends(current_user)):
    return Response(excel.template(), media_type="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                    headers={"Content-Disposition": 'attachment; filename="asset-fuel-vehicles-template.xlsx"'})


@router.get("/assets/{asset_id}/history")
def asset_history(asset_id: str, start: date | None = None, end: date | None = None,
                  user: User = Depends(current_user), db: Session = Depends(get_db)):
    a = _get(db, Asset, asset_id, "Vehicle or machine")
    query = select(Movement).where(Movement.asset_id == a.id)
    since, until = _range(start, end)
    if since:
        query = query.where(Movement.occurred_at >= since)
    if until:
        query = query.where(Movement.occurred_at < until)
    rows = db.scalars(query.order_by(Movement.occurred_at.desc()).limit(500)).all()
    names = _names(db)
    return {"asset": serialize.asset(a), "total_ml": sum(m.asset_delta_ml for m in rows),
            "from_stores_ml": sum(m.asset_delta_ml for m in rows if m.kind == "issue"),
            "outside_ml": sum(m.asset_delta_ml for m in rows if m.kind == "outside"),
            "movements": [serialize.movement(m, names) for m in rows]}


class LabelsIn(BaseModel):
    asset_ids: list[str] = Field(default_factory=list, max_length=500)
    unprinted_only: bool = False


@router.post("/assets/labels.pdf")
def asset_labels(body: LabelsIn, user: User = Depends(admin_user), db: Session = Depends(get_db)):
    if body.unprinted_only:
        rows = db.scalars(select(Asset).where(Asset.active.is_(True), Asset.label_printed_at.is_(None)).order_by(Asset.plate)).all()
    else:
        rows = db.scalars(select(Asset).where(Asset.id.in_(body.asset_ids)).order_by(Asset.plate)).all()
    if not rows:
        raise HTTPException(400, "Choose at least one vehicle or machine")
    pdf = labels.label_sheet(list(rows))
    now = datetime.now(timezone.utc)
    for a in rows:
        a.label_printed_at, a.label_printed_by = now, user.name
        touch(db, a)
    audit(db, user.id, "asset.labels_printed", f"{len(rows)} labels")
    db.commit()
    return Response(pdf, media_type="application/pdf",
                    headers={"Content-Disposition": f'attachment; filename="asset-fuel-labels-{excel.stamp()}.pdf"'})


# ---------------------------------------------------------------- locations, stations

class LocationIn(BaseModel):
    code: str = Field(min_length=2, max_length=20, pattern=r"^[A-Za-z0-9_\-]+$")
    name: str = Field(min_length=1, max_length=120)
    receives_barrels: bool = True


class LocationPatch(BaseModel):
    name: str | None = Field(default=None, max_length=120)
    active: bool | None = None
    receives_barrels: bool | None = None


@router.get("/locations")
def list_locations(user: User = Depends(current_user), db: Session = Depends(get_db)):
    return [serialize.location(l) for l in db.scalars(select(Location).order_by(Location.code))]


@router.post("/locations")
def create_location(body: LocationIn, user: User = Depends(admin_user), db: Session = Depends(get_db)):
    code = body.code.upper()
    if db.get(Location, code):
        raise HTTPException(400, f"Location {code} already exists")
    l = Location(code=code, name=body.name.strip(), receives_barrels=body.receives_barrels)
    db.add(l)
    touch(db, l)
    audit(db, user.id, "location.created", code)
    db.commit()
    return serialize.location(l)


@router.patch("/locations/{code}")
def update_location(code: str, body: LocationPatch, user: User = Depends(admin_user), db: Session = Depends(get_db)):
    l = _get(db, Location, code.upper(), "Location")
    if body.active is False and l.active:
        blockers = health.location_blockers(db, l.code)
        if blockers:
            raise HTTPException(409, "This location cannot be switched off yet. " + " ".join(blockers))
    for name, value in body.model_dump(exclude_unset=True).items():
        setattr(l, name, value)
    touch(db, l)
    audit(db, user.id, "location.updated", l.code)
    db.commit()
    return serialize.location(l)


class StationIn(BaseModel):
    name: str = Field(min_length=2, max_length=120)
    branch: str = Field(default="", max_length=120)
    bc_vendor_no: str = Field(default="", max_length=30)
    active: bool = True


@router.get("/stations")
def list_stations(user: User = Depends(current_user), db: Session = Depends(get_db)):
    return [serialize.station(s) for s in db.scalars(select(Station).order_by(Station.name))]


@router.post("/stations")
def create_station(body: StationIn, user: User = Depends(admin_user), db: Session = Depends(get_db)):
    s = Station(**body.model_dump())
    db.add(s)
    touch(db, s)
    audit(db, user.id, "station.created", s.name)
    db.commit()
    return serialize.station(s)


@router.patch("/stations/{station_id}")
def update_station(station_id: str, body: StationIn, user: User = Depends(admin_user), db: Session = Depends(get_db)):
    s = _get(db, Station, station_id, "Station")
    for name, value in body.model_dump().items():
        setattr(s, name, value)
    touch(db, s)
    audit(db, user.id, "station.updated", s.name)
    db.commit()
    return serialize.station(s)


# ---------------------------------------------------------------- stores and tablets

class StoreIn(BaseModel):
    code: str = Field(min_length=2, max_length=20, pattern=r"^[A-Za-z0-9_\-]+$")
    name: str = Field(min_length=1, max_length=120)
    location_code: str
    bc_location_code: str | None = Field(default=None, max_length=20)
    fuel: str = Field(default="Diesel", max_length=40)
    capacity_litres: float | None = Field(default=None, ge=0, le=500000)
    opening_litres: float = Field(default=0, ge=0, le=500000)
    opening_date: date | None = None  # stock as at the start of this day; default now
    has_meter: bool = False  # the tank's pump has a litre meter the storekeeper reads
    barrel_mode: str = Field(default="litres", pattern="^(disposable|litres|tracked)$")


class StorePatch(BaseModel):
    name: str | None = Field(default=None, max_length=120)
    bc_location_code: str | None = Field(default=None, max_length=20)
    capacity_litres: float | None = Field(default=None, ge=0, le=500000)
    active: bool | None = None
    has_meter: bool | None = None
    barrel_mode: str | None = Field(default=None, pattern="^(disposable|litres|tracked)$")


@router.get("/stores")
def list_stores(user: User = Depends(current_user), db: Session = Depends(get_db)):
    out = []
    today = _local_day_start(datetime.now(settings.timezone).date())
    for s in db.scalars(select(Store).order_by(Store.code)):
        devices = db.scalars(select(Device).where(Device.store_id == s.id).order_by(Device.letter)).all()
        issued = -(db.scalar(select(func.coalesce(func.sum(Movement.store_delta_ml), 0)).where(
            Movement.store_id == s.id, Movement.kind == "issue", Movement.occurred_at >= today)) or 0)
        last = db.scalars(select(MeterReading).where(MeterReading.store_id == s.id)
                          .order_by(MeterReading.occurred_at.desc()).limit(1)).first()
        sensor = db.scalars(select(SensorReading).where(SensorReading.store_id == s.id)
                            .order_by(SensorReading.occurred_at.desc()).limit(1)).first()
        out.append({**serialize.store(s, store_stock_ml(db, s.id)), "issued_today_ml": issued,
                    "last_meter": serialize.meter(last) if last else None, "has_sensor": bool(s.sensor_key_hash),
                    "last_sensor": {"level_ml": sensor.level_ml, "occurred_at": serialize.dt_to_ms(sensor.occurred_at)} if sensor else None,
                    "devices": [{"id": d.id, "name": d.name, "letter": d.letter, "active": d.active,
                                 "last_seen_at": serialize.dt_to_ms(d.last_seen_at) if d.last_seen_at else None}
                                for d in devices]})
    return out


@router.post("/stores")
def create_store(body: StoreIn, user: User = Depends(admin_user), db: Session = Depends(get_db)):
    code = body.code.upper()
    if db.scalar(select(Store.id).where(Store.code == code)):
        raise HTTPException(400, f"Store {code} already exists")
    _get(db, Location, body.location_code.upper(), "Location")
    s = Store(code=code, name=body.name.strip(), location_code=body.location_code.upper(),
              bc_location_code=(body.bc_location_code or code).upper(), fuel=body.fuel,
              capacity_ml=_ml(body.capacity_litres), has_meter=body.has_meter, barrel_mode=body.barrel_mode)
    db.add(s)
    touch(db, s)
    db.flush()
    opening = _ml(body.opening_litres) or 0
    if opening:
        db.add(Movement(id=uuid.uuid4().hex, revision=next_revision(db), kind="opening", slip_no=f"OPN-{code}",
                        store_id=s.id, litres_ml=opening, store_delta_ml=opening, recorded_by=user.id,
                        occurred_at=_local_day_start(body.opening_date) if body.opening_date else datetime.now(timezone.utc),
                        erp_status="not_needed",
                        note="Opening stock", content_hash=content_hash({"opening": code, "ml": opening})))
    audit(db, user.id, "store.created", code, f"opening {litres(opening)} L")
    db.commit()
    return serialize.store(s, store_stock_ml(db, s.id))


@router.post("/stores/{store_id}/sensor-key")
def new_sensor_key(store_id: str, user: User = Depends(admin_user), db: Session = Depends(get_db)):
    """A new key for this tank's level sensor. Shown once; an older key stops working."""
    s = _get(db, Store, store_id, "Store")
    key = "afs_" + secrets.token_urlsafe(24)
    s.sensor_key_hash = token_hash(key)
    touch(db, s)
    audit(db, user.id, "store.sensor_key", s.code)
    db.commit()
    return {"key": key, "url": "/api/v1/sensor/readings"}


@router.delete("/stores/{store_id}/sensor-key")
def remove_sensor_key(store_id: str, user: User = Depends(admin_user), db: Session = Depends(get_db)):
    s = _get(db, Store, store_id, "Store")
    s.sensor_key_hash = None
    touch(db, s)
    audit(db, user.id, "store.sensor_key_removed", s.code)
    db.commit()
    return {"removed": True}


@router.get("/stores/{store_id}/sensor")
def sensor_readings(store_id: str, days: int = Query(default=3, ge=1, le=31), user: User = Depends(current_user),
                    db: Session = Depends(get_db)):
    """Sensor levels with the recorded stock at the same moment."""
    s = _get(db, Store, store_id, "Store")
    since = datetime.now(timezone.utc) - timedelta(days=days)
    rows = db.scalars(select(SensorReading).where(SensorReading.store_id == s.id, SensorReading.occurred_at >= since)
                      .order_by(SensorReading.occurred_at.desc()).limit(500)).all()
    return {"store": serialize.store(s, store_stock_ml(db, s.id)), "tolerance_ml": int(setting_float(db, "sensor_gap_litres") * 1000),
            "readings": [{"level_ml": r.level_ml, "occurred_at": serialize.dt_to_ms(r.occurred_at),
                          "recorded_ml": alerts._recorded_at(db, s.id, r.occurred_at)} for r in rows]}


@router.patch("/stores/{store_id}")
def update_store(store_id: str, body: StorePatch, user: User = Depends(admin_user), db: Session = Depends(get_db)):
    s = _get(db, Store, store_id, "Store")
    changes = body.model_dump(exclude_unset=True)
    if changes.get("active") is False and s.active:
        blockers = health.store_blockers(db, s)
        if blockers:
            raise HTTPException(409, "This store cannot be closed yet. " + " ".join(blockers))
    for name in ("name", "active", "has_meter", "barrel_mode"):
        if name in changes:
            setattr(s, name, changes[name])
    if "bc_location_code" in changes:
        s.bc_location_code = (body.bc_location_code or s.code).upper()
    if "capacity_litres" in changes:
        s.capacity_ml = _ml(body.capacity_litres)
    touch(db, s)
    audit(db, user.id, "store.updated", s.code, ", ".join(changes))
    db.commit()
    return serialize.store(s, store_stock_ml(db, s.id))


@router.get("/stores/{store_id}/close-check")
def store_close_check(store_id: str, user: User = Depends(current_user), db: Session = Depends(get_db)):
    """What must be cleared before this store can be closed. Empty means it can be closed now."""
    return {"blockers": health.store_blockers(db, _get(db, Store, store_id, "Store"))}


@router.get("/health")
def register_health(user: User = Depends(current_user), db: Session = Depends(get_db)):
    """Gaps in the register and in counting, before they turn into alerts."""
    return {"items": health.register_health(db)}


class TankLabelsIn(BaseModel):
    store_ids: list[str] = Field(min_length=1, max_length=100)


@router.post("/stores/labels.pdf")
def tank_labels(body: TankLabelsIn, user: User = Depends(admin_user), db: Session = Depends(get_db)):
    """QR labels to stick on each tank or pump, so the storekeeper scans which tank the fuel came from."""
    rows = db.scalars(select(Store).where(Store.id.in_(body.store_ids)).order_by(Store.code)).all()
    if not rows:
        raise HTTPException(400, "Choose at least one tank")
    audit(db, user.id, "store.labels_printed", ", ".join(s.code for s in rows))
    db.commit()
    return Response(labels.tank_sheet(list(rows)), media_type="application/pdf",
                    headers={"Content-Disposition": f'attachment; filename="asset-fuel-tank-labels-{excel.stamp()}.pdf"'})


@router.get("/stores/{store_id}/meters")
def store_meters(store_id: str, days: int = Query(default=30, ge=1, le=366), user: User = Depends(current_user),
                 db: Session = Depends(get_db)):
    """Pump meter readings of one tank, newest first, each with the litres pumped and issued on slips since the one before."""
    s = _get(db, Store, store_id, "Store")
    since = datetime.now(timezone.utc) - timedelta(days=days)
    rows = db.scalars(select(MeterReading).where(MeterReading.store_id == s.id, MeterReading.occurred_at >= since)
                      .order_by(MeterReading.occurred_at)).all()
    first = rows[0] if rows else None
    prev = db.scalars(select(MeterReading).where(MeterReading.store_id == s.id, MeterReading.occurred_at < first.occurred_at)
                      .order_by(MeterReading.occurred_at.desc()).limit(1)).first() if first else None
    names = dict(db.execute(select(User.id, User.name)).all())
    out = []
    for r in rows:
        item = {**serialize.meter(r), "recorded_by_name": names.get(r.recorded_by, "")}
        if prev is not None:
            issued = -(db.scalar(select(func.coalesce(func.sum(Movement.store_delta_ml), 0)).where(
                Movement.store_id == s.id, Movement.kind == "issue",
                Movement.occurred_at > prev.occurred_at, Movement.occurred_at <= r.occurred_at)) or 0)
            item.update(pumped_ml=r.reading_ml - prev.reading_ml, issued_ml=issued)
        out.append(item)
        prev = r
    out.reverse()
    return {"store": serialize.store(s, store_stock_ml(db, s.id)), "readings": out,
            "tolerance_ml": int(float(all_settings(db).get("meter_gap_litres", "5")) * 1000)}


# ---------------------------------------------------------------- barrel register

class BarrelsIn(BaseModel):
    store_id: str
    count: int = Field(default=1, ge=1, le=200)
    note: str = Field(default="", max_length=120)


@router.get("/barrels")
def list_barrels(store_id: str | None = None, status: str | None = None, user: User = Depends(current_user),
                 db: Session = Depends(get_db)):
    query = select(Barrel).order_by(Barrel.code)
    if store_id:
        query = query.where(Barrel.store_id == store_id)
    if status:
        query = query.where(Barrel.status == status)
    pending = {e.barrel_id for e in db.scalars(select(BarrelEvent).where(BarrelEvent.state == "pending"))}
    return [{**serialize.barrel(b), "loss_pending": b.id in pending} for b in db.scalars(query)]


@router.post("/barrels")
def register_barrels(body: BarrelsIn, user: User = Depends(admin_user), db: Session = Depends(get_db)):
    """New reusable barrels for a store, each with its own code. Print their labels next."""
    s = _get(db, Store, body.store_id, "Store")
    out = []
    for _ in range(body.count):
        while True:
            code = f"AF-B-{next_number(db, 'barrel'):06d}"
            if not db.scalar(select(Barrel.id).where(Barrel.code == code)):
                break
        b = Barrel(code=code, store_id=s.id, note=body.note.strip())
        db.add(b)
        touch(db, b)
        out.append(b)
    if s.barrel_mode != "tracked":
        s.barrel_mode = "tracked"
        touch(db, s)
    audit(db, user.id, "barrel.registered", s.code, f"{body.count} barrel(s)")
    db.commit()
    return [serialize.barrel(b) for b in out]


@router.get("/barrels/{barrel_id}")
def barrel_detail(barrel_id: str, user: User = Depends(current_user), db: Session = Depends(get_db)):
    b = _get(db, Barrel, barrel_id, "Barrel")
    names = _names(db)
    events = db.scalars(select(BarrelEvent).where(BarrelEvent.barrel_id == b.id).order_by(BarrelEvent.occurred_at.desc())).all()
    return {"barrel": serialize.barrel(b), "events": [serialize.barrel_event(e, names) for e in events]}


class BarrelPatch(BaseModel):
    status: str
    note: str = Field(min_length=2, max_length=250)
    site_code: str | None = None


@router.post("/barrels/{barrel_id}/status")
def set_barrel_status(barrel_id: str, body: BarrelPatch, user: User = Depends(admin_user), db: Session = Depends(get_db)):
    """The admin sets a status directly, e.g. disposed, or found again after a loss."""
    b = _get(db, Barrel, barrel_id, "Barrel")
    if body.status not in BARREL_STATUSES:
        raise HTTPException(400, "Unknown status")
    site = _get(db, Location, body.site_code.upper(), "Site") if body.site_code else None
    db.add(BarrelEvent(barrel_id=b.id, from_status=b.status, to_status=body.status, site_code=site.code if site else None,
                       note=body.note.strip(), state="approved", recorded_by=user.id, decided_by=user.id,
                       occurred_at=datetime.now(timezone.utc), decided_at=datetime.now(timezone.utc)))
    b.status, b.site_code = body.status, site.code if site else b.site_code
    touch(db, b)
    audit(db, user.id, "barrel.status", b.code, f"{body.status}: {body.note}")
    db.commit()
    return serialize.barrel(b)


class BarrelDecisionIn(BaseModel):
    note: str = Field(min_length=2, max_length=250)


def _barrel_loss(db: Session, event_id: str) -> BarrelEvent:
    e = _get(db, BarrelEvent, event_id, "Loss report")
    if e.state != "pending":
        raise HTTPException(400, "This report was already decided")
    return e


@router.post("/barrel-events/{event_id}/approve")
def approve_barrel_loss(event_id: str, body: BarrelDecisionIn, user: User = Depends(admin_user), db: Session = Depends(get_db)):
    """Marks the barrel lost. Fuel stock is unchanged: a fuel loss is a stock count or correction."""
    e = _barrel_loss(db, event_id)
    now = datetime.now(timezone.utc)
    e.state, e.decided_by, e.decided_at, e.decision_note = "approved", user.id, now, body.note.strip()
    e.barrel.status = "lost"
    touch(db, e.barrel)
    alerts.resolve_where(db, user.id, f"Loss approved: {body.note}", rule="barrel_lost", barrel_id=e.barrel_id)
    audit(db, user.id, "barrel.loss_approved", e.barrel.code, body.note)
    db.commit()
    return serialize.barrel(e.barrel)


@router.post("/barrel-events/{event_id}/reject")
def reject_barrel_loss(event_id: str, body: BarrelDecisionIn, user: User = Depends(admin_user), db: Session = Depends(get_db)):
    e = _barrel_loss(db, event_id)
    e.state, e.decided_by, e.decided_at, e.decision_note = "rejected", user.id, datetime.now(timezone.utc), body.note.strip()
    alerts.resolve_where(db, user.id, f"Loss rejected: {body.note}", rule="barrel_lost", barrel_id=e.barrel_id)
    audit(db, user.id, "barrel.loss_rejected", e.barrel.code, body.note)
    db.commit()
    return serialize.barrel(e.barrel)


class BarrelLabelsIn(BaseModel):
    barrel_ids: list[str] = Field(min_length=1, max_length=500)


@router.post("/barrels/labels.pdf")
def barrel_labels(body: BarrelLabelsIn, user: User = Depends(admin_user), db: Session = Depends(get_db)):
    rows = db.scalars(select(Barrel).where(Barrel.id.in_(body.barrel_ids)).order_by(Barrel.code)).all()
    if not rows:
        raise HTTPException(400, "Choose at least one barrel")
    now = datetime.now(timezone.utc)
    for b in rows:
        b.label_printed_at = now
    audit(db, user.id, "barrel.labels_printed", f"{len(rows)} labels")
    pdf = labels.barrel_sheet(list(rows))
    db.commit()
    return Response(pdf, media_type="application/pdf",
                    headers={"Content-Disposition": f'attachment; filename="asset-fuel-barrel-labels-{excel.stamp()}.pdf"'})


@router.post("/stores/{store_id}/enroll-code")
def enroll_code(store_id: str, user: User = Depends(admin_user), db: Session = Depends(get_db)):
    """A one-time code, valid 24 hours, typed once on a new tablet."""
    s = _get(db, Store, store_id, "Store")
    code = new_enroll_code()
    expires = datetime.now(timezone.utc) + timedelta(hours=24)
    db.add(EnrollCode(code_hash=token_hash(code), store_id=s.id, expires_at=expires, created_by=user.id))
    audit(db, user.id, "device.code_created", s.code)
    db.commit()
    return {"code": code, "store_code": s.code, "expires_at": serialize.dt_to_ms(expires)}


class DevicePatch(BaseModel):
    active: bool | None = None
    name: str | None = Field(default=None, max_length=80)


@router.patch("/devices/{device_id}")
def update_device(device_id: str, body: DevicePatch, user: User = Depends(admin_user), db: Session = Depends(get_db)):
    d = _get(db, Device, device_id, "Tablet")
    for name, value in body.model_dump(exclude_unset=True).items():
        setattr(d, name, value)
    audit(db, user.id, "device.updated", d.id, f"active={d.active}")
    db.commit()
    return {"id": d.id, "name": d.name, "letter": d.letter, "active": d.active}


# ---------------------------------------------------------------- people

PHONE = r"^(\+?[0-9 ]{7,20})?$"


class UserIn(BaseModel):
    name: str = Field(min_length=2, max_length=120)
    role: str = Field(pattern="^(admin|office|storekeeper)$")
    username: str | None = Field(default=None, max_length=80)
    email: str | None = Field(default=None, max_length=200)
    password: str | None = Field(default=None, max_length=200)
    pin: str | None = Field(default=None, max_length=6)
    store_id: str | None = None
    notify_email: bool = True
    phone: str | None = Field(default=None, max_length=30, pattern=PHONE)
    notify_text: bool = False


class UserPatch(BaseModel):
    name: str | None = Field(default=None, max_length=120)
    email: str | None = Field(default=None, max_length=200)
    password: str | None = Field(default=None, max_length=200)
    pin: str | None = Field(default=None, max_length=6)
    store_id: str | None = None
    active: bool | None = None
    notify_email: bool | None = None
    phone: str | None = Field(default=None, max_length=30, pattern=PHONE)
    notify_text: bool | None = None


def _apply_secrets(u: User, password: str | None, pin: str | None) -> None:
    try:
        if password:
            validate_password(password)
            u.password_hash = hash_secret(password)
        if pin:
            u.pin_hash = hash_pin(pin)
    except ValueError as error:
        raise HTTPException(400, str(error)) from error


@router.get("/users")
def list_users(user: User = Depends(current_user), db: Session = Depends(get_db)):
    return [serialize.user(u) for u in db.scalars(select(User).order_by(User.role, User.name))]


@router.post("/users")
def create_user(body: UserIn, user: User = Depends(admin_user), db: Session = Depends(get_db)):
    u = User(name=body.name.strip(), role=body.role, email=(body.email or None), notify_email=body.notify_email,
             phone=(body.phone or "").replace(" ", "") or None, notify_text=body.notify_text)
    if body.role == "storekeeper":
        if not body.pin:
            raise HTTPException(400, "Give the storekeeper a 4 to 6 digit PIN")
        if body.store_id:
            _get(db, Store, body.store_id, "Store")
        u.store_id = body.store_id
    else:
        username = (body.username or "").strip().lower()
        if not username or not body.password:
            raise HTTPException(400, "Admin and office accounts need a user name and a password")
        if db.scalar(select(User.id).where(User.username == username)):
            raise HTTPException(400, f"User name {username} is taken")
        u.username = username
    _apply_secrets(u, body.password if body.role != "storekeeper" else None, body.pin if body.role == "storekeeper" else None)
    db.add(u)
    touch(db, u)
    audit(db, user.id, "user.created", u.name, u.role)
    db.commit()
    return serialize.user(u)


@router.patch("/users/{user_id}")
def update_user(user_id: str, body: UserPatch, user: User = Depends(admin_user), db: Session = Depends(get_db)):
    u = _get(db, User, user_id, "Person")
    changes = body.model_dump(exclude_unset=True)
    if u.id == user.id and changes.get("active") is False:
        raise HTTPException(400, "You cannot switch off your own account")
    for name in ("name", "email", "active", "notify_email", "notify_text"):
        if name in changes:
            setattr(u, name, changes[name])
    if "phone" in changes:
        u.phone = (body.phone or "").replace(" ", "") or None
    if "store_id" in changes and u.role == "storekeeper":
        if body.store_id:
            _get(db, Store, body.store_id, "Store")
        u.store_id = body.store_id
    _apply_secrets(u, body.password if u.role != "storekeeper" else None, body.pin if u.role == "storekeeper" else None)
    touch(db, u)
    audit(db, user.id, "user.updated", u.name, ", ".join(k if k not in ("password", "pin") else f"new {k}" for k in changes))
    db.commit()
    return serialize.user(u)


# ---------------------------------------------------------------- alerts

@router.get("/alerts")
def list_alerts(status: str = "open", severity: str | None = None, rule: str | None = None,
                limit: int = Query(default=100, le=500), user: User = Depends(current_user), db: Session = Depends(get_db)):
    query = select(Alert)
    if status != "all":
        query = query.where(Alert.status == status)
    if severity:
        query = query.where(Alert.severity == severity)
    if rule:
        query = query.where(Alert.rule == rule)
    rank = {"high": 0, "medium": 1, "low": 2}
    rows = sorted(db.scalars(query.order_by(Alert.created_at.desc()).limit(limit)).all(),
                  key=lambda a: (a.status != "open", rank.get(a.severity, 3)))
    return {"rules": alerts.RULES, "items": [serialize.alert(a) for a in rows]}


class ResolveIn(BaseModel):
    note: str = Field(min_length=2, max_length=250)


@router.post("/alerts/{alert_id}/resolve")
def resolve_alert(alert_id: str, body: ResolveIn, user: User = Depends(admin_user), db: Session = Depends(get_db)):
    a = _get(db, Alert, alert_id, "Alert")
    alerts.resolve(db, a, user.id, body.note)
    audit(db, user.id, "alert.resolved", a.rule, body.note)
    db.commit()
    return serialize.alert(a)


# ---------------------------------------------------------------- stock counts

@router.get("/counts")
def list_counts(status: str | None = None, user: User = Depends(current_user), db: Session = Depends(get_db)):
    query = select(StockCount)
    if status:
        query = query.where(StockCount.status == status)
    rows = db.scalars(query.order_by(StockCount.occurred_at.desc()).limit(200)).all()
    out = []
    for c in rows:
        data = serialize.count(c)
        data["server_stock_ml"] = _stock_at(db, c.store_id, c.occurred_at)
        out.append(data)
    return out


@router.get("/counts/{count_id}")
def count_detail(count_id: str, user: User = Depends(current_user), db: Session = Depends(get_db)):
    c = _get(db, StockCount, count_id, "Stock count")
    names = _names(db)
    return {**serialize.count(c), "server_stock_ml": _stock_at(db, c.store_id, c.occurred_at),
            "counted_by_name": names.get(c.counted_by or ""), "store_name": c.store.name if c.store else ""}


def _stock_at(db: Session, store_id: str, when: datetime) -> int:
    return db.scalar(select(func.coalesce(func.sum(Movement.store_delta_ml), 0)).where(
        Movement.store_id == store_id, Movement.occurred_at <= when)) or 0


class DecisionIn(BaseModel):
    reason: str = Field(min_length=2, max_length=250)


@router.post("/counts/{count_id}/approve")
def approve_count(count_id: str, body: DecisionIn, user: User = Depends(admin_user), db: Session = Depends(get_db)):
    """Accept the counted litres: one adjustment brings the store to the count, as of the count time."""
    c = _get(db, StockCount, count_id, "Stock count")
    if c.status not in ("open", "recount"):
        raise HTTPException(400, "This count is already decided")
    difference = c.counted_ml - _stock_at(db, c.store_id, c.occurred_at)
    if difference:
        adj = make_adjustment(db, store_id=c.store_id, asset_id=None, store_delta_ml=difference, asset_delta_ml=0,
                              note=f"Count {c.slip_no} approved: {body.reason}", user_id=user.id)
        db.flush()
        c.adjustment_id = adj.id
    c.status, c.decided_by, c.decided_at, c.decision_reason = "approved", user.id, datetime.now(timezone.utc), body.reason
    c.revision = next_revision(db)
    alerts.resolve_where(db, user.id, f"Count approved: {body.reason}", count_id=c.id)
    audit(db, user.id, "count.approved", c.slip_no, f"adjustment {litres(difference)} L")
    db.commit()
    return {**serialize.count(c), "adjustment_ml": difference}


@router.post("/counts/{count_id}/recount")
def recount(count_id: str, body: DecisionIn, user: User = Depends(admin_user), db: Session = Depends(get_db)):
    c = _get(db, StockCount, count_id, "Stock count")
    if c.status != "open":
        raise HTTPException(400, "This count is already decided")
    c.status, c.decided_by, c.decided_at, c.decision_reason = "recount", user.id, datetime.now(timezone.utc), body.reason
    c.revision = next_revision(db)
    alerts.resolve_where(db, user.id, f"Recount asked: {body.reason}", count_id=c.id)
    audit(db, user.id, "count.recount", c.slip_no, body.reason)
    db.commit()
    return serialize.count(c)


# ---------------------------------------------------------------- corrections

@router.get("/corrections")
def list_corrections(status: str | None = "open", user: User = Depends(current_user), db: Session = Depends(get_db)):
    query = select(CorrectionRequest)
    if status and status != "all":
        query = query.where(CorrectionRequest.status == status)
    names = _names(db)
    rows = db.scalars(query.order_by(CorrectionRequest.requested_at.desc()).limit(200)).all()
    return [{**serialize.correction(c), "requested_by_name": names.get(c.requested_by or ""),
             "movement": serialize.movement(c.movement, names)} for c in rows]


@router.get("/corrections/{correction_id}")
def correction_detail(correction_id: str, user: User = Depends(current_user), db: Session = Depends(get_db)):
    c = _get(db, CorrectionRequest, correction_id, "Correction")
    names = _names(db)
    return {**serialize.correction(c), "requested_by_name": names.get(c.requested_by or ""),
            "effective_ml": effective_ml(db, c.movement), "movement": serialize.movement(c.movement, names)}


@router.post("/corrections/{correction_id}/approve")
def approve_correction(correction_id: str, body: DecisionIn, user: User = Depends(admin_user), db: Session = Depends(get_db)):
    cr = _get(db, CorrectionRequest, correction_id, "Correction")
    if cr.status != "open":
        raise HTTPException(400, "This correction is already decided")
    m = cr.movement
    change = cr.proposed_ml - effective_ml(db, m)
    store_delta = {"receipt": change, "issue": -change}.get(m.kind, 0)
    asset_delta = change if m.asset_id and m.kind in ("issue", "outside") else 0
    if change:
        adj = make_adjustment(db, store_id=m.store_id if store_delta else None, asset_id=m.asset_id if asset_delta else None,
                              store_delta_ml=store_delta, asset_delta_ml=asset_delta,
                              note=f"{m.slip_no} corrected to {litres(cr.proposed_ml)} L: {body.reason}",
                              user_id=user.id, corrects_id=m.id)
        db.flush()
        cr.adjustment_id = adj.id
    cr.status, cr.decided_by, cr.decided_at, cr.decision_note = "approved", user.id, datetime.now(timezone.utc), body.reason
    cr.revision = next_revision(db)
    alerts.resolve_where(db, user.id, f"Approved: {body.reason}", correction_id=cr.id)
    audit(db, user.id, "correction.approved", m.slip_no, f"{litres(change)} L")
    db.commit()
    return {**serialize.correction(cr), "change_ml": change}


@router.post("/corrections/{correction_id}/reject")
def reject_correction(correction_id: str, body: DecisionIn, user: User = Depends(admin_user), db: Session = Depends(get_db)):
    cr = _get(db, CorrectionRequest, correction_id, "Correction")
    if cr.status != "open":
        raise HTTPException(400, "This correction is already decided")
    cr.status, cr.decided_by, cr.decided_at, cr.decision_note = "rejected", user.id, datetime.now(timezone.utc), body.reason
    cr.revision = next_revision(db)
    alerts.resolve_where(db, user.id, f"Rejected: {body.reason}", correction_id=cr.id)
    audit(db, user.id, "correction.rejected", cr.movement.slip_no, body.reason)
    db.commit()
    return serialize.correction(cr)


# ---------------------------------------------------------------- settings

@router.get("/settings")
def get_settings(user: User = Depends(current_user), db: Session = Depends(get_db)):
    return {"values": all_settings(db), "defaults": DEFAULT_SETTINGS,
            "email_enabled": settings.email_enabled, "bc_enabled": bclink.load(db).enabled,
            "text_enabled": settings.text_enabled, "text_channel": settings.text_channel if settings.text_enabled else ""}


@router.put("/settings")
def put_settings(body: dict[str, str], user: User = Depends(admin_user), db: Session = Depends(get_db)):
    unknown = [k for k in body if k not in DEFAULT_SETTINGS]
    if unknown:
        raise HTTPException(400, f"Unknown setting: {', '.join(unknown)}")
    for key, value in body.items():
        value = str(value).strip()[:250]
        if key in TEXT_SETTINGS:
            value = value[:120]
        elif key == "quick_litres":
            parts = [p.strip() for p in value.split(",") if p.strip()]
            if not parts or len(parts) > 8 or not all(p.replace(".", "", 1).isdigit() for p in parts):
                raise HTTPException(400, "Quick litres: up to 8 numbers separated by commas")
            value = ",".join(parts)
        else:
            try:
                if float(value) < 0:
                    raise ValueError
            except ValueError as error:
                raise HTTPException(400, f"{key} must be a number of 0 or more") from error
        row = db.get(Setting, key) or Setting(key=key, value=value)
        row.value = value
        db.add(row)
    audit(db, user.id, "settings.changed", ", ".join(body))
    db.commit()
    return {"values": all_settings(db)}


# ---------------------------------------------------------------- reports

@router.get("/reports/consumption")
def consumption(start: date, end: date, group: str = Query(default="asset", pattern="^(asset|store|site|day|ownership|supplier|work_site|type)$"),
                user: User = Depends(current_user), db: Session = Depends(get_db)):
    since, until = _range(start, end)
    rows = db.scalars(select(Movement).where(Movement.kind.in_(("issue", "outside")), Movement.occurred_at >= since,
                                             Movement.occurred_at < until)).all()
    totals: dict[str, dict] = {}
    for m in rows:
        if group == "asset":
            if not m.asset:
                continue
            key, label = m.asset.id, m.asset.plate
            extra = {"kind": m.asset.kind, "ownership": m.asset.ownership, "rental_supplier": m.asset.rental_supplier}
        elif group == "store":
            if m.kind != "issue":
                continue
            key, label, extra = m.store_id, m.store.code if m.store else "?", {}
        elif group == "site":
            if m.dest_type != "site":
                continue
            key, label, extra = m.dest_location_code, m.dest_location_code, {}
        elif group == "ownership":
            if not m.asset:
                continue
            key = m.asset.ownership
            label, extra = ("Company" if key == "company" else "Rented"), {}
        elif group == "supplier":
            if not m.asset or m.asset.ownership != "rented":
                continue
            key = m.asset.rental_supplier or "(supplier not set)"
            label, extra = key, {}
        elif group == "work_site":
            # Barrels sent to a site count for that site; vehicles and machines for the site they work at.
            key = m.dest_location_code if m.dest_type == "site" else (m.work_site_code or "(not given)")
            label, extra = key, {}
        elif group == "type":
            if not m.asset:
                continue
            key = f"{m.asset.kind}:{m.asset.asset_type or ''}"
            label = m.asset.asset_type or ("Machine" if m.asset.kind == "machine" else "Vehicle")
            extra = {"kind": m.asset.kind}
        else:
            day = m.occurred_at.astimezone(settings.timezone).date().isoformat()
            key, label, extra = day, day, {}
        row = totals.setdefault(key, {"key": key, "label": label, "from_stores_ml": 0, "outside_ml": 0, "fills": 0, **extra})
        row["from_stores_ml" if m.kind == "issue" else "outside_ml"] += m.litres_ml
        row["fills"] += 1
    items = sorted(totals.values(), key=lambda r: -(r["from_stores_ml"] + r["outside_ml"]))
    return {"start": start.isoformat(), "end": end.isoformat(), "group": group, "items": items}


def _reading(text: str) -> float | None:
    try:
        value = float(text.replace(",", "").strip())
    except ValueError:
        return None
    return value if value > 0 else None


@router.get("/reports/efficiency")
def efficiency(start: date, end: date, user: User = Depends(current_user), db: Session = Depends(get_db)):
    """km per litre for vehicles and litres per hour for machines, only where the readings support it.

    Fills are taken in time order. The fuel of every fill after the first reading is set against the distance
    or hours between the first and last reading (fill to fill). An asset with fewer than 3 usable readings,
    or readings that go backwards, shows "insufficient data" with fuel issued only.
    """
    since, until = _range(start, end)
    rows = db.scalars(select(Movement).where(Movement.kind.in_(("issue", "outside")), Movement.asset_id.is_not(None),
                                             Movement.occurred_at >= since, Movement.occurred_at < until)
                      .order_by(Movement.occurred_at)).all()
    by_asset: dict[str, list[Movement]] = {}
    for m in rows:
        by_asset.setdefault(m.asset_id, []).append(m)
    items = []
    for fills in by_asset.values():
        asset = fills[0].asset
        total = sum(m.litres_ml for m in fills)
        read = [(m, _reading(m.reading)) for m in fills if _reading(m.reading) is not None]
        item = {"asset_id": asset.id, "plate": asset.plate, "kind": asset.kind, "asset_type": asset.asset_type,
                "ownership": asset.ownership, "fills": len(fills), "litres_ml": total, "readings": len(read),
                "value": None, "unit": "km/L" if asset.kind == "vehicle" else "L/h", "status": "insufficient"}
        values = [v for _, v in read]
        if len(read) >= 3 and all(b >= a for a, b in zip(values, values[1:])):
            span = values[-1] - values[0]
            fuel_l = sum(m.litres_ml for m, _ in read[1:]) / 1000
            if span > 0 and fuel_l > 0:
                item["value"] = round(span / fuel_l, 2) if asset.kind == "vehicle" else round(fuel_l / span, 2)
                item["span"] = span
                item["status"] = "ok"
        elif len(read) >= 2 and any(b < a for a, b in zip(values, values[1:])):
            item["status"] = "readings_backwards"
        items.append(item)
    # Compare each asset with others of the same type: more than 30% worse is worth a look.
    groups: dict[tuple, list[float]] = {}
    for i in items:
        if i["value"] is not None:
            groups.setdefault((i["kind"], i["asset_type"]), []).append(i["value"])
    for i in items:
        same = sorted(groups.get((i["kind"], i["asset_type"]), []))
        if i["value"] is None or len(same) < 3:
            continue
        median = same[len(same) // 2]
        i["type_median"] = median
        worse = i["value"] < median * 0.7 if i["kind"] == "vehicle" else i["value"] > median * 1.3
        if worse:
            i["status"] = "check"
    items.sort(key=lambda i: (i["status"] != "check", i["status"] == "insufficient", -i["litres_ml"]))
    return {"start": start.isoformat(), "end": end.isoformat(), "items": items}


@router.get("/reports/movements.xlsx")
def export_movements(start: date, end: date, store_id: str | None = None, kind: str | None = None,
                     user: User = Depends(current_user), db: Session = Depends(get_db)):
    query = _movement_query(kind, store_id, None, None, start, end, None)
    rows = db.scalars(query.order_by(Movement.occurred_at).limit(50_000)).all()
    audit(db, user.id, "report.exported", f"{start} to {end}", f"{len(rows)} rows")
    db.commit()
    return Response(excel.export_movements(list(rows)),
                    media_type="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                    headers={"Content-Disposition": f'attachment; filename="asset-fuel-{start}-to-{end}.xlsx"'})


@router.get("/audit")
def audit_log(limit: int = Query(default=100, le=500), user: User = Depends(admin_user), db: Session = Depends(get_db)):
    names = _names(db)
    rows = db.scalars(select(AuditLog).order_by(AuditLog.id.desc()).limit(limit)).all()
    return [{"at": serialize.dt_to_ms(r.at), "user": names.get(r.user_id or "", ""), "action": r.action,
             "subject": r.subject, "detail": r.detail} for r in rows]
