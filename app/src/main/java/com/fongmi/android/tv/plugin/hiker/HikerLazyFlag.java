package com.fongmi.android.tv.plugin.hiker;

import android.text.TextUtils;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.Flag;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.utils.Task;
import com.github.catvod.crawler.SpiderDebug;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 海阔「懒加载线路」在原生详情页的取数。
 *
 * <p>规则把长篇切成「1-50 / 51-100 …」若干段，每段要替用户点一次 chip 重跑整页脚本（实测 1 秒以上），
 * 所以 {@link HikerSpider} 在详情里只交线路名、剧集留空（{@code lazy_lines}），
 * 等用户真的切到那一段时再由宿主取一次（{@code Spider.lineContent}）。
 *
 * <p>以前只有 TMDB 详情页实现了这一段取数，原生详情页（双端 VideoActivity）拿到空剧集表就直接
 * 绑成空选集：点分段 chip 什么都不发生，列表也不换段。取数逻辑只写这一份，两个端都调这里。
 */
public final class HikerLazyFlag {

    private static final String TAG = "hiker-lazy";
    /** 只有海阔规则会产出「只有名字的线路」，别的源不必为一张空表去敲一次 spider。 */
    private static final String SITE_PREFIX = "HIKER_";
    /** 连点同一条线路只发一次请求（取数要重跑整页脚本，连点等于连跑）。 */
    private static final Set<String> IN_FLIGHT = Collections.synchronizedSet(new HashSet<String>());

    public interface Callback {

        /**
         * @param episodes 取到的剧集；失败时为空表
         * @param error    失败原因（成功时是空串）
         */
        void onResult(Flag flag, List<Episode> episodes, String error);
    }

    private HikerLazyFlag() {
    }

    /** 这条线路是不是「详情里只有名字、剧集待取」的那种。 */
    public static boolean needsFetch(String key, Flag flag) {
        if (flag == null || TextUtils.isEmpty(key) || !key.startsWith(SITE_PREFIX)) return false;
        List<Episode> episodes = flag.getEpisodes();
        return episodes == null || episodes.isEmpty();
    }

    /**
     * 取一条懒加载线路的剧集，结果回主线程交给 {@link Callback}。
     *
     * <p>回调里要自己判 Activity 是否还活着：取数期间用户可能已经返回。
     */
    public static void fetch(String key, String vodId, Flag flag, Callback callback) {
        if (callback == null || !needsFetch(key, flag) || TextUtils.isEmpty(vodId)) return;
        final String name = flag.getFlag() == null ? "" : flag.getFlag().trim();
        if (TextUtils.isEmpty(name)) return;
        final String token = key + "\u0000" + vodId + "\u0000" + name;
        if (!IN_FLIGHT.add(token)) return;
        Task.execute(() -> {
            List<Episode> loaded = null;
            String error = "";
            try {
                Result line = SiteApi.lineContent(key, vodId, name);
                Vod vod = line == null || line.getList().isEmpty() ? null : line.getVod();
                Flag fresh = vod == null || vod.getFlags().isEmpty() ? null : vod.getFlags().get(0);
                List<Episode> episodes = fresh == null ? null : fresh.getEpisodes();
                if (episodes != null && !episodes.isEmpty()) loaded = new ArrayList<>(episodes);
                else error = "返回空剧集";
            } catch (Throwable e) {
                error = e.toString();
            }
            final List<Episode> result = loaded;
            final String reason = error;
            SpiderDebug.log(TAG, "懒加载线路取数 key=%s flag=%s episodes=%d %s",
                    key, name, result == null ? 0 : result.size(), reason);
            IN_FLIGHT.remove(token);
            App.post(() -> callback.onResult(flag, result, reason));
        });
    }
}
