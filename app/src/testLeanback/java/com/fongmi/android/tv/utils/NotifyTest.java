package com.fongmi.android.tv.utils;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;

import com.fongmi.android.tv.App;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.RealObject;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowApplication;
import org.robolectric.shadows.ShadowNotificationManager;
import org.robolectric.util.ReflectionHelpers;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

@RunWith(RobolectricTestRunner.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = 28, manifest = Config.NONE,
        application = NotifyTest.HookedApp.class,
        shadows = NotifyTest.UidCheckingNotificationManager.class)
public class NotifyTest {

    @Before
    public void reset() {
        UidCheckingNotificationManager.channelManager = null;
        UidCheckingNotificationManager.postingManager = null;
        UidCheckingNotificationManager.rejectChannel = false;
        UidCheckingNotificationManager.rejectPosting = false;
        ((ShadowApplication) Shadow.extract(RuntimeEnvironment.getApplication()))
                .grantPermissions(Manifest.permission.POST_NOTIFICATIONS);
    }

    @Test
    public void channelCreationUsesTheRealPackageWithoutChangingTheHook() {
        Notify.createChannel();

        NotificationManager manager = UidCheckingNotificationManager.channelManager;
        assertNotNull("the default channel must still be created", manager);
        NotificationChannel channel = manager.getNotificationChannel("default");
        assertNotNull(channel);
        assertEquals(NotificationManager.IMPORTANCE_LOW, channel.getImportance());
        assertEquals("TV", channel.getName().toString());
        assertEquals("app.orchard.tv", App.get().getPackageName());
    }

    @Test
    public void postingUsesTheRealPackageWithoutChangingTheHook() {
        Notification notification = new Notification();
        Notify.show(notification);

        NotificationManager manager = UidCheckingNotificationManager.postingManager;
        assertNotNull("the notification must reach the system service", manager);
        assertEquals(notification, ((ShadowNotificationManager) Shadow.extract(manager)).getNotification(9527));
        assertEquals("app.orchard.tv", App.get().getPackageName());
    }

    @Test
    public void channelSecurityRejectionDoesNotAbortStartup() {
        UidCheckingNotificationManager.rejectChannel = true;

        Notify.createChannel();

        NotificationManager manager = UidCheckingNotificationManager.channelManager;
        assertNotNull(manager);
        assertNull(manager.getNotificationChannel("default"));
    }

    @Test
    public void postingSecurityRejectionDoesNotCrashTheCaller() {
        UidCheckingNotificationManager.rejectPosting = true;

        Notify.show(new Notification());

        NotificationManager manager = UidCheckingNotificationManager.postingManager;
        assertNotNull(manager);
        assertNull(((ShadowNotificationManager) Shadow.extract(manager)).getNotification(9527));
    }

    public static class HookedApp extends App {
        @Override
        protected void attachBaseContext(Context base) {
            ReflectionHelpers.setField(this, "mBase", base);
        }

        @Override
        public void onCreate() {
        }

        @Override
        public String getPackageName() {
            return "app.orchard.tv";
        }
    }

    @Implements(NotificationManager.class)
    public static class UidCheckingNotificationManager extends ShadowNotificationManager {
        @RealObject
        private NotificationManager manager;

        static NotificationManager channelManager;
        static NotificationManager postingManager;
        static boolean rejectChannel;
        static boolean rejectPosting;

        @Implementation(minSdk = 26)
        protected void createNotificationChannel(NotificationChannel channel) {
            channelManager = manager;
            checkPackageOwner();
            if (rejectChannel) throw new SecurityException("notification channel rejected by system");
            super.createNotificationChannel(channel);
        }

        @Implementation
        protected void notify(int id, Notification notification) {
            notify(null, id, notification);
        }

        @Implementation
        protected void notify(String tag, int id, Notification notification) {
            postingManager = manager;
            checkPackageOwner();
            if (rejectPosting) throw new SecurityException("notification posting rejected by system");
            super.notify(tag, id, notification);
        }

        private void checkPackageOwner() {
            Context context = ReflectionHelpers.getField(manager, "mContext");
            String realPackage = App.get().getBaseContext().getPackageName();
            if (!realPackage.equals(context.getPackageName())) {
                throw new SecurityException("uid 10059 gave package " + context.getPackageName()
                        + " which is owned by uid 10055");
            }
        }
    }
}
