package com.fongmi.android.tv.metadata;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class StandaloneMetadataWiringTest {

    @Test
    public void sessionLifecycleAndResetAreWired() throws Exception {
        String source = readActivity();
        assertTrue(source.contains("private DetailMetadataSession metadataSession;"));
        assertTrue(source.contains("new DetailMetadataSession(this, this::applyMetadataOverlay, this::applyMetadataPhotos)"));

        String reset = method(source, "private void resetDetailState()", "private void initPage()");
        assertTrue(reset.contains("if (metadataSession != null) metadataSession.reset();"));
        assertTrue(reset.contains("metadataOverlay = null;"));
        assertTrue(reset.contains("rawSourceMetadata = null;"));
        assertTrue(reset.contains("rawMetadataQuery = null;"));

        String onDestroy = method(source, "protected void onDestroy()", "public String getSubtitlePlaybackKey()");
        assertTrue(onDestroy.contains("if (metadataSession != null) metadataSession.close();"));
    }

    @Test
    public void rawMetadataIsCapturedBeforeEnrichVodAndBoundAfterTmdbKnown() throws Exception {
        String source = readActivity();
        String applyLoaded = method(source, "private void applyLoaded(Vod loadedVod, TmdbBundle bundle, List<TmdbItem> searchItems, String error, boolean allowMatchDialog)", "private void fallbackToOriginalDetail");

        int captureRaw = applyLoaded.indexOf("rawSourceMetadata = MetadataAccess.fromVod(loadedVod);");
        int captureQuery = applyLoaded.indexOf("rawMetadataQuery = MetadataAccess.query(loadedVod);");
        int enrich = applyLoaded.indexOf("enrichVod();");
        int bindOverlay = applyLoaded.indexOf("bindMetadataSession(bundle);");

        assertTrue("rawSourceMetadata must be captured before enrichVod()", captureRaw >= 0 && captureRaw < enrich);
        assertTrue("rawMetadataQuery must be captured before enrichVod()", captureQuery >= 0 && captureQuery < enrich);
        assertTrue("metadata session must bind after enrichVod() / applyTmdbBundle()", bindOverlay > enrich);

        String applyTmdb = method(source, "private void applyTmdbResultNow(TmdbLoadResult result)", "private void startTmdbDetailPrefetch");
        assertTrue(applyTmdb.contains("updateMetadataSessionTmdb(bundle);"));
    }

    @Test
    public void skipPathsExcludePushAudioShortDramaAndLoadingOnlyPlayerIntent() throws Exception {
        String source = readActivity();
        String skip = method(source, "private boolean shouldSkipGenericMetadata()", "private void bindMetadataSession");
        assertTrue(skip.contains("SiteApi.PUSH.equals(key)"));
        assertTrue(skip.contains("AudioUtil.isAudioSiteEnabled(key)"));
        assertTrue(skip.contains("isShortDramaSource()"));
        assertTrue(skip.contains("shouldUseLoadingOnlyBeforeDefaultPlayback()"));
    }

    @Test
    public void overlayCallbackUpdatesDisplayOnlyWithoutResettingPageOrMutatingPlayback() throws Exception {
        String source = readActivity();
        String callback = method(source, "private void applyMetadataOverlay(DetailMetadata overlay)", "private void applyOverlayRating");

        assertTrue(callback.contains("metadataOverlay = overlay;"));
        assertTrue(callback.contains("bindDisplayArtwork();"));
        assertTrue(callback.contains("bindHeader();"));
        assertTrue(callback.contains("bindMeta();"));
        assertTrue(source.contains("applyOverlayRating(metadataOverlay);"));
        assertTrue(callback.contains("bindOverview();"));

        assertFalse("overlay callback must not call bindPage()", callback.contains("bindPage("));
        assertFalse("overlay callback must not call setDetail()", callback.contains("setDetail("));
        assertFalse("overlay callback must not call renderEpisodes()", callback.contains("renderEpisodes("));
        assertFalse("overlay callback must not call renderFlagSelection()", callback.contains("renderFlagSelection("));
        assertFalse("overlay callback must not steal focus", callback.contains("requestDetailPlayFocus("));
        assertFalse("overlay callback must not call bindRatings() (would re-fetch ratings)", callback.contains("bindRatings("));
        assertFalse("overlay callback must not mutate Vod", callback.contains("vod.set"));
        assertFalse("overlay callback must not mutate episode adapter", callback.contains("episodeAdapter"));
        String artwork = method(source, "private void bindDisplayArtwork()", "private String tmdbPosterUrl()");
        assertFalse(artwork.contains("episodeAdapter"));
        assertTrue("missing external backdrop must retain original fallback", artwork.contains("wallpaperBackdrop ? \"\" : vod.getPic()"));
        assertFalse("overlay callback must not save TMDB match cache", callback.contains("saveTmdbMatch("));
    }

    @Test
    public void overlayRatingIsDisplayOnlyWithoutDuplicateNetworkRequests() throws Exception {
        String source = readActivity();
        String rating = method(source, "private void applyOverlayRating(DetailMetadata overlay)", "private String ratingSourceLabel");
        assertFalse(rating.contains("fetchDoubanRating"));
        assertFalse(rating.contains("fetchOmdbRating"));
        assertTrue(rating.contains("addRatingChip("));
    }

    @Test
    public void legacyRatingRebuildFinishesWithOverlayForInitialAndLateTmdbBinding() throws Exception {
        String source = readActivity();
        String page = method(source, "private void bindPage()", "private void requestDetailPlayFocus()");
        String late = method(source, "private void applyTmdbResultNow(TmdbLoadResult result)", "private void startTmdbDetailPrefetch");
        for (String render : new String[]{page, late}) {
            assertTrue(render.indexOf("bindRatings();") > render.indexOf("bindMeta();"));
        }
        String ratings = method(source, "private void bindRatings()", "private void bindExternalLinks()");
        assertTrue("rebuild must restore overlay after legacy chips and fetch dispatch",
                ratings.lastIndexOf("applyOverlayRating(metadataOverlay);") > ratings.indexOf("bindExternalLinks();"));
    }

    @Test
    public void overlayKeepsLegacyRatingsForClearAndSuppressesSameSourceDuplicates() throws Exception {
        String source = readActivity();
        String overlay = method(source, "private void applyOverlayRating(DetailMetadata overlay)", "private String ratingSourceLabel");
        assertTrue("clear and replace must reconcile legacy chip visibility", overlay.contains("syncLegacyRatingVisibility();"));
        String add = method(source, "private void addRatingChip(", "private void styleDetailRatingChips()");
        assertTrue("late legacy rating updates must retain overlay priority", add.contains("syncLegacyRatingVisibility();"));
        String sync = method(source, "private void syncLegacyRatingVisibility()", "private String ratingSourceLabel");
        assertTrue(sync.contains("metadataOverlay != null"));
        assertTrue(sync.contains("metadataOverlay.ratings()"));
        assertTrue(sync.contains("DetailMetadata.RatingSource.TMDB"));
        assertTrue(sync.contains("DetailMetadata.RatingSource.BANGUMI"));
        assertTrue(sync.contains("DetailMetadata.RatingSource.DOUBAN"));
        assertTrue(sync.contains("View.GONE : View.VISIBLE"));
        assertFalse(sync.contains("removeView"));
        assertFalse(sync.contains("fetch"));
    }

    @Test
    public void overlayRendersEveryRatingInOrderWithOriginalScaleAndSource() throws Exception {
        String source = readActivity();
        String rating = method(source, "private void applyOverlayRating(DetailMetadata overlay)", "private String ratingSourceLabel");

        assertTrue("overlay must consume the immutable multi-source ratings list", rating.contains("overlay.ratings()"));
        assertTrue("overlay ratings must retain the source label", rating.contains("ratingSourceLabel(rating.source())"));
        assertTrue("overlay ratings must retain each original scale", rating.contains("rating.scale()"));
        assertTrue("overlay ratings must retain each original value", rating.contains("rating.value()"));
        assertTrue("overlay ratings must iterate in metadata order", rating.contains("for (DetailMetadata.Rating rating : overlay.ratings())"));
        assertTrue("overlay ratings must not compute a composite", !rating.contains("average") && !rating.contains("sum"));
    }

    @Test
    public void keyedRefreshReconcilesOverlayChipsWithoutNetworkOrFocusReset() throws Exception {
        String source = readActivity();
        String callback = method(source, "private void applyMetadataOverlay(DetailMetadata overlay)", "private void applyOverlayRating");
        String rating = method(source, "private void applyOverlayRating(DetailMetadata overlay)", "private String ratingSourceLabel");

        String meta = method(source, "private void bindMeta()", "private int currentSeasonContextNumber()");
        assertTrue("generic callback must reconcile ratings through display-only metadata binding",
                callback.contains("bindMeta();") && meta.contains("applyOverlayRating(metadataOverlay);"));
        assertFalse("generic callback must not trigger network-bearing bindRatings", callback.contains("bindRatings("));
        assertFalse("generic callback must not reset page selection", callback.contains("renderFlagSelection(") || callback.contains("requestDetailPlayFocus(") || callback.contains("bindPage("));
        assertTrue("keyed overlay refresh must remove stale metadata chips", rating.contains("removeOverlayRatingChips();"));
        assertTrue("legacy chips must be reconciled after overlay changes", rating.contains("syncLegacyRatingVisibility();"));
        String clear = method(source, "private void removeOverlayRatingChips()", "private String displayTitle()");
        assertTrue("remove only metadata-tagged chips", clear.contains("tag.platform().startsWith(\"metadata:\")"));
        assertFalse("overlay must preserve unrelated legacy ratings/categories", rating.contains("removeAllViews"));
        assertTrue("metadata chips must be rebuilt in order, even after keyed legacy clearing",
                rating.indexOf("removeOverlayRatingChips();") < rating.indexOf("for (DetailMetadata.Rating rating : overlay.ratings())"));
    }

    @Test
    public void rematchActionUsesMetadataLabelShowsChoiceMenuAndKeepsLegacyHooks() throws Exception {
        String source = readActivity();
        String initPage = method(source, "private void initPage()", "private boolean isOriginSession()");
        assertTrue(initPage.contains("binding.rematch.setText(R.string.metadata_match_action);"));
        assertTrue(initPage.contains("binding.rematchTop.setText(R.string.metadata_match_action);"));
        assertTrue(initPage.contains("binding.rematchFusion.setText(R.string.metadata_match_action);"));
        assertTrue(initPage.contains("binding.rematch.setOnClickListener(view -> onRematchActionClicked());"));
        assertTrue(initPage.contains("binding.rematchTop.setOnClickListener(view -> onRematchActionClicked());"));
        assertTrue(initPage.contains("binding.rematchFusion.setOnClickListener(view -> onRematchActionClicked());"));
        assertTrue(initPage.contains("binding.rematch.setOnLongClickListener(view -> { showManualTmdbSeasonDialog(); return true; });"));
        assertTrue(initPage.contains("binding.rematchTop.setOnLongClickListener(view -> { showManualTmdbSeasonDialog(); return true; });"));
        assertTrue(initPage.contains("binding.rematchFusion.setOnLongClickListener(view -> { showManualTmdbSeasonDialog(); return true; });"));

        String sourceOnly = method(source, "private void applySourceOnlyActionVisibility()", "private TmdbLoadResult loadTmdbResult()");
        assertFalse("source-only must keep rematch button accessible for generic metadata", sourceOnly.contains("binding.rematch.setVisibility(View.GONE);"));
        assertFalse("source-only must keep rematchFusion button accessible for generic metadata", sourceOnly.contains("binding.rematchFusion.setVisibility(View.GONE);"));

        String rematch = method(source, "private void onRematchActionClicked()", "private void showManualTmdbMatchDialog()");
        assertTrue(rematch.contains("R.string.metadata_match_action"));
        assertTrue(rematch.contains("R.string.detail_tmdb_rematch"));
        assertTrue(rematch.contains("showManualTmdbMatchDialog()"));
        assertTrue(rematch.contains("metadataSession.showMatchDialog()"));
    }

    @Test
    public void galleryActionsCoverBothSkinWrappersWithOneVisibleStableId() throws Exception {
        String source = readActivity();
        String init = method(source, "private void initMetadataGalleryActions()", "private MaterialButton addMetadataGalleryAction");
        assertTrue(init.contains("addMetadataGalleryAction(binding.rematch)"));
        assertTrue(init.contains("addMetadataGalleryAction(binding.rematchFusion)"));
        assertTrue(init.contains("modeController.isFusionMode()"));
        assertTrue(init.contains("R.id.metadataGalleryAction"));
        String create = method(source, "private MaterialButton addMetadataGalleryAction", "private void applyMetadataPhotos");
        assertTrue(create.contains("View.generateViewId()"));
        assertTrue(create.contains("R.string.metadata_gallery_action"));
        assertTrue(create.contains("new FlexboxLayout.LayoutParams"));
        assertTrue(create.contains("new LinearLayout.LayoutParams"));
        assertTrue(create.contains("parent.indexOfChild(anchor) + 1"));
        assertTrue(create.contains("showMetadataGallery()"));
        assertTrue(source.contains("setDetailActionButton(action, colors)"));
    }

    @Test
    public void photoCallbackOnlyUpdatesIndependentGalleryAndNeverStealsFocus() throws Exception {
        String source = readActivity();
        String photos = method(source, "private void applyMetadataPhotos", "private void showMetadataGallery()");
        assertTrue(photos.contains("metadataGalleryPhotos ="));
        assertTrue(photos.contains("metadataSession.isBound()"));
        assertTrue(photos.contains("shouldSkipGenericMetadata()"));
        assertTrue(photos.contains("metadataGalleryPhotos.isEmpty()"));
        assertTrue(photos.contains("View.GONE : View.VISIBLE"));
        assertTrue(photos.contains("metadataGalleryDialog.setPhotos(metadataGalleryPhotos)"));
        for (String forbidden : new String[]{"bindPage(", "bindSeasonTmdbMedia(", "tmdbEpisodePhotos", "detailTmdbPhotos", "requestFocus(", "requestDetailPlayFocus(", "canMatchTmdb(", "hasCredentials(", "getPic(", "vod.set", "episodeAdapter"}) {
            assertFalse("photo callback must stay isolated: " + forbidden, photos.contains(forbidden));
        }
        String show = method(source, "private void showMetadataGallery()", "private void dismissMetadataGallery()");
        assertTrue(show.contains("metadataGalleryPhotos.isEmpty()"));
        assertTrue(show.contains("metadataSession.isBound()"));
        assertTrue(show.contains("MetadataGalleryDialog.show(this, metadataGalleryPhotos)"));
    }

    @Test
    public void galleryIsDismissedAndClearedOnResetReloadAndLifecycleExit() throws Exception {
        String source = readActivity();
        String reset = method(source, "private void resetDetailState()", "private void initPage()");
        String load = method(source, "private void loadContent(@Nullable TmdbBundle reusableBundle)", "private ");
        assertTrue(reset.contains("resetMetadataGallery();"));
        assertTrue(load.contains("resetMetadataGallery();"));
        String clear = method(source, "private void resetMetadataGallery()", "private boolean shouldSkipGenericMetadata()");
        assertTrue(clear.contains("dismissMetadataGallery();"));
        assertTrue(clear.contains("applyMetadataPhotos(List.of());"));
        String stop = method(source, "protected void onStop()", "protected void onDestroy()");
        String destroy = method(source, "protected void onDestroy()", "public String getSubtitlePlaybackKey()");
        assertTrue(stop.contains("dismissMetadataGallery();"));
        assertTrue(destroy.contains("dismissMetadataGallery();"));
        String dismiss = method(source, "private void dismissMetadataGallery()", "private void resetMetadataGallery()");
        assertTrue(dismiss.contains("metadataGalleryDialog.dismiss()"));
        assertTrue(dismiss.contains("metadataGalleryDialog = null;"));
        String bind = method(source, "private void bindMetadataSession", "private void updateMetadataSessionTmdb");
        assertTrue(bind.contains("resetMetadataGallery();"));
    }

    private static String readActivity() throws Exception {
        Path root = Files.exists(Path.of("src", "main")) ? Path.of(".") : Path.of("app");
        Path path = root.resolve(Path.of("src", "main", "java", "com", "fongmi", "android", "tv", "ui", "activity", "TmdbDetailActivity.java"));
        return Files.readString(path, StandardCharsets.UTF_8);
    }

    private static String method(String source, String startMarker, String endMarker) {
        int start = source.indexOf(startMarker);
        assertTrue("missing marker: " + startMarker, start >= 0);
        int end = source.indexOf(endMarker, start + startMarker.length());
        assertTrue("missing end marker: " + endMarker, end > start);
        return source.substring(start, end);
    }
}
