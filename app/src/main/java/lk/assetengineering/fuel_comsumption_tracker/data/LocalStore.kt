package lk.assetengineering.fuel_comsumption_tracker.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONObject

/**
 * The tablet's own copy of what it needs to work offline: the register of vehicles,
 * machines, sites, stations and storekeepers, this store's slips, and an outbox of
 * entries not yet on the server. Nothing saved here is ever edited by the storekeeper.
 */
class LocalStore(context: Context) : SQLiteOpenHelper(context, "asset-fuel-tablet.db", null, 6) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE kv(key TEXT PRIMARY KEY, value TEXT NOT NULL)")
        db.execSQL("""CREATE TABLE asset(id TEXT PRIMARY KEY, code TEXT NOT NULL, kind TEXT NOT NULL, plate TEXT NOT NULL,
            plate_digits TEXT NOT NULL, asset_type TEXT NOT NULL, ownership TEXT NOT NULL, rental_supplier TEXT NOT NULL,
            tank_ml INTEGER, active INTEGER NOT NULL)""")
        db.execSQL("CREATE INDEX asset_code ON asset(code)")
        db.execSQL("CREATE TABLE site(code TEXT PRIMARY KEY, name TEXT NOT NULL, active INTEGER NOT NULL, receives_barrels INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE station(id TEXT PRIMARY KEY, name TEXT NOT NULL, branch TEXT NOT NULL, active INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE keeper(id TEXT PRIMARY KEY, name TEXT NOT NULL, pin_hash TEXT, active INTEGER NOT NULL)")
        db.execSQL("""CREATE TABLE movement(id TEXT PRIMARY KEY, kind TEXT NOT NULL, slip_no TEXT NOT NULL, dest_type TEXT,
            asset_id TEXT, asset_plate TEXT, asset_kind TEXT, asset_ownership TEXT, site_code TEXT, station_id TEXT,
            station_name TEXT, litres_ml INTEGER NOT NULL, store_delta_ml INTEGER NOT NULL, expected_ml INTEGER,
            authorised_ml INTEGER, reference TEXT NOT NULL, reading TEXT NOT NULL, note TEXT NOT NULL,
            scan_method TEXT NOT NULL, plate_mismatch INTEGER NOT NULL, recorded_by TEXT, recorded_by_name TEXT,
            occurred_at INTEGER NOT NULL, erp_status TEXT NOT NULL, has_photo INTEGER NOT NULL, pending INTEGER NOT NULL,
            upload_error TEXT, photo_path TEXT, photo_pending INTEGER NOT NULL DEFAULT 0)""")
        addSignoffColumns(db)
        addReceiptColumns(db)
        db.execSQL("CREATE INDEX movement_time ON movement(occurred_at)")
        db.execSQL("""CREATE TABLE stock_count(id TEXT PRIMARY KEY, slip_no TEXT NOT NULL, expected_ml INTEGER NOT NULL,
            counted_ml INTEGER NOT NULL, status TEXT NOT NULL, occurred_at INTEGER NOT NULL, pending INTEGER NOT NULL)""")
        db.execSQL("""CREATE TABLE correction(id TEXT PRIMARY KEY, movement_id TEXT NOT NULL, proposed_ml INTEGER NOT NULL,
            reason TEXT NOT NULL, status TEXT NOT NULL, decision_note TEXT NOT NULL, pending INTEGER NOT NULL)""")
        db.execSQL("CREATE TABLE outbox(id TEXT PRIMARY KEY, type TEXT NOT NULL, json TEXT NOT NULL, created_at INTEGER NOT NULL)")
        addMeterTable(db)
        addPurchaseOrderTable(db)
        addBarrelBatchColumns(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) addSignoffColumns(db)
        if (oldVersion < 3) addReceiptColumns(db)
        if (oldVersion < 4) addMeterTable(db)
        if (oldVersion < 5) addPurchaseOrderTable(db)
        if (oldVersion < 6) addBarrelBatchColumns(db)
    }

    /** Version 6: fuel bought into barrels as one batch: barrel count, size and seal numbers. */
    private fun addBarrelBatchColumns(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE movement ADD COLUMN barrel_count INTEGER")
        db.execSQL("ALTER TABLE movement ADD COLUMN barrel_size_ml INTEGER")
        db.execSQL("ALTER TABLE movement ADD COLUMN seal_from TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE movement ADD COLUMN seal_to TEXT NOT NULL DEFAULT ''")
    }

    /** Version 5: open Business Central purchase orders for diesel, shown under Add fuel. */
    private fun addPurchaseOrderTable(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE po(id TEXT PRIMARY KEY, document_no TEXT NOT NULL, store_id TEXT, outstanding_ml INTEGER NOT NULL,
            expected_date TEXT NOT NULL, vendor TEXT NOT NULL, status TEXT NOT NULL)""")
    }

    /** Version 4: pump meter readings of each tank, transfers between stores, the barrel register, photos added later. */
    private fun addMeterTable(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE meter(id TEXT PRIMARY KEY, store_id TEXT NOT NULL, reading_ml INTEGER NOT NULL,
            occurred_at INTEGER NOT NULL, note TEXT NOT NULL, pending INTEGER NOT NULL)""")
        db.execSQL("CREATE INDEX meter_store ON meter(store_id, occurred_at)")
        db.execSQL("ALTER TABLE movement ADD COLUMN dest_store_id TEXT")
        db.execSQL("""CREATE TABLE barrel(id TEXT PRIMARY KEY, code TEXT NOT NULL, store_id TEXT NOT NULL, status TEXT NOT NULL,
            site_code TEXT)""")
        db.execSQL("""CREATE TABLE evidence(id TEXT PRIMARY KEY, movement_id TEXT NOT NULL, photo_path TEXT, photo_pending INTEGER NOT NULL,
            note TEXT NOT NULL, occurred_at INTEGER NOT NULL)""")
        db.execSQL("""CREATE TABLE evidence_request(id TEXT PRIMARY KEY, movement_id TEXT NOT NULL, slip_no TEXT NOT NULL,
            note TEXT NOT NULL, status TEXT NOT NULL)""")
    }

    /** Version 3: station receipt details, what the camera read, purchases in transit. */
    private fun addReceiptColumns(db: SQLiteDatabase) {
        for (column in listOf("receipt_date", "receipt_plate", "read_reference", "no_photo_reason", "photo_fingerprint")) {
            db.execSQL("ALTER TABLE movement ADD COLUMN $column TEXT NOT NULL DEFAULT ''")
        }
        for (column in listOf("amount_cents", "read_litres_ml")) db.execSQL("ALTER TABLE movement ADD COLUMN $column INTEGER")
        db.execSQL("ALTER TABLE movement ADD COLUMN store_id TEXT")
        db.execSQL("ALTER TABLE movement ADD COLUMN purchase_id TEXT")
    }

    /** Version 2: who signed the slip, as on the paper Goods Issued Note. */
    private fun addSignoffColumns(db: SQLiteDatabase) {
        for (column in listOf("requested_by_name", "requested_by_title", "certified_by_name", "certified_by_title", "signed_roles")) {
            db.execSQL("ALTER TABLE movement ADD COLUMN $column TEXT NOT NULL DEFAULT ''")
        }
    }

    // ---------------------------------------------------------------- settings

    fun get(key: String): String? = readableDatabase.rawQuery("SELECT value FROM kv WHERE key=?", arrayOf(key)).use {
        if (it.moveToFirst()) it.getString(0) else null
    }

    fun set(key: String, value: String?) {
        if (value == null) writableDatabase.delete("kv", "key=?", arrayOf(key))
        else writableDatabase.insertWithOnConflict("kv", null, ContentValues().apply { put("key", key); put("value", value) }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun getLong(key: String, default: Long = 0): Long = get(key)?.toLongOrNull() ?: default

    /** Next number for this tablet's slips of one kind; never repeats on this enrolment. */
    fun nextNumber(kind: String): Long {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val next = getLong("seq_$kind") + 1
            set("seq_$kind", next.toString())
            db.setTransactionSuccessful()
            return next
        } finally {
            db.endTransaction()
        }
    }

    /** Wipes everything, for a tablet that is set up again for another store. */
    fun reset() {
        val db = writableDatabase
        for (table in listOf("kv", "asset", "site", "station", "keeper", "movement", "stock_count", "correction", "outbox", "meter", "barrel", "evidence", "evidence_request", "po")) {
            db.delete(table, null, null)
        }
    }

    // ---------------------------------------------------------------- register from the server

    fun applyServer(data: JSONObject) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            data.optJSONArray("assets")?.let { list ->
                for (i in 0 until list.length()) {
                    val a = list.getJSONObject(i)
                    db.insertWithOnConflict("asset", null, ContentValues().apply {
                        put("id", a.getString("id")); put("code", a.getString("code")); put("kind", a.getString("kind"))
                        put("plate", a.getString("plate")); put("plate_digits", a.optString("plate_digits"))
                        put("asset_type", a.optString("asset_type")); put("ownership", a.optString("ownership", "company"))
                        put("rental_supplier", a.optString("rental_supplier")); putLong(this, "tank_ml", a, "tank_ml")
                        put("active", if (a.optBoolean("active", true)) 1 else 0)
                    }, SQLiteDatabase.CONFLICT_REPLACE)
                }
            }
            data.optJSONArray("locations")?.let { list ->
                for (i in 0 until list.length()) {
                    val l = list.getJSONObject(i)
                    db.insertWithOnConflict("site", null, ContentValues().apply {
                        put("code", l.getString("code")); put("name", l.optString("name"))
                        put("active", if (l.optBoolean("active", true)) 1 else 0)
                        put("receives_barrels", if (l.optBoolean("receives_barrels", true)) 1 else 0)
                    }, SQLiteDatabase.CONFLICT_REPLACE)
                }
            }
            data.optJSONArray("stations")?.let { list ->
                for (i in 0 until list.length()) {
                    val s = list.getJSONObject(i)
                    db.insertWithOnConflict("station", null, ContentValues().apply {
                        put("id", s.getString("id")); put("name", s.optString("name")); put("branch", s.optString("branch"))
                        put("active", if (s.optBoolean("active", true)) 1 else 0)
                    }, SQLiteDatabase.CONFLICT_REPLACE)
                }
            }
            data.optJSONArray("storekeepers")?.let { list ->
                for (i in 0 until list.length()) {
                    val k = list.getJSONObject(i)
                    db.insertWithOnConflict("keeper", null, ContentValues().apply {
                        put("id", k.getString("id")); put("name", k.optString("name"))
                        if (k.isNull("pin_hash")) putNull("pin_hash") else put("pin_hash", k.getString("pin_hash"))
                        put("active", if (k.optBoolean("active", false)) 1 else 0)
                    }, SQLiteDatabase.CONFLICT_REPLACE)
                }
            }
            data.optJSONArray("movements")?.let { list ->
                for (i in 0 until list.length()) upsertServerMovement(db, list.getJSONObject(i))
            }
            data.optJSONArray("counts")?.let { list ->
                for (i in 0 until list.length()) {
                    val c = list.getJSONObject(i)
                    db.insertWithOnConflict("stock_count", null, ContentValues().apply {
                        put("id", c.getString("id")); put("slip_no", c.getString("slip_no")); put("expected_ml", c.getLong("expected_ml"))
                        put("counted_ml", c.getLong("counted_ml")); put("status", c.optString("status")); put("occurred_at", c.getLong("occurred_at"))
                        put("pending", 0)
                    }, SQLiteDatabase.CONFLICT_REPLACE)
                }
            }
            data.optJSONArray("evidence_requests")?.let { list ->
                for (i in 0 until list.length()) {
                    val r = list.getJSONObject(i)
                    db.insertWithOnConflict("evidence_request", null, ContentValues().apply {
                        put("id", r.getString("id")); put("movement_id", r.getString("movement_id"))
                        put("slip_no", r.optString("slip_no")); put("note", r.optString("note")); put("status", r.optString("status", "open"))
                    }, SQLiteDatabase.CONFLICT_REPLACE)
                }
            }
            data.optJSONArray("expected_deliveries")?.let { list ->
                for (i in 0 until list.length()) {
                    val d = list.getJSONObject(i)
                    db.insertWithOnConflict("po", null, ContentValues().apply {
                        put("id", d.getString("id")); put("document_no", d.getString("document_no"))
                        put("store_id", if (d.isNull("store_id")) null else d.optString("store_id"))
                        put("outstanding_ml", d.optLong("outstanding_ml")); put("expected_date", d.optString("expected_date"))
                        put("vendor", d.optString("vendor")); put("status", d.optString("status", "open"))
                    }, SQLiteDatabase.CONFLICT_REPLACE)
                }
            }
            data.optJSONArray("barrels")?.let { list ->
                for (i in 0 until list.length()) {
                    val b = list.getJSONObject(i)
                    db.insertWithOnConflict("barrel", null, ContentValues().apply {
                        put("id", b.getString("id")); put("code", b.getString("code")); put("store_id", b.getString("store_id"))
                        put("status", b.optString("status", "at_station"))
                        put("site_code", if (b.isNull("site_code")) null else b.optString("site_code"))
                    }, SQLiteDatabase.CONFLICT_REPLACE)
                }
            }
            data.optJSONArray("meters")?.let { list ->
                for (i in 0 until list.length()) {
                    val r = list.getJSONObject(i)
                    db.insertWithOnConflict("meter", null, ContentValues().apply {
                        put("id", r.getString("id")); put("store_id", r.getString("store_id")); put("reading_ml", r.getLong("reading_ml"))
                        put("occurred_at", r.getLong("occurred_at")); put("note", r.optString("note")); put("pending", 0)
                    }, SQLiteDatabase.CONFLICT_REPLACE)
                }
            }
            data.optJSONArray("corrections")?.let { list ->
                for (i in 0 until list.length()) {
                    val c = list.getJSONObject(i)
                    db.insertWithOnConflict("correction", null, ContentValues().apply {
                        put("id", c.getString("id")); put("movement_id", c.getString("movement_id")); put("proposed_ml", c.getLong("proposed_ml"))
                        put("reason", c.optString("reason")); put("status", c.optString("status")); put("decision_note", c.optString("decision_note"))
                        put("pending", 0)
                    }, SQLiteDatabase.CONFLICT_REPLACE)
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun putLong(values: ContentValues, column: String, json: JSONObject, key: String) {
        if (json.isNull(key)) values.putNull(column) else values.put(column, json.getLong(key))
    }

    private fun upsertServerMovement(db: SQLiteDatabase, m: JSONObject) {
        val id = m.getString("id")
        // Keep the tablet's own photo bookkeeping when the server sends back an entry this tablet made.
        val photo = db.rawQuery("SELECT photo_path, photo_pending FROM movement WHERE id=?", arrayOf(id)).use {
            if (it.moveToFirst()) Pair(it.getString(0), it.getInt(1)) else Pair(null, 0)
        }
        db.insertWithOnConflict("movement", null, ContentValues().apply {
            put("id", id); put("kind", m.getString("kind")); put("slip_no", m.getString("slip_no"))
            put("dest_type", if (m.isNull("dest_type")) null else m.getString("dest_type"))
            put("asset_id", if (m.isNull("asset_id")) null else m.getString("asset_id"))
            put("asset_plate", if (m.isNull("asset_plate")) null else m.getString("asset_plate"))
            put("asset_kind", if (m.isNull("asset_kind")) null else m.getString("asset_kind"))
            put("asset_ownership", if (m.isNull("asset_ownership")) null else m.getString("asset_ownership"))
            put("site_code", if (m.isNull("dest_location_code")) null else m.getString("dest_location_code"))
            put("station_id", if (m.isNull("station_id")) null else m.getString("station_id"))
            put("station_name", if (m.isNull("station_name")) null else m.getString("station_name"))
            put("litres_ml", m.getLong("litres_ml")); put("store_delta_ml", m.optLong("store_delta_ml"))
            putLong(this, "expected_ml", m, "expected_ml"); putLong(this, "authorised_ml", m, "authorised_ml")
            put("reference", m.optString("reference")); put("reading", m.optString("reading")); put("note", m.optString("note"))
            put("scan_method", m.optString("scan_method")); put("plate_mismatch", if (m.optBoolean("plate_mismatch")) 1 else 0)
            put("recorded_by", if (m.isNull("recorded_by")) null else m.getString("recorded_by"))
            put("recorded_by_name", if (m.isNull("recorded_by_name")) null else m.getString("recorded_by_name"))
            put("occurred_at", m.getLong("occurred_at")); put("erp_status", m.optString("erp_status", "pending"))
            put("has_photo", if (m.optBoolean("has_photo")) 1 else 0); put("pending", 0); putNull("upload_error")
            put("photo_path", photo.first); put("photo_pending", photo.second)
            put("requested_by_name", m.optString("requested_by_name")); put("requested_by_title", m.optString("requested_by_title"))
            put("certified_by_name", m.optString("certified_by_name")); put("certified_by_title", m.optString("certified_by_title"))
            put("signed_roles", m.optJSONArray("signatures")?.let { a -> (0 until a.length()).joinToString(",") { a.getString(it) } } ?: "")
            putLong(this, "amount_cents", m, "amount_cents"); putLong(this, "read_litres_ml", m, "read_litres_ml")
            put("receipt_date", m.optString("receipt_date")); put("receipt_plate", m.optString("receipt_plate"))
            put("read_reference", m.optString("read_reference")); put("no_photo_reason", m.optString("no_photo_reason"))
            put("photo_fingerprint", m.optString("photo_fingerprint"))
            put("store_id", if (m.isNull("store_id")) null else m.getString("store_id"))
            put("purchase_id", if (m.isNull("purchase_id")) null else m.getString("purchase_id"))
            put("dest_store_id", if (m.isNull("dest_store_id")) null else m.optString("dest_store_id"))
            putLong(this, "barrel_count", m, "barrel_count"); putLong(this, "barrel_size_ml", m, "barrel_size_ml")
            put("seal_from", m.optString("seal_from")); put("seal_to", m.optString("seal_to"))
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    // ---------------------------------------------------------------- reading

    private fun Cursor.str(name: String): String? = getColumnIndexOrThrow(name).let { if (isNull(it)) null else getString(it) }
    private fun Cursor.long(name: String): Long? = getColumnIndexOrThrow(name).let { if (isNull(it)) null else getLong(it) }
    private fun Cursor.flag(name: String): Boolean = (long(name) ?: 0L) != 0L

    private fun <T> query(sql: String, args: Array<String> = emptyArray(), map: (Cursor) -> T): List<T> =
        readableDatabase.rawQuery(sql, args).use { c ->
            val out = ArrayList<T>()
            while (c.moveToNext()) out.add(map(c))
            out
        }

    private fun toAsset(c: Cursor) = Asset(
        c.str("id")!!, c.str("code")!!, c.str("kind")!!, c.str("plate")!!, c.str("plate_digits") ?: "",
        c.str("asset_type") ?: "", c.str("ownership") ?: "company", c.str("rental_supplier") ?: "", c.long("tank_ml"), c.flag("active"),
    )

    fun assets(): List<Asset> = query("SELECT * FROM asset WHERE active=1 ORDER BY plate", map = ::toAsset)
    fun assetByCode(code: String): Asset? = query("SELECT * FROM asset WHERE upper(code)=?", arrayOf(code.uppercase()), ::toAsset).firstOrNull()
    fun assetById(id: String): Asset? = query("SELECT * FROM asset WHERE id=?", arrayOf(id), ::toAsset).firstOrNull()

    fun sites(): List<Site> = query("SELECT * FROM site WHERE active=1 AND receives_barrels=1 ORDER BY code") {
        Site(it.str("code")!!, it.str("name") ?: "", true, true)
    }

    /** Every active location, for "working at" on an issue. */
    fun workSites(): List<Site> = query("SELECT * FROM site WHERE active=1 ORDER BY code") {
        Site(it.str("code")!!, it.str("name") ?: "", true, it.flag("receives_barrels"))
    }

    fun stations(): List<Station> = query("SELECT * FROM station WHERE active=1 ORDER BY name") {
        Station(it.str("id")!!, it.str("name") ?: "", it.str("branch") ?: "", true)
    }

    fun keepers(): List<Keeper> = query("SELECT * FROM keeper WHERE active=1 AND pin_hash IS NOT NULL ORDER BY name") {
        Keeper(it.str("id")!!, it.str("name") ?: "", it.str("pin_hash"), true)
    }

    private fun toMovement(c: Cursor) = Movement(
        c.str("id")!!, c.str("kind")!!, c.str("slip_no")!!, c.str("dest_type"), c.str("asset_id"), c.str("asset_plate"),
        c.str("asset_kind"), c.str("asset_ownership"), c.str("site_code"), c.str("station_id"), c.str("station_name"),
        c.long("litres_ml") ?: 0, c.long("store_delta_ml") ?: 0, c.long("expected_ml"), c.long("authorised_ml"),
        c.str("reference") ?: "", c.str("reading") ?: "", c.str("note") ?: "", c.str("scan_method") ?: "", c.flag("plate_mismatch"),
        c.str("recorded_by"), c.str("recorded_by_name"), c.long("occurred_at") ?: 0, c.str("erp_status") ?: "pending",
        c.flag("has_photo"), (c.long("pending") ?: 0).toInt(), c.str("upload_error"), c.str("photo_path"), c.flag("photo_pending"),
        c.str("requested_by_name") ?: "", c.str("requested_by_title") ?: "", c.str("certified_by_name") ?: "",
        c.str("certified_by_title") ?: "", c.str("signed_roles") ?: "",
        c.long("amount_cents"), c.str("receipt_date") ?: "", c.str("receipt_plate") ?: "", c.long("read_litres_ml"),
        c.str("read_reference") ?: "", c.str("no_photo_reason") ?: "", c.str("photo_fingerprint") ?: "",
        c.str("store_id"), c.str("purchase_id"), c.str("dest_store_id"),
        c.long("barrel_count")?.toInt(), c.long("barrel_size_ml"), c.str("seal_from") ?: "", c.str("seal_to") ?: "",
    )

    fun movements(limit: Int = 200): List<Movement> =
        query("SELECT * FROM movement ORDER BY occurred_at DESC LIMIT $limit", map = ::toMovement)

    fun movement(id: String): Movement? = query("SELECT * FROM movement WHERE id=?", arrayOf(id), ::toMovement).firstOrNull()

    fun assetMovements(assetId: String): List<Movement> =
        query("SELECT * FROM movement WHERE asset_id=? ORDER BY occurred_at DESC LIMIT 100", arrayOf(assetId), ::toMovement)

    /** The last fill of this asset from this tablet's records, for the "found" card. */
    fun lastFill(assetId: String): Movement? = assetMovements(assetId).firstOrNull { it.kind == "issue" || it.kind == "outside" }

    /** Fuel bought for this store, or sent to it from another store, that has not been received yet. */
    fun inTransit(storeId: String): List<Movement> = query(
        "SELECT * FROM movement WHERE ((kind='purchase' AND store_id=?) OR (kind='transfer' AND dest_store_id=?)) AND pending<>2 " +
            "AND id NOT IN (SELECT purchase_id FROM movement WHERE purchase_id IS NOT NULL AND pending<>2) ORDER BY occurred_at",
        arrayOf(storeId, storeId), ::toMovement)

    /** An entry already saved with (nearly) the same photo, so one receipt is not used twice. */
    fun photoUsed(fingerprint: String): Movement? =
        query("SELECT * FROM movement WHERE photo_fingerprint<>'' AND pending<>2 ORDER BY occurred_at DESC LIMIT 2000", map = ::toMovement)
            .firstOrNull { lk.assetengineering.fuel_comsumption_tracker.core.Fingerprint.same(it.photoFingerprint, fingerprint) }

    /** Names typed on earlier slips, newest first, so the storekeeper can tap one instead of typing. */
    fun recentSignerNames(assetId: String?, limit: Int = 4): List<String> {
        val (where, args) = if (assetId != null) "asset_id=? AND " to arrayOf(assetId) else "" to emptyArray<String>()
        return query("SELECT requested_by_name FROM movement WHERE $where requested_by_name<>'' " +
            "GROUP BY requested_by_name ORDER BY max(occurred_at) DESC LIMIT $limit", args) { it.getString(0) }
    }

    /** Litres of one tank not yet counted by the server: entries still waiting to upload.
     *  Entries saved before tanks existed have no tank and belong to the tablet's own tank. */
    fun pendingStoreDeltaMl(storeId: String, homeId: String): Long = readableDatabase.rawQuery(
        "SELECT coalesce(sum(store_delta_ml),0) FROM movement WHERE pending=1 AND coalesce(store_id, ?)=?", arrayOf(homeId, storeId))
        .use { if (it.moveToFirst()) it.getLong(0) else 0L }

    /** Litres on issue slips from one tank after a time (refused slips left out). */
    fun issuedSinceMl(storeId: String, homeId: String, since: Long): Long = readableDatabase.rawQuery(
        "SELECT coalesce(sum(litres_ml),0) FROM movement WHERE kind='issue' AND pending<>2 AND coalesce(store_id, ?)=? AND occurred_at>?",
        arrayOf(homeId, storeId, since.toString())).use { if (it.moveToFirst()) it.getLong(0) else 0L }

    private fun toBarrel(c: Cursor) = BarrelInfo(c.str("id")!!, c.str("code")!!, c.str("store_id")!!, c.str("status") ?: "at_station",
        c.str("site_code"))

    fun barrels(): List<BarrelInfo> = query("SELECT * FROM barrel ORDER BY code", map = ::toBarrel)
    fun barrel(id: String): BarrelInfo? = query("SELECT * FROM barrel WHERE id=?", arrayOf(id), ::toBarrel).firstOrNull()
    fun barrelByCode(code: String): BarrelInfo? =
        query("SELECT * FROM barrel WHERE upper(code)=?", arrayOf(code.uppercase()), ::toBarrel).firstOrNull()

    /** A status change saved on the tablet. A loss waits for the admin, so the barrel keeps its status. */
    fun saveBarrelEvent(id: String, barrelId: String, status: String, siteCode: String?, upload: JSONObject) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (status != "lost") db.execSQL("UPDATE barrel SET status=?, site_code=? WHERE id=?", arrayOf(status, siteCode, barrelId))
            outbox(db, id, "barrel_event", upload)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Open purchase orders for these tanks that no slip on this tablet has used yet. */
    fun purchaseOrders(storeIds: List<String>): List<PurchaseOrder> = query(
        "SELECT * FROM po WHERE status='open' AND upper(document_no) NOT IN " +
            "(SELECT upper(reference) FROM movement WHERE kind='receipt') ORDER BY expected_date, document_no") {
        PurchaseOrder(it.str("id")!!, it.str("document_no")!!, it.str("store_id"), it.getLong(it.getColumnIndexOrThrow("outstanding_ml")),
            it.str("expected_date") ?: "", it.str("vendor") ?: "")
    }.filter { it.storeId in storeIds }

    /** Photos the admin asked for and that this tablet has not sent yet. */
    fun photoRequests(): List<PhotoRequest> = query(
        "SELECT * FROM evidence_request WHERE status='open' AND movement_id NOT IN (SELECT movement_id FROM evidence) ORDER BY rowid") {
        PhotoRequest(it.str("id")!!, it.str("movement_id")!!, it.str("slip_no") ?: "", it.str("note") ?: "")
    }

    fun evidenceCount(movementId: String): Int = readableDatabase.rawQuery("SELECT count(*) FROM evidence WHERE movement_id=?",
        arrayOf(movementId)).use { if (it.moveToFirst()) it.getInt(0) else 0 }

    fun saveEvidence(id: String, movementId: String, photoPath: String, note: String, time: Long, upload: JSONObject) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.insertOrThrow("evidence", null, ContentValues().apply {
                put("id", id); put("movement_id", movementId); put("photo_path", photoPath); put("photo_pending", 1)
                put("note", note); put("occurred_at", time)
            })
            outbox(db, id, "evidence", upload)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Photos added later whose record the server already accepted. */
    fun evidencePhotosToUpload(): List<Pair<String, String?>> = query(
        "SELECT id, photo_path FROM evidence WHERE photo_pending=1 AND id NOT IN (SELECT id FROM outbox)") {
        Pair(it.str("id")!!, it.str("photo_path"))
    }

    fun markEvidencePhotoUploaded(id: String) {
        writableDatabase.execSQL("UPDATE evidence SET photo_pending=0 WHERE id=?", arrayOf(id))
    }

    fun meters(storeId: String, limit: Int = 20): List<MeterInfo> =
        query("SELECT * FROM meter WHERE store_id=? AND pending<>2 ORDER BY occurred_at DESC LIMIT $limit", arrayOf(storeId)) {
            MeterInfo(it.str("id")!!, it.str("store_id")!!, it.long("reading_ml") ?: 0, it.long("occurred_at") ?: 0,
                it.str("note") ?: "", (it.long("pending") ?: 0).toInt())
        }

    fun saveMeter(r: MeterInfo, upload: JSONObject) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.insertOrThrow("meter", null, ContentValues().apply {
                put("id", r.id); put("store_id", r.storeId); put("reading_ml", r.readingMl); put("occurred_at", r.occurredAt)
                put("note", r.note); put("pending", 1)
            })
            outbox(db, r.id, "meter", upload)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun corrections(movementId: String): List<CorrectionInfo> =
        query("SELECT * FROM correction WHERE movement_id=? ORDER BY rowid DESC", arrayOf(movementId)) {
            CorrectionInfo(it.str("id")!!, it.str("movement_id")!!, it.long("proposed_ml") ?: 0, it.str("reason") ?: "",
                it.str("status") ?: "open", it.str("decision_note") ?: "", it.flag("pending"))
        }

    fun counts(): List<CountInfo> = query("SELECT * FROM stock_count ORDER BY occurred_at DESC LIMIT 20") {
        CountInfo(it.str("id")!!, it.str("slip_no")!!, it.long("expected_ml") ?: 0, it.long("counted_ml") ?: 0,
            it.str("status") ?: "open", it.long("occurred_at") ?: 0, it.flag("pending"))
    }

    // ---------------------------------------------------------------- saving on the tablet

    fun saveMovement(m: Movement, upload: JSONObject) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.insertOrThrow("movement", null, ContentValues().apply {
                put("id", m.id); put("kind", m.kind); put("slip_no", m.slipNo); put("dest_type", m.destType); put("asset_id", m.assetId)
                put("asset_plate", m.assetPlate); put("asset_kind", m.assetKind); put("asset_ownership", m.assetOwnership)
                put("site_code", m.siteCode); put("station_id", m.stationId); put("station_name", m.stationName)
                put("litres_ml", m.litresMl); put("store_delta_ml", m.storeDeltaMl); put("expected_ml", m.expectedMl)
                put("authorised_ml", m.authorisedMl); put("reference", m.reference); put("reading", m.reading); put("note", m.note)
                put("scan_method", m.scanMethod); put("plate_mismatch", if (m.plateMismatch) 1 else 0); put("recorded_by", m.recordedBy)
                put("recorded_by_name", m.recordedByName); put("occurred_at", m.occurredAt); put("erp_status", m.erpStatus)
                put("has_photo", 0); put("pending", 1); put("photo_path", m.photoPath); put("photo_pending", if (m.photoPath != null) 1 else 0)
                put("requested_by_name", m.requestedByName); put("requested_by_title", m.requestedByTitle)
                put("certified_by_name", m.certifiedByName); put("certified_by_title", m.certifiedByTitle); put("signed_roles", m.signedRoles)
                put("amount_cents", m.amountCents); put("receipt_date", m.receiptDate); put("receipt_plate", m.receiptPlate)
                put("read_litres_ml", m.readLitresMl); put("read_reference", m.readReference); put("no_photo_reason", m.noPhotoReason)
                put("photo_fingerprint", m.photoFingerprint); put("store_id", m.storeId); put("purchase_id", m.purchaseId)
                put("dest_store_id", m.destStoreId)
                put("barrel_count", m.barrelCount); put("barrel_size_ml", m.barrelSizeMl); put("seal_from", m.sealFrom); put("seal_to", m.sealTo)
            })
            outbox(db, m.id, "movement", upload)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun saveCount(c: CountInfo, upload: JSONObject) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.insertOrThrow("stock_count", null, ContentValues().apply {
                put("id", c.id); put("slip_no", c.slipNo); put("expected_ml", c.expectedMl); put("counted_ml", c.countedMl)
                put("status", "open"); put("occurred_at", c.occurredAt); put("pending", 1)
            })
            outbox(db, c.id, "count", upload)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun saveCorrection(c: CorrectionInfo, upload: JSONObject) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.insertOrThrow("correction", null, ContentValues().apply {
                put("id", c.id); put("movement_id", c.movementId); put("proposed_ml", c.proposedMl); put("reason", c.reason)
                put("status", "open"); put("decision_note", ""); put("pending", 1)
            })
            outbox(db, c.id, "correction", upload)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun saveReprint(id: String, upload: JSONObject) = outbox(writableDatabase, id, "reprint", upload)

    private fun outbox(db: SQLiteDatabase, id: String, type: String, json: JSONObject) {
        db.insertOrThrow("outbox", null, ContentValues().apply {
            put("id", id); put("type", type); put("json", json.toString()); put("created_at", System.currentTimeMillis())
        })
    }

    // ---------------------------------------------------------------- upload bookkeeping

    fun outboxItems(limit: Int = 200): List<Pair<String, JSONObject>> =
        query("SELECT type, json FROM outbox ORDER BY created_at LIMIT $limit") { Pair(it.str("type")!!, JSONObject(it.str("json")!!)) }

    fun outboxCount(): Int = readableDatabase.rawQuery("SELECT count(*) FROM outbox", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }

    fun refusedCount(): Int = readableDatabase.rawQuery("SELECT count(*) FROM movement WHERE pending=2", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }

    fun markAccepted(ids: Collection<String>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (id in ids) {
                db.delete("outbox", "id=?", arrayOf(id))
                db.execSQL("UPDATE movement SET pending=0, upload_error=NULL WHERE id=? AND pending=1", arrayOf(id))
                db.execSQL("UPDATE stock_count SET pending=0 WHERE id=?", arrayOf(id))
                db.execSQL("UPDATE correction SET pending=0 WHERE id=?", arrayOf(id))
                db.execSQL("UPDATE meter SET pending=0 WHERE id=?", arrayOf(id))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** The server refused it for good (for example a slip number already used). It stays visible, out of stock. */
    fun markRefused(id: String, reason: String) {
        val db = writableDatabase
        db.delete("outbox", "id=?", arrayOf(id))
        db.execSQL("UPDATE movement SET pending=2, upload_error=? WHERE id=?", arrayOf(reason, id))
        db.execSQL("UPDATE stock_count SET pending=2, status='refused' WHERE id=?", arrayOf(id))
        db.execSQL("UPDATE correction SET pending=2, status='refused', decision_note=? WHERE id=?", arrayOf(reason, id))
        db.execSQL("UPDATE meter SET pending=2 WHERE id=?", arrayOf(id))
    }

    fun photosToUpload(): List<Movement> = query("SELECT * FROM movement WHERE photo_pending=1 AND pending=0", map = ::toMovement)

    fun markPhotoUploaded(id: String) {
        writableDatabase.execSQL("UPDATE movement SET photo_pending=0, has_photo=1 WHERE id=?", arrayOf(id))
    }
}
