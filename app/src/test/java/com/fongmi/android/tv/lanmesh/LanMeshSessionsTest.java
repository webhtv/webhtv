package com.fongmi.android.tv.lanmesh;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.*;

public class LanMeshSessionsTest {
    private static final String CONTEXT = "POST /p2p/v1/index?range=0-3";

    private static LanMeshSessions.ClientSession open(LanMeshSessions.ClientHandshake client,
                                                       LanMeshSessions.Server server,
                                                       String sourceIp) throws Exception {
        byte[] reply = server.hello(sourceIp, client.request());
        return client.accept(reply);
    }

    @Test
    public void authenticatedEcdhRoundTripBindsIdentitiesContextAndSource() throws Exception {
        AtomicLong now = new AtomicLong(1_000L);
        byte[] group = LanMeshCrypto.generateGroupSecret();
        LanMeshSessions.ClientHandshake client = LanMeshSessions.client("actor-a", "Phone", group, now::get);
        LanMeshSessions.Server server = new LanMeshSessions.Server("actor-b", "TV", group, now::get);
        LanMeshSessions.ClientSession session = open(client, server, "192.168.1.20");
        assertEquals("actor-b", session.peerId());
        assertEquals("TV", session.peerName());
        LanMeshSessions.Packet request = session.packet(CONTEXT, "hello".getBytes(StandardCharsets.UTF_8));
        LanMeshSessions.Frame frame = server.open("192.168.1.20", request, CONTEXT);
        assertEquals("actor-a", frame.peerId());
        assertEquals("Phone", frame.peerName());
        assertArrayEquals("hello".getBytes(StandardCharsets.UTF_8), frame.plaintext());
        byte[] response = server.respond(frame, "world".getBytes(StandardCharsets.UTF_8));
        assertThrows(GeneralSecurityException.class, () -> server.respond(frame, new byte[]{7}));
        assertThrows(GeneralSecurityException.class, () -> session.response(request, "GET /other", response));
        byte[] alteredResponse = response.clone();
        alteredResponse[alteredResponse.length - 1] ^= 1;
        assertThrows(GeneralSecurityException.class, () -> session.response(request, CONTEXT, alteredResponse));
        assertArrayEquals("world".getBytes(StandardCharsets.UTF_8), session.response(request, CONTEXT, response));
        assertThrows(GeneralSecurityException.class, () -> server.open("192.168.1.21", request, CONTEXT));
        session.close();
        server.close();
    }

    @Test
    public void wrongGroupAndTamperedTranscriptAreRejected() throws Exception {
        AtomicLong now = new AtomicLong(2_000L);
        byte[] group = LanMeshCrypto.generateGroupSecret();
        LanMeshSessions.ClientHandshake client = LanMeshSessions.client("actor-a", "Phone", group, now::get);
        LanMeshSessions.Server wrongGroup = new LanMeshSessions.Server("actor-b", "TV", LanMeshCrypto.generateGroupSecret(), now::get);
        assertThrows(GeneralSecurityException.class, () -> wrongGroup.hello("192.168.1.20", client.request()));
        wrongGroup.close();

        LanMeshSessions.Server server = new LanMeshSessions.Server("actor-b", "TV", group, now::get);
        byte[] hello = client.request();
        byte[] alteredHello = hello.clone();
        alteredHello[alteredHello.length - 1] ^= 1;
        assertThrows(GeneralSecurityException.class, () -> server.hello("192.168.1.20", alteredHello));
        byte[] reply = server.hello("192.168.1.20", hello);
        byte[] alteredReply = reply.clone();
        alteredReply[alteredReply.length - 1] ^= 1;
        assertThrows(GeneralSecurityException.class, () -> client.accept(alteredReply));
        LanMeshSessions.ClientSession session = client.accept(reply);
        assertEquals("actor-b", session.peerId());
        assertThrows(GeneralSecurityException.class, () -> client.accept(reply));
        session.close();
        server.close();
    }
    @Test
    public void replayOrderingExpiryAndKeyClearingAreRejected() throws Exception {
        AtomicLong now = new AtomicLong(3_000L);
        byte[] group = LanMeshCrypto.generateGroupSecret();
        LanMeshSessions.ClientHandshake client = LanMeshSessions.client("actor-a", "Phone", group, now::get);
        LanMeshSessions.Server server = new LanMeshSessions.Server("actor-b", "TV", group, now::get);
        byte[] hello = client.request();
        byte[] reply = server.hello("192.168.1.20", hello);
        assertThrows(GeneralSecurityException.class, () -> server.hello("192.168.1.20", hello));
        byte[] sameNonceNewSession = hello.clone();
        sameNonceNewSession[6] ^= 1;
        byte[] body = Arrays.copyOf(sameNonceNewSession, sameNonceNewSession.length - 32);
        byte[] auth = LanMeshCrypto.deriveAuthKey(group);
        byte[] mac = LanMeshCrypto.hmacSha256(auth, body);
        System.arraycopy(mac, 0, sameNonceNewSession, body.length, mac.length);
        assertThrows(GeneralSecurityException.class, () -> server.hello("192.168.1.20", sameNonceNewSession));
        LanMeshSessions.ClientSession session = client.accept(reply);
        LanMeshSessions.Packet first = session.packet(CONTEXT, new byte[]{1});
        byte[] changedPayload = first.payload();
        changedPayload[changedPayload.length - 1] ^= 1;
        LanMeshSessions.Packet tampered = new LanMeshSessions.Packet(first.sessionId(), first.sequence(), changedPayload);
        assertThrows(GeneralSecurityException.class, () -> server.open("192.168.1.20", tampered, CONTEXT));
        assertThrows(GeneralSecurityException.class, () -> server.open("192.168.1.21", first, CONTEXT));
        assertThrows(GeneralSecurityException.class, () -> server.open("192.168.1.20", first, CONTEXT + "0"));
        LanMeshSessions.Frame frame1 = server.open("192.168.1.20", first, CONTEXT);
        assertThrows(GeneralSecurityException.class, () -> server.open("192.168.1.20", first, CONTEXT));
        LanMeshSessions.Packet second = session.packet(CONTEXT, new byte[]{3});
        LanMeshSessions.Frame frame2 = server.open("192.168.1.20", second, CONTEXT);
        byte[] response2 = server.respond(frame2, new byte[]{4});
        assertThrows(GeneralSecurityException.class, () -> session.response(second, CONTEXT, response2));
        byte[] response1 = server.respond(frame1, new byte[]{2});
        assertArrayEquals(new byte[]{2}, session.response(first, CONTEXT, response1));
        assertArrayEquals(new byte[]{4}, session.response(second, CONTEXT, response2));
        assertThrows(GeneralSecurityException.class, () -> session.response(first, CONTEXT, response1));
        now.addAndGet(15 * 60 * 1000L + 1L);
        assertThrows(GeneralSecurityException.class, () -> session.packet(CONTEXT, new byte[]{5}));
        assertThrows(GeneralSecurityException.class, () -> server.open("192.168.1.20", second, CONTEXT));
        session.close();
        assertThrows(GeneralSecurityException.class, () -> session.packet(CONTEXT, new byte[]{6}));
        server.close();
    }

    @Test
    public void differentMonotonicEpochsWorkButLocalDeadlinesAreStrict() throws Exception {
        byte[] group = LanMeshCrypto.generateGroupSecret();
        AtomicLong clientTime = new AtomicLong(1_000L);
        AtomicLong serverTime = new AtomicLong(800_000_000L);
        LanMeshSessions.ClientHandshake client = LanMeshSessions.client("a", "Phone", group, clientTime::get);
        LanMeshSessions.Server server = new LanMeshSessions.Server("b", "TV", group, serverTime::get);
        LanMeshSessions.ClientSession session = open(client, server, "127.0.0.1");
        LanMeshSessions.Packet request = session.packet(CONTEXT, new byte[0]);
        LanMeshSessions.Frame frame = server.open("127.0.0.1", request, CONTEXT);
        serverTime.addAndGet(900_000);
        assertThrows(GeneralSecurityException.class, () -> server.respond(frame, new byte[0]));
        LanMeshSessions.ClientHandshake late = LanMeshSessions.client("a", "Phone", group, clientTime::get);
        byte[] reply = server.hello("127.0.0.1", late.request());
        clientTime.addAndGet(900_000);
        assertThrows(GeneralSecurityException.class, () -> late.accept(reply));
        assertThrows(GeneralSecurityException.class, () -> session.packet(CONTEXT, new byte[0]));
        server.close();
    }

    @Test
    public void refusesSelfDifferentHandshakeAndAlteredIdentities() throws Exception {
        byte[] group = LanMeshCrypto.generateGroupSecret();
        LanMeshSessions.Server server = new LanMeshSessions.Server("b", "TV", group, () -> 0);
        LanMeshSessions.ClientHandshake self = LanMeshSessions.client("b", "Phone", group, () -> 0);
        assertThrows(GeneralSecurityException.class, () -> server.hello("127.0.0.1", self.request()));
        LanMeshSessions.ClientHandshake client = LanMeshSessions.client("a", "Phone", group, () -> 0);
        LanMeshSessions.ClientHandshake other = LanMeshSessions.client("c", "Phone", group, () -> 0);
        byte[] reply = server.hello("127.0.0.1", client.request());
        assertThrows(GeneralSecurityException.class, () -> other.accept(reply));
        byte[] altered = reply.clone();
        altered[24] ^= 1;
        assertThrows(GeneralSecurityException.class, () -> client.accept(altered));
        assertThrows(GeneralSecurityException.class, () -> client.accept(new byte[4097]));
        assertThrows(GeneralSecurityException.class, () -> server.hello("127.0.0.1", new byte[0]));
        server.close();
    }

    @Test
    public void wireLimitIncludesGcmAndFrameHeaders() throws Exception {
        byte[] group = LanMeshCrypto.generateGroupSecret();
        LanMeshSessions.Server server = new LanMeshSessions.Server("b", "TV", group, () -> 0);
        LanMeshSessions.ClientSession session = open(LanMeshSessions.client("a", "Phone", group, () -> 0), server, "127.0.0.1");
        int maxPacket = 16 * 1024 * 1024;
        assertThrows(IllegalArgumentException.class, () -> new LanMeshSessions.Packet(session.sessionId(), 1, new byte[maxPacket + 1]));
        assertThrows(IllegalArgumentException.class, () -> session.packet(CONTEXT, new byte[maxPacket - 256 * 21 + 1]));
        assertEquals(maxPacket, session.packet(CONTEXT, new byte[maxPacket - 256 * 21]).payload().length);
        session.close();
        server.close();
    }

    @Test
    public void sessionCapacityIsBoundedAndRecoversOnExpiry() throws Exception {
        byte[] group = LanMeshCrypto.generateGroupSecret();
        AtomicLong time = new AtomicLong();
        LanMeshSessions.Server server = new LanMeshSessions.Server("b", "TV", group, time::get);
        for (int i = 0; i < 64; i++) {
            server.hello("127.0.0.1", LanMeshSessions.client("node-" + i, "Phone", group, time::get).request());
        }
        byte[] next = LanMeshSessions.client("c", "Phone", group, time::get).request();
        assertThrows(GeneralSecurityException.class, () -> server.hello("127.0.0.1", next));
        time.set(900_000);
        assertTrue(server.hello("127.0.0.1", next).length > 32);
        server.close();
        assertThrows(GeneralSecurityException.class, () -> server.hello("127.0.0.1", next));
    }
}
