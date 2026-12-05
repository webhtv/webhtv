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
    public void rematchMenuPresentsGeneralMetadataFirstAndPreservesLegacyTmdbAndSeasonActions() throws Exception {
        String source = readVideoActivity();

        String initEvent = extractMethod(source, "protected void initEvent()");
        assertTrue("Expected short click to route through metadata match entry",
                initEvent.contains("mBinding.tmdbRematch.setOnClickListener(view -> onMetadataMatchAction())"));
        assertTrue("Expected long click to preserve manual TMDB season dialog",
                initEvent.contains("mBinding.tmdbRematch.setOnLongClickListener(view -> {") && initEvent.contains("showManualTmdbSeasonDialog();"));

        String actionMethod = extractMethod(source, "private void onMetadataMatchAction()");
        assertTrue("Expected general metadata action to be offered",
                actionMethod.contains("showMetadataMatchDialog()"));
        assertTrue("Expected legacy TMDB rematch to remain guarded by TMDB permission",
                actionMethod.contains("canUseManualTmdbMatch()") && actionMethod.contains("showManualTmdbMatchDialog()"));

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

    @Test public void galleryUsesIndependentImmutablePhotosAndBoundSessionInsteadOfTmdbReadiness() throws Exception {
        String source = readVideoActivity();
        String bind = extractMethod(source, "private void bindMetadataSession(");
        assertTrue("Photos must use the separate session callback",
                bind.contains("this::applyDetailMetadataOverlay, this::applyMetadataPhotos"));
        String apply = extractMethod(source, "private void applyMetadataPhotos(List<String> photos)");
        assertTrue("Keep a defensive immutable snapshot", apply.contains("List.copyOf(photos)"));
        assertTrue(apply.contains("isMetadataSessionBound()") && apply.contains("List.of()"));
        assertTrue(apply.contains("updateMetadataGalleryAction()"));
        assertTrue(apply.contains("mMetadataGalleryDialog.setPhotos(mMetadataPhotos)"));
        assertTrue(apply.contains("mMetadataPhotos.isEmpty()") && apply.contains("dismissMetadataGallery()"));
        String action = extractMethod(source, "private void updateMetadataGalleryAction()");
        assertTrue(action.contains("isMetadataSessionBound() && !mMetadataPhotos.isEmpty()"));
        assertTrue(action.contains("View.VISIBLE : View.GONE"));
        assertTrue(action.contains("updateRematchFocusChain()"));
        String show = extractMethod(source, "private void showMetadataGallery()");
        assertTrue(show.contains("!isMetadataSessionBound() || mMetadataPhotos.isEmpty()"));
        assertTrue(show.contains("MetadataGalleryDialog.show(this, mMetadataPhotos)"));
        for (String method : new String[]{apply, action, show}) {
            for (String forbidden : new String[]{"mTmdbUIAdapter", "isLoaded()", "setDetail(", "updateVod(", "requestFocus(",
                    "mVod.set", "mHistory", "mEpisodeAdapter", "mEpisodeGridAdapter", "mFlagAdapter", "tmdbPhotos", "tmdbPosters"})
                assertFalse("Gallery must not touch " + forbidden, method.contains(forbidden));
        }
    }

    @Test public void galleryUsesBoundedScrollRowWithVisibilityAwareDpadNeighbors() throws Exception {
        String source = readVideoActivity();
        String init = extractMethod(source, "private void initMetadataGalleryAction()");
        assertTrue(init.contains("mBinding.scroll.getChildAt(0)"));
        assertTrue(init.contains("parent.addView(mMetadataGalleryRow, 0,"));
        assertTrue(init.contains("ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT"));
        assertTrue(init.contains("mMetadataGalleryRow.setGravity(Gravity.END)"));
        assertTrue(init.contains("mMetadataGalleryRow.setPaddingRelative(ResUtil.dp2px(24)"));
        assertFalse("Gallery must not extend the clipped horizontal action strip", init.contains("tmdbRematch.getParent()"));
        assertTrue(init.contains("setMinHeight(Math.max(ResUtil.dp2px(48)"));
        assertTrue(init.contains("setFocusableInTouchMode(false)"));
        assertTrue(init.contains("R.id.metadataGalleryAction"));
        assertTrue(init.contains("R.string.metadata_gallery_action"));
        assertTrue(init.contains("R.drawable.selector_video_item"));
        assertTrue(init.contains("mBinding.tmdbRematch.getTextColors()"));
        assertTrue(init.contains("mMetadataGalleryRow.addView(mMetadataGalleryAction,"));
        assertTrue(init.contains("setFocusable(true)"));
        assertTrue(init.contains("setOnClickListener(view -> showMetadataGallery())"));
        assertTrue(extractMethod(source, "protected void initEvent()").contains("initMetadataGalleryAction()"));
        String chain = extractMethod(source, "private void updateRematchFocusChain()");
        assertTrue("Focus refresh can run before the action is initialized",
                chain.contains("boolean gallery = mMetadataGalleryAction != null && isVisible(mMetadataGalleryAction)"));
        assertTrue(chain.contains("int afterRematch = gallery ? R.id.metadataGalleryAction : View.NO_ID"));
        assertTrue(chain.contains("int afterFollowing = visible ? R.id.tmdbRematch : afterRematch"));
        assertTrue(chain.contains("mBinding.keep.setNextFocusRightId(following ? R.id.following : afterFollowing)"));
        assertTrue(chain.contains("mBinding.following.setNextFocusRightId(afterFollowing)"));
        assertTrue(chain.contains("mBinding.tmdbRematch.setNextFocusRightId(afterRematch)"));
        assertTrue(chain.contains("mMetadataGalleryAction.setNextFocusLeftId(visible ? R.id.tmdbRematch : following ? R.id.following : R.id.keep)"));
        assertTrue(chain.contains("if (comments) mMetadataGalleryAction.setNextFocusRightId(commentsId)"));
        assertTrue(chain.contains("else mMetadataGalleryAction.setNextFocusRightId(peopleId)"));
        assertFalse("Late photo callbacks must not steal episode focus", chain.contains("requestFocus("));
        assertTrue(chain.contains("mMetadataGalleryAction.setNextFocusUpId(visible ? R.id.tmdbRematch : following ? R.id.following : R.id.keep)"));
        assertTrue(chain.contains("mMetadataGalleryAction.setNextFocusDownId(mMetadataGalleryNextFocusDownId)"));
        assertTrue(chain.contains("int down = gallery ? R.id.metadataGalleryAction : mMetadataGalleryNextFocusDownId"));
        assertTrue(chain.contains("mBinding.keep.setNextFocusDownId(down)"));
        assertTrue(chain.contains("mBinding.tmdbRematch.setNextFocusDownId(down)"));
        assertTrue(extractMethod(source, "private void setDetailButtonsNextFocus(int fallback)")
                .contains("mMetadataGalleryNextFocusDownId = target"));
        assertTrue(extractMethod(source, "private void updateMetadataGalleryAction()")
                .contains("mMetadataGalleryRow.setVisibility(mMetadataGalleryAction.getVisibility())"));
    }

    @Test public void galleryRevokesSnapshotsAndDismissesOnResetStopAndDestroyWithoutChangingLegacyGalleries() throws Exception {
        String source = readVideoActivity();
        String clear = extractMethod(source, "private void clearMetadataGallery()");
        assertTrue(clear.contains("mMetadataPhotos = List.of()"));
        assertTrue(clear.contains("dismissMetadataGallery()"));
        assertTrue(clear.contains("updateMetadataGalleryAction()"));
        String dismiss = extractMethod(source, "private void dismissMetadataGallery()");
        assertTrue(dismiss.contains("mMetadataGalleryDialog.dismiss()"));
        assertTrue(dismiss.contains("mMetadataGalleryDialog = null"));
        for (String marker : new String[]{"private void resetMetadataSession()", "private void closeMetadataSession()", "protected void onStop()"})
            assertTrue(marker, extractMethod(source, marker).contains("clearMetadataGallery()"));
        assertTrue(extractMethod(source, "protected void onNewIntent(Intent intent)").contains("resetDetailForNewIntent()"));
        String bind = extractMethod(source, "private void bindMetadataSession(");
        for (String exclusion : new String[]{"isCast()", "SiteApi.PUSH.equals(getKey())", "AudioUtil.isAudioSiteEnabled(getKey())",
                "isShortDramaSiteEnabled(getKey())", "isIntentTmdbPlayback()", "mAudioStageVisible"})
            assertTrue(exclusion, bind.contains(exclusion));
        String legacy = extractMethod(source, "private void bindTmdbData()");
        assertTrue(legacy.contains("mBinding.tmdbPhotos.setAdapter("));
        assertTrue(legacy.contains("mBinding.tmdbPosters.setAdapter("));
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
