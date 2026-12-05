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
        assertTrue(source.contains("mMetadataSession.showMatchDialog()"));
        assertFalse(block(source, "private void applyMetadataOverlay(DetailMetadata metadata)").contains("mVod.set"));
        assertFalse(block(source, "private void applyMetadataOverlay(DetailMetadata metadata)").contains("bindPage("));
        assertFalse(block(source, "private void applyMetadataOverlay(DetailMetadata metadata)").contains("setDetail("));
    }

    @Test public void existingHeaderRematchRoutesThroughChoiceAndRetainsLegacyTmdb() throws Exception {
        String source = Files.readString(Files.exists(Path.of(VIDEO)) ? Path.of(VIDEO) : Path.of("../" + VIDEO));
        String header = block(source, "public void onRematch()");
        assertTrue(header.contains("showMetadataRematchChoices()"));
        String choices = block(source, "private void showMetadataRematchChoices()");
        assertTrue(choices.indexOf("showMetadataMatch()") < choices.indexOf("showManualTmdbMatchDialog()"));
        assertTrue(choices.contains("showManualTmdbMatchDialog()"));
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

    @Test public void galleryUsesIndependentPhotoCallbackWithoutRefreshingPlaybackOrLegacyRails() throws Exception {
        String source = Files.readString(Files.exists(Path.of(VIDEO)) ? Path.of(VIDEO) : Path.of("../" + VIDEO));
        assertTrue(source.contains("new DetailMetadataSession(this, this::applyMetadataOverlay, this::applyMetadataPhotos)"));
        String photos = block(source, "private void applyMetadataPhotos(List<String> photos)");
        assertTrue(photos.contains("new ArrayList<>(photos)"));
        assertTrue(photos.contains("metadataEligible()"));
        assertTrue(photos.contains("mMetadataSession.isBound()"));
        assertTrue(photos.contains("updateMetadataGalleryActions()"));
        assertTrue(photos.contains("mMetadataGalleryDialog.setPhotos(mMetadataPhotos)"));
        assertTrue(photos.contains("dismissMetadataGallery()"));
        for (String forbidden : new String[]{"applyMetadataOverlay(", "setDetail(", "setText(", "updateVod(", "bindLoadedTmdbDetail(",
                "mVod.set", "mHistory", "mEpisode", "mFlag", "setArtwork(", "setMetadata(", "setTmdb(", "getPhotos(", "tmdbPhotos", "tmdbPosters"}) {
            assertFalse(forbidden, photos.contains(forbidden));
        }
        String show = block(source, "private void showMetadataGallery()");
        assertTrue(show.contains("metadataGalleryAvailable()"));
        assertTrue(show.contains("MetadataGalleryDialog.show(this, mMetadataPhotos)"));
        assertFalse(show.contains("mTmdbUIAdapter"));
    }

    @Test public void galleryActionUsesCurrentBoundPhotosAndVisibleHeaderHost() throws Exception {
        String source = Files.readString(Files.exists(Path.of(VIDEO)) ? Path.of(VIDEO) : Path.of("../" + VIDEO));
        String available = block(source, "private boolean metadataGalleryAvailable()");
        assertTrue(available.contains("metadataEligible()"));
        assertTrue(available.contains("mMetadataSession.isBound()"));
        assertTrue(available.contains("!mMetadataPhotos.isEmpty()"));
        assertFalse(available.contains("runtimeSourceOnly"));
        assertFalse(available.contains("mTmdbUIAdapter"));
        String actions = block(source, "private void updateMetadataGalleryActions()");
        assertTrue(actions.contains("isMetadataGalleryHostVisible(mBinding.actionRow)"));
        assertTrue(actions.contains("mMetadataGalleryButton.setVisibility"));
        assertTrue(actions.contains("mMetadataHeaderGalleryButton.setVisibility"));
        assertTrue(actions.contains("!nativeAction"));
        assertTrue(actions.contains("headerActionHost"));
        assertTrue(actions.contains("showNativeFallback"));
        assertTrue(actions.contains("!headerActionHost"));
        String init = block(source, "private void initMetadataGalleryAction()");
        assertTrue(init.contains("R.string.metadata_gallery_action"));
        assertTrue(init.contains("R.id.metadataGalleryAction"));
        assertTrue(init.contains("mBinding.actionRow.addView(mMetadataGalleryButton"));
        assertTrue("Gallery icon must fit the incumbent 48dp action height", init.contains("icon.setBounds(0, 0, ResUtil.dp2px(24), ResUtil.dp2px(24))"));
        String header = block(source, "private void initMetadataHeaderGalleryAction()");
        assertTrue(header.contains("R.id.tmdbActions"));
        assertTrue(header.contains("R.id.metadataGalleryAction"));
        assertTrue(header.contains("showMetadataGallery()"));
        assertTrue(block(source, "private void applySourceOnlyActionVisibility()").contains("updateMetadataGalleryActions()"));
        assertTrue(block(source, "private void setOriginalEnhancedActionVisibility(boolean hide)").contains("updateMetadataGalleryActions()"));
        assertTrue(block(source, "private void applyAudioPageMode(boolean visible)").contains("updateMetadataGalleryActions()"));
    }

    @Test public void galleryFallbackEscapesHiddenActionRowWithoutShowingTwoControls() throws Exception {
        String source = Files.readString(Files.exists(Path.of(VIDEO)) ? Path.of(VIDEO) : Path.of("../" + VIDEO));
        String actions = block(source, "private void updateMetadataGalleryActions()");
        assertTrue(actions.contains("moveNativeMetadataGalleryAction(showNativeFallback)"));
        assertTrue(actions.contains("available && !nativeAction && headerActionHost"));
        assertTrue(actions.contains("isMetadataGalleryHostVisible(mBinding.actionRow)"));
        assertTrue(actions.contains("isMetadataGalleryHostVisible(headerActions)"));
        assertTrue(actions.contains("isMetadataGalleryHostVisible(headerActionScroll)"));
        assertFalse("Gallery must not depend on the legacy rematch action being visible", actions.contains("findViewById(R.id.tmdbRematch).getVisibility()"));
        String move = block(source, "private void moveNativeMetadataGalleryAction(boolean fallback)");
        assertTrue(move.contains("(ViewGroup) mBinding.scroll.getChildAt(0)"));
        assertTrue(move.contains("mBinding.actionRow"));
        assertTrue(move.contains("parent.removeView(mMetadataGalleryButton)"));
        assertTrue(move.contains("target.addView(mMetadataGalleryButton"));
        assertTrue(move.contains("mMetadataGalleryActionRowParams"));
        assertFalse("Do not reveal unrelated actions", move.contains("setVisibility("));
        String host = block(source, "private boolean isMetadataGalleryHostVisible(View host)");
        assertTrue(host.contains("current.getVisibility() != View.VISIBLE"));
        assertTrue(host.contains("current.getParent()"));
        assertFalse("Do not move the metadata match control", move.contains("mMetadataMatchButton"));
        assertTrue(block(source, "private void hideTmdbHeader()").contains("updateMetadataGalleryActions()"));
    }

    @Test public void galleryClearsImmediatelyOnResetAndNewIntentAndDismissesOnStopDestroy() throws Exception {
        String source = Files.readString(Files.exists(Path.of(VIDEO)) ? Path.of(VIDEO) : Path.of("../" + VIDEO));
        String reset = block(source, "private void resetMetadata()");
        assertTrue(reset.contains("clearMetadataGallery()"));
        String clear = block(source, "private void clearMetadataGallery()");
        assertTrue(clear.contains("mMetadataPhotos = List.of()"));
        assertTrue(clear.contains("dismissMetadataGallery()"));
        assertTrue(clear.contains("updateMetadataGalleryActions()"));
        String intent = block(source, "protected void onNewIntent(Intent intent)");
        assertTrue(intent.indexOf("clearMetadataGallery()") >= 0);
        assertTrue(intent.indexOf("clearMetadataGallery()") < intent.indexOf("return;"));
        assertTrue(block(source, "protected void onStop()").contains("dismissMetadataGallery()"));
        assertTrue(block(source, "protected void onDestroy()").contains("dismissMetadataGallery()"));
        String dismiss = block(source, "private void dismissMetadataGallery()");
        assertTrue(dismiss.contains("mMetadataGalleryDialog.dismiss()"));
        assertTrue(dismiss.contains("mMetadataGalleryDialog = null"));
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
