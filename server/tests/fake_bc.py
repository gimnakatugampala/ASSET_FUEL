"""A pretend Business Central OData V4 server, for tests and for trying the Dynamics page without a real one.

    python tests/fake_bc.py            then use http://localhost:7048/BC140/ODataV4, user ASSETFUEL, key test-key

It checks the sign-in, pages its answers, refuses unknown fields and sends option values as encoded names, which are
the things that go wrong with a real server. It is written from Microsoft's documentation, not copied from a server.
"""
from __future__ import annotations

import base64
import json
import re
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, unquote, urlsplit

ENTRY_TYPES = ["Purchase", "Sale", "Positive_x0020_Adjmt_x002E_", "Negative_x0020_Adjmt_x002E_", "Transfer"]
FIELDS = {
    "AF_Locations": {"Code": "Edm.String", "Name": "Edm.String"},
    "AF_ItemLedger": {"Entry_No": "Edm.Int32", "Posting_Date": "Edm.Date", "Entry_Type": "NAV.Entry_Type", "Document_No": "Edm.String",
                      "Item_No": "Edm.String", "Description": "Edm.String", "Location_Code": "Edm.String", "Quantity": "Edm.Decimal"},
    "AF_PurchaseLines": {"Document_Type": "Edm.String", "Document_No": "Edm.String", "Line_No": "Edm.Int32", "Type": "Edm.String",
                         "No": "Edm.String", "Buy_from_Vendor_No": "Edm.String", "Location_Code": "Edm.String",
                         "Outstanding_Quantity": "Edm.Decimal", "Expected_Receipt_Date": "Edm.Date"},
    "AF_ItemJournal": {"Journal_Template_Name": "Edm.String", "Journal_Batch_Name": "Edm.String", "Line_No": "Edm.Int32",
                       "Posting_Date": "Edm.Date", "Entry_Type": "NAV.Entry_Type", "Document_No": "Edm.String",
                       "External_Document_No": "Edm.String", "Item_No": "Edm.String", "Description": "Edm.String",
                       "Location_Code": "Edm.String", "Quantity": "Edm.Decimal"},
}


class FakeBcServer:
    def __init__(self, port: int = 0, companies=("Asset Engineering TEST", "Asset Engineering"), user="ASSETFUEL", key="test-key",
                 offer='Basic realm=""', page_size=2):
        self.user, self.key, self.offer, self.page_size = user, key, offer, page_size
        self.data = {c: {name: [] for name in FIELDS} for c in companies}
        self.posts: list[dict] = []
        self.http = ThreadingHTTPServer(("127.0.0.1", port), self._handler())
        self.url = f"http://localhost:{self.http.server_address[1]}/BC140/ODataV4"

    def start(self) -> "FakeBcServer":
        threading.Thread(target=self.http.serve_forever, daemon=True).start()
        return self

    def stop(self) -> None:
        self.http.shutdown()
        self.http.server_close()

    def add_entry(self, company: str, document_no: str, quantity: float, day: str, location="KDW-FUEL1", item="800052") -> None:
        rows = self.data[company]["AF_ItemLedger"]
        rows.append({"Entry_No": len(rows) + 1, "Posting_Date": day, "Document_No": document_no, "Item_No": item, "Description": "Diesel",
                     "Entry_Type": ENTRY_TYPES[3 if quantity < 0 else 2], "Location_Code": location, "Quantity": quantity})

    def post_batch(self, company: str) -> None:
        """What the accounts person does: Post in the item journal."""
        for line in self.data[company]["AF_ItemJournal"]:
            sign = -1 if line["Entry_Type"] == ENTRY_TYPES[3] else 1
            self.add_entry(company, line["Document_No"], sign * line["Quantity"], line["Posting_Date"], line["Location_Code"], line["Item_No"])
        self.data[company]["AF_ItemJournal"] = []

    def metadata(self) -> str:
        kinds = "".join(f'<EntityType Name="{n}">' + "".join(f'<Property Name="{f}" Type="{t}"/>' for f, t in fs.items()) + "</EntityType>"
                        for n, fs in FIELDS.items())
        sets = "".join(f'<EntitySet Name="{n}" EntityType="NAV.{n}"/>' for n in FIELDS)
        members = "".join(f'<Member Name="{m}"/>' for m in ENTRY_TYPES)
        return ('<?xml version="1.0" encoding="utf-8"?><edmx:Edmx Version="4.0" xmlns:edmx="http://docs.oasis-open.org/odata/ns/edmx"><edmx:DataServices>'
                f'<Schema Namespace="NAV" xmlns="http://docs.oasis-open.org/odata/ns/edm">{kinds}<EnumType Name="Entry_Type">{members}</EnumType>'
                f'<EntityContainer Name="NAV">{sets}</EntityContainer></Schema></edmx:DataServices></edmx:Edmx>')

    @staticmethod
    def _matches(row: dict, condition: str) -> bool:
        for part in filter(None, condition.split(" and ")):
            name, op, value = part.strip().split(" ", 2)
            if name not in row:
                return False
            have = row[name]
            want = value[1:-1].replace("''", "'") if value.startswith("'") else value
            if isinstance(have, (int, float)):
                want = float(want)
            if not {"eq": have == want, "gt": have > want, "ge": have >= want}[op]:
                return False
        return True

    def _handler(fake):
        class Handler(BaseHTTPRequestHandler):
            def log_message(self, *_args):
                pass

            def answer(self, code: int, body, kind="application/json") -> None:
                raw = body.encode() if isinstance(body, str) else json.dumps(body).encode()
                self.send_response(code)
                if code == 401:
                    self.send_header("WWW-Authenticate", fake.offer)
                self.send_header("Content-Type", kind)
                self.send_header("Content-Length", str(len(raw)))
                self.end_headers()
                self.wfile.write(raw)

            def error(self, code: int, message: str) -> None:
                self.answer(code, {"error": {"code": "BadRequest", "message": message}})

            def handle_request(self) -> None:
                length = int(self.headers.get("Content-Length") or 0)
                sent = self.rfile.read(length)
                wanted = "Basic " + base64.b64encode(f"{fake.user}:{fake.key}".encode()).decode()
                if "Basic" not in fake.offer or self.headers.get("Authorization") != wanted:
                    return self.error(401, "The server has rejected the client credentials.")
                parts = urlsplit(self.path)
                path, query = unquote(parts.path), {k: v[0] for k, v in parse_qs(parts.query).items()}
                if path == "/BC140/ODataV4/$metadata":
                    return self.answer(200, fake.metadata(), "application/xml")
                if path == "/BC140/ODataV4/Company":
                    return self.answer(200, {"value": [{"Name": c} for c in fake.data]})
                found = re.fullmatch(r"/BC140/ODataV4/Company\('(.+)'\)/(\w+)", path)
                if not found or found.group(1).replace("''", "'") not in fake.data or found.group(2) not in FIELDS:
                    return self.error(404, "No HTTP resource was found that matches the request URI.")
                service, rows = found.group(2), fake.data[found.group(1).replace("''", "'")][found.group(2)]
                if self.command == "POST":
                    body = json.loads(sent)
                    unknown = set(body) - set(FIELDS[service])
                    if service != "AF_ItemJournal" or unknown:
                        return self.error(400, f"The property '{', '.join(unknown)}' does not exist")
                    if body["Entry_Type"] not in ENTRY_TYPES:
                        return self.error(400, f"'{body['Entry_Type']}' is not a valid Entry_Type")
                    if len(body["Document_No"]) > 20:
                        return self.error(400, "The length of the string is 21, but it must be less than or equal to 20 characters.")
                    rows.append(body)
                    fake.posts.append(body)
                    return self.answer(201, body)
                rows = [r for r in rows if fake._matches(r, query.get("$filter", ""))]
                skip, top = int(query.get("$skiptoken", 0)), int(query.get("$top", 10 ** 6))
                page = rows[skip:skip + min(top, fake.page_size)]
                out: dict = {"value": page}
                if skip + len(page) < min(len(rows), top):  # like BC behind a proxy, it names itself by its inner host name
                    out["@odata.nextLink"] = f"http://bc-inside:7048{parts.path}?$filter={query.get('$filter', '')}&$skiptoken={skip + len(page)}".replace(" ", "%20")
                self.answer(200, out)

            do_GET = do_POST = handle_request
        return Handler


if __name__ == "__main__":
    from datetime import date
    server = FakeBcServer(port=7048, page_size=100)
    for company in server.data:
        server.data[company]["AF_Locations"] = [{"Code": "KDW-FUEL1", "Name": "Kadawatha fuel 1"}, {"Code": "KDW-FUEL2", "Name": "Kadawatha fuel 2"}]
        server.data[company]["AF_PurchaseLines"] = [{"Document_Type": "Order", "Document_No": "PO-10231", "Line_No": 10000, "Type": "Item",
            "No": "800052", "Buy_from_Vendor_No": "V-CPC", "Location_Code": "KDW-FUEL1", "Outstanding_Quantity": 6600,
            "Expected_Receipt_Date": date.today().isoformat()}]
    print(f"Pretend Business Central on {server.url}, user {server.user}, key {server.key}")
    server.http.serve_forever()
