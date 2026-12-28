package lk.assetengineering.fuel_comsumption_tracker.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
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
 * Home answers one question: is fuel going out or coming in? Everything else is behind "Other work".
 * It fits on the screen without scrolling. A line for the storekeeper's attention shows only when there is something to do.
 */
@Composable
fun HomeScreen(tablet: Tablet, nav: Nav, actions: Actions) {
    @Suppress("UNUSED_VARIABLE") val v = tablet.version // read again after every change
    val store = tablet.store ?: return
    val todo = todoList(tablet)
    val coming = remember(tablet.version) { tablet.tanks.sumOf { tablet.db.inTransit(it.id).size } }

    Screen(store.locationName.ifEmpty { store.locationCode }, context = tablet.keeper?.name ?: "", actions = {
        HeaderPill("logout", stringResource(R.string.home_sign_out)) { tablet.signOut() }
    }) {
        // LocalFit is set inside Screen, so the direction is read there.
        HomeBody(tablet, nav, actions, todo, coming)
    }
}

@Composable
private fun HomeBody(tablet: Tablet, nav: Nav, actions: Actions, todo: List<Todo>, coming: Int) {
    val fit = LocalFit.current
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(Gap.m)) {
        if (tablet.manyTanks) TankPicker(tablet, actions, scan = false) else StockLine(tablet)
        val give: @Composable (Modifier) -> Unit = { m ->
            BigChoice("fuel", stringResource(R.string.home_give), m, sub = stringResource(R.string.home_give_sub),
                color = AF.Green, ink = Color.White) { nav.go(Route.Choose(Job.Give)) }
        }
        val add: @Composable (Modifier) -> Unit = { m ->
            BigChoice("receive", stringResource(R.string.home_add), m, color = AF.Peach, ink = AF.PeachInk,
                sub = if (coming > 0) pluralStringResource(R.plurals.home_coming, coming, coming) else stringResource(R.string.home_add_sub)) { nav.go(Route.Receive) }
        }
        if (fit.wide) Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(Gap.m)) {
            give(Modifier.weight(1.35f).fillMaxHeight()); add(Modifier.weight(1f).fillMaxHeight())
        } else {
            give(Modifier.fillMaxWidth().weight(1.35f)); add(Modifier.fillMaxWidth().weight(1f))
        }
        if (tablet.sync.lastError.isNotEmpty() && tablet.sync.waiting > 0) Banner(stringResource(R.string.home_offline), Tone.Warn)
        when (todo.size) {
            0 -> Unit
            1 -> TodoRow(todo[0], nav)
            else -> AttentionRow("warn", pluralStringResource(R.plurals.home_todo, todo.size, todo.size), "", todo.maxOf { it.tone }) { nav.go(Route.More) }
        }
        ListRow("more", stringResource(R.string.home_more), stringResource(R.string.home_more_sub), onClick = { nav.go(Route.More) })
    }
}

/** Recorded stock in one line, at a location with one tank. With more tanks the tank buttons show it. */
@Composable
private fun StockLine(tablet: Tablet) {
    val stock = tablet.stockMl()
    Row(Modifier.fillMaxWidth().padding(horizontal = Gap.xs), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.home_stock), fontSize = 20.sp, color = AF.Muted, modifier = Modifier.weight(1f))
        Text(Fuel.litresWithUnit(stock), fontSize = 34.sp, fontWeight = FontWeight.SemiBold, color = if (stock < 0) AF.RedInk else AF.Green)
    }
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
        Modifier.fillMaxWidth().heightIn(min = 72.dp).clip(Rounded).background(color).clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = Gap.l, vertical = Gap.m),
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

/** The jobs done once in a while, as picture buttons. */
@Composable
fun MoreScreen(tablet: Tablet, nav: Nav) {
    @Suppress("UNUSED_VARIABLE") val v = tablet.version
    val meters = tablet.meterTanks()
    val jobs = listOfNotNull(
        Triple("station", stringResource(R.string.home_outside), Route.OutsideChoice),
        Triple("dip", stringResource(R.string.home_count), Route.Count),
        Triple("receipt", stringResource(R.string.home_slips), Route.Slips),
        Triple("send", stringResource(R.string.home_transfer), Route.Transfer),
        if (tablet.tracksBarrels) Triple("barrel", stringResource(R.string.home_barrels), Route.Barrels) else null,
        if (meters.isNotEmpty()) Triple("meter", stringResource(R.string.home_meter),
            Route.Meter((meters.firstOrNull { it.id == tablet.tank?.id } ?: meters.first()).id)) else null,
        Triple("settings", stringResource(R.string.settings_title), Route.Settings),
    )
    val todo = todoList(tablet)
    Screen(stringResource(R.string.home_more), onBack = { nav.back() }, onHome = { nav.home() }) {
        ScrollBody(maxWidth = 1200.dp) {
            for (t in todo) TodoRow(t, nav)
            val columns = if (LocalFit.current.wide) 4 else 2
            for (row in jobs.chunked(columns)) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(Gap.m)) {
                for ((icon, title, route) in row) JobTile(icon, title, Modifier.weight(1f).fillMaxHeight()) { nav.go(route) }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
            UploadLine(tablet)
        }
    }
}

@Composable
private fun JobTile(icon: String, title: String, modifier: Modifier, onClick: () -> Unit) = Card(modifier, onClick = onClick) {
    Column(Modifier.fillMaxWidth().heightIn(min = 140.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center) {
        Box(Modifier.size(72.dp).clip(CircleShape).background(AF.Mint), contentAlignment = Alignment.Center) {
            AfIcon(icon, AF.Green, 40.dp)
        }
        Text(title, fontSize = 21.sp, lineHeight = 29.sp, fontWeight = FontWeight.SemiBold, color = AF.Ink,
            textAlign = TextAlign.Center, modifier = Modifier.padding(top = Gap.m))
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
