package com.fongmi.android.tv.smb;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 可选的 SMB 登录信息存储。只在用户勾选“保存登录信息”时写入应用私有
 * SharedPreferences，密码用 AES/GCM 加密，不落明文。
 *
 * <p>按主机名保存用户名、密码和域；清除时只删对应主机。</p>
 *
 * <p>密钥优先使用 Android Keystore。部分精简电视固件没有可用的 Keystore，
 * 此时退回到应用私有目录 {@code noBackupFilesDir} 里的本地随机 AES-256
 * 密钥，并在密文前加 {@code local-v1:} 前缀，解密时按前缀选择密钥。
 * 这样“保存登录信息”在绝大多数设备上都能生效，不再因为 Keystore 缺失
 * 直接失败；本地密钥文件不参与系统备份，卸载应用即失效。</p>
 */
public final class SmbCredentialStore {

    private static final String PREF = "smb_credentials";
    private static final String ALIAS = "webhtv_smb_credentials";
    private static final String ANDROID_KEYSTORE = "AndroidKeyStore";
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    /** 本地回退密钥的密文前缀。带此前缀的密文用本地密钥解密，其余走 Keystore。 */
    private static final String LOCAL_PREFIX = "local-v1:";
    private static final String LOCAL_KEY_FILE = "smb_credentials.key";
    private static final int LOCAL_KEY_BYTES = 32;

    private SmbCredentialStore() {
    }

    public static final class Stored {
        public final String username;
        public final String password;
        public final String domain;

        Stored(String username, String password, String domain) {
            this.username = username == null ? "" : username;
            this.password = password == null ? "" : password;
            this.domain = domain == null ? "" : domain;
        }

        public boolean isEmpty() {
            return username.isEmpty() && password.isEmpty() && domain.isEmpty();
        }
    }

    public static void save(Context context, String host, String username, String password, String domain) throws Exception {
        if (host == null || host.trim().isEmpty()) return;
        JSONObject object = new JSONObject();
        object.put("u", username == null ? "" : username);
        object.put("p", password == null ? "" : password);
        object.put("d", domain == null ? "" : domain);
        prefs(context).edit().putString(key(host), encrypt(context, object.toString())).apply();
    }

    public static Stored load(Context context, String host) {
        if (host == null || host.trim().isEmpty()) return null;
        String value = prefs(context).getString(key(host), "");
        if (value.isEmpty()) return null;
        try {
            JSONObject object = new JSONObject(decrypt(context, value));
            return new Stored(object.optString("u", ""), object.optString("p", ""), object.optString("d", ""));
        } catch (Exception ignored) {
            return null;
        }
    }

    public static boolean has(Context context, String host) {
        return !prefs(context).getString(key(host), "").isEmpty();
    }

    public static void clear(Context context, String host) {
        if (host == null || host.trim().isEmpty()) return;
        prefs(context).edit().remove(key(host)).apply();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    private static String key(String host) {
        return host.trim().toLowerCase(java.util.Locale.ROOT);
    }

    private static String encrypt(Context context, String text) throws Exception {
        try {
            return encryptWith(key(), text);
        } catch (Throwable keystoreFailure) {
            // Keystore 不可用时用本地密钥，保证“保存登录信息”仍然可用。
            return LOCAL_PREFIX + encryptWith(localKey(context, true), text);
        }
    }

    private static String decrypt(Context context, String value) throws Exception {
        if (value.startsWith(LOCAL_PREFIX)) {
            return decryptWith(localKey(context, false), value.substring(LOCAL_PREFIX.length()));
        }
        return decryptWith(key(), value);
    }

    private static String encryptWith(SecretKey secret, String text) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, secret);
        byte[] iv = cipher.getIV();
        byte[] body = cipher.doFinal(text.getBytes(StandardCharsets.UTF_8));
        byte[] out = new byte[iv.length + body.length];
        System.arraycopy(iv, 0, out, 0, iv.length);
        System.arraycopy(body, 0, out, iv.length, body.length);
        return Base64.encodeToString(out, Base64.NO_WRAP);
    }

    private static String decryptWith(SecretKey secret, String value) throws Exception {
        byte[] input = Base64.decode(value, Base64.DEFAULT);
        if (input.length <= IV_BYTES) return "";
        byte[] iv = new byte[IV_BYTES];
        byte[] body = new byte[input.length - IV_BYTES];
        System.arraycopy(input, 0, iv, 0, IV_BYTES);
        System.arraycopy(input, IV_BYTES, body, 0, body.length);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, secret, new GCMParameterSpec(TAG_BITS, iv));
        return new String(cipher.doFinal(body), StandardCharsets.UTF_8);
    }

    /** 读取本地回退密钥；{@code create} 为 false 时缺失就报错，不偷偷生成。 */
    private static synchronized SecretKey localKey(Context context, boolean create) throws Exception {
        File file = new File(context.getApplicationContext().getNoBackupFilesDir(), LOCAL_KEY_FILE);
        if (!file.isFile()) {
            if (!create) throw new IllegalStateException("local smb key missing");
            byte[] raw = new byte[LOCAL_KEY_BYTES];
            new SecureRandom().nextBytes(raw);
            FileOutputStream out = new FileOutputStream(file);
            try {
                out.write(raw);
                out.flush();
            } finally {
                out.close();
            }
            file.setReadable(true, true);
            file.setWritable(true, true);
            // 读回校验，确认密钥真的落盘，避免用没保存成功的密钥加密。
            if (!Arrays.equals(raw, readKeyFile(file))) throw new IllegalStateException("local smb key not persisted");
        }
        byte[] raw = readKeyFile(file);
        if (raw.length != LOCAL_KEY_BYTES) throw new IllegalStateException("local smb key corrupted");
        return new SecretKeySpec(raw, "AES");
    }

    private static byte[] readKeyFile(File file) throws Exception {
        FileInputStream in = new FileInputStream(file);
        try {
            byte[] raw = new byte[LOCAL_KEY_BYTES];
            int read = 0;
            while (read < raw.length) {
                int count = in.read(raw, read, raw.length - read);
                if (count < 0) break;
                read += count;
            }
            return read == raw.length ? raw : Arrays.copyOf(raw, read);
        } finally {
            in.close();
        }
    }

    private static SecretKey key() throws Exception {
        KeyStore store = KeyStore.getInstance(ANDROID_KEYSTORE);
        store.load(null);
        if (store.containsAlias(ALIAS)) return (SecretKey) store.getKey(ALIAS, null);
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE);
        generator.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build());
        return generator.generateKey();
    }
}
