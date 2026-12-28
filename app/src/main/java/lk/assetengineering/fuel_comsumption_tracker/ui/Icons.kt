package lk.assetengineering.fuel_comsumption_tracker.ui

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Line icons drawn from the same 24 x 24 paths as the admin web app. */
object Icons {
    private val cache = HashMap<String, ImageVector>()
    private val paths = mapOf(
        "back" to "M15 5l-7 7 7 7",
        "home" to "M3 11l9-8 9 8M5 9.5V21h5v-6h4v6h5V9.5",
        "chev" to "M9 5l7 7-7 7",
        "give" to "M7 17L17 7M9 7h8v8",
        "add" to "M12 5v14M5 12h14",
        "truck" to "M3 6h11v10H3zM14 9h4l3 4v3h-7M7 19a2 2 0 1 0 0-4 2 2 0 0 0 0 4zM17 19a2 2 0 1 0 0-4 2 2 0 0 0 0 4z",
        "machine" to "M4 17h9a2 2 0 0 1 0 4H4a2 2 0 0 1 0-4zM4 17v-6h5l2 3v3M9 11l3-7 7 4-1 5M15 13h6l-1.5 4h-3z",
        "site" to "M4 21V8l8-5 8 5v13M9 21v-6h6v6",
        "qr" to "M3 3h7v7H3zM14 3h7v7h-7zM3 14h7v7H3zM14 14h3v3h-3zM18 18h3v3h-3z",
        "receipt" to "M6 3h12v18l-3-2-3 2-3-2-3 2zM9 8h6M9 12h6",
        "station" to "M5 21V4h9v17M3 21h13M8 8h3M14 8l4 3v7a1.5 1.5 0 0 0 3 0v-6",
        "stock" to "M6 3h12v18H6zM9 8h6M9 12h6M9 16h3",
        "check" to "M5 12l5 5 9-10",
        "warn" to "M12 3l10 18H2zM12 10v5M12 18v.5",
        "print" to "M7 9V3h10v6M7 17H4v-7h16v7h-3M7 14h10v7H7z",
        "camera" to "M4 7h4l2-3h4l2 3h4v13H4zM12 17a4 4 0 1 0 0-8 4 4 0 0 0 0 8z",
        "user" to "M12 12a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM4 21a8 8 0 0 1 16 0",
        "cloud" to "M7 18h10a4 4 0 0 0 0-8 6 6 0 0 0-11.5 1.5A3.5 3.5 0 0 0 7 18z",
        "settings" to "M12 9a3 3 0 1 0 0 6 3 3 0 0 0 0-6zM12 2v3M12 19v3M2 12h3M19 12h3M4.9 4.9l2.1 2.1M17 17l2.1 2.1M4.9 19.1 7 17M17 7l2.1-2.1",
        "fuel" to "M4 21V5a2 2 0 0 1 2-2h7a2 2 0 0 1 2 2v16M2 21h15M7 9h5M15 11h2a2 2 0 0 1 2 2v4a1.5 1.5 0 0 0 3 0V8l-3-3",
        "search" to "M11 18a7 7 0 1 0 0-14 7 7 0 0 0 0 14zM16 16l5 5",
        "fix" to "M4 20h4L19 9l-4-4L4 16zM13 7l4 4",
        "del" to "M9 5h11v14H9l-6-7zM12 9l5 6M17 9l-5 6",
        "receive" to "M12 3v11M7 9.5l5 5 5-5M4 15v5h16v-5",
        "barrel" to "M6 4h12v16H6zM5 4h14M5 20h14M6 9.5h12M6 14.5h12",
        "dip" to "M9 2h6v20H9zM9 7h3M9 11h3M9 15h3",
        "list" to "M9 6h12M9 12h12M9 18h12M4 6h.5M4 12h.5M4 18h.5",
        "more" to "M7 4a3 3 0 1 0 0 6 3 3 0 0 0 0-6zM17 4a3 3 0 1 0 0 6 3 3 0 0 0 0-6zM7 14a3 3 0 1 0 0 6 3 3 0 0 0 0-6zM17 14a3 3 0 1 0 0 6 3 3 0 0 0 0-6z",
        "meter" to "M4 18a9 9 0 1 1 16 0M12 15l4-5",
        "send" to "M4 12h15M13 6l6 6-6 6",
        "logout" to "M10 4H5v16h5M14 8l4 4-4 4M18 12H9",
    )

    fun get(name: String): ImageVector = cache.getOrPut(name) {
        ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .addPath(
                pathData = addPathNodes(paths[name] ?: paths.getValue("fuel")),
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ).build()
    }
}

@Composable
fun AfIcon(name: String, tint: Color, size: Dp = 24.dp, modifier: Modifier = Modifier, description: String? = null) {
    Icon(imageVector = Icons.get(name), contentDescription = description, tint = tint, modifier = modifier.size(size))
}
