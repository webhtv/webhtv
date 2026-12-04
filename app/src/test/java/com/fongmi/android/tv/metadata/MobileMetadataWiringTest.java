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
