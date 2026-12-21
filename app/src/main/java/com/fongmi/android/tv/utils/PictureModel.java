package com.fongmi.android.tv.utils;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 图集图片的 Glide 数据源：地址 + 该图需要的请求头（Referer/Cookie/UA 等）。
 *
 * <p>为什么单独定义一个 model：这些图床在项目自带的 Glide 网络栈上会卡死（只打一行 proxy 选择
 * 日志就没下文），必须走我们验证过的客户端。Glide 允许为自定义 model 注册 ModelLoader，
 * 这样下载交给我们、缓存/解码/线程/生命周期交给 Glide。{@link #toString()} 就是磁盘缓存的键。
 */
public final class PictureModel {

    private final String url;
    private final Map<String, String> headers;

    public PictureModel(String url, Map<String, String> headers) {
        this.url = url == null ? "" : url;
        Map<String, String> copy = new LinkedHashMap<>();
        if (headers != null) for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) continue;
            copy.put(entry.getKey(), entry.getValue());
        }
        this.headers = Collections.unmodifiableMap(copy);
    }

    public String getUrl() {
        return url;
    }

    public Map<String, String> getHeaders() {
        return headers;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof PictureModel)) return false;
        PictureModel other = (PictureModel) o;
        return url.equals(other.url) && headers.equals(other.headers);
    }

    @Override
    public int hashCode() {
        return url.hashCode() * 31 + headers.hashCode();
    }

    /** Glide 用 model 的字符串作缓存键：只放地址，缓存与请求头无关。 */
    @Override
    public String toString() {
        return url;
    }
}
