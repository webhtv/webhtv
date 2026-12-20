package com.fongmi.android.tv.utils;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.text.TextUtils;

import androidx.fragment.app.FragmentActivity;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.github.catvod.net.OkHttp;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import okhttp3.Response;
import okhttp3.ResponseBody;

public class TmdbImageSaver {

    private static final String ALBUM = "webhtv";
    private static final String TAG = "tmdb_image_save";
    private static final String DEFAULT_PREFIX = "webhtv_tmdb_";

    public static void save(FragmentActivity activity, String url, Callback callback) {
        save(activity, url, null, DEFAULT_PREFIX, callback);
    }

    /** 带请求头保存：图集图片常常要靠 Referer/UA 才能取到，没有头会存下 403 页面。 */
    public static void save(FragmentActivity activity, String url, Map<String, String> headers, Callback callback) {
        save(activity, url, headers, DEFAULT_PREFIX, callback);
    }

    public static void save(FragmentActivity activity, String url, Map<String, String> headers, String prefix, Callback callback) {
        String source = normalize(url);
        if (TextUtils.isEmpty(source)) {
            if (callback != null) callback.error(ResUtil.getString(R.string.detail_image_save_failed));
            return;
        }
        Map<String, String> safeHeaders = headers == null ? null : new HashMap<>(headers);
        String safePrefix = TextUtils.isEmpty(prefix) ? DEFAULT_PREFIX : prefix;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            saveScoped(source, safeHeaders, safePrefix, callback);
        } else {
            PermissionUtil.requestFile(activity, granted -> {
                if (!granted) {
                    if (callback != null) callback.error(ResUtil.getString(R.string.detail_image_permission_denied));
                    return;
                }
                saveLegacy(source, safeHeaders, safePrefix, callback);
            });
        }
    }

    private static void saveScoped(String url, Map<String, String> headers, String prefix, Callback callback) {
        Task.execute(() -> {
            String displayName = fileName(url, prefix);
            String mimeType = mimeType(displayName);
            Uri uri = null;
            try {
                ContentResolver resolver = App.get().getContentResolver();
                ContentValues values = new ContentValues();
                values.put(MediaStore.Images.Media.DISPLAY_NAME, displayName);
                values.put(MediaStore.Images.Media.MIME_TYPE, mimeType);
                values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + File.separator + ALBUM);
                values.put(MediaStore.Images.Media.IS_PENDING, 1);
                uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
                if (uri == null) throw new IllegalStateException(ResUtil.getString(R.string.detail_image_save_failed));
                try (OutputStream output = resolver.openOutputStream(uri)) {
                    if (output == null) throw new IllegalStateException(ResUtil.getString(R.string.detail_image_save_failed));
                    download(url, headers, output);
                }
                values.clear();
                values.put(MediaStore.Images.Media.IS_PENDING, 0);
                resolver.update(uri, values, null, null);
                success(callback, Environment.DIRECTORY_PICTURES + File.separator + ALBUM + File.separator + displayName);
            } catch (Exception e) {
                if (uri != null) App.get().getContentResolver().delete(uri, null, null);
                error(callback, e);
            }
        });
    }

    private static void saveLegacy(String url, Map<String, String> headers, String prefix, Callback callback) {
        Task.execute(() -> {
            String displayName = fileName(url, prefix);
            String mimeType = mimeType(displayName);
            try {
                File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), ALBUM);
                if (!dir.exists() && !dir.mkdirs()) throw new IllegalStateException(ResUtil.getString(R.string.detail_image_save_failed));
                File file = uniqueFile(dir, displayName);
                try (OutputStream output = new FileOutputStream(file)) {
                    download(url, headers, output);
                }
                MediaScannerConnection.scanFile(App.get(), new String[]{file.getAbsolutePath()}, new String[]{mimeType}, null);
                success(callback, file.getAbsolutePath());
            } catch (Exception e) {
                error(callback, e);
            }
        });
    }

    private static void download(String url, Map<String, String> headers, OutputStream output) throws Exception {
        try (Response response = (headers == null || headers.isEmpty() ? OkHttp.newCall(url, TAG) : OkHttp.newCall(url, headers)).execute()) {
            if (!response.isSuccessful()) throw new IllegalStateException(response.message());
            ResponseBody body = response.body();
            if (body == null) throw new IllegalStateException(ResUtil.getString(R.string.detail_image_save_failed));
            try (InputStream input = body.byteStream()) {
                byte[] buffer = new byte[16384];
                int read;
                while ((read = input.read(buffer)) != -1) output.write(buffer, 0, read);
                output.flush();
            }
        }
    }

    private static File uniqueFile(File dir, String displayName) {
        File file = new File(dir, displayName);
        if (!file.exists()) return file;
        String name = displayName;
        String ext = "";
        int dot = displayName.lastIndexOf('.');
        if (dot >= 0) {
            name = displayName.substring(0, dot);
            ext = displayName.substring(dot);
        }
        int index = 1;
        do {
            file = new File(dir, name + "_" + index++ + ext);
        } while (file.exists());
        return file;
    }

    private static String fileName(String url, String prefix) {
        String ext = extension(url);
        return prefix + new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(new Date()) + ext;
    }

    private static String extension(String url) {
        String clean = url.split("\\?")[0].split("#")[0].toLowerCase(Locale.US);
        int slash = clean.lastIndexOf('/');
        int dot = clean.lastIndexOf('.');
        if (dot > slash) {
            String ext = clean.substring(dot);
            if (".jpg".equals(ext) || ".jpeg".equals(ext) || ".png".equals(ext) || ".webp".equals(ext)) return ext;
        }
        return ".jpg";
    }

    private static String mimeType(String displayName) {
        String lower = displayName.toLowerCase(Locale.US);
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".webp")) return "image/webp";
        return "image/jpeg";
    }

    private static String normalize(String url) {
        if (TextUtils.isEmpty(url)) return "";
        url = UrlUtil.convert(url.trim());
        if (url.startsWith("//")) url = "https:" + url;
        int header = url.indexOf("@Headers=");
        int cookie = url.indexOf("@Cookie=");
        int referer = url.indexOf("@Referer=");
        int agent = url.indexOf("@User-Agent=");
        int cut = firstPositive(header, cookie, referer, agent);
        if (cut > 0) url = url.substring(0, cut);
        return url.startsWith("http://") || url.startsWith("https://") ? url : "";
    }

    private static int firstPositive(int... values) {
        int result = -1;
        for (int value : values) {
            if (value <= 0) continue;
            result = result < 0 ? value : Math.min(result, value);
        }
        return result;
    }

    private static void success(Callback callback, String name) {
        if (callback != null) App.post(() -> callback.success(name));
    }

    private static void error(Callback callback, Exception e) {
        if (callback == null) return;
        String message = TextUtils.isEmpty(e.getMessage()) ? ResUtil.getString(R.string.detail_image_save_failed) : e.getMessage();
        App.post(() -> callback.error(message));
    }

    public interface Callback {

        void success(String name);

        void error(String message);
    }
}
