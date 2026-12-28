package lk.assetengineering.fuel_comsumption_tracker.ui.screens

import android.content.Context
import androidx.compose.foundation.background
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import lk.assetengineering.fuel_comsumption_tracker.R
import lk.assetengineering.fuel_comsumption_tracker.core.Fuel
import lk.assetengineering.fuel_comsumption_tracker.data.Asset
import lk.assetengineering.fuel_comsumption_tracker.data.Tablet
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

/**
 * How to find the vehicle: scan its label (the big button), or the list. Giving into barrels for a site is the third choice.
 */
@Composable
fun ChooseScreen(tablet: Tablet, nav: Nav, actions: Actions, job: Job) {
    val ctx = LocalContext.current
    var problem by remember { mutableStateOf<Pair<String, Tone>?>(null) }
    val hasSites = remember(tablet.version) { job == Job.Give && tablet.db.sites().isNotEmpty() }

    Screen(stringResource(if (job == Job.Give) R.string.choose_title_give else R.string.choose_title_outside),
        onBack = { nav.back() }, onHome = { nav.home() },
        context = if (job == Job.Give) giveContext(tablet) else jobName(job)) {
        val scan: @Composable (Modifier) -> Unit = { m ->
            BigChoice("qr", stringResource(R.string.choose_scan), m, color = AF.Green, ink = Color.White) {
                problem = null; actions.scanQr { problem = scanned(ctx, tablet, nav, job, it) }
            }
        }
        val list: @Composable (Modifier) -> Unit = { m ->
            BigChoice("list", stringResource(R.string.choose_list), m, sub = stringResource(R.string.choose_list_sub)) {
                nav.go(Route.Pick(job, sites = false))
            }
        }
        val site: @Composable (Modifier) -> Unit = { m ->
            BigChoice("barrel", stringResource(R.string.choose_site), m) { nav.go(Route.Pick(job, sites = true)) }
        }
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(Gap.m)) {
            problem?.let { (text, tone) -> Banner(text, tone) }
            if (LocalFit.current.wide) {
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Gap.m)) {
                    scan(Modifier.weight(1.35f).fillMaxHeight())
                    Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(Gap.m)) {
                        list(Modifier.fillMaxWidth().weight(1f))
                        if (hasSites) site(Modifier.fillMaxWidth().weight(1f))
                    }
                }
            } else {
                scan(Modifier.fillMaxWidth().weight(1.35f))
                list(Modifier.fillMaxWidth().weight(1f))
                if (hasSites) site(Modifier.fillMaxWidth().weight(1f))
            }
        }
    }
}

/**
 * The list. Vehicles and machines are found by the numbers on the plate, typed on a big number pad;
 * the ones that got fuel from this tablet lately come first, so often nothing has to be typed.
 */
@Composable
fun PickScreen(tablet: Tablet, nav: Nav, job: Job, sites: Boolean) {
    if (sites) { PickSiteScreen(tablet, nav); return }
    val v = tablet.version
    val assets = remember(v) {
        val recent = tablet.db.movements(200).mapNotNull { it.assetId }.distinct().withIndex().associate { (i, id) -> id to i }
        tablet.db.assets().sortedBy { recent[it.id] ?: Int.MAX_VALUE }
    }
    var search by rememberSaveable { mutableStateOf("") }
    var letters by rememberSaveable { mutableStateOf(false) }
    val key = Fuel.plateKey(search)
    val shown = assets.filter { a -> key.isEmpty() || Fuel.plateKey(a.plate).contains(key) || a.plateDigits.contains(key) }

    Screen(stringResource(R.string.choose_title_outside), onBack = { nav.back() }, onHome = { nav.home() },
        context = if (job == Job.Give) giveContext(tablet) else jobName(job)) {
        ListPanes(leftWeight = 0.9f, rightWeight = 1.2f, left = {
            if (letters) {
                Field(stringResource(R.string.choose_search), search, { search = it.take(20) })
            } else {
                SectionTitle(stringResource(R.string.choose_type_number))
                NumberBox(search)
                Keypad({ k -> search = if (k == "<") search.dropLast(1) else (search + k).take(8) }, decimal = false,
                    modifier = Modifier.fillMaxWidth(), keyHeight = if (LocalFit.current.compact) 54.dp else 76.dp)
            }
            PlainButton(stringResource(if (letters) R.string.choose_use_numbers else R.string.choose_use_letters)) { letters = !letters; search = "" }
        }, header = {}) {
            items(shown, key = { it.id }) { a ->
                AssetRow(a, onClick = { next(nav, job, a, if (search.isNotEmpty()) "digits" else "list") })
            }
            if (shown.isEmpty()) item { Hint(stringResource(R.string.choose_nothing)) }
        }
    }
}

/** The numbers typed so far, big enough to compare with the plate. */
@Composable
private fun NumberBox(text: String) {
    Row(Modifier.fillMaxWidth().height(72.dp).clip(Rounded).background(AF.GreenDeep).padding(horizontal = Gap.xl),
        verticalAlignment = Alignment.CenterVertically) {
        AfIcon("search", Color.White.copy(alpha = 0.7f), 28.dp)
        Text(text, fontSize = 40.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1, modifier = Modifier.padding(start = Gap.l))
    }
}

@Composable
private fun PickSiteScreen(tablet: Tablet, nav: Nav) {
    val sites = remember(tablet.version) { tablet.db.sites() }
    Screen(stringResource(R.string.barrel_which_site), onBack = { nav.back() }, onHome = { nav.home() }, context = giveContext(tablet)) {
        ListBody {
            items(sites, key = { it.code }) { s ->
                ListRow("site", s.name.ifBlank { s.code }, if (s.name.isBlank()) "" else s.code,
                    onClick = { nav.go(Route.Litres(Target.ToSite(s), "list")) })
            }
        }
    }
}

/** The big green "Scan" button beside a list. */
@Composable
fun ScanTile(title: String, onClick: () -> Unit) {
    val fit = LocalFit.current
    BigChoice("qr", title, Modifier.fillMaxWidth().height(if (!fit.wide) 190.dp else if (fit.compact) 230.dp else 300.dp),
        color = AF.Green, ink = Color.White, onClick = onClick)
}

/** After a scan: the plate, big, to compare with the vehicle standing there. */
@Composable
fun FoundScreen(tablet: Tablet, nav: Nav, actions: Actions, job: Job, asset: Asset) {
    val ctx = LocalContext.current
    val last = remember(asset.id) { tablet.db.lastFill(asset.id) }
    var problem by remember { mutableStateOf("") }
    Screen(stringResource(R.string.found_title), onBack = { nav.back() }, onHome = { nav.home() }, context = jobName(job), footer = {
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
        GoldButton(stringResource(R.string.found_yes), icon = "check", modifier = Modifier.weight(1.6f)) { next(nav, job, asset, "qr") }
    }) {
        ScrollBody(maxWidth = 760.dp) {
            if (problem.isNotEmpty()) Banner(problem, Tone.Bad)
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(vertical = Gap.l), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Gap.s)) {
                    Box(Modifier.size(96.dp).clip(CircleShape).background(AF.Mint), contentAlignment = Alignment.Center) {
                        AfIcon(if (asset.isMachine) "machine" else "truck", AF.Green, 56.dp)
                    }
                    Text(asset.plate, fontSize = 68.sp, lineHeight = 78.sp, fontWeight = FontWeight.SemiBold, color = AF.Ink, textAlign = TextAlign.Center)
                    Text(assetLine(asset), fontSize = 22.sp, color = AF.Ink)
                    if (asset.isRented) OwnershipBadge(true)
                    if (last != null) Text(stringResource(R.string.found_last_fuel, Fuel.shortWhen(last.occurredAt), Fuel.litresWithUnit(last.litresMl)),
                        fontSize = 18.sp, color = AF.Muted)
                }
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
        GoldButton(stringResource(R.string.next_sign), enabled = ml != null && ml > 0) {
            nav.go(Route.Confirm(target, method, ml!!, reading, note, workSite))
        }
    }) {
        KeypadPanes(top = {
            when (target) {
                is Target.ToAsset -> ForWhat(if (target.asset.isMachine) "machine" else "truck", target.asset.plate)
                is Target.ToSite -> ForWhat("site", target.site.name.ifBlank { target.site.code })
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
            if (asset == null) Extra(stringResource(R.string.add_note)) {
                Field(stringResource(R.string.litres_note_barrels), note, { note = it.take(100) })
            } else Extra(stringResource(if (asset.isMachine) R.string.litres_add_hours else R.string.litres_add_km)) {
                Field(stringResource(if (asset.isMachine) R.string.reading_hours else R.string.reading_km),
                    reading, { reading = digits(it, 10) }, numeric = true)
                if (sites.isNotEmpty()) Box {
                    val chosen = workSite?.let { c -> sites.firstOrNull { it.code == c }?.let { "${it.code} ${it.name}" } ?: c }
                    PlainButton(stringResource(R.string.litres_work_site, chosen ?: stringResource(R.string.not_given)), icon = "site") {
                        siteMenu = true
                    }
                    DropdownMenu(expanded = siteMenu, onDismissRequest = { siteMenu = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.not_given), fontSize = 18.sp) }, onClick = { workSite = null; siteMenu = false })
                        for (s in sites) DropdownMenuItem(text = { Text("${s.code} · ${s.name}", fontSize = 18.sp) },
                            onClick = { workSite = s.code; siteMenu = false })
                    }
                }
            }
        })
    }
}

/** What the fuel is for, above the litres: a picture and the plate. Back changes it. */
@Composable
fun ForWhat(icon: String, name: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(56.dp).clip(CircleShape).background(AF.Mint), contentAlignment = Alignment.Center) { AfIcon(icon, AF.Green, 32.dp) }
        Text(name, fontSize = 34.sp, lineHeight = 42.sp, fontWeight = FontWeight.SemiBold, color = AF.Ink, maxLines = 2,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = Gap.m))
    }
}

@Composable
fun ConfirmScreen(tablet: Tablet, nav: Nav, r: Route.Confirm, sync: () -> Unit) {
    val details = listOfNotNull(
        tankContext(tablet).takeIf { it.isNotEmpty() }?.let { stringResource(R.string.detail_from_tank, it) },
        if (r.reading.isNotBlank()) stringResource(R.string.detail_reading, r.reading) else null,
        r.workSite?.let { stringResource(R.string.detail_working_at, it) },
        if (r.note.isNotBlank()) r.note else null,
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
        ScrollBody(maxWidth = 760.dp) {
            Column(Modifier.fillMaxWidth().padding(vertical = Gap.l), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Gap.s)) {
                Box(Modifier.size(112.dp).clip(CircleShape).background(AF.Green), contentAlignment = Alignment.Center) {
                    AfIcon("check", Color.White, 72.dp)
                }
                Text(what, fontSize = 34.sp, lineHeight = 44.sp, fontWeight = FontWeight.SemiBold, color = AF.Ink, textAlign = TextAlign.Center)
                Text(stringResource(R.string.saved_slip_no, m.slipNo), fontSize = 20.sp, color = AF.Muted)
            }
            // Only what the storekeeper has to know: a failed print, a shortfall, or that the slip waits for the internet.
            printError?.let { Banner(stringResource(R.string.saved_print_failed, it), Tone.Bad) }
            if (m.kind == "outside" && m.authorisedMl != null && m.litresMl < m.authorisedMl)
                Banner(stringResource(R.string.saved_below_authorised, Fuel.litresWithUnit(m.authorisedMl - m.litresMl)), Tone.Warn)
            when (m.kind) {
                "purchase" -> Banner(stringResource(R.string.saved_purchase_hint), Tone.Ok)
                "transfer" -> Banner(stringResource(R.string.saved_transfer_hint), Tone.Ok)
            }
            if (m.pending != 0 && tablet.sync.lastError.isNotEmpty()) Banner(stringResource(R.string.saved_on_tablet), Tone.Warn)
            PlainButton(stringResource(when {
                printing -> R.string.printing
                printError != null -> R.string.print_try_again
                else -> R.string.reprint
            }), enabled = !printing, icon = "print") { doPrint(printError == null) }
        }
    }
}
