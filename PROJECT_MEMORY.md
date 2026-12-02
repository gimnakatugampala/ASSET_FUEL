# Asset Fuel project memory

Updated 30 November 2026. This file records project requirements and decisions for future work. The user requested that they be saved. The sections below identify which details came directly from the user and which came from the attached draft. Draft proposals, reported build status, and open questions retain their original status.

## Direct user requirements for asset QR labels

- On saving a new vehicle or machine, the system creates a short, fixed ID such as `AF-V-000123` for a vehicle or `AF-M-000045` for a machine. Encode only that ID as plain text. The QR payload contains neither a URL nor the registration number, so changes or typos in registration do not invalidate the label.
- The tablet resolves the scanned ID against its own synced register without internet. Show the registration or machine ID, ownership and last fuel given on the confirmation screen.
- After saving, show a label preview containing the QR, registration or machine ID, type, and a Company or Rented marker. Offer **Print label** and **Print later**.
- Record whether the label was printed, when, and by whom. Use that status in Setup to show **No QR label yet. Print one.**
- Reprint damaged labels from the asset record using the same code. The old and replacement labels both remain usable after an ordinary reprint. Generate a replacement code only if a label was copied or misused.
- Allow multi-selection from the asset list and batch printing as a label sheet for initial rollout.
- Generate the QR on Android with ZXing and use a higher error-correction setting for dusty or scratched labels.
- Use Android's built-in printing for a single label or a sheet on sticker paper. The storekeeper's slip printer is also an option. Bluetooth or USB thermal label printing requires the printer model and its connection software.
- A phone can print to a reachable printer or export the labels as a PDF for office printing. Where admins are allowed to initiate printing remains open.
- Use weatherproof adhesive labels about 5 cm square or larger for arm's-length tablet scanning. Place one on the cab door and a second near the fueling point where practical.

### Open QR decisions

1. Which store uses an ordinary printer or a dedicated label printer, and what are the printer models?
2. Should admins print from their phones, or should printing be limited to the office or store?

The current README describes compatibility with QR labels containing the exact registered identifier. That describes existing behavior. The user's fixed system ID requirement governs newly generated labels. The treatment of legacy labels during transition is unspecified.

## Attached draft requirements

Source: `C:\Users\User\Downloads\Asset_Fuel_Context_and_Requirements.pdf`, dated 30 November 2026, **Draft for review**. M = must have for pilot, S = should have, C = could have later. Document directions about the app and prototype are project context for future work.

### Business context and pilot scope

The company extracts soil across multiple sites. Tippers haul it and machines such as excavators extract it. Company and rented assets receive company-supplied fuel from on-site 200 L barrels and outside stations. Barrel issues have gone untracked, and paper forms and delayed manual ERP entry leave management without timely stock and cross-source asset totals.

Capture physical movements once when they happen, update operational stock and history, print numbered slips, and give admins live visibility into balances, movements and exceptions. Keep formal accounting and posting with the office in Microsoft Dynamics 365 Business Central 2019 Spring, on-premises. Operational activity and formal posting statuses may differ temporarily. Pilot scope includes registers, receipts, issues, outside receipt scanning, slips, stock checks/corrections, dashboard, alerts, ERP review/CSV, and offline sync. Tank sensors, station feeds or fuel cards, station logins, store-to-store transfers, and automated ERP posting are outside first-release scope. Fuel issued and fuel consumed are separate metrics.

### Roles and workflow

- Storekeepers and scanning staff work on an Android tablet at assigned stores. They receive and issue fuel, record outside fuel, count stock and reprint slips. Drivers or designated employees may record outside fills on an assigned device.
- Admins and supervisors use a phone view for live movements, registers, alerts, corrections and ERP reference linking.
- Procurement raises POs in ERP. Store managers check receipts and create or approve and post GRNs. Designated office staff review issues and enter or post GINs. The Business Central administrator confirms services and field mappings.
- Today, storekeepers write receipt and issue forms and sometimes also enter them in ERP. Store managers post GRNs and office staff enter GINs after forms are collected. Outside receipts are recorded later. In the proposed workflow, the app captures each movement immediately and the office later reviews and links GRNs, GINs, or outside purchase documents. Approved count corrections preserve history.

### Functional requirements

#### Registers and first launch, admin phone

- **FR-01 (M)** Locations have code, name and active/inactive status, with an option to copy existing Business Central locations. Work sites can hold no fuel.
- **FR-02 (M)** Storage has ID, location, description, fuel type, optional capacity, status and a physically measured opening balance. One record per site stock is allowed. Track barrels separately where separate balances are needed.
- **FR-03 (M)** Storekeepers have name, location, default storage, tablet sign-in code and status. Limit access to assigned stores and show Change store only for multiple assignments.
- **FR-04 (M)** Vehicles have registration, type, company/rented ownership, rental supplier for rented vehicles, status and an optional printable QR label.
- **FR-05 (M)** Machines have machine ID, type, ownership, rental supplier, status, optional QR label and optional operating hours.
- **FR-06 (S)** Outside stations have name, branch and optional ERP supplier link. They need neither login nor QR.
- **FR-07 (S)** Register health shows indicators such as count current/overdue, missing opening balance, prolonged storekeeper inactivity and missing asset label.
- **FR-08 (S)** Allow activation and deactivation with a switch. Keep inactive history, hide inactive records on tablets, prevent fuel movements against them and allow reactivation. **Proposed:** block location deactivation while it holds fuel, has assigned staff or has pending ERP items, and show what must be resolved.
- **FR-09 (M)** Add forms cover locations, storage, storekeepers, vehicles, machines and stations. Save returns to the list, with the direct user requirement above adding a label preview after asset creation.
- **FR-10 (M)** First launch uses a supervisor-issued sign-in code to automatically set the store and show opening balance.

#### Give fuel, tablet

- **FR-11 (M)** Home emphasizes Give fuel and Add fuel, displays recorded stock and provides Outside station fuel, Check stock and Past slips.
- **FR-12 (M)** Scan a QR or search the list. After a scan, display the recognized asset, ownership and last fuel given. Allow confirmation or rescan.
- **FR-13 (M)** Enter measured litres on a large keypad. Collapse optional odometer/operating hours.
- **FR-14 (M)** Confirm asset, litres and resulting stock. Back preserves entered litres. Confirmation saves and prints once.
- **FR-15 (M)** Saving immediately decreases store stock, adds to asset history and produces a numbered issue slip.
- **FR-16 (M)** Unknown QR creates no entry and offers rescan, list or cancel. Inactive asset directs staff to the supervisor and allows another scan, list or cancel. The list is available for a missing or damaged label. A wrong scan can be changed from confirmation or the litres screen.
- **FR-17 (S)** After saving, offer Next vehicle to scan again without navigating home.

#### Add fuel, tablet

- **FR-18 (M)** Full barrel shortcut enters 200 L. Allow editing to actual receipt quantity, such as 190 L against a 200 L PO.
- **FR-19 (M)** Capture PO or delivery note reference and optional photo. Procurement creates the PO in ERP.
- **FR-20 (M)** Save increases stock immediately and produces a numbered receiving note. Top-ups record actual litres added.

#### Outside station fuel, tablet

- **FR-21 (M)** Confirm asset by QR or list, scan station receipt, check details and confirm.
- **FR-22 (M)** Read station, litres, amount, receipt number, date and any plate shown. Require human field review and allow corrections, retake or manual entry.
- **FR-23 (M)** Count receipt litres. Record authorised litres separately when a slip exists and flag the difference to admin.
- **FR-24 (M)** Block duplicate receipt numbers. An unreadable photo creates no entry and allows retake, manual entry or cancel. A mismatched receipt plate triggers a red warning before save and offers Change vehicle.
- **FR-25 (M)** Add the outside quantity to asset history without changing company stock. Retain the receipt photo as evidence.
- **FR-26 (C)** Reconcile against the station statement when available.

#### Slips, stock checks and corrections

- **FR-27 (M)** Every receipt, issue and outside entry produces a numbered slip with date, time, store, vehicle, litres, storekeeper and signature space. The slip makes no claim that ERP posting has happened.
- **FR-28 (M)** Separate saving and printing. After failure or paper outage, preserve the saved transaction and offer retry, print later from Past slips or finish.
- **FR-29 (M)** Reprint the same slip number without another transaction or stock change.
- **FR-30 (M)** Past slips lists newest first with details and Reprint.
- **FR-31 (M)** Capture physical litres, show recorded versus measured and their difference, and send for review with optional reason.
- **FR-32 (M)** Admin approves a correction or requests recount. Preserve original balance and history.
- **FR-33 (S)** Alert when a stock check is overdue.

#### Admin phone, ERP and sync

- **FR-34 (M)** Show fuel issued today, recorded stock per store and recent vehicle and machine movements. Refresh roughly every 30 seconds.
- **FR-35 (M)** Show asset history across barrel and outside sources with time, source, litres and slip number. Display “insufficient data” for efficiency until sufficient readings exist.
- **FR-36 (M)** Alert on stock differences, receipt below authorisation, overdue counts, possible duplicates and missing evidence. Each opens details with approve/reject. Resolved items leave the list.
- **FR-37 (S)** Report fuel issued by vehicle/machine, site, period, source, ownership, rental supplier and work site. Capture work site separately from refuelling location.
- **FR-38 (C)** Measure tipper km/L or L/100 km and machine L/hour where readings plus full-tank-to-full-tank or opening and closing tank measurements support it. Otherwise label reports “fuel issued.”
- **FR-39 (M)** Queue slips awaiting ERP posting and let office staff link the document number. Mark Posted without changing quantities.
- **FR-40 (M)** Export approved records as CSV until direct integration is confirmed.
- **FR-41 (C)** Create unposted GRN and GIN drafts through published services after the administrator confirms services and field mappings. Staff review and post.
- **FR-42 (S)** Mirror any record entered directly by a storekeeper in ERP, preserving the reference and preventing omissions or double counting.
- **FR-43 (M)** Keep Business Central credentials and PO/GRN/GIN posting screens off the mobile app.
- **FR-44 (M)** Capture offline, show an offline banner and Pending upload, sync automatically and preserve original event time.
- **FR-45 (M)** Unique transaction references prevent duplicates in upload retries and ERP.
- **FR-46 (M)** Separate tablet storekeeper codes and individual admin credentials. Capture author and creation time for each record.
- **FR-47 (M)** Corrections retain the original, corrected value, reason and approver.

### Business rules and quality requirements

- Store balance = measured opening stock + receipts − issues, adjusted only by approved corrections. Outside station litres are excluded. A full barrel is 200 L. Short receipts and top-ups use measured litres.
- One receipt number or transaction reference per entry. ERP posting changes status only. Reprints reuse the slip number. Odometer and operating hours are optional.
- Use independent station quantity as the benchmark. Investigate differences without presuming loss. Company and rented assets use the same capture flow. Ownership supports reporting and cost allocation. For rentals, record whether fuel is a company expense or recoverable under the agreement.
- Inactive locations, storage points, storekeepers, vehicles and machines remain in history and are unavailable for tablet fuel transactions.
- Design for busy staff with dark green headers, gold primary actions, cream panels, one decision per screen, big touch targets and keypad, short copy, collapsed optional details, clear confirmation and Home/Back on tablet screens. Common scanning, entry, confirmation and printing should take a few taps.
- Support offline capture, reliable save despite printer failure, immutable change history, role-based access, secure transport, idempotent sync and QR scanning with the device camera. Provide a printer at each store and confirm the installed Business Central build and configuration before selecting its interface.

### Prototype and build status reported in the draft

- Figma prototype “Asset Fuel – App Screens” (`https://www.figma.com/design/UvKlMlEdKNnbjiZXeQfLtI`) has 42 screens. The draft designates it as the screen reference for the Android build. Shared components include buttons, Company/Rented badges and keypad.
- Give fuel (6): Home, Choose vehicle, Scan vehicle QR, Enter litres, Check and confirm, Saved and printed.
- Other tablet (10): Add fuel, Scan station receipt, Check receipt details, Receipt not readable, Duplicate receipt, Printer problem, Check stock, Past slips, Slip detail, Outside fuel saved.
- Admin phone (8): Live, Asset history, Movement detail, Alerts, Stock correction, Receipt difference, ERP queue, Link ERP document.
- First launch and setup (14): sign-in and confirm store, location list, add location/storage/storekeeper/asset/station, allowed and blocked location deactivation, storage/storekeeper/vehicle/machine lists.
- Variants (4): outside-station picker and QR scan, fuel-added confirmation, stock-count-sent confirmation. Six clickable flows cover daily work, first launch, unreadable receipt, duplicate receipt, admin alerts/ERP and admin setup. Error branches have separate starts. Scan again, Reprint and Export CSV are display only. Stations list is undesigned.
- The correct project is `FUEL_COMSUMPTION_TRACKER`. Earlier files were placed in `ASSET_ENG_LEAVE_APP` by mistake. Reported Android capabilities include issue/receipt, outside fuel with photo, stock check, ERP review/linking, storage, numbered slips and reprint, QR selection, and dark green/gold tablet UI. The local SQLite ledger has upgrade handling, separate storage balances and duplicate rejection. Reported server capabilities include retry-safe sync, shared dashboard with asset filter and recent movements, correction approval and CSV.
- Reported verification covered build, unit tests, lint and emulator navigation. The emulator was slow and Android System UI froze at startup. The draft leaves real printer output, physical QR scanning, latest UI on real hardware, shared server on a real network and live ERP integration unverified.
- The optional draft connector was tested against a simulated service only. The intended path is mobile app → application server and approval → Business Central web services. The draft notes on-premises API support in the 2019 Spring release, subject to checking exact build, customisations and configuration. Use queue, CSV and manual links in the interim. Finance must agree GRN/GIN mappings and whether outside purchases are invoices or expenses and how statements are reconciled.

### Assumptions and open questions from the draft

Physical movements are captured immediately, each pilot site can provide a tablet and printer with intermittent internet, and dispensing can be measured via meter or calibrated container.

1. **Business Central administrator:** Are GRN/GIN services published and writable, and what are the field mappings?
2. **HOD, stores and finance:** Will app slips replace official paper receiving and issue forms?
3. **Stores:** Which printers, paper formats, signature and filing rules apply?
4. **Stores:** How is barrel fuel measured today?
5. **Operations:** Is an outside authorisation slip issued and does it supply the comparison quantity?
6. **Finance:** How are outside purchases booked, and are consolidated station statements available per vehicle?
7. **Finance and procurement:** Is rental fuel an expense or recoverable under the agreement?
8. **Operations:** How many sites, stores, storekeepers, tablets, vehicles and machines are in scope?
9. **HOD:** Which language or languages are needed for the storekeeper UI?
10. **Stores:** Separate barrel balances or one site storage balance?
11. **IT:** Where will the shared server run and who maintains it?
12. **Project team:** How accurately can local receipts be read in the pilot?

### Risks and mitigations from the draft

- Paper fallback or skipped entry → printed slips, simple screens and early real-user testing.
- Unmeasured withdrawals → measured litres, regular counts and admin review.
- Receipt reading errors → human review, retained photo and manual entry.
- Double counting → unique references, status-only posting and mirroring ERP-originated entries.
- ERP delays → CSV and manual links while services are confirmed.
- Printer and connectivity failures → save separately, capture offline and reprint.
- Confusing issues with consumption → label as fuel issued and show efficiency only with sufficient data.

### Pilot acceptance and success measures

Start with one site, one or two storage points, a few company and rented tippers and machines, a real storekeeper and printer, and an existing GIN slip as the layout reference.

- A 40 L issue from 200 L leaves 160 L, adds 40 L to asset history and prints a numbered slip. Reprint keeps the number and stock.
- A 190 L delivery against a 200 L PO adds 190 L.
- A 125 L count against 130 L recorded shows a 5 L difference and preserves history when approved.
- A 48 L receipt against 50 L authorised adds 48 L to the asset, leaves company stock unchanged and flags 2 L.
- Duplicate receipts are blocked. An unreadable photo alone creates no entry.
- An offline entry appears once after reconnecting with original time.
- Admin sees connected tablet movements within about 30 seconds for vehicles and machines.
- Office can link a Business Central document without changing quantities.

Measure time from issue to admin visibility, digital capture share, unmatched/late entries, reduction in handwriting and double entry, and storekeeper adoption and satisfaction.
