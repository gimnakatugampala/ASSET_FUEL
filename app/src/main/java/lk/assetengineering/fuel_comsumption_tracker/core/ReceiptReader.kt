package lk.assetengineering.fuel_comsumption_tracker.core

import java.util.Locale

/** What the camera could read from a fuel station receipt or a delivery note. Any part may be missing. */
data class ReceiptRead(
    val litresMl: Long? = null,
    val amountCents: Long? = null,
    val number: String = "",
    val date: String = "",
    val plate: String = "",
    val text: String = "",
) {
    val found: Boolean get() = litresMl != null || amountCents != null || number.isNotEmpty()
}

/**
 * Picks the useful values out of the text that text recognition returns for a receipt.
 * Station receipts differ, so this looks for labels ("Litres", "Total", "Receipt No") first,
 * then for numbers followed by a unit. The storekeeper always checks the values before saving.
 */
object ReceiptReader {
    private val NUMBER = "([0-9][0-9,]*(?:[.][0-9]{1,3})?)"
    private val LITRE_LABEL = Regex("""\b(?:LITRES?|LITERS?|LTRS?|VOLUME|QTY|QUANTITY|VOL)\b[^0-9\n]{0,12}$NUMBER""")
    private val LITRE_UNIT = Regex("""$NUMBER\s*(?:L|LT|LTR|LTRS|LITRES?|LITERS?)\b""")
    private val AMOUNT_LABEL = Regex("""\b(?:TOTAL|NET\s*AMOUNT|AMOUNT|AMT|SALE|VALUE)\b[^0-9\n]{0,14}$NUMBER""")
    private val RUPEES = Regex("""\b(?:RS|LKR)\.?\s*$NUMBER""")
    private val NUMBER_LABEL = Regex("""\b(?:RECEIPT|RCPT|BILL|INVOICE|INV|TXN|TRANSACTION|TRANS|SLIP|DELIVERY\s*NOTE|D/?N|DOC)\b\s*(?:NO|NUMBER|#)?\s*[.:#-]*\s*([A-Z]{0,4}[-/]?[0-9][0-9/-]{2,15})""")
    private val DATE = Regex("""\b([0-3]?[0-9])[/.-]([01]?[0-9])[/.-]((?:20)?[0-9]{2})\b""")
    private val ISO_DATE = Regex("""\b(20[0-9]{2})[/.-]([01]?[0-9])[/.-]([0-3]?[0-9])\b""")
    private val TIME = Regex("""\b([0-2]?[0-9]):([0-5][0-9])\b""")
    private val PLATE = Regex("""\b([A-Z]{2,3})\s*-?\s*([0-9]{4})\b""")
    private val OLD_PLATE = Regex("""\b([0-9]{2,3})\s*-\s*([0-9]{4})\b""")
    private val PROVINCES = setOf("WP", "CP", "SP", "NP", "EP", "NW", "NC", "UP", "SG")

    fun read(raw: String): ReceiptRead {
        val text = raw.uppercase(Locale.ROOT).replace(' ', ' ')
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        return ReceiptRead(litres(lines), amount(lines), number(lines), date(text), plate(lines), raw.trim())
    }

    private fun toMl(value: String): Long? = value.replace(",", "").toBigDecimalOrNull()
        ?.movePointRight(3)?.setScale(0, java.math.RoundingMode.HALF_UP)?.toLong()?.takeIf { it in 1L..50_000_000L }

    private fun toCents(value: String): Long? = value.replace(",", "").toBigDecimalOrNull()
        ?.movePointRight(2)?.setScale(0, java.math.RoundingMode.HALF_UP)?.toLong()?.takeIf { it in 1L..10_000_000_000L }

    private fun litres(lines: List<String>): Long? {
        for (line in lines) {
            if (line.contains("PRICE") || line.contains("RATE") || line.contains("/L")) continue
            LITRE_LABEL.find(line)?.let { m -> toMl(m.groupValues[1])?.let { return it } }
        }
        for (line in lines) {
            if (line.contains("PRICE") || line.contains("RATE") || line.contains("/L")) continue
            LITRE_UNIT.find(line)?.let { m -> toMl(m.groupValues[1])?.let { return it } }
        }
        return null
    }

    private fun amount(lines: List<String>): Long? {
        // "Total" wins over other amounts; the last total on the receipt is usually the one paid.
        lines.filter { it.contains("TOTAL") }.mapNotNull { line ->
            AMOUNT_LABEL.find(line)?.let { toCents(it.groupValues[1]) } ?: RUPEES.find(line)?.let { toCents(it.groupValues[1]) }
        }.lastOrNull()?.let { return it }
        for (line in lines) {
            if (line.contains("PRICE") || line.contains("RATE") || line.contains("/L")) continue
            AMOUNT_LABEL.find(line)?.let { m -> toCents(m.groupValues[1])?.let { return it } }
        }
        for (line in lines) {
            if (line.contains("PRICE") || line.contains("RATE") || line.contains("/L")) continue
            RUPEES.find(line)?.let { m -> toCents(m.groupValues[1])?.let { return it } }
        }
        return null
    }

    private fun number(lines: List<String>): String {
        for (line in lines) {
            val m = NUMBER_LABEL.find(line) ?: continue
            val value = m.groupValues[1].trim('-', '/')
            if (!DATE.matches(value) && value.count { it.isDigit() } >= 3) return value
        }
        return ""
    }

    private fun date(text: String): String {
        val time = TIME.find(text)?.let { " %02d:%s".format(Locale.ROOT, it.groupValues[1].toInt(), it.groupValues[2]) } ?: ""
        DATE.find(text)?.let { m ->
            val (d, mo, y) = m.destructured
            if (d.toInt() in 1..31 && mo.toInt() in 1..12) {
                val year = if (y.length == 2) "20$y" else y
                return "%02d/%02d/%s".format(Locale.ROOT, d.toInt(), mo.toInt(), year) + time
            }
        }
        ISO_DATE.find(text)?.let { m ->
            val (y, mo, d) = m.destructured
            if (d.toInt() in 1..31 && mo.toInt() in 1..12) return "%02d/%02d/%s".format(Locale.ROOT, d.toInt(), mo.toInt(), y) + time
        }
        return ""
    }

    private fun plate(lines: List<String>): String {
        val ordered = lines.filter { it.contains("VEH") || it.contains("PLATE") || it.contains("REG") } + lines
        for (line in ordered) {
            PLATE.findAll(line).forEach { m ->
                val letters = m.groupValues[1]
                if (letters !in PROVINCES && letters !in setOf("INV", "TXN", "REF", "NO", "RS", "LKR", "TEL", "VAT", "TIN", "QTY")) {
                    return "$letters-${m.groupValues[2]}"
                }
            }
            if (line.contains("VEH") || line.contains("PLATE")) OLD_PLATE.find(line)?.let { return "${it.groupValues[1]}-${it.groupValues[2]}" }
        }
        return ""
    }
}

/** A 64-bit "difference hash" of a photo: the same paper photographed twice gives nearly the same value. */
object Fingerprint {
    /** [gray] is 9 x 8 brightness values, row by row. Returns 16 hex characters. */
    fun of(gray: IntArray): String {
        require(gray.size == 72) { "Expected 9 x 8 values" }
        var bits = 0L
        for (y in 0 until 8) for (x in 0 until 8) {
            bits = bits shl 1
            if (gray[y * 9 + x] > gray[y * 9 + x + 1]) bits = bits or 1L
        }
        return java.lang.Long.toHexString(bits).padStart(16, '0')
    }

    fun distance(a: String, b: String): Int {
        val x = a.toULongOrNull(16) ?: return 64
        val y = b.toULongOrNull(16) ?: return 64
        return java.lang.Long.bitCount((x xor y).toLong())
    }

    /** Same limit as the server: 6 of 64 bits. */
    fun same(a: String, b: String): Boolean = a.isNotEmpty() && b.isNotEmpty() && distance(a, b) <= 6
}
