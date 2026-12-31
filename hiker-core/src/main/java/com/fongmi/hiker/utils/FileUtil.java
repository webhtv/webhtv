package com.fongmi.hiker.utils;

import android.text.TextUtils;

import com.fongmi.hiker.compat.HikerFiles;
import com.fongmi.hiker.compat.HikerLog;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * 文件工具（对齐 hiker {@code utils/FileUtil} 里 JSEngine 用到的那几个方法）。
 *
 * <p>hiker 版本靠 {@code SettingConfig.rootDir} 定位 hiker://files，这里换成
 * {@link HikerFiles#path}，落点与站点目录一致（{@code <hiker 根>/files}）；规则私有区是这棵树下的
 * {@code rules/files} 子目录（对应本体 {@code rootDir/rules/files}）。
 * 其余方法（大小统计、列表等）JSEngine 用不到，不搬。
 */
public final class FileUtil {

    private FileUtil() {
    }

    /** hiker://files/xxx、file:///xxx → 绝对路径；其它写法（相对名）返回 null，由调用方自行拼目录。 */
    public static String getFilePath(String url) {
        if (TextUtils.isEmpty(url)) return null;
        if (url.startsWith("hiker://files/")) {
            return HikerFiles.path(url);
        } else if (url.startsWith("file://")) {
            return new File(url.replace("file://", "")).getAbsolutePath();
        }
        return null;
    }

    public static String getExistFilePath(String url) {
        String path = getFilePath(url);
        if (TextUtils.isEmpty(path)) return null;
        return new File(path).exists() ? path : null;
    }

    public static String fileToString(String path) {
        if (TextUtils.isEmpty(path)) return "";
        File file = new File(path);
        if (!file.exists() || !file.isFile()) return "";
        try {
            return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        } catch (Throwable e) {
            HikerLog.e(e, "读文件失败 %s", path);
            return "";
        }
    }

    /**
     * 本体 {@code FileUtil.getContentByCharsetDetect}：先按 UTF-8 严格解码，
     * 解不通再按 GB18030 解（中文站常见），都不行时退回宽松 UTF-8。
     * 之前这里只有 UTF-8 硬读，非 UTF-8 的文本文件会被读成一堆 U+FFFD。
     */
    public static String getContentByCharsetDetect(String path) {
        byte[] bytes = fileToBytes(path);
        if (bytes.length == 0) return "";
        try {
            java.nio.charset.CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT);
            return decoder.decode(java.nio.ByteBuffer.wrap(bytes)).toString();
        } catch (Throwable e) {
            try {
                return new String(bytes, "GB18030");
            } catch (Throwable ignored) {
                return new String(bytes, StandardCharsets.UTF_8);
            }
        }
    }

    public static void stringToFile(String content, String path) throws IOException {
        if (TextUtils.isEmpty(path)) throw new IOException("路径为空");
        File file = new File(path);
        File parent = file.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) throw new IOException("建目录失败：" + parent);
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write((content == null ? "" : content).getBytes(StandardCharsets.UTF_8));
            out.flush();
        }
    }

    public static byte[] fileToBytes(String path) {
        if (TextUtils.isEmpty(path)) return new byte[0];
        try {
            return Files.readAllBytes(new File(path).toPath());
        } catch (Throwable e) {
            HikerLog.e(e, "读文件失败 %s", path);
            return new byte[0];
        }
    }

    /**
     * 本体 {@code FileUtil.fileToInputStream}：给 {@code fetch(file, {inputStream:true})} 用。
     * 文件不存在/打不开返回 null（本体同样吞异常返回 null，脚本会收到 null 而不是字符串）。
     */
    public static java.io.InputStream fileToInputStream(String path) {
        if (TextUtils.isEmpty(path)) return null;
        try {
            return new FileInputStream(path);
        } catch (Throwable e) {
            HikerLog.w("文件流打开失败 %s %s", path, String.valueOf(e.getMessage()));
            return null;
        }
    }

    /** hiker 原实现：去掉扩展名，用于判断 JS 插件目录下的文件名是否合法。 */
    public static String getName(String name) {
        if (TextUtils.isEmpty(name)) return "";
        int index = name.lastIndexOf('.');
        return index > 0 ? name.substring(0, index) : name;
    }

    public static boolean copy(File src, File dst) {
        if (src == null || !src.exists()) return false;
        try {
            File parent = dst.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) return false;
            try (FileInputStream in = new FileInputStream(src); FileOutputStream out = new FileOutputStream(dst)) {
                byte[] buf = new byte[8192];
                int len;
                while ((len = in.read(buf)) > 0) out.write(buf, 0, len);
                out.flush();
            }
            return true;
        } catch (IOException e) {
            HikerLog.e(e, "复制文件失败 %s -> %s", src, dst);
            return false;
        }
    }
}
