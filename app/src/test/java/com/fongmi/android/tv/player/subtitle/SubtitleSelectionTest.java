package com.fongmi.android.tv.player.subtitle;

import android.net.Uri;

import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.TrackGroup;
import androidx.media3.common.Tracks;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.player.PlayerManager;
import com.fongmi.android.tv.player.exo.ass.AssInput;
import com.github.catvod.Init;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = SubtitleSelectionTest.TestApp.class)
public class SubtitleSelectionTest {
    private static final String ASS_ID = AssInput.EXTERNAL_ID_PREFIX + "1";
    private static final Uri SRT = Uri.parse("https://test.invalid/a.srt");
    private static final Uri ASS = Uri.parse("/cache/subtitle/b.ass");
    private final MediaItem item = new MediaItem.Builder().setUri("https://test.invalid/movie")
            .setSubtitleConfigurations(List.of(
                    new MediaItem.SubtitleConfiguration.Builder(SRT).setLabel("same")
                            .setMimeType(MimeTypes.APPLICATION_SUBRIP).build(),
                    new MediaItem.SubtitleConfiguration.Builder(ASS).setLabel("same")
                            .setMimeType(MimeTypes.TEXT_SSA).setId(ASS_ID).build())).build();

    @Test
    public void mergedCuesAndNumericAssUseOriginalFormatsAndIndependentRoles() {
        Tracks.Group srt = group("1:0", "1:", MimeTypes.APPLICATION_MEDIA3_CUES);
        Tracks.Group ass = group("2:0", "2:" + ASS_ID, MimeTypes.TEXT_SSA);
        SubtitleSelection both = selection(srt, ass);
        assertEquals(new SubtitleSource(SRT, MimeTypes.APPLICATION_SUBRIP, "same"), both.primary());
        assertEquals(new SubtitleSource(ASS, MimeTypes.TEXT_SSA, "same"), both.secondary());
        assertEquals(both, selection(srt, ass));
        assertNotEquals(both, selection(ass, srt));
        assertNull(selection(srt).secondary());
        assertNull(item.localConfiguration.subtitleConfigurations.get(0).id);
    }

    @Test
    public void embeddedOrInconsistentIdentitiesNeverResolveByLabel() {
        for (Tracks.Group candidate : List.of(
                group("0:1", "0:", MimeTypes.APPLICATION_MEDIA3_CUES),
                group("0:0", "0:" + ASS_ID, MimeTypes.TEXT_SSA),
                group("2:0", "2:" + AssInput.EXTERNAL_ID_PREFIX + "0", MimeTypes.TEXT_SSA),
                group("2:0", "2:" + ASS_ID + "x", MimeTypes.TEXT_SSA),
                group("1:0", "2:", MimeTypes.APPLICATION_MEDIA3_CUES),
                group("1:0", "1:", MimeTypes.TEXT_VTT),
                group("3:0", "3:", MimeTypes.APPLICATION_MEDIA3_CUES),
                group("unmerged", null, MimeTypes.APPLICATION_SUBRIP))) {
            assertNull(candidate.getMediaTrackGroup().id, selection(candidate).primary());
        }
        assertEquals(ASS, selection(group("0", ASS_ID, MimeTypes.TEXT_SSA)).primary().uri());
    }

    @Test
    public void ambiguousSelectionIsNotTreatedAsSingleExternalSource() {
        Tracks tracks = new Tracks(List.of(group("1:0", "1:", MimeTypes.APPLICATION_MEDIA3_CUES),
                group("2:0", "2:" + ASS_ID, MimeTypes.TEXT_SSA)));
        assertNull(SubtitleSelection.fromExo(this, "episode", 1, item, tracks, f -> true, f -> false).primary());
    }

    @Test
    public void sameSelectedTrackCannotOwnBothRoles() {
        Tracks tracks = new Tracks(List.of(group("1:0", "1:", MimeTypes.APPLICATION_MEDIA3_CUES)));
        SubtitleSelection result = SubtitleSelection.fromExo(this, "episode", 1, item, tracks, f -> true, f -> true);
        assertNull(result.primary());
        assertNull(result.secondary());
    }

    @Test
    public void managerHasStableEmptySnapshotAndInvalidatesItWhenSecondaryChanges() {
        PlayerManager manager = new PlayerManager(null);
        try {
            SubtitleSelection empty = manager.getSubtitleSelection();
            assertNull(empty.primary());
            assertNull(empty.secondary());
            assertEquals(empty, manager.getSubtitleSelection());
            manager.setSecondarySubtitleTrack(null);
            assertNotEquals(empty, manager.getSubtitleSelection());
        } finally {
            manager.release();
        }
        assertNull(manager.getSubtitleSelection().primary());
        assertNull(manager.getSubtitleSelection().secondary());
    }

    private SubtitleSelection selection(Tracks.Group... groups) {
        return SubtitleSelection.fromExo(this, "episode", 1, item, new Tracks(List.of(groups)),
                f -> f == groups[0].getTrackFormat(0), f -> groups.length > 1 && f == groups[1].getTrackFormat(0));
    }

    private static Tracks.Group group(String groupId, String formatId, String mime) {
        Format format = new Format.Builder().setSampleMimeType(mime).setId(formatId).setLabel("same").build();
        return new Tracks.Group(new TrackGroup(groupId, format), false, new int[]{C.FORMAT_HANDLED}, new boolean[]{true});
    }

    public static class TestApp extends App {
        @Override public void onCreate() { Init.set(this); }
    }
}
