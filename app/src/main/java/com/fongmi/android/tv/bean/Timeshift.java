package com.fongmi.android.tv.bean;

import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonDeserializer;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.annotations.JsonAdapter;
import com.google.gson.annotations.SerializedName;

import java.lang.reflect.Type;
import java.net.URI;
import java.util.regex.Pattern;

@JsonAdapter(Timeshift.Adapter.class)
public class Timeshift {
    private static final Pattern TIME = Pattern.compile("[{]time[}]|%7btime%7d", Pattern.CASE_INSENSITIVE);

    @SerializedName("url")
    private String url;
    @SerializedName("start")
    private long start;
    @SerializedName("window")
    private long window;

    public boolean isValid(long nowMs) {
        if (start <= 0 || start >= nowMs || window <= 0 || url == null || !TIME.matcher(url).find()) return false;
        try {
            URI resolver = URI.create(getUrl(0));
            return ("http".equalsIgnoreCase(resolver.getScheme()) || "https".equalsIgnoreCase(resolver.getScheme()))
                    && resolver.getHost() != null && (resolver.getPort() == -1
                    || resolver.getPort() > 0 && resolver.getPort() <= 65535);
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    public long getStart(long nowMs) {
        return Math.max(start, nowMs - window);
    }

    public String getUrl(long epochMs) {
        return url == null ? "" : TIME.matcher(url).replaceAll(String.valueOf(epochMs));
    }

    public static class Adapter implements JsonDeserializer<Timeshift> {
        @Override
        public Timeshift deserialize(JsonElement json, Type type, JsonDeserializationContext context) {
            Timeshift item = new Timeshift();
            if (!json.isJsonObject()) return item;
            JsonObject object = json.getAsJsonObject();
            JsonElement url = object.get("url");
            item.url = url != null && url.isJsonPrimitive() && url.getAsJsonPrimitive().isString() ? url.getAsString() : null;
            item.start = milliseconds(object.get("start"));
            item.window = milliseconds(object.get("window"));
            return item;
        }

        private long milliseconds(JsonElement value) {
            if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) return 0;
            try {
                return value.getAsBigDecimal().longValueExact();
            } catch (ArithmeticException | NumberFormatException invalid) {
                return 0;
            }
        }
    }
}
