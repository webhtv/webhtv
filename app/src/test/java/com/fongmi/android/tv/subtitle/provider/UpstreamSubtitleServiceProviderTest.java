package com.fongmi.android.tv.subtitle.provider;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import androidx.media3.common.C;
import androidx.media3.common.MimeTypes;

import com.fongmi.android.tv.bean.SubtitleSearchItem;
import com.fongmi.android.tv.setting.SubtitleServiceSetting.Option;
import com.fongmi.android.tv.setting.SubtitleServiceSetting.Service;
import com.fongmi.android.tv.subtitle.SubtitleRanker;
import com.fongmi.android.tv.subtitle.model.SubtitleAsset;
import com.fongmi.android.tv.subtitle.model.SubtitleCandidate;
import com.fongmi.android.tv.subtitle.model.SubtitleContext;
import com.fongmi.android.tv.subtitle.model.SubtitleQuery;
import com.fongmi.android.tv.subtitle.model.SubtitleQuerySource;
import com.fongmi.android.tv.subtitle.model.SubtitleStrictness;

import org.junit.Test;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

public class UpstreamSubtitleServiceProviderTest {

    @Test
    public void defaultRegistryUsesOnlyUpstreamSubtitleServiceProvider() {
        SubtitleProviderRegistry registry = new SubtitleProviderRegistry();
        assertEquals(List.of(UpstreamSubtitleServiceProvider.NAME), registry.providerNames());
    }

    @Test
    public void disabledServicesPreventSearchAndSkipResolution() throws Exception {
        FakeGateway gateway = new FakeGateway(List.of());
        UpstreamSubtitleServiceProvider provider = new UpstreamSubtitleServiceProvider(gateway);
        SubtitleContext context = movieContext("流浪地球", "The Wandering Earth", 2019, "zh-Hans");

        assertFalse(provider.isEnabled());
        assertTrue(provider.search(query("流浪地球"), context).isEmpty());
        assertEquals(0, gateway.searchQueries.size());
    }

    @Test
    public void searchBuildsCanonicalAndOriginalEpisodeQueriesAndMapsCandidates() throws Exception {
        Option xunlei = new Option(Service.XUNLEI, true, "");
        Option subdl = new Option(Service.SUBDL, true, "key");
        FakeGateway gateway = new FakeGateway(List.of(xunlei, subdl));
        gateway.searchItems.add(SubtitleSearchItem.result(Service.XUNLEI, 1, "权力的游戏.S01E02.简中.srt", "https://sub.test/ep2.srt", "简体中文"));
        gateway.searchItems.add(SubtitleSearchItem.result(Service.SUBDL, 2, "Game.of.Thrones.English.zip", "https://dl.subdl.com/ep2.zip", "en"));
        UpstreamSubtitleServiceProvider provider = new UpstreamSubtitleServiceProvider(gateway);
        SubtitleContext context = episodeContext("权力的游戏", "Game of Thrones", 2011, 1, 2, "zh-Hans");

        List<SubtitleCandidate> candidates = provider.search(query("权力的游戏 S01E02"), context);

        assertEquals(2, gateway.searchQueries.size());
        assertEquals(new com.fongmi.android.tv.api.SubtitleQuery("权力的游戏", "1", "2"), gateway.searchQueries.get(0));
        assertEquals(new com.fongmi.android.tv.api.SubtitleQuery("Game of Thrones", "1", "2"), gateway.searchQueries.get(1));
        assertEquals(2, candidates.size());
        assertEquals(UpstreamSubtitleServiceProvider.NAME, candidates.get(0).getProvider());
        assertEquals("srt", candidates.get(0).getFormat());
        assertEquals(1, candidates.get(0).getSeasonNumber());
        assertEquals(2, candidates.get(0).getEpisodeNumber());
        assertEquals(1, candidates.get(1).getSeasonNumber());
        assertEquals(2, candidates.get(1).getEpisodeNumber());

        SubtitleRanker ranker = new SubtitleRanker();
        List<SubtitleCandidate> ranked = ranker.rank(candidates, context);
        SubtitleCandidate picked = ranker.pickBest(ranked, context);
        assertNotNull(picked);
        assertEquals("权力的游戏.S01E02.简中.srt", picked.getDisplayName());
    }

    @Test
    public void resolveAssrtDetailAndMultiFileZipPicksMatchingEpisodeAndLanguage() throws Exception {
        Option assrt = new Option(Service.ASSRT, true, "token-123");
        FakeGateway gateway = new FakeGateway(List.of(assrt));
        gateway.searchItems.add(SubtitleSearchItem.result(Service.ASSRT, 42, "三体.S01E05.特效字幕包", "", "简体中文"));
        gateway.detailItems.add(SubtitleSearchItem.result(Service.ASSRT, 42, "三体.S01E05.pack.zip", "https://assrt.test/pack.zip", "简体中文"));
        gateway.downloadedItems.add(SubtitleSearchItem.from(0, "三体.S01E04.chs.srt", "/cache/subtitle/e04.srt", "简体中文"));
        gateway.downloadedItems.add(SubtitleSearchItem.from(0, "三体.S01E05.eng.srt", "/cache/subtitle/e05.en.srt", "en"));
        gateway.downloadedItems.add(SubtitleSearchItem.from(0, "三体.S01E05.chs.ass", "/cache/subtitle/e05.zh.ass", "简体中文"));

        UpstreamSubtitleServiceProvider provider = new UpstreamSubtitleServiceProvider(gateway);
        SubtitleContext context = episodeContext("三体", "Three-Body", 2023, 1, 5, "zh-Hans");
        List<SubtitleCandidate> candidates = provider.search(query("三体"), context);
        assertEquals(1, candidates.size());

        SubtitleProviderRegistry registry = new SubtitleProviderRegistry(provider);
        SubtitleAsset asset = registry.resolve(candidates.get(0), context);
        assertNotNull(asset);
        assertEquals("/cache/subtitle/e05.zh.ass", asset.getLocalPath());
        assertEquals("zh-Hans", asset.getLanguage());
        assertEquals(MimeTypes.TEXT_SSA, asset.getMimeType());
        assertEquals(C.SELECTION_FLAG_FORCED, asset.getSelectionFlag());
        assertEquals(42, gateway.lastDetailId);
        assertEquals("https://assrt.test/pack.zip", gateway.lastLoadedUrl);

        // Disabling ASSRT after search must block resolution
        gateway.optionsByService.put(Service.ASSRT, new Option(Service.ASSRT, false, "token-123"));
        assertNull(registry.resolve(candidates.get(0), context));
    }

    private static SubtitleQuery query(String text) {
        return new SubtitleQuery(text, text, "zh-Hans", SubtitleQuerySource.SOURCE_TITLE, SubtitleStrictness.NORMAL, 0, -1, -1);
    }

    private static SubtitleContext movieContext(String title, String original, int year, String lang) {
        return SubtitleContext.builder()
                .canonicalTitle(title)
                .originalTitle(original)
                .mediaType("movie")
                .year(year)
                .preferredLanguage(lang)
                .build();
    }

    private static SubtitleContext episodeContext(String title, String original, int year, int season, int episode, String lang) {
        return SubtitleContext.builder()
                .canonicalTitle(title)
                .originalTitle(original)
                .mediaType("tv")
                .year(year)
                .seasonNumber(season)
                .episodeNumber(episode)
                .preferredLanguage(lang)
                .build();
    }

    private static final class FakeGateway implements UpstreamSubtitleServiceProvider.Gateway {
        private final List<Option> ready;
        private final Map<Service, Option> optionsByService = new EnumMap<>(Service.class);
        private final List<com.fongmi.android.tv.api.SubtitleQuery> searchQueries = new ArrayList<>();
        private final List<SubtitleSearchItem> searchItems = new ArrayList<>();
        private final List<SubtitleSearchItem> detailItems = new ArrayList<>();
        private final List<SubtitleSearchItem> downloadedItems = new ArrayList<>();
        private int lastDetailId;
        private String lastLoadedUrl;

        private FakeGateway(List<Option> ready) {
            this.ready = ready;
            for (Option option : ready) optionsByService.put(option.service(), option);
        }

        @Override
        public List<Option> readyOptions() {
            return ready;
        }

        @Override
        public Option option(Service service) {
            return optionsByService.get(service);
        }

        @Override
        public List<SubtitleSearchItem> search(List<Option> options, com.fongmi.android.tv.api.SubtitleQuery query) {
            searchQueries.add(query);
            return searchQueries.size() == 1 ? new ArrayList<>(searchItems) : List.of();
        }

        @Override
        public List<SubtitleSearchItem> detail(Option option, int subtitleId) {
            lastDetailId = subtitleId;
            return new ArrayList<>(detailItems);
        }

        @Override
        public List<SubtitleSearchItem> loadSubtitle(Option option, SubtitleSearchItem item) {
            lastLoadedUrl = item.getUrl();
            return new ArrayList<>(downloadedItems);
        }
    }
}
