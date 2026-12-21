package com.fongmi.android.tv.lanmesh;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.*;

public class LanMeshPeerStoreTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    private File cache() { return new File(temp.getRoot(), "peers.json"); }

    @Test public void manualEntriesNeverExceedSixtyFour() throws Exception {
        LanMeshPeerStore store = new LanMeshPeerStore(cache());
        for (int i = 1; i <= 70; i++) assertNotNull(store.addManual("192.168.1." + i, 9978, "TV"));
        assertEquals(64, store.all().size());
        assertEquals(64, new LanMeshPeerStore(cache()).all().size());
    }

    @Test public void refusesDnsPublicIpAndUrlSyntaxWithoutThrowing() {
        LanMeshPeerStore store = new LanMeshPeerStore(cache());
        String[] invalid = {null, "", "router.local", "localhost", "8.8.8.8", "2001:4860:4860::8888",
                "http://192.168.1.2", "user@192.168.1.2", "192.168.1.2/path", "192.168.1.2:80",
                "192.168.001.2", "192.168.1.2%wlan0", "[fd00::1]evil", "fd00::1%bad/zone"};
        for (String host : invalid) assertNull("rejected host: " + host, store.addManual(host, 9978, "TV"));
        assertNull(store.addManual("192.168.1.2", 0, "TV"));
        assertNull(store.addManual("192.168.1.2", 65536, "TV"));
        assertTrue(store.all().isEmpty());
        assertFalse(cache().exists());
    }

    @Test public void normalizesIpv6AndRemovesEndpointAndIdentityAliases() {
        LanMeshPeerStore store = new LanMeshPeerStore(cache());
        assertNotNull(store.addManual("[fd00::1]", 9978, "manual"));
        assertNotNull(store.upsert(new LanMeshPeerStore.Peer("temporary", "actor-a", "TV",
                "fd00:0:0:0:0:0:0:1", 9978, 10, 5, false, true)));
        assertEquals(1, store.all().size());
        LanMeshPeerStore.Peer paired = store.all().get(0);
        assertEquals("actor-a", paired.id);
        assertTrue(paired.manual);
        assertNotNull(store.upsert(new LanMeshPeerStore.Peer("alias", "actor-a", "TV",
                "fd00::2", 9978, 20, 10, false, true)));
        assertEquals(1, store.all().size());
        assertEquals("actor-a", store.all().get(0).id);
        assertNotNull(store.addManual("[fe80::1%3]", 9978, "scoped"));
        assertTrue(store.all().stream().anyMatch(p -> p.baseUrl().contains("%253]")));
        Set<String> endpoints = new HashSet<>();
        for (LanMeshPeerStore.Peer peer : store.all()) assertTrue(endpoints.add(peer.baseUrl()));
    }

    @Test public void restoredPeersAreOfflineAndDuplicateLoadEntriesAreCoalesced() throws Exception {
        String row = "{\"id\":\"a\",\"actorId\":\"a\",\"host\":\"192.168.1.2\",\"port\":9978,\"lastSeenAt\":123,\"online\":true}";
        Files.write(cache().toPath(), ("[" + row + "," + row + "]").getBytes(StandardCharsets.UTF_8));
        List<LanMeshPeerStore.Peer> peers = new LanMeshPeerStore(cache()).all();
        assertEquals(1, peers.size());
        assertFalse(peers.get(0).online);
        assertEquals(123, peers.get(0).lastSeenAt);
    }

    @Test public void malformedAndOversizedFilesFailSafeWithoutPartialPeers() throws Exception {
        String valid = "{\"id\":\"a\",\"host\":\"192.168.1.2\",\"port\":9978}";
        String[] bad = {"[" + valid + ",{\"id\":\"bad\"}]", "[" + valid + ",",
                "[" + valid.replace("192.168.1.2", "attacker.example") + "]",
                "[" + valid.replace("9978", "65536") + "]"};
        for (String json : bad) {
            Files.write(cache().toPath(), json.getBytes(StandardCharsets.UTF_8));
            assertTrue(new LanMeshPeerStore(cache()).all().isEmpty());
        }
        Files.write(cache().toPath(), new byte[65537]);
        assertTrue(new LanMeshPeerStore(cache()).all().isEmpty());
        StringBuilder tooMany = new StringBuilder("[");
        for (int i = 0; i < 65; i++) tooMany.append(i == 0 ? "" : ",").append(valid);
        tooMany.append(']');
        Files.write(cache().toPath(), tooMany.toString().getBytes(StandardCharsets.UTF_8));
        assertTrue(new LanMeshPeerStore(cache()).all().isEmpty());
    }

    @Test public void failedAtomicRenameDoesNotClaimSuccessOrKeepTemporaryFile() throws Exception {
        File directoryTarget = new File(temp.getRoot(), "not-a-cache");
        assertTrue(directoryTarget.mkdir());
        Files.write(new File(directoryTarget, "keep").toPath(), new byte[]{1});
        LanMeshPeerStore store = new LanMeshPeerStore(directoryTarget);
        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> store.addManual("192.168.1.2", 9978, "TV"));
        assertEquals("Unable to persist peer cache", error.getMessage());
        assertTrue(store.all().isEmpty());
        assertArrayEquals(new String[]{"not-a-cache"}, temp.getRoot().list());
        assertTrue(new File(directoryTarget, "keep").isFile());
    }

    @Test public void removeAndClearArePersistedAndOldStateSurvivesFailure() throws Exception {
        File target = cache();
        LanMeshPeerStore store = new LanMeshPeerStore(target);
        LanMeshPeerStore.Peer first = store.addManual("10.0.0.2", 9978, "TV");
        store.remove(first.id);
        assertTrue(new LanMeshPeerStore(target).all().isEmpty());
        store.addManual("10.0.0.3", 9978, "TV");
        Files.delete(target.toPath());
        assertTrue(target.mkdir());
        Files.write(new File(target, "keep").toPath(), new byte[]{1});
        assertThrows(IllegalStateException.class, store::clear);
        assertEquals(1, store.all().size());
        assertTrue(new File(target, "keep").isFile());
    }
}
