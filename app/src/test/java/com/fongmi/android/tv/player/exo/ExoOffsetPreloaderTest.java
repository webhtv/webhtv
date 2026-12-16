package com.fongmi.android.tv.player.exo;

import androidx.media3.common.PlaybackException;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class ExoOffsetPreloaderTest {
    @Test public void offsetReuseRequiresTheExactMediaPeriodStart() {
        assertTrue(ExoOffsetPreloader.shouldReuseExistingSlot("https://media/a", "https://media/a", 1000, 1000, 90000, 90000));
        assertFalse("even a 1ms offset change needs a different MediaPeriod", ExoOffsetPreloader.shouldReuseExistingSlot("https://media/a", "https://media/a", 1000, 1000, 90000, 90001));
        assertFalse(ExoOffsetPreloader.shouldReuseExistingSlot("https://media/a", "https://media/b", 1000, 1000, 90000, 90000));
    }
    @Test public void tenSecondBufferStopsLoadingOnlyAtItsTarget() {
        assertFalse(ExoOffsetPreloader.hasReachedBufferTarget(9999999, 10000000));
        assertTrue(ExoOffsetPreloader.hasReachedBufferTarget(10000000, 10000000));
        assertTrue(ExoOffsetPreloader.hasReachedBufferTarget(11200000, 10000000));
        assertFalse(ExoOffsetPreloader.hasReachedBufferTarget(10000000, 0));
    }
    @Test public void requestedPreloadCannotGrowPastTenSeconds() {
        assertEquals(10000, ExoOffsetPreloader.normalizeTargetMs(120000));
        assertEquals(10000, ExoOffsetPreloader.normalizeTargetMs(Long.MAX_VALUE));
        assertEquals(10000, ExoOffsetPreloader.normalizeTargetMs(-1));
        assertEquals(5000, ExoOffsetPreloader.normalizeTargetMs(1));
    }
    @Test public void decoderFailuresMustNotTriggerUrlRefresh() {
        assertFalse(ExoOffsetPreloader.isRecoverableOffsetPreloadError(new PlaybackException("codec", null, PlaybackException.ERROR_CODE_DECODING_FAILED)));
        assertTrue(ExoOffsetPreloader.isRecoverableOffsetPreloadError(new PlaybackException("expired URL", null, PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS)));
    }
    @Test public void openingOffsetClampsToEpisodeDurationAndTargetStopsAtTenSeconds() {
        assertEquals(0, NextEpisodePreload.offsetStartMs(0, 2_724_970));
        assertEquals(91_644, NextEpisodePreload.offsetStartMs(91_644, 2_724_970));
        assertEquals(99_999, NextEpisodePreload.offsetStartMs(150_000, 100_000));
        assertEquals(10_000, NextEpisodePreload.offsetTargetMs(2_724_970, 91_644));
        assertEquals(10_000, NextEpisodePreload.offsetTargetMs(272_000, 262_000));
        assertEquals(8_356, NextEpisodePreload.offsetTargetMs(100_000, 91_644));
        assertEquals(0, NextEpisodePreload.offsetTargetMs(100_000, 100_000));
    }
    @Test public void endingSkipCutoverBoundaryTriggersOnlyAfterEndingOffset() {
        assertFalse(NextEpisodePreload.shouldAdvanceBeforeDurationEnd(2_579_000, 2_724_970, 145_000));
        assertTrue(NextEpisodePreload.shouldAdvanceBeforeDurationEnd(2_579_970, 2_724_970, 145_000));
        assertTrue(NextEpisodePreload.shouldAdvanceBeforeDurationEnd(2_580_000, 2_724_970, 145_000));
    }
}
