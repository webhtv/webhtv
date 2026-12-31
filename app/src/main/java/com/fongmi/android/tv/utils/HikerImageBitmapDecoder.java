package com.fongmi.android.tv.utils;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.bumptech.glide.load.Options;
import com.bumptech.glide.load.ResourceDecoder;
import com.bumptech.glide.load.engine.Resource;
import com.bumptech.glide.load.engine.bitmap_recycle.BitmapPool;
import com.bumptech.glide.load.resource.bitmap.BitmapResource;
import com.github.catvod.crawler.SpiderDebug;

/**
 * 规则图专用解码器：{@link HikerImageBytes} → {@link Bitmap}，只走 {@code BitmapFactory}。
 *
 * <p>刻意不注册任何「字节流/ByteBuffer → Bitmap」的通用解码器：规则图拿到的字节已经是解完密的
 * 完整图片，再进 {@code ImageDecoder}/{@code VideoDecoder}（后者内部是 {@code MediaMetadataRetriever}）
 * 那条通用链，只会把一层的失败变成整条链的失败——实测里失败信息就是
 * {@code setDataSource failed: status = 0x80000000}（MediaErrors 的 UNKNOWN_ERROR）。
 *
 * <p>采样按「至少盖住目标尺寸」算（centerCrop 的语义），不为了省内存把图缩到比控件还小。
 */
public final class HikerImageBitmapDecoder implements ResourceDecoder<HikerImageBytes, Bitmap> {

    private final BitmapPool bitmapPool;

    public HikerImageBitmapDecoder(@NonNull BitmapPool bitmapPool) {
        this.bitmapPool = bitmapPool;
    }

    @Override
    public boolean handles(@NonNull HikerImageBytes source, @NonNull Options options) {
        return source.getBytes() != null && source.getBytes().length > 0;
    }

    @Nullable
    @Override
    public Resource<Bitmap> decode(@NonNull HikerImageBytes source, int width, int height, @NonNull Options options) {
        byte[] bytes = source.getBytes();
        int sample = sampleSize(bytes, width, height);
        Bitmap bitmap = decode(bytes, sample);
        if (bitmap == null && sample != 1) {
            SpiderDebug.log("hiker", "规则图解码 采样=%d 失败，按原尺寸再解一次 密文=%dB 明文=%dB 魔数=%s",
                    sample, source.getDownloaded(), bytes.length, source.getMagic());
            bitmap = decode(bytes, 1);
        }
        if (bitmap == null) {
            SpiderDebug.log("hiker", "规则图解码 失败 BitmapFactory 返回 null 密文=%dB 明文=%dB 魔数=%s 目标=%dx%d",
                    source.getDownloaded(), bytes.length, source.getMagic(), width, height);
            return null;
        }
        SpiderDebug.log("hiker", "规则图解码 成功 采样=%d 目标=%dx%d 结果=%dx%d/%dB 密文=%dB 明文=%dB 魔数=%s",
                sample, width, height, bitmap.getWidth(), bitmap.getHeight(), bitmap.getByteCount(),
                source.getDownloaded(), bytes.length, source.getMagic());
        return BitmapResource.obtain(bitmap, bitmapPool);
    }

    @Nullable
    private static Bitmap decode(byte[] bytes, int sample) {
        try {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sample;
            options.inPreferredConfig = Bitmap.Config.ARGB_8888;
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
        } catch (Throwable e) {
            SpiderDebug.log("hiker", "规则图解码 异常 采样=%d err=%s", sample, e.toString());
            return null;
        }
    }

    /** 2 的幂采样：让解码后的宽、高都不小于目标，等价 Glide 的 AT_LEAST。 */
    private static int sampleSize(byte[] bytes, int width, int height) {
        if (width <= 0 || height <= 0) return 1;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
            int sample = 1;
            while (bounds.outWidth / (sample * 2) >= width && bounds.outHeight / (sample * 2) >= height) {
                sample *= 2;
            }
            return sample;
        } catch (Throwable e) {
            return 1;
        }
    }
}
