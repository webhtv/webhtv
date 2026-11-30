package com.fongmi.android.tv.ui.custom;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.Looper;
import android.view.View;
import android.widget.TextView;

import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackParameters;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.github.catvod.Init;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowLooper;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Proxy;
import java.time.Duration;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, qualifiers = "zh-rCN", application = CustomSeekViewTailTest.TestApp.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class CustomSeekViewTailTest {
    private static final long END = 788_331L;
    private static final String TIMELINE = "13:08";
    private static final String TAIL = "13:08 · 片尾播放中";

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void sustainedExoTailKeepsTimesAndIndicatesPlaybackHasNotEnded() throws Exception {
        Clock clock = new Clock();
        Fixture fixture = attach(clock, ExoPlayer.class);
        advance(2_200);
        capture(fixture.view, TIMELINE.equals(fixture.position()) ? "before" : "after");
        assertEquals(TAIL, fixture.position());
        assertEquals(TIMELINE, fixture.duration());
        assertEquals(788_334L, clock.position);
    }

    @Test public void normalRoundingAndNonExoProgressStayNumeric() {
        Clock normal = new Clock();
        normal.position = 788_000L;
        Fixture fixture = attach(normal, ExoPlayer.class);
        advance(2_200);
        assertEquals(TIMELINE, fixture.position());
        assertEquals(TIMELINE, fixture.duration());
        fixture.activity.finish();

        Fixture other = attach(new Clock(), Player.class);
        advance(2_200);
        assertEquals(TIMELINE, other.position());
    }

    @Test public void pauseAndEndedClearTheLabelWithoutANewPosition() {
        Clock clock = new Clock();
        Fixture fixture = attach(clock, ExoPlayer.class);
        advance(2_200);
        assertEquals(TAIL, fixture.position());
        clock.playing = false;
        advance(1_100);
        assertEquals(TIMELINE, fixture.position());
        clock.playing = true;
        advance(2_200);
        assertEquals(TAIL, fixture.position());
        clock.playing = false;
        clock.state = Player.STATE_ENDED;
        advance(1_100);
        assertEquals(TIMELINE, fixture.position());
    }

    @Test public void scrubbingAndNativeTransitionUseTheNewTimeline() {
        Clock clock = new Clock();
        Fixture fixture = attach(clock, ExoPlayer.class);
        advance(2_200);
        assertEquals(TAIL, fixture.position());
        fixture.view.onScrubStart(fixture.view.findViewById(R.id.timeBar), 25_000L);
        advance(1_200);
        assertEquals("00:25", fixture.position());
        fixture.view.onScrubStop(fixture.view.findViewById(R.id.timeBar), 25_000L, true);
        assertEquals(TIMELINE, fixture.position());
        clock.item = new MediaItem.Builder().setMediaId("next").setUri("https://example.invalid/next").build();
        clock.position = 1_000L;
        fixture.view.onMediaItemTransition(clock.item, Player.MEDIA_ITEM_TRANSITION_REASON_AUTO);
        advance(1_100);
        assertEquals("00:01", fixture.position());
        assertEquals(TIMELINE, fixture.duration());
    }

    private static Fixture attach(Clock clock, Class<? extends Player> type) {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        CustomSeekView view = new CustomSeekView(activity);
        activity.setContentView(view);
        assertTrue("seek view must receive real window callbacks", view.isAttachedToWindow());
        Player player = (Player) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> switch (method.getName()) {
            case "getDuration", "getBufferedPosition" -> END;
            case "getCurrentPosition" -> clock.position;
            case "getCurrentMediaItem" -> clock.item;
            case "getPlaybackState" -> clock.state;
            case "getPlaybackParameters" -> PlaybackParameters.DEFAULT;
            case "isPlaying" -> clock.playing;
            case "isPlayingAd", "isCurrentMediaItemLive" -> false;
            default -> null;
        });
        view.setPlayer(player);
        return new Fixture(activity, view);
    }

    private static void advance(long ms) {
        Shadow.<ShadowLooper>extract(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));
    }

    private static void capture(CustomSeekView view, String phase) throws Exception {
        String folder = System.getenv("WEBHTV_TAIL_CAPTURE");
        if (folder == null) return;
        int width = 1920;
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        view.layout(0, 0, width, view.getMeasuredHeight());
        assertTrue(view.findViewById(R.id.timeBar).getWidth() > width / 2);
        Bitmap image = Bitmap.createBitmap(width, view.getMeasuredHeight() + 32, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(image);
        canvas.drawColor(Color.rgb(55, 89, 97));
        canvas.translate(0f, 16f);
        view.draw(canvas);
        try (var out = new FileOutputStream(new File(folder, "exo-tail-" + phase + ".png"))) {
            assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, out));
        }
        image.recycle();
    }

    public static class TestApp extends App { @Override public void onCreate() { Init.set(this); } }

    private static final class Clock {
        long position = 788_334L;
        int state = Player.STATE_READY;
        boolean playing = true;
        MediaItem item = new MediaItem.Builder().setMediaId("previous").setUri("https://example.invalid/previous").build();
    }

    private record Fixture(Activity activity, CustomSeekView view) {
        String position() { return ((TextView) view.findViewById(R.id.position)).getText().toString(); }
        String duration() { return ((TextView) view.findViewById(R.id.duration)).getText().toString(); }
    }
}
