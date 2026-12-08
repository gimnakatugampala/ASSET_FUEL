# Progress log

Newest first. Branch: `claude/project-thread-kg8j22`.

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
1. Tablet: Compose screens, sync with the new server, thermal printing (needs a build on the PC).
2. Pilot: install the server where it can reach BC, publish BC pages 15 and 38, enrol the pilot tablet.
