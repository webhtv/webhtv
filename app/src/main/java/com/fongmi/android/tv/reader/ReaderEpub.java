package com.fongmi.android.tv.reader;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** EPUB 目录解析：按 OPF spine 一章一个 XHTML，正文仍交给 reader.html 的 HTML 净化渲染。 */
public final class ReaderEpub {

    private static final int MAX_ENTRY_BYTES = 8 * 1024 * 1024;
    private static final Pattern ITEM = Pattern.compile("<item\\b[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern ID = Pattern.compile("\\bid\\s*=\\s*[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE);
    private static final Pattern HREF = Pattern.compile("\\bhref\\s*=\\s*[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE);
    private static final Pattern ITEMREF = Pattern.compile("<itemref\\b[^>]*\\bidref\\s*=\\s*[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE);
    private static final Pattern BODY = Pattern.compile("<body\\b[^>]*>(.*?)</body>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern HEADING_TAG = Pattern.compile("<(?:h1|h2|h3)[^>]*>(.*?)</(?:h1|h2|h3)>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern TITLE_TAG = Pattern.compile("<title[^>]*>(.*?)</title>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern TAGS = Pattern.compile("<[^>]+>");
    private static final Pattern IMG = Pattern.compile("<img\\b[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern DC_TITLE = Pattern.compile("<dc:title[^>]*>(.*?)</dc:title>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    private ReaderEpub() {
    }

    public static ReaderBook parse(File file) throws Exception {
        ReaderBook book = new ReaderBook();
        book.id = LocalBookImporter.sha1(file.getAbsolutePath() + "|epub");
        book.type = ReaderBook.TYPE_LOCAL;
        book.path = file.getAbsolutePath();
        book.format = "epub";
        book.size = file.length();
        book.updatedAt = System.currentTimeMillis();
        book.title = stripExt(file.getName());
        book.epubEntries = new ArrayList<>();
        book.chapters = new ArrayList<>();
        try (ZipFile zip = new ZipFile(file, StandardCharsets.UTF_8)) {
            String opfPath = findOpf(zip);
            if (opfPath == null) throw new IllegalStateException("找不到 OPF");
            String opfDir = opfPath.contains("/") ? opfPath.substring(0, opfPath.lastIndexOf('/') + 1) : "";
            String opf = read(zip, opfPath);
            if (opf == null) throw new IllegalStateException("无法读取 OPF");
            Matcher title = DC_TITLE.matcher(opf);
            if (title.find()) {
                String name = stripTags(title.group(1)).trim();
                if (!name.isEmpty()) book.title = name;
            }
            List<String> spine = spine(opf, opfDir);
            for (int i = 0; i < spine.size() && i < 5000; i++) {
                String path = spine.get(i);
                String html = read(zip, path);
                if (html == null) continue;
                String chapterTitle = chapterTitle(html, path, i);
                book.epubEntries.add(path);
                book.chapters.add(new ReaderChapter(chapterTitle, i, i));
            }
        }
        if (book.chapters.isEmpty()) throw new IllegalStateException("EPUB 没有可读章节");
        return book;
    }

    public static String chapter(ReaderBook book, int index) throws Exception {
        if (book == null || book.epubEntries == null || index < 0 || index >= book.epubEntries.size()) return "";
        try (ZipFile zip = new ZipFile(new File(book.path), StandardCharsets.UTF_8)) {
            String html = read(zip, book.epubEntries.get(index));
            if (html == null) return "";
            String body = extractBody(html);
            if (body == null || body.trim().isEmpty()) body = html;
            // 章节标题由阅读器顶部单独显示，正文里再留一遍会重复。
            String withoutHeading = HEADING_TAG.matcher(body).replaceFirst("");
            if (!withoutHeading.trim().isEmpty()) body = withoutHeading;
            // 相对路径图片在阅读器内没有可解析的基址，去掉 img 避免显示破图。
            return IMG.matcher(body).replaceAll(" ");
        }
    }

    private static String findOpf(ZipFile zip) {
        String container = read(zip, "META-INF/container.xml");
        if (container == null) return null;
        Matcher m = Pattern.compile("full-path\\s*=\\s*[\"']([^\"']+)[\"']").matcher(container);
        return m.find() ? m.group(1) : null;
    }

    private static List<String> spine(String opf, String opfDir) {
        java.util.Map<String, String> manifest = new java.util.HashMap<>();
        Matcher item = ITEM.matcher(opf);
        while (item.find()) {
            String tag = item.group();
            String id = match(ID, tag);
            String href = match(HREF, tag);
            if (id != null && href != null) manifest.put(id, resolve(opfDir, href));
        }
        List<String> out = new ArrayList<>();
        Matcher ref = ITEMREF.matcher(opf);
        while (ref.find()) {
            String path = manifest.get(ref.group(1));
            if (path != null) out.add(path);
        }
        if (out.isEmpty()) for (String path : manifest.values()) if (path.toLowerCase().endsWith(".xhtml") || path.toLowerCase().endsWith(".html")) out.add(path);
        return out;
    }

    private static String resolve(String dir, String href) {
        String value = href;
        int hash = value.indexOf('#');
        if (hash >= 0) value = value.substring(0, hash);
        try {
            value = java.net.URLDecoder.decode(value, "UTF-8");
        } catch (Exception ignore) {
        }
        if (value.startsWith("/")) return value.substring(1);
        return dir + value;
    }

    private static String chapterTitle(String html, String path, int index) {
        String body = extractBody(html);
        Matcher m = HEADING_TAG.matcher(body == null ? html : body);
        if (m.find()) {
            String title = stripTags(m.group(1)).trim();
            if (!title.isEmpty()) return title;
        }
        Matcher t = TITLE_TAG.matcher(html);
        if (t.find()) {
            String title = stripTags(t.group(1)).trim();
            if (!title.isEmpty()) return title;
        }
        String name = path.contains("/") ? path.substring(path.lastIndexOf('/') + 1) : path;
        name = stripExt(name);
        return name.isEmpty() ? "第" + (index + 1) + "章" : name;
    }

    private static String extractBody(String html) {
        Matcher m = BODY.matcher(html);
        return m.find() ? m.group(1) : null;
    }

    private static String stripTags(String value) {
        return TAGS.matcher(value == null ? "" : value).replaceAll("").replace("&nbsp;", " ").trim();
    }

    private static String stripExt(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    private static String read(ZipFile zip, String path) {
        try {
            ZipEntry entry = zip.getEntry(path);
            if (entry == null) return null;
            try (InputStream in = zip.getInputStream(entry)) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int total = 0;
                int len;
                while ((len = in.read(buffer)) > 0) {
                    total += len;
                    if (total > MAX_ENTRY_BYTES) return null;
                    out.write(buffer, 0, len);
                }
                return ReaderText.decode(out.toByteArray());
            }
        } catch (Exception ignore) {
            return null;
        }
    }

    private static String match(Pattern pattern, String value) {
        Matcher m = pattern.matcher(value);
        return m.find() ? m.group(1) : null;
    }
}
