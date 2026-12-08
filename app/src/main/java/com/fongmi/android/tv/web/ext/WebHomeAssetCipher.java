package com.fongmi.android.tv.web.ext;

import com.github.catvod.crawler.SpiderDebug;

import java.nio.charset.StandardCharsets;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 内置 WebHome 脚本的静态资源解密。
 *
 * <p>APK 里的 assets 很容易被直接解包读取，所以内置脚本不再以 .js 明文存放：
 * 资源文件是二进制密文，文件名也不带功能含义。真正的内容在这里用 AES-GCM 还原后
 * 再交给扩展注入。密钥拆成两段在运行时合并，避免在代码里出现一整段可直接复制的 key。
 *
 * <p>密文格式：[12 字节 IV][AES-GCM 密文 + 16 字节 tag]，不带文件头，避免被按魔数识别。
 */
final class WebHomeAssetCipher {

    private static final String TAG = "webhome-ext";
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final byte[] KEY_A = {
            (byte) 201, 92, (byte) 172, (byte) 132, (byte) 195, (byte) 161, (byte) 254, 67,
            1, (byte) 203, (byte) 214, 80, (byte) 147, 72, 68, 126
    };
    private static final byte[] KEY_B = {
            22, (byte) 208, 91, (byte) 250, (byte) 181, (byte) 142, 32, 52,
            83, 71, 78, (byte) 248, (byte) 146, (byte) 243, 22, 24
    };
    private static volatile byte[] key;

    private WebHomeAssetCipher() {
    }

    static String decrypt(byte[] data) {
        if (data == null || data.length <= IV_BYTES + 16) return "";
        try {
            byte[] iv = new byte[IV_BYTES];
            System.arraycopy(data, 0, iv, 0, IV_BYTES);
            int length = data.length - IV_BYTES;
            byte[] body = new byte[length];
            System.arraycopy(data, IV_BYTES, body, 0, length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(mergedKey(), "AES"),
                    new GCMParameterSpec(TAG_BITS, iv));
            return new String(cipher.doFinal(body), StandardCharsets.UTF_8);
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "builtin blob decrypt failed: %s", e.getMessage());
            return "";
        }
    }

    private static byte[] mergedKey() {
        byte[] value = key;
        if (value != null) return value;
        synchronized (WebHomeAssetCipher.class) {
            if (key == null) {
                byte[] merged = new byte[KEY_A.length + KEY_B.length];
                System.arraycopy(KEY_A, 0, merged, 0, KEY_A.length);
                System.arraycopy(KEY_B, 0, merged, KEY_A.length, KEY_B.length);
                key = merged;
            }
            return key;
        }
    }
}
