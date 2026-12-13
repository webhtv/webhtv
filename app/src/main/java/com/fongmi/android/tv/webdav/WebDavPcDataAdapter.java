package com.fongmi.android.tv.webdav;

import com.fongmi.android.tv.db.dao.ConfigDao;
import com.fongmi.android.tv.playback.vod.EpisodeLabel;
import com.fongmi.android.tv.playback.vod.EpisodeLabelParser;
import com.fongmi.android.tv.player.PlaybackAutoContextStore;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import static com.fongmi.android.tv.webdav.WebDavDataCodec.*;
import static com.fongmi.android.tv.webdav.WebDavPcSyncDocument.*;

/** Projects only portable data, and revalidates the local read set before applying a merge. */
class WebDavPcDataAdapter {
    private static final String SEPARATOR = "@@@";
    private static final long TIME_UNSET = Long.MIN_VALUE + 1;
    private static final Pattern PRIVATE_TEXT = Pattern.compile(
            "(?i)[\\p{Cntrl}]|(?:[a-z][a-z0-9+.-]*:)?//|(?:\\b(?:cookie|authorization|password|passwd|passphrase|secret|token|session|api[-_]?key|x[-_]?api[-_]?key|signature|sign)\\s*[:=])");
    private final WebDavDataStore store;

    private final BooleanSupplier playbackActive;
    private final Supplier<Map<String, WebDavPcFavoriteRemovals.Removal>> favoriteRemovals;

    WebDavPcDataAdapter(WebDavDataStore store) {
        this(store, () -> PlaybackAutoContextStore.process().snapshot().session().active(),
                store instanceof WebDavDataAndroidStore ? WebDavPcFavoriteRemovals::read : Map::of);
    }

    WebDavPcDataAdapter(WebDavDataStore store, BooleanSupplier playbackActive) {
        this(store, playbackActive, Map::of);
    }

    WebDavPcDataAdapter(WebDavDataStore store, BooleanSupplier playbackActive,
                       Supplier<Map<String, WebDavPcFavoriteRemovals.Removal>> favoriteRemovals) {
        this.store = store;
        this.playbackActive = playbackActive;
        this.favoriteRemovals = favoriteRemovals;
    }

    static final class Snapshot {
        final WebDavPcSyncDocument document;
        final Map<String, String> bindings;
        final int skipped;
        private final State state;
        private final WebDavPcSyncDocument acknowledged;
        private final Map<String, String> acknowledgedBindings;

        Snapshot(WebDavPcSyncDocument document, Map<String, String> bindings, int skipped) {
            this(document, bindings, skipped, null, WebDavPcSyncDocument.empty(), Map.of());
        }

        private Snapshot(WebDavPcSyncDocument document, Map<String, String> bindings, int skipped,
                         State state, WebDavPcSyncDocument acknowledged, Map<String, String> acknowledgedBindings) {
            this.document = document;
            this.bindings = Map.copyOf(bindings);
            this.skipped = skipped;
            this.state = state;
            this.acknowledged = acknowledged;
            this.acknowledgedBindings = Map.copyOf(acknowledgedBindings);
        }
    }

    static final class ApplyResult {
        final int downloaded, deleted, skipped;
        final Snapshot confirmed;
        ApplyResult(int downloaded, int deleted, int skipped, Snapshot confirmed) {
            this.downloaded = downloaded;
            this.deleted = deleted;
            this.skipped = skipped;
            this.confirmed = confirmed;
        }
    }

    Snapshot capture(WebDavPcSyncSelection selection, WebDavPcSyncDocument acknowledged,
                     Map<String, String> acknowledgedBindings, WebDavCrypto.Check check) throws Exception {
        Snapshot[] result = new Snapshot[1];
        store.transaction(() -> {
            check.run();
            State local = read(selection, true, check);
            result[0] = project(local, selection, acknowledged, acknowledgedBindings);
            check.run();
        });
        return result[0];
    }

    ApplyResult apply(Snapshot expected, WebDavPcSyncDocument merged, WebDavPcSyncSelection selection,
                      WebDavCrypto.Check check) throws Exception {
        ApplyResult[] result = new ApplyResult[1];
        store.transaction(() -> {
            check.run();
            State current = read(selection, true, check);
            if (expected.state == null || current.generation.isEmpty() || !current.generation.equals(expected.state.generation)) {
                throw new IllegalStateException("Local database changed");
            }
            Snapshot fresh = project(current, selection, expected.acknowledged, expected.acknowledgedBindings);
            if (selection.history && expected.state.historyAllowed != current.historyAllowed) {
                throw new IllegalStateException("History privacy changed");
            }
            Settlement settled = new Settlement(expected);
            boolean playbackBlocked = selection.history && playbackActive.getAsBoolean();
            if (selection.history && current.historyAllowed && !playbackBlocked) {
                applyHistory(expected, fresh, merged, settled, check);
            } else if (playbackBlocked) {
                settled.skipped += merged.history.size() + merged.historyTombstones.size();
            }
            if (selection.favorites) applyFavorites(expected, fresh, merged, settled, check);
            if (selection.subscriptions) applySubscriptions(expected, fresh, merged, settled, check);
            // The reader prunes resolved removal evidence, so never call it on uncommitted writes.
            State saved = read(selection, false, check);
            if (!current.generation.equals(saved.generation) || selection.history && current.historyAllowed != saved.historyAllowed) {
                throw new IllegalStateException("Local storage changed during apply");
            }
            Snapshot verified = project(saved, selection, merged, settled.bindings);
            result[0] = settled.confirm(verified);
            if ((!settled.history.isEmpty() || !settled.historyDeleted.isEmpty()) && playbackActive.getAsBoolean()) {
                throw new IllegalStateException("Local playback started during apply");
            }
            check.run();
        });
        return result[0];
    }

    private State read(WebDavPcSyncSelection selection, boolean observeRemovals, WebDavCrypto.Check check) throws Exception {
        State state = new State();
        state.generation = Objects.toString(store.generation(), "");
        Map<String, ?> preferences = store.preferences();
        state.historyAllowed = !Boolean.TRUE.equals(preferences.get("incognito"))
                && !Boolean.FALSE.equals(preferences.get("viewing_record_sync_enabled"));
        state.configs = store.rows("Config");
        for (JsonObject row : state.configs) {
            if (integer(row, "type") != 0) continue;
            int cid = integer(row, "id");
            if (state.byCid.putIfAbsent(cid, row) != null) state.ambiguousCids.add(cid);
            String url = text(row, "url");
            if (!WebDavPcSyncCodec.trim(url).isEmpty() && number(row, "time") != ConfigDao.PC_CANDIDATE_TIME) {
                state.byHistorySource.computeIfAbsent(WebDavPcSyncCodec.sourceDigest(url), ignored -> new ArrayList<>()).add(row);
            }
            if (WebDavPcSyncCodec.isSafeSubscriptionUrl(url)) {
                state.bySource.computeIfAbsent(WebDavPcSyncCodec.sourceDigest(url), ignored -> new ArrayList<>()).add(row);
            }
        }
        if (selection.history && state.historyAllowed) {
            state.histories = store instanceof WebDavDataAndroidStore android
                    ? android.pcHistories() : store.rows("History");
            state.events = new ArrayList<>(store.historyDeletions().values());
        }
        if (selection.favorites) {
            state.keeps = store.rows("Keep");
            if (observeRemovals) state.removals = Map.copyOf(favoriteRemovals.get());
        }
        check.run();
        return state;
    }

    private Snapshot project(State state, WebDavPcSyncSelection selection, WebDavPcSyncDocument ack,
                             Map<String, String> oldBindings) throws Exception {
        Map<String, HistoryItem> histories = new LinkedHashMap<>();
        Map<String, FavoriteItem> favorites = new LinkedHashMap<>();
        Map<String, SubscriptionItem> subscriptions = new LinkedHashMap<>();
        Map<String, String> bindings = new LinkedHashMap<>(oldBindings);
        int skipped = 0;
        if (selection.history && state.historyAllowed) {
            Map<String, String> importedEpisodeByRow = importedEpisodes(state, oldBindings);
            Set<String> duplicate = new HashSet<>();
            Set<String> importedKeys = new HashSet<>();
            for (JsonObject row : state.histories) {
                Route route = route(row);
                JsonObject source = sourceFor(state, row);
                if (route == null || source == null || store.historyBlocked(row, source)) {
                    skipped++; continue;
                }
                state.historyByWork.computeIfAbsent(workKey(sourceDigest(source), route.site(), route.vod()),
                        ignored -> new ArrayList<>()).add(row);
                String rawEpisodeUrl = text(row, "episodeUrl");
                String episodeId;
                boolean imported = false;
                if (playable(rawEpisodeUrl)) {
                    episodeId = WebDavPcSyncCodec.episodeDigest(rawEpisodeUrl);
                } else if (rawEpisodeUrl.trim().isEmpty()) {
                    String remembered = importedEpisodeByRow.get(importedLookupKey(source, row));
                    if (remembered == null) { skipped++; continue; }
                    episodeId = remembered;
                    imported = true;
                } else {
                    skipped++; continue;
                }
                HistoryItem item = history(row, route, source, episodeId);
                if (item == null) { skipped++; continue; }
                String key = item.matchKey();
                if (duplicate.contains(key) || histories.putIfAbsent(key, item) != null) {
                    histories.remove(key);
                    state.historyRows.remove(key);
                    importedKeys.remove(key);
                    if (duplicate.add(key)) skipped++;
                    skipped++;
                    continue;
                }
                state.historyRows.put(key, row);
                if (imported) importedKeys.add(key);
            }
            for (String key : histories.keySet()) {
                JsonObject row = state.historyRows.get(key);
                HistoryItem item = histories.get(key);
                JsonObject source = sourceFor(state, row);
                JsonObject bound = importedKeys.contains(key)
                        ? importedBinding(state, source, text(row, "key"), route(row), item)
                        : binding(state, source, row, item.updatedAt());
                bindings.put("h:" + key, bound.toString());
            }
        }
        if (selection.favorites) {
            for (JsonObject row : state.keeps) {
                Route route = route(row);
                if (integer(row, "type") != 0 || route == null) { skipped++; continue; }
                state.keepGroups.computeIfAbsent(route.favoriteKey(), ignored -> new ArrayList<>()).add(row);
            }
            for (Map.Entry<String, List<JsonObject>> entry : state.keepGroups.entrySet()) {
                List<JsonObject> rows = entry.getValue();
                if (rows.size() != 1) { skipped += rows.size(); continue; }
                JsonObject row = rows.get(0), source = sourceFor(state, row);
                Route route = route(row);
                FavoriteItem item = favorite(row, route);
                if (source == null || item == null || !sameSiteSource(state, route.site(), source)) { skipped++; continue; }
                favorites.put(entry.getKey(), item);
                bindings.put("f:" + entry.getKey(), binding(state, source, row, number(row, "createTime")).toString());
            }
        }
        if (selection.subscriptions) for (JsonObject source : state.configs) {
            if (!uniqueSource(state, source) || !portableText(text(source, "name"), false)) { skipped++; continue; }
            String key = sourceDigest(source);
            SubscriptionItem previous = ack.subscriptions.get(key);
            String url = text(source, "url"), name = text(source, "name");
            long time = Math.max(1, number(source, "time"));
            if (previous != null) {
                url = previous.url();
                // Config.time is last activation, not metadata modification. A pending rename must be retry-stable.
                time = previous.name().equals(name) || previous.updatedAt() == Long.MAX_VALUE
                        ? previous.updatedAt() : previous.updatedAt() + 1;
            }
            SubscriptionItem item = new SubscriptionItem(url, name, time);
            subscriptions.put(key, item);
            bindings.put("s:" + key, binding(state, source, null, time).toString());
        }
        Map<String, Long> deleted = nativeHistoryDeletes(state, histories, oldBindings);
        Map<String, Long> favoriteDeleted = nativeFavoriteDeletes(state, ack, oldBindings);
        return new Snapshot(new WebDavPcSyncDocument(histories, favorites, deleted, favoriteDeleted, subscriptions, null),
                bindings, skipped, state, ack, oldBindings);
    }

    private void applyHistory(Snapshot expected, Snapshot fresh, WebDavPcSyncDocument merged, Settlement out,
                              WebDavCrypto.Check check) throws Exception {
        Set<String> deletedRowKeys = new HashSet<>();
        for (Map.Entry<String, Long> tomb : merged.historyTombstones.entrySet()) {
            check.run();
            String key = tomb.getKey();
            HistoryItem item = fresh.document.history.get(key);
            if (item == null) {
                if (Objects.equals(fresh.document.historyTombstones.get(key), expected.document.historyTombstones.get(key))
                        && fresh.document.historyTombstones.containsKey(key)
                        && tomb.getValue() >= fresh.document.historyTombstones.get(key)) out.historyDeleted.put(key, tomb.getValue());
                else if (!Objects.equals(expected.acknowledged.historyTombstones.get(key), tomb.getValue())) out.skipped++;
                continue;
            }
            if (item.updatedAt() > tomb.getValue()) continue;
            if (!unchangedHistory(expected, fresh, key)) { out.skipped++; continue; }
            JsonObject row = fresh.state.historyRows.get(key);
            check.run();
            store.delete("History", row);
            deletedRowKeys.add(text(row, "key"));
            out.historyDeleted.put(key, tomb.getValue());
            out.deleted++;
        }
        Set<String> rawHistoryKeys = new HashSet<>();
        for (JsonObject row : fresh.state.histories) {
            String rawKey = text(row, "key");
            if (!deletedRowKeys.contains(rawKey)) rawHistoryKeys.add(rawKey);
        }
        Map<String, HistoryItem> winners = new LinkedHashMap<>();
        for (HistoryItem item : merged.history.values()) {
            check.run();
            String key = item.matchKey();
            if (merged.historyTombstones.getOrDefault(key, 0L) >= item.updatedAt()) continue;
            if (!portableIdentity(item.siteKey()) || !portableIdentity(item.vodId())
                    || !portableText(item.vodName(), false) || !portableText(item.flag(), true)
                    || !portableText(item.episodeName(), true)
                    || (item.episodeId().isEmpty() && item.episodeName().trim().isEmpty())) {
                out.skipped++; continue;
            }
            String work = workKey(item.sourceDigest(), item.siteKey(), item.vodId());
            HistoryItem existing = winners.get(work);
            if (existing == null || isNewerHistory(item, existing)) {
                if (existing != null) out.skipped++;
                winners.put(work, item);
            } else {
                out.skipped++;
            }
        }
        for (Map.Entry<String, HistoryItem> entry : winners.entrySet()) {
            check.run();
            String work = entry.getKey();
            HistoryItem item = entry.getValue();
            String key = item.matchKey();
            HistoryItem local = fresh.document.history.get(key);
            if (local != null) {
                if (!unchangedHistory(expected, fresh, key) || local.updatedAt() > item.updatedAt()) {
                    out.skipped++; continue;
                }
                JsonObject row = fresh.state.historyRows.get(key);
                JsonObject changes = new JsonObject();
                changes.addProperty("position", item.positionMs());
                changes.addProperty("duration", item.durationMs());
                changes.addProperty("createTime", item.updatedAt());
                changes.addProperty("vodRemarks", item.episodeName());
                addMetadata(changes, row, item, false);
                if (!sameFields(row, changes)) {
                    check.run();
                    putHistory(changes, row);
                    out.downloaded++;
                }
                out.history.put(key, item);
                if (text(row, "episodeUrl").trim().isEmpty()) {
                    JsonObject source = sourceFor(fresh.state, row);
                    if (source != null) {
                        out.bindings.put("h:" + key, importedBinding(fresh.state, source, text(row, "key"), route(row), item).toString());
                    }
                }
                continue;
            }
            List<JsonObject> configs = fresh.state.byHistorySource.getOrDefault(item.sourceDigest(), List.of());
            JsonObject config = only(configs);
            if (config == null || !uniqueHistorySource(fresh.state, config)
                    || !Objects.equals(expected.state.byHistorySource.getOrDefault(item.sourceDigest(), List.of()), configs)) {
                out.skipped++; continue;
            }
            int cid = integer(config, "id");
            List<JsonObject> allWorkRows = fresh.state.historyByWork.getOrDefault(work, List.of());
            List<JsonObject> workRows = activeWorkRows(allWorkRows, deletedRowKeys);
            boolean rowDeletedHere = workRows.size() != allWorkRows.size();
            if (workRows.size() > 1 || (!rowDeletedHere && !Objects.equals(expected.state.historyByWork.getOrDefault(work, List.of()), workRows))) {
                out.skipped++; continue;
            }
            if (expected.document.historyTombstones.getOrDefault(key, 0L) >= item.updatedAt()) {
                out.skipped++; continue;
            }
            if (workRows.size() == 1) {
                JsonObject row = workRows.get(0);
                if (number(row, "createTime") >= item.updatedAt()) { out.skipped++; continue; }
                if (store.historyBlocked(blockProbe(text(row, "key"), cid, item.updatedAt()), config)) {
                    out.skipped++; continue;
                }
                JsonObject changes = new JsonObject();
                changes.addProperty("vodName", item.vodName());
                String pic = safePicture(item.vodPic());
                if (!pic.isEmpty()) changes.addProperty("vodPic", pic);
                changes.addProperty("vodFlag", item.flag());
                changes.addProperty("vodRemarks", item.episodeName());
                changes.addProperty("episodeUrl", "");
                changes.addProperty("position", item.positionMs());
                changes.addProperty("duration", item.durationMs());
                changes.addProperty("createTime", item.updatedAt());
                check.run();
                addMetadata(changes, row, item, true);
                putHistory(changes, row);
                out.downloaded++;
                out.history.put(key, item);
                out.bindings.put("h:" + key, importedBinding(fresh.state, config, text(row, "key"), new Route(item.siteKey(), item.vodId()), item).toString());
                continue;
            }
            String rawKey = item.siteKey() + SEPARATOR + item.vodId() + SEPARATOR + cid;
            String legacyKey = item.siteKey() + SEPARATOR + item.vodId();
            if (rawHistoryKeys.contains(rawKey) || rawHistoryKeys.contains(legacyKey)) { out.skipped++; continue; }
            JsonObject changes = new JsonObject();
            changes.addProperty("key", rawKey);
            changes.addProperty("cid", cid);
            changes.addProperty("vodName", item.vodName());
            changes.addProperty("vodPic", safePicture(item.vodPic()));
            changes.addProperty("wallPic", "");
            changes.addProperty("vodFlag", item.flag());
            changes.addProperty("vodRemarks", item.episodeName());
            changes.addProperty("episodeUrl", "");
            changes.addProperty("revSort", false);
            changes.addProperty("revPlay", false);
            changes.addProperty("createTime", item.updatedAt());
            changes.addProperty("opening", TIME_UNSET);
            changes.addProperty("ending", TIME_UNSET);
            changes.addProperty("position", item.positionMs());
            changes.addProperty("duration", item.durationMs());
            changes.addProperty("speed", 1.0f);
            changes.addProperty("scale", -1);
            if (store.historyBlocked(changes, config)) { out.skipped++; continue; }
            rawHistoryKeys.add(rawKey);
            check.run();
            addMetadata(changes, new JsonObject(), item, false);
            putHistory(changes, null);
            out.downloaded++;
            out.history.put(key, item);
            out.bindings.put("h:" + key, importedBinding(fresh.state, config, rawKey, new Route(item.siteKey(), item.vodId()), item).toString());
        }
    }

    private void applyFavorites(Snapshot expected, Snapshot fresh, WebDavPcSyncDocument merged, Settlement out,
                                WebDavCrypto.Check check) throws Exception {
        for (Map.Entry<String, Long> tomb : merged.favoriteTombstones.entrySet()) {
            check.run();
            String key = tomb.getKey();
            FavoriteItem item = fresh.document.favorites.get(key);
            if (item == null) {
                Long local = fresh.document.favoriteTombstones.get(key);
                if (local != null && local.equals(expected.document.favoriteTombstones.get(key)) && tomb.getValue() >= local) {
                    out.favoriteDeleted.put(key, tomb.getValue());
                } else if (!Objects.equals(expected.acknowledged.favoriteTombstones.get(key), tomb.getValue())) {
                    out.skipped++;
                }
                continue;
            }
            if (item.updatedAt() > tomb.getValue()) continue;
            JsonObject row = only(fresh.state.keepGroups.get(key));
            String binding = fresh.bindings.get("f:" + key);
            if (!unchangedFavorite(expected, fresh, key) || !Objects.equals(binding, expected.acknowledgedBindings.get("f:" + key))
                    || !expected.acknowledged.favorites.containsKey(key)) { out.skipped++; continue; }
            check.run();
            store.delete("Keep", row);
            out.favoriteDeleted.put(key, tomb.getValue());
            out.deleted++;
        }
        Set<String> rawKeys = new HashSet<>();
        for (JsonObject row : fresh.state.keeps) rawKeys.add(text(row, "key"));
        for (FavoriteItem item : merged.favorites.values()) {
            check.run();
            String key = item.matchKey();
            if (merged.favoriteTombstones.getOrDefault(key, 0L) >= item.updatedAt()) continue;
            if (!"vod".equals(item.kind()) || !portableIdentity(item.siteKey()) || !portableIdentity(item.targetId())
                    || !portableText(item.title(), false) || !portableText(Objects.toString(item.subtitle(), ""), true)) {
                out.skipped++; continue;
            }
            List<JsonObject> rows = fresh.state.keepGroups.getOrDefault(key, List.of());
            JsonObject row = only(rows);
            if (rows.size() > 1 || !unchangedFavorite(expected, fresh, key)) { out.skipped++; continue; }
            FavoriteItem current = fresh.document.favorites.get(key);
            if (row != null && (current == null || current.updatedAt() > item.updatedAt())) { out.skipped++; continue; }
            JsonObject changes = new JsonObject();
            if (row == null) {
                FavoriteItem previous = expected.acknowledged.favorites.get(key);
                long deletedAt = Math.max(fresh.state.localFavoriteRemovals.getOrDefault(key, 0L),
                        expected.acknowledged.favoriteTombstones.getOrDefault(key, 0L));
                if (deletedAt >= item.updatedAt() || previous != null && previous.updatedAt() >= item.updatedAt()) {
                    out.skipped++; continue;
                }
                JsonObject config = uniqueSite(fresh.state, item.siteKey());
                if (config == null || !config.equals(uniqueSite(expected.state, item.siteKey()))) { out.skipped++; continue; }
                int cid = integer(config, "id");
                String rawKey = item.siteKey() + SEPARATOR + item.targetId() + SEPARATOR + cid;
                if (!rawKeys.add(rawKey)) { out.skipped++; continue; }
                changes.addProperty("key", rawKey);
                changes.addProperty("cid", cid);
                changes.addProperty("type", 0);
            }
            changes.addProperty("vodName", item.title());
            changes.addProperty("siteName", Objects.toString(item.subtitle(), ""));
            changes.addProperty("vodPic", safePicture(item.vodPic()));
            changes.addProperty("createTime", item.updatedAt());
            if (row == null || !sameFields(row, changes)) {
                check.run();
                store.put("Keep", changes, row);
                out.downloaded++;
            }
            out.favorites.put(key, item);
        }
    }

    private void applySubscriptions(Snapshot expected, Snapshot fresh, WebDavPcSyncDocument merged, Settlement out,
                                    WebDavCrypto.Check check) throws Exception {
        for (SubscriptionItem item : merged.subscriptions.values()) {
            check.run();
            String key = item.matchKey();
            if (!portableText(item.name(), false)) { out.skipped++; continue; }
            List<JsonObject> rows = fresh.state.bySource.getOrDefault(key, List.of());
            JsonObject row = only(rows);
            if (rows.size() > 1 || row != null && !uniqueSource(fresh.state, row)
                    || !Objects.equals(expected.state.bySource.getOrDefault(key, List.of()), rows)) { out.skipped++; continue; }
            SubscriptionItem local = fresh.document.subscriptions.get(key);
            if (local != null && local.updatedAt() > item.updatedAt()) { out.skipped++; continue; }
            JsonObject changes = new JsonObject();
            changes.addProperty("name", item.name());
            if (row == null) {
                changes.addProperty("url", item.url());
                changes.add("json", JsonNull.INSTANCE);
                changes.addProperty("type", 0);
                changes.addProperty("time", ConfigDao.PC_CANDIDATE_TIME);
                changes.addProperty("syncIdentity", UUID.randomUUID().toString());
                changes.addProperty("syncAddressAliasesJson", "[]");
            }
            if (row == null || !sameFields(row, changes)) {
                check.run();
                store.put("Config", changes, row);
                out.downloaded++;
            }
            out.subscriptions.put(key, item);
        }
    }

    private static boolean unchangedHistory(Snapshot expected, Snapshot fresh, String key) {
        return Objects.equals(expected.state.historyRows.get(key), fresh.state.historyRows.get(key))
                && Objects.equals(expected.bindings.get("h:" + key), fresh.bindings.get("h:" + key));
    }

    private static boolean unchangedFavorite(Snapshot expected, Snapshot fresh, String key) {
        return Objects.equals(expected.state.keepGroups.get(key), fresh.state.keepGroups.get(key))
                && Objects.equals(expected.bindings.get("f:" + key), fresh.bindings.get("f:" + key));
    }

    private static boolean sameFields(JsonObject row, JsonObject changes) {
        for (Map.Entry<String, JsonElement> field : changes.entrySet()) {
            if (!Objects.equals(row.get(field.getKey()), field.getValue())) return false;
        }
        return true;
    }

    private static long normalizeDurationMs(long value) {
        return value == TIME_UNSET ? 0L : value;
    }

    private void putHistory(JsonObject changes, JsonObject previous) throws Exception {
        if (store instanceof WebDavDataAndroidStore android) android.putPcHistory(changes, previous);
        else store.put("History", changes, previous);
    }

    private static String year(String value) {
        return value.matches("[0-9]{4}") ? value : "";
    }

    private static void addMetadata(JsonObject changes, JsonObject row, HistoryItem item, boolean switched) {
        int localId = integer(row, "tmdbId");
        String type = text(row, "mediaType");
        if (switched && (integer(row, "tmdbSeasonNumber") != 0 || integer(row, "tmdbEpisodeNumber") != 0)) {
            changes.addProperty("tmdbSeasonNumber", -1);
            changes.addProperty("tmdbEpisodeNumber", 0);
        }
        if (item.tmdbId() > Integer.MAX_VALUE || localId > 0 && item.tmdbId() > 0 && item.tmdbId() != localId
                || !type.isEmpty() && !item.mediaType().isEmpty() && !type.equals(item.mediaType())) return;
        String incomingYear = year(item.vodYear());
        String localYear = text(row, "year");
        if (!incomingYear.isEmpty()) {
            if (!localYear.isEmpty() && !localYear.equals(incomingYear)) return;
            if (localYear.isEmpty()) changes.addProperty("year", incomingYear);
        }
        if (item.tmdbId() > 0 && !item.mediaType().isEmpty()) {
            if (localId == 0) changes.addProperty("tmdbId", item.tmdbId());
            if (type.isEmpty()) changes.addProperty("mediaType", item.mediaType());
            type = item.mediaType();
        }
        if (!"tv".equals(type) || !switched && integer(row, "tmdbEpisodeNumber") > 0) return;
        EpisodeLabel label = EpisodeLabelParser.parse(item.episodeName());
        if (label.isApiSafe() && label.season() != null && label.number() > 0) {
            changes.addProperty("tmdbSeasonNumber", label.season());
            changes.addProperty("tmdbEpisodeNumber", label.number());
        }
    }

    private static HistoryItem history(JsonObject row, Route route, JsonObject source, String episodeId) {
        String title = text(row, "vodName"), flag = text(row, "vodFlag"), episode = text(row, "vodRemarks");
        long position = normalizeDurationMs(number(row, "position"));
        long duration = normalizeDurationMs(number(row, "duration"));
        long updated = number(row, "createTime");
        if (!portableText(title, false) || !portableText(flag, true) || !portableText(episode, true)
                || position < 0 || duration < 0 || updated <= 0) return null;
        return new HistoryItem(sourceDigest(source), route.site(), route.vod(), title, safePicture(text(row, "vodPic")),
                flag, episode, episodeId, position, duration, updated,
                duration > 0 && position >= duration - 5000L, year(text(row, "year")),
                Math.max(0, integer(row, "tmdbId")), text(row, "mediaType"));
    }

    private static FavoriteItem favorite(JsonObject row, Route route) {
        String title = text(row, "vodName"), siteName = text(row, "siteName");
        if (!portableText(title, false)) return null;
        return new FavoriteItem("vod", route.site(), route.vod(), title, portableText(siteName, true) ? siteName : "",
                safePicture(text(row, "vodPic")), Math.max(1, number(row, "createTime")));
    }

    private static JsonObject sourceFor(State state, JsonObject row) {
        JsonObject source = state.byCid.get(integer(row, "cid"));
        return source != null && uniqueHistorySource(state, source) ? source : null;
    }

    private static boolean uniqueHistorySource(State state, JsonObject source) {
        int cid = integer(source, "id");
        String url = text(source, "url");
        return cid > 0 && integer(source, "type") == 0 && !state.ambiguousCids.contains(cid)
                && number(source, "time") != ConfigDao.PC_CANDIDATE_TIME
                && !WebDavPcSyncCodec.trim(url).isEmpty()
                && state.byHistorySource.getOrDefault(sourceDigest(source), List.of()).size() == 1;
    }

    private static boolean uniqueSource(State state, JsonObject source) {
        int cid = integer(source, "id");
        return cid > 0 && integer(source, "type") == 0 && !state.ambiguousCids.contains(cid)
                && WebDavPcSyncCodec.isSafeSubscriptionUrl(text(source, "url"))
                && state.bySource.getOrDefault(sourceDigest(source), List.of()).size() == 1;
    }

    private static JsonObject uniqueSite(State state, String site) {
        JsonObject found = null;
        for (JsonObject config : state.configs) {
            if (integer(config, "type") != 0 || !sites(state, config).contains(site)) continue;
            if (found != null || !uniqueHistorySource(state, config)) return null;
            found = config;
        }
        return found;
    }

    private static boolean sameSiteSource(State state, String site, JsonObject source) {
        for (JsonObject item : state.configs) {
            if (!item.equals(source) && integer(item, "type") == 0 && sites(state, item).contains(site)) return false;
        }
        return true;
    }

    private static Set<String> sites(State state, JsonObject config) {
        return state.siteKeys.computeIfAbsent(config, source -> {
            Set<String> result = new HashSet<>();
            String home = text(source, "home");
            if (portableIdentity(home)) result.add(home);
            try {
                JsonObject json = JsonParser.parseString(text(source, "json")).getAsJsonObject();
                for (JsonElement element : json.getAsJsonArray("sites")) {
                    if (element.isJsonObject()) {
                        String site = text(element.getAsJsonObject(), "key");
                        if (portableIdentity(site)) result.add(site);
                    }
                }
            } catch (RuntimeException ignored) { }
            return result;
        });
    }

    private static Map<String, Long> nativeFavoriteDeletes(State state, WebDavPcSyncDocument ack,
                                                            Map<String, String> oldBindings) {
        if (state.generation.isEmpty() || state.removals.isEmpty()) return Map.of();
        Set<String> occupiedKeys = new HashSet<>();
        for (JsonObject row : state.keeps) occupiedKeys.add(text(row, "key"));
        Map<String, Long> tombstones = new LinkedHashMap<>();
        for (Map.Entry<String, WebDavPcFavoriteRemovals.Removal> entry : state.removals.entrySet()) {
            String key = entry.getKey();
            WebDavPcFavoriteRemovals.Removal event = entry.getValue();
            if (event.deletedAt() <= 0 || !state.generation.equals(event.generation()) || state.keepGroups.containsKey(key)
                    || event.localKey() == null || event.sourceId() == null || event.sourceId().isEmpty()) continue;
            JsonObject source = sourceForRemoval(state, event.sourceId());
            if (source == null) continue;
            int cid = integer(source, "id");
            Route route = route(event.localKey(), cid);
            if (route == null || !key.equals(route.favoriteKey()) || occupiedKeys.contains(event.localKey())
                    || occupiedKeys.contains(route.site() + SEPARATOR + route.vod())) continue;

            // The event can stop stale reinsertion locally without authorizing a PC deletion.
            state.localFavoriteRemovals.put(key, event.deletedAt());
            if (!sameSiteSource(state, route.site(), source)) continue;
            FavoriteItem item = ack.favorites.get(key);
            String prior = oldBindings.get("f:" + key);
            long createTime = event.createTime();
            if (item == null || prior == null || !item.matchKey().equals(key) || createTime <= 0
                    || createTime != item.updatedAt() || createTime > event.deletedAt()) continue;
            try {
                JsonObject bound = JsonParser.parseString(prior).getAsJsonObject();
                if (state.generation.equals(text(bound, "generation")) && integer(bound, "cid") == cid
                        && event.sourceId().equals(text(bound, "identity")) && sourceDigest(source).equals(text(bound, "source"))
                        && digest(event.localKey()).equals(text(bound, "row")) && number(bound, "updated") == createTime) {
                    tombstones.put(key, event.deletedAt());
                }
            } catch (RuntimeException ignored) { }
        }
        return tombstones;
    }

    private static JsonObject sourceForRemoval(State state, String identity) {
        JsonObject source = null;
        for (JsonObject row : state.configs) {
            if (integer(row, "type") != 0 || !identity.equals(text(row, "syncIdentity"))) continue;
            if (source != null || !uniqueHistorySource(state, row)) return null;
            source = row;
        }
        return source;
    }

    private static Map<String, Long> nativeHistoryDeletes(State state, Map<String, HistoryItem> live,
                                                           Map<String, String> bindings) {
        Map<String, Long> result = new LinkedHashMap<>();
        if (state.generation.isEmpty() || state.events.isEmpty()) return result;
        Map<String, List<WebDavJsonMaster.HistoryDeletion>> bySource = new HashMap<>();
        for (WebDavJsonMaster.HistoryDeletion event : state.events) {
            if (event != null && event.configType == 0 && event.deletedAt > 0 && event.sourceId != null
                    && !event.sourceId.isEmpty() && Set.of("all", "site", "item").contains(Objects.toString(event.scope, ""))) {
                bySource.computeIfAbsent(event.sourceId, ignored -> new ArrayList<>()).add(event);
            }
        }
        for (Map.Entry<String, String> entry : bindings.entrySet()) {
            if (!entry.getKey().startsWith("h:")) continue;
            String key = entry.getKey().substring(2);
            try {
                JsonObject bound = JsonParser.parseString(entry.getValue()).getAsJsonObject();
                JsonObject source = state.byCid.get(integer(bound, "cid"));
                String identity = text(bound, "identity");
                if (source == null || !uniqueHistorySource(state, source) || !state.generation.equals(text(bound, "generation"))
                        || !identity.equals(text(source, "syncIdentity")) || !sourceDigest(source).equals(text(bound, "source"))) continue;
                for (WebDavJsonMaster.HistoryDeletion event : bySource.getOrDefault(identity, List.of())) {
                    if (number(bound, "updated") > event.deletedAt || !matchesEvent(bound, event)
                            || live.containsKey(key) && live.get(key).updatedAt() > event.deletedAt) continue;
                    result.merge(key, event.deletedAt, Math::max);
                }
            } catch (RuntimeException ignored) { }
        }
        return result;
    }

    private static boolean matchesEvent(JsonObject bound, WebDavJsonMaster.HistoryDeletion event) {
        String site = Objects.toString(event.siteKey, ""), vod = Objects.toString(event.vodId, "");
        String historyKey = Objects.toString(event.historyKey, "");
        return switch (event.scope) {
            case "all" -> true;
            case "site" -> !site.isEmpty() && digest(site).equals(text(bound, "site"));
            case "item" -> !site.isEmpty() && !vod.isEmpty() && digest(site).equals(text(bound, "site"))
                    && digest(vod).equals(text(bound, "vod"))
                    || !historyKey.isEmpty() && (digest(historyKey).equals(text(bound, "row"))
                    || digest(historyKey + SEPARATOR + integer(bound, "cid")).equals(text(bound, "row")));
            default -> false;
        };
    }

    private static JsonObject binding(State state, JsonObject source, JsonObject row, long updatedAt) {
        JsonObject binding = new JsonObject();
        binding.addProperty("generation", state.generation);
        binding.addProperty("cid", integer(source, "id"));
        binding.addProperty("source", sourceDigest(source));
        binding.addProperty("identity", text(source, "syncIdentity"));
        binding.addProperty("updated", updatedAt);
        if (row != null) {
            Route route = route(row);
            binding.addProperty("row", digest(text(row, "key")));
            binding.addProperty("site", digest(route.site()));
            binding.addProperty("vod", digest(route.vod()));
        }
        return binding;
    }

    private static JsonObject importedBinding(State state, JsonObject source, String rawRowKey, Route route, HistoryItem item) {
        JsonObject binding = new JsonObject();
        binding.addProperty("generation", state.generation);
        binding.addProperty("cid", integer(source, "id"));
        binding.addProperty("source", sourceDigest(source));
        binding.addProperty("identity", text(source, "syncIdentity"));
        binding.addProperty("updated", item.updatedAt());
        binding.addProperty("row", digest(rawRowKey));
        binding.addProperty("site", digest(route.site()));
        binding.addProperty("vod", digest(route.vod()));
        binding.addProperty("importedEpisodeId", item.episodeId());
        binding.addProperty("importedFlag", item.flag());
        binding.addProperty("importedEpisodeName", item.episodeName());
        return binding;
    }

    private static Map<String, String> importedEpisodes(State state, Map<String, String> oldBindings) {
        Map<String, String> out = new HashMap<>();
        for (Map.Entry<String, String> entry : oldBindings.entrySet()) {
            if (!entry.getKey().startsWith("h:")) continue;
            try {
                JsonObject bound = JsonParser.parseString(entry.getValue()).getAsJsonObject();
                if (!bound.has("importedEpisodeId") || !state.generation.equals(text(bound, "generation"))) continue;
                String lookup = integer(bound, "cid") + "|" + text(bound, "source") + "|" + text(bound, "identity")
                        + "|" + text(bound, "row") + "|" + number(bound, "updated") + "|" + text(bound, "importedFlag")
                        + "|" + text(bound, "importedEpisodeName");
                out.put(lookup, text(bound, "importedEpisodeId"));
            } catch (RuntimeException ignored) { }
        }
        return out;
    }

    private static String importedLookupKey(JsonObject source, JsonObject row) {
        return integer(source, "id") + "|" + sourceDigest(source) + "|" + text(source, "syncIdentity")
                + "|" + digest(text(row, "key")) + "|" + number(row, "createTime") + "|" + text(row, "vodFlag")
                + "|" + text(row, "vodRemarks");
    }

    private static String workKey(String sourceDigest, String siteKey, String vodId) {
        return WebDavPcSyncCodec.favoriteKey(sourceDigest, siteKey, vodId);
    }

    private static boolean isNewerHistory(HistoryItem candidate, HistoryItem existing) {
        int order = Long.compare(candidate.updatedAt(), existing.updatedAt());
        return order != 0 ? order > 0 : candidate.matchKey().compareTo(existing.matchKey()) > 0;
    }

    private static List<JsonObject> activeWorkRows(List<JsonObject> rows, Set<String> deletedRowKeys) {
        if (rows.isEmpty() || deletedRowKeys.isEmpty()) return rows;
        List<JsonObject> active = new ArrayList<>(rows.size());
        for (JsonObject row : rows) if (!deletedRowKeys.contains(text(row, "key"))) active.add(row);
        return active;
    }

    private static JsonObject blockProbe(String rawKey, int cid, long updatedAt) {
        JsonObject probe = new JsonObject();
        probe.addProperty("key", rawKey);
        probe.addProperty("cid", cid);
        probe.addProperty("createTime", updatedAt);
        return probe;
    }

    private static String sourceDigest(JsonObject source) { return WebDavPcSyncCodec.sourceDigest(text(source, "url")); }
    private static String safePicture(String url) { return WebDavPcSyncCodec.isSafeSubscriptionUrl(url) ? url : ""; }
    private static boolean playable(String value) {
        String url = value.trim();
        return !url.isEmpty() && !WebDavPcSyncCodec.isDigest(url.toLowerCase(java.util.Locale.ROOT))
                && url.indexOf('\n') < 0 && url.indexOf('\r') < 0;
    }
    private static boolean portableText(String value, boolean emptyAllowed) {
        return (emptyAllowed || !value.trim().isEmpty()) && !PRIVATE_TEXT.matcher(value).find();
    }
    private static boolean portableIdentity(String value) { return portableText(value, false) && !value.contains(SEPARATOR); }
    private static JsonObject only(List<JsonObject> rows) { return rows != null && rows.size() == 1 ? rows.get(0) : null; }

    private static Route route(JsonObject row) { return route(text(row, "key"), integer(row, "cid")); }

    private static Route route(String key, int cid) {
        String[] parts = key.split(SEPARATOR, -1);
        if ((parts.length != 2 && parts.length != 3) || !portableIdentity(parts[0]) || !portableIdentity(parts[1])) return null;
        if (parts.length == 3 && !parts[2].equals(String.valueOf(cid))) return null;
        return new Route(parts[0], parts[1]);
    }

    private record Route(String site, String vod) {
        String favoriteKey() { return WebDavPcSyncCodec.favoriteKey("vod", site, vod); }
    }

    private static final class State {
        String generation;
        boolean historyAllowed;
        List<JsonObject> configs, histories = List.of(), keeps = List.of();
        List<WebDavJsonMaster.HistoryDeletion> events = List.of();
        Map<String, WebDavPcFavoriteRemovals.Removal> removals = Map.of();
        final Map<String, Long> localFavoriteRemovals = new HashMap<>();
        final Map<Integer, JsonObject> byCid = new HashMap<>();
        final Set<Integer> ambiguousCids = new HashSet<>();
        final Map<String, List<JsonObject>> bySource = new HashMap<>(), byHistorySource = new HashMap<>(),
                keepGroups = new HashMap<>(), historyByWork = new HashMap<>();
        final Map<String, JsonObject> historyRows = new HashMap<>();
        final Map<JsonObject, Set<String>> siteKeys = new HashMap<>();
    }

    private static final class Settlement {
        final Snapshot expected;
        final Map<String, String> bindings;
        final Map<String, HistoryItem> history = new HashMap<>();
        final Map<String, FavoriteItem> favorites = new HashMap<>();
        final Map<String, SubscriptionItem> subscriptions = new HashMap<>();
        final Map<String, Long> historyDeleted = new HashMap<>(), favoriteDeleted = new HashMap<>();
        int downloaded, deleted, skipped;

        Settlement(Snapshot expected) {
            this.expected = expected;
            bindings = new LinkedHashMap<>(expected.acknowledgedBindings);
        }

        ApplyResult confirm(Snapshot verified) {
            WebDavPcSyncDocument ack = expected.acknowledged;
            Map<String, HistoryItem> h = retainCurrent(ack.history, verified.document.history, expected.document.history);
            Map<String, FavoriteItem> f = new LinkedHashMap<>(ack.favorites);
            Map<String, SubscriptionItem> s = new LinkedHashMap<>(ack.subscriptions);
            Map<String, Long> hDeleted = new LinkedHashMap<>(ack.historyTombstones), fDeleted = new LinkedHashMap<>(ack.favoriteTombstones);
            confirmItems(history, h, verified.document.history, "h:", verified.bindings,
                    (actual, wanted) -> actual.positionMs() == wanted.positionMs() && actual.durationMs() == wanted.durationMs()
                            && actual.updatedAt() == wanted.updatedAt() && actual.episodeName().equals(wanted.episodeName())
                            && actual.flag().equals(wanted.flag()));
            confirmItems(favorites, f, verified.document.favorites, "f:", verified.bindings,
                    (actual, wanted) -> actual.title().equals(wanted.title()) && actual.updatedAt() == wanted.updatedAt()
                            && actual.subtitle().equals(Objects.toString(wanted.subtitle(), ""))
                            && actual.vodPic().equals(safePicture(wanted.vodPic())));
            confirmItems(subscriptions, s, verified.document.subscriptions, "s:", verified.bindings, SubscriptionItem::equals);
            confirmDeletes(historyDeleted, h, hDeleted, "h:", verified.document.history);
            confirmDeletes(favoriteDeleted, f, fDeleted, "f:", verified.document.favorites);
            Snapshot snapshot = new Snapshot(new WebDavPcSyncDocument(h, f, hDeleted, fDeleted, s, null), bindings, 0);
            return new ApplyResult(downloaded, deleted, skipped, snapshot);
        }

        private static <T> Map<String, T> retainCurrent(Map<String, T> ack, Map<String, T> current, Map<String, T> captured) {
            Map<String, T> out = new LinkedHashMap<>(ack);
            out.entrySet().removeIf(entry -> !captured.isEmpty() && !captured.containsKey(entry.getKey()) && !current.containsKey(entry.getKey()));
            return out;
        }

        private <T> void confirmItems(Map<String, T> wanted, Map<String, T> into, Map<String, T> verified, String prefix,
                                      Map<String, String> verifiedBindings, java.util.function.BiPredicate<T, T> matches) {
            for (Map.Entry<String, T> entry : wanted.entrySet()) {
                String key = entry.getKey();
                T item = verified.get(key);
                String binding = verifiedBindings.get(prefix + key);
                if (item == null || binding == null || !matches.test(item, entry.getValue())) {
                    throw new IllegalStateException("Local write not verified");
                }
                into.put(key, item);
                bindings.put(prefix + key, binding);
            }
        }

        private <T> void confirmDeletes(Map<String, Long> deleted, Map<String, T> items, Map<String, Long> tombstones,
                                        String prefix, Map<String, T> verified) {
            for (Map.Entry<String, Long> entry : deleted.entrySet()) {
                String key = entry.getKey();
                if (verified.containsKey(key)) throw new IllegalStateException("Local deletion not verified");
                items.remove(key);
                bindings.remove(prefix + key);
                tombstones.merge(key, entry.getValue(), Math::max);
            }
        }
    }
}
