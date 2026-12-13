package com.fongmi.android.tv.ui.helper;

import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.Flag;
import com.fongmi.android.tv.bean.TmdbConfig;
import com.fongmi.android.tv.bean.TmdbItem;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.service.TmdbService;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import org.junit.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;

public class TmdbMatcherTest {

    @Test
    public void cleanVideoName_removesPushObfuscationTokens() {
        TmdbMatcher matcher = new TmdbMatcher(null, new TmdbConfig());

        assertEquals("凡人修仙传", matcher.cleanVideoName("F 凡人#修仙传 动漫 A"));
        assertEquals("凡人修仙传", matcher.cleanVideoName("F 凡人#修仙传 动漫 B"));
    }

    @Test
    public void cleanVideoName_removesTrueColorSourceTag() {
        TmdbMatcher matcher = new TmdbMatcher(null, new TmdbConfig());

        assertEquals("云秀行", matcher.cleanVideoName("云秀行（真彩） 4K HDR"));
    }

    @Test
    public void searchAndMatch_acceptsContainedFranchiseTitleWhenYearMatches() {
        List<TmdbItem> results = List.of(
                item(1, "movie", "纳尼亚传奇：狮子、女巫和魔衣橱", "2005")
        );
        TmdbConfig config = TmdbConfig.objectFrom("{\"apiKey\":\"test\"}");
        TmdbMatcher matcher = new TmdbMatcher(new FakeTmdbService(results), config, () -> false);

        TmdbItem match = matcher.searchAndMatch("纳尼亚传奇", "movie", 2005);

        assertNotNull(match);
        assertEquals(1, match.getTmdbId());
    }

    @Test
    public void searchAndMatch_rejectsContainedFranchiseTitleWhenYearDiffers() {
        List<TmdbItem> results = List.of(
                item(1, "movie", "纳尼亚传奇：凯斯宾王子", "2008")
        );
        TmdbConfig config = TmdbConfig.objectFrom("{\"apiKey\":\"test\"}");
        TmdbMatcher matcher = new TmdbMatcher(new FakeTmdbService(results), config, () -> false);

        assertNull(matcher.searchAndMatch("纳尼亚传奇", "movie", 2005));
    }

    @Test
    public void searchAndMatch_respectsExplicitMediaType() {
        List<TmdbItem> results = List.of(
                item(1, "movie", "同名作品", "2024"),
                item(2, "tv", "同名作品", "2024")
        );
        TmdbConfig config = TmdbConfig.objectFrom("{\"apiKey\":\"test\"}");
        TmdbMatcher matcher = new TmdbMatcher(new FakeTmdbService(results), config, () -> false);

        TmdbItem tv = matcher.searchAndMatch("同名作品", "tv", 2024);
        TmdbItem movie = matcher.searchAndMatch("同名作品", "movie", 2024);

        assertNotNull(tv);
        assertNotNull(movie);
        assertEquals("tv", tv.getMediaType());
        assertEquals("movie", movie.getMediaType());
    }

    @Test
    public void searchAndMatchRethrowsAuthenticationFailures() {
        TmdbConfig config = TmdbConfig.objectFrom("{\"apiKey\":\"invalid\"}");
        TmdbMatcher matcher = new TmdbMatcher(new AuthFailureTmdbService(), config, () -> false);

        assertThrows(TmdbService.AuthException.class, () -> matcher.searchAndMatch("test title"));
    }

    @Test
    public void sortSearchResults_ordersExactTitleMatchFirst() {
        TmdbConfig config = TmdbConfig.objectFrom("{\"apiKey\":\"test\"}");
        TmdbMatcher matcher = new TmdbMatcher(null, config, () -> false);
        List<TmdbItem> results = new ArrayList<>(List.of(
                item(1, "tv", "后宫露营!", "2022"),
                item(2, "tv", "甄嬛传", "2011"),
                item(3, "tv", "宫", "2011")
        ));

        matcher.sortSearchResults(results, "宫");

        assertEquals(3, results.get(0).getTmdbId());
        assertEquals(1, results.get(1).getTmdbId());
        assertEquals(2, results.get(2).getTmdbId());
    }

    @Test
    public void smartMatch_prefersLongRunningAnimeOverNewerLiveActionByEpisodeCount() {
        TmdbItem liveAction = item(101, "tv", "凡人修仙传", "2025", List.of(18, 10765));
        TmdbItem anime = item(202, "tv", "凡人修仙传", "2020", List.of(16, 10759));
        Map<Integer, JsonObject> details = Map.of(
                101, tvDetail("凡人修仙传", 30, "Ended", false, List.of(18, 10765), 30),
                202, tvDetail("凡人修仙传", 145, "Returning Series", true, List.of(16, 10759), 21, 55, 48, 21)
        );
        TmdbConfig config = TmdbConfig.objectFrom("{\"apiKey\":\"test\"}");
        TmdbMatcher matcher = new TmdbMatcher(new FakeTmdbService(List.of(liveAction, anime), details), config, () -> true);
        Vod vod = new FakeVod("凡人修仙传", "", "更新至第140集", "", 140);

        TmdbItem match = matcher.searchAndMatch("凡人修仙传", vod);

        assertNotNull("clear episode overflow on live-action should select the anime", match);
        assertEquals(202, match.getTmdbId());
    }

    @Test
    public void smartMatch_prefersAnimeWhenSourceTypeIndicatesAnimationEvenWithFewEpisodes() {
        TmdbItem liveAction = item(101, "tv", "凡人修仙传", "2025", List.of(18));
        TmdbItem anime = item(202, "tv", "凡人修仙传", "2020", List.of(16));
        Map<Integer, JsonObject> details = Map.of(
                101, tvDetail("凡人修仙传", 30, "Ended", false, List.of(18), 30),
                202, tvDetail("凡人修仙传", 145, "Returning Series", true, List.of(16), 145)
        );
        TmdbConfig config = TmdbConfig.objectFrom("{\"apiKey\":\"test\"}");
        TmdbMatcher matcher = new TmdbMatcher(new FakeTmdbService(List.of(liveAction, anime), details), config, () -> true);
        Vod vod = new FakeVod("凡人修仙传", "国产动漫", "更新至第3集", "", 3);

        TmdbItem match = matcher.searchAndMatch("凡人修仙传", vod);

        assertNotNull("explicit anime category should select animation entry", match);
        assertEquals(202, match.getTmdbId());
    }

    @Test
    public void smartMatch_returnsNullWhenLiveActionAndAnimeHaveAmbiguousEarlyOrCloseCounts() {
        TmdbItem liveAction = item(101, "tv", "同名作品", "2025", List.of(18));
        TmdbItem anime = item(202, "tv", "同名作品", "2024", List.of(16));
        Map<Integer, JsonObject> details = Map.of(
                101, tvDetail("同名作品", 24, "Ended", false, List.of(18), 24),
                202, tvDetail("同名作品", 26, "Ended", false, List.of(16), 26)
        );
        TmdbConfig config = TmdbConfig.objectFrom("{\"apiKey\":\"test\"}");
        TmdbMatcher matcher = new TmdbMatcher(new FakeTmdbService(List.of(liveAction, anime), details), config, () -> true);

        Vod earlyOngoing = new FakeVod("同名作品", "剧集", "更新至第6集", "", 6);
        assertNull("insufficient early ongoing count must discard rather than guess live-action",
                matcher.searchAndMatch("同名作品", earlyOngoing));

        Vod closeCount = new FakeVod("同名作品", "剧集", "", "", 25);
        assertNull("similar 24 vs 26 counts must discard rather than guess",
                matcher.searchAndMatch("同名作品", closeCount));
    }

    private static TmdbItem item(int id, String mediaType, String title, String subtitle) {
        return item(id, mediaType, title, subtitle, new ArrayList<>());
    }

    private static TmdbItem item(int id, String mediaType, String title, String subtitle, List<Integer> genreIds) {
        return new TmdbItem(id, mediaType, title, subtitle, "", "", "", "", 8.0, "zh", "CN", genreIds);
    }

    private static JsonObject tvDetail(String name, int totalEpisodes, String status, boolean inProduction, List<Integer> genreIds, int... seasonCounts) {
        JsonObject object = new JsonObject();
        object.addProperty("name", name);
        object.addProperty("original_name", name);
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

    private static final class FakeVod extends Vod {
        private final String name;
        private final String typeName;
        private final String remarks;
        private final String year;
        private final List<Flag> flags;

        private FakeVod(String name, String typeName, String remarks, String year, int episodeCount) {
            this.name = name;
            this.typeName = typeName;
            this.remarks = remarks;
            this.year = year;
            Flag flag = new Flag("线路1");
            for (int i = 1; i <= episodeCount; i++) {
                Episode ep = new Episode();
                ep.setName("第" + i + "集");
                flag.getEpisodes().add(ep);
            }
            this.flags = episodeCount > 0 ? List.of(flag) : List.of();
        }

        @Override public String getName() { return name; }
        @Override public String getTypeName() { return typeName; }
        @Override public String getRemarks() { return remarks; }
        @Override public String getYear() { return year; }
        @Override public List<Flag> getFlags() { return flags; }
    }

    private static final class AuthFailureTmdbService extends TmdbService {

        @Override
        public List<TmdbItem> search(String keyword, TmdbConfig config) {
            throw new TmdbService.AuthException(401, "TMDB search failed: HTTP 401");
        }
    }

    private static final class FakeTmdbService extends TmdbService {

        private final List<TmdbItem> results;
        private final Map<Integer, JsonObject> details;

        private FakeTmdbService(List<TmdbItem> results) {
            this(results, new HashMap<>());
        }

        private FakeTmdbService(List<TmdbItem> results, Map<Integer, JsonObject> details) {
            this.results = results;
            this.details = details;
        }

        @Override
        public List<TmdbItem> search(String keyword, TmdbConfig config) {
            return new ArrayList<>(results);
        }

        @Override
        public JsonObject detailForDisambiguation(TmdbItem item, TmdbConfig config) {
            return item == null ? null : details.get(item.getTmdbId());
        }
    }
}
