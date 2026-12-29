package lk.assetengineering.fuel_comsumption_tracker.ui

import android.graphics.Bitmap
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import lk.assetengineering.fuel_comsumption_tracker.R
import lk.assetengineering.fuel_comsumption_tracker.ui.theme.AF
import java.io.ByteArrayOutputStream

/** The lines drawn on one signature pad, kept so they can be turned into a PNG when the slip is saved. */
class SignatureState {
    internal val strokes = mutableStateListOf<List<Offset>>()
    internal val current = mutableStateListOf<Offset>()
    internal var size = IntSize.Zero

    val isEmpty: Boolean get() = strokes.isEmpty() && current.isEmpty()

    fun clear() {
        strokes.clear()
        current.clear()
    }

    /** Black lines on white, at most [maxWidth] pixels wide, as PNG. Null when nothing was drawn. */
    fun toPng(maxWidth: Int = 600): ByteArray? {
        val lines = strokes.filter { it.isNotEmpty() }
        if (lines.isEmpty() || size.width <= 0 || size.height <= 0) return null
        val scale = minOf(1f, maxWidth.toFloat() / size.width)
        val width = (size.width * scale).toInt().coerceAtLeast(1)
        val height = (size.height * scale).toInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        canvas.drawColor(android.graphics.Color.WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.BLACK
            style = Paint.Style.STROKE
            strokeWidth = 5f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        for (line in lines) {
            if (line.size == 1) {
                canvas.drawPoint(line[0].x * scale, line[0].y * scale, paint)
                continue
            }
            val path = android.graphics.Path()
            path.moveTo(line[0].x * scale, line[0].y * scale)
            for (point in line.drop(1)) path.lineTo(point.x * scale, point.y * scale)
            canvas.drawPath(path, paint)
        }
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        bitmap.recycle()
        return out.toByteArray()
    }
}

/** A white box to sign in with a finger. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun SignaturePad(state: SignatureState, modifier: Modifier = Modifier, hint: String = stringResource(R.string.sign_here)) {
    Box(
        modifier
            .clip(Rounded)
            .background(Color.White)
            .border(2.dp, AF.Line, Rounded)
            .onSizeChanged { state.size = it }
            .pointerInput(state) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    state.current.clear()
                    state.current.add(down.position)
                    val add = { p: Offset ->
                        val inside = Offset(p.x.coerceIn(0f, size.width.toFloat()), p.y.coerceIn(0f, size.height.toFloat()))
                        if (inside != state.current.lastOrNull()) state.current.add(inside)
                    }
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        // A slow tablet sends several finger positions in one event, and the last one only when the finger
                        // lifts. All of them belong to the line.
                        for (past in change.historical) add(past.position)
                        add(change.position)
                        if (!change.pressed) break
                        if (change.positionChanged()) change.consume()
                    }
                    if (state.current.isNotEmpty()) state.strokes.add(state.current.toList())
                    state.current.clear()
                }
            },
    ) {
        if (state.isEmpty) Text(hint, Modifier.align(Alignment.Center), fontSize = 18.sp, color = AF.Muted)
        Box(Modifier.align(Alignment.BottomCenter).padding(horizontal = 24.dp, vertical = 28.dp).fillMaxWidth().height(1.dp).background(AF.Line))
        Canvas(Modifier.fillMaxSize()) {
            val style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            for (line in state.strokes) drawInk(line, style)
            drawInk(state.current, style)
        }
    }
}

private fun DrawScope.drawInk(points: List<Offset>, style: Stroke) {
    if (points.isEmpty()) return
    if (points.size == 1) {
        drawCircle(Color.Black, style.width / 2, points[0])
        return
    }
    val path = Path()
    path.moveTo(points[0].x, points[0].y)
    for (p in points.drop(1)) path.lineTo(p.x, p.y)
    drawPath(path, Color.Black, style = style)
}
