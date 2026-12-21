package com.fongmi.android.tv.webdav;

import android.content.ContentValues;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.system.Os;
import android.system.StructStat;
import androidx.sqlite.db.SupportSQLiteDatabase;
import com.fongmi.android.tv.bean.Backup;
import com.fongmi.android.tv.db.AppDatabase;
import com.fongmi.android.tv.playback.PlaybackConfigIdentity;
import com.fongmi.android.tv.playback.PlaybackDeleteTombstoneStore;
import com.fongmi.android.tv.remote.RemoteModels.RemoteProfile;
import com.fongmi.android.tv.remote.RemoteStore;
import com.github.catvod.utils.Prefers;
import com.google.gson.*;
import java.util.*;
import static com.fongmi.android.tv.webdav.WebDavDataCodec.*;

final class WebDavDataAndroidStore implements WebDavDataStore {
    private static final String[] PC_HISTORY = (String.join(" ", COLUMNS.get("History"))
            + " year tmdbId mediaType tmdbSeasonNumber tmdbEpisodeNumber").split(" ");

    private final AppDatabase database;
    private final SharedPreferences prefs;
    WebDavDataAndroidStore() { this(null, null); }
    WebDavDataAndroidStore(AppDatabase database, SharedPreferences prefs) { this.database = database; this.prefs = prefs; }
    private AppDatabase database() { return database == null ? AppDatabase.get() : database; }
    private SharedPreferences prefs() { return prefs == null ? Prefers.getPrefers() : prefs; }
    private SupportSQLiteDatabase db() { return database().getOpenHelper().getWritableDatabase(); }
    @Override public void transaction(Work work) throws Exception {
        synchronized (WebDavDataGeneration.LOCK) {
            SupportSQLiteDatabase db = db(); db.beginTransaction();
            try { work.run(); db.setTransactionSuccessful(); } finally { db.endTransaction(); }
        }
    }
    @Override public List<JsonObject> rows(String table) {
        return rows(table, COLUMNS.get(table));
    }
    List<JsonObject> pcHistories() {
        return rows("History", PC_HISTORY);
    }
    private List<JsonObject> rows(String table, String[] columns) {
        if (columns == null) throw new IllegalArgumentException("Unknown table");
        List<JsonObject> result = new ArrayList<>();
        try (Cursor cursor = db().query("SELECT " + joinColumns(columns) + " FROM [" + table + "]")) {
            while (cursor.moveToNext()) {
                JsonObject row = new JsonObject();
                for (int i = 0; i < columns.length; i++) {
                    switch (cursor.getType(i)) {
                        case Cursor.FIELD_TYPE_NULL: row.add(columns[i], JsonNull.INSTANCE); break;
                        case Cursor.FIELD_TYPE_INTEGER: row.addProperty(columns[i], cursor.getLong(i)); break;
                        case Cursor.FIELD_TYPE_FLOAT: row.addProperty(columns[i], cursor.getDouble(i)); break;
                        case Cursor.FIELD_TYPE_STRING: row.addProperty(columns[i], cursor.getString(i)); break;
                        default: throw new IllegalStateException("Unsupported database field");
                    }
                }
                result.add(row);
            }
        }
        return result;
    }
    private String joinColumns(String[] columns) {
        StringBuilder out = new StringBuilder();
        for (String column : columns) { if (out.length() > 0) out.append(','); out.append('[').append(column).append(']'); }
        return out.toString();
    }
    @Override public void put(String table, JsonObject row, JsonObject previous) {
        put(table, row, previous, COLUMNS.get(table));
    }
    void putPcHistory(JsonObject row, JsonObject previous) {
        put("History", row, previous, PC_HISTORY);
    }
    private void put(String table, JsonObject row, JsonObject previous, String[] columns) {
        ContentValues values = new ContentValues();
        for (String column : columns) {
            if (column.equals("id") || !row.has(column)) continue;
            JsonElement value = row.get(column);
            if (value.isJsonNull()) values.putNull(column);
            else if (value.getAsJsonPrimitive().isBoolean()) values.put(column, value.getAsBoolean() ? 1 : 0);
            else if (value.getAsJsonPrimitive().isNumber()) {
                if (column.equals("speed")) values.put(column, value.getAsDouble()); else values.put(column, value.getAsLong());
            } else values.put(column, value.getAsString());
        }
        if (previous == null) db().insert(table, SQLiteDatabase.CONFLICT_ABORT, values);
        else {
            String primary = Arrays.asList(COLUMNS.get(table)).contains("id") ? "id" : table.equals("Live") ? "name" : "key";
            int changed = db().update(table, SQLiteDatabase.CONFLICT_ABORT, values, "[" + primary + "] = ?", new Object[]{previous.get(primary).getAsString()});
            if (changed != 1) throw new IllegalStateException("Row changed");
        }
    }
    @Override public void delete(String table, JsonObject row) {
        String primary = Arrays.asList(COLUMNS.get(table)).contains("id") ? "id" : table.equals("Live") ? "name" : "key";
        db().delete(table, "[" + primary + "] = ?", new Object[]{row.get(primary).getAsString()});
    }
    @Override public Map<String, ?> preferences() { return prefs().getAll(); }
    @Override public void preference(String key, Object value) {
        SharedPreferences target = prefs();
        synchronized (target) { preference(key, value, target.getAll().get(key), () -> {}); }
    }
    @Override public void preference(String key, Object value, Object expected, Runnable guard) {
        SharedPreferences target = prefs();
        synchronized (target) {
        Object current = target.getAll().get(key);
        if (Objects.equals(current, value) && Objects.equals(current, expected)) { guard.run(); return; }
        SharedPreferences.Editor edit = target.edit();
        if (value == null) edit.remove(key);
        else if (value instanceof String) edit.putString(key, (String)value);
        else if (value instanceof Integer) edit.putInt(key, (Integer)value);
        else if (value instanceof Long) edit.putLong(key, (Long)value);
        else if (value instanceof Float) edit.putFloat(key, (Float)value);
        else if (value instanceof Boolean) edit.putBoolean(key, (Boolean)value);
        else if (value instanceof Set) { Set<String> strings = new LinkedHashSet<>(); for (Object item : (Set<?>)value) strings.add((String)item); edit.putStringSet(key, strings); }
        else throw new IllegalArgumentException("Unsupported preference value");
        guard.run();
        if (!Objects.equals(expected, target.getAll().get(key))) throw new IllegalStateException("Preference changed");
        guard.run();
        if (!edit.commit()) throw new IllegalStateException("Preference commit failed");
        }
    }
    @Override public String preferenceOwner(String key) { return Backup.webDavPreferenceOwner(key); }
    @Override public List<JsonObject> relays() {
        synchronized (RemoteStore.class) {
        List<JsonObject> rows = new ArrayList<>();
        for (RemoteProfile profile : RemoteStore.get().profiles) {
            JsonObject row = new JsonObject(); row.addProperty("serverOrigin", profile.serverOrigin);
            row.addProperty("serverUrl", profile.serverUrl); row.addProperty("enabled", profile.enabled); row.addProperty("keepOnline", profile.keepOnline); rows.add(row);
        }
        return rows;
        }
    }
    @Override public void relay(JsonObject row) {
        synchronized (RemoteStore.class) { relay(row, relayCurrent(row), () -> {}); }
    }
    private JsonObject relayCurrent(JsonObject value) {
        for (JsonObject row : relays()) if (row.get("serverOrigin").equals(value.get("serverOrigin"))) return row;
        return null;
    }
    @Override public void relay(JsonObject row, JsonObject expected, Runnable guard) {
        if (row.size() != 4 || !text(row,"serverOrigin").equals(com.fongmi.android.tv.remote.RemoteTokens.normalizeOrigin(text(row,"serverUrl")))) throw new IllegalArgumentException("Invalid portable relay");
        synchronized (RemoteStore.class) {
            guard.run();
            if (!Objects.equals(expected, relayCurrent(row))) throw new IllegalStateException("Relay changed");
            guard.run();
            if (RemoteStore.prepareProfile(text(row,"serverUrl"), row.get("enabled").getAsBoolean(), row.get("keepOnline").getAsBoolean()) == null) throw new IllegalStateException("Relay update failed");
            String persisted = com.fongmi.android.tv.App.gson().toJson(RemoteStore.get());
            SharedPreferences.Editor edit = Prefers.getPrefers().edit().putString("remote_trust_store", persisted);
            guard.run();
            if (!edit.commit()) throw new IllegalStateException("Relay commit failed");
            if (com.fongmi.android.tv.setting.Setting.hasFileAccess()) {
                String actual = com.github.catvod.utils.Path.read(com.github.catvod.utils.Path.root("WebHTV/RemoteTrust/profile.json"));
                if (!JsonParser.parseString(persisted).equals(JsonParser.parseString(actual))) throw new IllegalStateException("Relay file not confirmed");
            }
        }
    }
    @Override public Map<String, WebDavJsonMaster.HistoryDeletion> historyDeletions() {
        Map<String, WebDavJsonMaster.HistoryDeletion> result = new TreeMap<>();
        for (com.fongmi.android.tv.bean.HistoryDeletionEvent row : database().getHistoryDeletionEventDao().findAll())
            result.put(row.id, new WebDavJsonMaster.HistoryDeletion(row.id,row.sourceId,row.configType,row.scope,row.historyKey,row.siteKey,row.vodId,row.deletedAt));
        return result;
    }
    @Override public void historyDeletion(WebDavJsonMaster.HistoryDeletion event) {
        com.fongmi.android.tv.bean.HistoryDeletionEvent row = new com.fongmi.android.tv.bean.HistoryDeletionEvent();
        row.id=event.id; row.sourceId=event.sourceId; row.configType=event.configType; row.scope=event.scope;
        row.historyKey=event.historyKey; row.siteKey=event.siteKey; row.vodId=event.vodId; row.deletedAt=event.deletedAt;
        database().getHistoryDeletionEventDao().insert(row);
    }
    @Override public String generation() {
        try {
            String epoch = WebDavDataGeneration.epoch();
            StructStat stat = Os.stat(db().getPath());
            return epoch.isEmpty() ? "" : "db:" + stat.st_dev + ":" + stat.st_ino + ":" + epoch;
        }
        catch (Exception e) { return ""; }
    }
    @Override public boolean historyBlocked(JsonObject row, JsonObject source) {
        String key = text(row,"key"); String[] parts = key.split("@@@", -1);
        long updated = number(row,"createTime");
        long deleted = PlaybackDeleteTombstoneStore.latest(database().getPlaybackDeleteTombstoneDao().findAll(),
                PlaybackConfigIdentity.keyForUrl(text(source,"url")), integer(row,"cid"), key,
                parts.length > 0 ? parts[0] : "", parts.length > 1 ? parts[1] : "");
        return deleted > 0 && deleted >= updated;
    }
}
