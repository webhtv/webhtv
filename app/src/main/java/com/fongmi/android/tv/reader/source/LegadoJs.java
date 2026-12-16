package com.fongmi.android.tv.reader.source;

import org.mozilla.javascript.ClassShutter;
import org.mozilla.javascript.Context;
import org.mozilla.javascript.Scriptable;
import org.mozilla.javascript.ScriptableObject;

import java.util.Map;

/**
 * 书源 JS 运行时。
 *
 * <p>Legado 大量书源用 JS 拼 URL、解 JSON、处理重定向。这里用 Rhino 只提供受限 API：
 * 网络、编码、摘要、时间、HTML 处理；不开放文件、进程、反射。</p>
 */
public final class LegadoJs {

    private LegadoJs() {
    }

    public static String eval(String script, LegadoSource source, Map<String, String> book, String baseUrl) {
        return eval(script, source, book, baseUrl, null, "", 1);
    }

    public static String eval(String script, LegadoSource source, Map<String, String> book, String baseUrl,
                              Object base, String keyword, int page) {
        return eval(script, source, book, baseUrl, base, keyword, page, "");
    }

    public static String eval(String script, LegadoSource source, Map<String, String> book, String baseUrl,
                              Object base, String keyword, int page, String html) {
        Context cx = Context.enter();
        try {
            cx.setOptimizationLevel(-1);
            cx.setLanguageVersion(Context.VERSION_ES6);
            cx.setClassShutter(new SafeShutter());
            Scriptable scope = cx.initStandardObjects();

            Scriptable jsSource = cx.newObject(scope);
            if (source != null) {
                put(jsSource, "bookSourceName", source.name);
                put(jsSource, "bookSourceUrl", source.url);
                put(jsSource, "bookSourceGroup", source.group);
                put(jsSource, "header", source.header);
                put(jsSource, "searchUrl", source.searchUrl);
                put(jsSource, "exploreUrl", source.exploreUrl);
                put(jsSource, "key", source.id());
            }
            Scriptable jsBook = cx.newObject(scope);
            if (book != null) {
                for (Map.Entry<String, String> entry : book.entrySet()) put(jsBook, entry.getKey(), entry.getValue());
            }
            ScriptableObject.putProperty(scope, "source", jsSource);
            ScriptableObject.putProperty(scope, "book", jsBook);
            ScriptableObject.putProperty(scope, "baseUrl", baseUrl == null ? "" : baseUrl);
            ScriptableObject.putProperty(scope, "base", baseUrl == null ? "" : baseUrl);
            ScriptableObject.putProperty(scope, "key", keyword == null ? "" : keyword);
            ScriptableObject.putProperty(scope, "page", page);
            ScriptableObject.putProperty(scope, "html", html == null ? "" : html);
            ScriptableObject.putProperty(scope, "result", jsValue(cx, scope, base));
            ScriptableObject.putProperty(scope, "java",
                    Context.javaToJS(new LegadoJsApi(source, book, baseUrl, base, html), scope));
            if (source != null && source.jsLib != null && !source.jsLib.trim().isEmpty()) {
                cx.evaluateString(scope, source.jsLib, "legado-jsLib", 1, null);
            }

            Object result = cx.evaluateString(scope, script, "legado-source", 1, null);
            if (result == null || result instanceof org.mozilla.javascript.Undefined) return "";
            // 只声明了 function 却没调用时，Rhino 返回的是函数对象；直接 toString 会把整段
            // 函数源码当成“分类地址”或“搜索地址”，这就是页面里出现 function getU(...) 的原因。
            if (result instanceof org.mozilla.javascript.Function) {
                LegadoTrace.rule("js-function-result", source, script, "script returned function, not value");
                return "";
            }
            // @js 规则经常直接返回 URL、书名、正文等字符串。以前对返回值统一 JSON.stringify，
            // 字符串会被包成 "https://..."（带引号），后续请求和相对地址解析全部失效。
            if (result instanceof CharSequence) return result.toString();
            if (result instanceof Number || result instanceof Boolean) return Context.toString(result);
            ScriptableObject.putProperty(scope, "__legado_result", result);
            Object json = cx.evaluateString(scope,
                    "(function(){try{return JSON.stringify(__legado_result);}catch(e){return null;}})()",
                    "legado-stringify", 1, null);
            String text = Context.toString(json);
            if (text == null || "null".equals(text) || "undefined".equals(text)) {
                text = Context.toString(result);
            }
            return text == null ? "" : text;
        } catch (Throwable e) {
            LegadoTrace.fail("js-eval", source, script, e);
            return "";
        } finally {
            Context.exit();
        }
    }

    private static void put(Scriptable scope, String key, String value) {
        ScriptableObject.putProperty(scope, key, value == null ? "" : value);
    }

    /**
     * Legado 的 @js 规则里 result 通常是上一条规则得到的 HTML 字符串；JSON 书源则直接是对象。
     * 这里把 Jsoup 节点转成 outerHtml，把 JSON 解析成 JS 对象，避免脚本访问 result.xxx 时全是 undefined。
     */
    private static Object jsValue(Context cx, Scriptable scope, Object base) {
        if (base == null) return "";
        if (base instanceof org.jsoup.nodes.Element) return ((org.jsoup.nodes.Element) base).outerHtml();
        if (base instanceof org.jsoup.nodes.Document) return ((org.jsoup.nodes.Document) base).outerHtml();
        if (base instanceof com.google.gson.JsonElement) {
            String json = base.toString();
            try {
                return cx.evaluateString(scope, "(" + json + ")", "legado-js-base", 1, null);
            } catch (Throwable ignore) {
                return json;
            }
        }
        // JSONPath 的 getElements 返回的是 List<JsonElement>。若原样 String.valueOf，
        // 脚本里的 result 会变成一段 JSON 字符串，Legado 里的 result 应当是数组对象。
        if (base instanceof java.util.List) {
            java.util.List<?> list = (java.util.List<?>) base;
            if (!list.isEmpty() && list.get(0) instanceof com.google.gson.JsonElement) {
                String json = new com.google.gson.Gson().toJson(list);
                try {
                    return cx.evaluateString(scope, "(" + json + ")", "legado-js-list", 1, null);
                } catch (Throwable ignore) {
                    return json;
                }
            }
        }
        if (base instanceof String) return base;
        return String.valueOf(base);
    }

    private static final class SafeShutter implements ClassShutter {
        @Override
        public boolean visibleToScripts(String fullClassName) {
            if (fullClassName == null) return false;
            if (fullClassName.equals(LegadoJsApi.class.getName())) return true;
            if (fullClassName.startsWith("java.lang.")) {
                return !fullClassName.startsWith("java.lang.reflect.")
                        && !fullClassName.equals("java.lang.Runtime")
                        && !fullClassName.equals("java.lang.ProcessBuilder")
                        && !fullClassName.equals("java.lang.Class")
                        && !fullClassName.equals("java.lang.ClassLoader");
            }
            if (fullClassName.startsWith("java.util.")) return true;
            if (fullClassName.equals("org.jsoup.nodes.Element")
                    || fullClassName.equals("org.jsoup.nodes.Document")
                    || fullClassName.equals("org.jsoup.select.Elements")) return true;
            if (fullClassName.startsWith("java.text.")) return true;
            if (fullClassName.startsWith("java.math.")) return true;
            if (fullClassName.startsWith("java.time.")) return true;
            if (fullClassName.startsWith("java.security.")) return true;
            if (fullClassName.equals("java.net.URLEncoder")
                    || fullClassName.equals("java.net.URLDecoder")
                    || fullClassName.equals("java.net.URI")
                    || fullClassName.equals("java.net.URL")) return true;
            return false;
        }
    }
}
