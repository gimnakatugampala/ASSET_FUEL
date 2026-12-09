"""Admin and office sign-in."""
from __future__ import annotations

from datetime import datetime, timezone

from fastapi import APIRouter, Depends, HTTPException
from pydantic import BaseModel, Field
from sqlalchemy import func, or_, select
from sqlalchemy.orm import Session

from .. import serialize
from ..db import get_db
from ..deps import any_user
from ..ledger import audit
from ..models import User
from ..security import hash_secret, issue_admin_token, validate_password, verify_secret

router = APIRouter(prefix="/api/v1/auth", tags=["auth"])

# Same work as a real check, so a wrong user name takes as long as a wrong password.
_DUMMY = hash_secret("not-a-real-password")


class LoginIn(BaseModel):
    username: str = Field(min_length=1, max_length=80)
    password: str = Field(min_length=1, max_length=200)


class PasswordIn(BaseModel):
    current: str = Field(max_length=200)
    new: str = Field(max_length=200)


@router.post("/login")
def login(body: LoginIn, db: Session = Depends(get_db)):
    name = body.username.strip().lower()
    # Sign in with the user name or the work email.
    user = db.scalar(select(User).where(or_(User.username == name, func.lower(User.email) == name),
                                        User.role.in_(("admin", "office", "station"))).limit(1))
    ok = verify_secret(body.password, user.password_hash if user else _DUMMY)
    if not user or not ok or not user.active or user.role not in ("admin", "office", "station"):
        raise HTTPException(401, "Wrong user name or password")
    user.last_seen_at = datetime.now(timezone.utc)
    audit(db, user.id, "auth.login", user.username or "")
    db.commit()
    return {"token": issue_admin_token(user.id, user.role), "user": serialize.user(user)}


@router.get("/me")
def me(user: User = Depends(any_user)):
    return serialize.user(user)


@router.post("/password")
def change_password(body: PasswordIn, user: User = Depends(any_user), db: Session = Depends(get_db)):
    if not verify_secret(body.current, user.password_hash):
        raise HTTPException(400, "The current password is wrong")
    try:
        validate_password(body.new)
    except ValueError as error:
        raise HTTPException(400, str(error)) from error
    db_user = db.get(User, user.id)
    db_user.password_hash = hash_secret(body.new)
    audit(db, user.id, "auth.password_changed", user.username or "")
    db.commit()
    return {"saved": True}
