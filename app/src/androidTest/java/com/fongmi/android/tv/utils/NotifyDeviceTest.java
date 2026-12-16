package com.fongmi.android.tv.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.junit.Assume.assumeFalse;
import static org.junit.Assume.assumeTrue;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Process;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;
import android.util.Log;

import androidx.core.app.NotificationChannelCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.app.NotificationCompat;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.SdkSuppress;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.BuildConfig;
import com.fongmi.hook.Hook;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.lang.reflect.Field;

@RunWith(AndroidJUnit4.class)
@SdkSuppress(minSdkVersion = 26)
public final class NotifyDeviceTest {
    private static final String TAG = "NotifyDeviceTest";
    private static final String FOREIGN_PACKAGE = "com.android.settings";
    private static final String PROBE_CHANNEL = "webhtv-notify-uid-probe-5556";

    private App app;
    private Context realContext;
    private NotificationManager manager;
    private Hook originalHook;
    private StatusBarNotification previousNotification;
    private NotificationChannel originalDefaultChannel;

    @Before
    public void prepare() throws Exception {
        app = App.get();
        assertNotNull(app);
        Context base = app.getBaseContext();
        realContext = base.createPackageContext(base.getPackageName(), 0);
        manager = realContext.getSystemService(NotificationManager.class);
        Field field = App.class.getDeclaredField("hook");
        field.setAccessible(true);
        originalHook = (Hook) field.get(app);
        for (StatusBarNotification item : manager.getActiveNotifications()) {
            if (item.getId() == 9527 && item.getTag() == null) previousNotification = item;
        }
        manager.cancel(9527);
        awaitNotification(false);
        Log.i(TAG, "revision=" + BuildConfig.GIT_REVISION + " uid=" + Process.myUid()
                + " realPackage=" + realContext.getPackageName());
    }

    @After
    public void restore() {
        if (app != null) app.setHook(originalHook);
        if (manager == null) return;
        manager.cancel(9527);
        manager.deleteNotificationChannel(PROBE_CHANNEL);
        if (originalDefaultChannel != null) manager.createNotificationChannel(originalDefaultChannel);
        if (previousNotification != null) {
            manager.notify(previousNotification.getTag(), previousNotification.getId(),
                    previousNotification.getNotification());
        }
    }

    @Test
    public void legacyContextIsRejectedButFixedChannelUsesTheRealUid() throws Exception {
        assumeTrue("requires enabled system notifications", manager.areNotificationsEnabled());
        useForeignHook();
        SecurityException rejection = null;
        try {
            NotificationManagerCompat.from(app).createNotificationChannel(
                    new NotificationChannelCompat.Builder(PROBE_CHANNEL,
                            NotificationManagerCompat.IMPORTANCE_LOW).setName("UID probe").build());
        } catch (SecurityException expected) {
            rejection = expected;
        }
        assertNotNull("the old application-context call must fail the real Binder UID check", rejection);
        Log.i(TAG, "legacy UID rejection=" + rejection.getMessage());

        originalDefaultChannel = manager.getNotificationChannel("default");
        assertNotNull("application startup must supply the default channel", originalDefaultChannel);
        String markerName = "UID probe " + SystemClock.uptimeMillis();
        NotificationChannel markedChannel = manager.getNotificationChannel("default");
        markedChannel.setName(markerName);
        manager.createNotificationChannel(markedChannel);
        assertEquals("the metadata probe must be established before the fixed call", markerName,
                manager.getNotificationChannel("default").getName().toString());

        Notify.createChannel();

        NotificationChannel restoredChannel = manager.getNotificationChannel("default");
        assertNotNull("the fixed call must keep the real application's default channel", restoredChannel);
        assertEquals("the fixed call must update channel metadata through the real UID", "TV",
                restoredChannel.getName().toString());
        assertEquals(FOREIGN_PACKAGE, app.getPackageName());
        Log.i(TAG, "fixed channel accepted; source hook preserved");
    }

    @Test
    public void notificationPostsWhileTheSourceHookRemainsActive() throws Exception {
        assumeTrue("requires enabled system notifications", manager.areNotificationsEnabled());
        useForeignHook();
        Notify.createChannel();

        Notify.show(notification());

        awaitNotification(true);
        assertEquals(FOREIGN_PACKAGE, app.getPackageName());
        Log.i(TAG, "notification 9527 posted under real UID; source hook preserved");
    }

    @Test
    public void disabledNotificationsAreSkippedWithoutCrashing() throws Exception {
        assumeFalse("requires disabled system notifications", manager.areNotificationsEnabled());
        useForeignHook();
        Notify.createChannel();

        Notify.show(notification());

        assertNotificationRemainsAbsent();
        assertEquals(FOREIGN_PACKAGE, app.getPackageName());
        Log.i(TAG, "notifications disabled: no post and no crash; source hook preserved");
    }

    private void useForeignHook() throws Exception {
        PackageInfo own = realContext.getPackageManager().getPackageInfo(
                realContext.getPackageName(), PackageManager.GET_SIGNATURES);
        assertNotNull(own.signatures);
        assertTrue(own.signatures.length > 0);
        app.setHook(new Hook(own.signatures[0].toCharsString(), FOREIGN_PACKAGE));
        assertEquals(FOREIGN_PACKAGE, app.getPackageName());
    }

    private Notification notification() {
        return new NotificationCompat.Builder(realContext, "default")
                .setSmallIcon(android.R.drawable.sym_def_app_icon)
                .setContentTitle("WebHTV notification UID verification")
                .setContentText("Temporary emulator-5556 verification")
                .build();
    }

    private void assertNotificationRemainsAbsent() {
        long deadline = SystemClock.uptimeMillis() + 3000;
        do {
            for (StatusBarNotification item : manager.getActiveNotifications()) {
                assertFalse("disabled notification must not appear",
                        item.getId() == 9527 && item.getTag() == null);
            }
            SystemClock.sleep(50);
        } while (SystemClock.uptimeMillis() < deadline);
    }

    private void awaitNotification(boolean expected) {
        long deadline = SystemClock.uptimeMillis() + 3000;
        do {
            boolean present = false;
            for (StatusBarNotification item : manager.getActiveNotifications()) {
                if (item.getId() == 9527 && item.getTag() == null) present = true;
            }
            if (present == expected) return;
            SystemClock.sleep(50);
        } while (SystemClock.uptimeMillis() < deadline);
        fail("notification 9527 presence did not become " + expected);
    }
}
