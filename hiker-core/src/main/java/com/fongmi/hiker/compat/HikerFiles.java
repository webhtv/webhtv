package com.fongmi.hiker.compat;

import android.text.TextUtils;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * hiker://files 虚拟路径的真实落点。
 *
 * <p>本体 {@code hiker://files/<x>} 落在 {@code rootDir/<x>}；这里同构映射到
 * {@code HikerEnv.filesRoot()/<x>}（即 {@code <hiker 根>/files/<x>}），所以规则写的
 * {@code hiker://files/rules/xxx/y.js} 与小程序包解包后的 js/资源都在这棵树下。
 *
 * <p>注意分区：{@code rules/files} 是规则私有区（本体 JSEngine.getFilesDir 就在这里），
 * 公开区与私有区必须在同一棵树下但不同子目录，否则 JSEngine 的「私有区不许公开读写」守卫
 * 会把整片 hiker://files 都判成私有区（规则公开写全部被静默丢弃）。
 */
public final class HikerFiles {

    private HikerFiles() {
    }

    /** hiker://files/xxx、file:///xxx、绝对路径 → 真实文件路径。 */
    public static String path(String filePath) {
        if (TextUtils.isEmpty(filePath)) return "";
        if (filePath.startsWith("hiker://files/")) {
            String name = filePath.substring("hiker://files/".length());
            return new File(HikerEnv.filesRoot(), name).getAbsolutePath();
        }
        if (filePath.startsWith("file://")) return filePath.substring("file://".length());
        return filePath;
    }

    public static String read(String filePath) {
        File file = new File(path(filePath));
        if (!file.exists() || !file.isFile()) return "";
        try {
            return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        } catch (Throwable e) {
            HikerLog.e(e);
            return "";
        }
    }

    public static byte[] bytesOf(String filePath) {
        File file = new File(path(filePath));
        if (!file.exists() || !file.isFile()) return new byte[0];
        try {
            return Files.readAllBytes(file.toPath());
        } catch (Throwable e) {
            HikerLog.e(e);
            return new byte[0];
        }
    }

    public static boolean write(String filePath, String content) {
        File file = new File(path(filePath));
        File parent = file.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) return false;
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write((content == null ? "" : content).getBytes(StandardCharsets.UTF_8));
            out.flush();
            return true;
        } catch (IOException e) {
            HikerLog.e(e);
            return false;
        }
    }

    public static String name(String path) {
        if (TextUtils.isEmpty(path)) return "";
        return new File(path).getName();
    }

    public static boolean delete(String filePath) {
        File file = new File(path(filePath));
        return file.exists() && file.delete();
    }
}
