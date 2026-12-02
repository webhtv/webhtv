package com.fongmi.android.tv.player.engine;

import androidx.media3.mpvplayer.MpvPlayer;
import androidx.media3.mpvplayer.VodMpvQueueTransport;
import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.bean.Result;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;
import java.util.HashSet;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import okhttp3.Headers;
import okhttp3.HttpUrl;

import static org.junit.Assert.*;

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner.class)
@org.robolectric.annotation.Config(sdk = 28, manifest = org.robolectric.annotation.Config.NONE,
        application = android.app.Application.class)
@SuppressWarnings("unchecked")
public class MpvPreparedVodAdvanceTest {
    private MpvPlayerEngine engine;
    private MpvPlayerEngine.VodOwnership ownership;
    private PlaySpec next;
    private AtomicInteger closes;
    private VodMpvQueueTransport transport;

    @Before
    public void setUp() throws Exception {
        com.github.catvod.Init.set(org.robolectric.RuntimeEnvironment.getApplication());
        engine = allocate(MpvPlayerEngine.class);
        closes = new AtomicInteger();
        ownership = new MpvPlayerEngine.VodOwnership(value -> closes.incrementAndGet());
        set(engine, "vodOwnership", ownership);
        set(engine, "player", allocate(MpvPlayer.class));
        next = allocate(PlaySpec.class);
        set(next, "url", "https://media.example/next.mp4");
        set(next, "headers", Map.of("User-Agent", "fixture"));
        Result result = allocate(Result.class);
        set(next, "parseResult", result);
        Field prepared = SiteApi.class.getDeclaredField("PREPARED_MEDIA");
        prepared.setAccessible(true);
        ((Map<Result, Boolean>) prepared.get(null)).put(result, true);
        transport = allocate(VodMpvQueueTransport.class);
        set(transport, "upstream", HttpUrl.get(next.getUrl()));
        set(transport, "headers", Headers.of(next.getHeaders()));
        set(transport, "active", new HashSet<>());
        set(transport, "variantAdTimelines", new java.util.concurrent.ConcurrentHashMap<>());
        set(transport, "playbackUrl", "http://127.0.0.1:12345/mpv-vod-queue/01234567-1234-1234-1234-0123456789ab/index.mp4");
    }

    @Test
    public void rawWithoutOwnedTransportNeverStartsUnrestrictedUrl() {
        reject(next, "next", null);
    }

    @Test
    public void pendingSpecIdAndProtectedUriMustMatchExactly() throws Exception {
        var pending = new MpvPlayerEngine.ProtectedVod(next, "next", transport.playbackUrl(), transport);
        ownership.pending = pending;
        reject(allocate(PlaySpec.class), "next", null);
        reject(next, "other", null);
        ownership.pending = new MpvPlayerEngine.ProtectedVod(next, "next", "other", transport);
        reject(next, "next", null);
        assertEquals("other", ownership.pending.uri());
    }

    @Test
    public void unprojectedSourceAndEmptyIdentityRejectWithoutTakingCallerLease() throws Exception {
        reject(next, null, transport);
        reject(next, "", transport);
        reject(null, "next", transport);
        set(next, "parseResult", allocate(Result.class));
        reject(next, "next", transport);
    }

    @Test
    public void differentSourceHeadersClosedOrUnstartedLeaseCannotSubstitute() throws Exception {
        set(transport, "upstream", HttpUrl.get("https://media.example/other.mp4"));
        reject(next, "next", transport);
        set(transport, "upstream", HttpUrl.get(next.getUrl()));
        set(transport, "headers", Headers.of("User-Agent", "other"));
        reject(next, "next", transport);
        set(transport, "headers", Headers.of(next.getHeaders()));
        set(transport, "closed", true);
        reject(next, "next", transport);
        set(transport, "closed", false);
        set(transport, "playbackUrl", null);
        reject(next, "next", transport);
    }

    @Test
    public void queuedOrActiveLeaseCannotBePassedAgainAsFreshDraft() throws Exception {
        ownership.pending = new MpvPlayerEngine.ProtectedVod(next, "next", transport.playbackUrl(), transport);
        reject(next, "next", transport);
        ownership.pending = null;
        ownership.active = new MpvPlayerEngine.ProtectedVod(next, "next", transport.playbackUrl(), transport);
        reject(next, "other", transport);
    }

    @Test
    public void freshProtectedLeaseUsesRealNormalMediaResetAndActiveSlot() throws Exception {
        sourceCredentials();
        var context = org.robolectric.RuntimeEnvironment.getApplication();
        var player = new MpvPlayer(context, androidx.media3.mpvplayer.MpvPlayerConfig.builder(context).build());
        set(engine, "player", player);
        set(next, "key", "source-key");
        set(next, "metadata", androidx.media3.common.MediaMetadata.EMPTY);
        assertEquals(PlayerEngine.VodAdvanceResult.STARTED, engine.advancePreparedVod(next, "next", transport));
        if (!engine.hasProtectedVodLease(next)) {
            org.robolectric.shadows.ShadowLooper.shadowMainLooper().idle();
            fail("accepted start failed: " + player.getPlayerError());
        }
        assertEquals("next", player.getCurrentMediaItem().mediaId);
        assertProtectedMetadata(player.getCurrentMediaItem());
        assertEquals(transport.playbackUrl(), player.getCurrentMediaItem().localConfiguration.uri.toString());
        assertSame(next, field(engine, "spec"));
        assertEquals(0, closes.get());
        engine.cancelProtectedVod();
        assertEquals(0, closes.get());
        ownership.clear();
        ownership.clear();
        assertEquals(1, closes.get());
    }

    @Test
    public void matchingPendingLeaseUsesRealNormalStartWithoutClosingOnCancel() throws Exception {
        sourceCredentials();
        var context = org.robolectric.RuntimeEnvironment.getApplication();
        var player = new MpvPlayer(context, androidx.media3.mpvplayer.MpvPlayerConfig.builder(context).build());
        set(engine, "player", player);
        set(next, "key", "source-key");
        set(next, "metadata", androidx.media3.common.MediaMetadata.EMPTY);
        ownership.pending = new MpvPlayerEngine.ProtectedVod(next, "next", transport.playbackUrl(), transport);
        assertEquals(PlayerEngine.VodAdvanceResult.STARTED, engine.advancePreparedVod(next, "next", null));
        assertNull(ownership.pending);
        if (!engine.hasProtectedVodLease(next)) {
            org.robolectric.shadows.ShadowLooper.shadowMainLooper().idle();
            fail("accepted start failed: " + player.getPlayerError());
        }
        assertEquals("next", player.getCurrentMediaItem().mediaId);
        assertProtectedMetadata(player.getCurrentMediaItem());
        assertEquals(0, closes.get());
        engine.cancelProtectedVod();
        assertEquals(0, closes.get());
        ownership.clear();
        assertEquals(1, closes.get());
    }

    @Test
    public void acceptedSynchronousFailurePostsErrorAndReleasesOwnedLeaseOnce() throws Exception {
        var context = org.robolectric.RuntimeEnvironment.getApplication();
        var player = new MpvPlayer(context, androidx.media3.mpvplayer.MpvPlayerConfig.builder(context).build());
        set(engine, "player", player);
        set(next, "key", "source-key");
        set(next, "metadata", androidx.media3.common.MediaMetadata.EMPTY);
        // A broken ad-plan binding fails after setMediaItem, so it is accepted, not a cold retry.
        set(transport, "variantAdTimelines", null);
        assertEquals(PlayerEngine.VodAdvanceResult.STARTED, engine.advancePreparedVod(next, "next", transport));
        assertFalse(engine.hasProtectedVodLease(next));
        assertEquals(0, closes.get());
        org.robolectric.shadows.ShadowLooper.shadowMainLooper().idle();
        assertNotNull(player.getPlayerError());
        assertEquals(1, closes.get());
        ownership.clear();
        ownership.clear();
        assertEquals(1, closes.get());
    }

    @Test
    public void sourceMatchingIgnoresOnlyTransportOwnedHeadersAndRejectsCredentialChanges() {
        assertTrue(transport.matchesPreparedSource(next.getUrl(), Map.of("User-Agent", "fixture", "Range", "bytes=0-1")));
        assertFalse(transport.matchesPreparedSource(next.getUrl(), Map.of("User-Agent", "fixture", "Authorization", "secret")));
        assertFalse(transport.matchesPreparedSource(null, next.getHeaders()));
    }

    private void sourceCredentials() throws Exception {
        set(next, "headers", Map.of("User-Agent", "fixture-agent", "Authorization", "Bearer fixture-token",
                "Cookie", "fixture-session", "Referer", "https://media.example/origin"));
        set(transport, "headers", Headers.of(next.getHeaders()));
    }

    private void assertProtectedMetadata(androidx.media3.common.MediaItem item) {
        assertEquals(transport.playbackUrl(), item.requestMetadata.mediaUri.toString());
        assertNotNull("protected startup retains internal provenance", item.requestMetadata.extras);
        assertTrue(item.requestMetadata.extras.getBoolean(SiteApi.PREPARED_TRANSPORT));
        assertEquals(java.util.Set.of(SiteApi.PREPARED_TRANSPORT), item.requestMetadata.extras.keySet());
        for (String header : next.getHeaders().keySet())
            assertFalse("origin header must not reach loopback metadata: " + header, item.requestMetadata.extras.containsKey(header));
    }

    private void reject(PlaySpec target, String id, VodMpvQueueTransport lease) {
        assertEquals(PlayerEngine.VodAdvanceResult.REJECTED, engine.advancePreparedVod(target, id, lease));
        assertEquals(0, closes.get());
    }

    private static <T> T allocate(Class<T> type) throws Exception {
        Class<?> unsafe = Class.forName("sun.misc.Unsafe");
        Field field = unsafe.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return type.cast(unsafe.getMethod("allocateInstance", Class.class).invoke(field.get(null), type));
    }

    private static Object field(Object target, String name) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    private static void set(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
