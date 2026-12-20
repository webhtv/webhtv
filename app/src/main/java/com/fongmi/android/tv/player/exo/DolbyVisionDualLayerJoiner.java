package com.fongmi.android.tv.player.exo;

import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.DataReader;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.util.CodecSpecificDataUtil;
import androidx.media3.common.util.ParsableByteArray;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.extractor.TrackOutput;

import com.github.catvod.crawler.SpiderDebug;

import java.io.EOFException;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Joins Dual-Track Dual-Layer (DTDL) Dolby Vision Profile 7 streams (e.g., dual-track MP4/fMP4
 * with {@code hvc1} BL + {@code dvhe.07}/{@code dvh1.07} EL, or Blu-ray M2TS/TS with BL PID
 * {@code 0x1011} + EL PID {@code 0x1015}) into a single track for MediaCodec.
 *
 * <p>Preserves BL decode order (DTS) for HEVC B-frame reordering while matching EL access units
 * by PTS ({@code timeUs} within {@link #PTS_TOLERANCE_US}), with bounded queues, seek reset,
 * end-of-stream flush, and graceful degradation when EL is missing.</p>
 */
@UnstableApi
final class DolbyVisionDualLayerJoiner {

    static final long PTS_TOLERANCE_US = 2_000L;
    static final int DEFAULT_MAX_BUFFERED_SAMPLES = 32;
    static final int DEFAULT_MAX_BUFFERED_BYTES = 16 * 1024 * 1024;
    private static final long SEEK_BACKWARD_JUMP_US = 5_000_000L;

    enum Mode {
        NATIVE_STDL_P7,
        CONVERT_P81,
        HDR10_BASE_ONLY
    }

    @FunctionalInterface
    interface RpuInspector {
        void inspect(byte[] data, int offset, int length);
    }

    private record QueuedSample(long timeUs, int flags, byte[] data) {}

    private List<byte[]> elInitializationData = List.of();

    void setElInitializationData(List<byte[]> initializationData) {
        elInitializationData = initializationData;
    }

    private final TrackOutput delegate;
    private final Mode mode;
    @Nullable private final DolbyVisionBitstream.RpuConverter p81Converter;
    @Nullable private final RpuInspector rpuInspector;
    private final int maxBufferedSamples;
    private final int maxBufferedBytes;

    private final ArrayDeque<QueuedSample> blQueue = new ArrayDeque<>();
    private final TreeMap<Long, QueuedSample> elByPts = new TreeMap<>();
    private final DolbyVisionBitstream.Buffer mergeBuffer = new DolbyVisionBitstream.Buffer(256 * 1024);
    private final ParsableByteArray emitArray = new ParsableByteArray();
    private final SampleAccumulator blAccumulator = new SampleAccumulator();
    private final SampleAccumulator elAccumulator = new SampleAccumulator();

    private int bufferedBytes;
    private long lastBlPtsUs = C.TIME_UNSET;
    private boolean rpuInspected;
    private long pairedCount;
    private long unmatchedCount;
    private final TrackOutput blSink;
    private final TrackOutput elSink;

    DolbyVisionDualLayerJoiner(
            TrackOutput delegate,
            Mode mode,
            @Nullable DolbyVisionBitstream.RpuConverter p81Converter,
            @Nullable RpuInspector rpuInspector) {
        this(delegate, mode, p81Converter, rpuInspector,
                DEFAULT_MAX_BUFFERED_SAMPLES, DEFAULT_MAX_BUFFERED_BYTES);
    }

    DolbyVisionDualLayerJoiner(
            TrackOutput delegate,
            Mode mode,
            @Nullable DolbyVisionBitstream.RpuConverter p81Converter,
            @Nullable RpuInspector rpuInspector,
            int maxBufferedSamples,
            int maxBufferedBytes) {
        this.delegate = delegate;
        this.mode = mode;
        this.p81Converter = p81Converter;
        this.rpuInspector = rpuInspector;
        this.maxBufferedSamples = Math.max(2, maxBufferedSamples);
        this.maxBufferedBytes = Math.max(4096, maxBufferedBytes);
        this.blSink = new LayerTrackOutput(true);
        this.elSink = new LayerTrackOutput(false);
    }

    static boolean isDualLayerPair(@Nullable Format first, @Nullable Format second) {
        return isDualLayerPair(first, second, null, null);
    }

    static boolean isDualLayerPair(
            @Nullable Format first,
            @Nullable Format second,
            @Nullable byte[] firstContainerDvConfig,
            @Nullable byte[] secondContainerDvConfig) {
        if (first == null || second == null) return false;
        if (first.drmInitData != null || second.drmInitData != null
                || first.cryptoType != C.CRYPTO_TYPE_NONE
                || second.cryptoType != C.CRYPTO_TYPE_NONE) {
            return false;
        }
        Format bl;
        Format el;
        byte[] elContainerDvConfig;
        if (isHevcBaseLayer(first) && DolbyVisionP81ExtractorsFactory.isProfile7(second)) {
            bl = first;
            el = second;
            elContainerDvConfig = secondContainerDvConfig;
        } else if (isHevcBaseLayer(second) && DolbyVisionP81ExtractorsFactory.isProfile7(first)) {
            bl = second;
            el = first;
            elContainerDvConfig = firstContainerDvConfig;
        } else {
            return false;
        }
        // In Profile 7 DTDL, EL is equal to (FEL/MEL 4K) or smaller than (1080p EL) the BL.
        if (bl.width > 0 && el.width > 0 && el.width > bl.width) return false;
        if (bl.height > 0 && el.height > 0 && el.height > bl.height) return false;
        // Two compatible dimensions do not prove a layer dependency: the P7 track may be
        // a complete alternate rendition. TS/BDMV carry the DV record in csd-2, whereas
        // Media3 MP4 BoxParser discards dvcC/dvvC bytes after parsing codecs so the
        // extractor passes the raw track dvcC/dvvC/dvwC record out of band.
        byte[] config = el.initializationData.size() > 2
                ? el.initializationData.get(2) : elContainerDvConfig;
        return DolbyVisionP81ExtractorsFactory.isDolbyVisionCsd(config)
                && ((config[2] & 0xFF) >> 1) == 7
                && (config[3] & 7) == 6; // RPU + EL present, BL carried by the other track.
    }

    static boolean isHevcBaseLayer(@Nullable Format format) {
        return format != null && MimeTypes.VIDEO_H265.equals(format.sampleMimeType);
    }

    static Format synthesizeMergedSourceFormat(Format blFormat, Format elFormat) {
        Format.Builder builder = blFormat.buildUpon()
                .setSampleMimeType(MimeTypes.VIDEO_DOLBY_VISION)
                .setCodecs(elFormat.codecs);
        // Keep HEVC decoder parameters on the base track. A separate EL may own the only
        // DV record (csd-2). Copy it and mark BL, EL and RPU present in the merged stream.
        if (elFormat.initializationData.size() > 2) {
            byte[] config = elFormat.initializationData.get(2);
            if (DolbyVisionP81ExtractorsFactory.isDolbyVisionCsd(config)
                    && (config[2] & 0xff) >> 1 == 7) {
                byte[] merged = config.clone();
                merged[3] |= 7;
                builder.setInitializationData(CodecSpecificDataUtil.setDolbyVisionCsd(
                        blFormat.initializationData, merged));
            }
        }
        if (blFormat.width <= 0 && elFormat.width > 0) builder.setWidth(elFormat.width);
        if (blFormat.height <= 0 && elFormat.height > 0) builder.setHeight(elFormat.height);
        if (blFormat.frameRate <= 0 && elFormat.frameRate > 0) {
            builder.setFrameRate(elFormat.frameRate);
        }
        if (blFormat.colorInfo == null && elFormat.colorInfo != null) {
            builder.setColorInfo(elFormat.colorInfo);
        }
        return builder.build();
    }

    TrackOutput blTrackOutput() {
        return blSink;
    }

    TrackOutput elTrackOutput() {
        return elSink;
    }

    long pairedCount() {
        return pairedCount;
    }

    long unmatchedCount() {
        return unmatchedCount;
    }

    void onSeek() {
        blQueue.clear();
        elByPts.clear();
        blAccumulator.reset();
        elAccumulator.reset();
        bufferedBytes = 0;
        lastBlPtsUs = C.TIME_UNSET;
    }

    void flush() {
        while (!blQueue.isEmpty()) {
            QueuedSample bl = blQueue.removeFirst();
            bufferedBytes = Math.max(0, bufferedBytes - bl.data.length);
            QueuedSample el = takeMatchingEl(bl.timeUs);
            emitJoined(bl, el);
        }
        elByPts.clear();
        bufferedBytes = 0;
    }

    private void onBlSample(long timeUs, int flags, byte[] sampleBytes) {
        if (lastBlPtsUs != C.TIME_UNSET && timeUs + SEEK_BACKWARD_JUMP_US < lastBlPtsUs) {
            flush();
        }
        lastBlPtsUs = timeUs;
        QueuedSample bl = new QueuedSample(timeUs, flags, sampleBytes);
        blQueue.addLast(bl);
        bufferedBytes += sampleBytes.length;
        drainMatched();
        enforceBounds();
    }

    private void onElSample(long timeUs, byte[] sampleBytes) {
        if (mode == Mode.HDR10_BASE_ONLY) return;
        QueuedSample previous = elByPts.put(
                timeUs, new QueuedSample(timeUs, 0, sampleBytes));
        if (previous != null) {
            bufferedBytes = Math.max(0, bufferedBytes - previous.data.length);
        }
        bufferedBytes += sampleBytes.length;
        drainMatched();
        enforceBounds();
    }

    private void drainMatched() {
        while (!blQueue.isEmpty()) {
            QueuedSample head = blQueue.peekFirst();
            QueuedSample el = takeMatchingEl(head.timeUs);
            if (el == null) break;
            blQueue.removeFirst();
            bufferedBytes = Math.max(0, bufferedBytes - head.data.length);
            emitJoined(head, el);
        }
    }

    private void enforceBounds() {
        while (!blQueue.isEmpty()
                && (blQueue.size() > maxBufferedSamples || bufferedBytes > maxBufferedBytes)) {
            QueuedSample bl = blQueue.removeFirst();
            bufferedBytes = Math.max(0, bufferedBytes - bl.data.length);
            QueuedSample el = takeMatchingEl(bl.timeUs);
            emitJoined(bl, el);
            // An evicted head may have blocked a run of already matched B-frames.
            drainMatched();
        }
        int maxEl = maxBufferedSamples * 2;
        while (elByPts.size() > maxEl || (blQueue.isEmpty() && bufferedBytes > maxBufferedBytes)) {
            Map.Entry<Long, QueuedSample> oldest = elByPts.pollFirstEntry();
            if (oldest == null) break;
            bufferedBytes = Math.max(0, bufferedBytes - oldest.getValue().data.length);
        }
    }

    @Nullable
    private QueuedSample takeMatchingEl(long ptsUs) {
        QueuedSample exact = elByPts.remove(ptsUs);
        if (exact != null) {
            bufferedBytes = Math.max(0, bufferedBytes - exact.data.length);
            return exact;
        }
        Map.Entry<Long, QueuedSample> floor = elByPts.floorEntry(ptsUs);
        Map.Entry<Long, QueuedSample> ceiling = elByPts.ceilingEntry(ptsUs);
        Map.Entry<Long, QueuedSample> best = null;
        long bestDiff = PTS_TOLERANCE_US + 1;
        if (floor != null) {
            long diff = Math.abs(ptsUs - floor.getKey());
            if (diff <= PTS_TOLERANCE_US && diff < bestDiff) {
                best = floor;
                bestDiff = diff;
            }
        }
        if (ceiling != null) {
            long diff = Math.abs(ceiling.getKey() - ptsUs);
            if (diff <= PTS_TOLERANCE_US && diff < bestDiff) {
                best = ceiling;
            }
        }
        if (best == null) return null;
        elByPts.remove(best.getKey());
        bufferedBytes = Math.max(0, bufferedBytes - best.getValue().data.length);
        return best.getValue();
    }

    private void emitJoined(QueuedSample bl, @Nullable QueuedSample el) {
        byte[] elData = el == null ? null : el.data;
        int elLen = elData == null ? 0 : elData.length;
        int outLen;
        if (mode == Mode.NATIVE_STDL_P7) {
            outLen = DolbyVisionBitstream.mergeDualLayerToStdlP7(
                    bl.data, bl.data.length, elData, elLen,
                    (bl.flags & C.BUFFER_FLAG_KEY_FRAME) != 0 ? elInitializationData : List.of(),
                    mergeBuffer);
        } else if (mode == Mode.CONVERT_P81) {
            if (p81Converter == null) {
                throw new IllegalStateException("DTDL P8.1 converter unavailable");
            }
            outLen = DolbyVisionBitstream.mergeDualLayerToP81(
                    bl.data, bl.data.length, elData, elLen, p81Converter, mergeBuffer);
            boolean missingRpuOnPicture = outLen >= 0
                    && DolbyVisionP81ExtractorsFactory.containsVclNal(mergeBuffer.data, outLen)
                    && DolbyVisionBitstream.findLastRpuPayloadRange(mergeBuffer.data, outLen) == null;
            if (outLen < 0 || missingRpuOnPicture) {
                if (SpiderDebug.isEnabled()) {
                    SpiderDebug.log("exo-dv", "DTDL P8.1 RPU conversion failed pts=%d missingRpu=%s",
                            bl.timeUs, missingRpuOnPicture);
                }
                throw new IllegalStateException(
                        "DV7 DTDL P8.1 conversion produced an invalid access unit");
            }
        } else {
            throw new IllegalStateException("Base-only samples must bypass the joiner");
        }
        emitArray.reset(mergeBuffer.data, outLen);
        delegate.sampleData(emitArray, outLen, TrackOutput.SAMPLE_DATA_PART_MAIN);
        delegate.sampleMetadata(bl.timeUs, bl.flags, outLen, 0, null);
        if (el != null) {
            pairedCount++;
            if (!rpuInspected && rpuInspector != null) {
                int[] rpuRange = DolbyVisionBitstream.findLastRpuPayloadRange(
                        el.data, el.data.length);
                if (rpuRange != null) {
                    rpuInspected = true;
                    rpuInspector.inspect(el.data, rpuRange[0], rpuRange[1] - rpuRange[0]);
                }
            }
        } else {
            unmatchedCount++;
        }
    }

    private final class LayerTrackOutput implements TrackOutput {
        private final boolean baseLayer;
        private final byte[] scratch = new byte[16 * 1024];

        LayerTrackOutput(boolean baseLayer) {
            this.baseLayer = baseLayer;
        }

        @Override
        public void durationUs(long durationUs) {
            if (baseLayer) delegate.durationUs(durationUs);
        }

        @Override
        public void format(Format format) {
            // Merged format is dispatched once by DolbyVisionExtractorOutput.
        }

        @Override
        public int sampleData(
                DataReader input, int length, boolean allowEndOfInput, int sampleDataPart)
                throws IOException {
            if (!baseLayer && mode == Mode.HDR10_BASE_ONLY) {
                return discardInput(input, length, allowEndOfInput);
            }
            if (baseLayer && mode == Mode.HDR10_BASE_ONLY) {
                return delegate.sampleData(input, length, allowEndOfInput, sampleDataPart);
            }
            if (sampleDataPart != SAMPLE_DATA_PART_MAIN) {
                return baseLayer
                        ? delegate.sampleData(input, length, allowEndOfInput, sampleDataPart)
                        : discardInput(input, length, allowEndOfInput);
            }
            int read = input.read(scratch, 0, Math.min(length, scratch.length));
            if (read == C.RESULT_END_OF_INPUT) {
                if (allowEndOfInput) return C.RESULT_END_OF_INPUT;
                throw new EOFException();
            }
            if (read > 0) accumulator().append(scratch, 0, read);
            return read;
        }

        @Override
        public void sampleData(ParsableByteArray data, int length, int sampleDataPart) {
            if (!baseLayer && mode == Mode.HDR10_BASE_ONLY) {
                data.skipBytes(length);
                return;
            }
            if (baseLayer && mode == Mode.HDR10_BASE_ONLY) {
                delegate.sampleData(data, length, sampleDataPart);
                return;
            }
            if (sampleDataPart != SAMPLE_DATA_PART_MAIN) {
                if (baseLayer) delegate.sampleData(data, length, sampleDataPart);
                else data.skipBytes(length);
                return;
            }
            accumulator().append(data.getData(), data.getPosition(), length);
            data.skipBytes(length);
        }

        @Override
        public void sampleMetadata(
                long timeUs, int flags, int size, int offset, @Nullable CryptoData cryptoData) {
            if (!baseLayer && mode == Mode.HDR10_BASE_ONLY) return;
            if (baseLayer && mode == Mode.HDR10_BASE_ONLY) {
                delegate.sampleMetadata(timeUs, flags, size, offset, cryptoData);
                return;
            }
            byte[] sampleBytes = accumulator().commit(size, offset);
            if (sampleBytes.length == 0) return;
            if (cryptoData != null || (flags & C.BUFFER_FLAG_ENCRYPTED) != 0) {
                throw new IllegalStateException("Encrypted sample on a clear DV7 dual-layer path");
            }
            if (baseLayer) onBlSample(timeUs, flags, sampleBytes);
            else onElSample(timeUs, sampleBytes);
        }

        private SampleAccumulator accumulator() {
            return baseLayer ? blAccumulator : elAccumulator;
        }

        private int discardInput(DataReader input, int length, boolean allowEndOfInput)
                throws IOException {
            int toRead = Math.min(length, scratch.length);
            int read = input.read(scratch, 0, toRead);
            if (read == C.RESULT_END_OF_INPUT) {
                if (allowEndOfInput) return C.RESULT_END_OF_INPUT;
                throw new EOFException();
            }
            return read;
        }
    }

    private static final class SampleAccumulator {
        private byte[] buf = new byte[64 * 1024];
        private int pos;

        void append(byte[] src, int offset, int length) {
            if (length <= 0) return;
            int needed = pos + length;
            if (needed > buf.length) {
                buf = Arrays.copyOf(buf, Math.max(needed, buf.length * 2));
            }
            System.arraycopy(src, offset, buf, pos, length);
            pos += length;
        }

        byte[] commit(int size, int trailingCarryBytes) {
            int carry = Math.max(0, Math.min(trailingCarryBytes, pos));
            int end = pos - carry;
            byte[] sample = Arrays.copyOfRange(buf, Math.max(0, end - size), end);
            if (carry > 0) {
                System.arraycopy(buf, end, buf, 0, carry);
            }
            pos = carry;
            return sample;
        }

        void reset() {
            pos = 0;
        }
    }
}
