package com.fongmi.android.tv.server;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.Strictness;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Wire-only LAN sync rules. No preferences, database, transport or application version. */
public final class LanSyncProtocol {
    public static final String CAPABILITIES_PATH = "/lan/sync/capabilities";
    public static final int MAX_CAPABILITIES_BYTES = 8192;
    public static final List<String> FEATURES = List.of("config", "history", "keep", "follow", "search", "settings", "spider", "webHome", "loginState", "remoteRelay", "mpvConfig");
    private static final Set<String> BASIC = Set.of("config", "history", "keep");
    private static final Gson JSON = new GsonBuilder().setStrictness(Strictness.STRICT).create();

    private LanSyncProtocol() { }

    public static final class ProtocolException extends IllegalArgumentException {
        public final int status;
        public ProtocolException(int status, String message) { super(message); this.status = status; }
    }
    public static ProtocolException invalid(String field) { return new ProtocolException(400, "Invalid sync " + field); }
    public static ProtocolException incompatible(String message) { return new ProtocolException(409, message); }

    public static JsonObject object(String text) {
        try {
            JsonElement value = JSON.fromJson(text, JsonElement.class);
            if (value == null || !value.isJsonObject()) throw invalid("JSON object");
            return value.getAsJsonObject();
        } catch (ProtocolException e) { throw e; }
        catch (RuntimeException e) { throw invalid("JSON object"); }
    }
    public static JsonArray array(String text) {
        try {
            JsonElement value = JSON.fromJson(text, JsonElement.class);
            if (value == null || !value.isJsonArray()) throw invalid("array");
            return value.getAsJsonArray();
        } catch (ProtocolException e) { throw e; }
        catch (RuntimeException e) { throw invalid("array"); }
    }
    public static void requireLegacyConfig(JsonObject options) {
        if (!selected(options, "config") && (selected(options, "history") || selected(options, "keep")))
            throw incompatible("Legacy receiving devices need config selected with history/keep; peer-local source IDs cannot be safely mapped");
    }
    public static String string(JsonElement value, String field) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) throw invalid(field);
        return value.getAsString();
    }
    public static long integer(JsonElement value, String field) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()
                || !value.getAsString().matches("-?(0|[1-9][0-9]*)")) throw invalid(field);
        try { return Long.parseLong(value.getAsString()); } catch (RuntimeException e) { throw invalid(field); }
    }
    public static boolean bool(JsonElement value, String field) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) throw invalid(field);
        return value.getAsBoolean();
    }
    public static boolean legacyMarker(String marker) {
        if (marker == null) return true;
        if (!marker.matches("0|[1-9][0-9]*")) throw invalid("protocol");
        if (!"1".equals(marker)) throw incompatible("Unsupported sync protocol; upgrade the peer");
        return false;
    }
    public static JsonObject capabilities(String device) {
        JsonObject result = new JsonObject(); result.addProperty("device", device); result.addProperty("protocol", 1);
        JsonArray features = new JsonArray(); FEATURES.forEach(features::add); result.add("features", features); return result;
    }
    public static Peer legacy() { return new Peer(true, BASIC); }
    public static Peer capabilities(int status, String text, String device) {
        // Called only after a paired, pinned TLS request. Old route-missing 404s do not authenticate the token.
        if (status == 404) return legacy();
        if (status != 200) throw incompatible("Capability request refused (" + status + "); check pairing and local write permission");
        if (text == null || text.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > MAX_CAPABILITIES_BYTES) throw invalid("capabilities size");
        JsonObject root = object(text);
        if (!device.equals(string(root.get("device"), "device"))) throw incompatible("Receiver identity did not match");
        if (integer(root.get("protocol"), "protocol") != 1) throw incompatible("Unsupported sync protocol; upgrade the peer");
        Set<String> features = names(root.get("features"), false);
        if (root.has("required")) names(root.get("required"), true);
        return new Peer(false, features);
    }
    private static Set<String> names(JsonElement value, boolean required) {
        if (value == null || !value.isJsonArray() || value.getAsJsonArray().size() > 64) throw invalid("features");
        Set<String> result = new LinkedHashSet<>();
        for (JsonElement item : value.getAsJsonArray()) {
            String name = string(item, "feature");
            if (name.length() > 64 || name.isEmpty()) throw invalid("feature");
            if (FEATURES.contains(name)) result.add(name);
            else if (required) throw incompatible("Unsupported required sync feature: " + name);
        }
        return result;
    }
    public static JsonObject options(String text, boolean legacy) {
        JsonObject source = object(text);
        JsonObject result = new JsonObject();
        for (String feature : FEATURES) result.addProperty(feature, false);
        result.addProperty("paths", "");
        for (Map.Entry<String, JsonElement> entry : source.entrySet()) {
            String name = entry.getKey();
            if ("paths".equals(name)) {
                String paths = string(entry.getValue(), name);
                if (legacy && !paths.isEmpty() && source.has("spider") && bool(source.get("spider"), "spider")) throw incompatible("Legacy peer supports only config, history and keep; disable files");
                result.addProperty(name, legacy ? "" : paths);
            } else if (FEATURES.contains(name)) {
                boolean selected = bool(entry.getValue(), name);
                if (legacy && selected && !BASIC.contains(name)) throw incompatible("Legacy peer supports only config, history and keep; disable " + name);
                result.addProperty(name, selected);
            } else if ("required".equals(name)) names(entry.getValue(), true);
            else if (legacy || !entry.getValue().isJsonPrimitive() || !entry.getValue().getAsJsonPrimitive().isBoolean()) throw invalid("option " + name);
            // Unknown optional flags from protocol 1 have no local effect.
        }
        return result;
    }
    public static void requireSelection(JsonObject options) {
        if (FEATURES.stream().noneMatch(name -> selected(options, name)) && string(options.get("paths"), "paths").isEmpty())
            throw incompatible("No shared selected sync items; choose config, history or keep, or upgrade the peer");
    }
    public static boolean selected(JsonObject options, String name) { return options.has(name) && bool(options.get(name), name); }
    public static List<String> excluded(JsonObject requested, JsonObject selected) {
        List<String> result = new ArrayList<>();
        for (String feature : FEATURES) if (selected(requested, feature) && !selected(selected, feature)) result.add(feature);
        if (!string(requested.get("paths"), "paths").isEmpty() && string(selected.get("paths"), "paths").isEmpty()) result.add("paths");
        return result;
    }
    public static final class Peer {
        public final boolean legacy;
        public final Set<String> features;
        private Peer(boolean legacy, Set<String> features) { this.legacy = legacy; this.features = Set.copyOf(features); }
        public String marker() { return legacy ? "" : "&syncProtocol=1"; }
        public JsonObject select(JsonObject requested) {
            JsonObject result = options(requested.toString(), false);
            for (String name : FEATURES) {
                boolean selected = selected(requested, name) && features.contains(name);
                result.addProperty(name, selected);
            }
            if (legacy || !features.contains("spider")) result.addProperty("paths", "");
            requireSelection(result);
            return result;
        }
    }
    public static JsonObject config(String text) {
        JsonObject config = object(text);
        long id = integer(config.get("id"), "config id");
        long type = integer(config.get("type"), "config type");
        if (id <= 0 || id > Integer.MAX_VALUE || type < 0 || type > Integer.MAX_VALUE) throw invalid("config identity");
        String url = string(config.get("url"), "config URL");
        if (url.isBlank()) throw invalid("config URL");
        if (config.has("interfaceKey") && !config.get("interfaceKey").isJsonNull()) string(config.get("interfaceKey"), "config interfaceKey");
        return config;
    }

    public static String mappedKey(String key, int sourceCid, int targetCid) {
        String symbol = "@@@", reader = symbol + "reader";
        String tail = key.endsWith(reader) ? reader : "";
        String core = tail.isEmpty() ? key : key.substring(0, key.length() - reader.length());
        int separator = core.lastIndexOf(symbol);
        if (separator > core.indexOf(symbol) && core.substring(separator + symbol.length()).equals(String.valueOf(sourceCid)))
            return core.substring(0, separator) + symbol + targetCid + tail;
        return key;
    }

    public static JsonArray configMapping(String text) {
        JsonArray input = array(text), result = new JsonArray();
        Set<Integer> ids = new java.util.HashSet<>();
        Set<String> addresses = new java.util.HashSet<>();
        for (JsonElement element : input) {
            if (!element.isJsonObject()) throw invalid("config mapping");
            JsonObject source = config(element.toString()), row = new JsonObject();
            int id = source.get("id").getAsInt(), type = source.get("type").getAsInt();
            String url = source.get("url").getAsString();
            if (!ids.add(id) || !addresses.add(type + "\n" + url)) throw invalid("ambiguous config mapping");
            row.addProperty("id", id); row.addProperty("type", type); row.addProperty("url", url);
            if (source.has("name")) row.addProperty("name", string(source.get("name"), "config name"));
            if (source.has("time")) row.addProperty("time", integer(source.get("time"), "config time"));
            result.add(row);
        }
        return result;
    }

    public static final class MappingCapture {
        public final String sender;
        private final java.util.function.BooleanSupplier active;
        private JsonArray configs;
        public MappingCapture(String sender, java.util.function.BooleanSupplier active) { this.sender=sender; this.active=active; }
        public synchronized void accept(String configText, String targets) {
            if (!active.getAsBoolean() || configs != null) throw incompatible("Mapping capture canceled or already complete");
            JsonArray mapping = configMapping(configText);
            for (JsonElement element : array(targets)) {
                if (!element.isJsonObject()) throw invalid("mapping targets");
                JsonObject row=element.getAsJsonObject(); string(row.get("key"),"mapping target key"); integer(row.get("cid"),"mapping target cid");
            }
            if (!active.getAsBoolean()) throw incompatible("Mapping capture canceled");
            configs=mapping;
        }
        public synchronized JsonArray result() {
            if (!active.getAsBoolean() || configs == null) throw incompatible("Missing authenticated reciprocal mapping callback; pair both directions and retry");
            return configs.deepCopy();
        }
        public boolean active() { return active.getAsBoolean(); }
    }

    public static JsonObject projectLegacy(JsonObject source, JsonArray remoteConfigs) {
        JsonArray mapping = configMapping(remoteConfigs.toString());
        JsonObject result = source.deepCopy();
        JsonArray configs = new JsonArray();
        Set<Integer> nonPoint = new java.util.HashSet<>();
        for (JsonElement element : source.has("config") ? array(source.get("config").toString()) : new JsonArray()) {
            JsonObject local = config(element.toString());
            if (local.get("type").getAsInt() == 0) configs.add(local.deepCopy());
            else nonPoint.add(local.get("id").getAsInt());
        }
        Map<Integer, Integer> cids = new java.util.HashMap<>();
        for (JsonElement element : configs) {
            JsonObject local = element.getAsJsonObject();
            Integer target = null;
            for (JsonElement candidate : mapping) {
                JsonObject remote = candidate.getAsJsonObject();
                if (local.get("type").equals(remote.get("type")) && local.get("url").equals(remote.get("url"))) target = remote.get("id").getAsInt();
            }
            if (target == null) throw incompatible("Legacy VOD sync requires matching interface URLs and types on both devices; add the VOD interface on the receiver first");
            int original = local.get("id").getAsInt();
            if (cids.put(original, target) != null) throw invalid("duplicate source config id");
        }
        if (configs.isEmpty()) throw incompatible("No VOD interfaces or records to sync; live and wallpaper data are excluded from legacy sync");
        for (JsonElement element : configs) {
            JsonObject config = element.getAsJsonObject();
            config.addProperty("id", cids.get(config.get("id").getAsInt()));
            config.remove("interfaceKey");
        }
        if (source.has("config")) result.add("config", configs);
        result.remove("live");
        if (result.has("prefers")) {
            JsonObject prefers = result.getAsJsonObject("prefers");
            prefers.remove("config_1"); prefers.remove("config_2");
        }
        for (String domain : List.of("history", "keep", "tmdbSeasonProgress")) {
            if (!result.has(domain)) continue;
            if (!result.get(domain).isJsonArray()) throw invalid(domain);
            JsonArray retained = new JsonArray();
            for (JsonElement element : result.getAsJsonArray(domain)) {
                if (!element.isJsonObject()) throw invalid(domain + " row");
                JsonObject row = element.getAsJsonObject();
                int original = Math.toIntExact(integer(row.get("cid"), domain + " cid"));
                boolean live = "keep".equals(domain) && row.has("type") && integer(row.get("type"), "keep type") == 1;
                if (live || nonPoint.contains(original)) continue;
                Integer target = cids.get(original);
                if (target == null) throw incompatible("Missing VOD interface mapping for legacy " + domain);
                row.addProperty("cid", target);
                for (String field : List.of("key", "legacyKey", "sourceHistoryKey")) if (row.has(field) && !row.get(field).isJsonNull())
                    row.addProperty(field, mappedKey(string(row.get(field), field), original, target));
                retained.add(row);
            }
            result.add(domain,retained);
        }
        return result;
    }

    public static JsonObject mergeRow(JsonObject local, JsonObject incoming, String timestamp, long deletedAt) {
        long time = incoming.has(timestamp) && !incoming.get(timestamp).isJsonNull() ? integer(incoming.get(timestamp), timestamp) : 0;
        if (deletedAt > 0 && time <= deletedAt) return null;
        if (local != null && (time == 0 || time <= (local.has(timestamp) ? integer(local.get(timestamp), timestamp) : 0))) return local.deepCopy();
        return overlay(local, incoming);
    }
    public static JsonObject overlay(JsonObject local, JsonObject incoming) {
        JsonObject merged = local == null ? new JsonObject() : local.deepCopy();
        for (Map.Entry<String, JsonElement> entry : incoming.entrySet()) if (!entry.getValue().isJsonNull()) merged.add(entry.getKey(), entry.getValue().deepCopy());
        return merged;
    }
}
