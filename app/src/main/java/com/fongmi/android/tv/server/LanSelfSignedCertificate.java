package com.fongmi.android.tv.server;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * 软件自签 X.509 证书（DER 手工编码）。
 *
 * <p>只在设备没有 AndroidKeyStore 证书能力（精简固件常见）时，给局域网 TLS 接收口兜底。
 * 这张证书只用于 pinning：客户端按指纹核对接收端，不参与任何 CA 信任链，
 * 因此不写扩展字段、不做主机名校验，只保证结构合法、可被 CertificateFactory 解析、可用于 TLS 服务端。
 */
final class LanSelfSignedCertificate {
    private static final String COMMON_NAME = "CN=WebHTV LAN receiver";
    private static final long VALIDITY_MS = 20L * 365 * 24 * 3600 * 1000;
    private static final SecureRandom RANDOM = new SecureRandom();

    private LanSelfSignedCertificate() {
    }

    static X509Certificate create(KeyPair pair) throws GeneralSecurityException, IOException {
        return create(pair, COMMON_NAME, System.currentTimeMillis());
    }

    static X509Certificate create(KeyPair pair, String subject, long notBefore) throws GeneralSecurityException, IOException {
        if (pair == null || pair.getPrivate() == null || pair.getPublic() == null) {
            throw new GeneralSecurityException("certificate key pair required");
        }
        byte[] algorithm = sequence(oid(SHA256_WITH_RSA), NULL);
        byte[] issuer = name(subject);
        byte[] tbs = sequence(
                explicit(0, integer(BigInteger.valueOf(2))),
                integer(new BigInteger(128, RANDOM)),
                algorithm,
                issuer,
                sequence(utcTime(notBefore), utcTime(notBefore + VALIDITY_MS)),
                issuer,
                pair.getPublic().getEncoded());
        byte[] signature = sign(pair, tbs);
        byte[] encoded = sequence(tbs, algorithm, bitString(signature));
        try {
            return (X509Certificate) CertificateFactory.getInstance("X.509")
                    .generateCertificate(new ByteArrayInputStream(encoded));
        } catch (CertificateException e) {
            throw new IOException("self signed certificate is not parseable", e);
        }
    }

    private static byte[] sign(KeyPair pair, byte[] tbs) throws GeneralSecurityException {
        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(pair.getPrivate());
        signer.update(tbs);
        return signer.sign();
    }

    private static final byte[] SHA256_WITH_RSA = {0x2a, (byte) 0x86, 0x48, (byte) 0x86, (byte) 0xf7, 0x0d, 0x01, 0x01, 0x0b};
    private static final byte[] OID_CN = {0x55, 0x04, 0x03};
    private static final byte[] NULL = new byte[]{0x05, 0x00};

    /** Name ::= SEQUENCE { SET { SEQUENCE { OID(2.5.4.3), UTF8String } } } */
    private static byte[] name(String subject) {
        String value = subject == null ? "" : subject;
        int index = value.indexOf('=');
        String text = index >= 0 ? value.substring(index + 1) : value;
        return sequence(set(sequence(oid(OID_CN), utf8(text))));
    }

    private static byte[] oid(byte[] value) {
        return tagged(0x06, value);
    }

    private static byte[] utf8(String value) {
        return tagged(0x0c, value.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] integer(BigInteger value) {
        return tagged(0x02, value.toByteArray());
    }

    private static byte[] bitString(byte[] value) {
        byte[] body = new byte[value.length + 1];
        body[0] = 0;
        System.arraycopy(value, 0, body, 1, value.length);
        return tagged(0x03, body);
    }

    private static byte[] utcTime(long millis) {
        SimpleDateFormat format = new SimpleDateFormat("yyMMddHHmmss", Locale.US);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        return tagged(0x17, (format.format(new Date(millis)) + "Z").getBytes(StandardCharsets.US_ASCII));
    }

    private static byte[] sequence(byte[]... parts) {
        return tagged(0x30, concat(parts));
    }

    private static byte[] set(byte[]... parts) {
        return tagged(0x31, concat(parts));
    }

    private static byte[] explicit(int tag, byte[] content) {
        return tagged(0xa0 | tag, content);
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            if (part == null) continue;
            out.write(part, 0, part.length);
        }
        return out.toByteArray();
    }

    private static byte[] tagged(int tag, byte[] content) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(tag);
        int length = content.length;
        if (length < 0x80) {
            out.write(length);
        } else {
            int bytes = 0;
            int value = length;
            while (value > 0) {
                bytes++;
                value >>= 8;
            }
            out.write(0x80 | bytes);
            for (int i = bytes - 1; i >= 0; i--) out.write((length >> (8 * i)) & 0xff);
        }
        out.write(content, 0, content.length);
        return out.toByteArray();
    }
}
