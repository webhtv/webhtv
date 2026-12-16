package com.fongmi.android.tv.lanmesh;

import com.fongmi.android.tv.webdav.WebDavModule;
import com.fongmi.android.tv.webdav.WebDavProtocolState;
import com.google.common.net.InetAddresses;

import java.io.IOException;
import java.net.InetAddress;
import java.net.Proxy;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

import static com.fongmi.android.tv.lanmesh.LanMeshWire.*;

final class LanMeshClient implements LanMeshEngine.Remote, AutoCloseable {
    private static final MediaType BINARY = MediaType.get(MIME);
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY).followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).connectTimeout(1500, TimeUnit.MILLISECONDS)
            .readTimeout(45, TimeUnit.SECONDS).callTimeout(60, TimeUnit.SECONDS).build();
    private final HttpUrl base;
    private final LanMeshSessions.ClientSession session;
    private volatile Call active;
    private volatile boolean closed;

    LanMeshClient(String host, int port, String actor, String name, byte[] secret, String expected) throws Exception {
        InetAddress address = InetAddresses.forString(host);
        if (!LanMeshCrypto.isPrivateLanAddress(address.getHostAddress())) throw new IOException("Not a local address");
        base = new HttpUrl.Builder().scheme("http").host(address.getHostAddress()).port(port).build();
        var handshake = LanMeshSessions.client(actor, name, secret, LanMeshWire::now);
        byte[] reply = exchange(request(HELLO).post(RequestBody.create(handshake.request(), BINARY)), MAX_HELLO);
        session = handshake.accept(reply);
        if (!WebDavProtocolState.isId(peerId()) || actor.equals(peerId())
                || expected != null && !expected.isEmpty() && !expected.equals(peerId())) {
            close();
            throw new IOException("Unexpected peer identity");
        }
    }

    String peerId() { return session.peerId(); }
    String peerName() { return session.peerName(); }

    @Override public LanMeshProtocol.Index index(Set<WebDavModule> selected) throws Exception {
        byte[] encoded = send(INDEX, modules(selected), null, MAX_RESPONSE);
        LanMeshProtocol.Index index = LanMeshProtocol.decode(encoded);
        if (!peerId().equals(index.actorId()) || !selected.containsAll(index.modules()))
            throw new IOException("Unexpected peer index");
        for (var row : index.entries().entrySet()) {
            if (!LanMeshScope.accepts(row.getKey(), row.getValue().module, selected))
                throw new IOException("Disallowed remote index entry");
        }
        return index;
    }

    @Override public byte[] object(String key, String versionId, long offset, int limit) throws Exception {
        if (!WebDavProtocolState.validKey(key) || !WebDavProtocolState.isId(versionId)) throw new IOException("Invalid reference");
        String range = range(offset, limit);
        byte[] request = ByteBuffer.allocate(48).putLong(offset).putInt(limit)
                .put(versionId.getBytes(StandardCharsets.US_ASCII)).array();
        byte[] result = send(OBJECT, request, range, CHUNK + MAX_CONTROL);
        if (result.length != limit) throw new IOException("Incomplete mesh object");
        return result;
    }

    void notifyPeer(int port, String digest) throws Exception {
        if (send(NOTIFY, notice(port, digest), null, MAX_CONTROL).length != 0) throw new IOException("Unexpected acknowledgement");
    }

    private Request.Builder request(String path) {
        return new Request.Builder().url(base.newBuilder().encodedPath(path).build())
                .header("Accept-Encoding", "identity").header("Cache-Control", "no-store");
    }

    private synchronized byte[] send(String path, byte[] payload, String range, int max) throws Exception {
        String context = range == null ? "POST " + path : "GET " + path + " " + range;
        var packet = session.packet(context, payload);
        Request.Builder request = request(path).header(SESSION, packet.sessionId())
                .header(SEQUENCE, Long.toString(packet.sequence()));
        if (range == null) request.post(RequestBody.create(packet.payload(), BINARY));
        else request.get().header("Range", range).header(AUTH, Base64.getUrlEncoder().withoutPadding().encodeToString(packet.payload()));
        return session.response(packet, context, exchange(request, max));
    }

    private byte[] exchange(Request.Builder request, int max) throws IOException {
        Call call = HTTP.newCall(request.build());
        active = call;
        try {
            if (closed) throw new IOException("Mesh client closed");
            try (Response response = call.execute()) {
                if (response.code() == 409) throw new IOException("Peer busy");
                if (response.code() != 200 || !MIME.equals(response.header("Content-Type"))) throw new IOException("Peer unavailable");
                return read(response.body().byteStream(), response.body().contentLength(), max);
            }
        } finally { active = null; }
    }

    @Override public void close() {
        closed = true;
        Call call = active;
        if (call != null) call.cancel();
        session.close();
    }
}
