package com.fongmi.android.tv.reader.source;

import android.text.TextUtils;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.reader.ReaderText;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Legado 书源集合。独立于视频站点配置，只存书源 JSON。 */
public final class LegadoSourceStore {

    private static final String FILE_NAME = "legado_sources.json";
    private static final Gson GSON = App.gson();
    private static final ExecutorService SAVE_EXECUTOR = Executors.newSingleThreadExecutor();

    private static LegadoSourceStore instance;

    static {
        LegadoUrlHost.install();
        LegadoReplaceRuleStore.get();
    }

    private final File file;
    private StoreData data;
    private boolean dirty;

    private LegadoSourceStore() {
        file = new File(App.get().getFilesDir(), FILE_NAME);
    }

    public static synchronized LegadoSourceStore get() {
        if (instance == null) instance = new LegadoSourceStore();
        return instance;
    }

    public synchronized List<LegadoSource> all() {
        ensureLoaded();
        return new ArrayList<>(data.sources);
    }

    public synchronized List<LegadoSource> enabled() {
        ensureLoaded();
        List<LegadoSource> out = new ArrayList<>();
        for (LegadoSource source : data.sources) if (source != null && source.usable()) out.add(source);
        return out;
    }

    public synchronized LegadoSource find(String id) {
        if (TextUtils.isEmpty(id)) return null;
        ensureLoaded();
        for (LegadoSource source : data.sources) {
            if (source != null && id.equals(source.id())) return source;
        }
        return null;
    }

    /** Legado 备份的书架用 bookSourceUrl 记来源，按地址找回我们这边同一书源。 */
    public synchronized LegadoSource findByUrl(String url) {
        if (TextUtils.isEmpty(url)) return null;
        ensureLoaded();
        for (LegadoSource source : data.sources) {
            if (source != null && url.equals(source.url)) return source;
        }
        return null;
    }

    public synchronized int count() {
        ensureLoaded();
        return data.sources.size();
    }

    public void setEnabled(String id, boolean enabled) {
        synchronized (this) {
            LegadoSource source = find(id);
            if (source == null || source.enabled == enabled) return;
            source.enabled = enabled;
            dirty = true;
        }
        scheduleSave();
    }

    public void remove(String id) {
        synchronized (this) {
            ensureLoaded();
            if (!data.sources.removeIf(source -> source != null && id != null && id.equals(source.id()))) return;
            dirty = true;
        }
        scheduleSave();
    }

    /** 批量删除只落一次盘，避免几百个书源删除时产生几百次文件写入。 */
    public int removeAll(java.util.Collection<String> ids) {
        if (ids == null || ids.isEmpty()) return 0;
        int removed;
        synchronized (this) {
            ensureLoaded();
            int before = data.sources.size();
            data.sources.removeIf(source -> source != null && ids.contains(source.id()));
            removed = before - data.sources.size();
            if (removed == 0) return 0;
            dirty = true;
        }
        scheduleSave();
        return removed;
    }

    /** 导入 JSON 文件；文件可能来自系统文件选择器路径。 */
    public ImportResult importFile(String path) throws Exception {
        File f = new File(path);
        if (!f.isFile()) throw new IllegalArgumentException("文件不存在");
        byte[] bytes;
        try (FileInputStream in = new FileInputStream(f)) {
            bytes = new byte[(int) Math.min(Integer.MAX_VALUE, f.length())];
            int read = 0;
            while (read < bytes.length) {
                int n = in.read(bytes, read, bytes.length - read);
                if (n <= 0) break;
                read += n;
            }
            if (read != bytes.length) {
                byte[] shorter = new byte[read];
                System.arraycopy(bytes, 0, shorter, 0, read);
                bytes = shorter;
            }
        }
        return importJson(ReaderText.decode(bytes));
    }

    public ImportResult importJson(String json) {
        if (TextUtils.isEmpty(json)) throw new IllegalArgumentException("书源内容为空");
        JsonElement root = JsonParser.parseString(json);
        List<JsonObject> objects = collect(root);
        if (objects.isEmpty()) throw new IllegalArgumentException("没有识别到书源对象");

        int added = 0, updated = 0, skipped = 0;
        synchronized (this) {
            ensureLoaded();
            for (JsonObject object : objects) {
                LegadoSource incoming = parse(object);
                if (incoming == null || TextUtils.isEmpty(incoming.name) || TextUtils.isEmpty(incoming.url)) {
                    skipped++;
                    continue;
                }
                LegadoSource existing = findByIdOrUrl(incoming);
                if (existing != null) {
                    // 重新导入同一地址：保留原有开关状态，只更新规则内容。
                    boolean enabled = existing.enabled;
                    incoming.enabled = enabled;
                    int at = data.sources.indexOf(existing);
                    data.sources.set(at, incoming);
                    updated++;
                } else {
                    data.sources.add(incoming);
                    added++;
                }
            }
            dirty = true;
        }
        scheduleSave();
        return new ImportResult(added, updated, skipped, count());
    }

    private LegadoSource findByIdOrUrl(LegadoSource incoming) {
        for (LegadoSource source : data.sources) {
            if (source == null) continue;
            if (incoming.id().equals(source.id())) return source;
            if (!TextUtils.isEmpty(incoming.url) && incoming.url.equals(source.url)
                    && !TextUtils.isEmpty(incoming.name) && incoming.name.equals(source.name)) return source;
        }
        return null;
    }

    /** 兼容单对象、数组、{sources:[...]}、{bookSources:[...]}，以及常见外包 data。 */
    private static List<JsonObject> collect(JsonElement root) {
        List<JsonObject> out = new ArrayList<>();
        collectInto(root, out);
        return out;
    }

    private static void collectInto(JsonElement root, List<JsonObject> out) {
        if (root == null || root.isJsonNull()) return;
        if (root.isJsonArray()) {
            collectArray(root.getAsJsonArray(), out);
        } else if (root.isJsonObject()) {
            JsonObject object = root.getAsJsonObject();
            if (object.has("bookSourceUrl") || object.has("bookSourceName")) {
                out.add(object);
                return;
            }
            for (String key : new String[]{"sources", "bookSources", "bookSourceList", "data", "list"}) {
                JsonElement child = object.get(key);
                if (child == null) continue;
                if (child.isJsonArray()) collectArray(child.getAsJsonArray(), out);
                else if (child.isJsonObject()) collectInto(child, out);
            }
            if (out.isEmpty()) {
                // 有些导出格式把书源按 id 放进对象里。
                for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
                    if (entry.getValue().isJsonObject()) collectInto(entry.getValue(), out);
                }
            }
        }
    }

    private static void collectArray(JsonArray array, List<JsonObject> out) {
        for (JsonElement element : array) {
            if (element == null) continue;
            if (element.isJsonObject()) out.add(element.getAsJsonObject());
            else if (element.isJsonArray()) collectArray(element.getAsJsonArray(), out);
        }
    }

    private static LegadoSource parse(JsonObject object) {
        JsonObject normalized = object.deepCopy();
        JsonElement header = normalized.get("header");
        if (header != null && !header.isJsonNull() && !header.isJsonPrimitive()) {
            normalized.addProperty("header", header.toString());
        }
        // enabled / enable 两种写法统一交给 @SerializedName。
        try {
            LegadoSource source = GSON.fromJson(normalized, LegadoSource.class);
            if (source == null) return null;
            if (source.ruleSearch == null) source.ruleSearch = new LegadoSource.RuleSet();
            if (source.ruleExplore == null) source.ruleExplore = new LegadoSource.RuleSet();
            if (source.ruleBookInfo == null) source.ruleBookInfo = new LegadoSource.RuleSet();
            if (source.ruleToc == null) source.ruleToc = new LegadoSource.RuleSet();
            if (source.ruleContent == null) source.ruleContent = new LegadoSource.RuleSet();
            source.name = source.name == null ? "" : source.name.trim();
            source.url = source.url == null ? "" : source.url.trim();
            source.searchUrl = source.searchUrl == null ? "" : source.searchUrl.trim();
            source.exploreUrl = source.exploreUrl == null ? "" : source.exploreUrl.trim();
            source.id = null;
            source.id();
            return source;
        } catch (Throwable e) {
            return null;
        }
    }

    private void ensureLoaded() {
        if (data != null) return;
        data = new StoreData();
        if (!file.isFile()) return;
        try (InputStreamReader reader = new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8)) {
            StoreData loaded = GSON.fromJson(reader, StoreData.class);
            if (loaded != null) {
                data = loaded;
                if (data.sources == null) data.sources = new ArrayList<>();
                for (LegadoSource source : data.sources) if (source != null) source.id = null;
            }
        } catch (Throwable e) {
            data = new StoreData();
        }
    }

    private void scheduleSave() {
        SAVE_EXECUTOR.execute(this::save);
    }

    private synchronized StoreData snapshot() {
        if (!dirty || data == null) return null;
        StoreData out = new StoreData();
        out.sources = new ArrayList<>(data.sources);
        dirty = false;
        return out;
    }

    private void save() {
        StoreData snapshot = snapshot();
        if (snapshot == null) return;
        if (!write(snapshot)) {
            synchronized (this) {
                dirty = true;
            }
        }
    }

    private boolean write(StoreData snapshot) {
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        File temp = new File(file.getAbsolutePath() + ".tmp");
        try (OutputStreamWriter writer = new OutputStreamWriter(new FileOutputStream(temp), StandardCharsets.UTF_8)) {
            GSON.toJson(snapshot, writer);
        } catch (Throwable e) {
            return false;
        }
        if (temp.renameTo(file)) return true;
        return file.delete() && temp.renameTo(file);
    }

    public static final class ImportResult {
        public final int added;
        public final int updated;
        public final int skipped;
        public final int total;

        ImportResult(int added, int updated, int skipped, int total) {
            this.added = added;
            this.updated = updated;
            this.skipped = skipped;
            this.total = total;
        }
    }

    static class StoreData {
        int version = 1;
        List<LegadoSource> sources = new ArrayList<>();
    }
}
