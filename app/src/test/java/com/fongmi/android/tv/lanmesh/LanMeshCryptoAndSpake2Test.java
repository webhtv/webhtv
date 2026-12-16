package com.fongmi.android.tv.lanmesh;

import com.fongmi.android.tv.webdav.WebDavJournal;
import com.fongmi.android.tv.webdav.WebDavModule;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.util.Arrays;
import java.util.EnumSet;

import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;

import static org.junit.Assert.*;

public class LanMeshCryptoAndSpake2Test {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    private static byte[] fromHex(String hex) {
        byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++) out[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        return out;
    }

    @Test
    public void hkdfMatchesRfc5869TestCase1() throws Exception {
        byte[] ikm = fromHex("0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b");
        byte[] salt = fromHex("000102030405060708090a0b0c");
        byte[] info = fromHex("f0f1f2f3f4f5f6f7f8f9");
        byte[] okm = LanMeshCrypto.hkdfSha256(ikm, salt, info, 42);
        assertEquals("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865", WebDavJournal.hex(okm));
    }

    @Test
    public void rejectsNonP256KeysAndMalformedEncryptedFrames() throws Exception {
        java.security.KeyPairGenerator generator = java.security.KeyPairGenerator.getInstance("EC");
        generator.initialize(new java.security.spec.ECGenParameterSpec("secp384r1"));
        KeyPair secp384 = generator.generateKeyPair();
        assertThrows(GeneralSecurityException.class,
                () -> LanMeshCrypto.decodeEcPublicKey(secp384.getPublic().getEncoded()));
        assertThrows(GeneralSecurityException.class,
                () -> LanMeshCrypto.decodeEcPublicKey(new byte[]{1, 2, 3}));
        KeyPair p256 = LanMeshCrypto.generateEcKeyPair();
        byte[] offCurve = p256.getPublic().getEncoded().clone();
        int pointOffset = offCurve.length - 65;
        offCurve[pointOffset] = 0x04;
        Arrays.fill(offCurve, pointOffset + 1, offCurve.length, (byte) 0);
        assertThrows(GeneralSecurityException.class, () -> LanMeshCrypto.decodeEcPublicKey(offCurve));

        byte[] key = LanMeshCrypto.randomBytes(32);
        byte[] valid = LanMeshCrypto.sealBytes(key, LanMeshCrypto.DIR_C2S, 1, "POST /", new byte[]{1});
        assertThrows(Exception.class, () -> LanMeshCrypto.openBytes(key, LanMeshCrypto.DIR_C2S, 1, "POST /",
                Arrays.copyOf(valid, valid.length - 1), 10));
        assertThrows(Exception.class, () -> LanMeshCrypto.openBytes(key, LanMeshCrypto.DIR_C2S, 1, "POST /",
                valid, -1));
        assertThrows(Exception.class, () -> LanMeshCrypto.openBytes(key, LanMeshCrypto.DIR_C2S, 1, "POST /",
                valid, 0));
    }

    @Test
    public void ecdhSessionAndMultiFrameAeadRejectTamperAndWrongContext() throws Exception {
        byte[] secret = LanMeshCrypto.generateGroupSecret();
        byte[] auth = LanMeshCrypto.deriveAuthKey(secret);
        KeyPair a = LanMeshCrypto.generateEcKeyPair();
        KeyPair b = LanMeshCrypto.generateEcKeyPair();
        byte[] sharedA = LanMeshCrypto.ecdh(a.getPrivate(), LanMeshCrypto.decodeEcPublicKey(b.getPublic().getEncoded()));
        byte[] sharedB = LanMeshCrypto.ecdh(b.getPrivate(), LanMeshCrypto.decodeEcPublicKey(a.getPublic().getEncoded()));
        assertArrayEquals(sharedA, sharedB);
        byte[] nonceA = LanMeshCrypto.randomBytes(16);
        byte[] nonceB = LanMeshCrypto.randomBytes(16);
        LanMeshCrypto.SessionKeys keysA = LanMeshCrypto.deriveSessionKeys(sharedA, auth, nonceA, nonceB, "sess-1");
        LanMeshCrypto.SessionKeys keysB = LanMeshCrypto.deriveSessionKeys(sharedB, auth, nonceA, nonceB, "sess-1");
        assertArrayEquals(keysA.c2s, keysB.c2s);
        assertArrayEquals(keysA.s2c, keysB.s2c);
        assertFalse(Arrays.equals(keysA.c2s, keysA.s2c));

        // Multi-frame (> 2 * 64 KiB) + empty payload round-trips
        byte[] large = new byte[LanMeshCrypto.FRAME_PLAIN_MAX * 2 + 137];
        for (int i = 0; i < large.length; i++) large[i] = (byte) (i * 31 + 7);
        ByteArrayOutputStream sealed = new ByteArrayOutputStream();
        assertEquals(large.length, LanMeshCrypto.sealStream(keysA.c2s, LanMeshCrypto.DIR_C2S, 7L, "POST /p2p/v1/index", new ByteArrayInputStream(large), sealed, large.length));
        ByteArrayOutputStream opened = new ByteArrayOutputStream();
        assertEquals(large.length, LanMeshCrypto.openStream(keysB.c2s, LanMeshCrypto.DIR_C2S, 7L, "POST /p2p/v1/index", new ByteArrayInputStream(sealed.toByteArray()), opened, large.length));
        assertArrayEquals(large, opened.toByteArray());

        byte[] emptySealed = LanMeshCrypto.sealBytes(keysA.s2c, LanMeshCrypto.DIR_S2C, 1L, "GET /p2p/v1/object", new byte[0]);
        assertEquals(0, LanMeshCrypto.openBytes(keysB.s2c, LanMeshCrypto.DIR_S2C, 1L, "GET /p2p/v1/object", emptySealed, 1024).length);

        // Wrong seq, wrong direction, wrong AAD, tampered byte, and trailing byte all fail closed
        byte[] cipher = sealed.toByteArray();
        assertThrows(GeneralSecurityException.class, () -> LanMeshCrypto.openBytes(keysB.c2s, LanMeshCrypto.DIR_C2S, 8L, "POST /p2p/v1/index", cipher, large.length));
        assertThrows(GeneralSecurityException.class, () -> LanMeshCrypto.openBytes(keysB.c2s, LanMeshCrypto.DIR_S2C, 7L, "POST /p2p/v1/index", cipher, large.length));
        assertThrows(GeneralSecurityException.class, () -> LanMeshCrypto.openBytes(keysB.c2s, LanMeshCrypto.DIR_C2S, 7L, "POST /p2p/v1/notify", cipher, large.length));
        byte[] tampered = cipher.clone();
        tampered[tampered.length - 5] ^= 1;
        assertThrows(GeneralSecurityException.class, () -> LanMeshCrypto.openBytes(keysB.c2s, LanMeshCrypto.DIR_C2S, 7L, "POST /p2p/v1/index", tampered, large.length));
        byte[] trailing = Arrays.copyOf(cipher, cipher.length + 1);
        assertThrows(GeneralSecurityException.class, () -> LanMeshCrypto.openBytes(keysB.c2s, LanMeshCrypto.DIR_C2S, 7L, "POST /p2p/v1/index", trailing, large.length));
        keysA.clear();
        assertArrayEquals(new byte[32], keysA.c2s);
        assertArrayEquals(new byte[32], keysA.s2c);
    }

    @Test
    public void generatedManualInviteKeyIsHighEntropyAndRoundTrips() throws Exception {
        LanMeshSettings.Options source = new LanMeshSettings.Options(true, "Family", LanMeshCrypto.generateGroupSecret(), false,
                EnumSet.allOf(WebDavModule.class));
        String inviteKey = LanMeshSettings.buildManualInviteKey(source);
        assertEquals(43, inviteKey.length());
        assertNotEquals(inviteKey, LanMeshSettings.buildManualInviteKey(new LanMeshSettings.Options(true, "Family",
                LanMeshCrypto.generateGroupSecret(), false, EnumSet.allOf(WebDavModule.class))));
        LanMeshSettings.JoinInvite invite = LanMeshSettings.parseManualInviteKey("Family", inviteKey);
        assertEquals("Family", invite.groupName);
        assertArrayEquals(source.groupSecret(), invite.groupSecret());
        assertThrows(IllegalArgumentException.class,
                () -> LanMeshSettings.parseManualInviteKey("Family", "123456"));
    }

    @Test
    public void failedInvitePersistenceRetainsOptionsAndRejectsDuplicateModulesAndUri() throws Exception {
        KeyGenerator generator = KeyGenerator.getInstance("AES");
        generator.init(256);
        SecretKey key = generator.generateKey();
        final byte[][] saved = new byte[1][];
        final boolean[] failWrite = {false};
        LanMeshCredentialStore store = new LanMeshCredentialStore(new LanMeshCredentialStore.Storage() {
            @Override public byte[] read() { return saved[0] == null ? null : saved[0].clone(); }
            @Override public void write(byte[] bytes) throws Exception {
                if (failWrite[0]) throw new java.io.IOException("injected write failure");
                saved[0] = bytes.clone();
            }
            @Override public void clear() { saved[0] = null; }
        }, () -> key);
        LanMeshSettings.setStoreForTest(store);
        try {
            LanMeshSettings.Options original = LanMeshSettings.createGroup("Keep this group", false, EnumSet.of(WebDavModule.HISTORY));
            LanMeshSettings.markSuccess(17);
            String inviteKey = LanMeshSettings.buildManualInviteKey(original);
            failWrite[0] = true;
            assertThrows(Exception.class, () -> LanMeshSettings.joinWithManualInviteKey("Replacement", inviteKey, false, EnumSet.of(WebDavModule.CONFIG)));
            LanMeshSettings.markSuccess(18);
            assertThrows(java.io.IOException.class, LanMeshSettings::leaveGroup);
            assertEquals(17, LanMeshSettings.lastSuccess());
            assertSame(original, LanMeshSettings.get());
            assertEquals("Keep this group", LanMeshSettings.get().groupName);
            failWrite[0] = false;
            assertThrows(IllegalArgumentException.class, () -> LanMeshSettings.parseJoinUri("webhtv-mesh://join?v=1&g=AA&n=Family#fragment"));
            assertThrows(IllegalArgumentException.class, () -> LanMeshSettings.parseJoinUri(LanMeshSettings.buildJoinUri(original, "http://evil.example") ));
            java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
            java.io.DataOutputStream out = new java.io.DataOutputStream(bytes);
            out.writeInt(1); out.writeBoolean(true); out.writeUTF("Duplicate");
            out.writeInt(32); out.write(new byte[32]); out.writeBoolean(false); out.writeLong(0);
            out.writeInt(2); out.writeUTF("HISTORY"); out.writeUTF("HISTORY"); out.flush();
            store.write(bytes.toByteArray());
            LanMeshSettings.setStoreForTest(store);
            assertThrows(IllegalStateException.class, LanMeshSettings::get);
        } finally {
            LanMeshSettings.setStoreForTest(null);
        }
    }
    @Test
    public void joinUriPassphraseCredentialStoreAndPrivateIpGateWork() throws Exception {
        KeyGenerator gen = KeyGenerator.getInstance("AES");
        gen.init(256);
        SecretKey key = gen.generateKey();
        final byte[][] saved = new byte[1][];
        LanMeshCredentialStore store = new LanMeshCredentialStore(new LanMeshCredentialStore.Storage() {
            @Override public byte[] read() { return saved[0] == null ? null : saved[0].clone(); }
            @Override public void write(byte[] value) { saved[0] = value.clone(); }
            @Override public void clear() { saved[0] = null; }
        }, () -> key);
        LanMeshSettings.setStoreForTest(store);
        try {
            LanMeshSettings.Options created = LanMeshSettings.createGroup("客厅电视组", true, EnumSet.allOf(WebDavModule.class));
            assertTrue(created.enabled);
            assertTrue(created.hasGroup());
            assertEquals(16, created.groupId().length());
            String uri = LanMeshSettings.buildJoinUri(created, "192.168.50.10:9978");
            LanMeshSettings.JoinInvite parsed = LanMeshSettings.parseJoinUri(uri);
            assertEquals("客厅电视组", parsed.groupName);
            assertEquals("192.168.50.10:9978", parsed.hostHint);
            assertArrayEquals(created.groupSecret(), parsed.groupSecret());

            byte[] p1 = LanMeshCrypto.deriveGroupSecretFromPassphrase("Home", "strong-pass-1".toCharArray());
            byte[] p2 = LanMeshCrypto.deriveGroupSecretFromPassphrase(" home ", "strong-pass-1".toCharArray());
            assertArrayEquals(p1, p2);
            assertThrows(IllegalArgumentException.class, () -> LanMeshCrypto.deriveGroupSecretFromPassphrase("Home", "short".toCharArray()));

            // Credential store tamper check
            byte[] raw = saved[0].clone();
            assertFalse(new String(raw, StandardCharsets.ISO_8859_1).contains("客厅电视组"));
            raw[raw.length - 1] ^= 1;
        assertThrows(Exception.class, () -> LanMeshCredentialStore.open(raw, key));
            assertThrows(Exception.class, () -> LanMeshCredentialStore.open(new byte[131073], key));
        } finally {
            LanMeshSettings.setStoreForTest(null);
        }

        // Private LAN IP gate
        assertTrue(LanMeshCrypto.isPrivateLanAddress("192.168.1.25"));
        assertTrue(LanMeshCrypto.isPrivateLanAddress("10.0.0.5"));
        assertTrue(LanMeshCrypto.isPrivateLanAddress("172.16.8.1"));
        assertTrue(LanMeshCrypto.isPrivateLanAddress("169.254.1.2"));
        assertTrue(LanMeshCrypto.isPrivateLanAddress("127.0.0.1"));
        assertTrue(LanMeshCrypto.isPrivateLanAddress("fe80::1%wlan0"));
        assertTrue(LanMeshCrypto.isPrivateLanAddress("fd12:3456::1"));
        assertFalse(LanMeshCrypto.isPrivateLanAddress("8.8.8.8"));
        assertFalse(LanMeshCrypto.isPrivateLanAddress("1.1.1.1"));
        assertFalse(LanMeshCrypto.isPrivateLanAddress("172.32.0.1"));
        assertFalse(LanMeshCrypto.isPrivateLanAddress("example.com"));
        assertFalse(LanMeshCrypto.isPrivateLanAddress(""));
    }

    @Test
    public void qrRejectsAmbiguousFieldsInvalidEncodingAndOffLanEndpoints() {
        LanMeshSettings.Options source = new LanMeshSettings.Options(true, "Home + 家", LanMeshCrypto.generateGroupSecret(),
                false, EnumSet.allOf(WebDavModule.class));
        String uri = LanMeshSettings.buildJoinUri(source, "");
        LanMeshSettings.JoinInvite invite = LanMeshSettings.parseJoinUri(uri);
        assertEquals(source.groupName, invite.groupName);
        assertArrayEquals(source.groupSecret(), invite.groupSecret());
        for (String suffix : new String[]{"&n=second", "&unknown=x", "#extra", "&h=8.8.8.8:80",
                "&h=example.org:123", "&h=%5B%3A%3A%3A%5D%3A80", "&h=192.168.0.2:0", "%00", "%FF"}) {
            assertThrows(suffix, IllegalArgumentException.class, () -> LanMeshSettings.parseJoinUri(uri + suffix));
        }
        assertThrows(IllegalArgumentException.class, () -> LanMeshSettings.parseJoinUri(uri.replace("//join", "//user@join")));
        assertThrows(IllegalArgumentException.class, () -> LanMeshSettings.parseJoinUri(uri.replace("//join", "//join/path")));
        assertThrows(IllegalArgumentException.class, () -> LanMeshSettings.parseManualInviteKey("A\nB",
                LanMeshSettings.buildManualInviteKey(source)));
        String ipv6 = LanMeshSettings.buildJoinUri(source, "[fd00::abc]:9978");
        assertEquals("[fd00::abc]:9978", LanMeshSettings.parseJoinUri(ipv6).hostHint);
    }
}
