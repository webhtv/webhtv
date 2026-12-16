package com.fongmi.android.tv.lanmesh;

import com.fongmi.android.tv.server.Nano;
import com.fongmi.android.tv.webdav.WebDavModule;
import com.fongmi.android.tv.webdav.WebDavProtocolState;
import org.junit.Test;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.Proxy;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class LanMeshTransportTest {
    private static final String HOST = "127.0.0.1";
    private static final String DEVICE = UUID.randomUUID().toString();
    private static final String CALLER = UUID.randomUUID().toString();
    private static final String VERSION = UUID.randomUUID().toString();
    private static final String FILE = "file/shared/TV/sample.txt";
    private static final byte[] DATA = {8, 9, 10, 11};
    private static final byte[] GROUP = LanMeshCrypto.generateGroupSecret();

    private static class Fixture implements LanMeshProcess.Endpoint {
        final AtomicInteger reads = new AtomicInteger(), notices = new AtomicInteger();
        boolean enabled = true;
        public boolean allowed() { return enabled; }
        public Set<WebDavModule> modules() { return EnumSet.of(WebDavModule.SPIDER); }
        public LanMeshProtocol.Index index(Set<WebDavModule> requested) throws Exception {
            reads.incrementAndGet();
            assertEquals(modules(), requested);
            WebDavProtocolState.Version v = new WebDavProtocolState.Version(VERSION,
                    new TreeMap<>(Collections.singletonMap(DEVICE, 1L)), UUID.randomUUID().toString(),
                    MessageDigest.getInstance("SHA-256").digest(DATA), DATA.length, 0, true);
            return new LanMeshProtocol.Index(DEVICE, 1, requested, Collections.singletonMap(FILE,
                    new WebDavProtocolState.Entry(WebDavModule.SPIDER, Collections.singletonList(v))), Collections.emptyMap());
        }
        public byte[] object(String key, String version, long offset, int limit) {
            assertEquals(FILE, key);
            assertEquals(VERSION, version);
            return Arrays.copyOfRange(DATA, (int) offset, (int) offset + limit);
        }
        public void notified(String host, int port, String actor, String name, String digest) {
            assertEquals(CALLER, actor);
            assertEquals(9978, port);
            notices.incrementAndGet();
        }
    }

    private static int status(int port, String path, byte[] body) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL("http://" + HOST + ":" + port + path).openConnection(Proxy.NO_PROXY);
        c.setConnectTimeout(2500);
        c.setReadTimeout(2500);
        try {
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode(body.length);
            c.setRequestProperty("Content-Type", "application/octet-stream");
            try (java.io.OutputStream out = c.getOutputStream()) { out.write(body); }
            int code = c.getResponseCode();
            assertEquals("no-store", c.getHeaderField("Cache-Control"));
            return code;
        } finally { c.disconnect(); }
    }

    @Test public void defaultClosedAndWrongGroupCannotTouchData() throws Exception {
        Nano nano = new Nano(0);
        Fixture endpoint = new Fixture();
        try (LanMeshProcess process = new LanMeshProcess(DEVICE, "TV", GROUP, endpoint)) {
            nano.start(3000);
            int port = nano.getListeningPort();
            assertEquals(404, status(port, "/p2p/v1/hello", DATA));
            nano.setMesh(process);
            for (String route : new String[]{"hello", "index", "object", "notify", "index?x=y", "pair/start"})
                assertEquals(404, status(port, "/p2p/v1/" + route, DATA));
            assertThrows(Exception.class, () -> new LanMeshClient(HOST, port, CALLER, "Phone", new byte[32], DEVICE));
            assertEquals(0, endpoint.reads.get());
            assertEquals(0, endpoint.notices.get());
        } finally { nano.stop(); }
    }

    @Test public void authenticatedIndexBoundsObjectAccessAndRespectsShutdown() throws Exception {
        Nano nano = new Nano(0);
        Fixture endpoint = new Fixture();
        try (LanMeshProcess process = new LanMeshProcess(DEVICE, "TV", GROUP, endpoint)) {
            nano.setMesh(process);
            nano.start(3000);
            int port = nano.getListeningPort();
            assertThrows(Exception.class, () -> new LanMeshClient(HOST, port, CALLER, "Phone", GROUP, UUID.randomUUID().toString()));
            try (LanMeshClient client = new LanMeshClient(HOST, port, CALLER, "Phone", GROUP, DEVICE)) {
                assertThrows(Exception.class, () -> client.object(FILE, VERSION, 0, DATA.length));
            }
            try (LanMeshClient client = new LanMeshClient(HOST, port, CALLER, "Phone", GROUP, DEVICE)) {
                LanMeshProtocol.Index index = client.index(EnumSet.allOf(WebDavModule.class));
                assertEquals(DEVICE, index.actorId());
                assertEquals(endpoint.modules(), index.modules());
                assertArrayEquals(new byte[]{9,10}, client.object(FILE, VERSION, 1, 2));
                client.notifyPeer(9978, LanMeshProtocol.digest(index));
                assertEquals(1, endpoint.notices.get());
                endpoint.enabled = false;
                assertThrows(Exception.class, () -> client.index(endpoint.modules()));
                assertEquals(1, endpoint.reads.get());
            }
        } finally { nano.stop(); }
    }

    @Test public void blockedKeysAndRevokedModulesAreRejectedOnBothEnds() throws Exception {
        Nano nano = new Nano(0);
        Fixture endpoint = new Fixture() {
            boolean spiderOpen = true;
            String key = FILE;
            @Override public Set<WebDavModule> modules() { return spiderOpen ? EnumSet.of(WebDavModule.SPIDER) : EnumSet.of(WebDavModule.KEEP); }
            @Override public LanMeshProtocol.Index index(Set<WebDavModule> requested) throws Exception {
                WebDavProtocolState.Version v = new WebDavProtocolState.Version(VERSION,
                        new TreeMap<>(Collections.singletonMap(DEVICE, 1L)), UUID.randomUUID().toString(),
                        MessageDigest.getInstance("SHA-256").digest(DATA), DATA.length, 0, true);
                return new LanMeshProtocol.Index(DEVICE, 1, requested, Collections.singletonMap(key,
                        new WebDavProtocolState.Entry(WebDavModule.SPIDER, Collections.singletonList(v))), Collections.emptyMap());
            }
        };
        try (LanMeshProcess process = new LanMeshProcess(DEVICE, "TV", GROUP, endpoint)) {
            nano.setMesh(process);
            nano.start(3000);
            int port = nano.getListeningPort();
            try (LanMeshClient client = new LanMeshClient(HOST, port, CALLER, "Phone", GROUP, DEVICE)) {
                LanMeshProtocol.Index first = client.index(EnumSet.of(WebDavModule.SPIDER));
                assertTrue(first.entries().containsKey(FILE));
                endpoint.getClass().getDeclaredField("spiderOpen").setBoolean(endpoint, false);
                assertThrows(Exception.class, () -> client.object(FILE, VERSION, 0, DATA.length));
            }
            endpoint.getClass().getDeclaredField("spiderOpen").setBoolean(endpoint, true);
            endpoint.getClass().getDeclaredField("key").set(endpoint, "file/shared/TV/../escape.txt");
            try (LanMeshClient fresh = new LanMeshClient(HOST, port, CALLER, "Phone", GROUP, DEVICE)) {
                assertThrows(Exception.class, () -> fresh.index(EnumSet.of(WebDavModule.SPIDER)));
            }
            endpoint.getClass().getDeclaredField("key").set(endpoint, "file/shared/TV/no_backup/webdav-settings.enc");
            try (LanMeshClient fresh2 = new LanMeshClient(HOST, port, CALLER, "Phone", GROUP, DEVICE)) {
                assertThrows(Exception.class, () -> fresh2.index(EnumSet.of(WebDavModule.SPIDER)));
            }
        } finally { nano.stop(); }
    }
}
