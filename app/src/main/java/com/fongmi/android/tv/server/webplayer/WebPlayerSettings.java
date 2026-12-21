package com.fongmi.android.tv.server.webplayer;

import android.text.TextUtils;

import com.fongmi.android.tv.bean.Site;
import com.github.catvod.utils.Json;
import com.github.catvod.utils.Prefers;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 网播服务自己的展示开关（手机端「更多 → 网播服务」弹窗里设置）。
 *
 * <p>刻意与 App 本机的来源屏蔽分开存：网页端不想暴露的站点只记在 {@link #KEY_BLOCK}，
 * 不改 {@code Setting} 里的来源屏蔽掩码，也不影响手机自身选站、搜索。
 */
public final class WebPlayerSettings {

    /** 网页端是否展示书架入口；默认展示。 */
    private static final String KEY_BOOKS = "web_player_show_books";
    /** 网页端屏蔽的站点 key 列表（JSON 数组）。 */
    private static final String KEY_BLOCK = "web_player_block_sites";

    private WebPlayerSettings() {
    }

    public static boolean showsBooks() {
        return Prefers.getBoolean(KEY_BOOKS, true);
    }

    public static void setShowsBooks(boolean value) {
        Prefers.put(KEY_BOOKS, value);
    }

    /** 站点线路键的主键：{@code key@@@线路} 里 @@@ 之后是同一站点的不同线路实例。 */
    public static String baseKey(String key) {
        String value = key == null ? "" : key.trim();
        int at = value.indexOf("@@@");
        return at > 0 ? value.substring(0, at) : value;
    }

    public static Set<String> blockedSites() {
        Set<String> out = new LinkedHashSet<>();
        try {
            String raw = Prefers.getString(KEY_BLOCK, "");
            if (TextUtils.isEmpty(raw)) return out;
            JsonElement element = Json.parse(raw);
            if (element == null || !element.isJsonArray()) return out;
            for (JsonElement one : element.getAsJsonArray()) {
                if (one != null && one.isJsonPrimitive()) {
                    // 老记录里可能带 @@@ 线路后缀，统一折回主键，避免线路一换就失配。
                    String key = baseKey(one.getAsString());
                    if (!key.isEmpty()) out.add(key);
                }
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    /**
     * 只存主键。
     *
     * <p>以前原样存 {@code key@@@线路}，线路后缀一变（换配置、换线路实例）就对不上，
     * 表现是勾选重开不见了、网页端也不屏蔽——存主键、比对也按主键，两头才稳定。
     */
    public static void setBlockedSites(Collection<String> keys) {
        JsonArray array = new JsonArray();
        if (keys != null) {
            for (String key : keys) {
                String value = baseKey(key);
                if (!value.isEmpty()) array.add(value);
            }
        }
        Prefers.put(KEY_BLOCK, array.toString());
    }

    public static boolean setSiteBlocked(String key, boolean blocked) {
        String value = baseKey(key);
        if (value.isEmpty()) return false;
        Set<String> all = blockedSites();
        boolean changed = blocked ? all.add(value) : all.remove(value);
        if (changed) setBlockedSites(all);
        return changed;
    }

    /**
     * 站点是否在网页端被屏蔽。
     *
     * <p>站点的线路键可能带 {@code @@@} 后缀（同一站点的不同线路实例），
     * 屏蔽时按去掉后缀的主键比较，避免同一个站点因为线路不同漏掉。
     */
    public static boolean isSiteBlocked(String key) {
        String value = baseKey(key);
        if (value.isEmpty()) return false;
        return blockedSites().contains(value);
    }

    /** 手机端弹窗展示用：当前配置里的站点（只取点播站点）。 */
    public static List<Site> currentSites() {
        List<Site> sites = new ArrayList<>();
        try {
            for (Site site : com.fongmi.android.tv.api.config.VodConfig.get().getSites()) {
                if (site == null || TextUtils.isEmpty(site.getKey())) continue;
                sites.add(site);
            }
        } catch (Throwable ignored) {
        }
        return sites;
    }
}
