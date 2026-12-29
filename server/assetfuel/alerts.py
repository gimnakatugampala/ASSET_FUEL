"""Suspicious-entry rules. An alert means "look at this", never "theft".

Each rule writes at most one alert per subject (dedupe_key), so re-running a
check or re-syncing a batch never duplicates alerts.
"""
from __future__ import annotations

from datetime import datetime, timedelta, timezone

from sqlalchemy import and_, func, or_, select
from sqlalchemy.orm import Session

from .config import settings
from .ledger import get_setting, litres, setting_float, store_stock_ml
from .models import (Alert, Asset, BcEntry, CorrectionRequest, MeterReading, Movement, Photo, Reprint, StockCount, Store,
                     User)

RULES = {
    "tank_exceeded": "Too much for the tank",
    "refuel_too_soon": "Refuelled again too soon",
    "two_places": "Fuelled at two places",
    "count_gap": "Stock count gap",
    "negative_stock": "Stock below zero",
    "bc_missing_slip": "GIN in BC with no app slip",
    "slip_unposted": "Slip not posted in BC",
    "bc_mismatch": "BC entry differs from slip",
    "typed_instead_of_scanned": "Typed instead of scanned",
    "short_delivery": "Short delivery",
    "over_delivery": "More than the delivery note",
    "duplicate_receipt": "Duplicate station receipt",
    "plate_mismatch": "Plate on receipt differs",
    "receipt_below_authorised": "Receipt below authorised litres",
    "odd_hours": "Fuel at odd hours",
    "many_corrections": "Many corrections or reprints",
    "late_upload": "Late upload",
    "inactive_asset": "Fuel to an inactive asset",
    "correction_requested": "Correction requested",
    "no_photo": "Receipt typed in, no photo",
    "reading_changed": "Receipt value changed by hand",
    "photo_reused": "Photo already used",
    "transit_loss": "Loss in transit",
    "transit_overdue": "Purchase not received",
    "meter_gap": "Pump meter differs from slips",
    "count_overdue": "Stock count overdue",
    "barrel_lost": "Barrel reported lost",
    "statement_unrecorded": "Station billed fuel with no slip",
    "statement_mismatch": "Station bill differs from slip",
    "barrels_overfilled": "More fuel than the barrels hold",
    "no_seals": "Barrels sent without seals",
    "seal_range": "Seal numbers do not match barrels",
    "barrels_missing": "Barrels missing on arrival",
    "seal_broken": "Broken or missing seals",
    "dip_short": "Barrels short on dip check",
    "sensor_drop": "Fuel left the tank with no slip",
    "sensor_rise": "Fuel came in with no receipt",
    "sensor_stock": "Tank sensor differs from records",
}

FINGERPRINT_DISTANCE = 6  # of 64 bits: the same paper photographed again still matches
FINGERPRINT_DAYS = 120


def _local(value: datetime) -> datetime:
    if value.tzinfo is None:
        value = value.replace(tzinfo=timezone.utc)
    return value.astimezone(settings.timezone)


def _aware(value: datetime) -> datetime:
    return value if value.tzinfo else value.replace(tzinfo=timezone.utc)


def raise_alert(db: Session, rule: str, severity: str, title: str, detail: str, dedupe: str, **links) -> Alert | None:
    key = f"{rule}:{dedupe}"
    if db.scalar(select(Alert.id).where(Alert.dedupe_key == key)):
        return None
    alert = Alert(rule=rule, severity=severity, title=title[:200], detail=detail, dedupe_key=key, **links)
    db.add(alert)
    db.flush()
    return alert


def resolve(db: Session, alert: Alert, user_id: str | None, note: str) -> None:
    if alert.status == "open":
        alert.status = "resolved"
        alert.resolved_by = user_id
        alert.resolved_at = datetime.now(timezone.utc)
        alert.resolution = note[:250]


def resolve_where(db: Session, user_id: str | None, note: str, **links) -> None:
    query = select(Alert).where(Alert.status == "open")
    for name, value in links.items():
        query = query.where(getattr(Alert, name) == value)
    for alert in db.scalars(query):
        resolve(db, alert, user_id, note)


def _asset_label(asset: Asset | None) -> str:
    return asset.plate if asset else "unknown asset"


def _place(m: Movement) -> str:
    if m.kind in ("outside", "purchase"):
        return f"station {m.station.name}" if m.station else "outside station"
    return m.store.code if m.store else "store"


def check_movement(db: Session, m: Movement) -> None:
    asset = m.asset
    when = _local(m.occurred_at)
    stamp = when.strftime("%d %b %H:%M")

    if m.kind in ("issue", "outside") and asset is not None:
        if not asset.active:
            raise_alert(db, "inactive_asset", "medium", f"{asset.plate} is inactive but got {litres(m.litres_ml)} L",
                        f"Slip {m.slip_no} at {_place(m)}, {stamp}.", m.id, movement_id=m.id, asset_id=asset.id)
        limit_ml = asset.tank_ml or int(setting_float(db, f"max_issue_l_{asset.kind}") * 1000)
        if m.litres_ml > limit_ml:
            raise_alert(db, "tank_exceeded", "high", f"{asset.plate}: {litres(m.litres_ml)} L is more than its tank",
                        f"Slip {m.slip_no}. Limit {litres(limit_ml)} L ({'tank size' if asset.tank_ml else 'type limit'}).",
                        m.id, movement_id=m.id, asset_id=asset.id)
        _check_refuel(db, m, asset)

    if m.kind in ("issue", "transfer") and m.store_id:
        stock = store_stock_ml(db, m.store_id)
        if stock < 0:
            raise_alert(db, "negative_stock", "high", f"{m.store.code} recorded stock is {litres(stock)} L",
                        f"After slip {m.slip_no}. A receipt may be missing or an issue may be wrong.",
                        f"{m.store_id}:{m.id}", movement_id=m.id, store_id=m.store_id)

    if m.kind in ("issue", "outside", "receipt"):
        start, end = int(get_setting(db, "odd_hours_start")), int(get_setting(db, "odd_hours_end"))
        if when.hour >= start or when.hour < end:
            raise_alert(db, "odd_hours", "low", f"{m.slip_no} at {when.strftime('%H:%M')}",
                        f"{litres(m.litres_ml)} L at {_place(m)} on {when.strftime('%d %b')}.", m.id, movement_id=m.id)
        late = timedelta(hours=setting_float(db, "late_upload_hours"))
        if _aware(m.received_at) - _aware(m.occurred_at) > late:
            raise_alert(db, "late_upload", "low", f"{m.slip_no} reached the office late",
                        f"Saved {stamp}, uploaded {_local(m.received_at).strftime('%d %b %H:%M')}.", m.id, movement_id=m.id)

    if m.kind == "receipt" and m.purchase_id and m.expected_ml and m.litres_ml < m.expected_ml:
        purchase = db.get(Movement, m.purchase_id)
        if purchase is not None and purchase.kind == "transfer":
            sent = f"Sent {litres(m.expected_ml)} L from {purchase.store.code if purchase.store else 'another store'} ({purchase.slip_no}), "
        else:
            sent = f"Bought {litres(m.expected_ml)} L ({purchase.slip_no if purchase else 'purchase'}, receipt {purchase.reference if purchase else ''}), "
        raise_alert(db, "transit_loss", "high" if m.expected_ml - m.litres_ml > 20_000 else "medium",
                    f"{litres(m.expected_ml - m.litres_ml)} L lost in transit to {m.store.code if m.store else 'the store'}",
                    sent +
                    f"received {litres(m.litres_ml)} L on {m.slip_no}. Stock only counts what was received. Close this alert to approve the write-off.",
                    m.id, movement_id=m.id, store_id=m.store_id)
    elif m.kind == "receipt" and m.expected_ml and m.litres_ml < m.expected_ml:
        raise_alert(db, "short_delivery", "medium", f"{m.store.code if m.store else ''} received {litres(m.expected_ml - m.litres_ml)} L less than ordered",
                    f"Slip {m.slip_no}: {litres(m.litres_ml)} L received against {litres(m.expected_ml)} L on {m.reference or 'the order'}.",
                    m.id, movement_id=m.id, store_id=m.store_id)
    elif m.kind == "receipt" and m.expected_ml and m.litres_ml > m.expected_ml:
        _check_over_delivery(db, m)

    if m.kind in ("outside", "purchase", "receipt"):
        _check_receipt_evidence(db, m)
    if m.kind == "purchase" and m.barrel_count:
        _check_barrel_batch(db, m)
    if m.kind == "receipt" and m.purchase_id and m.barrels_arrived is not None:
        _check_barrel_arrival(db, m)

    if m.kind == "purchase" and m.duplicate_receipt:
        raise_alert(db, "duplicate_receipt", "high", f"Receipt {m.reference} recorded twice",
                    f"Purchase {m.slip_no} uses a receipt number already saved for this station.", m.id, movement_id=m.id)

    if m.kind == "outside":
        if m.duplicate_receipt:
            raise_alert(db, "duplicate_receipt", "high", f"Receipt {m.reference} recorded twice",
                        f"Slip {m.slip_no} for {_asset_label(asset)} uses a receipt number already saved for this station.",
                        m.id, movement_id=m.id, asset_id=m.asset_id)
        if m.plate_mismatch:
            raise_alert(db, "plate_mismatch", "medium", f"Receipt plate differs from {_asset_label(asset)}",
                        f"Slip {m.slip_no}, receipt {m.reference}. The storekeeper saved it anyway.", m.id,
                        movement_id=m.id, asset_id=m.asset_id)
        if m.authorised_ml and m.litres_ml < m.authorised_ml:
            raise_alert(db, "receipt_below_authorised", "medium",
                        f"Receipt {litres(m.authorised_ml - m.litres_ml)} L below slip for {_asset_label(asset)}",
                        f"Authorised {litres(m.authorised_ml)} L, receipt {litres(m.litres_ml)} L ({m.reference}). Only the receipt litres count.",
                        m.id, movement_id=m.id, asset_id=m.asset_id)


def _check_over_delivery(db: Session, m: Movement) -> None:
    """More litres added than the paper says: a typing slip, or stock that is not in the tank."""
    over = m.litres_ml - m.expected_ml
    # A small difference can be the dip or the meter: high only past the limit used for stock counts.
    limit = max(m.expected_ml * setting_float(db, "count_gap_percent") / 100, setting_float(db, "count_gap_litres") * 1000)
    purchase = db.get(Movement, m.purchase_id) if m.purchase_id else None
    if purchase is None:
        against, paper = "than the delivery note", f"on {m.reference or 'the delivery note'}"
    elif purchase.kind == "transfer":
        against, paper = "than was sent", f"sent on {purchase.slip_no}"
    else:
        against, paper = "than was bought", f"bought on {purchase.slip_no} (receipt {purchase.reference})"
    raise_alert(db, "over_delivery", "high" if over > limit else "medium",
                f"{m.store.code if m.store else 'The store'} added {litres(over)} L more {against}",
                f"Slip {m.slip_no}: {litres(m.litres_ml)} L added against {litres(m.expected_ml)} L {paper}. "
                "Recorded stock may be higher than the tank. Check the litres typed.",
                m.id, movement_id=m.id, store_id=m.store_id)


def _hamming(a: str, b: str) -> int:
    return bin(int(a, 16) ^ int(b, 16)).count("1")


def _check_receipt_evidence(db: Session, m: Movement) -> None:
    """Station receipts and delivery notes: no photo, values changed after the camera read them, photo used before."""
    what = "delivery note" if m.kind == "receipt" else "station receipt"
    if m.no_photo_reason:
        raise_alert(db, "no_photo", "medium", f"{m.slip_no}: {what} typed in without a photo",
                    f"{litres(m.litres_ml)} L. Reason given: {m.no_photo_reason}", m.id, movement_id=m.id,
                    asset_id=m.asset_id, store_id=m.store_id)
    changes = []
    # A delivery that differs from its note was not "changed by hand": the short or over delivery alert covers it.
    note_kept = m.kind == "receipt" and m.expected_ml == m.read_litres_ml
    if m.read_litres_ml is not None and m.read_litres_ml != m.litres_ml and not note_kept:
        changes.append(f"litres {litres(m.read_litres_ml)} read, {litres(m.litres_ml)} saved")
    if m.read_reference and m.read_reference.upper() != (m.reference or "").upper():
        changes.append(f"number {m.read_reference} read, {m.reference} saved")
    if m.read_amount_cents is not None and m.amount_cents is not None and m.read_amount_cents != m.amount_cents:
        changes.append(f"amount Rs {m.read_amount_cents / 100:,.2f} read, Rs {m.amount_cents / 100:,.2f} saved")
    if changes:
        more = m.read_litres_ml is not None and m.litres_ml > m.read_litres_ml and not note_kept
        raise_alert(db, "reading_changed", "high" if more else "medium", f"{m.slip_no}: {what} values changed by hand",
                    "; ".join(changes).capitalize() + ". Compare with the photo.", m.id, movement_id=m.id,
                    asset_id=m.asset_id, store_id=m.store_id)
    if m.photo_fingerprint:
        since = m.occurred_at - timedelta(days=FINGERPRINT_DAYS)
        others = db.execute(select(Movement.id, Movement.slip_no, Movement.photo_fingerprint).where(
            Movement.photo_fingerprint != "", Movement.id != m.id, Movement.occurred_at >= since)).all()
        for other_id, other_slip, fingerprint in others:
            if _hamming(fingerprint, m.photo_fingerprint) <= FINGERPRINT_DISTANCE:
                raise_alert(db, "photo_reused", "high", f"{m.slip_no}: the same {what} photo is on {other_slip}",
                            f"The photo matches the one saved with {other_slip}. One receipt may have been used twice.",
                            m.id, movement_id=m.id, asset_id=m.asset_id, store_id=m.store_id)
                break


def check_photo_copy(db: Session, m: Movement, sha256: str) -> None:
    """The exact same photo file uploaded for two entries (as the original or as added evidence)."""
    from .models import Evidence
    other = db.scalar(select(Photo.movement_id).where(Photo.sha256 == sha256, Photo.movement_id != m.id)) or \
        db.scalar(select(Evidence.movement_id).where(Evidence.sha256 == sha256, Evidence.movement_id != m.id))
    if other:
        first = db.get(Movement, other)
        raise_alert(db, "photo_reused", "high", f"{m.slip_no}: the same photo file is on {first.slip_no if first else 'another entry'}",
                    "Two entries were saved with one photo.", m.id, movement_id=m.id, asset_id=m.asset_id, store_id=m.store_id)


def check_evidence_fingerprint(db: Session, m: Movement, fingerprint: str) -> None:
    """A photo added later that looks like the receipt of another entry."""
    if not fingerprint:
        return
    since = m.occurred_at - timedelta(days=FINGERPRINT_DAYS)
    others = db.execute(select(Movement.id, Movement.slip_no, Movement.photo_fingerprint).where(
        Movement.photo_fingerprint != "", Movement.id != m.id, Movement.occurred_at >= since)).all()
    for _, other_slip, other_fp in others:
        if _hamming(other_fp, fingerprint) <= FINGERPRINT_DISTANCE:
            raise_alert(db, "photo_reused", "high", f"{m.slip_no}: the photo added later matches {other_slip}",
                        f"A photo added to {m.slip_no} looks like the receipt saved with {other_slip}.",
                        f"ev:{m.id}:{fingerprint}", movement_id=m.id, asset_id=m.asset_id, store_id=m.store_id)
            return


def _check_refuel(db: Session, m: Movement, asset: Asset) -> None:
    window = timedelta(hours=setting_float(db, "refuel_hours"))
    near = timedelta(hours=setting_float(db, "two_places_hours"))
    others = db.scalars(select(Movement).where(
        Movement.asset_id == asset.id, Movement.id != m.id, Movement.kind.in_(("issue", "outside")),
        Movement.occurred_at > m.occurred_at - window, Movement.occurred_at < m.occurred_at + window,
    ).order_by(Movement.occurred_at)).all()
    for other in others:
        pair = ":".join(sorted((m.id, other.id)))
        gap = abs(_aware(m.occurred_at) - _aware(other.occurred_at))
        hours = gap.total_seconds() / 3600
        different_place = (m.kind, m.store_id, m.station_id) != (other.kind, other.store_id, other.station_id)
        if different_place and gap <= near:
            raise_alert(db, "two_places", "high", f"{asset.plate} fuelled at two places {hours:.1f} h apart",
                        f"{other.slip_no} at {_place(other)} and {m.slip_no} at {_place(m)}.", pair,
                        movement_id=m.id, asset_id=asset.id)
        else:
            raise_alert(db, "refuel_too_soon", "high", f"{asset.plate} refuelled again after {hours:.1f} h",
                        f"{other.slip_no} ({litres(other.litres_ml)} L) then {m.slip_no} ({litres(m.litres_ml)} L).", pair,
                        movement_id=m.id, asset_id=asset.id)


def check_count(db: Session, c: StockCount) -> None:
    resolve_where(db, None, f"Counted with {c.slip_no}", rule="count_overdue", store_id=c.store_id)
    diff = c.counted_ml - c.expected_ml
    limit = max(abs(c.expected_ml) * setting_float(db, "count_gap_percent") / 100, setting_float(db, "count_gap_litres") * 1000)
    if diff == 0:
        c.status = "matched"
        return
    severity = "high" if abs(diff) > limit else "low"
    word = "short" if diff < 0 else "over"
    raise_alert(db, "count_gap", severity, f"{c.store.code}: stock {litres(abs(diff))} L {word}",
                f"Counted {litres(c.counted_ml)} L, recorded {litres(c.expected_ml)} L. Count {c.slip_no}.",
                c.id, count_id=c.id, store_id=c.store_id)


def check_meter(db: Session, r: MeterReading) -> None:
    """Litres the pump meter moved since the last reading against the litres on slips issued from that tank."""
    prev = db.scalars(select(MeterReading).where(MeterReading.store_id == r.store_id, MeterReading.id != r.id,
                                                 MeterReading.occurred_at <= r.occurred_at)
                      .order_by(MeterReading.occurred_at.desc()).limit(1)).first()
    if prev is None:
        return
    code = r.store.code
    when = _local(r.occurred_at).strftime("%d %b %H:%M")
    if r.reading_ml < prev.reading_ml:
        raise_alert(db, "meter_gap", "high", f"{code}: pump meter went backwards",
                    f"Read {litres(r.reading_ml)} L at {when}, but {litres(prev.reading_ml)} L earlier. "
                    "Check the reading, or note it if the meter was replaced.", f"back:{r.id}", store_id=r.store_id)
        return
    pumped = r.reading_ml - prev.reading_ml
    slips = -(db.scalar(select(func.coalesce(func.sum(Movement.store_delta_ml), 0)).where(
        Movement.store_id == r.store_id, Movement.kind == "issue",
        Movement.occurred_at > prev.occurred_at, Movement.occurred_at <= r.occurred_at)) or 0)
    gap = pumped - slips
    if abs(gap) <= setting_float(db, "meter_gap_litres") * 1000:
        return
    word = "more than" if gap > 0 else "less than"
    severity = "high" if gap > 0 else "medium"
    raise_alert(db, "meter_gap", severity, f"{code}: pump gave {litres(abs(gap))} L {word} the slips",
                f"Meter moved {litres(pumped)} L between {_local(prev.occurred_at).strftime('%d %b %H:%M')} and {when}; "
                f"slips from this tank add up to {litres(slips)} L.", f"gap:{r.id}", store_id=r.store_id)


def check_correction(db: Session, cr: CorrectionRequest) -> None:
    m = cr.movement
    raise_alert(db, "correction_requested", "medium",
                f"Correction requested: {litres(m.litres_ml)} to {litres(cr.proposed_ml)} L",
                f"Slip {m.slip_no}. Reason: {cr.reason}", cr.id, correction_id=cr.id, movement_id=m.id)
    _check_many_corrections(db, cr.requested_by, cr.requested_at)


def check_reprint(db: Session, r: Reprint) -> None:
    _check_many_corrections(db, r.printed_by, r.occurred_at)


def _check_many_corrections(db: Session, user_id: str | None, when: datetime) -> None:
    if not user_id:
        return
    since = _aware(when) - timedelta(days=7)
    corrections = db.scalar(select(func.count()).select_from(CorrectionRequest).where(
        CorrectionRequest.requested_by == user_id, CorrectionRequest.requested_at > since)) or 0
    reprints = db.scalar(select(func.count()).select_from(Reprint).where(
        Reprint.printed_by == user_id, Reprint.occurred_at > since)) or 0
    if corrections + reprints > setting_float(db, "corrections_per_week"):
        user = db.get(User, user_id)
        week = _local(when).strftime("%G-W%V")
        raise_alert(db, "many_corrections", "low", f"{user.name if user else 'A storekeeper'}: {corrections} corrections, {reprints} reprints this week",
                    "Frequent fixes can point to training needs or to slips being reused.", f"{user_id}:{week}")


def run_periodic(db: Session, now: datetime | None = None) -> None:
    """Rules that depend on time passing rather than on a new entry."""
    now = now or datetime.now(timezone.utc)
    if settings.bc_enabled:
        cutoff = now - timedelta(days=setting_float(db, "unposted_days"))
        stale = db.scalars(select(Movement).where(
            Movement.kind.in_(("issue", "receipt")), Movement.erp_status == "pending", Movement.occurred_at < cutoff)).all()
        for m in stale:
            if settings.bc_go_live and _local(m.occurred_at).date() < settings.bc_go_live:
                continue
            raise_alert(db, "slip_unposted", "medium", f"{m.slip_no} not posted in BC yet",
                        f"{litres(m.litres_ml)} L on {_local(m.occurred_at).strftime('%d %b')}. Post it with the slip number in External Document No.",
                        m.id, movement_id=m.id, store_id=m.store_id)
        _check_bc_missing(db, now)
    _check_typed_ratio(db, now)
    _check_transit(db, now)
    _check_counts_overdue(db, now)
    check_sensor_readings(db, now)


def _check_counts_overdue(db: Session, now: datetime) -> None:
    from .health import count_due_since  # health imports ledger only; kept local to avoid a cycle later
    days = setting_float(db, "count_days")
    for s in db.scalars(select(Store).where(Store.active.is_(True))):
        since = count_due_since(db, s)
        if since is None or now - since <= timedelta(days=days):
            continue
        raise_alert(db, "count_overdue", "medium", f"{s.code}: stock count overdue",
                    f"Not counted since {_local(since).strftime('%d %b')}. Counts are due every {days:g} days.",
                    f"{s.id}:{_local(since).date()}", store_id=s.id)


def _check_transit(db: Session, now: datetime) -> None:
    late = now - timedelta(hours=setting_float(db, "transit_hours"))
    received = select(Movement.purchase_id).where(Movement.purchase_id.is_not(None))
    for p in db.scalars(select(Movement).where(Movement.kind.in_(("purchase", "transfer")), Movement.occurred_at < late,
                                               Movement.id.not_in(received))):
        if p.kind == "transfer":
            to = p.dest_store
            detail = (f"Sent from {p.store.code if p.store else 'a store'} on {_local(p.occurred_at).strftime('%d %b %H:%M')} "
                      f"to {to.code if to else 'a store'}. Ask that storekeeper to record it on arrival.")
        else:
            to = p.store
            detail = (f"Bought at {_place(p)} on {_local(p.occurred_at).strftime('%d %b %H:%M')}, receipt {p.reference}, "
                      f"for {to.code if to else 'a store'}. Ask the storekeeper to record it on arrival.")
        raise_alert(db, "transit_overdue", "medium", f"{p.slip_no}: {litres(p.litres_ml)} L not received yet", detail,
                    p.id, movement_id=p.id, store_id=to.id if to else None)


def _check_bc_missing(db: Session, now: datetime) -> None:
    grace = timedelta(hours=setting_float(db, "bc_unmatched_hours"))
    store_locations = {s.bc_location_code or s.code for s in db.scalars(select(Store).where(Store.active.is_(True)))}
    entries = db.scalars(select(BcEntry).where(BcEntry.movement_id.is_(None), BcEntry.quantity_ml < 0,
                                               BcEntry.location_code.in_(store_locations))).all()
    for e in entries:
        if settings.bc_go_live and e.posting_date < settings.bc_go_live.isoformat():
            continue
        if _aware(e.fetched_at) > now - grace:
            continue
        raise_alert(db, "bc_missing_slip", "high", f"BC {e.document_no}: {litres(-e.quantity_ml)} L with no app slip",
                    f"Posted {e.posting_date} at {e.location_code}. Fuel may have been issued without the tablet, or the slip number was not typed in External Document No.",
                    str(e.entry_no), bc_entry_no=e.entry_no)


def _check_typed_ratio(db: Session, now: datetime) -> None:
    """Once a day is over: storekeepers who typed plate digits for a large share of issues."""
    day = _local(now).date() - timedelta(days=1)
    start = datetime.combine(day, datetime.min.time(), settings.timezone).astimezone(timezone.utc)
    end = start + timedelta(days=1)
    rows = db.execute(select(Movement.recorded_by, Movement.scan_method, func.count()).where(
        Movement.kind == "issue", Movement.dest_type == "asset", Movement.occurred_at >= start, Movement.occurred_at < end,
    ).group_by(Movement.recorded_by, Movement.scan_method)).all()
    totals: dict[str, dict[str, int]] = {}
    for user_id, method, count in rows:
        if user_id:
            totals.setdefault(user_id, {})[method or ""] = count
    ratio = setting_float(db, "typed_ratio_percent") / 100
    minimum = setting_float(db, "typed_min_issues")
    for user_id, methods in totals.items():
        total = sum(methods.values())
        typed = total - methods.get("qr", 0)
        if total >= minimum and typed / total > ratio:
            user = db.get(User, user_id)
            raise_alert(db, "typed_instead_of_scanned", "medium",
                        f"{user.name if user else 'A storekeeper'} typed {typed} of {total} vehicles on {day.strftime('%d %b')}",
                        "Labels may be missing or damaged, or issues may be recorded for vehicles that were not there.",
                        f"{user_id}:{day.isoformat()}")


def open_alert_filter():
    return and_(Alert.status == "open", or_(Alert.severity == "high", Alert.severity == "medium", Alert.severity == "low"))


# ---------------------------------------------------------------- tank level sensors

SENSOR_DELAY = timedelta(hours=2)  # give tablets time to send their slips before comparing


def _recorded_at(db: Session, store_id: str, t: datetime) -> int:
    return db.scalar(select(func.coalesce(func.sum(Movement.store_delta_ml), 0)).where(
        Movement.store_id == store_id, Movement.occurred_at <= t)) or 0


def check_sensor_readings(db: Session, now: datetime | None = None) -> None:
    """Compare each tank sensor reading with the slips: between readings, and against recorded stock."""
    from .models import SensorReading
    now = now or datetime.now(timezone.utc)
    tolerance = int(setting_float(db, "sensor_gap_litres") * 1000)
    ready = db.scalars(select(SensorReading).where(SensorReading.checked.is_(False), SensorReading.occurred_at <= now - SENSOR_DELAY)
                       .order_by(SensorReading.store_id, SensorReading.occurred_at)).all()
    latest: dict[str, SensorReading] = {}
    for r in ready:
        store = db.get(Store, r.store_id)
        prev = db.scalar(select(SensorReading).where(SensorReading.store_id == r.store_id, SensorReading.checked.is_(True),
                                                     SensorReading.occurred_at < r.occurred_at)
                         .order_by(SensorReading.occurred_at.desc()).limit(1))
        r.checked = True
        db.flush()
        latest[r.store_id] = r
        if prev is None:
            continue
        slips = db.scalar(select(func.coalesce(func.sum(Movement.store_delta_ml), 0)).where(
            Movement.store_id == r.store_id, Movement.occurred_at > prev.occurred_at, Movement.occurred_at <= r.occurred_at)) or 0
        gap = (r.level_ml - prev.level_ml) - slips
        stamp = f"{_local(prev.occurred_at).strftime('%d %b %H:%M')} to {_local(r.occurred_at).strftime('%H:%M')}"
        if gap < -tolerance:
            raise_alert(db, "sensor_drop", "high", f"{store.code}: {litres(-gap)} L left the tank with no slip",
                        f"The level sensor fell {litres(prev.level_ml - r.level_ml)} L from {stamp}; slips account for "
                        f"{litres(-slips) if slips < 0 else '0'} L.", f"{r.store_id}:{r.id}", store_id=r.store_id)
        elif gap > tolerance:
            raise_alert(db, "sensor_rise", "medium", f"{store.code}: {litres(gap)} L came in with no receipt",
                        f"The level sensor rose from {stamp} more than the receipts show. A delivery may not be recorded yet.",
                        f"{r.store_id}:{r.id}", store_id=r.store_id)
    for store_id, r in latest.items():
        recorded = _recorded_at(db, store_id, r.occurred_at)
        if abs(r.level_ml - recorded) > tolerance:
            store = db.get(Store, store_id)
            raise_alert(db, "sensor_stock", "medium", f"{store.code}: sensor shows {litres(r.level_ml)} L, records {litres(recorded)} L",
                        f"At {_local(r.occurred_at).strftime('%d %b %H:%M')} the tank sensor and the recorded stock differ by "
                        f"{litres(abs(r.level_ml - recorded))} L. A count will settle it.",
                        f"{store_id}:{_local(r.occurred_at).date()}", store_id=store_id)


# ---------------------------------------------------------------- barrel batches (fuel bought into barrels)

def _seal_count(m: Movement) -> int | None:
    """Barrels covered by a numbered seal range, when both ends are numbers with the same prefix."""
    import re
    a, b = re.match(r"^(.*?)(\d+)$", m.seal_from or ""), re.match(r"^(.*?)(\d+)$", m.seal_to or "")
    if not a or not b or a.group(1) != b.group(1):
        return None
    return int(b.group(2)) - int(a.group(2)) + 1


def _check_barrel_batch(db: Session, m: Movement) -> None:
    capacity = m.barrel_count * m.barrel_size_ml
    batch = f"{m.barrel_count} barrels of {litres(m.barrel_size_ml)} L"
    if m.litres_ml > capacity:
        raise_alert(db, "barrels_overfilled", "high", f"{m.slip_no}: receipt shows more fuel than the barrels hold",
                    f"Receipt {m.reference}: {litres(m.litres_ml)} L, but {batch} hold {litres(capacity)} L. "
                    "Check the receipt and the barrel count.", m.id, movement_id=m.id, store_id=m.store_id)
    if not m.seal_from:
        raise_alert(db, "no_seals", "medium", f"{m.slip_no}: barrels left the station without seal numbers",
                    f"{batch}. Without seals, fuel taken on the way cannot be traced.", m.id, movement_id=m.id, store_id=m.store_id)
        return
    seals = _seal_count(m)
    if seals is not None and seals != m.barrel_count:
        raise_alert(db, "seal_range", "medium", f"{m.slip_no}: {seals} seals for {m.barrel_count} barrels",
                    f"Seals {m.seal_from} to {m.seal_to} do not match the barrel count.", m.id, movement_id=m.id, store_id=m.store_id)


def _check_barrel_arrival(db: Session, m: Movement) -> None:
    import json
    purchase = db.get(Movement, m.purchase_id)
    if purchase is None or not purchase.barrel_count:
        return
    where = m.store.code if m.store else "the store"
    if m.barrels_arrived < purchase.barrel_count:
        raise_alert(db, "barrels_missing", "high", f"{purchase.barrel_count - m.barrels_arrived} barrels missing on arrival at {where}",
                    f"{purchase.slip_no} left the station with {purchase.barrel_count} barrels; {m.barrels_arrived} arrived ({m.slip_no}).",
                    m.id, movement_id=m.id, store_id=m.store_id)
    if m.seals_ok is False:
        raise_alert(db, "seal_broken", "high", f"Broken or missing seals on {purchase.slip_no}",
                    f"Found on arrival at {where} ({m.slip_no}): {m.seal_note or 'no seal numbers given'}. "
                    f"Seals were {purchase.seal_from} to {purchase.seal_to}.", m.id, movement_id=m.id, store_id=m.store_id)
    dips = json.loads(m.dips) if m.dips else []
    if not dips:
        return
    average = purchase.litres_ml / purchase.barrel_count
    short_ml = setting_float(db, "dip_short_litres") * 1000
    low = [d for d in dips if d["litres_ml"] < average - short_ml]
    if low:
        listed = ", ".join(f"{d['seal']}: {litres(d['litres_ml'])} L" for d in low)
        raise_alert(db, "dip_short", "medium", f"Dip check: {len(low)} of {len(dips)} barrels short on {purchase.slip_no}",
                    f"Average per barrel from the receipt is {litres(round(average))} L. Short: {listed}.",
                    m.id, movement_id=m.id, store_id=m.store_id)
