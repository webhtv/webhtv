package com.fongmi.android.tv.webdav;

import android.app.Application;
import java.util.Collections;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = Application.class)
public class WebDavPcSyncManagerTest {
    private WebDavRunResult androidResult() {
        return new WebDavRunResult(true, 7, 2, 1, Collections.emptyList(), Collections.emptyList(), "ok").withTransfers(3, 2);
    }

    @Test public void existingAndroidResultsHaveNoPcOutcomeUnlessRequested() {
        WebDavRunResult result = androidResult();
        assertNull(result.pc);
        assertTrue(result.androidSyncRan);
        assertEquals(7, result.uploaded);
        assertEquals(3, result.uploadedFiles);
    }

    @Test public void pausedRunCopiesRetainConfirmedOtherModuleCountsAndDiagnostics() {
        WebDavPcRunResult pc = WebDavPcRunResult.complete(2, 3, 4, 5, 1).withHistoryPaused(true);
        WebDavRunResult result = androidResult().withHistoryPaused(true).withPc(pc).withTransfers(6, 7);
        assertTrue(result.historyPaused);
        assertTrue(result.pc.historyPaused);
        assertTrue(result.success);
        assertTrue(result.pc.success);
        assertEquals(7, result.uploaded);
        assertEquals(6, result.uploadedFiles);
        assertEquals(5, result.pc.skipped);
        assertEquals(1, result.pc.conflicts);
        WebDavRunResult failed = WebDavRunResult.failed("network", null).withHistoryPaused(true).withPc(pc);
        assertTrue(failed.historyPaused);
        assertFalse(failed.success);
        assertFalse(failed.countsConfirmed);
        assertEquals("network", failed.message);
    }

    @Test @Config(application=WebDavDataRoomTest.TestApplication.class)
    public void disabledGlobalHistoryMarksPcHistoryOnlyRunPausedWithoutTouchingTransport() {
        org.robolectric.RuntimeEnvironment.getApplication();
        var prefs = com.github.catvod.utils.Prefers.getPrefers();
        boolean enabled = com.fongmi.android.tv.playback.ViewingRecordSyncStore.isEnabled();
        try {
            prefs.edit().putBoolean("viewing_record_sync_enabled", false).commit();
            WebDavSettings.Options options = new WebDavSettings.Options("not a network endpoint", "", "", "",
                    true, false, false, Collections.emptySet(), true, true, false, false);
            WebDavRunResult result = WebDavSyncManager.get().runPcIfSelected(androidResult(), options, -1, -1);
            assertEquals("pc_privacy", result.pc.diagnostic);
            assertTrue("A blocked history-only request must not look like an unqualified PC failure", result.pc.historyPaused);
            assertFalse(result.pc.success);
            assertTrue(result.success);
            assertEquals(7, result.uploaded);
        } finally { prefs.edit().putBoolean("viewing_record_sync_enabled", enabled).commit(); }
    }

    @Test public void pendingPcSourceNeverEmitsANegativeV3TimestampOrActivatesOnAnOlderAndroid() throws Exception {
        var store = new WebDavDataAdapterTest.Store();
        WebDavDataAdapterTest.config(store, 11, "https://portable.example/list.json", 0);
        var source = store.tables.get("Config").get(0);
        source.addProperty("time", com.fongmi.android.tv.db.dao.ConfigDao.PC_CANDIDATE_TIME);
        var v3 = new WebDavDataAdapter(store);
        var selected = Collections.singleton(WebDavModule.CONFIG);
        var dormant = v3.capture(selected);
        assertTrue(dormant.completeModules.contains(WebDavModule.CONFIG));
        assertTrue("An unselected PC source must stay local, not become another Android's startup source",dormant.items.isEmpty());
        source.addProperty("time", 1700000000000L);
        var active = v3.capture(selected);
        assertEquals(1,active.items.size());
        assertEquals(1700000000000L,active.items.values().iterator().next().modifiedAt);
    }

    @Test public void pcFailureCannotEraseConfirmedAndroidOutcome() {
        WebDavPcRunResult failure = WebDavPcRunResult.failed("pc_read");
        WebDavRunResult result = androidResult().withPc(failure);
        assertSame(failure, result.pc);
        assertFalse(result.pc.success);
        assertTrue(result.success);
        assertEquals(7, result.uploaded);
        assertEquals(2, result.downloadedFiles);
        assertTrue(result.transferCountsConfirmed);
    }

    @Test public void pcOnlyFailureDoesNotClaimAndroidSyncOrCounts() {
        WebDavRunResult result = WebDavRunResult.androidNotSelected().withPc(WebDavPcRunResult.failed("pc_privacy"));
        assertFalse(result.success);
        assertFalse(result.androidSyncRan);
        assertFalse(result.countsConfirmed);
        assertFalse(result.transferCountsConfirmed);
        assertEquals("pc_privacy", result.pc.diagnostic);
    }

    @org.robolectric.annotation.Implements(value=WebDavCredentialStore.class, isInAndroidSdk=false)
    public static class LocalCredentials {
        private static byte[] data;
        @org.robolectric.annotation.Implementation protected byte[] read() { return data == null ? null : data.clone(); }
        @org.robolectric.annotation.Implementation protected void write(byte[] payload) { data = payload.clone(); }
    }

    @Test @Config(application=WebDavDataRoomTest.TestApplication.class, shadows=LocalCredentials.class)
    public void globalHistorySettingOnlyPausesRequestedPcHistoryWhileOtherCategoriesComplete() throws Exception {
        org.robolectric.RuntimeEnvironment.getApplication();
        WebDavSyncManager manager = WebDavSyncManager.get();
        var looper = org.robolectric.shadows.ShadowLooper.shadowMainLooper();
        var prefs = com.github.catvod.utils.Prefers.getPrefers();
        boolean original = com.fongmi.android.tv.playback.ViewingRecordSyncStore.isEnabled();
        var executor = WebDavSyncManager.class.getDeclaredField("executor"); executor.setAccessible(true);
        String wire = new String(WebDavPcSyncCodec.encode(WebDavPcSyncDocument.empty()), java.nio.charset.StandardCharsets.UTF_8);
        try (var server = new okhttp3.mockwebserver.MockWebServer()) {
            for (boolean[] state : new boolean[][]{{false, true, true}, {true, true, false}, {false, false, false}}) {
                prefs.edit().putBoolean("viewing_record_sync_enabled", state[0]).commit();
                WebDavSettings.save(new WebDavSettings.Options(server.url("/paused/").toString(), "", "", "",
                        true, false, false, Collections.emptySet(), true, state[1], true, true));
                for (int i = 0; i < 2; i++) server.enqueue(new okhttp3.mockwebserver.MockResponse()
                        .setHeader("ETag", "\"same-pc-file\"").setBody(wire));
                manager.onForeground(); looper.idle();
                var terminal = new java.util.concurrent.atomic.AtomicReference<WebDavRunResult>();
                manager.sync(terminal::set); looper.idle();
                ((java.util.concurrent.ExecutorService)executor.get(manager)).submit(() -> {}).get(25, java.util.concurrent.TimeUnit.SECONDS);
                looper.idle();
                assertNotNull(terminal.get());
                assertTrue(terminal.get().pc.diagnostic, terminal.get().pc.success);
                assertEquals(state[2], terminal.get().pc.historyPaused);
                assertFalse(terminal.get().androidSyncRan);
                assertFalse(terminal.get().historyPaused);
                assertEquals("GET", server.takeRequest().getMethod());
                assertEquals("GET", server.takeRequest().getMethod());
                manager.onBackground();
            }
            assertEquals(6, server.getRequestCount());
        } finally {
            manager.onBackground();
            prefs.edit().putBoolean("viewing_record_sync_enabled", original).commit();
            LocalCredentials.data = null;
        }
    }

    @org.robolectric.annotation.Implements(value=WebDavEngine.class, isInAndroidSdk=false)
    public static class CompletedAndroidModules {
        @org.robolectric.annotation.Implementation protected WebDavRunResult run(java.util.Set<WebDavModule> selected, java.util.Map<String, WebDavConflict.Choice> choices) {
            return new WebDavRunResult(true, 7, 2, 1, Collections.emptyList(), Collections.emptyList(), "").withTransfers(3, 2);
        }
    }

    @Test @Config(application=WebDavDataRoomTest.TestApplication.class, shadows={LocalCredentials.class, CompletedAndroidModules.class})
    public void pausedAndroidHistoryDoesNotAdvanceCompleteTimestampAfterOtherModulesSucceed() throws Exception {
        org.robolectric.RuntimeEnvironment.getApplication();
        WebDavSyncManager manager = WebDavSyncManager.get();
        var looper = org.robolectric.shadows.ShadowLooper.shadowMainLooper();
        var prefs = com.github.catvod.utils.Prefers.getPrefers();
        boolean original = com.fongmi.android.tv.playback.ViewingRecordSyncStore.isEnabled();
        var success = WebDavSettings.class.getDeclaredField("success"); success.setAccessible(true);
        var executor = WebDavSyncManager.class.getDeclaredField("executor"); executor.setAccessible(true);
        try {
            prefs.edit().putBoolean("viewing_record_sync_enabled", false).commit();
            WebDavSettings.save(new WebDavSettings.Options("https://example.invalid/paused/", "", "", "", true, false, false,
                    java.util.EnumSet.of(WebDavModule.HISTORY, WebDavModule.KEEP)));
            success.setLong(null, 1700000000000L);
            manager.onForeground(); looper.idle();
            var terminal = new java.util.concurrent.atomic.AtomicReference<WebDavRunResult>();
            manager.sync(terminal::set); looper.idle();
            ((java.util.concurrent.ExecutorService)executor.get(manager)).submit(() -> {}).get(25, java.util.concurrent.TimeUnit.SECONDS);
            looper.idle();
            assertNotNull(terminal.get());
            assertTrue(terminal.get().message, terminal.get().success);
            assertTrue(terminal.get().historyPaused);
            assertEquals(7, terminal.get().uploaded);
            assertEquals(3, terminal.get().uploadedFiles);
            assertEquals(1700000000000L, WebDavSettings.lastSuccess());
        } finally {
            manager.onBackground();
            prefs.edit().putBoolean("viewing_record_sync_enabled", original).commit();
            LocalCredentials.data = null;
        }
    }

    @Test @Config(application=WebDavDataRoomTest.TestApplication.class, shadows=LocalCredentials.class)
    public void pcOnlyDoesNotTouchAndroidVaultAndAndroidFailureStillRunsPc() throws Exception {
        org.robolectric.RuntimeEnvironment.getApplication();
        WebDavSyncManager manager = WebDavSyncManager.get();
        var looper = org.robolectric.shadows.ShadowLooper.shadowMainLooper();
        var seen = new java.util.concurrent.CopyOnWriteArrayList<String>();
        String pcPath = "/shared/webhtv-pc-sync-v1.json";
        String wire = new String(WebDavPcSyncCodec.encode(WebDavPcSyncDocument.empty()), java.nio.charset.StandardCharsets.UTF_8);
        try (okhttp3.mockwebserver.MockWebServer server = new okhttp3.mockwebserver.MockWebServer()) {
            server.setDispatcher(new okhttp3.mockwebserver.Dispatcher() {
                @Override public okhttp3.mockwebserver.MockResponse dispatch(okhttp3.mockwebserver.RecordedRequest req) {
                    seen.add(req.getPath());
                    return pcPath.equals(req.getPath()) && "GET".equals(req.getMethod())
                            ? new okhttp3.mockwebserver.MockResponse().setResponseCode(200).setHeader("ETag", "\"pc-one\"").setBody(wire)
                            : new okhttp3.mockwebserver.MockResponse().setResponseCode(403);
                }
            });
            for (boolean both : new boolean[]{false, true}) {
                seen.clear();
                WebDavSettings.save(new WebDavSettings.Options(server.url("/shared/").toString(), "", "", "", true, false,
                        false, both ? Collections.singleton(WebDavModule.KEEP) : Collections.emptySet(), true, false, false, true));
                manager.onForeground(); looper.idle();
                var result = new java.util.concurrent.atomic.AtomicReference<WebDavRunResult>();
                manager.sync(result::set); looper.idle();
                var field = WebDavSyncManager.class.getDeclaredField("executor"); field.setAccessible(true);
                ((java.util.concurrent.ExecutorService)field.get(manager)).submit(() -> {}).get(25, java.util.concurrent.TimeUnit.SECONDS);
                looper.idle();
                assertNotNull(result.get()); assertNotNull(result.get().pc); assertTrue(result.get().pc.diagnostic, result.get().pc.success);
                assertEquals(both, result.get().androidSyncRan); assertEquals(!both, result.get().success);
                assertEquals(2, java.util.Collections.frequency(seen, pcPath));
                if (both) assertTrue(seen.contains("/shared/dottyback-plain-v3")); else assertEquals(2, seen.size());
                manager.onBackground();
            }
        } finally { manager.onBackground(); LocalCredentials.data = null; }
    }

    @Test @Config(application=WebDavDataRoomTest.TestApplication.class, shadows=LocalCredentials.class)
    public void automaticPcStillRunsWithoutResolvingAnAndroidConflict() throws Exception {
        org.robolectric.RuntimeEnvironment.getApplication();
        WebDavSyncManager manager = WebDavSyncManager.get();
        var looper = org.robolectric.shadows.ShadowLooper.shadowMainLooper();
        var conflict = WebDavSyncManager.class.getDeclaredField("pendingConflicts");
        var executor = WebDavSyncManager.class.getDeclaredField("executor");
        conflict.setAccessible(true); executor.setAccessible(true);
        try (var server = new okhttp3.mockwebserver.MockWebServer()) {
            var body = new String(WebDavPcSyncCodec.encode(WebDavPcSyncDocument.empty()), java.nio.charset.StandardCharsets.UTF_8);
            for (int i=0;i<2;i++) server.enqueue(new okhttp3.mockwebserver.MockResponse().setHeader("ETag", "\"x\"").setBody(body));
            WebDavSettings.save(new WebDavSettings.Options(server.url("/x/").toString(),"","","",true,true,false,
                    Collections.singleton(WebDavModule.CONFIG),true,false,false,true));
            manager.onForeground(); looper.idle(); conflict.setBoolean(manager,true);
            var start = WebDavSyncManager.class.getDeclaredMethod("start",java.util.Map.class,WebDavSyncManager.Callback.class,boolean.class);
            start.setAccessible(true); start.invoke(manager,Collections.emptyMap(),null,true);
            ((java.util.concurrent.ExecutorService)executor.get(manager)).submit(() -> {}).get(25,java.util.concurrent.TimeUnit.SECONDS);
            looper.idle(); assertEquals("An unresolved Android issue must not disable PC sync",2,server.getRequestCount());
            assertTrue("PC-only run must not clear Android conflict state",conflict.getBoolean(manager));
        } finally { manager.onBackground(); LocalCredentials.data=null; }
    }

    @Test @Config(application=WebDavDataRoomTest.TestApplication.class)
    public void historySettingChangeActivelyCancelsOnlyTransportCarryingHistory() throws Exception {
        org.robolectric.RuntimeEnvironment.getApplication();
        var constructor = WebDavSyncManager.class.getDeclaredConstructor(); constructor.setAccessible(true);
        var manager = constructor.newInstance();
        var field = WebDavSyncManager.class.getDeclaredField("pcTransport"); field.setAccessible(true);
        var usesHistory = WebDavSyncManager.class.getDeclaredField("pcTransfersHistory"); usesHistory.setAccessible(true);
        var listener = WebDavSyncManager.class.getDeclaredField("preferences"); listener.setAccessible(true);
        var changed = (android.content.SharedPreferences.OnSharedPreferenceChangeListener)listener.get(manager);
        for (boolean history : new boolean[]{false, true}) {
            WebDavPcTransport transport = new WebDavPcTransport("https://example.invalid/", "", "");
            field.set(manager, transport); usesHistory.setBoolean(manager, history);
            changed.onSharedPreferenceChanged(com.github.catvod.utils.Prefers.getPrefers(), "viewing_record_sync_enabled");
            if (history) assertThrows(java.io.InterruptedIOException.class, transport::checkAllowed);
            else transport.checkAllowed();
        }
        manager.cancel();
    }

    @Test public void encryptionDisabledParentAndEmptySelectionNeverStartPc() {
        WebDavRunResult android = androidResult();
        for (boolean[] flags : new boolean[][] {{true,true,true}, {false,false,true}, {false,true,false}}) {
            WebDavSettings.Options options = new WebDavSettings.Options("not a network endpoint", "", "", "",
                    true, false, flags[0], Collections.singleton(WebDavModule.CONFIG), flags[1], flags[2], false, false);
            assertSame(android, WebDavSyncManager.get().runPcIfSelected(android, options, -1, -1));
        }
    }

    public static final class RefreshCollector {
        final java.util.List<com.fongmi.android.tv.event.RefreshEvent.Type> events = new java.util.concurrent.CopyOnWriteArrayList<>();
        @org.greenrobot.eventbus.Subscribe public void onRefresh(com.fongmi.android.tv.event.RefreshEvent event) {
            events.add(event.getType());
        }
    }

    @Test @Config(application=WebDavDataRoomTest.TestApplication.class, shadows=LocalCredentials.class)
    public void pcSyncPostsRefreshEventsWhenRemoteDataChanges() throws Exception {
        org.robolectric.RuntimeEnvironment.getApplication();
        RefreshCollector subscriber = new RefreshCollector();
        org.greenrobot.eventbus.EventBus.getDefault().register(subscriber);
        WebDavSyncManager manager = WebDavSyncManager.get();
        var looper = org.robolectric.shadows.ShadowLooper.shadowMainLooper();
        try {
            WebDavSettings.save(new WebDavSettings.Options("https://example.invalid/shared/", "", "", "", true, false,
                    false, Collections.emptySet(), true, true, false, false));
            manager.onForeground(); looper.idle();
            var tokenField = WebDavSyncManager.class.getDeclaredField("generation"); tokenField.setAccessible(true);
            long token = tokenField.getLong(manager);
            var finish = WebDavSyncManager.class.getDeclaredMethod("finish", long.class, WebDavSyncManager.Callback.class, WebDavRunResult.class, boolean.class);
            finish.setAccessible(true);
            WebDavRunResult result = WebDavRunResult.androidNotSelected().withPc(WebDavPcRunResult.complete(0, 1, 0, 0, 0));
            finish.invoke(manager, token, null, result, false);
            assertTrue(subscriber.events.contains(com.fongmi.android.tv.event.RefreshEvent.Type.HISTORY));
            assertTrue(subscriber.events.contains(com.fongmi.android.tv.event.RefreshEvent.Type.KEEP));
        } finally {
            org.greenrobot.eventbus.EventBus.getDefault().unregister(subscriber);
            manager.onBackground();
            LocalCredentials.data = null;
        }
    }
}
