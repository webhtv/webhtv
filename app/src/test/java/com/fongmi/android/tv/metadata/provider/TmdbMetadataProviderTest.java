package com.fongmi.android.tv.metadata.provider;

import com.fongmi.android.tv.bean.TmdbConfig;
import com.fongmi.android.tv.bean.TmdbItem;
import com.fongmi.android.tv.bean.TmdbPerson;
import com.fongmi.android.tv.metadata.DetailMetadata;
import com.fongmi.android.tv.metadata.DetailMetadata.Availability;
import com.fongmi.android.tv.metadata.DetailMetadata.Candidate;
import com.fongmi.android.tv.metadata.DetailMetadata.Identity;
import com.fongmi.android.tv.metadata.DetailMetadata.MediaType;
import com.fongmi.android.tv.metadata.DetailMetadata.Query;
import com.fongmi.android.tv.metadata.DetailMetadata.Rating;
import com.fongmi.android.tv.metadata.DetailMetadata.Resource;
import com.fongmi.android.tv.metadata.DetailMetadata.Source;
import com.fongmi.android.tv.service.TmdbService;
import com.fongmi.android.tv.ui.helper.TmdbBundle;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

public class TmdbMetadataProviderTest {

    private static final Resource RESOURCE = new Resource("cfg-1", "site-1", "vod-101");

    @Test
    public void noArgCtorReportsTmdbSource() {
        TmdbMetadataProvider provider = new TmdbMetadataProvider();
        assertEquals(Source.TMDB, provider.source());
    }

    @Test
    public void fromBundleNullReturnsEmptyAndDoesNotTouchNetwork() {
        assertEquals(DetailMetadata.EMPTY, TmdbMetadataProvider.fromBundle(null));
    }

    @Test
    public void fromBundleAndFromTmdbMapDisplayFieldsWithoutLazyNetwork() {
        TmdbItem item = new TmdbItem(
                550,
                "movie",
                "",
                "电影 · 1999-10-15 · 评分 8.4",
                "",
                "",
                ""
        );
        JsonObject detail = JsonParser.parseString("{"
                + "\"id\": 550,"
                + "\"title\": \"搏击俱乐部\","
                + "\"overview\": \"失眠症患者与肥皂商人的故事。\","
                + "\"release_date\": \"1999-10-15\","
                + "\"poster_path\": \"/poster550.jpg\","
                + "\"backdrop_path\": \"/backdrop550.jpg\","
                + "\"vote_average\": 8.43,"
                + "\"genres\": [{\"id\": 18, \"name\": \"剧情\"}, {\"id\": 53, \"name\": \"惊悚\"}],"
                + "\"production_countries\": [{\"iso_3166_1\": \"US\", \"name\": \"美国\"}]"
                + "}").getAsJsonObject();
        List<TmdbPerson> cast = List.of(
                person(1, "爱德华·诺顿", "Narrator", "Acting"),
                person(2, "布拉德·皮特", "Tyler Durden", "Acting"),
                person(1, "爱德华·诺顿", "Duplicate", "Acting")
        );
        List<TmdbPerson> creators = List.of(
                person(10, "大卫·芬奇", "导演", "Directing"),
                person(11, "吉姆·乌尔斯", "编剧", "Writing")
        );

        TmdbBundle bundle = new TmdbBundle(
                item, detail, cast, creators,
                List.of(), List.of(), List.of(),
                Map.of(), Map.of(), Map.of(), Map.of()
        );

        DetailMetadata mapped = TmdbMetadataProvider.fromBundle(bundle);
        assertEquals("搏击俱乐部", mapped.title());
        assertEquals("失眠症患者与肥皂商人的故事。", mapped.overview());
        assertEquals("https://images.tmdb.org/t/p/original/poster550.jpg", mapped.poster());
        assertEquals("https://images.tmdb.org/t/p/w780/backdrop550.jpg", mapped.backdrop());
        assertEquals(1999, mapped.year());
        assertEquals("剧情 / 惊悚", mapped.genre());
        assertEquals("美国", mapped.region());
        assertEquals("爱德华·诺顿 / 布拉德·皮特", mapped.actors());
        assertEquals("大卫·芬奇", mapped.directors());
        assertEquals(new Rating(Source.TMDB, 8.43, 10), mapped.rating());
    }

    @Test
    public void fromTmdbPreservesSourceFirstBoundItemFields() {
        TmdbItem boundItem = new TmdbItem(
                1399,
                "tv",
                "权力的游戏（站源绑定）",
                "剧集 · 2011-04-17 · 评分 8.9",
                "站源已有简介",
                "https://custom.cdn/poster.jpg",
                "https://custom.cdn/backdrop.jpg",
                "",
                8.9,
                "en",
                "US"
        );
        JsonObject detail = JsonParser.parseString("{"
                + "\"name\": \"Game of Thrones\","
                + "\"overview\": \"TMDB overview\","
                + "\"first_air_date\": \"2011-04-17\","
                + "\"poster_path\": \"/tmdb_poster.jpg\","
                + "\"backdrop_path\": \"/tmdb_backdrop.jpg\","
                + "\"vote_average\": 8.4"
                + "}").getAsJsonObject();

        DetailMetadata mapped = TmdbMetadataProvider.fromTmdb(boundItem, detail, List.of(), List.of());
        assertEquals("权力的游戏（站源绑定）", mapped.title());
        assertEquals("站源已有简介", mapped.overview());
        assertEquals("https://custom.cdn/poster.jpg", mapped.poster());
        assertEquals("https://custom.cdn/backdrop.jpg", mapped.backdrop());
        assertEquals(2011, mapped.year());
        assertEquals("US", mapped.region());
        assertEquals(new Rating(Source.TMDB, 8.9, 10), mapped.rating());
    }

    @Test
    public void fromTmdbHandlesInvalidRatingAndYearSafely() {
        TmdbItem item = new TmdbItem(42, "movie", "Test", "电影 · 1500 · 评分 0.0", "Desc", "", "");
        JsonObject detail = JsonParser.parseString("{\"vote_average\": 12.5, \"release_date\": \"1700-01-01\"}").getAsJsonObject();
        DetailMetadata mapped = TmdbMetadataProvider.fromTmdb(item, detail, List.of(), List.of());
        assertEquals(0, mapped.year());
        assertNull(mapped.rating());
    }

    @Test
    public void unavailableOrSiteBlockedNeverCallsService() throws Exception {
        RecordingTmdbService service = new RecordingTmdbService();
        AtomicReference<TmdbConfig> configRef = new AtomicReference<>(config(false, "", ""));
        AtomicBoolean siteAllowed = new AtomicBoolean(true);
        TmdbMetadataProvider provider = new TmdbMetadataProvider(service, configRef::get, (cfg, key, id) -> siteAllowed.get());

        // 1. Not configured
        assertEquals(Availability.NOT_CONFIGURED, provider.availability(RESOURCE));
        assertTrue(provider.search(RESOURCE, new Query("Inception", 2010, MediaType.MOVIE, "zh-CN")).isEmpty());
        assertNull(provider.detail(RESOURCE, new Identity(Source.TMDB, MediaType.MOVIE, "27205"), "zh-CN"));
        assertEquals(0, service.searchCalls.get());
        assertEquals(0, service.detailCalls.get());

        // 2. Configured, but site disabled
        configRef.set(config(true, "", ""));
        siteAllowed.set(false);
        assertEquals(Availability.SITE_DISABLED, provider.availability(RESOURCE));
        assertTrue(provider.search(RESOURCE, new Query("Inception", 2010, MediaType.MOVIE, "zh-CN")).isEmpty());
        assertNull(provider.detail(RESOURCE, new Identity(Source.TMDB, MediaType.MOVIE, "27205"), "zh-CN"));
        assertEquals(0, service.searchCalls.get());
        assertEquals(0, service.detailCalls.get());

        // 3. Blank siteKey / vodId
        siteAllowed.set(true);
        Resource invalidResource = new Resource("cfg-1", "", "vod-101");
        assertEquals(Availability.DISABLED, provider.availability(invalidResource));
        assertTrue(provider.search(invalidResource, new Query("Inception", 2010, MediaType.MOVIE, "zh-CN")).isEmpty());
        assertEquals(0, service.searchCalls.get());
    }

    @Test
    public void searchPreservesNativeCardFieldsWithoutDetailRequests() throws Exception {
        RecordingTmdbService service = new RecordingTmdbService();
        service.searchResults = List.of(new TmdbItem(201, "movie", "Movie Hit",
                "电影 · 2021-07-01 · 评分 7.5", "Search overview", "https://img/m.jpg", "", "", 7.5));
        TmdbMetadataProvider provider = new TmdbMetadataProvider(service, () -> config(true, "", ""), (cfg, key, id) -> true);
        Candidate candidate = provider.search(RESOURCE, new Query("Hit", 0, MediaType.MOVIE, "zh-CN")).get(0);
        assertEquals("电影 · 2021-07-01 · 评分 7.5", candidate.subtitle());
        assertEquals("Search overview", candidate.overview());
        assertEquals("https://img/m.jpg", candidate.poster());
        assertEquals(new Rating(Source.TMDB, 7.5, 10), candidate.rating());
        assertEquals(1, service.searchCalls.get());
        assertEquals(0, service.detailCalls.get());
    }

    @Test
    public void searchKeepsSparseCardsAndDoesNotInventRatings() throws Exception {
        RecordingTmdbService service = new RecordingTmdbService();
        for (double value : new double[]{0, -1, 10.1, Double.NaN, Double.POSITIVE_INFINITY}) {
            service.searchResults.add(new TmdbItem(service.searchResults.size() + 1, "movie", "Sparse",
                    null, null, null, "", "", value));
        }
        TmdbMetadataProvider provider = new TmdbMetadataProvider(service, () -> config(true, "", ""), (cfg, key, id) -> true);
        List<Candidate> candidates = provider.search(RESOURCE, new Query("Sparse", 0, MediaType.UNKNOWN, "zh-CN"));
        assertEquals(5, candidates.size());
        for (Candidate candidate : candidates) {
            assertEquals("", candidate.subtitle());
            assertEquals("", candidate.overview());
            assertEquals("", candidate.poster());
            assertNull(candidate.rating());
        }
        assertEquals(0, service.detailCalls.get());
    }

    @Test
    public void searchFiltersByMediaTypeAndSkipsInvalidIds() throws Exception {
        RecordingTmdbService service = new RecordingTmdbService();
        service.searchResults = List.of(
                new TmdbItem(0, "movie", "Invalid Zero", "电影 · 2020", "", "", ""),
                new TmdbItem(-5, "tv", "Invalid Negative", "剧集 · 2020", "", "", ""),
                new TmdbItem(100, "person", "Ignored Person", "", "", "", ""),
                new TmdbItem(201, "movie", "Movie Hit", "电影 · 2021-07-01 · 评分 7.5", "", "https://img/m.jpg", ""),
                new TmdbItem(301, "tv", "TV Hit", "剧集 · 2022-03-10 · 评分 8.2", "", "https://img/t.jpg", "")
        );
        TmdbConfig config = config(true, "", "");
        TmdbMetadataProvider provider = new TmdbMetadataProvider(service, () -> config, (cfg, key, id) -> true);

        List<Candidate> movieOnly = provider.search(RESOURCE, new Query("Hit", 0, MediaType.MOVIE, "zh-CN"));
        assertEquals(1, movieOnly.size());
        assertEquals(new Identity(Source.TMDB, MediaType.MOVIE, "201"), movieOnly.get(0).identity());
        assertEquals("Movie Hit", movieOnly.get(0).title());
        assertEquals(2021, movieOnly.get(0).year());
        assertEquals("https://img/m.jpg", movieOnly.get(0).poster());

        List<Candidate> tvOnly = provider.search(RESOURCE, new Query("Hit", 0, MediaType.TV, "zh-CN"));
        assertEquals(1, tvOnly.size());
        assertEquals(new Identity(Source.TMDB, MediaType.TV, "301"), tvOnly.get(0).identity());
        assertEquals(2022, tvOnly.get(0).year());

        List<Candidate> allTypes = provider.search(RESOURCE, new Query("Hit", 0, MediaType.UNKNOWN, "zh-CN"));
        assertEquals(2, allTypes.size());
    }

    @Test
    public void detailUsesIncludeRelatedFalseAndRejectsWrongSourceOrType() throws Exception {
        RecordingTmdbService service = new RecordingTmdbService();
        service.detailResult = JsonParser.parseString("{"
                + "\"id\": 27205,"
                + "\"title\": \"盗梦空间\","
                + "\"overview\": \"梦境窃贼\","
                + "\"release_date\": \"2010-07-16\","
                + "\"poster_path\": \"/inception.jpg\","
                + "\"backdrop_path\": \"/inception_bg.jpg\","
                + "\"vote_average\": 8.37"
                + "}").getAsJsonObject();
        TmdbConfig config = config(true, "https://proxy.example/t/p/w500", "https://proxy.example/t/p/w1280");
        TmdbMetadataProvider provider = new TmdbMetadataProvider(service, () -> config, (cfg, key, id) -> true);

        assertNull(provider.detail(RESOURCE, new Identity(Source.DOUBAN, MediaType.MOVIE, "27205"), "zh-CN"));
        assertNull(provider.detail(RESOURCE, new Identity(Source.TMDB, MediaType.UNKNOWN, "27205"), "zh-CN"));
        assertEquals(0, service.detailCalls.get());

        DetailMetadata detail = provider.detail(RESOURCE, new Identity(Source.TMDB, MediaType.MOVIE, "27205"), "zh-CN");
        assertNotNull(detail);
        assertEquals(1, service.detailCalls.get());
        assertEquals(Boolean.FALSE, service.lastIncludeRelated.get());
        assertEquals("盗梦空间", detail.title());
        assertEquals(2010, detail.year());
        assertEquals("https://proxy.example/t/p/w500/inception.jpg", detail.poster());
        assertEquals("https://proxy.example/t/p/w1280/inception_bg.jpg", detail.backdrop());
    }

    @Test
    public void detailRejectsMissingMismatchedAndMalformedPayloadIds() throws Exception {
        RecordingTmdbService service = new RecordingTmdbService();
        TmdbMetadataProvider provider = new TmdbMetadataProvider(service, () -> config(true, "", ""), (cfg, key, id) -> true);
        Identity selected = new Identity(Source.TMDB, MediaType.MOVIE, "123");
        for (String body : List.of(
                "{\"id\":456,\"title\":\"Wrong\"}",
                "{\"title\":\"Missing ID\"}",
                "{\"id\":null}", "{\"id\":true}", "{\"id\":{}}", "{\"id\":[123]}",
                "{\"id\":\"123\"}", "{\"id\":\"invalid\"}", "{\"id\":123.5}",
                "{\"id\":0}", "{\"id\":-123}", "{\"id\":4294967419}")) {
            service.detailResult = JsonParser.parseString(body).getAsJsonObject();
            assertNull(body, provider.detail(RESOURCE, selected, "zh-CN"));
        }
    }

    @Test
    public void detailAcceptsExactNumericPayloadIdentity() throws Exception {
        RecordingTmdbService service = new RecordingTmdbService();
        TmdbMetadataProvider provider = new TmdbMetadataProvider(service, () -> config(true, "", ""), (cfg, key, id) -> true);
        Identity selected = new Identity(Source.TMDB, MediaType.MOVIE, "123");
        for (String id : List.of("123", "123.0", "1.23e2")) {
            JsonObject payload = new JsonObject();
            payload.add("id", JsonParser.parseString(id));
            payload.addProperty("title", "Selected");
            service.detailResult = payload;
            assertEquals(id, "Selected", provider.detail(RESOURCE, selected, "zh-CN").title());
        }
    }

    @Test(expected = IOException.class)
    public void detailPropagatesServiceExceptions() throws Exception {
        RecordingTmdbService service = new RecordingTmdbService();
        service.detailError = new IOException("network error");
        TmdbConfig config = config(true, "", "");
        TmdbMetadataProvider provider = new TmdbMetadataProvider(service, () -> config, (cfg, key, id) -> true);

        provider.detail(RESOURCE, new Identity(Source.TMDB, MediaType.MOVIE, "27205"), "zh-CN");
    }

    private static TmdbPerson person(int id, String name, String subtitle, String department) {
        return new TmdbPerson(id, name, subtitle, "", department, "") {
            @Override
            public String getName() {
                return name == null ? "" : name;
            }

            @Override
            public String getSubtitle() {
                return subtitle == null ? "" : subtitle;
            }

            @Override
            public String getKnownForDepartment() {
                return department == null ? "" : department;
            }
        };
    }

    @Test public void suppliedAbsolutePhotoUrlsAreNotPrefixedWithTmdbHost() {
        JsonObject detail = JsonParser.parseString("{'images':{'backdrops':[{'file_path':'https://cdn.example/a.jpg'}]}}").getAsJsonObject();
        assertEquals(List.of("https://cdn.example/a.jpg"), TmdbMetadataProvider.fromTmdb(null, detail, List.of(), List.of()).photos());
    }

    @Test public void fromBundleKeepsSuppliedPhotoHostAndRejectsMalformedSuppliedPhotos() {
        TmdbItem item = new TmdbItem(123, "movie", "Source title", "", "", "", "");
        JsonObject detail = JsonParser.parseString("{'id':123,'backdrop_path':'/api.jpg'}").getAsJsonObject();
        TmdbBundle bundle = new TmdbBundle(item, detail, List.of(), List.of(),
                List.of("https://proxy.example/t/p/w780/supplied.jpg", "javascript:bad", "https://example.org/subject/123"),
                List.of(), List.of(), Map.of(), Map.of(), Map.of(), Map.of());
        assertEquals(List.of("https://proxy.example/t/p/w780/supplied.jpg"), TmdbMetadataProvider.fromBundle(bundle).photos());
    }

    @Test public void photosReuseDetailSnapshotAndPreserveConfiguredImageHost() throws Exception {
        RecordingTmdbService service = new RecordingTmdbService();
        service.detailResult = JsonParser.parseString("{'id':123,'images':{'backdrops':[{'file_path':'/a.jpg'},{'file_path':'javascript:bad'},{'file_path':'/b.jpg'}]}}").getAsJsonObject();
        AtomicReference<TmdbConfig> cfg = new AtomicReference<>(config(true, "", "https://proxy.example/t/p/w1280"));
        AtomicBoolean enabled = new AtomicBoolean(true);
        TmdbMetadataProvider provider = new TmdbMetadataProvider(service, cfg::get, (c, k, v) -> enabled.get());
        Identity selected = new Identity(Source.TMDB, MediaType.MOVIE, "123");
        assertTrue(provider.photos(RESOURCE, selected, "").isEmpty());
        DetailMetadata detail = provider.detail(RESOURCE, selected, "");
        List<String> expected = List.of("https://proxy.example/t/p/w780/a.jpg", "https://proxy.example/t/p/w780/b.jpg");
        assertEquals(expected, detail.photos());
        assertEquals(expected, provider.photos(RESOURCE, selected, ""));
        assertEquals(expected, provider.photos(RESOURCE, selected, ""));
        assertEquals(1, service.detailCalls.get());
        enabled.set(false);
        assertTrue(provider.photos(RESOURCE, selected, "").isEmpty());
        enabled.set(true);
        cfg.set(config(true, "", "https://other.example/t/p/w780"));
        assertTrue(provider.photos(RESOURCE, selected, "").isEmpty());
        cfg.set(config(false, "", ""));
        assertTrue(provider.photos(RESOURCE, selected, "").isEmpty());
        assertTrue(provider.photos(RESOURCE, new Identity(Source.TMDB, MediaType.TV, "123"), "").isEmpty());
        assertEquals(1, service.detailCalls.get());
    }

    @Test public void photoSnapshotsAreBoundedAndRejectMismatchedPayloads() throws Exception {
        RecordingTmdbService service = new RecordingTmdbService();
        TmdbConfig cfg = config(true, "", "");
        TmdbMetadataProvider provider = new TmdbMetadataProvider(service, () -> cfg, (c, k, v) -> true);
        for (int id = 1; id <= 65; id++) {
            service.detailResult = JsonParser.parseString("{'id':" + id + ",'backdrop_path':'/a.jpg'}").getAsJsonObject();
            provider.detail(RESOURCE, new Identity(Source.TMDB, MediaType.MOVIE, "" + id), "");
        }
        assertTrue(provider.photos(RESOURCE, new Identity(Source.TMDB, MediaType.MOVIE, "1"), "").isEmpty());
        assertEquals(1, provider.photos(RESOURCE, new Identity(Source.TMDB, MediaType.MOVIE, "65"), "").size());
        assertNull(provider.detail(RESOURCE, new Identity(Source.TMDB, MediaType.MOVIE, "66"), ""));
        assertTrue(provider.photos(RESOURCE, new Identity(Source.TMDB, MediaType.MOVIE, "66"), "").isEmpty());
        assertEquals(66, service.detailCalls.get());
    }

    private static TmdbConfig config(boolean ready, String imageBase, String backdropBase) {
        return new TmdbConfig() {
            @Override
            public boolean isReady() {
                return ready;
            }

            @Override
            public String getImageBase() {
                return imageBase == null || imageBase.isEmpty() ? "https://images.tmdb.org/t/p/w342" : imageBase;
            }

            @Override
            public String getBackdropBase() {
                return backdropBase == null || backdropBase.isEmpty() ? "https://images.tmdb.org/t/p/w780" : backdropBase;
            }

            @Override
            public String getApiKey() {
                return ready ? "secret-subscription-token" : "";
            }
        };
    }

    private static final class RecordingTmdbService extends TmdbService {
        final AtomicInteger searchCalls = new AtomicInteger();
        final AtomicInteger detailCalls = new AtomicInteger();
        final AtomicReference<Boolean> lastIncludeRelated = new AtomicReference<>();
        List<TmdbItem> searchResults = new ArrayList<>();
        JsonObject detailResult;
        Exception detailError;

        @Override
        public List<TmdbItem> search(String keyword, TmdbConfig config) {
            searchCalls.incrementAndGet();
            return searchResults;
        }

        @Override
        public JsonObject detail(TmdbItem item, TmdbConfig config, boolean includeRelated) throws Exception {
            detailCalls.incrementAndGet();
            lastIncludeRelated.set(includeRelated);
            if (detailError != null) throw detailError;
            return detailResult;
        }

        @Override
        public List<TmdbPerson> cast(JsonObject detail, TmdbConfig config) {
            return List.of();
        }

        @Override
        public List<TmdbPerson> creators(JsonObject detail, TmdbConfig config) {
            return List.of();
        }
    }
}
