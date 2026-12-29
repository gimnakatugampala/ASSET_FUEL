package lk.assetengineering.fuel_comsumption_tracker.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import lk.assetengineering.fuel_comsumption_tracker.core.Fingerprint
import lk.assetengineering.fuel_comsumption_tracker.core.ReceiptLayout
import lk.assetengineering.fuel_comsumption_tracker.core.ReceiptRead
import lk.assetengineering.fuel_comsumption_tracker.core.ReceiptReader
import lk.assetengineering.fuel_comsumption_tracker.core.TextPiece
import java.io.File
import kotlin.coroutines.resume
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * Reads a receipt photo on the tablet itself (ML Kit text recognition, works offline),
 * and makes the photo's fingerprint used to spot the same receipt photographed twice.
 */
object ReceiptScanner {
    /** Never fails: an unreadable photo gives an empty result and the storekeeper types the values. */
    suspend fun read(file: File): ReceiptRead = withContext(Dispatchers.Default) {
        val bitmap = BitmapFactory.decodeFile(file.path) ?: return@withContext ReceiptRead()
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            val text = suspendCancellableCoroutine<Text?> { done ->
                recognizer.process(InputImage.fromBitmap(bitmap, 0))
                    .addOnSuccessListener { done.resume(it) }
                    .addOnFailureListener { done.resume(null) }
            } ?: return@withContext ReceiptRead()
            // Labels and values are often in separate columns, so the text is put back in rows by position first.
            ReceiptReader.read(text.text, ReceiptLayout.rows(pieces(text)).ifEmpty { text.text })
        } catch (error: Exception) {
            ReceiptRead()
        } finally {
            recognizer.close()
            bitmap.recycle()
        }
    }

    /** Every line of text with its place on the photo, from its four corners (first the top left, then clockwise). */
    private fun pieces(text: Text): List<TextPiece> = text.textBlocks.flatMap { it.lines }.mapNotNull { line ->
        val p = line.cornerPoints?.takeIf { it.size == 4 } ?: return@mapNotNull null
        TextPiece(line.text, p.sumOf { it.x } / 4.0, p.sumOf { it.y } / 4.0,
            hypot((p[1].x - p[0].x).toDouble(), (p[1].y - p[0].y).toDouble()),
            hypot((p[3].x - p[0].x).toDouble(), (p[3].y - p[0].y).toDouble()),
            atan2((p[1].y - p[0].y).toDouble(), (p[1].x - p[0].x).toDouble()))
    }

    /** 64-bit difference hash of the photo, or "" when it cannot be read. */
    suspend fun fingerprint(file: File): String = withContext(Dispatchers.Default) {
        val small = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = 8 }) ?: return@withContext ""
        val tiny = Bitmap.createScaledBitmap(small, 9, 8, true)
        val pixels = IntArray(72)
        tiny.getPixels(pixels, 0, 9, 0, 0, 9, 8)
        if (tiny !== small) tiny.recycle()
        small.recycle()
        Fingerprint.of(IntArray(72) { i ->
            val c = pixels[i]
            (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000
        })
    }
}
