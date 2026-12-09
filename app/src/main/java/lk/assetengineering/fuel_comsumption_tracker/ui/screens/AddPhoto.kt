package lk.assetengineering.fuel_comsumption_tracker.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import lk.assetengineering.fuel_comsumption_tracker.core.Fuel
import lk.assetengineering.fuel_comsumption_tracker.data.Tablet
import lk.assetengineering.fuel_comsumption_tracker.ui.Actions
import lk.assetengineering.fuel_comsumption_tracker.ui.Banner
import lk.assetengineering.fuel_comsumption_tracker.ui.Card
import lk.assetengineering.fuel_comsumption_tracker.ui.Field
import lk.assetengineering.fuel_comsumption_tracker.ui.GoldButton
import lk.assetengineering.fuel_comsumption_tracker.ui.Nav
import lk.assetengineering.fuel_comsumption_tracker.ui.PlainButton
import lk.assetengineering.fuel_comsumption_tracker.ui.Screen
import lk.assetengineering.fuel_comsumption_tracker.ui.Tone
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

    Screen("Add a photo", onBack = { nav.back() }, onHome = { nav.home() }, context = "Slip ${m.slipNo}") {
        TwoColumns(leftWeight = 1.2f, rightWeight = 1f, left = {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (ask != null) Banner("The admin asked: ${ask.note}", Tone.Warn)
                if (saved) Banner("Photo saved. It uploads with the next sync and is kept beside the original.", Tone.Ok)
                else ReceiptCapture(tablet, actions, receipt, "Photo of the receipt or delivery note") {}
            }
        }, right = {
            Card(Modifier.fillMaxWidth()) {
                Text(m.slipNo, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                Text("${Fuel.litresWithUnit(m.litresMl)} · ${Fuel.shortWhen(m.occurredAt)}", fontSize = 17.sp)
                Text(if (m.noPhotoReason.isNotBlank()) "Saved without a photo: ${m.noPhotoReason}"
                    else if (m.hasPhoto || m.photoPath != null) "The first photo stays as it is." else "", fontSize = 15.sp, color = AF.Muted)
            }
            Hint("Adding a photo does not change the litres or the slip. To change litres, ask the admin to fix the entry.")
            if (!saved) Field("Note (optional), e.g. clearer copy", note, { note = it.take(200) })
            Spacer(Modifier.weight(1f))
            if (saved) GoldButton("Done") { nav.back() }
            else GoldButton("Save photo", enabled = receipt.photoPath != null && !receipt.reading) {
                tablet.addEvidence(m, receipt.photo!!, receipt.fingerprint, receipt.evidence(null, ""), note)
                sync()
                saved = true
            }
            PlainButton("Cancel") { nav.back() }
        })
    }
}
