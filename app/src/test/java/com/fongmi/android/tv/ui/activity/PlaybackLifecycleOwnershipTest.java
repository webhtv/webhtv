package com.fongmi.android.tv.ui.activity;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.FrameLayout;

import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.Player;
import androidx.media3.ui.PlayerView;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.player.PlayerManager;
import com.fongmi.android.tv.player.engine.PlaySpec;
import com.fongmi.android.tv.service.PlaybackService;
import com.fongmi.android.tv.setting.PlayerSetting;
import com.fongmi.android.tv.ui.custom.CustomSeekView;
import com.github.catvod.Init;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = PlaybackLifecycleOwnershipTest.TestApp.class)
public class PlaybackLifecycleOwnershipTest {

    private static final String BROWSER_ACTION = "android.media.browse.MediaBrowserService";
    private final List<PlayerManager> managers = new ArrayList<>();
    private final List<ActivityController<TestPlaybackActivity>> controllers = new ArrayList<>();

    @Before
    public void setUp() {
        PlayerSetting.putPlayer(PlayerSetting.EXO);
        PlayerSetting.putBackground(0);
    }

    @After
    public void tearDown() {
        for (ActivityController<TestPlaybackActivity> controller : controllers) {
            TestPlaybackActivity activity = controller.get();
            ReflectionHelpers.setField(activity, "bound", false);
            ReflectionHelpers.setField(activity, "mService", null);
        }
        for (PlayerManager manager : managers) manager.release();
        ReflectionHelpers.setStaticField(PlaybackService.class, "running", false);
    }

    private TestPlaybackService newService(String playbackKey) {
        PlayerManager manager = new PlayerManager(null);
        managers.add(manager);
        ReflectionHelpers.setField(manager, "spec", PlaySpec.from(playbackKey, "https://example.test/v.mp4", Collections.emptyMap(), MediaMetadata.EMPTY));
        manager.getPlayer().setMediaItem(MediaItem.fromUri("https://example.test/v.mp4"));
        TestPlaybackService service = new TestPlaybackService();
        ReflectionHelpers.setField(service, "player", manager);
        ReflectionHelpers.setStaticField(PlaybackService.class, "running", true);
        return service;
    }

    private ActivityController<TestPlaybackActivity> newHost(String playbackKey) {
        ActivityController<TestPlaybackActivity> controller = Robolectric.buildActivity(TestPlaybackActivity.class);
        controllers.add(controller);
        TestPlaybackActivity host = controller.get();
        host.playbackKey = playbackKey;
        host.setTheme(com.google.android.material.R.style.Theme_MaterialComponents_DayNight_NoActionBar);
        return controller;
    }

    private static void connect(TestPlaybackActivity host, TestPlaybackService service) {
        host.onServiceConnected(new ComponentName(host, PlaybackService.class), service.new LocalBinder());
    }

    private static PlaybackService.NavigationCallback navigationOf(PlaybackService service) {
        return ReflectionHelpers.getField(service, "navigationCallback");
    }

    @Test
    public void stoppedOrFinishingLateConnectDoesNotActivateOrHijackUntilStarted() {
        TestPlaybackService service = newService("same-key");
        ActivityController<TestPlaybackActivity> createdOnly = newHost("same-key");
        createdOnly.create();
        TestPlaybackActivity host = createdOnly.get();
        connect(host, service);
        assertEquals("Created-only activity must not initialize playback before onStart", 0, host.serviceConnectedCount);
        assertNull("Created-only activity must not claim navigation", navigationOf(service));
        assertEquals(0, service.foregroundCalls);

        createdOnly.start();
        assertEquals("Activity must initialize exactly once once started", 1, host.serviceConnectedCount);
        assertSame(host.navCallback, navigationOf(service));

        createdOnly.resume().pause().stop().start().resume();
        assertEquals("Normal background/foreground return must not re-initialize", 1, host.serviceConnectedCount);

        host.onServiceDisconnected(new ComponentName(host, PlaybackService.class));
        connect(host, service);
        assertEquals("Fresh connection after disconnect must initialize again", 2, host.serviceConnectedCount);

        ActivityController<TestPlaybackActivity> finishing = newHost("same-key");
        finishing.create().start();
        finishing.get().finish();
        connect(finishing.get(), service);
        assertEquals("Finishing activity must never initialize on late bind", 0, finishing.get().serviceConnectedCount);
        assertSame("Finishing activity must not steal active navigation", host.navCallback, navigationOf(service));
    }

    @Test
    public void replacedPageWithSameKeyDoesNotClearOrShutdownNewOwner() {
        TestPlaybackService service = newService("same-key");
        ActivityController<TestPlaybackActivity> firstCtrl = newHost("same-key");
        ActivityController<TestPlaybackActivity> secondCtrl = newHost("same-key");
        firstCtrl.create().start().resume();
        TestPlaybackActivity first = firstCtrl.get();
        connect(first, service);
        assertEquals(1, first.serviceConnectedCount);

        secondCtrl.create().start().resume();
        TestPlaybackActivity second = secondCtrl.get();
        connect(second, service);
        assertEquals(1, second.serviceConnectedCount);
        assertSame(second.navCallback, navigationOf(service));
        assertFalse("Replaced activity must no longer be owner even with identical playbackKey", first.isOwner());
        assertTrue(second.isOwner());

        firstCtrl.pause().stop();
        assertEquals("Stopped replaced page must not suspend or shutdown service", 0, service.shutdownCalls);
        assertEquals(0, service.suspendCalls);
        assertSame("Stopped replaced page must keep new owner navigation", second.navCallback, navigationOf(service));

        firstCtrl.destroy();
        assertSame("Destroyed replaced page must not clear new owner navigation", second.navCallback, navigationOf(service));
        assertEquals("Destroyed replaced page must not suspend new owner", 0, service.suspendCalls);
        assertEquals("Destroyed replaced page must not shut down active service", 0, service.shutdownCalls);
    }

    @Test
    public void browserUnbindRequestsRebindRestoresClientAndAllowsShutdownWhenLastLeaves() {
        TestPlaybackService service = newService("browse-key");
        Intent browserIntent = new Intent(BROWSER_ACTION);
        Intent localIntent = new Intent(PlaybackService.LOCAL_BIND_ACTION);
        service.setNavigationCallback(new PlaybackService.NavigationCallback() { }, "browse-key");

        service.onBind(browserIntent);
        assertTrue(service.hasExternalClient());

        boolean rebind = service.onUnbind(browserIntent);
        assertTrue("Browser unbind must return true so Android delivers onRebind", rebind);
        assertFalse(service.hasExternalClient());
        assertEquals("Local owner still active so service must stay alive", 0, service.shutdownCalls);

        service.onRebind(browserIntent);
        assertTrue("Browser rebind must restore external client tracking", service.hasExternalClient());

        service.setNavigationCallback(null, null);
        service.onUnbind(localIntent);
        assertEquals("Rebound browser client must keep service alive when local page unbinds", 0, service.shutdownCalls);

        assertTrue(service.onUnbind(browserIntent));
        assertFalse(service.hasExternalClient());
        assertEquals("Service must shut down once last client leaves", 1, service.shutdownCalls);
    }

    public static class TestApp extends App {
        @Override
        public void onCreate() {
            Init.set(this);
        }
    }

    public static class TestPlaybackService extends PlaybackService {
        int foregroundCalls;
        int suspendCalls;
        int shutdownCalls;

        @Override
        public void setSessionActivity(PendingIntent pendingIntent) {
        }

        @Override
        public void setPlaybackForeground(boolean foreground) {
            foregroundCalls++;
            super.setPlaybackForeground(foreground);
        }

        @Override
        public void suspend() {
            suspendCalls++;
        }

        @Override
        public void shutdown() {
            shutdownCalls++;
        }

        @Override
        public void resetSessionActivity() {
        }
    }

    public static class TestPlaybackActivity extends PlaybackActivity {
        String playbackKey = "key";
        int serviceConnectedCount;
        final PlaybackService.NavigationCallback navCallback = new PlaybackService.NavigationCallback() { };
        private FrameLayout root;
        private PlayerView exoView;
        private CustomSeekView seekView;

        @Override
        protected ViewBinding getBinding() {
            if (root == null) {
                root = new FrameLayout(this);
                exoView = new PlayerView(this);
                seekView = new CustomSeekView(this);
                root.addView(exoView);
                root.addView(seekView);
            }
            return () -> root;
        }

        @Override
        protected boolean customWall() {
            return false;
        }

        @Override
        protected void initView(Bundle savedInstanceState) {
        }

        @Override
        protected void initEvent() {
        }

        @Override
        protected PlaybackService.NavigationCallback getNavigationCallback() {
            return navCallback;
        }

        @Override
        protected CustomSeekView getSeekView() {
            return seekView;
        }

        @Override
        protected PlayerView getExoView() {
            return exoView;
        }

        @Override
        protected String getPlaybackKey() {
            return playbackKey;
        }

        @Override
        protected void onServiceConnected() {
            serviceConnectedCount++;
        }

        @Override
        public void onStateChanged(int state) {
        }
    }
}
