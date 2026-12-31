package com.fongmi.hiker.engine;

import android.text.TextUtils;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 海阔的「播放列表文本」解析。
 *
 * <p>海阔末层拿到的不是单个地址，而是一段可以带多线路、多剧集的文本，常见写法：
 * <ul>
 *   <li>{@code 剧集名$地址}：一行一集；</li>
 *   <li>多行文本：每行一条 {@code 剧集名$地址}；</li>
 *   <li>{@code $$$} 分隔线路，线路内再按行分集；</li>
 *   <li>{@code {"names":["线路1"],"urls":["…"]}}：hiker 的 {@code PlayData}，一条 url 就是一条线路，
 *       没给名字时按 {@code 线路N} 补（同 {@code HttpParser.getPlayData}）；</li>
 *   <li>{@code {urls:[…]}}（玉米这类采集源）：同样按线路处理。</li>
 * </ul>
 *
 * <p>拆分时 {@code $} 只当分隔符用在「名字$地址」这一处：地址本身含 {@code $} 时按「第一个以
 * http/magnet/ftp/ed2k/hiker/x5 开头的段」作为地址起点，避免把 {@code wsSecret=…$…} 之类拆坏。
 * 地址末尾的 {@code ;{cookie@…}} 请求头原样保留，交给播放侧解析。
 */
public final class PlayListParser {

    /** 一条线路（一条线路下有若干剧集）。 */
    public static final class Line {
        public final String name;
        public final List<Episode> episodes;

        Line(String name, List<Episode> episodes) {
            this.name = name;
            this.episodes = episodes;
        }
    }

    /** 一集。 */
    public static final class Episode {
        public final String name;
        public final String url;

        Episode(String name, String url) {
            this.name = name;
            this.url = url;
        }
    }

    private PlayListParser() {
    }

    /** 给宿主用：拼一条线路 / 一集，避免暴露构造细节。 */
    public static Line newLine(String name, List<Episode> episodes) {
        return new Line(name, episodes);
    }

    public static Episode newEpisode(String name, String url) {
        return new Episode(name, url);
    }

    public static List<Line> parse(String raw) {
        List<Line> lines = new ArrayList<>();
        if (TextUtils.isEmpty(raw)) return lines;
        String text = raw.trim();
        JSONObject playData = asPlayData(text);
        if (playData != null) {
            JSONArray urls = playData.getJSONArray("urls");
            JSONArray names = playData.getJSONArray("names");
            if (urls != null && urls.size() > 0) {
                if (names == null || names.size() == 0) {
                    // 没给线路名：这些 url 是同一部片的第 1..N 集（玉米这类采集源就这么塞
                    // url:{urls:[集1,集2,…]}），必须并成一条线路的多集，否则每集各成一条线路，
                    // 播完就没有「下一集」可切，只能重播本集。
                    return List.of(new Line("hiker", urlsToEpisodes(urls)));
                }
                for (int i = 0; i < urls.size(); i++) {
                    String lineName = i < names.size() && !TextUtils.isEmpty(names.getString(i))
                            ? names.getString(i).trim() : "线路" + (i + 1);
                    List<Episode> episodes = episodesOf(urls.getString(i));
                    if (!episodes.isEmpty()) lines.add(new Line(lineName, episodes));
                }
                return lines;
            }
        }
        String[] blocks = text.split("\\$\\$\\$");
        for (int i = 0; i < blocks.length; i++) {
            List<Episode> episodes = episodesOf(blocks[i]);
            if (episodes.isEmpty()) continue;
            String lineName = blocks.length == 1 ? "hiker" : "线路" + (i + 1);
            lines.add(new Line(lineName, episodes));
        }
        return lines;
    }

    /**
     * 只要一个地址时的取法（hiker {@code HttpParser.getPosUrl}）：第一条线路的第一集。
     * 纯地址原样返回。
     */
    public static String firstUrl(String raw) {
        if (TextUtils.isEmpty(raw)) return "";
        String text = raw.trim();
        // JSON 播放数据（{"names":[…],"urls":[…],"headers":[…]}）既没有 $ 也没有换行，
        // 但它绝不是一条地址：直接原样返回，整段 JSON 就会被当 URL 交给播放器
        // （全能影视这类规则就是这种形态，表现是「这一集没有解析出可播放的地址」）。
        if (!text.startsWith("{") && !text.contains("$") && !text.contains("\n")) return text;
        List<Line> lines = parse(text);
        if (lines.isEmpty()) return text;
        List<Episode> episodes = lines.get(0).episodes;
        return episodes.isEmpty() ? text : episodes.get(0).url;
    }

    /**
     * 播放数据里带的请求头（hiker {@code PlayData.headers}）。
     *
     * <p>规则把 Referer/UA 塞在这段 JSON 里时，播放器必须带上，否则站点直接 403。
     * 两种写法都认：{@code {"headers":{…}}} 与 {@code {"headers":[{…}]}}。
     */
    public static Map<String, String> headersOf(String raw) {
        if (TextUtils.isEmpty(raw)) return null;
        JSONObject playData = asPlayData(raw.trim());
        if (playData == null) return null;
        Object header = playData.get("headers");
        JSONObject object = null;
        if (header instanceof JSONObject) {
            object = (JSONObject) header;
        } else if (header instanceof JSONArray) {
            JSONArray array = (JSONArray) header;
            if (array.size() > 0 && array.get(0) instanceof JSONObject) object = array.getJSONObject(0);
        }
        if (object == null) return null;
        Map<String, String> result = new LinkedHashMap<>();
        for (String key : object.keySet()) {
            String value = object.getString(key);
            if (!TextUtils.isEmpty(key) && !TextUtils.isEmpty(value)) result.put(key, value);
        }
        return result.isEmpty() ? null : result;
    }

    /** 一串地址 → 同一线路下的剧集：单条地址就是一集，本身是播放列表的再展开。 */
    private static List<Episode> urlsToEpisodes(JSONArray urls) {
        List<Episode> episodes = new ArrayList<>();
        for (int i = 0; i < urls.size(); i++) {
            String raw = urls.getString(i);
            if (TextUtils.isEmpty(raw) || TextUtils.isEmpty(raw.trim())) continue;
            String text = raw.trim();
            if (text.contains("$") || text.contains("\n") || text.contains("$$$")) {
                List<Episode> parsed = episodesOf(text);
                if (!parsed.isEmpty()) {
                    episodes.addAll(parsed);
                    continue;
                }
            }
            addEpisode(episodes, "", text);
        }
        return episodes;
    }

    /** 一段文本（可能是一行、也可能是多行）→ 这一条线路下的剧集。 */
    public static List<Episode> episodesOf(String block) {
        List<Episode> episodes = new ArrayList<>();
        if (TextUtils.isEmpty(block)) return episodes;
        String text = block.trim();
        JSONObject playData = asPlayData(text);
        if (playData != null) {
            JSONArray urls = playData.getJSONArray("urls");
            JSONArray names = playData.getJSONArray("names");
            if (urls != null) {
                for (int i = 0; i < urls.size(); i++) {
                    String name = names != null && i < names.size() ? names.getString(i) : "";
                    addEpisode(episodes, name, urls.getString(i));
                }
                return episodes;
            }
        }
        String[] rows = text.split("\\r?\\n");
        if (text.startsWith("@lazyRule=") && !hasNamedEpisodeRow(rows)) {
            // 整段就是一段点击脚本：脚本里的换行是排版，不是「一行一集」的分隔。
            // 以前按换行拆（胖大AV 日志实证 lines=1 episodes=8），拼出来的地址是
            // 「@lazyRule=.js:((…)=>{#第2集$var domain = …」——脚本被 #第N集$ 劈开，
            // 播放时 Rhino 报「不允许的字符：#」，这一集必然取不到流。
            // 一行一集的多集列表不受影响：那种每行都以「集名$」开头，见 hasNamedEpisodeRow。
            addEpisode(episodes, "", text);
            return episodes;
        }
        for (String row : rows) {
            if (TextUtils.isEmpty(row) || TextUtils.isEmpty(row.trim())) continue;
            addLine(episodes, row.trim());
        }
        return episodes;
    }

    /** 多行里只要有一行是「短名$…」，这段就是一行一集的多集列表，不能整段当一条脚本。 */
    private static boolean hasNamedEpisodeRow(String[] rows) {
        for (String row : rows) {
            int dollar = row.indexOf('$');
            if (dollar > 0 && isPlainEpisodeName(row.substring(0, dollar))) return true;
        }
        return false;
    }

    /** 单行 {@code 名字$地址}；同一行里用 {@code #} 拼多集的也按多集拆。 */
    private static void addLine(List<Episode> out, String row) {
        String text = row.trim();
        String[] sharp = text.split("#");
        if (sharp.length > 1) {
            // 只有「每段都是 短名$地址」才算多集拼串。
            // 4K影视 这类规则的一条集地址本身就是一段多行 JS（脚本里带 # 和 { }），
            // 按 # 硬拆会把一条地址切成好几集，拼回去时 addEpisode 还会补「第N集」，
            // 脚本语法直接被写坏 → 这条线路取不到地址 → 退化去嗅探网页。
            if (looksLikeEpisodeList(sharp)) {
                for (String part : sharp) addLine(out, part);
                return;
            }
        }
        JSONObject playData = asPlayData(text);
        if (playData != null) {
            JSONArray urls = playData.getJSONArray("urls");
            JSONArray names = playData.getJSONArray("names");
            if (urls != null) {
                for (int i = 0; i < urls.size(); i++) {
                    String name = names != null && i < names.size() ? names.getString(i) : "";
                    addEpisode(out, name, urls.getString(i));
                }
                return;
            }
        }
        if (text.contains("@lazyRule=") && !looksLikeEpisodeList(sharp)) {
            // 整段就是一段点击脚本：它就是一条地址，不参与 $ 切分。
            addEpisode(out, "", text);
            return;
        }
        int cut = indexOfUrlSegment(text);
        if (cut > 0 && isPlainEpisodeName(text.substring(0, cut))) {
            String name = text.substring(0, cut).trim();
            String url = text.substring(cut).trim();
            JSONObject named = asPlayData(url);
            if (named != null) {
                // 名字$ {urls,names} 形态：名字用于兜底，真实的集名在 JSON 里。
                JSONArray urls = named.getJSONArray("urls");
                JSONArray names = named.getJSONArray("names");
                if (urls != null) {
                    for (int i = 0; i < urls.size(); i++) {
                        String n = names != null && i < names.size() ? names.getString(i) : "";
                        addEpisode(out, n, urls.getString(i));
                    }
                    return;
                }
            }
            addEpisode(out, name, url);
        } else {
            addEpisode(out, "", text);
        }
    }

    /**
     * 这一段是不是「第1集$… #第2集$…」那种多集拼串。
     *
     * <p>判据只看结构：每段都必须是「短名字 + $ + 有内容」，且名字里不能出现 JS 的花括号、
     * 圆括号、分号、引号、换行。规则返回的脚本地址这几个字符一定会有，用来兜住误拆。
     */
    private static boolean looksLikeEpisodeList(String[] parts) {
        if (parts == null || parts.length < 2) return false;
        for (String part : parts) {
            int dollar = part.indexOf('$');
            if (dollar <= 0) return false;
            if (!isPlainEpisodeName(part.substring(0, dollar))) return false;
            if (part.substring(dollar + 1).trim().isEmpty()) return false;
        }
        return true;
    }

    /** 集名形态：短、无脚本特征。{@code 第1集}、{@code 01}、{@code 正片} 都算，脚本片段不算。 */
    private static boolean isPlainEpisodeName(String name) {
        if (name == null) return false;
        String n = name.trim();
        if (n.isEmpty() || n.length() > 24) return false;
        for (String bad : new String[]{"{", "}", "(", ")", ";", "\n", "\r", "\"", "=>", "return", "function"}) {
            if (n.contains(bad)) return false;
        }
        return true;
    }

    /**
     * 找「地址起点」在字符串里的下标：第一个以 http/https/magnet/thunder/ftp/ed2k/hiker/x5 开头、
     * 且前面紧挨 {@code $} 的段。找不到返回 -1。
     */
    private static int indexOfUrlSegment(String text) {
        int from = 0;
        while (true) {
            int dollar = text.indexOf('$', from);
            if (dollar < 0) return -1;
            int start = dollar + 1;
            String rest = text.substring(start);
            if (isUrlStart(rest)) return start;
            from = start;
        }
    }

    private static boolean isUrlStart(String s) {
        String t = s.trim().toLowerCase();
        // 不认 "{"：规则的一条集地址可以是多行 JS，脚本里全是花括号，
        // 认了它就会把一条脚本切成好几集（4K影视 那条线路断掉就是这个原因）。
        // JSON 形态的播放数据只从整段文本开头识别，见 asPlayData。
        return t.startsWith("http://") || t.startsWith("https://") || t.startsWith("magnet:")
                || t.startsWith("thunder:") || t.startsWith("ftp://") || t.startsWith("ed2k:")
                || t.startsWith("hiker://") || t.startsWith("x5://") || t.startsWith("file://")
                || t.startsWith("webview://");
    }

    private static void addEpisode(List<Episode> out, String name, String url) {
        if (TextUtils.isEmpty(url) || TextUtils.isEmpty(url.trim())) return;
        String u = url.trim();
        String n = name == null ? "" : name.trim();
        if (TextUtils.isEmpty(n)) n = "第" + (out.size() + 1) + "集";
        out.add(new Episode(n, u));
    }

    private static JSONObject asPlayData(String text) {
        if (TextUtils.isEmpty(text) || !text.startsWith("{") || !text.endsWith("}")) return null;
        try {
            JSONObject json = JSONObject.parseObject(text);
            if (json != null && json.containsKey("urls")) return json;
        } catch (Throwable e) {
            // 落到下面的宽松解析：规则拿 JS 对象直接拼地址是常态，不是异常。
        }
        // 规则常写成 "x5Play://" + {urls:[…],names:[…],headers:[{…}]} —— 这是 JS 对象，
        // key 没有引号，值里的 UA/Referer 又带 : / ; 这类字符。不补引号，整包就解析不出来，
        // 播放页只能报「播放地址加载失败」。
        try {
            JSONObject json = JSONObject.parseObject(quoteBareKeys(text));
            return json != null && json.containsKey("urls") ? json : null;
        } catch (Throwable e) {
            return null;
        }
    }

    /** 给 {@code {urls:…,names:…}} 这种 JS 对象的裸 key 补引号；已在引号里的不动。 */
    private static String quoteBareKeys(String text) {
        return text.replaceAll("([{,])\\s*([A-Za-z_$][A-Za-z0-9_$\\-]*)\\s*:", "$1\"$2\":");
    }
}
