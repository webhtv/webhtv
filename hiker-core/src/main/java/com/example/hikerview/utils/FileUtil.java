package com.example.hikerview.utils;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * 海阔 8.x 规则资产（{@code hiker://assets/crypto-java.js}）里的 Java 兼容类。
 *
 * <p>那份资产是海阔本体原样搬过来的，里面写死了
 * {@code const FileUtil = com.example.hikerview.utils.FileUtil;}，再用
 * {@code FileUtil.toBytes(input)} / {@code FileUtil.toInputStream(bytes)}
 * 在「流 ↔ 字节」之间倒换（图片解密脚本就拿它把 {@code input} 变成 {@code CryptoUtil.Data}）。
 * webhtv 没有这个包，规则一 require 这份资产就会在
 * {@code com.example.hikerview} 上抛「找不到包/类」，整段图片解密直接失败。
 *
 * <p>所以这里按本体那两个方法的语义补一个同名兼容类，方法只做字节倒换，不引入新行为：
 * <ul>
 *   <li>{@code toBytes(InputStream)}：读完整个流（本体实现是同名工具方法，读满 4KB 缓冲直到 EOF）；</li>
 *   <li>{@code toInputStream(byte[])}：包成 {@link ByteArrayInputStream} 还给脚本。</li>
 * </ul>
 * 放在 {@code com.example.hikerview} 包下是刻意的：规则资产生成的代码里写的就是这个全名，
 * 换成别的包名就得改资产本身（下次更新资产又会丢）。
 */
public final class FileUtil {

    private FileUtil() {
    }

    /** 读完整个流，不负责关闭（调用方的 InputStream 由调用方管）。 */
    public static byte[] toBytes(InputStream in) throws IOException {
        if (in == null) return new byte[0];
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int read;
        while ((read = in.read(buffer)) != -1) {
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    /** 字节 → 流：脚本侧 {@code CryptoUtil.Data.toInputStream()} 用的就是这个。 */
    public static InputStream toInputStream(byte[] bytes) {
        return new ByteArrayInputStream(bytes == null ? new byte[0] : bytes);
    }

    /** 整个文件读成字节（8.83 plugin.js 的 convertBase64Image 用到同名方法）。 */
    public static byte[] fileToBytes(String path) throws IOException {
        File file = new File(path);
        if (!file.exists()) return new byte[0];
        try (InputStream in = new FileInputStream(file)) {
            return toBytes(in);
        }
    }

    /**
     * 海阔 8.83 {@code FileUtil.png2Ts(path)}：把伪装成图片的 ts 切片还原成 .ts。
     *
     * <p>8.83 用 BitmapFactory 判 mime，png 跳 8 字节、bmp 跳 14 字节，其余原样返回入参；
     * 这里改成读文件头判 PNG/BMP 魔数，判据等价但不解码整张图（省内存、也不需要 android 图形栈）。
     * 输出路径 = 入参换 .ts 后缀，返回输出文件的绝对路径（8.83 同样返回 .ts 路径）。
     */
    public static String png2Ts(String path) {
        if (path == null) return path;
        File src = new File(path);
        if (!src.exists()) return path;
        int dot = path.lastIndexOf('.');
        String out = (dot > 0 ? path.substring(0, dot) : path) + ".ts";
        int skip;
        try (InputStream in = new FileInputStream(src)) {
            byte[] head = new byte[16];
            int read = in.read(head);
            if (read >= 8 && (head[0] & 0xff) == 0x89 && head[1] == 'P' && head[2] == 'N' && head[3] == 'G') {
                skip = 8;
            } else if (read >= 2 && head[0] == 'B' && head[1] == 'M') {
                skip = 14;
            } else {
                return path;
            }
        } catch (IOException e) {
            return path;
        }
        File dst = new File(out);
        if (dst.exists() && !dst.delete()) return path;
        try (InputStream in = new FileInputStream(src); FileOutputStream fos = new FileOutputStream(dst)) {
            in.skip(skip);
            byte[] buffer = new byte[1024 * 1024];
            int read;
            while ((read = in.read(buffer)) != -1) {
                fos.write(buffer, 0, read);
            }
        } catch (IOException e) {
            return path;
        }
        return dst.getAbsolutePath();
    }
}
