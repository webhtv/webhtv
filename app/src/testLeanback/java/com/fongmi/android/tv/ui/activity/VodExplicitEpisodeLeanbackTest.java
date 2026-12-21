package com.fongmi.android.tv.ui.activity;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.IOException;
import java.lang.reflect.Method;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;

public class VodExplicitEpisodeLeanbackTest {
    public record CompiledHarness(Method scenario, URLClassLoader loader, Path directory) implements AutoCloseable {
        @Override public void close() throws IOException {
            loader.close();
            try (var stream = Files.walk(directory)) {
                stream.sorted(Comparator.reverseOrder()).forEach(path -> {
                    try { Files.deleteIfExists(path); } catch (IOException ignored) {}
                });
            }
        }
    }

    private static CompiledHarness harness;
    private static Method scenario;

    public static String source(String path) throws Exception {
        Path root = Path.of(System.getProperty("user.dir"));
        if (!Files.exists(root.resolve("app/src/leanback"))) root = root.getParent();
        return Files.readString(root.resolve("app/src/" + path.replaceFirst("/", "/java/com/fongmi/android/tv/") + ".java"));
    }

    public static String methods(String source, String... signatures) {
        StringBuilder result = new StringBuilder();
        for (String signature : signatures) {
            int start = source.indexOf(signature);
            assertTrue("Missing " + signature, start >= 0);
            int end = source.indexOf('{', start) + 1;
            for (int depth = 1; depth > 0; end++) {
                if (source.charAt(end) == '{') depth++;
                if (source.charAt(end) == '}') depth--;
            }
            result.append(source, start, end).append('\n');
        }
        return result.toString();
    }

    public static CompiledHarness compile(String name, String fixture) throws Exception {
        Path output = Files.createTempDirectory("leanback-vod-");
        Path file = Files.writeString(output.resolve(name + ".java"), fixture);
        Object compiler = Class.forName("javax.tools.ToolProvider").getMethod("getSystemJavaCompiler").invoke(null);
        Method run = Class.forName("javax.tools.Tool").getMethod("run", java.io.InputStream.class, java.io.OutputStream.class, java.io.OutputStream.class, String[].class);
        assertEquals(0, run.invoke(compiler, null, null, null, new String[]{"-d", output.toString(), file.toString()}));
        URLClassLoader loader = new URLClassLoader(new java.net.URL[]{output.toUri().toURL()});
        return new CompiledHarness(loader.loadClass(name).getMethod("scenario", String.class), loader, output);
    }

    @BeforeClass public static void setup() throws Exception {
        String video = source("leanback/ui/activity/VideoActivity");
        String controller = source("main/playback/vod/VodPlaybackController");
        harness = compile("EpisodeHarness", FIXTURE
                .replace("// VIDEO", methods(video, "private String getPlayId()", "private void clearPlayId()",
                        "private String getKey()", "private String getId()", "private String getMark()",
                        "protected void onNewIntent(Intent intent)", "private void checkFlag(Vod item)",
                        "private void setEmpty(boolean finish)", "private void selectEpisode(Episode item, boolean scrollToEpisode)",
                        "private void selectEpisode(Episode item, boolean scrollToEpisode, boolean manualStart)",
                        "private void onRefresh(boolean savePrevious)",
                        "private void updateHistory(Episode item, boolean sampleCurrent)"))
                .replace("// MARK", methods(video, "private boolean checkHistory(Vod item)").lines()
                        .filter(line -> line.contains("setVodRemarks")).findFirst().orElseThrow())
                .replace("// CONTROLLER", methods(controller, "public record ExplicitEpisodeMatch",
                        "public static ExplicitEpisodeMatch resolveExplicitEpisode", "private static Flag resolvePreferredFlag",
                        "private static ExplicitEpisodeMatch findPlayId", "private static ExplicitEpisodeMatch matchPlayId",
                        "public static boolean matchesHistoryEpisode")));
        scenario = harness.scenario();
    }

    @AfterClass public static void tearDown() throws Exception {
        if (harness != null) harness.close();
    }

    @Test public void exactIdOverridesNameOnPreferredFlagAndIsConsumedOnce() throws Exception {
        assertEquals("second:target::91:120:false", scenario.invoke(null, "same"));
        assertEquals("second:target::-1:-1:false", scenario.invoke(null, "changed"));
    }

    @Test public void explicitChangedUrlBypassesEpisodePositionCache() throws Exception {
        assertEquals("-1:-1:0", scenario.invoke(null, "changed-cache"));
    }

    @Test public void episodeNameIsResolvedWhenNoIdMatches() throws Exception {
        assertEquals("first:other::-1:-1:false", scenario.invoke(null, "name"));
    }

    @Test public void missingEpisodeNeverFallsBackToSearchOrAutomaticPlayback() throws Exception {
        for (String mode : new String[]{"missing", "emptyFlags", "emptyDetail"})
            assertEquals("missing:missing", scenario.invoke(null, mode));
    }

    @Test public void explicitPlayIdOverridesFolderMark() throws Exception {
        assertEquals("original", scenario.invoke(null, "mark"));
    }

    @Test public void newIntentReopensSameVideoOnlyForExplicitSelectionOrSiteChange() throws Exception {
        assertEquals("0:1:target::2:::3::", scenario.invoke(null, "newIntent"));
    }

    @Test public void playerRefreshNeverPlaysEpisodeZeroWhilePlayIdIsMissingAndManualSelectionRecovers() throws Exception {
        assertEquals("0:missing:1:other::false", scenario.invoke(null, "missing-refresh-manual"));
    }

    private static final String FIXTURE = """
            import java.util.*;
            class Parent { protected void onNewIntent(Intent intent) {} }
            class Intent extends HashMap<String,String> {
                String getStringExtra(String key) { return get(key); }
                void removeExtra(String key) { remove(key); }
                void putExtras(Intent other) { putAll(other); }
            }
            public class EpisodeHarness extends Parent {
                static class TorrentUrl {
                    static boolean match(String url) { return url != null && url.regionMatches(true, 0, "magnet://file?", 0, 14); }
                    static boolean sameHistory(String saved, String current) { return Objects.equals(saved, current); }
                }
                static class VodPlaybackController { // CONTROLLER
                }
                static class Trans { static String s2t(String value) { return value; } }
                static class TextUtils {
                    static boolean isEmpty(String value) { return value == null || value.isEmpty(); }
                    static boolean equals(String a, String b) { return Objects.equals(a,b); }
                }
                record Episode(String getName, String getUrl) {
                    boolean matchesName(Episode e) { return getName.equals(e.getName); }
                    boolean matchesPlayback(Episode e, boolean versionAware) { return matchesName(e); }
                    Object getTmdbEpisode() { return null; }
                    Object playbackIdentity() { return null; }
                }
                record Flag(String getFlag, List<Episode> getEpisodes) {
                    Episode findByName(String name) { return getEpisodes.stream().filter(e -> name.equals(e.getName)).findFirst().orElse(null); }
                    boolean containsEpisodeUrl(Episode e) { return false; }
                }
                record Vod(List<Flag> getFlags) {}
                static class History {
                    String url = "target", remarks = "original"; long position = 91, duration = 120;
                    Flag getFlag() { return first; } boolean isRevSort() { return false; }
                    Episode getEpisode() { return new Episode(remarks,url); } String getEpisodeUrl() { return url; }
                    String getVodFlag() { return "second"; } void setVodFlag(String v) {}
                    void setVodRemarks(String v) { remarks = v; } void setEpisodeUrl(String v) { url = v; }
                    void setTmdbEpisodePosition(Object p) {}
                    long getPosition() { return position; } void setPosition(long v) { position = v; } void setDuration(long v) { duration = v; }
                }
                static class EpisodePositionCache {
                    static final EpisodePositionCache INSTANCE = new EpisodePositionCache();
                    static EpisodePositionCache get() { return INSTANCE; }
                    static class EpisodePosition { final long position, duration; EpisodePosition(long p, long d) { position = p; duration = d; } }
                    int getCalls;
                    void reset() { getCalls = 0; }
                    void put(String key, String id, String flag, String name, long pos, long dur) {}
                    EpisodePosition get(String key, String id, String flag, String name) { getCalls++; return new EpisodePosition(777, 888); }
                }
                static class OriginHistoryPlayback {
                    static final String EXTRA_CID = "origin_cid", EXTRA_KEY = "origin_key", EXTRA_PAYLOAD = "origin_payload";
                    static boolean hasPayload(Intent intent) { return false; }
                    void release() {}
                }
                static final String EXTRA_TMDB_PLAY_FLAG = "tmdb_flag", EXTRA_TMDB_PLAY_FLAG_KEY = "tmdb_flag_key",
                        EXTRA_TMDB_PLAY_EPISODE_NAME = "tmdb_ep_name", EXTRA_TMDB_PLAY_EPISODE_URL = "tmdb_ep_url",
                        EXTRA_TMDB_PLAY_SEASON_NUMBER = "tmdb_season", EXTRA_TMDB_PLAY_EPISODE_NUMBER = "tmdb_ep_num",
                        EXTRA_RESUME_FROM_HISTORY = "resume_history", EXTRA_RESUME_HISTORY_CID = "resume_cid", EXTRA_RESUME_HISTORY_KEY = "resume_key";
                static final Flag first = new Flag("first", List.of(new Episode("target","x"), new Episode("chapter","other")));
                static final Flag second = new Flag("second", List.of(new Episode("original","target")));
                final Intent intent = new Intent(); final History mHistory = new History();
                Intent getIntent() { return intent; }
                boolean detailRequested, mPendingExplicitEpisodeHistoryMatch, mDeferFlagSwitchPlayback, mPlaybackRequestActive, mPlaybackPlayerStarted, mFastTmdbPlaybackStarted, mProgrammaticFlagSwitch, tmdbHistoryResumePending;
                int requests, playerKernelSwitchRequestId;
                OriginHistoryPlayback mOrigin; Object mAppliedPlayerResult, mImmersiveAudioResolved; Flag mFastPlaybackFlag; Episode mFastPlaybackEpisode;
                void invalidateVodRequests() {} void saveHistory() {} void checkId() { requests++; }
                static class R { static class string { static int error_episode_not_found = 1, play_ready = 2; } }
                static class C { static long TIME_UNSET = -1; }
                static class View { static int GONE, VISIBLE; } static class RecyclerView { static int NO_POSITION = -1; }
                static class Notify { static void show(String s) {} } static class SpiderDebug { static void log(Object... args) {} }
                static class App { static void post(Object r, int delay) {} } Object mR4;
                final EpisodeHarness mBinding=this, flag=this, episode=this, name=this, mEpisodeAdapter=this, mEpisodeGridAdapter=this, mFlagAdapter=this, mVodEpisodeQueue=this, mNextEpisodePreload=this, mClock=this, mViewModel=this, subtitlePlaybackSession=this, mIntroSkipPlayback=this;
                List<Flag> getItems() { return List.of(first,second); }
                Flag selected; Episode playing; int error, dispatches;
                void selectFlag(Flag f) { selected=f; } Flag getFlag() { return selected; }
                int getItemCount() { return selected == null ? 0 : selected.getEpisodes.size(); }
                Episode getEpisode() { return playing != null ? playing : selected.getEpisodes.get(0); }
                void cancel() {} void cancelKeySeek() {} int getPlayer() { return 0; } String getHistoryKey() { return "k"; }
                String getEpisodePlayFlag(Flag f, Episode e) { return f.getFlag; }
                Object takePrepared(Object... args) { return null; }
                void stop() {} void stop(Object ctx) {} void clear() {} void reset() {} void setCallback(Object cb) {} void clearLyrics() {} void clearKaraokeState() {} void updateVideoCover() {}
                void invalidateShortDramaQueue(String reason) {} void resetPlaybackOwnership() {} void cancelPlayerContent() {} void invalidatePlayerContent() {}
                void setAudioStageVisible(boolean visible) {} void restoreImmersiveAudioRequest() {} void resetDetailForNewIntent() {}
                void applyImmersiveAudioSelection(Object resolved) {} void setSelected(Flag f) {} void setSelectedPosition(int p) {} int indexOf(Flag f) { return 0; }
                void notifyItemChanged(Object a, Object b) {} void setEpisodeAdapter(List<Episode> e, boolean scroll) {} void setQualityVisible(boolean v) {}
                Flag resolveHistoryPlaybackFlag(List<Flag> flags) { return mHistory.getFlag(); }
                boolean isEpisodeListFocused() { return false; } boolean isEpisodeGridFocused() { return false; } void loadTmdbRelatedVideosForCurrentEpisode() {} boolean isOriginSession() { return false; }
                Episode withSourceSeasonEpisodeIdentity(Episode e) { return e; } String getCurrentHistoryEpisodeCacheName() { return mHistory.remarks; }
                boolean skipEpisodePositionCache() { return false; } int currentSourceSeasonNumber() { return 0; } String episodePositionCacheName(Episode e, int season) { return e.getName(); }
                void setHistoryFlag(Flag f) { mHistory.setVodFlag(f.getFlag()); } String getHistoryEpisodeName(Episode e) { return e.getName(); }
                long getPosition() { return mHistory.position; } long getDuration() { return mHistory.duration; } Episode findFolderPlaybackEpisode(Vod item) { return null; }
                void getPlayer(Flag f, Episode e, Object prepared) { dispatches++; playing = e; updateHistory(e, false); }
                void onItemClick(Flag f) { throw new AssertionError("seamless"); }
                void reverseEpisode(boolean scroll) {} void startFlow() { throw new AssertionError("startFlow"); }
                void showMissingEpisodeError(int res) { error=res; }
                void setVisibility(int v) {} void setText(String text) {} boolean hasFocus() { return false; }
                void toggle(Episode e) { playing=e; } int indexOf(Episode e) { return 0; } int getSelectedPosition() { return 0; }
                void notifySelectionChanged(int a,int b) {} void scrollToEpisode(int i) {} boolean isFullscreen() { return false; }
                String getString(Object... args) { return ""; } void onRefresh() { onRefresh(true); }
                boolean isFromCollect() { return true; } void finish() { throw new AssertionError("finish"); }
                String getName() { return "film"; } void showEmpty() {} void checkSearch(boolean b) { throw new AssertionError("search"); }
                Object service() { return null; } EpisodeHarness player() { return this; } void updatePlaybackHistoryPosition() {}
                void requestManualEpisodeStart() {}
                static class PlaybackEventCollector { static PlaybackEventCollector get() { return new PlaybackEventCollector(); }
                    void onStop(Object player) {} void updateHistory(History history) {} }
                // VIDEO
                public static String scenario(String mode) { return new EpisodeHarness().run(mode); }
                String run(String mode) {
                    EpisodePositionCache.get().reset();
                    intent.put("id","video"); intent.put("key","site"); intent.put("mark","folder");
                    if (mode.equals("newIntent")) {
                        Intent next = new Intent(); next.put("id","video"); next.put("key","site"); onNewIntent(next);
                        String counts = requests + ":"; next.put("playId","target"); onNewIntent(next);
                        counts += requests + ":" + getPlayId() + ":" + getMark() + ":";
                        next.remove("playId"); onNewIntent(next);
                        counts += requests + ":" + getPlayId() + ":" + getMark() + ":";
                        next.put("key","new"); onNewIntent(next);
                        return counts + requests + ":" + getPlayId() + ":" + getMark();
                    }
                    if (mode.equals("missing-refresh-manual")) {
                        intent.put("playId", "missing");
                        checkFlag(new Vod(getItems()));
                        onRefresh(true);
                        String afterRefresh = dispatches + ":" + getPlayId() + ":";
                        selectEpisode(first.getEpisodes.get(1), true);
                        return afterRefresh + dispatches + ":" + playing.getUrl + ":" + getPlayId() + ":" + mPendingExplicitEpisodeHistoryMatch;
                    }
                    intent.put("playId", mode.equals("name") ? "chapter" : List.of("same","changed","changed-cache").contains(mode) ? "target" : "missing");
                    if (mode.equals("changed") || mode.equals("changed-cache")) mHistory.url="old";
                    if (mode.equals("mark")) {
                        Vod item = new Vod(getItems());
                        // MARK
                        return mHistory.remarks;
                    }
                    if (mode.equals("emptyDetail")) setEmpty(true);
                    else checkFlag(new Vod(mode.equals("emptyFlags") ? List.of() : getItems()));
                    if (error == R.string.error_episode_not_found && playing == null) return "missing:" + getPlayId();
                    if (mode.equals("changed-cache")) return mHistory.position + ":" + mHistory.duration + ":" + EpisodePositionCache.get().getCalls;
                    return selected.getFlag + ":" + playing.getUrl + ":" + getPlayId() + ":" + mHistory.position + ":" + mHistory.duration + ":" + mPendingExplicitEpisodeHistoryMatch;
                }
            }
            """;
}
