package com.fongmi.android.tv.webdav;

import java.io.*;

final class WebDavPayloadCodec {
    private static final byte[] PLAIN = {'D','T','P',1};
    private WebDavPayloadCodec() {}

    static void seal(String context, InputStream input, OutputStream output, long limit, WebDavCrypto.Check check) throws IOException {
        copy(input, output, limit, check);
    }

    static void open(String context, InputStream input, OutputStream output, long limit, WebDavCrypto.Check check) throws IOException {
        copy(input, output, limit, check);
    }

    static byte[] plainManifest(byte[] bytes, int limit) throws IOException {
        if (bytes.length > limit - PLAIN.length) throw new IOException("Sync payload exceeds size limit");
        ByteArrayOutputStream out = new ByteArrayOutputStream(PLAIN.length + bytes.length);
        out.write(PLAIN); out.write(bytes); return out.toByteArray();
    }

    static byte[] openPlainManifest(byte[] bytes, int limit) throws IOException {
        if (bytes.length < PLAIN.length || bytes.length > limit || bytes[0] != PLAIN[0] || bytes[1] != PLAIN[1] || bytes[2] != PLAIN[2] || bytes[3] != PLAIN[3]) throw new IOException("Invalid plain sync payload framing");
        return java.util.Arrays.copyOfRange(bytes, PLAIN.length, bytes.length);
    }

    private static void copy(InputStream in, OutputStream out, long limit, WebDavCrypto.Check check) throws IOException {
        byte[] buffer = new byte[64 * 1024]; long total = 0;
        try { for (;;) { check.run(); int n = in.read(buffer); if (n < 0) return; if (n == 0) throw new IOException("Empty stream read"); total += n; if (total > limit) throw new IOException("Sync payload exceeds size limit"); out.write(buffer, 0, n); } }
        finally { java.util.Arrays.fill(buffer, (byte) 0); }
    }
}
