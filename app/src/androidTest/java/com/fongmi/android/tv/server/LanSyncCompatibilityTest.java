package com.fongmi.android.tv.server;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import androidx.test.platform.app.InstrumentationRegistry;
import com.fongmi.android.tv.bean.Device;
import okhttp3.Headers;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.MediaType;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import java.util.HashMap;
import java.util.Map;
import static org.junit.Assert.*;

/** Real production listener fixture for authenticated capabilities and strict paired TLS routing. */
public class LanSyncCompatibilityTest {
    private final Map<String, Map<String, ?>> saved = new HashMap<>();
    private String base, id, pin;
    private com.fongmi.android.tv.db.AppDatabase previousDb, testDb;
    private final OkHttpClient timeouts = new OkHttpClient();
    @Before public void setUp() throws Exception {
        org.junit.Assume.assumeTrue("Run only in an isolated package with -e isolatedSyncFixture true",
                "true".equals(InstrumentationRegistry.getArguments().getString("isolatedSyncFixture")));
        Context app=InstrumentationRegistry.getInstrumentation().getTargetContext();
        java.lang.reflect.Field db=com.fongmi.android.tv.db.AppDatabase.class.getDeclaredField("instance");db.setAccessible(true);
        previousDb=(com.fongmi.android.tv.db.AppDatabase)db.get(null);
        testDb=androidx.room.Room.inMemoryDatabaseBuilder(app,com.fongmi.android.tv.db.AppDatabase.class).allowMainThreadQueries().build();db.set(null,testDb);
        for(String name:new String[]{"lan_peer_registry","lan_sender_credentials"}){
            SharedPreferences prefs=app.getSharedPreferences(name,Context.MODE_PRIVATE);saved.put(name,new HashMap<>(prefs.getAll()));assertTrue(prefs.edit().clear().commit());}
        LanPeers.reset();LanSenderCredentialStore.reset();Server.get().start();long until=SystemClock.elapsedRealtime()+15000;
        while(Server.get().getLanPort()==0&&SystemClock.elapsedRealtime()<until)SystemClock.sleep(50);assertTrue(Server.get().getLanPort()>0);
        base="http://127.0.0.1:"+(Server.get().getLanPort()-LanTlsPolicy.PORT_OFFSET);id=Device.identityUuid();pin=Server.get().getLanFingerprint();
        LanPeers.get().setEnabled(true);assertTrue(LanClient.pair(base,id,pin,LanPeers.get().issuePairingCode()).success());LanPeerStore.setLocalWriteEnabled(true);
    }
    @After public void tearDown() throws Exception {
        if (testDb == null) return;
        java.lang.reflect.Field db=com.fongmi.android.tv.db.AppDatabase.class.getDeclaredField("instance");db.setAccessible(true);db.set(null,previousDb);testDb.close();
        Context app=InstrumentationRegistry.getInstrumentation().getTargetContext();for(Map.Entry<String,Map<String,?>> group:saved.entrySet()){
        SharedPreferences.Editor edit=app.getSharedPreferences(group.getKey(),Context.MODE_PRIVATE).edit().clear();for(Map.Entry<String,?> item:group.getValue().entrySet()){
            Object value=item.getValue();String key=item.getKey();if(value instanceof String)edit.putString(key,(String)value);else if(value instanceof Boolean)edit.putBoolean(key,(Boolean)value);else if(value instanceof Integer)edit.putInt(key,(Integer)value);else if(value instanceof Long)edit.putLong(key,(Long)value);else if(value instanceof Float)edit.putFloat(key,(Float)value);}
        assertTrue(edit.commit());}LanPeers.reset();LanSenderCredentialStore.reset();}
    private okhttp3.HttpUrl tls(String path){return okhttp3.HttpUrl.parse(base).newBuilder().scheme("https").port(Server.get().getLanPort()).encodedPath(path).build();}
    private OkHttpClient pinned() throws java.io.IOException {return LanClient.pinnedClient("127.0.0.1",pin,5000,5000,5000,5000);}
    private Headers headers(){return Headers.of(LanClientHeaders.of(id,LanSenderCredentialStore.credentialFor(id)));}
    @Test public void capabilitiesRequirePairedTlsGetNoBodyAndNoQueryWhileInfoStaysUuid()throws Exception{
        assertFalse(LanClient.negotiate(timeouts,base,id).legacy);
        try(okhttp3.Response response=pinned().newCall(new Request.Builder().url(tls(LanTlsPolicy.INFO_PATH)).build()).execute()){assertEquals(200,response.code());assertEquals(id,response.body().string());}
        try(okhttp3.Response response=pinned().newCall(new Request.Builder().url(tls(LanSyncProtocol.CAPABILITIES_PATH).newBuilder().addQueryParameter("unexpected","1").build()).headers(headers()).build()).execute()){assertEquals(400,response.code());}
        try(okhttp3.Response response=pinned().newCall(new Request.Builder().url(tls(LanSyncProtocol.CAPABILITIES_PATH)).headers(headers()).post(RequestBody.create(new byte[0],MediaType.get("text/plain"))).build()).execute()){assertEquals(405,response.code());}
        try(okhttp3.Response response=pinned().newCall(new Request.Builder().url(tls(LanSyncProtocol.CAPABILITIES_PATH)).build()).execute()){assertEquals(403,response.code());}
    }
    @Test public void unknownIdentityAndLocalWriteDisabledNeverRevealCapabilities()throws Exception{
        okhttp3.HttpUrl url=tls(LanSyncProtocol.CAPABILITIES_PATH);
        try(okhttp3.Response response=pinned().newCall(new Request.Builder().url(url).headers(Headers.of(LanClientHeaders.of("other-device","A".repeat(43)))).build()).execute()){assertEquals(403,response.code());}
        LanPeerStore.setLocalWriteEnabled(false);try(okhttp3.Response response=LanClient.newCapabilitiesCall(timeouts,base,id).execute()){assertEquals(403,response.code());}
    }
    @Test public void pausedMappingBodyRechecksRevocationAndLocalWriteBeforeCapture() throws Exception {
        for(boolean revoke : new boolean[]{true,false}) {
            LanPeerStore.setLocalWriteEnabled(true);
            String sender="paused-mapping-"+revoke;
            String credential=LanPeers.get().pair(sender,LanPeers.get().issuePairingCode());assertNotNull(credential);
            var capture=new LanSyncProtocol.MappingCapture(sender,()->true);
            var identity=LanTlsIdentity.load();
            var handler=new LanTlsServer(0,identity,capture);
            var parsing=new java.util.concurrent.CountDownLatch(1);
            var listener=new fi.iki.elonen.NanoHTTPD("127.0.0.1",0) {
                @Override public Response serve(IHTTPSession request) {
                    IHTTPSession traced=(IHTTPSession)java.lang.reflect.Proxy.newProxyInstance(IHTTPSession.class.getClassLoader(),new java.lang.Class<?>[]{IHTTPSession.class},(proxy,method,args)->{
                        if("parseBody".equals(method.getName()))parsing.countDown();
                        try{return method.invoke(request,args);}catch(java.lang.reflect.InvocationTargetException e){throw e.getCause();}
                    });
                    return handler.serve(traced);
                }
            };
            listener.makeSecure(identity.sockets,new String[]{LanTlsIdentity.PROTOCOL});listener.start(5000);
            try {
                javax.net.ssl.X509TrustManager trust=LanTlsIdentity.pinned(identity.fingerprint);
                try(var socket=(javax.net.ssl.SSLSocket)LanTlsIdentity.clientContext(trust).getSocketFactory().createSocket("127.0.0.1",listener.getListeningPort())) {
                    socket.setEnabledProtocols(new String[]{LanTlsIdentity.PROTOCOL});socket.setSoTimeout(5000);socket.startHandshake();
                    var body=new okhttp3.FormBody.Builder().add("configs","[{\"id\":4,\"type\":0,\"url\":\"https://fixture.invalid/config\"}]").add("targets","[]").build();
                    var encoded=new okio.Buffer();body.writeTo(encoded);byte[] bytes=encoded.readByteArray();int split=bytes.length/2;
                    String headers="POST /action?do=sync&mode=1&type=keep&force=false HTTP/1.1\r\nHost: 127.0.0.1\r\nConnection: close\r\nContent-Type: application/x-www-form-urlencoded\r\nContent-Length: "+bytes.length+"\r\n"+LanActionGate.HEADER_DEVICE+": "+sender+"\r\n"+LanActionGate.HEADER_CREDENTIAL+": "+credential+"\r\n\r\n";
                    socket.getOutputStream().write(headers.getBytes(java.nio.charset.StandardCharsets.US_ASCII));socket.getOutputStream().write(bytes,0,split);socket.getOutputStream().flush();
                    assertTrue("production handler must authorize and reach paused parseBody",parsing.await(4,java.util.concurrent.TimeUnit.SECONDS));
                    if(revoke)assertTrue(LanPeers.get().revoke(sender));else LanPeerStore.setLocalWriteEnabled(false);
                    socket.getOutputStream().write(bytes,split,bytes.length-split);socket.getOutputStream().flush();
                    var reader=new java.io.BufferedReader(new java.io.InputStreamReader(socket.getInputStream(),java.nio.charset.StandardCharsets.US_ASCII));
                    assertTrue("authorization revoked while reading body must deny",reader.readLine().contains("403"));
                }
                org.junit.Assert.assertThrows(LanSyncProtocol.ProtocolException.class,capture::result);
                assertEquals(0,testDb.getHistoryDao().findAll().size());assertEquals(0,testDb.getKeepDao().findAll().size());
            } finally {listener.stop();handler.stop();LanPeerStore.setLocalWriteEnabled(true);}
        }
    }

    @Test public void mixedPhoneTvDirectionsUsePinnedTlsAndNonemptyBaselineRestore() throws Exception {
        for (String legacyRole : new String[]{"phone", "tv"}) {
            testDb.clearAllTables();
            String remoteId="fixture-legacy-"+legacyRole;
            var sourceConfig=new com.fongmi.android.tv.bean.Config();sourceConfig.setId(99);sourceConfig.setType(0);sourceConfig.setUrl("https://fixture.invalid/config");sourceConfig.setInterfaceKey("keyB");testDb.getConfigDao().insert(sourceConfig);
            for(int type:new int[]{1,2}){var config=new com.fongmi.android.tv.bean.Config();config.setId(100+type);config.setType(type);config.setUrl("https://fixture.invalid/local-nonpoint/"+type);config.setInterfaceKey("local-nonpoint-"+type);testDb.getConfigDao().insert(config);}
            var channel=new com.fongmi.android.tv.bean.Live();channel.setName("local-live-channel");testDb.getLiveDao().insert(channel);
            var liveKeep=new com.fongmi.android.tv.bean.Keep();liveKeep.setKey("local-live-channel");liveKeep.setType(1);liveKeep.setCid(101);liveKeep.setCreateTime(300);testDb.getKeepDao().insert(liveKeep);
            var sourceHistory=new com.google.gson.Gson().fromJson("{\"key\":\"s@@@v@@@99\",\"cid\":99,\"createTime\":300,\"vodName\":\"new history\"}",com.fongmi.android.tv.bean.History.class);testDb.getHistoryDao().insert(sourceHistory);
            var sourceKeep=new com.google.gson.Gson().fromJson("{\"key\":\"s@@@v@@@99\",\"cid\":99,\"type\":0,\"createTime\":300,\"vodName\":\"new keep\"}",com.fongmi.android.tv.bean.Keep.class);testDb.getKeepDao().insert(sourceKeep);
            try(LegacyReceiver legacy=new LegacyReceiver()) {
                LanSenderCredentialStore.get().put(remoteId,legacy.token,legacy.identity.fingerprint);
                legacy.sender=remoteId;legacy.callbackToken=LanPeers.get().pair(remoteId,LanPeers.get().issuePairingCode());assertNotNull(legacy.callbackToken);
                var profile=LanClient.negotiate(timeouts,legacy.base(),remoteId);assertTrue(profile.legacy);
                var options=com.fongmi.android.tv.bean.SyncOptions.fromSync(profile.select(LanSyncProtocol.options("{\"config\":true,\"history\":true,\"keep\":true,\"loginState\":true}",false))).basicSync(true);
                var mapping=LanClient.readLegacyMapping(timeouts,legacy.base(),remoteId,()->true);
                String backup=com.fongmi.android.tv.bean.Backup.createSync(options).legacyJson(mapping);
                try(var response=LanClient.newCall(timeouts,legacy.base()+"/action?do=sync&mode=1&type=backup&force=false",remoteId,
                        new okhttp3.FormBody.Builder().add("options",options.toString()).add("backup",backup).build()).execute()){assertEquals(response.body().string(),200,response.code());}
                assertEquals("new history",legacy.database.getHistoryDao().find(4,"s@@@v@@@4").getVodName());
                assertEquals("new keep",legacy.database.getKeepDao().find(4,"s@@@v@@@4").getVodName());
                assertEquals(1,legacy.database.getHistoryDao().findAll().size());assertEquals(2,legacy.database.getKeepDao().findAll().size());
                assertNotNull(legacy.database.getConfigDao().find("https://fixture.invalid/receiver-live",1));assertNotNull(legacy.database.getConfigDao().find("https://fixture.invalid/receiver-wall",2));assertEquals(1,legacy.database.getLiveDao().findAll().size());
                assertEquals(0,legacy.database.getHistoryDao().findAll(99).size());
                var callback=tls("/action").newBuilder().addQueryParameter("do","sync").addQueryParameter("mode","2").addQueryParameter("type","backup").build();
                var device=new com.google.gson.JsonObject();device.addProperty("uuid",remoteId);device.addProperty("ip",legacy.base());
                try(var response=pinned().newCall(new Request.Builder().url(callback).headers(Headers.of(LanClientHeaders.of(remoteId,legacy.callbackToken)))
                        .post(new okhttp3.FormBody.Builder().add("options",options.toString()).add("device",device.toString()).build()).build()).execute()){assertEquals(response.body().string(),200,response.code());}
                assertEquals(2,legacy.accepted);assertEquals(2,legacy.mappingProbes);
                assertEquals(2,legacy.database.getKeepDao().findAll().size());
                var fromOld=tls("/action").newBuilder().addQueryParameter("do","sync").addQueryParameter("mode","1").addQueryParameter("type","backup").build();
                String oldBackup="{\"config\":[{\"id\":4,\"type\":0,\"url\":\"https://fixture.invalid/config\"}],\"history\":[{\"key\":\"s@@@v@@@4\",\"cid\":4,\"createTime\":400,\"vodName\":\"old sender history\"}],\"keep\":[{\"key\":\"s@@@v@@@4\",\"cid\":4,\"type\":0,\"createTime\":400,\"vodName\":\"old sender keep\"}]}";
                var oldOptions=options.syncJson();oldOptions.addProperty("paths","TV/CustomCsp");
                okhttp3.MultipartBody oldBody=new okhttp3.MultipartBody.Builder().setType(okhttp3.MultipartBody.FORM).addFormDataPart("options",oldOptions.toString()).addFormDataPart("backup",oldBackup)
                        .addFormDataPart(com.fongmi.android.tv.utils.SyncFiles.PART_NAME,"ignored.zip",RequestBody.create("not a zip; must never be opened",MediaType.get("application/zip"))).build();
                try(var response=pinned().newCall(new Request.Builder().url(fromOld).headers(Headers.of(LanClientHeaders.of(remoteId,legacy.callbackToken))).post(oldBody).build()).execute()){
                    assertEquals(200,response.code());assertTrue(response.body().string().contains("skipped legacy files"));}
                assertEquals("old sender history",testDb.getHistoryDao().find(99,"s@@@v@@@99").getVodName());
                assertEquals("old sender keep",testDb.getKeepDao().find(99,"s@@@v@@@99").getVodName());
                assertEquals(1,testDb.getHistoryDao().findAll().size());assertEquals(2,testDb.getKeepDao().findAll().size());
                assertNotNull(testDb.getConfigDao().find("https://fixture.invalid/local-nonpoint/1",1));assertNotNull(testDb.getConfigDao().find("https://fixture.invalid/local-nonpoint/2",2));assertEquals(1,testDb.getLiveDao().findAll().size());
                assertEquals(0,testDb.getHistoryDao().findAll(4).size());
            }
        }
    }

    @Test public void malformedModeZeroCannotTriggerReciprocalCallback() throws Exception {
        try (LegacyReceiver legacy = new LegacyReceiver()) {
            String remoteId = "fixture-legacy-invalid";
            LanSenderCredentialStore.get().put(remoteId, legacy.token, legacy.identity.fingerprint);
            String token = LanPeers.get().pair(remoteId, LanPeers.get().issuePairingCode());
            assertNotNull(token);
            var action = tls("/action").newBuilder().addQueryParameter("do", "sync").addQueryParameter("mode", "0").addQueryParameter("type", "backup").build();
            var body = new okhttp3.FormBody.Builder().add("options", "{\"history\":true}")
                    .add("device", "{\"uuid\":\"" + remoteId + "\",\"ip\":\"" + legacy.base() + "\"}")
                    .add("backup", "{\"history\":null}").build();
            try (var result = pinned().newCall(new Request.Builder().url(action).headers(Headers.of(LanClientHeaders.of(remoteId,token))).post(body).build()).execute()) {
                assertEquals(400, result.code());
            }
            assertEquals(0,legacy.probes); assertEquals(0,legacy.accepted);
        }
    }

    @Test public void legacyHistoryOrKeepWithoutConfigSelectionFailsBeforeExport() {
        org.junit.Assert.assertThrows(LanSyncProtocol.ProtocolException.class,()->LanSyncProtocol.requireLegacyConfig(LanSyncProtocol.options("{\"history\":true}",false)));
        org.junit.Assert.assertThrows(LanSyncProtocol.ProtocolException.class,()->LanSyncProtocol.requireLegacyConfig(LanSyncProtocol.options("{\"keep\":true}",false)));
        LanSyncProtocol.requireLegacyConfig(LanSyncProtocol.options("{\"config\":true,\"history\":true}",false));
    }
    @Test public void oldRowsMergeByMappedIdentityPreserveNewFieldsAndRespectTombstones() throws Exception {
        var config = new com.fongmi.android.tv.bean.Config(); config.setId(4); config.setType(0); config.setUrl("https://fixture.invalid/config");config.setInterfaceKey("fixture-interface");testDb.getConfigDao().insert(config);
        var history = new com.google.gson.Gson().fromJson("{\"key\":\"s@@@v@@@4\",\"cid\":4,\"createTime\":200,\"vodName\":\"new title\",\"kernelByFlag\":\"local-kernel\",\"position\":2000}",com.fongmi.android.tv.bean.History.class);
        testDb.getHistoryDao().insert(history);
        var keep = new com.google.gson.Gson().fromJson("{\"key\":\"s@@@v@@@4\",\"cid\":4,\"createTime\":200,\"vodName\":\"new keep\",\"type\":0}",com.fongmi.android.tv.bean.Keep.class);testDb.getKeepDao().insert(keep);
        String context="\"config\":[{\"id\":99,\"type\":0,\"url\":\"https://fixture.invalid/config\",\"interfaceKey\":\"fixture-interface\"}]";
        var options=com.fongmi.android.tv.bean.SyncOptions.fromSync(LanSyncProtocol.options("{\"history\":true,\"keep\":true}",true)).basicSync(true);
        String old="{"+context+",\"history\":[{\"key\":\"s@@@v@@@99\",\"cid\":99,\"createTime\":100,\"vodName\":\"old title\"}],\"keep\":[{\"key\":\"s@@@v@@@99\",\"cid\":99,\"type\":0,\"createTime\":100,\"vodName\":\"old keep\"}]}";
        com.fongmi.android.tv.bean.Backup.fromSync(old,options).restoreSync(false);
        assertEquals("new title",testDb.getHistoryDao().find(4,"s@@@v@@@4").getVodName());assertEquals("new keep",testDb.getKeepDao().find(4,"s@@@v@@@4").getVodName());
        String newer="{"+context+",\"history\":[{\"key\":\"s@@@v@@@99\",\"cid\":99,\"createTime\":300,\"vodName\":\"newer title\",\"position\":3000}],\"keep\":[]}";
        com.fongmi.android.tv.bean.Backup.fromSync(newer,options).restoreSync(false);
        assertEquals("newer title",testDb.getHistoryDao().find(4,"s@@@v@@@4").getVodName());
        assertEquals("local-kernel",new com.google.gson.Gson().toJsonTree(testDb.getHistoryDao().find(4,"s@@@v@@@4")).getAsJsonObject().get("kernelByFlag").getAsString());
        var tombstone=new com.fongmi.android.tv.bean.PlaybackDeleteTombstone();tombstone.id="fixture-delete";tombstone.configKey="fixture-interface";tombstone.scope="item";tombstone.siteKey="s";tombstone.vodId="gone";tombstone.historyKey="";tombstone.deletedAt=500;testDb.getPlaybackDeleteTombstoneDao().insertOrUpdate(tombstone);
        String deleted="{"+context+",\"history\":[{\"key\":\"s@@@gone@@@99\",\"cid\":99,\"createTime\":400}],\"keep\":[]}";
        com.fongmi.android.tv.bean.Backup.fromSync(deleted,options).restoreSync(false);assertNull(testDb.getHistoryDao().find(4,"s@@@gone@@@4"));
        var newOptions=com.fongmi.android.tv.bean.SyncOptions.fromSync(LanSyncProtocol.options("{\"history\":true}",false));
        com.fongmi.android.tv.bean.Backup.fromSync("{}",newOptions).restoreSync(true);
        assertEquals(1,testDb.getHistoryDao().findAll().size());
    }

    private static final class LegacyReceiver implements AutoCloseable {
        final String token="A".repeat(43);
        final LanTlsIdentity identity=LanTlsIdentity.load();
        final com.fongmi.android.tv.db.AppDatabase database;
        volatile int probes,accepted,mappingProbes;
        volatile String sender,callbackToken;
        final fi.iki.elonen.NanoHTTPD server;
        LegacyReceiver() throws Exception {
            database=androidx.room.Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().getTargetContext(),com.fongmi.android.tv.db.AppDatabase.class).allowMainThreadQueries().build();
            var config=new com.fongmi.android.tv.bean.Config();config.setId(4);config.setType(0);config.setUrl("https://fixture.invalid/config");config.setInterfaceKey("keyA");database.getConfigDao().insert(config);
            var collision=new com.fongmi.android.tv.bean.Config();collision.setId(5);collision.setType(0);collision.setUrl("https://fixture.invalid/other-config");collision.setInterfaceKey("keyB");database.getConfigDao().insert(collision);
            for(int type:new int[]{1,2}){var retained=new com.fongmi.android.tv.bean.Config();retained.setId(20+type);retained.setType(type);retained.setUrl(type==1?"https://fixture.invalid/receiver-live":"https://fixture.invalid/receiver-wall");retained.setInterfaceKey("receiver-other-"+type);database.getConfigDao().insert(retained);}
            var retainedLive=new com.fongmi.android.tv.bean.Live();retainedLive.setName("receiver-channel");database.getLiveDao().insert(retainedLive);
            var retainedKeep=new com.fongmi.android.tv.bean.Keep();retainedKeep.setKey("receiver-channel");retainedKeep.setType(1);retainedKeep.setCid(21);retainedKeep.setCreateTime(1);database.getKeepDao().insert(retainedKeep);
            fi.iki.elonen.NanoHTTPD candidate=null;
            for(int port=10978;port<=10998;port++) {
                if(port==Server.get().getLanPort())continue;
                candidate=new fi.iki.elonen.NanoHTTPD("127.0.0.1",port){
                    @Override public Response serve(IHTTPSession request) {
                        if("/lan/sync/capabilities".equals(request.getUri())){probes++;return newFixedLengthResponse(Response.Status.NOT_FOUND,MIME_PLAINTEXT,"Not found");}
                        if(!"/action".equals(request.getUri())||!token.equals(request.getHeaders().get(LanActionGate.HEADER_CREDENTIAL)))return newFixedLengthResponse(Response.Status.FORBIDDEN,MIME_PLAINTEXT,"Denied");
                        try {
                            request.parseBody(new HashMap<>());var params=request.getParms();assertEquals("sync",params.get("do"));assertNull(params.get("syncProtocol"));
                            if("2".equals(params.get("mode"))&&"keep".equals(params.get("type"))) {
                                mappingProbes++;
                                var device=LanSyncProtocol.object(params.get("device"));var address=okhttp3.HttpUrl.parse(device.get("ip").getAsString());
                                var url=address.newBuilder().scheme("https").port(address.port()+1000).encodedPath("/action").addQueryParameter("do","sync").addQueryParameter("mode","1").addQueryParameter("type","keep").addQueryParameter("force","false").build();
                                var client=LanClient.pinnedClient(url.host(),identity.fingerprint,5000,5000,5000,5000);
                                String configs="[{\"id\":4,\"name\":\"old interface\",\"url\":\"https://fixture.invalid/config\",\"type\":0,\"time\":1},{\"id\":5,\"name\":\"collision interface\",\"url\":\"https://fixture.invalid/other-config\",\"type\":0,\"time\":1}]";
                                try(var response=client.newCall(new Request.Builder().url(url).headers(Headers.of(LanClientHeaders.of(sender,callbackToken)))
                                        .post(new okhttp3.FormBody.Builder().add("targets","[]").add("configs",configs).build()).build()).execute()){assertEquals(200,response.code());}
                                return newFixedLengthResponse(Response.Status.OK,MIME_PLAINTEXT,"OK");
                            }
                            assertEquals("1",params.get("mode"));assertEquals("backup",params.get("type"));assertEquals("false",params.get("force"));
                            var raw=LanSyncProtocol.object(params.get("backup"));var gson=new com.google.gson.Gson();
                            // Baseline prefers interfaceKey, then exact URL/type, and remaps cid without rewriting keys.
                            var mapping=new HashMap<Integer,Integer>();
                            for(var item:raw.getAsJsonArray("config")){
                                var row=item.getAsJsonObject();com.fongmi.android.tv.bean.Config local=null;
                                if(row.has("interfaceKey")&&!row.get("interfaceKey").isJsonNull()&&!row.get("interfaceKey").getAsString().isEmpty())local=database.getConfigDao().findByInterfaceKey(row.get("interfaceKey").getAsString(),row.get("type").getAsInt());
                                if(local==null)local=database.getConfigDao().find(row.get("url").getAsString(),row.get("type").getAsInt());
                                assertNotNull(local);mapping.put(row.get("id").getAsInt(),local.getId());
                            }
                            assertFalse("legacy point payload must omit live replacement domain",raw.has("live"));
                            if(raw.has("prefers")){assertFalse(raw.getAsJsonObject("prefers").has("config_1"));assertFalse(raw.getAsJsonObject("prefers").has("config_2"));}
                            if(raw.has("history"))for(var element:raw.getAsJsonArray("history")){var row=gson.fromJson(element,com.fongmi.android.tv.bean.History.class);row.setCid(mapping.get(row.getCid()));database.getHistoryDao().insertOrUpdate(row);}
                            if(raw.has("keep"))for(var element:raw.getAsJsonArray("keep")){var row=gson.fromJson(element,com.fongmi.android.tv.bean.Keep.class);row.setCid(mapping.get(row.getCid()));database.getKeepDao().insertOrUpdate(row);}
                            accepted++;return newFixedLengthResponse(Response.Status.OK,MIME_PLAINTEXT,"OK");
                        }catch(Exception|AssertionError e){return newFixedLengthResponse(Response.Status.BAD_REQUEST,MIME_PLAINTEXT,"Invalid legacy shape: "+e.getMessage());}
                    }
                };
                candidate.makeSecure(identity.sockets,new String[]{LanTlsIdentity.PROTOCOL});
                try{candidate.start(5000);break;}catch(java.io.IOException e){candidate.stop();candidate=null;}
            }
            assertNotNull(candidate);server=candidate;
        }
        String base(){return "http://127.0.0.1:"+(server.getListeningPort()-1000);}
        @Override public void close(){server.stop();database.close();}
    }

}
