package com.fongmi.android.tv.webdav;

import org.junit.Test;
import java.io.*;
import java.util.*;
import static org.junit.Assert.*;
import static com.fongmi.android.tv.webdav.WebDavProtocolState.*;

public class WebDavProtocolStateTest {
    @Test public void rejectsUnknownFormatsModulesDuplicateKeysAndOversizedPayloads() throws Exception {
        assertThrows(IOException.class, () -> read(new byte[] {1, 2, 3, 4}));
        assertThrows(IOException.class, () -> read(manifest("notAModule", "key", 0, 1)));
        assertThrows(IOException.class, () -> read(manifest("settings", "key", MAX_DATA + 1, 1)));
        assertThrows(IOException.class, () -> read(manifest("settings", "key", 0, 2)));
        assertThrows(IOException.class, () -> read(manifest("settings", "file/shared/TV/CustomCsp/a", 0, 1)));
        byte[] valid = manifest("settings", "key", 0, 1);
        assertEquals(1, read(valid).entries.size());
        assertThrows(IOException.class, () -> read(Arrays.copyOf(valid, valid.length + 1)));
        assertThrows(IOException.class, () -> read(Arrays.copyOf(valid, valid.length - 1)));
    }

    @Test public void canonicalAliasPolicyRejectsSpoofedOwnersAndNonHashKeys() {
        Set<WebDavModule> all = EnumSet.allOf(WebDavModule.class);
        assertFalse(WebDavModule.enables("pref/cache/not-a-hash", WebDavModule.WEB_HOME, all));
        assertFalse(WebDavModule.enables("pref/accounts", WebDavModule.LOGIN_STATE, all));
        assertFalse(WebDavModule.enables("file/shared/TV/CustomCsp/a", WebDavModule.SPIDER, all));
        assertFalse(WebDavModule.enables("file/shared/TV/CustomCsp-lookalike/a", WebDavModule.CONFIG, Collections.singleton(WebDavModule.SPIDER)));
        assertTrue(WebDavModule.enables("file/shared/TV/CustomCsp", WebDavModule.CONFIG, Collections.singleton(WebDavModule.SPIDER)));
    }

    @Test public void vectorJoinPreservesConcurrentActorsAndRejectsActorOverflow() throws Exception {
        SortedMap<String, Long> a = new TreeMap<>(), b = new TreeMap<>();
        a.put(newId(), 2L); b.put(newId(), 1L);
        assertFalse(dominates(a, b)); assertFalse(dominates(b, a));
        Version first = new Version(newId(), a, null, null, 0, 0, false);
        Version second = new Version(newId(), b, null, null, 0, 0, false);
        SortedMap<String, Long> both = join(Arrays.asList(first, second));
        assertTrue(dominates(both, a)); assertTrue(dominates(both, b));
        for (int i = 0; i < MAX_ACTORS; i++) b.put(newId(), 1L);
        assertThrows(IOException.class, () -> join(Arrays.asList(first, second)));
    }

    private static WebDavProtocolState read(byte[] data) throws IOException {
        return WebDavProtocolState.read(new ByteArrayInputStream(data), () -> {});
    }

    private static byte[] manifest(String module, String key, long size, int rows) throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(body);
        out.writeInt(0x44415601); out.writeLong(1); out.writeInt(rows);
        for (int i = 0; i < rows; i++) {
            out.writeUTF(key); out.writeUTF(module); out.writeInt(1);
            out.writeUTF(newId()); out.writeInt(1); out.writeUTF(newId()); out.writeLong(1);
            out.writeLong(0); out.writeByte(1); out.writeUTF(newId()); out.writeLong(size); out.write(new byte[32]);
        }
        return body.toByteArray();
    }
}
