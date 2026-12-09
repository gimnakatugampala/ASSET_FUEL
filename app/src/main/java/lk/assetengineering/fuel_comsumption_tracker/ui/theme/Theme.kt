package lk.assetengineering.fuel_comsumption_tracker.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** Colours from the Figma file "Asset Fuel – App Screens". */
object AF {
    val Green = Color(0xFF0F6E56)
    val GreenDark = Color(0xFF0A4537)
    val GreenDeep = Color(0xFF08362B)
    val Ink = Color(0xFF1B2A24)
    val Muted = Color(0xFF65706A)
    val Line = Color(0xFFE2DCCF)
    val Cream = Color(0xFFF3F0E8)
    val CreamDeep = Color(0xFFEAE5D9)
    val Card = Color.White
    val Gold = Color(0xFFF0A030)
    val GoldInk = Color(0xFF3B2604)
    val Mint = Color(0xFFDFF3EA)
    val Peach = Color(0xFFFBE7D3)
    val PeachInk = Color(0xFF8A4B14)
    val Warn = Color(0xFFFBF1E1)
    val WarnInk = Color(0xFF8A5A12)
    val Red = Color(0xFFFDE5E2)
    val RedInk = Color(0xFFA3261B)
}

/** One spacing scale for every screen, so gaps look the same everywhere. */
object Gap {
    val xs = 4.dp
    val s = 8.dp
    val m = 12.dp
    val l = 16.dp
    val xl = 24.dp
    val xxl = 32.dp
}

@Composable
fun AssetFuelTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = AF.Green, onPrimary = Color.White, secondary = AF.Gold, onSecondary = AF.GoldInk,
            background = AF.Cream, onBackground = AF.Ink, surface = AF.Card, onSurface = AF.Ink, error = AF.RedInk,
        ),
        content = content,
    )
}
