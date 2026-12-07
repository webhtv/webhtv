package com.fongmi.android.tv.ui.activity;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.server.Server;
import com.github.catvod.net.OkHttp;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class HomeStartupLifecycleTest {

    @After
    public void tearDown() {
        Server.get().stop();
        OkHttp.cancelAll();
    }

    @Test
    public void exitingHomeActivityBeforeDelayedConfigCallbackInvalidatesCallbackAndCleansUp() {
        ActivityController<HomeActivity> controller = Robolectric.buildActivity(HomeActivity.class).create();
        HomeActivity activity = controller.get();

        assertTrue("Live HomeActivity should accept callbacks", activity.canAcceptConfigCallback());
        Callback startupCallback = activity.getCallbackForTest();

        // Exit HomeActivity before delayed config load completes
        activity.finish();
        controller.destroy();

        assertFalse("Destroyed HomeActivity must reject late callbacks", activity.canAcceptConfigCallback());
        // Invoking late success/error on destroyed HomeActivity must safely no-op without touching destroyed binding
        startupCallback.success();
        startupCallback.error("delayed error");
        ShadowLooper.shadowMainLooper().idle();
        // Advancing past 2500ms after onDestroy must not run canceled permission / DLNA delayed runnables (M3)
        ShadowLooper.shadowMainLooper().idleFor(3, java.util.concurrent.TimeUnit.SECONDS);
    }

    @Test
    public void destroyLifecycleDistinguishesGenuineExitFromRecreationAndPlayback() {
        assertTrue("Genuine exit with no background playback or sibling activity must release services",
                HomeActivity.shouldReleaseServicesOnDestroy(true, false, false, false));
        assertFalse("Activity recreation must preserve services",
                HomeActivity.shouldReleaseServicesOnDestroy(true, true, false, false));
        assertFalse("Background playback must preserve services",
                HomeActivity.shouldReleaseServicesOnDestroy(true, false, true, false));
        assertFalse("System reclaim while another Activity is active must preserve services",
                HomeActivity.shouldReleaseServicesOnDestroy(false, false, false, true));
    }
}
