package com.fongmi.android.tv.metadata;

import org.junit.Test;
import static org.junit.Assert.*;

public class MetadataCommentRatingTest {
    @Test public void fivePointScaleNormalizesToTen() {
        MetadataCommentRating rating = MetadataCommentRating.of(1, 5);
        assertTrue(rating.isRated());
        assertEquals(2, rating.halfStars());
        assertEquals(2.0, rating.scoreOutOfTen(), 0.0);
        assertEquals("2.0", rating.scoreText());
    }

    @Test public void eightOutOfTenHasFourStars() {
        MetadataCommentRating rating = MetadataCommentRating.of(8, 10);
        assertEquals(8, rating.halfStars());
        assertEquals("8.0", rating.scoreText());
    }

    @Test public void halfStarsUseNearestHalfWithoutRoundingScoreToStars() {
        assertEquals(7, MetadataCommentRating.of(3.5, 5).halfStars());
        MetadataCommentRating rating = MetadataCommentRating.of(8.5, 10);
        assertEquals(9, rating.halfStars());
        assertEquals("8.5", rating.scoreText());
        assertEquals(8, MetadataCommentRating.of(8.49, 10).halfStars());
    }

    @Test public void endpointsAreUnratedAndFiveStars() {
        assertFalse(MetadataCommentRating.of(0, 5).isRated());
        assertEquals(0, MetadataCommentRating.of(0, 10).halfStars());
        assertEquals(10, MetadataCommentRating.of(5, 5).halfStars());
        assertEquals("10.0", MetadataCommentRating.of(10, 10).scoreText());
    }

    @Test public void invalidValuesAreUnratedRatherThanClamped() {
        for (double value : new double[]{-1, 10.01, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
            MetadataCommentRating rating = MetadataCommentRating.of(value, 10);
            assertFalse(rating.isRated());
            assertEquals(0, rating.halfStars());
        }
        assertFalse(MetadataCommentRating.of(5.01, 5).isRated());
        for (int scale : new int[]{-1, 0, 1, 7, 100}) assertFalse(MetadataCommentRating.of(1, scale).isRated());
    }

    @Test public void positiveSubHalfRatingNeverLooksLikeUnrated() {
        MetadataCommentRating rating = MetadataCommentRating.of(0.1, 10);
        assertTrue(rating.isRated());
        assertEquals(1, rating.halfStars());
        assertEquals("0.1", rating.scoreText());
    }

    @Test public void decimalFormattingIsStableAcrossDefaultLocales() {
        java.util.Locale original = java.util.Locale.getDefault();
        try {
            java.util.Locale.setDefault(java.util.Locale.GERMANY);
            assertEquals("7.3", MetadataCommentRating.of(7.25, 10).scoreText());
        } finally {
            java.util.Locale.setDefault(original);
        }
    }
    @Test public void ratingMarginsResolveBeforeLinearLayoutMeasures() throws Exception {
        java.nio.file.Path source = java.nio.file.Path.of("src/main/java/com/fongmi/android/tv/ui/custom/MetadataCommentRatingView.java");
        if (!java.nio.file.Files.exists(source)) source = java.nio.file.Path.of("app").resolve(source);
        String text = java.nio.file.Files.readString(source);
        int start = text.indexOf("params.setMarginStart(rated && !stack ? dp(8) : 0)");
        int end = text.indexOf("params.setMarginEnd(0)", start);
        int resolve = text.indexOf("params.resolveLayoutDirection(getLayoutDirection())", start);
        int measure = text.indexOf("super.onMeasure(widthMeasureSpec, heightMeasureSpec)", start);
        assertTrue("Both relative margins must be reset", start >= 0 && end > start);
        assertTrue("Physical margins must resolve before LinearLayout consumes them", resolve > end && measure > resolve);
        assertTrue("Stacked layout must preserve the 8dp star/score gap", text.contains("params.topMargin = rated && stack ? dp(8) : 0"));
    }
}
