package lk.assetengineering.fuel_comsumption_tracker.ui.screens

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import lk.assetengineering.fuel_comsumption_tracker.core.Fuel
import lk.assetengineering.fuel_comsumption_tracker.data.Tablet
import lk.assetengineering.fuel_comsumption_tracker.ui.Actions
import lk.assetengineering.fuel_comsumption_tracker.ui.AfIcon
import lk.assetengineering.fuel_comsumption_tracker.ui.Banner
import lk.assetengineering.fuel_comsumption_tracker.ui.Card
import lk.assetengineering.fuel_comsumption_tracker.ui.Job
import lk.assetengineering.fuel_comsumption_tracker.ui.ListRow
import lk.assetengineering.fuel_comsumption_tracker.ui.Nav
import lk.assetengineering.fuel_comsumption_tracker.ui.Rounded
import lk.assetengineering.fuel_comsumption_tracker.ui.Route
import lk.assetengineering.fuel_comsumption_tracker.ui.Screen
import lk.assetengineering.fuel_comsumption_tracker.ui.Tone
import lk.assetengineering.fuel_comsumption_tracker.ui.theme.AF

@Composable
fun HomeScreen(tablet: Tablet, nav: Nav, actions: Actions) {
    @Suppress("UNUSED_VARIABLE") val v = tablet.version // read again after every change
    val store = tablet.store ?: return
    val tank = tablet.tank ?: store
    val stock = tablet.stockMl(tank)
    val sync = tablet.sync

    Screen("Asset Fuel", context = "${store.locationName.ifEmpty { store.locationCode }} · ${tank.code} · ${tablet.keeper?.name ?: ""}", right = {
        Box(Modifier.size(48.dp).clip(Rounded).clickable { nav.go(Route.Settings) }, contentAlignment = Alignment.Center) {
            AfIcon("settings", Color.White)
        }
        Box(Modifier.size(48.dp).clip(Rounded).clickable { tablet.signOut() }, contentAlignment = Alignment.Center) {
            AfIcon("logout", Color.White)
        }
    }) {
        TwoColumns(leftWeight = 1.25f, rightWeight = 1f, left = {
            BigTile("give", "Give fuel", "Scan a vehicle or machine QR label, or choose a site", AF.Green, Color.White,
                Modifier.weight(1f)) { nav.go(Route.Choose(Job.Give)) }
            BigTile("add", "Add fuel", "A bowser or barrels arrived at this store", AF.Peach, AF.PeachInk,
                Modifier.weight(1f)) { nav.go(Route.Receive) }
        }, right = {
            TankPicker(tablet, actions, "Giving and adding fuel from tank")
            Card(Modifier.fillMaxWidth()) {
                Text(if (tablet.manyTanks) "Recorded stock · ${tank.code}" else "Recorded stock", fontSize = 16.sp, color = AF.Muted)
                Text(Fuel.litresWithUnit(stock), fontSize = 52.sp, fontWeight = FontWeight.SemiBold,
                    color = if (stock < 0) AF.RedInk else AF.Green)
                Text(
                    when {
                        sync.running -> "Uploading…"
                        sync.waiting == 0 && sync.lastOkAt > 0 -> "Everything uploaded · ${Fuel.shortWhen(sync.lastOkAt)}"
                        sync.waiting > 0 -> "${sync.waiting} waiting to upload. Saved on this tablet."
                        else -> "Not yet in touch with the office"
                    }, fontSize = 15.sp, color = AF.Muted,
                )
            }
            MeterDue(tablet) { nav.go(Route.Meter(it.id)) }
            for (ask in remember(tablet.version) { tablet.db.photoRequests() }) {
                Card(Modifier.fillMaxWidth(), color = AF.Warn, onClick = { nav.go(Route.AddPhoto(ask.movementId)) }) {
                    Text("Photo needed · ${ask.slipNo}", fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = AF.WarnInk)
                    Text("${ask.note.ifBlank { "The admin asked for a photo of this receipt." }} Tap to add it.", fontSize = 15.sp, color = AF.Ink)
                }
            }
            val transit = remember(tablet.version) { tablet.tanks.flatMap { tablet.db.inTransit(it.id) } }
            if (transit.isNotEmpty()) Card(Modifier.fillMaxWidth(), color = AF.Mint, onClick = { nav.go(Route.Receive) }) {
                Text("In transit · ${Fuel.litresWithUnit(transit.sumOf { it.litresMl })}", fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = AF.Green)
                Text("${transit.size} deliver${if (transit.size == 1) "y" else "ies"} not in stock yet. Tap when it arrives.", fontSize = 15.sp, color = AF.Ink)
            }
            if (sync.refused > 0) Banner("${sync.refused} slip(s) were not accepted by the office. Open Past slips and tell your supervisor.", Tone.Bad)
            else if (sync.lastError.isNotEmpty() && sync.waiting > 0) Banner("Offline. Keep working: slips upload when the internet is back.", Tone.Warn)
            ListRow("station", "Outside station fuel", "For a vehicle, or fuel bought into barrels", onClick = { nav.go(Route.OutsideChoice) })
            ListRow("stock", "Check stock", "Measure the tank or barrels", onClick = { nav.go(Route.Count) })
            ListRow("truck", "Send fuel to another store", "A bowser or barrels taken to a site store", onClick = { nav.go(Route.Transfer) })
            if (tablet.tracksBarrels) ListRow("qr", "Barrels", "Scan a barrel label to update where it is", onClick = { nav.go(Route.Barrels) })
            tablet.meterTanks().let { meters ->
                if (meters.isNotEmpty()) ListRow("stock", "Pump meter reading", meters.joinToString(" · ") { it.code },
                    onClick = { nav.go(Route.Meter((meters.firstOrNull { it.id == tank.id } ?: meters.first()).id)) })
            }
            ListRow("receipt", "Past slips", "Reprint, or ask the admin to fix one", onClick = { nav.go(Route.Slips) })
        })
    }
}

@Composable
private fun BigTile(icon: String, title: String, sub: String, color: Color, ink: Color, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.fillMaxWidth().heightIn(min = 160.dp).clip(Rounded).background(color).clickable(onClick = onClick).padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        AfIcon(icon, ink, 44.dp)
        Spacer(Modifier.height(10.dp))
        Text(title, fontSize = 36.sp, fontWeight = FontWeight.SemiBold, color = ink)
        Text(sub, fontSize = 17.sp, color = ink.copy(alpha = 0.85f), textAlign = TextAlign.Center)
    }
}
