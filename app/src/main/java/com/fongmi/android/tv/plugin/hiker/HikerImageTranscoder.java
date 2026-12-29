package com.fongmi.android.tv.plugin.hiker;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.text.TextUtils;

import com.github.catvod.crawler.SpiderDebug;

import java.io.ByteArrayOutputStream;

/**
 * 海阔视图的图片格式兜底：HEIC/HEIF 转 JPEG。
 *
 * <p>有些站（聚合听书这类字节图床的规则）封面地址是 {@code …~tplv-xxx-resize:220:0.heic}，
 * 服务端回的 Content-Type 就是 {@code image/heic}。海阔本体用 Glide 取图、交给系统解码器，
 * HEIC 能显示；而视图里是 WebView / 浏览器，两边的解码链都不认 HEIC，图片就是一片空白。
 * 换后缀没用（这类地址的签名绑定了路径，改 {@code .jpeg} 直接 403）。
 *
 * <p>所以统一在宿主取图那一层解一次：能解就回 JPEG 字节，解不了（旧机没有 HEIF 解码器）
 * 就原样返回，让调用方保持原来那套「宁可给原图、也不喂错 MIME」的处理。
 */
public final class HikerImageTranscoder {

    private static final String TAG = "hiker";
    /** 转码前把超大图先缩放，避免一块 3000×3000 的 HEIC 直接吃掉几十兆内存。 */
    private static final int MAX_SIDE = 1440;
    private static final int JPEG_QUALITY = 88;

    private HikerImageTranscoder() {
    }

    /** MIME 或地址后缀像不像 HEIC/HEIF。 */
    public static boolean looksHeif(String mime, String url) {
        if (mime != null) {
            String lower = mime.toLowerCase();
            if (lower.contains("heic") || lower.contains("heif")) return true;
        }
        if (TextUtils.isEmpty(url)) return false;
        String lower = url.toLowerCase();
        int cut = lower.indexOf('?');
        if (cut > 0) lower = lower.substring(0, cut);
        return lower.endsWith(".heic") || lower.endsWith(".heif");
    }

    /**
     * 按字节头判断图片格式，返回对应 MIME；不是图片返回空串。
     *
     * <p>服务端给的 Content-Type 不能信：顺丰视频站（hzlld56）对真图回 {@code text/base64.jpg}、
     * {@code text/plain}、{@code text/html}，按 Content-Type 拦就等于把整屏海报判成「不是图片」。
     * 本体用 Glide 取图，Glide 也是读字节头（ImageHeaderParser）定格式，不看 Content-Type；
     * 这里照同一套语义，按魔数定格式，MIME 只用于告诉 WebView 怎么解。
     */
    public static String sniffMime(byte[] data) {
        if (data == null || data.length < 12) return "";
        int b0 = data[0] & 0xFF;
        int b1 = data[1] & 0xFF;
        int b2 = data[2] & 0xFF;
        int b3 = data[3] & 0xFF;
        if (b0 == 0xFF && b1 == 0xD8 && b2 == 0xFF) return "image/jpeg";
        if (b0 == 0x89 && b1 == 0x50 && b2 == 0x4E && b3 == 0x47) return "image/png";
        if (b0 == 'G' && b1 == 'I' && b2 == 'F' && b3 == '8') return "image/gif";
        if (b0 == 'B' && b1 == 'M') return "image/bmp";
        if (b0 == 'R' && b1 == 'I' && b2 == 'F' && b3 == 'F'
                && data[8] == 'W' && data[9] == 'E' && data[10] == 'B' && data[11] == 'P') return "image/webp";
        // ISO BMFF：4..8 是 "ftyp"，brand 在 8..12。HEIC/HEIF 与 AVIF 都是这一族。
        if (data[4] == 'f' && data[5] == 't' && data[6] == 'y' && data[7] == 'p') {
            String brand = "" + (char) data[8] + (char) data[9] + (char) data[10] + (char) data[11];
            if ("heic".equals(brand) || "heix".equals(brand) || "hevc".equals(brand)
                    || "hevx".equals(brand) || "mif1".equals(brand) || "msf1".equals(brand)) return "image/heic";
            if ("avif".equals(brand) || "avis".equals(brand)) return "image/avif";
        }
        // SVG 是文本：本体注册了 Glide 的 SVG 解码器，这类封面也得认，不然规则里的 svg 图标全空。
        if (data[0] == '<' || (data[0] == 0xEF && b1 == 0xBB && b2 == 0xBF)) {
            int limit = Math.min(data.length, 512);
            String head = new String(data, 0, limit, java.nio.charset.StandardCharsets.UTF_8);
            if (head.contains("<svg")) return "image/svg+xml";
        }
        return "";
    }

    /** 字节是不是已经是 JPEG（SOI 0xFFD8 后面跟一段标记）。 */
    public static boolean isJpeg(byte[] data) {
        return data != null && data.length > 3
                && (data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xD8 && (data[2] & 0xFF) == 0xFF;
    }

    /**
     * 转成 JPEG。
     *
     * @return 转好的 JPEG 字节；已经是 JPEG、或这台机器解不了时返回 {@code null}
     */
    public static byte[] toJpeg(byte[] data, String url) {
        if (data == null || data.length == 0) return null;
        // 地址后缀像 heic 不代表字节还是 heic：转码过一次的会被回写进缓存，字节已经是 JPEG 了。
        // 以前这里只看后缀，于是同一张图每次命中缓存都再解一次、再压一次，白耗 CPU 还让画质二次衰减。
        if (isJpeg(data)) return null;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
            int sample = 1;
            int side = Math.max(bounds.outWidth, bounds.outHeight);
            while (side / sample > MAX_SIDE) sample *= 2;
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sample;
            options.inPreferredConfig = Bitmap.Config.ARGB_8888;
            Bitmap bitmap = BitmapFactory.decodeByteArray(data, 0, data.length, options);
            if (bitmap == null) {
                SpiderDebug.log(TAG, "hikerView HEIC 解不了（这台机器的解码器不支持）url=%s len=%d",
                        url, data.length);
                return null;
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(1024, data.length / 2));
            bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out);
            bitmap.recycle();
            return out.toByteArray();
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "hikerView HEIC 转 JPEG 失败 url=%s err=%s", url, e.toString());
            return null;
        }
    }
}
