package lk.assetengineering.fuel_comsumption_tracker

import lk.assetengineering.fuel_comsumption_tracker.core.EscPos
import lk.assetengineering.fuel_comsumption_tracker.core.Fingerprint
import lk.assetengineering.fuel_comsumption_tracker.core.Fuel
import lk.assetengineering.fuel_comsumption_tracker.core.ReceiptLayout
import lk.assetengineering.fuel_comsumption_tracker.core.ReceiptReader
import lk.assetengineering.fuel_comsumption_tracker.core.TextPiece
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FuelTest {
    @Test
    fun litresShowExactly() {
        assertEquals("40", Fuel.litres(40_000))
        assertEquals("40.5", Fuel.litres(40_500))
        assertEquals("33.333", Fuel.litres(33_333))
        assertEquals("13,200", Fuel.litres(13_200_000))
        assertEquals("-5", Fuel.litres(-5_000))
        assertEquals("0", Fuel.litres(0))
    }

    @Test
    fun keypadTypesLitres() {
        var text = ""
        for (key in listOf("0", "4", "0", ".", "5", "7")) text = Fuel.keypad(text, key)
        assertEquals("40.5", text) // leading zero dropped, one decimal place only
        assertEquals("40.", Fuel.keypad(text, "<"))
        assertEquals("0.", Fuel.keypad("", "."))
        assertEquals("12345", Fuel.keypad("12345", "6")) // at most 5 whole digits
        assertEquals("12.", Fuel.keypad("12.", "."))
    }

    @Test
    fun parseLitresToMillilitres() {
        assertEquals(40_000L, Fuel.parseMl("40"))
        assertEquals(40_500L, Fuel.parseMl("40.5"))
        assertEquals(40_000L, Fuel.parseMl("40."))
        assertEquals(500L, Fuel.parseMl(".5"))
        assertNull(Fuel.parseMl(""))
        assertNull(Fuel.parseMl("."))
        assertNull(Fuel.parseMl("1.2.3"))
    }

    @Test
    fun pinKeypadStopsAtSixDigits() {
        assertEquals("123456", Fuel.pinKeypad("123456", "7"))
        assertEquals("12", Fuel.pinKeypad("123", "<"))
        assertEquals("1", Fuel.pinKeypad("", "1"))
    }

    @Test
    fun slipNumbersCarryStoreAndTablet() {
        assertEquals("GIN-KDW1-A00042", Fuel.slipNo("issue", "KDW1", "A", 42))
        assertEquals("GRN-KDW1-B00001", Fuel.slipNo("receipt", "KDW1", "B", 1))
        assertEquals("OUT-KDW1-A00009", Fuel.slipNo("outside", "KDW1", "A", 9))
        assertEquals("CNT-KDW1-A00003", Fuel.slipNo("count", "KDW1", "A", 3))
    }

    @Test
    fun qrLabelsOldAndNew() {
        assertEquals("AF-V-000123", Fuel.qrCode(" af-v-000123 "))
        assertEquals("AF-M-000045", Fuel.qrCode("ASSET-FUEL:AF-M-000045"))
        assertNull(Fuel.qrCode(null))
        assertNull(Fuel.qrCode("  "))
    }

    @Test
    fun platesMatchWithoutSpacesOrHyphens() {
        assertEquals(Fuel.plateKey("LN-3374"), Fuel.plateKey("ln 3374"))
    }

    /** The same hash the server makes for PIN 4821 (security.hash_pin), checked offline on the tablet. */
    @Test
    fun pinHashFromServerVerifies() {
        val stored = "pbkdf2_sha256\$60000\$00112233445566778899aabbccddeeff\$9f4f958f4163ab03a6283f478e19c058c1789687599f9db4dd2b46f94d406c74"
        assertTrue(Fuel.verifyPin("4821", stored))
        assertFalse(Fuel.verifyPin("4822", stored))
        assertFalse(Fuel.verifyPin("4821", null))
        assertFalse(Fuel.verifyPin("4821", "md5\$1\$00\$00"))
        assertFalse(Fuel.verifyPin("4821", "pbkdf2_sha256\$60000\$zz\$00"))
    }

    @Test
    fun escPosPairsFillTheWidth() {
        val bytes = EscPos(32).pair("Litres", "40 L").bytes()
        val text = String(bytes.copyOfRange(2, bytes.size), Charsets.US_ASCII)
        assertEquals("Litres" + " ".repeat(32 - 6 - 4) + "40 L\n", text)
        assertArrayEquals(byteArrayOf(0x1B, 0x40), bytes.copyOfRange(0, 2))
    }

    @Test
    fun escPosRowsLineUpInColumns() {
        val bytes = EscPos(32).row(listOf("Item", "Unit", "Qty"), listOf(16, 6, 10)).bytes()
        assertEquals("Item            Unit  Qty\n", String(bytes.copyOfRange(2, bytes.size), Charsets.US_ASCII))
    }

    /** A 10 x 200 dot picture goes out as GS v 0 in two bands (128 + 72 rows), 2 bytes per row. */
    @Test
    fun escPosRasterSendsBands() {
        val bits = ByteArray(2 * 200) { 0x55 }
        val bytes = EscPos(48).raster(10, 200, bits).bytes()
        assertArrayEquals(byteArrayOf(0x1D, 0x76, 0x30, 0x00, 2, 0, 128.toByte(), 0), bytes.copyOfRange(2, 10))
        val second = 2 + 8 + 2 * 128
        assertArrayEquals(byteArrayOf(0x1D, 0x76, 0x30, 0x00, 2, 0, 72, 0), bytes.copyOfRange(second, second + 8))
        assertEquals(2 + 8 + 256 + 8 + 144, bytes.size)
    }

    @Test
    fun slipDatesUseColomboTime() {
        // 2026-12-08 20:00 UTC is 9 December, 01:30 in Colombo.
        assertEquals("09/12/2026", Fuel.date(1_796_760_000_000L))
    }

    @Test
    fun readsAStationReceipt() {
        val r = ReceiptReader.read("""
            CEYLON PETROLEUM CORPORATION
            CEYPETCO FILLING STATION
            Receipt No: 88231
            Date: 23/11/2026 09:12
            Vehicle No: LN-3374
            Price/L: 283.00
            Qty: 40.00 L
            TOTAL Rs. 11,320.00
        """.trimIndent())
        assertEquals(40_000L, r.litresMl)
        assertEquals(1_132_000L, r.amountCents)
        assertEquals("88231", r.number)
        assertEquals("23/11/2026 09:12", r.date)
        assertEquals("LN-3374", r.plate)
    }

    @Test
    fun readsAnotherReceiptLayout() {
        val r = ReceiptReader.read("Lanka IOC PLC\nBill No 000452\nDate 2026-11-23 14:05\nVeh No WP CAB-1234\nRate 283.00\nVolume(L) 30.50\nAmount 8631.50")
        assertEquals(30_500L, r.litresMl)
        assertEquals(863_150L, r.amountCents)
        assertEquals("000452", r.number)
        assertEquals("23/11/2026 14:05", r.date)
        assertEquals("CAB-1234", r.plate)
    }

    @Test
    fun readsADeliveryNoteAndMissingValues() {
        val r = ReceiptReader.read("DELIVERY NOTE\nD/N No: DN-88310\nDiesel 6,600 Ltrs")
        assertEquals(6_600_000L, r.litresMl)
        assertEquals("DN-88310", r.number)
        assertNull(r.amountCents)
        assertFalse(ReceiptReader.read("blurred").found)
    }

    /** A receipt as text recognition returns it: every label first, then every value, tilted by [degrees]. */
    private fun columns(labels: List<String>, values: List<String>, degrees: Double = 0.0, step: Double = 50.0): List<TextPiece> {
        val a = Math.toRadians(degrees)
        fun piece(text: String, left: Double, y: Double): TextPiece {
            val width = text.length * 18.0
            val x = left + width / 2
            return TextPiece(text, x * Math.cos(a) - y * Math.sin(a), x * Math.sin(a) + y * Math.cos(a), width, 32.0, a)
        }
        return labels.mapIndexed { i, t -> piece(t, 20.0, i * step) } + values.mapIndexed { i, t -> piece(t, 560.0, i * step + 4) }
    }

    private val stationLabels = listOf("Receipt No", "Date", "Vehicle No", "Product", "Price per litre", "Quantity", "TOTAL")
    private val stationValues = listOf("88231", "23/11/2026 09:12", "LN-3374", "Auto Diesel", "Rs 283.00", "40.00", "Rs 11,320.00")

    @Test
    fun readsLabelsAndValuesInSeparateColumns() {
        val raw = (stationLabels + stationValues).joinToString("\n")
        for (degrees in listOf(0.0, 6.0, -9.0)) {
            val r = ReceiptReader.read(raw, ReceiptLayout.rows(columns(stationLabels, stationValues, degrees)))
            assertEquals(40_000L, r.litresMl)
            assertEquals(1_132_000L, r.amountCents)
            assertEquals("88231", r.number)
            assertEquals("23/11/2026 09:12", r.date)
            assertEquals("LN-3374", r.plate)
            assertTrue(r.text.contains("Quantity 40.00"))
        }
    }

    @Test
    fun aValueWithNoLabelBesideItIsNotGuessed() {
        // The total is torn off: the price of one litre must not be taken for the amount paid.
        val rows = ReceiptLayout.rows(columns(stationLabels.dropLast(1), stationValues.dropLast(1)))
        val r = ReceiptReader.read((stationLabels.dropLast(1) + stationValues.dropLast(1)).joinToString("\n"), rows)
        assertNull(r.amountCents)
        assertEquals(40_000L, r.litresMl)
    }

    @Test
    fun closeRowsStayApart() {
        val rows = ReceiptLayout.rows(columns(listOf("Volume", "Amount"), listOf("30.50", "8,631.50"), step = 34.0))
        assertEquals("Volume 30.50\nAmount 8,631.50", rows)
        assertEquals("", ReceiptLayout.rows(emptyList()))
    }

    @Test
    fun readsValuesUnderTheirHeadings() {
        val table = ReceiptReader.read("BILL NO\n000452\nItem Qty Rate Amount\n1 Super Diesel 40.00 283.00 11,320.00")
        assertEquals(40_000L, table.litresMl)
        assertEquals(1_132_000L, table.amountCents)
        assertEquals("000452", table.number)
        val wrong = ReceiptReader.read("Item Qty Rate Amount\n1 Diesel 40.00 283.00 900.00") // does not multiply out
        assertNull(wrong.litresMl)
        assertNull(wrong.amountCents)
        val note = ReceiptReader.read("DELIVERY NOTE NO\nDN-88310\nDescription Quantity\nAuto Diesel 6,600")
        assertEquals(6_600_000L, note.litresMl)
        assertEquals("DN-88310", note.number)
        assertEquals(1_132_000L, ReceiptReader.read("TOTAL\nRs 11,320.00").amountCents)
        assertNull(ReceiptReader.read("TOTAL\nCash 12,000.00").amountCents)
        assertNull(ReceiptReader.read("Total litres 40.00").amountCents)
    }

    /** Seen with the real text recognition: "Rs 11,320.00" came back as "Rs 11, 320.00" and was read as Rs 11. */
    @Test
    fun readsNumbersWithASpaceInside() {
        for (total in listOf("11, 320.00", "11 ,320.00", "11,320. 00", "11, 320 .00"))
            assertEquals(total, 1_132_000L, ReceiptReader.read("TOTAL Rs $total").amountCents)
        assertEquals(123_456_700L, ReceiptReader.read("TOTAL Rs 1, 234, 567.00").amountCents)
        assertEquals(13_200_000L, ReceiptReader.read("Quantity 13, 200 L").litresMl)
        assertEquals(40_000L, ReceiptReader.read("Qty 40. 00").litresMl)
        assertEquals(50_000L, ReceiptReader.read("1. 50 L").litresMl)
    }

    @Test
    fun litresAboveTheDeliveryNote() {
        assertEquals(400_000L, Fuel.overNote(7_000_000, 6_600_000))
        assertNull(Fuel.overNote(6_600_000, 6_600_000))
        assertNull(Fuel.overNote(6_000_000, 6_600_000))
        assertNull(Fuel.overNote(7_000_000, null))
        assertNull(Fuel.overNote(null, 6_600_000))
        assertEquals(400_000L, Fuel.overNote(7_000_000, 13_200_000, 6_600_000)) // part of an order: the note counts
    }

    @Test
    fun photoFingerprintsMatchNearCopies() {
        val gray = IntArray(72) { (it * 37) % 255 }
        val a = Fingerprint.of(gray)
        val b = Fingerprint.of(gray.copyOf().also { it[0] = 254 })
        assertEquals(16, a.length)
        assertTrue(Fingerprint.same(a, b))
        assertFalse(Fingerprint.same(a, Fingerprint.of(IntArray(72) { 255 - (it * 37) % 255 })))
        assertEquals(64, Fingerprint.distance("0000000000000000", "ffffffffffffffff"))
    }

    @Test
    fun rupeesAndPurchaseSlips() {
        assertEquals("11,320.00", Fuel.rupees(1_132_000))
        assertEquals(1_250_050L, Fuel.parseCents("12,500.50"))
        assertEquals("TR-KDW-FUEL1-A00007", Fuel.slipNo("purchase", "KDW-FUEL1", "A", 7))
    }

    @Test
    fun pumpMeterTotalsAndTankLabels() {
        var text = ""
        for (k in "1234567.8") text = Fuel.keypad(text, k.toString(), maxWhole = 9)
        assertEquals("1234567.8", text)
        assertEquals(1_234_567_800L, Fuel.parseMl(text))
        assertEquals("12345", "123456".fold("") { t, k -> Fuel.keypad(t, k.toString()) })
        assertEquals("TANK:KDW-FUEL2", Fuel.qrCode("tank:kdw-fuel2"))
        val morning = 1_765_252_800_000L // 9 Dec 2025 09:30 in Colombo
        assertTrue(Fuel.sameDay(morning, morning + 8 * 3_600_000L))
        assertFalse(Fuel.sameDay(morning, morning + 15 * 3_600_000L))
        assertEquals(9, Fuel.hourOf(morning))
    }

    @Test
    fun barrelSealsAndDipPicks() {
        assertEquals("S-50320", Fuel.lastSeal("s-50121", 200))
        assertEquals("000110", Fuel.lastSeal("000101", 10))
        assertEquals(null, Fuel.lastSeal("ABC", 10))
        assertEquals(200, Fuel.sealCount("S-50121", "s-50320"))
        assertEquals(null, Fuel.sealCount("S-50121", "T-50320"))
        val picks = Fuel.dipSeals("batch-1", "S-50121", "S-50320", 200, 3)
        assertEquals(3, picks.size)
        assertEquals(picks, Fuel.dipSeals("batch-1", "S-50121", "S-50320", 200, 3)) // same batch, same picks
        assertTrue(picks.all { it.startsWith("S-50") && it.substring(2).toInt() in 50121..50320 })
        assertEquals(listOf("Barrel 1", "Barrel 2"), Fuel.dipSeals("b", "", "", 2, 5))
    }

    @Test
    fun serverAddressGetsTheRightScheme() {
        assertEquals("http://192.168.1.39:8000", Fuel.serverUrl(" 192.168.1.39:8000/ "))
        assertEquals("http://10.0.2.2:8000", Fuel.serverUrl("10.0.2.2:8000"))
        assertEquals("http://172.20.0.5", Fuel.serverUrl("172.20.0.5"))
        assertEquals("http://localhost:8000", Fuel.serverUrl("localhost:8000"))
        assertEquals("https://fuel.company.lk", Fuel.serverUrl("fuel.company.lk"))
        assertEquals("https://172.40.1.1", Fuel.serverUrl("172.40.1.1"))
        assertEquals("http://fuel.company.lk", Fuel.serverUrl("http://fuel.company.lk"))
        assertEquals("HTTPS://192.168.1.39", Fuel.serverUrl("HTTPS://192.168.1.39"))
    }
}
