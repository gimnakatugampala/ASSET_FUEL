package lk.assetengineering.fuel_comsumption_tracker.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import lk.assetengineering.fuel_comsumption_tracker.camera.ReceiptScanner
import lk.assetengineering.fuel_comsumption_tracker.core.Fuel
import lk.assetengineering.fuel_comsumption_tracker.core.ReceiptRead
import lk.assetengineering.fuel_comsumption_tracker.data.Evidence
import lk.assetengineering.fuel_comsumption_tracker.data.Station
import lk.assetengineering.fuel_comsumption_tracker.data.Tablet
import androidx.compose.ui.res.stringResource
import lk.assetengineering.fuel_comsumption_tracker.R
import lk.assetengineering.fuel_comsumption_tracker.ui.Actions
import lk.assetengineering.fuel_comsumption_tracker.ui.BigChoice
import lk.assetengineering.fuel_comsumption_tracker.ui.Hint
import lk.assetengineering.fuel_comsumption_tracker.ui.LocalFit
import lk.assetengineering.fuel_comsumption_tracker.ui.Banner
import lk.assetengineering.fuel_comsumption_tracker.ui.Card
import lk.assetengineering.fuel_comsumption_tracker.ui.Field
import lk.assetengineering.fuel_comsumption_tracker.ui.PlainButton
import lk.assetengineering.fuel_comsumption_tracker.ui.Tone
import lk.assetengineering.fuel_comsumption_tracker.ui.theme.AF
import java.io.File
import java.math.BigDecimal

/** The photo of a station receipt or delivery note, what the camera read from it, or why there is no photo. */
class ReceiptState(
    photoPath: String? = null, fingerprint: String = "", ocrText: String = "", readLitresMl: Long? = null,
    readNumber: String = "", readAmountCents: Long? = null, readDone: Boolean = false, noPhoto: Boolean = false,
    reason: String = "", usedOn: String = "",
) {
    var photoPath by mutableStateOf(photoPath)
    var fingerprint by mutableStateOf(fingerprint)
    var ocrText by mutableStateOf(ocrText)
    var readLitresMl by mutableStateOf(readLitresMl)
    var readNumber by mutableStateOf(readNumber)
    var readAmountCents by mutableStateOf(readAmountCents)
    var readDone by mutableStateOf(readDone)
    var noPhoto by mutableStateOf(noPhoto)
    var reason by mutableStateOf(reason)
    /** Set when the photo matches one already saved: the slip it is on. */
    var usedOn by mutableStateOf(usedOn)
    var reading by mutableStateOf(false)

    val photo: File? get() = photoPath?.let { File(it) }
    /** A photo, or a reason for having none. */
    val ready: Boolean get() = !reading && (photoPath != null || noPhoto && reason.trim().length >= 3)

    fun evidence(amountCents: Long?, date: String, plate: String = "") = Evidence(
        amountCents = amountCents, receiptDate = date, receiptPlate = plate,
        readLitresMl = if (photoPath != null) readLitresMl else null, readReference = if (photoPath != null) readNumber else "",
        readAmountCents = if (photoPath != null) readAmountCents else null, ocrText = if (photoPath != null) ocrText else "",
        noPhotoReason = if (photoPath == null && noPhoto) reason.trim() else "", fingerprint = if (photoPath != null) fingerprint else "",
    )

    companion object {
        val Saver = listSaver<ReceiptState, Any?>(
            save = { listOf(it.photoPath, it.fingerprint, it.ocrText, it.readLitresMl, it.readNumber, it.readAmountCents, it.readDone,
                it.noPhoto, it.reason, it.usedOn) },
            restore = { v -> ReceiptState(v[0] as String?, v[1] as String, v[2] as String, v[3] as Long?, v[4] as String, v[5] as Long?,
                v[6] as Boolean, v[7] as Boolean, v[8] as String, v[9] as String) },
        )
    }
}

@Composable
fun rememberReceiptState(): ReceiptState = rememberSaveable(saver = ReceiptState.Saver) { ReceiptState() }

/** Litres as the keypad shows them: "40", "30.5". */
fun keypadText(ml: Long): String = BigDecimal.valueOf(ml).movePointLeft(3).stripTrailingZeros().toPlainString()

/** Amount as typed: "11320.00". */
fun amountText(cents: Long): String = BigDecimal.valueOf(cents).movePointLeft(2).toPlainString()

/** The station named on the receipt, if one of the known stations' words appears in the text. */
fun stationOnReceipt(stations: List<Station>, text: String): Station? {
    val upper = text.uppercase()
    return stations.map { s -> s to s.label.uppercase().split(" ", ",", "-", "·").count { it.length >= 4 && upper.contains(it) } }
        .filter { it.second > 0 }.maxByOrNull { it.second }?.first
}

/**
 * Take the photo, check it was not used before, read it, and hand what was read to the screen
 * so it can fill the empty fields. The storekeeper then checks every value before saving.
 */
@Composable
fun ReceiptCapture(tablet: Tablet, actions: Actions, state: ReceiptState, label: String, onRead: (ReceiptRead) -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (state.noPhoto) {
            Card(Modifier.fillMaxWidth(), color = AF.Warn) {
                Text(stringResource(R.string.receipt_typed_title), fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = AF.WarnInk)
                Text(stringResource(R.string.receipt_typed_body), fontSize = 15.sp, color = AF.WarnInk)
            }
            Field(stringResource(R.string.receipt_why_no_photo), state.reason, { state.reason = it.take(150) })
            PlainButton(stringResource(R.string.receipt_take_photo_instead), icon = "camera") { state.noPhoto = false }
        } else {
            CaptureParts(tablet, actions, state, label, onRead)
        }
    }
}

@Composable
private fun CaptureParts(tablet: Tablet, actions: Actions, state: ReceiptState, label: String, onRead: (ReceiptRead) -> Unit) {
    val scope = rememberCoroutineScope()
    run {
        val take = {
            actions.takePhoto { file ->
                if (file != null) scope.launch {
                    state.reading = true
                    val fingerprint = ReceiptScanner.fingerprint(file)
                    val used = fingerprint.takeIf { it.isNotEmpty() }?.let { tablet.db.photoUsed(it) }
                    if (used != null) {
                        state.usedOn = "${used.slipNo}${if (used.target.isNotEmpty()) " (${used.target})" else ""}"
                        file.delete()
                        state.reading = false
                        return@launch
                    }
                    state.usedOn = ""
                    state.photoPath = file.path
                    state.fingerprint = fingerprint
                    val read = ReceiptScanner.read(file)
                    state.ocrText = read.text
                    state.readLitresMl = read.litresMl
                    state.readNumber = read.number
                    state.readAmountCents = read.amountCents
                    state.readDone = true
                    state.reading = false
                    onRead(read)
                }
            }
        }
        val photo = state.photo
        if (photo != null) PhotoBox(photo, label, take)
        else BigChoice("camera", label, Modifier.fillMaxWidth().height(if (LocalFit.current.compact) 220.dp else 300.dp),
            color = AF.Green, ink = Color.White, onClick = take)
        when {
            state.usedOn.isNotEmpty() -> Banner(stringResource(R.string.receipt_photo_used, state.usedOn), Tone.Bad)
            state.reading -> Hint(stringResource(R.string.receipt_reading))
            state.readDone && (state.readLitresMl != null || state.readNumber.isNotEmpty() || state.readAmountCents != null) ->
                Banner(stringResource(R.string.receipt_read_ok, listOfNotNull(
                    state.readLitresMl?.let { Fuel.litresWithUnit(it) },
                    state.readAmountCents?.let { "Rs ${Fuel.rupees(it)}" },
                    state.readNumber.takeIf { it.isNotEmpty() }?.let { "No. $it" },
                ).joinToString(" · ")), Tone.Ok)
            state.readDone -> Banner(stringResource(R.string.receipt_unreadable), Tone.Warn)
        }
        if (state.photoPath == null) PlainButton(stringResource(R.string.receipt_no_photo)) { state.noPhoto = true; state.usedOn = "" }
    }
}
