package com.fongmi.android.tv.ui.custom;

import static org.junit.Assert.assertEquals;

import android.widget.TextView;

import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.test.platform.app.InstrumentationRegistry;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.player.PlayerManager;

import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.concurrent.atomic.AtomicReference;

public class PlaybackProgressDeviceTest {
    @Test public void progressDisplayDoesNotExceedKnownVodDuration() {
        main(() -> {
            var state = new Progress();
            var player = player(state);
            var view = new CustomSeekView(InstrumentationRegistry.getInstrumentation().getTargetContext());
            view.setPlayer(player);
            view.onAttachedToWindow();
            try {
                assertEquals("47:05", ((TextView) view.findViewById(R.id.duration)).getText().toString());
                assertEquals("47:05", ((TextView) view.findViewById(R.id.position)).getText().toString());
                state.position = 1_250;
                state.duration = 30_000;
                view.onMediaItemTransition(MediaItem.fromUri("https://example.invalid/next.mp4"), Player.MEDIA_ITEM_TRANSITION_REASON_AUTO);
                view.setProgressPlayer(player);
                assertEquals("00:01", ((TextView) view.findViewById(R.id.position)).getText().toString());
                state.position = 3_000_000;
                state.duration = C.TIME_UNSET;
                view.setProgressPlayer(null);
                assertEquals("50:00", ((TextView) view.findViewById(R.id.position)).getText().toString());
            } finally {
                view.onDetachedFromWindow();
                view.setPlayer(null);
            }
        });
    }

    @Test public void pendingSeekUsesRawClockForAcknowledgement() throws Exception {
        main(() -> {
            try {
                var state = new Progress();
                var view = new CustomSeekView(InstrumentationRegistry.getInstrumentation().getTargetContext());
                view.setPlayer(player(state));
                view.onAttachedToWindow();
                try {
                    view.commitSeekPreview(2_824_000);
                    var update = CustomSeekView.class.getDeclaredMethod("updateProgress");
                    update.setAccessible(true);
                    update.invoke(view);
                    var pending = CustomSeekView.class.getDeclaredField("pendingSeekPosition");
                    pending.setAccessible(true);
                    assertEquals(2_824_000, pending.getLong(view));
                    state.position = 2_824_100;
                    update.invoke(view);
                    assertEquals(C.TIME_UNSET, pending.getLong(view));
                } finally { view.onDetachedFromWindow(); view.setPlayer(null); }
            } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
        });
    }

    @Test public void historyProgressDoesNotPersistAnOverrunClock() throws Exception {
        var manager = new AtomicReference<PlayerManager>();
        var state = new Progress();
        var replacement = player(state);
        main(() -> manager.set(new PlayerManager((PlayerManager.Callback) Proxy.newProxyInstance(
                PlayerManager.Callback.class.getClassLoader(), new Class[]{PlayerManager.Callback.class},
                (proxy, method, args) -> null))));
        var field = PlayerManager.class.getDeclaredField("player");
        field.setAccessible(true);
        Object original = field.get(manager.get());
        try {
            field.set(manager.get(), replacement);
            main(() -> assertEquals(2_824_545, manager.get().getPosition()));
            state.live = true;
            main(() -> assertEquals(2_833_530, manager.get().getPosition()));
            state.live = false;
            state.ad = true;
            main(() -> assertEquals(2_833_530, manager.get().getPosition()));
            state.ad = false;
            state.duration = C.TIME_UNSET;
            main(() -> assertEquals(2_833_530, manager.get().getPosition()));
            state.duration = 100_000;
            state.position = 1_250;
            main(() -> assertEquals(1_250, manager.get().getPosition()));
        } finally {
            field.set(manager.get(), original);
            main(() -> manager.get().release());
        }
    }

    private static Player player(Progress state) {
        return (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class[]{Player.class}, (proxy, method, args) -> switch (method.getName()) {
            case "getCurrentPosition", "getBufferedPosition", "getContentPosition" -> state.position;
            case "getDuration", "getContentDuration" -> state.duration;
            case "isCurrentMediaItemLive" -> state.live;
            case "isPlayingAd" -> state.ad;
            case "isCurrentMediaItemDynamic", "isPlaying" -> false;
            case "getPlaybackState" -> Player.STATE_READY;
            case "getCurrentMediaItem" -> MediaItem.fromUri("https://example.invalid/current.mp4");
            case "addListener", "removeListener" -> null;
            case "equals" -> proxy == args[0];
            case "hashCode" -> System.identityHashCode(proxy);
            case "toString" -> "overrun-clock-fixture";
            default -> throw new AssertionError("Unexpected player call " + method.getName());
        });
    }

    private static void main(Runnable action) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(action);
    }

    private static final class Progress {
        boolean live;
        boolean ad;
        long position = 2_833_530;
        long duration = 2_824_545;
    }
}
