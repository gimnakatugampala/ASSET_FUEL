"""Tank level sensors post readings here with the key the admin made for that tank.

POST /api/v1/sensor/readings   Authorization: Bearer <key>
  {"level_litres": 1234.5}                                 one reading, now
  {"readings": [{"level_litres": 1234.5, "occurred_at": 1765000000000}, ...]}   a batch (ms times)
Readings are compared with the slips two hours later (see alerts.check_sensor_readings).
"""
from __future__ import annotations

from datetime import datetime, timedelta, timezone

from fastapi import APIRouter, Depends, Header, HTTPException
from pydantic import BaseModel, Field
from sqlalchemy import select
from sqlalchemy.orm import Session

from ..db import get_db
from ..ledger import ms_to_dt
from ..models import SensorReading, Store
from ..security import token_hash

router = APIRouter(prefix="/api/v1/sensor", tags=["sensor"])


class ReadingIn(BaseModel):
    level_litres: float = Field(ge=0, le=500_000)
    occurred_at: int | None = None


class ReadingsIn(BaseModel):
    level_litres: float | None = Field(default=None, ge=0, le=500_000)
    readings: list[ReadingIn] = Field(default_factory=list, max_length=500)


def sensor_store(authorization: str | None = Header(default=None), db: Session = Depends(get_db)) -> Store:
    if not authorization or not authorization.startswith("Bearer "):
        raise HTTPException(401, "Sensor key missing")
    store = db.scalar(select(Store).where(Store.sensor_key_hash == token_hash(authorization.removeprefix("Bearer ").strip())))
    if store is None or not store.active:
        raise HTTPException(401, "Unknown sensor key")
    return store


@router.post("/readings")
def post_readings(body: ReadingsIn, store: Store = Depends(sensor_store), db: Session = Depends(get_db)):
    now = datetime.now(timezone.utc)
    items = list(body.readings)
    if body.level_litres is not None:
        items.append(ReadingIn(level_litres=body.level_litres))
    if not items:
        raise HTTPException(400, "Send level_litres or readings")
    saved = 0
    for item in items:
        when = ms_to_dt(item.occurred_at) if item.occurred_at else now
        if when > now + timedelta(minutes=10) or when < now - timedelta(days=7):
            continue
        db.add(SensorReading(store_id=store.id, level_ml=round(item.level_litres * 1000), occurred_at=when))
        saved += 1
    db.commit()
    return {"saved": saved, "store": store.code}
