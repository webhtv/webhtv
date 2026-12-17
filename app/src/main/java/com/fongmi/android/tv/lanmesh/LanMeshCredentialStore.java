package com.fongmi.android.tv.lanmesh;

import android.util.AtomicFile;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.webdav.WebDavCredentialStore;

import java.io.File;
import java.io.FileOutputStream;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

public final class LanMeshCredentialStore {
    private static final int MAX_FILE_BYTES = 131072;
    private static final String ALIAS = "webhtv.lanmesh.settings.v1";
    private static final byte[] AAD = {'L', 'M', 'S', 1};
    private final Storage storage;
    private final KeySupplier keySupplier;

    public interface Storage { byte[] read() throws Exception; void write(byte[] bytes) throws Exception; void clear(); }
    public interface KeySupplier { SecretKey get() throws Exception; }

    public LanMeshCredentialStore() {
        this(new AndroidStorage(new File(App.get().getNoBackupFilesDir(), "lan-mesh-settings.enc")),
                () -> WebDavCredentialStore.key(ALIAS));
    }

    public LanMeshCredentialStore(File target, KeySupplier keySupplier) {
        this(new AndroidStorage(target), keySupplier);
    }

    public LanMeshCredentialStore(Storage storage, KeySupplier keySupplier) {
        this.storage = storage;
        this.keySupplier = keySupplier;
    }

    public byte[] read() throws Exception {
        byte[] encrypted = storage.read();
        if (encrypted == null) return null;
        try { return open(encrypted, keySupplier.get()); }
        finally { Arrays.fill(encrypted, (byte) 0); }
    }

    public void write(byte[] plain) throws Exception {
        if (plain == null || plain.length > MAX_FILE_BYTES - 32) throw new IllegalArgumentException("Invalid LAN mesh settings size");
        byte[] encrypted = seal(plain, keySupplier.get());
        try { storage.write(encrypted); }
        finally { Arrays.fill(encrypted, (byte) 0); }
    }

    public void clear() { storage.clear(); }

    private static final class AndroidStorage implements Storage {
        private final AtomicFile file;
        AndroidStorage(File target) { file = new AtomicFile(target); }
        @Override public byte[] read() throws Exception {
            if (!file.getBaseFile().exists() && !new File(file.getBaseFile().getPath() + ".bak").exists()) return null;
            if (file.getBaseFile().length() > 131072 || new File(file.getBaseFile().getPath() + ".bak").length() > 131072)
                throw new IllegalStateException("Invalid encrypted LAN mesh settings");
            return file.readFully();
        }
        @Override public void write(byte[] bytes) throws Exception {
            File parent = file.getBaseFile().getParentFile();
            if (parent != null && !parent.isDirectory()) parent.mkdirs();
            FileOutputStream output = null;
            try {
                output = file.startWrite();
                output.write(bytes);
                output.getFD().sync();
                file.finishWrite(output);
            } catch (Exception failure) {
                if (output != null) file.failWrite(output);
                throw failure;
            }
        }
        @Override public void clear() { file.delete(); }
    }

    public static byte[] seal(byte[] plain, SecretKey key) throws Exception {
        if (plain == null || plain.length > MAX_FILE_BYTES - 32) throw new IllegalArgumentException("Invalid LAN mesh settings size");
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
        if (encrypted == null || encrypted.length < 32 || encrypted.length > MAX_FILE_BYTES
                || !Arrays.equals(AAD, Arrays.copyOf(encrypted, 4)))
            throw new IllegalStateException("Invalid encrypted LAN mesh settings");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, encrypted, 4, 12));
        cipher.updateAAD(AAD);
        return cipher.doFinal(encrypted, 16, encrypted.length - 16);
    }
}
