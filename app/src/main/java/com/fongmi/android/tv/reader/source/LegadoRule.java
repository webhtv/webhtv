package com.fongmi.android.tv.reader.source;

import com.google.gson.Gson;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import io.legado.app.data.entities.Book;
import io.legado.app.model.analyzeRule.AnalyzeRule;

/**
 * Legado 规则桥。
 *
 * 规则解析不再由 webhtv 实现：所有 getString/getElements/getElement 都直接调用原版
 * Legado AnalyzeRule。这里只负责把页面内容、书源和书籍变量送进去。
 */
public final class LegadoRule {

    private LegadoRule() {
    }

    private static Book book(Context ctx) {
        Book book = new Book();
        if (ctx != null && ctx.book != null) {
            book.setName(value(ctx.book, "name"));
            book.setAuthor(value(ctx.book, "author"));
            book.setBookUrl(value(ctx.book, "bookUrl"));
            book.setVariable(new Gson().toJson(ctx.book));
        }
        return book;
    }

    private static String value(Map<String, String> map, String key) {
        String value = map == null ? null : map.get(key);
        return value == null ? "" : value;
    }

    private static AnalyzeRule analyzer(Object base, Context ctx) {
        Book book = book(ctx);
        LegadoSourceAdapter source = ctx == null || ctx.source == null ? null : new LegadoSourceAdapter(ctx.source);
        AnalyzeRule rule = new AnalyzeRule(book, source);
        rule.setContent(base, ctx == null ? null : ctx.baseUrl);
        if (ctx != null && ctx.baseUrl != null) rule.setRedirectUrl(ctx.baseUrl);
        return rule;
    }

    public static List<Object> nodes(String rule, Object base, Context ctx) {
        if (rule == null || rule.isEmpty() || base == null) return new ArrayList<>();
        try {
            return analyzer(base, ctx).getElements(rule);
        } catch (Throwable e) {
            LegadoTrace.fail("rule-nodes", ctx == null ? null : ctx.source, rule, e);
            return new ArrayList<>();
        }
    }

    public static String string(String rule, Object base, Context ctx) {
        if (rule == null || rule.isEmpty() || base == null) return "";
        try {
            return analyzer(base, ctx).getString(rule, null, false);
        } catch (Throwable e) {
            LegadoTrace.fail("rule-string", ctx == null ? null : ctx.source, rule, e);
            return "";
        }
    }

    public static String html(String rule, Object base, Context ctx) {
        return string(rule, base, ctx);
    }

    /** 一次规则求值会话：与原版 BookInfo/BookChapterList 一致，复用同一个 AnalyzeRule。 */
    public static class Session {
        private final AnalyzeRule rule;
        private Context ctx;
        private Object content;

        public Session(Object content, Context ctx) {
            this.ctx = ctx;
            this.content = content;
            this.rule = analyzer(content, ctx);
        }

        public Session setContent(Object content) {
            if (content != null) {
                this.content = content;
                this.rule.setContent(content, this.rule.getBaseUrl());
            }
            return this;
        }

        public Session setPage(String raw, String baseUrl) {
            this.ctx = this.ctx == null ? null : this.ctx.withPage(raw, baseUrl);
            this.content = raw == null ? "" : raw;
            this.rule.setContent(this.content, baseUrl);
            if (baseUrl != null) this.rule.setRedirectUrl(baseUrl);
            return this;
        }

        /**
         * 在“整页内容”时先拆分规则：Legado 的 BookList 就是这么做的（ruleName 在切到列表项之前拆分），
         * 裸键规则（如 title）在 JSON 页上会被判成 Json 模式；若等 setContent(列表项 Map) 之后再拆，
         * 会被判成 JSoup 模式，$.data 出来的对象就取不到字段（浏览列表因此全空）。
         */
        /** 列表规则里 put 出来的变量（如 UC 的 bid），Legado 会带进 Book.variable 供详情/目录规则使用。 */
        public String variables() {
            try {
                io.legado.app.data.entities.BaseBook book = rule.getBook();
                return book == null || book.getVariable() == null ? "" : book.getVariable();
            } catch (Throwable e) {
                return "";
            }
        }

        public List<AnalyzeRule.SourceRule> split(String ruleStr) {
            try {
                return rule.splitSourceRule(ruleStr, false);
            } catch (Throwable e) {
                return new ArrayList<>();
            }
        }

        public String string(List<AnalyzeRule.SourceRule> ruleList) {
            try {
                return rule.getString(ruleList, null, false, true);
            } catch (Throwable e) {
                return "";
            }
        }

        public List<String> strings(List<AnalyzeRule.SourceRule> ruleList) {
            try {
                List<String> out = rule.getStringList(ruleList, null, false);
                return out == null ? new ArrayList<>() : out;
            } catch (Throwable e) {
                return new ArrayList<>();
            }
        }

        public String string(String ruleStr) {
            try {
                return rule.getString(ruleStr, null, false);
            } catch (Throwable e) {
                return "";
            }
        }

        public Object element(String ruleStr) {
            try {
                return rule.getElement(ruleStr);
            } catch (Throwable e) {
                return null;
            }
        }

        public List<Object> nodes(String ruleStr) {
            try {
                return rule.getElements(ruleStr);
            } catch (Throwable e) {
                return new ArrayList<>();
            }
        }

        public List<String> strings(String ruleStr) {
            try {
                return rule.getStringList(ruleStr, null, false);
            } catch (Throwable e) {
                return new ArrayList<>();
            }
        }
    }

    public static class Context {
        public final LegadoSource source;
        public final String raw;
        public final String baseUrl;
        public final Map<String, String> book;
        public final String keyword;
        public final int page;

        public Context(LegadoSource source, String raw, String baseUrl, Map<String, String> book) {
            this(source, raw, baseUrl, book, "", 1);
        }

        public Context(LegadoSource source, String raw, String baseUrl, Map<String, String> book,
                       String keyword, int page) {
            this.source = source;
            this.raw = raw == null ? "" : raw;
            this.baseUrl = baseUrl == null ? "" : baseUrl;
            this.book = book;
            this.keyword = keyword == null ? "" : keyword;
            this.page = page;
        }

        public Context withBook(Map<String, String> book) {
            return new Context(source, raw, baseUrl, book, keyword, page);
        }

        public Context withPage(String raw, String baseUrl) {
            return new Context(source, raw, baseUrl, book, keyword, page);
        }
    }
}
