package com.fongmi.android.tv.ui.audio;

import static org.junit.Assert.*;

import android.app.Activity;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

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

    @Test public void acceptedStartupRefreshesMiniOnlyAfterANewPlaybackTrace() throws Exception {
        String source = mobileVideoSource();
        String start = method(source, "protected void startPlayer(String key, Result result, boolean useParse, long timeout,");
        int dispatch = start.indexOf("super.startPlayer(");
        int refresh = start.indexOf("updateAudioMiniPlayer();");
        assertTrue("startup must retire legacy state after the synchronous player dispatch", refresh > dispatch);
        assertTrue("same-key rejected playback must not masquerade as a new session",
                start.contains("getPlaybackTraceId()") && start.contains("TextUtils.equals("));
        String update = method(source, "private void updateAudioMiniPlayer()");
        assertTrue("metadata callbacks must check service and current ownership before retiring old mini",
                update.contains("service() != null") && update.contains("isOwner()")
                        && update.contains("AudioMiniPlayer.isActive()")
                        && update.contains("AudioMiniPlayer.deactivateForFull(service())"));
    }

    @Test public void notificationExpansionGuardPrecedesAllNewPlaybackInvalidation() throws Exception {
        String source = mobileVideoSource();
        String intent = method(source, "protected void onNewIntent(Intent intent)");
        int reorder = intent.indexOf("Intent.FLAG_ACTIVITY_REORDER_TO_FRONT");
        int invalidate = intent.indexOf("invalidateShortDramaQueue(");
        assertTrue("only a live mini owner may bypass stale notification extras",
                reorder >= 0 && intent.substring(0, invalidate).contains("mAudioMiniMode")
                        && intent.substring(0, invalidate).contains("miniTrack() != null"));
        assertTrue("notification expansion must return before request and queue invalidation",
                intent.indexOf("return;", reorder) < invalidate);
        assertTrue("genuine requests still compare both site and item and reset playback ownership",
                intent.contains("id.equals(oldId) && key.equals(oldKey)")
                        && intent.contains("resetPlaybackOwnership();"));
        int expand = source.indexOf("public void miniExpand(Activity host)");
        assertFalse("ordinary Video launchers must not use notification reorder flags",
                source.substring(0, source.indexOf("protected void onNewIntent(Intent intent)")).contains("Intent.FLAG_ACTIVITY_REORDER_TO_FRONT"));
        assertTrue(source.indexOf("Intent.FLAG_ACTIVITY_REORDER_TO_FRONT", expand) > expand);
    }

    private static String mobileVideoSource() throws Exception {
        Path relative = Path.of("src", "mobile", "java", "com", "fongmi", "android", "tv", "ui", "activity", "VideoActivity.java");
        for (Path root = Path.of("").toAbsolutePath(); root != null; root = root.getParent()) {
            for (Path candidate : new Path[]{root.resolve(relative), root.resolve("app").resolve(relative)}) {
                if (Files.isRegularFile(candidate)) return Files.readString(candidate, StandardCharsets.UTF_8);
            }
        }
        throw new IllegalStateException("mobile VideoActivity source not found");
    }

    private static String method(String source, String signature) {
        int start = source.indexOf(signature);
        assertTrue("method missing: " + signature, start >= 0);
        int braces = 1, end = source.indexOf('{', start) + 1;
        for (; braces != 0 && end < source.length(); end++) {
            if (source.charAt(end) == '{') braces++;
            else if (source.charAt(end) == '}') braces--;
        }
        return source.substring(start, end);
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
