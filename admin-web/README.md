# Asset Fuel admin web app

A phone-first web app for admins and the office. It has four tabs, **Live**, **Alerts**, **ERP** and **Setup**, and follows Figma group C (Admin phone), group F (Setup · QR labels) and the Pilot frames. It is a separate project from the server and talks to the server only through `/api/v1`.

## Run it on a PC

```powershell
cd admin-web
npm install
npm run dev          # http://localhost:5173, API calls go to the server on http://localhost:8080
```

Start the server first (see `server/README.md`). When the server runs on another machine, create `.env.local` with:

```
VITE_API_BASE=https://fuel.yourcompany.lk
```

Add this web app's address to the server's `ASSET_FUEL_CORS_ORIGINS`.

## Build for production

```powershell
npm run build        # type check and build into dist/
```

`dist/` is static files. You can serve it in either of two ways:

- From the same HTTPS address as the server. Send `/api` to the server and everything else to `dist/index.html`. With this option no CORS setting is needed.
- From any static host, with `VITE_API_BASE` set at build time.

On phones, "Add to Home screen" installs it like an app.

## What each role sees

- **Admin**: everything, including approvals, setup, alert rules and QR labels.
- **Office**: everything as read-only. Office accounts can also link BC document numbers to slips and export to Excel.

## Screens

| Tab | Screens |
|---|---|
| Live | Today's litres and stock, review banner, latest entries. Entry detail with the receipt photo. Vehicle or machine history |
| Alerts | Needs review and Done. Stock count approval or recount. Correction or receipt difference. Close an alert with a note |
| ERP | BC link status, Read BC now, Awaiting, Posted, and In BC but not in app. Link a BC document number. Link a BC entry to a slip. Excel export |
| Setup | Vehicles and machines (filters, on/off, add, edit). Excel import. QR label sheets. Stores and tablet setup codes. People and PINs. Outside stations. Locations. Reports. Alert rules. Your account |
