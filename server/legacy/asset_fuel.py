"""Asset Fuel shared ledger. Run behind HTTPS for tablet access."""
import argparse
import base64
import csv
import datetime as dt
import hmac
import html
import io
import json
import os
import re
import sqlite3
import ssl
import threading
from contextlib import closing
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlencode, urlsplit

from business_central import ConnectorError, DraftConnector

KINDS = {"Opening balance", "Receipt", "Issue", "Outside refuelling", "Stock check", "Asset"}
ID = re.compile(r"[a-f0-9]{32}")
MAX_BODY = 8 * 1024 * 1024
MAX_PHOTO = 2 * 1024 * 1024
SRI_LANKA_TIME = dt.timezone(dt.timedelta(hours=5, minutes=30))
DASHBOARD_REFRESH = b"""
let editing = false;
document.addEventListener('input', () => { editing = true; });
setInterval(() => {
    const active = document.activeElement;
    if (!editing && !document.hidden && !(active && active.closest('form'))) location.reload();
}, 30000);
"""

SCHEMA = """
CREATE TABLE IF NOT EXISTS event(
    id TEXT PRIMARY KEY, revision INTEGER NOT NULL UNIQUE, data TEXT NOT NULL,
    opening_key TEXT UNIQUE, receipt_key TEXT UNIQUE, erp_reference TEXT
);
CREATE TABLE IF NOT EXISTS sequence(id INTEGER PRIMARY KEY CHECK(id=1), value INTEGER NOT NULL);
INSERT OR IGNORE INTO sequence VALUES(1,0);
CREATE TABLE IF NOT EXISTS ledger(id TEXT PRIMARY KEY);
INSERT INTO ledger SELECT lower(hex(randomblob(16))) WHERE NOT EXISTS(SELECT 1 FROM ledger);
CREATE TABLE IF NOT EXISTS stock_adjustment(check_id TEXT PRIMARY KEY REFERENCES event(id), event_id TEXT NOT NULL REFERENCES event(id));
CREATE TABLE IF NOT EXISTS draft(id TEXT PRIMARY KEY REFERENCES event(id), reference TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS photo(id TEXT PRIMARY KEY REFERENCES event(id), mime TEXT NOT NULL, data BLOB NOT NULL);
"""


def connect(path):
    db = sqlite3.connect(path, timeout=15)
    db.row_factory = sqlite3.Row
    db.execute("PRAGMA foreign_keys=ON")
    return db


def text(data, key, required=False):
    value = data.get(key, "")
    if not isinstance(value, str) or len(value) > 250 or (required and not value.strip()):
        raise ValueError(f"Invalid {key}")
    return value.strip()


def integer(data, key, minimum=0, maximum=9999999999):
    value = data.get(key)
    if type(value) is not int or not minimum <= value <= maximum:
        raise ValueError(f"Invalid {key}")
    return value


def validate(data):
    if not isinstance(data, dict):
        raise ValueError("Invalid event")
    event_id = text(data, "id", True)
    if not ID.fullmatch(event_id):
        raise ValueError("Invalid event ID")
    kind = text(data, "kind", True)
    if kind not in KINDS:
        raise ValueError("Invalid event kind")
    result = {"id": event_id, "kind": kind}
    if kind in ("Opening balance", "Receipt", "Issue", "Stock check"):
        result.update(site=text(data, "site", True), storage=text(data, "storage", True))
    if kind in ("Issue", "Outside refuelling", "Asset"):
        result.update(asset=text(data, "asset", True), ownership=text(data, "ownership", True))
        if result["ownership"] not in ("Rented", "Company owned"):
            raise ValueError("Invalid ownership")
    if kind == "Asset":
        return result
    result["time"] = integer(data, "time", 1, 4102444800000)
    if kind == "Stock check":
        result.update(expected=integer(data, "expected", -9999999999),
                      counted=integer(data, "counted"), note=text(data, "note"))
        return result
    result.update(volume=integer(data, "volume", 0 if kind == "Opening balance" else 1),
                  reference=text(data, "reference", kind == "Outside refuelling"),
                  reading=text(data, "reading"), slip=text(data, "slip", True))
    if kind == "Outside refuelling":
        result["station"] = text(data, "station", True)
        if data.get("authorised") is not None:
            result["authorised"] = integer(data, "authorised")
    return result


def next_revision(db):
    db.execute("UPDATE sequence SET value=value+1 WHERE id=1")
    return db.execute("SELECT value FROM sequence WHERE id=1").fetchone()[0]


def wire(row):
    result = json.loads(row["data"])
    result["erp"] = row["erp_reference"]
    return result


def storage_key(event):
    return event["site"].lower(), event["storage"].lower()


def sync(db, payload):
    if not isinstance(payload, dict):
        raise ValueError("Invalid request")
    cursor = integer(payload, "cursor", maximum=2**63-1)
    events = payload.get("events")
    if not isinstance(events, list) or len(events) > 150:
        raise ValueError("Invalid batch")
    accepted, rejected = [], []
    with db:
        db.execute("BEGIN IMMEDIATE")
        ledger = db.execute("SELECT id FROM ledger").fetchone()[0]
        if payload.get("ledger") not in (None, "", ledger):
            raise ValueError("This tablet belongs to a different shared ledger.")
        current = db.execute("SELECT value FROM sequence WHERE id=1").fetchone()[0]
        if cursor > current:
            raise ValueError("Server cursor is newer than this ledger. Check the server address or restore the database.")
        for raw in events:
            event = validate(raw)
            event_id = event["id"]
            encoded = json.dumps(event, sort_keys=True, ensure_ascii=False)
            existing = db.execute("SELECT data FROM event WHERE id=?", (event_id,)).fetchone()
            if existing is not None:
                if existing["data"] == encoded:
                    accepted.append(event_id)
                else:
                    rejected.append({"id": event_id, "reason": "Conflicting contents for " + event.get("slip", event_id)})
                continue
            kind = event["kind"]
            opening = json.dumps(storage_key(event)) if kind == "Opening balance" else None
            receipt = json.dumps((event["station"].lower(), event["reference"].lower())) if kind == "Outside refuelling" else None
            if opening and db.execute("SELECT 1 FROM event WHERE opening_key=?", (opening,)).fetchone():
                rejected.append({"id": event_id, "reason": "Opening stock already exists for " + event["storage"]})
                continue
            if receipt and db.execute("SELECT 1 FROM event WHERE receipt_key=?", (receipt,)).fetchone():
                rejected.append({"id": event_id, "reason": "Station receipt already recorded: " + event["reference"]})
                continue
            reference = text(raw, "known_erp") if kind in ("Receipt", "Issue", "Outside refuelling") else ""
            db.execute("INSERT INTO event(id,revision,data,opening_key,receipt_key,erp_reference) VALUES (?,?,?,?,?,?)",
                       (event_id, next_revision(db), encoded, opening, receipt, reference or None))
            accepted.append(event_id)
        rows = db.execute("SELECT * FROM event WHERE revision>? ORDER BY revision LIMIT 251", (cursor,)).fetchall()
        page = rows[:250]
        return {"ledger": ledger, "accepted": accepted, "rejected": rejected, "events": [wire(row) for row in page],
                "cursor": page[-1]["revision"] if page else cursor, "more": len(rows) > len(page)}


def all_events(db):
    return [wire(row) for row in db.execute("SELECT * FROM event ORDER BY revision")]


def litres(amount):
    sign = "-" if amount < 0 else ""
    amount = abs(amount)
    whole, remainder = divmod(amount, 1000)
    return sign + (f"{whole}.{remainder:03d}".rstrip("0") if remainder else str(whole))


def timestamp(event):
    return dt.datetime.fromtimestamp(event["time"] / 1000, SRI_LANKA_TIME)


def safe_cell(value):
    value = str(value)
    return "'" + value if value.lstrip().startswith(("=", "+", "-", "@")) else value


def queue(events):
    return [e for e in events if e["kind"] in ("Receipt", "Issue", "Outside refuelling") and not e["erp"]]


def export(events):
    stream = io.StringIO(newline="")
    writer = csv.writer(stream)
    writer.writerow(("Event ID", "Slip", "Type", "Event time", "Site", "Storage", "Asset", "Ownership",
                     "Station", "Litres", "Source reference", "Authorised litres", "Meter reading"))
    for e in queue(events):
        writer.writerow([safe_cell(v) for v in (e["id"], e["slip"], e["kind"], timestamp(e).isoformat(),
                         e.get("site", ""), e.get("storage", ""), e.get("asset", ""), e.get("ownership", ""),
                         e.get("station", ""), litres(e["volume"]), e["reference"],
                         litres(e["authorised"]) if "authorised" in e else "", e["reading"])])
    return stream.getvalue().encode("utf-8-sig")


def asset_filters(params):
    return urlencode({key: params[key][0] for key in ("asset", "from", "to")
                      if params.get(key) and params[key][0]})


def movement_detail(event, has_photo, draft_reference, params):
    def esc(value):
        return html.escape(str(value), quote=True)

    kind = event["kind"]
    source = event.get("station") or " / ".join(
        value for value in (event.get("site"), event.get("storage")) if value
    )
    fields = [
        ("Recorded at", timestamp(event).strftime("%d %b %Y %H:%M") + " Sri Lanka time"),
        ("Fuel source", source),
        ("Vehicle or machine", event.get("asset")),
        ("Ownership", event.get("ownership")),
        ("Receipt number" if kind == "Outside refuelling" else "Source reference", event.get("reference")),
        ("Meter reading", event.get("reading")),
    ]
    if "authorised" in event:
        fields.extend((
            ("Authorised fuel", litres(event["authorised"]) + " L"),
            ("Actual less authorised", litres(event["volume"] - event["authorised"]) + " L"),
        ))
    if event.get("erp"):
        fields.append(("ERP status", "Posted · " + event["erp"]))
    elif draft_reference:
        fields.append(("ERP status", "Draft · " + draft_reference))
    else:
        fields.append(("ERP status", "Awaiting posting"))
    details = "".join(f"<div><dt>{esc(label)}</dt><dd>{esc(value)}</dd></div>"
                      for label, value in fields if value)
    query = asset_filters(params)
    back = "/" + ("?" + query if query else "") + "#fuel-issue-history"
    photo_url = "/receipt/" + event["id"]
    if has_photo:
        evidence = (f"<section><h2>Receipt photo</h2><a href='{esc(photo_url)}'>"
                    f"<img src='{esc(photo_url)}' alt='Station receipt for {esc(event['slip'])}'></a></section>")
    elif kind == "Outside refuelling":
        evidence = "<section><h2>Receipt evidence</h2><p>No receipt photo is available on the server.</p></section>"
    else:
        evidence = ""
    return f"""<!doctype html><html lang="en"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>{esc(event['slip'])} · Asset Fuel</title>
<style>
*{{box-sizing:border-box}}body{{margin:0;background:#f2efe6;color:#192e26;font:16px system-ui,sans-serif}}
header{{background:#11634f;color:white;padding:14px 20px}}header a{{color:white;text-decoration:none}}
main{{max-width:1000px;margin:auto;padding:16px}}h1,h2,p{{margin:0 0 12px}}
.layout{{display:grid;grid-template-columns:1fr 1fr;gap:14px;align-items:start}}
section{{background:white;border:1px solid #dce1d7;border-radius:12px;padding:16px;min-width:0}}
.litres{{display:block;color:#11634f;font-size:2.5rem;margin-bottom:12px}}
dl{{margin:0}}dl div{{border-top:1px solid #dce1d7;padding:9px 0;overflow-wrap:anywhere}}
dt{{color:#485e54;font-size:.85rem}}dd{{margin:3px 0 0;font-weight:600}}img{{display:block;max-width:100%;height:auto}}
@media(max-width:640px){{.layout{{grid-template-columns:1fr}}}}
</style></head><body><header><a href="{esc(back)}">‹ Back to fuel issue history</a></header>
<main><h1>{esc(event['slip'])}</h1><div class="layout"><section><h2>{esc(kind)}</h2>
<strong class="litres">{esc(litres(event['volume']))} L</strong><dl>{details}</dl></section>
{evidence}</div></main></body></html>"""


def dashboard(events, params, form_key, photos, drafts, draft_kinds):
    def esc(value):
        return html.escape(str(value), quote=True)

    def table(columns, rows, trusted_tail=False):
        head = "".join("<th scope='col'>" + esc(c) + "</th>" for c in columns)
        body = "".join("<tr>" + "".join(
            "<td data-label='" + esc(columns[i]) + "'>" +
            (str(c) if trusted_tail and i == len(row)-1 else esc(c)) + "</td>"
            for i, c in enumerate(row)) + "</tr>" for row in rows)
        if not body:
            return "<p class='empty'>No records to show.</p>"
        return "<div class='scroll'><table><thead><tr>" + head + "</tr></thead><tbody>" + body + "</tbody></table></div>"

    start, end = (params.get(field, [""])[0] for field in ("from", "to"))
    for date in (start, end):
        if date:
            dt.date.fromisoformat(date)
    selected_asset = params.get("asset", [""])[0].strip().lower()
    stocks, totals, counts, movements = {}, {}, [], []
    now = dt.datetime.now(SRI_LANKA_TIME)
    today = now.date()
    today_internal = today_outside = 0
    asset_names = {e["asset"].lower(): e["asset"] for e in events if "asset" in e}
    options = "<option value=''>All vehicles and machines</option>"
    for key, name in sorted(asset_names.items()):
        selected = " selected" if key == selected_asset else ""
        options += f"<option value='{esc(key)}'{selected}>{esc(name)}</option>"
    for e in events:
        kind = e["kind"]
        if kind in ("Opening balance", "Receipt", "Issue", "Stock adjustment"):
            key = storage_key(e)
            current = stocks.get(key, (e["site"], e["storage"], 0))
            stocks[key] = (*current[:2], current[2] + (-e["volume"] if kind == "Issue" else e["volume"]))
        if kind == "Stock check":
            counts.append(e)
        if kind in ("Issue", "Outside refuelling"):
            event_day = timestamp(e).date()
            if event_day == today:
                if kind == "Issue":
                    today_internal += e["volume"]
                else:
                    today_outside += e["volume"]
            day = event_day.isoformat()
            if (start and day < start) or (end and day > end):
                continue
            key = e["asset"].lower()
            if selected_asset and key != selected_asset:
                continue
            movements.append(e)
            name, ownership, internal, outside = totals.get(key, (e["asset"], e["ownership"], 0, 0))
            totals[key] = (name, ownership, internal + (e["volume"] if kind == "Issue" else 0),
                           outside + (e["volume"] if kind == "Outside refuelling" else 0))

    adjustments = {e["check_id"]: e for e in events if e["kind"] == "Stock adjustment"}
    check_rows = []
    for e in sorted(counts, key=lambda entry: entry["time"], reverse=True)[:50]:
        variance = e["counted"] - e["expected"]
        if e["id"] in adjustments:
            action = "Adjusted · " + esc(adjustments[e["id"]]["reference"])
        elif variance == 0:
            action = "Matched"
        elif stocks.get(storage_key(e), (None, None, 0))[2] != e["expected"]:
            action = "Stock changed · take a new count"
        else:
            action = (f"<form method='post' action='/office/adjust'><input type='hidden' name='event' value='{esc(e['id'])}'>"
                      f"<input type='hidden' name='key' value='{esc(form_key)}'><input name='reason' required maxlength='120' "
                      "aria-label='Adjustment reason' placeholder='Adjustment reason'><button>Apply variance</button></form>")
        check_rows.append((timestamp(e).strftime("%Y-%m-%d %H:%M"), e["site"], e["storage"],
                           litres(e["expected"]), litres(e["counted"]), litres(variance), e["note"], action))
    pending = queue(events)
    office = []
    for e in pending:
        photo = f"<a href='/receipt/{esc(e['id'])}'>Receipt photo</a>" if e["id"] in photos else ""
        form = (f"<form method='post' action='/office/link'><input type='hidden' name='event' value='{esc(e['id'])}'>"
                f"<input type='hidden' name='key' value='{esc(form_key)}'><input name='erp' required maxlength='60' "
                "aria-label='Posted ERP reference' placeholder='Posted ERP reference'><button>Link</button></form>")
        if e["id"] in drafts:
            form = "Draft " + esc(drafts[e["id"]]) + form
        elif e["kind"] in draft_kinds:
            form = (f"<form method='post' action='/office/draft'><input type='hidden' name='event' value='{esc(e['id'])}'>"
                    f"<input type='hidden' name='key' value='{esc(form_key)}'><button>Create draft</button></form>") + form
        variance = litres(e["volume"] - e["authorised"]) + " L" if "authorised" in e else ""
        detail = f"<a class='detail-link' href='/office/movement/{esc(e['id'])}'>Slip details</a> "
        office.append((e["slip"], e["kind"], e.get("asset", ""), e.get("station", e.get("storage", "")),
                       e["reference"], litres(e["volume"]), variance, detail + photo + form))
    recent = sorted(movements, key=lambda e: e["time"], reverse=True)[:100]
    query = asset_filters(params)
    detail_suffix = "?" + query if query else ""
    movement_rows = [
        (e["asset"], timestamp(e).strftime("%d %b %Y %H:%M"),
         e.get("station") or f"{e.get('site', '')} / {e.get('storage', '')}",
         litres(e["volume"]), e["slip"],
         f"<a class='detail-link' href='/office/movement/{esc(e['id'])}{esc(detail_suffix)}' "
         f"aria-label='Slip details for {esc(e['slip'])}'>Slip details</a>")
        for e in recent
    ]
    history = sorted((e for e in events if e.get("erp")), key=lambda e: e["time"], reverse=True)[:100]
    def stat(label, amount, detail):
        return (
            "<article class='stat'><span>" + esc(label) + "</span><strong>" + esc(amount)
            + "</strong><small>" + esc(detail) + "</small></article>"
        )

    summary = "".join((
        stat("Fuel issued today", litres(today_internal + today_outside) + " L", now.strftime("%d %b %Y")),
        stat("From company stores", litres(today_internal) + " L", "Issued from company stock"),
        stat("From outside stations", litres(today_outside) + " L", "Recorded from station receipts"),
    ))
    return """<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width">
<title>Asset Fuel Admin</title><script src="/office/refresh.js" defer></script><style>
*{box-sizing:border-box}body{font:16px system-ui,sans-serif;background:#f2efe6;color:#192e26;max-width:1180px;margin:auto;padding:0 24px 24px}
header{background:#11634f;color:white;padding:13px 24px;display:flex;align-items:center;justify-content:space-between;gap:12px}
header p{font-weight:650;margin:0}header a{color:white;font-size:.9rem}main{min-width:0}
section{background:white;padding:20px;margin:18px 0;border-radius:12px;scroll-margin-top:12px}h1,h2{margin:0 0 14px}p{line-height:1.5}
nav{display:flex;gap:8px;flex-wrap:wrap;border-bottom:1px solid #d5d9ce;padding:10px 0}
nav a{display:block;border-radius:8px;padding:11px 14px;text-decoration:none;font-weight:650}
nav a:hover,nav a:focus-visible{background:#dcece3;color:#154d3c}
.intro{display:flex;align-items:end;justify-content:space-between;gap:12px;margin:22px 0 12px}
.intro h1{font-size:2rem;margin:0}.intro p{margin:0;color:#485e54;font-size:.875rem}
.stats{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:12px}
.stat{background:white;border:1px solid #dce1d7;border-radius:12px;padding:16px}
.stat span,.stat small{display:block;color:#485e54}.stat strong{display:block;color:#11634f;font-size:2rem;margin:3px 0}
.scroll{overflow-x:auto}table{border-collapse:collapse;width:100%;text-align:left}th,td{padding:10px;border-bottom:1px solid #d0dfda;overflow-wrap:anywhere}
th{background:#e5f1ed}input,select,button{font:inherit;padding:8px;margin:4px;max-width:100%}button{background:#f3ad38;color:#192e26;border:0;border-radius:7px;font-weight:650}a{color:#146351}
.empty{color:#48625e}
.detail-link{display:inline-flex;align-items:center;min-height:44px;padding:6px 10px;border-radius:7px;background:#e5f1ed;font-weight:650;text-decoration:none}
.detail-link:hover,.detail-link:focus-visible{background:#cee4d9;text-decoration:underline}
@media(max-width:640px){
 body{padding:0 12px 16px}header{margin-inline:-12px;padding-inline:14px}h2{font-size:1.2rem}section{padding:13px;margin:12px 0}
 .intro{display:block;margin-top:14px}.intro h1{font-size:1.55rem}.intro p{margin-top:4px}
 .stats{grid-template-columns:repeat(2,minmax(0,1fr));gap:8px}.stat{padding:11px}.stat:first-child{grid-column:1/-1}
 .stat strong{font-size:1.55rem}.stat span,.stat small{font-size:.8rem}
 nav{gap:4px}nav a{flex:1 1 30%;min-height:44px;padding:9px 4px;text-align:center;font-size:.875rem}.scroll{overflow:visible}
 table,tbody,tr{display:block}thead{position:absolute;width:1px;height:1px;overflow:hidden;clip-path:inset(50%)}
 tr{border:1px solid #d0dfda;border-radius:10px;margin:9px 0;padding:5px 10px}
 td{display:grid;grid-template-columns:minmax(96px,35%) minmax(0,1fr);gap:8px;padding:8px 0;border:0}
 td:before{content:attr(data-label);font-weight:600;color:#48625e}
 td:empty{display:none}td form{grid-column:1/-1}input:not([type=hidden]),select,button{min-height:44px;margin:3px 0}
 form{display:flex;gap:6px;flex-wrap:wrap}form input:not([type=hidden]){min-width:0}
}
</style></head><body><header><p>Asset Fuel</p><a href="/">Refresh</a></header>
<nav aria-label="Dashboard sections"><a href="#live">Live</a><a href="#assets">Assets</a>
<a href="#fuel-issue-history">Fuel issue history</a><a href="#checks">Stock checks</a><a href="#erp">ERP review</a></nav><main id="live">
<div class="intro"><h1>Live fuel overview</h1><p>Updates every 30 seconds while visible.</p></div>""" + (
        "<div class='stats' aria-label='Fuel issued today'>" + summary + "</div>"
        "<section id='stock'><h2>Recorded storage stock</h2>" + table(("Site", "Storage", "Litres", "Status"),
        [(site, name, litres(amount), "Negative balance: review offline issues" if amount < 0 else "")
         for site, name, amount in sorted(stocks.values())]) + "</section>"
        "<section id='assets'><h2>Fuel issued by vehicle or machine</h2>"
        f"<form action='/#assets'><label>Vehicle or machine <select name='asset'>{options}</select></label>"
        f"<label>From <input type='date' name='from' value='{esc(start)}'></label>"
        f"<label>To <input type='date' name='to' value='{esc(end)}'></label><button>Apply filters</button></form>"
        + table(("Asset", "Ownership", "Company stock L", "Outside stations L", "Total L"),
                [(name, ownership, litres(internal), litres(outside), litres(internal + outside))
                 for name, ownership, internal, outside in sorted(totals.values())])
        + "<h3 id='fuel-issue-history'>Fuel issue history</h3>"
        + table(("Vehicle or machine", "Time", "Fuel source", "Litres", "Slip", "Action"), movement_rows, True)
        + "</section>"
        "<section id='checks'><h2>Physical stock checks</h2>" + table(("Date", "Site", "Storage", "Recorded L", "Counted L", "Difference L", "Note", "Office action"), check_rows, True) + "</section>"
        f"<section id='erp'><h2>ERP review ({len(pending)})</h2><p><a href='/office/export.csv'>Download records that still need a draft as CSV</a>. Review and post in Business Central, then link the posted reference.</p>"
        + table(("Slip", "Type", "Asset", "Source", "Source reference", "Litres", "Actual less authorised", "Actions"), office, True)
        + "</section><section><h2>Recently linked ERP documents</h2>" + table(("Slip", "Type", "ERP reference", "Receipt"),
        [(e["slip"], e["kind"], e["erp"], f"<a href='/receipt/{esc(e['id'])}'>Receipt photo</a>"
          if e["id"] in photos else "") for e in history], True) + "</section></main></body></html>")


class Handler(BaseHTTPRequestHandler):
    def setup(self):
        super().setup()
        self.connection.settimeout(20)

    def send_data(self, status, content, mime, headers=None):
        self.send_response(status)
        self.send_header("Content-Type", mime)
        self.send_header("Content-Length", str(len(content)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("Content-Security-Policy", "default-src 'none'; script-src 'self'; style-src 'unsafe-inline'; img-src 'self'; form-action 'self'; frame-ancestors 'none'")
        for name, value in (headers or {}).items():
            self.send_header(name, value)
        self.end_headers()
        self.wfile.write(content)

    def json(self, status, data):
        self.send_data(status, json.dumps(data).encode(), "application/json")

    def allowed(self, office):
        value = self.headers.get("Authorization", "")
        if office:
            expected = "Basic " + base64.b64encode(("office:" + self.server.office_password).encode()).decode()
        else:
            expected = "Bearer " + self.server.tablet_token
        if hmac.compare_digest(value.encode(), expected.encode()):
            return True
        headers = {"WWW-Authenticate": 'Basic realm="Asset Fuel Office", charset="UTF-8"'} if office else None
        self.send_data(401, b"Authentication required", "text/plain", headers)
        return False

    def read_body(self, limit):
        size = int(self.headers.get("Content-Length", "0"))
        if not 0 < size <= limit:
            raise ValueError("Request size out of range")
        return self.rfile.read(size)

    def do_GET(self):
        self.route(False)

    def do_POST(self):
        if urlsplit(self.path).path.startswith("/office/"):
            with self.server.office_lock:
                self.route(True)
        else:
            self.route(True)

    def route(self, post):
        url = urlsplit(self.path)
        path = url.path
        office = not path.startswith("/api/")
        if not self.allowed(office):
            return
        try:
            with closing(connect(self.server.db_path)) as db:
                if post and path == "/api/sync":
                    self.json(200, sync(db, json.loads(self.read_body(MAX_BODY))))
                elif post and path.startswith("/api/photo/"):
                    event_id = path.removeprefix("/api/photo/")
                    mime = self.headers.get("Content-Type")
                    body = self.read_body(MAX_PHOTO)
                    if mime != "image/jpeg" or not body.startswith(bytes.fromhex("ffd8ff")):
                        raise ValueError("Expected a JPEG receipt photo")
                    event = db.execute("SELECT data FROM event WHERE id=?", (event_id,)).fetchone()
                    if not event or json.loads(event["data"])["kind"] != "Outside refuelling":
                        self.json(404, {"error": "Outside fuel record not found"})
                        return
                    with db:
                        db.execute("INSERT OR IGNORE INTO photo VALUES (?,?,?)", (event_id, mime, body))
                    self.json(200, {"saved": True})
                elif not post and path.startswith("/receipt/"):
                    event_id = path.removeprefix("/receipt/")
                    photo = db.execute("SELECT mime,data FROM photo WHERE id=?", (event_id,)).fetchone()
                    if photo:
                        self.send_data(200, photo["data"], photo["mime"])
                    else:
                        self.json(404, {"error": "Photo not found"})
                elif not post and path.startswith("/office/movement/"):
                    event_id = path.removeprefix("/office/movement/")
                    row = db.execute("SELECT * FROM event WHERE id=?", (event_id,)).fetchone()
                    if row is None:
                        self.json(404, {"error": "Movement not found"})
                        return
                    event = wire(row)
                    if event["kind"] not in ("Issue", "Receipt", "Outside refuelling"):
                        self.json(404, {"error": "Movement not found"})
                        return
                    has_photo = db.execute("SELECT 1 FROM photo WHERE id=?", (event_id,)).fetchone() is not None
                    draft = db.execute("SELECT reference FROM draft WHERE id=?", (event_id,)).fetchone()
                    page = movement_detail(event, has_photo, draft["reference"] if draft else None, parse_qs(url.query))
                    self.send_data(200, page.encode(), "text/html; charset=utf-8")
                elif post and path == "/office/adjust":
                    values = {key: value[0] for key, value in parse_qs(self.read_body(4096).decode()).items()}
                    if not hmac.compare_digest(values.get("key", "").encode(), self.server.form_key.encode()):
                        self.json(403, {"error": "Reload the office dashboard and try again"})
                        return
                    reason = text(values, "reason", True)
                    check_id = text(values, "event", True)
                    if len(reason) > 120 or not ID.fullmatch(check_id):
                        raise ValueError("Invalid stock check or reason")
                    with db:
                        db.execute("BEGIN IMMEDIATE")
                        row = db.execute("SELECT data FROM event WHERE id=?", (check_id,)).fetchone()
                        if not row or db.execute("SELECT 1 FROM stock_adjustment WHERE check_id=?", (check_id,)).fetchone():
                            raise ValueError("Stock check is unavailable or already adjusted")
                        check = json.loads(row["data"])
                        if check["kind"] != "Stock check" or check["counted"] == check["expected"]:
                            raise ValueError("This entry does not have an adjustable stock variance")
                        stock = 0
                        for entry in all_events(db):
                            if entry["kind"] in ("Opening balance", "Receipt", "Issue", "Stock adjustment") and storage_key(entry) == storage_key(check):
                                stock += -entry["volume"] if entry["kind"] == "Issue" else entry["volume"]
                        if stock != check["expected"]:
                            raise ValueError("The recorded stock changed after this count. Record a fresh stock check.")
                        event_id = os.urandom(16).hex()
                        adjustment = dict(id=event_id, check_id=check_id, kind="Stock adjustment", site=check["site"],
                                          storage=check["storage"], time=int(dt.datetime.now(dt.timezone.utc).timestamp()*1000),
                                          volume=check["counted"]-check["expected"], slip="ADJ-"+event_id[:12].upper(),
                                          reference=reason, reading="")
                        db.execute("INSERT INTO event(id,revision,data) VALUES (?,?,?)",
                                   (event_id, next_revision(db), json.dumps(adjustment)))
                        db.execute("INSERT INTO stock_adjustment VALUES (?,?)", (check_id, event_id))
                    self.send_data(303, b"", "text/plain", {"Location": "/"})
                elif post and path == "/office/draft":
                    values = {key: value[0] for key, value in parse_qs(self.read_body(4096).decode()).items()}
                    if not hmac.compare_digest(values.get("key", "").encode(), self.server.form_key.encode()):
                        self.json(403, {"error": "Reload the office dashboard and try again"})
                        return
                    event_id = text(values, "event", True)
                    row = db.execute("SELECT * FROM event WHERE id=?", (event_id,)).fetchone()
                    connector = self.server.connector
                    if not row or not queue([wire(row)]) or not connector:
                        raise ValueError("This entry is unavailable for draft creation")
                    event = wire(row)
                    if event["kind"] not in connector.mappings:
                        raise ValueError("No draft service is configured for this entry type")
                    draft = db.execute("SELECT reference FROM draft WHERE id=?", (event_id,)).fetchone()
                    if not draft:
                        reference = connector.create_draft(event)
                        with db:
                            db.execute("INSERT OR IGNORE INTO draft VALUES (?,?)", (event_id, reference))
                    self.send_data(303, b"", "text/plain", {"Location": "/"})
                elif post and path == "/office/link":
                    values = {key: value[0] for key, value in parse_qs(self.read_body(4096).decode()).items()}
                    if not hmac.compare_digest(values.get("key", "").encode(), self.server.form_key.encode()):
                        self.json(403, {"error": "Reload the office dashboard and try again"})
                        return
                    reference = text(values, "erp", True)
                    event_id = text(values, "event", True)
                    if len(reference) > 60 or not ID.fullmatch(event_id):
                        raise ValueError("Invalid ERP reference")
                    with db:
                        db.execute("BEGIN IMMEDIATE")
                        row = db.execute("SELECT * FROM event WHERE id=?", (event_id,)).fetchone()
                        if not row or not queue([wire(row)]):
                            raise ValueError("Entry is already linked or cannot be posted")
                        db.execute("UPDATE event SET erp_reference=?,revision=? WHERE id=?",
                                   (reference, next_revision(db), event_id))
                    self.send_data(303, b"", "text/plain", {"Location": "/"})
                elif not post and path == "/office/export.csv":
                    drafted = {row[0] for row in db.execute("SELECT id FROM draft")}
                    self.send_data(200, export([event for event in all_events(db) if event["id"] not in drafted]), "text/csv; charset=utf-8",
                                   {"Content-Disposition": 'attachment; filename="asset-fuel-erp-queue.csv"'})
                elif not post and path == "/office/refresh.js":
                    self.send_data(200, DASHBOARD_REFRESH, "text/javascript; charset=utf-8")
                elif not post and path == "/":
                    photos = {row[0] for row in db.execute("SELECT id FROM photo")}
                    drafts = dict(db.execute("SELECT id,reference FROM draft").fetchall())
                    draft_kinds = self.server.connector.mappings if self.server.connector else {}
                    page = dashboard(all_events(db), parse_qs(url.query), self.server.form_key, photos, drafts, draft_kinds)
                    self.send_data(200, page.encode(), "text/html; charset=utf-8")
                else:
                    self.json(404, {"error": "Not found"})
        except (ValueError, UnicodeError) as error:
            self.json(400, {"error": str(error)})
        except ConnectorError as error:
            self.json(502, {"error": str(error)})
        except sqlite3.Error:
            self.json(503, {"error": "Ledger unavailable. Please retry."})


def make_server(host, port, db_path, tablet_token, office_password, connector=None):
    with closing(connect(db_path)) as db:
        db.executescript(SCHEMA)
        db.execute("PRAGMA journal_mode=WAL")
    server = ThreadingHTTPServer((host, port), Handler)
    server.db_path = db_path
    server.tablet_token = tablet_token
    server.office_password = office_password
    server.connector = connector
    server.office_lock = threading.Lock()
    server.form_key = os.urandom(24).hex()
    return server


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=8080)
    parser.add_argument("--database", type=Path, default=Path("asset-fuel.sqlite3"))
    parser.add_argument("--tls-cert", type=Path)
    parser.add_argument("--tls-key", type=Path)
    parser.add_argument("--bc-config", type=Path, help="Optional draft-only OData service mappings")
    args = parser.parse_args()
    if bool(args.tls_cert) != bool(args.tls_key):
        parser.error("Provide both TLS certificate and key")
    if not args.tls_cert and args.host not in ("localhost", "127.0.0.1"):
        parser.error("Use TLS when listening outside the local computer")
    connector = None
    if args.bc_config:
        try:
            connector = DraftConnector(json.loads(args.bc_config.read_text(encoding="utf-8")),
                                       os.environ.get("ASSET_FUEL_BC_AUTHORIZATION", ""))
        except (OSError, KeyError, TypeError, ValueError) as error:
            parser.error(f"Invalid Business Central draft configuration: {error}")
    tablet_token = os.environ.get("ASSET_FUEL_TABLET_TOKEN", "")
    office_password = os.environ.get("ASSET_FUEL_OFFICE_PASSWORD", "")
    if min(len(tablet_token), len(office_password)) < 16 or tablet_token == office_password:
        parser.error("Set distinct ASSET_FUEL_TABLET_TOKEN and ASSET_FUEL_OFFICE_PASSWORD values of at least 16 characters")
    with make_server(args.host, args.port, args.database, tablet_token, office_password, connector) as server:
        if args.tls_cert:
            context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
            context.load_cert_chain(args.tls_cert, args.tls_key)
            server.socket = context.wrap_socket(server.socket, server_side=True)
        print(f"Asset Fuel listening on {args.host}:{server.server_port}", flush=True)
        server.serve_forever()


if __name__ == "__main__":
    main()
