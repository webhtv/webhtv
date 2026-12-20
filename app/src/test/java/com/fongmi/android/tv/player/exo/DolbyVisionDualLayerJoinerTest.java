package com.fongmi.android.tv.player.exo;

import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.DataReader;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.util.ParsableByteArray;
import androidx.media3.extractor.DefaultExtractorInput;
import androidx.media3.extractor.Extractor;
import androidx.media3.extractor.ExtractorOutput;
import androidx.media3.extractor.PositionHolder;
import androidx.media3.extractor.SeekMap;
import androidx.media3.extractor.TrackOutput;
import androidx.media3.extractor.mp4.FragmentedMp4Extractor;
import androidx.media3.extractor.mp4.Mp4Extractor;
import androidx.media3.extractor.text.SubtitleParser;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE, application = android.app.Application.class)
public class DolbyVisionDualLayerJoinerTest {

    @Test
    public void independentHevcAndSelfContainedP7RenditionsKeepBothTracksAndSamples() {
        for (int flags : new int[]{7, 5}) {
            // A P7 record with BL present is a complete rendition, not an EL dependency.
            byte[] csd = {1, 0, 14, (byte) (0x30 | flags), 0x60};
            var sink = new RecordingExtractorOutput();
            var state = new ExoDolbyVisionPlaybackState();
            var output = DolbyVisionP81ExtractorsFactory.createExtractorOutputForTesting(
                    sink, state, (src, fb) -> DolbyVisionP81ExtractorsFactory.PlaybackPath.NATIVE, null);
            var hdr10 = output.track(1, C.TRACK_TYPE_VIDEO);
            var p7 = output.track(2, C.TRACK_TYPE_VIDEO);
            hdr10.format(blFormat());
            p7.format(elFormat().buildUpon().setInitializationData(
                    List.of(new byte[0], new byte[0], csd)).build());
            output.endTracks();
            assertEquals("self-contained P7 must not be hidden as an enhancement layer", 2, sink.tracks.size());
            byte[] hdr10Picture = {0, 0, 0, 1, 0x26, 1, 0x11};
            byte[] p7Picture = {0, 0, 0, 1, 0x26, 1, 0x22};
            writeSample(hdr10, 0, C.BUFFER_FLAG_KEY_FRAME, hdr10Picture);
            writeSample(p7, 0, C.BUFFER_FLAG_KEY_FRAME, p7Picture);
            assertArrayEquals(hdr10Picture, sink.tracks.get(0).samples.get(0).data);
            assertArrayEquals(p7Picture, sink.tracks.get(1).samples.get(0).data);
            assertFalse(state.snapshot().dualLayerJoined());
        }
    }

    @Test
    public void missingOrAmbiguousLayerConfigurationIsNotEnoughToJoinTracks() {
        assertFalse(DolbyVisionDualLayerJoiner.isDualLayerPair(blFormat(),
                elFormat().buildUpon().setInitializationData(List.of()).build()));
        for (byte[] csd : new byte[][]{{1, 0, 14}, {1, 0, 14, 0x34, 0x60},
                {1, 0, 14, 0x32, 0x60}, {1, 0, 10, 0x36, 0x60}}) {
            assertFalse(DolbyVisionDualLayerJoiner.isDualLayerPair(blFormat(),
                    elFormat().buildUpon().setInitializationData(
                            List.of(new byte[0], new byte[0], csd)).build()));
        }
        assertTrue(DolbyVisionDualLayerJoiner.isDualLayerPair(blFormat(), elFormat()));
        assertTrue(DolbyVisionDualLayerJoiner.isDualLayerPair(elFormat(), blFormat()));
    }

    @Test
    public void joinsMp4DualTrackIntoSingleStdlP7PreservingDecodeOrderAndPtsJitter() {
        RecordingExtractorOutput downstream = new RecordingExtractorOutput();
        ExoDolbyVisionPlaybackState state = new ExoDolbyVisionPlaybackState();
        DolbyVisionP81ExtractorsFactory.DolbyVisionExtractorOutput output =
                DolbyVisionP81ExtractorsFactory.createExtractorOutputForTesting(
                        downstream, state,
                        (src, fb) -> DolbyVisionP81ExtractorsFactory.PlaybackPath.NATIVE,
                        null);

        TrackOutput blTrack = output.track(1, C.TRACK_TYPE_VIDEO);
        blTrack.format(blFormat());
        TrackOutput elTrack = output.track(2, C.TRACK_TYPE_VIDEO);
        elTrack.format(elFormat());
        output.endTracks();

        assertTrue(downstream.ended);
        assertEquals(1, downstream.tracks.size());
        RecordingTrackOutput merged = downstream.tracks.get(0);
        assertEquals(MimeTypes.VIDEO_DOLBY_VISION, merged.format.sampleMimeType);
        assertEquals("dvhe.07.06", merged.format.codecs);
        assertEquals(3840, merged.format.width);
        assertEquals(2160, merged.format.height);
        assertTrue(state.snapshot().nativePassthroughActive());
        assertFalse(state.snapshot().dualLayerJoined());

        // Emit BL in B-frame decode order (PTS 83333 before PTS 41666) while EL arrives later.
        byte[] bl0 = new byte[] {0, 0, 0, 1, 0x26, 0x01, 0x10};
        byte[] bl1 = new byte[] {0, 0, 0, 1, 0x02, 0x01, 0x20};
        byte[] el0 = new byte[] {0, 0, 0, 1, 0x26, 0x01, 0x50, 0, 0, 1, 0x7C, 0x09, 0x19, 0x01};
        byte[] el1 = new byte[] {0, 0, 0, 1, 0x02, 0x01, 0x60, 0, 0, 1, 0x7C, 0x01, 0x19, 0x02};

        writeSample(blTrack, 83_333L, C.BUFFER_FLAG_KEY_FRAME, bl0);
        writeSample(blTrack, 41_666L, 0, bl1);
        assertEquals(0, merged.samples.size());

        // EL arrives with +1000us PCR rounding jitter on frame 0.
        writeSample(elTrack, 41_666L, 0, el1);
        assertEquals(0, merged.samples.size()); // Still waiting for head BL (83333) to preserve DTS!
        writeSample(elTrack, 84_333L, 0, el0);
        assertTrue(state.snapshot().dualLayerJoined());

        assertEquals(2, merged.samples.size());
        assertEquals(83_333L, merged.samples.get(0).timeUs);
        assertEquals(41_666L, merged.samples.get(1).timeUs);
        byte[] expectedFrame0 = new byte[] {
                0, 0, 0, 1, 0x26, 0x01, 0x10,
                0, 0, 0, 1, 0x7E, 0x01, 0x26, 0x01, 0x50,
                0, 0, 0, 1, 0x7C, 0x01, 0x19, 0x01
        };
        assertArrayEquals(expectedFrame0, merged.samples.get(0).data);
    }

    @Test
    public void joinsTsM2tsWhenEndTracksPrecedesFormatAndConvertsToP81() {
        RecordingExtractorOutput downstream = new RecordingExtractorOutput();
        ExoDolbyVisionPlaybackState state = new ExoDolbyVisionPlaybackState();
        DolbyVisionP81ExtractorsFactory.DolbyVisionExtractorOutput output =
                DolbyVisionP81ExtractorsFactory.createExtractorOutputForTesting(
                        downstream, state,
                        (src, fb) -> DolbyVisionP81ExtractorsFactory.PlaybackPath.P81,
                        (data, off, len) -> new byte[] {0x7C, 0x01, 0x19, 0x08, 0x55});

        // TsExtractor registers PIDs and calls endTracks() BEFORE H265Reader parses SPS/PPS.
        // Also test reverse order: EL PID registered before BL PID.
        TrackOutput elTrack = output.track(0x1015, C.TRACK_TYPE_VIDEO);
        TrackOutput blTrack = output.track(0x1011, C.TRACK_TYPE_VIDEO);
        output.endTracks();
        assertFalse(downstream.ended);

        elTrack.format(elFormat());
        assertFalse(downstream.ended);
        blTrack.format(blFormat());
        assertTrue(downstream.ended);
        assertEquals(1, downstream.tracks.size());
        RecordingTrackOutput merged = downstream.tracks.get(0);
        assertEquals("dvhe.08.06", merged.format.codecs);
        assertTrue(state.snapshot().p81ConversionActive());
        assertFalse(state.snapshot().dualLayerJoined());

        // Feed BL with 2 trailing carry bytes (offset=2) simulating H265Reader.
        byte[] blWithCarry = new byte[] {0, 0, 0, 1, 0x26, 0x01, 0x11, 0x00, 0x00};
        blTrack.sampleData(new ParsableByteArray(blWithCarry), blWithCarry.length, TrackOutput.SAMPLE_DATA_PART_MAIN);
        blTrack.sampleMetadata(100_000L, C.BUFFER_FLAG_KEY_FRAME, 7, 2, null);

        byte[] elSample = new byte[] {
                0, 0, 0, 1, 0x26, 0x01, (byte) 0xCC,
                0, 0, 0, 1, 0x7C, 0x01, 0x19, 0x07, 0x22
        };
        writeSample(elTrack, 100_000L, 0, elSample);
        assertTrue(state.snapshot().dualLayerJoined());

        assertEquals(1, merged.samples.size());
        // EL slice (0xCC) stripped; converted P8.1 RPU (0x55) appended with 4-byte start code.
        byte[] expectedP81 = new byte[] {
                0, 0, 0, 1, 0x26, 0x01, 0x11,
                0, 0, 0, 1, 0x7C, 0x01, 0x19, 0x08, 0x55
        };
        assertArrayEquals(expectedP81, merged.samples.get(0).data);
    }

    @Test
    public void handlesSeekResetEndOfInputFlushAndNonDtdlMultiVideoPassthrough() {
        RecordingExtractorOutput downstream = new RecordingExtractorOutput();
        DolbyVisionP81ExtractorsFactory.DolbyVisionExtractorOutput output =
                DolbyVisionP81ExtractorsFactory.createExtractorOutputForTesting(
                        downstream, null,
                        (src, fb) -> DolbyVisionP81ExtractorsFactory.PlaybackPath.NATIVE,
                        null);
        TrackOutput bl = output.track(1, C.TRACK_TYPE_VIDEO);
        TrackOutput el = output.track(2, C.TRACK_TYPE_VIDEO);
        bl.format(blFormat());
        el.format(elFormat());
        output.endTracks();

        writeSample(bl, 10_000L, 0, new byte[] {0, 0, 0, 1, 0x26, 0x01, 0x01});
        output.onSeek();
        // Stale pre-seek BL sample dropped on seek.
        writeSample(bl, 900_000L, C.BUFFER_FLAG_KEY_FRAME, new byte[] {0, 0, 0, 1, 0x26, 0x01, 0x09});
        output.onEndOfInput();
        assertEquals(1, downstream.tracks.get(0).samples.size());
        assertEquals(900_000L, downstream.tracks.get(0).samples.get(0).timeUs);

        // Non-DTDL container with 2 regular video tracks must keep BOTH tracks intact.
        RecordingExtractorOutput regularDownstream = new RecordingExtractorOutput();
        DolbyVisionP81ExtractorsFactory.DolbyVisionExtractorOutput regular =
                DolbyVisionP81ExtractorsFactory.createExtractorOutputForTesting(
                        regularDownstream, null,
                        (src, fb) -> DolbyVisionP81ExtractorsFactory.PlaybackPath.NATIVE,
                        null);
        TrackOutput v0 = regular.track(1, C.TRACK_TYPE_VIDEO);
        TrackOutput v1 = regular.track(2, C.TRACK_TYPE_VIDEO);
        v0.format(blFormat());
        v1.format(new Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H264).build());
        regular.endTracks();
        assertEquals(2, regularDownstream.tracks.size());
    }

    @Test
    public void rejectsEncryptedOrOversizedElAndKeepsHdr10BaseOnly() {
        Format drm = elFormat().buildUpon().setDrmInitData(
                new androidx.media3.common.DrmInitData(new androidx.media3.common.DrmInitData.SchemeData[0])).build();
        assertFalse(DolbyVisionDualLayerJoiner.isDualLayerPair(blFormat(), drm));
        assertFalse(DolbyVisionDualLayerJoiner.isDualLayerPair(
                blFormat().buildUpon().setCryptoType(C.CRYPTO_TYPE_FRAMEWORK).build(), elFormat()));
        assertFalse(DolbyVisionDualLayerJoiner.isDualLayerPair(blFormat(),
                elFormat().buildUpon().setWidth(7680).build()));
        RecordingExtractorOutput downstream = new RecordingExtractorOutput();
        var state = new ExoDolbyVisionPlaybackState();
        var output = DolbyVisionP81ExtractorsFactory.createExtractorOutputForTesting(
                downstream, state, (src, fb) -> DolbyVisionP81ExtractorsFactory.PlaybackPath.HDR10, null);
        TrackOutput bl = output.track(1, C.TRACK_TYPE_VIDEO);
        TrackOutput el = output.track(2, C.TRACK_TYPE_VIDEO);
        bl.format(blFormat());
        el.format(elFormat());
        output.endTracks();
        byte[] picture = {0, 0, 1, 0x26, 1, 5};
        writeSample(el, 1234, 0, new byte[]{0, 0, 1, 0x7C, 1, 3});
        writeSample(bl, 1234, 0, picture);
        assertArrayEquals(picture, downstream.tracks.get(0).samples.get(0).data);
        assertEquals(MimeTypes.VIDEO_H265, downstream.tracks.get(0).format.sampleMimeType);
        assertTrue(state.snapshot().hdr10FallbackActive());
        assertFalse(state.snapshot().dualLayerJoined());
    }

    @Test
    public void evictsUnmatchedHeadThenDrainsReadyFramesAndIgnoresOrphanRpu() {
        var sink = new RecordingTrackOutput(1);
        List<Integer> inspected = new ArrayList<>();
        var joiner = new DolbyVisionDualLayerJoiner(sink,
                DolbyVisionDualLayerJoiner.Mode.NATIVE_STDL_P7, null,
                (data, offset, length) -> inspected.add((int) data[offset + 2]), 2, 4096);
        byte[] pic = {0, 0, 1, 0x26, 1, 2};
        writeSample(joiner.elTrackOutput(), 400_000, 0, new byte[]{0, 0, 1, 0x7C, 1, 4});
        writeSample(joiner.elTrackOutput(), 100_000, 0, new byte[]{0, 0, 1, 0x7C, 1, 1});
        writeSample(joiner.blTrackOutput(), 0, 0, pic);
        writeSample(joiner.blTrackOutput(), 100_000, 0, pic);
        assertTrue(inspected.isEmpty());
        writeSample(joiner.blTrackOutput(), 200_000, 0, pic);
        assertEquals(2, sink.samples.size());
        assertEquals(List.of(1), inspected);
        assertEquals(1, joiner.unmatchedCount());
        assertEquals(1, joiner.pairedCount());
        joiner.flush();
        assertEquals(3, sink.samples.size());
        writeSample(joiner.blTrackOutput(), 500_000, 0, new byte[4097]);
        assertEquals(4, sink.samples.size());
    }

    @Test(expected = IllegalStateException.class)
    public void refusesToEmitP81PictureWithoutRpuAtEof() {
        var joiner = new DolbyVisionDualLayerJoiner(new RecordingTrackOutput(1),
                DolbyVisionDualLayerJoiner.Mode.CONVERT_P81, (d, o, n) -> null, null);
        writeSample(joiner.blTrackOutput(), 0, 0, new byte[]{0, 0, 1, 0x26, 1, 4});
        joiner.flush();
    }

    @Test
    public void singleTrackSeekClearsCarryAndAcceptsOnlyDeclaredPictureBytes() {
        var downstream = new RecordingExtractorOutput();
        var output = DolbyVisionP81ExtractorsFactory.createExtractorOutputForTesting(
                downstream, null, (src, fb) -> DolbyVisionP81ExtractorsFactory.PlaybackPath.NATIVE, null);
        TrackOutput video = output.track(1, C.TRACK_TYPE_VIDEO);
        video.format(elFormat());
        output.endTracks();
        byte[] first = {88, 0, 0, 1, 0x26, 1, 2, 99};
        video.sampleData(new ParsableByteArray(first), first.length);
        video.sampleMetadata(0, 0, 6, 1, null);
        output.onSeek();
        byte[] second = {0, 0, 1, 0x26, 1, 5};
        writeSample(video, 1_000_000, 0, second);
        var samples = downstream.tracks.get(0).samples;
        assertArrayEquals(second, samples.get(1).data);
        assertArrayEquals(Arrays.copyOfRange(first, 1, 7), samples.get(0).data);
    }

    @Test
    public void preservesEncryptedTrackAndDoesNotInspectCiphertext() {
        var sink = new RecordingExtractorOutput();
        var output = DolbyVisionP81ExtractorsFactory.createExtractorOutputForTesting(
                sink, null, (src, fb) -> { throw new AssertionError("no conversion of DRM"); }, null);
        TrackOutput encrypted = output.track(1, C.TRACK_TYPE_VIDEO);
        encrypted.format(elFormat().buildUpon().setCryptoType(C.CRYPTO_TYPE_FRAMEWORK).build());
        output.endTracks();
        byte[] bytes = {0, 0, 1, 0x7C, 9, 5};
        writeSample(encrypted, 1, C.BUFFER_FLAG_ENCRYPTED, bytes);
        assertArrayEquals(bytes, sink.tracks.get(0).samples.get(0).data);
    }

    @Test
    public void reusableHlsExtractorDefersInitAndFlushesOnlyCompleteSamples() throws IOException {
        class Chunk implements androidx.media3.exoplayer.hls.HlsMediaChunkExtractor {
            ExtractorOutput out;
            @Override public void init(ExtractorOutput output) { out = output; }
            @Override public boolean read(androidx.media3.extractor.ExtractorInput in) { return false; }
            @Override public boolean isPackedAudioExtractor() { return false; }
            @Override public boolean isReusable() { return true; }
            @Override public Chunk recreate() { return new Chunk(); }
            @Override public void onTruncatedSegmentParsed() {}
        }
        var chunk = new Chunk();
        var factory = new DolbyVisionHlsExtractorFactory((uri, format, captions, adjuster,
                headers, input, playerId) -> chunk, null);
        var encrypted = factory.createExtractor(null, elFormat(), null, null,
                java.util.Map.of(), null, null, true);
        assertTrue(chunk == encrypted);
        var wrapped = factory.createExtractor(null, elFormat(), null, null,
                java.util.Map.of(), null, null);
        var sink = new RecordingExtractorOutput();
        wrapped.init(sink);
        assertFalse(wrapped.read(null));
        assertFalse(sink.ended);
        var video = chunk.out.track(3, C.TRACK_TYPE_VIDEO);
        chunk.out.endTracks();
        video.format(blFormat());
        assertTrue(sink.ended);
        writeSample(video, 5, 0, new byte[]{1, 2, 3});
        assertEquals(1, sink.tracks.get(0).samples.size());
        assertTrue(wrapped.isReusable());
        assertTrue(wrapped.recreate() != chunk);
        wrapped.onTruncatedSegmentParsed();
    }

    @Test
    public void wrapsOutOfBandElParameterSetsOnSyncFramesAndKeepsBaseCsd() {
        var sink = new RecordingExtractorOutput();
        var output = DolbyVisionP81ExtractorsFactory.createExtractorOutputForTesting(
                sink, null, (src, fb) -> DolbyVisionP81ExtractorsFactory.PlaybackPath.NATIVE, null);
        TrackOutput bl = output.track(1, C.TRACK_TYPE_VIDEO);
        TrackOutput el = output.track(2, C.TRACK_TYPE_VIDEO);
        byte[] baseCsd = {0, 0, 1, 0x40, 1, 9};
        byte[] layerCsd = {0, 0, 1, 0x40, 1, 7, 0, 0, 1, 0x42, 1, 8};
        bl.format(blFormat().buildUpon().setInitializationData(List.of(baseCsd)).build());
        el.format(elFormat().buildUpon().setInitializationData(List.of(
                layerCsd, new byte[0], new byte[]{1, 0, 14, 0x36, 0x60})).build());
        output.endTracks();
        byte[] picture = {0, 0, 1, 0x26, 1, 2};
        byte[] layer = {0, 0, 1, 0x26, 1, 5, 0, 0, 1, 0x7C, 1, 7};
        writeSample(el, 0, 0, layer);
        writeSample(bl, 0, C.BUFFER_FLAG_KEY_FRAME, picture);
        var merged = sink.tracks.get(0);
        assertArrayEquals(baseCsd, merged.format.initializationData.get(0));
        byte[] joined = {0, 0, 1, 0x26, 1, 2,
                0, 0, 0, 1, 0x7E, 1, 0x40, 1, 7,
                0, 0, 0, 1, 0x7E, 1, 0x42, 1, 8,
                0, 0, 0, 1, 0x7E, 1, 0x26, 1, 5,
                0, 0, 0, 1, 0x7C, 1, 7};
        assertArrayEquals(joined, merged.samples.get(0).data);
        output.onSeek();
        el.sampleData(new ParsableByteArray(layerCsd), layerCsd.length);
        el.sampleData(new ParsableByteArray(layer), layer.length);
        el.sampleMetadata(90_000, 0, layer.length + layerCsd.length, 0, null);
        writeSample(bl, 90_000, C.BUFFER_FLAG_KEY_FRAME, picture);
        assertArrayEquals(joined, merged.samples.get(1).data);
    }

    @Test
    public void reusesTrackByIdAndCarriesTheElConfigurationIntoTheMergedStream() {
        var sink = new RecordingExtractorOutput();
        var output = DolbyVisionP81ExtractorsFactory.createExtractorOutputForTesting(
                sink, null, (src, fb) -> DolbyVisionP81ExtractorsFactory.PlaybackPath.NATIVE, null);
        var bl = output.track(1, C.TRACK_TYPE_VIDEO);
        var el = output.track(2, C.TRACK_TYPE_VIDEO);
        assertTrue(bl == output.track(1, C.TRACK_TYPE_VIDEO));
        byte[] csd = {1, 0, 14, 0x36, 0x60}; // P7 level 6, EL+RPU, BL on separate track.
        byte[] base = {0, 0, 1, 0x40, 1, 9};
        bl.format(blFormat().buildUpon().setInitializationData(List.of(base)).build());
        el.format(elFormat().buildUpon().setInitializationData(
                List.of(new byte[0], new byte[0], csd)).build());
        output.endTracks();
        assertTrue(el == output.track(2, C.TRACK_TYPE_VIDEO));
        assertEquals(1, sink.tracks.size());
        var merged = sink.tracks.get(0).format;
        assertArrayEquals(base, merged.initializationData.get(0));
        assertArrayEquals(new byte[]{1, 0, 14, 0x37, 0x60}, merged.initializationData.get(2));
        assertEquals(0x36, csd[3]);
        var converted = DolbyVisionP81ExtractorsFactory.asProfile81(merged);
        assertEquals(5, converted.initializationData.get(2)[3] & 7);
        assertEquals(16, converted.initializationData.get(2)[4]);
    }

    @Test
    public void multiplePossibleBaseLayersAreNotCollapsedIntoTheFirstTrack() {
        var sink = new RecordingExtractorOutput();
        var output = DolbyVisionP81ExtractorsFactory.createExtractorOutputForTesting(
                sink, null, (src, fb) -> DolbyVisionP81ExtractorsFactory.PlaybackPath.NATIVE, null);
        output.track(1, C.TRACK_TYPE_VIDEO).format(blFormat());
        output.track(2, C.TRACK_TYPE_VIDEO).format(blFormat());
        output.track(3, C.TRACK_TYPE_VIDEO).format(elFormat());
        output.endTracks();
        assertEquals(3, sink.tracks.size());
    }

    @Test
    public void preservesDataPartOrderWhenEncryptionArrivesBeforeAllFormats() {
        var sink = new RecordingExtractorOutput();
        var output = DolbyVisionP81ExtractorsFactory.createExtractorOutputForTesting(
                sink, null, (src, fb) -> DolbyVisionP81ExtractorsFactory.PlaybackPath.NATIVE, null);
        var video = output.track(1, C.TRACK_TYPE_VIDEO);
        var second = output.track(2, C.TRACK_TYPE_VIDEO);
        video.format(blFormat().buildUpon().setCryptoType(C.CRYPTO_TYPE_FRAMEWORK).build());
        output.endTracks();
        video.sampleData(new ParsableByteArray(new byte[]{8}), 1, TrackOutput.SAMPLE_DATA_PART_ENCRYPTION);
        video.sampleData(new ParsableByteArray(new byte[]{9}), 1);
        video.sampleMetadata(0, C.BUFFER_FLAG_ENCRYPTED, 2, 0, null);
        second.format(elFormat());
        assertEquals(List.of(TrackOutput.SAMPLE_DATA_PART_ENCRYPTION, TrackOutput.SAMPLE_DATA_PART_MAIN),
                sink.tracks.get(0).parts);
    }

    @Test
    public void realMp4ExtractorJoinsDtdlFromTrailingMoovDvccWithoutMutatingInitializationData() throws Exception {
        byte[] blSample = lengthPrefixedNal(new byte[]{0x26, 0x01, 0x11, 0x22});
        byte[] elSample = concat(
                lengthPrefixedNal(new byte[]{0x26, 0x01, 0x33, 0x44}),
                lengthPrefixedNal(new byte[]{0x7C, 0x01, 0x19, 0x08, 0x09}));
        // dvcC: major=1 minor=0 profile=7 level=1 rpu=1 el=1 bl=0 -> flags=6 (EL-only).
        byte[] mp4 = buildDualTrackMp4(blSample, elSample, "dvcC",
                new byte[]{1, 0, 0x0E, 0x0E, 0x60, 0, 0, 0}, false, false);
        var sink = runWrappedExtractor(new Mp4Extractor(SubtitleParser.Factory.UNSUPPORTED), mp4);
        assertEquals("Real MP4 DTDL with dvcC flags=6 must join into one video track", 1, sink.tracks.size());
        var merged = sink.tracks.get(0);
        assertEquals(MimeTypes.VIDEO_DOLBY_VISION, merged.format.sampleMimeType);
        assertEquals("dvhe.07.01", merged.format.codecs);
        assertEquals("MP4 initializationData layout must stay untouched for vendor decoders",
                0, merged.format.initializationData.size());
        assertEquals(1, merged.samples.size());
        assertTrue(hasAnnexBNalType(merged.samples.get(0).data, 63));
        assertTrue(hasAnnexBNalType(merged.samples.get(0).data, 62));
    }

    @Test
    public void realMp4ExtractorRefusesToJoinSelfContainedP7WithBlPresentDvcc() throws Exception {
        byte[] blSample = lengthPrefixedNal(new byte[]{0x26, 0x01, 0x11, 0x22});
        byte[] p7Sample = concat(
                lengthPrefixedNal(new byte[]{0x26, 0x01, 0x55, 0x66}),
                lengthPrefixedNal(new byte[]{0x7C, 0x01, 0x19, 0x08, 0x09}));
        // dvcC: profile=7 level=1 rpu=1 el=1 bl=1 -> flags=7 (self-contained STDL P7).
        byte[] mp4 = buildDualTrackMp4(blSample, p7Sample, "dvcC",
                new byte[]{1, 0, 0x0E, 0x0F, 0x60, 0, 0, 0}, false, false);
        var sink = runWrappedExtractor(new Mp4Extractor(SubtitleParser.Factory.UNSUPPORTED), mp4);
        assertEquals("Independent HEVC + STDL P7 MP4 tracks must not be collapsed", 2, sink.tracks.size());
        assertEquals(1, sink.tracks.get(0).samples.size());
        assertEquals(1, sink.tracks.get(1).samples.size());
    }

    @Test
    public void realFragmentedMp4ExtractorHonorsDvvcFlagsRegardlessOfTkhdOrder() throws Exception {
        byte[] blSample = lengthPrefixedNal(new byte[]{0x26, 0x01, 0x11, 0x22});
        byte[] elSample = concat(
                lengthPrefixedNal(new byte[]{0x26, 0x01, 0x33, 0x44}),
                lengthPrefixedNal(new byte[]{0x7C, 0x01, 0x19, 0x08, 0x09}));
        // tkhd placed AFTER mdia inside trak; dvvC flags=6 must join, flags=7 must stay separate.
        byte[] dtdlFmp4 = buildDualTrackMp4(blSample, elSample, "dvvC",
                new byte[]{1, 0, 0x0E, 0x0E, 0x60, 0, 0, 0}, true, true);
        var dtdlSink = runWrappedExtractor(new FragmentedMp4Extractor(SubtitleParser.Factory.UNSUPPORTED), dtdlFmp4);
        assertEquals("Real fMP4 DTDL with dvvC flags=6 must join", 1, dtdlSink.tracks.size());
        assertEquals(1, dtdlSink.tracks.get(0).samples.size());
        assertTrue(hasAnnexBNalType(dtdlSink.tracks.get(0).samples.get(0).data, 63));
        assertTrue(hasAnnexBNalType(dtdlSink.tracks.get(0).samples.get(0).data, 62));

        byte[] stdlFmp4 = buildDualTrackMp4(blSample, elSample, "dvvC",
                new byte[]{1, 0, 0x0E, 0x0F, 0x60, 0, 0, 0}, true, true);
        var stdlSink = runWrappedExtractor(new FragmentedMp4Extractor(SubtitleParser.Factory.UNSUPPORTED), stdlFmp4);
        assertEquals("Real fMP4 self-contained P7 with flags=7 must stay 2 tracks", 2, stdlSink.tracks.size());
    }

    private static RecordingExtractorOutput runWrappedExtractor(Extractor raw, byte[] bytes) throws Exception {
        RecordingExtractorOutput sink = new RecordingExtractorOutput();
        Extractor extractor = DolbyVisionP81ExtractorsFactory.wrapExtractorForTesting(
                raw, null, (src, fb) -> DolbyVisionP81ExtractorsFactory.PlaybackPath.NATIVE, null);
        extractor.init(sink);
        PositionHolder pos = new PositionHolder();
        long offset = 0;
        int steps = 0;
        while (steps++ < 10_000) {
            int start = (int) offset;
            int[] cursor = {start};
            DefaultExtractorInput input = new DefaultExtractorInput((buf, off, len) -> {
                if (cursor[0] >= bytes.length) return C.RESULT_END_OF_INPUT;
                int n = Math.min(len, bytes.length - cursor[0]);
                System.arraycopy(bytes, cursor[0], buf, off, n);
                cursor[0] += n;
                return n;
            }, offset, bytes.length);
            int result = extractor.read(input, pos);
            if (result == Extractor.RESULT_END_OF_INPUT) break;
            if (result == Extractor.RESULT_SEEK) offset = pos.position;
            else offset = input.getPosition();
        }
        assertTrue("Extractor must finish cleanly", steps < 10_000);
        return sink;
    }

    private static boolean hasAnnexBNalType(byte[] sample, int nalType) {
        for (int i = 0; i + 4 < sample.length; i++) {
            if (sample[i] == 0 && sample[i + 1] == 0 && sample[i + 2] == 1) {
                if (((sample[i + 3] >> 1) & 0x3F) == nalType) return true;
            }
        }
        return false;
    }

    private static byte[] lengthPrefixedNal(byte[] nal) {
        ByteBuffer bb = ByteBuffer.allocate(4 + nal.length);
        bb.putInt(nal.length).put(nal);
        return bb.array();
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] p : parts) out.write(p, 0, p.length);
        return out.toByteArray();
    }

    private static byte[] box(String type, byte[]... payloads) {
        int size = 8;
        for (byte[] p : payloads) size += p.length;
        ByteBuffer bb = ByteBuffer.allocate(size);
        bb.putInt(size).put(type.getBytes(StandardCharsets.US_ASCII));
        for (byte[] p : payloads) bb.put(p);
        return bb.array();
    }

    private static byte[] fullBox(String type, int version, int flags, byte[]... payloads) {
        byte[] vf = {(byte) version, (byte) ((flags >> 16) & 0xFF), (byte) ((flags >> 8) & 0xFF), (byte) (flags & 0xFF)};
        byte[][] all = new byte[payloads.length + 1][];
        all[0] = vf;
        System.arraycopy(payloads, 0, all, 1, payloads.length);
        return box(type, all);
    }

    private static byte[] buildDualTrackMp4(
            byte[] blSample, byte[] elSample, String dvBoxType, byte[] dvConfig,
            boolean fragmented, boolean tkhdAfterMdia) {
        byte[] ftyp = box("ftyp", "isom".getBytes(StandardCharsets.US_ASCII), new byte[]{0, 0, 2, 0},
                "isom".getBytes(StandardCharsets.US_ASCII), "iso2".getBytes(StandardCharsets.US_ASCII));
        byte[] mvhd = fullBox("mvhd", 0, 0, ByteBuffer.allocate(96)
                .putInt(0).putInt(0).putInt(1000).putInt(fragmented ? 0 : 1000)
                .putInt(0x00010000).putShort((short) 0x0100).put(new byte[10])
                .putInt(0x00010000).putInt(0).putInt(0).putInt(0).putInt(0x00010000).putInt(0)
                .putInt(0).putInt(0).putInt(0x40000000).put(new byte[24]).putInt(3).array());
        byte[] hvcC = new byte[23];
        hvcC[0] = 1;
        hvcC[21] = (byte) 0xFF;
        hvcC[22] = 0;
        int mdatHeader = 8;
        int blOffset = ftyp.length + mdatHeader;
        int elOffset = blOffset + blSample.length;
        byte[] blTrak = buildVideoTrak(1, 320, 180, "hvc1", hvcC, null, null,
                fragmented ? 0 : blSample.length, fragmented ? 0 : blOffset, tkhdAfterMdia);
        byte[] elTrak = buildVideoTrak(2, 160, 90, "dvhe", hvcC, dvBoxType, dvConfig,
                fragmented ? 0 : elSample.length, fragmented ? 0 : elOffset, tkhdAfterMdia);
        if (!fragmented) {
            byte[] mdat = box("mdat", blSample, elSample);
            byte[] moov = box("moov", mvhd, blTrak, elTrak);
            return concat(ftyp, mdat, moov);
        }
        byte[] trex1 = fullBox("trex", 0, 0, ByteBuffer.allocate(20).putInt(1).putInt(1).putInt(0).putInt(0).putInt(0).array());
        byte[] trex2 = fullBox("trex", 0, 0, ByteBuffer.allocate(20).putInt(2).putInt(1).putInt(0).putInt(0).putInt(0).array());
        byte[] moov = box("moov", mvhd, blTrak, elTrak, box("mvex", trex1, trex2));
        byte[] mfhd = fullBox("mfhd", 0, 0, ByteBuffer.allocate(4).putInt(1).array());
        byte[] tfhd1 = fullBox("tfhd", 0, 0x020000, ByteBuffer.allocate(4).putInt(1).array());
        byte[] tfhd2 = fullBox("tfhd", 0, 0x020000, ByteBuffer.allocate(4).putInt(2).array());
        byte[] tfdt = fullBox("tfdt", 1, 0, ByteBuffer.allocate(8).putLong(0).array());
        byte[] traf1Dummy = box("traf", tfhd1, tfdt, fullBox("trun", 0, 0x0201, ByteBuffer.allocate(12).putInt(1).putInt(0).putInt(blSample.length).array()));
        byte[] traf2Dummy = box("traf", tfhd2, tfdt, fullBox("trun", 0, 0x0201, ByteBuffer.allocate(12).putInt(1).putInt(0).putInt(elSample.length).array()));
        int moofSize = box("moof", mfhd, traf1Dummy, traf2Dummy).length;
        byte[] traf1 = box("traf", tfhd1, tfdt, fullBox("trun", 0, 0x0201, ByteBuffer.allocate(12).putInt(1).putInt(moofSize + 8).putInt(blSample.length).array()));
        byte[] traf2 = box("traf", tfhd2, tfdt, fullBox("trun", 0, 0x0201, ByteBuffer.allocate(12).putInt(1).putInt(moofSize + 8 + blSample.length).putInt(elSample.length).array()));
        byte[] moof = box("moof", mfhd, traf1, traf2);
        byte[] mdat = box("mdat", blSample, elSample);
        return concat(ftyp, moov, moof, mdat);
    }

    private static byte[] buildVideoTrak(
            int trackId, int width, int height, String entryType, byte[] hvcC,
            @Nullable String dvBoxType, @Nullable byte[] dvConfig,
            int sampleSize, int sampleOffset, boolean tkhdAfterMdia) {
        byte[] tkhd = fullBox("tkhd", 0, 3, ByteBuffer.allocate(80)
                .putInt(0).putInt(0).putInt(trackId).putInt(0).putInt(sampleSize > 0 ? 1000 : 0)
                .put(new byte[8]).putShort((short) 0).putShort((short) 0).putShort((short) 0).putShort((short) 0)
                .putInt(0x00010000).putInt(0).putInt(0).putInt(0).putInt(0x00010000).putInt(0)
                .putInt(0).putInt(0).putInt(0x40000000)
                .putInt(width << 16).putInt(height << 16).array());
        byte[] mdhd = fullBox("mdhd", 0, 0, ByteBuffer.allocate(20)
                .putInt(0).putInt(0).putInt(1000).putInt(sampleSize > 0 ? 1000 : 0).putShort((short) 0x55C4).putShort((short) 0).array());
        byte[] hdlr = fullBox("hdlr", 0, 0, concat(new byte[4], "vide".getBytes(StandardCharsets.US_ASCII), new byte[12], new byte[]{0}));
        ByteBuffer entryHeader = ByteBuffer.allocate(78);
        entryHeader.putShort(6, (short) 1);
        entryHeader.putShort(24, (short) width);
        entryHeader.putShort(26, (short) height);
        entryHeader.putInt(28, 0x00480000);
        entryHeader.putInt(32, 0x00480000);
        entryHeader.putShort(40, (short) 1);
        entryHeader.putShort(74, (short) 0x0018);
        entryHeader.putShort(76, (short) -1);
        byte[] hvcCBox = box("hvcC", hvcC);
        byte[] sampleEntry = dvBoxType != null && dvConfig != null
                ? box(entryType, entryHeader.array(), hvcCBox, box(dvBoxType, dvConfig))
                : box(entryType, entryHeader.array(), hvcCBox);
        byte[] stsd = fullBox("stsd", 0, 0, ByteBuffer.allocate(4).putInt(1).array(), sampleEntry);
        byte[] stts = fullBox("stts", 0, 0, sampleSize > 0
                ? ByteBuffer.allocate(12).putInt(1).putInt(1).putInt(42).array()
                : ByteBuffer.allocate(4).putInt(0).array());
        byte[] stsc = fullBox("stsc", 0, 0, sampleSize > 0
                ? ByteBuffer.allocate(16).putInt(1).putInt(1).putInt(1).putInt(1).array()
                : ByteBuffer.allocate(4).putInt(0).array());
        byte[] stsz = fullBox("stsz", 0, 0, sampleSize > 0
                ? ByteBuffer.allocate(12).putInt(0).putInt(1).putInt(sampleSize).array()
                : ByteBuffer.allocate(8).putInt(0).putInt(0).array());
        byte[] stco = fullBox("stco", 0, 0, sampleSize > 0
                ? ByteBuffer.allocate(8).putInt(1).putInt(sampleOffset).array()
                : ByteBuffer.allocate(4).putInt(0).array());
        byte[] stbl = box("stbl", stsd, stts, stsc, stsz, stco);
        byte[] vmhd = fullBox("vmhd", 0, 1, new byte[8]);
        byte[] dinf = box("dinf", fullBox("dref", 0, 0, ByteBuffer.allocate(4).putInt(1).array(), fullBox("url ", 0, 1)));
        byte[] mdia = box("mdia", mdhd, hdlr, box("minf", vmhd, dinf, stbl));
        return tkhdAfterMdia ? box("trak", mdia, tkhd) : box("trak", tkhd, mdia);
    }

    private static Format blFormat() {
        return new Format.Builder()
                .setSampleMimeType(MimeTypes.VIDEO_H265)
                .setCodecs("hvc1.2.4.L153.B0")
                .setWidth(3840)
                .setHeight(2160)
                .build();
    }

    private static Format elFormat() {
        return new Format.Builder()
                .setSampleMimeType(MimeTypes.VIDEO_DOLBY_VISION)
                .setCodecs("dvhe.07.06")
                .setInitializationData(List.of(new byte[0], new byte[0],
                        new byte[]{1, 0, 14, 0x36, 0x60}))
                .setWidth(1920)
                .setHeight(1080)
                .build();
    }

    private static void writeSample(TrackOutput out, long timeUs, int flags, byte[] bytes) {
        out.sampleData(new ParsableByteArray(bytes), bytes.length, TrackOutput.SAMPLE_DATA_PART_MAIN);
        out.sampleMetadata(timeUs, flags, bytes.length, 0, null);
    }

    private static final class RecordingExtractorOutput implements ExtractorOutput {
        final List<RecordingTrackOutput> tracks = new ArrayList<>();
        boolean ended;

        @Override
        public TrackOutput track(int id, int type) {
            RecordingTrackOutput track = new RecordingTrackOutput(id);
            tracks.add(track);
            return track;
        }

        @Override
        public void endTracks() {
            ended = true;
        }

        @Override
        public void seekMap(SeekMap seekMap) {
        }
    }

    private static final class RecordingTrackOutput implements TrackOutput {
        final int id;
        @Nullable Format format;
        final List<RecordedSample> samples = new ArrayList<>();
        final List<Integer> parts = new ArrayList<>();
        private byte[] buf = new byte[0];

        RecordingTrackOutput(int id) {
            this.id = id;
        }

        @Override
        public void format(Format format) {
            this.format = format;
        }

        @Override
        public int sampleData(DataReader input, int length, boolean allowEndOfInput, int part)
                throws IOException {
            byte[] tmp = new byte[length];
            int read = input.read(tmp, 0, length);
            if (read > 0) append(tmp, 0, read);
            return read;
        }

        @Override
        public void sampleData(ParsableByteArray data, int length, int part) {
            parts.add(part);
            append(data.getData(), data.getPosition(), length);
            data.skipBytes(length);
        }

        @Override
        public void sampleMetadata(
                long timeUs, int flags, int size, int offset, @Nullable CryptoData cryptoData) {
            samples.add(new RecordedSample(timeUs, flags, Arrays.copyOf(buf, buf.length)));
            buf = new byte[0];
        }

        private void append(byte[] src, int off, int len) {
            int old = buf.length;
            buf = Arrays.copyOf(buf, old + len);
            System.arraycopy(src, off, buf, old, len);
        }
    }

    private record RecordedSample(long timeUs, int flags, byte[] data) {
    }
}
