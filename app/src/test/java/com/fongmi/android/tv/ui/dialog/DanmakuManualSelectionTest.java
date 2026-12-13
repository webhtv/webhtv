package com.fongmi.android.tv.ui.dialog;

import static org.junit.Assert.*;
import android.net.Uri;
import android.os.Bundle;
import androidx.fragment.app.DialogFragment;
import com.fongmi.android.tv.bean.Danmaku;
import com.fongmi.android.tv.player.PlayerManager;
import com.fongmi.android.tv.setting.DanmakuSettingTest;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.function.LongConsumer;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = DanmakuSettingTest.TestApp.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class DanmakuManualSelectionTest {
    @Test public void bothSearchesDropStaleResultsErrorsAndSelections() throws Exception {
        for (Class<?> type : List.of(DanmakuSearchDialog.class, DanmakuSearchInputDialog.class)) {
            ManualPlayer player = player();
            Object dialog = type.getConstructor().newInstance();
            type.getMethod("player", PlayerManager.class).invoke(dialog, player);
            type.getMethod("onManualSelection", Runnable.class).invoke(dialog, (Runnable) () -> player.events.add("manual"));
            player.trace = "episode-2";
            invoke(dialog, "onSuccess", List.class, List.of(Danmaku.from("https://example.com/old.xml")));
            if (type == DanmakuSearchDialog.class) invoke(dialog, "onError", Exception.class, new Exception("old"));
            else invoke(dialog, "showError", String.class, "old");
            invoke(dialog, "onItemClick", Danmaku.class, Danmaku.from("https://example.com/old.xml"));
            assertTrue(type.getSimpleName(), player.events.isEmpty());
        }
    }

    @Test public void bothSearchesCancelAutoBeforeApplyingCurrentSelection() throws Exception {
        for (Class<?> type : List.of(DanmakuSearchDialog.class, DanmakuSearchInputDialog.class)) {
            ManualPlayer player = player();
            Object dialog = type.getConstructor().newInstance();
            type.getMethod("player", PlayerManager.class).invoke(dialog, player);
            type.getMethod("onManualSelection", Runnable.class).invoke(dialog, (Runnable) () -> player.events.add("manual"));
            invoke(dialog, "onItemClick", Danmaku.class, Danmaku.from("https://example.com/current.xml"));
            assertEquals(List.of("manual", "https://example.com/current.xml"), player.events);
        }
    }

    @Test public void pickerResultFromPreviousEpisodeDoesNotCancelOrReplaceCurrentSource() throws Exception {
        ManualPlayer player = player();
        DanmakuDialog dialog = DanmakuDialog.create().player(player).onManualSelection(() -> player.events.add("manual"));
        assertTrue(capture(dialog));
        player.trace = "episode-2";
        selectUri(dialog);
        assertTrue(player.events.isEmpty());
    }

    @Test public void pendingContentUriOnlySurvivesRecreationForItsOriginalOwner() throws Exception {
        ManualPlayer player = player();
        DanmakuDialog source = DanmakuDialog.create().player(player);
        assertTrue(capture(source));
        source.player(null);
        selectUri(source);
        source.setShowsDialog(false);
        var activity = org.robolectric.Robolectric.buildActivity(androidx.fragment.app.FragmentActivity.class).create().get();
        activity.getSupportFragmentManager().beginTransaction().add(source, "source").commitNow();
        androidx.fragment.app.Fragment.SavedState state = activity.getSupportFragmentManager().saveFragmentInstanceState(source);
        assertNotNull(state);
        DanmakuDialog restored = DanmakuDialog.create();
        attachRestored(restored, state);
        restored.onManualSelection(() -> player.events.add("manual")).player(player);
        assertEquals(List.of("manual", "content://documents/danmaku.xml"), player.events);
        player.events.clear();
        player.trace = "episode-2";
        DanmakuDialog stale = DanmakuDialog.create();
        attachRestored(stale, state);
        stale.onManualSelection(() -> player.events.add("manual")).player(player);
        assertTrue(player.events.isEmpty());
        ManualPlayer fresh = player();
        DanmakuDialog rebound = DanmakuDialog.create();
        attachRestored(rebound, state);
        rebound.onManualSelection(() -> fresh.events.add("manual")).player(fresh);
        assertTrue(fresh.events.isEmpty());
    }

    @Test public void hostRebindAppliesPickerResultOnlyAfterSavedOwnerRecreation() throws Exception {
        ManualPlayer owner = player();
        var controller = org.robolectric.Robolectric.buildActivity(RestorableHost.class).create().start().resume();
        RestorableHost activity = controller.get();
        activity.manager = owner;
        DanmakuDialog source = DanmakuDialog.create().player(owner);
        assertTrue(capture(source));
        source.player(null);
        selectUri(source);
        source.setShowsDialog(false);
        activity.getSupportFragmentManager().beginTransaction().add(source, "picker-source").commitNow();
        androidx.fragment.app.Fragment.SavedState state = activity.getSupportFragmentManager().saveFragmentInstanceState(source);
        activity.getSupportFragmentManager().beginTransaction().remove(source).commitNow();
        DanmakuDialog restored = DanmakuDialog.create();
        restored.setInitialSavedState(state);
        restored.setShowsDialog(false);
        activity.getSupportFragmentManager().beginTransaction().add(restored, "picker-restored").commitNow();
        assertEquals(List.of("manual", "content://documents/danmaku.xml"), owner.events);
        controller.pause().stop().destroy();
    }

    @Test public void pickerWithoutAnOriginCannotApplyToFutureMedia() throws Exception {
        DanmakuDialog dialog = DanmakuDialog.create();
        selectUri(dialog);
        ManualPlayer player = player();
        dialog.onManualSelection(() -> player.events.add("manual")).player(player);
        assertTrue(player.events.isEmpty());
    }

    @Test public void activityHostRestoresPendingUriOnlyForSameOriginatingPlayback() throws Exception {
        ManualPlayer owner = player();
        var controller = org.robolectric.Robolectric.buildActivity(RestorableHost.class).create().start().resume();
        RestorableHost activity = controller.get();
        activity.manager = null;
        DanmakuDialog source = DanmakuDialog.create().player(owner);
        assertTrue(capture(source));
        source.player(null);
        selectUri(source);
        source.setShowsDialog(false);
        var fm = activity.getSupportFragmentManager();
        fm.beginTransaction().add(source,"source").commitNow();
        androidx.fragment.app.Fragment.SavedState saved = fm.saveFragmentInstanceState(source);
        fm.beginTransaction().remove(source).commitNow();
        activity.manager = owner;
        DanmakuDialog restored = DanmakuDialog.create();
        restored.setInitialSavedState(saved); restored.setShowsDialog(false);
        fm.beginTransaction().add(restored,"restored").commitNow();
        assertEquals(List.of("manual","content://documents/danmaku.xml"),owner.events);
        controller.pause().stop().destroy();
    }

    private static boolean capture(DanmakuDialog dialog) throws Exception {
        Method capture = DanmakuDialog.class.getDeclaredMethod("capturePickerOwner");
        capture.setAccessible(true);
        return (boolean) capture.invoke(dialog);
    }

    private static void attachRestored(DanmakuDialog dialog, androidx.fragment.app.Fragment.SavedState state) {
        dialog.setInitialSavedState(state);
        dialog.setShowsDialog(false);
        var controller = org.robolectric.Robolectric.buildActivity(androidx.fragment.app.FragmentActivity.class).create();
        controller.get().getSupportFragmentManager().beginTransaction().add(dialog, "restored").commitNow();
    }

    private static void selectUri(DanmakuDialog dialog) throws Exception {
        Method selected = DanmakuDialog.class.getDeclaredMethod("onDanmakuUriSelected", Uri.class, int.class);
        selected.setAccessible(true);
        selected.invoke(dialog, Uri.parse("content://documents/danmaku.xml"), 0);
    }

    private static void invoke(Object target, String name, Class<?> parameter, Object value) throws Exception {
        Method method = target.getClass().getDeclaredMethod(name, parameter);
        method.setAccessible(true);
        method.invoke(target, value);
    }

    private static ManualPlayer player() throws Exception { return player("episode-1"); }

    private static ManualPlayer player(String trace) throws Exception {
        Class<?> unsafe = Class.forName("sun.misc.Unsafe");
        var field = unsafe.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        ManualPlayer player = (ManualPlayer) unsafe.getMethod("allocateInstance", Class.class).invoke(field.get(null), ManualPlayer.class);
        player.trace = trace;
        player.events = new ArrayList<>();
        player.offsetListeners = new ArrayList<>();
        return player;
    }

    public static final class ManualPlayer extends PlayerManager {
        String trace;
        List<String> events;
        List<LongConsumer> offsetListeners;
        long offset;
        ManualPlayer() { super(null); }
        @Override public String getPlaybackTraceId() { return trace; }
        @Override public String getKey() { return "series"; }
        @Override public String getUrl() { return "https://example.com/episode"; }
        @Override public boolean isReleased() { return false; }
        @Override public long getDanmakuTimeOffsetMs() { return offset; }
        @Override public void setDanmakuTimeOffsetMs(long value) { offset=value; if(offsetListeners!=null) for(LongConsumer l:List.copyOf(offsetListeners)) l.accept(offset); }
        @Override public void addDanmakuTimeOffsetListener(LongConsumer listener) { if(offsetListeners==null)offsetListeners=new ArrayList<>(); if(!offsetListeners.contains(listener))offsetListeners.add(listener); listener.accept(offset); }
        @Override public void removeDanmakuTimeOffsetListener(LongConsumer listener) { if(offsetListeners!=null)offsetListeners.remove(listener); }
        @Override public void setDanmaku(Danmaku item) { events.add(item.getUrl()); }
    }

    public static final class RestorableHost extends androidx.fragment.app.FragmentActivity implements DanmakuDialog.Host {
        ManualPlayer manager;
        @Override public boolean isDanmakuFullscreen() { return false; }
        @Override public PlayerManager currentDanmakuPlayer() { return manager; }
        @Override public void invalidateAutoDanmaku() { if (manager != null) manager.events.add("manual"); }
    }
}
