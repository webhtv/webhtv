package com.fongmi.android.tv.lanmesh;

import com.fongmi.android.tv.server.Nano;
import com.fongmi.android.tv.webdav.*;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.crypto.KeyGenerator;
import java.io.File;
import java.nio.file.Files;
import java.util.*;

import static org.junit.Assert.*;

public class LanMeshRelayTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private final byte[] secret = LanMeshCrypto.generateGroupSecret();
    private static final Set<WebDavModule> SCOPE = EnumSet.of(WebDavModule.KEEP, WebDavModule.SPIDER);
    private static final String ITEM = "db/keep/one", FILE = "file/shared/TV/list.txt";

    private final class Node implements WebDavAdapter, LanMeshProcess.Endpoint, AutoCloseable {
        final String actor = UUID.randomUUID().toString();
        final Map<String,WebDavItem> items = new HashMap<>();
        final Nano http = new Nano(0);
        final LanMeshEngine engine;
        final LanMeshProcess process;
        boolean active = true;

        Node() throws Exception {
            File root = temp.newFolder();
            var key = KeyGenerator.getInstance("AES").generateKey();
            var replicas = new SyncReplicaStore(new File(root, "sync"), () -> key);
            engine = new LanMeshEngine(root, replicas, this, actor, this::allowed);
            process = new LanMeshProcess(actor, "Fixture", secret, this);
            http.setMesh(process);
            http.start(5000);
        }

        @Override public boolean allowed() { return active; }
        @Override public Set<WebDavModule> modules() { return SCOPE; }
        @Override public LanMeshProtocol.Index index(Set<WebDavModule> modules) throws Exception { return engine.snapshot(modules); }
        @Override public byte[] object(String key, String version, long offset, int limit) throws Exception {
            return engine.object(key, version, offset, limit);
        }
        @Override public void notified(String host, int port, String id, String name, String digest) {}
        @Override public WebDavSnapshot capture(Set<WebDavModule> modules) {
            return new WebDavSnapshot(items, modules, List.of(), Set.of("scope"));
        }
        @Override public WebDavApplyResult apply(Map<String,WebDavItem> updates, Set<String> deletes, WebDavSnapshot expected) throws Exception {
            Set<String> applied = new HashSet<>(deletes);
            for (String key : deletes) items.remove(key);
            for (WebDavItem item : updates.values()) {
                if (item.file != null) {
                    File copy = temp.newFile();
                    Files.copy(item.file.toPath(), copy.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    items.put(item.key, new WebDavItem(item.key, item.module, copy, item.modifiedAt, "scope"));
                } else items.put(item.key, new WebDavItem(item.key, item.module, item.data, item.modifiedAt, "scope"));
                applied.add(item.key);
            }
            return new WebDavApplyResult(applied, Collections.emptyList());
        }
        LanMeshEngine.SyncResult pull(Node remote) throws Exception {
            try (var client = new LanMeshClient("127.0.0.1", remote.http.getListeningPort(), actor, "Fixture", secret, remote.actor)) {
                var result = engine.sync(client, SCOPE);
                assertTrue(result.warnings.toString(), result.success);
                return result;
            }
        }
        @Override public void close() throws Exception {
            active = false; process.close(); http.stop(); engine.close();
        }
    }

    @Test public void encryptedOfflineRelayAndReverseDeletionKeepAuthor() throws Exception {
        byte[] content = new byte[1024 * 1024 + 33];
        new Random(8).nextBytes(content);
        try (Node b = new Node(); Node c = new Node()) {
            String author;
            try (Node a = new Node()) {
                author = a.actor;
                File f = temp.newFile();
                Files.write(f.toPath(), content);
                a.items.put(FILE, new WebDavItem(FILE, WebDavModule.SPIDER, f, 1, "scope"));
                a.items.put(ITEM, new WebDavItem(ITEM, WebDavModule.KEEP, new byte[]{42}, 1, "scope"));
                assertEquals(2, b.pull(a).received);
            }
            assertEquals(2, c.pull(b).received);
            assertArrayEquals(content, Files.readAllBytes(c.items.get(FILE).file.toPath()));
            assertArrayEquals(new byte[]{42}, c.items.get(ITEM).data);
            assertEquals(Set.of(author), c.index(SCOPE).entries().get(ITEM).versions.get(0).clock.keySet());
            assertEquals(0, c.pull(b).bytes);
            c.items.remove(ITEM);
            assertEquals(1, b.pull(c).deleted);
            assertFalse(b.items.containsKey(ITEM));
        }
    }
}
