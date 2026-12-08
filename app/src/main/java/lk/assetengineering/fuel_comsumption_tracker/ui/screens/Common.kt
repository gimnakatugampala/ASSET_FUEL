package lk.assetengineering.fuel_comsumption_tracker.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Text
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import lk.assetengineering.fuel_comsumption_tracker.ui.theme.AF

/** The usual tablet layout: a wide left part and a right part of the same height. */
@Composable
fun TwoColumns(
    leftWeight: Float = 1f,
    rightWeight: Float = 1f,
    left: @Composable ColumnScope.() -> Unit,
    right: @Composable ColumnScope.() -> Unit,
) {
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        Column(Modifier.weight(leftWeight).fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp), content = left)
        Column(Modifier.weight(rightWeight).fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp), content = right)
    }
}

@Composable
fun Heading(text: String) = Text(text, fontSize = 24.sp, fontWeight = FontWeight.SemiBold, color = AF.Ink)

@Composable
fun Hint(text: String) = Text(text, fontSize = 16.sp, color = AF.Muted)

