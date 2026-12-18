package com.fongmi.android.tv.ui.activity;

import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.IOException;
import java.lang.reflect.Method;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;

import static org.junit.Assert.*;

public class VodExplicitEpisodeMobileTest {
    private static URLClassLoader loader;
    private static Path tempDir;
    private static Method run;
    private static String source;

    @BeforeClass public static void compileHooks() throws Exception {
        Path root = Path.of(System.getProperty("user.dir"));
        if (!Files.exists(root.resolve("app/src/mobile"))) root = root.getParent();
        source = Files.readString(root.resolve("app/src/mobile/java/com/fongmi/android/tv/ui/activity/VideoActivity.java"));
        String controller = Files.readString(root.resolve("app/src/main/java/com/fongmi/android/tv/playback/vod/VodPlaybackController.java"));
        StringBuilder methods = new StringBuilder();
        for (String signature : new String[]{"private String getPlayId()", "private void clearPlayId()",
                "private String getKey()", "private String getId()", "protected void onNewIntent(Intent intent)",
                "private void checkFlag(Vod item)", "private void setEmpty(boolean finish)",
                "public void onItemClick(Episode item)", "private void selectEpisode(Episode item, boolean manualStart)",
                "private void selectEpisode(Episode item, boolean manualStart, boolean allowFullscreen)",
                "private void onRefresh(boolean savePrevious)",
                "private void updateHistory(Episode item, boolean sampleCurrent)"}) {
            methods.append(method(source, signature));
        }
        String resolution = controller.substring(controller.indexOf("public static ExplicitEpisodeMatch resolveExplicitEpisode"),
                controller.indexOf("public void requestPlayer"));
        tempDir = Files.createTempDirectory("mobile-explicit-episode");
        Path java = tempDir.resolve("ExplicitHook.java");
        Files.writeString(java, FIXTURE.replace("// METHODS", methods).replace("// RESOLUTION", resolution));
        Object compiler = Class.forName("javax.tools.ToolProvider").getMethod("getSystemJavaCompiler").invoke(null);
        Method compile = Class.forName("javax.tools.Tool").getMethod("run", java.io.InputStream.class, java.io.OutputStream.class, java.io.OutputStream.class, String[].class);
        assertEquals(0, compile.invoke(compiler, null, null, null, new String[]{"-d", tempDir.toString(), java.toString()}));
        loader = new URLClassLoader(new java.net.URL[]{tempDir.toUri().toURL()});
        run = loader.loadClass("ExplicitHook").getMethod("scenario", String.class);
    }

    @AfterClass public static void tearDown() throws Exception {
        if (loader != null) loader.close();
        if (tempDir != null) {
            try (var stream = Files.walk(tempDir)) {
                stream.sorted(Comparator.reverseOrder()).forEach(path -> {
                    try { Files.deleteIfExists(path); } catch (IOException ignored) {}
                });
            }
        }
    }

    private static String method(String text, String signature) {
        int start = text.indexOf(signature);
        assertTrue(signature, start >= 0);
        int end = text.indexOf('{', start) + 1, depth = 1;
        while (depth > 0) {
            char c = text.charAt(end++);
            if (c == '{') depth++;
            if (c == '}') depth--;
        }
        return text.substring(start, end) + "\n";
    }

    @Test public void exactIdWinsOverPreferredNameAndIsConsumedOnce() throws Exception {
        assertEquals("B:target:55:120:false:", run.invoke(null, "target"));
        assertEquals("B:target:-1:-1:false:", run.invoke(null, "changed"));
        assertEquals("A:other:-1:-1:false:", run.invoke(null, "First"));
    }

    @Test public void explicitChangedUrlBypassesEpisodePositionCache() throws Exception {
        assertEquals("-1:-1:0", run.invoke(null, "changed-cache"));
    }

    @Test public void missingNeverStartsFlowOrSearchOrFinishes() throws Exception {
        for (String scenario : new String[]{"missing", "no-flags", "no-detail"})
            assertEquals("error:7", run.invoke(null, scenario));
        assertEquals("restored", run.invoke(null, "restore"));
        assertEquals("fallback", run.invoke(null, "normal"));
    }

    @Test public void newIntentDistinguishesSiteAndExplicitSelection() throws Exception {
        assertEquals("0::old", run.invoke(null, "intent-same-clean"));
        assertEquals("1::null", run.invoke(null, "intent-same-after-failed"));
        assertEquals("1:target:null", run.invoke(null, "intent-id"));
        assertEquals("1::null", run.invoke(null, "intent-site"));
    }

    @Test public void playerRefreshNeverPlaysEpisodeZeroWhilePlayIdIsMissingAndManualSelectionRecovers() throws Exception {
        assertEquals("0:missing:1:other::false", run.invoke(null, "missing-refresh-manual"));
    }

    @Test public void markAndErrorPathsStayIsolated() {
        assertTrue(method(source, "private boolean checkHistory(Vod item)").contains("getPlayId().isEmpty() && !TextUtils.isEmpty(getMark())"));
        String startVod = method(source, "public static void start(Activity activity, String key, Vod item, String mark)");
        assertTrue("start(Activity,String,Vod,String) must forward wallPic=null, content, empty searchKeyword, and playId to 12-arg start",
                startVod.contains("(TmdbItem) null, null, item.getContent(), \"\", item.getPlayId()"));
        String error = method(source, "private void showMissingEpisodeError(int resId)");
        for (String call : new String[]{"mVodEpisodeQueue.cancel()", "NextEpisodePreload.discardReady()",
                "mViewModel.cancelPlayerContent()", "invalidatePlayerContent()", "player().stop()", "player().clear()", "showError(getString(resId))"})
            assertTrue(call, error.contains(call));
        assertFalse(error.contains("startFlow()"));
    }

    private static final String FIXTURE = """
            import java.util.*;
            class Intent extends HashMap<String,String> {
                static final int FLAG_ACTIVITY_REORDER_TO_FRONT = 1;
                int getFlags(){return 0;}
                String getStringExtra(String k){return get(k);} boolean hasExtra(String k){return containsKey(k);}
                void removeExtra(String k){remove(k);} void putExtras(Intent i){putAll(i);}
            }
            class Base {void onNewIntent(Intent i){}}
            public class ExplicitHook extends Base {
                static class TextUtils {
                    static boolean isEmpty(String s){return s==null||s.isEmpty();}
                    static boolean equals(String a,String b){return Objects.equals(a,b);}
                }
                record Episode(String getName,String getUrl){
                    boolean matchesName(Episode e){return getName.equals(e.getName);}
                    boolean matchesPlayback(Episode e, boolean versionAware){return matchesName(e);}
                    Object getTmdbEpisode(){return null;} Object playbackIdentity(){return null;}
                }
                record Flag(String getFlag,List<Episode> getEpisodes){
                    Episode findByName(String name){return getEpisodes.stream().filter(e->e.getName.equals(name)).findFirst().orElse(null);}
                    boolean containsEpisodeUrl(Episode e){return false;}
                }
                record Vod(List<Flag> getFlags){}
                static class Trans {static String s2t(String s){return s;}}
                static class TorrentUrl {
                    static boolean match(String url){return url!=null&&url.regionMatches(true,0,"magnet://file?",0,14);}
                    static boolean sameHistory(String saved,String current){return Objects.equals(saved,current);}
                }
                static class VodPlaybackController {
                    record ExplicitEpisodeMatch(Flag flag, Episode episode){}
                    // RESOLUTION
                }
                static class History {
                    Flag flag; String url="target"; long position=55, duration=120;
                    String getEpisodeUrl(){return url;} Episode getEpisode(){return new Episode("Same",url);}
                    Flag getFlag(){return flag;} String getVodFlag(){return flag.getFlag();}
                    boolean isRevSort(){return true;} String getVodRemarks(){return "Same";}
                    void setVodFlag(String s){} void setVodRemarks(String s){} void setEpisodeUrl(String s){url=s;}
                    void setTmdbEpisodePosition(Object p){}
                    long getPosition(){return position;} void setPosition(long p){position=p;} void setDuration(long d){duration=d;}
                }
                static class EpisodePositionCache {
                    static final EpisodePositionCache INSTANCE = new EpisodePositionCache();
                    static EpisodePositionCache get(){return INSTANCE;}
                    static class EpisodePosition{final long position, duration; EpisodePosition(long p,long d){position=p;duration=d;}}
                    int getCalls;
                    void reset(){getCalls=0;}
                    void put(String key,String id,String flag,String name,long pos,long dur){}
                    EpisodePosition get(String key,String id,String flag,String name){getCalls++;return new EpisodePosition(777,888);}
                }
                static class OriginHistoryPlayback {
                    static final String EXTRA_CID="origin_cid", EXTRA_KEY="origin_key", EXTRA_PAYLOAD="origin_payload";
                    static boolean hasPayload(Intent i){return false;}
                    void release(){}
                }
                static final String EXTRA_TMDB_PLAY_FLAG="tmdb_flag", EXTRA_TMDB_PLAY_FLAG_KEY="tmdb_flag_key",
                        EXTRA_TMDB_PLAY_EPISODE_NAME="tmdb_ep_name", EXTRA_TMDB_PLAY_EPISODE_URL="tmdb_ep_url",
                        EXTRA_TMDB_PLAY_SEASON_NUMBER="tmdb_season", EXTRA_TMDB_PLAY_EPISODE_NUMBER="tmdb_ep_num",
                        EXTRA_RESUME_FROM_HISTORY="resume_history", EXTRA_RESUME_HISTORY_CID="resume_cid", EXTRA_RESUME_HISTORY_KEY="resume_key";
                static class C {static long TIME_UNSET=-1;}
                static class R {static class string {static int error_episode_not_found=7, play_ready=8;}}
                static class View {static int GONE=0,VISIBLE=1;}
                static class SpiderDebug {static void log(Object... args){}}
                static class Notify {static void show(String s){}}
                static class PlaybackEventCollector {
                    static PlaybackEventCollector get(){return new PlaybackEventCollector();}
                    void onStop(Object p){} void updateHistory(History h){}
                }
                Intent intent=new Intent(); Intent getIntent(){return intent;}
                boolean mAudioMiniExpanding,mAudioMiniMode,mPendingExplicitEpisodeHistoryMatch,mRestoringConfigurationPlayback,mDeferFlagSwitchPlayback,mProgrammaticFlagSwitch,shortDramaSession,tmdbHistoryResumePending;
                OriginHistoryPlayback mOrigin; Object mPendingDetailVod,mPendingPlayerResult,mAppliedPlayerResult,mImmersiveAudioResolved;
                Map<String,Object> mSourceEpisodeSeasonCache=new HashMap<>(); String mSourceVodName="";
                ExplicitHook mBinding=this,swipeLayout=this,flag=this,mFlagAdapter=this,mEpisodeAdapter=this,mVodEpisodeQueue=this,mNextEpisodePreload=this,mClock=this,name=this,mViewModel=this,subtitlePlaybackSession=this,mTmdbUIAdapter=this,mIntroSkipPlayback=this;
                History mHistory=new History(); Flag selected; Episode playing; List<Flag> flags; int reloads, dispatches; String result="";
                List<Flag> getItems(){return flags;} Flag getFlag(){return selected;}
                int getItemCount(){return selected==null?0:selected.getEpisodes().size();}
                Episode getEpisode(){return playing!=null?playing:selected.getEpisodes().get(0);}
                void setVisibility(int v){} void setRefreshing(boolean v){} void setText(String s){}
                void invalidateVodRequests(){} void saveHistory(){} void setOrient(){} void checkId(){reloads++;}
                void updatePlaybackHistoryPosition(){} ExplicitHook service(){return this;} ExplicitHook player(){return this;}
                void requestManualEpisodeStart(){}
                boolean isEmpty(){return false;} int getPlayer(){return 0;} String getHistoryKey(){return "k";}
                String getEpisodePlayFlag(Flag f, Episode e){return f.getFlag();} Object takePrepared(Object... a){return null;}
                void cancel(){} void stop(){} void stop(Object c){} void clear(){} void reset(){} void setCallback(Object c){} void clearLyrics(){} void clearKaraokeState(){}
                void clearMetadataContent(){} Object miniTrack(){return null;} void invalidateShortDramaQueue(String r){} void resetMetadata(){}
                void invalidateEpisodeTitlesCache(){} void resetPlaybackOwnership(){} void cancelPlayerContent(){} void invalidatePlayerContent(){}
                void beginDetailRequest(){} boolean isShortDramaSource(){return false;} void exitFullscreen(){} void syncShortDramaGesture(){}
                void applyImmersiveAudioSelection(Object r){} Flag resolveHistoryPlaybackFlag(List<Flag> f){return mHistory.getFlag();}
                void loadTmdbRelatedVideosForCurrentEpisode(){} boolean isOriginSession(){return false;}
                Episode withSourceSeasonEpisodeIdentity(Episode e){return e;} String getCurrentHistoryEpisodeCacheName(){return mHistory.getVodRemarks();}
                boolean skipEpisodePositionCache(){return false;} int currentSourceSeasonNumber(){return 0;} String episodePositionCacheName(Episode e,int s){return e.getName();}
                void setHistoryFlag(Flag f){mHistory.setVodFlag(f.getFlag());} String getHistoryEpisodeName(Episode e){return e.getName();}
                long getPosition(){return mHistory.position;} long getDuration(){return mHistory.duration;}
                void syncCurrentAudioPlaylistMetadata(){} void toggle(Episode e){playing=e;} void setEpisodeAdapter(List<Episode> e){}
                void applyAudioQueueMetadata(Episode e){} boolean isFullscreen(){return false;} String getString(Object... a){return "";}
                boolean shouldEnterFullscreen(Episode e){return true;}
                void onRefresh(){onRefresh(true);}
                void getPlayer(Flag f, Episode e, Object prepared){dispatches++; playing=e; updateHistory(e,false); result=selected.getFlag()+":"+e.getUrl()+":"+mHistory.position+":"+mHistory.duration+":"+mPendingExplicitEpisodeHistoryMatch+":"+getPlayId();}
                void restoreFlagSelectionWithoutPlayback(){result="restored";}
                void startFlow(){throw new AssertionError();} void showMissingEpisodeError(int id){result="error:"+id;}
                void selectFlag(Flag f){selected=f;} void onItemClick(Flag f){result="fallback";}
                void reverseEpisode(boolean scroll){} boolean isFromCollect(){return true;} void finish(){throw new AssertionError();}
                String getName(){return "vod";} void showEmpty(){throw new AssertionError();} void checkSearch(boolean b){throw new AssertionError();}
                Object mR4; static class App {static void post(Object r,int t){throw new AssertionError();}}
                // METHODS
                public static String scenario(String s){return new ExplicitHook().test(s);}
                String test(String s){
                    EpisodePositionCache.get().reset();
                    if(s.startsWith("intent-")){
                        intent.put("id","v"); intent.put("key","site"); intent.put("mark","old");
                        if(!s.equals("intent-same-clean")) intent.put("playId","old");
                        Intent next=new Intent(); next.put("id","v"); next.put("key",s.equals("intent-site")?"new":"site");
                        if(s.equals("intent-id")) next.put("playId","target");
                        onNewIntent(next); return reloads+":"+getPlayId()+":"+intent.get("mark");
                    }
                    mHistory.flag=new Flag("A",List.of(new Episode("target","wrong"),new Episode("First","other")));
                    flags=s.equals("no-flags")?List.of():List.of(mHistory.flag,new Flag("B",List.of(new Episode("Same","target"))));
                    if(s.equals("missing-refresh-manual")){
                        intent.put("playId","missing"); checkFlag(new Vod(flags)); onRefresh(true);
                        String afterRefresh = dispatches + ":" + getPlayId() + ":";
                        onItemClick(mHistory.flag.getEpisodes().get(1));
                        return afterRefresh + dispatches + ":" + playing.getUrl() + ":" + getPlayId() + ":" + mPendingExplicitEpisodeHistoryMatch;
                    }
                    boolean checkCache=s.equals("changed-cache");
                    if(s.equals("changed")||checkCache){mHistory.url="previous";s="target";}
                    mRestoringConfigurationPlayback=s.equals("restore");
                    if(!s.equals("normal")) intent.put("playId",s);
                    if(s.equals("no-detail")) setEmpty(true); else checkFlag(new Vod(flags));
                    if(checkCache) return mHistory.position+":"+mHistory.duration+":"+EpisodePositionCache.get().getCalls;
                    return result;
                }
            }
            """;
}
