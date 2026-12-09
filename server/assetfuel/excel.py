"""Excel import of vehicles and machines, and Excel export of fuel movements."""
from __future__ import annotations

import csv
import io
from datetime import datetime

from openpyxl import Workbook, load_workbook
from openpyxl.styles import Font, PatternFill
from sqlalchemy import select
from sqlalchemy.orm import Session

from .config import settings
from .ledger import litres, new_asset_code, find_asset_by_plate, normalise_plate, plate_digits, touch
from .models import Asset, Movement

HEADERS = {
    "plate": ("plate", "registration", "plate or machine id", "vehicle no", "vehicle", "machine id", "asset"),
    "kind": ("kind", "vehicle or machine"),
    "asset_type": ("type", "asset type"),
    "ownership": ("ownership", "company or rented", "owner"),
    "rental_supplier": ("rental supplier", "supplier"),
    "tank": ("tank", "tank litres", "tank size", "tank (l)"),
    "home": ("home location", "location", "site"),
}
MACHINE_WORDS = ("excavator", "loader", "dozer", "roller", "grader", "generator", "machine", "crusher", "backhoe", "jcb", "pc")


def _rows(filename: str, content: bytes) -> list[dict[str, str]]:
    if filename.lower().endswith(".csv"):
        reader = csv.reader(io.StringIO(content.decode("utf-8-sig")))
        table = [row for row in reader]
    else:
        sheet = load_workbook(io.BytesIO(content), read_only=True, data_only=True).active
        table = [["" if v is None else str(v) for v in row] for row in sheet.iter_rows(values_only=True)]
    header_index = next((i for i, row in enumerate(table[:10]) if any(c.strip().lower() in HEADERS["plate"] for c in row)), None)
    if header_index is None:
        raise ValueError("Add a header row with a 'Plate' (or 'Registration' / 'Machine ID') column")
    names = [c.strip().lower() for c in table[header_index]]
    columns = {key: next((i for i, n in enumerate(names) if n in options), None) for key, options in HEADERS.items()}
    result = []
    for row in table[header_index + 1:]:
        get = lambda key: row[columns[key]].strip() if columns[key] is not None and columns[key] < len(row) else ""
        if get("plate"):
            result.append({key: get(key) for key in HEADERS})
    return result


def import_assets(db: Session, filename: str, content: bytes) -> dict:
    created = updated = 0
    problems: list[str] = []
    for number, row in enumerate(_rows(filename, content), start=2):
        plate = normalise_plate(row["plate"])
        kind_text = (row["kind"] or row["asset_type"]).lower()
        kind = "machine" if kind_text.startswith("m") or any(w in kind_text for w in MACHINE_WORDS) else "vehicle"
        ownership = "rented" if row["ownership"].lower().startswith("r") else "company"
        tank = None
        if row["tank"]:
            try:
                tank = int(float(row["tank"]) * 1000)
            except ValueError:
                problems.append(f"Row {number}: tank '{row['tank']}' is not a number")
        asset = find_asset_by_plate(db, plate)
        if asset is None:
            asset = Asset(code=new_asset_code(db, kind), kind=kind, plate=plate, plate_digits=plate_digits(plate))
            db.add(asset)
            created += 1
        else:
            updated += 1
        asset.asset_type = row["asset_type"] or asset.asset_type or ("Machine" if kind == "machine" else "Vehicle")
        asset.ownership = ownership
        asset.rental_supplier = row["rental_supplier"] if ownership == "rented" else ""
        if tank:
            asset.tank_ml = tank
        if row["home"]:
            asset.home_location_code = row["home"].upper()
        touch(db, asset)
    db.commit()
    return {"created": created, "updated": updated, "problems": problems}


def export_movements(rows: list[Movement]) -> bytes:
    book = Workbook()
    sheet = book.active
    sheet.title = "Fuel movements"
    head = ["Date and time", "Slip", "Type", "Store", "Vehicle / machine / site", "Ownership", "Station",
            "Litres", "Store change (L)", "Reference", "Reading", "Storekeeper", "Driver / received by", "Signed", "BC status",
            "BC document", "Amount (Rs)", "Work site"]
    sheet.append(head)
    for cell in sheet[1]:
        cell.font = Font(bold=True, color="FFFFFF")
        cell.fill = PatternFill("solid", fgColor="0F6E56")
    kinds = {"receipt": "Fuel received", "issue": "Fuel given", "outside": "Outside station", "purchase": "Bought for barrels", "transfer": "Sent to another store", "adjustment": "Adjustment", "opening": "Opening stock"}
    for m in rows:
        when = m.occurred_at.astimezone(settings.timezone).replace(tzinfo=None)
        target = m.asset.plate if m.asset else (f"Site {m.dest_location_code}" if m.dest_location_code else
                                                (f"Store {m.dest_store.code}" if m.dest_store else ""))
        sheet.append([when, m.slip_no, kinds.get(m.kind, m.kind), m.store.code if m.store else "", target,
                      (m.asset.ownership.title() if m.asset else ""), m.station.name if m.station else "",
                      float(litres(m.litres_ml) or 0), float(litres(m.store_delta_ml) or 0), m.reference, m.reading,
                      m.recorder.name if m.recorder else "", m.requested_by_name,
                      "Yes" if "requested" in (m.signed_roles or "") else "", m.erp_status, m.erp_document_no or "",
                      m.amount_cents / 100 if m.amount_cents is not None else "", m.work_site_code or ""])
        sheet.cell(sheet.max_row, 1).number_format = "yyyy-mm-dd hh:mm"
    for column, width in zip("ABCDEFGHIJKLMNOPQR", (18, 22, 16, 12, 24, 11, 20, 9, 14, 16, 10, 16, 20, 8, 10, 14, 12, 12)):
        sheet.column_dimensions[column].width = width
    out = io.BytesIO()
    book.save(out)
    return out.getvalue()


def template() -> bytes:
    book = Workbook()
    sheet = book.active
    sheet.title = "Vehicles and machines"
    sheet.append(["Plate", "Kind", "Type", "Ownership", "Rental supplier", "Tank litres", "Home location"])
    sheet.append(["LN 3374", "Vehicle", "Tipper", "Company", "", 300, "KDW-FUEL1"])
    sheet.append(["PC200-08", "Machine", "Excavator", "Rented", "Supplier name", 400, "VIC01"])
    for cell in sheet[1]:
        cell.font = Font(bold=True)
    out = io.BytesIO()
    book.save(out)
    return out.getvalue()


def stamp() -> str:
    return datetime.now(settings.timezone).strftime("%Y%m%d-%H%M")
