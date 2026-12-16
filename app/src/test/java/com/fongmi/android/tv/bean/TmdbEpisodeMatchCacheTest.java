package com.fongmi.android.tv.bean;

import com.fongmi.android.tv.ui.helper.TmdbEpisodeManualMatch.Anchor;
import org.junit.Test;
import java.util.List;
import static org.junit.Assert.*;

public class TmdbEpisodeMatchCacheTest {
    private static TmdbEpisodeMatchCache.Scope scope(int config, String site, String vod, String title, String flag) {
        return new TmdbEpisodeMatchCache.Scope(config, site, vod, title, flag);
    }
    private final TmdbEpisodeMatchCache.Scope scope = scope(1, "site", "vod", "剧名", "line#0");
    private final List<Anchor> anchors = List.of(new Anchor(0, "正片", 2, 3, false));

    @Test public void jsonRoundTripPreservesChineseAndSingleChoice() {
        var cache = new TmdbEpisodeMatchCache();
        cache.put(scope, 123, "tv", anchors);
        assertEquals(anchors, TmdbEpisodeMatchCache.objectFrom(cache.toJson()).find(scope, 123, "tv"));
    }

    @Test public void sameScopeSaveReplacesOnlyThatLine() {
        var cache = new TmdbEpisodeMatchCache();
        var other = scope(1, "site", "vod", "剧名", "line#1");
        cache.put(scope, 123, "tv", anchors);
        cache.put(other, 123, "tv", anchors);
        var replacement = List.of(new Anchor(1, "第二集", 2, 4, true));
        cache.put(scope, 123, "tv", replacement);
        assertEquals(replacement, cache.find(scope, 123, "tv"));
        assertEquals(anchors, cache.find(other, 123, "tv"));
    }

    @Test public void configSiteVodTitleAndFlagAreIndependentDimensions() {
        var cache = new TmdbEpisodeMatchCache();
        cache.put(scope, 123, "tv", anchors);
        for (var other : List.of(scope(2,"site","vod","剧名","line#0"), scope(1,"other","vod","剧名","line#0"), scope(1,"site","other","剧名","line#0"), scope(1,"site","vod","other","line#0"), scope(1,"site","vod","剧名","line#1"))) {
            assertTrue(cache.find(other, 123, "tv").isEmpty());
        }
    }

    @Test public void delimiterCharactersDoNotCollide() {
        var cache = new TmdbEpisodeMatchCache();
        var first = scope(1,"a|b","c","d","e");
        var second = scope(1,"a","b|c","d","e");
        cache.put(first, 123, "tv", anchors);
        assertTrue(cache.find(second, 123, "tv").isEmpty());
    }

    @Test public void identityChangeRemovesOldMatchesButSameIdentityKeepsThem() {
        var cache = new TmdbEpisodeMatchCache();
        cache.put(scope, 123, "tv", anchors);
        assertFalse(cache.removeIfMediaChanged(scope, 123, "tv"));
        assertTrue(cache.find(scope, 456, "tv").isEmpty());
        assertTrue(cache.removeIfMediaChanged(scope, 456, "tv"));
        assertTrue(cache.find(scope, 123, "tv").isEmpty());
    }

    @Test public void movieWithSameIdCannotReuseTvMatch() {
        var cache = new TmdbEpisodeMatchCache();
        cache.put(scope, 123, "tv", anchors);
        assertTrue(cache.removeIfMediaChanged(scope, 123, "movie"));
        assertTrue(cache.find(scope, 123, "movie").isEmpty());
    }

    @Test public void removeAndEmptySaveAreIdempotent() {
        var cache = new TmdbEpisodeMatchCache();
        cache.put(scope, 123, "tv", anchors);
        cache.remove(scope);
        cache.remove(scope);
        assertTrue(cache.find(scope, 123, "tv").isEmpty());
        cache.put(scope, 123, "tv", anchors);
        cache.put(scope, 123, "tv", List.of());
        assertTrue(cache.find(scope, 123, "tv").isEmpty());
    }

    @Test public void malformedUnsupportedAndMissingJsonAreSafe() {
        for (String raw : List.of("", "broken", "null", "[]", "{}", "{\"version\":99,\"items\":{}}")) {
            assertTrue(TmdbEpisodeMatchCache.objectFrom(raw).find(scope, 123, "tv").isEmpty());
        }
    }

    @Test public void legacyAnchorWithoutSpreadDefaultsToTrue() {
        var cache = new TmdbEpisodeMatchCache();
        cache.put(scope, 123, "tv", List.of(new Anchor(0, "正片", 1, 1, true)));
        String raw = cache.toJson().replace(",\"spread\":true", "");
        assertTrue(TmdbEpisodeMatchCache.objectFrom(raw).find(scope, 123, "tv").get(0).spread());
    }

    @Test public void invalidScopeOrTargetCannotCreateSharedFallback() {
        var cache = new TmdbEpisodeMatchCache();
        cache.put(scope(1,"","vod","title","flag"), 123, "tv", anchors);
        assertTrue(cache.find(scope(1,"","vod","title","flag"), 123, "tv").isEmpty());
        cache.put(scope, 123, "tv", List.of(new Anchor(0,"a",-1,1,true)));
        assertTrue(cache.find(scope,123,"tv").isEmpty());
    }
}
