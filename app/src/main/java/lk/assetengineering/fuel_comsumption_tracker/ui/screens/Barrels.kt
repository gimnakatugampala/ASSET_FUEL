package lk.assetengineering.fuel_comsumption_tracker.ui.screens

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import lk.assetengineering.fuel_comsumption_tracker.R
import lk.assetengineering.fuel_comsumption_tracker.core.Fuel
import lk.assetengineering.fuel_comsumption_tracker.data.BarrelStatus
import lk.assetengineering.fuel_comsumption_tracker.data.Tablet
import lk.assetengineering.fuel_comsumption_tracker.ui.*
import lk.assetengineering.fuel_comsumption_tracker.ui.theme.AF

/** The barrel register of this location: scan a barrel's QR label, or pick it from the list. */
@Composable
fun BarrelsScreen(tablet: Tablet, nav: Nav, actions: Actions) {
    val ctx = LocalContext.current
    val barrels = remember(tablet.version) { tablet.barrels() }
    var search by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf("") }
    val shown = barrels.filter { search.isBlank() || it.code.contains(search.trim(), true) }

    Screen(stringResource(R.string.home_barrels), onBack = { nav.back() }, onHome = { nav.home() }, context = stringResource(R.string.barrels_context)) {
        ListPanes(left = {
            ScanTile(stringResource(R.string.barrels_scan), "") {
                problem = ""
                actions.scanQr { contents ->
                    val code = Fuel.qrCode(contents) ?: return@scanQr
                    val b = tablet.barrelFromQr(code)
                    if (b == null) problem = ctx.getString(R.string.barrels_not_here, code) else nav.go(Route.Barrel(b.id))
                }
            }
            if (problem.isNotEmpty()) Banner(problem, Tone.Bad)
            Hint(stringResource(R.string.barrels_hint))
        }, header = {
            Field(stringResource(R.string.barrels_search), search, { search = it.take(20) })
        }) {
            items(shown, key = { it.id }) { b ->
                ListRow("stock", b.code, listOfNotNull(barrelStatusName(b.status), b.siteCode?.let { stringResource(R.string.site_x, it) },
                    tablet.storeCode(b.storeId)).joinToString(" · "), onClick = { nav.go(Route.Barrel(b.id)) })
            }
            if (shown.isEmpty()) item { Hint(stringResource(R.string.barrels_none)) }
        }
    }
}

/** Change where one barrel is. "Lost" needs a reason and waits for the admin. */
@Composable
fun BarrelScreen(tablet: Tablet, nav: Nav, barrelId: String, sync: () -> Unit) {
    val b = remember(tablet.version, barrelId) { tablet.db.barrel(barrelId) } ?: return
    val sites = remember(tablet.version) { tablet.db.sites() }
    var status by rememberSaveable { mutableStateOf<String?>(null) }
    var siteCode by rememberSaveable { mutableStateOf<String?>(b.siteCode) }
    var note by rememberSaveable { mutableStateOf("") }
    var saved by rememberSaveable { mutableStateOf(false) }
    val needsSite = status == "at_site" || status == "in_use"
    val ready = status != null && status != b.status && (!needsSite || siteCode != null) && (status != "lost" || note.isNotBlank())

    Screen(stringResource(R.string.barrel_title, b.code), onBack = { nav.back() }, onHome = { nav.home() },
        context = stringResource(R.string.barrels_context), footer = {
            if (saved) {
                GoldButton(stringResource(R.string.done)) { nav.back() }
            } else {
                PlainButton(stringResource(R.string.cancel), modifier = Modifier.weight(1f)) { nav.back() }
                GoldButton(stringResource(if (status == "lost") R.string.barrel_send_loss else R.string.save), enabled = ready && b.active,
                    modifier = Modifier.weight(1.6f)) {
                    tablet.setBarrelStatus(b, status!!, if (needsSite) siteCode else null, note)
                    sync()
                    saved = true
                }
            }
        }) {
        Panes(leftWeight = 1f, rightWeight = 1.2f, left = {
            Card(Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.barrel_now), fontSize = 15.sp, color = AF.Muted)
                Text(barrelStatusName(b.status), fontSize = 34.sp, fontWeight = FontWeight.SemiBold, color = AF.Ink)
                b.siteCode?.let { Text(stringResource(R.string.site_x, it), fontSize = 18.sp) }
                Text(stringResource(R.string.barrel_owned_by, tablet.storeCode(b.storeId)), fontSize = 15.sp, color = AF.Muted)
            }
            if (!b.active) Banner(stringResource(R.string.barrel_inactive, barrelStatusName(b.status)), Tone.Warn)
            if (saved) Banner(stringResource(if (status == "lost") R.string.barrel_loss_sent else R.string.saved_short), Tone.Ok)
        }, right = {
            SectionTitle(stringResource(R.string.barrel_where))
            for ((value, _) in BarrelStatus.choices) {
                ListRow(if (value == "lost") "warn" else "stock", barrelStatusName(value),
                    if (value == b.status) stringResource(R.string.barrel_current) else "",
                    selected = status == value, onClick = { if (!saved) status = value })
            }
            if (needsSite) {
                SectionTitle(stringResource(R.string.barrel_which_site))
                for (s in sites) ListRow("site", s.code, s.name, selected = siteCode == s.code, onClick = { siteCode = s.code })
            }
            Field(stringResource(if (status == "lost") R.string.barrel_reason_required else R.string.note_optional), note, { note = it.take(200) })
        })
    }
}
