package com.fongmi.android.tv.server.webplayer;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

/**
 * 网播服务的常驻保活：开启期间挂一条前台通知（状态栏可见），并持有 CPU 与 Wi-Fi 锁。
 * <p>
 * 为什么必须要有它：HTTP 服务跑在 App 主进程里，手机切到后台/息屏后系统会把进程当成
 * 普通后台进程收掉，浏览器那边正在看的片子会直接断流。前台服务 + PARTIAL_WAKE_LOCK +
 * WifiLock 是最省事也最可靠的做法（不再去请求忽略电池优化，避免多一道授权）。
 * <p>
 * 这里不负责启停 HTTP 端口——端口是全局共用的（代理、管理页、投屏都在用），
 * 真正的开与关由 {@link WebPlayerState} 配合 {@link WebPlayerApi} 的拒绝逻辑完成。
 */
public class WebPlayerService extends Service {

    private static final String CHANNEL = "web_player";
    static final int NOTIFY_ID = 0x5B12;

    /** 进程内真实状态：服务在跑才为 true。进程被杀后静态标记随进程消失，不会残留"已开启"。 */
    private static volatile boolean running;

    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;

    public static boolean isRunning() {
        return running;
    }

    public static void start(Context context) {
        try {
            running = true;
            Intent intent = new Intent(context, WebPlayerService.class);
            if (Build.VERSION.SDK_INT >= 26) ContextCompat.startForegroundService(context, intent);
            else context.startService(intent);
        } catch (Throwable e) {
            running = false;
            com.github.catvod.crawler.SpiderDebug.log("webplayer", "service start failed: %s", e.getMessage());
        }
    }

    public static void stop(Context context) {
        try {
            running = false;
            context.stopService(new Intent(context, WebPlayerService.class));
        } catch (Throwable e) {
            com.github.catvod.crawler.SpiderDebug.log("webplayer", "service stop failed: %s", e.getMessage());
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (com.fongmi.android.tv.utils.AppExitGuard.pending()) {
            running = false;
            stopSelf();
            return START_NOT_STICKY;
        }
        try {
            createChannel();
            startForeground(NOTIFY_ID, buildNotification());
            acquireLocks();
        } catch (Throwable e) {
            com.github.catvod.crawler.SpiderDebug.log("webplayer", "foreground failed: %s", e.getMessage());
            running = false;
            stopSelf();
            return START_NOT_STICKY;
        }
        // 用户已经在弹窗里关掉了服务：别留一条僵尸通知。
        if (!WebPlayerState.isEnabled()) {
            running = false;
            stopSelf();
            return START_NOT_STICKY;
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        releaseLocks();
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private Notification buildNotification() {
        String link = WebPlayerState.link();
        String text = link.isEmpty() ? "链接尚未就绪，请回到 App 内查看" : link;
        Intent open = getPackageManager().getLaunchIntentForPackage(getPackageName());
        PendingIntent pending = open == null ? null : PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("网播服务运行中")
                .setContentText(text)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                .setOngoing(true)
                .setShowWhen(false)
                .setPriority(NotificationCompat.PRIORITY_LOW);
        if (pending != null) builder.setContentIntent(pending);
        // 状态栏直接停服务，不用每次进 App 翻菜单。接收器走显式组件，
        // 不受 Android 12 通知 trampoline 限制（它只发广播，不起 Activity）。
        Intent stop = new Intent(this, WebPlayerStopReceiver.class).setAction(WebPlayerStopReceiver.ACTION_STOP);
        PendingIntent stopPending = PendingIntent.getBroadcast(this, 1, stop,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        builder.addAction(android.R.drawable.ic_menu_close_clear_cancel, "停止服务", stopPending);
        return builder.build();
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationChannel channel = new NotificationChannel(CHANNEL, "网播服务", NotificationManager.IMPORTANCE_LOW);
        channel.setShowBadge(false);
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager != null) manager.createNotificationChannel(channel);
    }

    private void acquireLocks() {
        if (wakeLock == null) {
            PowerManager manager = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (manager != null) {
                wakeLock = manager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "WebHTV:WebPlayer");
                wakeLock.setReferenceCounted(false);
            }
        }
        if (wakeLock != null && !wakeLock.isHeld()) wakeLock.acquire();
        if (wifiLock == null) {
            WifiManager manager = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (manager != null) {
                wifiLock = manager.createWifiLock(WifiManager.WIFI_MODE_FULL, "WebHTV:WebPlayer");
                wifiLock.setReferenceCounted(false);
            }
        }
        if (wifiLock != null && !wifiLock.isHeld()) wifiLock.acquire();
    }

    private void releaseLocks() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        } catch (Throwable ignored) {
        }
        wakeLock = null;
        try {
            if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
        } catch (Throwable ignored) {
        }
        wifiLock = null;
    }
}
