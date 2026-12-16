package is.xyz.mpv;

import org.junit.Test;
import static org.junit.Assert.*;

public class VulkanCapabilitiesTest {
    private static final int V10 = 0x00400000;
    private static final int V11 = 0x00401000;
    private static final int V12 = 0x00402000;
    private static final int V13 = 0x00403000;

    @Test public void oldAndroidNeverLoadsTheProbeOrEnablesCurrentBackend() {
        for (int api : new int[] {24, 28, 29, 32}) {
            assertFalse(VulkanCapabilities.probe(api).ordinaryCandidate());
            assertFalse(VulkanCapabilities.fromNative(api, new int[] {V13, V13, 3, 0})
                    .ordinaryCandidate());
        }
    }
    @Test public void platformVersionDoesNotReplaceLoaderAndDeviceEvidence() {
        assertFalse(caps(V11, V13, 3).ordinaryCandidate());
        assertFalse(caps(V13, V11, 3).ordinaryCandidate());
        assertFalse(caps(V10, V10, 3).ordinaryCandidate());
    }
    @Test public void version12IsAnExplicitRendererCandidateNotDv13Evidence() {
        VulkanCapabilities caps = caps(V12, V12, 3);
        assertTrue(caps.ordinaryCandidate());
        assertTrue(caps.mediaCodecCandidate());
        assertEquals(V12, caps.effectiveVersion());
        assertEquals(V12, caps.loaderVersion());
        assertEquals(V12, caps.deviceVersion());
    }
    @Test public void softwareRenderingDoesNotRequireHardwareBufferImport() {
        VulkanCapabilities caps = caps(V12, V12, 1);
        assertTrue(caps.ordinaryCandidate());
        assertFalse(caps.mediaCodecCandidate());
        assertTrue(caps.supports(false));
        assertFalse(caps.supports(true));
    }
    @Test public void missingCoreFeaturesCannotBeRescuedByImportFlag() {
        assertFalse(caps(V13, V12, 0).ordinaryCandidate());
        assertFalse(caps(V13, V12, 2).mediaCodecCandidate());
    }
    @Test public void probeIsNotAnMpvApiVersionOverride() {
        assertFalse(caps(V12, V13, 3).ordinaryCandidate());
        assertFalse(caps(0x00404000, 0x00404000, 3).ordinaryCandidate());
        assertFalse(caps(0x20403000, V13, 3).ordinaryCandidate());
    }
    @Test public void malformedOrFailedProbeFailsClosed() {
        assertFalse(VulkanCapabilities.fromNative(33, null).ordinaryCandidate());
        assertFalse(VulkanCapabilities.fromNative(33, new int[3]).ordinaryCandidate());
        assertFalse(VulkanCapabilities.fromNative(33, new int[] {V13,V13,3,1})
                .ordinaryCandidate());
    }
    @Test public void patchRevisionsAreNotAPlatformVersionMismatch() {
        assertTrue(caps(V13 + 300, V13 + 200, 3).supports(true));
        assertFalse(caps(V13, V12, 3).ordinaryCandidate());
        assertFalse(caps(V12, V13, 3).ordinaryCandidate());
        assertTrue(caps(V12 + 300, V12 + 200, 3).ordinaryCandidate());
    }
    @Test public void modernSupportedCandidateKeepsVersionAndReason() {
        VulkanCapabilities caps = caps(V13, V13, 3);
        assertTrue(caps.supports(true));
        assertEquals(V13, caps.effectiveVersion());
        assertTrue(caps.diagnostic().contains("1.3"));
    }
    private static VulkanCapabilities caps(int loader, int device, int flags) {
        return VulkanCapabilities.fromNative(33, new int[] {loader,device,flags,0});
    }
}
