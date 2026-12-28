package lk.assetengineering.fuel_comsumption_tracker

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import lk.assetengineering.fuel_comsumption_tracker.data.Tablet
import lk.assetengineering.fuel_comsumption_tracker.print.SlipPrinter
import lk.assetengineering.fuel_comsumption_tracker.ui.Actions
import lk.assetengineering.fuel_comsumption_tracker.ui.Lang
import lk.assetengineering.fuel_comsumption_tracker.ui.Localized
import lk.assetengineering.fuel_comsumption_tracker.ui.Nav
import lk.assetengineering.fuel_comsumption_tracker.ui.Route
import lk.assetengineering.fuel_comsumption_tracker.ui.screens.ChooseScreen
import lk.assetengineering.fuel_comsumption_tracker.ui.screens.ConfirmScreen
import lk.assetengineering.fuel_comsumption_tracker.ui.screens.CountScreen
import lk.assetengineering.fuel_comsumption_tracker.ui.screens.EnrollScreen
import lk.assetengineering.fuel_comsumption_tracker.ui.screens.FixScreen
import lk.assetengineering.fuel_comsumption_tracker.ui.screens.FoundScreen
import lk.assetengineering.fuel_comsumption_tracker.ui.screens.HistoryScreen
import lk.assetengineering.fuel_comsumption_tracker.ui.screens.HomeScreen
import lk.assetengineering.fuel_comsumption_tracker.ui.screens.MeterScreen
import lk.assetengineering.fuel_comsumption_tracker.ui.screens.MoreScreen
import lk.assetengineering.fuel_comsumption_tracker.ui.screens.PickScreen
import lk.assetengineering.fuel_comsumption_tracker.ui.screens.TransferScreen
import lk.assetengineering.fuel_comsumption_tracker.ui.screens.BarrelsScreen
import lk.assetengineering.fuel_comsumption_tracker.ui.screens.BarrelScreen
import lk.assetengineering.fuel_comsumption_tracker.ui.screens.AddPhotoScreen
import lk.assetengineering.fuel_comsumption_tracker.ui.screens.LitresScreen
import lk.assetengineering.fuel_comsumption_tracker.ui.screens.OutsideChoiceScreen
import lk.assetengineering.fuel_comsumption_tracker.ui.screens.OutsideScreen
import lk.assetengineering.fuel_comsumption_tracker.ui.screens.PurchaseScreen
import lk.assetengineering.fuel_comsumption_tracker.ui.screens.ReceiveScreen
import lk.assetengineering.fuel_comsumption_tracker.ui.screens.SavedScreen
import lk.assetengineering.fuel_comsumption_tracker.ui.screens.SettingsScreen
import lk.assetengineering.fuel_comsumption_tracker.ui.screens.SignInScreen
import lk.assetengineering.fuel_comsumption_tracker.ui.screens.SignScreen
import lk.assetengineering.fuel_comsumption_tracker.ui.screens.SlipScreen
import lk.assetengineering.fuel_comsumption_tracker.ui.screens.SlipsScreen
import lk.assetengineering.fuel_comsumption_tracker.ui.theme.AssetFuelTheme
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val tablet = Tablet.get(this)
        SlipPrinter.storeCode = { tablet.storeCode(it) }
        Lang.load(this)
        // Light icons on the green header, dark icons over the white footer. The screens pad
        // themselves clear of both bars, the same on Android 11 (Tab A) and Android 15+.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        setContent { AssetFuelTheme { Localized { App(tablet) } } }
    }
}

@Composable
fun App(tablet: Tablet) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val nav = remember { Nav() }
    val screens = rememberSaveableStateHolder()
    nav.onDrop = { key -> screens.removeState(key) }

    // Scanner, camera and permission launchers. Each keeps the callback of the screen that asked.
    val scanCallback = remember { arrayOfNulls<(String?) -> Unit>(1) }
    val scanner = rememberLauncherForActivityResult(ScanContract()) { result -> scanCallback[0]?.invoke(result.contents) }

    val photoCallback = remember { arrayOfNulls<(File?) -> Unit>(1) }
    val photoTarget = remember { arrayOfNulls<File>(1) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val file = photoTarget[0]
        val done = photoCallback[0]
        if (!ok || file == null || !file.exists() || file.length() == 0L) {
            done?.invoke(null)
        } else {
            scope.launch {
                withContext(Dispatchers.IO) { shrinkJpeg(file) }
                done?.invoke(file)
            }
        }
    }
    val startCamera = {
        val file = tablet.photoFile()
        photoTarget[0] = file
        val uri: Uri = FileProvider.getUriForFile(context, context.packageName + ".receipts", file)
        camera.launch(uri)
    }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startCamera() else photoCallback[0]?.invoke(null)
    }

    val bluetoothDone = remember { arrayOfNulls<() -> Unit>(1) }
    val bluetoothPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { bluetoothDone[0]?.invoke() }

    val actions = remember {
        Actions(
            scanQr = { onResult ->
                scanCallback[0] = onResult
                scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                    .setPrompt(Lang.str(context, R.string.scan_prompt)).setBeepEnabled(true).setOrientationLocked(false))
            },
            takePhoto = { onResult ->
                photoCallback[0] = onResult
                if (context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startCamera()
                else cameraPermission.launch(Manifest.permission.CAMERA)
            },
            print = { movementId, reprint, onDone ->
                scope.launch {
                    val m = tablet.db.movement(movementId)
                    val store = m?.let { tablet.tankOf(it) }
                    if (m == null || store == null) { onDone(Lang.str(context, R.string.slip_not_found)); return@launch }
                    val address = tablet.printerAddress()
                    val header = SlipPrinter.Header(tablet.companyName(), tablet.companyAddress())
                    val signature = { role: String -> tablet.signatureFile(m.id, role).takeIf { it.exists() }?.readBytes() }
                    if (address == null) {
                        SlipPrinter.printSystem(context, m, store, header, signature)
                        onDone(null)
                    } else {
                        val bytes = withContext(Dispatchers.Default) {
                            SlipPrinter.escPos(m, store, tablet.printerColumns(), reprint, header, signature)
                        }
                        onDone(SlipPrinter.printBluetooth(context, address, bytes))
                    }
                    if (reprint) tablet.noteReprint(m)
                }
            },
            askBluetooth = { onDone ->
                bluetoothDone[0] = onDone
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) bluetoothPermission.launch(Manifest.permission.BLUETOOTH_CONNECT) else onDone()
            },
        )
    }

    // Upload and download every minute while the app is open; saving also starts a sync.
    LaunchedEffect(tablet.enrolled) {
        while (tablet.enrolled) {
            tablet.syncNow()
            delay(60_000)
        }
    }

    if (!tablet.enrolled || tablet.justEnrolled) {
        EnrollScreen(tablet)
        return
    }
    // After sign-out every flow starts again from Home.
    LaunchedEffect(tablet.keeper) { if (tablet.keeper == null && nav.current != Route.Settings) nav.home() }
    BackHandler(enabled = nav.stack.size > 1) { nav.back() }
    if (tablet.keeper == null) {
        // Signed out: only the sign-in screen and the tablet settings (printer, sync) are open.
        if (nav.current == Route.Settings) SettingsScreen(tablet, nav, actions) else SignInScreen(tablet, nav)
        return
    }
    val sync = { scope.launch { tablet.syncNow() }; Unit }
    screens.SaveableStateProvider(nav.currentKey) { Screens(tablet, nav, actions, sync) }
}

@Composable
private fun Screens(tablet: Tablet, nav: Nav, actions: Actions, sync: () -> Unit) {
    when (val r = nav.current) {
        Route.Home -> HomeScreen(tablet, nav, actions)
        Route.More -> MoreScreen(tablet, nav)
        is Route.Choose -> ChooseScreen(tablet, nav, actions, r.job)
        is Route.Pick -> PickScreen(tablet, nav, r.job, r.sites)
        is Route.Found -> FoundScreen(tablet, nav, actions, r.job, r.asset)
        is Route.Litres -> LitresScreen(tablet, nav, r.target, r.method)
        is Route.Confirm -> ConfirmScreen(tablet, nav, r, sync)
        is Route.Sign -> SignScreen(tablet, nav, r.context, r.heading, r.litresMl, r.details, r.party, r.assetId, r.keeperRole, r.save, sync)
        is Route.Saved -> SavedScreen(tablet, nav, actions, r.movementId)
        Route.Receive -> ReceiveScreen(tablet, nav, actions, sync)
        is Route.Outside -> OutsideScreen(tablet, nav, actions, r.asset, r.method, sync)
        Route.OutsideChoice -> OutsideChoiceScreen(nav)
        Route.Purchase -> PurchaseScreen(tablet, nav, actions)
        Route.Transfer -> TransferScreen(tablet, nav, actions)
        Route.Barrels -> BarrelsScreen(tablet, nav, actions)
        is Route.Barrel -> BarrelScreen(tablet, nav, r.barrelId, sync)
        Route.Count -> CountScreen(tablet, nav, actions, sync)
        is Route.Meter -> MeterScreen(tablet, nav, r.storeId, sync)
        Route.Slips -> SlipsScreen(tablet, nav)
        is Route.Slip -> SlipScreen(tablet, nav, actions, r.movementId)
        is Route.Fix -> FixScreen(tablet, nav, r.movementId, sync)
        is Route.AddPhoto -> AddPhotoScreen(tablet, nav, actions, r.movementId, sync)
        is Route.History -> HistoryScreen(tablet, nav, r.asset)
        Route.Settings -> SettingsScreen(tablet, nav, actions)
    }
}

/** Camera photos can be 5 to 10 MB. Receipts stay readable at 1600 px and quality 80, under 1 MB. */
private fun shrinkJpeg(file: File) {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 1600) sample *= 2
    val decoded = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return
    // Turn the picture upright, because re-saving drops the camera's rotation note and text reading needs it upright.
    val degrees = when (ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90f
        ExifInterface.ORIENTATION_ROTATE_180 -> 180f
        ExifInterface.ORIENTATION_ROTATE_270 -> 270f
        else -> 0f
    }
    val bitmap = if (degrees == 0f) decoded else
        Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, Matrix().apply { postRotate(degrees) }, true)
    file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 80, it) }
    if (bitmap !== decoded) decoded.recycle()
    bitmap.recycle()
}
