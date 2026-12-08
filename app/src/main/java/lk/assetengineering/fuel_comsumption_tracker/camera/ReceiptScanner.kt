package lk.assetengineering.fuel_comsumption_tracker.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import lk.assetengineering.fuel_comsumption_tracker.core.Fingerprint
import lk.assetengineering.fuel_comsumption_tracker.core.ReceiptRead
import lk.assetengineering.fuel_comsumption_tracker.core.ReceiptReader
import java.io.File
import kotlin.coroutines.resume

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
            val text = suspendCancellableCoroutine<String> { done ->
                recognizer.process(InputImage.fromBitmap(bitmap, 0))
                    .addOnSuccessListener { done.resume(it.text) }
                    .addOnFailureListener { done.resume("") }
            }
            ReceiptReader.read(text)
        } catch (error: Exception) {
            ReceiptRead()
        } finally {
            recognizer.close()
            bitmap.recycle()
        }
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
