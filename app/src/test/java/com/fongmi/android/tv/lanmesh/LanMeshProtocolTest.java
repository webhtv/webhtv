package com.fongmi.android.tv.lanmesh;

import com.fongmi.android.tv.webdav.WebDavJsonMaster;
import com.fongmi.android.tv.webdav.WebDavModule;
import com.fongmi.android.tv.webdav.WebDavProtocolState;

import org.junit.Test;

import java.io.IOException;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

import static org.junit.Assert.*;

public class LanMeshProtocolTest {
    private static final String ACTOR = "00000000-0000-0000-0000-000000000001";
    private static final String VERSION = "00000000-0000-0000-0000-000000000002";
    private static final String OBJECT = "00000000-0000-0000-0000-000000000003";

    private static SortedMap<String, Long> clock(String actor, long value) {
        SortedMap<String, Long> result = new TreeMap<>();
        result.put(actor, value);
        return result;
    }

    private static WebDavProtocolState.Version version(String id, String object, byte[] body) throws Exception {
        return new WebDavProtocolState.Version(id, clock(ACTOR, 1), object,
                MessageDigest.getInstance("SHA-256").digest(body), body.length, 10, false, body);
    }

    @Test public void encodesAllThirteenModulesDeterministicallyAndRoundTripsPortableOperations() throws Exception {
        EnumSet<WebDavModule> modules = EnumSet.allOf(WebDavModule.class);
        Map<String, WebDavProtocolState.Entry> entries = new TreeMap<>();
        for (WebDavModule module : modules) {
            String key = "synthetic/" + module.id();
            byte[] body = module.id().getBytes(java.nio.charset.StandardCharsets.UTF_8);
            String id = String.format(java.util.Locale.ROOT, "00000000-0000-0000-0000-%012d", module.ordinal() + 1L);
            entries.put(key, new WebDavProtocolState.Entry(module, Collections.singletonList(version(id, OBJECT, body))));
        }
        String deleteId = "00000000-0000-0000-0000-000000000004";
        WebDavJsonMaster.HistoryDeletion deletion = new WebDavJsonMaster.HistoryDeletion(
                deleteId, ACTOR, 0, "item", "history-key", "site", "vod", 11);
        LanMeshProtocol.Index source = new LanMeshProtocol.Index(ACTOR, 9, modules, entries, Collections.singletonMap(deleteId, deletion));

        byte[] first = LanMeshProtocol.encode(source);
        byte[] second = LanMeshProtocol.encode(source);
        assertArrayEquals(first, second);
        LanMeshProtocol.Index decoded = LanMeshProtocol.decode(first);
        assertEquals(modules, decoded.modules());
        assertEquals(entries.size(), decoded.entries().size());
        WebDavProtocolState.Version original = entries.get("synthetic/config").versions.get(0);
        WebDavProtocolState.Version portable = decoded.entries().get("synthetic/config").versions.get(0);
        assertEquals("00000000-0000-0000-0000-000000000001", portable.id);
        assertEquals(LanMeshProtocol.portableObjectId("synthetic/config", WebDavModule.CONFIG, original), portable.object);
        assertNotEquals(original.object, portable.object);
        assertEquals(deleteId, decoded.historyDeletes().get(deleteId).id);
        assertEquals(LanMeshProtocol.digest(source), LanMeshProtocol.digest(decoded));
        assertEquals(modules.size(), LanMeshProtocol.moduleDigests(decoded).size());
    }

    @Test public void operationDigestIgnoresPeerSequenceAndOpaqueStorageReference() throws Exception {
        byte[] body = "same".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        WebDavProtocolState.Version original = version(VERSION, OBJECT, body);
        WebDavProtocolState.Version relocated = version(VERSION, "00000000-0000-0000-0000-000000000099", body);
        Map<String, WebDavProtocolState.Entry> entriesA = Collections.singletonMap("synthetic/config",
                new WebDavProtocolState.Entry(WebDavModule.CONFIG, Collections.singletonList(original)));
        Map<String, WebDavProtocolState.Entry> entriesB = Collections.singletonMap("synthetic/config",
                new WebDavProtocolState.Entry(WebDavModule.CONFIG, Collections.singletonList(relocated)));
        LanMeshProtocol.Index a = new LanMeshProtocol.Index(ACTOR, 1, Collections.singleton(WebDavModule.CONFIG), entriesA, Collections.emptyMap());
        LanMeshProtocol.Index b = new LanMeshProtocol.Index("00000000-0000-0000-0000-000000000010", 42,
                Collections.singleton(WebDavModule.CONFIG), entriesB, Collections.emptyMap());
        assertEquals(LanMeshProtocol.digest(a), LanMeshProtocol.digest(b));
        assertEquals(LanMeshProtocol.moduleDigests(a), LanMeshProtocol.moduleDigests(b));
    }

    @Test public void rejectsDuplicateVersionIdsAndNoncanonicalOwnership() throws Exception {
        byte[] body = new byte[]{1};
        Map<String, WebDavProtocolState.Entry> duplicate = new TreeMap<>();
        duplicate.put("one", new WebDavProtocolState.Entry(WebDavModule.CONFIG, Collections.singletonList(version(VERSION, OBJECT, body))));
        duplicate.put("two", new WebDavProtocolState.Entry(WebDavModule.CONFIG, Collections.singletonList(version(VERSION, OBJECT, body))));
        LanMeshProtocol.Index duplicatedIds = new LanMeshProtocol.Index(ACTOR, 0, Collections.singleton(WebDavModule.CONFIG), duplicate, Collections.emptyMap());
        assertThrows(IOException.class, () -> LanMeshProtocol.encode(duplicatedIds));

        Map<String, WebDavProtocolState.Entry> wrongOwner = Collections.singletonMap("pref/cache/not-a-digest",
                new WebDavProtocolState.Entry(WebDavModule.WEB_HOME, Collections.singletonList(version(VERSION, OBJECT, body))));
        LanMeshProtocol.Index invalidOwner = new LanMeshProtocol.Index(ACTOR, 0, Collections.singleton(WebDavModule.WEB_HOME), wrongOwner, Collections.emptyMap());
        assertThrows(IOException.class, () -> LanMeshProtocol.encode(invalidOwner));
    }

    @Test public void rejectsOversizeMetadataBeforeDecodingOrAllocation() throws Exception {
        byte[] oversized = new byte[16 * 1024 * 1024 + 1];
        assertThrows(IOException.class, () -> LanMeshProtocol.decode(oversized));

        Map<String, WebDavProtocolState.Entry> tooMany = new TreeMap<>();
        for (int i = 0; i <= WebDavProtocolState.MAX_ITEMS; i++) {
            String key = String.format(java.util.Locale.ROOT, "synthetic/%05d", i);
            String id = String.format(java.util.Locale.ROOT, "00000000-0000-0000-0000-%012d", i + 100L);
            tooMany.put(key, new WebDavProtocolState.Entry(WebDavModule.CONFIG,
                    Collections.singletonList(new WebDavProtocolState.Version(id, clock(ACTOR, 1), null, null, 0, 0, false))));
        }
        LanMeshProtocol.Index overCount = new LanMeshProtocol.Index(ACTOR, 0, Collections.singleton(WebDavModule.CONFIG), tooMany, Collections.emptyMap());
        assertThrows(IOException.class, () -> LanMeshProtocol.encode(overCount));
    }
}
