package com.fongmi.android.tv.player.subtitle;

import android.content.ContentResolver;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;

import androidx.media3.common.MimeTypes;

import com.fongmi.android.tv.App;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowContentResolver;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = SubtitleExportTest.TestApp.class)
public class SubtitleExportTest {

    public static class TestApp extends App {
        @Override public void onCreate() {}
    }

    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void suggestedFileNameSanitizesReplacesExtensionAndFallsBack() {
        assertEquals("Episode 1.vtt", SubtitleExport.suggestedFileName("Episode:1.srt", MimeTypes.TEXT_VTT));
        assertEquals("Movie.ass", SubtitleExport.suggestedFileName("Movie.ssa", MimeTypes.TEXT_SSA));
        assertEquals("subtitle.vtt", SubtitleExport.suggestedFileName("///...", MimeTypes.TEXT_VTT));
        assertEquals("Track.ttml", SubtitleExport.suggestedFileName("Track.xml", MimeTypes.APPLICATION_TTML));
    }

    @Test
    public void copyWritesExactBytesToDestinationUri() throws Exception {
        File src = folder.newFile("out.vtt");
        byte[] payload = "WEBVTT\n\n00:00:01.000 --> 00:00:02.000\n你好\n".getBytes(StandardCharsets.UTF_8);
        Files.write(src.toPath(), payload);
        ContentResolver resolver = RuntimeEnvironment.getApplication().getContentResolver();
        Uri dest = Uri.parse("content://export.test/doc/1");
        ByteArrayOutputStream sink = new ByteArrayOutputStream();
        ShadowContentResolver shadow = Shadow.extract(resolver);
        shadow.registerOutputStream(dest, sink);

        SubtitleExport.copy(resolver, src, dest);
        assertArrayEquals(payload, sink.toByteArray());
    }

    @Test
    public void toDirectoryAutoNumbersCollidingFilenames() throws Exception {
        File src = folder.newFile("src.vtt");
        Files.writeString(src.toPath(), "WEBVTT\n");
        File downloads = folder.newFolder("Downloads");

        File f1 = SubtitleExport.toDirectory(src, downloads, "movie.vtt");
        File f2 = SubtitleExport.toDirectory(src, downloads, "movie.vtt");
        File f3 = SubtitleExport.toDirectory(src, downloads, "movie.vtt");
        assertEquals("movie.vtt", f1.getName());
        assertEquals("movie (1).vtt", f2.getName());
        assertEquals("movie (2).vtt", f3.getName());
        assertEquals("WEBVTT\n", Files.readString(f3.toPath()));
    }

    @Test
    @Config(sdk = 28)
    public void toDownloadsPreQWritesIntoExternalDownloadsDirectory() throws Exception {
        File src = folder.newFile("preq.vtt");
        Files.writeString(src.toPath(), "WEBVTT\n\n00:00:00.000 --> 00:00:01.000\nPreQ\n");
        File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        String unique = "preq-" + System.nanoTime() + ".vtt";
        SubtitleExport.toDownloads(RuntimeEnvironment.getApplication().getContentResolver(), src, unique);
        File written = new File(dir, unique);
        assertTrue(written.isFile());
        assertTrue(Files.readString(written.toPath()).contains("PreQ"));
        written.delete();
    }

    @Test
    @Config(sdk = 33)
    public void toDownloadsApi29InsertsPendingAndPublishesViaMediaStore() throws Exception {
        File src = folder.newFile("api29.vtt");
        byte[] payload = "WEBVTT\n\n00:00:00.000 --> 00:00:01.000\nApi29\n".getBytes(StandardCharsets.UTF_8);
        Files.write(src.toPath(), payload);
        Uri inserted = Uri.parse("content://media/external/downloads/99");
        ByteArrayOutputStream sink = new ByteArrayOutputStream();
        final ContentValues[] capturedInsert = new ContentValues[1];
        final ContentValues[] capturedUpdate = new ContentValues[1];
        ContentResolver resolver = RuntimeEnvironment.getApplication().getContentResolver();
        ContentProvider provider = new ContentProvider() {
            @Override public boolean onCreate() { return true; }
            @Override public Uri insert(Uri url, ContentValues values) {
                assertEquals(MediaStore.Downloads.EXTERNAL_CONTENT_URI, url);
                capturedInsert[0] = new ContentValues(values);
                return inserted;
            }
            @Override public int update(Uri uri, ContentValues values, String where, String[] selectionArgs) {
                assertEquals(inserted, uri);
                capturedUpdate[0] = new ContentValues(values);
                return 1;
            }
            @Override public int delete(Uri url, String where, String[] selectionArgs) { return 1; }
            @Override public Cursor query(Uri uri, String[] p, String s, String[] a, String o) { return null; }
            @Override public String getType(Uri url) { return MimeTypes.TEXT_VTT; }
        };
        ShadowContentResolver.registerProviderInternal("media", provider);
        ShadowContentResolver shadow = Shadow.extract(resolver);
        shadow.registerOutputStream(inserted, sink);

        SubtitleExport.toDownloads(resolver, src, "show.vtt");
        assertNotNull(capturedInsert[0]);
        assertEquals("show.vtt", capturedInsert[0].getAsString(MediaStore.MediaColumns.DISPLAY_NAME));
        assertEquals(Integer.valueOf(1), capturedInsert[0].getAsInteger(MediaStore.MediaColumns.IS_PENDING));
        assertNotNull(capturedUpdate[0]);
        assertEquals(Integer.valueOf(0), capturedUpdate[0].getAsInteger(MediaStore.MediaColumns.IS_PENDING));
        assertArrayEquals(payload, sink.toByteArray());
    }
}
