package lk.assetengineering.fuel_comsumption_tracker;

import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.widget.ImageView;
import android.widget.LinearLayout;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import com.journeyapps.barcodescanner.BarcodeEncoder;
import com.journeyapps.barcodescanner.ScanOptions;

import java.util.List;
import java.util.Collections;

final class AssetQr {
    private static final String PREFIX = "ASSET-FUEL:";

    private AssetQr() {}

    static ScanOptions options() {
        return new ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                .setPrompt("Scan the vehicle or machine QR label").setOrientationLocked(false)
                .setBeepEnabled(false);
    }

    static FuelStore.Asset find(List<FuelStore.Asset> assets, String contents) {
        if (contents == null) return null;
        String label = contents.trim();
        if (label.regionMatches(true, 0, PREFIX, 0, PREFIX.length())) {
            label = label.substring(PREFIX.length()).trim();
        }
        if (label.isEmpty()) return null;
        for (FuelStore.Asset asset : assets) {
            if (asset.label.equalsIgnoreCase(label)) return asset;
        }
        return null;
    }

    static Bitmap encodeLabel(FuelStore.Asset asset) throws WriterException {
        return new BarcodeEncoder().encodeBitmap(PREFIX + asset.label, BarcodeFormat.QR_CODE, 500, 500,
                Collections.singletonMap(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.H));
    }

    static void showLabel(FuelActivity activity, FuelStore.Asset asset) {
        try {
            Bitmap qr = encodeLabel(asset);
            ImageView picture = new ImageView(activity);
            picture.setContentDescription("QR label for " + asset.label);
            picture.setScaleType(ImageView.ScaleType.FIT_CENTER);
            picture.setImageBitmap(qr);
            picture.setLayoutParams(new LinearLayout.LayoutParams(-1, activity.dp(240)));
            LinearLayout content = activity.column();
            content.addView(picture);
            new AlertDialog.Builder(activity).setTitle(asset.label).setView(content)
                    .setPositiveButton("Close", null).show();
        } catch (WriterException error) {
            activity.notifyUser("Could not create a QR label for this asset.");
        }
    }
}
