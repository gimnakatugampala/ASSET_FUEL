package lk.assetengineering.fuel_comsumption_tracker.core

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** A piece of text found on a photo: where its middle is, its size along and across the writing, and its tilt in radians. */
data class TextPiece(val text: String, val x: Double, val y: Double, val width: Double, val height: Double, val angle: Double = 0.0)

/**
 * Puts the pieces of a receipt back into the rows a person sees. Text recognition returns a receipt with labels on the
 * left and values on the right as two separate blocks: all the labels first, then all the values. Reading by position
 * brings "Qty" and "40.00 L" together again, also when the photo was taken a little crooked.
 */
object ReceiptLayout {
    private class Placed(val piece: TextPiece, val along: Double, val down: Double) {
        val start get() = along - piece.width / 2
        val end get() = along + piece.width / 2

        /** Empty space between two pieces along the row; below zero when one is above the other. */
        fun gapTo(o: Placed) = max(start, o.start) - min(end, o.end)
    }

    fun rows(pieces: List<TextPiece>): String {
        val used = pieces.filter { it.text.isNotBlank() && it.height > 0 }
        if (used.isEmpty()) return ""
        // The tilt of the whole receipt; long lines count most because a short number's own tilt is not exact.
        val c = used.sumOf { cos(it.angle) * it.width }
        val s = used.sumOf { sin(it.angle) * it.width }
        val length = hypot(c, s).takeIf { it > 0 } ?: return used.joinToString("\n") { it.text.trim() }
        val placed = used.map { p ->
            Placed(p, (p.x * c + p.y * s) / length, (p.y * c - p.x * s) / length)
        }.sortedBy { it.down }

        val rows = mutableListOf<MutableList<Placed>>()
        for (p in placed) {
            val row = rows.map { it to offRow(p, it) }.filter { it.second != null }.minByOrNull { it.second!! }?.first
            if (row != null) row.add(p) else rows.add(mutableListOf(p))
        }
        return rows.sortedBy { row -> row.sumOf { it.down } / row.size }
            .joinToString("\n") { row -> row.sortedBy { it.along }.joinToString(" ") { it.piece.text.trim() } }
    }

    /** How far [p] is above or below the piece next to it in [row], or null when it is not in that row. */
    private fun offRow(p: Placed, row: List<Placed>): Double? {
        if (row.any { p.gapTo(it) < -0.2 * min(p.piece.width, it.piece.width) }) return null
        val next = row.minByOrNull { p.gapTo(it) } ?: return null
        return abs(p.down - next.down).takeIf { it <= 0.5 * min(p.piece.height, next.piece.height) }
    }
}
