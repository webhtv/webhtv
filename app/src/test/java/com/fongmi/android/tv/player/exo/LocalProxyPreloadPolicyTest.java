package com.fongmi.android.tv.player.exo;

import static org.junit.Assert.*;

import org.junit.Test;

public class LocalProxyPreloadPolicyTest {

    @Test public void recognizesOnlyTheInstalledProxyLoopbackPorts() {
        assertNull(LocalProxyPreloadPolicy.proxyOrigin("http://127.0.0.1:4999/p/current"));
        assertNull(LocalProxyPreloadPolicy.proxyOrigin("http://127.0.0.1:5010/p/current"));
        assertNull(LocalProxyPreloadPolicy.proxyOrigin("https://127.0.0.1:5000/p/current"));
        assertNull(LocalProxyPreloadPolicy.proxyOrigin("http://localhost:5000/p/current"));
        assertNull(LocalProxyPreloadPolicy.proxyOrigin("http://192.168.50.3:5000/p/current"));
        assertEquals(5000, LocalProxyPreloadPolicy.proxyOrigin("http://127.0.0.1:5000/p/current").port());
        assertEquals(5009, LocalProxyPreloadPolicy.proxyOrigin("http://127.0.0.1:5009/p/current").port());
    }

    @Test public void unknownLiveAdOrFinishedMediaCannotAuthorizeSerialPreload() {
        assertNull(LocalProxyPreloadPolicy.proveRemainder(null, "current", 2_000,
                0, 108_000, null, false, false, false, false));
        assertNull(LocalProxyPreloadPolicy.proveRemainder(null, "current", 2_000,
                108_000, 108_000, null, false, true, false, false));
        assertNull(LocalProxyPreloadPolicy.proveRemainder(null, "current", 2_000,
                108_000, 108_000, null, false, false, true, false));
        assertNull(LocalProxyPreloadPolicy.proveRemainder(null, "current", 108_000,
                108_000, 108_000, null, false, false, false, false));
    }

    @Test public void serialResolveRequiresACompleteCacheAndAHealthyCurrentPlayback() {
        String uri = "http://127.0.0.1:5000/p/current/index.m3u8";
        assertTrue(LocalProxyPreloadPolicy.mayResolveSerial(uri, true, true, true,
                true, true, true, 1f, false, false, true, true));
        assertFalse(LocalProxyPreloadPolicy.mayResolveSerial(uri, true, false, true,
                true, true, true, 1f, false, false, true, true));
        assertFalse(LocalProxyPreloadPolicy.mayResolveSerial(uri, false, true, true,
                true, true, true, 1f, false, false, true, true));
        assertFalse(LocalProxyPreloadPolicy.mayResolveSerial(uri, true, true, true,
                false, true, true, 1f, false, false, true, true));
        assertFalse(LocalProxyPreloadPolicy.mayResolveSerial(uri, true, true, true,
                true, true, false, 1f, false, false, true, true));
        assertFalse(LocalProxyPreloadPolicy.mayResolveSerial(uri, true, true, true,
                true, true, true, 0f, false, false, true, true));
        assertFalse(LocalProxyPreloadPolicy.mayResolveSerial(uri, true, true, true,
                true, true, true, 1f, false, false, false, true));
        assertFalse(LocalProxyPreloadPolicy.mayResolveSerial(uri, true, true, true,
                true, true, true, 1f, false, false, true, false));
    }

    @Test public void routeAdmissionAllowsTheInstalledProxyOnlyAfterTheCacheGate() {
        String proxy = "http://127.0.0.1:5000/p/current/segment.m3u8";
        assertFalse(LocalProxyPreloadPolicy.allowCurrentRoute(false, proxy, true, false));
        assertTrue(LocalProxyPreloadPolicy.allowCurrentRoute(false, proxy, true, true));
        assertFalse("non-Python types cannot inherit the proxy exception",
                LocalProxyPreloadPolicy.allowCurrentRoute(false, proxy, false, true));
        assertTrue("existing direct media admission is unchanged",
                LocalProxyPreloadPolicy.allowCurrentRoute(true, "https://media.example/current.mp4", false, false));
        assertFalse(LocalProxyPreloadPolicy.allowCurrentRoute(false, "http://127.0.0.1:5011/p/current.m3u8", true, true));
    }

    @org.junit.Rule public final org.junit.rules.TemporaryFolder files = new org.junit.rules.TemporaryFolder();

    @Test public void actualMemoryPrefixAndRetainedByteSuffixCoverTheUnplayedMovie() throws Exception {
        var disk = new DiskFixture();
        disk.add(128, 896);
        var coverage = LocalProxyPreloadPolicy.proveRemainder(disk.cache, "current", 2_000,
                108_000, 60_000, bytes(128, true), true, false, false, false);
        assertNotNull(coverage);
        assertTrue(coverage.isCurrent());
        assertNull("a hole cannot be bridged by the UI tolerance",
                LocalProxyPreloadPolicy.proveRemainder(disk.cache, "current", 2_000,
                        108_000, 60_000, bytes(127, true), true, false, false, false));
    }

    @Test public void removedOrTruncatedSpanImmediatelyInvalidatesThePermission() throws Exception {
        var disk = new DiskFixture();
        var suffix = disk.add(128, 896);
        var coverage = LocalProxyPreloadPolicy.proveRemainder(disk.cache, "current", 2_000,
                108_000, 60_000, bytes(128, true), true, false, false, false);
        assertNotNull(coverage);
        disk.spans.remove(suffix);
        assertFalse("LRU removal revokes permission even when historical time ranges remain", coverage.isCurrent());
        disk.spans.add(suffix);
        java.nio.file.Files.write(suffix.file.toPath(), new byte[16]);
        assertFalse("a stale cache index cannot authorize a missing file tail", coverage.isCurrent());
    }

    @Test public void aReopenedStreamCannotClaimThePreviousInMemoryPrefix() throws Exception {
        var disk = new DiskFixture();
        disk.add(128, 896);
        assertNull(LocalProxyPreloadPolicy.proveRemainder(disk.cache, "current", 2_000,
                108_000, 60_000, bytes(128, false), true, false, false, false));
        disk.add(0, 128);
        assertNotNull("an entirely retained progressive resource does not depend on read continuity",
                LocalProxyPreloadPolicy.proveRemainder(disk.cache, "current", 2_000,
                        108_000, 60_000, bytes(128, false), true, false, false, false));
        assertNull("a fully cached manifest is not proof for the selected media segments",
                LocalProxyPreloadPolicy.proveRemainder(disk.cache, "current", 2_000,
                        108_000, 60_000, bytes(128, false), false, false, false, false));
    }

    @Test public void revokedOrReplacedMemoryPrefixImmediatelyRevokesSuffixPermission() throws Exception {
        var disk = new DiskFixture();
        disk.add(128, 896);
        var coverage = LocalProxyPreloadPolicy.proveRemainder(disk.cache, "current", 2_000,
                108_000, 60_000, bytes(128, true), true, false, false, false);
        assertNotNull(coverage);
        bytes(128, false);
        assertFalse("a concurrent/reopened stream revokes the memory-prefix proof without a tick", coverage.isCurrent());
        bytes(128, true);
        org.robolectric.util.ReflectionHelpers.setStaticField(PlaybackBytePositionDataSource.class, "activeStreamToken", 2L);
        assertFalse("another stream cannot inherit the previous prefix", coverage.isCurrent());
        bytes(128, true);
        PlaybackBytePositionDataSource.resetSession();
        bytes(128, true);
        assertFalse("a new resource session cannot inherit the previous proof", coverage.isCurrent());
    }

    @Test public void aCompleteNativeBufferNeedsNoDiskOrProxyRequest() {
        assertNotNull(LocalProxyPreloadPolicy.proveRemainder(null, "current", 2_000,
                108_000, 108_000, null, false, false, false, false));
        assertNull(LocalProxyPreloadPolicy.proveRemainder(null, "current", 2_000,
                108_000, 108_000, null, false, false, false, true));
    }

    @org.junit.After public void revokeByteProof() { PlaybackBytePositionDataSource.resetSession(); }

    private static PlaybackBytePositionDataSource.Snapshot bytes(long position, boolean continuous) {
        org.robolectric.util.ReflectionHelpers.setStaticField(PlaybackBytePositionDataSource.class, "positionBytes", position);
        org.robolectric.util.ReflectionHelpers.setStaticField(PlaybackBytePositionDataSource.class, "contentLengthBytes", 1024L);
        org.robolectric.util.ReflectionHelpers.setStaticField(PlaybackBytePositionDataSource.class, "eligibility",
                PlaybackBytePositionDataSource.Eligibility.PROGRESSIVE);
        org.robolectric.util.ReflectionHelpers.setStaticField(PlaybackBytePositionDataSource.class, "activeStreamToken", 1L);
        org.robolectric.util.ReflectionHelpers.setStaticField(PlaybackBytePositionDataSource.class, "activeOpenCount", continuous ? 1 : 2);
        org.robolectric.util.ReflectionHelpers.setStaticField(PlaybackBytePositionDataSource.class, "continuityValid", continuous);
        return PlaybackBytePositionDataSource.snapshot();
    }

    private final class DiskFixture {
        final java.util.NavigableSet<androidx.media3.datasource.cache.CacheSpan> spans = new java.util.TreeSet<>();
        final androidx.media3.datasource.cache.ContentMetadata metadata = new androidx.media3.datasource.cache.ContentMetadata() {
            @Override public byte[] get(String name, byte[] fallback) { return fallback; }
            @Override public String get(String name, String fallback) { return fallback; }
            @Override public long get(String name, long fallback) {
                return name.equals(androidx.media3.datasource.cache.ContentMetadata.KEY_CONTENT_LENGTH) ? 1024 : fallback;
            }
            @Override public boolean contains(String name) {
                return name.equals(androidx.media3.datasource.cache.ContentMetadata.KEY_CONTENT_LENGTH);
            }
        };
        final androidx.media3.datasource.cache.Cache cache = (androidx.media3.datasource.cache.Cache)
                java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
                        new java.lang.Class<?>[]{androidx.media3.datasource.cache.Cache.class}, (proxy, method, args) -> switch (method.getName()) {
                            case "getContentMetadata" -> metadata;
                            case "getCachedSpans" -> "current".equals(args[0]) ? new java.util.TreeSet<>(spans) : new java.util.TreeSet<>();
                            default -> throw new UnsupportedOperationException(method.getName());
                        });

        androidx.media3.datasource.cache.CacheSpan add(long position, int length) throws Exception {
            var file = files.newFile();
            java.nio.file.Files.write(file.toPath(), new byte[length]);
            var span = new androidx.media3.datasource.cache.CacheSpan("current", position, length, 0, file);
            spans.add(span);
            return span;
        }
    }

    @Test public void aLocalProxyRawTargetMustStayOnTheCurrentEndpointAndContentPath() {
        var origin = LocalProxyPreloadPolicy.proxyOrigin("http://127.0.0.1:5002/p/task/current.mp4");
        assertTrue(LocalProxyPreloadPolicy.sameProxyOrigin(origin, "http://127.0.0.1:5002/p/task/next.m3u8?seed=next"));
        assertFalse(LocalProxyPreloadPolicy.sameProxyOrigin(origin, "http://127.0.0.1:5003/p/task/next.m3u8"));
        assertFalse(LocalProxyPreloadPolicy.sameProxyOrigin(origin, "http://127.0.0.1:5002/status"));
        assertFalse(LocalProxyPreloadPolicy.sameProxyOrigin(origin, "http://127.0.0.1:5002/player"));
        assertFalse(LocalProxyPreloadPolicy.sameProxyOrigin(origin, "http://user:pass@127.0.0.1:5002/p/task/next.m3u8"));
        assertFalse(LocalProxyPreloadPolicy.sameProxyOrigin(origin, "http://127.0.0.1:5002/p/task/next.m3u8#fragment"));
        assertFalse(LocalProxyPreloadPolicy.sameProxyOrigin(origin, "https://media.example/next.mp4"));
    }
}
