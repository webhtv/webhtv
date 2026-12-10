package com.fongmi.android.tv.webdav;

import com.google.gson.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

final class WebDavDataCodec {
    static final Gson GSON = new GsonBuilder().serializeNulls().disableHtmlEscaping().create();
    static final Map<String, String[]> COLUMNS = new LinkedHashMap<>();
    static {
        COLUMNS.put("Config", fields("id type time url json name logo home parse syncIdentity syncAddressAliasesJson"));
        COLUMNS.put("Site", fields("key searchable changeable"));
        COLUMNS.put("Live", fields("name keep boot pass"));
        COLUMNS.put("History", fields("key vodPic wallPic vodName vodFlag vodRemarks episodeUrl revSort revPlay createTime opening ending position duration speed scale cid"));
        COLUMNS.put("Keep", fields("key siteName vodName vodPic createTime type cid"));
        COLUMNS.put("Track", fields("id type key name format selected"));
        COLUMNS.put("Device", fields("id uuid name ip type"));
    }
    private static String[] fields(String value) { return value.split(" "); }
    static WebDavModule module(String table) {
        switch (table) {
            case "Config": case "Site": case "Live": return WebDavModule.CONFIG;
            case "History": return WebDavModule.HISTORY;
            case "Keep": return WebDavModule.KEEP;
            case "Track": return WebDavModule.TRACKS;
            case "Device": return WebDavModule.DEVICES;
            default: throw new IllegalArgumentException("Unknown table");
        }
    }
    static String text(JsonObject o, String key) { return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : ""; }
    static int integer(JsonObject o, String key) { return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsInt() : 0; }
    static long number(JsonObject o, String key) { return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsLong() : 0; }
    static String digest(String value) {
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder();
            for (byte b : bytes) out.append(String.format(Locale.ROOT, "%02x", b & 255));
            return out.toString();
        } catch (Exception e) { throw new IllegalStateException(e); }
    }
    static JsonObject source(JsonObject config) {
        JsonObject result = new JsonObject();
        result.add("url", config.get("url")); result.add("type", config.get("type"));
        result.add("syncIdentity", config.get("syncIdentity")); result.add("syncAddressAliasesJson", config.get("syncAddressAliasesJson"));
        return result;
    }
    static String identity(String kind, JsonObject row, JsonObject source) {
        JsonArray key = new JsonArray(); key.add(kind);
        if (source != null) {
            JsonObject stable = new JsonObject(); stable.add("type", source.get("type"));
            stable.add("identity", text(source, "syncIdentity").isEmpty() ? source.get("url") : source.get("syncIdentity")); key.add(stable);
        }
        switch (kind) {
            case "Config": key.add(text(row, "syncIdentity").isEmpty() ? row.get("url") : row.get("syncIdentity")); key.add(row.get("type")); break;
            case "Site": case "History": key.add(row.get("key")); break;
            case "Keep": case "Track": key.add(row.get("key")); key.add(row.get("type")); break;
            case "Device": key.add(row.get("uuid")); key.add(row.get("name")); break;
            case "Live": key.add(row.get("name")); break;
            case "pref": key.add(row.get("name")); break;
            case "relay": key.add(row.get("serverOrigin")); break;
            default: throw new IllegalArgumentException("Unknown item kind");
        }
        String prefix = kind.equals("pref") || kind.equals("relay") ? kind + "/" : "db/" + kind.toLowerCase(Locale.ROOT) + "/";
        if (kind.equals("pref") && text(row, "name").startsWith("cache_")) prefix = "pref/cache/";
        if (kind.equals("pref") && text(row, "name").equals("git_cloud_accounts")) prefix = "pref/accounts/";
        return prefix + digest(key.toString());
    }
    static JsonObject typed(String name, Object value) {
        JsonObject row = new JsonObject(); row.addProperty("name", name);
        String type;
        if (value instanceof String) type = "string";
        else if (value instanceof Boolean) type = "boolean";
        else if (value instanceof Integer) type = "int";
        else if (value instanceof Long) type = "long";
        else if (value instanceof Float && !Float.isNaN((Float) value) && !Float.isInfinite((Float) value)) type = "float";
        else if (value instanceof Set) {
            type = "stringSet"; TreeSet<String> sorted = new TreeSet<>();
            for (Object item : (Set<?>) value) { if (!(item instanceof String)) throw new IllegalArgumentException("Invalid preference set"); sorted.add((String)item); }
            value = sorted;
        } else throw new IllegalArgumentException("Unsupported preference type");
        row.addProperty("type", type); row.add("value", GSON.toJsonTree(value)); return row;
    }
    static Object untyped(JsonObject row) {
        JsonElement value = row.get("value");
        switch (text(row, "type")) {
            case "string": if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) break; return value.getAsString();
            case "boolean": if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) break; return value.getAsBoolean();
            case "int": return new java.math.BigDecimal(value.getAsString()).intValueExact();
            case "long": return new java.math.BigDecimal(value.getAsString()).longValueExact();
            case "float": float f = value.getAsFloat(); if (Float.isNaN(f) || Float.isInfinite(f)) break; return f;
            case "stringSet": Set<String> set = new LinkedHashSet<>(); for (JsonElement e : value.getAsJsonArray()) { if (!e.isJsonPrimitive() || !e.getAsJsonPrimitive().isString()) throw new IllegalArgumentException("Invalid set"); set.add(e.getAsString()); } return set;
        }
        throw new IllegalArgumentException("Invalid preference payload");
    }
    static JsonObject envelope(String kind, JsonObject row, JsonObject source, boolean suffix) {
        JsonObject result = new JsonObject(); result.addProperty("kind", kind); result.add("row", row);
        if (source != null) result.add("source", source);
        if (suffix) result.addProperty("cidSuffix", true);
        return result;
    }
    static byte[] bytes(JsonObject object) { return GSON.toJson(object).getBytes(StandardCharsets.UTF_8); }
}
