package com.fongmi.android.tv.ui.activity;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 覆盖层（相关作品开新详情页）让出播放器后必须能回到本页自己的会话。
 *
 * <p>让出时服务按 {@code PlaybackServiceReleasePolicy} 判成「还有人持有」，走
 * {@code SUSPEND_AND_RESET}：服务活着、播放器活着，媒体被 stop + clearMediaItems 清空。
 * 回到本页若不按快照重建会话，本页就只剩一个空引擎：黑屏、点播放落到
 * {@code checkPlay -> onRefresh} 的重取流分支（还可能被「同目标取流在途」的门闩拦掉），
 * 退出时又没有本页的会话可以停，声音就留在后台。
 */
public class OverlayRestoreSourceTest {

    private static final String PLAYBACK = "app/src/main/java/com/fongmi/android/tv/ui/activity/PlaybackActivity.java";
    private static final String SERVICE = "app/src/main/java/com/fongmi/android/tv/service/PlaybackService.java";
    private static final String MOBILE = "app/src/mobile/java/com/fongmi/android/tv/ui/activity/VideoActivity.java";
    private static final String LEANBACK = "app/src/leanback/java/com/fongmi/android/tv/ui/activity/VideoActivity.java";
    private static final String TMDB = "app/src/main/java/com/fongmi/android/tv/ui/activity/TmdbDetailActivity.java";

    @Test
    public void overlayPauseSnapshotsPositionBeforePausing() throws Exception {
        String body = method(PLAYBACK, "public final boolean pauseForOverlayPlayback()");

        int position = body.indexOf("long position = Math.max(0, manager.getPosition());");
        int pause = body.indexOf("mController.pause()");
        assertTrue("pauseForOverlayPlayback must exist", !body.isEmpty());
        assertTrue("position must be read", position > 0);
        assertTrue("pause must come after reading the position", pause > position);
        assertTrue("the snapshot must be armed", body.contains("overlayRestorePending = true;"));
        assertTrue("the snapshot must keep the session key", body.contains("overlayRestoreKey = key;"));
    }

    @Test
    public void restoreNeverAutoPlaysAndReusesTheSnapshotPosition() throws Exception {
        String body = method(PLAYBACK, "protected void startPlayer(String key, Result result, boolean useParse, long timeout,\n                               MediaMetadata metadata, long startPositionMs)");

        assertTrue("restore must be keyed to the same session",
                body.contains("PlaybackOwnershipKeys.sameSession(overlayRestoreKey, key)"));
        assertTrue("restore must not auto play", body.contains("autoPlay = false;"));
        assertTrue("the snapshot must be consumed once", body.contains("clearOverlayRestore();"));
        // 两条起播分支都必须用本次算出的 autoPlay/position，不得再各自读全局开关
        assertFalse("restore must not read the global auto-play switch per branch",
                body.contains("shouldAutoPlay(), startPositionMs"));
        assertTrue(body.contains("player().parse(key, result, useParse, metadata, autoPlay, position);"));
        assertTrue(body.contains("player().start(PlaySpec.from(result, key, metadata), timeout, autoPlay, position);"));
    }

    @Test
    public void resumeRestoresWhenThePageLostItsSession() throws Exception {
        String resume = method(PLAYBACK, "protected void onResume()");
        assertTrue("resume must rebuild the page session", resume.contains("onOverlayRestoreRequired()"));
        assertTrue("resume must only do it when the session is gone", resume.contains("needsOverlayRestore()"));

        String needs = method(PLAYBACK, "protected final boolean needsOverlayRestore()");
        assertTrue("a cleared player counts as lost", needs.contains("manager.isEmpty()"));
        assertTrue("another page's session counts as lost",
                needs.contains("!PlaybackOwnershipKeys.sameSession(overlayRestoreKey, manager.getKey())"));

        String disconnected = method(PLAYBACK, "public void onServiceDisconnected(ComponentName name)");
        assertTrue("a dead service must reset the bind flag so resume can rebind", disconnected.contains("bound = false;"));
        assertTrue("resume must rebind a lost service", resume.contains("bindPlaybackService();"));
    }

    @Test
    public void exitStopsPlaybackEvenWithoutAServiceReference() throws Exception {
        String stop = method(PLAYBACK, "protected void stopPlayback()");
        assertTrue("exit must clear the snapshot", stop.contains("clearOverlayRestore();"));
        assertTrue("exit must not rely on the async controller alone",
                stop.contains("PlaybackService.releaseIfUnowned(this);"));

        String helper = method(SERVICE, "public static void releaseIfUnowned(Context context)");
        assertTrue("another owner must never be touched", helper.contains("if (service.hasBindingOwner()) return;"));
        assertTrue("an unowned leftover session must be stopped", helper.contains("service.suspend();"));
    }

    @Test
    public void everyPlaybackPageRebuildsItsOwnSession() throws Exception {
        assertTrue("mobile VideoActivity must rebuild its session",
                method(MOBILE, "protected void onOverlayRestoreRequired()").contains("getPlayer(flag, episode, null);"));
        assertTrue("the in-flight gate must be dropped first",
                method(MOBILE, "protected void onOverlayRestoreRequired()").contains("invalidatePlayerContent();"));
        assertTrue("leanback VideoActivity must rebuild its session",
                method(LEANBACK, "protected void onOverlayRestoreRequired()").contains("getPlayer(flag, episode, null);"));
        assertTrue("the shared TMDB detail page must rebuild its inline session",
                method(TMDB, "protected void onOverlayRestoreRequired()").contains("playInline(overlayRestorePositionMs(), \"\", \"\");"));
    }

    private static String method(String file, String signature) throws Exception {
        String source = read(file);
        int start = source.indexOf(signature);
        if (start < 0) return "";
        int end = source.indexOf("\n    }", start);
        return end < 0 ? source.substring(start) : source.substring(start, end);
    }

    private static String read(String file) throws Exception {
        return Files.readString(Path.of(file), StandardCharsets.UTF_8);
    }
}
