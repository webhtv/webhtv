package com.fongmi.android.tv;

import java.util.concurrent.TimeUnit;

public class Constant {

    public static final long INTERVAL_SEEK = TimeUnit.SECONDS.toMillis(10);
    public static final long INTERVAL_HIDE = TimeUnit.SECONDS.toMillis(5);
    public static final long TIMEOUT_VOD = TimeUnit.SECONDS.toMillis(30);
    /**
     * 海阔小程序源的单次请求时限。
     *
     * <p>海阔本体没有「页面级超时」：脚本里几个 request 串起来跑多久都行，用户自己等。
     * 宿主这边给所有源挂了 30 秒看门狗，到点 cancel(true) 中断线程，okhttp 会抛
     * InterruptedIOException，fetch 按规定返回空串，脚本拿到空 html 继续往下解析就崩
     * （「岛」首页三条请求 8.4s + 5.4s + 2.2s 就压线）。所以海阔源单独放宽到 120 秒，
     * 与本体「脚本跑完为止」对齐；用户仍可用返回键/切换源取消。
     */
    public static final long TIMEOUT_HIKER = TimeUnit.SECONDS.toMillis(120);

    /** 按源 key 取点播请求时限：海阔小程序源用 {@link #TIMEOUT_HIKER}，其余保持 30 秒。 */
    public static long timeoutOf(String siteKey) {
        return timeoutOf(siteKey, TIMEOUT_VOD);
    }

    /** 同上，但给了「非海阔源」时要用的时限（搜索、详情等各有自己的默认值）。 */
    public static long timeoutOf(String siteKey, long defaultMs) {
        return siteKey != null && siteKey.startsWith("HIKER_") ? Math.max(TIMEOUT_HIKER, defaultMs) : defaultMs;
    }

    public static final long TIMEOUT_LIVE = TimeUnit.SECONDS.toMillis(30);
    public static final long TIMEOUT_EPG = TimeUnit.SECONDS.toMillis(5);
    public static final long TIMEOUT_XML = TimeUnit.SECONDS.toMillis(15);
    public static final long TIMEOUT_PLAY = TimeUnit.SECONDS.toMillis(15);
    public static final long TIMEOUT_SYNC = TimeUnit.SECONDS.toMillis(2);
    public static final long TIMEOUT_SYNC_TRANSFER = TimeUnit.MINUTES.toMillis(10);
    public static final long TIMEOUT_SEARCH = TimeUnit.SECONDS.toMillis(30);
    public static final long TIMEOUT_PARSE_DEF = TimeUnit.SECONDS.toMillis(15);
    /** 超级解析需要按顺序给多个 Web 解析器单独机会。 */
    public static final long TIMEOUT_PARSE_SUPER = TimeUnit.SECONDS.toMillis(90);
    /** Web 解析页通常还要加载 iframe/WASM/播放器接口，不能与 JSON 请求共用 15 秒。 */
    public static final long TIMEOUT_PARSE_WEB = TimeUnit.SECONDS.toMillis(30);
    public static final long TIMEOUT_PARSE_LIVE = TimeUnit.SECONDS.toMillis(10);
    public static long getOpEdLimit(long duration) {
        if (duration < TimeUnit.MINUTES.toMillis(15)) return TimeUnit.MINUTES.toMillis(3);
        if (duration < TimeUnit.MINUTES.toMillis(30)) return TimeUnit.MINUTES.toMillis(6);
        return TimeUnit.MINUTES.toMillis(10);
    }
}
