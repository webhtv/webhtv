package com.fongmi.android.tv.metadata;

import com.fongmi.android.tv.bean.TmdbConfig;
import com.fongmi.android.tv.metadata.DetailMetadata.*;
import com.fongmi.android.tv.metadata.provider.DoubanMetadataProvider;
import com.fongmi.android.tv.service.PersonalRecommendationService;
import org.junit.Test;

import java.time.Clock;
import java.util.List;

import static org.junit.Assert.*;

public class DoubanMetadataProviderTest {
    private static final Resource RESOURCE = new Resource("cfg", "site", "vod");
    private static final String LIVE_SUGGESTIONS = """
            [{"id":"26756260","title":"武动乾坤","year":"2018","type":"movie","episode":"40"},
             {"id":"35235320","title":"两京十五日","year":"2026","type":"movie","episode":"26"}]
            """;

    @Test public void capturedLiveSuggestionsUseEpisodeInsteadOfGenericMovieType() {
        List<Candidate> candidates = DoubanMetadataProvider.parseCandidates(LIVE_SUGGESTIONS);
        assertEquals(2, candidates.size());
        assertEquals(new Identity(Source.DOUBAN, MediaType.TV, "26756260"), candidates.get(0).identity());
        assertEquals(2018, candidates.get(0).year());
        assertEquals(new Identity(Source.DOUBAN, MediaType.TV, "35235320"), candidates.get(1).identity());
        assertEquals(2026, candidates.get(1).year());
    }

    @Test public void positiveIntegerEpisodeIsTvWithoutRelyingOnTypeLabel() {
        for (String episode : List.of("40", "\"40\"", "1")) {
            assertEquals(episode, MediaType.TV, candidate("{\"episode\":" + episode + "}").identity().type());
        }
    }

    @Test public void absentOrUnreliableEpisodesPreserveMovieAndUnknownTypes() {
        for (String episode : List.of("null", "0", "-1", "0.5", "1.5", "true", "[]", "{}", "\"unknown\"", "\"1e2\"", "\"999999999999999999999\"")) {
            assertEquals(episode, MediaType.MOVIE, candidate("{\"type\":\"movie\",\"episode\":" + episode + "}").identity().type());
            assertEquals(episode, MediaType.UNKNOWN, candidate("{\"episode\":" + episode + "}").identity().type());
        }
        assertEquals(MediaType.MOVIE, candidate("{\"type\":\"movie\"}").identity().type());
        assertEquals(MediaType.TV, candidate("{\"type\":\"tv\"}").identity().type());
        assertEquals(MediaType.UNKNOWN, candidate("{}").identity().type());
        for (String type : List.of("动漫", "综艺", "unknown"))
            assertEquals(MediaType.UNKNOWN, candidate("{\"type\":\"" + type + "\"}").identity().type());
    }

    @Test public void realProviderFeedsCorrectedTvIdentityToStrictCommentsSelection() throws Exception {
        MetadataRepository repository = repository(LIVE_SUGGESTIONS);
        assertEquals(new Identity(Source.DOUBAN, MediaType.TV, "26756260"), repository.resolveCommentsIdentity(
                RESOURCE, new Query("武动乾坤", 2018, MediaType.TV, "zh-CN")));
        assertEquals(new Identity(Source.DOUBAN, MediaType.TV, "35235320"), repository.resolveCommentsIdentity(
                RESOURCE, new Query("两京十五日", 2026, MediaType.TV, "zh-CN")));
    }

    @Test public void unknownTypeRequiresTheUniqueExactTypedProviderCandidate() throws Exception {
        assertEquals(new Identity(Source.DOUBAN, MediaType.TV, "35235320"), repository(LIVE_SUGGESTIONS)
                .resolveCommentsIdentity(RESOURCE, new Query("两京十五日", 2026, MediaType.UNKNOWN, "zh-CN")));
        assertNull(repository(LIVE_SUGGESTIONS.replace("\"id\":\"26756260\",\"title\":\"武动乾坤\",\"year\":\"2018\"",
                "\"id\":\"26756260\",\"title\":\"两京十五日\",\"year\":\"2026\""))
                .resolveCommentsIdentity(RESOURCE, new Query("两京十五日", 2026, MediaType.UNKNOWN, "zh-CN")));
    }

    @Test public void correctedCandidatesDoNotLoosenCommentsTitleYearOrTypeMatching() throws Exception {
        for (Query query : List.of(new Query("两京十五日", 2025, MediaType.TV, "zh-CN"),
                new Query("两京十五日 第二季", 2026, MediaType.TV, "zh-CN"),
                new Query("两京十五日", 2026, MediaType.MOVIE, "zh-CN"),
                new Query("两京十五日", 0, MediaType.TV, "zh-CN"))) {
            assertNull(query.toString(), repository(LIVE_SUGGESTIONS).resolveCommentsIdentity(RESOURCE, query));
        }
        assertNull(repository(LIVE_SUGGESTIONS.replace("\"id\":\"26756260\",\"title\":\"武动乾坤\",\"year\":\"2018\"",
                "\"id\":\"26756260\",\"title\":\"两京十五日\",\"year\":\"2026\""))
                .resolveCommentsIdentity(RESOURCE, new Query("两京十五日", 2026, MediaType.TV, "zh-CN")));
    }

    @Test public void peopleAndMetadataSearchShareTheCorrectedClassification() throws Exception {
        DoubanMetadataProvider provider = provider(LIVE_SUGGESTIONS);
        Query query = new Query("两京十五日", 2026, MediaType.TV, "zh-CN");
        for (List<Candidate> result : List.of(provider.search(RESOURCE, query), provider.searchPeople(RESOURCE, query))) {
            assertEquals(2, result.size());
            assertTrue(result.stream().allMatch(candidate -> candidate.identity().type() == MediaType.TV));
        }
    }

    private static Candidate candidate(String fields) {
        var object = com.google.gson.JsonParser.parseString(fields).getAsJsonObject();
        object.addProperty("id", "123");
        object.addProperty("title", "Title");
        return DoubanMetadataProvider.parseCandidates("[" + object + "]").get(0);
    }

    private static DoubanMetadataProvider provider(String body) throws Exception {
        PersonalRecommendationService service = new PersonalRecommendationService(null, new TmdbConfig()) {
            @Override public String loadDoubanCommentsSuggestions(String title) { return body; }
            @Override public String loadDoubanMetadataSuggestions(String title) { return body; }
        };
        var constructor = DoubanMetadataProvider.class.getDeclaredConstructor(PersonalRecommendationService.class);
        constructor.setAccessible(true);
        return constructor.newInstance(service);
    }

    private static MetadataRepository repository(String body) throws Exception {
        return new MetadataRepository(List.of(provider(body)), new MetadataRepository.Bindings() {
            @Override public Identity get(Resource resource) { return null; }
            @Override public void put(Resource resource, Identity identity) { fail("Matching must not persist a binding"); }
            @Override public void clear(Resource resource) { fail("Matching must not clear a binding"); }
        }, source -> true, Clock.systemUTC());
    }
}
