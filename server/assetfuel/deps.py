"""Request authentication for admins (session token) and tablets (device token)."""
from __future__ import annotations

from datetime import datetime, timezone

from fastapi import Depends, Header, HTTPException
from sqlalchemy.orm import Session

from .db import get_db
from .models import Device, User
from .security import read_admin_token, token_hash


def _bearer(authorization: str | None) -> str:
    if not authorization or not authorization.startswith("Bearer "):
        raise HTTPException(401, "Sign in again")
    return authorization.removeprefix("Bearer ").strip()


def current_user(authorization: str | None = Header(default=None), db: Session = Depends(get_db)) -> User:
    claims = read_admin_token(_bearer(authorization))
    if not claims:
        raise HTTPException(401, "Your session has expired. Sign in again.")
    user = db.get(User, claims["sub"])
    if user is None or not user.active or user.role not in ("admin", "office"):
        raise HTTPException(401, "This account cannot sign in")
    return user


def any_user(authorization: str | None = Header(default=None), db: Session = Depends(get_db)) -> User:
    """Admin, office or filling-station sign-in (for the pages every role shares)."""
    claims = read_admin_token(_bearer(authorization))
    if not claims:
        raise HTTPException(401, "Your session has expired. Sign in again.")
    user = db.get(User, claims["sub"])
    if user is None or not user.active or user.role not in ("admin", "office", "station"):
        raise HTTPException(401, "This account cannot sign in")
    return user


def station_user(user: User = Depends(any_user)) -> User:
    if user.role != "station" or not user.station_id:
        raise HTTPException(403, "This page is for filling station logins")
    return user


def admin_user(user: User = Depends(current_user)) -> User:
    if user.role != "admin":
        raise HTTPException(403, "Only an admin can do this")
    return user


def current_device(authorization: str | None = Header(default=None), db: Session = Depends(get_db)) -> Device:
    device = db.query(Device).filter(Device.token_hash == token_hash(_bearer(authorization))).one_or_none()
    if device is None or not device.active:
        raise HTTPException(401, "This tablet is not enrolled. Ask your supervisor for a setup code.")
    device.last_seen_at = datetime.now(timezone.utc)
    return device
