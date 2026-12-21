package com.fongmi.android.tv.player.exo.ass;

import androidx.media3.common.C;
import androidx.media3.extractor.DefaultExtractorInput;
import androidx.media3.extractor.DiscardingTrackOutput;
import androidx.media3.extractor.ExtractorOutput;
import androidx.media3.extractor.SeekMap;
import androidx.media3.extractor.TrackOutput;
import androidx.test.platform.app.InstrumentationRegistry;
import junit.framework.TestCase;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

/** Real font bytes and production JNI/provider selection; no guessed substitute typeface. */
public class AssAttachmentTest extends TestCase {
    public void testProductionFactoryIsLazyAndReleasesMediaForBothArmFlavors() throws Exception {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        for (boolean tunneling : new boolean[]{false, true}) {
            ExoAssSession session = ExoAssSession.createIfEnabled(
                    instrumentation.getTargetContext(), tunneling);
            assertNotNull("The production factory must also create sessions in a 32-bit process", session);
            try (var source = new FontSource(session, 1)) {
                assertNotNull(source.fonts);
                assertTrue(source.fonts.canRead(1));
                assertFalse(session.diagnostics().nativeAlive());
                assertEquals(0L, session.diagnostics().frames());
                instrumentation.runOnMainSync(session::release);
                assertFalse(source.fonts.canRead(1));
                assertTrue(session.diagnostics().releaseComplete());
                assertNull(session.createMediaFonts());
            } finally {
                instrumentation.runOnMainSync(session::release);
            }
        }
    }

    private byte[] font() throws Exception {
        try (InputStream input = InstrumentationRegistry.getInstrumentation().getContext()
                .getAssets().open("exo-ass/official/Aileron-Regular.otf");
             java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            for (int count; (count = input.read(buffer)) != -1; ) output.write(buffer, 0, count);
            return output.toByteArray();
        }
    }

    public void testUnorderedAttachmentDeduplicationAndClosedMedia() throws Exception {
        AtomicInteger changes = new AtomicInteger();
        AssFontSet set = new AssFontSet(ignored -> changes.incrementAndGet());
        AssFontMatroskaExtractor extractor = new AssFontMatroskaExtractor(
                androidx.media3.extractor.mkv.MatroskaExtractor.FLAG_EMIT_RAW_SUBTITLE_DATA, false, set);
        extractor.init(new ExtractorOutput() {
            @Override public TrackOutput track(int id, int type) { return new DiscardingTrackOutput(); }
            @Override public void endTracks() { }
            @Override public void seekMap(SeekMap map) { }
        });
        byte[] data = font();
        for (int pass = 0; pass < 2; pass++) {
            extractor.startMasterElement(0x61A7, 0, data.length + 100);
            ByteArrayInputStream bytes = new ByteArrayInputStream(data);
            extractor.binaryElement(0x465C, data.length,
                    new DefaultExtractorInput(bytes::read, 0, data.length));
            extractor.stringElement(0x4660, "application/octet-stream");
            extractor.stringElement(0x466E, "renamed-container-attachment.otf");
            extractor.endMasterElement(0x61A7);
        }
        assertEquals(1, changes.get());
        assertEquals(1, set.snapshot().names().length);
        assertTrue(Arrays.equals(data, set.snapshot().data()[0]));
        assertFalse(set.canRead(AssFontSet.MAX_FONT_BYTES + 1));
        set.close();
        set.add("stale.otf", data);
        assertEquals(0, set.snapshot().names().length);
        assertEquals(1, changes.get());
    }

    public void testOldFontWriterCannotMutateReopenedSourceCollection() {
        AtomicInteger changes = new AtomicInteger();
        AssFontSet fonts = new AssFontSet(ignored -> changes.incrementAndGet());
        AssFontSet.Writer oldWriter = fonts.writer();
        oldWriter.add("first", new byte[]{1});
        AssFontSet.Snapshot displayed = fonts.snapshot();
        fonts.close();
        fonts.resetForSourcePreparation();
        oldWriter.add("stale", new byte[]{2, 3});
        oldWriter.reject();
        assertEquals("The displayed generation keeps its immutable snapshot", 1, displayed.bytes());
        assertEquals("Old writes cannot enter the reopened set", 0, fonts.snapshot().bytes());
        assertEquals("Old rejection cannot poison the reopened set", "", fonts.failure());
        assertTrue(fonts.canRead(3));
        fonts.writer().add("next", new byte[]{4, 5});
        assertEquals(2, fonts.snapshot().bytes());
        assertEquals(2, changes.get());
    }

    public void testRuntimeFailureSurvivesResetUntilExplicitRecovery() throws Exception {
        var session = new ExoAssSession(InstrumentationRegistry.getInstrumentation().getTargetContext(), false);
        var stream = stream(120);
        try {
            session.onStream(stream, 1);
            session.onReset(stream, 2, 0);
            session.injectFailure("render-budget");
            session.onReset(stream, 3, 1_000_000);
            assertEquals("injected-render-budget", session.diagnostics().failure());
            session.setEnabled(false);
            session.setEnabled(true);
            assertEquals("", session.diagnostics().failure());
            session.onReset(stream, 4, 0);
            assertEquals("", session.diagnostics().failure());
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(session::release);
        }
    }

    public void testReadAheadDoesNotReplaceTheDisplayedAssInput() throws Exception {
        var session = new ExoAssSession(InstrumentationRegistry.getInstrumentation().getTargetContext(), false);
        var first = stream(1);
        var next = stream(2);
        try {
            session.onStream(first, 1);
            session.onReset(first, 2, 1_000_000);
            assertEquals(first.sequence, session.diagnostics().stream());

            session.onStream(next, 3);
            session.onClock(next, first, 3, 1_500_000, 0, true, false);
            assertEquals("lookahead may read the successor but must keep the displayed ASS stream",
                    first.sequence, session.diagnostics().stream());

            session.onClock(next, next, 3, 2_000_000, 0, true, false);
            assertEquals(next.sequence, session.diagnostics().stream());
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(session::release);
        }
    }

    public void testSourceFontsSurviveRetirementOnlyForTheirDisplayedStream() throws Exception {
        var context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        var session = new ExoAssSession(context, false);
        try (var firstSource = new FontSource(session, 10); var nextSource = new FontSource(session, 20)) {
            firstSource.fonts.add("first", new byte[]{1});
            var first = stream(10);
            var next = stream(20);
            session.onStream(first, 1);
            session.onReset(first, 2, 1_000_000);
            assertEquals(1, session.diagnostics().fontBytes());
            nextSource.fonts.add("next", new byte[]{2, 3});
            assertEquals("Preparing a successor must not replace active fonts", 1, session.diagnostics().fontBytes());
            session.onStream(next, 3);
            session.onClock(next, first, 3, 1_500_000, 0, true, false);
            firstSource.close();
            assertEquals(0, firstSource.fonts.snapshot().bytes());
            assertEquals("Source release is not a presentation fence", 1, session.diagnostics().fontBytes());
            firstSource.fonts.add("stale", new byte[]{4, 5, 6});
            session.onClock(next, next, 3, 2_000_000, 0, true, false);
            assertEquals(2, session.diagnostics().fontBytes());
            nextSource.fonts.add("late", new byte[]{7, 8, 9});
            assertEquals("Late fonts belong only to their selected source", 5, session.diagnostics().fontBytes());
            session.onDisabled(4);
            assertEquals("No-text successors must not retain displayed fonts", 0, session.diagnostics().fontBytes());
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(session::release);
        }
    }

    public void testSameMediaSourceRepreparesWithFreshFontGeneration() throws Exception {
        var session = new ExoAssSession(InstrumentationRegistry.getInstrumentation().getTargetContext(), false);
        try (var source = new FontSource(session, 25)) {
            source.fonts.add("first", new byte[]{1});
            var first = stream(25);
            session.onStream(first, 1);
            session.onReset(first, 2, 0);
            AssFontSet.Writer oldWriter = source.fonts.writer();
            source.close();
            assertEquals(1, session.diagnostics().fontBytes());
            source.prepare(26);
            assertTrue(source.fonts.canRead(3));
            oldWriter.add("stale", new byte[]{2, 3, 4});
            assertEquals("Displayed snapshot survives source reset", 1, session.diagnostics().fontBytes());
            assertEquals(0, source.fonts.snapshot().bytes());
            source.fonts.add("next", new byte[]{5, 6});
            var next = stream(26);
            session.onStream(next, 3);
            session.onReset(next, 4, 0);
            assertEquals(2, session.diagnostics().fontBytes());
            oldWriter.reject();
            assertEquals("Retired extractor cannot poison new media", "", session.diagnostics().failure());
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(session::release);
        }
    }

    public void testCancelledSourceCannotInvalidateCurrentFonts() throws Exception {
        var session = new ExoAssSession(InstrumentationRegistry.getInstrumentation().getTargetContext(), false);
        try (var current = new FontSource(session, 30); var cancelled = new FontSource(session, 40)) {
            current.fonts.add("current", new byte[]{1});
            var stream = stream(30);
            session.onStream(stream, 1);
            session.onReset(stream, 2, 1_000_000);
            cancelled.fonts.add("cancelled", new byte[]{2, 3});
            cancelled.close();
            cancelled.fonts.reject();
            assertEquals(1, session.diagnostics().fontBytes());
            assertEquals("", session.diagnostics().failure());
            assertEquals(stream.sequence, session.diagnostics().stream());
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(session::release);
        }
    }

    public void testUnpreparedSourceDoesNotAcquireSessionFontOwnership() throws Exception {
        var session = new ExoAssSession(InstrumentationRegistry.getInstrumentation().getTargetContext(), false);
        try {
            var fonts = session.createMediaFonts();
            var child = new androidx.media3.exoplayer.source.SingleSampleMediaSource.Factory(
                    () -> new androidx.media3.datasource.ByteArrayDataSource(new byte[]{1}))
                    .createMediaSource(new androidx.media3.common.MediaItem.SubtitleConfiguration.Builder(
                            android.net.Uri.parse("memory:///unprepared.srt"))
                            .setMimeType(androidx.media3.common.MimeTypes.APPLICATION_SUBRIP).build(), 1_000_000);
            session.bindMediaSource(child, fonts);
            var owners = ExoAssSession.class.getDeclaredField("fontOwners");
            owners.setAccessible(true);
            assertTrue("An abandoned source must not be retained by the engine session",
                    ((java.util.Map<?, ?>) owners.get(session)).isEmpty());
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(session::release);
        }
    }

    public void testFailedPeriodCreationReleasesOnlyItsSourceFonts() throws Exception {
        var session = new ExoAssSession(InstrumentationRegistry.getInstrumentation().getTargetContext(), false);
        try (var current = new FontSource(session, 90)) {
            current.fonts.add("current", new byte[]{1});
            var stream = stream(90);
            session.onStream(stream, 1);
            session.onReset(stream, 2, 0);
            AssFontSet rejected = session.createMediaFonts();
            rejected.add("rejected", new byte[]{2, 3});
            var broken = new androidx.media3.exoplayer.source.WrappingMediaSource(current.source) {
                @Override public androidx.media3.exoplayer.source.MediaPeriod createPeriod(
                        androidx.media3.exoplayer.source.MediaSource.MediaPeriodId id,
                        androidx.media3.exoplayer.upstream.Allocator allocator, long positionUs) {
                    throw new IllegalStateException("fixture");
                }
            };
            var source = session.bindMediaSource(broken, rejected);
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                var caller = (androidx.media3.exoplayer.source.MediaSource.MediaSourceCaller) (child, timeline) -> { };
                var context = InstrumentationRegistry.getInstrumentation().getTargetContext();
                source.prepareSource(caller, androidx.media3.exoplayer.analytics.PlayerId.UNSET,
                        new androidx.media3.exoplayer.upstream.DefaultBandwidthMeter.Builder(context).build());
                try {
                    source.createPeriod(new androidx.media3.exoplayer.source.MediaSource.MediaPeriodId("rejected", 100),
                            new androidx.media3.exoplayer.upstream.DefaultAllocator(true, 1024), 0);
                    fail("Broken source should throw");
                } catch (IllegalStateException expected) {
                    assertEquals("fixture", expected.getMessage());
                } finally {
                    source.releaseSource(caller);
                }
            });
            assertEquals(0, rejected.snapshot().bytes());
            assertEquals(1, session.diagnostics().fontBytes());
            assertEquals(stream.sequence, session.diagnostics().stream());
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(session::release);
        }
    }

    public void testPacketReadAheadRetainsDisplayedInputAcrossReset() throws Exception {
        var session = new ExoAssSession(InstrumentationRegistry.getInstrumentation().getTargetContext(), false);
        var format = new androidx.media3.common.Format.Builder().setSampleMimeType(androidx.media3.common.MimeTypes.TEXT_SSA)
                .setInitializationData(java.util.List.of(AssPacketInput.FORMAT, new byte[]{1})).build();
        var first = stream(50, format);
        var next = stream(60, format);
        byte[] packet = "Dialogue: 0:00:00:00,0:00:02:00,0,0,Default,,0,0,0,,first".getBytes(StandardCharsets.UTF_8);
        try {
            session.onStream(first, 1);
            session.onReset(first, 2, 0);
            session.onSample(first, 2, format, java.nio.ByteBuffer.wrap(packet), 0);
            assertEquals(1, session.diagnostics().packetCount());
            session.onStream(next, 3);
            session.onClock(next, first, 3, 1_000_000, 0, true, false);
            assertEquals(1, session.diagnostics().packetCount());
            session.onSample(next, 3, format, java.nio.ByteBuffer.wrap(packet), 0);
            session.onClock(next, next, 3, 2_000_000, 0, true, false);
            assertEquals(1, session.diagnostics().packetCount());
            session.onReset(next, 4, 0);
            session.onSample(next, 4, format, java.nio.ByteBuffer.wrap(packet), 0);
            assertEquals("Seek preroll must remain deduplicated", 1, session.diagnostics().packetCount());
            session.onDisabled(5);
            assertEquals(0, session.diagnostics().packetCount());
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(session::release);
        }
    }

    public void testFullScriptReadAheadDoesNotDropDisplayedBytes() throws Exception {
        var session = new ExoAssSession(InstrumentationRegistry.getInstrumentation().getTargetContext(), false);
        var format = new androidx.media3.common.Format.Builder().setSampleMimeType(androidx.media3.common.MimeTypes.TEXT_SSA)
                .setId(AssInput.EXTERNAL_ID_PREFIX + "0").build();
        var first = stream(70, format);
        var next = stream(80, format);
        byte[] firstScript = "[Script Info]\nfirst".getBytes(StandardCharsets.UTF_8);
        byte[] nextScript = "[Script Info]\nsecond".getBytes(StandardCharsets.UTF_8);
        try {
            session.onStream(first, 1);
            session.onReset(first, 2, 0);
            session.onSample(first, 2, format, java.nio.ByteBuffer.wrap(firstScript), 0);
            session.onStream(next, 3);
            session.onSample(next, 3, format, java.nio.ByteBuffer.wrap(nextScript), 0);
            session.onClock(next, first, 3, 1_000_000, 0, true, false);
            assertTrue(Arrays.equals(firstScript, renderScript(session)));
            session.onClock(next, next, 3, 2_000_000, 0, true, false);
            assertTrue(Arrays.equals(nextScript, renderScript(session)));
            session.onReset(next, 4, 0);
            assertTrue(Arrays.equals(nextScript, renderScript(session)));
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(session::release);
        }
    }

    private static byte[] renderScript(ExoAssSession session) throws Exception {
        var requestMethod = ExoAssSession.class.getDeclaredMethod("requestLocked");
        requestMethod.setAccessible(true);
        Object request = requestMethod.invoke(session);
        var scriptMethod = request.getClass().getDeclaredMethod("script");
        scriptMethod.setAccessible(true);
        return (byte[]) scriptMethod.invoke(request);
    }

    private static final class FontSource implements AutoCloseable {
        final AssFontSet fonts;
        final androidx.media3.exoplayer.source.MediaSource source;
        final androidx.media3.exoplayer.source.MediaSource.MediaSourceCaller caller = (source, timeline) -> { };
        androidx.media3.exoplayer.source.MediaPeriod period;
        boolean closed;

        FontSource(ExoAssSession session, long window) throws Exception {
            fonts = (AssFontSet) ExoAssSession.class.getMethod("createMediaFonts").invoke(session);
            var child = new androidx.media3.exoplayer.source.SingleSampleMediaSource.Factory(
                    () -> new androidx.media3.datasource.ByteArrayDataSource(new byte[]{1}))
                    .createMediaSource(new androidx.media3.common.MediaItem.SubtitleConfiguration.Builder(
                            android.net.Uri.parse("memory:///fixture.srt"))
                            .setMimeType(androidx.media3.common.MimeTypes.APPLICATION_SUBRIP).build(), 5_000_000);
            source = (androidx.media3.exoplayer.source.MediaSource) ExoAssSession.class.getMethod(
                    "bindMediaSource", androidx.media3.exoplayer.source.MediaSource.class, AssFontSet.class)
                    .invoke(session, child, fonts);
            prepare(window);
        }

        void prepare(long window) {
            closed = false;
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                var context = InstrumentationRegistry.getInstrumentation().getTargetContext();
                source.prepareSource(caller, androidx.media3.exoplayer.analytics.PlayerId.UNSET,
                        new androidx.media3.exoplayer.upstream.DefaultBandwidthMeter.Builder(context).build());
                period = source.createPeriod(new androidx.media3.exoplayer.source.MediaSource.MediaPeriodId(
                        "child-" + window, window), new androidx.media3.exoplayer.upstream.DefaultAllocator(true, 1024), 0);
            });
        }

        @Override public void close() {
            if (closed) return;
            closed = true;
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                source.releasePeriod(period);
                source.releaseSource(caller);
            });
        }
    }

    private static androidx.media3.exoplayer.text.TextRenderer.Stream stream(long sequence) throws Exception {
        return stream(sequence, new androidx.media3.common.Format.Builder()
                .setSampleMimeType(androidx.media3.common.MimeTypes.TEXT_SSA).build());
    }

    private static androidx.media3.exoplayer.text.TextRenderer.Stream stream(long sequence,
            androidx.media3.common.Format format) throws Exception {
        var constructor = androidx.media3.exoplayer.text.TextRenderer.Stream.class.getDeclaredConstructor(long.class,
                androidx.media3.common.Format.class, androidx.media3.exoplayer.source.MediaSource.MediaPeriodId.class,
                long.class, long.class);
        constructor.setAccessible(true);
        var period = new androidx.media3.exoplayer.source.MediaSource.MediaPeriodId("period-" + sequence, sequence);
        return constructor.newInstance(sequence, format, period, 0L, 0L);
    }

    private byte[] pixels(long handle) {
        String script = "[Script Info]\nScriptType: v4.00+\nPlayResX: 640\nPlayResY: 360\n"
                + "[V4+ Styles]\nFormat: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding\n"
                + "Style: Default,Aileron,38,&H00FFFFFF,&H000000FF,&H00000000,&H00000000,0,0,0,0,100,100,0,0,1,1,0,2,10,10,20,1\n"
                + "[Events]\nFormat: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n"
                + "Dialogue: 0,0:00:00.00,0:00:10.00,Default,,0,0,0,,Attachment faces ABC xyz\n";
        assertTrue(handle != 0);
        assertTrue(AssNative.load(handle, script.getBytes(StandardCharsets.UTF_8)));
        assertTrue(AssNative.testSurface(handle, 640, 360));
        assertTrue(AssNative.render(handle, 1000, 640, 360, 640, 360, 1,
                C.COLOR_SPACE_BT709, C.COLOR_RANGE_LIMITED, true, new long[6]) > 0);
        return AssNative.readPixels(handle);
    }

    public void testAttachedFaceWinsOverSystemFallback() throws Exception {
        AssNative.ensureLoaded();
        String[] names = {"unrelated-filename.otf"};
        byte[][] fonts = {font()};
        String config = AssFonts.prepare(InstrumentationRegistry.getInstrumentation().getTargetContext());
        long reference = 0, attached = 0, fallback = 0;
        try {
            reference = AssNative.createTestFonts(names, fonts);
            byte[] expected = pixels(reference);
            AssNative.destroy(reference); reference = 0;
            attached = AssNative.create(config, names, fonts);
            byte[] actual = pixels(attached);
            AssNative.destroy(attached); attached = 0;
            fallback = AssNative.create(config, new String[0], new byte[0][]);
            byte[] substitute = pixels(fallback);
            boolean visible = false;
            for (byte channel : substitute) if (channel != 0) { visible = true; break; }
            assertTrue("Unavailable script fonts still require a visible system fallback", visible);
            assertTrue("Internal family must select the attached face even with a different filename",
                    Arrays.equals(expected, actual));
            assertFalse("System fallback must not masquerade as the script's original font",
                    Arrays.equals(expected, substitute));
        } finally {
            if (reference != 0) AssNative.destroy(reference);
            if (attached != 0) AssNative.destroy(attached);
            if (fallback != 0) AssNative.destroy(fallback);
            new File(config).delete();
        }
    }
}
