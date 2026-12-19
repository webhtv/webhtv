package com.fongmi.android.tv.player.subtitle;

import androidx.annotation.Nullable;

import com.fongmi.android.tv.player.subtitle.SubtitleTimeline.Cue;
import com.fongmi.android.tv.setting.SubtitleTranslationSetting.Config;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/** Deduplicates subtitle cue dialogue, translates in provider batches, and emits W3C WebVTT. */
public final class TranslatedSubtitleWriter {

    private TranslatedSubtitleWriter() {}

    public record Result(String webVtt, int completed, int total) {}

    public static Result translate(List<Cue> cues, @Nullable Config config, String language,
            SubtitleTranslationProvider provider, TranslationCancellation cancellation,
            @Nullable Consumer<SubtitleTranslation.Progress> onProgress) throws IOException {
        if (cues == null || cues.isEmpty()) throw new IOException("No subtitle cues to translate");
        cancellation.check();
        List<Cue> ordered = new ArrayList<>();
        for (Cue cue : cues) {
            if (cue == null || cue.startMs() < 0 || cue.endMs() <= cue.startMs()) continue;
            if (cue.text() == null || cue.text().trim().isEmpty()) continue;
            ordered.add(cue);
        }
        if (ordered.isEmpty()) throw new IOException("No subtitle cues to translate");
        ordered.sort(Comparator.comparingLong(Cue::startMs));

        LinkedHashMap<String, Integer> occurrences = new LinkedHashMap<>();
        for (Cue cue : ordered) {
            String normalized = normalizeInput(cue.text());
            occurrences.merge(normalized, 1, Integer::sum);
        }
        List<String> uniqueTexts = new ArrayList<>(occurrences.keySet());
        Map<String, String> translatedMap = new LinkedHashMap<>();
        int total = ordered.size();
        int completed = 0;
        if (onProgress != null) onProgress.accept(new SubtitleTranslation.Progress(0, total));

        int index = 0;
        while (index < uniqueTexts.size()) {
            cancellation.check();
            int batchSize = Math.max(1, provider.batchSize(config));
            int end = Math.min(uniqueTexts.size(), index + batchSize);
            List<String> batch = uniqueTexts.subList(index, end);
            List<String> translated = provider.translate(config, batch, language, cancellation);
            cancellation.check();
            if (translated == null || translated.size() != batch.size()) {
                throw NumberedSubtitleTranslations.invalid();
            }
            for (int i = 0; i < batch.size(); i++) {
                String value = translated.get(i);
                if (value == null || value.trim().isEmpty()) throw NumberedSubtitleTranslations.invalid();
                String key = batch.get(i);
                translatedMap.put(key, value);
                completed += occurrences.getOrDefault(key, 1);
            }
            index = end;
            if (onProgress != null) onProgress.accept(new SubtitleTranslation.Progress(completed, total));
        }

        List<Cue> translatedCues = new ArrayList<>(ordered.size());
        for (Cue cue : ordered) {
            String text = translatedMap.get(normalizeInput(cue.text()));
            translatedCues.add(new Cue(cue.startMs(), cue.endMs(), text));
        }
        return new Result(writeWebVtt(translatedCues), completed, total);
    }

    public static String writeWebVtt(List<Cue> cues) {
        StringBuilder out = new StringBuilder("WEBVTT\n\n");
        for (Cue cue : cues) {
            if (cue == null || cue.startMs() < 0 || cue.endMs() <= cue.startMs()) continue;
            String text = sanitizeCueText(cue.text());
            if (text.isEmpty()) continue;
            out.append(formatTimestamp(cue.startMs()))
                    .append(" --> ")
                    .append(formatTimestamp(cue.endMs()))
                    .append('\n')
                    .append(text)
                    .append("\n\n");
        }
        return out.toString();
    }

    static String formatTimestamp(long millis) {
        long safe = Math.max(0L, millis);
        long hours = safe / 3_600_000L;
        long minutes = (safe % 3_600_000L) / 60_000L;
        long seconds = (safe % 60_000L) / 1_000L;
        long ms = safe % 1_000L;
        return String.format(Locale.US, "%02d:%02d:%02d.%03d", hours, minutes, seconds, ms);
    }

    static String sanitizeCueText(@Nullable String text) {
        if (text == null) return "";
        String normalized = text.replace("\r\n", "\n").replace('\r', '\n');
        normalized = normalized.replace("\0", "").replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        String[] lines = normalized.split("\n", -1);
        StringBuilder builder = new StringBuilder();
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) continue;
            if (builder.length() > 0) builder.append('\n');
            builder.append(line.replaceAll("[\t ]+$", ""));
        }
        return builder.toString();
    }

    private static String normalizeInput(String text) {
        return text.replace("\r\n", "\n").replace('\r', '\n').trim();
    }
}
