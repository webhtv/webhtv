package com.fongmi.android.tv.ui.audio;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.Application;
import android.content.Intent;
import android.view.LayoutInflater;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.service.PlaybackService;
import com.fongmi.android.tv.ui.activity.VideoActivity;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.annotation.GraphicsMode;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = 28, application = Application.class, qualifiers = "w360dp-h640dp-mdpi")
public class AudioMiniPlayerTest {
    private final AudioMiniSession session = AudioMiniSession.INSTANCE;
    private final Songs songs = new Songs();
    private ActivityController<Activity> controller;
    private Activity activity;
    private VideoAudioMiniPlayer player;
    private FrameLayout content;

    private static class Songs implements AudioMiniSession.Owner {
        private final String[] titles = {"Clair de lune", "Rêverie", "Arabesque"};
        int index;
        boolean playing = true;
        boolean available = true;
        Activity expandedFrom;

        public AudioMiniSession.Track miniTrack() {
            return available ? new AudioMiniSession.Track(titles[index], index == 2 ? "" : "Claude Debussy", "", playing, index > 0, index < titles.length - 1) : null;
        }

        public void miniToggle() { playing = !playing; AudioMiniSession.INSTANCE.changed(this); }
        public void miniPrevious() { index--; AudioMiniSession.INSTANCE.changed(this); }
        public void miniNext() { index++; AudioMiniSession.INSTANCE.changed(this); }
        public void miniClose() { AudioMiniSession.INSTANCE.clear(this); }
        public void miniExpand(Activity host) { expandedFrom = host; }
    }

    @Before public void setUp() {
        controller = Robolectric.buildActivity(Activity.class);
        activity = controller.get();
        activity.setTheme(R.style.Theme_App);
        controller.setup();
        content = activity.findViewById(android.R.id.content);
        new com.fongmi.android.tv.App();
        com.github.catvod.Init.set(activity.getApplicationContext());
        player = new VideoAudioMiniPlayer(activity);
        session.clear(session.owner());
        player.onResume();
    }

    @After public void tearDown() {
        player.onPause();
        session.clear(session.owner());
        AudioMiniPlayer.deactivateForFull(null);
        controller.pause().stop().destroy();
    }

    public static class OwnershipVideoActivity extends VideoActivity {
        PlaybackService boundService;
        boolean owner;
        @Override protected PlaybackService service() { return boundService; }
        @Override protected boolean isOwner() { return owner; }
        @Override public AudioMiniSession.Track miniTrack() {
            return owner ? new AudioMiniSession.Track("Current song", "Artist", "", true, false, true) : null;
        }
        void deliver(Intent intent) { super.onNewIntent(intent); }
    }

    private static class RecordingPlaybackService extends PlaybackService {
        int historySyncs, historyClears, shutdowns;
        boolean keepAlive = true;
        @Override public void syncAudioHistoryProgress(boolean force) { historySyncs++; }
        @Override public void clearAudioHistoryRecord() { historyClears++; }
        @Override public void setKeepAlive(boolean value) { keepAlive = value; }
        @Override public void shutdown() { shutdowns++; }
    }

    @Test public void actualVideoOwnerRetiresLegacyActiveStateWithoutStoppingService() throws Exception {
        OwnershipVideoActivity video = Robolectric.buildActivity(OwnershipVideoActivity.class).get();
        RecordingPlaybackService service = new RecordingPlaybackService();
        video.boundService = service;
        video.owner = true;
        activateLegacy();
        refreshVideoMini(video);
        assertFalse("new Video owner must retire the legacy floating-player state", AudioMiniPlayer.isActive());
        assertEquals(1, service.historySyncs);
        assertEquals(1, service.historyClears);
        assertFalse(service.keepAlive);
        assertEquals(0, service.shutdowns);
        refreshVideoMini(video);
        assertEquals("later metadata refreshes must not repeat the handoff", 1, service.historyClears);
    }

    @Test public void nonownerAndUnboundVideoCannotRetireLegacyState() throws Exception {
        OwnershipVideoActivity video = Robolectric.buildActivity(OwnershipVideoActivity.class).get();
        RecordingPlaybackService service = new RecordingPlaybackService();
        activateLegacy();
        video.owner = true;
        refreshVideoMini(video);
        assertTrue(AudioMiniPlayer.isActive());
        video.boundService = service;
        video.owner = false;
        refreshVideoMini(video);
        assertTrue(AudioMiniPlayer.isActive());
        assertEquals(0, service.historySyncs);
        assertEquals(0, service.historyClears);
        assertTrue(service.keepAlive);
        assertEquals(0, service.shutdowns);
    }

    @Test public void legacyLayoutStillContainsItsBackdropAndStatusViews() {
        View legacy = LayoutInflater.from(activity).inflate(R.layout.view_audio_mini_player, content, false);
        assertTrue(legacy instanceof FrameLayout);
        assertNotNull(legacy.findViewById(R.id.audioMiniBackdrop));
        assertNotNull(legacy.findViewById(R.id.audioMiniState));
        assertTrue(LayoutInflater.from(activity).inflate(R.layout.view_video_audio_mini_player, content, false)
                instanceof android.widget.LinearLayout);
    }

    @Test public void notificationReorderKeepsTheResolvedMiniSessionIntent() throws Exception {
        OwnershipVideoActivity video = Robolectric.buildActivity(OwnershipVideoActivity.class).get();
        video.owner = true;
        Intent current = new Intent().putExtra("key", "current-site").putExtra("id", "resolved-id");
        video.setIntent(current);
        Field miniMode = VideoActivity.class.getDeclaredField("mAudioMiniMode");
        miniMode.setAccessible(true);
        miniMode.setBoolean(video, true);
        Intent notification = new Intent().addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                .putExtra("key", "old-site").putExtra("id", "initial-id");
        try {
            video.deliver(notification);
        } catch (RuntimeException error) {
            fail("mini notification expansion must not enter playback reset: " + error);
        }
        assertSame(current, video.getIntent());
        assertEquals("current-site", video.getIntent().getStringExtra("key"));
        assertEquals("resolved-id", video.getIntent().getStringExtra("id"));
        Field expanding = VideoActivity.class.getDeclaredField("mAudioMiniExpanding");
        expanding.setAccessible(true);
        assertTrue(expanding.getBoolean(video));
    }

    private static void activateLegacy() {
        AudioMiniPlayer.activate(new AudioMiniPlayer.State("legacy-key", "legacy-site", "line",
                "Old song", "Artist", "", null, 0, Result.empty(), 1000, null, 0), null);
        assertTrue(AudioMiniPlayer.isActive());
    }

    private static void refreshVideoMini(VideoActivity video) throws Exception {
        Method refresh = VideoActivity.class.getDeclaredMethod("updateAudioMiniPlayer");
        refresh.setAccessible(true);
        refresh.invoke(video);
    }

    @Test public void realControlsFollowTrackBoundariesAndCanCloseWhilePaused() {
        int browsingChildren = content.getChildCount();
        assertNull(panel());
        session.show(songs);
        assertEquals("Clair de lune", text(R.id.audioMiniTitle));
        assertEquals("Claude Debussy", text(R.id.audioMiniSubtitle));
        assertUnavailable(R.id.audioMiniPrev);
        click(R.id.audioMiniNext);
        assertEquals("Rêverie", text(R.id.audioMiniTitle));
        click(R.id.audioMiniPrev);
        assertEquals("Clair de lune", text(R.id.audioMiniTitle));
        click(R.id.audioMiniNext);
        click(R.id.audioMiniNext);
        assertUnavailable(R.id.audioMiniNext);
        assertEquals(View.GONE, content.findViewById(R.id.audioMiniSubtitle).getVisibility());
        assertEquals(activity.getString(R.string.pause), content.findViewById(R.id.audioMiniPlay).getContentDescription());
        click(R.id.audioMiniPlay);
        assertFalse(songs.playing);
        assertEquals(activity.getString(R.string.play), content.findViewById(R.id.audioMiniPlay).getContentDescription());
        click(R.id.audioMiniClose);
        assertNull(panel());
        assertEquals(browsingChildren, content.getChildCount());
    }

    @Test public void coverAndTrackTextOpenTheDisplayedSong() {
        session.show(songs);
        layOut(360, 640);
        tapChild(R.id.audioMiniCover);
        assertSame(activity, songs.expandedFrom);
        songs.expandedFrom = null;
        tapChild(R.id.audioMiniTitle);
        assertSame(activity, songs.expandedFrom);
    }

    @Test public void oldPageReleasesItsViewAndCannotControlNewPageSession() {
        session.show(songs);
        View oldClose = content.findViewById(R.id.audioMiniClose);
        ActivityController<Activity> nextController = Robolectric.buildActivity(Activity.class).setup();
        Activity nextActivity = nextController.get();
        VideoAudioMiniPlayer nextPage = new VideoAudioMiniPlayer(nextActivity);
        try {
            nextPage.onResume();
            player.onPause();
            assertNull(panel());
            oldClose.performClick();
            assertSame(songs, session.owner());
            nextActivity.findViewById(R.id.audioMiniNext).performClick();
            assertEquals("Rêverie", ((TextView) nextActivity.findViewById(R.id.audioMiniTitle)).getText().toString());
            songs.available = false;
            session.changed(songs);
            assertNull(nextActivity.findViewById(R.id.audioMiniRoot));
            songs.available = true;
            session.changed(songs);
            assertNotNull(nextActivity.findViewById(R.id.audioMiniRoot));
            assertNull(panel());
        } finally {
            nextPage.onPause();
            nextController.pause().stop().destroy();
        }
    }

    @Test public void dragStaysAboveNavigationAndInsideResizedWindow() throws IOException {
        View navigation = new View(activity);
        navigation.setId(R.id.navigation);
        content.addView(navigation, new FrameLayout.LayoutParams(-1, 56, Gravity.BOTTOM));
        songs.index = 1;
        session.show(songs);
        layOut(320, 568);
        assertInside(320, navigation.getTop());
        assertTrue(content.findViewById(R.id.audioMiniTitle).getWidth() >= 64);
        for (int id : new int[]{R.id.audioMiniPrev, R.id.audioMiniPlay, R.id.audioMiniNext, R.id.audioMiniClose}) {
            View control = content.findViewById(id);
            assertTrue(control.getWidth() >= 48 && control.getHeight() >= 48);
            assertNotNull(control.getContentDescription());
        }
        capture("portrait-320dp.png");
        View handle = content.findViewById(R.id.audioMiniInfo);
        float initialY = panel().getY();
        touch(handle, MotionEvent.ACTION_DOWN, 15, 15);
        touch(handle, MotionEvent.ACTION_MOVE, -1000, -1000);
        touch(handle, MotionEvent.ACTION_UP, -1000, -1000);
        assertTrue(panel().getY() < initialY);
        assertNull(songs.expandedFrom);
        assertInside(320, navigation.getTop());
        layOut(640, 320);
        touch(handle, MotionEvent.ACTION_DOWN, 15, 15);
        touch(handle, MotionEvent.ACTION_MOVE, 2000, 2000);
        touch(handle, MotionEvent.ACTION_UP, 2000, 2000);
        assertInside(640, navigation.getTop());
        capture("landscape-640dp.png");
    }

    private void assertUnavailable(int id) {
        View button = content.findViewById(id);
        assertTrue(button.getVisibility() != View.VISIBLE || !button.isEnabled());
        int oldIndex = songs.index;
        button.performClick();
        assertEquals(oldIndex, songs.index);
    }

    private void assertInside(int width, int bottom) {
        View panel = panel();
        assertTrue(panel.getX() >= 0 && panel.getY() >= 0);
        assertTrue(panel.getX() + panel.getWidth() <= width);
        assertTrue(panel.getY() + panel.getHeight() <= bottom);
    }

    private void layOut(int width, int height) {
        // A measured host reports its new safe bounds before laying out its overlay again.
        for (int pass = 0; pass < 2; pass++) {
            content.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
            content.layout(0, 0, width, height);
            content.getViewTreeObserver().dispatchOnGlobalLayout();
        }
    }

    private void tapChild(int id) {
        View child = content.findViewById(id);
        int[] point = new int[2];
        int[] origin = new int[2];
        child.getLocationOnScreen(point);
        panel().getLocationOnScreen(origin);
        float x = point[0] - origin[0] + child.getWidth() / 2f;
        float y = point[1] - origin[1] + child.getHeight() / 2f;
        touch(panel(), MotionEvent.ACTION_DOWN, x, y);
        touch(panel(), MotionEvent.ACTION_UP, x, y);
        org.robolectric.shadows.ShadowLooper.idleMainLooper();
    }

    private void touch(View target, int action, float x, float y) {
        MotionEvent event = MotionEvent.obtain(0, action * 16L, action, x, y, 0);
        try { target.dispatchTouchEvent(event); } finally { event.recycle(); }
    }

    private void capture(String name) throws IOException {
        String destination = System.getenv("WEBHTV_AUDIO_MINI_CAPTURE_DIR");
        if (destination == null) return;
        View panel = panel();
        Bitmap bitmap = Bitmap.createBitmap(panel.getWidth(), panel.getHeight(), Bitmap.Config.ARGB_8888);
        panel.draw(new Canvas(bitmap));
        int centerPixel = bitmap.getPixel(bitmap.getWidth() / 2, bitmap.getHeight() / 2);
        assertTrue("native view rendering contains visible pixels", (centerPixel >>> 24) > 0);
        try (FileOutputStream file = new FileOutputStream(new File(destination, name))) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, file));
        } finally {
            bitmap.recycle();
        }
    }

    private View panel() { return content.findViewById(R.id.audioMiniRoot); }
    private String text(int id) { return ((TextView) content.findViewById(id)).getText().toString(); }
    private void click(int id) { assertTrue(content.findViewById(id).performClick()); }
}
