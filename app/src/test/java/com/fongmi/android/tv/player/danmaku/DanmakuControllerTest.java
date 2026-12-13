package com.fongmi.android.tv.player.danmaku;

import android.os.Handler;
import android.os.HandlerThread;

import androidx.media3.ui.danmaku.Danmaku;
import androidx.media3.ui.danmaku.DanmakuController;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Shadows;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowLooper;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class DanmakuControllerTest {

    private DanmakuController controller;

    @Before
    public void setUp() {
        controller = new DanmakuController();
    }

    @After
    public void tearDown() {
        controller.release();
    }

    @Test
    public void loadedItemsAreSortedImmutableSnapshots() throws Exception {
        Danmaku later = item("later", 300L);
        Danmaku earlier = item("earlier", 100L);
        controller.setItems(Arrays.asList(later, earlier));
        drainLoader();

        List<Danmaku> firstSnapshot = controller.getItems();
        assertEquals(2, firstSnapshot.size());
        assertSame(earlier, firstSnapshot.get(0));
        assertSame(later, firstSnapshot.get(1));
        try {
            firstSnapshot.clear();
            fail("loaded-item snapshot must be immutable");
        } catch (UnsupportedOperationException expected) {
        }

        Danmaku replacement = item("replacement", 200L);
        controller.setItems(Collections.singletonList(replacement));
        drainLoader();
        assertEquals(2, firstSnapshot.size());
        assertEquals(Collections.singletonList(replacement), controller.getItems());
    }

    @Test
    public void clearDropsSnapshotAndRejectsPendingLoadDelivery() throws Exception {
        controller.setItems(Collections.singletonList(item("current", 100L)));
        drainLoader();
        assertEquals(1, controller.getItems().size());

        controller.setItems(Collections.singletonList(item("stale", 200L)));
        controller.clearItems();
        drainLoader();
        assertTrue(controller.getItems().isEmpty());
    }

    private static Danmaku item(String text, long timeMs) {
        return new Danmaku(text, timeMs, Danmaku.TYPE_SCROLL, 0xffffffff, 0f,
                Danmaku.POOL_NORMAL, "", 0L);
    }

    private void drainLoader() throws Exception {
        Field field = DanmakuController.class.getDeclaredField("loaderHandler");
        field.setAccessible(true);
        Handler handler = (Handler) field.get(controller);
        if (handler != null) {
            CountDownLatch idle = new CountDownLatch(1);
            handler.post(idle::countDown);
            assertTrue("danmaku loader reaches queued work", idle.await(5, TimeUnit.SECONDS));
        }
        ShadowLooper.idleMainLooper();
    }
}
