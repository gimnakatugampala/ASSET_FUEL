package lk.assetengineering.fuel_comsumption_tracker.data

import lk.assetengineering.fuel_comsumption_tracker.R
import lk.assetengineering.fuel_comsumption_tracker.ui.Lang
import android.content.Context
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import lk.assetengineering.fuel_comsumption_tracker.core.Fuel
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Everything the screens need: who is signed in, this store, the register, saving entries
 * and keeping them in step with the server. Saving never waits for the network.
 */
class Tablet private constructor(context: Context) {
    companion object {
        @Volatile private var instance: Tablet? = null

        /** One per app process, so the signed-in storekeeper survives screen rotation. */
        fun get(context: Context): Tablet = instance ?: synchronized(this) {
            instance ?: Tablet(context.applicationContext).also { instance = it }
        }
    }

    private val app: Context = context.applicationContext
    val db = LocalStore(context.applicationContext)
    private val files = context.applicationContext.filesDir
    private val syncLock = Mutex()

    /** Bumped after every change, so screens read the database again. */
    var version by mutableIntStateOf(0)
        private set
    var store by mutableStateOf(loadStore())
        private set
    /** Every tank at this location; the tablet's own tank first. One tablet issues from all of them. */
    var tanks by mutableStateOf(loadTanks())
        private set
    private var tankId by mutableStateOf(db.get("tank_id"))
    /** The tank fuel is given from, added to and counted in right now. */
    val tank: StoreInfo? get() = tanks.firstOrNull { it.id == tankId } ?: tanks.firstOrNull() ?: store
    val manyTanks: Boolean get() = tanks.size > 1
    var keeper by mutableStateOf<Keeper?>(null)
        private set
    var sync by mutableStateOf(SyncState())
        private set
    /** True between enrolment and "Start the fuel desk", so the supervisor sees which store this is. */
    var justEnrolled by mutableStateOf(false)

    val enrolled get() = store != null && db.get("token") != null
    val serverUrl get() = db.get("server_url") ?: ""
    private val letter get() = db.get("letter") ?: "A"

    private fun changed() { version++ }

    private fun loadStore(): StoreInfo? = db.get("store")?.let { storeFrom(JSONObject(it)) }

    private fun storeFrom(s: JSONObject) = StoreInfo(
        s.getString("id"), s.getString("code"), s.optString("name"), s.optString("location_code"),
        s.optString("location_name"), s.optString("fuel", "Diesel"),
        if (s.isNull("capacity_ml")) null else s.getLong("capacity_ml"), s.optLong("stock_ml"), s.optBoolean("has_meter"),
        s.optString("barrel_mode", "litres"),
    )

    private fun loadTanks(): List<StoreInfo> {
        val list = db.get("tanks")?.let { JSONArray(it) }?.let { a -> (0 until a.length()).map { storeFrom(a.getJSONObject(it)) } }
        return if (list.isNullOrEmpty()) listOfNotNull(loadStore()) else list
    }

    fun chooseTank(id: String) {
        db.set("tank_id", id)
        tankId = id
        changed()
    }

    /** A tank QR label reads "TANK:<code>". */
    fun tankFromQr(code: String): StoreInfo? =
        if (code.startsWith("TANK:")) tanks.firstOrNull { it.code.equals(code.removePrefix("TANK:").trim(), true) } else null

    /** The tank a slip belongs to, for printing. Older slips with no tank are the tablet's own tank. */
    fun tankOf(m: Movement): StoreInfo? = if (m.kind == "purchase") store else tanks.firstOrNull { it.id == m.storeId } ?: store

    /** Recorded stock of a tank: the server's figure plus entries still waiting on this tablet. */
    fun stockMl(t: StoreInfo? = tank): Long {
        if (t == null) return 0
        return t.stockMl + db.pendingStoreDeltaMl(t.id, store?.id ?: t.id)
    }

    /** Tablet time corrected by the server clock, so a wrong tablet clock does not spoil slips. */
    fun now(): Long = System.currentTimeMillis() + db.getLong("clock_offset")

    /** How many barrels to dip-check when a barrel batch arrives (admin setting). */
    fun dipChecks(): Int = db.get("dip_checks")?.toIntOrNull()?.coerceIn(0, 10) ?: 3

    fun quickLitres(): List<Int> = (db.get("quick_litres") ?: "20,40,60,80,100,200")
        .split(",").mapNotNull { it.trim().toDoubleOrNull()?.toInt() }.filter { it > 0 }.take(8)

    fun issueLimitMl(asset: Asset): Long =
        asset.tankMl ?: ((db.get(if (asset.isMachine) "max_issue_l_machine" else "max_issue_l_vehicle")?.toDoubleOrNull()
            ?: if (asset.isMachine) 600.0 else 400.0) * 1000).toLong()

    // ---------------------------------------------------------------- setup and sign-in

    suspend fun enroll(url: String, code: String, deviceName: String): StoreInfo = withContext(Dispatchers.IO) {
        val clean = Fuel.serverUrl(url)
        val reply = ServerApi(clean, null).post("/enroll", JSONObject().put("code", code.trim().uppercase()).put("device_name", deviceName))
        db.reset()
        db.set("server_url", clean)
        db.set("token", reply.getString("token"))
        db.set("device_id", reply.getString("device_id"))
        db.set("letter", reply.getString("letter"))
        db.set("store", reply.getJSONObject("store").toString())
        withContext(Dispatchers.Main) { justEnrolled = true; store = loadStore(); tanks = loadTanks(); tankId = null; keeper = null; changed() }
        try { syncNow() } catch (error: Exception) { /* the first sync is retried by the timer */ }
        store!!
    }

    suspend fun checkPin(k: Keeper, pin: String): Boolean = withContext(Dispatchers.Default) { Fuel.verifyPin(pin, k.pinHash) }

    fun signIn(k: Keeper) { keeper = k; db.set("signed_in_at", System.currentTimeMillis().toString()) }

    fun signOut() { keeper = null }

    // ---------------------------------------------------------------- saving entries

    /** Slip numbers run on per tank, so each tank's slips have no gaps. The tablet's own tank keeps its old series. */
    private fun nextSlip(kind: String, t: StoreInfo? = tank): String {
        val own = t == null || t.id == store?.id
        val code = (t ?: store!!).code
        return Fuel.slipNo(kind, code, letter, db.nextNumber(if (own) kind else "$kind:$code"))
    }

    private fun currentTank(): StoreInfo = tank ?: store!!

    private fun base(kind: String, id: String, slip: String, litresMl: Long, time: Long): JSONObject = JSONObject()
        .put("id", id).put("kind", kind).put("slip_no", slip).put("occurred_at", time).put("litres_ml", litresMl)
        .put("recorded_by", keeper?.id)

    fun giveToAsset(asset: Asset, litresMl: Long, reading: String, scanMethod: String, signoff: Signoff, workSite: String? = null): Movement {
        val t = currentTank()
        val id = Fuel.newId(); val time = now(); val slip = nextSlip("issue", t)
        val draft = Movement(id, "issue", slip, "asset", asset.id, asset.plate, asset.kind, asset.ownership, null, null, null,
            litresMl, -litresMl, null, null, "", reading.trim(), "", scanMethod, false, keeper?.id, keeper?.name, time,
            "pending", false, 1, null, null, false, storeId = t.id)
        val m = saveSigned(draft, signoff, base("issue", id, slip, litresMl, time).put("dest_type", "asset").put("asset_id", asset.id)
            .put("store_id", t.id)
            .put("reading", reading.trim()).put("scan_method", scanMethod).put("work_site_code", workSite ?: JSONObject.NULL))
        changed()
        return m
    }

    fun giveToSite(site: Site, litresMl: Long, note: String, signoff: Signoff): Movement {
        val t = currentTank()
        val id = Fuel.newId(); val time = now(); val slip = nextSlip("issue", t)
        val draft = Movement(id, "issue", slip, "site", null, null, null, null, site.code, null, null, litresMl, -litresMl,
            null, null, "", "", note.trim(), "list", false, keeper?.id, keeper?.name, time, "pending", false, 1, null, null, false,
            storeId = t.id)
        val m = saveSigned(draft, signoff, base("issue", id, slip, litresMl, time).put("dest_type", "site").put("dest_location_code", site.code)
            .put("store_id", t.id)
            .put("note", note.trim()).put("scan_method", "list"))
        changed()
        return m
    }

    fun receive(litresMl: Long, expectedMl: Long?, reference: String, photo: File?, signoff: Signoff,
                evidence: Evidence = Evidence.NONE, purchase: Movement? = null, arrival: BarrelArrival? = null): Movement {
        // A purchase or transfer is received into the tank it was sent to.
        val t = purchase?.goingTo?.let { p -> tanks.firstOrNull { it.id == p } } ?: currentTank()
        val id = Fuel.newId(); val time = now(); val slip = nextSlip("receipt", t)
        val draft = Movement(id, "receipt", slip, null, null, null, null, null, null, null, null, litresMl, litresMl, expectedMl,
            null, reference.trim(), "", "", "", false, keeper?.id, keeper?.name, time, "pending", false, 1, null, photo?.path, false,
            storeId = t.id)
        val m = saveSigned(draft.copy(purchaseId = purchase?.id), signoff, base("receipt", id, slip, litresMl, time).put("store_id", t.id)
            .put("reference", reference.trim()).put("expected_ml", expectedMl ?: JSONObject.NULL)
            .put("purchase_id", purchase?.id ?: JSONObject.NULL).also { up ->
                if (arrival != null) up.put("barrels_arrived", arrival.barrels).put("seals_ok", arrival.sealsOk)
                    .put("seal_note", arrival.sealNote.trim())
                    .put("dips", JSONArray(arrival.dips.map { (seal, ml) -> JSONObject().put("seal", seal).put("litres_ml", ml) }))
            }, evidence)
        changed()
        return m
    }

    fun outside(asset: Asset, station: Station, litresMl: Long, authorisedMl: Long?, receiptNo: String, reading: String,
                plateMismatch: Boolean, scanMethod: String, photo: File?, signoff: Signoff, evidence: Evidence = Evidence.NONE): Movement {
        val id = Fuel.newId(); val time = now(); val slip = nextSlip("outside")
        val draft = Movement(id, "outside", slip, "asset", asset.id, asset.plate, asset.kind, asset.ownership, null, station.id,
            station.label, litresMl, 0, null, authorisedMl, receiptNo.trim(), reading.trim(), "", scanMethod, plateMismatch,
            keeper?.id, keeper?.name, time, "pending", false, 1, null, photo?.path, false)
        val m = saveSigned(draft, signoff, base("outside", id, slip, litresMl, time).put("asset_id", asset.id).put("station_id", station.id)
            .put("reference", receiptNo.trim()).put("reading", reading.trim()).put("authorised_ml", authorisedMl ?: JSONObject.NULL)
            .put("plate_mismatch", plateMismatch).put("scan_method", scanMethod), evidence)
        changed()
        return m
    }

    private fun saveSigned(draft: Movement, signoff: Signoff, upload: JSONObject, evidence: Evidence = Evidence.NONE): Movement {
        val images = signoff.images
        upload.put("amount_cents", evidence.amountCents ?: JSONObject.NULL).put("receipt_date", evidence.receiptDate.trim())
            .put("receipt_plate", evidence.receiptPlate.trim()).put("read_litres_ml", evidence.readLitresMl ?: JSONObject.NULL)
            .put("read_reference", evidence.readReference).put("read_amount_cents", evidence.readAmountCents ?: JSONObject.NULL)
            .put("ocr_text", evidence.ocrText.take(4000)).put("no_photo_reason", evidence.noPhotoReason.trim())
            .put("photo_fingerprint", evidence.fingerprint)
        val encoded = JSONObject()
        for ((role, png) in images) {
            signatureFile(draft.id, role).writeBytes(png)
            encoded.put(role, Base64.encodeToString(png, Base64.NO_WRAP))
        }
        upload.put("requested_by_name", signoff.requestedName.trim()).put("requested_by_title", signoff.requestedTitle.trim())
            .put("certified_by_name", signoff.certifiedName.trim()).put("certified_by_title", signoff.certifiedTitle.trim())
            .put("signatures", encoded)
        val m = draft.copy(requestedByName = signoff.requestedName.trim(), requestedByTitle = signoff.requestedTitle.trim(),
            certifiedByName = signoff.certifiedName.trim(), certifiedByTitle = signoff.certifiedTitle.trim(),
            signedRoles = listOf("requested", "issued", "certified").filter { it in images }.joinToString(","),
            amountCents = evidence.amountCents, receiptDate = evidence.receiptDate.trim(), receiptPlate = evidence.receiptPlate.trim(),
            readLitresMl = evidence.readLitresMl, readReference = evidence.readReference, noPhotoReason = evidence.noPhotoReason.trim(),
            photoFingerprint = evidence.fingerprint, storeId = draft.storeId ?: store?.id)
        db.saveMovement(m, upload)
        return m
    }

    /** Where a signature drawn on this tablet is kept. Slips from other tablets have none here. */
    fun signatureFile(movementId: String, role: String): File =
        File(files, "signatures").apply { mkdirs() }.let { File(it, "$movementId-$role.png") }

    fun companyName(): String = db.get("slip_company_name") ?: "ASSET ENGINEERING (PRIVATE) LIMITED"
    fun companyAddress(): String = db.get("slip_company_address") ?: "No.34, Ward Place, Colombo 07, Sri Lanka."

    /** Fuel bought at a station into barrels for a store. It is in transit, not in stock, until that store receives it. */
    fun purchase(station: Station, destination: StoreRef, litresMl: Long, receiptNo: String, note: String, photo: File?,
                 signoff: Signoff, evidence: Evidence, batch: BarrelBatch? = null): Movement {
        val id = Fuel.newId(); val time = now(); val slip = nextSlip("purchase")
        val draft = Movement(id, "purchase", slip, null, null, null, null, null, null, station.id, station.label, litresMl, 0,
            null, null, receiptNo.trim(), "", note.trim(), "", false, keeper?.id, keeper?.name, time, "not_needed", false, 1, null,
            photo?.path, false, storeId = destination.id, barrelCount = batch?.count, barrelSizeMl = batch?.sizeMl,
            sealFrom = batch?.sealFrom?.trim()?.uppercase() ?: "", sealTo = batch?.sealTo?.trim()?.uppercase() ?: "")
        val upload = base("purchase", id, slip, litresMl, time).put("station_id", station.id)
            .put("reference", receiptNo.trim()).put("note", note.trim()).put("dest_store_id", destination.id)
        if (batch != null) upload.put("barrel_count", batch.count).put("barrel_size_ml", batch.sizeMl)
            .put("seal_from", draft.sealFrom).put("seal_to", draft.sealTo)
        val m = saveSigned(draft, signoff, upload, evidence)
        changed()
        return m
    }

    /** Fuel sent from the current tank to another store. It leaves this tank now and is on the way until received. */
    fun transfer(destination: StoreRef, litresMl: Long, note: String, signoff: Signoff): Movement {
        val t = currentTank()
        val id = Fuel.newId(); val time = now(); val slip = nextSlip("transfer", t)
        val draft = Movement(id, "transfer", slip, "store", null, null, null, null, null, null, null, litresMl, -litresMl,
            null, null, "", "", note.trim(), "", false, keeper?.id, keeper?.name, time, "pending", false, 1, null, null, false,
            storeId = t.id, destStoreId = destination.id)
        val m = saveSigned(draft, signoff, base("transfer", id, slip, litresMl, time).put("store_id", t.id)
            .put("dest_store_id", destination.id).put("note", note.trim()))
        changed()
        return m
    }

    /** Stores fuel can be bought for; this tablet's store first. */
    fun stores(): List<StoreRef> {
        val own = store?.let { StoreRef(it.id, it.code, it.name) }
        val list = db.get("stores")?.let { JSONArray(it) }?.let { a ->
            (0 until a.length()).map { a.getJSONObject(it) }.filter { it.optBoolean("active", true) }
                .map { StoreRef(it.getString("id"), it.getString("code"), it.optString("name")) }
        } ?: emptyList()
        return listOfNotNull(own) + list.filter { it.id != own?.id }
    }

    fun storeCode(id: String?): String = stores().firstOrNull { it.id == id }?.code ?: ""

    /** A receipt number already saved on this tablet for the same station. The server checks all tablets. */
    fun receiptSeen(stationId: String, receiptNo: String): Movement? = db.movements(500).firstOrNull {
        (it.kind == "outside" || it.kind == "purchase") && it.pending != 2 && it.stationId == stationId &&
            it.reference.equals(receiptNo.trim(), true)
    }

    fun count(countedMl: Long, note: String): CountInfo {
        val t = currentTank()
        val id = Fuel.newId(); val time = now(); val slip = nextSlip("count", t)
        val expected = stockMl(t)
        val c = CountInfo(id, slip, expected, countedMl, "open", time, true)
        db.saveCount(c, JSONObject().put("id", id).put("slip_no", slip).put("occurred_at", time).put("expected_ml", expected)
            .put("counted_ml", countedMl).put("note", note.trim()).put("recorded_by", keeper?.id).put("store_id", t.id))
        changed()
        return c
    }

    // ---------------------------------------------------------------- barrels

    /** True when a tank at this location tracks each barrel by its QR label. */
    val tracksBarrels: Boolean get() = tanks.any { it.barrelMode == "tracked" }

    fun barrels(): List<BarrelInfo> = db.barrels().filter { b -> tanks.any { it.id == b.storeId } }

    /** A barrel QR label reads AF-B-000042. */
    fun barrelFromQr(code: String): BarrelInfo? = if (code.startsWith("AF-B-")) db.barrelByCode(code) else null

    fun setBarrelStatus(b: BarrelInfo, status: String, siteCode: String?, note: String) {
        val id = Fuel.newId()
        db.saveBarrelEvent(id, b.id, status, siteCode, JSONObject().put("id", id).put("barrel_id", b.id).put("status", status)
            .put("site_code", siteCode ?: JSONObject.NULL).put("note", note.trim()).put("occurred_at", now())
            .put("recorded_by", keeper?.id))
        changed()
    }

    // ---------------------------------------------------------------- pump meters

    fun meterTanks(): List<StoreInfo> = tanks.filter { it.hasMeter }

    fun lastMeter(t: StoreInfo): MeterInfo? = db.meters(t.id, 1).firstOrNull()

    /** Litres on issue slips from a tank since a time, including slips still waiting on this tablet. */
    fun issuedSinceMl(t: StoreInfo, since: Long): Long = db.issuedSinceMl(t.id, store?.id ?: t.id, since)

    /** Start of day reading missing, or (after 4 pm) the end of day reading. */
    fun meterDue(t: StoreInfo): String? {
        if (!t.hasMeter) return null
        val now = now()
        val today = db.meters(t.id, 10).filter { Fuel.sameDay(it.occurredAt, now) }
        return when {
            today.isEmpty() -> "Start of day"
            today.size == 1 && Fuel.hourOf(now) >= 16 -> "End of day"
            else -> null
        }
    }

    fun readMeter(t: StoreInfo, readingMl: Long, note: String): MeterInfo {
        val id = Fuel.newId(); val time = now()
        val r = MeterInfo(id, t.id, readingMl, time, note.trim(), 1)
        db.saveMeter(r, JSONObject().put("id", id).put("store_id", t.id).put("reading_ml", readingMl).put("occurred_at", time)
            .put("note", note.trim()).put("recorded_by", keeper?.id))
        changed()
        return r
    }

    fun askToFix(m: Movement, proposedMl: Long, reason: String) {
        val id = Fuel.newId()
        db.saveCorrection(CorrectionInfo(id, m.id, proposedMl, reason.trim(), "open", "", true), JSONObject()
            .put("id", id).put("movement_id", m.id).put("proposed_ml", proposedMl).put("reason", reason.trim())
            .put("requested_at", now()).put("recorded_by", keeper?.id))
        changed()
    }

    fun noteReprint(m: Movement) {
        val id = Fuel.newId()
        db.saveReprint(id, JSONObject().put("id", id).put("slip_no", m.slipNo).put("occurred_at", now()).put("recorded_by", keeper?.id))
    }

    // ---------------------------------------------------------------- sync

    suspend fun syncNow() {
        if (!enrolled) return
        syncLock.withLock {
            withContext(Dispatchers.Main) { sync = sync.copy(running = true) }
            var error = ""
            try {
                withContext(Dispatchers.IO) { syncRounds() }
            } catch (e: ServerError) {
                error = when (e.status) {
                    401 -> Lang.str(app, R.string.sync_switched_off)
                    0 -> Lang.str(app, R.string.sync_no_connection)
                    else -> e.message ?: Lang.str(app, R.string.sync_failed)
                }
            } catch (e: Exception) {
                error = Lang.str(app, R.string.sync_failed) + " (${e.javaClass.simpleName})"
            }
            withContext(Dispatchers.Main) {
                store = loadStore()
                tanks = loadTanks()
                sync = SyncState(
                    lastOkAt = if (error.isEmpty()) System.currentTimeMillis() else sync.lastOkAt,
                    lastError = error, waiting = db.outboxCount(), refused = db.refusedCount(), running = false,
                )
                // A storekeeper switched off or moved elsewhere is signed out at once.
                keeper?.let { k -> if (db.keepers().none { it.id == k.id }) keeper = null }
                changed()
            }
        }
    }

    private fun syncRounds() {
        val api = ServerApi(serverUrl, db.get("token"))
        var rounds = 0
        do {
            val items = db.outboxItems(200)
            val body = JSONObject().put("cursor", db.getLong("cursor"))
            val groups = mapOf("movement" to "movements", "count" to "counts", "correction" to "corrections", "reprint" to "reprints",
                "meter" to "meters", "barrel_event" to "barrel_events", "evidence" to "evidence")
            for ((type, key) in groups) {
                val list = JSONArray()
                items.filter { it.first == type }.take(if (type == "movement" || type == "reprint") 200 else 50).forEach { list.put(it.second) }
                body.put(key, list)
            }
            val sentAt = System.currentTimeMillis()
            val reply = api.post("/sync", body)
            val receivedAt = System.currentTimeMillis()
            val serverTime = reply.optLong("server_time")
            if (serverTime > 0) db.set("clock_offset", (serverTime - (sentAt + receivedAt) / 2).toString())
            val accepted = reply.getJSONArray("accepted")
            db.markAccepted((0 until accepted.length()).map { accepted.getString(it) })
            val rejected = reply.getJSONArray("rejected")
            for (i in 0 until rejected.length()) {
                val r = rejected.getJSONObject(i)
                db.markRefused(r.getString("id"), r.optString("reason"))
            }
            db.applyServer(reply)
            db.set("store", reply.getJSONObject("store").toString())
            reply.optJSONArray("stores")?.let { db.set("stores", it.toString()) }
            reply.optJSONArray("tanks")?.let { db.set("tanks", it.toString()) }
            reply.optJSONObject("settings")?.let { s -> s.keys().forEach { key -> db.set(key, s.optString(key)) } }
            db.set("cursor", reply.optLong("cursor").toString())
            rounds++
        } while ((reply.optBoolean("more") || db.outboxCount() > 0 && items.size >= 200) && rounds < 20)
        for (m in db.photosToUpload()) {
            val file = m.photoPath?.let { File(it) }
            if (file == null || !file.exists()) { db.markPhotoUploaded(m.id); continue }
            try {
                api.putJpeg("/movements/${m.id}/photo", file.readBytes())
                db.markPhotoUploaded(m.id)
            } catch (e: ServerError) {
                if (e.status in 400..499 && e.status != 401) db.markPhotoUploaded(m.id) else throw e
            }
        }
        uploadEvidencePhotos(api)
    }

    private fun uploadEvidencePhotos(api: ServerApi) {
        for ((id, path) in db.evidencePhotosToUpload()) {
            val file = path?.let { File(it) }
            if (file == null || !file.exists()) { db.markEvidencePhotoUploaded(id); continue }
            try {
                api.putJpeg("/evidence/$id/photo", file.readBytes())
                db.markEvidencePhotoUploaded(id)
            } catch (e: ServerError) {
                if (e.status in 400..499 && e.status != 401) db.markEvidencePhotoUploaded(id) else throw e
            }
        }
    }

    /**
     * A photo added to a saved slip: a clearer receipt, the receipt that was missing, or proof the admin asked for.
     * The slip, its first photo and its litres never change.
     */
    fun addEvidence(m: Movement, photo: File, fingerprint: String, read: Evidence, note: String) {
        val id = Fuel.newId(); val time = now()
        db.saveEvidence(id, m.id, photo.path, note.trim(), time, JSONObject().put("id", id).put("movement_id", m.id)
            .put("note", note.trim()).put("read_litres_ml", read.readLitresMl ?: JSONObject.NULL)
            .put("read_reference", read.readReference).put("read_amount_cents", read.readAmountCents ?: JSONObject.NULL)
            .put("ocr_text", read.ocrText.take(4000)).put("photo_fingerprint", fingerprint)
            .put("occurred_at", time).put("recorded_by", keeper?.id))
        changed()
    }

    /** Fuel history of one asset from the server (all stores), or this tablet's own records when offline. */
    suspend fun history(asset: Asset): Pair<List<Movement>, Boolean> = withContext(Dispatchers.IO) {
        try {
            val reply = ServerApi(serverUrl, db.get("token")).get("/assets/${asset.id}/history")
            val list = reply.getJSONArray("movements")
            val out = (0 until list.length()).map { i ->
                val j = list.getJSONObject(i)
                Movement(j.getString("id"), j.getString("kind"), j.getString("slip_no"), if (j.isNull("dest_type")) null else j.getString("dest_type"), asset.id, asset.plate,
                    asset.kind, asset.ownership, null, null, if (j.isNull("station_name")) null else j.getString("station_name"),
                    j.getLong("litres_ml"), j.optLong("store_delta_ml"), null, null, j.optString("reference"), j.optString("reading"),
                    j.optString("note"), j.optString("scan_method"), false, null,
                    if (j.isNull("recorded_by_name")) null else j.getString("recorded_by_name"), j.getLong("occurred_at"),
                    j.optString("erp_status"), j.optBoolean("has_photo"), 0, null, null, false)
            }
            Pair(out, true)
        } catch (e: Exception) {
            Pair(db.assetMovements(asset.id), false)
        }
    }

    fun photoFile(): File = File(files, "receipts").apply { mkdirs() }.let { File(it, "${Fuel.newId()}.jpg") }

    fun printerAddress(): String? = db.get("printer_address")
    fun printerName(): String? = db.get("printer_name")
    fun printerColumns(): Int = db.get("printer_columns")?.toIntOrNull() ?: 48
    fun setPrinter(address: String?, name: String?, columns: Int) {
        db.set("printer_address", address); db.set("printer_name", name); db.set("printer_columns", columns.toString()); changed()
    }

    fun forgetTablet() {
        db.reset()
        store = null
        tanks = emptyList()
        tankId = null
        keeper = null
        sync = SyncState()
        changed()
    }
}
