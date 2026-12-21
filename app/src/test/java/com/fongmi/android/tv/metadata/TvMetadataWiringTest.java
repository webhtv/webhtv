package com.fongmi.android.tv.metadata;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class TvMetadataWiringTest {

    @Test
    public void rematchEntrySupportsSourceOnlyAndDirectModesWithDynamicDpad() throws Exception {
        String source = readVideoActivity();

        assertTrue("Expected mBinding.tmdbRematch to use R.string.metadata_match_action",
                source.contains("R.string.metadata_match_action"));
        assertTrue("Expected rematch visibility to include bound metadata session",
                source.contains("isMetadataSessionBound()") || source.contains("mMetadataSession != null && mMetadataSession.isBound()"));

        String rematchVis = extractMethod(source, "private void updateRematchFocusChain()");
        assertTrue("Expected DPAD to handle gone following button",
                rematchVis.contains("isVisible(mBinding.following)") && rematchVis.contains("R.id.keep"));
        assertTrue("Expected following visibility updates to refresh rematch DPAD chain",
                extractMethod(source, "private void applyFollowingButtonState(boolean eligible, boolean followed)")
                        .contains("updateRematchFocusChain"));
    }

    @Test
    public void rematchOpensUnifiedMatcherAndPreservesNativeCorrectionAndSeasonActions() throws Exception {
        String source = readVideoActivity();

        String initEvent = extractMethod(source, "protected void initEvent()");
        assertTrue("Expected short click to route through metadata match entry",
                initEvent.contains("mBinding.tmdbRematch.setOnClickListener(view -> onMetadataMatchAction())"));
        assertTrue("Expected long click to preserve manual TMDB season dialog",
                initEvent.contains("mBinding.tmdbRematch.setOnLongClickListener(view -> {") && initEvent.contains("showManualTmdbSeasonDialog();"));

        String actionMethod = extractMethod(source, "private void onMetadataMatchAction()");
        assertTrue(actionMethod.contains("mMetadataSession.showMatchDialog("));
        assertTrue(actionMethod.contains("this::applyMetadataTmdbMatch"));
        assertTrue(actionMethod.contains("canUseManualTmdbMatch()") && actionMethod.contains("showManualTmdbMatchDialog()"));
        assertFalse(actionMethod.contains("setItems("));

        assertTrue("Expected auto TMDB match handler to remain unchanged",
                source.contains("if (shouldShowAutoTmdbMatchDialog(item)) showManualTmdbMatchDialog();"));
    }

    @Test
    public void sessionCapturesRawBeforeEnrichAndRespectsLifecycleAndExclusions() throws Exception {
        String source = readVideoActivity();

        assertTrue("Expected DetailMetadataSession field",
                source.contains("DetailMetadataSession mMetadataSession"));
        assertTrue("Expected onDestroy to close DetailMetadataSession",
                extractMethod(source, "protected void onDestroy()").contains("closeMetadataSession()"));
        assertTrue("Expected resetDetailForNewIntent to reset DetailMetadataSession",
                extractMethod(source, "private void resetDetailForNewIntent()").contains("resetMetadataSession()"));

        String setDetail = extractMethod(source, "private void setDetail(Vod item)");
        int bindCallIdx = setDetail.indexOf("bindMetadataSession(");
        int loadSourceIdx = setDetail.indexOf("mTmdbUIAdapter.loadSource(");
        assertTrue("Expected bindMetadataSession in setDetail", bindCallIdx > 0);
        assertTrue("Expected bindMetadataSession before mTmdbUIAdapter enrichment", bindCallIdx < loadSourceIdx);

        String bindMethod = extractMethod(source, "private void bindMetadataSession(Vod item, TmdbBundle sourceBundle, DetailMetadata raw, DetailMetadata.Query query)");
        assertTrue("Expected raw metadata capture via MetadataAccess.fromVod",
                setDetail.contains("MetadataAccess.fromVod(item)") && setDetail.indexOf("MetadataAccess.fromVod(item)") < setDetail.indexOf("TmdbSourceAdapter.toBundle("));
        assertTrue("Expected query capture via MetadataAccess.query",
                setDetail.contains("MetadataAccess.query(item)") && setDetail.indexOf("MetadataAccess.query(item)") < setDetail.indexOf("TmdbSourceAdapter.toBundle("));
        assertTrue("Expected TmdbMetadataProvider.fromBundle mapping",
                bindMethod.contains("TmdbMetadataProvider.fromBundle(sourceBundle)"));
        assertTrue("Expected exclusions for cast, PUSH, audio, and short drama",
                bindMethod.contains("isCast()")
                        && bindMethod.contains("SiteApi.PUSH.equals(getKey())")
                        && bindMethod.contains("AudioUtil.isAudioSiteEnabled(getKey())")
                        && bindMethod.contains("isShortDramaSiteEnabled(getKey())"));

        assertTrue("Expected TmdbMetadataProvider.fromTmdb in update",
                source.contains("TmdbMetadataProvider.fromTmdb("));
    }

    @Test
    public void overlayCallbackOnlyUpdatesDisplayViewsWithoutMutatingModelsOrResettingFocus() throws Exception {
        String source = readVideoActivity();

        String overlayMethod = extractMethod(source, "private void applyDetailMetadataOverlay(DetailMetadata metadata)");
        assertTrue("Expected null callback to restore legacy metadata",
                overlayMethod.contains("if (metadata == null)") && overlayMethod.contains("restoreLegacyMetadataDisplay()"));
        assertFalse("Callback must not call setDetail", overlayMethod.contains("setDetail("));
        assertFalse("Callback must not call updateVod", overlayMethod.contains("updateVod("));
        assertFalse("Callback must not touch flag adapter", overlayMethod.contains("mFlagAdapter"));
        assertFalse("Callback must not touch episode adapter", overlayMethod.contains("mEpisodeAdapter"));
        assertFalse("Callback must not touch episode grid adapter", overlayMethod.contains("mEpisodeGridAdapter"));
        assertFalse("Callback must not steal focus", overlayMethod.contains("requestFocus"));
        assertFalse("Callback must not mutate Vod", overlayMethod.contains("mVod.set"));
        assertFalse("Callback must not mutate History", overlayMethod.contains("mHistory.set"));
    }

    @Test public void aggregateRatingsPreserveIndependentLegacyChipsAndRestoreEveryAddedView() throws Exception {
        String source = readVideoActivity();
        String apply = extractMethod(source, "private void applyMetadataRatingDisplay()");
        assertFalse("Must not collapse aggregate", apply.contains("mDetailMetadataOverlay.rating()"));
        assertTrue(apply.contains("mDetailMetadataOverlay.ratings()"));
        assertTrue(apply.contains("rating.scale()"));
        assertTrue(apply.contains("rating.value()"));
        assertTrue(apply.contains("toPlainString()"));
        assertFalse(apply.contains("formatRating(rating.value())"));
        assertTrue(apply.contains("child.getTag(R.id.tmdbOmdbRatings)"));
        assertTrue(apply.contains("matchesMetadataRatingSource"));
        assertTrue(apply.contains("mMetadataRatingViews.add"));
        String restore = extractMethod(source, "private void restoreMetadataRatingDisplay()");
        assertTrue(restore.contains("for (View view : mMetadataRatingViews)"));
        assertTrue(restore.contains("removeView(view)"));
        assertTrue(restore.contains("mMetadataRatingViews.clear()"));
        assertTrue(restore.contains("updateRatingChipFocus()"));
        assertTrue(restore.contains("applyTmdbRowFocusChain()"));
        assertTrue(restore.contains("entry.getKey().setVisibility(entry.getValue())"));
        for (String marker : new String[]{"private void hideTmdbRatingChips(", "private void renderTmdbRatingChips("}) {
            String bind = extractMethod(source, marker);
            assertTrue(bind.indexOf("restoreMetadataRatingDisplay()") < bind.indexOf("removeAllViews()"));
            assertTrue(bind.contains("applyMetadataRatingDisplay()"));
        }
        for (String forbidden : new String[]{"bindPage(", "setDetail(", "fetchTmdb", "updateTmdb(", "Setting.put", "mVod.set", "mHistory", "requestFocus("})
            assertFalse(forbidden, apply.contains(forbidden));
    }

    @Test public void ratingFocusIsPreservedOnlyAcrossTheCompleteRowRebuild() throws Exception {
        String source = readVideoActivity();
        for (String marker : new String[]{"private void applyMetadataRatingDisplay()", "private void restoreMetadataRatingDisplay()",
                "private void renderTmdbRatingChips(", "private void hideTmdbRatingChips("}) {
            String method = extractMethod(source, marker);
            assertTrue(marker, method.contains("withPreservedRatingFocus(() ->"));
        }
        String preserve = extractMethod(source, "private void withPreservedRatingFocus(Runnable update)");
        assertTrue(preserve.contains("mRatingFocusUpdateDepth"));
        assertTrue(preserve.contains("container.hasFocus()"));
        assertTrue(preserve.indexOf("container.hasFocus()") < preserve.indexOf("update.run()"));
        assertTrue(preserve.contains("child.hasFocus()"));
        assertTrue(preserve.contains("ratingFocusKey(child)"));
        assertTrue(preserve.contains("finally"));
        assertTrue(preserve.contains("focusedSource != null"));
        assertTrue(preserve.contains("View.VISIBLE"));
        assertTrue(preserve.contains("Math.min(focusedIndex, visible.size() - 1)"));
        assertTrue(preserve.contains("target.requestFocus()"));
        String key = extractMethod(source, "private String ratingFocusKey(View view)");
        assertTrue(key.contains("matchesMetadataRatingSource"));
        assertTrue(key.contains("source.name()"));
    }

    @Test public void inlineContentMergesNativeRowsWithoutRequiringTmdbAndRegistersBeforeBind() throws Exception {
        String source = readVideoActivity();
        String bind = extractMethod(source, "private void bindMetadataSession(");
        int callback = bind.indexOf("setContentRenderer(this::applyMetadataContent)");
        assertTrue(callback > bind.indexOf("new DetailMetadataSession("));
        assertTrue(callback < bind.indexOf("mMetadataSession.bind("));
        String apply = extractMethod(source, "private void applyMetadataContent(MetadataDetailContent content)");
        assertTrue(apply.contains("content == null ? MetadataDetailContent.EMPTY : content"));
        assertTrue(apply.contains("mNativeTmdbContentBound && mTmdbUIAdapter != null && mTmdbUIAdapter.isLoaded()"));
        assertTrue(apply.contains("mMetadataContent.mergePhotos("));
        assertTrue(apply.contains("mMetadataContent.mergeCast("));
        assertTrue(apply.contains("mMetadataContent.mergeCrew("));
        assertTrue(apply.contains("nativeLoaded ? mTmdbUIAdapter.getPhotos() : List.of()"));
        assertTrue(apply.contains("mBinding.tmdbPhotos.setAdapter("));
        assertTrue(apply.contains("mBinding.tmdbCast"));
        assertTrue(apply.contains("mBinding.tmdbCrew"));
        assertFalse("Generic metadata must render without native TMDB", apply.contains("!mTmdbUIAdapter.isLoaded()) return"));
        for (String forbidden : new String[]{"setDetail(", "updateVod(", "requestFocus(", "mVod.set", "mHistory", "mEpisodeAdapter", "mEpisodeGridAdapter", "mFlagAdapter"})
            assertFalse("Content renderer must not touch " + forbidden, apply.contains(forbidden));
        String nativeBind = extractMethod(source, "private void bindTmdbData()");
        assertTrue(nativeBind.contains("applyMetadataContent(mMetadataContent)"));
        assertTrue(nativeBind.indexOf("applyMetadataContent(mMetadataContent)") > nativeBind.indexOf("finishTmdbDetail()"));
        assertTrue(nativeBind.contains("mBinding.tmdbPosters.setAdapter("));
    }

    @Test public void inlineContentClicksUseDisplayedPhotosAndPreserveNativePersonNavigation() throws Exception {
        String source = readVideoActivity();
        String photo = extractMethod(source, "private void onTmdbPhotoClick(");
        assertTrue(photo.contains("mDisplayedTmdbPhotos"));
        assertFalse(photo.contains("mTmdbUIAdapter.getPhotos()"));
        assertTrue(photo.contains("photos.indexOf(url)"));
        assertTrue(photo.contains("PhotoViewerDialog.show(this, photos, selected, null)"));
        String person = extractMethod(source, "private void onTmdbPersonClick(");
        assertTrue(person.contains("mMetadataSession.showPerson(person)) return"));
        assertTrue(person.indexOf("mMetadataSession.showPerson(person)") < person.indexOf("TmdbPersonDialog.show(this, person, getSite())"));
        assertTrue(extractMethod(source, "private void onTmdbPosterClick(").contains("mTmdbUIAdapter.getPosters()"));
    }

    @Test public void inlineCommentsUseContentFlowAndVisibilityAwareDpadWithoutPrimaryActions() throws Exception {
        String source = readVideoActivity();
        String init = extractMethod(source, "private void initMetadataCommentsView()");
        assertTrue(init.contains("mBinding.tmdbCrew.getParent()"));
        assertTrue(init.contains("parent.indexOfChild(mBinding.tmdbCrew) + 1"));
        assertTrue(init.contains("new MetadataCommentsView(this)"));
        assertTrue(init.contains("setTextColors("));
        assertFalse(init.contains("tmdbRematch.getParent()"));
        String bind = extractMethod(source, "private void bindMetadataSession(");
        assertTrue(bind.indexOf("setCommentsRenderer(this::applyMetadataComments)") > bind.indexOf("new DetailMetadataSession"));
        assertTrue(bind.indexOf("setCommentsRenderer(this::applyMetadataComments)") < bind.indexOf("mMetadataSession.bind("));
        String comments = extractMethod(source, "private void applyMetadataComments(");
        assertTrue(comments.contains("isMetadataSessionBound() ? state : MetadataCommentsState.INACTIVE"));
        assertTrue(comments.contains("this::selectMetadataComments"));
        assertTrue(comments.contains("mMetadataSession::requestComments"));
        assertTrue(comments.contains("mMetadataSession::showCommentsDialog"));
        assertTrue(comments.contains("this::onMetadataMatchAction"));
        assertFalse(comments.contains("applyMetadataContent("));
        assertFalse(comments.contains("requestFocus("));
        String select = extractMethod(source, "private void selectMetadataComments(");
        assertTrue(select.contains("mMetadataSession.selectComments(kind)"));
        assertTrue(select.contains("applyTmdbRowFocusChain()"));
        String chain = extractMethod(source, "private void applyTmdbRowFocusChain()");
        assertTrue(chain.contains("candidates.indexOf(mBinding.tmdbCrew) + 1, mMetadataCommentsView"));
        assertTrue(chain.contains("row.getVisibility() == View.VISIBLE"));
        assertTrue(chain.contains("tmdbRowFocusId(candidates.get(upIndex))"));
        assertTrue(chain.contains("tmdbRowFocusId(candidates.get(downIndex))"));
        assertTrue(chain.contains("comments.setVerticalFocusLinks("));
        assertTrue(chain.contains("applyCardFocusLinks(grid, grid.getChildAt(child))"));
        assertTrue(chain.contains("setDetailButtonsNextFocus("));
        assertFalse(chain.contains("requestFocus("));
        assertTrue(extractMethod(source, "private int tmdbRowFocusId(")
                .contains("comments.getEntryFocusId()"));
        assertTrue(extractMethod(source, "private List<Integer> getEpisodeFocusOrders()")
                .contains("mMetadataCommentsView == null ? View.NO_ID : mMetadataCommentsView.getEntryFocusId()"));
        String rematch = extractMethod(source, "private void updateRematchFocusChain()");
        assertTrue(rematch.contains("mBinding.tmdbRematch.setNextFocusRightId(View.NO_ID)"));
        for (String removed : new String[]{"mMetadataGalleryAction", "mMetadataCommentsAction", "metadataPeople", "MetadataGalleryDialog", "showPeopleDialog()"})
            assertFalse("Remove obsolete standalone action: " + removed, source.contains(removed));
    }

    @Test public void inlineContentClearsOnResetStopDestroyAndPreservesExclusions() throws Exception {
        String source = readVideoActivity();
        for (String marker : new String[]{"private void resetMetadataSession()", "private void closeMetadataSession()", "protected void onStop()"})
            assertTrue(marker, extractMethod(source, marker).contains("applyMetadataContent(MetadataDetailContent.EMPTY)"));
        String clear = extractMethod(source, "private void clearTmdbDetailViews()");
        assertTrue(clear.contains("mNativeTmdbContentBound = false"));
        assertTrue(extractMethod(source, "private void resetMetadataSession()").contains("mNativeTmdbContentBound = false"));
        assertTrue(extractMethod(source, "private void bindTmdbData()").contains("mNativeTmdbContentBound = true"));
        assertTrue(clear.contains("mMetadataContent = MetadataDetailContent.EMPTY"));
        assertTrue(clear.contains("mDisplayedTmdbPhotos = List.of()"));
        assertFalse(clear.contains("mMetadataCommentsView.bind("));
        assertTrue(extractMethod(source, "private void resetDetailForNewIntent()").contains("resetMetadataSession()"));
        assertTrue(extractMethod(source, "private void resetMetadataSession()").contains("mMetadataSession.reset()"));
        assertTrue(extractMethod(source, "private void closeMetadataSession()").contains("mMetadataSession.close()"));
        assertTrue(extractMethod(source, "protected void onNewIntent(Intent intent)").contains("resetDetailForNewIntent()"));
        String bind = extractMethod(source, "private void bindMetadataSession(");
        for (String exclusion : new String[]{"isCast()", "SiteApi.PUSH.equals(getKey())", "AudioUtil.isAudioSiteEnabled(getKey())",
                "isShortDramaSiteEnabled(getKey())", "isIntentTmdbPlayback()", "mAudioStageVisible"})
            assertTrue(exclusion, bind.contains(exclusion));
    }

    private static String readVideoActivity() throws IOException {
        Path root = moduleRoot();
        return Files.readString(root.resolve(Path.of("src", "leanback", "java", "com", "fongmi", "android", "tv", "ui", "activity", "VideoActivity.java")), StandardCharsets.UTF_8);
    }

    private static String extractMethod(String source, String signature) {
        int start = source.indexOf(signature);
        assertTrue("Missing method signature: " + signature, start >= 0);
        int braceStart = source.indexOf('{', start);
        assertTrue("Missing method body for: " + signature, braceStart >= 0);
        int depth = 0;
        for (int i = braceStart; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '{') depth++;
            else if (c == '}') {
                depth--;
                if (depth == 0) return source.substring(start, i + 1);
            }
        }
        throw new AssertionError("Unclosed method: " + signature);
    }

    private static Path moduleRoot() {
        Path cwd = Path.of("").toAbsolutePath();
        if (Files.isDirectory(cwd.resolve("src"))) return cwd;
        Path app = cwd.resolve("app");
        if (Files.isDirectory(app.resolve("src"))) return app;
        throw new IllegalStateException("Cannot locate app module root from " + cwd);
    }
}
