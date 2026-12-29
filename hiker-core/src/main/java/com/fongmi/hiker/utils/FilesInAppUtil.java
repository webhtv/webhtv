package com.fongmi.hiker.utils;

import android.content.Context;
import android.text.TextUtils;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** 只保留解析管线用到的 asset 读取（原实现里还带图片/FileProvider 那套，这里不搬）。 */
public final class FilesInAppUtil {

    private FilesInAppUtil() {
    }

    public static String getAssetsString(Context context, String fileName) {
        if (context == null || TextUtils.isEmpty(fileName)) return "";
        try (InputStream is = context.getAssets().open(fileName)) {
            byte[] buf = new byte[is.available()];
            int read = 0;
            while (read < buf.length) {
                int r = is.read(buf, read, buf.length - read);
                if (r <= 0) break;
                read += r;
            }
            return new String(buf, 0, read, StandardCharsets.UTF_8);
        } catch (Throwable e) {
            return "";
        }
    }
}
