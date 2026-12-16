package com.fongmi.android.tv.reader.source;

import android.text.TextUtils;

import com.google.gson.annotations.SerializedName;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

/**
 * Legado 书源模型。
 *
 * <p>只保存书目搜索、源浏览、详情、目录、正文需要的字段；不复制 Legado 的数据库、
 * 书源编辑器和私有运行时。字段名与 Legado 导出 JSON 对齐，旧版常见别名也接受。</p>
 */
public class LegadoSource {

    @SerializedName(value = "bookSourceName", alternate = {"name"})
    public String name = "";
    @SerializedName(value = "bookSourceUrl", alternate = {"url", "sourceUrl"})
    public String url = "";
    @SerializedName(value = "bookSourceGroup", alternate = {"group"})
    public String group = "";
    @SerializedName("bookSourceComment")
    public String comment = "";
    @SerializedName(value = "bookSourceType", alternate = {"type"})
    public int type = 0;
    @SerializedName(value = "enabled", alternate = {"enable", "isEnabled"})
    public boolean enabled = true;
    @SerializedName("header")
    public String header = "";
    @SerializedName("searchUrl")
    public String searchUrl = "";
    @SerializedName("bookUrlPattern")
    public String bookUrlPattern = "";
    @SerializedName(value = "exploreUrl", alternate = {"findUrl"})
    public String exploreUrl = "";
    @SerializedName("ruleSearch")
    public RuleSet ruleSearch = new RuleSet();
    @SerializedName(value = "ruleExplore", alternate = {"ruleFind"})
    public RuleSet ruleExplore = new RuleSet();
    @SerializedName("ruleBookInfo")
    public RuleSet ruleBookInfo = new RuleSet();
    @SerializedName("ruleToc")
    public RuleSet ruleToc = new RuleSet();
    @SerializedName("ruleContent")
    public RuleSet ruleContent = new RuleSet();
    @SerializedName("jsLib")
    public String jsLib = "";

    /** 运行期生成，不依赖用户源里的随机字段。 */
    public transient String id;

    public String id() {
        if (id == null || id.isEmpty()) {
            String stable = url == null ? "" : url.trim();
            if (stable.isEmpty()) stable = name == null ? "" : name.trim();
            id = hash(stable);
        }
        return id;
    }

    public String displayName() {
        if (!TextUtils.isEmpty(name)) return name;
        if (!TextUtils.isEmpty(url)) return url;
        return "未命名书源";
    }

    public boolean usable() {
        return enabled && !TextUtils.isEmpty(name) && !TextUtils.isEmpty(url);
    }

    public RuleSet searchRules() {
        return ruleSearch == null ? new RuleSet() : ruleSearch;
    }

    public RuleSet exploreRules() {
        return ruleExplore == null ? new RuleSet() : ruleExplore;
    }

    public RuleSet bookInfoRules() {
        return ruleBookInfo == null ? new RuleSet() : ruleBookInfo;
    }

    public RuleSet tocRules() {
        return ruleToc == null ? new RuleSet() : ruleToc;
    }

    public RuleSet contentRules() {
        return ruleContent == null ? new RuleSet() : ruleContent;
    }

    public static String hash(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] digest = md.digest((text == null ? "" : text).getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder(digest.length * 2);
            for (byte b : digest) out.append(String.format("%02x", b & 0xff));
            return out.toString();
        } catch (Throwable e) {
            return Integer.toHexString((text == null ? "" : text).hashCode());
        }
    }

    /** 一套规则。不同规则块共用这些字段，空字段不参与解析。 */
    public static class RuleSet {
        @SerializedName("checkUrl")
        public String checkUrl = "";
        @SerializedName("bookList")
        public String bookList = "";
        @SerializedName("name")
        public String name = "";
        @SerializedName("author")
        public String author = "";
        @SerializedName("kind")
        public String kind = "";
        @SerializedName("lastChapter")
        public String lastChapter = "";
        @SerializedName("updateTime")
        public String updateTime = "";
        @SerializedName("intro")
        public String intro = "";
        @SerializedName(value = "coverUrl", alternate = {"cover"})
        public String coverUrl = "";
        @SerializedName("bookUrl")
        public String bookUrl = "";
        @SerializedName("tocUrl")
        public String tocUrl = "";
        @SerializedName("init")
        public String init = "";
        @SerializedName("chapterList")
        public String chapterList = "";
        @SerializedName("chapterName")
        public String chapterName = "";
        @SerializedName("chapterUrl")
        public String chapterUrl = "";
        @SerializedName("nextTocUrl")
        public String nextTocUrl = "";
        @SerializedName("content")
        public String content = "";
        @SerializedName("nextContentUrl")
        public String nextContentUrl = "";
        @SerializedName("wordCount")
        public String wordCount = "";
        @SerializedName("canReName")
        public String canReName = "";
        @SerializedName("sourceRegex")
        public String sourceRegex = "";
        @SerializedName("replaceRegex")
        public String replaceRegex = "";
        @SerializedName("concurrentRate")
        public String concurrentRate = "";
        @SerializedName("formatJs")
        public String formatJs = "";
        @SerializedName("preUpdateJs")
        public String preUpdateJs = "";
        @SerializedName("isVip")
        public String isVip = "";
        @SerializedName("isPay")
        public String isPay = "";
        @SerializedName("isVolume")
        public String isVolume = "";
        @SerializedName("webJs")
        public String webJs = "";
        @SerializedName("title")
        public String title = "";
        @SerializedName("downloadUrls")
        public String downloadUrls = "";

        public List<String> filledNames() {
            List<String> out = new ArrayList<>();
            if (!TextUtils.isEmpty(bookList)) out.add("bookList");
            if (!TextUtils.isEmpty(name)) out.add("name");
            if (!TextUtils.isEmpty(bookUrl)) out.add("bookUrl");
            if (!TextUtils.isEmpty(chapterList)) out.add("chapterList");
            if (!TextUtils.isEmpty(content)) out.add("content");
            return out;
        }
    }
}
