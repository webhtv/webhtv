package com.fongmi.android.tv.webdav;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

import static org.junit.Assert.*;

public class WebDavPcSyncCodecTest {

    private static final String URL = "https://Media.Example.com/catalog.json";
    private static final String SOURCE = "cf98a2716447279355dd28bb07676a831c2d25c452d179392871c9ea100e4bcc";
    private static final String EPISODE = "1d9961816148a49a71c920f6b876b47c817cb1f403de53854d536348e24cc978";
    private static final String SOURCE_PART = "Y2Y5OGEyNzE2NDQ3Mjc5MzU1ZGQyOGJiMDc2NzZhODMxYzJkMjVjNDUyZDE3OTM5Mjg3MWM5ZWExMDBlNGJjYw==";
    private static final String HISTORY_KEY = SOURCE_PART + ":56uZ54K5Os6x:dm9kLTc=:57q_6Lev:"
            + "MWQ5OTYxODE2MTQ4YTQ5YTcxYzkyMGY2Yjg3NmI0N2M4MTdjYjFmNDAzZGU1Mzg1NGQ1MzYzNDhlMjRjYzk3OA==";
    private static final String FAVORITE_KEY = "dm9k:56uZ54K5Os6x:dm9kLTc=";
    private static final String DELETED_HISTORY = SOURCE_PART + ":56uZ54K5Os6x:dm9kLTg=::";
    private static final String DELETED_FAVORITE = "dm9k:56uZ54K5Os6x:dm9kLTg=";

    @Test
    public void fixtureRoundTripsAsTheSamePcV2Document() throws IOException {
        byte[] fixture = fixtureBytes();
        WebDavPcSyncDocument document = WebDavPcSyncCodec.decode(fixture);
        assertEquals(2, document.version);
        assertEquals(List.of(HISTORY_KEY), new ArrayList<>(document.history.keySet()));
        assertEquals(List.of(FAVORITE_KEY), new ArrayList<>(document.favorites.keySet()));
        assertEquals(List.of(SOURCE), new ArrayList<>(document.subscriptions.keySet()));
        WebDavPcSyncDocument.HistoryItem history = document.history.get(HISTORY_KEY);
        assertEquals(123456, history.positionMs());
        assertEquals(2734000, history.durationMs());
        assertEquals(1730000000123L, history.updatedAt());
        assertEquals(SOURCE, history.sourceDigest());
        assertEquals(EPISODE, history.episodeId());
        assertEquals("雪夜", document.favorites.get(FAVORITE_KEY).title());
        assertEquals("vod", document.favorites.get(FAVORITE_KEY).kind());
        assertEquals(URL, document.subscriptions.get(SOURCE).url());
        assertEquals("可移植来源", document.subscriptions.get(SOURCE).name());
        assertEquals(1730000000500L, document.historyTombstones.get(DELETED_HISTORY).longValue());
        assertEquals(1730000000600L, document.favoriteTombstones.get(DELETED_FAVORITE).longValue());
        assertEquals(1.25, document.preferences.textScale(), 0.0);
        byte[] encoded = WebDavPcSyncCodec.encode(document);
        assertEquals(json(fixture), json(encoded));
        assertArrayEquals(encoded, WebDavPcSyncCodec.encode(WebDavPcSyncCodec.decode(encoded)));
    }

    @Test
    public void identityMatchesPcWithCaseSensitiveSourceAndPaddedUrlSafeParts() {
        assertEquals(SOURCE, WebDavPcSyncCodec.sourceDigest("\t" + URL + "///\n"));
        assertNotEquals(SOURCE, WebDavPcSyncCodec.sourceDigest(URL.toLowerCase(Locale.ROOT)));
        assertEquals(EPISODE, WebDavPcSyncCodec.episodeDigest("  episode-雪:07  "));
        assertEquals(EPISODE, WebDavPcSyncCodec.episodeDigest(EPISODE.toUpperCase(Locale.ROOT)));
        assertEquals("", WebDavPcSyncCodec.episodeDigest(" \t"));
        assertEquals(HISTORY_KEY, WebDavPcSyncCodec.historyKey(SOURCE, "站点:α", "vod-7", "线路", "episode-雪:07"));
        assertEquals(DELETED_HISTORY, WebDavPcSyncCodec.historyKey(SOURCE, "站点:α", "vod-8", "", ""));
        assertEquals(FAVORITE_KEY, WebDavPcSyncCodec.favoriteKey("vod", "站点:α", "vod-7"));
    }

    @Test
    public void selectionAndDocumentAreImmutableAndMapsSerializeInKeyOrder() throws IOException {
        WebDavPcSyncSelection selection = new WebDavPcSyncSelection(true, false, true);
        assertTrue(selection.history);
        assertFalse(selection.favorites);
        assertTrue(selection.subscriptions);
        assertTrue(selection.any());
        assertTrue(new WebDavPcSyncSelection(false, true, false).any());
        assertTrue(new WebDavPcSyncSelection(false, false, true).any());
        assertFalse(new WebDavPcSyncSelection(false, false, false).any());

        Map<String, Long> tombstones = new LinkedHashMap<>();
        tombstones.put(DELETED_FAVORITE, 20L);
        tombstones.put(FAVORITE_KEY, 10L);
        WebDavPcSyncDocument document = new WebDavPcSyncDocument(Map.of(), Map.of(), Map.of(), tombstones, Map.of(), null);
        tombstones.clear();
        assertEquals(List.of(FAVORITE_KEY, DELETED_FAVORITE), new ArrayList<>(document.favoriteTombstones.keySet()));
        assertThrows(UnsupportedOperationException.class, document.favoriteTombstones::clear);
        String encoded = new String(WebDavPcSyncCodec.encode(document), StandardCharsets.UTF_8);
        assertTrue(encoded.indexOf(FAVORITE_KEY) < encoded.indexOf(DELETED_FAVORITE));
        assertTrue(json(bytes(encoded)).get("preferences").isJsonNull());
        assertEquals(json(WebDavPcSyncCodec.encode(WebDavPcSyncDocument.empty())), json(bytes("""
                {"format":"webhtv-pc-sync","version":2,"history":{},"favorites":{},"historyTombstones":{},
                 "favoriteTombstones":{},"subscriptions":{},"preferences":null}
                """)));
    }

    @Test
    public void versionOneNormalizesOnlyAbsentV2Containers() throws IOException {
        JsonObject root = json(fixtureBytes());
        root.addProperty("version", 1);
        root.remove("subscriptions");
        root.remove("preferences");
        WebDavPcSyncDocument legacy = WebDavPcSyncCodec.decode(bytes(root.toString()));
        assertTrue(legacy.subscriptions.isEmpty());
        assertNull(legacy.preferences);
        assertEquals(2, legacy.version);
        assertTrue(legacy.history.containsKey(HISTORY_KEY));
        JsonObject normalized = json(WebDavPcSyncCodec.encode(legacy));
        assertEquals(2, normalized.get("version").getAsInt());
        assertEquals(0, normalized.getAsJsonObject("subscriptions").size());
        assertTrue(normalized.get("preferences").isJsonNull());
        root.add("subscriptions", new JsonObject());
        reject(root.toString());
    }

    @Test
    public void rejectsUnknownRootsUnsupportedVersionsMissingContainersAndDuplicateFields() throws IOException {
        reject("[]");
        reject("null");
        rejectChange(root -> root.addProperty("format", "dottyback-plain-v3"));
        rejectChange(root -> root.addProperty("format", "dottyback-encrypted-v3"));
        rejectChange(root -> root.addProperty("version", 3));
        rejectChange(root -> root.addProperty("version", "2"));
        rejectChange(root -> root.addProperty("version", 2.0));
        rejectChange(root -> root.addProperty("extra", true));
        for (String container : List.of("subscriptions", "preferences", "history", "favorites", "historyTombstones", "favoriteTombstones")) {
            rejectChange(root -> root.remove(container));
        }
        rejectChange(root -> root.addProperty("subscriptions", false));
        rejectChange(root -> root.addProperty("preferences", false));
        String fixture = new String(fixtureBytes(), StandardCharsets.UTF_8);
        reject(fixture.replace("\"version\": 2,", "\"version\": 2, \"version\": 2,"));
        reject(fixture.replace("\"updatedAt\": 1730000000300", "\"updatedAt\": 1730000000300, \"updatedAt\": 1730000000300"));
        reject(fixture + "{}");
        reject("/* comment */" + fixture);
        assertThrows(IOException.class, () -> WebDavPcSyncCodec.decode(new byte[4 * 1024 * 1024 + 1]));
        byte[] badUtf8 = bytes(fixture.replace("雪夜", "_utf8_"));
        for (int i = 0; i < badUtf8.length; i++) {
            if (badUtf8[i] == '_') {
                badUtf8[i] = (byte) 0xff;
                break;
            }
        }
        assertThrows(IOException.class, () -> WebDavPcSyncCodec.decode(badUtf8));
    }

    @Test
    public void rejectsCredentialAndPrivateFieldsEvenInsideRecords() throws IOException {
        for (String field : List.of("username", "Password", "pass_phrase", "AUTHORization", "access-token", "cookie",
                "headers", "episodeUrl", "script", "cid")) {
            rejectChange(root -> history(root).addProperty(field, "invalid"));
        }
        rejectChange(root -> root.addProperty("ToKeN", "invalid"));
    }

    @Test
    public void validatesHistoryTypesIdentitiesAndTimingWithoutCoercion() throws IOException {
        rejectChange(root -> history(root).addProperty("sourceDigest", "abc"));
        rejectChange(root -> history(root).addProperty("episodeId", EPISODE.toUpperCase(Locale.ROOT)));
        rejectChange(root -> history(root).addProperty("episodeId", "not-a-digest"));
        rejectChange(root -> history(root).addProperty("siteKey", ""));
        rejectChange(root -> history(root).remove("episodeName"));
        rejectChange(root -> history(root).addProperty("positionMs", "123456"));
        rejectChange(root -> history(root).addProperty("durationMs", -1));
        rejectChange(root -> history(root).addProperty("updatedAt", 0));
        rejectChange(root -> history(root).addProperty("updatedAt", 1e9));
        rejectChange(root -> history(root).addProperty("completed", "false"));
        rejectChange(root -> history(root).addProperty("tmdbId", -1));
        rejectChange(root -> history(root).addProperty("vodYear", 2024));
        rejectChange(root -> history(root).addProperty("vodId", "different-id"));
        assertThrows(IllegalArgumentException.class, () -> new WebDavPcSyncDocument.HistoryItem(SOURCE, "站点:α",
                "vod-7", "雪夜", null, "线路", "第七集", "not-a-digest", 1, 2, 3, false, "", 0, ""));
    }

    @Test
    public void normalizesPcOptionalHistoryFieldsAndLegacyCompletion() throws IOException {
        JsonObject root = json(fixtureBytes());
        JsonObject history = history(root);
        history.remove("completed");
        history.addProperty("positionMs", 10_001);
        history.addProperty("durationMs", 15_000);
        history.addProperty("vodYear", " 2024 ");
        history.addProperty("mediaType", " TV ");
        history.remove("vodPic");
        JsonObject result = history(json(WebDavPcSyncCodec.encode(WebDavPcSyncCodec.decode(bytes(root.toString())))));
        assertTrue(result.get("completed").getAsBoolean());
        assertEquals("2024", result.get("vodYear").getAsString());
        assertEquals("tv", result.get("mediaType").getAsString());
        assertFalse(result.has("vodPic"));
    }

    @Test
    public void validatesFavoritesButPreservesPcKindsThatAreNotExportedByAndroid() throws IOException {
        rejectChange(root -> favorite(root).addProperty("updatedAt", -1));
        rejectChange(root -> favorite(root).addProperty("title", ""));
        rejectChange(root -> favorite(root).addProperty("subtitle", false));
        rejectChange(root -> favorite(root).addProperty("targetId", "different-id"));
        JsonObject root = json(fixtureBytes());
        JsonObject favorites = root.getAsJsonObject("favorites");
        JsonObject live = favorites.remove(FAVORITE_KEY).getAsJsonObject();
        live.addProperty("kind", "live");
        favorites.add("bGl2ZQ==:56uZ54K5Os6x:dm9kLTc=", live);
        assertEquals(root, json(WebDavPcSyncCodec.encode(WebDavPcSyncCodec.decode(bytes(root.toString())))));
    }

    @Test
    public void validatesSubscriptionKeysFieldsAndPortableUrls() throws IOException {
        rejectChange(root -> root.getAsJsonObject("subscriptions").getAsJsonObject(SOURCE).addProperty("name", " \t"));
        rejectChange(root -> root.getAsJsonObject("subscriptions").getAsJsonObject(SOURCE).addProperty("updatedAt", 0));
        rejectChange(root -> root.getAsJsonObject("subscriptions").getAsJsonObject(SOURCE).addProperty("unknown", false));
        rejectChange(root -> root.getAsJsonObject("subscriptions").getAsJsonObject(SOURCE).addProperty("url", "https://example.com/other"));
        for (String url : List.of("file:///example.com/config", "https://example.com/a#fragment",
                "https://user@example.com/config", "https://host.local./config", "http://localhost.localdomain/a",
                "http://172.16.0.1/a", "http://127.0.0.1/a", "http://127.1/a", "http://2130706433/a",
                "http://0x7f.0.0.1/a", "http://192.168.0.0x01/a", "http://100.64.0.1/a", "http://metadata.goog/a",
                "http://169.254.169.254/a", "http://[::1]/a", "http://[fc00::1]/a", "http://[::ffff:192.168.1.2]/a",
                "https://example.com:65536/a", "https://example.com/s/abcdefghijklmnop/route",
                "https://example.com/a?%74oken=invalid", "https://example.com/a?redirect=sign=invalid",
                "https://example.com/a?x-amz-signature=invalid", "https://example.com/a?passphrase=invalid")) {
            assertFalse(url, WebDavPcSyncCodec.isSafeSubscriptionUrl(url));
            rejectChange(root -> {
                JsonObject subscriptions = root.getAsJsonObject("subscriptions");
                JsonObject item = subscriptions.remove(SOURCE).getAsJsonObject();
                item.addProperty("url", url);
                subscriptions.add(WebDavPcSyncCodec.sourceDigest(url), item);
            });
        }
        assertTrue(WebDavPcSyncCodec.isSafeSubscriptionUrl("https://Example.com:8443/config?v=1&name=public"));
        assertTrue(WebDavPcSyncCodec.isSafeSubscriptionUrl("http://8.8.8.8/config"));
    }

    @Test
    public void preservesOpaqueTombstoneKeysFromPcVersionsOneAndTwo() throws IOException {
        for (int version : List.of(1, 2)) {
            JsonObject root = json(fixtureBytes());
            root.addProperty("version", version);
            if (version == 1) {
                root.remove("subscriptions");
                root.remove("preferences");
            }
            JsonObject history = root.getAsJsonObject("historyTombstones");
            history.addProperty("season", 21);
            history.addProperty("season:" + DELETED_HISTORY, 22);
            history.addProperty("future:雪:history", 23);
            JsonObject favorites = root.getAsJsonObject("favoriteTombstones");
            favorites.addProperty(" opaque PC identity ", 31);
            favorites.addProperty("all", 32);

            WebDavPcSyncDocument document = WebDavPcSyncCodec.decode(bytes(root.toString()));
            assertEquals(22L, document.historyTombstones.get("season:" + DELETED_HISTORY).longValue());
            assertEquals(31L, document.favoriteTombstones.get(" opaque PC identity ").longValue());
            byte[] normalized = WebDavPcSyncCodec.encode(document);
            JsonObject wire = json(normalized);
            assertEquals(2, wire.get("version").getAsInt());
            assertEquals(history, wire.getAsJsonObject("historyTombstones"));
            assertEquals(favorites, wire.getAsJsonObject("favoriteTombstones"));
            if (version == 1) {
                assertTrue(wire.get("preferences").isJsonNull());
            } else {
                assertEquals(root.get("preferences"), wire.get("preferences"));
            }
            assertArrayEquals(normalized, WebDavPcSyncCodec.encode(WebDavPcSyncCodec.decode(normalized)));
        }
    }

    @Test
    public void validatesPreferencesAndRejectsInvalidTombstoneScalarsOrScopeObjects() throws IOException {
        rejectChange(root -> root.getAsJsonObject("preferences").addProperty("opacity", 1.1));
        rejectChange(root -> root.getAsJsonObject("preferences").addProperty("textScale", "1.25"));
        rejectChange(root -> root.getAsJsonObject("preferences").addProperty("updatedAt", 0));
        rejectChange(root -> root.getAsJsonObject("historyTombstones").addProperty(DELETED_HISTORY, 0));
        rejectChange(root -> root.getAsJsonObject("favoriteTombstones").addProperty(DELETED_FAVORITE, "12"));
        rejectChange(root -> root.getAsJsonObject("historyTombstones").addProperty("", 12));
        rejectChange(root -> root.getAsJsonObject("historyTombstones").addProperty("Pass_Phrase", 12));
        assertThrows(IOException.class, () -> WebDavPcSyncCodec.encode(new WebDavPcSyncDocument(
                Map.of(), Map.of(), Map.of("Pass_Phrase", 12L), Map.of(), Map.of(), null)));
        for (String scope : List.of("season", "range", "site")) {
            rejectChange(root -> {
                JsonObject scoped = new JsonObject();
                scoped.addProperty("scope", scope);
                scoped.addProperty("updatedAt", 12);
                root.getAsJsonObject("historyTombstones").add(DELETED_HISTORY, scoped);
            });
        }
    }

    private static byte[] fixtureBytes() throws IOException {
        try (InputStream fixture = WebDavPcSyncCodecTest.class.getResourceAsStream("webhtv-pc-sync-v2.json")) {
            assertNotNull("PC fixture resource", fixture);
            return fixture.readAllBytes();
        }
    }

    private static JsonObject history(JsonObject root) {
        return root.getAsJsonObject("history").getAsJsonObject(HISTORY_KEY);
    }

    private static JsonObject favorite(JsonObject root) {
        return root.getAsJsonObject("favorites").getAsJsonObject(FAVORITE_KEY);
    }

    private static JsonObject json(byte[] bytes) {
        return JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private static void rejectChange(Consumer<JsonObject> mutate) throws IOException {
        JsonObject root = json(fixtureBytes());
        mutate.accept(root);
        reject(root.toString());
    }

    private static void reject(String value) {
        assertThrows(IOException.class, () -> WebDavPcSyncCodec.decode(bytes(value)));
    }
}
