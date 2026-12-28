package com.fongmi.android.tv.playback.vod;

import static org.junit.Assert.*;

import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.Flag;
import com.fongmi.android.tv.bean.Vod;

import org.junit.Test;

import java.net.UnknownHostException;
import java.util.List;

public class VodDetailRecoveryTest {
    @Test public void metadataAndEmptyFlagsNeverCountAsPlayback() {
        Vod movie = new Vod();
        assertFalse(VodDetailRecovery.prepareMedia(movie));
        Flag empty = new Flag();
        empty.getEpisodes().add(new Episode() { @Override public String getUrl() { return "  "; } });
        movie.setFlags(List.of(empty));
        assertFalse(VodDetailRecovery.prepareMedia(movie));
        Flag playable = new Flag();
        playable.getEpisodes().add(new Episode() { @Override public String getUrl() { return "selection"; } });
        movie.setFlags(List.of(empty, playable));
        assertTrue(VodDetailRecovery.prepareMedia(movie));
    }

    @Test public void resolutionFailuresAreNotDecoderErrors() {
        assertTrue(VodDetailRecovery.isDns(new RuntimeException(new UnknownHostException())));
        assertTrue(VodDetailRecovery.isDns("Max retries exceeded: NameResolutionError: Failed to resolve"));
        assertFalse(VodDetailRecovery.isDns(new IllegalArgumentException()));
    }

    @Test public void sameIdOnOtherSiteCanRecoverButWrongYearAndDuplicatesCannot() {
        var run = new VodDetailRecovery("title", "2024", "a", "42");
        assertFalse(run.offer(movie("a", "42", "title", "2024")));
        assertFalse(run.offer(movie("b", "42", "title 2", "2024")));
        assertFalse(run.offer(movie("b", "42", "title", "1988")));
        assertTrue(run.offer(movie("b", "42", "title", "2024")));
        assertFalse(run.offer(movie("b", "42", "title", "2024")));
        assertEquals("b", run.next().getSiteKey());
        assertNull(run.next());
        assertTrue(run.offer(movie("c", "42", "title", "")));
        assertEquals("c", run.next().getSiteKey());
        assertFalse(run.matches(movie("c", "42", "title", "1988")));
    }

    @Test public void boundedEvenWhenEveryProbeFails() {
        var run = new VodDetailRecovery("title", "", "a", "42");
        for (int i = 0; i < 20; i++) run.offer(movie("other", String.valueOf(i), "title", ""));
        for (int i = 0; i < 3; i++) assertNotNull(run.next());
        assertNull(run.next());
        assertTrue(run.exhausted());
    }

    @Test public void onlyMediaCodecSurfaceArgumentFailuresAreRecoverable() {
        IllegalArgumentException badSurface = new IllegalArgumentException();
        assertFalse(VodDetailRecovery.isCodecSurfaceFailure(badSurface));
        badSurface.setStackTrace(new StackTraceElement[]{
                new StackTraceElement("android.media.MediaCodec", "native_setSurface", null, -2)});
        assertTrue(VodDetailRecovery.isCodecSurfaceFailure(new RuntimeException(badSurface)));
        assertFalse(VodDetailRecovery.isCodecSurfaceFailure(new IllegalStateException()));
    }

    @Test public void noReplacementForExplicitEpisodeDisabledSwitchOrWrongDetail() {
        var run = new VodDetailRecovery("title", "", "a", "42");
        Vod candidate = movie("b", "1", "title", "2024");
        assertFalse(run.accepts(candidate, movie("b", "1", "other", "2024")));
        assertFalse(run.accepts(candidate, movie("b", "1", "title", "2023")));
        assertFalse(run.accepts(candidate, movie("b", "1", "title", "2024")));
        assertTrue(VodDetailRecovery.canSearch(true, true, "title", "", ""));
        assertFalse(VodDetailRecovery.canSearch(false, true, "title", "", ""));
        assertFalse(VodDetailRecovery.canSearch(true, false, "title", "", ""));
        assertFalse(VodDetailRecovery.canSearch(true, true, "title", "3", ""));
        assertFalse(VodDetailRecovery.canSearch(true, true, "title", "", "S1E1"));
    }

    @Test public void failedDetailThenValidAlternativeSkipsBlankFirstLineAndEpisode() {
        var run = new VodDetailRecovery("title", "2024", "a", "42");
        assertTrue(run.offer(movie("b", "42", "title", "2024")));
        assertTrue(run.offer(movie("c", "42", "title", "2024")));
        assertFalse(run.accepts(run.next(), movie("b", "42", "title", "2024")));
        Vod candidate = run.next();
        Vod detail = movie("c", "42", "title", "2024");
        Flag empty = new Flag();
        Flag good = new Flag();
        good.getEpisodes().add(new Episode() { @Override public String getUrl() { return "  "; } });
        good.getEpisodes().add(new Episode() { @Override public String getUrl() { return "opaque"; } });
        detail.setFlags(List.of(empty, good));
        assertTrue(run.accepts(candidate, detail));
        assertTrue(good == detail.getFlags().get(0));
        assertEquals("opaque", good.getEpisodes().get(0).getUrl());
        assertNull(run.next());
    }

    private static Vod movie(String site, String id, String name, String year) {
        return new Vod() {
            @Override public String getSiteKey() { return site; }
            @Override public String getId() { return id; }
            @Override public String getName() { return name; }
            @Override public String getYear() { return year; }
            @Override public boolean isAction() { return false; }
            @Override public boolean isFolder() { return false; }
            @Override public String getPlayId() { return ""; }
        };
    }
}
