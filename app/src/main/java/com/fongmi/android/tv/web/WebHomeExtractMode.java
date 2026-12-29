package com.fongmi.android.tv.web;

import android.text.TextUtils;

import com.github.catvod.utils.Prefers;

/**
 * 网址站「网页 / 原生列表」两态的记忆（按站点记，不搞全局开关）。
 *
 * <p>三种状态：
 * <ul>
 *   <li>{@code want}：用户希望这个站用原生列表（默认 true，即抽取优先）；</li>
 *   <li>{@code failed}：这个站最近一次取值没成，进站直接留在网页，不再白等一次请求。
 *   这条记忆跟着数据源（XBPQ.jar）的版本走 —— jar 换了旧结论不再作数，自动重试一次；</li>
 *   <li>用户手动切到网页，就是把 {@code want} 置 false —— 切回来还是网页，不回首页。</li>
 * </ul>
 */
public final class WebHomeExtractMode {

    private WebHomeExtractMode() {
    }

    private static String wantKey(String siteKey) {
        return "webhome_extract_want_" + (siteKey == null ? "" : siteKey);
    }

    private static String failedKey(String siteKey) {
        return "webhome_extract_failed_" + (siteKey == null ? "" : siteKey);
    }

    private static String viewKey(String siteKey) {
        return "webhome_extract_view_" + (siteKey == null ? "" : siteKey);
    }

    /**
     * 这个站最后停在哪个视图：{@code "web"} / {@code "native"}，空串表示用户还没选过。
     * 只记「实际停留过」的视图 —— 自动抽成原生算 native，手动切回网页算 web。
     */
    public static String lastView(String siteKey) {
        if (TextUtils.isEmpty(siteKey)) return "";
        return Prefers.getString(viewKey(siteKey), "");
    }

    /**
     * 这个站是否该先尝试抽成原生列表。
     *
     * <p>判据顺序：失败记忆 → 最后停留的视图 → 旧 want 键（默认 true）。
     * 用户手动切回网页后，下次进站就不再自动尝试回列表：有些站的原生列表不理想、
     * 或者进去播不了又回不到网页，每次进站都被自动拽回原生很折磨。
     */
    public static boolean wantNative(String siteKey) {
        if (TextUtils.isEmpty(siteKey)) return false;
        if (failed(siteKey)) return false;
        String view = lastView(siteKey);
        if (TextUtils.equals(view, "web")) return false;
        if (TextUtils.equals(view, "native")) return true;
        return Prefers.getBoolean(wantKey(siteKey), true);
    }

    public static void setWantNative(String siteKey, boolean value) {
        if (TextUtils.isEmpty(siteKey)) return;
        Prefers.put(wantKey(siteKey), value);
        Prefers.put(viewKey(siteKey), value ? "native" : "web");
        if (value) setFailed(siteKey, false);
    }

    /** 失败记忆里存的是「哪个版本的抽取脚本抽不成」，版本变了就当作没失败过。 */
    public static boolean failed(String siteKey) {
        if (TextUtils.isEmpty(siteKey)) return false;
        String at = Prefers.getString(failedKey(siteKey), "");
        return !TextUtils.isEmpty(at) && TextUtils.equals(at, XbpqBridge.version());
    }

    public static void setFailed(String siteKey, boolean value) {
        if (TextUtils.isEmpty(siteKey)) return;
        Prefers.put(failedKey(siteKey), value ? XbpqBridge.version() : "");
    }

    /** 抽取成功：清掉「失败」记忆，用户下次进站仍按 {@code want} 走。 */
    public static void markUsable(String siteKey) {
        setFailed(siteKey, false);
    }

    /** 抽取失败：记下来，免得每次进站都等一遍预算。 */
    public static void markFailed(String siteKey) {
        setFailed(siteKey, true);
    }

    /**
     * 手动重试抽取：只清掉「抽不成」记忆，不动用户选的两态（want 保持原样）。
     *
     * <p>失败记忆的失效条件是「数据源版本变了」，jar 不换就一直作数；清缓存也清不到它
     * （它在 SharedPreferences 里，不在缓存目录）。所以给用户一个显式的单站重试入口。
     */
    public static void clearFailed(String siteKey) {
        if (TextUtils.isEmpty(siteKey)) return;
        Prefers.put(failedKey(siteKey), "");
    }

    /** 调试/排查用：清空这个站的两态记忆。 */
    public static void reset(String siteKey) {
        if (TextUtils.isEmpty(siteKey)) return;
        Prefers.put(wantKey(siteKey), true);
        Prefers.put(viewKey(siteKey), "");
        Prefers.put(failedKey(siteKey), false);
    }
}
