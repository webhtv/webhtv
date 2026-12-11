package com.fongmi.android.tv.ui.custom;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.util.AttributeSet;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.media3.common.Format;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.player.MediaBadgeResolver;
import com.fongmi.android.tv.player.MediaBadgeCatalog.Group;
import com.fongmi.android.tv.player.AudioPlaybackDiagnostics;
import com.fongmi.android.tv.player.engine.PlayerEngine;
import com.fongmi.android.tv.player.PlayerManager;
import com.fongmi.android.tv.setting.PlayerSetting;
import com.google.android.flexbox.FlexboxLayout;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.util.ReflectionHelpers;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = App.class, shadows = PlayerOsdMediaBadgeReuseTest.PlayerShadow.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class PlayerOsdMediaBadgeReuseTest {

    private boolean originalBadges;
    private boolean originalPersistent;

    @Before
    public void enableMediaBadges() {
        originalBadges = PlayerSetting.isDisplayMediaBadges();
        originalPersistent = PlayerSetting.isDisplayMediaBadgesPersistent();
        PlayerSetting.putDisplayMediaBadges(true);
        PlayerSetting.putDisplayMediaBadgesPersistent(true);
    }

    @After
    public void restoreSettings() {
        PlayerSetting.putDisplayMediaBadges(originalBadges);
        PlayerSetting.putDisplayMediaBadgesPersistent(originalPersistent);
    }

    @Test
    public void unchangedResolvedBadgesKeepTheExistingViewsAndReadCurrentMedia() {
        Fixture fixture = new Fixture();
        fixture.bind();
        assertEquals(5, fixture.container.getChildCount());
        assertEquals(List.of("24FPS", "8MBPS", "MKV"), fixture.badgeTexts());
        View firstBadge = fixture.container.getChildAt(0);

        fixture.container.resetCalls();
        for (int i = 0; i < 6; i++) fixture.bind();

        assertTrue(firstBadge == fixture.container.getChildAt(0));
        assertEquals(7, fixture.player.videoReads);
        assertEquals("stable badge content must not rebuild the child container", 0, fixture.container.removals);
        assertEquals(0, fixture.container.additions);
        assertEquals(List.of("24FPS", "8MBPS", "MKV"), fixture.badgeTexts());
        assertEquals(View.VISIBLE, fixture.container.getVisibility());
    }

    @Test
    public void changedBadgeRecordsRebuildExactlyOnceThenBecomeStable() {
        Fixture fixture = new Fixture();
        fixture.bind();
        fixture.container.resetCalls();
        fixture.player.video = video(3840, 2160, 60f, 15_000_000, "video/webm");

        fixture.bind();
        assertEquals(1, fixture.container.removals);
        assertEquals(5, fixture.container.additions);
        assertEquals(List.of("60FPS", "15MBPS", "WEBM"), fixture.badgeTexts());

        fixture.container.resetCalls();
        fixture.bind();
        assertEquals(0, fixture.container.removals);
        assertEquals(0, fixture.container.additions);
        assertEquals(List.of("60FPS", "15MBPS", "WEBM"), fixture.badgeTexts());
    }

    @Test
    public void disabledBadgesClearTheCacheAndVisibilityRestorationStillRebuilds() {
        Fixture fixture = new Fixture();
        fixture.bind();
        fixture.container.resetCalls();
        PlayerSetting.putDisplayMediaBadges(false);
        fixture.bind();
        assertEquals(View.GONE, fixture.container.getVisibility());
        assertEquals(0, fixture.container.removals);

        PlayerSetting.putDisplayMediaBadges(true);
        fixture.bind();
        assertEquals(View.VISIBLE, fixture.container.getVisibility());
        assertEquals(1, fixture.container.removals);
        assertEquals(5, fixture.container.additions);
        assertEquals(List.of("24FPS", "8MBPS", "MKV"), fixture.badgeTexts());
    }

    @Test
    public void sameScenarioBadgesRemainPixelIdenticalForVisualReview() throws IOException {
        Fixture fixture = new Fixture();
        fixture.bind();
        fixture.resize(1280, 720);
        String directory = System.getenv("WEBHTV_TVPERF_EVIDENCE_DIR");
        if (directory == null || directory.isEmpty()) return;
        File folder = new File(directory);
        if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("Cannot create capture directory");
        Bitmap bitmap = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(0xFF101010);
        fixture.root.draw(new Canvas(bitmap));
        try (FileOutputStream output = new FileOutputStream(new File(folder, "c36-current.png"))) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally {
            bitmap.recycle();
        }
    }

    @Test
    @Config(shadows = {PlayerShadow.class, BadgeInputShadow.class})
    public void distinctBadgeRecordsWithEqualSerializedTextStillRebuildCorrectly() {
        BadgeInputShadow.badges = List.of(new MediaBadgeResolver.MediaBadge("A|FRAME_RATE:null:B", Group.VIDEO_CODEC, null));
        Fixture fixture = new Fixture();
        fixture.bind();
        assertEquals(List.of("A|FRAME_RATE:null:B"), fixture.badgeTexts());
        fixture.container.resetCalls();

        BadgeInputShadow.badges = List.of(new MediaBadgeResolver.MediaBadge("A", Group.VIDEO_CODEC, null),
                new MediaBadgeResolver.MediaBadge("B", Group.FRAME_RATE, null));
        fixture.bind();
        assertEquals("changed badge records must not collide with delimiter text", 2, fixture.container.getChildCount());
        assertEquals(List.of("A", "B"), fixture.badgeTexts());
        assertEquals(1, fixture.container.removals);
        assertEquals(2, fixture.container.additions);
        fixture.container.resetCalls();
        fixture.bind();
        assertEquals(0, fixture.container.removals);
    }

    @Test
    @Config(shadows = {PlayerShadow.class, BadgeInputShadow.class})
    public void recordOrderAndEmptyOutputRetainRebuildAndVisibilityRules() {
        BadgeInputShadow.badges = List.of(new MediaBadgeResolver.MediaBadge("First", Group.VIDEO_CODEC, null),
                new MediaBadgeResolver.MediaBadge("Second", Group.FRAME_RATE, null));
        Fixture fixture = new Fixture();
        fixture.bind();
        assertEquals(List.of("First", "Second"), fixture.badgeTexts());
        BadgeInputShadow.badges = List.of(new MediaBadgeResolver.MediaBadge("Second", Group.FRAME_RATE, null),
                new MediaBadgeResolver.MediaBadge("First", Group.VIDEO_CODEC, null));
        fixture.bind();
        assertEquals(List.of("Second", "First"), fixture.badgeTexts());
        BadgeInputShadow.badges = List.of();
        fixture.bind();
        assertEquals(View.GONE, fixture.container.getVisibility());
        BadgeInputShadow.badges = List.of(new MediaBadgeResolver.MediaBadge("First", Group.VIDEO_CODEC, null));
        fixture.container.resetCalls();
        fixture.bind();
        assertEquals(List.of("First"), fixture.badgeTexts());
        assertEquals(View.VISIBLE, fixture.container.getVisibility());
        assertEquals(1, fixture.container.removals);
    }

    @Test
    @Config(shadows = {PlayerShadow.class, BadgeInputShadow.class})
    public void equalTextStillRebuildsWhenGroupOrPlateChanges() {
        BadgeInputShadow.badges = List.of(new MediaBadgeResolver.MediaBadge("", Group.RESOLUTION, "gr_1080p"));
        Fixture fixture = new Fixture();
        fixture.bind();
        View original = fixture.container.getChildAt(0);
        fixture.container.resetCalls();
        BadgeInputShadow.badges = List.of(new MediaBadgeResolver.MediaBadge("", Group.DYNAMIC_RANGE, "gr_1080p"));
        fixture.bind();
        assertEquals(1, fixture.container.removals);
        assertTrue(original != fixture.container.getChildAt(0));
        View changedGroup = fixture.container.getChildAt(0);
        fixture.container.resetCalls();
        BadgeInputShadow.badges = List.of(new MediaBadgeResolver.MediaBadge("", Group.DYNAMIC_RANGE, "gr_4k"));
        fixture.bind();
        assertEquals(1, fixture.container.removals);
        assertTrue(changedGroup != fixture.container.getChildAt(0));
    }

    @Test
    public void controlsFullscreenAndMissingPlayerKeepOriginalVisibilityRules() {
        Fixture fixture = new Fixture();
        fixture.bind();
        PlayerSetting.putDisplayMediaBadgesPersistent(false);
        ReflectionHelpers.setField(fixture.controller, "controlsVisible", false);
        fixture.bind();
        assertEquals(View.GONE, fixture.container.getVisibility());
        ReflectionHelpers.setField(fixture.controller, "controlsVisible", true);
        fixture.bind();
        assertEquals(View.VISIBLE, fixture.container.getVisibility());
        fixture.fullscreen = false;
        fixture.bind();
        assertEquals(View.GONE, fixture.container.getVisibility());
        fixture.fullscreen = true;
        fixture.bind();
        assertEquals(View.VISIBLE, fixture.container.getVisibility());
        ReflectionHelpers.callInstanceMethod(fixture.controller, "setMediaBadges",
                ReflectionHelpers.ClassParameter.from(PlayerManager.class, null));
        assertEquals(View.GONE, fixture.container.getVisibility());
        fixture.bind();
        assertEquals(View.VISIBLE, fixture.container.getVisibility());
        PlayerSetting.putDisplayMediaBadges(false);
        assertEquals(false, ReflectionHelpers.callInstanceMethod(fixture.controller, "renderMediaBadgesOnly"));
        assertEquals(View.GONE, fixture.container.getVisibility());
        PlayerSetting.putDisplayMediaBadges(true);
        fixture.container.resetCalls();
        fixture.bind();
        assertEquals(1, fixture.container.removals);
    }

    @Implements(MediaBadgeResolver.class)
    public static class BadgeInputShadow {
        static List<MediaBadgeResolver.MediaBadge> badges = List.of();

        @Implementation
        protected static List<MediaBadgeResolver.MediaBadge> resolve(Format video, PlayerEngine.VideoPlaybackDetails details,
                AudioPlaybackDiagnostics.Track audio, String url, String title) {
            return badges;
        }
    }

    private static Format video(int width, int height, float frameRate, int bitrate, String container) {
        return new Format.Builder().setWidth(width).setHeight(height).setSampleMimeType("video/avc")
                .setCodecs("avc1.640028").setContainerMimeType(container).setFrameRate(frameRate).setAverageBitrate(bitrate).build();
    }

    private static final class Fixture {
        final PlayerManager playerManager = new PlayerManager(null);
        final PlayerShadow player = Shadow.extract(playerManager);
        final View root;
        final CountingFlexbox container;
        final PlayerOsdController controller;
        boolean fullscreen = true;

        Fixture() {
            player.video = video(1920, 1080, 24f, 8_000_000, "video/x-matroska");
            Context context = new ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_App);
            LayoutInflater inflater = LayoutInflater.from(context).cloneInContext(context);
            inflater.setFactory2(new LayoutInflater.Factory2() {
                @Override
                public View onCreateView(View parent, String name, Context context, AttributeSet attrs) {
                    int id = attrs.getAttributeResourceValue("http://schemas.android.com/apk/res/android", "id", 0);
                    return name.equals(FlexboxLayout.class.getName()) && id == R.id.osdMediaBadges
                            ? new CountingFlexbox(context, attrs) : null;
                }

                @Override
                public View onCreateView(String name, Context context, AttributeSet attrs) {
                    return onCreateView(null, name, context, attrs);
                }
            });
            root = inflater.inflate(R.layout.view_player_osd, null, false);
            container = root.findViewById(R.id.osdMediaBadges);
            controller = new PlayerOsdController(root, root.findViewById(R.id.osdTopLeft), root.findViewById(R.id.osdTopRight),
                    root.findViewById(R.id.osdBottomLeft), root.findViewById(R.id.osdBottomRight),
                    root.findViewById(R.id.osdDiagnostics), root.findViewById(R.id.osdMiniProgress),
                    new PlayerOsdController.Source() {
                        @Override
                        public PlayerManager getPlayer() { return playerManager; }

                        @Override
                        public String getTitle() { return ""; }

                        @Override
                        public boolean isFullscreen() { return fullscreen; }
                    }, 14f);
            ReflectionHelpers.setField(controller, "controlsVisible", true);
            resize(1280, 720);
            container.resetCalls();
        }

        void bind() {
            ReflectionHelpers.callInstanceMethod(controller, "setMediaBadges",
                    ReflectionHelpers.ClassParameter.from(PlayerManager.class, playerManager));
        }

        void resize(int width, int height) {
            root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
            root.layout(0, 0, width, height);
        }

        List<String> badgeTexts() {
            List<String> result = new ArrayList<>();
            for (int i = 0; i < container.getChildCount(); i++) {
                View badge = container.getChildAt(i);
                if (!(badge instanceof LinearLayout)) continue;
                LinearLayout row = (LinearLayout) badge;
                for (int j = 0; j < row.getChildCount(); j++) {
                    View child = row.getChildAt(j);
                    if (child instanceof TextView) result.add(((TextView) child).getText().toString());
                }
            }
            return result;
        }
    }

    public static class CountingFlexbox extends FlexboxLayout {
        int removals;
        int additions;

        public CountingFlexbox(Context context, AttributeSet attrs) {
            super(context, attrs);
        }

        @Override
        public void removeAllViews() {
            removals++;
            super.removeAllViews();
        }

        @Override
        public void addView(View child) {
            additions++;
            super.addView(child);
        }

        void resetCalls() {
            removals = 0;
            additions = 0;
        }
    }

    @Implements(PlayerManager.class)
    public static class PlayerShadow {
        Format video;
        int videoReads;

        @Implementation
        protected void __constructor__(PlayerManager.Callback callback) {}

        @Implementation
        protected Format getVideoFormat() { videoReads++; return video; }

        @Implementation
        protected String getUrl() { return null; }
    }
}
