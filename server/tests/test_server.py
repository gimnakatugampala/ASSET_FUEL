from datetime import date, timedelta

import pytest
from conftest import at, issue, login, sync, uid

from assetfuel import bc
from assetfuel.db import session
from assetfuel.models import BcEntry, Movement


def alerts(client, admin, rule=None):
    items = client.get("/api/v1/admin/alerts", headers=admin).json()["items"]
    return [a for a in items if rule is None or a["rule"] == rule]


def stock(client, admin):
    return client.get("/api/v1/admin/stores", headers=admin).json()[0]["stock_ml"]


# ---------------------------------------------------------------- sign-in and roles

def test_login_rejects_wrong_password(client):
    r = client.post("/api/v1/auth/login", json={"username": "admin", "password": "nope"})
    assert r.status_code == 401
    assert client.post("/api/v1/auth/login", json={"username": "ghost", "password": "nope"}).status_code == 401


def test_login_with_work_email(client):
    login(client, "admin@example.com", "correct-horse-1")


def test_me_and_password_change(client, admin):
    assert client.get("/api/v1/auth/me", headers=admin).json()["role"] == "admin"
    assert client.post("/api/v1/auth/password", headers=admin, json={"current": "x", "new": "y" * 12}).status_code == 400
    assert client.post("/api/v1/auth/password", headers=admin, json={"current": "correct-horse-1", "new": "short"}).status_code == 400
    assert client.post("/api/v1/auth/password", headers=admin, json={"current": "correct-horse-1", "new": "a-new-password"}).status_code == 200
    login(client, "admin", "a-new-password")


def test_requests_without_token_are_refused(client, setup):
    assert client.get("/api/v1/admin/dashboard").status_code == 401
    assert client.post("/api/v1/tablet/sync", json={}).status_code == 401
    assert client.post("/api/v1/tablet/sync", headers={"Authorization": "Bearer wrong"}, json={}).status_code == 401


def test_office_can_view_but_not_approve_or_change_setup(client, setup, office):
    assert client.get("/api/v1/admin/dashboard", headers=office).status_code == 200
    assert client.post("/api/v1/admin/assets", headers=office, json={"kind": "vehicle", "plate": "AB 1234"}).status_code == 403
    assert client.put("/api/v1/admin/settings", headers=office, json={"refuel_hours": "4"}).status_code == 403


def test_enroll_code_works_once(client, setup, admin):
    code = client.post(f"/api/v1/admin/stores/{setup['store']['id']}/enroll-code", headers=admin).json()["code"]
    second = client.post("/api/v1/tablet/enroll", json={"code": code}).json()
    assert second["letter"] == "B"  # first tablet got A, so slip numbers never clash
    assert client.post("/api/v1/tablet/enroll", json={"code": code}).status_code == 400


def test_disabled_tablet_is_refused(client, setup, admin):
    devices = client.get("/api/v1/admin/stores", headers=admin).json()[0]["devices"]
    client.patch(f"/api/v1/admin/devices/{devices[0]['id']}", headers=admin, json={"active": False})
    assert client.post("/api/v1/tablet/sync", headers=setup["tablet"], json={}).status_code == 401


# ---------------------------------------------------------------- tablet sync and stock

def test_first_sync_downloads_everything_the_tablet_needs(client, setup):
    data = sync(client, setup)
    assert data["store"]["stock_ml"] == 1_000_000
    assert {a["plate"] for a in data["assets"]} == {"LN-3374", "PC200 08"}
    assert [k["name"] for k in data["storekeepers"]] == ["Sunil"]
    assert data["storekeepers"][0]["pin_hash"].startswith("pbkdf2_sha256$60000$")
    assert data["stations"][0]["name"] == "Ceypetco Kadawatha"
    assert data["settings"]["quick_litres"] == "20,40,60,80,100,200"
    again = sync(client, setup, cursor=data["cursor"])
    assert again["assets"] == [] and again["movements"] == []


def test_receipt_and_issues_change_stock(client, setup, admin):
    receipt = {"id": uid(), "kind": "receipt", "slip_no": "GRN-KDW-A00001", "occurred_at": at(5),
               "litres_ml": 3_300_000, "expected_ml": 3_300_000, "reference": "PO-1", "recorded_by": setup["keeper"]["id"]}
    out = sync(client, setup, movements=[receipt, issue(setup, 120, hours_ago=3), issue(setup, 200, asset="site", hours_ago=2)])
    assert len(out["accepted"]) == 3 and out["rejected"] == []
    assert out["store"]["stock_ml"] == 1_000_000 + 3_300_000 - 120_000 - 200_000
    history = client.get(f"/api/v1/admin/assets/{setup['lorry']['id']}/history", headers=admin).json()
    assert history["total_ml"] == 120_000


def test_sync_is_safe_to_repeat_but_not_to_change(client, setup):
    entry = issue(setup, 50)
    assert sync(client, setup, movements=[entry])["accepted"] == [entry["id"]]
    assert sync(client, setup, movements=[entry])["accepted"] == [entry["id"]]  # retry after a lost reply
    changed = dict(entry, litres_ml=60_000)
    assert sync(client, setup, movements=[changed])["rejected"][0]["reason"].startswith("Slip")
    reused = dict(issue(setup, 10), slip_no=entry["slip_no"])
    assert "already used" in sync(client, setup, movements=[reused])["rejected"][0]["reason"]
    with session() as db:
        assert db.query(Movement).filter(Movement.kind == "issue").count() == 1


def test_bad_entries_are_rejected_one_by_one(client, setup):
    good = issue(setup, 20)
    unknown = issue(setup, 20, asset_id=uid())
    future = issue(setup, 20, occurred_at=at(-48))
    out = sync(client, setup, movements=[good, unknown, future])
    assert out["accepted"] == [good["id"]]
    assert len(out["rejected"]) == 2


# ---------------------------------------------------------------- alerts

def test_more_than_tank_raises_high_alert(client, setup, admin):
    sync(client, setup, movements=[issue(setup, 350)])  # tank is 300 L
    found = alerts(client, admin, "tank_exceeded")
    assert found and found[0]["severity"] == "high"


def test_type_limit_used_when_tank_unknown(client, setup, admin):
    sync(client, setup, movements=[issue(setup, 500, asset="digger")])  # machine limit 600 L
    assert alerts(client, admin, "tank_exceeded") == []
    sync(client, setup, movements=[issue(setup, 650, asset="digger", hours_ago=20)])
    assert len(alerts(client, admin, "tank_exceeded")) == 1


def test_refuel_too_soon_and_two_places(client, setup, admin):
    sync(client, setup, movements=[issue(setup, 50, hours_ago=4), issue(setup, 40, hours_ago=1)])
    assert len(alerts(client, admin, "refuel_too_soon")) == 1
    outside = {"id": uid(), "kind": "outside", "slip_no": "OUT-KDW-A00001", "occurred_at": at(0.5),
               "litres_ml": 30_000, "asset_id": setup["lorry"]["id"], "station_id": setup["station"]["id"],
               "reference": "R-778", "recorded_by": setup["keeper"]["id"]}
    sync(client, setup, movements=[outside])
    assert len(alerts(client, admin, "two_places")) == 1


def test_negative_stock_alert(client, setup, admin):
    sync(client, setup, movements=[issue(setup, 900, asset="site"), issue(setup, 200, asset="site", hours_ago=-1)])
    assert alerts(client, admin, "negative_stock")


def test_outside_fuel_rules(client, setup, admin):
    base = {"kind": "outside", "occurred_at": at(30), "litres_ml": 40_000, "asset_id": setup["digger"]["id"],
            "station_id": setup["station"]["id"], "recorded_by": setup["keeper"]["id"]}
    no_ref = dict(base, id=uid(), slip_no="OUT-1", reference="")
    assert "receipt number" in sync(client, setup, movements=[no_ref])["rejected"][0]["reason"]
    first = dict(base, id=uid(), slip_no="OUT-2", reference="R-1", authorised_ml=50_000, plate_mismatch=True)
    again = dict(base, id=uid(), slip_no="OUT-3", reference="R-1", occurred_at=at(10))
    out = sync(client, setup, movements=[first, again])
    assert len(out["accepted"]) == 2
    rules = {a["rule"] for a in alerts(client, admin)}
    assert {"duplicate_receipt", "plate_mismatch", "receipt_below_authorised"} <= rules
    assert out["store"]["stock_ml"] == 1_000_000  # outside fuel never touches store stock


def test_short_delivery(client, setup, admin):
    receipt = {"id": uid(), "kind": "receipt", "slip_no": "GRN-9", "occurred_at": at(), "litres_ml": 6_500_000,
               "expected_ml": 6_600_000, "reference": "DN-55"}
    sync(client, setup, movements=[receipt])
    assert alerts(client, admin, "short_delivery")
    assert not alerts(client, admin, "over_delivery")


def test_more_than_the_delivery_note(client, setup, admin):
    def receipt(slip, litres, **extra):
        return dict({"id": uid(), "kind": "receipt", "slip_no": slip, "occurred_at": at(), "litres_ml": litres * 1000,
                     "expected_ml": 6_600_000, "reference": "DN-56"}, **extra)
    exact = receipt("GRN-10", 6_600)
    little = receipt("GRN-11", 6_610, read_litres_ml=6_600_000)  # within the stock count limit (2%)
    lot = receipt("GRN-12", 8_600, reference="")
    no_note = receipt("GRN-13", 9_000, expected_ml=None)
    assert len(sync(client, setup, movements=[exact, little, lot, no_note])["accepted"]) == 4
    found = {a["movement_id"]: a for a in alerts(client, admin, "over_delivery")}
    assert set(found) == {little["id"], lot["id"]}
    assert found[little["id"]]["severity"] == "medium" and "DN-56" in found[little["id"]]["detail"]
    assert found[lot["id"]]["severity"] == "high"
    assert found[lot["id"]]["title"] == "KDW-FUEL1 added 2000 L more than the delivery note"
    assert not alerts(client, admin, "reading_changed")  # one alert for one difference
    changed = receipt("GRN-14", 7_000, expected_ml=7_000_000, read_litres_ml=6_600_000)  # the note's litres were changed
    sync(client, setup, movements=[changed])
    assert [a["movement_id"] for a in alerts(client, admin, "reading_changed")] == [changed["id"]]


def test_more_received_than_bought(client, setup, admin):
    bought = {"id": uid(), "kind": "purchase", "slip_no": "TR-KDW-A00031", "occurred_at": at(3), "litres_ml": 200_000,
              "station_id": setup["station"]["id"], "reference": "88240", "recorded_by": setup["keeper"]["id"]}
    received = {"id": uid(), "kind": "receipt", "slip_no": "GRN-KDW-A00031", "occurred_at": at(), "litres_ml": 260_000,
                "purchase_id": bought["id"], "recorded_by": setup["keeper"]["id"]}
    assert len(sync(client, setup, movements=[bought, received])["accepted"]) == 2
    over = alerts(client, admin, "over_delivery")
    assert len(over) == 1 and over[0]["severity"] == "high" and "60 L more than was bought" in over[0]["title"]


def test_every_alert_rule_has_a_readable_name():
    import re
    from pathlib import Path
    from assetfuel import alerts as rules
    source = "".join(p.read_text(encoding="utf-8") for p in Path(rules.__file__).parent.rglob("*.py"))
    raised = set(re.findall(r'raise_alert\(\s*db,\s*"(\w+)"', source))
    assert "dip_short" in raised and raised <= set(rules.RULES), raised - set(rules.RULES)


def test_typed_ratio_daily_check(client, setup, admin):
    from datetime import datetime, timezone
    from assetfuel import alerts as rules
    entries = [issue(setup, 10, hours_ago=i * 0.1 + 7 * (i % 2), scan_method="digits", asset="lorry" if i % 2 else "digger")
               for i in range(6)]
    sync(client, setup, movements=entries)
    with session() as db:
        rules.run_periodic(db, datetime.now(timezone.utc))
        db.commit()
    assert alerts(client, admin, "typed_instead_of_scanned")


# ---------------------------------------------------------------- counts and corrections

def test_count_gap_then_approval_adjusts_stock(client, setup, admin):
    sync(client, setup, movements=[issue(setup, 100, asset="site", hours_ago=2)])
    count = {"id": uid(), "slip_no": "CNT-1", "occurred_at": at(1), "expected_ml": 900_000, "counted_ml": 850_000,
             "recorded_by": setup["keeper"]["id"]}
    sync(client, setup, counts=[count])
    gap = alerts(client, admin, "count_gap")
    assert gap and gap[0]["severity"] == "high"  # 50 L is over the 20 L / 2% line
    # a later issue must not change the adjustment: it is based on stock at count time
    sync(client, setup, movements=[issue(setup, 10, asset="site", hours_ago=0)])
    assert client.get(f"/api/v1/admin/counts/{count['id']}", headers=admin).json()["counted_by_name"] == "Sunil"
    waiting = client.get("/api/v1/admin/counts?status=open", headers=admin).json()
    assert waiting[0]["server_stock_ml"] == 900_000
    office = login(client, "office", "correct-horse-2")
    assert client.post(f"/api/v1/admin/counts/{count['id']}/approve", headers=office, json={"reason": "ok"}).status_code == 403
    r = client.post(f"/api/v1/admin/counts/{count['id']}/approve", headers=admin, json={"reason": "Leak found"})
    assert r.json()["adjustment_ml"] == -50_000
    assert stock(client, admin) == 1_000_000 - 100_000 - 10_000 - 50_000
    assert alerts(client, admin, "count_gap") == []
    assert client.post(f"/api/v1/admin/counts/{count['id']}/approve", headers=admin, json={"reason": "again"}).status_code == 400


def test_matching_count_needs_nothing(client, setup, admin):
    count = {"id": uid(), "slip_no": "CNT-2", "occurred_at": at(), "expected_ml": 1_000_000, "counted_ml": 1_000_000}
    sync(client, setup, counts=[count])
    assert client.get("/api/v1/admin/counts", headers=admin).json()[0]["status"] == "matched"


def test_correction_approval_adds_adjustment_and_keeps_original(client, setup, admin):
    entry = issue(setup, 80)
    sync(client, setup, movements=[entry])
    fix = {"id": uid(), "movement_id": entry["id"], "proposed_ml": 60_000, "reason": "Typed 80, gave 60",
           "requested_at": at(-0.1), "recorded_by": setup["keeper"]["id"]}
    sync(client, setup, corrections=[fix])
    assert alerts(client, admin, "correction_requested")
    assert client.get(f"/api/v1/admin/corrections/{fix['id']}", headers=admin).json()["effective_ml"] == 80_000
    r = client.post(f"/api/v1/admin/corrections/{fix['id']}/approve", headers=admin, json={"reason": "Checked meter"})
    assert r.json()["change_ml"] == -20_000
    assert stock(client, admin) == 1_000_000 - 60_000
    detail = client.get(f"/api/v1/admin/movements/{entry['id']}", headers=admin).json()
    assert detail["movement"]["litres_ml"] == 80_000  # the original slip is never edited
    assert detail["adjustments"][0]["store_delta_ml"] == 20_000
    history = client.get(f"/api/v1/admin/assets/{setup['lorry']['id']}/history", headers=admin).json()
    assert history["total_ml"] == 60_000
    # a second correction counts from the corrected value
    fix2 = dict(fix, id=uid(), proposed_ml=70_000, reason="Second look")
    sync(client, setup, corrections=[fix2])
    assert client.post(f"/api/v1/admin/corrections/{fix2['id']}/approve", headers=admin, json={"reason": "ok"}).json()["change_ml"] == 10_000


def test_correction_reject(client, setup, admin):
    entry = issue(setup, 80)
    fix = {"id": uid(), "movement_id": entry["id"], "proposed_ml": 10_000, "reason": "x?", "requested_at": at()}
    sync(client, setup, movements=[entry], corrections=[fix])
    client.post(f"/api/v1/admin/corrections/{fix['id']}/reject", headers=admin, json={"reason": "Slip is right"})
    assert stock(client, admin) == 920_000


# ---------------------------------------------------------------- photos

def test_photo_upload_once(client, setup, admin):
    receipt = {"id": uid(), "kind": "receipt", "slip_no": "GRN-P", "occurred_at": at(), "litres_ml": 1_000_000}
    sync(client, setup, movements=[receipt])
    url = f"/api/v1/tablet/movements/{receipt['id']}/photo"
    jpeg = b"\xff\xd8\xff\xe0" + b"0" * 100
    assert client.put(url, headers=setup["tablet"], content=b"not a jpeg").status_code == 400
    assert client.put(url, headers=setup["tablet"], content=jpeg).status_code == 200
    assert client.put(url, headers=setup["tablet"], content=jpeg + b"1").status_code == 200  # original kept
    got = client.get(f"/api/v1/admin/movements/{receipt['id']}/photo", headers=admin)
    assert got.status_code == 200 and got.content == jpeg


def test_signatures_kept_with_the_slip(client, setup, admin):
    import base64
    png = b"\x89PNG\r\n\x1a\n" + b"sig" * 20
    signed = issue(setup, 40, requested_by_name="Chandrasiri", requested_by_title="Driver",
                   signatures={"requested": base64.b64encode(png).decode(), "issued": base64.b64encode(png + b"2").decode()})
    bad = issue(setup, 10, signatures={"requested": base64.b64encode(b"not a png").decode()})
    odd = issue(setup, 10, signatures={"boss": base64.b64encode(png).decode()})
    result = sync(client, setup, movements=[signed, bad, odd])
    assert result["accepted"] == [signed["id"]]
    assert {r["id"] for r in result["rejected"]} == {bad["id"], odd["id"]}
    assert sync(client, setup, movements=[signed])["accepted"] == [signed["id"]]  # retry is fine
    detail = client.get(f"/api/v1/admin/movements/{signed['id']}", headers=admin).json()["movement"]
    assert detail["signatures"] == ["requested", "issued"]
    assert detail["requested_by_name"] == "Chandrasiri" and detail["requested_by_title"] == "Driver"
    got = client.get(f"/api/v1/admin/movements/{signed['id']}/signatures/issued", headers=admin)
    assert got.status_code == 200 and got.content == png + b"2" and got.headers["content-type"] == "image/png"
    assert client.get(f"/api/v1/admin/movements/{signed['id']}/signatures/certified", headers=admin).status_code == 404


def test_slip_header_settings_reach_the_tablet(client, setup, admin):
    assert sync(client, setup)["settings"]["slip_company_name"] == "ASSET ENGINEERING (PRIVATE) LIMITED"
    r = client.put("/api/v1/admin/settings", headers=admin, json={"slip_company_name": "Asset Engineering Ltd"})
    assert r.status_code == 200, r.text
    assert sync(client, setup)["settings"]["slip_company_name"] == "Asset Engineering Ltd"


def _alerts(client, admin, rule):
    return client.get(f"/api/v1/admin/alerts?rule={rule}", headers=admin).json()["items"]


def outside(setup, litres, receipt, **extra):
    data = {"id": uid(), "kind": "outside", "slip_no": f"OUT-KDW-A{uid()[:6]}", "occurred_at": at(), "litres_ml": int(litres * 1000),
            "asset_id": setup["lorry"]["id"], "station_id": setup["station"]["id"], "reference": receipt,
            "recorded_by": setup["keeper"]["id"]}
    data.update(extra)
    return data


def test_receipt_read_by_camera_then_changed_by_hand(client, setup, admin):
    same = outside(setup, 40, "88231", read_litres_ml=40_000, read_reference="88231", amount_cents=1_250_000,
                   read_amount_cents=1_250_000, ocr_text="CEYPETCO\nLITRES 40.00", photo_fingerprint="0f0f0f0f0f0f0f0f")
    raised = outside(setup, 60, "88232", read_litres_ml=40_000, read_reference="88232")
    assert len(sync(client, setup, movements=[same, raised])["accepted"]) == 2
    changed = _alerts(client, admin, "reading_changed")
    assert [a["movement_id"] for a in changed] == [raised["id"]] and changed[0]["severity"] == "high"
    detail = client.get(f"/api/v1/admin/movements/{same['id']}", headers=admin).json()
    assert detail["movement"]["amount_cents"] == 1_250_000 and detail["ocr_text"].startswith("CEYPETCO")


def test_no_photo_and_reused_photo_are_flagged(client, setup, admin):
    first = outside(setup, 30, "70001", photo_fingerprint="ffff0000ffff0000")
    again = outside(setup, 30, "70002", photo_fingerprint="ffff0000ffff0003")  # 2 bits apart: same paper
    other = outside(setup, 30, "70003", photo_fingerprint="0123456789abcdef")
    typed = outside(setup, 30, "70004", no_photo_reason="Camera broken")
    bad = outside(setup, 30, "70005", photo_fingerprint="not-hex")
    result = sync(client, setup, movements=[first, again, other, typed, bad])
    assert result["rejected"][0]["id"] == bad["id"]
    assert [a["movement_id"] for a in _alerts(client, admin, "photo_reused")] == [again["id"]]
    assert [a["movement_id"] for a in _alerts(client, admin, "no_photo")] == [typed["id"]]


def test_purchase_in_transit_then_received_with_loss(client, setup, admin):
    purchase = {"id": uid(), "kind": "purchase", "slip_no": "TR-KDW-A00001", "occurred_at": at(30), "litres_ml": 200_000,
                "station_id": setup["station"]["id"], "reference": "88232", "amount_cents": 6_250_000,
                "recorded_by": setup["keeper"]["id"]}
    before = sync(client, setup, movements=[purchase])
    assert before["accepted"] == [purchase["id"]] and before["store"]["stock_ml"] == 1_000_000  # in transit: no stock yet
    assert any(s["code"] == "KDW-FUEL1" for s in before["stores"])
    from assetfuel import alerts as rules
    with session() as db:
        rules.run_periodic(db)
        db.commit()
    assert [a["movement_id"] for a in _alerts(client, admin, "transit_overdue")] == [purchase["id"]]

    receipt = {"id": uid(), "kind": "receipt", "slip_no": "GRN-KDW-A00001", "occurred_at": at(), "litres_ml": 150_000,
               "purchase_id": purchase["id"], "recorded_by": setup["keeper"]["id"]}
    twice = dict(receipt, id=uid(), slip_no="GRN-KDW-A00002")
    after = sync(client, setup, movements=[receipt, twice])
    assert after["accepted"] == [receipt["id"]] and "already received" in after["rejected"][0]["reason"]
    assert after["store"]["stock_ml"] == 1_150_000
    loss = _alerts(client, admin, "transit_loss")
    assert len(loss) == 1 and loss[0]["title"].startswith("50 L lost in transit")
    detail = client.get(f"/api/v1/admin/movements/{purchase['id']}", headers=admin).json()
    assert detail["delivery"]["id"] == receipt["id"]
    dup = dict(purchase, id=uid(), slip_no="TR-KDW-A00002", occurred_at=at())
    sync(client, setup, movements=[dup])
    assert [a["movement_id"] for a in _alerts(client, admin, "duplicate_receipt")] == [dup["id"]]


# ---------------------------------------------------------------- Business Central

class FakeBc:
    def __init__(self, locations=(), entries=()):
        self.locations, self.entries = list(locations), list(entries)

    def get_all(self, service, params):
        if service == "AF_Locations":
            return self.locations
        last = int(params["$filter"].rsplit(" ", 1)[1])
        return [e for e in self.entries if e["Entry_No"] > last]


def bc_row(no, doc, qty, ext="", day=None, location="KDW-FUEL1"):
    day = day or (date.today() - timedelta(days=1)).isoformat()
    return {"Entry_No": no, "Posting_Date": day, "Entry_Type": "Negative Adjmt.", "Document_No": doc,
            "External_Document_No": ext, "Item_No": "800052", "Description": "Diesel", "Location_Code": location,
            "Quantity": qty}


def test_bc_locations_and_slip_match(client, setup, admin, monkeypatch):
    monkeypatch.setattr(bc.settings, "bc_odata_base", "https://bc.example/ODataV4/Company('X')")
    entry = issue(setup, 120, slip="GIN-KDW-A00007")
    other = issue(setup, 75, asset="site", hours_ago=2)
    sync(client, setup, movements=[entry, other])
    fake = FakeBc([{"Code": "CRSH01", "Name": "Crusher"}],
                  [bc_row(1, "GIN-0001", -120, ext="GIN-KDW-A00007"),
                   bc_row(2, "GIN-0002", -75),                 # no slip number: one probable match
                   bc_row(3, "GIN-0003", -33),                 # nothing in the app
                   bc_row(4, "GIN-0004", -50, ext="GIN-KDW-A00007")])  # same slip, other litres
    with session() as db:
        assert bc.sync_locations(db, fake) == 1
        assert bc.sync_ledger(db, fake) == 4
    erp = client.get("/api/v1/admin/erp", headers=admin).json()
    posted = {m["slip_no"]: m for m in erp["posted"]}
    assert posted["GIN-KDW-A00007"]["erp_linked_by"] == "slip"
    assert posted[other["slip_no"]]["erp_linked_by"] == "probable"
    assert [e["entry_no"] for e in erp["missing_in_app"]] == [3]
    assert alerts(client, admin, "bc_mismatch")
    assert any(l["code"] == "CRSH01" for l in client.get("/api/v1/admin/locations", headers=admin).json())
    # the BC entry with no slip becomes an alert once the grace time has passed
    from datetime import datetime, timezone
    from assetfuel import alerts as rules
    with session() as db:
        rules.run_periodic(db, datetime.now(timezone.utc) + timedelta(days=2))
        db.commit()
    missing = alerts(client, admin, "bc_missing_slip")
    assert missing and missing[0]["severity"] == "high"
    # office links it by hand; the alert closes
    third = issue(setup, 33, asset="site", hours_ago=1)
    sync(client, setup, movements=[third])
    r = client.post("/api/v1/admin/erp/entries/3/link", headers=login(client, "office", "correct-horse-2"),
                    json={"movement_id": third["id"]})
    assert r.status_code == 200
    assert alerts(client, admin, "bc_missing_slip") == []


def test_unposted_slip_alert_and_manual_link(client, setup, admin, monkeypatch):
    monkeypatch.setattr(bc.settings, "bc_odata_base", "https://bc.example/x")
    old = issue(setup, 40, hours_ago=24 * 12)
    sync(client, setup, movements=[old])
    from datetime import datetime, timezone
    from assetfuel import alerts as rules
    with session() as db:
        rules.run_periodic(db, datetime.now(timezone.utc))
        db.commit()
    assert alerts(client, admin, "slip_unposted")
    client.post(f"/api/v1/admin/movements/{old['id']}/erp", headers=admin, json={"document_no": "GIN-8877"})
    assert alerts(client, admin, "slip_unposted") == []


class FakeBcWrite:
    def __init__(self, lines=(), journal=()):
        self.lines, self.journal, self.posted = list(lines), list(journal), []

    def get_all(self, service, params):
        return self.lines if service == "AF_PurchaseLines" else self.journal

    def post(self, service, body):
        self.posted.append(body)
        self.journal.append(body)
        return body


def po_line(doc, line, litres, location="KDW-FUEL1", date_="2026-12-10"):
    return {"Document_Type": "Order", "Document_No": doc, "Line_No": line, "Type": "Item", "No": "800052",
            "Buy_from_Vendor_No": "V-CPC", "Location_Code": location, "Outstanding_Quantity": litres,
            "Expected_Receipt_Date": date_}


def test_barrel_batch_with_seals_and_arrival_check(client, setup, admin):
    base = {"kind": "purchase", "station_id": setup["station"]["id"], "recorded_by": setup["keeper"]["id"],
            "barrel_count": 10, "barrel_size_ml": 200_000}
    over = dict(base, id=uid(), slip_no="TR-KDW-A00011", occurred_at=at(6), litres_ml=2_100_000, reference="R-1",
                seal_from="S-501", seal_to="S-510")                       # 2,100 L into 10 x 200 L
    unsealed = dict(base, id=uid(), slip_no="TR-KDW-A00012", occurred_at=at(5), litres_ml=1_900_000, reference="R-2")
    wrong = dict(base, id=uid(), slip_no="TR-KDW-A00013", occurred_at=at(4), litres_ml=1_950_000, reference="R-3",
                 seal_from="S-601", seal_to="S-612")                      # 12 seals for 10 barrels
    good = dict(base, id=uid(), slip_no="TR-KDW-A00014", occurred_at=at(3), litres_ml=1_980_000, reference="R-4",
                seal_from="s-701", seal_to="s-710")
    assert len(sync(client, setup, movements=[over, unsealed, wrong, good])["accepted"]) == 4
    assert [a["movement_id"] for a in _alerts(client, admin, "barrels_overfilled")] == [over["id"]]
    assert [a["movement_id"] for a in _alerts(client, admin, "no_seals")] == [unsealed["id"]]
    assert [a["movement_id"] for a in _alerts(client, admin, "seal_range")] == [wrong["id"]]
    # Arrival: the barrel count and seal check are required for a barrel batch.
    arrival = {"id": uid(), "kind": "receipt", "slip_no": "GRN-KDW-A00011", "occurred_at": at(1), "litres_ml": 1_760_000,
               "purchase_id": good["id"], "recorded_by": setup["keeper"]["id"]}
    assert "Count the barrels" in sync(client, setup, movements=[arrival])["rejected"][0]["reason"]
    arrival.update(barrels_arrived=9, seals_ok=False, seal_note="S-704 broken",
                   dips=[{"seal": "s-702", "litres_ml": 198_000}, {"seal": "S-708", "litres_ml": 185_000}])
    assert sync(client, setup, movements=[arrival])["accepted"] == [arrival["id"]]
    assert _alerts(client, admin, "barrels_missing")[0]["severity"] == "high"
    assert "S-704 broken" in _alerts(client, admin, "seal_broken")[0]["detail"]
    short = _alerts(client, admin, "dip_short")
    assert len(short) == 1 and "S-708" in short[0]["detail"] and "S-702" not in short[0]["detail"]  # average 198 L
    detail = client.get(f"/api/v1/admin/movements/{arrival['id']}", headers=admin).json()
    assert detail["movement"]["barrels_arrived"] == 9 and detail["movement"]["dips"][0]["seal"] == "S-702"
    assert sync(client, setup)["settings"]["dip_checks"] == "3"


def test_bc_open_purchase_orders_reach_the_tablet_and_close(client, setup, admin, monkeypatch):
    monkeypatch.setattr(bc.settings, "bc_odata_base", "https://bc.example/x")
    monkeypatch.setattr(bc.settings, "bc_purchase_lines_service", "AF_PurchaseLines")
    fake = FakeBcWrite([po_line("PO-2001", 10000, 6600), po_line("PO-2002", 10000, 3300, location="CRSH01")])
    with session() as db:
        assert bc.sync_purchase_lines(db, fake) == 2
    pos = sync(client, setup)["expected_deliveries"]
    assert [(p["document_no"], p["outstanding_ml"]) for p in pos] == [("PO-2001", 6_600_000)]  # only this store's
    receipt = {"id": uid(), "kind": "receipt", "slip_no": "GRN-KDW-A00002", "occurred_at": at(1),
               "litres_ml": 6_500_000, "reference": "po-2001", "recorded_by": setup["keeper"]["id"]}
    out = sync(client, setup, movements=[receipt], cursor=0)
    assert out["accepted"] == [receipt["id"]]
    po = next(p for p in out["expected_deliveries"] if p["document_no"] == "PO-2001")
    assert po["status"] == "received" and po["movement_id"] == receipt["id"]
    with session() as db:
        assert db.get(Movement, receipt["id"]).expected_ml == 6_600_000  # filled from the PO: short delivery shows
    # BC posts the receipt: the line leaves the open list and closes here
    fake.lines = [po_line("PO-2002", 10000, 3300, location="CRSH01")]
    with session() as db:
        bc.sync_purchase_lines(db, fake)
    erp = client.get("/api/v1/admin/erp", headers=admin).json()
    assert [d["document_no"] for d in erp["expected_deliveries"]] == ["PO-2002"]
    assert erp["status"]["purchase_orders"] is True and erp["status"]["drafts"] is False


def test_bc_draft_lines_are_written_once_and_only_when_switched_on(client, setup, admin, monkeypatch):
    monkeypatch.setattr(bc.settings, "bc_odata_base", "https://bc.example/x")
    gin = issue(setup, 120, slip="GIN-KDW-A00031")
    site = issue(setup, 60, asset="site", hours_ago=2)
    sync(client, setup, movements=[gin, site])
    fake = FakeBcWrite(journal=[{"Document_No": "GIN-OLD", "Line_No": 30000, "Journal_Template_Name": "ITEM",
                                 "Journal_Batch_Name": "ASSETFUEL"}])
    with session() as db:
        monkeypatch.setattr(bc, "BcClient", lambda: fake)
        monkeypatch.setattr(bc, "sync_locations", lambda db, c: 0)
        monkeypatch.setattr(bc, "sync_ledger", lambda db, c: 0)
        assert "drafts" not in bc.run_sync(db)  # switched off: nothing written
        assert fake.posted == []
        monkeypatch.setattr(bc.settings, "bc_draft_service", "AF_ItemJournal")
        assert bc.run_sync(db)["drafts"] == {"written": 2, "failed": 0}
        assert bc.run_sync(db)["drafts"] == {"written": 0, "failed": 0}  # never twice
    first = next(b for b in fake.posted if b["Document_No"] == "GIN-KDW-A00031")
    assert first["Entry_Type"] == "Negative Adjmt." and first["Quantity"] == 120 and first["Line_No"] == 50000  # after the older site slip (40000)
    assert first["Location_Code"] == "KDW-FUEL1" and first["Item_No"] == "800052"
    erp = client.get("/api/v1/admin/erp", headers=admin).json()
    assert {w["bc_draft"]["status"] for w in erp["waiting"]} == {"written"}
    assert erp["status"]["drafts_written"] == 2


def test_bc_switched_off_reports_clearly(client, setup, admin):
    r = client.post("/api/v1/admin/erp/sync", headers=admin).json()
    assert r["ok"] is False and "switched off" in r["error"]


def test_bc_amounts_are_exact():
    assert bc._ml("-120.5") == -120_500
    assert bc._ml(33.333) == 33_333


# ---------------------------------------------------------------- setup, labels, Excel, reports

def test_duplicate_plate_refused(client, setup, admin):
    r = client.post("/api/v1/admin/assets", headers=admin, json={"kind": "vehicle", "plate": "ln 3374"})
    assert r.status_code == 400 and "already registered" in r.json()["detail"]


def test_storekeeper_needs_pin_and_pin_change_reaches_tablet(client, setup, admin):
    assert client.post("/api/v1/admin/users", headers=admin, json={"name": "Kamal", "role": "storekeeper"}).status_code == 400
    cursor = sync(client, setup)["cursor"]
    client.patch(f"/api/v1/admin/users/{setup['keeper']['id']}", headers=admin, json={"pin": "9090"})
    keepers = sync(client, setup, cursor=cursor)["storekeepers"]
    assert keepers and keepers[0]["pin_hash"]
    client.patch(f"/api/v1/admin/users/{setup['keeper']['id']}", headers=admin, json={"store_id": None, "active": False})
    keepers = sync(client, setup, cursor=cursor)["storekeepers"]
    assert keepers[0]["active"] is False


def test_labels_pdf_marks_printed(client, setup, admin):
    r = client.post("/api/v1/admin/assets/labels.pdf", headers=admin, json={"unprinted_only": True})
    assert r.status_code == 200 and r.content.startswith(b"%PDF")
    assets = client.get("/api/v1/admin/assets", headers=admin).json()
    assert all(a["label_printed_at"] for a in assets)
    assert client.post("/api/v1/admin/assets/labels.pdf", headers=admin, json={"unprinted_only": True}).status_code == 400


def test_excel_import_and_export(client, setup, admin):
    template = client.get("/api/v1/admin/assets/template.xlsx", headers=admin)
    r = client.post("/api/v1/admin/assets/import", headers=admin,
                    files={"file": ("vehicles.xlsx", template.content, "application/octet-stream")})
    assert r.json() == {"created": 0, "updated": 2, "problems": []}  # both sample plates already exist (PC200-08 = PC200 08)
    csv = "Plate,Type,Ownership,Tank litres\nNB-1234,Lorry,Company,250\nEX 77,Excavator,Rented,oops\n"
    r = client.post("/api/v1/admin/assets/import", headers=admin, files={"file": ("list.csv", csv.encode(), "text/csv")})
    assert r.json()["created"] == 2 and r.json()["problems"]
    kinds = {a["plate"]: a["kind"] for a in client.get("/api/v1/admin/assets", headers=admin).json()}
    assert kinds["EX 77"] == "machine" and kinds["NB-1234"] == "vehicle"
    sync(client, setup, movements=[issue(setup, 25)])
    today = date.today()
    x = client.get(f"/api/v1/admin/reports/movements.xlsx?start={today - timedelta(days=3)}&end={today}", headers=admin)
    assert x.status_code == 200 and x.content[:2] == b"PK"


def test_consumption_report_and_dashboard(client, setup, admin):
    sync(client, setup, movements=[issue(setup, 25), issue(setup, 40, asset="digger", hours_ago=1),
                                   issue(setup, 100, asset="site", hours_ago=2)])
    today = date.today()
    r = client.get(f"/api/v1/admin/reports/consumption?start={today - timedelta(days=3)}&end={today}&group=asset",
                   headers=admin).json()
    assert {i["label"]: i["from_stores_ml"] for i in r["items"]} == {"LN-3374": 25_000, "PC200 08": 40_000}
    sites = client.get(f"/api/v1/admin/reports/consumption?start={today - timedelta(days=3)}&end={today}&group=site",
                       headers=admin).json()
    assert sites["items"][0]["label"] == "VIC01"
    d = client.get("/api/v1/admin/dashboard", headers=admin).json()
    assert d["stores"][0]["stock_ml"] == 1_000_000 - 165_000
    assert len(d["recent"]) == 4  # 3 issues + opening stock


def test_settings_validation(client, admin):
    assert client.put("/api/v1/admin/settings", headers=admin, json={"nope": "1"}).status_code == 400
    assert client.put("/api/v1/admin/settings", headers=admin, json={"refuel_hours": "-1"}).status_code == 400
    assert client.put("/api/v1/admin/settings", headers=admin, json={"quick_litres": "10, 20,x"}).status_code == 400
    r = client.put("/api/v1/admin/settings", headers=admin, json={"quick_litres": "10, 20, 50", "refuel_hours": "4"})
    assert r.json()["values"]["quick_litres"] == "10,20,50"


def test_search_movements(client, setup, admin):
    sync(client, setup, movements=[issue(setup, 25, slip="GIN-KDW-A00099"), issue(setup, 30, asset="digger", hours_ago=8)])
    r = client.get("/api/v1/admin/movements?q=3374", headers=admin).json()
    assert r["total"] == 1 and r["items"][0]["slip_no"] == "GIN-KDW-A00099"
    assert client.get("/api/v1/admin/movements?kind=issue", headers=admin).json()["total"] == 2


# ---------------------------------------------------------------- tanks and pump meters

def second_tank(client, admin, has_meter=True, location="KDW-FUEL1", code="KDW-FUEL2"):
    r = client.post("/api/v1/admin/stores", headers=admin, json={
        "code": code, "name": "Second tank", "location_code": location, "opening_litres": 500,
        "opening_date": (date.today() - timedelta(days=30)).isoformat(), "has_meter": has_meter})
    assert r.status_code == 200, r.text
    return r.json()


def test_one_tablet_issues_from_every_tank_at_its_location(client, setup, admin):
    tank2 = second_tank(client, admin)
    other = second_tank(client, admin, location="VIC01", code="VIC-FUEL1")
    out = sync(client, setup, movements=[issue(setup, 40, store_id=tank2["id"]), issue(setup, 10)])
    assert len(out["accepted"]) == 2
    tanks = {t["code"]: t for t in out["tanks"]}
    assert set(tanks) == {"KDW-FUEL1", "KDW-FUEL2"} and out["tanks"][0]["code"] == "KDW-FUEL1"
    assert tanks["KDW-FUEL2"]["stock_ml"] == 460_000 and tanks["KDW-FUEL1"]["stock_ml"] == 990_000
    assert {m["store_code"] for m in out["movements"] if m["kind"] == "issue"} == {"KDW-FUEL1", "KDW-FUEL2"}
    refused = sync(client, setup, movements=[issue(setup, 5, store_id=other["id"])])["rejected"]
    assert "not at this tablet's location" in refused[0]["reason"]
    count = {"id": uid(), "slip_no": "CNT-KDW-A00001", "occurred_at": at(0), "counted_ml": 460_000,
             "expected_ml": 460_000, "recorded_by": setup["keeper"]["id"], "store_id": tank2["id"]}
    assert sync(client, setup, counts=[count])["accepted"] == [count["id"]]
    pdf = client.post("/api/v1/admin/stores/labels.pdf", headers=admin, json={"store_ids": [tank2["id"], setup["store"]["id"]]})
    assert pdf.status_code == 200 and pdf.content.startswith(b"%PDF")


def test_pump_meter_compared_with_slips(client, setup, admin):
    tank2 = second_tank(client, admin)
    meter = lambda ml, hours_ago: {"id": uid(), "store_id": tank2["id"], "reading_ml": ml, "occurred_at": at(hours_ago),
                                   "recorded_by": setup["keeper"]["id"]}
    # No meter on the first tank: refused.
    assert "pump meter" in sync(client, setup, meters=[dict(meter(1, 9), store_id=setup["store"]["id"])])["rejected"][0]["reason"]
    # Morning 100,000 L; 60 L on slips; evening 100,062 L: within the 5 L tolerance.
    out = sync(client, setup, movements=[issue(setup, 60, store_id=tank2["id"], hours_ago=4)],
               meters=[meter(100_000_000, 8), meter(100_062_000, 1)])
    assert len(out["accepted"]) == 3 and len(out["meters"]) == 2
    assert _alerts(client, admin, "meter_gap") == []
    # Next day the pump gives 100 L but slips show only 30 L.
    sync(client, setup, movements=[issue(setup, 30, store_id=tank2["id"], hours_ago=0.5)], meters=[meter(100_162_000, 0)])
    gap = _alerts(client, admin, "meter_gap")
    assert len(gap) == 1 and "70 L more than the slips" in gap[0]["title"]
    # A reading lower than the last one.
    sync(client, setup, meters=[meter(100_000_500, -1)])
    assert any("backwards" in a["title"] for a in _alerts(client, admin, "meter_gap"))
    readings = client.get(f"/api/v1/admin/stores/{tank2['id']}/meters", headers=admin).json()["readings"]
    assert readings[1]["pumped_ml"] == 100_000 and readings[1]["issued_ml"] == 30_000
    listed = {s["code"]: s for s in client.get("/api/v1/admin/stores", headers=admin).json()}
    assert listed["KDW-FUEL2"]["last_meter"]["reading_ml"] == 100_000_500 and listed["KDW-FUEL2"]["has_meter"]


def test_tablet_letters_unique_across_a_location(client, setup, admin):
    tank2 = second_tank(client, admin)
    code = client.post(f"/api/v1/admin/stores/{tank2['id']}/enroll-code", headers=admin).json()["code"]
    letter = client.post("/api/v1/tablet/enroll", json={"code": code, "device_name": "Tab 2"}).json()["letter"]
    assert letter != setup["letter"]


# ---------------------------------------------------------------- register health and closing

def test_count_overdue_alert_and_register_health(client, setup, admin):
    from datetime import datetime, timedelta, timezone
    from assetfuel import alerts as rules
    with session() as db:
        rules.run_periodic(db, datetime.now(timezone.utc))
        db.commit()
    overdue = _alerts(client, admin, "count_overdue")  # opening stock is 30 days old, never counted
    assert len(overdue) == 1 and "KDW-FUEL1" in overdue[0]["title"]
    items = client.get("/api/v1/admin/health", headers=admin).json()["items"]
    kinds = {i["kind"] for i in items}
    assert {"count_overdue", "no_label", "keeper_quiet"} <= kinds and "no_opening" not in kinds
    count = {"id": uid(), "slip_no": "CNT-9", "occurred_at": at(0), "expected_ml": 1_000_000, "counted_ml": 1_000_000}
    sync(client, setup, counts=[count])
    assert _alerts(client, admin, "count_overdue") == []
    kinds = {i["kind"] for i in client.get("/api/v1/admin/health", headers=admin).json()["items"]}
    assert "count_overdue" not in kinds


def test_store_and_location_cannot_close_while_in_use(client, setup, admin):
    store_id = setup["store"]["id"]
    blockers = client.get(f"/api/v1/admin/stores/{store_id}/close-check", headers=admin).json()["blockers"]
    assert any("holds 1" in b for b in blockers) and any("Sunil" in b for b in blockers) and any("tablet" in b for b in blockers)
    r = client.patch(f"/api/v1/admin/stores/{store_id}", headers=admin, json={"active": False})
    assert r.status_code == 409 and "still holds" in r.json()["detail"]
    r = client.patch("/api/v1/admin/locations/KDW-FUEL1", headers=admin, json={"active": False})
    assert r.status_code == 409 and "KDW-FUEL1" in r.json()["detail"]
    assert client.patch("/api/v1/admin/locations/VIC01", headers=admin, json={"active": False}).status_code == 200
    # An empty store with nobody on it closes.
    empty = client.post("/api/v1/admin/stores", headers=admin, json={"code": "VIC-FUEL9", "name": "Spare", "location_code": "KDW-FUEL1"}).json()
    assert client.patch(f"/api/v1/admin/stores/{empty['id']}", headers=admin, json={"active": False}).status_code == 200


# ---------------------------------------------------------------- transfers between stores

def test_transfer_on_the_way_then_received_with_loss(client, setup, admin):
    from datetime import datetime, timedelta, timezone
    from assetfuel import alerts as rules
    ok = lambda r: (r.status_code == 200 or pytest.fail(r.text)) and r.json()
    site = ok(client.post("/api/v1/admin/stores", headers=admin, json={"code": "VIC-FUEL1", "name": "Victoria site tank",
                                                                       "location_code": "VIC01"}))
    code = ok(client.post(f"/api/v1/admin/stores/{site['id']}/enroll-code", headers=admin))["code"]
    tab2 = {"Authorization": f"Bearer {ok(client.post('/api/v1/tablet/enroll', json={'code': code, 'device_name': 'Site tab'}))['token']}"}
    send = {"id": uid(), "kind": "transfer", "slip_no": "TRF-KDW-A00001", "occurred_at": at(30), "litres_ml": 500_000,
            "dest_store_id": site["id"], "recorded_by": setup["keeper"]["id"]}
    out = sync(client, setup, movements=[send])
    assert out["accepted"] == [send["id"]] and out["store"]["stock_ml"] == 500_000  # left the main store at once
    seen = client.post("/api/v1/tablet/sync", headers=tab2, json={"cursor": 0}).json()
    assert [m["slip_no"] for m in seen["movements"] if m["kind"] == "transfer"] == ["TRF-KDW-A00001"]
    assert seen["store"]["stock_ml"] == 0  # not in the site's stock until received
    with session() as db:
        rules.run_periodic(db, datetime.now(timezone.utc))
        db.commit()
    assert _alerts(client, admin, "transit_overdue")
    blockers = client.get(f"/api/v1/admin/stores/{site['id']}/close-check", headers=admin).json()["blockers"]
    assert any("on the way" in b for b in blockers)
    got = {"id": uid(), "kind": "receipt", "slip_no": "GRN-VIC-A00001", "occurred_at": at(1), "litres_ml": 470_000,
           "purchase_id": send["id"], "reference": "TRF-KDW-A00001"}
    r = client.post("/api/v1/tablet/sync", headers=tab2, json={"cursor": 0, "movements": [got]}).json()
    assert r["accepted"] == [got["id"]] and r["store"]["stock_ml"] == 470_000
    loss = _alerts(client, admin, "transit_loss")
    assert len(loss) == 1 and "30 L" in loss[0]["title"] and "Sent 500" in loss[0]["detail"]
    detail = client.get(f"/api/v1/admin/movements/{send['id']}", headers=admin).json()
    assert detail["delivery"]["slip_no"] == "GRN-VIC-A00001" and detail["movement"]["dest_store_code"] == "VIC-FUEL1"
    # The main store cannot receive its own transfer, and it cannot be received twice.
    again = dict(got, id=uid(), slip_no="GRN-VIC-A00002")
    assert "already received" in client.post("/api/v1/tablet/sync", headers=tab2, json={"cursor": 0, "movements": [again]}).json()["rejected"][0]["reason"]


# ---------------------------------------------------------------- barrel register

def test_barrel_register_status_and_loss_approval(client, setup, admin):
    store_id = setup["store"]["id"]
    made = client.post("/api/v1/admin/barrels", headers=admin, json={"store_id": store_id, "count": 2}).json()
    assert [b["code"] for b in made] == ["AF-B-000001", "AF-B-000002"] and made[0]["status"] == "at_station"
    pdf = client.post("/api/v1/admin/barrels/labels.pdf", headers=admin, json={"barrel_ids": [b["id"] for b in made]})
    assert pdf.content.startswith(b"%PDF")
    first = sync(client, setup)
    assert {b["code"] for b in first["barrels"]} == {"AF-B-000001", "AF-B-000002"}
    assert first["store"]["barrel_mode"] == "tracked"
    b1, b2 = made
    ev = lambda barrel, status, **kw: {"id": uid(), "barrel_id": barrel["id"], "status": status, "occurred_at": at(1),
                                       "recorded_by": setup["keeper"]["id"], **kw}
    out = sync(client, setup, barrel_events=[ev(b1, "at_site", site_code="VIC01"), ev(b2, "lost")])
    assert len(out["accepted"]) == 1 and "reason" in out["rejected"][0]["reason"]
    lost = ev(b2, "lost", note="Not found after unloading at Victoria")
    sync(client, setup, barrel_events=[lost])
    detail = client.get(f"/api/v1/admin/barrels/{b2['id']}", headers=admin).json()
    assert detail["barrel"]["status"] == "at_station" and detail["events"][0]["state"] == "pending"
    assert len(_alerts(client, admin, "barrel_lost")) == 1
    before = stock(client, admin)
    r = client.post(f"/api/v1/admin/barrel-events/{lost['id']}/approve", headers=admin, json={"note": "Written off"})
    assert r.json()["status"] == "lost" and stock(client, admin) == before  # packaging only, fuel unchanged
    assert _alerts(client, admin, "barrel_lost") == []
    listed = {b["code"]: b for b in client.get(f"/api/v1/admin/barrels?store_id={store_id}", headers=admin).json()}
    assert listed["AF-B-000001"]["status"] == "at_site" and listed["AF-B-000001"]["site_code"] == "VIC01"
    assert "already lost" in sync(client, setup, barrel_events=[ev(b2, "empty")])["rejected"][0]["reason"]


# ---------------------------------------------------------------- evidence history

def test_photo_added_later_keeps_the_original(client, setup, admin):
    entry = outside(setup, 48, "88231", no_photo_reason="Tablet camera not working")
    sync(client, setup, movements=[entry])
    assert len(_alerts(client, admin, "no_photo")) == 1
    ask = client.post(f"/api/v1/admin/movements/{entry['id']}/evidence-requests", headers=admin, json={"note": "Send the receipt photo"})
    assert ask.status_code == 200
    seen = sync(client, setup)
    assert [r["status"] for r in seen["evidence_requests"]] == ["open"]
    ev = {"id": uid(), "movement_id": entry["id"], "note": "Receipt found", "read_litres_ml": 48_000, "read_reference": "88231",
          "photo_fingerprint": "0f0f0f0f0f0f0f0f", "occurred_at": at(0), "recorded_by": setup["keeper"]["id"]}
    out = sync(client, setup, evidence=[ev], cursor=seen["cursor"])
    assert out["accepted"] == [ev["id"]] and out["evidence_requests"][0]["status"] == "done"
    jpeg = b"\xff\xd8\xff\xe0" + b"later" * 50
    assert client.put(f"/api/v1/tablet/evidence/{ev['id']}/photo", headers=setup["tablet"], content=jpeg).status_code == 200
    history = client.get(f"/api/v1/admin/movements/{entry['id']}/evidence", headers=admin).json()
    assert history["original"]["has_photo"] is False and history["original"]["no_photo_reason"]
    assert history["items"][0]["has_photo"] and history["items"][0]["recorded_by_name"] == "Sunil"
    assert client.get(f"/api/v1/admin/evidence/{ev['id']}/photo", headers=admin).content == jpeg
    # Reviewing closes the evidence alerts but never changes litres.
    r = client.post(f"/api/v1/admin/movements/{entry['id']}/evidence-reviewed", headers=admin, json={"note": "Photo matches"})
    assert r.status_code == 200 and _alerts(client, admin, "no_photo") == []
    detail = client.get(f"/api/v1/admin/movements/{entry['id']}", headers=admin).json()["movement"]
    assert detail["litres_ml"] == 48_000 and detail["evidence_reviewed_at"]
    # The same photo file on another entry is flagged.
    other = outside(setup, 20, "99001")
    sync(client, setup, movements=[other])
    client.put(f"/api/v1/tablet/movements/{other['id']}/photo", headers=setup["tablet"], content=jpeg)
    assert any("99001" in a["detail"] or other["slip_no"] in a["title"] for a in _alerts(client, admin, "photo_reused"))


# ---------------------------------------------------------------- reports

def test_reports_by_ownership_supplier_work_site_and_efficiency(client, setup, admin):
    day = date.today() - timedelta(days=1)
    fills = [issue(setup, 50, hours_ago=30 - i * 7, reading=str(10_000 + i * 200), work_site_code="VIC01") for i in range(4)]
    fills.append(issue(setup, 80, asset="digger", hours_ago=2, reading="1500"))
    sync(client, setup, movements=fills)
    q = f"start={(day - timedelta(days=2)).isoformat()}&end={date.today().isoformat()}"
    own = {i["key"]: i for i in client.get(f"/api/v1/admin/reports/consumption?{q}&group=ownership", headers=admin).json()["items"]}
    assert own["company"]["from_stores_ml"] == 200_000 and own["rented"]["from_stores_ml"] == 80_000
    sup = client.get(f"/api/v1/admin/reports/consumption?{q}&group=supplier", headers=admin).json()["items"]
    assert sup[0]["label"] == "Hire Co"
    work = {i["key"]: i for i in client.get(f"/api/v1/admin/reports/consumption?{q}&group=work_site", headers=admin).json()["items"]}
    assert work["VIC01"]["from_stores_ml"] == 200_000 and work["(not given)"]["from_stores_ml"] == 80_000
    eff = {i["plate"]: i for i in client.get(f"/api/v1/admin/reports/efficiency?{q}", headers=admin).json()["items"]}
    lorry = eff["LN-3374"]
    assert lorry["status"] == "ok" and lorry["value"] == 4.0  # 600 km on the 150 L after the first reading
    assert eff[next(p for p in eff if p != "LN-3374")]["status"] == "insufficient"


# ---------------------------------------------------------------- station statement

def test_station_statement_matches_receipts(client, setup, admin):
    a = outside(setup, 48, "88231")
    b = outside(setup, 30, "88240")
    c = outside(setup, 25, "88250")  # recorded, but the station did not bill it
    sync(client, setup, movements=[a, b, c])
    day = (date.today() - timedelta(days=1)).strftime("%d/%m/%Y")
    csv_text = ("Ceypetco Kadawatha statement\n"
                "Date,Bill No,Vehicle No,Qty (L),Amount\n"
                f"{day},88231,LN-3374,48.00,\"17,280.00\"\n"
                f"{day},88240,LN-3374,35.00,12600\n"
                f"{day},88299,WP-1234,60,21600\n")
    start = (date.today() - timedelta(days=2)).isoformat()
    r = client.post(f"/api/v1/admin/stations/{setup['station']['id']}/statement?start={start}&end={date.today().isoformat()}",
                    headers=admin, files={"file": ("statement.csv", csv_text.encode(), "text/csv")})
    assert r.status_code == 200, r.text
    out = r.json()
    assert out["lines"] == 3 and len(out["matched"]) == 2
    assert [m["difference_ml"] for m in out["matched"]] == [0, 5000]
    assert out["not_recorded"][0]["receipt"] == "88299" and out["not_on_statement"][0]["reference"] == "88250"
    assert len(_alerts(client, admin, "statement_unrecorded")) == 1 and len(_alerts(client, admin, "statement_mismatch")) == 1


# ---------------------------------------------------------------- SMS / WhatsApp

class FakeTexts:
    def __init__(self):
        self.sent = []

    def send(self, to, text):
        self.sent.append((to, text))


def test_alert_texts_go_once_to_admins_who_asked(client, setup, admin, monkeypatch):
    from assetfuel import texts
    me = client.get("/api/v1/auth/me", headers=admin).json()
    assert client.patch(f"/api/v1/admin/users/{me['id']}", headers=admin, json={"phone": "+94 77 123 4567"}).status_code == 200
    assert client.patch(f"/api/v1/admin/users/{me['id']}", headers=admin, json={"phone": "call me"}).status_code == 422
    sync(client, setup, movements=[issue(setup, 350)])  # more than the 300 L tank: high alert
    fake = FakeTexts()
    with session() as db:
        assert texts.send_alert_texts(db, fake) == 0  # nobody asked for texts yet
    client.patch(f"/api/v1/admin/users/{me['id']}", headers=admin, json={"notify_text": True})
    sync(client, setup, movements=[issue(setup, 340, hours_ago=1, asset="digger"), issue(setup, 900, asset="digger")])
    with session() as db:
        assert texts.send_alert_texts(db, fake) == 1
        assert texts.send_alert_texts(db, fake) == 0  # each alert is texted once
    assert fake.sent[0][0] == "+94771234567" and fake.sent[0][1].startswith("Asset Fuel alert:")
    with session() as db:
        assert texts.provider() is None  # switched off until a provider is set


# ---------------------------------------------------------------- station logins, fuel cards, tank sensors

def test_fuel_card_names_the_vehicle_on_a_station_statement(client, setup, admin):
    client.patch(f"/api/v1/admin/assets/{setup['lorry']['id']}", headers=admin, json={"fuel_card_no": "7001-2233"})
    other = client.patch(f"/api/v1/admin/assets/{setup['digger']['id']}", headers=admin, json={"fuel_card_no": "70012233"})
    assert other.status_code == 400  # one card, one vehicle
    assert [a["plate"] for a in client.get("/api/v1/admin/assets?q=70012233", headers=admin).json()] == ["LN-3374"]
    day = (date.today() - timedelta(days=1)).strftime("%d/%m/%Y")
    csv_text = "Date,Bill No,Card No,Qty (L)\n" + f"{day},77001,7001 2233,40\n"
    start = (date.today() - timedelta(days=2)).isoformat()
    r = client.post(f"/api/v1/admin/stations/{setup['station']['id']}/statement?start={start}&end={date.today().isoformat()}",
                    headers=admin, files={"file": ("statement.csv", csv_text.encode(), "text/csv")})
    assert r.json()["not_recorded"][0]["plate"] == "LN-3374"  # billed on the lorry's card, no slip in the app
    assert "LN-3374" in _alerts(client, admin, "statement_unrecorded")[0]["detail"]


def test_tank_sensor_drop_and_stock_gap(client, setup, admin):
    from datetime import datetime, timezone
    from assetfuel import alerts as rules
    store_id = setup["store"]["id"]
    assert client.post("/api/v1/sensor/readings", json={"level_litres": 1}).status_code == 401
    key = client.post(f"/api/v1/admin/stores/{store_id}/sensor-key", headers=admin).json()["key"]
    sensor = {"Authorization": f"Bearer {key}"}
    sync(client, setup, movements=[issue(setup, 100, hours_ago=4)])  # stock 1,000 -> 900
    r = client.post("/api/v1/sensor/readings", headers=sensor, json={"readings": [
        {"level_litres": 1000, "occurred_at": at(5)},      # before the slip: matches
        {"level_litres": 900, "occurred_at": at(3.5)},     # the 100 L slip explains the drop
        {"level_litres": 700, "occurred_at": at(3)},       # 200 L gone, no slip
    ]})
    assert r.json()["saved"] == 3
    with session() as db:
        rules.run_periodic(db, datetime.now(timezone.utc))
        db.commit()
    drops = alerts(client, admin, "sensor_drop")
    assert len(drops) == 1 and drops[0]["severity"] == "high" and "200" in drops[0]["title"]
    assert alerts(client, admin, "sensor_stock")  # 700 L in the tank, 900 L recorded
    stores = client.get("/api/v1/admin/stores", headers=admin).json()
    assert stores[0]["has_sensor"] and stores[0]["last_sensor"]["level_ml"] == 700_000
    detail = client.get(f"/api/v1/admin/stores/{store_id}/sensor", headers=admin).json()
    assert detail["readings"][0]["recorded_ml"] == 900_000
    client.post(f"/api/v1/admin/stores/{store_id}/sensor-key", headers=admin)  # new key: the old one stops
    assert client.post("/api/v1/sensor/readings", headers=sensor, json={"level_litres": 1}).status_code == 401


def test_demo_data_loads_into_an_empty_database(tmp_path, monkeypatch):
    from assetfuel import demo
    from assetfuel.config import settings as cfg
    from assetfuel.main import create_app
    monkeypatch.setattr(cfg, "photo_dir", str(tmp_path / "photos"))
    app = create_app(f"sqlite:///{tmp_path / 'demo.sqlite3'}", run_jobs=False)
    result = demo.seed(app)
    assert len(result["tablet_code"]) == 8
    with session() as db:
        assert db.query(Movement).filter(Movement.kind == "issue").count() >= 20
    with pytest.raises(SystemExit):
        demo.seed(app)  # never over existing data
