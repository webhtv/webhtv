package com.fongmi.android.tv.ui.dialog;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.net.Uri;
import android.os.Bundle;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.LayoutInflater;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.fragment.app.FragmentFactory;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.Player;
import androidx.media3.common.TrackGroup;
import androidx.media3.common.Tracks;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.DialogDanmakuContentBinding;
import com.fongmi.android.tv.databinding.DialogTrackBinding;
import com.fongmi.android.tv.player.PlayerManager;
import com.fongmi.android.tv.player.subtitle.SubtitleSelection;
import com.fongmi.android.tv.player.subtitle.SubtitleSource;
import com.fongmi.android.tv.player.subtitle.SubtitleTimeline;
import com.fongmi.android.tv.player.subtitle.SubtitleTimeline.Cue;
import com.fongmi.android.tv.player.subtitle.SubtitleTimeline.Row;
import com.fongmi.android.tv.setting.DanmakuSettingTest;
import com.fongmi.android.tv.utils.Util;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.util.ReflectionHelpers;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = DanmakuSettingTest.TestApp.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class SubtitleContentTest {

    @Test
    public void trackDialogShowsContentAndTranslationOnlyForTextTracks() throws Exception {
        FragmentActivity activity = Robolectric.buildActivity(FragmentActivity.class).create().start().resume().get();
        activity.setTheme(R.style.Theme_App);
        FakeSubtitlePlayer player = FakeSubtitlePlayer.create("ep1", "https://example.com/1.m3u8", 0L, 0L, 60_000L);

        TrackDialog textDialog = TrackDialog.create().player(player).type(C.TRACK_TYPE_TEXT);
        textDialog.setShowsDialog(false);
        activity.getSupportFragmentManager().beginTransaction().add(textDialog, "text-track").commitNow();
        DialogTrackBinding textBinding = ReflectionHelpers.getField(textDialog, "binding");
        assertEquals(View.VISIBLE, textBinding.content.getVisibility());
        assertEquals(View.VISIBLE, textBinding.actions.getVisibility());
        assertEquals(View.VISIBLE, textBinding.translate.getVisibility());
        textBinding.content.performClick();
        activity.getSupportFragmentManager().executePendingTransactions();
        List<Fragment> fragments = activity.getSupportFragmentManager().getFragments();
        boolean openedSide = fragments.stream().anyMatch(SubtitleContentDialog.SideSheet.class::isInstance);
        boolean openedBottom = fragments.stream().anyMatch(SubtitleContentDialog.BottomSheet.class::isInstance);
        if (Util.isLeanback()) {
            assertTrue(openedSide);
            assertFalse(openedBottom);
        } else {
            assertTrue(openedBottom);
            assertFalse(openedSide);
        }

        TrackDialog audioDialog = TrackDialog.create().player(player).type(C.TRACK_TYPE_AUDIO);
        audioDialog.setShowsDialog(false);
        activity.getSupportFragmentManager().beginTransaction().add(audioDialog, "audio-track").commitNow();
        DialogTrackBinding audioBinding = ReflectionHelpers.getField(audioDialog, "binding");
        assertEquals(View.GONE, audioBinding.content.getVisibility());
        assertEquals(View.GONE, audioBinding.translate.getVisibility());

        TrackDialog videoDialog = TrackDialog.create().player(player).type(C.TRACK_TYPE_VIDEO);
        videoDialog.setShowsDialog(false);
        activity.getSupportFragmentManager().beginTransaction().add(videoDialog, "video-track").commitNow();
        DialogTrackBinding videoBinding = ReflectionHelpers.getField(videoDialog, "binding");
        assertEquals(View.GONE, videoBinding.content.getVisibility());
        assertEquals(View.GONE, videoBinding.translate.getVisibility());
        assertEquals(View.GONE, videoBinding.actions.getVisibility());
    }

    @Test
    @Config(sdk = 28, application = DanmakuSettingTest.TestApp.class, qualifiers = "w800dp-h400dp-land")
    public void fullscreenLandscapeMobileOpensSideSheet() throws Exception {
        FragmentActivity activity = Robolectric.buildActivity(FragmentActivity.class).create().start().resume().get();
        activity.setTheme(R.style.Theme_App);
        activity.getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        FakeSubtitlePlayer player = FakeSubtitlePlayer.create("ep1", "https://example.com/1.m3u8", 0L, 0L, 60_000L);
        SubtitleContentDialog.create().player(player).show(activity);
        activity.getSupportFragmentManager().executePendingTransactions();
        assertTrue(activity.getSupportFragmentManager().getFragments().stream().anyMatch(SubtitleContentDialog.SideSheet.class::isInstance));
    }

    @Test
    public void bothSheetsHaveRestorableConstructorsAndRestoreOnlyMatchingOwner() throws Exception {
        FragmentFactory factory = new FragmentFactory();
        for (Class<?> type : new Class<?>[]{SubtitleContentDialog.BottomSheet.class, SubtitleContentDialog.SideSheet.class}) {
            Fragment instance = factory.instantiate(type.getClassLoader(), type.getName());
            assertNotNull(instance);
            assertTrue(java.lang.reflect.Modifier.isPublic(type.getDeclaredConstructor().getModifiers()));
        }

        FakeSubtitlePlayer owner = FakeSubtitlePlayer.create("ep1", "https://example.com/1.m3u8", 0L, 0L, 60_000L);
        TestHostActivity host = Robolectric.buildActivity(TestHostActivity.class).create().start().resume().get();
        host.setTheme(R.style.Theme_App);
        for (Class<?> type : new Class<?>[]{SubtitleContentDialog.BottomSheet.class, SubtitleContentDialog.SideSheet.class}) {
            owner.trace = "trace-1";
            host.manager = null;
            DialogFragment original = (DialogFragment) type.getDeclaredConstructor(PlayerManager.class, boolean.class).newInstance(owner, false);
            Bundle args = original.getArguments();
            DialogFragment restored = (DialogFragment) factory.instantiate(type.getClassLoader(), type.getName());
            restored.setArguments(args);
            restored.setShowsDialog(false);
            host.getSupportFragmentManager().beginTransaction().add(restored, type.getSimpleName()).commitNow();
            assertNull(ReflectionHelpers.getField(restored, "player"));

            host.manager = owner;
            restored.onResume();
            assertSame(owner, ReflectionHelpers.getField(restored, "player"));

            owner.trace = "trace-2";
            restored.onResume();
            assertNull(ReflectionHelpers.getField(restored, "player"));
            host.getSupportFragmentManager().beginTransaction().remove(restored).commitNow();
        }
    }

    @Test
    public void realSrtAndAssLoadAsynchronouslyFilterHighlightFollowAndSeekWithOffset() throws Exception {
        File dir = Files.createTempDirectory("subtitle-panel-test").toFile();
        File srtFile = new File(dir, "primary.srt");
        File assFile = new File(dir, "secondary.ass");
        Files.writeString(srtFile.toPath(),
                "1\n00:00:01,000 --> 00:00:03,000\n第一句台词\n\n" +
                "2\n00:00:06,000 --> 00:00:09,000\n第二句关键词台词\n\n" +
                "3\n00:00:12,000 --> 00:00:15,000\n第三句台词\n", StandardCharsets.UTF_8);
        Files.writeString(assFile.toPath(),
                "[Script Info]\nScriptType: v4.00+\n\n" +
                "[V4+ Styles]\nFormat: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding\n" +
                "Style: Default,Arial,20,&H00FFFFFF,&H000000FF,&H00000000,&H00000000,0,0,0,0,100,100,0,0,1,2,2,2,10,10,10,1\n\n" +
                "[Events]\nFormat: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n" +
                "Dialogue: 0,0:00:01.00,0:00:03.00,Default,,0,0,0,,First English line\n" +
                "Dialogue: 0,0:00:06.00,0:00:09.00,Default,,0,0,0,,Second 关键词 English\n", StandardCharsets.UTF_8);
        try {
            SubtitleSource primary = new SubtitleSource(Uri.fromFile(srtFile), MimeTypes.APPLICATION_SUBRIP, "中文");
            SubtitleSource secondary = new SubtitleSource(Uri.fromFile(assFile), MimeTypes.TEXT_SSA, "English");
            // Positive offset (+2000ms) delays subtitle: cue at 6000..9000 appears at playback 8000..11000.
            FakeSubtitlePlayer player = FakeSubtitlePlayer.create("ep1", "https://example.com/1.m3u8", 2000L, 8500L, 60_000L);
            player.setSelection(primary, secondary);

            DialogDanmakuContentBinding binding = inflate();
            AtomicInteger dismissed = new AtomicInteger();
            SubtitleContentPanel panel = new SubtitleContentPanel(binding, player, dismissed::incrementAndGet, Runnable::run);
            panel.bind();
            ShadowLooper.idleMainLooper();

            SubtitleContentAdapter adapter = (SubtitleContentAdapter) binding.recycler.getAdapter();
            assertNotNull(adapter);
            assertEquals(3, adapter.getItemCount());
            assertEquals(1, adapter.getActiveIndex());
            assertTrue(binding.current.isSelected());
            assertEquals(View.VISIBLE, binding.recycler.getVisibility());
            assertEquals(View.GONE, binding.empty.getVisibility());

            // Playback in a gap (5500ms -> unshifted 3500ms, between 3000 and 6000) clears active row.
            player.positionMs = 5500L;
            assertEquals(-1, adapter.updatePlaybackPosition(player.positionMs));

            // Filter highlights keyword on both primary and secondary cues and exits follow mode.
            panel.setFilterNow("关键词");
            assertFalse(binding.current.isSelected());
            assertEquals(1, adapter.getItemCount());

            FrameLayout parent = new FrameLayout(binding.getRoot().getContext());
            SubtitleContentAdapter.ViewHolder holder = adapter.onCreateViewHolder(parent, 0);
            adapter.onBindViewHolder(holder, 0);
            assertEquals("00:08", holder.binding.time.getText().toString());
            assertEquals(View.VISIBLE, holder.binding.primary.getVisibility());
            assertEquals(View.VISIBLE, holder.binding.secondary.getVisibility());
            assertHasHighlightSpan(holder.binding.primary);
            assertHasHighlightSpan(holder.binding.secondary);

            // Click seeks to cueStart + positiveOffset = 6000 + 2000 = 8000.
            Row row = adapter.getItem(0);
            assertNotNull(row);
            panel.onItemClick(row);
            assertEquals(1, player.seekCalls);
            assertEquals(8000L, player.lastSeekMs);
            assertEquals(1, dismissed.get());

            // Clicking current clears filter and restores following.
            binding.current.performClick();
            assertTrue(binding.current.isSelected());
            assertEquals(3, adapter.getItemCount());
            panel.release();
        } finally {
            srtFile.delete();
            assFile.delete();
            dir.delete();
        }
    }

    @Test
    public void partialTrackFailureKeepsSurvivingTrack() throws Exception {
        SubtitleSource primary = new SubtitleSource(Uri.parse("file:///primary.srt"), MimeTypes.APPLICATION_SUBRIP, "Primary");
        SubtitleSource secondary = new SubtitleSource(Uri.parse("file:///secondary.srt"), MimeTypes.APPLICATION_SUBRIP, "Secondary");

        // Primary fails, secondary succeeds.
        FakeSubtitlePlayer player1 = FakeSubtitlePlayer.create("ep1", "https://example.com/1.m3u8", 0L, 1500L, 60_000L);
        player1.setSelection(primary, secondary);
        DialogDanmakuContentBinding binding1 = inflate();
        SubtitleContentPanel panel1 = new SubtitleContentPanel(binding1, player1, null, Runnable::run, () -> new SubtitleContentPanel.ReaderSession() {
            @Override public List<Cue> load(SubtitleSource source) throws IOException {
                if (source.equals(primary)) throw new IOException("primary failed");
                return List.of(new Cue(1000L, 3000L, "Surviving secondary"));
            }
            @Override public void cancel() {}
        });
        panel1.bind();
        ShadowLooper.idleMainLooper();
        SubtitleContentAdapter adapter1 = (SubtitleContentAdapter) binding1.recycler.getAdapter();
        assertEquals(View.VISIBLE, binding1.recycler.getVisibility());
        assertEquals(1, adapter1.getItemCount());
        assertNull(adapter1.getItem(0).primary());
        assertEquals("Surviving secondary", adapter1.getItem(0).secondary().text());
        panel1.release();

        // Secondary fails, primary succeeds.
        FakeSubtitlePlayer player2 = FakeSubtitlePlayer.create("ep1", "https://example.com/1.m3u8", 0L, 1500L, 60_000L);
        player2.setSelection(primary, secondary);
        DialogDanmakuContentBinding binding2 = inflate();
        SubtitleContentPanel panel2 = new SubtitleContentPanel(binding2, player2, null, Runnable::run, () -> new SubtitleContentPanel.ReaderSession() {
            @Override public List<Cue> load(SubtitleSource source) throws IOException {
                if (source.equals(secondary)) throw new IOException("secondary failed");
                return List.of(new Cue(1000L, 3000L, "Surviving primary"));
            }
            @Override public void cancel() {}
        });
        panel2.bind();
        ShadowLooper.idleMainLooper();
        SubtitleContentAdapter adapter2 = (SubtitleContentAdapter) binding2.recycler.getAdapter();
        assertEquals(View.VISIBLE, binding2.recycler.getVisibility());
        assertEquals(1, adapter2.getItemCount());
        assertEquals("Surviving primary", adapter2.getItem(0).primary().text());
        assertNull(adapter2.getItem(0).secondary());
        panel2.release();
    }

    @Test
    public void panelDistinguishesNoTrackUnsupportedEmptyFailedRetryAndNoMatch() throws Exception {
        // 1. No track selected
        FakeSubtitlePlayer noTrack = FakeSubtitlePlayer.create("ep1", "https://example.com/1.m3u8", 0L, 0L, 60_000L);
        DialogDanmakuContentBinding b1 = inflate();
        SubtitleContentPanel p1 = new SubtitleContentPanel(b1, noTrack, null, Runnable::run);
        p1.bind();
        ShadowLooper.idleMainLooper();
        assertEquals(View.VISIBLE, b1.empty.getVisibility());
        assertEquals(b1.getRoot().getContext().getString(R.string.subtitle_content_no_track), b1.empty.getText().toString());
        assertFalse(b1.current.isEnabled());
        p1.release();

        // 2. Embedded / unsupported track selected (text track selected in Tracks, but external selection has null sources)
        FakeSubtitlePlayer embedded = FakeSubtitlePlayer.create("ep1", "https://example.com/1.m3u8", 0L, 0L, 60_000L);
        Format embeddedFmt = new Format.Builder().setId("embedded-1").setSampleMimeType(MimeTypes.APPLICATION_PGS).build();
        TrackGroup group = new TrackGroup("pgs", embeddedFmt);
        embedded.tracks = new Tracks(List.of(new Tracks.Group(group, false, new int[]{C.FORMAT_HANDLED}, new boolean[]{true})));
        DialogDanmakuContentBinding b2 = inflate();
        SubtitleContentPanel p2 = new SubtitleContentPanel(b2, embedded, null, Runnable::run);
        p2.bind();
        ShadowLooper.idleMainLooper();
        assertEquals(View.VISIBLE, b2.empty.getVisibility());
        assertEquals(b2.getRoot().getContext().getString(R.string.subtitle_content_unsupported), b2.empty.getText().toString());
        assertFalse(b2.current.isEnabled());
        p2.release();

        // 3. Empty cue list
        SubtitleSource source = new SubtitleSource(Uri.parse("file:///empty.srt"), MimeTypes.APPLICATION_SUBRIP, "Empty");
        FakeSubtitlePlayer emptyPlayer = FakeSubtitlePlayer.create("ep1", "https://example.com/1.m3u8", 0L, 0L, 60_000L);
        emptyPlayer.setSelection(source, null);
        DialogDanmakuContentBinding b3 = inflate();
        SubtitleContentPanel p3 = new SubtitleContentPanel(b3, emptyPlayer, null, Runnable::run, () -> new SubtitleContentPanel.ReaderSession() {
            @Override public List<Cue> load(SubtitleSource s) { return List.of(); }
            @Override public void cancel() {}
        });
        p3.bind();
        ShadowLooper.idleMainLooper();
        assertEquals(View.VISIBLE, b3.empty.getVisibility());
        assertEquals(b3.getRoot().getContext().getString(R.string.subtitle_content_empty), b3.empty.getText().toString());
        assertFalse(b3.current.isEnabled());
        p3.release();

        // 4. Failed -> retry -> succeeds -> no match
        AtomicInteger attempts = new AtomicInteger();
        FakeSubtitlePlayer failPlayer = FakeSubtitlePlayer.create("ep1", "https://example.com/1.m3u8", 0L, 1000L, 60_000L);
        failPlayer.setSelection(source, null);
        DialogDanmakuContentBinding b4 = inflate();
        SubtitleContentPanel p4 = new SubtitleContentPanel(b4, failPlayer, null, Runnable::run, () -> new SubtitleContentPanel.ReaderSession() {
            @Override public List<Cue> load(SubtitleSource s) throws IOException {
                if (attempts.incrementAndGet() == 1) throw new IOException("network error");
                return List.of(new Cue(1000L, 3000L, "Recovered cue"));
            }
            @Override public void cancel() {}
        });
        p4.bind();
        ShadowLooper.idleMainLooper();
        assertEquals(View.VISIBLE, b4.empty.getVisibility());
        assertEquals(b4.getRoot().getContext().getString(R.string.subtitle_content_load_failed), b4.empty.getText().toString());
        assertTrue(b4.empty.isClickable());
        assertTrue(b4.current.isEnabled());
        assertEquals(b4.getRoot().getContext().getString(R.string.subtitle_content_retry), b4.current.getText().toString());

        // Retry via clicking empty message.
        b4.empty.performClick();
        ShadowLooper.idleMainLooper();
        assertEquals(2, attempts.get());
        assertEquals(View.VISIBLE, b4.recycler.getVisibility());
        assertEquals(View.GONE, b4.empty.getVisibility());

        // 5. No match
        p4.setFilterNow("nonexistent");
        assertEquals(View.VISIBLE, b4.empty.getVisibility());
        assertEquals(b4.getRoot().getContext().getString(R.string.subtitle_content_no_match), b4.empty.getText().toString());
        assertEquals(View.GONE, b4.recycler.getVisibility());
        assertTrue(b4.current.isEnabled());
        p4.release();
    }

    @Test
    public void loadingDoesNotRestartOnTickAndCancelsOnTrackSwitchEpisodeChangeStopAndRelease() throws Exception {
        SubtitleSource track1 = new SubtitleSource(Uri.parse("file:///t1.srt"), MimeTypes.APPLICATION_SUBRIP, "T1");
        SubtitleSource track2 = new SubtitleSource(Uri.parse("file:///t2.srt"), MimeTypes.APPLICATION_SUBRIP, "T2");
        FakeSubtitlePlayer player = FakeSubtitlePlayer.create("ep1", "https://example.com/1.m3u8", 0L, 0L, 60_000L);
        player.setSelection(track1, null);

        Deque<Runnable> queued = new ArrayDeque<>();
        List<AtomicBoolean> cancelledFlags = new ArrayList<>();
        DialogDanmakuContentBinding binding = inflate();
        SubtitleContentPanel panel = new SubtitleContentPanel(binding, player, null, queued::add, () -> {
            AtomicBoolean cancelled = new AtomicBoolean();
            cancelledFlags.add(cancelled);
            return new SubtitleContentPanel.ReaderSession() {
                @Override public List<Cue> load(SubtitleSource s) {
                    return List.of(new Cue(1000L, 2000L, s.label()));
                }
                @Override public void cancel() { cancelled.set(true); }
            };
        });

        panel.bind();
        assertEquals(1, queued.size());
        assertEquals(binding.getRoot().getContext().getString(R.string.subtitle_content_loading), binding.empty.getText().toString());

        // Starting and running ticks while load 1 is still in flight must NOT restart load.
        panel.start();
        panel.refresh(false);
        assertEquals(1, queued.size());
        assertFalse(cancelledFlags.get(0).get());

        // Switching track cancels load 1 and queues load 2; late run of load 1 is discarded.
        player.revision++;
        player.setSelection(track2, null);
        panel.refresh(false);
        assertTrue(cancelledFlags.get(0).get());
        assertEquals(2, queued.size());
        queued.removeFirst().run(); // stale task 1
        ShadowLooper.idleMainLooper();
        assertEquals(View.GONE, binding.recycler.getVisibility());
        queued.removeFirst().run(); // active task 2
        ShadowLooper.idleMainLooper();
        assertEquals(View.VISIBLE, binding.recycler.getVisibility());
        assertEquals("T2", ((SubtitleContentAdapter) binding.recycler.getAdapter()).getItem(0).primary().text());

        // Episode switch clears keyword filter and cancels active load on stop/release.
        panel.setFilterNow("abc");
        player.trace = "ep-2";
        player.setSelection(track1, null);
        panel.refresh(false);
        assertEquals("", binding.keyword.getText().toString());
        assertEquals(1, queued.size());
        panel.stop();
        assertTrue(cancelledFlags.get(cancelledFlags.size() - 1).get());

        // Resuming after stop cleanly reloads the unfinished selection.
        queued.clear();
        panel.start();
        assertEquals(1, queued.size());
        panel.release();
        assertTrue(cancelledFlags.get(cancelledFlags.size() - 1).get());
        assertNull(binding.recycler.getAdapter());
    }

    @Test
    public void seekRejectsStaleSelectionUnseekableAndClampsDuration() throws Exception {
        assertEquals(12500L, SubtitleContentPanel.seekPosition(10000L, 2500L, 30000L));
        assertEquals(7500L, SubtitleContentPanel.seekPosition(10000L, -2500L, 30000L));
        assertEquals(0L, SubtitleContentPanel.seekPosition(1000L, -3000L, -1L));
        assertEquals(30000L, SubtitleContentPanel.seekPosition(29000L, 3000L, 30000L));
        assertEquals(Long.MAX_VALUE, SubtitleContentPanel.seekPosition(Long.MAX_VALUE, 1000L, -1L));

        SubtitleSource source = new SubtitleSource(Uri.parse("file:///seek.srt"), MimeTypes.APPLICATION_SUBRIP, "Seek");
        for (boolean[] state : List.of(new boolean[]{false, true}, new boolean[]{true, false}, new boolean[]{true, true})) {
            FakeSubtitlePlayer player = FakeSubtitlePlayer.create("ep1", "https://example.com/1.m3u8", 2000L, 0L, 30_000L);
            player.setSelection(source, null);
            player.seekCommand = state[0];
            player.seekable = state[1];
            AtomicInteger dismisses = new AtomicInteger();
            DialogDanmakuContentBinding binding = inflate();
            SubtitleContentPanel panel = new SubtitleContentPanel(binding, player, dismisses::incrementAndGet, Runnable::run, () -> new SubtitleContentPanel.ReaderSession() {
                @Override public List<Cue> load(SubtitleSource s) { return List.of(new Cue(5000L, 8000L, "Line")); }
                @Override public void cancel() {}
            });
            panel.bind();
            ShadowLooper.idleMainLooper();
            Row row = ((SubtitleContentAdapter) binding.recycler.getAdapter()).getItem(0);
            panel.onItemClick(row);
            int expected = state[0] && state[1] ? 1 : 0;
            assertEquals(expected, player.seekCalls);
            assertEquals(expected, dismisses.get());
            if (expected == 1) assertEquals(7000L, player.lastSeekMs);
            panel.release();
        }

        // Stale selection rejected on click.
        FakeSubtitlePlayer stalePlayer = FakeSubtitlePlayer.create("ep1", "https://example.com/1.m3u8", 0L, 0L, 30_000L);
        stalePlayer.setSelection(source, null);
        AtomicInteger dismisses = new AtomicInteger();
        DialogDanmakuContentBinding binding = inflate();
        SubtitleContentPanel panel = new SubtitleContentPanel(binding, stalePlayer, dismisses::incrementAndGet, Runnable::run, () -> new SubtitleContentPanel.ReaderSession() {
            @Override public List<Cue> load(SubtitleSource s) { return List.of(new Cue(5000L, 8000L, "Line")); }
            @Override public void cancel() {}
        });
        panel.bind();
        ShadowLooper.idleMainLooper();
        Row staleRow = ((SubtitleContentAdapter) binding.recycler.getAdapter()).getItem(0);
        stalePlayer.revision++;
        panel.onItemClick(staleRow);
        assertEquals(0, stalePlayer.seekCalls);
        assertEquals(0, dismisses.get());
        panel.release();
    }

    @Test
    @Config(sdk = 28, application = DanmakuSettingTest.TestApp.class, qualifiers = "zh-rCN-w600dp-h760dp-night-420dpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void uiCapturesSubtitleContentPanelInChineseNight() throws Exception {
        SubtitleSource primary = new SubtitleSource(Uri.parse("file:///zh.srt"), MimeTypes.APPLICATION_SUBRIP, "中文");
        SubtitleSource secondary = new SubtitleSource(Uri.parse("file:///en.srt"), MimeTypes.APPLICATION_SUBRIP, "English");
        FakeSubtitlePlayer player = FakeSubtitlePlayer.create("ep1", "https://example.com/1.m3u8", 0L, 46_000L, 300_000L);
        player.setSelection(primary, secondary);

        DialogDanmakuContentBinding binding = inflate();
        SubtitleContentPanel panel = new SubtitleContentPanel(binding, player, null, Runnable::run, () -> new SubtitleContentPanel.ReaderSession() {
            @Override public List<Cue> load(SubtitleSource s) {
                if (s.equals(primary)) {
                    return List.of(
                            new Cue(12_000L, 16_000L, "夜幕降临，城门即将关闭。"),
                            new Cue(45_000L, 49_000L, "别回头，沿着河岸一直往前走。"),
                            new Cue(78_000L, 82_000L, "我们必须在天亮之前赶到渡口。"),
                            new Cue(112_000L, 116_000L, "暗号还是三长两短。"));
                }
                return List.of(
                        new Cue(12_000L, 16_000L, "Night falls, and the city gate is about to close."),
                        new Cue(45_000L, 49_000L, "Don't look back, keep walking along the riverbank."),
                        new Cue(78_000L, 82_000L, "We must reach the ferry before dawn."),
                        new Cue(112_000L, 116_000L, "The signal is still three long, two short."));
            }
            @Override public void cancel() {}
        });
        panel.bind();
        ShadowLooper.idleMainLooper();

        View root = binding.getRoot();
        float density = root.getResources().getDisplayMetrics().density;
        int width = Math.round(600 * density);
        int height = Math.round(760 * density);
        root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, root.getMeasuredWidth(), root.getMeasuredHeight());

        assertEquals(width, root.getWidth());
        assertEquals(height, root.getHeight());
        assertEquals(root.getContext().getString(R.string.subtitle_content_title), binding.title.getText().toString());
        assertTrue("recycler must render bilingual rows", binding.recycler.getChildCount() >= 3);
        assertFalse("current button label missing", binding.current.getText().toString().isBlank());

        File directory = new File("build/reports/subtitle-ui");
        assertTrue(directory.isDirectory() || directory.mkdirs());
        String flavor = Util.isLeanback() ? "leanback" : "mobile";
        File file = new File(directory, "subtitle-content-" + flavor + "-zh-night.png");
        Bitmap bitmap = Bitmap.createBitmap(root.getWidth(), root.getHeight(), Bitmap.Config.ARGB_8888);
        try {
            root.draw(new Canvas(bitmap));
            assertNonBlank(bitmap, flavor + "/subtitle-content");
            try (FileOutputStream out = new FileOutputStream(file)) {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out));
            }
            assertTrue(file.length() > 0);
        } finally {
            bitmap.recycle();
            panel.release();
        }
    }

    private static void assertHasHighlightSpan(TextView view) {
        CharSequence text = view.getText();
        assertTrue(text instanceof Spanned);
        ForegroundColorSpan[] spans = ((Spanned) text).getSpans(0, text.length(), ForegroundColorSpan.class);
        assertTrue("expected keyword highlight span", spans.length > 0);
    }

    private DialogDanmakuContentBinding inflate() {
        ContextThemeWrapper context = new ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_App);
        return DialogDanmakuContentBinding.inflate(LayoutInflater.from(context));
    }

    private static void assertNonBlank(Bitmap bitmap, String label) {
        Set<Integer> colors = new HashSet<>();
        int covered = 0;
        int sampled = 0;
        for (int y = 0; y < bitmap.getHeight(); y += 4) {
            for (int x = 0; x < bitmap.getWidth(); x += 4) {
                int pixel = bitmap.getPixel(x, y);
                sampled++;
                if ((pixel >>> 24) != 0) covered++;
                colors.add(pixel);
            }
        }
        assertTrue(label + " blank", covered * 2 > sampled);
        assertTrue(label + " flat", colors.size() > 16);
    }

    public static final class TestHostActivity extends FragmentActivity implements DanmakuDialog.Host {
        PlayerManager manager;

        @Override public boolean isDanmakuFullscreen() { return false; }
        @Override public PlayerManager currentDanmakuPlayer() { return manager; }
    }

    public static final class FakeSubtitlePlayer extends PlayerManager {
        Player nativePlayer;
        boolean seekable;
        boolean seekCommand;
        boolean released;
        boolean vod;
        boolean secondarySupported;
        String key;
        String trace;
        String url;
        long revision;
        long textOffsetMs;
        long positionMs;
        long durationMs;
        long lastSeekMs = -1L;
        int seekCalls;
        Tracks tracks;
        SubtitleSource primary;
        SubtitleSource secondary;

        private FakeSubtitlePlayer() {
            super(null);
        }

        static FakeSubtitlePlayer create(String key, String url, long textOffsetMs, long positionMs, long durationMs) throws Exception {
            Class<?> unsafe = Class.forName("sun.misc.Unsafe");
            var field = unsafe.getDeclaredField("theUnsafe");
            field.setAccessible(true);
            FakeSubtitlePlayer result = (FakeSubtitlePlayer) unsafe.getMethod("allocateInstance", Class.class).invoke(field.get(null), FakeSubtitlePlayer.class);
            result.seekable = true;
            result.seekCommand = true;
            result.vod = true;
            result.secondarySupported = true;
            result.tracks = Tracks.EMPTY;
            result.nativePlayer = (Player) java.lang.reflect.Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class}, (proxy, method, args) -> {
                if (method.getName().equals("isCommandAvailable")) return result.seekCommand && ((Integer) args[0]) == Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM;
                if (method.getName().equals("isCurrentMediaItemSeekable")) return result.seekable;
                if (method.getName().equals("equals")) return proxy == args[0];
                if (method.getName().equals("hashCode")) return System.identityHashCode(proxy);
                if (method.getName().equals("toString")) return "SubtitleNativePlayerFixture";
                throw new UnsupportedOperationException(method.getName());
            });
            result.key = key;
            result.trace = "trace-1";
            result.url = url;
            result.textOffsetMs = textOffsetMs;
            result.positionMs = positionMs;
            result.durationMs = durationMs;
            return result;
        }

        void setSelection(SubtitleSource primary, SubtitleSource secondary) {
            this.primary = primary;
            this.secondary = secondary;
        }

        @Override public boolean isReleased() { return released; }
        @Override public boolean isEmpty() { return false; }
        @Override public boolean isVod() { return vod; }
        @Override public boolean supportsSecondarySubtitle() { return secondarySupported; }
        @Override public boolean haveTrack(int type) {
            if (tracks == null) return false;
            for (Tracks.Group g : tracks.getGroups()) if (g.getType() == type) return true;
            return false;
        }
        @Override public Tracks getCurrentTracks() { return tracks == null ? Tracks.EMPTY : tracks; }
        @Override public boolean isPrimarySubtitleSelected(Format format) { return false; }
        @Override public boolean isSecondarySubtitleSelected(Format format) { return false; }
        @Override public Player getPlayer() { return nativePlayer; }
        @Override public String getKey() { return key; }
        @Override public String getPlaybackTraceId() { return trace; }
        @Override public String getSubtitlePlaybackId() { return trace + ":1"; }
        @Override public String getUrl() { return url; }
        @Override public long getPosition() { return positionMs; }
        @Override public long getDuration() { return durationMs; }
        @Override public long getTextOffsetMs() { return textOffsetMs; }
        @Override public SubtitleSelection getSubtitleSelection() {
            return new SubtitleSelection(nativePlayer, getSubtitlePlaybackId(), revision, primary, secondary);
        }
        @Override public void seekTo(long time) { lastSeekMs = time; seekCalls++; }
    }
}
