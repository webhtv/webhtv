package com.fongmi.hiker.ui.home.model;

import com.alibaba.fastjson.annotation.JSONField;

import java.io.Serializable;

/** 子页/翻页规则（hiker 原模型字段名保持一致）。 */
public class ArticleListPageRule implements Serializable {

    @JSONField(name = "title")
    private String title;
    /** 页面表里的 path，就是 hiker 用来命中 {@code hiker://page/<path>} 的键。 */
    @JSONField(name = "path")
    private String path;
    @JSONField(name = "url")
    private String url;
    @JSONField(name = "col_type")
    private String col_type;
    /** 海阔导出的 pages 表里键名是 {@code rule}（不是 find_rule），这里按原样对齐。 */
    @JSONField(name = "rule")
    private String rule;
    /** 少数历史包里写成 find_rule，留一个备字段兜底。 */
    @JSONField(name = "find_rule")
    private String find_rule;
    @JSONField(name = "preRule")
    private String preRule;
    @JSONField(name = "detail_find_rule")
    private String detail_find_rule;
    @JSONField(name = "detail_col_type")
    private String detail_col_type;
    private String parent;
    @JSONField(name = "parentRule")
    private String parentRule;
    private String params;

    public String getPath() { return path; }
    public void setPath(String path) { this.path = path; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getUrl() { return url; }
    public void setUrl(String url) { this.url = url; }
    public String getCol_type() { return col_type; }
    public void setCol_type(String col_type) { this.col_type = col_type; }
    public String getRule() {
        if (rule != null && rule.length() > 0) return rule;
        return find_rule;
    }
    public void setRule(String rule) { this.rule = rule; }
    public String getPreRule() { return preRule; }
    public void setPreRule(String preRule) { this.preRule = preRule; }
    public String getDetail_find_rule() { return detail_find_rule; }
    public void setDetail_find_rule(String detail_find_rule) { this.detail_find_rule = detail_find_rule; }
    public String getDetail_col_type() { return detail_col_type; }
    public void setDetail_col_type(String detail_col_type) { this.detail_col_type = detail_col_type; }
    public String getParent() { return parent; }
    public void setParent(String parent) { this.parent = parent; }
    public String getParentRule() { return parentRule; }
    public void setParentRule(String parentRule) { this.parentRule = parentRule; }
    public String getParams() { return params; }
    public void setParams(String params) { this.params = params; }
}
