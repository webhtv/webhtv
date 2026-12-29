package com.fongmi.android.tv.plugin.hiker;

import android.text.TextUtils;
import android.util.Base64;

import com.github.catvod.crawler.SpiderDebug;
import com.fongmi.hiker.service.parser.CommonParser;

import org.json.JSONObject;

import java.util.concurrent.TimeUnit;

import okhttp3.FormBody;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * 云剪贴板：把一小段文本存到公共剪贴板服务，用一条短口令分享出去。
 *
 * <p>照 hiker 8.83 的 {@code ui/rules/service/*Importer} 实现，不自建服务。海阔里共 10 个，
 * 口令前缀和接口都不一样，这里按服务分派：
 * <ul>
 *   <li>{@code 云6oooole} —— pasteme.tyrantg.com（BailanImporter）：{@code 云6oooole/xxxxxx/<path>}，
 *       把 {@code /xxxxxx/} 换成 {@code /api/getContent/} 后 GET，JSON 的 {@code data} 是原文；
 *       上传 POST {@code /api/create}，{@code data.path} 拼回口令。</li>
 *   <li>{@code 云2oooole} —— netcut.cn（NetCutImporter）：两种口令，
 *       {@code 云2oooole/apidb/<key>} 走 {@code https://textdb.online/<key>} 取 URL-safe base64；
 *       {@code 云2oooole/p/<noteId>} 走 {@code http://netcut.cn/api/note2/info/?note_id=} 取
 *       JSON 的 {@code data.note_content}。上传 POST {@code https://api.textdb.online/update/}，
 *       表单 {@code key=1r2z<秒级时间戳>&value=<base64>}，返回 {@code data.key} 即口令里的 key。</li>
 *   <li>{@code 云5oooole} —— cmd.im（CmdImporter）：GET 详情页，取 {@code .test_box} 的文本。</li>
 *   <li>{@code 云7oooole} —— note.ms（NotesImporter）：口令里的 {@code /x/y} 抹掉后 GET，取 {@code textarea} 的文本。</li>
 *   <li>{@code 云10oooole} —— hastebin（HastebinImporter）：{@code 云10oooole/share/a/b/<key>}，
 *       换成真站 {@code https://hastebin.com/share/<key>} 后 GET，取 {@code code} 的文本。</li>
 *   <li>{@code 云1oooole} —— pastebin.com（PastebinImporter）：raw 地址直接 GET；
 *       其余按 key 走 {@code api_raw.php}（show_paste）。上传 POST {@code api_post.php}，
 *       响应正文就是 {@code https://pastebin.com/<key>}，换回 {@code 云1oooole/<key>} 即口令。</li>
 *   <li>{@code 云9oooole} —— txtpad.cn（TxtPadImporter）：口令 {@code 云9oooole/a/b/<name>}，
 *       正文是页面脚本填进 {@code textarea} 的，纯 GET 只能拿到空壳，必须用无头 WebView 跑
 *       {@code document.querySelector("textarea").value}（走 {@link HikerWebCapture}）；
 *       上传 POST {@code https://a6.qikekeji.com/txt/data/save/}，{@code txt_name} 就是口令里的 name。</li>
 * </ul>
 * 还没做的：{@code pasteme.cn} / {@code paste.yuchen.tech} / {@code paste.ubuntu.com}，
 * 上传走 HTTP/2 伪头帧、解析侧还依赖各自的 {@code ?json=true} 形态，待单独核对。
 * 请求头沿用海阔的做法：带 {@code referer} 与空 {@code cookie}。
 */
public final class HikerCloudPaste {

    private static final String TAG = "hiker";

    // ---------------------------------------------------------------- 云6：BailanImporter
    private static final String BAILAN = "云6oooole";
    private static final String BAILAN_HOST = "https://pasteme.tyrantg.com";
    /** 口令里固定的一段，服务端就是这么设计的。 */
    private static final String BAILAN_TAG = "/xxxxxx/";
    private static final String BAILAN_GET = "/api/getContent/";

    // ---------------------------------------------------------------- 云2：NetCutImporter
    private static final String NETCUT = "云2oooole";
    private static final String NETCUT_HOST = "https://netcut.cn";
    /** 取内容（文本库）走这个域名，后面直接接 key。 */
    private static final String TEXTDB = "https://textdb.online/";
    /** 上传接口，表单参数 key/value。 */
    private static final String TEXTDB_API = "https://api.textdb.online/update/";
    /** 取笔记正文的接口，后面接 note_id。 */
    private static final String NETCUT_API = "http://netcut.cn/api/note2/info/?note_id=";
    /** 上传时 key 的前缀，海阔写死的。 */
    private static final String NETCUT_KEY = "1r2z";

    // ---------------------------------------------------------------- 云5：CmdImporter
    private static final String CMD = "云5oooole";
    private static final String CMD_HOST = "https://cmd.im";
    /** 正文页里正文的选择器（hiker 的 parseDomForUrl 规则）。 */
    private static final String CMD_DOM = ".test_box&&Text";

    // ---------------------------------------------------------------- 云7：NotesImporter
    private static final String NOTES = "云7oooole";
    private static final String NOTES_HOST = "https://note.ms/";
    /** 口令里占位的一段，取内容时要抹掉。 */
    private static final String NOTES_SLOT = "/x/y";
    private static final String NOTES_DOM = "textarea&&Text";

    // ---------------------------------------------------------------- 云10：HastebinImporter
    private static final String HASTE = "云10oooole";
    /** 海阔用的马甲域名，真站是 hastebin.com。 */
    private static final String HASTE_HOST = "https://hassdtebin.com";
    private static final String HASTE_PATH = "/share/a/b/";
    private static final String HASTE_REAL = "https://hastebin.com/share/";
    private static final String HASTE_DOM = "code&&Text";

    // ---------------------------------------------------------------- 云1：PastebinImporter
    private static final String PASTE = "云1oooole";
    private static final String PASTE_HOST = "https://pastebin.com";
    /** 直接给 raw 地址时就是纯文本，GET 即得。 */
    private static final String PASTE_RAW = "https://pastebin.com/raw/";
    /** 非 raw 的口令要走官方 api_raw 取正文。 */
    private static final String PASTE_RAW_API = "https://pastebin.com/api/api_raw.php";
    private static final String PASTE_POST_API = "https://pastebin.com/api/api_post.php";
    /** 海阔写死的开发者/用户 key，口令能互认全靠它。 */
    private static final String PASTE_DEV_KEY = "Qs2VjmfmU1Qz-SGdXpUV6fRPquPzR0js";
    private static final String PASTE_USER_KEY = "c02545bd6fcfc9dcb82b36cd8ac7be61";

    // ---------------------------------------------------------------- 云9：TxtPadImporter
    private static final String TXTPAD = "云9oooole";
    /** 页面真站：口令里的马甲域名要换回它才能打开。 */
    private static final String TXTPAD_HOST = "https://txtpad.cn";
    private static final String TXTPAD_MASK = "https://txtpbbd.cn";
    /** 口令里对外的一段路径，打开页面时要抹成根路径。 */
    private static final String TXTPAD_TAG = "/a/b/";
    /** 正文由页面脚本填进 textarea，纯 GET 拿不到，只能在 WebView 里读。 */
    private static final String TXTPAD_SCRIPT = "document.querySelector(\"textarea\").value";
    /** 上传接口，表单 txt_content / txt_name / password / v_id。 */
    private static final String TXTPAD_SAVE = "https://a6.qikekeji.com/txt/data/save/";

    private static final MediaType JSON_TYPE = MediaType.get("application/json; charset=utf-8");

    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .build();

    private HikerCloudPaste() {
    }

    /** 这条文本是不是云剪贴板口令（整段里任意一行认得出就算：海阔导出还会再跟一行「小程序：xxx」）。 */
    public static boolean canParse(String text) {
        return !firstCode(text).isEmpty();
    }

    private static boolean matchesAny(String value) {
        return isBailan(value) || isNetcut(value) || isCmd(value) || isNotes(value) || isHaste(value)
                || isPaste(value) || isTxtpad(value);
    }

    /**
     * 从整段文本里挑出第一行口令。
     *
     * <p>不能只看第一行：海阔导出的分享文本可能口令在前、{@code 小程序：xxx} 在后（也可能反过来
     * 夹着别的说明），所以逐行扫，认得出哪行就用哪行。
     */
    private static String firstCode(String text) {
        if (text == null) return "";
        for (String line : text.replace("\r", "").split("\n")) {
            String value = line.trim();
            if (!value.isEmpty() && matchesAny(value)) return value;
        }
        return "";
    }

    /** 口令属于哪个云剪贴板，用于询问用户「要不要联网取内容」时把服务说清楚。 */
    public static String serviceName(String text) {
        String first = firstCode(text);
        if (isBailan(first)) return "云6 pasteme";
        if (isNetcut(first)) return "云2 netcut";
        if (isPaste(first)) return "云1 pastebin";
        if (isCmd(first)) return "云5 cmd.im";
        if (isNotes(first)) return "云7 note.ms";
        if (isHaste(first)) return "云10 hastebin";
        if (isTxtpad(first)) return "云9 txtpad";
        return "云剪贴板";
    }

    /**
     * 整段文本里的**所有**云口令（按行扫描、去重、保持顺序）。
     *
     * <p>海阔批量分享时一次会贴一串：每条口令后面跟一行「小程序：xxx」。以前整段只认第一条口令，
     * 一次粘 7 个只能导进 1 个 —— 这里把每条都取出来，交给批量导入逐个换回原文。
     */
    public static java.util.List<String> codes(String text) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (text == null) return out;
        for (String line : text.replace("\r", "").split("\n")) {
            String value = line.trim();
            if (value.isEmpty() || !matchesAny(value)) continue;
            if (!out.contains(value)) out.add(value);
        }
        return out;
    }

    /**
     * 批量取回原文：逐条 {@link #fetch(String)}，取不到的只记日志并跳过。
     *
     * @return 成功取到的内容（与 {@link #codes(String)} 同序，失败项不占位）
     */
    public static java.util.List<String> fetchAll(String text) {
        java.util.List<String> contents = new java.util.ArrayList<>();
        java.util.List<String> list = codes(text);
        for (int i = 0; i < list.size(); i++) {
            String code = list.get(i);
            String one = fetch(code);
            if (TextUtils.isEmpty(one)) {
                SpiderDebug.log(TAG, "云剪贴板批量取内容失败 第 %d/%d 条 service=%s len=%d",
                        i + 1, list.size(), serviceName(code), code.length());
                continue;
            }
            contents.add(one);
            SpiderDebug.log(TAG, "云剪贴板批量取内容 第 %d/%d 条 ok service=%s len=%d",
                    i + 1, list.size(), serviceName(code), one.length());
        }
        return contents;
    }

    /**
     * 按口令取回原文。
     *
     * @return 取到的内容；口令不合法、网络失败、服务端没有内容时返回空串
     */
    public static String fetch(String text) {
        String first = firstCode(text);
        if (isBailan(first)) return fetchBailan(first);
        if (isNetcut(first)) return fetchNetcut(first);
        if (isCmd(first)) return fetchDom(first.replace(CMD, CMD_HOST), CMD_DOM, CMD_HOST);
        if (isNotes(first)) return fetchDom(first.replace(NOTES, NOTES_HOST).replace(NOTES_SLOT, ""), NOTES_DOM, NOTES_HOST);
        if (isHaste(first)) return fetchDom(first.replace(HASTE, HASTE_HOST).replace(HASTE_HOST + HASTE_PATH, HASTE_REAL), HASTE_DOM, HASTE_HOST);
        if (isPaste(first)) return fetchPaste(first);
        if (isTxtpad(first)) return fetchTxtpad(first);
        return "";
    }

    /**
     * 把文本存到云剪贴板（用云6，口令最短、最通用）。
     *
     * @param password 可空：非空时口令会带 {@code @密码}
     * @return 口令（形如 {@code 云6oooole/xxxxxx/xxx}）；失败返回空串
     */
    public static String upload(String content, String password) {
        if (TextUtils.isEmpty(content)) return "";
        try {
            JSONObject body = new JSONObject();
            body.put("lang", "plain");
            body.put("content", content);
            if (!TextUtils.isEmpty(password)) body.put("password", password);
            String text = postJson(BAILAN_HOST + "/api/create", body.toString(), BAILAN_HOST);
            JSONObject data = new JSONObject(text).optJSONObject("data");
            String path = data == null ? "" : data.optString("path", "");
            if (TextUtils.isEmpty(path)) {
                SpiderDebug.log(TAG, "云6上传没有返回 path body=%s", brief(text));
                return "";
            }
            String code = (BAILAN_HOST + BAILAN_TAG + path).replace(BAILAN_HOST, BAILAN);
            if (!TextUtils.isEmpty(password)) code = code + "@" + password;
            SpiderDebug.log(TAG, "云6上传 ok len=%d", content.length());
            return code;
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "云6上传异常：%s", e.toString());
            return "";
        }
    }

    // ---------------------------------------------------------------- 云6

    private static boolean isBailan(String first) {
        return !TextUtils.isEmpty(first)
                && (first.startsWith(BAILAN + BAILAN_TAG) || first.startsWith(BAILAN_HOST + BAILAN_TAG));
    }

    private static String fetchBailan(String first) {
        // 「@密码」是口令的一部分，必须原样留在地址上：服务端按它鉴权，
        // 截掉后 GET /api/getContent/<path> 会回 4001 鉴权失败（实测保留 @ 才返回 SUCCESS）。
        String url = first.replace(BAILAN, BAILAN_HOST);
        if (!url.contains(BAILAN_TAG)) return "";
        url = url.replace(BAILAN_TAG, BAILAN_GET);
        String body = get(url, BAILAN_HOST + "/");
        if (TextUtils.isEmpty(body)) return "";
        try {
            String content = new JSONObject(body).optString("data", "");
            SpiderDebug.log(TAG, "云6读取 ok len=%d", content.length());
            return content;
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "云6读取解析失败：%s", e.toString());
            return "";
        }
    }

    // ---------------------------------------------------------------- 云2

    private static boolean isNetcut(String first) {
        if (TextUtils.isEmpty(first)) return false;
        return first.startsWith(NETCUT_HOST + "/p/")
                || first.startsWith("http://netcut.cn/p/")
                || first.startsWith(NETCUT + "/p/")
                || first.startsWith(NETCUT + "/apidb/");
    }

    /**
     * 云2 取内容。两个分支跟海阔一致：
     * {@code /apidb/} 是文本库（URL-safe base64），{@code /p/} 是笔记（JSON 的 note_content）。
     *
     * <p>{@code /p/} 分支海阔在接口报错时会退回 WebView 读 {@code document.querySelector('pre').innerHTML}
     * （{@code executeWebRule}，超时 10s），走的就是这里的 {@link HikerWebCapture#eval}。
     */
    private static String fetchNetcut(String first) {
        try {
            if (first.contains("/apidb/")) {
                String path = first.replace(NETCUT + "/apidb/", "");
                String body = get(TEXTDB + path, NETCUT_HOST);
                String content = decodeSafe(body);
                SpiderDebug.log(TAG, "云2 apidb 读取 len=%d", content.length());
                return content;
            }
            String url = first.replace(NETCUT, NETCUT_HOST).split(" ")[0];
            String[] parts = url.split("/p/");
            if (parts.length != 2) return "";
            String noteId = parts[1];
            String body = postForm(NETCUT_API + noteId, new FormBody.Builder().build(), NETCUT_HOST);
            String content = "";
            if (!TextUtils.isEmpty(body)) {
                JSONObject data = new JSONObject(body).optJSONObject("data");
                content = data == null ? "" : data.optString("note_content", "");
            }
            if (TextUtils.isEmpty(content)) {
                // 接口没给出正文（报错 / 返回体里没有 note_content）：照海阔 executeWebRule 退页面直接读
                // 海阔这一步给的 timeout 是 10000，也没有带 referer，这里照原样
                SpiderDebug.log(TAG, "云2 note 接口没给正文，改用无头页面读取 url=%s", url);
                content = HikerWebCapture.eval(url, null, null, 10000,
                        "document.querySelector('pre').innerHTML", 250);
            }
            SpiderDebug.log(TAG, "云2 note 读取 len=%d", content.length());
            return content;
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "云2读取异常：%s", e.toString());
            return "";
        }
    }

    /**
     * 云2 上传：POST 表单 {@code key=1r2z<秒级时间戳>&value=<URL-safe base64>}，
     * 成功后 {@code data.key} 就是口令里的 key（海阔的 shareSync 同此）。
     */
    public static String uploadNetcut(String content) {
        if (TextUtils.isEmpty(content)) return "";
        try {
            String key = NETCUT_KEY + (System.currentTimeMillis() / 1000);
            FormBody body = new FormBody.Builder()
                    .add("key", key)
                    .add("value", encodeSafe(content))
                    .build();
            String text = postForm(TEXTDB_API, body, NETCUT_HOST);
            JSONObject json = new JSONObject(text);
            if (json.optInt("status", 0) != 1) {
                SpiderDebug.log(TAG, "云2上传失败 body=%s", brief(text));
                return "";
            }
            JSONObject data = json.optJSONObject("data");
            String path = data == null ? "" : data.optString("key", "");
            if (TextUtils.isEmpty(path)) return "";
            SpiderDebug.log(TAG, "云2上传 ok len=%d", content.length());
            return NETCUT + "/apidb/" + path;
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "云2上传异常：%s", e.toString());
            return "";
        }
    }

    // ---------------------------------------------------------------- 云5 / 云7 / 云10：网页抓取型

    private static boolean isCmd(String first) {
        return !TextUtils.isEmpty(first) && (first.startsWith(CMD_HOST + "/") || first.startsWith(CMD));
    }

    private static boolean isNotes(String first) {
        return !TextUtils.isEmpty(first) && (first.startsWith(NOTES_HOST) || first.startsWith(NOTES));
    }

    private static boolean isHaste(String first) {
        return !TextUtils.isEmpty(first)
                && (first.startsWith(HASTE_HOST + HASTE_PATH) || first.startsWith(HASTE + HASTE_PATH));
    }

    /** 这三家都是「打开详情页 → 用选择器取文本」，和海阔 parseDomForUrl 走同一条路。 */    private static String fetchDom(String url, String rule, String referer) {
        String html = get(url, referer);
        if (TextUtils.isEmpty(html)) return "";
        String text = CommonParser.parseDomForUrl(html, rule, "");
        SpiderDebug.log(TAG, "云剪贴板页面解析 %s url=%s len=%d", rule, url, text == null ? 0 : text.length());
        return text == null ? "" : text;
    }

    // ---------------------------------------------------------------- 云1：pastebin

    private static boolean isPaste(String first) {
        return !TextUtils.isEmpty(first) && (first.startsWith(PASTE_HOST + "/") || first.startsWith(PASTE));
    }

    /**
     * 云1 取内容，与海阔 parse 的两个分支一致：
     * raw 地址直接 GET 拿纯文本；其余按 key 走 {@code api_raw.php}（api_option=show_paste）。
     */
    private static String fetchPaste(String first) {
        String url = first.replace(PASTE, PASTE_HOST);
        if (url.startsWith(PASTE_RAW)) {
            String text = get(url, PASTE_HOST);
            SpiderDebug.log(TAG, "云1 raw 读取 len=%d", text.length());
            return text;
        }
        FormBody body = new FormBody.Builder()
                .add("api_dev_key", PASTE_DEV_KEY)
                .add("api_user_key", PASTE_USER_KEY)
                .add("api_paste_key", url.replace(PASTE_HOST + "/", ""))
                .add("api_option", "show_paste")
                .build();
        String text = postForm(PASTE_RAW_API, body, PASTE_HOST);
        SpiderDebug.log(TAG, "云1 api 读取 len=%d", text.length());
        return text;
    }

    /**
     * 云1 上传：POST {@code api_post.php}，响应正文本身就是 {@code https://pastebin.com/<key>}，
     * 把它换回 {@code 云1oooole/<key>} 就是口令（海阔 share 的回调同此，只有 "Bad API" 开头才算失败）。
     */
    public static String uploadPaste(String content, String title) {
        if (TextUtils.isEmpty(content)) return "";
        try {
            FormBody body = new FormBody.Builder()
                    .add("api_dev_key", PASTE_DEV_KEY)
                    .add("api_user_key", PASTE_USER_KEY)
                    .add("api_paste_code", content)
                    .add("api_paste_private", "0")
                    .add("api_paste_expire_date", "N")
                    .add("api_paste_name", TextUtils.isEmpty(title) ? "海阔小程序" : title)
                    .add("api_paste_format", "javascript")
                    .add("api_option", "paste")
                    .build();
            String text = postForm(PASTE_POST_API, body, PASTE_HOST);
            if (TextUtils.isEmpty(text) || text.startsWith("Bad API")) {
                SpiderDebug.log(TAG, "云1上传失败 body=%s", brief(text));
                return "";
            }
            String code = text.trim().replace(PASTE_HOST, PASTE);
            SpiderDebug.log(TAG, "云1上传 ok len=%d", content.length());
            return code;
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "云1上传异常：%s", e.toString());
            return "";
        }
    }

    // ---------------------------------------------------------------- 云9：txtpad

    private static boolean isTxtpad(String first) {
        if (TextUtils.isEmpty(first)) return false;
        return first.startsWith(TXTPAD_HOST + "/") || first.startsWith(TXTPAD_MASK + "/")
                || first.startsWith(TXTPAD + TXTPAD_TAG) || first.startsWith(TXTPAD);
    }

    /**
     * 云9 取内容，与海阔 parseSync 同一条路：口令换成马甲域名 → 取首行 → 换回真站域名 → 抹掉 {@code /a/b/}，
     * 然后在 WebView 里读 {@code textarea.value}（页面脚本填的正文，纯 HTTP 拿不到）。
     */
    private static String fetchTxtpad(String first) {
        String url = first.replace(TXTPAD, TXTPAD_MASK).split("\n")[0].trim();
        url = url.replace(TXTPAD_MASK, TXTPAD_HOST).replace(TXTPAD_TAG, "/");
        // 走项目里已有的无窗口 WebView 通道（HikerWebCapture 就是海阔 fetchCodeByWebView 的宿主实现），
        // 它会等页面渲染完再反复执行脚本直到拿到非空结果，不必自己再写一套。
        // 海阔这一步只传 checkJs、不带任何请求头，这里同样不带头。
        String text = HikerWebCapture.eval(url, null, null, 15000, TXTPAD_SCRIPT, 250);
        SpiderDebug.log(TAG, "云9读取 len=%d url=%s", text.length(), url);
        return text;
    }

    /**
     * 云9 上传：POST 表单
     * {@code txt_content=[{"title":"内容前 11 字","content":"全文"}]}、{@code txt_name=<HHMMdd+2位随机>}、
     * {@code password}/{@code v_id} 留空，带 {@code Referer: https://txtpad.cn/} 与 PC UA；
     * 口令就是 {@code https://txtpbbd.cn/a/b/<txt_name>} 换回 {@code 云9oooole}。
     */
    public static String uploadTxtpad(String content) {
        if (TextUtils.isEmpty(content)) return "";
        try {
            String name = stampName();
            JSONObject item = new JSONObject();
            // 海阔是 substring(0, 11)，内容不足 11 字会越界抛异常；这里取长度上限，短内容也能正常上传
            item.put("title", content.substring(0, Math.min(11, content.length())));
            item.put("content", content);
            String json = new org.json.JSONArray().put(item).toString();
            FormBody body = new FormBody.Builder()
                    .add("txt_content", json)
                    .add("txt_name", name)
                    .add("password", "")
                    .add("v_id", "")
                    .build();
            String text = postForm(TXTPAD_SAVE, body, TXTPAD_HOST + "/",
                    com.fongmi.hiker.constants.UAEnum.PC.getContent());
            if (TextUtils.isEmpty(text)) {
                SpiderDebug.log(TAG, "云9上传失败 name=%s", name);
                return "";
            }
            String code = (TXTPAD_MASK + TXTPAD_TAG + name).replace(TXTPAD_MASK, TXTPAD);
            SpiderDebug.log(TAG, "云9上传 ok len=%d name=%s", content.length(), name);
            return code;
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "云9上传异常：%s", e.toString());
            return "";
        }
    }

    /** 海阔 {@code TimeUtil.formatTime(now,"HHMMdd") + StringUtil.genRandomPwd(2, true)}。 */
    private static String stampName() {
        String stamp = new java.text.SimpleDateFormat("HHMMdd", java.util.Locale.US).format(new java.util.Date());
        int random = 10 + java.util.concurrent.ThreadLocalRandom.current().nextInt(90);
        return stamp + random;
    }

    // ---------------------------------------------------------------- 公共

    private static String get(String url, String referer) {
        try {
            Request request = new Request.Builder()
                    .url(url)
                    .header("referer", hostOf(referer))
                    .header("cookie", "")
                    .get()
                    .build();
            try (Response response = CLIENT.newCall(request).execute()) {
                String body = response.body() == null ? "" : response.body().string();
                if (!response.isSuccessful()) {
                    SpiderDebug.log(TAG, "云剪贴板读取失败 code=%d url=%s", response.code(), url);
                    return "";
                }
                return body;
            }
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "云剪贴板读取异常：%s", e.toString());
            return "";
        }
    }

    private static String postJson(String url, String body, String referer) {
        return postForm(url, RequestBody.create(body, JSON_TYPE), referer);
    }

    private static String postForm(String url, RequestBody body, String referer) {
        return postForm(url, body, referer, null);
    }

    /** 带 UA 的重载：云9 上传要求 PC UA，与 referer 一起照海阔写明。 */
    private static String postForm(String url, RequestBody body, String referer, String userAgent) {
        try {
            Request.Builder builder = new Request.Builder()
                    .url(url)
                    .header("referer", hostOf(referer))
                    .header("cookie", "");
            if (!TextUtils.isEmpty(userAgent)) builder.header("User-Agent", userAgent);
            Request request = builder.post(body).build();
            try (Response response = CLIENT.newCall(request).execute()) {
                String text = response.body() == null ? "" : response.body().string();
                if (!response.isSuccessful()) {
                    SpiderDebug.log(TAG, "云剪贴板提交失败 code=%d url=%s", response.code(), url);
                    return "";
                }
                return text;
            }
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "云剪贴板提交异常：%s", e.toString());
            return "";
        }
    }

    /** referer 只要 host 那一层，和 hiker 发的 {@code https://host/} 一致。 */
    private static String hostOf(String host) {
        if (TextUtils.isEmpty(host)) return "";
        return host.endsWith("/") ? host : host + "/";
    }

    /** hiker 的 {@code toSafeBase64}：URL_SAFE 且不换行（Base64.NO_WRAP | URL_SAFE）。 */
    private static String encodeSafe(String text) {
        return Base64.encodeToString(text.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                Base64.NO_WRAP | Base64.URL_SAFE);
    }

    /** hiker 的 {@code fromSafeBase64}：解不出来就是内容不对，返回空而不是把 base64 当原文塞回去。 */
    private static String decodeSafe(String text) {
        if (TextUtils.isEmpty(text)) return "";
        try {
            byte[] raw = Base64.decode(text, Base64.NO_WRAP | Base64.URL_SAFE);
            return raw == null ? "" : new String(raw, java.nio.charset.StandardCharsets.UTF_8);
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "云2 文本库内容不是合法 base64：%s", e.toString());
            return "";
        }
    }

    /** 海阔只认第一行（口令后面可能跟一段说明文字）。 */
    private static String brief(String text) {
        if (text == null) return "";
        return text.length() > 120 ? text.substring(0, 120) + "…" : text;
    }
}
