package com.fongmi.android.tv.ui.activity;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

import org.junit.BeforeClass;
import org.junit.Test;

import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.lang.reflect.Method;


/** Executes the Activity's exact adoption/metadata methods with Android and service effects stubbed. */
public class VideoPlaybackDetailsTest {
    static Method scenario;

    @BeforeClass
    public static void compileActivityHook() throws Exception {
        Path root = Path.of(System.getProperty("user.dir"));
        if (!Files.exists(root.resolve("app/src/mobile"))) root = root.getParent();
        String source = Files.readString(root.resolve("app/src/mobile/java/com/fongmi/android/tv/ui/activity/VideoActivity.java"));
        StringBuilder methods = new StringBuilder();
        for (String signature : new String[]{
                "private void setArtwork(String url)", "private void setArtwork()",
                "private void applyPlaybackArtwork(Episode episode)", "private String getEpisodeArtwork(Episode episode)",
                "private void loadArtwork(String url, String owner)", "private boolean isCurrentArtworkRequest(String url, String owner)",
                "private String prepareVodEpisodeUi(Flag flag, Episode episode)", "private void invalidateVodRequests()",
                "private boolean shouldKeepPushArtwork()", "private MediaMetadata buildMetadata()",
                "private void saveHistorySnapshot(boolean exit)",
                "private String getKey()", "private String getId()", "private String getHistoryKey()",
                "private Flag getFlag()", "private Episode getEpisode()", "private Episode getPlaybackEpisode()",
                "public void onItemClick(Result result)",
                "private String audioQueueEpisodeKey(Episode episode)",
                "private void setPlayer(Result result)", "private void updateVod(Vod item)",
                "private void updatePlaybackDetails(Vod item)", "private void updateVod(Vod item, boolean partial)",
                "private void restoreMetadataViews()", "private void overlayMetadataText(TextView view, String text)",
                "private void setText(Vod item)", "private void setText(Vod item, boolean partial)",
                "private void setOther(TextView view, Vod item)", "private void setOther(TextView view, Vod item, boolean partial)",
                "private void updateFlag(Flag activated, List<Flag> items)",
                "private void setDetailLyrics(String text)", "private void setPlaybackLyrics(String text)"}) {
            if (source.contains(signature)) methods.append(method(source, signature));
        }
        String flag = Files.readString(root.resolve("app/src/main/java/com/fongmi/android/tv/bean/Flag.java"));
        String controller = Files.readString(root.resolve("app/src/main/java/com/fongmi/android/tv/playback/vod/VodPlaybackController.java"));
        String fixture = FIXTURE.replace("// ACTIVITY_METHODS", methods.toString().replace("android.util.Log", "AndroidLog"))
                .replace("// DETAILS_METHOD", method(controller, "public static void applyPlaybackDetails(Result result, Consumer<Vod> apply)"))
                .replace("com.fongmi.android.tv.player.PlaybackTrace.NONE", "\"\"")
                .replace("// MERGE_METHOD", method(flag, "public void mergeEpisodes(List<Episode> items, boolean rev)")
                        + method(flag, "private int indexOf(Episode episode)"));
        Path output = Files.createTempDirectory(Path.of(System.getProperty("java.io.tmpdir")), "mobile-playback-details-");
        Path java = output.resolve("PlaybackDetailsHarness.java");
        Files.writeString(java, fixture);
        // The Android compile classpath omits javax.tools; the JVM test runtime supplies it.
        var compiler = Class.forName("javax.tools.ToolProvider").getMethod("getSystemJavaCompiler").invoke(null);
        assertNotNull("Run this deterministic hook test with a JDK", compiler);
        var compile = Class.forName("javax.tools.Tool").getMethod("run", java.io.InputStream.class, java.io.OutputStream.class, java.io.OutputStream.class, String[].class);
        int exitCode = (Integer) compile.invoke(compiler, null, null, null, new String[]{"-d", output.toString(), java.toString(), root.resolve("app/src/main/java/com/fongmi/android/tv/playback/vod/VodArtworkState.java").toString()});
        assertEquals("Exact production hook must compile", 0, exitCode);
        var loader = new URLClassLoader(new java.net.URL[]{output.toUri().toURL()});
        scenario = loader.loadClass("PlaybackDetailsHarness").getMethod("scenario", String.class);
    }

    private static String method(String source, String signature) {
        int start = source.indexOf(signature), open = source.indexOf('{', start), depth = 1, end = open + 1;
        while (depth > 0) {
            char ch = source.charAt(end++);
            if (ch == '{') depth++;
            if (ch == '}') depth--;
        }
        return source.substring(start, end) + "\n";
    }

    private String run(String name) throws Exception { return (String) scenario.invoke(null, name); }

    @Test public void acceptedResultUpdatesDetailsAndKeepsSelectedEpisode() throws Exception {
        assertEquals("new|episode|2|new-pic|[00]detail|2020  US  drama", run("accepted"));
    }
    @Test public void partialPayloadDoesNotClearLyricsOrCompositeFields() throws Exception {
        assertEquals("new|episode|1|old-pic|[00]old|2020  US  drama", run("partial"));
    }
    @Test public void partialCompositeUpdateRetainsOtherComponents() throws Exception {
        assertEquals("new|episode|1|old-pic|[00]old|2025  US  drama", run("year"));
    }
    @Test public void externalOverlayIsRestoredBeforeNativeRefreshAndReappliedAfter() throws Exception {
        assertEquals("new|2025  US  drama|[00]old / provider title|provider info / new|2025  US  drama", run("external-overlay"));
    }
    @Test public void queueLyricsAndArtworkKeepPriorityOverDetailPayload() throws Exception {
        assertEquals("new|episode|2|queue-pic|[00]queue|2020  US  drama", run("queue"));
    }
    @Test public void resultDescriptionAndArtworkRemainAfterDetailHook() throws Exception {
        assertEquals("new|episode|2|result-pic|[00]result|2020  US  drama", run("result"));
    }
    @Test public void ordinaryDescriptionDoesNotEraseTimedLyrics() throws Exception {
        assertEquals("new|episode|1|old-pic|[00]old|2020  US  drama", run("description"));
    }
    @Test public void resultDescriptionKeepsExistingPriorityOverQueueLyrics() throws Exception {
        assertEquals("new|episode|2|queue-pic|[00]result|2020  US  drama", run("queue-result"));
    }
    @Test public void pushArtworkCannotBeReplacedByDetailOrResult() throws Exception {
        assertEquals("new|episode|2|old-pic|[00]detail|2020  US  drama", run("push"));
    }
    @Test public void noServiceDefersUntilReplay() throws Exception {
        assertEquals("old|pending|new", run("deferred"));
    }
    @Test public void lifecycleAndPreparedGuardsRejectDetails() throws Exception {
        for (String name : new String[]{"finishing", "destroyed", "stale", "prepared-no-service"})
            assertEquals(name, "old|episode|1|old-pic|[00]old|2020  US  drama", run(name));
    }
    @Test public void currentPreparedResultCanUpdateDetails() throws Exception {
        assertEquals("new|episode|2|new-pic|[00]detail|2020  US  drama", run("prepared"));
    }
    @Test public void missingHistoryIsIgnoredByNewUpdater() throws Exception {
        assertEquals("old", run("no-history"));
    }
    @Test public void legacyVodEventStillUsesFullUpdate() throws Exception {
        assertEquals("new|episode|1|old-pic||", run("legacy"));
    }

    @Test public void sameIdDoesNotDeleteHistoryOrTracks() throws Exception {
        assertEquals("site|original|0|0|0|true|true|true", run("id-same"));
    }
    @Test public void changedPlaybackIdCannotMigrateOrSaveHistory() throws Exception {
        assertEquals("site|original|0|0|0|true|true|true", run("id-changed"));
    }
    @Test public void playbackIdsCannotChangePushNamespace() throws Exception {
        assertEquals("push|original|0|0|0|true|true|true", run("id-push-same"));
        assertEquals("push|original|0|0|0|true|true|true", run("id-push-changed"));
        assertEquals("push|original|0|0|0|true|true|true", run("id-push-bare"));
        assertEquals("push|original|0|0|0|true|true|true", run("id-push-empty"));
    }
    @Test public void legacySameIdStillUsesExistingReplacementPath() throws Exception {
        assertEquals("site|original|0|1|0|true|true|true", run("id-legacy"));
    }

    @Test public void legacyChangedIdStillReplacesHistory() throws Exception {
        assertEquals("site|replacement|1|1|1|true|false|true", run("id-legacy-changed"));
    }
    @Test public void ignoredPlaybackIdDoesNotBlockMetadataOrFlags() throws Exception {
        assertEquals("site|original|0|0|1|true|true|true|new|2|episode", run("id-metadata"));
    }

    private static final String FIXTURE = """
            import java.util.*;
            import java.util.function.Consumer;
            import com.fongmi.android.tv.playback.vod.VodArtworkState;
            public class PlaybackDetailsHarness {
                String mDetailLyrics, mInlineLyrics, mDetailYear, mDetailArea, mDetailTypeName, mPlaybackEpisodeKey;
                EpisodeAdapter mEpisodeAdapter = new EpisodeAdapter();
                boolean mAudioStageVisible, available = true, finishing, destroyed, prepared, current = true, queued, push;
                long playerStartTime;
                Result mPendingPlayerResult;
                History mHistory = new History();
                Intent intent = new Intent();
                int navigationUpdates, historySaves;
                Binding mBinding = new Binding();
                Adapter mFlagAdapter = new Adapter();
                Quality mQualityAdapter = new Quality();
                Queue mVodEpisodeQueue = new Queue();
                PlayerManager manager = new PlayerManager();
                String artwork = "old-pic", mArtworkRequestUrl, mArtworkRequestOwner;
                final VodArtworkState mPlaybackArtwork = new VodArtworkState();
                Map<String,String> mAudioQueuePics = new HashMap<>();
                boolean mSkipKaraokeTrackAutoLoad;
                Vod mPendingDetailVod;
                Model mViewModel = new Model();
                // ACTIVITY_METHODS
                Result mAppliedPlayerResult;
                Vod mVod;
                Map<String, Integer> mSourceEpisodeSeasonCache = new HashMap<>();
                SubtitleSession subtitlePlaybackSession = new SubtitleSession();
                String getPlaybackControlTitle() { return getPlaybackControlTitle(getPlaybackEpisode()); }
                String getPlaybackControlTitle(Episode e) { return e.getName(); }
                String getPlaybackKey() { return getHistoryKey(); }
                String historyVodName(Vod v) { return v.getName(); }
                boolean isOriginSession() { return false; }
                boolean reloadHistoryAfterTmdbMatch() { return false; }
                boolean stampHistoryTmdbId() { return false; }
                boolean refreshCurrentHistoryEpisodeTitle() { return false; }
                void resumeHistoryAfterTmdbMatch() {}
                void publishPluginEpisodeContext(Episode e) {}
                void updateEpisodeFallbackStillUrl() {}
                void invalidateShortDramaQueue(String reason) {}
                void updateActionQuality(Result r) {}
                static class Danmaku {}
                static class PlayerButtonSetting { static final int PARSE = 0; static boolean isVisible(int button) { return true; } }
                static class SubtitleSession { void onPlaybackStarted(Object activity, Result r) {} }
                static class SubtitleRestoreCoordinator { static boolean restore(History h, PlayerManager p, Result r) { return false; } }
                static class EpisodePositionCache { static EpisodePositionCache get() { return new EpisodePositionCache(); } void save() {} }
                static class AndroidLog { static void d(String tag, String message) {} }
                long mInitialPlaybackPosition;
                Object mTmdbHeaderView;
                TmdbAdapter mTmdbUIAdapter;
                Origin mOrigin;
                static class Origin { String historyKey() { throw new AssertionError(); } }
                static class TmdbAdapter {
                    boolean isLoaded() { return false; }
                    Object getTmdbItem() { return null; }
                    Object getTmdbDetail() { return null; }
                    Object getCast() { return null; }
                    Object getCreators() { return null; }
                }
                MetadataSession mMetadataSession;
                static class MetadataSession { void updateTmdb(Object metadata, Object item, Object detail) {} }
                static class TmdbMetadataProvider {
                    static Object fromTmdb(Object item, Object detail, Object cast, Object creators) { return null; }
                }
                record DetailMetadata(String title, String info) {}
                DetailMetadata mMetadataOverlay;
                final List<Runnable> mMetadataRestore = new ArrayList<>();
                String nativeRefresh;
                void applyMetadataOverlay(DetailMetadata metadata) {
                    restoreMetadataViews();
                    mMetadataOverlay = metadata;
                    if (metadata == null) return;
                    overlayMetadataText(mBinding.name, metadata.title());
                    overlayMetadataText(mBinding.other, metadata.info());
                }
                String externalOverlayScenario() {
                    applyMetadataOverlay(new DetailMetadata("provider title", "provider info"));
                    Vod partial = new Vod(); partial.name="new"; partial.year="2025";
                    Result result = new Result(); result.list.add(partial);
                    setPlayer(result);
                    String overlaid = mBinding.name.text+"|"+mBinding.other.text;
                    applyMetadataOverlay(null);
                    return nativeRefresh+" / "+overlaid+" / "+mBinding.name.text+"|"+mBinding.other.text;
                }
                void startPlayer(String key, Result result, boolean parse, int timeout, Object metadata) { startPlayer(key, result, parse, timeout, metadata, 0); }
                long resolveInitialPlaybackPosition() { return 0; }
                boolean isOwner() { return true; }
                boolean isFullscreen() { return true; }
                boolean redirectToAudioIfNeeded(Result r) { return false; }
                boolean shouldUseTmdbDetailLayout() { return false; }
                boolean isTmdbDetailEnrichmentPending() { return false; }
                boolean shouldUseTmdbTabletWideLayout() { return false; }
                boolean shouldShowAutoTmdbMatchDialog(Vod v) { return false; }
                void bindLoadedTmdbDetail() {}
                void showNativeDetailFallback(Vod v) {}
                void showManualTmdbMatchDialog() {}
                void setPlainText(TextView view, String text) { view.setText(text); }
                void applyFusionNativeTextColors() {}
                void applyTmdbTabletVideoLayoutIfNeeded() {}
                void bindTmdbTabletTopSummary(Vod v) {}
                void restoreDefaultVideoLayout() {}
                void setNativeDetailInfoVisible(boolean visible) {}
                void applyAudioQueueMetadata(Episode e) { applyPlaybackArtwork(e); }
                String artworkScenario(String name) {
                    mHistory.pic="A"; setArtwork("A");
                    Episode first=getEpisode();
                    if(name.equals("art-initial")){ getFlag().episodes.clear();mPlaybackEpisodeKey=null;setArtwork("A");return artwork; }
                    Result r=new Result();r.artwork="B";
                    if(name.equals("art-queue"))mAudioQueuePics.put(mPlaybackEpisodeKey,"Q");
                    if(name.equals("art-push")){intent.putExtra("key","push");intent.putExtra("pic","A");}
                    if(name.equals("art-rejected")){prepared=true;current=false;}
                    if(name.equals("art-prepared"))prepared=true;
                    if(name.equals("art-deferred")||name.equals("art-deferred-invalidate"))available=false;
                    if(name.equals("art-finishing"))finishing=true;
                    if(name.equals("art-destroyed"))destroyed=true;
                    setPlayer(r);
                    if(name.equals("art-deferred")){String before=artwork;available=true;setPlayer(mPendingPlayerResult);return before+"|"+artwork+"|"+mHistory.pic;}
                    if(name.equals("art-reopen")){saveHistorySnapshot(false);PlaybackDetailsHarness reopened=new PlaybackDetailsHarness();reopened.mHistory.pic=History.savedPic;reopened.setArtwork();return mHistory.pic+"|"+reopened.artwork;}
                    if(name.equals("art-refresh")){Vod v=new Vod();v.pic="C";updatePlaybackDetails(v);return mHistory.pic+"|"+artwork+"|"+buildMetadata().pic;}
                    if(name.equals("art-quality")){onItemClick(new Result());return mHistory.pic+"|"+artwork+"|"+startedMetadata.pic;}
                    if(name.equals("art-null")){Result next=new Result();next.artwork=null;setPlayer(next);return mHistory.pic+"|"+artwork+"|"+buildMetadata().pic;}
                    if(name.equals("art-empty")){setPlayer(new Result());return mHistory.pic+"|"+artwork+"|"+buildMetadata().pic;}
                    if(name.equals("art-deferred-invalidate")){invalidateVodRequests();return getEpisodeArtwork(first)+"|"+(mPendingPlayerResult==null);}
                    if(name.equals("art-prepared-next")){Episode next=new Episode("next",true);first.selected=false;getFlag().episodes.add(next);prepareVodEpisodeUi(getFlag(),next);prepared=true;setPlayer(new Result());return artwork+"|"+buildMetadata().pic+"|"+mHistory.pic;}
                    if(name.equals("art-new-item")){invalidateVodRequests();mHistory=new History();setArtwork("C");prepareVodEpisodeUi(getFlag(),first);setPlayer(new Result());return artwork+"|"+buildMetadata().pic+"|"+mHistory.pic;}
                    if(name.equals("art-image-invalidate")){CustomTarget<Drawable> old=ImgUtil.requests.get(ImgUtil.requests.size()-1);mBinding.exo.shown=new Drawable("current");invalidateVodRequests();old.onResourceReady(new Drawable("stale"),null);old.onLoadFailed(new Drawable("failed"));return mBinding.exo.shown.name;}
                    if(name.equals("art-empty-owner")){loadArtwork("empty-owner",null);CustomTarget<Drawable> old=ImgUtil.requests.get(ImgUtil.requests.size()-1);mBinding.exo.shown=new Drawable("current");invalidateVodRequests();old.onResourceReady(new Drawable("stale"),null);old.onLoadFailed(new Drawable("failed"));return mBinding.exo.shown.name;}
                    if(name.equals("art-empty-url")){int count=ImgUtil.requests.size();loadArtwork(null,null);invalidateVodRequests();return (count==ImgUtil.requests.size())+"|"+isCurrentArtworkRequest("","");}
                    if(name.equals("art-stale-url")){CustomTarget<Drawable> old=ImgUtil.requests.get(ImgUtil.requests.size()-1);Result next=new Result();next.artwork="C";setPlayer(next);ImgUtil.requests.get(ImgUtil.requests.size()-1).onResourceReady(new Drawable("latest"),null);old.onResourceReady(new Drawable("stale"),null);old.onLoadFailed(new Drawable("failed"));return mBinding.exo.shown.name;}
                    if(name.equals("art-retry")){prepareVodEpisodeUi(getFlag(),first);return artwork+"|"+mHistory.pic;}
                    if(name.equals("art-invalidate")){invalidateVodRequests();return getEpisodeArtwork(first)+"|"+(mPendingPlayerResult==null);}
                    if(name.equals("art-next")){Episode next=new Episode("next",true);first.selected=false;getFlag().episodes.add(next);prepareVodEpisodeUi(getFlag(),next);setPlayer(new Result());return artwork+"|"+buildMetadata().pic+"|"+mHistory.pic;}
                    if(name.equals("art-metadata")){first.selected=false;Episode selected=new Episode("selected",true);getFlag().episodes.add(selected);mAudioQueuePics.put(audioQueueEpisodeKey(selected),"wrong");return artwork+"|"+buildMetadata().pic+"|"+mPlaybackEpisodeKey;}
                    if(name.equals("art-stale-image")){CustomTarget<Drawable> old=ImgUtil.requests.get(ImgUtil.requests.size()-1);Episode next=new Episode("next",true);first.selected=false;getFlag().episodes.add(next);prepareVodEpisodeUi(getFlag(),next);Drawable latest=new Drawable("latest");ImgUtil.requests.get(ImgUtil.requests.size()-1).onResourceReady(latest,null);old.onResourceReady(new Drawable("stale"),null);old.onLoadFailed(new Drawable("failed"));return mBinding.exo.shown.name;}
                    return mHistory.pic+"|"+artwork+"|"+buildMetadata().pic;
                }
                static class Model {void cancelDetailContent(){} void cancelPlayerContent(){}}
                static class MediaMetadata {String pic; MediaMetadata(String p){pic=p;}}
                static class Task {static void execute(Runnable r){r.run();}}
                static class RefreshEvent {static void history(){}}
                @interface NonNull {} @interface Nullable {}
                static class Drawable {String name; Drawable(String n){name=n;}}
                interface Transition<T> {}
                static abstract class CustomTarget<T> {public abstract void onResourceReady(T d,Transition<? super T> t); public void onLoadFailed(Drawable d){}}
                static class ImgUtil {static List<CustomTarget<Drawable>> requests=new ArrayList<>();
                    static void load(PlaybackDetailsHarness h,String url,CustomTarget<Drawable> target){h.artwork=url;requests.add(target);}}
                static class Exo {Drawable shown; void setDefaultArtwork(Drawable d){shown=d;}}
                static class Cover {void setImageResource(int r){} void setImageDrawable(Drawable d){}}

                public static String scenario(String name) {
                    PlaybackDetailsHarness h = new PlaybackDetailsHarness();
                    Vod old = new Vod(); old.year="2020"; old.area="US"; old.type="drama"; old.content="[00]old";
                    h.setText(old);
                    h.mBinding.name.setText("old");
                    h.mFlagAdapter.items.add(new Flag());
                    h.getFlag().episodes.add(new Episode("episode", true));
                    h.getFlag().position = 0;
                    h.mPlaybackEpisodeKey=h.audioQueueEpisodeKey(h.getEpisode());
                    if (name.equals("external-overlay")) return h.externalOverlayScenario();
                    if (name.startsWith("art-")) return h.artworkScenario(name);
                    if (name.startsWith("id-")) return h.identityScenario(name);
                    Vod detail = new Vod(); detail.name="new";
                    Result r = new Result(); r.list.add(detail);
                    if (!Set.of("partial", "year", "legacy", "description").contains(name)) {
                        detail.pic="new-pic"; detail.content="[00]detail";
                        Flag f = new Flag(); f.episodes.add(new Episode("addition", false)); detail.flags.add(f);
                    }
                    if (name.equals("year")) detail.year="2025";
                    if (name.startsWith("queue")) { h.queued=true; h.mInlineLyrics="[00]queue"; h.mAudioQueuePics.put(h.mPlaybackEpisodeKey,"queue-pic"); }
                    if (name.equals("description")) detail.content="Updated description without timed lyrics";
                    if (name.equals("push")) { h.intent.putExtra("key","push"); h.intent.putExtra("pic","old-pic"); }
                    if (name.endsWith("result")) { r.artwork="result-pic"; r.desc="[00]result"; }
                    if (name.equals("finishing")) h.finishing=true;
                    if (name.equals("destroyed")) h.destroyed=true;
                    if (name.startsWith("prepared") || name.equals("stale")) h.prepared=true;
                    if (name.equals("stale")) h.current=false;
                    if (name.equals("prepared-no-service") || name.equals("deferred")) h.available=false;
                    if (name.equals("no-history")) {
                        h.mHistory=null;
                        try { h.getClass().getDeclaredMethod("updatePlaybackDetails", Vod.class).invoke(h, detail); }
                        catch (Exception e) { throw new AssertionError(e); }
                        return h.mBinding.name.text;
                    }
                    if (name.equals("legacy")) h.updateVod(detail); else h.setPlayer(r);
                    if (name.equals("deferred")) {
                        String before=h.mBinding.name.text+"|"+(h.mPendingPlayerResult==r?"pending":"lost");
                        h.available=true; h.setPlayer(h.mPendingPlayerResult);
                        return before+"|"+h.mBinding.name.text;
                    }
                    return h.mBinding.name.text+"|"+h.getEpisode().name+"|"+
                        h.getFlag().episodes.size()+"|"+h.artwork+"|"+h.mInlineLyrics+"|"+h.mBinding.other.text;
                }
                String identityScenario(String name) {
                    boolean push = name.startsWith("id-push");
                    intent.putExtra("key", push ? "push" : "site");
                    intent.putExtra("id", "original");
                    String initialKey = getHistoryKey();
                    mHistory.key = initialKey;
                    mHistory.historyRows.add(initialKey);
                    mHistory.trackRows.add(initialKey);
                    Vod detail = new Vod();
                    detail.id = switch (name) {
                        case "id-legacy", "id-same" -> "original";
                        case "id-push-same" -> "push://original";
                        case "id-push-changed" -> "push://replacement";
                        case "id-push-empty" -> "push://";
                        default -> "replacement";
                    };
                    Result result = new Result();
                    result.list.add(detail);
                    if (name.equals("id-metadata")) {
                        detail.name="new";
                        Flag flag = new Flag(); flag.episodes.add(new Episode("addition", false)); detail.flags.add(flag);
                    }
                    if (name.startsWith("id-legacy")) updateVod(detail);
                    else if (name.equals("id-metadata")) setPlayer(result);
                    else { setPlayer(result); setPlayer(result); }
                    return getKey()+"|"+getId()+"|"+mHistory.replacements+"|"+navigationUpdates+"|"+historySaves+"|"+
                            mHistory.historyRows.contains(getHistoryKey())+"|"+mHistory.trackRows.contains(initialKey)+"|"+
                            mHistory.key.equals(getHistoryKey())+
                            (name.equals("id-metadata") ? "|"+mBinding.name.text+"|"+getFlag().episodes.size()+"|"+getEpisode().name : "");
                }
                Object service(){return available?this:null;} PlayerManager player(){return manager;}
                boolean isFinishing(){return finishing;} boolean isDestroyed(){return destroyed;}
                void invalidateAutoDanmaku(){} void setUseParse(boolean v){} boolean isUseParse(){return false;}
                void setQualityVisible(boolean v){}
                String getPic(){return Objects.toString(intent.getStringExtra("pic"), "");}
                String getContextWall(){return "wall";} void setContextWall(String s){}
                void beginPlayHealth(){} String getEpisodePlayFlag(Flag f,Episode e){return "flag";}
                boolean isMusicLike(){return false;} String getEpisodeInlineLyrics(Episode e){return mDetailLyrics;}
                void clearLyrics(){} void clearKaraokeState(){} boolean shouldUseImmersiveAudio(){return false;}
                void setAudioStageVisible(boolean b){} void resetNextEpisodePreload(){}
                void updateAudioMiniPlayer(){} void updateAudioArtworkColor(Drawable d){}
                boolean canSavePlaybackHistory(History h){return h!=null;}
                String getAudioStageTitle(){return "title";} String getAudioStageArtist(String s){return "artist";}
                boolean isAudioQueueEpisode(Episode e){return queued;}
                void updateAudioStageText() {
                    if (mMetadataOverlay != null) nativeRefresh=mBinding.name.text+"|"+mBinding.other.text+"|"+mInlineLyrics;
                }
                void searchAutoDanmaku(Result r,PlayerManager p,String s){}
                MediaMetadata startedMetadata; void startPlayer(String k,Result r,boolean b,int t,Object m, long position){startedMetadata=(MediaMetadata)m;}
                Site getSite(){return new Site();}

                void setEpisodeAdapter(List<Episode> items){} void setMetadata(){}
                void syncHistory(){historySaves++; mHistory.historyRows.add(mHistory.key);}
                void updateKeep(){} void updateNavigationKey(){navigationUpdates++;} Intent getIntent(){return intent;}
                void applyAudioPageMode(boolean b){}
                void setText(TextView v,int id,String s){if(!s.isEmpty() || v.text.isEmpty())v.setText(s);}
                String getString(int id,Object... values){return String.valueOf(values[0]);}
                String getTimedLyrics(String text){return text.startsWith("[00]")?text:"";}
                static class Vod {
                    String id="",name="",pic="",content="",year="",area="",type="";
                    List<Flag> flags=new ArrayList<>();
                    String getId(){return id;} String getName(){return name;} String getPic(){return pic;}
                    String getDirector(){return "";} String getActor(){return "";} String getContent(){return content;}
                    String getRemarks(){return "";} String getYear(){return year;} String getArea(){return area;}
                    String getTypeName(){return type;} List<Flag> getFlags(){return flags;}
                }
                static class Result { List<Danmaku> getDanmaku() { return List.of(); } boolean hasMsg() { return !getMsg().isEmpty(); } String getRealUrl() { return "url"; }
                    String artwork="",desc=""; List<Vod> list=new ArrayList<>(); List<Vod> getList(){return list;}
                    boolean shouldUseParse(){return false;} Url getUrl(){return new Url();} String getMsg(){return "";}
                    boolean hasArtwork(){return artwork!=null&&!artwork.isEmpty();} String getArtwork(){return artwork;}
                    boolean hasPosition(){return false;} long getPosition(){return 0;}
                    boolean hasDesc(){return !desc.isEmpty();} String getDesc(){return desc;}
                }
                static class VodPlaybackController {
                    // DETAILS_METHOD
                }
                static class Episode {String name; boolean selected; Episode(String n,boolean s){name=n;selected=s;}
                    String getName(){return name;} String getUrl(){return name;} boolean isSelected(){return selected;}
                    boolean matchesName(Episode other){return name.equals(other.name);}}
                static class EpisodeAdapter {boolean isEmpty(){return true;} Episode getActivated(){return null;}}
                static class Flag { void mergeEpisode(Episode target, Episode item) {}
                    List<Episode> episodes=new ArrayList<>(); int position;
                    List<Episode> getEpisodes(){return episodes;} int getPosition(){return position;}
                    void setPosition(int p){position=p;} boolean isPositionValid(){return position>=0&&position<episodes.size();}
                    // MERGE_METHOD
                    public boolean equals(Object o){return o instanceof Flag;}
                }
                static class Adapter {List<Flag> items=new ArrayList<>(); List<Flag> getItems(){return items;} void add(Flag f){items.add(f);} boolean isEmpty(){return items.isEmpty();} Flag getActivated(){return items.get(0);}}
                class Queue {boolean isApplying(Result r){return prepared;}}
                class PlayerManager { boolean isEmpty() { return false; } boolean isIjk() { return false; }static MediaMetadata buildMetadata(String t,String a,String p){return new MediaMetadata(p);} boolean isCurrentVodResult(Result r){return current;} void setMetadata(Object m){}
                    String getPlaybackTraceId(){return "";} void applyPreparedVodDanmaku(Result r){}}
                static class History { String getVodName(){return "name";} void enrichMeta(String type, String area, String actor, String director, String year) {}
                    String pic="old-pic", key=""; int replacements;
                    Set<String> historyRows=new HashSet<>(), trackRows=new HashSet<>();
                    void replace(String next){if(next==null||next.isEmpty()||next.equals(key))return;replacements++; historyRows.remove(key); trackRows.remove(key); key=next; historyRows.add(key);}
                    String getKey(){return key;} void setVodName(String s){}
                    String getVodPic(){return pic;} void setVodPic(String s){pic=s;}
                    static String savedPic; History copy(){History h=new History();h.pic=pic;return h;}
                    long getDuration(){return 0;} History merge(){return this;} void save(){savedPic=pic;}
                    boolean isRevSort(){return true;} void setPosition(long p){} long getPosition(){return 0;} long getOpening(){return 0;}
                }
                static class Intent {
                    Map<String,String> extras=new HashMap<>();
                    void putExtra(String k,String v){extras.put(k,v);} String getStringExtra(String k){return extras.get(k);}
                }
                static class AppDatabase {static final String SYMBOL="@@@";}
                static class VodConfig {static int getCid(){return 1;}}
                static class SiteApi {static final String PUSH="push";}
                static class Site { String getDisplayName() { return getName(); }String getName(){return "site";} int getTimeout(){return 0;}}
                static class TextView {String text="";void setText(CharSequence s){text=s.toString();}int visibility; void setVisibility(int v){visibility=v;} int getVisibility(){return visibility;} String getText(){return text;} void setSelected(boolean v){}}
                static class Swipe {void setRefreshing(boolean b){}}
                static class Binding {TextView name=new TextView(),site=new TextView(),director=new TextView(),actor=new TextView(),
                    content=new TextView(),remark=new TextView(),other=new TextView(); Control control=new Control(); Swipe swipeLayout=new Swipe();
                    Exo exo=new Exo(); Cover audioCover=new Cover();}
                static class Control {TextView title=new TextView(),parse=new TextView();}
                static class Quality { void setPosition(int position) {}void addAll(Result r){}int getPosition(){return 0;}}
                static class Url {boolean isMulti(){return false;}void set(int p){}}
                static class View {static int GONE=8,VISIBLE=0;}
                static class TextUtils {static boolean isEmpty(String s){return s==null||s.isEmpty();} static boolean equals(CharSequence a,CharSequence b){return Objects.equals(a,b);}}
                static class Util {static String substring(String s,int n){return s.length()<n?"":s.substring(0,s.length()-n);}}
                static class R {static class drawable {static int artwork;} static class string {static int detail_site,detail_director,detail_actor,detail_year,detail_area,detail_type,detail_title;}}
                static class SpiderDebug {static void log(String a,String b,Object... values){}}
                static class NextEpisodePreload {static void discardReady(){}}
                static class PlaybackEventCollector {static PlaybackEventCollector get(){return new PlaybackEventCollector();}void updateHistory(History h){}}
            }
            """;
}
