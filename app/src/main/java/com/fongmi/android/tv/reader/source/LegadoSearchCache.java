package com.fongmi.android.tv.reader.source;

import android.text.TextUtils;

import com.fongmi.android.tv.App;
import com.github.catvod.crawler.SpiderDebug;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 搜索结果落盘缓存。
 *
 * Legado 的搜索结果只在进程内，退出应用后换源要重新搜一遍。这里把「最近一次搜索」的结果
 * 持久化到 filesDir：再次进入应用时直接复原，换源窗口能立刻列出上次找到的书源。
 * 只保留最近一次（新的搜索开始即替换旧缓存），避免无限增长。
 *
 * 只存换源/展示需要的字段；正文、目录仍按原有缓存策略走，不在这里重复存。
 */
public final class LegadoSearchCache {

    private static final String TAG = "TV-legado";
    private static final String FILE_NAME = "legado_search_cache.json";
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    private static final ExecutorService WRITE = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "legado-search-cache");
        thread.setDaemon(true);
        return thread;
    });

    private LegadoSearchCache() {
    }

    private static File file() {
        return new File(App.get().getFilesDir(), FILE_NAME);
    }

    /** 新搜索开始：旧缓存立即作废，保证“下一次结果替换上一次”。 */
    public static void clear() {
        WRITE.execute(() -> {
            try {
                File f = file();
                if (f.exists() && !f.delete()) SpiderDebug.log(TAG, "search cache delete failed");
            } catch (Throwable e) {
                SpiderDebug.log(TAG, "search cache clear failed %s", e.getMessage());
            }
        });
    }

    public static void save(LegadoSearchSession.Snapshot snapshot) {
        if (snapshot == null) return;
        final String json = toJson(snapshot);
        if (json.isEmpty()) return;
        WRITE.execute(() -> {
            try (FileOutputStream out = new FileOutputStream(file());
                 OutputStreamWriter writer = new OutputStreamWriter(out, StandardCharsets.UTF_8)) {
                writer.write(json);
            } catch (Throwable e) {
                SpiderDebug.log(TAG, "search cache save failed %s", e.getMessage());
            }
        });
    }

    /** 读取上一次搜索结果；没有或损坏时返回 null。 */
    public static LegadoSearchSession.Snapshot load() {
        File f = file();
        if (!f.isFile() || f.length() == 0) return null;
        try (FileInputStream in = new FileInputStream(f);
             InputStreamReader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            Store store = GSON.fromJson(reader, Store.class);
            if (store == null || store.groups == null || store.groups.isEmpty()) return null;
            return store.toSnapshot();
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "search cache load failed %s", e.getMessage());
            return null;
        }
    }

    private static String toJson(LegadoSearchSession.Snapshot snapshot) {
        try {
            Store store = new Store();
            store.query = snapshot.query == null ? "" : snapshot.query;
            store.total = snapshot.total;
            store.completed = snapshot.completed;
            store.selectedSourceIds = new ArrayList<>(snapshot.selectedSourceIds);
            List<Group> groups = new ArrayList<>();
            for (LegadoSearchSession.Group group : snapshot.groups()) {
                Group out = new Group();
                out.name = group.name;
                out.author = group.author;
                out.items = new ArrayList<>();
                for (LegadoBookService.BookItem item : group.sources()) {
                    if (item == null || TextUtils.isEmpty(item.bookUrl)) continue;
                    Item it = new Item();
                    it.name = item.name;
                    it.author = item.author;
                    it.bookUrl = item.bookUrl;
                    it.coverUrl = item.coverUrl;
                    it.intro = item.intro;
                    it.kind = item.kind;
                    it.wordCount = item.wordCount;
                    it.lastChapter = item.lastChapter;
                    it.updateTime = item.updateTime;
                    it.sourceId = item.sourceId;
                    it.sourceName = item.sourceName;
                    it.variable = item.variable;
                    out.items.add(it);
                }
                if (!out.items.isEmpty()) groups.add(out);
            }
            store.groups = groups;
            return GSON.toJson(store);
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "search cache encode failed %s", e.getMessage());
            return "";
        }
    }

    private static final class Store {
        String query = "";
        int total;
        int completed;
        List<String> selectedSourceIds = new ArrayList<>();
        List<Group> groups = new ArrayList<>();

        LegadoSearchSession.Snapshot toSnapshot() {
            LegadoSearchSession.Snapshot snapshot = LegadoSearchSession.restored(query);
            snapshot.total = total;
            snapshot.completed = completed > 0 ? completed : total;
            snapshot.finished = true;
            snapshot.running = false;
            snapshot.stopped = true;
            Set<String> ids = new LinkedHashSet<>();
            if (selectedSourceIds != null) for (String id : selectedSourceIds) if (!TextUtils.isEmpty(id)) ids.add(id);
            snapshot.selectedSourceIds = ids;
            if (groups != null) {
                for (Group group : groups) {
                    if (group == null || group.items == null || group.items.isEmpty()) continue;
                    LegadoSearchSession.Group target = snapshot.restoredGroup(group.name, group.author);
                    for (Item item : group.items) if (item != null) target.restoredAdd(item.toBookItem());
                }
            }
            return snapshot;
        }
    }

    private static final class Group {
        String name = "";
        String author = "";
        List<Item> items = new ArrayList<>();
    }

    private static final class Item {
        String name = "";
        String author = "";
        String bookUrl = "";
        String coverUrl = "";
        String intro = "";
        String kind = "";
        String wordCount = "";
        String lastChapter = "";
        String updateTime = "";
        String sourceId = "";
        String sourceName = "";
        String variable = "";

        LegadoBookService.BookItem toBookItem() {
            LegadoBookService.BookItem item = new LegadoBookService.BookItem();
            item.name = name == null ? "" : name;
            item.author = author == null ? "" : author;
            item.bookUrl = bookUrl == null ? "" : bookUrl;
            item.coverUrl = coverUrl == null ? "" : coverUrl;
            item.intro = intro == null ? "" : intro;
            item.kind = kind == null ? "" : kind;
            item.wordCount = wordCount == null ? "" : wordCount;
            item.lastChapter = lastChapter == null ? "" : lastChapter;
            item.updateTime = updateTime == null ? "" : updateTime;
            item.sourceId = sourceId == null ? "" : sourceId;
            item.sourceName = sourceName == null ? "" : sourceName;
            item.variable = variable == null ? "" : variable;
            return item;
        }
    }
}
