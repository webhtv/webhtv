package com.fongmi.android.tv.player.mpv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

@org.robolectric.annotation.ConscryptMode(org.robolectric.annotation.ConscryptMode.Mode.OFF)
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner.class)
@org.robolectric.annotation.Config(sdk = 28, application = MpvSoftwareFallbackPolicyTest.TestApp.class)
public final class MpvSoftwareFallbackPolicyTest {
    public static class TestApp extends com.fongmi.android.tv.App {
        @Override public void onCreate() { com.github.catvod.Init.set(this); }
    }

    @Test public void automaticSoftwareRecoveryRefusesPreparedSuccessorWithStaleDecoder() throws Exception {
        MpvSoftwareFallbackPolicy policy = new MpvSoftwareFallbackPolicy();
        assertTrue(policy.claim());
        assertEquals(null, appendSuccessor(policy, false));
        assertTrue(policy.restoreHardwareForNewItem());
        policy.beginItem();
        assertTrue(appendSuccessor(policy, false) != null);
        assertTrue(policy.claim());
    }

    @Test public void manualSoftwareChoiceRetainsPreparedSuccessorSupport() throws Exception {
        MpvSoftwareFallbackPolicy policy = new MpvSoftwareFallbackPolicy();
        assertTrue(policy.claim());
        policy.manualSelection();
        assertTrue(appendSuccessor(policy, false) != null);
        assertFalse(policy.restoreHardwareForNewItem());
    }

    @Test public void itemOwnedVulkanFallbackRefusesPreparedSuccessorWithStaleRenderer() throws Exception {
        assertEquals(null, appendSuccessor(new MpvSoftwareFallbackPolicy(), true));
    }

    private static com.fongmi.android.tv.player.engine.PlaySpec appendSuccessor(
            MpvSoftwareFallbackPolicy policy, boolean vulkanFallback) throws Exception {
        var manager = bare(com.fongmi.android.tv.player.PlayerManager.class);
        set(manager, "engine", bare(QueueEngine.class));
        set(manager, "mpvSoftwareFallback", policy);
        set(manager, "mpvVulkanOpenGlFallbackForItem", vulkanFallback);
        set(manager, "playbackTrace", new com.fongmi.android.tv.player.PlaybackTrace());
        set(manager, "spec", com.fongmi.android.tv.player.engine.PlaySpec.from("site",
                "https://example.test/current.mp4", java.util.Map.of(), androidx.media3.common.MediaMetadata.EMPTY));
        var result = new com.fongmi.android.tv.bean.Result();
        result.setUrl("https://example.test/next.mp4");
        var transport = bare(androidx.media3.mpvplayer.VodMpvQueueTransport.class);
        var listener = new androidx.media3.mpvplayer.MpvPlayer.VodQueueListener() {
            @Override public void onTransition(String id, long position, long duration) { }
            @Override public void onRefused(String id, boolean ended) { }
        };
        return manager.appendPreparedVod(result, "next", androidx.media3.common.MediaMetadata.EMPTY, transport, listener);
    }

    public static class QueueEngine extends com.fongmi.android.tv.player.engine.MpvPlayerEngine {
        private QueueEngine() { super(SOFT, false, null, null); }
        @Override public boolean appendProtectedVod(com.fongmi.android.tv.player.engine.PlaySpec next,
                String id, String uri, AutoCloseable lease, androidx.media3.mpvplayer.MpvPlayer.VodQueueListener listener) {
            return true;
        }
    }

    private static <T> T bare(Class<T> type) throws Exception {
        Class<?> unsafeType = Class.forName("sun.misc.Unsafe");
        var field = unsafeType.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return type.cast(unsafeType.getMethod("allocateInstance", Class.class).invoke(field.get(null), type));
    }

    private static void set(Object target, String name, Object value) throws Exception {
        var field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
    @Test public void competingDetectorsShareOneAttemptAndOneAutomaticRestore() {
        MpvSoftwareFallbackPolicy owner = new MpvSoftwareFallbackPolicy();
        MpvVideoOutputRecovery detector = new MpvVideoOutputRecovery();
        Object item = new Object();
        assertTrue(detector.claimDecoderFailure(item, true, false));
        assertTrue("terminal recovery claims the common budget", owner.claim());
        assertFalse("later P13 error cannot trigger a second rebuild", owner.claim());
        assertFalse(detector.shouldRecover(item, 10_000, true, false, 10_000, 0));
        assertTrue(owner.restoreHardwareForNewItem());
        assertFalse("automatic software ownership is consumed once", owner.restoreHardwareForNewItem());
        owner.beginItem();
        assertTrue(owner.claim());
        owner.manualSelection();
        assertFalse("manual selection must not rearm the same item", owner.claim());
        assertFalse("manual software selection survives the next item", owner.restoreHardwareForNewItem());
    }
    @Test public void failedSoftwareRetryDoesNotPermitAnotherAttemptUntilNewItem() {
        MpvSoftwareFallbackPolicy policy = new MpvSoftwareFallbackPolicy();
        assertTrue(policy.claim());
        assertFalse(policy.claim());
        policy.beginItem();
        assertTrue(policy.claim());
    }

    @Test public void nextItemRestoresOnlyAutomaticSoftwareMode() {
        MpvSoftwareFallbackPolicy policy = new MpvSoftwareFallbackPolicy();
        assertFalse(policy.restoreHardwareForNewItem());
        assertTrue(policy.claim());
        assertTrue(policy.restoreHardwareForNewItem());
        policy.beginItem();
        assertTrue(policy.claim());
        policy.manualSelection();
        assertFalse(policy.restoreHardwareForNewItem());
    }

    @Test public void prefersPendingInitialPositionOverUnstartedPlayerClock() {
        assertEquals(9_000L, MpvSoftwareFallbackPolicy.resumePositionMs(0, 9_000));
        assertEquals(6_300L, MpvSoftwareFallbackPolicy.resumePositionMs(6_300, -1));
        assertEquals(0L, MpvSoftwareFallbackPolicy.resumePositionMs(-1, -1));
    }
}
