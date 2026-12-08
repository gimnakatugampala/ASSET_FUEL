"""Email: an instant message for high-severity alerts and a daily summary."""
from __future__ import annotations

import smtplib
import ssl
from datetime import datetime, timedelta, timezone
from email.message import EmailMessage

from sqlalchemy import func, select
from sqlalchemy.orm import Session

from .config import settings
from .ledger import litres
from .models import Alert, Movement, Store, User
from .ledger import store_stock_ml


def _recipients(db: Session) -> list[str]:
    return [u.email for u in db.scalars(select(User).where(User.role == "admin", User.active.is_(True),
                                                          User.notify_email.is_(True), User.email.is_not(None))) if u.email]


def send(to: list[str], subject: str, body: str) -> None:
    if not settings.email_enabled or not to:
        return
    message = EmailMessage()
    message["From"], message["To"], message["Subject"] = settings.smtp_sender, ", ".join(to), subject
    message.set_content(body)
    with smtplib.SMTP(settings.smtp_host, settings.smtp_port, timeout=20) as smtp:
        smtp.starttls(context=ssl.create_default_context())
        if settings.smtp_username:
            smtp.login(settings.smtp_username, settings.smtp_password)
        smtp.send_message(message)


def send_instant_alerts(db: Session) -> int:
    pending = db.scalars(select(Alert).where(Alert.status == "open", Alert.severity == "high", Alert.emailed.is_(False))).all()
    if not pending:
        return 0
    to = _recipients(db)
    if settings.email_enabled and to:
        lines = [f"- {a.title}\n  {a.detail}" for a in pending]
        send(to, f"Asset Fuel: {len(pending)} alert{'s' if len(pending) > 1 else ''} to check",
             "These need a look in the Asset Fuel admin app (Alerts):\n\n" + "\n".join(lines))
    for alert in pending:
        alert.emailed = True
    db.commit()
    return len(pending)


def daily_digest(db: Session) -> str:
    now = datetime.now(settings.timezone)
    start = now.replace(hour=0, minute=0, second=0, microsecond=0).astimezone(timezone.utc)
    issued = db.scalar(select(func.coalesce(func.sum(Movement.litres_ml), 0)).where(
        Movement.kind == "issue", Movement.occurred_at >= start)) or 0
    outside = db.scalar(select(func.coalesce(func.sum(Movement.litres_ml), 0)).where(
        Movement.kind == "outside", Movement.occurred_at >= start)) or 0
    stores = db.scalars(select(Store).where(Store.active.is_(True))).all()
    open_alerts = db.scalars(select(Alert).where(Alert.status == "open").order_by(Alert.created_at.desc())).all()
    lines = [f"Asset Fuel summary for {now:%A %d %B %Y}", "",
             f"Fuel given from stores today: {litres(issued)} L", f"Outside station fuel today: {litres(outside)} L", "",
             "Recorded stock:"]
    lines += [f"- {s.code} ({s.name}): {litres(store_stock_ml(db, s.id))} L" for s in stores]
    lines += ["", f"Open alerts: {len(open_alerts)}"]
    lines += [f"- [{a.severity}] {a.title}" for a in open_alerts[:15]]
    body = "\n".join(lines)
    send(_recipients(db), f"Asset Fuel daily summary {now:%d %b}", body)
    return body
