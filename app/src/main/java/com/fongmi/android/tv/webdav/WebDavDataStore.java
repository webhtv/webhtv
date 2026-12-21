package com.fongmi.android.tv.webdav;

import com.google.gson.JsonObject;
import java.util.List;
import java.util.Map;

interface WebDavDataStore {
    interface Work { void run() throws Exception; }
    void transaction(Work work) throws Exception;
    List<JsonObject> rows(String table) throws Exception;
    void put(String table, JsonObject row, JsonObject previous) throws Exception;
    void delete(String table, JsonObject row) throws Exception;
    Map<String, ?> preferences();
    void preference(String key, Object value) throws Exception;
    default void preference(String key, Object value, Object expected, Runnable guard) throws Exception {
        synchronized (this) {
            guard.run();
            if (!java.util.Objects.equals(expected, preferences().get(key))) throw new IllegalStateException("Preference changed");
            guard.run();
            preference(key, value);
        }
    }
    String preferenceOwner(String key);
    List<JsonObject> relays();
    void relay(JsonObject value) throws Exception;
    default void relay(JsonObject value, JsonObject expected, Runnable guard) throws Exception {
        synchronized (this) {
            guard.run();
            JsonObject current = null;
            for (JsonObject row : relays()) if (row.get("serverOrigin").equals(value.get("serverOrigin"))) current = row;
            if (!java.util.Objects.equals(expected, current)) throw new IllegalStateException("Relay changed");
            guard.run();
            relay(value);
        }
    }
    default Map<String, WebDavJsonMaster.HistoryDeletion> historyDeletions() throws Exception { return java.util.Collections.emptyMap(); }
    default void historyDeletion(WebDavJsonMaster.HistoryDeletion event) throws Exception { throw new UnsupportedOperationException("Durable events unsupported"); }
    String generation();
    boolean historyBlocked(JsonObject row, JsonObject source) throws Exception;
}
