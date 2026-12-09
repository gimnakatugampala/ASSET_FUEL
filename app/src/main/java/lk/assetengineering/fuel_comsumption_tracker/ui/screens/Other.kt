package lk.assetengineering.fuel_comsumption_tracker.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import lk.assetengineering.fuel_comsumption_tracker.R
import lk.assetengineering.fuel_comsumption_tracker.core.Fuel
import lk.assetengineering.fuel_comsumption_tracker.data.Asset
import lk.assetengineering.fuel_comsumption_tracker.data.Movement
import lk.assetengineering.fuel_comsumption_tracker.data.Tablet
import lk.assetengineering.fuel_comsumption_tracker.print.SlipPrinter
import lk.assetengineering.fuel_comsumption_tracker.ui.*
import lk.assetengineering.fuel_comsumption_tracker.ui.theme.AF
import lk.assetengineering.fuel_comsumption_tracker.ui.theme.Gap
import java.io.File

@Composable
fun PhotoBox(file: File?, label: String, onTake: () -> Unit) {
    val bitmap = remember(file?.path) { file?.let { BitmapFactory.decodeFile(it.path, BitmapFactory.Options().apply { inSampleSize = 4 }) } }
    Row(Modifier.fillMaxWidth().heightIn(min = 104.dp).clip(Rounded).background(AF.Card).border(1.dp, AF.Line, Rounded)
        .clickable(role = Role.Button, onClick = onTake).padding(Gap.m), verticalAlignment = Alignment.CenterVertically) {
        if (bitmap != null) {
            Image(bitmap.asImageBitmap(), contentDescription = label, contentScale = ContentScale.Crop, modifier = Modifier.size(80.dp).clip(Rounded))
        } else {
            Box(Modifier.size(80.dp).clip(Rounded).background(AF.Mint), contentAlignment = Alignment.Center) {
                AfIcon("camera", AF.Green, 40.dp)
            }
        }
        Column(Modifier.weight(1f).padding(start = Gap.l)) {
            Text(if (bitmap != null) stringResource(R.string.photo_taken) else label, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = AF.Ink)
            Text(stringResource(if (bitmap != null) R.string.photo_retake_hint else R.string.photo_kept_hint), fontSize = 15.sp, color = AF.Muted)
        }
        AfIcon("camera", AF.Muted, 24.dp)
    }
}

// ---------------------------------------------------------------- Check stock

@Composable
fun CountScreen(tablet: Tablet, nav: Nav, actions: Actions, sync: () -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf("") }
    var sent by remember { mutableStateOf(false) }
    val recorded = tablet.stockMl()
    val counted = Fuel.parseMl(text)
    val diff = counted?.let { it - recorded }

    Screen(stringResource(R.string.home_count), onBack = { nav.back() }, onHome = { nav.home() },
        context = stringResource(R.string.tank_x, tablet.tank?.code ?: ""), footer = {
            if (sent) {
                GoldButton(stringResource(R.string.done)) { nav.home() }
            } else {
                PlainButton(stringResource(R.string.cancel), modifier = Modifier.weight(1f)) { nav.home() }
                GoldButton(stringResource(R.string.count_send), enabled = counted != null, modifier = Modifier.weight(1.6f)) {
                    tablet.count(counted!!, note)
                    sync()
                    sent = true
                }
            }
        }) {
        KeypadPanes(leftWeight = 1.2f, top = {
            if (!sent) TankPicker(tablet, actions, stringResource(R.string.count_which_tank))
            Row(horizontalArrangement = Arrangement.spacedBy(Gap.m)) {
                Stat(stringResource(R.string.count_recorded), Fuel.litresWithUnit(recorded), Modifier.weight(1f))
                Stat(stringResource(R.string.count_measured), if (counted == null) "–" else Fuel.litresWithUnit(counted), Modifier.weight(1f),
                    valueColor = AF.Green)
            }
            if (sent) {
                Banner(stringResource(if (diff == 0L) R.string.count_sent_match else R.string.count_sent_diff), Tone.Ok)
            } else if (diff != null) when {
                diff == 0L -> Banner(stringResource(R.string.count_matches), Tone.Ok)
                diff < 0 -> Banner(stringResource(R.string.count_short, Fuel.litresWithUnit(-diff)), Tone.Warn)
                else -> Banner(stringResource(R.string.count_more, Fuel.litresWithUnit(diff)), Tone.Warn)
            }
        }, keypad = {
            SectionTitle(stringResource(R.string.count_enter))
            LitresPanel(text)
            Keypad({ if (!sent) text = Fuel.keypad(text, it) }, modifier = Modifier.fillMaxWidth())
        }, rest = {
            if (!sent) {
                Field(stringResource(R.string.count_note), note, { note = it.take(200) })
                Hint(stringResource(R.string.count_hint))
            }
        })
    }
}

// ---------------------------------------------------------------- Past slips

private fun movementIcon(m: Movement) = when {
    m.kind == "receipt" -> "add"
    m.kind == "outside" -> "station"
    m.kind == "purchase" -> "truck"
    m.kind == "transfer" -> "truck"
    m.destType == "site" -> "site"
    m.assetKind == "machine" -> "machine"
    m.kind == "issue" -> "truck"
    else -> "stock"
}

@Composable
private fun UploadBadge(m: Movement) = when (m.pending) {
    1 -> Badge(stringResource(R.string.badge_waiting), AF.Warn, AF.WarnInk)
    2 -> Badge(stringResource(R.string.badge_refused), AF.Red, AF.RedInk)
    else -> if (m.erpStatus == "posted") Badge(stringResource(R.string.badge_posted), AF.Mint, AF.Green)
        else Badge(stringResource(R.string.badge_uploaded), AF.Mint, AF.Green)
}

@Composable
private fun movementLine(tablet: Tablet, m: Movement): String {
    val litres = Fuel.litresWithUnit(m.litresMl)
    return when (m.kind) {
        "issue" -> "$litres · ${targetName(m)}"
        "receipt" -> stringResource(R.string.slips_received, litres)
        "outside" -> "$litres · ${targetName(m)} · ${m.stationName ?: ""}"
        "purchase" -> stringResource(R.string.slips_bought, litres, m.stationName ?: "", tablet.storeCode(m.storeId))
        "transfer" -> stringResource(R.string.slips_sent, litres, tablet.storeCode(m.storeId), tablet.storeCode(m.destStoreId))
        "opening" -> stringResource(R.string.slips_opening, litres)
        else -> stringResource(R.string.slips_adjustment, Fuel.litresWithUnit(m.storeDeltaMl), m.note)
    }
}

@Composable
fun SlipsScreen(tablet: Tablet, nav: Nav) {
    val v = tablet.version
    val list = remember(v) { tablet.db.movements(200) }
    Screen(stringResource(R.string.home_slips), onBack = { nav.back() }, onHome = { nav.home() }) {
        ListBody(header = if (list.isEmpty()) ({ Hint(stringResource(R.string.slips_none)) }) else null) {
            items(list, key = { it.id }) { m ->
                ListRow(movementIcon(m), m.slipNo, "${movementLine(tablet, m)} · ${Fuel.shortWhen(m.occurredAt)}",
                    onClick = { nav.go(Route.Slip(m.id)) }) { UploadBadge(m) }
            }
        }
    }
}

@Composable
fun SlipScreen(tablet: Tablet, nav: Nav, actions: Actions, movementId: String) {
    val v = tablet.version
    val m = remember(v, movementId) { tablet.db.movement(movementId) } ?: return
    val fixes = remember(v, movementId) { tablet.db.corrections(movementId) }
    val store = tablet.tankOf(m) ?: return
    var printing by remember { mutableStateOf(false) }
    var printError by remember { mutableStateOf<String?>(null) }
    val asset = m.assetId?.let { remember(it) { tablet.db.assetById(it) } }
    val signedKinds = listOf("issue", "receipt", "outside", "purchase", "transfer")

    Screen(stringResource(R.string.slip_title, m.slipNo), onBack = { nav.back() }, onHome = { nav.home() }, footer = {
        GoldButton(stringResource(if (printing) R.string.printing else R.string.reprint), enabled = !printing, icon = "print") {
            printing = true
            actions.print(m.id, true) { error -> printing = false; printError = error }
        }
    }) {
        Panes(left = {
            SlipPreview(m.title, SlipPrinter.lines(m, store), Fuel.litresWithUnit(m.litresMl), Modifier.fillMaxWidth())
            if (m.kind in signedKinds) SignedBy(tablet, m)
            if (m.noPhotoReason.isNotBlank()) Banner(stringResource(R.string.slip_no_photo, m.noPhotoReason), Tone.Warn)
        }, right = {
            Row { UploadBadge(m) }
            if (m.pending == 2) Banner(stringResource(R.string.slip_refused, m.uploadError ?: ""), Tone.Bad)
            for (f in fixes) {
                val status = when (f.status) {
                    "approved" -> stringResource(R.string.fix_status_approved)
                    "rejected" -> if (f.decisionNote.isNotBlank()) stringResource(R.string.fix_status_rejected_note, f.decisionNote)
                        else stringResource(R.string.fix_status_rejected)
                    "refused" -> stringResource(R.string.fix_status_refused)
                    else -> stringResource(R.string.fix_status_waiting)
                }
                Banner(stringResource(R.string.fix_asked, Fuel.litresWithUnit(f.proposedMl), status), if (f.status == "approved") Tone.Ok else Tone.Warn)
            }
            printError?.let { Banner(stringResource(R.string.slip_print_failed, it), Tone.Bad) }
            if (m.kind in signedKinds && m.pending != 2 && fixes.none { it.status == "open" }) {
                Card(Modifier.fillMaxWidth(), color = AF.Warn) {
                    Text(stringResource(R.string.slip_fix_title), fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = AF.WarnInk)
                    Text(stringResource(R.string.slip_fix_body), fontSize = 15.sp, color = AF.WarnInk)
                }
                PlainButton(stringResource(R.string.slip_fix_button), icon = "fix") { nav.go(Route.Fix(m.id)) }
            }
            if (m.kind in listOf("receipt", "outside", "purchase", "transfer") && m.pending != 2) {
                val added = remember(v, m.id) { tablet.db.evidenceCount(m.id) }
                PlainButton(if (added > 0) stringResource(R.string.slip_add_another_photo, added) else stringResource(R.string.slip_add_photo),
                    icon = "camera") { nav.go(Route.AddPhoto(m.id)) }
            }
            if (asset != null) PlainButton(stringResource(R.string.slip_history, asset.plate), icon = "receipt") { nav.go(Route.History(asset)) }
        })
    }
}

@Composable
fun FixScreen(tablet: Tablet, nav: Nav, movementId: String, sync: () -> Unit) {
    val m = remember(movementId) { tablet.db.movement(movementId) } ?: return
    var text by rememberSaveable { mutableStateOf("") }
    var reason by rememberSaveable { mutableStateOf("") }
    val ml = Fuel.parseMl(text)
    // Saved in English for the admin; shown in the screen language.
    val reasons = listOf(
        "Typed the wrong litres" to R.string.fix_reason_typo,
        "The pump meter showed a different amount" to R.string.fix_reason_meter,
        "Fuel was returned to the store" to R.string.fix_reason_returned,
    )
    Screen(stringResource(R.string.fix_title), onBack = { nav.back() }, onHome = { nav.home() }, footer = {
        PlainButton(stringResource(R.string.cancel), modifier = Modifier.weight(1f)) { nav.back() }
        GoldButton(stringResource(R.string.fix_send), enabled = ml != null && ml != m.litresMl && reason.trim().length >= 2,
            modifier = Modifier.weight(1.6f)) {
            tablet.askToFix(m, ml!!, reason)
            sync()
            nav.back()
        }
    }) {
        KeypadPanes(leftWeight = 1.2f, top = {
            Card(Modifier.fillMaxWidth()) {
                Text("${m.slipNo} · ${targetName(m).ifEmpty { stringResource(R.string.fix_store) }}", fontSize = 18.sp, color = AF.Muted)
                Text(stringResource(R.string.fix_saved, Fuel.litresWithUnit(m.litresMl)), fontSize = 28.sp, fontWeight = FontWeight.SemiBold)
            }
            SectionTitle(stringResource(R.string.fix_correct))
            LitresPanel(text)
        }, keypad = {
            Keypad({ text = Fuel.keypad(text, it) }, modifier = Modifier.fillMaxWidth())
        }, rest = {
            SectionTitle(stringResource(R.string.fix_why))
            for ((saved, label) in reasons) ListRow("fix", stringResource(label), selected = reason == saved, onClick = { reason = saved }) {}
            Field(stringResource(R.string.fix_type_reason), if (reasons.any { it.first == reason }) "" else reason, { reason = it.take(200) })
        })
    }
}

@Composable
fun HistoryScreen(tablet: Tablet, nav: Nav, asset: Asset) {
    var list by remember { mutableStateOf<List<Movement>?>(null) }
    var online by remember { mutableStateOf(true) }
    LaunchedEffect(asset.id) {
        val (found, fromServer) = tablet.history(asset)
        list = found; online = fromServer
    }
    Screen(asset.plate, onBack = { nav.back() }, onHome = { nav.home() }, context = stringResource(R.string.history_context)) {
        val rows = list
        if (rows == null) {
            Hint(stringResource(R.string.loading))
        } else {
            val week = rows.filter { it.occurredAt > System.currentTimeMillis() - 7L * 86_400_000 && it.kind != "adjustment" }
            ListBody(header = {
                Row(horizontalArrangement = Arrangement.spacedBy(Gap.m)) {
                    Stat(stringResource(R.string.history_week), Fuel.litresWithUnit(week.sumOf { it.litresMl }), Modifier.weight(1f), AF.Green)
                    Stat(stringResource(R.string.history_fills), week.size.toString(), Modifier.weight(1f))
                }
                if (!online) Banner(stringResource(R.string.history_offline), Tone.Warn)
                if (rows.isEmpty()) Hint(stringResource(R.string.slips_none))
            }) {
                items(rows, key = { it.id }) { m ->
                    val what = when (m.kind) {
                        "outside" -> m.stationName ?: stringResource(R.string.history_outside)
                        "issue" -> stringResource(R.string.history_issue)
                        "receipt" -> stringResource(R.string.history_receipt)
                        else -> m.kind.replaceFirstChar { it.uppercase() }
                    }
                    ListRow(movementIcon(m), "${Fuel.litresWithUnit(m.litresMl)} · $what",
                        listOfNotNull(Fuel.shortWhen(m.occurredAt), m.slipNo,
                            m.reading.takeIf { it.isNotBlank() }?.let { stringResource(R.string.detail_reading, it) }).joinToString(" · "))
                }
            }
        }
    }
}
