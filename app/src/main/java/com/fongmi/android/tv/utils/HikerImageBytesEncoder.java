package com.fongmi.android.tv.utils;

import androidx.annotation.NonNull;

import com.bumptech.glide.load.Encoder;
import com.bumptech.glide.load.Options;
import com.github.catvod.crawler.SpiderDebug;

import java.io.File;
import java.io.FileOutputStream;

/**
 * 规则图的磁盘缓存写入器：把解密后的完整字节原样落盘。
 *
 * <p>落的就是 Glide 自己那份磁盘缓存（{@code image_manager_disk_cache}，容量与淘汰策略和普通图片完全一致，
 * 由 {@code OkGlideModule} 里的 {@code CachePolicyStore}/{@code InternalCacheDiskCacheFactory} 统一管），
 * 不另造缓存目录、不另设清理规则。
 *
 * <p>为什么必须配一个 Encoder：没有 Encoder 时 Glide 会静静跳过磁盘缓存，规则图每次重启都要重新下载 + 解密。
 * 这里也刻意写「明文」而不是密文：缓存命中的那条路（{@link HikerFileBytesLoader}）会把文件字节直接当图片解，
 * 写密文进去等于每次命中都拿到坏图。
 */
public final class HikerImageBytesEncoder implements Encoder<HikerImageBytes> {

    @Override
    public boolean encode(@NonNull HikerImageBytes data, @NonNull File file, @NonNull Options options) {
        byte[] bytes = data.getBytes();
        if (bytes == null || bytes.length == 0) return false;
        try (FileOutputStream output = new FileOutputStream(file)) {
            output.write(bytes);
            output.flush();
            return true;
        } catch (Throwable e) {
            SpiderDebug.log("hiker", "规则图缓存 写入失败 file=%s 明文=%dB err=%s", file.getName(), bytes.length, e.toString());
            return false;
        }
    }
}
