package lk.assetengineering.fuel_comsumption_tracker

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import lk.assetengineering.fuel_comsumption_tracker.camera.ReceiptScanner
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Reads drawn receipts with the real text recognition: labels on the left, values far away on the right. */
@RunWith(AndroidJUnit4::class)
class ReceiptScannerTest {
    private val lines = listOf("Receipt No" to "88231", "Date" to "23/11/2026 09:12", "Vehicle No" to "LN-3374",
        "Product" to "Auto Diesel", "Price per litre" to "Rs 283.00", "Quantity" to "40.00", "TOTAL" to "Rs 11,320.00")

    private fun photo(degrees: Float): File {
        val bitmap = Bitmap.createBitmap(1200, 1600, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.rgb(246, 244, 238))
        canvas.rotate(degrees, 600f, 800f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(40, 40, 40); textSize = 44f; typeface = Typeface.MONOSPACE }
        canvas.drawText("CEYPETCO FILLING STATION", 260f, 300f, paint)
        lines.forEachIndexed { i, (label, value) ->
            paint.textAlign = Paint.Align.LEFT
            canvas.drawText(label, 120f, 440f + i * 80, paint)
            paint.textAlign = Paint.Align.RIGHT
            canvas.drawText(value, 1080f, 440f + i * 80, paint)
        }
        val file = File.createTempFile("receipt", ".jpg", InstrumentationRegistry.getInstrumentation().targetContext.cacheDir)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        return file
    }

    @Test
    fun readsValuesInAColumnOfTheirOwn() = runBlocking {
        for (degrees in listOf(0f, 5f, -5f)) {
            val r = ReceiptScanner.read(photo(degrees))
            assertEquals("Litres at $degrees degrees in:\n${r.text}", 40_000L, r.litresMl)
            assertEquals("Amount at $degrees degrees in:\n${r.text}", 1_132_000L, r.amountCents)
            assertEquals("Number at $degrees degrees in:\n${r.text}", "88231", r.number)
        }
    }
}
