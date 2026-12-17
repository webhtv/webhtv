package com.fongmi.android.tv.lanmesh;

import com.fongmi.android.tv.webdav.WebDavCrypto;
import com.fongmi.android.tv.webdav.WebDavJournal;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECFieldFp;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Locale;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

public final class LanMeshCrypto {
    public static final int SECRET_BYTES = 32;
    public static final int NONCE_BYTES = 16;
    public static final int GROUP_ID_BYTES = 8;
    public static final int FRAME_PLAIN_MAX = 64 * 1024;
    public static final int GCM_TAG_BYTES = 16;
    public static final int MAX_CIPHER_BYTES = 16 * 1024 * 1024;
    private static final int FRAME_OVERHEAD = 5 + GCM_TAG_BYTES;
    public static final int MAX_PLAIN_BYTES = MAX_CIPHER_BYTES - (MAX_CIPHER_BYTES / FRAME_PLAIN_MAX) * FRAME_OVERHEAD;
    public static final byte DIR_C2S = 1;
    public static final byte DIR_S2C = 2;
    private static final int PBKDF2_ITERATIONS = 600_000;
    private static final int MAX_FRAMES = 1 << 24;
    static final int MAX_CONTEXT_BYTES = 4096;
    private static final SecureRandom RANDOM = new SecureRandom();

    private static final byte[] INFO_GROUP_ID = "webhtv-lan-mesh-v1:group-id".getBytes(StandardCharsets.UTF_8);
    private static final byte[] INFO_AUTH = "webhtv-lan-mesh-v1:auth".getBytes(StandardCharsets.UTF_8);
    private static final byte[] INFO_BEACON = "webhtv-lan-mesh-v1:beacon".getBytes(StandardCharsets.UTF_8);

    private LanMeshCrypto() {}

    public static byte[] generateGroupSecret() {
        return randomBytes(SECRET_BYTES);
    }

    public static byte[] randomBytes(int length) {
        byte[] out = new byte[length];
        RANDOM.nextBytes(out);
        return out;
    }

    public static byte[] deriveGroupIdBytes(byte[] groupSecret) throws GeneralSecurityException {
        validateSecret(groupSecret);
        return hkdfSha256(groupSecret, new byte[0], INFO_GROUP_ID, GROUP_ID_BYTES);
    }

    public static String deriveGroupId(byte[] groupSecret) throws GeneralSecurityException {
        return WebDavJournal.hex(deriveGroupIdBytes(groupSecret));
    }

    public static byte[] deriveAuthKey(byte[] groupSecret) throws GeneralSecurityException {
        validateSecret(groupSecret);
        return hkdfSha256(groupSecret, new byte[0], INFO_AUTH, 32);
    }

    public static byte[] deriveBeaconKey(byte[] groupSecret) throws GeneralSecurityException {
        validateSecret(groupSecret);
        return hkdfSha256(groupSecret, new byte[0], INFO_BEACON, 32);
    }

    public static byte[] deriveGroupSecretFromPassphrase(String groupName, char[] passphrase) throws Exception {
        if (groupName == null || groupName.trim().isEmpty() || groupName.length() > 64
                || groupName.getBytes(StandardCharsets.UTF_8).length > 64) throw new IllegalArgumentException("Invalid group name");
        if (passphrase == null || passphrase.length < 8 || passphrase.length > 256) throw new IllegalArgumentException("Passphrase must be 8 to 256 characters");
        String normalized = groupName.trim().toLowerCase(Locale.ROOT);
        byte[] digest = sha256(("webhtv-lan-mesh-v1:passphrase:" + normalized).getBytes(StandardCharsets.UTF_8));
        byte[] salt = Arrays.copyOf(digest, 16);
        try { return WebDavCrypto.pbkdf2(passphrase, salt, PBKDF2_ITERATIONS); }
        finally { Arrays.fill(digest, (byte) 0); Arrays.fill(salt, (byte) 0); }
    }

    public static byte[] sha256(byte[]... parts) throws GeneralSecurityException {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        for (byte[] part : parts) if (part != null) digest.update(part);
        return digest.digest();
    }

    public static byte[] hmacSha256(byte[] key, byte[]... parts) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        for (byte[] part : parts) if (part != null) mac.update(part);
        return mac.doFinal();
    }

    public static boolean constantTimeEquals(byte[] a, byte[] b) {
        return a != null && b != null && MessageDigest.isEqual(a, b);
    }

    /** RFC 5869 HKDF-SHA256 Extract + Expand. */
    public static byte[] hkdfSha256(byte[] ikm, byte[] salt, byte[] info, int length) throws GeneralSecurityException {
        if (length < 0 || length > 255 * 32) throw new IllegalArgumentException("Invalid HKDF output length");
        byte[] actualSalt = (salt == null || salt.length == 0) ? new byte[32] : salt;
        byte[] prk = hmacSha256(actualSalt, ikm);
        byte[] okm = new byte[length];
        byte[] t = new byte[0];
        int pos = 0;
        int counter = 1;
        byte[] actualInfo = info == null ? new byte[0] : info;
        try {
            while (pos < length) {
                byte[] previous = t;
                t = hmacSha256(prk, previous, actualInfo, new byte[]{(byte) counter});
                Arrays.fill(previous, (byte) 0);
                int take = Math.min(t.length, length - pos);
                System.arraycopy(t, 0, okm, pos, take);
                pos += take;
                counter++;
            }
            return okm;
        } finally {
            Arrays.fill(prk, (byte) 0);
            Arrays.fill(t, (byte) 0);
        }
    }

    public static KeyPair generateEcKeyPair() throws GeneralSecurityException {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("EC");
        gen.initialize(new ECGenParameterSpec("secp256r1"), RANDOM);
        return gen.generateKeyPair();
    }

    public static PublicKey decodeEcPublicKey(byte[] x509Encoded) throws GeneralSecurityException {
        if (x509Encoded == null || x509Encoded.length == 0 || x509Encoded.length > 256) {
            throw new GeneralSecurityException("Invalid EC public key");
        }
        PublicKey decoded = KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(x509Encoded));
        if (!(decoded instanceof ECPublicKey)) throw new GeneralSecurityException("Invalid EC public key");
        ECPublicKey key = (ECPublicKey) decoded;
        ECParameterSpec actual = key.getParams();
        ECParameterSpec expected = p256Parameters();
        if (!Arrays.equals(x509Encoded, key.getEncoded()) || !sameCurve(actual, expected) || !onCurve(key.getW(), actual))
            throw new GeneralSecurityException("EC public key is not a valid P-256 point");
        return decoded;
    }

    private static ECParameterSpec p256Parameters() throws GeneralSecurityException {
        AlgorithmParameters parameters = AlgorithmParameters.getInstance("EC");
        parameters.init(new ECGenParameterSpec("secp256r1"));
        return parameters.getParameterSpec(ECParameterSpec.class);
    }

    private static boolean sameCurve(ECParameterSpec a, ECParameterSpec b) {
        if (a == null || b == null || !(a.getCurve().getField() instanceof ECFieldFp)
                || !(b.getCurve().getField() instanceof ECFieldFp)) return false;
        return ((ECFieldFp) a.getCurve().getField()).getP().equals(((ECFieldFp) b.getCurve().getField()).getP())
                && a.getCurve().getA().equals(b.getCurve().getA())
                && a.getCurve().getB().equals(b.getCurve().getB())
                && a.getGenerator().equals(b.getGenerator())
                && a.getOrder().equals(b.getOrder())
                && a.getCofactor() == b.getCofactor();
    }

    private static boolean onCurve(ECPoint point, ECParameterSpec params) {
        if (point == null || ECPoint.POINT_INFINITY.equals(point)
                || !(params.getCurve().getField() instanceof ECFieldFp)) return false;
        BigInteger p = ((ECFieldFp) params.getCurve().getField()).getP();
        BigInteger x = point.getAffineX();
        BigInteger y = point.getAffineY();
        if (x == null || y == null || x.signum() < 0 || y.signum() < 0 || x.compareTo(p) >= 0 || y.compareTo(p) >= 0)
            return false;
        BigInteger lhs = y.multiply(y).mod(p);
        BigInteger rhs = x.multiply(x).mod(p).multiply(x).add(params.getCurve().getA().multiply(x))
                .add(params.getCurve().getB()).mod(p);
        return lhs.equals(rhs);
    }

    public static byte[] ecdh(PrivateKey localPrivate, PublicKey remotePublic) throws GeneralSecurityException {
        KeyAgreement agreement = KeyAgreement.getInstance("ECDH");
        agreement.init(localPrivate);
        agreement.doPhase(remotePublic, true);
        return agreement.generateSecret();
    }

    public static final class SessionKeys {
        public final byte[] c2s;
        public final byte[] s2c;

        SessionKeys(byte[] c2s, byte[] s2c) {
            this.c2s = c2s;
            this.s2c = s2c;
        }

        public void clear() {
            Arrays.fill(c2s, (byte) 0);
            Arrays.fill(s2c, (byte) 0);
        }
    }

    public static SessionKeys deriveSessionKeys(byte[] ecdhShared, byte[] authKey, byte[] nonceA, byte[] nonceB, String sessionId)
            throws GeneralSecurityException {
        byte[] ikm = concat(ecdhShared, authKey);
        byte[] salt = concat(nonceA, nonceB);
        try {
            byte[] c2s = hkdfSha256(ikm, salt, ("webhtv-lan-mesh-v1:session:c2s:" + sessionId).getBytes(StandardCharsets.UTF_8), 32);
            byte[] s2c = hkdfSha256(ikm, salt, ("webhtv-lan-mesh-v1:session:s2c:" + sessionId).getBytes(StandardCharsets.UTF_8), 32);
            return new SessionKeys(c2s, s2c);
        } finally {
            Arrays.fill(ikm, (byte) 0);
        }
    }

    public static byte[] sealBytes(byte[] key, byte dir, long seq, String aadContext, byte[] plain) throws GeneralSecurityException, IOException {
        if (plain == null || plain.length > MAX_PLAIN_BYTES) throw new IllegalArgumentException("Plaintext exceeds LAN mesh limit");
        ByteArrayOutputStream out = new ByteArrayOutputStream(plain.length + FRAME_OVERHEAD * Math.max(1, (plain.length + FRAME_PLAIN_MAX - 1) / FRAME_PLAIN_MAX));
        sealStream(key, dir, seq, aadContext, new ByteArrayInputStream(plain), out, Math.max(plain.length, 1));
        return out.toByteArray();
    }

    public static byte[] openBytes(byte[] key, byte dir, long seq, String aadContext, byte[] cipher, int maxPlain) throws GeneralSecurityException, IOException {
        if (cipher == null || cipher.length < 5 + GCM_TAG_BYTES || cipher.length > MAX_CIPHER_BYTES)
            throw new GeneralSecurityException("Invalid encrypted payload length");
        if (maxPlain < 0 || maxPlain > MAX_PLAIN_BYTES) throw new IllegalArgumentException("Invalid plaintext limit");
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(maxPlain, cipher.length));
        openStream(key, dir, seq, aadContext, new ByteArrayInputStream(cipher), out, maxPlain);
        return out.toByteArray();
    }

    public static long sealStream(byte[] key, byte dir, long seq, String aadContext, InputStream plainIn, OutputStream cipherOut, long maxPlain)
            throws GeneralSecurityException, IOException {
        if (key == null || key.length != 32) throw new IllegalArgumentException("Invalid AES-256 key");
        if (seq < 0) throw new IllegalArgumentException("Negative sequence");
        if (maxPlain < 0) throw new IllegalArgumentException("Negative plaintext limit");
        byte[] aadPrefix = contextBytes(aadContext);
        SecretKeySpec keySpec = new SecretKeySpec(key, "AES");
        DataOutputStream out = new DataOutputStream(cipherOut);
        byte[] buffer = new byte[FRAME_PLAIN_MAX];
        byte[] next = new byte[FRAME_PLAIN_MAX];
        int curLen = readFullyUpTo(plainIn, buffer);
        long total = 0;
        int frameIndex = 0;
        while (true) {
            if (frameIndex >= MAX_FRAMES) throw new IOException("Encrypted stream frame limit exceeded");
            int nextLen = curLen == 0 ? 0 : readFullyUpTo(plainIn, next);
            boolean isFinal = (nextLen == 0);
            if (curLen > maxPlain - total) throw new IOException("Plaintext exceeds stream limit");
            total += curLen;
            byte flags = isFinal ? (byte) 1 : (byte) 0;
            byte[] iv = frameIv(dir, seq, frameIndex);
            byte[] aad = frameAad(aadPrefix, seq, frameIndex, flags);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, keySpec, new GCMParameterSpec(128, iv));
            cipher.updateAAD(aad);
            byte[] encrypted = cipher.doFinal(buffer, 0, curLen);
            out.writeInt(curLen);
            out.writeByte(flags);
            out.write(encrypted);
            frameIndex++;
            if (isFinal) break;
            byte[] swap = buffer;
            buffer = next;
            next = swap;
            curLen = nextLen;
        }
        out.flush();
        return total;
    }

    public static long openStream(byte[] key, byte dir, long seq, String aadContext, InputStream cipherIn, OutputStream plainOut, long maxPlain)
            throws GeneralSecurityException, IOException {
        if (key == null || key.length != 32) throw new IllegalArgumentException("Invalid AES-256 key");
        if (seq < 0) throw new IllegalArgumentException("Negative sequence");
        if (maxPlain < 0) throw new IllegalArgumentException("Negative plaintext limit");
        byte[] aadPrefix = contextBytes(aadContext);
        SecretKeySpec keySpec = new SecretKeySpec(key, "AES");
        DataInputStream in = new DataInputStream(cipherIn);
        long total = 0;
        int frameIndex = 0;
        while (true) {
            if (frameIndex >= MAX_FRAMES) throw new IOException("Encrypted stream frame limit exceeded");
            int plainLen = in.readInt();
            byte flags = in.readByte();
            if (plainLen < 0 || plainLen > FRAME_PLAIN_MAX || (flags != 0 && flags != 1)) {
                throw new GeneralSecurityException("Malformed encrypted frame header");
            }
            if (plainLen > maxPlain - total) throw new IOException("Decrypted payload exceeds limit");
            total += plainLen;
            if (flags == 0 && plainLen != FRAME_PLAIN_MAX || frameIndex != 0 && plainLen == 0)
                throw new GeneralSecurityException("Invalid encrypted frame length");
            byte[] cipherFrame = new byte[plainLen + GCM_TAG_BYTES];
            in.readFully(cipherFrame);
            byte[] iv = frameIv(dir, seq, frameIndex);
            byte[] aad = frameAad(aadPrefix, seq, frameIndex, flags);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, keySpec, new GCMParameterSpec(128, iv));
            cipher.updateAAD(aad);
            byte[] plain = cipher.doFinal(cipherFrame);
            if (plain.length != plainLen) throw new GeneralSecurityException("Decrypted frame length mismatch");
            try {
                if (flags == 1 && in.read() != -1) throw new GeneralSecurityException("Trailing bytes after final encrypted frame");
                if (plainLen > 0) plainOut.write(plain);
            } finally {
                Arrays.fill(plain, (byte) 0);
            }
            frameIndex++;
            if (flags == 1) break;
        }
        plainOut.flush();
        return total;
    }

    /** Evaluates whether a peer IP belongs to RFC 1918, link-local, IPv6 ULA, or loopback. */
    public static boolean isPrivateLanAddress(String remoteIp) {
        if (remoteIp == null || remoteIp.trim().isEmpty()) return false;
        String host = remoteIp.trim();
        if (host.length() > 128) return false;
        if (host.startsWith("[") && host.endsWith("]")) {
            if (host.indexOf(':') < 0) return false;
            host = host.substring(1, host.length() - 1);
        }
        int zone = host.indexOf('%');
        if (zone >= 0) {
            if (host.indexOf(':') < 0 || !host.substring(zone + 1).matches("[A-Za-z0-9_.-]{1,32}")) return false;
            host = host.substring(0, zone);
        }
        if (host.isEmpty()) return false;
        // Avoid DNS lookups: only accept literal IP strings.
        if (!isIpLiteral(host)) return false;
        try {
            InetAddress addr = InetAddress.getByName(host);
            if (addr.isLoopbackAddress() || addr.isLinkLocalAddress()) return true;
            byte[] raw = addr.getAddress();
            if (addr instanceof Inet4Address && raw.length == 4) {
                int b0 = raw[0] & 0xFF;
                int b1 = raw[1] & 0xFF;
                return b0 == 10 || (b0 == 172 && b1 >= 16 && b1 <= 31) || (b0 == 192 && b1 == 168) || (b0 == 169 && b1 == 254) || b0 == 127;
            }
            if (addr instanceof Inet6Address && raw.length == 16) {
                int b0 = raw[0] & 0xFF;
                // ULA fc00::/7
                if ((b0 & 0xFE) == 0xFC) return true;
            }
            return false;
        } catch (Exception ignored) {
            return false;
        }
    }

    private static boolean isIpLiteral(String host) {
        if (host.indexOf(':') >= 0) {
            for (int i = 0; i < host.length(); i++) {
                char c = host.charAt(i);
                boolean ok = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F') || c == ':' || c == '.';
                if (!ok) return false;
            }
            return true;
        }
        String[] parts = host.split("\\.", -1);
        if (parts.length != 4) return false;
        for (String p : parts) {
            if (p.isEmpty() || p.length() > 3 || p.length() > 1 && p.charAt(0) == '0') return false;
            for (int i = 0; i < p.length(); i++) if (p.charAt(i) < '0' || p.charAt(i) > '9') return false;
            int v = Integer.parseInt(p);
            if (v < 0 || v > 255) return false;
        }
        return true;
    }

    private static byte[] frameIv(byte dir, long seq, int frameIndex) {
        byte[] iv = new byte[12];
        iv[0] = dir;
        iv[1] = (byte) (seq >>> 56);
        iv[2] = (byte) (seq >>> 48);
        iv[3] = (byte) (seq >>> 40);
        iv[4] = (byte) (seq >>> 32);
        iv[5] = (byte) (seq >>> 24);
        iv[6] = (byte) (seq >>> 16);
        iv[7] = (byte) (seq >>> 8);
        iv[8] = (byte) seq;
        iv[9] = (byte) (frameIndex >>> 16);
        iv[10] = (byte) (frameIndex >>> 8);
        iv[11] = (byte) frameIndex;
        return iv;
    }

    private static byte[] frameAad(byte[] prefix, long seq, int frameIndex, byte flags) {
        ByteBuffer buf = ByteBuffer.allocate(prefix.length + 1 + 8 + 4 + 1);
        buf.put(prefix);
        buf.put((byte) 0);
        buf.putLong(seq);
        buf.putInt(frameIndex);
        buf.put(flags);
        return buf.array();
    }

    private static int readFullyUpTo(InputStream in, byte[] buf) throws IOException {
        int total = 0;
        while (total < buf.length) {
            int n = in.read(buf, total, buf.length - total);
            if (n < 0) break;
            if (n == 0) {
                int single = in.read();
                if (single < 0) break;
                buf[total++] = (byte) single;
                continue;
            }
            total += n;
        }
        return total;
    }

    private static byte[] contextBytes(String context) {
        String value = context == null ? "" : context;
        if (value.length() > MAX_CONTEXT_BYTES) throw new IllegalArgumentException("Encrypted context too long");
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_CONTEXT_BYTES) throw new IllegalArgumentException("Encrypted context too long");
        return bytes;
    }

    public static byte[] concat(byte[] a, byte[] b) {
        byte[] out = new byte[a.length + b.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    private static void validateSecret(byte[] secret) {
        if (secret == null || secret.length != SECRET_BYTES) throw new IllegalArgumentException("Invalid group secret");
    }
}
