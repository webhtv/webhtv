package com.fongmi.android.tv.player.exo;

import android.net.Uri;

import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.util.TimestampAdjuster;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.analytics.PlayerId;
import androidx.media3.exoplayer.hls.DefaultHlsExtractorFactory;
import androidx.media3.exoplayer.hls.HlsExtractorFactory;
import androidx.media3.exoplayer.hls.HlsMediaChunkExtractor;
import androidx.media3.extractor.ExtractorInput;
import androidx.media3.extractor.ExtractorOutput;
import androidx.media3.extractor.text.SubtitleParser;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * Wraps {@link DefaultHlsExtractorFactory} so HLS fMP4 and MPEG-TS chunks flow through
 * {@link DolbyVisionP81ExtractorsFactory.DolbyVisionExtractorOutput} for P7 passthrough hygiene,
 * DTDL-to-STDL joining, and P7-to-P8.1 conversion.
 */
@UnstableApi
final class DolbyVisionHlsExtractorFactory implements HlsExtractorFactory {

    private final HlsExtractorFactory delegate;
    @Nullable private final ExoDolbyVisionPlaybackState playbackState;

    // Chunkless preparation can run before a sample exists. Probe only the planned format;
    // this must not change a real sample, signal active conversion or relax codec limits.
    static Format trackSelectionFormat(Format format, @Nullable ExoDolbyVisionPlaybackState state,
            DolbyVisionP81ExtractorsFactory.PathResolver resolver) {
        if (state == null || !DolbyVisionP81ExtractorsFactory.isProfile7(format)
                || format.drmInitData != null || format.cryptoType != C.CRYPTO_TYPE_NONE) {
            return format;
        }
        // For multiple variants Media3 restores the playlist codec on a copy of the sample.
        if (DolbyVisionP81ExtractorsFactory.hasConversionMarker(format)
                && state.snapshot().p81ConversionActive()) {
            return DolbyVisionP81ExtractorsFactory.asProfile81(format);
        }
        if (!MimeTypes.APPLICATION_M3U8.equals(format.containerMimeType)) return format;
        return switch (resolver.resolve(format, state.isHdr10FallbackRequested())) {
            case P81 -> DolbyVisionP81ExtractorsFactory.asProfile81(format).buildUpon()
                    .setCustomData(format.customData).build();
            case HDR10 -> DolbyVisionP81ExtractorsFactory.asHdr10Fallback(format);
            default -> format;
        };
    }

    DolbyVisionHlsExtractorFactory(@Nullable ExoDolbyVisionPlaybackState playbackState) {
        this(new DefaultHlsExtractorFactory(), playbackState);
    }

    DolbyVisionHlsExtractorFactory(
            HlsExtractorFactory delegate,
            @Nullable ExoDolbyVisionPlaybackState playbackState) {
        this.delegate = delegate;
        this.playbackState = playbackState;
    }

    @Override
    public HlsMediaChunkExtractor createExtractor(
            Uri uri,
            Format format,
            @Nullable List<Format> muxedCaptionFormats,
            TimestampAdjuster timestampAdjuster,
            Map<String, List<String>> responseHeaders,
            ExtractorInput sniffingExtractorInput,
            PlayerId playerId) throws IOException {
        return wrap(delegate.createExtractor(
                uri, format, muxedCaptionFormats, timestampAdjuster,
                responseHeaders, sniffingExtractorInput, playerId));
    }

    @Override
    public HlsMediaChunkExtractor createExtractor(
            Uri uri,
            Format format,
            @Nullable List<Format> muxedCaptionFormats,
            TimestampAdjuster timestampAdjuster,
            Map<String, List<String>> responseHeaders,
            ExtractorInput sniffingExtractorInput,
            PlayerId playerId,
            boolean isSampleAesIdentityEncrypted) throws IOException {
        HlsMediaChunkExtractor extractor = delegate.createExtractor(
                uri, format, muxedCaptionFormats, timestampAdjuster,
                responseHeaders, sniffingExtractorInput, playerId,
                isSampleAesIdentityEncrypted);
        if (isSampleAesIdentityEncrypted) return extractor;
        return wrap(extractor);
    }

    @Override
    public HlsExtractorFactory setSubtitleParserFactory(
            SubtitleParser.Factory subtitleParserFactory) {
        delegate.setSubtitleParserFactory(subtitleParserFactory);
        return this;
    }

    @Override
    public HlsExtractorFactory experimentalParseSubtitlesDuringExtraction(
            boolean parseSubtitlesDuringExtraction) {
        delegate.experimentalParseSubtitlesDuringExtraction(parseSubtitlesDuringExtraction);
        return this;
    }

    @Override
    public HlsExtractorFactory experimentalSetCodecsToParseWithinGopSampleDependencies(
            @C.VideoCodecFlags int codecsToParseWithinGopSampleDependencies) {
        delegate.experimentalSetCodecsToParseWithinGopSampleDependencies(
                codecsToParseWithinGopSampleDependencies);
        return this;
    }

    @Override
    public Format getOutputTextFormat(Format sourceFormat) {
        return delegate.getOutputTextFormat(sourceFormat);
    }

    private HlsMediaChunkExtractor wrap(HlsMediaChunkExtractor extractor) {
        if (extractor.isPackedAudioExtractor()) return extractor;
        return new DolbyVisionHlsChunkExtractor(extractor, playbackState);
    }

    private static final class DolbyVisionHlsChunkExtractor implements HlsMediaChunkExtractor {
        private final HlsMediaChunkExtractor delegate;
        @Nullable private final ExoDolbyVisionPlaybackState playbackState;
        private final DolbyVisionP81ExtractorsFactory.Mp4DolbyVisionBoxSniffer mp4BoxSniffer =
                new DolbyVisionP81ExtractorsFactory.Mp4DolbyVisionBoxSniffer();
        @Nullable private DolbyVisionP81ExtractorsFactory.DolbyVisionExtractorOutput wrappedOutput;

        DolbyVisionHlsChunkExtractor(
                HlsMediaChunkExtractor delegate,
                @Nullable ExoDolbyVisionPlaybackState playbackState) {
            this.delegate = delegate;
            this.playbackState = playbackState;
        }

        @Override
        public void init(ExtractorOutput extractorOutput) {
            wrappedOutput = DolbyVisionP81ExtractorsFactory.createExtractorOutput(
                    extractorOutput, playbackState);
            wrappedOutput.setMp4BoxSniffer(mp4BoxSniffer);
            delegate.init(wrappedOutput);
        }

        @Override
        public boolean read(ExtractorInput extractorInput) throws IOException {
            ExtractorInput activeInput = (wrappedOutput != null && !wrappedOutput.isTracksResolved())
                    ? mp4BoxSniffer.wrap(extractorInput) : extractorInput;
            boolean hasMore = delegate.read(activeInput);
            if (!hasMore && wrappedOutput != null) {
                // A reusable extractor can see EOF on the init segment. Do not finalize
                // track registration there, but do drain complete samples at segment end.
                if (delegate.isReusable()) wrappedOutput.onSegmentEnd();
                else wrappedOutput.onEndOfInput();
            }
            return hasMore;
        }

        @Override
        public boolean isPackedAudioExtractor() {
            return delegate.isPackedAudioExtractor();
        }

        @Override
        public boolean isReusable() {
            return delegate.isReusable();
        }

        @Override
        public HlsMediaChunkExtractor recreate() {
            return new DolbyVisionHlsChunkExtractor(delegate.recreate(), playbackState);
        }

        @Override
        public void onTruncatedSegmentParsed() {
            if (wrappedOutput != null) wrappedOutput.onSeek();
            delegate.onTruncatedSegmentParsed();
        }
    }
}
