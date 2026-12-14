package fr.s13d.photobackup.util;

import android.graphics.Bitmap;
import android.graphics.Color;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.EncodeHintType;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeWriter;

import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.Map;

/**
 * Pure ZXing QR code bitmap encoder and gallery-image decoder (Apache-2.0).
 */
public final class PBQrCodeHelper {

    private PBQrCodeHelper() {
    }

    @Nullable
    public static Bitmap generateQrBitmap(@NonNull final String payload, final int sizePx) {
        try {
            final Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
            hints.put(EncodeHintType.CHARACTER_SET, StandardCharsets.UTF_8.name());
            hints.put(EncodeHintType.MARGIN, 2);

            final BitMatrix matrix = new QRCodeWriter().encode(
                    payload, BarcodeFormat.QR_CODE, sizePx, sizePx, hints);
            final int w = matrix.getWidth();
            final int h = matrix.getHeight();
            final int[] pixels = new int[w * h];
            for (int y = 0; y < h; y++) {
                final int rowOffset = y * w;
                for (int x = 0; x < w; x++) {
                    pixels[rowOffset + x] = matrix.get(x, y) ? Color.BLACK : Color.WHITE;
                }
            }
            final Bitmap bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            bitmap.setPixels(pixels, 0, w, 0, 0, w, h);
            return bitmap;
        } catch (Exception e) {
            return null;
        }
    }

    @Nullable
    public static String decodeQrFromBitmap(@NonNull final Bitmap bitmap) {
        try {
            final int w = bitmap.getWidth();
            final int h = bitmap.getHeight();
            final int[] pixels = new int[w * h];
            bitmap.getPixels(pixels, 0, w, 0, 0, w, h);
            final RGBLuminanceSource source = new RGBLuminanceSource(w, h, pixels);
            final BinaryBitmap binaryBitmap = new BinaryBitmap(new HybridBinarizer(source));
            final Result result = new MultiFormatReader().decode(binaryBitmap);
            return result != null ? result.getText() : null;
        } catch (Exception e) {
            return null;
        }
    }
}
