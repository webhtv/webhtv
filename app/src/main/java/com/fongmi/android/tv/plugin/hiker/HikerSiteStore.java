package com.fongmi.android.tv.plugin.hiker;

import android.text.TextUtils;

import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.hiker.compat.HikerLog;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.utils.Path;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;

/**
 * 海阔视界小程序 → webhtv 站源的仓储层（main 源集，双端共用）。
 *
 * <p>目录约定（一条小程序 = 一个子目录，一个目录里可以有多个规则文件）：
 * <pre>
 * tvbox/hiker/&lt;id&gt;/rule.json     规则原文（hiker 的 29 个字段原样保存，不做改写）
 * tvbox/hiker/&lt;id&gt;/*.js         规则自带的 JS 插件（hiker://files 映射到这里）
 * tvbox/hiker/&lt;id&gt;/*.mjs       hiker 的「模块」文件（require 用）
 * </pre>
 *
 * <p>导入来源三种，都归到同一个目录结构上：
 * ① 文件：单个 .json / .txt，或 hiker 的小程序包（zip，解包后逐条安装）；
 * ② 明文口令（照搬 hiker 的分享串）：{@code [rule://]说明文字￥home_rule￥<内容>}，
 *    内容可能是 JSON、{@code base64://@标题@<base64>}，或 {@code home_rule_url} 的远程链接；
 * ③ 云剪贴板：把口令文本从远端取回来，取回后与②同一套解析（海阔的序号短码走它私有服务，见下方说明）。
 */
public final class HikerSiteStore {

    private static final String TAG = "hiker";
    public static final String DIR = "hiker";
    private static final String T_HOME = "home_rule";
    private static final String T_HOME_V2 = "home_rule_v2";
    private static final String T_HOME_URL = "home_rule_url";
    private static final String MARK = "￥";

    /**
     * 导入时遇到「同名已存在」的询问钩子。
     *
     * <p>没装钩子的调用方（脚本回灌、内部复用）保持原来的直接覆盖；装了钩子就一定先问，
     * 绝不静默覆盖用户已有的那条小程序。返回 {@link #DECIDE_SKIP} 只跳过这一条，
     * 批量导入的后续条目照常继续（由调用方循环保证，不在这里中断）。
     */
    public interface ConflictHandler {
        int DECIDE_OVERWRITE = 0;
        int DECIDE_SKIP = 1;

        /**
         * @param id            即将写入的站点目录名
         * @param title         这次导入的规则标题
         * @param existingTitle 现有那条规则的标题（读不出来时为空串）
         * @return {@link #DECIDE_OVERWRITE} 覆盖，{@link #DECIDE_SKIP} 跳过
         */
        int decide(String id, String title, String existingTitle);
    }

    private static volatile ConflictHandler conflictHandler;

    /** 本次导入的「跳过」条数：全是同名跳过时不能当成「解析失败」报错，调用方据此区分。 */
    private static final java.util.concurrent.atomic.AtomicInteger SKIPPED = new java.util.concurrent.atomic.AtomicInteger();

    public static void setConflictHandler(ConflictHandler handler) {
        conflictHandler = handler;
    }

    /** 开始一次导入前清零；导入结束后读 {@link #skipped()} 拿本次跳过的条数。 */
    public static void resetSkipped() {
        SKIPPED.set(0);
    }

    public static int skipped() {
        return SKIPPED.get();
    }

    private HikerSiteStore() {
    }

    /**
     * 把 hiker-core 的引擎日志接到 app 自己的调试日志上（同一条链路、同一个开关），
     * 免得排查时要在 app 调试日志和 logcat 两处来回比时间。
     */
    private static void installLogSink() {
        HikerLog.setSink((level, message) -> {
            if (message == null) return;
            SpiderDebug.log(TAG, "%s %s", level, message);
        });
    }

    public static File root() {
        return new File(Path.root(), "tvbox/" + DIR);
    }

    /** 站点清单：只认有 rule.json 的子目录，标题取 title，缺省用目录名。 */
    public static List<Site> sites() {
        installLogSink();
        // 站点清单一扫出来规则就可能被解析，宿主桥必须先就位：spider 实例是懒创建的，
        // 谁先跑到解析都不该出现「规则级 storage 静默失效」的窗口。
        installHost(com.fongmi.android.tv.App.get());
        List<Site> result = new ArrayList<>();
        if (!Setting.isHikerSitesEnabled()) return result;
        File dir = root();
        if (!dir.exists() || !dir.isDirectory()) return result;
        File[] dirs = dir.listFiles(File::isDirectory);
        if (dirs == null) return result;
        Arrays.sort(dirs, Comparator.comparing(File::getName));
        SpiderDebug.log(TAG, "sites scan dir=%s count=%d", dir.getAbsolutePath(), dirs.length);
        for (File item : dirs) {
            File file = new File(item, "rule.json");
            if (!file.exists()) continue;
            JSONObject json = rule(item.getName());
            if (json == null) json = new JSONObject();
            String title = json.optString("title");
            if (TextUtils.isEmpty(title)) title = item.getName();
            Site site = Site.get("HIKER_" + item.getName(), title + " | Hiker");
            site.setType(3);
            site.setApi("hiker://site/" + item.getName());
            site.setSearchable(TextUtils.isEmpty(json.optString("search_url")) ? 0 : 1);
            site.setChangeable(1);
            SpiderDebug.log(TAG, "site id=%s title=%s search=%s", site.getKey(), site.getName(), site.isSearchable());
            result.add(site);
        }
        return result;
    }

    /** 同一个源 30 秒内只落一次 lastUseTime：这条记录每次进页面都会刷新，没必要每次都重写规则文件。 */
    private static final java.util.Map<String, Long> TOUCHED = new java.util.concurrent.ConcurrentHashMap<>();
    private static final long TOUCH_INTERVAL_MS = 30000L;

    /** 记一次「用过这条规则」，$.getLastRules 按它排序。 */
    public static void touch(String id) {
        JSONObject json = rule(id);
        if (json == null || json.length() == 0) {
            // 读不到就别写：拿"空规则"回写等于把这条规则删了
            SpiderDebug.log(TAG, "touch skip id=%s reason=rule-unreadable", id);
            return;
        }
        if (TextUtils.isEmpty(json.optString("title"))) {
            SpiderDebug.log(TAG, "touch skip id=%s reason=no-title", id);
            return;
        }
        long now = System.currentTimeMillis();
        Long last = TOUCHED.get(id);
        if (last != null && now - last < TOUCH_INTERVAL_MS) return;
        TOUCHED.put(id, now);
        try {
            json.put("lastUseTime", now);
        } catch (org.json.JSONException e) {
            // 理论上不会发生（key 固定、值是 long），但 org.json 的签名要求处理：
            // 这里不吞掉、也不让调用方被迫 catch 一个不该出现的异常。
            SpiderDebug.log(TAG, "touch fail id=%s err=%s", id, e.toString());
            return;
        }
        if (!writeRule(new File(dirOf(id), "rule.json"), json)) {
            SpiderDebug.log(TAG, "touch fail id=%s", id);
        }
    }

    public static File dirOf(String id) {
        return new File(root(), id);
    }

    /**
     * 首页分类栏缓存（与 rule.json 同目录的 {@code home.json}）。
     *
     * <p>用来记住这条规则上一次给出的 class/filters。规则自己把页码存在变量里、重进站点时
     * 直接从深页渲染，那一页往往不带分类行，宿主每次重建界面就会把顶部标签整条丢掉；
     * 本体的顶部分类栏是首页面自带的数组，不会因为翻页消失，所以这里把上一次那份留着顶上。
     */
    public static JSONObject homeCache(String id) {
        return readJson(new File(dirOf(id == null ? "" : id), "home.json"));
    }

    public static void saveHomeCache(String id, JSONObject json) {
        if (json == null || json.length() == 0) return;
        writeRule(new File(dirOf(id == null ? "" : id), "home.json"), json);
    }

    /** 规则原文（未做任何改写）。读坏时用 .bak 顶上并恢复主文件。 */
    public static JSONObject rule(String id) {
        String key = id == null ? "" : id;
        File file = new File(dirOf(key), "rule.json");
        JSONObject json = readJson(file);
        if (json != null) return json;
        JSONObject backup = readJson(new File(dirOf(key), "rule.json.bak"));
        if (backup == null || backup.length() == 0) {
            SpiderDebug.log(TAG, "rule 无法恢复 id=%s（主文件与备份都读不出来）", key);
            return null;
        }
        SpiderDebug.log(TAG, "rule 主文件损坏，用备份恢复 id=%s title=%s", key, backup.optString("title"));
        writeRule(file, backup);
        return backup;
    }

    /**
     * 导入一条规则。{@code text} 可以是口令（rule://…）、`￥home_rule￥…￥` 包裹体，或纯 JSON。
     *
     * @return 新站点 id 列表（一条口令里可能带多个小程序包）；失败抛异常由调用方提示
     */
    public static List<String> importText(String text) throws Exception {
        installLogSink();
        SpiderDebug.log(TAG, "importText len=%d prefix=%s", text == null ? 0 : text.length(), text == null ? "" : text.substring(0, Math.min(12, text.length())));
        List<String> parts = splitPastes(text);
        List<String> ids;
        if (parts.size() > 1) {
            // 一段文本里粘了好几份分享口令（文件/粘贴框/剪贴板都会遇到）：逐份解析再合并。
            // 每份本身只含一行口令，递归下去必然只切出一段，不会再套娃。
            SpiderDebug.log(TAG, "importText 多段口令 段数=%d", parts.size());
            ids = importTexts(parts);
        } else {
            ids = importAny(text, 0);
        }
        if (ids.isEmpty() && skipped() == 0) throw new IllegalArgumentException("没有解析出任何规则");
        SpiderDebug.log(TAG, "importText ok count=%d skipped=%d", ids.size(), skipped());
        return ids;
    }

    /**
     * 把一整段文本切成一份份分享口令（每行一条）。
     *
     * <p>只有行首是 {@code rule://} 或「海阔视界规则分享」的行才算口令开头：这两者是海阔导出/分享
     * 的唯一两种开头。跟在后面的「小程序：xxx」之类说明行不参与解析——以前它们会被当成口令正文
     * 一起送进 base64 解码，导致一份都导不进来。
     *
     * @return 切出来的口令行；没有行首命中时返回空表，调用方据此退回整段解析
     */
    private static List<String> splitPastes(String text) {
        List<String> parts = new ArrayList<>();
        if (TextUtils.isEmpty(text)) return parts;
        for (String line : text.replace("\r", "").split("\n")) {
            String value = line.trim();
            if (value.isEmpty()) continue;
            if (value.startsWith("rule://") || value.startsWith("海阔视界规则分享")) parts.add(value);
        }
        return parts;
    }

    /** 这段文本里有几份分享口令：给剪贴板提示用（多份时提示里说清「共 N 个」）。0 表示不是口令文本。 */
    public static int pasteCount(String text) {
        return splitPastes(text).size();
    }

    /**
     * 批量导入：多份内容各解析一次，汇总 id。
     *
     * <p>批量分享时一次贴一串口令，每份换回原文后单独就是一份规则；某一份解析失败只记日志、
     * 不影响其它份，只有一份都没成功时才抛错（把第一份的错误信息带出去）。
     */
    public static List<String> importTexts(List<String> texts) throws Exception {
        List<String> ids = new ArrayList<>();
        int failed = 0;
        String firstError = null;
        int total = texts == null ? 0 : texts.size();
        for (int i = 0; i < total; i++) {
            String one = texts.get(i);
            if (TextUtils.isEmpty(one)) continue;
            try {
                ids.addAll(importText(one));
            } catch (Throwable e) {
                failed++;
                if (firstError == null) firstError = e.getMessage();
                SpiderDebug.log(TAG, "批量导入第 %d/%d 份失败 msg=%s", i + 1, total, e.getMessage());
            }
        }
        SpiderDebug.log(TAG, "批量导入 份数=%d 成功规则=%d 失败=%d 跳过=%d", total, ids.size(), failed, skipped());
        if (ids.isEmpty() && skipped() == 0) {
            throw new IllegalArgumentException(TextUtils.isEmpty(firstError) ? "没有解析出任何规则" : firstError);
        }
        return ids;
    }

    /**
     * 照搬 hiker 的 AutoImportHelper 语义：分享文本整体长这样
     * {@code 海阔视界规则分享，当前分享的是：小程序￥home_rule￥<规则>}，
     * 中间那一段才是真正内容，前面是给人看的说明文字。所以按 {@code ￥} 切开取第 3 段起，
     * 而不是要求用户只粘干货——之前直接 new JSONObject(整段) 就是这个报错来源。
     */
    private static List<String> importAny(String text, int depth) throws Exception {
        List<String> ids = new ArrayList<>();
        if (depth > 2) throw new IllegalArgumentException("导入链路套得太深，已中止");
        String body = normalize(text);
        if (TextUtils.isEmpty(body)) throw new IllegalArgumentException("内容为空");

        if (body.startsWith("rule://")) body = body.substring("rule://".length()).trim();
        String[] parts = body.split(MARK, -1);
        String payload = body;
        int typeIndex = -1;
        if (parts.length >= 3) {
            // hiker 的分享串固定三段：说明文字￥类型￥内容，类型就在 parts[1]。
            // 只有 app 自己/别处加了自定义前缀把类型挤到后面时才往后扫，扫不到就整段当内容，
            // 避免规则 JSON 里自带 ￥ 时被误拆（hiker 此时会把整段原样交回去，我们这里同样退化）。
            if (isRuleType(parts[1].trim())) {
                typeIndex = 1;
            } else {
                for (int i = 1; i < parts.length - 1; i++) {
                    if (isRuleType(parts[i].trim())) {
                        typeIndex = i;
                        break;
                    }
                }
            }
        }
        if (typeIndex >= 0) {
            String type = parts[typeIndex].trim();
            payload = join(parts, typeIndex + 1);
            SpiderDebug.log(TAG, "share type=%s payloadLen=%d", type, payload.length());
            if (T_HOME_URL.equals(type)) {
                return fetchAndImport(payload, depth);
            }
        }
        payload = stripMark(payload).trim();
        if (TextUtils.isEmpty(payload)) throw new IllegalArgumentException("口令里没有内容");

        if (payload.startsWith("base64://")) payload = decodeBase64Rule(payload);
        payload = payload.trim();
        SpiderDebug.log(TAG, "payload prefix=%s len=%d", payload.substring(0, Math.min(12, payload.length())), payload.length());

        if (payload.startsWith("{") || payload.startsWith("[")) {
            return importJson(payload);
        }
        if (payload.startsWith("http") || payload.startsWith("file") || payload.startsWith("hiker://")) {
            return fetchAndImport(payload, depth);
        }
        if (payload.startsWith("云")) {
            // 云剪贴板口令：只有「云<域名>/<路径>」这种能直接还原成链接，
            // 海阔自带的「云剪贴板 1~10」走它自己的私有服务（RuleImporterManager 在开源仓里整类缺失），
            // 服务端地址无从得知，这里不瞎拼地址，直接给可操作的提示。
            String code = payload.substring(1).trim();
            if (code.matches("[A-Za-z0-9.-]+\\.\\w{2,}/.*")) {
                SpiderDebug.log(TAG, "cloud code -> url %s", code);
                return fetchAndImport("https://" + code, depth);
            }
            throw new IllegalArgumentException("这个云剪贴板口令是海阔私有服务的短码（" + code + "），服务端没开源、webhtv 取不回来；请让对方用「明文口令分享」，或直接把规则 JSON / 链接发你");
        }
        // 最后兜底：整段当成 base64 口令
        try {
            return importJson(new String(Base64.getDecoder().decode(payload), StandardCharsets.UTF_8));
        } catch (Throwable ignored) {
        }
        throw new IllegalArgumentException("无法识别的内容，请确认复制的是一段完整的小程序分享口令");
    }

    private static List<String> importJson(String payload) throws Exception {
        List<String> ids = new ArrayList<>();
        String text = payload.trim();
        if (text.startsWith("[")) {
            JSONArray array = new JSONArray(text);
            int valid = 0;
            for (int i = 0; i < array.length(); i++) {
                JSONObject json = array.optJSONObject(i);
                if (json == null || !isRule(json)) continue;
                valid++;
                String id = save(json);
                if (id != null) ids.add(id);
            }
            // 合集里全是「同名已存在」被用户跳过时，不是解析失败，不能报错（跳过的条数由 skipped() 给）。
            if (ids.isEmpty() && valid == 0) throw new IllegalArgumentException("合集里没有可导入的小程序规则");
            return ids;
        }
        JSONObject json = new JSONObject(text);
        if (!isRule(json)) throw new IllegalArgumentException("不是有效的海阔规则（缺少 url / find_rule）");
        String id = save(json);
        if (id != null) ids.add(id);
        return ids;
    }

    private static List<String> fetchAndImport(String url, int depth) throws Exception {
        String link = url.trim();
        SpiderDebug.log(TAG, "fetch rule url=%s", link);
        String text;
        try {
            text = com.github.catvod.net.OkHttp.string(link, 20000);
        } catch (Throwable e) {
            throw new IllegalArgumentException("下载规则失败：" + e.getMessage());
        }
        if (TextUtils.isEmpty(text)) throw new IllegalArgumentException("规则地址返回内容为空");
        SpiderDebug.log(TAG, "fetch rule done len=%d", text.length());
        return importAny(text, depth + 1);
    }

    /**
     * 剪贴板/分享文本里如果确实是海阔小程序口令，返回它要导入的规则 JSON，否则返回 null。
     * 只做「认出来」不做任何写盘或网络动作：home_rule_url 这种要先联网的也先当普通规则，
     * 等用户点了导入再走完整流程。
     */
    public static JSONObject clipboardRule(String text) {
        String body = normalize(text);
        if (TextUtils.isEmpty(body) || body.length() > 512 * 1024) return null;
        try {
            if (body.startsWith("rule://")) body = body.substring("rule://".length()).trim();
            String[] parts = body.split(MARK, -1);
            String payload = body;
            int typeIndex = -1;
            if (parts.length >= 3) {
                if (isRuleType(parts[1].trim())) typeIndex = 1;
                else {
                    for (int i = 1; i < parts.length - 1; i++) {
                        if (isRuleType(parts[i].trim())) {
                            typeIndex = i;
                            break;
                        }
                    }
                }
            }
            // 没有 ￥ 段、也不是纯 JSON/base64 的文本，一律当普通文字，不打扰用户
            if (typeIndex < 0 && !body.startsWith("{") && !body.startsWith("base64://")) return null;
            if (typeIndex >= 0) payload = join(parts, typeIndex + 1);
            payload = stripMark(payload).trim();
            if (payload.startsWith("base64://")) payload = decodeBase64Rule(payload).trim();
            if (!payload.startsWith("{")) return null;
            JSONObject json = new JSONObject(payload);
            return isRule(json) ? json : null;
        } catch (Throwable e) {
            return null;
        }
    }

    public static String clipboardRuleTitle(String text) {
        JSONObject json = clipboardRule(text);
        if (json == null) return null;
        String title = json.optString("title").trim();
        return TextUtils.isEmpty(title) ? null : title;
    }

    /**
     * 这条口令是不是已经导入过（同标题且 url / find_rule / pages 完全一样）。
     * 只是内容相同就不重复提示；规则真升级过（这三处有变化）仍会提示，方便覆盖导入。
     */
    public static boolean isImported(String text) {
        JSONObject json = clipboardRule(text);
        if (json == null) return false;
        String title = json.optString("title").trim();
        if (TextUtils.isEmpty(title)) return false;
        File[] dirs = root().listFiles(File::isDirectory);
        if (dirs == null) return false;
        for (File dir : dirs) {
            File file = new File(dir, "rule.json");
            String raw = readFileQuietly(file);
            // 先按原文粗筛标题，避免每条规则都完整解析（站点多时 onResume 会被拖慢）
            if (TextUtils.isEmpty(raw) || !raw.contains(title)) continue;
            JSONObject saved = readJson(file);
            if (saved == null || saved.length() == 0) continue;
            if (!title.equals(saved.optString("title").trim())) continue;
            if (same(json.optString("url"), saved.optString("url"))
                    && same(json.optString("find_rule"), saved.optString("find_rule"))
                    && same(json.optString("pages"), saved.optString("pages"))) {
                return true;
            }
        }
        return false;
    }

    private static String readFileQuietly(File file) {
        try {
            if (file == null || !file.exists()) return "";
            return new String(java.nio.file.Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        } catch (Throwable e) {
            return "";
        }
    }

    /** 按标题找已导入的规则（hiker 的跨小程序跳转 hiker://page/xx?rule=标题 会用到）。 */
    public static JSONObject ruleByTitle(String title) {
        if (TextUtils.isEmpty(title)) return null;
        File[] dirs = root().listFiles(File::isDirectory);
        if (dirs == null) return null;
        for (File dir : dirs) {
            JSONObject saved = rule(dir.getName());
            if (saved == null || saved.length() == 0) continue;
            if (title.equals(saved.optString("title").trim())) return saved;
        }
        // 查不到要留痕：冷启动时按标题查规则失败会让详情子页拿不到规则（表现为「这一集没有解析出可播放的地址」）
        SpiderDebug.log(TAG, "ruleByTitle miss title=%s dirs=%d root=%s", title, dirs.length, root().getAbsolutePath());
        return null;
    }

    private static boolean same(String a, String b) {
        return normalize(a).equals(normalize(b));
    }

    private static boolean isRule(JSONObject json) {
        return json != null && (!TextUtils.isEmpty(json.optString("url")) || !TextUtils.isEmpty(json.optString("find_rule")));
    }

    private static boolean isRuleType(String type) {
        return T_HOME.equals(type) || T_HOME_V2.equals(type) || T_HOME_URL.equals(type);
    }

    private static String decodeBase64Rule(String payload) throws Exception {
        // hiker 的格式：base64://@<标题>@<base64 的 JSON>
        String[] parts = payload.split("@");
        if (parts.length < 3) throw new IllegalArgumentException("base64 口令格式有误");
        String b64 = parts[2].replaceAll("[\\r\\n\\s]", "");
        try {
            return new String(Base64.getDecoder().decode(pad(b64)), StandardCharsets.UTF_8);
        } catch (Throwable e) {
            throw new IllegalArgumentException("base64 解码失败：" + e.getMessage());
        }
    }

    private static String pad(String b64) {
        int mod = b64.length() % 4;
        if (mod == 1) return b64;
        if (mod == 2) return b64 + "==";
        if (mod == 3) return b64 + "=";
        return b64;
    }

    private static String stripMark(String text) {
        String value = text;
        while (value.endsWith(MARK)) value = value.substring(0, value.length() - MARK.length());
        return value;
    }

    private static String join(String[] parts, int from) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < parts.length; i++) {
            if (i > from) sb.append(MARK);
            sb.append(parts[i]);
        }
        return sb.toString();
    }

    private static String normalize(String text) {
        if (text == null) return "";
        String value = text.replace("\r", "");
        if (value.startsWith("\ufeff")) value = value.substring(1);
        return value.trim();
    }

    /**
     * 导入一个文件：zip 包按条目逐个安装，纯文本/JSON 直接安装。
     *
     * @return 本次导入的站点 id（顺序即打包顺序）。调用方要据此提示「跳到哪个站点」，
     *         所以这里必须回 id 而不是只给条数——条数对不上人，也选不出跳转目标。
     */
    public static List<String> importFile(File file) throws Exception {
        if (file == null || !file.exists()) throw new IllegalArgumentException("文件不存在");
        byte[] bytes;
        try {
            bytes = java.nio.file.Files.readAllBytes(file.toPath());
        } catch (Throwable e) {
            bytes = Path.read(file).getBytes(StandardCharsets.UTF_8);
        }
        SpiderDebug.log(TAG, "importFile path=%s size=%d", file.getAbsolutePath(), bytes.length);
        if (isZip(bytes)) return importZip(file);
        String text = new String(bytes, StandardCharsets.UTF_8).trim();
        return importText(text);
    }

    /**
     * 批量导入一个目录：把目录里的 .zip / .txt / .json 逐个导进来，汇总 id。
     *
     * <p>别人的小程序包和分享文本往往都落在同一个下载目录，一次选目录就能整批吃下。
     * 单个文件失败只记日志、不影响其它文件；一个可导入的文件都没有、或全部失败时报错。
     */
    public static List<String> importDir(File dir) throws Exception {
        if (dir == null || !dir.isDirectory()) throw new IllegalArgumentException("目录不存在");
        File[] files = dir.listFiles();
        List<String> ids = new ArrayList<>();
        int total = 0;
        int failed = 0;
        if (files != null) {
            Arrays.sort(files, Comparator.comparing(File::getName));
            for (File file : files) {
                if (!file.isFile()) continue;
                String name = file.getName().toLowerCase();
                if (!(name.endsWith(".zip") || name.endsWith(".txt") || name.endsWith(".json"))) continue;
                total++;
                try {
                    ids.addAll(importFile(file));
                } catch (Throwable e) {
                    failed++;
                    SpiderDebug.log(TAG, "批量导入目录 文件失败 第 %d 个 name=%s msg=%s", total, file.getName(), e.getMessage());
                }
            }
        }
        SpiderDebug.log(TAG, "批量导入目录 dir=%s 文件=%d 成功规则=%d 失败=%d 跳过=%d", dir.getAbsolutePath(), total, ids.size(), failed, skipped());
        if (total == 0) throw new IllegalArgumentException("这个目录里没有可导入的 zip/txt/json 文件");
        if (ids.isEmpty() && skipped() == 0) throw new IllegalArgumentException("没有解析出任何规则");
        return ids;
    }

    private static List<String> importZip(File file) throws Exception {
        List<String> ids = new ArrayList<>();
        boolean skippedOne = false;
        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(file)) {
            java.util.Enumeration<? extends java.util.zip.ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                java.util.zip.ZipEntry entry = entries.nextElement();
                if (entry.isDirectory()) continue;
                byte[] data = readAll(zip.getInputStream(entry));
                String name = entry.getName();
                if (name.endsWith(".json")) {
                    try {
                        JSONObject json = new JSONObject(new String(data, StandardCharsets.UTF_8));
                        if (json.has("url") || json.has("find_rule")) {
                            String id = save(json);
                            if (id == null) skippedOne = true;
                            else ids.add(id);
                            continue;
                        }
                    } catch (Throwable ignored) {
                    }
                }
                if (skippedOne) {
                    // 用户选择保留已有的那条：这个包里剩下的插件/模块文件也不再落盘，
                    // 否则会留下一个没有规则指向的孤儿目录。
                    SpiderDebug.log(TAG, "importZip 规则被跳过，不再安装包内文件 name=%s", name);
                    continue;
                }
                // 非规则文件（JS 插件/模块）挂到同名站点目录下
                String id = safeId(com.github.catvod.utils.Util.md5(name));
                File dir = dirOf(id);
                if (!dir.exists()) dir.mkdirs();
                Path.write(new File(dir, new File(name).getName()), data);
            }
        }
        return ids;
    }

    private static String save(JSONObject json) throws Exception {
        // 导入把 storage 丢掉：本体分享出去的规则 JSON 本来就没有 storage（见 JSONPreFilter.getShareFilter），
        // 保留它等于把发送方的私有状态搬进来——最典型的是「今天已更新」这类时间戳，
        // 会让接收方的 preRule 一整天都不去下载模块，表现为该源一直无数据。
        if (json.has("storage")) {
            Object dropped = json.opt("storage");
            json.remove("storage");
            SpiderDebug.log(TAG, "导入丢弃 storage title=%s len=%d", json.optString("title"),
                    dropped == null ? 0 : String.valueOf(dropped).length());
        }
        String title = json.optString("title");
        String id = safeId(TextUtils.isEmpty(title) ? com.github.catvod.utils.Util.md5(json.toString()) : title);
        File dir = dirOf(id);
        // 同名已存在：不静默覆盖，交给上层（导入界面）问一次。没有装钩子的调用方（脚本、导出回灌等）
        // 保持原来的覆盖语义，不被这次改动牵连。
        ConflictHandler handler = conflictHandler;
        File target = new File(dir, "rule.json");
        if (target.exists() && handler != null) {
            String existing = existingTitle(target);
            int decide = handler.decide(id, title, existing);
            boolean skip = decide == ConflictHandler.DECIDE_SKIP;
            SpiderDebug.log(TAG, "import conflict id=%s title=%s existing=%s action=%s", id, title, existing, skip ? "skip" : "overwrite");
            if (skip) {
                SKIPPED.incrementAndGet();
                return null;
            }
        }
        if (!dir.exists() && !dir.mkdirs()) throw new IllegalArgumentException("无法创建目录");
        if (!writeRule(target, json)) throw new IllegalArgumentException("规则写入失败（磁盘空间或权限问题）");
        SpiderDebug.log(TAG, "save id=%s title=%s class=%s url=%s dir=%s", id, title,
                json.optString("class_name"), json.optString("url"), dir.getAbsolutePath());
        return id;
    }

    /** 已存在的那条规则标题：给确认框显示「要覆盖的是哪个」，读不出来就用 id 顶着。 */
    private static String existingTitle(File file) {
        JSONObject old = readJson(file);
        String title = old == null ? "" : old.optString("title").trim();
        return TextUtils.isEmpty(title) ? "" : title;
    }

    /**
     * 已导入的规则清单（{@code [id, 标题]}），给「导出」选择用。
     * 标题取规则自己的 title，缺失时退回目录名 —— 和站点列表里的兜底一致。
     */
    public static List<String[]> list() {
        List<String[]> result = new ArrayList<>();
        File dir = root();
        File[] dirs = dir.exists() ? dir.listFiles(File::isDirectory) : null;
        if (dirs == null) return result;
        Arrays.sort(dirs, Comparator.comparing(File::getName));
        for (File item : dirs) {
            if (!new File(item, "rule.json").exists()) continue;
            JSONObject json = rule(item.getName());
            String title = json == null ? "" : json.optString("title").trim();
            if (TextUtils.isEmpty(title)) title = item.getName();
            result.add(new String[]{item.getName(), title});
        }
        return result;
    }

    /**
     * 导出用的规则 JSON：按本体 {@code JSONPreFilter.getShareFilter()} 的排除名单去掉私有字段。
     *
     * <p>排除名单只认 hiker-core 那一份（filter0 + storage + pageList），这里不另起一份清单，
     * 免得下次本体加一项又漏。装的是 {@code org.json.JSONObject}，fastjson 的
     * {@code SimplePropertyPreFilter} 走不进 Map 序列化，所以按键遍历自己过滤一遍。
     */
    private static JSONObject shareJson(JSONObject json) {
        if (json == null) return new JSONObject();
        java.util.Set<String> excludes = com.fongmi.hiker.constants.JSONPreFilter.getShareFilter().getExcludes();
        JSONObject copy = new JSONObject();
        java.util.Iterator<String> keys = json.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            if (excludes.contains(key)) continue;
            try {
                copy.put(key, json.opt(key));
            } catch (Exception e) {
                // org.json 的 put 声明了受检异常；这里键值都来自源对象，出错只可能是键非法，
                // 记一条日志后跳过该字段，不让整份导出因为一个字段失败。
                SpiderDebug.log(TAG, "shareJson 复制字段失败 key=%s msg=%s", key, e.getMessage());
            }
        }
        return copy;
    }

    /** 导出成海阔的分享口令（{@code rule://…￥home_rule￥<JSON>}）：海阔本体粘进导入即可用。 */
    public static String exportCommand(String id) {
        return toCommand(id);
    }

    /**
     * 导出成小程序包：rule.json + 同目录下的插件（js/mjs 等），存到 tvbox/hiker-export/&lt;标题&gt;.zip。
     *
     * <p>为什么还要单独导一份文件：分享口令只带规则 JSON，带不走插件脚本；
     * 规则引用了 {@code hiker://files/xxx.js} 时，只靠口令迁移到别的设备会缺文件。
     * 这里把整个小程序目录打成一个包，和导入侧的 zip 解析一一对应，可以原样再导入。
     *
     * @return 生成的文件
     */
    public static File exportPackage(String id) throws Exception {
        JSONObject json = rule(id);
        if (json == null || json.length() == 0) throw new IllegalArgumentException("规则读不出来，无法导出");
        String title = json.optString("title").trim();
        if (TextUtils.isEmpty(title)) title = id;
        return writePackage(id, json, safeId(title));
    }

    /**
     * 真正落盘：把 {@code baseName}.zip 写进导出目录（同名旧文件先删掉）。
     *
     * <p>批量导出时同名的两个不同规则会各写一份文件，所以文件名由调用方决定，不能写死成标题。
     */
    private static File writePackage(String id, JSONObject json, String baseName) throws Exception {
        String title = json.optString("title").trim();
        if (TextUtils.isEmpty(title)) title = id;
        File dir = exportDir();
        File out = new File(dir, baseName + ".zip");
        if (out.exists() && !out.delete()) throw new IllegalArgumentException("旧的导出文件删不掉");
        File source = dirOf(id);
        try (java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(new java.io.FileOutputStream(out))) {
            writeEntry(zip, "rule.json", shareJson(json).toString(2).getBytes(StandardCharsets.UTF_8));
            File[] files = source.listFiles();
            if (files != null) {
                Arrays.sort(files, Comparator.comparing(File::getName));
                for (File file : files) {
                    if (!file.isFile()) continue;
                    String name = file.getName();
                    // 写坏的中间产物不进包；rule.json 已按当前内容单独写入
                    if ("rule.json".equals(name) || name.endsWith(".bak") || name.endsWith(".tmp")) continue;
                    writeEntry(zip, name, java.nio.file.Files.readAllBytes(file.toPath()));
                }
            }
        }
        SpiderDebug.log(TAG, "exportPackage id=%s title=%s path=%s size=%d", id, title, out.getAbsolutePath(), out.length());
        return out;
    }

    /**
     * 批量导出：把已导入的每个小程序各打一个小程序包（每个一份 zip，落在 tvbox/hiker-export）。
     *
     * @return 成功导出的文件（失败项不占位；调用方用 {@code list().size() - 返回值.size()} 算失败数）
     */
    /**
     * 按 id 批量导出小程序包（多选导出走这里；全选就是先把所有 id 传进来）。
     *
     * @param ids 要导出的站点 id；顺序即落盘顺序
     * @return 成功导出的文件（失败项不占位；一个都没成功才抛错）
     */
    public static List<File> exportPackages(List<String> ids) throws Exception {
        if (ids == null || ids.isEmpty()) throw new IllegalArgumentException("没有选中任何小程序");
        List<File> out = new ArrayList<>();
        List<String> used = new ArrayList<>();
        int failed = 0;
        for (String id : ids) {
            try {
                JSONObject json = rule(id);
                if (json == null || json.length() == 0) throw new IllegalArgumentException("规则读不出来，无法导出");
                String title = json.optString("title").trim();
                if (TextUtils.isEmpty(title)) title = id;
                // 不同规则可能重名：同批次里撞名就补 _2、_3，保证每个都落成一个文件
                String base = safeId(title);
                String candidate = base;
                int index = 2;
                while (used.contains(candidate)) {
                    candidate = base + "_" + index;
                    index++;
                }
                used.add(candidate);
                out.add(writePackage(id, json, candidate));
            } catch (Throwable e) {
                failed++;
                SpiderDebug.log(TAG, "批量导出 第 %d 个失败 id=%s msg=%s", out.size() + failed, id, e.getMessage());
            }
        }
        SpiderDebug.log(TAG, "批量导出 总数=%d 成功=%d 失败=%d", ids.size(), out.size(), failed);
        if (out.isEmpty()) throw new IllegalArgumentException("导出失败：一个都没成功");
        return out;
    }

    private static void writeEntry(java.util.zip.ZipOutputStream zip, String name, byte[] data) throws Exception {
        zip.putNextEntry(new java.util.zip.ZipEntry(name));
        zip.write(data);
        zip.closeEntry();
    }

    /**
     * 口令的反向生成，格式与海阔 8.83 实际分享出来的一致：
     * {@code 海阔视界规则分享，当前分享的是：小程序￥home_rule_v2￥base64://@标题@<规则 JSON 的 base64>}。
     *
     * <p>海阔新版的分享走 {@code home_rule_v2} + base64（规则 JSON 里带 {@code ￥} 也不会把口令拆坏），
     * 早期 {@code home_rule￥<明文 JSON>} 的老格式仍然能读，反向生成时不再用老格式。
     */
    public static String toCommand(String id) {
        JSONObject json = rule(id);
        if (json == null || json.length() == 0) return "";
        String title = json.optString("title").trim();
        if (TextUtils.isEmpty(title)) title = id == null ? "" : id;
        String body = Base64.getEncoder().encodeToString(shareJson(json).toString().getBytes(StandardCharsets.UTF_8));
        return "海阔视界规则分享，当前分享的是：小程序" + MARK + T_HOME_V2 + MARK
                + "base64://@" + title + "@" + body;
    }

    /**
     * 导出成「分享文件」（.txt）：内容就是海阔分享出来的那段文本。
     *
     * <p>这是最不容易丢东西的搬运方式——一段纯文本，既能直接发给别人，也能当文件导回本机，
     * 还能原样粘进海阔本体的导入框。落到 tvbox/hiker-export/&lt;标题&gt;.txt。
     */
    public static File exportShareFile(String id) throws Exception {
        String text = toCommand(id);
        if (TextUtils.isEmpty(text)) throw new IllegalArgumentException("规则读不出来，无法导出");
        JSONObject json = rule(id);
        String title = json == null ? "" : json.optString("title").trim();
        if (TextUtils.isEmpty(title)) title = id == null ? "" : id;
        File dir = exportDir();
        File out = new File(dir, safeId(title) + ".txt");
        byte[] data = text.getBytes(StandardCharsets.UTF_8);
        Path.write(out, data);
        if (!out.exists() || out.length() != data.length) {
            throw new IllegalArgumentException("写入失败（磁盘空间或权限问题）");
        }
        SpiderDebug.log(TAG, "exportShareFile id=%s title=%s path=%s size=%d", id, title, out.getAbsolutePath(), out.length());
        return out;
    }

    /**
     * 把一整段口令写成 {@code <baseName>.txt}（多选「复制口令到剪贴板」在剪贴板装不下时走这里）。
     *
     * <p>为什么非要落文件：剪贴板是 Binder 事务，单事务上限约 1MB，字符串按 UTF-16 计，
     * 一段 11 条小程序口令实测 2.8MB，{@code setPrimaryClip} 直接抛
     * {@code TransactionTooLargeException: data parcel size 2848564 bytes}。
     * 写成文件既不会失败，导入侧「批量导入文件（可多选）」也能原样读回、还能整份发给别人。
     */
    public static File exportText(String text, String baseName) throws Exception {
        if (TextUtils.isEmpty(text)) throw new IllegalArgumentException("没有可导出的口令");
        if (TextUtils.isEmpty(baseName)) baseName = "hiker-codes";
        File dir = exportDir();
        File out = new File(dir, safeId(baseName) + ".txt");
        byte[] data = text.getBytes(StandardCharsets.UTF_8);
        Path.write(out, data);
        if (!out.exists() || out.length() != data.length) {
            throw new IllegalArgumentException("写入失败（磁盘空间或权限问题）");
        }
        SpiderDebug.log(TAG, "exportText path=%s size=%d", out.getAbsolutePath(), out.length());
        return out;
    }

    private static File exportDir() {
        File dir = new File(Path.root(), "tvbox/hiker-export");
        if (!dir.exists() && !dir.mkdirs()) throw new IllegalStateException("无法创建导出目录");
        return dir;
    }

    /** 宿主桥只需装一次：重复装会反复 new 桥对象，且 HikerProxy.install 每次都会重登记路由。 */
    private static volatile boolean hostInstalled;

    /**
     * 注册宿主能力桥（对应 hiker 里 JSEngine 直接调 EventBus/剪贴板的那部分）。
     * 只登记 webhtv 真能做的事，做不到的直接写调试日志，让规则"没反应"但不崩。
     */
    public static void installHost(android.content.Context context) {
        if (hostInstalled) return;
        synchronized (HikerSiteStore.class) {
            if (hostInstalled) return;
            installHostOnce(context);
            hostInstalled = true;
        }
    }

    private static void installHostOnce(android.content.Context context) {
        final android.content.Context app = context == null ? null : context.getApplicationContext();
        com.fongmi.hiker.compat.HikerHost.setSink(new com.fongmi.hiker.compat.HikerHost.Sink() {
            @Override
            public void loading(boolean show, String text) {
                SpiderDebug.log(TAG, "hiker loading show=%s text=%s", show, text);
            }

            @Override
            public void copy(String text) {
                if (app == null || TextUtils.isEmpty(text)) return;
                try {
                    android.content.ClipboardManager manager = (android.content.ClipboardManager) app.getSystemService(android.content.Context.CLIPBOARD_SERVICE);
                    if (manager != null) manager.setPrimaryClip(android.content.ClipData.newPlainText("hiker", text));
                    SpiderDebug.log(TAG, "hiker copy len=%d", text.length());
                } catch (Throwable e) {
                    SpiderDebug.log(TAG, "hiker copy fail msg=%s", e.getMessage());
                }
            }

            @Override
            public void pageMeta(String type, String value) {
                SpiderDebug.log(TAG, "hiker page %s=%s", type, value);
            }

            @Override
            public void ui(String action, String value) {
                SpiderDebug.log(TAG, "hiker ui %s=%s", action, value);
            }

            @Override
            public String fetchByWebView(String url, java.util.Map<String, Object> options) {
                SpiderDebug.log(TAG, "hiker fcbw via sink url=%s", url);
                return HikerWebCapture.html(url, null, null, 30000L, "");
            }
        });
        // 手册「使用WebView获取源码」「后台执行webRule的代码」：走宿主无窗口 WebView
        com.fongmi.hiker.compat.HikerHost.setWebBridge(new com.fongmi.hiker.compat.HikerHost.WebBridge() {
            @Override
            public String html(String url, java.util.Map<String, String> headers, java.util.List<String> blockRules, long timeoutMs, String checkJs) {
                return HikerWebCapture.html(url, headers, blockRules, timeoutMs, checkJs);
            }

            @Override
            public String eval(String url, java.util.Map<String, String> headers, java.util.List<String> blockRules, long timeoutMs, String js, long intervalMs) {
                return HikerWebCapture.eval(url, headers, blockRules, timeoutMs, js, intervalMs);
            }
        });
        // 规则本地代理复用宿主 HTTP 端口（/hiker/m3u8/…），这里把基地址来源注册进去
        com.fongmi.android.tv.server.process.HikerProxy.install();
        // 规则要的界面能力（确认框/选择框/二维码/扫码/动作链接）交给宿主已有界面组件
        HikerUi.install();
        // 规则要的播放能力（refreshVideoUrl）转给当前播放页
        HikerPlay.install();
        com.fongmi.hiker.compat.HikerHost.setRuleBridge(new com.fongmi.hiker.compat.HikerHost.RuleBridge() {
            @Override
            public String jsonByTitle(String title) {
                return HikerSiteStore.jsonByTitle(title);
            }

            @Override
            public java.util.List<String> allJson() {
                return HikerSiteStore.allRuleJson();
            }

            @Override
            public boolean saveStorage(String title, String storage) {
                return HikerSiteStore.saveStorage(title, storage);
            }
        });
    }

    /** 规则库里的全部规则 JSON（$.getRuleCount / $.getLastRules 用）。 */
    public static List<String> allRuleJson() {
        List<String> result = new ArrayList<>();
        File dir = root();
        File[] dirs = dir.exists() ? dir.listFiles(File::isDirectory) : null;
        if (dirs == null) return result;
        for (File item : dirs) {
            File rule = new File(item, "rule.json");
            if (!rule.exists()) continue;
            try {
                result.add(new String(java.nio.file.Files.readAllBytes(rule.toPath()), StandardCharsets.UTF_8));
            } catch (Throwable e) {
                SpiderDebug.log(TAG, "allRuleJson read fail %s msg=%s", rule.getAbsolutePath(), e.getMessage());
            }
        }
        return result;
    }

    /** 按标题取规则 JSON（$.getItem 等按规则找 storage 用）。 */
    public static String jsonByTitle(String title) {
        JSONObject json = jsonOfTitle(title);
        return json == null ? null : json.toString();
    }

    /** 回写某条规则的 storage 字段（$.setItem / $.clearItem 用），只改这一个字段。 */
    public static boolean saveStorage(String title, String storage) {
        JSONObject json = jsonOfTitle(title);
        if (json == null) return false;
        File dir = dirOf(safeId(title));
        if (!dir.exists() && !dir.mkdirs()) return false;
        try {
            json.put("storage", storage);
            boolean ok = writeRule(new File(dir, "rule.json"), json);
            SpiderDebug.log(TAG, "saveStorage title=%s len=%d ok=%s", title, storage == null ? 0 : storage.length(), String.valueOf(ok));
            return ok;
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "saveStorage fail title=%s msg=%s", title, e.getMessage());
            return false;
        }
    }

    private static JSONObject jsonOfTitle(String title) {
        JSONObject json = rule(safeId(title));
        if (json != null && title.equals(json.optString("title"))) return json;
        for (String item : allRuleJson()) {
            JSONObject object = null;
            try {
                object = new JSONObject(item);
            } catch (Throwable ignored) {
            }
            if (object != null && title.equals(object.optString("title"))) return object;
        }
        return null;
    }

    public static boolean delete(String id) {
        File dir = dirOf(id);
        if (dir.exists()) return deleteTree(dir);
        return true;
    }

    private static boolean deleteTree(File file) {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) for (File child : children) deleteTree(child);
        }
        return file.delete();
    }

    private static String safeId(String name) {
        String id = name.replaceAll("[\\\\/:*?\"<>|\\s]+", "_");
        return id.length() > 64 ? id.substring(0, 40) + "_" + com.github.catvod.utils.Util.md5(name).substring(0, 8) : id;
    }

    private static boolean isZip(byte[] bytes) {
        return bytes != null && bytes.length > 4 && (bytes[0] & 0xFF) == 0x50 && (bytes[1] & 0xFF) == 0x4B;
    }

    private static byte[] readAll(java.io.InputStream in) throws Exception {
        try (java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int len;
            while ((len = in.read(buf)) > 0) out.write(buf, 0, len);
            return out.toByteArray();
        }
    }

    /**
     * 读一个 JSON 文件，三种结果必须分开：
     * <ul>
     *   <li>文件不在 / 内容为空 → 空对象，表示"还没有"；</li>
     *   <li>内容在但解析不了 → {@code null}，表示"读坏了"；</li>
     *   <li>正常 → 解析结果。</li>
     * </ul>
     *
     * <p>以前把后两种都返回空对象：调用方拿到"空规则"再回写，就把一条完好的规则抹成空壳
     * （站点还在列表里、点进去 0 条），而且再也回不来了。损坏必须能被识别出来。
     */
    private static JSONObject readJson(File file) {
        if (file == null || !file.exists()) return new JSONObject();
        try {
            String text = Path.read(file);
            if (text == null) return new JSONObject();
            String body = text.trim();
            if (body.startsWith("\ufeff")) body = body.substring(1);
            if (body.isEmpty()) return new JSONObject();
            return new JSONObject(body);
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "readJson 解析失败 file=%s msg=%s", file.getAbsolutePath(), e.getMessage());
            return null;
        }
    }

    /**
     * 写规则文件：先落 {@code .tmp}，校验能原样解析回来，再把旧文件挪成 {@code .bak}、把 tmp 顶上。
     *
     * <p>{@code new FileOutputStream(file)} 直接覆盖是这条链路最危险的地方：写到一半被杀（切后台、
     * 进程回收、断电），文件就成了半截 JSON；下一次读到"空规则"再回写，整条规则永久变空壳。
     * 现在任何一次坏写都只影响 .tmp，正式文件要么是旧内容、要么是校验过的新内容，且始终留一份 .bak。
     */
    private static boolean writeRule(File file, JSONObject json) {
        if (file == null || json == null || json.length() == 0) return false;
        File dir = file.getParentFile();
        if (dir != null && !dir.exists() && !dir.mkdirs()) return false;
        byte[] data;
        try {
            data = json.toString(2).getBytes(StandardCharsets.UTF_8);
        } catch (org.json.JSONException e) {
            SpiderDebug.log(TAG, "writeRule 序列化失败 file=%s err=%s", file.getAbsolutePath(), e.toString());
            return false;
        }
        File tmp = new File(dir, file.getName() + ".tmp");
        File bak = new File(dir, file.getName() + ".bak");
        Path.write(tmp, data);
        if (!tmp.exists() || tmp.length() != data.length) {
            SpiderDebug.log(TAG, "writeRule 落盘不完整 file=%s want=%d got=%d", file.getAbsolutePath(), data.length, tmp.length());
            tmp.delete();
            return false;
        }
        JSONObject check = readJson(tmp);
        if (check == null || !TextUtils.equals(check.optString("title"), json.optString("title"))) {
            SpiderDebug.log(TAG, "writeRule 回读校验失败，放弃写入 file=%s", file.getAbsolutePath());
            tmp.delete();
            return false;
        }
        try {
            if (file.exists()) {
                bak.delete();
                if (!file.renameTo(bak)) Path.copy(file, bak);
            }
            if (tmp.renameTo(file)) return true;
            // tmp 顶不上：把备份还原成正式文件，别让站点直接消失
            if (bak.exists()) bak.renameTo(file);
            SpiderDebug.log(TAG, "writeRule 替换失败 file=%s", file.getAbsolutePath());
            tmp.delete();
            return false;
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "writeRule 异常 file=%s msg=%s", file.getAbsolutePath(), e.getMessage());
            return false;
        }
    }
}
