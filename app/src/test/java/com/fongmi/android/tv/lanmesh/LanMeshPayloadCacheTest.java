package com.fongmi.android.tv.lanmesh;

import com.fongmi.android.tv.webdav.SyncReplicaStore;
import com.fongmi.android.tv.webdav.WebDavJournal;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.File;
import java.nio.file.Files;
import java.security.MessageDigest;
import static org.junit.Assert.*;

public class LanMeshPayloadCacheTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    @Test public void disabledCacheSkipsPopulationAndVerifiesBeforeSkippingDownload() throws Exception {
        File dir = new File(temp.getRoot(), "objects");
        java.util.concurrent.atomic.AtomicBoolean enabled = new java.util.concurrent.atomic.AtomicBoolean();
        SyncReplicaStore store = new SyncReplicaStore(temp.getRoot(), () -> null, dir, (name, module) -> enabled.get());
        byte[] bytes = {4, 2};
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(bytes);
        var module = com.fongmi.android.tv.webdav.WebDavModule.KEEP;
        String name = "db/keep/local";
        assertFalse(store.needsPayload(name, module, hash, bytes.length));
        store.remember(name, module, hash, bytes, null);
        assertFalse(dir.exists());
        enabled.set(true);
        assertTrue(store.needsPayload(name, module, hash, bytes.length));
        store.remember(name, module, hash, bytes, null);
        assertFalse(store.needsPayload(name, module, hash, bytes.length));
        Files.write(new File(dir, WebDavJournal.hex(hash) + ".obj").toPath(), new byte[]{0,0});
        assertTrue(store.needsPayload(name, module, hash, bytes.length));
        enabled.set(false);
        assertFalse(store.needsPayload(name, module, hash, bytes.length));
    }

    @Test public void sameSizeCorruptionCannotConcealMissingPayload() throws Exception {
        File dir = temp.newFolder();
        byte[] data = {1,2,3};
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(data);
        File target = new File(dir, WebDavJournal.hex(digest) + ".obj");
        Files.write(target.toPath(), new byte[]{3,2,1});
        SyncReplicaStore store = new SyncReplicaStore(temp.getRoot(), () -> null, dir);
        store.cacheVerifiedPayload(digest, data, null);
        assertArrayEquals(data, Files.readAllBytes(target.toPath()));
    }
}
