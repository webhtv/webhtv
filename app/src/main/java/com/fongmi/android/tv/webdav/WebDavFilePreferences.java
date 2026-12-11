package com.fongmi.android.tv.webdav;

import com.google.gson.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;

final class WebDavFilePreferences {
    private WebDavFilePreferences() {}

    static byte[] encode(Map<String, ?> values) throws IOException {
        JsonObject root = new JsonObject();
        root.addProperty("format", "typed-prefs-v1");
        JsonObject entries = new JsonObject();
        for (String key : new TreeSet<>(values.keySet())) {
            Object value = values.get(key);
            JsonObject item = new JsonObject();
            if (value instanceof String) { item.addProperty("type", "string"); item.addProperty("value", (String) value); }
            else if (value instanceof Integer) { item.addProperty("type", "int"); item.addProperty("value", value.toString()); }
            else if (value instanceof Long) { item.addProperty("type", "long"); item.addProperty("value", value.toString()); }
            else if (value instanceof Float) { item.addProperty("type", "float"); item.addProperty("value", value.toString()); }
            else if (value instanceof Boolean) { item.addProperty("type", "boolean"); item.addProperty("value", (Boolean) value); }
            else if (value instanceof Set) {
                TreeSet<String> strings = new TreeSet<>();
                for (Object entry : (Set<?>) value) { if (!(entry instanceof String)) throw new IOException("Invalid preference set"); strings.add((String) entry); }
                JsonArray array = new JsonArray();
                for (String entry : strings) array.add(entry);
                item.addProperty("type", "set"); item.add("value", array);
            } else throw new IOException("Unsupported preference type");
            entries.add(key, item);
        }
        root.add("entries", entries);
        return root.toString().getBytes(StandardCharsets.UTF_8);
    }

    static Map<String, Object> decode(byte[] bytes) throws IOException {
        if (bytes.length > 16 * 1024 * 1024) throw new IOException("Preference payload exceeds 16 MiB");
        try {
            JsonObject root = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
            if (!"typed-prefs-v1".equals(root.get("format").getAsString())) throw new IOException("Unsupported preference format");
            Map<String, Object> result = new TreeMap<>();
            for (Map.Entry<String, JsonElement> entry : root.getAsJsonObject("entries").entrySet()) {
                JsonObject item = entry.getValue().getAsJsonObject();
                JsonElement value = item.get("value");
                switch (item.get("type").getAsString()) {
                    case "string": result.put(entry.getKey(), value.getAsString()); break;
                    case "int": result.put(entry.getKey(), Integer.parseInt(value.getAsString())); break;
                    case "long": result.put(entry.getKey(), Long.parseLong(value.getAsString())); break;
                    case "float": result.put(entry.getKey(), Float.parseFloat(value.getAsString())); break;
                    case "boolean":
                        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) throw new IOException("Invalid boolean preference");
                        result.put(entry.getKey(), value.getAsBoolean()); break;
                    case "set":
                        Set<String> set = new LinkedHashSet<>();
                        for (JsonElement member : value.getAsJsonArray()) {
                            if (!member.isJsonPrimitive() || !member.getAsJsonPrimitive().isString()) throw new IOException("Invalid preference set");
                            set.add(member.getAsString());
                        }
                        result.put(entry.getKey(), set); break;
                    default: throw new IOException("Unsupported preference type");
                }
            }
            return result;
        } catch (RuntimeException e) { throw new IOException("Invalid typed preference payload", e); }
    }

    static Map<String, Object> merge(Map<String, ?> current, Map<String, ?> expected, Map<String, ?> replacement) {
        if (!current.equals(expected)) return null;
        return new TreeMap<>(replacement);
    }
}
