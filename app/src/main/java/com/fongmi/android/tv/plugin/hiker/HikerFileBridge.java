package com.fongmi.android.tv.plugin.hiker;

import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.text.TextUtils;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.reader.ReaderBook;
import com.fongmi.android.tv.reader.ReaderChapter;
import com.fongmi.android.tv.reader.ReaderEpub;
import com.fongmi.android.tv.utils.FileUtil;
import com.fongmi.android.tv.utils.QRCode;
import com.fongmi.hiker.compat.HikerFiles;
import com.fongmi.hiker.compat.HikerHost;
import com.github.catvod.crawler.SpiderDebug;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 文件类 JS API 的宿主实现（main 源集，电视端/手机端共用）。
 *
 * <p>对应海阔 {@code JSEngine} 里的 {@code createQRCodeToFile}、{@code shareDirectory}、
 * {@code getEpubChapters/getEpubContent0/getEpubMetadata}：这几件都要 Android 的位图编码、
 * 系统分享、epub 解包，{@code hiker-core} 里没有，所以在此实现，由 {@link HikerUi#install()} 注册。
 *
 * <p>返回约定照海阔：成功给结果（{@code file://} 路径 / JSON / 正文），失败给 {@code toast://} 说明，
 * 规则把这些字符串直接当 toast 或路径用。
 */
public final class HikerFileBridge implements HikerHost.FileBridge {

    private static final String TAG = "hiker";
    /** 海阔用 ScreenUtil.getScreenMin 当边长；这里固定一个清晰又不过大的值。 */
    private static final int QR_SIZE = 480;
    /** 海阔 shareDirectory 的兜底压缩包后缀。 */
    private static final String ZIP_SUFFIX = ".hk合集.zip";

    @Override
    public String qrCodeToFile(String text) {
        if (TextUtils.isEmpty(text) || "null".equals(text)) return "toast://二维码内容不能为空";
        try {
            Bitmap bitmap = QRCode.getBitmap(text, QR_SIZE, 1);
            if (bitmap == null) return "toast://生成二维码失败";
            File dir = new File(App.get().getCacheDir(), "hiker-qr");
            if (!dir.exists() && !dir.mkdirs()) return "toast://生成二维码文件失败";
            File file = new File(dir, System.currentTimeMillis() + ".jpeg");
            try (OutputStream out = new FileOutputStream(file)) {
                bitmap.compress(Bitmap.CompressFormat.JPEG, 100, out);
            }
            bitmap.recycle();
            SpiderDebug.log(TAG, "createQRCodeToFile 已生成 len=%d", file.length());
            return "file://" + file.getAbsolutePath();
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "createQRCodeToFile 失败：%s", e.toString());
            return "toast://生成二维码文件失败";
        }
    }

    @Override
    public void shareDirectory(String path, String name) {
        File dir = new File(HikerFiles.path(path));
        if (!dir.exists() || !dir.isDirectory()) {
            toast(dir.getName() + "文件夹不存在");
            return;
        }
        File[] children = dir.listFiles();
        if (children == null || children.length == 0) {
            toast(dir.getName() + "文件夹为空");
            return;
        }
        // 海阔：第二个参数为空时用「目录名 + .hk合集.zip」，非空就原样当压缩包名。
        String zipName = TextUtils.isEmpty(name) ? dir.getName() + ZIP_SUFFIX : name;
        File zip = new File(new File(App.get().getCacheDir(), "_cache"), zipName);
        File parent = zip.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        if (zip.exists() && !zip.delete()) SpiderDebug.log(TAG, "shareDirectory 旧压缩包删除失败 %s", zip.getName());
        try {
            List<File> source = new ArrayList<>();
            for (File child : children) source.add(child);
            if (!zip(source, zip)) {
                toast("压缩文件夹失败");
                return;
            }
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "shareDirectory 压缩失败：%s", e.toString());
            toast("压缩文件夹失败");
            return;
        }
        SpiderDebug.log(TAG, "shareDirectory 已打包 %s bytes=%d", zip.getName(), zip.length());
        shareFile(zip);
    }

    @Override
    public String epubChapters(String path) {
        JSONArray out = new JSONArray();
        try {
            ReaderBook book = openEpub(path);
            if (book == null) return "[]";
            for (int i = 0; i < book.chapters.size(); i++) {
                ReaderChapter chapter = book.chapters.get(i);
                JSONObject item = new JSONObject();
                item.put("title", chapter == null ? "" : String.valueOf(chapter.title()));
                item.put("index", i);
                // 海阔的 BookChapter.url 是章节在 epub 里的相对路径，规则常拿它当 id 用。
                item.put("url", i < book.epubEntries.size() ? book.epubEntries.get(i) : "");
                out.put(item);
            }
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "getEpubChapters 失败 path=%s err=%s", path, e.toString());
        }
        return out.toString();
    }

    @Override
    public String epubContent(String path, String chapter) {
        try {
            ReaderBook book = openEpub(path);
            if (book == null) return "";
            int index = indexOf(book, chapter);
            if (index < 0) {
                SpiderDebug.log(TAG, "getEpubContent0 找不到章节 path=%s chapter=%s", path, chapter);
                return "";
            }
            return ReaderEpub.chapter(book, index);
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "getEpubContent0 失败 path=%s err=%s", path, e.toString());
            return "";
        }
    }

    @Override
    public String epubMetadata(String path) {
        JSONObject out = new JSONObject();
        try {
            File file = new File(HikerFiles.path(path));
            ReaderBook book = openEpub(path);
            // 宿主 epub 解析只认 Dublin Core 的 title，作者/语言/出版方没有解析出来，
            // 这里只给确实拿到的字段，不拿空值凑数。
            if (book != null && !TextUtils.isEmpty(book.title)) out.put("title", book.title);
            if (file.exists()) out.put("size", file.length());
            out.put("format", "epub");
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "getEpubMetadata 失败 path=%s err=%s", path, e.toString());
        }
        return out.toString();
    }

    /* ---------------- 内部 ---------------- */

    private static ReaderBook openEpub(String path) throws Exception {
        File file = new File(HikerFiles.path(path));
        if (!file.exists() || !file.isFile()) {
            SpiderDebug.log(TAG, "epub 文件不存在 path=%s", path);
            return null;
        }
        return ReaderEpub.parse(file);
    }

    /** 海阔的 chapter 参数既可能是序号，也可能是章节在 epub 里的相对路径。 */
    private static int indexOf(ReaderBook book, String chapter) {
        if (TextUtils.isEmpty(chapter)) return -1;
        String value = chapter.trim();
        try {
            int index = Integer.parseInt(value);
            if (index >= 0 && index < book.epubEntries.size()) return index;
        } catch (Throwable ignored) {
        }
        int at = book.epubEntries.indexOf(value);
        if (at >= 0) return at;
        // 规则有时传完整 file:// 或带锚点的路径，按结尾匹配一次。
        for (int i = 0; i < book.epubEntries.size(); i++) {
            String entry = book.epubEntries.get(i);
            if (!TextUtils.isEmpty(entry) && (entry.endsWith(value) || value.endsWith(entry))) return i;
        }
        return -1;
    }

    private static boolean zip(List<File> files, File target) {
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(target))) {
            for (File file : files) {
                if (file == null || !file.exists()) continue;
                if (file.isDirectory()) {
                    if (!zipDir(out, file, file.getName() + "/")) return false;
                } else {
                    if (!zipFile(out, file, file.getName())) return false;
                }
            }
            return true;
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "zip 失败 %s", e.toString());
            return false;
        }
    }

    private static boolean zipDir(ZipOutputStream out, File dir, String prefix) {
        File[] children = dir.listFiles();
        if (children == null) return true;
        for (File child : children) {
            if (child.isDirectory()) {
                if (!zipDir(out, child, prefix + child.getName() + "/")) return false;
            } else if (!zipFile(out, child, prefix + child.getName())) {
                return false;
            }
        }
        return true;
    }

    private static boolean zipFile(ZipOutputStream out, File file, String name) {
        try (FileInputStream in = new FileInputStream(file)) {
            out.putNextEntry(new ZipEntry(name));
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
            out.closeEntry();
            return true;
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "zipFile 失败 %s err=%s", name, e.toString());
            return false;
        }
    }

    private static void shareFile(File file) {
        App.post(() -> {
            try {
                Uri uri = FileUtil.getShareUri(file);
                if (uri == null) return;
                Intent intent = new Intent(Intent.ACTION_SEND);
                intent.setType("application/zip");
                intent.putExtra(Intent.EXTRA_STREAM, uri);
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                App.get().startActivity(Intent.createChooser(intent, "分享").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Throwable e) {
                SpiderDebug.log(TAG, "shareDirectory 分享失败：%s", e.toString());
            }
        });
    }

    private static void toast(String text) {
        SpiderDebug.log(TAG, "shareDirectory %s", text);
        // 规则脚本跑在引擎的 worker 线程上，Toast 必须回主线程。
        App.post(() -> com.fongmi.android.tv.utils.Notify.show(text));
    }
}
