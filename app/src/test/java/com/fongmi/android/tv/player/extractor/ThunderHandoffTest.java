package com.fongmi.android.tv.player.extractor;

import static org.junit.Assert.*;

import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.Flag;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.model.SiteViewModel;
import com.fongmi.android.tv.playback.vod.VodPlaybackController;
import com.fongmi.android.tv.player.Source;
import com.fongmi.android.tv.setting.PlayerSetting;
import com.fongmi.android.tv.utils.TorrentUrl;
import com.fongmi.android.tv.web.WebHomeInlineVodStore;
import com.github.catvod.crawler.Spider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = ThunderOwnershipTest.TestApp.class, shadows = ThunderOwnershipTest.Sdk.class)
public class ThunderHandoffTest {
    private final List<String> spiderIds = new ArrayList<>();
    private final CountDownLatch entered = new CountDownLatch(1);
    private final CountDownLatch unblock = new CountDownLatch(1);
    private List<Site> savedSites;
    private final Spider spider = new Spider() {
        @Override public String playerContent(String flag, String id, List<String> vipFlags) throws Exception {
            spiderIds.add(id);
            if (id.startsWith("late")) {
                entered.countDown();
                if (!unblock.await(4, TimeUnit.SECONDS)) throw new AssertionError("Unreleased spider");
            }
            if (id.endsWith("broken")) throw new IllegalArgumentException("Unavailable");
            if (id.equals("direct-http")) return "{\"url\":\"thunder://direct-fixture\",\"parse\":1,\"playUrl\":\"https://parse.test/\"}";
            return "{\"url\":\"magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567\"}";
        }
    };

    @Before public void install() {
        new ThunderOwnershipTest().reset();
        Site site = new Site() {
            @Override public Integer getType() { return 3; }
            @Override public String getKey() { return "fixture"; }
            @Override public Site recent() { return this; }
            @Override public Spider spider() { return spider; }
            @Override public Map<String, String> getHeader() { return Map.of("Authorization", "Basic fixture"); }
        };
        Site direct = new Site() {
            @Override public Integer getType() { return 1; }
            @Override public String getKey() { return "direct"; }
            @Override public Map<String, String> getHeader() { return Map.of("Authorization", "Basic direct-fixture"); }
        };
        Site directJx = new Site() {
            @Override public Integer getType() { return 1; }
            @Override public String getKey() { return "direct-jx"; }
            @Override public String getPlayUrl() { return "https://jx.example.test/?url="; }
        };
        savedSites = ReflectionHelpers.getField(VodConfig.get(), "sites");
        ReflectionHelpers.setField(VodConfig.get(), "sites", List.of(site, direct, directJx));
    }

    @After public void restore() {
        Source.get().stop();
        ReflectionHelpers.setField(VodConfig.get(), "sites", savedSites);
    }

    private Result play(String id) throws Exception {
        return SiteApi.playerContent("fixture", "line", id, PlayerSetting.EXO);
    }

    @Test public void isolatedInlineAndDirectResolversLeaveForegroundRequestAlive() throws Exception {
        Thunder.Request foreground = Source.get().begin();
        try {
            String url = "https://example.test/preview.mp4";
            for (String key : List.of("direct", WebHomeInlineVodStore.KEY)) {
                Result preview = SiteApi.playerContentIsolated(key, "line", url, PlayerSetting.EXO);
                assertEquals(url, preview.getRealUrl());
                assertTrue(Source.get().isCurrent(foreground));
            }
        } finally {
            Source.get().cancel(foreground);
        }
    }

    @Test public void pushReopensSelectedFileUsingOriginalMagnet() throws Exception {
        String magnet = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567";
        String selected = new TorrentUrl(magnet, "episode.mkv", 0).url();
        Result result = SiteApi.playerContent(SiteApi.PUSH, "line", selected, PlayerSetting.EXO);
        assertTrue(result.isThunderStream());
        assertEquals("http://127.0.0.1/episode.mkv", result.getRealUrl());
        assertEquals(selected, result.getResolvedEpisodes().get(0).getUrl());
    }

    @Test public void selectedStreamKeepsOriginalSpiderIdAndNoOriginHeaders() throws Exception {
        Result result = play(new TorrentUrl("opaque?key=a&b", "episode.mkv", 0).url());
        assertEquals(List.of("opaque?key=a&b"), spiderIds);
        assertEquals("http://127.0.0.1/episode.mkv", result.getRealUrl());
        assertEquals("opaque?key=a&b", TorrentUrl.original(result.getResolvedEpisodes().get(0).getUrl()));
        assertTrue(result.getHeader().isEmpty());
    }

    @Test public void failedSpiderLeavesExistingStreamAlive() throws Exception {
        play("first");
        assertThrows(IllegalArgumentException.class, () -> play("broken"));
        assertTrue(ThunderOwnershipTest.Sdk.deleted.isEmpty());
    }

    @Test public void staleSpiderCannotRestartAfterNewerRequest() throws Exception {
        try (var pool = Executors.newSingleThreadExecutor()) {
            var late = pool.submit(() -> play("late"));
            try {
                assertTrue(entered.await(3, TimeUnit.SECONDS));
                play("new");
            } finally {
                unblock.countDown();
            }
            ExecutionException error = assertThrows(ExecutionException.class, () -> late.get(3, TimeUnit.SECONDS));
            assertTrue(error.getCause() instanceof CancellationException);
            assertEquals(1, ThunderOwnershipTest.Sdk.tasks.size());
            assertTrue(ThunderOwnershipTest.Sdk.deleted.isEmpty());
        }
    }

    @Test public void savedSelectionRestoresWithinOriginalLine() {
        Flag line = Flag.create("line", "One$first#Two$opaque-id#Three$last");
        String saved = new TorrentUrl("opaque-id", "episode.mkv", 0).url();
        VodPlaybackController.restoreTorrentSelection(List.of(line), line, saved);
        var match = VodPlaybackController.resolveExplicitEpisode(List.of(line), line, saved);
        assertNotNull(match);
        assertEquals(saved, match.episode().getUrl());
        assertEquals("first", line.getEpisodes().get(0).getUrl());
        assertEquals("last", line.getEpisodes().get(2).getUrl());
    }

    @Test public void firstLegacySelectionMigrationPreservesHistoryPositionExactly() {
        Flag line = Flag.create("line", "Film$opaque-id");
        History history = new History();
        String old = "magnet:///cache/thunder/ed106eb7e0e12ab08b2b8998bfdb40ca/source.torrent?name=episode.mkv&index=1";
        history.setEpisodeUrl(old);
        history.setVodRemarks("Film");
        history.setPosition(321000);
        history.setDuration(1000000);
        Episode restored = VodPlaybackController.restoreTorrent(line, old);
        assertNotNull(restored);
        assertTrue(VodPlaybackController.matchesHistoryEpisode(history, restored, true));
        assertTrue(VodPlaybackController.matchesHistoryEpisode(history, restored, false));
        assertEquals(321000, history.getPosition());
        assertEquals(1000000, history.getDuration());
        Episode nested = Episode.create("Film", new TorrentUrl("opaque-id", "Season 1/episode.mkv", 1).url());
        assertTrue(VodPlaybackController.matchesHistoryEpisode(history, nested, true));
        history.setEpisodeUrl(restored.getUrl());
        assertTrue(VodPlaybackController.matchesHistoryEpisode(history, nested, false));
        history.setEpisodeUrl(new TorrentUrl("opaque-id", "episode.mkv", 1).url());
        assertFalse(VodPlaybackController.matchesHistoryEpisode(history, nested, false));
        history.setEpisodeUrl(old);
        assertFalse(VodPlaybackController.matchesHistoryEpisode(history, Episode.create("Film", new TorrentUrl("other-id", "episode.mkv", 1).url()), false));
        assertFalse(VodPlaybackController.matchesHistoryEpisode(history, Episode.create("Film", new TorrentUrl("opaque-id", "different.mkv", 1).url()), false));
        assertFalse(VodPlaybackController.matchesHistoryEpisode(history, Episode.create("Film", new TorrentUrl("opaque-id", "episode.mkv", 2).url()), false));
    }

    @Test public void siteApiDecodedHttpPreservesSiteHeadersAndParseWithoutNativeTask() throws Exception {
        ThunderOwnershipTest.Sdk.decoded = "https://media.test/film.mp4";
        Result result = play("direct-http");
        assertEquals("https://media.test/film.mp4", result.getUrl().v());
        assertEquals(Integer.valueOf(1), result.getParse());
        assertEquals("https://parse.test/", result.getPlayUrl());
        assertEquals("Basic fixture", result.getHeader().get("Authorization"));
        assertFalse(result.isThunderStream());
        assertEquals(0, ThunderOwnershipTest.Sdk.downloadCalls);
        assertTrue(ThunderOwnershipTest.Sdk.tasks.isEmpty());
    }

    @Test public void directSiteDecodedThunderRecomputesParseWithoutStealingThunderStream() throws Exception {
        ThunderOwnershipTest.Sdk.decoded = "https://media.example.test/film.mp4";
        Result directVideo = SiteApi.playerContent("direct", "line", "thunder://direct-fixture", PlayerSetting.EXO);
        assertEquals("https://media.example.test/film.mp4", directVideo.getUrl().v());
        assertEquals(Integer.valueOf(0), directVideo.getParse());
        assertFalse(directVideo.isThunderStream());
        assertEquals("Basic direct-fixture", directVideo.getHeader().get("Authorization"));
        assertEquals(0, ThunderOwnershipTest.Sdk.downloadCalls);

        ThunderOwnershipTest.Sdk.decoded = "https://media.example.test/watch/12345";
        Result directPage = SiteApi.playerContent("direct", "line", "thunder://direct-fixture", PlayerSetting.EXO);
        assertEquals("https://media.example.test/watch/12345", directPage.getUrl().v());
        assertEquals(Integer.valueOf(1), directPage.getParse());
        assertFalse(directPage.isThunderStream());

        ThunderOwnershipTest.Sdk.decoded = "https://media.example.test/film.mp4";
        Result jxVideo = SiteApi.playerContent("direct-jx", "line", "thunder://direct-fixture", PlayerSetting.EXO);
        assertEquals("https://media.example.test/film.mp4", jxVideo.getUrl().v());
        assertEquals("https://jx.example.test/?url=", jxVideo.getPlayUrl());
        assertEquals(Integer.valueOf(1), jxVideo.getParse());
        assertFalse(jxVideo.isThunderStream());

        Result ftpStream = SiteApi.playerContent("direct-jx", "line", "thunder://QUFmdHA6Ly9leGFtcGxlLnRlc3QvZmlsbS5tcDRaWg==", PlayerSetting.EXO);
        assertEquals("http://127.0.0.1/film.mp4", ftpStream.getUrl().v());
        assertEquals(Integer.valueOf(0), ftpStream.getParse());
        assertEquals("", ftpStream.getPlayUrl());
        assertTrue(ftpStream.isThunderStream());
        assertTrue(ftpStream.getHeader().isEmpty());
        assertFalse(new Thunder().match(android.net.Uri.parse("ftp://example.test/film.mp4")));
    }

    private static final class Model extends SiteViewModel implements AutoCloseable {
        @Override public void close() { onCleared(); }

        void drainWorker() throws Exception {
            java.util.concurrent.ExecutorService executor = ReflectionHelpers.getField(this, "playerExecutor");
            executor.submit(() -> {}).get(5, TimeUnit.SECONDS);
        }

        void deliver() throws Exception {
            drainWorker();
            ShadowLooper.idleMainLooper();
        }
    }

    @Test public void cancellationBetweenWorkerAndUiRetainsCurrentStream() throws Exception {
        play("first");
        var playing = ThunderOwnershipTest.Sdk.tasks.get(0);
        try (Model model = new Model()) {
            model.playerContent("fixture", "line", "second");
            model.drainWorker();
            assertEquals(2, ThunderOwnershipTest.Sdk.tasks.size());
            model.cancelPlayerContent();
            model.deliver();
            assertFalse(ThunderOwnershipTest.Sdk.deleted.contains(playing));
            assertEquals(List.of(ThunderOwnershipTest.Sdk.tasks.get(1)), ThunderOwnershipTest.Sdk.deleted);
            assertNull(model.getPlayer().getValue());
        }
    }

    @Test public void externalStopFencesLateSpiderError() throws Exception {
        try (Model model = new Model()) {
            model.playerContent("fixture", "line", "late-broken");
            assertTrue(entered.await(3, TimeUnit.SECONDS));
            Source.get().stop();
            unblock.countDown();
            model.deliver();
            assertNull(model.getPlayer().getValue());
        } finally {
            unblock.countDown();
        }
    }

    @Test public void stopAfterWorkerFailureButBeforeUiDeliveryFencesTheError() throws Exception {
        try (Model model = new Model()) {
            model.playerContent("fixture", "line", "broken");
            model.drainWorker();
            Source.get().stop();
            model.deliver();
            assertNull(model.getPlayer().getValue());
        }
    }

    @Test public void replacedSiblingSelectionRespectsNewestRequestWhileMetadataIsPending() throws Exception {
        try (Model model = new Model()) {
            model.playerContent("fixture", "line", "opaque-id");
            model.deliver();
            var files = model.getPlayer().getValue().getResolvedEpisodes();
            model.playerContent("fixture", "line", files.get(1).getUrl());
            model.playerContent("fixture", "line", files.get(0).getUrl());
            model.deliver();
            assertEquals(List.of("opaque-id"), spiderIds);
            assertEquals(1, ThunderOwnershipTest.Sdk.parsed);
            assertEquals("http://127.0.0.1/episode.mkv", model.getPlayer().getValue().getRealUrl());
        }
    }

    @Test public void pickingSecondFileReusesResolvedSourceAndMetadata() throws Exception {
        try (Model model = new Model()) {
            model.playerContent("fixture", "line", "opaque-id");
            model.deliver();
            Flag line = Flag.create("line", "One$first#Two$opaque-id#Three$last");
            line.toggle(true, line.getEpisodes().get(1));
            Result initial = model.getPlayer().getValue();
            assertEquals(2, initial.getResolvedEpisodes().size());
            Episode first = VodPlaybackController.applyTorrentFiles(line, initial, false);
            assertEquals("episode.mkv", first.getName());
            Episode next = line.getEpisodes().get(2);
            assertEquals("Season 1/part 2+&.mkv", TorrentUrl.from(next.getUrl()).name());
            line.toggle(true, next);
            model.playerContent("fixture", "line", next.getUrl());
            model.deliver();
            Result other = model.getPlayer().getValue();
            assertEquals("http://127.0.0.1/part 2+&.mkv", other.getRealUrl());
            assertEquals(List.of("opaque-id"), spiderIds);
            assertEquals(1, ThunderOwnershipTest.Sdk.parsed);
            assertEquals(next.getUrl(), VodPlaybackController.applyTorrentFiles(line, other, false).getUrl());
            assertEquals(4, line.getEpisodes().size());
            assertEquals(2, line.getPosition());
            assertEquals("last", line.getEpisodes().get(3).getUrl());
        }
    }
}
