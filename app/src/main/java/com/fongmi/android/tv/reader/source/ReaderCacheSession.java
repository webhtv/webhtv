package com.fongmi.android.tv.reader.source;

/**
 * 整本缓存的跨界面进度。
 *
 * 缓存跑在后台线程里，缓存按钮上的进度必须能在「切走 App / 息屏后回来」时
 * 依然显示当前位置，因此进度不能只存在 Activity 的成员变量里（页面重建就丢了），
 * 这里用进程内的静态状态记录「正在缓存哪本书、已完成多少章、总共多少章」。
 */
public final class ReaderCacheSession {

    private static String bookId;
    private static int done;
    private static int total;

    private ReaderCacheSession() {
    }

    public static synchronized void start(String id, int count) {
        bookId = id;
        done = 0;
        total = Math.max(0, count);
    }

    public static synchronized void update(int finished, int count) {
        if (bookId == null) return;
        done = Math.max(0, finished);
        total = Math.max(0, count);
    }

    public static synchronized void finish() {
        bookId = null;
        done = 0;
        total = 0;
    }

    public static synchronized String runningBookId() {
        return bookId;
    }

    public static synchronized boolean isRunning() {
        return bookId != null;
    }

    public static synchronized boolean isRunning(String id) {
        return bookId != null && bookId.equals(id);
    }

    public static synchronized int done() {
        return done;
    }

    public static synchronized int total() {
        return total;
    }
}
