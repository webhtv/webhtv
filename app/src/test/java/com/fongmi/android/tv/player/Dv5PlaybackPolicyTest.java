package com.fongmi.android.tv.player;

import static com.fongmi.android.tv.player.Dv5PlaybackPolicy.Action.DEFAULT;
import static com.fongmi.android.tv.player.Dv5PlaybackPolicy.Action.KEEP;
import static com.fongmi.android.tv.player.Dv5PlaybackPolicy.Action.UNSUPPORTED;
import static org.junit.Assert.assertEquals;

import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.TrackGroup;
import androidx.media3.common.Tracks;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Arrays;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = android.app.Application.class)
public class Dv5PlaybackPolicyTest {

    private static final Format P5 = new Format.Builder()
            .setSampleMimeType(MimeTypes.VIDEO_DOLBY_VISION).setCodecs("dvhe.05.08").build();
    private static final Format SDR = new Format.Builder()
            .setSampleMimeType(MimeTypes.VIDEO_H264).build();

    @Test
    public void onlyUnplayableClearProfile5TriggersSpecialHandling() {
        Tracks tracks = tracks(group(P5, C.FORMAT_UNSUPPORTED_TYPE, false));
        assertEquals(UNSUPPORTED, Dv5PlaybackPolicy.exo(tracks, false));
        assertEquals(KEEP, Dv5PlaybackPolicy.exo(tracks, true));
        assertEquals(KEEP, Dv5PlaybackPolicy.exo(tracks(group(P5, C.FORMAT_UNSUPPORTED_DRM, false)), false));
        assertEquals(DEFAULT, Dv5PlaybackPolicy.exo(Tracks.EMPTY, false));
        assertEquals(DEFAULT, Dv5PlaybackPolicy.exo(tracks(group(SDR, C.FORMAT_UNSUPPORTED_TYPE, false)), false));
    }

    @Test
    public void rendererSelectionBeatsMimeHardwareHeuristics() {
        assertEquals(KEEP, Dv5PlaybackPolicy.exo(tracks(group(P5, C.FORMAT_HANDLED, true)), false));
        assertEquals(KEEP, Dv5PlaybackPolicy.exo(tracks(group(P5, C.FORMAT_EXCEEDS_CAPABILITIES, true)), false));
        assertEquals(KEEP, Dv5PlaybackPolicy.exo(tracks(group(P5, C.FORMAT_HANDLED, false)), false));
    }

    @Test
    public void doNotDiscardOtherUsableVideoOrTreatOrdinaryVideoAsProfile5() {
        Tracks.Group unavailable = group(P5, C.FORMAT_UNSUPPORTED_SUBTYPE, false);
        assertEquals(KEEP, Dv5PlaybackPolicy.exo(tracks(unavailable, group(SDR, C.FORMAT_HANDLED, true)), false));
        assertEquals(KEEP, Dv5PlaybackPolicy.exo(tracks(group(SDR, C.FORMAT_HANDLED, false), unavailable), false));
        assertEquals(DEFAULT, Dv5PlaybackPolicy.exo(tracks(unavailable, group(SDR, C.FORMAT_UNSUPPORTED_TYPE, false)), false));
        assertEquals(DEFAULT, Dv5PlaybackPolicy.exo(tracks(group(P5.buildUpon().setCodecs("dvhe.07.06").build(),
                C.FORMAT_UNSUPPORTED_TYPE, false)), false));
    }

    private static Tracks.Group group(Format format, int support, boolean selected) {
        return new Tracks.Group(new TrackGroup(format), false, new int[]{support}, new boolean[]{selected});
    }

    private static Tracks tracks(Tracks.Group... groups) {
        return new Tracks(Arrays.asList(groups));
    }
}
