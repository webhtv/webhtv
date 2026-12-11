package com.fongmi.android.tv.webdav;

import org.junit.Test;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import static org.junit.Assert.*;

public class WebDavCryptoTest {
    @Test public void pbkdf2MatchesSha256Vector() throws Exception {
        byte[] key = WebDavCrypto.pbkdf2("password".toCharArray(), "salt".getBytes(StandardCharsets.UTF_8), 2);
        StringBuilder hex = new StringBuilder();
        for (byte b : key) hex.append(String.format("%02x", b & 255));
        assertEquals("ae4d0c95af6b46d32d0adff928f06dd02a303f8ef3c251dfd6e2d85a95474c43", hex.toString());
    }

    @Test public void streamChecksKeyContextTruncationAndTampering() throws Exception {
        byte[] salt = new byte[16];
        byte[] data = new byte[280000];
        for (int i = 0; i < data.length; i++) data[i] = (byte) (i * 19);
        WebDavCrypto c = new WebDavCrypto(new byte[32], salt);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        c.seal("fixture", new ByteArrayInputStream(data), out, data.length, () -> {});
        byte[] cipher = out.toByteArray();
        assertArrayEquals(data, open(c, "fixture", cipher, data.length));
        assertThrows(Exception.class, () -> open(c, "different", cipher, data.length));
        byte[] wrong = new byte[32]; wrong[0] = 1;
        assertThrows(Exception.class, () -> open(new WebDavCrypto(wrong, salt), "fixture", cipher, data.length));
        assertThrows(Exception.class, () -> open(c, "fixture", Arrays.copyOf(cipher, cipher.length - 1), data.length));
        assertThrows(Exception.class, () -> open(c, "fixture", cipher, data.length - 1));
        cipher[cipher.length / 2] ^= 1;
        assertThrows(Exception.class, () -> open(c, "fixture", cipher, data.length));
    }

    @Test public void aes256GcmMatchesNistKnownAnswer() throws Exception {
        javax.crypto.Cipher cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, new javax.crypto.spec.SecretKeySpec(new byte[32], "AES"),
                new javax.crypto.spec.GCMParameterSpec(128, new byte[12]));
        assertEquals("cea7403d4d606b6e074ec5d3baf39d18d0d1c8a799996bf0265b98b5d48ab919", WebDavJournal.hex(cipher.doFinal(new byte[16])));
    }

    @Test public void emptyAndExactFrameHaveAuthenticatedTermination() throws Exception {
        WebDavCrypto crypto = new WebDavCrypto(new byte[32], new byte[16]);
        for (int size : new int[] {0, 65536, 65537}) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            crypto.seal("boundary", new ByteArrayInputStream(new byte[size]), out, size, () -> {});
            byte[] cipher = out.toByteArray();
            assertEquals(WebDavCrypto.maxSealed(size), cipher.length);
            assertEquals(size, open(crypto, "boundary", cipher, size).length);
            assertThrows(Exception.class, () -> open(crypto, "boundary", Arrays.copyOf(cipher, cipher.length - 20), size));
            assertThrows(Exception.class, () -> open(crypto, "boundary", Arrays.copyOf(cipher, cipher.length + 1), size));
        }
    }

    private static byte[] open(WebDavCrypto c, String context, byte[] cipher, int limit) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        c.open(context, new ByteArrayInputStream(cipher), out, limit, () -> {});
        return out.toByteArray();
    }
}
