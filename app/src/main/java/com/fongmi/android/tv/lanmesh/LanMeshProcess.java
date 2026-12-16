package com.fongmi.android.tv.lanmesh;

import com.fongmi.android.tv.server.impl.Process;
import com.fongmi.android.tv.webdav.WebDavModule;
import com.fongmi.android.tv.webdav.WebDavProtocolState;
import fi.iki.elonen.NanoHTTPD;
import fi.iki.elonen.NanoHTTPD.IHTTPSession;
import fi.iki.elonen.NanoHTTPD.Response;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.Semaphore;

import static com.fongmi.android.tv.lanmesh.LanMeshWire.*;

public final class LanMeshProcess implements Process, AutoCloseable {
    public interface Endpoint {
        boolean allowed();
        Set<WebDavModule> modules();
        LanMeshProtocol.Index index(Set<WebDavModule> modules) throws Exception;
        byte[] object(String key, String version, long offset, int limit) throws Exception;
        void notified(String host, int port, String actor, String name, String digest);
    }

    private record Grant(String key, WebDavModule module, long size) {}
    private final Map<String, Map<String, Grant>> grants = new LinkedHashMap<>();
    private final LanMeshSessions.Server sessions;
    private final String actor;
    private final Endpoint endpoint;
    private final Semaphore inflight = new Semaphore(3);
    private volatile boolean closed;

    public LanMeshProcess(String actor, String name, byte[] secret, Endpoint endpoint) throws Exception {
        this.endpoint = Objects.requireNonNull(endpoint);
        this.actor = actor;
        sessions = new LanMeshSessions.Server(actor, name, secret, LanMeshWire::now);
    }

    @Override public boolean isRequest(IHTTPSession session, String path) {
        return HELLO.equals(path) || INDEX.equals(path) || OBJECT.equals(path) || NOTIFY.equals(path);
    }

    @Override public Response doResponse(IHTTPSession request, String path, Map<String, String> ignored) {
        if (closed || !inflight.tryAcquire()) return rejected();
        try {
            String host = request.getRemoteIpAddress();
            Map<String, String> headers = request.getHeaders();
            if (!endpoint.allowed() || !LanMeshCrypto.isPrivateLanAddress(host) || !isRequest(request, path)
                    || request.getQueryParameterString() != null || headers.containsKey("transfer-encoding")) return rejected();
            String context;
            byte[] body;
            if (OBJECT.equals(path)) {
                if (request.getMethod() != NanoHTTPD.Method.GET || !"0".equals(headers.getOrDefault("content-length", "0"))) return rejected();
                String range = headers.get("range"), auth = headers.get(AUTH);
                if (range == null || range.length() > 32 || auth == null || auth.length() > MAX_CONTROL) return rejected();
                context = "GET " + OBJECT + " " + range;
                body = Base64.getUrlDecoder().decode(auth);
            } else {
                if (request.getMethod() != NanoHTTPD.Method.POST || !MIME.equals(headers.get("content-type"))) return rejected();
                int length = Integer.parseInt(headers.get("content-length"));
                body = read(request.getInputStream(), length, HELLO.equals(path) ? MAX_HELLO : MAX_CONTROL);
                if (HELLO.equals(path)) return binary(sessions.hello(host, body));
                context = "POST " + path;
            }
            String id = headers.get(SESSION);
            if (id == null || id.length() > 128) return rejected();
            LanMeshSessions.Packet packet = new LanMeshSessions.Packet(id, Long.parseLong(headers.get(SEQUENCE)), body);
            LanMeshSessions.Frame frame = sessions.open(host, packet, context);
            if (closed || !endpoint.allowed() || actor.equals(frame.peerId()) || !WebDavProtocolState.isId(frame.peerId())) return rejected();
            byte[] payload = frame.plaintext();
            byte[] result;
            try {
                result = switch (path) {
                    case INDEX -> index(id, payload);
                    case OBJECT -> object(id, headers.get("range"), payload);
                    case NOTIFY -> notifyPeer(host, frame, payload);
                    default -> throw new IOException("Unsupported route");
                };
            } catch (IOException busy) {
                if ("Another sync run is active".equals(busy.getMessage()))
                    return NanoHTTPD.newFixedLengthResponse(Response.Status.CONFLICT, MIME, "");
                throw busy;
            }
            if (closed || !endpoint.allowed()) return rejected();
            return binary(sessions.respond(frame, result));
        } catch (Exception refused) {
            return rejected();
        } finally { inflight.release(); }
    }

    private byte[] index(String id, byte[] payload) throws Exception {
        Set<WebDavModule> selected = modules(payload);
        selected.retainAll(endpoint.modules());
        if (selected.isEmpty()) throw new IOException("Empty selection");
        LanMeshProtocol.Index index = endpoint.index(selected);
        if (!actor.equals(index.actorId()) || !selected.containsAll(index.modules())
                || !endpoint.modules().containsAll(index.modules())) throw new IOException("Scope changed");
        byte[] encoded = LanMeshProtocol.encode(index);
        Map<String, Grant> next = new HashMap<>();
        for (var row : index.entries().entrySet()) {
            var entry = row.getValue();
            if (!LanMeshScope.accepts(row.getKey(), entry.module, selected)) throw new IOException("Disallowed index key");
            for (var v : entry.versions) if (!v.deleted() && v.inline == null) {
                next.put(v.id, new Grant(row.getKey(), entry.module, v.size));
            }
        }
        synchronized (grants) {
            if (closed) throw new IOException("Closed");
            grants.put(id, next);
            while (grants.size() > 4) grants.remove(grants.keySet().iterator().next());
        }
        return encoded;
    }

    private byte[] object(String id, String range, byte[] payload) throws Exception {
        if (payload.length != 48) throw new IOException("Invalid object request");
        ByteBuffer in = ByteBuffer.wrap(payload);
        long offset = in.getLong();
        int length = in.getInt();
        if (!range(offset, length).equals(range)) throw new IOException("Invalid range");
        String version = new String(payload, 12, 36, StandardCharsets.US_ASCII);
        Grant grant;
        synchronized (grants) { grant = grants.getOrDefault(id, Collections.emptyMap()).get(version); }
        if (grant == null || grant.size < offset + length
                || !LanMeshScope.accepts(grant.key, grant.module, endpoint.modules())) throw new IOException("Object unavailable");
        byte[] data = endpoint.object(grant.key, version, offset, length);
        if (data.length != length || !LanMeshScope.accepts(grant.key, grant.module, endpoint.modules()))
            throw new IOException("Object changed");
        return data;
    }

    private byte[] notifyPeer(String host, LanMeshSessions.Frame frame, byte[] payload) throws IOException {
        if (payload.length != 66) throw new IOException("Invalid notice");
        int port = ByteBuffer.wrap(payload).getShort() & 65535;
        String digest = new String(payload, 2, 64, StandardCharsets.US_ASCII);
        notice(port, digest);
        endpoint.notified(host, port, frame.peerId(), frame.peerName(), digest);
        return new byte[0];
    }

    private static Response rejected() {
        return NanoHTTPD.newFixedLengthResponse(Response.Status.NOT_FOUND, MIME, "");
    }

    private static Response binary(byte[] data) {
        return NanoHTTPD.newFixedLengthResponse(Response.Status.OK, MIME, new ByteArrayInputStream(data), data.length);
    }

    @Override public void close() {
        closed = true;
        sessions.close();
        synchronized (grants) { grants.clear(); }
    }
}
