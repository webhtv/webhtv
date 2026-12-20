package com.fongmi.android.tv.player.exo;

import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;

import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.ColorInfo;
import androidx.media3.common.DataReader;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.util.CodecSpecificDataUtil;
import androidx.media3.common.util.ParsableByteArray;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo;
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector;
import androidx.media3.extractor.Extractor;
import androidx.media3.extractor.ExtractorInput;
import androidx.media3.extractor.ExtractorOutput;
import androidx.media3.extractor.ExtractorsFactory;
import androidx.media3.extractor.PositionHolder;
import androidx.media3.extractor.SeekMap;
import androidx.media3.extractor.TrackOutput;
import androidx.media3.extractor.mkv.MatroskaExtractor;
import androidx.media3.extractor.mp4.FragmentedMp4Extractor;
import androidx.media3.extractor.mp4.Mp4Extractor;
import androidx.media3.extractor.text.DefaultSubtitleParserFactory;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.player.exo.ass.AssFontMatroskaExtractor;
import com.fongmi.android.tv.player.exo.ass.AssFontSet;
import com.fongmi.android.tv.setting.PlaybackPerformanceSetting;
import com.github.catvod.crawler.SpiderDebug;
import com.suyashbelekar.exoplayerhdrutils.libdovi.FrameInfo;
import com.suyashbelekar.exoplayerhdrutils.libdovi.LibDovi;
import com.suyashbelekar.exoplayerhdrutils.video.transformers.DoviStrategy;
import com.suyashbelekar.exoplayerhdrutils.video.transformers.Hdr10PlusStrategy;
import com.suyashbelekar.exoplayerhdrutils.video.transformers.HevcFrameTransformer;
import com.suyashbelekar.exoplayerhdrutils.video.transformers.TransformStrategy;

import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Upgrades Dolby Vision Profile 7 playback across single-track (STDL) and dual-track dual-layer
 * (DTDL MP4/fMP4/M2TS/TS) containers: supports native P7 passthrough with bitstream hygiene,
 * DTDL-to-STDL joining, fast native {@code libdovi} P7-to-P8.1 conversion (with
 * {@code ExoplayerHdrUtils} fallback), and HDR10 base-layer fallback.
 */
@UnstableApi
final class DolbyVisionP81ExtractorsFactory implements ExtractorsFactory {

    private static final int TRANSFORM_GROWTH_BYTES = 10 * 1024;
    private static final int MAX_DEFERRED_SLOT_SAMPLES = 16;
    private static final TransformStrategy P81_STRATEGY = new TransformStrategy(
            DoviStrategy.CONVERT_TO_P8,
            DoviStrategy.CONVERT_TO_P8,
            // Remove only the HDR10+ message ourselves, not a mixed SEI containing captions.
            Hdr10PlusStrategy.KEEP);

    private static volatile Boolean converterAvailable;

    @FunctionalInterface
    interface PathResolver {
        PlaybackPath resolve(Format source, boolean fallbackRequested);
    }

    private final ExtractorsFactory delegate;
    @Nullable private final ExoDolbyVisionPlaybackState playbackState;
    @Nullable private final AssFontSet assFonts;

    DolbyVisionP81ExtractorsFactory(ExtractorsFactory delegate) {
        this(delegate, null);
    }

    DolbyVisionP81ExtractorsFactory(
            ExtractorsFactory delegate,
            @Nullable ExoDolbyVisionPlaybackState playbackState) {
        this(delegate, playbackState, null);
    }

    DolbyVisionP81ExtractorsFactory(ExtractorsFactory delegate,
            @Nullable ExoDolbyVisionPlaybackState playbackState, @Nullable AssFontSet assFonts) {
        this.delegate = delegate;
        this.playbackState = playbackState;
        this.assFonts = assFonts;
    }

    @Override
    public Extractor[] createExtractors() {
        return wrap(delegate.createExtractors(), false);
    }

    @Override
    public Extractor[] createExtractors(
            Uri uri, Map<String, List<String>> responseHeaders) {
        return wrap(delegate.createExtractors(uri, responseHeaders), isRemoteUri(uri));
    }

    private Extractor[] wrap(Extractor[] extractors, boolean deferSeekForCues) {
        Extractor[] wrapped = new Extractor[extractors.length];
        for (int i = 0; i < extractors.length; i++) {
            Extractor extractor = extractors[i];
            if (extractor instanceof MatroskaExtractor) {
                // Native P7 also needs the RPU stored as BlockAdditional.
                int flags = MatroskaExtractor.FLAG_EMIT_RAW_SUBTITLE_DATA
                        | (deferSeekForCues ? MatroskaExtractor.FLAG_DEFER_SEEK_FOR_CUES : 0);
                extractor = assFonts != null
                        ? new AssFontMatroskaExtractor(flags, true, assFonts)
                        : new MatroskaExtractor(
                        new DefaultSubtitleParserFactory(),
                        flags,
                        true);
            }
            wrapped[i] = new DolbyVisionExtractor(extractor, playbackState);
        }
        return wrapped;
    }

    private static boolean isRemoteUri(@Nullable Uri uri) {
        if (uri == null) return false;
        String scheme = uri.getScheme();
        return scheme != null
                && ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme));
    }

    static PlaybackPath resolvePlaybackPath(
            boolean sourceSupported,
            boolean p81Supported,
            boolean hdr10Supported) {
        if (sourceSupported) return PlaybackPath.NATIVE;
        if (p81Supported) return PlaybackPath.P81;
        if (hdr10Supported) return PlaybackPath.HDR10;
        return PlaybackPath.UNSUPPORTED;
    }

    static PlaybackPath defaultResolvePlaybackPath(
            Format source, boolean fallbackRequested) {
        if (fallbackRequested && isProfile7(source)) {
            return DolbyVisionCapabilityPolicy.isBackwardCompatibleProfile7(source)
                    ? PlaybackPath.HDR10 : PlaybackPath.UNSUPPORTED;
        }
        return resolvePlaybackPath(source);
    }

    private static PlaybackPath resolvePlaybackPath(Format source) {
        if (!isProfile7(source) || source.drmInitData != null
                || source.cryptoType != C.CRYPTO_TYPE_NONE
                || !PlaybackPerformanceSetting.isDv7P81Enabled()) {
            return PlaybackPath.NATIVE;
        }
        boolean backwardCompatible =
                DolbyVisionCapabilityPolicy.isBackwardCompatibleProfile7(source);
        Format p81 = asProfile81(source);
        Format hdr10 = asHdr10Fallback(source);
        boolean sourceSupported = hasHardwareDecoder(source);
        boolean p81Supported = backwardCompatible
                && isConverterAvailable() && hasHardwareDecoder(p81);
        boolean hdr10Supported = backwardCompatible && hasHardwareDecoder(hdr10);
        PlaybackPath path = resolvePlaybackPath(
                sourceSupported, p81Supported, hdr10Supported);
        if (SpiderDebug.isEnabled()) {
            SpiderDebug.log("exo-dv", "DV7 decision path=%s source=%s p81=%s backwardCompatible=%s sourceHw=%s p81Hw=%s hdr10Hw=%s size=%dx%d nativeRpu=%s",
                    path, source.codecs, p81.codecs, backwardCompatible,
                    sourceSupported, p81Supported, hdr10Supported, source.width, source.height,
                    ExoDv5Native.isRpuBridgeAvailable());
        }
        return path;
    }

    enum PlaybackPath { NATIVE, P81, HDR10, UNSUPPORTED }

    static boolean requiresAccessUnitTransformation(PlaybackPath path) {
        return path == PlaybackPath.P81;
    }

    static boolean isProfile7(@Nullable Format format) {
        if (format == null
                || !MimeTypes.VIDEO_DOLBY_VISION.equals(format.sampleMimeType)
                || format.codecs == null) return false;
        String codec = firstCodec(format.codecs).toLowerCase(Locale.US);
        return codec.startsWith("dvhe.07.") || codec.startsWith("dvh1.07.");
    }

    private static final Object CONVERTED_P81 = new Object();

    static boolean hasConversionMarker(Format format) {
        return format.customData == CONVERTED_P81;
    }

    static boolean isConvertedP81(Format format) {
        return hasConversionMarker(format)
                && DolbyVisionCapabilityPolicy.isDolbyVisionProfile8(format);
    }

    static Format asProfile81(Format source) {
        if (!isProfile7(source)) return source;
        Format.Builder builder = source.buildUpon()
                .setCodecs(rewriteProfile81(source.codecs));
        // Propagates through Media3 buildUpon()/manifest merges; never overwrite caller metadata.
        if (source.customData == null) builder.setCustomData(CONVERTED_P81);
        int level = dolbyVisionLevel(source.codecs);
        if (level >= 0) {
            byte[] dvCsd = CodecSpecificDataUtil.buildDolbyVisionInitializationData(
                    8, level, 1, 0);
            builder.setInitializationData(
                    rewriteDolbyVisionCsd(source.initializationData, dvCsd));
        }
        return builder.build();
    }

    static Format asHdr10Fallback(Format source) {
        ColorInfo color = source.colorInfo == null
                ? new ColorInfo.Builder()
                .setColorSpace(C.COLOR_SPACE_BT2020)
                .setColorRange(C.COLOR_RANGE_LIMITED)
                .setColorTransfer(C.COLOR_TRANSFER_ST2084)
                .build()
                : source.colorInfo.buildUpon()
                .setColorSpace(C.COLOR_SPACE_BT2020)
                .setColorRange(C.COLOR_RANGE_LIMITED)
                .setColorTransfer(C.COLOR_TRANSFER_ST2084)
                .build();
        return source.buildUpon()
                .setSampleMimeType(MimeTypes.VIDEO_H265)
                .setCodecs(null)
                .setInitializationData(removeDolbyVisionCsd(source.initializationData))
                .setColorInfo(color)
                .build();
    }

    static String rewriteProfile81(@Nullable String codecs) {
        if (codecs == null || codecs.isBlank()) return codecs;
        return codecs.replaceFirst("(?i)(dvhe|dvh1)\\.07\\.", "$1.08.");
    }

    static List<byte[]> rewriteDolbyVisionCsd(
            @Nullable List<byte[]> initializationData, byte[] dvCsd) {
        List<byte[]> result = initializationData == null
                ? new ArrayList<>() : new ArrayList<>(initializationData);
        // Vendor Dolby Vision decoders commonly expect the original HEVC CSD layout for MKV
        // (usually only csd-0). Only replace an existing DV record; do not synthesize empty
        // csd-1/csd-2 entries when the container did not provide one.
        if (result.size() > 2 && isDolbyVisionCsd(result.get(2))) {
            result.set(2, dvCsd);
        }
        return result;
    }

    static List<byte[]> removeDolbyVisionCsd(
            @Nullable List<byte[]> initializationData) {
        if (initializationData == null || initializationData.isEmpty()) {
            return List.of();
        }
        List<byte[]> result = new ArrayList<>(initializationData.size());
        for (byte[] csd : initializationData) {
            if (!isDolbyVisionCsd(csd)) result.add(csd);
        }
        return result;
    }

    private static int dolbyVisionLevel(@Nullable String codecs) {
        if (codecs == null || codecs.isBlank()) return -1;
        String[] parts = firstCodec(codecs).split("\\.");
        if (parts.length < 3) return -1;
        try {
            int level = Integer.parseInt(parts[2]);
            return level >= 0 && level <= 63 ? level : -1;
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    static boolean isDolbyVisionCsd(@Nullable byte[] csd) {
        if (csd == null || csd.length < 5 || csd[0] != 1) return false;
        int profile = (csd[2] & 0xFF) >> 1;
        int level = ((csd[2] & 0x01) << 5) | ((csd[3] & 0xF8) >> 3);
        if (level <= 0 || level > 63) return false;
        return profile == 4 || profile == 5 || profile == 7
                || profile == 8 || profile == 9 || profile == 10;
    }

    private static String firstCodec(String codecs) {
        int comma = codecs.indexOf(',');
        return comma < 0 ? codecs.trim() : codecs.substring(0, comma).trim();
    }

    private static boolean hasHardwareDecoder(Format format) {
        try {
            String mimeType = format == null || format.sampleMimeType == null
                    ? MimeTypes.VIDEO_DOLBY_VISION : format.sampleMimeType;
            boolean isDolbyVision = MimeTypes.VIDEO_DOLBY_VISION.equals(mimeType);
            if (isDolbyVision && !DolbyVisionCapabilityPolicy.isPlatformDolbyVisionAvailable(
                    Build.VERSION.SDK_INT)) {
                return false;
            }
            boolean profile7 = isProfile7(format);
            boolean profile8 = DolbyVisionCapabilityPolicy.isDolbyVisionProfile8(format);
            List<MediaCodecInfo> infos = MediaCodecSelector.DEFAULT.getDecoderInfos(
                    mimeType, false, false);
            for (MediaCodecInfo info : infos) {
                if (!info.hardwareAccelerated || info.softwareOnly) continue;
                // androidx/media#3486: never treat a non-P7 DV decoder (e.g., P5-only) as P7.
                if (profile7 && !DolbyVisionCapabilityPolicy.advertisesProfileMask(
                        info, DolbyVisionCapabilityPolicy.PROFILE_DVHE_DTB)) {
                    continue;
                }
                if (info.isFormatSupported(App.get(), format)) return true;
            }
            // Guarded hidden DV8 hardware decoder fallback (e.g., Amlogic boxes omitting
            // DolbyVisionProfileDvheSt in profileLevels despite DV display capability).
            if (profile8 && isConvertedP81(format)
                    && DolbyVisionCapabilityPolicy.inspectDisplayDolbyVisionSupport(App.get())
                    == DolbyVisionCapabilityPolicy.DisplaySupport.SUPPORTED) {
                for (MediaCodecInfo info : infos) {
                    if (DolbyVisionCapabilityPolicy.isHiddenDv8HardwareCandidate(info, format)) {
                        return true;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static boolean isConverterAvailable() {
        if (ExoDv5Native.isRpuBridgeAvailable()) return true;
        Boolean known = converterAvailable;
        if (known != null) return known;
        synchronized (DolbyVisionP81ExtractorsFactory.class) {
            known = converterAvailable;
            if (known != null) return known;
            try {
                new HevcFrameTransformer(P81_STRATEGY);
                converterAvailable = true;
            } catch (Throwable error) {
                converterAvailable = false;
                if (SpiderDebug.isEnabled()) {
                    SpiderDebug.log("exo-dv", "DV7 P8.1 converter unavailable error=%s",
                            error.getClass().getSimpleName());
                }
            }
            return converterAvailable;
        }
    }

    @Nullable
    private static DolbyVisionBitstream.RpuConverter defaultP81RpuConverter() {
        if (ExoDv5Native.isRpuBridgeAvailable()) {
            return (data, offset, length) -> {
                byte[] converted = ExoDv5Native.convertRpu(data, offset, length,
                        ExoDv5Native.RPU_CONVERT_MODE_P81_NO_MAPPING);
                return converted != null && ExoDv5Native.inspectRpu(
                        converted, 0, converted.length).guessedProfile() == 8 ? converted : null;
            };
        }
        return new HdrUtilsRpuConverter();
    }

    static DolbyVisionExtractorOutput createExtractorOutput(
            ExtractorOutput delegate,
            @Nullable ExoDolbyVisionPlaybackState playbackState) {
        return new DolbyVisionExtractorOutput(
                delegate,
                playbackState,
                DolbyVisionP81ExtractorsFactory::defaultResolvePlaybackPath,
                null);
    }

    static DolbyVisionExtractorOutput createExtractorOutputForTesting(
            ExtractorOutput delegate,
            @Nullable ExoDolbyVisionPlaybackState playbackState,
            PathResolver pathResolver,
            @Nullable DolbyVisionBitstream.RpuConverter p81Converter) {
        return new DolbyVisionExtractorOutput(
                delegate, playbackState, pathResolver, p81Converter);
    }

    static Extractor wrapExtractorForTesting(
            Extractor delegate,
            @Nullable ExoDolbyVisionPlaybackState playbackState,
            PathResolver pathResolver,
            @Nullable DolbyVisionBitstream.RpuConverter p81Converter) {
        return new DolbyVisionExtractor(delegate, playbackState, pathResolver, p81Converter);
    }

    /** Fallback single-RPU converter backed by ExoplayerHdrUtils when native libdovi.a is absent. */
    private static final class HdrUtilsRpuConverter implements DolbyVisionBitstream.RpuConverter {
        @Nullable private HevcFrameTransformer transformer;
        @Nullable private LibDovi validator;
        private ByteBuffer workBuffer = ByteBuffer.allocateDirect(8192);

        @Nullable
        @Override
        public byte[] convert(byte[] data, int offset, int length) {
            try {
                if (length < 3 || length > ExoDv5Native.MAX_RPU_NAL_BYTES) return null;
                if (transformer == null) transformer = new HevcFrameTransformer(P81_STRATEGY);
                int needed = length + 4 + 2048;
                if (workBuffer.capacity() < needed) {
                    workBuffer = ByteBuffer.allocateDirect(Math.max(needed, workBuffer.capacity() * 2));
                }
                workBuffer.clear();
                workBuffer.put((byte) 0).put((byte) 0).put((byte) 0).put((byte) 1);
                // Normalize nuh_layer_id to 0 before ExoplayerHdrUtils parses UNSPEC62.
                if (length >= 2 && DolbyVisionBitstream.nalType(data[offset]) == DolbyVisionBitstream.NAL_UNSPEC62) {
                    int temporalId = data[offset + 1] & 0x07;
                    workBuffer.put((byte) 0x7C);
                    workBuffer.put(temporalId == 0 ? (byte) 0x01 : (byte) temporalId);
                    if (length > 2) workBuffer.put(data, offset + 2, length - 2);
                } else {
                    workBuffer.put(data, offset, length);
                }
                int inLen = length + 4;
                workBuffer.limit(inLen).position(0);
                int outLen = transformer.transformFrame(workBuffer, inLen);
                if (outLen <= 4 || outLen > workBuffer.capacity()) return null;
                if (validator == null) validator = new LibDovi();
                workBuffer.limit(outLen).position(0);
                FrameInfo info = validator.getFrameInfo(workBuffer, outLen);
                if (info == null || info.getDoviProfile() != 8) return null;
                byte[] out = new byte[outLen];
                workBuffer.limit(outLen).position(0);
                workBuffer.get(out, 0, outLen);
                int[] rpu = DolbyVisionBitstream.findLastRpuPayloadRange(out, outLen);
                if (rpu == null || rpu[1] - rpu[0] < 3) return null;
                return Arrays.copyOfRange(out, rpu[0], rpu[1]);
            } catch (Throwable ignored) {
                return null;
            }
        }
    }

    private static final class DolbyVisionExtractor implements Extractor {

        private final Extractor delegate;
        @Nullable private final ExoDolbyVisionPlaybackState playbackState;
        private final PathResolver pathResolver;
        @Nullable private final DolbyVisionBitstream.RpuConverter customP81Converter;
        private final boolean mp4Delegate;
        @Nullable private DolbyVisionExtractorOutput extractorOutput;
        @Nullable private Mp4DolbyVisionBoxSniffer mp4BoxSniffer;

        DolbyVisionExtractor(
                Extractor delegate,
                @Nullable ExoDolbyVisionPlaybackState playbackState) {
            this(delegate, playbackState, DolbyVisionP81ExtractorsFactory::defaultResolvePlaybackPath, null);
        }

        DolbyVisionExtractor(
                Extractor delegate,
                @Nullable ExoDolbyVisionPlaybackState playbackState,
                PathResolver pathResolver,
                @Nullable DolbyVisionBitstream.RpuConverter customP81Converter) {
            this.delegate = delegate;
            this.playbackState = playbackState;
            this.pathResolver = pathResolver;
            this.customP81Converter = customP81Converter;
            Extractor underlying = delegate.getUnderlyingImplementation();
            this.mp4Delegate = underlying instanceof Mp4Extractor
                    || underlying instanceof FragmentedMp4Extractor;
        }

        @Override
        public boolean sniff(ExtractorInput input) throws IOException {
            return delegate.sniff(input);
        }

        @Override
        public void init(ExtractorOutput output) {
            extractorOutput = new DolbyVisionExtractorOutput(
                    output, playbackState, pathResolver, customP81Converter);
            if (mp4Delegate) {
                mp4BoxSniffer = new Mp4DolbyVisionBoxSniffer();
                extractorOutput.setMp4BoxSniffer(mp4BoxSniffer);
            } else {
                mp4BoxSniffer = null;
            }
            delegate.init(extractorOutput);
        }

        @Override
        public int read(ExtractorInput input, PositionHolder seekPosition)
                throws IOException {
            ExtractorInput activeInput = (mp4BoxSniffer != null && extractorOutput != null
                    && !extractorOutput.isTracksResolved())
                    ? mp4BoxSniffer.wrap(input) : input;
            int result = delegate.read(activeInput, seekPosition);
            if (result == Extractor.RESULT_END_OF_INPUT && extractorOutput != null) {
                extractorOutput.onEndOfInput();
            }
            return result;
        }

        @Override
        public void seek(long position, long timeUs) {
            if (extractorOutput != null) extractorOutput.onSeek();
            delegate.seek(position, timeUs);
        }

        @Override
        public void release() {
            if (extractorOutput != null) extractorOutput.onSeek();
            delegate.release();
        }

        @Override
        public Extractor getUnderlyingImplementation() {
            return delegate.getUnderlyingImplementation();
        }
    }

    /**
     * Coordinates single-track and Dual-Track Dual-Layer (DTDL) video outputs across MP4/fMP4,
     * Matroska, M2TS/TS, and HLS chunk extractors.
     */
    static final class DolbyVisionExtractorOutput implements ExtractorOutput {

        private final ExtractorOutput delegate;
        @Nullable private final ExoDolbyVisionPlaybackState playbackState;
        private final PathResolver pathResolver;
        @Nullable private final DolbyVisionBitstream.RpuConverter customP81Converter;
        private final List<VideoTrackSlot> videoSlots = new ArrayList<>(2);
        private final List<DolbyVisionTrackOutput> trackOutputs = new ArrayList<>(2);

        private boolean endTracksCalled;
        private boolean endTracksForwarded;
        private boolean tracksResolved;
        @Nullable private DolbyVisionDualLayerJoiner activeJoiner;
        @Nullable private Mp4DolbyVisionBoxSniffer mp4BoxSniffer;

        void setMp4BoxSniffer(@Nullable Mp4DolbyVisionBoxSniffer sniffer) {
            this.mp4BoxSniffer = sniffer;
        }

        boolean isTracksResolved() {
            return tracksResolved;
        }

        DolbyVisionExtractorOutput(
                ExtractorOutput delegate,
                @Nullable ExoDolbyVisionPlaybackState playbackState,
                PathResolver pathResolver,
                @Nullable DolbyVisionBitstream.RpuConverter customP81Converter) {
            this.delegate = delegate;
            this.playbackState = playbackState;
            this.pathResolver = pathResolver;
            this.customP81Converter = customP81Converter;
        }

        @Override
        public TrackOutput track(int id, int type) {
            if (type != C.TRACK_TYPE_VIDEO) {
                return delegate.track(id, type);
            }
            // Repeated track(id, type) must resolve to the same sink, including the hidden EL.
            for (VideoTrackSlot existing : videoSlots) {
                if (existing.trackId == id) return existing;
            }
            VideoTrackSlot slot = new VideoTrackSlot(id);
            videoSlots.add(slot);
            if (tracksResolved) bindSingleTrack(slot);
            return slot;
        }

        @Override
        public void endTracks() {
            endTracksCalled = true;
            if (tracksResolved) {
                forwardEndTracksOnce();
                return;
            }
            if (allVideoSlotsFormatted()) {
                resolveVideoTracks();
                forwardEndTracksOnce();
            }
            // For TS/M2TS extractors that call endTracks() before H265Reader parses SPS/PPS,
            // wait until both video slots report Format (or deferred sample cap fires).
        }

        @Override
        public void seekMap(SeekMap seekMap) {
            delegate.seekMap(seekMap);
        }

        void onSeek() {
            if (activeJoiner != null) activeJoiner.onSeek();
            for (VideoTrackSlot slot : videoSlots) slot.clearDeferredSamples();
            for (DolbyVisionTrackOutput output : trackOutputs) output.resetForSeek();
        }

        void onEndOfInput() {
            if (!tracksResolved) {
                resolveVideoTracks();
                if (endTracksCalled) forwardEndTracksOnce();
            }
            onSegmentEnd();
        }

        void onSegmentEnd() {
            if (activeJoiner != null) activeJoiner.flush();
        }

        private boolean allVideoSlotsFormatted() {
            for (VideoTrackSlot slot : videoSlots) {
                if (slot.pendingFormat == null) return false;
            }
            return true;
        }

        private void onSlotFormatted() {
            if (tracksResolved) return;
            if (endTracksCalled && allVideoSlotsFormatted()) {
                resolveVideoTracks();
                forwardEndTracksOnce();
            }
        }

        private void bindRemainingTracks() {
            if (tracksResolved) return;
            resolveVideoTracks();
            if (endTracksCalled) forwardEndTracksOnce();
        }

        private void forwardEndTracksOnce() {
            if (!endTracksForwarded) {
                endTracksForwarded = true;
                delegate.endTracks();
            }
        }

        private void resolveVideoTracks() {
            if (tracksResolved) return;
            tracksResolved = true;

            // Do not guess when multiple angles or alternate video renditions are present.
            int blIndex = -1;
            int elIndex = -1;
            Format firstFormat = videoSlots.size() == 2 ? videoSlots.get(0).pendingFormat : null;
            Format secondFormat = videoSlots.size() == 2 ? videoSlots.get(1).pendingFormat : null;
            byte[] firstDvConfig = mp4BoxSniffer != null ? mp4BoxSniffer.getDvConfig(firstFormat) : null;
            byte[] secondDvConfig = mp4BoxSniffer != null ? mp4BoxSniffer.getDvConfig(secondFormat) : null;
            if (videoSlots.size() == 2 && DolbyVisionDualLayerJoiner.isDualLayerPair(
                    firstFormat, secondFormat, firstDvConfig, secondDvConfig)) {
                blIndex = DolbyVisionDualLayerJoiner.isHevcBaseLayer(videoSlots.get(0).pendingFormat) ? 0 : 1;
                elIndex = 1 - blIndex;
                VideoTrackSlot blSlot = videoSlots.get(blIndex);
                VideoTrackSlot elSlot = videoSlots.get(elIndex);
                Format blFormat = blSlot.pendingFormat;
                Format elFormat = elSlot.pendingFormat;
                Format mergedSource = DolbyVisionDualLayerJoiner.synthesizeMergedSourceFormat(
                        blFormat, elFormat);
                boolean fallbackRequested = playbackState != null
                        && playbackState.isHdr10FallbackRequested();
                PlaybackPath path = pathResolver.resolve(mergedSource, fallbackRequested);
                if (path == PlaybackPath.UNSUPPORTED) {
                    // Only degrade to HDR10 when the base layer is backward-compatible HEVC.
                    if (DolbyVisionCapabilityPolicy.isBackwardCompatibleProfile7(mergedSource)) {
                        path = PlaybackPath.HDR10;
                    } else {
                        throw new IllegalStateException(
                                "DV7 DTDL has no supported hardware DV decoder and base layer is not backward-compatible");
                    }
                }
                TrackOutput downstream = delegate.track(blSlot.trackId, C.TRACK_TYPE_VIDEO);
                Format outputFormat;
                DolbyVisionDualLayerJoiner.Mode joinMode;
                if (path == PlaybackPath.NATIVE) {
                    outputFormat = mergedSource;
                    joinMode = DolbyVisionDualLayerJoiner.Mode.NATIVE_STDL_P7;
                    if (playbackState != null) {
                        playbackState.activateNative(mergedSource, outputFormat, false, "");
                    }
                } else if (path == PlaybackPath.P81) {
                    outputFormat = asProfile81(mergedSource);
                    joinMode = DolbyVisionDualLayerJoiner.Mode.CONVERT_P81;
                    if (playbackState != null) {
                        playbackState.activateP81(mergedSource, outputFormat, false, "");
                    }
                } else {
                    outputFormat = asHdr10Fallback(mergedSource);
                    joinMode = DolbyVisionDualLayerJoiner.Mode.HDR10_BASE_ONLY;
                    if (playbackState != null) {
                        playbackState.requestHdr10Fallback();
                        playbackState.activate(mergedSource, outputFormat, false, "");
                    }
                }
                downstream.format(outputFormat);
                DolbyVisionBitstream.RpuConverter converter = joinMode
                        == DolbyVisionDualLayerJoiner.Mode.CONVERT_P81
                        ? (customP81Converter != null
                                ? customP81Converter : defaultP81RpuConverter())
                        : null;
                DolbyVisionDualLayerJoiner.RpuInspector inspector = playbackState == null
                        ? null
                        : (data, offset, length) -> {
                            ExoDv5Native.RpuInfo info = ExoDv5Native.inspectRpu(data, offset, length);
                            // A pair has now actually been emitted, not merely announced by the container.
                            playbackState.onPairedRpu(mergedSource, info.elLabel());
                        };
                activeJoiner = new DolbyVisionDualLayerJoiner(
                        downstream, joinMode, converter, inspector);
                if (joinMode == DolbyVisionDualLayerJoiner.Mode.NATIVE_STDL_P7) {
                    activeJoiner.setElInitializationData(elFormat.initializationData);
                }
                if (SpiderDebug.isEnabled()) {
                    SpiderDebug.log("exo-dv", "DTDL joiner active mode=%s bl=%dx%d el=%s out=%s",
                            joinMode, blFormat.width, blFormat.height,
                            elFormat.codecs, outputFormat.codecs);
                }
                blSlot.bind(activeJoiner.blTrackOutput(), false);
                elSlot.bind(activeJoiner.elTrackOutput(), false);
            }

            for (int i = 0; i < videoSlots.size(); i++) {
                if (i == blIndex || i == elIndex) continue;
                bindSingleTrack(videoSlots.get(i));
            }
        }

        private void bindSingleTrack(VideoTrackSlot slot) {
            DolbyVisionTrackOutput downstream = new DolbyVisionTrackOutput(
                    delegate.track(slot.trackId, C.TRACK_TYPE_VIDEO), playbackState,
                    pathResolver, customP81Converter);
            trackOutputs.add(downstream);
            slot.bind(downstream, true);
        }

        private static final class DeferredSample {
            final long timeUs;
            final int flags;
            final byte[] data;
            @Nullable final TrackOutput.CryptoData cryptoData;

            DeferredSample(
                    long timeUs,
                    int flags,
                    byte[] data,
                    @Nullable TrackOutput.CryptoData cryptoData) {
                this.timeUs = timeUs;
                this.flags = flags;
                this.data = data;
                this.cryptoData = cryptoData;
            }
        }

        private final class VideoTrackSlot implements TrackOutput {
            final int trackId;
            @Nullable TrackOutput bound;
            @Nullable Format pendingFormat;
            boolean hasDurationUs;
            long durationUs;
            private final byte[] scratch = new byte[16 * 1024];
            private byte[] pendingBytes = new byte[0];
            private int pendingPos;
            private int deferredBytes;
            @Nullable private List<DeferredSample> deferredSamples;

            VideoTrackSlot(int trackId) {
                this.trackId = trackId;
            }

            void bind(TrackOutput target, boolean replayFormat) {
                this.bound = target;
                if (hasDurationUs) target.durationUs(durationUs);
                if (replayFormat && pendingFormat != null) {
                    target.format(pendingFormat);
                }
                if (deferredSamples != null && !deferredSamples.isEmpty()) {
                    ParsableByteArray replay = new ParsableByteArray();
                    for (DeferredSample sample : deferredSamples) {
                        replay.reset(sample.data, sample.data.length);
                        target.sampleData(replay, sample.data.length, SAMPLE_DATA_PART_MAIN);
                        target.sampleMetadata(
                                sample.timeUs, sample.flags, sample.data.length, 0,
                                sample.cryptoData);
                    }
                    deferredSamples.clear();
                }
                if (pendingPos > 0) {
                    ParsableByteArray carry = new ParsableByteArray(pendingBytes, pendingPos);
                    target.sampleData(carry, pendingPos, SAMPLE_DATA_PART_MAIN);
                    pendingPos = 0;
                }
                pendingBytes = new byte[0];
            }

            void clearDeferredSamples() {
                if (deferredSamples != null) deferredSamples.clear();
                deferredBytes = 0;
                pendingPos = 0;
            }

            @Override
            public void durationUs(long durationUs) {
                if (bound != null) {
                    bound.durationUs(durationUs);
                    return;
                }
                this.hasDurationUs = true;
                this.durationUs = durationUs;
            }

            @Override
            public void format(Format format) {
                if (bound != null) {
                    bound.format(format);
                    return;
                }
                this.pendingFormat = format;
                onSlotFormatted();
            }

            private void bindIfRequired(int length, int part) {
                // Encryption and supplemental bytes have their own downstream framing. Never
                // flatten them into Annex-B, or defer unbounded bytes while waiting for another PID.
                if (bound == null && (part != SAMPLE_DATA_PART_MAIN
                        || length > DolbyVisionDualLayerJoiner.DEFAULT_MAX_BUFFERED_BYTES
                                - deferredBytes - pendingPos)) {
                    bindRemainingTracks();
                }
            }

            @Override
            public int sampleData(
                    DataReader input, int length, boolean allowEndOfInput, int sampleDataPart)
                    throws IOException {
                bindIfRequired(length, sampleDataPart);
                if (bound != null) {
                    return bound.sampleData(input, length, allowEndOfInput, sampleDataPart);
                }
                int read = input.read(scratch, 0, Math.min(scratch.length, length));
                if (read == C.RESULT_END_OF_INPUT) {
                    if (allowEndOfInput) return C.RESULT_END_OF_INPUT;
                    throw new EOFException();
                }
                if (read > 0) appendPending(scratch, 0, read);
                return read;
            }

            @Override
            public void sampleData(ParsableByteArray data, int length, int sampleDataPart) {
                bindIfRequired(length, sampleDataPart);
                if (bound != null) {
                    bound.sampleData(data, length, sampleDataPart);
                    return;
                }
                appendPending(data.getData(), data.getPosition(), length);
                data.skipBytes(length);
            }

            @Override
            public void sampleMetadata(
                    long timeUs, int flags, int size, int offset, @Nullable CryptoData cryptoData) {
                if (bound != null) {
                    bound.sampleMetadata(timeUs, flags, size, offset, cryptoData);
                    return;
                }
                int carry = Math.max(0, Math.min(offset, pendingPos));
                int end = pendingPos - carry;
                byte[] sample = Arrays.copyOfRange(pendingBytes, Math.max(0, end - size), end);
                if (carry > 0) {
                    System.arraycopy(pendingBytes, end, pendingBytes, 0, carry);
                }
                pendingPos = carry;
                if (deferredSamples == null) deferredSamples = new ArrayList<>(4);
                deferredSamples.add(new DeferredSample(timeUs, flags, sample, cryptoData));
                deferredBytes += sample.length;
                if (deferredSamples.size() >= MAX_DEFERRED_SLOT_SAMPLES) {
                    bindRemainingTracks();
                }
            }

            private void appendPending(byte[] src, int offset, int length) {
                int needed = pendingPos + length;
                if (needed > pendingBytes.length) {
                    pendingBytes = Arrays.copyOf(
                            pendingBytes, Math.max(needed, Math.max(4096, pendingBytes.length * 2)));
                }
                System.arraycopy(src, offset, pendingBytes, pendingPos, length);
                pendingPos += length;
            }
        }
    }

    private static final class DolbyVisionTrackOutput implements TrackOutput {

        private final TrackOutput delegate;
        private final ParsableByteArray outputData = new ParsableByteArray();
        @Nullable private final ExoDolbyVisionPlaybackState playbackState;
        private final PathResolver pathResolver;
        @Nullable private final DolbyVisionBitstream.RpuConverter customP81Converter;
        private final DolbyVisionBitstream.Buffer bitstreamBuffer =
                new DolbyVisionBitstream.Buffer(64 * 1024);

        private ByteBuffer pending = ByteBuffer.allocateDirect(64 * 1024);
        private byte[] inputScratch = new byte[16 * 1024];
        private byte[] outputScratch = new byte[64 * 1024];
        @Nullable private HevcFrameTransformer transformer;
        @Nullable private LibDovi validator;
        @Nullable private Format sourceFormat;
        private boolean converting;
        private boolean nativeP7Sanitizing;
        private boolean hdr10Fallback;
        private boolean formatDispatched;
        private boolean rpuInspected;
        private long sampleCount;
        private long lastDiagnosticLogMs;

        DolbyVisionTrackOutput(
                TrackOutput delegate,
                @Nullable ExoDolbyVisionPlaybackState playbackState,
                PathResolver pathResolver,
                @Nullable DolbyVisionBitstream.RpuConverter customP81Converter) {
            this.delegate = delegate;
            this.playbackState = playbackState;
            this.pathResolver = pathResolver;
            this.customP81Converter = customP81Converter;
        }

        @Override
        public void durationUs(long durationUs) {
            delegate.durationUs(durationUs);
        }

        @Override
        public void format(Format format) {
            boolean fallbackRequested = playbackState != null
                    && playbackState.isHdr10FallbackRequested()
                    && isProfile7(format);
            boolean encrypted = format.drmInitData != null || format.cryptoType != C.CRYPTO_TYPE_NONE;
            PlaybackPath path = encrypted ? PlaybackPath.NATIVE
                    : pathResolver.resolve(format, fallbackRequested);
            if (path == PlaybackPath.UNSUPPORTED) {
                if (SpiderDebug.isEnabled()) {
                    SpiderDebug.log("exo-dv", "DV7 unsupported: no hardware DV/P8.1/HDR10 decoder");
                }
                throw new IllegalStateException(
                        "DV7 has no supported hardware DV, P8.1, or HDR10 decoder");
            }
            if (path == PlaybackPath.HDR10 && playbackState != null) {
                playbackState.requestHdr10Fallback();
            }
            converting = requiresAccessUnitTransformation(path);
            hdr10Fallback = path == PlaybackPath.HDR10;
            nativeP7Sanitizing = path == PlaybackPath.NATIVE
                    && isProfile7(format) && !encrypted;
            sourceFormat = format;
            rpuInspected = false;
            if (converting && playbackState != null) {
                playbackState.activateP81(format, asProfile81(format));
            } else if (nativeP7Sanitizing && playbackState != null) {
                playbackState.activateNative(format, format, false, "");
            }
            // HDR10 fallback changes only the decoder-visible format. Preserve the
            // original DV7 access units because affected vendor HEVC decoders fail to
            // produce a first frame after RPU/type-63 NAL units are stripped.
            formatDispatched = !(converting || hdr10Fallback);
            sampleCount = 0;
            lastDiagnosticLogMs = 0;
            pending.clear();
            transformer = converting && customP81Converter == null && !ExoDv5Native.isRpuBridgeAvailable()
                    ? new HevcFrameTransformer(P81_STRATEGY) : null;
            if (hdr10Fallback) dispatchFormatIfNeeded();
            else if (!converting) delegate.format(format);
        }

        private boolean buffersMainSamples() {
            return converting || nativeP7Sanitizing;
        }

        void resetForSeek() {
            pending.clear();
            if (transformer != null) transformer.clearContext();
        }

        @Override
        public int sampleData(
                DataReader input,
                int length,
                boolean allowEndOfInput,
                int sampleDataPart) throws IOException {
            if (!buffersMainSamples()
                    || sampleDataPart != SAMPLE_DATA_PART_MAIN) {
                return delegate.sampleData(
                        input, length, allowEndOfInput, sampleDataPart);
            }
            inputScratch = ensureCapacity(inputScratch, length);
            int read = input.read(inputScratch, 0, length);
            if (read == C.RESULT_END_OF_INPUT) {
                if (allowEndOfInput) return C.RESULT_END_OF_INPUT;
                throw new EOFException();
            }
            if (read > 0) {
                pending = ensureCapacity(pending, pending.position() + read);
                pending.put(inputScratch, 0, read);
            }
            return read;
        }

        @Override
        public void sampleData(
                ParsableByteArray data, int length, int sampleDataPart) {
            if (!buffersMainSamples()
                    || sampleDataPart != SAMPLE_DATA_PART_MAIN) {
                delegate.sampleData(data, length, sampleDataPart);
                return;
            }
            pending = ensureCapacity(pending, pending.position() + length);
            pending.put(data.getData(), data.getPosition(), length);
            data.skipBytes(length);
        }

        @Override
        public void sampleMetadata(
                long timeUs,
                int flags,
                int size,
                int offset,
                @Nullable CryptoData cryptoData) {
            if (!buffersMainSamples() || pending.position() == 0) {
                dispatchFormatIfNeeded();
                delegate.sampleMetadata(
                        timeUs, flags, size, offset, cryptoData);
                return;
            }

            int pendingLength = pending.position();
            int carrySize = Math.max(0, Math.min(offset, pendingLength));
            int sampleEnd = pendingLength - carrySize;
            int sampleLength = Math.min(size, sampleEnd);
            byte[] carry = carrySize == 0 ? null : new byte[carrySize];
            if (carry != null) {
                pending.limit(pendingLength).position(sampleEnd);
                pending.get(carry);
            }

            outputScratch = ensureCapacity(outputScratch, sampleLength);
            pending.limit(sampleEnd).position(sampleEnd - sampleLength);
            pending.get(outputScratch, 0, sampleLength);

            boolean encrypted = cryptoData != null || (flags & C.BUFFER_FLAG_ENCRYPTED) != 0;
            if (encrypted && converting) {
                throw new IllegalStateException("Encrypted DV7 sample on a clear P8.1 conversion path");
            }
            if (encrypted) {
                outputData.reset(outputScratch, sampleLength);
                delegate.sampleData(outputData, sampleLength, SAMPLE_DATA_PART_MAIN);
                delegate.sampleMetadata(timeUs, flags, sampleLength, 0, cryptoData);
                pending.clear();
                if (carry != null) pending.put(carry);
                return;
            }

            inspectFirstRpuIfNeeded(outputScratch, sampleLength);

            if (nativeP7Sanitizing) {
                int outLen = sampleLength;
                byte[] outBuf = outputScratch;
                if (needsNativeP7Sanitize(outputScratch, sampleLength)) {
                    outLen = DolbyVisionBitstream.sanitizeNativeP7AccessUnit(
                            outputScratch, sampleLength, bitstreamBuffer);
                    outBuf = bitstreamBuffer.data;
                }
                outputData.reset(outBuf, outLen);
                delegate.sampleData(outputData, outLen, SAMPLE_DATA_PART_MAIN);
                delegate.sampleMetadata(timeUs, flags, outLen, 0, cryptoData);
                pending.clear();
                if (carry != null) pending.put(carry);
                return;
            }

            // Path == P81: prefer fast single-RPU native libdovi conversion (zero full-frame JNI copy).
            boolean inspectFrameStats = com.github.catvod.crawler.DebugLogStore.isVerbose()
                    && (sampleCount < 3 || (sampleCount + 1) % 600 == 0);
            NalStats sourceStats = inspectFrameStats
                    ? inspectNalus(outputScratch, sampleLength) : null;
            int outputLength;
            byte[] finalOutput;
            boolean invalidP81 = false;
            DolbyVisionBitstream.RpuConverter fastConverter = resolveFastRpuConverter();
            if (fastConverter != null) {
                outputLength = DolbyVisionBitstream.rewriteAccessUnitForP81(
                        outputScratch, sampleLength, fastConverter, bitstreamBuffer);
                if (outputLength < 0) {
                    invalidP81 = true;
                    outputLength = sampleLength;
                    finalOutput = outputScratch;
                } else {
                    finalOutput = bitstreamBuffer.data;
                    invalidP81 = isInvalidP81FrameFast(finalOutput, outputLength);
                }
            } else {
                pending = ensureCapacityWithBytes(pending, outputScratch, sampleLength,
                        sampleLength + TRANSFORM_GROWTH_BYTES);
                outputLength = sampleLength;
                if (transformer == null) transformer = new HevcFrameTransformer(P81_STRATEGY);
                if (sampleLength > 0) {
                    try {
                        pending.limit(sampleLength).position(0);
                        outputLength = transformer.transformFrame(
                                pending, sampleLength);
                    } catch (Throwable error) {
                        invalidP81 = true;
                        outputLength = sampleLength;
                        if (SpiderDebug.isEnabled()) {
                            SpiderDebug.log("exo-dv", "DV7 P8.1 conversion failed; "
                                    + "aborting the locked P8.1 session error=%s",
                                    error.getClass().getSimpleName());
                        }
                    }
                }
                outputScratch = ensureCapacity(outputScratch, outputLength);
                if (!invalidP81) {
                    pending.limit(outputLength).position(0);
                    pending.get(outputScratch, 0, outputLength);
                }
                outputLength = stripProfile81Nalus(outputScratch, outputLength);
                outputLength = DolbyVisionBitstream.sanitizeNativeP7AccessUnit(
                        outputScratch, outputLength, bitstreamBuffer);
                finalOutput = bitstreamBuffer.data;
                if (!invalidP81) {
                    invalidP81 = isInvalidP81Frame(finalOutput, outputLength);
                }
            }

            if (invalidP81) {
                logAuStats(sourceStats, null,
                        inspectNalus(finalOutput, outputLength), "invalid");
                throw new IllegalStateException(
                        "DV7 P8.1 conversion produced an invalid access unit");
            }
            dispatchFormatIfNeeded();
            boolean strippedExtraNalus = outputLength < pendingLength - carrySize;
            if (inspectFrameStats || (SpiderDebug.isEnabled() && strippedExtraNalus)) {
                logAuStats(sourceStats, null,
                        inspectNalus(finalOutput, outputLength), "P8.1");
            } else {
                sampleCount++;
            }
            outputData.reset(finalOutput, outputLength);
            delegate.sampleData(
                    outputData, outputLength, SAMPLE_DATA_PART_MAIN);
            delegate.sampleMetadata(
                    timeUs, flags, outputLength, 0, cryptoData);

            pending.clear();
            if (carry != null) pending.put(carry);
        }

        @Nullable
        private DolbyVisionBitstream.RpuConverter resolveFastRpuConverter() {
            if (customP81Converter != null) return customP81Converter;
            if (ExoDv5Native.isRpuBridgeAvailable()) {
                return (data, offset, length) -> ExoDv5Native.convertRpu(
                        data, offset, length, ExoDv5Native.RPU_CONVERT_MODE_P81_NO_MAPPING);
            }
            return null;
        }

        private void inspectFirstRpuIfNeeded(byte[] data, int length) {
            if (rpuInspected || playbackState == null || !ExoDv5Native.isRpuBridgeAvailable()) return;
            int[] rpu = DolbyVisionBitstream.findLastRpuPayloadRange(data, length);
            if (rpu == null) return;
            rpuInspected = true;
            ExoDv5Native.RpuInfo info = ExoDv5Native.inspectRpu(data, rpu[0], rpu[1] - rpu[0]);
            if (!info.elLabel().isEmpty()) {
                playbackState.updateRpuElType(info.elLabel());
            }
        }

        private void dispatchFormatIfNeeded() {
            if (sourceFormat == null) return;
            if (formatDispatched) return;
            Format output = hdr10Fallback
                    ? asHdr10Fallback(sourceFormat) : asProfile81(sourceFormat);
            delegate.format(output);
            formatDispatched = true;
            if (playbackState != null) {
                String elLabel = playbackState.snapshot().rpuElType();
                if (hdr10Fallback) playbackState.activate(sourceFormat, output, false, elLabel);
                else playbackState.activateP81(sourceFormat, output, false, elLabel);
            }
        }

        private boolean isInvalidP81FrameFast(byte[] output, int length) {
            if (!containsVclNal(output, length)) return false;
            int[] rpu = DolbyVisionBitstream.findLastRpuPayloadRange(output, length);
            if (rpu == null) return true;
            if (customP81Converter != null) return false;
            if (ExoDv5Native.isRpuBridgeAvailable()) {
                ExoDv5Native.RpuInfo info = ExoDv5Native.inspectRpu(
                        output, rpu[0], rpu[1] - rpu[0]);
                return info.guessedProfile() != 8;
            }
            return isInvalidP81Frame(output, length);
        }

        private boolean isInvalidP81Frame(byte[] output, int length) {
            // Parameter-set-only access units do not require dynamic metadata.
            // Every access unit containing a decoded picture must carry a valid
            // P8 RPU, otherwise a vendor decoder may output its HDR10 base layer.
            if (!containsVclNal(output, length)) return false;
            if (!containsNalType(output, length, 62)) return true;
            try {
                if (validator == null) validator = new LibDovi();
                pending = ensureCapacityWithBytes(pending, output, length, length);
                pending.limit(length).position(0);
                FrameInfo info = validator.getFrameInfo(pending, length);
                return info == null || info.getDoviProfile() != 8;
            } catch (Throwable error) {
                return true;
            }
        }

        private void logAuStats(
                @Nullable NalStats source,
                @Nullable NalStats transformed,
                NalStats output,
                String mode) {
            if (!SpiderDebug.isEnabled()) return;
            sampleCount++;
            long now = SystemClock.elapsedRealtime();
            boolean anomalousRpuCount = (source != null && source.rpuCount > 1)
                    || (transformed != null && transformed.rpuCount > 1)
                    || output.rpuCount > 1;
            boolean periodic = sampleCount <= 3 || sampleCount % 600 == 0;
            if (!periodic && !"invalid".equals(mode)
                    && (!anomalousRpuCount || now - lastDiagnosticLogMs < 5000)) return;
            lastDiagnosticLogMs = now;
            SpiderDebug.log("exo-dv", "AU sample=%d source=%s transformed=%s output=%s "
                            + "locked=%s",
                    sampleCount, source, transformed, output, mode);
        }

        private static ByteBuffer ensureCapacity(
                ByteBuffer current, int requiredCapacity) {
            if (current.capacity() >= requiredCapacity) return current;
            int capacity = current.capacity();
            while (capacity < requiredCapacity) capacity *= 2;
            ByteBuffer expanded = ByteBuffer.allocateDirect(capacity);
            current.flip();
            expanded.put(current);
            return expanded;
        }

        private static ByteBuffer ensureCapacityWithBytes(
                ByteBuffer current, byte[] source, int length, int requiredCapacity) {
            if (current.capacity() >= requiredCapacity) {
                current.clear();
                if (length > 0) current.put(source, 0, length);
                return current;
            }
            int capacity = current.capacity();
            while (capacity < requiredCapacity) capacity *= 2;
            ByteBuffer expanded = ByteBuffer.allocateDirect(capacity);
            if (length > 0) expanded.put(source, 0, length);
            return expanded;
        }

        private static byte[] ensureCapacity(
                byte[] current, int requiredCapacity) {
            if (current.length >= requiredCapacity) return current;
            int capacity = current.length;
            while (capacity < requiredCapacity) capacity *= 2;
            return new byte[capacity];
        }
    }

    static boolean needsNativeP7Sanitize(byte[] data, int length) {
        int start = findStartCode(data, 0, length);
        int rpuCount = 0;
        int lastNalType = -1;
        while (start >= 0 && start < length) {
            int scLen = data[start + 2] == 1 ? 3 : 4;
            int payload = start + scLen;
            int next = findStartCode(data, payload + 2, length);
            int end = next < 0 ? length : next;
            if (payload + 1 < end) {
                int type = DolbyVisionBitstream.nalType(data[payload]);
                lastNalType = type;
                if (type == DolbyVisionBitstream.NAL_UNSPEC62) {
                    rpuCount++;
                    if (scLen != 4 || rpuCount > 1
                            || DolbyVisionBitstream.nuhLayerId(data[payload], data[payload + 1]) != 0
                            || (data[payload + 1] & 0x07) == 0) {
                        return true;
                    }
                } else if (type == DolbyVisionBitstream.NAL_UNSPEC63) {
                    if (scLen != 4) return true;
                } else if (DolbyVisionBitstream.isHdr10PlusSei(data, payload, end)) {
                    return true;
                }
            }
            start = next;
        }
        // Ensure RPU appears last if present.
        return rpuCount == 1 && lastNalType != DolbyVisionBitstream.NAL_UNSPEC62;
    }

    static int stripEnhancementLayerNalus(byte[] data, int length) {
        return stripNalus(data, length, false, false, false);
    }

    static int stripProfile81Nalus(byte[] data, int length) {
        return stripNalus(data, length, false, true, true);
    }

    static int stripDolbyVisionNalus(byte[] data, int length) {
        return stripNalus(data, length, true, true, false);
    }

    private static int stripNalus(
            byte[] data,
            int length,
            boolean stripRpu,
            boolean stripHdr10Plus,
            boolean keepOnlyLastRpu) {
        int firstStart = findStartCode(data, 0, length);
        if (firstStart < 0) return length;
        int lastRpuStart = keepOnlyLastRpu ? findLastNalStart(data, length, 62) : -1;
        int writeOffset = 0;
        if (firstStart > 0) {
            System.arraycopy(data, 0, data, 0, firstStart);
            writeOffset = firstStart;
        }
        int start = firstStart;
        DolbyVisionBitstream.Buffer seiFiltered = null;
        while (start >= 0 && start < length) {
            int startCodeLength = data[start + 2] == 1 ? 3 : 4;
            int payload = start + startCodeLength;
            int next = findStartCode(data, payload + 2, length);
            int end = next < 0 ? length : next;
            boolean enhancementLayer = false;
            boolean seiUnit = false;
            if (payload + 1 < end) {
                int firstHeader = data[payload] & 0xFF;
                int secondHeader = data[payload + 1] & 0xFF;
                int nalType = (firstHeader & 0x7E) >> 1;
                int layerId = ((firstHeader & 0x01) << 5)
                        | ((secondHeader >> 3) & 0x1F);
                enhancementLayer = nalType == 63 || layerId > 0
                        || (stripRpu && nalType == 62)
                        || (keepOnlyLastRpu && nalType == 62
                        && lastRpuStart >= 0 && start != lastRpuStart);
                seiUnit = stripHdr10Plus && !enhancementLayer
                        && (nalType == DolbyVisionBitstream.NAL_PREFIX_SEI
                        || nalType == DolbyVisionBitstream.NAL_SUFFIX_SEI);
            }
            if (seiUnit) {
                if (seiFiltered == null) seiFiltered = new DolbyVisionBitstream.Buffer(256);
                seiFiltered.reset();
                if (DolbyVisionBitstream.filterSei(seiFiltered, data, start, payload, end)
                        && seiFiltered.length <= end - writeOffset) {
                    System.arraycopy(seiFiltered.data, 0, data, writeOffset, seiFiltered.length);
                    writeOffset += seiFiltered.length;
                    start = next;
                    continue;
                }
            }
            if (!enhancementLayer) {
                int nalLength = end - start;
                if (writeOffset != start) {
                    System.arraycopy(data, start, data, writeOffset, nalLength);
                }
                writeOffset += nalLength;
            }
            start = next;
        }
        return writeOffset;
    }

    private static int findStartCode(byte[] data, int from, int limit) {
        return DolbyVisionBitstream.findStartCode(data, from, limit);
    }

    private static int findLastNalStart(byte[] data, int length, int targetType) {
        int start = findStartCode(data, 0, length);
        int last = -1;
        while (start >= 0 && start < length) {
            int startCodeLength = data[start + 2] == 1 ? 3 : 4;
            int payload = start + startCodeLength;
            int next = findStartCode(data, payload + 2, length);
            int end = next < 0 ? length : next;
            if (payload + 1 < end) {
                int nalType = (data[payload] & 0x7E) >> 1;
                if (nalType == targetType) last = start;
            }
            start = next;
        }
        return last;
    }

    private static boolean containsNalType(byte[] data, int length, int targetType) {
        return findLastNalStart(data, length, targetType) >= 0;
    }

    static boolean containsVclNal(byte[] data, int length) {
        int start = findStartCode(data, 0, length);
        while (start >= 0 && start < length) {
            int startCodeLength = data[start + 2] == 1 ? 3 : 4;
            int payload = start + startCodeLength;
            int next = findStartCode(data, payload + 2, length);
            int end = next < 0 ? length : next;
            if (payload + 1 < end) {
                int nalType = (data[payload] & 0x7E) >> 1;
                if (nalType <= 31) return true;
            }
            start = next;
        }
        return false;
    }

    private static NalStats inspectNalus(byte[] data, int length) {
        int start = findStartCode(data, 0, length);
        int total = 0;
        int vcl = 0;
        int rpu = 0;
        int el = 0;
        int sei = 0;
        int hdr10Plus = 0;
        while (start >= 0 && start < length) {
            int startCodeLength = data[start + 2] == 1 ? 3 : 4;
            int payload = start + startCodeLength;
            int next = findStartCode(data, payload + 2, length);
            int end = next < 0 ? length : next;
            if (payload + 1 < end) {
                total++;
                int firstHeader = data[payload] & 0xFF;
                int secondHeader = data[payload + 1] & 0xFF;
                int nalType = (firstHeader & 0x7E) >> 1;
                int layerId = ((firstHeader & 0x01) << 5)
                        | ((secondHeader >> 3) & 0x1F);
                if (nalType <= 31) vcl++;
                if (nalType == 62) rpu++;
                if (nalType == 63 || layerId > 0) el++;
                if (nalType == 39 || nalType == 40) sei++;
                if (DolbyVisionBitstream.isHdr10PlusSei(data, payload, end)) hdr10Plus++;
            }
            start = next;
        }
        return new NalStats(length, total, vcl, rpu, el, sei, hdr10Plus);
    }

    private record NalStats(
            int bytes,
            int nalus,
            int vclCount,
            int rpuCount,
            int elCount,
            int seiCount,
            int hdr10PlusCount) {
        @Override
        public String toString() {
            return "bytes=" + bytes + ",nalus=" + nalus + ",vcl=" + vclCount
                    + ",rpu=" + rpuCount + ",el=" + elCount + ",sei=" + seiCount
                    + ",hdr10plus=" + hdr10PlusCount;
        }
    }

    /**
     * Passively observes {@code moov -> trak -> (tkhd, mdia/minf/stbl/stsd -> dvcC|dvvC|dvwC)}
     * as Media3's MP4/fMP4 extractors read the stream, with zero extra seeks or reads.
     * Vendored Media3 {@code BoxParser} discards raw {@code dvcC}/{@code dvvC} bytes after
     * parsing {@code Format.codecs}; keeping them out of band lets DTDL pairing require
     * explicit EL-only layer flags without mutating {@code Format.initializationData}.
     */
    static final class Mp4DolbyVisionBoxSniffer {
        private static final int TYPE_MOOV = 0x6D6F6F76;
        private static final int TYPE_TRAK = 0x7472616B;
        private static final int TYPE_MDIA = 0x6D646961;
        private static final int TYPE_MINF = 0x6D696E66;
        private static final int TYPE_STBL = 0x7374626C;
        private static final int TYPE_TKHD = 0x746B6864;
        private static final int TYPE_STSD = 0x73747364;
        private static final int TYPE_DVCC = 0x64766343;
        private static final int TYPE_DVVC = 0x64767643;
        private static final int TYPE_DVWC = 0x64767743;
        private static final int TYPE_DVHE = 0x64766865;
        private static final int TYPE_DVH1 = 0x64766831;
        private static final int TYPE_HVC1 = 0x68766331;
        private static final int TYPE_HEV1 = 0x68657631;
        private static final int TYPE_DVA1 = 0x64766131;
        private static final int TYPE_DVAV = 0x64766176;

        private static final int MAX_TKHD_BYTES = 4096;
        private static final int MAX_STSD_BYTES = 65536;
        private static final int MAX_DV_CONFIG_BYTES = 24;
        private static final int VISUAL_SAMPLE_ENTRY_HEADER_BYTES = 78;

        private static final int PHASE_HEADER = 0;
        private static final int PHASE_LARGE_SIZE = 1;
        private static final int PHASE_CAPTURE = 2;
        private static final int PHASE_SKIP = 3;

        private record ContainerFrame(int type, long endPos) {}

        private final Deque<ContainerFrame> stack = new ArrayDeque<>(5);
        private final Map<String, byte[]> dvConfigByTrackId = new HashMap<>();
        private final byte[] headerBuf = new byte[16];

        private int phase = PHASE_HEADER;
        private int headerFilled;
        private long atomStartPos;
        private long cursor;
        private long skipEndPos;

        private int leafType;
        private long leafEndPos;
        private int leafFilled;
        @Nullable private byte[] leafBuf;

        private int currentTrackId = -1;
        @Nullable private byte[] currentDvConfig;

        ExtractorInput wrap(ExtractorInput delegate) {
            return new SniffingExtractorInput(delegate, this);
        }

        @Nullable
        byte[] getDvConfig(@Nullable Format format) {
            if (format == null || format.id == null) return null;
            return dvConfigByTrackId.get(format.id);
        }

        void onAdvance(long newPos) {
            popEndedContainers(newPos);
            if (phase == PHASE_SKIP && newPos >= cursor && newPos <= skipEndPos) {
                cursor = newPos;
                if (cursor == skipEndPos) {
                    phase = PHASE_HEADER;
                    headerFilled = 0;
                }
            } else if (newPos != cursor) {
                resync(newPos);
            }
        }

        void onBytes(long pos, byte[] data, int offset, int length, long inputLength) {
            if (length <= 0) return;
            popEndedContainers(pos);
            if (pos != cursor) {
                if (phase == PHASE_SKIP && pos > cursor && pos <= skipEndPos) {
                    cursor = pos;
                    if (cursor == skipEndPos) {
                        phase = PHASE_HEADER;
                        headerFilled = 0;
                    }
                } else {
                    resync(pos);
                }
            }
            int index = offset;
            int end = offset + length;
            while (index < end) {
                if (phase == PHASE_SKIP) {
                    long remainingInBox = skipEndPos - cursor;
                    if (remainingInBox <= 0) {
                        phase = PHASE_HEADER;
                        headerFilled = 0;
                        popEndedContainers(cursor);
                        continue;
                    }
                    int step = (int) Math.min(end - index, remainingInBox);
                    index += step;
                    cursor += step;
                    if (cursor == skipEndPos) {
                        phase = PHASE_HEADER;
                        headerFilled = 0;
                        popEndedContainers(cursor);
                    }
                } else if (phase == PHASE_HEADER || phase == PHASE_LARGE_SIZE) {
                    if (headerFilled == 0) atomStartPos = cursor;
                    int target = phase == PHASE_HEADER ? 8 : 16;
                    int step = Math.min(end - index, target - headerFilled);
                    System.arraycopy(data, index, headerBuf, headerFilled, step);
                    headerFilled += step;
                    index += step;
                    cursor += step;
                    if (headerFilled == 8 && phase == PHASE_HEADER) {
                        long size32 = readUnsignedInt(headerBuf, 0);
                        int type = readInt(headerBuf, 4);
                        if (size32 == 1L) {
                            phase = PHASE_LARGE_SIZE;
                        } else {
                            finishHeader(atomStartPos, size32, 8, type, inputLength);
                        }
                    } else if (headerFilled == 16 && phase == PHASE_LARGE_SIZE) {
                        long size64 = readLong(headerBuf, 8);
                        int type = readInt(headerBuf, 4);
                        finishHeader(atomStartPos, size64, 16, type, inputLength);
                    }
                } else {
                    int step = Math.min(end - index, leafBuf.length - leafFilled);
                    System.arraycopy(data, index, leafBuf, leafFilled, step);
                    leafFilled += step;
                    index += step;
                    cursor += step;
                    if (leafFilled == leafBuf.length) {
                        processLeaf(leafType, leafBuf);
                        leafBuf = null;
                        leafFilled = 0;
                        cursor = leafEndPos;
                        phase = PHASE_HEADER;
                        headerFilled = 0;
                        popEndedContainers(cursor);
                    }
                }
            }
        }

        private void finishHeader(long startPos, long atomSize, int headerLen, int type, long inputLength) {
            long payloadStart = startPos + headerLen;
            long endPos;
            if (atomSize == 0L) {
                endPos = !stack.isEmpty() ? stack.peek().endPos() : inputLength;
                if (endPos < payloadStart) {
                    enterSkip(Long.MAX_VALUE);
                    return;
                }
            } else if (atomSize < headerLen || startPos > Long.MAX_VALUE - atomSize) {
                enterSkip(Long.MAX_VALUE);
                return;
            } else {
                endPos = startPos + atomSize;
            }
            if (!stack.isEmpty() && endPos > stack.peek().endPos()) {
                resync(endPos);
                return;
            }
            int parent = stack.isEmpty() ? 0 : stack.peek().type();
            if ((parent == 0 && type == TYPE_MOOV)
                    || (parent == TYPE_MOOV && type == TYPE_TRAK)
                    || (parent == TYPE_TRAK && type == TYPE_MDIA)
                    || (parent == TYPE_MDIA && type == TYPE_MINF)
                    || (parent == TYPE_MINF && type == TYPE_STBL)) {
                if (type == TYPE_TRAK) {
                    currentTrackId = -1;
                    currentDvConfig = null;
                }
                stack.push(new ContainerFrame(type, endPos));
                phase = PHASE_HEADER;
                headerFilled = 0;
                cursor = payloadStart;
                popEndedContainers(cursor);
                return;
            }
            long payloadLen = endPos - payloadStart;
            if (parent == TYPE_TRAK && type == TYPE_TKHD && payloadLen >= 16 && payloadLen <= MAX_TKHD_BYTES) {
                startCapture(TYPE_TKHD, (int) payloadLen, endPos, payloadStart);
                return;
            }
            if (parent == TYPE_STBL && type == TYPE_STSD && payloadLen >= 16 && payloadLen <= MAX_STSD_BYTES) {
                startCapture(TYPE_STSD, (int) payloadLen, endPos, payloadStart);
                return;
            }
            enterSkip(endPos);
            cursor = payloadStart;
            if (cursor >= skipEndPos) {
                phase = PHASE_HEADER;
                headerFilled = 0;
                popEndedContainers(cursor);
            }
        }

        private void startCapture(int type, int payloadLen, long endPos, long payloadStart) {
            phase = PHASE_CAPTURE;
            leafType = type;
            leafEndPos = endPos;
            leafBuf = new byte[payloadLen];
            leafFilled = 0;
            cursor = payloadStart;
        }

        private void enterSkip(long endPos) {
            phase = PHASE_SKIP;
            skipEndPos = endPos;
            leafBuf = null;
            leafFilled = 0;
            headerFilled = 0;
        }

        private void resync(long pos) {
            popEndedContainers(pos);
            if (!stack.isEmpty()) {
                commitCurrentTrack();
                stack.clear();
                currentTrackId = -1;
                currentDvConfig = null;
            }
            phase = PHASE_HEADER;
            headerFilled = 0;
            leafBuf = null;
            leafFilled = 0;
            cursor = pos;
        }

        private void popEndedContainers(long pos) {
            while (!stack.isEmpty() && pos >= stack.peek().endPos()) {
                ContainerFrame finished = stack.pop();
                if (finished.type() == TYPE_TRAK) {
                    commitCurrentTrack();
                    currentTrackId = -1;
                    currentDvConfig = null;
                }
            }
        }

        private void commitCurrentTrack() {
            if (currentTrackId >= 0 && currentDvConfig != null) {
                dvConfigByTrackId.put(Integer.toString(currentTrackId), currentDvConfig);
            }
        }

        private void processLeaf(int type, byte[] payload) {
            if (type == TYPE_TKHD) {
                int version = payload[0] & 0xFF;
                int idOffset = version == 0 ? 12 : (version == 1 ? 20 : -1);
                if (idOffset >= 0 && idOffset + 4 <= payload.length) {
                    currentTrackId = readInt(payload, idOffset);
                    commitCurrentTrack();
                }
            } else if (type == TYPE_STSD) {
                byte[] parsed = parseDvConfigFromStsd(payload);
                if (parsed != null) {
                    currentDvConfig = parsed;
                    commitCurrentTrack();
                }
            }
        }

        @Nullable
        private static byte[] parseDvConfigFromStsd(byte[] payload) {
            if (payload.length < 8) return null;
            int entryCount = Math.min(readInt(payload, 4), 64);
            int pos = 8;
            for (int e = 0; e < entryCount && pos + 8 <= payload.length; e++) {
                long entrySize = readUnsignedInt(payload, pos);
                int entryType = readInt(payload, pos + 4);
                int entryHeaderLen = 8;
                if (entrySize == 1L) {
                    if (pos + 16 > payload.length) break;
                    entrySize = readLong(payload, pos + 8);
                    entryHeaderLen = 16;
                }
                if (entrySize < entryHeaderLen || entrySize > payload.length - pos) break;
                int entryEnd = pos + (int) entrySize;
                if (isClearVideoSampleEntry(entryType)) {
                    int childPos = pos + entryHeaderLen + VISUAL_SAMPLE_ENTRY_HEADER_BYTES;
                    while (childPos + 8 <= entryEnd) {
                        long childSize = readUnsignedInt(payload, childPos);
                        int childType = readInt(payload, childPos + 4);
                        int childHeaderLen = 8;
                        if (childSize == 1L) {
                            if (childPos + 16 > entryEnd) break;
                            childSize = readLong(payload, childPos + 8);
                            childHeaderLen = 16;
                        } else if (childSize == 0L) {
                            childSize = entryEnd - childPos;
                        }
                        if (childSize < childHeaderLen || childSize > entryEnd - childPos) break;
                        if (childType == TYPE_DVCC || childType == TYPE_DVVC || childType == TYPE_DVWC) {
                            int configLen = (int) (childSize - childHeaderLen);
                            if (configLen >= 5) {
                                int start = childPos + childHeaderLen;
                                return Arrays.copyOfRange(payload, start,
                                        start + Math.min(configLen, MAX_DV_CONFIG_BYTES));
                            }
                        }
                        childPos += (int) childSize;
                    }
                }
                pos = entryEnd;
            }
            return null;
        }

        private static boolean isClearVideoSampleEntry(int type) {
            return type == TYPE_DVHE || type == TYPE_DVH1
                    || type == TYPE_HVC1 || type == TYPE_HEV1
                    || type == TYPE_DVA1 || type == TYPE_DVAV;
        }

        private static int readInt(byte[] b, int off) {
            return ((b[off] & 0xFF) << 24)
                    | ((b[off + 1] & 0xFF) << 16)
                    | ((b[off + 2] & 0xFF) << 8)
                    | (b[off + 3] & 0xFF);
        }

        private static long readUnsignedInt(byte[] b, int off) {
            return readInt(b, off) & 0xFFFFFFFFL;
        }

        private static long readLong(byte[] b, int off) {
            return (((long) readInt(b, off)) << 32) | readUnsignedInt(b, off + 4);
        }
    }

    private static final class SniffingExtractorInput implements ExtractorInput {
        private final ExtractorInput delegate;
        private final Mp4DolbyVisionBoxSniffer sniffer;

        SniffingExtractorInput(ExtractorInput delegate, Mp4DolbyVisionBoxSniffer sniffer) {
            this.delegate = delegate;
            this.sniffer = sniffer;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            long pos = delegate.getPosition();
            int read = delegate.read(buffer, offset, length);
            if (read > 0) sniffer.onBytes(pos, buffer, offset, read, delegate.getLength());
            return read;
        }

        @Override
        public boolean readFully(byte[] target, int offset, int length, boolean allowEndOfInput) throws IOException {
            long pos = delegate.getPosition();
            boolean ok = delegate.readFully(target, offset, length, allowEndOfInput);
            if (ok && length > 0) sniffer.onBytes(pos, target, offset, length, delegate.getLength());
            return ok;
        }

        @Override
        public void readFully(byte[] target, int offset, int length) throws IOException {
            long pos = delegate.getPosition();
            delegate.readFully(target, offset, length);
            if (length > 0) sniffer.onBytes(pos, target, offset, length, delegate.getLength());
        }

        @Override
        public int skip(int length) throws IOException {
            int skipped = delegate.skip(length);
            if (skipped > 0) sniffer.onAdvance(delegate.getPosition());
            return skipped;
        }

        @Override
        public boolean skipFully(int length, boolean allowEndOfInput) throws IOException {
            boolean ok = delegate.skipFully(length, allowEndOfInput);
            if (ok && length > 0) sniffer.onAdvance(delegate.getPosition());
            return ok;
        }

        @Override
        public void skipFully(int length) throws IOException {
            delegate.skipFully(length);
            if (length > 0) sniffer.onAdvance(delegate.getPosition());
        }

        @Override
        public int peek(byte[] target, int offset, int length) throws IOException {
            return delegate.peek(target, offset, length);
        }

        @Override
        public boolean peekFully(byte[] target, int offset, int length, boolean allowEndOfInput) throws IOException {
            return delegate.peekFully(target, offset, length, allowEndOfInput);
        }

        @Override
        public void peekFully(byte[] target, int offset, int length) throws IOException {
            delegate.peekFully(target, offset, length);
        }

        @Override
        public boolean advancePeekPosition(int length, boolean allowEndOfInput) throws IOException {
            return delegate.advancePeekPosition(length, allowEndOfInput);
        }

        @Override
        public void advancePeekPosition(int length) throws IOException {
            delegate.advancePeekPosition(length);
        }

        @Override
        public void resetPeekPosition() {
            delegate.resetPeekPosition();
        }

        @Override
        public long getPeekPosition() {
            return delegate.getPeekPosition();
        }

        @Override
        public long getPosition() {
            return delegate.getPosition();
        }

        @Override
        public long getLength() {
            return delegate.getLength();
        }

        @Override
        public <E extends Throwable> void setRetryPosition(long position, E e) throws E {
            delegate.setRetryPosition(position, e);
        }
    }
}
