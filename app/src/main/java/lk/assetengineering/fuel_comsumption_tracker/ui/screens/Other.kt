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
import lk.assetengineering.fuel_comsumption_tracker.ui.Party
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
fun PhotoBox(file: File?, label: String, onTake: () -> Unit) {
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

// ---------------------------------------------------------------- Check stock

@Composable
fun CountScreen(tablet: Tablet, nav: Nav, actions: Actions, sync: () -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf("") }
    var sent by remember { mutableStateOf(false) }
    val recorded = tablet.stockMl()
    val counted = Fuel.parseMl(text)
    val diff = counted?.let { it - recorded }

    Screen("Check stock", onBack = { nav.back() }, onHome = { nav.home() }, context = "Tank ${tablet.tank?.code ?: ""}") {
        TwoColumns(leftWeight = 1.2f, rightWeight = 1f, left = {
            if (!sent) TankPicker(tablet, actions, "Which tank are you measuring?")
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
    m.kind == "purchase" -> "truck"
    m.kind == "transfer" -> "truck"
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
                    "purchase" -> "${Fuel.litresWithUnit(m.litresMl)} bought at ${m.stationName ?: ""} for ${tablet.storeCode(m.storeId)}"
                    "transfer" -> "${Fuel.litresWithUnit(m.litresMl)} sent from ${tablet.storeCode(m.storeId)} to ${tablet.storeCode(m.destStoreId)}"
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
    val store = tablet.tankOf(m) ?: return
    var printing by remember { mutableStateOf(false) }
    var printError by remember { mutableStateOf<String?>(null) }
    val asset = m.assetId?.let { remember(it) { tablet.db.assetById(it) } }

    Screen("Slip ${m.slipNo}", onBack = { nav.back() }, onHome = { nav.home() }) {
        TwoColumns(left = {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SlipPreview(m.title, SlipPrinter.lines(m, store), Fuel.litresWithUnit(m.litresMl), Modifier.fillMaxWidth())
                if (m.kind in listOf("issue", "receipt", "outside", "purchase", "transfer")) SignedBy(tablet, m)
                if (m.noPhotoReason.isNotBlank()) Banner("Typed in, no photo: ${m.noPhotoReason}", Tone.Warn)
            }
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
            if (m.kind in listOf("issue", "receipt", "outside", "purchase", "transfer") && m.pending != 2 && fixes.none { it.status == "open" }) {
                Card(Modifier.fillMaxWidth(), color = AF.Warn) {
                    Text("Need to fix a saved entry?", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = AF.WarnInk)
                    Text("Saved slips cannot be changed. Ask for a correction with a reason; an admin approves it.", fontSize = 15.sp, color = AF.WarnInk)
                }
                PlainButton("Ask the admin to fix the litres") { nav.go(Route.Fix(m.id)) }
            }
            if (m.kind in listOf("receipt", "outside", "purchase", "transfer") && m.pending != 2) {
                val added = remember(v, m.id) { tablet.db.evidenceCount(m.id) }
                PlainButton(if (added > 0) "Add another photo ($added added)" else "Add a photo of the receipt") { nav.go(Route.AddPhoto(m.id)) }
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
