package com.fongmi.android.tv.playback.vod.isolation;

import android.app.Application;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.Process;
import android.os.RemoteException;

import com.fongmi.android.tv.playback.origin.OriginStorageContext;
import com.fongmi.chaquo.Loader;
import com.github.catvod.Init;
import com.github.catvod.Proxy;
import com.github.catvod.utils.Path;

import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Private worker for validating the Python runtime boundary. */
public final class VodResolveService extends Service {
    public static final int RESOLVE = 1;
    static final int PROGRESS = 2;

    static String stageName(int stage) {
        return switch (stage) {
            case 1 -> "runtime";
            case 2 -> "snapshot";
            case 3 -> "initializing";
            case 4 -> "player";
            default -> null;
        };
    }
    private static final int MAX_SCRIPT = 128 * 1024;
    private static final int MAX_RESULT = 64 * 1024;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Messenger entry = new Messenger(new Handler(Looper.getMainLooper(), this::offer));
    private boolean used;
    private volatile VodResolveBridge bridge;

    public static boolean isWorkerProcess(Context context) {
        return (context.getPackageName() + ":vod_preload").equals(processName());
    }

    private static String processName() {
        if (Build.VERSION.SDK_INT >= 28) return Application.getProcessName();
        try (var input = new FileInputStream("/proc/self/cmdline")) {
            byte[] buffer = new byte[256];
            int count = input.read(buffer);
            if (count > 0) return new String(buffer, 0, count, StandardCharsets.UTF_8).split("\u0000", 2)[0];
        } catch (Exception ignored) { }
        return "";
    }

    @Override public IBinder onBind(Intent intent) {
        return isWorkerProcess(this) ? entry.getBinder() : null;
    }

    private boolean offer(Message message) {
        if (message.what != RESOLVE || message.sendingUid != Process.myUid() || message.replyTo == null) return true;
        Messenger reply = message.replyTo;
        var args = message.getData();
        byte[] script = args.getByteArray("script");
        String lease = args.getString("lease", "");
        String site = args.getString("site", "");
        String extend = args.getString("extend", "");
        String flag = args.getString("flag", "");
        String episode = args.getString("episode", "");
        List<String> vipFlags = args.getStringArrayList("vip");
        boolean bypassLocalProxyRewrite = args.getBoolean("bypassLocalProxyRewrite", false);
        if (used || script == null || script.length == 0 || script.length > MAX_SCRIPT
                || !validLease(lease) || site.isEmpty() || site.length() > 256 || flag.length() > 256 || episode.length() > 4096 || extend.length() > 16 * 1024
                || vipFlags == null || vipFlags.size() > 64 || vipFlags.stream().anyMatch(item -> item == null || item.length() > 256)) {
            Bundle rejected = error("request-rejected");
            if (validLease(lease)) rejected.putString("lease", lease);
            reply(reply, rejected);
            return true;
        }
        used = true;
        worker.execute(() -> resolve(reply, lease, script, site, extend, flag, episode, vipFlags, bypassLocalProxyRewrite));
        return true;
    }

    private static boolean validLease(String input) {
        try { return UUID.fromString(input).toString().equals(input); }
        catch (IllegalArgumentException invalid) { return false; }
    }

    private void resolve(Messenger remote, String lease, byte[] script, String site, String extend,
                         String flag, String episode, List<String> flags, boolean bypassLocalProxyRewrite) {
        Bundle result;
        var server = new VodResolveBridge(lease);
        bridge = server;
        try {
            var context = new OriginStorageContext(this, lease);
            Init.set(context);
            Path.setRootOverride(context.root());
            server.start(3_000, true);
            Proxy.setLoopbackLease(server.getListeningPort(), lease);
            progress(remote, lease, 1);
            var loader = new Loader();
            progress(remote, lease, 2);
            var spider = loader.initSnapshot(script, site, extend, selected -> {
                server.use(selected);
                progress(remote, lease, 3);
            });
            progress(remote, lease, 4);
            String raw = spider.playerContentForPreload(flag, episode, flags, bypassLocalProxyRewrite);
            if (raw == null || raw.length() > MAX_RESULT) throw new IllegalStateException("invalid result");
            result = new Bundle();
            result.putString("raw", raw);
            result.putInt("pid", Process.myPid());
            result.putInt("port", server.getListeningPort());
        } catch (Exception | LinkageError rejected) {
            result = error(rejected.getClass().getSimpleName());
        } finally {
            server.stop();
            bridge = null;
        }
        result.putString("lease", lease);
        reply(remote, result);
    }

    static void deleteLease(Context context, String lease) {
        if (!validLease(lease)) return;
        var parent = new java.io.File(context.getNoBackupFilesDir(), "origin");
        var root = new java.io.File(parent, lease);
        try {
            java.io.File expected = new java.io.File(parent.getCanonicalFile(), lease);
            if (!root.getCanonicalFile().equals(expected)) return;
            deleteTree(expected, expected.getPath() + java.io.File.separator);
        } catch (java.io.IOException | SecurityException ignored) { }
    }

    private static void deleteTree(java.io.File file, String rootPrefix) throws java.io.IOException {
        if (!file.getCanonicalPath().startsWith(rootPrefix) && !(file.getCanonicalPath() + java.io.File.separator).equals(rootPrefix)) return;
        if (file.isDirectory() && file.getCanonicalFile().equals(file.getAbsoluteFile())) {
            java.io.File[] children = file.listFiles();
            if (children != null) for (java.io.File child : children) deleteTree(child, rootPrefix);
        }
        file.delete();
    }

    private static Bundle error(String reason) {
        Bundle reply = new Bundle();
        reply.putString("error", reason);
        return reply;
    }

    private static void progress(Messenger remote, String lease, int stage) {
        Message message = Message.obtain(null, PROGRESS);
        message.getData().putString("lease", lease);
        message.getData().putInt("stage", stage);
        try { remote.send(message); } catch (RemoteException callerGone) { }
    }

    private static void reply(Messenger remote, Bundle data) {
        Message message = Message.obtain(null, RESOLVE);
        message.setData(data);
        try { remote.send(message); } catch (RemoteException callerGone) { }
    }

    @Override public void onDestroy() {
        VodResolveBridge active = bridge;
        if (active != null) active.stop();
        worker.shutdownNow();
        super.onDestroy();
        if (isWorkerProcess(this)) Process.killProcess(Process.myPid());
    }
}
