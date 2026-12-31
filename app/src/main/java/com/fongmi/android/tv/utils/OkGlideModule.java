package com.fongmi.android.tv.utils;

import android.content.Context;
import android.util.Log;

import androidx.annotation.NonNull;

import com.bumptech.glide.Glide;
import com.bumptech.glide.GlideBuilder;
import com.bumptech.glide.Registry;
import com.bumptech.glide.annotation.GlideModule;
import com.bumptech.glide.integration.okhttp3.OkHttpUrlLoader;
import com.bumptech.glide.load.model.GlideUrl;
import com.bumptech.glide.load.engine.cache.InternalCacheDiskCacheFactory;
import com.bumptech.glide.module.AppGlideModule;
import com.fongmi.android.tv.cache.CachePolicyStore;
import com.github.catvod.net.OkHttp;

import java.io.InputStream;

@GlideModule
public class OkGlideModule extends AppGlideModule {

    @Override
    public void applyOptions(@NonNull Context context, @NonNull GlideBuilder builder) {
        builder.setLogLevel(Log.ERROR);
        long limit = CachePolicyStore.getLimit(com.fongmi.android.tv.cache.CacheModuleId.GLIDE);
        builder.setDiskCache(new InternalCacheDiskCacheFactory(context, "image_manager_disk_cache",
                limit > 0 ? limit : 256L * 1024L * 1024L));
    }

    @Override
    public void registerComponents(@NonNull Context context, @NonNull Glide glide, Registry registry) {
        registry.replace(GlideUrl.class, InputStream.class, new OkHttpUrlLoader.Factory(OkHttp.client()));
        // 图集/漫画图片走自己的下载器（项目自带的 Glide 网络栈在这批图床会卡死），
        // 缓存、解码、线程与生命周期仍由 Glide 负责
        registry.prepend(PictureModel.class, InputStream.class, new PictureModelLoader.Factory());
        // 海阔规则的图片：地址后可带 @headers={…} 与 @js=（图片解密脚本），
        // 必须带着脚本取图，不能当普通 URL 交给 Glide。
        // 数据类刻意用 HikerImageBytes 而不是 InputStream：规则图拿到的已经是解完密的完整图片，
        // 继续走通用「流/ByteBuffer → Bitmap」解码链会连带 ImageDecoder、VideoDecoder(MMR) 一起失败
        // （实测报 setDataSource failed: status = 0x80000000），规则图只给自己的 BitmapFactory 解码路。
        registry.prepend(HikerImageModel.class, HikerImageBytes.class, new HikerImageLoader.Factory());
        registry.append(HikerImageBytes.class, android.graphics.Bitmap.class, new HikerImageBitmapDecoder(glide.getBitmapPool()));
        // 磁盘缓存：写进去的是解密后的明文，读回来也只走自己的装载器 + 解码器（不回落到通用解码链）。
        // 缓存目录、容量上限与淘汰策略沿用本模块 applyOptions 里那一份 image_manager_disk_cache，不另设。
        registry.append(HikerImageBytes.class, new HikerImageBytesEncoder());
        registry.prepend(java.io.File.class, HikerImageBytes.class, new HikerFileBytesLoader.Factory());
    }
}
