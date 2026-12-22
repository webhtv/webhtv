package com.fongmi.android.tv.setting;

import android.net.Uri;
import android.graphics.Typeface;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media3.ui.danmaku.DanmakuConfig;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.player.danmaku.DanmakuFonts;
import com.fongmi.android.tv.utils.Util;
import com.fongmi.android.tv.utils.Task;
import android.os.SystemClock;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Future;
import java.util.function.BiConsumer;
import com.github.catvod.utils.Prefers;

public class DanmakuSetting {

    private static final Object FONT_LOCK = new Object();
    private static final CopyOnWriteArrayList<BiConsumer<String, Typeface>> FONT_LISTENERS = new CopyOnWriteArrayList<>();
    private static final long FONT_REVISION_INTERVAL_MS = 1000L;
    private static String resolvedFontKey = "";
    private static Typeface resolvedTypeface = Typeface.DEFAULT;
    private static long fontGeneration;
    private static long lastFontValidationMs = Long.MIN_VALUE;
    private static boolean fontLoading;
    private static Future<?> fontTask;

    private static final float MIN_TEXT_SCALE = 0.5f;
    private static final float MAX_TEXT_SCALE = 3.0f;
    private static final float MIN_TRANSPARENCY = 0.0f;
    private static final float MAX_TRANSPARENCY = 0.9f;
    private static final float MIN_STROKE_WIDTH_MULTIPLIER = 0.05f;
    private static final float MAX_STROKE_WIDTH_MULTIPLIER = 0.3f;
    private static final float MIN_PROJECTION_OFFSET = 0.02f;
    private static final float MAX_PROJECTION_OFFSET = 0.15f;
    private static final long MIN_DURATION_MS = 3000L;
    private static final long MAX_DURATION_MS = 15000L;
    private static final long MIN_FIXED_DURATION_MS = 2000L;
    private static final long MAX_FIXED_DURATION_MS = 10000L;
    private static final int MIN_MAX_ON_SCREEN = 10;
    private static final int MAX_MAX_ON_SCREEN = 500;
    private static final float MIN_SCROLL_AREA_RATIO = 0.1f;
    private static final float MAX_SCROLL_AREA_RATIO = 1.0f;
    private static final float MIN_SCROLL_GAP_RATIO = 0.0f;
    private static final float MAX_SCROLL_GAP_RATIO = 5.0f;
    private static final float MIN_LINE_SPACING = 1.0f;
    private static final float MAX_LINE_SPACING = 2.0f;
    private static final int MIN_MAX_SCROLL_LINES = 0;
    private static final int MAX_MAX_SCROLL_LINES = 20;
    private static final int MIN_MAX_FIXED_LINES = 0;
    private static final int MAX_MAX_FIXED_LINES = 10;
    private static final int MIN_RICH_STYLE_RATIO = 0;
    private static final int MAX_RICH_STYLE_RATIO = 100;
    private static final int DEFAULT_RICH_STYLE_RATIO = 35;

    public static boolean isLoad() {
        return Prefers.getBoolean("danmaku_load");
    }

    public static void putLoad(boolean danmakuLoad) {
        Prefers.put("danmaku_load", danmakuLoad);
        if (danmakuLoad) putShow(true);
    }

    public static boolean isAuto() {
        return Prefers.getBoolean("danmaku_auto");
    }

    public static void putAuto(boolean auto) {
        Prefers.put("danmaku_auto", auto);
    }

    public static boolean isSpiderFirst() {
        return Prefers.getBoolean("danmaku_spider_first");
    }

    public static void putSpiderFirst(boolean spiderFirst) {
        Prefers.put("danmaku_spider_first", spiderFirst);
    }

    public static String getApiUrl() {
        return Prefers.getString("danmaku_api_url", "");
    }

    public static void putApiUrl(String url) {
        Prefers.put("danmaku_api_url", url == null ? "" : url.trim());
    }

    public static boolean isShow() {
        return Prefers.getBoolean("danmaku_show", true);
    }

    public static void putShow(boolean danmakuShow) {
        Prefers.put("danmaku_show", danmakuShow);
    }

    public static float getTextScale() {
        return Math.clamp(Prefers.getFloat("danmaku_text_scale", 1f), MIN_TEXT_SCALE, MAX_TEXT_SCALE);
    }

    public static void putTextScale(float value) {
        Prefers.put("danmaku_text_scale", Math.clamp(value, MIN_TEXT_SCALE, MAX_TEXT_SCALE));
    }

    public static float getTransparency() {
        return Math.clamp(Prefers.getFloat("danmaku_transparency", 0f), MIN_TRANSPARENCY, MAX_TRANSPARENCY);
    }

    public static void putTransparency(float value) {
        Prefers.put("danmaku_transparency", Math.clamp(value, MIN_TRANSPARENCY, MAX_TRANSPARENCY));
    }

    public static boolean isTextBold() {
        return Prefers.getBoolean("danmaku_text_bold");
    }

    public static void putTextBold(boolean value) {
        Prefers.put("danmaku_text_bold", value);
    }

    public static int getStyleMode() {
        return Prefers.getInt("danmaku_style_mode", DanmakuConfig.STYLE_STROKE);
    }

    public static void putStyleMode(int value) {
        Prefers.put("danmaku_style_mode", value);
    }

    public static int getColorMode() {
        return Prefers.getInt("danmaku_color_mode", DanmakuConfig.COLOR_MODE_DEFAULT);
    }

    public static void putColorMode(int value) {
        Prefers.put("danmaku_color_mode", value);
    }

    public static boolean isRichStyleEnabled() {
        return Prefers.getBoolean("danmaku_rich_style_enabled", false);
    }

    public static void putRichStyleEnabled(boolean value) {
        Prefers.put("danmaku_rich_style_enabled", value);
    }

    public static int getRichStyleStrength() {
        return Math.clamp(Prefers.getInt("danmaku_rich_style_strength", DanmakuConfig.RICH_STRENGTH_LOCAL_MOTION), DanmakuConfig.RICH_STRENGTH_STATIC, DanmakuConfig.RICH_STRENGTH_ENHANCED);
    }

    public static void putRichStyleStrength(int value) {
        Prefers.put("danmaku_rich_style_strength", Math.clamp(value, DanmakuConfig.RICH_STRENGTH_STATIC, DanmakuConfig.RICH_STRENGTH_ENHANCED));
    }

    public static int getRichStyleRatio() {
        return Math.clamp(Prefers.getInt("danmaku_rich_style_ratio", DEFAULT_RICH_STYLE_RATIO), MIN_RICH_STYLE_RATIO, MAX_RICH_STYLE_RATIO);
    }

    public static void putRichStyleRatio(int value) {
        Prefers.put("danmaku_rich_style_ratio", Math.clamp(value, MIN_RICH_STYLE_RATIO, MAX_RICH_STYLE_RATIO));
    }

    public static float getShadowTransparency() {
        return Math.clamp(Prefers.getFloat("danmaku_shadow_transparency", 0.1f), MIN_TRANSPARENCY, MAX_TRANSPARENCY);
    }

    public static void putShadowTransparency(float value) {
        Prefers.put("danmaku_shadow_transparency", Math.clamp(value, MIN_TRANSPARENCY, MAX_TRANSPARENCY));
    }

    public static float getStrokeWidthMultiplier() {
        return Math.clamp(Prefers.getFloat("danmaku_stroke_width_multiplier", 0.12f), MIN_STROKE_WIDTH_MULTIPLIER, MAX_STROKE_WIDTH_MULTIPLIER);
    }

    public static void putStrokeWidthMultiplier(float value) {
        Prefers.put("danmaku_stroke_width_multiplier", Math.clamp(value, MIN_STROKE_WIDTH_MULTIPLIER, MAX_STROKE_WIDTH_MULTIPLIER));
    }

    public static float getProjectionOffsetX() {
        return Math.clamp(Prefers.getFloat("danmaku_projection_offset_x", 0.08f), MIN_PROJECTION_OFFSET, MAX_PROJECTION_OFFSET);
    }

    public static void putProjectionOffsetX(float value) {
        Prefers.put("danmaku_projection_offset_x", Math.clamp(value, MIN_PROJECTION_OFFSET, MAX_PROJECTION_OFFSET));
    }

    public static float getProjectionOffsetY() {
        return Math.clamp(Prefers.getFloat("danmaku_projection_offset_y", 0.08f), MIN_PROJECTION_OFFSET, MAX_PROJECTION_OFFSET);
    }

    public static void putProjectionOffsetY(float value) {
        Prefers.put("danmaku_projection_offset_y", Math.clamp(value, MIN_PROJECTION_OFFSET, MAX_PROJECTION_OFFSET));
    }

    public static float getProjectionTransparency() {
        return Math.clamp(Prefers.getFloat("danmaku_projection_transparency", 0.2f), MIN_TRANSPARENCY, MAX_TRANSPARENCY);
    }

    public static void putProjectionTransparency(float value) {
        Prefers.put("danmaku_projection_transparency", Math.clamp(value, MIN_TRANSPARENCY, MAX_TRANSPARENCY));
    }

    public static long getDurationMs() {
        return Math.clamp(Prefers.getLong("danmaku_duration", 8000L), MIN_DURATION_MS, MAX_DURATION_MS);
    }

    public static void putDurationMs(long value) {
        Prefers.put("danmaku_duration", Math.clamp(value, MIN_DURATION_MS, MAX_DURATION_MS));
    }

    public static long getFixedDurationMs() {
        return Math.clamp(Prefers.getLong("danmaku_fixed_duration", 5000L), MIN_FIXED_DURATION_MS, MAX_FIXED_DURATION_MS);
    }

    public static void putFixedDurationMs(long value) {
        Prefers.put("danmaku_fixed_duration", Math.clamp(value, MIN_FIXED_DURATION_MS, MAX_FIXED_DURATION_MS));
    }

    public static String getFontKey() {
        return Prefers.getString("danmaku_font", "");
    }

    public static void putFontKey(@Nullable String key) {
        String value = key == null ? "" : key.trim();
        Prefers.put("danmaku_font", value);
        synchronized (FONT_LOCK) {
            if (fontTask != null) fontTask.cancel(true);
            fontGeneration++;
            resolvedFontKey = value;
            resolvedTypeface = Typeface.DEFAULT;
            lastFontValidationMs = Long.MIN_VALUE;
            fontLoading = false;
        }
        Typeface face = getTypeface();
        postFontTypeface(value, face, currentFontGeneration());
    }

    @NonNull
    public static Typeface getTypeface() {
        String key = getFontKey();
        synchronized (FONT_LOCK) {
            if (!resolvedFontKey.equals(key)) {
                if (fontTask != null) fontTask.cancel(true);
                fontGeneration++;
                resolvedFontKey = key;
                resolvedTypeface = Typeface.DEFAULT;
                fontLoading = false;
                lastFontValidationMs = Long.MIN_VALUE;
            }
            if (key.isEmpty()) return Typeface.DEFAULT;
            long now = SystemClock.elapsedRealtime();
            if (!fontLoading && (lastFontValidationMs == Long.MIN_VALUE || now - lastFontValidationMs >= FONT_REVISION_INTERVAL_MS)) {
                fontLoading = true;
                lastFontValidationMs = now;
                long token = fontGeneration;
                fontTask = Task.submit(() -> resolveFontTypeface(key, token));
            }
            return resolvedTypeface;
        }
    }

    public static void addFontTypefaceListener(BiConsumer<String, Typeface> listener) {
        if (listener == null || !FONT_LISTENERS.addIfAbsent(listener)) return;
        String key = getFontKey();
        getTypeface();
        long token = currentFontGeneration();
        App.post(() -> {
            Typeface current = currentResolvedFont(key, token);
            if (current != null && FONT_LISTENERS.contains(listener)) listener.accept(key, current);
        });
    }

    public static void removeFontTypefaceListener(BiConsumer<String, Typeface> listener) {
        FONT_LISTENERS.remove(listener);
    }

    private static long currentFontGeneration() {
        synchronized (FONT_LOCK) { return fontGeneration; }
    }

    private static boolean isCurrentFont(String key, long token) {
        synchronized (FONT_LOCK) {
            return token == fontGeneration && resolvedFontKey.equals(key) && getFontKey().equals(key);
        }
    }

    private static void resolveFontTypeface(String key, long token) {
        Typeface face;
        try { face = DanmakuFonts.resolveTypeface(key); }
        catch (RuntimeException error) { face = Typeface.DEFAULT; }
        synchronized (FONT_LOCK) {
            if (!isCurrentFont(key, token)) return;
            resolvedTypeface = face;
            fontLoading = false;
        }
        postFontTypeface(key, face, token);
    }

    private static void postFontTypeface(String key, Typeface face, long token) {
        App.post(() -> {
            Typeface current = currentResolvedFont(key, token);
            if (current == null) return;
            for (BiConsumer<String, Typeface> listener : FONT_LISTENERS) {
                if (FONT_LISTENERS.contains(listener)) listener.accept(key, current);
            }
        });
    }

    @Nullable
    private static Typeface currentResolvedFont(String key, long token) {
        synchronized (FONT_LOCK) {
            return isCurrentFont(key, token) ? resolvedTypeface : null;
        }
    }

    public static int getMaxOnScreen() {
        return Math.clamp(Prefers.getInt("danmaku_max_on_screen", getDefaultMaxOnScreen()), MIN_MAX_ON_SCREEN, MAX_MAX_ON_SCREEN);
    }

    public static void putMaxOnScreen(int value) {
        Prefers.put("danmaku_max_on_screen", Math.clamp(value, MIN_MAX_ON_SCREEN, MAX_MAX_ON_SCREEN));
    }

    public static float getScrollAreaRatio() {
        return Math.clamp(Prefers.getFloat("danmaku_scroll_area_ratio", getDefaultScrollAreaRatio()), MIN_SCROLL_AREA_RATIO, MAX_SCROLL_AREA_RATIO);
    }

    public static void putScrollAreaRatio(float value) {
        Prefers.put("danmaku_scroll_area_ratio", Math.clamp(value, MIN_SCROLL_AREA_RATIO, MAX_SCROLL_AREA_RATIO));
    }

    public static int getDefaultMaxOnScreen() {
        return Util.isLeanback() ? 80 : 150;
    }

    public static float getDefaultScrollAreaRatio() {
        return Util.isLeanback() ? 0.42f : 0.5f;
    }

    public static int getMaxScrollLines() {
        return Math.clamp(Prefers.getInt("danmaku_max_scroll_lines", 0), MIN_MAX_SCROLL_LINES, MAX_MAX_SCROLL_LINES);
    }

    public static void putMaxScrollLines(int value) {
        Prefers.put("danmaku_max_scroll_lines", Math.clamp(value, MIN_MAX_SCROLL_LINES, MAX_MAX_SCROLL_LINES));
    }

    public static int getMaxTopLines() {
        return Math.clamp(Prefers.getInt("danmaku_max_top_lines", 0), MIN_MAX_FIXED_LINES, MAX_MAX_FIXED_LINES);
    }

    public static void putMaxTopLines(int value) {
        Prefers.put("danmaku_max_top_lines", Math.clamp(value, MIN_MAX_FIXED_LINES, MAX_MAX_FIXED_LINES));
    }

    public static int getMaxBottomLines() {
        return Math.clamp(Prefers.getInt("danmaku_max_bottom_lines", 0), MIN_MAX_FIXED_LINES, MAX_MAX_FIXED_LINES);
    }

    public static void putMaxBottomLines(int value) {
        Prefers.put("danmaku_max_bottom_lines", Math.clamp(value, MIN_MAX_FIXED_LINES, MAX_MAX_FIXED_LINES));
    }

    public static float getLineSpacing() {
        return Math.clamp(Prefers.getFloat("danmaku_line_spacing", 1.4f), MIN_LINE_SPACING, MAX_LINE_SPACING);
    }

    public static void putLineSpacing(float value) {
        Prefers.put("danmaku_line_spacing", Math.clamp(value, MIN_LINE_SPACING, MAX_LINE_SPACING));
    }

    public static float getScrollGapRatio() {
        return Math.clamp(Prefers.getFloat("danmaku_scroll_gap_ratio", 0f), MIN_SCROLL_GAP_RATIO, MAX_SCROLL_GAP_RATIO);
    }

    public static void putScrollGapRatio(float value) {
        Prefers.put("danmaku_scroll_gap_ratio", Math.clamp(value, MIN_SCROLL_GAP_RATIO, MAX_SCROLL_GAP_RATIO));
    }

    public static boolean isShowScroll() {
        return Prefers.getBoolean("danmaku_show_scroll", true);
    }

    public static void putShowScroll(boolean value) {
        Prefers.put("danmaku_show_scroll", value);
    }

    public static boolean isShowTop() {
        return Prefers.getBoolean("danmaku_show_top", true);
    }

    public static void putShowTop(boolean value) {
        Prefers.put("danmaku_show_top", value);
    }

    public static boolean isShowBottom() {
        return Prefers.getBoolean("danmaku_show_bottom", true);
    }

    public static void putShowBottom(boolean value) {
        Prefers.put("danmaku_show_bottom", value);
    }

    public static boolean isShowReverse() {
        return Prefers.getBoolean("danmaku_show_reverse", true);
    }

    public static void putShowReverse(boolean value) {
        Prefers.put("danmaku_show_reverse", value);
    }

    public static boolean isShowPositioned() {
        return Prefers.getBoolean("danmaku_show_positioned", true);
    }

    public static void putShowPositioned(boolean value) {
        Prefers.put("danmaku_show_positioned", value);
    }

    public static boolean isShowSubtitle() {
        return Prefers.getBoolean("danmaku_show_subtitle", true);
    }

    public static void putShowSubtitle(boolean value) {
        Prefers.put("danmaku_show_subtitle", value);
    }

    public static boolean isShowSpecial() {
        return Prefers.getBoolean("danmaku_show_special", true);
    }

    public static void putShowSpecial(boolean value) {
        Prefers.put("danmaku_show_special", value);
    }

    public static String getEffectiveApiUrl() {
        String userUrl = getApiUrl();
        if (!TextUtils.isEmpty(userUrl)) return userUrl.trim();
        String configUrl = VodConfig.get().getConfig().getDanmaku();
        return configUrl == null ? "" : configUrl.trim();
    }

    public static String getValidApiUrl() {
        String url = getEffectiveApiUrl();
        return isValidApiUrl(url) ? url : "";
    }

    public static boolean hasValidApiUrl() {
        return !TextUtils.isEmpty(getValidApiUrl());
    }

    public static boolean isValidApiUrl(String url) {
        if (TextUtils.isEmpty(url)) return false;
        try {
            Uri uri = Uri.parse(url.trim());
            String scheme = uri.getScheme();
            return ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) && !TextUtils.isEmpty(uri.getHost());
        } catch (Throwable e) {
            return false;
        }
    }

    public static void resetAppearance() {
        DanmakuConfig config = DanmakuConfig.DEFAULT;
        putTextScale(config.textScale);
        putTransparency(config.transparency);
        putTextBold(config.textBold);
        putStyleMode(config.styleMode);
        putShadowTransparency(config.shadowTransparency);
        putStrokeWidthMultiplier(config.strokeWidthMultiplier);
        putProjectionOffsetX(config.projectionOffsetXMultiplier);
        putProjectionOffsetY(config.projectionOffsetYMultiplier);
        putProjectionTransparency(config.projectionTransparency);
        putColorMode(config.colorMode);
        putRichStyleEnabled(config.richStyleEnabled);
        putRichStyleStrength(config.richStyleStrength);
        putRichStyleRatio(config.richStyleRatio);
        putFontKey("");
    }

    public static void resetTiming() {
        DanmakuConfig config = DanmakuConfig.DEFAULT;
        putDurationMs(config.durationMs);
        putFixedDurationMs(config.fixedDurationMs);
    }

    public static void resetDensity() {
        DanmakuConfig config = DanmakuConfig.DEFAULT;
        putMaxOnScreen(getDefaultMaxOnScreen());
        putScrollAreaRatio(getDefaultScrollAreaRatio());
        putScrollGapRatio(config.scrollGapRatio);
        putLineSpacing(config.lineSpacing);
        putMaxScrollLines(config.maxScrollLines);
        putMaxTopLines(config.maxTopLines);
        putMaxBottomLines(config.maxBottomLines);
    }

    public static void resetDisplay() {
        DanmakuConfig config = DanmakuConfig.DEFAULT;
        putShowScroll(config.showScroll);
        putShowTop(config.showTop);
        putShowBottom(config.showBottom);
        putShowReverse(config.showReverse);
        putShowPositioned(config.showPositioned);
        putShowSubtitle(config.showSubtitle);
        putShowSpecial(config.showSpecial);
    }

    public static DanmakuConfig getConfig() {
        return new DanmakuConfig.Builder()
                .setTextScale(getTextScale())
                .setTransparency(getTransparency())
                .setTypeface(getTypeface())
                .setTextBold(isTextBold())
                .setStyleMode(getStyleMode())
                .setShadowTransparency(getShadowTransparency())
                .setStrokeWidthMultiplier(getStrokeWidthMultiplier())
                .setProjectionOffsetXMultiplier(getProjectionOffsetX())
                .setProjectionOffsetYMultiplier(getProjectionOffsetY())
                .setProjectionTransparency(getProjectionTransparency())
                .setColorMode(getColorMode())
                .setRichStyleEnabled(isRichStyleEnabled())
                .setRichStyleStrength(getRichStyleStrength())
                .setRichStyleRatio(getRichStyleRatio())
                .setDurationMs(getDurationMs())
                .setFixedDurationMs(getFixedDurationMs())
                .setMaxOnScreen(getMaxOnScreen())
                .setScrollAreaRatio(getScrollAreaRatio())
                .setScrollGapRatio(getScrollGapRatio())
                .setLineSpacing(getLineSpacing())
                .setMaxScrollLines(getMaxScrollLines())
                .setMaxTopLines(getMaxTopLines())
                .setMaxBottomLines(getMaxBottomLines())
                .setShowScroll(isShowScroll())
                .setShowTop(isShowTop())
                .setShowBottom(isShowBottom())
                .setShowReverse(isShowReverse())
                .setShowPositioned(isShowPositioned())
                .setShowSubtitle(isShowSubtitle())
                .setShowSpecial(isShowSpecial())
                .build();
    }
}
