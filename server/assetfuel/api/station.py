"""Filling station page: an attendant confirms each fill given to a company vehicle.

The attendant signs in with a station login (role "station") on any phone browser, finds the
vehicle by its plate or fuel card, and types the litres and the receipt number. The server
matches the fill with the storekeeper's outside-fuel slip; a fill with no slip, or a slip that
disagrees, becomes an alert for the admin. A station login sees only its own station's fills.
"""
from __future__ import annotations

from datetime import datetime, timedelta, timezone

from fastapi import APIRouter, Depends, HTTPException, Query
from pydantic import BaseModel, Field
from sqlalchemy import func, or_, select
from sqlalchemy.orm import Session

from .. import alerts
from ..db import get_db
from ..deps import station_user
from ..ledger import audit, ms_to_dt, plate_digits
from ..models import Asset, Station, StationFill, User

router = APIRouter(prefix="/api/v1/station", tags=["station"])

MAX_FILL_ML = 2_000_000  # 2,000 L: more than any vehicle tank


def card_no(value: str | None) -> str:
    return "".join(ch for ch in (value or "").upper() if ch.isalnum())


def fill_row(f: StationFill) -> dict:
    return {"id": f.id, "station_id": f.station_id, "asset_id": f.asset_id, "plate": f.asset.plate if f.asset else None,
            "asset_code": f.asset.code if f.asset else None, "card_no": f.card_no, "litres_ml": f.litres_ml,
            "reference": f.reference, "reading": f.reading, "occurred_at": int(f.occurred_at.timestamp() * 1000),
            "status": f.status, "movement_id": f.movement_id}


@router.get("/home")
def home(user: User = Depends(station_user), db: Session = Depends(get_db)):
    station = db.get(Station, user.station_id)
    since = datetime.now(timezone.utc) - timedelta(days=7)
    fills = db.scalars(select(StationFill).where(StationFill.station_id == station.id, StationFill.occurred_at >= since)
                       .order_by(StationFill.occurred_at.desc()).limit(200)).all()
    return {"station": {"id": station.id, "name": station.name, "branch": station.branch}, "fills": [fill_row(f) for f in fills]}


@router.get("/vehicles")
def find_vehicles(q: str = Query(min_length=2, max_length=40), user: User = Depends(station_user), db: Session = Depends(get_db)):
    """Company vehicles and machines by plate, plate digits or fuel card. Only what the attendant needs to see."""
    text = q.strip().upper()
    digits = plate_digits(text)
    card = card_no(text)
    conditions = [Asset.plate.like(f"%{text}%"), Asset.code == text]
    if digits:
        conditions.append(Asset.plate_digits.like(f"%{digits}%"))
    if card:
        conditions.append(Asset.fuel_card_no == card)
    rows = db.scalars(select(Asset).where(Asset.active.is_(True), or_(*conditions)).order_by(Asset.plate).limit(20)).all()
    return [{"id": a.id, "code": a.code, "plate": a.plate, "kind": a.kind, "asset_type": a.asset_type,
             "has_card": bool(a.fuel_card_no)} for a in rows]


class FillIn(BaseModel):
    asset_id: str | None = None
    card_no: str = Field(default="", max_length=30)
    litres_ml: int = Field(gt=0, le=MAX_FILL_ML)
    reference: str = Field(min_length=1, max_length=80)
    reading: str = Field(default="", max_length=30)
    occurred_at: int | None = None  # ms; now if left out


@router.post("/fills")
def record_fill(body: FillIn, user: User = Depends(station_user), db: Session = Depends(get_db)):
    station = db.get(Station, user.station_id)
    asset = None
    card = card_no(body.card_no)
    if body.asset_id:
        asset = db.get(Asset, body.asset_id)
        if asset is None or not asset.active:
            raise HTTPException(400, "Choose the vehicle again")
    elif card:
        asset = db.scalar(select(Asset).where(Asset.fuel_card_no == card))
        if asset is None:
            raise HTTPException(400, "This fuel card is not on the company list. Do not fill; call the company.")
    else:
        raise HTTPException(400, "Find the vehicle by its number plate or fuel card")
    if card and asset.fuel_card_no and card != asset.fuel_card_no:
        raise HTTPException(400, f"That card belongs to another vehicle, not {asset.plate}")
    reference = body.reference.strip()
    if db.scalar(select(StationFill.id).where(StationFill.station_id == station.id,
                                              func.upper(StationFill.reference) == reference.upper())):
        raise HTTPException(400, f"Receipt {reference} is already recorded")
    now = datetime.now(timezone.utc)
    when = ms_to_dt(body.occurred_at) if body.occurred_at else now
    if when > now + timedelta(minutes=10) or when < now - timedelta(days=3):
        raise HTTPException(400, "Use today's date and time")
    fill = StationFill(station_id=station.id, asset_id=asset.id, card_no=card, litres_ml=body.litres_ml, reference=reference,
                       reading=body.reading.strip(), occurred_at=when, recorded_by=user.id)
    db.add(fill)
    db.flush()
    alerts.match_station_fill(db, fill)
    audit(db, user.id, "station.fill", station.name, f"{asset.plate} {body.litres_ml / 1000:g} L receipt {reference}")
    db.commit()
    return fill_row(fill)
