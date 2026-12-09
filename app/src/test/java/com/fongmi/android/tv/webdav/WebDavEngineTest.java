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
            b.put(REC, HISTORY, "newer remote", 3);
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
            a.put(PREF + "-second", SETTINGS, "two", 1);
            ea.run(SETTINGS_ONLY, NONE);
            cloud.failNextUpdate = true;
            a.put(PREF, SETTINGS, "three", 2);
            assertTrue(ea.run(SETTINGS_ONLY, NONE).success);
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
            a.put(PREF, SETTINGS, "secret", 1);
            ea.run(SETTINGS_ONLY, NONE);
            WebDavEngine wrong = new WebDavEngine(temp.newFolder(), b, cloud.transport(), "wrong".toCharArray(), "peer");
            WebDavDiagnostic diagnostic = assertThrows(WebDavDiagnostic.Failure.class,
                    () -> wrong.run(SETTINGS_ONLY, NONE)).diagnostic;
            assertEquals(WebDavDiagnostic.Stage.VERIFY_INDEX, diagnostic.stage);
            assertEquals(WebDavDiagnostic.Reason.PASSPHRASE, diagnostic.reason);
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

    @Test public void emptyBindingNeverDeletesAndMissingCloudCannotResetJournal() throws Exception {
        try (Cloud cloud = new Cloud()) {
            Store a = new Store(); a.binding = "";
            WebDavEngine ea = engine(cloud, a);
            a.put(PREF, SETTINGS, "keep", 1); ea.run(SETTINGS_ONLY, NONE);
            a.items.remove(PREF);
            assertEquals(1, ea.run(SETTINGS_ONLY, NONE).downloaded);
            assertEquals("keep", a.value(PREF));
            cloud.content.remove("/test/dottyback-encrypted-v1");
            assertThrows(Exception.class, () -> ea.run(SETTINGS_ONLY, NONE));
        }
    }

    @Test public void legacySpiderPreferenceSyncsAsSettingsWithoutRelabelingTheIndex() throws Exception {
        try (Cloud cloud = new Cloud()) {
            String key = preferenceKey("site_names");
            cloud.seedPreference(key, SPIDER, "old");
            byte[] originalIndex = cloud.content.get(Cloud.INDEX).clone();
            Store a = new Store(), b = new Store();
            WebDavEngine first = engine(cloud, a), second = engine(cloud, b);
            a.put(key, SETTINGS, "old", 1);
            assertTrue(first.run(SETTINGS_ONLY, NONE).success);
            assertArrayEquals(originalIndex, cloud.content.get(Cloud.INDEX));
            assertTrue(second.run(Collections.singleton(SPIDER), NONE).success);
            assertNull(b.value(key));
            assertEquals(1, second.run(SETTINGS_ONLY, NONE).downloaded);
            assertEquals("old", b.value(key));
            assertEquals(SETTINGS, b.items.get(key).module);
            a.put(key, SETTINGS, "updated", 2);
            assertEquals(1, first.run(SETTINGS_ONLY, NONE).uploaded);
            assertEquals(SPIDER, cloud.index().entries.get(key).module);
            assertEquals(1, second.run(SETTINGS_ONLY, NONE).downloaded);
            assertEquals("updated", b.value(key));
        }
    }

    @Test public void legacyPreferenceConflictCanBeResolvedWithSettingsSelected() throws Exception {
        try (Cloud cloud = new Cloud()) {
            String key = preferenceKey("site_names");
            cloud.seedPreference(key, SPIDER, "remote");
            Store store = new Store();
            store.put(key, SETTINGS, "local", 1);
            WebDavEngine engine = engine(cloud, store);
            assertEquals(1, engine.run(SETTINGS_ONLY, NONE).conflicts.size());
            assertEquals("local", store.value(key));
            assertTrue(engine.run(SETTINGS_ONLY, Collections.singletonMap(key, WebDavConflict.Choice.REMOTE)).success);
            assertEquals("remote", store.value(key));
            assertEquals(SPIDER, cloud.index().entries.get(key).module);
        }
    }

    @Test public void oldSpiderBaselineDoesNotInferSettingsDeletion() throws Exception {
        try (Cloud cloud = new Cloud()) {
            String key = preferenceKey("site_names");
            cloud.seedPreference(key, SPIDER, "remote");
            byte[] index = cloud.content.get(Cloud.INDEX).clone();
            WebDavProtocolState state = cloud.index();
            File directory = temp.newFolder();
            String actor = WebDavProtocolState.newId();
            Store store = new Store();
            byte[] salt = WebDavCrypto.readSalt(new ByteArrayInputStream(index));
            WebDavJournal journal = new WebDavJournal(directory, cloud.transport().namespace(), salt, actor);
            journal.observed(state.generation, java.security.MessageDigest.getInstance("SHA-256").digest(index));
            journal.baselines.put(key, new WebDavJournal.Baseline(SPIDER, state.entries.get(key).versions.get(0), store.binding));
            journal.complete.addAll(EnumSet.of(SPIDER, SETTINGS));
            WebDavCrypto crypto = WebDavCrypto.derive("test passphrase".toCharArray(), salt, () -> {});
            try { journal.save(crypto, () -> {}); }
            finally { crypto.clear(); }
            WebDavRunResult result = engine(directory, cloud, store, actor).run(SETTINGS_ONLY, NONE);
            assertTrue(result.conflicts.isEmpty());
            assertTrue(result.warnings.contains("A missing item had no continuous verified source; no deletion was inferred"));
            assertEquals(0, result.deleted);
            assertEquals(1, result.downloaded);
            assertEquals("remote", store.value(key));
            assertArrayEquals(index, cloud.content.get(Cloud.INDEX));
        }
    }

    @Test public void newLegacySettingUsesTheUpstreamIndexOwner() throws Exception {
        try (Cloud cloud = new Cloud()) {
            String legacy = preferenceKey("site_names"), ordinary = preferenceKey("wall");
            Store store = new Store();
            store.put(legacy, SETTINGS, "legacy", 1);
            store.put(ordinary, SETTINGS, "ordinary", 1);
            assertEquals(2, engine(cloud, store).run(SETTINGS_ONLY, NONE).uploaded);
            WebDavProtocolState state = cloud.index();
            assertEquals(SPIDER, state.entries.get(legacy).module);
            assertEquals(SETTINGS, state.entries.get(ordinary).module);
        }
    }

    @Test public void unrecognizedOwnershipConflictStopsWithoutMutatingEitherSide() throws Exception {
        try (Cloud cloud = new Cloud()) {
            String key = preferenceKey("unrelated_fixture_key");
            cloud.seedPreference(key, SPIDER, "remote");
            byte[] index = cloud.content.get(Cloud.INDEX).clone();
            Store store = new Store();
            store.put(key, SETTINGS, "local", 1);
            WebDavDiagnostic.Failure failure = assertThrows(WebDavDiagnostic.Failure.class,
                    () -> engine(cloud, store).run(SETTINGS_ONLY, NONE));
            assertEquals(WebDavDiagnostic.Stage.PREPARE_SYNC, failure.diagnostic.stage);
            assertEquals(WebDavDiagnostic.Reason.MODULE_OWNERSHIP, failure.diagnostic.reason);
            assertFalse(failure.getMessage().contains(key));
            assertEquals(1, cloud.server.getRequestCount());
            assertEquals(0, store.applies);
            assertArrayEquals(index, cloud.content.get(Cloud.INDEX));
        }
    }

    private static String preferenceKey(String name) {
        com.google.gson.JsonObject row = new com.google.gson.JsonObject();
        row.addProperty("name", name);
        return WebDavDataCodec.identity("pref", row, null);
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

    private WebDavEngine engine(Cloud cloud, Store store) throws IOException {
        return engine(temp.newFolder(), cloud, store, UUID.randomUUID().toString());
    }

    private WebDavEngine engine(File directory, Cloud cloud, Store store, String actor) throws IOException {
        return new WebDavEngine(directory, store, cloud.transport(), "test passphrase".toCharArray(), actor);
    }

    private static final class Store implements WebDavAdapter {
        final Map<String, WebDavItem> items = new TreeMap<>();
        String binding = "generation-1";
        int applies;
        boolean skip;
        Runnable beforeApply;
        Runnable beforeCapture;
        IOException captureFailure;
        boolean forceIncompleteHistory;
        final Set<String> partialHistory = new HashSet<>();
        final Map<String, WebDavModule> absentImplicitRoots = new HashMap<>();
        void put(String key, WebDavModule module, String value, long time) {
            items.put(key, new WebDavItem(key, module, value.getBytes(StandardCharsets.UTF_8), time, binding));
        }
        String value(String key) { return items.containsKey(key) ? new String(items.get(key).data, StandardCharsets.UTF_8) : null; }
        @Override public WebDavSnapshot capture(Set<WebDavModule> selected) throws IOException {
            if (captureFailure != null) throw captureFailure;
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
        static final String INDEX = "/test/dottyback-encrypted-v1";
        void seedPreference(String key, WebDavModule owner, String value) throws Exception {
            WebDavProtocolState state = new WebDavProtocolState();
            state.generation = 1;
            byte[] data = value.getBytes(StandardCharsets.UTF_8);
            String object = WebDavProtocolState.newId();
            SortedMap<String, Long> clock = new TreeMap<>();
            clock.put(WebDavProtocolState.newId(), 1L);
            byte[] hash = java.security.MessageDigest.getInstance("SHA-256").digest(data);
            WebDavProtocolState.Version version = new WebDavProtocolState.Version(WebDavProtocolState.newId(), clock, object, hash, data.length, 1, false);
            state.entries.put(key, new WebDavProtocolState.Entry(owner, Collections.singletonList(version)));
            WebDavCrypto crypto = WebDavCrypto.derive("test passphrase".toCharArray(), WebDavCrypto.salt(), () -> {});
            try {
                ByteArrayOutputStream plaintext = new ByteArrayOutputStream();
                state.write(plaintext, () -> {});
                put(INDEX, seal(crypto, "manifest-v1", plaintext.toByteArray()));
                put("/test/" + object, seal(crypto, "object-v1:" + object, data));
            } finally { crypto.clear(); }
        }
        WebDavProtocolState index() throws Exception {
            byte[] bytes = content.get(INDEX);
            WebDavCrypto crypto = WebDavCrypto.derive("test passphrase".toCharArray(), WebDavCrypto.readSalt(new ByteArrayInputStream(bytes)), () -> {});
            try {
                ByteArrayOutputStream plain = new ByteArrayOutputStream();
                crypto.open("manifest-v1", new ByteArrayInputStream(bytes), plain, WebDavTransport.MAX_MANIFEST, () -> {});
                return WebDavProtocolState.read(new ByteArrayInputStream(plain.toByteArray()), () -> {});
            } finally { crypto.clear(); }
        }
        private static byte[] seal(WebDavCrypto crypto, String context, byte[] data) throws Exception {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            crypto.seal(context, new ByteArrayInputStream(data), out, WebDavTransport.MAX_MANIFEST, () -> {});
            return out.toByteArray();
        }
        private final MockWebServer server = new MockWebServer();
        final Map<String, byte[]> content = new HashMap<>();
        private final Map<String, String> etags = new HashMap<>();
        private long counter;
        volatile boolean failNextUpdate, tamperObjects;
        volatile int rejected;
        volatile boolean conditionalIndex201;
        volatile String readbackMode;
        volatile int createdIndexUpdates, indexReadbacks;
        volatile Runnable onObject, afterPublish;
        Cloud() throws IOException {
            server.setDispatcher(new Dispatcher() {
                @Override public MockResponse dispatch(RecordedRequest request) { return exchange(request); }
            });
            server.start();
        }
        WebDavTransport transport() { return new WebDavTransport(new OkHttpClient(), server.url("/test/").toString(), "", ""); }
        private synchronized MockResponse exchange(RecordedRequest request) {
            String key = request.getRequestUrl().encodedPath();
            String method = request.getMethod();
            if ("GET".equals(method)) {
                byte[] bytes = content.get(key);
                if (bytes == null) return new MockResponse().setResponseCode(404);
                if (onObject != null && WebDavProtocolState.isId(key.substring(key.lastIndexOf('/') + 1))) onObject.run();
                if (tamperObjects && WebDavProtocolState.isId(key.substring(key.lastIndexOf('/') + 1))) {
                    bytes = bytes.clone(); bytes[bytes.length - 1] ^= 1;
                }
                if (conditionalIndex201 && createdIndexUpdates > 0 && key.endsWith("/dottyback-encrypted-v1")) {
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
                if (match != null && failNextUpdate) { failNextUpdate = false; rejected++; return new MockResponse().setResponseCode(412); }
                if (match != null && !match.equals(etags.get(key)) || "*".equals(request.getHeader("If-None-Match")) && content.containsKey(key))
                    return new MockResponse().setResponseCode(412);
                if (match == null && !"*".equals(request.getHeader("If-None-Match"))) return new MockResponse().setResponseCode(400);
                put(key, request.getBody().readByteArray());
                if (match != null) published(key);
                if (match != null && conditionalIndex201 && key.endsWith("/dottyback-encrypted-v1")) {
                    createdIndexUpdates++;
                    return new MockResponse().setResponseCode(201);
                }
                return new MockResponse().setResponseCode(match == null ? 201 : 204);
            }
            if ("MOVE".equals(method)) {
                String destination = okhttp3.HttpUrl.get(request.getHeader("Destination")).encodedPath();
                if (!"F".equals(request.getHeader("Overwrite")) || match == null || !match.equals(etags.get(key)) || content.containsKey(destination))
                    return new MockResponse().setResponseCode(412);
                put(destination, content.remove(key)); etags.remove(key);
                published(destination);
                return new MockResponse().setResponseCode(201);
            }
            return new MockResponse().setResponseCode(405);
        }
        private void published(String key) {
            if (!key.endsWith("/dottyback-encrypted-v1") || afterPublish == null) return;
            Runnable callback = afterPublish; afterPublish = null; callback.run();
        }
        private void put(String key, byte[] bytes) { content.put(key, bytes); etags.put(key, "\"" + (++counter) + "\""); }
        @Override public void close() throws IOException { server.close(); }
    }
}
