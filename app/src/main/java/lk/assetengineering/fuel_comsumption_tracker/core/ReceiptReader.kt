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
 * then for numbers under a column heading, then for numbers followed by a unit.
 * The storekeeper always checks the values before saving.
 */
object ReceiptReader {
    private val NUMBER = "([0-9][0-9,]*(?:[.][0-9]{1,3})?)"
    // Text recognition often sees a space in a number: "11, 320.00" or "40. 00". A line number, "1. 50 L", stays as it is.
    private val SPACE_AT_COMMA = Regex("""(?<![0-9])([0-9]{1,3})\s?,\s?(?=[0-9]{3}(?![0-9]))""")
    private val SPACE_AT_POINT = Regex("""([0-9]{2})(?:\s[.]\s?|[.]\s)(?=[0-9]{2}(?![0-9.]))""")
    private val LITRE_LABEL = Regex("""\b(?:LITRES?|LITERS?|LTRS?|VOLUME|QTY|QUANTITY|VOL)\b[^0-9\n]{0,12}$NUMBER""")
    private val LITRE_UNIT = Regex("""$NUMBER\s*(?:L|LT|LTR|LTRS|LITRES?|LITERS?)\b""")
    private val AMOUNT_LABEL = Regex("""\b(?:TOTAL|NET\s*AMOUNT|AMOUNT|AMT|SALE|VALUE)\b[^0-9\n]{0,14}$NUMBER""")
    private val RUPEES = Regex("""\b(?:RS|LKR)\.?\s*$NUMBER""")
    private val NUMBER_LABEL = Regex("""\b(?:RECEIPT|RCPT|BILL|INVOICE|INV|TXN|TRANSACTION|TRANS|SLIP|DELIVERY\s*NOTE|D/?N|DOC)\b\s*(?:NO|NUMBER|#)?\s*[.:#-]*\s*([A-Z]{0,4}[-/]?[0-9][0-9/-]{2,15})""")
    private val TOTAL_LITRES = Regex("""\bTOTAL\s*(?:LITRES?|LITERS?|LTRS?|VOLUME|QTY|QUANTITY|VOL)\b""")
    private val NUMBER_ONLY_LABEL = Regex("""^(?:RECEIPT|RCPT|BILL|INVOICE|INV|TXN|TRANSACTION|SLIP|DELIVERY\s*NOTE|D/?N)\s*(?:NO|NUMBER|#)[\s.:#-]*$""")
    private val NUMBER_ALONE = Regex("""^([A-Z]{0,4}[-/]?[0-9][0-9/-]{2,15})$""")
    private val HEADING = Regex("""\b(LITRES?|LITERS?|LTRS?|VOLUME|QTY|QUANTITY|VOL)\b|\b((?:UNIT\s*)?PRICE|(?:UNIT\s*)?RATE)\b|\b(TOTAL|AMOUNT|AMT|VALUE)\b""")
    private val ITEM_HEADING = Regex("""\b(?:DESCRIPTION|ITEM|PRODUCT|GRADE|FUEL)\b""")
    private val COLUMN_VALUE = Regex("""(?<![A-Z0-9.,/:-])$NUMBER(?=\s|LTRS?\b|L\b|$)""")
    private val VALUE_ALONE = Regex("""^(?:RS\.?|LKR)?\s*$NUMBER\s*(?:L|LT|LTRS?|LITRES?|LITERS?)?$""")
    private val DATE = Regex("""\b([0-3]?[0-9])[/.-]([01]?[0-9])[/.-]((?:20)?[0-9]{2})\b""")
    private val ISO_DATE = Regex("""\b(20[0-9]{2})[/.-]([01]?[0-9])[/.-]([0-3]?[0-9])\b""")
    private val TIME = Regex("""\b([0-2]?[0-9]):([0-5][0-9])\b""")
    private val PLATE = Regex("""\b([A-Z]{2,3})\s*-?\s*([0-9]{4})\b""")
    private val OLD_PLATE = Regex("""\b([0-9]{2,3})\s*-\s*([0-9]{4})\b""")
    private val PROVINCES = setOf("WP", "CP", "SP", "NP", "EP", "NW", "NC", "UP", "SG")
    private val NOT_PLATES = setOf("INV", "TXN", "REF", "NO", "RS", "LKR", "TEL", "VAT", "TIN", "QTY",
        "AMT", "VOL", "LTR", "LT", "NET", "LAD", "LSD", "BAL", "TAX", "PAY")

    /**
     * [rows] is the text put back in rows by position ([ReceiptLayout]); [raw] is the text in the order the recogniser
     * returned it. The rows are trusted first. The raw order only fills what they miss, and only with values that carry
     * their own label or unit, because a lone "Rs 283.00" from a column of values may be the price of one litre.
     */
    fun read(raw: String, rows: String = raw): ReceiptRead {
        val lines = lines(rows)
        val first = ReceiptRead(litres(lines), amount(lines), number(lines), date(rows.uppercase(Locale.ROOT)), plate(lines), rows.trim())
        if (rows == raw) return first
        val other = lines(raw)
        return first.copy(
            litresMl = first.litresMl ?: litres(other, columns = false),
            amountCents = first.amountCents ?: amount(other, columns = false),
            number = first.number.ifEmpty { number(other, columns = false) },
            date = first.date.ifEmpty { date(raw.uppercase(Locale.ROOT)) },
            plate = first.plate.ifEmpty { plate(other) },
        )
    }

    private fun lines(text: String): List<String> =
        text.uppercase(Locale.ROOT).replace('\u00A0', ' ').lines()
            .map { it.replace(SPACE_AT_COMMA, "$1,").replace(SPACE_AT_POINT, "$1.") }.map { it.trim() }.filter { line -> line.any { it.isLetterOrDigit() } }

    private enum class Column { Litres, Price, Amount }

    /** Values written under their headings, such as "Qty  Rate  Amount" with "40.00  283.00  11,320.00" on the next row. */
    private fun underHeading(lines: List<String>, wanted: Column): String? {
        for ((heading, below) in lines.zipWithNext()) {
            if (heading.any { it.isDigit() }) continue
            val columns = HEADING.findAll(heading).map { m ->
                when { m.groupValues[1].isNotEmpty() -> Column.Litres; m.groupValues[2].isNotEmpty() -> Column.Price; else -> Column.Amount }
            }.toList().let { all -> all.filterIndexed { i, c -> i == 0 || c != all[i - 1] } }
            if (wanted !in columns || columns.toSet().size != columns.size) continue
            if (columns.size == 1 && !ITEM_HEADING.containsMatchIn(heading)) {
                VALUE_ALONE.find(below)?.let { return it.groupValues[1] }
                continue
            }
            val values = COLUMN_VALUE.findAll(below).map { it.groupValues[1] }.toList()
            if (values.size < columns.size) continue
            // More numbers than headings (a line number, a product code): the last ones count, if they multiply out.
            val row = columns.zip(values.takeLast(columns.size)).toMap()
            val whole = columns.size == 3
            if (whole && !multiplies(row) || !whole && values.size != columns.size) continue
            return row[wanted]
        }
        return null
    }

    /** Litres x price is the amount, within one percent. */
    private fun multiplies(row: Map<Column, String>): Boolean {
        val (litres, price, amount) = listOf(Column.Litres, Column.Price, Column.Amount)
            .map { row[it]?.replace(",", "")?.toDoubleOrNull() ?: return false }
        return amount > 0 && kotlin.math.abs(litres * price - amount) <= amount / 100
    }

    private fun toMl(value: String): Long? = value.replace(",", "").toBigDecimalOrNull()
        ?.movePointRight(3)?.setScale(0, java.math.RoundingMode.HALF_UP)?.toLong()?.takeIf { it in 1L..50_000_000L }

    private fun toCents(value: String): Long? = value.replace(",", "").toBigDecimalOrNull()
        ?.movePointRight(2)?.setScale(0, java.math.RoundingMode.HALF_UP)?.toLong()?.takeIf { it in 1L..10_000_000_000L }

    private fun litres(lines: List<String>, columns: Boolean = true): Long? {
        for (line in lines) {
            if (line.contains("PRICE") || line.contains("RATE") || line.contains("/L")) continue
            LITRE_LABEL.find(line)?.let { m -> toMl(m.groupValues[1])?.let { return it } }
        }
        if (columns) underHeading(lines, Column.Litres)?.let { v -> toMl(v)?.let { return it } }
        for (line in lines) {
            if (line.contains("PRICE") || line.contains("RATE") || line.contains("/L")) continue
            LITRE_UNIT.find(line)?.let { m -> toMl(m.groupValues[1])?.let { return it } }
        }
        return null
    }

    private fun amount(lines: List<String>, columns: Boolean = true): Long? {
        // "Total" wins over other amounts; the last total on the receipt is usually the one paid.
        lines.filter { it.contains("TOTAL") && !TOTAL_LITRES.containsMatchIn(it) }.mapNotNull { line ->
            AMOUNT_LABEL.find(line)?.let { toCents(it.groupValues[1]) } ?: RUPEES.find(line)?.let { toCents(it.groupValues[1]) }
        }.lastOrNull()?.let { return it }
        for (line in lines) {
            if (line.contains("PRICE") || line.contains("RATE") || line.contains("/L") || TOTAL_LITRES.containsMatchIn(line)) continue
            AMOUNT_LABEL.find(line)?.let { m -> toCents(m.groupValues[1])?.let { return it } }
        }
        if (!columns) return null
        underHeading(lines, Column.Amount)?.let { v -> toCents(v)?.let { return it } }
        for (line in lines) {
            if (line.contains("PRICE") || line.contains("RATE") || line.contains("/L")) continue
            RUPEES.find(line)?.let { m -> toCents(m.groupValues[1])?.let { return it } }
        }
        return null
    }

    private fun number(lines: List<String>, columns: Boolean = true): String {
        for ((i, line) in lines.withIndex()) {
            val below = lines.getOrNull(i + 1)
            if (columns && below != null && NUMBER_ONLY_LABEL.matches(line) && NUMBER_ALONE.matches(below) && !DATE.matches(below)) return below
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
                if (letters !in PROVINCES && letters !in NOT_PLATES) {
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
