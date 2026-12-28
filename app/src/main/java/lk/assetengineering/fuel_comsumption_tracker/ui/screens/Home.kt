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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import lk.assetengineering.fuel_comsumption_tracker.R
import lk.assetengineering.fuel_comsumption_tracker.core.Fuel
import lk.assetengineering.fuel_comsumption_tracker.data.Tablet
import lk.assetengineering.fuel_comsumption_tracker.ui.*
import lk.assetengineering.fuel_comsumption_tracker.ui.theme.AF
import lk.assetengineering.fuel_comsumption_tracker.ui.theme.Gap

/**
 * Home: Give fuel and Add fuel on the left, the tank and its stock on the right with anything that is waiting under it,
 * then the other jobs. Jobs done once in a while are behind "Other work", so the list stays short.
 */
@Composable
fun HomeScreen(tablet: Tablet, nav: Nav, actions: Actions) {
    @Suppress("UNUSED_VARIABLE") val v = tablet.version // read again after every change
    val store = tablet.store ?: return
    val coming = remember(tablet.version) { tablet.tanks.sumOf { tablet.db.inTransit(it.id).size } }

    Screen(store.locationName.ifEmpty { store.locationCode }, context = tablet.keeper?.name ?: "", actions = {
        HeaderButton("settings", stringResource(R.string.settings_title)) { nav.go(Route.Settings) }
        HeaderPill("logout", stringResource(R.string.home_sign_out)) { tablet.signOut() }
    }) {
        val give: @Composable (Modifier) -> Unit = { m ->
            BigChoice("give", stringResource(R.string.home_give), m, sub = stringResource(R.string.home_give_sub),
                color = AF.Green, ink = Color.White) { nav.go(Route.Choose(Job.Give)) }
        }
        val add: @Composable (Modifier) -> Unit = { m ->
            BigChoice("add", stringResource(R.string.home_add), m, color = AF.Peach, ink = AF.PeachInk,
                sub = if (coming > 0) pluralStringResource(R.plurals.home_coming, coming, coming) else stringResource(R.string.home_add_sub)) {
                nav.go(Route.Receive)
            }
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val tileRow = if (maxHeight < 900.dp) 250.dp else 300.dp
            if (LocalFit.current.wide) {
                val tile = ((maxHeight - Gap.m) / 2).coerceAtLeast(150.dp)
                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(Gap.xl)) {
                    Column(Modifier.weight(1.2f).fillMaxHeight().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(Gap.m)) {
                        give(Modifier.fillMaxWidth().height(tile))
                        add(Modifier.fillMaxWidth().height(tile))
                    }
                    Column(Modifier.weight(1f).fillMaxHeight().moreBelowScroll(),
                        verticalArrangement = Arrangement.spacedBy(if (LocalFit.current.compact) Gap.s else Gap.m)) {
                        Side(tablet, nav, actions)
                    }
                }
            } else {
                Column(Modifier.fillMaxSize().moreBelowScroll(), verticalArrangement = Arrangement.spacedBy(Gap.m)) {
                    Row(Modifier.height(tileRow), horizontalArrangement = Arrangement.spacedBy(Gap.m)) {
                        give(Modifier.weight(1f).fillMaxHeight())
                        add(Modifier.weight(1f).fillMaxHeight())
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

/** The tank and its stock, things waiting for the storekeeper, and the other jobs. */
@Composable
private fun Side(tablet: Tablet, nav: Nav, actions: Actions) {
    // With several tanks each tank button shows its own stock, so the stock card is only for a location with one.
    if (tablet.manyTanks) TankPicker(tablet, actions, if (LocalFit.current.compact) "" else stringResource(R.string.tank_which), scan = false) else Card(Modifier.fillMaxWidth()) {
        val stock = tablet.stockMl()
        Text(stringResource(R.string.home_stock), fontSize = 17.sp, color = AF.Muted)
        Text(Fuel.litresWithUnit(stock), fontSize = 52.sp, fontWeight = FontWeight.SemiBold, color = if (stock < 0) AF.RedInk else AF.Green)
    }
    for (t in todoList(tablet)) TodoRow(t, nav)
    if (tablet.sync.lastError.isNotEmpty() && tablet.sync.waiting > 0) Banner(stringResource(R.string.home_offline), Tone.Warn)
    ListRow("station", stringResource(R.string.home_outside), onClick = { nav.go(Route.OutsideChoice) })
    ListRow("dip", stringResource(R.string.home_count), onClick = { nav.go(Route.Count) })
    ListRow("receipt", stringResource(R.string.home_slips), onClick = { nav.go(Route.Slips) })
    ListRow("more", stringResource(R.string.home_more), stringResource(R.string.home_more_sub), onClick = { nav.go(Route.More) })
    UploadLine(tablet)
}

/** Something waiting for the storekeeper, with the screen that settles it. */
private class Todo(val icon: String, val title: String, val sub: String, val tone: Tone, val route: Route)

/** What is waiting, most serious first: slips the office refused, pump meter readings, photos the admin asked for. */
@Composable
private fun todoList(tablet: Tablet): List<Todo> {
    val out = ArrayList<Todo>()
    val refused = tablet.sync.refused
    if (refused > 0) out.add(Todo("warn", pluralStringResource(R.plurals.home_refused, refused, refused),
        stringResource(R.string.home_refused_sub), Tone.Bad, Route.Slips))
    for (t in tablet.meterTanks()) {
        val due = tablet.meterDue(t) ?: continue
        out.add(Todo("meter", stringResource(R.string.meter_due, meterDueName(due), t.code), "", Tone.Warn, Route.Meter(t.id)))
    }
    for (ask in remember(tablet.version) { tablet.db.photoRequests() }) {
        out.add(Todo("camera", stringResource(R.string.home_photo_needed, ask.slipNo), ask.note, Tone.Warn, Route.AddPhoto(ask.movementId)))
    }
    return out
}

@Composable
private fun TodoRow(t: Todo, nav: Nav) = AttentionRow(t.icon, t.title, t.sub, t.tone) { nav.go(t.route) }

@Composable
private fun AttentionRow(icon: String, title: String, sub: String, tone: Tone, onClick: () -> Unit) {
    val (color, ink) = if (tone == Tone.Bad) AF.Red to AF.RedInk else AF.Gold to AF.GoldInk
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp).clip(Rounded).background(color).clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = Gap.l, vertical = if (LocalFit.current.compact) Gap.s else Gap.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AfIcon(icon, ink, 32.dp)
        Column(Modifier.weight(1f).padding(horizontal = Gap.m)) {
            Text(title, fontSize = 20.sp, lineHeight = 27.sp, fontWeight = FontWeight.SemiBold, color = ink)
            if (sub.isNotBlank()) Text(sub, fontSize = 16.sp, color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        AfIcon("chev", ink, 24.dp)
    }
}

/** The jobs done once in a while. */
@Composable
fun MoreScreen(tablet: Tablet, nav: Nav) {
    @Suppress("UNUSED_VARIABLE") val v = tablet.version
    val meters = tablet.meterTanks()
    Screen(stringResource(R.string.home_more), onBack = { nav.back() }, onHome = { nav.home() }) {
        ScrollBody(maxWidth = 760.dp) {
            ListRow("send", stringResource(R.string.home_transfer), onClick = { nav.go(Route.Transfer) })
            if (tablet.tracksBarrels) ListRow("barrel", stringResource(R.string.home_barrels), onClick = { nav.go(Route.Barrels) })
            if (meters.isNotEmpty()) ListRow("meter", stringResource(R.string.home_meter), onClick = {
                nav.go(Route.Meter((meters.firstOrNull { it.id == tablet.tank?.id } ?: meters.first()).id))
            })
        }
    }
}

/** Whether the slips have reached the office. */
@Composable
private fun UploadLine(tablet: Tablet) {
    val sync = tablet.sync
    val (color, line) = when {
        sync.running -> AF.Gold to stringResource(R.string.sync_running)
        sync.waiting > 0 -> AF.Gold to pluralStringResource(R.plurals.sync_waiting, sync.waiting, sync.waiting)
        sync.lastOkAt > 0 -> AF.Green to stringResource(R.string.home_sync_ok, Fuel.shortWhen(sync.lastOkAt))
        else -> AF.Muted to stringResource(R.string.sync_never)
    }
    Row(Modifier.padding(Gap.xs), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(12.dp).clip(CircleShape).background(color))
        Text(line, fontSize = 17.sp, color = AF.Muted, modifier = Modifier.padding(start = Gap.s))
    }
}
