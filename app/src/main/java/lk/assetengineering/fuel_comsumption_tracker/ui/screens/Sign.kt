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
    // A machine is brought by its operator, so that title is picked first.
    val firstTitle = remember(assetId) {
        if ("Operator" in party.titles && assetId?.let { tablet.db.assetById(it) }?.isMachine == true) "Operator" else party.titles.first()
    }
    var name by rememberSaveable { mutableStateOf("") }
    var title by rememberSaveable { mutableStateOf(firstTitle) }
    var withBoss by rememberSaveable { mutableStateOf(false) }
    var bossName by rememberSaveable { mutableStateOf("") }
    var bossTitle by rememberSaveable { mutableStateOf(CERTIFIER_TITLES.first()) }
    var saving by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf("") }
    val names = remember(assetId) { tablet.db.recentSignerNames(assetId) }
    val shownTitle = { t: String -> jobTitleRes(t)?.let { ctx.getString(it) } ?: t }
    val who = if (title == party.titles.first()) stringResource(party.short) else shownTitle(title)

    val save = {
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

    val signed = !other.isEmpty && !mine.isEmpty && (!withBoss || !boss.isEmpty)
    Screen(stringResource(R.string.sign_title), onBack = { nav.back() }, onHome = { nav.home() }, context = context, footer = {
        GoldWithNote(stringResource(R.string.sign_save_print), enabled = !saving && signed, icon = "print", onClick = save, needed = when {
            other.isEmpty -> who
            mine.isEmpty -> stringResource(R.string.who_storekeeper)
            !signed -> stringResource(R.string.who_supervisor)
            else -> null
        })
    }) {
        val first: @Composable (Modifier) -> Unit = { m ->
            SignBox(who, other, m) {
                Field(stringResource(R.string.sign_name), name, { name = it.take(60) })
                Choices(names, name, { it }) { name = it }
                Choices(party.titles, title, shownTitle) { title = it }
            }
        }
        val second: @Composable (Modifier) -> Unit = { m ->
            SignBox(listOfNotNull(stringResource(R.string.who_storekeeper), tablet.keeper?.name).joinToString(" · "), mine, m)
        }
        val third: @Composable () -> Unit = {
            if (withBoss) SignBox(stringResource(R.string.who_supervisor), boss) {
                Field(stringResource(R.string.sign_name), bossName, { bossName = it.take(60) })
                Choices(CERTIFIER_TITLES, bossTitle, shownTitle) { bossTitle = it }
            }
        }
        if (LocalFit.current.let { it.wide && !it.compact }) Panes(leftWeight = 1f, rightWeight = 1.7f, left = {
            Card(Modifier.fillMaxWidth()) {
                Text(heading, fontSize = 22.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold, color = AF.Ink)
                Text(Fuel.litresWithUnit(litresMl), fontSize = 60.sp, fontWeight = FontWeight.SemiBold, color = AF.Green)
                for (line in details) Text(line, fontSize = 17.sp, lineHeight = 24.sp, color = AF.Muted)
            }
            SwitchRow(stringResource(R.string.sign_supervisor_too), withBoss) { withBoss = it }
            if (problem.isNotEmpty()) Banner(problem, Tone.Bad)
        }, right = {
            first(Modifier); second(Modifier); third()
        }) else ScrollBody(maxWidth = 1200.dp) {
            // Portrait, or an 8-inch tablet held sideways: what is signed for in one line, so the boxes fit under it.
            if (problem.isNotEmpty()) Banner(problem, Tone.Bad)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(Fuel.litresWithUnit(litresMl), fontSize = 44.sp, fontWeight = FontWeight.SemiBold, color = AF.Green)
                Column(Modifier.weight(1f).padding(start = Gap.l)) {
                    Text(heading, fontSize = 22.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold, color = AF.Ink)
                    if (details.isNotEmpty()) Text(details.joinToString(" · "), fontSize = 16.sp, lineHeight = 22.sp, color = AF.Muted)
                }
            }
            if (LocalFit.current.wide) Row(horizontalArrangement = Arrangement.spacedBy(Gap.m)) {
                first(Modifier.weight(1f)); second(Modifier.weight(1f))
            } else { first(Modifier); second(Modifier) }
            third()
            SwitchRow(stringResource(R.string.sign_supervisor_too), withBoss) { withBoss = it }
        }
    }
}

/** One box to sign in. [extra] (name and job title) opens with "Add name". */
@Composable
private fun SignBox(label: String, state: SignatureState, modifier: Modifier = Modifier, extra: (@Composable ColumnScope.() -> Unit)? = null) {
    var open by rememberSaveable { mutableStateOf(false) }
    Card(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontSize = 20.sp, lineHeight = 27.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (extra != null && !open) BoxLink(stringResource(R.string.sign_add_name)) { open = true }
            if (!state.isEmpty) BoxLink(stringResource(R.string.sign_clear)) { state.clear() }
        }
        if (extra != null && open) Column(verticalArrangement = Arrangement.spacedBy(Gap.s), content = extra)
        SignaturePad(state, Modifier.fillMaxWidth().height(if (LocalFit.current.compact) 150.dp else 180.dp))
    }
}

@Composable
private fun BoxLink(text: String, onClick: () -> Unit) = Box(
    Modifier.heightIn(min = 48.dp).clip(Rounded).clickable(role = Role.Button, onClick = onClick).padding(horizontal = Gap.m),
    contentAlignment = Alignment.Center,
) { Text(text, fontSize = 18.sp, color = AF.Green, fontWeight = FontWeight.SemiBold) }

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
