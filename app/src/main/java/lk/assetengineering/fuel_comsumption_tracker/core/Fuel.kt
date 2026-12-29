package lk.assetengineering.fuel_comsumption_tracker.core

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** Plain rules with no Android parts, so they are covered by fast unit tests. */
object Fuel {
    val ZONE: TimeZone = TimeZone.getTimeZone("Asia/Colombo")

    /** 40000 -> "40", 40500 -> "40.5", 33333 -> "33.333". */
    fun litres(ml: Long): String {
        val sign = if (ml < 0) "-" else ""
        val abs = Math.abs(ml)
        val whole = abs / 1000
        val rest = abs % 1000
        if (rest == 0L) return sign + "%,d".format(Locale.US, whole)
        val decimals = "%03d".format(Locale.US, rest).trimEnd('0')
        return sign + "%,d".format(Locale.US, whole) + "." + decimals
    }

    fun litresWithUnit(ml: Long): String = litres(ml) + " L"

    /**
     * Litres typed above what the delivery's paper says, or null. [expectedMl] is what was bought, sent, ordered or on the
     * note; [readMl] is what the camera read on the note, given only when [expectedMl] did not come from the note.
     */
    fun overNote(typedMl: Long?, expectedMl: Long?, readMl: Long? = null): Long? {
        val paper = listOfNotNull(expectedMl, readMl).filter { it > 0 }.minOrNull() ?: return null
        return typedMl?.minus(paper)?.takeIf { it > 0 }
    }

    /** Text typed on the keypad -> millilitres, or null when it is not a usable amount. */
    fun parseMl(text: String): Long? {
        if (text.isBlank() || text == ".") return null
        val parts = text.split(".")
        if (parts.size > 2) return null
        val whole = parts[0].ifEmpty { "0" }.toLongOrNull() ?: return null
        val fraction = if (parts.size == 2) parts[1].padEnd(3, '0').take(3).toLongOrNull() ?: return null else 0L
        return whole * 1000 + fraction
    }

    /** One keypad press. "<" deletes. At most 5 whole digits and 1 decimal place. */
    fun keypad(current: String, key: String, maxWhole: Int = 5): String {
        if (key == "<") return current.dropLast(1)
        if (key == ".") return if (current.contains(".")) current else (current.ifEmpty { "0" } + ".")
        if (key.length != 1 || !key[0].isDigit()) return current
        val dot = current.indexOf('.')
        if (dot >= 0 && current.length - dot > 1) return current
        if (dot < 0 && current.replace("0", "").isEmpty() && current.isNotEmpty()) return key
        if (dot < 0 && current.length >= maxWhole) return current
        return current + key
    }

    /** The last seal of a batch: first seal "S-50121" and 200 barrels -> "S-50320". Null when the seal has no number. */
    fun lastSeal(first: String, count: Int): String? {
        val m = Regex("^(.*?)(\\d+)$").find(first.trim().uppercase()) ?: return null
        if (count < 1) return null
        val digits = m.groupValues[2]
        val last = digits.toLong() + count - 1
        return m.groupValues[1] + last.toString().padStart(digits.length, '0')
    }

    /** How many seals a range covers, or null when the two ends are not numbered alike. */
    fun sealCount(first: String, last: String): Int? {
        val a = Regex("^(.*?)(\\d+)$").find(first.trim().uppercase()) ?: return null
        val b = Regex("^(.*?)(\\d+)$").find(last.trim().uppercase()) ?: return null
        if (a.groupValues[1] != b.groupValues[1]) return null
        val n = b.groupValues[2].toLong() - a.groupValues[2].toLong() + 1
        return if (n in 1..100_000) n.toInt() else null
    }

    /**
     * Barrels to dip-check on arrival, picked at random from the seal range. The same batch always gets the
     * same picks (seeded by its id), so leaving and opening the screen again cannot be used to choose others.
     */
    fun dipSeals(batchId: String, first: String, last: String, count: Int, picks: Int): List<String> {
        val n = sealCount(first, last) ?: count
        if (n < 1 || picks < 1) return emptyList()
        val numbered = sealCount(first, last) != null
        val random = java.util.Random(batchId.hashCode().toLong())
        val chosen = (0 until n).shuffled(random).take(minOf(picks, n)).sorted()
        return chosen.map { i -> if (numbered) lastSeal(first, i + 1)!! else "Barrel ${i + 1}" }
    }

    fun pinKeypad(current: String, key: String): String = when {
        key == "<" -> current.dropLast(1)
        key.length == 1 && key[0].isDigit() && current.length < 6 -> current + key
        else -> current
    }

    /** GIN-KDW1-A00042: kind prefix, store code, tablet letter, number. */
    fun slipNo(kind: String, storeCode: String, letter: String, number: Long): String {
        val prefix = when (kind) {
            "issue" -> "GIN"
            "receipt" -> "GRN"
            "outside" -> "OUT"
            "purchase" -> "TR"
            "transfer" -> "TRF"
            "count" -> "CNT"
            else -> "ADJ"
        }
        return "%s-%s-%s%05d".format(Locale.US, prefix, storeCode, letter, number)
    }

    /** QR labels hold "AF-V-000123"; older labels may hold "ASSET-FUEL:" before the code. */
    fun qrCode(contents: String?): String? {
        if (contents == null) return null
        var text = contents.trim()
        if (text.startsWith("ASSET-FUEL:", ignoreCase = true)) text = text.substring(11).trim()
        return text.uppercase(Locale.US).ifEmpty { null }
    }

    fun plateKey(plate: String): String = plate.uppercase(Locale.US).filter { it.isLetterOrDigit() }

    fun digitsOnly(text: String): String = text.filter { it.isDigit() }

    /** Checks a PIN against the server's hash "pbkdf2_sha256$iterations$salt$hash" (hex). */
    fun verifyPin(pin: String, stored: String?): Boolean {
        if (stored.isNullOrEmpty()) return false
        val parts = stored.split("$")
        if (parts.size != 4 || parts[0] != "pbkdf2_sha256") return false
        val iterations = parts[1].toIntOrNull() ?: return false
        val salt = hex(parts[2]) ?: return false
        val expected = hex(parts[3]) ?: return false
        val spec = PBEKeySpec(pin.toCharArray(), salt, iterations, expected.size * 8)
        val actual = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return java.security.MessageDigest.isEqual(actual, expected)
    }

    private fun hex(text: String): ByteArray? {
        if (text.length % 2 != 0) return null
        return try {
            ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        } catch (error: NumberFormatException) {
            null
        }
    }

    private fun format(pattern: String, ms: Long): String =
        SimpleDateFormat(pattern, Locale.UK).apply { timeZone = ZONE }.format(Date(ms))

    fun time(ms: Long): String = format("HH:mm", ms)
    fun date(ms: Long): String = format("dd/MM/yyyy", ms)

    /** "12,500.00" from cents; "" when unknown. */
    fun rupees(cents: Long?): String = if (cents == null) "" else "%,.2f".format(Locale.US, cents / 100.0)

    /** Cents from what was typed ("12500", "12,500.50"); null when empty or not a number. */
    fun parseCents(text: String): Long? = text.replace(",", "").trim().toBigDecimalOrNull()
        ?.movePointRight(2)?.setScale(0, java.math.RoundingMode.HALF_UP)?.toLong()?.takeIf { it >= 0 }
    fun dateTime(ms: Long): String = format("dd MMM yyyy, HH:mm", ms)

    /** "10:42" today, "Mon 10:42" this week, "23 Nov 10:42" before that. */
    fun shortWhen(ms: Long, now: Long = System.currentTimeMillis()): String {
        val day = format("yyyyMMdd", ms)
        if (day == format("yyyyMMdd", now)) return time(ms)
        return if (now - ms < 6L * 86_400_000) format("EEE HH:mm", ms) else format("d MMM HH:mm", ms)
    }

    fun newId(): String = java.util.UUID.randomUUID().toString().replace("-", "")

    /** Same calendar day in Sri Lanka time. */
    fun sameDay(a: Long, b: Long): Boolean = format("yyyyMMdd", a) == format("yyyyMMdd", b)

    /** Hour of the day (0 to 23) in Sri Lanka time. */
    fun hourOf(ms: Long): Int = format("H", ms).toInt()

    /**
     * The server address as typed on the setup screen, with http:// or https:// in front.
     * A typed scheme is kept. Without one, an address on the local network (localhost, the
     * emulator's 10.0.2.2, or a private IP such as 192.168.x.x) gets http://, since a server
     * on a PC in the office has no certificate; anything else (a real domain) gets https://.
     */
    fun serverUrl(typed: String): String {
        val clean = typed.trim().trimEnd('/')
        if (clean.startsWith("http://", ignoreCase = true) || clean.startsWith("https://", ignoreCase = true)) return clean
        val host = clean.substringBefore('/').substringBefore(':').lowercase()
        val parts = host.split('.').map { it.toIntOrNull() }
        val ip = parts.size == 4 && parts.all { it != null && it in 0..255 }
        val local = host == "localhost" || host.endsWith(".local") || (ip && (parts[0] == 10 || parts[0] == 127 ||
            (parts[0] == 192 && parts[1] == 168) || (parts[0] == 172 && parts[1]!! in 16..31)))
        return (if (local) "http://" else "https://") + clean
    }
}
