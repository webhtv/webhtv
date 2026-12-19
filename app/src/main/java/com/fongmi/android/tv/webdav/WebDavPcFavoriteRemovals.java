package com.fongmi.android.tv.webdav;

import android.database.Cursor;
import android.util.AtomicFile;

import androidx.sqlite.db.SupportSQLiteDatabase;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.bean.Keep;
import com.fongmi.android.tv.db.AppDatabase;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/** Local evidence only. The PC adapter still has to match a confirmed sharing binding. */
public final class WebDavPcFavoriteRemovals {
    private static final int MAGIC = 0x50465232;
    private static final int ENTRY_LIMIT = 128;
    private static final int FILE_LIMIT = 256 * 1024;
    private static final int ID_LIMIT = 128;
    private static final int KEY_LIMIT = 512;
    private static final String SEPARATOR = AppDatabase.SYMBOL;
    private static final Pattern PRIVATE_ID = Pattern.compile(
            "(?i)[\\p{Cntrl}]|//|\\b(?:cookie|authorization|password|passwd|passphrase|secret|token|session|api[-_]?key|x[-_]?api[-_]?key|signature|sign)\\s*[:=]");

    private WebDavPcFavoriteRemovals() { }

    record Removal(String generation, String sourceId, String localKey, long deletedAt, long createTime) {
        Removal(String generation, String sourceId, String localKey, long deletedAt) {
            this(generation, sourceId, localKey, deletedAt, 0L);
        }
    }
    private record Source(String id, String digest) { }
    private record Bound(Removal removal, int cid, String sourceDigest) { }
    private record Route(String pcKey, String base) {
        static Route from(String key, int cid) {
            if (!bounded(key, KEY_LIMIT) || cid <= 0) return null;
            String[] parts = key.split(SEPARATOR, -1);
            if (parts.length != 2 && (parts.length != 3 || !parts[2].equals(Integer.toString(cid)))) return null;
            if (parts[0].trim().isEmpty() || parts[1].trim().isEmpty() || PRIVATE_ID.matcher(key).find()) return null;
            return new Route(WebDavPcSyncCodec.favoriteKey("vod", parts[0], parts[1]), parts[0] + SEPARATOR + parts[1]);
        }
    }

    /** Returns false when the caller should use the unchanged local delete path. */
    public static boolean deleteIfEligible(Keep requested) {
        if (requested.getType() != 0) return false;
        String epoch = eligibleEpoch();
        if (epoch == null) return false;
        int cid = requested.getCid();
        String key = requested.getKey();
        long expectedTime = requested.getCreateTime();
        String expectedTitle = requested.getVodName(), expectedPic = requested.getVodPic();
        synchronized (WebDavDataGeneration.LOCK) {
            if (!epoch.equals(eligibleEpoch())) return false;
            AppDatabase database = AppDatabase.get();
            if (database.inTransaction()) return false;
            Bound removed = database.runInTransaction(() -> {
                Keep actual = database.getKeepDao().find(cid, key);
                if (actual == null || actual.getCreateTime() != expectedTime || !Objects.equals(expectedTitle, actual.getVodName())
                        || !Objects.equals(expectedPic, actual.getVodPic())) return null;
                SupportSQLiteDatabase sql = database.getOpenHelper().getWritableDatabase();
                Route route = Route.from(actual.getKey(), actual.getCid());
                Source source = null;
                String generation = "";
                try {
                    if (route != null) {
                        generation = new WebDavDataAndroidStore(database, null).generation();
                        if (bounded(generation, ID_LIMIT)) source = source(sql, actual.getCid());
                    }
                } catch (RuntimeException ignored) { }

                int deleted = sql.delete("Keep", "type = 0 AND cid = ? AND [key] = ?", new Object[]{cid, key});
                if (deleted != 1 || source == null) return null;
                long when = System.currentTimeMillis(), created = actual.getCreateTime();
                try {
                    if (created <= 0 || when < created || hasLocalRow(sql, key, route)) return null;
                    return new Bound(new Removal(generation, source.id, actual.getKey(), when, created), actual.getCid(), source.digest);
                } catch (RuntimeException ignored) { return null; }
            });
            // Room has committed before any evidence can become visible to the adapter.
            if (removed != null && epoch.equals(eligibleEpoch())) remember(epoch, removed);
            return true;
        }
    }

    static Map<String, Removal> read() {
        String epoch = eligibleEpoch();
        if (epoch == null) return Map.of();
        synchronized (WebDavDataGeneration.LOCK) {
            if (!epoch.equals(eligibleEpoch())) return Map.of();
            try {
                AppDatabase database = AppDatabase.get();
                String generation = new WebDavDataAndroidStore(database, null).generation();
                if (!bounded(generation, ID_LIMIT)) return Map.of();
                AtomicFile file = journal();
                Map<String, Bound> entries = load(file, epoch, generation);
                if (entries.isEmpty()) return Map.of();
                int originalCount = entries.size();
                Map<String, Removal> result = new LinkedHashMap<>();
                database.runInTransaction(() -> {
                    SupportSQLiteDatabase sql = database.getOpenHelper().getWritableDatabase();
                    Iterator<Map.Entry<String, Bound>> it = entries.entrySet().iterator();
                    while (it.hasNext()) {
                        Map.Entry<String, Bound> entry = it.next();
                        Bound bound = entry.getValue();
                        String key = bound.removal.localKey;
                        Source source = source(sql, bound.cid);
                        if (source == null || !source.id.equals(bound.removal.sourceId) || !source.digest.equals(bound.sourceDigest)
                                || hasLocalRow(sql, key, Route.from(key, bound.cid))) {
                            it.remove();
                        } else {
                            result.put(entry.getKey(), bound.removal);
                        }
                    }
                });
                if (!epoch.equals(eligibleEpoch())) return Map.of();
                if (entries.size() != originalCount) save(file, epoch, generation, entries);
                return Map.copyOf(result);
            } catch (IOException | RuntimeException ignored) { return Map.of(); }
        }
    }

    private static String eligibleEpoch() {
        try {
            String value = WebDavSettings.cachedPcFavoriteEpoch();
            return bounded(value, ID_LIMIT) ? value : null;
        } catch (RuntimeException ignored) { return null; }
    }

    private static Source source(SupportSQLiteDatabase db, int cid) {
        String url, id;
        try (Cursor cursor = db.query("SELECT url, syncIdentity FROM Config WHERE type = 0 AND id = ? "
                + "AND length(url) <= 8192 AND length(syncIdentity) <= ?", new Object[]{cid, ID_LIMIT})) {
            if (!cursor.moveToFirst()) return null;
            url = cursor.getString(0);
            id = cursor.getString(1);
        }
        if (!bounded(id, ID_LIMIT) || !WebDavPcSyncCodec.isSafeSubscriptionUrl(url)) return null;
        try (Cursor cursor = db.query("SELECT 1 FROM Config WHERE type = 0 AND id <> ? "
                + "AND (syncIdentity = ? OR rtrim(url, '/') = rtrim(?, '/')) LIMIT 1", new Object[]{cid, id, url})) {
            return cursor.moveToFirst() ? null : new Source(id, WebDavPcSyncCodec.sourceDigest(url));
        }
    }

    private static boolean hasLocalRow(SupportSQLiteDatabase sql, String raw, Route route) {
        try (Cursor cursor = sql.query("SELECT 1 FROM Keep WHERE [key] IN (?, ?) OR "
                + "(type = 0 AND [key] = (? || CAST(cid AS TEXT))) LIMIT 1", new Object[]{raw, route.base, route.base + SEPARATOR})) {
            return cursor.moveToFirst();
        }
    }

    private static AtomicFile journal() {
        return new AtomicFile(new File(App.get().getNoBackupFilesDir(), "webdav-pc-favorite-removals-v1.bin"));
    }

    private static void remember(String epoch, Bound bound) {
        try {
            AtomicFile file = journal();
            Removal event = bound.removal;
            Map<String, Bound> entries = load(file, epoch, event.generation);
            String key = Route.from(event.localKey, bound.cid).pcKey;
            entries.remove(key);
            entries.put(key, bound);
            if (entries.size() > ENTRY_LIMIT) entries.remove(entries.keySet().iterator().next());
            save(file, epoch, event.generation, entries);
        } catch (IOException | RuntimeException ignored) { }
    }

    private static Map<String, Bound> load(AtomicFile file, String epoch, String generation) throws IOException {
        Map<String, Bound> entries = new LinkedHashMap<>();
        try (FileInputStream stream = file.openRead(); DataInputStream in = new DataInputStream(new BufferedInputStream(stream))) {
            if (stream.getChannel().size() > FILE_LIMIT) throw new IOException();
            if (in.readInt() != MAGIC || !epoch.equals(in.readUTF()) || !generation.equals(in.readUTF())) return entries;
            int count = in.readInt();
            if (count < 0 || count > ENTRY_LIMIT) throw new IOException();
            for (int i = 0; i < count; i++) {
                int cid = in.readInt();
                String localKey = in.readUTF(), sourceId = in.readUTF(), digest = in.readUTF();
                long deletedAt = in.readLong(), createTime = in.readLong();
                Route route = Route.from(localKey, cid);
                if (route == null || !bounded(sourceId, ID_LIMIT) || !WebDavPcSyncCodec.isDigest(digest)
                        || createTime <= 0 || deletedAt < createTime) throw new IOException();
                Removal event = new Removal(generation, sourceId, localKey, deletedAt, createTime);
                if (entries.put(route.pcKey, new Bound(event, cid, digest)) != null) throw new IOException();
            }
            if (in.read() != -1) throw new IOException();
        } catch (FileNotFoundException ignored) { }
        return entries;
    }

    private static void save(AtomicFile file, String epoch, String generation, Map<String, Bound> entries) throws IOException {
        FileOutputStream stream = file.startWrite();
        boolean success = false;
        try {
            DataOutputStream out = new DataOutputStream(new BufferedOutputStream(stream));
            out.writeInt(MAGIC);
            out.writeUTF(epoch);
            out.writeUTF(generation);
            out.writeInt(entries.size());
            for (Bound bound : entries.values()) {
                out.writeInt(bound.cid);
                out.writeUTF(bound.removal.localKey);
                out.writeUTF(bound.removal.sourceId);
                out.writeUTF(bound.sourceDigest);
                out.writeLong(bound.removal.deletedAt);
                out.writeLong(bound.removal.createTime);
            }
            out.flush();
            stream.getFD().sync();
            file.finishWrite(stream);
            success = true;
        } finally {
            if (!success) file.failWrite(stream);
        }
    }

    private static boolean bounded(String value, int max) { return value != null && !value.isEmpty() && value.length() <= max; }
}
