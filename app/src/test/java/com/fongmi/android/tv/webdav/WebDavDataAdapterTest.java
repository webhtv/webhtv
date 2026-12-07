package com.fongmi.android.tv.webdav;

import com.fongmi.android.tv.bean.Backup;
import com.google.gson.*;
import org.junit.Test;
import java.util.*;
import static org.junit.Assert.*;
import static com.fongmi.android.tv.webdav.WebDavDataCodec.*;

public class WebDavDataAdapterTest {
    @Test public void orphanHistoryReportsSourceWithoutMakingModuleComplete() throws Exception {
        Store store = new Store();
        config(store, 1, "https://example.invalid/source", 0);
        history(store, 1);
        history(store, 2);
        WebDavSnapshot snapshot = capture(store, WebDavModule.HISTORY);
        assertFalse(snapshot.completeModules.contains(WebDavModule.HISTORY));
        assertEquals(2, store.tables.get("History").size());
        assertTrue(snapshot.warnings.toString(), snapshot.warnings.contains("history: local history source unavailable"));
    }

    @Test public void captureLogsUseOnlyAllowlistedReasonsWithoutSensitiveDetails() {
        Set<String> lines = WebDavDiagnostic.localCaptureLogLines(Arrays.asList(
                WebDavDiagnostic.HISTORY_SOURCE_UNAVAILABLE,
                "spider: absent source; deletion inference disabled",
                "spider: absent source; deletion inference disabled",
                "History capture incomplete; deletion disabled",
                "spider: absent source; deletion inference disabled /private/fixture-path",
                "https://example.invalid /private/fixture-path fixture-title api-key-fixture",
                null));
        assertEquals(Arrays.asList(
                "stage=local_capture module=history reason=source_unavailable",
                "stage=local_capture module=spider reason=source_missing",
                "stage=local_capture module=history reason=read_incomplete"), new ArrayList<>(lines));
    }

    static class Store implements WebDavDataStore {
        final Map<String,List<JsonObject>> tables = new LinkedHashMap<>();
        final Map<String,Object> prefs = new LinkedHashMap<>();
        final List<JsonObject> relay = new ArrayList<>();
        int next = 100; boolean blocked; String generation = "database:one";
        Store() { for (String table : COLUMNS.keySet()) tables.put(table,new ArrayList<>()); prefs.put("viewing_record_sync_enabled", true); }
        public void transaction(Work work) throws Exception {
            Map<String,List<JsonObject>> before = new LinkedHashMap<>();
            for (String table:tables.keySet()) before.put(table,rows(table));
            try { work.run(); } catch(Exception e) { tables.clear();tables.putAll(before);throw e; }
        }
        public List<JsonObject> rows(String table) { List<JsonObject> result = new ArrayList<>(); for(JsonObject row:tables.get(table))result.add(row.deepCopy());return result; }
        public void put(String table, JsonObject row, JsonObject previous) {
            JsonObject value=row.deepCopy();
            if(Arrays.asList(COLUMNS.get(table)).contains("id"))value.addProperty("id",previous==null?next++:integer(previous,"id"));
            if(previous!=null)tables.get(table).remove(previous);
            tables.get(table).add(value);
        }
        public void delete(String table, JsonObject row) { tables.get(table).remove(row); }
        public Map<String,?> preferences() { return new LinkedHashMap<>(prefs); }
        public void preference(String key,Object value) { if(value==null)prefs.remove(key);else prefs.put(key,value); }
        public String preferenceOwner(String key) { return Backup.webDavPreferenceOwner(key); }
        public List<JsonObject> relays() { return relay; }
        public void relay(JsonObject value) { relay.clear();relay.add(value.deepCopy()); }
        public String generation() { return generation; }
        public boolean historyBlocked(JsonObject row,JsonObject source) { return blocked; }
    }
    static JsonObject row(String json) { return JsonParser.parseString(json.replace((char)39, (char)34)).getAsJsonObject(); }
    static Set<WebDavModule> scope(WebDavModule... modules) { return new LinkedHashSet<>(Arrays.asList(modules)); }
    static WebDavSnapshot capture(Store store,WebDavModule... modules)throws Exception{return new WebDavDataAdapter(store).capture(scope(modules));}
    static void config(Store s,int id,String url,int type){s.tables.get("Config").add(row("{'id':"+id+",'url':'"+url+"','type':"+type+",'time':123,'json':'complete','name':'source','logo':'logo','home':'home','parse':'parse'}"));}
    static void history(Store s,int cid){s.tables.get("History").add(row("{'key':'site@@@vod@@@"+cid+"','vodPic':'pic','wallPic':'wall','vodName':'title','vodFlag':'f','vodRemarks':'r','episodeUrl':'url','revSort':1,'revPlay':1,'createTime':33,'opening':4,'ending':5,'position':6,'duration':77,'speed':1.25,'scale':2,'cid':"+cid+"}"));}
    static WebDavApplyResult transfer(Store a,Store b,WebDavModule... modules)throws Exception{
        WebDavSnapshot remote=capture(a,modules), expected=capture(b,modules);
        return new WebDavDataAdapter(b).apply(remote.items,Collections.emptySet(),expected);
    }
    @Test public void historyOnlyCreatesIdentityThenFullSourceCompletesWithoutIdDrift()throws Exception{
        Store a=new Store(),b=new Store();config(a,4,"https://source",0);history(a,4);config(b,4,"https://unrelated",0);
        WebDavApplyResult result=transfer(a,b,WebDavModule.HISTORY);assertEquals(1,result.applied.size());
        JsonObject local=b.rows("History").get(0);assertEquals(100,integer(local,"cid"));assertEquals("site@@@vod@@@100",text(local,"key"));
        assertEquals(0,number(b.rows("Config").get(1),"time"));
        result=transfer(a,b,WebDavModule.CONFIG);assertTrue(result.warnings.toString(),result.warnings.isEmpty());
        assertEquals(100,integer(b.rows("Config").get(1),"id"));assertEquals("complete",text(b.rows("Config").get(1),"json"));assertEquals(100,integer(b.rows("History").get(0),"cid"));
    }
    @Test public void sevenTablesFullFieldsRoundTripPortableIdsAndTrackRemap()throws Exception{
        Store a=new Store(),b=new Store();config(a,7,"https://s",0);history(a,7);
        a.tables.get("Site").add(row("{'key':'site','searchable':0,'changeable':1}"));
        a.tables.get("Live").add(row("{'name':'live','keep':'channel','boot':1,'pass':0}"));
        a.tables.get("Keep").add(row("{'key':'site@@@vod@@@7','siteName':'site','vodName':'v','vodPic':'pic','createTime':2,'type':0,'cid':7}"));
        a.tables.get("Keep").add(row("{'key':'live','siteName':null,'vodName':'live','vodPic':null,'createTime':3,'type':1,'cid':0}"));
        a.tables.get("Track").add(row("{'id':5,'type':2,'key':'site@@@vod@@@7','name':'English','format':'vtt','selected':1}"));
        a.tables.get("Device").add(row("{'id':2,'uuid':'uuid','name':'TV','ip':'192.0.2.1','type':1}"));
        WebDavModule[] modules={WebDavModule.CONFIG,WebDavModule.HISTORY,WebDavModule.KEEP,WebDavModule.TRACKS,WebDavModule.DEVICES};
        WebDavSnapshot from=capture(a,modules);WebDavApplyResult result=transfer(a,b,modules);
        assertEquals(result.warnings.toString(),from.items.size(),result.applied.size());
        WebDavSnapshot to=capture(b,modules);assertEquals(from.items.keySet(),to.items.keySet());
        for(String key:from.items.keySet())assertArrayEquals(key,from.items.get(key).data,to.items.get(key).data);
        assertEquals(100,integer(b.rows("History").get(0),"cid"));assertEquals("site@@@vod@@@100",text(b.rows("Track").get(0),"key"));
    }
    @Test public void allPreferenceTypesUnknownAndFullBackupSettingsRoundTrip()throws Exception{
        Store a=new Store(),b=new Store();a.prefs.put("custom_string","value");a.prefs.put("custom_int",7);a.prefs.put("custom_long",9L);a.prefs.put("custom_bool",true);a.prefs.put("custom_float",1.25f);a.prefs.put("custom_set",new HashSet<>(Arrays.asList("b","a")));a.prefs.put("wall",9);a.prefs.put("webdav_password","NO");a.prefs.put("device_id","NO");
        WebDavApplyResult result=transfer(a,b,WebDavModule.SPIDER,WebDavModule.SETTINGS);assertTrue(result.warnings.toString(),result.warnings.isEmpty());
        for(String key:Arrays.asList("custom_string","custom_int","custom_long","custom_bool","custom_float","custom_set","wall"))assertEquals(key,a.prefs.get(key),b.prefs.get(key));
        assertFalse(b.prefs.containsKey("webdav_password"));assertFalse(b.prefs.containsKey("device_id"));
    }
    @Test public void preferenceAliasesKeepCanonicalOwnerAndDoNotLeakSiblingPrefs()throws Exception{
        Store a=new Store(),b=new Store();a.prefs.put("cache_item","script");a.prefs.put("git_cloud_accounts","accounts");a.prefs.put("web_home_extension_data","private");
        WebDavSnapshot snapshot=capture(a,WebDavModule.SPIDER);assertEquals(2,snapshot.items.size());
        for(WebDavItem item:snapshot.items.values())assertTrue(item.key.startsWith("pref/cache/")&&item.module==WebDavModule.WEB_HOME||item.key.startsWith("pref/accounts/")&&item.module==WebDavModule.LOGIN_STATE);
        assertEquals(2,transfer(a,b,WebDavModule.SPIDER).applied.size());assertFalse(b.prefs.containsKey("web_home_extension_data"));
    }
    @Test public void concurrentMutationRejectsApplyAndDeletesAreScoped()throws Exception{
        Store a=new Store(),b=new Store();a.prefs.put("wall",1);b.prefs.put("wall",2);b.prefs.put("custom_unknown","stay");
        WebDavSnapshot before=capture(b,WebDavModule.SETTINGS);b.prefs.put("wall",3);
        WebDavApplyResult result=new WebDavDataAdapter(b).apply(capture(a,WebDavModule.SETTINGS).items,Collections.emptySet(),before);JsonObject wall = new JsonObject(); wall.addProperty("name", "wall"); assertFalse(result.applied.contains(identity("pref", wall, null)));assertEquals(3,b.prefs.get("wall"));
        before=capture(b,WebDavModule.SETTINGS);result=new WebDavDataAdapter(b).apply(Collections.emptyMap(),before.items.keySet(),before);assertEquals(before.items.size(),result.applied.size());assertEquals("stay",b.prefs.get("custom_unknown"));
    }
    @Test public void parentRemovalRecreationRetiresBindingButRecordRemovalKeepsActiveGuard()throws Exception{
        Store a=new Store();config(a,4,"https://s",0);history(a,4);WebDavSnapshot old=capture(a,WebDavModule.HISTORY);String binding=old.items.values().iterator().next().binding;
        a.tables.get("History").clear();assertTrue(capture(a,WebDavModule.HISTORY).activeBindings.contains(binding));
        a.tables.get("Config").clear();config(a,9,"https://s",0);assertFalse(capture(a,WebDavModule.HISTORY).activeBindings.contains(binding));
        a.generation="";history(a,9);assertEquals("",capture(a,WebDavModule.HISTORY).items.values().iterator().next().binding);
    }
    @Test public void sourceDeletionProtectsUnselectedHistoryAndDeletesRecordsFirst()throws Exception{
        Store a=new Store();config(a,4,"https://s",0);history(a,4);
        WebDavSnapshot onlyConfig=capture(a,WebDavModule.CONFIG);assertTrue(new WebDavDataAdapter(a).apply(Collections.emptyMap(),onlyConfig.items.keySet(),onlyConfig).applied.isEmpty());assertEquals(1,a.rows("Config").size());
        WebDavSnapshot both=capture(a,WebDavModule.CONFIG,WebDavModule.HISTORY);WebDavApplyResult result=new WebDavDataAdapter(a).apply(Collections.emptyMap(),both.items.keySet(),both);assertEquals(result.warnings.toString(),2,result.applied.size());assertTrue(a.rows("Config").isEmpty());
    }
    @Test public void tombstonePrivacyAndWrongSourceAliasNeverResurrect()throws Exception{
        Store a=new Store(),b=new Store();config(a,4,"https://s",0);history(a,4);b.blocked=true;
        assertTrue(transfer(a,b,WebDavModule.HISTORY).applied.isEmpty());assertTrue(b.rows("History").isEmpty());assertTrue(b.rows("Config").isEmpty());
        b.blocked=false;b.prefs.put("incognito",true);assertTrue(transfer(a,b,WebDavModule.HISTORY).applied.isEmpty());
        b.prefs.put("incognito",false);b.prefs.put("viewing_record_sync_enabled",false);assertTrue(transfer(a,b,WebDavModule.HISTORY).applied.isEmpty());
    }
    @Test public void unconfirmedPreferenceWriteNeverAcknowledgedAndInvalidAliasIncomplete()throws Exception{
        Store a=new Store(),b=new Store(){ @Override public void preference(String key,Object value) {} };a.prefs.put("wall",9);
        WebDavApplyResult result=transfer(a,b,WebDavModule.SETTINGS);JsonObject wall=new JsonObject();wall.addProperty("name","wall");assertFalse(result.applied.contains(identity("pref",wall,null)));
        a.prefs.put("cache_bad",new Object());assertFalse(capture(a,WebDavModule.SPIDER).completeModules.contains(WebDavModule.SPIDER));
    }
    @Test public void defaultHistoryPolicyAndUnknownPreferencesRemainCompatible()throws Exception{
        Store a=new Store(),b=new Store();a.prefs.remove("viewing_record_sync_enabled");b.prefs.remove("viewing_record_sync_enabled");config(a,4,"https://s",0);history(a,4);
        assertEquals(1,transfer(a,b,WebDavModule.HISTORY).applied.size());
        assertEquals("settings",Backup.webDavPreferenceOwner("wall"));assertEquals("spider",Backup.webDavPreferenceOwner("unrecognized_new_pref"));assertNull(Backup.webDavPreferenceOwner("webdav_passphrase"));
    }
    @Test public void guardRejectsStartAndRollsBackBeforeCommit()throws Exception{
        Store a=new Store(),b=new Store();config(a,4,"https://s",0);history(a,4);
        WebDavDataAdapter adapter=new WebDavDataAdapter(b);WebDavSnapshot remote=capture(a,WebDavModule.HISTORY),expected=capture(b,WebDavModule.HISTORY);
        adapter.setApplyAllowed(()->false);assertTrue(adapter.apply(remote.items,Collections.emptySet(),expected).applied.isEmpty());assertTrue(b.rows("Config").isEmpty());
        java.util.concurrent.atomic.AtomicInteger calls=new java.util.concurrent.atomic.AtomicInteger();adapter.setApplyAllowed(()->calls.incrementAndGet()<3);
        assertTrue(adapter.apply(remote.items,Collections.emptySet(),expected).applied.isEmpty());assertTrue(b.rows("History").isEmpty());assertTrue(b.rows("Config").isEmpty());
    }
    @Test public void equalUrlDifferentConfigTypesNeverAlias()throws Exception{
        Store a=new Store(),b=new Store();config(a,4,"https://same",0);history(a,4);config(b,4,"https://same",1);
        assertEquals(1,transfer(a,b,WebDavModule.HISTORY).applied.size());assertEquals(2,b.rows("Config").size());assertEquals(100,integer(b.rows("History").get(0),"cid"));
    }
    @Test public void relayPayloadHasOnlyPortableFields()throws Exception{
        Store a=new Store(),b=new Store();a.relay.add(row("{'serverOrigin':'https://relay','serverUrl':'https://relay/path','enabled':true,'keepOnline':false}"));
        assertEquals(1,transfer(a,b,WebDavModule.REMOTE_RELAY).applied.size());assertEquals(4,b.relay.get(0).size());
    }
}
