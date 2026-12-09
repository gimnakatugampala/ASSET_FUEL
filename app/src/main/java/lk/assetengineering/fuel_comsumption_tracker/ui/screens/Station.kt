package lk.assetengineering.fuel_comsumption_tracker.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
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
    Screen(stringResource(R.string.home_outside), onBack = { nav.back() }, onHome = { nav.home() }) {
        ScrollBody(maxWidth = 1100.dp) {
            Heading(stringResource(R.string.outside_choice_heading))
            val vehicle: @Composable (Modifier) -> Unit = { m ->
                ChoiceTile("truck", stringResource(R.string.outside_choice_vehicle), stringResource(R.string.outside_choice_vehicle_sub),
                    AF.Green, Color.White, m) { nav.go(Route.Choose(Job.Outside)) }
            }
            val barrels: @Composable (Modifier) -> Unit = { m ->
                ChoiceTile("stock", stringResource(R.string.outside_choice_barrels), stringResource(R.string.outside_choice_barrels_sub),
                    AF.Peach, AF.PeachInk, m) { nav.go(Route.Purchase) }
            }
            if (LocalFit.current.wide) {
                Row(horizontalArrangement = Arrangement.spacedBy(Gap.xl)) {
                    vehicle(Modifier.weight(1f).height(300.dp)); barrels(Modifier.weight(1f).height(300.dp))
                }
            } else {
                vehicle(Modifier.fillMaxWidth().height(230.dp)); barrels(Modifier.fillMaxWidth().height(230.dp))
            }
        }
    }
}

@Composable
private fun ChoiceTile(icon: String, title: String, sub: String, color: Color, ink: Color, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.clip(Rounded).background(color).clickable(role = Role.Button, onClick = onClick).padding(Gap.xl),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Box(Modifier.size(76.dp).clip(CircleShape).background(ink.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
            AfIcon(icon, ink, 44.dp)
        }
        Spacer(Modifier.height(Gap.m))
        Text(title, fontSize = 32.sp, lineHeight = 40.sp, fontWeight = FontWeight.SemiBold, color = ink, textAlign = TextAlign.Center)
        Text(sub, fontSize = 17.sp, lineHeight = 23.sp, color = ink.copy(alpha = 0.85f), textAlign = TextAlign.Center)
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

    Screen(stringResource(R.string.home_outside), onBack = { nav.back() }, onHome = { nav.home() },
        context = stringResource(if (asset.isMachine) R.string.outside_for_machine else R.string.outside_for_vehicle), footer = {
            PlainButton(stringResource(R.string.cancel), modifier = Modifier.weight(1f)) { nav.home() }
            GoldButton(stringResource(R.string.next_sign), enabled = ready, modifier = Modifier.weight(1.6f)) {
                val litres = ml!!
                val at = station!!
                val photo = receipt.photo
                val evidence = receipt.evidence(Fuel.parseCents(amount), date, plate)
                val mismatched = mismatch
                nav.go(Route.Sign(ctx.getString(R.string.home_outside), ctx.getString(R.string.outside_sign_heading, asset.plate, at.label), litres,
                    listOfNotNull(ctx.getString(R.string.detail_receipt, receiptNo.trim()), rupeesLine(Fuel.parseCents(amount)),
                        ctx.getString(R.string.detail_stock_unchanged)),
                    Party.Driver, asset.id, ctx.getString(R.string.role_entered_by)) { signoff ->
                    tablet.outside(asset, at, litres, authorisedMl, receiptNo, reading, mismatched, method, photo, signoff, evidence)
                })
            }
        }) {
        KeypadPanes(top = {
            AssetRow(asset, sub = stringResource(R.string.tap_to_change), onClick = { nav.back() })
            ReceiptCapture(tablet, actions, receipt, stringResource(R.string.photo_station_receipt), fill)
        }, keypad = {
            SectionTitle(stringResource(R.string.outside_litres_on_receipt))
            LitresPanel(text)
            if (ml != null && authorisedMl != null && ml < authorisedMl)
                Banner(stringResource(R.string.outside_below_slip, Fuel.litresWithUnit(authorisedMl - ml)), Tone.Warn)
            if (ml != null && receipt.readLitresMl != null && receipt.photoPath != null && ml != receipt.readLitresMl)
                Banner(stringResource(R.string.receipt_changed_value, Fuel.litresWithUnit(receipt.readLitresMl!!)), Tone.Warn)
            Keypad({ text = Fuel.keypad(text, it) }, modifier = Modifier.fillMaxWidth())
            if (!receipt.ready && !receipt.reading) Hint(stringResource(R.string.receipt_needed_hint))
        }, rest = {
            StationList(stations, stationId) { stationId = it }
            Field(stringResource(R.string.receipt_number), receiptNo, { receiptNo = it.take(40) })
            if (duplicate != null) Banner(stringResource(R.string.receipt_duplicate_outside, receiptNo.trim(), duplicate.slipNo, targetName(duplicate)), Tone.Bad)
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
            if (plateDiffers) Banner(stringResource(R.string.outside_plate_warning, plate.trim(), asset.plate), Tone.Warn)
        })
    }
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

    Screen(stringResource(R.string.purchase_title), onBack = { nav.back() }, onHome = { nav.home() },
        context = stringResource(R.string.purchase_context), footer = {
            PlainButton(stringResource(R.string.cancel), modifier = Modifier.weight(1f)) { nav.home() }
            GoldButton(stringResource(R.string.next_sign), enabled = ready, modifier = Modifier.weight(1.6f)) {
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
                        ctx.getString(R.string.detail_barrels, b.count, Fuel.litresWithUnit(b.sizeMl)),
                        ctx.getString(R.string.detail_in_transit)),
                    Party.Carrier, null, ctx.getString(R.string.role_bought_by)) { signoff ->
                    tablet.purchase(at, to, litres, receiptNo, note, photo, signoff, evidence, b)
                })
            }
        }) {
        KeypadPanes(top = {
            ReceiptCapture(tablet, actions, receipt, stringResource(R.string.photo_station_receipt), fill)
        }, keypad = {
            SectionTitle(stringResource(R.string.purchase_litres_paid))
            LitresPanel(text)
            Keypad({ text = Fuel.keypad(text, it) }, modifier = Modifier.fillMaxWidth())
            if (!receipt.ready && !receipt.reading) Hint(stringResource(R.string.receipt_needed_hint))
        }, rest = {
            StationList(stations, stationId) { stationId = it }
            Field(stringResource(R.string.receipt_number), receiptNo, { receiptNo = it.take(40) })
            if (duplicate != null) Banner(stringResource(R.string.receipt_duplicate_purchase, receiptNo.trim(), duplicate.slipNo), Tone.Bad)
            Field(stringResource(R.string.amount_paid), amount, { amount = digits(it, 12) }, numeric = true)
            Field(stringResource(R.string.receipt_date), date, { date = it.take(30) }, placeholder = "23/11/2026 07:40")

            SectionTitle(stringResource(R.string.purchase_barrels_title))
            Hint(stringResource(R.string.purchase_barrels_hint))
            Field(stringResource(R.string.purchase_barrel_count), barrels, { v ->
                barrels = v.filter { c -> c.isDigit() }.take(4)
                barrels.toIntOrNull()?.let { n -> Fuel.lastSeal(sealFrom, n)?.let { sealTo = it } }
            }, numeric = true)
            Text(stringResource(R.string.purchase_barrel_size), fontSize = 16.sp, color = AF.Muted)
            Segmented(listOf("200" to "200 L", "210" to "210 L"), size) { size = it }
            Field(stringResource(R.string.purchase_barrel_size_other), size, { size = digits(it, 4) }, numeric = true)
            Field(stringResource(R.string.purchase_seal_first), sealFrom, { v ->
                sealFrom = v.take(20)
                count?.let { n -> Fuel.lastSeal(sealFrom, n)?.let { sealTo = it } }
            }, placeholder = "50121")
            Field(stringResource(R.string.purchase_seal_last), sealTo, { sealTo = it.take(20) })
            if (batch != null && ml != null && ml > batch.capacityMl) Banner(stringResource(R.string.purchase_too_much,
                Fuel.litresWithUnit(ml), count!!, Fuel.litresWithUnit(sizeMl!!), Fuel.litresWithUnit(batch.capacityMl)), Tone.Bad)
            if (count != null && sealFrom.isBlank()) Banner(stringResource(R.string.purchase_no_seals), Tone.Warn)
            if (count != null && seals != null && seals != count) Banner(stringResource(R.string.purchase_seal_mismatch, seals, count), Tone.Warn)

            SectionTitle(stringResource(R.string.purchase_which_store))
            for (s in stores) ListRow("stock", s.code, s.name, selected = s.id == storeId, onClick = { storeId = s.id }) {}
            Card(Modifier.fillMaxWidth(), color = AF.Mint) {
                Text(stringResource(R.string.purchase_transit_title), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = AF.Green)
                Text(stringResource(R.string.purchase_transit_body), fontSize = 15.sp, color = AF.Ink)
            }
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

    Screen(stringResource(R.string.home_add), onBack = { nav.back() }, onHome = { nav.home() },
        context = stringResource(R.string.tank_x, store?.code ?: ""), footer = {
            PlainButton(stringResource(R.string.cancel), modifier = Modifier.weight(1f)) { nav.home() }
            GoldButton(stringResource(R.string.next_sign), enabled = ready, modifier = Modifier.weight(1.6f)) {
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
                            arrivedCount ?: 0, it.barrelCount ?: 0) },
                        ctx.getString(R.string.detail_stock_after, Fuel.litresWithUnit(tablet.stockMl(store) + litres))),
                    if (arrivedFrom != null) Party.Carrier else Party.Delivery, null, ctx.getString(R.string.role_received_by)) { signoff ->
                    tablet.receive(litres, expectedMl, ref, photo, signoff, evidence, arrivedFrom,
                        batch?.let { BarrelArrival(arrivedCount!!, sealsOk!!, sealNote, dips.map { (s, l) -> s to l!! }) })
                })
            }
        }) {
        KeypadPanes(top = {
            if (expectedList.isNotEmpty()) {
                SectionTitle(stringResource(R.string.receive_expected))
                for (p in expectedList) {
                    ListRow("truck",
                        if (p.kind == "transfer") stringResource(R.string.receive_from_store, tablet.storeCode(p.storeId), Fuel.litresWithUnit(p.litresMl))
                        else stringResource(R.string.receive_in_transit, Fuel.litresWithUnit(p.litresMl), p.reference),
                        listOfNotNull(if (tablet.manyTanks) stringResource(R.string.for_store, tablet.storeCode(p.goingTo)) else null, p.stationName,
                            Fuel.shortWhen(p.occurredAt), p.slipNo).joinToString(" · "), selected = p.id == purchaseId,
                        onClick = { purchaseId = if (purchaseId == p.id) null else p.id }) {}
                }
                Hint(stringResource(if (purchase == null) R.string.receive_tap_delivery else R.string.receive_count_arrived))
            }
            if (purchase == null && orders.isNotEmpty()) {
                SectionTitle(stringResource(R.string.receive_orders))
                for (o in orders) {
                    ListRow("receipt", stringResource(R.string.receive_po_line, o.documentNo, Fuel.litresWithUnit(o.outstandingMl)),
                        listOfNotNull(if (tablet.manyTanks) stringResource(R.string.for_store, tablet.storeCode(o.storeId)) else null,
                            o.vendor.takeIf { it.isNotBlank() },
                            o.expectedDate.takeIf { it.isNotBlank() }?.let { stringResource(R.string.receive_expected_on, it) })
                            .joinToString(" · "), selected = o.id == orderId,
                        onClick = {
                            if (orderId == o.id) {
                                orderId = null; reference = ""; expected = ""
                            } else {
                                orderId = o.id; reference = o.documentNo; expected = keypadText(o.outstandingMl)
                                o.storeId?.let { id -> if (tablet.tanks.any { it.id == id }) tablet.chooseTank(id) }
                            }
                        }) {}
                }
            }
            if (purchase == null) TankPicker(tablet, actions, stringResource(R.string.into_tank))
            if (batch != null) {
                SectionTitle(stringResource(R.string.receive_check_barrels))
                Hint(if (batch.sealFrom.isNotBlank()) stringResource(R.string.receive_batch_left_sealed, batch.barrelCount ?: 0,
                    Fuel.litresWithUnit(batch.barrelSizeMl ?: 0), batch.sealFrom, batch.sealTo)
                else stringResource(R.string.receive_batch_left_unsealed, batch.barrelCount ?: 0, Fuel.litresWithUnit(batch.barrelSizeMl ?: 0)))
                Field(stringResource(R.string.receive_barrels_arrived), arrived, { arrived = digits(it, 4) }, numeric = true)
                arrived.toIntOrNull()?.let { n ->
                    if (n < (batch.barrelCount ?: 0)) Banner(stringResource(R.string.receive_barrels_missing, (batch.barrelCount ?: 0) - n), Tone.Bad)
                }
                Text(stringResource(R.string.receive_seals_question), fontSize = 17.sp, color = AF.Ink)
                Row(horizontalArrangement = Arrangement.spacedBy(Gap.s)) {
                    ListRow("check", stringResource(R.string.receive_seals_ok), selected = sealsOk == true, onClick = { sealsOk = true },
                        modifier = Modifier.weight(1f)) {}
                    ListRow("warn", stringResource(R.string.no), selected = sealsOk == false, onClick = { sealsOk = false },
                        modifier = Modifier.weight(1f)) {}
                }
                if (sealsOk == false) Field(stringResource(R.string.receive_seals_which), sealNote, { sealNote = it.take(200) })
                if (dipSeals.isNotEmpty()) {
                    Hint(stringResource(R.string.receive_dip_these))
                    for (seal in dipSeals) Field(stringResource(R.string.receive_dip_field, seal), dipText[seal] ?: "",
                        { v -> dipText = dipText + (seal to digits(v, 4)) }, numeric = true)
                }
            }
            SectionTitle(stringResource(R.string.receive_count_hint))
            LitresPanel(text)
            if (ml != null && expectedMl != null && ml < expectedMl) Banner(
                if (purchase != null) stringResource(R.string.receive_short_transit, Fuel.litresWithUnit(expectedMl - ml))
                else stringResource(R.string.receive_short_note, Fuel.litresWithUnit(expectedMl - ml)), Tone.Warn)
        }, keypad = {
            Keypad({ text = Fuel.keypad(text, it) }, modifier = Modifier.fillMaxWidth())
            if (purchase != null && batch == null) PlainButton(stringResource(R.string.receive_all, Fuel.litresWithUnit(purchase.litresMl))) {
                text = keypadText(purchase.litresMl)
            }
        }, rest = {
            if (purchase == null) {
                ReceiptCapture(tablet, actions, receipt, stringResource(R.string.photo_delivery_note), fill)
                Field(stringResource(R.string.receive_reference), reference, { reference = it.take(40) })
                Field(stringResource(R.string.receive_note_litres), expected, { expected = digits(it, 8) }, numeric = true)
            }
        })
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

    Screen(stringResource(R.string.home_transfer), onBack = { nav.back() }, onHome = { nav.home() },
        context = stringResource(R.string.from_x, from?.code ?: ""), footer = {
            PlainButton(stringResource(R.string.cancel), modifier = Modifier.weight(1f)) { nav.home() }
            GoldButton(stringResource(R.string.next_sign), enabled = ready, modifier = Modifier.weight(1.6f)) {
                val litres = ml!!
                val to = destination!!
                // Saved and printed, so in English.
                val note = barrels.takeIf { it.isNotEmpty() }?.let { "$it barrel${if (it == "1") "" else "s"}" } ?: ""
                nav.go(Route.Sign(ctx.getString(R.string.transfer_job), ctx.getString(R.string.transfer_sign_heading, to.code), litres,
                    listOfNotNull(ctx.getString(R.string.from_x, from?.code ?: ""),
                        barrels.toIntOrNull()?.let { ctx.resources.getQuantityString(R.plurals.barrels, it, it) },
                        ctx.getString(R.string.detail_stock_after, Fuel.litresWithUnit(stock - litres))),
                    Party.Carrier, null, ctx.getString(R.string.role_sent_by)) { signoff ->
                    tablet.transfer(to, litres, note, signoff)
                })
            }
        }) {
        KeypadPanes(top = {
            TankPicker(tablet, actions, stringResource(R.string.from_tank))
            SectionTitle(stringResource(R.string.transfer_which_store))
            if (stores.isEmpty()) Hint(stringResource(R.string.transfer_no_store))
            for (s in stores) ListRow("stock", s.code, s.name, selected = s.id == storeId, onClick = { storeId = s.id }) {}
        }, keypad = {
            SectionTitle(stringResource(R.string.transfer_litres))
            LitresPanel(text)
            if (ml != null && ml > stock) Banner(stringResource(R.string.litres_over_stock, Fuel.litresWithUnit(stock)), Tone.Warn)
            Keypad({ text = Fuel.keypad(text, it) }, modifier = Modifier.fillMaxWidth())
        }, rest = {
            Field(stringResource(R.string.transfer_barrels), barrels, { barrels = it.filter { c -> c.isDigit() }.take(3) }, numeric = true)
            Card(Modifier.fillMaxWidth(), color = AF.Mint) {
                Text(stringResource(R.string.transfer_info_title), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = AF.Green)
                Text(stringResource(R.string.transfer_info_body), fontSize = 15.sp, color = AF.Ink)
            }
        })
    }
}
