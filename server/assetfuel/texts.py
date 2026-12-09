"""SMS / WhatsApp alerts through a pluggable provider. Off unless TEXT_PROVIDER is set.

A provider only has to send one short text to one phone number. Two are built in:
  * webhook: POST JSON {"to", "text", "channel"} to TEXT_WEBHOOK_URL, with an optional bearer token.
    Any Sri Lankan SMS gateway (or a small relay in front of it) can take this.
  * twilio:  the Twilio Messages API; with TEXT_CHANNEL=whatsapp it sends "whatsapp:" messages.
Add another by writing a class with send(to, text) and naming it in PROVIDERS.
"""
from __future__ import annotations

import logging
from typing import Protocol

import requests
from sqlalchemy import select
from sqlalchemy.orm import Session

from .config import settings
from .models import Alert, User

log = logging.getLogger("assetfuel.texts")


class TextError(Exception):
    pass


class Provider(Protocol):
    def send(self, to: str, text: str) -> None: ...


class WebhookProvider:
    def send(self, to: str, text: str) -> None:
        headers = {"Authorization": f"Bearer {settings.text_webhook_token}"} if settings.text_webhook_token else {}
        try:
            r = requests.post(settings.text_webhook_url, json={"to": to, "text": text, "channel": settings.text_channel},
                              headers=headers, timeout=20)
        except requests.RequestException as error:
            raise TextError(f"Text gateway could not be reached: {type(error).__name__}") from error
        if r.status_code >= 400:
            raise TextError(f"Text gateway returned HTTP {r.status_code}")


class TwilioProvider:
    def send(self, to: str, text: str) -> None:
        prefix = "whatsapp:" if settings.text_channel == "whatsapp" else ""
        url = f"https://api.twilio.com/2010-04-01/Accounts/{settings.twilio_account_sid}/Messages.json"
        try:
            r = requests.post(url, data={"To": prefix + to, "From": prefix + settings.twilio_from, "Body": text},
                              auth=(settings.twilio_account_sid, settings.twilio_auth_token), timeout=20)
        except requests.RequestException as error:
            raise TextError(f"Twilio could not be reached: {type(error).__name__}") from error
        if r.status_code >= 400:
            raise TextError(f"Twilio returned HTTP {r.status_code}")


PROVIDERS: dict[str, type] = {"webhook": WebhookProvider, "twilio": TwilioProvider}


def provider() -> Provider | None:
    cls = PROVIDERS.get(settings.text_provider)
    return cls() if cls else None


def recipients(db: Session) -> list[str]:
    return [u.phone for u in db.scalars(select(User).where(User.role == "admin", User.active.is_(True),
                                                           User.notify_text.is_(True), User.phone.is_not(None))) if u.phone]


def alert_text(alerts: list[Alert]) -> str:
    """One short message: texts are read on a phone, often a basic one."""
    first = alerts[0].title
    more = f" (+{len(alerts) - 1} more)" if len(alerts) > 1 else ""
    return f"Asset Fuel alert: {first}{more}. Open the admin app to check."[:300]


def send_alert_texts(db: Session, sender: Provider | None = None) -> int:
    """Text each admin who asked for texts about new high-severity alerts. Each alert is texted once."""
    pending = db.scalars(select(Alert).where(Alert.status == "open", Alert.severity == "high", Alert.texted.is_(False))
                         .order_by(Alert.created_at)).all()
    if not pending:
        return 0
    sender = sender or provider()
    sent = 0
    if sender is not None:
        text = alert_text(pending)
        for phone in recipients(db):
            try:
                sender.send(phone, text)
                sent += 1
            except TextError as error:
                log.warning("Alert text to an admin failed: %s", error)
    for alert in pending:
        alert.texted = True
    db.commit()
    return sent
