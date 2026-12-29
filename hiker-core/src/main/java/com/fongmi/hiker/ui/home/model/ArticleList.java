package com.fongmi.hiker.ui.home.model;

import com.fongmi.hiker.ui.home.model.extra.BaseExtra;

import java.io.Serializable;

/** 列表项（海报/条目）模型。字段与 hiker 原模型对齐：title/desc/pic/url/type/content/descMore/img。 */
public class ArticleList implements Serializable {

    private String title;
    private String desc;
    private String pic;
    private String url;
    private String type;
    private String content;
    private String descMore;
    private String img;
    private String extra;
    private BaseExtra baseExtra;

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getDesc() { return desc; }
    public void setDesc(String desc) { this.desc = desc; }
    public String getPic() { return pic; }
    public void setPic(String pic) { this.pic = pic; }
    public String getUrl() { return url; }
    public void setUrl(String url) { this.url = url; }
    public String getType() { return type; }
    public void setType(String type) { this.type = type; }
    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }
    public String getDescMore() { return descMore; }
    public void setDescMore(String descMore) { this.descMore = descMore; }
    public String getImg() { return img; }
    public void setImg(String img) { this.img = img; }
    public String getExtra() { return extra; }
    public void setExtra(String extra) { this.extra = extra; }
    public BaseExtra getBaseExtra() { return baseExtra; }
    public void setBaseExtra(BaseExtra baseExtra) { this.baseExtra = baseExtra; }
}
