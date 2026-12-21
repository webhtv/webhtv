package com.fongmi.android.tv.ui.activity;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

import org.junit.BeforeClass;
import org.junit.Test;

import java.lang.reflect.Method;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public class NextEpisodeSkipPreloadTest {
    private static final List<Method> scenarios = new ArrayList<>();

    @BeforeClass public static void compileActivityHooks() throws Exception {
        Path root = Path.of(System.getProperty("user.dir"));
        if (!Files.exists(root.resolve("app/src/leanback"))) root = root.getParent();
        for (String flavor : new String[]{"leanback", "mobile"}) {
            String source = Files.readString(root.resolve("app/src/" + flavor
                    + "/java/com/fongmi/android/tv/ui/activity/VideoActivity.java"));
            String methods = "";
            for (String signature : new String[]{"private String nextEpisodePreloadBlockReason()",
                    "private NextEpisodePreload.Target nextEpisodePreloadTarget()",
                    "private void updateNextEpisodePreload()",
                    "private boolean canCommitVodEpisodeQueue(NextEpisodePreload.Target target)"}) {
                methods += method(source, signature);
            }
            String fixture = FIXTURE.replace("// METHODS", methods)
                    .replace("com.fongmi.android.tv.setting.PreloadSetting", "PreloadSetting")
                    .replace("android.os.SystemClock.elapsedRealtime()", "0L");
            Path output = Files.createTempDirectory("skip-preload-" + flavor);
            Path java = output.resolve("SkipPreloadHarness.java");
            Files.writeString(java, fixture);
            var compiler = Class.forName("javax.tools.ToolProvider").getMethod("getSystemJavaCompiler").invoke(null);
            assertNotNull("A JDK is required", compiler);
            var compile = Class.forName("javax.tools.Tool").getMethod("run", java.io.InputStream.class,
                    java.io.OutputStream.class, java.io.OutputStream.class, String[].class);
            assertEquals(flavor + " production hooks compile", 0,
                    compile.invoke(compiler, null, null, null, new String[]{"-d", output.toString(), java.toString()}));
            var loader = new URLClassLoader(new java.net.URL[]{output.toUri().toURL()});
            scenarios.add(loader.loadClass("SkipPreloadHarness").getMethod("scenario",
                    long.class, long.class, long.class, long.class, boolean.class, boolean.class, boolean.class));
        }
    }

    @Test public void openingSkipStillPreloadsWithoutBypassingTheOpeningSeek() throws Exception {
        verify(90_000, 0, true, true, false, "null|1|false|0|false");
    }

    @Test public void endingSkipStillPreloadsWithoutNativeAutoCutover() throws Exception {
        verify(0, 90_000, true, true, false, "null|1|false|90000|false");
    }

    @Test public void bothSkipsKeepPreloadAndUseTheEndingBoundary() throws Exception {
        verify(90_000, 120_000, true, true, false, "null|1|false|120000|false");
    }

    @Test public void unconfiguredPlaybackKeepsNativeQueueEligibility() throws Exception {
        verify(0, 0, true, true, false, "null|1|true|0|true");
    }

    @Test public void seekPendingIsStillPassedToThePreloader() throws Exception {
        verify(90_000, 0, true, true, true, "null|1|false|0|false|seek");
    }

    @Test public void backgroundStillBlocksPreloadWithSkipsConfigured() throws Exception {
        verify(90_000, 90_000, true, false, false, "background|0|false|0|false");
    }

    @Test public void detectedOnlineEndingPassesEndingBoundaryAndDisablesNativeQueue() throws Exception {
        verify(0, 0, 0, 153_000, true, true, false, "null|1|false|153000|false");
    }

    @Test public void detectedOnlineOpeningDisablesNativeQueueForOffsetPreload() throws Exception {
        verify(0, 0, 133_000, 0, true, true, false, "null|1|false|0|false");
    }

    @Test public void manualEndingWinsWhenLongerThanDetectedOnlineEnding() throws Exception {
        verify(0, 180_000, 0, 153_000, true, true, false, "null|1|false|180000|false");
    }

    @Test public void mpvOffsetAdvanceWithDetectedSkipsUsesExplicitTargetPredicateAndOnlineOpening() throws Exception {
        Path root = Path.of(System.getProperty("user.dir"));
        if (!Files.exists(root.resolve("app/src/leanback"))) root = root.getParent();
        for (String flavor : new String[]{"leanback", "mobile"}) {
            String source = Files.readString(root.resolve("app/src/" + flavor
                    + "/java/com/fongmi/android/tv/ui/activity/VideoActivity.java"));
            int queueStart = source.indexOf("new com.fongmi.android.tv.playback.vod.VodEpisodeQueue(");
            int queueEnd = source.indexOf(");", queueStart);
            assertNotNull(flavor, queueStart >= 0 && queueEnd > queueStart ? "ok" : null);
            String queueCtor = source.substring(queueStart, queueEnd + 2);
            org.junit.Assert.assertTrue(flavor + " VodEpisodeQueue must pass an explicit target predicate separate from canCommitVodEpisodeQueue",
                    queueCtor.contains("this::canCommitVodEpisodeQueue")
                            && queueCtor.contains("this::isCurrentVodEpisodeTarget"));
            String advance = method(source, "private boolean advancePreparedNext(boolean autoTriggered)");
            org.junit.Assert.assertTrue(flavor + " advancePreparedNext must compute mpvStartMs from effectiveNextEpisodeOpeningMs()",
                    advance.contains("effectiveNextEpisodeOpeningMs()") && advance.contains("long mpvStartMs = owner.isMpv() ? Math.max(0L, effectiveNextEpisodeOpeningMs()) : 0L;"));
            org.junit.Assert.assertTrue(flavor + " advancePreparedNext must restore unconsumed prepared payload when advanceExplicit rejects",
                    advance.contains("restoreUnconsumedPrepared("));
            org.junit.Assert.assertTrue(flavor + " projectExplicitMpv must carry mpvStartMs",
                    advance.contains("projectExplicitMpv(owner, target, raw, metadata, mpvStartMs,"));
            String apply = method(source, "private void applyVodEpisodeQueue(com.fongmi.android.tv.playback.vod.VodEpisodeQueue.Cutover cutover)");
            org.junit.Assert.assertTrue(flavor + " applyVodEpisodeQueue must set intro-skip resume position for non-zero cutover start",
                    apply.contains("cutover.startPositionMs()") && apply.contains("mIntroSkipPlayback.setResumePosition("));
        }
    }

    private static void verify(long opening, long ending, boolean auto, boolean foreground,
                               boolean seek, String expected) throws Exception {
        verify(opening, ending, 0, 0, auto, foreground, seek, expected);
    }

    private static void verify(long opening, long ending, long detectedOpening, long detectedEnding,
                               boolean auto, boolean foreground, boolean seek, String expected) throws Exception {
        for (Method scenario : scenarios) {
            assertEquals(expected, scenario.invoke(null, opening, ending, detectedOpening, detectedEnding, auto, foreground, seek));
        }
    }

    private static String method(String source, String signature) {
        int start = source.indexOf(signature);
        if (start < 0) throw new AssertionError("Missing production hook " + signature);
        int open = source.indexOf('{', start), end = open + 1, depth = 1;
        while (depth > 0) {
            char ch = source.charAt(end++);
            if (ch == '{') depth++;
            if (ch == '}') depth--;
        }
        return source.substring(start, end) + "\n";
    }

    private static final String FIXTURE = """
            public class SkipPreloadHarness {
                static class PreloadSetting { static boolean isNextEpisodePreload() { return true; } }
                static class PlayerSetting { static boolean auto; static boolean isAutoPlay() { return auto; } }
                static class History {
                    long opening, ending;
                    long getOpening() { return opening; }
                    long getEnding() { return ending; }
                    boolean isRevPlay() { return false; }
                }
                static class Owner {
                    boolean seek;
                    boolean isExo() { return true; }
                    boolean isMpv() { return false; }
                    boolean isRepeatOne() { return false; }
                    Object getPlayer() { return this; }
                    boolean hasRenderedVodFrame() { return true; }
                    boolean takeNextEpisodeSeekPending() { return seek; }
                }
                static class NextEpisodePreload {
                    record Target(String next) {}
                    int ticks; boolean allowed, seek; long ending, opening;
                    void reportBlocked(String reason) {}
                    void traceScheduler(String phase, boolean mpv) {}
                    void tick(Object player, Target target, long now, boolean allowed, boolean mpv, boolean frame, boolean seek) {
                        tick(player, target, now, allowed, mpv, frame, seek, 0, 0);
                    }
                    void tick(Object player, Target target, long now, boolean allowed, boolean mpv, boolean frame, boolean seek, long ending) {
                        tick(player, target, now, allowed, mpv, frame, seek, ending, 0);
                    }
                    void tick(Object player, Target target, long now, boolean allowed, boolean mpv, boolean frame, boolean seek, long ending, long opening) {
                        ticks++; this.allowed = allowed; this.ending = ending; this.opening = opening; this.seek = seek;
                    }
                    Object peekPlaylistResult(Object player, Target target, long now) { return new Object(); }
                }
                static class Queue {
                    NextEpisodePreload.Target target;
                    void cancel() { target = null; }
                    boolean isRefused(NextEpisodePreload.Target target) { return false; }
                    boolean hasExplicitRequest() { return false; }
                    void offer(Owner owner, NextEpisodePreload.Target target, Object draft, Object metadata) { this.target = target; }
                }
                static class Metadata {
                    Metadata buildUpon() { return this; }
                    Metadata setSubtitle(String title) { return this; }
                    Metadata build() { return this; }
                }
                static class Episode { String getName() { return "next"; } }
                final History mHistory = new History();
                final Owner owner = new Owner();
                final NextEpisodePreload mNextEpisodePreload = new NextEpisodePreload();
                final Queue mVodEpisodeQueue = new Queue();
                long detectedOpening, detectedEnding;
                long effectiveNextEpisodeOpeningMs() { return mHistory.getOpening() > 0 ? mHistory.getOpening() : detectedOpening; }
                long effectiveNextEpisodeEndingMs() { return Math.max(Math.max(0L, mHistory.getEnding()), detectedEnding); }
                boolean mNextEpisodePreloadForeground;
                boolean mShortDramaQueueSessionActive;
                boolean isOriginSession() { return false; }
                boolean isInPictureInPictureMode() { return false; }
                boolean isOwner() { return true; }
                boolean isFinishing() { return false; }
                boolean isDestroyed() { return false; }
                Object service() { return this; }
                Owner player() { return owner; }
                boolean isAudioOnly() { return false; }
                boolean isMusicLike() { return false; }
                boolean hasDiscNavigationTimeline() { return false; }
                NextEpisodePreload.Target logicalVodQueueTarget() { return new NextEpisodePreload.Target("next"); }
                void syncNextEpisodeOffsetPreload(Object owner, NextEpisodePreload.Target target, Object player, long now) { }
                void resetNextEpisodePreload() { mVodEpisodeQueue.cancel(); }
                Metadata buildMetadata() { return new Metadata(); }
                Episode getAdjacentEpisode(boolean next) { return new Episode(); }
                Episode getAdjacentEpisode(int next) { return new Episode(); }
                // METHODS
                public static String scenario(long opening, long ending, long detectedOpening, long detectedEnding, boolean auto, boolean foreground, boolean seek) {
                    var h = new SkipPreloadHarness();
                    h.mHistory.opening = opening; h.mHistory.ending = ending;
                    h.detectedOpening = detectedOpening; h.detectedEnding = detectedEnding;
                    PlayerSetting.auto = auto; h.mNextEpisodePreloadForeground = foreground; h.owner.seek = seek;
                    String reason = h.nextEpisodePreloadBlockReason();
                    h.updateNextEpisodePreload();
                    return reason + "|" + h.mNextEpisodePreload.ticks + "|" + h.mNextEpisodePreload.allowed
                            + "|" + h.mNextEpisodePreload.ending + "|" + (h.mVodEpisodeQueue.target != null)
                            + (h.mNextEpisodePreload.seek ? "|seek" : "");
                }
            }
            """;
}
