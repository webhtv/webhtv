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

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public final class VodResolveClient implements AutoCloseable {
    public record Request(byte[] script, String site, String extend, String flag, String episode, List<String> vipFlags) {}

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
        if (!closed.get() && message.what == VodResolveService.RESOLVE && message.sendingUid == android.os.Process.myUid()
                && lease.equals(message.getData().getString("lease"))) {
            result = message.getData().getString("raw");
            done.countDown();
        }
        return true;
    }));

    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder service) {
            BINDER.execute(() -> send(service));
        }

        @Override public void onServiceDisconnected(ComponentName name) { done.countDown(); }
        @Override public void onBindingDied(ComponentName name) { done.countDown(); }
        @Override public void onNullBinding(ComponentName name) { done.countDown(); }
    };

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
        try {
            service.linkToDeath(() -> VodResolveService.deleteLease(context, lease), 0);
            new Messenger(service).send(message);
        } catch (RemoteException workerGone) {
            done.countDown();
        }
    }

    public String resolve(Request task) throws InterruptedException {
        if (closed.get() || !started.compareAndSet(false, true)) return null;
        request = task;
        BINDER.execute(() -> {
            if (closed.get()) return;
            try {
                bound = context.bindService(new Intent(context, VodResolveService.class), connection, Context.BIND_AUTO_CREATE);
            } catch (RuntimeException unavailable) { }
            if (!bound) done.countDown();
        });
        try {
            return done.await(25, TimeUnit.SECONDS) && !closed.get() ? result : null;
        } finally {
            close();
        }
    }

    @Override public void close() {
        if (!closed.compareAndSet(false, true)) return;
        done.countDown();
        BINDER.execute(() -> {
            if (bound) {
                bound = false;
                try { context.unbindService(connection); } catch (IllegalArgumentException gone) { }
            }
        });
    }
}
