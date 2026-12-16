package com.fongmi.android.tv.player.danmaku;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.net.Uri;
import android.os.Looper;

import androidx.media3.ui.danmaku.Danmaku;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class SpiderDanmakuSessionTest {

    @Test
    public void preservesRichContentAndSeparatesStateFromBatches() throws Exception {
        Events events = new Events();
        LinkedBlockingQueue<Subscription> subscriptions = new LinkedBlockingQueue<>();
        SpiderDanmakuSession session = new SpiderDanmakuSession(events, (uri, emit) -> {
            Subscription subscription = new Subscription(uri, emit);
            subscriptions.put(subscription);
            return subscription;
        });
        try {
            session.start(Uri.parse("spider://site/room"), 77L);
            Subscription subscription = take(subscriptions);
            subscription.emit(new JSONObject().put("state", "ready").put("msg", "connected"));
            subscription.emit(new JSONObject()
                    .put("text", "gradient text")
                    .put("type", Danmaku.TYPE_REVERSE)
                    .put("size", 42.5)
                    .put("color", 0x123456)
                    .put("colors", new JSONArray().put(0x112233).put(0xabcdef).put(0x010203)));
            idleMain(60);

            assertEquals(77L, events.batchOwner);
            assertEquals(1, events.batches.size());
            Danmaku item = events.batches.get(0).get(0);
            assertEquals("gradient text", item.text);
            assertEquals(Danmaku.TYPE_REVERSE, item.type);
            assertEquals(42.5f, item.textSizeSp, 0f);
            assertEquals(0xff123456, item.color);
            assertEquals(3, item.sourceGradientColors.length);
            assertEquals(0xff112233, item.sourceGradientColors[0]);
            assertEquals(0xffabcdef, item.sourceGradientColors[1]);
            assertEquals(SpiderDanmakuSession.State.READY, events.lastState);
            assertEquals("connected", events.lastMessage);
        } finally {
            session.close();
            idleMain(1);
        }
    }

    @Test
    public void rejectsMalformedRichContentAndBoundsTextAndMessages() throws Exception {
        Events events = new Events();
        LinkedBlockingQueue<Subscription> subscriptions = new LinkedBlockingQueue<>();
        SpiderDanmakuSession session = new SpiderDanmakuSession(events, (uri, emit) -> {
            Subscription subscription = new Subscription(uri, emit);
            subscriptions.put(subscription);
            return subscription;
        });
        try {
            session.start(Uri.parse("spider://site/room"), 5L);
            Subscription subscription = take(subscriptions);
            subscription.emit(new JSONObject().put("text", " ").put("type", Danmaku.TYPE_SCROLL));
            subscription.emit(new JSONObject().put("text", "valid").put("type", 1.5));
            subscription.emit(new JSONObject().put("text", "valid").put("size", "NaN"));
            subscription.emit(new JSONObject().put("text", "valid").put("color", 0x1000000));
            subscription.emit(new JSONObject().put("text", "valid").put("colors", new JSONArray().put(1)));
            subscription.emit(new JSONObject().put("state", "connected"));
            idleMain(100);

            assertTrue(events.batches.isEmpty());
            assertEquals(SpiderDanmakuSession.State.ERROR, events.lastState);
            assertTrue(events.lastMessage.length() <= 512);
            assertFalse(events.lastMessage.contains("spider://"));
        } finally {
            session.close();
            idleMain(1);
        }
    }

    @Test
    public void overlongStateMessageIsRejectedWhileItsSessionIsStillActive() throws Exception {
        Events events = new Events();
        LinkedBlockingQueue<Subscription> subscriptions = new LinkedBlockingQueue<>();
        SpiderDanmakuSession session = new SpiderDanmakuSession(events, (uri, emit) -> {
            Subscription subscription = new Subscription(uri, emit); subscriptions.put(subscription); return subscription;
        });
        try {
            session.start(Uri.parse("spider://site/room"), 17L);
            take(subscriptions).emit(new JSONObject().put("state", "retrying").put("msg", "x".repeat(513)));
            idleMain(100);
            assertEquals(SpiderDanmakuSession.State.ERROR, events.lastState);
            assertTrue(events.lastMessage.length() <= 512);
            assertTrue(events.batches.isEmpty());
        } finally { session.close(); idleMain(1); }
    }

    @Test
    public void coalescesRestartFloodAndRejectsCallbacksFromOldOwner() throws Exception {
        Events events = new Events();
        CountDownLatch firstEntered = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        LinkedBlockingQueue<Subscription> subscriptions = new LinkedBlockingQueue<>();
        AtomicInteger starts = new AtomicInteger();
        SpiderDanmakuSession session = new SpiderDanmakuSession(events, (uri, emit) -> {
            int start = starts.incrementAndGet();
            Subscription subscription = new Subscription(uri, emit);
            subscriptions.put(subscription);
            if (start == 1) {
                firstEntered.countDown();
                releaseFirst.await(2, TimeUnit.SECONDS);
            }
            return subscription;
        });
        try {
            session.start(Uri.parse("spider://site/first"), 1L);
            assertTrue(firstEntered.await(2, TimeUnit.SECONDS));
            Subscription old = take(subscriptions);
            for (int i = 2; i < 102; i++) session.start(Uri.parse("spider://site/room" + i), i);
            session.start(Uri.parse("spider://site/latest"), 102L);
            old.emit(new JSONObject().put("text", "stale"));
            releaseFirst.countDown();
            Subscription latest = take(subscriptions);
            assertEquals("latest", DanmakuUrlPolicy.parseSpider(latest.uri).id());
            assertEquals(2, starts.get());
            old.emit(new JSONObject().put("text", "late"));
            latest.emit(new JSONObject().put("text", "current"));
            idleMain(60);

            assertEquals(1, events.batches.size());
            assertEquals("current", events.batches.get(0).get(0).text);
            assertEquals(102L, events.batchOwner);
            assertEquals(1, old.closed.get());
        } finally {
            releaseFirst.countDown();
            session.close();
            idleMain(1);
        }
    }

    @Test
    public void stopBeforeSubscribeReturnsDropsCallbackAndClosesLateHandleOnce() throws Exception {
        Events events = new Events();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        LinkedBlockingQueue<Subscription> subscriptions = new LinkedBlockingQueue<>();
        SpiderDanmakuSession session = new SpiderDanmakuSession(events, (uri, emit) -> {
            Subscription subscription = new Subscription(uri, emit);
            subscriptions.put(subscription);
            entered.countDown();
            release.await(2, TimeUnit.SECONDS);
            return subscription;
        });
        try {
            session.start(Uri.parse("spider://site/room"), 10L);
            assertTrue(entered.await(2, TimeUnit.SECONDS));
            Subscription late = take(subscriptions);
            late.emit(new JSONObject().put("text", "must be dropped"));
            session.stop();
            release.countDown();
            awaitClosed(late);
            idleMain(100);

            assertEquals(1, late.closed.get());
            assertTrue(events.batches.isEmpty());
            assertEquals(SpiderDanmakuSession.State.STOPPED, events.lastState);
        } finally {
            release.countDown();
            session.close();
            idleMain(1);
        }
    }

    @Test
    public void backpressureCapsPendingItemsAndEveryBatchAtThirtyTwo() throws Exception {
        Events events = new Events();
        AtomicLong elapsed = new AtomicLong(100L);
        LinkedBlockingQueue<Subscription> subscriptions = new LinkedBlockingQueue<>();
        SpiderDanmakuSession session = new SpiderDanmakuSession(events, (uri, emit) -> {
            Subscription subscription = new Subscription(uri, emit);
            subscriptions.put(subscription);
            return subscription;
        }, elapsed::get);
        try {
            session.start(Uri.parse("spider://site/room"), 9L);
            Subscription subscription = take(subscriptions);
            for (int i = 0; i < 400; i++) subscription.emit(new JSONObject().put("text", "item-" + i));
            idleMain(1000);

            assertEquals(256, events.batches.stream().mapToInt(List::size).sum());
            assertTrue(events.batches.stream().allMatch(batch -> batch.size() <= 32));
            assertEquals("item-144", events.batches.get(0).get(0).text);
            List<Danmaku> last = events.batches.get(events.batches.size() - 1);
            assertEquals("item-399", last.get(last.size() - 1).text);
        } finally {
            session.close();
            idleMain(1);
        }
    }

    private static Subscription take(LinkedBlockingQueue<Subscription> values) throws InterruptedException {
        Subscription subscription = values.poll(2, TimeUnit.SECONDS);
        assertNotNull(subscription);
        return subscription;
    }

    private static void awaitClosed(Subscription subscription) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (subscription.closed.get() == 0 && System.nanoTime() < deadline) Thread.sleep(2);
        assertEquals(1, subscription.closed.get());
    }

    @Test
    public void queuedSpiderItemExpiresAfterNormalLiveTtlDuringUiStall() throws Exception {
        Events events = new Events();
        AtomicLong elapsed = new AtomicLong(100L);
        LinkedBlockingQueue<Subscription> subscriptions = new LinkedBlockingQueue<>();
        SpiderDanmakuSession session = new SpiderDanmakuSession(events, (uri, emit) -> {
            Subscription subscription = new Subscription(uri, emit);
            subscriptions.put(subscription);
            return subscription;
        }, elapsed::get);
        try {
            session.start(Uri.parse("spider://site/room"), 12L);
            Subscription subscription = take(subscriptions);
            subscription.emit(new JSONObject().put("text", "expired"));
            elapsed.set(2101L);
            idleMain(60);
            assertTrue(events.batches.isEmpty());
            subscription.emit(new JSONObject().put("text", "fresh"));
            idleMain(60);
            assertEquals(1, events.batches.size());
            java.lang.reflect.Field expiry = Danmaku.class.getDeclaredField("liveExpiryElapsedRealtimeMs");
            expiry.setAccessible(true);
            assertEquals(4101L, expiry.getLong(events.batches.get(0).get(0)));
        } finally {
            session.close();
            idleMain(1);
        }
    }

    @Test
    public void batchListenerRunsOutsideSessionStateLock() throws Exception {
        CountDownLatch producerFinished = new CountDownLatch(1);
        AtomicReference<Subscription> current = new AtomicReference<>();
        LinkedBlockingQueue<Subscription> subscriptions = new LinkedBlockingQueue<>();
        AtomicInteger batchCount = new AtomicInteger();
        SpiderDanmakuSession.Listener listener = new SpiderDanmakuSession.Listener() {
            @Override public void onState(long owner, SpiderDanmakuSession.State state, String message) { }
            @Override public void onBatch(long owner, List<Danmaku> items) {
                if (batchCount.getAndIncrement() != 0) return;
                Thread producer = new Thread(() -> {
                    try {
                        current.get().emit(new JSONObject().put("text", "during-callback"));
                        producerFinished.countDown();
                    } catch (org.json.JSONException error) { throw new AssertionError(error); }
                });
                producer.start();
                try { assertTrue("producer cannot acquire session lock during listener callback", producerFinished.await(1, TimeUnit.SECONDS)); }
                catch (InterruptedException error) { Thread.currentThread().interrupt(); throw new AssertionError(error); }
            }
        };
        SpiderDanmakuSession session = new SpiderDanmakuSession(listener, (uri, emit) -> {
            Subscription subscription = new Subscription(uri, emit);
            current.set(subscription);
            subscriptions.put(subscription);
            return subscription;
        });
        try {
            session.start(Uri.parse("spider://site/room"), 9L);
            Subscription subscription = take(subscriptions);
            current.set(subscription);
            subscription.emit(new JSONObject().put("text", "first"));
            idleMain(60);
        } finally {
            session.close();
            idleMain(1);
        }
    }

    private static void idleMain(long millis) {
        org.robolectric.shadows.ShadowLooper.idleMainLooper(millis, TimeUnit.MILLISECONDS);
    }

    private static final class Events implements SpiderDanmakuSession.Listener {
        private final List<List<Danmaku>> batches = new ArrayList<>();
        private long batchOwner;
        private SpiderDanmakuSession.State lastState;
        private String lastMessage;

        @Override
        public void onBatch(long ownerToken, List<Danmaku> items) {
            batchOwner = ownerToken;
            batches.add(items);
        }

        @Override
        public void onState(long ownerToken, SpiderDanmakuSession.State state, String message) {
            lastState = state;
            lastMessage = message;
        }
    }

    private static final class Subscription implements AutoCloseable {
        private final Uri uri;
        private final Consumer<JSONObject> emit;
        private final AtomicInteger closed = new AtomicInteger();

        private Subscription(Uri uri, Consumer<JSONObject> emit) {
            this.uri = uri;
            this.emit = emit;
        }

        private void emit(JSONObject item) {
            emit.accept(item);
        }

        @Override
        public void close() {
            closed.incrementAndGet();
        }
    }
}
