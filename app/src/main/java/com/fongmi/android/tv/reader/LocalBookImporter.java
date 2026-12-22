package com.fongmi.android.tv.reader;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 把本地 TXT / 内含多个 TXT 的 ZIP 导入书架。
 *
 * <p>ZIP 的结构按目录分两种语义：
 * <ul>
 *   <li>根目录下的每个文本文件 = 一本书（合集包的常见形态）；</li>
 *   <li>子文件夹里的多个文本文件 = 一本书的多个章节（文件夹名当书名，每个文件一章），
 *       不再把每一章都算成一本书 —— 那会把一部小说炸成几百上千本。</li>
 * </ul>
 *
 * <p>子文件夹书不复制正文、也不合并落盘：章节正文留在压缩包里，每章按条目名单独读取
 * （{@link ReaderBook#FORMAT_ZIPDIR}），导入时只扫目录并读每本第一章的开头用来识别作者。
 */
public final class LocalBookImporter {

    private static final int MAX_TEXT_BYTES = 20 * 1024 * 1024;
    /**
     * 条目大到这个量级，才可能是「一个文件就是整本小说」，值得读出来解析它自己的目录。
     * 普通分章文件只有几 KB，直接一章，导入不必把整包读一遍。
     */
    private static final long TOC_MIN_BYTES = 64 * 1024;
    /** 超过这个体积的单个条目不再解析（几乎不可能是正常小说文本），仍按一条一章处理。 */
    private static final long TOC_MAX_BYTES = 4L * 1024 * 1024;
    /** 一本书导入时最多读这么多字节用于识别目录，避免超大目录书把导入拖住。 */
    private static final long TOC_TOTAL_BUDGET = 40L * 1024 * 1024;
    private static final Pattern LEADING_NUMBER = Pattern.compile("^\\s*\\d+\\s*[、.．_\\-]\\s*");
    private static final Pattern BOOK_NAME = Pattern.compile("《([^》]{1,50})》");
    private static final Pattern AUTHOR = Pattern.compile("作\\s*者\\s*[:：]\\s*([^\\n\\r]{1,30})");
    private static final Pattern TEXT_ENTRY = Pattern.compile("(?i).+\\.(txt|html?)$");

    private LocalBookImporter() {
    }

    public record Result(List<ReaderBook> books, List<String> errors) {
    }

    public interface Progress {
        void onProgress(int percent, String message);
    }

    private interface BytesProgress {
        void onBytes(long read, long total);
    }

    public static Result importFile(String path) {
        return importFile(path, null);
    }

    public static Result importFile(String path, Progress progress) {
        List<ReaderBook> books = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        File file = new File(path == null ? "" : path);
        if (!file.isFile()) {
            errors.add("文件不存在：" + path);
            return new Result(books, errors);
        }
        String name = file.getName();
        String lower = name.toLowerCase(Locale.ROOT);
        try {
            if (lower.endsWith(".txt") || lower.endsWith(".html") || lower.endsWith(".htm")) {
                report(progress, 2, "正在读取 " + name);
                byte[] bytes = readFile(file, MAX_TEXT_BYTES, (read, total) ->
                        report(progress, 2 + (int) Math.min(58, read * 58 / Math.max(1, total)), "正在读取 " + name));
                if (bytes == null) {
                    errors.add(name + "：文件超过 20MB 或读取失败");
                } else {
                    report(progress, 62, "正在识别目录");
                    books.add(build(file.getAbsolutePath(), "", file.length(), stripExt(name), ReaderText.decode(bytes)));
                }
            } else if (lower.endsWith(".zip")) {
                importZip(file, books, errors, progress);
            } else if (lower.endsWith(".epub")) {
                report(progress, 10, "正在解析 EPUB");
                books.add(ReaderEpub.parse(file));
            } else {
                errors.add(name + "：暂只支持 TXT、内含 TXT 的 ZIP 或 EPUB");
            }
        } catch (Exception e) {
            errors.add(name + "：" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
        if (!books.isEmpty()) {
            report(progress, 92, "正在保存书架");
            ReaderBookStore store = ReaderBookStore.get();
            for (ReaderBook book : books) {
                ReaderBook old = store.find(book.id);
                if (old != null) {
                    book.lastChapter = old.lastChapter;
                    book.lastAnchor = old.lastAnchor;
                    book.lastTotal = old.lastTotal;
                }
            }
            store.upsertAll(books);
        }
        report(progress, 100, "导入完成");
        return new Result(books, errors);
    }

    /** 压缩包里的一个可选节点：一个文本文件，或一个目录（目录就是「文件夹小说」）。 */
    public static final class PackNode {
        /** 目录以 / 结尾；文件是完整条目名。 */
        public String path = "";
        public String name = "";
        public boolean dir;
        public int depth;
        /** 目录里直接包含的文本文件数；文件恒为 1。 */
        public int chapters;
        public long size;
    }

    /**
     * 只读中央目录，列出压缩包里可导入的节点（目录 + 文本文件），不做任何解压。
     *
     * <p>上千条目的包也只花一次索引扫描的时间，导入前就能像文件管理器一样挑。
     */
    public static List<PackNode> scan(String zipPath) throws Exception {
        File file = new File(zipPath == null ? "" : zipPath);
        if (!file.isFile()) throw new IllegalStateException("压缩包不存在：" + zipPath);
        java.util.Map<String, PackNode> dirs = new java.util.LinkedHashMap<>();
        java.util.Map<String, PackNode> files = new java.util.LinkedHashMap<>();
        try (ZipFile zip = openZip(file)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (name == null || entry.isDirectory()) continue;
                ensureDirs(dirs, name);
                if (!TEXT_ENTRY.matcher(name).matches()) continue;
                PackNode node = new PackNode();
                node.path = name;
                node.name = new File(name).getName();
                node.dir = false;
                node.chapters = 1;
                node.size = entry.getSize() > 0 ? entry.getSize() : 0;
                files.put(name, node);
            }
        }
        for (PackNode dir : dirs.values()) {
            int chapters = 0;
            for (PackNode child : files.values()) if (pathParent(child.path).equals(dir.path)) chapters++;
            dir.chapters = chapters;
        }
        // 目录子项计数为 0 的（纯中间层级或没有 txt）仍然要显示，让人能往里翻。
        return orderTree(dirs, files);
    }

    private static void ensureDirs(java.util.Map<String, PackNode> dirs, String entryName) {
        String parent = pathParent(entryName);
        while (!parent.isEmpty() && !dirs.containsKey(parent)) {
            PackNode dir = new PackNode();
            dir.path = parent;
            dir.name = new File(parent.substring(0, parent.length() - 1)).getName();
            dir.dir = true;
            dir.depth = depthOf(parent);
            dirs.put(parent, dir);
            parent = pathParent(parent.substring(0, parent.length() - 1));
        }
    }

    /** 父目录路径（以 / 结尾，根为空串）。 */
    private static String pathParent(String path) {
        if (path == null || path.isEmpty()) return "";
        String trimmed = path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
        int slash = trimmed.lastIndexOf('/');
        return slash < 0 ? "" : trimmed.substring(0, slash + 1);
    }

    private static int depthOf(String dirPath) {
        if (dirPath == null || dirPath.isEmpty()) return 0;
        int depth = 0;
        for (int i = 0; i < dirPath.length(); i++) if (dirPath.charAt(i) == '/') depth++;
        return depth;
    }

    /** 按「目录在前、同级按自然序」排成扁平列表，深度用于缩进显示。 */
    private static List<PackNode> orderTree(java.util.Map<String, PackNode> dirs, java.util.Map<String, PackNode> files) {
        List<PackNode> out = new ArrayList<>();
        java.util.Map<String, List<PackNode>> children = new java.util.LinkedHashMap<>();
        for (PackNode dir : dirs.values()) {
            dir.depth = depthOf(dir.path);
            children.computeIfAbsent(pathParent(dir.path.substring(0, dir.path.length() - 1)), key -> new ArrayList<>()).add(dir);
        }
        for (PackNode entry : files.values()) children.computeIfAbsent(pathParent(entry.path), key -> new ArrayList<>()).add(entry);
        for (List<PackNode> list : children.values()) {
            list.sort((a, b) -> {
                if (a.dir != b.dir) return a.dir ? -1 : 1;
                return compareNatural(a.name, b.name);
            });
        }
        walk("", children, out, 0);
        return out;
    }

    private static void walk(String parent, java.util.Map<String, List<PackNode>> children, List<PackNode> out, int depth) {
        List<PackNode> list = children.get(parent);
        if (list == null) return;
        for (PackNode node : list) {
            node.depth = depth;
            out.add(node);
            if (node.dir) walk(node.path, children, out, depth + 1);
        }
    }

    /** 全选：目录和文件都要，用于「老行为」等价导入。 */
    public static List<String> allPaths(List<PackNode> nodes) {
        List<String> paths = new ArrayList<>();
        for (PackNode node : nodes) paths.add(node.path);
        return paths;
    }

    /** 只导入选中的节点：目录 = 一本（直接子文件是章节），文件 = 一本。 */
    public static Result importSelection(String zipPath, List<String> selected, Progress progress) {
        List<ReaderBook> books = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        if (selected == null || selected.isEmpty()) {
            errors.add("没有选任何内容");
            return new Result(books, errors);
        }
        try {
            File file = new File(zipPath == null ? "" : zipPath);
            if (!file.isFile()) {
                errors.add("压缩包不存在：" + zipPath);
                return new Result(books, errors);
            }
            importZipSelected(file, scan(file.getAbsolutePath()), selected, books, errors, progress);
            if (!books.isEmpty()) {
                report(progress, 92, "正在保存书架");
                save(books);
            }
            report(progress, 100, "导入完成");
        } catch (Exception e) {
            errors.add("导入失败：" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
        return new Result(books, errors);
    }

    private static void save(List<ReaderBook> books) {
        ReaderBookStore store = ReaderBookStore.get();
        for (ReaderBook book : books) {
            ReaderBook old = store.find(book.id);
            if (old != null) {
                book.lastChapter = old.lastChapter;
                book.lastAnchor = old.lastAnchor;
                book.lastTotal = old.lastTotal;
            }
        }
        store.upsertAll(books);
    }

    private static void importZip(File file, List<ReaderBook> books, List<String> errors, Progress progress) throws Exception {
        List<PackNode> nodes = scan(file.getAbsolutePath());
        importZipSelected(file, nodes, allPaths(nodes), books, errors, progress);
    }

    /**
     * 按选中的节点导入。
     *
     * <p>选中的目录只取它「直接子文件」当章节（子文件夹是单独的可选节点，不会被顺手吞掉）；
     * 若某个目录已被选中，它里面单独选中的文件会被跳过，避免同一份正文导成两本书。
     */
    private static void importZipSelected(File file, List<PackNode> nodes, List<String> selected,
                                          List<ReaderBook> books, List<String> errors, Progress progress) throws Exception {
        java.util.Set<String> wanted = new java.util.LinkedHashSet<>(selected);
        java.util.Map<String, PackNode> byPath = new java.util.LinkedHashMap<>();
        for (PackNode node : nodes) byPath.put(node.path, node);
        int total = 0;
        for (String path : wanted) if (byPath.containsKey(path)) total++;
        if (total == 0) {
            errors.add(file.getName() + "：选中的内容在压缩包里已经找不到了");
            return;
        }
        // 一次索引：目录 → 直接子文本条目，避免每个目录都把全部条目扫一遍。
        java.util.Map<String, List<ZipEntry>> children = new java.util.LinkedHashMap<>();
        ZipFile zip = openZip(file);
        try {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (name == null || entry.isDirectory() || !TEXT_ENTRY.matcher(name).matches()) continue;
                children.computeIfAbsent(pathParent(name), key -> new ArrayList<>()).add(entry);
            }
            for (List<ZipEntry> list : children.values()) sortChapters(list);
            report(progress, 2, "准备导入 " + total + " 项");
            int done = 0;
            for (PackNode node : nodes) {
                if (!wanted.contains(node.path)) continue;
                if (!node.dir && parentSelected(node.path, wanted)) continue;
                done++;
                if (node.dir) {
                    List<ZipEntry> chapters = children.get(node.path);
                    // 只有子文件夹、没有直接文本的目录不算书，也不报错（它的子项是单独的可选节点）。
                    if (chapters == null || chapters.isEmpty()) continue;
                    report(progress, percentOf(done, total), "正在读取 " + done + "/" + total + "：" + node.name + "（" + chapters.size() + " 章）");
                    books.add(buildZipDir(file.getAbsolutePath(), node.path.substring(0, node.path.length() - 1), zip, chapters));
                    continue;
                }
                ZipEntry entry = zip.getEntry(node.path);
                if (entry == null || entry.isDirectory()) continue;
                report(progress, percentOf(done, total), "正在读取 " + done + "/" + total + "：" + node.name);
                byte[] bytes = readForBook(zip, entry, errors, progress, 0, 0, done, total);
                if (bytes == null) continue;
                books.add(build(file.getAbsolutePath(), entry.getName(), entry.getSize(),
                        stripExt(new File(entry.getName()).getName()), ReaderText.decode(bytes)));
            }
        } finally {
            try {
                zip.close();
            } catch (Exception ignore) {
            }
        }
    }

    private static boolean parentSelected(String path, java.util.Set<String> wanted) {
        String parent = pathParent(path);
        while (!parent.isEmpty()) {
            if (wanted.contains(parent)) return true;
            parent = pathParent(parent.substring(0, parent.length() - 1));
        }
        return false;
    }

    private static int percentOf(int done, int total) {
        int value = total <= 0 ? 5 : 5 + (int) Math.round((done * 84.0) / total);
        return Math.max(2, Math.min(90, value));
    }

    /** 章节按文件名自然序排：01、02、10 要按数字大小排，不能按字典序排成 01、10、02。 */
    private static void sortChapters(List<ZipEntry> chapters) {
        chapters.sort((a, b) -> compareNatural(new File(a.getName()).getName(), new File(b.getName()).getName()));
    }

    static int compareNatural(String left, String right) {
        int i = 0, j = 0;
        while (i < left.length() && j < right.length()) {
            char a = left.charAt(i), b = right.charAt(j);
            if (Character.isDigit(a) && Character.isDigit(b)) {
                int ei = i, ej = j;
                while (ei < left.length() && Character.isDigit(left.charAt(ei))) ei++;
                while (ej < right.length() && Character.isDigit(right.charAt(ej))) ej++;
                String na = left.substring(i, ei), nb = right.substring(j, ej);
                long va = parseLong(na), vb = parseLong(nb);
                if (va != vb) return va < vb ? -1 : 1;
                if (na.length() != nb.length()) return na.length() < nb.length() ? -1 : 1;
                i = ei;
                j = ej;
                continue;
            }
            if (a != b) return a < b ? -1 : 1;
            i++;
            j++;
        }
        return Integer.compare(left.length() - i, right.length() - j);
    }

    private static long parseLong(String digits) {
        try {
            return Long.parseLong(digits);
        } catch (NumberFormatException e) {
            return Long.MAX_VALUE;
        }
    }

    private static byte[] readForBook(ZipFile zip, ZipEntry entry, List<String> errors, Progress progress,
                                      long processed, long total, int done, int bookCount) {
        if (entry.getSize() > MAX_TEXT_BYTES) {
            errors.add(entry.getName() + "：超过 20MB，已跳过");
            return null;
        }
        try {
            final String name = stripExt(new File(entry.getName()).getName());
            return readEntry(zip, entry, MAX_TEXT_BYTES, (read, entryTotal) ->
                    report(progress, zipPercent(processed + read, total, done, bookCount, 5), "正在读取 " + done + "/" + bookCount + "：" + name));
        } catch (Exception e) {
            errors.add(entry.getName() + "：读取失败（可能加密或损坏），已跳过");
            return null;
        }
    }

    /** 只读一本书第一章的开头几百字节，用来识别作者，不把整本正文拉进内存。 */
    private static String readHead(ZipFile zip, ZipEntry entry) {
        try (InputStream in = zip.getInputStream(entry)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[1024];
            int total = 0;
            int len;
            while (total < 4096 && (len = in.read(buffer)) > 0) {
                int take = Math.min(len, 4096 - total);
                out.write(buffer, 0, take);
                total += take;
            }
            return ReaderText.decode(out.toByteArray());
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * 子文件夹书：书指向压缩包内的目录，条目名存在 {@link ReaderChapter#variable()}。
     *
     * <p>一个条目默认就是一章；但条目本身就是「整本小说塞一个 txt」时，必须按它自己的
     * 章节目录拆成多章——否则整本 0.7MB 会被当成一章塞进阅读页，页面直接卡死。
     */
    private static ReaderBook buildZipDir(String path, String folder, ZipFile zip, List<ZipEntry> entries) {
        ReaderBook book = new ReaderBook();
        book.id = sha1(path + "|" + folder + "/");
        book.type = ReaderBook.TYPE_LOCAL;
        book.path = path;
        book.entry = folder + "/";
        book.format = ReaderBook.FORMAT_ZIPDIR;
        long size = 0;
        long budget = TOC_TOTAL_BUDGET;
        String head = readHead(zip, entries.get(0));
        for (ZipEntry entry : entries) {
            String entryName = entry.getName();
            String fileTitle = stripExt(new File(entryName).getName()).trim();
            long bytes = entry.getSize();
            if (bytes > 0) size += bytes;
            List<ReaderChapter> toc = null;
            if (bytes >= TOC_MIN_BYTES && bytes <= TOC_MAX_BYTES && budget >= bytes) {
                budget -= bytes;
                try {
                    byte[] data = readEntry(zip, entry, MAX_TEXT_BYTES, null);
                    if (data != null) toc = ReaderToc.parse(ReaderText.decode(data));
                } catch (Exception ignore) {
                    toc = null;
                }
            }
            if (toc != null && toc.size() > 1) {
                // 条目内部按目录拆章：正文交给读取侧按 [start, end) 切片，不复制、不落盘。
                for (ReaderChapter chapter : toc) {
                    String title = chapter.title() == null ? "" : chapter.title().trim();
                    if (title.isEmpty()) title = fileTitle;
                    book.chapters.add(new ReaderChapter(title, chapter.start(), chapter.end(), "", entryName));
                }
                continue;
            }
            // 正常的一章一个文件：end 留 0，读取时按整条目返回。
            book.chapters.add(new ReaderChapter(fileTitle.isEmpty()
                    ? ("第" + (book.chapters.size() + 1) + "章") : fileTitle, 0, 0, "", entryName));
        }
        book.size = size;
        book.updatedAt = System.currentTimeMillis();
        String name = cleanName(new File(folder).getName());
        Matcher title = BOOK_NAME.matcher(name);
        book.title = title.find() ? title.group(1).trim() : name;
        String headText = head.length() > 600 ? head.substring(0, 600) : head;
        Matcher author = AUTHOR.matcher(headText);
        book.author = author.find() ? author.group(1).trim() : "";
        return book;
    }

    /** 中文 ZIP 常见 GBK 文件名；先用 UTF-8，出现替换字符再用 GBK 重新打开。 */
    private static ZipFile openZip(File file) throws Exception {
        ZipFile utf8 = new ZipFile(file, StandardCharsets.UTF_8);
        boolean garbled = false;
        Enumeration<? extends ZipEntry> entries = utf8.entries();
        while (entries.hasMoreElements()) {
            String name = entries.nextElement().getName();
            if (name != null && name.indexOf('\uFFFD') >= 0) {
                garbled = true;
                break;
            }
        }
        if (!garbled) return utf8;
        utf8.close();
        return new ZipFile(file, Charset.forName("GBK"));
    }

    private static ReaderBook build(String path, String entry, long size, String rawName, String text) {
        ReaderBook book = new ReaderBook();
        book.id = sha1(path + "|" + entry);
        book.type = ReaderBook.TYPE_LOCAL;
        book.path = path;
        book.entry = entry;
        book.format = entry.isEmpty() ? "txt" : "zip";
        book.size = size;
        book.updatedAt = System.currentTimeMillis();
        String name = cleanName(rawName);
        String head = text.length() > 600 ? text.substring(0, 600) : text;
        Matcher title = BOOK_NAME.matcher(name);
        book.title = title.find() ? title.group(1).trim() : name;
        Matcher author = AUTHOR.matcher(head);
        book.author = author.find() ? author.group(1).trim() : "";
        book.chapters = ReaderToc.parse(text);
        return book;
    }

    static String cleanName(String raw) {
        String name = raw == null ? "" : raw.trim();
        name = LEADING_NUMBER.matcher(name).replaceFirst("");
        Matcher book = BOOK_NAME.matcher(name);
        if (book.find()) return book.group(1).trim();
        return name.isEmpty() ? "未命名" : name;
    }

    private static String stripExt(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    private static int zipPercent(long bytes, long totalBytes, int done, int count, int start) {
        double progress = totalBytes > 0
                ? (double) bytes / totalBytes * 0.85
                : (double) done / Math.max(1, count) * 0.85;
        return Math.max(2, Math.min(90, start + (int) Math.round(progress * 100)));
    }

    private static void report(Progress progress, int percent, String message) {
        if (progress == null) return;
        progress.onProgress(Math.max(0, Math.min(100, percent)), message);
    }

    private static byte[] readFile(File file, int limit, BytesProgress progress) throws Exception {
        try (FileInputStream in = new FileInputStream(file)) {
            return read(in, limit, file.length(), progress);
        }
    }

    private static byte[] readEntry(ZipFile zip, ZipEntry entry, int limit, BytesProgress progress) throws Exception {
        try (InputStream in = zip.getInputStream(entry)) {
            return read(in, limit, entry.getSize(), progress);
        }
    }

    private static byte[] read(InputStream in, int limit, long totalBytes, BytesProgress progress) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int total = 0;
        long knownTotal = totalBytes > 0 ? totalBytes : Math.max(1, limit);
        int len;
        while ((len = in.read(buffer)) > 0) {
            total += len;
            if (total > limit) return null;
            out.write(buffer, 0, len);
            if (progress != null) progress.onBytes(total, knownTotal);
        }
        return out.toByteArray();
    }

    static String sha1(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            byte[] bytes = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) out.append(String.format("%02x", b & 0xFF));
            return out.toString();
        } catch (Exception e) {
            return Integer.toHexString(value.hashCode());
        }
    }
}
