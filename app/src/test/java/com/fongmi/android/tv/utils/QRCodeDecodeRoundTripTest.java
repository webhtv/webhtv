package com.fongmi.android.tv.utils;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.common.HybridBinarizer;

import org.junit.Test;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * 通过生产代码 QRCode.computeSpec + QRCode.renderToPainter 直接驱动渲染管线，
 * 光栅化到像素缓冲后经 ZXing 解码器验证标准 URL、中文参数及不同尺寸的往返可识别性。
 */
public class QRCodeDecodeRoundTripTest {

    private static final int BLACK = 0xFF000000;
    private static final int WHITE = 0xFFFFFFFF;

    @Test
    public void standardUrlsDecodeFromProductionPipeline() throws Exception {
        for (String content : new String[]{
                "http://192.168.0.229:9978",
                "http://192.168.1.100:9978/m",
                "https://10.0.0.2:9979/manage?token=abc&name=%E6%B5%8B%E8%AF%95",
                "http://172.16.8.15:9978/path/with/中文参数?foo=bar"
        }) {
            for (int sizePx : new int[]{160, 320, 480}) {
                QRCode.RenderSpec spec = QRCode.computeSpec(content, sizePx, 0);
                assertTrue("quiet zone must be >= 4 modules", spec.margin >= 4);
                int[] pixels = renderToPixels(spec, BLACK, WHITE);
                assertEquals(WHITE, pixels[0]);
                assertEquals(content, decode(pixels, spec.width));
            }
        }
    }

    @Test
    public void invertedPolarityFailsWhileStandardPolarityDecodes() throws Exception {
        String content = "http://192.168.50.10:9978/m";
        QRCode.RenderSpec spec = QRCode.computeSpec(content, 240, 1);
        int[] standard = renderToPixels(spec, BLACK, WHITE);
        assertEquals(content, decode(standard, spec.width));

        int[] inverted = renderToPixels(spec, WHITE, BLACK);
        boolean decodedInverted = false;
        try {
            decodedInverted = content.equals(decode(inverted, spec.width));
        } catch (Exception ignored) {
        }
        assertEquals(false, decodedInverted);
    }

    private static int[] renderToPixels(QRCode.RenderSpec spec, int fg, int bg) {
        int w = spec.width;
        int[] buffer = new int[w * w];
        QRCode.renderToPainter(spec, fg, bg, new QRCode.SurfacePainter() {
            @Override
            public void fillRect(int left, int top, int right, int bottom, int color) {
                for (int y = Math.max(0, top); y < Math.min(w, bottom); y++) {
                    for (int x = Math.max(0, left); x < Math.min(w, right); x++) {
                        buffer[y * w + x] = color;
                    }
                }
            }

            @Override
            public void drawCircle(float cx, float cy, float radius, int color) {
                float r2 = radius * radius;
                int x0 = Math.max(0, (int) Math.floor(cx - radius));
                int x1 = Math.min(w - 1, (int) Math.ceil(cx + radius));
                int y0 = Math.max(0, (int) Math.floor(cy - radius));
                int y1 = Math.min(w - 1, (int) Math.ceil(cy + radius));
                for (int y = y0; y <= y1; y++) {
                    for (int x = x0; x <= x1; x++) {
                        float dx = (x + 0.5f) - cx;
                        float dy = (y + 0.5f) - cy;
                        if (dx * dx + dy * dy <= r2) buffer[y * w + x] = color;
                    }
                }
            }

            @Override
            public void drawRoundRect(float left, float top, float right, float bottom, float rx, float ry, int color) {
                int x0 = Math.max(0, Math.round(left));
                int x1 = Math.min(w, Math.round(right));
                int y0 = Math.max(0, Math.round(top));
                int y1 = Math.min(w, Math.round(bottom));
                for (int y = y0; y < y1; y++) {
                    for (int x = x0; x < x1; x++) {
                        buffer[y * w + x] = color;
                    }
                }
            }
        });
        return buffer;
    }

    private static String decode(int[] pixels, int width) throws Exception {
        RGBLuminanceSource source = new RGBLuminanceSource(width, width, pixels);
        BinaryBitmap binary = new BinaryBitmap(new HybridBinarizer(source));
        Map<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);
        hints.put(DecodeHintType.POSSIBLE_FORMATS, Collections.singletonList(BarcodeFormat.QR_CODE));
        hints.put(DecodeHintType.CHARACTER_SET, "UTF-8");
        Result result = new MultiFormatReader().decode(binary, hints);
        return result.getText();
    }
}
