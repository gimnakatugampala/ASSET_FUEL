"""Tablet API: enrolment, two-way sync, receipt photos, asset history."""
from __future__ import annotations

import base64
import binascii
import hashlib
import json
import re
from datetime import datetime, timedelta, timezone
from pathlib import Path

from fastapi import APIRouter, Depends, HTTPException, Request
from pydantic import BaseModel, Field
from sqlalchemy import func, or_, select
from sqlalchemy.orm import Session

from .. import alerts, bc, serialize
from ..config import settings
from ..db import get_db
from ..deps import current_device
from ..ledger import (all_settings, audit, content_hash, ms_to_dt, next_revision, store_stock_ml, touch)
from ..models import (BARREL_STATUSES, Asset, Barrel, BarrelEvent, CorrectionRequest, Evidence, EvidenceRequest, Device, ExpectedDelivery, EnrollCode, Location, MeterReading, Movement, Photo, Reprint,
                      Signature, Station, StockCount, Store, User)
from ..security import new_device_token, token_hash

router = APIRouter(prefix="/api/v1/tablet", tags=["tablet"])

ID = re.compile(r"^[a-f0-9]{32}$")
FINGERPRINT = re.compile(r"^([a-f0-9]{16})?$")
MAX_ML = 50_000_000  # 50,000 L: larger than any single delivery in the ledger
MAX_PHOTO = 4 * 1024 * 1024
MAX_SIGNATURE = 120 * 1024
SIGNATURE_ROLES = ("requested", "issued", "certified")
PNG = b"\x89PNG\r\n\x1a\n"
TABLET_SETTINGS = ("quick_litres", "max_issue_l_vehicle", "max_issue_l_machine", "refuel_hours", "meter_gap_litres", "dip_checks",
                   "slip_company_name", "slip_company_address")


class EnrollIn(BaseModel):
    code: str = Field(min_length=6, max_length=12)
    device_name: str = Field(default="Tablet", max_length=80)


class DipIn(BaseModel):
    seal: str = Field(max_length=20)
    litres_ml: int = Field(ge=0, le=1_000_000)


class MovementIn(BaseModel):
    id: str
    kind: str  # receipt | issue | outside | purchase | transfer
    slip_no: str = Field(min_length=3, max_length=40)
    occurred_at: int
    litres_ml: int = Field(gt=0, le=MAX_ML)
    recorded_by: str | None = None
    dest_type: str | None = None  # asset | site (issue)
    asset_id: str | None = None
    dest_location_code: str | None = None
    station_id: str | None = None
    reference: str = Field(default="", max_length=80)
    expected_ml: int | None = Field(default=None, ge=0, le=MAX_ML)
    authorised_ml: int | None = Field(default=None, ge=0, le=MAX_ML)
    reading: str = Field(default="", max_length=30)
    note: str = Field(default="", max_length=250)
    scan_method: str = Field(default="", max_length=10)
    plate_mismatch: bool = False
    requested_by_name: str = Field(default="", max_length=80)
    requested_by_title: str = Field(default="", max_length=40)
    certified_by_name: str = Field(default="", max_length=80)
    certified_by_title: str = Field(default="", max_length=40)
    signatures: dict[str, str] = Field(default_factory=dict)  # role -> base64 PNG
    amount_cents: int | None = Field(default=None, ge=0, le=10_000_000_000)
    receipt_date: str = Field(default="", max_length=30)
    receipt_plate: str = Field(default="", max_length=20)
    read_litres_ml: int | None = Field(default=None, ge=0, le=MAX_ML)
    read_reference: str = Field(default="", max_length=80)
    read_amount_cents: int | None = Field(default=None, ge=0, le=10_000_000_000)
    ocr_text: str = Field(default="", max_length=4000)
    no_photo_reason: str = Field(default="", max_length=200)
    photo_fingerprint: str = Field(default="", max_length=16)
    dest_store_id: str | None = None  # purchase or transfer: the store the fuel goes to
    purchase_id: str | None = None  # receipt: the purchase or transfer in transit that arrived
    store_id: str | None = None  # the tank it was issued from or received into (default: the tablet's own tank)
    work_site_code: str | None = None  # issue or outside fill: the site the vehicle or machine works at
    barrel_count: int | None = Field(default=None, ge=1, le=2000)  # purchase into barrels
    barrel_size_ml: int | None = Field(default=None, ge=1000, le=1_000_000)
    seal_from: str = Field(default="", max_length=20)
    seal_to: str = Field(default="", max_length=20)
    barrels_arrived: int | None = Field(default=None, ge=0, le=2000)  # receipt of a barrel batch
    seals_ok: bool | None = None
    seal_note: str = Field(default="", max_length=200)
    dips: list[DipIn] = Field(default_factory=list, max_length=20)


class CountIn(BaseModel):
    id: str
    slip_no: str = Field(min_length=3, max_length=40)
    occurred_at: int
    expected_ml: int = Field(ge=-MAX_ML, le=MAX_ML)
    counted_ml: int = Field(ge=0, le=MAX_ML)
    note: str = Field(default="", max_length=250)
    recorded_by: str | None = None
    store_id: str | None = None  # the tank counted


class MeterIn(BaseModel):
    id: str
    store_id: str
    reading_ml: int = Field(ge=0, le=100_000_000_000)
    occurred_at: int
    note: str = Field(default="", max_length=250)
    recorded_by: str | None = None


class BarrelEventIn(BaseModel):
    id: str
    barrel_id: str
    status: str
    site_code: str | None = None
    note: str = Field(default="", max_length=250)
    occurred_at: int
    recorded_by: str | None = None


class EvidenceIn(BaseModel):
    id: str
    movement_id: str
    request_id: str | None = None
    note: str = Field(default="", max_length=250)
    read_litres_ml: int | None = Field(default=None, ge=0, le=100_000_000)
    read_reference: str = Field(default="", max_length=80)
    read_amount_cents: int | None = Field(default=None, ge=0, le=100_000_000_00)
    ocr_text: str = Field(default="", max_length=4000)
    photo_fingerprint: str = Field(default="", max_length=16)
    occurred_at: int
    recorded_by: str | None = None


class CorrectionIn(BaseModel):
    id: str
    movement_id: str
    proposed_ml: int = Field(ge=0, le=MAX_ML)
    reason: str = Field(min_length=2, max_length=250)
    requested_at: int
    recorded_by: str | None = None


class ReprintIn(BaseModel):
    id: str
    slip_no: str = Field(max_length=40)
    occurred_at: int
    recorded_by: str | None = None


class SyncIn(BaseModel):
    cursor: int = 0
    movements: list[MovementIn] = Field(default_factory=list, max_length=200)
    counts: list[CountIn] = Field(default_factory=list, max_length=50)
    corrections: list[CorrectionIn] = Field(default_factory=list, max_length=50)
    reprints: list[ReprintIn] = Field(default_factory=list, max_length=200)
    meters: list[MeterIn] = Field(default_factory=list, max_length=50)
    barrel_events: list[BarrelEventIn] = Field(default_factory=list, max_length=200)
    evidence: list[EvidenceIn] = Field(default_factory=list, max_length=50)


class Rejected(Exception):
    pass


@router.post("/enroll")
def enroll(body: EnrollIn, db: Session = Depends(get_db)):
    code = db.get(EnrollCode, token_hash(body.code.strip().upper()))
    now = datetime.now(timezone.utc)
    if code is None or code.used or code.expires_at.replace(tzinfo=code.expires_at.tzinfo or timezone.utc) < now:
        raise HTTPException(400, "This setup code is wrong or has expired. Ask your supervisor for a new one.")
    store = db.get(Store, code.store_id)
    if store is None or not store.active:
        raise HTTPException(400, "This store is not active")
    # Letters are unique across the location, because a tablet issues from every tank there.
    used = {d.letter for d in db.scalars(select(Device).join(Store, Device.store_id == Store.id)
                                         .where(Store.location_code == store.location_code))}
    letter = next(l for l in "ABCDEFGHJKLMNPQRSTUVWXYZ" if l not in used)
    token, hashed = new_device_token()
    device = Device(store_id=store.id, name=body.device_name.strip() or "Tablet", letter=letter, token_hash=hashed)
    code.used = True
    db.add(device)
    db.flush()
    audit(db, code.created_by, "device.enrolled", device.id, f"{store.code} tablet {letter}")
    db.commit()
    return {"device_id": device.id, "token": token, "letter": letter, "store": serialize.store(store, store_stock_ml(db, store.id))}


def tanks(db: Session, device: Device) -> list[Store]:
    """Every active tank at the tablet's location. The tablet's own tank comes first."""
    home = device.store
    rows = db.scalars(select(Store).where(Store.location_code == home.location_code, Store.active.is_(True))
                      .order_by(Store.code)).all()
    return [home] + [s for s in rows if s.id != home.id]


def _tank(db: Session, device: Device, store_id: str | None) -> Store:
    if not store_id or store_id == device.store_id:
        return device.store
    tank = db.get(Store, store_id)
    if tank is None or not tank.active or tank.location_code != device.store.location_code:
        raise Rejected("This tank is not at this tablet's location")
    return tank


def _check_id(value: str) -> None:
    if not ID.match(value):
        raise Rejected("Invalid record ID")


def _user(db: Session, user_id: str | None, store: Store) -> User | None:
    if not user_id:
        return None
    u = db.get(User, user_id)
    if u is None or u.role != "storekeeper":
        raise Rejected("Unknown storekeeper")
    return u


def _signatures(data: MovementIn) -> dict[str, bytes]:
    images: dict[str, bytes] = {}
    for role, encoded in data.signatures.items():
        if role not in SIGNATURE_ROLES:
            raise Rejected("Unknown signature")
        try:
            png = base64.b64decode(encoded, validate=True)
        except (binascii.Error, ValueError) as error:
            raise Rejected("A signature could not be read") from error
        if not png.startswith(PNG) or len(png) > MAX_SIGNATURE:
            raise Rejected("A signature could not be read")
        images[role] = png
    return images


def _accept_movement(db: Session, device: Device, data: MovementIn) -> Movement | None:
    """Returns the new row, or None when the same record was already accepted."""
    _check_id(data.id)
    store = _tank(db, device, data.store_id)
    payload = data.model_dump()
    digest = content_hash(payload)
    existing = db.get(Movement, data.id)
    if existing is not None:
        if existing.content_hash == digest:
            return None
        raise Rejected(f"Slip {data.slip_no} was already uploaded with different details")
    if db.scalar(select(Movement.id).where(Movement.slip_no == data.slip_no)):
        raise Rejected(f"Slip number {data.slip_no} is already used")
    user = _user(db, data.recorded_by, store)
    images = _signatures(data)
    occurred = ms_to_dt(data.occurred_at)
    now = datetime.now(timezone.utc)
    if occurred > now + timedelta(minutes=10):
        raise Rejected("The tablet clock is ahead. Check the date and time on the tablet.")
    m = Movement(id=data.id, kind=data.kind, slip_no=data.slip_no, store_id=store.id, litres_ml=data.litres_ml,
                 reference=data.reference.strip(), reading=data.reading.strip(), note=data.note.strip(),
                 scan_method=data.scan_method, recorded_by=user.id if user else None, device_id=device.id,
                 occurred_at=occurred, received_at=now, content_hash=digest,
                 requested_by_name=data.requested_by_name.strip(), requested_by_title=data.requested_by_title.strip(),
                 certified_by_name=data.certified_by_name.strip(), certified_by_title=data.certified_by_title.strip(),
                 signed_roles=",".join(r for r in SIGNATURE_ROLES if r in images),
                 amount_cents=data.amount_cents, receipt_date=data.receipt_date.strip(),
                 receipt_plate=data.receipt_plate.strip().upper(), read_litres_ml=data.read_litres_ml,
                 read_reference=data.read_reference.strip(), read_amount_cents=data.read_amount_cents,
                 ocr_text=data.ocr_text, no_photo_reason=data.no_photo_reason.strip(),
                 photo_fingerprint=data.photo_fingerprint.lower())
    if not FINGERPRINT.match(m.photo_fingerprint):
        raise Rejected("The photo fingerprint could not be read")
    if data.work_site_code:
        if db.get(Location, data.work_site_code.upper()) is None:
            raise Rejected("Unknown work site")
        m.work_site_code = data.work_site_code.upper()
    if data.kind == "receipt":
        m.store_delta_ml = data.litres_ml
        m.expected_ml = data.expected_ml
        if data.purchase_id:
            purchase = db.get(Movement, data.purchase_id)
            if purchase is None or purchase.kind not in ("purchase", "transfer"):
                raise Rejected("Upload the purchase or transfer before its delivery")
            going_to = purchase.dest_store_id if purchase.kind == "transfer" else purchase.store_id
            if going_to != store.id:
                raise Rejected(f"{purchase.slip_no} is going to another store")
            if db.scalar(select(Movement.id).where(Movement.purchase_id == purchase.id)):
                raise Rejected(f"{purchase.slip_no} was already received")
            m.purchase_id = purchase.id
            if m.expected_ml is None:
                m.expected_ml = purchase.litres_ml
            if purchase.barrel_count:
                if data.barrels_arrived is None or data.seals_ok is None:
                    raise Rejected("Count the barrels and check the seals")
                m.barrels_arrived, m.seals_ok, m.seal_note = data.barrels_arrived, data.seals_ok, data.seal_note.strip()
                m.dips = json.dumps([{"seal": d.seal.strip().upper(), "litres_ml": d.litres_ml} for d in data.dips])
    elif data.kind == "issue":
        m.store_delta_ml = -data.litres_ml
        if data.dest_type == "asset":
            asset = db.get(Asset, data.asset_id or "")
            if asset is None:
                raise Rejected("Unknown vehicle or machine")
            m.dest_type, m.asset_id, m.asset_delta_ml = "asset", asset.id, data.litres_ml
        elif data.dest_type == "site":
            location = db.get(Location, data.dest_location_code or "")
            if location is None:
                raise Rejected("Unknown site")
            m.dest_type, m.dest_location_code = "site", location.code
        else:
            raise Rejected("Choose a vehicle, machine or site")
    elif data.kind == "outside":
        asset = db.get(Asset, data.asset_id or "")
        if asset is None:
            raise Rejected("Unknown vehicle or machine")
        if not data.reference.strip():
            raise Rejected("Enter the station receipt number")
        station = db.get(Station, data.station_id or "")
        if station is None:
            raise Rejected("Choose the filling station")
        m.dest_type, m.asset_id, m.asset_delta_ml = "asset", asset.id, data.litres_ml
        m.station_id, m.authorised_ml, m.plate_mismatch = station.id, data.authorised_ml, data.plate_mismatch
        m.duplicate_receipt = _receipt_used(db, station.id, m.reference)
        m.erp_status = "pending"
    elif data.kind == "purchase":
        if not data.reference.strip():
            raise Rejected("Enter the station receipt number")
        station = db.get(Station, data.station_id or "")
        if station is None:
            raise Rejected("Choose the filling station")
        destination = db.get(Store, data.dest_store_id or store.id)
        if destination is None or not destination.active:
            raise Rejected("Choose the store the fuel goes to")
        # Kept under the destination store, so its tablet sees the delivery coming. No stock change until received.
        m.store_id, m.station_id = destination.id, station.id
        m.duplicate_receipt = _receipt_used(db, station.id, m.reference)
        m.erp_status = "not_needed"  # BC gets the receipt (GRN) when it arrives
        if data.barrel_count:
            if not data.barrel_size_ml:
                raise Rejected("Enter the barrel size")
            m.barrel_count, m.barrel_size_ml = data.barrel_count, data.barrel_size_ml
            m.seal_from, m.seal_to = data.seal_from.strip().upper(), data.seal_to.strip().upper()
    elif data.kind == "transfer":
        destination = db.get(Store, data.dest_store_id or "")
        if destination is None or not destination.active:
            raise Rejected("Choose the store the fuel goes to")
        if destination.id == store.id:
            raise Rejected("Choose a different store to send the fuel to")
        # Leaves this store's stock now; enters the other store's stock when its tablet receives it.
        m.store_delta_ml = -data.litres_ml
        m.dest_type, m.dest_store_id = "store", destination.id
        m.erp_status = "pending"  # the office posts a transfer in BC
    else:
        raise Rejected("Unknown entry type")
    m.revision = next_revision(db)
    db.add(m)
    db.flush()
    for role, png in images.items():
        db.add(Signature(movement_id=m.id, role=role, png=png, sha256=hashlib.sha256(png).hexdigest()))
    db.flush()
    db.refresh(m)
    bc.use_expected_delivery(db, m)
    alerts.check_movement(db, m)
    return m


def _receipt_used(db: Session, station_id: str, reference: str) -> bool:
    return db.scalar(select(Movement.id).where(
        Movement.kind.in_(("outside", "purchase")), Movement.station_id == station_id,
        func.upper(Movement.reference) == reference.upper())) is not None


def _accept_count(db: Session, device: Device, data: CountIn) -> None:
    _check_id(data.id)
    digest = content_hash(data.model_dump())
    existing = db.get(StockCount, data.id)
    if existing is not None:
        if existing.content_hash != digest:
            raise Rejected(f"Count {data.slip_no} was already uploaded with different details")
        return
    user = _user(db, data.recorded_by, device.store)
    tank = _tank(db, device, data.store_id)
    c = StockCount(id=data.id, revision=next_revision(db), slip_no=data.slip_no, store_id=tank.id,
                   expected_ml=data.expected_ml, counted_ml=data.counted_ml, note=data.note.strip(),
                   counted_by=user.id if user else None, device_id=device.id, occurred_at=ms_to_dt(data.occurred_at),
                   content_hash=digest)
    db.add(c)
    db.flush()
    db.refresh(c)
    alerts.check_count(db, c)


def _accept_correction(db: Session, device: Device, data: CorrectionIn) -> None:
    _check_id(data.id)
    digest = content_hash(data.model_dump())
    existing = db.get(CorrectionRequest, data.id)
    if existing is not None:
        if existing.content_hash != digest:
            raise Rejected("This correction was already uploaded with different details")
        return
    movement = db.get(Movement, data.movement_id)
    if movement is None:
        raise Rejected("Upload the slip before its correction")
    if movement.kind not in ("receipt", "issue", "outside"):
        raise Rejected("This entry cannot be corrected from the tablet")
    user = _user(db, data.recorded_by, device.store)
    cr = CorrectionRequest(id=data.id, revision=next_revision(db), movement_id=movement.id, proposed_ml=data.proposed_ml,
                           reason=data.reason.strip(), requested_by=user.id if user else None,
                           requested_at=ms_to_dt(data.requested_at), content_hash=digest)
    db.add(cr)
    db.flush()
    db.refresh(cr)
    alerts.check_correction(db, cr)


def _accept_reprint(db: Session, device: Device, data: ReprintIn) -> None:
    _check_id(data.id)
    if db.get(Reprint, data.id):
        return
    user = _user(db, data.recorded_by, device.store)
    r = Reprint(id=data.id, slip_no=data.slip_no, printed_by=user.id if user else None, device_id=device.id,
                occurred_at=ms_to_dt(data.occurred_at))
    db.add(r)
    db.flush()
    alerts.check_reprint(db, r)


def _accept_meter(db: Session, device: Device, data: MeterIn) -> None:
    _check_id(data.id)
    digest = content_hash(data.model_dump())
    existing = db.get(MeterReading, data.id)
    if existing is not None:
        if existing.content_hash != digest:
            raise Rejected("This meter reading was already uploaded with different details")
        return
    tank = _tank(db, device, data.store_id)
    if not tank.has_meter:
        raise Rejected(f"{tank.code} is not set up with a pump meter")
    user = _user(db, data.recorded_by, device.store)
    r = MeterReading(id=data.id, revision=next_revision(db), store_id=tank.id, reading_ml=data.reading_ml,
                     note=data.note.strip(), recorded_by=user.id if user else None, device_id=device.id,
                     occurred_at=ms_to_dt(data.occurred_at), content_hash=digest)
    db.add(r)
    db.flush()
    db.refresh(r)
    alerts.check_meter(db, r)


def _accept_barrel_event(db: Session, device: Device, data: BarrelEventIn) -> None:
    _check_id(data.id)
    digest = content_hash(data.model_dump())
    existing = db.get(BarrelEvent, data.id)
    if existing is not None:
        if existing.content_hash != digest:
            raise Rejected("This barrel change was already uploaded with different details")
        return
    barrel = db.get(Barrel, data.barrel_id)
    if barrel is None or barrel.store_id not in {t.id for t in tanks(db, device)}:
        raise Rejected("This barrel belongs to another location")
    if data.status not in BARREL_STATUSES or data.status == "disposed":
        raise Rejected("Unknown barrel status")
    if barrel.status in ("lost", "disposed"):
        raise Rejected(f"{barrel.code} is already {barrel.status.replace('_', ' ')}")
    site = None
    if data.site_code:
        site = db.get(Location, data.site_code.upper())
        if site is None:
            raise Rejected("Unknown site")
    if data.status == "lost" and not data.note.strip():
        raise Rejected("Give a reason for a lost barrel")
    user = _user(db, data.recorded_by, device.store)
    e = BarrelEvent(id=data.id, barrel_id=barrel.id, from_status=barrel.status, to_status=data.status,
                    site_code=site.code if site else None, note=data.note.strip(), recorded_by=user.id if user else None,
                    device_id=device.id, occurred_at=ms_to_dt(data.occurred_at), content_hash=digest,
                    state="pending" if data.status == "lost" else "applied")
    db.add(e)
    if e.state == "applied":
        barrel.status = data.status
        barrel.site_code = site.code if site else (None if data.status in ("at_station", "empty") else barrel.site_code)
        touch(db, barrel)
    db.flush()
    if e.state == "pending":
        alerts.raise_alert(db, "barrel_lost", "medium", f"{barrel.code} reported lost",
                           f"Reported by {user.name if user else 'the tablet'}: {e.note}. Fuel stock is not changed. "
                           "Approve or reject it from the barrel page.", e.id, barrel_id=barrel.id, store_id=barrel.store_id)


def _own_movement(db: Session, device: Device, movement_id: str) -> Movement:
    m = db.get(Movement, movement_id)
    if m is None or (m.device_id != device.id and m.store_id not in {t.id for t in tanks(db, device)}):
        raise Rejected("Upload the entry before adding a photo to it")
    return m


def _accept_evidence(db: Session, device: Device, data: EvidenceIn) -> None:
    _check_id(data.id)
    digest = content_hash(data.model_dump())
    existing = db.get(Evidence, data.id)
    if existing is not None:
        if existing.content_hash != digest:
            raise Rejected("This photo was already uploaded with different details")
        return
    m = _own_movement(db, device, data.movement_id)
    fingerprint = data.photo_fingerprint.lower()
    if not FINGERPRINT.match(fingerprint):
        raise Rejected("The photo fingerprint could not be read")
    user = _user(db, data.recorded_by, device.store)
    db.add(Evidence(id=data.id, revision=next_revision(db), movement_id=m.id, request_id=data.request_id, note=data.note.strip(),
                    read_litres_ml=data.read_litres_ml, read_reference=data.read_reference.strip(),
                    read_amount_cents=data.read_amount_cents, ocr_text=data.ocr_text, photo_fingerprint=fingerprint,
                    recorded_by=user.id if user else None, device_id=device.id, occurred_at=ms_to_dt(data.occurred_at),
                    content_hash=digest))
    # Any open request for a photo of this entry is answered.
    for r in db.scalars(select(EvidenceRequest).where(EvidenceRequest.movement_id == m.id, EvidenceRequest.status == "open")):
        r.status, r.done_at, r.revision = "done", datetime.now(timezone.utc), next_revision(db)
    db.flush()
    alerts.check_evidence_fingerprint(db, m, fingerprint)


def _apply(db: Session, fn, device: Device, item, accepted: list, rejected: list) -> None:
    savepoint = db.begin_nested()
    try:
        fn(db, device, item)
        savepoint.commit()
        accepted.append(item.id)
    except Rejected as error:
        savepoint.rollback()
        rejected.append({"id": item.id, "reason": str(error)})


@router.post("/sync")
def sync(body: SyncIn, device: Device = Depends(current_device), db: Session = Depends(get_db)):
    accepted: list[str] = []
    rejected: list[dict] = []
    for item in sorted(body.movements, key=lambda x: x.occurred_at):
        _apply(db, _accept_movement, device, item, accepted, rejected)
    for item in body.counts:
        _apply(db, _accept_count, device, item, accepted, rejected)
    for item in body.corrections:
        _apply(db, _accept_correction, device, item, accepted, rejected)
    for item in body.reprints:
        _apply(db, _accept_reprint, device, item, accepted, rejected)
    for item in sorted(body.meters, key=lambda x: x.occurred_at):
        _apply(db, _accept_meter, device, item, accepted, rejected)
    for item in sorted(body.barrel_events, key=lambda x: x.occurred_at):
        _apply(db, _accept_barrel_event, device, item, accepted, rejected)
    for item in body.evidence:
        _apply(db, _accept_evidence, device, item, accepted, rejected)
    db.commit()

    cursor = body.cursor
    store = device.store
    tank_list = tanks(db, device)
    tank_ids = [t.id for t in tank_list]
    assets = db.scalars(select(Asset).where(Asset.revision > cursor)).all()
    locations = db.scalars(select(Location).where(Location.revision > cursor)).all()
    stations = db.scalars(select(Station).where(Station.revision > cursor)).all()
    # Every changed storekeeper is sent, so a tablet also learns when someone moves away from its store.
    keepers = db.scalars(select(User).where(User.role == "storekeeper", User.revision > cursor)).all()
    movements = db.scalars(select(Movement).where(Movement.revision > cursor, or_(
        Movement.store_id.in_(tank_ids), Movement.dest_store_id.in_(tank_ids), Movement.device_id == device.id))
        .order_by(Movement.revision).limit(500)).all()
    counts = db.scalars(select(StockCount).where(StockCount.revision > cursor, StockCount.store_id.in_(tank_ids))).all()
    corrections = db.scalars(select(CorrectionRequest).join(Movement, CorrectionRequest.movement_id == Movement.id)
                             .where(CorrectionRequest.revision > cursor, Movement.store_id.in_(tank_ids))).all()
    meters = db.scalars(select(MeterReading).where(MeterReading.revision > cursor, MeterReading.store_id.in_(tank_ids))
                        .order_by(MeterReading.occurred_at)).all()
    barrels = db.scalars(select(Barrel).where(Barrel.revision > cursor, Barrel.store_id.in_(tank_ids))).all()
    deliveries = db.scalars(select(ExpectedDelivery).where(ExpectedDelivery.revision > cursor,
                                                           ExpectedDelivery.store_id.in_(tank_ids))).all()
    asks = db.scalars(select(EvidenceRequest).join(Movement, EvidenceRequest.movement_id == Movement.id).where(
        EvidenceRequest.revision > cursor, or_(Movement.store_id.in_(tank_ids), Movement.device_id == device.id))).all()
    revisions = [cursor] + [r.revision for group in (assets, locations, stations, keepers, movements, counts, corrections, meters,
                                                     barrels, asks, deliveries) for r in group]
    more = len(movements) == 500
    new_cursor = max(revisions) if not more else movements[-1].revision
    names = {u.id: u.name for u in db.scalars(select(User).where(User.role == "storekeeper"))}
    db.commit()
    return {
        "accepted": accepted, "rejected": rejected, "cursor": new_cursor, "more": more,
        "server_time": int(datetime.now(timezone.utc).timestamp() * 1000),
        "device": {"id": device.id, "letter": device.letter, "name": device.name},
        "store": serialize.store(store, store_stock_ml(db, store.id)),
        "tanks": [serialize.store(t, store_stock_ml(db, t.id)) for t in tank_list],
        "meters": [serialize.meter(r) for r in meters],
        "barrels": [serialize.barrel(b) for b in barrels],
        "evidence_requests": [serialize.evidence_request(r) for r in asks],
        "expected_deliveries": [serialize.expected_delivery(d) for d in deliveries],
        "assets": [serialize.asset(a) for a in assets],
        "locations": [serialize.location(l) for l in locations],
        "stations": [serialize.station(s) for s in stations],
        "stores": [{"id": s.id, "code": s.code, "name": s.name, "active": s.active}
                   for s in db.scalars(select(Store).order_by(Store.code))],
        "storekeepers": [serialize.storekeeper_for_tablet(u) if (u.store_id is None or u.store_id in tank_ids) and u.active
                         else {"id": u.id, "name": u.name, "pin_hash": None, "active": False} for u in keepers],
        "movements": [serialize.movement(m, names) for m in movements],
        "counts": [serialize.count(c) for c in counts],
        "corrections": [serialize.correction(c) for c in corrections],
        "settings": {k: v for k, v in all_settings(db).items() if k in TABLET_SETTINGS},
    }


@router.put("/movements/{movement_id}/photo")
async def upload_photo(movement_id: str, request: Request, device: Device = Depends(current_device),
                       db: Session = Depends(get_db)):
    movement = db.get(Movement, movement_id)
    if movement is None or movement.device_id != device.id:
        raise HTTPException(404, "Upload the entry before its photo")
    if movement.kind not in ("receipt", "outside", "purchase"):
        raise HTTPException(400, "Photos are kept for receipts, outside fills and purchases only")
    body = await request.body()
    if not 0 < len(body) <= MAX_PHOTO or not body.startswith(b"\xff\xd8\xff"):
        raise HTTPException(400, "Expected a JPEG photo up to 4 MB")
    existing = db.get(Photo, movement_id)
    if existing is not None:  # the original stays; a retry of the same upload is fine
        return {"saved": True}
    occurred = movement.occurred_at
    folder = Path(settings.photo_dir) / f"{occurred:%Y}" / f"{occurred:%m}"
    folder.mkdir(parents=True, exist_ok=True)
    path = folder / f"{movement_id}.jpg"
    path.write_bytes(body)
    digest = hashlib.sha256(body).hexdigest()
    db.add(Photo(movement_id=movement_id, path=str(path), mime="image/jpeg", sha256=digest, size=len(body)))
    alerts.check_photo_copy(db, movement, digest)
    movement.has_photo = True
    movement.revision = next_revision(db)
    db.commit()
    return {"saved": True}


@router.put("/evidence/{evidence_id}/photo")
async def upload_evidence_photo(evidence_id: str, request: Request, device: Device = Depends(current_device),
                                db: Session = Depends(get_db)):
    """The photo of an evidence item, after the item itself was accepted. The first upload is kept."""
    e = db.get(Evidence, evidence_id)
    if e is None or e.device_id != device.id:
        raise HTTPException(404, "Upload the evidence before its photo")
    body = await request.body()
    if not 0 < len(body) <= MAX_PHOTO or not body.startswith(b"\xff\xd8\xff"):
        raise HTTPException(400, "Expected a JPEG photo up to 4 MB")
    if e.path:
        return {"saved": True}
    folder = Path(settings.photo_dir) / f"{e.occurred_at:%Y}" / f"{e.occurred_at:%m}"
    folder.mkdir(parents=True, exist_ok=True)
    path = folder / f"ev-{e.id}.jpg"
    path.write_bytes(body)
    e.path, e.sha256, e.size = str(path), hashlib.sha256(body).hexdigest(), len(body)
    alerts.check_photo_copy(db, e.movement, e.sha256)
    db.commit()
    return {"saved": True}


@router.get("/assets/{asset_id}/history")
def asset_history(asset_id: str, device: Device = Depends(current_device), db: Session = Depends(get_db)):
    asset = db.get(Asset, asset_id)
    if asset is None:
        raise HTTPException(404, "Unknown vehicle or machine")
    rows = db.scalars(select(Movement).where(Movement.asset_id == asset_id).order_by(Movement.occurred_at.desc()).limit(100)).all()
    db.commit()
    return {"asset": serialize.asset(asset), "movements": [serialize.movement(m) for m in rows]}
