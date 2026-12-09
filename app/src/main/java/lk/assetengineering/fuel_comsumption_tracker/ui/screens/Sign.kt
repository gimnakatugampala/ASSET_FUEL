package lk.assetengineering.fuel_comsumption_tracker.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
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
import lk.assetengineering.fuel_comsumption_tracker.data.Movement
import lk.assetengineering.fuel_comsumption_tracker.data.Signoff
import lk.assetengineering.fuel_comsumption_tracker.data.Tablet
import lk.assetengineering.fuel_comsumption_tracker.ui.*
import lk.assetengineering.fuel_comsumption_tracker.ui.theme.AF
import lk.assetengineering.fuel_comsumption_tracker.ui.theme.Gap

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
    val ctx = LocalContext.current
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
        if (other.isEmpty) stringResource(party.short) else null,
        if (mine.isEmpty) stringResource(R.string.who_storekeeper) else null,
        if (withBoss && boss.isEmpty) stringResource(R.string.who_supervisor) else null,
    )

    Screen(stringResource(R.string.sign_title), onBack = { nav.back() }, onHome = { nav.home() }, context = context, footer = {
        PlainButton(stringResource(R.string.sign_go_back), modifier = Modifier.weight(1f)) { nav.back() }
        GoldButton(stringResource(R.string.sign_save_print), enabled = missing.isEmpty() && !saving, icon = "print",
            modifier = Modifier.weight(1.6f)) {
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
                problem = ctx.getString(R.string.sign_not_saved, error.javaClass.simpleName)
            }
        }
    }) {
        Panes(leftWeight = 1f, rightWeight = 1.5f, left = {
            Card(Modifier.fillMaxWidth()) {
                Text(heading, fontSize = 19.sp, color = AF.Muted)
                Text(Fuel.litresWithUnit(litresMl), fontSize = 60.sp, fontWeight = FontWeight.SemiBold, color = AF.Ink)
                for (line in details) Text(line, fontSize = 16.sp, color = AF.Muted)
            }
            Hint(stringResource(R.string.sign_hint))
            SwitchRow(stringResource(R.string.sign_supervisor_too), withBoss) { withBoss = it }
            if (problem.isNotEmpty()) Banner(problem, Tone.Bad)
            if (missing.isNotEmpty()) Banner(stringResource(R.string.sign_waiting_for, missing.joinToString(", ")), Tone.Warn)
        }, right = {
            SignBox(stringResource(party.label), other) {
                Field(stringResource(R.string.sign_name_optional), name, { name = it.take(60) })
                Choices(names, name, { it }) { name = it }
                Choices(party.titles, title, { t -> jobTitleRes(t)?.let { ctx.getString(it) } ?: t }) { title = it }
            }
            SignBox("$keeperRole · ${tablet.keeper?.name ?: ""}", mine)
            if (withBoss) SignBox(stringResource(R.string.sign_certified_by), boss) {
                Field(stringResource(R.string.sign_name), bossName, { bossName = it.take(60) })
                Choices(CERTIFIER_TITLES, bossTitle, { t -> jobTitleRes(t)?.let { ctx.getString(it) } ?: t }) { bossTitle = it }
            }
        })
    }
}

@Composable
private fun SignBox(label: String, state: SignatureState, extra: @Composable ColumnScope.() -> Unit = {}) {
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (!state.isEmpty) Text(stringResource(R.string.sign_clear), fontSize = 17.sp, color = AF.Green, fontWeight = FontWeight.Medium,
                modifier = Modifier.clip(Rounded).clickable(role = Role.Button) { state.clear() }.padding(horizontal = Gap.m, vertical = Gap.m))
        }
        Column(verticalArrangement = Arrangement.spacedBy(Gap.s), content = extra)
        Spacer(Modifier.height(Gap.s))
        SignaturePad(state, Modifier.fillMaxWidth().height(if (LocalFit.current.compact) 150.dp else 180.dp))
    }
}

/** Tap-to-pick pills, so names and job titles need little typing. [show] gives the words on the pill. */
@Composable
private fun Choices(values: List<String>, selected: String, show: (String) -> String, onPick: (String) -> Unit) {
    if (values.isEmpty()) return
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Gap.s)) {
        for (v in values) {
            val on = v.equals(selected.trim(), ignoreCase = true)
            Box(Modifier.heightIn(min = 48.dp).clip(Pill).background(if (on) AF.Green else AF.Mint).clickable(role = Role.Button) { onPick(v) }
                .padding(horizontal = 18.dp), contentAlignment = Alignment.Center) {
                Text(show(v), fontSize = 17.sp, color = if (on) AF.Card else AF.Green, fontWeight = FontWeight.Medium)
            }
        }
    }
}

/** Who signed a saved slip. Pictures show for slips signed on this tablet. */
@Composable
fun SignedBy(tablet: Tablet, m: Movement) {
    val ctx = LocalContext.current
    val first = stringResource(when {
        m.kind == "purchase" || m.kind == "transfer" || m.purchaseId != null -> R.string.signed_carried_by
        m.kind == "receipt" -> R.string.signed_delivered_by
        m.destType == "site" -> R.string.signed_collected_by
        else -> R.string.signed_requested_by
    })
    val show = { t: String -> jobTitleRes(t)?.let { ctx.getString(it) } ?: t }
    val rows = listOfNotNull(
        Triple("requested", first, listOf(m.requestedByName, show(m.requestedByTitle)).filter { it.isNotBlank() }.joinToString(" · ")),
        Triple("issued", stringResource(when (m.kind) {
            "receipt" -> R.string.signed_received_by; "purchase" -> R.string.signed_bought_by
            "transfer" -> R.string.signed_sent_by; else -> R.string.signed_issued_by
        }), "${m.recordedByName ?: ""} · ${stringResource(R.string.who_storekeeper)}"),
        if (m.certifiedByName.isNotBlank() || m.signed("certified"))
            Triple("certified", stringResource(R.string.sign_certified_by),
                listOf(m.certifiedByName, show(m.certifiedByTitle)).filter { it.isNotBlank() }.joinToString(" · ")) else null,
    )
    Card(Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.signed_title), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = AF.Ink)
        for ((role, label, who) in rows) {
            val picture = remember(m.id, role) {
                tablet.signatureFile(m.id, role).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }
            }
            Row(Modifier.fillMaxWidth().padding(top = Gap.s), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(label, fontSize = 15.sp, color = AF.Muted)
                    Text(who.ifBlank { "–" }, fontSize = 16.sp, color = AF.Ink)
                }
                when {
                    picture != null -> Image(picture.asImageBitmap(), contentDescription = label, contentScale = ContentScale.Fit,
                        modifier = Modifier.width(160.dp).height(54.dp).clip(Rounded).background(AF.Card))
                    m.signed(role) -> Text(stringResource(R.string.signed_yes), fontSize = 15.sp, color = AF.Green)
                    else -> Text(stringResource(R.string.signed_no), fontSize = 15.sp, color = AF.WarnInk)
                }
            }
        }
    }
}
