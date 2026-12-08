"""QR label sheets as PDF: A4, 3 x 4 labels of 6 x 6 cm, cut and stick on weatherproof sticker paper.

The QR holds only the fixed asset code (AF-V-000123) with high error correction,
so a scratched or dusty label still scans and a plate change never needs a new label.
"""
from __future__ import annotations

import io

import qrcode
from qrcode.constants import ERROR_CORRECT_H
from reportlab.lib.pagesizes import A4
from reportlab.lib.units import cm
from reportlab.lib.utils import ImageReader
from reportlab.pdfgen import canvas

from .models import Asset

COLUMNS, ROWS = 3, 4
LABEL = 6 * cm
GAP = 0.6 * cm


def _qr_image(text: str) -> ImageReader:
    qr = qrcode.QRCode(error_correction=ERROR_CORRECT_H, box_size=10, border=2)
    qr.add_data(text)
    qr.make(fit=True)
    buffer = io.BytesIO()
    qr.make_image(fill_color="black", back_color="white").save(buffer, format="PNG")
    buffer.seek(0)
    return ImageReader(buffer)


def label_sheet(assets: list[Asset]) -> bytes:
    out = io.BytesIO()
    pdf = canvas.Canvas(out, pagesize=A4)
    pdf.setTitle("Asset Fuel QR labels")
    width, height = A4
    left = (width - (COLUMNS * LABEL + (COLUMNS - 1) * GAP)) / 2
    top = height - (height - (ROWS * LABEL + (ROWS - 1) * GAP)) / 2
    for index, asset in enumerate(assets):
        slot = index % (COLUMNS * ROWS)
        if index and slot == 0:
            pdf.showPage()
        col, row = slot % COLUMNS, slot // COLUMNS
        x = left + col * (LABEL + GAP)
        y = top - (row + 1) * LABEL - row * GAP
        pdf.setLineWidth(0.5)
        pdf.setDash(2, 2)
        pdf.rect(x, y, LABEL, LABEL)  # cut line
        pdf.setDash()
        qr_size = 3.9 * cm
        pdf.drawImage(_qr_image(asset.code), x + (LABEL - qr_size) / 2, y + LABEL - qr_size - 0.2 * cm, qr_size, qr_size)
        pdf.setFont("Helvetica-Bold", 14)
        pdf.drawCentredString(x + LABEL / 2, y + 1.25 * cm, asset.plate[:18])
        pdf.setFont("Helvetica", 8)
        kind = "Vehicle" if asset.kind == "vehicle" else "Machine"
        owner = "Company" if asset.ownership == "company" else f"Rented{' · ' + asset.rental_supplier[:16] if asset.rental_supplier else ''}"
        pdf.drawCentredString(x + LABEL / 2, y + 0.75 * cm, f"{asset.asset_type or kind} · {owner}")
        pdf.setFont("Helvetica", 7)
        pdf.drawCentredString(x + LABEL / 2, y + 0.3 * cm, f"{asset.code} · Asset Fuel")
    if not assets:
        pdf.drawString(2 * cm, height - 2 * cm, "No assets selected")
    pdf.save()
    return out.getvalue()
