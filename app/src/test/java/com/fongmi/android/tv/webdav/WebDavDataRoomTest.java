package com.fongmi.android.tv.webdav;

import android.content.Context;
import android.system.Os;
import com.fongmi.android.tv.App;
import com.fongmi.android.tv.bean.Backup;
import com.github.catvod.Init;
import com.github.catvod.utils.Prefers;
import androidx.room.Room;
import com.fongmi.android.tv.db.AppDatabase;
import com.google.gson.JsonObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import java.util.*;
import static org.junit.Assert.*;
import static com.fongmi.android.tv.webdav.WebDavDataCodec.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=28, application=WebDavDataRoomTest.TestApplication.class)
public class WebDavDataRoomTest {
    @Test public void foreignSourceHistoryRoundTripsInRealRoomWithoutOverwritingSourceIdentity() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        String name = "source-alias-room-" + UUID.randomUUID();
        AppDatabase db = Room.databaseBuilder(context, AppDatabase.class, name).allowMainThreadQueries().build();
        java.io.File directory = new java.io.File(context.getCacheDir(), name);
        try {
            WebDavDataAndroidStore store = new WebDavDataAndroidStore(db, context.getSharedPreferences(name, 0));
            store.preference("viewing_record_sync_enabled", true);
            WebDavDataAdapterTest.Store fixture = new WebDavDataAdapterTest.Store();
            WebDavDataAdapterTest.config(fixture, 8, "https://catalog.example/source", 0);
            JsonObject source = fixture.tables.get("Config").get(0);
            source.addProperty("syncIdentity", "local-source");
            source.addProperty("syncAddressAliasesJson", "[]");
            store.put("Config", source, null);
            source.addProperty("syncIdentity", "foreign-source");
            WebDavDataAdapterTest.history(fixture, 8);
            Set<WebDavModule> selected = Collections.singleton(WebDavModule.HISTORY);
            WebDavSnapshot incoming = new WebDavDataAdapter(fixture).capture(selected);
            WebDavDataAdapter adapter = new WebDavDataAdapter(store, directory);
            assertTrue(adapter.prepareSourceAliases(incoming.items, adapter.capture(selected)));
            WebDavApplyResult result = adapter.apply(incoming.items, Collections.emptySet(), adapter.capture(selected));
            assertEquals(result.warnings.toString(), 1, result.applied.size());
            assertEquals(1, store.rows("Config").size());
            assertEquals("local-source", text(store.rows("Config").get(0), "syncIdentity"));
            assertEquals(1, store.rows("History").size());
            String key = incoming.items.keySet().iterator().next();
            db.close();
            db = Room.databaseBuilder(context, AppDatabase.class, name).allowMainThreadQueries().build();
            WebDavDataAndroidStore reopened = new WebDavDataAndroidStore(db, context.getSharedPreferences(name, 0));
            WebDavSnapshot confirmed = new WebDavDataAdapter(reopened, directory).capture(selected);
            assertArrayEquals(incoming.items.get(key).data, confirmed.items.get(key).data);
        } finally { db.close(); context.deleteDatabase(name); }
    }
    @Test public void freshRoomRestoreAppliesConfigAndForeignHistoryInSingleApply() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        String name = "fresh-restore-room-" + UUID.randomUUID();
        AppDatabase db = Room.databaseBuilder(context, AppDatabase.class, name).allowMainThreadQueries().build();
        java.io.File directory = new java.io.File(context.getCacheDir(), name);
        try {
            WebDavDataAndroidStore store = new WebDavDataAndroidStore(db, context.getSharedPreferences(name, 0));
            store.preference("viewing_record_sync_enabled", true);
            WebDavDataAdapterTest.Store nativeRemote = new WebDavDataAdapterTest.Store(), foreignRemote = new WebDavDataAdapterTest.Store();
            WebDavDataAdapterTest.config(nativeRemote, 1, "https://catalog.example/source", 0);
            WebDavDataAdapterTest.config(foreignRemote, 8, "https://catalog.example/source", 0);
            nativeRemote.tables.get("Config").get(0).addProperty("syncIdentity", "native-source");
            nativeRemote.tables.get("Config").get(0).addProperty("syncAddressAliasesJson", "[]");
            foreignRemote.tables.get("Config").get(0).addProperty("syncIdentity", "foreign-source");
            foreignRemote.tables.get("Config").get(0).addProperty("syncAddressAliasesJson", "[]");
            WebDavDataAdapterTest.history(nativeRemote, 1);
            WebDavDataAdapterTest.history(foreignRemote, 8);
            Set<WebDavModule> scope = EnumSet.of(WebDavModule.CONFIG, WebDavModule.HISTORY);
            Map<String, WebDavItem> incoming = new LinkedHashMap<>();
            incoming.putAll(new WebDavDataAdapter(nativeRemote).capture(scope).items);
            incoming.putAll(new WebDavDataAdapter(foreignRemote).capture(Collections.singleton(WebDavModule.HISTORY)).items);
            WebDavDataAdapter adapter = new WebDavDataAdapter(store, directory);
            WebDavApplyResult result = adapter.apply(incoming, Collections.emptySet(), adapter.capture(scope));
            assertEquals(result.warnings.toString(), incoming.size(), result.applied.size());
            assertTrue(result.warnings.toString(), result.warnings.isEmpty());
            assertEquals(1, store.rows("Config").size());
            assertEquals("native-source", text(store.rows("Config").get(0), "syncIdentity"));
            assertEquals(1, store.rows("History").size());
            db.close();
            db = Room.databaseBuilder(context, AppDatabase.class, name).allowMainThreadQueries().build();
            WebDavDataAndroidStore reopened = new WebDavDataAndroidStore(db, context.getSharedPreferences(name, 0));
            WebDavSnapshot confirmed = new WebDavDataAdapter(reopened, directory).capture(scope);
            for (Map.Entry<String, WebDavItem> entry : incoming.entrySet())
                assertArrayEquals(entry.getKey(), entry.getValue().data, confirmed.items.get(entry.getKey()).data);
        } finally { db.close(); context.deleteDatabase(name); }
    }

    public static class TestApplication extends App { @Override public void onCreate() { Init.set(this); } }
    @Test public void relayPortableUpdatePersistsWithoutCloningTrust()throws Exception{
        RuntimeEnvironment.getApplication();
        com.fongmi.android.tv.remote.RemoteStore.clear();
        com.fongmi.android.tv.remote.RemoteModels.RemoteProfile profile=com.fongmi.android.tv.remote.RemoteStore.prepareProfile("https://relay.example",true,true);
        String device=profile.deviceId,token=profile.deviceToken;
        WebDavDataAndroidStore store=new WebDavDataAndroidStore();
        JsonObject portable=WebDavDataAdapterTest.row("{'serverOrigin':'https://relay.example','serverUrl':'https://relay.example/path','enabled':false,'keepOnline':false}");
        store.relay(portable);com.fongmi.android.tv.remote.RemoteStore.reloadFromFile();
        profile=com.fongmi.android.tv.remote.RemoteStore.getProfileByOrigin("https://relay.example");
        assertEquals(device,profile.deviceId);assertEquals(token,profile.deviceToken);assertFalse(profile.enabled);assertFalse(profile.keepOnline);
        assertEquals(portable,store.relays().get(0));
        assertTrue(com.github.catvod.utils.Prefers.getPrefers().contains("remote_trust_store"));
    }
    @Test public void realPreferenceLateChangesAndCancellationDoNotOverwriteLatest() throws Exception {
        for (int scenario = 0; scenario < 3; scenario++) {
            final int mode = scenario;
            android.content.SharedPreferences real = RuntimeEnvironment.getApplication().getSharedPreferences("late-" + scenario, 0);
            real.edit().putString("wall", "baseline").commit();
            java.util.concurrent.atomic.AtomicBoolean allowed = new java.util.concurrent.atomic.AtomicBoolean(true);
            java.util.concurrent.atomic.AtomicInteger commits = new java.util.concurrent.atomic.AtomicInteger();
            android.content.SharedPreferences wrapped = (android.content.SharedPreferences) java.lang.reflect.Proxy.newProxyInstance(
                    getClass().getClassLoader(), new Class[]{android.content.SharedPreferences.class}, (proxy, method, args) -> {
                        if (!method.getName().equals("edit")) return method.invoke(real, args);
                        android.content.SharedPreferences.Editor editor = real.edit();
                        return java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(), new Class[]{android.content.SharedPreferences.Editor.class}, (p, m, a) -> {
                            Object result = m.invoke(editor, a);
                            if (m.getName().equals("putString")) {
                                if (mode == 0) real.edit().putString("wall", "latest").commit();
                                if (mode == 1) allowed.set(false);
                            }
                            if (m.getName().equals("commit")) {
                                commits.incrementAndGet();
                                if (mode == 2) { real.edit().putString("wall", "latest").commit(); allowed.set(false); }
                            }
                            return result instanceof android.content.SharedPreferences.Editor ? p : result;
                        });
                    });
            WebDavDataAndroidStore store = new WebDavDataAndroidStore(null, wrapped);
            try {
                store.preference("wall", "remote", "baseline", () -> { if (!allowed.get()) throw new IllegalStateException("Cancelled"); });
                assertEquals(2, mode);
            } catch (IllegalStateException expected) { assertTrue(mode < 2); }
            assertEquals(mode == 1 ? "baseline" : "latest", real.getString("wall", ""));
            assertEquals(mode == 2 ? 1 : 0, commits.get());
        }
    }
    @Test public void realRelayLateCancellationPreservesAlreadyLinearizedEffect() throws Exception {
        com.fongmi.android.tv.remote.RemoteStore.clear();
        WebDavDataAndroidStore store = new WebDavDataAndroidStore();
        JsonObject row = WebDavDataAdapterTest.row("{'serverOrigin':'https://late.example','serverUrl':'https://late.example','enabled':true,'keepOnline':false}");
        java.util.concurrent.atomic.AtomicInteger checks = new java.util.concurrent.atomic.AtomicInteger();
        try {
            store.relay(row, null, () -> { if (checks.incrementAndGet() == 3) throw new IllegalStateException("Cancelled after prepareProfile"); });
            fail("Cancellation must prevent the following commit");
        } catch (IllegalStateException expected) { assertEquals(3, checks.get()); }
        assertEquals(row, store.relays().get(0));
    }
    @Test public void realSqliteSequenceRemapAndGenerationSurviveReopen()throws Exception{
        Context context=RuntimeEnvironment.getApplication();String name="webdav-room-"+UUID.randomUUID();
        AppDatabase db=Room.databaseBuilder(context,AppDatabase.class,name).allowMainThreadQueries().build();
        try{
            WebDavDataAndroidStore store=new WebDavDataAndroidStore(db,context.getSharedPreferences(name,0));
            store.preference("viewing_record_sync_enabled",true);
            WebDavDataAdapterTest.Store remote=new WebDavDataAdapterTest.Store();
            WebDavDataAdapterTest.config(remote,7,"https://source",0);WebDavDataAdapterTest.history(remote,7);
            WebDavDataAdapter adapter=new WebDavDataAdapter(store);
            Set<WebDavModule> history=WebDavDataAdapterTest.scope(WebDavModule.HISTORY);
            WebDavSnapshot from=new WebDavDataAdapter(remote).capture(history);
            WebDavApplyResult result=adapter.apply(from.items,Collections.emptySet(),adapter.capture(history));
            assertEquals(result.warnings.toString(),1,result.applied.size());
            JsonObject metadata = new JsonObject();
            metadata.addProperty("year", "2019");
            metadata.addProperty("tmdbId", 42);
            metadata.addProperty("mediaType", "tv");
            metadata.addProperty("tmdbSeasonNumber", 2);
            metadata.addProperty("tmdbEpisodeNumber", 8);
            store.putPcHistory(metadata, store.pcHistories().get(0));
            JsonObject pcRow = store.pcHistories().get(0);
            for (String field : metadata.keySet()) assertEquals(metadata.get(field), pcRow.get(field));
            assertFalse(store.rows("History").get(0).has("tmdbId"));
            int cid=integer(store.rows("Config").get(0),"id");assertNotEquals(7,cid);assertEquals(cid,integer(store.rows("History").get(0),"cid"));
            WebDavSnapshot captured=adapter.capture(history);String binding=captured.items.values().iterator().next().binding;
            assertFalse(binding.isEmpty());assertTrue(captured.activeBindings.contains(binding));
            db.close();db=Room.databaseBuilder(context,AppDatabase.class,name).allowMainThreadQueries().build();
            store=new WebDavDataAndroidStore(db,context.getSharedPreferences(name,0));adapter=new WebDavDataAdapter(store);
            assertTrue(adapter.capture(history).activeBindings.contains(binding));
            store.delete("History",store.rows("History").get(0));assertTrue(adapter.capture(history).activeBindings.contains(binding));
            JsonObject config=store.rows("Config").get(0);store.delete("Config",config);config.remove("id");store.put("Config",config,null);
            assertTrue(integer(store.rows("Config").get(0),"id")>cid);
            assertFalse(adapter.capture(history).activeBindings.contains(binding));
            try(android.database.Cursor cursor=db.getOpenHelper().getWritableDatabase().query("SELECT seq FROM sqlite_sequence WHERE name = 'Config'")) { assertTrue(cursor.moveToFirst());assertEquals(integer(store.rows("Config").get(0),"id"),cursor.getInt(0)); }
        }finally{db.close();context.deleteDatabase(name);}
    }
    @Test public void legacyBackupPreservesExistingConfigSyncMetadata() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        String name = "webdav-legacy-config-backup-" + UUID.randomUUID();
        AppDatabase db = Room.databaseBuilder(context, AppDatabase.class, name).allowMainThreadQueries().build();
        java.lang.reflect.Field instance = AppDatabase.class.getDeclaredField("instance");
        instance.setAccessible(true);
        Object previous = instance.get(null);
        try {
            instance.set(null, db);
            WebDavDataAndroidStore store = new WebDavDataAndroidStore(db, Prefers.getPrefers());
            WebDavDataAdapterTest.Store fixture = new WebDavDataAdapterTest.Store();
            WebDavDataAdapterTest.config(fixture, 7, "https://legacy-backup.example", 0);
            String identity = UUID.randomUUID().toString();
            JsonObject existing = fixture.tables.get("Config").get(0);
            existing.addProperty("syncIdentity", identity);
            existing.addProperty("syncAddressAliasesJson", "[\"https://legacy-backup.example/old\"]");
            store.put("Config", existing, null);

            Backup older = Backup.objectFrom("{\"config\":[{\"id\":7,\"type\":0,\"time\":1,\"url\":\"https://legacy-backup.example\"}]}");
            older.restore();

            JsonObject restored = store.rows("Config").get(0);
            assertEquals(identity, text(restored, "syncIdentity"));
            assertEquals("[\"https://legacy-backup.example/old\"]", text(restored, "syncAddressAliasesJson"));

            Backup selected = Backup.objectFrom("{\"config\":[{\"id\":7,\"type\":0,\"time\":1,\"url\":\"https://legacy-backup.example\"}]}");
            com.fongmi.android.tv.bean.SyncOptions configOnly = new com.fongmi.android.tv.bean.SyncOptions()
                    .config(true).spider(false).search(false).history(false).keep(false).webHome(false)
                    .settings(false).loginState(false);
            java.lang.reflect.Method restoreSelected = Backup.class.getDeclaredMethod("restoreSelectedData",
                    com.fongmi.android.tv.bean.SyncOptions.class, boolean.class);
            restoreSelected.setAccessible(true);
            restoreSelected.invoke(selected, configOnly, true);
            restored = store.rows("Config").get(0);
            assertEquals(identity, text(restored, "syncIdentity"));
            assertEquals("[\"https://legacy-backup.example/old\"]", text(restored, "syncAddressAliasesJson"));
        } finally {
            instance.set(null, previous);
            db.close();
            context.deleteDatabase(name);
        }
    }

    @Test public void legacyRestoreRetiresBindingEvenWhenInodeAndConfigIdentitySurvive() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        String name = "webdav-restore-" + UUID.randomUUID();
        AppDatabase db = Room.databaseBuilder(context, AppDatabase.class, name).allowMainThreadQueries().build();
        java.lang.reflect.Field instance = AppDatabase.class.getDeclaredField("instance");
        instance.setAccessible(true);
        Object previous = instance.get(null);
        java.util.concurrent.ExecutorService worker = java.util.concurrent.Executors.newSingleThreadExecutor();
        try {
            instance.set(null, db);
            WebDavDataAndroidStore store = new WebDavDataAndroidStore(db, Prefers.getPrefers());
            WebDavDataAdapter adapter = new WebDavDataAdapter(store);
            Set<WebDavModule> scope = EnumSet.of(WebDavModule.HISTORY);
            WebDavDataAdapterTest.Store source = new WebDavDataAdapterTest.Store();
            WebDavDataAdapterTest.config(source, 7, "https://source", 0);
            WebDavDataAdapterTest.history(source, 7);
            source.tables.get("Config").get(0).addProperty("syncIdentity", UUID.randomUUID().toString());
            store.put("Config", source.tables.get("Config").get(0), null);
            Backup older = worker.submit(() -> Backup.create()).get();
            JsonObject config = store.rows("Config").get(0);
            JsonObject history = source.tables.get("History").get(0).deepCopy();
            history.addProperty("cid", integer(config, "id"));
            store.put("History", history, null);
            WebDavSnapshot before = adapter.capture(scope);
            assertEquals(1, before.items.size());
            String binding = before.items.values().iterator().next().binding;
            assertFalse(binding.isEmpty());
            assertTrue(before.activeBindings.contains(binding));
            long inode = Os.stat(db.getOpenHelper().getWritableDatabase().getPath()).st_ino;

            worker.submit(() -> { older.restore(); }).get();

            assertEquals(inode, Os.stat(db.getOpenHelper().getWritableDatabase().getPath()).st_ino);
            assertEquals(config, store.rows("Config").get(0));
            WebDavSnapshot after = adapter.capture(scope);
            assertTrue(after.items.isEmpty());
            assertFalse(after.activeBindings.isEmpty());
            assertFalse(after.activeBindings.contains(binding));
        } finally {
            worker.shutdownNow();
            instance.set(null, previous);
            db.close();
            context.deleteDatabase(name);
        }
    }
    @Test public void realRoomAllTablesAndTypedPreferencesRoundTrip()throws Exception{
        Context context=RuntimeEnvironment.getApplication();String name="webdav-matrix-"+UUID.randomUUID();
        AppDatabase db=Room.databaseBuilder(context,AppDatabase.class,name).allowMainThreadQueries().build();
        try{
            WebDavDataAndroidStore store=new WebDavDataAndroidStore(db,context.getSharedPreferences(name,0));store.preference("viewing_record_sync_enabled",true);
            WebDavDataAdapterTest.Store source=new WebDavDataAdapterTest.Store();WebDavDataAdapterTest.config(source,8,"https://s",0);WebDavDataAdapterTest.history(source,8);
            source.tables.get("Site").add(WebDavDataAdapterTest.row("{'key':'s','searchable':0,'changeable':null}"));
            source.tables.get("Live").add(WebDavDataAdapterTest.row("{'name':'live','keep':'k','boot':1,'pass':0}"));
            source.tables.get("Keep").add(WebDavDataAdapterTest.row("{'key':'live','siteName':null,'vodName':'L','vodPic':null,'createTime':1,'type':1,'cid':0}"));
            source.tables.get("Track").add(WebDavDataAdapterTest.row("{'id':3,'type':1,'key':'s@@@vod@@@8','name':'audio','format':'aac','selected':1}"));
            source.tables.get("Device").add(WebDavDataAdapterTest.row("{'id':6,'uuid':'u','name':'n','ip':'192.0.2.4','type':1}"));
            source.prefs.put("custom_set",new HashSet<>(Arrays.asList("a","b")));source.prefs.put("custom_long",Long.MAX_VALUE);source.prefs.put("custom_float",1.5f);
            Set<WebDavModule> scope=EnumSet.allOf(WebDavModule.class);scope.remove(WebDavModule.REMOTE_RELAY);
            WebDavSnapshot remote=new WebDavDataAdapter(source).capture(scope);WebDavDataAdapter adapter=new WebDavDataAdapter(store);
            WebDavApplyResult result=adapter.apply(remote.items,Collections.emptySet(),adapter.capture(scope));
            assertEquals(result.warnings.toString(),remote.items.size(),result.applied.size());
            WebDavSnapshot after=adapter.capture(scope);assertEquals(remote.items.keySet(),after.items.keySet());
            for(String key:remote.items.keySet())assertArrayEquals(key,remote.items.get(key).data,after.items.get(key).data);
        }finally{db.close();context.deleteDatabase(name);}
    }
}
