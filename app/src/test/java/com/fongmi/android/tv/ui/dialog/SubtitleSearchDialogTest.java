package com.fongmi.android.tv.ui.dialog;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import androidx.fragment.app.FragmentActivity;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.Tracks;

import com.fongmi.android.tv.bean.Sub;
import com.fongmi.android.tv.bean.SubtitleSearchItem;
import com.fongmi.android.tv.player.PlayerManager;
import com.fongmi.android.tv.setting.DanmakuSettingTest;
import com.fongmi.android.tv.setting.SubtitleServiceSetting.Service;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.util.ReflectionHelpers;

import java.util.List;
import java.util.Map;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = DanmakuSettingTest.TestApp.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class SubtitleSearchDialogTest {
    @Test
    public void staleSearchResponseIsDiscardedAndCurrentSubtitleSelectionBelongsToPlayback() throws Exception {
        TestPlayer player = new TestPlayer();
        FragmentActivity activity = Robolectric.buildActivity(FragmentActivity.class).create().start().resume().get();
        activity.setTheme(com.fongmi.android.tv.R.style.Theme_App);
        SubtitleSearchDialog dialog = SubtitleSearchDialog.create().player(player);
        dialog.setShowsDialog(false);
        activity.getSupportFragmentManager().beginTransaction().add(dialog, "subtitle-search").commitNow();

        SubtitleSearchItem stale = SubtitleSearchItem.result(Service.XUNLEI, 1, "旧集字幕.srt", "/tmp/old.srt", "简体中文");
        player.trace = "episode-2";
        deliver(dialog, stale);

        assertEquals("stale result must not repopulate the visible list", 0, adapterCount(dialog));
        assertEquals("新剧名", binding(dialog).keyword.getText().toString());
        assertNull(player.applied);
        assertEquals("第 4 集", binding(dialog).episode.getText().toString());

        SubtitleSearchItem current = SubtitleSearchItem.result(Service.XUNLEI, 2, "新集字幕.srt", "/tmp/current.srt", "简体中文");
        deliver(dialog, current);
        assertEquals(1, adapterCount(dialog));
        dialog.onItemClick(current);
        assertEquals("/tmp/current.srt", player.applied.getUrl());
        activity.getSupportFragmentManager().executePendingTransactions();
        player.release();
    }

    @Test
    public void rebindAndDismissDetachListenersAndRejectReleasedOrLateSelection() throws Exception {
        var activity = Robolectric.buildActivity(FragmentActivity.class).setup().get();
        activity.setTheme(com.fongmi.android.tv.R.style.Theme_App);
        TestPlayer first = new TestPlayer();
        TestPlayer second = new TestPlayer();
        SubtitleSearchDialog dialog = SubtitleSearchDialog.create().player(first);
        dialog.showNow(activity.getSupportFragmentManager(), "owner");
        var item = SubtitleSearchItem.from(0, "sub.srt", "/tmp/sub.srt", "zh");
        deliver(dialog, item);
        dialog.player(second).player(second);
        assertEquals(0, first.listeners);
        assertEquals(1, second.listeners);
        assertEquals(0, adapterCount(dialog));
        second.released = true;
        dialog.onItemClick(item);
        assertNull(second.applied);
        assertEquals(0, second.listeners);
        activity.getSupportFragmentManager().executePendingTransactions();
        var closing = SubtitleSearchDialog.create().player(first);
        closing.showNow(activity.getSupportFragmentManager(), "closing");
        deliver(closing, item);
        closing.dismiss();
        closing.onItemClick(item);
        assertNull(first.applied);
        assertEquals(0, first.listeners);
        activity.getSupportFragmentManager().executePendingTransactions();
        first.release();
        second.release();
    }

    static void deliver(SubtitleSearchDialog dialog, SubtitleSearchItem item) throws Exception {
        var callback = SubtitleSearchDialog.class.getDeclaredMethod("onSearch", com.fongmi.android.tv.api.SubtitleApi.SearchResult.class);
        callback.setAccessible(true);
        callback.invoke(dialog, new com.fongmi.android.tv.api.SubtitleApi.SearchResult(List.of(item), Map.of(), List.of()));
    }

    private static int adapterCount(SubtitleSearchDialog dialog) { return binding(dialog).recycler.getAdapter().getItemCount(); }
    private static com.fongmi.android.tv.databinding.DialogSubtitleSearchBinding binding(SubtitleSearchDialog dialog) { return ReflectionHelpers.getField(dialog, "binding"); }

    public static final class TestPlayer extends PlayerManager {
        String trace = "episode-1";
        Sub applied;
        int listeners;
        boolean released;
        TestPlayer() { super(null); }
        @Override public void addPlaybackTraceListener(Runnable listener) { super.addPlaybackTraceListener(listener); listeners++; }
        @Override public void removePlaybackTraceListener(Runnable listener) { super.removePlaybackTraceListener(listener); listeners--; }
        @Override public String getPlaybackTraceId() { return trace; }
        @Override public boolean isEmpty() { return false; }
        @Override public MediaMetadata getMetadata() { return new MediaMetadata.Builder().setTitle(trace.equals("episode-1") ? "旧剧名" : "新剧名").setSubtitle("第 4 集").build(); }
        @Override public String getKey() { return "series-key"; }
        @Override public String getUrl() { return "https://example.org/episode"; }
        @Override public boolean isReleased() { return released; }
        @Override public boolean isVod() { return true; }
        @Override public Tracks getCurrentTracks() { return Tracks.EMPTY; }
        @Override public void setSub(Sub sub) { applied = sub; }
    }
}
