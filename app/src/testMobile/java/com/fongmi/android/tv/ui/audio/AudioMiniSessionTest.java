package com.fongmi.android.tv.ui.audio;

import static org.junit.Assert.*;

import android.app.Activity;

import org.junit.Test;

public class AudioMiniSessionTest {
    private static final class Song implements AudioMiniSession.Owner {
        boolean available = true;
        int calls;
        public AudioMiniSession.Track miniTrack() { return available ? new AudioMiniSession.Track("Song", "Artist", "", true, false, true) : null; }
        public void miniToggle() { calls++; }
        public void miniPrevious() { calls++; }
        public void miniNext() { calls++; }
        public void miniClose() { calls++; }
        public void miniExpand(Activity host) { calls++; }
    }

    @Test public void oldControlsCannotStopReplacementOrClearItsSession() {
        AudioMiniSession session = new AudioMiniSession();
        Song old = new Song(), next = new Song();
        session.show(old);
        session.show(next);
        session.act(old, AudioMiniSession.Owner::miniClose);
        session.clear(old);
        assertSame(next, session.owner());
        assertEquals(0, old.calls);
        session.act(next, AudioMiniSession.Owner::miniToggle);
        assertEquals(1, next.calls);
    }

    @Test public void releaseOrLossOfOwnershipDisablesAllControls() {
        AudioMiniSession session = new AudioMiniSession();
        Song song = new Song();
        session.show(song);
        song.available = false;
        session.act(song, AudioMiniSession.Owner::miniNext);
        assertEquals(0, song.calls);
        session.clear(song);
        assertNull(session.owner());
    }

    @Test public void pausingOlderBrowserCannotUnsubscribeTheFrontBrowser() {
        AudioMiniSession session = new AudioMiniSession();
        int[] calls = {0, 0};
        Runnable first = () -> calls[0]++, second = () -> calls[1]++;
        session.listen(first);
        session.listen(second);
        session.unlisten(first);
        Song song = new Song();
        session.show(song);
        session.changed(song);
        session.clear(song);
        assertArrayEquals(new int[]{1, 4}, calls);
        session.unlisten(second);
        session.show(song);
        assertEquals(4, calls[1]);
    }
}
