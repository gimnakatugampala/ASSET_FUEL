package lk.assetengineering.fuel_comsumption_tracker.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import lk.assetengineering.fuel_comsumption_tracker.core.Fuel
import lk.assetengineering.fuel_comsumption_tracker.core.ReceiptRead
import lk.assetengineering.fuel_comsumption_tracker.data.Asset
import lk.assetengineering.fuel_comsumption_tracker.data.BarrelArrival
import lk.assetengineering.fuel_comsumption_tracker.data.BarrelBatch
import lk.assetengineering.fuel_comsumption_tracker.data.Movement
import lk.assetengineering.fuel_comsumption_tracker.data.Station
import lk.assetengineering.fuel_comsumption_tracker.data.Tablet
import lk.assetengineering.fuel_comsumption_tracker.ui.Actions
import lk.assetengineering.fuel_comsumption_tracker.ui.AfIcon
import lk.assetengineering.fuel_comsumption_tracker.ui.AssetRow
import lk.assetengineering.fuel_comsumption_tracker.ui.Banner
import lk.assetengineering.fuel_comsumption_tracker.ui.Card
import lk.assetengineering.fuel_comsumption_tracker.ui.Field
import lk.assetengineering.fuel_comsumption_tracker.ui.GoldButton
import lk.assetengineering.fuel_comsumption_tracker.ui.Job
import lk.assetengineering.fuel_comsumption_tracker.ui.Keypad
import lk.assetengineering.fuel_comsumption_tracker.ui.ListRow
import lk.assetengineering.fuel_comsumption_tracker.ui.LitresPanel
import lk.assetengineering.fuel_comsumption_tracker.ui.Nav
import lk.assetengineering.fuel_comsumption_tracker.ui.Party
import lk.assetengineering.fuel_comsumption_tracker.ui.PlainButton
import lk.assetengineering.fuel_comsumption_tracker.ui.Rounded
import lk.assetengineering.fuel_comsumption_tracker.ui.Route
import lk.assetengineering.fuel_comsumption_tracker.ui.Screen
import lk.assetengineering.fuel_comsumption_tracker.ui.Tone
import lk.assetengineering.fuel_comsumption_tracker.ui.theme.AF

private fun digits(text: String, max: Int) = text.filter { it.isDigit() || it == '.' }.take(max)

/** Station choice, shared by outside fills and purchases. */
@Composable
private fun StationList(stations: List<Station>, selected: String?, onPick: (String) -> Unit) {
    Hint("Which station?")
    if (stations.isEmpty()) Banner("No stations yet. Ask your supervisor to add them in the admin app.", Tone.Warn)
    for (s in stations) ListRow("station", s.label, selected = s.id == selected, onClick = { onPick(s.id) }) {}
}

// ---------------------------------------------------------------- Outside station: vehicle or barrels

@Composable
fun OutsideChoiceScreen(nav: Nav) {
    Screen("Outside station fuel", onBack = { nav.back() }, onHome = { nav.home() }) {
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            ChoiceTile("truck", "Vehicle or machine", "Fuel put straight into a vehicle or machine at the station",
                AF.Green, Color.White, Modifier.weight(1f)) { nav.go(Route.Choose(Job.Outside)) }
            ChoiceTile("stock", "For barrels", "Fuel bought into barrels for company stock", AF.Peach, AF.PeachInk,
                Modifier.weight(1f)) { nav.go(Route.Purchase) }
        }
    }
}

@Composable
private fun ChoiceTile(icon: String, title: String, sub: String, color: Color, ink: Color, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.fillMaxSize().heightIn(min = 200.dp).clip(Rounded).background(color).clickable(onClick = onClick).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        AfIcon(icon, ink, 56.dp)
        Spacer(Modifier.height(12.dp))
        Text(title, fontSize = 36.sp, fontWeight = FontWeight.SemiBold, color = ink)
        Text(sub, fontSize = 18.sp, color = ink.copy(alpha = 0.85f), textAlign = TextAlign.Center)
    }
}

// ---------------------------------------------------------------- Outside station fuel for a vehicle

@Composable
fun OutsideScreen(tablet: Tablet, nav: Nav, actions: Actions, asset: Asset, method: String, sync: () -> Unit) {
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

    Screen("Outside station fuel", onBack = { nav.back() }, onHome = { nav.home() }, context = if (asset.isMachine) "For a machine" else "For a vehicle") {
        TwoColumns(leftWeight = 1.3f, rightWeight = 1f, left = {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                AssetRow(asset, sub = "Tap to change", onClick = { nav.back() })
                ReceiptCapture(tablet, actions, receipt, "Photo of the station receipt", fill)
                StationList(stations, stationId) { stationId = it }
                Field("Receipt number", receiptNo, { receiptNo = it.take(40) })
                if (duplicate != null) Banner("Receipt ${receiptNo.trim()} is already recorded (${duplicate.slipNo}, ${duplicate.target}). Nothing was added.", Tone.Bad)
                Field("Amount paid (Rs)", amount, { amount = digits(it, 12) }, numeric = true)
                Field("Receipt date and time", date, { date = it.take(30) }, placeholder = "23/11/2026 09:12")
                Field("Plate on the receipt", plate, {
                    plate = it.uppercase().take(20)
                    mismatch = plate.isNotBlank() && Fuel.plateKey(plate) != Fuel.plateKey(asset.plate)
                })
                Field("Litres on the company slip (authorised, if any)", authorised, { authorised = digits(it, 8) }, numeric = true)
                Field(if (asset.isMachine) "Machine hours (if you can see them)" else "Odometer km (if you can see it)", reading,
                    { reading = digits(it, 10) }, numeric = true)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("The plate on the receipt is different", fontSize = 18.sp, modifier = Modifier.weight(1f))
                    Switch(checked = mismatch, onCheckedChange = { mismatch = it })
                }
                if (plateDiffers) Banner("The receipt shows ${plate.trim()}, not ${asset.plate}. The admin will see it.", Tone.Warn)
            }
        }, right = {
            Text("Litres on the receipt", fontSize = 16.sp, color = AF.Muted)
            LitresPanel(text)
            if (ml != null && authorisedMl != null && ml < authorisedMl) Banner("${Fuel.litresWithUnit(authorisedMl - ml)} below the slip. Only the receipt litres count.", Tone.Warn)
            if (ml != null && receipt.readLitresMl != null && receipt.photoPath != null && ml != receipt.readLitresMl)
                Banner("The receipt was read as ${Fuel.litresWithUnit(receipt.readLitresMl!!)}. A changed value goes to the admin.", Tone.Warn)
            Keypad({ text = Fuel.keypad(text, it) }, modifier = Modifier.fillMaxWidth().weight(1f), keyHeight = 60.dp)
            if (!receipt.ready && !receipt.reading) Hint("Take a photo of the receipt, or say why there is none.")
            GoldButton("Next: sign", enabled = ready) {
                val litres = ml!!
                val at = station!!
                val photo = receipt.photo
                val evidence = receipt.evidence(Fuel.parseCents(amount), date, plate)
                val mismatched = mismatch
                nav.go(Route.Sign("Outside station fuel", "${asset.plate} at ${at.label}", litres,
                    listOfNotNull("Receipt ${receiptNo.trim()}", Fuel.parseCents(amount)?.let { "Rs ${Fuel.rupees(it)}" },
                        "Store stock does not change."),
                    Party.Driver, asset.id, "Storekeeper (entered by)") { signoff ->
                    tablet.outside(asset, at, litres, authorisedMl, receiptNo, reading, mismatched, method, photo, signoff, evidence)
                })
            }
        })
    }
}

// ---------------------------------------------------------------- Fuel bought into barrels (in transit)

@Composable
fun PurchaseScreen(tablet: Tablet, nav: Nav, actions: Actions) {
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

    Screen("Fuel for barrels", onBack = { nav.back() }, onHome = { nav.home() }, context = "Purchase into company stock") {
        TwoColumns(leftWeight = 1.3f, rightWeight = 1f, left = {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ReceiptCapture(tablet, actions, receipt, "Photo of the station receipt", fill)
                StationList(stations, stationId) { stationId = it }
                Field("Receipt number", receiptNo, { receiptNo = it.take(40) })
                if (duplicate != null) Banner("Receipt ${receiptNo.trim()} is already recorded (${duplicate.slipNo}). Nothing was added. " +
                    "Open the existing purchase from Past slips.", Tone.Bad)
                Field("Amount paid (Rs)", amount, { amount = digits(it, 12) }, numeric = true)
                Field("Receipt date and time", date, { date = it.take(30) }, placeholder = "23/11/2026 07:40")
                Hint("The barrels, as one batch. Nobody scans barrels one by one.")
                Field("Number of barrels", barrels, { v ->
                    barrels = v.filter { c -> c.isDigit() }.take(4)
                    barrels.toIntOrNull()?.let { n -> Fuel.lastSeal(sealFrom, n)?.let { sealTo = it } }
                }, numeric = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Barrel size", fontSize = 16.sp, color = AF.Muted)
                    for (s in listOf("200", "210")) ListRow("stock", "$s L", selected = size == s, onClick = { size = s },
                        modifier = Modifier.weight(1f)) {}
                }
                Field("Barrel size in litres (if other)", size, { size = digits(it, 4) }, numeric = true)
                Field("First seal number", sealFrom, { v ->
                    sealFrom = v.take(20)
                    count?.let { n -> Fuel.lastSeal(sealFrom, n)?.let { sealTo = it } }
                }, placeholder = "e.g. 50121")
                Field("Last seal number", sealTo, { sealTo = it.take(20) })
                if (batch != null && ml != null && ml > batch.capacityMl) Banner("${Fuel.litresWithUnit(ml)} does not fit in " +
                    "$count barrels of ${Fuel.litresWithUnit(sizeMl!!)} (${Fuel.litresWithUnit(batch.capacityMl)}). Check the receipt and the count.", Tone.Bad)
                if (count != null && sealFrom.isBlank()) Banner("No seal numbers: the admin is told the barrels travelled without seals.", Tone.Warn)
                if (count != null && seals != null && seals != count) Banner("$seals seals for $count barrels. Check the seal numbers.", Tone.Warn)
                Hint("Which store is this fuel for?")
                for (s in stores) ListRow("stock", s.code, s.name, selected = s.id == storeId, onClick = { storeId = s.id }) {}
                Card(Modifier.fillMaxWidth(), color = AF.Mint) {
                    Text("In transit until the store receives it", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = AF.Green)
                    Text("Stock goes up only when the barrels arrive and the store checks the litres. Any shortfall goes to the admin.",
                        fontSize = 15.sp, color = AF.Ink)
                }
            }
        }, right = {
            Text("Litres paid for", fontSize = 16.sp, color = AF.Muted)
            LitresPanel(text)
            Keypad({ text = Fuel.keypad(text, it) }, modifier = Modifier.fillMaxWidth().weight(1f), keyHeight = 60.dp)
            if (!receipt.ready && !receipt.reading) Hint("Take a photo of the receipt, or say why there is none.")
            GoldButton("Next: sign", enabled = ready) {
                val litres = ml!!
                val at = station!!
                val to = destination!!
                val photo = receipt.photo
                val evidence = receipt.evidence(Fuel.parseCents(amount), date)
                val b = batch!!
                val note = listOfNotNull("For ${to.code}", "${b.count} × ${Fuel.litresWithUnit(b.sizeMl)} barrels",
                    if (b.sealFrom.isNotBlank()) "seals ${b.sealFrom.trim().uppercase()} to ${b.sealTo.trim().uppercase()}" else null)
                    .joinToString(" · ")
                nav.go(Route.Sign("Fuel for barrels", "Bought at ${at.label} for ${to.code}", litres,
                    listOfNotNull("Receipt ${receiptNo.trim()}", Fuel.parseCents(amount)?.let { "Rs ${Fuel.rupees(it)}" },
                        note, "In transit: no stock change yet"),
                    Party.Carrier, null, "Storekeeper (bought by)") { signoff ->
                    tablet.purchase(at, to, litres, receiptNo, note, photo, signoff, evidence, b)
                })
            }
        })
    }
}

// ---------------------------------------------------------------- Add fuel (receipt into the store)

@Composable
fun ReceiveScreen(tablet: Tablet, nav: Nav, actions: Actions, sync: () -> Unit) {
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

    Screen("Add fuel", onBack = { nav.back() }, onHome = { nav.home() }, context = "Tank ${store?.code ?: ""}") {
        TwoColumns(leftWeight = 1.3f, rightWeight = 1f, left = {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (expectedList.isNotEmpty()) {
                    Hint("Expected deliveries")
                    for (p in expectedList) {
                        ListRow("truck", if (p.kind == "transfer") "On the way from ${tablet.storeCode(p.storeId)} · ${Fuel.litresWithUnit(p.litresMl)}"
                            else "In transit · ${Fuel.litresWithUnit(p.litresMl)} · receipt ${p.reference}",
                            listOfNotNull(if (tablet.manyTanks) "for ${tablet.storeCode(p.goingTo)}" else null, p.stationName,
                                Fuel.shortWhen(p.occurredAt), p.slipNo).joinToString(" · "), selected = p.id == purchaseId,
                            onClick = { purchaseId = if (purchaseId == p.id) null else p.id }) {}
                    }
                    Hint(if (purchase == null) "Tap the delivery that arrived, or record another delivery below." else "Count the litres that arrived.")
                }
                if (purchase == null && orders.isNotEmpty()) {
                    Hint("Purchase orders from the office")
                    for (o in orders) {
                        ListRow("receipt", "PO ${o.documentNo} · ${Fuel.litresWithUnit(o.outstandingMl)} to come",
                            listOfNotNull(if (tablet.manyTanks) "for ${tablet.storeCode(o.storeId)}" else null,
                                o.vendor.takeIf { it.isNotBlank() }, o.expectedDate.takeIf { it.isNotBlank() }?.let { "expected $it" })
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
                if (purchase == null) TankPicker(tablet, actions, "Into tank")
                if (batch != null) {
                    Hint("Check the barrels: ${batch.barrelCount} × ${Fuel.litresWithUnit(batch.barrelSizeMl ?: 0)} left the station" +
                        if (batch.sealFrom.isNotBlank()) ", seals ${batch.sealFrom} to ${batch.sealTo}." else " without seals.")
                    Field("Barrels that arrived (count them)", arrived, { arrived = digits(it, 4) }, numeric = true)
                    (arrived.toIntOrNull())?.let { n -> if (n < (batch.barrelCount ?: 0)) Banner("${(batch.barrelCount ?: 0) - n} barrels missing: the admin is alerted.", Tone.Bad) }
                    Hint("Are all seals there and unbroken?")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ListRow("check", "Yes, all good", selected = sealsOk == true, onClick = { sealsOk = true }, modifier = Modifier.weight(1f)) {}
                        ListRow("warn", "No", selected = sealsOk == false, onClick = { sealsOk = false }, modifier = Modifier.weight(1f)) {}
                    }
                    if (sealsOk == false) Field("Which seals are broken or missing?", sealNote, { sealNote = it.take(200) })
                    if (dipSeals.isNotEmpty()) {
                        Hint("Dip these barrels and write the litres in each:")
                        for (seal in dipSeals) Field("Barrel with seal $seal (litres)", dipText[seal] ?: "",
                            { v -> dipText = dipText + (seal to digits(v, 4)) }, numeric = true)
                    }
                }
                Hint("Count what actually went into the tank or barrels.")
                LitresPanel(text)
                if (purchase == null) {
                    ReceiptCapture(tablet, actions, receipt, "Photo of the delivery note", fill)
                    Field("PO or delivery note number", reference, { reference = it.take(40) })
                    Field("Litres on the delivery note (if any)", expected, { expected = digits(it, 8) }, numeric = true)
                }
                if (ml != null && expectedMl != null && ml < expectedMl) Banner(
                    if (purchase != null) "${Fuel.litresWithUnit(expectedMl - ml)} short: the admin gets a loss in transit alert."
                    else "${Fuel.litresWithUnit(expectedMl - ml)} less than the delivery note. The admin will see it.", Tone.Warn)
            }
            GoldButton("Next: sign", enabled = ready) {
                val litres = ml!!
                val photo = if (purchase == null) receipt.photo else null
                val evidence = if (purchase == null) receipt.evidence(null, "") else lk.assetengineering.fuel_comsumption_tracker.data.Evidence.NONE
                val ref = purchase?.let { if (it.kind == "transfer") "${it.slipNo} from ${tablet.storeCode(it.storeId)}" else "${it.slipNo} / receipt ${it.reference}" } ?: reference
                val arrivedCount = arrived.toIntOrNull()
                val arrived = purchase
                nav.go(Route.Sign("Add fuel", "Add to ${store?.code ?: "the store"}", litres,
                    listOfNotNull(ref.trim().takeIf { it.isNotEmpty() }?.let { if (arrived != null) it else "PO / delivery note $it" },
                        expectedMl?.let { "Expected ${Fuel.litresWithUnit(it)}" },
                        batch?.let { "Barrels arrived: $arrivedCount of ${it.barrelCount} · seals ${if (sealsOk == true) "all good" else "broken or missing"}" },
                        "Stock after: ${Fuel.litresWithUnit(tablet.stockMl(store) + litres)}"),
                    if (arrived != null) Party.Carrier else Party.Delivery, null, "Storekeeper (received by)") { signoff ->
                    tablet.receive(litres, expectedMl, ref, photo, signoff, evidence, arrived,
                        batch?.let { BarrelArrival(arrivedCount!!, sealsOk!!, sealNote, dips.map { (s, l) -> s to l!! }) })
                })
            }
        }, right = {
            Keypad({ text = Fuel.keypad(text, it) }, modifier = Modifier.fillMaxWidth(), keyHeight = 72.dp)
            if (purchase != null && batch == null) PlainButton("Received all ${Fuel.litresWithUnit(purchase.litresMl)}") { text = keypadText(purchase.litresMl) }
            PlainButton("Cancel") { nav.home() }
        })
    }
}

// ---------------------------------------------------------------- Send fuel to another store (transfer)

@Composable
fun TransferScreen(tablet: Tablet, nav: Nav, actions: Actions) {
    val from = tablet.tank
    val stores = remember(tablet.version, from?.id) { tablet.stores().filter { it.id != from?.id } }
    var storeId by rememberSaveable { mutableStateOf<String?>(null) }
    var text by rememberSaveable { mutableStateOf("") }
    var barrels by rememberSaveable { mutableStateOf("") }
    val destination = stores.firstOrNull { it.id == storeId }
    val ml = Fuel.parseMl(text)
    val stock = tablet.stockMl()
    val ready = destination != null && ml != null && ml > 0

    Screen("Send fuel to another store", onBack = { nav.back() }, onHome = { nav.home() }, context = "From ${from?.code ?: ""}") {
        TwoColumns(leftWeight = 1.3f, rightWeight = 1f, left = {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TankPicker(tablet, actions, "From tank")
                Hint("Which store is the fuel going to?")
                if (stores.isEmpty()) Hint("No other store is set up. Ask your supervisor.")
                for (s in stores) ListRow("stock", s.code, s.name, selected = s.id == storeId, onClick = { storeId = s.id }) {}
                Field("Barrels (optional)", barrels, { barrels = it.filter { c -> c.isDigit() }.take(3) }, numeric = true)
                if (ml != null && ml > stock) Banner("More than the recorded stock (${Fuel.litresWithUnit(stock)}). Check the litres.", Tone.Warn)
                Card(Modifier.fillMaxWidth(), color = AF.Mint) {
                    Text("On the way until the other store receives it", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = AF.Green)
                    Text("It leaves this store's stock now. The other store checks the litres with Add fuel; any shortfall goes to the admin.",
                        fontSize = 15.sp, color = AF.Ink)
                }
            }
        }, right = {
            Text("Litres sent", fontSize = 16.sp, color = AF.Muted)
            LitresPanel(text)
            Keypad({ text = Fuel.keypad(text, it) }, modifier = Modifier.fillMaxWidth().weight(1f), keyHeight = 60.dp)
            GoldButton("Next: sign", enabled = ready) {
                val litres = ml!!
                val to = destination!!
                val note = barrels.takeIf { it.isNotEmpty() }?.let { "$it barrel${if (it == "1") "" else "s"}" } ?: ""
                nav.go(Route.Sign("Send fuel", "Send to ${to.code}", litres,
                    listOfNotNull("From ${from?.code ?: ""}", note.ifEmpty { null }, "Stock after: ${Fuel.litresWithUnit(stock - litres)}"),
                    Party.Carrier, null, "Storekeeper (sent by)") { signoff ->
                    tablet.transfer(to, litres, note, signoff)
                })
            }
        })
    }
}
