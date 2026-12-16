package com.fongmi.android.tv.server;

import com.fongmi.android.tv.bean.Config;
import com.google.gson.*;
import org.junit.Test;
import okhttp3.mockwebserver.*;
import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static org.junit.Assert.*;

public class LegacyConfigPushTest {
    static Config row(int type,String url) {
        JsonObject value=new JsonObject();value.addProperty("id",7+type);value.addProperty("type",type);value.addProperty("name","Address");value.addProperty("url",url);
        value.addProperty("interfaceKey","must-not-leak");value.addProperty("json","secret-site-json");value.addProperty("home","secret-home");
        return new Gson().fromJson(value,Config.class);
    }
    @Test public void oldHttpReceivesOnlyConfigurationWhitelistWithAllOtherOptionsFalse() throws Exception {
        try(MockWebServer old=new MockWebServer()) {
            old.start();old.enqueue(LegacyLanPushTest.device());old.enqueue(new MockResponse().setBody("OK"));
            Config source=row(0,"https://example.test/config?token=sensitive");
            var rows=LegacyLanPush.configRows(List.of(source,row(1,"http://10.0.0.1/live"),row(2,"https://example.test/wall")));
            source.setUrl("file:///changed-after-projection");
            LegacyLanPush.config(LegacyLanPushTest.target(old),rows).execute();
            var probe=old.takeRequest();LegacyLanPushTest.clean(probe);var request=old.takeRequest();LegacyLanPushTest.clean(request);
            assertEquals("/action?do=sync&mode=1&type=backup",request.getPath());assertEquals("POST",request.getMethod());
            Map<String,String> form=form(request.getBody().readUtf8());assertEquals(Set.of("options","backup","force"),form.keySet());assertEquals("false",form.get("force"));
            var options=JsonParser.parseString(form.get("options")).getAsJsonObject();assertEquals(12,options.size());
            for(var entry:options.entrySet()) {
                if(entry.getKey().equals("paths")) assertEquals("",entry.getValue().getAsString());
                else assertEquals(entry.getKey().equals("config"),entry.getValue().getAsBoolean());
            }
            var backup=JsonParser.parseString(form.get("backup")).getAsJsonObject();assertEquals(Set.of("config"),backup.keySet());assertEquals(3,backup.getAsJsonArray("config").size());
            for(var value:backup.getAsJsonArray("config"))assertEquals(Set.of("id","type","name","url"),value.getAsJsonObject().keySet());
            assertEquals("https://example.test/config?token=sensitive",backup.getAsJsonArray("config").get(0).getAsJsonObject().get("url").getAsString());
            assertFalse(form.get("backup").contains("secret"));assertEquals(2,old.getRequestCount());
        }
    }
    @Test public void invalidLocalAndScriptRowsFailWholeOperationBeforeNetwork() throws Exception {
        for(String url:new String[]{"","file:///storage/a.json","clan://localhost/a","proxy://config","javascript:alert(1)","js://config","https://user:pass@example.test/config","http://localhost:9978/proxy","http://127.0.0.1:9978/proxy"}) {
            assertThrows(url,IOException.class,()->LegacyLanPush.configRows(List.of(row(0,"https://example.test/ok"),row(1,url))));
        }
        assertThrows(IOException.class,()->LegacyLanPush.configRows(Collections.emptyList()));
        assertThrows(IOException.class,()->LegacyLanPush.configRows(List.of(row(3,"https://example.test/unsupported"))));
    }
    @Test public void onlyExactOldNanoOkMeansConfigReceived() throws Exception {
        for(String response:new String[]{"", "{\"success\":true}","<html>OK</html>","failed","OK".repeat(5000)})try(MockWebServer old=new MockWebServer()) {
            old.start();old.enqueue(LegacyLanPushTest.device());old.enqueue(new MockResponse().setBody(response));
            var op=LegacyLanPush.config(LegacyLanPushTest.target(old),LegacyLanPush.configRows(List.of(row(0,"https://example.test/config"))));
            assertThrows(IOException.class,op::execute);assertEquals(2,old.getRequestCount());
        }
    }
    static Map<String,String> form(String body) {
        Map<String,String> values=new HashMap<>();for(String part:body.split("&")){String[] kv=part.split("=",2);values.put(URLDecoder.decode(kv[0],StandardCharsets.UTF_8),URLDecoder.decode(kv[1],StandardCharsets.UTF_8));}return values;
    }
}
