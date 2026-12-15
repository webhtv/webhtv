package com.fongmi.android.tv.reader.source;

import android.content.ContentResolver;
import android.net.Uri;
import android.text.TextUtils;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.reader.ReaderText;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import io.legado.app.data.entities.ReplaceRule;

/** 替换净化规则：本地 JSON 存储，导入兼容 Legado 备份里的 replaceRule.json。 */
public final class LegadoReplaceRuleStore {

    private static final String FILE_NAME = "legado_replace_rules.json";
    private static final Gson GSON = App.gson();
    private static LegadoReplaceRuleStore instance;

    private final File file;
    private final List<ReplaceRule> rules = new ArrayList<>();

    private LegadoReplaceRuleStore() {
        file = new File(App.get().getFilesDir(), FILE_NAME);
    }

    public static synchronized LegadoReplaceRuleStore get() {
        if (instance == null) {
            instance = new LegadoReplaceRuleStore();
            instance.load();
        }
        return instance;
    }

    public synchronized List<ReplaceRule> all() {
        return new ArrayList<>(rules);
    }

    public synchronized void add(ReplaceRule rule) {
        if (rule == null) return;
        rules.add(rule);
        persist();
    }

    public synchronized void update(ReplaceRule rule) {
        if (rule == null) return;
        for (int i = 0; i < rules.size(); i++) {
            if (rules.get(i).getId() == rule.getId()) {
                rules.set(i, rule);
                persist();
                return;
            }
        }
    }

    public synchronized void remove(ReplaceRule rule) {
        if (rule == null) return;
        if (rules.removeIf(item -> item.getId() == rule.getId())) persist();
    }

    public synchronized void setEnabled(ReplaceRule rule, boolean enabled) {
        if (rule == null) return;
        rule.setEnabled(enabled);
        update(rule);
    }

    private void load() {
        rules.clear();
        if (file.isFile()) {
            try (FileInputStream in = new FileInputStream(file)) {
                readJson(ReaderText.decode(readAll(in)), false);
            } catch (Throwable ignored) {
            }
        }
        install();
    }

    private void persist() {
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(exportJson().getBytes(StandardCharsets.UTF_8));
        } catch (Throwable ignored) {
        }
        install();
    }

    private void install() {
        LegadoFlowFacade.installReplaceRules(new ArrayList<>(rules));
    }

    public synchronized String exportJson() {
        JsonObject root = new JsonObject();
        JsonArray array = new JsonArray();
        for (ReplaceRule rule : rules) array.add(GSON.toJsonTree(rule));
        root.add("replaceRules", array);
        return GSON.toJson(root);
    }

    /** 支持裸数组、{"replaceRules":[...]}、Legado 的 replaceRule.json，以及包里带包装的对象。 */
    private int readJson(String json, boolean merge) {
        if (TextUtils.isEmpty(json)) {
            android.util.Log.d("TV-legado", "replace-import empty");
            return 0;
        }
        JsonElement root;
        try {
            root = JsonParser.parseString(json.trim());
        } catch (Throwable e) {
            android.util.Log.d("TV-legado", "replace-import parse-fail " + e);
            return 0;
        }
        List<JsonObject> objects = new ArrayList<>();
        collectRuleObjects(root, objects);
        int added = 0, dup = 0, invalid = 0;
        for (JsonObject obj : objects) {
            ReplaceRule rule = parseRule(obj);
            if (rule == null || TextUtils.isEmpty(rule.getPattern())) {
                invalid++;
                continue;
            }
            if (merge && find(rule) != null) {
                dup++;
                continue;
            }
            if (rule.getId() <= 0) rule.setId(System.currentTimeMillis() + added);
            rules.add(rule);
            added++;
        }
        android.util.Log.d("TV-legado", "replace-import objects=" + objects.size()
                + " added=" + added + " dup=" + dup + " invalid=" + invalid);
        if (added > 0) persist();
        return added;
    }

    /** 递归找出所有“像规则”的对象：有 pattern 字段的直接收，包装层继续往里找。 */
    private void collectRuleObjects(JsonElement element, List<JsonObject> out) {
        if (element == null || element.isJsonNull()) return;
        if (element.isJsonArray()) {
            for (JsonElement child : element.getAsJsonArray()) collectRuleObjects(child, out);
            return;
        }
        if (!element.isJsonObject()) return;
        JsonObject obj = element.getAsJsonObject();
        if (obj.has("pattern")) {
            out.add(obj);
            return;
        }
        for (String key : obj.keySet()) collectRuleObjects(obj.get(key), out);
    }

    private ReplaceRule parseRule(JsonObject obj) {
        try {
            ReplaceRule rule = new ReplaceRule();
            rule.setId(longValue(obj, "id", rule.getId()));
            rule.setName(stringValue(obj, "name", ""));
            rule.setGroup(stringValue(obj, "group", null));
            rule.setPattern(stringValue(obj, "pattern", ""));
            rule.setReplacement(stringValue(obj, "replacement", ""));
            rule.setScope(stringValue(obj, "scope", null));
            rule.setExcludeScope(stringValue(obj, "excludeScope", null));
            rule.setScopeTitle(boolValue(obj, "scopeTitle", false));
            rule.setScopeContent(boolValue(obj, "scopeContent", true));
            rule.setEnabled(boolValue(obj, "isEnabled", true));
            rule.setRegex(boolValue(obj, "isRegex", true));
            rule.setTimeoutMillisecond(longValue(obj, "timeoutMillisecond", 3000L));
            rule.setOrder((int) longValue(obj, "order", 0));
            return rule;
        } catch (Throwable e) {
            android.util.Log.d("TV-legado", "replace-import rule-fail " + e);
            return null;
        }
    }

    private static String stringValue(JsonObject obj, String key, String def) {
        JsonElement value = obj.get(key);
        return value == null || value.isJsonNull() ? def : value.getAsString();
    }

    private static long longValue(JsonObject obj, String key, long def) {
        JsonElement value = obj.get(key);
        try {
            return value == null || value.isJsonNull() ? def : value.getAsLong();
        } catch (Throwable e) {
            return def;
        }
    }

    private static boolean boolValue(JsonObject obj, String key, boolean def) {
        JsonElement value = obj.get(key);
        try {
            return value == null || value.isJsonNull() ? def : value.getAsBoolean();
        } catch (Throwable e) {
            return def;
        }
    }

    private ReplaceRule find(ReplaceRule rule) {
        for (ReplaceRule item : rules) {
            if (item.getId() == rule.getId()) return item;
        }
        for (ReplaceRule item : rules) {
            if (TextUtils.equals(item.getName(), rule.getName())
                    && TextUtils.equals(item.getPattern(), rule.getPattern())) return item;
        }
        return null;
    }

    /** 文件选择器路径：JSON 或 Legado 备份 zip。 */
    public synchronized int importFile(String path) throws Exception {
        File f = new File(path);
        if (!f.isFile()) throw new IllegalArgumentException("文件不存在");
        String lower = f.getName().toLowerCase(Locale.ROOT);
        if (lower.endsWith(".zip")) return importZip(f);
        try (FileInputStream in = new FileInputStream(f)) {
            return readJson(ReaderText.decode(readAll(in)), true);
        }
    }

    private int importZip(File file) throws Exception {
        int added = 0;
        try (ZipInputStream zip = new ZipInputStream(new FileInputStream(file))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                String name = entry.getName().toLowerCase(Locale.ROOT);
                if (!name.endsWith(".json") || !(name.contains("replace") || name.contains("净化"))) continue;
                added += readJson(ReaderText.decode(readAll(zip)), true);
            }
        }
        if (added == 0) throw new IllegalArgumentException("备份里没有可导入的替换规则");
        return added;
    }

    public synchronized void exportTo(Uri uri, ContentResolver resolver) throws Exception {
        String json = exportJson();
        try (OutputStream out = resolver.openOutputStream(uri)) {
            if (out == null) throw new IllegalArgumentException("无法写入文件");
            out.write(json.getBytes(StandardCharsets.UTF_8));
        }
    }

    /** 写一个 Legado 可直接读取的 replaceRule.json，方便导出到文件。 */
    public synchronized void exportJsonFile(File outFile) throws Exception {
        try (FileOutputStream out = new FileOutputStream(outFile)) {
            out.write(exportJson().getBytes(StandardCharsets.UTF_8));
        }
    }

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int n;
        while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
        return out.toByteArray();
    }
}
