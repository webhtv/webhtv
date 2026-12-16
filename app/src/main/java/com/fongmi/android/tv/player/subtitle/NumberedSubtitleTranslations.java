package com.fongmi.android.tv.player.subtitle;

import com.google.gson.JsonObject;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

final class NumberedSubtitleTranslations {
    private NumberedSubtitleTranslations() {}

    static JsonObject encode(List<String> texts) {
        JsonObject numbered = new JsonObject();
        for (int i = 0; i < texts.size(); i++) numbered.addProperty(Integer.toString(i + 1), texts.get(i));
        return numbered;
    }

    static List<String> decode(String text, int expected) throws IOException {
        if (text == null || expected <= 0) throw invalid();
        text = text.trim();
        if (text.startsWith("```")) {
            int start = text.indexOf('\n');
            if (start < 0 || !text.endsWith("```") || start >= text.length() - 3) throw invalid();
            String fence = text.substring(3, start).trim();
            if (!fence.isEmpty() && !"json".equalsIgnoreCase(fence)) throw invalid();
            text = text.substring(start + 1, text.length() - 3).trim();
        }
        String[] translated = new String[expected];
        try (JsonReader reader = new JsonReader(new StringReader(text))) {
            reader.setStrictness(Strictness.STRICT);
            reader.beginObject();
            int count = 0;
            while (reader.hasNext()) {
                String name = reader.nextName();
                int id = Integer.parseInt(name);
                if (id < 1 || id > expected || !Integer.toString(id).equals(name) || translated[id - 1] != null
                        || reader.peek() != JsonToken.STRING) throw invalid();
                String value = reader.nextString();
                if (value.trim().isEmpty()) throw invalid();
                translated[id - 1] = value;
                count++;
            }
            reader.endObject();
            if (count != expected || reader.peek() != JsonToken.END_DOCUMENT) throw invalid();
        } catch (IOException | IllegalStateException | NumberFormatException ignored) {
            throw invalid();
        }
        return Collections.unmodifiableList(new ArrayList<>(Arrays.asList(translated)));
    }

    static IOException invalid() {
        return new IOException("Invalid subtitle translation response");
    }
}
