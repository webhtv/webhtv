package com.fongmi.android.tv.player.exo;

import androidx.media3.common.C;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Timeline;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.LoadControl;
import androidx.media3.exoplayer.analytics.PlayerId;
import androidx.media3.exoplayer.source.MediaSource;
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
    @Test public void openingBeyondFiftySecondsAllowedByPreloadLoadControl() {
        ExoOffsetPreloader.OffsetPreloadLoadControl wrapped =
                (ExoOffsetPreloader.OffsetPreloadLoadControl) ExoOffsetPreloader.withBoundedOffsetPreloading(new DefaultLoadControl());
        wrapped.beginOffsetWindow(91_600_000L, 10_000_000L);
        wrapped.onPrepared(PlayerId.PRELOAD);
        LoadControl.Parameters atOffset = new LoadControl.Parameters(
                PlayerId.PRELOAD, Timeline.EMPTY, new MediaSource.MediaPeriodId(new Object()),
                0L, 91_600_000L, 1f, false, false, C.TIME_UNSET, C.TIME_UNSET);
        assertTrue("PRELOAD must continue loading at 91.6s opening offset (> 50s DefaultLoadControl maxBufferMs)",
                wrapped.shouldContinueLoading(atOffset));
        LoadControl.Parameters atTarget = new LoadControl.Parameters(
                PlayerId.PRELOAD, Timeline.EMPTY, new MediaSource.MediaPeriodId(new Object()),
                0L, 101_600_000L, 1f, false, false, C.TIME_UNSET, C.TIME_UNSET);
        assertFalse("PRELOAD must stop after exactly 10s relative to 91.6s offset",
                wrapped.shouldContinueLoading(atTarget));
        wrapped.endOffsetWindow();
        wrapped.onReleased(PlayerId.PRELOAD);
    }
    @Test public void preloadWindowWorksForSixtyAndNinetyOneSecondOpeningOffsets() {
        assertFalse(ExoOffsetPreloader.withinOpeningOffsetPreloadWindow(60_000, 9_999_000, 10_000_000, false));
        assertTrue(ExoOffsetPreloader.withinOpeningOffsetPreloadWindow(60_000, 10_000_000, 10_000_000, false));
        assertTrue(ExoOffsetPreloader.withinOpeningOffsetPreloadWindow(91_644, 10_000_000, 10_000_000, false));
        assertFalse(ExoOffsetPreloader.withinOpeningOffsetPreloadWindow(-1, 10_000_000, 10_000_000, false));
    }
    @Test public void completeSourceBeforeTenSecondsIsReadyWithoutClaimingTenSecondsBuffered() {
        assertTrue(ExoOffsetPreloader.isPreloadBufferTargetSatisfied(0, 10_000_000, true));
        assertFalse(ExoOffsetPreloader.isPreloadBufferTargetSatisfied(0, 10_000_000, false));
    }
    @Test public void offsetPreloadMustYieldAtSixtyFourMegabytesOrMemoryPressure() {
        assertTrue(ExoOffsetPreloader.shouldContinuePreloadBytes(63_999_999, 64_000_000, false));
        assertFalse(ExoOffsetPreloader.shouldContinuePreloadBytes(64_000_000, 64_000_000, false));
        assertFalse(ExoOffsetPreloader.shouldContinuePreloadBytes(100, 64_000_000, true));
    }
    @Test public void selectedBitrateBoundsByteBudgetNearTenSeconds() {
        assertEquals(512 * 1024, ExoOffsetPreloader.estimatedOffsetPreloadByteBudget(100_000, 10_000_000));
        assertEquals(18_750_000, ExoOffsetPreloader.estimatedOffsetPreloadByteBudget(12_000_000, 10_000_000));
        assertEquals(2 * 1024 * 1024, ExoOffsetPreloader.estimatedOffsetPreloadByteBudget(0, 10_000_000));
        assertEquals(64 * 1024 * 1024, ExoOffsetPreloader.estimatedOffsetPreloadByteBudget(1_000_000_000, 10_000_000));
    }
    @Test public void unboundedUnknownPreloadDoesNotGrowPastTwoMegabytes() {
        assertEquals(2 * 1024 * 1024, ExoOffsetPreloader.estimatedOffsetPreloadByteBudget(-1, 10_000_000));
    }
}
