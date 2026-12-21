package androidx.media3.mpvplayer;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MpvSurfaceTeardownPolicyTest {

    @Test
    public void transientSurfaceLossKeepsAttachAndDetachEnabled() {
        MpvSurfaceTeardownPolicy policy = new MpvSurfaceTeardownPolicy();

        assertTrue(policy.shouldBindSurface());
        assertTrue(policy.shouldDetachSurface());
    }

    @Test
    public void surfaceLossResetsGpuNextButPreservesMediaCodecOutput() {
        MpvSurfaceTeardownPolicy policy = new MpvSurfaceTeardownPolicy();

        assertTrue(policy.shouldResetVideoOutputOnSurfaceLoss("gpu-next"));
        assertFalse(policy.shouldResetVideoOutputOnSurfaceLoss("mediacodec_embed"));
        assertFalse(policy.shouldResetVideoOutputOnSurfaceLoss("gpu"));
        assertFalse(policy.shouldResetVideoOutputOnSurfaceLoss(null));
    }

    @Test
    public void terminalReleaseBlocksAttachAndDetach() {
        MpvSurfaceTeardownPolicy policy = new MpvSurfaceTeardownPolicy();

        assertTrue(policy.requestTerminalRelease());
        assertFalse(policy.shouldBindSurface());
        assertFalse(policy.shouldDetachSurface());
    }

    @Test
    public void repeatedTerminalReleaseIsIdempotent() {
        MpvSurfaceTeardownPolicy policy = new MpvSurfaceTeardownPolicy();

        assertTrue(policy.requestTerminalRelease());
        assertFalse(policy.requestTerminalRelease());
        assertFalse(policy.shouldBindSurface());
        assertFalse(policy.shouldDetachSurface());
    }

    @Test
    public void newMediaReopensBindingsAfterServiceRetainsPlayer() {
        MpvSurfaceTeardownPolicy policy = new MpvSurfaceTeardownPolicy();

        policy.requestTerminalRelease();
        assertFalse(policy.shouldBindSurface());
        assertFalse(policy.shouldDetachSurface());

        policy.beginNewMedia();
        assertTrue(policy.shouldBindSurface());
        assertTrue(policy.shouldDetachSurface());

        assertTrue(policy.requestTerminalRelease());
        assertFalse(policy.shouldBindSurface());
        assertFalse(policy.shouldDetachSurface());
    }
}
