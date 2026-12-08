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

## Business Central 2019: the one-time setup (read only)

The server only reads from BC. It never posts or changes anything there.

1. In BC, open **Web Services** and add two rows. Tick **Published** on both.
   - Object type Page, object ID **15** (Location List), service name **AF_Locations**.
   - Object type Page, object ID **38** (Item Ledger Entries), service name **AF_ItemLedger**.
2. Create a BC user with read permission only, for example `ASSETFUEL`. On its user card, generate a **Web Service Access Key**. That key is the `BC_PASSWORD`.
3. Copy the **OData V4 URL** shown for AF_Locations, and remove `/AF_Locations` from the end. That is `BC_ODATA_BASE`.
4. Test it: `python -m assetfuel.cli bc-sync`. It prints how many locations and diesel entries it read.
5. Office rule: when posting a GIN or GRN in BC, **type the tablet slip number (for example `GIN-KDW1-A00042`) in External Document No.**. The server then marks that slip **Posted in BC** on its own.

How matching works:

- **Slip number match.** BC External Document No. (or Document No.) equals a slip number, so the slip is Posted. If the litres or the location differ, a *BC entry differs from slip* alert is raised.
- **Probable match.** There is no slip number, but exactly one waiting slip has the same store location, day and litres. It is marked Posted (probable), which the admin app shows.
- **Missing in app.** A BC issue at a store location has no slip after 24 hours. A **high** alert is raised: fuel may have been issued without the tablet.
- **Not posted.** A slip still waits after 10 days. A medium alert asks the office to post it.

## Moving data from the old server

```powershell
python -m assetfuel.cli import-legacy C:\path\to\old\asset-fuel.sqlite3
```

The import is safe to run twice. Old storages become stores, and old asset names become vehicles or machines. Plates starting with PC, EX, JCB, CAT or GEN become machines. Check them in the admin app afterwards. The old tablets must be set up again with an enrolment code, because the new sync API is different.

## Roles

- **admin** can do everything: approve counts and corrections, change setup, resolve alerts, change thresholds and print labels.
- **office** can see everything, mark slips as posted in BC, link BC entries and export to Excel.
- **storekeeper** has no password. They sign in on the store tablet with a 4 to 6 digit PIN.
