package com.fongmi.android.tv.server;

import com.fongmi.android.tv.bean.Device;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.lang.reflect.Field;
import java.security.KeyStore;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import static org.junit.Assert.*;

public class LanSyncClientTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private MockWebServer server;
    private String base, pin;
    private Object oldStore, oldId, oldReady;
    private final String credential = "A".repeat(43);
    private final OkHttpClient profile = new OkHttpClient.Builder().callTimeout(2, TimeUnit.SECONDS).build();
    @Before public void setUp() throws Exception {
        oldId = field(Device.class,"identityUuid").get(null); oldReady=field(Device.class,"identityReady").get(null);
        field(Device.class,"identityUuid").set(null,"phone"); field(Device.class,"identityReady").set(null,true);
        oldStore=field(LanSenderCredentialStore.class,"credentials").get(null);
        KeyStore keys=LanSecureChannelTest.generate(temp.getRoot().toPath(),"sync");
        pin=java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(keys.getCertificate("sync").getEncoded()));
        KeyManagerFactory managers=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()); managers.init(keys,"changeit".toCharArray());
        SSLContext context=SSLContext.getInstance("TLSv1.2"); context.init(managers.getKeyManagers(),null,null);
        server=new MockWebServer(); server.useHttps(context.getSocketFactory(),false);
        int port;
        port=-1;
        for(int candidate=10978;candidate<=10998;candidate++) { try(java.net.ServerSocket socket=new java.net.ServerSocket(candidate)) { port=candidate; break; } catch(java.io.IOException ignored) { } }
        if(port<0) throw new java.io.IOException("No test TLS port");
        server.start(port); base="http://127.0.0.1:"+(port-1000);
        savePin(pin);
    }
    private void savePin(String value) throws Exception {
        LanSenderCredentials store=new LanSenderCredentials(new LanPeerPersist.SecretBox() {
            public String seal(String s) { return s; } public String open(String s) { return s; }
        },new LanPeerPersist.ValueStore() { public String read() { return ""; } public void write(String s) { } });
        store.put("tv",credential,value); field(LanSenderCredentialStore.class,"credentials").set(null,store);
    }
    @After public void tearDown() throws Exception {
        if(server!=null)server.shutdown(); field(LanSenderCredentialStore.class,"credentials").set(null,oldStore);
        field(Device.class,"identityUuid").set(null,oldId); field(Device.class,"identityReady").set(null,oldReady);
    }
    @Test public void pinnedPairedProbeHasOnlyCapsPathAndAuthenticatedHeaders() throws Exception {
        server.enqueue(new MockResponse().setBody(LanSyncProtocol.capabilities("tv").toString()));
        var peer=LanClient.negotiate(profile,base,"tv"); assertFalse(peer.legacy);
        RecordedRequest request=server.takeRequest(2,TimeUnit.SECONDS);
        assertEquals("GET",request.getMethod()); assertEquals(LanSyncProtocol.CAPABILITIES_PATH,request.getPath());
        assertEquals("phone",request.getHeader(LanActionGate.HEADER_DEVICE)); assertEquals(credential,request.getHeader(LanActionGate.HEADER_CREDENTIAL));
        assertEquals(0,request.getBodySize());
    }
    @Test public void realTls404UsesBasicButOtherResponsesNeverFallback() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(404)); assertTrue(LanClient.negotiate(profile,base,"tv").legacy);
        for(int status:new int[]{401,403,302,500}) {
            server.enqueue(new MockResponse().setResponseCode(status).addHeader("Location",base+"/action?do=sync"));
            assertThrows(LanSyncProtocol.ProtocolException.class,()->LanClient.negotiate(profile,base,"tv"));
        }
        assertEquals(5,server.getRequestCount());
    }
    @Test public void incorrectIdentityAndMalformedJsonNeverBecomeLegacy() throws Exception {
        server.enqueue(new MockResponse().setBody(LanSyncProtocol.capabilities("other-tv").toString()));
        assertThrows(LanSyncProtocol.ProtocolException.class,()->LanClient.negotiate(profile,base,"tv"));
        server.enqueue(new MockResponse().setBody("{broken"));
        assertThrows(LanSyncProtocol.ProtocolException.class,()->LanClient.negotiate(profile,base,"tv"));
        assertEquals(2,server.getRequestCount());
    }
    @Test public void wrongPinAndUnpairedTargetNeverSendBusinessOrDowngrade() throws Exception {
        savePin("0".repeat(64));
        assertThrows(java.io.IOException.class,()->LanClient.negotiate(profile,base,"tv"));
        assertThrows(java.io.IOException.class,()->LanClient.newCapabilitiesCall(profile,base,"different-tv"));
        assertEquals(0,server.getRequestCount());
        assertThrows(java.io.IOException.class,()->LanClient.newCapabilitiesCall(profile,base+"/action?do=sync","tv"));
        assertThrows(java.io.IOException.class,()->LanClient.newCapabilitiesCall(profile,base.replace("http:","https:"),"tv"));
    }
    static Field field(Class<?> c,String name) throws Exception { Field f=c.getDeclaredField(name); f.setAccessible(true); return f; }
}
