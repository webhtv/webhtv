package com.fongmi.android.tv.reader.source;

import android.text.TextUtils;

import com.fongmi.android.tv.reader.ReaderBook;
import com.fongmi.android.tv.reader.ReaderBookStore;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** 导入 Legado 备份里的书架（bookshelf.json），只落书目元数据，章节在打开时按需拉取。 */
public final class LegadoShelfImporter {

    public static final class Result {
        public int added;
        public int updated;
        public int skipped;
        public final List<String> errors = new ArrayList<>();
    }

    private LegadoShelfImporter() {
    }

    /** zip 里带 bookshelf.json，或本身就是书架数组时，走这条导入。 */
    public static boolean looksLikeShelf(String path) {
        if (TextUtils.isEmpty(path)) return false;
        String lower = path.toLowerCase();
        if (lower.endsWith(".json")) {
            try (InputStream in = new FileInputStream(path)) {
                String json = new String(readAll(in), StandardCharsets.UTF_8).trim();
                return looksLikeShelfJson(json);
            } catch (Throwable e) {
                return false;
            }
        }
        if (!lower.endsWith(".zip")) return false;
        // 只看中央目录里的文件名：ZipInputStream 逐个 getNextEntry 会顺序解压整个包，
        // 1GB 的压缩包在调用方线程上能扫几分钟，直接把界面拖成无响应。
        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(new File(path))) {
            java.util.Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry != null && entry.getName() != null
                        && entry.getName().toLowerCase().endsWith("bookshelf.json")) return true;
            }
        } catch (Throwable e) {
            return false;
        }
        return false;
    }

    public static Result importFile(String path) throws Exception {
        Result result = new Result();
        String json = null;
        if (path.toLowerCase().endsWith(".zip")) {
            try (ZipInputStream zip = new ZipInputStream(new FileInputStream(new File(path))) ) {
                ZipEntry entry;
                while ((entry = zip.getNextEntry()) != null) {
                    if (entry.getName().toLowerCase().endsWith("bookshelf.json")) {
                        json = new String(readAll(zip), StandardCharsets.UTF_8);
                        break;
                    }
                }
            }
        } else {
            try (InputStream in = new FileInputStream(path)) {
                json = new String(readAll(in), StandardCharsets.UTF_8);
            }
        }
        if (TextUtils.isEmpty(json)) throw new IllegalArgumentException("备份里没有 bookshelf.json");
        JsonElement root = JsonParser.parseString(json.trim());
        List<JsonObject> items = new ArrayList<>();
        collect(root, items);
        for (JsonObject obj : items) {
            ReaderBook book = map(obj);
            if (book == null) {
                result.skipped++;
                continue;
            }
            ReaderBook existing = ReaderBookStore.get().find(book.id);
            if (existing == null) {
                ReaderBookStore.get().upsert(book);
                result.added++;
            } else {
                // 已有书只补元数据，不动阅读进度和已抓到的目录。
                if (TextUtils.isEmpty(existing.cover)) existing.cover = book.cover;
                if (TextUtils.isEmpty(existing.intro)) existing.intro = book.intro;
                if (TextUtils.isEmpty(existing.latestChapterTitle)) existing.latestChapterTitle = book.latestChapterTitle;
                if (TextUtils.isEmpty(existing.variable)) existing.variable = book.variable;
                ReaderBookStore.get().upsert(existing);
                result.updated++;
            }
        }
        return result;
    }

    private static void collect(JsonElement element, List<JsonObject> out) {
        if (element == null || element.isJsonNull()) return;
        if (element.isJsonArray()) {
            for (JsonElement child : element.getAsJsonArray()) collect(child, out);
        } else if (element.isJsonObject()) {
            JsonObject obj = element.getAsJsonObject();
            if (obj.has("bookUrl")) {
                out.add(obj);
            } else {
                for (String key : obj.keySet()) collect(obj.get(key), out);
            }
        }
    }

    private static ReaderBook map(JsonObject obj) {
        String origin = str(obj, "origin");
        LegadoSource source = LegadoSourceStore.get().findByUrl(origin);
        if (source == null) return null;
        String bookUrl = str(obj, "bookUrl");
        if (TextUtils.isEmpty(bookUrl)) return null;
        ReaderBook book = new ReaderBook();
        book.type = ReaderBook.TYPE_LEGADO;
        book.id = LegadoSource.hash(source.id() + "|" + bookUrl);
        book.sourceId = source.id();
        book.bookUrl = bookUrl;
        book.tocUrl = str(obj, "tocUrl");
        book.title = str(obj, "name");
        book.author = str(obj, "author");
        book.cover = str(obj, "coverUrl");
        book.intro = str(obj, "intro");
        book.latestChapterTitle = str(obj, "latestChapterTitle");
        book.variable = str(obj, "variable");
        book.format = "legado";
        book.updatedAt = System.currentTimeMillis();
        if (TextUtils.isEmpty(book.title)) return null;
        return book;
    }

    private static String str(JsonObject obj, String key) {
        JsonElement value = obj.get(key);
        return value == null || value.isJsonNull() ? "" : value.getAsString();
    }

    private static boolean looksLikeShelfJson(String json) {
        try {
            JsonElement root = JsonParser.parseString(json.trim());
            if (root.isJsonObject()) return root.getAsJsonObject().has("bookshelf");
            if (!root.isJsonArray()) return false;
            JsonArray array = root.getAsJsonArray();
            for (JsonElement item : array) {
                if (item.isJsonObject()) {
                    JsonObject obj = item.getAsJsonObject();
                    if (obj.has("bookUrl") && obj.has("origin")) return true;
                    if (obj.has("books")) return true;
                }
            }
        } catch (Throwable ignore) {
        }
        return false;
    }

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
        return out.toByteArray();
    }
}
