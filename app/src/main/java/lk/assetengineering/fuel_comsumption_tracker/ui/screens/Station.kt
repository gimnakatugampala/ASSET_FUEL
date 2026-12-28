package lk.assetengineering.fuel_comsumption_tracker.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import lk.assetengineering.fuel_comsumption_tracker.R
import lk.assetengineering.fuel_comsumption_tracker.core.Fuel
import lk.assetengineering.fuel_comsumption_tracker.core.ReceiptRead
import lk.assetengineering.fuel_comsumption_tracker.data.Asset
import lk.assetengineering.fuel_comsumption_tracker.data.BarrelArrival
import lk.assetengineering.fuel_comsumption_tracker.data.BarrelBatch
import lk.assetengineering.fuel_comsumption_tracker.data.Evidence
import lk.assetengineering.fuel_comsumption_tracker.data.Movement
import lk.assetengineering.fuel_comsumption_tracker.data.Station
import lk.assetengineering.fuel_comsumption_tracker.data.Tablet
import lk.assetengineering.fuel_comsumption_tracker.ui.*
import lk.assetengineering.fuel_comsumption_tracker.ui.theme.AF
import lk.assetengineering.fuel_comsumption_tracker.ui.theme.Gap

/** Station choice, shared by outside fills and purchases. */
@Composable
private fun StationList(stations: List<Station>, selected: String?, onPick: (String) -> Unit) {
    SectionTitle(stringResource(R.string.station_which))
    if (stations.isEmpty()) Banner(stringResource(R.string.station_none), Tone.Warn)
    for (s in stations) ListRow("station", s.label, selected = s.id == selected, onClick = { onPick(s.id) }) {}
}

/** "Rs 11,320.00" for the sign screen's detail lines. */
private fun rupeesLine(cents: Long?) = cents?.let { "Rs ${Fuel.rupees(it)}" }

// ---------------------------------------------------------------- Outside station: vehicle or barrels

@Composable
fun OutsideChoiceScreen(nav: Nav) {
    Screen(stringResource(R.string.outside_choice_heading), onBack = { nav.back() }, onHome = { nav.home() },
        context = stringResource(R.string.home_outside)) {
        val vehicle: @Composable (Modifier) -> Unit = { m ->
            BigChoice("truck", stringResource(R.string.outside_choice_vehicle), m, color = AF.Green, ink = Color.White) {
                nav.go(Route.Choose(Job.Outside))
            }
        }
        val barrels: @Composable (Modifier) -> Unit = { m ->
            BigChoice("barrel", stringResource(R.string.outside_choice_barrels), m, color = AF.Peach, ink = AF.PeachInk) { nav.go(Route.Purchase) }
        }
        if (LocalFit.current.wide) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(Gap.m)) {
            vehicle(Modifier.weight(1f).fillMaxHeight()); barrels(Modifier.weight(1f).fillMaxHeight())
        } else Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(Gap.m)) {
            vehicle(Modifier.fillMaxWidth().weight(1f)); barrels(Modifier.fillMaxWidth().weight(1f))
        }
    }
}

// ---------------------------------------------------------------- Forms asked one step at a time

/**
 * The steps of a longer job (photo, station, litres...), one on the screen at a time. Back goes to the step before,
 * and out of the job from the first one. A step that no longer applies falls back to the first.
 */
private class Steps(private val names: List<String>, private val at: MutableState<String>, private val leave: () -> Unit) {
    val now: String get() = if (at.value in names) at.value else names.first()
    val isFirst get() = now == names.first()
    val isLast get() = now == names.last()
    fun go(name: String) { at.value = name }
    fun next() { names.getOrNull(names.indexOf(now) + 1)?.let { at.value = it } }
    fun back() { if (isFirst) leave() else at.value = names[names.indexOf(now) - 1] }
}

@Composable
private fun rememberSteps(nav: Nav, vararg names: String?): Steps {
    val list = names.filterNotNull()
    val at = rememberSaveable { mutableStateOf(list.first()) }
    val steps = Steps(list, at) { nav.back() }
    BackHandler(enabled = !steps.isFirst) { steps.back() }
    return steps
}

/** The one button of a step: "Next", or "Next: sign" on the last step. */
@Composable
private fun StepButton(steps: Steps, enabled: Boolean, onSign: () -> Unit) =
    GoldButton(stringResource(if (steps.isLast) R.string.next_sign else R.string.next), enabled = enabled) {
        if (steps.isLast) onSign() else steps.next()
    }

/** The photo step: a big camera button, then what was read from the photo. */
@Composable
private fun PhotoStep(tablet: Tablet, actions: Actions, receipt: ReceiptState, label: String, fill: (ReceiptRead) -> Unit,
                      extra: @Composable ColumnScope.() -> Unit = {}) = ScrollBody(maxWidth = 760.dp) {
    ReceiptCapture(tablet, actions, receipt, label, fill)
    if (receipt.ready) extra()
}

/** Litres on a big number pad, with what they are for above them. */
@Composable
private fun LitresStep(text: String, onText: (String) -> Unit, top: @Composable ColumnScope.() -> Unit = {},
                       below: @Composable ColumnScope.() -> Unit = {}, rest: @Composable ColumnScope.() -> Unit = {}) =
    KeypadPanes(top = { top(); LitresPanel(text); below() },
        keypad = { Keypad({ onText(Fuel.keypad(text, it)) }, modifier = Modifier.fillMaxWidth()) }, rest = rest)

// ---------------------------------------------------------------- Outside station fuel for a vehicle

@Composable
fun OutsideScreen(tablet: Tablet, nav: Nav, actions: Actions, asset: Asset, method: String, sync: () -> Unit) {
    val ctx = LocalContext.current
    val stations = remember(tablet.version) { tablet.db.stations() }
    var stationId by rememberSaveable { mutableStateOf(stations.singleOrNull()?.id) }
    var text by rememberSaveable { mutableStateOf("") }
    var receiptNo by rememberSaveable { mutableStateOf("") }
    var amount by rememberSaveable { mutableStateOf("") }
    var date by rememberSaveable { mutableStateOf("") }
    var plate by rememberSaveable { mutableStateOf("") }
    var authorised by rememberSaveable { mutableStateOf("") }
    var reading by rememberSaveable { mutableStateOf("") }
    var mismatch by rememberSaveable { mutableStateOf(false) }
    val receipt = rememberReceiptState()
    val station: Station? = stations.firstOrNull { it.id == stationId }
    val ml = Fuel.parseMl(text)
    val authorisedMl = Fuel.parseMl(authorised)
    val duplicate = if (station != null && receiptNo.isNotBlank()) tablet.receiptSeen(station.id, receiptNo) else null
    val ready = station != null && ml != null && ml > 0 && receiptNo.isNotBlank() && duplicate == null && receipt.ready
    val plateDiffers = plate.isNotBlank() && Fuel.plateKey(plate) != Fuel.plateKey(asset.plate)

    val fill: (ReceiptRead) -> Unit = { r ->
        r.litresMl?.let { text = keypadText(it) }
        if (r.number.isNotEmpty()) receiptNo = r.number
        r.amountCents?.let { amount = amountText(it) }
        if (r.date.isNotEmpty()) date = r.date
        if (r.plate.isNotEmpty()) {
            plate = r.plate
            mismatch = Fuel.plateKey(r.plate) != Fuel.plateKey(asset.plate)
        }
        stationOnReceipt(stations, r.text)?.let { stationId = it.id }
    }

    val steps = rememberSteps(nav, "photo", "receipt", "litres")
    val stepReady = when (steps.now) {
        "photo" -> receipt.ready
        "receipt" -> station != null && receiptNo.isNotBlank() && duplicate == null
        else -> ready
    }
    val title = when (steps.now) {
        "photo" -> stringResource(R.string.photo_station_receipt)
        "receipt" -> stringResource(R.string.step_check_receipt)
        else -> stringResource(R.string.outside_litres_on_receipt)
    }

    Screen(title, onBack = { steps.back() }, onHome = { nav.home() }, context = "${stringResource(R.string.home_outside)} · ${asset.plate}", footer = {
        StepButton(steps, stepReady) {
            val litres = ml!!
            val at = station!!
            val photo = receipt.photo
            val evidence = receipt.evidence(Fuel.parseCents(amount), date, plate)
            val mismatched = mismatch
            nav.go(Route.Sign(ctx.getString(R.string.home_outside), ctx.getString(R.string.outside_sign_heading, asset.plate, at.label), litres,
                listOfNotNull(ctx.getString(R.string.detail_receipt, receiptNo.trim()), rupeesLine(Fuel.parseCents(amount))),
                Party.Driver, asset.id, ctx.getString(R.string.role_entered_by)) { signoff ->
                tablet.outside(asset, at, litres, authorisedMl, receiptNo, reading, mismatched, method, photo, signoff, evidence)
            })
        }
    }) {
        when (steps.now) {
            "photo" -> PhotoStep(tablet, actions, receipt, stringResource(R.string.photo_station_receipt), fill)
            "receipt" -> Panes(left = {
                StationList(stations, stationId) { stationId = it }
            }, right = {
                Field(stringResource(R.string.receipt_number), receiptNo, { receiptNo = it.take(40) })
                if (duplicate != null) Banner(stringResource(R.string.receipt_duplicate_outside, receiptNo.trim(), duplicate.slipNo, targetName(duplicate)), Tone.Bad)
                if (plateDiffers) Banner(stringResource(R.string.outside_plate_warning, plate.trim(), asset.plate), Tone.Warn)
                // With no photo the office has only what is typed, so the rest of the receipt is asked for at once.
                Extra(stringResource(R.string.receipt_more), startOpen = receipt.photoPath == null) {
                    Field(stringResource(R.string.amount_paid), amount, { amount = digits(it, 12) }, numeric = true)
                    Field(stringResource(R.string.receipt_date), date, { date = it.take(30) }, placeholder = "23/11/2026 09:12")
                    Field(stringResource(R.string.outside_plate_on_receipt), plate, {
                        plate = it.uppercase().take(20)
                        mismatch = plate.isNotBlank() && Fuel.plateKey(plate) != Fuel.plateKey(asset.plate)
                    })
                    Field(stringResource(R.string.outside_authorised), authorised, { authorised = digits(it, 8) }, numeric = true)
                    Field(stringResource(if (asset.isMachine) R.string.reading_hours else R.string.reading_km), reading,
                        { reading = digits(it, 10) }, numeric = true)
                    SwitchRow(stringResource(R.string.outside_plate_differs), mismatch) { mismatch = it }
                }
            })
            else -> LitresStep(text, { text = it }, top = { ForWhat(if (asset.isMachine) "machine" else "truck", asset.plate) }, below = {
                if (ml != null && authorisedMl != null && ml < authorisedMl)
                    Banner(stringResource(R.string.outside_below_slip, Fuel.litresWithUnit(authorisedMl - ml)), Tone.Warn)
                ReadDifferently(ml, receipt)
            })
        }
    }
}

/** Shown when the litres typed are not the litres the camera read. */
@Composable
private fun ReadDifferently(ml: Long?, receipt: ReceiptState) {
    val read = receipt.readLitresMl
    if (ml != null && read != null && receipt.photoPath != null && ml != read)
        Banner(stringResource(R.string.receipt_changed_value, Fuel.litresWithUnit(read)), Tone.Warn)
}

// ---------------------------------------------------------------- Fuel bought into barrels (in transit)

@Composable
fun PurchaseScreen(tablet: Tablet, nav: Nav, actions: Actions) {
    val ctx = LocalContext.current
    val stations = remember(tablet.version) { tablet.db.stations() }
    val stores = remember(tablet.version) { tablet.stores() }
    var stationId by rememberSaveable { mutableStateOf(stations.singleOrNull()?.id) }
    var storeId by rememberSaveable { mutableStateOf(stores.firstOrNull()?.id) }
    var text by rememberSaveable { mutableStateOf("") }
    var receiptNo by rememberSaveable { mutableStateOf("") }
    var amount by rememberSaveable { mutableStateOf("") }
    var date by rememberSaveable { mutableStateOf("") }
    var barrels by rememberSaveable { mutableStateOf("") }
    var size by rememberSaveable { mutableStateOf("200") }
    var sealFrom by rememberSaveable { mutableStateOf("") }
    var sealTo by rememberSaveable { mutableStateOf("") }
    val receipt = rememberReceiptState()
    val station = stations.firstOrNull { it.id == stationId }
    val destination = stores.firstOrNull { it.id == storeId }
    val ml = Fuel.parseMl(text)
    val duplicate = if (station != null && receiptNo.isNotBlank()) tablet.receiptSeen(station.id, receiptNo) else null
    val count = barrels.toIntOrNull()?.takeIf { it > 0 }
    val sizeMl = size.toLongOrNull()?.takeIf { it in 1..1000 }?.let { it * 1000 }
    val batch = if (count != null && sizeMl != null) BarrelBatch(count, sizeMl, sealFrom, sealTo) else null
    val seals = Fuel.sealCount(sealFrom, sealTo)
    val ready = station != null && destination != null && ml != null && ml > 0 && receiptNo.isNotBlank() && duplicate == null &&
        receipt.ready && batch != null

    val fill: (ReceiptRead) -> Unit = { r ->
        r.litresMl?.let { text = keypadText(it) }
        if (r.number.isNotEmpty()) receiptNo = r.number
        r.amountCents?.let { amount = amountText(it) }
        if (r.date.isNotEmpty()) date = r.date
        stationOnReceipt(stations, r.text)?.let { stationId = it.id }
    }

    val steps = rememberSteps(nav, "photo", "receipt", "litres", "barrels", if (stores.size > 1) "store" else null)
    val fits = batch == null || ml == null || ml <= batch.capacityMl
    val stepReady = when (steps.now) {
        "photo" -> receipt.ready
        "receipt" -> station != null && receiptNo.isNotBlank() && duplicate == null
        "litres" -> ml != null && ml > 0
        "barrels" -> batch != null && (!steps.isLast || ready)
        else -> ready
    }
    val title = when (steps.now) {
        "photo" -> stringResource(R.string.photo_station_receipt)
        "receipt" -> stringResource(R.string.step_check_receipt)
        "litres" -> stringResource(R.string.purchase_litres_paid)
        "barrels" -> stringResource(R.string.step_how_many_barrels)
        else -> stringResource(R.string.purchase_which_store)
    }

    Screen(title, onBack = { steps.back() }, onHome = { nav.home() }, context = stringResource(R.string.purchase_title), footer = {
        StepButton(steps, stepReady) {
            val litres = ml!!
            val at = station!!
            val to = destination!!
            val photo = receipt.photo
            val evidence = receipt.evidence(Fuel.parseCents(amount), date)
            val b = batch!!
            // The note is saved and printed, so it stays in English.
            val note = listOfNotNull("For ${to.code}", "${b.count} × ${Fuel.litresWithUnit(b.sizeMl)} barrels",
                if (b.sealFrom.isNotBlank()) "seals ${b.sealFrom.trim().uppercase()} to ${b.sealTo.trim().uppercase()}" else null)
                .joinToString(" · ")
            nav.go(Route.Sign(ctx.getString(R.string.purchase_title), ctx.getString(R.string.purchase_sign_heading, at.label, to.code), litres,
                listOfNotNull(ctx.getString(R.string.detail_receipt, receiptNo.trim()), rupeesLine(Fuel.parseCents(amount)),
                    ctx.getString(R.string.detail_barrels, b.count, Fuel.litresWithUnit(b.sizeMl))),
                Party.Carrier, null, ctx.getString(R.string.role_bought_by)) { signoff ->
                tablet.purchase(at, to, litres, receiptNo, note, photo, signoff, evidence, b)
            })
        }
    }) {
        when (steps.now) {
            "photo" -> PhotoStep(tablet, actions, receipt, stringResource(R.string.photo_station_receipt), fill)
            "receipt" -> Panes(left = {
                StationList(stations, stationId) { stationId = it }
            }, right = {
                Field(stringResource(R.string.receipt_number), receiptNo, { receiptNo = it.take(40) })
                if (duplicate != null) Banner(stringResource(R.string.receipt_duplicate_purchase, receiptNo.trim(), duplicate.slipNo), Tone.Bad)
                Extra(stringResource(R.string.receipt_more), startOpen = receipt.photoPath == null) {
                    Field(stringResource(R.string.amount_paid), amount, { amount = digits(it, 12) }, numeric = true)
                    Field(stringResource(R.string.receipt_date), date, { date = it.take(30) }, placeholder = "23/11/2026 07:40")
                }
            })
            "litres" -> LitresStep(text, { text = it }, below = { ReadDifferently(ml, receipt) })
            "barrels" -> Panes(left = {
                Field(stringResource(R.string.purchase_barrel_count), barrels, { v ->
                    barrels = v.filter { c -> c.isDigit() }.take(4)
                    barrels.toIntOrNull()?.let { n -> Fuel.lastSeal(sealFrom, n)?.let { sealTo = it } }
                }, numeric = true)
                SectionTitle(stringResource(R.string.purchase_barrel_size))
                Segmented(listOf("200" to "200 L", "210" to "210 L", "" to stringResource(R.string.other_size)),
                    if (size == "200" || size == "210") size else "") { size = it }
                if (size != "200" && size != "210")
                    Field(stringResource(R.string.purchase_barrel_size_other), size, { size = digits(it, 4) }, numeric = true)
                if (!fits) Banner(stringResource(R.string.purchase_too_much,
                    Fuel.litresWithUnit(ml!!), count!!, Fuel.litresWithUnit(sizeMl!!), Fuel.litresWithUnit(batch!!.capacityMl)), Tone.Bad)
            }, right = {
                Field(stringResource(R.string.purchase_seal_first), sealFrom, { v ->
                    sealFrom = v.take(20)
                    count?.let { n -> Fuel.lastSeal(sealFrom, n)?.let { sealTo = it } }
                }, placeholder = "50121")
                Field(stringResource(R.string.purchase_seal_last), sealTo, { sealTo = it.take(20) })
                if (count != null && sealFrom.isBlank()) Banner(stringResource(R.string.purchase_no_seals), Tone.Warn)
                if (count != null && seals != null && seals != count) Banner(stringResource(R.string.purchase_seal_mismatch, seals, count), Tone.Warn)
            })
            else -> ScrollBody(maxWidth = 760.dp) {
                for (s in stores) ListRow("fuel", s.code, s.name, selected = s.id == storeId, onClick = { storeId = s.id }) {}
            }
        }
    }
}

// ---------------------------------------------------------------- Add fuel (receipt into the store)

@Composable
fun ReceiveScreen(tablet: Tablet, nav: Nav, actions: Actions, sync: () -> Unit) {
    val ctx = LocalContext.current
    val expectedList = remember(tablet.version) { tablet.tanks.flatMap { tablet.db.inTransit(it.id) } }
    val orders = remember(tablet.version) { tablet.db.purchaseOrders(tablet.tanks.map { it.id }) }
    var purchaseId by rememberSaveable { mutableStateOf<String?>(null) }
    var orderId by rememberSaveable { mutableStateOf<String?>(null) }
    var arrived by rememberSaveable { mutableStateOf("") }
    var sealsOk by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var sealNote by rememberSaveable { mutableStateOf("") }
    var dipText by rememberSaveable { mutableStateOf(mapOf<String, String>()) }
    var text by rememberSaveable { mutableStateOf("") }
    var reference by rememberSaveable { mutableStateOf("") }
    var expected by rememberSaveable { mutableStateOf("") }
    val receipt = rememberReceiptState()
    val purchase: Movement? = expectedList.firstOrNull { it.id == purchaseId }
    // A purchase goes into the tank it was bought for; anything else into the chosen tank.
    val store = purchase?.goingTo?.let { id -> tablet.tanks.firstOrNull { it.id == id } } ?: tablet.tank
    val ml = Fuel.parseMl(text)
    val expectedMl = purchase?.litresMl ?: Fuel.parseMl(expected)
    // An expected delivery already has its station receipt; other deliveries need the delivery note photo or a reason.
    // A barrel batch is checked on arrival: barrels counted, seals looked at, and a few barrels dipped at random.
    val batch = purchase?.takeIf { it.isBarrelBatch }
    val dipSeals = remember(batch?.id) {
        batch?.let { Fuel.dipSeals(it.id, it.sealFrom, it.sealTo, it.barrelCount ?: 0, tablet.dipChecks()) } ?: emptyList()
    }
    val dips = dipSeals.map { it to Fuel.parseMl(dipText[it] ?: "") }
    val checked = batch == null || (arrived.toIntOrNull() != null && sealsOk != null && (sealsOk == true || sealNote.isNotBlank()) &&
        dips.all { it.second != null })
    val ready = ml != null && ml > 0 && (purchase != null || receipt.ready) && checked

    val fill: (ReceiptRead) -> Unit = { r ->
        if (r.number.isNotEmpty() && reference.isBlank()) reference = r.number
        r.litresMl?.let { if (expected.isBlank()) expected = keypadText(it) }
    }

    val steps = rememberSteps(nav,
        if (expectedList.isNotEmpty() || orders.isNotEmpty()) "which" else null,
        if (purchase == null) "note" else null,
        if (batch != null) "barrels" else null,
        "litres")
    val title = when (steps.now) {
        "which" -> stringResource(R.string.receive_which)
        "note" -> stringResource(R.string.photo_delivery_note)
        "barrels" -> stringResource(R.string.receive_check_barrels)
        else -> stringResource(R.string.receive_count_hint)
    }
    val stepReady = when (steps.now) {
        "note" -> receipt.ready
        "barrels" -> checked
        else -> ready
    }
    // The steps after the choice depend on what was chosen, so each choice names the step it goes to.
    val pickPurchase = { p: Movement? ->
        if (p?.id != purchaseId) { text = ""; arrived = ""; sealsOk = null; sealNote = ""; dipText = emptyMap() }
        purchaseId = p?.id
        if (orderId != null) { orderId = null; reference = ""; expected = "" }
        steps.go(if (p == null) "note" else if (p.isBarrelBatch) "barrels" else "litres")
    }

    Screen(title, onBack = { steps.back() }, onHome = { nav.home() },
        context = "${stringResource(R.string.home_add)} · ${stringResource(R.string.tank_x, store?.code ?: "")}",
        footer = if (steps.now == "which") null else ({
            StepButton(steps, stepReady) {
                val litres = ml!!
                val photo = if (purchase == null) receipt.photo else null
                val evidence = if (purchase == null) receipt.evidence(null, "") else Evidence.NONE
                // The reference is saved and printed, so it stays in English.
                val ref = purchase?.let { if (it.kind == "transfer") "${it.slipNo} from ${tablet.storeCode(it.storeId)}" else "${it.slipNo} / receipt ${it.reference}" } ?: reference
                val arrivedCount = arrived.toIntOrNull()
                val arrivedFrom = purchase
                nav.go(Route.Sign(ctx.getString(R.string.home_add), ctx.getString(R.string.receive_sign_heading, store?.code ?: ""), litres,
                    listOfNotNull(ref.trim().takeIf { it.isNotEmpty() }?.let { if (arrivedFrom != null) it else ctx.getString(R.string.detail_po, it) },
                        expectedMl?.let { ctx.getString(R.string.detail_expected, Fuel.litresWithUnit(it)) },
                        batch?.let { ctx.getString(if (sealsOk == true) R.string.detail_barrels_arrived_ok else R.string.detail_barrels_arrived_broken,
                            arrivedCount ?: 0, it.barrelCount ?: 0) }),
                    if (arrivedFrom != null) Party.Carrier else Party.Delivery, null, ctx.getString(R.string.role_received_by)) { signoff ->
                    tablet.receive(litres, expectedMl, ref, photo, signoff, evidence, arrivedFrom,
                        batch?.let { BarrelArrival(arrivedCount!!, sealsOk!!, sealNote, dips.map { (s, l) -> s to l!! }) })
                })
            }
        })) {
        when (steps.now) {
            "which" -> ScrollBody(maxWidth = 900.dp) {
                for (p in expectedList) {
                    ListRow("truck", Fuel.litresWithUnit(p.litresMl) + " · " +
                        if (p.kind == "transfer") stringResource(R.string.from_x, tablet.storeCode(p.storeId)) else p.stationName ?: "",
                        listOfNotNull(if (tablet.manyTanks) stringResource(R.string.for_store, tablet.storeCode(p.goingTo)) else null,
                            if (p.kind != "transfer" && p.reference.isNotBlank()) stringResource(R.string.detail_receipt, p.reference) else null,
                            Fuel.shortWhen(p.occurredAt)).joinToString(" · "), onClick = { pickPurchase(p) })
                }
                for (o in orders) {
                    ListRow("receipt", stringResource(R.string.receive_po_line, o.documentNo, Fuel.litresWithUnit(o.outstandingMl)),
                        listOfNotNull(if (tablet.manyTanks) stringResource(R.string.for_store, tablet.storeCode(o.storeId)) else null,
                            o.vendor.takeIf { it.isNotBlank() },
                            o.expectedDate.takeIf { it.isNotBlank() }?.let { stringResource(R.string.receive_expected_on, it) })
                            .joinToString(" · "),
                        onClick = {
                            pickPurchase(null)
                            orderId = o.id; reference = o.documentNo; expected = keypadText(o.outstandingMl)
                            o.storeId?.let { id -> if (tablet.tanks.any { it.id == id }) tablet.chooseTank(id) }
                        })
                }
                ListRow("add", stringResource(R.string.receive_other), onClick = { pickPurchase(null) })
            }
            "note" -> PhotoStep(tablet, actions, receipt, stringResource(R.string.photo_delivery_note), fill) {
                Field(stringResource(R.string.receive_reference), reference, { reference = it.take(40) })
                Field(stringResource(R.string.receive_note_litres), expected, { expected = digits(it, 8) }, numeric = true)
            }
            "barrels" -> if (batch != null) Panes(left = {
                Hint(if (batch.sealFrom.isNotBlank()) stringResource(R.string.receive_batch_left_sealed, batch.barrelCount ?: 0,
                    Fuel.litresWithUnit(batch.barrelSizeMl ?: 0), batch.sealFrom, batch.sealTo)
                else stringResource(R.string.receive_batch_left_unsealed, batch.barrelCount ?: 0, Fuel.litresWithUnit(batch.barrelSizeMl ?: 0)))
                Field(stringResource(R.string.receive_barrels_arrived), arrived, { arrived = digits(it, 4) }, numeric = true)
                arrived.toIntOrNull()?.let { n ->
                    if (n < (batch.barrelCount ?: 0)) Banner(stringResource(R.string.receive_barrels_missing, (batch.barrelCount ?: 0) - n), Tone.Bad)
                }
                SectionTitle(stringResource(R.string.receive_seals_question))
                Row(horizontalArrangement = Arrangement.spacedBy(Gap.s)) {
                    ListRow("check", stringResource(R.string.receive_seals_ok), selected = sealsOk == true, onClick = { sealsOk = true },
                        modifier = Modifier.weight(1f)) {}
                    ListRow("warn", stringResource(R.string.no), selected = sealsOk == false, onClick = { sealsOk = false },
                        modifier = Modifier.weight(1f)) {}
                }
                if (sealsOk == false) Field(stringResource(R.string.receive_seals_which), sealNote, { sealNote = it.take(200) })
            }, right = {
                if (dipSeals.isNotEmpty()) {
                    SectionTitle(stringResource(R.string.receive_dip_these))
                    for (seal in dipSeals) Field(stringResource(R.string.receive_dip_field, seal), dipText[seal] ?: "",
                        { v -> dipText = dipText + (seal to digits(v, 4)) }, numeric = true)
                }
            })
            else -> LitresStep(text, { text = it }, top = {
                if (purchase == null) TankPicker(tablet, actions, stringResource(R.string.into_tank))
            }, below = {
                if (ml != null && expectedMl != null && ml < expectedMl) Banner(
                    if (purchase != null) stringResource(R.string.receive_short_transit, Fuel.litresWithUnit(expectedMl - ml))
                    else stringResource(R.string.receive_short_note, Fuel.litresWithUnit(expectedMl - ml)), Tone.Warn)
                if (purchase != null && batch == null) PlainButton(stringResource(R.string.receive_all, Fuel.litresWithUnit(purchase.litresMl)), icon = "check") {
                    text = keypadText(purchase.litresMl)
                }
            })
        }
    }
}

// ---------------------------------------------------------------- Send fuel to another store (transfer)

@Composable
fun TransferScreen(tablet: Tablet, nav: Nav, actions: Actions) {
    val ctx = LocalContext.current
    val from = tablet.tank
    val stores = remember(tablet.version, from?.id) { tablet.stores().filter { it.id != from?.id } }
    var storeId by rememberSaveable { mutableStateOf<String?>(null) }
    var text by rememberSaveable { mutableStateOf("") }
    var barrels by rememberSaveable { mutableStateOf("") }
    val destination = stores.firstOrNull { it.id == storeId }
    val ml = Fuel.parseMl(text)
    val stock = tablet.stockMl()
    val ready = destination != null && ml != null && ml > 0

    val steps = rememberSteps(nav, "store", "litres")

    Screen(stringResource(if (steps.now == "store") R.string.transfer_which_store else R.string.transfer_litres),
        onBack = { steps.back() }, onHome = { nav.home() },
        context = "${stringResource(R.string.home_transfer)} · ${stringResource(R.string.from_x, from?.code ?: "")}",
        footer = if (steps.now == "store") null else ({
            StepButton(steps, ready) {
                val litres = ml!!
                val to = destination!!
                // Saved and printed, so in English.
                val note = barrels.takeIf { it.isNotEmpty() }?.let { "$it barrel${if (it == "1") "" else "s"}" } ?: ""
                nav.go(Route.Sign(ctx.getString(R.string.transfer_job), ctx.getString(R.string.transfer_sign_heading, to.code), litres,
                    listOfNotNull(ctx.getString(R.string.from_x, from?.code ?: ""),
                        barrels.toIntOrNull()?.let { ctx.resources.getQuantityString(R.plurals.barrels, it, it) }),
                    Party.Carrier, null, ctx.getString(R.string.role_sent_by)) { signoff ->
                    tablet.transfer(to, litres, note, signoff)
                })
            }
        })) {
        if (steps.now == "store") ScrollBody(maxWidth = 900.dp) {
            TankPicker(tablet, actions, stringResource(R.string.from_tank))
            if (tablet.manyTanks) SectionTitle(stringResource(R.string.transfer_to))
            if (stores.isEmpty()) Hint(stringResource(R.string.transfer_no_store))
            for (s in stores) ListRow("fuel", s.code, s.name, onClick = { storeId = s.id; steps.next() })
        } else LitresStep(text, { text = it }, top = { ForWhat("send", destination?.code ?: "") }, below = {
            if (ml != null && ml > stock) Banner(stringResource(R.string.litres_over_stock, Fuel.litresWithUnit(stock)), Tone.Warn)
        }, rest = {
            Extra(stringResource(R.string.transfer_add_barrels)) {
                Field(stringResource(R.string.purchase_barrel_count), barrels, { barrels = it.filter { c -> c.isDigit() }.take(3) }, numeric = true)
            }
        })
    }
}
