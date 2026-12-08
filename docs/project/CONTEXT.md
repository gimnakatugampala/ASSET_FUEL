# Context

## Business process today
Procurement raises the PO in BC. Fuel arrives at a store (bowsers of 3,300 to 13,200 L, or purchases from filling stations of 500 to 2,000 L). The SK writes a paper receipt and a paper GIN for each issue. Once a week the forms are collected and someone enters and posts GRNs and GINs in BC 2019 (on-premises). There is no live stock or per-vehicle view, barrel issues to sites are hard to follow, and suspicious entries are not flagged. SKs are not comfortable with technology.

## What the store ledger shows (Fuel_Stock_Ledger_Aug-Nov_2026.xlsx, one store, 28 Aug to 27 Nov 2026)
- 664 issues, about 109,000 L, about 7 a day. Typical issue 20 to 200 L, largest 1,000 L.
- About 20% of issues go to sites in barrels (Bemmulla, CEP VIC, Madolthanna, Urapola, Veyangoda...), not to vehicles.
- Many machines as well as vehicles (excavators PC###, concrete and boiler machines, guardrail units).
- 19 written-balance arithmetic errors in 3 months.
- Paper GIN numbers are numeric, two series (155xx, 163xx).

## Business Central facts (Inventory_Report_with_Location_Descriptions.xlsx)
- Diesel item no. 800052, unit LTR.
- About 50 location codes, e.g. KDW-FUEL1, KDW-FUEL2, CRSH01, CEP-BEM, VIC01, VIC_SOIL, IN-TRANSIT, INV_ADJ.
- BC 2019 Spring = BC 14 on-premises. OData V4 web services are published from the Web Services page.
- Pages to publish (read only): Item Ledger Entries (page 38) and Location List (page 15). Service names default to AF_ItemLedger and AF_Locations (server settings BC_LEDGER_SERVICE, BC_LOCATIONS_SERVICE).
- Open: how GINs are entered today (item journal, custom page or transfer order); whether page 38 exposes External Document No. in this installation; whether vehicles/machines exist in BC.

## Code history
- Earlier work was done in ChatGPT/Codex; transcripts are the two PDFs in the Claude project files.
- The PC copy (C:\Users\User\AndroidStudioProjects\ASSET_FUEL) was ahead of GitHub on 8 Dec 2026 and was copied into branch `claude/project-thread-kg8j22`.
- The cloud build environment cannot download the Android SDK, so Android builds and tests run on the user's PC.
