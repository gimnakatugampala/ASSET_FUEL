# Pilot scope (approved 8 Dec 2026)

Goal: the storekeeper (SK) records every litre when it moves, the tablet prints the slip instead of a handwritten GIN or GRN, and admins see stock, asset history and suspicious entries within a minute. Business Central (BC) 2019 stays the accounting system; the office keeps posting there.

## In the pilot

### Storekeeper tablet (Android)
| Screen or flow | Figma reference |
| --- | --- |
| First launch: enrolment code, then PIN sign-in; store set automatically | D1, D2 |
| Home: stock, Give fuel, Add fuel, small links, pending-upload banner | 01, H1 |
| Give fuel: scan QR or type plate digits (unknown / inactive / damaged label states) | 02, 03, Q25 |
| Give fuel: choose Vehicle, Machine or Site (barrels sent to sites) | new |
| Enter litres with quick chips; optional odometer or hours | 04 |
| Check and confirm, Save and print (Bluetooth thermal), reprint keeps the number | 05, 06 |
| Add fuel: litres received (any amount, 200 L chip), PO or delivery note no., photo | 07, F11, I5 |
| Outside station fuel for a vehicle: asset, receipt photo, litres, receipt no. (typed) | 02b, 08, 09, 16 |
| Check stock with keypad | 13, 06c |
| Past slips, slip detail, reprint | 14, 15 |
| Vehicle or machine history | existing app |
| Ask admin to fix an entry | I1, I2 |

### Admin web app (phone and desktop, separate repository [ASSET_FUEL_WEB_ADMIN](https://github.com/gimnakatugampala/ASSET_FUEL_WEB_ADMIN))
Sign-in with individual accounts (Admin, Office). Live dashboard, Alerts, asset history, movement detail with photo, stock count approval, correction approval, ERP status (Posted, Waiting, Missing in app), Setup (locations, stores, storekeepers and PINs, tablet enrolment codes, vehicles, machines, stations), Excel import, QR label PDF sheets, Excel export, alert thresholds.

### Server (`server/`)
FastAPI + SQLAlchemy (SQLite for the pilot, PostgreSQL later), accounts and roles, tablet enrolment and sync, photo storage, alert rules, BC read job, email alerts and daily digest.

### Business Central (read only)
Location List and Item Ledger Entries for diesel item 800052 via OData V4. Slip number typed in External Document No. gives automatic Posted status; GINs in BC with no slip raise an alert.

## Later
Expected deliveries from BC purchase orders (F6, F7). Site stores with their own tablet and "on the way" stock (F5, F8–F10, H13). Outside purchase into barrels (F1–F4). Reports by site, ownership and rental supplier; efficiency where readings exist. SMS or WhatsApp alerts. Draft GIN and GRN lines written into BC. Receipt OCR.

## Out
Individual barrel QR register and barrel status (H5–H10, H14). Evidence versioning, rereads, image fingerprints (I6, I10, I12, I13, I19). Station logins, fuel cards, tank sensors, transfers between main stores, native iOS app, location deactivation rules (D9, D10).
