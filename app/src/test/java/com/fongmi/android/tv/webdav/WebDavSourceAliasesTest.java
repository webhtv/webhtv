package com.fongmi.android.tv.webdav;

import com.google.gson.JsonObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;
import static com.fongmi.android.tv.webdav.WebDavDataCodec.*;

public class WebDavSourceAliasesTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private WebDavDataAdapterTest.Store store(String identity, int cid) {
        WebDavDataAdapterTest.Store store = new WebDavDataAdapterTest.Store();
        WebDavDataAdapterTest.config(store, cid, "https://catalog.example/source", 0);
        store.tables.get("Config").get(0).addProperty("syncIdentity", identity);
        WebDavDataAdapterTest.history(store, cid);
        return store;
    }

    @Test public void projectionPersistsAndDoesNotCrossAccountOrDatabaseGeneration() throws Exception {
        File directory = temp.newFolder();
        WebDavDataAdapterTest.Store local = store("local", 2), remote = store("remote", 8);
        Set<WebDavModule> selected = Collections.singleton(WebDavModule.HISTORY);
        WebDavDataAdapter adapter = new WebDavDataAdapter(local, directory);
        WebDavSnapshot incoming = new WebDavDataAdapter(remote).capture(selected);
        String key = incoming.items.keySet().iterator().next();
        assertTrue(adapter.prepareSourceAliases(incoming.items, adapter.capture(selected)));
        WebDavSnapshot projected = new WebDavDataAdapter(local, directory).capture(selected);
        assertArrayEquals(incoming.items.get(key).data, projected.items.get(key).data);
        assertFalse(new WebDavDataAdapter(local, temp.newFolder()).capture(selected).items.containsKey(key));
        local.generation = "new-database";
        assertFalse(new WebDavDataAdapter(local, directory).capture(selected).items.containsKey(key));
    }

    @Test public void ambiguousAddressAndDifferentPathDoNotCreateMappings() throws Exception {
        Set<WebDavModule> selected = Collections.singleton(WebDavModule.HISTORY);
        WebDavDataAdapterTest.Store local = store("local", 2), remote = store("remote", 8);
        WebDavDataAdapter adapter = new WebDavDataAdapter(local);
        WebDavSnapshot incoming = new WebDavDataAdapter(remote).capture(selected);
        local.tables.get("Config").get(0).addProperty("url", "https://catalog.example/different");
        assertFalse(adapter.prepareSourceAliases(incoming.items, adapter.capture(selected)));
        local.tables.get("Config").get(0).addProperty("url", "https://catalog.example/source");
        WebDavDataAdapterTest.config(local, 9, "https://catalog.example/source", 0);
        assertThrows(IllegalStateException.class, () -> adapter.prepareSourceAliases(incoming.items, adapter.capture(selected)));
        assertEquals(1, local.tables.get("History").size());
    }

    @Test public void cancellationDoesNotPersistNewMapping() throws Exception {
        File directory = temp.newFolder();
        WebDavDataAdapterTest.Store local = store("local", 2), remote = store("remote", 8);
        Set<WebDavModule> selected = Collections.singleton(WebDavModule.HISTORY);
        WebDavDataAdapter adapter = new WebDavDataAdapter(local, directory);
        WebDavSnapshot expected = adapter.capture(selected), incoming = new WebDavDataAdapter(remote).capture(selected);
        adapter.setApplyAllowed(() -> false);
        assertThrows(IllegalStateException.class, () -> adapter.prepareSourceAliases(incoming.items, expected));
        assertFalse(new File(directory, "source-aliases-v1.json").exists());
    }

    @Test public void localHistoryDeletionAlsoCoversKnownForeignSourceIdentity() throws Exception {
        String localId = "11111111-1111-4111-a111-111111111111", remoteId = "22222222-2222-4222-a222-222222222222";
        WebDavDataAdapterTest.Store local = store(localId, 2), remote = store(remoteId, 8);
        Set<WebDavModule> selected = Collections.singleton(WebDavModule.HISTORY);
        WebDavDataAdapter adapter = new WebDavDataAdapter(local);
        WebDavSnapshot incoming = new WebDavDataAdapter(remote).capture(selected);
        adapter.prepareSourceAliases(incoming.items, adapter.capture(selected));
        WebDavJsonMaster.HistoryDeletion event = new WebDavJsonMaster.HistoryDeletion("33333333-3333-4333-a333-333333333333",localId,0,"item","","site","vod",100);
        assertTrue(adapter.historyDeleted(incoming.items.values().iterator().next(), Collections.singletonMap(event.id,event)));
        local.tables.get("History").clear();
        assertTrue(adapter.capture(selected).items.isEmpty());
    }

    @Test public void configAndHistoryImportPreserveLocalIdentityTogether() throws Exception {
        WebDavDataAdapterTest.Store local = store("local", 2), remote = store("remote", 8);
        Set<WebDavModule> scope = EnumSet.of(WebDavModule.CONFIG, WebDavModule.HISTORY);
        WebDavDataAdapter adapter = new WebDavDataAdapter(local);
        WebDavSnapshot incoming = new WebDavDataAdapter(remote).capture(scope);
        assertTrue(adapter.prepareSourceAliases(incoming.items, adapter.capture(scope)));
        WebDavApplyResult result = adapter.apply(incoming.items, Collections.emptySet(), adapter.capture(scope));
        assertEquals(result.warnings.toString(), incoming.items.size(), result.applied.size());
        assertEquals("local", text(local.tables.get("Config").get(0), "syncIdentity"));
        assertEquals(1, local.tables.get("Config").size());
        WebDavSnapshot confirmed = adapter.capture(scope);
        for (WebDavItem item : incoming.items.values()) assertArrayEquals(item.key, item.data, confirmed.items.get(item.key).data);
    }

    @Test public void foreignHistoryTombstoneRetiresProjectionWithoutDeletingNativeProgress() throws Exception {
        File directory = temp.newFolder();
        WebDavDataAdapterTest.Store local = store("local", 2), remote = store("remote", 8);
        Set<WebDavModule> selected = Collections.singleton(WebDavModule.HISTORY);
        WebDavDataAdapter adapter = new WebDavDataAdapter(local, directory);
        WebDavSnapshot incoming = new WebDavDataAdapter(remote).capture(selected);
        String key = incoming.items.keySet().iterator().next();
        adapter.prepareSourceAliases(incoming.items, adapter.capture(selected));
        WebDavApplyResult result = adapter.apply(Collections.emptyMap(), Collections.singleton(key), adapter.capture(selected));
        assertEquals(result.warnings.toString(), Collections.singleton(key), result.applied);
        assertEquals(1, local.tables.get("History").size());
        assertFalse(new WebDavDataAdapter(local, directory).capture(selected).items.containsKey(key));
        assertTrue(adapter.prepareSourceAliases(incoming.items, adapter.capture(selected)));
        assertTrue(adapter.capture(selected).items.containsKey(key));
    }

    @Test public void damagedMappingFailsClosed() throws Exception {
        File directory = temp.newFolder();
        try (FileOutputStream out = new FileOutputStream(new File(directory,"source-aliases-v1.json"))) { out.write("{broken".getBytes(StandardCharsets.UTF_8)); }
        assertThrows(IllegalStateException.class, () -> new WebDavDataAdapter(store("local",2),directory).capture(Collections.singleton(WebDavModule.HISTORY)));
    }
}
