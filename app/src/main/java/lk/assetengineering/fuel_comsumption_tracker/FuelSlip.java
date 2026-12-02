package lk.assetengineering.fuel_comsumption_tracker;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.pdf.PdfDocument;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.print.PageRange;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintDocumentInfo;
import android.print.PrintJob;
import android.print.PrintManager;
import android.print.pdf.PrintedPdfDocument;

import java.io.FileOutputStream;
import java.io.IOException;

final class FuelSlip extends PrintDocumentAdapter {
    private final Context context;
    private final FuelStore.Storage storage;
    private final FuelStore.Movement movement;
    private PrintAttributes attributes;

    static PrintJob print(Context context, FuelStore.Storage storage, FuelStore.Movement movement) {
        return context.getSystemService(PrintManager.class).print(movement.slip(),
                new FuelSlip(context, storage, movement), new PrintAttributes.Builder()
                        .setMediaSize(PrintAttributes.MediaSize.ISO_A5)
                        .setColorMode(PrintAttributes.COLOR_MODE_MONOCHROME)
                        .build());
    }

    private FuelSlip(Context context, FuelStore.Storage storage, FuelStore.Movement movement) {
        this.context = context;
        this.storage = storage;
        this.movement = movement;
    }

    @Override
    public void onLayout(PrintAttributes oldAttributes, PrintAttributes newAttributes,
                         CancellationSignal cancellation, LayoutResultCallback callback,
                         Bundle extras) {
        if (cancellation.isCanceled()) {
            callback.onLayoutCancelled();
            return;
        }
        attributes = newAttributes;
        callback.onLayoutFinished(new PrintDocumentInfo.Builder(movement.slip() + ".pdf")
                .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                .setPageCount(1).build(), !newAttributes.equals(oldAttributes));
    }

    @Override
    public void onWrite(PageRange[] pages, ParcelFileDescriptor destination,
                        CancellationSignal cancellation, WriteResultCallback callback) {
        try (ParcelFileDescriptor.AutoCloseOutputStream output =
                     new ParcelFileDescriptor.AutoCloseOutputStream(destination)) {
            boolean requested = false;
            for (PageRange range : pages) {
                requested |= range.getStart() == 0;
            }
            if (cancellation.isCanceled()) {
                callback.onWriteCancelled();
                return;
            }
            if (!requested) {
                callback.onWriteFinished(new PageRange[0]);
                return;
            }
            PrintedPdfDocument document = new PrintedPdfDocument(context, attributes);
            try {
                PdfDocument.Page page = document.startPage(0);
                try {
                    draw(page.getCanvas(), document.getPageContentRect());
                } finally {
                    document.finishPage(page);
                }
                document.writeTo(output);
            } finally {
                document.close();
            }
        } catch (IOException | RuntimeException error) {
            callback.onWriteFailed("Could not prepare this fuel slip.");
            return;
        }

        if (cancellation.isCanceled()) {
            callback.onWriteCancelled();
        } else {
            callback.onWriteFinished(new PageRange[]{new PageRange(0, 0)});
        }
    }

    private void draw(Canvas canvas, Rect area) {
        canvas.save();
        canvas.translate(area.left, area.top);
        float scale = Math.min(area.width() / 350f, area.height() / 340f);
        canvas.scale(scale, scale);

        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(Color.BLACK);
        paint.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        paint.setTextSize(21);
        canvas.drawText(movement.asset == null ? "Fuel receiving note" : "Fuel issue slip", 12, 30, paint);
        paint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        line(canvas, paint, "Slip", movement.slip(), 59);
        line(canvas, paint, "Date and time", MainActivity.formatTime(movement.recordedAt), 81);
        line(canvas, paint, "Site", storage.site, 103);
        line(canvas, paint, "Storage", storage.name, 125);
        line(canvas, paint, "Litres", FuelStore.litres(Math.abs(movement.volume)), 147);
        int y = 169;
        if (movement.asset != null) {
            line(canvas, paint, "Vehicle or machine", movement.asset, y);
            line(canvas, paint, "Ownership", movement.ownership, y + 22);
            y += 44;
        }
        if (!movement.reference.isEmpty()) {
            line(canvas, paint, "Reference", movement.reference, y);
            y += 22;
        }
        if (!movement.reading.isEmpty()) {
            line(canvas, paint, "Odometer or hours", movement.reading, y);
            y += 22;
        }
        paint.setTextSize(11);
        canvas.drawText("Storekeeper ____________________", 12, y + 22, paint);
        canvas.drawText("Received by _____________________", 12, y + 46, paint);
        canvas.restore();
    }

    private void line(Canvas canvas, Paint paint, String label, String value, float y) {
        paint.setTextSize(11);
        canvas.drawText(label, 12, y, paint);
        float width = paint.measureText(value);
        if (width > 222) {
            paint.setTextSize(11 * 222 / width);
        }
        canvas.drawText(value, 120, y, paint);
    }
}
