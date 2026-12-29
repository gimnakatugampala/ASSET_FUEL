# Progress log

Newest first. Branch: `claude/project-thread-kg8j22` (tablet UI and Sinhala: `claude/project-thread-momb3q`).

## 2026-12-29
- Add fuel warns when the litres typed are more than the delivery note (or what was bought, sent or ordered). It shows in red beside the gold button and does not block saving. The office gets a new alert, "More than the delivery note".
- Nine alerts that showed a code such as `dip_short` in the admin app now have a readable name. A test fails if a new alert has none.
- Receipts with labels and values in separate columns are read by position: the text goes back into rows, also when the photo is a little crooked. Values under a heading (Qty, Rate, Amount) are read too. Still to be tuned with photos of real station receipts.
- APK version 2.4 (code 7).

## 2026-12-28
- Storekeeper app: the old look, made lighter (user's choice after seeing a step-by-step version). Shorter words, bigger buttons, less on each screen; see DECISIONS and the rules in DESIGN.
- The bottom bar says what is still needed while the gold button is grey.
- Fits an 8-inch tablet both ways up. A signature keeps every finger position on a slow tablet (before, the end of a stroke could be lost).
- New Sinhala words are listed in SINHALA_WORDING.md for checking.
- APK version 2.3 (code 6).

## 2026-12-09 (late night)
- Tablet app redesigned after the user's demo ("not user-friendly and not premium"): English and Sinhala, both orientations, every screen scrolls, a calmer premium look (see DECISIONS).
- Language: a සිංහල | English switch on the setup and sign-in screens and in Tablet settings. It changes at once, without a restart, and is kept per tablet. Every tablet text is a string resource (about 430 texts, values/ and values-si/). Words to check with storekeepers: docs/project/SINHALA_WORDING.md.
- Layout: one header (title and where you are), one fixed footer with the screen's buttons (Cancel left, gold main button right), content that scrolls with a fade when there is more below. Wide landscape shows two panes (for example the keypad beside the details); portrait stacks them in one scroll. Turning the tablet keeps what was typed and signed. Header and footer stay clear of the status bar, the navigation bar and the keyboard.
- Checked on a 10" tablet emulator (Pixel Tablet, 1280x800 dp, like the Tab A 10.1) in both orientations and in Sinhala: setup, sign-in, Home, Give fuel through to a saved slip, Add fuel, barrels purchase, barrels list and settings. Build passes; 20 unit tests pass. APK version 2.2 (code 5).

## 2026-12-09 (night)
- Tablet setup: a server address typed without http:// on the local network (192.168.x.x, 10.x, localhost) now uses http://, not https://. Before, the demo setup failed because the tablet spoke https to the plain-http PC server.

## 2026-12-09 (evening)
- Filling station logins removed (the stations are not the company's). Station receipts stay captured on the tablet.
- Barrel refills as one batch per trip with numbered seals, an arrival count, seal check and random dip checks (see DECISIONS).
- Demo: `seed-demo`, the server can serve the admin app, and the demo runs on the user's PC (AssetFuelDemo folder).

## 2026-12-09 (later)
- Evidence history: photos added later, photo requests from the admin, evidence review. Work site on Give fuel. Reports by type, ownership, rental supplier and work site, with km/L and L/h where readings support it. Station statement upload and check.
- Business Central: open purchase orders on the tablet's Add fuel, and draft GIN/GRN journal lines. Both are built and tested against a fake BC, and both stay off until the BC pages are published and IT agrees (see server/README.md).
- SMS/WhatsApp alert texts through a provider slot (webhook or Twilio), off until a provider is set.
- Fuel card numbers on vehicles, tank level sensor readings with drop and gap alerts. (Filling station logins were built, then removed: the stations are not the company's.)
- Tablet build on the PC passed with all of this (18 unit tests, APK about 54 MB); 56 server tests pass. Admin app changes are in ASSET_FUEL_WEB_ADMIN.

## 2026-12-09
- Admin web app moved, with its git history, to its own repository [ASSET_FUEL_WEB_ADMIN](https://github.com/gimnakatugampala/ASSET_FUEL_WEB_ADMIN) (asked by the user). `admin-web/` is removed here. The server stays in this repository and both the tablets and the admin app use it. Later admin changes go in the new repository.
- Tanks: one tablet serves every tank at its location, with tank buttons and tank QR labels, per-tank stock and slips. Pump meter readings at the start and end of the day, compared with the slips (new "Pump meter differs from slips" alert). Admin app: tank QR labels, pump meter switch, readings with pumped vs slips, litres given today per tank. 44 server tests pass.
- User asked to build everything left (see DECISIONS 2026-12-09). Order: count overdue and register health, deactivation guard, transfers between stores, barrel register, evidence history, reports and efficiency, station statement check, BC purchase orders (off), BC drafts (off), SMS/WhatsApp slot (off), station logins, fuel cards, tank sensors.

## 2026-12-08 (late night)
- Receipt scanning: the tablet reads station receipts and delivery notes (ML Kit, offline) and fills the form for checking. "Photo already used" and "typed in, no photo" checks. Fuel bought into barrels is tracked in transit to a store and received with any loss flagged.
- Server: 5 new alert rules (no photo, value changed by hand, photo reused, loss in transit, purchase not received). 41 tests pass. Admin app shows camera-read vs saved values, the text read, purchase and delivery links.

## 2026-12-08 (night)
- Tablet app built on the PC with no errors; 9 unit tests passed.
- Signatures added (asked by the user with a photo of paper GIN 15030): a signing step at the end of Give fuel, Add fuel and Outside fuel; the slip prints in the paper GIN layout with the signatures; the server keeps them (38 tests pass) and the admin app shows them on each entry. Excel export has "Driver / received by" and "Signed" columns.
- Tablet app rewritten in Kotlin + Jetpack Compose (`app/`): enrolment with a code, PIN sign-in that works offline, Give fuel (QR or search, litres keypad with quick amounts, confirm, saved and auto-print), Add fuel, Outside station fuel with receipt photo, Check stock, Past slips with upload status, Ask admin to fix, asset history, printer settings.
- Works offline: every entry goes to a local queue and uploads when the network is back; photos upload after the entry is accepted. Stock on screen is server stock plus entries not yet uploaded.
- Not compiled in the cloud (Android SDK downloads are blocked there). It is built and unit-tested on the PC.

## 2026-12-08 (evening)
- Admin web app built in `admin-web/` (React 19 + Vite + TypeScript, no UI library). It covers every admin screen in SCOPE.md: Live, Alerts (with count and correction reviews), ERP queue and linking, and Setup (vehicles, machines, import, QR labels, stores and tablet codes, people and PINs, stations, locations, reports and Excel export, alert rules, account). It type-checks, builds, and was checked against a demo server with Playwright (no console errors).
- Server: sign-in by work email or user name. Added count and correction detail endpoints. Plates keep their hyphen (LN-3374); "LN 3374" and "ln3374" are treated as the same plate. 36 tests pass.

## 2026-12-08 (afternoon)
- PR 1 merged into main by the user. The PC folder was updated to main (backup in `ASSET_FUEL_backup_20261208`, stash `pc-before-pull-20261208`; no local work lost).
- Server finished for the pilot (`server/assetfuel/`):
  - Admin and office sign-in; roles.
  - Tablet enrolment codes, two-way sync, receipt photos, asset history.
  - Admin API: dashboard, entries with search, entry detail, photo, ERP status and manual link, assets (add, edit, Excel/CSV import, template, history, QR label PDF), locations, stations, stores with dated opening stock, tablets, people and PINs, alerts, stock count approval or recount, correction approval or rejection, alert thresholds, consumption report, Excel export, audit log.
  - BC read link (pages 15 and 38) with slip, probable and manual matching.
  - Alert rules (18), background jobs, email alerts and daily summary.
  - CLI: create-admin, bc-sync, run-checks, import-legacy.
  - 35 tests pass (`python -m pytest tests`). Setup guide in `server/README.md`.

## 2026-12-08
- Scope approved (see SCOPE.md).
- Copied the newer code from the PC into the branch (commit "Bring in latest Asset Fuel code from the local PC copy").
- Moved the old server to `server/legacy/`.
- In progress: new server in `server/assetfuel/` (config, database, tables, security, ledger rules, alert rules done; API, BC read link, email, labels, Excel next).

## Next
1. Try it on a Galaxy Tab A (2019) with the server and a printer; tune receipt reading with real station receipts.
2. Pilot: install the server where it can reach BC, publish BC pages 15 and 38 (and 518 for POs), enrol the pilot tablet.
3. When IT agrees: publish page 40 and switch on draft GIN/GRN lines. When a text provider is chosen: set TEXT_PROVIDER.
