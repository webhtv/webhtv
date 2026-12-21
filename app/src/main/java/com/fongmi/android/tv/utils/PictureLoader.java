package com.fongmi.android.tv.utils;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.bumptech.glide.Glide;
import com.bumptech.glide.Priority;
import com.bumptech.glide.RequestBuilder;
import com.bumptech.glide.load.DecodeFormat;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.request.target.CustomTarget;
import com.bumptech.glide.request.transition.Transition;
import com.fongmi.android.tv.App;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 图集图片加载入口：下载交给 {@link PictureModelLoader}，缓存/解码/线程/生命周期交给 Glide。
 *
 * <p>为什么从「自己实现下载 + 自己缓存」改成 Glide：
 * <ul>
 *   <li>磁盘缓存是 Glide 现成的（按地址的 DATA 级缓存），同一张图只下一次——翻回上一页、退出再进
 *   都直接命中，这是之前反复「重复下载、转了又转」的总病根；</li>
 *   <li>解码、采样、线程池、生命周期取消都是成熟实现，不用再自己维护一套；</li>
 *   <li>两级缓存天然按「地址」共用，小窗与全屏目标尺寸不同也不会各下一份。</li>
 * </ul>
 *
 * <p>网络仍然走自己的 {@link PictureModelLoader}：项目自带 Glide 网络栈在这批图床上会卡死，
 * 这部分必须用验证过的客户端。
 */
public final class PictureLoader {

    /** 视图 tag → 在途请求，视图复用/销毁时用它精确清掉。 */
    private static final Map<Object, CustomTarget<Bitmap>> ACTIVE = new java.util.HashMap<>();
    /** 页面 owner → 该页发起的所有请求，退出页面时统一清掉。 */
    private static final Map<Object, List<CustomTarget<Bitmap>>> OWNED = new java.util.HashMap<>();

    private PictureLoader() {
    }

    public interface Callback {
        /** 成功。 */
        void onSuccess(Bitmap bitmap);

        /** 失败。 */
        void onError(String reason);
    }

    /** 内存里已有的图：缓存策略交给 Glide，这里不再自建一套。 */
    public static Bitmap peek(String url) {
        return null;
    }

    public static void load(final String url, final Map<String, String> headers, final int maxDim,
                            final Object tag, final Callback callback) {
        load(null, url, headers, maxDim, tag, callback);
    }

    /** 加载一张图；{@code callback == null} 表示只预载进磁盘缓存，不回调。 */
    public static void load(final Object owner, final String url, final Map<String, String> headers, final int maxDim,
                            final Object tag, final Callback callback) {
        final String clean = PictureUtil.stripHeaders(url);
        if (TextUtils.isEmpty(clean)) {
            if (callback != null) callback.onError("empty-url");
            return;
        }
        RequestBuilder<Bitmap> builder = Glide.with(contextOf(owner, tag)).asBitmap()
                .load(new PictureModel(clean, headers))
                .diskCacheStrategy(DiskCacheStrategy.ALL)
                .format(DecodeFormat.PREFER_RGB_565)
                .priority(Priority.HIGH);
        if (maxDim > 0) builder.override(maxDim, maxDim);
        if (callback == null) {
            builder.preload();
            return;
        }
        CustomTarget<Bitmap> target = new CustomTarget<Bitmap>() {
            @Override
            public void onResourceReady(@NonNull Bitmap resource, @Nullable Transition<? super Bitmap> transition) {
                forget(tag, owner, this);
                callback.onSuccess(resource);
            }

            @Override
            public void onLoadFailed(@Nullable Drawable errorDrawable) {
                forget(tag, owner, this);
                callback.onError("load-failed");
            }

            @Override
            public void onLoadCleared(@Nullable Drawable placeholder) {
            }
        };
        track(tag, owner, target);
        builder.into(target);
    }

    /** 取消某视图的在途请求（视图被复用/销毁时调用，避免把图贴到错误的 holder 上）。 */
    public static void cancel(Object tag) {
        if (tag == null) return;
        CustomTarget<Bitmap> target;
        synchronized (ACTIVE) {
            target = ACTIVE.remove(tag);
        }
        if (target != null) clear(target);
    }

    /** 页面退出：清掉该页发起的所有在途请求。 */
    public static void cancelOwner(Object owner) {
        if (owner == null) return;
        List<CustomTarget<Bitmap>> list;
        synchronized (OWNED) {
            list = OWNED.remove(owner);
        }
        if (list == null) return;
        for (CustomTarget<Bitmap> target : list) clear(target);
    }

    private static void clear(CustomTarget<Bitmap> target) {
        try {
            Glide.with(App.get()).clear(target);
        } catch (Throwable ignored) {
        }
    }

    private static void track(Object tag, Object owner, CustomTarget<Bitmap> target) {
        synchronized (ACTIVE) {
            if (tag != null) ACTIVE.put(tag, target);
        }
        if (owner == null) return;
        synchronized (OWNED) {
            List<CustomTarget<Bitmap>> list = OWNED.get(owner);
            if (list == null) {
                list = new ArrayList<>();
                OWNED.put(owner, list);
            }
            list.add(target);
        }
    }

    private static void forget(Object tag, Object owner, CustomTarget<Bitmap> target) {
        synchronized (ACTIVE) {
            if (tag != null && ACTIVE.get(tag) == target) ACTIVE.remove(tag);
        }
        if (owner == null) return;
        synchronized (OWNED) {
            List<CustomTarget<Bitmap>> list = OWNED.get(owner);
            if (list == null) return;
            list.remove(target);
            if (list.isEmpty()) OWNED.remove(owner);
        }
    }

    private static Context contextOf(Object owner, Object tag) {
        if (owner instanceof Context) return (Context) owner;
        if (tag instanceof View) {
            Context context = ((View) tag).getContext();
            if (context != null) return context;
        }
        return App.get();
    }
}
