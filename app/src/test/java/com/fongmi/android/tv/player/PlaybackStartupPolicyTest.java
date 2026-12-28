package com.fongmi.android.tv.player;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class PlaybackStartupPolicyTest {

    @Test
    public void recognizesVideoHistoryButNotLiveUrlsOrMissingKeys() {
        assertEquals(true, PlaybackStartupPolicy.isVodRequest("site@@@episode@@@1"));
        assertEquals(false, PlaybackStartupPolicy.isVodRequest("https://example.test/stream.m3u8"));
        assertEquals(false, PlaybackStartupPolicy.isVodRequest(null));
    }

    @Test
    public void networkVodGetsOneMinutePerPrepareIncludingDecodeRetry() {
        assertEquals(60_000L, PlaybackStartupPolicy.prepareTimeoutMs(15_000L, true, "https"));
        assertEquals(60_000L, PlaybackStartupPolicy.prepareTimeoutMs(15_000L, true, "HTTP"));
    }

    @Test
    public void keepsLiveCustomLocalAndSpecialPreparationTimeouts() {
        assertEquals(30_000L, PlaybackStartupPolicy.prepareTimeoutMs(30_000L, true, "https"));
        assertEquals(120_000L, PlaybackStartupPolicy.prepareTimeoutMs(120_000L, true, "http"));
        assertEquals(-1L, PlaybackStartupPolicy.prepareTimeoutMs(-1L, true, "https"));
        assertEquals(15_000L, PlaybackStartupPolicy.prepareTimeoutMs(15_000L, false, "https"));
        assertEquals(15_000L, PlaybackStartupPolicy.prepareTimeoutMs(15_000L, true, "file"));
        assertEquals(15_000L, PlaybackStartupPolicy.prepareTimeoutMs(15_000L, true, null));
    }

    @Test
    public void exoVideoWaitsForRenderedFirstFrameEvent() {
        assertEquals(PlaybackStartupPolicy.Completion.NONE, PlaybackStartupPolicy.resolve(true, false, true, true));
    }

    @Test
    public void mpvVideoRequiresFrameEvidenceInAdditionToReady() {
        assertEquals(PlaybackStartupPolicy.Completion.NONE, PlaybackStartupPolicy.resolve(true, false, true, true));
        assertEquals(PlaybackStartupPolicy.Completion.FIRST_FRAME, PlaybackStartupPolicy.resolve(true, true, true, true));
    }

    @Test
    public void readyAudioWithoutVideoIsPlayable() {
        assertEquals(PlaybackStartupPolicy.Completion.AUDIO_PLAYABLE, PlaybackStartupPolicy.resolve(true, false, false, true));
        assertEquals(PlaybackStartupPolicy.Completion.AUDIO_PLAYABLE, PlaybackStartupPolicy.resolve(true, true, false, true));
    }

    @Test
    public void tracksDoNotCompleteStartupBeforeReady() {
        assertEquals(PlaybackStartupPolicy.Completion.NONE, PlaybackStartupPolicy.resolve(false, true, true, true));
        assertEquals(PlaybackStartupPolicy.Completion.NONE, PlaybackStartupPolicy.resolve(false, false, false, true));
    }
}
