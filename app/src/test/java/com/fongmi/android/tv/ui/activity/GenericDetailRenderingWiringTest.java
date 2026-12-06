package com.fongmi.android.tv.ui.activity;

import org.junit.Test;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.Assert.*;

/** Source-level regressions for Android entry points; these do not claim to render a device UI. */
public class GenericDetailRenderingWiringTest {
    @Test public void ordinarySiteExclusionDoesNotSelectTheSkin() throws Exception {
        for (String flavor : new String[]{"mobile", "leanback"}) {
            String source = read(flavor, "activity/VideoActivity");
            String route = block(source, "private static boolean canOpenLegacyTmdbDetail");
            assertTrue(route.contains("if (SiteApi.PUSH.equals(key)) return TmdbSitePolicy.isEnabled(key, id);"));
            assertTrue(route.contains("!AudioUtil.isAudioSiteEnabled(key) && !isShortDramaSiteEnabled(key);"));
            if (flavor.equals("leanback")) assertTrue(route.contains("cast || TextUtils.isEmpty(key)"));
            assertFalse(block(source, "private boolean isTmdbSourceEnabled()").contains("return TmdbSitePolicy.isEnabled"));
        }
    }

    @Test public void absentPayloadNeverEntersAnOfflineNetworkLoad() throws Exception {
        for (String flavor : new String[]{"mobile", "leanback"}) {
            String source = read(flavor, "activity/VideoActivity");
            String load = block(source, "private void setDetail(Vod item)");
            assertTrue(load.contains("runtimeHasSourceBundle = sourceState == TmdbSourceState.RENDERABLE && sourceBundle != null;"));
            assertTrue(block(source, "private boolean shouldLoadTmdbDetail()").contains("runtimeHasSourceBundle || !runtimeSourceOnly && mTmdbUIAdapter.isReady()"));
            assertTrue(load.contains("} else if (decision.networkAllowed()) {"));
            assertTrue(load.contains("if (sourceState == TmdbSourceState.RENDERABLE && sourceBundle != null) {"));
            assertTrue(load.contains("if (shouldLoadTmdbDetail()) {"));
        }
    }

    @Test public void genericNativeFieldsAreNotSuppressedWithoutAMetadataLoad() throws Exception {
        String mobile = read("mobile", "activity/VideoActivity");
        assertTrue(block(mobile, "private boolean hasTmdbDetailAdapter()").contains("shouldLoadTmdbDetail()"));
        String tv = read("leanback", "activity/VideoActivity");
        assertTrue(block(tv, "private boolean shouldUseTmdbLayout()").contains("shouldLoadTmdbDetail()"));
        assertTrue(block(tv, "private void setText(Vod item)").contains("else if (!shouldLoadTmdbDetail()) updateOverviewPreview();"));
        for (String source : new String[]{mobile, tv}) {
            assertTrue(block(source, "private boolean shouldShowAutoTmdbMatchDialog(Vod item)").contains("if (runtimeSourceOnly) return false;"));
            assertTrue(block(source, "private void loadNativePersonalRecommendations(Vod item)").contains("runtimeSourceOnly"));
        }
        assertTrue(block(tv, "private void applyTmdbDetailFields()").contains("setTmdbRematchVisible(!runtimeSourceOnly);"));
    }

    @Test public void adapterAndPrefetchRespectEffectiveSitePermission() throws Exception {
        String adapter = read("main", "helper/TmdbUIAdapter");
        assertTrue(block(adapter, "public boolean isReady()").contains("TmdbSitePolicy.isEnabled"));
        assertTrue(block(adapter, "public void loadSource(").contains("sourceOnly |= !TmdbSitePolicy.isEnabled(tmdbConfig, cacheSiteKey(sourceVod), cacheVodId(sourceVod));"));
        for (String flavor : new String[]{"mobile", "leanback"}) {
            assertTrue(block(read(flavor, "activity/VideoActivity"), "private void prefetchDirectTmdbDetail()").contains("isRuntimeDirectMode()"));
        }
        String prefetch = block(read("main", "activity/TmdbDetailActivity"), "private void startTmdbDetailPrefetch(");
        assertTrue(prefetch.contains("Setting.isTmdbMode(getDetailMode())"));
        assertTrue(prefetch.contains("TmdbConfig.effectiveCurrent()"));
        assertTrue(prefetch.contains("isTmdbAllowedForCurrentSite()"));
    }

    @Test public void standaloneGenericFieldsDoNotRequireSyntheticIdentity() throws Exception {
        String source = read("main", "activity/TmdbDetailActivity");
        assertTrue(block(source, "private String firstGenre()").contains("vod.getTypeName()"));
        assertTrue(block(source, "private String firstCountry()").contains("vod.getArea()"));
        assertFalse(block(source, "private void bindMeta()").contains("vod.getActor()"));
        assertFalse(block(source, "private void bindMeta()").contains("vod.getDirector()"));
        assertTrue(block(source, "private String releaseDate()").contains("vod.getYear()"));
        assertTrue(block(source, "private String displayOverview()").contains("vod.getContent()"));
        assertTrue(block(source, "private String tmdbPosterUrl()").contains("vod.getPic()"));
        assertTrue(block(source, "private void bindHeader()").contains("binding.title.setText(displayTitle())"));
        assertTrue(block(source, "private String displayTitle()").contains("vod.getName()"));
        assertFalse(block(source, "private void bindTmdbSection()").contains("binding.tmdbSection.setVisibility(View.GONE);"));
        for (String method : new String[]{"private void bindMeta()", "private String firstGenre()", "private String firstCountry()", "private String displayOverview()"}) {
            String body = block(source, method);
            assertFalse(body.contains("new TmdbItem"));
            assertFalse(body.contains("setTmdb("));
            assertFalse(body.contains("vod.set"));
        }
    }

    @Test public void offlineEpisodeDetailDoesNotTriggerLazyTmdbEpisodeFetch() throws Exception {
        for (String flavor : new String[]{"mobile", "leanback"}) {
            String source = read(flavor, "activity/VideoActivity");
            String longClick = block(source, "private " + (flavor.equals("mobile") ? "boolean" : "void") + " onEpisodeLongClick(Episode item)");
            assertTrue(longClick.contains("showEpisodeDetailDialog(item)"));
            String showHelper = block(source, "private void showEpisodeDetailDialog(Episode item)");
            assertTrue(showHelper.contains("runtimeSourceOnly"));
            assertTrue(showHelper.contains("Collections.emptyList()"));
            assertTrue(showHelper.contains("EpisodeDetailDialog.show(this, item, getSite(),"));
        }
        String detail = read("main", "activity/TmdbDetailActivity");
        String showTmdb = block(detail, "private void showTmdbEpisodeDetail(Episode episode, int episodeNumber, TmdbEpisode boundTmdbEpisode, RecyclerView returnRecycler)");
        int canMatchBranch = showTmdb.indexOf("!canMatchTmdb()");
        int blockEnd = showTmdb.indexOf("return;", canMatchBranch);
        String offlineBranch = showTmdb.substring(canMatchBranch, blockEnd);
        assertTrue(offlineBranch.contains("Collections.emptyList(), Collections.emptyList(), dismissListener")
                || offlineBranch.contains("List.of(), List.of(), dismissListener"));
    }

    private static String read(String flavor, String path) throws Exception {
        Path root = Files.exists(Path.of("app", "src")) ? Path.of("app") : Path.of(".");
        return Files.readString(root.resolve("src/" + flavor + "/java/com/fongmi/android/tv/ui/" + path + ".java"));
    }
    private static String block(String source, String marker) {
        int start = source.indexOf(marker);
        assertTrue("missing " + marker, start >= 0);
        int open = source.indexOf('{', start), depth = 1, end = open + 1;
        for (; depth > 0 && end < source.length(); end++) {
            if (source.charAt(end) == '{') depth++;
            if (source.charAt(end) == '}') depth--;
        }
        return source.substring(start, end);
    }
}
