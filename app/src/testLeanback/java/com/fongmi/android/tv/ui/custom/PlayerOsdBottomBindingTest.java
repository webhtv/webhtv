package com.fongmi.android.tv.ui.custom;

import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.media3.common.C;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.player.PlayerManager;
import com.fongmi.android.tv.setting.PlayerSetting;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.util.ReflectionHelpers;

import static org.junit.Assert.assertEquals;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = App.class, shadows = PlayerOsdBottomBindingTest.ProgressPlayerShadow.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class PlayerOsdBottomBindingTest {

    private boolean originalProgress;
    private boolean originalTraffic;

    @Before
    public void enableProgressAndTraffic() {
        originalProgress = PlayerSetting.isOsdProgress();
        originalTraffic = PlayerSetting.isOsdTraffic();
        PlayerSetting.putOsdProgress(true);
        PlayerSetting.putOsdTraffic(true);
    }

    @After
    public void restoreSettings() {
        PlayerSetting.putOsdProgress(originalProgress);
        PlayerSetting.putOsdTraffic(originalTraffic);
    }

    @Test
    public void equalProgressTextIsNotReassignedButPositionAndDurationStayFresh() {
        Fixture fixture = new Fixture();
        for (int i = 0; i < 5; i++) fixture.bindProgress(fixture.source.player);
        fixture.assertProgress("00:01 / 01:00", View.VISIBLE);
        assertEquals("equal displayed progress must notify once", 1, fixture.progressWatcher.changes);
        assertEquals(5, fixture.source.shadow.positionReads);
        assertEquals(5, fixture.source.shadow.durationReads);

        fixture.source.shadow.position = 1_100;
        fixture.bindProgress(fixture.source.player);
        assertEquals("same displayed second must remain unchanged", 1, fixture.progressWatcher.changes);
        assertEquals(6, fixture.source.shadow.positionReads);
        fixture.source.shadow.position = 2_000;
        fixture.bindProgress(fixture.source.player);
        fixture.assertProgress("00:02 / 01:00", View.VISIBLE);
        assertEquals(2, fixture.progressWatcher.changes);
        fixture.source.shadow.duration = 120_000;
        fixture.bindProgress(fixture.source.player);
        fixture.assertProgress("00:02 / 02:00", View.VISIBLE);
        assertEquals(3, fixture.progressWatcher.changes);
    }

    @Test
    public void liveMissingDurationAndDisabledSettingRetainProgressVisibility() {
        Fixture fixture = new Fixture();
        fixture.bindProgress(fixture.source.player);
        fixture.source.shadow.live = true;
        fixture.bindProgress(fixture.source.player);
        fixture.assertProgress("00:01 / 01:00", View.GONE);
        fixture.source.shadow.live = false;
        fixture.source.shadow.duration = 0;
        fixture.bindProgress(fixture.source.player);
        fixture.assertProgress("00:01 / 01:00", View.GONE);

        fixture.source.shadow.duration = 60_000;
        PlayerSetting.putOsdProgress(false);
        fixture.bindProgress(fixture.source.player);
        fixture.assertProgress("00:01 / 01:00", View.GONE);
        PlayerSetting.putOsdProgress(true);
        fixture.bindProgress(fixture.source.player);
        fixture.assertProgress("00:01 / 01:00", View.VISIBLE);
    }

    @Test
    public void unknownDurationDefersPositionReadsUntilProgressIsVisible() {
        Fixture fixture = new Fixture();
        ProgressPlayerShadow player = fixture.source.shadow;
        String previousText = fixture.progress.getText().toString();
        for (long duration : new long[]{0, C.TIME_UNSET, -1, 0, C.TIME_UNSET}) {
            player.duration = duration;
            fixture.bindProgress(fixture.source.player);
            fixture.assertProgress(previousText, View.GONE);
        }
        int hiddenPositionReads = player.positionReads;
        assertEquals(5, player.durationReads);

        player.duration = 120_000;
        player.position = 17_000;
        fixture.bindProgress(fixture.source.player);
        fixture.assertProgress("00:17 / 02:00", View.VISIBLE);
        assertEquals(6, player.durationReads);
        assertEquals(1, player.positionReads - hiddenPositionReads);
        assertEquals(0, hiddenPositionReads);
    }

    @Test
    public void progressRestoresExternallyChangedTextAndHidesWithoutPlayer() {
        Fixture fixture = new Fixture();
        fixture.bindProgress(fixture.source.player);
        fixture.progress.setText("External replacement");
        fixture.bindProgress(fixture.source.player);
        fixture.assertProgress("00:01 / 01:00", View.VISIBLE);
        assertEquals(3, fixture.progressWatcher.changes);
        fixture.bindProgress(null);
        fixture.assertProgress("00:01 / 01:00", View.GONE);
    }

    @Test
    public void equalTrafficTextIsNotReassignedAndChangesApplyImmediately() {
        Fixture fixture = new Fixture();
        ReflectionHelpers.setField(fixture.controller, "lastSpeedText", "1.5 MB/s");
        for (int i = 0; i < 5; i++) fixture.bindTraffic();
        fixture.assertTraffic("1.5 MB/s", View.VISIBLE);
        assertEquals("equal traffic must not repeat text changes", 1, fixture.trafficWatcher.changes);

        ReflectionHelpers.setField(fixture.controller, "lastSpeedText", "2.0 MB/s");
        fixture.bindTraffic();
        fixture.assertTraffic("2.0 MB/s", View.VISIBLE);
        assertEquals(2, fixture.trafficWatcher.changes);
    }

    @Test
    public void emptyTrafficAndExternalTextKeepExistingVisibilityRules() {
        Fixture fixture = new Fixture();
        ReflectionHelpers.setField(fixture.controller, "lastSpeedText", null);
        for (int i = 0; i < 5; i++) fixture.bindTraffic();
        fixture.assertTraffic("", View.GONE);
        assertEquals("null traffic must keep the already-empty View", 0, fixture.trafficWatcher.changes);

        ReflectionHelpers.setField(fixture.controller, "lastSpeedText", "");
        for (int i = 0; i < 5; i++) fixture.bindTraffic();
        fixture.assertTraffic("", View.GONE);
        assertEquals("equal empty traffic must not notify", 0, fixture.trafficWatcher.changes);

        ReflectionHelpers.setField(fixture.controller, "lastSpeedText", "3.0 MB/s");
        fixture.bindTraffic();
        fixture.traffic.setText("External replacement");
        fixture.bindTraffic();
        fixture.assertTraffic("3.0 MB/s", View.VISIBLE);
        assertEquals(3, fixture.trafficWatcher.changes);

        PlayerSetting.putOsdTraffic(false);
        fixture.bindTraffic();
        fixture.assertTraffic("3.0 MB/s", View.GONE);
        ReflectionHelpers.setField(fixture.controller, "lastSpeedText", "4.0 MB/s");
        PlayerSetting.putOsdTraffic(true);
        fixture.bindTraffic();
        fixture.assertTraffic("4.0 MB/s", View.VISIBLE);
        assertEquals(4, fixture.trafficWatcher.changes);
        ReflectionHelpers.setField(fixture.controller, "lastSpeedText", null);
        fixture.bindTraffic();
        fixture.assertTraffic("", View.GONE);
        fixture.bindTraffic();
        assertEquals("null clears visible text only once", 5, fixture.trafficWatcher.changes);
    }

    @Test
    public void negativePositionAndHourBoundaryStillFormatImmediately() {
        Fixture fixture = new Fixture();
        fixture.source.shadow.position = -1_000;
        fixture.bindProgress(fixture.source.player);
        fixture.assertProgress("00:00 / 01:00", View.VISIBLE);
        fixture.source.shadow.position = 3_600_000;
        fixture.source.shadow.duration = 7_200_000;
        fixture.bindProgress(fixture.source.player);
        fixture.assertProgress("1:00:00 / 2:00:00", View.VISIBLE);
    }

    @Test
    public void controlsAndUnknownDurationHideProgressWithoutDiscardingText() {
        Fixture fixture = new Fixture();
        fixture.bindProgress(fixture.source.player);
        ReflectionHelpers.setField(fixture.controller, "controlsVisible", true);
        fixture.bindProgress(fixture.source.player);
        fixture.assertProgress("00:01 / 01:00", View.GONE);
        ReflectionHelpers.setField(fixture.controller, "controlsVisible", false);
        fixture.bindProgress(fixture.source.player);
        fixture.assertProgress("00:01 / 01:00", View.VISIBLE);
        fixture.source.shadow.duration = -1;
        fixture.bindProgress(fixture.source.player);
        fixture.assertProgress("00:01 / 01:00", View.GONE);
        fixture.source.shadow.duration = 60_000;
        fixture.bindProgress(fixture.source.player);
        fixture.assertProgress("00:01 / 01:00", View.VISIBLE);
        assertEquals("visibility transitions must not rebind unchanged text", 1, fixture.progressWatcher.changes);
    }

    private static final class Fixture {
        final MutableSource source = new MutableSource();
        final TextView progress;
        final TextView traffic;
        final PlayerOsdController controller;
        final CountingWatcher progressWatcher = new CountingWatcher();
        final CountingWatcher trafficWatcher = new CountingWatcher();

        Fixture() {
            var context = new ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_App);
            View root = LayoutInflater.from(context).inflate(R.layout.view_player_osd, null, false);
            progress = root.findViewById(R.id.osdBottomLeft);
            traffic = root.findViewById(R.id.osdBottomRight);
            controller = new PlayerOsdController(root, root.findViewById(R.id.osdTopLeft), root.findViewById(R.id.osdTopRight),
                    progress, traffic, root.findViewById(R.id.osdDiagnostics), root.findViewById(R.id.osdMiniProgress), source, 14f);
            progress.addTextChangedListener(progressWatcher);
            traffic.addTextChangedListener(trafficWatcher);
        }

        void bindProgress(PlayerManager player) {
            ReflectionHelpers.callInstanceMethod(controller, "setBottomLeft",
                    ReflectionHelpers.ClassParameter.from(PlayerManager.class, player));
        }

        void bindTraffic() {
            ReflectionHelpers.callInstanceMethod(controller, "setBottomRight");
        }

        void assertProgress(String text, int visibility) {
            assertEquals(text, progress.getText().toString());
            assertEquals(visibility, progress.getVisibility());
        }

        void assertTraffic(String text, int visibility) {
            assertEquals(text, traffic.getText().toString());
            assertEquals(visibility, traffic.getVisibility());
        }
    }

    private static final class MutableSource implements PlayerOsdController.Source {
        final PlayerManager player = new PlayerManager(null);
        final ProgressPlayerShadow shadow = Shadow.extract(player);

        @Override
        public PlayerManager getPlayer() {
            return player;
        }

        @Override
        public String getTitle() {
            return "";
        }
    }

    private static final class CountingWatcher implements TextWatcher {
        int changes;

        @Override
        public void beforeTextChanged(CharSequence text, int start, int count, int after) {}

        @Override
        public void onTextChanged(CharSequence text, int start, int before, int count) {
            changes++;
        }

        @Override
        public void afterTextChanged(Editable text) {}
    }

    @Implements(PlayerManager.class)
    public static class ProgressPlayerShadow {
        @Implementation
        protected void __constructor__(PlayerManager.Callback callback) {}

        @Implementation
        protected long getPosition() {
            positionReads++;
            return position;
        }

        long position = 1_000;
        long duration = 60_000;
        boolean live;
        int positionReads;
        int durationReads;

        @Implementation
        protected long getDuration() {
            durationReads++;
            return duration;
        }

        @Implementation
        protected boolean isLive() {
            return live;
        }
    }
}
