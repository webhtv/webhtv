package androidx.media3.mpvplayer;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.net.Uri;

import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.Player;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import java.io.File;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE, application = android.app.Application.class)
public class MpvExternalSubtitleLoadTest {

    @Test
    public void selectsNewestForcedSubtitleAndIncludesTitleAndLanguage() {
        MediaItem.SubtitleConfiguration newest = new MediaItem.SubtitleConfiguration.Builder(Uri.parse("/cache/subtitle/new.srt"))
                .setLabel("X战警2.srt")
                .setLanguage("zh")
                .setMimeType(MimeTypes.APPLICATION_SUBRIP)
                .setSelectionFlags(C.SELECTION_FLAG_FORCED)
                .build();
        MediaItem.SubtitleConfiguration older = new MediaItem.SubtitleConfiguration.Builder(Uri.parse("/cache/subtitle/old.ass"))
                .setLabel("old.ass")
                .setMimeType(MimeTypes.TEXT_SSA)
                .setSelectionFlags(C.SELECTION_FLAG_FORCED)
                .build();

        assertEquals(0, MpvPlayer.findFirstForcedSubtitleIndex(List.of(newest, older)));
        assertArrayEquals(
                new String[]{"sub-add", "/cache/subtitle/new.srt", "select", "X战警2.srt", "zh"},
                MpvPlayer.buildSubAddCommand("/cache/subtitle/new.srt", newest, true));
        assertArrayEquals(
                new String[]{"sub-add", "/cache/subtitle/old.ass", "auto", "old.ass"},
                MpvPlayer.buildSubAddCommand("/cache/subtitle/old.ass", older, false));
    }

    @Test
    public void nonForcedSubtitlesStayAutoWithMinimalArguments() {
        MediaItem.SubtitleConfiguration sidecar = new MediaItem.SubtitleConfiguration.Builder(Uri.parse("/sdcard/movie.srt"))
                .setMimeType(MimeTypes.APPLICATION_SUBRIP)
                .build();
        assertEquals(-1, MpvPlayer.findFirstForcedSubtitleIndex(List.of(sidecar)));
        assertArrayEquals(
                new String[]{"sub-add", "/sdcard/movie.srt", "auto"},
                MpvPlayer.buildSubAddCommand("/sdcard/movie.srt", sidecar, false));
    }

    @Test
    public void dynamicAddSubtitleRejectsBeforeFileLoadedOrAfterRelease() throws Exception {
        MpvPlayer player = allocatePlayer();
        MediaItem.SubtitleConfiguration sub = new MediaItem.SubtitleConfiguration.Builder(Uri.parse("/tmp/a.srt"))
                .setMimeType(MimeTypes.APPLICATION_SUBRIP)
                .build();
        assertFalse(player.canAddSubtitle());
        assertFalse(player.addSubtitle(sub, ok -> {}));

        ReflectionHelpers.setField(player, "initialized", true);
        ReflectionHelpers.setField(player, "fileLoaded", true);
        ReflectionHelpers.setField(player, "playbackState", Player.STATE_READY);
        assertTrue(player.canAddSubtitle());

        ReflectionHelpers.setField(player, "released", true);
        assertFalse(player.canAddSubtitle());
        assertFalse(player.addSubtitle(sub, ok -> {}));
    }

    @Test
    public void externalSubtitlePathMatchingFindsExistingTrackFromSnapshot() throws Exception {
        File file = Files.createTempFile("mpv-ext-sub-", ".srt").toFile();
        try {
            MpvPlayer player = allocatePlayer();
            MpvPropertySnapshot snapshot = new MpvPropertySnapshot();
            snapshot.beginFile(1L);
            String escaped = file.getCanonicalPath().replace("\\", "\\\\").replace("\"", "\\\"");
            MpvPropertySnapshot.TrackList tracks = MpvPropertySnapshot.TrackList.parse(
                    "[{\"id\":1,\"type\":\"video\"},{\"id\":2,\"type\":\"sub\",\"external\":true,\"external-filename\":\"" + escaped + "\"}]");
            snapshot.update(1L, "track-list", tracks);
            MpvPropertyCache cache = new MpvPropertyCache();
            cache.put("track-list", tracks);
            ReflectionHelpers.setField(player, "propertySnapshot", snapshot);
            ReflectionHelpers.setField(player, "propertyCache", cache);
            ReflectionHelpers.setField(player, "loadedExternalSubtitleIds", new LinkedHashMap<>());

            String matched = ReflectionHelpers.callInstanceMethod(player, "findLoadedExternalSubtitleId",
                    ReflectionHelpers.ClassParameter.from(String.class, "file://" + file.getAbsolutePath()));
            assertEquals("2", matched);
            String missing = ReflectionHelpers.callInstanceMethod(player, "findLoadedExternalSubtitleId",
                    ReflectionHelpers.ClassParameter.from(String.class, "/tmp/not-loaded.srt"));
            assertNull(missing);
            snapshot.update(1L, "sid", "2");
            snapshot.update(1L, "current-tracks/sub/id", "2");
            cache.put("sid", "2");
            cache.put("current-tracks/sub/id", "2");
            String staleResolved = ReflectionHelpers.callInstanceMethod(player, "resolveAddedSubtitleTrackId",
                    ReflectionHelpers.ClassParameter.from(java.util.Set.class, java.util.Set.of("2")));
            assertNull(staleResolved);

            AtomicInteger delivered = new AtomicInteger();
            long gen = ReflectionHelpers.getField(player, "pendingSubtitleGeneration");
            player.cancelPendingSubtitleSelection();
            ReflectionHelpers.callInstanceMethod(player, "deliverSubtitleAddition",
                    ReflectionHelpers.ClassParameter.from(long.class, gen),
                    ReflectionHelpers.ClassParameter.from(java.util.function.Consumer.class, (java.util.function.Consumer<Boolean>) v -> delivered.incrementAndGet()),
                    ReflectionHelpers.ClassParameter.from(boolean.class, true));
            assertEquals(0, delivered.get());
        } finally {
            Files.deleteIfExists(file.toPath());
        }
    }

    private static MpvPlayer allocatePlayer() throws Exception {
        Class<?> unsafe = Class.forName("sun.misc.Unsafe");
        var field = unsafe.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return (MpvPlayer) unsafe.getMethod("allocateInstance", Class.class).invoke(field.get(null), MpvPlayer.class);
    }
}
