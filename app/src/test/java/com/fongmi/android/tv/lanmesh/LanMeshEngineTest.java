package com.fongmi.android.tv.lanmesh;

import com.fongmi.android.tv.webdav.SyncCoordinator;
import com.fongmi.android.tv.webdav.WebDavEngine;
import com.fongmi.android.tv.webdav.WebDavRunResult;
import com.fongmi.android.tv.webdav.WebDavTransport;
import com.fongmi.android.tv.webdav.SyncReplicaStore;
import com.fongmi.android.tv.webdav.WebDavAdapter;
import com.fongmi.android.tv.webdav.WebDavApplyResult;
import com.fongmi.android.tv.webdav.WebDavItem;
import com.fongmi.android.tv.webdav.WebDavJsonMaster;
import com.fongmi.android.tv.webdav.WebDavModule;
import com.fongmi.android.tv.webdav.WebDavProtocolState;
import com.fongmi.android.tv.webdav.WebDavSnapshot;

import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okio.Buffer;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.UUID;

import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;

import static org.junit.Assert.*;
import static com.fongmi.android.tv.webdav.WebDavProtocolState.*;

public class LanMeshEngineTest {
    private static final String LARGE_KEY = "synthetic/mpv-large";
    private static final Set<WebDavModule> ALL = EnumSet.allOf(WebDavModule.class);
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    private static String actor() { return UUID.randomUUID().toString(); }
    private static byte[] body(String value) { return value.getBytes(java.nio.charset.StandardCharsets.UTF_8); }

    private static SecretKey key() throws Exception {
        KeyGenerator generator = KeyGenerator.getInstance("AES");
        generator.init(256);
        return generator.generateKey();
    }

    private Node node(File directory) throws Exception {
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("Cannot create fixture directory");
        Adapter adapter = new Adapter();
        SecretKey replicaKey = key();
        SyncReplicaStore replicas = new SyncReplicaStore(new File(directory, "replicas"), () -> replicaKey);
        return new Node(directory, adapter, replicas, new LanMeshEngine(directory, replicas, adapter, actor(), () -> true));
    }

    private static final class Node implements AutoCloseable {
        final File directory;
        final Adapter adapter;
        final SyncReplicaStore replicas;
        final LanMeshEngine engine;
        Node(File directory, Adapter adapter, SyncReplicaStore replicas, LanMeshEngine engine) {
            this.directory=directory; this.adapter=adapter; this.replicas=replicas; this.engine=engine;
        }
        LanMeshEngine.Remote remote() {
            return new LanMeshEngine.Remote() {
                @Override public LanMeshProtocol.Index index(Set<WebDavModule> selected) throws Exception { return engine.snapshot(selected); }
                @Override public byte[] object(String key, String versionId, long offset, int limit) throws Exception { return engine.object(key, versionId, offset, limit); }
            };
        }
        @Override public void close() throws Exception { engine.close(); }
    }

    private static class Adapter implements WebDavAdapter, LanMeshEngine.Scope {
        final Set<String> blocked = new HashSet<>();
        @Override public boolean accepts(String key, WebDavModule module) { return !blocked.contains(key); }
        final Map<String, WebDavItem> items = new LinkedHashMap<>();
        final Map<String, WebDavJsonMaster.HistoryDeletion> events = new TreeMap<>();
        final Set<String> bindings = new HashSet<>();
        final Set<WebDavModule> incomplete = new HashSet<>();
        boolean historyEnabled = true;
        int historyMergeCalls;
        Runnable beforeApply;

        void put(String key, WebDavModule module, byte[] data, long modifiedAt, String binding) {
            items.put(key, new WebDavItem(key, module, data, modifiedAt, binding));
            if (!binding.isEmpty()) bindings.add(binding);
        }

        void putFile(String key, WebDavModule module, File file, long modifiedAt, String binding) {
            items.put(key, new WebDavItem(key, module, file, modifiedAt, binding));
            if (!binding.isEmpty()) bindings.add(binding);
        }

        @Override public WebDavSnapshot capture(Set<WebDavModule> selected) {
            Set<WebDavModule> complete = EnumSet.noneOf(WebDavModule.class);
            for (WebDavModule module : selected) if (module != WebDavModule.HISTORY || historyEnabled) complete.add(module);
            complete.removeAll(incomplete);
            Map<String, WebDavItem> visible = new LinkedHashMap<>();
            for (Map.Entry<String, WebDavItem> row : items.entrySet()) if (complete.contains(row.getValue().module)) visible.put(row.getKey(), row.getValue());
            return new WebDavSnapshot(visible, complete, Collections.emptyList(), bindings);
        }

        @Override public Map<String, WebDavJsonMaster.HistoryDeletion> historyDeletions(WebDavSnapshot expected) {
            return new TreeMap<>(events);
        }

        @Override public boolean mergeHistoryDeletions(Map<String, WebDavJsonMaster.HistoryDeletion> incoming, WebDavSnapshot expected) {
            if (!historyEnabled) return false;
            historyMergeCalls++;
            events.putAll(incoming);
            items.values().removeIf(item -> historyDeleted(item, incoming));
            return true;
        }

        @Override public boolean historyDeleted(WebDavItem item, Map<String, WebDavJsonMaster.HistoryDeletion> deletions) {
            return item.module == WebDavModule.HISTORY && deletions.values().stream().anyMatch(event ->
                    item.key.equals(event.historyKey) && item.modifiedAt <= event.deletedAt);
        }

        @Override public WebDavApplyResult apply(Map<String, WebDavItem> upserts, Set<String> deletes, WebDavSnapshot expected) throws Exception {
            if (beforeApply != null) { Runnable action = beforeApply; beforeApply = null; action.run(); }
            Set<String> applied = new HashSet<>();
            List<String> warnings = new ArrayList<>();
            Set<String> requested = new HashSet<>(upserts.keySet());
            requested.addAll(deletes);
            for (String key : requested) {
                WebDavItem before = expected.items.get(key), now = items.get(key);
                if (!same(before, now)) { warnings.add("changed locally"); continue; }
                if (deletes.contains(key)) items.remove(key);
                else items.put(key, upserts.get(key));
                applied.add(key);
            }
            return new WebDavApplyResult(applied, warnings);
        }

        private static boolean same(WebDavItem a, WebDavItem b) throws Exception {
            if (a == null || b == null) return a == b;
            return a.module == b.module && a.key.equals(b.key) && a.modifiedAt == b.modifiedAt
                    && a.binding.equals(b.binding) && Arrays.equals(hash(a), hash(b));
        }

        private static byte[] hash(WebDavItem item) throws Exception {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            if (item.data != null) return digest.digest(item.data);
            try (java.io.InputStream in = Files.newInputStream(item.file.toPath())) {
                byte[] buffer = new byte[32 * 1024]; int n; while ((n = in.read(buffer)) != -1) digest.update(buffer, 0, n);
            }
            return digest.digest();
        }
    }

    private static WebDavProtocolState.Version version(LanMeshProtocol.Index index, String key) {
        return index.entries().get(key).versions.get(0);
    }

    @Test public void firstCaptureCreatesMissingCacheBeforeCheckingFreeSpace() throws Exception {
        File root = temp.newFolder();
        File work = new File(root,"new-cache");
        Adapter data = new Adapter();
        data.put("synthetic/config", WebDavModule.CONFIG, new byte[]{1,2,3},1,"source");
        SecretKey key = key();
        SyncReplicaStore replicas = new SyncReplicaStore(new File(root,"replicas"),()->key);
        try (LanMeshEngine engine = new LanMeshEngine(work,replicas,data,actor(),()->true)) {
            assertFalse(work.exists());
            LanMeshProtocol.Index captured = engine.snapshot(EnumSet.of(WebDavModule.CONFIG));
            assertTrue(captured.entries().containsKey("synthetic/config"));
            assertTrue(new File(work,"objects").isDirectory());
        }
    }

    @Test public void syncsAllModulesChunksLargeFilesAndRelaysOfflineAfterOriginStops() throws Exception {
        Node a = node(temp.newFolder("a"));
        Node b = node(temp.newFolder("b"));
        Node c = node(temp.newFolder("c"));
        try {
            for (WebDavModule module : WebDavModule.values()) {
                String key = "synthetic/" + module.id();
                a.adapter.put(key, module, body("payload-" + module.id()), module.ordinal() + 1, "source-" + module.id());
            }
            byte[] large = new byte[2 * 1024 * 1024 + 19];
            for (int i = 0; i < large.length; i++) large[i] = (byte) (i * 31 + 7);
            File source = new File(a.directory, "large.bin");
            try (FileOutputStream out = new FileOutputStream(source)) { out.write(large); }
            a.adapter.putFile(LARGE_KEY, WebDavModule.MPV_CONFIG, source, 99, "source-mpv");

            LanMeshProtocol.Index original = a.engine.snapshot(ALL);
            WebDavProtocolState.Version originalFile = version(original, LARGE_KEY);
            assertEquals(ALL, original.modules());
            assertEquals(14, original.entries().size());
            assertTrue(originalFile.file);
            assertArrayEquals(Arrays.copyOfRange(large, 1024 * 1024, 1024 * 1024 + 512),
                    a.engine.object(LARGE_KEY, originalFile.id, 1024L * 1024, 512));
            assertThrows(IOException.class, () -> a.engine.object(LARGE_KEY, originalFile.id, -1, 10));
            assertThrows(IOException.class, () -> a.engine.object(LARGE_KEY, originalFile.id, 0, 1024 * 1024 + 1));

            final int[] requests = {0};
            LanMeshEngine.Remote counted = new LanMeshEngine.Remote() {
                @Override public LanMeshProtocol.Index index(Set<WebDavModule> selected) throws Exception { return a.engine.snapshot(selected); }
                @Override public byte[] object(String key, String versionId, long offset, int limit) throws Exception {
                    assertTrue(limit <= 1024 * 1024); requests[0]++; return a.engine.object(key, versionId, offset, limit);
                }
            };
            LanMeshEngine.SyncResult pulled = b.engine.sync(counted, ALL);
            assertTrue(pulled.warnings.toString(), pulled.success);
            assertEquals(ALL, pulled.changedModules);
            assertEquals(large.length, pulled.bytes);
            assertEquals(3, requests[0]);
            assertEquals(originalFile.clock, version(b.engine.snapshot(ALL), LARGE_KEY).clock);
            assertEquals(originalFile.id, version(b.engine.snapshot(ALL), LARGE_KEY).id);
            assertEquals(large.length, b.adapter.items.get(LARGE_KEY).file.length());

            long stableSequence = b.engine.snapshot(ALL).sequence();
            LanMeshEngine.SyncResult idle = b.engine.sync(counted, ALL);
            assertTrue(idle.warnings.toString(), idle.success);
            assertEquals(0, idle.bytes);
            assertEquals(0, requests[0] - 3);
            assertEquals(stableSequence, b.engine.snapshot(ALL).sequence());

            a.close();
            LanMeshEngine.SyncResult relayed = c.engine.sync(b.remote(), ALL);
            assertTrue(relayed.warnings.toString(), relayed.success);
            LanMeshProtocol.Index relayedIndex = c.engine.snapshot(ALL);
            assertEquals(originalFile.id, version(relayedIndex, LARGE_KEY).id);
            assertEquals(originalFile.clock, version(relayedIndex, LARGE_KEY).clock);
            assertArrayEquals(large, Files.readAllBytes(c.adapter.items.get(LARGE_KEY).file.toPath()));
        } finally { a.close(); b.close(); c.close(); }
    }

    @Test public void concurrentDeleteAndEditRetainBothOperationsThenRealEditDominates() throws Exception {
        Node a = node(temp.newFolder("a"));
        Node b = node(temp.newFolder("b"));
        try {
            String key = "synthetic/settings";
            a.adapter.put(key, WebDavModule.SETTINGS, body("base"), 1, "stable-source");
            assertTrue(b.engine.sync(a.remote(), ALL).success);

            a.adapter.put(key, WebDavModule.SETTINGS, body("edit-a"), 10, "stable-source");
            b.adapter.put(key, WebDavModule.SETTINGS, body("edit-b"), 20, "stable-source");
            assertTrue(a.engine.sync(b.remote(), ALL).success);
            assertTrue(b.engine.sync(a.remote(), ALL).success);
            assertEquals("edit-b", new String(b.adapter.items.get(key).data, java.nio.charset.StandardCharsets.UTF_8));

            LanMeshProtocol.Index beforeDelete = a.engine.snapshot(ALL);
            List<WebDavProtocolState.Version> concurrent = beforeDelete.entries().get(key).versions;
            assertEquals(2, concurrent.size());
            a.adapter.items.remove(key);
            b.adapter.put(key, WebDavModule.SETTINGS, body("edit-after-delete"), 30, "stable-source");
            assertTrue(a.engine.sync(b.remote(), ALL).success);
            assertTrue(b.engine.sync(a.remote(), ALL).success);
            LanMeshProtocol.Index conflicted = b.engine.snapshot(ALL);
            List<WebDavProtocolState.Version> afterConflict = conflicted.entries().get(key).versions;
            assertEquals(2, afterConflict.size());
            assertTrue(afterConflict.get(0).deleted() || afterConflict.get(1).deleted());
            assertFalse(b.adapter.items.containsKey(key));

            List<WebDavProtocolState.Version> observed = new ArrayList<>(afterConflict);
            b.adapter.put(key, WebDavModule.SETTINGS, body("real-edit"), 40, "stable-source");
            assertTrue(b.engine.sync(a.remote(), ALL).success);
            assertTrue(a.engine.sync(b.remote(), ALL).success);
            LanMeshProtocol.Index finalIndex = a.engine.snapshot(ALL);
            List<WebDavProtocolState.Version> finalVersions = finalIndex.entries().get(key).versions;
            assertEquals(1, finalVersions.size());
            for (WebDavProtocolState.Version prior : observed)
                assertTrue(WebDavProtocolState.dominates(finalVersions.get(0).clock, prior.clock));
            assertEquals("real-edit", new String(a.adapter.items.get(key).data, java.nio.charset.StandardCharsets.UTF_8));
        } finally { a.close(); b.close(); }
    }

    @Test public void changedBindingDoesNotBecomeDeletionAndHistoryWaitsForPrivacyReenable() throws Exception {
        Node a = node(temp.newFolder("a"));
        Node b = node(temp.newFolder("b"));
        try {
            String key = "synthetic/config";
            a.adapter.put(key, WebDavModule.CONFIG, body("content"), 1, "source-a");
            assertTrue(b.engine.sync(a.remote(), ALL).success);
            WebDavProtocolState.Version live = version(b.engine.snapshot(ALL), key);
            b.adapter.items.remove(key);
            b.adapter.bindings.clear(); b.adapter.bindings.add("source-b");
            LanMeshProtocol.Index afterSwitch = b.engine.snapshot(ALL);
            assertFalse(version(afterSwitch, key).deleted());
            assertEquals(live.id, version(afterSwitch, key).id);

            String deleteId = actor();
            a.adapter.events.put(deleteId, new WebDavJsonMaster.HistoryDeletion(deleteId, actor(), 0, "all", "", "", "", 50));
            LanMeshProtocol.Index withEvent = a.engine.snapshot(ALL);
            assertTrue(withEvent.historyDeletes().containsKey(deleteId));
            b.adapter.historyEnabled = false;
            int beforeDisabled = b.adapter.historyMergeCalls;
            LanMeshEngine.SyncResult disabled = b.engine.sync(a.remote(), ALL);
            assertFalse(disabled.changedModules.contains(WebDavModule.HISTORY));
            assertEquals(beforeDisabled, b.adapter.historyMergeCalls);
            b.adapter.historyEnabled = true;
            LanMeshEngine.SyncResult enabled = b.engine.sync(a.remote(), ALL);
            assertTrue(enabled.success);
            assertTrue(b.adapter.historyMergeCalls > beforeDisabled);
            assertTrue(b.adapter.events.containsKey(deleteId));
        } finally { a.close(); b.close(); }
    }

    @Test public void staleShortAndBadHashBodiesNeverReplaceLocalBaseline() throws Exception {
        for (String failure : Arrays.asList("stale", "short", "hash")) {
            Node a = node(temp.newFolder("a-" + failure));
            Node b = node(temp.newFolder("b-" + failure));
            try {
                String key = "synthetic/settings";
                a.adapter.put(key, WebDavModule.SETTINGS, body("base"), 1, "same-source");
                assertTrue(b.engine.sync(a.remote(), ALL).success);
                WebDavProtocolState.Version baseline = version(b.engine.snapshot(ALL), key);
                byte[] remoteBody = new byte[16 * 1024];
                for (int i = 0; i < remoteBody.length; i++) remoteBody[i] = (byte) (i * 17 + 3);
                a.adapter.put(key, WebDavModule.SETTINGS, remoteBody, 5, "same-source");
                LanMeshProtocol.Index remoteIndex = a.engine.snapshot(ALL);
                LanMeshEngine.Remote broken = new LanMeshEngine.Remote() {
                    @Override public LanMeshProtocol.Index index(Set<WebDavModule> selected) { return remoteIndex; }
                    @Override public byte[] object(String objectKey, String versionId, long offset, int limit) throws Exception {
                        if ("stale".equals(failure)) throw new IOException("stale object");
                        byte[] value = a.engine.object(objectKey, versionId, offset, limit);
                        if ("short".equals(failure)) return value.length == 0 ? value : Arrays.copyOf(value, value.length - 1);
                        if (value.length != 0) value[0] ^= 1;
                        return value;
                    }
                };
                LanMeshEngine.SyncResult failed = b.engine.sync(broken, ALL);
                assertFalse(failure, failed.success);
                assertFalse(failed.warnings.isEmpty());
                assertEquals(baseline.id, version(b.engine.snapshot(ALL), key).id);
                assertEquals("base", new String(b.adapter.items.get(key).data, java.nio.charset.StandardCharsets.UTF_8));
            } finally { a.close(); b.close(); }
        }
    }

    @Test public void blockedAliasIsNotReexportedDeletedOrImported() throws Exception {
        String key = "file/shared/TV/CustomCsp/fixture";
        Set<WebDavModule> selection = EnumSet.of(WebDavModule.SPIDER);
        try (Node a = node(temp.newFolder()); Node b = node(temp.newFolder())) {
            a.adapter.put(key, WebDavModule.CONFIG, body("data"), 1, "source");
            LanMeshProtocol.Index initial = a.engine.snapshot(ALL);
            String id = version(initial, key).id;
            a.adapter.blocked.add(key);
            a.adapter.items.remove(key);
            assertFalse(a.engine.snapshot(selection).entries().containsKey(key));
            assertEquals(id, a.replicas.load("", () -> {}).operation(key).id);
            assertThrows(IOException.class, () -> a.engine.object(key, id, 0, 4));
            b.adapter.blocked.add(key);
            LanMeshEngine.Remote incoming = new LanMeshEngine.Remote() {
                @Override public LanMeshProtocol.Index index(Set<WebDavModule> modules) { return initial; }
                @Override public byte[] object(String k, String v, long offset, int limit) { throw new AssertionError(); }
            };
            assertFalse(b.engine.sync(incoming, selection).success);
            assertTrue(b.adapter.items.isEmpty());
        }
    }

    @Test public void mockWebDavBridgesBothWaysWithoutReissuingCausalOperations() throws Exception {
        try (Node a = node(temp.newFolder()); Node b = node(temp.newFolder());
             Node c = node(temp.newFolder()); MockWebServer server = new MockWebServer()) {
            server.setDispatcher(new Dispatcher() {
                final Map<String, byte[]> payloads = new TreeMap<>();
                final Map<String, String> tags = new TreeMap<>();
                int counter;
                @Override public synchronized MockResponse dispatch(RecordedRequest request) {
                    String key = request.getRequestUrl().encodedPath();
                    byte[] existing = payloads.get(key);
                    String match = request.getHeader("If-Match");
                    if (match != null && !match.equals(tags.get(key))) return new MockResponse().setResponseCode(412);
                    if ("GET".equals(request.getMethod())) return existing == null ? new MockResponse().setResponseCode(404)
                            : new MockResponse().setHeader("ETag", tags.get(key)).setBody(new Buffer().write(existing));
                    if ("MOVE".equals(request.getMethod())) {
                        String destination = java.net.URI.create(request.getHeader("Destination")).getPath();
                        if (payloads.containsKey(destination)) return new MockResponse().setResponseCode(412);
                        payloads.put(destination, payloads.remove(key));
                        tags.put(destination, tags.remove(key));
                        return new MockResponse().setResponseCode(201);
                    }
                    if (!"PUT".equals(request.getMethod())) return new MockResponse().setResponseCode(405);
                    if (existing != null && match == null) return new MockResponse().setResponseCode(412);
                    payloads.put(key, request.getBody().readByteArray());
                    tags.put(key, Character.toString((char) 34) + (++counter) + (char) 34);
                    return new MockResponse().setResponseCode(existing == null ? 201 : 204);
                }
            });
            server.start();
            String root = server.url("/test/").toString();
            String key = "db/config/bridge";
            Set<WebDavModule> selected = EnumSet.of(WebDavModule.CONFIG);
            WebDavEngine bridge = webDav(b, root), cloud = webDav(c, root);
            byte[] payload = new byte[MAX_INLINE + 4];
            a.adapter.put(key, WebDavModule.CONFIG, payload, 12, "local");
            WebDavProtocolState.Version initial = version(a.engine.snapshot(selected), key);
            assertTrue(b.engine.sync(a.remote(), selected).success);
            assertTrue(bridge.run(selected, Collections.emptyMap()).success);
            assertTrue(cloud.run(selected, Collections.emptyMap()).success);
            WebDavProtocolState.Version fromCloud = version(c.engine.snapshot(selected), key);
            assertEquals(initial.id, fromCloud.id);
            assertEquals(initial.clock, fromCloud.clock);
            assertArrayEquals(payload, c.adapter.items.get(key).data);
            payload[0]++;
            c.adapter.put(key, WebDavModule.CONFIG, payload, 35, "local");
            assertTrue(cloud.run(selected, Collections.emptyMap()).success);
            WebDavProtocolState.Version edit = c.replicas.load("", () -> {}).operation(key);
            assertTrue(bridge.run(selected, Collections.emptyMap()).success);
            assertTrue(a.engine.sync(b.remote(), selected).success);
            assertEquals(edit.id, version(a.engine.snapshot(selected), key).id);
            assertEquals(edit.clock, version(a.engine.snapshot(selected), key).clock);
            assertArrayEquals(payload, a.adapter.items.get(key).data);
            WebDavRunResult idle = bridge.run(selected, Collections.emptyMap());
            assertTrue(idle.success);
            assertEquals(0, idle.uploaded);
            assertEquals(0, idle.downloaded);
        }
    }

    private WebDavEngine webDav(Node node, String endpoint) {
        return new WebDavEngine(new File(node.directory, "dav"), node.adapter,
                new WebDavTransport(endpoint, "", "", false), new char[0], "bridge", node.replicas);
    }

    @Test public void incompleteThenReenabledEmptySourceNeverMintsADelete() throws Exception {
        try (Node a = node(temp.newFolder()); Node b = node(temp.newFolder())) {
            String key = "db/config/one";
            a.adapter.put(key, WebDavModule.CONFIG, body("old"), 13, "same");
            String id = version(a.engine.snapshot(ALL), key).id;
            a.adapter.items.remove(key);
            a.adapter.incomplete.add(WebDavModule.CONFIG);
            assertFalse(a.engine.sync(b.remote(), ALL).success);
            a.adapter.incomplete.clear();
            for (int i = 0; i < 2; i++) {
                LanMeshProtocol.Index resumed = a.engine.snapshot(ALL);
                assertFalse(resumed.modules().contains(WebDavModule.CONFIG));
                assertEquals(id, a.replicas.load("", () -> {}).operation(key).id);
            }
        }
    }

    @Test public void historyDeletionTransactionsPreserveRemoteOperationAndBlockResurrection() throws Exception {
        try (Node a = node(temp.newFolder()); Node b = node(temp.newFolder()); Node c = node(temp.newFolder())) {
            String key = "db/history/one", deleteId = actor();
            a.adapter.put(key, WebDavModule.HISTORY, body("old"), 10, "local");
            assertTrue(b.engine.sync(a.remote(), ALL).success);
            assertTrue(c.engine.sync(a.remote(), ALL).success);
            b.adapter.put(key, WebDavModule.HISTORY, body("old"), 10, "local");
            b.engine.snapshot(ALL);
            a.adapter.events.put(deleteId, new WebDavJsonMaster.HistoryDeletion(deleteId, actor(), 0, "item", key, "s", "v", 20));
            a.adapter.items.remove(key);
            WebDavProtocolState.Version deleted = version(a.engine.snapshot(ALL), key);
            assertTrue(deleted.deleted());
            assertTrue(b.engine.sync(a.remote(), ALL).success);
            WebDavProtocolState.Version relayed = version(b.engine.snapshot(ALL), key);
            assertTrue(relayed.deleted());
            assertTrue(dominates(relayed.clock, deleted.clock));
            assertEquals(1, b.adapter.historyMergeCalls);
            assertTrue(b.adapter.events.containsKey(deleteId));
            c.adapter.put(key, WebDavModule.HISTORY, body("stale concurrent"), 11, "local");
            assertTrue(b.engine.sync(c.remote(), ALL).success);
            assertFalse(b.adapter.items.containsKey(key));
        }
    }

    @Test public void realEditCanReturnToPreviouslyLosingSibling() throws Exception {
        String key = "db/config/revert";
        try (Node a = node(temp.newFolder()); Node b = node(temp.newFolder())) {
            a.adapter.put(key, WebDavModule.CONFIG, body("first"), 1, "A");
            b.adapter.put(key, WebDavModule.CONFIG, body("second"), 2, "B");
            assertTrue(a.engine.sync(b.remote(), ALL).success);
            List<WebDavProtocolState.Version> siblings = a.engine.snapshot(ALL).entries().get(key).versions;
            assertEquals(2, siblings.size());
            a.adapter.put(key, WebDavModule.CONFIG, body("first"), 3, "A");
            List<WebDavProtocolState.Version> after = a.engine.snapshot(ALL).entries().get(key).versions;
            assertEquals(1, after.size());
            for (WebDavProtocolState.Version prior : siblings) assertTrue(dominates(after.get(0).clock, prior.clock));
        }
    }

    @Test public void boundedTransferResumeReusesExactVerifiedPartialBytes() throws Exception {
        byte[] content = new byte[2 * 1024 * 1024 + 31];
        for (int i = 0; i < content.length; i++) content[i] = (byte) (i * 13 + 7);
        try (Node a = node(temp.newFolder()); Node b = node(temp.newFolder())) {
            File file = new File(a.directory, "resume-source");
            try (FileOutputStream out = new FileOutputStream(file)) { out.write(content); }
            a.adapter.putFile(LARGE_KEY, WebDavModule.MPV_CONFIG, file, 7, "stable");
            LanMeshEngine.Remote interrupted = new LanMeshEngine.Remote() {
                @Override public LanMeshProtocol.Index index(Set<WebDavModule> modules) throws Exception { return a.engine.snapshot(modules); }
                @Override public byte[] object(String key, String versionId, long offset, int limit) throws Exception {
                    if (offset != 0) throw new IOException("simulated connection loss after first verified range");
                    return a.engine.object(key, versionId, offset, limit);
                }
            };
            assertFalse(b.engine.sync(interrupted, ALL).success);
            LanMeshProtocol.Index index = a.engine.snapshot(ALL);
            final int[] resumedOffset = {-1};
            LanMeshEngine.Remote resumed = new LanMeshEngine.Remote() {
                @Override public LanMeshProtocol.Index index(Set<WebDavModule> modules) { return index; }
                @Override public byte[] object(String key, String versionId, long offset, int limit) throws Exception {
                    if (resumedOffset[0] < 0) resumedOffset[0] = (int) offset;
                    return a.engine.object(key, versionId, offset, limit);
                }
            };
            LanMeshEngine.SyncResult done = b.engine.sync(resumed, ALL);
            assertTrue(done.warnings.toString(), done.success);
            assertEquals(1024 * 1024, resumedOffset[0]);
            assertArrayEquals(content, Files.readAllBytes(b.adapter.items.get(LARGE_KEY).file.toPath()));
        }
    }

    @Test public void localEditDuringApplyIsRetainedAndDoesNotAcknowledgePeer() throws Exception {
        try (Node a = node(temp.newFolder()); Node b = node(temp.newFolder())) {
            String key = "synthetic/config-race";
            a.adapter.put(key, WebDavModule.CONFIG, body("old"), 1, "stable");
            assertTrue(b.engine.sync(a.remote(), ALL).success);
            a.adapter.put(key, WebDavModule.CONFIG, body("remote edit"), 20, "stable");
            b.adapter.beforeApply = () -> b.adapter.put(key, WebDavModule.CONFIG, body("local racing edit"), 30, "stable");
            LanMeshEngine.SyncResult raced = b.engine.sync(a.remote(), ALL);
            assertFalse(raced.success);
            assertEquals("local racing edit", new String(b.adapter.items.get(key).data, java.nio.charset.StandardCharsets.UTF_8));
            assertNotEquals(version(a.engine.snapshot(ALL), key).id, b.replicas.load("", () -> {}).operation(key).id);
        }
    }

    @Test public void legacySpiderPreferenceNormalizesToLocalSettingsOwner() throws Exception {
        byte[] keyDigest = MessageDigest.getInstance("SHA-256").digest("[\"pref\",\"theme_mode\"]".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder();
        for (byte b : keyDigest) hex.append(String.format("%02x", b & 255));
        String legacyKey = "pref/" + hex;
        assertEquals(WebDavModule.SETTINGS, WebDavModule.syncOwner(legacyKey, WebDavModule.SPIDER));
        byte[] remoteBytes = body("dark");
        byte[] remoteHash = MessageDigest.getInstance("SHA-256").digest(remoteBytes);
        String peerActor = UUID.randomUUID().toString();
        String versionId = UUID.randomUUID().toString();
        SortedMap<String, Long> clock = new TreeMap<>();
        clock.put(peerActor, 1L);
        WebDavProtocolState.Version raw = new WebDavProtocolState.Version(versionId, clock, UUID.randomUUID().toString(), remoteHash, remoteBytes.length, 50L, false, remoteBytes);
        String objectId = LanMeshProtocol.portableObjectId(legacyKey, WebDavModule.SPIDER, raw);
        WebDavProtocolState.Version portable = new WebDavProtocolState.Version(versionId, clock, objectId, remoteHash, remoteBytes.length, 50L, false, remoteBytes);
        Map<String, WebDavProtocolState.Entry> spiderOnlyEntries = new TreeMap<>();
        spiderOnlyEntries.put(legacyKey, new WebDavProtocolState.Entry(WebDavModule.SPIDER, Collections.singletonList(portable)));
        LanMeshProtocol.Index spiderOnlyIndex = new LanMeshProtocol.Index(peerActor, 1L, EnumSet.of(WebDavModule.SPIDER), spiderOnlyEntries, Collections.emptyMap());
        LanMeshProtocol.Index bothModulesIndex = new LanMeshProtocol.Index(peerActor, 2L, EnumSet.of(WebDavModule.SPIDER, WebDavModule.SETTINGS), spiderOnlyEntries, Collections.emptyMap());
        try (Node local = node(temp.newFolder())) {
            local.adapter.put(legacyKey, WebDavModule.SETTINGS, body("light"), 10L, "stable");
            LanMeshEngine.Remote spiderOnlyPeer = new LanMeshEngine.Remote() {
                @Override public LanMeshProtocol.Index index(Set<WebDavModule> modules) { return spiderOnlyIndex; }
                @Override public byte[] object(String key, String id, long offset, int limit) { throw new AssertionError(); }
            };
            assertTrue(local.engine.sync(spiderOnlyPeer, ALL).success);
            assertEquals("light", new String(local.adapter.items.get(legacyKey).data, java.nio.charset.StandardCharsets.UTF_8));
            LanMeshEngine.Remote fullPeer = new LanMeshEngine.Remote() {
                @Override public LanMeshProtocol.Index index(Set<WebDavModule> modules) { return bothModulesIndex; }
                @Override public byte[] object(String key, String id, long offset, int limit) { throw new AssertionError(); }
            };
            LanMeshEngine.SyncResult synced = local.engine.sync(fullPeer, ALL);
            assertTrue(synced.warnings.toString(), synced.success);
            assertEquals("dark", new String(local.adapter.items.get(legacyKey).data, java.nio.charset.StandardCharsets.UTF_8));
            assertEquals(WebDavModule.SETTINGS, local.adapter.items.get(legacyKey).module);
        }
    }

    @Test public void prepareSourceAliasesRecapturesBeforeApplyAndKeepReferencedProtectsConfig() throws Exception {
        String aliasKey = "db/config/alias-remote";
        String keepKey = "db/config/keep-referenced";
        final int[] aliasPrepCalls = {0};
        final boolean[] prepared = {false};
        try (Node remote = node(temp.newFolder())) {
            remote.adapter.put(aliasKey, WebDavModule.CONFIG, body("remote-cfg"), 10L, "R");
            remote.adapter.put(keepKey, WebDavModule.CONFIG, body("shared-cfg"), 10L, "R");
            File localDir = temp.newFolder();
            SecretKey localKey = key();
            SyncReplicaStore localReplicas = new SyncReplicaStore(new File(localDir, "replicas"), () -> localKey);
            Adapter localAdapter = new Adapter() {
                @Override public boolean prepareSourceAliases(Map<String, WebDavItem> incoming, WebDavSnapshot expected) {
                    if (!prepared[0] && incoming.containsKey(aliasKey)) {
                        aliasPrepCalls[0]++;
                        prepared[0] = true;
                        put(aliasKey, WebDavModule.CONFIG, body("projected-old"), 1L, "L");
                        return true;
                    }
                    return false;
                }
                @Override public boolean keepReferencedSource(String key, WebDavSnapshot expected) {
                    return keepKey.equals(key) && expected.items.containsKey(keepKey);
                }
            };
            try (LanMeshEngine localEngine = new LanMeshEngine(localDir, localReplicas, localAdapter, actor(), () -> true)) {
                LanMeshEngine.SyncResult first = localEngine.sync(remote.remote(), EnumSet.of(WebDavModule.CONFIG));
                assertTrue(first.warnings.toString(), first.success);
                assertEquals(1, aliasPrepCalls[0]);
                assertEquals("remote-cfg", new String(localAdapter.items.get(aliasKey).data, java.nio.charset.StandardCharsets.UTF_8));
                remote.adapter.items.remove(keepKey);
                assertTrue(remote.engine.snapshot(EnumSet.of(WebDavModule.CONFIG)).entries().get(keepKey).versions.get(0).deleted());
                LanMeshEngine.SyncResult second = localEngine.sync(remote.remote(), EnumSet.of(WebDavModule.CONFIG));
                assertTrue(second.warnings.toString(), second.success);
                assertTrue(localAdapter.items.containsKey(keepKey));
                assertFalse(localEngine.snapshot(EnumSet.of(WebDavModule.CONFIG)).entries().get(keepKey).versions.get(0).deleted());
            }
        }
    }
}
