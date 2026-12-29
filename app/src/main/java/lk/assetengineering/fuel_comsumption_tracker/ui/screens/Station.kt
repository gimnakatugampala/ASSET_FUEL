package lk.assetengineering.fuel_comsumption_tracker.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

/**
 * One choice out of a few (station, store): the whole list until one is picked, then only the picked line, so the
 * screen stays short. A tap on it opens the list again.
 */
@Composable
private fun <T> PickOne(icon: String, title: String, options: List<T>, selected: T?, name: (T) -> String, sub: (T) -> String = { "" },
                        onPick: (T) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    SectionTitle(title)
    if (selected != null && !open) {
        ListRow(icon, name(selected), sub(selected), selected = true, onClick = if (options.size > 1) ({ open = true }) else null,
            right = if (options.size > 1) ({ ChangeWord() }) else null)
    } else {
        for (o in options) ListRow(icon, name(o), sub(o), selected = o == selected, onClick = { onPick(o); open = false }) {}
    }
}

@Composable
private fun StationPick(stations: List<Station>, selected: Station?, onPick: (String) -> Unit) {
    if (stations.isEmpty()) Banner(stringResource(R.string.station_none), Tone.Warn)
    else PickOne("station", stringResource(R.string.station_which), stations, selected, { it.label }) { onPick(it.id) }
}

/** "Change", at the end of a picked line. */
@Composable
private fun ChangeWord() = Text(stringResource(R.string.change), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = AF.Green)

/** The bottom bar of a form: the first thing still missing or a warning, and the gold button. */
@Composable
private fun RowScope.SignFooter(missing: List<String>, ready: Boolean, note: Note? = null, onSign: () -> Unit) =
    GoldWithNote(stringResource(R.string.next_sign), ready, missing.firstOrNull(), note, onClick = onSign)

/** What the receipt or delivery note still needs: the photo, or the reason for having none. */
@Composable
private fun photoNeeded(receipt: ReceiptState, photo: Int): String? =
    if (receipt.ready) null else stringResource(if (receipt.noPhoto) R.string.need_reason else photo)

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

    val warning = if (ml != null && authorisedMl != null && ml < authorisedMl)
        Note(stringResource(R.string.outside_below_slip, Fuel.litresWithUnit(authorisedMl - ml))) else readDifferently(ml, receipt)
    val missing = listOfNotNull(
        photoNeeded(receipt, R.string.need_photo),
        if (station == null) stringResource(R.string.need_station) else null,
        if (receiptNo.isBlank() || duplicate != null) stringResource(R.string.receipt_number) else null,
        if (ml == null || ml <= 0) stringResource(R.string.litres_unit_long) else null,
    )

    Screen(stringResource(R.string.home_outside), onBack = { nav.back() }, onHome = { nav.home() }, context = asset.plate, footer = {
        SignFooter(missing, ready, warning) {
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
        KeypadPanes(top = {
            ForWhat(if (asset.isMachine) "machine" else "truck", asset.plate)
            ReceiptCapture(tablet, actions, receipt, stringResource(R.string.photo_station_receipt), fill)
            if (plateDiffers) Banner(stringResource(R.string.outside_plate_warning, plate.trim(), asset.plate), Tone.Warn)
        }, keypad = {
            LitresPanel(text, label = stringResource(R.string.outside_litres_on_receipt))
            FormKeypad { text = Fuel.keypad(text, it) }
        }, rest = {
            StationPick(stations, station) { stationId = it }
            Row(horizontalArrangement = Arrangement.spacedBy(Gap.m)) {
                Field(stringResource(R.string.receipt_number), receiptNo, { receiptNo = it.take(40) }, Modifier.weight(1f))
                Field(stringResource(if (asset.isMachine) R.string.reading_hours else R.string.reading_km), reading,
                    { reading = digits(it, 10) }, Modifier.weight(1f), numeric = true)
            }
            if (duplicate != null) Banner(stringResource(R.string.receipt_duplicate_outside, receiptNo.trim(), duplicate.slipNo, targetName(duplicate)), Tone.Bad)
            MoreFromReceipt(receipt) {
                Field(stringResource(R.string.amount_paid), amount, { amount = digits(it, 12) }, numeric = true)
                Field(stringResource(R.string.receipt_date), date, { date = it.take(30) }, placeholder = "23/11/2026 09:12")
                Field(stringResource(R.string.outside_plate_on_receipt), plate, {
                    plate = it.uppercase().take(20)
                    mismatch = plate.isNotBlank() && Fuel.plateKey(plate) != Fuel.plateKey(asset.plate)
                })
                Field(stringResource(R.string.outside_authorised), authorised, { authorised = digits(it, 8) }, numeric = true)
                SwitchRow(stringResource(R.string.outside_plate_differs), mismatch) { mismatch = it }
            }
        })
    }
}

/** The number pad under a litres panel: a little lower on a short screen, so every key shows. */
@Composable
private fun FormKeypad(onKey: (String) -> Unit) =
    Keypad(onKey, modifier = Modifier.fillMaxWidth(), keyHeight = LocalFit.current.key.let { if (it < 80.dp) it - 5.dp else it })

/** Receipt values the photo already shows. With no photo the office has only what is typed, so they are asked for at once. */
@Composable
private fun MoreFromReceipt(receipt: ReceiptState, fields: @Composable ColumnScope.() -> Unit) {
    if (receipt.noPhoto) Column(verticalArrangement = Arrangement.spacedBy(Gap.m), content = fields)
    else Extra(stringResource(R.string.receipt_more), content = fields)
}

/** Shown when the litres typed are not the litres the camera read. */
@Composable
private fun readDifferently(ml: Long?, receipt: ReceiptState): Note? {
    val read = receipt.readLitresMl
    return if (ml != null && read != null && receipt.photoPath != null && ml != read)
        Note(stringResource(R.string.receipt_changed_value, Fuel.litresWithUnit(read))) else null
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

    val warning = if (batch != null && ml != null && ml > batch.capacityMl) Note(stringResource(R.string.purchase_too_much,
        Fuel.litresWithUnit(ml), batch.count, Fuel.litresWithUnit(batch.sizeMl), Fuel.litresWithUnit(batch.capacityMl)), Tone.Bad)
        else readDifferently(ml, receipt)
    val missing = listOfNotNull(
        photoNeeded(receipt, R.string.need_photo),
        if (station == null) stringResource(R.string.need_station) else null,
        if (receiptNo.isBlank() || duplicate != null) stringResource(R.string.receipt_number) else null,
        if (batch == null) stringResource(R.string.purchase_barrel_count) else null,
        if (destination == null) stringResource(R.string.need_store) else null,
        if (ml == null || ml <= 0) stringResource(R.string.litres_unit_long) else null,
    )

    Screen(stringResource(R.string.purchase_title), onBack = { nav.back() }, onHome = { nav.home() }, context = stringResource(R.string.home_outside), footer = {
        SignFooter(missing, ready, warning) {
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
        KeypadPanes(top = {
            ReceiptCapture(tablet, actions, receipt, stringResource(R.string.photo_station_receipt), fill)
        }, keypad = {
            LitresPanel(text, label = stringResource(R.string.purchase_litres_paid))
            FormKeypad { text = Fuel.keypad(text, it) }
        }, rest = {
            StationPick(stations, station) { stationId = it }
            Field(stringResource(R.string.receipt_number), receiptNo, { receiptNo = it.take(40) })
            if (duplicate != null) Banner(stringResource(R.string.receipt_duplicate_purchase, receiptNo.trim(), duplicate.slipNo), Tone.Bad)
            MoreFromReceipt(receipt) {
                Field(stringResource(R.string.amount_paid), amount, { amount = digits(it, 12) }, numeric = true)
                Field(stringResource(R.string.receipt_date), date, { date = it.take(30) }, placeholder = "23/11/2026 07:40")
            }

            SectionTitle(stringResource(R.string.step_how_many_barrels))
            Field(stringResource(R.string.purchase_barrel_count), barrels, { v ->
                barrels = v.filter { c -> c.isDigit() }.take(4)
                barrels.toIntOrNull()?.let { n -> Fuel.lastSeal(sealFrom, n)?.let { sealTo = it } }
            }, numeric = true)
            Segmented(listOf("200" to "200 L", "210" to "210 L", "" to stringResource(R.string.other_size)),
                if (size == "200" || size == "210") size else "") { size = it }
            if (size != "200" && size != "210")
                Field(stringResource(R.string.purchase_barrel_size_other), size, { size = digits(it, 4) }, numeric = true)
            Row(horizontalArrangement = Arrangement.spacedBy(Gap.m)) {
                Field(stringResource(R.string.purchase_seal_first), sealFrom, { v ->
                    sealFrom = v.take(20)
                    count?.let { n -> Fuel.lastSeal(sealFrom, n)?.let { sealTo = it } }
                }, Modifier.weight(1f), placeholder = "50121")
                Field(stringResource(R.string.purchase_seal_last), sealTo, { sealTo = it.take(20) }, Modifier.weight(1f))
            }
            if (count != null && sealFrom.isBlank()) Banner(stringResource(R.string.purchase_no_seals), Tone.Warn)
            if (count != null && seals != null && seals != count) Banner(stringResource(R.string.purchase_seal_mismatch, seals, count), Tone.Warn)

            if (stores.size > 1) PickOne("fuel", stringResource(R.string.purchase_which_store), stores, destination, { it.code }, { it.name }) { storeId = it.id }
        })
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

    // What arrived: a delivery on the way, a purchase order, or another delivery. Only the chosen one stays on the screen.
    val known = expectedList.isNotEmpty() || orders.isNotEmpty()
    var chosen by rememberSaveable { mutableStateOf("") }
    val choosing = known && (chosen.isEmpty() || chosen == "purchase" && purchase == null)
    val pick = { what: String, p: Movement? ->
        if (chosen.isNotEmpty()) text = ""
        arrived = ""; sealsOk = null; sealNote = ""; dipText = emptyMap()
        if (orderId != null) { orderId = null; reference = ""; expected = "" }
        purchaseId = p?.id
        chosen = what
    }
    // With a purchase order, or with the note's litres left empty, the litres the camera read on the note count too.
    val noteMl = if (purchase == null && receipt.photoPath != null && (orderId != null || expectedMl == null)) receipt.readLitresMl else null
    val over = Fuel.overNote(ml, expectedMl, noteMl)
    val warning = when {
        over != null -> Note(stringResource(if (purchase != null) R.string.receive_over_transit else R.string.receive_over_note,
            Fuel.litresWithUnit(over)), Tone.Bad)
        ml != null && expectedMl != null && ml < expectedMl -> Note(stringResource(
            if (purchase != null) R.string.receive_short_transit else R.string.receive_short_note, Fuel.litresWithUnit(expectedMl - ml)))
        else -> null
    }
    val missing = listOfNotNull(
        if (choosing) stringResource(R.string.need_delivery) else null,
        if (purchase == null) photoNeeded(receipt, R.string.need_note_photo) else null,
        if (!checked) stringResource(R.string.receive_check_barrels) else null,
        if (ml == null || ml <= 0) stringResource(R.string.litres_unit_long) else null,
    )

    Screen(stringResource(R.string.home_add), onBack = { nav.back() }, onHome = { nav.home() },
        context = stringResource(R.string.tank_x, store?.code ?: ""), footer = {
            SignFooter(missing, ready && !choosing, warning) {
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
        }) {
        KeypadPanes(top = {
            if (choosing) {
                SectionTitle(stringResource(R.string.receive_which))
                for (p in expectedList) {
                    ListRow("truck", deliveryName(tablet, p),
                        listOfNotNull(if (tablet.manyTanks) stringResource(R.string.for_store, tablet.storeCode(p.goingTo)) else null,
                            if (p.kind != "transfer" && p.reference.isNotBlank()) stringResource(R.string.detail_receipt, p.reference) else null,
                            Fuel.shortWhen(p.occurredAt)).joinToString(" · "), onClick = { pick("purchase", p) })
                }
                for (o in orders) {
                    ListRow("receipt", stringResource(R.string.receive_po_line, o.documentNo, Fuel.litresWithUnit(o.outstandingMl)),
                        listOfNotNull(if (tablet.manyTanks) stringResource(R.string.for_store, tablet.storeCode(o.storeId)) else null,
                            o.vendor.takeIf { it.isNotBlank() },
                            o.expectedDate.takeIf { it.isNotBlank() }?.let { stringResource(R.string.receive_expected_on, it) })
                            .joinToString(" · "),
                        onClick = {
                            pick("order:" + o.id, null)
                            orderId = o.id; reference = o.documentNo; expected = keypadText(o.outstandingMl)
                            o.storeId?.let { id -> if (tablet.tanks.any { it.id == id }) tablet.chooseTank(id) }
                        })
                }
                ListRow("add", stringResource(R.string.receive_other), onClick = { pick("other", null) })
            } else {
                if (known) {
                    val order = orders.firstOrNull { it.id == orderId }
                    ListRow(if (purchase != null) "truck" else if (order != null) "receipt" else "add", when {
                        purchase != null -> deliveryName(tablet, purchase)
                        order != null -> stringResource(R.string.receive_po_line, order.documentNo, Fuel.litresWithUnit(order.outstandingMl))
                        else -> stringResource(R.string.receive_other)
                    }, selected = true, onClick = { pick("", null) }) { ChangeWord() }
                }
                if (purchase == null) {
                    TankPicker(tablet, actions, stringResource(R.string.into_tank))
                    ReceiptCapture(tablet, actions, receipt, stringResource(R.string.photo_delivery_note), fill)
                } else if (batch == null) PlainButton(stringResource(R.string.receive_all, Fuel.litresWithUnit(purchase.litresMl)), icon = "check") {
                    text = keypadText(purchase.litresMl)
                }
            }
        }, keypad = {
            LitresPanel(text, label = stringResource(R.string.receive_count_hint))
            FormKeypad { text = Fuel.keypad(text, it) }
        }, rest = {
            if (!choosing && purchase == null) {
                Field(stringResource(R.string.receive_reference), reference, { reference = it.take(40) })
                Field(stringResource(R.string.receive_note_litres), expected, { expected = digits(it, 8) }, numeric = true)
            }
            if (batch != null) {
                SectionTitle(stringResource(R.string.receive_check_barrels))
                Hint(if (batch.sealFrom.isNotBlank()) stringResource(R.string.receive_batch_left_sealed, batch.barrelCount ?: 0,
                    Fuel.litresWithUnit(batch.barrelSizeMl ?: 0), batch.sealFrom, batch.sealTo)
                else stringResource(R.string.receive_batch_left_unsealed, batch.barrelCount ?: 0, Fuel.litresWithUnit(batch.barrelSizeMl ?: 0)))
                Field(stringResource(R.string.receive_barrels_arrived), arrived, { arrived = digits(it, 4) }, numeric = true)
                arrived.toIntOrNull()?.let { n ->
                    if (n < (batch.barrelCount ?: 0)) Banner(stringResource(R.string.receive_barrels_missing, (batch.barrelCount ?: 0) - n), Tone.Bad)
                }
                SectionTitle(stringResource(R.string.receive_seals_question))
                ListRow("barrel", stringResource(R.string.receive_seals_ok), selected = sealsOk == true, onClick = { sealsOk = true }) {}
                ListRow("warn", stringResource(R.string.no), selected = sealsOk == false, onClick = { sealsOk = false }) {}
                if (sealsOk == false) Field(stringResource(R.string.receive_seals_which), sealNote, { sealNote = it.take(200) })
                if (dipSeals.isNotEmpty()) {
                    SectionTitle(stringResource(R.string.receive_dip_these))
                    for (seal in dipSeals) Field(stringResource(R.string.receive_dip_field, seal), dipText[seal] ?: "",
                        { v -> dipText = dipText + (seal to digits(v, 4)) }, numeric = true)
                }
            }
        })
    }
}

/** "3,960 L · Ceypetco, Kadawatha" for a delivery on the way. */
@Composable
private fun deliveryName(tablet: Tablet, p: Movement): String = Fuel.litresWithUnit(p.litresMl) + " · " +
    if (p.kind == "transfer") stringResource(R.string.from_x, tablet.storeCode(p.storeId)) else p.stationName ?: ""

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

    val warning = if (ml != null && ml > stock) Note(stringResource(R.string.litres_over_stock, Fuel.litresWithUnit(stock))) else null
    val missing = listOfNotNull(
        if (destination == null) stringResource(R.string.need_store) else null,
        if (ml == null || ml <= 0) stringResource(R.string.litres_unit_long) else null,
    )

    Screen(stringResource(R.string.home_transfer), onBack = { nav.back() }, onHome = { nav.home() },
        context = stringResource(R.string.from_x, from?.code ?: ""), footer = {
            SignFooter(missing, ready, warning) {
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
        }) {
        KeypadPanes(top = {
            TankPicker(tablet, actions, stringResource(R.string.from_tank))
            if (stores.isEmpty()) Hint(stringResource(R.string.transfer_no_store))
            else PickOne("fuel", stringResource(R.string.transfer_which_store), stores, destination, { it.code }, { it.name }) { storeId = it.id }
        }, keypad = {
            LitresPanel(text, label = stringResource(R.string.transfer_litres))
            FormKeypad { text = Fuel.keypad(text, it) }
        }, rest = {
            Extra(stringResource(R.string.transfer_add_barrels)) {
                Field(stringResource(R.string.purchase_barrel_count), barrels, { barrels = it.filter { c -> c.isDigit() }.take(3) }, numeric = true)
            }
        })
    }
}
