package com.fongmi.android.tv.server.webplayer;

import android.content.Context;
import android.os.ParcelFileDescriptor;

import com.fongmi.android.tv.player.TrickplayNative;

import java.io.IOException;
import java.io.InputStream;

/**
 * 直播间里 http 承载 RTP 的地址（/rtp/239.x.x.x:8008）浏览器解不了，
 * 这里把它转成 MPEG-TS 交给网页端。只重封装、不转码，单路输出。
 */
public final class LiveRemux {

    private static Boolean ready;

    private LiveRemux() {
    }

    public static synchronized boolean ensureReady(Context context) {
        if (ready != null) return ready;
        try {
            if (!TrickplayNative.ensureLoaded(context)) {
                ready = false;
                return false;
            }
            ready = LiveRemuxNative.nativeSetup(TrickplayNative.libDir());
        } catch (Throwable e) {
            ready = false;
        }
        return ready;
    }

    /** 返回一段 TS 的 InputStream；失败抛 IOException（原因来自 native 的 ffmpeg 错误）。 */
    public static InputStream open(Context context, String url, String[] headers) throws IOException {
        if (!ensureReady(context)) throw new IOException("手机端转封装不可用（FFmpeg 未能加载）");
        ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
        long handle = 0;
        try {
            int writeFd = pipe[1].detachFd();
            handle = LiveRemuxNative.nativeStart(url, writeFd, headers);
            if (handle == 0) throw new IOException(LiveRemuxNative.nativeLastError());
        } catch (Throwable e) {
            try { pipe[0].close(); } catch (Throwable ignored) { }
            try { pipe[1].close(); } catch (Throwable ignored) { }
            if (e instanceof IOException) throw (IOException) e;
            throw new IOException(e.getMessage() == null ? "直播转封装启动失败" : e.getMessage());
        }
        return new RemuxStream(pipe[0], handle);
    }

    private static final class RemuxStream extends InputStream {
        private final ParcelFileDescriptor descriptor;
        private final InputStream input;
        private final long handle;

        RemuxStream(ParcelFileDescriptor descriptor, long handle) {
            this.descriptor = descriptor;
            this.input = new ParcelFileDescriptor.AutoCloseInputStream(descriptor);
            this.handle = handle;
        }

        @Override
        public int read() throws IOException {
            return input.read();
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            return input.read(buffer, offset, length);
        }

        @Override
        public void close() throws IOException {
            // 先关读端：native 写管道会立刻拿到 EPIPE 退出，否则写满 64K 后 join 会卡死。
            try { input.close(); } catch (Throwable ignored) { }
            try { descriptor.close(); } catch (Throwable ignored) { }
            try { LiveRemuxNative.nativeStop(handle); } catch (Throwable ignored) { }
        }
    }
}
