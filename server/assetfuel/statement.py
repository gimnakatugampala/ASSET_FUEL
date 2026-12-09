"""Check a filling station's statement (bill) against the receipts recorded on the tablets (FR-26).

The station bills the company for every fill on a company slip. Each statement line should match one
outside fill or purchase recorded at that station. Lines with no record are fuel the company pays for
that nobody recorded; records with no line may be on the wrong station or not a real fill.
"""
from __future__ import annotations

import csv
import io
import re
from datetime import date, datetime, timedelta

from openpyxl import load_workbook
from sqlalchemy import select
from sqlalchemy.orm import Session

from .alerts import raise_alert
from .config import settings
from .ledger import litres, plate_key
from .models import Asset, Movement, Station

HEADERS = {
    "date": ("date", "txn date", "transaction date", "bill date", "date & time", "date and time"),
    "receipt": ("receipt", "receipt no", "receipt no.", "bill no", "bill no.", "invoice", "invoice no", "invoice no.", "ref", "reference",
                "voucher", "voucher no"),
    "plate": ("vehicle", "vehicle no", "vehicle no.", "plate", "registration", "veh no"),
    "litres": ("litres", "liters", "qty", "quantity", "qty (l)", "volume", "ltrs"),
    "amount": ("amount", "value", "total", "amount (rs)", "rs", "net amount"),
    "card": ("card", "card no", "card no.", "card number", "fuel card", "fleet card"),
}


def _number(text: str) -> float | None:
    text = re.sub(r"[^0-9.\-]", "", text.replace(",", ""))
    try:
        return float(text) if text else None
    except ValueError:
        return None


def _day(text: str) -> date | None:
    """The day of a statement line. Excel dates arrive as "2026-11-23 00:00:00"; typed ones as 23/11/2026."""
    first = text.strip().split(" ")[0]
    for fmt in ("%Y-%m-%d", "%d/%m/%Y", "%d-%m-%Y", "%d.%m.%Y", "%d/%m/%y"):
        try:
            return datetime.strptime(first, fmt).date()
        except ValueError:
            continue
    return None


def read_lines(filename: str, content: bytes) -> list[dict]:
    if filename.lower().endswith(".csv"):
        table = [row for row in csv.reader(io.StringIO(content.decode("utf-8-sig")))]
    else:
        sheet = load_workbook(io.BytesIO(content), read_only=True, data_only=True).active
        table = [["" if v is None else (v.isoformat(sep=" ") if isinstance(v, datetime) else str(v)) for v in row]
                 for row in sheet.iter_rows(values_only=True)]
    header = next((i for i, row in enumerate(table[:15]) if any(c.strip().lower() in HEADERS["litres"] for c in row)), None)
    if header is None:
        raise ValueError("Add a header row with a 'Litres' (or 'Qty') column")
    names = [c.strip().lower() for c in table[header]]
    cols = {k: next((i for i, n in enumerate(names) if n in opts), None) for k, opts in HEADERS.items()}
    out = []
    for n, row in enumerate(table[header + 1:], start=header + 2):
        get = lambda k: row[cols[k]].strip() if cols[k] is not None and cols[k] < len(row) else ""
        qty = _number(get("litres"))
        if not qty or qty <= 0:
            continue
        amount = _number(get("amount"))
        out.append({"row": n, "date": _day(get("date")), "receipt": get("receipt").strip().upper().lstrip("0") or "",
                    "plate": get("plate").upper(), "card": "".join(ch for ch in get("card").upper() if ch.isalnum()),
                    "litres_ml": round(qty * 1000),
                    "amount_cents": round(amount * 100) if amount is not None else None})
    return out


def check(db: Session, station: Station, lines: list[dict], start: date, end: date) -> dict:
    since = datetime.combine(start - timedelta(days=1), datetime.min.time(), settings.timezone)
    until = datetime.combine(end + timedelta(days=2), datetime.min.time(), settings.timezone)
    records = db.scalars(select(Movement).where(Movement.station_id == station.id, Movement.kind.in_(("outside", "purchase")),
                                                Movement.occurred_at >= since, Movement.occurred_at < until)).all()
    unused = {m.id: m for m in records}
    matched, missing = [], []
    # A fleet card number on the statement names the vehicle even when the plate column is empty.
    cards = {a.fuel_card_no: a for a in db.scalars(select(Asset).where(Asset.fuel_card_no.is_not(None)))}
    for line in lines:
        card_asset = cards.get(line.get("card") or "")
        if card_asset is not None and not line["plate"]:
            line["plate"] = card_asset.plate
    tolerance = 500  # 0.5 L of rounding on a station bill
    for line in lines:
        m = None
        if line["receipt"]:
            m = next((r for r in unused.values() if (r.reference or "").strip().upper().lstrip("0") == line["receipt"]), None)
        if m is None:  # same day, same litres, and the plate if the statement has one
            for r in unused.values():
                local_day = r.occurred_at.astimezone(settings.timezone).date()
                if line["date"] and abs((local_day - line["date"]).days) > 1:
                    continue
                if abs(r.litres_ml - line["litres_ml"]) > tolerance:
                    continue
                if line["plate"] and r.asset and plate_key(r.asset.plate) != plate_key(line["plate"]):
                    continue
                m = r
                break
        if m is None:
            missing.append(line)
            continue
        del unused[m.id]
        diff = line["litres_ml"] - m.litres_ml
        amount_diff = (line["amount_cents"] - m.amount_cents) if line["amount_cents"] is not None and m.amount_cents is not None else None
        matched.append({**line, "date": line["date"].isoformat() if line["date"] else None, "movement_id": m.id,
                        "slip_no": m.slip_no, "recorded_ml": m.litres_ml, "difference_ml": diff, "amount_difference_cents": amount_diff})
        if abs(diff) > tolerance:
            raise_alert(db, "statement_mismatch", "high" if diff > 0 else "medium",
                        f"{station.name} billed {litres(line['litres_ml'])} L for {m.slip_no}, recorded {litres(m.litres_ml)} L",
                        f"Statement row {line['row']}, receipt {line['receipt'] or m.reference}. Check the receipt photo.",
                        f"{m.id}:{line['litres_ml']}", movement_id=m.id, asset_id=m.asset_id)
    for line in missing:
        raise_alert(db, "statement_unrecorded", "high",
                    f"{station.name} billed {litres(line['litres_ml'])} L with no slip in the app",
                    f"Statement row {line['row']}: {line['date'] or 'no date'}, receipt {line['receipt'] or '-'}, "
                    f"{line['plate'] or 'no vehicle'}{', card ' + line['card'] if line.get('card') else ''}. Find who took this fuel.",
                    f"{station.id}:{line['receipt'] or line['row']}:{line['date']}:{line['litres_ml']}")
    in_range = [m for m in unused.values() if start <= m.occurred_at.astimezone(settings.timezone).date() <= end]
    return {
        "station": station.name, "start": start.isoformat(), "end": end.isoformat(), "lines": len(lines),
        "matched": matched,
        "not_recorded": [{**l, "date": l["date"].isoformat() if l["date"] else None} for l in missing],
        "not_on_statement": [{"movement_id": m.id, "slip_no": m.slip_no, "reference": m.reference, "litres_ml": m.litres_ml,
                              "plate": m.asset.plate if m.asset else None,
                              "date": m.occurred_at.astimezone(settings.timezone).date().isoformat()} for m in in_range],
        "statement_ml": sum(l["litres_ml"] for l in lines), "recorded_ml": sum(m["recorded_ml"] for m in matched) + sum(m.litres_ml for m in in_range),
    }
