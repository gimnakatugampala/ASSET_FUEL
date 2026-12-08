package lk.assetengineering.fuel_comsumption_tracker

import lk.assetengineering.fuel_comsumption_tracker.core.EscPos
import lk.assetengineering.fuel_comsumption_tracker.core.Fuel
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
}
