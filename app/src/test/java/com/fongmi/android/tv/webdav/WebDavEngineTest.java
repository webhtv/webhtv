package com.fongmi.android.tv.webdav;

import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.*;
import okio.Buffer;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static org.junit.Assert.*;
import static com.fongmi.android.tv.webdav.WebDavModule.*;

public class WebDavEngineTest {
    private static final Set<WebDavModule> SETTINGS_ONLY = Collections.singleton(SETTINGS);
    private static final Set<WebDavModule> HISTORY_ONLY = Collections.singleton(HISTORY);
    private static final Set<WebDavModule> WEB_HOME_ONLY = Collections.singleton(WEB_HOME);
    private static final Map<String, WebDavConflict.Choice> NONE = Collections.emptyMap();
    private static final String PREF = "pref/secret-logical-key";
    private static final String CACHE = "pref/cache/" + String.join("", Collections.nCopies(64, "a"));
    private static final String REC = "db/history/a";
    @Rule public TemporaryFolder temp = new TemporaryFolder();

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
                assertEquals(WebDavDiagnostic.Stage.READ_INDEX, failure.diagnostic.stage);
                assertEquals(WebDavDiagnostic.Reason.FORMAT, failure.diagnostic.reason);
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

    @Test public void plainModePreservesConcurrentConflictAndConditionalPublishProtection() throws Exception {
        try (Cloud cloud = new Cloud()) {
            Store a = new Store(), b = new Store();
            WebDavEngine ea = plainEngine(temp.newFolder(), cloud, a, "plain-a"), eb = plainEngine(temp.newFolder(), cloud, b, "plain-b");
            a.put(PREF, SETTINGS, "base", 1); assertTrue(ea.run(SETTINGS_ONLY, NONE).success); assertTrue(eb.run(SETTINGS_ONLY, NONE).success);
            a.put(PREF, SETTINGS, "left", 2); b.put(PREF, SETTINGS, "right", 3);
            assertTrue(ea.run(SETTINGS_ONLY, NONE).success);
            assertFalse(eb.run(SETTINGS_ONLY, NONE).success);
            assertEquals("right", b.value(PREF));
            cloud.failNextUpdate = true;
            a.put(PREF, SETTINGS, "new local", 4);
            WebDavRunResult result = ea.run(SETTINGS_ONLY, NONE);
            assertFalse(result.success);
            assertTrue(cloud.rejected > 0);
            assertEquals("new local", a.value(PREF));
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

    @Test public void competingHistoryConvergesWithoutVariantLossForSettings() throws Exception {
        try (Cloud cloud = new Cloud()) {
            Store a = new Store(), b = new Store();
            WebDavEngine ea = engine(cloud, a), eb = engine(cloud, b);
            a.put(REC, HISTORY, "base", 1);
            ea.run(HISTORY_ONLY, NONE); eb.run(HISTORY_ONLY, NONE);
            a.put(REC, HISTORY, "newest", 20); b.put(REC, HISTORY, "older", 10);
            ea.run(HISTORY_ONLY, NONE); eb.run(HISTORY_ONLY, NONE); ea.run(HISTORY_ONLY, NONE);
            assertEquals("newest", a.value(REC)); assertEquals("newest", b.value(REC));
            a.put(PREF, SETTINGS, "base", 1); ea.run(SETTINGS_ONLY, NONE); eb.run(SETTINGS_ONLY, NONE);
            a.put(PREF, SETTINGS, "left", 20); b.put(PREF, SETTINGS, "right", 10);
            ea.run(SETTINGS_ONLY, NONE);
            WebDavRunResult right = eb.run(SETTINGS_ONLY, NONE);
            assertFalse(right.success); assertEquals(1, right.conflicts.size());
            assertEquals("right", b.value(PREF));
            WebDavRunResult left = ea.run(SETTINGS_ONLY, NONE);
            assertEquals(1, left.conflicts.size()); assertEquals("left", a.value(PREF));
            assertTrue(ea.run(SETTINGS_ONLY, Collections.singletonMap(PREF, WebDavConflict.Choice.LOCAL)).success);
            WebDavRunResult stale = eb.run(SETTINGS_ONLY, Collections.singletonMap(PREF, WebDavConflict.Choice.LOCAL));
            assertFalse(stale.success); assertEquals("right", b.value(PREF));
            assertTrue(eb.run(SETTINGS_ONLY, NONE).success); assertEquals("left", b.value(PREF));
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

    @Test public void tombstoneWinsConcurrentRecordEditButAcknowledgedRecreationWins() throws Exception {
        try (Cloud cloud = new Cloud()) {
            Store a = new Store(), b = new Store();
            WebDavEngine ea = engine(cloud, a), eb = engine(cloud, b);
            a.put(REC, HISTORY, "base", 1);
            ea.run(HISTORY_ONLY, NONE); eb.run(HISTORY_ONLY, NONE);
            a.items.remove(REC); b.put(REC, HISTORY, "concurrent", Long.MAX_VALUE);
            ea.run(HISTORY_ONLY, NONE); eb.run(HISTORY_ONLY, NONE);
            assertNull(b.value(REC));
            b.put(REC, HISTORY, "explicit-recreation", 2);
            eb.run(HISTORY_ONLY, NONE); ea.run(HISTORY_ONLY, NONE);
            assertEquals("explicit-recreation", a.value(REC));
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
            assertTrue(rollback.getMessage(), rollback.getMessage().contains("moved backwards"));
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
                assertTrue(changed.getMessage(), changed.getMessage().contains("vault changed"));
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

    @Test public void emptyPeerChoosesRealRetainedCandidatesAndAdditionalVariantStalesTicket() throws Exception {
        for (WebDavConflict.Choice choice : WebDavConflict.Choice.values()) try (Cloud cloud = new Cloud()) {
            Store a = new Store(), b = new Store(), c = new Store(), empty = new Store();
            WebDavEngine ea = engine(cloud, a), eb = engine(cloud, b), ec = engine(cloud, c), ed = engine(cloud, empty);
            a.put(PREF, SETTINGS, "base", 1);
            ea.run(SETTINGS_ONLY, NONE); eb.run(SETTINGS_ONLY, NONE); ec.run(SETTINGS_ONLY, NONE);
            a.put(PREF, SETTINGS, "left", 20); b.put(PREF, SETTINGS, "right", 30); c.put(PREF, SETTINGS, "third", 40);
            ea.run(SETTINGS_ONLY, NONE); eb.run(SETTINGS_ONLY, NONE);
            WebDavConflict pair = ed.run(SETTINGS_ONLY, NONE).conflicts.get(0);
            assertFalse(pair.localMatches); assertFalse(pair.localDeleted); assertFalse(pair.remoteDeleted);
            assertNull(empty.value(PREF));
            long chosenTime = choice == WebDavConflict.Choice.LOCAL ? pair.localModifiedAt : pair.remoteModifiedAt;
            if (choice == WebDavConflict.Choice.REMOTE) {
                ec.run(SETTINGS_ONLY, NONE);
                assertFalse(ed.run(SETTINGS_ONLY, Collections.singletonMap(PREF, choice)).success);
                assertNull(empty.value(PREF));
                WebDavConflict refreshed = ed.run(SETTINGS_ONLY, NONE).conflicts.get(0);
                WebDavRunResult remaining = ed.run(SETTINGS_ONLY, Collections.singletonMap(PREF, choice));
                assertEquals(1, remaining.conflicts.size());
                assertNull(empty.value(PREF));
                WebDavConflict finalPair = remaining.conflicts.get(0);
                chosenTime = finalPair.remoteModifiedAt;
            }
            assertTrue(ed.run(SETTINGS_ONLY, Collections.singletonMap(PREF, choice)).success);
            assertEquals(chosenTime == 20 ? "left" : chosenTime == 30 ? "right" : "third", empty.value(PREF));
        }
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
        final Set<String> partialHistory = new HashSet<>();
        final Map<String, WebDavModule> absentImplicitRoots = new HashMap<>();
        void put(String key, WebDavModule module, String value, long time) {
            items.put(key, new WebDavItem(key, module, value.getBytes(StandardCharsets.UTF_8), time, binding));
        }
        String value(String key) { return items.containsKey(key) ? new String(items.get(key).data, StandardCharsets.UTF_8) : null; }
        @Override public WebDavSnapshot capture(Set<WebDavModule> selected) {
            Map<String, WebDavItem> copied = new TreeMap<>();
            for (WebDavItem item : items.values()) if (WebDavModule.enables(item.key, item.module, selected)) copied.put(item.key, item);
            if (beforeCapture != null) beforeCapture.run();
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
}
