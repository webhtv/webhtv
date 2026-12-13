package com.fongmi.android.tv.webdav;

import com.google.gson.JsonObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.fongmi.android.tv.webdav.WebDavPcSyncDocument.*;
import static org.junit.Assert.*;

public class WebDavPcDataAdapterTest {
    private static final String SOURCE = "https://catalog.example.net/vod";
    private static final String SOURCE_DIGEST = "b9e327ae3ab1d6171f8b204fe24636eb441c3cc540477d3ca906d415398b16a0";
    private static final String EPISODE = "https://cdn.example.net/one.mp4?token=never-publish";
    private static final String EPISODE_DIGEST = "627b32540e5c8d6808fdc6179959df7720c5798dc95938e2f8e329e0f029160d";
    private static final WebDavPcSyncSelection ALL = new WebDavPcSyncSelection(true, true, true);
    private static final WebDavPcSyncSelection HISTORY = new WebDavPcSyncSelection(true, false, false);
    private static final WebDavPcSyncSelection FAVORITES = new WebDavPcSyncSelection(false, true, false);
    private static final WebDavPcSyncSelection SUBSCRIPTIONS = new WebDavPcSyncSelection(false, false, true);
    private static final WebDavCrypto.Check OPEN = () -> {};
    private final MemoryStore store = new MemoryStore();
    private final WebDavPcDataAdapter adapter = new WebDavPcDataAdapter(store, () -> store.playbackActive, () -> store.removals);

    @Test public void capturesOnlyPortableHistoryAndVodFavoritesWithoutPrivateMaterial() throws Exception {
        store.add("Config", config(73, SOURCE + "/", "Catalogue", 1000));
        store.add("Config", config(74, "http://192.168.1.4/config", "LAN", 1500));
        store.add("Config", config(75, "https://alice:fixture-only@catalog.example.net/vod", "Auth", 1500));
        store.add("Config", config(76, "https://catalog.example.net/c?access_token=fixture-only", "Signed", 1500));
        store.add("Config", config(77, "file:///local/config.json", "Local", 1500));
        store.add("History", history(73, "show", EPISODE, 1200));
        store.add("History", history(74, "local-show", EPISODE, 1200));
        store.add("Keep", keep(73, "show", 0, 2000));
        store.add("Keep", keep(73, "live", 1, 2000));

        WebDavPcDataAdapter.Snapshot snapshot = capture(ALL);
        assertEquals(2, snapshot.document.history.size());
        HistoryItem item = snapshot.document.history.values().stream()
                .filter(h -> SOURCE_DIGEST.equals(h.sourceDigest())).findFirst().orElseThrow();
        assertEquals(EPISODE_DIGEST, item.episodeId());
        assertEquals("demo", item.siteKey());
        assertEquals("show", item.vodId());
        assertEquals(12_345, item.positionMs());
        assertEquals(94_000, item.durationMs());
        assertEquals(1200, item.updatedAt());
        HistoryItem lanItem = snapshot.document.history.values().stream()
                .filter(h -> "local-show".equals(h.vodId())).findFirst().orElseThrow();
        assertEquals(WebDavPcSyncCodec.sourceDigest("http://192.168.1.4/config"), lanItem.sourceDigest());
        assertEquals(EPISODE_DIGEST, lanItem.episodeId());
        assertEquals(1, snapshot.document.favorites.size());
        assertEquals("vod", snapshot.document.favorites.values().iterator().next().kind());
        assertEquals(1, snapshot.document.subscriptions.size());
        String json = new String(WebDavPcSyncCodec.encode(snapshot.document), StandardCharsets.UTF_8);
        for (String privateValue : List.of(EPISODE, "never-publish", "fixture-only", "localhost", "192.168", "cookie", "\"script\"", "android-cid", "syncIdentity", "\"cid\"")) {
            assertFalse(privateValue + ":" + json, json.contains(privateValue));
        }
    }

    @Test public void doesNotExportAmbiguousSourceOrFavoriteIdentity() throws Exception {
        store.add("Config", config(1, SOURCE, "First", 1500));
        store.add("Config", config(2, SOURCE + "/", "Same origin", 1500));
        store.add("Config", config(3, "https://other.example.org/vod", "Other", 1500));
        store.add("History", history(1, "show", EPISODE, 1200));
        store.add("Keep", keep(1, "show", 0, 2000));
        store.add("Keep", keep(3, "show", 0, 2000));
        WebDavPcDataAdapter.Snapshot snapshot = capture(ALL);
        assertTrue(snapshot.document.history.isEmpty());
        assertTrue(snapshot.document.favorites.isEmpty());
        assertEquals(1, snapshot.document.subscriptions.size());
        assertTrue(snapshot.skipped >= 4);
    }

    @Test public void appliesOnlyExactHistoryAndKeepsLocalPlaybackFields() throws Exception {
        store.add("Config", config(73, SOURCE, "Catalogue", 1000));
        JsonObject local = history(73, "show", EPISODE, 1200);
        store.add("History", local);
        HistoryItem progress = incoming("show", EPISODE_DIGEST, 2500);
        HistoryItem unknownSource = new HistoryItem(WebDavPcSyncCodec.sourceDigest("https://missing.example.net/vod"),
                "demo", "orphan", "Orphan", "", "direct", "Ep 1", EPISODE_DIGEST, 10_000L, 90_000L, 2600, false, "", 0, "");
        HistoryItem noIdentity = new HistoryItem(SOURCE_DIGEST, "demo", "blank", "Blank", "", "direct", "", "",
                10_000L, 90_000L, 2800, false, "", 0, "");
        WebDavPcDataAdapter.ApplyResult result = adapter.apply(capture(HISTORY), document(progress, unknownSource, noIdentity), HISTORY, OPEN);
        assertEquals(1, result.downloaded);
        assertEquals(2, result.skipped);
        JsonObject saved = store.tables.get("History").get(0);
        assertEquals(35_000L, saved.get("position").getAsLong());
        assertEquals(94_100L, saved.get("duration").getAsLong());
        assertEquals("Same episode", saved.get("vodRemarks").getAsString());
        assertEquals(2500, saved.get("createTime").getAsLong());
        for (String key : List.of("key", "cid", "episodeUrl", "playerType", "speed", "scale", "opening", "ending")) {
            assertEquals(key, local.get(key), saved.get(key));
        }
    }

    @Test public void exactMetadataBackfillThenEpisodeSwitchReplacesOldEpisodeCoordinates() throws Exception {
        store.add("Config", config(73, SOURCE, "Catalogue", 1000));
        store.add("History", history(73, "show", EPISODE, 1200));
        HistoryItem seven = new HistoryItem(SOURCE_DIGEST, "demo", "show", "Synthetic film", "", "direct",
                "S02E07", EPISODE_DIGEST, 15000, 94000, 2000, false, "2019", 42, "tv");
        WebDavPcDataAdapter.ApplyResult first = adapter.apply(capture(HISTORY), document(seven), HISTORY, OPEN);
        JsonObject row = store.tables.get("History").get(0);
        assertEquals(2, row.get("tmdbSeasonNumber").getAsInt());
        assertEquals(7, row.get("tmdbEpisodeNumber").getAsInt());
        assertEquals(42, row.get("tmdbId").getAsInt());
        assertEquals(EPISODE, row.get("episodeUrl").getAsString());
        HistoryItem eight = new HistoryItem(SOURCE_DIGEST, "demo", "show", "Synthetic film", "", "direct",
                "S02E08(2.3 GB)", WebDavPcSyncCodec.episodeDigest("eight"), 25000, 94000, 3000, false, "", 0, "");
        WebDavPcDataAdapter.ApplyResult next = adapter.apply(capture(HISTORY, first.confirmed), document(eight), HISTORY, OPEN);
        assertEquals(1, next.downloaded);
        assertEquals(8, row.get("tmdbEpisodeNumber").getAsInt());
        assertEquals(42, row.get("tmdbId").getAsInt());
        HistoryItem nine = new HistoryItem(SOURCE_DIGEST, "demo", "show", "Synthetic film", "", "direct",
                "第9集", WebDavPcSyncCodec.episodeDigest("nine"), 12000, 94000, 4000, false, "", 0, "");
        adapter.apply(capture(HISTORY, next.confirmed), document(nine), HISTORY, OPEN);
        assertEquals(-1, row.get("tmdbSeasonNumber").getAsInt());
        assertEquals(0, row.get("tmdbEpisodeNumber").getAsInt());
        assertEquals("2019", row.get("year").getAsString());
    }

    @Test public void importsNewAndCrossEpisodePcHistoryForLanAndPublicSourcesWithoutDigestUrl() throws Exception {
        String lanUrl = "http://192.168.50.3:8080/tv.json?token=secret-lan";
        String lanDigest = WebDavPcSyncCodec.sourceDigest(lanUrl);
        store.add("Config", config(73, SOURCE, "Catalogue", 1000));
        store.add("Config", config(74, lanUrl, "LAN", 1000));
        store.add("Config", config(75, "https://dormant.example.net/vod", "Dormant", com.fongmi.android.tv.db.dao.ConfigDao.PC_CANDIDATE_TIME));
        JsonObject existing = history(73, "show", EPISODE, 1200);
        store.add("History", existing);
        String nextEpisodeDigest = WebDavPcSyncCodec.episodeDigest("https://cdn.example.net/two.mp4");
        HistoryItem olderEpisode = new HistoryItem(SOURCE_DIGEST, "demo", "show", "Synthetic film", "", "lineA", "Episode 1", EPISODE_DIGEST,
                15_000L, 94_000L, 2000, false, "", 0, "");
        HistoryItem newerEpisode = new HistoryItem(SOURCE_DIGEST, "demo", "show", "Synthetic film", "", "lineB", "Episode 2", nextEpisodeDigest,
                42_000L, 95_000L, 2600, false, "2023", 42, "tv");
        HistoryItem newLanWork = new HistoryItem(lanDigest, "lan-site", "ep-lan", "LAN Drama", "", "lan-line", "第8集", nextEpisodeDigest,
                18_000L, 84_000L, 2700, false, "2019", 765, "tv");
        HistoryItem dormantWork = new HistoryItem(WebDavPcSyncCodec.sourceDigest("https://dormant.example.net/vod"),
                "demo", "dormant-show", "Dormant", "", "direct", "Ep 1", EPISODE_DIGEST, 5_000L, 90_000L, 2800, false, "", 0, "");
        WebDavPcSyncDocument remote = document(olderEpisode, newerEpisode, newLanWork, dormantWork);
        WebDavPcDataAdapter.ApplyResult result = adapter.apply(capture(HISTORY), remote, HISTORY, OPEN);
        assertEquals(2, result.downloaded);
        assertEquals(2, result.skipped);
        assertEquals(2, store.tables.get("History").size());
        JsonObject upgraded = store.tables.get("History").get(0);
        assertEquals("demo@@@show@@@73", upgraded.get("key").getAsString());
        assertEquals("lineB", upgraded.get("vodFlag").getAsString());
        assertEquals("Episode 2", upgraded.get("vodRemarks").getAsString());
        assertEquals("2023", WebDavDataCodec.text(upgraded, "year"));
        assertEquals(42, upgraded.get("tmdbId").getAsInt());
        assertEquals("", upgraded.get("episodeUrl").getAsString());
        assertEquals(42_000L, upgraded.get("position").getAsLong());
        assertEquals(2600L, upgraded.get("createTime").getAsLong());
        for (String key : List.of("cid", "playerType", "speed", "scale", "opening", "ending")) {
            assertEquals(key, existing.get(key), upgraded.get(key));
        }
        JsonObject created = store.tables.get("History").get(1);
        assertEquals("lan-site@@@ep-lan@@@74", created.get("key").getAsString());
        assertEquals(74, created.get("cid").getAsInt());
        assertEquals("LAN Drama", created.get("vodName").getAsString());
        assertEquals("tv", created.get("mediaType").getAsString());
        assertEquals(765, created.get("tmdbId").getAsInt());
        assertEquals("lan-line", created.get("vodFlag").getAsString());
        assertEquals("第8集", created.get("vodRemarks").getAsString());
        assertEquals("", created.get("episodeUrl").getAsString());
        assertEquals(18_000L, created.get("position").getAsLong());
        assertEquals(84_000L, created.get("duration").getAsLong());
        assertEquals(2700L, created.get("createTime").getAsLong());
        // Next idle sync sees the exact imported items via bindings with zero re-download.
        WebDavPcDataAdapter.Snapshot next = capture(HISTORY, result.confirmed);
        assertEquals(2, next.document.history.size());
        assertEquals(newerEpisode, next.document.history.get(newerEpisode.matchKey()));
        assertEquals(newLanWork, next.document.history.get(newLanWork.matchKey()));
        assertEquals(0, adapter.apply(next, document(newerEpisode, newLanWork), HISTORY, OPEN).downloaded);
        // Tombstone from PC deletes the imported row cleanly.
        WebDavPcSyncDocument tomb = new WebDavPcSyncDocument(Map.of(), Map.of(), Map.of(newLanWork.matchKey(), 3000L), Map.of(), Map.of(), null);
        assertEquals(1, adapter.apply(next, tomb, HISTORY, OPEN).deleted);
        assertEquals(1, store.tables.get("History").size());
    }

    @Test public void exportsAndroidHistoryWithTimeUnsetDurationNormalizedToZero() throws Exception {
        store.add("Config", config(73, SOURCE, "Catalogue", 1000));
        JsonObject unsetRow = history(73, "unset-show", EPISODE, 1200);
        unsetRow.addProperty("position", Long.MIN_VALUE + 1);
        unsetRow.addProperty("duration", Long.MIN_VALUE + 1);
        store.add("History", unsetRow);
        WebDavPcDataAdapter.Snapshot snapshot = capture(HISTORY);
        assertEquals(1, snapshot.document.history.size());
        HistoryItem item = snapshot.document.history.values().iterator().next();
        assertEquals(0L, item.positionMs());
        assertEquals(0L, item.durationMs());
    }

    @Test public void appliesExactHistoryTombstoneWithoutDeletingAnotherEpisodeOrNewerRow() throws Exception {
        store.add("Config", config(73, SOURCE, "Catalogue", 1000));
        store.add("History", history(73, "apply", EPISODE, 1200));
        store.add("History", history(73, "different", "https://cdn.example.net/two.mp4", 1200));
        store.add("History", history(73, "newer", EPISODE, 1500));
        WebDavPcDataAdapter.Snapshot before = capture(HISTORY);
        String apply = incoming("apply", EPISODE_DIGEST, 1300).matchKey();
        String different = incoming("different", EPISODE_DIGEST, 1300).matchKey();
        String newer = incoming("newer", EPISODE_DIGEST, 1300).matchKey();
        WebDavPcSyncDocument remote = new WebDavPcSyncDocument(Map.of(), Map.of(), Map.of(apply, 1300L, different, 1400L, newer, 1300L, "season", 9999L), Map.of(), Map.of(), null);
        WebDavPcDataAdapter.ApplyResult result = adapter.apply(before, remote, HISTORY, OPEN);
        assertEquals(1, result.deleted);
        assertEquals(List.of("demo@@@different@@@73", "demo@@@newer@@@73"), store.tables.get("History").stream().map(row -> row.get("key").getAsString()).toList());
    }

    @Test public void retainsLastConfirmedHistoryAcrossEpisodeSwitchForNativeEventsOnly() throws Exception {
        store.add("Config", config(73, SOURCE, "Catalogue", 1000));
        store.add("History", history(73, "show", EPISODE, 1200));
        WebDavPcDataAdapter.Snapshot first = capture(HISTORY);
        first = adapter.apply(first, first.document, HISTORY, OPEN).confirmed;
        String firstKey = first.document.history.firstKey();
        store.tables.get("History").set(0, history(73, "show", "https://cdn.example.net/two.mp4", 1400));
        WebDavPcDataAdapter.Snapshot switched = capture(HISTORY, first);
        assertFalse(switched.document.history.containsKey(firstKey));
        assertTrue(switched.document.historyTombstones.isEmpty());
        switched = adapter.apply(switched, switched.document, HISTORY, OPEN).confirmed;
        String nextKey = switched.document.history.firstKey();
        store.tables.get("History").clear();
        store.events.put("native-season", new WebDavJsonMaster.HistoryDeletion("native-season", "android-cid-73", 0, "season", "", "demo", "show", 2000));
        assertTrue(capture(HISTORY, switched).document.historyTombstones.isEmpty());
        store.events.put("native-item", new WebDavJsonMaster.HistoryDeletion("native-item", "android-cid-73", 0, "item", "", "demo", "show", 2100));
        assertEquals(Map.of(firstKey, 2100L, nextKey, 2100L), capture(HISTORY, switched).document.historyTombstones);
        store.generation = "restored-db";
        assertTrue(capture(HISTORY, switched).document.historyTombstones.isEmpty());
    }

    @Test public void subscriptionApplyPreservesExistingConfigAndSettlesCandidateWithoutEcho() throws Exception {
        JsonObject active = config(73, SOURCE, "Catalogue", 12_000);
        active.addProperty("home", "demo"); active.addProperty("syncAddressAliasesJson", "[]");
        store.add("Config", active.deepCopy());
        SubscriptionItem rename = new SubscriptionItem(SOURCE + "/", "New catalogue title", 15_000);
        SubscriptionItem candidate = new SubscriptionItem("https://other.example.org/api", "New candidate", 999_000);
        WebDavPcSyncDocument remote = subscriptions(rename, candidate);
        WebDavPcDataAdapter.ApplyResult result = adapter.apply(capture(SUBSCRIPTIONS), remote, SUBSCRIPTIONS, OPEN);
        assertEquals(2, result.downloaded);
        JsonObject saved = store.tables.get("Config").get(0);
        for (String key : active.keySet()) if (!key.equals("name")) assertEquals(key, active.get(key), saved.get(key));
        assertEquals(rename.name(), saved.get("name").getAsString());
        JsonObject pending = store.tables.get("Config").get(1);
        assertTrue(pending.get("time").getAsLong() < saved.get("time").getAsLong());
        assertTrue(pending.get("json").isJsonNull());
        assertTrue(store.prefs.isEmpty());
        WebDavPcDataAdapter.Snapshot next = capture(SUBSCRIPTIONS, result.confirmed);
        assertEquals(remote.subscriptions, next.document.subscriptions);
        assertEquals(0, adapter.apply(next, remote, SUBSCRIPTIONS, OPEN).downloaded);
        saved.addProperty("time", 88_000L);
        assertEquals(remote.subscriptions, capture(SUBSCRIPTIONS, result.confirmed).document.subscriptions);
    }

    @Test public void pendingSubscriptionRenameReusesTimestampUntilAcknowledged() throws Exception {
        store.add("Config", config(73, SOURCE, "Catalogue", 1000));
        WebDavPcDataAdapter.Snapshot ack = capture(SUBSCRIPTIONS);
        ack = adapter.apply(ack, ack.document, SUBSCRIPTIONS, OPEN).confirmed;
        store.tables.get("Config").get(0).addProperty("name", "Locally renamed");
        WebDavPcDataAdapter.Snapshot first = capture(SUBSCRIPTIONS, ack);
        WebDavPcDataAdapter.Snapshot retry = capture(SUBSCRIPTIONS, ack);
        assertTrue(first.document.subscriptions.get(SOURCE_DIGEST).updatedAt() > ack.document.subscriptions.get(SOURCE_DIGEST).updatedAt());
        assertEquals(first.document.subscriptions, retry.document.subscriptions);
    }

    @Test public void concurrentProgressIsNotWrittenOverOrFalselyAcknowledged() throws Exception {
        store.add("Config", config(73, SOURCE, "Catalogue", 1000));
        store.add("History", history(73, "show", EPISODE, 1200));
        WebDavPcDataAdapter.Snapshot ack = capture(HISTORY);
        ack = adapter.apply(ack, ack.document, HISTORY, OPEN).confirmed;
        WebDavPcDataAdapter.Snapshot before = capture(HISTORY, ack);
        store.nextTransaction = () -> store.tables.get("History").get(0).addProperty("position", 63_000L);
        WebDavPcDataAdapter.ApplyResult result = adapter.apply(before, document(incoming("show", EPISODE_DIGEST, 4500)), HISTORY, OPEN);
        assertEquals(0, result.downloaded);
        assertEquals(1, result.skipped);
        assertEquals(ack.document.history, result.confirmed.document.history);
        assertEquals(63_000L, capture(HISTORY, result.confirmed).document.history.values().iterator().next().positionMs());
    }

    @Test public void refusesWritesWhenDatabaseGenerationChanges() throws Exception {
        store.add("Config", config(73, SOURCE, "Catalogue", 1000));
        store.add("History", history(73, "show", EPISODE, 1200));
        WebDavPcDataAdapter.Snapshot before = capture(HISTORY);
        store.nextTransaction = () -> store.generation = "restored-db";
        assertThrows(IllegalStateException.class, () -> adapter.apply(before, document(incoming("show", EPISODE_DIGEST, 4500)), HISTORY, OPEN));
        assertEquals(0, store.writes);
    }

    @Test public void importsVodFavoriteUsingUniqueSiteEvidenceWithoutReadingPrivateHistory() throws Exception {
        JsonObject source = config(73, SOURCE, "Catalogue", 1000);
        source.addProperty("json", "{\"sites\":[{\"key\":\"demo\",\"type\":1}]}");
        store.add("Config", source);
        store.prefs.put("viewing_record_sync_enabled", false);
        store.incomplete = "History";
        FavoriteItem vod = new FavoriteItem("vod", "demo", "first", "A film", "Demo", "", 3500);
        FavoriteItem live = new FavoriteItem("live", "demo", "news", "News", null, "", 3600);
        FavoriteItem unknown = new FavoriteItem("vod", "unknown", "first", "A film", null, "", 3600);
        WebDavPcSyncDocument remote = new WebDavPcSyncDocument(Map.of(), Map.of(vod.matchKey(), vod, live.matchKey(), live, unknown.matchKey(), unknown), Map.of(), Map.of(), Map.of(), null);
        WebDavPcDataAdapter.ApplyResult result = adapter.apply(capture(FAVORITES), remote, FAVORITES, OPEN);
        assertEquals(1, result.downloaded);
        assertEquals(2, result.skipped);
        assertEquals(1, store.tables.get("Keep").size());
        assertEquals("demo@@@first@@@73", store.tables.get("Keep").get(0).get("key").getAsString());
        assertEquals(vod, capture(FAVORITES, result.confirmed).document.favorites.get(vod.matchKey()));
        store.tables.get("Keep").clear();
        assertTrue(capture(FAVORITES, result.confirmed).document.favoriteTombstones.isEmpty());
    }

    @Test public void importsFavoriteFromNativeSavedSiteWithoutCachedConfigOrHistory() throws Exception {
        JsonObject source = config(73, SOURCE, "Catalogue", 1000);
        source.remove("json");
        source.addProperty("home", "demo");
        store.add("Config", source);
        store.prefs.put("viewing_record_sync_enabled", false);
        store.incomplete = "History";
        FavoriteItem item = new FavoriteItem("vod", "demo", "new", "A film", "Demo", "", 1500);
        WebDavPcSyncDocument remote = new WebDavPcSyncDocument(Map.of(), Map.of(item.matchKey(), item), Map.of(), Map.of(), Map.of(), null);
        JsonObject competitor = config(74, "https://other.example.net/vod", "Competing source", 1000);
        competitor.addProperty("home", "demo");
        store.add("Config", competitor);
        assertEquals(0, adapter.apply(capture(FAVORITES), remote, FAVORITES, OPEN).downloaded);
        assertTrue(store.tables.getOrDefault("Keep", List.of()).isEmpty());
        store.tables.get("Config").remove(competitor);
        assertEquals(1, adapter.apply(capture(FAVORITES), remote, FAVORITES, OPEN).downloaded);
        assertEquals("demo@@@new@@@73", store.tables.get("Keep").get(0).get("key").getAsString());
    }

    @Test public void skipsIncomingHistoryWhileLocalPlaybackIsActive() throws Exception {
        store.add("Config", config(73, SOURCE, "Catalogue", 1000));
        store.add("History", history(73, "show", EPISODE, 1200));
        WebDavPcDataAdapter.Snapshot before = capture(HISTORY);
        store.playbackActive = true;
        WebDavPcDataAdapter.ApplyResult result = adapter.apply(before, document(incoming("show", EPISODE_DIGEST, 4500)), HISTORY, OPEN);
        assertEquals(0, result.downloaded);
        assertEquals(1, result.skipped);
        assertTrue(result.confirmed.document.history.isEmpty());
        assertEquals(0, store.writes);
    }

    @Test public void emptyDatabaseGetsAVisibleCandidateWithoutAnActiveFallback() throws Exception {
        SubscriptionItem remote = new SubscriptionItem(SOURCE, "Candidate", 15_000);
        WebDavPcDataAdapter.ApplyResult result = adapter.apply(capture(SUBSCRIPTIONS), subscriptions(remote), SUBSCRIPTIONS, OPEN);
        assertEquals(1, result.downloaded);
        assertEquals(0, result.skipped);
        assertEquals(Long.MIN_VALUE, store.tables.get("Config").get(0).get("time").getAsLong());
        assertEquals(subscriptions(remote).subscriptions, capture(SUBSCRIPTIONS, result.confirmed).document.subscriptions);
        assertTrue(store.prefs.isEmpty());
    }

    @Test public void appliesFavoriteTombstoneOnlyToTheAcknowledgedSourceGeneration() throws Exception {
        store.add("Config", config(73, SOURCE, "Catalogue", 1000));
        store.add("Keep", keep(73, "first", 0, 1300));
        store.add("Keep", keep(73, "second", 0, 1600));
        WebDavPcDataAdapter.Snapshot first = capture(FAVORITES);
        first = adapter.apply(first, first.document, FAVORITES, OPEN).confirmed;
        String original = WebDavPcSyncCodec.favoriteKey("vod", "demo", "first");
        String newer = WebDavPcSyncCodec.favoriteKey("vod", "demo", "second");
        WebDavPcSyncDocument remote = new WebDavPcSyncDocument(Map.of(), Map.of(), Map.of(), Map.of(original, 1500L, newer, 1500L), Map.of(), null);
        store.generation = "restored-db";
        assertEquals(0, adapter.apply(capture(FAVORITES, first), remote, FAVORITES, OPEN).deleted);
        store.generation = "db-first";
        WebDavPcDataAdapter.ApplyResult result = adapter.apply(capture(FAVORITES, first), remote, FAVORITES, OPEN);
        assertEquals(1, result.deleted);
        assertEquals(List.of("demo@@@second@@@73"), store.tables.get("Keep").stream().map(row -> row.get("key").getAsString()).toList());
        assertTrue(capture(FAVORITES, result.confirmed).document.favoriteTombstones.isEmpty());
    }

    @Test public void onlyAnExactAcknowledgedRemovalProducesARetryStableFavoriteTombstone() throws Exception {
        store.add("Config", config(73, SOURCE, "Catalogue", 1000));
        store.add("Keep", keep(73, "first", 0, 1300));
        store.add("Keep", keep(73, "second", 0, 1400));
        String key = WebDavPcSyncCodec.favoriteKey("vod", "demo", "first");
        WebDavPcDataAdapter.Snapshot before = capture(FAVORITES);
        var ack = adapter.apply(before, before.document, FAVORITES, OPEN).confirmed;
        store.tables.get("Keep").clear();
        assertTrue(capture(FAVORITES, ack).document.favoriteTombstones.isEmpty());
        store.removals.put(key, new WebDavPcFavoriteRemovals.Removal(store.generation, "android-cid-73", "demo@@@first@@@73", 1800, 1300));
        assertTrue(capture(FAVORITES).document.favoriteTombstones.isEmpty());
        before = capture(FAVORITES, ack);
        assertEquals(Map.of(key, 1800L), before.document.favoriteTombstones);
        assertEquals(before.document.favoriteTombstones, capture(FAVORITES, ack).document.favoriteTombstones);
        var settled = adapter.apply(before, before.document, FAVORITES, OPEN).confirmed;
        assertEquals(Map.of(key, 1800L), settled.document.favoriteTombstones);
        assertFalse(settled.document.favorites.containsKey(key));
        assertTrue(capture(FAVORITES, settled).document.favoriteTombstones.isEmpty());
    }

    @Test public void deletionOfAnUnsharedReplacementDoesNotDeleteThePreviouslySharedFavorite() throws Exception {
        JsonObject source = config(73, SOURCE, "Catalogue", 1000);
        source.addProperty("home", "demo");
        store.add("Config", source);
        store.add("Keep", keep(73, "first", 0, 1300));
        var before = capture(FAVORITES);
        var ack = adapter.apply(before, before.document, FAVORITES, OPEN).confirmed;
        String key = ack.document.favorites.firstKey();
        assertEquals(1300, ack.document.favorites.get(key).updatedAt());
        store.tables.get("Keep").set(0, keep(73, "first", 0, 1650));
        store.tables.get("Keep").clear();
        store.removals.put(key, new WebDavPcFavoriteRemovals.Removal(store.generation, "android-cid-73", "demo@@@first@@@73", 1800, 1650));
        var unmatched = capture(FAVORITES, ack);
        assertTrue(unmatched.document.favoriteTombstones.isEmpty());
        assertTrue(capture(FAVORITES, ack).document.favoriteTombstones.isEmpty());
        FavoriteItem stale = new FavoriteItem("vod", "demo", "first", "A film", "Demo", "", 1700);
        assertEquals(0, adapter.apply(unmatched, favoriteDocument(stale), FAVORITES, OPEN).downloaded);
        assertTrue(store.tables.get("Keep").isEmpty());
        store.removals.put(key, new WebDavPcFavoriteRemovals.Removal(store.generation, "android-cid-73", "demo@@@first@@@73", 1800));
        assertTrue(capture(FAVORITES, ack).document.favoriteTombstones.isEmpty());
        store.add("Keep", keep(73, "first", 0, 1900));
        var readded = capture(FAVORITES, ack);
        assertTrue(readded.document.favoriteTombstones.isEmpty());
        assertEquals(1900, readded.document.favorites.get(key).updatedAt());
    }

    @Test public void removalNeedsCurrentGenerationSourceAndExactUnoccupiedLocalKey() throws Exception {
        store.add("Config", config(73, SOURCE, "Catalogue", 1000));
        store.add("Keep", keep(73, "first", 0, 1300));
        var first = capture(FAVORITES);
        var ack = adapter.apply(first, first.document, FAVORITES, OPEN).confirmed;
        store.tables.get("Keep").clear();
        String key = WebDavPcSyncCodec.favoriteKey("vod", "demo", "first");
        String raw = "demo@@@first@@@73";
        List<WebDavPcFavoriteRemovals.Removal> invalid = List.of(
                new WebDavPcFavoriteRemovals.Removal("db-restored", "android-cid-73", raw, 1800, 1300),
                new WebDavPcFavoriteRemovals.Removal(store.generation, "android-cid-99", raw, 1800, 1300),
                new WebDavPcFavoriteRemovals.Removal(store.generation, "android-cid-73", "demo@@@second@@@73", 1800, 1300),
                new WebDavPcFavoriteRemovals.Removal(store.generation, "android-cid-73", "demo@@@first", 1800, 1300),
                new WebDavPcFavoriteRemovals.Removal(store.generation, "android-cid-73", raw, 1200, 1300));
        for (WebDavPcFavoriteRemovals.Removal event : invalid) {
            store.removals.put(key, event);
            assertTrue(event.toString(), capture(FAVORITES, ack).document.favoriteTombstones.isEmpty());
        }
        store.removals.put(key, new WebDavPcFavoriteRemovals.Removal(store.generation, "android-cid-73", raw, 1800, 1300));
        store.add("Keep", keep(73, "first", 1, 1300));
        assertTrue(capture(FAVORITES, ack).document.favoriteTombstones.isEmpty());
        store.tables.get("Keep").clear();
        store.incomplete = "Keep";
        assertThrows(IllegalStateException.class, () -> capture(FAVORITES, ack));
    }

    @Test public void explicitRemovalPreventsStaleResurrectionEvenWithoutAnAcknowledgedBinding() throws Exception {
        JsonObject config = config(73, SOURCE, "Catalogue", 1000);
        config.addProperty("home", "demo");
        store.add("Config", config);
        FavoriteItem stale = new FavoriteItem("vod", "demo", "first", "A film", "Demo", "", 1700);
        store.removals.put(stale.matchKey(), new WebDavPcFavoriteRemovals.Removal(store.generation, "android-cid-73", "demo@@@first@@@73", 1800, 1300));
        var before = capture(FAVORITES);
        assertTrue(before.document.favoriteTombstones.isEmpty());
        WebDavPcDataAdapter.ApplyResult blocked = adapter.apply(before, favoriteDocument(stale), FAVORITES, OPEN);
        assertEquals(0, blocked.downloaded);
        assertEquals(1, blocked.skipped);
        assertTrue(store.tables.getOrDefault("Keep", List.of()).isEmpty());
        FavoriteItem newer = new FavoriteItem("vod", "demo", "first", "A film", "Demo", "", 1900);
        assertEquals(1, adapter.apply(capture(FAVORITES), favoriteDocument(newer), FAVORITES, OPEN).downloaded);
        assertEquals(newer, capture(FAVORITES).document.favorites.get(stale.matchKey()));
    }

    @Test public void insufficientSiteProofPreventsDeletionWithoutRevivingStaleFavoriteOnAnotherSource() throws Exception {
        store.add("Config", config(73, SOURCE, "Original source", 1000));
        store.add("Keep", keep(73, "first", 0, 1300));
        var initial = capture(FAVORITES);
        var ack = adapter.apply(initial, initial.document, FAVORITES, OPEN).confirmed;
        store.tables.get("Keep").clear();
        JsonObject other = config(74, "https://other.example.net/vod", "Other source", 1000);
        other.addProperty("home", "demo");
        store.add("Config", other);
        var before = capture(FAVORITES, ack);
        assertTrue(before.document.favoriteTombstones.isEmpty());
        FavoriteItem stale = new FavoriteItem("vod", "demo", "first", "A film", "Demo", "", 1700);
        store.nextTransaction = () -> store.removals.put(stale.matchKey(), new WebDavPcFavoriteRemovals.Removal(
                store.generation, "android-cid-73", "demo@@@first@@@73", 1800, 1300));
        assertEquals(0, adapter.apply(before, favoriteDocument(stale), FAVORITES, OPEN).downloaded);
        assertTrue(store.tables.get("Keep").isEmpty());
        assertTrue(capture(FAVORITES, ack).document.favoriteTombstones.isEmpty());
    }

    @Test public void cancelledReaddCannotDiscardDurableRemovalEvidence() throws Exception {
        JsonObject source = config(73, SOURCE, "Catalogue", 1000);
        source.addProperty("home", "demo");
        store.add("Config", source);
        FavoriteItem readded = new FavoriteItem("vod", "demo", "first", "A film", "Demo", "", 1900);
        store.removals.put(readded.matchKey(), new WebDavPcFavoriteRemovals.Removal(store.generation, "android-cid-73", "demo@@@first@@@73", 1800, 1300));
        // The production event reader prunes removals when it sees a live row.
        WebDavPcDataAdapter bridge = new WebDavPcDataAdapter(store, () -> false, () -> {
            if (!store.tables.getOrDefault("Keep", List.of()).isEmpty()) store.removals.clear();
            return store.removals;
        });
        var before = bridge.capture(FAVORITES, WebDavPcSyncDocument.empty(), Map.of(), OPEN);
        assertThrows(java.io.InterruptedIOException.class, () -> bridge.apply(before, favoriteDocument(readded), FAVORITES, () -> {
            if (store.writes > 0) throw new java.io.InterruptedIOException("cancelled");
        }));
        assertTrue(store.removals.containsKey(readded.matchKey()));
        assertTrue(store.tables.getOrDefault("Keep", List.of()).isEmpty());
    }

    @Test public void favoriteReaddedAfterCaptureSurvivesTheInFlightTombstone() throws Exception {
        store.add("Config", config(73, SOURCE, "Catalogue", 1000));
        store.add("Keep", keep(73, "first", 0, 1300));
        var initial = capture(FAVORITES);
        var ack = adapter.apply(initial, initial.document, FAVORITES, OPEN).confirmed;
        String key = initial.document.favorites.firstKey();
        store.tables.get("Keep").clear();
        store.removals.put(key, new WebDavPcFavoriteRemovals.Removal(store.generation, "android-cid-73", "demo@@@first@@@73", 1800, 1300));
        var before = capture(FAVORITES, ack);
        assertEquals(Map.of(key, 1800L), before.document.favoriteTombstones);
        store.nextTransaction = () -> store.add("Keep", keep(73, "first", 0, 1900));
        var result = adapter.apply(before, before.document, FAVORITES, OPEN);
        assertEquals(0, result.deleted);
        assertTrue(result.confirmed.document.favoriteTombstones.isEmpty());
        var next = capture(FAVORITES, result.confirmed);
        assertTrue(next.document.favoriteTombstones.isEmpty());
        assertEquals(1900, next.document.favorites.get(key).updatedAt());
    }

    private static WebDavPcSyncDocument favoriteDocument(FavoriteItem item) {
        return new WebDavPcSyncDocument(Map.of(), Map.of(item.matchKey(), item), Map.of(), Map.of(), Map.of(), null);
    }

    @Test public void refusesToSettleAnUnconfirmedDatabaseWrite() throws Exception {
        store.add("Config", config(73, SOURCE, "Catalogue", 1000));
        store.add("History", history(73, "show", EPISODE, 1200));
        WebDavPcDataAdapter.Snapshot before = capture(HISTORY);
        store.ignoreWrites = true;
        assertThrows(IllegalStateException.class, () -> adapter.apply(before, document(incoming("show", EPISODE_DIGEST, 4500)), HISTORY, OPEN));
        assertEquals(12_345L, store.tables.get("History").get(0).get("position").getAsLong());
    }

    @Test public void rollsBackWhenGuardRevokesConsentBeforeCommit() throws Exception {
        store.add("Config", config(73, SOURCE, "Catalogue", 1000));
        store.add("History", history(73, "show", EPISODE, 1200));
        WebDavPcDataAdapter.Snapshot before = capture(HISTORY);
        var cancelled = assertThrows(java.io.InterruptedIOException.class, () -> adapter.apply(before, document(incoming("show", EPISODE_DIGEST, 4500)), HISTORY, () -> {
            if (store.writes > 0) throw new java.io.InterruptedIOException("cancelled");
        }));
        assertEquals("cancelled", cancelled.getMessage());
        assertEquals(0, store.writes);
        assertEquals(12_345, store.tables.get("History").get(0).get("position").getAsLong());
    }

    private WebDavPcDataAdapter.Snapshot capture(WebDavPcSyncSelection selection, WebDavPcDataAdapter.Snapshot ack) throws Exception {
        return adapter.capture(selection, ack.document, ack.bindings, OPEN);
    }

    private static HistoryItem incoming(String vod, String episodeId, long time) {
        return new HistoryItem(SOURCE_DIGEST, "demo", vod, "Synthetic film", "", "direct", "Same episode", episodeId,
                35_000L, 94_100L, time, false, "", 0, "");
    }

    private static WebDavPcSyncDocument document(HistoryItem... items) {
        Map<String, HistoryItem> values = new LinkedHashMap<>();
        for (HistoryItem item : items) values.put(item.matchKey(), item);
        return new WebDavPcSyncDocument(values, Map.of(), Map.of(), Map.of(), Map.of(), null);
    }

    private static WebDavPcSyncDocument subscriptions(SubscriptionItem... items) {
        Map<String, SubscriptionItem> values = new LinkedHashMap<>();
        for (SubscriptionItem item : items) values.put(item.matchKey(), item);
        return new WebDavPcSyncDocument(Map.of(), Map.of(), Map.of(), Map.of(), values, null);
    }

    private WebDavPcDataAdapter.Snapshot capture(WebDavPcSyncSelection selection) throws Exception {
        return adapter.capture(selection, WebDavPcSyncDocument.empty(), Map.of(), OPEN);
    }

    private static JsonObject config(int cid, String url, String name, long time) {
        return row("id", cid, "type", 0, "url", url, "name", name, "time", time,
                "syncIdentity", "android-cid-" + cid, "json", "{\"cookie\":\"fixture-only\",\"script\":\"local\"}");
    }

    private static JsonObject history(int cid, String vod, String episode, long time) {
        return row("key", "demo@@@" + vod + "@@@" + cid, "cid", cid, "episodeUrl", episode, "vodName", "Synthetic film",
                "vodFlag", "direct", "vodRemarks", "Episode 1", "vodPic", "https://user:fixture-only@img.example.net/poster",
                "position", 12_345, "duration", 94_000, "createTime", time, "speed", 1.25, "scale", 3,
                "playerType", 2, "opening", 1000, "ending", 2000);
    }

    private static JsonObject keep(int cid, String vod, int type, long time) {
        return row("key", "demo@@@" + vod + "@@@" + cid, "cid", cid, "type", type, "createTime", time,
                "vodName", "Synthetic film", "siteName", "Demo", "vodPic", "");
    }

    private static JsonObject row(Object... fields) {
        JsonObject result = new JsonObject();
        for (int i = 0; i < fields.length; i += 2) {
            String name = (String) fields[i];
            Object value = fields[i + 1];
            if (value instanceof Number number) result.addProperty(name, number);
            else result.addProperty(name, (String) value);
        }
        return result;
    }

    @org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner.class)
    @org.robolectric.annotation.Config(sdk = 28, application = WebDavDataRoomTest.TestApplication.class)
    @org.robolectric.annotation.ConscryptMode(org.robolectric.annotation.ConscryptMode.Mode.OFF)
    public static class CandidateRoomTest {
        @Test public void candidatesStayVisibleAndNeverBecomeFallbackEvenAfterOtherRowsAreRemoved() throws Exception {
            android.content.Context context = org.robolectric.RuntimeEnvironment.getApplication();
            String name = "pc-candidate-test";
            android.content.SharedPreferences preferences = com.github.catvod.utils.Prefers.getPrefers();
            String previousActive = preferences.getString("config_0", null);
            com.fongmi.android.tv.db.AppDatabase database = androidx.room.Room.databaseBuilder(
                    context, com.fongmi.android.tv.db.AppDatabase.class, name).allowMainThreadQueries().build();
            java.lang.reflect.Field singleton = com.fongmi.android.tv.db.AppDatabase.class.getDeclaredField("instance");
            singleton.setAccessible(true);
            Object previousDatabase = singleton.get(null);
            singleton.set(null, database);
            try {
                com.github.catvod.utils.Prefers.put("config_0", SOURCE);
                WebDavDataStore room = new WebDavDataAndroidStore(database, context.getSharedPreferences(name, 0));
                var dao = database.getConfigDao();
                SubscriptionItem imported = new SubscriptionItem(SOURCE, "Candidate", 15_000);
                WebDavPcDataAdapter bridge = new WebDavPcDataAdapter(room, () -> false);
                var before = bridge.capture(SUBSCRIPTIONS, WebDavPcSyncDocument.empty(), Map.of(), OPEN);
                assertEquals(1, bridge.apply(before, subscriptions(imported), SUBSCRIPTIONS, OPEN).downloaded);
                assertEquals(1, dao.findByType(0).size());
                assertEquals(SOURCE, dao.findUrlByType(0).get(0).getUrl());
                assertNull(dao.findOne(0));
                com.fongmi.android.tv.bean.Config stalePreferred = com.fongmi.android.tv.bean.Config.vod();
                assertTrue("A stale config_0 must not auto-activate the imported PC candidate", stalePreferred.isEmpty());

                String normal = "https://legacy.example.net/catalog";
                room.transaction(() -> room.put("Config", config(42, normal, "Legacy at time zero", 0L), null));
                assertEquals(normal, dao.findOne(0).getUrl());
                dao.delete(normal, 0);
                assertNull(dao.findOne(0));
                assertEquals(SOURCE, dao.find(SOURCE, 0).getUrl());

                var chosen = dao.find(SOURCE, 0);
                chosen.setTime(44_000L);
                dao.update(chosen);
                assertEquals(SOURCE, dao.findOne(0).getUrl());
                assertEquals(SOURCE, com.fongmi.android.tv.bean.Config.vod().getUrl());

                HistoryItem pcHistory = incoming("pc-room-show", EPISODE_DIGEST, 45_000L);
                var histBefore = bridge.capture(HISTORY, WebDavPcSyncDocument.empty(), Map.of(), OPEN);
                var histApplied = bridge.apply(histBefore, document(pcHistory), HISTORY, OPEN);
                assertEquals(1, histApplied.downloaded);
                var roomRows = database.getHistoryDao().findAll();
                assertEquals(1, roomRows.size());
                assertEquals("Synthetic film", roomRows.get(0).getVodName());
                assertEquals("", roomRows.get(0).getEpisodeUrl());
                assertEquals(35_000L, roomRows.get(0).getPosition());
            } finally {
                singleton.set(null, previousDatabase);
                database.close();
                if (previousActive == null) com.github.catvod.utils.Prefers.remove("config_0");
                else com.github.catvod.utils.Prefers.put("config_0", previousActive);
            }
        }
    }

    private static final class MemoryStore implements WebDavDataStore {
        final Map<String, List<JsonObject>> tables = new LinkedHashMap<>();
        final Map<String, WebDavJsonMaster.HistoryDeletion> events = new LinkedHashMap<>();
        final Map<String, WebDavPcFavoriteRemovals.Removal> removals = new LinkedHashMap<>();
        final Map<String, Object> prefs = new LinkedHashMap<>();
        String generation = "db-first";
        String incomplete;
        Runnable nextTransaction = () -> {};
        boolean inTransaction, playbackActive, ignoreWrites;
        int nextId = 100;
        int writes;

        void add(String table, JsonObject row) { tables.computeIfAbsent(table, key -> new ArrayList<>()).add(row); }

        @Override public void transaction(Work work) throws Exception {
            assertFalse(inTransaction);
            Runnable concurrent = nextTransaction;
            nextTransaction = () -> {};
            concurrent.run();
            Map<String, List<JsonObject>> before = new LinkedHashMap<>();
            tables.forEach((table, rows) -> before.put(table, new ArrayList<>(rows.stream().map(JsonObject::deepCopy).toList())));
            int writesBefore = writes;
            inTransaction = true;
            try { work.run(); }
            catch (Exception e) { tables.clear(); tables.putAll(before); writes = writesBefore; throw e; }
            finally { inTransaction = false; }
        }

        @Override public List<JsonObject> rows(String table) throws Exception {
            assertTrue(inTransaction);
            if (table.equals(incomplete)) throw new IllegalStateException("incomplete table");
            return tables.getOrDefault(table, List.of()).stream().map(JsonObject::deepCopy).toList();
        }

        @Override public void put(String table, JsonObject row, JsonObject previous) {
            assertTrue(inTransaction);
            writes++;
            if (ignoreWrites) return;
            List<JsonObject> rows = tables.computeIfAbsent(table, key -> new ArrayList<>());
            if (previous == null) {
                JsonObject fresh = row.deepCopy();
                if (table.equals("Config")) fresh.addProperty("id", nextId++);
                else assertFalse(rows.stream().anyMatch(current -> current.get("key").equals(fresh.get("key"))));
                rows.add(fresh);
            } else {
                int index = rows.indexOf(previous);
                assertTrue(index >= 0);
                row.entrySet().forEach(entry -> rows.get(index).add(entry.getKey(), entry.getValue()));
            }
        }

        @Override public void delete(String table, JsonObject row) {
            assertTrue(inTransaction);
            assertTrue(tables.getOrDefault(table, List.of()).remove(row));
            writes++;
        }

        @Override public Map<String, ?> preferences() { return prefs; }
        @Override public void preference(String key, Object value) { throw new AssertionError(); }
        @Override public String preferenceOwner(String key) { throw new AssertionError(); }
        @Override public List<JsonObject> relays() { throw new AssertionError(); }
        @Override public void relay(JsonObject value) { throw new AssertionError(); }
        @Override public Map<String, WebDavJsonMaster.HistoryDeletion> historyDeletions() { assertTrue(inTransaction); return events; }
        @Override public String generation() { assertTrue(inTransaction); return generation; }
        @Override public boolean historyBlocked(JsonObject row, JsonObject source) { assertTrue(inTransaction); return false; }
    }
}
