package com.fongmi.hiker.ui.home.model;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.annotation.JSONField;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * 海阔视界小程序规则模型（数据契约按 hiker 原样保留 snake_case 字段名）。
 *
 * <p>原实现由 LitePal 持久化，这里只保留字段与访问器：落库/读写交给宿主（webhtv 的 HikerSiteStore）。
 */
public class ArticleListRule implements Serializable, Cloneable {

    private String title;
    private String url;
    @JSONField(name = "col_type")
    private String col_type;
    @JSONField(name = "find_rule")
    private String find_rule;
    @JSONField(name = "searchFind")
    private String searchFind;
    @JSONField(name = "search_url")
    private String search_url;
    @JSONField(name = "detail_col_type")
    private String detail_col_type;
    @JSONField(name = "detail_find_rule")
    private String detail_find_rule;
    @JSONField(name = "sdetail_col_type")
    private String sdetail_col_type;
    @JSONField(name = "sdetail_find_rule")
    private String sdetail_find_rule;
    @JSONField(name = "class_name")
    private String class_name;
    @JSONField(name = "class_url")
    private String class_url;
    @JSONField(name = "area_name")
    private String area_name;
    @JSONField(name = "area_url")
    private String area_url;
    @JSONField(name = "sort_name")
    private String sort_name;
    @JSONField(name = "sort_url")
    private String sort_url;
    @JSONField(name = "year_name")
    private String year_name;
    @JSONField(name = "year_url")
    private String year_url;
    @JSONField(name = "preRule")
    private String preRule;
    @JSONField(name = "last_chapter_rule")
    private String last_chapter_rule;
    private String group;
    private String ua;
    private String pages;
    private String params;
    private String storage;
    private String firstHeader;
    private String type;
    private String icon;
    /** 最近一次使用时间戳（$.getLastRules 按它排序；webhtv 侧由站点加载时写入）。 */
    private long lastUseTime;
    private String author;
    private String version;
    private String proxy;
    private String titleColor;
    @JSONField(name = "pageList")
    private List<ArticleListPageRule> pageList = new ArrayList<>();
    /**
     * 当前是第几页（hiker 的 {@code MY_PAGE}，第一页为 1）。只活在运行时，不落库、不参与序列化：
     * 规则里的 {@code if (MY_PAGE === 1)} 这类判断要靠它，写死或漏掉都会让首页解析直接抛错。
     */
    @JSONField(serialize = false, deserialize = false)
    private int page = 1;
    /**
     * 运行期上下文（不落库）：MY_CLASS_NAME/MY_CLASS_URL、MY_SORT_*、MY_AREA_*、MY_YEAR_*、MY_KEYWORD。
     * 这些值是"当前这次请求用的分类/排序/地区/年代/关键词"，规则里普遍直接读，缺了就是 ReferenceError。
     */
    @JSONField(serialize = false, deserialize = false)
    private java.util.Map<String, String> env = new java.util.HashMap<>();

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getUrl() { return url; }
    public void setUrl(String url) { this.url = url; }
    public String getCol_type() { return col_type; }
    public void setCol_type(String col_type) { this.col_type = col_type; }
    public String getFind_rule() { return find_rule; }
    public void setFind_rule(String find_rule) { this.find_rule = find_rule; }
    public String getSearchFind() { return searchFind; }
    public void setSearchFind(String searchFind) { this.searchFind = searchFind; }
    public String getSearch_url() { return search_url; }
    public void setSearch_url(String search_url) { this.search_url = search_url; }
    public String getDetail_col_type() { return detail_col_type; }
    public void setDetail_col_type(String detail_col_type) { this.detail_col_type = detail_col_type; }
    public String getDetail_find_rule() { return detail_find_rule; }
    public void setDetail_find_rule(String detail_find_rule) { this.detail_find_rule = detail_find_rule; }
    public String getSdetail_col_type() { return sdetail_col_type; }
    public void setSdetail_col_type(String sdetail_col_type) { this.sdetail_col_type = sdetail_col_type; }
    public String getSdetail_find_rule() { return sdetail_find_rule; }
    public void setSdetail_find_rule(String sdetail_find_rule) { this.sdetail_find_rule = sdetail_find_rule; }
    public String getClass_name() { return class_name; }
    public void setClass_name(String class_name) { this.class_name = class_name; }
    public String getClass_url() { return class_url; }
    public void setClass_url(String class_url) { this.class_url = class_url; }
    public String getArea_name() { return area_name; }
    public void setArea_name(String area_name) { this.area_name = area_name; }
    public String getArea_url() { return area_url; }
    public void setArea_url(String area_url) { this.area_url = area_url; }
    public String getSort_name() { return sort_name; }
    public void setSort_name(String sort_name) { this.sort_name = sort_name; }
    public String getSort_url() { return sort_url; }
    public void setSort_url(String sort_url) { this.sort_url = sort_url; }
    public String getYear_name() { return year_name; }
    public void setYear_name(String year_name) { this.year_name = year_name; }
    public String getYear_url() { return year_url; }
    public void setYear_url(String year_url) { this.year_url = year_url; }
    public String getPreRule() { return preRule; }
    public void setPreRule(String preRule) { this.preRule = preRule; }
    public String getLast_chapter_rule() { return last_chapter_rule; }
    public void setLast_chapter_rule(String last_chapter_rule) { this.last_chapter_rule = last_chapter_rule; }
    public String getGroup() { return group; }
    public void setGroup(String group) { this.group = group; }
    public String getUa() { return ua; }
    public void setUa(String ua) { this.ua = ua; }
    public String getPages() { return pages; }
    public void setPages(String pages) { this.pages = pages; }
    public String getParams() { return params; }
    public void setParams(String params) { this.params = params; }
    public String getEnv(String key) {
        return env == null ? "" : (env.get(key) == null ? "" : env.get(key));
    }
    public void setEnv(String key, String value) {
        if (env == null) env = new java.util.HashMap<>();
        env.put(key, value == null ? "" : value);
    }
    /**
     * 运行期上下文整份拷过去。
     *
     * <p>{@code env} 标了 {@code @JSONField(serialize=false)}，fastjson 深拷贝（{@code HikerSpider.pageScopedCopy}）
     * 复制出来的规则里这份上下文是空的，脚本里读 {@code MY_CLASS_NAME}/关键词的那几条就取空。
     * 复制规则时显式带过去，行为与本页那一份一致。
     */
    public void copyEnvFrom(ArticleListRule other) {
        if (other == null || other.env == null) return;
        this.env = new java.util.HashMap<>(other.env);
    }
    public int getPage() { return page < 1 ? 1 : page; }
    public void setPage(int page) { this.page = page < 1 ? 1 : page; }
    public String getStorage() { return storage; }
    public void setStorage(String storage) { this.storage = storage; }
    public String getFirstHeader() { return firstHeader; }
    public void setFirstHeader(String firstHeader) { this.firstHeader = firstHeader; }
    public String getType() { return type; }
    public void setType(String type) { this.type = type; }
    public String getIcon() { return icon; }
    public void setIcon(String icon) { this.icon = icon; }
    public String getAuthor() { return author; }
    public void setAuthor(String author) { this.author = author; }
    public String getVersion() { return version; }
    public void setVersion(String version) { this.version = version; }
    public String getProxy() { return proxy; }
    public void setProxy(String proxy) { this.proxy = proxy; }
    public String getTitleColor() { return titleColor; }
    public void setTitleColor(String titleColor) { this.titleColor = titleColor; }
    public List<ArticleListPageRule> getPageList() { return pageList; }
    public void setPageList(List<ArticleListPageRule> pageList) { this.pageList = pageList; }

    /** 原 LitePal save()：宿主侧无实体表，存储由站点仓储负责，这里是空实现。 */
    public boolean save() { return true; }

    public String toJson() { return JSON.toJSONString(this); }

    @Override
    public ArticleListRule clone() {
        try {
            ArticleListRule rule = (ArticleListRule) super.clone();
            rule.pageList = pageList == null ? new ArrayList<>() : new ArrayList<>(pageList);
            return rule;
        } catch (CloneNotSupportedException e) {
            return JSON.parseObject(toJson(), ArticleListRule.class);
        }
    }

    public long getLastUseTime() { return lastUseTime; }
    public void setLastUseTime(long lastUseTime) { this.lastUseTime = lastUseTime; }

    /** 原模型里用于 JS 内 _displayName 的展示名，缺省就是 title。 */
    public String getDisplayName() {
        return getTitle();
    }
}
