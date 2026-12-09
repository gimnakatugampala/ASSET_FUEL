package lk.assetengineering.fuel_comsumption_tracker.ui.screens

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import lk.assetengineering.fuel_comsumption_tracker.R
import lk.assetengineering.fuel_comsumption_tracker.core.Fuel
import lk.assetengineering.fuel_comsumption_tracker.data.Tablet
import lk.assetengineering.fuel_comsumption_tracker.ui.*
import lk.assetengineering.fuel_comsumption_tracker.ui.theme.AF

/**
 * Add a photo to a saved slip (Figma I: capture evidence). The original photo, the saved values and the
 * no-photo flag stay as they were; the new photo is kept beside them for the admin.
 */
@Composable
fun AddPhotoScreen(tablet: Tablet, nav: Nav, actions: Actions, movementId: String, sync: () -> Unit) {
    val m = remember(tablet.version, movementId) { tablet.db.movement(movementId) } ?: return
    val ask = remember(tablet.version, movementId) { tablet.db.photoRequests().firstOrNull { it.movementId == movementId } }
    val receipt = rememberReceiptState()
    var note by rememberSaveable { mutableStateOf("") }
    var saved by rememberSaveable { mutableStateOf(false) }

    Screen(stringResource(R.string.photo_title), onBack = { nav.back() }, onHome = { nav.home() },
        context = stringResource(R.string.slip_title, m.slipNo), footer = {
            if (saved) {
                GoldButton(stringResource(R.string.done)) { nav.back() }
            } else {
                PlainButton(stringResource(R.string.cancel), modifier = Modifier.weight(1f)) { nav.back() }
                GoldButton(stringResource(R.string.photo_save), enabled = receipt.photoPath != null && !receipt.reading,
                    modifier = Modifier.weight(1.6f)) {
                    tablet.addEvidence(m, receipt.photo!!, receipt.fingerprint, receipt.evidence(null, ""), note)
                    sync()
                    saved = true
                }
            }
        }) {
        Panes(leftWeight = 1.2f, rightWeight = 1f, left = {
            if (ask != null) Banner(stringResource(R.string.photo_admin_asked, ask.note), Tone.Warn)
            if (saved) Banner(stringResource(R.string.photo_saved), Tone.Ok)
            else ReceiptCapture(tablet, actions, receipt, stringResource(R.string.photo_receipt_or_note)) {}
        }, right = {
            Card(Modifier.fillMaxWidth()) {
                Text(m.slipNo, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                Text("${Fuel.litresWithUnit(m.litresMl)} · ${Fuel.shortWhen(m.occurredAt)}", fontSize = 17.sp)
                val line = if (m.noPhotoReason.isNotBlank()) stringResource(R.string.photo_saved_without, m.noPhotoReason)
                    else if (m.hasPhoto || m.photoPath != null) stringResource(R.string.photo_first_stays) else ""
                if (line.isNotEmpty()) Text(line, fontSize = 15.sp, color = AF.Muted)
            }
            Hint(stringResource(R.string.photo_hint))
            if (!saved) Field(stringResource(R.string.photo_note), note, { note = it.take(200) })
        })
    }
}
