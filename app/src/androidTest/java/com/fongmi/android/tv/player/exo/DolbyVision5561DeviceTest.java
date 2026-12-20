package com.fongmi.android.tv.player.exo;

import static org.junit.Assert.*;

import android.hardware.display.DisplayManager;
import android.media.MediaCodecList;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.Display;

import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Assume;
import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Opt-in device verification; fixture files are supplied externally, never commercial assets. */
public class DolbyVision5561DeviceTest {
    private static final String TAG = "DV7-5561-VERIFY";

    private static void assumeEnabled() {
        String directory = InstrumentationRegistry.getArguments().getString("dv7FixtureDir");
        Assume.assumeTrue("Supply -e dv7FixtureDir with the documented test fixtures",
                directory != null && !directory.isEmpty());
    }

    private static File fixture(String name) {
        assumeEnabled();
        String directory = InstrumentationRegistry.getArguments().getString("dv7FixtureDir");
        File file = new File(directory, name);
        assertTrue("Missing nonempty fixture " + file, file.isFile() && file.length() > 0);
        return file;
    }

    private static void report(String kind, String message) {
        String text = "DV7_DEVICE " + kind + " " + message;
        Log.i(TAG, text);
        Bundle result = new Bundle();
        result.putString("stream", text + "\n");
        InstrumentationRegistry.getInstrumentation().sendStatus(2, result);
    }

    @Test public void realDeviceCapabilitiesAndNativeBridge() throws Exception {
        assumeEnabled();
        Assume.assumeTrue("RPU bridge requires API 26+", Build.VERSION.SDK_INT >= 26);
        var context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Display display = ((DisplayManager) context.getSystemService("display"))
                .getDisplay(Display.DEFAULT_DISPLAY);
        int[] hdrTypes = display.getHdrCapabilities().getSupportedHdrTypes();
        List<String> codecs = new ArrayList<>();
        for (var codec : new MediaCodecList(MediaCodecList.ALL_CODECS).getCodecInfos()) {
            if (codec.isEncoder()) continue;
            for (String type : codec.getSupportedTypes()) {
                if (type.equals(MimeTypes.VIDEO_H265) || type.equals(MimeTypes.VIDEO_DOLBY_VISION)) {
                    StringBuilder levels = new StringBuilder();
                    for (var level : codec.getCapabilitiesForType(type).profileLevels)
                        levels.append(level.profile).append(":").append(level.level).append(",");
                    codecs.add(codec.getName() + "/" + type + "/" + levels);
                }
            }
        }
        var dvDecoders = MediaCodecSelector.DEFAULT.getDecoderInfos(MimeTypes.VIDEO_DOLBY_VISION, false, false);
        var support = DolbyVisionCapabilityPolicy.inspectDisplayDolbyVisionSupport(context);
        var probe = ExoDv5Native.probe();
        boolean bridge = ExoDv5Native.isRpuBridgeAvailable();
        report("CAPABILITIES", "api=" + Build.VERSION.SDK_INT + " model=" + Build.MODEL
                + " abi=" + Arrays.toString(Build.SUPPORTED_ABIS)
                + " hdr=" + Arrays.toString(hdrTypes) + " dvDisplay=" + support
                + " dvDecoders=" + dvDecoders.size() + " codecs=" + codecs
                + " native=" + probe + " rpuBridge=" + bridge);
        assertTrue("Packaged ARM libdovi JNI must load and probe even without DV/Vulkan output", bridge);
        if ("true".equals(InstrumentationRegistry.getArguments().getString("dv7ExpectedNoDv"))) {
            assertTrue("Expected emulator has no DV decoder", dvDecoders.isEmpty());
            assertEquals(DolbyVisionCapabilityPolicy.DisplaySupport.UNSUPPORTED, support);
            Format source = new Format.Builder().setSampleMimeType(MimeTypes.VIDEO_DOLBY_VISION)
                    .setCodecs("dvhe.07.01").setWidth(320).setHeight(180).setFrameRate(24).build();
            var filtered = DolbyVisionCapabilityPolicy.selectorForFormat(MediaCodecSelector.DEFAULT, source)
                    .getDecoderInfos(MimeTypes.VIDEO_DOLBY_VISION, false, false);
            assertTrue("No phantom DV7 decoder may be introduced", filtered.isEmpty());
        }
    }

    @Test public void validFelAndMelRoundTripAndBounds() throws Exception {
        assumeEnabled();
        assertTrue("Native RPU bridge required", ExoDv5Native.isRpuBridgeAvailable());
        for (String type : new String[]{"fel", "mel"}) {
            byte[] rpu = Files.readAllBytes(fixture("p7-" + type + ".rpu").toPath());
            byte[] original = rpu.clone();
            var source = ExoDv5Native.inspectRpu(rpu, 0, rpu.length);
            assertEquals("Upstream RPU profile", 7, source.guessedProfile());
            assertEquals("Upstream RPU EL type", type.toUpperCase(java.util.Locale.US), source.elLabel());
            for (int mode : new int[]{2, 4}) {
                byte[] converted = ExoDv5Native.convertRpu(rpu, 0, rpu.length, mode);
                assertNotNull("Valid " + type + " mode=" + mode + " must convert", converted);
                assertTrue("Bounded nonempty output", converted.length >= 3
                        && converted.length <= ExoDv5Native.MAX_RPU_NAL_BYTES);
                assertEquals("Normalized UNSPEC62", 0x7c, converted[0] & 0xff);
                assertEquals("Converted profile must be P8", 8,
                        ExoDv5Native.inspectRpu(converted, 0, converted.length).guessedProfile());
                report("RPU", "type=" + type + " source=" + source + " mode=" + mode
                        + " inputBytes=" + rpu.length + " outputBytes=" + converted.length + " outProfile=8");
            }
            assertArrayEquals("JNI must not mutate caller input", original, rpu);
            byte[] padded = new byte[rpu.length + 9];
            System.arraycopy(rpu, 0, padded, 5, rpu.length);
            assertEquals(source, ExoDv5Native.inspectRpu(padded, 5, rpu.length));
            assertNotNull(ExoDv5Native.convertRpu(padded, 5, rpu.length, 2));
            assertNull(ExoDv5Native.convertRpu(rpu, Integer.MAX_VALUE, 2, 2));
            assertNull(ExoDv5Native.convertRpu(rpu, 0, Integer.MAX_VALUE, 2));
            assertNull(ExoDv5Native.convertRpu(rpu, -1, rpu.length, 2));
            assertNull(ExoDv5Native.convertRpu(rpu, 0, rpu.length, 5));
            assertNull(ExoDv5Native.convertRpu(new byte[]{0, 0, 0}, 0, 3, 2));
        }
    }
    @Test public void realContainerExtractionNativeAndP81() throws Exception {
        assumeEnabled();
        String containers = InstrumentationRegistry.getArguments().getString("dv7Containers",
                "p7-stdl.mp4,p7-dtdl.mp4,p7-stdl.mkv,p7-dual.ts");
        for (String name : containers.split(",")) {
            File file = fixture(name);
            RecordingOutput original = extract(file, null, null);
            RecordingTrack base = original.videoBase();
            assertNotNull("Original video track for " + name, base);
            assertTrue("At least 8 seconds/24 fps fixture " + name, base.pts.size() >= 192);
            boolean dual = name.contains("dtdl") || name.endsWith(".ts");
            for (var path : new DolbyVisionP81ExtractorsFactory.PlaybackPath[]{
                    DolbyVisionP81ExtractorsFactory.PlaybackPath.NATIVE,
                    DolbyVisionP81ExtractorsFactory.PlaybackPath.P81}) {
                ExoDolbyVisionPlaybackState state = new ExoDolbyVisionPlaybackState();
                RecordingOutput output = extract(file, path, state);
                RecordingTrack video = output.videoBase();
                assertNotNull("Transformed video track " + name + " " + path, video);
                assertEquals("BL frame count/decode order/PTS must survive " + name + " " + path,
                        base.pts, video.pts);
                assertEquals("Only one output video track", 1, output.videoCount());
                assertEquals(MimeTypes.VIDEO_DOLBY_VISION, video.format.sampleMimeType);
                assertTrue("Correct output codec " + video.format.codecs, video.format.codecs != null
                        && video.format.codecs.startsWith(path == DolbyVisionP81ExtractorsFactory.PlaybackPath.P81
                                ? "dvhe.08." : "dvhe.07."));
                assertEquals("Real paired state", dual, state.snapshot().dualLayerJoined());
                assertTrue("Real emitted RPU classification", !state.snapshot().rpuElType().isEmpty());
                assertEquals("Conversion activation", path == DolbyVisionP81ExtractorsFactory.PlaybackPath.P81,
                        state.snapshot().p81ConversionActive());
                assertEquals("Native activation", path == DolbyVisionP81ExtractorsFactory.PlaybackPath.NATIVE,
                        state.snapshot().nativePassthroughActive());
                assertTrue("Every output sample contains one RPU", video.rpuSamples == video.pts.size());
                if (path == DolbyVisionP81ExtractorsFactory.PlaybackPath.P81) {
                    assertEquals("P81 must not carry EL video", 0, video.elSamples);
                    assertEquals("JNI-validated emitted RPU profile", 8, video.firstRpuProfile);
                } else if (dual) {
                    assertTrue("Native dual output includes UNSPEC63", video.elSamples > 0);
                }
                report("EXTRACT", "file=" + name + " path=" + path + " originalTracks="
                        + original.videoCount() + " frames=" + video.pts.size() + " bytes=" + video.bytes
                        + " codecs=" + video.format.codecs + " rpuSamples=" + video.rpuSamples
                        + " elSamples=" + video.elSamples + " firstRpuProfile=" + video.firstRpuProfile
                        + " dualJoined=" + state.snapshot().dualLayerJoined()
                        + " elType=" + state.snapshot().rpuElType());
            }
        }
    }

    private static RecordingOutput extract(File file,
            DolbyVisionP81ExtractorsFactory.PlaybackPath forcedPath,
            ExoDolbyVisionPlaybackState state) throws Exception {
        var candidates = new androidx.media3.extractor.DefaultExtractorsFactory()
                .createExtractors(android.net.Uri.fromFile(file), java.util.Map.of());
        for (int i = 0; i < candidates.length; i++) {
            if (candidates[i] instanceof androidx.media3.extractor.mkv.MatroskaExtractor)
                candidates[i] = new androidx.media3.extractor.mkv.MatroskaExtractor(
                        new androidx.media3.extractor.text.DefaultSubtitleParserFactory(),
                        androidx.media3.extractor.mkv.MatroskaExtractor.FLAG_EMIT_RAW_SUBTITLE_DATA, true);
        }
        RecordingOutput result = new RecordingOutput();
        androidx.media3.extractor.Extractor selected = null;
        try (java.io.RandomAccessFile reader = new java.io.RandomAccessFile(file, "r")) {
            for (var candidate : candidates) {
                reader.seek(0);
                var sniffInput = new androidx.media3.extractor.DefaultExtractorInput(
                        reader::read, 0, reader.length());
                if (candidate.sniff(sniffInput)) { selected = candidate; break; }
            }
            assertNotNull("Recognized real container " + file, selected);
            var wrapped = forcedPath == null ? null
                    : DolbyVisionP81ExtractorsFactory.createExtractorOutputForTesting(
                            result, state, (format, fallback) -> forcedPath, null);
            selected.init(wrapped == null ? result : wrapped);
            reader.seek(0);
            var input = new androidx.media3.extractor.DefaultExtractorInput(reader::read, 0, reader.length());
            var position = new androidx.media3.extractor.PositionHolder();
            int steps = 0;
            for (;;) {
                assertTrue("Bounded extractor progress", ++steps < 100_000);
                int read = selected.read(input, position);
                if (read == androidx.media3.extractor.Extractor.RESULT_END_OF_INPUT) break;
                if (read == androidx.media3.extractor.Extractor.RESULT_SEEK) {
                    reader.seek(position.position);
                    input = new androidx.media3.extractor.DefaultExtractorInput(
                            reader::read, position.position, reader.length());
                }
            }
            if (wrapped != null) wrapped.onEndOfInput();
        } finally {
            for (var candidate : candidates) candidate.release();
        }
        return result;
    }

    private static final class RecordingOutput implements androidx.media3.extractor.ExtractorOutput {
        final java.util.Map<Integer, RecordingTrack> tracks = new java.util.LinkedHashMap<>();
        @Override public androidx.media3.extractor.TrackOutput track(int id, int type) {
            return tracks.computeIfAbsent(id, ignored -> new RecordingTrack(type));
        }
        @Override public void endTracks() {}
        @Override public void seekMap(androidx.media3.extractor.SeekMap seekMap) {}
        int videoCount() { return (int) tracks.values().stream().filter(t -> t.type == C.TRACK_TYPE_VIDEO).count(); }
        RecordingTrack videoBase() {
            return tracks.values().stream().filter(t -> t.type == C.TRACK_TYPE_VIDEO && t.format != null)
                    .max(java.util.Comparator.comparingInt(t -> t.format.width * t.format.height)).orElse(null);
        }
    }

    private static final class RecordingTrack implements androidx.media3.extractor.TrackOutput {
        final int type;
        final List<Long> pts = new ArrayList<>();
        final java.io.ByteArrayOutputStream pending = new java.io.ByteArrayOutputStream();
        Format format;
        long bytes;
        int rpuSamples, elSamples, firstRpuProfile;
        RecordingTrack(int type) { this.type = type; }
        @Override public void durationUs(long durationUs) {}
        @Override public void format(Format format) { this.format = format; }
        @Override public int sampleData(androidx.media3.common.DataReader input, int length,
                boolean allowEndOfInput, int sampleDataPart) throws java.io.IOException {
            byte[] buffer = new byte[Math.min(length, 64 * 1024)];
            int read = input.read(buffer, 0, buffer.length);
            if (read < 0 && !allowEndOfInput) throw new java.io.EOFException();
            if (read > 0 && sampleDataPart == SAMPLE_DATA_PART_MAIN) pending.write(buffer, 0, read);
            return read;
        }
        @Override public void sampleData(androidx.media3.common.util.ParsableByteArray input,
                int length, int sampleDataPart) {
            if (sampleDataPart == SAMPLE_DATA_PART_MAIN) pending.write(input.getData(), input.getPosition(), length);
            input.skipBytes(length);
        }
        @Override public void sampleMetadata(long timeUs, int flags, int size, int offset, CryptoData cryptoData) {
            byte[] data = pending.toByteArray();
            int end = data.length - offset;
            assertTrue("Complete sample data", end >= size);
            byte[] sample = Arrays.copyOfRange(data, end - size, end);
            pts.add(timeUs); bytes += size;
            boolean hasRpu = false, hasEl = false;
            for (int i = 0; i + 5 < sample.length; i++) {
                int startCode = sample[i] == 0 && sample[i + 1] == 0
                        ? (sample[i + 2] == 1 ? 3 : sample[i + 2] == 0 && sample[i + 3] == 1 ? 4 : 0) : 0;
                if (startCode == 0) continue;
                int nalStart = i + startCode;
                int type = (sample[nalStart] & 0x7e) >> 1;
                hasEl |= type == 63;
                if (type == 62) {
                    hasRpu = true;
                    if (firstRpuProfile == 0) {
                        int nalEnd = sample.length;
                        for (int j = nalStart + 2; j + 3 < sample.length; j++) {
                            if (sample[j] == 0 && sample[j + 1] == 0
                                    && (sample[j + 2] == 1 || sample[j + 2] == 0 && sample[j + 3] == 1)) {
                                nalEnd = j; break;
                            }
                        }
                        firstRpuProfile = ExoDv5Native.inspectRpu(sample, nalStart, nalEnd - nalStart).guessedProfile();
                    }
                }
                i = nalStart + 1;
            }
            if (hasRpu) rpuSamples++;
            if (hasEl) elSamples++;
            pending.reset();
            pending.write(data, end, offset);
        }
    }
    @Test public void realEngineHdr10PlaybackAndSeek() throws Exception {
        assumeEnabled();
        var prefs = com.github.catvod.utils.Prefers.getPrefers();
        com.fongmi.android.tv.setting.PlaybackPerformanceSetting.getDv7HandlingMode();
        var saved = new java.util.HashMap<String, Object>(prefs.getAll());
        var setting = com.fongmi.android.tv.setting.PlaybackPerformanceSetting.DV7_HANDLING_HDR10;
        com.fongmi.android.tv.setting.PlaybackPerformanceSetting.putDv7HandlingMode(setting);
        List<String> changed = new ArrayList<>();
        for (var entry : prefs.getAll().entrySet()) {
            if (!java.util.Objects.equals(saved.get(entry.getKey()), entry.getValue())) changed.add(entry.getKey());
        }
        try {
            String containers = InstrumentationRegistry.getArguments().getString("dv7Playback",
                    "p7-base.mp4,p7-stdl.mp4,p7-dtdl.mp4,p7-stdl.mkv,p7-dual.ts,hls/master.m3u8");
            for (String name : containers.split(",")) {
                playAndSeek(fixture(name), name);
            }
        } finally {
            var editor = prefs.edit();
            for (String key : changed) {
                Object value = saved.get(key);
                if (value == null) editor.remove(key);
                else if (value instanceof Integer v) editor.putInt(key, v);
                else if (value instanceof Boolean v) editor.putBoolean(key, v);
                else if (value instanceof String v) editor.putString(key, v);
                else if (value instanceof Long v) editor.putLong(key, v);
                else if (value instanceof Float v) editor.putFloat(key, v);
                else if (value instanceof java.util.Set<?>) editor.putStringSet(key,
                        new java.util.HashSet<>((java.util.Set<String>) value));
                else throw new AssertionError("Unexpected preference type " + key);
            }
            assertTrue("Restore only keys changed by test", editor.commit());
            for (String key : changed) assertEquals("Preference restored " + key, saved.get(key), prefs.getAll().get(key));
        }
    }

    private static void playAndSeek(File file, String name) throws Exception {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        var monitor = instrumentation.addMonitor(
                com.fongmi.android.tv.player.exo.ass.AssPrototypeActivity.class.getName(), null, false);
        com.fongmi.android.tv.player.exo.ass.AssPrototypeActivity activity = null;
        try {
            String uri = android.net.Uri.fromFile(file).toString();
            boolean software = "soft".equals(InstrumentationRegistry.getArguments().getString("dv7Decode"));
            try (var fd = instrumentation.getUiAutomation().executeShellCommand(
                    "am start -W -f 0x10008000 -n " + instrumentation.getTargetContext().getPackageName()
                    + "/.player.exo.ass.AssPrototypeActivity --ez no_subtitle true --ez enabled false --es video "
                    + (software ? "asset:///exo-ass/sample-fonts.mkv" : uri));
                 var output = new java.io.FileInputStream(fd.getFileDescriptor())) {
                byte[] drain = new byte[4096];
                while (output.read(drain) != -1) {}
            }
            activity = (com.fongmi.android.tv.player.exo.ass.AssPrototypeActivity)
                    monitor.waitForActivityWithTimeout(12_000);
            assertNotNull("Real engine activity launched " + name, activity);
            final var target = activity;
            var first = new java.util.concurrent.CountDownLatch(1);
            var sought = new java.util.concurrent.CountDownLatch(1);
            var error = new java.util.concurrent.atomic.AtomicReference<androidx.media3.common.PlaybackException>();
            var seeking = new java.util.concurrent.atomic.AtomicBoolean();
            androidx.media3.common.Player.Listener listener = new androidx.media3.common.Player.Listener() {
                @Override public void onRenderedFirstFrame() {
                    if (seeking.get()) sought.countDown(); else first.countDown();
                }
                @Override public void onPlayerError(androidx.media3.common.PlaybackException failure) {
                    error.set(failure); first.countDown(); sought.countDown();
                }
            };
            long started = android.os.SystemClock.elapsedRealtime();
            instrumentation.runOnMainSync(() -> {
                if (software) {
                    target.view.setPlayer(null);
                    target.engine.setDecode(com.fongmi.android.tv.player.engine.PlayerEngine.SOFT);
                    target.engine.rebuild(target);
                    target.player = (androidx.media3.exoplayer.ExoPlayer) target.engine.getPlayer();
                    target.view.setPlayer(target.player);
                    target.engine.start(com.fongmi.android.tv.player.engine.PlaySpec.from(
                            "DV7-5561-VERIFY", uri, java.util.Map.of(), androidx.media3.common.MediaMetadata.EMPTY));
                }
                target.player.addListener(listener);
                var counters = target.player.getVideoDecoderCounters();
                if (counters != null && counters.renderedOutputBufferCount > 0) first.countDown();
                if (target.player.getPlayerError() != null) {
                    error.set(target.player.getPlayerError()); first.countDown();
                }
            });
            assertTrue("Decoded first frame within 20 seconds " + name, first.await(20, java.util.concurrent.TimeUnit.SECONDS));
            assertNull("Playback error " + name + ": " + error.get(), error.get());
            long firstMs = android.os.SystemClock.elapsedRealtime() - started;
            int[] before = new int[1];
            instrumentation.runOnMainSync(() -> {
                var format = target.player.getVideoFormat();
                assertNotNull("Selected video format", format);
                assertEquals("HDR10/HEVC output on non-DV emulator", MimeTypes.VIDEO_H265, format.sampleMimeType);
                var counters = target.player.getVideoDecoderCounters();
                assertNotNull("Decoder counters", counters);
                counters.ensureUpdated();
                assertTrue("Actual rendered buffer", counters.renderedOutputBufferCount > 0);
                before[0] = counters.renderedOutputBufferCount;
                report("PLAY", "file=" + name + " firstMs=" + firstMs + " rendered=" + before[0]
                        + " position=" + target.player.getCurrentPosition() + " format=" + format
                        + " details=" + target.engine.getVideoPlaybackDetails());
            });
            screenshot("before-seek-" + name);
            long seekStarted = android.os.SystemClock.elapsedRealtime();
            instrumentation.runOnMainSync(() -> { seeking.set(true); target.player.seekTo(4000); target.player.play(); });
            assertTrue("Post-seek decoded frame within 20 seconds " + name, sought.await(20, java.util.concurrent.TimeUnit.SECONDS));
            assertNull("Post-seek error " + name + ": " + error.get(), error.get());
            long seekMs = android.os.SystemClock.elapsedRealtime() - seekStarted;
            instrumentation.runOnMainSync(() -> {
                var counters = target.player.getVideoDecoderCounters(); counters.ensureUpdated();
                assertTrue("New decoded frame after seek", counters.renderedOutputBufferCount > before[0]);
                assertTrue("Seek reached target", target.player.getCurrentPosition() >= 3950);
                report("SEEK", "file=" + name + " seekMs=" + seekMs + " position=" + target.player.getCurrentPosition()
                        + " rendered=" + counters.renderedOutputBufferCount + " dropped=" + counters.droppedBufferCount
                        + " details=" + target.engine.getVideoPlaybackDetails());
            });
            screenshot("after-seek-" + name);
            instrumentation.runOnMainSync(() -> target.player.removeListener(listener));
        } finally {
            instrumentation.removeMonitor(monitor);
            if (activity != null) {
                final var target = activity;
                instrumentation.runOnMainSync(target::finish);
            }
        }
    }

    private static void screenshot(String name) throws Exception {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        File directory = new File(instrumentation.getTargetContext().getExternalFilesDir(null), "dv7-5561");
        assertTrue("Evidence directory", directory.isDirectory() || directory.mkdirs());
        File file = new File(directory, name.replaceAll("[^a-zA-Z0-9._-]", "_") + ".png");
        android.graphics.Bitmap bitmap = instrumentation.getUiAutomation().takeScreenshot();
        assertNotNull("Screenshot", bitmap);
        try (var output = new java.io.FileOutputStream(file)) {
            assertTrue("Write screenshot", bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output));
        } finally { bitmap.recycle(); }
        report("SCREENSHOT", file.getAbsolutePath());
    }

    @Test public void realReusableHlsSegmentsAndHdr10Retry() throws Exception {
        assumeEnabled();
        RecordingTrack base = extract(fixture("p7-stdl.mp4"), null, null).videoBase();
        for (boolean fallback : new boolean[]{false, true}) {
            var state = new ExoDolbyVisionPlaybackState();
            if (fallback) state.requestHdr10Fallback();
            var output = new RecordingOutput();
            var init = fixture("hls/init.mp4");
            var format = new Format.Builder().setContainerMimeType(MimeTypes.APPLICATION_M3U8)
                    .setSampleMimeType(MimeTypes.VIDEO_DOLBY_VISION).setCodecs("dvhe.07.01")
                    .setWidth(320).setHeight(180).setFrameRate(24).build();
            androidx.media3.exoplayer.hls.HlsMediaChunkExtractor extractor;
            try (var reader = new java.io.RandomAccessFile(init, "r")) {
                var input = new androidx.media3.extractor.DefaultExtractorInput(reader::read, 0, reader.length());
                extractor = new DolbyVisionHlsExtractorFactory(state).createExtractor(
                        android.net.Uri.fromFile(init), format, null,
                        new androidx.media3.common.util.TimestampAdjuster(0), java.util.Map.of(), input,
                        androidx.media3.exoplayer.analytics.PlayerId.UNSET);
            }
            assertTrue("Actual fMP4 extractor is reusable", extractor.isReusable());
            extractor.init(output);
            try {
                for (String name : new String[]{"hls/init.mp4", "hls/seg000.m4s", "hls/seg001.m4s",
                        "hls/seg002.m4s", "hls/seg003.m4s"}) {
                    try (var reader = new java.io.RandomAccessFile(fixture(name), "r")) {
                        var input = new androidx.media3.extractor.DefaultExtractorInput(reader::read, 0, reader.length());
                        int steps = 0;
                        while (extractor.read(input)) assertTrue("HLS extractor makes bounded progress", ++steps < 100_000);
                    }
                }
            } catch (IllegalStateException unsupported) {
                assertFalse("Explicit HDR10 retry must not be rejected", fallback);
                assertTrue("Precise device capability rejection", unsupported.getMessage() != null
                        && unsupported.getMessage().contains("no supported hardware"));
                assertFalse("No fictitious P81 activation", state.snapshot().p81ConversionActive());
                assertFalse("No fictitious native activation", state.snapshot().nativePassthroughActive());
                report("HLS_REJECTED", "no hardware decoder; activeConversion=false reason=" + unsupported.getMessage());
                continue;
            }
            RecordingTrack video = output.videoBase();
            assertNotNull("HLS outputs video", video);
            assertEquals("No init/chunk-EOF loss across 4 actual fMP4 segments", base.pts, video.pts);
            assertEquals("One HLS video track", 1, output.videoCount());
            assertEquals("Only real fallback is active", fallback, state.snapshot().hdr10FallbackActive());
            assertFalse("No falsely active P81 without hardware", state.snapshot().p81ConversionActive());
            assertEquals(fallback ? MimeTypes.VIDEO_H265 : MimeTypes.VIDEO_DOLBY_VISION, video.format.sampleMimeType);
            // HDR10 is deliberately a decoder-visible format view, not NAL stripping:
            // existing vendor decoders require original UNSPEC62/63 access units.
            assertEquals("Preserve original RPU in HDR10 view", 192, video.rpuSamples);
            assertEquals("Preserve original EL wrappers in HDR10 view", 192, video.elSamples);
            assertEquals("HDR10 format view preserves sample bytes", base.bytes, video.bytes);
            report("HLS", "fallback=" + fallback + " frames=" + video.pts.size()
                    + " mime=" + video.format.sampleMimeType + " codecs=" + video.format.codecs
                    + " rpu=" + video.rpuSamples + " el=" + video.elSamples + " snapshot=" + state.snapshot());
        }
    }
}
