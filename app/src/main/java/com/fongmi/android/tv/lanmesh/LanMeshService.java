package com.fongmi.android.tv.lanmesh;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

import com.fongmi.android.tv.BuildConfig;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.utils.Notify;

public final class LanMeshService extends Service {
    private static final String TAG = "LanMeshService";
    private static final String ACTION_START = BuildConfig.APPLICATION_ID + ".lanmesh.START";
    private static final String ACTION_STOP = BuildConfig.APPLICATION_ID + ".lanmesh.STOP";
    private static final int NOTIFICATION_ID = Notify.ID + 6;
    private static volatile boolean running;

    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;
    private ConnectivityManager connectivity;
    private ConnectivityManager.NetworkCallback networkCallback;

    public static boolean isRunning() {
        return running;
    }

    public static void syncState(Context context) {
        if (context == null) return;
        try {
            LanMeshSettings.Options options = LanMeshSettings.get();
            if (options.enabled && options.hasGroup() && options.persistentService && !Setting.isIncognito()) {
                start(context);
            } else {
                stop(context);
            }
        } catch (Exception e) {
            stop(context);
        }
    }

    public static void start(Context context) {
        if (context == null || running) return;
        try {
            LanMeshSettings.Options options = LanMeshSettings.get();
            if (!options.enabled || !options.hasGroup() || !options.persistentService || Setting.isIncognito()) return;
            Intent intent = new Intent(context, LanMeshService.class).setAction(ACTION_START);
            ContextCompat.startForegroundService(context, intent);
        } catch (Throwable e) {
            Log.w(TAG, "Unable to start LAN mesh service", e);
        }
    }

    public static void stop(Context context) {
        if (context == null) return;
        try {
            context.stopService(new Intent(context, LanMeshService.class));
            NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID);
        } catch (Throwable ignored) {}
    }

    @Override
    public void onCreate() {
        super.onCreate();
        if (!shouldRun()) {
            stopSelf();
            return;
        }
        running = true;
        startForegroundCompat(notification());
        acquireLocks();
        registerNetworkMonitor();
        LanMeshSyncManager.get().onNetworkChanged(hasLanNetwork());
        LanMeshSyncManager.get().setPersistentActive(true);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            try {
                LanMeshSettings.Options cur = LanMeshSettings.get();
                if (cur.persistentService) {
                    byte[] secret = cur.groupSecret();
                    try {
                        LanMeshSettings.save(new LanMeshSettings.Options(cur.enabled, cur.groupName, secret, false, cur.modules));
                    } finally {
                        java.util.Arrays.fill(secret, (byte) 0);
                    }
                }
            } catch (Exception ignored) {}
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!shouldRun()) {
            stopSelf();
            return START_NOT_STICKY;
        }
        LanMeshSyncManager.get().onNetworkChanged(hasLanNetwork());
        LanMeshSyncManager.get().setPersistentActive(true);
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        unregisterNetworkMonitor();
        LanMeshSyncManager.get().setPersistentActive(false);
        releaseLocks();
        stopForegroundCompat();
        running = false;
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private boolean shouldRun() {
        try {
            LanMeshSettings.Options options = LanMeshSettings.get();
            return options.enabled && options.hasGroup() && options.persistentService && !Setting.isIncognito();
        } catch (Exception e) {
            return false;
        }
    }

    private void registerNetworkMonitor() {
        try {
            connectivity = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (connectivity == null) return;
            NetworkRequest req = new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
                    .build();
            networkCallback = new ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(@NonNull Network network) { LanMeshSyncManager.get().onNetworkChanged(true); }
                @Override public void onLost(@NonNull Network network) { LanMeshSyncManager.get().onNetworkChanged(hasLanNetwork()); }
            };
            connectivity.registerNetworkCallback(req, networkCallback);
        } catch (Throwable ignored) {}
    }

    private void unregisterNetworkMonitor() {
        try {
            if (connectivity != null && networkCallback != null) connectivity.unregisterNetworkCallback(networkCallback);
        } catch (Throwable ignored) {}
        networkCallback = null;
    }

    private boolean hasLanNetwork() {
        try {
            ConnectivityManager cm = connectivity != null ? connectivity : (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return true;
            for (Network net : cm.getAllNetworks()) {
                NetworkCapabilities caps = cm.getNetworkCapabilities(net);
                if (caps != null && (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))) {
                    return true;
                }
            }
            return false;
        } catch (Throwable ignored) {
            return true;
        }
    }

    private void startForegroundCompat(Notification notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC | ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private void stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(Service.STOP_FOREGROUND_REMOVE);
        } else {
            stopForeground(true);
        }
        NotificationManagerCompat.from(this).cancel(NOTIFICATION_ID);
    }

    private Notification notification() {
        LanMeshSyncManager.Status st = LanMeshSyncManager.get().status();
        String text = st.groupName.isEmpty()
                ? getString(R.string.lan_mesh_notification_running)
                : getString(R.string.lan_mesh_notification_group, st.groupName, st.onlineCount());
        return new NotificationCompat.Builder(this, Notify.DEFAULT)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(getString(R.string.lan_mesh_title))
                .setContentText(text)
                .setOngoing(true)
                .setSilent(true)
                .addAction(0, getString(R.string.manage_page_stop), stopIntent())
                .build();
    }

    private PendingIntent stopIntent() {
        Intent intent = new Intent(this, LanMeshService.class).setAction(ACTION_STOP);
        return PendingIntent.getService(this, 3, intent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private void acquireLocks() {
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, BuildConfig.APPLICATION_ID + ":lanmesh");
                wakeLock.setReferenceCounted(false);
                wakeLock.acquire();
            }
        } catch (Throwable ignored) {}
        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, BuildConfig.APPLICATION_ID + ":lanmesh");
                wifiLock.setReferenceCounted(false);
                wifiLock.acquire();
            }
        } catch (Throwable ignored) {}
    }

    private void releaseLocks() {
        try { if (wakeLock != null && wakeLock.isHeld()) wakeLock.release(); } catch (Throwable ignored) {}
        try { if (wifiLock != null && wifiLock.isHeld()) wifiLock.release(); } catch (Throwable ignored) {}
    }
}
