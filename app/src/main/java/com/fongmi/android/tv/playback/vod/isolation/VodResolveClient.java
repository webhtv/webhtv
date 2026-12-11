package com.fongmi.android.tv.playback.vod.isolation;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;
import android.os.SystemClock;

import com.github.catvod.crawler.SpiderDebug;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

public final class VodResolveClient implements AutoCloseable {
    public record Request(byte[] script, String site, String extend, String flag, String episode,
                          List<String> vipFlags, boolean bypassLocalProxyRewrite) {
        public Request(byte[] script, String site, String extend, String flag, String episode, List<String> vipFlags) {
            this(script, site, extend, flag, episode, vipFlags, false);
        }
    }

    private static final long TIMEOUT_MS = 25_000;
    private static final AtomicLong IDS = new AtomicLong();
    private final long diagnosticId = IDS.incrementAndGet();
    private long startedAt;
    private String lastStage = "not_started";
    private String outcome;
    private int workerStage;

    private static final Executor BINDER = Executors.newSingleThreadExecutor();
    private final Context context;
    private final String lease = UUID.randomUUID().toString();
    private final CountDownLatch done = new CountDownLatch(1);
    private final AtomicBoolean started = new AtomicBoolean();
    private final AtomicBoolean closed = new AtomicBoolean();
    private volatile Request request;
    private volatile String result;
    private boolean bound; // Binder executor only.

    public VodResolveClient(Context context) {
        this.context = context.getApplicationContext();
    }

    private final Messenger response = new Messenger(new Handler(Looper.getMainLooper(), message -> {
        synchronized (this) {
            if (closed.get() || outcome != null || message.sendingUid != android.os.Process.myUid()
                    || !lease.equals(message.getData().getString("lease"))) return true;
            if (message.what != VodResolveService.PROGRESS && message.what != VodResolveService.RESOLVE) return true;
            if (SystemClock.elapsedRealtime() - startedAt >= TIMEOUT_MS) {
                finish("timeout");
                return true;
            }
            if (message.what == VodResolveService.PROGRESS) {
                int stage = message.getData().getInt("stage");
                String name = VodResolveService.stageName(stage);
                if (name != null && stage > workerStage) {
                    workerStage = stage;
                    progress(name);
                }
            } else if (message.what == VodResolveService.RESOLVE) {
                result = message.getData().getString("raw");
                finish(message.getData().containsKey("error") ? "worker_error"
                        : result == null ? "empty_result" : "resolved");
            }
        }
        return true;
    }));

    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder service) {
            progress("bound");
            BINDER.execute(() -> send(service));
        }

        @Override public void onServiceDisconnected(ComponentName name) { finish("worker_disconnected"); }
        @Override public void onBindingDied(ComponentName name) { finish("binding_died"); }
        @Override public void onNullBinding(ComponentName name) { finish("null_binding"); }
    };

    private synchronized void progress(String stage) {
        if (closed.get() || outcome != null) return;
        lastStage = stage;
        SpiderDebug.log("exo-next-episode", "actor=resolver request=%d phase=%s elapsedMs=%d",
                diagnosticId, stage, SystemClock.elapsedRealtime() - startedAt);
    }

    private synchronized void finish(String value) {
        if (outcome != null) return;
        outcome = value;
        SpiderDebug.log("exo-next-episode", "actor=resolver request=%d phase=finished outcome=%s lastStage=%s elapsedMs=%d",
                diagnosticId, value, lastStage, startedAt == 0 ? 0 : SystemClock.elapsedRealtime() - startedAt);
        done.countDown();
    }

    private void send(IBinder service) {
        if (closed.get()) return;
        Request task = request;
        Message message = Message.obtain(null, VodResolveService.RESOLVE);
        message.replyTo = response;
        var data = message.getData();
        data.putString("lease", lease);
        data.putByteArray("script", task.script());
        data.putString("site", task.site());
        data.putString("extend", task.extend());
        data.putString("flag", task.flag());
        data.putString("episode", task.episode());
        data.putStringArrayList("vip", new ArrayList<>(task.vipFlags()));
        data.putBoolean("bypassLocalProxyRewrite", task.bypassLocalProxyRewrite());
        try {
            service.linkToDeath(() -> VodResolveService.deleteLease(context, lease), 0);
            new Messenger(service).send(message);
        } catch (RemoteException workerGone) {
            finish("send_failed");
        }
    }

    public String resolve(Request task) throws InterruptedException {
        synchronized (this) {
            if (closed.get() || !started.compareAndSet(false, true)) return null;
            request = task;
            startedAt = SystemClock.elapsedRealtime();
            progress("binding");
        }
        BINDER.execute(() -> {
            if (closed.get()) return;
            try {
                bound = context.bindService(new Intent(context, VodResolveService.class), connection, Context.BIND_AUTO_CREATE);
            } catch (RuntimeException unavailable) {
                finish("bind_failed");
            }
            if (!bound) finish("bind_failed");
        });
        try {
            if (!done.await(TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                finish("timeout");
                return null;
            }
            synchronized (this) {
                return !closed.get() && "resolved".equals(outcome) ? result : null;
            }
        } catch (InterruptedException interrupted) {
            finish("interrupted");
            throw interrupted;
        } finally {
            close();
        }
    }

    @Override public void close() {
        synchronized (this) {
            if (!closed.compareAndSet(false, true)) return;
            if (started.get()) finish("cancelled");
            else done.countDown();
        }
        BINDER.execute(() -> {
            if (bound) {
                bound = false;
                try { context.unbindService(connection); } catch (IllegalArgumentException gone) { }
            }
        });
    }
}
