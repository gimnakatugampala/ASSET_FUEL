"""Background work inside the server process: BC read, time-based alert rules, emails.

One thread, waking every minute. Runs only when ASSET_FUEL_RUN_JOBS=1 (the
default), so a second server process behind a load balancer can switch it off.
"""
from __future__ import annotations

import logging
import threading
from datetime import datetime, timedelta, timezone

from . import alerts, bc, bclink, notify, texts
from .config import settings
from .db import session
from .models import JobState

log = logging.getLogger("assetfuel.jobs")


def _due(db, name: str, every: timedelta, now: datetime) -> bool:
    state = db.get(JobState, name)
    if state is None:
        state = JobState(name=name)
        db.add(state)
    last = state.last_run_at
    if last is not None and last.tzinfo is None:
        last = last.replace(tzinfo=timezone.utc)
    if last is not None and now - last < every:
        return False
    state.last_run_at = now
    db.commit()
    return True


def tick(now: datetime | None = None) -> None:
    now = now or datetime.now(timezone.utc)
    with session() as db:
        if bclink.load(db).enabled and _due(db, "bc_timer", timedelta(minutes=settings.bc_sync_minutes), now):
            result = bc.run_sync(db)
            if not result["ok"]:
                log.warning("BC read failed: %s", result["error"])
        if _due(db, "periodic", timedelta(minutes=15), now):
            alerts.run_periodic(db, now)
            db.commit()
        if settings.text_enabled:
            texts.send_alert_texts(db)
        if settings.email_enabled:
            notify.send_instant_alerts(db)
            local = now.astimezone(settings.timezone)
            state = db.get(JobState, "digest") or JobState(name="digest", cursor="")
            db.add(state)
            if local.hour >= settings.digest_hour and state.cursor != local.date().isoformat():
                notify.daily_digest(db)
                state.cursor, state.last_run_at = local.date().isoformat(), now
            db.commit()


class Runner:
    def __init__(self) -> None:
        self._stop = threading.Event()
        self._thread = threading.Thread(target=self._loop, name="asset-fuel-jobs", daemon=True)

    def start(self) -> None:
        self._thread.start()

    def stop(self) -> None:
        self._stop.set()
        self._thread.join(timeout=5)

    def _loop(self) -> None:
        while not self._stop.wait(60):
            try:
                tick()
            except Exception:  # keep the loop alive; the error is in the log
                log.exception("Background job failed")
