package com.fongmi.android.tv.server;

import com.fongmi.android.tv.server.process.Action;
import org.junit.Test;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;
import fi.iki.elonen.NanoHTTPD.Response;
import static org.junit.Assert.assertEquals;

public class LanSyncProtocolTest {
    @Test public void unknownProtocolIsRejectedBeforeAnyCallback() throws Exception {
        assertEquals(409, receive(Map.of("mode", "2", "type", "backup", "syncProtocol", "99")).getStatus().getRequestStatus());
    }
    @Test public void malformedOptionsAreRejectedEvenOnCallbackOnlyMode() throws Exception {
        assertEquals(400, receive(Map.of("mode", "2", "type", "backup", "options", "{broken")).getStatus().getRequestStatus());
    }
    @Test public void legacyForceCannotBeAnEmptySuccess() throws Exception {
        assertEquals(409, receive(Map.of("mode", "2", "type", "keep", "force", "true")).getStatus().getRequestStatus());
    }
    @Test public void onlyPairedPinned404SelectsBasicProfile() {
        var peer = LanSyncProtocol.capabilities(404, null, "tv");
        org.junit.Assert.assertTrue(peer.legacy);
        org.junit.Assert.assertEquals(java.util.Set.of("config", "history", "keep"), peer.features);
        for (int code : new int[]{401,403,301,302,500,503}) org.junit.Assert.assertThrows(LanSyncProtocol.ProtocolException.class, () -> LanSyncProtocol.capabilities(code, null, "tv"));
    }
    @Test public void exactFeaturesAndIdentityAreRequired() {
        var root = LanSyncProtocol.capabilities("tv");
        root.getAsJsonArray("features").add("futureOptional");
        org.junit.Assert.assertEquals(java.util.Set.copyOf(LanSyncProtocol.FEATURES), LanSyncProtocol.capabilities(200, root.toString(), "tv").features);
        org.junit.Assert.assertThrows(LanSyncProtocol.ProtocolException.class, () -> LanSyncProtocol.capabilities(200, root.toString(), "other"));
        root.addProperty("protocol", 9);
        org.junit.Assert.assertThrows(LanSyncProtocol.ProtocolException.class, () -> LanSyncProtocol.capabilities(200, root.toString(), "tv"));
    }
    @Test public void malformedCapabilitiesAndUnknownRequiredAreErrors() {
        for (String text : new String[]{"null", "{broken", "{}", "{\"device\":\"tv\",\"protocol\":\"1\",\"features\":[]}", "{\"device\":\"tv\",\"protocol\":1,\"features\":[false]}", "{\"device\":\"tv\",\"protocol\":1,\"features\":[],\"required\":[\"future\"]}"})
            org.junit.Assert.assertThrows(LanSyncProtocol.ProtocolException.class, () -> LanSyncProtocol.capabilities(200, text, "tv"));
        org.junit.Assert.assertThrows(LanSyncProtocol.ProtocolException.class, () -> LanSyncProtocol.capabilities(200, " ".repeat(8193), "tv"));
        var root = LanSyncProtocol.capabilities("tv");
        for(int i=0;i<65;i++) root.getAsJsonArray("features").add("future"+i);
        org.junit.Assert.assertThrows(LanSyncProtocol.ProtocolException.class, () -> LanSyncProtocol.capabilities(200, root.toString(), "tv"));
        org.junit.Assert.assertThrows(LanSyncProtocol.ProtocolException.class, () -> LanSyncProtocol.legacy().select(LanSyncProtocol.options("{\"loginState\":true}",false)));
    }
    @Test public void invalidProtocolAndLegacySensitiveFilesAreRejected() throws Exception {
        for (String marker : new String[]{"null", "1.0", "-1", "true"}) assertEquals(400, receive(Map.of("mode","2","type","keep","syncProtocol",marker)).getStatus().getRequestStatus());
        assertEquals(409, receive(Map.of("mode","2","type","backup","options","{\"history\":true,\"loginState\":true}")).getStatus().getRequestStatus());
    }
    @Test public void allFourPhoneTvDirectionsShareNegotiatedMarkerAndLegacyProfile() {
        assertEquals("&syncProtocol=1", LanSyncProtocol.capabilities(200,LanSyncProtocol.capabilities("tv").toString(),"tv").marker());
        assertEquals("", LanSyncProtocol.legacy().marker());
        org.junit.Assert.assertThrows(LanSyncProtocol.ProtocolException.class, () -> LanSyncProtocol.legacy().select(LanSyncProtocol.options("{\"settings\":true}", false)));
    }
    @Test public void explicitProtocolCannotBypassValidationThroughPcScope() throws Exception {
        assertEquals(409,receive(Map.of("type","history","configKey","pc-scope","syncProtocol","99","mode","1")).getStatus().getRequestStatus());
        assertEquals(400,receive(Map.of("type","history","configKey","pc-scope","syncProtocol","1","mode","unknown")).getStatus().getRequestStatus());
        assertEquals(200,receive(Map.of("type","history","configKey","pc-scope","mode","unknown")).getStatus().getRequestStatus());
    }
    @Test public void callbackHistoryRejectsMalformedConfigBeforeLookingUpPeer() throws Exception {
        for (String config : new String[]{"{}", "{\"id\":1,\"type\":\"0\",\"url\":\"https://example.invalid/config\"}", "{\"id\":1,\"type\":0,\"url\":false}"}) {
            Response response = receive(Map.of("mode","2","type","history","syncProtocol","1","config",config));
            String message = new String(response.getData().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
            assertEquals(400,response.getStatus().getRequestStatus());
            org.junit.Assert.assertTrue("config must fail before missing callback identity: " + message,
                    message.contains("config") || message.contains("type") || message.contains("url"));
        }
    }
    @Test public void legacyProjectionMapsEveryIdentityWithoutMutatingInput() {
        var source=LanSyncProtocol.object("{\"config\":[{\"id\":99,\"type\":0,\"url\":\"https://example.invalid/config\",\"json\":\"selected-config\"}],\"history\":[{\"key\":\"s@@@v@@@99@@@reader\",\"legacyKey\":\"old@@@id@@@99\",\"cid\":99,\"createTime\":3}],\"keep\":[{\"key\":\"s@@@v@@@99\",\"cid\":99,\"type\":0,\"createTime\":4}],\"tmdbSeasonProgress\":[{\"sourceHistoryKey\":\"s@@@v@@@99\",\"cid\":99}]}");
        var original=source.deepCopy();
        var mapped=LanSyncProtocol.projectLegacy(source,LanSyncProtocol.configMapping("[{\"id\":4,\"type\":0,\"url\":\"https://example.invalid/config\",\"name\":\"old\",\"time\":1}]"));
        assertEquals(4,mapped.getAsJsonArray("config").get(0).getAsJsonObject().get("id").getAsInt());
        assertEquals("s@@@v@@@4@@@reader",mapped.getAsJsonArray("history").get(0).getAsJsonObject().get("key").getAsString());
        assertEquals("old@@@id@@@4",mapped.getAsJsonArray("history").get(0).getAsJsonObject().get("legacyKey").getAsString());
        assertEquals("s@@@v@@@4",mapped.getAsJsonArray("keep").get(0).getAsJsonObject().get("key").getAsString());
        assertEquals(4,mapped.getAsJsonArray("keep").get(0).getAsJsonObject().get("cid").getAsInt());
        assertEquals("s@@@v@@@4",mapped.getAsJsonArray("tmdbSeasonProgress").get(0).getAsJsonObject().get("sourceHistoryKey").getAsString());
        assertEquals(original,source);
    }
    @Test public void legacyProjectionRejectsMissingAmbiguousAndCrossTypeMappings() {
        var source=LanSyncProtocol.object("{\"config\":[{\"id\":99,\"type\":0,\"url\":\"https://example.invalid/config\"}],\"keep\":[{\"key\":\"s@@@v@@@99\",\"cid\":99}]}");
        for(String mapping:new String[]{"[]","[{\"id\":4,\"type\":1,\"url\":\"https://example.invalid/config\"}]","[{\"id\":4,\"type\":0,\"url\":\"https://example.invalid/config\"},{\"id\":5,\"type\":0,\"url\":\"https://example.invalid/config\"}]"})
            org.junit.Assert.assertThrows(LanSyncProtocol.ProtocolException.class,()->LanSyncProtocol.projectLegacy(source,LanSyncProtocol.array(mapping)));
    }
    @Test public void mappingCaptureCannotContinueAfterCancellationOrDuplicateCallback() {
        var active=new java.util.concurrent.atomic.AtomicBoolean(true);
        var capture=new LanSyncProtocol.MappingCapture("tv",active::get);
        capture.accept("[{\"id\":4,\"type\":0,\"url\":\"https://example.invalid/config\"}]","[]");
        assertEquals(1,capture.result().size());
        org.junit.Assert.assertThrows(LanSyncProtocol.ProtocolException.class,()->capture.accept("[]","[]"));
        active.set(false);
        org.junit.Assert.assertThrows(LanSyncProtocol.ProtocolException.class,capture::result);
    }
    @Test public void archiveRestoreOrderNeverDependsOnMultipartMapIteration() throws Exception {
        var options=com.fongmi.android.tv.bean.SyncOptions.fromSync(LanSyncProtocol.options("{\"spider\":true,\"paths\":\"TV\",\"mpvConfig\":true,\"loginState\":true}",false));
        var files=new java.util.LinkedHashMap<String,String>();
        files.put("loginStateFiles","missing-login.zip");files.put("mpvConfigFiles","missing-mpv.zip");files.put("syncFiles","missing-sync.zip");
        var order=new java.util.ArrayList<String>();
        java.lang.Class<?> sink=java.util.Arrays.stream(Action.class.getDeclaredClasses()).filter(type->type.getSimpleName().equals("SyncArchiveRestore")).findFirst().orElseThrow();
        Object restore=java.lang.reflect.Proxy.newProxyInstance(sink.getClassLoader(),new java.lang.Class<?>[]{sink},(proxy,method,args)->{order.add((String)args[0]);return null;});
        Method method=Action.class.getDeclaredMethod("restoreSyncArchives",Map.class,com.fongmi.android.tv.bean.SyncOptions.class,sink);method.setAccessible(true);method.invoke(null,files,options,restore);
        assertEquals(java.util.List.of("syncFiles","mpvConfigFiles","loginStateFiles"),order);
    }
    @Test public void legacyUrlMappingDropsForeignInterfaceKeyCollision() {
        var source=LanSyncProtocol.object("{\"config\":[{\"id\":99,\"type\":0,\"url\":\"https://fixture.invalid/U\",\"interfaceKey\":\"keyB\"}],\"keep\":[{\"cid\":99,\"key\":\"s@@@v@@@99\",\"type\":0}]}");
        var projected=LanSyncProtocol.projectLegacy(source,LanSyncProtocol.array("[{\"id\":4,\"type\":0,\"url\":\"https://fixture.invalid/U\"},{\"id\":5,\"type\":0,\"url\":\"https://fixture.invalid/V\"}]"));
        var config=projected.getAsJsonArray("config").get(0).getAsJsonObject();
        org.junit.Assert.assertFalse("unverified sender key would override receiver URL mapping",config.has("interfaceKey"));
        assertEquals(4,config.get("id").getAsInt());
        assertEquals(4,projected.getAsJsonArray("keep").get(0).getAsJsonObject().get("cid").getAsInt());
        org.junit.Assert.assertTrue("new/new and regular source retain the stable interface key",source.getAsJsonArray("config").get(0).getAsJsonObject().has("interfaceKey"));
    }
    @Test public void legacyOutgoingProjectionIsPointOnlyAndPreservesOtherEndpointData() {
        var source=LanSyncProtocol.object("{\"config\":[{\"id\":99,\"type\":0,\"url\":\"https://fixture.invalid/U\"},{\"id\":7,\"type\":1,\"url\":\"https://fixture.invalid/live\"},{\"id\":8,\"type\":2,\"url\":\"https://fixture.invalid/wall\"}],\"history\":[{\"cid\":99,\"key\":\"s@@@v@@@99\"},{\"cid\":7,\"key\":\"live@@@entry@@@7\"}],\"keep\":[{\"cid\":99,\"type\":0,\"key\":\"s@@@v@@@99\"},{\"cid\":7,\"type\":1,\"key\":\"channel\"}],\"live\":[{\"name\":\"local channel\"}],\"prefers\":{\"config_0\":\"https://fixture.invalid/U\",\"config_1\":\"https://fixture.invalid/live\",\"config_2\":\"https://fixture.invalid/wall\"},\"tmdbSeasonProgress\":[{\"cid\":99,\"sourceHistoryKey\":\"s@@@v@@@99\"},{\"cid\":7,\"sourceHistoryKey\":\"live@@@entry@@@7\"}]}");
        var original=source.deepCopy();
        var projected=LanSyncProtocol.projectLegacy(source,LanSyncProtocol.array("[{\"id\":4,\"type\":0,\"url\":\"https://fixture.invalid/U\"}]"));
        assertEquals(1,projected.getAsJsonArray("config").size());assertEquals(1,projected.getAsJsonArray("history").size());assertEquals(1,projected.getAsJsonArray("keep").size());assertEquals(1,projected.getAsJsonArray("tmdbSeasonProgress").size());
        org.junit.Assert.assertFalse("omit live, do not replace it with empty list",projected.has("live"));
        org.junit.Assert.assertFalse(projected.getAsJsonObject("prefers").has("config_1"));org.junit.Assert.assertFalse(projected.getAsJsonObject("prefers").has("config_2"));assertEquals("https://fixture.invalid/U",projected.getAsJsonObject("prefers").get("config_0").getAsString());
        assertEquals(original,source);
    }
    @Test public void legacyNonPointOnlySelectionCannotReturnEmptySuccess() {
        var source=LanSyncProtocol.object("{\"config\":[{\"id\":7,\"type\":1,\"url\":\"https://fixture.invalid/live\"}],\"live\":[{\"name\":\"channel\"}],\"keep\":[{\"cid\":7,\"type\":1,\"key\":\"channel\"}]}");
        org.junit.Assert.assertThrows(LanSyncProtocol.ProtocolException.class,()->LanSyncProtocol.projectLegacy(source,LanSyncProtocol.array("[]")));
    }
    @Test public void captureReauthorizesAfterParsingBodyBeforeCollectingMapping() throws Exception {
        var capture=new LanSyncProtocol.MappingCapture("phone",()->true);
        var identityCtor=LanTlsIdentity.class.getDeclaredConstructor(javax.net.ssl.SSLServerSocketFactory.class,String.class);identityCtor.setAccessible(true);
        var identity=identityCtor.newInstance((javax.net.ssl.SSLServerSocketFactory)javax.net.ssl.SSLServerSocketFactory.getDefault(),"0".repeat(64));
        var listener=new LanTlsServer(0,identity,capture);
        var allowed=new java.util.concurrent.atomic.AtomicBoolean(true);var checks=new java.util.concurrent.atomic.AtomicInteger();
        Action gate=new Action(){@Override public LanActionGate.Verdict authorize(fi.iki.elonen.NanoHTTPD.IHTTPSession request,String action){checks.incrementAndGet();return LanActionGate.decide(allowed.get()?LanPeerAuthorization.Decision.ALLOW:LanPeerAuthorization.Decision.UNAUTHORIZED);}};
        var field=LanTlsServer.class.getDeclaredField("action");field.setAccessible(true);field.set(listener,gate);
        var params=new HashMap<String,String>();params.put("do","sync");params.put("mode","1");params.put("type","keep");params.put("force","false");
        java.lang.Class<?> session=fi.iki.elonen.NanoHTTPD.IHTTPSession.class;
        Object request=java.lang.reflect.Proxy.newProxyInstance(session.getClassLoader(),new java.lang.Class<?>[]{session},(proxy,method,args)->{
            return switch(method.getName()) {
                case "getHeaders" -> Map.of(LanActionGate.HEADER_DEVICE,"phone","content-type","application/x-www-form-urlencoded","content-length","200");
                case "getUri" -> "/action";
                case "getMethod" -> fi.iki.elonen.NanoHTTPD.Method.POST;
                case "getParms" -> params;
                case "getParameters" -> {var all=new HashMap<String,java.util.List<String>>();params.forEach((k,v)->all.put(k,java.util.List.of(v)));yield all;}
                case "parseBody" -> {allowed.set(false);params.put("configs","[{\"id\":4,\"type\":0,\"url\":\"https://fixture.invalid/config\"}]");params.put("targets","[]");yield null;}
                default -> throw new UnsupportedOperationException(method.getName());
            };
        });
        try {var response=listener.serve((fi.iki.elonen.NanoHTTPD.IHTTPSession)request);assertEquals(403,response.getStatus().getRequestStatus());org.junit.Assert.assertTrue(checks.get()>=2);org.junit.Assert.assertThrows(LanSyncProtocol.ProtocolException.class,capture::result);}
        finally {listener.stop();}
    }
    static Response receive(Map<String, String> params) throws Exception {
        Method method = Action.class.getDeclaredMethod("onSync", Map.class, Map.class);
        method.setAccessible(true);
        return (Response) method.invoke(new Action(), new HashMap<>(params), new HashMap<>());
    }
}
