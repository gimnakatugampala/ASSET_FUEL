package lk.assetengineering.fuel_comsumption_tracker.ui.screens

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import lk.assetengineering.fuel_comsumption_tracker.core.Fuel
import lk.assetengineering.fuel_comsumption_tracker.data.Keeper
import lk.assetengineering.fuel_comsumption_tracker.data.Tablet
import lk.assetengineering.fuel_comsumption_tracker.print.SlipPrinter
import lk.assetengineering.fuel_comsumption_tracker.ui.Actions
import lk.assetengineering.fuel_comsumption_tracker.ui.AfIcon
import lk.assetengineering.fuel_comsumption_tracker.ui.Banner
import lk.assetengineering.fuel_comsumption_tracker.ui.Card
import lk.assetengineering.fuel_comsumption_tracker.ui.Field
import lk.assetengineering.fuel_comsumption_tracker.ui.GoldButton
import lk.assetengineering.fuel_comsumption_tracker.ui.Keypad
import lk.assetengineering.fuel_comsumption_tracker.ui.ListRow
import lk.assetengineering.fuel_comsumption_tracker.ui.Nav
import lk.assetengineering.fuel_comsumption_tracker.ui.PlainButton
import lk.assetengineering.fuel_comsumption_tracker.ui.Rounded
import lk.assetengineering.fuel_comsumption_tracker.ui.Screen
import lk.assetengineering.fuel_comsumption_tracker.ui.Tone
import lk.assetengineering.fuel_comsumption_tracker.ui.theme.AF

/** First launch: the supervisor types the server address and the setup code from the admin app. */
@Composable
fun EnrollScreen(tablet: Tablet) {
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf(tablet.serverUrl) }
    var code by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("Store tablet") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }

    Screen("Set up this tablet") {
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.Center) {
            Column(Modifier.width(560.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                val w = if (tablet.justEnrolled) tablet.store else null
                if (w != null) {
                    Spacer(Modifier.height(40.dp))
                    Card(Modifier.fillMaxWidth()) {
                        Text("This tablet now belongs to", fontSize = 16.sp, color = AF.Muted)
                        Text(w.locationName.ifEmpty { w.locationCode }, fontSize = 34.sp, fontWeight = FontWeight.SemiBold)
                        Text("Store ${w.code} · ${w.fuel} · recorded stock ${Fuel.litresWithUnit(w.stockMl)}", fontSize = 17.sp, color = AF.Muted)
                    }
                    GoldButton("Start the fuel desk") { tablet.justEnrolled = false }
                    PlainButton("Wrong store? Go back") { tablet.forgetTablet(); code = "" }
                } else {
                    Text("Your supervisor creates the setup code in the admin app: Setup › Stores and tablets › Set up a tablet.",
                        fontSize = 17.sp, color = AF.Muted)
                    Field("Server address", url, { url = it.trim() }, placeholder = "fuel.yourcompany.lk or 192.168.1.39:8000")
                    Field("Setup code (8 letters and numbers)", code, { code = it.uppercase().filter { c -> c.isLetterOrDigit() }.take(8) })
                    Field("Name for this tablet", name, { name = it.take(40) })
                    if (error.isNotEmpty()) Banner(error, Tone.Bad)
                    GoldButton(if (busy) "Checking…" else "Continue", enabled = !busy && url.isNotBlank() && code.length == 8) {
                        busy = true; error = ""
                        scope.launch {
                            try {
                                tablet.enroll(url, code, name.ifBlank { Build.MODEL ?: "Tablet" })
                            } catch (e: Exception) {
                                error = e.message ?: "Could not reach the server"
                            } finally {
                                busy = false
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Tap your name, then type your PIN. Works without internet. */
@Composable
fun SignInScreen(tablet: Tablet, nav: Nav) {
    val scope = rememberCoroutineScope()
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

    Screen("Asset Fuel", context = store?.let { "${it.locationName} · ${it.code}" } ?: "", right = {
        Box(Modifier.size(48.dp).clip(Rounded).clickable { nav.go(lk.assetengineering.fuel_comsumption_tracker.ui.Route.Settings) },
            contentAlignment = Alignment.Center) { AfIcon("settings", androidx.compose.ui.graphics.Color.White) }
    }) {
        val k = chosen
        if (k == null) {
            Text("Tap your name", fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(14.dp))
            if (keepers.isEmpty()) {
                Banner(if (tablet.sync.lastOkAt == 0L) "Getting the list of storekeepers… Check the internet." else
                    "No storekeeper has a PIN for this store yet. Ask your supervisor to add you in the admin app.", Tone.Warn)
            }
            LazyVerticalGrid(GridCells.Adaptive(220.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(keepers, key = { it.id }) { keeper ->
                    Column(Modifier.clip(Rounded).background(AF.Card).border(1.dp, AF.Line, Rounded)
                        .clickable { chosen = keeper; pin = ""; error = "" }.padding(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(64.dp).clip(CircleShape).background(AF.Mint), contentAlignment = Alignment.Center) {
                            Text(keeper.name.take(1).uppercase(), fontSize = 28.sp, color = AF.Green, fontWeight = FontWeight.SemiBold)
                        }
                        Text(keeper.name, fontSize = 20.sp, modifier = Modifier.padding(top = 10.dp))
                    }
                }
            }
        } else {
            val locked = now < lockedUntil
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text("Hello, ${k.name}", fontSize = 30.sp, fontWeight = FontWeight.SemiBold)
                    Text("Type your PIN", fontSize = 18.sp, color = AF.Muted)
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        repeat(maxOf(4, pin.length)) { i ->
                            Box(Modifier.size(26.dp).clip(CircleShape).background(if (i < pin.length) AF.Green else AF.Line))
                        }
                    }
                    if (locked) Banner("Too many wrong PINs. Wait ${(lockedUntil - now) / 1000 + 1} seconds.", Tone.Bad)
                    else if (error.isNotEmpty()) Banner(error, Tone.Bad)
                    Spacer(Modifier.weight(1f))
                    GoldButton(if (checking) "Checking…" else "Sign in", enabled = pin.length >= 4 && !checking && !locked) {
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
                                error = "Wrong PIN. Try again."
                                if (wrong >= 5) { lockedUntil = System.currentTimeMillis() + 30_000; wrong = 0 }
                            }
                        }
                    }
                    PlainButton("Not ${k.name}? Go back") { chosen = null; pin = "" }
                }
                Keypad({ key -> if (!locked) pin = Fuel.pinKeypad(pin, key) }, decimal = false, modifier = Modifier.width(380.dp))
            }
        }
    }
}

/** Printer, sync and tablet details. Opened from the gear on the sign-in screen or Home. */
@Composable
fun SettingsScreen(tablet: Tablet, nav: Nav, actions: Actions) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val v = tablet.version
    var devices by remember { mutableStateOf(SlipPrinter.pairedDevices(context)) }
    var columns by remember(v) { mutableIntStateOf(tablet.printerColumns()) }
    var confirmReset by remember { mutableStateOf(false) }
    val sync = tablet.sync

    Screen("Tablet settings", onBack = { nav.back() }) {
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Slip printer", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                Text("Pair the Bluetooth printer in Android Settings first, then pick it here.", fontSize = 15.sp, color = AF.Muted)
                if (!SlipPrinter.hasBluetoothPermission(context)) {
                    PlainButton("Allow Bluetooth") { actions.askBluetooth { devices = SlipPrinter.pairedDevices(context) } }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PlainButton("80 mm paper", modifier = Modifier.weight(1f), color = if (columns == 48) AF.Green else AF.Ink) {
                        columns = 48; tablet.setPrinter(tablet.printerAddress(), tablet.printerName(), 48)
                    }
                    PlainButton("58 mm paper", modifier = Modifier.weight(1f), color = if (columns == 32) AF.Green else AF.Ink) {
                        columns = 32; tablet.setPrinter(tablet.printerAddress(), tablet.printerName(), 32)
                    }
                }
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        ListRow("print", "Android printing", "Wi-Fi or USB printer, or save as PDF", selected = tablet.printerAddress() == null,
                            onClick = { tablet.setPrinter(null, null, columns) }) {}
                    }
                    items(devices, key = { it.second }) { (name, address) ->
                        ListRow("print", name, address, selected = tablet.printerAddress() == address,
                            onClick = { tablet.setPrinter(address, name, columns) }) {}
                    }
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Uploads", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                Card(Modifier.fillMaxWidth()) {
                    Text(if (sync.waiting == 0) "Everything uploaded" else "${sync.waiting} waiting to upload", fontSize = 18.sp)
                    Text(if (sync.lastOkAt == 0L) "Not yet in touch with the server" else "Last upload ${Fuel.shortWhen(sync.lastOkAt)}", color = AF.Muted)
                    if (sync.lastError.isNotEmpty()) Text(sync.lastError, color = AF.RedInk)
                    Text("Server: ${tablet.serverUrl}", color = AF.Muted, fontSize = 14.sp)
                    Text("Tablet ${tablet.db.get("letter") ?: ""} · store ${tablet.store?.code ?: ""}", color = AF.Muted, fontSize = 14.sp)
                }
                PlainButton(if (sync.running) "Uploading…" else "Upload now", enabled = !sync.running) { scope.launch { tablet.syncNow() } }
                Spacer(Modifier.weight(1f))
                if (confirmReset) {
                    if (tablet.db.outboxCount() > 0) {
                        Banner("${tablet.db.outboxCount()} entries are not uploaded yet. Connect to the internet and upload first.", Tone.Bad)
                    } else {
                        Banner("This removes the store from this tablet. You will need a new setup code.", Tone.Warn)
                        PlainButton("Yes, set up again", color = AF.RedInk) { tablet.forgetTablet() }
                    }
                } else {
                    PlainButton("Set up this tablet again", color = AF.RedInk) { confirmReset = true }
                }
            }
        }
    }
}
