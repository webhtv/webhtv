package com.fongmi.android.tv.lanmesh;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.PublicKey;
import java.util.Arrays;
import java.util.Base64;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.LongSupplier;

/** Transport-independent authenticated P-256 sessions for LAN mesh traffic. */
public final class LanMeshSessions {
    private static final int VERSION = 1;
    private static final byte TYPE_HELLO = 1;
    private static final byte TYPE_REPLY = 2;
    private static final byte[] MAGIC = {'L', 'M', 'S', 1};
    private static final int MAC_BYTES = 32;
    private static final int SESSION_ID_BYTES = 16;
    private static final int NONCE_BYTES = LanMeshCrypto.NONCE_BYTES;
    private static final int MAX_ID_BYTES = 128;
    private static final int MAX_NAME_BYTES = 128;
    private static final int MAX_PUBLIC_KEY_BYTES = 256;
    private static final int MAX_CONTEXT_BYTES = LanMeshCrypto.MAX_CONTEXT_BYTES - 23;
    private static final int MAX_HANDSHAKE_BYTES = 4096;
    private static final int MAX_ACTIVE_SESSIONS = 64;
    private static final int MAX_PENDING_FRAMES = 64;
    private static final long TTL_MS = 15L * 60L * 1000L;
    private static final int MAX_PLAIN_BYTES = LanMeshCrypto.MAX_PLAIN_BYTES;
    private static final int MAX_CIPHER_BYTES = LanMeshCrypto.MAX_CIPHER_BYTES;

    private LanMeshSessions() {}

    public static ClientHandshake client(String actorId, String name, byte[] secret, LongSupplier clock)
            throws GeneralSecurityException {
        return new ClientHandshake(actorId, name, secret, clock);
    }

    public record Packet(String sessionId, long sequence, byte[] payload) {
        public Packet {
            if (sessionId == null || sessionId.length() != 22 || sequence <= 0 || payload == null
                    || payload.length > MAX_CIPHER_BYTES) throw new IllegalArgumentException("Invalid LAN mesh packet");
            if (!sessionId.equals(sessionIdText(Base64.getUrlDecoder().decode(sessionId))))
                throw new IllegalArgumentException("Invalid LAN mesh session id");
            payload = payload.clone();
        }
        @Override public byte[] payload() { return payload.clone(); }
    }

    public static final class ClientHandshake implements AutoCloseable {
        private final String actorId;
        private final long started;
        private final LongSupplier clock;
        private final byte[] authKey;
        private final byte[] sessionId;
        private final byte[] nonceA;
        private KeyPair keyPair;
        private final byte[] helloBody;
        private final byte[] signedHello;
        private boolean closed;

        private ClientHandshake(String actorId, String name, byte[] secret, LongSupplier clock)
                throws GeneralSecurityException {
            requireIdentity(actorId, MAX_ID_BYTES, "actor id");
            requireIdentity(name, MAX_NAME_BYTES, "device name");
            requireSecret(secret);
            if (clock == null) throw new IllegalArgumentException("Missing session clock");
            this.clock = clock;
            this.actorId = actorId;
            this.started = clock.getAsLong();
            this.authKey = LanMeshCrypto.deriveAuthKey(secret);
            this.sessionId = LanMeshCrypto.randomBytes(SESSION_ID_BYTES);
            this.nonceA = LanMeshCrypto.randomBytes(NONCE_BYTES);
            this.keyPair = LanMeshCrypto.generateEcKeyPair();
            this.helloBody = encodeHello(sessionId, actorId, name, keyPair.getPublic().getEncoded(), nonceA);
            this.signedHello = withKeyMac(helloBody, authKey);
        }

        public synchronized byte[] request() {
            if (closed) throw new IllegalStateException("Handshake closed");
            return signedHello.clone();
        }

        public synchronized ClientSession accept(byte[] signedReply) throws GeneralSecurityException {
            if (closed || expired(started, clock.getAsLong())) {
                close();
                throw invalidHandshake(null);
            }
            Reply reply;
            try { reply = parseReply(signedReply); }
            catch (Exception failure) { throw invalidHandshake(failure); }
            if (!Arrays.equals(sessionId, reply.sessionId) || actorId.equals(reply.actorId)) throw invalidHandshake(null);
            byte[] expected = LanMeshCrypto.hmacSha256(authKey, helloBody, reply.body);
            if (!LanMeshCrypto.constantTimeEquals(expected, reply.mac)) {
                Arrays.fill(expected, (byte) 0);
                throw invalidHandshake(null);
            }
            byte[] shared = null;
            try {
                PublicKey remote = LanMeshCrypto.decodeEcPublicKey(reply.publicKey);
                shared = LanMeshCrypto.ecdh(keyPair.getPrivate(), remote);
                Keys keys = deriveKeys(shared, authKey, nonceA, reply.nonceB, helloBody, reply.body);
                ClientSession session = new ClientSession(sessionId, reply.actorId, reply.name, keys, clock, started);
                close();
                return session;
            } finally {
                if (shared != null) Arrays.fill(shared, (byte) 0);
                Arrays.fill(expected, (byte) 0);
            }
        }

        @Override public synchronized void close() {
            closed = true;
            keyPair = null;
            Arrays.fill(authKey, (byte) 0);
            Arrays.fill(nonceA, (byte) 0);
        }
    }

    public static final class ClientSession implements AutoCloseable {
        private final String sessionId;
        private final String peerId;
        private final String peerName;
        private final LongSupplier clock;
        private final Keys keys;
        private final long started;
        private final Map<Long, RequestState> pending = new LinkedHashMap<>();
        private long nextSequence = 1;
        private long nextResponse = 1;
        private boolean closed;

        private ClientSession(byte[] sessionId, String peerId, String peerName, Keys keys, LongSupplier clock, long started) {
            this.sessionId = sessionIdText(sessionId);
            this.peerId = peerId;
            this.peerName = peerName;
            this.keys = keys;
            this.clock = clock;
            this.started = started;
        }
        public synchronized String sessionId() { return sessionId; }
        public synchronized String peerId() { return peerId; }
        public synchronized String peerName() { return peerName; }

        public synchronized Packet packet(String context, byte[] plaintext)
                throws GeneralSecurityException, IOException {
            ensureOpen();
            validateContext(context);
            if (plaintext == null || plaintext.length > MAX_PLAIN_BYTES)
                throw new IllegalArgumentException("Plaintext exceeds LAN mesh limit");
            if (pending.size() >= MAX_ACTIVE_SESSIONS) throw new GeneralSecurityException("Too many pending packets");
            if (nextSequence == Long.MAX_VALUE) throw new GeneralSecurityException("LAN mesh sequence exhausted");
            long sequence = nextSequence++;
            byte[] cipher = LanMeshCrypto.sealBytes(keys.c2s, LanMeshCrypto.DIR_C2S, sequence, sessionId + " " + context, plaintext);
            pending.put(sequence, new RequestState(context, LanMeshCrypto.sha256(cipher)));
            return new Packet(sessionId, sequence, cipher);
        }

        public synchronized byte[] response(Packet request, String context, byte[] cipher)
                throws GeneralSecurityException, IOException {
            ensureOpen();
            validateContext(context);
            if (request == null || !sessionId.equals(request.sessionId()) || request.sequence() != nextResponse)
                throw new GeneralSecurityException("Out-of-order LAN mesh response");
            RequestState expected = pending.get(request.sequence());
            if (expected == null || !expected.context.equals(context))
                throw new GeneralSecurityException("Unknown LAN mesh request");
            byte[] digest = LanMeshCrypto.sha256(request.payload);
            if (!LanMeshCrypto.constantTimeEquals(expected.cipherDigest, digest)) {
                Arrays.fill(digest, (byte) 0);
                throw new GeneralSecurityException("Altered LAN mesh request");
            }
            Arrays.fill(digest, (byte) 0);
            byte[] opened = LanMeshCrypto.openBytes(keys.s2c, LanMeshCrypto.DIR_S2C, request.sequence(), sessionId + " " + context,
                    cipher, MAX_PLAIN_BYTES);
            pending.remove(request.sequence());
            nextResponse++;
            return opened;
        }

        public synchronized void close() {
            if (closed) return;
            closed = true;
            pending.clear();
            keys.clear();
        }

        private void ensureOpen() throws GeneralSecurityException {
            if (closed || expired(started, clock.getAsLong())) {
                close();
                throw new GeneralSecurityException("LAN mesh session expired");
            }
        }
    }

    public static final class Server implements AutoCloseable {
        private final String actorId;
        private final String name;
        private final LongSupplier clock;
        private final byte[] authKey;
        private final Map<String, ServerSession> sessions = new LinkedHashMap<>();
        private long pendingBytes;
        private int pendingFrames;
        private boolean closed;

        public Server(String actorId, String name, byte[] secret, LongSupplier clock)
                throws GeneralSecurityException {
            requireIdentity(actorId, MAX_ID_BYTES, "actor id");
            requireIdentity(name, MAX_NAME_BYTES, "device name");
            requireSecret(secret);
            if (clock == null) throw new IllegalArgumentException("Missing session clock");
            this.actorId = actorId;
            this.name = name;
            this.clock = clock;
            this.authKey = LanMeshCrypto.deriveAuthKey(secret);
        }

        public synchronized byte[] hello(String sourceIp, byte[] signedHello) throws GeneralSecurityException {
            ensureOpen();
            requireSource(sourceIp);
            pruneExpired();
            Hello hello;
            try { hello = parseHello(signedHello); }
            catch (Exception failure) { throw invalidHandshake(failure); }
            byte[] expected = LanMeshCrypto.hmacSha256(authKey, hello.body);
            if (!LanMeshCrypto.constantTimeEquals(expected, hello.mac)) {
                Arrays.fill(expected, (byte) 0);
                throw invalidHandshake(null);
            }
            Arrays.fill(expected, (byte) 0);
            String sessionId = sessionIdText(hello.sessionId);
            if (actorId.equals(hello.actorId)) throw invalidHandshake(null);
            if (sessions.containsKey(sessionId) || sessions.size() >= MAX_ACTIVE_SESSIONS)
                throw new GeneralSecurityException("LAN mesh session replay or capacity limit");
            for (ServerSession active : sessions.values()) {
                if (Arrays.equals(active.nonceA, hello.nonceA))
                    throw new GeneralSecurityException("LAN mesh nonce replay");
            }
            PublicKey remote = LanMeshCrypto.decodeEcPublicKey(hello.publicKey);
            KeyPair local = LanMeshCrypto.generateEcKeyPair();
            byte[] nonceB = LanMeshCrypto.randomBytes(NONCE_BYTES);
            byte[] replyBody = encodeReply(hello.sessionId, actorId, name, local.getPublic().getEncoded(), nonceB);
            byte[] replyMac = LanMeshCrypto.hmacSha256(authKey, hello.body, replyBody);
            byte[] shared = null;
            try {
                shared = LanMeshCrypto.ecdh(local.getPrivate(), remote);
                Keys keys = deriveKeys(shared, authKey, hello.nonceA, nonceB, hello.body, replyBody);
                sessions.put(sessionId, new ServerSession(sourceIp, hello.actorId, hello.name, keys, clock,
                        hello.sessionId, hello.nonceA));
                return withMac(replyBody, replyMac);
            } finally {
                Arrays.fill(replyMac, (byte) 0);
                Arrays.fill(nonceB, (byte) 0);
                if (shared != null) Arrays.fill(shared, (byte) 0);
            }
        }

        public synchronized Frame open(String sourceIp, Packet packet, String context)
                throws GeneralSecurityException, IOException {
            ensureOpen();
            requireSource(sourceIp);
            validateContext(context);
            pruneExpired();
            if (packet == null) throw new GeneralSecurityException("Missing LAN mesh packet");
            ServerSession session = sessions.get(packet.sessionId());
            if (session == null || !sourceIp.equals(session.sourceIp))
                throw new GeneralSecurityException("Unknown LAN mesh session");
            if (packet.sequence() != session.nextRequest)
                throw new GeneralSecurityException("Out-of-order LAN mesh packet");
            if (session.nextRequest == Long.MAX_VALUE)
                throw new GeneralSecurityException("LAN mesh sequence exhausted");
            if (session.pending.size() >= MAX_PENDING_FRAMES || pendingFrames >= MAX_PENDING_FRAMES)
                throw new GeneralSecurityException("Too many pending LAN mesh requests");
            String aad = packet.sessionId() + " " + context;
            byte[] plaintext = LanMeshCrypto.openBytes(session.keys.c2s, LanMeshCrypto.DIR_C2S, packet.sequence(),
                    aad, packet.payload, MAX_PLAIN_BYTES);
            if (plaintext.length > MAX_PLAIN_BYTES - pendingBytes) {
                Arrays.fill(plaintext, (byte) 0);
                throw new GeneralSecurityException("Too much pending LAN mesh plaintext");
            }
            session.nextRequest++;
            Frame frame = new Frame(this, session, packet.sequence(), aad, plaintext);
            session.pending.put(packet.sequence(), frame);
            pendingBytes += frame.plaintext.length;
            session.pendingBytes += frame.plaintext.length;
            pendingFrames++;
            return frame;
        }

        public synchronized byte[] respond(Frame frame, byte[] plaintext)
                throws GeneralSecurityException, IOException {
            ensureOpen();
            if (frame == null || frame.owner != this || frame.responded
                    || frame.session.pending.get(frame.sequence) != frame)
                throw new GeneralSecurityException("Invalid LAN mesh response frame");
            if (expired(frame.session.started, clock.getAsLong())) {
                sessions.remove(sessionIdText(frame.session.sessionId));
                long droppedBytes = frame.session.pendingBytes;
                int droppedFrames = frame.session.clear();
                pendingFrames -= droppedFrames;
                pendingBytes -= droppedBytes;
                throw new GeneralSecurityException("LAN mesh session expired");
            }
            if (plaintext == null || plaintext.length > MAX_PLAIN_BYTES)
                throw new IllegalArgumentException("Plaintext exceeds LAN mesh limit");
            frame.responded = true;
            frame.session.pending.remove(frame.sequence);
            pendingBytes -= frame.plaintext.length;
            frame.session.pendingBytes -= frame.plaintext.length;
            pendingFrames--;
            frame.clear();
            return LanMeshCrypto.sealBytes(frame.session.keys.s2c, LanMeshCrypto.DIR_S2C,
                    frame.sequence, frame.context, plaintext);
        }

        public synchronized void close() {
            if (closed) return;
            closed = true;
            for (ServerSession session : sessions.values()) session.clear();
            sessions.clear();
            pendingBytes = 0;
            pendingFrames = 0;
            Arrays.fill(authKey, (byte) 0);
        }
        private void ensureOpen() throws GeneralSecurityException {
            if (closed) throw new GeneralSecurityException("LAN mesh server closed");
        }
        private void pruneExpired() {
            long now = clock.getAsLong();
            Iterator<Map.Entry<String, ServerSession>> it = sessions.entrySet().iterator();
            while (it.hasNext()) {
                ServerSession session = it.next().getValue();
                if (expired(session.started, now)) {
                    long droppedBytes = session.pendingBytes;
                    int droppedFrames = session.clear();
                    pendingFrames -= droppedFrames;
                    pendingBytes -= droppedBytes;
                    it.remove();
                }
            }
        }
    }

    public static final class Frame {
        private final Server owner;
        private final ServerSession session;
        private final long sequence;
        private final String context;
        private final byte[] plaintext;
        private boolean responded;
        private Frame(Server owner, ServerSession session, long sequence, String context, byte[] plaintext) {
            this.owner = owner;
            this.session = session;
            this.sequence = sequence;
            this.context = context;
            this.plaintext = plaintext;
        }
        private void clear() { Arrays.fill(plaintext, (byte) 0); }
        public String peerId() { return session.peerId; }
        public String peerName() { return session.peerName; }
        public byte[] plaintext() { return plaintext.clone(); }
        public long sequence() { return sequence; }
    }

    private static final class ServerSession {
        final String sourceIp;
        final String peerId;
        final String peerName;
        final Keys keys;
        final long started;
        final byte[] sessionId;
        final byte[] nonceA;
        final Map<Long, Frame> pending = new LinkedHashMap<>();
        long nextRequest = 1;
        long pendingBytes;
        ServerSession(String sourceIp, String peerId, String peerName, Keys keys, LongSupplier clock,
                      byte[] sessionId, byte[] nonceA) {
            this.sourceIp = sourceIp;
            this.peerId = peerId;
            this.peerName = peerName;
            this.keys = keys;
            this.started = clock.getAsLong();
            this.sessionId = sessionId.clone();
            this.nonceA = nonceA.clone();
        }
        int clear() {
            for (Frame frame : pending.values()) frame.clear();
            int pendingCount = pending.size();
            pendingBytes = 0;
            keys.clear(); pending.clear(); Arrays.fill(sessionId, (byte) 0); Arrays.fill(nonceA, (byte) 0);
            return pendingCount;
        }
    }

    private static final class RequestState {
        final String context;
        final byte[] cipherDigest;
        RequestState(String context, byte[] cipherDigest) { this.context = context; this.cipherDigest = cipherDigest; }
    }

    private static final class Keys {
        final byte[] c2s;
        final byte[] s2c;
        Keys(byte[] c2s, byte[] s2c) { this.c2s = c2s; this.s2c = s2c; }
        void clear() { Arrays.fill(c2s, (byte) 0); Arrays.fill(s2c, (byte) 0); }
    }

    private static final class Hello {
        final byte[] body, mac, sessionId, publicKey, nonceA;
        final String actorId, name;
        Hello(byte[] body, byte[] mac, byte[] sessionId, String actorId, String name, byte[] publicKey, byte[] nonceA) {
            this.body = body; this.mac = mac; this.sessionId = sessionId; this.actorId = actorId;
            this.name = name; this.publicKey = publicKey; this.nonceA = nonceA;
        }
    }

    private static final class Reply {
        final byte[] body, mac, sessionId, publicKey, nonceB;
        final String actorId, name;
        Reply(byte[] body, byte[] mac, byte[] sessionId, String actorId, String name, byte[] publicKey, byte[] nonceB) {
            this.body = body; this.mac = mac; this.sessionId = sessionId; this.actorId = actorId;
            this.name = name; this.publicKey = publicKey; this.nonceB = nonceB;
        }
    }

    private static Keys deriveKeys(byte[] shared, byte[] authKey, byte[] nonceA, byte[] nonceB,
                                   byte[] helloBody, byte[] replyBody) throws GeneralSecurityException {
        byte[] transcript = LanMeshCrypto.sha256(helloBody, replyBody);
        byte[] ikm = LanMeshCrypto.concat(shared, authKey);
        byte[] salt = LanMeshCrypto.concat(nonceA, nonceB);
        try {
            byte[] c2s = LanMeshCrypto.hkdfSha256(ikm, salt, LanMeshCrypto.concat(
                    "webhtv-lan-mesh-v1:session:c2s:".getBytes(StandardCharsets.UTF_8), transcript), 32);
            byte[] s2c = LanMeshCrypto.hkdfSha256(ikm, salt, LanMeshCrypto.concat(
                    "webhtv-lan-mesh-v1:session:s2c:".getBytes(StandardCharsets.UTF_8), transcript), 32);
            return new Keys(c2s, s2c);
        } finally { Arrays.fill(transcript, (byte) 0); Arrays.fill(ikm, (byte) 0); Arrays.fill(salt, (byte) 0); }
    }

    private static byte[] encodeHello(byte[] sessionId, String actorId, String name, byte[] publicKey, byte[] nonceA) {
        return encode(TYPE_HELLO, out -> { out.write(sessionId); writeString(out, actorId, MAX_ID_BYTES);
            writeString(out, name, MAX_NAME_BYTES); writeBytes(out, publicKey, MAX_PUBLIC_KEY_BYTES); out.write(nonceA); });
    }
    private static byte[] encodeReply(byte[] sessionId, String actorId, String name, byte[] publicKey, byte[] nonceB) {
        return encode(TYPE_REPLY, out -> { out.write(sessionId); writeString(out, actorId, MAX_ID_BYTES);
            writeString(out, name, MAX_NAME_BYTES); writeBytes(out, publicKey, MAX_PUBLIC_KEY_BYTES); out.write(nonceB); out.writeLong(TTL_MS); });
    }
    private interface Encoder { void write(DataOutputStream out) throws IOException; }
    private static byte[] encode(byte type, Encoder encoder) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(MAX_HANDSHAKE_BYTES);
        DataOutputStream out = new DataOutputStream(bytes);
        try { out.write(MAGIC); out.writeByte(VERSION); out.writeByte(type); encoder.write(out); out.flush(); return bytes.toByteArray(); }
        catch (IOException impossible) { throw new IllegalStateException(impossible); }
    }
    private static byte[] withKeyMac(byte[] body, byte[] key) throws GeneralSecurityException { return withMac(body, LanMeshCrypto.hmacSha256(key, body)); }
    private static byte[] withMac(byte[] body, byte[] mac) {
        byte[] result = new byte[body.length + mac.length]; System.arraycopy(body, 0, result, 0, body.length);
        System.arraycopy(mac, 0, result, body.length, mac.length); return result;
    }

    private static Hello parseHello(byte[] signed) throws GeneralSecurityException {
        Envelope envelope = parseEnvelope(signed, TYPE_HELLO); Reader reader = new Reader(envelope.body, 6);
        byte[] sessionId = reader.fixed(SESSION_ID_BYTES); String actorId = reader.string(MAX_ID_BYTES);
        String name = reader.string(MAX_NAME_BYTES); byte[] publicKey = reader.bytes(MAX_PUBLIC_KEY_BYTES);
        byte[] nonceA = reader.fixed(NONCE_BYTES); reader.done();
        return new Hello(envelope.body, envelope.mac, sessionId, actorId, name, publicKey, nonceA);
    }
    private static Reply parseReply(byte[] signed) throws GeneralSecurityException {
        Envelope envelope = parseEnvelope(signed, TYPE_REPLY); Reader reader = new Reader(envelope.body, 6);
        byte[] sessionId = reader.fixed(SESSION_ID_BYTES); String actorId = reader.string(MAX_ID_BYTES);
        String name = reader.string(MAX_NAME_BYTES); byte[] publicKey = reader.bytes(MAX_PUBLIC_KEY_BYTES);
        byte[] nonceB = reader.fixed(NONCE_BYTES); long ttl = reader.longValue(); reader.done();
        if (ttl != TTL_MS) throw new GeneralSecurityException("Invalid LAN mesh session lifetime");
        return new Reply(envelope.body, envelope.mac, sessionId, actorId, name, publicKey, nonceB);
    }
    private static Envelope parseEnvelope(byte[] signed, byte expectedType) throws GeneralSecurityException {
        if (signed == null || signed.length < 6 + MAC_BYTES || signed.length > MAX_HANDSHAKE_BYTES)
            throw new GeneralSecurityException("Malformed LAN mesh handshake");
        int bodyLength = signed.length - MAC_BYTES;
        if (signed[0] != MAGIC[0] || signed[1] != MAGIC[1] || signed[2] != MAGIC[2] || signed[3] != MAGIC[3]
                || signed[4] != VERSION || signed[5] != expectedType) throw new GeneralSecurityException("Unsupported LAN mesh handshake");
        return new Envelope(Arrays.copyOf(signed, bodyLength), Arrays.copyOfRange(signed, bodyLength, signed.length));
    }
    private static final class Envelope {
        final byte[] body, mac;
        Envelope(byte[] body, byte[] mac) { this.body = body; this.mac = mac; }
    }

    private static final class Reader {
        final byte[] bytes; int position;
        Reader(byte[] bytes, int position) { this.bytes = bytes; this.position = position; }
        byte[] fixed(int length) throws GeneralSecurityException {
            if (length < 0 || position > bytes.length - length) throw new GeneralSecurityException("Truncated handshake");
            byte[] value = Arrays.copyOfRange(bytes, position, position + length); position += length; return value;
        }
        byte[] bytes(int maxLength) throws GeneralSecurityException {
            int length = unsignedShort(); if (length <= 0 || length > maxLength) throw new GeneralSecurityException("Invalid handshake field length");
            return fixed(length);
        }
        String string(int maxLength) throws GeneralSecurityException {
            byte[] value = bytes(maxLength); String text = new String(value, StandardCharsets.UTF_8);
            if (!Arrays.equals(value, text.getBytes(StandardCharsets.UTF_8))) throw new GeneralSecurityException("Invalid UTF-8 identity");
            requireIdentity(text, maxLength, "identity");
            return text;
        }
        int unsignedShort() throws GeneralSecurityException { byte[] value = fixed(2); return ((value[0] & 0xff) << 8) | (value[1] & 0xff); }
        long longValue() throws GeneralSecurityException { byte[] value = fixed(8); long result = 0; for (byte item : value) result = (result << 8) | (item & 0xffL); return result; }
        void done() throws GeneralSecurityException { if (position != bytes.length) throw new GeneralSecurityException("Trailing handshake bytes"); }
    }

    private static void writeString(DataOutputStream out, String value, int maxLength) throws IOException { writeBytes(out, value.getBytes(StandardCharsets.UTF_8), maxLength); }
    private static void writeBytes(DataOutputStream out, byte[] value, int maxLength) throws IOException {
        if (value == null || value.length <= 0 || value.length > maxLength || value.length > 0xffff) throw new IllegalArgumentException("Invalid handshake field");
        out.writeShort(value.length); out.write(value);
    }
    private static void requireIdentity(String value, int maxBytes, String label) {
        if (value == null || value.length() > maxBytes || value.trim().isEmpty()
                || value.getBytes(StandardCharsets.UTF_8).length > maxBytes || !StandardCharsets.UTF_8.newEncoder().canEncode(value))
            throw new IllegalArgumentException("Invalid " + label);
        for (int i = 0; i < value.length(); i++) {
            if (Character.isISOControl(value.charAt(i))) throw new IllegalArgumentException("Invalid " + label);
        }
    }

    private static void requireSecret(byte[] secret) {
        if (secret == null || secret.length != LanMeshCrypto.SECRET_BYTES) throw new IllegalArgumentException("Invalid LAN mesh group secret");
    }

    private static void requireSource(String sourceIp) {
        if (sourceIp == null || sourceIp.length() > 128 || !sourceIp.equals(sourceIp.trim()) || !LanMeshCrypto.isPrivateLanAddress(sourceIp))
            throw new IllegalArgumentException("Invalid transport source IP");
    }

    private static void validateContext(String context) {
        requireIdentity(context, MAX_CONTEXT_BYTES, "LAN mesh request context");
    }

    private static boolean expired(long started, long now) {
        long elapsed = now - started;
        return elapsed < 0 || elapsed >= TTL_MS;
    }
    private static String sessionIdText(byte[] bytes) { return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes); }
    private static GeneralSecurityException invalidHandshake(Throwable cause) { return cause == null ? new GeneralSecurityException("Invalid LAN mesh handshake") : new GeneralSecurityException("Invalid LAN mesh handshake", cause); }
}
