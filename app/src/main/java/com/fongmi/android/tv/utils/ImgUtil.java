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

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import jahirfiquitiva.libs.textdrawable.TextDrawable;

public class ImgUtil {

    /**
     * 图片地址的「失败冷却」，不是永久拉黑。
     *
     * <p>原来是一张进程内的永久失败表：某地址失败一次，本进程里所有卡片都只剩标题首字，
     * 要重启才恢复。可很多失败是瞬时的（并发解码、图床抖动、首屏抢带宽），把它当永久结论
     * 就等于把「这次没加载出来」升级成「这张图坏了」——探色那种一小半封面空着、越看越空的主因之一。
     *
     * <p>现在的口径：失败后该地址冷却一段时间不再请求，冷却到期自动重新参与加载；
     * 连续失败按 60s→2min→4min→8min→10min 递增加倍，成功后清零。
     *
     * <p>冷却期间这张卡片不会被丢掉：记下「到期时间 + 该卡片这次要加载的地址」，到期后由
     * {@link #scheduleRetry} 自动补一次。否则「限流」等于变相拉黑——卡片不重绘就永远空白，
     * 这正是探色首屏一小半封面一直空着的原因。补图次数另有上限，避免对真失效地址无限重试。
     *
     * <p>同时把最近一次失败的三层根因存进来（{@code lastError}），冷却跳过日志直接把原因打出来。
     * 诊断日志只保留最近十几秒，失败发生到用户抓日志之间往往就差了这点时间，原因一冲就没。
     */
    private static final class Cooldown {
        int fails;
        long until;
        int autoRetries;
        String lastError = "-";
    }

    private static final Map<String, Cooldown> cooldowns = new ConcurrentHashMap<>();
    private static final long COOLDOWN_BASE_MS = 60_000L;
    private static final long COOLDOWN_MAX_MS = 10 * 60_000L;
    /** 同一地址在冷却到期后最多自动补图几次（成功即清零）。 */
    private static final int AUTO_RETRY_LIMIT = 3;
    private static final long AUTO_RETRY_MARGIN_MS = 300L;
    /** 卡片当前绑定的地址：自动补图前确认这张卡片还是这张图，避免把旧图贴到复用的 view 上。 */
    private static final Map<View, String> boundUrls = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    /** 已排队的补图（view 标识 + 地址）：卡片反复重绘时不要重复排队，也不要把补图次数耗在重绘上。 */
    private static final Set<String> pendingRetries = ConcurrentHashMap.newKeySet();
    private static final android.os.Handler MAIN = new android.os.Handler(android.os.Looper.getMainLooper());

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
            Object model = getUrl(url);
            logHikerTask("发起", url, model, null);
            Glide.with(context).load(model).listener(getTargetListener(url)).override(ResUtil.getScreenWidth(), ResUtil.getScreenHeight()).error(R.drawable.artwork).into(target);
        } catch (Throwable e) {
            e.printStackTrace();
            if (isHikerImageUrl(url)) com.github.catvod.crawler.SpiderDebug.log("hiker", "图片落图 发起异常 url=%s err=%s", clipImageUrl(url), e.toString());
        }
    }

    public static void load(Context context, String url, int width, int height, CustomTarget<Drawable> target) {
        try {
            Object model = getUrl(url);
            logHikerTask("发起", url, model, null);
            Glide.with(context).load(model).listener(getTargetListener(url)).override(width, height).error(R.drawable.artwork).into(target);
        } catch (Throwable e) {
            e.printStackTrace();
            if (isHikerImageUrl(url)) com.github.catvod.crawler.SpiderDebug.log("hiker", "图片落图 发起异常 url=%s err=%s", clipImageUrl(url), e.toString());
        }
    }

    public static void preload(Context context, String url) {
        if (TextUtils.isEmpty(url)) return;
        try {
            Object model = getUrl(url);
            logHikerTask("预载", url, model, null);
            Glide.with(context).load(model).listener(getTargetListener(url)).override(ResUtil.getScreenWidth(), ResUtil.getScreenHeight()).preload();
        } catch (Throwable e) {
            e.printStackTrace();
            if (isHikerImageUrl(url)) com.github.catvod.crawler.SpiderDebug.log("hiker", "图片落图 发起异常 url=%s err=%s", clipImageUrl(url), e.toString());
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

    /**
     * 「图可以没有、名字必须有」的小图标（详情页「相关作品」那种 chip）。
     *
     * <p>海阔里这类条目没有封面时就只画名字。宿主以前统一走 {@link #load} 的文字兜底：在那个
     * 28×38 的固定框里画一个名字首字，看起来就是一块空白（用户报「图标位是空白」）。
     * 这里把口径改成二选一：取得到就显示图，取不到（地址为空 / 失败）就把 ImageView 整个收起来，
     * 让名字自己占满，绝不留空框。失败仍走同一套冷却表，不额外引入「永久拉黑」。
     */
    public static void loadOrHide(String url, ImageView view, int width, int height) {
        if (view == null) return;
        if (TextUtils.isEmpty(url) || isFailed(url)) {
            boundUrls.remove(view);
            hideIcon(view);
            return;
        }
        boundUrls.put(view, url);
        view.setScaleType(CENTER_CROP);
        view.setVisibility(View.VISIBLE);
        try {
            RequestBuilder<Drawable> builder = Glide.with(view).load(getUrl(url)).listener(new RequestListener<>() {
                @Override
                public boolean onLoadFailed(@Nullable GlideException e, Object model, @NonNull Target<Drawable> target, boolean isFirstResource) {
                    markFailed(url, summary(e));
                    logHikerTask("失败", url, model, e);
                    TmdbProxy.RouteSelector.failure(TmdbProxy.RouteSelector.Kind.IMAGE, TmdbProxy.routeForImageUrl(url));
                    // 这一格可能已经被别的项重绑过：地址不再是它就不再插手它的可见性
                    if (!TextUtils.equals(boundUrls.get(view), url)) return true;
                    boundUrls.remove(view);
                    hideIcon(view);
                    return true;
                }

                @Override
                public boolean onResourceReady(Drawable resource, Object model, Target<Drawable> target, DataSource dataSource, boolean isFirstResource) {
                    cooldowns.remove(url);
                    logHikerReady(url, model, dataSource, resource);
                    TmdbProxy.RouteSelector.success(TmdbProxy.RouteSelector.Kind.IMAGE, TmdbProxy.routeForImageUrl(url), 0);
                    if (TextUtils.equals(boundUrls.get(view), url)) view.setVisibility(View.VISIBLE);
                    return false;
                }
            });
            if (width > 0 && height > 0) builder.override(width, height);
            builder.centerCrop().into(view);
        } catch (Throwable e) {
            hideIcon(view);
        }
    }

    /** 收起图标位：清掉在途请求与旧图，再 GONE，不留空框。 */
    private static void hideIcon(ImageView view) {
        try {
            Glide.with(view).clear(view);
        } catch (Throwable ignored) {
        }
        view.setImageDrawable(null);
        view.setVisibility(View.GONE);
    }

    public static void load(String text, String url, String fallbackUrl, ImageView view, boolean vod, int width, int height) {
        view.setScaleType(vod ? CENTER_CROP : FIT_CENTER);
        String fallback = TextUtils.equals(url, fallbackUrl) ? "" : fallbackUrl;
        if (!vod) view.setVisibility(TextUtils.isEmpty(url) && TextUtils.isEmpty(fallback) ? View.GONE : View.VISIBLE);
        logHikerCard(text, url, fallback, view, vod, width, height);
        boolean cooling = !TextUtils.isEmpty(url) && isFailed(url);
        if (TextUtils.isEmpty(url) || cooling) {
            if (isHikerImageUrl(url)) logHikerSkip(url, TextUtils.isEmpty(url) ? "地址为空" : "失败冷却中 剩余" + cooldownLeft(url) + "s 上次失败=" + lastError(url));
            if (!TextUtils.isEmpty(fallback) && !isFailed(fallback)) load(text, fallback, view, vod, width, height);
            else showTextDrawable(text, view);
            // 冷却不等于放弃：把这张卡片记下来，冷却到期自动补一次（限流，不是拉黑）。
            if (cooling) scheduleRetry(text, url, fallbackUrl, view, vod, width, height);
        } else try {
            boundUrls.put(view, url);
            Object model = getUrl(url);
            logHikerTask("发起", url, model, null);
            RequestBuilder<Drawable> builder = Glide.with(view).load(model);
            if (!TextUtils.isEmpty(fallback) && !isFailed(fallback)) {
                builder.listener(getFallbackListener(text, url, fallback, view, vod, width, height));
            } else {
                builder.listener(getListener(text, url, view, vod));
            }
            if (width > 0 && height > 0) builder.override(width, height);
            if (vod) builder.centerCrop().into(view);
            else builder.fitCenter().into(view);
        } catch (Throwable e) {
            e.printStackTrace();
            if (isHikerImageUrl(url)) com.github.catvod.crawler.SpiderDebug.log("hiker", "图片落图 发起异常 url=%s err=%s", clipImageUrl(url), e.toString());
            showTextDrawable(text, view);
        }
    }

    /** 当前是否处于失败冷却期（历史代码里叫「已失败表」）。冷却到期即视为可重试。 */
    public static boolean isFailed(@Nullable String url) {
        if (TextUtils.isEmpty(url)) return false;
        Cooldown cooldown = cooldowns.get(url);
        if (cooldown == null) return false;
        if (android.os.SystemClock.elapsedRealtime() >= cooldown.until) {
            // 到期就放行重试，但保留这条记录：补图次数要跨「到期—再失败」延续，否则每次到期
            // 都把计数清零，失效地址会被 60s 无限次重试。次数用尽后才真正删掉记录。
            if (cooldown.autoRetries >= AUTO_RETRY_LIMIT) cooldowns.remove(url);
            return false;
        }
        return true;
    }

    /** 记一次失败并开始（或延长）冷却；连续失败按倍数递增，上限 10 分钟。 */
    private static void markFailed(String url) {
        markFailed(url, "-");
    }

    /** 记一次失败：原因（一行摘要）一并存进冷却记录，供冷却跳过日志直接打出来。 */
    private static void markFailed(String url, @Nullable String reason) {
        if (TextUtils.isEmpty(url)) return;
        Cooldown cooldown = cooldowns.computeIfAbsent(url, key -> new Cooldown());
        synchronized (cooldown) {
            cooldown.fails++;
            cooldown.lastError = TextUtils.isEmpty(reason) ? "-" : reason;
            int shift = Math.min(cooldown.fails - 1, 4);
            long window = Math.min(COOLDOWN_BASE_MS << shift, COOLDOWN_MAX_MS);
            cooldown.until = android.os.SystemClock.elapsedRealtime() + window;
        }
    }

    /** 冷却记录里的「上次失败原因」，没有记录时返回 "-"。 */
    private static String lastError(String url) {
        if (TextUtils.isEmpty(url)) return "-";
        Cooldown cooldown = cooldowns.get(url);
        return cooldown == null ? "-" : cooldown.lastError;
    }

    /**
     * 冷却到期后自动补图：冷却只是限流，不能把这张卡片变成永久空白。
     *
     * <p>三道闸：卡片当前绑定的地址必须还是这张图（View 会被复用）、View 仍挂载、同地址补图次数
     * 未超上限。补图再次失败会按倍数延长冷却并再排一次，直到上限为止，不会形成忙等。
     */
    private static void scheduleRetry(String text, String url, String fallbackUrl, ImageView view, boolean vod, int width, int height) {
        Cooldown cooldown = cooldowns.get(url);
        if (cooldown == null) return;
        long wait;
        synchronized (cooldown) {
            if (cooldown.autoRetries >= AUTO_RETRY_LIMIT) {
                if (isHikerImageUrl(url)) com.github.catvod.crawler.SpiderDebug.log("hiker", "图片落图 放弃补图 已补%d次 url=%s 上次失败=%s",
                        cooldown.autoRetries, clipImageUrl(url), cooldown.lastError);
                return;
            }
            cooldown.autoRetries++;
            wait = Math.max(0, cooldown.until - android.os.SystemClock.elapsedRealtime()) + AUTO_RETRY_MARGIN_MS;
        }
        String key = System.identityHashCode(view) + "|" + url;
        if (!pendingRetries.add(key)) return;
        if (isHikerImageUrl(url)) com.github.catvod.crawler.SpiderDebug.log("hiker", "图片落图 排补图 %dms 后 url=%s 上次失败=%s",
                wait, clipImageUrl(url), lastError(url));
        boundUrls.put(view, url);
        try {
            MAIN.postDelayed(() -> {
                pendingRetries.remove(key);
                try {
                    if (!TextUtils.equals(boundUrls.get(view), url)) return;
                    if (!view.isAttachedToWindow()) return;
                    load(text, url, fallbackUrl, view, vod, width, height);
                } catch (Throwable e) {
                    e.printStackTrace();
                }
            }, wait);
        } catch (Throwable e) {
            pendingRetries.remove(key);
            e.printStackTrace();
        }
    }

    /** 冷却剩余秒数，成功或未冷却时返回 0。只给日志用。 */
    private static long cooldownLeft(String url) {
        if (TextUtils.isEmpty(url)) return 0;
        Cooldown cooldown = cooldowns.get(url);
        if (cooldown == null) return 0;
        long left = cooldown.until - android.os.SystemClock.elapsedRealtime();
        return left > 0 ? (left + 999) / 1000 : 0;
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
                    com.github.catvod.crawler.SpiderDebug.log("hiker", "图片落图 规则图模型 url=%s 头=%s js=%d",
                            clipImageUrl(clean), extra.keySet(), js == null ? 0 : js.length());
                    return new HikerImageModel(clean, extra, js);
                }
                com.github.catvod.crawler.SpiderDebug.log("hiker", "图片落图 后缀拆不出脚本/头，按普通图 url=%s 头=%d js=%d",
                        clipImageUrl(clean), extra.size(), js == null ? 0 : js.length());
            } catch (Throwable e) {
                com.github.catvod.crawler.SpiderDebug.log("hiker", "解析图片后缀失败 url=%s err=%s", clipImageUrl(url), e.toString());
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
                markFailed(url, summary(e));
                logHikerTask("失败", url, model, e);
                TmdbProxy.RouteSelector.failure(TmdbProxy.RouteSelector.Kind.IMAGE, TmdbProxy.routeForImageUrl(url));
                String autoFallback = TmdbProxy.nextAutoImageUrl(url);
                if (!TextUtils.isEmpty(autoFallback) && !isFailed(autoFallback)) load(text, autoFallback, view, vod, width, height);
                else if (!TextUtils.isEmpty(fallback) && !isFailed(fallback)) load(text, fallback, view, vod, width, height);
                else showTextDrawable(text, view, false);
                return true;
            }

            @Override
            public boolean onResourceReady(Drawable resource, Object model, Target<Drawable> target, DataSource dataSource, boolean isFirstResource) {
                cooldowns.remove(url);
                logHikerReady(url, model, dataSource, resource);
                TmdbProxy.RouteSelector.success(TmdbProxy.RouteSelector.Kind.IMAGE, TmdbProxy.routeForImageUrl(url), 0);
                return false;
            }
        };
    }

    private static RequestListener<Drawable> getListener(String text, String url, ImageView view, boolean vod) {
        return new RequestListener<>() {
            @Override
            public boolean onLoadFailed(@Nullable GlideException e, Object model, @NonNull Target<Drawable> target, boolean isFirstResource) {
                markFailed(url, summary(e));
                logHikerTask("失败", url, model, e);
                TmdbProxy.RouteSelector.failure(TmdbProxy.RouteSelector.Kind.IMAGE, TmdbProxy.routeForImageUrl(url));
                String autoFallback = TmdbProxy.nextAutoImageUrl(url);
                if (!TextUtils.isEmpty(autoFallback) && !isFailed(autoFallback)) {
                    load(text, autoFallback, view, vod, 0, 0);
                } else {
                    showTextDrawable(text, view, false);
                }
                return true;
            }

            @Override
            public boolean onResourceReady(Drawable resource, Object model, Target<Drawable> target, DataSource dataSource, boolean isFirstResource) {
                cooldowns.remove(url);
                logHikerReady(url, model, dataSource, resource);
                TmdbProxy.RouteSelector.success(TmdbProxy.RouteSelector.Kind.IMAGE, TmdbProxy.routeForImageUrl(url), 0);
                return false;
            }
        };
    }

    /**
     * 海阔规则图片的落图取证：只在「规则图」上打日志（带 {@code @js=}/{@code @headers=} 的地址，
     * 或已经换成 {@link HikerImageModel} 的请求），普通影视图片不受影响。
     *
     * <p>为什么要在这里取证：下载与解密成功只证明「拿到了一份合法字节流」，离「贴到卡片上」
     * 还隔着 Glide 的解码与 target 投递两层。这两层失败时 {@code onLoadFailed} 只做兜底、
     * 原来一条日志都不留，于是「解密成功但界面无图」无从判断是解码失败还是根本没发起请求。
     */
    private static void logHikerTask(String state, String url, Object model, @Nullable GlideException e) {
        if (!isHikerImageUrl(url) && !(model instanceof HikerImageModel)) return;
        StringBuilder detail = new StringBuilder();
        detail.append(" model=").append(model == null ? "null" : model.getClass().getSimpleName());
        if (e != null) detail.append(describe(e));
        // 失败这条必须是 critical：普通记录只保留最近十几秒，失败往往发生在抓日志之前，
        // 一被淘汰就只剩「上次失败」这种二手结论。失败本身要能直接看到。
        if (state.startsWith("失败")) {
            com.github.catvod.crawler.SpiderDebug.critical("hiker", "图片落图 %s url=%s%s", state, clipImageUrl(url), detail);
        } else {
            com.github.catvod.crawler.SpiderDebug.log("hiker", "图片落图 %s url=%s%s", state, clipImageUrl(url), detail);
        }
    }

    /** 卡片这一侧拿到的是什么：空地址、已失败、走的哪条分支——先证明「请求到底有没有发起」。 */
    private static void logHikerCard(String text, String url, String fallback, ImageView view, boolean vod, int width, int height) {
        if (!isHikerImageUrl(url) && !isHikerImageUrl(fallback)) return;
        com.github.catvod.crawler.SpiderDebug.log("hiker", "图片落图 卡片取值 名=%s url=%s fallback=%s vod=%s 尺寸=%dx%d 冷却=%s view=%dx%d",
                clip(text), clipImageUrl(url), isHikerImageUrl(fallback) ? clipImageUrl(fallback) : "-",
                String.valueOf(vod), width, height,
                isFailed(url) ? ("冷却" + cooldownLeft(url) + "s") : "-",
                view.getWidth(), view.getHeight());
    }

    private static void logHikerSkip(String url, String reason) {
        com.github.catvod.crawler.SpiderDebug.log("hiker", "图片落图 跳过 原因=%s url=%s", reason, clipImageUrl(url));
    }

    /** onResourceReady 侧：谁投递的（网络/磁盘缓存）、画出来的资源类型与尺寸。 */
    private static void logHikerReady(String url, Object model, DataSource source, Drawable resource) {
        if (!isHikerImageUrl(url) && !(model instanceof HikerImageModel)) return;
        String size = "-";
        if (resource instanceof android.graphics.drawable.BitmapDrawable) {
            Bitmap bitmap = ((android.graphics.drawable.BitmapDrawable) resource).getBitmap();
            if (bitmap != null) size = bitmap.getWidth() + "x" + bitmap.getHeight() + "/" + bitmap.getByteCount() + "B";
        } else if (resource != null) {
            size = resource.getClass().getSimpleName() + "/" + resource.getIntrinsicWidth() + "x" + resource.getIntrinsicHeight();
        }
        com.github.catvod.crawler.SpiderDebug.log("hiker", "图片落图 成功 url=%s model=%s source=%s 资源=%s 尺寸=%s",
                clipImageUrl(url), model == null ? "null" : model.getClass().getSimpleName(),
                source == null ? "null" : source.name(), resource == null ? "null" : resource.getClass().getSimpleName(), size);
    }

    /** 只有 CustomTarget/preload 这条路没有卡片兜底，单独记一条失败。 */
    private static RequestListener<Drawable> getTargetListener(String url) {
        return new RequestListener<>() {
            @Override
            public boolean onLoadFailed(@Nullable GlideException e, Object model, @NonNull Target<Drawable> target, boolean isFirstResource) {
                logHikerTask("失败(target)", url, model, e);
                return false;
            }

            @Override
            public boolean onResourceReady(Drawable resource, Object model, Target<Drawable> target, DataSource dataSource, boolean isFirstResource) {
                logHikerReady(url, model, dataSource, resource);
                return false;
            }
        };
    }

    /**
     * 冷却记录用的一行失败摘要：最内层 cause + 首条 root cause（类名、消息、关键栈帧）。
     *
     * <p>只存一行，是因为它会被反复打进冷却跳过日志里；完整因果链仍在 {@code 图片落图 失败} 那条里。
     */
    private static String summary(@Nullable GlideException e) {
        if (e == null) return "无异常（可能被取消/清空）";
        StringBuilder text = new StringBuilder();
        Throwable leaf = e;
        for (int depth = 0; depth < 4 && leaf.getCause() != null && leaf.getCause() != leaf; depth++) leaf = leaf.getCause();
        text.append(leaf.getClass().getSimpleName()).append(':').append(clip(leaf.getMessage(), 80));
        try {
            List<Throwable> roots = e.getRootCauses();
            if (roots != null && !roots.isEmpty()) {
                Throwable root = roots.get(0);
                text.append(" roots=").append(roots.size());
                if (root != null) text.append(" 首因=").append(root.getClass().getSimpleName()).append(':')
                        .append(clip(root.getMessage(), 60)).append(" @").append(clip(keyFrames(root), 100));
            }
        } catch (Throwable ignored) {
        }
        return clip(text.toString(), 200);
    }

    /**
     * GlideException 的日志：除了外层因果链，还要打「每条 root cause 的类名 + 关键栈帧」。
     *
     * <p>只打 message 不够：{@code setDataSource failed: status = 0x80000000} 这种文本
     * ImageDecoder 与 MediaMetadataRetriever（Glide 的 VideoDecoder）都可能抛，只看文本
     * 定不了是哪条解码分支挂的。带上栈帧，一次日志就能指认。
     */
    private static String describe(@Nullable GlideException e) {
        if (e == null) return "";
        StringBuilder detail = new StringBuilder();
        Throwable cause = e;
        for (int depth = 0; cause != null && depth < 3; depth++) {
            detail.append(depth == 0 ? " err=" : " cause=")
                    .append(cause.getClass().getSimpleName()).append(':').append(clip(cause.getMessage(), 160));
            cause = cause.getCause();
        }
        List<Throwable> roots;
        try {
            roots = e.getRootCauses();
        } catch (Throwable ignored) {
            return detail.toString();
        }
        if (roots == null || roots.isEmpty()) return detail.toString();
        detail.append(" roots=").append(roots.size());
        Set<String> seen = new HashSet<>();
        int shown = 0;
        for (Throwable root : roots) {
            if (root == null) continue;
            String frames = keyFrames(root);
            if (!seen.add(root.getClass().getName() + '|' + frames)) continue;
            detail.append(" [").append(++shown).append("] ")
                    .append(root.getClass().getSimpleName()).append(':').append(clip(root.getMessage(), 60))
                    .append(" @").append(frames);
            if (shown >= 4) break;
        }
        return detail.toString();
    }

    /** 只留能指认组件的栈帧：跳过 Glide 自身、反射与线程框架。 */
    private static String keyFrames(Throwable throwable) {
        StackTraceElement[] trace = throwable.getStackTrace();
        if (trace == null || trace.length == 0) return "无栈";
        List<String> keep = new ArrayList<>();
        for (StackTraceElement frame : trace) {
            String owner = frame.getClassName();
            if (owner.startsWith("com.bumptech.glide") || owner.startsWith("java.lang.reflect.")
                    || owner.startsWith("android.os.") || owner.startsWith("android.app.")
                    || owner.startsWith("okhttp3.") || owner.startsWith("com.android.internal")) continue;
            int line = frame.getLineNumber();
            keep.add(line > 0 ? owner + '.' + frame.getMethodName() + ':' + line : owner + '.' + frame.getMethodName());
            if (keep.size() >= 5) break;
        }
        return keep.isEmpty() ? "无关键帧" : String.join(" <- ", keep);
    }

    /** 日志用的定长裁剪（换行拍平），与单参数的 {@link #clip(String)} 并存。 */
    private static String clip(@Nullable String text, int limit) {
        if (text == null) return "null";
        String value = text.replace('\n', ' ');
        return value.length() > limit ? value.substring(0, limit) + "…" : value;
    }

    private static boolean isHikerImageUrl(String url) {
        return !TextUtils.isEmpty(url) && (url.contains("@js=") || url.contains("@headers="));
    }

    private static String clip(String text) {
        if (text == null) return "-";
        String value = text.replace('\n', ' ');
        return value.length() > 24 ? value.substring(0, 24) + "…" : value;
    }

    /** 规则图地址里常带整段 {@code @js=} 脚本，日志只留开头，够定位是哪张图。 */
    private static String clipImageUrl(String url) {
        if (url == null) return "null";
        int cut = url.indexOf("@js=");
        if (cut < 0) cut = url.indexOf("@headers=");
        String head = cut < 0 ? url : url.substring(0, cut);
        if (head.length() > 120) head = head.substring(0, 120) + "…";
        return cut < 0 ? head : head + "@js=…";
    }
}
