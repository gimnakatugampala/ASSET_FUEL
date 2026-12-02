package lk.assetengineering.fuel_comsumption_tracker;

import android.graphics.Bitmap;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

@RunWith(AndroidJUnit4.class)
public class AssetQrTest {
    @Test
    public void generatedLabelResolvesOnlyToItsRegisteredAsset() throws Exception {
        FuelStore.Asset tipper = new FuelStore.Asset(1, "TIP-01", "Rented");
        FuelStore.Asset machine = new FuelStore.Asset(2, "EXC-07", "Company owned");
        List<FuelStore.Asset> assets = Arrays.asList(tipper, machine);
        Bitmap label = AssetQr.encodeLabel(machine);
        try {
            int width = label.getWidth();
            int height = label.getHeight();
            int[] pixels = new int[width * height];
            label.getPixels(pixels, 0, width, 0, 0, width, height);
            String contents = new QRCodeReader().decode(new BinaryBitmap(
                    new HybridBinarizer(new RGBLuminanceSource(width, height, pixels)))).getText();
            assertEquals(machine.id, AssetQr.find(assets, contents).id);
            assertEquals(tipper.id, AssetQr.find(assets, " tip-01 ").id);
            assertNull(AssetQr.find(assets, "ASSET-FUEL:UNKNOWN"));
        } finally {
            label.recycle();
        }
    }
}
