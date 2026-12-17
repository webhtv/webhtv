package com.fongmi.android.tv.webdav;

import com.fongmi.android.tv.bean.Backup;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.*;
import okio.Buffer;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static com.fongmi.android.tv.webdav.WebDavModule.*;
import static org.junit.Assert.*;


public class WebDavEngineTest {
    @Test public void newerForeignHistoryAppliesAndThenStaysIdleWithNativeSibling() throws Exception {
        try (Cloud cloud = new Cloud()) {
            WebDavDataAdapterTest.Store remote = new WebDavDataAdapterTest.Store(), local = new WebDavDataAdapterTest.Store();
            WebDavDataAdapterTest.config(remote, 7, "https://catalog.example/source", 0);
            WebDavDataAdapterTest.config(local, 3, "https://catalog.example/source", 0);
            remote.tables.get("Config").get(0).addProperty("syncIdentity", "remote-source");
            local.tables.get("Config").get(0).addProperty("syncIdentity", "local-source");
            WebDavDataAdapterTest.history(remote, 7); WebDavDataAdapterTest.history(local, 3);
            remote.tables.get("History").get(0).addProperty("createTime", 1000);
            remote.tables.get("History").get(0).addProperty("position", 12000);
            File remoteDir = temp.newFolder(), localDir = temp.newFolder();
            WebDavEngine target = new WebDavEngine(localDir, new WebDavDataAdapter(local,localDir), cloud.transport(), "test".toCharArray(), "receiver");
            assertSynced(target.run(HISTORY_ONLY,NONE));
            assertSynced(new WebDavEngine(remoteDir,new WebDavDataAdapter(remote,remoteDir),cloud.transport(),"test".toCharArray(),"sender").run(HISTORY_ONLY,NONE));
            WebDavRunResult first=target.run(HISTORY_ONLY,NONE);
            assertTrue(first.warnings.toString(),first.success);
            assertEquals(12000,WebDavDataCodec.number(local.tables.get("History").get(0),"position"));
            WebDavRunResult settled=target.run(HISTORY_ONLY,NONE);
            assertSynced(settled);
            cloud.resetCounts();
            WebDavRunResult idle=target.run(HISTORY_ONLY,NONE);
            assertSynced(idle); assertEquals(0,idle.uploaded); assertEquals(0,idle.downloaded); assertEquals(0,cloud.puts);
        }
    }

    @Test public void referencedConfigSurvivesCloudTombstoneAndSettlesOnce() throws Exception {
        try (Cloud cloud = new Cloud()) {
            WebDavDataAdapterTest.Store senderStore = new WebDavDataAdapterTest.Store(), receiverStore = new WebDavDataAdapterTest.Store();
            WebDavDataAdapterTest.config(senderStore, 7, "https://catalog.example/source", 0);
            WebDavDataAdapterTest.config(receiverStore, 3, "https://catalog.example/source", 0);
            WebDavDataAdapterTest.history(receiverStore, 3);
            Set<WebDavModule> selected = Collections.singleton(CONFIG);
            File a = temp.newFolder(), b = temp.newFolder();
            WebDavEngine sender = new WebDavEngine(a, new WebDavDataAdapter(senderStore,a), cloud.transport(), "test".toCharArray(), "sender");
            WebDavEngine receiver = new WebDavEngine(b, new WebDavDataAdapter(receiverStore,b), cloud.transport(), "test".toCharArray(), "receiver");
            assertSynced(sender.run(selected, NONE)); assertSynced(receiver.run(selected, NONE));
            senderStore.tables.get("Config").clear();
            assertSynced(sender.run(selected, NONE));
            WebDavRunResult kept = receiver.run(selected, NONE);
            assertTrue(kept.warnings.toString() + " / " + kept.message, kept.success);
            assertEquals(1, receiverStore.tables.get("Config").size());
            assertEquals(1, receiverStore.tables.get("History").size());
            cloud.resetCounts();
            WebDavRunResult repeat = receiver.run(selected, NONE);
            assertSynced(repeat); assertEquals(0, repeat.uploaded); assertEquals(0, repeat.deleted); assertEquals(0, cloud.puts);
        }
    }

    @Test public void sourceAliasesConvergeAcrossRunsAndRestartWithoutChangingLocalIdentity() throws Exception {
        try (Cloud cloud = new Cloud()) {
            WebDavDataAdapterTest.Store remote = new WebDavDataAdapterTest.Store(), local = new WebDavDataAdapterTest.Store();
            WebDavDataAdapterTest.config(remote, 7, "https://catalog.example/source", 0);
            WebDavDataAdapterTest.config(local, 3, "https://catalog.example/source", 0);
            remote.tables.get("Config").get(0).addProperty("syncIdentity", "remote-source");
            local.tables.get("Config").get(0).addProperty("syncIdentity", "local-source");
            WebDavDataAdapterTest.history(remote, 7); WebDavDataAdapterTest.history(local, 3);
            local.tables.get("History").get(0).addProperty("createTime", 1000);
            local.tables.get("History").get(0).addProperty("position", 12000);
            File remoteDir = temp.newFolder(), localDir = temp.newFolder();
            WebDavEngine sender = new WebDavEngine(remoteDir, new WebDavDataAdapter(remote, remoteDir), cloud.transport(), "test".toCharArray(), "sender");
            assertSynced(sender.run(HISTORY_ONLY, NONE));
            WebDavDataAdapter receiver = new WebDavDataAdapter(local, localDir);
            WebDavEngine target = new WebDavEngine(localDir, receiver, cloud.transport(), "test".toCharArray(), "receiver");
            assertSynced(target.run(HISTORY_ONLY, NONE));
            assertEquals("local-source", WebDavDataCodec.text(local.tables.get("Config").get(0), "syncIdentity"));
            assertEquals(1, local.tables.get("History").size());
            assertEquals(12000, WebDavDataCodec.number(local.tables.get("History").get(0), "position"));
            cloud.resetCounts();
            WebDavRunResult again = new WebDavEngine(localDir, new WebDavDataAdapter(local, localDir), cloud.transport(), "test".toCharArray(), "receiver").run(HISTORY_ONLY, NONE);
            assertSynced(again); assertEquals(0, again.uploaded); assertEquals(0, again.downloaded); assertEquals(0, cloud.puts);
        }
    }
    @Test public void freshRestoreConvergesConfigsAndIdenticalForeignSiblingsInSingleRun() throws Exception {
        try (Cloud cloud = new Cloud()) {
            WebDavDataAdapterTest.Store nativeRemote = new WebDavDataAdapterTest.Store(), foreignRemote = new WebDavDataAdapterTest.Store(), local = new WebDavDataAdapterTest.Store();
            WebDavDataAdapterTest.config(nativeRemote, 1, "https://catalog.example/source", 0);
            WebDavDataAdapterTest.config(foreignRemote, 7, "https://catalog.example/source", 0);
            nativeRemote.tables.get("Config").get(0).addProperty("syncIdentity", "native-source");
            foreignRemote.tables.get("Config").get(0).addProperty("syncIdentity", "foreign-source");
            WebDavDataAdapterTest.history(nativeRemote, 1);
            WebDavDataAdapterTest.history(foreignRemote, 7);
            WebDavDataAdapterTest.history(foreignRemote, 7);
            foreignRemote.tables.get("History").get(1).addProperty("key", "site@@@sole-foreign@@@7");
            nativeRemote.tables.get("Keep").add(WebDavDataAdapterTest.row("{'key':'site@@@vod@@@1','siteName':'site','vodName':'v','vodPic':'pic','createTime':2,'type':0,'cid':1}"));
            foreignRemote.tables.get("Keep").add(WebDavDataAdapterTest.row("{'key':'site@@@vod@@@7','siteName':'site','vodName':'v','vodPic':'pic','createTime':2,'type':0,'cid':7}"));
            nativeRemote.tables.get("Track").add(WebDavDataAdapterTest.row("{'id':5,'type':2,'key':'site@@@vod@@@1','name':'English','format':'vtt','selected':1}"));
            foreignRemote.tables.get("Track").add(WebDavDataAdapterTest.row("{'id':9,'type':2,'key':'site@@@vod@@@7','name':'English','format':'vtt','selected':1}"));
            Set<WebDavModule> all = EnumSet.of(CONFIG, HISTORY, KEEP, TRACKS);
            Set<WebDavModule> dependent = EnumSet.of(HISTORY, KEEP, TRACKS);
            File dirA = temp.newFolder(), dirB = temp.newFolder(), localDir = temp.newFolder();
            assertSynced(new WebDavEngine(dirA, new WebDavDataAdapter(nativeRemote, dirA), cloud.transport(), "test".toCharArray(), "native").run(all, NONE));
            assertSynced(new WebDavEngine(dirB, new WebDavDataAdapter(foreignRemote, dirB), cloud.transport(), "test".toCharArray(), "foreign").run(dependent, NONE));
            WebDavEngine fresh = new WebDavEngine(localDir, new WebDavDataAdapter(local, localDir), cloud.transport(), "test".toCharArray(), "fresh");
            WebDavRunResult first = fresh.run(all, NONE);
            assertTrue(first.warnings.toString() + " / " + first.message, first.success);
            assertTrue(first.warnings.toString(), first.warnings.isEmpty());
            assertEquals(1, local.tables.get("Config").size());
            assertEquals("native-source", WebDavDataCodec.text(local.tables.get("Config").get(0), "syncIdentity"));
            assertEquals(2, local.tables.get("History").size());
            assertEquals(1, local.tables.get("Keep").size());
            assertEquals(1, local.tables.get("Track").size());
            assertSynced(new WebDavEngine(localDir, new WebDavDataAdapter(local, localDir), cloud.transport(), "test".toCharArray(), "fresh").run(all, NONE));
            cloud.resetCounts();
            WebDavRunResult again = new WebDavEngine(localDir, new WebDavDataAdapter(local, localDir), cloud.transport(), "test".toCharArray(), "fresh").run(all, NONE);
            assertSynced(again); assertEquals(0, again.uploaded); assertEquals(0, again.downloaded); assertEquals(0, cloud.puts);
        }
    }
    @Test public void freshRestoreConvergesDivergentForeignSiblingsKeepingNewerProgressInSingleRun() throws Exception {
        try (Cloud cloud = new Cloud()) {
            WebDavDataAdapterTest.Store nativeRemote = new WebDavDataAdapterTest.Store(), foreignRemote = new WebDavDataAdapterTest.Store(), local = new WebDavDataAdapterTest.Store();
            WebDavDataAdapterTest.config(nativeRemote, 1, "https://catalog.example/source", 0);
            WebDavDataAdapterTest.config(foreignRemote, 7, "https://catalog.example/source", 0);
            nativeRemote.tables.get("Config").get(0).addProperty("syncIdentity", "native-source");
            foreignRemote.tables.get("Config").get(0).addProperty("syncIdentity", "foreign-source");
            WebDavDataAdapterTest.history(nativeRemote, 1);
            nativeRemote.tables.get("History").get(0).addProperty("key", "site@@@drama-a@@@1");
            nativeRemote.tables.get("History").get(0).addProperty("createTime", 2000);
            nativeRemote.tables.get("History").get(0).addProperty("position", 8000);
            WebDavDataAdapterTest.history(foreignRemote, 7);
            foreignRemote.tables.get("History").get(0).addProperty("key", "site@@@drama-a@@@7");
            foreignRemote.tables.get("History").get(0).addProperty("createTime", 1000);
            foreignRemote.tables.get("History").get(0).addProperty("position", 5000);
            WebDavDataAdapterTest.history(nativeRemote, 1);
            nativeRemote.tables.get("History").get(1).addProperty("key", "site@@@drama-b@@@1");
            nativeRemote.tables.get("History").get(1).addProperty("createTime", 1000);
            nativeRemote.tables.get("History").get(1).addProperty("position", 4000);
            WebDavDataAdapterTest.history(foreignRemote, 7);
            foreignRemote.tables.get("History").get(1).addProperty("key", "site@@@drama-b@@@7");
            foreignRemote.tables.get("History").get(1).addProperty("createTime", 3000);
            foreignRemote.tables.get("History").get(1).addProperty("position", 9000);
            Set<WebDavModule> scope = EnumSet.of(CONFIG, HISTORY);
            File dirA = temp.newFolder(), dirB = temp.newFolder(), localDir = temp.newFolder();
            assertSynced(new WebDavEngine(dirA, new WebDavDataAdapter(nativeRemote, dirA), cloud.transport(), "test".toCharArray(), "native").run(scope, NONE));
            assertTrue(new WebDavEngine(dirB, legacyAdapter(foreignRemote), cloud.transport(), "test".toCharArray(), "foreign").run(HISTORY_ONLY, NONE).uploaded > 0);
            WebDavEngine fresh = new WebDavEngine(localDir, new WebDavDataAdapter(local, localDir), cloud.transport(), "test".toCharArray(), "fresh");
            WebDavRunResult first = fresh.run(scope, NONE);
            assertTrue(first.warnings.toString() + " / " + first.message, first.success);
            assertTrue(first.warnings.toString(), first.warnings.isEmpty());
            Map<String, Long> positions = new HashMap<>();
            for (com.google.gson.JsonObject row : local.tables.get("History")) positions.put(WebDavDataCodec.text(row, "key").split("@@@")[1], WebDavDataCodec.number(row, "position"));
            assertEquals(Long.valueOf(8000L), positions.get("drama-a"));
            assertEquals(Long.valueOf(9000L), positions.get("drama-b"));
            cloud.resetCounts();
            WebDavRunResult idle = new WebDavEngine(localDir, new WebDavDataAdapter(local, localDir), cloud.transport(), "test".toCharArray(), "fresh").run(scope, NONE);
            assertSynced(idle); assertEquals(0, idle.uploaded); assertEquals(0, idle.downloaded); assertEquals(0, cloud.puts);
        }
    }
    @Test public void freshRestoreWithDuplicateUrlConfigsPreservesNewerIdentityInSingleRun() throws Exception {
        try (Cloud cloud = new Cloud()) {
            WebDavDataAdapterTest.Store a = new WebDavDataAdapterTest.Store(), b = new WebDavDataAdapterTest.Store(), local = new WebDavDataAdapterTest.Store();
            WebDavDataAdapterTest.config(a, 1, "https://catalog.example/source", 0);
            WebDavDataAdapterTest.config(b, 7, "https://catalog.example/source", 0);
            a.tables.get("Config").get(0).addProperty("syncIdentity", "newer-id"); a.tables.get("Config").get(0).addProperty("time", 2000);
            b.tables.get("Config").get(0).addProperty("syncIdentity", "older-id"); b.tables.get("Config").get(0).addProperty("time", 1000);
            WebDavDataAdapterTest.history(b, 7);
            Set<WebDavModule> scope = EnumSet.of(CONFIG, HISTORY);
            File dirA = temp.newFolder(), dirB = temp.newFolder(), localDir = temp.newFolder();
            assertSynced(new WebDavEngine(dirA, new WebDavDataAdapter(a, dirA), cloud.transport(), "test".toCharArray(), "dev-a").run(Collections.singleton(CONFIG), NONE));
            assertTrue(new WebDavEngine(dirB, legacyAdapter(b), cloud.transport(), "test".toCharArray(), "dev-b").run(scope, NONE).uploaded > 0);
            WebDavRunResult first = new WebDavEngine(localDir, new WebDavDataAdapter(local, localDir), cloud.transport(), "test".toCharArray(), "fresh").run(scope, NONE);
            assertTrue(first.warnings.toString() + " / " + first.message, first.success);
            assertTrue(first.warnings.toString(), first.warnings.isEmpty());
            assertEquals(1, local.tables.get("Config").size());
            assertEquals("newer-id", WebDavDataCodec.text(local.tables.get("Config").get(0), "syncIdentity"));
            assertEquals(1, local.tables.get("History").size());
            cloud.resetCounts();
            WebDavRunResult idle = new WebDavEngine(localDir, new WebDavDataAdapter(local, localDir), cloud.transport(), "test".toCharArray(), "fresh").run(scope, NONE);
            assertSynced(idle); assertEquals(0, idle.uploaded); assertEquals(0, idle.downloaded); assertEquals(0, cloud.puts);
        }
    }
    @Test public void freshRestoreHistoryOnlyConvergesForeignSiblingsInSingleRun() throws Exception {
        try (Cloud cloud = new Cloud()) {
            WebDavDataAdapterTest.Store a = new WebDavDataAdapterTest.Store(), b = new WebDavDataAdapterTest.Store(), local = new WebDavDataAdapterTest.Store();
            WebDavDataAdapterTest.config(a, 1, "https://catalog.example/source", 0);
            WebDavDataAdapterTest.config(b, 7, "https://catalog.example/source", 0);
            a.tables.get("Config").get(0).addProperty("syncIdentity", "id-a");
            b.tables.get("Config").get(0).addProperty("syncIdentity", "id-b");
            WebDavDataAdapterTest.history(a, 1); WebDavDataAdapterTest.history(b, 7);
            File dirA = temp.newFolder(), dirB = temp.newFolder(), localDir = temp.newFolder();
            assertSynced(new WebDavEngine(dirA, new WebDavDataAdapter(a, dirA), cloud.transport(), "test".toCharArray(), "dev-a").run(HISTORY_ONLY, NONE));
            assertSynced(new WebDavEngine(dirB, new WebDavDataAdapter(b, dirB), cloud.transport(), "test".toCharArray(), "dev-b").run(HISTORY_ONLY, NONE));
            WebDavRunResult first = new WebDavEngine(localDir, new WebDavDataAdapter(local, localDir), cloud.transport(), "test".toCharArray(), "fresh").run(HISTORY_ONLY, NONE);
            assertTrue(first.warnings.toString() + " / " + first.message, first.success);
            assertTrue(first.warnings.toString(), first.warnings.isEmpty());
            assertEquals(1, local.tables.get("Config").size());
            assertEquals(1, local.tables.get("History").size());
            cloud.resetCounts();
            WebDavRunResult idle = new WebDavEngine(localDir, new WebDavDataAdapter(local, localDir), cloud.transport(), "test".toCharArray(), "fresh").run(HISTORY_ONLY, NONE);
            assertSynced(idle); assertEquals(0, idle.uploaded); assertEquals(0, idle.downloaded); assertEquals(0, cloud.puts);
        }
    }
    @Test public void freshRestoreWithPortableHistoryDeletionNeverResurrectsForeignHistory() throws Exception {
        try (Cloud cloud = new Cloud()) {
            String nativeId = "11111111-1111-4111-a111-111111111111", foreignId = "22222222-2222-4222-a222-222222222222", eventId = "33333333-3333-4333-a333-333333333333";
            WebDavDataAdapterTest.Store a = new WebDavDataAdapterTest.Store(), b = new WebDavDataAdapterTest.Store(), local = new WebDavDataAdapterTest.Store();
            WebDavDataAdapterTest.config(a, 1, "https://catalog.example/source", 0); a.tables.get("Config").get(0).addProperty("syncIdentity", nativeId);
            a.events.put(eventId, new WebDavJsonMaster.HistoryDeletion(eventId, nativeId, 0, "all", "", "", "", 500));
            WebDavDataAdapterTest.config(b, 7, "https://catalog.example/source", 0); b.tables.get("Config").get(0).addProperty("syncIdentity", foreignId);
            WebDavDataAdapterTest.history(b, 7); b.tables.get("History").get(0).addProperty("createTime", 100);
            Set<WebDavModule> scope = EnumSet.of(CONFIG, HISTORY);
            File dirA = temp.newFolder(), dirB = temp.newFolder(), localDir = temp.newFolder();
            assertSynced(new WebDavEngine(dirA, new WebDavDataAdapter(a, dirA), cloud.transport(), "test".toCharArray(), "dev-a").run(scope, NONE));
            assertSynced(new WebDavEngine(dirB, new WebDavDataAdapter(b, dirB), cloud.transport(), "test".toCharArray(), "dev-b").run(HISTORY_ONLY, NONE));
            WebDavRunResult first = new WebDavEngine(localDir, new WebDavDataAdapter(local, localDir), cloud.transport(), "test".toCharArray(), "fresh").run(scope, NONE);
            assertTrue(first.warnings.toString() + " / " + first.message, first.success);
            assertTrue(first.warnings.toString(), first.warnings.isEmpty());
            assertEquals(1, local.tables.get("Config").size());
            assertTrue(local.tables.get("History").isEmpty());
        }
    }
    @Test public void freshRestoreStillReportsGenuineBlockedHistoryWarning() throws Exception {
        try (Cloud cloud = new Cloud()) {
            WebDavDataAdapterTest.Store remote = new WebDavDataAdapterTest.Store(), local = new WebDavDataAdapterTest.Store();
            WebDavDataAdapterTest.config(remote, 1, "https://catalog.example/source", 0);
            remote.tables.get("Config").get(0).addProperty("syncIdentity", "native-source");
            WebDavDataAdapterTest.history(remote, 1);
            Set<WebDavModule> scope = EnumSet.of(CONFIG, HISTORY);
            File dirA = temp.newFolder(), localDir = temp.newFolder();
            assertSynced(new WebDavEngine(dirA, new WebDavDataAdapter(remote, dirA), cloud.transport(), "test".toCharArray(), "dev-a").run(scope, NONE));
            local.blocked = true;
            WebDavRunResult result = new WebDavEngine(localDir, new WebDavDataAdapter(local, localDir), cloud.transport(), "test".toCharArray(), "fresh").run(scope, NONE);
            assertFalse(result.success);
            assertFalse(result.warnings.isEmpty());
            assertTrue(local.tables.get("History").isEmpty());
        }
    }
    @Test public void freshRestoreWithAbsentMpvConfigSucceedsAndWarnsOnlyIfPreviouslySyncedDirVanishes() throws Exception {
        try (Cloud cloud = new Cloud()) {
            WebDavFileAdapterTest.Access senderAccess = new WebDavFileAdapterTest.Access(), receiverAccess = new WebDavFileAdapterTest.Access();
            senderAccess.put(true, "files/mpv/mpv.conf", "vo=gpu\n".getBytes(StandardCharsets.UTF_8));
            Set<WebDavModule> mpvOnly = Collections.singleton(MPV_CONFIG);
            File dirA = temp.newFolder(), dirB = temp.newFolder();
            try (WebDavFileAdapter senderFiles = new WebDavFileAdapter(senderAccess); WebDavFileAdapter receiverFiles = new WebDavFileAdapter(receiverAccess)) {
                assertSynced(new WebDavEngine(dirA, senderFiles, cloud.transport(), "test".toCharArray(), "sender").run(mpvOnly, NONE));
                WebDavEngine receiver = new WebDavEngine(dirB, receiverFiles, cloud.transport(), "test".toCharArray(), "receiver");
                WebDavRunResult first = receiver.run(mpvOnly, NONE);
                assertTrue(first.warnings.toString() + " / " + first.message, first.success);
                assertTrue(first.warnings.toString(), first.warnings.isEmpty());
                assertEquals(1, first.downloaded);
                assertTrue(new File(receiverAccess.app, "files/mpv/mpv.conf").isFile());
                assertTrue(new File(receiverAccess.app, "files/mpv/mpv.conf").delete());
                assertTrue(new File(receiverAccess.app, "files/mpv").delete());
                WebDavRunResult missingAfterBaseline = receiver.run(mpvOnly, NONE);
                assertFalse(missingAfterBaseline.success);
                assertTrue(missingAfterBaseline.warnings.toString(), missingAfterBaseline.warnings.contains("mpvConfig: absent source; deletion inference disabled"));
                assertEquals(0, missingAfterBaseline.deleted);
            }
        }
    }

    private static final Set<WebDavModule> SETTINGS_ONLY = Collections.singleton(SETTINGS);
    private static final Set<WebDavModule> HISTORY_ONLY = Collections.singleton(HISTORY);
    private static final Set<WebDavModule> WEB_HOME_ONLY = Collections.singleton(WEB_HOME);
    private static final Map<String, WebDavConflict.Choice> NONE = Collections.emptyMap();
    private static final String PREF = "pref/secret-logical-key";
    private static final String CACHE = "pref/cache/" + String.join("", Collections.nCopies(64, "a"));
    private static final String REC = "db/history/a";
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private static WebDavAdapter legacyAdapter(WebDavDataAdapterTest.Store store) {
        WebDavDataAdapter delegate = new WebDavDataAdapter(store);
        return new WebDavAdapter() {
            @Override public WebDavSnapshot capture(Set<WebDavModule> modules) throws Exception { return delegate.capture(modules); }
            @Override public WebDavApplyResult apply(Map<String, WebDavItem> upserts, Set<String> deletes, WebDavSnapshot expected) throws Exception { return delegate.apply(upserts, deletes, expected); }
        };
    }

    private static void assertSynced(WebDavRunResult result) {
        assertTrue(result.message, result.success);
        assertTrue(result.conflicts.toString(), result.conflicts.isEmpty());
    }

    private static void assertIdle(WebDavEngine engine, Set<WebDavModule> selected, Cloud cloud, Store store) throws Exception {
        cloud.resetCounts();
        int applies = store.applies;
        WebDavRunResult repeat = engine.run(selected, NONE);
        assertSynced(repeat);
        assertEquals(0, repeat.uploaded); assertEquals(0, repeat.downloaded); assertEquals(0, repeat.deleted);
        assertEquals(0, cloud.puts); assertEquals(applies, store.applies);
    }

    private static String preferenceKey(String name) {
        return WebDavDataCodec.identity("pref", WebDavDataCodec.typed(name, ""), null);
    }

    private static byte[] preferencePayload(String name, String value) {
        return WebDavDataCodec.bytes(WebDavDataCodec.envelope("pref", WebDavDataCodec.typed(name, value), null, false));
    }

    private static String preferenceValue(WebDavItem item) {
        com.google.gson.JsonObject envelope = WebDavDataCodec.GSON.fromJson(new String(item.data, StandardCharsets.UTF_8), com.google.gson.JsonObject.class);
        return (String) WebDavDataCodec.untyped(envelope.getAsJsonObject("row"));
    }

    @Test public void recoveryCommitGatePreservesJournalUntilSuccessfulAtomicSaveInBothModes() throws Exception {
        for(boolean encrypted:new boolean[]{false,true}) {
            try(Recovery recovery=new Recovery(encrypted)) {
                recovery.detectMissing();
                assertThrows(java.io.InterruptedIOException.class,()->recovery.engine.rebuild(SETTINGS_ONLY,save->{
                    assertArrayEquals(recovery.saved,journalBytes(recovery.directory));
                    throw new java.io.InterruptedIOException("synthetic cancellation before commit");
                }));
                assertArrayEquals(recovery.saved,journalBytes(recovery.directory));
            }
            try(Recovery recovery=new Recovery(encrypted)) {
                recovery.detectMissing();
                int[] calls={0};
                WebDavRunResult result=recovery.engine.rebuild(SETTINGS_ONLY,save->{
                    calls[0]++; assertArrayEquals(recovery.saved,journalBytes(recovery.directory));
                    save.run(); assertFalse(Arrays.equals(recovery.saved,journalBytes(recovery.directory)));
                });
                assertTrue(result.success); assertEquals(1,calls[0]);
            }
        }
    }

    @Test public void currentSyncPublishesIsolatedJsonMasterAndModuleZip() throws Exception {
        try (Cloud cloud = new Cloud()) {
            Store a = new Store();
            char[] chars = new char[9000];
            Arrays.fill(chars, 'x');
            a.put("pref/v3", SETTINGS, new String(chars), 10);
            WebDavRunResult result = modeEngine(temp.newFolder(), cloud, a, "writer", false).run(SETTINGS_ONLY, NONE);
            assertTrue(result.success);
            assertFalse(cloud.content.containsKey("/test/dottyback-plain-v2"));
            byte[] master = cloud.content.get("/test/dottyback-plain-v3");
            assertNotNull("new isolated master missing", master);
            String json = new String(master, StandardCharsets.UTF_8);
            assertTrue(json, json.contains("\"format\":\"webhtv-webdav-master\""));
            assertTrue(json, json.contains("\"version\":1"));
            assertEquals(2, cloud.content.size());
            byte[] zip = cloud.content.entrySet().stream().filter(e -> !e.getKey().equals("/test/dottyback-plain-v3"))
                    .map(Map.Entry::getValue).findFirst().orElse(null);
            assertNotNull("module package missing", zip);
            assertArrayEquals(new byte[]{'P', 'K', 3, 4}, Arrays.copyOf(zip, 4));
        }
    }

    @Test public void compactSmallRecordsUseOnlyManifestInBothModes() throws Exception {
        for(boolean encrypted:new boolean[]{false,true}) try(Cloud cloud=new Cloud()) {
            Store a=new Store(),b=new Store();File source=temp.newFolder(),receiver=temp.newFolder();
            for(int i=0;i<606;i++)a.put("pref/record-"+i,SETTINGS,"synthetic value "+i,10);
            WebDavEngine ea=modeEngine(source,cloud,a,"source",encrypted),eb=modeEngine(receiver,cloud,b,"receiver",encrypted);
            WebDavRunResult r=ea.run(SETTINGS_ONLY,NONE);assertEquals(606,r.uploaded);assertTransfers(r,cloud,1,2,1,1);
            assertEquals(1,cloud.content.size());cloud.resetCounts();
            r=eb.run(SETTINGS_ONLY,NONE);assertEquals(606,r.downloaded);assertEquals(606,b.items.size());assertTransfers(r,cloud,0,2,0,0);
            for(int i=0;i<606;i++)assertEquals("synthetic value "+i,b.value("pref/record-"+i));
            cloud.resetCounts();r=ea.run(SETTINGS_ONLY,NONE);assertEquals(0,r.uploaded);assertTransfers(r,cloud,0,2,0,0);
            cloud.resetCounts();ea=modeEngine(source,cloud,a,"source",encrypted);a.put("pref/record-300",SETTINGS,"changed",20);
            r=ea.run(SETTINGS_ONLY,NONE);assertEquals(1,r.uploaded);assertTransfers(r,cloud,1,2,0,0);assertEquals(1,cloud.content.size());
            cloud.resetCounts();eb=modeEngine(receiver,cloud,b,"receiver",encrypted);r=eb.run(SETTINGS_ONLY,NONE);
            assertEquals(1,r.downloaded);assertTransfers(r,cloud,0,2,0,0);assertEquals("changed",b.value("pref/record-300"));
        }
    }

    @Test public void inlineByteAndAggregateLimitsFileExclusionAndNoRepackInBothModes() throws Exception {
        for(boolean encrypted:new boolean[]{false,true})try(Cloud cloud=new Cloud()){
            Store a=new Store(),b=new Store();String max=String.join("",Collections.nCopies(8192,"x"));
            for(int i=0;i<513;i++)a.put(String.format(Locale.ROOT,"pref/%04d",i),SETTINGS,max,1);
            a.put("pref/oversize",SETTINGS,max+"x",1);
            for(int i=0;i<3;i++){File f=temp.newFile();java.nio.file.Files.write(f.toPath(),new byte[]{(byte)i});String k="file/shared/TV/CustomCsp/f"+i;a.items.put(k,new WebDavItem(k,CONFIG,f,1,a.binding));}
            WebDavEngine ea=modeEngine(temp.newFolder(),cloud,a,"writer",encrypted),eb=modeEngine(temp.newFolder(),cloud,b,"reader",encrypted);Set<WebDavModule> modules=EnumSet.of(SETTINGS,CONFIG);
            WebDavRunResult r=ea.run(modules,NONE);assertEquals(517,r.uploaded);assertTransfers(r,cloud,3,4,1,1);
            WebDavProtocolState state=cloud.state(encrypted);assertEquals(8192,state.entries.get("pref/0000").versions.get(0).inline.length);
            for(String k:new String[]{"pref/0512","pref/oversize","file/shared/TV/CustomCsp/f0","file/shared/TV/CustomCsp/f1","file/shared/TV/CustomCsp/f2"})assertNull(state.entries.get(k).versions.get(0).inline);
            String unchanged=state.entries.get("pref/0512").versions.get(0).object;
            assertEquals(4194304,state.entries.values().stream().mapToInt(e->WebDavProtocolState.inlineSize(e.versions)).sum());
            cloud.resetCounts();r=eb.run(modules,NONE);assertEquals(517,r.downloaded);assertTransfers(r,cloud,0,4,0,0);
            for(int i=0;i<513;i++)assertEquals(max,b.value(String.format(Locale.ROOT,"pref/%04d",i)));
            assertEquals(max+"x",b.value("pref/oversize"));
            for(int i=0;i<3;i++)assertArrayEquals(new byte[]{(byte)i},java.nio.file.Files.readAllBytes(b.items.get("file/shared/TV/CustomCsp/f"+i).file.toPath()));
            a.items.remove("pref/0000");cloud.resetCounts();assertTransfers(ea.run(modules,NONE),cloud,1,2,0,0);
            state=cloud.state(encrypted);assertNull(state.entries.get("pref/0512").versions.get(0).inline);assertEquals(unchanged,state.entries.get("pref/0512").versions.get(0).object);assertTrue(state.entries.get("pref/0000").versions.get(0).deleted());
            cloud.resetCounts();assertTransfers(ea.run(modules,NONE),cloud,0,2,0,0);
        }
    }

    @Test public void legacyV1ManifestNamespaceIsNotAccessed() throws Exception {
        for(boolean encrypted:new boolean[]{false,true})try(Cloud cloud=new Cloud()){
            String path="/test/dottyback-"+(encrypted?"encrypted":"plain")+"-v1";byte[] legacy={1,2,3};cloud.content.put(path,legacy);
            Store a=new Store();a.put(PREF,SETTINGS,"fresh",1);assertTrue(modeEngine(temp.newFolder(),cloud,a,"writer",encrypted).run(SETTINGS_ONLY,NONE).success);
            assertArrayEquals(legacy,cloud.content.get(path));assertEquals(2,cloud.content.size());
        }
    }

    private WebDavEngine modeEngine(File d,Cloud c,Store s,String actor,boolean encrypted)throws IOException{return encrypted?engine(d,c,s,actor):plainEngine(d,c,s,actor);}
    private static void assertTransfers(WebDavRunResult r,Cloud c,int puts,int gets,int moves,int missing){assertTrue(r.message,r.success);assertTrue(r.transferCountsConfirmed);assertEquals(puts,r.uploadedFiles);assertEquals(gets,r.downloadedFiles);assertEquals(puts,c.puts);assertEquals(gets,c.gets);assertEquals(moves,c.moves);assertEquals(missing,c.missingGets);}

    @Test public void plainSyncWorksAcrossPeersAndRestartWithReadablePayload() throws Exception {
        try (Cloud cloud = new Cloud()) {
            Store a = new Store(), b = new Store(); File state = temp.newFolder();
            WebDavEngine ea = plainEngine(state, cloud, a, "same-device"), eb = plainEngine(temp.newFolder(), cloud, b, "peer-b");
            a.put(PREF, SETTINGS, "readable synthetic value", 10);
            assertTrue(ea.run(SETTINGS_ONLY, NONE).success); assertTrue(eb.run(SETTINGS_ONLY, NONE).success);
            assertEquals("readable synthetic value", b.value(PREF));
            assertTrue(cloud.content.keySet().stream().anyMatch(k -> k.endsWith("/dottyback-plain-v3")));
            assertEquals("readable synthetic value", new String(cloud.master(false).state.entries.get(PREF).versions.get(0).inline, StandardCharsets.UTF_8));
            WebDavEngine restarted = plainEngine(state, cloud, a, "same-device");
            a.put(PREF, SETTINGS, "after restart", 20); assertTrue(restarted.run(SETTINGS_ONLY, NONE).success);
            assertTrue(eb.run(SETTINGS_ONLY, NONE).success); assertEquals("after restart", b.value(PREF));
        }
    }

    @Test public void plainTruncatedOversizedAndCorruptedObjectsNeverApply() throws Exception {
        try (Cloud cloud = new Cloud()) {
            Store a = new Store(); a.put(PREF, SETTINGS, large("payload"), 1);
            assertTrue(plainEngine(temp.newFolder(), cloud, a, "writer").run(SETTINGS_ONLY, NONE).success);
            String object = cloud.content.keySet().stream().filter(k -> WebDavProtocolState.isId(k.substring(k.lastIndexOf('/') + 1))).findFirst().get();
            byte[] original = cloud.content.get(object);
            byte[] corrupt = original.clone(); corrupt[0] ^= 1;
            for (byte[] bad : new byte[][]{Arrays.copyOf(original, original.length - 1), Arrays.copyOf(original, original.length + 1), corrupt}) {
                cloud.content.put(object, bad);
                Store b = new Store(); WebDavEngine reader = plainEngine(temp.newFolder(), cloud, b, "reader");
                assertThrows(Exception.class, () -> reader.run(SETTINGS_ONLY, NONE));
                assertEquals(0, b.applies); assertTrue(b.items.isEmpty());
            }
        }
    }

    @Test public void encryptedPassphraseBoundsRemainEnforced() throws Exception {
        try (Cloud cloud = new Cloud()) {
            assertThrows(IllegalArgumentException.class, () -> new WebDavEngine(temp.newFolder(), new Store(), cloud.transport(), new char[0], "enc"));
            assertThrows(IllegalArgumentException.class, () -> new WebDavEngine(temp.newFolder(), new Store(), cloud.transport(), new char[1025], "enc"));
            new WebDavEngine(temp.newFolder(), new Store(), cloud.transport(), new char[1024], "enc");
        }
    }

    @Test public void malformedPlainManifestReportsFormatDiagnostic() throws Exception {
        try (Cloud cloud = new Cloud()) {
            cloud.content.put("/test/dottyback-plain-v3", new byte[]{'D', 'T', 'E', 1, 9});
            cloud.etags.put("/test/dottyback-plain-v3", "\"bad-index\"");
            try {
                plainEngine(temp.newFolder(), cloud, new Store(), "plain-bad").run(SETTINGS_ONLY, NONE);
                fail("malformed manifest accepted");
            } catch (WebDavDiagnostic.Failure failure) {
                assertEquals(WebDavDiagnostic.Stage.VERIFY_INDEX, failure.diagnostic.stage);
                assertEquals(WebDavDiagnostic.Reason.FORMAT, failure.diagnostic.reason);
                assertEquals(200, failure.diagnostic.httpStatus);
                assertEquals(WebDavDiagnostic.Etag.STRONG, failure.diagnostic.etag);
                assertEquals("format", WebDavRuntimePolicy.errorCode(failure));
            }
        }
    }

    @Test public void plainModeIgnoresLongUnusedPassphraseAndPreservesFilesAndTombstones() throws Exception {
        try (Cloud cloud = new Cloud()) {
            Store a = new Store(), b = new Store();
            char[] unused = new char[8192]; Arrays.fill(unused, 'x');
            WebDavEngine ea = new WebDavEngine(temp.newFolder(), a, cloud.plainTransport(), unused, "plain-files-a");
            WebDavEngine eb = new WebDavEngine(temp.newFolder(), b, cloud.plainTransport(), unused, "plain-files-b");
            Arrays.fill(unused, '\0');
            File source = temp.newFile(); byte[] bytes = new byte[300000]; new Random(17).nextBytes(bytes);
            java.nio.file.Files.write(source.toPath(), bytes);
            a.items.put(REC, new WebDavItem(REC, HISTORY, source, 1, a.binding));
            assertTrue(ea.run(HISTORY_ONLY, NONE).success);
            assertTrue(eb.run(HISTORY_ONLY, NONE).success);
            assertArrayEquals(bytes, java.nio.file.Files.readAllBytes(b.items.get(REC).file.toPath()));
            a.items.remove(REC);
            assertTrue(ea.run(HISTORY_ONLY, NONE).success);
            assertTrue(eb.run(HISTORY_ONLY, NONE).success);
            assertNull(b.value(REC));
        }
    }

    @Test public void plainModeRetriesConditionalPublishAndConvergesWithoutChoices() throws Exception {
        try (Cloud cloud = new Cloud()) {
            Store a = new Store(), b = new Store();
            WebDavEngine ea = plainEngine(temp.newFolder(), cloud, a, "plain-a"), eb = plainEngine(temp.newFolder(), cloud, b, "plain-b");
            a.put(PREF, SETTINGS, "base", 1);
            assertSynced(ea.run(SETTINGS_ONLY, NONE)); assertSynced(eb.run(SETTINGS_ONLY, NONE));
            a.put(PREF, SETTINGS, "left", 2); b.put(PREF, SETTINGS, "right", 3);
            assertSynced(ea.run(SETTINGS_ONLY, NONE));
            long before = cloud.state(false).generation;
            cloud.resetCounts(); cloud.failNextUpdate = true;
            assertSynced(eb.run(SETTINGS_ONLY, NONE));
            assertEquals(1, cloud.rejected); assertEquals(1, cloud.puts);
            assertEquals(before + 1, cloud.state(false).generation);
            assertSynced(ea.run(SETTINGS_ONLY, NONE));
            assertEquals("right", a.value(PREF)); assertEquals("right", b.value(PREF));
        }
    }

    @Test public void encryptionModesUseSeparateManifests() throws Exception {
        try (Cloud cloud = new Cloud()) {
            Store a = new Store(); a.put(PREF, SETTINGS, "mode isolation", 1);
            assertTrue(plainEngine(temp.newFolder(), cloud, a, "plain").run(SETTINGS_ONLY, NONE).success);
            assertTrue(new WebDavEngine(temp.newFolder(), a, cloud.transport(), "secret".toCharArray(), "enc").run(SETTINGS_ONLY, NONE).success);
            assertTrue(cloud.content.keySet().stream().anyMatch(k -> k.endsWith("/dottyback-plain-v3")));
            assertTrue(cloud.content.keySet().stream().anyMatch(k -> k.endsWith("/dottyback-encrypted-v3")));
        }
    }

    @Test public void partialHistorySyncsVerifiedLiveItemsAndDefersUnverifiedAndDeletedEntries() throws Exception {
        try (Cloud cloud = new Cloud()) {
            Store a = new Store(), b = new Store();
            WebDavEngine ea = engine(cloud, a), eb = engine(cloud, b);
            String unverified = "db/history/unverified", deleted = "db/history/deleted", fresh = "db/history/fresh";
            b.put(REC, HISTORY, "before", 1);
            b.put(unverified, HISTORY, "preserve", 1);
            b.put(deleted, HISTORY, "live before deletion", 1);
            assertTrue(eb.run(HISTORY_ONLY, NONE).success);
            assertTrue(ea.run(HISTORY_ONLY, NONE).success);
            b.put(REC, HISTORY, "remote update", 2);
            b.items.remove(deleted);
            assertTrue(eb.run(HISTORY_ONLY, NONE).success);
            a.items.remove(unverified);
            a.put(fresh, HISTORY, "verified upload", 3);
            a.partialHistory.addAll(Arrays.asList(REC, deleted, fresh));
            WebDavRunResult result = ea.run(HISTORY_ONLY, NONE);
            assertFalse(result.success);
            assertEquals(1, result.uploaded);
            assertEquals(1, result.downloaded);
            assertEquals(0, result.deleted);
            assertEquals("remote update", a.value(REC));
            assertEquals("live before deletion", a.value(deleted));
            assertNull(a.value(unverified));
            assertTrue(eb.run(HISTORY_ONLY, NONE).success);
            assertEquals("preserve", b.value(unverified));
            assertNull(b.value(deleted));
            assertEquals("verified upload", b.value(fresh));
        }
    }

    @Test public void newlyIncompleteHistoryDoesNotPublishPlannedDeletion() throws Exception {
        try (Cloud cloud = new Cloud()) {
            Store a = new Store(), b = new Store();
            WebDavEngine ea = engine(cloud, a), eb = engine(cloud, b);
            a.put(REC, HISTORY, "must not delete", 1);
            assertTrue(ea.run(HISTORY_ONLY, NONE).success);
            a.items.remove(REC);
            a.beforeCapture = () -> a.beforeCapture = () -> a.forceIncompleteHistory = true;
            assertThrows(IOException.class, () -> ea.run(HISTORY_ONLY, NONE));
            assertTrue(eb.run(HISTORY_ONLY, NONE).success);
            assertEquals("must not delete", b.value(REC));
        }
    }

    @Test public void absentImplicitRootWarnsOnlyWithMatchingRetainedBaseline() throws Exception {
        try (Cloud cloud = new Cloud()) {
            Store a = new Store(), b = new Store();
            Set<WebDavModule> spider = Collections.singleton(SPIDER);
            WebDavEngine ea = engine(cloud, a), eb = engine(cloud, b);
            String tvBox = "file/shared/TVBox/example", tv = "file/shared/TV/example";
            a.put(tvBox, SPIDER, "different root", 1);
            a.absentImplicitRoots.put("file/shared/TV", SPIDER);
            assertTrue(ea.run(spider, NONE).success);
            a.absentImplicitRoots.clear();
            a.put(tv, SPIDER, "used root", 1);
            assertTrue(ea.run(spider, NONE).success);
            a.items.clear();
            a.binding = "other-storage";
            a.absentImplicitRoots.put("file/shared/TV", SPIDER);
            a.skip = true;
            WebDavRunResult result = ea.run(spider, NONE);
            assertTrue(result.warnings.toString(), result.warnings.contains("spider: absent source; deletion inference disabled"));
            assertEquals(0, result.uploaded);
            assertEquals(0, result.deleted);
            assertTrue(eb.run(spider, NONE).success);
            assertEquals("used root", b.value(tv));
        }
    }

    @Test public void partialBaselineSurvivesRestartWithoutEnablingDeletion() throws Exception {
        try (Cloud cloud = new Cloud()) {
            Store a = new Store(), b = new Store();
            File directory = temp.newFolder();
            WebDavEngine ea = engine(directory, cloud, a, "partial-device"), eb = engine(cloud, b);
            a.put(REC, HISTORY, "original", 1);
            assertTrue(ea.run(HISTORY_ONLY, NONE).success);
            a.partialHistory.add(REC);
            a.put(REC, HISTORY, "verified", 2);
            assertEquals(1, ea.run(HISTORY_ONLY, NONE).uploaded);
            ea = engine(directory, cloud, a, "partial-device");
            assertEquals(0, ea.run(HISTORY_ONLY, NONE).uploaded);
            a.partialHistory.clear(); a.items.remove(REC);
            assertEquals(1, ea.run(HISTORY_ONLY, NONE).downloaded);
            assertEquals("verified", a.value(REC));
            assertTrue(eb.run(HISTORY_ONLY, NONE).success);
            assertEquals("verified", b.value(REC));
        }
    }

    @Test public void partialLiveConvergencePreservesLocalChangeDuringDownload() throws Exception {
        try (Cloud cloud = new Cloud()) {
            Store a = new Store(), b = new Store();
            WebDavEngine ea = engine(cloud, a), eb = engine(cloud, b);
            a.put(REC, HISTORY, "base", 1);
            ea.run(HISTORY_ONLY, NONE); eb.run(HISTORY_ONLY, NONE);
            a.partialHistory.add(REC);
            a.put(REC, HISTORY, "local candidate", 2);
            b.put(REC, HISTORY, large("newer remote"), 3);
            eb.run(HISTORY_ONLY, NONE);
            cloud.onObject = () -> { a.put(REC, HISTORY, "latest local", 4); cloud.onObject = null; };
            assertThrows(IOException.class, () -> ea.run(HISTORY_ONLY, NONE));
            assertEquals("latest local", a.value(REC));
            assertEquals(1, ea.run(HISTORY_ONLY, NONE).uploaded);
            eb.run(HISTORY_ONLY, NONE);
            assertEquals("latest local", b.value(REC));
        }
    }

    @Test public void partialSourceChangeAfterPublicationRemainsUnacknowledged() throws Exception {
        try (Cloud cloud = new Cloud()) {
            Store a = new Store(); WebDavEngine ea = engine(cloud, a);
            a.partialHistory.add(REC); a.put(REC, HISTORY, "verified", 1);
            cloud.afterPublish = () -> {
                a.binding = "replacement"; a.put(REC, HISTORY, "changed", 2); cloud.afterPublish = null;
            };
            WebDavRunResult first = ea.run(HISTORY_ONLY, NONE);
            assertTrue(first.warnings.contains("Some local changes were not acknowledged; retry after reviewing the local data"));
            assertEquals(1, ea.run(HISTORY_ONLY, NONE).uploaded);
        }
    }

    @Test public void tombstonedRootEvidenceSurvivesRestartButDoesNotFollowANewDevice() throws Exception {
        try (Cloud cloud = new Cloud()) {
            Store a = new Store(); File directory = temp.newFolder();
            WebDavEngine ea = engine(directory, cloud, a, "original-device");
            Set<WebDavModule> spider = Collections.singleton(SPIDER);
            a.put("file/shared/TVData/example", SPIDER, "old", 1);
            assertTrue(ea.run(spider, NONE).success);
            a.items.clear(); assertTrue(ea.run(spider, NONE).success);
            a.absentImplicitRoots.put("file/shared/TVData", SPIDER);
            WebDavRunResult resumed = engine(directory, cloud, a, "original-device").run(spider, NONE);
            assertTrue(resumed.warnings.contains("spider: absent source; deletion inference disabled"));
            Store fresh = new Store(); fresh.absentImplicitRoots.put("file/shared/TVData", SPIDER);
            WebDavEngine newDevice = engine(cloud, fresh);
            WebDavRunResult first = newDevice.run(spider, NONE);
            assertTrue(first.warnings.toString(), first.success);
            WebDavRunResult again = newDevice.run(spider, NONE);
            assertTrue(again.warnings.toString(), again.success);
        }
    }

    @Test public void peersRoundTripDeleteAndNeverExposePlaintext() throws Exception {
        try (Cloud cloud = new Cloud()) {
            Store a = new Store(), b = new Store();
            WebDavEngine ea = engine(cloud, a), eb = engine(cloud, b);
            a.put(PREF, SETTINGS, "secret-payload", 1);
            assertTrue(ea.run(SETTINGS_ONLY, NONE).success);
            assertTrue(eb.run(SETTINGS_ONLY, NONE).success);
            assertEquals("secret-payload", b.value(PREF));
            b.put(PREF, SETTINGS, "edited-on-b", 2);
            assertTrue(eb.run(SETTINGS_ONLY, NONE).success);
            assertTrue(ea.run(SETTINGS_ONLY, NONE).success);
            assertEquals("edited-on-b", a.value(PREF));
            a.items.remove(PREF);
            assertTrue(ea.run(SETTINGS_ONLY, NONE).success);
            assertNotNull(cloud.master(true));
            assertEquals(1, eb.run(SETTINGS_ONLY, NONE).deleted);
            assertNull(b.value(PREF));
            for (byte[] ciphertext : cloud.content.values()) {
                String raw = new String(ciphertext, StandardCharsets.ISO_8859_1);
                assertFalse(raw.contains(PREF));
                assertFalse(raw.contains("secret-payload"));
                assertFalse(raw.contains("settings"));
            }
        }
    }

    @Test public void freshReenabledAndRecreatedSourceCannotInferDeletion() throws Exception {
        try (Cloud cloud = new Cloud()) {
            Store a = new Store(), b = new Store();
            WebDavEngine ea = engine(cloud, a), eb = engine(cloud, b);
            a.put(PREF, SETTINGS, "keep", 1);
            assertTrue(ea.run(SETTINGS_ONLY, NONE).success);
            assertTrue(eb.run(SETTINGS_ONLY, NONE).success);
            assertEquals("keep", b.value(PREF));
            eb.run(HISTORY_ONLY, NONE);
            b.items.remove(PREF);
            assertEquals(1, eb.run(SETTINGS_ONLY, NONE).downloaded);
            assertEquals("keep", b.value(PREF));
            b.items.remove(PREF);
            b.binding = "recreated-source";
            WebDavRunResult result = eb.run(SETTINGS_ONLY, NONE);
            assertEquals(0, result.uploaded);
            assertEquals("keep", b.value(PREF));
            assertFalse(result.warnings.isEmpty());
        }
    }

    @Test public void competingHistoryAndSettingsConvergeAutomatically() throws Exception {
        try (Cloud cloud = new Cloud()) {
            Store a = new Store(), b = new Store();
            WebDavEngine ea = engine(cloud, a), eb = engine(cloud, b);
            a.put(REC, HISTORY, "base", 1);
            assertSynced(ea.run(HISTORY_ONLY, NONE)); assertSynced(eb.run(HISTORY_ONLY, NONE));
            a.put(REC, HISTORY, "newest", 20); b.put(REC, HISTORY, "older", 10);
            assertSynced(ea.run(HISTORY_ONLY, NONE)); assertSynced(eb.run(HISTORY_ONLY, NONE));
            assertSynced(ea.run(HISTORY_ONLY, NONE));
            assertEquals("newest", a.value(REC)); assertEquals("newest", b.value(REC));
            List<WebDavProtocolState.Version> history = cloud.state(true).entries.get(REC).versions;
            assertEquals(1, history.size()); assertArrayEquals("newest".getBytes(StandardCharsets.UTF_8), history.get(0).inline);

            a.put(PREF, SETTINGS, "base", 1);
            assertSynced(ea.run(SETTINGS_ONLY, NONE)); assertSynced(eb.run(SETTINGS_ONLY, NONE));
            a.put(PREF, SETTINGS, "left", 20); b.put(PREF, SETTINGS, "right", 10);
            assertSynced(ea.run(SETTINGS_ONLY, NONE));
            SortedMap<String, Long> leftClock = cloud.state(true).entries.get(PREF).versions.get(0).clock;
            assertSynced(eb.run(SETTINGS_ONLY, NONE)); assertSynced(ea.run(SETTINGS_ONLY, NONE));
            assertEquals("left", b.value(PREF)); assertEquals("left", a.value(PREF));
            List<WebDavProtocolState.Version> versions = cloud.state(true).entries.get(PREF).versions;
            assertEquals(2, versions.size());
            WebDavProtocolState.Version left = versions.get(0).modifiedAt == 20 ? versions.get(0) : versions.get(1);
            WebDavProtocolState.Version right = left == versions.get(0) ? versions.get(1) : versions.get(0);
            assertArrayEquals("left".getBytes(StandardCharsets.UTF_8), left.inline);
            assertArrayEquals("right".getBytes(StandardCharsets.UTF_8), right.inline);
            assertEquals(20, left.modifiedAt); assertEquals(10, right.modifiedAt);
            assertEquals(leftClock, left.clock);
            assertFalse(WebDavProtocolState.dominates(left.clock, right.clock));
            assertFalse(WebDavProtocolState.dominates(right.clock, left.clock));
            assertIdle(eb, SETTINGS_ONLY, cloud, b);

            b.put(PREF, SETTINGS, "right", 0);
            assertSynced(eb.run(SETTINGS_ONLY, NONE)); assertSynced(ea.run(SETTINGS_ONLY, NONE));
            assertEquals("right", a.value(PREF)); assertEquals("right", b.value(PREF));
            assertEquals(1, cloud.state(true).entries.get(PREF).versions.size());
        }
    }

    @Test public void unknownTimeSettingsWebHomeAndSearchChooseSameWinnerInBothArrivalOrders() throws Exception {
        Set<WebDavModule> selected = EnumSet.of(SETTINGS, WEB_HOME, SEARCH);
        Map<String, WebDavModule> keys = new TreeMap<>();
        keys.put(PREF, SETTINGS); keys.put(CACHE, WEB_HOME); keys.put(preferenceKey("keyword"), SEARCH);
        for (boolean leftFirst : new boolean[]{true, false}) try (Cloud cloud = new Cloud()) {
            Store a = new Store(), b = new Store();
            WebDavEngine ea = plainEngine(temp.newFolder(), cloud, a, "a"), eb = plainEngine(temp.newFolder(), cloud, b, "b");
            keys.forEach((key, module) -> a.put(key, module, "base", 0));
            assertSynced(ea.run(selected, NONE)); assertSynced(eb.run(selected, NONE));
            keys.forEach((key, module) -> { a.put(key, module, "left", 0); b.put(key, module, "right", 0); });
            WebDavEngine first = leftFirst ? ea : eb, second = leftFirst ? eb : ea;
            assertSynced(first.run(selected, NONE)); assertSynced(second.run(selected, NONE));
            assertSynced(first.run(selected, NONE));
            WebDavProtocolState state = cloud.state(false);
            for (String key : keys.keySet()) {
                // SHA-256("left") starts with 36; SHA-256("right") with 27.
                assertEquals(key, "left", a.value(key)); assertEquals(key, "left", b.value(key));
                assertEquals(key, 2, state.entries.get(key).versions.size());
            }
            assertIdle(second, selected, cloud, leftFirst ? b : a);
        }
    }

    @Test public void bothWirePackagesReadAsSettingsAndOnlyEditedAliasUsesSharedSpiderLabel() throws Exception {
        // Exact compatibility list, independent of the production owner mapping.
        String[] names = {
                "ai_ad_detection", "ai_config", "ai_recommendation", "ai_title_extraction",
                "audio_config", "auto_skip_intro_outro", "builtin_hls_rule_overrides", "custom_aspect_height",
                "custom_aspect_width", "detail_interaction_mode", "detail_open_mode", "detail_theme_mode",
                "disabled_default_rule_ids", "disabled_group_rule_ids", "display_mini", "display_progress",
                "display_size", "display_time", "display_title", "display_traffic",
                "episode_history", "following_enabled", "following_notifications", "following_server_import",
                "following_source_probe", "github_proxy", "github_proxy_enabled", "github_proxy_mode",
                "global_history_mode", "history_aggregation_by_tmdb", "interface_failover_mode", "interface_order_vod",
                "personal_recommendation", "playback_overlay_enabled", "player_failure_fallback", "player_osd_media_badge_position",
                "player_osd_media_badges", "player_osd_media_badges_persist", "short_drama_config", "site_names",
                "subtitle_ai_chunk_count", "subtitle_ai_max_concurrency", "theme_mode", "theme_profile_v2_json",
                "theme_profile_v2_last_good", "theme_profile_v2_schema", "tmdb_config", "tmdb_detail_backdrop_slide",
                "tmdb_detail_theme", "tmdb_enabled", "tmdb_model", "touch_optimized",
                "user_ad_rules", "user_group_rules", "web_home_theme_enabled", "web_home_theme_url"
        };
        String name = "theme_mode", key = preferenceKey(name), remoteValue = large("foreign");
        Set<WebDavModule> spiderOnly = Collections.singleton(SPIDER);
        for (WebDavModule wireOwner : Arrays.asList(SPIDER, SETTINGS)) try (Cloud cloud = new Cloud()) {
            Store writer = new Store();
            for (String n : names) {
                assertEquals(n, SETTINGS.id(), Backup.webDavPreferenceOwner(n));
                writer.putPreference(n, SETTINGS, n.equals(name) ? remoteValue : n, 20);
            }
            assertSynced(plainEngine(temp.newFolder(), cloud, writer, "writer").run(SETTINGS_ONLY, NONE));
            if (wireOwner == SETTINGS) relabelPlainFixture(cloud, SPIDER, SETTINGS);
            WebDavJsonMaster original = cloud.master(false);
            assertEquals(1, original.packages.size());
            WebDavProtocolState.Entry originalEntry = original.state.entries.get(key);
            assertEquals(wireOwner, originalEntry.module);
            WebDavProtocolState.Version originalVersion = originalEntry.versions.get(0);
            assertNull(originalVersion.inline);
            assertPlainPackageMember(cloud, original, wireOwner, originalVersion, preferencePayload(name, remoteValue));
            String manifest = "/test/dottyback-plain-v3", zip = "/test/" + originalVersion.object;
            byte[] originalManifest = cloud.content.get(manifest).clone(), originalZip = cloud.content.get(zip).clone();
            int deletes = cloud.packageDeletes;

            Store skipped = new Store(), current = new Store();
            assertIdle(plainEngine(temp.newFolder(), cloud, skipped, "spider-only"), spiderOnly, cloud, skipped);
            assertTrue(skipped.items.isEmpty());
            WebDavEngine reader = plainEngine(temp.newFolder(), cloud, current, "settings-only");
            WebDavRunResult read = reader.run(SETTINGS_ONLY, NONE);
            assertSynced(read);
            assertEquals(names.length, read.downloaded);
            assertEquals(0, cloud.puts); assertEquals(0, cloud.moves); assertEquals(deletes, cloud.packageDeletes);
            assertArrayEquals(originalManifest, cloud.content.get(manifest));
            assertArrayEquals(originalZip, cloud.content.get(zip));
            for (String n : names) {
                WebDavItem item = current.items.get(preferenceKey(n));
                assertNotNull(n, item); assertEquals(n, SETTINGS, item.module);
                assertEquals(n, n.equals(name) ? remoteValue : n, preferenceValue(item));
            }
            assertIdle(reader, SETTINGS_ONLY, cloud, current);

            for (String value : Arrays.asList("local", large("local"))) {
                current.putPreference(name, SETTINGS, value, 0);
                assertSynced(reader.run(SETTINGS_ONLY, NONE));
                WebDavJsonMaster master = cloud.master(false);
                WebDavProtocolState.Entry entry = master.state.entries.get(key);
                assertEquals(SPIDER, entry.module); assertEquals(1, entry.versions.size());
                for (String untouched : names) if (!untouched.equals(name))
                    assertEquals(untouched, wireOwner, master.state.entries.get(preferenceKey(untouched)).module);
                WebDavProtocolState.Version version = entry.versions.get(0);
                if (value.equals("local")) assertArrayEquals(preferencePayload(name, value), version.inline);
                else {
                    assertNull(version.inline);
                    assertPlainPackageMember(cloud, master, SPIDER, version, preferencePayload(name, value));
                }
            }
            Store empty = new Store();
            assertSynced(plainEngine(temp.newFolder(), cloud, empty, "read-back").run(SETTINGS_ONLY, NONE));
            assertEquals(large("local"), preferenceValue(empty.items.get(key)));
            assertEquals(SETTINGS, empty.items.get(key).module);
        }
    }

    @Test public void concurrentForkAliasEditRepacksLosingMemberWithoutChangingOtherForeignZipReference() throws Exception {
        String name = "theme_mode", other = "theme_profile_v2_json";
        String key = preferenceKey(name), otherKey = preferenceKey(other);
        String legacy = large("legacy"), unchanged = large("unchanged"), competing = large("competing");
        try (Cloud cloud = new Cloud()) {
            Store old = new Store(); old.putPreference(name, SETTINGS, legacy, 20); old.putPreference(other, SETTINGS, unchanged, 20);
            assertSynced(plainEngine(temp.newFolder(), cloud, old, "old").run(SETTINGS_ONLY, NONE));
            relabelPlainFixture(cloud, SPIDER, SETTINGS);
            WebDavJsonMaster foreign = cloud.master(false);
            WebDavProtocolState.Version retained = foreign.state.entries.get(key).versions.get(0);
            WebDavProtocolState.Version untouched = foreign.state.entries.get(otherKey).versions.get(0);
            assertEquals(retained.object, untouched.object);
            WebDavJsonMaster.PackageInfo originalPackage = foreign.packages.get(retained.object);
            assertEquals(2, originalPackage.members.size());
            assertPlainPackageMember(cloud, foreign, SETTINGS, retained, preferencePayload(name, legacy));
            byte[] originalZip = cloud.content.get("/test/" + retained.object).clone();

            Store editor = new Store(); editor.putPreference(name, SETTINGS, competing, 30);
            WebDavEngine editEngine = plainEngine(temp.newFolder(), cloud, editor, "editor");
            assertSynced(editEngine.run(SETTINGS_ONLY, NONE));
            WebDavJsonMaster migrated = cloud.master(false);
            WebDavProtocolState.Entry edited = migrated.state.entries.get(key);
            assertEquals(SPIDER, edited.module); assertEquals(2, edited.versions.size());
            WebDavProtocolState.Version loser = edited.versions.get(0).modifiedAt == 20 ? edited.versions.get(0) : edited.versions.get(1);
            WebDavProtocolState.Version winner = loser == edited.versions.get(0) ? edited.versions.get(1) : edited.versions.get(0);
            assertNotEquals(retained.id, loser.id); assertNotEquals(retained.object, loser.object);
            assertEquals(retained.modifiedAt, loser.modifiedAt); assertEquals(retained.clock, loser.clock);
            assertEquals(retained.size, loser.size); assertArrayEquals(retained.hash, loser.hash);
            assertPlainPackageMember(cloud, migrated, SPIDER, loser, preferencePayload(name, legacy));
            assertEquals(30, winner.modifiedAt);
            assertFalse(WebDavProtocolState.dominates(retained.clock, winner.clock));
            assertFalse(WebDavProtocolState.dominates(winner.clock, retained.clock));
            assertPlainPackageMember(cloud, migrated, SPIDER, winner, preferencePayload(name, competing));

            WebDavProtocolState.Entry otherEntry = migrated.state.entries.get(otherKey);
            assertEquals(SETTINGS, otherEntry.module); assertEquals(1, otherEntry.versions.size());
            WebDavProtocolState.Version stillBound = otherEntry.versions.get(0);
            assertEquals(untouched.id, stillBound.id); assertEquals(untouched.object, stillBound.object);
            assertEquals(originalPackage.members, migrated.packages.get(stillBound.object).members);
            assertArrayEquals(originalZip, cloud.content.get("/test/" + stillBound.object));
            assertPlainPackageMember(cloud, migrated, SETTINGS, stillBound, preferencePayload(other, unchanged));
            Store fresh = new Store();
            WebDavEngine readEngine = plainEngine(temp.newFolder(), cloud, fresh, "reader");
            assertSynced(readEngine.run(SETTINGS_ONLY, NONE));
            assertEquals(competing, preferenceValue(fresh.items.get(key))); assertEquals(unchanged, preferenceValue(fresh.items.get(otherKey)));
            assertEquals(SETTINGS, fresh.items.get(key).module); assertEquals(SETTINGS, fresh.items.get(otherKey).module);

            String followUp = large("follow-up");
            editor.putPreference(name, SETTINGS, followUp, 0);
            assertSynced(editEngine.run(SETTINGS_ONLY, NONE));
            WebDavProtocolState finalState = cloud.state(false);
            WebDavProtocolState.Entry latest = finalState.entries.get(key);
            assertEquals(SPIDER, latest.module); assertEquals(1, latest.versions.size());
            WebDavProtocolState.Version version = latest.versions.get(0);
            assertTrue(WebDavProtocolState.dominates(version.clock, retained.clock));
            assertTrue(WebDavProtocolState.dominates(version.clock, winner.clock));
            WebDavProtocolState.Entry sibling = finalState.entries.get(otherKey);
            assertEquals(SETTINGS, sibling.module); assertEquals(1, sibling.versions.size());
            WebDavProtocolState.Version siblingVersion = sibling.versions.get(0);
            assertEquals(untouched.id, siblingVersion.id); assertEquals(untouched.object, siblingVersion.object);
            assertEquals(untouched.clock, siblingVersion.clock);
            assertArrayEquals(originalZip, cloud.content.get("/test/" + siblingVersion.object));
            assertSynced(readEngine.run(SETTINGS_ONLY, NONE));
            assertEquals(followUp, preferenceValue(fresh.items.get(key)));
            assertEquals(unchanged, preferenceValue(fresh.items.get(otherKey)));
        }
    }

    private void assertPlainPackageMember(Cloud cloud, WebDavJsonMaster master, WebDavModule owner,
                                          WebDavProtocolState.Version version, byte[] expected) throws Exception {
        WebDavJsonMaster.PackageInfo info = master.packages.get(version.object);
        assertNotNull(info); assertEquals(owner, info.module); assertTrue(info.members.contains(version.id));
        File zip = temp.newFile(); java.nio.file.Files.write(zip.toPath(), cloud.content.get("/test/" + info.id));
        Map<String, File> files = WebDavBundleCodec.unpack(zip, info.members, temp.newFolder(),
                WebDavProtocolState.MAX_FILE, WebDavProtocolState.MAX_CAPTURE, () -> {});
        assertArrayEquals(expected, java.nio.file.Files.readAllBytes(files.get(version.id).toPath()));
    }

    private static void relabelPlainFixture(Cloud cloud, WebDavModule from, WebDavModule to) throws Exception {
        // Only the manifest records these labels; the actual ZIP and member IDs stay intact.
        WebDavJsonMaster master = cloud.master(false);
        master.state.entries.replaceAll((key, entry) -> {
            assertEquals(from, entry.module);
            return new WebDavProtocolState.Entry(to, entry.versions);
        });
        master.packages.replaceAll((id, p) -> {
            assertEquals(from, p.module);
            return new WebDavJsonMaster.PackageInfo(id, to, p.hash, p.size, p.members);
        });
        cloud.put("/test/dottyback-plain-v3", WebDavJsonMasterCodec.encode(master, () -> {}));
    }

    @Test public void unlistedPreferenceOwnerChangesAreRejectedWithoutWrites() throws Exception {
        for (String name : Arrays.asList("wall", "theme_mode_preview")) try (Cloud cloud = new Cloud()) {
            WebDavModule local = name.equals("wall") ? SETTINGS : SPIDER, foreign = local == SETTINGS ? SPIDER : SETTINGS;
            assertEquals(local.id(), Backup.webDavPreferenceOwner(name));
            Store writer = new Store(), reader = new Store();
            writer.putPreference(name, local, "remote", 20);
            assertSynced(plainEngine(temp.newFolder(), cloud, writer, "writer").run(Collections.singleton(local), NONE));
            relabelPlainFixture(cloud, local, foreign);
            reader.putPreference(name, local, "local", 30);
            WebDavEngine engine = plainEngine(temp.newFolder(), cloud, reader, "reader");
            String manifest = "/test/dottyback-plain-v3";
            byte[] original = cloud.content.get(manifest).clone();
            int deletes = cloud.packageDeletes;
            cloud.resetCounts();
            WebDavDiagnostic diagnostic = assertThrows(WebDavDiagnostic.Failure.class,
                    () -> engine.run(Collections.singleton(local), NONE)).diagnostic;
            assertEquals(WebDavDiagnostic.Stage.PREPARE_SYNC, diagnostic.stage);
            assertEquals(WebDavDiagnostic.Reason.MODULE_OWNERSHIP, diagnostic.reason);
            assertEquals(0, cloud.puts); assertEquals(0, cloud.moves); assertEquals(deletes, cloud.packageDeletes);
            assertEquals(0, reader.applies); assertArrayEquals(original, cloud.content.get(manifest));
            assertEquals("local", preferenceValue(reader.items.get(preferenceKey(name))));
        }
    }

    @Test public void publishedButUnacknowledgedWebHomeVersionsConverge() throws Exception {
        for (boolean firstPublish : new boolean[]{true, false}) try (Cloud cloud = new Cloud()) {
            Store local = new Store(); File directory = temp.newFolder(); String actor = UUID.randomUUID().toString();
            WebDavEngine engine = engine(directory, cloud, local, actor);
            local.put(CACHE, WEB_HOME, "A", 1);
            if (!firstPublish) assertTrue(engine.run(WEB_HOME_ONLY, NONE).success);
            local.put(CACHE, WEB_HOME, firstPublish ? "A" : "B", 2);
            cloud.afterPublish = engine::cancel;
            assertThrows(Exception.class, () -> engine.run(WEB_HOME_ONLY, NONE));

            local.put(CACHE, WEB_HOME, "C", 3);
            WebDavEngine retry = engine(directory, cloud, local, actor);
            WebDavRunResult result = retry.run(WEB_HOME_ONLY, NONE);
            assertTrue("firstPublish=" + firstPublish + ": " + result.message, result.success);
            assertTrue(result.conflicts.toString(), result.conflicts.isEmpty());
            assertEquals("C", local.value(CACHE));
            WebDavRunResult repeat = retry.run(WEB_HOME_ONLY, NONE);
            assertTrue(repeat.success); assertTrue(repeat.conflicts.isEmpty());
            assertEquals(0, repeat.uploaded); assertEquals(0, repeat.downloaded); assertEquals(0, repeat.deleted);
        }
    }

    @Test public void interruptedHigherTimePublishIsSupersededBySameActorUnknownTimeEditOrRevert() throws Exception {
        for (String prior : Arrays.asList("", "A", "C")) try (Cloud cloud = new Cloud()) {
            Store local = new Store(); File directory = temp.newFolder();
            WebDavEngine first = plainEngine(directory, cloud, local, "writer");
            if (!prior.isEmpty()) {
                local.put(PREF, SETTINGS, prior, 0);
                assertSynced(first.run(SETTINGS_ONLY, NONE));
            }
            local.put(PREF, SETTINGS, "B", 200);
            cloud.afterPublish = first::cancel;
            assertThrows(IOException.class, () -> first.run(SETTINGS_ONLY, NONE));
            WebDavProtocolState.Version interrupted = cloud.state(false).entries.get(PREF).versions.get(0);
            assertArrayEquals("B".getBytes(StandardCharsets.UTF_8), interrupted.inline);
            assertEquals(200, interrupted.modifiedAt);

            local.put(PREF, SETTINGS, "A", 0);
            WebDavEngine retry = plainEngine(directory, cloud, local, "writer");
            assertSynced(retry.run(SETTINGS_ONLY, NONE));
            assertEquals("A", local.value(PREF));
            List<WebDavProtocolState.Version> versions = cloud.state(false).entries.get(PREF).versions;
            assertEquals(1, versions.size());
            WebDavProtocolState.Version latest = versions.get(0);
            assertArrayEquals("A".getBytes(StandardCharsets.UTF_8), latest.inline); assertEquals(0, latest.modifiedAt);
            assertTrue(WebDavProtocolState.dominates(latest.clock, interrupted.clock));
            assertIdle(retry, SETTINGS_ONLY, cloud, local);
        }
    }

    @Test public void moreThanVariantLimitPeersWritingIdenticalUnknownTimeBytesConvergeWithoutChurn() throws Exception {
        try (Cloud cloud = new Cloud()) {
            Store seed = new Store(); seed.put(PREF, SETTINGS, "base", 0);
            WebDavEngine observer = plainEngine(temp.newFolder(), cloud, seed, "seed");
            assertSynced(observer.run(SETTINGS_ONLY, NONE));
            int count = WebDavProtocolState.MAX_VARIANTS + 1;
            Store[] peers = new Store[count]; WebDavEngine[] writers = new WebDavEngine[count];
            for (int i = 0; i < count; i++) {
                peers[i] = new Store(); writers[i] = plainEngine(temp.newFolder(), cloud, peers[i], "writer-" + i);
                assertSynced(writers[i].run(SETTINGS_ONLY, NONE));
                assertEquals("base", peers[i].value(PREF));
                peers[i].put(PREF, SETTINGS, "same", 0);
            }
            for (WebDavEngine writer : writers) assertSynced(writer.run(SETTINGS_ONLY, NONE));
            List<WebDavProtocolState.Version> versions = cloud.state(false).entries.get(PREF).versions;
            assertFalse(versions.isEmpty()); assertTrue(versions.size() <= WebDavProtocolState.MAX_VARIANTS);
            for (WebDavProtocolState.Version v : versions) {
                assertEquals(0, v.modifiedAt); assertArrayEquals("same".getBytes(StandardCharsets.UTF_8), v.inline);
            }
            assertSynced(observer.run(SETTINGS_ONLY, NONE)); assertEquals("same", seed.value(PREF));
            for (int i = 0; i < count; i++) {
                assertIdle(writers[i], SETTINGS_ONLY, cloud, peers[i]); assertEquals("same", peers[i].value(PREF));
            }
            assertIdle(observer, SETTINGS_ONLY, cloud, seed);
        }
    }

    @Test public void conditionalIndex201ConfirmsUpdateThenRepeatsWithoutTransfers() throws Exception {
        try (Cloud cloud = new Cloud()) {
            Store local = new Store();
            WebDavEngine engine = engine(cloud, local);
            local.put(CACHE, WEB_HOME, "A", 1);
            assertTrue(engine.run(WEB_HOME_ONLY, NONE).success);
            cloud.conditionalIndex201 = true;
            local.put(CACHE, WEB_HOME, "B", 2);
            WebDavRunResult update = engine.run(WEB_HOME_ONLY, NONE);
            assertTrue(update.message, update.success);
            assertEquals(1, update.uploaded);
            assertEquals(1, cloud.createdIndexUpdates);
            assertEquals(1, cloud.indexReadbacks);
            WebDavRunResult repeat = engine.run(WEB_HOME_ONLY, NONE);
            assertTrue(repeat.message, repeat.success);
            assertTrue(repeat.conflicts.isEmpty());
            assertEquals(0, repeat.uploaded); assertEquals(0, repeat.downloaded); assertEquals(0, repeat.deleted);
            assertEquals(1, cloud.createdIndexUpdates);
        }
    }

    @Test public void conditionalIndex201CannotAcknowledgeMismatchedOrMissingReadback() throws Exception {
        for (String mode : new String[]{"mismatch", "missing-index"}) assertRejected201Readback(mode);
    }

    @Test public void conditionalIndex201CannotAcknowledgeWeakOrMissingReadbackEtag() throws Exception {
        for (String mode : new String[]{"weak-etag", "missing-etag"}) assertRejected201Readback(mode);
    }

    private void assertRejected201Readback(String mode) throws Exception {
        try (Cloud cloud = new Cloud()) {
            Store local = new Store();
            File directory = temp.newFolder(); String actor = UUID.randomUUID().toString();
            WebDavEngine engine = engine(directory, cloud, local, actor);
            local.put(CACHE, WEB_HOME, "A", 1);
            assertTrue(engine.run(WEB_HOME_ONLY, NONE).success);
            int applies = local.applies;
            cloud.conditionalIndex201 = true;
            cloud.readbackMode = mode;
            local.put(CACHE, WEB_HOME, "B", 2);
            assertThrows(mode, Exception.class, () -> engine.run(WEB_HOME_ONLY, NONE));
            assertTrue(mode, cloud.createdIndexUpdates > 0);
            assertTrue(mode + " must reach final readback", cloud.indexReadbacks > 0);
            assertEquals(mode + " must not apply or acknowledge", applies, local.applies);
            assertEquals("B", local.value(CACHE));
            cloud.readbackMode = null;
            local.put(CACHE, WEB_HOME, "C", 3);
            WebDavRunResult retry = engine(directory, cloud, local, actor).run(WEB_HOME_ONLY, NONE);
            assertTrue(mode + ": " + retry.message, retry.success);
            assertTrue(mode, retry.conflicts.isEmpty());
            assertEquals("C", local.value(CACHE));
        }
    }

    @Test public void retryUsesFreshIndexAndTamperCannotPartiallyApply() throws Exception {
        try (Cloud cloud = new Cloud()) {
            Store a = new Store(), b = new Store();
            WebDavEngine ea = engine(cloud, a), eb = engine(cloud, b);
            a.put(PREF, SETTINGS, "one", 1);
            a.put(PREF + "-second", SETTINGS, large("two"), 1);
            ea.run(SETTINGS_ONLY, NONE);
            cloud.resetCounts(); cloud.failNextUpdate = true;
            a.put(PREF, SETTINGS, "three", 2);
            WebDavRunResult retryResult = ea.run(SETTINGS_ONLY, NONE);
            assertTrue(retryResult.success); assertTransfers(retryResult, cloud, 1, 3, 0, 0);
            assertEquals(1, cloud.rejected);
            cloud.tamperObjects = true;
            assertThrows(Exception.class, () -> eb.run(SETTINGS_ONLY, NONE));
            assertTrue(b.items.isEmpty());
            assertEquals(0, b.applies);
        }
    }

    @Test public void knownTimeFileWinsOverConcurrentUnknownTimeFileWithHigherDigest() throws Exception {
        String key = "file/test";
        File known = temp.newFile(), unknown = temp.newFile();
        byte[] right = "right".getBytes(StandardCharsets.UTF_8), left = "left".getBytes(StandardCharsets.UTF_8);
        java.nio.file.Files.write(known.toPath(), right); java.nio.file.Files.write(unknown.toPath(), left);
        try (Cloud cloud = new Cloud()) {
            Store a = new Store(), b = new Store(), empty = new Store();
            WebDavEngine ea = plainEngine(temp.newFolder(), cloud, a, "known"), eb = plainEngine(temp.newFolder(), cloud, b, "unknown");
            a.items.put(key, new WebDavItem(key, SETTINGS, known, 1, a.binding));
            b.items.put(key, new WebDavItem(key, SETTINGS, unknown, 0, b.binding));
            assertSynced(ea.run(SETTINGS_ONLY, NONE)); assertSynced(eb.run(SETTINGS_ONLY, NONE));
            assertArrayEquals(right, java.nio.file.Files.readAllBytes(b.items.get(key).file.toPath()));
            WebDavJsonMaster master = cloud.master(false);
            List<WebDavProtocolState.Version> versions = master.state.entries.get(key).versions;
            assertEquals(2, versions.size());
            for (WebDavProtocolState.Version version : versions) {
                assertTrue(version.file); assertTrue(master.packages.get(version.object).members.contains(version.id));
                assertTrue(cloud.content.containsKey("/test/" + version.object));
            }
            assertSynced(plainEngine(temp.newFolder(), cloud, empty, "empty").run(SETTINGS_ONLY, NONE));
            assertArrayEquals(right, java.nio.file.Files.readAllBytes(empty.items.get(key).file.toPath()));
            assertIdle(eb, SETTINGS_ONLY, cloud, b);
        }
    }

    @Test public void recreatedFileSupersedesOnlyObservedDeletionInEitherArrivalOrder() throws Exception {
        String key = "file/test";
        File base = temp.newFile(), offline = temp.newFile(), recreated = temp.newFile();
        java.nio.file.Files.write(base.toPath(), new byte[]{1});
        java.nio.file.Files.write(offline.toPath(), new byte[]{2});
        java.nio.file.Files.write(recreated.toPath(), new byte[]{3});
        for (boolean bDeletes : new boolean[]{false, true}) for (boolean bFirst : new boolean[]{true, false}) try (Cloud cloud = new Cloud()) {
            Store a = new Store(), b = new Store(), c = new Store();
            WebDavEngine ea = plainEngine(temp.newFolder(), cloud, a, "a"), eb = plainEngine(temp.newFolder(), cloud, b, "b");
            WebDavEngine ec = plainEngine(temp.newFolder(), cloud, c, "c");
            a.items.put(key, new WebDavItem(key, SETTINGS, base, 1, a.binding));
            for (WebDavEngine peer : Arrays.asList(ea, eb, ec)) assertSynced(peer.run(SETTINGS_ONLY, NONE));
            a.items.remove(key);
            assertSynced(ea.run(SETTINGS_ONLY, NONE)); assertSynced(ec.run(SETTINGS_ONLY, NONE));
            assertNull(c.items.get(key));
            if (bDeletes) b.items.remove(key);
            else b.items.put(key, new WebDavItem(key, SETTINGS, offline, 100, b.binding));
            c.items.put(key, new WebDavItem(key, SETTINGS, recreated, 200, c.binding));
            assertSynced((bFirst ? eb : ec).run(SETTINGS_ONLY, NONE));
            assertSynced((bFirst ? ec : eb).run(SETTINGS_ONLY, NONE));
            for (WebDavEngine peer : Arrays.asList(ea, eb, ec)) assertSynced(peer.run(SETTINGS_ONLY, NONE));
            for (Store peer : Arrays.asList(a, b, c)) {
                if (bDeletes) assertNull(peer.items.get(key));
                else assertArrayEquals(new byte[]{3}, java.nio.file.Files.readAllBytes(peer.items.get(key).file.toPath()));
            }
            List<WebDavProtocolState.Version> frontier = cloud.state(false).entries.get(key).versions;
            assertEquals(2, frontier.size());
            assertEquals(bDeletes ? 1L : 0L, frontier.stream().filter(WebDavProtocolState.Version::deleted).count());
            assertTrue(frontier.stream().anyMatch(v -> !v.deleted() && v.file && v.modifiedAt == 200));
            assertIdle(ec, SETTINGS_ONLY, cloud, c);
        }
    }

    @Test public void streamingFileRoundTripAndPostApplyRetry() throws Exception {
        try (Cloud cloud = new Cloud()) {
            Store a = new Store(), b = new Store();
            WebDavEngine ea = engine(cloud, a), eb = engine(cloud, b);
            File source = temp.newFile();
            byte[] bytes = new byte[300000];
            new Random(9).nextBytes(bytes);
            java.nio.file.Files.write(source.toPath(), bytes);
            a.items.put("file/test", new WebDavItem("file/test", SETTINGS, source, 1, a.binding));
            assertTrue(ea.run(SETTINGS_ONLY, NONE).success);
            b.skip = true;
            assertFalse(eb.run(SETTINGS_ONLY, NONE).success);
            assertTrue(b.items.isEmpty());
            b.skip = false;
            assertEquals(1, eb.run(SETTINGS_ONLY, NONE).downloaded);
            assertArrayEquals(bytes, java.nio.file.Files.readAllBytes(b.items.get("file/test").file.toPath()));
        }
    }

    @Test public void canceledWrongKeyAndLocalMutationCannotApply() throws Exception {
        try (Cloud cloud = new Cloud()) {
            Store a = new Store(), b = new Store();
            WebDavEngine ea = engine(cloud, a);
            a.put(PREF, SETTINGS, large("secret"), 1);
            ea.run(SETTINGS_ONLY, NONE);
            WebDavEngine wrong = new WebDavEngine(temp.newFolder(), b, cloud.transport(), "wrong".toCharArray(), "peer");
            assertThrows(Exception.class, () -> wrong.run(SETTINGS_ONLY, NONE));
            assertEquals(0, b.applies);
            WebDavEngine eb = engine(cloud, b);
            cloud.onObject = eb::cancel;
            assertThrows(Exception.class, () -> eb.run(SETTINGS_ONLY, NONE));
            assertEquals(0, b.applies);
            cloud.onObject = null;
            b.beforeApply = () -> b.put(PREF, SETTINGS, "concurrent-local", 2);
            assertFalse(engine(cloud, b).run(SETTINGS_ONLY, NONE).success);
            assertEquals("concurrent-local", b.value(PREF));
        }
    }

    @Test public void tombstonesWinConcurrentEditsButCausalRecreationWinsEvenAtUnknownTime() throws Exception {
        Set<WebDavModule> selected = EnumSet.of(HISTORY, KEEP, SETTINGS);
        Map<String, WebDavModule> keys = new TreeMap<>();
        keys.put(REC, HISTORY); keys.put("db/keep/a", KEEP); keys.put(PREF, SETTINGS);
        try (Cloud cloud = new Cloud()) {
            Store a = new Store(), b = new Store();
            WebDavEngine ea = engine(cloud, a), eb = engine(cloud, b);
            keys.forEach((key, module) -> a.put(key, module, "base", 1));
            assertSynced(ea.run(selected, NONE)); assertSynced(eb.run(selected, NONE));
            for (String key : keys.keySet()) a.items.remove(key);
            keys.forEach((key, module) -> b.put(key, module, "concurrent", Long.MAX_VALUE));
            assertSynced(ea.run(selected, NONE)); assertSynced(eb.run(selected, NONE));
            WebDavProtocolState deleted = cloud.state(true);
            for (String key : keys.keySet()) {
                assertNull(key, b.value(key));
                List<WebDavProtocolState.Version> versions = deleted.entries.get(key).versions;
                assertEquals(key, key.equals(PREF) ? 2 : 1, versions.size());
                assertEquals(key, 1L, versions.stream().filter(WebDavProtocolState.Version::deleted).count());
            }
            assertIdle(eb, selected, cloud, b);
            keys.forEach((key, module) -> b.put(key, module, "explicit-recreation", 0));
            assertSynced(eb.run(selected, NONE)); assertSynced(ea.run(selected, NONE));
            WebDavProtocolState recreated = cloud.state(true);
            for (String key : keys.keySet()) {
                assertEquals(key, "explicit-recreation", a.value(key));
                assertEquals(key, 1, recreated.entries.get(key).versions.size());
                assertFalse(key, recreated.entries.get(key).versions.get(0).deleted());
            }
        }
    }

    @Test public void missingCloudIsNotNetworkAndConfirmedRebuildPreservesLocalData() throws Exception {
        for (boolean encrypted : new boolean[]{false, true}) try (Cloud cloud = new Cloud()) {
            File directory = temp.newFolder(); Store local = new Store();
            local.put(PREF, SETTINGS, "retained", 1);
            WebDavEngine engine = modeEngine(directory, cloud, local, "recovery", encrypted);
            assertTrue(engine.run(SETTINGS_ONLY, NONE).success);
            long generation = cloud.state(encrypted).generation;
            cloud.content.clear(); cloud.resetCounts();
            Exception missing = assertThrows(Exception.class, () -> engine.run(SETTINGS_ONLY, NONE));
            assertEquals("missing_index", WebDavRuntimePolicy.errorCode(missing));
            assertEquals(0, cloud.puts); assertEquals("retained", local.value(PREF));
            WebDavRunResult rebuilt = engine.rebuild(SETTINGS_ONLY);
            assertTrue(rebuilt.success); assertEquals(1, rebuilt.uploaded);
            assertEquals(0, rebuilt.downloaded); assertEquals(0, rebuilt.deleted);
            assertTrue(cloud.state(encrypted).generation > generation);
            assertEquals("retained", local.value(PREF)); cloud.resetCounts();
            assertTrue(modeEngine(directory, cloud, local, "recovery", encrypted).run(SETTINGS_ONLY, NONE).success);
            assertEquals(0, cloud.puts);
        }
    }

    @Test public void missingIndexRequiresSameEngineSelectionAndConsumesPermitInBothModes() throws Exception {
        for (boolean encrypted : new boolean[]{false, true}) try (Recovery r = new Recovery(encrypted)) {
            assertEquals("refresh", WebDavRuntimePolicy.errorCode(assertThrows(Exception.class,
                    () -> r.engine.rebuild(SETTINGS_ONLY))));
            r.detectMissing();
            WebDavEngine fresh = modeEngine(r.directory, r.cloud, r.local, "recovery", encrypted);
            assertEquals("refresh", WebDavRuntimePolicy.errorCode(assertThrows(Exception.class,
                    () -> fresh.rebuild(SETTINGS_ONLY))));
            assertEquals("refresh", WebDavRuntimePolicy.errorCode(assertThrows(Exception.class,
                    () -> r.engine.rebuild(HISTORY_ONLY))));
            assertEquals("refresh", WebDavRuntimePolicy.errorCode(assertThrows(Exception.class,
                    () -> r.engine.rebuild(SETTINGS_ONLY))));
            r.assertPreserved();
            assertEquals(0, r.cloud.puts); assertEquals(0, r.cloud.moves);
            assertTrue(r.cloud.content.isEmpty()); assertEquals("retained", r.local.value(PREF));
        }
    }

    @Test public void failedRebuildPreservesJournalAndConsumesPermitInBothModes() throws Exception {
        for (boolean encrypted : new boolean[]{false, true}) for (String failure : new String[]{"http", "verification", "cancelled"})
            try (Recovery r = new Recovery(encrypted)) {
                r.detectMissing();
                if (failure.equals("http")) r.cloud.failNextPut = true;
                if (failure.equals("verification")) r.cloud.tamperTemporary = true;
                if (failure.equals("cancelled")) r.local.beforeCapture = r.engine::cancel;
                Exception error = assertThrows(Exception.class, () -> r.engine.rebuild(SETTINGS_ONLY));
                assertEquals(failure, WebDavRuntimePolicy.errorCode(error));
                r.assertPreserved(); assertEquals("retained", r.local.value(PREF));
                assertNull(r.cloud.content.get(r.manifest));
                int puts = r.cloud.puts, moves = r.cloud.moves;
                assertEquals("refresh", WebDavRuntimePolicy.errorCode(assertThrows(Exception.class,
                        () -> r.engine.rebuild(SETTINGS_ONLY))));
                assertEquals(puts, r.cloud.puts); assertEquals(moves, r.cloud.moves);
                r.local.beforeCapture = null;
                WebDavEngine restarted = modeEngine(r.directory, r.cloud, r.local, "recovery", encrypted);
                assertEquals("missing_index", WebDavRuntimePolicy.errorCode(assertThrows(Exception.class,
                        () -> restarted.run(SETTINGS_ONLY, NONE))));
                r.assertPreserved();
                assertEquals(puts, r.cloud.puts); assertEquals(moves, r.cloud.moves);
            }
    }

    @Test public void reappearingManifestAndPublicationRacesNeverOverwriteWriterInBothModes() throws Exception {
        for (boolean encrypted : new boolean[]{false, true}) for (String moment : new String[]{"before", "publish", "confirmation"})
            try (Recovery r = new Recovery(encrypted)) {
                r.detectMissing();
                Runnable writer = () -> r.cloud.put(r.manifest, r.remote.clone());
                if (moment.equals("before")) writer.run();
                if (moment.equals("publish")) r.cloud.beforeMove = writer;
                if (moment.equals("confirmation")) r.cloud.afterPublish = writer;
                assertEquals("refresh", WebDavRuntimePolicy.errorCode(assertThrows(Exception.class,
                        () -> r.engine.rebuild(SETTINGS_ONLY))));
                r.assertPreserved(); assertEquals("retained", r.local.value(PREF));
                assertArrayEquals(r.remote, r.cloud.content.get(r.manifest));
                assertEquals(moment.equals("before") ? 0 : 1, r.cloud.puts);
                assertEquals(moment.equals("confirmation") ? 1 : 0, r.cloud.moves);
                int puts = r.cloud.puts;
                assertThrows(Exception.class, () -> r.engine.rebuild(SETTINGS_ONLY));
                assertEquals(puts, r.cloud.puts);
            }
    }

    @Test public void changedJournalInvalidatesRecoveryPermitInBothModes() throws Exception {
        for (boolean encrypted : new boolean[]{false, true}) try (Recovery r = new Recovery(encrypted)) {
            r.detectMissing();
            r.cloud.put(r.manifest, r.remote.clone());
            r.local.put(PREF, SETTINGS, "new baseline", 2);
            assertTrue(modeEngine(r.directory, r.cloud, r.local, "recovery", encrypted).run(SETTINGS_ONLY, NONE).success);
            byte[] newerJournal = journalBytes(r.directory);
            assertFalse(Arrays.equals(r.saved, newerJournal));
            r.cloud.content.clear(); r.cloud.resetCounts(); r.local.applies = 0;
            assertEquals("refresh", WebDavRuntimePolicy.errorCode(assertThrows(Exception.class,
                    () -> r.engine.rebuild(SETTINGS_ONLY))));
            assertArrayEquals(newerJournal, journalBytes(r.directory));
            assertEquals("new baseline", r.local.value(PREF));
            assertEquals(0, r.local.applies); assertEquals(0, r.cloud.puts);
            assertTrue(r.cloud.content.isEmpty());
        }
    }

    @Test public void rebuildOnlySelectedSnapshotWithNewActorAndNoDeletesInBothModes() throws Exception {
        for (boolean encrypted : new boolean[]{false, true}) for (boolean empty : new boolean[]{false, true})
            try (Recovery r = new Recovery(encrypted)) {
                WebDavProtocolState prior = r.cloud.state(encrypted);
                Set<String> oldActors = prior.entries.get(PREF).versions.get(0).clock.keySet();
                r.local.put(REC, HISTORY, "unselected history", 2);
                if (empty) r.local.items.remove(PREF);
                r.detectMissing();
                WebDavRunResult rebuilt = r.engine.rebuild(SETTINGS_ONLY);
                assertTrue(rebuilt.message, rebuilt.success);
                assertEquals(empty ? 0 : 1, rebuilt.uploaded);
                assertEquals(0, rebuilt.downloaded); assertEquals(0, rebuilt.deleted);
                assertEquals("unselected history", r.local.value(REC));
                assertEquals(empty ? null : "retained", r.local.value(PREF));
                WebDavProtocolState recovered = r.cloud.state(encrypted);
                assertEquals(prior.generation + 1, recovered.generation);
                assertEquals(empty ? Collections.emptySet() : Collections.singleton(PREF), recovered.entries.keySet());
                if (!empty) {
                    WebDavProtocolState.Version version = recovered.entries.get(PREF).versions.get(0);
                    assertFalse(version.deleted());
                    assertEquals("retained", new String(version.inline, StandardCharsets.UTF_8));
                    assertTrue(Collections.disjoint(oldActors, version.clock.keySet()));
                }
                assertFalse(Arrays.equals(r.saved, journalBytes(r.directory)));
                byte[] published = r.cloud.content.get(r.manifest).clone();
                r.cloud.resetCounts();
                assertEquals("refresh", WebDavRuntimePolicy.errorCode(assertThrows(Exception.class,
                        () -> r.engine.rebuild(SETTINGS_ONLY))));
                WebDavRunResult noop = modeEngine(r.directory, r.cloud, r.local, "recovery", encrypted).run(SETTINGS_ONLY, NONE);
                assertTrue(noop.success); assertEquals(0, noop.uploaded); assertEquals(0, noop.downloaded);
                assertEquals(0, noop.deleted); assertEquals(0, r.cloud.puts); assertEquals(0, r.cloud.moves);
                assertArrayEquals(published, r.cloud.content.get(r.manifest));
            }
    }

    @Test public void rebuildWithUnacknowledgedLocalChangePreservesJournalInBothModes() throws Exception {
        List<String> changedJournals = new ArrayList<>();
        for (boolean encrypted : new boolean[]{false, true}) try (Recovery r = new Recovery(encrypted)) {
            r.detectMissing();
            r.cloud.afterPublish = () -> r.local.put(PREF, SETTINGS, "concurrent-local", 2);
            WebDavRunResult rebuilt = r.engine.rebuild(SETTINGS_ONLY);
            assertFalse(rebuilt.success); assertFalse(rebuilt.warnings.isEmpty());
            assertEquals("concurrent-local", r.local.value(PREF)); assertEquals(0, r.local.applies);
            assertEquals("retained", new String(r.cloud.state(encrypted).entries.get(PREF).versions.get(0).inline,
                    StandardCharsets.UTF_8));
            if (!Arrays.equals(r.saved, journalBytes(r.directory))) changedJournals.add(encrypted ? "encrypted" : "plain");
        }
        assertTrue("Unsuccessful rebuild changed persisted journal: " + changedJournals, changedJournals.isEmpty());
    }

    @Test public void rollbackAndChangedSaltNeverGrantRebuildOrReplaceBaseline() throws Exception {
        for (boolean encrypted : new boolean[]{false, true}) try (Recovery r = new Recovery(encrypted)) {
            r.local.put(PREF, SETTINGS, "latest local", 2);
            assertTrue(r.engine.run(SETTINGS_ONLY, NONE).success);
            byte[] baseline = journalBytes(r.directory);
            r.cloud.put(r.manifest, r.remote.clone());
            r.cloud.resetCounts(); r.local.applies = 0;
            Exception rollback = assertThrows(Exception.class, () -> r.engine.run(SETTINGS_ONLY, NONE));
            assertEquals("refresh", WebDavRuntimePolicy.errorCode(rollback));
            assertThrows(Exception.class, () -> r.engine.rebuild(SETTINGS_ONLY));
            assertArrayEquals(baseline, journalBytes(r.directory));
            assertArrayEquals(r.remote, r.cloud.content.get(r.manifest));
            assertEquals(0, r.cloud.puts); assertEquals(0, r.local.applies);
            assertEquals("latest local", r.local.value(PREF));
            if (encrypted) {
                r.cloud.content.clear();
                Store replacement = new Store(); replacement.put(PREF, SETTINGS, "different vault", 3);
                assertTrue(modeEngine(temp.newFolder(), r.cloud, replacement, "other-vault", true).run(SETTINGS_ONLY, NONE).success);
                byte[] differentVault = r.cloud.content.get(r.manifest).clone();
                assertFalse(Arrays.equals(WebDavCrypto.readSalt(new ByteArrayInputStream(r.remote)),
                        WebDavCrypto.readSalt(new ByteArrayInputStream(differentVault))));
                r.cloud.resetCounts();
                Exception changed = assertThrows(Exception.class, () -> r.engine.run(SETTINGS_ONLY, NONE));
                assertEquals("refresh", WebDavRuntimePolicy.errorCode(changed));
                assertThrows(Exception.class, () -> r.engine.rebuild(SETTINGS_ONLY));
                assertArrayEquals(baseline, journalBytes(r.directory));
                assertArrayEquals(differentVault, r.cloud.content.get(r.manifest));
                assertEquals(0, r.cloud.puts); assertEquals(0, r.local.applies);
                assertEquals("latest local", r.local.value(PREF));
            }
        }
    }

    private static byte[] journalBytes(File directory) throws IOException {
        File[] journals = directory.listFiles((dir, name) -> name.startsWith("journal-"));
        assertNotNull(journals); assertEquals(1, journals.length);
        return java.nio.file.Files.readAllBytes(journals[0].toPath());
    }

    private final class Recovery implements AutoCloseable {
        final Cloud cloud;
        final Store local = new Store();
        final File directory;
        final WebDavEngine engine;
        final String manifest;
        final byte[] saved, remote;
        Recovery(boolean encrypted) throws Exception {
            cloud = new Cloud(); directory = temp.newFolder();
            manifest = "/test/dottyback-" + (encrypted ? "encrypted" : "plain") + "-v3";
            local.put(PREF, SETTINGS, "retained", 1);
            engine = modeEngine(directory, cloud, local, "recovery", encrypted);
            assertTrue(engine.run(SETTINGS_ONLY, NONE).success);
            saved = journalBytes(directory); remote = cloud.content.get(manifest).clone();
        }
        void detectMissing() throws Exception {
            cloud.content.clear(); cloud.resetCounts(); local.applies = 0;
            Exception missing = assertThrows(Exception.class, () -> engine.run(SETTINGS_ONLY, NONE));
            assertEquals("missing_index", WebDavRuntimePolicy.errorCode(missing));
            assertEquals(WebDavDiagnostic.Reason.MISSING_INDEX, WebDavDiagnostic.from(missing).reason);
            assertEquals(0, cloud.puts); assertEquals(0, cloud.moves); assertTrue(cloud.content.isEmpty());
            assertPreserved();
        }
        void assertPreserved() throws Exception {
            assertArrayEquals(saved, journalBytes(directory));
            assertEquals(0, local.applies);
        }
        @Override public void close() throws IOException { cloud.close(); }
    }

    @Test public void emptyBindingNeverDeletesAndMissingCloudCannotResetJournal() throws Exception {
        try (Cloud cloud = new Cloud()) {
            Store a = new Store(); a.binding = "";
            WebDavEngine ea = engine(cloud, a);
            a.put(PREF, SETTINGS, "keep", 1); ea.run(SETTINGS_ONLY, NONE);
            a.items.remove(PREF);
            assertEquals(1, ea.run(SETTINGS_ONLY, NONE).downloaded);
            assertEquals("keep", a.value(PREF));
            cloud.content.remove("/test/dottyback-encrypted-v3");
            assertThrows(Exception.class, () -> ea.run(SETTINGS_ONLY, NONE));
        }
    }

    @Test public void canonicalAliasesSyncWithoutSelectingUnrelatedOwnerItems() throws Exception {
        String hash = String.join("", Collections.nCopies(64, "a"));
        String[] keys = {"file/shared/TV/CustomCsp/test", "pref/cache/" + hash, "pref/accounts/" + hash};
        WebDavModule[] owners = {CONFIG, WEB_HOME, LOGIN_STATE};
        WebDavModule[] aliases = {WEB_HOME, SPIDER, SETTINGS};
        for (int i = 0; i < keys.length; i++) try (Cloud cloud = new Cloud()) {
            Store a = new Store(), b = new Store();
            WebDavEngine ea = engine(cloud, a), eb = engine(cloud, b);
            Set<WebDavModule> primary = Collections.singleton(owners[i]), alias = Collections.singleton(aliases[i]);
            a.put(keys[i], owners[i], "shared", 1);
            a.put("ordinary/" + i, owners[i], "isolated", 1);
            assertTrue(ea.run(primary, NONE).success);
            assertTrue(eb.run(alias, NONE).success);
            assertEquals("shared", b.value(keys[i]));
            assertNull(b.value("ordinary/" + i));
            b.put(keys[i], owners[i], "alias-edit", 2);
            assertTrue(eb.run(alias, NONE).success);
            assertTrue(ea.run(primary, NONE).success);
            assertEquals("alias-edit", a.value(keys[i]));
            b.items.remove(keys[i]);
            assertTrue(eb.run(alias, NONE).success);
            assertEquals(1, ea.run(primary, NONE).deleted);
            assertEquals("isolated", a.value("ordinary/" + i));
            assertFalse(WebDavModule.enables(keys[i], HISTORY, EnumSet.allOf(WebDavModule.class)));
        }
    }

    @Test public void restartRetainsEncryptedBaselineAndTamperedJournalFailsClosed() throws Exception {
        try (Cloud cloud = new Cloud()) {
            Store a = new Store();
            File directory = temp.newFolder();
            char[] password = "restart-passphrase".toCharArray();
            WebDavEngine first = new WebDavEngine(directory, a, cloud.transport(), password, "same-device");
            Arrays.fill(password, 'x');
            a.put(PREF, SETTINGS, "journal-secret", 1);
            assertTrue(first.run(SETTINGS_ONLY, NONE).success);
            File[] journals = directory.listFiles((dir, name) -> name.startsWith("journal-"));
            assertEquals(1, journals.length);
            byte[] saved = java.nio.file.Files.readAllBytes(journals[0].toPath());
            assertFalse(new String(saved, StandardCharsets.ISO_8859_1).contains(PREF));
            a.items.remove(PREF);
            WebDavEngine restarted = new WebDavEngine(directory, a, cloud.transport(), "restart-passphrase".toCharArray(), "same-device");
            assertTrue(restarted.run(SETTINGS_ONLY, NONE).success);
            assertNull(a.value(PREF));
            byte[] corrupted = java.nio.file.Files.readAllBytes(journals[0].toPath());
            corrupted[corrupted.length - 1] ^= 1;
            java.nio.file.Files.write(journals[0].toPath(), corrupted);
            assertThrows(Exception.class, () -> restarted.run(SETTINGS_ONLY, NONE));
        }
    }

    @Test public void simultaneousFirstWritersConvergeThroughRealCreateCas() throws Exception {
        try (Cloud cloud = new Cloud()) {
            java.util.concurrent.ExecutorService workers = java.util.concurrent.Executors.newFixedThreadPool(2);
            try {
                Store a = new Store(), b = new Store();
                WebDavEngine ea = engine(cloud, a), eb = engine(cloud, b);
                a.put(PREF, SETTINGS, "a", 1); b.put(PREF + "-other", SETTINGS, "b", 1);
                java.util.concurrent.CountDownLatch gate = new java.util.concurrent.CountDownLatch(1);
                java.util.concurrent.Future<WebDavRunResult> first = workers.submit(() -> { gate.await(); return ea.run(SETTINGS_ONLY, NONE); });
                java.util.concurrent.Future<WebDavRunResult> second = workers.submit(() -> { gate.await(); return eb.run(SETTINGS_ONLY, NONE); });
                gate.countDown();
                assertTrue(first.get(30, java.util.concurrent.TimeUnit.SECONDS).success);
                assertTrue(second.get(30, java.util.concurrent.TimeUnit.SECONDS).success);
                ea.run(SETTINGS_ONLY, NONE); eb.run(SETTINGS_ONLY, NONE);
                assertEquals("b", a.value(PREF + "-other"));
                assertEquals("a", b.value(PREF));
            } finally { workers.shutdownNow(); }
        }
    }

    @Test public void threePeerMergeOrderPreservesNewestEqualValueAndAllDistinctAlternatives() throws Exception {
        String repeated = PREF + "-repeated";
        for (boolean cFirst : new boolean[]{true, false}) try (Cloud cloud = new Cloud()) {
            Store a = new Store(), b = new Store(), c = new Store();
            WebDavEngine ea = plainEngine(temp.newFolder(), cloud, a, "a"), eb = plainEngine(temp.newFolder(), cloud, b, "b");
            WebDavEngine ec = plainEngine(temp.newFolder(), cloud, c, "c");
            for (String key : Arrays.asList(PREF, repeated)) a.put(key, SETTINGS, "base", 1);
            assertSynced(ea.run(SETTINGS_ONLY, NONE)); assertSynced(eb.run(SETTINGS_ONLY, NONE)); assertSynced(ec.run(SETTINGS_ONLY, NONE));
            for (String key : Arrays.asList(PREF, repeated)) {
                a.put(key, SETTINGS, "red", 10); b.put(key, SETTINGS, "blue", 20);
            }
            c.put(PREF, SETTINGS, "green", 30); c.put(repeated, SETTINGS, "red", 30);
            assertSynced(ea.run(SETTINGS_ONLY, NONE));
            assertSynced((cFirst ? ec : eb).run(SETTINGS_ONLY, NONE));
            assertSynced((cFirst ? eb : ec).run(SETTINGS_ONLY, NONE));
            for (WebDavEngine peer : Arrays.asList(ea, eb, ec)) assertSynced(peer.run(SETTINGS_ONLY, NONE));
            for (Store peer : Arrays.asList(a, b, c)) {
                assertEquals("green", peer.value(PREF)); assertEquals("red", peer.value(repeated));
            }
            WebDavProtocolState state = cloud.state(false);
            assertConcurrentValues(state.entries.get(PREF), "green@30", "red@10", "blue@20");
            assertConcurrentValues(state.entries.get(repeated), "red@30", "red@10", "blue@20");
            assertIdle(ea, SETTINGS_ONLY, cloud, a);
        }
    }

    private static void assertConcurrentValues(WebDavProtocolState.Entry entry, String... writes) {
        Set<String> expected = new HashSet<>(Arrays.asList(writes));
        assertEquals(writes.length, entry.versions.size());
        for (WebDavProtocolState.Version v : entry.versions) {
            assertNotNull(v.inline);
            String write = new String(v.inline, StandardCharsets.UTF_8) + "@" + v.modifiedAt;
            assertTrue(write, expected.remove(write));
            for (WebDavProtocolState.Version other : entry.versions) if (v != other) {
                assertFalse(write, v.clock.equals(other.clock));
                assertFalse(write, WebDavProtocolState.dominates(v.clock, other.clock));
            }
        }
        assertTrue(expected.toString(), expected.isEmpty());
    }

    @Test public void freshPeerHoldingArchivedLoserDoesNotPublishWhenApplyIsDeclined() throws Exception {
        try (Cloud cloud = new Cloud()) {
            Store a = new Store(), b = new Store(), fresh = new Store();
            a.put(PREF, SETTINGS, "archived", 10); b.put(PREF, SETTINGS, "winner", 20);
            assertSynced(plainEngine(temp.newFolder(), cloud, a, "a").run(SETTINGS_ONLY, NONE));
            assertSynced(plainEngine(temp.newFolder(), cloud, b, "b").run(SETTINGS_ONLY, NONE));
            assertEquals(2, cloud.state(false).entries.get(PREF).versions.size());
            byte[] master = cloud.content.get("/test/dottyback-plain-v3").clone();
            fresh.put(PREF, SETTINGS, "archived", 10); fresh.skip = true;
            WebDavEngine reader = plainEngine(temp.newFolder(), cloud, fresh, "fresh");
            cloud.resetCounts();
            for (int attempt = 1; attempt <= 2; attempt++) {
                WebDavRunResult declined = reader.run(SETTINGS_ONLY, NONE);
                assertFalse(declined.success); assertTrue(declined.conflicts.isEmpty());
                assertEquals(0, declined.uploaded); assertEquals(0, declined.downloaded);
                assertEquals(attempt, fresh.applies); assertEquals("archived", fresh.value(PREF));
                assertEquals(0, cloud.puts); assertArrayEquals(master, cloud.content.get("/test/dottyback-plain-v3"));
            }
            fresh.skip = false;
            assertSynced(reader.run(SETTINGS_ONLY, NONE));
            assertEquals("winner", fresh.value(PREF)); assertEquals(0, cloud.puts);
        }
    }

    @Test public void declinedWinnerDoesNotRepublishAnAlreadyPublishedRestoreOfEarlierBytes() throws Exception {
        for (boolean sawRed : new boolean[]{true, false}) try (Cloud cloud = new Cloud()) {
            Store a = new Store(), b = new Store(), c = new Store();
            WebDavEngine ea = plainEngine(temp.newFolder(), cloud, a, "a"), eb = plainEngine(temp.newFolder(), cloud, b, "b");
            WebDavEngine ec = plainEngine(temp.newFolder(), cloud, c, "c");
            a.put(PREF, SETTINGS, "base", 1);
            for (WebDavEngine peer : Arrays.asList(ea, eb, ec)) assertSynced(peer.run(SETTINGS_ONLY, NONE));
            a.put(PREF, SETTINGS, "X", 150); b.put(PREF, SETTINGS, "red", 100); c.put(PREF, SETTINGS, "blue", 200);
            assertSynced(ea.run(SETTINGS_ONLY, NONE)); assertSynced(eb.run(SETTINGS_ONLY, NONE));
            if (sawRed) assertSynced(ea.run(SETTINGS_ONLY, NONE));
            assertEquals("X", a.value(PREF));
            assertSynced(ec.run(SETTINGS_ONLY, NONE));
            assertConcurrentValues(cloud.state(false).entries.get(PREF), "X@150", "red@100", "blue@200");
            a.put(PREF, SETTINGS, "red", 90); a.skip = true;
            cloud.resetCounts();
            WebDavRunResult first = ea.run(SETTINGS_ONLY, NONE);
            assertFalse(first.success); assertTrue(first.conflicts.isEmpty());
            assertEquals(1, cloud.puts); assertEquals("red", a.value(PREF)); assertEquals(90, a.items.get(PREF).modifiedAt);
            WebDavProtocolState.Entry entry = cloud.state(false).entries.get(PREF);
            if (sawRed) assertConcurrentValues(entry, "red@90", "blue@200");
            else assertConcurrentValues(entry, "red@100", "red@90", "blue@200");
            byte[] published = cloud.content.get("/test/dottyback-plain-v3").clone();
            int applies = a.applies;
            cloud.resetCounts();
            WebDavRunResult retry = ea.run(SETTINGS_ONLY, NONE);
            assertFalse(retry.success); assertTrue(retry.conflicts.isEmpty()); assertEquals(0, retry.uploaded);
            assertEquals(applies + 1, a.applies); assertEquals("red", a.value(PREF)); assertEquals(0, cloud.puts);
            assertArrayEquals(published, cloud.content.get("/test/dottyback-plain-v3"));
            a.skip = false;
            assertSynced(ea.run(SETTINGS_ONLY, NONE));
            assertEquals("blue", a.value(PREF)); assertEquals(0, cloud.puts);
        }
    }

    @Test public void emptyPeerAppliesWinnerAndStaleChoicesCannotOverrideThirdPeer() throws Exception {
        try (Cloud cloud = new Cloud()) {
            Store a = new Store(), b = new Store(), c = new Store(), empty = new Store();
            WebDavEngine ea = engine(cloud, a), eb = engine(cloud, b), ec = engine(cloud, c);
            File directory = temp.newFolder();
            WebDavEngine ed = engine(directory, cloud, empty, "empty");
            a.put(PREF, SETTINGS, "base", 1);
            assertSynced(ea.run(SETTINGS_ONLY, NONE)); assertSynced(eb.run(SETTINGS_ONLY, NONE)); assertSynced(ec.run(SETTINGS_ONLY, NONE));
            a.put(PREF, SETTINGS, "left", 20); b.put(PREF, SETTINGS, "right", 30); c.put(PREF, SETTINGS, "third", 40);
            assertSynced(ea.run(SETTINGS_ONLY, NONE)); assertSynced(eb.run(SETTINGS_ONLY, NONE));
            cloud.resetCounts();
            assertSynced(ed.run(SETTINGS_ONLY, NONE));
            assertEquals("right", empty.value(PREF)); assertEquals(0, cloud.puts);
            assertEquals(2, cloud.state(true).entries.get(PREF).versions.size());
            assertSynced(ec.run(SETTINGS_ONLY, NONE));

            byte[] journal = journalBytes(directory), master = cloud.content.get("/test/dottyback-encrypted-v3").clone();
            int applies = empty.applies;
            cloud.resetCounts();
            for (WebDavConflict.Choice choice : WebDavConflict.Choice.values()) {
                WebDavRunResult stale = ed.run(SETTINGS_ONLY, Collections.singletonMap(PREF, choice));
                assertFalse(stale.success); assertTrue(stale.conflicts.isEmpty());
                assertEquals(0, cloud.puts); assertEquals(applies, empty.applies); assertEquals("right", empty.value(PREF));
                assertArrayEquals(journal, journalBytes(directory));
                assertArrayEquals(master, cloud.content.get("/test/dottyback-encrypted-v3"));
            }
            assertSynced(ed.run(SETTINGS_ONLY, NONE)); assertEquals("third", empty.value(PREF));
            assertSynced(ea.run(SETTINGS_ONLY, NONE)); assertEquals("third", a.value(PREF));
            assertSynced(eb.run(SETTINGS_ONLY, NONE)); assertEquals("third", b.value(PREF));
            assertIdle(ed, SETTINGS_ONLY, cloud, empty);
        }
    }

    private final javax.crypto.SecretKey replicaKey = generateReplicaKey();

    private static javax.crypto.SecretKey generateReplicaKey() {
        try {
            javax.crypto.KeyGenerator generator = javax.crypto.KeyGenerator.getInstance("AES");
            generator.init(256);
            return generator.generateKey();
        } catch (java.security.GeneralSecurityException error) { throw new AssertionError(error); }
    }

    private WebDavEngine bridgeEngine(File device, Cloud channel, Store store, String name) {
        SyncReplicaStore replicas = new SyncReplicaStore(new File(device, "sync"), () -> replicaKey);
        return new WebDavEngine(new File(device, name), store, channel.plainTransport(), new char[0], "b", replicas);
    }

    @Test public void bridgeSubsetRunPreservesOtherCompleteModulesAndRelaysHistoryDeletes() throws Exception {
        try (Cloud peer = new Cloud(); Cloud dav = new Cloud()) {
            Store source = new Store(), bridge = new Store(), destination = new Store();
            File device = temp.newFolder();
            File root = new File(device, "sync");
            WebDavEngine a = plainEngine(temp.newFolder(), peer, source, "a");
            WebDavEngine bPeer = bridgeEngine(device, peer, bridge, "peer");
            WebDavEngine bDav = bridgeEngine(device, dav, bridge, "dav");
            WebDavEngine c = plainEngine(temp.newFolder(), dav, destination, "c");
            Set<WebDavModule> both = EnumSet.of(SETTINGS, HISTORY);
            source.put(PREF, SETTINGS, "keep-me", 1);
            source.put(REC, HISTORY, "ep1", 100);
            assertSynced(a.run(both, NONE));
            assertSynced(bPeer.run(both, NONE));
            assertSynced(bDav.run(HISTORY_ONLY, NONE));
            SyncReplicaStore store = new SyncReplicaStore(root, () -> replicaKey);
            Set<WebDavModule> completed = store.load(UUID.randomUUID().toString(), () -> {}).complete;
            assertTrue(completed.contains(SETTINGS));
            assertTrue(completed.contains(HISTORY));
            assertSynced(c.run(HISTORY_ONLY, NONE));
            assertEquals("ep1", destination.value(REC));
            String deleteId = UUID.randomUUID().toString();
            source.events.put(deleteId, new WebDavJsonMaster.HistoryDeletion(deleteId, UUID.randomUUID().toString(), 0, "item", REC, "site", "vod", 200));
            source.items.remove(REC);
            assertSynced(a.run(HISTORY_ONLY, NONE));
            assertSynced(bPeer.run(HISTORY_ONLY, NONE));
            assertNull(bridge.value(REC));
            assertTrue(bridge.events.containsKey(deleteId));
            assertSynced(bDav.run(HISTORY_ONLY, NONE));
            assertSynced(c.run(HISTORY_ONLY, NONE));
            assertNull(destination.value(REC));
            assertTrue(destination.events.containsKey(deleteId));
            assertIdle(bDav, HISTORY_ONLY, dav, bridge);
        }
    }

    @Test public void bridgeTamperingOrParallelRunCannotPublish() throws Exception {
        try (Cloud dav = new Cloud()) {
            File device = temp.newFolder();
            File root = new File(device, "sync");
            Store data = new Store();
            data.put(PREF, SETTINGS, "base", 1);
            WebDavEngine b = bridgeEngine(device, dav, data, "dav");
            assertSynced(b.run(SETTINGS_ONLY, NONE));
            SyncReplicaStore replica = new SyncReplicaStore(root, () -> replicaKey);
            long seq = replica.load("", () -> {}).localSeq;
            assertIdle(b, SETTINGS_ONLY, dav, data);
            assertEquals(seq, replica.load("", () -> {}).localSeq);
            data.put(PREF, SETTINGS, "edit", 2);
            SyncCoordinator.exclusive(root, () -> {
                assertThrows(IOException.class, () -> b.run(SETTINGS_ONLY, NONE));
                return null;
            });
            File state = new File(root, "replica.enc");
            byte[] bytes = java.nio.file.Files.readAllBytes(state.toPath());
            assertFalse(new String(bytes, StandardCharsets.ISO_8859_1).contains(PREF));
            bytes[bytes.length - 1] ^= 1;
            java.nio.file.Files.write(state.toPath(), bytes);
            WebDavDiagnostic tampered = assertThrows(WebDavDiagnostic.Failure.class,
                    () -> b.run(SETTINGS_ONLY, NONE)).diagnostic;
            assertEquals(WebDavDiagnostic.Stage.READ_LOCAL_STATE, tampered.stage);
            assertEquals(1, dav.state(false).generation);
        }
    }

    @Test public void bridgeRebuildUsesCurrentContentWithoutResurrectingOldFrontier() throws Exception {
        try (Cloud dav = new Cloud()) {
            Store store = new Store();
            File device = temp.newFolder();
            WebDavEngine engine = bridgeEngine(device, dav, store, "dav");
            store.put(PREF, SETTINGS, "old", 1);
            assertSynced(engine.run(SETTINGS_ONLY, NONE));
            store.put(PREF, SETTINGS, "before loss", 2);
            assertSynced(engine.run(SETTINGS_ONLY, NONE));
            WebDavProtocolState.Version prior = dav.state(false).entries.get(PREF).versions.get(0);
            dav.content.clear();
            assertThrows(WebDavDiagnostic.Failure.class, () -> engine.run(SETTINGS_ONLY, NONE));
            store.put(PREF, SETTINGS, "fresh", 2);
            assertSynced(engine.rebuild(SETTINGS_ONLY));
            WebDavProtocolState.Version current = dav.state(false).entries.get(PREF).versions.get(0);
            assertTrue(WebDavProtocolState.dominates(current.clock, prior.clock));
            assertIdle(engine, SETTINGS_ONLY, dav, store);
            assertEquals("fresh", store.value(PREF));
            assertEquals(1, dav.state(false).entries.get(PREF).versions.size());
        }
    }

    @Test public void bridgeDoesNotReissueAfterSwitchingModulesOrPrivacyEpoch() throws Exception {
        try (Cloud dav = new Cloud()) {
            Store store = new Store();
            File device = temp.newFolder();
            WebDavEngine first = bridgeEngine(device, dav, store, "first");
            store.put(PREF, SETTINGS, "old", 1);
            assertSynced(first.run(SETTINGS_ONLY, NONE));
            WebDavEngine next = bridgeEngine(device, dav, store, "new-epoch");
            store.items.remove(PREF);
            assertSynced(next.run(SETTINGS_ONLY, NONE));
            assertEquals("old", store.value(PREF));
            assertSynced(next.run(HISTORY_ONLY, NONE));
            assertIdle(next, SETTINGS_ONLY, dav, store);
        }
    }

    @Test public void bridgeNeverAdvancesOnUnconfirmedApplyOrStaleIdentity() throws Exception {
        try (Cloud peer = new Cloud(); Cloud dav = new Cloud()) {
            Store source = new Store(), bridge = new Store();
            File device = temp.newFolder();
            WebDavEngine b = bridgeEngine(device, peer, bridge, "peer");
            source.put(PREF, SETTINGS, "only-source", 4);
            assertSynced(plainEngine(temp.newFolder(), peer, source, "a").run(SETTINGS_ONLY, NONE));
            bridge.skip = true;
            assertFalse(b.run(SETTINGS_ONLY, NONE).success);
            assertSynced(bridgeEngine(device, dav, bridge, "dav").run(SETTINGS_ONLY, NONE));
            assertNull(dav.master(false));
            bridge.skip = false;
            assertSynced(b.run(SETTINGS_ONLY, NONE));
            bridge.binding = "restored";
            bridge.items.remove(PREF);
            assertEquals(0, b.run(SETTINGS_ONLY, NONE).uploaded);
            assertEquals("only-source", bridge.value(PREF));
        }
    }

    @Test public void bridgePreservesOriginalOperationAfterRestart() throws Exception {
        try (Cloud peer = new Cloud(); Cloud dav = new Cloud()) {
            Store source = new Store(), bridge = new Store(), destination = new Store();
            source.put(PREF, SETTINGS, "shared", 42);
            assertSynced(plainEngine(temp.newFolder(), peer, source, "a").run(SETTINGS_ONLY, NONE));
            WebDavProtocolState.Version original = peer.state(false).entries.get(PREF).versions.get(0);
            File device = temp.newFolder();
            assertSynced(bridgeEngine(device, peer, bridge, "peer").run(SETTINGS_ONLY, NONE));
            assertSynced(bridgeEngine(device, dav, bridge, "dav").run(SETTINGS_ONLY, NONE));
            WebDavProtocolState.Version forwarded = dav.state(false).entries.get(PREF).versions.get(0);
            assertEquals(original.clock, forwarded.clock);
            assertEquals(original.id, forwarded.id);
            assertSynced(plainEngine(temp.newFolder(), dav, destination, "c").run(SETTINGS_ONLY, NONE));
            assertEquals("shared", destination.value(PREF));
            assertIdle(bridgeEngine(device, dav, bridge, "dav"), SETTINGS_ONLY, dav, bridge);
        }
    }

    @Test public void bridgeRelaysDeleteAndRecreateWithoutEcho() throws Exception {
        try (Cloud peer = new Cloud(); Cloud dav = new Cloud()) {
            Store source = new Store(), bridge = new Store(), destination = new Store();
            WebDavEngine a = plainEngine(temp.newFolder(), peer, source, "a");
            File device = temp.newFolder();
            WebDavEngine bIn = bridgeEngine(device, peer, bridge, "peer");
            WebDavEngine bOut = bridgeEngine(device, dav, bridge, "dav");
            WebDavEngine c = plainEngine(temp.newFolder(), dav, destination, "c");
            for (String value : Arrays.asList(large("off-line"), null, "recreated")) {
                if (value == null) source.items.remove(PREF);
                else source.put(PREF, SETTINGS, value, 1);
                assertSynced(a.run(SETTINGS_ONLY, NONE));
                assertSynced(bIn.run(SETTINGS_ONLY, NONE));
                assertSynced(bOut.run(SETTINGS_ONLY, NONE));
                assertSynced(c.run(SETTINGS_ONLY, NONE));
                assertEquals(value, destination.value(PREF));
                WebDavProtocolState.Version original = peer.state(false).entries.get(PREF).versions.get(0);
                WebDavProtocolState.Version sent = dav.state(false).entries.get(PREF).versions.get(0);
                assertEquals(original.id, sent.id);
                assertEquals(original.clock, sent.clock);
                assertIdle(bIn, SETTINGS_ONLY, peer, bridge);
                assertIdle(bOut, SETTINGS_ONLY, dav, bridge);
            }
        }
    }

    @Test public void bridgeMergesConcurrentEditsThenLocalChangeObservesBoth() throws Exception {
        try (Cloud peer = new Cloud(); Cloud dav = new Cloud()) {
            Store source = new Store(), bridge = new Store(), destination = new Store();
            WebDavEngine a = plainEngine(temp.newFolder(), peer, source, "a");
            File device = temp.newFolder();
            WebDavEngine bIn = bridgeEngine(device, peer, bridge, "peer");
            WebDavEngine bOut = bridgeEngine(device, dav, bridge, "dav");
            WebDavEngine c = plainEngine(temp.newFolder(), dav, destination, "c");
            source.put(PREF, SETTINGS, "left", 10);
            destination.put(PREF, SETTINGS, "right", 20);
            assertSynced(a.run(SETTINGS_ONLY, NONE));
            assertSynced(c.run(SETTINGS_ONLY, NONE));
            assertSynced(bIn.run(SETTINGS_ONLY, NONE));
            assertSynced(bOut.run(SETTINGS_ONLY, NONE));
            assertEquals("right", bridge.value(PREF));
            assertSynced(bIn.run(SETTINGS_ONLY, NONE));
            assertSynced(a.run(SETTINGS_ONLY, NONE));
            assertEquals("right", source.value(PREF));
            assertEquals(idsOf(dav), idsOf(peer));
            assertIdle(bOut, SETTINGS_ONLY, dav, bridge);
            bridge.put(PREF, SETTINGS, "new edit", 0);
            assertSynced(bIn.run(SETTINGS_ONLY, NONE));
            assertSynced(bOut.run(SETTINGS_ONLY, NONE));
            assertEquals(idsOf(dav), idsOf(peer));
            assertEquals(1, idsOf(dav).size());
            assertEquals(3, dav.state(false).entries.get(PREF).versions.get(0).clock.size());
            assertSynced(c.run(SETTINGS_ONLY, NONE));
            assertEquals("new edit", destination.value(PREF));
        }
    }

    private static Set<String> idsOf(Cloud cloud) throws Exception {
        Set<String> ids = new HashSet<>();
        for (WebDavProtocolState.Version v : cloud.state(false).entries.get(PREF).versions) ids.add(v.id);
        return ids;
    }

    private static String large(String prefix) { return prefix + String.join("", Collections.nCopies(8193, "x")); }

    private WebDavEngine plainEngine(File directory, Cloud cloud, Store store, String actor) throws IOException {
        return new WebDavEngine(directory, store, cloud.plainTransport(), new char[0], actor);
    }

    private WebDavEngine engine(Cloud cloud, Store store) throws IOException {
        return engine(temp.newFolder(), cloud, store, UUID.randomUUID().toString());
    }

    private WebDavEngine engine(File directory, Cloud cloud, Store store, String actor) throws IOException {
        return new WebDavEngine(directory, store, cloud.transport(), "test passphrase".toCharArray(), actor);
    }

    @Test public void retiredPackagesAreRemovedOnlyAfterGraceAndConfirmedMaster() throws Exception {
        try (Cloud cloud = new Cloud()) {
            Store store = new Store();
            WebDavEngine engine = plainEngine(temp.newFolder(), cloud, store, "writer");
            store.put(PREF, SETTINGS, large("first"), 1);
            assertTrue(engine.run(SETTINGS_ONLY, NONE).success);
            String old = cloud.master(false).packages.firstKey();
            store.put(PREF, SETTINGS, large("second"), 2);
            assertTrue(engine.run(SETTINGS_ONLY, NONE).success);
            WebDavJsonMaster master = cloud.master(false);
            assertTrue(master.retired.containsKey(old));
            assertTrue(cloud.content.containsKey("/test/" + old));
            assertEquals(0, cloud.packageDeletes);
            String current = master.packages.firstKey();
            master.retired.put(old, System.currentTimeMillis() - java.util.concurrent.TimeUnit.MINUTES.toMillis(31));
            master.state.generation++;
            cloud.put("/test/dottyback-plain-v3", WebDavJsonMasterCodec.encode(master, () -> {}));
            assertTrue(engine.run(SETTINGS_ONLY, NONE).success);
            assertFalse(cloud.content.containsKey("/test/" + old));
            assertTrue(cloud.content.containsKey("/test/" + current));
            assertEquals(1, cloud.packageDeletes);
            assertFalse(cloud.master(false).retired.containsKey(old));
            assertTrue(engine.run(SETTINGS_ONLY, NONE).success);
            assertEquals(1, cloud.packageDeletes);
        }
    }

    @Test public void unconfirmedPublicationNeverDeletesPackages() throws Exception {
        try (Cloud cloud = new Cloud()) {
            Store store = new Store();
            WebDavEngine engine = plainEngine(temp.newFolder(), cloud, store, "writer");
            store.put(PREF, SETTINGS, large("first"), 1);
            assertTrue(engine.run(SETTINGS_ONLY, NONE).success);
            String old = cloud.master(false).packages.firstKey();
            store.put(PREF, SETTINGS, large("second"), 2);
            cloud.conditionalIndex201 = true; cloud.readbackMode = "mismatch";
            assertThrows(IOException.class, () -> engine.run(SETTINGS_ONLY, NONE));
            assertEquals(0, cloud.packageDeletes);
            assertTrue(cloud.content.containsKey("/test/" + old));
        }
    }

    @Test public void portableDeletionPreventsFirstSyncResurrectionAndAllowsNewerRecreation() throws Exception {
        for (boolean encrypted : new boolean[]{false, true}) try (Cloud cloud = new Cloud()) {
            Store a = new Store(), b = new Store(), stale = new Store();
            WebDavEngine ea = modeEngine(temp.newFolder(), cloud, a, "a", encrypted);
            WebDavEngine eb = modeEngine(temp.newFolder(), cloud, b, "b", encrypted);
            WebDavEngine ec = modeEngine(temp.newFolder(), cloud, stale, "stale", encrypted);
            a.put(REC, HISTORY, "original", 10);
            assertTrue(ea.run(HISTORY_ONLY, NONE).success);
            assertTrue(eb.run(HISTORY_ONLY, NONE).success);
            WebDavJsonMaster.HistoryDeletion event = new WebDavJsonMaster.HistoryDeletion(UUID.randomUUID().toString(), UUID.randomUUID().toString(), 0, "all", "", "", "", 20);
            a.events.put(event.id, event); a.items.remove(REC);
            assertTrue(ea.run(HISTORY_ONLY, NONE).success);
            assertTrue(cloud.master(encrypted).historyDeletes.containsKey(event.id));
            stale.put(REC, HISTORY, "stale first-sync row", 5);
            assertTrue(ec.run(HISTORY_ONLY, NONE).success);
            assertNull(stale.value(REC));
            assertTrue(stale.events.containsKey(event.id));
            assertTrue(eb.run(HISTORY_ONLY, NONE).success);
            assertNull(b.value(REC));
            stale.put(REC, HISTORY, "newer recreation", 30);
            assertTrue(ec.run(HISTORY_ONLY, NONE).success);
            assertTrue(eb.run(HISTORY_ONLY, NONE).success);
            assertEquals("newer recreation", b.value(REC));
            assertTrue(cloud.master(encrypted).historyDeletes.containsKey(event.id));
        }
    }

    @Test public void concurrentDeletionEventDuringPublicationAbortsStaleMaster() throws Exception {
        try (Cloud cloud = new Cloud()) {
            Store store = new Store();
            WebDavEngine engine = plainEngine(temp.newFolder(), cloud, store, "writer");
            WebDavJsonMaster.HistoryDeletion first = new WebDavJsonMaster.HistoryDeletion(UUID.randomUUID().toString(), UUID.randomUUID().toString(), 0, "all", "", "", "", 20);
            WebDavJsonMaster.HistoryDeletion concurrent = new WebDavJsonMaster.HistoryDeletion(UUID.randomUUID().toString(), UUID.randomUUID().toString(), 0, "all", "", "", "", 21);
            store.events.put(first.id, first);
            store.injectOnThirdEventRead = () -> store.events.put(concurrent.id, concurrent);
            assertThrows(IOException.class, () -> engine.run(HISTORY_ONLY, NONE));
            assertNull(cloud.master(false));
        }
    }

    @Test public void deletionEventsNeverApplyFromUnselectedOrIncompleteHistory() throws Exception {
        try (Cloud cloud = new Cloud()) {
            Store a = new Store(), b = new Store();
            WebDavEngine ea = plainEngine(temp.newFolder(), cloud, a, "a");
            WebDavEngine eb = plainEngine(temp.newFolder(), cloud, b, "b");
            WebDavJsonMaster.HistoryDeletion event = new WebDavJsonMaster.HistoryDeletion(UUID.randomUUID().toString(), UUID.randomUUID().toString(), 0, "all", "", "", "", 20);
            a.events.put(event.id, event);
            assertTrue(ea.run(HISTORY_ONLY, NONE).success);
            b.put(REC, HISTORY, "preserve until complete", 10);
            assertTrue(eb.run(SETTINGS_ONLY, NONE).success);
            assertEquals(0, b.eventMerges); assertTrue(b.events.isEmpty());
            b.forceIncompleteHistory = true;
            eb.run(HISTORY_ONLY, NONE);
            assertEquals(0, b.eventMerges); assertTrue(b.events.isEmpty());
            assertEquals("preserve until complete", b.value(REC));
            b.forceIncompleteHistory = false;
            assertTrue(eb.run(HISTORY_ONLY, NONE).success);
            assertNull(b.value(REC)); assertTrue(b.events.containsKey(event.id));
        }
    }

    private static final class Store implements WebDavAdapter {
        final Map<String, WebDavItem> items = new TreeMap<>();
        final Map<String, WebDavJsonMaster.HistoryDeletion> events = new TreeMap<>();
        int eventMerges;
        int eventReads;
        Runnable injectOnThirdEventRead;
        @Override public Map<String, WebDavJsonMaster.HistoryDeletion> historyDeletions(WebDavSnapshot expected) {
            if (++eventReads == 3 && injectOnThirdEventRead != null) { injectOnThirdEventRead.run(); injectOnThirdEventRead = null; }
            return new TreeMap<>(events);
        }
        @Override public boolean mergeHistoryDeletions(Map<String, WebDavJsonMaster.HistoryDeletion> incoming, WebDavSnapshot expected) {
            eventMerges++; events.putAll(incoming);
            items.values().removeIf(item -> historyDeleted(item, incoming));
            return true;
        }
        @Override public boolean historyDeleted(WebDavItem item, Map<String, WebDavJsonMaster.HistoryDeletion> incoming) {
            return item.module == HISTORY && item.key.equals(REC) && incoming.values().stream().anyMatch(event -> item.modifiedAt <= event.deletedAt);
        }
        String binding = "generation-1";
        int applies;
        boolean skip;
        Runnable beforeApply;
        Runnable beforeCapture;
        boolean forceIncompleteHistory;
        IOException captureFailure;
        final Set<String> partialHistory = new HashSet<>();
        final Map<String, WebDavModule> absentImplicitRoots = new HashMap<>();
        void putPreference(String name, WebDavModule module, String value, long time) {
            String key = preferenceKey(name);
            items.put(key, new WebDavItem(key, module, preferencePayload(name, value), time, binding));
        }
        void put(String key, WebDavModule module, String value, long time) {
            items.put(key, new WebDavItem(key, module, value.getBytes(StandardCharsets.UTF_8), time, binding));
        }
        String value(String key) { return items.containsKey(key) ? new String(items.get(key).data, StandardCharsets.UTF_8) : null; }
        @Override public WebDavSnapshot capture(Set<WebDavModule> selected) throws IOException {
            Map<String, WebDavItem> copied = new TreeMap<>();
            for (WebDavItem item : items.values()) if (WebDavModule.enables(item.key, item.module, selected)) copied.put(item.key, item);
            if (beforeCapture != null) beforeCapture.run();
            if (captureFailure != null) throw captureFailure;
            Set<WebDavModule> complete = new HashSet<>(selected);
            boolean partial = selected.contains(HISTORY) && (forceIncompleteHistory || !partialHistory.isEmpty());
            if (partial) complete.remove(HISTORY);
            return new WebDavSnapshot(copied, complete, Collections.emptyList(), binding.isEmpty() ? Collections.emptySet() : Collections.singleton(binding),
                    partial ? partialHistory : Collections.emptySet(), absentImplicitRoots);
        }
        @Override public WebDavApplyResult apply(Map<String, WebDavItem> upserts, Set<String> deletes, WebDavSnapshot expected) {
            applies++;
            if (beforeApply != null) beforeApply.run();
            if (skip) return new WebDavApplyResult(Collections.emptySet(), Collections.singletonList("not applied"));
            Set<String> applied = new HashSet<>();
            for (WebDavItem item : upserts.values()) if (items.get(item.key) == expected.items.get(item.key)) {
                if (item.file == null) put(item.key, item.module, new String(item.data, StandardCharsets.UTF_8), item.modifiedAt);
                else try {
                    File copy = File.createTempFile("dav-test-file-", ".bin");
                    copy.deleteOnExit();
                    java.nio.file.Files.copy(item.file.toPath(), copy.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    items.put(item.key, new WebDavItem(item.key, item.module, copy, item.modifiedAt, binding));
                } catch (IOException error) { throw new IllegalStateException(error); }
                applied.add(item.key);
            }
            for (String key : deletes) if (items.get(key) == expected.items.get(key)) { items.remove(key); applied.add(key); }
            return new WebDavApplyResult(applied, Collections.emptyList());
        }
    }

    private static final class Cloud implements AutoCloseable {
        private final MockWebServer server = new MockWebServer();
        final Map<String, byte[]> content = new HashMap<>();
        private final Map<String, String> etags = new HashMap<>();
        private long counter;
        int puts,gets,moves,missingGets,packageDeletes;
        void resetCounts(){puts=gets=moves=missingGets=0;}
        WebDavProtocolState state(boolean encrypted) throws Exception { return master(encrypted).state; }
        WebDavJsonMaster master(boolean encrypted) throws Exception {
            byte[] sealed = content.get("/test/dottyback-" + (encrypted ? "encrypted" : "plain") + "-v3");
            if (sealed == null) return null;
            if (!encrypted) return WebDavJsonMasterCodec.decode(sealed, () -> {});
            ByteArrayOutputStream plain = new ByteArrayOutputStream();
            WebDavCrypto crypto = WebDavCrypto.derive("test passphrase".toCharArray(), WebDavCrypto.readSalt(new ByteArrayInputStream(sealed)), () -> {});
            try {
                crypto.open("manifest-v3", new ByteArrayInputStream(sealed), plain, WebDavTransport.MAX_MANIFEST, () -> {});
                return WebDavJsonMasterCodec.decode(plain.toByteArray(), () -> {});
            } finally { crypto.clear(); }
        }
        volatile boolean failNextUpdate, tamperObjects, failNextPut, tamperTemporary;
        volatile int rejected;
        volatile boolean conditionalIndex201;
        volatile String readbackMode;
        volatile int createdIndexUpdates, indexReadbacks;
        volatile Runnable onObject, afterPublish, beforeMove;
        Cloud() throws IOException {
            server.setDispatcher(new Dispatcher() {
                @Override public MockResponse dispatch(RecordedRequest request) { return exchange(request); }
            });
            server.start();
        }
        WebDavTransport transport() { return new WebDavTransport(new OkHttpClient(), server.url("/test/").toString(), "", ""); }
        WebDavTransport plainTransport() { return new WebDavTransport(new OkHttpClient(), server.url("/test/").toString(), "", "", false); }
        private synchronized MockResponse exchange(RecordedRequest request) {
            String key = request.getRequestUrl().encodedPath();
            String method = request.getMethod();
            if ("GET".equals(method)) {
                byte[] bytes = content.get(key);
                if (bytes == null) { missingGets++; return new MockResponse().setResponseCode(404); }
                gets++;
                if (tamperTemporary && !key.endsWith("/dottyback-encrypted-v3") && !key.endsWith("/dottyback-plain-v3")) {
                    bytes = bytes.clone(); bytes[bytes.length - 1] ^= 1;
                }
                if (onObject != null && WebDavProtocolState.isId(key.substring(key.lastIndexOf('/') + 1))) onObject.run();
                if (tamperObjects && WebDavProtocolState.isId(key.substring(key.lastIndexOf('/') + 1))) {
                    bytes = bytes.clone(); bytes[bytes.length - 1] ^= 1;
                }
                if (conditionalIndex201 && createdIndexUpdates > 0 && (key.endsWith("/dottyback-encrypted-v3") || key.endsWith("/dottyback-plain-v3"))) {
                    indexReadbacks++;
                    if ("missing-index".equals(readbackMode)) return new MockResponse().setResponseCode(404);
                    if ("mismatch".equals(readbackMode)) { bytes = bytes.clone(); bytes[bytes.length - 1] ^= 1; }
                    MockResponse response = new MockResponse().setBody(new Buffer().write(bytes));
                    if (!"missing-etag".equals(readbackMode)) response.setHeader("ETag",
                            ("weak-etag".equals(readbackMode) ? "W/" : "") + etags.get(key));
                    return response;
                }
                return new MockResponse().setHeader("ETag", etags.get(key)).setBody(new Buffer().write(bytes));
            }
            String match = request.getHeader("If-Match");
            if ("PUT".equals(method)) {
                if (failNextPut) { failNextPut = false; return new MockResponse().setResponseCode(503); }
                if (match != null && failNextUpdate) { failNextUpdate = false; rejected++; return new MockResponse().setResponseCode(412); }
                if (match != null && !match.equals(etags.get(key)) || "*".equals(request.getHeader("If-None-Match")) && content.containsKey(key))
                    return new MockResponse().setResponseCode(412);
                if (match == null && !"*".equals(request.getHeader("If-None-Match"))) return new MockResponse().setResponseCode(400);
                puts++;
                put(key, request.getBody().readByteArray());
                if (match != null) published(key);
                if (match != null && conditionalIndex201 && (key.endsWith("/dottyback-encrypted-v3") || key.endsWith("/dottyback-plain-v3"))) {
                    createdIndexUpdates++;
                    return new MockResponse().setResponseCode(201);
                }
                return new MockResponse().setResponseCode(match == null ? 201 : 204);
            }
            if ("MOVE".equals(method)) {
                if (beforeMove != null) { Runnable callback = beforeMove; beforeMove = null; callback.run(); }
                String destination = okhttp3.HttpUrl.get(request.getHeader("Destination")).encodedPath();
                if (!"F".equals(request.getHeader("Overwrite")) || match == null || !match.equals(etags.get(key)) || content.containsKey(destination))
                    return new MockResponse().setResponseCode(412);
                moves++;
                put(destination, content.remove(key)); etags.remove(key);
                published(destination);
                return new MockResponse().setResponseCode(201);
            }
            if ("DELETE".equals(method)) {
                packageDeletes++;
                boolean existed = content.remove(key) != null;
                etags.remove(key);
                return new MockResponse().setResponseCode(existed ? 204 : 404);
            }
            return new MockResponse().setResponseCode(405);
        }
        private void published(String key) {
            if (!(key.endsWith("/dottyback-encrypted-v3") || key.endsWith("/dottyback-plain-v3")) || afterPublish == null) return;
            Runnable callback = afterPublish; afterPublish = null; callback.run();
        }
        private void put(String key, byte[] bytes) { content.put(key, bytes); etags.put(key, "\"" + (++counter) + "\""); }
        @Override public void close() throws IOException { server.close(); }
    }

    @Test public void newLegacySettingKeepsSharedSpiderOwner() throws Exception {
        try (Cloud cloud = new Cloud()) {
            String name = "theme_mode", key = preferenceKey(name);
            Store current = new Store();
            current.putPreference(name, SETTINGS, "dark", 1);
            assertSynced(engine(temp.newFolder(), cloud, current, "current").run(SETTINGS_ONLY, NONE));
            assertEquals(SPIDER, cloud.state(true).entries.get(key).module);
        }
    }

    @Test public void legacySpiderSettingCanBeReadAsCurrentSettings() throws Exception {
        try (Cloud cloud = new Cloud()) {
            String name = "theme_mode", key = preferenceKey(name), value = large("legacy");
            Store writer = new Store();
            writer.putPreference(name, SETTINGS, value, 1);
            assertSynced(engine(temp.newFolder(), cloud, writer, "writer").run(SETTINGS_ONLY, NONE));
            WebDavJsonMaster master = cloud.master(true);
            WebDavProtocolState.Entry entry = master.state.entries.get(key);
            assertEquals(SPIDER, entry.module);
            WebDavProtocolState.Version version = entry.versions.get(0);
            assertNull(version.inline);
            assertEquals(SPIDER, master.packages.get(version.object).module);

            Store current = new Store();
            cloud.resetCounts();
            WebDavRunResult result = engine(temp.newFolder(), cloud, current, "current").run(SETTINGS_ONLY, NONE);
            assertSynced(result);
            assertEquals(1, result.downloaded);
            assertEquals(value, preferenceValue(current.items.get(key)));
            assertEquals(SETTINGS, current.items.get(key).module);
            assertEquals(0, result.deleted); assertEquals(0, cloud.puts);
        }
    }

@Test public void incompatibleSettingOwnershipRemainsRejectedWithTypedReason() throws Exception {
         try (Cloud cloud = new Cloud()) {
             Store upstream = new Store();
             upstream.put(PREF, SPIDER, "old", 1);
             assertTrue(engine(temp.newFolder(), cloud, upstream, "upstream").run(Collections.singleton(SPIDER), NONE).success);
             Store current = new Store();
             current.put(PREF, SETTINGS, "local", 2);
             WebDavDiagnostic.Failure failure = assertThrows(WebDavDiagnostic.Failure.class,
                     () -> engine(temp.newFolder(), cloud, current, "current").run(SETTINGS_ONLY, NONE));
             assertEquals(WebDavDiagnostic.Stage.PREPARE_SYNC, failure.diagnostic.stage);
             assertEquals(WebDavDiagnostic.Reason.MODULE_OWNERSHIP, failure.diagnostic.reason);
             assertEquals("stage=PREPARE_SYNC reason=MODULE_OWNERSHIP", failure.diagnostic.logLine());
         }
     }

@Test public void privateStateFailureStopsBeforeAnyRequest() throws Exception {
        try (Cloud cloud = new Cloud()) {
            WebDavEngine engine = engine(temp.newFile(), cloud, new Store(), "actor");
            WebDavDiagnostic diagnostic = assertThrows(WebDavDiagnostic.Failure.class,
                    () -> engine.run(SETTINGS_ONLY, NONE)).diagnostic;
            assertEquals(WebDavDiagnostic.Stage.PREPARE_LOCAL, diagnostic.stage);
            assertEquals(WebDavDiagnostic.Reason.LOCAL_IO, diagnostic.reason);
            assertEquals(0, diagnostic.httpStatus);
            assertEquals(0, cloud.server.getRequestCount());
        }
    }

@Test public void localCaptureFailureAfterGetIsNotNetworkFailure() throws Exception {
        try (Cloud cloud = new Cloud()) {
            Store store = new Store();
            store.captureFailure = new IOException("private/path credential=secret");
            WebDavEngine engine = engine(cloud, store);
            WebDavDiagnostic.Failure failure = assertThrows(WebDavDiagnostic.Failure.class,
                    () -> engine.run(SETTINGS_ONLY, NONE));
            assertEquals(WebDavDiagnostic.Stage.CAPTURE_LOCAL, failure.diagnostic.stage);
            assertEquals(WebDavDiagnostic.Reason.LOCAL_IO, failure.diagnostic.reason);
            assertEquals(0, failure.diagnostic.httpStatus);
            assertNull(failure.getCause());
            assertFalse(failure.getMessage().contains("secret"));
            assertEquals(1, cloud.server.getRequestCount());
            assertEquals("GET", cloud.server.takeRequest().getMethod());
        }
    }

@Test public void invalidIndexKeepsSuccessfulHttpStatusAndEtagClass() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse().setBody("private response body").addHeader("ETag", "\"private-tag\""));
            WebDavTransport transport = new WebDavTransport(new OkHttpClient(), server.url("/test/").toString(), "", "");
            WebDavEngine engine = new WebDavEngine(temp.newFolder(), new Store(), transport, "test".toCharArray(), "actor");
            WebDavDiagnostic diagnostic = assertThrows(WebDavDiagnostic.Failure.class,
                    () -> engine.run(SETTINGS_ONLY, NONE)).diagnostic;
            assertEquals(WebDavDiagnostic.Stage.VERIFY_INDEX, diagnostic.stage);
            assertEquals(WebDavDiagnostic.Reason.FORMAT, diagnostic.reason);
            assertEquals(200, diagnostic.httpStatus);
            assertEquals(WebDavDiagnostic.Etag.STRONG, diagnostic.etag);
            assertEquals("stage=VERIFY_INDEX reason=FORMAT http=200 etag=STRONG", diagnostic.logLine());
            assertEquals(1, server.getRequestCount());
        }
    }










}
