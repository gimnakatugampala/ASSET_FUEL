package lk.assetengineering.fuel_comsumption_tracker.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import lk.assetengineering.fuel_comsumption_tracker.core.Fuel
import lk.assetengineering.fuel_comsumption_tracker.data.StoreInfo
import lk.assetengineering.fuel_comsumption_tracker.data.Tablet
import lk.assetengineering.fuel_comsumption_tracker.ui.Actions
import lk.assetengineering.fuel_comsumption_tracker.ui.Banner
import lk.assetengineering.fuel_comsumption_tracker.ui.Card
import lk.assetengineering.fuel_comsumption_tracker.ui.Field
import lk.assetengineering.fuel_comsumption_tracker.ui.GoldButton
import lk.assetengineering.fuel_comsumption_tracker.ui.Keypad
import lk.assetengineering.fuel_comsumption_tracker.ui.LitresPanel
import lk.assetengineering.fuel_comsumption_tracker.ui.Nav
import lk.assetengineering.fuel_comsumption_tracker.ui.PlainButton
import lk.assetengineering.fuel_comsumption_tracker.ui.Rounded
import lk.assetengineering.fuel_comsumption_tracker.ui.Screen
import lk.assetengineering.fuel_comsumption_tracker.ui.Stat
import lk.assetengineering.fuel_comsumption_tracker.ui.Tone
import lk.assetengineering.fuel_comsumption_tracker.ui.theme.AF

/** "KDW-FUEL2" for the screen's context line when the location has more than one tank, else "". */
fun tankContext(tablet: Tablet): String = if (tablet.manyTanks) tablet.tank?.code ?: "" else ""

/**
 * Which tank fuel goes from or into, at a location with more than one. The storekeeper taps a tank,
 * or scans the QR label on the tank or pump. Shows nothing when there is only one tank.
 */
@Composable
fun TankPicker(tablet: Tablet, actions: Actions, title: String = "Which tank?") {
    if (!tablet.manyTanks) return
    @Suppress("UNUSED_VARIABLE") val v = tablet.version
    var problem by remember { mutableStateOf("") }
    val current = tablet.tank
    Card(Modifier.fillMaxWidth()) {
        Text(title, fontSize = 16.sp, color = AF.Muted)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (t in tablet.tanks) {
                val on = t.id == current?.id
                Column(
                    Modifier.weight(1f).heightIn(min = 72.dp).clip(Rounded).background(if (on) AF.Green else AF.Cream)
                        .then(if (on) Modifier else Modifier.border(1.dp, AF.Line, Rounded)).clickable { problem = ""; tablet.chooseTank(t.id) }
                        .padding(10.dp),
                ) {
                    Text(t.code, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = if (on) Color.White else AF.Ink, maxLines = 1)
                    Text(Fuel.litresWithUnit(tablet.stockMl(t)), fontSize = 15.sp, color = if (on) Color.White.copy(alpha = 0.85f) else AF.Muted)
                }
            }
        }
        PlainButton("Scan the tank QR label") {
            actions.scanQr { contents ->
                val code = Fuel.qrCode(contents) ?: return@scanQr
                val t = tablet.tankFromQr(code)
                problem = if (t == null) "That is not a tank label of this location ($code)." else { tablet.chooseTank(t.id); "" }
            }
        }
        if (problem.isNotEmpty()) Banner(problem, Tone.Bad)
    }
}

/** A reminder on Home for each tank whose pump meter reading is due. */
@Composable
fun MeterDue(tablet: Tablet, onOpen: (StoreInfo) -> Unit) {
    for (t in tablet.meterTanks()) {
        val due = tablet.meterDue(t) ?: continue
        Card(Modifier.fillMaxWidth(), color = AF.Peach, onClick = { onOpen(t) }) {
            Text("$due pump meter reading · ${t.code}", fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = AF.PeachInk)
            Text("Read the litres total on the pump and enter it. Tap here.", fontSize = 15.sp, color = AF.Ink)
        }
    }
}

/** The storekeeper types the litre total shown on the tank's pump meter. */
@Composable
fun MeterScreen(tablet: Tablet, nav: Nav, storeId: String, sync: () -> Unit) {
    @Suppress("UNUSED_VARIABLE") val v = tablet.version
    val t = tablet.tanks.firstOrNull { it.id == storeId } ?: return
    var text by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf("") }
    var saved by rememberSaveable { mutableStateOf(false) }
    val last = remember(tablet.version, saved) { if (saved) tablet.db.meters(t.id, 2).getOrNull(1) else tablet.lastMeter(t) }
    val reading = Fuel.parseMl(text)
    val pumped = if (reading != null && last != null) reading - last.readingMl else null
    val slips = last?.let { tablet.issuedSinceMl(t, it.occurredAt) }

    Screen("Pump meter", onBack = { nav.back() }, onHome = { nav.home() }, context = "Tank ${t.code}") {
        TwoColumns(leftWeight = 1.2f, rightWeight = 1f, left = {
            Text(tablet.meterDue(t)?.let { "$it reading" } ?: "Meter reading", fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
            Hint("Type the litres total shown on the pump of ${t.code}, with any number after the point.")
            if (last != null) Card(Modifier.fillMaxWidth()) {
                Text("Last reading", fontSize = 15.sp, color = AF.Muted)
                Text(Fuel.litresWithUnit(last.readingMl), fontSize = 28.sp, fontWeight = FontWeight.SemiBold)
                Text(Fuel.shortWhen(last.occurredAt), fontSize = 15.sp, color = AF.Muted)
            }
            if (pumped != null && slips != null) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Stat("Pumped since", Fuel.litresWithUnit(pumped), Modifier.weight(1f))
                Stat("On slips", Fuel.litresWithUnit(slips), Modifier.weight(1f))
            }
            when {
                saved -> Banner("Saved. The admin compares the pump with the slips.", Tone.Ok)
                pumped != null && pumped < 0 -> Banner("Lower than the last reading. Check the number on the pump.", Tone.Bad)
                pumped != null && slips != null && kotlin.math.abs(pumped - slips) > 5_000 ->
                    Banner("The pump and the slips differ by ${Fuel.litresWithUnit(kotlin.math.abs(pumped - slips))}. " +
                        "Check the number. If it is right, save it: the admin will look into it.", Tone.Warn)
            }
            if (!saved) Field("Note (optional), e.g. meter replaced", note, { note = it.take(200) })
            Spacer(Modifier.weight(1f))
            if (saved) GoldButton("Done") { nav.home() }
            else GoldButton("Save reading", enabled = reading != null) {
                tablet.readMeter(t, reading!!, note)
                sync()
                saved = true
            }
        }, right = {
            LitresPanel(text)
            Keypad({ if (!saved) text = Fuel.keypad(text, it, maxWhole = 9) }, modifier = Modifier.fillMaxWidth(), keyHeight = 64.dp)
            PlainButton("Cancel") { nav.back() }
        })
    }
}
