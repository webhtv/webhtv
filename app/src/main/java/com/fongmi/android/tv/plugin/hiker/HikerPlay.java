package com.fongmi.android.tv.plugin.hiker;

import android.text.TextUtils;

import com.fongmi.hiker.compat.HikerHost;
import com.fongmi.hiker.engine.PlayListParser;
import com.github.catvod.crawler.SpiderDebug;

import java.lang.ref.WeakReference;
import java.util.Map;

/**
 * 海阔规则的播放桥（main 源集，双端共用）。
 *
 * <p>手册 {@code refreshVideoUrl(url, reset)}：规则算出新地址后要求「换掉当前这一集的地址继续播」。
 * 宿主没有「一边解一边换流」的热替换入口，但有「换 Result 但保留播放位置」的既有链路
 * （播放页换线路/换内核走的就是它），所以这里把规则请求转给当前正在播放的页面，
 * 由 {@code VideoActivity}（手机端/电视端各一份）落到那条链路上。
 *
 * <p>用弱引用持有，播放页销毁后桥自然失效，不会把已结束的会话拖住。
 */
public final class HikerPlay implements HikerHost.PlayBridge {

    private static final String TAG = "hiker";

    /** 播放页实现：把当前这一集换成新地址继续播；返回 false 表示当前无法接管。 */
    public interface Refresher {
        boolean refreshPlayUrl(String url, Map<String, String> headers, boolean reset);
    }

    private static volatile WeakReference<Refresher> current;

    /**
     * 海阔地址上的 {@code #标记#}（手册 help_tag 全表）。
     *
     * <p>它们只给海阔自己的界面看，请求/播放前本体 {@code UrlDetector.clearTag} 会全部删掉。
     * 宿主以前只删 4 个，漏掉的（{@code #immersiveTheme#}、{@code #background#}、{@code #pre#}…）
     * 会留在地址里被播放器当成 URL 的 fragment，取流直接失败。
     */
    private static final String[] TAGS = {
            "#noLoading#", "#noHistory#", "#noRecordHistory#",
            "#ignoreVideo=true#", "#isVideo=true#", "#ignoreImg=true#",
            "#isMusic=true#", "#ignoreMusic=true#", "#isLive=true#",
            "#immersiveTheme#", "#fullTheme#", "#readTheme#", "#gameTheme#",
            "#autoPage#", "#autoCache#", "#noRefresh#", "#background#",
            "#pre#", "#noPre#", "#originalSize#", "#memoryPage#"
    };

    /**
     * 剥掉地址上的海阔标记。
     *
     * <p>特殊的是 {@code #concat#}：它不是标记而是分隔符，规则用它把多个分段视频连成一个地址，
     * 海阔播放器顺序连播。宿主没有连播入口，只取第一段播，其余记日志——
     * 不切掉的话 {@code #concat#} 之后会被播放器当成 fragment，连第一段都取不到。
     */
    public static String stripTags(String url) {
        if (TextUtils.isEmpty(url)) return url;
        String out = url.trim();
        int concat = out.indexOf("#concat#");
        if (concat > 0) {
            SpiderDebug.log(TAG, "地址含 %d 段 #concat# 分段，宿主只播第一段",
                    out.split("#concat#").length);
            out = out.substring(0, concat);
        }
        for (String tag : TAGS) {
            if (out.contains(tag)) out = out.replace(tag, "");
        }
        return out.trim();
    }

    /**
     * 剥掉海阔的 {@code x5Play://}。
     *
     * <p>它不是地址协议，是「播放包」前缀：本体 {@code UrlDetector.clearTag} 第一件事就是
     * {@code replaceOnce("x5Play://", "")}，剩下的 {@code {urls:[…],names:[…],headers:[…]}}
     * 交给 {@code HttpParser.getPlayData} 解析成线路/剧集/请求头。
     * 宿主以前不剥，整串 {@code x5Play://{…}} 被当成播放地址丢给播放器，
     * 表现就是「播放地址加载失败」（日志：取到的不是 http(s) 地址）。
     */
    public static String stripPlayScheme(String url) {
        if (TextUtils.isEmpty(url)) return url;
        String out = url.trim();
        if (out.startsWith("x5Play://")) out = out.substring("x5Play://".length()).trim();
        return out;
    }

    /**
     * 把一个可能带 {@code x5Play://} 的播放包解析成真正的可播地址。
     *
     * @param headers 规则随包给的请求头（Referer/UA）会合并进这个 Map，缺了站点会直接拒流。
     * @return 可播地址；不是播放包时原样返回（只剥前缀）。
     */
    public static String resolve(String raw, Map<String, String> headers) {
        String url = stripTags(stripPlayScheme(raw));
        if (TextUtils.isEmpty(url) || !url.startsWith("{")) return url;
        Map<String, String> own = PlayListParser.headersOf(url);
        if (own != null && !own.isEmpty() && headers != null) headers.putAll(own);
        String first = PlayListParser.firstUrl(url);
        if (TextUtils.isEmpty(first)) return url;
        SpiderDebug.log(TAG, "播放包解析 url=%s headers=%d",
                first.substring(0, Math.min(120, first.length())), own == null ? 0 : own.size());
        return stripTags(stripPlayScheme(first));
    }

    public static void install() {
        HikerHost.setPlayBridge(new HikerPlay());
    }

    /** 播放页起播后挂上自己（后挂的覆盖先挂的：只有一个前台播放页）。 */
    public static void attach(Refresher refresher) {
        current = refresher == null ? null : new WeakReference<>(refresher);
    }

    public static void detach(Refresher refresher) {
        Refresher active = active();
        if (active != null && active == refresher) current = null;
    }

    private static Refresher active() {
        WeakReference<Refresher> reference = current;
        return reference == null ? null : reference.get();
    }

    @Override
    public boolean refresh(String url, Map<String, String> headers, boolean reset) {
        Refresher refresher = active();
        if (refresher == null) {
            SpiderDebug.log(TAG, "refreshVideoUrl 当前没有正在播放的页面，已忽略 url=%s", url);
            return false;
        }
        return refresher.refreshPlayUrl(url, headers, reset);
    }
}
