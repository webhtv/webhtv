package com.fongmi.android.tv.ui.activity;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.junit.Assume.assumeFalse;

import android.app.Instrumentation;
import android.content.Intent;
import android.content.res.Configuration;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.TextView;

import androidx.fragment.app.DialogFragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.platform.app.InstrumentationRegistry;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.config.LiveConfig;
import com.fongmi.android.tv.bean.Catchup;
import com.fongmi.android.tv.bean.Channel;
import com.fongmi.android.tv.bean.Epg;
import com.fongmi.android.tv.bean.EpgData;
import com.fongmi.android.tv.bean.Group;
import com.fongmi.android.tv.bean.Live;
import com.fongmi.android.tv.model.LiveViewModel;
import com.fongmi.android.tv.setting.PlayerSetting;
import com.fongmi.android.tv.utils.Formatters;
import com.fongmi.android.tv.utils.Util;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

public class LiveEpgFullscreenDeviceTest {
    private final Instrumentation device = InstrumentationRegistry.getInstrumentation();
    private final long now = System.currentTimeMillis();
    private LiveActivity activity;
    private RecyclerView channels, guide;
    private ServerSocket live, replay;
    private List<Live> sources;
    private Live home;
    private int padMode;

    @Before
    public void launch() throws Exception {
        assumeFalse("Mobile channel menu", Util.isLeanback());
        InetAddress local = InetAddress.getByName("127.0.0.1");
        // Keep live requests pending locally, and accept only the separate replay request.
        live = new ServerSocket(0, 8, local);
        replay = new ServerSocket(0, 8, local);
        Live source = new Live("test-guide", "http://127.0.0.1:" + live.getLocalPort());
        Group group = Group.create("Programs", false);
        group.getChannel().add(channel("One", 1));
        group.getChannel().add(channel("Two", 2));
        group.getChannel().add(channel("Empty", 1));
        source.getGroups().add(Group.create(R.string.keep));
        source.getGroups().add(group);
        LiveConfig config = LiveConfig.get();
        sources = new ArrayList<>(config.getLives());
        home = config.getHome();
        padMode = PlayerSetting.getPadLiveMode();
        device.runOnMainSync(() -> {
            PlayerSetting.putPadLiveMode(PlayerSetting.PAD_LIVE_STANDARD);
            config.getLives().clear();
            config.getLives().add(source);
            config.setHome(source);
        });
        Intent intent = new Intent(device.getTargetContext(), LiveActivity.class)
                .putExtra("empty", false).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        activity = (LiveActivity) device.startActivitySync(intent);
        await("portrait launch", () -> activity.hasWindowFocus() && isPortrait());
        // A landscape-native tablet may inflate layout-land before the portrait request takes effect.
        // LiveActivity handles orientation changes itself, so reload once in the settled configuration.
        int cardId = activity.getResources().getIdentifier("liveProgram", "id", activity.getPackageName());
        if (activity.findViewById(cardId) == null) {
            var monitor = device.addMonitor(LiveActivity.class.getName(), null, false);
            device.runOnMainSync(activity::recreate);
            LiveActivity portrait = (LiveActivity) device.waitForMonitorWithTimeout(monitor, 8000);
            assertNotNull("portrait recreation", portrait);
            activity = portrait;
        }
        device.runOnMainSync(() -> {
            channels = activity.findViewById(R.id.channel);
            guide = activity.findViewById(R.id.epgData);
        });
        await("initial channel guide", () -> activity.hasWindowFocus() && guide.getAdapter().getItemCount() == 3
                && url().endsWith("/One"));
    }

    @After
    public void restore() throws Exception {
        if (sources != null) device.runOnMainSync(() -> {
            if (activity != null) activity.finishAndRemoveTask();
            PlayerSetting.putPadLiveMode(padMode);
            LiveConfig config = LiveConfig.get();
            config.getLives().clear();
            config.getLives().addAll(sources);
            config.setHome(home);
        });
        if (activity != null) await("activity teardown", activity::isDestroyed);
        if (live != null) live.close();
        if (replay != null) replay.close();
    }

    @Test
    public void portraitToFullscreenGuideAndCatchup() throws Exception {
        checkPortraitProgramCard();
        fullscreen();
        checkCurrentChannelAndBack();
        checkChannelWithoutGuide();
        checkMultiLineChannel();
        checkCatchupInterval();
    }

    private void checkPortraitProgramCard() {
        await("portrait", this::isPortrait);
        device.runOnMainSync(() -> {
            int id = activity.getResources().getIdentifier("liveProgram", "id", activity.getPackageName());
            View card = activity.findViewById(id);
            assertNotNull(card);
            assertTrue(card.isShown() && card.performClick());
        });
        closeDialog("LiveProgramDialog");
    }

    private void checkCurrentChannelAndBack() {
        click(channels, 0);
        await("guide visible after current-channel click", () -> visible(guide, 1) && !channels.isShown());
        await("guide rows", () -> visible(guide, 2));
        click(guide, 2);
        device.waitForIdleSync();
        device.runOnMainSync(() -> assertTrue(guide.isShown() && url().endsWith("/One")));
        device.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
        await("back to current channel", () -> visible(channels, 0) && !guide.isShown());
    }

    private void checkChannelWithoutGuide() {
        click(channels, 2);
        await("switch to channel without guide", () -> !channels.isShown() && url().endsWith("/Empty"));
        openMenu();
        click(channels, 2);
        await("no guide closes menu", () -> !channels.isShown() && !guide.isShown());
    }

    private void checkMultiLineChannel() {
        openMenu();
        click(channels, 1);
        await("switched channel", () -> url().endsWith("/Two"));
        openMenu();
        SystemClock.sleep(ViewConfiguration.getDoubleTapTimeout() + 50L);
        device.runOnMainSync(() -> {
            View row = channels.findViewHolderForAdapterPosition(1).itemView;
            row.performClick();
            assertTrue("line selection needs a second tap", row.isShown());
            row.performClick();
        });
        closeDialog("LiveLineDialog");
        SystemClock.sleep(ViewConfiguration.getDoubleTapTimeout() + 50L);
        click(channels, 1);
        await("multiple-line single click", () -> visible(guide, 1));
        device.runOnMainSync(() -> {
            View row = guide.findViewHolderForAdapterPosition(1).itemView;
            TextView title = row.findViewById(R.id.title);
            assertEquals("Two program 0", title.getText().toString());
        });
    }

    private void checkCatchupInterval() throws Exception {
        click(guide, 0);
        String path = "/archive?from=" + (now - 120000) / 1000 + "&to=" + (now - 60000) / 1000;
        await("catchup URL and closed guide", () -> url().endsWith(path) && !guide.isShown());
        long deadline = SystemClock.uptimeMillis() + 8000;
        while (SystemClock.uptimeMillis() < deadline) {
            replay.setSoTimeout((int) Math.max(1, deadline - SystemClock.uptimeMillis()));
            try (Socket request = replay.accept()) {
                request.setSoTimeout(3000);
                String line = new BufferedReader(new InputStreamReader(request.getInputStream())).readLine();
                // A connection closed before sending HTTP is not a replay request.
                if (line == null) continue;
                assertEquals(path, line.split(" ")[1]);
                return;
            }
        }
        fail("No HTTP request for the selected program");
    }

    private Channel channel(String name, int lines) {
        Channel channel = Channel.create(name);
        String base = "http://127.0.0.1:" + live.getLocalPort() + "/" + name;
        channel.getUrls().add(base);
        if (lines > 1) channel.getUrls().add(base + "-backup");
        if (name.equals("Empty")) return channel;
        Epg epg = Epg.create(channel.getTvgId(), LocalDate.now().format(Formatters.DATE));
        for (int i = -1; i <= 1; i++) {
            EpgData item = new EpgData();
            item.setTitle(name + " program " + i);
            item.setStartTime(now + (i * 2L - 1) * 60000);
            item.setEndTime(now + (i * 2L + 1) * 60000);
            epg.getList().add(item);
        }
        epg.getList().get(0).setStartTime(now - 120000);
        channel.setData(epg);
        Catchup catchup = Catchup.create();
        catchup.setType("default");
        catchup.setSource("http://127.0.0.1:" + replay.getLocalPort() + "/archive?from=${(b)timestamp}&to=${(e)timestamp}");
        channel.setCatchup(catchup);
        return channel;
    }

    private boolean isPortrait() {
        return activity.getResources().getConfiguration().orientation == Configuration.ORIENTATION_PORTRAIT;
    }

    private void fullscreen() {
        await("portrait before fullscreen", () -> activity.hasWindowFocus() && isPortrait());
        device.runOnMainSync(() -> {
            int id = activity.getResources().getIdentifier("rotate", "id", activity.getPackageName());
            View rotate = activity.findViewById(id);
            assertNotNull(rotate);
            if (!rotate.isShown()) activity.onSingleTap();
            assertTrue("fullscreen button", rotate.isShown() && rotate.performClick());
        });
        await("fullscreen", () -> activity.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE && !channels.isShown());
        openMenu();
    }

    private void openMenu() {
        device.runOnMainSync(activity::onSingleTap);
        await("channel menu", () -> visible(channels, 2));
    }

    private String url() {
        var result = new ViewModelProvider(activity).get(LiveViewModel.class).url().getValue();
        return result == null ? "" : result.getRealUrl();
    }

    private void closeDialog(String name) {
        await(name, () -> {
            for (var fragment : activity.getSupportFragmentManager().getFragments()) {
                if (fragment instanceof DialogFragment dialog && name.equals(dialog.getClass().getSimpleName()) && dialog.isVisible()) {
                    dialog.dismissNow();
                    return true;
                }
            }
            return false;
        });
    }

    private boolean visible(RecyclerView list, int position) {
        var holder = list.findViewHolderForAdapterPosition(position);
        return holder != null && holder.itemView.isShown() && holder.itemView.getWidth() > 0;
    }

    private void click(RecyclerView list, int position) {
        device.runOnMainSync(() -> {
            assertTrue(visible(list, position));
            assertTrue(list.findViewHolderForAdapterPosition(position).itemView.performClick());
        });
    }

    private void await(String label, BooleanSupplier ready) {
        long deadline = SystemClock.uptimeMillis() + 8000;
        boolean[] done = new boolean[1];
        while (SystemClock.uptimeMillis() < deadline) {
            device.runOnMainSync(() -> done[0] = ready.getAsBoolean());
            if (done[0]) return;
            SystemClock.sleep(40);
        }
        String[] state = new String[1];
        device.runOnMainSync(() -> state[0] = "focus=" + activity.hasWindowFocus() + ", channels=" + (channels != null && channels.isShown())
                + ", guide=" + (guide != null && guide.isShown()) + ", orientation=" + activity.getResources().getConfiguration().orientation);
        fail("Timed out: " + label + " (" + state[0] + ")");
    }
}
