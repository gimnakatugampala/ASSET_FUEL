package lk.assetengineering.fuel_comsumption_tracker.core

import java.io.ByteArrayOutputStream

/** Builds ESC/POS bytes for 58 mm (32 columns) or 80 mm (48 columns) thermal printers. */
class EscPos(private val columns: Int = 48) {
    private val out = ByteArrayOutputStream()

    init {
        out.write(byteArrayOf(0x1B, 0x40)) // reset
    }

    private fun ascii(text: String): ByteArray =
        text.map { if (it.code in 32..126) it else '?' }.joinToString("").toByteArray(Charsets.US_ASCII)

    fun center(on: Boolean) = apply { out.write(byteArrayOf(0x1B, 0x61, (if (on) 1 else 0).toByte())) }
    fun bold(on: Boolean) = apply { out.write(byteArrayOf(0x1B, 0x45, (if (on) 1 else 0).toByte())) }

    /** Double width and height. Halves the usable columns. */
    fun big(on: Boolean) = apply { out.write(byteArrayOf(0x1D, 0x21, (if (on) 0x11 else 0x00).toByte())) }

    fun line(text: String = "") = apply {
        out.write(ascii(text))
        out.write(0x0A)
    }

    /** "Label ........ value" across the full width. */
    fun pair(label: String, value: String) = apply {
        val room = columns - label.length - 1
        if (value.length <= room) {
            line(label + " " + value.padStart(room))
        } else {
            line(label)
            value.chunked(columns).forEach { line(it.padStart(columns)) }
        }
    }

    fun rule() = line("-".repeat(columns))

    /** Text in fixed-width columns, e.g. the Item / Unit / Qty row. Widths are in characters. */
    fun row(cells: List<String>, widths: List<Int>) = line(cells.zip(widths).joinToString("") { (text, width) ->
        text.take(width - 1).padEnd(width)
    }.trimEnd())

    /**
     * A black-and-white picture (GS v 0). [bits] holds one bit per dot, 1 = black, rows of
     * (width + 7) / 8 bytes. Sent in bands so printers with small buffers keep up.
     */
    fun raster(width: Int, height: Int, bits: ByteArray) = apply {
        val rowBytes = (width + 7) / 8
        require(bits.size >= rowBytes * height) { "Not enough picture data" }
        var y = 0
        while (y < height) {
            val band = minOf(128, height - y)
            out.write(byteArrayOf(0x1D, 0x76, 0x30, 0x00, (rowBytes and 0xFF).toByte(), (rowBytes shr 8).toByte(),
                (band and 0xFF).toByte(), (band shr 8).toByte()))
            out.write(bits, y * rowBytes, band * rowBytes)
            y += band
        }
    }

    fun feed(lines: Int) = apply { repeat(lines) { out.write(0x0A) } }

    fun cut() = apply { out.write(byteArrayOf(0x1D, 0x56, 0x42, 0x00)) }

    fun bytes(): ByteArray = out.toByteArray()
}
