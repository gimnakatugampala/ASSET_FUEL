package lk.assetengineering.fuel_comsumption_tracker.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import lk.assetengineering.fuel_comsumption_tracker.R
import lk.assetengineering.fuel_comsumption_tracker.core.Fuel
import lk.assetengineering.fuel_comsumption_tracker.data.Tablet
import lk.assetengineering.fuel_comsumption_tracker.ui.*
import lk.assetengineering.fuel_comsumption_tracker.ui.theme.AF
import lk.assetengineering.fuel_comsumption_tracker.ui.theme.Gap

@Composable
fun HomeScreen(tablet: Tablet, nav: Nav, actions: Actions) {
    @Suppress("UNUSED_VARIABLE") val v = tablet.version // read again after every change
    val store = tablet.store ?: return
    val tank = tablet.tank ?: store

    Screen(stringResource(R.string.app_name),
        context = "${store.locationName.ifEmpty { store.locationCode }} · ${tank.code} · ${tablet.keeper?.name ?: ""}",
        actions = {
            HeaderButton("settings", stringResource(R.string.settings_title)) { nav.go(Route.Settings) }
            HeaderPill("logout", stringResource(R.string.home_sign_out)) { tablet.signOut() }
        },
    ) {
        val give: @Composable (Modifier) -> Unit = { m ->
            BigTile("give", stringResource(R.string.home_give), stringResource(R.string.home_give_sub), AF.Green, Color.White, m) {
                nav.go(Route.Choose(Job.Give))
            }
        }
        val add: @Composable (Modifier) -> Unit = { m ->
            BigTile("add", stringResource(R.string.home_add), stringResource(R.string.home_add_sub), AF.Peach, AF.PeachInk, m) {
                nav.go(Route.Receive)
            }
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            if (LocalFit.current.wide) {
                val tile: Dp = ((maxHeight - Gap.m) / 2).coerceAtLeast(180.dp)
                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(Gap.xl)) {
                    Column(Modifier.weight(1.2f).fillMaxHeight().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(Gap.m)) {
                        give(Modifier.fillMaxWidth().height(tile))
                        add(Modifier.fillMaxWidth().height(tile))
                    }
                    Column(Modifier.weight(1f).fillMaxHeight().moreBelowScroll(), verticalArrangement = Arrangement.spacedBy(Gap.m)) {
                        Side(tablet, nav, actions)
                    }
                }
            } else {
                Column(Modifier.fillMaxSize().moreBelowScroll(), verticalArrangement = Arrangement.spacedBy(Gap.m)) {
                    // Both tiles grow to the taller one, so long Sinhala text is never cut off.
                    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(Gap.m)) {
                        give(Modifier.weight(1f).fillMaxHeight().heightIn(min = 220.dp))
                        add(Modifier.weight(1f).fillMaxHeight().heightIn(min = 220.dp))
                    }
                    Side(tablet, nav, actions)
                }
            }
        }
    }
}

@Composable
private fun Modifier.moreBelowScroll(): Modifier {
    val state = rememberScrollState()
    return moreBelow { state.canScrollForward }.verticalScroll(state)
}

/** Stock, things waiting for the storekeeper, and the other jobs. */
@Composable
private fun ColumnScope.Side(tablet: Tablet, nav: Nav, actions: Actions) {
    val store = tablet.store ?: return
    val tank = tablet.tank ?: store
    val stock = tablet.stockMl(tank)
    val sync = tablet.sync

    TankPicker(tablet, actions, stringResource(R.string.home_tank_picker))
    Card(Modifier.fillMaxWidth()) {
        Text(if (tablet.manyTanks) stringResource(R.string.home_stock_tank, tank.code) else stringResource(R.string.home_stock),
            fontSize = 16.sp, color = AF.Muted)
        Text(Fuel.litresWithUnit(stock), fontSize = 52.sp, fontWeight = FontWeight.SemiBold, color = if (stock < 0) AF.RedInk else AF.Green)
        val (dot, line) = when {
            sync.running -> AF.Gold to stringResource(R.string.sync_running)
            sync.waiting == 0 && sync.lastOkAt > 0 -> AF.Green to stringResource(R.string.home_sync_ok, Fuel.shortWhen(sync.lastOkAt))
            sync.waiting > 0 -> AF.Gold to pluralStringResource(R.plurals.home_sync_waiting, sync.waiting, sync.waiting)
            else -> AF.Muted to stringResource(R.string.home_sync_never)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(dot))
            Text(line, fontSize = 15.sp, color = AF.Muted, modifier = Modifier.padding(start = Gap.s))
        }
    }
    MeterDue(tablet) { nav.go(Route.Meter(it.id)) }
    for (ask in remember(tablet.version) { tablet.db.photoRequests() }) {
        Card(Modifier.fillMaxWidth(), color = AF.Warn, onClick = { nav.go(Route.AddPhoto(ask.movementId)) }) {
            Text(stringResource(R.string.home_photo_needed, ask.slipNo), fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = AF.WarnInk)
            Text(ask.note.ifBlank { stringResource(R.string.home_photo_needed_default) } + " " + stringResource(R.string.home_tap_to_add),
                fontSize = 15.sp, color = AF.Ink)
        }
    }
    val transit = remember(tablet.version) { tablet.tanks.flatMap { tablet.db.inTransit(it.id) } }
    if (transit.isNotEmpty()) Card(Modifier.fillMaxWidth(), color = AF.Mint, onClick = { nav.go(Route.Receive) }) {
        Text(stringResource(R.string.home_in_transit, Fuel.litresWithUnit(transit.sumOf { it.litresMl })), fontSize = 20.sp,
            fontWeight = FontWeight.SemiBold, color = AF.Green)
        Text(pluralStringResource(R.plurals.home_in_transit_sub, transit.size, transit.size), fontSize = 15.sp, color = AF.Ink)
    }
    if (sync.refused > 0) Banner(pluralStringResource(R.plurals.home_refused, sync.refused, sync.refused), Tone.Bad)
    else if (sync.lastError.isNotEmpty() && sync.waiting > 0) Banner(stringResource(R.string.home_offline), Tone.Warn)
    ListRow("station", stringResource(R.string.home_outside), stringResource(R.string.home_outside_sub), onClick = { nav.go(Route.OutsideChoice) })
    ListRow("stock", stringResource(R.string.home_count), stringResource(R.string.home_count_sub), onClick = { nav.go(Route.Count) })
    ListRow("truck", stringResource(R.string.home_transfer), stringResource(R.string.home_transfer_sub), onClick = { nav.go(Route.Transfer) })
    if (tablet.tracksBarrels) ListRow("qr", stringResource(R.string.home_barrels), stringResource(R.string.home_barrels_sub),
        onClick = { nav.go(Route.Barrels) })
    tablet.meterTanks().let { meters ->
        if (meters.isNotEmpty()) ListRow("stock", stringResource(R.string.home_meter), meters.joinToString(" · ") { it.code },
            onClick = { nav.go(Route.Meter((meters.firstOrNull { it.id == tank.id } ?: meters.first()).id)) })
    }
    ListRow("receipt", stringResource(R.string.home_slips), stringResource(R.string.home_slips_sub), onClick = { nav.go(Route.Slips) })
}

@Composable
private fun BigTile(icon: String, title: String, sub: String, color: Color, ink: Color, modifier: Modifier, onClick: () -> Unit) {
    val compact = LocalFit.current.compact
    Column(
        modifier.clip(Rounded).background(color).clickable(role = Role.Button, onClick = onClick).padding(if (compact) Gap.l else Gap.xl),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        val circle = if (compact) 52.dp else 72.dp
        Box(Modifier.size(circle).clip(CircleShape).background(ink.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
            AfIcon(icon, ink, circle * 0.55f)
        }
        Spacer(Modifier.height(Gap.m))
        Text(title, fontSize = 34.sp, lineHeight = 42.sp, fontWeight = FontWeight.SemiBold, color = ink, textAlign = TextAlign.Center)
        Text(sub, fontSize = 17.sp, lineHeight = 23.sp, color = ink.copy(alpha = 0.85f), textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = Gap.xs))
    }
}
