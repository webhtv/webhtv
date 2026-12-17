package com.fongmi.android.tv.lanmesh;

import com.fongmi.android.tv.webdav.WebDavModule;
import com.fongmi.android.tv.webdav.WebDavProtocolState;

import java.io.*;
import java.nio.ByteBuffer;
import java.util.EnumSet;
import java.util.Set;
import java.util.concurrent.TimeUnit;

final class LanMeshWire {
    static final String ROOT = "/p2p/v1/";
    static final String HELLO = ROOT + "hello", INDEX = ROOT + "index", OBJECT = ROOT + "object", NOTIFY = ROOT + "notify";
    static final String SESSION = "x-mesh-session", SEQUENCE = "x-mesh-seq", AUTH = "x-mesh-request";
    static final String MIME = "application/octet-stream";
    static final int MAX_HELLO = 8192, MAX_CONTROL = 1024, CHUNK = 1024 * 1024, INDEX_LIMIT = 16 * CHUNK;
    static final int MAX_RESPONSE = 16 * CHUNK;

    private LanMeshWire() {}

    static long now() { return TimeUnit.NANOSECONDS.toMillis(System.nanoTime()); }

    static byte[] modules(Set<WebDavModule> selected) throws IOException {
        if (selected.isEmpty()) throw new IOException("No mesh modules");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeByte(selected.size());
        for (WebDavModule module : WebDavModule.values()) if (selected.contains(module)) out.writeUTF(module.id());
        return bytes.toByteArray();
    }

    static Set<WebDavModule> modules(byte[] body) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(body));
        int count = in.readUnsignedByte();
        if (count == 0 || count > WebDavModule.values().length) throw new IOException("Invalid module count");
        EnumSet<WebDavModule> selected = EnumSet.noneOf(WebDavModule.class);
        for (int i = 0; i < count; i++) if (!selected.add(WebDavProtocolState.readModule(in)))
            throw new IOException("Duplicate module");
        if (in.read() != -1) throw new IOException("Unexpected module data");
        return selected;
    }

    static byte[] notice(int port, String digest) throws IOException {
        if (port < 1 || port > 65535 || !digest.matches("[0-9a-f]{64}")) throw new IOException("Invalid notice");
        return ByteBuffer.allocate(66).putShort((short) port)
                .put(digest.getBytes(java.nio.charset.StandardCharsets.US_ASCII)).array();
    }

    static String range(long offset, int length) throws IOException {
        if (offset < 0 || length < 1 || length > CHUNK || offset > WebDavProtocolState.MAX_FILE - length)
            throw new IOException("Invalid object range");
        return "bytes=" + offset + "-" + (offset + length - 1);
    }

    static byte[] read(InputStream in, long length, int max) throws IOException {
        if (length <= 0 || length > max) throw new IOException("Invalid mesh length");
        byte[] data = new byte[(int) length];
        new DataInputStream(in).readFully(data);
        return data;
    }
}
