package com.fongmi.android.tv.ui.activity;

import android.app.Activity;
import android.app.Dialog;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.Flag;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.history.HistorySourceResolver;
import com.fongmi.android.tv.playback.HistoryResumePayload;
import com.fongmi.android.tv.ui.novel.NovelRouter;
import com.fongmi.android.tv.utils.Task;
import com.github.catvod.Init;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowLooper;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;
@RunWith(RobolectricTestRunner.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@LooperMode(LooperMode.Mode.PAUSED)
@Config(sdk = 28, application = HistoryResumeCancellationTest.QuietApp.class, shadows = {
        HistoryResumeCancellationTest.DeferredTask.class, HistoryResumeCancellationTest.Resolver.class,
        HistoryResumeCancellationTest.Payload.class, HistoryResumeCancellationTest.CurrentConfig.class,
        HistoryResumeCancellationTest.Reader.class, HistoryResumeCancellationTest.Player.class})
public class HistoryResumeCancellationTest {
    public static class QuietApp extends App {
        @Override public void onCreate() { Init.set(this); }
    }

    private Activity activity;
    private final AtomicInteger launches = new AtomicInteger();

    @Before public void setUp() {
        activity = Robolectric.buildActivity(Activity.class).setup().get();
        activity.setTheme(R.style.Theme_Base);
        DeferredTask.tasks.clear();
        Payload.history = new History();
        Payload.history.setKey("site@@@vod@@@7");
        Payload.history.setCid(7);
        Payload.restores = 0;
        Resolver.result = new HistorySourceResolver.Resolved(new Vod(), null, null);
        Player.starts = 0;
    }

    @Test public void backDismissesAutomaticMatchWithoutLeavingThePage() throws Exception {
        Dialog loading = startAuto();
        back(loading);
        assertFalse("Back must dismiss automatic matching", loading.isShowing());
        assertFalse(activity.isFinishing());
        assertTrue("matching future must receive cancellation", DeferredTask.tasks.get(0).future.isCancelled());
        assertEquals(0, launches.get());
    }

    @Test public void cancelledLateSuccessCannotLaunchPlaybackOrRetry() throws Exception {
        Dialog loading = startAuto();
        back(loading);
        finish(0);
        assertEquals("cancelled reply must stop before history validation/retry", 0, Payload.restores);
        assertEquals(0, Player.starts);
        assertEquals(0, launches.get());
        assertEquals(1, DeferredTask.tasks.size());
        assertFalse(loading.isShowing());
    }

    @Test public void cancelledLateFailureCannotShowFallback() throws Exception {
        Resolver.result = null;
        Dialog loading = startAuto();
        back(loading);
        finish(0);
        assertSame(loading, ShadowDialog.getLatestDialog());
        assertFalse(ShadowDialog.getLatestDialog().isShowing());
        assertEquals(0, Payload.restores);
    }

    @Test public void alreadyQueuedReplyIsIgnoredWhenBackWinsOnTheUiThread() throws Exception {
        Dialog loading = startAuto();
        DeferredTask.tasks.get(0).work.run();
        back(loading);
        ShadowLooper.shadowMainLooper().idle();
        assertEquals(0, Payload.restores);
        assertEquals(0, Player.starts);
        assertEquals(0, launches.get());
    }

    @Test public void cancellingOlderDialogCannotInvalidateNewerRequest() throws Exception {
        Dialog old = startAuto();
        Dialog fresh = startAuto();
        back(old);
        assertFalse(DeferredTask.tasks.get(1).future.isCancelled());
        finish(0);
        assertTrue(fresh.isShowing());
        finish(1);
        assertFalse(fresh.isShowing());
        assertEquals(1, Player.starts);
        assertEquals(1, launches.get());
    }

    @Test public void freshRequestAfterCancellationCompletesNormally() throws Exception {
        back(startAuto());
        startAuto();
        finish(0);
        finish(1);
        assertEquals(1, Player.starts);
        assertEquals(1, launches.get());
    }

    @Test public void normalFailureStillShowsFallback() throws Exception {
        Resolver.result = null;
        Dialog loading = startAuto();
        finish(0);
        assertFalse(loading.isShowing());
        assertNotSame(loading, ShadowDialog.getLatestDialog());
        assertTrue(ShadowDialog.getLatestDialog().isShowing());
        assertEquals(0, launches.get());
    }

    @Test public void manualLoadingRetainsNoncancelableBackPolicy() throws Exception {
        Method method = HistoryResumeCoordinator.class.getDeclaredMethod("showLoading", Activity.class);
        method.setAccessible(true);
        Dialog loading = (Dialog) method.invoke(null, activity);
        back(loading);
        assertTrue(loading.isShowing());
        assertFalse(activity.isFinishing());
        loading.dismiss();
    }

    private Dialog startAuto() throws Exception {
        Method method = HistoryResumeCoordinator.class.getDeclaredMethod("resolveAuto", Activity.class, History.class, Runnable.class);
        method.setAccessible(true);
        method.invoke(null, activity, Payload.history, (Runnable) launches::incrementAndGet);
        return ShadowDialog.getLatestDialog();
    }

    private static void back(Dialog dialog) {
        dialog.onBackPressed();
        ShadowLooper.shadowMainLooper().idle();
    }

    private static void finish(int index) {
        // Deliver even cancelled work: site implementations may ignore interruption.
        DeferredTask.tasks.get(index).work.run();
        ShadowLooper.shadowMainLooper().idle();
    }

    private static final class Pending {
        final Runnable work;
        final FutureTask<Void> future;
        Pending(Runnable work) { this.work = work; this.future = new FutureTask<>(work, null); }
    }

    @Implements(value = Task.class, isInAndroidSdk = false)
    public static class DeferredTask {
        static final List<Pending> tasks = new ArrayList<>();
        @Implementation protected static void execute(Runnable work) { tasks.add(new Pending(work)); }
        @Implementation protected static Future<?> submit(Runnable work) {
            Pending task = new Pending(work);
            tasks.add(task);
            return task.future;
        }
    }

    @Implements(value = HistorySourceResolver.class, isInAndroidSdk = false)
    public static class Resolver {
        static HistorySourceResolver.Resolved result;
        @Implementation protected static HistorySourceResolver.Resolved resolveAuto(History history) { return result; }
    }

    @Implements(value = HistoryResumePayload.class, isInAndroidSdk = false)
    public static class Payload {
        static History history;
        static int restores;
        @Implementation protected static String encode(History value) { return value.getKey(); }
        @Implementation protected static History restore(int cid, String key) { restores++; return history; }
    }

    @Implements(value = VodConfig.class, isInAndroidSdk = false)
    public static class CurrentConfig {
        @Implementation protected static int getCid() { return 11; }
    }

    @Implements(value = NovelRouter.class, isInAndroidSdk = false)
    public static class Reader {
        @Implementation protected static boolean openHistory(Activity activity, History history, Vod vod,
                Flag flag, Episode episode, int cid, NovelRouter.Fallback fallback) { return false; }
    }

    @Implements(value = VideoActivity.class, isInAndroidSdk = false)
    public static class Player {
        static int starts;
        @Implementation protected static void startFromResolvedHistory(Activity activity, History history,
                Vod vod, Flag flag, Episode episode) { starts++; }
    }
}
