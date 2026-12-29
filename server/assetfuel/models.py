"""Tables. Quantities are whole millilitres so litres add up exactly."""
from __future__ import annotations

import uuid
from datetime import datetime, timezone

from sqlalchemy import BigInteger, Boolean, DateTime, ForeignKey, Index, Integer, LargeBinary, String, Text
from sqlalchemy.types import TypeDecorator
from sqlalchemy.orm import Mapped, mapped_column, relationship

from .db import Base


def new_id() -> str:
    return uuid.uuid4().hex


def utcnow() -> datetime:
    return datetime.now(timezone.utc)


class UTC(TypeDecorator):
    """Stores UTC and always hands back timezone-aware values (SQLite drops the zone)."""
    impl = DateTime(timezone=True)
    cache_ok = True

    def process_bind_param(self, value, dialect):
        if value is not None:
            value = (value if value.tzinfo else value.replace(tzinfo=timezone.utc)).astimezone(timezone.utc)
            if dialect.name == "sqlite":
                value = value.replace(tzinfo=None)
        return value

    def process_result_value(self, value, dialect):
        if value is not None and value.tzinfo is None:
            value = value.replace(tzinfo=timezone.utc)
        return value


class Revisioned:
    """Rows the tablets copy. Every change bumps `revision` so tablets fetch only what changed."""
    revision: Mapped[int] = mapped_column(BigInteger, default=0, index=True)
    updated_at: Mapped[datetime] = mapped_column(UTC(), default=utcnow, onupdate=utcnow)


class Counter(Base):
    __tablename__ = "counter"
    name: Mapped[str] = mapped_column(String(40), primary_key=True)
    value: Mapped[int] = mapped_column(BigInteger, default=0)


class User(Base):
    """Admin, office and storekeeper accounts. Storekeepers sign in on tablets with a PIN only."""
    __tablename__ = "user_account"
    id: Mapped[str] = mapped_column(String(32), primary_key=True, default=new_id)
    name: Mapped[str] = mapped_column(String(120))
    username: Mapped[str | None] = mapped_column(String(80), unique=True)
    email: Mapped[str | None] = mapped_column(String(200))
    role: Mapped[str] = mapped_column(String(20))  # admin | office | storekeeper
    password_hash: Mapped[str | None] = mapped_column(String(300))
    pin_hash: Mapped[str | None] = mapped_column(String(300))
    store_id: Mapped[str | None] = mapped_column(ForeignKey("store.id"))
    active: Mapped[bool] = mapped_column(Boolean, default=True)
    notify_email: Mapped[bool] = mapped_column(Boolean, default=True)
    phone: Mapped[str | None] = mapped_column(String(30))  # for SMS / WhatsApp alerts, with country code
    notify_text: Mapped[bool] = mapped_column(Boolean, default=False)
    last_seen_at: Mapped[datetime | None] = mapped_column(UTC())
    revision: Mapped[int] = mapped_column(BigInteger, default=0, index=True)
    created_at: Mapped[datetime] = mapped_column(UTC(), default=utcnow)


class Location(Revisioned, Base):
    """A site, usually copied from Business Central's Location List."""
    __tablename__ = "location"
    code: Mapped[str] = mapped_column(String(20), primary_key=True)
    name: Mapped[str] = mapped_column(String(120))
    active: Mapped[bool] = mapped_column(Boolean, default=True)
    from_bc: Mapped[bool] = mapped_column(Boolean, default=False)
    receives_barrels: Mapped[bool] = mapped_column(Boolean, default=True)


class Store(Revisioned, Base):
    """A fuel storage point that a storekeeper issues from (a tank, or a group of barrels)."""
    __tablename__ = "store"
    id: Mapped[str] = mapped_column(String(32), primary_key=True, default=new_id)
    code: Mapped[str] = mapped_column(String(20), unique=True)  # e.g. KDW-FUEL1, also the slip prefix
    name: Mapped[str] = mapped_column(String(120))
    location_code: Mapped[str] = mapped_column(ForeignKey("location.code"))
    bc_location_code: Mapped[str | None] = mapped_column(String(20))
    fuel: Mapped[str] = mapped_column(String(40), default="Diesel")
    capacity_ml: Mapped[int | None] = mapped_column(BigInteger)
    active: Mapped[bool] = mapped_column(Boolean, default=True)
    # The tank's pump has a litre meter that storekeepers read at the start and end of the day.
    has_meter: Mapped[bool] = mapped_column(Boolean, default=False)
    # How this store handles barrels: disposable (single use), litres (counted only in litres),
    # tracked (each reusable barrel has its own QR label and status).
    barrel_mode: Mapped[str] = mapped_column(String(12), default="litres")
    # A level sensor in the tank posts readings with this key (only its hash is kept).
    sensor_key_hash: Mapped[str | None] = mapped_column(String(64), index=True)
    location: Mapped[Location] = relationship()


class Device(Base):
    """An enrolled tablet. The token is stored only as a hash."""
    __tablename__ = "device"
    id: Mapped[str] = mapped_column(String(32), primary_key=True, default=new_id)
    store_id: Mapped[str] = mapped_column(ForeignKey("store.id"))
    name: Mapped[str] = mapped_column(String(80))
    letter: Mapped[str] = mapped_column(String(2))  # A, B, ... keeps slip numbers unique per tablet
    token_hash: Mapped[str] = mapped_column(String(64), unique=True)
    active: Mapped[bool] = mapped_column(Boolean, default=True)
    enrolled_at: Mapped[datetime] = mapped_column(UTC(), default=utcnow)
    last_seen_at: Mapped[datetime | None] = mapped_column(UTC())
    store: Mapped[Store] = relationship()


class EnrollCode(Base):
    __tablename__ = "enroll_code"
    code_hash: Mapped[str] = mapped_column(String(64), primary_key=True)
    store_id: Mapped[str] = mapped_column(ForeignKey("store.id"))
    expires_at: Mapped[datetime] = mapped_column(UTC())
    used: Mapped[bool] = mapped_column(Boolean, default=False)
    created_by: Mapped[str] = mapped_column(ForeignKey("user_account.id"))


class Asset(Revisioned, Base):
    """A vehicle or machine. `code` (AF-V-000123) is what the QR label encodes."""
    __tablename__ = "asset"
    id: Mapped[str] = mapped_column(String(32), primary_key=True, default=new_id)
    code: Mapped[str] = mapped_column(String(20), unique=True)
    kind: Mapped[str] = mapped_column(String(10))  # vehicle | machine
    plate: Mapped[str] = mapped_column(String(40), unique=True)  # registration or machine ID
    plate_digits: Mapped[str] = mapped_column(String(10), index=True)
    asset_type: Mapped[str] = mapped_column(String(60), default="")
    ownership: Mapped[str] = mapped_column(String(10), default="company")  # company | rented
    rental_supplier: Mapped[str] = mapped_column(String(120), default="")
    tank_ml: Mapped[int | None] = mapped_column(BigInteger)
    home_location_code: Mapped[str | None] = mapped_column(String(20))
    fuel_card_no: Mapped[str | None] = mapped_column(String(30), unique=True)  # fleet card, if any: names the vehicle on station statements
    active: Mapped[bool] = mapped_column(Boolean, default=True)
    label_printed_at: Mapped[datetime | None] = mapped_column(UTC())
    label_printed_by: Mapped[str | None] = mapped_column(String(120))
    created_at: Mapped[datetime] = mapped_column(UTC(), default=utcnow)


class Station(Revisioned, Base):
    """An outside filling station (not the company's). No login: its receipts are photographed on the tablet."""
    __tablename__ = "station"
    id: Mapped[str] = mapped_column(String(32), primary_key=True, default=new_id)
    name: Mapped[str] = mapped_column(String(120))
    branch: Mapped[str] = mapped_column(String(120), default="")
    bc_vendor_no: Mapped[str] = mapped_column(String(30), default="")
    active: Mapped[bool] = mapped_column(Boolean, default=True)


class Movement(Base):
    """One physical fuel event, written once by a tablet (or by an admin approval).

    kinds: opening, receipt, issue, outside, purchase, transfer, adjustment
    A purchase is fuel bought at a station for barrels: it is "in transit" (no stock change) until the
    destination store receives it with a receipt that points back to it (purchase_id).
    A transfer sends fuel from one store (store_id, stock goes down at once) to another (dest_store_id);
    it is "on the way" until the receiving store records a receipt pointing back to it (purchase_id).
    Store stock = sum(store_delta_ml). Asset fuel = sum(asset_delta_ml).
    Corrections never edit a row; they add an `adjustment` row linked by `corrects_id`.
    """
    __tablename__ = "movement"
    id: Mapped[str] = mapped_column(String(32), primary_key=True)
    revision: Mapped[int] = mapped_column(BigInteger, unique=True)
    kind: Mapped[str] = mapped_column(String(12), index=True)
    slip_no: Mapped[str] = mapped_column(String(40), unique=True)
    store_id: Mapped[str | None] = mapped_column(ForeignKey("store.id"), index=True)
    dest_type: Mapped[str | None] = mapped_column(String(10))  # asset | site (issues) | store (transfers)
    dest_store_id: Mapped[str | None] = mapped_column(ForeignKey("store.id"), index=True)  # transfer: receiving store
    asset_id: Mapped[str | None] = mapped_column(ForeignKey("asset.id"), index=True)
    dest_location_code: Mapped[str | None] = mapped_column(String(20))
    work_site_code: Mapped[str | None] = mapped_column(String(20))  # where the vehicle or machine works, if told
    # Barrel batch (purchase into barrels): how many barrels of what size, and their numbered seals.
    barrel_count: Mapped[int | None] = mapped_column(Integer)
    barrel_size_ml: Mapped[int | None] = mapped_column(BigInteger)
    seal_from: Mapped[str] = mapped_column(String(20), default="")
    seal_to: Mapped[str] = mapped_column(String(20), default="")
    # Arrival check (receipt of a barrel batch): barrels counted, seals intact, random dip checks.
    barrels_arrived: Mapped[int | None] = mapped_column(Integer)
    seals_ok: Mapped[bool | None] = mapped_column(Boolean)
    seal_note: Mapped[str] = mapped_column(String(200), default="")
    dips: Mapped[str] = mapped_column(Text, default="")  # JSON: [{"seal": "50133", "litres_ml": 198000}]
    station_id: Mapped[str | None] = mapped_column(ForeignKey("station.id"))
    litres_ml: Mapped[int] = mapped_column(BigInteger)  # always positive, the amount on the slip
    store_delta_ml: Mapped[int] = mapped_column(BigInteger, default=0)
    asset_delta_ml: Mapped[int] = mapped_column(BigInteger, default=0)
    expected_ml: Mapped[int | None] = mapped_column(BigInteger)  # PO / delivery note quantity (receipt)
    authorised_ml: Mapped[int | None] = mapped_column(BigInteger)  # outside: company slip quantity
    reference: Mapped[str] = mapped_column(String(80), default="")  # PO, delivery note or station receipt no.
    reading: Mapped[str] = mapped_column(String(30), default="")  # odometer km or machine hours
    note: Mapped[str] = mapped_column(String(250), default="")
    scan_method: Mapped[str] = mapped_column(String(10), default="")  # qr | digits | list
    plate_mismatch: Mapped[bool] = mapped_column(Boolean, default=False)
    corrects_id: Mapped[str | None] = mapped_column(ForeignKey("movement.id"))
    recorded_by: Mapped[str | None] = mapped_column(ForeignKey("user_account.id"))
    device_id: Mapped[str | None] = mapped_column(ForeignKey("device.id"))
    occurred_at: Mapped[datetime] = mapped_column(UTC(), index=True)
    received_at: Mapped[datetime] = mapped_column(UTC(), default=utcnow)
    content_hash: Mapped[str] = mapped_column(String(64))
    duplicate_receipt: Mapped[bool] = mapped_column(Boolean, default=False)
    has_photo: Mapped[bool] = mapped_column(Boolean, default=False)
    # The people on the paper note. "requested" is the driver (or whoever collects or delivers the fuel),
    # "issued" is the storekeeper (recorded_by), "certified" is an optional supervisor.
    requested_by_name: Mapped[str] = mapped_column(String(80), default="")
    requested_by_title: Mapped[str] = mapped_column(String(40), default="")
    certified_by_name: Mapped[str] = mapped_column(String(80), default="")
    certified_by_title: Mapped[str] = mapped_column(String(40), default="")
    signed_roles: Mapped[str] = mapped_column(String(40), default="")  # e.g. "requested,issued"
    # Station receipt details. read_* is what the camera read before the storekeeper checked it,
    # kept so the office can see when a value was changed by hand.
    amount_cents: Mapped[int | None] = mapped_column(BigInteger)
    receipt_date: Mapped[str] = mapped_column(String(30), default="")
    receipt_plate: Mapped[str] = mapped_column(String(20), default="")
    read_litres_ml: Mapped[int | None] = mapped_column(BigInteger)
    read_reference: Mapped[str] = mapped_column(String(80), default="")
    read_amount_cents: Mapped[int | None] = mapped_column(BigInteger)
    ocr_text: Mapped[str] = mapped_column(Text, default="")
    no_photo_reason: Mapped[str] = mapped_column(String(200), default="")
    photo_fingerprint: Mapped[str] = mapped_column(String(16), default="", index=True)  # 64-bit difference hash, hex
    purchase_id: Mapped[str | None] = mapped_column(ForeignKey("movement.id"), index=True)  # receipt of a purchase
    # Business Central status. Linking changes status only, never litres.
    erp_status: Mapped[str] = mapped_column(String(12), default="pending")  # pending | posted | not_needed
    erp_document_no: Mapped[str | None] = mapped_column(String(40))
    erp_entry_no: Mapped[int | None] = mapped_column(BigInteger)
    erp_linked_by: Mapped[str | None] = mapped_column(String(20))  # auto | manual
    erp_posted_at: Mapped[datetime | None] = mapped_column(UTC())
    # The admin looked at the photo and evidence history and found it in order.
    evidence_reviewed_by: Mapped[str | None] = mapped_column(ForeignKey("user_account.id"))
    evidence_reviewed_at: Mapped[datetime | None] = mapped_column(UTC())

    store: Mapped[Store | None] = relationship(foreign_keys=[store_id])
    dest_store: Mapped[Store | None] = relationship(foreign_keys=[dest_store_id])
    asset: Mapped[Asset | None] = relationship()
    station: Mapped[Station | None] = relationship()
    recorder: Mapped[User | None] = relationship(foreign_keys=[recorded_by])
    device: Mapped["Device | None"] = relationship()

    __table_args__ = (Index("ix_movement_asset_time", "asset_id", "occurred_at"),)


class StockCount(Base):
    """A physical count. Stock changes only if an admin approves an adjustment."""
    __tablename__ = "stock_count"
    id: Mapped[str] = mapped_column(String(32), primary_key=True)
    revision: Mapped[int] = mapped_column(BigInteger, unique=True)
    slip_no: Mapped[str] = mapped_column(String(40), unique=True)
    store_id: Mapped[str] = mapped_column(ForeignKey("store.id"))
    expected_ml: Mapped[int] = mapped_column(BigInteger)  # what the tablet showed when counting
    counted_ml: Mapped[int] = mapped_column(BigInteger)
    note: Mapped[str] = mapped_column(String(250), default="")
    status: Mapped[str] = mapped_column(String(12), default="open")  # open | matched | approved | recount
    counted_by: Mapped[str | None] = mapped_column(ForeignKey("user_account.id"))
    device_id: Mapped[str | None] = mapped_column(ForeignKey("device.id"))
    occurred_at: Mapped[datetime] = mapped_column(UTC())
    received_at: Mapped[datetime] = mapped_column(UTC(), default=utcnow)
    content_hash: Mapped[str] = mapped_column(String(64))
    decided_by: Mapped[str | None] = mapped_column(ForeignKey("user_account.id"))
    decided_at: Mapped[datetime | None] = mapped_column(UTC())
    decision_reason: Mapped[str] = mapped_column(String(250), default="")
    adjustment_id: Mapped[str | None] = mapped_column(ForeignKey("movement.id"))
    store: Mapped[Store] = relationship()


class CorrectionRequest(Base):
    """A storekeeper's request to fix the litres of a saved entry."""
    __tablename__ = "correction"
    id: Mapped[str] = mapped_column(String(32), primary_key=True)
    revision: Mapped[int] = mapped_column(BigInteger, unique=True)
    movement_id: Mapped[str] = mapped_column(ForeignKey("movement.id"))
    proposed_ml: Mapped[int] = mapped_column(BigInteger)
    reason: Mapped[str] = mapped_column(String(250))
    status: Mapped[str] = mapped_column(String(12), default="open")  # open | approved | rejected
    requested_by: Mapped[str | None] = mapped_column(ForeignKey("user_account.id"))
    requested_at: Mapped[datetime] = mapped_column(UTC())
    decided_by: Mapped[str | None] = mapped_column(ForeignKey("user_account.id"))
    decided_at: Mapped[datetime | None] = mapped_column(UTC())
    decision_note: Mapped[str] = mapped_column(String(250), default="")
    adjustment_id: Mapped[str | None] = mapped_column(ForeignKey("movement.id"))
    content_hash: Mapped[str] = mapped_column(String(64))
    movement: Mapped[Movement] = relationship(foreign_keys=[movement_id])


class Reprint(Base):
    __tablename__ = "reprint"
    id: Mapped[str] = mapped_column(String(32), primary_key=True)
    slip_no: Mapped[str] = mapped_column(String(40))
    printed_by: Mapped[str | None] = mapped_column(ForeignKey("user_account.id"))
    device_id: Mapped[str | None] = mapped_column(ForeignKey("device.id"))
    occurred_at: Mapped[datetime] = mapped_column(UTC())


class Photo(Base):
    __tablename__ = "photo"
    movement_id: Mapped[str] = mapped_column(ForeignKey("movement.id"), primary_key=True)
    path: Mapped[str] = mapped_column(String(300))
    mime: Mapped[str] = mapped_column(String(40))
    sha256: Mapped[str] = mapped_column(String(64), index=True)
    size: Mapped[int] = mapped_column(Integer)
    uploaded_at: Mapped[datetime] = mapped_column(UTC(), default=utcnow)


class Evidence(Base):
    """A photo added to an entry after it was saved: a clearer receipt, the missing receipt, or proof for a
    correction. Append-only: the original photo and the saved values never change; each addition is a new version."""
    __tablename__ = "evidence"
    id: Mapped[str] = mapped_column(String(32), primary_key=True)
    revision: Mapped[int] = mapped_column(BigInteger, unique=True)
    movement_id: Mapped[str] = mapped_column(ForeignKey("movement.id"), index=True)
    request_id: Mapped[str | None] = mapped_column(ForeignKey("evidence_request.id"))
    note: Mapped[str] = mapped_column(String(250), default="")
    read_litres_ml: Mapped[int | None] = mapped_column(BigInteger)  # what the camera read on this photo
    read_reference: Mapped[str] = mapped_column(String(80), default="")
    read_amount_cents: Mapped[int | None] = mapped_column(BigInteger)
    ocr_text: Mapped[str] = mapped_column(Text, default="")
    photo_fingerprint: Mapped[str] = mapped_column(String(16), default="")
    path: Mapped[str | None] = mapped_column(String(300))
    sha256: Mapped[str | None] = mapped_column(String(64), index=True)
    size: Mapped[int | None] = mapped_column(Integer)
    recorded_by: Mapped[str | None] = mapped_column(ForeignKey("user_account.id"))
    device_id: Mapped[str | None] = mapped_column(ForeignKey("device.id"))
    occurred_at: Mapped[datetime] = mapped_column(UTC())
    received_at: Mapped[datetime] = mapped_column(UTC(), default=utcnow)
    content_hash: Mapped[str] = mapped_column(String(64), default="")
    movement: Mapped[Movement] = relationship()


class EvidenceRequest(Base):
    """The admin asks the storekeeper for a (better) photo of an entry. It shows on the tablet until a photo arrives."""
    __tablename__ = "evidence_request"
    id: Mapped[str] = mapped_column(String(32), primary_key=True, default=new_id)
    revision: Mapped[int] = mapped_column(BigInteger, unique=True)
    movement_id: Mapped[str] = mapped_column(ForeignKey("movement.id"), index=True)
    note: Mapped[str] = mapped_column(String(250), default="")
    status: Mapped[str] = mapped_column(String(10), default="open")  # open | done | cancelled
    requested_by: Mapped[str | None] = mapped_column(ForeignKey("user_account.id"))
    requested_at: Mapped[datetime] = mapped_column(UTC(), default=utcnow)
    done_at: Mapped[datetime | None] = mapped_column(UTC())
    movement: Mapped[Movement] = relationship()


class Signature(Base):
    """A signature drawn on the tablet when the slip was saved. Never changed afterwards."""
    __tablename__ = "signature"
    movement_id: Mapped[str] = mapped_column(ForeignKey("movement.id"), primary_key=True)
    role: Mapped[str] = mapped_column(String(12), primary_key=True)  # requested | issued | certified
    png: Mapped[bytes] = mapped_column(LargeBinary)
    sha256: Mapped[str] = mapped_column(String(64))


BARREL_STATUSES = ("at_station", "in_transit", "at_site", "in_use", "empty", "lost", "disposed")


class Barrel(Revisioned, Base):
    """A reusable barrel with its own QR label (AF-B-000042). Its status is packaging history only:
    fuel stock changes only through receipts, issues and approved corrections."""
    __tablename__ = "barrel"
    id: Mapped[str] = mapped_column(String(32), primary_key=True, default=new_id)
    code: Mapped[str] = mapped_column(String(20), unique=True)
    store_id: Mapped[str] = mapped_column(ForeignKey("store.id"), index=True)  # the store that owns it
    status: Mapped[str] = mapped_column(String(12), default="at_station")
    site_code: Mapped[str | None] = mapped_column(String(20))  # where it is now, when at a site
    note: Mapped[str] = mapped_column(String(120), default="")
    label_printed_at: Mapped[datetime | None] = mapped_column(UTC())
    created_at: Mapped[datetime] = mapped_column(UTC(), default=utcnow)
    store: Mapped[Store] = relationship()


class BarrelEvent(Base):
    """One status change of a barrel. A "lost" report waits for the admin (state pending) and changes
    nothing until approved; every other change applies at once."""
    __tablename__ = "barrel_event"
    id: Mapped[str] = mapped_column(String(32), primary_key=True, default=new_id)
    barrel_id: Mapped[str] = mapped_column(ForeignKey("barrel.id"), index=True)
    from_status: Mapped[str] = mapped_column(String(12))
    to_status: Mapped[str] = mapped_column(String(12))
    site_code: Mapped[str | None] = mapped_column(String(20))
    note: Mapped[str] = mapped_column(String(250), default="")
    state: Mapped[str] = mapped_column(String(10), default="applied")  # applied | pending | approved | rejected
    recorded_by: Mapped[str | None] = mapped_column(ForeignKey("user_account.id"))
    device_id: Mapped[str | None] = mapped_column(ForeignKey("device.id"))
    occurred_at: Mapped[datetime] = mapped_column(UTC(), index=True)
    received_at: Mapped[datetime] = mapped_column(UTC(), default=utcnow)
    content_hash: Mapped[str] = mapped_column(String(64), default="")
    decided_by: Mapped[str | None] = mapped_column(ForeignKey("user_account.id"))
    decided_at: Mapped[datetime | None] = mapped_column(UTC())
    decision_note: Mapped[str] = mapped_column(String(250), default="")
    barrel: Mapped[Barrel] = relationship()


class MeterReading(Base):
    """The pump meter total of a tank, read by the storekeeper. Litres between two readings are
    compared with the slips issued from that tank in the same time."""
    __tablename__ = "meter_reading"
    id: Mapped[str] = mapped_column(String(32), primary_key=True)
    revision: Mapped[int] = mapped_column(BigInteger, unique=True)
    store_id: Mapped[str] = mapped_column(ForeignKey("store.id"), index=True)
    reading_ml: Mapped[int] = mapped_column(BigInteger)
    note: Mapped[str] = mapped_column(String(250), default="")
    recorded_by: Mapped[str | None] = mapped_column(ForeignKey("user_account.id"))
    device_id: Mapped[str | None] = mapped_column(ForeignKey("device.id"))
    occurred_at: Mapped[datetime] = mapped_column(UTC(), index=True)
    received_at: Mapped[datetime] = mapped_column(UTC(), default=utcnow)
    content_hash: Mapped[str] = mapped_column(String(64))
    store: Mapped[Store] = relationship()


class Alert(Base):
    __tablename__ = "alert"
    id: Mapped[str] = mapped_column(String(32), primary_key=True, default=new_id)
    rule: Mapped[str] = mapped_column(String(40), index=True)
    severity: Mapped[str] = mapped_column(String(8))  # high | medium | low
    title: Mapped[str] = mapped_column(String(200))
    detail: Mapped[str] = mapped_column(Text, default="")
    dedupe_key: Mapped[str] = mapped_column(String(200), unique=True)
    movement_id: Mapped[str | None] = mapped_column(ForeignKey("movement.id"))
    store_id: Mapped[str | None] = mapped_column(ForeignKey("store.id"))
    asset_id: Mapped[str | None] = mapped_column(ForeignKey("asset.id"))
    count_id: Mapped[str | None] = mapped_column(ForeignKey("stock_count.id"))
    correction_id: Mapped[str | None] = mapped_column(ForeignKey("correction.id"))
    bc_entry_no: Mapped[int | None] = mapped_column(BigInteger)
    barrel_id: Mapped[str | None] = mapped_column(ForeignKey("barrel.id"))
    status: Mapped[str] = mapped_column(String(10), default="open", index=True)  # open | resolved
    created_at: Mapped[datetime] = mapped_column(UTC(), default=utcnow, index=True)
    resolved_by: Mapped[str | None] = mapped_column(ForeignKey("user_account.id"))
    resolved_at: Mapped[datetime | None] = mapped_column(UTC())
    resolution: Mapped[str] = mapped_column(String(250), default="")
    emailed: Mapped[bool] = mapped_column(Boolean, default=False)
    texted: Mapped[bool] = mapped_column(Boolean, default=False)


class BcEntry(Base):
    """A posted Business Central item ledger entry for diesel, copied read-only."""
    __tablename__ = "bc_entry"
    entry_no: Mapped[int] = mapped_column(BigInteger, primary_key=True)
    posting_date: Mapped[str] = mapped_column(String(10), index=True)
    entry_type: Mapped[str] = mapped_column(String(40))
    document_no: Mapped[str] = mapped_column(String(40), index=True)
    external_document_no: Mapped[str] = mapped_column(String(40), default="", index=True)
    description: Mapped[str] = mapped_column(String(120), default="")
    location_code: Mapped[str] = mapped_column(String(20), default="")
    quantity_ml: Mapped[int] = mapped_column(BigInteger)
    movement_id: Mapped[str | None] = mapped_column(ForeignKey("movement.id"))
    match: Mapped[str] = mapped_column(String(12), default="")  # slip | probable | none
    fetched_at: Mapped[datetime] = mapped_column(UTC(), default=utcnow)


class ExpectedDelivery(Revisioned, Base):
    """An open Business Central purchase order line for diesel, copied read-only.

    Tablets show it under Add fuel so the storekeeper can pick it: the PO number and the
    litres still to come are filled in. BC stays the record; this copy is refreshed each sync.
    status: open (litres still outstanding) | received (a receipt in the app used it) | closed (gone from BC)
    """
    __tablename__ = "expected_delivery"
    id: Mapped[str] = mapped_column(String(60), primary_key=True)  # "<document no>/<line no>"
    document_no: Mapped[str] = mapped_column(String(40), index=True)
    line_no: Mapped[int] = mapped_column(Integer, default=0)
    vendor: Mapped[str] = mapped_column(String(120), default="")
    location_code: Mapped[str] = mapped_column(String(20), default="")
    store_id: Mapped[str | None] = mapped_column(ForeignKey("store.id"), index=True)
    outstanding_ml: Mapped[int] = mapped_column(BigInteger, default=0)
    expected_date: Mapped[str] = mapped_column(String(10), default="")
    status: Mapped[str] = mapped_column(String(10), default="open", index=True)
    movement_id: Mapped[str | None] = mapped_column(ForeignKey("movement.id"))
    fetched_at: Mapped[datetime] = mapped_column(UTC(), default=utcnow)


class BcDraft(Base):
    """One draft journal line this server wrote to Business Central for a slip (write-back, off by default)."""
    __tablename__ = "bc_draft"
    movement_id: Mapped[str] = mapped_column(ForeignKey("movement.id"), primary_key=True)
    template: Mapped[str] = mapped_column(String(20), default="")
    batch: Mapped[str] = mapped_column(String(20), default="")
    line_no: Mapped[int] = mapped_column(Integer, default=0)
    status: Mapped[str] = mapped_column(String(10), default="written")  # written | failed
    error: Mapped[str] = mapped_column(String(250), default="")
    written_at: Mapped[datetime] = mapped_column(UTC(), default=utcnow)


class BcConnection(Base):
    """The Business Central link an admin saved in the admin web app (one row, id 1).
    When it exists it is used instead of the BC_* environment variables."""
    __tablename__ = "bc_connection"
    id: Mapped[int] = mapped_column(Integer, primary_key=True, default=1)
    enabled: Mapped[bool] = mapped_column(Boolean, default=True)
    server_url: Mapped[str] = mapped_column(String(300))  # https://server:7048/BC140/ODataV4
    company: Mapped[str] = mapped_column(String(120))
    tenant: Mapped[str] = mapped_column(String(60), default="")  # only on multitenant servers
    auth: Mapped[str] = mapped_column(String(10), default="basic")  # basic | ntlm
    username: Mapped[str] = mapped_column(String(120), default="")
    password_enc: Mapped[str] = mapped_column(Text, default="")  # encrypted, never sent back to a browser
    item_no: Mapped[str] = mapped_column(String(20), default="800052")
    locations_service: Mapped[str] = mapped_column(String(60), default="AF_Locations")
    ledger_service: Mapped[str] = mapped_column(String(60), default="AF_ItemLedger")
    read_orders: Mapped[bool] = mapped_column(Boolean, default=False)
    orders_service: Mapped[str] = mapped_column(String(60), default="AF_PurchaseLines")
    send_drafts: Mapped[bool] = mapped_column(Boolean, default=False)
    draft_service: Mapped[str] = mapped_column(String(60), default="AF_ItemJournal")
    draft_template: Mapped[str] = mapped_column(String(10), default="ITEM")
    draft_batch: Mapped[str] = mapped_column(String(10), default="ASSETFUEL")
    draft_issues: Mapped[bool] = mapped_column(Boolean, default=True)
    draft_receipts: Mapped[bool] = mapped_column(Boolean, default=True)
    go_live: Mapped[str] = mapped_column(String(10), default="")  # ISO date
    updated_by: Mapped[str | None] = mapped_column(ForeignKey("user_account.id"))
    updated_at: Mapped[datetime] = mapped_column(UTC(), default=utcnow, onupdate=utcnow)


class SensorReading(Base):
    """A tank level reading from a level sensor."""
    __tablename__ = "sensor_reading"
    id: Mapped[int] = mapped_column(Integer, primary_key=True, autoincrement=True)
    store_id: Mapped[str] = mapped_column(ForeignKey("store.id"), index=True)
    level_ml: Mapped[int] = mapped_column(BigInteger)
    occurred_at: Mapped[datetime] = mapped_column(UTC(), index=True)
    received_at: Mapped[datetime] = mapped_column(UTC(), default=utcnow)
    checked: Mapped[bool] = mapped_column(Boolean, default=False, index=True)


class Setting(Base):
    __tablename__ = "setting"
    key: Mapped[str] = mapped_column(String(60), primary_key=True)
    value: Mapped[str] = mapped_column(String(250))


class AuditLog(Base):
    __tablename__ = "audit_log"
    id: Mapped[int] = mapped_column(Integer, primary_key=True, autoincrement=True)
    at: Mapped[datetime] = mapped_column(UTC(), default=utcnow, index=True)
    user_id: Mapped[str | None] = mapped_column(String(32))
    action: Mapped[str] = mapped_column(String(60))
    subject: Mapped[str] = mapped_column(String(120), default="")
    detail: Mapped[str] = mapped_column(Text, default="")


class JobState(Base):
    __tablename__ = "job_state"
    name: Mapped[str] = mapped_column(String(40), primary_key=True)
    last_run_at: Mapped[datetime | None] = mapped_column(UTC())
    last_ok_at: Mapped[datetime | None] = mapped_column(UTC())
    last_error: Mapped[str] = mapped_column(Text, default="")
    cursor: Mapped[str] = mapped_column(String(60), default="")
