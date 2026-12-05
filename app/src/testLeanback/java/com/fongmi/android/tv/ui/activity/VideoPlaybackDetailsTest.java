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
    private static Method scenario;

    @BeforeClass
    public static void compileActivityHook() throws Exception {
        Path root = Path.of(System.getProperty("user.dir"));
        if (!Files.exists(root.resolve("app/src/leanback"))) root = root.getParent();
        String source = Files.readString(root.resolve("app/src/leanback/java/com/fongmi/android/tv/ui/activity/VideoActivity.java"));
        StringBuilder methods = new StringBuilder();
        for (String signature : new String[]{
                "private Episode getEpisode()", "private Episode getPlaybackEpisode()",
                "private String audioQueueEpisodeKey(Episode episode)",
                "private void setPlayer(Result result)", "private void updateVod(Vod item)",
                "private void updatePlaybackDetails(Vod item)", "private void updateVod(Vod item, boolean partial)",
                "private void setText(Vod item)", "private void setText(Vod item, boolean partial)",
                "private void updateFlag(Flag activated, List<Flag> items)",
                "private void applyAudioQueueMetadata(Episode item)", "private void setDetailLyrics(String text)", "private void setPlaybackLyrics(String text)"}) {
            if (source.contains(signature)) methods.append(method(source, signature));
        }
        String flag = Files.readString(root.resolve("app/src/main/java/com/fongmi/android/tv/bean/Flag.java"));
        String controller = Files.readString(root.resolve("app/src/main/java/com/fongmi/android/tv/playback/vod/VodPlaybackController.java"));
        String fixture = FIXTURE.replace("// ACTIVITY_METHODS", methods)
                .replace("// DETAILS_METHOD", method(controller, "public static void applyPlaybackDetails(Result result, Consumer<Vod> apply)"))
                .replace("com.fongmi.android.tv.player.PlaybackTrace.NONE", "\"\"")
                .replace("// MERGE_METHOD", method(flag, "public void mergeEpisodes(List<Episode> items, boolean rev)") + method(flag, "private int indexOf(Episode episode)"));
        Path output = Files.createTempDirectory(Path.of(System.getProperty("java.io.tmpdir")), "tv-playback-details-");
        Path java = output.resolve("PlaybackDetailsHarness.java");
        Files.writeString(java, fixture);
        // The Android compile classpath omits javax.tools; the JVM test runtime supplies it.
        var compiler = Class.forName("javax.tools.ToolProvider").getMethod("getSystemJavaCompiler").invoke(null);
        assertNotNull("Run this deterministic hook test with a JDK", compiler);
        var compile = Class.forName("javax.tools.Tool").getMethod("run", java.io.InputStream.class, java.io.OutputStream.class, java.io.OutputStream.class, String[].class);
        int exitCode = (Integer) compile.invoke(compiler, null, null, null, new String[]{"-d", output.toString(), java.toString()});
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
    @Test public void partialPayloadDoesNotClearLyricsOrOtherMetadata() throws Exception {
        assertEquals("new|episode|1|old-pic|[00]old|2020  US  drama", run("partial"));
    }
    @Test public void partialYearUpdateRetainsAreaAndType() throws Exception {
        assertEquals("new|episode|1|old-pic|[00]old|2025  US  drama", run("year"));
    }
    @Test public void queueLyricsAndArtworkKeepPriorityOverDetailPayload() throws Exception {
        assertEquals("new|episode|2|queue-pic|[00]queue|2020  US  drama", run("queue"));
    }
    @Test public void resultDescriptionAndArtworkRemainAfterDetailHook() throws Exception {
        assertEquals("new|episode|2|result-pic|[00]result|2020  US  drama", run("result"));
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
        assertEquals("new|episode|1|old-pic||2020  US  drama", run("legacy"));
    }

    @Test public void ordinaryDescriptionDoesNotClearTimedLyrics() throws Exception {
        assertEquals("new|episode|1|old-pic|[00]old|2020  US  drama", run("description"));
    }
    @Test public void nullAndEmptyDetailResultsDoNotChangeMetadata() throws Exception {
        assertEquals("old|episode|1|old-pic|[00]old|2020  US  drama", run("empty"));
    }
    @Test public void addingAnotherLineKeepsCurrentLineAndEpisode() throws Exception {
        assertEquals("new|episode|1|new-pic|[00]detail|2020  US  drama", run("line"));
    }

    @Test public void unchangedIdDoesNotDeleteHistoryOrTracks() throws Exception {
        assertEquals("id|0|0|0|0|true|true", run("id-same"));
    }
    @Test public void changedIdOnlyDoesNotMigrateOrSaveHistory() throws Exception {
        assertEquals("id|0|0|0|0|true|true", run("id-change"));
    }
    @Test public void pushPlainSameIdRetainsNamespaceWithoutMigration() throws Exception {
        assertEquals("push://id|0|0|0|0|true|true", run("id-push-same"));
    }
    @Test public void pushChangedIdDoesNotMigrateOrSaveHistory() throws Exception {
        assertEquals("push://id|0|0|0|0|true|true", run("id-push-change"));
    }
    @Test public void pushPrefixedSameIdDoesNotDuplicatePrefix() throws Exception {
        assertEquals("push://id|0|0|0|0|true|true", run("id-push-prefixed"));
    }
    @Test public void legacySameIdStillUsesOriginalMigrationBehavior() throws Exception {
        assertEquals("id|1|1|1|0|false|false", run("id-legacy"));
    }

    @Test public void barePushEntryIgnoresWrappedResponseId() throws Exception {
        assertEquals("id|0|0|0|0|true|true", run("id-wrapped"));
    }
    @Test public void changedWrappedPushResponseLeavesEntryUntouched() throws Exception {
        assertEquals("id|0|0|0|0|true|true", run("id-wrapped-change"));
    }
    @Test public void changedIdStillAllowsMetadataAndFlags() throws Exception {
        assertEquals("new|episode|2|new-pic|[00]detail|2020  US  drama", run("metadata-id"));
    }
    @Test public void legacyDifferentIdStillMigratesEntry() throws Exception {
        assertEquals("new-id|1|1|1|0|false|false", run("id-legacy-change"));
    }

    private static final String FIXTURE = """
            import java.util.*;
            import java.util.function.Consumer;
            public class PlaybackDetailsHarness {
                String mDetailLyrics, mInlineLyrics, mPlaybackEpisodeKey;
                EpisodeAdapter mEpisodeAdapter = new EpisodeAdapter();
                boolean mAudioStageVisible, available = true, finishing, destroyed, prepared, current = true, queued, push;
                long playerStartTime;
                Result mPendingPlayer;
                History mHistory = new History();
                Binding mBinding = new Binding();
                Adapter mFlagAdapter = new Adapter();
                Quality mQualityAdapter = new Quality();
                Queue mVodEpisodeQueue = new Queue();
                PlayerManager manager = new PlayerManager();
                String artwork = "old-pic";
                long mInitialPlaybackPosition;
                Intent intent=new Intent(); int navigationUpdates,saves;
                Map<String,String> mAudioQueueTitles=new HashMap<>(),mAudioQueueLyrics=new HashMap<>();
                // ACTIVITY_METHODS
                public static String scenario(String name) {
                    PlaybackDetailsHarness h = new PlaybackDetailsHarness();
                    Vod old = new Vod(); old.year="2020"; old.area="US"; old.type="drama"; old.content="[00]old";
                    h.setText(old);
                    h.mBinding.name.setText("old");
                    h.mFlagAdapter.items.add(new Flag());
                    h.getFlag().episodes.add(new Episode("episode", true));
                    h.getFlag().position = 0; h.mBinding.widget.title.setText("episode"); h.mEpisodeAdapter.items=h.getFlag().episodes;
                    Vod detail = new Vod(); detail.name="new";
                    Result r = new Result(); r.list.add(detail);
                    if (!Set.of("partial", "year", "legacy", "description", "empty").contains(name)) {
                        detail.pic="new-pic"; detail.content="[00]detail";
                        Flag f = new Flag(); if(name.equals("line"))f.name="additional"; f.episodes.add(new Episode("addition", false)); detail.flags.add(f);
                    }
                    if (name.startsWith("id-")) {
                        h.intent.id = name.contains("push") ? "push://id" : "id";
                        h.mHistory.key=h.getHistoryKey();
                        detail.id=name.contains("change")?"new-id":name.contains("prefixed")?"push://id":"id";
                        if (name.contains("wrapped")) detail.id="push://"+detail.id;
                        detail.name="";detail.pic="";detail.content="";detail.flags.clear();
                        if (name.startsWith("id-legacy")) h.updateVod(detail);
                        else { h.setPlayer(r); h.setPlayer(r); }
                        if (!h.mHistory.key.equals(h.getHistoryKey())) throw new AssertionError("history key did not follow id");
                        return h.getId()+"|"+h.mHistory.replaces+"|"+h.mHistory.deletes+"|"+h.navigationUpdates+"|"+h.saves+"|"+h.mHistory.tracks+"|"+h.mHistory.persisted;
                    }
                    if (name.equals("metadata-id")) detail.id="new-id";
                    Flag original = h.getFlag(); Episode selected = h.getEpisode();
                    if (name.equals("description")) detail.content="ordinary description";
                    if (name.equals("empty")) { h.setPlayer(null); r.list.clear(); }
                    if (name.equals("year")) detail.year="2025";
                    if (name.equals("queue")) { h.queued=true; h.mInlineLyrics="[00]queue"; h.mAudioQueueLyrics.put(h.audioQueueEpisodeKey(h.getEpisode()),"[00]queue"); }
                    if (name.equals("push")) h.push=true;
                    if (name.equals("result")) { r.artwork="result-pic"; r.desc="[00]result"; }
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
                        String before=h.mBinding.name.text+"|"+(h.mPendingPlayer==r?"pending":"lost");
                        h.available=true; h.setPlayer(h.mPendingPlayer);
                        return before+"|"+h.mBinding.name.text;
                    }
                    if (name.equals("metadata-id") && (!h.getId().equals("id") || !h.mHistory.key.equals("site@@@id") || h.mHistory.replaces!=0 || h.navigationUpdates!=0 || !h.mHistory.tracks))
                        throw new AssertionError("metadata adoption changed identity");
                    if (h.getFlag()!=original || h.getEpisode()!=selected || original.episodes.get(original.position)!=selected)
                        throw new AssertionError("current line/episode/position changed");
                    if (!h.mBinding.widget.title.text.equals(name.equals("legacy")?"new":"episode"))
                        throw new AssertionError("episode title replaced by detail name");
                    if (name.equals("line") && h.mFlagAdapter.items.size()!=2) throw new AssertionError("new line missing");
                    if ((name.equals("partial") || name.equals("year")) && !"[00]old".equals(h.mBinding.content.tag))
                        throw new AssertionError("missing content replaced existing description");
                    if (name.equals("result") && !"[00]result".equals(h.mBinding.content.tag))
                        throw new AssertionError("result description lost precedence");
                    return h.mBinding.name.text+"|"+h.getEpisode().name+"|"+
                        h.getFlag().episodes.size()+"|"+h.artwork+"|"+h.mInlineLyrics+"|"+h.mBinding.year.text+"  "+h.mBinding.area.text+"  "+h.mBinding.type.text;
                }
                Object service(){return available?this:null;} PlayerManager player(){return manager;}
                boolean isFinishing(){return finishing;} boolean isDestroyed(){return destroyed;}
                void invalidateAutoDanmaku(){} void setUseParse(boolean v){} boolean isUseParse(){return false;}
                void setQualityVisible(boolean v){} boolean shouldKeepPushArtwork(){return push;}
                void setArtwork(String s){artwork=s; mHistory.pic=s;}
                void applyPlaybackArtwork(Episode e){artwork=queued?"queue-pic":mHistory.pic;}
                boolean isAudioQueueEpisode(Episode e){return queued;}
                void updateAudioStageText(){} Object buildMetadata(){return null;}
                void searchAutoDanmaku(Result r,PlayerManager p,String s){}
                void startPlayer(String k,Result r,boolean b,int t,Object m,long position){}
                void cancelKeySeek(){} String getKey(){return "site";} String getId(){return intent.id;} long resolveInitialPlaybackPosition(){return 0;} boolean isMusicLike(){return false;} void setPartAdapter(){}
                String getHistoryKey(){return "site@@@"+getId();} Site getSite(){return new Site();}
                Flag getFlag(){return mFlagAdapter.items.get(0);}
                void setEpisodeAdapter(List<Episode> items){mEpisodeAdapter.items=items;} void setMetadata(){} void syncHistory(){saves++;mHistory.persisted=true;}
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
                static class Result {
                    String artwork="",desc=""; List<Vod> list=new ArrayList<>(); List<Vod> getList(){return list;}
                    boolean shouldUseParse(){return false;} Url getUrl(){return new Url();} String getMsg(){return "";}
                    boolean hasArtwork(){return !artwork.isEmpty();} String getArtwork(){return artwork;}
                    boolean hasPosition(){return false;} long getPosition(){return 0;}
                    boolean hasDesc(){return !desc.isEmpty();} String getDesc(){return desc;}
                }
                static class VodPlaybackController {
                    // DETAILS_METHOD
                }
                static class Episode {boolean matchesName(Episode other){return name.equals(other.name);}String name; boolean selected; Episode(String n,boolean s){name=n;selected=s;}
                    String getName(){return name;} String getUrl(){return name;} boolean isSelected(){return selected;}}
                static class EpisodeAdapter {List<Episode> items=new ArrayList<>(); Episode getActivated(){return items.stream().filter(e->e.selected).findFirst().orElse(null);}}
                static class Flag {
                    String name="original"; List<Episode> episodes=new ArrayList<>(); int position;
                    List<Episode> getEpisodes(){return episodes;} int getPosition(){return position;}
                    void setPosition(int p){position=p;} boolean isPositionValid(){return position>=0&&position<episodes.size();}
                    // MERGE_METHOD
                    public boolean equals(Object o){return o instanceof Flag && name.equals(((Flag)o).name);}
                }
                static class Adapter {List<Flag> items=new ArrayList<>(); List<Flag> getItems(){return items;} void add(Flag f){items.add(f);}}
                class Queue {boolean isApplying(Result r){return prepared;}}
                class PlayerManager {boolean isCurrentVodResult(Result r){return current;} void setMetadata(Object m){}
                    boolean isIjk(){return false;} String getPlaybackTraceId(){return "";} void applyPreparedVodDanmaku(Result r){}}
                static class History {String pic="old-pic",key="site@@@id"; int replaces,deletes; boolean tracks=true,persisted=true; void replace(String s){replaces++;deletes++;tracks=false;persisted=false;key=s;} void setVodName(String s){}
                    boolean isRevSort(){return true;} void setPosition(long p){} long getPosition(){return 0;} long getOpening(){return 0;}}
                static class Intent {String id="id"; void putExtra(String k,String v){if(k.equals("id"))id=v;}}
                static class Site {String getName(){return "site";} int getTimeout(){return 0;}}
                static class TextView {Object tag; void setTag(Object value){tag=value;} String text="";void setText(String s){text=s;}void setVisibility(int v){}}
                static class Swipe {void setRefreshing(boolean b){}}
                static class Binding {TextView name=new TextView(),site=new TextView(),director=new TextView(),actor=new TextView(),
                    content=new TextView(),remark=new TextView(),year=new TextView(),area=new TextView(),type=new TextView(); Widget widget=new Widget(); Control control=new Control(); Swipe swipeLayout=new Swipe();}
                static class Widget {TextView title=new TextView();} static class Control {TextView title=new TextView(),parse=new TextView();}
                static class Quality {void addAll(Result r){}int getPosition(){return 0;}}
                static class Url {boolean isMulti(){return false;}void set(int p){}}
                static class View {static int GONE=8,VISIBLE=0;}
                static class TextUtils {static boolean isEmpty(String s){return s==null||s.isEmpty();} static boolean equals(String a,String b){return Objects.equals(a,b);}}
                static class Util {static String substring(String s,int n){return s.length()<n?"":s.substring(0,s.length()-n);}}
                static class R {static class string {static int detail_site,detail_director,detail_actor,detail_year,detail_area,detail_type,detail_title;}}
                static class SpiderDebug {static void log(String a,String b,Object... values){}}
                static class NextEpisodePreload {static void discardReady(){}}
                static class PlaybackEventCollector {static PlaybackEventCollector get(){return new PlaybackEventCollector();}void updateHistory(History h){}}
            }
            """;
}
