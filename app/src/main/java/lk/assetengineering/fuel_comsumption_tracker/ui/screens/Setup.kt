package lk.assetengineering.fuel_comsumption_tracker.ui.screens

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import lk.assetengineering.fuel_comsumption_tracker.R
import lk.assetengineering.fuel_comsumption_tracker.core.Fuel
import lk.assetengineering.fuel_comsumption_tracker.data.Keeper
import lk.assetengineering.fuel_comsumption_tracker.data.ServerError
import lk.assetengineering.fuel_comsumption_tracker.data.Tablet
import lk.assetengineering.fuel_comsumption_tracker.print.SlipPrinter
import lk.assetengineering.fuel_comsumption_tracker.ui.*
import lk.assetengineering.fuel_comsumption_tracker.ui.theme.AF
import lk.assetengineering.fuel_comsumption_tracker.ui.theme.Gap

/** First launch: the supervisor types the server address and the setup code from the admin app. */
@Composable
fun EnrollScreen(tablet: Tablet) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var url by remember { mutableStateOf(tablet.serverUrl) }
    var code by remember { mutableStateOf("") }
    var name by remember { mutableStateOf(context.getString(R.string.enroll_default_name)) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val w = if (tablet.justEnrolled) tablet.store else null

    Screen(stringResource(R.string.enroll_title), actions = { LanguageSwitch() }, footer = {
        if (w != null) {
            PlainButton(stringResource(R.string.enroll_wrong_store), modifier = Modifier.weight(1f)) { tablet.forgetTablet(); code = "" }
            GoldButton(stringResource(R.string.enroll_start), modifier = Modifier.weight(1.4f)) { tablet.justEnrolled = false }
        } else {
            GoldButton(stringResource(if (busy) R.string.checking else R.string.btn_continue),
                enabled = !busy && url.isNotBlank() && code.length == 8) {
                busy = true; error = ""
                scope.launch {
                    try {
                        tablet.enroll(url, code, name.ifBlank { Build.MODEL ?: "Tablet" })
                    } catch (e: ServerError) {
                        error = if (e.status == 0) context.getString(R.string.sync_no_connection)
                        else context.getString(R.string.enroll_refused, e.message ?: "")
                    } catch (e: Exception) {
                        error = context.getString(R.string.sync_no_connection)
                    } finally {
                        busy = false
                    }
                }
            }
        }
    }) {
        ScrollBody(maxWidth = 620.dp) {
            if (w != null) {
                Heading(stringResource(R.string.enroll_done_heading))
                Card(Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.enroll_belongs_to), fontSize = 16.sp, color = AF.Muted)
                    Text(w.locationName.ifEmpty { w.locationCode }, fontSize = 34.sp, fontWeight = FontWeight.SemiBold, color = AF.Green)
                    Text(stringResource(R.string.enroll_store_line, w.code, w.fuel, Fuel.litresWithUnit(w.stockMl)), fontSize = 17.sp, color = AF.Muted)
                }
                Hint(stringResource(R.string.enroll_done_hint))
            } else {
                Heading(stringResource(R.string.enroll_heading))
                Hint(stringResource(R.string.enroll_hint))
                Field(stringResource(R.string.enroll_server), url, { url = it.trim() }, placeholder = "192.168.1.39:8000")
                Field(stringResource(R.string.enroll_code), code, { code = it.uppercase().filter { c -> c.isLetterOrDigit() }.take(8) })
                Field(stringResource(R.string.enroll_name), name, { name = it.take(40) })
                if (error.isNotEmpty()) Banner(error, Tone.Bad)
            }
        }
    }
}

/** Tap your name, then type your PIN. Works without internet. */
@Composable
fun SignInScreen(tablet: Tablet, nav: Nav) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val v = tablet.version
    val keepers = remember(v) { tablet.db.keepers() }
    var chosen by remember { mutableStateOf<Keeper?>(null) }
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var wrong by remember { mutableIntStateOf(0) }
    var lockedUntil by remember { mutableLongStateOf(0L) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(lockedUntil) { while (System.currentTimeMillis() < lockedUntil) { now = System.currentTimeMillis(); delay(1000) }; now = System.currentTimeMillis() }
    val store = tablet.store
    val k = chosen
    val locked = now < lockedUntil

    val signIn: () -> Unit = {
        if (k != null) {
            checking = true
            scope.launch {
                val ok = tablet.checkPin(k, pin)
                checking = false
                if (ok) {
                    wrong = 0
                    tablet.signIn(k)
                } else {
                    wrong++
                    pin = ""
                    error = context.getString(R.string.signin_wrong_pin)
                    if (wrong >= 5) { lockedUntil = System.currentTimeMillis() + 30_000; wrong = 0 }
                }
            }
        }
    }

    Screen(stringResource(R.string.app_name), context = store?.let { "${it.locationName.ifEmpty { it.locationCode }} · ${it.code}" } ?: "",
        actions = {
            LanguageSwitch()
            HeaderButton("settings", stringResource(R.string.settings_title)) { nav.go(Route.Settings) }
        },
        footer = if (k == null) null else {
            {
                PlainButton(stringResource(R.string.signin_not_me, k.name), modifier = Modifier.weight(1f)) { chosen = null; pin = "" }
                GoldButton(stringResource(if (checking) R.string.checking else R.string.signin_button),
                    enabled = pin.length >= 4 && !checking && !locked, modifier = Modifier.weight(1.4f), onClick = signIn)
            }
        },
    ) {
        if (k == null) {
            ScrollBody(maxWidth = 1100.dp) {
                Heading(stringResource(R.string.signin_tap_name))
                if (keepers.isEmpty()) {
                    Banner(stringResource(if (tablet.sync.lastOkAt == 0L) R.string.signin_loading_keepers else R.string.signin_no_keepers), Tone.Warn)
                }
                KeeperGrid(keepers) { chosen = it; pin = ""; error = "" }
            }
        } else {
            Panes(leftWeight = 1f, rightWeight = 0.9f, left = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Avatar(k.name, 72.dp)
                    Column(Modifier.padding(start = Gap.l)) {
                        Text(stringResource(R.string.signin_hello, k.name), fontSize = 28.sp, fontWeight = FontWeight.SemiBold, color = AF.Ink)
                        Text(stringResource(R.string.signin_type_pin), fontSize = 18.sp, color = AF.Muted)
                    }
                }
                Row(Modifier.padding(vertical = Gap.l), horizontalArrangement = Arrangement.spacedBy(Gap.l)) {
                    repeat(maxOf(4, pin.length)) { i ->
                        Box(Modifier.size(28.dp).clip(CircleShape).background(if (i < pin.length) AF.Green else AF.Line))
                    }
                }
                if (locked) Banner(stringResource(R.string.signin_locked, ((lockedUntil - now) / 1000 + 1).toInt()), Tone.Bad)
                else if (error.isNotEmpty()) Banner(error, Tone.Bad)
                Hint(stringResource(R.string.signin_pin_hint))
            }, right = {
                Keypad({ key -> if (!locked) pin = Fuel.pinKeypad(pin, key) }, decimal = false, modifier = Modifier.fillMaxWidth())
            })
        }
    }
}

@Composable
private fun Avatar(name: String, size: Dp) {
    Box(Modifier.size(size).clip(CircleShape).background(AF.Mint), contentAlignment = Alignment.Center) {
        Text(name.trim().take(1).uppercase(), fontSize = (size.value * 0.42f).sp, color = AF.Green, fontWeight = FontWeight.SemiBold)
    }
}

/** Big name cards, as many per row as fit. */
@Composable
private fun KeeperGrid(keepers: List<Keeper>, onPick: (Keeper) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = (maxWidth / 230.dp).toInt().coerceIn(2, 5)
        Column(verticalArrangement = Arrangement.spacedBy(Gap.m)) {
            for (row in keepers.chunked(columns)) {
                Row(horizontalArrangement = Arrangement.spacedBy(Gap.m)) {
                    for (keeper in row) {
                        Column(
                            Modifier.weight(1f).heightIn(min = 150.dp).clip(Rounded).background(AF.Card).border(1.dp, AF.Line, Rounded)
                                .clickable(role = Role.Button) { onPick(keeper) }.padding(Gap.l),
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                        ) {
                            Avatar(keeper.name, 64.dp)
                            Text(keeper.name, fontSize = 20.sp, fontWeight = FontWeight.Medium, color = AF.Ink, textAlign = TextAlign.Center,
                                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = Gap.m))
                        }
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** Language, printer, uploads and tablet details. Opened from the gear on the sign-in screen or Home. */
@Composable
fun SettingsScreen(tablet: Tablet, nav: Nav, actions: Actions) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val v = tablet.version
    var devices by remember { mutableStateOf(SlipPrinter.pairedDevices(context)) }
    var columns by remember(v) { mutableIntStateOf(tablet.printerColumns()) }
    var confirmReset by remember { mutableStateOf(false) }
    val sync = tablet.sync

    Screen(stringResource(R.string.settings_title), onBack = { nav.back() }) {
        Panes(left = {
            SectionTitle(stringResource(R.string.settings_language))
            Segmented(listOf(Lang.SI to "සිංහල", Lang.EN to "English"), Lang.code) { Lang.set(context, it) }
            Hint(stringResource(R.string.settings_language_hint))

            SectionTitle(stringResource(R.string.settings_printer))
            Hint(stringResource(R.string.settings_printer_hint))
            if (!SlipPrinter.hasBluetoothPermission(context)) {
                PlainButton(stringResource(R.string.settings_allow_bluetooth), icon = "print") {
                    actions.askBluetooth { devices = SlipPrinter.pairedDevices(context) }
                }
            }
            Segmented(listOf("48" to stringResource(R.string.settings_paper_80), "32" to stringResource(R.string.settings_paper_58)),
                columns.toString()) {
                columns = it.toInt(); tablet.setPrinter(tablet.printerAddress(), tablet.printerName(), columns)
            }
            ListRow("print", stringResource(R.string.settings_android_printing), stringResource(R.string.settings_android_printing_sub),
                selected = tablet.printerAddress() == null, onClick = { tablet.setPrinter(null, null, columns) }) {}
            for ((name, address) in devices) {
                ListRow("print", name, address, selected = tablet.printerAddress() == address,
                    onClick = { tablet.setPrinter(address, name, columns) }) {}
            }
        }, right = {
            SectionTitle(stringResource(R.string.settings_uploads))
            Card(Modifier.fillMaxWidth()) {
                Text(if (sync.waiting == 0) stringResource(R.string.sync_all_uploaded)
                    else pluralStringResource(R.plurals.sync_waiting, sync.waiting, sync.waiting), fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                Text(if (sync.lastOkAt == 0L) stringResource(R.string.sync_never)
                    else stringResource(R.string.sync_last, Fuel.shortWhen(sync.lastOkAt)), color = AF.Muted, fontSize = 16.sp)
                if (sync.lastError.isNotEmpty()) Text(sync.lastError, color = AF.RedInk, fontSize = 16.sp)
                Text(stringResource(R.string.settings_server, tablet.serverUrl), color = AF.Muted, fontSize = 14.sp)
                Text(stringResource(R.string.settings_tablet_line, tablet.db.get("letter") ?: "", tablet.store?.code ?: ""), color = AF.Muted, fontSize = 14.sp)
            }
            PlainButton(stringResource(if (sync.running) R.string.sync_running else R.string.sync_now), enabled = !sync.running, icon = "cloud") {
                scope.launch { tablet.syncNow() }
            }
            SectionTitle(stringResource(R.string.settings_reset_title))
            if (confirmReset) {
                val waiting = tablet.db.outboxCount()
                if (waiting > 0) {
                    Banner(pluralStringResource(R.plurals.settings_reset_blocked, waiting, waiting), Tone.Bad)
                } else {
                    Banner(stringResource(R.string.settings_reset_warning), Tone.Warn)
                    PlainButton(stringResource(R.string.settings_reset_yes), color = AF.RedInk) { tablet.forgetTablet() }
                }
                PlainButton(stringResource(R.string.cancel)) { confirmReset = false }
            } else {
                PlainButton(stringResource(R.string.settings_reset), color = AF.RedInk) { confirmReset = true }
            }
        })
    }
}
