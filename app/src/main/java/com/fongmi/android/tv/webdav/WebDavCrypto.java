package com.fongmi.android.tv.webdav;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

public final class WebDavCrypto {
    public interface Check { void run() throws IOException; }

    private static final byte[] MAGIC = {'W', 'D', 'E', 1};
    private static final int ITERATIONS = 600_000;
    private static final int FRAME = 64 * 1024;
    private static final int TAG = 16;
    private static final SecureRandom RANDOM = new SecureRandom();
    private final byte[] key;
    private final byte[] salt;

    WebDavCrypto(byte[] key, byte[] salt) {
        if (key.length != 32 || salt.length != 16) throw new IllegalArgumentException("Invalid encryption parameters");
        this.key = key.clone();
        this.salt = salt.clone();
    }

    static byte[] salt() { return random(16); }
    static byte[] readSalt(InputStream in) throws IOException { return Arrays.copyOfRange(header(in), 4, 20); }

    static WebDavCrypto derive(char[] passphrase, byte[] salt, Check check) throws Exception {
        byte[] key = pbkdf2(passphrase, salt, ITERATIONS, check);
        try { return new WebDavCrypto(key, salt); }
        finally { Arrays.fill(key, (byte) 0); }
    }

    public static byte[] pbkdf2(char[] passphrase, byte[] salt, int iterations) throws Exception {
        return pbkdf2(passphrase, salt, iterations, () -> {});
    }

    private static byte[] pbkdf2(char[] passphrase, byte[] salt, int iterations, Check check) throws Exception {
        if (passphrase.length == 0 || iterations < 1) throw new GeneralSecurityException("Invalid key derivation input");
        ByteBuffer encoded = StandardCharsets.UTF_8.newEncoder().encode(CharBuffer.wrap(passphrase));
        byte[] password = new byte[encoded.remaining()];
        encoded.get(password);
        if (encoded.hasArray()) Arrays.fill(encoded.array(), (byte) 0);
        byte[] current = new byte[32];
        try {
            Mac mac = mac(password);
            mac.update(salt);
            mac.update(new byte[] {0, 0, 0, 1});
            mac.doFinal(current, 0);
            byte[] result = current.clone();
            for (int i = 1; i < iterations; i++) {
                if ((i & 1023) == 0) check.run();
                mac.update(current);
                mac.doFinal(current, 0);
                for (int j = 0; j < 32; j++) result[j] ^= current[j];
            }
            return result;
        } finally {
            Arrays.fill(password, (byte) 0);
            Arrays.fill(current, (byte) 0);
        }
    }

    void clear() { Arrays.fill(key, (byte) 0); }

    void seal(String context, InputStream input, OutputStream output, long limit, Check check) throws Exception {
        byte[] header = ByteBuffer.allocate(36).put(MAGIC).put(salt).put(random(16)).array();
        byte[] contextBytes = context.getBytes(StandardCharsets.UTF_8);
        DataOutputStream out = new DataOutputStream(output);
        out.write(header);
        byte[] buffer = new byte[FRAME];
        byte[] messageKey = messageKey(header);
        long total = 0;
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            for (int seq = 0; ; seq++) {
                check.run();
                int len = 0;
                while (len < FRAME) {
                    int n = input.read(buffer, len, FRAME - len);
                    if (n < 0) break;
                    if (n == 0) throw new IOException("Empty stream read");
                    len += n;
                    if (total + len > limit) throw new IOException("Sync payload exceeds size limit");
                    check.run();
                }
                total += len;
                init(cipher, Cipher.ENCRYPT_MODE, messageKey, header, contextBytes, seq, len);
                out.writeInt(len);
                out.write(cipher.doFinal(buffer, 0, len));
                if (len == 0) return;
            }
        } finally {
            Arrays.fill(buffer, (byte) 0);
            Arrays.fill(messageKey, (byte) 0);
        }
    }

    void open(String context, InputStream input, OutputStream output, long limit, Check check) throws Exception {
        DataInputStream in = new DataInputStream(input);
        byte[] header = header(in);
        if (!Arrays.equals(salt, Arrays.copyOfRange(header, 4, 20))) throw new IOException("Unexpected encryption vault");
        byte[] contextBytes = context.getBytes(StandardCharsets.UTF_8);
        byte[] messageKey = messageKey(header);
        long total = 0;
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            for (int seq = 0; ; seq++) {
                check.run();
                int len = in.readInt();
                if (len < 0 || len > FRAME || total + len > limit) throw new IOException("Invalid encrypted payload size");
                byte[] encrypted = new byte[len + TAG];
                in.readFully(encrypted);
                init(cipher, Cipher.DECRYPT_MODE, messageKey, header, contextBytes, seq, len);
                byte[] plain;
                try { plain = cipher.doFinal(encrypted); }
                catch (GeneralSecurityException e) { throw new IOException("Wrong passphrase or corrupted encrypted sync data"); }
                if (len == 0) {
                    if (in.read() != -1) throw new IOException("Trailing encrypted content");
                    return;
                }
                check.run();
                output.write(plain);
                Arrays.fill(plain, (byte) 0);
                total += len;
            }
        } finally { Arrays.fill(messageKey, (byte) 0); }
    }

    static long maxSealed(long length) {
        return 36 + length + ((length + FRAME - 1) / FRAME + 1) * (4 + TAG);
    }

    private byte[] messageKey(byte[] header) throws GeneralSecurityException {
        return mac(key).doFinal(header);
    }

    private static void init(Cipher cipher, int mode, byte[] key, byte[] header, byte[] context, int seq, int len) throws GeneralSecurityException {
        if (seq < 0) throw new GeneralSecurityException("Too many encryption frames");
        byte[] nonce = ByteBuffer.allocate(12).putInt(seq).array();
        cipher.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
        cipher.updateAAD(header);
        cipher.updateAAD(ByteBuffer.allocate(8).putInt(seq).putInt(len).array());
        cipher.updateAAD(context);
    }

    private static byte[] header(InputStream in) throws IOException {
        byte[] h = new byte[36];
        new DataInputStream(in).readFully(h);
        if (!Arrays.equals(MAGIC, Arrays.copyOf(h, MAGIC.length))) throw new IOException("Unknown encrypted sync format");
        return h;
    }

    private static byte[] random(int size) {
        byte[] out = new byte[size];
        RANDOM.nextBytes(out);
        return out;
    }

    private static Mac mac(byte[] key) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac;
    }
}
