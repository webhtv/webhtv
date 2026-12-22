package com.fongmi.android.tv.reader;

import android.text.TextUtils;

import com.fongmi.android.tv.reader.source.LegadoFlowFacade;
import com.fongmi.android.tv.reader.source.LegadoSource;
import com.fongmi.android.tv.reader.source.LegadoSourceStore;
import com.github.catvod.crawler.SpiderDebug;

/**
 * 替换净化：正文在读取渲染时过规则，缓存里始终存原文，所以改开关或规则对下一章立刻生效。
 *
 * <p>书源书用书源地址（source.url）做 scope，与 Legado 在线阅读同一套语义；
 * 本地书没有书源地址，origin 传 null，scope 只跟书名比对：通用规则（scope 为空）和 scope 里写了书名的规则命中，
 * 写了某个书源地址的规则不命中，带 excludeScope 的规则也不会因为"origin 为空"被整体排除。</p>
 */
public final class ReplacePurifier {

    private static final String TAG = "TV-replace";

    private ReplacePurifier() {
    }

    /** 本书开关关闭或没有任何规则命中时原样返回，调用方不必判断。 */
    public static String apply(ReaderBook book, String text) {
        if (book == null || TextUtils.isEmpty(text)) return text;
        try {
            if (!ReplaceRulePreference.isEnabled(book.siteKey())) return text;
            // 本地书没有书源地址，origin 传 null：不参与 scope 比对，只按书名匹配（见 AppDb.matchesScope）。
            String origin = null;
            LegadoSource source = LegadoSourceStore.get().find(book.sourceId);
            if (source != null && !TextUtils.isEmpty(source.url)) origin = source.url;
            String applied = LegadoFlowFacade.applyContentReplaceRules(text,
                    book.title == null ? "" : book.title, origin);
            if (applied == null) return text;
            SpiderDebug.log(TAG, "replace book=%s origin=%s in=%d out=%d",
                    book.id, origin == null ? "local" : origin, text.length(), applied.length());
            return applied;
        } catch (Throwable e) {
            // 规则来自外部导入，正则可能出错：净化失败不能把正文搞没，原样返回。
            SpiderDebug.log(TAG, "replace failed book=%s: %s", book.id, e.getMessage());
            return text;
        }
    }
}
