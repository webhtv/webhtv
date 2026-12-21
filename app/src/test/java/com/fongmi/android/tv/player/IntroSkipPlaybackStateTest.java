package com.fongmi.android.tv.player;

import com.fongmi.android.tv.service.IntroSkipService;
import com.fongmi.android.tv.service.IntroSkipService.Segment;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class IntroSkipPlaybackStateTest {

    @Test
    public void cancelingConfirmationAllowsTheSameSegmentToBeAskedAgain() {
        IntroSkipPlayback playback = new IntroSkipPlayback();
        Segment segment = segment();

        assertTrue(playback.beginConfirmation(segment));
        assertTrue(playback.isConfirmationPending(segment));

        playback.cancelConfirmation(segment);

        assertFalse(playback.isSegmentHandled(segment));
        assertFalse(playback.isConfirmationPending(segment));
        assertTrue(playback.beginConfirmation(segment));
    }

    @Test
    public void oneConfirmationLeaseIsSharedByAllPagesUsingTheSamePlaybackSession() {
        Object session = new Object();
        IntroSkipPlayback first = new IntroSkipPlayback();
        IntroSkipPlayback second = new IntroSkipPlayback();
        Segment segment = segment();

        assertTrue(first.beginConfirmation(session, segment));
        assertTrue("同一播放会话已有确认框时，后续页面必须等待", second.hasConfirmation(session));
        assertFalse("另一个播放页不能为同一会话再弹一个框", second.beginConfirmation(session, segment));

        first.cancelConfirmation(segment);

        assertFalse(first.hasConfirmation(session));
        assertTrue("前一个框关闭后，当前页面仍可重新询问", second.beginConfirmation(session, segment));
        second.reset();
        assertFalse(second.hasConfirmation(session));
    }

    @Test
    public void decliningConfirmationHandlesSegmentUntilReset() {
        IntroSkipPlayback playback = new IntroSkipPlayback();
        Segment segment = segment();

        assertTrue(playback.beginConfirmation(segment));
        playback.declineConfirmation(segment);

        assertTrue(playback.isSegmentHandled(segment));
        assertFalse(playback.isConfirmationPending(segment));
        assertFalse("本集内拒绝后不能再次询问同一片段", playback.beginConfirmation(segment));

        playback.reset();
        assertFalse(playback.isSegmentHandled(segment));
        assertTrue("换集 reset 后应允许再次询问", playback.beginConfirmation(segment));
    }

    @Test
    public void completingConfirmationMarksOnlyThatStableSegmentHandled() {
        IntroSkipPlayback playback = new IntroSkipPlayback();
        Segment segment = segment();

        assertTrue(playback.beginConfirmation(segment));
        playback.completeConfirmation(segment);

        assertTrue(playback.isSegmentHandled(segment));
        assertFalse(playback.isConfirmationPending(segment));
        assertFalse(playback.beginConfirmation(segment));
    }

    @Test
    public void unknownTrailingEndCannotAdvanceBeforeDurationIsKnown() {
        Segment segment = IntroSkipService.parseTheIntroDb(
                "{\"credits\":[{\"start_ms\":1380000,\"end_ms\":null}]}", 0)
                .getEndings().get(0);

        assertFalse(IntroSkipPlayback.endsWithFile(segment, 0));
        assertTrue(IntroSkipPlayback.endsWithFile(segment, 1_500_000));
    }

    /**
     * 两家 provider 的同类片段不得共享一次性状态。
     *
     * <p>别名归一（credits→outro）只该消解同一家内部的字段名差异。若跨 provider 也折进同一个
     * id，两家对片尾给出的不同边界就共享 {@code skipped}：服务层按时间轴判为两段而各自保留时，
     * 跳过其中一段会让另一段被 {@code isSegmentHandled} 永久吞掉，用户再也跳不到真正的片尾。
     */
    @Test
    public void differentProvidersDoNotShareSegmentIdentity() {
        IntroSkipPlayback playback = new IntroSkipPlayback();
        Segment theIntroDb = IntroSkipService.parseTheIntroDb(
                "{\"duration_ms\":2700000,\"credits\":[{\"start_ms\":2640000,\"end_ms\":2695000}]}", 2_700_000)
                .getEndings().get(0);
        Segment introDb = IntroSkipService.parseIntroDb(
                "{\"duration_ms\":2700000,\"outro\":{\"start_ms\":2500000,\"end_ms\":2560000}}", 2_700_000)
                .getEndings().get(0);

        playback.beginConfirmation(theIntroDb);
        playback.completeConfirmation(theIntroDb);

        assertTrue(playback.isSegmentHandled(theIntroDb));
        assertFalse("另一家 provider 的片尾不能被连带标记为已处理", playback.isSegmentHandled(introDb));
    }

    /**
     * 片中段（片内广告）永远是有界 seek：它就算贴着文件结尾，跳过也不等于「本集看完」。
     */
    @Test
    public void midRollAdvertisementNeverCountsAsEndingTheEpisode() {
        Segment ad = IntroSkipService.parseTodb(
                "{\"items\":[{\"version_id\":1,\"version_runtime\":1500,\"marker\":["
                        + "{\"marker_id\":2,\"marker_type\":\"advertisement\",\"time_start\":1300,\"time_end\":1499}]}]}",
                1_500_000)
                .getMiddles().get(0);

        assertFalse(IntroSkipPlayback.endsWithFile(ad, 1_500_000));
    }

    @Test
    public void postCreditsReachingFileEndCountsAsEndingTheEpisode() {
        Segment post = IntroSkipService.parseIntroDb(
                "{\"post_credits\":{\"start_ms\":1380000,\"end_ms\":1499000}}", 1_500_000)
                .getEndings().get(0);

        assertTrue(IntroSkipPlayback.endsWithFile(post, 1_500_000));
    }

    @Test
    public void preloadEndingUsesOnlyEndingSegmentsThatEndWithFile() {
        var openOutro = IntroSkipService.parseTodb(
                "{\"items\":[{\"version_id\":1,\"version_runtime\":2985,\"marker\":["
                        + "{\"marker_id\":1,\"marker_type\":\"outro\",\"time_start\":2832,\"time_end\":2985}]}]}",
                2_985_600);
        assertEquals(153_600L, IntroSkipPlayback.preloadEndingMsForPlan(openOutro, 2_985_600L, 0L, seg -> true, seg -> false));
        assertEquals(0L, IntroSkipPlayback.preloadEndingMsForPlan(openOutro, 2_985_600L, 0L, seg -> true, seg -> true));
        var boundedOutro = IntroSkipService.parseTheIntroDb(
                "{\"tmdb_id\":1,\"type\":\"tv\",\"credits\":[{\"start_ms\":2500000,\"end_ms\":2600000}]}",
                2_900_000);
        assertEquals(0L, IntroSkipPlayback.preloadEndingMsForPlan(boundedOutro, 2_900_000L, 0L, seg -> true, seg -> false));
    }

    @Test
    public void cachedOpeningLookupReturnsStartPointOnlyForStartAnchoredIntro() {
        var introAtStart = IntroSkipService.parseTodb(
                "{\"items\":[{\"version_id\":1,\"version_runtime\":2756,\"marker\":["
                        + "{\"marker_id\":1,\"marker_type\":\"intro\",\"time_start\":0,\"time_end\":133}]}]}",
                0);
        assertEquals(133_000L, IntroSkipPlayback.openingOffsetMsForPlan(introAtStart, seg -> true));
        var coldOpenIntro = IntroSkipService.parseIntroDb(
                "{\"intro\":{\"start_sec\":300,\"end_sec\":390}}", 0);
        assertEquals(0L, IntroSkipPlayback.openingOffsetMsForPlan(coldOpenIntro, seg -> true));
    }

    @Test
    public void durationAwareCacheCheckOnlyAllowsPreloadRefreshWhenDurationIsMissing() {
        assertFalse(IntroSkipService.hasDurationAwareCache(0L, 2_835_400L));
        assertTrue(IntroSkipService.hasDurationAwareCache(2_835_400L, 2_835_400L));
        assertTrue(IntroSkipService.hasDurationAwareCache(0L, 0L));
    }

    private static Segment segment() {
        return IntroSkipService.parseTheIntroDb(
                "{\"intro\":[{\"start_ms\":0,\"end_ms\":45000}]}", 2_700_000)
                .getOpenings().get(0);
    }
}
