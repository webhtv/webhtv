package com.fongmi.android.tv.lanmesh;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

public class LanMeshDiscoveryTest {
    private static final byte[] SECRET = new byte[32];

    @Test public void authenticatedDatagramAcceptsOnlyMatchingGroupMacAndPrivateSource() throws Exception {
        LanMeshDiscovery.Beacon beacon = new LanMeshDiscovery.Beacon("a1b2c3d4e5f60708", "1122334455667788", 9978, 42);
        byte[] wire = LanMeshDiscovery.encodeBeacon(SECRET, beacon);
        assertTrue(wire.length < 160);
        assertEquals(beacon, LanMeshDiscovery.decodeBeacon(SECRET, beacon.groupId, "192.168.1.9", wire));
        assertEquals(beacon, LanMeshDiscovery.decodeBeacon(SECRET, beacon.groupId, "fd00::9", wire));
        assertNull(LanMeshDiscovery.decodeBeacon(SECRET, "0000000000000000", "192.168.1.9", wire));
        assertNull(LanMeshDiscovery.decodeBeacon(SECRET, beacon.groupId, "8.8.8.8", wire));
        assertNull(LanMeshDiscovery.decodeBeacon(SECRET, beacon.groupId, "2001:4860:4860::8888", wire));
        byte[] tampered = wire.clone();
        tampered[15] ^= 1;
        assertNull(LanMeshDiscovery.decodeBeacon(SECRET, beacon.groupId, "192.168.1.9", tampered));
    }

    @Test public void malformedOversizedWrongVersionAndBadEndpointAreRejected() throws Exception {
        LanMeshDiscovery.Beacon beacon = new LanMeshDiscovery.Beacon("a1b2c3d4e5f60708", "1122334455667788", 9978, 1);
        byte[] wire = LanMeshDiscovery.encodeBeacon(SECRET, beacon);
        for (int length : new int[]{0, 1, wire.length - 1, 161})
            assertNull(LanMeshDiscovery.decodeBeacon(SECRET, beacon.groupId, "192.168.1.9", new byte[length]));
        byte[] wrongVersion = wire.clone();
        wrongVersion[4] = 99;
        assertNull(LanMeshDiscovery.decodeBeacon(SECRET, beacon.groupId, "192.168.1.9", wrongVersion));
        assertNull(LanMeshDiscovery.decodeBeacon(SECRET, beacon.groupId, "router.local", wire));
        assertNull(LanMeshDiscovery.decodeBeacon(SECRET, beacon.groupId, "192.168.1.9",
                new byte[LanMeshDiscovery.MAX_PACKET_BYTES + 1]));
    }

    @Test public void advertisementContainsOnlyBoundedMinimalTxt() throws Exception {
        LanMeshDiscovery.Beacon beacon = new LanMeshDiscovery.Beacon("a1b2c3d4e5f60708", "1122334455667788", 9978, Long.MAX_VALUE);
        LanMeshDiscovery.Txt txt = LanMeshDiscovery.buildTxt(beacon.groupId, beacon.actorHash, beacon.sequence);
        assertEquals(4, txt.values.size());
        assertEquals("1", txt.values.get("v"));
        assertEquals(beacon.groupId, txt.values.get("g"));
        assertEquals(beacon.actorHash, txt.values.get("a"));
        assertEquals(Long.toString(beacon.sequence), txt.values.get("s"));
        assertTrue(txt.encodedLength <= 255);
        for (String value : txt.values.values()) assertFalse(value.contains("secret"));
    }

    @Test public void oldApiResolutionIsSerializedAndCloseInvalidatesQueuedCallbacks() throws Exception {
        FakePort port = new FakePort();
        List<String> found = new ArrayList<>();
        LanMeshDiscovery discovery = new LanMeshDiscovery(port, SECRET, "actor-a", "Living room", 9978, (host, p) -> found.add(host + ":" + p));
        discovery.start();
        discovery.awaitIdleForTest();
        port.found("id-1", "_webhtv-mesh._tcp.");
        port.found("id-2", "_webhtv._tcp.");
        port.found("id-3", "_webhtv-mesh._tcp.");
        discovery.awaitIdleForTest();
        assertEquals(1, port.resolvers.size());
        FakePort.Pending first = port.resolvers.get(0);
        first.complete("192.168.1.4", 9978, remoteTxt());
        assertEquals(1, port.resolvers.size());
        discovery.awaitIdleForTest();
        assertEquals(2, port.resolvers.size());
        discovery.close();
        port.resolvers.get(1).complete("192.168.1.6", 9978, remoteTxt());
        port.callback.onFound("id-late", "_webhtv-mesh._tcp.");
        discovery.awaitIdleForTest();
        assertEquals(1, found.size());
        assertEquals(1, port.stopped);
        assertEquals(1, port.released);
        discovery.close();
        assertEquals(1, port.stopped);
        assertEquals(1, port.released);
    }

    @Test public void failureAndLostCallbacksReleaseResourcesAndReportOnlyReachableProposals() throws Exception {
        FakePort port = new FakePort();
        List<String> found = new ArrayList<>(), lost = new ArrayList<>();
        LanMeshDiscovery.Listener listener = new LanMeshDiscovery.Listener() {
            @Override public void found(String host, int portNumber) { found.add(host + ":" + portNumber); }
            @Override public void lost(String host, int portNumber) { lost.add(host + ":" + portNumber); }
        };
        LanMeshDiscovery discovery = new LanMeshDiscovery(port, SECRET, "actor-a", "Living room", 9978, listener);
        discovery.start();
        discovery.awaitIdleForTest();
        port.callback.onFound("id-1", "_webhtv-mesh._tcp.");
        discovery.awaitIdleForTest();
        port.resolvers.get(0).complete("192.168.1.4", 9978, remoteTxt());
        discovery.awaitIdleForTest();
        assertEquals(1, found.size());
        port.callback.onLost("id-1");
        discovery.awaitIdleForTest();
        assertEquals(1, lost.size());
        discovery.close();
        assertEquals(1, port.stopped);
        assertEquals(1, port.released);
    }

    @Test public void startupFailureReleasesPortExactlyOnce() throws Exception {
        FakePort port = new FakePort(); port.failStart = true;
        LanMeshDiscovery discovery = new LanMeshDiscovery(port, SECRET, "actor-a", "Living room", 9978, (host, p) -> fail("no callbacks on failed start"));
        discovery.start(); discovery.awaitIdleForTest();
        assertEquals(1, port.stopped); assertEquals(1, port.closedUdp); assertEquals(1, port.released);
        discovery.close();
        assertEquals(1, port.stopped); assertEquals(1, port.closedUdp); assertEquals(1, port.released);
    }

    @Test public void lostLegacyResolutionAdvancesAndLateResultCannotReleaseNewerRequest() throws Exception {
        FakePort port = new FakePort();
        List<String> found = new ArrayList<>();
        LanMeshDiscovery discovery = new LanMeshDiscovery(port, SECRET, "actor-a", "Living room", 9978, (host, p) -> found.add(host));
        discovery.start(); discovery.awaitIdleForTest();
        port.found("one", "_webhtv-mesh._tcp."); port.found("two", "_webhtv-mesh._tcp."); discovery.awaitIdleForTest();
        assertEquals(1, port.resolvers.size());
        port.callback.onLost("one"); discovery.awaitIdleForTest();
        assertEquals("lost in-flight item must release the serialized slot", 2, port.resolvers.size());
        port.resolvers.get(0).complete("192.168.1.40", 9978, remoteTxt()); discovery.awaitIdleForTest();
        assertTrue("late result from removed service is ignored", found.isEmpty());
        assertEquals("stale result must not release newer request", 2, port.resolvers.size());
        port.resolvers.get(1).complete("192.168.1.41", 9978, remoteTxt()); discovery.awaitIdleForTest();
        assertEquals(java.util.Collections.singletonList("192.168.1.41"), found);
        discovery.close();
    }

    @Test public void movedMdnsEndpointRefreshesItsBoundedExpiry() throws Exception {
        FakePort port = new FakePort(); port.modern = true;
        LanMeshDiscovery discovery = new LanMeshDiscovery(port, SECRET, "actor-a", "Living room", 9978, (host, p) -> {});
        discovery.start(); discovery.awaitIdleForTest();
        port.found("stable", "_webhtv-mesh._tcp."); discovery.awaitIdleForTest();
        FakePort.Pending update = port.resolvers.get(0);
        update.complete("192.168.1.50", 9978, remoteTxt()); discovery.awaitIdleForTest();
        update.complete("192.168.1.51", 9979, remoteTxt()); discovery.awaitIdleForTest();
        java.util.Map<?, ?> endpoints = fieldMap(discovery, "sourceEndpoints");
        java.util.Map<?, ?> expiry = fieldMap(discovery, "sourceExpiry");
        assertEquals("192.168.1.51/9979", endpoints.get("mdns:stable"));
        assertTrue("moved source must have an expiry", expiry.containsKey("mdns:stable"));
        assertEquals(1, expiry.size());
        discovery.close();
    }

    @Test public void peerProposalsAndTheirSourcesAreIndependentlyBounded() throws Exception {
        FakePort port = new FakePort();
        LanMeshDiscovery discovery = new LanMeshDiscovery(port, SECRET, "actor-a", "Living room", 9978, (host, p) -> {});
        discovery.start(); discovery.awaitIdleForTest();
        String group = LanMeshCrypto.deriveGroupId(SECRET);
        for (int i = 0; i < 90; i++) {
            String actor = String.format(java.util.Locale.ROOT, "%016x", i + 1L);
            port.packetCallback.onPacket(LanMeshDiscovery.encodeBeacon(SECRET,
                    new LanMeshDiscovery.Beacon(group, actor, 9978, i)), "192.168.1.60");
        }
        discovery.awaitIdleForTest();
        assertTrue(fieldMap(discovery, "proposals").size() <= 64);
        assertTrue(fieldMap(discovery, "sourceEndpoints").size() <= 64);
        assertTrue(fieldMap(discovery, "sourceExpiry").size() <= 64);
        discovery.close();
    }

    @Test public void failedModernWatchIsDroppedAndSchedulesBoundedRediscovery() throws Exception {
        FakePort port = new FakePort(); port.modern = true; port.failWatch = true;
        LanMeshDiscovery discovery = new LanMeshDiscovery(port, SECRET, "actor-a", "Living room", 9978, (host, p) -> fail("failed watch cannot propose"));
        discovery.start(); discovery.awaitIdleForTest();
        port.found("unavailable", "_webhtv-mesh._tcp."); discovery.awaitIdleForTest();
        discovery.awaitIdleForTest();
        assertFalse(fieldSet(discovery, "queuedOrWatching").contains("unavailable"));
        assertEquals(1, port.unwatched);
        assertNotNull(field(discovery, "retryTask"));
        discovery.close();
    }

    @Test public void legacyAdapterHasNoApi34NsdCallbackLinkage() throws Exception {
        String name = "/com/fongmi/android/tv/lanmesh/LanMeshDiscovery$AndroidPort.class";
        try (java.io.InputStream input = LanMeshDiscovery.class.getResourceAsStream(name)) {
            assertNotNull(input);
            String constants = new String(input.readAllBytes(), java.nio.charset.StandardCharsets.ISO_8859_1);
            assertFalse(constants.contains("android/net/nsd/NsdManager$ServiceInfoCallback"));
            assertFalse(constants.contains("registerServiceInfoCallback"));
            assertFalse(constants.contains("stopServiceResolution"));
            assertFalse(constants.contains("android/os/ext/SdkExtensions"));
        }
    }

    @Test public void resolutionTimeoutAdvancesAndLateCompletionCannotReleaseNewRequest() throws Exception {
        FakePort port = new FakePort();
        List<String> found = new ArrayList<>();
        LanMeshDiscovery discovery = new LanMeshDiscovery(port, SECRET, "actor-a", "Living room", 9978, (host, p) -> found.add(host));
        discovery.start(); discovery.awaitIdleForTest();
        port.found("one", "_webhtv-mesh._tcp."); port.found("two", "_webhtv-mesh._tcp."); discovery.awaitIdleForTest();
        discovery.expireResolutionForTest();
        assertEquals(2, port.resolvers.size());
        port.resolvers.get(0).complete("192.168.1.42", 9978, remoteTxt()); discovery.awaitIdleForTest();
        assertTrue(found.isEmpty());
        assertEquals(2, port.resolvers.size());
        port.resolvers.get(1).complete("192.168.1.43", 9978, remoteTxt()); discovery.awaitIdleForTest();
        assertEquals(java.util.Collections.singletonList("192.168.1.43"), found);
        discovery.close();
    }

    @Test public void closeWaitsForWorkerCallbackAndSuppressesLaterEvents() throws Exception {
        FakePort port = new FakePort(); port.modern = true;
        java.util.concurrent.CountDownLatch entered = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        List<String> found = java.util.Collections.synchronizedList(new ArrayList<>());
        LanMeshDiscovery discovery = new LanMeshDiscovery(port, SECRET, "actor-a", "Living room", 9978, (host, p) -> {
            found.add(host); entered.countDown();
            try { release.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        });
        discovery.start(); discovery.awaitIdleForTest();
        port.found("stable", "_webhtv-mesh._tcp."); discovery.awaitIdleForTest();
        port.resolvers.get(0).complete("192.168.1.70", 9978, remoteTxt());
        assertTrue(entered.await(2, java.util.concurrent.TimeUnit.SECONDS));
        java.util.concurrent.ExecutorService closer = java.util.concurrent.Executors.newSingleThreadExecutor();
        java.util.concurrent.Future<?> closing = closer.submit(discovery::close);
        try {
            assertFalse(closing.isDone());
            release.countDown(); closing.get(2, java.util.concurrent.TimeUnit.SECONDS);
            port.found("late", "_webhtv-mesh._tcp.");
            assertEquals(java.util.Collections.singletonList("192.168.1.70"), found);
            assertTrue(fieldMap(discovery, "proposals").isEmpty());
            assertEquals(1, port.stopped); assertEquals(1, port.released);
        } finally { release.countDown(); closer.shutdownNow(); discovery.close(); }
    }

    private static Object field(Object target, String name) throws Exception {
        java.lang.reflect.Field field = target.getClass().getDeclaredField(name); field.setAccessible(true); return field.get(target);
    }
    private static java.util.Map<?, ?> fieldMap(Object target, String name) throws Exception { return (java.util.Map<?, ?>) field(target, name); }
    private static java.util.Set<?> fieldSet(Object target, String name) throws Exception { return (java.util.Set<?>) field(target, name); }

    private static java.util.Map<String, String> remoteTxt() throws Exception {
        return LanMeshDiscovery.buildTxt(LanMeshCrypto.deriveGroupId(SECRET), "deadbeefdeadbeef", 3).values;
    }

    static final class FakePort implements LanMeshDiscovery.Port {
        LanMeshDiscovery.Callback callback;
        final List<Pending> resolvers = new ArrayList<>();
        LanMeshDiscovery.PacketCallback packetCallback;
        int stopped, released, closedUdp, unwatched; boolean failStart, modern, failWatch;
        @Override public boolean modernApi() { return modern; }
        @Override public void acquire() {}
        @Override public void release() { released++; }
        @Override public void register(String type, String name, int port, java.util.Map<String, String> attributes, LanMeshDiscovery.RegistrationCallback cb) { cb.onSuccess(); }
        @Override public void updateRegistration(String type, String name, int port, java.util.Map<String, String> attributes, LanMeshDiscovery.RegistrationCallback cb) { cb.onSuccess(); }
        @Override public void discover(String type, LanMeshDiscovery.Callback cb) { if (failStart) throw new IllegalStateException("start failure"); callback = cb; }
        @Override public void resolve(String name, LanMeshDiscovery.ResolveCallback cb) { resolvers.add(new Pending(cb)); }
        @Override public void watch(String name, LanMeshDiscovery.ResolveCallback cb) { resolvers.add(new Pending(cb)); if (failWatch) resolvers.get(resolvers.size() - 1).fail(); }
        @Override public void unwatch(String name) { unwatched++; }
        @Override public void stop() { stopped++; }
        @Override public void startUdp(LanMeshDiscovery.PacketCallback cb) { packetCallback = cb; }
        @Override public void refreshUdp() {}
        @Override public void sendUdp(byte[] packet) {}
        @Override public void closeUdp() { closedUdp++; packetCallback = null; }
        void found(String name, String type) { callback.onFound(name, type); }
        final class Pending implements LanMeshDiscovery.ResolveCallback {
            final LanMeshDiscovery.ResolveCallback callback;
            Pending(LanMeshDiscovery.ResolveCallback callback) { this.callback = callback; }
            void complete(String host, int port, java.util.Map<String, String> txt) { callback.onResolved(host, port, txt); }
            @Override public void onResolved(String host, int port, java.util.Map<String, String> txt) { callback.onResolved(host, port, txt); }
            @Override public void onLost() { callback.onLost(); }
            @Override public void onFailed() { callback.onFailed(); }
            void fail() { callback.onFailed(); }
        }
    }
}
