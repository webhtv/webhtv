package com.fongmi.android.tv.player.mpv;

import static org.junit.Assert.*;

import androidx.media3.mpvplayer.MpvPlayer;
import org.junit.Test;
import org.robolectric.util.ReflectionHelpers;

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner.class)
@org.robolectric.annotation.Config(sdk = 28, manifest = org.robolectric.annotation.Config.NONE,
        application = android.app.Application.class)
public class MpvQueuedSubtitleTimingTest {
    @Test public void ordinaryPlaybackDoesNotScheduleAnotherSubtitleLoadAtRestart() throws Exception {
        assertFalse(take(player()));
    }

    @Test public void queuedSuccessorConsumesItsDeferredSubtitleLoadExactlyOnce() throws Exception {
        var player = player();
        ReflectionHelpers.setField(player, "pendingQueuedSubtitles", true);
        assertTrue(take(player));
        assertFalse(take(player));
        ReflectionHelpers.setField(player, "pendingQueuedSubtitles", true);
        assertTrue(take(player));
        assertFalse(take(player));
    }

    private static boolean take(MpvPlayer player) {
        return ReflectionHelpers.callInstanceMethod(player, "takeQueuedSubtitles");
    }

    private static MpvPlayer player() throws Exception {
        Class<?> unsafe = Class.forName("sun.misc.Unsafe");
        var field = unsafe.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return (MpvPlayer) unsafe.getMethod("allocateInstance", Class.class).invoke(field.get(null), MpvPlayer.class);
    }
}
