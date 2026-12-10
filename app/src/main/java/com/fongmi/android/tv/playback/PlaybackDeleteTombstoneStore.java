package com.fongmi.android.tv.playback;

import com.fongmi.android.tv.bean.PlaybackDeleteTombstone;
import com.fongmi.android.tv.db.AppDatabase;
import com.fongmi.android.tv.db.dao.PlaybackDeleteTombstoneDao;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** Persistent delete markers used to make remote playback sync monotonic. */
public final class PlaybackDeleteTombstoneStore {

    private static final long RETENTION_MS = TimeUnit.DAYS.toMillis(90);

    private PlaybackDeleteTombstoneStore() {
    }

    public static synchronized List<PlaybackDeleteTombstone> snapshot() {
        PlaybackDeleteTombstoneDao dao = dao();
        preservePortableEvents(dao.findAll());
        dao.deleteBefore(System.currentTimeMillis() - RETENTION_MS);
        return new ArrayList<>(dao.findAll());
    }

    public static synchronized void record(PlaybackProgressDeleteInput input, int cid, RemoteSyncConfig filter) {
        if (input == null) return;
        List<PlaybackDeleteTombstone> items = new ArrayList<>();
        append(items, input, cid, filter);
        preservePortableEvents(items, cid);
        persist(items);
    }

    public static synchronized void recordAll(List<PlaybackProgressDeleteInput> inputs, int cid, RemoteSyncConfig filter) {
        if (inputs == null || inputs.isEmpty()) return;
        List<PlaybackDeleteTombstone> items = new ArrayList<>();
        for (PlaybackProgressDeleteInput input : inputs) append(items, input, cid, filter);
        preservePortableEvents(items, cid);
        persist(items);
    }

    public static long latest(List<PlaybackDeleteTombstone> tombstones, String configKey, int cid,
                              String historyKey, String siteKey, String vodId) {
        if (tombstones == null || tombstones.isEmpty()) return 0;
        String identity = configIdentity(configKey, cid);
        String normalizedHistory = safe(historyKey);
        String normalizedSite = RemoteSyncConfig.normalize(siteKey);
        String normalizedVod = safe(vodId);
        long latest = 0;
        for (PlaybackDeleteTombstone tombstone : tombstones) {
            if (tombstone == null || !Objects.equals(identity, safe(tombstone.configKey))) continue;
            if (!matches(tombstone, normalizedHistory, normalizedSite, normalizedVod)) continue;
            latest = Math.max(latest, tombstone.deletedAt);
        }
        return latest;
    }

    public static String configIdentity(String configKey, int cid) {
        String value = PlaybackConfigIdentity.normalizeKey(configKey);
        if (!empty(value)) return value;
        value = PlaybackConfigIdentity.keyForCid(cid);
        return empty(value) ? "cid:" + Math.max(0, cid) : value;
    }

    private static void append(List<PlaybackDeleteTombstone> items, PlaybackProgressDeleteInput input,
                               int cid, RemoteSyncConfig filter) {
        input.normalize();
        if (filter != null && input.isAllScope() && filter.siteKeys != null && !filter.siteKeys.isEmpty()) {
            for (String site : filter.siteKeys) {
                String normalized = RemoteSyncConfig.normalize(site);
                if (empty(normalized)) continue;
                PlaybackProgressDeleteInput scoped = input.copy();
                scoped.scope = "site";
                scoped.siteKey = normalized;
                scoped.vodId = "";
                scoped.historyKey = "";
                items.add(create(scoped, cid));
            }
            return;
        }
        items.add(create(input, cid));
    }

    private static PlaybackDeleteTombstone create(PlaybackProgressDeleteInput input, int cid) {
        PlaybackDeleteTombstone tombstone = new PlaybackDeleteTombstone();
        tombstone.configKey = configIdentity(input.configKey, cid);
        tombstone.scope = input.isAllScope() ? "all" : input.isSiteScope() ? "site" : "item";
        tombstone.historyKey = safe(input.historyKey);
        tombstone.siteKey = RemoteSyncConfig.normalize(input.siteKey);
        tombstone.vodId = safe(input.vodId);
        if ("all".equals(tombstone.scope)) {
            tombstone.historyKey = "";
            tombstone.siteKey = "";
            tombstone.vodId = "";
        } else if ("site".equals(tombstone.scope)) {
            tombstone.historyKey = "";
            tombstone.vodId = "";
        } else if (!empty(tombstone.siteKey) && !empty(tombstone.vodId)) {
            // siteKey + vodId is portable across devices; historyKey may contain a local cid suffix.
            tombstone.historyKey = "";
        }
        tombstone.deletedAt = input.deletedAt > 0 ? input.deletedAt : System.currentTimeMillis();
        tombstone.id = digest(join(tombstone.configKey, tombstone.scope, tombstone.historyKey,
                tombstone.siteKey, tombstone.vodId));
        return tombstone;
    }

    private static boolean matches(PlaybackDeleteTombstone tombstone, String historyKey, String siteKey, String vodId) {
        if ("all".equals(tombstone.scope)) return true;
        if ("site".equals(tombstone.scope)) return Objects.equals(tombstone.siteKey, siteKey);
        if (!empty(tombstone.siteKey) && !empty(tombstone.vodId)) {
            return Objects.equals(tombstone.siteKey, siteKey) && Objects.equals(tombstone.vodId, vodId);
        }
        return !empty(tombstone.historyKey) && Objects.equals(tombstone.historyKey, historyKey);
    }

    private static void persist(List<PlaybackDeleteTombstone> items) {
        if (items == null || items.isEmpty()) return;
        PlaybackDeleteTombstoneDao dao = dao();
        preservePortableEvents(items);
        for (PlaybackDeleteTombstone item : items) {
            PlaybackDeleteTombstone existing = dao.find(item.id);
            if (newest(existing, item) == item) dao.insertOrUpdate(item);
        }
        dao.deleteBefore(System.currentTimeMillis() - RETENTION_MS);
    }

    static PlaybackDeleteTombstone newest(PlaybackDeleteTombstone existing, PlaybackDeleteTombstone incoming) {
        if (existing == null) return incoming;
        if (incoming == null || incoming.deletedAt <= existing.deletedAt) return existing;
        return incoming;
    }

    private static void preservePortableEvents(List<PlaybackDeleteTombstone> tombstones) { preservePortableEvents(tombstones, -1); }
    private static void preservePortableEvents(List<PlaybackDeleteTombstone> tombstones, int cid) {
        if (tombstones == null || tombstones.isEmpty()) return;
        com.fongmi.android.tv.db.AppDatabase database = AppDatabase.get();
        List<com.fongmi.android.tv.bean.Config> configs = database.getConfigDao().findAll();
        com.fongmi.android.tv.db.dao.HistoryDeletionEventDao eventDao = database.getHistoryDeletionEventDao();
        for (PlaybackDeleteTombstone tombstone : tombstones) {
            com.fongmi.android.tv.bean.Config source = null;
            for (com.fongmi.android.tv.bean.Config config : configs) {
                if (cid >= 0 ? config.getId() == cid : Objects.equals(tombstone.configKey, configIdentity(PlaybackConfigIdentity.keyForUrl(config.getUrl()), config.getId()))) {
                    if (source != null) { source=null; break; }
                    source=config;
                }
            }
            if (source == null || empty(source.getSyncIdentity())) continue;
            com.fongmi.android.tv.bean.HistoryDeletionEvent event = new com.fongmi.android.tv.bean.HistoryDeletionEvent();
            event.id = UUID.nameUUIDFromBytes(join(tombstone.id, source.getSyncIdentity(), String.valueOf(source.getType()), String.valueOf(tombstone.deletedAt)).getBytes(StandardCharsets.UTF_8)).toString();
            event.sourceId = source.getSyncIdentity(); event.configType = source.getType(); event.scope = tombstone.scope;
            event.historyKey = portableHistoryKey(tombstone.historyKey); event.siteKey = safe(tombstone.siteKey);
            event.vodId = safe(tombstone.vodId); event.deletedAt = tombstone.deletedAt;
            eventDao.insert(event);
        }
    }
    private static String portableHistoryKey(String key) {
        String value=safe(key); int suffix=value.lastIndexOf("@@@");
        if(suffix>value.indexOf("@@@") && suffix+3<value.length()) { try { Integer.parseInt(value.substring(suffix+3)); return value.substring(0,suffix); } catch(Exception ignored) {} }
        return value;
    }

    private static PlaybackDeleteTombstoneDao dao() {
        return AppDatabase.get().getPlaybackDeleteTombstoneDao();
    }

    private static String join(String... values) {
        StringBuilder builder = new StringBuilder();
        for (String value : values) builder.append(safe(value)).append('\n');
        return builder.toString();
    }

    private static String digest(String value) {
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder builder = new StringBuilder(bytes.length * 2);
            for (byte item : bytes) builder.append(String.format(Locale.ROOT, "%02x", item));
            return builder.toString();
        } catch (Exception e) {
            return value;
        }
    }

    private static String safe(String value) {
        return value == null ? "" : value.trim();
    }

    private static boolean empty(String value) {
        return value == null || value.isEmpty();
    }
}
