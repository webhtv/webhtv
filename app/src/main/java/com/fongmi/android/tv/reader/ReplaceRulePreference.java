package com.fongmi.android.tv.reader;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import com.fongmi.android.tv.App;

/**
 * 单本书的"替换净化"开关（对应原版 Legado 阅读页菜单里的同名勾选项）。
 *
 * <p>按书籍身份（{@link ReaderBook#siteKey()}）存，默认开启；关掉只影响这一本书，
 * 不改全局规则集，也不影响正文缓存——缓存里存的本来就是没洗过的正文，
 * 开关一开一关都只是"加载时洗不洗"。</p>
 */
public final class ReplaceRulePreference {

    private static final String PREFS = "reader_replace_rule";
    private static final String KEY_DISABLED = "disabled_books";

    private ReplaceRulePreference() {
    }

    public static boolean isEnabled(String bookKey) {
        if (TextUtils.isEmpty(bookKey)) return true;
        return !disabled().contains(bookKey);
    }

    public static void setEnabled(String bookKey, boolean enabled) {
        if (TextUtils.isEmpty(bookKey)) return;
        String disabled = disabled();
        boolean changed = enabled ? disabled.contains(bookKey) : !disabled.contains(bookKey);
        if (!changed) return;
        java.util.Set<String> keys = new java.util.LinkedHashSet<>();
        if (!TextUtils.isEmpty(disabled)) {
            for (String key : disabled.split("\n")) if (!TextUtils.isEmpty(key)) keys.add(key);
        }
        if (enabled) keys.remove(bookKey); else keys.add(bookKey);
        prefs().edit().putString(KEY_DISABLED, TextUtils.join("\n", keys)).apply();
    }

    private static String disabled() {
        try {
            return prefs().getString(KEY_DISABLED, "");
        } catch (Throwable e) {
            return "";
        }
    }

    private static SharedPreferences prefs() {
        Context context = App.get();
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
