"""Fuel ledger rules: what each movement does to store stock and asset totals."""
from __future__ import annotations

import hashlib
import json
import re
from datetime import datetime, timezone

from sqlalchemy import func, select
from sqlalchemy.orm import Session

from .models import Asset, AuditLog, CorrectionRequest, Counter, Movement, Setting

DEFAULT_SETTINGS: dict[str, str] = {
    "max_issue_l_vehicle": "400",
    "max_issue_l_machine": "600",
    "refuel_hours": "6",
    "two_places_hours": "2",
    "count_gap_percent": "2",
    "count_gap_litres": "20",
    "unposted_days": "10",
    "typed_ratio_percent": "30",
    "typed_min_issues": "5",
    "odd_hours_start": "22",
    "odd_hours_end": "5",
    "corrections_per_week": "3",
    "late_upload_hours": "24",
    "bc_unmatched_hours": "24",
    "quick_litres": "20,40,60,80,100,200",
    "transit_hours": "24",
    "meter_gap_litres": "5",
    "count_days": "7",
    "sensor_gap_litres": "30",
    "dip_checks": "3",  # barrels the tablet picks at random to dip when a barrel batch arrives
    "dip_short_litres": "5",  # a dipped barrel this much below the batch average raises an alert  # tank level sensor vs slips
    "slip_company_name": "ASSET ENGINEERING (PRIVATE) LIMITED",
    "slip_company_address": "No.34, Ward Place, Colombo 07, Sri Lanka.",
}
TEXT_SETTINGS = ("slip_company_name", "slip_company_address")

SLIP_PREFIX = {"opening": "OPN", "receipt": "GRN", "issue": "GIN", "outside": "OUT", "purchase": "TR", "transfer": "TRF", "adjustment": "ADJ", "count": "CNT"}


def next_revision(db: Session) -> int:
    counter = db.get(Counter, "revision", with_for_update=True)
    if counter is None:
        counter = Counter(name="revision", value=0)
        db.add(counter)
    counter.value += 1
    db.flush()
    return counter.value


def next_number(db: Session, name: str) -> int:
    counter = db.get(Counter, name, with_for_update=True)
    if counter is None:
        counter = Counter(name=name, value=0)
        db.add(counter)
    counter.value += 1
    db.flush()
    return counter.value


def touch(db: Session, row) -> None:
    """Mark a master-data row changed so tablets download it on their next sync."""
    row.revision = next_revision(db)


def get_setting(db: Session, key: str) -> str:
    row = db.get(Setting, key)
    return row.value if row else DEFAULT_SETTINGS[key]


def setting_float(db: Session, key: str) -> float:
    return float(get_setting(db, key))


def all_settings(db: Session) -> dict[str, str]:
    values = dict(DEFAULT_SETTINGS)
    values.update({row.key: row.value for row in db.scalars(select(Setting))})
    return values


def store_stock_ml(db: Session, store_id: str) -> int:
    return db.scalar(select(func.coalesce(func.sum(Movement.store_delta_ml), 0)).where(Movement.store_id == store_id)) or 0


def effective_ml(db: Session, m: Movement) -> int:
    """The litres of a slip after its last approved correction."""
    latest = db.scalar(select(CorrectionRequest).where(CorrectionRequest.movement_id == m.id,
                                                       CorrectionRequest.status == "approved")
                       .order_by(CorrectionRequest.decided_at.desc()).limit(1))
    return latest.proposed_ml if latest else m.litres_ml


def content_hash(data: dict) -> str:
    return hashlib.sha256(json.dumps(data, sort_keys=True, separators=(",", ":"), default=str).encode()).hexdigest()


def plate_digits(plate: str) -> str:
    """'LN 3374' -> '3374', 'PC200-8 New' -> '2008'. Used for the keypad search on the tablet."""
    return "".join(re.findall(r"\d", plate))[-6:]


def normalise_plate(plate: str) -> str:
    """Upper case, single spaces, no spaces around hyphens: ' ln - 3374 ' -> 'LN-3374'."""
    plate = re.sub(r"\s+", " ", plate.strip().upper())
    return re.sub(r"\s*-\s*", "-", plate)


def plate_key(plate: str) -> str:
    """Letters and digits only, so 'LN-3374', 'LN 3374' and 'ln3374' are the same vehicle."""
    return re.sub(r"[^A-Z0-9]", "", plate.upper())


def find_asset_by_plate(db: Session, plate: str) -> Asset | None:
    key = plate_key(plate)
    for asset in db.scalars(select(Asset).where(Asset.plate_digits == plate_digits(plate))):
        if plate_key(asset.plate) == key:
            return asset
    return None


def new_asset_code(db: Session, kind: str) -> str:
    letter = "V" if kind == "vehicle" else "M"
    while True:
        code = f"AF-{letter}-{next_number(db, 'asset_' + kind):06d}"
        if not db.scalar(select(Asset.id).where(Asset.code == code)):
            return code


def litres(ml: int | None) -> str:
    if ml is None:
        return ""
    sign = "-" if ml < 0 else ""
    whole, rest = divmod(abs(ml), 1000)
    return sign + (f"{whole}.{rest:03d}".rstrip("0") if rest else str(whole))


def ms_to_dt(value: int) -> datetime:
    return datetime.fromtimestamp(value / 1000, timezone.utc)


def dt_to_ms(value: datetime | None) -> int | None:
    if value is None:
        return None
    if value.tzinfo is None:
        value = value.replace(tzinfo=timezone.utc)
    return int(value.timestamp() * 1000)


def audit(db: Session, user_id: str | None, action: str, subject: str = "", detail: str = "") -> None:
    db.add(AuditLog(user_id=user_id, action=action, subject=subject, detail=detail))


def make_adjustment(db: Session, *, store_id: str | None, asset_id: str | None, store_delta_ml: int,
                    asset_delta_ml: int, note: str, user_id: str | None, corrects_id: str | None = None) -> Movement:
    """An admin-approved change. Original rows stay untouched."""
    import uuid
    number = next_number(db, "adjustment")
    movement = Movement(
        id=uuid.uuid4().hex, revision=next_revision(db), kind="adjustment", slip_no=f"ADJ-{number:06d}",
        store_id=store_id, asset_id=asset_id, litres_ml=abs(store_delta_ml or asset_delta_ml),
        store_delta_ml=store_delta_ml, asset_delta_ml=asset_delta_ml, note=note[:250], recorded_by=user_id,
        corrects_id=corrects_id, occurred_at=datetime.now(timezone.utc), erp_status="pending",
        content_hash="admin-adjustment",
    )
    db.add(movement)
    return movement
