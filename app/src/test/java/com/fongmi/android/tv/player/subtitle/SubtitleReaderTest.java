package com.fongmi.android.tv.player.subtitle;

import android.net.Uri;

import androidx.media3.common.MimeTypes;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.player.subtitle.SubtitleTimeline.Cue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowContentResolver;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okhttp3.mockwebserver.SocketPolicy;

import static java.nio.charset.StandardCharsets.UTF_16;
import static java.nio.charset.StandardCharsets.UTF_16LE;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = SubtitleReaderTest.TestApp.class)
public class SubtitleReaderTest {
    private static final String SRT = "1\n00:00:01,250 --> 00:00:02,500\nHello\n世界\n";
    private static final Cue EXPECTED = new Cue(1250, 2500, "Hello\n世界");
    private static final String TTML = "<tt xmlns='http://www.w3.org/ns/ttml'><body><div>"
            + "<p begin='1.25s' end='2.5s'>Hello<br/>世界</p></div></body></tt>";

    public static class TestApp extends App {
        @Override public void onCreate() {}
    }

    @Rule public final TemporaryFolder folder = new TemporaryFolder();
    private final SubtitleReader reader = new SubtitleReader();

    @Test
    public void readsOriginalBytesAndSortsOverlappingUtf16SubRipFromAbsolutePath() throws Exception {
        byte[] bytes = ("\ufeff2\n00:00:02,001 --> 00:00:03,000\n<i>Overlap</i>\n\n" + SRT).getBytes(UTF_16LE);
        File file = folder.newFile("two tracks.srt");
        Files.write(file.toPath(), bytes);
        SubtitleSource source = new SubtitleSource(Uri.parse(file.getAbsolutePath()), MimeTypes.APPLICATION_SUBRIP, "SRT");

        assertArrayEquals(bytes, reader.read(source));
        assertEquals(List.of(EXPECTED, new Cue(2001, 3000, "Overlap")), reader.load(source));
    }

    @Test
    public void parsesAssAndSsaDialogueWithOverridesAndHardLineBreaks() throws Exception {
        String ass = "[Script Info]\nScriptType: v4.00+\n[Events]\n"
                + "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n"
                + "Dialogue: 0,0:00:01.25,0:00:02.50,Default,,0,0,0,,{\\i1}Hello\\N世界\n";
        String ssa = ass.replace("4.00+", "4.00").replace("Layer", "Marked").replace("Dialogue: 0", "Dialogue: Marked=0");

        assertEquals(List.of(EXPECTED), reader.load(file(ass.getBytes(UTF_8), MimeTypes.TEXT_SSA)));
        assertEquals(List.of(EXPECTED), reader.load(file(ssa.getBytes(UTF_16), MimeTypes.TEXT_SSA)));
    }

    @Test
    public void readsContentUriWebVttAndThenTtmlOnTheSameReader() throws Exception {
        Uri uri = Uri.parse("content://test/42");
        String vtt = "WEBVTT\n\n00:00:01.250 --> 00:00:02.500\n<b>Hello</b>\n世界\n";
        ShadowContentResolver resolver = Shadow.extract(App.get().getContentResolver());
        resolver.registerInputStream(uri, new ByteArrayInputStream(vtt.getBytes(UTF_16)));
        SubtitleSource source = new SubtitleSource(uri, MimeTypes.TEXT_VTT, "VTT");

        assertEquals(List.of(EXPECTED), reader.load(source));
        assertEquals(List.of(EXPECTED), reader.load(file(TTML.getBytes(UTF_8), MimeTypes.APPLICATION_TTML)));
        String xml = "<?xml version='1.0' encoding='UTF-16'?>" + TTML;
        assertEquals(List.of(EXPECTED), reader.load(file(xml.getBytes(UTF_16), MimeTypes.APPLICATION_TTML)));
    }

    @Test
    public void rejectsEmptyCorruptInvalidTimingUnknownAndBitmapInputs() throws Exception {
        for (String invalid : List.of("", "broken", "\n  ", SRT.replace("Hello", "\0"),
                SRT.replace("02,500", "01,250"), SRT.replace("02,500", "00,000"))) {
            SubtitleSource source = file(invalid.getBytes(UTF_8), MimeTypes.APPLICATION_SUBRIP);
            assertThrows(IOException.class, () -> reader.load(source));
        }
        for (String mime : List.of("text/plain", MimeTypes.APPLICATION_PGS, MimeTypes.APPLICATION_DVBSUBS)) {
            SubtitleSource source = file(SRT.getBytes(UTF_8), mime);
            assertThrows(IOException.class, () -> reader.read(source));
        }
        for (String path : List.of("relative.srt", "ftp://example.test/a.srt", "data:text/plain,ignored")) {
            SubtitleSource source = new SubtitleSource(Uri.parse(path), MimeTypes.APPLICATION_SUBRIP, "SRT");
            assertThrows(IOException.class, () -> reader.read(source));
        }
    }

    @Test
    public void rejectsTtmlWithDocumentTypeOrImagesEvenAlongsideValidText() throws Exception {
        String declaration = "<!DOCTYPE tt [<!ENTITY external SYSTEM 'file:///unused'>]>";
        String image = TTML.replace("<body>", "<head><metadata><image>AA==</image></metadata></head><body>");
        for (String xml : List.of(declaration + TTML, image, "<tt><body>")) {
            SubtitleSource source = file(xml.getBytes(UTF_16), MimeTypes.APPLICATION_TTML);
            assertThrows(IOException.class, () -> reader.load(source));
        }
    }

    @Test
    public void limitsSourceBytesAndLinesBeforeParsing() throws Exception {
        SubtitleSource large = file(new byte[4 * 1024 * 1024 + 1], MimeTypes.APPLICATION_SUBRIP);
        SubtitleSource many = file((SRT + "\n".repeat(100_001)).getBytes(UTF_8), MimeTypes.APPLICATION_SUBRIP);
        String events = SRT.replace("世界", "").repeat(20_001);
        SubtitleSource crowded = file(events.getBytes(UTF_8), MimeTypes.APPLICATION_SUBRIP);

        assertThrows(IOException.class, () -> reader.read(large));
        assertThrows(IOException.class, () -> reader.load(many));
        assertThrows(IOException.class, () -> reader.load(crowded));
    }

    @Test
    public void limitsStreamsWithoutADeclaredLength() {
        Uri uri = Uri.parse("content://test/large");
        ShadowContentResolver resolver = Shadow.extract(App.get().getContentResolver());
        resolver.registerInputStream(uri, new ByteArrayInputStream(new byte[4 * 1024 * 1024 + 1]));
        SubtitleSource source = new SubtitleSource(uri, MimeTypes.APPLICATION_SUBRIP, "SRT");

        assertThrows(IOException.class, () -> reader.read(source));
    }

    @Test
    public void onlyFetchesRequestedSourceWithoutCookiesOrRedirects() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse().setChunkedBody(SRT, 8).setHeader("Set-Cookie", "sid=unexpected"));
            server.enqueue(new MockResponse().setResponseCode(302).setHeader("Location", "/other"));
            server.enqueue(new MockResponse().setBody(SRT));
            SubtitleSource source = http(server);

            assertEquals(List.of(EXPECTED), reader.load(source));
            assertThrows(IOException.class, () -> reader.read(source));
            assertEquals(2, server.getRequestCount());
            for (int i = 0; i < 2; i++) {
                RecordedRequest request = server.takeRequest(1, SECONDS);
                assertNotNull(request);
                assertEquals("/subtitle?track=1", request.getPath());
                assertNull(request.getHeader("Authorization"));
                assertNull(request.getHeader("Cookie"));
                assertNull(request.getHeader("Referer"));
            }
        }
    }

    @Test
    public void cancellationInterruptsPendingNetworkReadAndPreventsReuse() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE));
            SubtitleSource source = http(server);
            FutureTask<byte[]> task = new FutureTask<>(() -> reader.read(source));
            new Thread(task).start();
            assertNotNull(server.takeRequest(3, SECONDS));

            reader.cancel();

            ExecutionException error = assertThrows(ExecutionException.class, () -> task.get(2, SECONDS));
            assertTrue(error.getCause() instanceof IOException);
            assertThrows(IOException.class, () -> reader.read(source));
            assertEquals(1, server.getRequestCount());
        }
    }

    private SubtitleSource file(byte[] bytes, String mime) throws IOException {
        File file = folder.newFile();
        Files.write(file.toPath(), bytes);
        return new SubtitleSource(Uri.fromFile(file), mime, file.getName());
    }

    private SubtitleSource http(MockWebServer server) {
        return new SubtitleSource(Uri.parse(server.url("/subtitle?track=1").toString()), MimeTypes.APPLICATION_SUBRIP, "HTTP");
    }
}
