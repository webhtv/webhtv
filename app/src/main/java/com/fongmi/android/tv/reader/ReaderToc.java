package com.fongmi.android.tv.reader;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 纯文本目录识别。
 *
 * <p>不靠单条“万能正则”：先按常见章节标题形态匹配，再用一组硬约束压掉正文误判——
 * 行短、不以句末标点收尾、与相邻标题之间有足够正文、目录页那种连续密集标题整段丢弃。
 * 识别不出或识别结果不像目录时，退回“整篇一章”，保证正文不丢。
 */
public final class ReaderToc {

    /** 标题行最大长度；超过这个长度基本是正文。 */
    private static final int MAX_TITLE_LEN = 40;
    /** 两章之间至少要有这么多字符，压掉目录页/正文里的重复提及。 */
    private static final int MIN_CHAPTER_GAP = 60;

    private static final Pattern HEADING = Pattern.compile(
            "^[\\s\\u3000]*(?:"
                    + "第[0-9０-９零〇一二两三四五六七八九十百千万亿]+[章节回卷集部篇幕]"
                    + "|(?:序章|序言|楔子|引子|前言|后记|尾声|番外(?:篇)?)"
                    + "|(?:chapter|chap\\.?)\\s*[0-9]+"
                    // 章标记后必须跟分隔符（空格/冒号/顿号等）或直接结束；
                    // “第一章的写法很常见”这种正文行因此不会被当成标题。
                    + ")(?:[\\s\\u3000:：、.．\\-—（(《]+[^\\n]{1,30})?$",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern END_PUNCT = Pattern.compile("[。！？，、；：,.!?;:]$");

    private ReaderToc() {
    }

    public static List<ReaderChapter> parse(String raw) {
        String text = normalize(raw);
        List<ReaderChapter> single = new ArrayList<>();
        if (text.isEmpty()) {
            single.add(new ReaderChapter("", 0, 0));
            return single;
        }

        List<Line> lines = lines(text);
        List<Line> candidates = new ArrayList<>();
        for (Line line : lines) {
            String title = text.substring(line.start, line.end).trim();
            if (!looksLikeHeading(title)) continue;
            candidates.add(new Line(line.start, line.end, title));
        }

        // 目录页里的标题行后面紧跟着下一条标题，几乎没有正文。
        // 以“标题到下一个标题之间的正文长度”判定：太短的是目录行，不是真章节。
        if (candidates.size() > 1) {
            List<Line> kept = new ArrayList<>();
            for (int i = 0; i < candidates.size(); i++) {
                int bodyEnd = i + 1 < candidates.size() ? candidates.get(i + 1).start : text.length();
                if (bodyEnd - candidates.get(i).end >= MIN_CHAPTER_GAP) kept.add(candidates.get(i));
            }
            candidates = kept;
        }

        if (candidates.size() < 2) {
            single.add(new ReaderChapter("", 0, text.length()));
            return single;
        }

        List<ReaderChapter> out = new ArrayList<>();
        int firstStart = candidates.get(0).start;
        if (!text.substring(0, firstStart).trim().isEmpty()) {
            out.add(new ReaderChapter("前言", 0, firstStart));
        }
        for (int i = 0; i < candidates.size(); i++) {
            Line current = candidates.get(i);
            int end = i + 1 < candidates.size() ? candidates.get(i + 1).start : text.length();
            // 正文从标题行结束处开始，标题只留在目录里，不在正文重复显示。
            int contentStart = Math.min(end, current.end);
            if (contentStart < end) out.add(new ReaderChapter(current.title, contentStart, end));
        }
        if (out.isEmpty()) single.add(new ReaderChapter("", 0, text.length()));
        return out;
    }

    public static String normalize(String raw) {
        if (raw == null) return "";
        return raw.replace("\r\n", "\n").replace('\r', '\n');
    }

    static boolean looksLikeHeading(String title) {
        if (title == null || title.isEmpty() || title.length() > MAX_TITLE_LEN) return false;
        if (END_PUNCT.matcher(title).find()) return false;
        if (!HEADING.matcher(title).matches()) return false;
        // 标题里出现多个句末标点，几乎一定是被抓进来的正文行。
        int stops = 0;
        for (int i = 0; i < title.length(); i++) {
            char c = title.charAt(i);
            if (c == '。' || c == '！' || c == '？' || c == '.' || c == '!' || c == '?') stops++;
        }
        return stops <= 1;
    }

    private static List<Line> lines(String text) {
        List<Line> out = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                out.add(new Line(start, i, ""));
                start = i + 1;
            }
        }
        out.add(new Line(start, text.length(), ""));
        return out;
    }

    private record Line(int start, int end, String title) {
    }
}
