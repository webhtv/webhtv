package com.fongmi.android.tv.utils;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.MultiFormatWriter;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;

import java.util.EnumMap;
import java.util.Map;

/**
 * 二维码生成工具。
 *
 * 渲染逻辑对齐标准 QR 规范：
 * 1. 定位图案（Finder Pattern）采用 7x7 方形圆角、1:1:3:1:1 黑白比例，便于手机标准扫码器识别。
 * 2. 静区（Quiet Zone）强制至少 4 个模块。
 * 3. 按矩阵宽度整除计算模块像素并填充实心背景，保证黑白对比度与模块对齐。
 */
public class QRCode {

    private static final int FINDER_MODULES = 7;
    private static final int MIN_MARGIN = 4;

    interface SurfacePainter {
        void fillRect(int left, int top, int right, int bottom, int color);
        void drawCircle(float cx, float cy, float radius, int color);
        void drawRoundRect(float left, float top, float right, float bottom, float rx, float ry, int color);
    }

    static final class RenderSpec {
        final int width;
        final int module;
        final int offset;
        final int margin;
        final int modules;
        final int start;
        final int end;
        final BitMatrix matrix;

        RenderSpec(int width, int module, int offset, int margin, int modules, int start, int end, BitMatrix matrix) {
            this.width = width;
            this.module = module;
            this.offset = offset;
            this.margin = margin;
            this.modules = modules;
            this.start = start;
            this.end = end;
            this.matrix = matrix;
        }
    }

    public static Bitmap getBitmap(String content, int size, int margin) {
        return render(content, size, margin, Color.BLACK, Color.WHITE);
    }

    public static Bitmap getLightBitmap(String content, int size, int margin) {
        return render(content, size, margin, Color.BLACK, Color.WHITE);
    }

    private static Bitmap render(String content, int size, int margin, int foreground, int background) {
        try {
            return renderPx(content, ResUtil.dp2px(size), margin, foreground, background);
        } catch (Exception e) {
            return null;
        }
    }

    static Bitmap renderPx(String content, int targetPx, int margin, int foreground, int background) throws WriterException {
        RenderSpec spec = computeSpec(content, targetPx, margin);
        Bitmap bitmap = Bitmap.createBitmap(spec.width, spec.width, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        renderToPainter(spec, foreground, background, new SurfacePainter() {
            @Override
            public void fillRect(int left, int top, int right, int bottom, int color) {
                paint.setColor(color);
                canvas.drawRect(left, top, right, bottom, paint);
            }

            @Override
            public void drawCircle(float cx, float cy, float radius, int color) {
                paint.setColor(color);
                canvas.drawCircle(cx, cy, radius, paint);
            }

            @Override
            public void drawRoundRect(float left, float top, float right, float bottom, float rx, float ry, int color) {
                paint.setColor(color);
                canvas.drawRoundRect(left, top, right, bottom, rx, ry, paint);
            }
        });
        return bitmap;
    }

    static RenderSpec computeSpec(String content, int targetPx, int margin) throws WriterException {
        int effectiveMargin = Math.max(MIN_MARGIN, margin);
        BitMatrix matrix = encode(content, effectiveMargin);
        int width = Math.max(targetPx, matrix.getWidth());
        int module = width / matrix.getWidth();
        if (module < 1) module = 1;
        int offset = (width - matrix.getWidth() * module) / 2;
        int modules = matrix.getWidth() - 2 * effectiveMargin;
        int start = offset + effectiveMargin * module;
        int end = start + (modules - FINDER_MODULES) * module;
        return new RenderSpec(width, module, offset, effectiveMargin, modules, start, end, matrix);
    }

    static void renderToPainter(RenderSpec spec, int foreground, int background, SurfacePainter painter) {
        painter.fillRect(0, 0, spec.width, spec.width, background);
        drawDataModules(painter, spec, foreground);
        drawFinder(painter, spec.start, spec.start, spec.module, foreground, background);
        drawFinder(painter, spec.end, spec.start, spec.module, foreground, background);
        drawFinder(painter, spec.start, spec.end, spec.module, foreground, background);
    }

    private static BitMatrix encode(String content, int margin) throws WriterException {
        Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
        hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
        hints.put(EncodeHintType.MARGIN, margin);
        return new MultiFormatWriter().encode(content, BarcodeFormat.QR_CODE, 0, 0, hints);
    }

    private static void drawDataModules(SurfacePainter painter, RenderSpec spec, int foreground) {
        for (int y = spec.margin; y < spec.margin + spec.modules; y++) {
            for (int x = spec.margin; x < spec.margin + spec.modules; x++) {
                if (!spec.matrix.get(x, y) || isFinderRegion(x - spec.margin, y - spec.margin, spec.modules)) continue;
                painter.drawCircle(spec.offset + (x + 0.5f) * spec.module,
                        spec.offset + (y + 0.5f) * spec.module,
                        0.45f * spec.module, foreground);
            }
        }
    }

    private static boolean isFinderRegion(int x, int y, int modules) {
        return x < FINDER_MODULES && y < FINDER_MODULES
                || x >= modules - FINDER_MODULES && y < FINDER_MODULES
                || x < FINDER_MODULES && y >= modules - FINDER_MODULES;
    }

    private static void drawFinder(SurfacePainter painter, int left, int top, int module, int foreground, int background) {
        int right = left + FINDER_MODULES * module;
        int bottom = top + FINDER_MODULES * module;
        painter.drawRoundRect(left, top, right, bottom, 2 * module, 2 * module, foreground);
        painter.drawRoundRect(left + module, top + module, right - module, bottom - module, module, module, background);
        painter.drawRoundRect(left + 2 * module, top + 2 * module, right - 2 * module, bottom - 2 * module, module / 2f, module / 2f, foreground);
    }
}
