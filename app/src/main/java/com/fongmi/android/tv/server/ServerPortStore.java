package com.fongmi.android.tv.server;

import android.content.Context;

import com.github.catvod.crawler.SpiderDebug;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * 主进程实际监听端口的跨进程共享。
 * <p>
 * 只有默认进程开本地服务，辅助进程（:origin / :node / :origin_node）要用 {@code ./} 与
 * {@code clan://} 拼 http://127.0.0.1:<port> 时必须拿到同一个端口。端口在主进程
 * Application.onCreate 同步启动服务后立即写入，读方是同步读小文件（几微秒），
 * 不做轮询、不靠绑定回调，避免“服务还没起好就先用端口”的竞态。
 */
public final class ServerPortStore {

    private static final String FILE = "server-port";

    private ServerPortStore() {
    }

    public static void write(Context context, int port) {
        if (context == null || port <= 0) return;
        File target = new File(context.getFilesDir(), FILE);
        File temp = new File(context.getFilesDir(), FILE + ".tmp");
        try {
            try (FileOutputStream out = new FileOutputStream(temp)) {
                out.write(Integer.toString(port).getBytes(StandardCharsets.US_ASCII));
                out.flush();
                out.getFD().sync();
            }
            // 先写临时文件再改名：读方要么读到旧值，要么读到完整的新值，不会读到半截数字。
            if (!temp.renameTo(target)) {
                temp.delete();
                SpiderDebug.log("server", "port write rename failed port=%d", port);
            }
        } catch (Throwable e) {
            temp.delete();
            SpiderDebug.log("server", "port write failed port=%d error=%s", port, e.toString());
        }
    }

    public static void clear(Context context) {
        if (context == null) return;
        try {
            new File(context.getFilesDir(), FILE).delete();
        } catch (Throwable ignored) {
        }
    }

    public static int read(Context context) {
        if (context == null) return 0;
        File target = new File(context.getFilesDir(), FILE);
        if (!target.isFile()) return 0;
        try (FileInputStream in = new FileInputStream(target)) {
            byte[] bytes = new byte[8];
            int count = in.read(bytes);
            if (count <= 0) return 0;
            String value = new String(bytes, 0, count, StandardCharsets.US_ASCII).trim();
            int port = Integer.parseInt(value);
            return port > 0 && port <= 65535 ? port : 0;
        } catch (Throwable ignored) {
            return 0;
        }
    }
}
