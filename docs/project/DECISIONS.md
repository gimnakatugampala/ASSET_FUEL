# Decisions

Newest first. "User" is the project owner (GIMNA).

| Date | Decision | By |
| --- | --- | --- |
| 2026-12-09 | The admin web app lives in its own repository, gimnakatugampala/ASSET_FUEL_WEB_ADMIN (moved with history). The backend stays the same: the FastAPI server in this repository, used by the tablets and the admin app | User |
| 2026-12-09 | Barrels (Figma H): each store chooses disposable, litres only, or QR tracked. Tracked barrels get codes AF-B-000001 and A4 QR labels from the admin app. The storekeeper scans a barrel and sets where it is (at the station, on the way, at a site, in use, empty). "Lost" needs a reason and waits for admin approval. Barrel status never changes fuel stock; fuel losses go through counts or corrections | Claude |
| 2026-12-09 | Transfers between stores (TRF slips): fuel leaves the sending store's stock at once and enters the receiving store's stock only when its tablet records Add fuel against the transfer. A shortfall raises "Loss in transit"; not received within the transit hours raises "Purchase not received". BC status starts as waiting, for the office to post a transfer | Claude |
| 2026-12-09 | Count overdue: each store should be counted every 7 days (setting). The alert closes itself when a count arrives. A Register health page lists counts due, missing opening stock, tanks over capacity, quiet tablets and storekeepers, missing PINs and unlabelled vehicles | Claude |
| 2026-12-09 | A store cannot be closed while it holds fuel, has storekeepers or tablets on it, has slips waiting for BC (when the BC link is on), open counts or corrections, or deliveries on the way. A location cannot be switched off while it has open stores. The admin app lists everything to clear | Claude |
| 2026-12-09 | Build everything left in the scope and Figma (barrel register, evidence history, transfers, count overdue, register health, deactivation guard, reports and efficiency, station statement check, BC purchase orders read, BC draft GIN/GRN, SMS/WhatsApp). The BC items and SMS stay switched off until IT or a provider account is ready. No iOS app | User ("we need them all") |
| 2026-12-09 | Tablets are Samsung Galaxy Tab A (2019): Android 9, can update to 10 or 11, limited memory. minSdk 26 stays | User |
| 2026-12-09 | Tanks: a location can have several stores (tanks), e.g. KDW-FUEL1 and KDW-FUEL2. A tablet enrolled at any of them gives, adds and counts fuel for every active tank at that location; tablet letters are unique across the location | User chose "Yes, with pump meter check"; details by Claude |
| 2026-12-09 | The tablet keeps a current tank. With more than one tank, Home, Give fuel, Add fuel and Check stock show tank buttons with their stock and a "Scan the tank QR label" button; scanning a tank label on the Give fuel scanner also switches tank. Confirm and the slip show the tank. One tap or scan instead of a question on every issue | Claude |
| 2026-12-09 | Tank QR labels read TANK:<store code> and print from Setup › Stores. Each tank has its own slip number series on a tablet (GIN-<tank>-A00001); the tablet's first tank keeps its existing series | Claude |
| 2026-12-09 | Pump meter is a per-tank switch. The storekeeper enters the meter litre total at the start and end of the day (Home reminds them; end of day after 4 pm). The server compares litres pumped between two readings with issue slips from that tank and raises "Pump meter differs from slips" past a tolerance (setting, default 5 L; high when the pump gave more than the slips). A reading lower than the last raises the same alert | Claude |
| 2026-12-08 | Station receipts and delivery notes are read on the tablet with Google ML Kit text recognition (bundled model, works offline). It fills litres, receipt number, amount, date, plate and station; the storekeeper checks every value. What the camera read is kept beside what was saved; a changed value raises an alert (high when litres went up) | User asked ("receipt scan ... all the important parts"); details by Claude |
| 2026-12-08 | A receipt photo is required for outside fills and purchases, and for deliveries that are not an expected purchase. With no photo, a reason is required and the entry raises a "typed in, no photo" alert | Claude |
| 2026-12-08 | Each receipt photo gets a 64-bit image fingerprint. The tablet refuses a photo that matches one it already has; the server raises "photo already used" across all tablets (and for an identical file) | Claude |
| 2026-12-08 | Brought back from Figma G: fuel bought at a station into barrels is a purchase (TR-...) in transit to a chosen store, with no stock change. That store's Add fuel lists it as an expected delivery; the received litres go into stock and any shortfall raises a "loss in transit" alert, which the admin closes to approve the write-off. Purchases not received in 24 h (setting) raise an alert | Claude, on the user's "all the important part" |
| 2026-12-08 | Still left out of the pilot: the reusable barrel register with QR per barrel (Figma H; barrels stay counted in litres) and evidence versioning with re-reads and supporting photos (Figma I; corrections already keep the original) | Claude |
| 2026-12-08 | Slips are signed on the tablet before saving, like the paper Goods Issued Note: the driver (or whoever collects or delivers) and the storekeeper must sign; a supervisor can sign too. Names are optional and offered as tap-to-pick from earlier slips. Signatures are kept as PNG with the slip, never changed, shown in the admin app and printed on the slip | User asked; details by Claude |
| 2026-12-08 | The printed slip follows the paper GIN layout: company header, No., Date, Project, Item/Unit/Qty, Remarks (vehicle and meter), Requested by / Issued by / Certified by, issued date and time, location, purpose. The header text is an admin setting | Claude |
| 2026-12-08 | Tablet app rebuilt fully in Kotlin and Jetpack Compose; the old Java screens, ledger and sync were removed because the new server owns the ledger and the tablet only keeps an offline copy and an upload queue | Claude |
| 2026-12-08 | Tablet needs Android 8.0 or newer (minSdk 26) and an HTTPS server address | Claude |
| 2026-12-08 | Tablet text is English for the pilot; Sinhala is added once the wording is agreed (open question 4) | Claude |
| 2026-12-08 | Slips print on a paired Bluetooth thermal printer (80 or 58 mm, ESC/POS); if none is set, Android printing is used | Claude |
| 2026-12-08 | Admin web app: React + Vite + TypeScript with plain CSS in the Figma colours, no UI library; installable from the phone browser | Claude |
| 2026-12-08 | Plates are shown as typed (LN-3374) but matched on letters and digits only, so spacing and hyphens never create a second vehicle | Claude |
| 2026-12-08 | Keep building without check-ins; Claude makes reasonable calls and records them here | User |
| 2026-12-08 | Roles: admin approves, changes setup and resolves alerts; office views, links BC documents and exports; storekeepers use a PIN only | Claude |
| 2026-12-08 | Store tablets sign in with a one-time 8-character enrolment code (valid 24 h); each tablet gets a letter (A, B, ...) that goes in its slip numbers, so offline tablets never clash | Claude |
| 2026-12-08 | Storekeeper PINs are checked on the tablet, so sign-in works offline. The PIN is stored as a PBKDF2 hash (60,000 rounds). A PIN only stops one SK signing in as another; it is not strong security | Claude |
| 2026-12-08 | Litres are stored as whole millilitres so totals add up exactly | Claude |
| 2026-12-08 | Saved slips are never edited. Approved corrections and approved stock counts add an adjustment entry (ADJ-......) linked to the original | Claude |
| 2026-12-08 | A stock count adjustment brings the store to the counted litres as at the count time, so entries saved after the count are not lost | Claude |
| 2026-12-08 | Opening stock can be dated (e.g. the day the paper ledger balance was taken) | Claude |
| 2026-12-08 | Outside station fuel needs the station receipt number. A repeated receipt number is saved but flagged (high alert), not refused, because the SK may be right | Claude |
| 2026-12-08 | Receipt photos are kept as the first upload; a retry never replaces them | Claude |
| 2026-12-08 | BC: read pages 15 and 38 only. Match on slip number in External Document No., then Document No., then one unambiguous "probable" match (same store location, day, litres). BC issues with no slip raise a high alert after 24 h. Slips unposted after 10 days raise a medium alert. Nothing before BC_GO_LIVE alerts | Claude |
| 2026-12-08 | The old server's sync API is not kept; old data moves with `python -m assetfuel.cli import-legacy` and tablets are enrolled again | Claude |
| 2026-12-08 | Alert thresholds are admin settings with defaults (vehicle 400 L, machine 600 L when no tank size, refuel within 6 h, two places within 2 h, count gap 2% or 20 L, unposted 10 days, typed > 30% of 5+ issues, odd hours 22:00 to 05:00) | Claude |
| 2026-12-08 | Keep project context and progress in `docs/project/` inside the repo | User |
| 2026-12-08 | Approved the trimmed pilot scope in SCOPE.md (G, H, I Figma groups and OCR out of the pilot) | User |
| 2026-12-08 | New server replaces the legacy Python stdlib server; legacy code kept in `server/legacy/` for data import | Claude, within approved scope |
| 2026-12-08 | Tablet screens to be rebuilt in Jetpack Compose, keeping the Java ledger logic where it fits | Claude, within approved scope |
| 2026-12-08 | BC integration is read-only first; drafts into BC are optional and later | User (scope approval) |
| Before 2026-12-08 | SK uses a native Android tablet app; admin uses a separate web app | User |
| Before 2026-12-08 | Printed slip replaces handwriting (needs HOD/Finance confirmation) | User |
| Before 2026-12-08 | QR labels encode a fixed system ID (AF-V-000123 / AF-M-000045), not the plate | User |
| Before 2026-12-08 | Odometer and machine hours are optional | User |
| Before 2026-12-08 | Fuel issued is reported as "fuel issued", not consumption, unless readings support efficiency | User |
