package com.fongmi.android.tv.playback.vod;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class VodArtworkStateTest {

    @Test
    public void defaultsToTheSuppliedFallback() {
        VodArtworkState state = new VodArtworkState();

        assertEquals("poster", state.get("episode-1", "poster"));
        assertEquals("updated-poster", state.get("episode-1", "updated-poster"));
        assertEquals("", state.get("episode-1", ""));
    }

    @Test
    public void normalizesNullFallbackToEmpty() {
        VodArtworkState state = new VodArtworkState();

        assertEquals("", state.get("episode-1", null));
        state.set("episode-1", "artwork");
        assertEquals("", state.get("episode-2", null));
    }

    @Test
    public void returnsArtworkForAnEqualNonemptyKey() {
        VodArtworkState state = new VodArtworkState();
        state.set("episode-1", "artwork");

        assertEquals("artwork", state.get(new String("episode-1"), "poster"));
        assertEquals("artwork", state.get("episode-1", null));
    }

    @Test
    public void fallsBackForANonmatchingKeyWithoutConsumingArtwork() {
        VodArtworkState state = new VodArtworkState();
        state.set("episode-1", "artwork");

        assertEquals("poster", state.get("episode-2", "poster"));
        assertEquals("artwork", state.get("episode-1", "poster"));
    }

    @Test
    public void nullAndEmptyRequestedKeysNeverMatch() {
        VodArtworkState state = new VodArtworkState();
        state.set("episode-1", "artwork");

        assertEquals("poster", state.get(null, "poster"));
        assertEquals("poster", state.get("", "poster"));
        assertEquals("", state.get(null, null));
        assertEquals("", state.get("", null));
    }

    @Test
    public void nullStoredKeyReplacesThePreviousOverrideWithoutMatching() {
        VodArtworkState state = new VodArtworkState();
        state.set("episode-1", "artwork");
        state.set(null, "replacement");

        assertEquals("poster", state.get(null, "poster"));
        assertEquals("poster", state.get("episode-1", "poster"));
        assertEquals("", state.get(null, null));
    }

    @Test
    public void emptyStoredKeyReplacesThePreviousOverrideWithoutMatching() {
        VodArtworkState state = new VodArtworkState();
        state.set("episode-1", "artwork");
        state.set("", "replacement");

        assertEquals("poster", state.get("", "poster"));
        assertEquals("poster", state.get("episode-1", "poster"));
        assertEquals("", state.get("", null));
    }

    @Test
    public void nullArtworkReplacesThePreviousOverride() {
        VodArtworkState state = new VodArtworkState();
        state.set("episode-1", "artwork");
        state.set("episode-1", null);

        assertEquals("poster", state.get("episode-1", "poster"));
        assertEquals("", state.get("episode-1", null));
    }

    @Test
    public void emptyArtworkReplacesThePreviousOverride() {
        VodArtworkState state = new VodArtworkState();
        state.set("episode-1", "artwork");
        state.set("episode-1", "");

        assertEquals("poster", state.get("episode-1", "poster"));
        assertEquals("", state.get("episode-1", null));
    }

    @Test
    public void clearRemovesArtworkAndAllowsANewOverride() {
        VodArtworkState state = new VodArtworkState();
        state.set("episode-1", "artwork");
        state.clear();

        assertEquals("poster", state.get("episode-1", "poster"));
        assertEquals("", state.get("episode-1", null));
        state.clear();
        assertEquals("poster", state.get("episode-1", "poster"));
        state.set("episode-1", "new-artwork");
        assertEquals("new-artwork", state.get("episode-1", "poster"));
    }

    @Test
    public void sameKeyReplacesThePreviousArtwork() {
        VodArtworkState state = new VodArtworkState();
        state.set("episode-1", "artwork");
        state.set("episode-1", "replacement");

        assertEquals("replacement", state.get("episode-1", "poster"));
    }

    @Test
    public void switchingKeysDoesNotRetainTheOldArtwork() {
        VodArtworkState state = new VodArtworkState();
        state.set("episode-1", "artwork");
        state.set("episode-2", "replacement");

        assertEquals("poster", state.get("episode-1", "poster"));
        assertEquals("replacement", state.get("episode-2", "poster"));
    }
}
