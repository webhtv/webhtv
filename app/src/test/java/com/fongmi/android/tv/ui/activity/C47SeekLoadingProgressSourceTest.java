package com.fongmi.android.tv.ui.activity;

import static org.junit.Assert.*;
import org.junit.Test;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public class C47SeekLoadingProgressSourceTest {
    private static final String BASE = "app/src/main/java/com/fongmi/android/tv/ui/activity/PlaybackActivity.java";
    private static final String[] SOURCES = {
            "app/src/mobile/java/com/fongmi/android/tv/ui/activity/VideoActivity.java",
            "app/src/leanback/java/com/fongmi/android/tv/ui/activity/VideoActivity.java"};

    @Test public void sharedRecoveryReadsOnlyTheCommandController() throws Exception {
        String body = body(read(BASE), "private void reconcileSeekProgress()");
        assertTrue(body.contains("seekProgressController != mController"));
        assertTrue(body.contains("mController.getPlaybackState()"));
        assertTrue(body.contains("Player.STATE_BUFFERING"));
        assertFalse(body.contains("player()."));
        assertFalse(body.contains("isPlaying()"));
        assertFalse(body.contains("isLoading()"));
    }

    @Test public void delayedWorkIsRequestAndControllerScoped() throws Exception {
        String body = body(read(BASE), "protected void onSeekStarted()");
        assertTrue(body.contains("request != seekProgressRequest || controller != mController"));
        assertTrue(body.contains("SeekProgressState.SHOW_DELAY_MS"));
        assertTrue(body.contains("seekProgress.shouldShow"));
        assertTrue(body.contains("isFinishing() || isDestroyed()"));
    }

    @Test public void noMaskNoOpHasAnExplicitPostDispatchPath() throws Exception {
        String source = read(BASE);
        assertTrue(body(source, "private void onSeekDispatched()").contains("cancelSeekProgress();"));
        assertTrue(source.contains("@Override public void onSeekDispatched()"));
        String seek = read("app/src/main/java/com/fongmi/android/tv/ui/custom/CustomSeekView.java");
        int command = seek.indexOf("commandPlayer.seekTo(positionMs);");
        assertTrue(seek.indexOf("seekListener.onSeekDispatched();", command) > command);
    }

    @Test public void bothFlavorsRespectSharedPendingAndDisplayGates() throws Exception {
        for (String path : SOURCES) {
            String source = read(path);
            assertFalse(source.contains("SEEK_PROGRESS_MIN_VISIBLE_MS"));
            assertTrue(body(source, "private void showProgress()").contains("if (!canShowSeekProgress()) return;"));
            assertTrue(body(source, "private void hidePlaybackProgressIfStale()").contains("if (!canHideSeekProgress()) return;"));
            assertTrue(body(source, "protected void onControllerReadyReconciled()").contains("if (canHideSeekProgress()) showPlaybackContent();"));
            int ready = source.indexOf("case Player.STATE_READY:", source.indexOf("protected void onStateChanged(int state)"));
            int ended = source.indexOf("case Player.STATE_ENDED:", ready);
            assertTrue(source.substring(ready, ended).contains("if (canHideSeekProgress()) showPlaybackContent();"));
            assertTrue(body(source, "private void hideProgress()").contains("cancelSeekProgress();"));
        }
    }

    @Test public void controllerReleaseAndDestructionCancelDelayedWork() throws Exception {
        String source = read(BASE);
        assertTrue(body(source, "private void releaseController()").contains("cancelSeekProgress();"));
        assertTrue(body(source, "protected void onDestroy()").contains("cancelSeekProgress();"));
        assertTrue(body(source, "public void onMediaItemTransition(").contains("cancelSeekProgress();"));
    }

    @Test public void replacedOwnershipCancelsBeforeTheOptionalClosePolicy() throws Exception {
        String body = body(read(BASE), "private void onPlaybackBindingReplaced()");
        assertTrue(body.indexOf("cancelSeekProgress();") >= 0);
        assertTrue(body.indexOf("cancelSeekProgress();") < body.indexOf("if (!closeOnNewPlaybackBinding()) return;"));
        assertTrue(body.contains("onSeekProgressVisibilityChanged(false);"));
    }

    private static String body(String source, String marker) {
        int start = source.indexOf(marker);
        assertTrue("Missing " + marker, start >= 0);
        int end = source.indexOf("\n    }", start);
        assertTrue(end > start);
        return source.substring(start, end);
    }

    private static String read(String path) throws Exception {
        Path file = Path.of(path);
        if (!Files.exists(file)) file = Path.of(path.substring("app/".length()));
        return Files.readString(file, StandardCharsets.UTF_8);
    }
}
