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
        assertTrue(source.contains("new DetailMetadataSession(this, this::applyMetadataOverlay)"));

        String reset = method(source, "private void resetDetailState()", "private void initPage()");
        assertTrue(reset.contains("if (metadataSession != null) metadataSession.reset();"));
        assertTrue(reset.contains("metadataOverlay = null;"));
        assertTrue(reset.contains("rawSourceMetadata = null;"));
        assertTrue(reset.contains("rawMetadataQuery = null;"));

        String onStop = method(source, "protected void onStop()", "protected void onDestroy()");
        assertTrue(onStop.contains("super.onStop();"));
        assertTrue(onStop.contains("if (inlinePlayerUi != null) inlinePlayerUi.onStop();"));
        String onDestroy = method(source, "protected void onDestroy()", "public String getSubtitlePlaybackKey()");
        assertTrue(onDestroy.contains("if (metadataSession != null) metadataSession.close();"));
        assertTrue(onDestroy.contains("detailTasks.close();"));
        assertTrue(onDestroy.contains("super.onDestroy();"));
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
    public void standaloneMetaOmitsPersonnelTextAndPreservesOtherMetadata() throws Exception {
        String source = readActivity();
        String meta = method(source, "private void bindMeta()", "private int currentSeasonContextNumber()");

        assertFalse("standalone header must not render director text", source.contains("displayDirectors("));
        assertFalse("standalone header must not render actor text", source.contains("displayActors("));

        for (String retained : new String[]{
                "binding.metaContainer.removeAllViews();",
                "addMetaChip(getMediaTypeLabel());",
                "addMetaChip(episodeInfo.detailText(this));",
                "if (!episodeInfo.isSeasonScoped())",
                "addMetaChip(currentSeasonContextLabel());",
                "addMetaChip(displayGenre());",
                "addMetaChip(displayRegion());",
                "addMetaChip(certificationLabel());",
                "applyOverlayRating(metadataOverlay);"
        }) assertTrue("missing non-person metadata: " + retained, meta.contains(retained));
    }

    @Test
    public void standaloneYearUsesMetadataChipAndHidesOnlyUnmatchedSubtitle() throws Exception {
        String source = readActivity();
        String header = method(source, "private void bindHeader()", "private void bindMeta()");
        assertTrue(header.contains("binding.subtitle.setText(displayHeaderSubtitle());"));
        assertTrue(header.contains("binding.subtitle.setVisibility(matchedTmdbItem == null ? View.GONE : View.VISIBLE);"));
        String meta = method(source, "private void bindMeta()", "private void bindRatings()");
        assertTrue(meta.contains("if (matchedTmdbItem == null) addMetaChip(displayYear());"));
        assertTrue(meta.indexOf("addMetaChip(displayYear())") < meta.indexOf("addMetaChip(displayGenre())"));
        String year = method(source, "private String displayYear()", "private String displayGenre()");
        assertTrue(year.contains("metadataOverlay != null && metadataOverlay.year() > 0"));
        assertTrue(year.contains("String.valueOf(metadataOverlay.year())"));
        assertTrue(year.contains("return yearLabel();"));
    }

    @Test
    public void unknownMediaTypeOmitsPlaceholderAndKeepsKnownTypes() throws Exception {
        String source = readActivity();
        String type = method(source, "private String getMediaTypeLabel()", "private String firstGenre()");
        assertTrue(type.contains("if (matchedTmdbItem == null) return \"\";"));
        assertFalse(type.contains("detail_media_unknown"));
        assertTrue(type.contains("detail_media_tv"));
        assertTrue(type.contains("detail_media_movie"));
    }

    @Test
    public void rematchActionUsesMetadataLabelAndOpensUnifiedMatcherWithNativeCorrection() throws Exception {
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
        assertTrue(rematch.contains("showManualTmdbMatchDialog()"));
        assertTrue(rematch.contains("metadataSession.showMatchDialog("));
        assertTrue(rematch.contains("this::applyMetadataTmdbMatch"));
        assertFalse(rematch.contains("ChoiceDialog.showSingle("));
    }

    @Test
    public void inlineContentRendererIsRegisteredBeforeBindingAndKeepsNativeDataSeparate() throws Exception {
        String source = readActivity();
        String bind = method(source, "private void bindMetadataSession", "private void updateMetadataSessionTmdb");
        assertTrue(bind.indexOf("setContentRenderer(this::applyMetadataContent)") > bind.indexOf("new DetailMetadataSession"));
        assertTrue(bind.indexOf("setContentRenderer(this::applyMetadataContent)") < bind.indexOf("metadataSession.bind("));
        int commentsRenderer = bind.indexOf("setCommentsRenderer(this::applyMetadataComments)");
        assertTrue(commentsRenderer > bind.indexOf("new DetailMetadataSession"));
        assertTrue(commentsRenderer < bind.indexOf("metadataSession.bind("));
        String callback = method(source, "private void applyMetadataContent(MetadataDetailContent content)", "private void applyMetadataComments(");
        assertTrue(callback.contains("metadataContent = content == null ? MetadataDetailContent.EMPTY : content;"));
        assertTrue(callback.contains("bindTmdbSection();"));
        for (String forbidden : new String[]{"bindPage(", "bindSeasonTmdbMedia(", "requestFocus(", "requestDetailPlayFocus(", "vod.set", "episodeAdapter", "castItems.clear", "creatorItems.clear", "tmdbEpisodePhotos.clear"}) assertFalse(callback.contains(forbidden));
        String section = method(source, "private void bindTmdbSection()", "private void showAiRecommendationReason");
        assertTrue(section.contains("displayedMetadataPhotos = metadataContent.mergePhotos(tmdbEpisodePhotos);"));
        assertTrue(section.contains("metadataContent.mergeCast(castItems)"));
        assertTrue(section.contains("metadataContent.mergeCrew(creatorItems)"));
        assertTrue(section.contains("episodePhotoAdapter.setItems(displayedMetadataPhotos)"));
        assertTrue(section.contains("castAdapter.setItems(displayedCast)"));
        assertTrue(section.contains("creatorAdapter.setItems(displayedCreators)"));
        assertTrue(section.contains("bindMetadataComments();"));
        String comments = method(source, "private void applyMetadataComments(", "private void bindMetadataSession");
        assertFalse(comments.contains("bindTmdbSection()"));
        assertFalse(comments.contains("requestFocus("));
        assertFalse(section.contains("castItems.addAll"));
        assertFalse(section.contains("creatorItems.addAll"));
        assertFalse(section.contains("tmdbEpisodePhotos.addAll"));
    }

    @Test
    public void focusMarginIgnoresStaleFocusAndPreservesCommentActionContext() throws Exception {
        String correction = method(readActivity(), "private void ensureFocusVisibleWithMargin(", "private boolean isInsideDetailScroll(");
        assertTrue("queued tab callbacks must not scroll after focus advances", correction.contains("!focused.isFocused()"));
        assertTrue("Comment actions own their summary-aware rectangle", correction.contains("binding.metadataCommentsSection.handlesContextualFocus(focused)"));
        assertTrue(correction.indexOf("!focused.isFocused()") < correction.indexOf("ensureButtonVisibleWithMargin(focused)"));
        assertTrue(correction.indexOf("handlesContextualFocus(focused)") < correction.indexOf("ensureButtonVisibleWithMargin(focused)"));
    }

    @Test
    public void mobileNativeHeaderForwardsReaderAndClearsItOnReset() throws Exception {
        Path root = Path.of("");
        if (!Files.exists(root.resolve("app/src"))) root = root.resolve("..");
        String header = Files.readString(root.resolve("app/src/main/java/com/fongmi/android/tv/ui/custom/TmdbHeaderView.java"));
        String mobile = Files.readString(root.resolve("app/src/mobile/java/com/fongmi/android/tv/ui/activity/VideoActivity.java"));
        assertTrue(header.contains("Consumer<Kind> page, Consumer<Kind> more, Runnable match"));
        assertTrue(header.contains("moreComments = more;"));
        assertTrue(header.contains("comments.bind(metadataCommentsState, false, selectComments, requestComments, moreComments, matchComments)"));
        assertTrue(header.contains("setMetadataComments(MetadataCommentsState.INACTIVE, null, null, null, null)"));
        assertTrue(mobile.contains("mMetadataSession::requestComments, mMetadataSession::showCommentsDialog, this::showMetadataMatch"));
    }

    @Test
    public void tvCommentNavigationUsesExplicitTargetsEvenWhenBelowViewport() throws Exception {
        String navigation = method(readActivity(), "private boolean navigateMetadataComments(", "private RecyclerView adjacentMetadataCommentsRow(");
        assertTrue(navigation.contains("if (next != View.NO_ID)"));
        assertTrue(navigation.contains("binding.metadataCommentsSection.findViewById(next)"));
        assertTrue(navigation.contains("if (!KeyUtil.isActionDown(event)) return false;"));
        assertTrue("Comment actions with context must bypass button top alignment",
                navigation.contains("if (!binding.metadataCommentsSection.handlesContextualFocus(target)) scrollDetailChildIntoViewNow(target, 12);"));
        assertTrue(navigation.contains("return target.requestFocus();"));
        assertTrue(navigation.contains("focusTmdbRecycler(adjacentMetadataCommentsRow(up))"));
    }

    @Test
    public void originalGalleryAndPersonNavigationUseDisplayedSourceAwareContent() throws Exception {
        String source = readActivity();
        String photo = method(source, "private void showPhotoDialog(int position, String url)", "private void showPhotoDialog(int position, String url, List<String> sourcePhotos)");
        assertTrue(photo.contains("new ArrayList<>(displayedMetadataPhotos)"));
        assertFalse(photo.contains("new ArrayList<>(tmdbEpisodePhotos)"));
        String person = method(source, "private void loadPersonDetail(TmdbPerson person)", "private void openRelatedItem");
        assertTrue(person.indexOf("metadataSession.showPerson(person)") >= 0);
        assertTrue(person.indexOf("metadataSession.showPerson(person)") < person.indexOf("canMatchTmdb()"));
        assertTrue(person.contains("TmdbPersonActivity.start(this, person, getKeyText(), getDetailMode())"));
    }

    @Test
    public void supplementalCardRequiresContentAndRematchRemainsIndependent() throws Exception {
        String source = readActivity();
        String visibility = method(source, "private void updateTmdbSectionVisibility()", "private void showAiRecommendationReason");
        assertTrue(visibility.contains("binding.tmdbSection.setVisibility("));
        assertTrue(visibility.contains("metadataCommentsSection.getVisibility() == View.VISIBLE"));
        assertTrue(visibility.contains("tmdbSectionHasMedia"));
        assertFalse(visibility.contains("canMatchTmdb()"));
        assertFalse(visibility.contains("matchedTmdbDetail"));
        assertFalse(source.contains("R.string.detail_metadata_empty"));
        assertTrue(source.contains("binding.rematch.setOnClickListener(view -> onRematchActionClicked())"));
        assertTrue(source.contains("binding.rematchTop.setOnClickListener(view -> onRematchActionClicked())"));
        assertTrue(source.contains("binding.rematchFusion.setOnClickListener(view -> onRematchActionClicked())"));
    }

    @Test
    public void commentsStayInContentFlowAndStandalonePrimaryActionsAreRemoved() throws Exception {
        String source = readActivity();
        for (String obsolete : new String[]{"initMetadataGalleryActions", "addMetadataGalleryAction", "metadataGalleryActions", "MetadataGalleryDialog", "showMetadataGallery", "dismissMetadataGallery", "resetMetadataGallery", "applyMetadataPhotos", "metadataCommentsAvailable", "metadataPeopleAvailable", "updateMetadataCommentsActions", "updateMetadataPeopleActions", "updateMetadataPeopleFocusChain", "initMetadataPeopleActions", "addMetadataPeopleAction", "metadataPeopleActions", "showMetadataPeople", "initMetadataCommentsActions", "addMetadataCommentsAction", "metadataCommentsActions"}) assertFalse(source.contains(obsolete));
        Path root = Files.exists(Path.of("src", "main")) ? Path.of(".") : Path.of("app");
        String layout = Files.readString(root.resolve("src/main/res/layout/activity_tmdb_detail.xml"), StandardCharsets.UTF_8);
        int comments = layout.indexOf("@+id/metadataCommentsSection");
        assertTrue(comments > layout.indexOf("@+id/creatorList"));
        assertTrue(comments < layout.indexOf("@+id/relatedTitle"));
        assertTrue(layout.contains("com.fongmi.android.tv.ui.custom.MetadataCommentsView"));
        assertTrue(source.contains("metadataCommentsSection.setTextColors(colors.primary, colors.secondary)"));
        String commentsBinding = method(source, "private void bindMetadataComments()", "private void bindMetadataSession");
        assertTrue(commentsBinding.contains("metadataSession.isBound()"));
        assertTrue(commentsBinding.contains("shouldSkipGenericMetadata()"));
        assertTrue(commentsBinding.contains("MetadataCommentsState.INACTIVE"));
        assertTrue(commentsBinding.contains("metadataSession::selectComments"));
        assertTrue(commentsBinding.contains("metadataSession::requestComments"));
        assertTrue(commentsBinding.contains("metadataSession::showCommentsDialog"));
        assertTrue(commentsBinding.contains("this::onRematchActionClicked"));
        String first = method(source, "private boolean focusFirstVisibleTmdbRow()", "private boolean focusMetadataComments()");
        String last = method(source, "private boolean focusLastVisibleTmdbRow()", "private boolean focusFirstVisibleTmdbRow()");
        assertTrue(first.contains("focusMetadataComments()"));
        assertTrue(last.contains("focusMetadataComments()"));
    }

    @Test
    public void resetAndReloadClearTheInlineSnapshotWithoutMutatingNativeLists() throws Exception {
        String source = readActivity();
        String reset = method(source, "private void resetDetailState()", "private void initPage()");
        String load = method(source, "private void loadContent(@Nullable TmdbBundle reusableBundle)", "private ");
        String bind = method(source, "private void bindMetadataSession", "private void updateMetadataSessionTmdb");
        for (String path : new String[]{reset, load, bind}) assertTrue(path.contains("applyMetadataContent(MetadataDetailContent.EMPTY);"));
        assertTrue(reset.contains("if (metadataSession != null) metadataSession.reset();"));
        assertTrue(load.contains("if (metadataSession != null) metadataSession.reset();"));
        int clearSnapshot = reset.indexOf("applyMetadataContent(MetadataDetailContent.EMPTY);");
        assertTrue(clearSnapshot > reset.indexOf("tmdbEpisodePhotos.clear();"));
        assertTrue(reset.contains("castItems.clear();"));
        assertTrue(reset.contains("creatorItems.clear();"));
        assertTrue(clearSnapshot > reset.indexOf("castItems.clear();"));
        assertTrue(clearSnapshot > reset.indexOf("creatorItems.clear();"));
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
