package com.fongmi.android.tv.player.subtitle;

import androidx.annotation.Nullable;

import com.fongmi.android.tv.setting.SubtitleTranslationSetting.Config;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Translates ASS/SSA [Events] Dialogue text while strictly preserving headers, styles, tags, escapes, and vector drawings. */
public final class AssSubtitleTranslation {

    private static final int DEFAULT_TEXT_COLUMN = 9;
    private static final int MAX_LINES = 100_000;
    private static final int MAX_DIALOGUES = 20_000;

    private AssSubtitleTranslation() {}

    @FunctionalInterface
    public interface BatchTranslator {
        List<String> translate(List<String> texts, TranslationCancellation cancellation) throws IOException;
    }

    public static String decode(byte[] bytes) throws IOException {
        if (bytes == null || bytes.length == 0) throw new IOException("Empty ASS subtitle");
        Charset charset;
        int offset = 0;
        if (bytes.length >= 2 && bytes[0] == (byte) 0xfe && bytes[1] == (byte) 0xff) {
            charset = StandardCharsets.UTF_16BE;
            offset = 2;
        } else if (bytes.length >= 2 && bytes[0] == (byte) 0xff && bytes[1] == (byte) 0xfe) {
            charset = StandardCharsets.UTF_16LE;
            offset = 2;
        } else if (bytes.length >= 3 && bytes[0] == (byte) 0xef && bytes[1] == (byte) 0xbb && bytes[2] == (byte) 0xbf) {
            charset = StandardCharsets.UTF_8;
            offset = 3;
        } else {
            charset = StandardCharsets.UTF_8;
        }
        try {
            String text = charset.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes, offset, bytes.length - offset))
                    .toString();
            if (text.indexOf(0) >= 0 || text.trim().isEmpty()) throw new IOException("Invalid ASS subtitle");
            return text;
        } catch (CharacterCodingException e) {
            throw new IOException("Cannot decode ASS subtitle", e);
        }
    }

    public static List<String> extractTranslatableText(byte[] bytes) throws IOException {
        ParsedScript parsed = parse(decode(bytes));
        List<String> out = new ArrayList<>();
        for (ParsedLine line : parsed.lines) {
            if (line.segments == null) continue;
            for (Segment segment : line.segments) {
                if (segment.translatable) out.add(segment.core);
            }
        }
        return out;
    }

    public static byte[] translate(byte[] bytes, @Nullable Config config, String language,
            SubtitleTranslationProvider provider, TranslationCancellation cancellation,
            @Nullable Consumer<SubtitleTranslation.Progress> onProgress) throws IOException {
        cancellation.check();
        ParsedScript parsed = parse(decode(bytes));
        LinkedHashMap<String, Integer> occurrences = new LinkedHashMap<>();
        int total = 0;
        for (ParsedLine line : parsed.lines) {
            if (line.segments == null) continue;
            for (Segment segment : line.segments) {
                if (!segment.translatable) continue;
                occurrences.merge(segment.core, 1, Integer::sum);
                total++;
            }
        }
        if (parsed.dialogueCount == 0) throw new IOException("No ASS dialogue events found");
        if (total == 0) {
            if (onProgress != null) onProgress.accept(new SubtitleTranslation.Progress(0, 0));
            return parsed.original.getBytes(StandardCharsets.UTF_8);
        }
        List<String> unique = new ArrayList<>(occurrences.keySet());
        Map<String, String> translatedMap = new LinkedHashMap<>();
        int completed = 0;
        if (onProgress != null) onProgress.accept(new SubtitleTranslation.Progress(0, total));
        int index = 0;
        while (index < unique.size()) {
            cancellation.check();
            int batchSize = Math.max(1, provider.batchSize(config));
            int end = Math.min(unique.size(), index + batchSize);
            List<String> batch = unique.subList(index, end);
            List<String> values = provider.translate(config, batch, language, cancellation);
            cancellation.check();
            if (values == null || values.size() != batch.size()) throw NumberedSubtitleTranslations.invalid();
            for (int i = 0; i < batch.size(); i++) {
                String value = values.get(i);
                if (value == null || value.trim().isEmpty()) throw NumberedSubtitleTranslations.invalid();
                String key = batch.get(i);
                translatedMap.put(key, sanitizeAssText(value));
                completed += occurrences.getOrDefault(key, 1);
            }
            index = end;
            if (onProgress != null) onProgress.accept(new SubtitleTranslation.Progress(completed, total));
        }
        return rebuild(parsed, translatedMap).getBytes(StandardCharsets.UTF_8);
    }

    public static byte[] translate(byte[] bytes, BatchTranslator translator, @Nullable Config config,
            String language, TranslationCancellation cancellation) throws IOException {
        return translate(bytes, config, language, new SubtitleTranslationProvider() {
            @Override public int batchSize(Config ignored) { return 16; }
            @Override public List<String> translate(Config ignored, List<String> texts, String lang, TranslationCancellation cancel) throws IOException {
                return translator.translate(texts, cancel);
            }
        }, cancellation, null);
    }

    private static String rebuild(ParsedScript parsed, Map<String, String> translatedMap) {
        StringBuilder out = new StringBuilder(parsed.original.length());
        for (ParsedLine line : parsed.lines) {
            if (line.segments == null) {
                out.append(line.raw);
            } else {
                out.append(line.prefix);
                for (Segment segment : line.segments) {
                    if (segment.translatable) {
                        String replacement = translatedMap.get(segment.core);
                        out.append(segment.leading).append(replacement == null ? segment.core : replacement).append(segment.trailing);
                    } else {
                        out.append(segment.raw);
                    }
                }
                out.append(line.suffix);
            }
            out.append(line.lineEnding);
        }
        return out.toString();
    }

    private static ParsedScript parse(String text) throws IOException {
        List<ParsedLine> lines = new ArrayList<>();
        boolean inEvents = false;
        int textColumn = DEFAULT_TEXT_COLUMN;
        int trailingColumns = 0;
        int dialogueCount = 0;
        int pos = 0;
        int length = text.length();
        while (pos < length) {
            if (lines.size() >= MAX_LINES) throw new IOException("ASS subtitle exceeds maximum line count");
            int lineStart = pos;
            while (pos < length && text.charAt(pos) != '\n' && text.charAt(pos) != '\r') pos++;
            String line = text.substring(lineStart, pos);
            String ending;
            if (pos < length && text.charAt(pos) == '\r' && pos + 1 < length && text.charAt(pos + 1) == '\n') {
                ending = "\r\n";
                pos += 2;
            } else if (pos < length) {
                ending = String.valueOf(text.charAt(pos));
                pos++;
            } else {
                ending = "";
            }

            String trimmed = line.trim();
            if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
                inEvents = "[events]".equalsIgnoreCase(trimmed);
                if (inEvents) {
                    textColumn = DEFAULT_TEXT_COLUMN;
                    trailingColumns = 0;
                }
                lines.add(ParsedLine.verbatim(line, ending));
                continue;
            }
            if (inEvents && startsWithIgnoreCase(line, "Format:")) {
                String[] fields = line.substring("Format:".length()).split(",", -1);
                textColumn = parseTextColumn(fields);
                trailingColumns = fields.length - textColumn - 1;
                lines.add(ParsedLine.verbatim(line, ending));
                continue;
            }
            if (inEvents && startsWithIgnoreCase(line, "Dialogue:")) {
                int colonEnd = "Dialogue:".length();
                int textStart = findColumnStart(line, colonEnd, textColumn);
                int textEnd = line.length();
                for (int i = 0; i < trailingColumns && textEnd > textStart; i++) {
                    textEnd = line.lastIndexOf(',', textEnd - 1);
                }
                if (textStart >= 0 && textEnd >= textStart) {
                    if (++dialogueCount > MAX_DIALOGUES) throw new IOException("ASS subtitle exceeds maximum dialogue count");
                    String prefix = line.substring(0, textStart);
                    String dialogueText = line.substring(textStart, textEnd);
                    List<Segment> segments = tokenizeDialogue(dialogueText);
                    lines.add(new ParsedLine(line, ending, prefix, line.substring(textEnd), segments));
                    continue;
                }
            }
            lines.add(ParsedLine.verbatim(line, ending));
        }
        return new ParsedScript(text, lines, dialogueCount);
    }

    private static int parseTextColumn(String[] cols) throws IOException {
        for (int i = 0; i < cols.length; i++) {
            if ("text".equalsIgnoreCase(cols[i].trim())) return i;
        }
        throw new IOException("ASS event format lacks a Text column");
    }

    private static int findColumnStart(String line, int start, int columnIndex) {
        if (columnIndex == 0) return start;
        int commas = 0;
        for (int i = start; i < line.length(); i++) {
            if (line.charAt(i) == ',') {
                commas++;
                if (commas == columnIndex) return i + 1;
            }
        }
        return -1;
    }

    static List<Segment> tokenizeDialogue(String text) {
        List<Segment> segments = new ArrayList<>();
        int drawingScale = 0;
        int i = 0;
        int n = text.length();
        StringBuilder plain = new StringBuilder();
        while (i < n) {
            char c = text.charAt(i);
            if (c == '{') {
                int close = text.indexOf('}', i + 1);
                if (close > i) {
                    flushPlain(segments, plain, drawingScale > 0);
                    String tagBlock = text.substring(i, close + 1);
                    drawingScale = updateDrawingScale(tagBlock, drawingScale);
                    segments.add(Segment.preserved(tagBlock));
                    i = close + 1;
                    continue;
                }
            }
            if (drawingScale == 0 && c == '\\' && i + 1 < n) {
                char next = text.charAt(i + 1);
                if (next == 'N' || next == 'n' || next == 'h') {
                    flushPlain(segments, plain, false);
                    segments.add(Segment.preserved(text.substring(i, i + 2)));
                    i += 2;
                    continue;
                }
            }
            plain.append(c);
            i++;
        }
        flushPlain(segments, plain, drawingScale > 0);
        return segments;
    }

    private static void flushPlain(List<Segment> segments, StringBuilder plain, boolean drawing) {
        if (plain.length() == 0) return;
        String raw = plain.toString();
        plain.setLength(0);
        if (drawing) {
            segments.add(Segment.preserved(raw));
            return;
        }
        int start = 0;
        int end = raw.length();
        while (start < end && Character.isWhitespace(raw.charAt(start))) start++;
        while (end > start && Character.isWhitespace(raw.charAt(end - 1))) end--;
        String core = raw.substring(start, end);
        if (!hasTranslatableContent(core)) {
            segments.add(Segment.preserved(raw));
            return;
        }
        segments.add(new Segment(raw, true, raw.substring(0, start), core, raw.substring(end)));
    }

    private static boolean hasTranslatableContent(String core) {
        if (core.isEmpty()) return false;
        for (int i = 0; i < core.length(); i++) {
            if (Character.isLetterOrDigit(core.charAt(i))) return true;
        }
        return false;
    }

    static int updateDrawingScale(String tagBlock, int currentScale) {
        int scale = currentScale;
        int len = tagBlock.length();
        for (int i = 1; i < len - 1; i++) {
            if (tagBlock.charAt(i) != '\\') continue;
            if (i + 1 >= len - 1 || tagBlock.charAt(i + 1) != 'p') continue;
            int j = i + 2;
            if (j < len - 1 && Character.isLetter(tagBlock.charAt(j))) continue;
            int digitsStart = j;
            while (j < len - 1 && Character.isDigit(tagBlock.charAt(j))) j++;
            if (j == digitsStart) {
                scale = 0;
            } else {
                try {
                    scale = Integer.parseInt(tagBlock.substring(digitsStart, j));
                } catch (NumberFormatException ignored) {
                    scale = 1;
                }
            }
            i = j - 1;
        }
        return scale;
    }

    private static String sanitizeAssText(String text) {
        String sanitized = text.replace("\r\n", "\\N").replace("\r", "\\N").replace("\n", "\\N");
        return sanitized.replace('{', '(').replace('}', ')');
    }

    private static boolean startsWithIgnoreCase(String value, String prefix) {
        return value.length() >= prefix.length() && value.regionMatches(true, 0, prefix, 0, prefix.length());
    }

    private record ParsedScript(String original, List<ParsedLine> lines, int dialogueCount) {}

    private record ParsedLine(String raw, String lineEnding, @Nullable String prefix, @Nullable String suffix,
            @Nullable List<Segment> segments) {
        static ParsedLine verbatim(String raw, String ending) {
            return new ParsedLine(raw, ending, null, null, null);
        }
    }

    record Segment(String raw, boolean translatable, String leading, String core, String trailing) {
        static Segment preserved(String raw) {
            return new Segment(raw, false, "", "", "");
        }
    }
}
