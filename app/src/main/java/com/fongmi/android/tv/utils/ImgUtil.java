package com.fongmi.android.tv.utils;

import static android.widget.ImageView.ScaleType.CENTER_CROP;
import static android.widget.ImageView.ScaleType.FIT_CENTER;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.view.View;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.bumptech.glide.Glide;
import com.bumptech.glide.RequestBuilder;
import com.bumptech.glide.load.DataSource;
import com.bumptech.glide.load.engine.GlideException;
import com.bumptech.glide.load.model.GlideUrl;
import com.bumptech.glide.load.model.LazyHeaders;
import com.bumptech.glide.request.RequestListener;
import com.bumptech.glide.request.target.Target;
import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.impl.CustomTarget;
import com.fongmi.hiker.engine.HikerImageHeaders;
import com.github.catvod.utils.Json;
import com.google.common.net.HttpHeaders;

import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import jahirfiquitiva.libs.textdrawable.TextDrawable;

public class ImgUtil {

    private static final Set<String> failed = Collections.synchronizedSet(new HashSet<>());

    public static void logo(ImageView view) {
        logo(view, VodConfig.get().getConfig().getLogo());
    }

    public static void logo(ImageView view, String logo) {
        try {
            Glide.with(view).load(UrlUtil.convert(logo)).circleCrop().override(Target.SIZE_ORIGINAL, Target.SIZE_ORIGINAL).error(R.drawable.ic_logo).into(view);
        } catch (Throwable e) {
            e.printStackTrace();
        }
    }

    public static void load(String url, CustomTarget<Bitmap> target) {
        try {
            Glide.with(App.get()).asBitmap().load(getUrl(url)).override(ResUtil.dp2px(96), ResUtil.dp2px(96)).error(R.drawable.artwork).into(target);
        } catch (Throwable e) {
            e.printStackTrace();
        }
    }

    public static void load(Context context, String url, CustomTarget<Drawable> target) {
        try {
            Glide.with(context).load(getUrl(url)).override(ResUtil.getScreenWidth(), ResUtil.getScreenHeight()).error(R.drawable.artwork).into(target);
        } catch (Throwable e) {
            e.printStackTrace();
        }
    }

    public static void load(Context context, String url, int width, int height, CustomTarget<Drawable> target) {
        try {
            Glide.with(context).load(getUrl(url)).override(width, height).error(R.drawable.artwork).into(target);
        } catch (Throwable e) {
            e.printStackTrace();
        }
    }

    public static void preload(Context context, String url) {
        if (TextUtils.isEmpty(url)) return;
        try {
            Glide.with(context).load(getUrl(url)).override(ResUtil.getScreenWidth(), ResUtil.getScreenHeight()).preload();
        } catch (Throwable e) {
            e.printStackTrace();
        }
    }

    public static void clear(ImageView view) {
        try {
            view.setImageDrawable(null);
            Glide.with(view).clear(view);
        } catch (Throwable e) {
            e.printStackTrace();
        }
    }

    public static void load(String text, String url, ImageView view) {
        load(text, url, view, true);
    }

    public static void load(String text, String url, ImageView view, boolean vod) {
        load(text, url, view, vod, 0, 0);
    }

    public static void load(String text, String url, ImageView view, int width, int height) {
        load(text, url, view, true, width, height);
    }

    public static void load(String text, String url, ImageView view, boolean vod, int width, int height) {
        load(text, url, "", view, vod, width, height);
    }

    public static void load(String text, String url, String fallbackUrl, ImageView view, boolean vod, int width, int height) {
        view.setScaleType(vod ? CENTER_CROP : FIT_CENTER);
        String fallback = TextUtils.equals(url, fallbackUrl) ? "" : fallbackUrl;
        if (!vod) view.setVisibility(TextUtils.isEmpty(url) && TextUtils.isEmpty(fallback) ? View.GONE : View.VISIBLE);
        if (TextUtils.isEmpty(url) || failed.contains(url)) {
            if (!TextUtils.isEmpty(fallback) && !failed.contains(fallback)) load(text, fallback, view, vod, width, height);
            else showTextDrawable(text, view);
        } else try {
            RequestBuilder<Drawable> builder = Glide.with(view).load(getUrl(url));
            if (!TextUtils.isEmpty(fallback) && !failed.contains(fallback)) {
                builder.listener(getFallbackListener(text, url, fallback, view, vod, width, height));
            } else {
                builder.listener(getListener(text, url, view, vod));
            }
            if (width > 0 && height > 0) builder.override(width, height);
            if (vod) builder.centerCrop().into(view);
            else builder.fitCenter().into(view);
        } catch (Throwable e) {
            e.printStackTrace();
            showTextDrawable(text, view);
        }
    }

    /** 当前进程内已经加载失败、历史卡片实际退化为标题首字的图片地址。 */
    public static boolean isFailed(@Nullable String url) {
        return !TextUtils.isEmpty(url) && failed.contains(url);
    }

    public static Object getUrl(String url) {
        if (TextUtils.isEmpty(url)) return null;
        // 8.83 GlideUtil 的顺序：#originalSize# 先剥，再看是不是本机文件，最后才处理请求头后缀。
        url = com.fongmi.hiker.engine.HikerEngine.stripImageFlags(url);
        if (url.startsWith("hiker://files/")) {
            // 本机图片：给 file://<绝对路径>，别再走 UrlUtil.convert（那会把 file:// 改写成本机服务地址）
            try {
                String local = com.fongmi.hiker.engine.HikerEngine.localImageUrl(url);
                if (!TextUtils.isEmpty(local)) return local;
            } catch (Throwable e) {
                com.github.catvod.crawler.SpiderDebug.log("hiker", "本机图片地址转换失败 url=%s err=%s", url, e.toString());
            }
        }
        url = UrlUtil.convert(url);
        if (url.startsWith("data:")) return url;
        // 海阔规则的图片写法：地址后缀 @headers={…} / @js=(input)=>{…}
        // 这类图要走带解密脚本的下载器，否则只会拿到被加密的字节
        if (url.contains("@js=") || url.contains("@headers=")) {
            try {
                String clean = com.fongmi.hiker.engine.HikerEngine.urlOfLink(url);
                java.util.Map<String, String> extra = com.fongmi.hiker.engine.HikerEngine.headersOfLink(url);
                String js = com.fongmi.hiker.engine.HikerEngine.jsOfLink(url);
                if (!TextUtils.isEmpty(clean) && (!TextUtils.isEmpty(js) || !extra.isEmpty())) {
                    return new HikerImageModel(clean, extra, js);
                }
            } catch (Throwable e) {
                com.github.catvod.crawler.SpiderDebug.log("hiker", "解析图片后缀失败 url=%s err=%s", url, e.toString());
            }
        }
        boolean hasReferer = false;
        LazyHeaders.Builder builder = new LazyHeaders.Builder();
        // 地址后缀统一交给 HikerEngine 解析（海阔 getGlideUrl 那套）：@headers={…}、
        // @Cookie=、@User-Agent=、@Referer= 四种写法一次拆完，不再在这里各写一套 split。
        java.util.Map<String, String> suffixHeaders = com.fongmi.hiker.engine.HikerEngine.headersOfLink(url);
        for (java.util.Map.Entry<String, String> entry : suffixHeaders.entrySet()) {
            String key = UrlUtil.fixHeader(entry.getKey());
            boolean isReferer = ImageHeaderPolicy.isReferer(key);
            if (isReferer) hasReferer = true;
            // `@Referer=` 值为空是「明确不带 Referer」，不能真的发一个空头出去
            if (TextUtils.isEmpty(entry.getValue())) continue;
            builder.addHeader(key, entry.getValue());
        }
        url = com.fongmi.hiker.engine.HikerEngine.urlOfLink(url);
        int directive = ImageHeaderPolicy.firstDirective(url);
        url = directive < 0 ? url : url.substring(0, directive);
        // 海阔规则图的请求头：hiker 侧剥掉地址后缀时把「这张图要什么 Referer」登记在 HikerImageHeaders。
        // 登记为空串表示规则明确写 `@Referer=`（要的就是不带 Referer），也必须算作「已有决定」，
        // 不能被后面豆瓣兜底顶掉。别的站点/插件不在表里，这里查不到就等于没这回事。
        String hikerReferer = HikerImageHeaders.referer(url);
        if (hikerReferer != null) {
            if (!TextUtils.isEmpty(hikerReferer)) builder.addHeader(HttpHeaders.REFERER, hikerReferer);
            hasReferer = true;
        }
        String referer = ImageHeaderPolicy.doubanImageReferer(url, hasReferer);
        if (!TextUtils.isEmpty(referer)) builder.addHeader(HttpHeaders.REFERER, referer);
        return TextUtils.isEmpty(url) ? null : new GlideUrl(url, builder.build());
    }

    private static Drawable getTextDrawable(String text) {
        text = TextUtils.isEmpty(text) ? "！" : text.substring(0, 1);
        return new TextDrawable.Builder().buildRoundRect(text, ColorGenerator.get400(text), ResUtil.dp2px(4));
    }

    private static void showTextDrawable(String text, ImageView view) {
        showTextDrawable(text, view, true);
    }

    private static void showTextDrawable(String text, ImageView view, boolean clear) {
        try {
            if (clear) Glide.with(view).clear(view);
        } catch (Throwable e) {
            e.printStackTrace();
        }
        view.setImageDrawable(getTextDrawable(text));
    }

    private static RequestListener<Drawable> getFallbackListener(String text, String url, String fallback, ImageView view, boolean vod, int width, int height) {
        return new RequestListener<>() {
            @Override
            public boolean onLoadFailed(@Nullable GlideException e, Object model, @NonNull Target<Drawable> target, boolean isFirstResource) {
                failed.add(url);
                TmdbProxy.RouteSelector.failure(TmdbProxy.RouteSelector.Kind.IMAGE, TmdbProxy.routeForImageUrl(url));
                String autoFallback = TmdbProxy.nextAutoImageUrl(url);
                if (!TextUtils.isEmpty(autoFallback) && !failed.contains(autoFallback)) load(text, autoFallback, view, vod, width, height);
                else if (!TextUtils.isEmpty(fallback) && !failed.contains(fallback)) load(text, fallback, view, vod, width, height);
                else showTextDrawable(text, view, false);
                return true;
            }

            @Override
            public boolean onResourceReady(Drawable resource, Object model, Target<Drawable> target, DataSource dataSource, boolean isFirstResource) {
                TmdbProxy.RouteSelector.success(TmdbProxy.RouteSelector.Kind.IMAGE, TmdbProxy.routeForImageUrl(url), 0);
                return false;
            }
        };
    }

    private static RequestListener<Drawable> getListener(String text, String url, ImageView view, boolean vod) {
        return new RequestListener<>() {
            @Override
            public boolean onLoadFailed(@Nullable GlideException e, Object model, @NonNull Target<Drawable> target, boolean isFirstResource) {
                failed.add(url);
                TmdbProxy.RouteSelector.failure(TmdbProxy.RouteSelector.Kind.IMAGE, TmdbProxy.routeForImageUrl(url));
                String autoFallback = TmdbProxy.nextAutoImageUrl(url);
                if (!TextUtils.isEmpty(autoFallback) && !failed.contains(autoFallback)) {
                    load(text, autoFallback, view, vod, 0, 0);
                } else {
                    showTextDrawable(text, view, false);
                }
                return true;
            }

            @Override
            public boolean onResourceReady(Drawable resource, Object model, Target<Drawable> target, DataSource dataSource, boolean isFirstResource) {
                TmdbProxy.RouteSelector.success(TmdbProxy.RouteSelector.Kind.IMAGE, TmdbProxy.routeForImageUrl(url), 0);
                return false;
            }
        };
    }
}
