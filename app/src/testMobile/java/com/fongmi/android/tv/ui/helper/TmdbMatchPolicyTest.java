package com.fongmi.android.tv.ui.helper;

import com.fongmi.android.tv.bean.TmdbItem;
import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.Flag;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.ui.helper.TmdbMatchPolicy.SourceEpisodeEvidence;
import com.fongmi.android.tv.ui.helper.TmdbMatchPolicy.SourceKind;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class TmdbMatchPolicyTest {

    @Test
    public void plainTitlePrefersRootSeriesOverSplitSeasonVariant() {
        JsonObject root = detail("凡人修仙传", "凡人修仙传");
        JsonObject split = detail("凡人修仙传", "凡人修仙传（分季）");

        int rootScore = TmdbMatchPolicy.splitSeasonDetailScore("凡人修仙传", root);
        int splitScore = TmdbMatchPolicy.splitSeasonDetailScore("凡人修仙传", split);

        assertTrue("plain source title should boost the non-split TMDB entry", rootScore > 0);
        assertTrue("plain source title should penalize TMDB split-season duplicates", splitScore < 0);
        assertTrue("root series must outrank split-season duplicates", rootScore - splitScore >= 300);
        assertTrue(TmdbMatchPolicy.isUnwantedSplitSeasonVariant("凡人修仙传", split));
    }

    @Test
    public void explicitSeasonSourceDoesNotPenalizeSplitSeasonVariant() {
        JsonObject split = detail("凡人修仙传", "凡人修仙传（分季）");

        assertFalse(TmdbMatchPolicy.isUnwantedSplitSeasonVariant("凡人修仙传 第二季", split));
        assertTrue(TmdbMatchPolicy.splitSeasonDetailScore("凡人修仙传 第二季", split) >= 0);
    }

    @Test
    public void pushAutoMatchRejectsGenericOrUrlTitles() {
        assertFalse(TmdbMatchPolicy.shouldAutoMatchPushTitle("\u5728\u7ebf\u89c6\u9891"));
        assertFalse(TmdbMatchPolicy.shouldAutoMatchPushTitle("\u7f51\u7edc\u89c6\u9891 01"));
        assertFalse(TmdbMatchPolicy.shouldAutoMatchPushTitle("https://example.com/live/3"));
        assertFalse(TmdbMatchPolicy.shouldAutoMatchPushTitle("01"));
    }

    @Test
    public void pushAutoMatchKeepsMeaningfulMediaTitles() {
        assertTrue(TmdbMatchPolicy.shouldAutoMatchPushTitle("\u79c1\u5bb6\u4fa6\u63a2 \u7b2c3\u5b63"));
        assertTrue(TmdbMatchPolicy.shouldAutoMatchPushTitle("Clarkson's Farm S03"));
    }

    @Test
    public void detectSourceKindHandlesSimplifiedTraditionalAndGenericLabels() {
        assertEquals(SourceKind.ANIMATION, TmdbMatchPolicy.detectSourceKind("国产动漫", "凡人修仙传", "", ""));
        assertEquals(SourceKind.ANIMATION, TmdbMatchPolicy.detectSourceKind("國產動漫", "凡人修仙傳", "", ""));
        assertEquals(SourceKind.ANIMATION, TmdbMatchPolicy.detectSourceKind("", "凡人修仙传 Anime", "", ""));
        assertEquals(SourceKind.LIVE_ACTION, TmdbMatchPolicy.detectSourceKind("国产剧", "凡人修仙传", "", ""));
        assertEquals(SourceKind.LIVE_ACTION, TmdbMatchPolicy.detectSourceKind("动漫改编", "凡人修仙传 真人版", "", ""));
        assertEquals(SourceKind.UNKNOWN, TmdbMatchPolicy.detectSourceKind("剧集", "凡人修仙传", "更新至第140集", ""));
        assertEquals(SourceKind.UNKNOWN, TmdbMatchPolicy.detectSourceKind("", "Nova", "", ""));
    }

    @Test
    public void isTmdbAnimationReadsGenreIdsAndDetailGenres() {
        TmdbItem animeItem = tvItem(1, "凡人修仙传", "2020", List.of(16, 10759));
        TmdbItem liveItem = tvItem(2, "凡人修仙传", "2025", List.of(18, 10765));
        TmdbItem sparseItem = tvItem(3, "凡人修仙传", "2020", List.of());

        assertEquals(Boolean.TRUE, TmdbMatchPolicy.isTmdbAnimation(animeItem, null));
        assertEquals(Boolean.FALSE, TmdbMatchPolicy.isTmdbAnimation(liveItem, null));
        assertNull(TmdbMatchPolicy.isTmdbAnimation(sparseItem, null));
        assertEquals(Boolean.TRUE, TmdbMatchPolicy.isTmdbAnimation(sparseItem, tvDetail(145, "Returning Series", true, List.of(16), 145)));
        assertEquals(Boolean.FALSE, TmdbMatchPolicy.isTmdbAnimation(sparseItem, tvDetail(30, "Ended", false, List.of(18), 30)));
        assertTrue(TmdbMatchPolicy.hasAnimationVsLiveActionConflict(animeItem, liveItem));
        assertFalse(TmdbMatchPolicy.hasAnimationVsLiveActionConflict(liveItem, tvItem(4, "凡人修仙传", "2018", List.of(18))));
    }

    @Test
    public void preVodExactTieDefersLiveActionVsAnimationAndTvTies() {
        TmdbItem liveTv = tvItem(1, "凡人修仙传", "2025", List.of(18));
        TmdbItem animeTv = tvItem(2, "凡人修仙传", "2020", List.of(16));
        TmdbItem movieA = new TmdbItem(3, "movie", "同名", "2024", "", "", "", "", 8.0, "", "", List.of(18));
        TmdbItem movieB = new TmdbItem(4, "movie", "同名", "2020", "", "", "", "", 7.0, "", "", List.of(18));

        assertTrue(TmdbMatchPolicy.shouldDeferPreVodExactTie(liveTv, animeTv));
        assertTrue(TmdbMatchPolicy.shouldDeferPreVodExactTie(liveTv, movieA));
        assertFalse(TmdbMatchPolicy.shouldDeferPreVodExactTie(movieA, movieB));
    }

    @Test
    public void episodeCountScoreStronglySeparatesOverflowedEndedLiveActionFromLongAnime() {
        SourceEpisodeEvidence source = SourceEpisodeEvidence.of(140, 140, 140, -1, true, false);
        TmdbItem liveItem = tvItem(1, "凡人修仙传", "2025", List.of(18));
        TmdbItem animeItem = tvItem(2, "凡人修仙传", "2020", List.of(16));
        JsonObject liveDetail = tvDetail(30, "Ended", false, List.of(18), 30);
        JsonObject animeDetail = tvDetail(145, "Returning Series", true, List.of(16), 21, 55, 48, 21);

        int liveScore = TmdbMatchPolicy.episodeCountScore(source, liveItem, liveDetail);
        int animeScore = TmdbMatchPolicy.episodeCountScore(source, animeItem, animeDetail);

        assertTrue("ended 30-ep live-action cannot fit 140 source episodes", liveScore <= -90);
        assertTrue("returning 145-ep anime should gain proximity bonus", animeScore >= 30);
        assertTrue("episode score gap must easily clear smart match margin", animeScore - liveScore >= 120);
    }

    @Test
    public void episodeCountScoreStaysNeutralForEarlyOngoingOrSimilarCounts() {
        TmdbItem liveItem = tvItem(1, "同名作品", "2025", List.of(18));
        TmdbItem animeItem = tvItem(2, "同名作品", "2024", List.of(16));
        JsonObject live24 = tvDetail(24, "Ended", false, List.of(18), 24);
        JsonObject anime26 = tvDetail(26, "Ended", false, List.of(16), 26);

        SourceEpisodeEvidence earlyOngoing = SourceEpisodeEvidence.of(6, 6, 6, -1, true, false);
        assertEquals(0, TmdbMatchPolicy.episodeCountScore(earlyOngoing, liveItem, live24));
        assertEquals(0, TmdbMatchPolicy.episodeCountScore(earlyOngoing, animeItem, anime26));

        SourceEpisodeEvidence closeNeutral = SourceEpisodeEvidence.of(25, 25, 25, -1, false, false);
        int liveScore = TmdbMatchPolicy.episodeCountScore(closeNeutral, liveItem, live24);
        int animeScore = TmdbMatchPolicy.episodeCountScore(closeNeutral, animeItem, anime26);
        assertEquals("similar 24 vs 26 counts must not fabricate a winning gap", liveScore, animeScore);
    }

    @Test
    public void episodeCountScoreRespectsSingleSeasonUploadAgainstMultiSeasonAnime() {
        SourceEpisodeEvidence seasonOneUpload = SourceEpisodeEvidence.of(36, 36, 36, -1, false, true);
        TmdbItem liveItem = tvItem(1, "同名作品", "2025", List.of(18));
        TmdbItem animeItem = tvItem(2, "同名作品", "2020", List.of(16));
        JsonObject live36 = tvDetail(36, "Ended", false, List.of(18), 36);
        JsonObject animeMulti = tvDetail(108, "Returning Series", true, List.of(16), 36, 36, 36);

        int liveScore = TmdbMatchPolicy.episodeCountScore(seasonOneUpload, liveItem, live36);
        int animeScore = TmdbMatchPolicy.episodeCountScore(seasonOneUpload, animeItem, animeMulti);

        assertTrue("matching a single season of multi-season anime must narrow the gap below 25", liveScore - animeScore < 25);
    }

    @Test
    public void episodeCountScoreHandlesExplicitSeasonMissingOnOneSeasonLiveAction() {
        SourceEpisodeEvidence seasonTwo = SourceEpisodeEvidence.of(24, 24, 24, 2, false, true);
        TmdbItem liveItem = tvItem(1, "同名作品", "2025", List.of(18));
        TmdbItem animeItem = tvItem(2, "同名作品", "2020", List.of(16));
        JsonObject liveOneSeason = tvDetail(30, "Ended", false, List.of(18), 30);
        JsonObject animeThreeSeasons = tvDetail(72, "Returning Series", true, List.of(16), 24, 24, 24);

        assertTrue(TmdbMatchPolicy.episodeCountScore(seasonTwo, liveItem, liveOneSeason) <= -70);
        assertTrue(TmdbMatchPolicy.episodeCountScore(seasonTwo, animeItem, animeThreeSeasons) >= 45);
    }

    @Test
    public void episodeCountScoreDoesNotPenalizeMissingMetadataOrSmallOngoingLag() {
        TmdbItem animeItem = tvItem(2, "同名作品", "2020", List.of(16));
        SourceEpisodeEvidence ongoingSource = SourceEpisodeEvidence.of(15, 15, 15, -1, true, false);

        assertEquals(0, TmdbMatchPolicy.episodeCountScore(ongoingSource, animeItem, new JsonObject()));
        JsonObject laggingOngoing = tvDetail(12, "Returning Series", true, List.of(16), 12);
        assertTrue("small TMDB lag on ongoing anime must not be penalized",
                TmdbMatchPolicy.episodeCountScore(ongoingSource, animeItem, laggingOngoing) >= 0);
    }

    @Test
    public void extractSourceEpisodeEvidenceDeduplicatesMultiQualityEntriesInOneFlag() {
        List<Integer> duplicatedNumbers = new ArrayList<>();
        for (int ep = 1; ep <= 12; ep++) {
            duplicatedNumbers.add(ep);
            duplicatedNumbers.add(ep);
        }
        SourceEpisodeEvidence evidence = TmdbMatchPolicy.extractSourceEpisodeEvidence(
                "同名作品", "同名作品", "全12集", -1, List.of(duplicatedNumbers), List.of(24));

        assertEquals(12, evidence.getObservedCount());
        assertEquals(12, evidence.getCapacityRequired());
        assertTrue(evidence.isCompleted());
        assertFalse(evidence.isOngoing());
    }

    @Test
    public void extractSourceEpisodeEvidenceParsesOngoingRemarksAndContiguousSlice() {
        List<Integer> slice = new ArrayList<>();
        for (int ep = 101; ep <= 140; ep++) slice.add(ep);
        SourceEpisodeEvidence evidence = TmdbMatchPolicy.extractSourceEpisodeEvidence(
                "凡人修仙传", "凡人修仙传", "更新至第140集", -1, List.of(slice), List.of(40));

        assertEquals(140, evidence.getObservedCount());
        assertEquals(140, evidence.getCapacityRequired());
        assertTrue(evidence.isOngoing());
        assertFalse(evidence.isCompleted());
    }

    @Test
    public void extractSourceEpisodeEvidenceDeduplicatesBilibiliLeadingIndexPreviewAndVipPairs() {
        com.fongmi.android.tv.bean.Flag flag = new com.fongmi.android.tv.bean.Flag("正片");
        for (int i = 1; i <= 17; i++) {
            com.fongmi.android.tv.bean.Episode ep = new com.fongmi.android.tv.bean.Episode();
            ep.setName("凡人风起天南" + i + "重制版 限免");
            flag.getEpisodes().add(ep);
        }
        for (int i = 18; i <= 204; i++) {
            com.fongmi.android.tv.bean.Episode ep = new com.fongmi.android.tv.bean.Episode();
            ep.setName(i + ".星海飞驰" + (i - 17) + " 会员");
            flag.getEpisodes().add(ep);
        }
        for (int i = 77; i <= 197; i++) {
            com.fongmi.android.tv.bean.Episode pv = new com.fongmi.android.tv.bean.Episode();
            pv.setName(i + ".星海飞驰" + (i - 76) + " 预告");
            flag.getEpisodes().add(pv);
        }
        Flag extras = new Flag("修仙之旅");
        for (int i = 1; i <= 873; i++) {
            Episode entry = new Episode();
            entry.setName("番外" + i);
            extras.getEpisodes().add(entry);
        }
        Vod vod = new Vod() {
            @Override public String getName() { return "凡人修仙传"; }
            @Override public String getTypeName() { return ""; }
            @Override public String getRemarks() { return ""; }
            @Override public List<Flag> getFlags() { return List.of(extras, flag); }
        };

        SourceEpisodeEvidence evidence = TmdbMatchPolicy.extractSourceEpisodeEvidence("凡人修仙传", vod);
        assertEquals(204, evidence.getObservedCount());
        assertEquals(204, evidence.getCapacityRequired());
    }

    @Test
    public void previewOnlyFlagSuppliesNoEpisodeCount() {
        Flag previews = new Flag("预告");
        previews.getEpisodes().addAll(fakeVod("同名作品", "", "", 60).getFlags().get(0).getEpisodes());
        Vod onlyPreviews = new Vod() {
            @Override public String getName() { return "同名作品"; }
            @Override public List<Flag> getFlags() { return List.of(previews); }
        };
        assertFalse(TmdbMatchPolicy.extractSourceEpisodeEvidence("同名作品", onlyPreviews).hasSignal());
    }

    @Test
    public void autoMatchIncompatibleRejectsCachedLiveActionForLongAnime() {
        TmdbItem cachedLive = tvItem(243224, "凡人修仙传", "2025", List.of(18, 10765));
        JsonObject liveDetail = tvDetail(30, "Ended", false, List.of(18, 10765), 30);
        TmdbItem cachedAnime = tvItem(106449, "凡人修仙传", "2020", List.of(16, 10759));
        JsonObject animeDetail = tvDetail(204, "Returning Series", true, List.of(16, 10759), 21, 55, 48, 80);
        com.fongmi.android.tv.bean.Vod animeVod = fakeVod("凡人修仙传", "", "", 204);
        com.fongmi.android.tv.bean.Vod taggedAnimeVod = fakeVod("凡人修仙传", "国产动漫", "更新至第3集", 3);

        assertTrue(TmdbMatchPolicy.isAutoMatchIncompatible("凡人修仙传", animeVod, cachedLive, liveDetail));
        assertTrue(TmdbMatchPolicy.isAutoMatchIncompatible("凡人修仙传", taggedAnimeVod, cachedLive, liveDetail));
        assertFalse(TmdbMatchPolicy.isAutoMatchIncompatible("凡人修仙传", animeVod, cachedAnime, animeDetail));
    }

    @Test
    public void activeBroadcastYearBonusRewardsOngoingSeriesWithoutRewardingEndedOlderShows() {
        TmdbItem ongoingAnime = tvItem(106449, "凡人修仙传", "2020", List.of(16));
        JsonObject ongoingDetail = tvDetail(204, "Returning Series", true, List.of(16), 21, 55, 48, 80);
        ongoingDetail.addProperty("first_air_date", "2020-07-25");
        ongoingDetail.addProperty("last_air_date", "2026-12-01");
        JsonObject endedOld = tvDetail(24, "Ended", false, List.of(16), 24);
        endedOld.addProperty("first_air_date", "2020-07-25");
        endedOld.addProperty("last_air_date", "2020-12-01");

        assertEquals(80, TmdbMatchPolicy.activeBroadcastYearBonus(2025, ongoingAnime, ongoingDetail));
        assertEquals(80, TmdbMatchPolicy.activeBroadcastYearBonus(2026, ongoingAnime, ongoingDetail));
        assertEquals(0, TmdbMatchPolicy.activeBroadcastYearBonus(2025, ongoingAnime, endedOld));
    }

    private static com.fongmi.android.tv.bean.Vod fakeVod(String name, String typeName, String remarks, int episodeCount) {
        com.fongmi.android.tv.bean.Flag flag = new com.fongmi.android.tv.bean.Flag("正片");
        for (int i = 1; i <= episodeCount; i++) {
            com.fongmi.android.tv.bean.Episode ep = new com.fongmi.android.tv.bean.Episode();
            ep.setName("第" + i + "集");
            flag.getEpisodes().add(ep);
        }
        List<com.fongmi.android.tv.bean.Flag> flags = episodeCount > 0 ? List.of(flag) : List.of();
        return new com.fongmi.android.tv.bean.Vod() {
            @Override public String getName() { return name; }
            @Override public String getTypeName() { return typeName; }
            @Override public String getRemarks() { return remarks; }
            @Override public List<com.fongmi.android.tv.bean.Flag> getFlags() { return flags; }
        };
    }

    private JsonObject detail(String name, String originalName) {
        JsonObject object = new JsonObject();
        object.addProperty("name", name);
        object.addProperty("original_name", originalName);
        return object;
    }

    private static TmdbItem tvItem(int id, String title, String year, List<Integer> genreIds) {
        return new TmdbItem(id, "tv", title, year, "", "", "", "", 8.0, "zh", "CN", genreIds);
    }

    private static JsonObject tvDetail(int totalEpisodes, String status, boolean inProduction, List<Integer> genreIds, int... seasonCounts) {
        JsonObject object = new JsonObject();
        object.addProperty("name", "同名作品");
        object.addProperty("number_of_episodes", totalEpisodes);
        object.addProperty("status", status);
        object.addProperty("in_production", inProduction);
        JsonArray genres = new JsonArray();
        for (int id : genreIds) {
            JsonObject g = new JsonObject();
            g.addProperty("id", id);
            g.addProperty("name", id == 16 ? "动画" : "剧情");
            genres.add(g);
        }
        object.add("genres", genres);
        JsonArray seasons = new JsonArray();
        for (int i = 0; i < seasonCounts.length; i++) {
            JsonObject s = new JsonObject();
            s.addProperty("season_number", i + 1);
            s.addProperty("episode_count", seasonCounts[i]);
            seasons.add(s);
        }
        object.add("seasons", seasons);
        return object;
    }
}
