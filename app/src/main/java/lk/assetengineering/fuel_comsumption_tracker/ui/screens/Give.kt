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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import lk.assetengineering.fuel_comsumption_tracker.core.Fuel
import lk.assetengineering.fuel_comsumption_tracker.data.Asset
import lk.assetengineering.fuel_comsumption_tracker.data.Tablet
import lk.assetengineering.fuel_comsumption_tracker.print.SlipPrinter
import lk.assetengineering.fuel_comsumption_tracker.ui.Actions
import lk.assetengineering.fuel_comsumption_tracker.ui.AfIcon
import lk.assetengineering.fuel_comsumption_tracker.ui.AssetRow
import lk.assetengineering.fuel_comsumption_tracker.ui.Banner
import lk.assetengineering.fuel_comsumption_tracker.ui.Card
import lk.assetengineering.fuel_comsumption_tracker.ui.Field
import lk.assetengineering.fuel_comsumption_tracker.ui.GoldButton
import lk.assetengineering.fuel_comsumption_tracker.ui.Job
import lk.assetengineering.fuel_comsumption_tracker.ui.Keypad
import lk.assetengineering.fuel_comsumption_tracker.ui.ListRow
import lk.assetengineering.fuel_comsumption_tracker.ui.LitresPanel
import lk.assetengineering.fuel_comsumption_tracker.ui.Nav
import lk.assetengineering.fuel_comsumption_tracker.ui.Party
import lk.assetengineering.fuel_comsumption_tracker.ui.OwnershipBadge
import lk.assetengineering.fuel_comsumption_tracker.ui.PlainButton
import lk.assetengineering.fuel_comsumption_tracker.ui.QuickLitres
import lk.assetengineering.fuel_comsumption_tracker.ui.Rounded
import lk.assetengineering.fuel_comsumption_tracker.ui.Route
import lk.assetengineering.fuel_comsumption_tracker.ui.Screen
import lk.assetengineering.fuel_comsumption_tracker.ui.SlipPreview
import lk.assetengineering.fuel_comsumption_tracker.ui.Target
import lk.assetengineering.fuel_comsumption_tracker.ui.Tone
import lk.assetengineering.fuel_comsumption_tracker.ui.theme.AF

private fun jobName(job: Job) = if (job == Job.Give) "Give fuel" else "Outside station fuel"

/** "Give fuel · from KDW-FUEL2" where the location has several tanks. */
private fun giveContext(tablet: Tablet) = tankContext(tablet).let { if (it.isEmpty()) "Give fuel" else "Give fuel · from $it" }

/** After choosing the asset: Give goes to litres, Outside goes to the station receipt. */
private fun next(nav: Nav, job: Job, asset: Asset, method: String) {
    if (job == Job.Give) nav.go(Route.Litres(Target.ToAsset(asset), method)) else nav.go(Route.Outside(asset, method))
}

/** Check a scanned label. Returns a problem to show, or null after moving on. */
private fun scanned(tablet: Tablet, nav: Nav, job: Job, contents: String?): String? {
    val code = Fuel.qrCode(contents) ?: return null // scanner closed with Back
    tablet.tankFromQr(code)?.let { t ->
        tablet.chooseTank(t.id)
        return "Tank ${t.code} chosen. Now scan the vehicle or machine."
    }
    if (code.startsWith("AF-B-")) return "That is a barrel label ($code). To give fuel into barrels, choose the site from the list."
    val asset = tablet.db.assetByCode(code)
        ?: return "This QR label ($code) is not in the register. Choose from the list, and tell your supervisor."
    if (!asset.active) return "${asset.plate} is switched off and cannot receive fuel. Ask your supervisor."
    nav.go(Route.Found(job, asset))
    return null
}

@Composable
fun ChooseScreen(tablet: Tablet, nav: Nav, actions: Actions, job: Job) {
    val v = tablet.version
    val assets = remember(v) { tablet.db.assets() }
    val sites = remember(v) { tablet.db.sites() }
    var search by remember { mutableStateOf("") }
    var tab by remember { mutableStateOf("all") }
    var problem by remember { mutableStateOf("") }
    val key = Fuel.plateKey(search)
    val shown = assets.filter { a ->
        (tab == "all" || (tab == "vehicle" && !a.isMachine) || (tab == "machine" && a.isMachine)) &&
            (key.isEmpty() || Fuel.plateKey(a.plate).contains(key) || a.plateDigits.contains(key))
    }
    val shownSites = if (job == Job.Give && (tab == "all" || tab == "site"))
        sites.filter { key.isEmpty() || Fuel.plateKey(it.code + it.name).contains(key) } else emptyList()
    val method = if (search.isNotEmpty()) "digits" else "list"

    Screen(if (job == Job.Give) "Give fuel to…" else "Which vehicle or machine?", onBack = { nav.back() }, onHome = { nav.home() },
        context = if (job == Job.Give) giveContext(tablet) else jobName(job)) {
        TwoColumns(leftWeight = 0.8f, rightWeight = 1.6f, left = {
            Column(
                Modifier.fillMaxWidth().weight(1f).clip(Rounded).background(AF.Green)
                    .clickable { problem = ""; actions.scanQr { problem = scanned(tablet, nav, job, it) ?: "" } }.padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
            ) {
                AfIcon("qr", Color.White, 64.dp)
                Spacer(Modifier.height(14.dp))
                Text("Scan QR label", fontSize = 32.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                Text("Vehicles and machines", fontSize = 17.sp, color = Color.White.copy(alpha = 0.85f))
            }
            if (problem.isNotEmpty()) Banner(problem, if (problem.startsWith("Tank ")) Tone.Ok else Tone.Bad)
            if (job == Job.Give) TankPicker(tablet, actions, "From tank")
            Hint("No label, or it does not scan? Choose from the list.")
            PlainButton("Cancel") { nav.home() }
        }, right = {
            Field("Search plate or machine ID (numbers are enough)", search, { search = it })
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val tabs = mutableListOf("all" to "All", "vehicle" to "Vehicles", "machine" to "Machines")
                if (job == Job.Give) tabs.add("site" to "Sites (barrels)")
                for ((id, label) in tabs) {
                    Box(Modifier.weight(1f).height(48.dp).clip(Rounded).background(if (tab == id) AF.Green else AF.Card)
                        .clickable { tab = id }, contentAlignment = Alignment.Center) {
                        Text(label, fontSize = 17.sp, color = if (tab == id) Color.White else AF.Ink)
                    }
                }
            }
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (tab != "site") items(shown, key = { it.id }) { a -> AssetRow(a, onClick = { next(nav, job, a, method) }) }
                items(shownSites, key = { "site-" + it.code }) { s ->
                    ListRow("site", "Site ${s.code}", s.name + " · fuel goes in barrels", onClick = {
                        nav.go(Route.Litres(Target.ToSite(s), "list"))
                    })
                }
                if (shown.isEmpty() && shownSites.isEmpty()) item { Hint("Nothing found. Not listed? Ask your supervisor to add it in the admin app.") }
            }
        })
    }
}

@Composable
fun FoundScreen(tablet: Tablet, nav: Nav, actions: Actions, job: Job, asset: Asset) {
    val last = remember(asset.id) { tablet.db.lastFill(asset.id) }
    var problem by remember { mutableStateOf("") }
    Screen("Is this the right one?", onBack = { nav.back() }, onHome = { nav.home() }, context = jobName(job)) {
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.Center) {
            Column(Modifier.width(560.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Card(Modifier.fillMaxWidth()) {
                    Text("Found in the register", fontSize = 15.sp, color = AF.Green)
                    Text(asset.plate, fontSize = 48.sp, fontWeight = FontWeight.SemiBold)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(listOf(if (asset.isMachine) "Machine" else "Vehicle", asset.assetType).filter { it.isNotBlank() }.joinToString(" · "),
                            fontSize = 20.sp)
                        OwnershipBadge(asset.isRented)
                    }
                    if (asset.rentalSupplier.isNotBlank()) Text(asset.rentalSupplier, fontSize = 16.sp, color = AF.Muted)
                    Text("Label ${asset.code}", fontSize = 15.sp, color = AF.Muted)
                    if (last != null) Text("Last fuel from this store: ${Fuel.shortWhen(last.occurredAt)} · ${Fuel.litresWithUnit(last.litresMl)}",
                        fontSize = 16.sp, modifier = Modifier.padding(top = 8.dp))
                }
                if (problem.isNotEmpty()) Banner(problem, Tone.Bad)
                GoldButton("Yes, this one") { next(nav, job, asset, "qr") }
                PlainButton("Scan again") {
                    actions.scanQr { contents ->
                        val code = Fuel.qrCode(contents)
                        val other = code?.let { tablet.db.assetByCode(it) }
                        when {
                            code == null -> Unit
                            other == null -> problem = "This QR label ($code) is not in the register."
                            !other.active -> problem = "${other.plate} is switched off and cannot receive fuel."
                            else -> { nav.back(); nav.go(Route.Found(job, other)) }
                        }
                    }
                }
                PlainButton("Choose from the list instead") { nav.back() }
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

    Screen("How many litres?", onBack = { nav.back() }, onHome = { nav.home() }, context = giveContext(tablet)) {
        TwoColumns(leftWeight = 1.4f, rightWeight = 1f, left = {
            when (target) {
                is Target.ToAsset -> AssetRow(target.asset, sub = "Tap to change the vehicle or machine", onClick = { nav.back() })
                is Target.ToSite -> ListRow("site", "Site ${target.site.code}", "${target.site.name} · tap to change", onClick = { nav.back() })
            }
            LitresPanel(text)
            QuickLitres(tablet.quickLitres()) { text = it.toString() }
            if (asset != null) Field(if (asset.isMachine) "Machine hours (if you can see them)" else "Odometer km (if you can see it)",
                reading, { reading = it.filter { c -> c.isDigit() || c == '.' }.take(10) }, numeric = true)
            if (asset != null && sites.isNotEmpty()) Box {
                PlainButton("Working at: ${workSite?.let { c -> sites.firstOrNull { it.code == c }?.let { "${it.code} ${it.name}" } ?: c } ?: "not given (optional)"}") { siteMenu = true }
                DropdownMenu(expanded = siteMenu, onDismissRequest = { siteMenu = false }) {
                    DropdownMenuItem(text = { Text("Not given") }, onClick = { workSite = null; siteMenu = false })
                    for (s in sites) DropdownMenuItem(text = { Text("${s.code} · ${s.name}", fontSize = 18.sp) },
                        onClick = { workSite = s.code; siteMenu = false })
                }
            }
            if (asset == null) Field("Note, e.g. how many barrels (optional)", note, { note = it.take(100) })
            if (asset != null && ml != null && limit != null && ml > limit) Banner("More than ${Fuel.litresWithUnit(limit)} for ${asset.plate}. Check the litres before saving.", Tone.Warn)
            else if (ml != null && ml > stock) Banner("More than the recorded stock (${Fuel.litresWithUnit(stock)}). Check the litres.", Tone.Warn)
            Spacer(Modifier.weight(1f))
            GoldButton("Next: sign", enabled = ml != null && ml > 0) {
                nav.go(Route.Confirm(target, method, ml!!, reading, note, workSite))
            }
        }, right = {
            Keypad({ text = Fuel.keypad(text, it) }, modifier = Modifier.fillMaxWidth(), keyHeight = 72.dp)
            PlainButton("Cancel") { nav.home() }
        })
    }
}

@Composable
fun ConfirmScreen(tablet: Tablet, nav: Nav, r: Route.Confirm, sync: () -> Unit) {
    val after = tablet.stockMl() - r.litresMl
    val details = listOfNotNull(
        tankContext(tablet).takeIf { it.isNotEmpty() }?.let { "From tank $it" },
        if (r.reading.isNotBlank()) "Reading ${r.reading}" else null,
        r.workSite?.let { "Working at $it" },
        if (r.note.isNotBlank()) r.note else null,
        "Stock after: ${Fuel.litresWithUnit(after)}",
    )
    when (val t = r.target) {
        is Target.ToAsset -> SignScreen(tablet, nav, "Give fuel", "Give to ${t.asset.plate}", r.litresMl, details,
            Party.Driver, t.asset.id, "Storekeeper (issued by)",
            { signoff -> tablet.giveToAsset(t.asset, r.litresMl, r.reading, r.method, signoff, r.workSite) }, sync)
        is Target.ToSite -> SignScreen(tablet, nav, "Give fuel", "Give to site ${t.site.code}", r.litresMl, details,
            Party.Collector, null, "Storekeeper (issued by)",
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

    val what = when (m.kind) {
        "issue" -> "${Fuel.litresWithUnit(m.litresMl)} given to ${m.target}"
        "receipt" -> "${Fuel.litresWithUnit(m.litresMl)} added to the store"
        "purchase" -> "${Fuel.litresWithUnit(m.litresMl)} in transit to ${tablet.storeCode(m.storeId).ifEmpty { "the store" }}"
        "transfer" -> "${Fuel.litresWithUnit(m.litresMl)} sent to ${tablet.storeCode(m.destStoreId).ifEmpty { "the store" }}"
        else -> "${Fuel.litresWithUnit(m.litresMl)} for ${m.target} at ${m.stationName ?: "the station"}"
    }
    Screen("Saved", onHome = { nav.home() }) {
        TwoColumns(left = {
            Spacer(Modifier.weight(1f))
            Heading(when (m.kind) { "receipt" -> "Fuel received"; "outside" -> "Outside fuel saved"; "purchase" -> "Purchase saved"; "transfer" -> "Fuel sent"; else -> "Fuel issued" })
            Banner(what, Tone.Ok)
            Hint("Slip ${m.slipNo}")
            if (m.kind == "outside") Hint("Added to the ${if (m.assetKind == "machine") "machine" else "vehicle"} history. Store stock is unchanged.")
            else if (m.kind == "purchase") Hint("Company stock purchase. Stock goes up when the store receives it with Add fuel.")
            else if (m.kind == "transfer") Hint("It is on the way. The other store adds it with Add fuel when it arrives; any loss goes to the admin.")
            else Card(Modifier.fillMaxWidth()) {
                Text("Stock now${if (tablet.manyTanks) " in ${store.code}" else ""} ${Fuel.litresWithUnit(tablet.stockMl(store))}",
                    fontSize = 22.sp, fontWeight = FontWeight.Medium)
            }
            if (m.kind == "outside" && m.authorisedMl != null && m.litresMl < m.authorisedMl)
                Banner("${Fuel.litresWithUnit(m.authorisedMl - m.litresMl)} below the authorised litres. The admin will see it.", Tone.Warn)
            Banner(if (m.pending == 0) "Uploaded to the office" else "Saved on this tablet. It uploads when the internet is there.",
                if (m.pending == 0) Tone.Ok else Tone.Warn)
            printError?.let { Banner("The fuel is saved, but the slip did not print. $it", Tone.Bad) }
            Spacer(Modifier.weight(1f))
        }, right = {
            SlipPreview(m.title, SlipPrinter.lines(m, store).take(5), Fuel.litresWithUnit(m.litresMl), Modifier.fillMaxWidth())
            GoldButton("Done") { nav.home() }
            if (m.kind == "issue") PlainButton("Give fuel to another") { nav.home(); nav.go(Route.Choose(Job.Give)) }
            if (m.kind == "outside") PlainButton("Another outside fill") { nav.home(); nav.go(Route.Choose(Job.Outside)) }
            PlainButton(if (printing) "Printing…" else if (printError != null) "Try printing again" else "Reprint slip", enabled = !printing) {
                doPrint(printError == null)
            }
        })
    }
}

