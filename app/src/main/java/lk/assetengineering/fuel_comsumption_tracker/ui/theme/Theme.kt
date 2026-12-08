package lk.assetengineering.fuel_comsumption_tracker.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Colours from the Figma file "Asset Fuel – App Screens". */
object AF {
    val Green = Color(0xFF0F6B55)
    val GreenDark = Color(0xFF0B3D31)
    val Ink = Color(0xFF1B2A24)
    val Muted = Color(0xFF6B716C)
    val Line = Color(0xFFE4DED2)
    val Cream = Color(0xFFF3F0E8)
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
