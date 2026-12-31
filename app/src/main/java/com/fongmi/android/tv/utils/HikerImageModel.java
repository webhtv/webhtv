package com.fongmi.android.tv.utils;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 海阔规则图片的 Glide 数据源：地址 + 请求头 + 解密脚本（{@code @js=}）。
 *
 * <p>手册「$.fn.image / 图片解密」：条目/详情里的图片地址可以写成
 * {@code http://…/a.jpg@headers={"Referer":"…"}@js=(input)=>{…}}，其中 {@code @js=}
 * 是一段拿 {@code InputStream} 返回 {@code InputStream} 的脚本，用来解出真实图片字节。
 * 这类图不能当普通 URL 处理，必须带着脚本走 {@link HikerImageLoader}。
 */
public final class HikerImageModel {

    private final String url;
    private final Map<String, String> headers;
    private final String js;

    public HikerImageModel(String url, Map<String, String> headers, String js) {
        this.url = url == null ? "" : url;
        Map<String, String> copy = new LinkedHashMap<>();
        if (headers != null) for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) continue;
            copy.put(entry.getKey(), entry.getValue());
        }
        this.headers = Collections.unmodifiableMap(copy);
        this.js = js == null ? "" : js;
    }

    public String getUrl() {
        return url;
    }

    public Map<String, String> getHeaders() {
        return headers;
    }

    public String getJs() {
        return js;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof HikerImageModel)) return false;
        HikerImageModel other = (HikerImageModel) o;
        return url.equals(other.url) && js.equals(other.js) && headers.equals(other.headers);
    }

    @Override
    public int hashCode() {
        return (url + "|" + js).hashCode();
    }

    /** 磁盘缓存键：地址 + 脚本（同一地址换脚本就是另一张图）。
     *  {@code v2} 是解密能力的版本标记：v1 时期 @js= 走的是「失败就回落原始字节」的老路，
     *  那些密文结果已经被 Glide 当成功图片写进磁盘缓存，只看 url+脚本 会一直命中脏缓存。 */
    @Override
    public String toString() {
        return "v2#" + url + "#js=" + js.hashCode();
    }
}
