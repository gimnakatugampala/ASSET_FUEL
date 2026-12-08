import base64
import json
import tempfile
import threading
import unittest
from pathlib import Path
from urllib.error import HTTPError
from urllib.parse import urlencode
from urllib.request import Request, urlopen

from asset_fuel import make_server
from business_central import ConnectorError, DraftConnector

TABLET = "test-tablet-token"
OFFICE = "office:" + "test-office-password"
AUTH = "Basic " + base64.b64encode(OFFICE.encode()).decode()


class SharedLedgerTest(unittest.TestCase):
    def setUp(self):
        self.folder = tempfile.TemporaryDirectory()
        self.server = make_server("127.0.0.1", 0, Path(self.folder.name) / "test.sqlite3", TABLET, OFFICE.split(":")[1])
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()
        self.base = f"http://127.0.0.1:{self.server.server_port}"

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()
        self.thread.join()
        self.folder.cleanup()

    def request(self, path, token, body=None, mime="application/json"):
        headers = {"Authorization": token, "Content-Type": mime}
        with urlopen(Request(self.base + path, body, headers), timeout=5) as response:
            return response.read()

    def sync(self, *events, cursor=0, ledger=""):
        return json.loads(self.request("/api/sync", "Bearer " + TABLET,
                                      json.dumps({"events": events, "cursor": cursor, "ledger": ledger}).encode()))

    def event(self, number, kind, **fields):
        return dict(id=f"{number:032x}", kind=kind, time=1786377600000, slip=f"FUEL-{number:06d}", **fields)

    def test_shared_stock_replay_photos_and_office_handoff(self):
        opening = self.event(1, "Opening balance", site="North", storage="Diesel", volume=200000)
        issue = self.event(2, "Issue", site="North", storage="Diesel", volume=40000, asset="TIP-1", ownership="Rented")
        receipt = self.event(3, "Outside refuelling", asset="TIP-1", ownership="Rented", station="Station A",
                             volume=48000, authorised=50000, reference="Rc-1")
        check = self.event(4, "Stock check", site="North", storage="Diesel", expected=160000, counted=155000)
        first = self.sync(opening, issue, receipt, check)
        self.assertEqual(len(first["accepted"]), 4)
        retry = self.sync(issue, cursor=first["cursor"], ledger=first["ledger"])
        self.assertEqual(retry["accepted"], [issue["id"]])
        self.assertEqual(retry["events"], [])
        other = self.sync()
        self.assertEqual(len(other["events"]), 4)
        duplicate = dict(receipt, id="f" * 32, station="station a", reference="rc-1")
        duplicate_opening = dict(opening, id="e" * 32)
        conflict = self.sync(duplicate, duplicate_opening, cursor=other["cursor"])
        self.assertEqual(len(conflict["rejected"]), 2)
        self.assertEqual(conflict["events"], [])
        self.assertEqual(json.loads(self.request("/api/photo/" + receipt["id"], "Bearer " + TABLET,
                                                 b"\xff\xd8\xfftest", "image/jpeg")), {"saved": True})
        self.assertEqual(self.request("/receipt/" + receipt["id"], AUTH), b"\xff\xd8\xfftest")
        page = self.request("/", AUTH).decode()
        self.assertRegex(page, r"<td[^>]*>160</td>")
        self.assertRegex(page, r"<td[^>]*>88</td>")
        self.assertRegex(page, r"<td[^>]*>-5</td>")
        self.assertIn("Receipt photo", page)
        movement_path = "/office/movement/" + receipt["id"] + "?asset=tip-1"
        detail = self.request(movement_path, AUTH).decode()
        self.assertIn(f"src='/receipt/{receipt['id']}'", detail)
        self.assertIn("Station A", detail)
        self.assertIn("Actual less authorised</dt><dd>-2 L", detail)
        self.assertIn("/?asset=tip-1#fuel-issue-history", detail)
        with self.assertRaises(HTTPError) as denied:
            self.request(movement_path, "Bearer " + TABLET)
        self.assertEqual(denied.exception.code, 401)
        export = self.request("/office/export.csv", AUTH).decode("utf-8-sig")
        self.assertIn("FUEL-000002", export)
        self.assertIn("FUEL-000003", export)
        form = urlencode({"event": issue["id"], "erp": "GIN-42", "key": self.server.form_key}).encode()
        self.request("/office/link", AUTH, form, "application/x-www-form-urlencoded")
        changed = self.sync(cursor=first["cursor"], ledger=first["ledger"])["events"]
        self.assertEqual([(e["id"], e["erp"]) for e in changed], [(issue["id"], "GIN-42")])
        self.assertNotIn("FUEL-000002", self.request("/office/export.csv", AUTH).decode("utf-8-sig"))

    def test_admin_filters_movements_by_registered_asset(self):
        issue = self.event(1, "Issue", site="North", storage="Diesel", volume=40000, asset="TIP-1", ownership="Rented")
        outside = self.event(2, "Outside refuelling", asset="EXC-2", ownership="Company owned",
                             station="Station A", volume=48000, reference="R1")
        self.sync(issue, outside)
        page = self.request("/?asset=tip-1", AUTH).decode()
        asset_section = page.split("<section id='assets'>", 1)[1].split("</section>", 1)[0]
        self.assertIn("<option value='tip-1' selected>TIP-1</option>", asset_section)
        self.assertIn("Fuel issue history", asset_section)
        self.assertIn('href="#fuel-issue-history">Fuel issue history</a>', page)
        self.assertIn(f"href='/office/movement/{issue['id']}?asset=tip-1'", asset_section)
        self.assertIn(f"aria-label='Slip details for {issue['slip']}'>Slip details</a>", asset_section)
        self.assertIn(issue["slip"], asset_section)
        self.assertNotIn(outside["slip"], asset_section)

    def test_office_adjustment_is_a_separate_event_and_cannot_be_repeated(self):
        stock = self.event(1, "Opening balance", site="North", storage="Diesel", volume=200000)
        check = self.event(2, "Stock check", site="North", storage="Diesel", expected=200000, counted=195000)
        first = self.sync(stock, check)
        form = urlencode({"event": check["id"], "reason": "Verified count", "key": self.server.form_key}).encode()
        self.request("/office/adjust", AUTH, form, "application/x-www-form-urlencoded")
        with self.assertRaises(HTTPError) as duplicate:
            self.request("/office/adjust", AUTH, form, "application/x-www-form-urlencoded")
        self.assertEqual(duplicate.exception.code, 400)
        changes = self.sync(cursor=first["cursor"])["events"]
        self.assertEqual([(row["kind"], row["volume"]) for row in changes], [("Stock adjustment", -5000)])
        self.assertRegex(self.request("/", AUTH).decode(), r"<td[^>]*>195</td>")

    def test_erp_draft_recovered_after_lost_response(self):
        config = {"Receipt": {"endpoint": "https://bc.invalid/FuelReceipts", "unique_external_id": True,
                              "external_id_field": "ExternalId", "document_field": "Number",
                              "fields": {"Quantity": "litres"}}}
        connector = DraftConnector(config, "Bearer test")
        writes = []

        def transport(url, body=None):
            if body is None:
                return {"value": [{"Number": "DRAFT-1"}] if writes else []}
            writes.append(body)
            raise ConnectorError("Simulated lost response after Business Central saved the draft")

        connector.request = transport
        self.server.connector = connector
        receipt = self.event(1, "Receipt", site="North", storage="Diesel", volume=125500)
        self.sync(receipt)
        form = urlencode({"event": receipt["id"], "key": self.server.form_key}).encode()
        self.request("/office/draft", AUTH, form, "application/x-www-form-urlencoded")
        self.request("/office/draft", AUTH, form, "application/x-www-form-urlencoded")
        self.assertEqual(writes, [{"Quantity": 125.5, "ExternalId": receipt["id"]}])
        self.assertIn("Draft DRAFT-1", self.request("/", AUTH).decode())
        self.assertNotIn("FUEL-000001", self.request("/office/export.csv", AUTH).decode("utf-8-sig"))

    def test_auth_and_wrong_ledger(self):
        with self.assertRaises(HTTPError) as denied:
            self.request("/office/export.csv", "Bearer " + TABLET)
        self.assertEqual(denied.exception.code, 401)
        with self.assertRaises(HTTPError) as wrong:
            self.sync(ledger="a" * 32)
        self.assertEqual(wrong.exception.code, 400)


if __name__ == "__main__":
    unittest.main()
