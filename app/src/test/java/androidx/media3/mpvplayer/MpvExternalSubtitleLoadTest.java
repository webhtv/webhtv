package androidx.media3.mpvplayer;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import android.net.Uri;

import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.List;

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
}
