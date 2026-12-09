package lk.assetengineering.fuel_comsumption_tracker.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import lk.assetengineering.fuel_comsumption_tracker.data.Asset
import lk.assetengineering.fuel_comsumption_tracker.ui.theme.AF

val Rounded = RoundedCornerShape(12.dp)

/** Every tablet screen: green bar with Back on the left, the job and Home on the right. */
@Composable
fun Screen(
    title: String,
    onBack: (() -> Unit)? = null,
    onHome: (() -> Unit)? = null,
    context: String = "",
    icon: String = "fuel",
    right: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize().background(AF.Cream)) {
        Row(
            Modifier.fillMaxWidth().background(AF.Green).heightIn(min = 64.dp).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) {
                Box(Modifier.size(48.dp).clip(Rounded).clickable(onClick = onBack), contentAlignment = Alignment.Center) {
                    AfIcon("back", Color.White)
                }
            } else {
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { AfIcon(icon, Color.White) }
            }
            Text(title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f).padding(start = 6.dp),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (context.isNotEmpty()) Text(context, color = Color.White.copy(alpha = 0.8f), fontSize = 15.sp, modifier = Modifier.padding(end = 12.dp))
            right?.invoke(this)
            if (onHome != null) {
                Row(
                    Modifier.clip(Rounded).border(1.dp, Color.White.copy(alpha = 0.6f), Rounded).clickable(onClick = onHome)
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AfIcon("home", Color.White, 20.dp)
                    Text("Home", color = Color.White, fontSize = 16.sp, modifier = Modifier.padding(start = 6.dp))
                }
            }
        }
        Column(Modifier.fillMaxSize().padding(20.dp), content = content)
    }
}

@Composable
fun Card(modifier: Modifier = Modifier, color: Color = AF.Card, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    var m = modifier.clip(Rounded).background(color).border(1.dp, if (color == AF.Card) AF.Line else color, Rounded)
    if (onClick != null) m = m.clickable(onClick = onClick)
    Column(m.padding(16.dp), content = content)
}

@Composable
fun GoldButton(text: String, enabled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.fillMaxWidth().heightIn(min = 60.dp).clip(Rounded)
            .background(if (enabled) AF.Gold else AF.Gold.copy(alpha = 0.45f))
            .clickable(enabled = enabled, onClick = onClick).padding(12.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = AF.GoldInk, textAlign = TextAlign.Center) }
}

@Composable
fun PlainButton(text: String, enabled: Boolean = true, modifier: Modifier = Modifier, color: Color = AF.Ink, onClick: () -> Unit) {
    Box(
        modifier.fillMaxWidth().heightIn(min = 56.dp).clip(Rounded).background(AF.Card).border(1.dp, AF.Line, Rounded)
            .clickable(enabled = enabled, onClick = onClick).padding(12.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, fontSize = 18.sp, color = if (enabled) color else AF.Muted, textAlign = TextAlign.Center) }
}

@Composable
fun Badge(text: String, background: Color, ink: Color) {
    Text(text, fontSize = 14.sp, color = ink, modifier = Modifier.clip(RoundedCornerShape(20.dp)).background(background)
        .padding(horizontal = 12.dp, vertical = 4.dp))
}

@Composable
fun OwnershipBadge(rented: Boolean) =
    if (rented) Badge("Rented", AF.Peach, AF.PeachInk) else Badge("Company", AF.Mint, AF.Green)

/** One tappable line in a list: icon, title, smaller line, and something on the right. */
@Composable
fun ListRow(icon: String, title: String, sub: String = "", selected: Boolean = false, onClick: (() -> Unit)? = null,
            modifier: Modifier = Modifier, right: (@Composable () -> Unit)? = null) {
    var m = modifier.fillMaxWidth().heightIn(min = 72.dp).clip(Rounded)
        .background(if (selected) AF.Mint else AF.Card).border(if (selected) 2.dp else 1.dp, if (selected) AF.Green else AF.Line, Rounded)
    if (onClick != null) m = m.clickable(onClick = onClick)
    Row(m.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        AfIcon(icon, AF.Ink, 28.dp)
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(title, fontSize = 20.sp, fontWeight = FontWeight.Medium, color = AF.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sub.isNotEmpty()) Text(sub, fontSize = 15.sp, color = AF.Muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (right != null) right() else if (onClick != null) AfIcon("chev", AF.Muted, 22.dp)
    }
}

@Composable
fun AssetRow(asset: Asset, sub: String = "", selected: Boolean = false, onClick: (() -> Unit)? = null) =
    ListRow(if (asset.isMachine) "machine" else "truck", asset.plate,
        sub.ifEmpty { listOf(if (asset.isMachine) "Machine" else "Vehicle", asset.assetType, asset.rentalSupplier).filter { it.isNotBlank() }.joinToString(" · ") },
        selected, onClick) { OwnershipBadge(asset.isRented) }

@Composable
fun Stat(label: String, value: String, modifier: Modifier = Modifier, valueColor: Color = AF.Ink) {
    Card(modifier) {
        Text(label, fontSize = 15.sp, color = AF.Muted)
        Text(value, fontSize = 40.sp, fontWeight = FontWeight.SemiBold, color = valueColor, maxLines = 1)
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
    Row(modifier.fillMaxWidth().clip(Rounded).background(bg).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        AfIcon(icon, ink, 22.dp)
        Text(text, color = ink, fontSize = 17.sp, modifier = Modifier.padding(start = 10.dp))
    }
}

/** Big number pad. Keys: digits, "." (when allowed) and "<" to delete. */
@Composable
fun Keypad(onKey: (String) -> Unit, decimal: Boolean = true, modifier: Modifier = Modifier, keyHeight: Dp = 64.dp) {
    val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf(if (decimal) "." else "", "0", "<"))
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (row in rows) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (key in row) {
                    if (key.isEmpty()) {
                        Spacer(Modifier.weight(1f).height(keyHeight))
                    } else {
                        Box(
                            Modifier.weight(1f).height(keyHeight).clip(Rounded).background(AF.Card).border(1.dp, AF.Line, Rounded)
                                .clickable { onKey(key) },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (key == "<") AfIcon("del", AF.Ink, 30.dp) else Text(key, fontSize = 30.sp, color = AF.Ink)
                        }
                    }
                }
            }
        }
    }
}

/** The dark panel that shows the litres being typed. */
@Composable
fun LitresPanel(text: String, unit: String = "litres", modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 120.dp).clip(Rounded).background(AF.GreenDark).padding(horizontal = 24.dp),
        horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text.ifEmpty { "0" }, fontSize = 72.sp, fontWeight = FontWeight.SemiBold, color = if (text.isEmpty()) Color.White.copy(alpha = 0.35f) else Color.White)
        Text(unit, fontSize = 22.sp, color = Color.White.copy(alpha = 0.8f), modifier = Modifier.padding(start = 10.dp, top = 28.dp))
    }
}

/** Quick litre buttons (20, 40, 60...), set by the admin. */
@Composable
fun QuickLitres(values: List<Int>, onPick: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        for (v in values) {
            Box(Modifier.weight(1f).height(48.dp).clip(Rounded).background(AF.Mint).clickable { onPick(v) }, contentAlignment = Alignment.Center) {
                Text("$v", fontSize = 18.sp, color = AF.Green, fontWeight = FontWeight.Medium)
            }
        }
    }
}

@Composable
fun Field(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, numeric: Boolean = false,
          placeholder: String = "") {
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true, modifier = modifier.fillMaxWidth(),
        placeholder = { if (placeholder.isNotEmpty()) Text(placeholder) },
        keyboardOptions = KeyboardOptions(keyboardType = if (numeric) KeyboardType.Decimal else KeyboardType.Text),
        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = AF.Card, unfocusedContainerColor = AF.Card,
            focusedBorderColor = AF.Green, unfocusedBorderColor = AF.Line),
        textStyle = androidx.compose.ui.text.TextStyle(fontSize = 20.sp),
    )
}

@Composable
fun SlipPreview(title: String, lines: List<Pair<String, String>>, litres: String, modifier: Modifier = Modifier) {
    Card(modifier) {
        Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = AF.Ink)
        Spacer(Modifier.height(8.dp))
        for ((label, value) in lines) {
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                Text(label, fontSize = 15.sp, color = AF.Muted, modifier = Modifier.width(140.dp))
                Text(value, fontSize = 15.sp, color = AF.Ink, modifier = Modifier.weight(1f), textAlign = TextAlign.End)
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Litres", fontSize = 16.sp, color = AF.Muted, modifier = Modifier.weight(1f))
            Text(litres, fontSize = 40.sp, color = AF.Green, fontWeight = FontWeight.SemiBold)
        }
    }
}
