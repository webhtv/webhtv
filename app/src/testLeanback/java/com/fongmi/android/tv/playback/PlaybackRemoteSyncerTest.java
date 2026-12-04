package com.fongmi.android.tv.playback;

import androidx.room.Room;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.db.AppDatabase;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.utils.Task;
import com.github.catvod.Init;
import com.github.catvod.utils.Prefers;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.LooperMode;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import mockwebserver3.Dispatcher;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = PlaybackRemoteSyncerTest.TestApp.class, shadows = {
        PlaybackRemoteSyncerTest.TaskQueue.class, PlaybackRemoteSyncerTest.VodFixture.class})
@ConscryptMode(ConscryptMode.Mode.OFF)
@LooperMode(LooperMode.Mode.PAUSED)
public class PlaybackRemoteSyncerTest {
    public static class TestApp extends App {
        @Override public void onCreate() { Init.set(this); }
    }

    @Implements(Task.class)
    public static class TaskQueue {
        static final BlockingQueue<Runnable> tasks = new LinkedBlockingQueue<>();
        @Implementation protected static void execute(Runnable task) { tasks.add(task); }
    }

    @Implements(VodConfig.class)
    public static class VodFixture {
        @Implementation protected static int getCid() { return 987654; }
        @Implementation protected static String getUrl() { return "https://fixture.invalid/vod"; }
        @Implementation protected static String getDesc() { return "fixture"; }
    }

    private AppDatabase database;
    private MockWebServer server;
    private ExecutorService workers;
    private final List<CompletableFuture<?>> jobs = new ArrayList<>();
    private final Map<String, Gate> gates = new ConcurrentHashMap<>();

    private static final class Gate {
        final AtomicInteger requests = new AtomicInteger();
        final AtomicInteger active = new AtomicInteger();
        final AtomicInteger peak = new AtomicInteger();
        final CountDownLatch first = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final CompletableFuture<Void> second = new CompletableFuture<>();
        volatile boolean blockFirst;
        volatile int firstCode = 200;
        volatile String firstBody = body();
    }

    @Before public void setup() throws Exception {
        Init.set(RuntimeEnvironment.getApplication());
        Prefers.getPrefers().edit().clear().commit();
        database = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase.class)
                .allowMainThreadQueries().build();
        // Room opens lazily; load Robolectric native SQLite before timing worker completion.
        database.getOpenHelper().getWritableDatabase();
        ReflectionHelpers.setStaticField(AppDatabase.class, "instance", database);
        PlaybackConfigIdentity.invalidateAll();
        Setting.putIncognito(false);
        ViewingRecordSyncStore.setEnabled(true);
        PlaybackRemoteSyncer.stop();
        TaskQueue.tasks.clear();
        workers = Executors.newFixedThreadPool(4);
        server = new MockWebServer();
        server.setDispatcher(new Dispatcher() {
            @Override public MockResponse dispatch(RecordedRequest request) throws InterruptedException {
                Gate gate = gates.get(request.getUrl().encodedPath());
                if (gate == null) return new MockResponse.Builder().code(404).build();
                int number = gate.requests.incrementAndGet();
                int active = gate.active.incrementAndGet();
                gate.peak.accumulateAndGet(active, Math::max);
                gate.first.countDown();
                if (number == 2) gate.second.complete(null);
                try {
                    if (number == 1 && gate.blockFirst && !gate.release.await(9, TimeUnit.SECONDS))
                        return new MockResponse.Builder().code(504).build();
                    return new MockResponse.Builder().code(number == 1 ? gate.firstCode : 200)
                            .body(number == 1 ? gate.firstBody : body()).build();
                } finally {
                    gate.active.decrementAndGet();
                }
            }
        });
        server.start();
        assertEquals("fixture HTTP must not use an external proxy", List.of(java.net.Proxy.NO_PROXY),
                com.github.catvod.net.OkHttp.client().proxySelector().select(
                        server.url("/").newBuilder().host("127.0.0.1").build().uri()));
    }

    @After public void cleanup() throws Exception {
        PlaybackRemoteSyncer.stop();
        for (Gate gate : gates.values()) gate.release.countDown();
        for (CompletableFuture<?> job : jobs) {
            try { job.get(20, TimeUnit.SECONDS); } catch (Exception ignored) { }
        }
        workers.shutdownNow();
        server.close();
        database.close();
        ReflectionHelpers.setStaticField(AppDatabase.class, "instance", null);
        TaskQueue.tasks.clear();
        Prefers.getPrefers().edit().clear().commit();
    }

    @Test public void startupAndPeriodicCoalesceSameSource() throws Exception {
        Gate a = source("a", true);
        PlaybackRemoteSyncer.start();
        CompletableFuture<Void> first = run(take());
        assertTrue(a.first.await(20, TimeUnit.SECONDS));
        tick(3, TimeUnit.SECONDS);
        CompletableFuture<Void> periodic = run(take());
        CompletableFuture.anyOf(a.second, periodic).get(20, TimeUnit.SECONDS);
        System.out.println("S2_OVERLAP requests=" + a.requests.get() + " peak=" + a.peak.get()
                + " periodicCompleted=" + periodic.isDone());
        assertEquals(1, a.requests.get());
        assertEquals(1, a.peak.get());
        assertEquals(0, PlaybackRemoteSyncStore.find("a").lastSyncAt);
        assertTrue(PlaybackRemoteSyncStore.find("a").cursors.isEmpty());
        a.release.countDown();
        first.get(20, TimeUnit.SECONDS);
        periodic.get(20, TimeUnit.SECONDS);
        assertTrue(PlaybackRemoteSyncStore.find("a").lastSyncAt > 0);
        assertTrue(PlaybackRemoteSyncStore.find("a").cursors.containsValue("fixture-cursor"));
    }

    @Test public void automaticSkipDoesNotBlockAnotherSource() throws Exception {
        Gate a = source("a", true);
        Gate b = source("b", false);
        PlaybackRemoteSyncer.start();
        CompletableFuture<Void> first = run(take());
        assertTrue(a.first.await(20, TimeUnit.SECONDS));
        tick(3, TimeUnit.SECONDS);
        run(take()).get(20, TimeUnit.SECONDS);
        assertEquals(1, a.requests.get());
        assertEquals(1, b.requests.get());
        assertFalse(first.isDone());
        a.release.countDown();
        first.get(20, TimeUnit.SECONDS);
    }

    @Test public void manualSyncKeepsItsOwnRequestAndResult() throws Exception {
        Gate a = source("a", true);
        PlaybackRemoteSyncer.start();
        CompletableFuture<Void> automatic = run(take());
        assertTrue(a.first.await(20, TimeUnit.SECONDS));
        CompletableFuture<PlaybackRemoteSyncResult> manual = CompletableFuture.supplyAsync(
                () -> PlaybackRemoteSyncer.sync("a"), workers);
        jobs.add(manual);
        PlaybackRemoteSyncResult result = manual.get(20, TimeUnit.SECONDS);
        assertTrue(result.success);
        assertEquals(0, result.failed);
        assertEquals("fixture-cursor", result.nextSince);
        assertEquals(2, a.requests.get());
        assertFalse(automatic.isDone());
        assertFalse(PlaybackRemoteSyncer.sync("missing").success);
        a.release.countDown();
        automatic.get(20, TimeUnit.SECONDS);
        PlaybackRemoteSyncer.stop();
        assertTrue(PlaybackRemoteSyncer.sync("a").success);
        assertEquals(3, a.requests.get());
    }

    @Test public void httpAndParseFailuresReleaseAutomaticClaim() throws Exception {
        for (boolean malformed : new boolean[]{false, true}) {
            String id = malformed ? "malformed" : "http";
            Gate gate = source(id, false);
            gate.firstCode = malformed ? 200 : 503;
            gate.firstBody = malformed ? "{" : body();
            PlaybackRemoteSyncer.start();
            run(take()).get(20, TimeUnit.SECONDS);
            RemoteSyncConfig failed = PlaybackRemoteSyncStore.find(id);
            assertFalse(failed.lastError.isEmpty());
            assertEquals(0, failed.lastSuccessAt);
            assertTrue(failed.cursors.isEmpty());
            run(() -> PlaybackRemoteSyncer.syncDue(true)).get(20, TimeUnit.SECONDS);
            assertEquals(2, gate.requests.get());
            assertTrue(PlaybackRemoteSyncStore.find(id).lastError.isEmpty());
            assertTrue(PlaybackRemoteSyncStore.find(id).cursors.containsValue("fixture-cursor"));
            PlaybackRemoteSyncer.stop();
            PlaybackRemoteSyncStore.remove(id);
        }
    }

    @Test public void stopAndRestartRetainInFlightClaimUntilActualCompletion() throws Exception {
        Gate a = source("a", true);
        Gate b = source("b", false);
        PlaybackRemoteSyncer.start();
        CompletableFuture<Void> old = run(take());
        assertTrue(a.first.await(20, TimeUnit.SECONDS));
        PlaybackRemoteSyncer.stop();
        PlaybackRemoteSyncer.start();
        run(take()).get(20, TimeUnit.SECONDS);
        assertEquals(1, a.requests.get());
        assertEquals(1, b.requests.get());
        assertFalse(old.isDone());
        a.release.countDown();
        old.get(20, TimeUnit.SECONDS);
        assertEquals(1, b.requests.get());
        run(() -> PlaybackRemoteSyncer.syncDue(true)).get(20, TimeUnit.SECONDS);
        assertEquals(2, a.requests.get());
        assertEquals(1, a.peak.get());
        System.out.println("S2_RESTART peak=" + a.peak.get() + " afterReleaseRequests=" + a.requests.get());
    }

    @Test public void staleStartupAndPeriodicWorkersCannotEnterRestartedGeneration() throws Exception {
        Gate a = source("a", false);
        PlaybackRemoteSyncer.start();
        Runnable staleStartup = take();
        tick(3, TimeUnit.SECONDS);
        Runnable stalePeriodic = take();
        PlaybackRemoteSyncer.stop();
        PlaybackRemoteSyncer.start();
        run(staleStartup).get(20, TimeUnit.SECONDS);
        run(stalePeriodic).get(20, TimeUnit.SECONDS);
        assertEquals(0, a.requests.get());
        run(take()).get(20, TimeUnit.SECONDS);
        assertEquals(1, a.requests.get());
    }

    @Test public void stopCancelsPeriodicAndRestartKeepsOriginalIntervals() throws Exception {
        Gate a = source("a", false);
        PlaybackRemoteSyncer.start();
        PlaybackRemoteSyncer.start();
        assertEquals(1, TaskQueue.tasks.size());
        Runnable old = take();
        PlaybackRemoteSyncer.stop();
        tick(3, TimeUnit.SECONDS);
        assertTrue(TaskQueue.tasks.isEmpty());
        run(old).get(20, TimeUnit.SECONDS);
        PlaybackRemoteSyncer.syncDue(true);
        assertEquals(0, a.requests.get());
        PlaybackRemoteSyncer.start();
        awaitWorker(run(take()), "restart-first-request");
        tick(2, TimeUnit.SECONDS);
        assertTrue(TaskQueue.tasks.isEmpty());
        tick(1, TimeUnit.SECONDS);
        run(take()).get(20, TimeUnit.SECONDS);
        tick(299, TimeUnit.SECONDS);
        assertTrue(TaskQueue.tasks.isEmpty());
        tick(1, TimeUnit.SECONDS);
        run(take()).get(20, TimeUnit.SECONDS);
    }

    @Test public void automaticGatesPreserveEnabledIncognitoAndDueRules() throws Exception {
        Gate a = source("a", false);
        ViewingRecordSyncStore.setEnabled(false);
        PlaybackRemoteSyncer.start();
        run(take()).get(20, TimeUnit.SECONDS);
        assertEquals(0, a.requests.get());
        ViewingRecordSyncStore.setEnabled(true);
        Setting.putIncognito(true);
        PlaybackRemoteSyncer.syncDue(true);
        assertEquals(0, a.requests.get());
        Setting.putIncognito(false);
        RemoteSyncConfig config = PlaybackRemoteSyncStore.find("a");
        config.enabled = false;
        PlaybackRemoteSyncStore.upsert(config);
        PlaybackRemoteSyncer.syncDue(true);
        config.enabled = true;
        config.syncOnStartup = false;
        config.intervalMinutes = 0;
        PlaybackRemoteSyncStore.upsert(config);
        PlaybackRemoteSyncer.syncDue(true);
        config.intervalMinutes = 1;
        config.lastSyncAt = System.currentTimeMillis();
        PlaybackRemoteSyncStore.upsert(config);
        PlaybackRemoteSyncer.syncDue(false);
        assertEquals(0, a.requests.get());
        config.syncOnStartup = true;
        PlaybackRemoteSyncStore.upsert(config);
        run(() -> PlaybackRemoteSyncer.syncDue(true)).get(20, TimeUnit.SECONDS);
        assertEquals(1, a.requests.get());
    }

    @Implements(PlaybackRemoteSyncStore.class)
    public static class FailingResultStore {
        static boolean failNext;
        @Implementation protected static void markResult(String id, PlaybackRemoteSyncResult result) {
            if (failNext) {
                failNext = false;
                throw new IllegalStateException("markResult fixture");
            }
            Shadow.directlyOn(PlaybackRemoteSyncStore.class, "markResult",
                    ClassParameter.from(String.class, id),
                    ClassParameter.from(PlaybackRemoteSyncResult.class, result));
        }
    }

    @Test @Config(shadows = FailingResultStore.class)
    public void escapedMarkResultFailureReleasesAutomaticClaim() throws Exception {
        Gate a = source("a", false);
        FailingResultStore.failNext = true;
        PlaybackRemoteSyncer.start();
        try {
            run(take()).get(20, TimeUnit.SECONDS);
            fail("markResult exception must escape the real automatic worker");
        } catch (ExecutionException failure) {
            assertTrue(failure.getCause() instanceof IllegalStateException);
            assertEquals("markResult fixture", failure.getCause().getMessage());
        }
        assertEquals(1, a.requests.get());
        assertEquals(0, PlaybackRemoteSyncStore.find("a").lastSyncAt);
        assertTrue(PlaybackRemoteSyncStore.find("a").cursors.isEmpty());
        run(() -> PlaybackRemoteSyncer.syncDue(true)).get(20, TimeUnit.SECONDS);
        assertEquals(2, a.requests.get());
        assertTrue(PlaybackRemoteSyncStore.find("a").lastSyncAt > 0);
        assertTrue(PlaybackRemoteSyncStore.find("a").cursors.containsValue("fixture-cursor"));
        System.out.println("S2_ESCAPED_FAILURE retryRequests=" + a.requests.get() + " storedCursor=true");
    }

    private void awaitWorker(CompletableFuture<?> job, String phase) throws Exception {
        try {
            job.get(20, TimeUnit.SECONDS);
        } catch (TimeoutException timeout) {
            System.err.println("S2_TIMEOUT phase=" + phase + " serverRequests=" + server.getRequestCount());
            for (Map.Entry<Thread, StackTraceElement[]> entry : Thread.getAllStackTraces().entrySet()) {
                String name = entry.getKey().getName();
                if (!name.contains("pool-") && !name.contains("OkHttp") && !name.contains("MockWebServer")
                        && !name.contains("main") && !name.contains("SDK")) continue;
                System.err.println("THREAD " + name + " " + entry.getKey().getState());
                for (StackTraceElement frame : entry.getValue()) System.err.println("  at " + frame);
            }
            throw timeout;
        }
    }

    private Gate source(String id, boolean blocked) {
        Gate gate = new Gate();
        gate.blockFirst = blocked;
        gates.put("/" + id, gate);
        RemoteSyncConfig config = new RemoteSyncConfig();
        config.id = id;
        config.url = server.url("/" + id).newBuilder().host("127.0.0.1").build().toString();
        config.intervalMinutes = 1;
        config.lastSyncAt = 0;
        PlaybackRemoteSyncStore.upsert(config);
        return gate;
    }

    private Runnable take() throws Exception {
        Runnable task = TaskQueue.tasks.poll(4, TimeUnit.SECONDS);
        assertNotNull("production entry must submit a worker", task);
        return task;
    }

    private CompletableFuture<Void> run(Runnable task) {
        CompletableFuture<Void> job = CompletableFuture.runAsync(task, workers);
        jobs.add(job);
        return job;
    }

    private static void tick(long value, TimeUnit unit) {
        ShadowLooper.getShadowMainLooper().idleFor(value, unit);
    }

    private static String body() {
        return "{\"items\":[],\"deleted\":[],\"nextSince\":\"fixture-cursor\"}";
    }
}
