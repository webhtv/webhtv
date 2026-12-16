package com.fongmi.android.tv.ui.dialog;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.net.Uri;
import android.os.Environment;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.TrackGroup;
import androidx.media3.common.Tracks;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.DialogTrackBinding;
import com.fongmi.android.tv.databinding.DialogTrackTranslationBinding;
import com.fongmi.android.tv.player.PlayerManager;
import com.fongmi.android.tv.player.subtitle.SubtitleSelection;
import com.fongmi.android.tv.player.subtitle.SubtitleSource;
import com.fongmi.android.tv.player.subtitle.SubtitleTranslation;
import com.fongmi.android.tv.setting.DanmakuSettingTest;
import com.fongmi.android.tv.setting.SubtitleTranslationSetting;
import com.fongmi.android.tv.utils.SubtitleArchive;
import com.fongmi.android.tv.utils.Util;
import com.github.catvod.utils.Path;
import com.github.catvod.utils.Prefers;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.util.ReflectionHelpers;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.RejectedExecutionException;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = DanmakuSettingTest.TestApp.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class TrackTranslationTest {

    @Before
    public void setUp() {
        Prefers.getPrefers().edit().clear().commit();
    }

    @Test
    public void trackDialogShowsTranslateOnlyForPrimaryTextTrackAndOpensPanel() throws Exception {
        FragmentActivity activity = Robolectric.buildActivity(FragmentActivity.class).create().start().resume().get();
        activity.setTheme(R.style.Theme_App);
        FakeTranslationPlayer player = FakeTranslationPlayer.create();

        TrackDialog textDialog = TrackDialog.create().player(player).type(C.TRACK_TYPE_TEXT);
        textDialog.setShowsDialog(false);
        activity.getSupportFragmentManager().beginTransaction().add(textDialog, "track-text").commitNow();
        DialogTrackBinding textBinding = ReflectionHelpers.getField(textDialog, "binding");
        assertNotNull(textBinding);
        assertEquals(View.VISIBLE, textBinding.translate.getVisibility());

        // Switching to secondary subtitle hides translate action.
        textBinding.secondary.performClick();
        assertEquals(View.GONE, textBinding.translate.getVisibility());
        textBinding.secondary.performClick();
        assertEquals(View.VISIBLE, textBinding.translate.getVisibility());

        // Clicking translate closes TrackDialog and opens TrackTranslationDialog sheet.
        textBinding.translate.performClick();
        activity.getSupportFragmentManager().executePendingTransactions();
        List<Fragment> fragments = activity.getSupportFragmentManager().getFragments();
        Fragment sheet = fragments.stream()
                .filter(f -> f instanceof TrackTranslationDialog.BottomSheet || f instanceof TrackTranslationDialog.SideSheet)
                .findFirst().orElse(null);
        assertNotNull(sheet);
        if (Util.isLeanback()) {
            assertTrue(sheet instanceof TrackTranslationDialog.SideSheet);
        } else {
            assertTrue(sheet instanceof TrackTranslationDialog.BottomSheet);
        }

        TrackDialog audioDialog = TrackDialog.create().player(player).type(C.TRACK_TYPE_AUDIO);
        audioDialog.setShowsDialog(false);
        activity.getSupportFragmentManager().beginTransaction().add(audioDialog, "track-audio").commitNow();
        DialogTrackBinding audioBinding = ReflectionHelpers.getField(audioDialog, "binding");
        assertEquals(View.GONE, audioBinding.translate.getVisibility());
    }

    @Test
    @Config(sdk = 28, application = DanmakuSettingTest.TestApp.class, qualifiers = "w800dp-h400dp-land")
    public void fullscreenLandscapeMobileOpensSideSheet() throws Exception {
        FragmentActivity activity = Robolectric.buildActivity(FragmentActivity.class).create().start().resume().get();
        activity.setTheme(R.style.Theme_App);
        activity.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN);
        FakeTranslationPlayer player = FakeTranslationPlayer.create();

        TrackTranslationDialog.create().player(player).show(activity);
        activity.getSupportFragmentManager().executePendingTransactions();
        boolean openedSide = activity.getSupportFragmentManager().getFragments().stream()
                .anyMatch(TrackTranslationDialog.SideSheet.class::isInstance);
        assertTrue(openedSide);
    }

    @Test
    public void panelTriggersWholeLiveStopProgressAndKeepsFocusOnUpdates() throws Exception {
        SubtitleTranslationSetting.put(SubtitleTranslationSetting.Service.GOOGLE_GTX, true, null, null, null);
        FragmentActivity activity = Robolectric.buildActivity(FragmentActivity.class).create().start().resume().get();
        activity.setTheme(R.style.Theme_App);
        FakeTranslationPlayer player = FakeTranslationPlayer.create();
        player.primary = new SubtitleSource(Uri.parse("file:///tmp/en.srt"), MimeTypes.APPLICATION_SUBRIP, "English.srt");
        player.canLivePrimary = true;
        player.canLiveSecondary = true;

        TrackTranslationDialog.create().player(player).show(activity);
        activity.getSupportFragmentManager().executePendingTransactions();
        Fragment sheet = activity.getSupportFragmentManager().getFragments().stream()
                .filter(f -> f instanceof TrackTranslationDialog.BottomSheet || f instanceof TrackTranslationDialog.SideSheet)
                .findFirst().orElseThrow();
        DialogTrackTranslationBinding binding = ReflectionHelpers.getField(sheet, "binding");
        assertNotNull(binding);
        assertEquals(SubtitleTranslationSetting.TARGET_LANGUAGES.size(), binding.languages.getChildCount());
        assertEquals(1, binding.wholeActions.getChildCount());
        assertEquals(2, binding.liveActions.getChildCount());
        assertEquals(View.VISIBLE, binding.settingsButton.getVisibility());
        assertEquals(View.GONE, binding.stopButton.getVisibility());
        assertEquals(View.GONE, binding.exportButton.getVisibility());

        // Start whole-track translation and verify progress/service banner without rebuilding action rows.
        View wholeRow = binding.wholeActions.getChildAt(0);
        wholeRow.performClick();
        assertEquals(1, player.wholeCalls);
        assertEquals(View.VISIBLE, binding.stopButton.getVisibility());
        assertEquals(View.VISIBLE, binding.statusBanner.getVisibility());
        player.progress = new SubtitleTranslation.Progress(42, 120);
        player.notifyListeners();
        assertTrue(binding.statusBanner.getText().toString().contains("42"));
        assertTrue(binding.statusBanner.getText().toString().contains(activity.getString(player.activeService.label)));
        player.activeService = null;
        player.notifyListeners();
        assertTrue(binding.statusBanner.getText().toString().contains("42"));
        player.activeService = SubtitleTranslationSetting.Service.DEEPL;
        player.notifyListeners();
        assertTrue(binding.statusBanner.getText().toString().contains("DeepL"));
        assertEquals("Progress update must preserve existing action views", wholeRow, binding.wholeActions.getChildAt(0));

        // Completed track reveals export button; stop hides stop button.
        player.lastTrack = new SubtitleTranslation.TranslatedTrack(new File("/tmp/out.srt"), MimeTypes.APPLICATION_SUBRIP, "English [zh-CN]", "zh-CN");
        player.notifyListeners();
        assertEquals(View.VISIBLE, binding.exportButton.getVisibility());

        binding.stopButton.performClick();
        assertEquals(1, player.stopCalls);
        assertEquals(View.GONE, binding.stopButton.getVisibility());
        assertEquals(View.GONE, binding.statusBanner.getVisibility());

        // Live translation and language switch forwarding.
        binding.liveActions.getChildAt(0).performClick();
        assertEquals(1, player.liveCalls);
        assertTrue(player.liveRunning);
        binding.languages.getChildAt(2).performClick();
        assertEquals(SubtitleTranslationSetting.TARGET_LANGUAGES.get(2), player.liveLanguage);
        assertFalse(SubtitleTranslationSetting.TARGET_LANGUAGES.isEmpty());
    }

    @Test
    public void exportRetainsWhileQueuedAndReleasesOnCompletionAndRejection() throws Exception {
        FragmentActivity activity = Robolectric.buildActivity(FragmentActivity.class).create().start().resume().get();
        File tempRoot = Files.createTempDirectory("track-export-test").toFile();
        Path.setRootOverride(tempRoot);
        try {
            java.nio.file.Path root = Files.createDirectories(Path.cache("subtitle/").toPath());
            java.nio.file.Path dir = Files.createDirectories(root.resolve("translation-player/item1"));
            File file = Files.writeString(dir.resolve("out.vtt"), "WEBVTT\n\n00:00:01.000 --> 00:00:02.000\nHello\n").toFile();
            String name = "Movie-" + UUID.randomUUID();
            SubtitleTranslation.TranslatedTrack track = new SubtitleTranslation.TranslatedTrack(file, MimeTypes.TEXT_VTT, name, "zh-CN");

            List<Runnable> queued = new ArrayList<>();
            var prune = SubtitleArchive.class.getDeclaredMethod("pruneCache", java.nio.file.Path.class, java.nio.file.Path.class, long.class);
            prune.setAccessible(true);
            SubtitleArchive.retain(file);
            TrackTranslationDialog.Controller.exportTrack(activity.getApplicationContext(), track, queued::add);
            SubtitleArchive.release(file);
            assertEquals(1, queued.size());

            // While queued, cache pruning must not delete the retained translated file.
            prune.invoke(null, root, null, 0L);
            assertTrue("Queued export file must remain retained", file.isFile());

            queued.get(0).run();
            File downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
            File exported = new File(downloads, name + ".vtt");
            assertEquals(Files.readString(file.toPath()), Files.readString(exported.toPath()));
            prune.invoke(null, root, null, 0L);
            assertFalse("Completed export must release retain pin", file.exists());

            // Rejected submission must also release the retain pin immediately.
            java.nio.file.Path dir2 = Files.createDirectories(root.resolve("translation-player/item2"));
            File file2 = Files.writeString(dir2.resolve("out2.vtt"), "WEBVTT\n").toFile();
            SubtitleTranslation.TranslatedTrack track2 = new SubtitleTranslation.TranslatedTrack(file2, MimeTypes.TEXT_VTT, "Movie2 [zh-CN]", "zh-CN");
            TrackTranslationDialog.Controller.exportTrack(activity.getApplicationContext(), track2, r -> {
                throw new RejectedExecutionException("shutdown");
            });
            prune.invoke(null, root, null, 0L);
            assertFalse("Rejected export must release retain pin", file2.exists());

            var invalid = Files.createDirectories(root.resolve("translation-player/missing"));
            var marker = Files.writeString(invalid.resolve("marker"), "invalid source");
            var badTrack = new SubtitleTranslation.TranslatedTrack(invalid.toFile(), MimeTypes.TEXT_VTT, name, "zh-CN");
            TrackTranslationDialog.Controller.exportTrack(activity.getApplicationContext(), badTrack, Runnable::run);
            prune.invoke(null, root, null, 0L);
            assertFalse("Failed export must release retain pin", Files.exists(marker));
        } finally {
            Path.setRootOverride(null);
        }
    }

    static final class FakeTranslationPlayer extends PlayerManager {
        SubtitleSource primary;
        SubtitleSource secondary;
        boolean canLivePrimary;
        boolean canLiveSecondary;
        boolean wholeRunning;
        boolean liveRunning;
        String liveLanguage;
        SubtitleTranslation.Progress progress;
        SubtitleTranslationSetting.Service activeService = SubtitleTranslationSetting.Service.GOOGLE_GTX;
        SubtitleTranslation.TranslatedTrack lastTrack;
        int wholeCalls;
        int liveCalls;
        int stopCalls;
        CopyOnWriteArraySet<Runnable> listeners;
        Tracks tracks;

        private FakeTranslationPlayer() {
            super(null);
        }

        static FakeTranslationPlayer create() throws Exception {
            Class<?> unsafe = Class.forName("sun.misc.Unsafe");
            var field = unsafe.getDeclaredField("theUnsafe");
            field.setAccessible(true);
            FakeTranslationPlayer p = (FakeTranslationPlayer) unsafe.getMethod("allocateInstance", Class.class).invoke(field.get(null), FakeTranslationPlayer.class);
            p.listeners = new CopyOnWriteArraySet<>();
            p.activeService = SubtitleTranslationSetting.Service.GOOGLE_GTX;
            Format textFormat = new Format.Builder().setId("1").setSampleMimeType(MimeTypes.APPLICATION_SUBRIP).setLabel("English").build();
            Tracks.Group textGroup = new Tracks.Group(new TrackGroup("text-1", textFormat), false, new int[]{C.FORMAT_HANDLED}, new boolean[]{true});
            p.tracks = new Tracks(List.of(textGroup));
            return p;
        }

        void notifyListeners() {
            for (Runnable r : listeners) r.run();
        }

        @Override public boolean isReleased() { return false; }
        @Override public boolean isEmpty() { return false; }
        @Override public boolean isVod() { return true; }
        @Override public boolean supportsSecondarySubtitle() { return true; }
        @Override public boolean haveTrack(int type) { return type == C.TRACK_TYPE_TEXT; }
        @Override public Tracks getCurrentTracks() { return tracks; }
        @Override public boolean isPrimarySubtitleSelected(Format format) { return false; }
        @Override public boolean isSecondarySubtitleSelected(Format format) { return false; }
        @Override public String getKey() { return "k1"; }
        @Override public String getPlaybackTraceId() { return "t1"; }
        @Override public String getSubtitlePlaybackId() { return "t1:1"; }
        @Override public String getUrl() { return "https://example.com/v.m3u8"; }
        @Override public SubtitleSelection getSubtitleSelection() { return new SubtitleSelection(this, "t1:1", 1L, primary, secondary); }
        @Override public boolean startWholeSubtitleTranslation(SubtitleSource source, String language) {
            wholeCalls++; wholeRunning = true; liveRunning = false; progress = new SubtitleTranslation.Progress(0, 120); notifyListeners(); return true;
        }
        @Override public boolean startLiveSubtitleTranslation(boolean secondary, String language) {
            liveCalls++; liveRunning = true; wholeRunning = false; liveLanguage = language; notifyListeners(); return true;
        }
        @Override public boolean setLiveSubtitleTranslationLanguage(String language) { liveLanguage = language; notifyListeners(); return true; }
        @Override public void stopSubtitleTranslation() { stopCalls++; wholeRunning = false; liveRunning = false; notifyListeners(); }
        @Override public boolean isWholeSubtitleTranslationRunning() { return wholeRunning; }
        @Override public boolean isLiveSubtitleTranslationRunning() { return liveRunning; }
        @Override public boolean hasActiveSubtitleTranslation() { return wholeRunning || liveRunning; }
        @Override public @Nullable SubtitleTranslation.Progress getSubtitleTranslationProgress() { return progress; }
        @Override public @Nullable SubtitleTranslationSetting.Service getActiveSubtitleTranslationService() { return activeService; }
        @Override public @Nullable String getLiveSubtitleTranslationLanguage() { return liveLanguage; }
        @Override public @Nullable SubtitleTranslation.TranslatedTrack getLastTranslatedSubtitle() { return lastTrack; }
        @Override public boolean canLiveTranslateSubtitle(boolean secondary) { return secondary ? canLiveSecondary : canLivePrimary; }
        @Override public void addSubtitleTranslationListener(Runnable listener) { listeners.add(listener); }
        @Override public void removeSubtitleTranslationListener(Runnable listener) { listeners.remove(listener); }
    }
}
