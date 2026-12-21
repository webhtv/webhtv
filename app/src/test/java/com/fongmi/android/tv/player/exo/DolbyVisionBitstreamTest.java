package com.fongmi.android.tv.player.exo;

import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class DolbyVisionBitstreamTest {

    @Test
    public void wrapsElNalIntoUnspec63MatchingDoviToolAndFfmpegDoviSplit() {
        // Raw EL IDR slice (nalType=19 => 0x26, 0x01) + payload containing 00 00 03.
        byte[] elRaw = new byte[] {0x26, 0x01, 0x10, 0x00, 0x00, 0x03, 0x01, 0x7F};
        DolbyVisionBitstream.Buffer out = new DolbyVisionBitstream.Buffer(64);
        DolbyVisionBitstream.appendWrappedElNal(out, elRaw, 0, elRaw.length);

        // Expect 4-byte Annex-B start code + [0x7E, 0x01] + exact raw EL NAL (no double-escaping).
        byte[] actual = Arrays.copyOf(out.data, out.length);
        byte[] expected = new byte[] {
                0, 0, 0, 1, 0x7E, 0x01,
                0x26, 0x01, 0x10, 0x00, 0x00, 0x03, 0x01, 0x7F
        };
        assertArrayEquals(expected, actual);
        // FFmpeg dovi_split strips outer 2-byte UNSPEC63 header (0x7E, 0x01) directly.
        assertArrayEquals(elRaw, Arrays.copyOfRange(actual, 6, actual.length));
    }

    @Test
    public void detectsStandardAndRbspEscapedHdr10PlusSeiAndPreservesOtherSei() {
        byte[] standardHdr10Plus = {
                0x4E, 1, 4, 7, (byte) 0xB5, 0, 0x3C, 0, 1, 4, 1, (byte) 0x80
        };
        assertTrue(DolbyVisionBitstream.isHdr10PlusSei(standardHdr10Plus, 0, standardHdr10Plus.length));
        byte[] escaped = {
                0x50, 1, 4, 10, (byte) 0xB5, 0, 0x3C, 0, 1, 4, 1, 0, 0, 3, 1, (byte) 0x80
        };
        assertTrue(DolbyVisionBitstream.isHdr10PlusSei(escaped, 0, escaped.length));

        // Mastering Display Colour Volume SEI (payloadType=137) must NOT be treated as HDR10+.
        byte[] mdcvSei = new byte[] {
                0x4E, 0x01, (byte) 0x89, 0x06, 0x33, 0x22, 0x11, 0x44, 0x55, 0x66
        };
        assertFalse(DolbyVisionBitstream.isHdr10PlusSei(mdcvSei, 0, mdcvSei.length));
    }

    @Test
    public void preservesOtherT35AndMalformedSeiIncludingValidPrefixWithBadTail() {
        for (byte[] sei : new byte[][] {
                {0x4E, 1, (byte) 0xB5, 0, 0x3C, 0, 1, 4},
                {0x4E, 1, 4, 6, (byte) 0xB5, 0, 0x3C, 0, 1, 5, (byte) 0x80},
                {0x50, 1, 4, 8, (byte) 0xB5, 0, 0x3C, 0, 1, 4, (byte) 0x80},
                {0x50, 1, 4, 6, (byte) 0xB5, 0, 0x3C, 0, 1, 4, 5, 20, 1, (byte) 0x80},
                {0x50, 1, 4, 6, (byte) 0xB5, 0, 0x3C, 0, 1, 4}
        }) {
            assertFalse(DolbyVisionBitstream.isHdr10PlusSei(sei, 0, sei.length));
            byte[] au = concat(new byte[]{0, 0, 1}, sei);
            DolbyVisionBitstream.Buffer buf = new DolbyVisionBitstream.Buffer(32);
            DolbyVisionBitstream.sanitizeNativeP7AccessUnit(au, au.length, buf);
            assertArrayEquals(au, Arrays.copyOf(buf.data, buf.length));
        }
    }

    @Test
    public void removesOnlySt2094FromMixedSeiInBothLayersAndLegacyFallback() {
        byte[] hdr = {4, 7, (byte) 0xB5, 0, 0x3C, 0, 1, 4, 1};
        byte[] mdcv = new byte[26];
        Arrays.fill(mdcv, (byte) 0x11);
        mdcv[0] = (byte) 137;
        mdcv[1] = 24;
        byte[] extended = new byte[264];
        Arrays.fill(extended, (byte) 0x22);
        extended[0] = extended[2] = (byte) 0xFF;
        extended[1] = extended[3] = 5;
        byte[] other = concat(extended, mdcv, new byte[]{4, 4, 0, 0, 3, 1, 2});
        byte[] tail = {(byte) 0x80};
        for (byte type : new byte[]{0x4E, 0x50}) {
            byte[] start = {0, 0, 1, type, 1};
            byte[] mixed = concat(start, type == 0x4E ? other : hdr, type == 0x4E ? hdr : other, tail);
            byte[] kept = concat(start, other, tail);
            assertTrue(DolbyVisionBitstream.isHdr10PlusSei(mixed, 3, mixed.length));
            var buf = new DolbyVisionBitstream.Buffer(64);
            DolbyVisionBitstream.sanitizeNativeP7AccessUnit(mixed, mixed.length, buf);
            assertArrayEquals(kept, Arrays.copyOf(buf.data, buf.length));
            DolbyVisionBitstream.mergeDualLayerToStdlP7(mixed, mixed.length, mixed, mixed.length, buf);
            assertArrayEquals(concat(kept, new byte[]{0, 0, 0, 1, 0x7E, 1, type, 1}, other, tail),
                    Arrays.copyOf(buf.data, buf.length));
            int len = DolbyVisionP81ExtractorsFactory.stripProfile81Nalus(mixed, mixed.length);
            assertArrayEquals(kept, Arrays.copyOf(mixed, len));
        }
    }

    private static byte[] concat(byte[]... parts) {
        var buffer = new java.io.ByteArrayOutputStream();
        for (byte[] part : parts) buffer.write(part, 0, part.length);
        return buffer.toByteArray();
    }

    @Test
    public void sanitizesNativeP7Enforcing4ByteStartCodesNormalizedLayerIdAndTrailingRpu() {
        byte[] dirtyAu = new byte[] {
                // BL IDR slice
                0, 0, 0, 1, 0x26, 0x01, 0x11,
                // Stale early RPU with 3-byte start code
                0, 0, 1, 0x7C, 0x01, 0x22,
                // Conflicting HDR10+ SEI
                0, 0, 0, 1, 0x4E, 0x01, 4, 7, (byte) 0xB5, 0, 0x3C, 0, 1, 4, 1, (byte) 0x80,
                // EL UNSPEC63 with 3-byte start code (MTK incompatibility)
                0, 0, 1, 0x7E, 0x01, 0x26, 0x01, 0x55,
                // Authoritative RPU with 3-byte start code and non-zero nuh_layer_id (0x7C, 0x09)
                0, 0, 1, 0x7C, 0x09, 0x77, 0x66
        };
        assertTrue(DolbyVisionP81ExtractorsFactory.needsNativeP7Sanitize(dirtyAu, dirtyAu.length));
        DolbyVisionBitstream.Buffer out = new DolbyVisionBitstream.Buffer(128);
        int len = DolbyVisionBitstream.sanitizeNativeP7AccessUnit(dirtyAu, dirtyAu.length, out);
        byte[] actual = Arrays.copyOf(out.data, len);
        byte[] expected = new byte[] {
                0, 0, 0, 1, 0x26, 0x01, 0x11,
                0, 0, 0, 1, 0x7E, 0x01, 0x26, 0x01, 0x55,
                0, 0, 0, 1, 0x7C, 0x01, 0x77, 0x66
        };
        assertArrayEquals(expected, actual);
        assertFalse(DolbyVisionP81ExtractorsFactory.needsNativeP7Sanitize(actual, actual.length));
    }

    @Test
    public void mergesDualLayerToStdlP7AndToP81() {
        byte[] bl = new byte[] {
                0, 0, 0, 1, 0x26, 0x01, 0x11, 0x22,
                0, 0, 0, 1, 0x4E, 0x01, 4, 7, (byte) 0xB5, 0, 0x3C, 0, 1, 4, 1, (byte) 0x80
        };
        byte[] el = new byte[] {
                // AUD (35 => 0x46, 0x01) must be excluded when merging
                0, 0, 0, 1, 0x46, 0x01, 0x10,
                // Raw EL IDR slice (nalType=19)
                0, 0, 0, 1, 0x26, 0x01, (byte) 0xAA, (byte) 0xBB,
                // EL RPU with non-zero layer id
                0, 0, 1, 0x7C, 0x09, 0x19, 0x08, 0x33
        };

        DolbyVisionBitstream.Buffer stdl = new DolbyVisionBitstream.Buffer(128);
        int stdlLen = DolbyVisionBitstream.mergeDualLayerToStdlP7(bl, bl.length, el, el.length, stdl);
        byte[] expectedStdl = new byte[] {
                0, 0, 0, 1, 0x26, 0x01, 0x11, 0x22,
                0, 0, 0, 1, 0x7E, 0x01, 0x26, 0x01, (byte) 0xAA, (byte) 0xBB,
                0, 0, 0, 1, 0x7C, 0x01, 0x19, 0x08, 0x33
        };
        assertArrayEquals(expectedStdl, Arrays.copyOf(stdl.data, stdlLen));

        DolbyVisionBitstream.Buffer p81 = new DolbyVisionBitstream.Buffer(128);
        int p81Len = DolbyVisionBitstream.mergeDualLayerToP81(
                bl, bl.length, el, el.length,
                (data, off, len) -> new byte[] {0x7C, 0x01, 0x19, 0x08, 0x44},
                p81);
        byte[] expectedP81 = new byte[] {
                0, 0, 0, 1, 0x26, 0x01, 0x11, 0x22,
                0, 0, 0, 1, 0x7C, 0x01, 0x19, 0x08, 0x44
        };
        assertArrayEquals(expectedP81, Arrays.copyOf(p81.data, p81Len));
        assertNotNull(DolbyVisionBitstream.findLastRpuPayloadRange(p81.data, p81Len));
    }

    @Test
    public void rewriteAccessUnitForP81ReturnsNegativeOnConverterFailure() {
        byte[] au = new byte[] {
                0, 0, 0, 1, 0x26, 0x01, 0x11,
                0, 0, 0, 1, 0x7C, 0x01, 0x19, 0x08, 0x22
        };
        DolbyVisionBitstream.Buffer out = new DolbyVisionBitstream.Buffer(64);
        int result = DolbyVisionBitstream.rewriteAccessUnitForP81(
                au, au.length, (data, off, len) -> null, out);
        assertEquals(-1, result);
    }
}
