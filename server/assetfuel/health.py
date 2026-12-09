"""Register health and what stops a store or location from being closed.

Health lists things that weaken the record before they turn into alerts: a store never
counted, an opening stock missing, a vehicle without a QR label, a storekeeper or tablet
gone quiet. Closing checks stop a store or location being switched off while fuel or
work is still open there.
"""
from __future__ import annotations

from datetime import datetime, timedelta, timezone

from sqlalchemy import and_, func, or_, select
from sqlalchemy.orm import Session

from .config import settings
from .ledger import litres, setting_float, store_stock_ml
from .models import Asset, CorrectionRequest, Device, Movement, StockCount, Store, User


def _aware(value: datetime | None) -> datetime | None:
    return value.replace(tzinfo=timezone.utc) if value is not None and value.tzinfo is None else value


def last_count_at(db: Session, store_id: str) -> datetime | None:
    return _aware(db.scalar(select(func.max(StockCount.occurred_at)).where(StockCount.store_id == store_id)))


def count_due_since(db: Session, store: Store) -> datetime | None:
    """When the store was last counted, else when its stock started. None for a store with no fuel ever."""
    last = last_count_at(db, store.id)
    if last is not None:
        return last
    return _aware(db.scalar(select(func.min(Movement.occurred_at)).where(Movement.store_id == store.id)))


def register_health(db: Session, now: datetime | None = None) -> list[dict]:
    now = now or datetime.now(timezone.utc)
    out: list[dict] = []

    def add(kind: str, severity: str, title: str, detail: str, **link) -> None:
        out.append({"kind": kind, "severity": severity, "title": title, "detail": detail, **link})

    count_days = setting_float(db, "count_days")
    stores = db.scalars(select(Store).where(Store.active.is_(True)).order_by(Store.code)).all()
    for s in stores:
        has_opening = db.scalar(select(Movement.id).where(Movement.store_id == s.id, Movement.kind == "opening").limit(1))
        if not has_opening:
            add("no_opening", "medium", f"{s.code}: no opening stock",
                "Enter the measured stock on the day the app started, so the balance is right.", store_id=s.id)
        since = count_due_since(db, s)
        if since is not None and now - since > timedelta(days=count_days):
            days = (now - since).days
            counted = last_count_at(db, s.id) is not None
            add("count_overdue", "high" if days > 2 * count_days else "medium",
                f"{s.code}: stock {'not counted for' if counted else 'never counted in'} {days} days",
                f"Counts are due every {count_days:g} days. Ask the storekeeper to use Check stock.", store_id=s.id)
        tablets = db.scalars(select(Device).join(Store, Device.store_id == Store.id)
                             .where(Store.location_code == s.location_code, Device.active.is_(True))).all()
        if not tablets:
            add("no_tablet", "medium", f"{s.code}: no tablet", "Nobody can record fuel here. Set up a tablet.", store_id=s.id)
        if s.capacity_ml and store_stock_ml(db, s.id) > s.capacity_ml:
            add("over_capacity", "medium", f"{s.code}: more stock than the tank holds",
                f"Recorded {litres(store_stock_ml(db, s.id))} L, tank {litres(s.capacity_ml)} L. Check the capacity or count the tank.",
                store_id=s.id)

    for d in db.scalars(select(Device).where(Device.active.is_(True))):
        seen = _aware(d.last_seen_at)
        if seen is None or now - seen > timedelta(days=2):
            add("tablet_quiet", "medium", f"Tablet {d.letter} at {d.store.code} not in touch",
                f"Last sync {seen.strftime('%d %b %H:%M') if seen else 'never'}. Slips may be waiting on it.", device_id=d.id,
                store_id=d.store_id)

    quiet_days = 14
    for u in db.scalars(select(User).where(User.role == "storekeeper", User.active.is_(True))):
        last = _aware(db.scalar(select(func.max(Movement.occurred_at)).where(Movement.recorded_by == u.id)))
        if u.pin_hash is None:
            add("no_pin", "low", f"{u.name} has no PIN", "They cannot sign in on the tablet.", user_id=u.id)
        elif last is None or now - last > timedelta(days=quiet_days):
            add("keeper_quiet", "low", f"{u.name}: no slips for {quiet_days}+ days" if last else f"{u.name}: no slips yet",
                "Switch them off if they left, so their PIN stops working.", user_id=u.id)

    unlabelled = db.scalars(select(Asset).where(Asset.active.is_(True), Asset.label_printed_at.is_(None))
                            .order_by(Asset.plate)).all()
    if unlabelled:
        names = ", ".join(a.plate for a in unlabelled[:8]) + (" …" if len(unlabelled) > 8 else "")
        add("no_label", "low", f"{len(unlabelled)} vehicle(s) or machine(s) without a QR label",
            f"{names}. Storekeepers have to type the plate instead of scanning.")
    rank = {"high": 0, "medium": 1, "low": 2}
    return sorted(out, key=lambda x: rank[x["severity"]])


def store_blockers(db: Session, store: Store) -> list[str]:
    """Reasons a store cannot be closed yet."""
    out = []
    stock = store_stock_ml(db, store.id)
    if stock != 0:
        out.append(f"It still holds {litres(stock)} L. Count the tank and approve the count, or give or move the fuel out.")
    keepers = db.scalars(select(User).where(User.store_id == store.id, User.active.is_(True))).all()
    if keepers:
        out.append(f"Storekeepers assigned here: {', '.join(u.name for u in keepers)}. Move or switch them off.")
    tablets = db.scalars(select(Device).where(Device.store_id == store.id, Device.active.is_(True))).all()
    if tablets:
        out.append(f"{len(tablets)} tablet(s) set up on this store. Switch them off, or set them up on another store.")
    if settings.bc_enabled:
        waiting = db.scalar(select(func.count()).select_from(Movement).where(
            Movement.store_id == store.id, Movement.erp_status == "pending")) or 0
        if waiting:
            out.append(f"{waiting} slip(s) not posted in Business Central yet.")
    counts = db.scalar(select(func.count()).select_from(StockCount).where(
        StockCount.store_id == store.id, StockCount.status == "open")) or 0
    if counts:
        out.append(f"{counts} stock count(s) waiting for review.")
    fixes = db.scalar(select(func.count()).select_from(CorrectionRequest).join(Movement, CorrectionRequest.movement_id == Movement.id)
                      .where(Movement.store_id == store.id, CorrectionRequest.status == "open")) or 0
    if fixes:
        out.append(f"{fixes} correction request(s) waiting for review.")
    received = select(Movement.purchase_id).where(Movement.purchase_id.is_not(None))
    transit = db.scalar(select(func.count()).select_from(Movement).where(
        or_(and_(Movement.kind == "purchase", Movement.store_id == store.id),
            and_(Movement.kind == "transfer", Movement.dest_store_id == store.id)),
        Movement.id.not_in(received))) or 0
    if transit:
        out.append(f"{transit} delivery(ies) on the way to this store.")
    return out


def location_blockers(db: Session, code: str) -> list[str]:
    stores = db.scalars(select(Store).where(Store.location_code == code, Store.active.is_(True))).all()
    if stores:
        return [f"Close its store(s) first: {', '.join(s.code for s in stores)}."]
    return []
