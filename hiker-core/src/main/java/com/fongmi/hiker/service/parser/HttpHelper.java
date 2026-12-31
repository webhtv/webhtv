package com.fongmi.hiker.service.parser;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import com.fongmi.hiker.compat.HikerLog;
import com.fongmi.hiker.utils.StringUtil;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import okhttp3.Headers;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * hiker 的 JS fetch 后端。
 *
 * <p>原实现基于 okgo，这里换成 webhtv 已在用的 OkHttp，但**选项语义保持原样**：
 * {@code headers/header}、{@code method}（GET/POST/PUT/HEAD）、{@code body}（String 原样 /
 * {@code post} 的对象按本体编成表单、{@code fetch} 的对象转 JSON，
 * 非 PUT/GET/HEAD 时自动升级为 POST）、{@code charset}（从 content-type 的 charset= 或 charst= 取）、
 * {@code redirect}、{@code timeout}、{@code toHex}、{@code inputStream}、{@code withHeaders}、
 * {@code onlyHeaders}、{@code withStatusCode}；hiker:// 等私有协议先交给 {@link RuleFetchDelegate}，
 * 由它返回内容、一个打开的流或 false（{@code inputStream} 时结果本身可能就是流）。
 */
public class HttpHelper {

    public static final ThreadLocal<Map<String, Object>> threadMap = new ThreadLocal<>();

    /**
     * 与 webhtv 自身的网络超时统一（catvod 的 {@code OkHttp.TIMEOUT} 是 30s）。
     * 海阔原实现是 okgo 默认 10s，跨境/弱网源上 10s 常常连不上（api.hclyz.com 就报过
     * 连接 10s 超时），跟着 webhtv 走 30s；规则里显式写了 {@code timeout} 的仍按规则的来。
     *
     * <p>单位是毫秒，和本体一致（本体把 {@code timeout} 直接交给 okhttp 的
     * {@code readTimeout(n, MILLISECONDS)}）。规则里的 {@code timeout: 10000} 就是 10 秒。
     */
    private static final long DEFAULT_TIMEOUT_MILLIS = 30_000L;

    public interface HeadersInterceptor {
        /** 返回 false 表示已拦截：不再读 body。 */
        boolean intercept(Map<String, List<String>> headers);
    }

    public interface RuleFetchDelegate {
        /**
         * 处理私有协议/本地文件。返回 String 或 InputStream 即最终结果，返回 false 表示「不是我的，正常发请求」。
         *
         * <p>{@code inputStream} 对应本体 {@code fetch(url, {inputStream:true})}：本体把
         * {@code fetchByHiker} 的流旗标直接透给这个委托，本地文件分支据此返回
         * {@code FileUtil.fileToInputStream}，而不是把文件读成文本。
         */
        Object fetch(String path, boolean toHex, boolean inputStream);
    }

    public static final class FetchResponse {
        String realUrl;
        Map<String, List<String>> headers;
        int statusCode;
        String error;
        String fetchResult;
    }

    public static String get(String url, Map<String, String> headers) {
        Map<String, Object> options = new HashMap<>();
        options.put("headers", headers);
        return fetch(url, options);
    }

    public static String post(String url, Map<String, String> headers) {
        Map<String, Object> options = new HashMap<>();
        options.put("headers", headers);
        options.put("method", "POST");
        return fetch(url, options);
    }

    @SuppressWarnings("unchecked")
    /**
     * 把链接后缀（方法/编码/头表）并进这次请求的选项里。
     *
     * <p>优先级按海阔的取法：链接里显式写的头（{@code ;{User-Agent@…}}）盖过调用方给的默认头，
     * 但调用方明确给的 {@code method}/{@code body} 不被后缀改写——{@code fetch(url, {method:'POST'})}
     * 是 JS 里主动指定的，语义比地址后缀更强；相反，后缀写 post 时 query 要搬到 body 里。
     */
    private static Map<String, Object> mergeOptions(Map<String, Object> op, com.fongmi.hiker.utils.LinkOptions link) {
        Map<String, Object> merged = op == null ? new HashMap<String, Object>() : new HashMap<String, Object>(op);
        Map<String, String> headers = new LinkedHashMap<>();
        Object existing = merged.containsKey("headers") ? merged.get("headers") : merged.get("header");
        if (existing instanceof Map) {
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) existing).entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null) continue;
                headers.put(String.valueOf(entry.getKey()), String.valueOf(entry.getValue()));
            }
        }
        headers.putAll(link.headers);
        if (!headers.isEmpty()) {
            merged.put("headers", headers);
            merged.remove("header");
        }
        if (link.isPost() && !merged.containsKey("body")) {
            merged.put("method", "POST");
            if (!isEmpty(link.body)) merged.put("body", link.body);
        } else if (link.method != null && !merged.containsKey("method")) {
            merged.put("method", link.method);
        }
        if (link.charset != null && !merged.containsKey("charset")) merged.put("charset", link.charset);
        return merged;
    }

    public static String fetch(String url, Map<String, Object> op) {
        return fetch(url, op, null, (path, toHex, stream) -> false);
    }

    @SuppressWarnings("unchecked")
    /**
     * 同一站点两次请求的最小间隔。海阔原实现没有节流，规则一被宿主多线程跑起来就会连发
     * （实测翻页时 30 秒内打了 11 个页面请求，之后就被站点按 IP 断连）；这里给每个 host 兜一个
     * 最小间隔，把突发抹平。
     *
     * <p>降到 150ms：一次取址要串行连发 token/list/歌曲地址/歌词 4~6 个同域请求，400ms 的间隔
     * 光排队就白等 2 秒（海阔本体同一段 10 秒内跑完）。150ms 仍足以把翻页突发拉开。</p>
     */
    private static final long SITE_MIN_GAP_MS = 150L;
    /** 排队上限：并发请求多时不让某个请求等到天荒地老，超过就按上限等，剩下的靠调用方超时兜。 */
    private static final long MAX_THROTTLE_WAIT_MS = 1500L;
    private static final java.util.concurrent.ConcurrentHashMap<String, Long> LAST_HOST_FETCH = new java.util.concurrent.ConcurrentHashMap<>();

    private static String hostOf(String url) {
        if (isEmpty(url)) return null;
        try {
            String host = java.net.URI.create(url).getHost();
            return host == null ? null : host.toLowerCase();
        } catch (Throwable e) {
            return null;
        }
    }

    private static void throttle(String url) {
        String host = hostOf(url);
        if (host == null) return;
        long wait;
        synchronized (LAST_HOST_FETCH) {
            Long last = LAST_HOST_FETCH.get(host);
            long now = System.currentTimeMillis();
            wait = last == null ? 0 : SITE_MIN_GAP_MS - (now - last);
            if (wait < 0) wait = 0;
            // 先把这个 host 的下一个可发时刻预定下来，睡眠放到锁外面：
            // 并发线程（分类翻页是多线程的）也能排成间隔均匀的队，而不是同时醒来一起打。
            LAST_HOST_FETCH.put(host, now + wait);
        }
        if (wait > MAX_THROTTLE_WAIT_MS) wait = MAX_THROTTLE_WAIT_MS;
        if (wait > 0) {
            try {
                Thread.sleep(wait);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** 文本口径的 {@link #fetchObject}：非文本结果（{@code inputStream:true} 拿到的流）给空串。 */
    public static String fetch(String url, Map<String, Object> op, HeadersInterceptor headersInterceptor, RuleFetchDelegate ruleFetchDelegate) {
        return text(fetchObject(url, op, headersInterceptor, ruleFetchDelegate));
    }

    private static String text(Object result) {
        return result instanceof String ? (String) result : "";
    }

    /**
     * 与本体 {@code JSEngine.fetch} 同一口径的入口：结果可能是 String，也可能是一个打开的
     * InputStream（{@code options.inputStream == true}）。本体对 {@code hiker://} 委托与 http 响应
     * 都走这条路，所以调用方必须能接住流，而不能再无条件转成文本。
     */
    public static Object fetchObject(String url, Map<String, Object> op, HeadersInterceptor headersInterceptor, RuleFetchDelegate ruleFetchDelegate) {
        if (isEmpty(url)) return "";
        // 链接后缀：http://x/a?b=1;POST;gbk;{User-Agent@…}
        // 方法、编码、头表都要真的生效，不能当成地址的一部分发出去（见 LinkOptions 说明）。
        com.fongmi.hiker.utils.LinkOptions link = com.fongmi.hiker.utils.LinkOptions.parse(url);
        if (link.hasOptions) {
            url = link.url;
            op = mergeOptions(op, link);
        } else if (url.indexOf('{') < 0) {
            // 没有后缀时也要还原冲突字符：手册的例子就是
            // http://qxkkk.cn/movie.php?m=/fyclass/list.php？？rank=fyyear&page=fypage
            // —— 参数值里要带一个真问号，只能写成全角「？？」。海阔在 HttpParser.get 里统一还原。
            // 带 { … } 的不动：那是头表，头表内部的分号由 getHeaders 自己还原。
            url = com.fongmi.hiker.utils.StringUtil.decodeConflictStr(url);
        }
        throttle(url);
        long start = System.currentTimeMillis();
        try {
            Map<String, String> headerMap = null;
            boolean withHeaders = false;
            boolean withStatusCode = false;
            boolean redirect = true;
            boolean toHex = false;
            boolean inputStream = false;
            boolean onlyHeaders = false;
            boolean followRedirect = true;
            long timeoutMillis = -1;
            String charset = null;
            String method = "GET";
            String body = null;
            boolean formEncoded = false;

            if (op != null) {
                headerMap = (Map<String, String>) op.get("headers");
                if (headerMap == null) headerMap = (Map<String, String>) op.get("header");
                withHeaders = readBool(op, "withHeaders", false);
                onlyHeaders = readBool(op, "onlyHeaders", false);
                withStatusCode = readBool(op, "withStatusCode", false);
                redirect = readBool(op, "redirect", true);
                toHex = readBool(op, "toHex", false);
                // 本体 HttpHelper：toHex 与 inputStream 是两个独立开关（tryGetBool(map,"inputStream",false)）。
                inputStream = readBool(op, "inputStream", false);
                // 本体把 timeout 当毫秒直接交给 okhttp。这里直接按数字取，不再「先转成文本再 parseInt」：
                // JS 的 10000 到 Java 是 Double，转文本会变成 "10000.0"，parseInt 抛异常后选项被静默忽略。
                Object timeoutOption = op.get("timeout");
                if (timeoutOption != null) {
                    double raw = -1;
                    if (timeoutOption instanceof Number) {
                        raw = ((Number) timeoutOption).doubleValue();
                    } else {
                        try {
                            raw = Double.parseDouble(String.valueOf(timeoutOption).trim());
                        } catch (Exception ignored) {
                        }
                    }
                    if (raw > 0) timeoutMillis = Math.round(raw);
                }
            }
            if (onlyHeaders) withHeaders = true;

            // hiker:// 等私有协议：交给调用方的委托，返回 String（内容）或 InputStream（流）即最终结果
            Object hiker = ruleFetchDelegate == null ? false : ruleFetchDelegate.fetch(url, toHex, inputStream);
            if (hiker instanceof String) return hiker;
            if (hiker instanceof InputStream) return hiker;

            if (op != null) {
                if (headerMap != null) {
                    String contentType = firstNotEmpty(headerMap.get("content-type"), headerMap.get("Content-Type"), headerMap.get("Content-type"));
                    if (!isEmpty(contentType)) {
                        String[] parts = contentType.split("charset=");
                        if (parts.length > 1) charset = parts[1].trim();
                        else {
                            // hiker 历史拼写错误 charst= 也要认
                            String[] legacy = contentType.split("charst=");
                            if (legacy.length > 1) charset = legacy[1].trim();
                        }
                    }
                    if (headerMap.containsKey("body")) body = headerMap.get("body");
                }
                Object m = op.get("method");
                if (m instanceof String) method = (String) m;
                Object b = op.get("body");
                if (b instanceof String) {
                    body = (String) b;
                    if (Boolean.TRUE.equals(op.get("bodyFormEncoded"))) formEncoded = true;
                } else if (b != null) {
                    if (!"PUT".equalsIgnoreCase(method) && !"GET".equalsIgnoreCase(method) && !"HEAD".equalsIgnoreCase(method)) method = "POST";
                    body = bodyJson(b);
                }
            }

            String contentType = headerMap == null ? null : firstNotEmpty(headerMap.get("content-type"), headerMap.get("Content-Type"), headerMap.get("Content-type"));
            if (isEmpty(charset) && op != null) {
                // 链接后缀里的编码段（…;get;gbk;{…}）。content-type 没写 charset 的站点全靠它，
                // 少了这一段 GBK 页面会被当成 UTF-8 解出满屏乱码，DOM 规则再准也取不到东西。
                Object cs = op.get("charset");
                if (cs instanceof String) charset = (String) cs;
            }
            Request.Builder builder = new Request.Builder().url(fixUrl(url));
            Headers.Builder hb = new Headers.Builder();
            if (headerMap != null) {
                for (Map.Entry<String, String> entry : headerMap.entrySet()) {
                    if (entry.getKey() == null || entry.getValue() == null) continue;
                    if ("body".equalsIgnoreCase(entry.getKey())) continue;
                    try {
                        hb.add(entry.getKey(), entry.getValue());
                    } catch (Exception ignored) {
                    }
                }
            }
            builder.headers(hb.build());

            RequestBody requestBody = null;
            if ("HEAD".equalsIgnoreCase(method)) {
                withHeaders = true;
            }
            if ("POST".equalsIgnoreCase(method) || "PUT".equalsIgnoreCase(method)) {
                requestBody = formEncoded
                        ? RequestBody.create(body.getBytes(safeCharset(charset) == null ? StandardCharsets.UTF_8 : safeCharset(charset)),
                                MediaType.parse("application/x-www-form-urlencoded"))
                        : buildBody(body, contentType, charset);
            }
            builder.method(method == null ? "GET" : method.toUpperCase(), requestBody);

            OkHttpClient client = client(followRedirect && redirect, timeoutMillis);
            Request request = builder.build();
            // 海阔原实现是 10s 超时 + 不重试（okgo retryCount(0)）。实测弱网/跨境源经常第一次
            // 卡在 TCP 连接超时、再点一次就好，所以只对无副作用的 GET 多发一次，POST/PUT 不动。
            boolean retryable = !("POST".equalsIgnoreCase(method) || "PUT".equalsIgnoreCase(method));
            int attempts = retryable ? 2 : 1;
            IOException lastError = null;
            for (int attempt = 1; attempt <= attempts; attempt++) {
                long headerMs = 0;
                long bodyMs = 0;
                long attemptStart = System.currentTimeMillis();
                Response response = null;
                boolean keepOpen = false;
                try {
                    response = client.newCall(request).execute();
                    headerMs = System.currentTimeMillis() - attemptStart;
                    FetchResponse fetchResponse = new FetchResponse();
                    fetchResponse.realUrl = response.request().url().toString();
                    fetchResponse.statusCode = response.code();
                    fetchResponse.headers = response.headers().toMultimap();
                    boolean blocked = false;
                    if (headersInterceptor != null) blocked = !headersInterceptor.intercept(fetchResponse.headers);
                    if (inputStream && !onlyHeaders && !blocked) {
                        // 与本体一致：{inputStream:true} 交给调用方一个流（response.body().byteStream()），
                        // 不在这里读成文本。流还没被读完，response 就不能关——包装成
                        // ResponseStream，由规则 closeMe 关流时连带关掉连接，否则连接池会被占死。
                        ResponseBody responseBody = response.body();
                        if (responseBody == null) return "";
                        InputStream stream = new ResponseStream(responseBody.byteStream(), response);
                        keepOpen = true;
                        HikerLog.d("fetch 返回流（inputStream）：%dms %s", System.currentTimeMillis() - start, url);
                        if (withHeaders || withStatusCode) {
                            // 本体这一分支返回的是把流塞进 body 的 JSON 对象（不转文本），照抄；
                            // 规则同时要头又要流的情况极少，能用头就行。
                            JSONObject json = new JSONObject();
                            json.put("body", stream);
                            json.put("headers", fetchResponse.headers);
                            json.put("url", fetchResponse.realUrl);
                            json.put("statusCode", fetchResponse.statusCode);
                            json.put("error", fetchResponse.error);
                            return json;
                        }
                        return stream;
                    }
                    if (!onlyHeaders && !blocked) {
                        ResponseBody responseBody = response.body();
                        if (responseBody != null) {
                            byte[] bytes = responseBody.bytes();
                            bodyMs = System.currentTimeMillis() - attemptStart - headerMs;
                            fetchResponse.fetchResult = toHex ? bytesToHex(bytes) : decode(bytes, charset);
                        }
                    }
                    if (withHeaders || withStatusCode) {
                        JSONObject json = new JSONObject();
                        json.put("body", fetchResponse.fetchResult);
                        json.put("headers", fetchResponse.headers);
                        json.put("url", fetchResponse.realUrl);
                        json.put("statusCode", fetchResponse.statusCode);
                        json.put("error", fetchResponse.error);
                        return json.toJSONString();
                    }
                    // 分阶段耗时：响应头到手（含 DNS/建连/TLS/等首字节）与读正文分开记。
                    // 慢在「头」和慢在「正文」的处置完全不同，只有这一行能区分，别再猜。
                    HikerLog.d("fetch 用时 %dms（响应头 %dms + 正文 %dms + 第%d次）：%s",
                            System.currentTimeMillis() - start, headerMs, bodyMs, attempt, url);
                    // 带 body 的请求（规则里的 API 型接口）失败时最常见的形态是「服务端回了一个
                    // 参数错误/空 data 的 JSON，脚本再去取 list 就是 null」。只记耗时看不出我们
                    // 到底发了什么、拿回了什么，这类站点就没法定位。这里把请求体和响应头一段打出来。
                    if (body != null && !body.isEmpty()) {
                        HikerLog.d("fetch POST %s → code=%d 请求体=%s 响应=%s", url, fetchResponse.statusCode,
                                previewText(body, 300), previewText(fetchResponse.fetchResult, 400));
                    }
                    return fetchResponse.fetchResult == null ? "" : fetchResponse.fetchResult;
                } catch (IOException e) {
                    lastError = e;
                    // 页面超时后引擎会中断本线程（runPageJs 计时到了就收手）：这时再重试没有意义，
                    // 只会在中断状态上立刻抛 interrupted，把一次超时变成两条失败噪音。
                    if (Thread.currentThread().isInterrupted()) break;
                    if (attempt < attempts) {
                        // 不再 sleep：OkHttp 已开着 retryOnConnectionFailure，断流会在同一次
                        // execute 里自己换连接；这里多睡 300ms 只是白等。
                        HikerLog.w("fetch 连接失败，重试 1 次：%s %s", url, String.valueOf(e.getMessage()));
                    }
                } finally {
                    // 流交出去的那次不能关（关了调用方就读不到数据），其余情况在这里收尾。
                    if (response != null && !keepOpen) response.close();
                }
            }
            HikerLog.e(lastError, "fetch failed url=%s", url);
            return "";
        } catch (Throwable e) {
            HikerLog.e(e);
            return "";
        }
    }

    /**
     * 「JS 数字 → 文本」的统一口径：整数值按整数写，非整数原样。
     *
     * <p>JS 只有一种数字（double），到了 Java 侧 {@code 20} 就是 {@code Double 20.0}。
     * 直接交给序列化/拼接就会写出 {@code 20.0}，而站点普遍按整数收字段，收到 {@code 20.0}
     * 直接判参数错误。这个坑在本仓库已经踩过两次：查询串 {@code page=3.0}（站点当成第 1 页，
     * 表现为翻页翻不动）、JSON body {@code RecordsPage:20.0}（站点回「请稍后再试」，规则只看到空数据）。
     * 所以判据只留这一处，所有把 JS 值写成文本的出口都必须过它。
     *
     * <p>注意：这不是「对齐某个 JSON 库」的问题——本体 JS 引擎同样用 fastjson，
     * fastjson 1.2.83 实测把 {@code Double 20.0} 写成 {@code 20.0}，本体发出去的也是 {@code 20.0}。
     * 这里按「JS 写 20 就该发 20」的原意归一，是为了不被站点挡下来。
     */
    private static final double MAX_SAFE_INTEGER = 9007199254740992.0;

    /** 是否「整数值的浮点」（20.0 是，1.5 不是，NaN/Infinity/超安全整数范围不算）。 */
    private static boolean isIntegral(Number number) {
        double d = number.doubleValue();
        return !Double.isNaN(d) && !Double.isInfinite(d)
                && d == Math.rint(d) && Math.abs(d) < MAX_SAFE_INTEGER;
    }

    /** JS 对象 body → JSON 文本（整数值按整数写，非整数原样）。 */
    static String bodyJson(Object body) {
        return jsonText(body);
    }

    /**
     * 任意 JS 值 → 文本（整数值按整数写，对象/数组按 JSON 写）。
     *
     * <p>这是「JS 值落成文本」的公共出口：往变量表、状态文本里写数字时必须过它。
     * 不过它的后果已经在宿主上现过形：规则 {@code putMyVar("线路", 0)} 存成 {@code "0.0"}，
     * 再拿它当数组下标 {@code lists[getMyVar("线路")]} 就取到 undefined，下一句 {@code .map} 直接
     * 「无法调用 undefined 的方法 map」。
     */
    static String jsonText(Object value) {
        return JSON.toJSONString(normalizeNumbers(value));
    }

    /** 递归复制并把「整数值的浮点」换成整数形态；不改调用方传进来的对象。 */
    static Object normalizeNumbers(Object value) {
        if (value instanceof Map) {
            Map<Object, Object> out = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
                out.put(entry.getKey(), normalizeNumbers(entry.getValue()));
            }
            return out;
        }
        if (value instanceof Collection) {
            List<Object> out = new ArrayList<>(((Collection<?>) value).size());
            for (Object item : (Collection<?>) value) out.add(normalizeNumbers(item));
            return out;
        }
        if (value instanceof Object[]) {
            Object[] source = (Object[]) value;
            List<Object> out = new ArrayList<>(source.length);
            for (Object item : source) out.add(normalizeNumbers(item));
            return out;
        }
        if (value instanceof Number && isIntegral((Number) value)) {
            return Long.valueOf(((Number) value).longValue());
        }
        return value;
    }

    private static RequestBody buildBody(String body, String contentType, String charset) {
        Charset cs = safeCharset(charset);
        if (isEmpty(body)) return RequestBody.create(new byte[0], null);
        if (contentType != null && contentType.contains("application/json")) {
            MediaType type = MediaType.parse(contentType);
            return RequestBody.create(body.getBytes(cs == null ? StandardCharsets.UTF_8 : cs), type);
        }
        if ((body.startsWith("{") && body.endsWith("}")) || (body.startsWith("[") && body.endsWith("]"))) {
            return RequestBody.create(body.getBytes(cs == null ? StandardCharsets.UTF_8 : cs), MediaType.parse("application/json;charset=utf-8"));
        }
        // 表单：a=1&b=2
        // 编码按链接后缀/接口给的 charset（GBK 站点的中文参数得用 GBK 转义），没给才用 UTF-8。
        Charset form = cs == null ? StandardCharsets.UTF_8 : cs;
        StringBuilder sb = new StringBuilder();
        for (String form1 : body.split("&")) {
            int split = form1.indexOf('=');
            if (split <= 0) continue;
            if (sb.length() > 0) sb.append('&');
            sb.append(URLEncoder.encode(form1.substring(0, split), form));
            sb.append('=');
            sb.append(URLEncoder.encode(form1.substring(split + 1), form));
        }
        return RequestBody.create(sb.toString().getBytes(form), MediaType.parse("application/x-www-form-urlencoded"));
    }

    private static String decode(byte[] bytes, String charset) {
        Charset cs = safeCharset(charset);
        if (cs == null) return new String(bytes, StandardCharsets.UTF_8);
        return new String(bytes, cs);
    }

    /** 日志用截断：POST 请求体/响应开头几行足够判断参数和返回结构。 */
    private static String previewText(String text, int max) {
        if (text == null) return "null";
        String one = text.replace("\n", "\\n").replace("\r", "");
        return one.length() <= max ? one : one.substring(0, max) + "…(" + one.length() + ")";
    }

    private static Charset safeCharset(String charset) {
        if (isEmpty(charset)) return null;
        try {
            return Charset.forName(charset.trim().replace("\"", ""));
        } catch (Throwable e) {
            return null;
        }
    }

    private static String fixUrl(String url) {
        return url.startsWith("//") ? "http:" + url : url;
    }

    private static boolean readBool(Map<String, Object> op, String key, boolean def) {
        if (!op.containsKey(key)) return def;
        try {
            return (Boolean) op.get(key);
        } catch (Exception e) {
            return def;
        }
    }

    private static String firstNotEmpty(String... values) {
        for (String v : values) if (!isEmpty(v)) return v;
        return null;
    }

    private static String bytesToHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    /**
     * 连接池全局共享：以前不同 timeout 各建一个 client、各带一个连接池，规则一次取址要连发
     * token → list → 歌曲地址 → 歌词四五个同域请求，等于次次冷 DNS/冷握手。海阔本体是单例
     * okgo client，连接一直复用，这一段是它十秒能跑完、我们几十秒的差距之一。
     */
    private static final okhttp3.ConnectionPool SHARED_POOL =
            new okhttp3.ConnectionPool(8, 5, TimeUnit.MINUTES);
    /** 按「是否跟随跳转 + 超时秒数」缓存 client，别再每次 new。 */
    private static final java.util.concurrent.ConcurrentHashMap<String, OkHttpClient> CLIENTS =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static OkHttpClient client(boolean followRedirect, long timeoutMillis) {
        long timeout = timeoutMillis > 0 ? timeoutMillis : DEFAULT_TIMEOUT_MILLIS;
        String key = (followRedirect ? "r" : "n") + "|" + timeout;
        OkHttpClient cached = CLIENTS.get(key);
        if (cached != null) return cached;
        OkHttpClient client = new OkHttpClient.Builder()
                // 只用 HTTP/1.1：这类片站大多挂在 Cloudflare 后面，ALPN 协商到 h2 后
                // 服务端常不吐数据帧，客户端只能干等到读超时（实测同一地址
                // --http1.1 约 2.9s 拿到 26431 字节，走 h2 则 30 秒零字节、
                // 报 InterruptedIOException: Http2Stream.waitForIo）。禁用 h2 后
                // 抓取耗时和「海阔视界里 1~2 秒」对齐。
                .protocols(java.util.Collections.singletonList(okhttp3.Protocol.HTTP_1_1))
                .connectionPool(SHARED_POOL)
                .followRedirects(followRedirect)
                .followSslRedirects(followRedirect)
                .connectTimeout(timeout, TimeUnit.MILLISECONDS)
                .readTimeout(timeout, TimeUnit.MILLISECONDS)
                .writeTimeout(timeout, TimeUnit.MILLISECONDS)
                // 海阔（okgo 的 OkHttp 3.x）这里是默认的 true：服务端中途断流
                // （日志里 kuwo 的 "unexpected end of stream"）会让 OkHttp 自己换一条连接
                // 再试一次，往往几百毫秒就拿到；我们关掉后是直接判失败、再 sleep + 冷连重来，
                // 一次断流就被放大成几十秒。已发出的 POST 不会被重放，只有连接阶段失败才重试。
                .retryOnConnectionFailure(true)
                .build();
        OkHttpClient previous = CLIENTS.putIfAbsent(key, client);
        return previous == null ? client : previous;
    }

    public static OkHttpClient getNoRedirectHttpClient() {
        return client(false, 0);
    }

    public static void addTagForThread(Object tag) {
        Map<String, Object> map = threadMap.get();
        if (map == null) {
            map = new LinkedHashMap<>();
            threadMap.set(map);
        }
        map.put("tag", tag);
    }

    public static Object getTagFromThread() {
        Map<String, Object> map = threadMap.get();
        return map == null ? null : map.get("tag");
    }

    public static void cancelByTag(Object tag) {
        // OkHttp 侧按 call 取消，这里只清线程标记；JS 规则不依赖真正的取消语义
        Map<String, Object> map = threadMap.get();
        if (map != null) map.remove("tag");
    }

    public static Map<String, Object> generatePostOps(Map<String, Object> op) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (op != null) result.putAll(op);
        Object body = result.get("body");
        if (body != null && !(body instanceof String)) {
            // 对齐本体 HttpHelper.generatePostOps：JS 传进来的对象，本体是 fastjson JSONObject，
            // 走 buildParamStr 编成表单（a=1&b=2）；只有非对象（JSONArray 等）才 JSON.toJSONString。
            // 宿主这边对象同样落在 Map/JSONObject 上，却无条件打了 JSON——实测有站（取流接口）
            // 只认表单，收到 JSON 直接回 400 {"msg":"no sources"}，直播取流整条链路就断在这里。
            if (body instanceof Map || body instanceof JSONObject) {
                result.put("body", formUrlEncode(body));
                // 表单已经编码过，请求层不能再按 & / = 拆一遍（base64 值里本身就带 + / =）
                result.put("bodyFormEncoded", Boolean.TRUE);
                result.put("method", "POST");
                return result;
            }
            result.put("body", bodyJson(body));
        }
        result.put("method", "POST");
        return result;
    }

    /**
     * JS 对象 → 表单文本（x-www-form-urlencoded，键值都做百分号转义）。
     *
     * <p>取值规则与本体 {@code buildParamStr} 一致：字符串按原值，其它类型按 JSON 文本
     * （数字仍走 {@link #normalizeNumbers}，整数值不带 {@code .0}）。
     */
    static String formUrlEncode(Object body) {
        Map<?, ?> map = (Map<?, ?>) body;
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (entry.getKey() == null) continue;
            Object value = entry.getValue();
            String text;
            if (value == null) {
                text = "";
            } else if (value instanceof String) {
                text = (String) value;
            } else if (value instanceof Number && isIntegral((Number) value)) {
                text = String.valueOf(((Number) value).longValue());
            } else if (value instanceof Number) {
                text = String.valueOf(((Number) value).doubleValue());
            } else {
                text = JSON.toJSONString(normalizeNumbers(value));
            }
            if (sb.length() > 0) sb.append('&');
            try {
                sb.append(URLEncoder.encode(String.valueOf(entry.getKey()), "UTF-8"));
                sb.append('=');
                sb.append(URLEncoder.encode(text, "UTF-8"));
            } catch (java.io.UnsupportedEncodingException e) {
                // UTF-8 一定存在，走不到这里
                sb.append(entry.getKey()).append('=').append(text);
            }
        }
        return sb.toString();
    }

    public static String buildParamStr(JSONObject jsonObject) {
        StringBuilder sb = new StringBuilder();
        for (String key : jsonObject.keySet()) {
            if (sb.length() > 0) sb.append('&');
            sb.append(key).append('=').append(paramValue(jsonObject.get(key)));
        }
        return sb.toString();
    }

    /**
     * 参数值的字符串形态。
     *
     * <p>规则里的数字来自 JS，而 JS 只有一种数字（double），到了 Java 侧就是 {@code 3.0}。
     * 直接 {@code getString} 会拼出 {@code page=3.0}，站点只认 {@code page=3}：
     * 实测某个站点对 {@code page=2.0/3.0} 一律返回**第 1 页**，于是原生列表和网页端都表现为
     * 「翻页内容重复、翻不动」。整数值必须按整数输出，带小数的原样保留。
     */
    private static String paramValue(Object value) {
        if (value == null) return "";
        if (value instanceof Number && isIntegral((Number) value)) {
            return String.valueOf(((Number) value).longValue());
        }
        if (value instanceof Number) {
            return String.valueOf(((Number) value).doubleValue());
        }
        return String.valueOf(value);
    }

    public static String arrayToString(String[] list, int fromIndex, String cha) {
        return arrayToString(list, fromIndex, list.length, cha);
    }

    public static String arrayToString(String[] list, int fromIndex, int endIndex, String cha) {
        if (list == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = fromIndex; i < endIndex && i < list.length; i++) {
            if (sb.length() > 0) sb.append(cha);
            sb.append(list[i]);
        }
        return sb.toString();
    }

    public static boolean isEmpty(Collection<?> collection) {
        return collection == null || collection.isEmpty();
    }

    public static boolean isNotEmpty(Collection<?> collection) {
        return !isEmpty(collection);
    }

    public static boolean isEmpty(CharSequence str) {
        return str == null || str.length() == 0;
    }

    public static List<String> newList(String... values) {
        List<String> list = new ArrayList<>();
        for (String v : values) list.add(v);
        return list;
    }

    /**
     * {@code fetch(url,{inputStream:true})} 交出去的流。
     *
     * <p>本体这里是 okgo 的 {@code response.body().byteStream()}，配规则里的 {@code closeMe(...)} 关闭。
     * 我们直接返回 okhttp 的流，但 okhttp 的流只有在 {@code Response} 被关闭时才真正释放连接，
     * 所以把 response 挂在流上：关流就连带关连接（这正是 closeMe 的语义）。规则漏关时，
     * 连接会在下一次同 host 请求重新建，不会永久占住连接池。
     */
    private static final class ResponseStream extends FilterInputStream {
        private Response response;

        ResponseStream(InputStream in, Response response) {
            super(in);
            this.response = response;
        }

        @Override
        public void close() throws IOException {
            try {
                super.close();
            } finally {
                Response r = response;
                response = null;
                if (r != null) r.close();
            }
        }
    }
}
