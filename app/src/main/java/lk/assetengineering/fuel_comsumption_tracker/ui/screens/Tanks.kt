package lk.assetengineering.fuel_comsumption_tracker.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import lk.assetengineering.fuel_comsumption_tracker.R
import lk.assetengineering.fuel_comsumption_tracker.core.Fuel
import lk.assetengineering.fuel_comsumption_tracker.data.Tablet
import lk.assetengineering.fuel_comsumption_tracker.ui.*
import lk.assetengineering.fuel_comsumption_tracker.ui.theme.AF
import lk.assetengineering.fuel_comsumption_tracker.ui.theme.Gap

/** "KDW-FUEL2" for the screen's context line when the location has more than one tank, else "". */
fun tankContext(tablet: Tablet): String = if (tablet.manyTanks) tablet.tank?.code ?: "" else ""

/**
 * Which tank fuel goes from or into, at a location with more than one: one button per tank with its recorded stock.
 * With [scan], a small button beside them reads the QR label on the tank or pump. Shows nothing when there is only one tank.
 */
@Composable
fun TankPicker(tablet: Tablet, actions: Actions, title: String = stringResource(R.string.tank_which), scan: Boolean = true) {
    if (!tablet.manyTanks) return
    @Suppress("UNUSED_VARIABLE") val v = tablet.version
    val ctx = LocalContext.current
    var problem by remember { mutableStateOf("") }
    val current = tablet.tank
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Gap.s)) {
        if (title.isNotEmpty()) Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = AF.Ink)
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(Gap.s)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Gap.s)) {
                for (row in tablet.tanks.chunked(3)) Row(horizontalArrangement = Arrangement.spacedBy(Gap.s)) { for (t in row) {
                    val on = t.id == current?.id
                    Row(
                        Modifier.weight(1f).heightIn(min = if (LocalFit.current.compact) 64.dp else 76.dp).clip(Rounded).background(if (on) AF.Green else AF.Card)
                            .border(1.dp, if (on) AF.Green else AF.Line, Rounded)
                            .clickable(role = Role.Tab) { problem = ""; tablet.chooseTank(t.id) }.padding(horizontal = Gap.m, vertical = Gap.s),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(t.code, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = if (on) Color.White else AF.Ink, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                            Text(Fuel.litresWithUnit(tablet.stockMl(t)), fontSize = 19.sp, color = if (on) Color.White else AF.Muted, maxLines = 1)
                        }
                        if (on) AfIcon("check", Color.White, 28.dp)
                    }
                } }
            }
            if (scan) Box(Modifier.width(76.dp).fillMaxHeight().clip(Rounded).background(AF.Card).border(1.dp, AF.Line, Rounded)
                .clickable(role = Role.Button) {
                    actions.scanQr { contents ->
                        val code = Fuel.qrCode(contents) ?: return@scanQr
                        val t = tablet.tankFromQr(code)
                        problem = if (t == null) ctx.getString(R.string.tank_not_here, code) else { tablet.chooseTank(t.id); "" }
                    }
                }, contentAlignment = Alignment.Center) { AfIcon("qr", AF.Green, 36.dp, description = stringResource(R.string.tank_scan)) }
        }
        if (problem.isNotEmpty()) Banner(problem, Tone.Bad)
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
                GoldButton(stringResource(R.string.meter_save), enabled = reading != null) {
                    tablet.readMeter(t, reading!!, note)
                    sync()
                    saved = true
                }
            }
        }) {
        val lower = pumped != null && pumped < 0
        val differs = pumped != null && slips != null && kotlin.math.abs(pumped - slips) > 5_000
        KeypadPanes(leftWeight = 1.2f, top = {
            Heading(tablet.meterDue(t)?.let { stringResource(R.string.meter_reading_due, meterDueName(it)) } ?: stringResource(R.string.meter_reading))
            Hint(stringResource(R.string.meter_hint, t.code))
            LitresPanel(text)
            if (last != null) Hint(stringResource(R.string.meter_last_line, Fuel.litresWithUnit(last.readingMl), Fuel.shortWhen(last.occurredAt)))
        }, keypad = {
            Keypad({ if (!saved) text = Fuel.keypad(text, it, maxWhole = 9) }, modifier = Modifier.fillMaxWidth())
        }, rest = {
            when {
                saved -> Banner(stringResource(R.string.meter_saved), Tone.Ok)
                lower -> Banner(stringResource(R.string.meter_lower), Tone.Bad)
                differs -> Banner(stringResource(R.string.meter_differs, Fuel.litresWithUnit(kotlin.math.abs(pumped!! - slips!!))), Tone.Warn)
            }
            // A note is asked for only when the number looks odd.
            if (!saved && (lower || differs)) Field(stringResource(R.string.meter_note), note, { note = it.take(200) })
        })
    }
}
