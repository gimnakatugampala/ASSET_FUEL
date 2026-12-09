"""Turn rows into JSON for the tablet and the admin app."""
from __future__ import annotations

import json

from .ledger import dt_to_ms
from .models import Alert, Asset, BcEntry, CorrectionRequest, Location, Movement, StockCount, Station, Store, User


def asset(a: Asset) -> dict:
    return {"id": a.id, "code": a.code, "kind": a.kind, "plate": a.plate, "plate_digits": a.plate_digits,
            "asset_type": a.asset_type, "ownership": a.ownership, "rental_supplier": a.rental_supplier,
            "tank_ml": a.tank_ml, "home_location_code": a.home_location_code, "fuel_card_no": a.fuel_card_no, "active": a.active,
            "label_printed_at": dt_to_ms(a.label_printed_at), "label_printed_by": a.label_printed_by}


def location(l: Location) -> dict:
    return {"code": l.code, "name": l.name, "active": l.active, "from_bc": l.from_bc, "receives_barrels": l.receives_barrels}


def station(s: Station) -> dict:
    return {"id": s.id, "name": s.name, "branch": s.branch, "bc_vendor_no": s.bc_vendor_no, "active": s.active}


def store(s: Store, stock_ml: int | None = None) -> dict:
    data = {"id": s.id, "code": s.code, "name": s.name, "location_code": s.location_code,
            "location_name": s.location.name if s.location else "", "bc_location_code": s.bc_location_code,
            "fuel": s.fuel, "capacity_ml": s.capacity_ml, "active": s.active, "has_meter": s.has_meter,
            "barrel_mode": s.barrel_mode}
    if stock_ml is not None:
        data["stock_ml"] = stock_ml
    return data


def user(u: User) -> dict:
    return {"id": u.id, "name": u.name, "username": u.username, "email": u.email, "role": u.role,
            "store_id": u.store_id, "active": u.active, "has_pin": bool(u.pin_hash),
            "notify_email": u.notify_email, "phone": u.phone, "notify_text": u.notify_text, "last_seen_at": dt_to_ms(u.last_seen_at)}


def storekeeper_for_tablet(u: User) -> dict:
    return {"id": u.id, "name": u.name, "pin_hash": u.pin_hash, "active": u.active and bool(u.pin_hash)}


def movement(m: Movement, names: dict[str, str] | None = None) -> dict:
    names = names or {}
    return {
        "id": m.id, "kind": m.kind, "slip_no": m.slip_no, "store_id": m.store_id,
        "store_code": m.store.code if m.store else None, "dest_type": m.dest_type, "asset_id": m.asset_id,
        "asset_plate": m.asset.plate if m.asset else None, "asset_kind": m.asset.kind if m.asset else None,
        "asset_ownership": m.asset.ownership if m.asset else None,
        "dest_location_code": m.dest_location_code, "station_id": m.station_id,
        "station_name": m.station.name if m.station else None, "litres_ml": m.litres_ml,
        "store_delta_ml": m.store_delta_ml, "asset_delta_ml": m.asset_delta_ml, "expected_ml": m.expected_ml,
        "authorised_ml": m.authorised_ml, "reference": m.reference, "reading": m.reading, "note": m.note,
        "scan_method": m.scan_method, "plate_mismatch": m.plate_mismatch, "corrects_id": m.corrects_id,
        "recorded_by": m.recorded_by, "recorded_by_name": names.get(m.recorded_by or "", m.recorder.name if m.recorder else None),
        "device_id": m.device_id, "occurred_at": dt_to_ms(m.occurred_at), "received_at": dt_to_ms(m.received_at),
        "duplicate_receipt": m.duplicate_receipt, "has_photo": m.has_photo, "erp_status": m.erp_status,
        "erp_document_no": m.erp_document_no, "erp_linked_by": m.erp_linked_by, "erp_posted_at": dt_to_ms(m.erp_posted_at),
        "requested_by_name": m.requested_by_name, "requested_by_title": m.requested_by_title,
        "certified_by_name": m.certified_by_name, "certified_by_title": m.certified_by_title,
        "signatures": [r for r in (m.signed_roles or "").split(",") if r],
        "amount_cents": m.amount_cents, "receipt_date": m.receipt_date, "receipt_plate": m.receipt_plate,
        "read_litres_ml": m.read_litres_ml, "read_reference": m.read_reference, "read_amount_cents": m.read_amount_cents,
        "no_photo_reason": m.no_photo_reason, "photo_fingerprint": m.photo_fingerprint, "purchase_id": m.purchase_id, "work_site_code": m.work_site_code,
        "evidence_reviewed_at": dt_to_ms(m.evidence_reviewed_at) if m.evidence_reviewed_at else None,
        "dest_store_id": m.dest_store_id, "dest_store_code": m.dest_store.code if m.dest_store else None,
        "barrel_count": m.barrel_count, "barrel_size_ml": m.barrel_size_ml, "seal_from": m.seal_from, "seal_to": m.seal_to,
        "barrels_arrived": m.barrels_arrived, "seals_ok": m.seals_ok, "seal_note": m.seal_note,
        "dips": json.loads(m.dips) if m.dips else [],
    }


def count(c: StockCount) -> dict:
    return {"id": c.id, "slip_no": c.slip_no, "store_id": c.store_id, "store_code": c.store.code if c.store else None,
            "expected_ml": c.expected_ml, "counted_ml": c.counted_ml, "difference_ml": c.counted_ml - c.expected_ml,
            "note": c.note, "status": c.status, "counted_by": c.counted_by, "occurred_at": dt_to_ms(c.occurred_at),
            "decided_by": c.decided_by, "decided_at": dt_to_ms(c.decided_at), "decision_reason": c.decision_reason,
            "adjustment_id": c.adjustment_id}


def correction(c: CorrectionRequest) -> dict:
    return {"id": c.id, "movement_id": c.movement_id, "slip_no": c.movement.slip_no if c.movement else None,
            "original_ml": c.movement.litres_ml if c.movement else None, "proposed_ml": c.proposed_ml,
            "reason": c.reason, "status": c.status, "requested_by": c.requested_by,
            "requested_at": dt_to_ms(c.requested_at), "decided_by": c.decided_by, "decided_at": dt_to_ms(c.decided_at),
            "decision_note": c.decision_note, "adjustment_id": c.adjustment_id}


def alert(a: Alert) -> dict:
    return {"id": a.id, "rule": a.rule, "severity": a.severity, "title": a.title, "detail": a.detail,
            "movement_id": a.movement_id, "store_id": a.store_id, "asset_id": a.asset_id, "count_id": a.count_id,
            "correction_id": a.correction_id, "bc_entry_no": a.bc_entry_no, "barrel_id": a.barrel_id, "status": a.status,
            "created_at": dt_to_ms(a.created_at), "resolved_by": a.resolved_by, "resolved_at": dt_to_ms(a.resolved_at),
            "resolution": a.resolution}


def bc_entry(e: BcEntry) -> dict:
    return {"entry_no": e.entry_no, "posting_date": e.posting_date, "entry_type": e.entry_type,
            "document_no": e.document_no, "external_document_no": e.external_document_no,
            "description": e.description, "location_code": e.location_code, "quantity_ml": e.quantity_ml,
            "movement_id": e.movement_id, "match": e.match}


def meter(r) -> dict:
    return {"id": r.id, "store_id": r.store_id, "store_code": r.store.code if r.store else None, "reading_ml": r.reading_ml,
            "note": r.note, "recorded_by": r.recorded_by, "occurred_at": dt_to_ms(r.occurred_at)}


def barrel(b) -> dict:
    return {"id": b.id, "code": b.code, "store_id": b.store_id, "store_code": b.store.code if b.store else None,
            "status": b.status, "site_code": b.site_code, "note": b.note, "active": b.status not in ("lost", "disposed"),
            "label_printed_at": dt_to_ms(b.label_printed_at) if b.label_printed_at else None,
            "updated_at": dt_to_ms(b.updated_at) if b.updated_at else None}


def barrel_event(e, names: dict[str, str] | None = None) -> dict:
    names = names or {}
    return {"id": e.id, "barrel_id": e.barrel_id, "barrel_code": e.barrel.code if e.barrel else None,
            "from_status": e.from_status, "to_status": e.to_status, "site_code": e.site_code, "note": e.note,
            "state": e.state, "recorded_by": e.recorded_by, "recorded_by_name": names.get(e.recorded_by or "", None),
            "occurred_at": dt_to_ms(e.occurred_at), "decided_at": dt_to_ms(e.decided_at) if e.decided_at else None,
            "decision_note": e.decision_note}


def evidence(e, names: dict[str, str] | None = None) -> dict:
    names = names or {}
    return {"id": e.id, "movement_id": e.movement_id, "request_id": e.request_id, "note": e.note,
            "read_litres_ml": e.read_litres_ml, "read_reference": e.read_reference, "read_amount_cents": e.read_amount_cents,
            "ocr_text": e.ocr_text, "photo_fingerprint": e.photo_fingerprint, "has_photo": bool(e.path),
            "recorded_by": e.recorded_by, "recorded_by_name": names.get(e.recorded_by or "", None),
            "occurred_at": dt_to_ms(e.occurred_at), "received_at": dt_to_ms(e.received_at)}


def evidence_request(r) -> dict:
    return {"id": r.id, "movement_id": r.movement_id, "slip_no": r.movement.slip_no if r.movement else None,
            "note": r.note, "status": r.status, "requested_at": dt_to_ms(r.requested_at),
            "done_at": dt_to_ms(r.done_at) if r.done_at else None}


def expected_delivery(d) -> dict:
    return {"id": d.id, "document_no": d.document_no, "line_no": d.line_no, "vendor": d.vendor,
            "location_code": d.location_code, "store_id": d.store_id, "outstanding_ml": d.outstanding_ml,
            "expected_date": d.expected_date, "status": d.status, "movement_id": d.movement_id,
            "fetched_at": dt_to_ms(d.fetched_at) if d.fetched_at else None}
