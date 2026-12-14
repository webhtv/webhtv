package com.fongmi.android.tv.ui.fragment;

import static com.fongmi.android.tv.ui.activity.VodExplicitEpisodeLeanbackTest.compile;
import static com.fongmi.android.tv.ui.activity.VodExplicitEpisodeLeanbackTest.methods;
import static com.fongmi.android.tv.ui.activity.VodExplicitEpisodeLeanbackTest.source;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.fongmi.android.tv.ui.activity.VodExplicitEpisodeLeanbackTest.CompiledHarness;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import java.lang.reflect.Method;

public class VodDirectoryHomeRefreshLeanbackTest {
    private static CompiledHarness harness;
    private static Method scenario;

    @BeforeClass public static void setup() throws Exception {
        String cache = source("leanback/bean/Cache");
        String vod = source("leanback/ui/activity/VodActivity");
        String folder = source("leanback/ui/fragment/FolderFragment");
        harness = compile("DirectoryHarness", FIXTURE
                .replace("// CACHE", "static " + cache.substring(cache.indexOf("public class Cache")))
                .replace("// FILTER", methods(source("leanback/ui/fragment/TypeFragment"), "private List<Filter> getFilter()"))
                .replace("// OPEN", methods(folder, "public void openFolder(").lines()
                        .filter(line -> line.contains("TypeFragment.newInstance")).findFirst().orElseThrow())
                .replace("// START", methods(vod, "public static void startHome(", "public static void start(Activity activity, Result result)",
                        "public static void start(Activity activity, String key, Result result)",
                        "public static void start(Activity activity, String key, Result result, int position)",
                        "private static void start(Activity activity, String key, Result result, int position, boolean home)",
                        "public static void start(Activity activity, String key, Result result, int position, int historyResumeCid, String historyResumeKey, int historyResumeTargetCid)",
                        "private static void start(Activity activity, String key, Result result, int position, boolean home, int historyResumeCid, String historyResumeKey, int historyResumeTargetCid)"))
                .replace("// HOME", methods(source("leanback/ui/activity/HomeActivity"), "public void onHomeContent("))
                .replace("// LOADED", methods(vod, "public void onHomeContentLoaded("))
                .replace("// EVENT", methods(source("main/event/RefreshEvent"), "public record HomeContent(", "public record HomeContentLoaded(")));
        scenario = harness.scenario();
    }

    @AfterClass public static void tearDown() throws Exception {
        if (harness != null) harness.close();
    }

    @Test public void onlyUncachedFoldersInheritParentFiltersAndCopiesAreIsolated() throws Exception {
        assertEquals("false:true:0:parent", scenario.invoke(null, "filters"));
        assertFalse(methods(source("leanback/ui/fragment/FolderFragment"), "public void toggleFilter(").contains("popBackStack"));
    }

    @Test public void homeAndExplicitSiteLaunchersRouteRefreshDifferently() throws Exception {
        assertEquals("true:true:false:false:false:7:resume:9", scenario.invoke(null, "launch"));
        assertEquals("1:1:1:1:false:false", scenario.invoke(null, "refresh"));
    }

    @Test public void refreshReplacesPagesAndRecommendations() throws Exception {
        String vod = source("leanback/ui/activity/VodActivity");
        assertTrue(vod.contains("PageAdapter extends CategoryPagerAdapter"));
        String apply = methods(vod, "private void applyHomeContent(");
        assertTrue(apply.contains("clearPages(mBinding.pager)"));
        assertTrue(apply.indexOf("clearPages(") < apply.indexOf("setPager()"));
        assertTrue(apply.contains("Cache.clear().put(result)"));
        String observe = methods(source("leanback/ui/activity/HomeActivity"), "private void setViewModel()");
        assertTrue(observe.contains("clearRecommendRows()"));
        assertTrue(observe.indexOf("clearRecommendRows()") < observe.indexOf("addVideo(result)"));
    }

    private static final String FIXTURE = """
            import java.util.*;
            public class DirectoryHarness {
                record Class(String getTypeId, List<Filter> getFilters) {
                    Object getStyle() { return null; } boolean isFolder() { return true; }
                }
                static class Filter { Filter copy() { return new Filter(); } }
                record Result(List<Class> getTypes) {}
                // CACHE
                final Class mType = new Class("root", List.of(new Filter()));
                String child = "child"; String getTypeId() { return child; }
                DirectoryHarness getParent() { return this; } Class getType() { return mType; }
                // FILTER
                record TypeFragment(Map<String,String> map) {
                    static TypeFragment newInstance(String key, String id, Object style, HashMap<String,String> map, boolean folder) { return new TypeFragment(map); }
                    static TypeFragment newInstance(String key, String id, Object style, HashMap<String,String> map, boolean folder, int historyResumeCid, String historyResumeKey, int historyResumeTargetCid) { return new TypeFragment(map); }
                }
                int getHistoryResumeCid() { return 7; } String getHistoryResumeKey() { return "resume"; } int getHistoryResumeTargetCid() { return 9; }
                void open(String typeId, HashMap<String,String> extend) {
                    // OPEN
                    next.map.put("key", "child");
                }
                static class Activity { Intent intent; void startActivity(Intent next) { intent=next; } }
                static class Intent extends HashMap<String,Object> {
                    Intent(Activity a, java.lang.Class<?> type) {} void putExtra(String k, Object v) { put(k,v); }
                    boolean getBooleanExtra(String k, boolean fallback) { return (boolean)getOrDefault(k,fallback); }
                }
                static class VodActivity {}
                static class VodConfig { static DirectoryHarness get() { return new DirectoryHarness(); } }
                record Site(String getKey) {} Site getHome() { return new Site("site"); }
                // START
                static class RefreshEvent { // EVENT
                }
                int refresh, loads, fallbacks, applied; boolean loadingHomeCategory;
                final List<Object> mAdapter = new ArrayList<>();
                DirectoryHarness mViewModel = this, mWeb; Activity activity = new Activity();
                boolean isVisible() { return true; } boolean load(Site s, boolean force) { if (force) loads++; return false; }
                void getVideo(boolean force) { if (force) fallbacks++; } void refreshHomeContent(Site site) { refresh++; }
                String getKey() { return (String) getIntent().get("key"); } Intent getIntent() { return activity.intent; }
                void applyHomeContent(Result result) { applied++; }
                // HOME
                // LOADED
                public static String scenario(String name) { return new DirectoryHarness().run(name); }
                String run(String name) {
                    Result result = new Result(List.of(mType, new Class("local", List.of())));
                    if (name.equals("filters")) {
                        start(activity,"site",result);
                        Cache.clear().put(result);
                        boolean absent = Cache.contains(child);
                        boolean copied = getFilter().get(0) != mType.getFilters.get(0);
                        child = "local"; HashMap<String,String> map = new HashMap<>(); map.put("key","parent"); open(child,map);
                        return absent + ":" + copied + ":" + getFilter().size() + ":" + map.get("key");
                    }
                    if (name.equals("launch")) {
                        start(activity,result); String flags = getIntent().get("home") + ":";
                        startHome(activity,"site",result,1); flags += getIntent().get("home") + ":";
                        start(activity,"site",result); flags += getIntent().get("home") + ":";
                        start(activity,"site",result,1); flags += getIntent().get("home") + ":";
                        start(activity,"site",result,1,7,"resume",9);
                        return flags + getIntent().get("home") + ":" + getIntent().get("historyResumeCid") + ":" + getIntent().get("historyResumeKey") + ":" + getIntent().get("historyResumeTargetCid");
                    }
                    loadingHomeCategory = true; mAdapter.add("progress");
                    onHomeContent(new RefreshEvent.HomeContent("other")); onHomeContent(new RefreshEvent.HomeContent("site"));
                    boolean stillLoading = loadingHomeCategory; boolean stillProgress = mAdapter.contains("progress");
                    mWeb=this; onHomeContent(new RefreshEvent.HomeContent(""));
                    var event = new RefreshEvent.HomeContentLoaded("site",result);
                    start(activity,"site",result); onHomeContentLoaded(event);
                    startHome(activity,"site",result,1); onHomeContentLoaded(new RefreshEvent.HomeContentLoaded("other",result));
                    onHomeContentLoaded(event); return refresh + ":" + loads + ":" + fallbacks + ":" + applied + ":" + stillLoading + ":" + stillProgress;
                }
            }
            """;
}
