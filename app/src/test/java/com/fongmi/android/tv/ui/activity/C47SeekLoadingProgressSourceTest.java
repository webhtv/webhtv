package com.fongmi.android.tv.ui.activity;

import static org.junit.Assert.*;
import org.junit.Test;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 拖拽/快进时加载圈的回归契约。
 *
 * <p>症状：画面已经切到新位置并在播，圈却还要转 1.2～2.2 秒。
 *
 * <p>根因有两层：引擎会在 seek 尚未生效时就报 READY（假 READY），于是早先的实现用「最小可见
 * 时长」把圈强行挂住，收圈又挂在每秒一跳的网速 ticker 上，最短 1.2 秒、最长 2.2 秒。
 *
 * <p>修法：不认 READY 读数，也不设最小可见时长；只认「播放位置真的落到目标」这一条可信证据。
 * 目标已落在缓冲范围内时干脆不开窗，并抑制随后的 BUFFERING 闪圈。窗口只保留一个绝对上限兜底。
 */
public class C47SeekLoadingProgressSourceTest {
    private static final String BASE = "app/src/main/java/com/fongmi/android/tv/ui/activity/PlaybackActivity.java";
    private static final String MOBILE =
            "app/src/mobile/java/com/fongmi/android/tv/ui/activity/VideoActivity.java";
    private static final String LEANBACK =
            "app/src/leanback/java/com/fongmi/android/tv/ui/activity/VideoActivity.java";
    private static final String[] SOURCES = {MOBILE, LEANBACK};

    @Test
    public void noMinimumVisibleDurationSurvives() throws Exception {
        for (String path : SOURCES) {
            String source = read(path);
            assertFalse(path + " must not hold the spinner for a fixed minimum duration",
                    source.contains("SEEK_PROGRESS_MIN_VISIBLE_MS"));
        }
    }

    /**
     * 收圈的证据必须是「这一刻有画面」，不是「这个片源曾经渲染过帧」。
     *
     * <p>症状：起播、快进时圈一闪就没了，画面却定在原处；真卡的时候反倒看不到圈。
     * 现场日志：{@code progress: hide caller=showPlaybackContent state=2 loading=true firstFrame=true}
     * ——state=2 就是 BUFFERING，还在补数据，却凭上一次渲染过的首帧把圈收掉了。
     */
    @Test
    public void theRevealGateNeverClosesDuringBufferingOrWithoutAFreshFrame() throws Exception {
        for (String path : SOURCES) {
            String source = read(path);
            String reveal = bodyToBrace(source, "private boolean canRevealPlaybackOnReady()");
            assertTrue(path + " must not reveal on a stale first frame while the player is buffering",
                    reveal.contains("current.hasRenderedFirstFrame() && current.getPlaybackState() != Player.STATE_BUFFERING"));
            String gate = bodyToBrace(source, "private boolean canHideLocalSeekProgress()");
            assertTrue(path + " must require a frame rendered after this seek started",
                    gate.contains("player().hasRenderedFrameSince(mSeekProgressStartedAtMs)"));
        }
    }

    @Test
    public void seekWindowOpensBeforeShowingProgress() throws Exception {
        for (String path : SOURCES) {
            String body = bodyToBrace(read(path), "protected void onSeekStarted(long targetMs)");

            int pending = body.indexOf("mSeekProgressPending = true;");
            int startedAt = body.indexOf("mSeekProgressStartedAtMs = SystemClock.elapsedRealtime();");
            int show = body.indexOf("showProgress();");
            int recheck = body.indexOf("App.post(mSeekProgressFallback, SEEK_PROGRESS_RECHECK_MS);");
            int ceiling = body.indexOf("App.post(mSeekProgressCeiling, SEEK_PROGRESS_CEILING_MS);");

            assertTrue(path + " must open the seek window", pending >= 0);
            assertTrue(path + " must stamp the window start", startedAt > pending);
            // showProgress() 会立刻投递网速 ticker，窗口必须先于它打开。
            assertTrue(path + " must open the window before showProgress() posts the traffic ticker",
                    show > startedAt);
            // 重判间隔远小于网速 ticker 的一跳，收圈不再被 ticker 拖住。
            assertTrue(path + " must recheck faster than the one-second traffic ticker", recheck > show);
            assertTrue(path + " must arm a ceiling so the window can never hang forever", ceiling > recheck);
        }
    }

    @Test
    public void bufferedTargetsDoNotRaiseTheSpinnerAtAll() throws Exception {
        for (String path : SOURCES) {
            String source = read(path);
            String seek = bodyToBrace(source, "protected void onSeekStarted(long targetMs)");
            int skip = seek.indexOf("isBufferedSeekTarget(targetMs)");
            int show = seek.indexOf("showProgress();");
            assertTrue(path + " must detect a seek that lands inside the buffered range", skip >= 0);
            assertTrue(path + " must return before showing progress for a buffered seek", skip < show);

            String buffered = bodyToBrace(source, "private boolean isBufferedSeekTarget(long targetMs)");
            assertTrue(path + " must measure the buffered range from the current position",
                    buffered.contains("player().getPosition()") && buffered.contains("player().getBufferedDuration()"));

            String suppress = bodyToBrace(source, "private boolean isSeekProgressSuppressed()");
            assertTrue(path + " must suppress the transient BUFFERING flash of a buffered seek",
                    suppress.contains("mSeekProgressSuppressedUntilMs"));

            String state = bodyToBrace(source, "private void onStateChanged(int state)");
            assertTrue(path + " must route the BUFFERING branch through the suppression window",
                    state.contains("if (!isSeekProgressSuppressed() && !isSeamlessEpisodeTransition()) showProgress();"));
        }
    }

    @Test
    public void theSeekGateRequiresThePositionToReachTheTarget() throws Exception {
        for (String path : SOURCES) {
            String source = read(path);
            String gate = bodyToBrace(source, "private boolean canHideLocalSeekProgress()");
            String reached = bodyToBrace(source, "private boolean isSeekTargetReached()");

            // 唯一可信证据：播放位置真的落到目标，而不是 READY 读数。
            assertTrue(path + " must gate on the seek target being reached", gate.contains("isSeekTargetReached()"));
            assertTrue(path + " must compare the real playback position against the requested target",
                    reached.contains("player().getPosition()") && reached.contains("mSeekProgressTargetMs"));
            // READY 与 loading 条件保留：位置到了但仍在真实加载且没在播，仍算卡画面。
            assertTrue(path + " must keep the spinner while the player is still loading",
                    gate.contains("player().getPlaybackState() == Player.STATE_READY")
                            && gate.contains("!player().isLoading() || player().isPlaying()"));
            assertTrue(path + " must not treat an unopened window as blocking",
                    gate.contains("if (!mSeekProgressPending) return true;"));
        }
    }

    @Test
    public void theFallbackRechecksWithoutWaitingForTheTrafficTicker() throws Exception {
        for (String path : SOURCES) {
            String fallback = bodyToBrace(read(path), "private void hideSeekProgressIfReady()");
            assertTrue(path + " must close only through the seek gate", fallback.contains("if (canHideLocalSeekProgress())"));
            assertTrue(path + " must close the window before revealing content",
                    fallback.contains("closeSeekProgress("));
            assertTrue(path + " must re-post itself instead of waiting for the one-second traffic ticker",
                    fallback.contains("App.post(mSeekProgressFallback, SEEK_PROGRESS_RECHECK_MS);"));
        }
    }

    @Test
    public void theCeilingIsBoundedAndClosesUnconditionally() throws Exception {
        for (String path : SOURCES) {
            String source = read(path);
            long ceiling = constantMs(source, "SEEK_PROGRESS_CEILING_MS");
            assertTrue(path + " must cap the seek window at a few seconds", ceiling > 0 && ceiling <= 5000L);
            String body = bodyToBrace(source, "private void onSeekProgressCeiling()");
            assertTrue(path + " must close the window when the ceiling fires", body.contains("closeSeekProgress(\"ceiling\")"));
        }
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
            assertTrue(body(source, "private void hidePlaybackProgressIfStale()").contains("if (!canRevealPlaybackOnReady()) return;"));
            assertTrue(body(source, "protected void onControllerReadyReconciled()").contains("if (canRevealPlaybackOnReady()) showPlaybackContent();"));
            int state = source.indexOf("protected void onStateChanged(int state)");
            int ready = source.indexOf("case Player.STATE_READY:", state);
            int ended = source.indexOf("case Player.STATE_ENDED:", ready);
            assertTrue(path + " must find the READY branch", state >= 0 && ready > state && ended > ready);

            String readyBody = source.substring(ready, ended);
            assertTrue(path + " must route the READY reveal through the seek gate",
                    readyBody.contains("if (canRevealPlaybackOnReady()) showPlaybackContent();"));
            // 未通过闸门时绝不能无条件收圈：那正是「假 READY 收圈、画面还停着」的原始缺陷。
            assertFalse(path + " must not reveal playback content unconditionally on READY",
                    readyBody.contains("\n                showPlaybackContent();"));
        }
    }

    @Test
    public void theTrafficTickerRespectsTheSameGate() throws Exception {
        for (String path : SOURCES) {
            String stale = bodyToBrace(read(path), "private void hidePlaybackProgressIfStale()");
            assertTrue(path + " must not let the traffic ticker hide a pending seek",
                    stale.contains("if (!canRevealPlaybackOnReady()) return;"));
            assertTrue(path + " must keep the stale-spinner fallback owner-scoped",
                    stale.contains("if (!isOwner()) return;"));
            assertTrue(path + " must only act while the spinner is up",
                    stale.contains("getVisibility() != View.VISIBLE"));

            String reconcile = bodyToBrace(read(path), "protected void onControllerReadyReconciled()");
            assertTrue(path + " must gate the late-controller reconciliation",
                    reconcile.contains("if (canRevealPlaybackOnReady()) showPlaybackContent();"));
        }
    }

    @Test
    public void anyExplicitHideAlsoClosesTheWindow() throws Exception {
        for (String path : SOURCES) {
            String hide = bodyToBrace(read(path), "private void hideProgress()");
            assertTrue(path + " must clear the pending seek window whenever progress is hidden",
                    hide.contains("mSeekProgressPending = false;")
                            && hide.contains("mSeekProgressStartedAtMs = 0;"));
            assertTrue(path + " must close the window before dropping its callback",
                    hide.indexOf("mSeekProgressPending = false;") < hide.indexOf("App.removeCallbacks(mSeekProgressFallback);"));
        }
    }

    @Test
    public void showingProgressKeepsAnOpenSeekWindowArmed() throws Exception {
        for (String path : SOURCES) {
            String show = bodyToBrace(read(path), "private void showProgress()");
            assertTrue(path + " must not cancel an open seek window's callback while showing progress",
                    show.contains("if (!mSeekProgressPending && mSeekProgressFallback != null) App.removeCallbacks(mSeekProgressFallback);"));
        }
    }

    /** 取源文件里某个时长常量的数值。 */
    private static long constantMs(String source, String name) {
        String marker = "private static final long " + name + " = ";
        int start = source.indexOf(marker);
        assertTrue("cannot locate " + name, start >= 0);
        int end = source.indexOf(';', start + marker.length());
        assertTrue("cannot locate the end of " + name, end > start);
        return Long.parseLong(source.substring(start + marker.length(), end).trim().replace("L", "").replace("l", ""));
    }

    /** 取一个方法体：从签名到紧随其后的第一个方法级闭合花括号。 */
    private static String bodyToBrace(String source, String marker) {
        int start = source.indexOf(marker);
        assertTrue("cannot locate " + marker, start >= 0);
        int end = source.indexOf("\n    }", start + marker.length());
        assertTrue("cannot locate the end of " + marker, end > start);
        return source.substring(start, end);
    }

    /** 取一个方法体：{@code bodyToBrace} 的短名（上游测试沿用此名）。 */
    private static String body(String source, String marker) {
        return bodyToBrace(source, marker);
    }

    private static String read(String path) throws Exception {
        Path file = Path.of(path);
        if (!Files.exists(file)) file = Path.of(path.substring("app/".length()));
        return Files.readString(file, StandardCharsets.UTF_8);
    }
}
