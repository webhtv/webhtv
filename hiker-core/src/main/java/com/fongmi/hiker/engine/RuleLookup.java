package com.fongmi.hiker.engine;

import com.fongmi.hiker.ui.home.model.ArticleListRule;

/**
 * 跨小程序跳转（{@code hiker://page/xx?rule=另一个小程序标题}）时按标题查规则。
 *
 * <p>hiker 原实现查 LitePal 的 {@code ArticleListRule} 表；宿主没有这张表，
 * 由 app 侧把「按标题查已导入规则」的能力注入进来，没有注入就按“找不到”处理。
 */
public final class RuleLookup {

    public interface Finder {
        ArticleListRule find(String title);
    }

    private static volatile Finder finder;

    private RuleLookup() {
    }

    public static void setFinder(Finder value) {
        finder = value;
    }

    public static ArticleListRule find(String title) {
        Finder f = finder;
        if (f == null || title == null) return null;
        try {
            return f.find(title);
        } catch (Throwable e) {
            return null;
        }
    }
}
