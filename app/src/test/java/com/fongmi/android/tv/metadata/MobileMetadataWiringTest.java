package com.fongmi.android.tv.metadata;

import org.junit.Test;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.Assert.*;

/** Source-level regressions for the mobile metadata presentation bridge. */
public class MobileMetadataWiringTest {
    private static final String VIDEO = "app/src/mobile/java/com/fongmi/android/tv/ui/activity/VideoActivity.java";

    @Test public void nativeDetailCapturesRawDataAndOffersMetadataMatchWithoutChangingPlayback() throws Exception {
        String source = Files.readString(Files.exists(Path.of(VIDEO)) ? Path.of(VIDEO) : Path.of("../" + VIDEO));
        String detail = block(source, "private void setDetail(Vod item)");
        assertTrue(detail.contains("bindMetadata(item)"));
        assertTrue(detail.indexOf("bindMetadata(item)") < detail.indexOf("item.checkPic(getPic())"));
        assertTrue(source.contains("new com.google.android.material.textview.MaterialTextView(this)"));
        assertTrue(source.contains("R.string.metadata_match_action"));
        assertTrue(source.contains("mBinding.actionRow.addView(mMetadataMatchButton"));
        assertTrue(source.contains("mMetadataMatchButton.setFocusable(false)"));
        assertTrue(source.contains("mMetadataMatchButton.setOnClickListener(view -> showMetadataMatch())"));
        assertTrue(source.contains("mMetadataSession.showMatchDialog("));
        assertFalse(block(source, "private void applyMetadataOverlay(DetailMetadata metadata)").contains("mVod.set"));
        assertFalse(block(source, "private void applyMetadataOverlay(DetailMetadata metadata)").contains("bindPage("));
        assertFalse(block(source, "private void applyMetadataOverlay(DetailMetadata metadata)").contains("setDetail("));
    }

    @Test public void existingHeaderRematchOpensUnifiedMatcherAndRetainsNativeCorrection() throws Exception {
        String source = Files.readString(Files.exists(Path.of(VIDEO)) ? Path.of(VIDEO) : Path.of("../" + VIDEO));
        String header = block(source, "public void onRematch()");
        assertTrue(header.contains("showMetadataMatch()"));
        String match = block(source, "private void showMetadataMatch()");
        assertTrue(match.contains("mMetadataSession.showMatchDialog("));
        assertTrue(match.contains("this::applyMetadataTmdbMatch"));
        assertFalse(source.contains("showMetadataRematchChoices"));
        assertTrue(block(source, "private void showManualTmdbMatchDialog()").contains("if (runtimeSourceOnly) return;"));
        assertTrue(block(source, "public void onRematchLongClick()").contains("showManualTmdbSeasonDialog()"));
    }

    @Test public void metadataOverlayUsesHeaderDisplayFieldsAndSessionLifecycle() throws Exception {
        String source = Files.readString(Files.exists(Path.of(VIDEO)) ? Path.of(VIDEO) : Path.of("../" + VIDEO));
        String overlay = block(source, "private void applyMetadataOverlay(DetailMetadata metadata)");
        assertTrue(overlay.contains("R.id.tmdbTitle"));
        assertTrue(overlay.contains("R.id.tmdbOverview"));
        assertTrue(overlay.contains("R.id.tmdbGenres"));
        assertTrue(overlay.contains("R.id.tmdbRating"));
        assertTrue(overlay.contains("mBinding.name"));
        assertTrue(overlay.contains("mBinding.other"));
        assertTrue(overlay.contains("mBinding.actor"));
        assertTrue(overlay.contains("mBinding.director"));
        assertTrue(overlay.contains("mBinding.content"));
        assertTrue(block(source, "protected void onNewIntent(Intent intent)").contains("resetMetadata()"));
        assertTrue(block(source, "protected void onDestroy()").contains("mMetadataSession.close()"));
    }

    @Test public void legacyRefreshRestoresOverlayBeforeReplacingDisplayedValues() throws Exception {
        String source = Files.readString(Files.exists(Path.of(VIDEO)) ? Path.of(VIDEO) : Path.of("../" + VIDEO));
        String update = block(source, "private void updateVod(Vod item)");
        assertTrue(update.indexOf("restoreMetadataViews()") >= 0);
        assertTrue(update.indexOf("restoreMetadataViews()") < update.indexOf("mBinding.name.setText"));
        assertTrue(block(source, "private void applyMetadataOverlay(DetailMetadata metadata)").contains("if (metadata == null || !metadataEligible()) return;"));
        assertTrue(block(source, "private void resetMetadata()").contains("restoreMetadataViews()"));
        assertTrue(block(source, "private void getDetail(Vod item)").contains("resetMetadata()"));
        assertTrue(block(source, "private void applySourceOnlyActionVisibility()").contains("available || !runtimeSourceOnly"));
        String render = block(source, "private void applyMetadataOverlay(DetailMetadata metadata)");
        for (String forbidden : new String[]{"setArtwork(", "setMetadata(", "getFlag(", "mHistory", "requestFocus(", "setTmdb("}) assertFalse(forbidden, render.contains(forbidden));
    }

    @Test public void tabletTopSummaryUsesOverlayWithoutRevealingNativeBody() throws Exception {
        String source = Files.readString(Files.exists(Path.of(VIDEO)) ? Path.of(VIDEO) : Path.of("../" + VIDEO));
        String overlay = block(source, "private void applyMetadataOverlay(DetailMetadata metadata)");
        String tablet = block(overlay, "else if (shouldUseTmdbTabletWideLayout())");
        assertTrue(tablet.contains("overlayMetadataText(mBinding.name, display.title())"));
        assertTrue(tablet.contains("overlayMetadataText(mBinding.other, other.toString().trim())"));
        for (String hidden : new String[]{"mBinding.actor", "mBinding.director", "mBinding.content", "mBinding.remark", "mBinding.site"}) assertFalse(hidden, tablet.contains(hidden));
        String summary = block(source, "private void bindTmdbTabletTopSummary(Vod item)");
        assertTrue(summary.indexOf("restoreMetadataViews()") >= 0);
        assertTrue(summary.indexOf("restoreMetadataViews()") < summary.indexOf("setNativeDetailInfoVisible(false)"));
        assertTrue(summary.lastIndexOf("applyMetadataOverlay(mMetadataOverlay)") > summary.indexOf("setOther(mBinding.other, item)"));
        assertTrue(overlay.indexOf("restoreMetadataViews()") < overlay.indexOf("if (metadata == null"));
        assertTrue(block(source, "private void resetMetadata()").contains("restoreMetadataViews()"));
    }

    @Test public void allRatingsKeepSourcePrecisionScaleAndLegacyRefreshIsolation() throws Exception {
        String source = Files.readString(Files.exists(Path.of(VIDEO)) ? Path.of(VIDEO) : Path.of("../" + VIDEO));
        String overlay = block(source, "private void applyMetadataOverlay(DetailMetadata metadata)");
        assertFalse("Must not collapse aggregate to first score", overlay.contains("display.rating()"));
        String ratings = block(source, "private String metadataRatingText(DetailMetadata metadata)");
        assertTrue(ratings.contains("metadata.ratings()"));
        assertTrue(ratings.contains("rating.value()"));
        assertTrue(ratings.contains("rating.scale()"));
        assertTrue(ratings.contains("toPlainString()"));
        assertFalse(ratings.contains("%.1f"));
        assertFalse(ratings.contains("/10"));
        for (String label : new String[]{"tmdb", "douban", "bangumi"})
            assertTrue(source.contains("R.string.metadata_match_source_" + label));
        assertTrue(overlay.contains("suppressMetadataRatingChips(root, display)"));
        String suppress = block(source, "private void suppressMetadataRatingChips(View root, DetailMetadata metadata)");
        assertTrue(suppress.contains("R.id.tmdbRatingsContainer"));
        assertTrue(suppress.contains("R.id.tmdbOmdbRatings"));
        assertTrue(suppress.contains("onChildViewAdded"));
        assertTrue(suppress.contains("setOnHierarchyChangeListener(null)"));
        String hide = block(source, "private void suppressMetadataRatingChip(View child, DetailMetadata metadata)");
        assertTrue(hide.contains("metadata.ratings()"));
        assertTrue(hide.contains("matchesMetadataRatingSource"));
        assertTrue(hide.contains("mMetadataRestore.add"));
        for (String forbidden : new String[]{"bindPage(", "setDetail(", "loadDouban", "updateTmdb(", "Setting.put", "mVod.set", "mHistory", "requestFocus("}) {
            assertFalse(forbidden, (ratings + suppress + hide).contains(forbidden));
        }
    }

    @Test public void fusionUsesVisibleSubtitleAndEpisodeRefreshReappliesOverlay() throws Exception {
        String source = Files.readString(Files.exists(Path.of(VIDEO)) ? Path.of(VIDEO) : Path.of("../" + VIDEO));
        String overlay = block(source, "private void applyMetadataOverlay(DetailMetadata metadata)");
        assertTrue(overlay.contains("R.id.tmdbFusionInfoCard"));
        assertTrue(overlay.contains("R.id.tmdbFusionSubtitle"));
        assertTrue(overlay.contains("metadataFusionSubtitle"));
        String subtitle = block(source, "private String metadataFusionSubtitle(");
        assertTrue(subtitle.contains("DetailMetadata.RatingSource.TMDB"));
        assertTrue(subtitle.contains("metadata.ratings()"));
        String refresh = block(source, "private void refreshTmdbEpisodeTitles()");
        assertTrue(refresh.indexOf("restoreMetadataViews()") >= 0);
        assertTrue(refresh.indexOf("restoreMetadataViews()") < refresh.indexOf("refreshEpisodeMetadata()"));
        assertTrue(refresh.indexOf("applyMetadataOverlay(mMetadataOverlay)") > refresh.indexOf("refreshEpisodeMetadata()"));
    }

    @Test public void multilineRatingsRestoreCapturedHorizontalScrollingWithOldApiLayoutInvariant() throws Exception {
        String source = Files.readString(Files.exists(Path.of(VIDEO)) ? Path.of(VIDEO) : Path.of("../" + VIDEO));
        String lines = block(source, "private void allowMetadataRatingLines(TextView view)");
        assertTrue(lines.contains("Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q"));
        assertTrue(lines.contains("view.isHorizontallyScrollable()"));
        assertTrue(lines.contains("view.setHorizontallyScrolling(horizontalScrolling)"));
        assertFalse(lines.contains("view.setHorizontallyScrolling(true)"));
        assertTrue(lines.contains("if (view != mBinding.other) return;"));
        assertFalse(source.contains("mBinding.other.setHorizontallyScrolling("));
        assertFalse(source.contains("mBinding.other.setSingleLine("));
        Path root = Files.exists(Path.of(VIDEO)) ? Path.of("app/src/mobile/res") : Path.of("src/mobile/res");
        for (String layout : new String[]{"layout", "layout-land", "layout-sw600dp", "layout-sw600dp-land"}) {
            String xml = Files.readString(root.resolve(layout).resolve("activity_video.xml"));
            int start = xml.indexOf("@+id/other");
            assertTrue(start >= 0);
            String other = xml.substring(start, xml.indexOf("/>", start));
            assertTrue(layout, other.contains("android:singleLine=" + (char) 34 + "true" + (char) 34));
        }
    }


    @Test public void inlineContentCallbackIsRegisteredBeforeBindingAndCannotMutatePlayback() throws Exception {
        String source = source(VIDEO);
        int session = source.indexOf("mMetadataSession = new DetailMetadataSession");
        int callback = source.indexOf("mMetadataSession.setContentRenderer(this::applyMetadataContent)");
        assertTrue(session >= 0 && callback > session);
        assertEquals("", source.substring(source.indexOf(';', session) + 1, callback).trim());
        String render = block(source, "private void applyMetadataContent(MetadataDetailContent content)");
        assertTrue(render.contains("isMetadataSessionBound() && content != null ? content : MetadataDetailContent.EMPTY"));
        assertTrue(render.contains("refreshMetadataContent()"));
        String refresh = block(source, "private void refreshMetadataContent()");
        for (String forbidden : new String[]{"mVod.set", "mHistory", "mEpisode", "mFlag", "setArtwork(", "setMetadata(", "setTmdb(", "requestFocus(", "bindPage("}) {
            assertFalse(forbidden, render.contains(forbidden));
            assertFalse(forbidden, refresh.contains(forbidden));
        }
        assertTrue(refresh.contains("mTmdbHeaderView.setMetadataContent(mMetadataContent)"));
        assertTrue(refresh.contains("inflateContentOnly(mBinding.contentLayout)"));
        assertTrue(refresh.contains("mMetadataContentHeader.setMetadataContent(mMetadataContent)"));
        assertTrue(refresh.contains("mMetadataSession.showPerson(person)"));
        assertTrue(source.indexOf("mMetadataSession.setCommentsRenderer(this::applyMetadataComments)") > callback);
        assertTrue(refresh.contains("mMetadataCommentsState.available()"));
        String comments = block(source, "private void applyMetadataComments(MetadataCommentsState state)");
        assertTrue(comments.contains("isMetadataSessionBound()"));
        assertTrue(comments.contains("bindMetadataComments(mTmdbHeaderView)"));
        assertTrue(comments.contains("bindMetadataComments(mMetadataContentHeader)"));
        String bindComments = block(source, "private void bindMetadataComments(");
        assertTrue(bindComments.contains("mMetadataSession::selectComments"));
        assertTrue(bindComments.contains("mMetadataSession::requestComments"));
        assertTrue(bindComments.contains("this::showMetadataMatch"));
        assertFalse(bindComments.contains("showCommentsDialog"));
        for (String name : new String[]{"MetadataGallery", "metadataPeople", "initMetadataCommentsAction", "initMetadataHeaderCommentsAction", "mMetadataPhotos"}) {
            assertFalse(name, source.contains(name));
        }
        assertTrue(block(source, "private void resetMetadata()").contains("clearMetadataContent()"));
        assertTrue(block(source, "protected void onNewIntent(Intent intent)").contains("clearMetadataContent()"));
        assertTrue(block(source, "protected void onDestroy()").contains("mMetadataContentHeader.onDestroy()"));
        assertTrue(block(source, "private void clearMetadataContent()").contains("applyMetadataContent(MetadataDetailContent.EMPTY)"));
    }

    @Test public void originalHeaderMergesFromNativeSnapshotsAndViewerUsesDisplayedList() throws Exception {
        String header = source("app/src/main/java/com/fongmi/android/tv/ui/custom/TmdbHeaderView.java");
        String render = block(header, "private void renderMetadataContent()");
        assertTrue(render.contains("metadataContent.mergeCast(nativeCast)"));
        assertTrue(render.contains("metadataContent.mergeCrew(nativeCrew)"));
        assertTrue(render.contains("metadataContent.mergePhotos(nativePhotos)"));
        assertTrue(render.contains("castAdapter.setItems(cast)"));
        assertTrue(render.contains("crewAdapter.setItems(crew)"));
        assertTrue(render.contains("photoAdapter.setItems(photos)"));
        assertFalse(render.contains("boundAdapter.get"));
        String bind = block(header, "public void bind(TmdbUIAdapter adapter)");
        for (String snapshot : new String[]{"nativeCast = List.copyOf(adapter.getCast())", "nativeCrew = List.copyOf(adapter.getCreators())", "nativePhotos = List.copyOf(adapter.getPhotos())"}) {
            assertTrue(snapshot, bind.contains(snapshot));
            assertTrue(bind.indexOf(snapshot) < bind.indexOf("renderMetadataContent()"));
        }
        String photoClick = block(header, "private void onPhotoClick(String url, int position)");
        assertTrue(photoClick.contains("photos = photoAdapter.getItems()"));
        assertTrue(photoClick.contains("PhotoViewerDialog.show(activity, photos, position, null)"));
        assertTrue(block(header, "public void setMetadataContent(MetadataDetailContent content)").contains("renderMetadataContent()"));
        assertTrue(block(header, "public void remove()").contains("nativePhotos = List.of()"));
        String click = block(header, "private void onPersonClick(");
        assertTrue(click.indexOf("metadataPersonRouter.test(person)") < click.indexOf("TmdbPersonDialog.show"));
        assertTrue(click.contains("if (metadataPersonRouter != null && metadataPersonRouter.test(person)) return"));
    }

    @Test public void genericOnlyContentAndCommentsUseOriginalBlocksWithoutRequiringTmdbLoad() throws Exception {
        String header = source("app/src/main/java/com/fongmi/android/tv/ui/custom/TmdbHeaderView.java");
        String mount = block(header, "public void inflateContentOnly(View after)");
        assertTrue(mount.contains("contentOnly = true"));
        assertTrue(mount.contains("inflate()"));
        assertFalse(mount.contains("isLoaded()"));
        String render = block(header, "private void renderMetadataContent()");
        assertFalse(render.contains("isLoaded()"));
        assertTrue(render.contains("renderMetadataComments()"));
        String comments = block(header, "private void renderMetadataComments()");
        assertFalse(comments.contains("isLoaded()"));
        assertTrue(comments.contains("comments.bind(metadataCommentsState, false,"));
        assertTrue(comments.contains("comments.setTextColors("));
        String layout = source("app/src/main/res/layout/view_tmdb_header.xml");
        assertTrue(layout.contains("com.fongmi.android.tv.ui.custom.MetadataCommentsView"));
        assertTrue(layout.indexOf("@+id/tmdbPhotos") < layout.indexOf("@+id/tmdbCommentsSection"));
        assertTrue(layout.indexOf("@+id/tmdbCommentsSection") < layout.indexOf("@+id/tmdbRecommendations"));
        assertFalse(layout.contains("@+id/metadataGalleryAction"));
        assertFalse(layout.contains("@+id/metadataPeopleAction"));
    }

    private static String source(String path) throws Exception {
        return Files.readString(Files.exists(Path.of(path)) ? Path.of(path) : Path.of("../" + path));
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