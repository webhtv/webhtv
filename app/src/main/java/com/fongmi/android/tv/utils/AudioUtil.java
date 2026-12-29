package com.fongmi.android.tv.utils;

import android.text.TextUtils;

import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.setting.Setting;

import java.util.Locale;

public class AudioUtil {

    /**
     * 音频文件后缀。
     *
     * <p>{@code .mflac} 是酷我音乐的无损封装（聚合大全V2 音乐模块的「无损」档就是这种地址），
     * 不在这一列时会按视频走，进视频播放器先等一次 WebView 嗅探；它是音频就只能挂音乐播放器。
     */
    private static final String[] EXTENSIONS = {".mp3", ".flac", ".mflac", ".m4a", ".aac", ".wav", ".ogg", ".oga", ".opus", ".ape", ".wma", ".amr", ".mka"};

    public static boolean isAudio(Result result) {
        if (result == null || result.getUrl().isEmpty()) return false;
        String format = result.getFormat();
        if (!TextUtils.isEmpty(format) && format.toLowerCase(Locale.ROOT).contains("audio")) return true;
        return isAudioUrl(result.getUrl().v()) || isAudioUrl(result.getRealUrl());
    }

    public static boolean isAudioSiteEnabled(String key) {
        if (TextUtils.isEmpty(key) || SiteApi.PUSH.equals(key)) return true;
        Site site = VodConfig.get().getSite(key);
        return Setting.isAudioSiteEnabled(site.getKey(), site.getName());
    }

    /**
     * 用户是否明确把这个站点从「音频站点」里关掉了（只在真的配置过音频站点时成立）。
     *
     * <p>{@link AudioConfig} 没配置过时，白名单只是一条默认猜测（名字带 {@code [音]}/{@code [听]}），
     * 那条猜测不该挡住「这一条结果本身就是音频文件」的判定；用户手点过配置，则以配置为准。
     */
    public static boolean isAudioSiteExplicitlyDisabled(String key, String name) {
        com.fongmi.android.tv.bean.AudioConfig config = com.fongmi.android.tv.bean.AudioConfig.objectFrom(Setting.getAudioConfig());
        if (!config.isConfigured()) return false;
        return !config.isSiteEnabled(key, name);
    }

    /**
     * 这一条播放结果该不该交给音乐播放器。
     *
     * <p>两种来源都算：
     * <ol>
     *   <li>站点命中音频站点（用户配置的，或默认按名字带 {@code [音]}/{@code [听]}）—— 整站按音频播；</li>
     *   <li>站点没命中，但这一条结果本身就是音频文件（{@code .flac/.mp3/.m4a/…}）—— 只这一条按音频播。</li>
     * </ol>
     *
     * <p>第 2 条是必须的：多模块源（聚合大全V2 的音乐模块）站点名里没有 {@code [音]}，白名单永远放不进来，
     * 结果 .flac 明明被 {@link #isAudioUrl} 认出来了，还是被站点白名单挡回去、落到视频播放器去嗅探。
     * 用户显式关掉过的站点仍然尊重关闭，不在这里翻转。
     */
    public static boolean shouldRouteAudio(String key, Result result) {
        // ① 命中音频站点（用户配置的，或默认按名字带 [音]/[听]）：整站按音频播
        if (isAudioSiteEnabled(key)) return true;
        // ② 用户明确把这一站从音频站点里关掉了：尊重关闭，哪怕链接是 .flac
        if (isAudioSiteExplicitlyDisabled(key, siteName(key))) return false;
        // ③ 没命中站点，但这一条结果本身就是音频文件：只这一条进音乐播放器
        return isAudio(result);
    }

    private static String siteName(String key) {
        if (TextUtils.isEmpty(key) || SiteApi.PUSH.equals(key)) return "";
        Site site = VodConfig.get().getSite(key);
        return site == null ? "" : site.getName();
    }

    public static boolean isAudioUrl(String url) {
        String text = normalize(url);
        if (text.startsWith("mp3://") || text.startsWith("music://")) return true;
        int query = text.indexOf('?');
        if (query != -1) text = text.substring(0, query);
        int fragment = text.indexOf('#');
        if (fragment != -1) text = text.substring(0, fragment);
        for (String extension : EXTENSIONS) if (text.endsWith(extension)) return true;
        return false;
    }

    public static String cleanUrl(String url) {
        if (TextUtils.isEmpty(url)) return "";
        if (url.startsWith("mp3://")) return url.substring(6);
        if (url.startsWith("music://")) return url.substring(8);
        if (url.startsWith("file://") && !url.startsWith("file:///")) return "file:///" + url.substring(7);
        return url;
    }

    private static String normalize(String url) {
        return TextUtils.isEmpty(url) ? "" : url.trim().toLowerCase(Locale.ROOT);
    }
}
