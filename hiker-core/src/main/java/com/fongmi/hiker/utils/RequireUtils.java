package com.fongmi.hiker.utils;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import com.fongmi.hiker.compat.HikerLog;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * require 缓存元数据（对应 hiker {@code utils/RequireUtils}，该文件在公开源码里被删，这里按调用点反推实现）。
 *
 * <p>JSEngine 真正依赖的三件事：
 * ① 下载的 js 旁边存一份 <code>md5.json</code> 记录 url 与 version，用来判断「强制更新 / 缓存过期」；
 * ② 记一张「规则 → 缓存文件」的映射，供 {@code $.deleteCache('-1')} 按规则清缓存；
 * ③ 按 url 删单条缓存。
 *
 * <p>文件布局与 hiker 一致：<code>&lt;hiker 根&gt;/libs/&lt;md5&gt;.js</code> + <code>&lt;md5&gt;.json</code>。
 */
public final class RequireUtils {

    private static final String MAP_FILE = "require_map.json";

    private RequireUtils() {
    }

    public static int getRequireVersion(String descPath, int version) {
        JSONObject desc = readJson(descPath);
        if (desc == null) return -1;
        try {
            return desc.getIntValue("version");
        } catch (Throwable e) {
            return -1;
        }
    }

    public static void updateDescription(String descPath, String url, int version) {
        JSONObject desc = new JSONObject();
        desc.put("url", url);
        desc.put("version", version);
        desc.put("updateTime", System.currentTimeMillis());
        File file = new File(descPath);
        File parent = file.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) return;
        try {
            Files.write(file.toPath(), JSON.toJSONString(desc).getBytes(StandardCharsets.UTF_8));
        } catch (Throwable e) {
            HikerLog.e(e, "写 require 描述失败 %s", descPath);
        }
    }

    /**
     * 记录「规则 → 缓存文件」关系，hiker 原实现用于按规则整体清缓存。
     * 映射文件里按规则名存一个文件路径数组。
     */
    public static void generateRequireMap(String rule, String url, String filePath) {
        if (StringUtil.isEmpty(rule) || StringUtil.isEmpty(filePath)) return;
        File map = mapFile();
        JSONObject mapJson = readJson(map.getAbsolutePath());
        if (mapJson == null) mapJson = new JSONObject();
        com.alibaba.fastjson.JSONArray files = mapJson.getJSONArray(rule);
        if (files == null) files = new com.alibaba.fastjson.JSONArray();
        if (!files.contains(filePath)) {
            files.add(filePath);
            mapJson.put(rule, files);
            writeJson(map, mapJson);
        }
    }

    public static void deleteCache(String url) {
        if (StringUtil.isEmpty(url)) return;
        String fileName = StringUtil.md5(url);
        File dir = libsDir();
        deleteQuietly(new File(dir, fileName + ".js"));
        deleteQuietly(new File(dir, fileName + ".json"));
        HikerLog.d("deleteCache url=%s", url);
    }

    public static void deleteCacheByRule(String rule) {
        if (StringUtil.isEmpty(rule)) return;
        File map = mapFile();
        JSONObject mapJson = readJson(map.getAbsolutePath());
        if (mapJson == null) return;
        com.alibaba.fastjson.JSONArray files = mapJson.getJSONArray(rule);
        if (files != null) {
            for (int i = 0; i < files.size(); i++) {
                String path = files.getString(i);
                if (StringUtil.isEmpty(path)) continue;
                deleteQuietly(new File(path));
                deleteQuietly(new File(path.replace(".js", ".json")));
            }
            HikerLog.d("deleteCacheByRule rule=%s files=%d", rule, files.size());
        }
        mapJson.remove(rule);
        writeJson(map, mapJson);
    }

    private static File libsDir() {
        File dir = new File(com.fongmi.hiker.compat.HikerEnv.rulesRoot(), "libs");
        if (!dir.exists() && !dir.mkdirs()) HikerLog.w("libs 目录创建失败：%s", dir);
        return dir;
    }

    private static File mapFile() {
        return new File(libsDir(), MAP_FILE);
    }

    private static void deleteQuietly(File file) {
        if (file != null && file.exists()) {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }

    private static JSONObject readJson(String path) {
        File file = new File(path);
        if (!file.exists() || !file.isFile()) return null;
        try {
            return JSON.parseObject(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
        } catch (Throwable e) {
            return null;
        }
    }

    private static void writeJson(File file, JSONObject json) {
        try {
            Files.write(file.toPath(), JSON.toJSONString(json).getBytes(StandardCharsets.UTF_8));
        } catch (Throwable e) {
            HikerLog.e(e, "写 require 映射失败 %s", file);
        }
    }
}
