package lk.assetengineering.fuel_comsumption_tracker.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import lk.assetengineering.fuel_comsumption_tracker.R
import lk.assetengineering.fuel_comsumption_tracker.core.Fuel
import lk.assetengineering.fuel_comsumption_tracker.data.StoreInfo
import lk.assetengineering.fuel_comsumption_tracker.data.Tablet
import lk.assetengineering.fuel_comsumption_tracker.ui.*
import lk.assetengineering.fuel_comsumption_tracker.ui.theme.AF
import lk.assetengineering.fuel_comsumption_tracker.ui.theme.Gap

/** "KDW-FUEL2" for the screen's context line when the location has more than one tank, else "". */
fun tankContext(tablet: Tablet): String = if (tablet.manyTanks) tablet.tank?.code ?: "" else ""

/**
 * Which tank fuel goes from or into, at a location with more than one. The storekeeper taps a tank,
 * or scans the QR label on the tank or pump. Shows nothing when there is only one tank.
 */
@Composable
fun TankPicker(tablet: Tablet, actions: Actions, title: String = stringResource(R.string.tank_which)) {
    if (!tablet.manyTanks) return
    @Suppress("UNUSED_VARIABLE") val v = tablet.version
    val ctx = LocalContext.current
    var problem by remember { mutableStateOf("") }
    val current = tablet.tank
    Card(Modifier.fillMaxWidth()) {
        Text(title, fontSize = 16.sp, color = AF.Muted)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Gap.s)) {
            for (t in tablet.tanks) {
                val on = t.id == current?.id
                Column(
                    Modifier.widthIn(min = 140.dp).heightIn(min = 76.dp).clip(Rounded).background(if (on) AF.Green else AF.Cream)
                        .then(if (on) Modifier else Modifier.border(1.dp, AF.Line, Rounded))
                        .clickable(role = Role.Tab) { problem = ""; tablet.chooseTank(t.id) }.padding(Gap.m),
                ) {
                    Text(t.code, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = if (on) Color.White else AF.Ink, maxLines = 1)
                    Text(Fuel.litresWithUnit(tablet.stockMl(t)), fontSize = 15.sp, color = if (on) Color.White.copy(alpha = 0.85f) else AF.Muted)
                }
            }
        }
        Spacer(Modifier.height(Gap.xs))
        PlainButton(stringResource(R.string.tank_scan), icon = "qr") {
            actions.scanQr { contents ->
                val code = Fuel.qrCode(contents) ?: return@scanQr
                val t = tablet.tankFromQr(code)
                problem = if (t == null) ctx.getString(R.string.tank_not_here, code) else { tablet.chooseTank(t.id); "" }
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
            Text(stringResource(R.string.meter_due, meterDueName(due), t.code), fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = AF.PeachInk)
            Text(stringResource(R.string.meter_due_body), fontSize = 15.sp, color = AF.Ink)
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

    Screen(stringResource(R.string.meter_title), onBack = { nav.back() }, onHome = { nav.home() },
        context = stringResource(R.string.tank_x, t.code), footer = {
            if (saved) {
                GoldButton(stringResource(R.string.done)) { nav.home() }
            } else {
                PlainButton(stringResource(R.string.cancel), modifier = Modifier.weight(1f)) { nav.back() }
                GoldButton(stringResource(R.string.meter_save), enabled = reading != null, modifier = Modifier.weight(1.6f)) {
                    tablet.readMeter(t, reading!!, note)
                    sync()
                    saved = true
                }
            }
        }) {
        KeypadPanes(leftWeight = 1.2f, top = {
            Heading(tablet.meterDue(t)?.let { stringResource(R.string.meter_reading_due, meterDueName(it)) } ?: stringResource(R.string.meter_reading))
            Hint(stringResource(R.string.meter_hint, t.code))
            LitresPanel(text)
        }, keypad = {
            Keypad({ if (!saved) text = Fuel.keypad(text, it, maxWhole = 9) }, modifier = Modifier.fillMaxWidth())
        }, rest = {
            if (last != null) Card(Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.meter_last), fontSize = 15.sp, color = AF.Muted)
                Text(Fuel.litresWithUnit(last.readingMl), fontSize = 28.sp, fontWeight = FontWeight.SemiBold)
                Text(Fuel.shortWhen(last.occurredAt), fontSize = 15.sp, color = AF.Muted)
            }
            if (pumped != null && slips != null) Row(horizontalArrangement = Arrangement.spacedBy(Gap.m)) {
                Stat(stringResource(R.string.meter_pumped), Fuel.litresWithUnit(pumped), Modifier.weight(1f))
                Stat(stringResource(R.string.meter_on_slips), Fuel.litresWithUnit(slips), Modifier.weight(1f))
            }
            when {
                saved -> Banner(stringResource(R.string.meter_saved), Tone.Ok)
                pumped != null && pumped < 0 -> Banner(stringResource(R.string.meter_lower), Tone.Bad)
                pumped != null && slips != null && kotlin.math.abs(pumped - slips) > 5_000 ->
                    Banner(stringResource(R.string.meter_differs, Fuel.litresWithUnit(kotlin.math.abs(pumped - slips))), Tone.Warn)
            }
            if (!saved) Field(stringResource(R.string.meter_note), note, { note = it.take(200) })
        })
    }
}
