package com.fongmi.android.tv.webdav;

import com.google.gson.JsonObject;

import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okio.Buffer;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.attribute.FileTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.fongmi.android.tv.webdav.WebDavPcSyncDocument.*;
import static org.junit.Assert.*;

public class WebDavPcMergeTest {
    private static final String PATH = "/dav/webhtv-pc-sync-v1.json";
    private static final String SOURCE = "https://catalog.example/list";
    private static final String LOCAL_ONLY_BINDING = "history:previous-episode-evidence";
    private static final WebDavPcSyncSelection HISTORY = new WebDavPcSyncSelection(true, false, false);
    private static final WebDavPcSyncSelection ALL = new WebDavPcSyncSelection(true, true, true);
    private static final WebDavCrypto.Check ALLOWED = () -> {};

    @Rule public TemporaryFolder folder = new TemporaryFolder();

    @Test public void retriesAgainstFreshPcEditsAndNeverReplacesUnselectedPayload() throws Exception {
        HistoryItem local = history("local", "Local", 30);
        HistoryItem first = history("pc1", "PC first", 10);
        HistoryItem second = history("pc2", "PC second", 11);
        FavoriteItem oldFavorite = favorite("old");
        FavoriteItem newFavorite = favorite("new");
        SubscriptionItem newestSubscription = subscription("Newest");
        Preferences newestPreferences = new Preferences(false, 1.25, .5, 41);
        try (Remote pc = new Remote(doc(Map.of(), items(oldFavorite), Map.of(), Map.of(), Map.of(), null))) {
            pc.competingWrite(412, doc(items(first), items(oldFavorite), Map.of("opaque-old", 25L), Map.of(), Map.of(), null));
            pc.competingWrite(409, doc(items(second), items(newFavorite), Map.of("opaque-new", 26L),
                    Map.of("unselected-tombstone", 27L), items(newestSubscription), newestPreferences));
            Projection android = new Projection(histories(local));
            android.captureSkipped = 1;
            File directory = folder.newFolder();
            WebDavPcRunResult result = engine(directory, pc, android).run(HISTORY, ALLOWED);
            assertTrue(result.diagnostic, result.success);
            assertEquals(2, result.conflicts);
            assertEquals(1, result.uploaded);
            assertEquals(0, result.downloaded);
            assertEquals(2, result.skipped);
            assertEquals(3, pc.puts);
            assertEquals(4, pc.reads); // Initial read, two CAS re-reads, byte-for-byte readback.
            assertEquals(items(local, second), pc.document().history);
            assertEquals(items(newFavorite), pc.document().favorites);
            assertEquals(items(newestSubscription), pc.document().subscriptions);
            assertEquals(newestPreferences, pc.document().preferences);
            assertEquals(Map.of("opaque-new", 26L), pc.document().historyTombstones);
            assertEquals(Map.of("unselected-tombstone", 27L), pc.document().favoriteTombstones);
            String json = new String(pc.bytes, StandardCharsets.UTF_8);
            assertFalse(json.contains(LOCAL_ONLY_BINDING));
            assertFalse(json.contains("https://video.example/"));
        }
    }

    @Test public void oldCloudOnlyRowsAndTombstonesAreNotReplayedIntoANewerDocument() throws Exception {
        HistoryItem cloudOnly = history("forgotten", "Old PC device", 90);
        HistoryItem currentPc = history("recreated", "Current PC value", 20);
        HistoryItem local = history("android", "New local value", 30);
        File directory = folder.newFolder();
        try (Remote pc = new Remote(doc(items(cloudOnly), Map.of(),
                Map.of("opaque-old", 100L, currentPc.matchKey(), 100L), Map.of(), Map.of(), null))) {
            assertTrue(engine(directory, pc, new Projection(empty())).run(HISTORY, ALLOWED).success);
            assertEquals(0, pc.puts);
            pc.set(doc(items(currentPc), Map.of(), Map.of("opaque-current", 19L), Map.of(), Map.of(), null));
            WebDavPcRunResult result = engine(directory, pc, new Projection(histories(local))).run(HISTORY, ALLOWED);
            assertTrue(result.diagnostic, result.success);
            assertEquals(items(local, currentPc), pc.document().history);
            assertEquals(Map.of("opaque-current", 19L), pc.document().historyTombstones);
            assertEquals(1, result.uploaded);
        }
    }

    @Test public void casRereadRebuildsAMissingFileWithCurrentLocalRowsOnly() throws Exception {
        HistoryItem knownLocal = history("local", "Still present", 10);
        HistoryItem pending = history("pending", "New local edit", 30);
        HistoryItem staleCloud = history("cloud", "PC-only", 17);
        File directory = folder.newFolder();
        try (Remote pc = new Remote(histories(knownLocal))) {
            assertTrue(engine(directory, pc, new Projection(histories(knownLocal))).run(HISTORY, ALLOWED).success);
            pc.set(doc(items(knownLocal, staleCloud), Map.of(), Map.of("opaque-old", 27L), Map.of(), Map.of(), null));
            pc.competingWrite(409, null); // PC removed/replaced the DAV collection state before Android's CAS.
            Projection android = new Projection(histories(knownLocal, pending));
            WebDavPcRunResult rebuild = engine(directory, pc, android).run(HISTORY, ALLOWED);
            assertTrue(rebuild.diagnostic, rebuild.success);
            assertEquals(1, rebuild.conflicts);
            assertEquals(2, rebuild.uploaded);
            assertEquals(items(knownLocal, pending), pc.document().history);
            assertTrue(pc.document().historyTombstones.isEmpty());
            assertEquals(1, pc.moves);

            pc.set(null);
            WebDavPcRunResult emptyRebuild = engine(directory, pc, new Projection(empty())).run(HISTORY, ALLOWED);
            assertTrue(emptyRebuild.diagnostic, emptyRebuild.success);
            assertEquals(0, emptyRebuild.uploaded);
            assertTrue(pc.document().history.isEmpty());
            assertTrue(pc.document().historyTombstones.isEmpty());
            assertEquals(2, pc.moves);

            pc.set(null);
            Projection locallyDeleted = new Projection(doc(items(knownLocal), Map.of(),
                    Map.of(knownLocal.matchKey(), knownLocal.updatedAt()), Map.of(), Map.of(), null));
            WebDavPcRunResult deletedRebuild = engine(directory, pc, locallyDeleted).run(HISTORY, ALLOWED);
            assertTrue(deletedRebuild.diagnostic, deletedRebuild.success);
            assertEquals(0, deletedRebuild.uploaded);
            assertTrue(pc.document().history.isEmpty());
            assertTrue(pc.document().historyTombstones.isEmpty());
        }
    }

    @Test public void equalTimeUsesPcJsonOrderingAndDeletionWinsAtEquality() throws Exception {
        HistoryItem local = history("same", "<local", 30);
        HistoryItem remote = history("same", "Remote", 30);
        HistoryItem removed = history("removed", "Must not resurrect", 30);
        FavoriteItem localFavorite = new FavoriteItem("vod", "site", "movie", "z-local", null, "", 13);
        FavoriteItem remoteFavorite = new FavoriteItem("vod", "site", "movie", "\u2028remote", null, "", 13);
        SubscriptionItem localSubscription = subscription("<local");
        SubscriptionItem remoteSubscription = subscription("Remote");
        Projection android = new Projection(doc(items(local, removed), items(localFavorite), Map.of(), Map.of(), items(localSubscription), null));
        try (Remote pc = new Remote(doc(items(remote), items(remoteFavorite), Map.of(removed.matchKey(), 30L), Map.of(), items(remoteSubscription), null))) {
            WebDavPcRunResult result = engine(folder.newFolder(), pc, android).run(ALL, ALLOWED);
            assertTrue(result.diagnostic, result.success);
            assertEquals(0, pc.puts);
            assertEquals(3, result.downloaded);
            assertEquals(1, result.deleted);
            assertEquals(items(remote), android.local.history);
            assertEquals(items(remoteFavorite), android.local.favorites);
            assertEquals(items(remoteSubscription), android.local.subscriptions);
        }
    }

    @Test public void restartKeepsOnlyConfirmedProjectionAndNeverTurnsAnUnmatchedRowIntoDeletion() throws Exception {
        HistoryItem exported = history("local", "Local", 30);
        HistoryItem unmatched = history("pc", "PC-only", 35);
        File directory = folder.newFolder();
        try (Remote pc = new Remote(histories(unmatched))) {
            Projection first = new Projection(histories(exported));
            assertTrue(engine(directory, pc, first).run(HISTORY, ALLOWED).success);
            assertEquals(1, pc.puts);

            Projection temporarilyAbsent = new Projection(WebDavPcSyncDocument.empty());
            WebDavPcRunResult result = engine(directory, pc, temporarilyAbsent).run(HISTORY, ALLOWED);
            assertTrue(result.diagnostic, result.success);
            assertEquals(items(exported), temporarilyAbsent.seenAcknowledged.history);
            assertEquals(Map.of(LOCAL_ONLY_BINDING, "confirmed-local-observation"), temporarilyAbsent.seenBindings);
            assertEquals(1, pc.puts);
            assertEquals(items(exported, unmatched), pc.document().history);
            assertTrue(pc.document().historyTombstones.isEmpty());

            Projection unsharedAccount = new Projection(WebDavPcSyncDocument.empty());
            assertTrue(engine(folder.newFolder(), pc, unsharedAccount).run(HISTORY, ALLOWED).success);
            assertTrue(unsharedAccount.seenAcknowledged.history.isEmpty());
            assertTrue(unsharedAccount.seenBindings.isEmpty());
        }
    }

    @Test public void onlyExplicitTombstonesSurviveRestartUntilANewerRecordWins() throws Exception {
        HistoryItem removed = history("old", "Before deletion", 20);
        File directory = folder.newFolder();
        try (Remote pc = new Remote(histories(removed))) {
            assertTrue(engine(directory, pc, new Projection(histories(removed))).run(HISTORY, ALLOWED).success);
            Projection deleted = new Projection(doc(Map.of(), Map.of(), Map.of(removed.matchKey(), 21L), Map.of(), Map.of(), null));
            assertTrue(engine(directory, pc, deleted).run(HISTORY, ALLOWED).success);
            assertEquals(Long.valueOf(21), pc.document().historyTombstones.get(removed.matchKey()));
            assertTrue(pc.document().history.isEmpty());

            pc.set(histories(removed)); // A stale PC writer cannot revive an acknowledged tombstone.
            Projection restarted = new Projection(WebDavPcSyncDocument.empty());
            assertTrue(engine(directory, pc, restarted).run(HISTORY, ALLOWED).success);
            assertTrue(pc.document().history.isEmpty());
            assertEquals(Long.valueOf(21), pc.document().historyTombstones.get(removed.matchKey()));

            HistoryItem resumed = history("old", "Newer progress", 22);
            pc.set(histories(resumed));
            assertTrue(engine(directory, pc, restarted).run(HISTORY, ALLOWED).success);
            assertEquals(items(resumed), pc.document().history);
            assertTrue(pc.document().historyTombstones.isEmpty());
        }
    }

    @Test public void neverAppliesOrAcknowledgesAfterThreeConflictsOrUnverifiedReadback() throws Exception {
        HistoryItem old = history("same", "Before", 10);
        HistoryItem changed = history("same", "Changed", 20);
        File directory = folder.newFolder();
        try (Remote pc = new Remote(histories(old))) {
            assertTrue(engine(directory, pc, new Projection(histories(old))).run(HISTORY, ALLOWED).success);
            Projection android = new Projection(histories(changed));
            pc.competingWrite(412, histories(old));
            pc.competingWrite(409, histories(old));
            pc.competingWrite(412, histories(old));
            WebDavPcRunResult conflict = engine(directory, pc, android).run(HISTORY, ALLOWED);
            assertFalse(conflict.success);
            assertEquals("pc_conflict", conflict.diagnostic);
            assertEquals(3, conflict.conflicts);
            assertEquals(3, pc.puts);
            assertEquals(0, android.applies);

            pc.alterReadback = true;
            WebDavPcRunResult unverified = engine(directory, pc, android).run(HISTORY, ALLOWED);
            assertFalse(unverified.success);
            assertEquals("pc_verify", unverified.diagnostic);
            assertEquals(0, unverified.uploaded);
            assertEquals(0, android.applies);
            assertEquals(items(old), android.seenAcknowledged.history);
            assertTrue(engine(directory, pc, android).run(HISTORY, ALLOWED).success);
            assertEquals(items(old), android.seenAcknowledged.history);
            assertEquals(4, pc.puts); // The first successful PUT landed; next run only reads it.
        }
    }

    @Test public void rechecksPrivacyBeforeApplyAndDoesNotAcknowledgeAConcurrentLocalEdit() throws Exception {
        HistoryItem old = history("same", "Before", 10);
        HistoryItem newer = history("same", "PC newer", 20);
        HistoryItem inProgress = history("same", "Android editing", 15);
        File directory = folder.newFolder();
        try (Remote pc = new Remote(histories(old))) {
            Projection android = new Projection(histories(old));
            assertTrue(engine(directory, pc, android).run(HISTORY, ALLOWED).success);
            pc.set(histories(newer));
            AtomicBoolean allowed = new AtomicBoolean(true);
            WebDavPcTransport transport = pc.transport();
            transport.setRequestsAllowed(allowed::get);
            int readsBefore = pc.reads;
            WebDavPcRunResult cancelled = new WebDavPcEngine(directory, transport, android).run(HISTORY, () -> {
                if (pc.reads > readsBefore) allowed.set(false);
            });
            assertFalse(cancelled.success);
            assertEquals("pc_cancelled", cancelled.diagnostic);
            assertEquals(1, android.applies); // No apply for cancelled run.
            assertEquals(items(old), android.local.history);

            android.mutateBeforeApply = histories(inProgress);
            assertTrue(engine(directory, pc, android).run(HISTORY, ALLOWED).success);
            assertEquals(items(inProgress), android.local.history);
            WebDavPcRunResult next = engine(directory, pc, android).run(HISTORY, ALLOWED);
            assertTrue(next.diagnostic, next.success);
            assertTrue(android.seenAcknowledged.history.isEmpty());
            assertEquals(items(newer), android.local.history);
            assertTrue(pc.document().historyTombstones.isEmpty());
            assertEquals(0, pc.puts);
        }
    }

    @Test public void verifiesAnUnwrittenRevisionAndAppliesTheNewlyObservedPcEdit() throws Exception {
        HistoryItem old = history("same", "Before", 10);
        HistoryItem newer = history("same", "Edited before apply", 20);
        try (Remote pc = new Remote(histories(old))) {
            pc.changeOnRead(2, histories(newer));
            Projection android = new Projection(histories(old));
            WebDavPcRunResult result = engine(folder.newFolder(), pc, android).run(HISTORY, ALLOWED);
            assertTrue(result.diagnostic, result.success);
            assertEquals(1, result.conflicts);
            assertEquals(1, result.downloaded);
            assertEquals(3, pc.reads);
            assertEquals(0, pc.puts);
            assertEquals(items(newer), android.local.history);
        }
    }

    @Test public void retriesANativeDeletionWithoutElevatingItsTimestamp() throws Exception {
        HistoryItem old = history("same", "Before deletion", 20);
        HistoryItem newer = history("same", "Recreated on PC", 22);
        WebDavPcSyncDocument deletion = doc(Map.of(), Map.of(), Map.of(old.matchKey(), 21L), Map.of(), Map.of(), null);
        try (Remote pc = new Remote(histories(old))) {
            pc.competingWrite(412, histories(old));
            pc.competingWrite(409, histories(newer));
            WebDavPcRunResult result = engine(folder.newFolder(), pc, new Projection(deletion)).run(HISTORY, ALLOWED);
            assertTrue(result.diagnostic, result.success);
            assertEquals(2, result.conflicts);
            assertEquals(0, result.uploaded);
            assertEquals(2, pc.putDocuments.size());
            for (WebDavPcSyncDocument attempt : pc.putDocuments) {
                assertEquals(Map.of(old.matchKey(), 21L), attempt.historyTombstones);
                assertTrue(attempt.history.isEmpty());
            }
            assertEquals(items(newer), pc.document().history);
        }
    }

    @Test public void anUnchangedRestartWritesNeitherRemoteNorJournal() throws Exception {
        HistoryItem value = history("same", "Known", 10);
        File directory = folder.newFolder();
        try (Remote pc = new Remote(histories(value))) {
            assertTrue(engine(directory, pc, new Projection(histories(value))).run(HISTORY, ALLOWED).success);
            File[] journal = directory.listFiles();
            assertNotNull(journal);
            assertEquals(1, journal.length);
            Files.setLastModifiedTime(journal[0].toPath(), FileTime.fromMillis(1_200_000));
            FileTime marker = Files.getLastModifiedTime(journal[0].toPath());
            assertTrue(engine(directory, pc, new Projection(histories(value))).run(HISTORY, ALLOWED).success);
            assertEquals(marker, Files.getLastModifiedTime(journal[0].toPath()));
            assertEquals(0, pc.puts);
        }
    }

    @Test public void aPrivacyChangeAfterApplyDoesNotReplaceThePreviousJournal() throws Exception {
        HistoryItem original = history("same", "Before", 10);
        HistoryItem change = history("same", "PC edit", 20);
        File directory = folder.newFolder();
        try (Remote pc = new Remote(histories(original))) {
            Projection android = new Projection(histories(original));
            assertTrue(engine(directory, pc, android).run(HISTORY, ALLOWED).success);
            pc.set(histories(change));
            WebDavPcTransport transport = pc.transport();
            android.afterApply = transport::cancel;
            WebDavPcRunResult cancelled = new WebDavPcEngine(directory, transport, android).run(HISTORY, ALLOWED);
            assertFalse(cancelled.success);
            assertEquals("pc_cancelled", cancelled.diagnostic);
            assertEquals(0, cancelled.downloaded);
            assertEquals(items(change), android.local.history);

            Projection resumed = new Projection(android.local);
            assertTrue(engine(directory, pc, resumed).run(HISTORY, ALLOWED).success);
            assertEquals(items(original), resumed.seenAcknowledged.history);
            assertEquals(0, pc.puts);
        }
    }

    @Test public void actualAdapterCountsOneSkippedLocalRowOnlyOnce() throws Exception {
        JsonObject unmatched = new JsonObject();
        unmatched.addProperty("cid", 73);
        WebDavDataStore local = (WebDavDataStore) Proxy.newProxyInstance(WebDavDataStore.class.getClassLoader(),
                new Class<?>[]{WebDavDataStore.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "transaction" -> { ((WebDavDataStore.Work) args[0]).run(); yield null; }
                    case "generation" -> "test-db";
                    case "preferences", "historyDeletions" -> Map.of();
                    case "rows" -> "History".equals(args[0]) ? List.of(unmatched) : List.of();
                    default -> throw new AssertionError(method);
                });
        try (Remote pc = new Remote(WebDavPcSyncDocument.empty())) {
            WebDavPcRunResult result = new WebDavPcEngine(folder.newFolder(), pc.transport(), new WebDavPcDataAdapter(local))
                    .run(HISTORY, ALLOWED);
            assertTrue(result.diagnostic, result.success);
            assertEquals(1, result.skipped);
            assertEquals(0, pc.puts);
        }
    }

    @Test public void malformedRemoteAndUnexpectedAdapterErrorsNeverLeakOrOverwrite() throws Exception {
        try (Remote pc = new Remote(WebDavPcSyncDocument.empty())) {
            pc.bytes = "{not-PC-json".getBytes(StandardCharsets.UTF_8);
            Projection android = new Projection(histories(history("same", "Local", 10)));
            WebDavPcRunResult invalid = engine(folder.newFolder(), pc, android).run(HISTORY, ALLOWED);
            assertFalse(invalid.success);
            assertEquals("pc_format", invalid.diagnostic);
            assertEquals(0, pc.puts);
            assertEquals(0, android.applies);
            android.failCapture = true;
            WebDavPcRunResult failed = engine(folder.newFolder(), pc, android).run(HISTORY, ALLOWED);
            assertEquals("pc_local", failed.diagnostic);
            WebDavPcRunResult unsafe = WebDavPcRunResult.failed("http://private.example/login?password=sensitive");
            assertFalse(unsafe.success);
            assertFalse(unsafe.diagnostic.contains("private"));
            assertFalse(unsafe.diagnostic.contains("sensitive"));
        }
    }

    private static WebDavPcEngine engine(File directory, Remote remote, Projection local) {
        return new WebDavPcEngine(directory, remote.transport(), local);
    }

    private static HistoryItem history(String id, String title, long time) {
        return new HistoryItem(WebDavPcSyncCodec.sourceDigest(SOURCE), "site", id, title, null, "player", "Episode",
                WebDavPcSyncCodec.episodeDigest("https://video.example/" + id), 2, 200, time, false, "", 0, "");
    }

    private static FavoriteItem favorite(String id) { return new FavoriteItem("vod", "site", id, id, null, "", 13); }

    private static SubscriptionItem subscription(String name) { return new SubscriptionItem(SOURCE, name, 42); }

    private static WebDavPcSyncDocument histories(HistoryItem... items) {
        return doc(items(items), Map.of(), Map.of(), Map.of(), Map.of(), null);
    }

    private static WebDavPcSyncDocument doc(Map<String, HistoryItem> history, Map<String, FavoriteItem> favorites,
            Map<String, Long> historyTombs, Map<String, Long> favoriteTombs, Map<String, SubscriptionItem> subscriptions,
            Preferences preferences) {
        return new WebDavPcSyncDocument(history, favorites, historyTombs, favoriteTombs, subscriptions, preferences);
    }

    @SafeVarargs private static <T> Map<String, T> items(T... values) {
        Map<String, T> out = new HashMap<>();
        for (T item : values) {
            String key = item instanceof HistoryItem h ? h.matchKey() : item instanceof FavoriteItem f ? f.matchKey() : ((SubscriptionItem) item).matchKey();
            out.put(key, item);
        }
        return out;
    }

    private static final class Projection extends WebDavPcDataAdapter {
        WebDavPcSyncDocument local;
        WebDavPcSyncDocument seenAcknowledged;
        Map<String, String> seenBindings;
        WebDavPcSyncDocument mutateBeforeApply;
        Runnable afterApply = () -> {};
        boolean failCapture;
        int applies, captureSkipped;

        Projection(WebDavPcSyncDocument local) {
            super((WebDavDataStore) Proxy.newProxyInstance(WebDavDataStore.class.getClassLoader(),
                    new Class<?>[]{WebDavDataStore.class}, (proxy, method, args) -> { throw new AssertionError(method); }));
            this.local = local;
        }

        @Override Snapshot capture(WebDavPcSyncSelection selection, WebDavPcSyncDocument acknowledged,
                Map<String, String> bindings, WebDavCrypto.Check check) throws Exception {
            check.run();
            if (failCapture) throw new IOException("http://private.example/login?password=sensitive");
            seenAcknowledged = acknowledged;
            seenBindings = bindings;
            return new Snapshot(local, local.history.isEmpty() ? Map.of() : Map.of(LOCAL_ONLY_BINDING, "confirmed-local-observation"), captureSkipped);
        }

        @Override ApplyResult apply(Snapshot expected, WebDavPcSyncDocument merged, WebDavPcSyncSelection selection,
                WebDavCrypto.Check check) throws Exception {
            check.run();
            applies++;
            if (mutateBeforeApply != null) {
                local = mutateBeforeApply;
                mutateBeforeApply = null;
            }
            if (local != expected.document) return new ApplyResult(0, 0, 1, new Snapshot(WebDavPcSyncDocument.empty(), Map.of(), 0));
            Map<String, HistoryItem> history = new HashMap<>(local.history);
            Map<String, FavoriteItem> favorites = new HashMap<>(local.favorites);
            Map<String, SubscriptionItem> subscriptions = new HashMap<>(local.subscriptions);
            int downloaded = 0, deleted = 0, skipped = 0;
            if (selection.history) {
                for (HistoryItem item : merged.history.values()) {
                    HistoryItem previous = history.get(item.matchKey());
                    if (previous == null) skipped++;
                    else if (!previous.equals(item)) { history.put(item.matchKey(), item); downloaded++; }
                }
                for (String key : merged.historyTombstones.keySet()) if (history.remove(key) != null) deleted++;
            }
            if (selection.favorites) for (FavoriteItem item : merged.favorites.values()) {
                if (!item.equals(favorites.put(item.matchKey(), item))) downloaded++;
            }
            if (selection.subscriptions) for (SubscriptionItem item : merged.subscriptions.values()) {
                if (!item.equals(subscriptions.put(item.matchKey(), item))) downloaded++;
            }
            local = doc(history, favorites, Map.of(), Map.of(), subscriptions, null);
            afterApply.run();
            return new ApplyResult(downloaded, deleted, skipped, new Snapshot(local, expected.bindings, 0));
        }
    }

    private static final class Remote implements AutoCloseable {
        private record Change(int code, WebDavPcSyncDocument document) {}
        private final MockWebServer server = new MockWebServer();
        private final Queue<Change> competing = new ArrayDeque<>();
        private final Map<Integer, WebDavPcSyncDocument> editsBeforeReads = new HashMap<>();
        final List<WebDavPcSyncDocument> putDocuments = new ArrayList<>();
        private volatile byte[] bytes;
        private volatile int version = 1;
        volatile int reads, puts, moves;
        private String temporaryPath;
        private byte[] temporaryBody;
        volatile boolean alterReadback;
        private boolean written;

        Remote(WebDavPcSyncDocument initial) throws IOException {
            bytes = WebDavPcSyncCodec.encode(initial);
            server.setDispatcher(new Dispatcher() {
                @Override public MockResponse dispatch(RecordedRequest request) {
                    if (!PATH.equals(request.getPath())) return temporary(request);
                    return switch (request.getMethod()) {
                        case "GET" -> fetch();
                        case "PUT" -> replace(request);
                        default -> new MockResponse().setResponseCode(405);
                    };
                }
            });
            server.start();
        }

        synchronized void competingWrite(int code, WebDavPcSyncDocument document) { competing.add(new Change(code, document)); }

        synchronized void changeOnRead(int read, WebDavPcSyncDocument document) { editsBeforeReads.put(read, document); }

        synchronized void set(WebDavPcSyncDocument document) throws IOException {
            bytes = document == null ? null : WebDavPcSyncCodec.encode(document);
            version++;
        }

        WebDavPcSyncDocument document() throws IOException { return WebDavPcSyncCodec.decode(bytes); }

        private synchronized MockResponse fetch() {
            WebDavPcSyncDocument change = editsBeforeReads.remove(++reads);
            if (change != null) {
                try { set(change); }
                catch (IOException e) { throw new AssertionError(e); }
            }
            byte[] response = bytes;
            if (response == null) return new MockResponse().setResponseCode(404);
            if (written && alterReadback) {
                response = Arrays.copyOf(bytes, bytes.length + 1);
                response[bytes.length] = ' ';
                alterReadback = false;
            }
            written = false;
            return new MockResponse().setBody(new Buffer().write(response)).setHeader("ETag", etag());
        }

        private synchronized MockResponse replace(RecordedRequest request) {
            puts++;
            if (bytes == null || !etag().equals(request.getHeader("If-Match"))) return new MockResponse().setResponseCode(412);
            byte[] proposed = request.getBody().readByteArray();
            try { putDocuments.add(WebDavPcSyncCodec.decode(proposed)); }
            catch (IOException e) { throw new AssertionError(e); }
            Change change = competing.poll();
            if (change != null) {
                try { set(change.document); }
                catch (IOException e) { throw new AssertionError(e); }
                return new MockResponse().setResponseCode(change.code);
            }
            bytes = proposed;
            version++;
            written = true;
            return new MockResponse().setResponseCode(204);
        }
        private synchronized MockResponse temporary(RecordedRequest request) {
            String path = request.getPath();
            String tag = "\"temporary\"";
            if (path == null || !path.matches("/dav/webhtv-pc-sync-upload-[a-f0-9]{24}[.]tmp")) {
                return new MockResponse().setResponseCode(404);
            }
            if ("PUT".equals(request.getMethod()) && "*".equals(request.getHeader("If-None-Match"))) {
                if (temporaryPath != null) return new MockResponse().setResponseCode(412);
                temporaryPath = path;
                temporaryBody = request.getBody().readByteArray();
                return new MockResponse().setResponseCode(201);
            }
            if (!path.equals(temporaryPath)) return new MockResponse().setResponseCode(404);
            if ("GET".equals(request.getMethod())) {
                return new MockResponse().setHeader("ETag", tag).setBody(new Buffer().write(temporaryBody));
            }
            if (!"MOVE".equals(request.getMethod()) || !tag.equals(request.getHeader("If-Match"))
                    || !server.url(PATH).toString().equals(request.getHeader("Destination"))
                    || !"F".equals(request.getHeader("Overwrite")) || bytes != null) {
                return new MockResponse().setResponseCode(412);
            }
            bytes = temporaryBody;
            temporaryPath = null;
            temporaryBody = null;
            version++;
            moves++;
            return new MockResponse().setResponseCode(201);
        }

        private String etag() { return "\"revision-" + version + "\""; }

        WebDavPcTransport transport() {
            return new WebDavPcTransport(new OkHttpClient.Builder().callTimeout(3, TimeUnit.SECONDS).build(),
                    server.url("/dav/").toString(), "", "");
        }

        @Override public void close() throws IOException { server.close(); }
    }
}
