package com.fongmi.hiker.ui.home.model.extra;

import java.io.Serializable;

/** 条目附加信息（影片信息、线路等由 extra 子类承载）。 */
public class BaseExtra implements Serializable {

    private String id;
    private String title;
    private String desc;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getDesc() { return desc; }
    public void setDesc(String desc) { this.desc = desc; }
}
