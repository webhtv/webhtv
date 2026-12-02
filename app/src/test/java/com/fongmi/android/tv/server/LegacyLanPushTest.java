package com.fongmi.android.tv.server;

import com.fongmi.android.tv.bean.Device;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import okhttp3.*;
import okhttp3.mockwebserver.*;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.net.ProxySelector;
import java.net.URI;
import java.util.List;
import java.util.concurrent.*;
import static org.junit.Assert.*;

public class LegacyLanPushTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    static LegacyLanPush.Target target(MockWebServer server) throws IOException {
        return LegacyLanPush.forTesting("Old TV", "127.0.0.1", server.getPort(), "old-tv", 0);
    }
    static MockResponse device() { return new MockResponse().setBody("{\"uuid\":\"old-tv\",\"type\":0,\"name\":\"Old TV\"}"); }
    private File apk() throws Exception { File f=temp.newFile("file-"+System.nanoTime()+".apk"); java.nio.file.Files.write(f.toPath(), new byte[]{80,75,3,4,0,-1,13,10}); return f; }
    private LegacyLanPush.Operation operation(MockWebServer server) throws Exception { return LegacyLanPush.apk(target(server),apk(),"sample.apk",null); }

    @Test public void sendsApkToActualUnpairedHttpReceiver() throws Exception {
        try (MockWebServer old = new MockWebServer()) {
            old.start(); old.enqueue(device()); old.enqueue(new MockResponse().setBody("APK received"));
            File apk=apk(); long[] progress={0};
            LegacyLanPush.apk(target(old),apk,"sample.apk",(written,total)->progress[0]=written).execute();
            var probe=old.takeRequest(1,TimeUnit.SECONDS); assertEquals("GET",probe.getMethod()); assertEquals("/device",probe.getPath()); assertEquals(0,probe.getBodySize());
            var post=old.takeRequest(1,TimeUnit.SECONDS); assertEquals("POST",post.getMethod()); assertEquals("/action?do=apk",post.getPath());
            String wire=post.getBody().clone().readString(java.nio.charset.StandardCharsets.ISO_8859_1);
            assertTrue(wire.contains("name=\"apk\"; filename=\"sample.apk\""));
            assertTrue(wire.contains("Content-Type: application/vnd.android.package-archive"));
            assertTrue(wire.contains("name=\"size\"\r\n\r\n8\r\n"));
            assertTrue(wire.contains("name=\"name\"\r\n\r\nsample.apk\r\n"));
            String digest=java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(java.nio.file.Files.readAllBytes(apk.toPath())));
            assertTrue(wire.contains("name=\"sha256\"\r\n\r\n"+digest+"\r\n"));
            assertTrue(wire.contains(new String(java.nio.file.Files.readAllBytes(apk.toPath()),java.nio.charset.StandardCharsets.ISO_8859_1)));
            assertEquals(8,progress[0]); assertEquals(2,old.getRequestCount()); clean(probe); clean(post);
        }
    }
    @Test public void apkWaitsForOldReceiverValidationBeyondProbeBudgetWithoutRetry() throws Exception {
        try (MockWebServer old = new MockWebServer()) {
            old.start(); old.enqueue(device());
            old.enqueue(new MockResponse().setBody("APK received").setHeadersDelay(21, TimeUnit.SECONDS));
            File file = apk(); long[] uploaded = {0}; long started = System.nanoTime();
            try {
                LegacyLanPush.apk(target(old), file, "sample.apk", (written, total) -> uploaded[0] = written).execute();
            } finally {
                assertEquals("all APK bytes uploaded before receiver validation", file.length(), uploaded[0]);
                assertEquals("one probe and one POST, never a retry", 2, old.getRequestCount());
            }
            assertTrue(TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - started) >= 21);
            assertEquals("/device", old.takeRequest().getPath());
            assertEquals("/action?do=apk", old.takeRequest().getPath());
        }
    }

    @Test public void probeStaysShortAndApkTransferHasFiniteExistingWorkloadBudget() throws Exception {
        var factory = LegacyLanPush.class.getDeclaredMethod("client", boolean.class); factory.setAccessible(true);
        for (boolean transfer : new boolean[]{false, true}) {
            OkHttpClient client = (OkHttpClient) factory.invoke(null, transfer);
            try {
                assertEquals(4000, client.connectTimeoutMillis());
                assertEquals(transfer ? com.fongmi.android.tv.Constant.TIMEOUT_SYNC_TRANSFER : 8000, client.readTimeoutMillis());
                assertEquals(transfer ? com.fongmi.android.tv.Constant.TIMEOUT_SYNC_TRANSFER : 8000, client.writeTimeoutMillis());
                assertEquals(transfer ? com.fongmi.android.tv.Constant.TIMEOUT_SYNC_TRANSFER : 20000, client.callTimeoutMillis());
                assertTrue(client.callTimeoutMillis() > 0 && client.callTimeoutMillis() <= 600000);
                assertFalse(client.retryOnConnectionFailure());assertFalse(client.followRedirects());assertFalse(client.followSslRedirects());
                assertEquals(java.net.Proxy.NO_PROXY, client.proxy());assertSame(CookieJar.NO_COOKIES, client.cookieJar());
                assertTrue(client.interceptors().isEmpty());assertTrue(client.networkInterceptors().isEmpty());
            } finally {client.connectionPool().evictAll();client.dispatcher().executorService().shutdown();}
        }
    }

    @Test public void secureBaselineStillRejectsUnpairedOldReceiverWithoutSending() throws Exception {
        Field id=field(Device.class,"identityUuid"),ready=field(Device.class,"identityReady"),credentials=field(LanSenderCredentialStore.class,"credentials");
        Object oldId=id.get(null),oldReady=ready.get(null),oldStore=credentials.get(null);
        try(MockWebServer server=new MockWebServer()) {
            server.start();id.set(null,"phone");ready.set(null,true);
            credentials.set(null,new LanSenderCredentials(new LanPeerPersist.SecretBox(){public String seal(String s){return s;}public String open(String s){return s;}},new LanPeerPersist.ValueStore(){public String read(){return "";}public void write(String s){}}));
            IOException denied=assertThrows(IOException.class,()->LanClient.newCall(new OkHttpClient(),"http://127.0.0.1:9978/action?do=apk","old-tv",RequestBody.create("not sent",MediaType.get("text/plain"))));
            assertEquals("Pair with the receiver first",denied.getMessage());assertEquals(0,server.getRequestCount());
        } finally {id.set(null,oldId);ready.set(null,oldReady);credentials.set(null,oldStore);}
    }
    @Test public void productionPolicyOnlyAllowsCanonicalPrivateIpv4AndOldPorts() throws Exception {
        for(String host:new String[]{"10.0.0.1","172.16.0.1","172.31.255.254","192.168.1.2"}) {
            assertEquals("http://"+host+":9978/",LegacyLanPush.target("TV","http://"+host,"id",0).address());
            LegacyLanPush.target("TV","http://"+host+":9998/","id",1);
        }
        for(String value:new String[]{"http://127.0.0.1:9978","http://169.254.1.1:9978","http://8.8.8.8:9978","http://224.1.1.1:9978","http://172.15.1.1:9978","http://172.32.1.1:9978","http://192.169.1.1:9978","http://0.0.0.0:9978","http://[::1]:9978","http://tv.local:9978","https://192.168.1.1:9978","http://192.168.1.1:9977","http://192.168.1.1:9999","http://192.168.1.1:80","http://192.168.1.1:9978/path","http://192.168.1.1:9978/?q=x","http://192.168.1.1:9978/#x","http://user@192.168.1.1:9978","http://192.168.01.1:9978","http://192.168.1.256:9978","http://192.168.1.1:9978/../","http://192.168.1.1:9978//"})
            assertThrows(value,IOException.class,()->LegacyLanPush.target("TV",value,"id",0));
    }
    @Test public void invalidIdentityAndOversizedProbeSendNoPayload() throws Exception {
        for(String body:new String[]{"{\"uuid\":\"other\",\"type\":0}","<html>OK</html>","{uuid:'old-tv',type:0}","{\"uuid\":\"old-tv\",\"type\":0.5}","{\"uuid\":\"old-tv\",\"type\":\"0\"}","{\"uuid\":\"old-tv\",\"type\":2}","{\"uuid\":\"old-tv\",\"type\":0} {}","{\"uuid\":\"old-tv\",\"uuid\":\"old-tv\",\"type\":0}"," ".repeat(8193)}) {
            try(MockWebServer server=new MockWebServer()) {server.start();server.enqueue(new MockResponse().setBody(body));assertThrows(IOException.class,operation(server)::execute);assertEquals(1,server.getRequestCount());}
        }
    }
    @Test public void redirectNeverLeaksToSecondServerAtProbeOrPost() throws Exception {
        for(boolean atProbe:new boolean[]{true,false})try(MockWebServer old=new MockWebServer();MockWebServer other=new MockWebServer()) {
            old.start();other.start();if(!atProbe)old.enqueue(device());old.enqueue(new MockResponse().setResponseCode(307).addHeader("Location",other.url("/action")));
            assertThrows(IOException.class,operation(old)::execute);assertEquals(atProbe?1:2,old.getRequestCount());assertEquals(0,other.getRequestCount());
        }
    }
    @Test public void historicalOkAfterCompleteUploadExplainsMissingApkReceiptWithoutRetry() throws Exception {
        for (String response : new String[]{"OK", " \r\nOK\t"}) try (MockWebServer old = new MockWebServer()) {
            old.start(); old.enqueue(device()); old.enqueue(new MockResponse().setBody(response));
            File file = apk(); long[] progress = {0, 0};
            var op = LegacyLanPush.apk(target(old), file, "sample.apk", (written, total) -> {
                progress[0] = written; progress[1] = total;
            });
            IOException rejected = assertThrows(IOException.class, op::execute);
            assertEquals(file.length(), progress[0]); assertEquals(file.length(), progress[1]);
            var probe = old.takeRequest(1, TimeUnit.SECONDS); var post = old.takeRequest(1, TimeUnit.SECONDS);
            assertNotNull(probe); assertNotNull(post);
            assertEquals("/device", probe.getPath()); assertEquals("/action?do=apk", post.getPath());
            assertTrue(post.getBody().clone().readString(java.nio.charset.StandardCharsets.ISO_8859_1)
                    .contains(new String(java.nio.file.Files.readAllBytes(file.toPath()), java.nio.charset.StandardCharsets.ISO_8859_1)));
            clean(probe); clean(post);
            assertEquals("Legacy operation already used", assertThrows(IOException.class, op::execute).getMessage());
            assertEquals(2, old.getRequestCount());
            assertEquals("接收端未确认 APK，可能不支持 APK 接收；100% 仅表示上传完成，请确认电视端正在运行支持此功能的版本", rejected.getMessage());
        }
    }
    @Test public void unsupportedApkReceiptsNeverExposeResponseBodiesOrHeaders() throws Exception {
        for (String response : new String[]{"", "<html>secret-response</html>", "{\"success\":true,\"token\":\"secret-response\"}", "arbitrary OK"})
            try (MockWebServer old = new MockWebServer()) {
                old.start(); old.enqueue(device());
                old.enqueue(new MockResponse().setBody(response).addHeader("Content-Type", "secret-header"));
                var op = operation(old);
                IOException rejected = assertThrows(IOException.class, op::execute);
                assertThrows(IOException.class, op::execute); assertEquals(2, old.getRequestCount());
                assertEquals("接收端未确认 APK 接收；上传完成不代表接收成功", rejected.getMessage());
            }
    }
    @Test public void configReceiptMismatchUsesSeparateConfigDiagnosis() throws Exception {
        try (MockWebServer old = new MockWebServer()) {
            old.start(); old.enqueue(device()); old.enqueue(new MockResponse().setBody("APK received"));
            var rows = LegacyLanPush.configRows(List.of(LegacyConfigPushTest.row(0, "https://example.test/config")));
            var op = LegacyLanPush.config(target(old), rows);
            IOException rejected = assertThrows(IOException.class, op::execute);
            assertThrows(IOException.class, op::execute); assertEquals(2, old.getRequestCount());
            assertEquals("接收端未确认配置接收；发送完成不代表接收成功", rejected.getMessage());
        }
    }
    @Test public void errorsAndHtmlNeverRetryOrReportSuccess() throws Exception {
        for(int code:new int[]{400,403,500,200})try(MockWebServer old=new MockWebServer()) {
            old.start();old.enqueue(device());old.enqueue(new MockResponse().setResponseCode(code).setBody("<html>OK</html>"));
            var op=operation(old);assertThrows(IOException.class,op::execute);assertThrows(IOException.class,op::execute);assertEquals(2,old.getRequestCount());
        }
    }
    @Test public void cancelDelayedProbeBeforeFileBodyAndCancelDelayedPost() throws Exception {
        for(boolean duringProbe:new boolean[]{true,false})try(MockWebServer old=new MockWebServer()) {
            old.start(); if(!duringProbe)old.enqueue(device());
            old.enqueue((duringProbe?device():new MockResponse().setBody("APK received")).setBodyDelay(3,TimeUnit.SECONDS));
            File file=apk();var op=LegacyLanPush.apk(target(old),file,"sample.apk",null);
            ExecutorService executor=Executors.newSingleThreadExecutor();
            try { Future<?> task=executor.submit(()->{assertThrows(IOException.class,op::execute);});
                assertNotNull(old.takeRequest(2,TimeUnit.SECONDS));if(!duringProbe)assertNotNull(old.takeRequest(2,TimeUnit.SECONDS));
                op.cancel();task.get(2,TimeUnit.SECONDS);assertEquals(duringProbe?1:2,old.getRequestCount());
            } finally {executor.shutdownNow();}
        }
    }
    @Test public void preparedFileChangedDuringProbeNeverUploads() throws Exception {
        try(MockWebServer old=new MockWebServer()) {
            old.start();File file=apk();
            old.setDispatcher(new okhttp3.mockwebserver.Dispatcher(){@Override public MockResponse dispatch(RecordedRequest request){try{java.nio.file.Files.writeString(file.toPath(),"changed");}catch(IOException e){throw new AssertionError(e);}return device();}});
            var operation=LegacyLanPush.apk(target(old),file,"sample.apk",null);
            assertThrows(IOException.class,operation::execute);assertEquals(1,old.getRequestCount());
        }
    }
    @Test public void timeoutAtProbeSendsNoBusinessBody() throws Exception {
        try(MockWebServer old=new MockWebServer()) {old.start();old.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE));
            assertThrows(IOException.class,operation(old)::execute);assertEquals(1,old.getRequestCount());}
    }
    @Test public void systemProxyAndGlobalInterceptorsNeverRunAndCookiesNeverForward() throws Exception {
        var previous=ProxySelector.getDefault();int[] hits={0};java.util.List<String> trace=new java.util.ArrayList<>();
        var field=field(com.github.catvod.net.OkHttp.class,"client");Object global=com.github.catvod.net.OkHttp.get(),saved=field.get(global);
        try(MockWebServer old=new MockWebServer()) {
            field.set(global,new OkHttpClient.Builder().addInterceptor(chain->{hits[0]++;throw new IOException("global interceptor");}).build());
            ProxySelector.setDefault(new ProxySelector(){public List<java.net.Proxy> select(URI uri){hits[0]++;trace.add(uri+java.util.Arrays.toString(Thread.currentThread().getStackTrace()));return List.of(new java.net.Proxy(java.net.Proxy.Type.HTTP,new java.net.InetSocketAddress("127.0.0.1",1)));}public void connectFailed(URI uri,java.net.SocketAddress addr,IOException e){}});
            old.start();old.enqueue(device().addHeader("Set-Cookie","secret=value"));old.enqueue(new MockResponse().setBody("APK received"));operation(old).execute();
            clean(old.takeRequest());clean(old.takeRequest());assertEquals(trace.toString(),0,hits[0]);
        } finally {ProxySelector.setDefault(previous);field.set(global,saved);}
    }
    static void clean(RecordedRequest request) {
        for(String name:new String[]{"Authorization","Cookie","X-WebHTV-Device","X-WebHTV-Credential","Proxy-Authorization"})assertNull(name,request.getHeader(name));
        assertFalse(request.getBody().clone().readUtf8().contains("name=\"device\""));
    }
    static Field field(Class<?> type,String name)throws Exception {Field f=type.getDeclaredField(name);f.setAccessible(true);return f;}
}
