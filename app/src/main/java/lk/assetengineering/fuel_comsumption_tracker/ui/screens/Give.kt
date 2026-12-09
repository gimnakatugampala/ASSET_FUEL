package lk.assetengineering.fuel_comsumption_tracker.ui.screens

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import lk.assetengineering.fuel_comsumption_tracker.R
import lk.assetengineering.fuel_comsumption_tracker.core.Fuel
import lk.assetengineering.fuel_comsumption_tracker.data.Asset
import lk.assetengineering.fuel_comsumption_tracker.data.Tablet
import lk.assetengineering.fuel_comsumption_tracker.print.SlipPrinter
import lk.assetengineering.fuel_comsumption_tracker.ui.*
import lk.assetengineering.fuel_comsumption_tracker.ui.Target
import lk.assetengineering.fuel_comsumption_tracker.ui.theme.AF
import lk.assetengineering.fuel_comsumption_tracker.ui.theme.Gap

@Composable
private fun jobName(job: Job) = stringResource(if (job == Job.Give) R.string.home_give else R.string.home_outside)

/** "Give fuel · from KDW-FUEL2" where the location has several tanks. */
@Composable
private fun giveContext(tablet: Tablet) = tankContext(tablet).let {
    if (it.isEmpty()) stringResource(R.string.home_give) else stringResource(R.string.give_context_tank, it)
}

/** After choosing the asset: Give goes to litres, Outside goes to the station receipt. */
private fun next(nav: Nav, job: Job, asset: Asset, method: String) {
    if (job == Job.Give) nav.go(Route.Litres(Target.ToAsset(asset), method)) else nav.go(Route.Outside(asset, method))
}

/** Check a scanned label. Returns a problem (or a tank note) to show, or null after moving on. */
private fun scanned(ctx: Context, tablet: Tablet, nav: Nav, job: Job, contents: String?): Pair<String, Tone>? {
    val code = Fuel.qrCode(contents) ?: return null // scanner closed with Back
    tablet.tankFromQr(code)?.let { t ->
        tablet.chooseTank(t.id)
        return ctx.getString(R.string.scan_tank_chosen, t.code) to Tone.Ok
    }
    if (code.startsWith("AF-B-")) return ctx.getString(R.string.scan_barrel_label, code) to Tone.Bad
    val asset = tablet.db.assetByCode(code) ?: return ctx.getString(R.string.scan_unknown, code) to Tone.Bad
    if (!asset.active) return ctx.getString(R.string.scan_inactive, asset.plate) to Tone.Bad
    nav.go(Route.Found(job, asset))
    return null
}

@Composable
fun ChooseScreen(tablet: Tablet, nav: Nav, actions: Actions, job: Job) {
    val ctx = LocalContext.current
    val v = tablet.version
    val assets = remember(v) { tablet.db.assets() }
    val sites = remember(v) { tablet.db.sites() }
    var search by remember { mutableStateOf("") }
    var tab by remember { mutableStateOf("all") }
    var problem by remember { mutableStateOf<Pair<String, Tone>?>(null) }
    val key = Fuel.plateKey(search)
    val shown = assets.filter { a ->
        (tab == "all" || (tab == "vehicle" && !a.isMachine) || (tab == "machine" && a.isMachine)) &&
            (key.isEmpty() || Fuel.plateKey(a.plate).contains(key) || a.plateDigits.contains(key))
    }
    val shownSites = if (job == Job.Give && (tab == "all" || tab == "site"))
        sites.filter { key.isEmpty() || Fuel.plateKey(it.code + it.name).contains(key) } else emptyList()
    val method = if (search.isNotEmpty()) "digits" else "list"

    Screen(stringResource(if (job == Job.Give) R.string.choose_title_give else R.string.choose_title_outside),
        onBack = { nav.back() }, onHome = { nav.home() },
        context = if (job == Job.Give) giveContext(tablet) else jobName(job)) {
        ListPanes(leftWeight = 0.85f, rightWeight = 1.5f, left = {
            ScanTile(stringResource(R.string.choose_scan), stringResource(R.string.choose_scan_sub)) {
                problem = null; actions.scanQr { problem = scanned(ctx, tablet, nav, job, it) }
            }
            problem?.let { (text, tone) -> Banner(text, tone) }
            if (job == Job.Give) TankPicker(tablet, actions, stringResource(R.string.from_tank))
            Hint(stringResource(R.string.choose_no_label))
        }, header = {
            Field(stringResource(R.string.choose_search), search, { search = it })
            val tabs = mutableListOf("all" to stringResource(R.string.choose_tab_all), "vehicle" to stringResource(R.string.choose_tab_vehicles),
                "machine" to stringResource(R.string.choose_tab_machines))
            if (job == Job.Give) tabs.add("site" to stringResource(R.string.choose_tab_sites))
            Segmented(tabs, tab) { tab = it }
        }) {
            if (tab != "site") items(shown, key = { it.id }) { a -> AssetRow(a, onClick = { next(nav, job, a, method) }) }
            items(shownSites, key = { "site-" + it.code }) { s ->
                ListRow("site", stringResource(R.string.site_x, s.code), stringResource(R.string.choose_site_sub, s.name), onClick = {
                    nav.go(Route.Litres(Target.ToSite(s), "list"))
                })
            }
            if (shown.isEmpty() && shownSites.isEmpty()) item { Hint(stringResource(R.string.choose_nothing)) }
        }
    }
}

/** The big green "Scan" button. */
@Composable
fun ScanTile(title: String, sub: String, onClick: () -> Unit) {
    val fit = LocalFit.current
    Column(
        Modifier.fillMaxWidth().height(if (!fit.wide) 170.dp else if (fit.compact) 230.dp else 300.dp).clip(Rounded).background(AF.Green)
            .clickable(role = Role.Button, onClick = onClick).padding(Gap.l),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.size(if (fit.wide) 88.dp else 64.dp).clip(Rounded).background(Color.White.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center) { AfIcon("qr", Color.White, if (fit.wide) 52.dp else 38.dp) }
        Spacer(Modifier.height(Gap.m))
        Text(title, fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.SemiBold, color = Color.White, textAlign = TextAlign.Center)
        if (sub.isNotEmpty()) Text(sub, fontSize = 16.sp, color = Color.White.copy(alpha = 0.85f), textAlign = TextAlign.Center)
    }
}

@Composable
fun FoundScreen(tablet: Tablet, nav: Nav, actions: Actions, job: Job, asset: Asset) {
    val ctx = LocalContext.current
    val last = remember(asset.id) { tablet.db.lastFill(asset.id) }
    var problem by remember { mutableStateOf("") }
    Screen(stringResource(R.string.found_title), onBack = { nav.back() }, onHome = { nav.home() }, context = jobName(job), footer = {
        GoldButton(stringResource(R.string.found_yes), icon = "check") { next(nav, job, asset, "qr") }
    }) {
        ScrollBody(maxWidth = 640.dp) {
            Card(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AfIcon("check", AF.Green, 20.dp)
                    Text(stringResource(R.string.found_in_register), fontSize = 15.sp, color = AF.Green, modifier = Modifier.padding(start = Gap.xs))
                }
                Text(asset.plate, fontSize = 52.sp, fontWeight = FontWeight.SemiBold, color = AF.Ink)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Gap.m)) {
                    Text(listOf(assetKindName(asset.isMachine), asset.assetType).filter { it.isNotBlank() }.joinToString(" · "), fontSize = 20.sp)
                    OwnershipBadge(asset.isRented)
                }
                if (asset.rentalSupplier.isNotBlank()) Text(asset.rentalSupplier, fontSize = 16.sp, color = AF.Muted)
                Text(stringResource(R.string.found_label, asset.code), fontSize = 15.sp, color = AF.Muted)
                if (last != null) Text(stringResource(R.string.found_last_fuel, Fuel.shortWhen(last.occurredAt), Fuel.litresWithUnit(last.litresMl)),
                    fontSize = 17.sp, modifier = Modifier.padding(top = Gap.s))
            }
            if (problem.isNotEmpty()) Banner(problem, Tone.Bad)
            Row(horizontalArrangement = Arrangement.spacedBy(Gap.m)) {
                PlainButton(stringResource(R.string.found_scan_again), icon = "qr", modifier = Modifier.weight(1f)) {
                    actions.scanQr { contents ->
                        val code = Fuel.qrCode(contents)
                        val other = code?.let { tablet.db.assetByCode(it) }
                        when {
                            code == null -> Unit
                            other == null -> problem = ctx.getString(R.string.scan_unknown, code)
                            !other.active -> problem = ctx.getString(R.string.scan_inactive, other.plate)
                            else -> { nav.back(); nav.go(Route.Found(job, other)) }
                        }
                    }
                }
                PlainButton(stringResource(R.string.found_list), icon = "search", modifier = Modifier.weight(1f)) { nav.back() }
            }
        }
    }
}

@Composable
fun LitresScreen(tablet: Tablet, nav: Nav, target: Target, method: String) {
    var text by rememberSaveable { mutableStateOf("") }
    var reading by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf("") }
    var workSite by rememberSaveable { mutableStateOf<String?>(null) }
    var siteMenu by remember { mutableStateOf(false) }
    val sites = remember(tablet.version) { tablet.db.workSites() }
    val ml = Fuel.parseMl(text)
    val stock = tablet.stockMl()
    val asset = (target as? Target.ToAsset)?.asset
    val limit = asset?.let { tablet.issueLimitMl(it) }

    Screen(stringResource(R.string.litres_title), onBack = { nav.back() }, onHome = { nav.home() }, context = giveContext(tablet), footer = {
        PlainButton(stringResource(R.string.cancel), modifier = Modifier.weight(1f)) { nav.home() }
        GoldButton(stringResource(R.string.next_sign), enabled = ml != null && ml > 0, modifier = Modifier.weight(1.6f)) {
            nav.go(Route.Confirm(target, method, ml!!, reading, note, workSite))
        }
    }) {
        KeypadPanes(top = {
            when (target) {
                is Target.ToAsset -> AssetRow(target.asset, sub = stringResource(R.string.tap_to_change_asset), onClick = { nav.back() })
                is Target.ToSite -> ListRow("site", stringResource(R.string.site_x, target.site.code),
                    stringResource(R.string.tap_to_change_site, target.site.name), onClick = { nav.back() })
            }
            LitresPanel(text)
            QuickLitres(tablet.quickLitres()) { text = it.toString() }
            if (asset != null && ml != null && limit != null && ml > limit) {
                Banner(stringResource(R.string.litres_over_limit, Fuel.litresWithUnit(limit), asset.plate), Tone.Warn)
            } else if (ml != null && ml > stock) {
                Banner(stringResource(R.string.litres_over_stock, Fuel.litresWithUnit(stock)), Tone.Warn)
            }
        }, keypad = {
            Keypad({ text = Fuel.keypad(text, it) }, modifier = Modifier.fillMaxWidth())
        }, rest = {
            if (asset != null) {
                SectionTitle(stringResource(R.string.optional_details))
                Field(stringResource(if (asset.isMachine) R.string.reading_hours else R.string.reading_km),
                    reading, { reading = digits(it, 10) }, numeric = true)
            }
            if (asset != null && sites.isNotEmpty()) Box {
                val chosen = workSite?.let { c -> sites.firstOrNull { it.code == c }?.let { "${it.code} ${it.name}" } ?: c }
                PlainButton(stringResource(R.string.litres_work_site, chosen ?: stringResource(R.string.litres_work_site_none)), icon = "site") {
                    siteMenu = true
                }
                DropdownMenu(expanded = siteMenu, onDismissRequest = { siteMenu = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.not_given), fontSize = 18.sp) }, onClick = { workSite = null; siteMenu = false })
                    for (s in sites) DropdownMenuItem(text = { Text("${s.code} · ${s.name}", fontSize = 18.sp) },
                        onClick = { workSite = s.code; siteMenu = false })
                }
            }
            if (asset == null) Field(stringResource(R.string.litres_note_barrels), note, { note = it.take(100) })
        })
    }
}

@Composable
fun ConfirmScreen(tablet: Tablet, nav: Nav, r: Route.Confirm, sync: () -> Unit) {
    val after = tablet.stockMl() - r.litresMl
    val details = listOfNotNull(
        tankContext(tablet).takeIf { it.isNotEmpty() }?.let { stringResource(R.string.detail_from_tank, it) },
        if (r.reading.isNotBlank()) stringResource(R.string.detail_reading, r.reading) else null,
        r.workSite?.let { stringResource(R.string.detail_working_at, it) },
        if (r.note.isNotBlank()) r.note else null,
        stringResource(R.string.detail_stock_after, Fuel.litresWithUnit(after)),
    )
    val job = stringResource(R.string.home_give)
    val role = stringResource(R.string.role_issued_by)
    when (val t = r.target) {
        is Target.ToAsset -> SignScreen(tablet, nav, job, stringResource(R.string.give_to, t.asset.plate), r.litresMl, details,
            Party.Driver, t.asset.id, role,
            { signoff -> tablet.giveToAsset(t.asset, r.litresMl, r.reading, r.method, signoff, r.workSite) }, sync)
        is Target.ToSite -> SignScreen(tablet, nav, job, stringResource(R.string.give_to_site, t.site.code), r.litresMl, details,
            Party.Collector, null, role,
            { signoff -> tablet.giveToSite(t.site, r.litresMl, r.note, signoff) }, sync)
    }
}

@Composable
fun SavedScreen(tablet: Tablet, nav: Nav, actions: Actions, movementId: String) {
    val v = tablet.version
    val m = remember(v, movementId) { tablet.db.movement(movementId) } ?: return
    val store = tablet.tankOf(m) ?: return
    var printedOnce by rememberSaveable(movementId) { mutableStateOf(false) }
    var printing by remember { mutableStateOf(false) }
    var printError by remember { mutableStateOf<String?>(null) }
    val doPrint = { reprint: Boolean ->
        printing = true
        actions.print(m.id, reprint) { error -> printing = false; printError = error }
    }
    LaunchedEffect(movementId) { if (!printedOnce) { printedOnce = true; doPrint(false) } }

    val litres = Fuel.litresWithUnit(m.litresMl)
    val what = when (m.kind) {
        "issue" -> stringResource(R.string.saved_what_issue, litres, targetName(m))
        "receipt" -> stringResource(R.string.saved_what_receipt, litres)
        "purchase" -> stringResource(R.string.saved_what_purchase, litres, tablet.storeCode(m.storeId).ifEmpty { "–" })
        "transfer" -> stringResource(R.string.saved_what_transfer, litres, tablet.storeCode(m.destStoreId).ifEmpty { "–" })
        else -> stringResource(R.string.saved_what_outside, litres, targetName(m), m.stationName ?: "–")
    }
    Screen(stringResource(R.string.saved_title), onHome = { nav.home() }, icon = "check", footer = {
        if (m.kind == "issue") PlainButton(stringResource(R.string.saved_another_give), modifier = Modifier.weight(1f)) {
            nav.home(); nav.go(Route.Choose(Job.Give))
        }
        if (m.kind == "outside") PlainButton(stringResource(R.string.saved_another_outside), modifier = Modifier.weight(1f)) {
            nav.home(); nav.go(Route.Choose(Job.Outside))
        }
        GoldButton(stringResource(R.string.done), modifier = Modifier.weight(1f)) { nav.home() }
    }) {
        Panes(leftWeight = 1f, rightWeight = 1f, left = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(56.dp).clip(CircleShape).background(AF.Mint), contentAlignment = Alignment.Center) {
                    AfIcon("check", AF.Green, 32.dp)
                }
                Text(stringResource(when (m.kind) {
                    "receipt" -> R.string.saved_head_receipt; "outside" -> R.string.saved_head_outside
                    "purchase" -> R.string.saved_head_purchase; "transfer" -> R.string.saved_head_transfer; else -> R.string.saved_head_issue
                }), fontSize = 28.sp, fontWeight = FontWeight.SemiBold, color = AF.Ink, modifier = Modifier.padding(start = Gap.l))
            }
            Banner(what, Tone.Ok)
            Text(stringResource(R.string.saved_slip_no, m.slipNo), fontSize = 18.sp, color = AF.Ink)
            when (m.kind) {
                "outside" -> Hint(stringResource(if (m.assetKind == "machine") R.string.saved_outside_hint_machine else R.string.saved_outside_hint_vehicle))
                "purchase" -> Hint(stringResource(R.string.saved_purchase_hint))
                "transfer" -> Hint(stringResource(R.string.saved_transfer_hint))
                else -> Card(Modifier.fillMaxWidth()) {
                    Text(if (tablet.manyTanks) stringResource(R.string.saved_stock_now_tank, store.code) else stringResource(R.string.saved_stock_now),
                        fontSize = 16.sp, color = AF.Muted)
                    Text(Fuel.litresWithUnit(tablet.stockMl(store)), fontSize = 34.sp, fontWeight = FontWeight.SemiBold, color = AF.Green)
                }
            }
            if (m.kind == "outside" && m.authorisedMl != null && m.litresMl < m.authorisedMl)
                Banner(stringResource(R.string.saved_below_authorised, Fuel.litresWithUnit(m.authorisedMl - m.litresMl)), Tone.Warn)
            Banner(stringResource(if (m.pending == 0) R.string.saved_uploaded else R.string.saved_on_tablet), if (m.pending == 0) Tone.Ok else Tone.Warn)
            printError?.let { Banner(stringResource(R.string.saved_print_failed, it), Tone.Bad) }
        }, right = {
            SlipPreview(m.title, SlipPrinter.lines(m, store).take(5), Fuel.litresWithUnit(m.litresMl), Modifier.fillMaxWidth())
            PlainButton(stringResource(when {
                printing -> R.string.printing
                printError != null -> R.string.print_try_again
                else -> R.string.reprint
            }), enabled = !printing, icon = "print") { doPrint(printError == null) }
        })
    }
}
