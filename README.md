# Asset Fuel

Android tablet app and shared office dashboard for company fuel stock and outside refuelling.

## Phone and tablet access

- **Admin on a phone:** Open Asset Fuel and select **Open dashboard**, or go directly to the shared server address in a mobile browser. Sign in with the office credentials. Use **Vehicles and machines** to filter by asset and date and see individual movements with the time, source, litres and slip. The dashboard refreshes about every 30 seconds while visible and while forms are idle.
- **Storekeepers and scanning staff on tablets:** Use the staff fuel desk with the tablet token. **Scan QR code** identifies a registered vehicle or machine. Confirm the measured litres and save to create the movement. From the Android home screen, touch and hold **Asset Fuel** and choose **Tablet setup → Show an asset QR label** to display a label. QR labels may also encode the exact registered identifier as plain text. Staff can select the asset manually if the camera is unavailable.

## Tablet workflow

1. On the first tablet, create storage using its physically checked opening balance. Touch and hold **Asset Fuel** on the Android home screen, then choose **Tablet setup → Register vehicle or machine** to add assets.
2. Pick **Add fuel** or **Give fuel** on the storekeeper home screen. For issues, scan or choose the asset, then enter the measured litres on the number pad. Tap **Save and print** and check the amount and destination in the confirmation. Document and meter readings are under **Optional details**. Reprint from **Past slips** to use the same slip number.
3. For outside-station staff, touch and hold **Asset Fuel** on the Android home screen and choose **Outside fuel**. Select the asset, enter the station, receipt number and actual litres, then check the entry before saving. Add authorised litres and a receipt photo if available. Outside fuel appears in the asset totals without drawing from company stock.
4. Use **Check stock** to save the measured quantity and compare it with the recorded balance. The check preserves the difference for review. An authorised office user can apply the variance once, with a reason, if recorded stock still matches the count snapshot. Handle any corresponding ERP stock adjustment in the existing office process.
5. For another tablet, choose **Connect to an existing site** on the setup screen before creating an opening balance. Shared storage and assets appear after sync. Choose the storage point at the fuel desk.

The app stores transactions locally and retries while a screen is open, usually within 15 seconds of reconnection. A tablet that was closed catches up when reopened. If another tablet already recorded an opening balance or outside receipt, the duplicate is excluded from totals and labelled in local history. A negative shared balance can surface when separate tablets issue from the same storage while offline. The office dashboard highlights that balance for review.

Existing tablet data is upgraded in place. The upgrade preserves prior slip numbers and gives new slips a reference that can be used across tablets. On first sync, any locally linked ERP references are carried forward as already posted, so they stay out of the pending export.

## Start a local demonstration

The server needs Python 3.10 or later and uses its standard library. Run these commands from the project folder in PowerShell. Use two distinct random credentials and keep them private.

```powershell
$env:ASSET_FUEL_TABLET_TOKEN = Read-Host 'Tablet token (16 characters or more)' -MaskInput
$env:ASSET_FUEL_OFFICE_PASSWORD = Read-Host 'Office password (16 characters or more)' -MaskInput
python server/asset_fuel.py --database server/asset-fuel.sqlite3
```

Open http://127.0.0.1:8080 in a desktop browser and sign in as `office` with the office password. For an Android Studio emulator on that computer, enter `http://10.0.2.2:8080` and the tablet token under **Tablet setup → Connect tablet to server**. The connection screen accepts HTTPS for a networked server.

## Connect physical tablets

Run the server on a company-managed host that the tablets can reach. Bind to the approved address and use a certificate trusted by the tablets. For example:

```powershell
python server/asset_fuel.py --host 0.0.0.0 --port 8443 --database server/asset-fuel.sqlite3 --tls-cert path/to/fullchain.pem --tls-key path/to/private-key.pem
```

Alternatively keep the server on loopback and use the company's HTTPS reverse proxy at the root of a dedicated host name. Enter that HTTPS address and the tablet token on each tablet. The office browser uses separate credentials. These are shared pilot credentials, so restrict access to authorised company devices and office staff. Back up the ledger using a consistent SQLite backup or with the service stopped, and keep the database and receipt photos on company-managed storage.

## Office and Business Central

The office dashboard shows recorded stock by location, physical count differences, and fuel issued per asset across sources. Its date filter uses Sri Lanka time. The ERP queue includes pending receipts, issues and outside fuel. Download the CSV for the approved office import or staging workflow. The columns describe Asset Fuel records and need to be mapped to your Business Central setup. Link the document number after authorised staff post it in ERP.

An optional connector allows the office to create unposted drafts from the dashboard. It is disabled until your Business Central administrator provides writable OData service URLs and confirms the field mapping. Configure a staging or draft-only service for each supported type using `server/bc-config.example.json` as the shape. The example names are illustrative. The configured service must enforce a unique external ID, allow lookup by that ID and return a stable draft document reference. Validate the service with a test company first.

Set `ASSET_FUEL_BC_AUTHORIZATION` on the server using the administrator-approved Basic or Bearer value, then start with `--bc-config path/to/approved-mapping.json`. Credentials stay on the server. When a draft reference is returned, the entry stays on the office queue for manual approval and posting. It leaves the CSV queue to avoid preparing a second draft. If a connection drops after creation, the connector looks up the same external ID before retrying.

Microsoft reference: [Publishing a Business Central web service](https://learn.microsoft.com/en-us/dynamics365/business-central/dev-itpro/webservices/publish-web-service) and [Modifying data through OData](https://learn.microsoft.com/en-us/dynamics365/business-central/dev-itpro/webservices/use-odata-to-modify-data).

## Verify

- Android build and unit tests: `gradlew.bat --offline :app:assembleDebug :app:testDebugUnitTest`
- Tablet ledger instrumentation on a connected emulator: `gradlew.bat --offline :app:connectedDebugAndroidTest`
- Server integration checks: `python -B server/test_asset_fuel.py`
- At the pilot site, check the actual slip and printer, one offline issue that reconnects, and one GRN and GIN that pass through the office's existing posting controls.
