package lk.assetengineering.fuel_comsumption_tracker.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import lk.assetengineering.fuel_comsumption_tracker.R
import lk.assetengineering.fuel_comsumption_tracker.data.Asset
import lk.assetengineering.fuel_comsumption_tracker.ui.theme.AF
import lk.assetengineering.fuel_comsumption_tracker.ui.theme.Gap

val Rounded = RoundedCornerShape(14.dp)
val Pill = RoundedCornerShape(50)

/**
 * How much room a screen has. [wide]: landscape with room for two panes side by side.
 * [compact]: short screen, so keys and panels shrink a little. An 8-inch Galaxy Tab A in landscape is 601 dp high with
 * the system bars, a 10.1-inch one 800 dp. [key]: height of a number key, so the whole pad and what follows it fit.
 */
data class Fit(val wide: Boolean, val compact: Boolean, val key: Dp = 90.dp)

val LocalFit = staticCompositionLocalOf { Fit(wide = true, compact = false) }

/** A soft fade at the bottom of anything that can scroll further, so people see there is more below. */
fun Modifier.moreBelow(canScroll: () -> Boolean): Modifier = drawWithContent {
    drawContent()
    if (canScroll()) {
        val h = 36.dp.toPx().coerceAtMost(size.height)
        drawRect(
            Brush.verticalGradient(listOf(AF.Cream.copy(alpha = 0f), AF.Cream), startY = size.height - h, endY = size.height),
            topLeft = Offset(0f, size.height - h), size = Size(size.width, h),
        )
    }
}

private fun Modifier.scrolling(state: ScrollState) = moreBelow { state.canScrollForward }.verticalScroll(state)

/**
 * Every tablet screen: green bar with Back on the left, the title and what the job is, and Home on the right.
 * [footer] holds the screen's main button in a bar that never scrolls away. There is no Cancel: Back goes one step
 * back and Home leaves the job, the same on every screen.
 */
@Composable
fun Screen(
    title: String,
    onBack: (() -> Unit)? = null,
    onHome: (() -> Unit)? = null,
    context: String = "",
    icon: String = "fuel",
    actions: (@Composable RowScope.() -> Unit)? = null,
    footer: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize().background(AF.Cream)) {
        val wide = maxWidth >= 720.dp && maxWidth > maxHeight
        val compact = maxHeight < 680.dp
        // An 8-inch tablet held upright is 962 dp high, a 10.1-inch one 1280 dp.
        val fit = Fit(wide, compact, key = if (compact) 60.dp else if (wide) 90.dp else if (maxHeight < 1050.dp) 76.dp else 96.dp)
        CompositionLocalProvider(LocalFit provides fit) {
            // The app draws edge to edge (Android 15+), so the header and footer pad themselves
            // clear of the status bar, the navigation bar and the keyboard.
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).imePadding()) {
                Header(title, onBack, onHome, context, icon, actions)
                val side = if (fit.wide) Gap.xl else Gap.l
                Box(Modifier.weight(1f).fillMaxWidth().padding(start = side, end = side, top = if (fit.compact) Gap.m else Gap.l)) {
                    content()
                }
                if (footer != null) {
                    Box(Modifier.fillMaxWidth().background(AF.Card).drawWithContent {
                        drawContent()
                        drawRect(AF.Line, size = Size(size.width, 1.dp.toPx()))
                    }.navigationBarsPadding().padding(horizontal = side, vertical = Gap.m), contentAlignment = Alignment.CenterEnd) {
                        Row(
                            Modifier.then(if (fit.wide) Modifier.widthIn(max = 760.dp) else Modifier).fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(Gap.m), verticalAlignment = Alignment.CenterVertically,
                            content = footer,
                        )
                    }
                } else {
                    Spacer(Modifier.navigationBarsPadding().height(Gap.l))
                }
            }
        }
    }
}

@Composable
private fun Header(title: String, onBack: (() -> Unit)?, onHome: (() -> Unit)?, context: String, icon: String,
                   actions: (@Composable RowScope.() -> Unit)?) {
    Row(
        Modifier.fillMaxWidth().background(AF.Green).statusBarsPadding().heightIn(min = 72.dp).padding(horizontal = Gap.m, vertical = Gap.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            HeaderButton("back", stringResource(R.string.back), onBack)
        } else {
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { AfIcon(icon, Color.White, 26.dp) }
        }
        Column(Modifier.weight(1f).padding(start = Gap.s, end = Gap.s)) {
            Text(title, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (context.isNotEmpty()) Text(context, color = Color.White.copy(alpha = 0.85f), fontSize = 16.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Gap.s), verticalAlignment = Alignment.CenterVertically) {
            actions?.invoke(this)
            if (onHome != null) HeaderPill("home", stringResource(R.string.home), onHome)
        }
    }
}

/** An outlined pill with an icon and a word, for the green bar (Home, Sign out). */
@Composable
fun HeaderPill(icon: String, text: String, onClick: () -> Unit) {
    Row(
        Modifier.heightIn(min = 48.dp).clip(Pill).border(1.dp, Color.White.copy(alpha = 0.55f), Pill)
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = Gap.l),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AfIcon(icon, Color.White, 22.dp)
        Text(text, color = Color.White, fontSize = 17.sp, maxLines = 1, modifier = Modifier.padding(start = Gap.s))
    }
}

/** A round 48 dp button for the green bar (settings, sign out, back). */
@Composable
fun HeaderButton(icon: String, label: String, onClick: () -> Unit) {
    Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center) { AfIcon(icon, Color.White, 26.dp, description = label) }
}

/** English / සිංහල, for the green bar. Each name is written in its own script so anyone can find theirs. */
@Composable
fun LanguageSwitch(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    Row(modifier.clip(Pill).border(1.dp, Color.White.copy(alpha = 0.55f), Pill).padding(3.dp)) {
        for ((code, name) in listOf(Lang.SI to "සිංහල", Lang.EN to "English")) {
            val on = Lang.code == code
            Box(
                Modifier.heightIn(min = 42.dp).clip(Pill).background(if (on) Color.White else Color.Transparent)
                    .clickable(role = Role.Tab) { Lang.set(context, code) }.padding(horizontal = Gap.l),
                contentAlignment = Alignment.Center,
            ) { Text(name, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = if (on) AF.Green else Color.White) }
        }
    }
}

/**
 * Two panes side by side in landscape, each scrolling on its own; one scrolling column in portrait
 * (left pane first). Nothing is ever cut off.
 */
@Composable
fun Panes(
    leftWeight: Float = 1f,
    rightWeight: Float = 1f,
    left: @Composable ColumnScope.() -> Unit,
    right: @Composable ColumnScope.() -> Unit,
) {
    if (LocalFit.current.wide) {
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(Gap.xl)) {
            Column(Modifier.weight(leftWeight).fillMaxHeight().scrolling(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Gap.m)) { left(); Spacer(Modifier.height(Gap.s)) }
            Column(Modifier.weight(rightWeight).fillMaxHeight().scrolling(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Gap.m)) { right(); Spacer(Modifier.height(Gap.s)) }
        }
    } else {
        Column(Modifier.fillMaxSize().scrolling(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Gap.m)) {
            left(); right(); Spacer(Modifier.height(Gap.s))
        }
    }
}

/**
 * Screens with a number pad. Landscape: [top] and [rest] on the left, [keypad] on the right.
 * Portrait: [top], then the pad, then [rest], so the pad sits right under the litres.
 */
@Composable
fun KeypadPanes(
    leftWeight: Float = 1.3f,
    rightWeight: Float = 1f,
    top: @Composable ColumnScope.() -> Unit,
    keypad: @Composable ColumnScope.() -> Unit,
    rest: @Composable ColumnScope.() -> Unit = {},
) {
    if (LocalFit.current.wide) {
        Panes(leftWeight, rightWeight, left = { top(); rest() }, right = keypad)
    } else {
        Column(Modifier.fillMaxSize().scrolling(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Gap.m)) {
            top(); keypad(); rest(); Spacer(Modifier.height(Gap.s))
        }
    }
}

/** One centred column that scrolls, for screens with a single thing to decide. */
@Composable
fun ScrollBody(maxWidth: Dp = 640.dp, content: @Composable ColumnScope.() -> Unit) {
    val state = rememberScrollState()
    Box(Modifier.fillMaxSize().scrolling(state), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = maxWidth).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Gap.m)) {
            content(); Spacer(Modifier.height(Gap.s))
        }
    }
}

/**
 * A screen with a long list: in landscape the [left] pane sits beside the [header] and the list;
 * in portrait everything is one scrolling list.
 */
@Composable
fun ListPanes(
    leftWeight: Float = 0.8f,
    rightWeight: Float = 1.6f,
    left: @Composable ColumnScope.() -> Unit,
    header: @Composable ColumnScope.() -> Unit,
    list: LazyListScope.() -> Unit,
) {
    val listState = rememberLazyListState()
    if (LocalFit.current.wide) {
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(Gap.xl)) {
            Column(Modifier.weight(leftWeight).fillMaxHeight().scrolling(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Gap.m)) { left(); Spacer(Modifier.height(Gap.s)) }
            Column(Modifier.weight(rightWeight).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(Gap.m)) {
                header()
                LazyColumn(Modifier.weight(1f).fillMaxWidth().moreBelow { listState.canScrollForward }, listState,
                    verticalArrangement = Arrangement.spacedBy(Gap.s)) { list(); item { Spacer(Modifier.height(Gap.s)) } }
            }
        }
    } else {
        LazyColumn(Modifier.fillMaxSize().moreBelow { listState.canScrollForward }, listState, verticalArrangement = Arrangement.spacedBy(Gap.s)) {
            item { Column(Modifier.padding(bottom = Gap.s), verticalArrangement = Arrangement.spacedBy(Gap.m)) { left() } }
            item { Column(Modifier.padding(bottom = Gap.xs), verticalArrangement = Arrangement.spacedBy(Gap.m)) { header() } }
            list()
            item { Spacer(Modifier.height(Gap.s)) }
        }
    }
}

/** A whole screen that is one list, with an optional block above it. */
@Composable
fun ListBody(header: (@Composable ColumnScope.() -> Unit)? = null, list: LazyListScope.() -> Unit) {
    val listState = rememberLazyListState()
    LazyColumn(Modifier.fillMaxSize().moreBelow { listState.canScrollForward }, listState, verticalArrangement = Arrangement.spacedBy(Gap.s)) {
        if (header != null) item { Column(Modifier.padding(bottom = Gap.s), verticalArrangement = Arrangement.spacedBy(Gap.m)) { header() } }
        list()
        item { Spacer(Modifier.height(Gap.s)) }
    }
}

@Composable
fun Card(modifier: Modifier = Modifier, color: Color = AF.Card, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    var m = modifier.clip(Rounded).background(color).border(1.dp, if (color == AF.Card) AF.Line else color, Rounded)
    if (onClick != null) m = m.clickable(role = Role.Button, onClick = onClick)
    Column(m.padding(Gap.l), verticalArrangement = Arrangement.spacedBy(Gap.xs), content = content)
}

/** The one main action of a screen: gold, big, dark text. */
@Composable
fun GoldButton(text: String, enabled: Boolean = true, modifier: Modifier = Modifier, icon: String? = null, onClick: () -> Unit) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 64.dp).clip(Rounded)
            .background(if (enabled) AF.Gold else AF.CreamDeep)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = Gap.l, vertical = Gap.m),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) AfIcon(icon, if (enabled) AF.GoldInk else AF.Muted, 24.dp, Modifier.padding(end = Gap.s))
        Text(text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = if (enabled) AF.GoldInk else AF.Muted, textAlign = TextAlign.Center)
    }
}

/** Something to know before saving, shown beside the gold button. */
data class Note(val text: String, val tone: Tone = Tone.Warn)

/**
 * The gold button with words beside it: while it is grey, the next thing it waits for ([needed]); after that, a warning about
 * what was typed ([note]). Warnings about the litres belong here and never above the number pad: a line that appears there
 * moves the keys, and the next tap types another number. Three lines are no higher than the button, so the bar keeps its height.
 */
@Composable
fun RowScope.GoldWithNote(text: String, enabled: Boolean, needed: String?, note: Note? = null, icon: String? = null, onClick: () -> Unit) {
    val shown = if (enabled) note else needed?.let { Note(stringResource(R.string.still_needed, it)) }
    if (shown != null) {
        val ink = when (shown.tone) { Tone.Ok -> AF.Green; Tone.Warn -> AF.WarnInk; Tone.Bad -> AF.RedInk }
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            if (enabled) AfIcon(if (shown.tone == Tone.Ok) "check" else "warn", ink, 26.dp, Modifier.padding(end = Gap.s))
            Text(shown.text, fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium, color = ink, maxLines = 3,
                overflow = TextOverflow.Ellipsis)
        }
    }
    GoldButton(text, enabled, Modifier.weight(1f), icon, onClick)
}

/** A secondary action: white with a thin border. */
@Composable
fun PlainButton(text: String, enabled: Boolean = true, modifier: Modifier = Modifier, color: Color = AF.Ink, icon: String? = null,
                onClick: () -> Unit) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 56.dp).clip(Rounded).background(AF.Card).border(1.dp, AF.Line, Rounded)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = Gap.l, vertical = Gap.m),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        val ink = if (enabled) color else AF.Muted
        if (icon != null) AfIcon(icon, ink, 22.dp, Modifier.padding(end = Gap.s))
        Text(text, fontSize = 18.sp, fontWeight = FontWeight.Medium, color = ink, textAlign = TextAlign.Center)
    }
}

/** Two to four side-by-side choices where one is picked (tabs, paper size). */
@Composable
fun Segmented(options: List<Pair<String, String>>, selected: String, modifier: Modifier = Modifier, onPick: (String) -> Unit) {
    Row(modifier.fillMaxWidth().clip(Rounded).background(AF.CreamDeep).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for ((id, label) in options) {
            val on = id == selected
            Box(
                Modifier.weight(1f).heightIn(min = 52.dp).clip(RoundedCornerShape(11.dp)).background(if (on) AF.Green else Color.Transparent)
                    .clickable(role = Role.Tab) { onPick(id) }.padding(horizontal = Gap.s, vertical = Gap.xs),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, fontSize = 17.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (on) Color.White else AF.Ink, textAlign = TextAlign.Center, maxLines = 2)
            }
        }
    }
}

@Composable
fun Badge(text: String, background: Color, ink: Color) {
    Text(text, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = ink, maxLines = 1,
        modifier = Modifier.clip(Pill).background(background).padding(horizontal = Gap.m, vertical = 5.dp))
}

@Composable
fun OwnershipBadge(rented: Boolean) =
    if (rented) Badge(stringResource(R.string.rented), AF.Peach, AF.PeachInk) else Badge(stringResource(R.string.company), AF.Mint, AF.Green)

/** One tappable line in a list: icon, title, smaller line, and something on the right. */
@Composable
fun ListRow(icon: String, title: String, sub: String = "", selected: Boolean = false, onClick: (() -> Unit)? = null,
            modifier: Modifier = Modifier, right: (@Composable () -> Unit)? = null) {
    val compact = LocalFit.current.compact
    var m = modifier.fillMaxWidth().heightIn(min = if (compact) 60.dp else 76.dp).clip(Rounded)
        .background(if (selected) AF.Mint else AF.Card).border(if (selected) 2.dp else 1.dp, if (selected) AF.Green else AF.Line, Rounded)
    if (onClick != null) m = m.clickable(role = Role.Button, onClick = onClick)
    Row(m.padding(horizontal = Gap.l, vertical = if (compact) Gap.s else Gap.m), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(44.dp).clip(CircleShape).background(if (selected) AF.Card else AF.Mint), contentAlignment = Alignment.Center) {
            AfIcon(if (selected) "check" else icon, AF.Green, 24.dp)
        }
        Column(Modifier.weight(1f).padding(start = Gap.m, end = Gap.s)) {
            Text(title, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = AF.Ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (sub.isNotEmpty()) Text(sub, fontSize = 15.sp, color = AF.Muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (right != null) right() else if (onClick != null) AfIcon("chev", AF.Muted, 22.dp)
    }
}

/** A vehicle or machine in a list. Only rented ones carry a badge, so the list stays quiet. */
@Composable
fun AssetRow(asset: Asset, onClick: (() -> Unit)? = null) =
    ListRow(if (asset.isMachine) "machine" else "truck", asset.plate, assetLine(asset), onClick = onClick,
        right = if (asset.isRented) ({ OwnershipBadge(true) }) else null)

/** "Vehicle · Tipper". */
@Composable
fun assetLine(asset: Asset): String = listOf(assetKindName(asset.isMachine), asset.assetType).filter { it.isNotBlank() }.joinToString(" · ")

/** One big choice: a picture, a word or two, and at most one short line. Used wherever the question is "which of these?". */
@Composable
fun BigChoice(icon: String, title: String, modifier: Modifier = Modifier, sub: String = "", color: Color = AF.Card, ink: Color = AF.Green,
              onClick: () -> Unit) {
    val compact = LocalFit.current.compact
    val quiet = color == AF.Card
    BoxWithConstraints(
        modifier.clip(Rounded).background(color).border(1.dp, if (quiet) AF.Line else color, Rounded)
            .clickable(role = Role.Button, onClick = onClick).padding(Gap.m),
        contentAlignment = Alignment.Center,
    ) {
        // Little height left (a small tablet with messages showing): picture beside the words, so nothing is cut off.
        val low = maxHeight < 170.dp
        val circle = if (low) 56.dp else if (compact) 64.dp else 88.dp
        val picture: @Composable () -> Unit = {
            Box(Modifier.size(circle).clip(CircleShape).background(if (quiet) AF.Mint else ink.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center) { AfIcon(icon, ink, circle * 0.56f) }
        }
        val words: @Composable (Modifier) -> Unit = { m ->
            Text(title, fontSize = if (compact) 26.sp else 32.sp, lineHeight = if (compact) 34.sp else 42.sp, fontWeight = FontWeight.SemiBold,
                color = if (quiet) AF.Ink else ink, textAlign = if (low) TextAlign.Start else TextAlign.Center, modifier = m)
        }
        if (low) Row(verticalAlignment = Alignment.CenterVertically) { picture(); words(Modifier.padding(start = Gap.m)) }
        else Column(horizontalAlignment = Alignment.CenterHorizontally) {
            picture(); words(Modifier.padding(top = Gap.m))
            if (sub.isNotEmpty()) Text(sub, fontSize = 18.sp, lineHeight = 25.sp, color = if (quiet) AF.Muted else ink.copy(alpha = 0.9f),
                textAlign = TextAlign.Center, modifier = Modifier.padding(top = Gap.xs))
        }
    }
}

/**
 * Things most slips do not need (km reading, a name, a note). They stay behind one button that says what they are,
 * so the screen shows only what must be filled in.
 */
@Composable
fun Extra(label: String, startOpen: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    var open by rememberSaveable { mutableStateOf(startOpen) }
    if (open) Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Gap.m), content = content)
    else PlainButton(label, icon = "add") { open = true }
}

@Composable
fun assetKindName(machine: Boolean) = stringResource(if (machine) R.string.kind_machine else R.string.kind_vehicle)

@Composable
fun Stat(label: String, value: String, modifier: Modifier = Modifier, valueColor: Color = AF.Ink) {
    Card(modifier) {
        Text(label, fontSize = 15.sp, color = AF.Muted, maxLines = 2)
        Text(value, fontSize = if (LocalFit.current.compact) 32.sp else 38.sp, fontWeight = FontWeight.SemiBold, color = valueColor, maxLines = 1)
    }
}

enum class Tone { Ok, Warn, Bad }

@Composable
fun Banner(text: String, tone: Tone = Tone.Ok, modifier: Modifier = Modifier) {
    val (bg, ink, icon) = when (tone) {
        Tone.Ok -> Triple(AF.Mint, AF.Green, "check")
        Tone.Warn -> Triple(AF.Warn, AF.WarnInk, "warn")
        Tone.Bad -> Triple(AF.Red, AF.RedInk, "warn")
    }
    Row(modifier.fillMaxWidth().clip(Rounded).background(bg).padding(horizontal = Gap.l, vertical = Gap.m),
        verticalAlignment = Alignment.CenterVertically) {
        AfIcon(icon, ink, 24.dp)
        Text(text, color = ink, fontSize = 17.sp, lineHeight = 24.sp, modifier = Modifier.padding(start = Gap.m))
    }
}

/** Big number pad. Keys: digits, "." (when allowed) and "<" to delete. */
@Composable
fun Keypad(onKey: (String) -> Unit, decimal: Boolean = true, modifier: Modifier = Modifier, keyHeight: Dp? = null) {
    val fit = LocalFit.current
    val height = keyHeight ?: fit.key
    val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf(if (decimal) "." else "", "0", "<"))
    val delete = stringResource(R.string.key_delete)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Gap.s)) {
        for (row in rows) {
            Row(horizontalArrangement = Arrangement.spacedBy(Gap.s)) {
                for (key in row) {
                    if (key.isEmpty()) {
                        Spacer(Modifier.weight(1f).height(height))
                    } else {
                        Box(
                            Modifier.weight(1f).height(height).clip(Rounded).background(AF.Card).border(1.dp, AF.Line, Rounded)
                                .clickable(role = Role.Button, onClickLabel = if (key == "<") delete else key) { onKey(key) },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (key == "<") AfIcon("del", AF.Ink, 30.dp, description = delete)
                            else Text(key, fontSize = 34.sp, fontWeight = FontWeight.Medium, color = AF.Ink)
                        }
                    }
                }
            }
        }
    }
}

/** The dark panel that shows the litres being typed. [label] says which litres, where the screen title does not. */
@Composable
fun LitresPanel(text: String, unit: String = stringResource(R.string.litres_unit_long), modifier: Modifier = Modifier, label: String = "") {
    val compact = LocalFit.current.compact
    // With a label the panel stands above the number pad, so on a short screen it is lower and the whole pad still fits.
    val low = compact && label.isNotEmpty()
    Row(
        modifier.fillMaxWidth().heightIn(min = if (low) 72.dp else if (compact) 92.dp else if (LocalFit.current.key < 90.dp) 100.dp else 116.dp).clip(Rounded).background(AF.GreenDeep).padding(horizontal = Gap.xl),
        horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.Bottom,
    ) {
        if (label.isNotEmpty()) Text(label, fontSize = 18.sp, lineHeight = 25.sp, color = Color.White, maxLines = 2,
            modifier = Modifier.weight(1f).align(Alignment.CenterVertically).padding(end = Gap.m))
        Text(text.ifEmpty { "0" }, fontSize = if (low) 44.sp else if (compact) 58.sp else 70.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
            color = if (text.isEmpty()) Color.White.copy(alpha = 0.35f) else Color.White,
            modifier = Modifier.padding(bottom = if (compact) 6.dp else 10.dp))
        Text(unit, fontSize = 20.sp, color = Color.White.copy(alpha = 0.8f), modifier = Modifier.padding(start = Gap.m, bottom = if (low) 14.dp else if (compact) 18.dp else 24.dp))
    }
}

/** Quick litre buttons (20, 40, 60...), set by the admin. */
@Composable
fun QuickLitres(values: List<Int>, onPick: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(Gap.s), modifier = Modifier.fillMaxWidth()) {
        for (v in values) {
            Box(Modifier.weight(1f).height(if (LocalFit.current.compact) 52.dp else 64.dp).clip(Rounded).background(AF.Mint).clickable(role = Role.Button) { onPick(v) },
                contentAlignment = Alignment.Center) {
                Text("$v L", fontSize = 20.sp, color = AF.Green, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
fun Field(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, numeric: Boolean = false,
          placeholder: String = "") {
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }, singleLine = true,
        modifier = modifier.fillMaxWidth().heightIn(min = 64.dp),
        placeholder = { if (placeholder.isNotEmpty()) Text(placeholder, color = AF.Muted) },
        keyboardOptions = KeyboardOptions(keyboardType = if (numeric) KeyboardType.Decimal else KeyboardType.Text),
        shape = Rounded,
        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = AF.Card, unfocusedContainerColor = AF.Card,
            focusedBorderColor = AF.Green, unfocusedBorderColor = AF.Line, focusedLabelColor = AF.Green),
        textStyle = TextStyle(fontSize = 20.sp, color = AF.Ink),
    )
}

/** Section title inside a pane: "Which station?". */
@Composable
fun SectionTitle(text: String) = Text(text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = AF.Ink,
    modifier = Modifier.padding(top = Gap.xs))

/** The big question at the top of a pane. */
@Composable
fun Heading(text: String) = Text(text, fontSize = 26.sp, lineHeight = 34.sp, fontWeight = FontWeight.SemiBold, color = AF.Ink)

/** Help text: grey, one or two short lines. */
@Composable
fun Hint(text: String) = Text(text, fontSize = 16.sp, lineHeight = 23.sp, color = AF.Muted)

/** A switch line, like "Supervisor signs too". The whole line is the touch target. */
@Composable
fun SwitchRow(text: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).clip(Rounded).background(AF.Card).border(1.dp, AF.Line, Rounded)
        .clickable(role = Role.Switch) { onChange(!checked) }.padding(horizontal = Gap.l, vertical = Gap.s),
        verticalAlignment = Alignment.CenterVertically) {
        Text(text, fontSize = 18.sp, color = AF.Ink, modifier = Modifier.weight(1f).padding(end = Gap.m))
        androidx.compose.material3.Switch(checked = checked, onCheckedChange = onChange)
    }
}

/** The slip as it prints. Printed slips are in English, so this preview is too. */
@Composable
fun SlipPreview(title: String, lines: List<Pair<String, String>>, litres: String, modifier: Modifier = Modifier) {
    Card(modifier) {
        Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = AF.Ink)
        Spacer(Modifier.height(Gap.xs))
        for ((label, value) in lines) {
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                Text(label, fontSize = 15.sp, color = AF.Muted, modifier = Modifier.weight(0.4f))
                Text(value, fontSize = 15.sp, color = AF.Ink, modifier = Modifier.weight(0.6f), textAlign = TextAlign.End)
            }
        }
        Box(Modifier.fillMaxWidth().padding(top = Gap.s).height(1.dp).background(AF.Line))
        Row(Modifier.fillMaxWidth().padding(top = Gap.s), verticalAlignment = Alignment.CenterVertically) {
            Text("Litres", fontSize = 16.sp, color = AF.Muted, modifier = Modifier.weight(1f))
            Text(litres, fontSize = 38.sp, color = AF.Green, fontWeight = FontWeight.SemiBold)
        }
    }
}
