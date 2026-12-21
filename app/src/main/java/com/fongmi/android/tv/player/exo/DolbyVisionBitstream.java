package com.fongmi.android.tv.player.exo;

import androidx.annotation.Nullable;

import java.util.Arrays;
import java.util.List;

/**
 * Pure-Java HEVC Annex-B bitstream utilities for Dolby Vision Profile 7/8.1.
 *
 * <p>Implements bit-exact STDL UNSPEC63 encapsulation (matching {@code dovi_tool} and FFmpeg
 * {@code dovi_split}), UNSPEC62 {@code nuh_layer_id} normalization, MTK-compatible 4-byte
 * Annex-B start codes on UNSPEC62/63, and RBSP-aware HDR10+ ITU-T T.35 ST 2094-40 SEI
 * stripping.</p>
 */
final class DolbyVisionBitstream {

    static final int NAL_AUD = 35;
    static final int NAL_EOS = 36;
    static final int NAL_EOB = 37;
    static final int NAL_PREFIX_SEI = 39;
    static final int NAL_SUFFIX_SEI = 40;
    static final int NAL_UNSPEC62 = 62;
    static final int NAL_UNSPEC63 = 63;

    private static final byte EL_PREFIX_0 = 0x7E;
    private static final byte EL_PREFIX_1 = 0x01;
    private static final byte RPU_PREFIX_0 = 0x7C;
    private static final byte RPU_PREFIX_1 = 0x01;
    private static final int SEI_USER_DATA_REGISTERED_ITU_T_T35 = 4;
    private static final int MAX_SEI_RBSP_BYTES = 64 * 1024;
    private static final int ST2094_40_APP_ID = 0x04;

    @FunctionalInterface
    interface RpuConverter {
        @Nullable byte[] convert(byte[] data, int offset, int length);
    }

    static final class Buffer {
        byte[] data;
        int length;

        Buffer(int initialCapacity) {
            this.data = new byte[Math.max(256, initialCapacity)];
        }

        void reset() {
            length = 0;
        }

        void ensureAdditional(int additional) {
            int needed = length + additional;
            if (needed <= data.length) return;
            int capacity = Math.max(needed, data.length + (data.length >> 1) + 4096);
            data = Arrays.copyOf(data, capacity);
        }

        void appendStartCode4() {
            ensureAdditional(4);
            data[length++] = 0;
            data[length++] = 0;
            data[length++] = 0;
            data[length++] = 1;
        }

        void appendBytes(byte[] src, int offset, int count) {
            if (count <= 0) return;
            ensureAdditional(count);
            System.arraycopy(src, offset, data, length, count);
            length += count;
        }

        void appendByte(byte value) {
            ensureAdditional(1);
            data[length++] = value;
        }
    }

    private DolbyVisionBitstream() {
    }

    static int nalType(byte firstHeaderByte) {
        return (firstHeaderByte & 0x7E) >> 1;
    }

    static int nuhLayerId(byte firstHeaderByte, byte secondHeaderByte) {
        return ((firstHeaderByte & 0x01) << 5) | ((secondHeaderByte & 0xFF) >> 3);
    }

    static boolean isVclNal(int nalType) {
        return nalType >= 0 && nalType <= 31;
    }

    static boolean isDelimiterOrEndNal(int nalType) {
        return nalType == NAL_AUD || nalType == NAL_EOS || nalType == NAL_EOB;
    }

    static int findStartCode(byte[] data, int from, int limit) {
        if (data == null || from < 0 || limit > data.length) return -1;
        for (int i = from; i <= limit - 3; i++) {
            if (data[i] == 0 && data[i + 1] == 0) {
                if (data[i + 2] == 1) {
                    return i;
                }
                if (i <= limit - 4 && data[i + 2] == 0 && data[i + 3] == 1) {
                    return i;
                }
            }
        }
        return -1;
    }

    static int startCodeLength(byte[] data, int start) {
        return data[start + 2] == 1 ? 3 : 4;
    }

    /** Returns {@code [payloadStart, nalEnd]} of the last UNSPEC62 RPU NAL, or null if absent. */
    @Nullable
    static int[] findLastRpuPayloadRange(byte[] data, int length) {
        int start = findStartCode(data, 0, length);
        int lastPayload = -1;
        int lastEnd = -1;
        while (start >= 0 && start < length) {
            int payload = start + startCodeLength(data, start);
            int next = findStartCode(data, payload + 2, length);
            int end = next < 0 ? length : next;
            if (payload + 1 < end && nalType(data[payload]) == NAL_UNSPEC62) {
                lastPayload = payload;
                lastEnd = end;
            }
            start = next;
        }
        return lastPayload < 0 ? null : new int[] {lastPayload, lastEnd};
    }

    static boolean isHdr10PlusSei(byte[] data, int payload, int end) {
        return filterSei(null, data, payload, payload, end);
    }

    static void appendSeiWithoutHdr10Plus(Buffer out, byte[] data, int start, int payload, int end) {
        if (!filterSei(out, data, start, payload, end)) out.appendBytes(data, start, end - start);
    }

    // Parse the entire SEI before modifying anything. A malformed or oversized NAL is preserved.
    // For mixed SEI, compact the retained messages in the unescaped buffer and re-escape once.
    static boolean filterSei(@Nullable Buffer out, byte[] data, int start, int payload, int end) {
        if (data == null || payload < 0 || end > data.length || payload > end - 11) return false;
        int type = nalType(data[payload]);
        if (type != NAL_PREFIX_SEI && type != NAL_SUFFIX_SEI) return false;
        int rbspStart = payload + 2;
        int length = end - rbspStart;
        if (length > MAX_SEI_RBSP_BYTES) return false;
        byte[] rbsp = new byte[length];
        int limit = 0;
        int zeros = 0;
        for (int i = rbspStart; i < end; i++) {
            byte b = data[i];
            if (zeros == 2 && b == 3) {
                if (i + 1 >= end || (data[i + 1] & 0xFF) > 3) return false;
                zeros = 0;
                continue;
            }
            rbsp[limit++] = b;
            zeros = b == 0 ? zeros + 1 : 0;
        }
        // Annex-B trailing_zero_8bits may follow byte-aligned rbsp_trailing_bits.
        while (limit > 0 && rbsp[limit - 1] == 0) limit--;
        if (limit == 0 || rbsp[--limit] != (byte) 0x80) return false;
        int pos = 0;
        int kept = 0;
        while (pos < limit) {
            int begin = pos;
            int payloadType = 0;
            int payloadSize = 0;
            int value;
            do {
                if (pos >= limit) return false;
                value = rbsp[pos++] & 0xFF;
                payloadType += value;
            } while (value == 255);
            do {
                if (pos >= limit) return false;
                value = rbsp[pos++] & 0xFF;
                payloadSize += value;
            } while (value == 255);
            if (payloadSize > limit - pos) return false;
            int next = pos + payloadSize;
            if (payloadType != SEI_USER_DATA_REGISTERED_ITU_T_T35
                    || !matchesSt209440Prefix(rbsp, pos, next)) {
                if (kept != begin && out != null) {
                    System.arraycopy(rbsp, begin, rbsp, kept, next - begin);
                }
                kept += next - begin;
            }
            pos = next;
        }
        if (kept == limit) return false;
        if (out != null && kept > 0) {
            out.appendBytes(data, start, rbspStart - start);
            rbsp[kept++] = (byte) 0x80;
            appendEscapedRbsp(out, rbsp, 0, kept);
        }
        return true;
    }

    private static void appendEscapedRbsp(Buffer out, byte[] rbsp, int offset, int length) {
        int zeroCount = 0;
        for (int i = 0; i < length; i++) {
            byte b = rbsp[offset + i];
            if (zeroCount == 2 && (b & 0xFC) == 0) {
                out.appendByte((byte) 0x03);
                zeroCount = 0;
            }
            out.appendByte(b);
            if (b == 0) zeroCount++;
            else zeroCount = 0;
        }
    }

    private static boolean matchesSt209440Prefix(byte[] rbsp, int offset, int end) {
        // ITU-T T.35: country_code=0xB5 (USA), terminal_provider_code=0x003C (Samsung),
        // terminal_provider_oriented_code=0x0001 (ST 2094-40), application_identifier=0x04.
        if (offset + 6 > end) return false;
        return (rbsp[offset] & 0xFF) == 0xB5
                && rbsp[offset + 1] == 0x00
                && rbsp[offset + 2] == 0x3C
                && rbsp[offset + 3] == 0x00
                && rbsp[offset + 4] == 0x01
                && (rbsp[offset + 5] & 0xFF) == ST2094_40_APP_ID;
    }

    private static void appendWrappedElSeiWithoutHdr10Plus(
            Buffer out, byte[] src, int payload, int end) {
        int before = out.length;
        out.appendStartCode4();
        out.appendByte(EL_PREFIX_0);
        out.appendByte(EL_PREFIX_1);
        appendSeiWithoutHdr10Plus(out, src, payload, payload, end);
        if (out.length == before + 6) out.length = before;
    }

    /** Appends an UNSPEC62 RPU payload with 4-byte Annex-B start code and normalized header. */
    static void appendNormalizedRpu(Buffer out, byte[] data, int payloadStart, int payloadLength) {
        if (payloadLength < 2) return;
        out.appendStartCode4();
        if (nalType(data[payloadStart]) == NAL_UNSPEC62) {
            int temporalId = data[payloadStart + 1] & 0x07;
            out.appendByte(RPU_PREFIX_0);
            out.appendByte(temporalId == 0 ? RPU_PREFIX_1 : (byte) temporalId);
            if (payloadLength > 2) {
                out.appendBytes(data, payloadStart + 2, payloadLength - 2);
            }
        } else {
            out.appendByte(RPU_PREFIX_0);
            out.appendByte(RPU_PREFIX_1);
            out.appendBytes(data, payloadStart, payloadLength);
        }
    }

    /**
     * Appends an EL NAL wrapped into STDL {@code HEVC_NAL_UNSPEC63} with a 4-byte start code.
     *
     * <p>Matches {@code quietvoid/dovi_tool} ({@code EL_NALU_PREFIX = [0x7E, 0x01]}) and FFmpeg
     * {@code dovi_split.c} (which strips the 2-byte outer UNSPEC63 header directly).</p>
     */
    static void appendWrappedElNal(Buffer out, byte[] data, int payloadStart, int payloadLength) {
        if (payloadLength < 2) return;
        out.appendStartCode4();
        if (nalType(data[payloadStart]) == NAL_UNSPEC63) {
            out.appendBytes(data, payloadStart, payloadLength);
            return;
        }
        out.appendByte(EL_PREFIX_0);
        out.appendByte(EL_PREFIX_1);
        out.appendBytes(data, payloadStart, payloadLength);
    }

    /**
     * Sanitizes a single-track native Dolby Vision Profile 7 access unit for maximum hardware
     * compatibility without stripping the enhancement layer:
     * <ul>
     *   <li>Strips conflicting HDR10+ ST 2094-40 SEI (prevents MTK/Sony dual-HDR black screens).</li>
     *   <li>Deduplicates UNSPEC62 RPUs (keeps the last/authoritative RPU at the end of the AU).</li>
     *   <li>Normalizes UNSPEC62 {@code nuh_layer_id} to 0 and enforces 4-byte Annex-B start codes
     *       on UNSPEC62 and UNSPEC63 (MTK decoder requirement).</li>
     * </ul>
     */
    static int sanitizeNativeP7AccessUnit(byte[] src, int srcLen, Buffer out) {
        out.reset();
        int firstStart = findStartCode(src, 0, srcLen);
        if (firstStart < 0) {
            out.appendBytes(src, 0, srcLen);
            return out.length;
        }
        if (firstStart > 0) {
            out.appendBytes(src, 0, firstStart);
        }
        int lastRpuPayload = -1;
        int lastRpuEnd = -1;
        int start = firstStart;
        while (start >= 0 && start < srcLen) {
            int scLen = startCodeLength(src, start);
            int payload = start + scLen;
            int next = findStartCode(src, payload + 2, srcLen);
            int end = next < 0 ? srcLen : next;
            if (payload + 1 < end) {
                int type = nalType(src[payload]);
                if (type == NAL_UNSPEC62) {
                    lastRpuPayload = payload;
                    lastRpuEnd = end;
                } else if (type == NAL_PREFIX_SEI || type == NAL_SUFFIX_SEI) {
                    appendSeiWithoutHdr10Plus(out, src, start, payload, end);
                } else if (type == NAL_UNSPEC63) {
                    out.appendStartCode4();
                    out.appendBytes(src, payload, end - payload);
                } else {
                    out.appendBytes(src, start, end - start);
                }
            } else {
                out.appendBytes(src, start, end - start);
            }
            start = next;
        }
        if (lastRpuPayload >= 0 && lastRpuEnd > lastRpuPayload + 1) {
            appendNormalizedRpu(out, src, lastRpuPayload, lastRpuEnd - lastRpuPayload);
        }
        return out.length;
    }

    /**
     * Fast single-RPU P7-to-P8.1 access unit rewriter.
     *
     * <p>Strips EL ({@code UNSPEC63} / {@code layerId > 0}) and HDR10+ SEI, converts only the
     * authoritative {@code UNSPEC62} RPU via {@code converter}, and appends it with a 4-byte
     * Annex-B start code at the end of the AU.</p>
     *
     * @return written byte length, or {@code -1} if an RPU was present and conversion failed.
     */
    static int rewriteAccessUnitForP81(
            byte[] src, int srcLen, RpuConverter converter, Buffer out) {
        out.reset();
        int firstStart = findStartCode(src, 0, srcLen);
        if (firstStart < 0) {
            out.appendBytes(src, 0, srcLen);
            return out.length;
        }
        if (firstStart > 0) {
            out.appendBytes(src, 0, firstStart);
        }
        int lastRpuPayload = -1;
        int lastRpuEnd = -1;
        int start = firstStart;
        while (start >= 0 && start < srcLen) {
            int scLen = startCodeLength(src, start);
            int payload = start + scLen;
            int next = findStartCode(src, payload + 2, srcLen);
            int end = next < 0 ? srcLen : next;
            if (payload + 1 < end) {
                int type = nalType(src[payload]);
                int layerId = nuhLayerId(src[payload], src[payload + 1]);
                if (type == NAL_UNSPEC62) {
                    lastRpuPayload = payload;
                    lastRpuEnd = end;
                } else if (type == NAL_UNSPEC63 || layerId > 0) {
                    // Discard enhancement layer and conflicting HDR10+ SEI.
                } else if (type == NAL_PREFIX_SEI || type == NAL_SUFFIX_SEI) {
                    appendSeiWithoutHdr10Plus(out, src, start, payload, end);
                } else {
                    out.appendBytes(src, start, end - start);
                }
            } else {
                out.appendBytes(src, start, end - start);
            }
            start = next;
        }
        if (lastRpuPayload >= 0 && lastRpuEnd > lastRpuPayload + 1) {
            byte[] converted = converter.convert(
                    src, lastRpuPayload, lastRpuEnd - lastRpuPayload);
            if (converted == null || converted.length < 3
                    || nalType(converted[0]) != NAL_UNSPEC62) {
                return -1;
            }
            appendNormalizedRpu(out, converted, 0, converted.length);
        }
        return out.length;
    }

    // hvc1 samples often omit VPS/SPS/PPS because hvcC carries them out-of-band. Keep
    // csd-0 for the BL and inject only missing EL parameter-set types at random access.
    private static void appendElParameterSets(Buffer out, List<byte[]> csd, byte[] el, int elLen) {
        int present = 0;
        for (int start = findStartCode(el, 0, elLen); start >= 0; ) {
            int payload = start + startCodeLength(el, start);
            if (payload + 1 >= elLen) break;
            int type = nalType(el[payload]);
            if (isVclNal(type)) break;
            if (type >= 32 && type <= 34) present |= 1 << (type - 32);
            start = findStartCode(el, payload + 2, elLen);
        }
        for (byte[] data : csd) {
            // Ignore configuration records such as dvcC; only consume Annex-B NALs.
            if (findStartCode(data, 0, data.length) != 0) continue;
            for (int start = 0; start >= 0; ) {
                int payload = start + startCodeLength(data, start);
                if (payload + 1 >= data.length) break;
                int next = findStartCode(data, payload + 2, data.length);
                int type = nalType(data[payload]);
                if (type >= 32 && type <= 34 && (present & (1 << (type - 32))) == 0) {
                    appendWrappedElNal(out, data, payload, (next < 0 ? data.length : next) - payload);
                }
                start = next;
            }
        }
    }

    /**
     * Merges a Dual-Track Dual-Layer (DTDL) BL access unit and EL+RPU access unit into a
     * Single-Track Dual-Layer (STDL) native P7 access unit.
     */
    static int mergeDualLayerToStdlP7(
            byte[] blData, int blLen,
            @Nullable byte[] elData, int elLen,
            Buffer out) {
        return mergeDualLayerToStdlP7(blData, blLen, elData, elLen, List.of(), out);
    }

    static int mergeDualLayerToStdlP7(
            byte[] blData, int blLen, @Nullable byte[] elData, int elLen,
            List<byte[]> elCsd, Buffer out) {
        out.reset();
        int lastRpuSource = 0; // 1 = BL, 2 = EL
        int lastRpuPayload = -1;
        int lastRpuEnd = -1;

        int blStart = findStartCode(blData, 0, blLen);
        if (blStart < 0) {
            out.appendBytes(blData, 0, blLen);
        } else {
            if (blStart > 0) out.appendBytes(blData, 0, blStart);
            int start = blStart;
            while (start >= 0 && start < blLen) {
                int payload = start + startCodeLength(blData, start);
                int next = findStartCode(blData, payload + 2, blLen);
                int end = next < 0 ? blLen : next;
                if (payload + 1 < end) {
                    int type = nalType(blData[payload]);
                    int layerId = nuhLayerId(blData[payload], blData[payload + 1]);
                    if (type == NAL_UNSPEC62) {
                        lastRpuSource = 1;
                        lastRpuPayload = payload;
                        lastRpuEnd = end;
                    } else if (type == NAL_UNSPEC63 || layerId > 0) {
                        // Drop duplicate EL or conflicting HDR10+ SEI from BL.
                    } else if (type == NAL_PREFIX_SEI || type == NAL_SUFFIX_SEI) {
                        appendSeiWithoutHdr10Plus(out, blData, start, payload, end);
                    } else {
                        out.appendBytes(blData, start, end - start);
                    }
                } else {
                    out.appendBytes(blData, start, end - start);
                }
                start = next;
            }
        }

        if (elData != null && elLen > 0) {
            if (!elCsd.isEmpty()) appendElParameterSets(out, elCsd, elData, elLen);
            int elStart = findStartCode(elData, 0, elLen);
            int start = elStart;
            while (start >= 0 && start < elLen) {
                int payload = start + startCodeLength(elData, start);
                int next = findStartCode(elData, payload + 2, elLen);
                int end = next < 0 ? elLen : next;
                if (payload + 1 < end) {
                    int type = nalType(elData[payload]);
                    if (type == NAL_UNSPEC62) {
                        lastRpuSource = 2;
                        lastRpuPayload = payload;
                        lastRpuEnd = end;
                    } else if (isDelimiterOrEndNal(type)) {
                        // Exclude AUD/EOS/EOB from EL.
                    } else if (type == NAL_PREFIX_SEI || type == NAL_SUFFIX_SEI) {
                        appendWrappedElSeiWithoutHdr10Plus(out, elData, payload, end);
                    } else {
                        appendWrappedElNal(out, elData, payload, end - payload);
                    }
                }
                start = next;
            }
        }

        if (lastRpuPayload >= 0 && lastRpuEnd > lastRpuPayload + 1) {
            byte[] src = lastRpuSource == 2 ? elData : blData;
            if (src != null) {
                appendNormalizedRpu(out, src, lastRpuPayload, lastRpuEnd - lastRpuPayload);
            }
        }
        return out.length;
    }

    /**
     * Merges a DTDL BL access unit and EL+RPU access unit into a Profile 8.1 access unit:
     * keeps clean BL NALs, discards EL video slices, converts the EL RPU to P8.1, and appends
     * it with a 4-byte start code.
     *
     * @return written byte length, or {@code -1} if an RPU was present and conversion failed.
     */
    static int mergeDualLayerToP81(
            byte[] blData, int blLen,
            @Nullable byte[] elData, int elLen,
            RpuConverter converter,
            Buffer out) {
        out.reset();
        int lastRpuSource = 0;
        int lastRpuPayload = -1;
        int lastRpuEnd = -1;

        int blStart = findStartCode(blData, 0, blLen);
        if (blStart < 0) {
            out.appendBytes(blData, 0, blLen);
        } else {
            if (blStart > 0) out.appendBytes(blData, 0, blStart);
            int start = blStart;
            while (start >= 0 && start < blLen) {
                int payload = start + startCodeLength(blData, start);
                int next = findStartCode(blData, payload + 2, blLen);
                int end = next < 0 ? blLen : next;
                if (payload + 1 < end) {
                    int type = nalType(blData[payload]);
                    int layerId = nuhLayerId(blData[payload], blData[payload + 1]);
                    if (type == NAL_UNSPEC62) {
                        lastRpuSource = 1;
                        lastRpuPayload = payload;
                        lastRpuEnd = end;
                    } else if (type == NAL_UNSPEC63 || layerId > 0) {
                        // Discard EL and conflicting HDR10+ SEI.
                    } else if (type == NAL_PREFIX_SEI || type == NAL_SUFFIX_SEI) {
                        appendSeiWithoutHdr10Plus(out, blData, start, payload, end);
                    } else {
                        out.appendBytes(blData, start, end - start);
                    }
                } else {
                    out.appendBytes(blData, start, end - start);
                }
                start = next;
            }
        }

        if (elData != null && elLen > 0) {
            int[] elRpu = findLastRpuPayloadRange(elData, elLen);
            if (elRpu != null) {
                lastRpuSource = 2;
                lastRpuPayload = elRpu[0];
                lastRpuEnd = elRpu[1];
            }
        }

        if (lastRpuPayload >= 0 && lastRpuEnd > lastRpuPayload + 1) {
            byte[] src = lastRpuSource == 2 ? elData : blData;
            if (src != null) {
                byte[] converted = converter.convert(
                        src, lastRpuPayload, lastRpuEnd - lastRpuPayload);
                if (converted == null || converted.length < 3
                        || nalType(converted[0]) != NAL_UNSPEC62) {
                    return -1;
                }
                appendNormalizedRpu(out, converted, 0, converted.length);
            }
        }
        return out.length;
    }
}
