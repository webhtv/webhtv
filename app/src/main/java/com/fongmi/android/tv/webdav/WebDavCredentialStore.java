package com.fongmi.android.tv.webdav;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import com.fongmi.android.tv.App;
import java.io.File;
import java.io.FileOutputStream;
import java.security.KeyStore;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

public final class WebDavCredentialStore {
    private static final String ALIAS = "webhtv.webdav.settings.v1";
    private static final byte[] AAD = {87, 68, 83, 1};
    private final AtomicFile file = new AtomicFile(new File(App.get().getNoBackupFilesDir(), "webdav-settings.enc"));

    byte[] read() throws Exception {
        if (!file.getBaseFile().exists() && !new File(file.getBaseFile().getPath() + ".bak").exists()) return null;
        if (file.getBaseFile().length() > 131072 || new File(file.getBaseFile().getPath() + ".bak").length() > 131072)
            throw new IllegalStateException("Invalid encrypted settings");
        return open(file.readFully(), key());
    }
    void write(byte[] plain) throws Exception {
        byte[] encrypted = seal(plain, key());
        FileOutputStream output = null;
        try {
            output = file.startWrite();
            output.write(encrypted);
            file.finishWrite(output);
        } catch (Exception failure) {
            if (output != null) file.failWrite(output);
            throw failure;
        }
    }
    private SecretKey key() throws Exception {
        return key(ALIAS);
    }

    public static SecretKey key(String alias) throws Exception {
        if (android.os.Build.VERSION.SDK_INT < 23) throw new IllegalStateException("Secure storage requires Android 6 or later");
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (store.containsAlias(alias)) return (SecretKey) store.getKey(alias, null);
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return generator.generateKey();
    }
    public static byte[] seal(byte[] plain, SecretKey key) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key);
        cipher.updateAAD(AAD);
        byte[] encrypted = cipher.doFinal(plain);
        byte[] result = new byte[4 + 12 + encrypted.length];
        System.arraycopy(AAD, 0, result, 0, 4);
        System.arraycopy(cipher.getIV(), 0, result, 4, 12);
        System.arraycopy(encrypted, 0, result, 16, encrypted.length);
        return result;
    }
    public static byte[] open(byte[] encrypted, SecretKey key) throws Exception {
        if (encrypted.length < 32 || !Arrays.equals(AAD, Arrays.copyOf(encrypted, 4))) throw new IllegalStateException("Invalid encrypted settings");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, encrypted, 4, 12));
        cipher.updateAAD(AAD);
        return cipher.doFinal(encrypted, 16, encrypted.length - 16);
    }
}
