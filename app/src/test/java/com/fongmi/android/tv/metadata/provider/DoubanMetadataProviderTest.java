package com.fongmi.android.tv.metadata.provider;

import com.fongmi.android.tv.metadata.DetailMetadata;
import com.fongmi.android.tv.metadata.DetailMetadata.Candidate;
import com.fongmi.android.tv.metadata.DetailMetadata.Identity;
import com.fongmi.android.tv.metadata.DetailMetadata.MediaType;
import com.fongmi.android.tv.metadata.DetailMetadata.Query;
import com.fongmi.android.tv.metadata.DetailMetadata.Resource;
import com.fongmi.android.tv.metadata.DetailMetadata.Source;
import com.fongmi.android.tv.service.PersonalRecommendationService;

import org.junit.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class DoubanMetadataProviderTest {
    private static final Resource RESOURCE = new Resource("cfg", "site", "vod-1");

    private static class FakeService extends PersonalRecommendationService {
        String suggestBody = "";
        String abstractBody = "";
        final Map<String, String> snapshots = new HashMap<>();
        int suggestCalls = 0;

        @Override public String loadDoubanMetadataSuggestions(String title) {
            suggestCalls++;
            return suggestBody;
        }

        @Override public String loadDoubanMetadataAbstract(String subjectId) {
            return abstractBody;
        }

        @Override public void saveDoubanMetadataCandidateSnapshot(String subjectId, String json) {
            if (subjectId != null && json != null && !json.isEmpty()) snapshots.put(subjectId, json);
        }

        @Override public String loadDoubanMetadataCandidateSnapshot(String subjectId) {
            return snapshots.getOrDefault(subjectId, "");
        }
    }

    @Test public void parsesVerifiedSuggestionCandidatesAndRejectsInvalidIds() {
        String fixture = "[{\"id\":\"1291843\",\"title\":\"The Matrix\",\"type\":\"movie\",\"year\":\"1999\",\"img\":\"https://img.example/poster.jpg\"},{\"id\":\"0\",\"title\":\"Invalid\"},{\"id\":\"x\",\"title\":\"Bad\"}]";
        List<Candidate> candidates = DoubanMetadataProvider.parseCandidates(fixture);
        assertEquals(1, candidates.size());
        assertEquals(new Identity(Source.DOUBAN, MediaType.MOVIE, "1291843"), candidates.get(0).identity());
        assertEquals("The Matrix", candidates.get(0).title());
        assertEquals(1999, candidates.get(0).year());
        assertEquals("https://img.example/poster.jpg", candidates.get(0).poster());
    }

    @Test public void mapsStructuredAbstractAndPreservesCandidateIfAbstractIsSparse() {
        Candidate candidate = new Candidate(new Identity(Source.DOUBAN, MediaType.TV, "30468961"), "想见你", 2019, "https://img.example/poster.jpg");
        DetailMetadata metadata = DoubanMetadataProvider.parseDetail("{\"r\":0,\"subject\":{\"id\":\"30468961\",\"title\":\"想见你\",\"is_tv\":true,\"release_year\":\"2019\",\"rate\":\"9.3\"}}", candidate);
        assertEquals("想见你", metadata.title());
        assertEquals(2019, metadata.year());
        assertEquals("https://img.example/poster.jpg", metadata.poster());
        assertEquals(Source.DOUBAN, metadata.rating().source());
        assertEquals(9.3, metadata.rating().value(), 0.01);
        DetailMetadata rejected = DoubanMetadataProvider.parseDetail("{\"code\":403,\"msg\":\"forbidden\"}", candidate);
        assertEquals("想见你", rejected.title());
        assertEquals("https://img.example/poster.jpg", rejected.poster());
    }

    @Test public void emptyOrMismatchedAbstractReturnsNoMetadata() {
        assertNull(DoubanMetadataProvider.parseDetail("", null));
        Candidate candidate = new Candidate(new Identity(Source.DOUBAN, MediaType.MOVIE, "123"), "Film", 2020, "poster");
        assertNull(DoubanMetadataProvider.parseDetail("{\"subject\":{\"id\":\"456\",\"title\":\"Wrong\"}}", candidate));
        assertTrue(DoubanMetadataProvider.parseCandidates("not json").isEmpty());
    }

    @Test public void providerDetailFillsSparseAbstractFromSearchedCandidate() {
        FakeService service = new FakeService();
        service.suggestBody = "[{\"id\":\"30468961\",\"title\":\"想见你\",\"type\":\"tv\",\"year\":\"2019\",\"img\":\"https://img.example/poster.jpg\"}]";
        service.abstractBody = "{\"r\":0,\"subject\":{\"id\":\"30468961\",\"rate\":\"9.3\"}}";
        DoubanMetadataProvider provider = new DoubanMetadataProvider(service);

        List<Candidate> candidates = provider.search(RESOURCE, new Query("想见你", 2019, MediaType.TV, "zh-CN"));
        assertEquals(1, candidates.size());

        DetailMetadata detail = provider.detail(RESOURCE, candidates.get(0).identity(), "zh-CN");
        assertNotNull(detail);
        assertEquals("想见你", detail.title());
        assertEquals(2019, detail.year());
        assertEquals("https://img.example/poster.jpg", detail.poster());
        assertNotNull(detail.rating());
        assertEquals(9.3, detail.rating().value(), 0.01);
    }

    @Test public void providerDetailRejectsMismatchedEchoedIdWithAndWithoutCandidate() {
        FakeService service = new FakeService();
        service.suggestBody = "[{\"id\":\"123\",\"title\":\"Film A\",\"type\":\"movie\",\"year\":\"2020\",\"img\":\"https://img.example/a.jpg\"}]";
        service.abstractBody = "{\"r\":0,\"subject\":{\"id\":\"456\",\"title\":\"Film B\",\"rate\":\"8.5\"}}";
        DoubanMetadataProvider provider = new DoubanMetadataProvider(service);

        assertNull(provider.detail(RESOURCE, new Identity(Source.DOUBAN, MediaType.MOVIE, "123"), "zh-CN"));

        provider.search(RESOURCE, new Query("Film A", 2020, MediaType.MOVIE, "zh-CN"));
        assertNull(provider.detail(RESOURCE, new Identity(Source.DOUBAN, MediaType.MOVIE, "123"), "zh-CN"));
    }

    @Test public void providerDetailRejectsNonzeroRStatus() {
        FakeService service = new FakeService();
        service.abstractBody = "{\"r\":1,\"subject\":{\"id\":\"30468961\",\"title\":\"Should Be Ignored\",\"rate\":\"1.0\"}}";
        DoubanMetadataProvider provider = new DoubanMetadataProvider(service);
        assertNull(provider.detail(RESOURCE, new Identity(Source.DOUBAN, MediaType.TV, "30468961"), "zh-CN"));

        Candidate candidate = new Candidate(new Identity(Source.DOUBAN, MediaType.TV, "30468961"), "想见你", 2019, "https://img.example/poster.jpg");
        DetailMetadata fallback = DoubanMetadataProvider.parseDetail(service.abstractBody, candidate);
        assertNotNull(fallback);
        assertEquals("想见你", fallback.title());
        assertNull(fallback.rating());
    }

    @Test public void providerDetailUsesPersistedSnapshotAcrossRestartWithoutExtraSearch() {
        FakeService service = new FakeService();
        service.suggestBody = "[{\"id\":\"30468961\",\"title\":\"想见你\",\"type\":\"tv\",\"year\":\"2019\",\"img\":\"https://img.example/poster.jpg\"}]";
        DoubanMetadataProvider firstSession = new DoubanMetadataProvider(service);
        firstSession.search(RESOURCE, new Query("想见你", 2019, MediaType.TV, "zh-CN"));
        assertEquals(1, service.suggestCalls);

        service.abstractBody = "{\"r\":0,\"subject\":{\"id\":\"30468961\",\"rate\":\"9.3\"}}";
        DoubanMetadataProvider restartedSession = new DoubanMetadataProvider(service);
        DetailMetadata detail = restartedSession.detail(RESOURCE, new Identity(Source.DOUBAN, MediaType.TV, "30468961"), "zh-CN");
        assertEquals(1, service.suggestCalls);
        assertNotNull(detail);
        assertEquals("想见你", detail.title());
        assertEquals(2019, detail.year());
        assertEquals("https://img.example/poster.jpg", detail.poster());
        assertEquals(9.3, detail.rating().value(), 0.01);
    }
}
