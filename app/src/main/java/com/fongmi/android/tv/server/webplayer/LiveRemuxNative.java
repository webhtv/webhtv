package com.fongmi.android.tv.server.webplayer;

/** 直播转封装的 native 入口：RTP-over-HTTP → MPEG-TS，输出到管道。 */
final class LiveRemuxNative {

    private LiveRemuxNative() {
    }

    static native boolean nativeSetup(String libDir);

    static native long nativeStart(String url, int fd, String[] headers);

    static native void nativeStop(long handle);

    static native String nativeLastError();
}
