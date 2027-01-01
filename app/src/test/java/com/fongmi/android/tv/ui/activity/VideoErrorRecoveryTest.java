package com.fongmi.android.tv.ui.activity;

import static org.junit.Assert.assertEquals;

import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

import androidx.media3.common.Player;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.ActivityVideoBinding;
import com.fongmi.android.tv.player.PlayerManager;
import com.fongmi.android.tv.service.PlaybackService;
import com.fongmi.android.tv.setting.PlayerSetting;
import com.fongmi.android.tv.ui.adapter.EpisodeAdapter;
import com.fongmi.android.tv.utils.Clock;
import com.fongmi.android.tv.utils.Util;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = PlaybackLifecycleOwnershipTest.TestApp.class)
public class VideoErrorRecoveryTest {
    private TestVideo video;
    private PlayerManager manager;
    private View error;
    private TextView message;

    @Before
    public void showTimeout() throws Exception {
        PlayerSetting.putPlayer(PlayerSetting.EXO);
        var controller = Robolectric.buildActivity(TestVideo.class);
        video = controller.get();
        video.setTheme(com.google.android.material.R.style.Theme_MaterialComponents_DayNight_NoActionBar);
        controller.create();
        manager = new PlayerManager(null);
        PlaybackService service = new PlaybackService();
        ReflectionHelpers.setField(service, "player", manager);
        ReflectionHelpers.setField(video, "mService", service);
        ReflectionHelpers.setField(video, "mClock", Clock.create());
        if (Util.isMobile()) {
            Class<?> pip = VideoActivity.class.getDeclaredField("mPiP").getType();
            ReflectionHelpers.setField(video, "mPiP", pip.getConstructor().newInstance());
        } else {
            ReflectionHelpers.setField(video, "mEpisodeAdapter", new EpisodeAdapter(video, 0));
        }

        ActivityVideoBinding binding = ReflectionHelpers.getField(video, "mBinding");
        error = binding.widget.error;
        message = error instanceof TextView text ? text : error.findViewById(R.id.text);
        String timeout = video.getString(R.string.error_play_timeout);
        ReflectionHelpers.callInstanceMethod(VideoActivity.class, video, "showError",
                ReflectionHelpers.ClassParameter.from(String.class, timeout));
        assertEquals(View.VISIBLE, error.getVisibility());
        assertEquals(timeout, message.getText().toString());
    }

    @After
    public void tearDown() {
        if (manager != null) manager.release();
    }

    @Test
    public void readyWithoutBufferingClearsTimeout() {
        video.onStateChanged(Player.STATE_READY);
        assertErrorCleared();
    }

    @Test
    public void resumingWithoutAnotherReadyClearsTimeout() {
        video.onPlayingChanged(true);
        assertErrorCleared();
    }

    @Test
    public void idleAndNotPlayingKeepTheActualFailureVisible() {
        video.onStateChanged(Player.STATE_IDLE);
        video.onPlayingChanged(false);
        assertEquals(View.VISIBLE, error.getVisibility());
        assertEquals(video.getString(R.string.error_play_timeout), message.getText().toString());
    }

    private void assertErrorCleared() {
        assertEquals(View.GONE, error.getVisibility());
        assertEquals("", message.getText().toString());
    }

    public static class TestVideo extends VideoActivity {
        @Override protected void initView(Bundle state) { }
        @Override protected void initEvent() { }
        @Override protected boolean customWall() { return false; }
    }
}
