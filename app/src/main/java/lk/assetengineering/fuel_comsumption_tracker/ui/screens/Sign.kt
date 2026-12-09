package lk.assetengineering.fuel_comsumption_tracker.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import lk.assetengineering.fuel_comsumption_tracker.core.Fuel
import lk.assetengineering.fuel_comsumption_tracker.data.Movement
import lk.assetengineering.fuel_comsumption_tracker.data.Signoff
import lk.assetengineering.fuel_comsumption_tracker.data.Tablet
import lk.assetengineering.fuel_comsumption_tracker.ui.Banner
import lk.assetengineering.fuel_comsumption_tracker.ui.Card
import lk.assetengineering.fuel_comsumption_tracker.ui.Field
import lk.assetengineering.fuel_comsumption_tracker.ui.GoldButton
import lk.assetengineering.fuel_comsumption_tracker.ui.Nav
import lk.assetengineering.fuel_comsumption_tracker.ui.Party
import lk.assetengineering.fuel_comsumption_tracker.ui.PlainButton
import lk.assetengineering.fuel_comsumption_tracker.ui.Rounded
import lk.assetengineering.fuel_comsumption_tracker.ui.Route
import lk.assetengineering.fuel_comsumption_tracker.ui.Screen
import lk.assetengineering.fuel_comsumption_tracker.ui.SignaturePad
import lk.assetengineering.fuel_comsumption_tracker.ui.SignatureState
import lk.assetengineering.fuel_comsumption_tracker.ui.Tone
import lk.assetengineering.fuel_comsumption_tracker.ui.theme.AF

private val CERTIFIER_TITLES = listOf("Supervisor", "Site engineer", "Manager")

/**
 * The last step before a slip is saved, like the sign-off boxes of the paper Goods Issued Note:
 * the driver (or whoever collects or delivers) signs, the storekeeper signs, and a supervisor can sign too.
 */
@Composable
fun SignScreen(
    tablet: Tablet, nav: Nav, context: String, heading: String, litresMl: Long, details: List<String>,
    party: Party, assetId: String?, keeperRole: String, onSave: (Signoff) -> Movement, sync: () -> Unit,
) {
    val other = remember { SignatureState() }
    val mine = remember { SignatureState() }
    val boss = remember { SignatureState() }
    var name by rememberSaveable { mutableStateOf("") }
    var title by rememberSaveable { mutableStateOf(party.titles.first()) }
    var withBoss by rememberSaveable { mutableStateOf(false) }
    var bossName by rememberSaveable { mutableStateOf("") }
    var bossTitle by rememberSaveable { mutableStateOf(CERTIFIER_TITLES.first()) }
    var saving by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf("") }
    val names = remember(assetId) { tablet.db.recentSignerNames(assetId) }
    val missing = listOfNotNull(
        if (other.isEmpty) party.label.substringBefore(" (").lowercase() else null,
        if (mine.isEmpty) "storekeeper" else null,
        if (withBoss && boss.isEmpty) "supervisor" else null,
    )

    Screen("Sign the slip", onBack = { nav.back() }, onHome = { nav.home() }, context = context) {
        TwoColumns(leftWeight = 1f, rightWeight = 1.5f, left = {
            Card(Modifier.fillMaxWidth()) {
                Text(heading, fontSize = 20.sp, color = AF.Muted)
                Text(Fuel.litresWithUnit(litresMl), fontSize = 64.sp, fontWeight = FontWeight.SemiBold)
                for (line in details) Text(line, fontSize = 16.sp, color = AF.Muted)
            }
            Hint("Sign with a finger, like on the paper note.")
            Row(Modifier.fillMaxWidth().clip(Rounded).background(AF.Card).padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("Supervisor signs too", fontSize = 18.sp, modifier = Modifier.weight(1f))
                Switch(checked = withBoss, onCheckedChange = { withBoss = it })
            }
            if (problem.isNotEmpty()) Banner(problem, Tone.Bad)
            Spacer(Modifier.weight(1f))
            if (missing.isNotEmpty()) Hint("Waiting for: ${missing.joinToString(", ")}")
            GoldButton("Save and print", enabled = missing.isEmpty() && !saving) {
                saving = true
                try {
                    val signoff = Signoff(
                        name, title, other.toPng(), mine.toPng(),
                        if (withBoss) bossName else "", if (withBoss) bossTitle else "", if (withBoss) boss.toPng() else null,
                    )
                    val m = onSave(signoff)
                    sync()
                    nav.finish(Route.Saved(m.id))
                } catch (error: Exception) {
                    saving = false
                    problem = "The slip was not saved. Try again. (${error.javaClass.simpleName})"
                }
            }
            PlainButton("Go back and change") { nav.back() }
        }, right = {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SignBox(party.label, other) {
                    Field("Name (optional)", name, { name = it.take(60) })
                    Choices(names, name) { name = it }
                    Choices(party.titles, title) { title = it }
                }
                SignBox("$keeperRole · ${tablet.keeper?.name ?: ""}", mine)
                if (withBoss) SignBox("Certified by", boss) {
                    Field("Name", bossName, { bossName = it.take(60) })
                    Choices(CERTIFIER_TITLES, bossTitle) { bossTitle = it }
                }
            }
        })
    }
}

@Composable
private fun SignBox(label: String, state: SignatureState, extra: @Composable ColumnScope.() -> Unit = {}) {
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (!state.isEmpty) Text("Clear", fontSize = 17.sp, color = AF.Green, fontWeight = FontWeight.Medium,
                modifier = Modifier.clip(Rounded).clickable { state.clear() }.padding(horizontal = 12.dp, vertical = 8.dp))
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), content = extra)
        Spacer(Modifier.height(8.dp))
        SignaturePad(state, Modifier.fillMaxWidth().height(170.dp))
    }
}

/** Tap-to-pick pills, so names and job titles need little typing. */
@Composable
private fun Choices(values: List<String>, selected: String, onPick: (String) -> Unit) {
    if (values.isEmpty()) return
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (v in values) {
            val on = v.equals(selected.trim(), ignoreCase = true)
            Box(Modifier.height(44.dp).clip(Rounded).background(if (on) AF.Green else AF.Mint).clickable { onPick(v) }
                .padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                Text(v, fontSize = 17.sp, color = if (on) AF.Card else AF.Green, fontWeight = FontWeight.Medium)
            }
        }
    }
}

/** Who signed a saved slip. Pictures show for slips signed on this tablet. */
@Composable
fun SignedBy(tablet: Tablet, m: Movement) {
    val first = when {
        m.kind == "purchase" || m.kind == "transfer" || m.purchaseId != null -> "Carried by"
        m.kind == "receipt" -> "Delivered by"
        m.destType == "site" -> "Collected by"
        else -> "Requested by"
    }
    val rows = listOfNotNull(
        Triple("requested", first, listOf(m.requestedByName, m.requestedByTitle).filter { it.isNotBlank() }.joinToString(" · ")),
        Triple("issued", when (m.kind) { "receipt" -> "Received by"; "purchase" -> "Bought by"; "transfer" -> "Sent by"; else -> "Issued by" },
            "${m.recordedByName ?: ""} · Storekeeper"),
        if (m.certifiedByName.isNotBlank() || m.signed("certified"))
            Triple("certified", "Certified by", listOf(m.certifiedByName, m.certifiedByTitle).filter { it.isNotBlank() }.joinToString(" · ")) else null,
    )
    Card(Modifier.fillMaxWidth()) {
        Text("Signatures", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = AF.Ink)
        for ((role, label, who) in rows) {
            val picture = remember(m.id, role) {
                tablet.signatureFile(m.id, role).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(label, fontSize = 15.sp, color = AF.Muted)
                    Text(who.ifBlank { "–" }, fontSize = 16.sp, color = AF.Ink)
                }
                when {
                    picture != null -> Image(picture.asImageBitmap(), contentDescription = "$label signature", contentScale = ContentScale.Fit,
                        modifier = Modifier.width(160.dp).height(54.dp).clip(Rounded).background(AF.Card))
                    m.signed(role) -> Text("Signed", fontSize = 15.sp, color = AF.Green)
                    else -> Text("Not signed", fontSize = 15.sp, color = AF.WarnInk)
                }
            }
        }
    }
}
