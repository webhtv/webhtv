package com.fongmi.android.tv.playback.vod;

public final class VodArtworkState {

    private String episodeKey;
    private String artwork;

    public void clear() {
        episodeKey = null;
        artwork = null;
    }

    public void set(String episodeKey, String artwork) {
        this.episodeKey = episodeKey;
        this.artwork = artwork;
    }

    public String get(String episodeKey, String fallback) {
        if (episodeKey != null && !episodeKey.isEmpty() && episodeKey.equals(this.episodeKey)
                && artwork != null && !artwork.isEmpty()) return artwork;
        return fallback == null ? "" : fallback;
    }
}
