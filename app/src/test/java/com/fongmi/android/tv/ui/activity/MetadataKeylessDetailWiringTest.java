package com.fongmi.android.tv.ui.activity;

import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.*;

/** Source wiring only; device rendering is verified separately. */
public class MetadataKeylessDetailWiringTest {
    @Test public void loadingCopyIsSourceNeutralInEveryExistingTranslation() throws Exception {
        String[] locales = {"values", "values-zh-rCN", "values-zh-rTW"};
        String[] copy = {"Loading details...", "正在加载详情...", "正在載入詳情..."};
        for (int i = 0; i < locales.length; i++) {
            assertTrue(locales[i], source("main/res/" + locales[i] + "/strings.xml").contains(
                    "<string name=\"detail_tmdb_loading_detail\">" + copy[i] + "</string>"));
        }
        assertTrue(source("main/res/layout/activity_tmdb_detail.xml")
                .contains("@string/detail_tmdb_loading_detail"));
    }

    @Test public void mergedContentSuppressesStatusBeforeAnyProviderRequirement() throws Exception {
        String section = block(activity(), "private void updateTmdbSectionVisibility()");
        assertTrue(section.contains("boolean tmdbSectionData = hasMetadataComments || tmdbSectionHasMedia"));
        assertTrue(section.contains("binding.tmdbSection.setVisibility(tmdbSectionData || canMatchTmdb()"));
        assertTrue(section.contains("if (isTmdbSourceOnly() || tmdbSectionData) {\n            binding.tmdbStatus.setVisibility(View.GONE);"));
        assertFalse(section.contains("tmdbConfig.isReady()"));
        assertFalse(section.contains("R.string.detail_tmdb_need_key"));
        assertFalse(section.contains("R.string.detail_tmdb_site_disabled"));
    }

    @Test public void emptyGenericDetailsDoNotDemandTmdbOrClaimOngoingLoading() throws Exception {
        String section = block(activity(), "private void updateTmdbSectionVisibility()");
        assertTrue(section.contains("} else {\n            binding.tmdbStatus.setVisibility(View.VISIBLE);\n            binding.tmdbStatus.setText(R.string.detail_metadata_empty);"));
        assertFalse(section.contains("R.string.detail_tmdb_empty"));
        assertFalse(section.contains("R.string.detail_tmdb_loading_detail"));
        String[] locales = {"values", "values-zh-rCN", "values-zh-rTW"};
        String[] copy = {"No additional details", "暂无补充详情", "暫無補充詳情"};
        for (int i = 0; i < locales.length; i++) {
            assertTrue(locales[i], source("main/res/" + locales[i] + "/strings.xml").contains(
                    "<string name=\"detail_metadata_empty\">" + copy[i] + "</string>"));
        }
    }

    @Test public void genericPhotosPeopleAndCommentsRemainBound() throws Exception {
        String section = block(activity(), "private void bindTmdbSection()");
        for (String wiring : new String[]{"metadataContent.mergePhotos(tmdbEpisodePhotos)",
                "metadataContent.mergeCast(castItems)", "metadataContent.mergeCrew(creatorItems)",
                "episodePhotoAdapter.setItems(displayedMetadataPhotos)", "castAdapter.setItems(displayedCast)",
                "creatorAdapter.setItems(displayedCreators)", "bindMetadataComments()"}) {
            assertTrue(wiring, section.contains(wiring));
        }
        String comments = block(activity(), "private void bindMetadataComments()");
        assertTrue(comments.contains("metadataSession.isBound() && !shouldSkipGenericMetadata()"));
        assertTrue(comments.contains("binding.metadataCommentsSection.bind("));
        assertFalse(comments.contains("tmdbConfig"));
        assertFalse(comments.contains("canMatchTmdb()"));
    }

    @Test public void manualTmdbMatchRetainsCredentialAndSiteGuards() throws Exception {
        String action = block(activity(), "private void showManualTmdbMatchDialog()");
        assertTrue(action.contains("if (!isTmdbNetworkAllowed()) return;"));
        assertTrue(action.contains("if (!tmdbConfig.isReady()) {\n            Notify.show(getString(R.string.detail_tmdb_need_key));\n            return;"));
        assertTrue(action.contains("if (!isTmdbAllowedForCurrentSite()) {\n            Notify.show(R.string.detail_tmdb_site_disabled);\n            return;"));
        assertTrue(action.indexOf("!tmdbConfig.isReady()") < action.indexOf("detailTasks.submit"));
        assertTrue(action.indexOf("!isTmdbAllowedForCurrentSite()") < action.indexOf("detailTasks.submit"));
        assertTrue(block(activity(), "private boolean canMatchTmdb()").contains(
                "return isTmdbNetworkAllowed() && tmdbConfig != null && tmdbConfig.isReady() && isTmdbAllowedForCurrentSite();"));
    }

    @Test public void personActionUsesGenericProviderBeforeGuardedTmdbFallback() throws Exception {
        String action = block(activity(), "private void loadPersonDetail(TmdbPerson person)");
        assertTrue(action.contains("if (metadataSession != null && metadataSession.showPerson(person)) return;"));
        assertTrue(action.contains("if (!canMatchTmdb()) {\n            Notify.show(getString(R.string.detail_tmdb_need_key));\n            return;"));
        assertTrue(action.indexOf("metadataSession.showPerson(person)") < action.indexOf("!canMatchTmdb()"));
        assertTrue(action.indexOf("!canMatchTmdb()") < action.indexOf("TmdbPersonActivity.start"));
    }

    private static String activity() throws Exception {
        return source("main/java/com/fongmi/android/tv/ui/activity/TmdbDetailActivity.java");
    }

    private static String source(String path) throws Exception {
        Path root = Files.isDirectory(Path.of("app/src")) ? Path.of("app/src") : Path.of("src");
        return Files.readString(root.resolve(path));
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
