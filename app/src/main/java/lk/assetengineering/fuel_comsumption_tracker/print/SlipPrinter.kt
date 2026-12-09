package lk.assetengineering.fuel_comsumption_tracker.print

import lk.assetengineering.fuel_comsumption_tracker.R
import lk.assetengineering.fuel_comsumption_tracker.ui.Lang
import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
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

    /** Set by the app: the code of a store from its id, for transfer slips. */
    var storeCode: (String?) -> String = { it ?: "" }

    private fun toStore(m: Movement) = storeCode(m.destStoreId).ifEmpty { "another store" }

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
                if (m.reference.isNotBlank()) out.add((if (m.purchaseId != null) "Purchase" else "PO / delivery note") to m.reference)
                m.expectedMl?.let { out.add((if (m.purchaseId != null) "Bought" else "Ordered") to Fuel.litresWithUnit(it)) }
            }
            "purchase" -> {
                out.add("Station" to (m.stationName ?: ""))
                out.add("Receipt no." to m.reference)
                out.add("Status" to "In transit")
            }
            "transfer" -> {
                out.add("To store" to toStore(m))
                out.add("Status" to "On the way")
            }
        }
        m.amountCents?.let { out.add("Amount" to "Rs ${Fuel.rupees(it)}") }
        if (m.reading.isNotBlank()) out.add("Km / hours" to m.reading)
        if (m.note.isNotBlank()) out.add("Note" to m.note)
        if (m.requestedByName.isNotBlank()) {
            out.add((if (m.kind == "receipt") "Delivered by" else if (m.destType == "site") "Collected by" else "Driver") to m.requestedByName)
        }
        out.add("Storekeeper" to (m.recordedByName ?: ""))
        return out
    }

    /** Company name and address printed at the top, set by the admin. */
    data class Header(val company: String, val address: String)

    /** One part of the printed slip. The thermal printer and Android printing draw the same parts. */
    sealed interface Part {
        data class Heading(val text: String, val big: Boolean = false) : Part
        data class Plain(val text: String, val center: Boolean = false) : Part
        data class Line(val label: String, val value: String) : Part
        data class Items(val rows: List<List<String>>) : Part
        data class SignOff(val heading: String, val name: String, val title: String, val png: ByteArray?, val signed: Boolean, val date: String) : Part
        data object Rule : Part
    }

    /** The paper Goods Issued Note, in the same order: header, number and date, items, remarks, sign-off, issue details. */
    fun parts(m: Movement, store: StoreInfo, header: Header, reprint: Boolean, signature: (String) -> ByteArray?): List<Part> {
        val out = ArrayList<Part>()
        if (header.company.isNotBlank()) out.add(Part.Heading(header.company))
        if (header.address.isNotBlank()) out.add(Part.Plain(header.address, center = true))
        out.add(Part.Heading(m.title, big = true))
        if (reprint) out.add(Part.Plain("** REPRINT **", center = true))
        out.add(Part.Rule)
        out.add(Part.Line("No:", m.slipNo))
        out.add(Part.Line("Date:", Fuel.date(m.occurredAt)))
        out.add(Part.Line("Project:", store.locationName.ifBlank { store.name }))
        if (m.kind == "receipt" && m.reference.isNotBlank()) out.add(Part.Line("P.O. / delivery note:", m.reference))
        out.add(Part.Rule)
        out.add(Part.Items(listOf(listOf("Item", "Unit", "Qty"), listOf(store.fuel.ifBlank { "Diesel" }, "L", Fuel.litres(m.litresMl)))))
        out.add(Part.Rule)
        val remarks = ArrayList<String>()
        when {
            m.destType == "site" -> remarks.add("Site ${m.siteCode ?: ""} (barrels)")
            m.assetPlate != null -> remarks.add("${if (m.assetKind == "machine") "Machine" else "Vehicle"} ${m.assetPlate}" +
                if (m.assetOwnership == "rented") " (rented)" else "")
        }
        if (m.reading.isNotBlank()) remarks.add("${if (m.assetKind == "machine") "Hours" else "Meter"} ${m.reading}")
        if (m.kind == "outside" || m.kind == "purchase") {
            remarks.add("Station ${m.stationName ?: ""}")
            remarks.add("Station receipt ${m.reference}${if (m.receiptDate.isNotBlank()) ", ${m.receiptDate}" else ""}")
            m.authorisedMl?.let { remarks.add("Authorised ${Fuel.litresWithUnit(it)}") }
            if (m.receiptPlate.isNotBlank() && m.kind == "outside") remarks.add("Plate on receipt ${m.receiptPlate}")
        }
        m.amountCents?.let { remarks.add("Amount Rs ${Fuel.rupees(it)}") }
        if (m.kind == "purchase") remarks.add("In transit. Not in stock until received.")
        if (m.kind == "transfer") remarks.add("Sent to ${toStore(m)}. In its stock when received there.")
        if (m.purchaseId != null) m.expectedMl?.let { remarks.add("Bought ${Fuel.litresWithUnit(it)}, received ${Fuel.litresWithUnit(m.litresMl)}") }
        else m.expectedMl?.let { remarks.add("Delivery note ${Fuel.litresWithUnit(it)}") }
        if (m.noPhotoReason.isNotBlank()) remarks.add("No photo: ${m.noPhotoReason}")
        if (remarks.isNotEmpty()) {
            out.add(Part.Plain("Remarks:"))
            remarks.forEach { out.add(Part.Line("", it)) }
            out.add(Part.Rule)
        }
        val day = Fuel.date(m.occurredAt)
        val first = when {
            m.kind == "purchase" || m.kind == "transfer" || m.purchaseId != null -> "Carried by"
            m.kind == "receipt" -> "Delivered by"
            m.destType == "site" -> "Collected by"
            else -> "Requested by"
        }
        out.add(Part.SignOff(first, m.requestedByName, m.requestedByTitle, signature("requested"), m.signed("requested"), day))
        out.add(Part.SignOff(when (m.kind) { "receipt" -> "Received by"; "purchase" -> "Bought by"; "transfer" -> "Sent by"; else -> "Issued by" },
            m.recordedByName ?: "", "Storekeeper",
            signature("issued"), m.signed("issued"), day))
        if (m.certifiedByName.isNotBlank() || m.signed("certified")) {
            out.add(Part.SignOff("Certified by", m.certifiedByName, m.certifiedByTitle, signature("certified"), m.signed("certified"), day))
        }
        out.add(Part.Rule)
        out.add(Part.Line(if (m.kind == "receipt") "Received date & time:" else "Issued date & time:", "${Fuel.date(m.occurredAt)} ${Fuel.time(m.occurredAt)}"))
        out.add(Part.Line(if (m.kind == "receipt") "Received location:" else "Issued location:", "${store.code} ${store.name}".trim()))
        if (m.note.isNotBlank()) out.add(Part.Line("Purpose:", m.note))
        return out
    }

    fun escPos(m: Movement, store: StoreInfo, columns: Int, reprint: Boolean, header: Header, signature: (String) -> ByteArray?): ByteArray {
        val p = EscPos(columns)
        val signatureDots = if (columns >= 48) 360 else 240
        for (part in parts(m, store, header, reprint, signature)) {
            when (part) {
                is Part.Heading -> {
                    p.center(true).bold(true)
                    if (part.big) p.line(part.text) else part.text.chunked(columns).forEach { p.line(it) }
                    p.bold(false).center(false)
                }
                is Part.Plain -> p.center(part.center).line(part.text).center(false)
                is Part.Line -> if (part.label.isEmpty()) part.value.chunked(columns - 2).forEach { p.line("  $it") } else p.pair(part.label, part.value)
                is Part.Items -> {
                    val widths = listOf(columns - 16, 6, 10)
                    part.rows.forEachIndexed { i, row -> p.bold(i == 0).row(row, widths) }
                    p.bold(false)
                }
                is Part.SignOff -> {
                    p.bold(true).line(part.heading).bold(false)
                    p.pair("Name:", part.name.ifBlank { "-" })
                    if (part.title.isNotBlank()) p.pair("Designation:", part.title)
                    val picture = part.png?.let { monochrome(it, signatureDots) }
                    when {
                        picture != null -> { p.line("Signature:"); p.raster(picture.width, picture.height, picture.bits) }
                        part.signed -> p.pair("Signature:", "signed on the tablet")
                        else -> p.feed(1).line("Signature: " + "_".repeat(maxOf(10, columns - 12)))
                    }
                    p.pair("Date:", part.date).feed(1)
                }
                Part.Rule -> p.rule()
            }
        }
        p.center(true).line("Printed by Asset Fuel. Keep this copy.").center(false).feed(3).cut()
        return p.bytes()
    }

    class Picture(val width: Int, val height: Int, val bits: ByteArray)

    /** Turns a signature PNG into printer dots: at most [maxDots] wide, trimmed to the ink, 1 bit per dot. */
    fun monochrome(png: ByteArray, maxDots: Int): Picture? {
        val source = BitmapFactory.decodeByteArray(png, 0, png.size) ?: return null
        val scale = minOf(1f, maxDots.toFloat() / source.width)
        val bitmap = if (scale < 1f) Bitmap.createScaledBitmap(source, (source.width * scale).toInt().coerceAtLeast(1),
            (source.height * scale).toInt().coerceAtLeast(1), true) else source
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val dark = BooleanArray(w * h) { i ->
            val c = pixels[i]
            val lum = (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000
            Color.alpha(c) > 128 && lum < 160
        }
        var top = h; var bottom = -1; var left = w; var right = -1
        for (y in 0 until h) for (x in 0 until w) if (dark[y * w + x]) {
            if (y < top) top = y; if (y > bottom) bottom = y; if (x < left) left = x; if (x > right) right = x
        }
        if (bottom < 0) return null
        top = maxOf(0, top - 4); bottom = minOf(h - 1, bottom + 4); left = maxOf(0, left - 4); right = minOf(w - 1, right + 4)
        val outW = right - left + 1
        val outH = bottom - top + 1
        val rowBytes = (outW + 7) / 8
        val bits = ByteArray(rowBytes * outH)
        for (y in 0 until outH) for (x in 0 until outW) if (dark[(y + top) * w + (x + left)]) {
            val i = y * rowBytes + x / 8
            bits[i] = (bits[i].toInt() or (0x80 shr (x % 8))).toByte()
        }
        return Picture(outW, outH, bits)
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
        if (!hasBluetoothPermission(context)) return@withContext Lang.str(context, R.string.print_allow_bluetooth)
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
            ?: return@withContext Lang.str(context, R.string.print_no_bluetooth)
        if (!adapter.isEnabled) return@withContext Lang.str(context, R.string.print_bluetooth_off)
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
            Lang.str(context, R.string.print_no_answer)
        } catch (error: SecurityException) {
            Lang.str(context, R.string.print_allow_bluetooth)
        } catch (error: IllegalArgumentException) {
            Lang.str(context, R.string.print_choose_again)
        }
    }

    /** Android's own print screen, for a Wi-Fi or USB printer, or to save a PDF. */
    fun printSystem(context: Context, m: Movement, store: StoreInfo, header: Header, signature: (String) -> ByteArray?) {
        val manager = context.getSystemService(PrintManager::class.java) ?: return
        manager.print(m.slipNo, PdfSlip(context, m, parts(m, store, header, false, signature)), PrintAttributes.Builder()
            .setMediaSize(PrintAttributes.MediaSize.ISO_A6).setColorMode(PrintAttributes.COLOR_MODE_MONOCHROME).build())
    }

    private class PdfSlip(private val context: Context, private val m: Movement, private val parts: List<Part>) : PrintDocumentAdapter() {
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

        /** A6 page drawn in a 260-unit wide space, the same parts as the thermal slip. */
        private fun draw(canvas: Canvas, width: Float) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
            val regular = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            val bold = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            val scale = width / 260f
            canvas.save()
            canvas.scale(scale, scale)
            var y = 14f
            fun text(value: String, x: Float, size: Float, face: Typeface, center: Boolean = false) {
                paint.textSize = size; paint.typeface = face
                paint.textAlign = if (center) Paint.Align.CENTER else Paint.Align.LEFT
                canvas.drawText(value, if (center) 130f else x, y, paint)
                paint.textAlign = Paint.Align.LEFT
            }
            for (part in parts) {
                when (part) {
                    is Part.Heading -> { y += if (part.big) 14f else 10f; text(part.text, 0f, if (part.big) 13f else 10f, bold, center = true); y += 3f }
                    is Part.Plain -> { y += 10f; text(part.text, 8f, 7.5f, regular, center = part.center) }
                    is Part.Line -> { y += 10f; text(part.label, 8f, 7.5f, bold); text(part.value, if (part.label.isEmpty()) 16f else 100f, 7.5f, regular) }
                    is Part.Items -> part.rows.forEachIndexed { i, row ->
                        y += 11f
                        val face = if (i == 0) bold else regular
                        text(row[0], 8f, 8f, face); text(row[1], 150f, 8f, face); text(row[2], 200f, 8f, face)
                    }
                    is Part.SignOff -> {
                        y += 12f; text(part.heading, 8f, 8f, bold)
                        y += 10f; text("Name: ${part.name.ifBlank { "-" }}${if (part.title.isNotBlank()) "   Designation: ${part.title}" else ""}", 8f, 7.5f, regular)
                        val picture = part.png?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                        if (picture != null) {
                            val h = 36f
                            val w = minOf(180f, h * picture.width / picture.height)
                            canvas.drawBitmap(picture, Rect(0, 0, picture.width, picture.height), RectF(8f, y + 3f, 8f + w, y + 3f + h), paint)
                            y += h + 3f
                        } else {
                            y += 10f; text(if (part.signed) "Signature: signed on the tablet" else "Signature: ______________________", 8f, 7.5f, regular)
                        }
                        y += 10f; text("Date: ${part.date}", 8f, 7.5f, regular)
                    }
                    Part.Rule -> { y += 6f; paint.strokeWidth = 0.5f; canvas.drawLine(8f, y, 252f, y, paint) }
                }
            }
            canvas.restore()
        }
    }
}
