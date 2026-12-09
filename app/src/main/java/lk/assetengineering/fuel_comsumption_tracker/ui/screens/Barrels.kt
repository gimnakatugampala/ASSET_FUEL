package lk.assetengineering.fuel_comsumption_tracker.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import lk.assetengineering.fuel_comsumption_tracker.core.Fuel
import lk.assetengineering.fuel_comsumption_tracker.data.BarrelStatus
import lk.assetengineering.fuel_comsumption_tracker.data.Tablet
import lk.assetengineering.fuel_comsumption_tracker.ui.Actions
import lk.assetengineering.fuel_comsumption_tracker.ui.AfIcon
import lk.assetengineering.fuel_comsumption_tracker.ui.Banner
import lk.assetengineering.fuel_comsumption_tracker.ui.Card
import lk.assetengineering.fuel_comsumption_tracker.ui.Field
import lk.assetengineering.fuel_comsumption_tracker.ui.GoldButton
import lk.assetengineering.fuel_comsumption_tracker.ui.ListRow
import lk.assetengineering.fuel_comsumption_tracker.ui.Nav
import lk.assetengineering.fuel_comsumption_tracker.ui.PlainButton
import lk.assetengineering.fuel_comsumption_tracker.ui.Rounded
import lk.assetengineering.fuel_comsumption_tracker.ui.Route
import lk.assetengineering.fuel_comsumption_tracker.ui.Screen
import lk.assetengineering.fuel_comsumption_tracker.ui.Tone
import lk.assetengineering.fuel_comsumption_tracker.ui.theme.AF

/** The barrel register of this location: scan a barrel's QR label, or pick it from the list. */
@Composable
fun BarrelsScreen(tablet: Tablet, nav: Nav, actions: Actions) {
    val barrels = remember(tablet.version) { tablet.barrels() }
    var search by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf("") }
    val shown = barrels.filter { search.isBlank() || it.code.contains(search.trim(), true) }

    Screen("Barrels", onBack = { nav.back() }, onHome = { nav.home() }, context = "Barrel register") {
        TwoColumns(leftWeight = 0.8f, rightWeight = 1.6f, left = {
            Column(
                Modifier.fillMaxWidth().weight(1f).clip(Rounded).background(AF.Green)
                    .clickable {
                        problem = ""
                        actions.scanQr { contents ->
                            val code = Fuel.qrCode(contents) ?: return@scanQr
                            val b = tablet.barrelFromQr(code)
                            if (b == null) problem = "This label ($code) is not a barrel of this location." else nav.go(Route.Barrel(b.id))
                        }
                    }.padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
            ) {
                AfIcon("qr", Color.White, 64.dp)
                Spacer(Modifier.height(14.dp))
                Text("Scan barrel label", fontSize = 30.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
            }
            if (problem.isNotEmpty()) Banner(problem, Tone.Bad)
            Hint("A barrel's status is only where it is. Fuel stock changes only with Give fuel, Add fuel and stock counts.")
        }, right = {
            Field("Search barrel number", search, { search = it.take(20) })
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(shown, key = { it.id }) { b ->
                    ListRow("stock", b.code, listOfNotNull(BarrelStatus.label(b.status), b.siteCode?.let { "Site $it" }, tablet.storeCode(b.storeId))
                        .joinToString(" · "), onClick = { nav.go(Route.Barrel(b.id)) })
                }
                if (shown.isEmpty()) item { Hint("No barrels. The admin registers barrels and prints their labels.") }
            }
        })
    }
}

/** Change where one barrel is. "Lost" needs a reason and waits for the admin. */
@Composable
fun BarrelScreen(tablet: Tablet, nav: Nav, barrelId: String, sync: () -> Unit) {
    val b = remember(tablet.version, barrelId) { tablet.db.barrel(barrelId) } ?: return
    val sites = remember(tablet.version) { tablet.db.sites() }
    var status by rememberSaveable { mutableStateOf<String?>(null) }
    var siteCode by rememberSaveable { mutableStateOf<String?>(b.siteCode) }
    var note by rememberSaveable { mutableStateOf("") }
    var saved by rememberSaveable { mutableStateOf(false) }
    val needsSite = status == "at_site" || status == "in_use"
    val ready = status != null && status != b.status && (!needsSite || siteCode != null) && (status != "lost" || note.isNotBlank())

    Screen("Barrel ${b.code}", onBack = { nav.back() }, onHome = { nav.home() }, context = "Barrel register") {
        TwoColumns(leftWeight = 1f, rightWeight = 1.2f, left = {
            Card(Modifier.fillMaxWidth()) {
                Text("Now", fontSize = 15.sp, color = AF.Muted)
                Text(BarrelStatus.label(b.status), fontSize = 34.sp, fontWeight = FontWeight.SemiBold)
                b.siteCode?.let { Text("Site $it", fontSize = 18.sp) }
                Text("Owned by ${tablet.storeCode(b.storeId)}", fontSize = 15.sp, color = AF.Muted)
            }
            if (!b.active) Banner("This barrel is ${BarrelStatus.label(b.status).lowercase()}. Ask the admin if it was found.", Tone.Warn)
            if (saved) Banner(if (status == "lost") "Loss reported. The admin decides; the barrel keeps its status until then." else "Saved.", Tone.Ok)
            Spacer(Modifier.weight(1f))
            if (saved) GoldButton("Done") { nav.back() }
            else GoldButton(if (status == "lost") "Send loss report" else "Save", enabled = ready && b.active) {
                tablet.setBarrelStatus(b, status!!, if (needsSite) siteCode else null, note)
                sync()
                saved = true
            }
            PlainButton("Cancel") { nav.back() }
        }, right = {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Hint("Where is it now?")
                for ((value, label) in BarrelStatus.choices) {
                    ListRow(if (value == "lost") "warn" else "stock", label, if (value == b.status) "Current" else "",
                        selected = status == value, onClick = { if (!saved) status = value })
                }
                if (needsSite) {
                    Hint("Which site?")
                    for (s in sites) ListRow("site", s.code, s.name, selected = siteCode == s.code, onClick = { siteCode = s.code })
                }
                Field(if (status == "lost") "Reason (required), e.g. not found after unloading" else "Note (optional)", note, { note = it.take(200) })
            }
        })
    }
}
