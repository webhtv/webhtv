package com.fongmi.android.tv.metadata;

import java.util.Locale;

public final class MetadataCommentRating {
    private final double score;

    private MetadataCommentRating(double score) {
        this.score = score;
    }

    public static MetadataCommentRating of(double rating, int scale) {
        if ((scale != 5 && scale != 10) || Double.isNaN(rating) || Double.isInfinite(rating)
                || rating <= 0 || rating > scale) return new MetadataCommentRating(0);
        return new MetadataCommentRating(rating / scale * 10);
    }

    public boolean isRated() { return score > 0; }

    public int halfStars() { return isRated() ? Math.max(1, (int) Math.round(score)) : 0; }

    public double scoreOutOfTen() { return score; }

    public String scoreText() { return String.format(Locale.ROOT, "%.1f", score); }
}
