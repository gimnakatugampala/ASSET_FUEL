package lk.assetengineering.fuel_comsumption_tracker.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import lk.assetengineering.fuel_comsumption_tracker.core.Fuel
import lk.assetengineering.fuel_comsumption_tracker.data.Asset
import lk.assetengineering.fuel_comsumption_tracker.data.Movement
import lk.assetengineering.fuel_comsumption_tracker.data.Station
import lk.assetengineering.fuel_comsumption_tracker.data.Tablet
import lk.assetengineering.fuel_comsumption_tracker.print.SlipPrinter
import lk.assetengineering.fuel_comsumption_tracker.ui.Actions
import lk.assetengineering.fuel_comsumption_tracker.ui.AssetRow
import lk.assetengineering.fuel_comsumption_tracker.ui.Badge
import lk.assetengineering.fuel_comsumption_tracker.ui.Banner
import lk.assetengineering.fuel_comsumption_tracker.ui.Card
import lk.assetengineering.fuel_comsumption_tracker.ui.Field
import lk.assetengineering.fuel_comsumption_tracker.ui.GoldButton
import lk.assetengineering.fuel_comsumption_tracker.ui.Keypad
import lk.assetengineering.fuel_comsumption_tracker.ui.ListRow
import lk.assetengineering.fuel_comsumption_tracker.ui.LitresPanel
import lk.assetengineering.fuel_comsumption_tracker.ui.Nav
import lk.assetengineering.fuel_comsumption_tracker.ui.PlainButton
import lk.assetengineering.fuel_comsumption_tracker.ui.Rounded
import lk.assetengineering.fuel_comsumption_tracker.ui.Route
import lk.assetengineering.fuel_comsumption_tracker.ui.Screen
import lk.assetengineering.fuel_comsumption_tracker.ui.SlipPreview
import lk.assetengineering.fuel_comsumption_tracker.ui.Stat
import lk.assetengineering.fuel_comsumption_tracker.ui.Tone
import lk.assetengineering.fuel_comsumption_tracker.ui.theme.AF
import java.io.File

@Composable
private fun PhotoBox(file: File?, label: String, onTake: () -> Unit) {
    val bitmap = remember(file?.path) { file?.let { BitmapFactory.decodeFile(it.path, BitmapFactory.Options().apply { inSampleSize = 4 }) } }
    Row(Modifier.fillMaxWidth().clip(Rounded).background(AF.Card).clickable(onClick = onTake).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (bitmap != null) {
            Image(bitmap.asImageBitmap(), contentDescription = label, contentScale = ContentScale.Crop, modifier = Modifier.size(72.dp).clip(Rounded))
        } else {
            Box(Modifier.size(72.dp).clip(Rounded).background(AF.Mint), contentAlignment = Alignment.Center) {
                lk.assetengineering.fuel_comsumption_tracker.ui.AfIcon("camera", AF.Green, 36.dp)
            }
        }
        Column(Modifier.padding(start = 14.dp)) {
            Text(if (bitmap != null) "Photo taken" else label, fontSize = 19.sp, fontWeight = FontWeight.Medium)
            Text(if (bitmap != null) "Tap to take it again. The first upload is kept for audit." else "The original photo is kept for audit", fontSize = 15.sp, color = AF.Muted)
        }
    }
}

// ---------------------------------------------------------------- Add fuel (receipt)

@Composable
fun ReceiveScreen(tablet: Tablet, nav: Nav, actions: Actions, sync: () -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    var reference by rememberSaveable { mutableStateOf("") }
    var expected by rememberSaveable { mutableStateOf("") }
    var photoPath by rememberSaveable { mutableStateOf<String?>(null) }
    var confirming by remember { mutableStateOf(false) }
    val ml = Fuel.parseMl(text)
    val expectedMl = Fuel.parseMl(expected)
    val store = tablet.store

    Screen("Add fuel", onBack = { if (confirming) confirming = false else nav.back() }, onHome = { nav.home() }, context = "Store ${store?.code ?: ""}") {
        TwoColumns(leftWeight = 1.3f, rightWeight = 1f, left = {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Hint("Count what actually went into the tank or barrels.")
                LitresPanel(text)
                Field("PO or delivery note number", reference, { reference = it.take(40) })
                Field("Litres on the delivery note (if any)", expected, { expected = it.filter { c -> c.isDigit() || c == '.' }.take(8) }, numeric = true)
                PhotoBox(photoPath?.let { File(it) }, "Photo of the delivery note") { actions.takePhoto { f -> if (f != null) photoPath = f.path } }
                if (ml != null && expectedMl != null && ml < expectedMl) Banner("${Fuel.litresWithUnit(expectedMl - ml)} less than the delivery note. The admin will see it.", Tone.Warn)
            }
            if (confirming && ml != null) {
                Card(Modifier.fillMaxWidth(), color = AF.Mint) {
                    Text("Add ${Fuel.litresWithUnit(ml)} to ${store?.code ?: "the store"}?", fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                    Text("Stock after: ${Fuel.litresWithUnit(tablet.stockMl() + ml)}", fontSize = 17.sp)
                }
                GoldButton("Confirm and print") {
                    val m = tablet.receive(ml, expectedMl, reference, photoPath?.let { File(it) })
                    sync()
                    nav.finish(Route.Saved(m.id))
                }
            } else {
                GoldButton("Next: check and print", enabled = ml != null && ml > 0) { confirming = true }
            }
        }, right = {
            Keypad({ text = Fuel.keypad(text, it); confirming = false }, modifier = Modifier.fillMaxWidth(), keyHeight = 72.dp)
            PlainButton("Cancel") { nav.home() }
        })
    }
}

// ---------------------------------------------------------------- Outside station fuel

@Composable
fun OutsideScreen(tablet: Tablet, nav: Nav, actions: Actions, asset: Asset, method: String, sync: () -> Unit) {
    val stations = remember(tablet.version) { tablet.db.stations() }
    var stationId by rememberSaveable { mutableStateOf(stations.singleOrNull()?.id) }
    var text by rememberSaveable { mutableStateOf("") }
    var receiptNo by rememberSaveable { mutableStateOf("") }
    var authorised by rememberSaveable { mutableStateOf("") }
    var reading by rememberSaveable { mutableStateOf("") }
    var mismatch by rememberSaveable { mutableStateOf(false) }
    var photoPath by rememberSaveable { mutableStateOf<String?>(null) }
    var confirming by remember { mutableStateOf(false) }
    val station: Station? = stations.firstOrNull { it.id == stationId }
    val ml = Fuel.parseMl(text)
    val authorisedMl = Fuel.parseMl(authorised)
    val duplicate = if (station != null && receiptNo.isNotBlank()) tablet.receiptSeen(station.id, receiptNo) else null
    val ready = station != null && ml != null && ml > 0 && receiptNo.isNotBlank() && duplicate == null

    Screen("Outside station fuel", onBack = { if (confirming) confirming = false else nav.back() }, onHome = { nav.home() }) {
        TwoColumns(leftWeight = 1.3f, rightWeight = 1f, left = {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                AssetRow(asset, sub = "Tap to change", onClick = { nav.back() })
                Hint("Which station?")
                if (stations.isEmpty()) Banner("No stations yet. Ask your supervisor to add them in the admin app.", Tone.Warn)
                for (s in stations) ListRow("station", s.label, selected = s.id == stationId, onClick = { stationId = s.id }) {}
                PhotoBox(photoPath?.let { File(it) }, "Photo of the station receipt") { actions.takePhoto { f -> if (f != null) photoPath = f.path } }
                Field("Receipt number", receiptNo, { receiptNo = it.take(40) })
                if (duplicate != null) Banner("Receipt ${receiptNo.trim()} is already recorded (${duplicate.slipNo}, ${duplicate.target}). Nothing was added.", Tone.Bad)
                Field("Litres on the company slip (authorised, if any)", authorised, { authorised = it.filter { c -> c.isDigit() || c == '.' }.take(8) }, numeric = true)
                Field(if (asset.isMachine) "Machine hours (if you can see them)" else "Odometer km (if you can see it)", reading,
                    { reading = it.filter { c -> c.isDigit() || c == '.' }.take(10) }, numeric = true)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("The plate on the receipt is different", fontSize = 18.sp, modifier = Modifier.weight(1f))
                    Switch(checked = mismatch, onCheckedChange = { mismatch = it })
                }
            }
        }, right = {
            Text("Litres on the receipt", fontSize = 16.sp, color = AF.Muted)
            LitresPanel(text)
            if (ml != null && authorisedMl != null && ml < authorisedMl) Banner("${Fuel.litresWithUnit(authorisedMl - ml)} below the slip. Only the receipt litres count.", Tone.Warn)
            if (confirming && ready) {
                Card(Modifier.fillMaxWidth(), color = AF.Mint) {
                    Text("${Fuel.litresWithUnit(ml!!)} for ${asset.plate}", fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                    Text("At ${station!!.label}, receipt ${receiptNo.trim()}. Store stock does not change.", fontSize = 16.sp)
                }
                GoldButton("Confirm and print") {
                    val m = tablet.outside(asset, station!!, ml!!, authorisedMl, receiptNo, reading, mismatch, method, photoPath?.let { File(it) })
                    sync()
                    nav.finish(Route.Saved(m.id))
                }
            } else {
                Keypad({ text = Fuel.keypad(text, it) }, modifier = Modifier.fillMaxWidth().weight(1f), keyHeight = 60.dp)
                GoldButton("Next: check and print", enabled = ready) { confirming = true }
            }
        })
    }
}

// ---------------------------------------------------------------- Check stock

@Composable
fun CountScreen(tablet: Tablet, nav: Nav, sync: () -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf("") }
    var sent by remember { mutableStateOf(false) }
    val recorded = tablet.stockMl()
    val counted = Fuel.parseMl(text)
    val diff = counted?.let { it - recorded }

    Screen("Check stock", onBack = { nav.back() }, onHome = { nav.home() }, context = "Store ${tablet.store?.code ?: ""}") {
        TwoColumns(leftWeight = 1.2f, rightWeight = 1f, left = {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Stat("Recorded", Fuel.litresWithUnit(recorded), Modifier.weight(1f))
                Stat("Measured", if (counted == null) "–" else Fuel.litresWithUnit(counted), Modifier.weight(1f))
            }
            if (sent) {
                Banner("Sent. ${if (diff == 0L) "The stock matches." else "Your supervisor will review the difference."}", Tone.Ok)
                Spacer(Modifier.weight(1f))
                GoldButton("Done") { nav.home() }
            } else {
                if (diff != null) when {
                    diff == 0L -> Banner("Matches the recorded stock.", Tone.Ok)
                    diff < 0 -> Banner("${Fuel.litresWithUnit(-diff)} short. A supervisor will review it.", Tone.Warn)
                    else -> Banner("${Fuel.litresWithUnit(diff)} more than recorded. A supervisor will review it.", Tone.Warn)
                }
                Field("Reason or note (optional)", note, { note = it.take(200) })
                Hint("Stock changes only if the admin approves. The recorded balance stays in history.")
                Spacer(Modifier.weight(1f))
                GoldButton("Send for review", enabled = counted != null) {
                    tablet.count(counted!!, note)
                    sync()
                    sent = true
                }
            }
        }, right = {
            Text("Enter measured litres", fontSize = 16.sp, color = AF.Muted)
            LitresPanel(text)
            Keypad({ if (!sent) text = Fuel.keypad(text, it) }, modifier = Modifier.fillMaxWidth(), keyHeight = 60.dp)
        })
    }
}

// ---------------------------------------------------------------- Past slips

private fun movementIcon(m: Movement) = when {
    m.kind == "receipt" -> "add"
    m.kind == "outside" -> "station"
    m.destType == "site" -> "site"
    m.assetKind == "machine" -> "machine"
    m.kind == "issue" -> "truck"
    else -> "stock"
}

@Composable
private fun UploadBadge(m: Movement) = when (m.pending) {
    1 -> Badge("Waiting to upload", AF.Warn, AF.WarnInk)
    2 -> Badge("Not accepted", AF.Red, AF.RedInk)
    else -> if (m.erpStatus == "posted") Badge("Posted", AF.Mint, AF.Green) else Badge("Uploaded", AF.Mint, AF.Green)
}

@Composable
fun SlipsScreen(tablet: Tablet, nav: Nav) {
    val v = tablet.version
    val list = remember(v) { tablet.db.movements(200) }
    Screen("Past slips", onBack = { nav.back() }, onHome = { nav.home() }) {
        if (list.isEmpty()) Hint("No slips yet.")
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(list, key = { it.id }) { m ->
                val what = when (m.kind) {
                    "issue" -> "${Fuel.litresWithUnit(m.litresMl)} · ${m.target}"
                    "receipt" -> "${Fuel.litresWithUnit(m.litresMl)} received"
                    "outside" -> "${Fuel.litresWithUnit(m.litresMl)} · ${m.target} · ${m.stationName ?: ""}"
                    "opening" -> "Opening stock ${Fuel.litresWithUnit(m.litresMl)}"
                    else -> "Adjustment ${Fuel.litresWithUnit(m.storeDeltaMl)} · ${m.note}"
                }
                ListRow(movementIcon(m), m.slipNo, "$what · ${Fuel.shortWhen(m.occurredAt)}", onClick = { nav.go(Route.Slip(m.id)) }) { UploadBadge(m) }
            }
        }
        PlainButton("Back to home") { nav.home() }
    }
}

@Composable
fun SlipScreen(tablet: Tablet, nav: Nav, actions: Actions, movementId: String) {
    val v = tablet.version
    val m = remember(v, movementId) { tablet.db.movement(movementId) } ?: return
    val fixes = remember(v, movementId) { tablet.db.corrections(movementId) }
    val store = tablet.store ?: return
    var printing by remember { mutableStateOf(false) }
    var printError by remember { mutableStateOf<String?>(null) }
    val asset = m.assetId?.let { remember(it) { tablet.db.assetById(it) } }

    Screen("Slip ${m.slipNo}", onBack = { nav.back() }, onHome = { nav.home() }) {
        TwoColumns(left = {
            SlipPreview(m.title, SlipPrinter.lines(m, store), Fuel.litresWithUnit(m.litresMl), Modifier.fillMaxWidth())
        }, right = {
            Row { UploadBadge(m) }
            if (m.pending == 2) Banner("The office did not accept this slip: ${m.uploadError ?: ""}. Tell your supervisor.", Tone.Bad)
            for (f in fixes) {
                Banner("Fix asked: ${Fuel.litresWithUnit(f.proposedMl)} · ${when (f.status) {
                    "approved" -> "approved"; "rejected" -> "not approved${if (f.decisionNote.isNotBlank()) ": " + f.decisionNote else ""}"
                    "refused" -> "not accepted"; else -> "waiting for the admin"
                }}", if (f.status == "approved") Tone.Ok else Tone.Warn)
            }
            printError?.let { Banner("The slip did not print. $it", Tone.Bad) }
            GoldButton(if (printing) "Printing…" else "Reprint slip", enabled = !printing) {
                printing = true
                actions.print(m.id, true) { error -> printing = false; printError = error }
            }
            if (m.kind in listOf("issue", "receipt", "outside") && m.pending != 2 && fixes.none { it.status == "open" }) {
                Card(Modifier.fillMaxWidth(), color = AF.Warn) {
                    Text("Need to fix a saved entry?", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = AF.WarnInk)
                    Text("Saved slips cannot be changed. Ask for a correction with a reason; an admin approves it.", fontSize = 15.sp, color = AF.WarnInk)
                }
                PlainButton("Ask the admin to fix the litres") { nav.go(Route.Fix(m.id)) }
            }
            if (asset != null) PlainButton("Fuel history of ${asset.plate}") { nav.go(Route.History(asset)) }
            Spacer(Modifier.weight(1f))
            PlainButton("Back to list") { nav.back() }
        })
    }
}

@Composable
fun FixScreen(tablet: Tablet, nav: Nav, movementId: String, sync: () -> Unit) {
    val m = remember(movementId) { tablet.db.movement(movementId) } ?: return
    var text by rememberSaveable { mutableStateOf("") }
    var reason by rememberSaveable { mutableStateOf("") }
    val ml = Fuel.parseMl(text)
    val reasons = listOf("Typed the wrong litres", "The pump meter showed a different amount", "Fuel was returned to the store")
    Screen("Ask the admin to fix", onBack = { nav.back() }, onHome = { nav.home() }) {
        TwoColumns(leftWeight = 1.2f, rightWeight = 1f, left = {
            Card(Modifier.fillMaxWidth()) {
                Text("${m.slipNo} · ${m.target.ifEmpty { "store" }}", fontSize = 18.sp)
                Text("Saved: ${Fuel.litresWithUnit(m.litresMl)}", fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
            }
            Text("Correct litres", fontSize = 16.sp, color = AF.Muted)
            LitresPanel(text)
            Text("Why?", fontSize = 16.sp, color = AF.Muted)
            for (r in reasons) ListRow("fix", r, selected = reason == r, onClick = { reason = r }) {}
            Field("Or type the reason", reason, { reason = it.take(200) })
            Spacer(Modifier.weight(1f))
            GoldButton("Send to the admin", enabled = ml != null && ml != m.litresMl && reason.trim().length >= 2) {
                tablet.askToFix(m, ml!!, reason)
                sync()
                nav.back()
            }
        }, right = {
            Keypad({ text = Fuel.keypad(text, it) }, modifier = Modifier.fillMaxWidth(), keyHeight = 64.dp)
            PlainButton("Cancel") { nav.back() }
        })
    }
}

@Composable
fun HistoryScreen(tablet: Tablet, nav: Nav, asset: Asset) {
    var list by remember { mutableStateOf<List<Movement>?>(null) }
    var online by remember { mutableStateOf(true) }
    LaunchedEffect(asset.id) {
        val (found, fromServer) = tablet.history(asset)
        list = found; online = fromServer
    }
    Screen(asset.plate, onBack = { nav.back() }, onHome = { nav.home() }, context = "Fuel history") {
        val rows = list
        if (rows == null) Hint("Loading…") else {
            val week = rows.filter { it.occurredAt > System.currentTimeMillis() - 7L * 86_400_000 && it.kind != "adjustment" }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Stat("This week", Fuel.litresWithUnit(week.sumOf { it.litresMl }), Modifier.weight(1f))
                Stat("Fills this week", week.size.toString(), Modifier.weight(1f))
            }
            Spacer(Modifier.height(10.dp))
            if (!online) Banner("Offline: showing this tablet's records only.", Tone.Warn)
            LazyColumn(Modifier.weight(1f).padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(rows, key = { it.id }) { m ->
                    ListRow(movementIcon(m), "${Fuel.litresWithUnit(m.litresMl)} · ${if (m.kind == "outside") m.stationName ?: "Outside" else m.kind.replaceFirstChar { it.uppercase() }}",
                        "${Fuel.shortWhen(m.occurredAt)} · ${m.slipNo}${if (m.reading.isNotBlank()) " · reading ${m.reading}" else ""}")
                }
            }
        }
    }
}
