package lk.assetengineering.fuel_comsumption_tracker.print

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.print.pdf.PrintedPdfDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import lk.assetengineering.fuel_comsumption_tracker.core.EscPos
import lk.assetengineering.fuel_comsumption_tracker.core.Fuel
import lk.assetengineering.fuel_comsumption_tracker.data.Movement
import lk.assetengineering.fuel_comsumption_tracker.data.StoreInfo
import java.io.IOException
import java.util.UUID

/** Prints the slip on a paired Bluetooth thermal printer (ESC/POS), or through Android printing. */
object SlipPrinter {
    private val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

    /** The lines of a slip, shared by the thermal printer and the screen preview. */
    fun lines(m: Movement, store: StoreInfo): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        out.add("No." to m.slipNo)
        out.add("Date" to Fuel.dateTime(m.occurredAt))
        out.add("Store" to "${store.code} ${store.name}".trim())
        when (m.kind) {
            "issue" -> if (m.destType == "site") out.add("To site" to (m.siteCode ?: "")) else {
                out.add((if (m.assetKind == "machine") "Machine" else "Vehicle") to (m.assetPlate ?: ""))
                out.add("Ownership" to if (m.assetOwnership == "rented") "Rented" else "Company")
            }
            "outside" -> {
                out.add((if (m.assetKind == "machine") "Machine" else "Vehicle") to (m.assetPlate ?: ""))
                out.add("Station" to (m.stationName ?: ""))
                out.add("Receipt no." to m.reference)
                m.authorisedMl?.let { out.add("Authorised" to Fuel.litresWithUnit(it)) }
            }
            "receipt" -> {
                if (m.reference.isNotBlank()) out.add("PO / delivery note" to m.reference)
                m.expectedMl?.let { out.add("Ordered" to Fuel.litresWithUnit(it)) }
            }
        }
        if (m.reading.isNotBlank()) out.add("Km / hours" to m.reading)
        if (m.note.isNotBlank()) out.add("Note" to m.note)
        out.add("Storekeeper" to (m.recordedByName ?: ""))
        return out
    }

    fun escPos(m: Movement, store: StoreInfo, columns: Int, reprint: Boolean): ByteArray {
        val p = EscPos(columns)
        p.center(true).bold(true).line("ASSET FUEL").line(m.title).bold(false)
        if (reprint) p.line("** REPRINT **")
        p.center(false).rule()
        for ((label, value) in lines(m, store)) p.pair(label, value)
        p.rule().center(true).line("LITRES").big(true).bold(true).line(Fuel.litresWithUnit(m.litresMl)).big(false).bold(false)
        p.center(false).feed(2)
        val signer = when (m.kind) { "receipt" -> "Delivered by"; "outside" -> "Driver"; else -> "Received by" }
        p.line("$signer: ______________________").feed(1)
        p.line("Storekeeper: ____________________").feed(1)
        p.center(true).line("Keep this slip. It replaces the handwritten note.").feed(3).cut()
        return p.bytes()
    }

    fun hasBluetoothPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    /** Paired Bluetooth devices as (name, address). The storekeeper's supervisor picks the printer once. */
    @SuppressLint("MissingPermission")
    fun pairedDevices(context: Context): List<Pair<String, String>> {
        if (!hasBluetoothPermission(context)) return emptyList()
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return emptyList()
        return try {
            adapter.bondedDevices.map { Pair(it.name ?: it.address, it.address) }.sortedBy { it.first }
        } catch (error: SecurityException) {
            emptyList()
        }
    }

    /** Sends the bytes to the printer. Returns null when printed, or a short reason. */
    @SuppressLint("MissingPermission")
    suspend fun printBluetooth(context: Context, address: String, bytes: ByteArray): String? = withContext(Dispatchers.IO) {
        if (!hasBluetoothPermission(context)) return@withContext "Allow Bluetooth for Asset Fuel in Settings"
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
            ?: return@withContext "This tablet has no Bluetooth"
        if (!adapter.isEnabled) return@withContext "Bluetooth is off. Turn it on."
        try {
            val socket = adapter.getRemoteDevice(address).createRfcommSocketToServiceRecord(SPP)
            socket.use {
                it.connect()
                it.outputStream.write(bytes)
                it.outputStream.flush()
                Thread.sleep(600) // let the printer take the data before the link closes
            }
            null
        } catch (error: IOException) {
            "The printer did not answer. Check it is on, has paper and is near."
        } catch (error: SecurityException) {
            "Allow Bluetooth for Asset Fuel in Settings"
        } catch (error: IllegalArgumentException) {
            "Choose the printer again in Tablet settings"
        }
    }

    /** Android's own print screen, for a Wi-Fi or USB printer, or to save a PDF. */
    fun printSystem(context: Context, m: Movement, store: StoreInfo) {
        val manager = context.getSystemService(PrintManager::class.java) ?: return
        manager.print(m.slipNo, PdfSlip(context, m, store), PrintAttributes.Builder()
            .setMediaSize(PrintAttributes.MediaSize.ISO_A6).setColorMode(PrintAttributes.COLOR_MODE_MONOCHROME).build())
    }

    private class PdfSlip(private val context: Context, private val m: Movement, private val store: StoreInfo) : PrintDocumentAdapter() {
        private var attributes: PrintAttributes? = null

        override fun onLayout(oldAttributes: PrintAttributes?, newAttributes: PrintAttributes, cancellationSignal: CancellationSignal?,
                              callback: PrintDocumentAdapter.LayoutResultCallback, extras: Bundle?) {
            if (cancellationSignal?.isCanceled == true) { callback.onLayoutCancelled(); return }
            attributes = newAttributes
            callback.onLayoutFinished(PrintDocumentInfo.Builder("${m.slipNo}.pdf")
                .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).setPageCount(1).build(), newAttributes != oldAttributes)
        }

        override fun onWrite(pages: Array<out PageRange>, destination: ParcelFileDescriptor, cancellationSignal: CancellationSignal?,
                             callback: PrintDocumentAdapter.WriteResultCallback) {
            val document = PrintedPdfDocument(context, attributes ?: return callback.onWriteFailed("No page size"))
            try {
                val page = document.startPage(0)
                draw(page.canvas, page.info.contentRect.width().toFloat())
                document.finishPage(page)
                ParcelFileDescriptor.AutoCloseOutputStream(destination).use { document.writeTo(it) }
                callback.onWriteFinished(arrayOf(PageRange(0, 0)))
            } catch (error: IOException) {
                callback.onWriteFailed("Could not prepare the slip")
            } finally {
                document.close()
            }
        }

        private fun draw(canvas: Canvas, width: Float) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 10f }
            val scale = width / 260f
            canvas.save()
            canvas.scale(scale, scale)
            paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            paint.textSize = 14f
            canvas.drawText(m.title, 12f, 24f, paint)
            paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            paint.textSize = 9f
            var y = 44f
            for ((label, value) in lines(m, store)) {
                canvas.drawText(label, 12f, y, paint)
                canvas.drawText(value, 110f, y, paint)
                y += 14f
            }
            paint.textSize = 22f
            paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            canvas.drawText(Fuel.litresWithUnit(m.litresMl), 12f, y + 22f, paint)
            paint.textSize = 9f
            paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            canvas.drawText("Received by ____________________", 12f, y + 52f, paint)
            canvas.drawText("Storekeeper ____________________", 12f, y + 72f, paint)
            canvas.restore()
        }
    }
}
