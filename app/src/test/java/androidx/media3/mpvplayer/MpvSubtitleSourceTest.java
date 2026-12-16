package androidx.media3.mpvplayer;

import android.net.Uri;

import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;

import com.fongmi.android.tv.player.subtitle.SubtitleSelection;
import com.fongmi.android.tv.player.subtitle.SubtitleSource;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE, application = android.app.Application.class)
public class MpvSubtitleSourceTest {
    private final MpvPropertySnapshot properties = new MpvPropertySnapshot();
    private final MpvPlayer.SubtitleSources sources = new MpvPlayer.SubtitleSources();

    @Before
    public void beginFile() {
        properties.beginFile(1);
        properties.update(1, "sid", "auto");
        properties.update(1, "current-tracks/sub/id", "2");
        properties.update(1, "secondary-sid", "3");
    }

    @Test
    public void snapshotUsesActualIdsAndOriginalUriOfHotAddedSubtitle() {
        Uri uri = Uri.parse("content://subtitles/42");
        sources.remember("fd://19", new MediaItem.SubtitleConfiguration.Builder(uri)
                .setMimeType(MimeTypes.APPLICATION_SUBRIP).setLabel("same").build());
        tracks("""
                [{"type":"sub","id":1,"title":"same","selected":true},
                 {"type":"sub","id":2,"title":"same","external":true,"external-filename":"fd://19"},
                 {"type":"sub","id":3,"title":"same","external":true,"external-filename":"/tmp/three.ass","codec":"ass"}]
                """);
        SubtitleSelection both = selection();
        assertEquals(new SubtitleSource(uri, MimeTypes.APPLICATION_SUBRIP, "same"), both.primary());
        assertEquals(new SubtitleSource(Uri.parse("/tmp/three.ass"), MimeTypes.TEXT_SSA, "same"), both.secondary());
        assertEquals(both, selection());
        properties.update(1, "secondary-sid", "no");
        assertNotEquals(both, selection());
        assertNull(selection().secondary());
        properties.update(1, "current-tracks/sub/id", "1");
        assertNull(selection().primary());
    }

    @Test
    public void roleRequiresUniqueExternalIdAndLivePath() {
        tracks("""
                [{"type":"sub","id":2,"external":true,"external-filename":"/tmp/a.vtt","codec":"webvtt"},
                 {"type":"sub","id":2,"external":true,"external-filename":"/tmp/b.vtt","codec":"webvtt"},
                 {"type":"sub","id":3,"external":true,"title":"same"}]
                """);
        assertNull(selection().primary());
        assertNull(selection().secondary());
        tracks("""
                [{"type":"sub","id":2,"external":false,"external-filename":"/tmp/a.vtt","codec":"webvtt"}]
                """);
        assertNull(selection().primary());
    }

    @Test
    public void invalidConfigNeverReportsInternalCuesAsOriginalMime() {
        sources.remember("/tmp/invalid", new MediaItem.SubtitleConfiguration.Builder(Uri.parse("/tmp/invalid"))
                .setMimeType(MimeTypes.APPLICATION_MEDIA3_CUES).build());
        tracks("""
                [{"type":"sub","id":2,"external":true,"external-filename":"/tmp/invalid"}]
                """);
        assertNull(selection().primary());
    }

    @Test
    public void newFileCannotReuseOldDescriptorMappingOrOldTrackIds() {
        sources.remember("fd://7", new MediaItem.SubtitleConfiguration.Builder(Uri.parse("content://s/old"))
                .setMimeType(MimeTypes.TEXT_VTT).build());
        String tracks = """
                [{"type":"sub","id":2,"external":true,"external-filename":"fd://7","codec":"webvtt"}]
                """;
        tracks(tracks);
        assertEquals("content://s/old", selection().primary().uri().toString());
        properties.beginFile(2);
        sources.clear();
        assertNull(selection().primary());
        properties.update(2, "current-tracks/sub/id", "2");
        properties.update(2, "track-list", MpvPropertySnapshot.TrackList.parse(tracks));
        assertNull(selection().primary());
    }

    private SubtitleSelection selection() {
        return sources.selection(this, "episode", 1, properties);
    }

    private void tracks(String json) {
        properties.update(1, "track-list", MpvPropertySnapshot.TrackList.parse(json));
    }
}
