"""Passwords, PINs, admin session tokens and tablet tokens."""
from __future__ import annotations

import base64
import hashlib
import hmac
import secrets
from datetime import datetime, timedelta, timezone
from functools import lru_cache

import jwt
from cryptography.fernet import Fernet, InvalidToken

from .config import settings

PASSWORD_ITERATIONS = 310_000
# PINs are checked offline on the tablet too, so the tablet needs the same format.
# A 4-digit PIN cannot resist an attacker holding the tablet's database; it only
# stops one storekeeper signing in as another during a shift.
PIN_ITERATIONS = 60_000


def _pbkdf2(secret: str, salt: bytes, iterations: int) -> bytes:
    return hashlib.pbkdf2_hmac("sha256", secret.encode(), salt, iterations)


def hash_secret(secret: str, iterations: int = PASSWORD_ITERATIONS) -> str:
    salt = secrets.token_bytes(16)
    return f"pbkdf2_sha256${iterations}${salt.hex()}${_pbkdf2(secret, salt, iterations).hex()}"


def verify_secret(secret: str, stored: str | None) -> bool:
    if not stored:
        return False
    try:
        scheme, iterations, salt, digest = stored.split("$")
        if scheme != "pbkdf2_sha256":
            return False
        return hmac.compare_digest(_pbkdf2(secret, bytes.fromhex(salt), int(iterations)).hex(), digest)
    except ValueError:
        return False


@lru_cache(maxsize=4)
def _box(secret_key: str) -> Fernet:
    return Fernet(base64.urlsafe_b64encode(_pbkdf2(secret_key, b"asset-fuel saved passwords v1", PIN_ITERATIONS)))


def encrypt(text: str) -> str:
    """For a password the server must be able to use again (Business Central). Needs the server's secret key to read."""
    return _box(settings.secret_key).encrypt(text.encode()).decode()


def decrypt(token: str) -> str | None:
    """None when the server's secret key is not the one it was saved with."""
    try:
        return _box(settings.secret_key).decrypt(token.encode()).decode()
    except InvalidToken:
        return None


def hash_pin(pin: str) -> str:
    if not (pin.isdigit() and 4 <= len(pin) <= 6):
        raise ValueError("A PIN is 4 to 6 digits")
    return hash_secret(pin, PIN_ITERATIONS)


def validate_password(password: str) -> None:
    if len(password) < 10:
        raise ValueError("Use at least 10 characters for a password")


def issue_admin_token(user_id: str, role: str) -> str:
    now = datetime.now(timezone.utc)
    payload = {"sub": user_id, "role": role, "iat": now, "exp": now + timedelta(hours=settings.admin_token_hours)}
    return jwt.encode(payload, settings.secret_key, algorithm="HS256")


def read_admin_token(token: str) -> dict | None:
    try:
        return jwt.decode(token, settings.secret_key, algorithms=["HS256"])
    except jwt.PyJWTError:
        return None


def new_device_token() -> tuple[str, str]:
    token = secrets.token_urlsafe(32)
    return token, token_hash(token)


def token_hash(token: str) -> str:
    return hashlib.sha256(token.encode()).hexdigest()


def new_enroll_code() -> str:
    """8 characters without look-alikes (no 0/O, 1/I/L), easy to read aloud."""
    alphabet = "23456789ABCDEFGHJKMNPQRSTUVWXYZ"
    return "".join(secrets.choice(alphabet) for _ in range(8))
