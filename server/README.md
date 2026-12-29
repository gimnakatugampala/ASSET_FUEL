# Asset Fuel server

The server keeps the fuel ledger for every store. The tablets send their slips to it, and the admin web app reads from it. It also reads posted diesel entries from Business Central 2019 and raises alerts.

- `assetfuel/` holds the new server (FastAPI and SQLAlchemy).
- `legacy/` holds the old single-file server. It is kept only so its data can be imported.
- `tests/` holds the tests. Run them with `python -m pytest tests`.

## Run it on a PC (pilot)

```powershell
cd server
python -m venv .venv
.venv\Scripts\activate
pip install -r requirements-dev.txt
python -m pytest tests                     # 35 tests, about 15 seconds

$env:ASSET_FUEL_SECRET_KEY = "<a long random value, keep it private>"
$env:ASSET_FUEL_CORS_ORIGINS = "http://localhost:5173"   # the admin web app in development
python -m assetfuel.cli create-admin --username admin --name "Your name" --email you@company.lk
uvicorn assetfuel.main:create_app --factory --host 0.0.0.0 --port 8080
```

- To check it is running, open `http://localhost:8080/api/v1/health`.
- The API pages are at `http://localhost:8080/docs`.
- The tablets and the admin app must reach the server over **HTTPS** whenever it is off the office network. Put it behind IIS, nginx or Caddy with a certificate.

## Settings (environment variables)

| Variable | Default | What it does |
|---|---|---|
| `ASSET_FUEL_DATABASE_URL` | `sqlite:///asset-fuel.sqlite3` | Use `postgresql+psycopg://user:pass@host/assetfuel` for production |
| `ASSET_FUEL_SECRET_KEY` | random at each start | Signs admin sign-ins. **Set it.** Without it, everyone is signed out on every restart |
| `ASSET_FUEL_PHOTO_DIR` | `photos` | Where receipt photos are kept. Back this folder up |
| `ASSET_FUEL_TIMEZONE` | `Asia/Colombo` | Used for days, odd hours and reports |
| `ASSET_FUEL_CORS_ORIGINS` | none | The admin web app's address, comma separated |
| `ASSET_FUEL_RUN_JOBS` | `1` | Runs the background jobs: BC read, time-based alerts and emails |
| `BC_ODATA_BASE` | none (BC link off) | For example `https://bcserver:7048/BC140/ODataV4/Company('Asset%20Engineering')` |
| `BC_AUTH` | `basic` | `basic` (web service access key) or `ntlm` (Windows sign-in) |
| `BC_USERNAME`, `BC_PASSWORD` | | A read-only BC user and its web service access key |
| `BC_ITEM_NO` | `800052` | The diesel item |
| `BC_LOCATIONS_SERVICE`, `BC_LEDGER_SERVICE` | `AF_Locations`, `AF_ItemLedger` | The web service names published in BC |
| `BC_GO_LIVE` | none | For example `2027-01-05`. Earlier BC entries and slips never raise alerts |
| `BC_SYNC_MINUTES` | `15` | How often BC is read |
| `BC_CA_BUNDLE` | none | The path to the company certificate, if BC uses a self-signed one |
| `BC_FIELDS` | none | JSON that renames fields when the published pages use other names, e.g. `{"external_document_no":"External_Document_No"}` |
| `SMTP_HOST`, `SMTP_PORT`, `SMTP_USERNAME`, `SMTP_PASSWORD`, `SMTP_SENDER` | email off | Sends high alerts at once and a daily summary to admins |
| `ASSET_FUEL_DIGEST_HOUR` | `18` | The hour the daily summary is sent |
| `BC_PURCHASE_LINES_SERVICE` | none (off) | Service name of page 518 Purchase Lines, e.g. `AF_PurchaseLines`. Open diesel POs then show on the tablet under Add fuel |
| `BC_DRAFT_SERVICE` | none (off) | Service name of page 40 Item Journal, e.g. `AF_ItemJournal`. **The only write to BC.** Turn on only after IT agrees |
| `BC_DRAFT_TEMPLATE`, `BC_DRAFT_BATCH` | `ITEM`, `ASSETFUEL` | The journal template and batch the draft lines go into |
| `BC_DRAFT_KINDS` | `issue,receipt` | Which slips become draft lines. Receipts against a PO are never drafted: the office receives the PO |
| `BC_DRAFT_ISSUE_TYPE`, `BC_DRAFT_RECEIPT_TYPE` | `Negative Adjmt.`, `Positive Adjmt.` | Entry types of the draft lines |
| `BC_DRAFT_EXTRA` | none | JSON of extra journal fields, e.g. `{"Shortcut_Dimension_2_Code": "asset"}` (`asset`, `site`, `work_site` or a fixed value) |
| `TEXT_PROVIDER` | none (texts off) | `webhook` (any SMS gateway, JSON `{"to","text","channel"}` to `TEXT_WEBHOOK_URL` with `TEXT_WEBHOOK_TOKEN`) or `twilio` (`TWILIO_ACCOUNT_SID`, `TWILIO_AUTH_TOKEN`, `TWILIO_FROM`) |
| `TEXT_CHANNEL` | `sms` | `sms` or `whatsapp`. Admins add their mobile number and switch on "Text me high alerts" in the admin app |

## Business Central 2019 (Dynamics): the one-time setup

An admin sets the link up in the admin web app: **Setup, Dynamics**. The page takes the server link, user name, password and company, has a **Test connection** button (it only reads) and switches for purchase orders and draft entries. The `BC_*` variables above still work, but a link saved on the page is used instead of them.

What the BC administrator does first:

1. In BC, open **Web Services** and add these rows. Tick **Published** on each.

   | Object type | Object ID | Service name | Used for |
   |---|---|---|---|
   | Page | 15 (Location List) | `AF_Locations` | Store and site codes |
   | Page | 38 (Item Ledger Entries) | `AF_ItemLedger` | Seeing what is posted |
   | Page | 518 (Purchase Lines) | `AF_PurchaseLines` | Open diesel orders (optional) |
   | Page | 40 (Item Journal) | `AF_ItemJournal` | Draft GIN/GRN lines (optional) |

2. Create a BC user, for example `ASSETFUEL`, that may read those pages and, for draft entries, insert item journal lines. **No posting permission.**
   - Server uses *NavUserPassword*: generate a **Web Service Access Key** on the user card and use it as the password. Choose **Dynamics user** on the page.
   - Server uses *Windows*: a Windows account. Choose **Windows user** on the page. The BC server must accept NTLM for web services (`ServicesUseNTLMAuthentication`, or Negotiate falling back to NTLM). Kerberos-only servers are not supported.
3. For draft entries, create an item journal batch: template **ITEM**, batch **ASSETFUEL**. Leave **No. Series** and **Posting No. Series** empty, so the slip number stays as the document number.
4. Let the Asset Fuel server reach the OData port (7048 by default), with SSL on. Over plain http the password can be read on the network.
5. Give the admin the **OData V4 URL** from the Web Services page. The whole URL can be pasted; the company and page name are picked out of it.

Start with a **test company**. When you change the company later, the page asks whether it is a different company. *Start fresh* removes the copied entries of the old company and puts the slips linked to them back to waiting. Slips and stock never change.

The password is stored encrypted with a key made from `ASSET_FUEL_SECRET_KEY`, and is never sent back to a browser. If that variable is not set, or changes, the password must be typed again. A saved password is only ever used for the server and user name it was typed for.

`python -m assetfuel.cli bc-sync` does one read from the command line. To try the page without a real BC, run `python tests/fake_bc.py`.

How matching works:

- **Slip number match.** BC Document No. (or External Document No., when page 38 shows it) equals a slip number, so the slip is Posted. BC holds 20 characters in Document No.; for a longer slip number its last 20 are used. If the litres or the location differ, a *BC entry differs from slip* alert is raised.
- **Probable match.** There is no slip number, but exactly one waiting slip has the same store location, day and litres. It is marked Posted (probable), which the admin app shows.
- **Missing in app.** A BC issue at a store location has no slip after 24 hours. A **high** alert is raised: fuel may have been issued without the tablet.
- **Not posted.** A slip still waits after 10 days. A medium alert asks the office to post it.

### Open purchase orders (read only, off until switched on)

Each BC read copies the open diesel PO lines (the diesel item, outstanding quantity above 0). A line shows on the tablet of the store whose BC location matches. The storekeeper taps it under Add fuel: the PO number and the litres still to come are filled in, so a short delivery is flagged. When BC no longer lists the line (received and posted), it closes here.

### Draft GIN/GRN lines (the only write to BC, off until switched on)

At each BC read, every new slip since the start date is added once as an unposted item journal line: Document No. = slip number, quantity (after approved corrections), location, posting date, description. The office opens the batch, checks the lines and posts them. Posting puts the slip number in the ledger, so the slip turns **Posted** on its own. A receipt against a PO is not drafted: the office receives the PO in BC.

This is tested against a pretend BC server only (`tests/fake_bc.py`). If the real one refuses because the Item Journal page opens a question window, the BC partner can publish a small page on the Item Journal Line table with the same fields instead; its service name goes on the Dynamics page under *Names used in Dynamics*.


## Outside filling stations and fuel cards

Filling stations are not the company's and have no login. When a driver fills a vehicle or machine, or buys fuel into barrels, at a station, the storekeeper photographs the station receipt on the tablet (Outside fuel, or Buy fuel into barrels); the tablet reads it and the photo is kept. Each month the admin can upload the station's statement (Setup › Outside stations) to check every billed line against those receipts.

Vehicles can carry a **fuel card number** (Setup › Vehicles). A statement with a card column then names the vehicle by its card.

## Tank level sensors

On a store's page an admin taps **Connect** under *Tank level sensor* and gets a key (shown once). The sensor, or a small gateway beside it, posts readings:

```
POST /api/v1/sensor/readings
Authorization: Bearer <key>
{"level_litres": 1234.5}
{"readings": [{"level_litres": 1234.5, "occurred_at": 1765000000000}]}
```

Two hours after each reading (so tablets have sent their slips), the server compares it:

- Level fell more than the slips explain by over `sensor_gap_litres` (30 L): **high** alert, fuel left with no slip.
- Level rose more than the receipts explain: medium alert, a delivery may be unrecorded.
- Latest level against recorded stock: medium alert once a day if they differ.

## Moving data from the old server

```powershell
python -m assetfuel.cli import-legacy C:\path\to\old\asset-fuel.sqlite3
```

The import is safe to run twice. Old storages become stores, and old asset names become vehicles or machines. Plates starting with PC, EX, JCB, CAT or GEN become machines. Check them in the admin app afterwards. The old tablets must be set up again with an enrolment code, because the new sync API is different.

## Roles

- **admin** can do everything: approve counts and corrections, change setup, resolve alerts, change thresholds and print labels.
- **office** can see everything, mark slips as posted in BC, link BC entries and export to Excel.
- **storekeeper** has no password. They sign in on the store tablet with a 4 to 6 digit PIN.

## Demo on one PC (to try the flows)

Needs Python 3.11+ and, for the admin app, Node 20+. Uses its own demo database; never point it at a live one.

```
cd server
python -m venv .venv && .venv\Scripts\activate            (Windows; on Linux: source .venv/bin/activate)
pip install -r requirements.txt
set ASSET_FUEL_DATABASE_URL=sqlite:///demo.sqlite3
python -m assetfuel.cli seed-demo                           (prints the sign-ins, PINs and a tablet setup code)

REM build the admin app once, from the ASSET_FUEL_WEB_ADMIN checkout:  npm ci && npm run build
set ASSET_FUEL_ADMIN_DIR=C:\path\to\ASSET_FUEL_WEB_ADMIN\dist
uvicorn assetfuel.main:create_app --factory --host 0.0.0.0 --port 8000
```

- Admin app: open `http://<PC address>:8000` on a phone or the PC.
- Tablet: a **debug** APK accepts `http://<PC address>:8000` (the Android emulator uses `http://10.0.2.2:8000`). Type the setup code, then sign in with a storekeeper PIN.
