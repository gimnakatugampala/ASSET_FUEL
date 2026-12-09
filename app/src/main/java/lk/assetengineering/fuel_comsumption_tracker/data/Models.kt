package lk.assetengineering.fuel_comsumption_tracker.data

data class StoreInfo(
    val id: String, val code: String, val name: String, val locationCode: String,
    val locationName: String, val fuel: String, val capacityMl: Long?, val stockMl: Long,
    /** The pump on this tank has a litre meter the storekeeper reads at the start and end of the day. */
    val hasMeter: Boolean = false,
    /** disposable, litres (counted in litres only) or tracked (each barrel has a QR label and a status). */
    val barrelMode: String = "litres",
)

/** A reusable barrel with its own QR label. Its status never changes fuel stock. */
data class BarrelInfo(val id: String, val code: String, val storeId: String, val status: String, val siteCode: String?) {
    val active get() = status != "lost" && status != "disposed"
}

object BarrelStatus {
    val choices = listOf("at_station" to "At the station", "in_transit" to "On the way", "at_site" to "At a site",
        "in_use" to "In use", "empty" to "Empty", "lost" to "Lost")
    fun label(status: String): String = choices.firstOrNull { it.first == status }?.second
        ?: if (status == "disposed") "Disposed" else status
}

/** The admin asked for a (clearer) photo of a saved slip. */
data class PhotoRequest(val id: String, val movementId: String, val slipNo: String, val note: String)

/** Fuel bought into barrels as one batch: how many barrels, their size, and the numbered seals put on them. */
data class BarrelBatch(val count: Int, val sizeMl: Long, val sealFrom: String, val sealTo: String) {
    val capacityMl get() = count * sizeMl
}

/** What the storekeeper found when a barrel batch arrived: barrels counted, seals intact, and dip checks (seal to litres). */
data class BarrelArrival(val barrels: Int, val sealsOk: Boolean, val sealNote: String, val dips: List<Pair<String, Long>>)

/** An open Business Central purchase order line for diesel: a delivery the office is expecting. */
data class PurchaseOrder(val id: String, val documentNo: String, val storeId: String?, val outstandingMl: Long,
                         val expectedDate: String, val vendor: String)

/** A pump meter reading of one tank. */
data class MeterInfo(val id: String, val storeId: String, val readingMl: Long, val occurredAt: Long, val note: String, val pending: Int)

data class Asset(
    val id: String, val code: String, val kind: String, val plate: String, val plateDigits: String,
    val assetType: String, val ownership: String, val rentalSupplier: String, val tankMl: Long?, val active: Boolean,
) {
    val isMachine get() = kind == "machine"
    val isRented get() = ownership == "rented"
}

data class Site(val code: String, val name: String, val active: Boolean, val receivesBarrels: Boolean)

data class Station(val id: String, val name: String, val branch: String, val active: Boolean) {
    val label get() = if (branch.isBlank()) name else "$name, $branch"
}

data class Keeper(val id: String, val name: String, val pinHash: String?, val active: Boolean)

/** pending: 1 = waiting to upload, 0 = on the server, 2 = the server refused it. */
data class Movement(
    val id: String, val kind: String, val slipNo: String, val destType: String?, val assetId: String?,
    val assetPlate: String?, val assetKind: String?, val assetOwnership: String?, val siteCode: String?,
    val stationId: String?, val stationName: String?, val litresMl: Long, val storeDeltaMl: Long,
    val expectedMl: Long?, val authorisedMl: Long?, val reference: String, val reading: String, val note: String,
    val scanMethod: String, val plateMismatch: Boolean, val recordedBy: String?, val recordedByName: String?,
    val occurredAt: Long, val erpStatus: String, val hasPhoto: Boolean, val pending: Int, val uploadError: String?,
    val photoPath: String?, val photoPending: Boolean,
    // The sign-off boxes of the paper note. "Requested" is the driver, or whoever collects or delivers.
    val requestedByName: String = "", val requestedByTitle: String = "",
    val certifiedByName: String = "", val certifiedByTitle: String = "",
    val signedRoles: String = "",
    // Station receipt or delivery note: what was saved, what the camera read, and the photo's fingerprint.
    val amountCents: Long? = null, val receiptDate: String = "", val receiptPlate: String = "",
    val readLitresMl: Long? = null, val readReference: String = "", val noPhotoReason: String = "",
    val photoFingerprint: String = "",
    /** The store the entry belongs to; for a purchase, the store the fuel is going to. */
    val storeId: String? = null,
    /** On a receipt: the purchase or transfer in transit that arrived. */
    val purchaseId: String? = null,
    /** On a transfer: the store the fuel is sent to. */
    val destStoreId: String? = null,
    /** Fuel bought into barrels: the batch that left the station, with its numbered seals. */
    val barrelCount: Int? = null, val barrelSizeMl: Long? = null, val sealFrom: String = "", val sealTo: String = "",
) {
    val isBarrelBatch get() = kind == "purchase" && (barrelCount ?: 0) > 0

    /** The store fuel in transit is going to: a purchase is kept under it, a transfer names it. */
    val goingTo: String? get() = if (kind == "transfer") destStoreId else storeId

    fun signed(role: String): Boolean = role in signedRoles.split(",")

    val target: String
        get() = assetPlate ?: siteCode?.let { "Site $it" } ?: ""
    val title: String
        get() = when (kind) {
            "issue" -> "GOODS ISSUED NOTE"
            "receipt" -> "GOODS RECEIVED NOTE"
            "outside" -> "OUTSIDE STATION FUEL"
            "purchase" -> "FUEL PURCHASE - IN TRANSIT"
            "transfer" -> "FUEL TRANSFER NOTE"
            "opening" -> "OPENING STOCK"
            else -> "STOCK ADJUSTMENT"
        }
}

data class CorrectionInfo(val id: String, val movementId: String, val proposedMl: Long, val reason: String, val status: String, val decisionNote: String, val pending: Boolean)

data class CountInfo(val id: String, val slipNo: String, val expectedMl: Long, val countedMl: Long, val status: String, val occurredAt: Long, val pending: Boolean)

data class SyncState(
    val lastOkAt: Long = 0, val lastError: String = "", val waiting: Int = 0, val refused: Int = 0, val running: Boolean = false,
)

/** Signatures drawn on the tablet before a slip is saved (PNG bytes) and the names typed beside them. */
class Signoff(
    val requestedName: String, val requestedTitle: String, val requested: ByteArray?,
    val issued: ByteArray?,
    val certifiedName: String = "", val certifiedTitle: String = "", val certified: ByteArray? = null,
) {
    val images: Map<String, ByteArray>
        get() = listOfNotNull(requested?.let { "requested" to it }, issued?.let { "issued" to it },
            certified?.let { "certified" to it }).toMap()

    companion object {
        val NONE = Signoff("", "", null, null)
    }
}

/** A store fuel can be sent to, for purchases into barrels. */
data class StoreRef(val id: String, val code: String, val name: String)

/** The evidence behind a station receipt or delivery note entry. */
class Evidence(
    val amountCents: Long? = null,
    val receiptDate: String = "",
    val receiptPlate: String = "",
    val readLitresMl: Long? = null,
    val readReference: String = "",
    val readAmountCents: Long? = null,
    val ocrText: String = "",
    val noPhotoReason: String = "",
    val fingerprint: String = "",
) {
    companion object {
        val NONE = Evidence()
    }
}
