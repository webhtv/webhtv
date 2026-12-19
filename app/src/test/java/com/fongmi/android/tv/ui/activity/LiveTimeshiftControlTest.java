package com.fongmi.android.tv.ui.activity;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.Player;
import androidx.media3.common.SimpleBasePlayer;
import androidx.media3.session.MediaController;
import androidx.media3.session.MediaSession;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.bean.Channel;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Timeshift;
import com.fongmi.android.tv.ui.custom.CustomSeekView;
import com.fongmi.android.tv.databinding.ActivityLiveBinding;
import com.fongmi.android.tv.model.LiveViewModel;
import com.fongmi.android.tv.player.PlayerManager;
import com.fongmi.android.tv.player.engine.PlaySpec;
import com.fongmi.android.tv.service.PlaybackService;
import com.fongmi.android.tv.setting.PlayerSetting;
import com.fongmi.android.tv.utils.Clock;
import com.fongmi.android.tv.utils.Util;
import com.github.catvod.Init;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;

import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.util.ReflectionHelpers;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 27, application = LiveTimeshiftControlTest.TestApp.class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
public class LiveTimeshiftControlTest {
    private final List<Fixture> fixtures = new ArrayList<>();

    @Before
    public void setUp() {
        PlayerSetting.putPlayer(PlayerSetting.EXO);
        PlayerSetting.putBackground(0);
    }

    @After
    public void tearDown() {
        for (Fixture fixture : fixtures) {
            if (fixture.keys != null) ReflectionHelpers.callInstanceMethod(fixture.keys, "cancelSeek");
            ReflectionHelpers.setField(fixture.activity, "mService", null);
            fixture.controller.release();
            fixture.session.release();
            fixture.commands.release();
            fixture.manager.release();
        }
    }

    @Test
    public void declaredCapabilityShowsLivePreviewAndSeeksThroughController() throws Exception {
        Fixture fixture = fixture(true, true);
        fixture.activity.onSeeking(10_000);
        assertEquals(View.VISIBLE, fixture.preview().getVisibility());
        fixture.activity.onSeekEnd(10_000);
        drain(0);
        assertEquals(Collections.singletonList(40_000L), fixture.commands.seeks);
        assertEquals(View.GONE, fixture.preview().getVisibility());
        assertEquals("https://example.test/first.m3u8", fixture.channel.getCurrent());
    }

    @Test
    public void ordinaryLiveNeverShowsSeekPreviewOrDispatchesSeek() throws Exception {
        Fixture fixture = fixture(true, false);
        fixture.activity.onSeeking(10_000);
        fixture.activity.onSeekEnd(10_000);
        drain(0);
        assertEquals(View.GONE, fixture.preview().getVisibility());
        assertTrue(fixture.commands.seeks.isEmpty());
    }

    @Test
    public void epgAndVodKeepExistingSeekTarget() throws Exception {
        for (boolean catchup : new boolean[]{true, false}) {
            Fixture fixture = fixture(false, true);
            ReflectionHelpers.setField(fixture.activity, "playbackCatchup", catchup);
            fixture.activity.onSeeking(-10_000);
            fixture.activity.onSeekEnd(-10_000);
            drain(0);
            assertEquals(Collections.singletonList(20_000L), fixture.commands.seeks);
        }
    }

    @Test
    public void wrongPlaybackKeyRejectsPreviewAndSeek() throws Exception {
        Fixture fixture = fixture(false, true);
        ReflectionHelpers.setField(fixture.activity, "mPlaybackKey", "replacement");
        fixture.activity.onSeeking(10_000);
        fixture.activity.onSeekEnd(10_000);
        drain(0);
        assertTrue(fixture.commands.seeks.isEmpty());
        assertEquals(View.GONE, fixture.preview().getVisibility());
    }

    @Test
    public void replacedBindingOwnerRejectsOldPreviewCommit() throws Exception {
        Fixture fixture = fixture(false, true);
        fixture.activity.onSeeking(10_000);
        fixture.service.replaceBinding(() -> { });
        fixture.activity.onSeekEnd(10_000);
        drain(0);
        assertFalse(fixture.activity.isOwner());
        assertTrue(fixture.commands.seeks.isEmpty());
        assertEquals(View.GONE, fixture.preview().getVisibility());
    }

    @Test
    public void lifecycleAndDisconnectedHostsRejectSeek() throws Exception {
        for (int gate = 0; gate < 5; gate++) {
            Fixture fixture = fixture(false, true);
            fixture.activity.onSeeking(10_000);
            if (gate == 0) fixture.activity.finish();
            if (gate == 1) fixture.activity.markPlaybackExiting();
            if (gate == 2) ReflectionHelpers.setField(fixture.activity, "redirect", true);
            if (gate == 3) ReflectionHelpers.setField(fixture.activity, "mDestroyed", true);
            if (gate == 4) ReflectionHelpers.setField(fixture.activity, "mService", null);
            fixture.activity.onSeekEnd(10_000);
            drain(0);
            assertTrue("Lifecycle gate " + gate + " must not seek", fixture.commands.seeks.isEmpty());
            assertEquals(View.GONE, fixture.preview().getVisibility());
        }
    }

    @Test
    public void mobileGestureUsesRealTouchListenerAndController() throws Exception {
        Assume.assumeFalse("Mobile gesture requires the mobile flavor", Util.isLeanback());
        Fixture fixture = fixture(true, true);
        Class<?> type = Class.forName("com.fongmi.android.tv.ui.custom.CustomKeyDown");
        Object touch = ReflectionHelpers.callStaticMethod(type, "create",
                ReflectionHelpers.ClassParameter.from(android.app.Activity.class, fixture.activity),
                ReflectionHelpers.ClassParameter.from(View.class, fixture.binding.video));
        MotionEvent down = MotionEvent.obtain(10, 10, MotionEvent.ACTION_DOWN, 150, 150, 0);
        MotionEvent move = MotionEvent.obtain(10, 20, MotionEvent.ACTION_MOVE, 350, 150, 0);
        MotionEvent up = MotionEvent.obtain(10, 30, MotionEvent.ACTION_UP, 350, 150, 0);
        try {
            ReflectionHelpers.callInstanceMethod(touch, "onDown", ReflectionHelpers.ClassParameter.from(MotionEvent.class, down));
            ReflectionHelpers.callInstanceMethod(touch, "onScroll",
                    ReflectionHelpers.ClassParameter.from(MotionEvent.class, down),
                    ReflectionHelpers.ClassParameter.from(MotionEvent.class, move),
                    ReflectionHelpers.ClassParameter.from(float.class, -200f),
                    ReflectionHelpers.ClassParameter.from(float.class, 0f));
            assertEquals(View.VISIBLE, fixture.preview().getVisibility());
            ReflectionHelpers.callInstanceMethod(touch, "onTouchEvent", ReflectionHelpers.ClassParameter.from(MotionEvent.class, up));
            drain(0);
            assertEquals(Collections.singletonList(40_000L), fixture.commands.seeks);
            assertEquals(View.GONE, fixture.preview().getVisibility());
        } finally {
            down.recycle();
            move.recycle();
            up.recycle();
        }
    }

    @Test
    public void mobileSessionChangeCannotSeekReplacement() throws Exception {
        Assume.assumeFalse("Mobile gesture session requires the mobile flavor", Util.isLeanback());
        Fixture fixture = fixture(false, true);
        fixture.activity.onSeeking(10_000);
        fixture.manager.trace = "replacement-session";
        fixture.activity.onSeekEnd(10_000);
        drain(0);
        assertTrue(fixture.commands.seeks.isEmpty());
        assertEquals(View.GONE, fixture.preview().getVisibility());
    }

    @Test
    public void mobileRevokedCapabilityCancelsPreview() throws Exception {
        Assume.assumeFalse("Mobile capability cancellation requires the mobile flavor", Util.isLeanback());
        Fixture fixture = fixture(true, true);
        fixture.activity.onSeeking(10_000);
        assertEquals(View.VISIBLE, fixture.preview().getVisibility());
        fixture.manager.seekable = false;
        fixture.activity.onSeekEnd(10_000);
        drain(0);
        assertTrue(fixture.commands.seeks.isEmpty());
        assertEquals(View.GONE, fixture.preview().getVisibility());
    }

    @Test
    public void mobileShowingControlsCancelsPendingGestureSeek() throws Exception {
        Assume.assumeFalse("Mobile control cancellation requires the mobile flavor", Util.isLeanback());
        Fixture fixture = fixture(true, true);
        fixture.activity.onSeeking(10_000);
        assertEquals(View.VISIBLE, fixture.preview().getVisibility());
        ReflectionHelpers.callInstanceMethod(fixture.activity, "showControl");
        fixture.activity.onSeekEnd(10_000);
        drain(0);
        assertTrue(fixture.commands.seeks.isEmpty());
        assertEquals(View.GONE, fixture.preview().getVisibility());
    }

    @Test
    public void leanbackOrdinaryLiveLeftAndRightKeepLineSwitching() throws Exception {
        assumeLeanback();
        Fixture fixture = fixture(true, false);
        fixture.burst(10, KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals("https://example.test/second.m3u8", fixture.channel.getCurrent());
        fixture.burst(20, KeyEvent.KEYCODE_DPAD_LEFT);
        assertEquals("https://example.test/first.m3u8", fixture.channel.getCurrent());
        drain(250);
        assertEquals(2, fixture.model.urlRequests);
        assertTrue(fixture.commands.seeks.isEmpty());
    }

    @Test
    public void leanbackCapabilityCommitsOwnedBurstWithoutSwitchingLine() throws Exception {
        assumeLeanback();
        Fixture fixture = fixture(true, true);
        fixture.burst(10, KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals(View.VISIBLE, fixture.preview().getVisibility());
        drain(249);
        assertTrue(fixture.commands.seeks.isEmpty());
        drain(1);
        assertEquals(Collections.singletonList(40_000L), fixture.commands.seeks);
        assertEquals("https://example.test/first.m3u8", fixture.channel.getCurrent());
        assertEquals(View.GONE, fixture.preview().getVisibility());
    }

    @Test
    public void leanbackSessionChangeCancelsQueuedCommit() throws Exception {
        assumeLeanback();
        Fixture fixture = fixture(true, true);
        fixture.burst(10, KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals(View.VISIBLE, fixture.preview().getVisibility());
        fixture.manager.trace = "replacement-session";
        drain(250);
        assertTrue(fixture.commands.seeks.isEmpty());
        assertEquals(View.GONE, fixture.preview().getVisibility());
    }

    @Test
    public void leanbackOwnerRevokedBeforeReleaseCannotSwitchLine() throws Exception {
        assumeLeanback();
        Fixture fixture = fixture(true, true);
        fixture.key(10, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT, 1, 0);
        fixture.service.replaceBinding(() -> { });
        fixture.key(10, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_RIGHT, 1, 0);
        drain(250);
        assertEquals("https://example.test/first.m3u8", fixture.channel.getCurrent());
        assertTrue(fixture.commands.seeks.isEmpty());
        assertEquals(View.GONE, fixture.preview().getVisibility());
    }

    @Test
    public void leanbackCapabilityRevokedAfterReleaseCancelsCallback() throws Exception {
        assumeLeanback();
        Fixture fixture = fixture(true, true);
        fixture.burst(10, KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals(View.VISIBLE, fixture.preview().getVisibility());
        fixture.manager.seekable = false;
        drain(250);
        assertTrue(fixture.commands.seeks.isEmpty());
        assertEquals(View.GONE, fixture.preview().getVisibility());
        assertEquals("https://example.test/first.m3u8", fixture.channel.getCurrent());
    }

    @Test
    public void leanbackMismatchedAndCanceledReleasesCannotCommit() throws Exception {
        assumeLeanback();
        Fixture fixture = fixture(true, true);
        fixture.key(10, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT, 1, 0);
        assertEquals(View.VISIBLE, fixture.preview().getVisibility());
        fixture.key(10, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_RIGHT, 2, 0);
        drain(250);
        assertTrue(fixture.commands.seeks.isEmpty());
        fixture.key(10, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_RIGHT, 1, KeyEvent.FLAG_CANCELED);
        drain(250);
        assertTrue(fixture.commands.seeks.isEmpty());
        assertEquals(View.GONE, fixture.preview().getVisibility());
    }

    @Test
    public void leanbackShowingControlsCancelsQueuedPreview() throws Exception {
        assumeLeanback();
        Fixture fixture = fixture(true, true);
        fixture.burst(10, KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals(View.VISIBLE, fixture.preview().getVisibility());
        ReflectionHelpers.callInstanceMethod(fixture.activity, "showControl",
                ReflectionHelpers.ClassParameter.from(View.class, fixture.binding.control.getRoot()));
        drain(250);
        assertTrue(fixture.commands.seeks.isEmpty());
        assertEquals(View.GONE, fixture.preview().getVisibility());
    }

    @Test
    public void leanbackStopCancelsQueuedPreview() throws Exception {
        assumeLeanback();
        Fixture fixture = fixture(true, true);
        fixture.burst(10, KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals(View.VISIBLE, fixture.preview().getVisibility());
        fixture.activity.onStop();
        drain(250);
        assertTrue(fixture.commands.seeks.isEmpty());
        assertEquals(View.GONE, fixture.preview().getVisibility());
    }

    @Test
    public void leanbackRevokedCapabilityMidHoldDoesNotSwitchLineOnRelease() throws Exception {
        assumeLeanback();
        Fixture fixture = fixture(true, true);
        fixture.key(10, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT, 1, 0);
        assertEquals(View.VISIBLE, fixture.preview().getVisibility());
        fixture.manager.seekable = false;
        fixture.key(10, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_RIGHT, 1, 0);
        drain(250);
        assertEquals("https://example.test/first.m3u8", fixture.channel.getCurrent());
        assertEquals(0, fixture.model.urlRequests);
        assertTrue(fixture.commands.seeks.isEmpty());
        assertEquals(View.GONE, fixture.preview().getVisibility());
        fixture.burst(20, KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals("https://example.test/second.m3u8", fixture.channel.getCurrent());
        assertEquals(1, fixture.model.urlRequests);
    }

    @Test
    public void leanbackControlUiKeyPressReleaseAfterHideDoesNotSwitchLine() throws Exception {
        assumeLeanback();
        Fixture fixture = fixture(true, false);
        fixture.binding.control.getRoot().setVisibility(View.VISIBLE);
        fixture.key(10, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT, 1, 0);
        fixture.binding.control.getRoot().setVisibility(View.GONE);
        fixture.key(10, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_RIGHT, 1, 0);
        drain(250);
        assertEquals("https://example.test/first.m3u8", fixture.channel.getCurrent());
        assertEquals(0, fixture.model.urlRequests);
        assertTrue(fixture.commands.seeks.isEmpty());
        fixture.burst(20, KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals("https://example.test/second.m3u8", fixture.channel.getCurrent());
        assertEquals(1, fixture.model.urlRequests);
    }

    @Test
    public void nullControllerRejectsSeekWithoutNpe() throws Exception {
        Fixture fixture = fixture(true, true);
        ReflectionHelpers.setField(fixture.activity, "mController", null);
        fixture.activity.onSeeking(10_000);
        fixture.activity.onSeekEnd(10_000);
        assertFalse(fixture.activity.seekTo(10_000));
        drain(0);
        assertEquals(View.GONE, fixture.preview().getVisibility());
        assertTrue(fixture.commands.seeks.isEmpty());
    }

    @Test
    public void leanbackNullControllerDoesNotSeekOrSwitchLineOnTimeshift() throws Exception {
        assumeLeanback();
        Fixture fixture = fixture(true, true);
        ReflectionHelpers.setField(fixture.activity, "mController", null);
        fixture.burst(10, KeyEvent.KEYCODE_DPAD_RIGHT);
        drain(250);
        assertEquals("https://example.test/first.m3u8", fixture.channel.getCurrent());
        assertEquals(0, fixture.model.urlRequests);
        assertTrue(fixture.commands.seeks.isEmpty());
        assertEquals(View.GONE, fixture.preview().getVisibility());
    }

    @Test
    public void seekToEndDuringActiveTimeshiftUsesDefaultPositionAndVodKeepsDurationSeek() throws Exception {
        Fixture liveFixture = fixture(true, true);
        liveFixture.activateTimeshift();
        assertTrue(liveFixture.activity.seekTo(40_000));
        drain(0);
        assertEquals(Collections.singletonList(Player.COMMAND_SEEK_TO_DEFAULT_POSITION), liveFixture.commands.seekCommands);

        Fixture vodFixture = fixture(false, true);
        assertTrue(vodFixture.activity.seekTo(40_000));
        drain(0);
        assertEquals(Collections.singletonList(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM), vodFixture.commands.seekCommands);
        assertEquals(Collections.singletonList(60_000L), vodFixture.commands.seeks);
    }

    @Test
    public void customSeekViewTracksControllerTimeshiftWindowAndRestoresDirectEngine() throws Exception {
        Fixture fixture = fixture(true, true);
        CommandPlayer direct = new CommandPlayer(5_000, 12_000);
        try {
            ReflectionHelpers.setField(fixture.manager, "player", direct);
            CustomSeekView seekView = fixture.activity.getSeekView();
            ReflectionHelpers.setField(seekView, "attached", true);
            seekView.setPlayer(fixture.controller);
            PlaybackService.PlayerCallback callback = ReflectionHelpers.getField(fixture.activity, "mPlayerCallback");

            callback.onPlayerRebuild(direct, false);
            assertEquals(12_000L, ((Long) ReflectionHelpers.getField(seekView, "currentDuration")).longValue());
            assertEquals(5_000L, ((Long) ReflectionHelpers.getField(seekView, "currentPosition")).longValue());

            fixture.activateTimeshift();
            callback.onTimeshiftChanged();
            assertNull(ReflectionHelpers.getField(seekView, "progressPlayer"));
            assertEquals(60_000L, ((Long) ReflectionHelpers.getField(seekView, "currentDuration")).longValue());
            assertEquals(30_000L, ((Long) ReflectionHelpers.getField(seekView, "currentPosition")).longValue());

            callback.onPlayerRebuild(direct, false);
            assertNull(ReflectionHelpers.getField(seekView, "progressPlayer"));
            assertEquals(60_000L, ((Long) ReflectionHelpers.getField(seekView, "currentDuration")).longValue());

            ReflectionHelpers.setField(fixture.activity, "started", true);
            ReflectionHelpers.setField(fixture.activity, "serviceInitialized", true);
            ReflectionHelpers.callInstanceMethod(fixture.activity, "activateService");
            assertNull(ReflectionHelpers.getField(seekView, "progressPlayer"));
            assertEquals(60_000L, ((Long) ReflectionHelpers.getField(seekView, "currentDuration")).longValue());

            fixture.manager.getTimeshift().clear();
            callback.onTimeshiftChanged();
            assertEquals(direct, ReflectionHelpers.getField(seekView, "progressPlayer"));
            assertEquals(12_000L, ((Long) ReflectionHelpers.getField(seekView, "currentDuration")).longValue());

            ReflectionHelpers.callInstanceMethod(fixture.activity, "activateService");
            assertEquals(direct, ReflectionHelpers.getField(seekView, "progressPlayer"));
            assertEquals(12_000L, ((Long) ReflectionHelpers.getField(seekView, "currentDuration")).longValue());
        } finally {
            direct.release();
        }
    }

    private static void assumeLeanback() {
        Assume.assumeTrue("Remote-key scenario requires the leanback flavor", Util.isLeanback());
    }

    private static void drain(long millis) {
        ShadowLooper looper = Shadow.extract(Looper.getMainLooper());
        looper.idleFor(Duration.ofMillis(millis));
    }

    private Fixture fixture(boolean live, boolean seekable) throws Exception {
        Fixture fixture = new Fixture(live, seekable);
        fixtures.add(fixture);
        return fixture;
    }

    private static final class Fixture {
        final LiveActivity activity = Robolectric.buildActivity(LiveActivity.class).get();
        final CommandPlayer commands = new CommandPlayer();
        final TestManager manager;
        final PlaybackService service = new PlaybackService();
        final TestModel model = new TestModel();
        final Channel channel = Channel.create("fixture");
        final ActivityLiveBinding binding;
        final MediaSession session;
        final MediaController controller;
        Object keys;

        Fixture(boolean live, boolean seekable) throws Exception {
            ReflectionHelpers.callInstanceMethod(ReflectionHelpers.getField(activity, "mSavedStateRegistryController"), "performRestore",
                    ReflectionHelpers.ClassParameter.from(android.os.Bundle.class, null));
            ReflectionHelpers.callInstanceMethod(ReflectionHelpers.getField(activity, "mFragments"), "attachHost",
                    ReflectionHelpers.ClassParameter.from(androidx.fragment.app.Fragment.class, null));
            activity.setTheme(com.google.android.material.R.style.Theme_MaterialComponents_DayNight_NoActionBar);
            binding = (ActivityLiveBinding) activity.getBinding();
            activity.setContentView(binding.getRoot());
            manager = new TestManager(commands, live, seekable);
            ReflectionHelpers.setField(manager, "spec", PlaySpec.from("key", "https://example.test/first.m3u8", Collections.emptyMap(), MediaMetadata.EMPTY));
            ReflectionHelpers.setField(service, "player", manager);
            ReflectionHelpers.setField(activity, "mService", service);
            ReflectionHelpers.setField(activity, "mPlaybackKey", "key");
            ReflectionHelpers.setField(activity, "mViewModel", model);
            service.replaceBinding(ReflectionHelpers.getField(activity, "mBindingReplaced"));
            channel.setUrls(Arrays.asList("https://example.test/first.m3u8", "https://example.test/second.m3u8"));
            ReflectionHelpers.setField(activity, "mChannel", channel);
            for (String name : Arrays.asList("mR1", "mR2", "mR3")) ReflectionHelpers.setField(activity, name, (Runnable) () -> { });
            binding.control.getRoot().setVisibility(View.GONE);
            binding.recycler.setVisibility(View.GONE);
            preview().setVisibility(View.GONE);
            if (!Util.isLeanback()) {
                ReflectionHelpers.setField(activity, "mPiP", Class.forName("com.fongmi.android.tv.utils.PiP").getDeclaredConstructor().newInstance());
            }
            if (Util.isLeanback()) {
                ReflectionHelpers.setField(activity, "mR0", (Runnable) () -> { });
                ReflectionHelpers.setField(activity, "mR4", (Runnable) () -> { });
                ReflectionHelpers.setField(activity, "mClock", Clock.create());
                Class<?> type = Class.forName("com.fongmi.android.tv.ui.custom.CustomKeyDownLive");
                keys = ReflectionHelpers.callStaticMethod(type, "create", ReflectionHelpers.ClassParameter.from(Context.class, activity));
                ReflectionHelpers.setField(activity, "mKeyDown", keys);
            }
            session = new MediaSession.Builder(activity, commands).setId(Integer.toHexString(System.identityHashCode(this))).build();
            ListenableFuture<MediaController> future = new MediaController.Builder(activity, session.getToken()).buildAsync();
            drain(0);
            assertTrue("In-process controller must connect without network or waits", future.isDone());
            controller = future.get();
            ReflectionHelpers.setField(activity, "mController", controller);
        }

        View preview() {
            return ReflectionHelpers.getField(binding.widget, Util.isLeanback() ? "center" : "seek");
        }

        void burst(long downTime, int code) {
            key(downTime, KeyEvent.ACTION_DOWN, code, 1, 0);
            key(downTime, KeyEvent.ACTION_UP, code, 1, 0);
        }

        void key(long downTime, int action, int code, int device, int flags) {
            activity.dispatchKeyEvent(new KeyEvent(downTime, downTime + 1, action, code, 0, 0, device, 0, flags));
        }

        void activateTimeshift() {
            long now = System.currentTimeMillis();
            Timeshift ts = App.gson().fromJson(
                    "{\"url\":\"https://resolver.test/ts?t={time}\",\"start\":" + (now - 120_000L) + ",\"window\":60000}",
                    Timeshift.class);
            Result result = new Result();
            result.setUrl("https://example.test/first.m3u8");
            result.setTimeshift(ts);
            PlaySpec spec = PlaySpec.from(result, "key", MediaMetadata.EMPTY);
            ReflectionHelpers.setField(manager, "spec", spec);
            ReflectionHelpers.callInstanceMethod(manager.getTimeshift(), "start",
                    ReflectionHelpers.ClassParameter.from(PlaySpec.class, spec));
            assertTrue(manager.getTimeshift().isActive());
        }
    }

    private static final class TestManager extends PlayerManager {
        final CommandPlayer commands;
        final boolean live;
        boolean seekable;
        String trace = "fixture-session";

        TestManager(CommandPlayer commands, boolean live, boolean seekable) {
            super(null);
            this.commands = commands;
            this.live = live;
            this.seekable = seekable;
        }

        @Override public boolean canSeek() { return seekable; }
        @Override public boolean isLive() { return live; }
        @Override public String getPlaybackTraceId() { return trace; }
        @Override public long getPosition() { return commands.getCurrentPosition(); }
        @Override public long getDuration() { return commands.getDuration(); }
        @Override public void clear() { }
        @Override public void stop() { }
    }

    private static final class CommandPlayer extends SimpleBasePlayer {
        final List<Long> seeks = new ArrayList<>();
        final List<Integer> seekCommands = new ArrayList<>();
        private State state;

        CommandPlayer() {
            this(30_000, 60_000);
        }

        CommandPlayer(long positionMs, long durationMs) {
            super(Looper.getMainLooper());
            state = new State.Builder()
                    .setAvailableCommands(new Player.Commands.Builder().addAllCommands().build())
                    .setPlaybackState(Player.STATE_READY)
                    .setContentPositionMs(positionMs)
                    .setPlaylist(Collections.singletonList(new MediaItemData.Builder("fixture")
                            .setMediaItem(MediaItem.fromUri("https://example.test/first.m3u8"))
                            .setDurationUs(durationMs * 1000L).build())).build();
        }

        @Override protected State getState() { return state; }
        @Override protected ListenableFuture<?> handleSeek(int index, long position, int command) {
            seekCommands.add(command);
            seeks.add(position);
            if (position != androidx.media3.common.C.TIME_UNSET) state = state.buildUpon().setContentPositionMs(position).build();
            return Futures.immediateVoidFuture();
        }
        @Override protected ListenableFuture<?> handleSetPlayWhenReady(boolean ready) {
            state = state.buildUpon().setPlayWhenReady(ready, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST).build();
            return Futures.immediateVoidFuture();
        }
        @Override protected ListenableFuture<?> handleSetVideoOutput(Object videoOutput) {
            return Futures.immediateVoidFuture();
        }
        @Override protected ListenableFuture<?> handleClearVideoOutput(Object videoOutput) {
            return Futures.immediateVoidFuture();
        }
        @Override protected ListenableFuture<?> handleRelease() {
            return Futures.immediateVoidFuture();
        }
    }

    private static final class TestModel extends LiveViewModel {
        int urlRequests;
        @Override public void getEpg(Channel channel) { }
        @Override public void getUrl(Channel channel) { urlRequests++; }
    }

    public static class TestApp extends App {
        @Override public void onCreate() { Init.set(this); }
    }
}
