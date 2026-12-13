package com.fongmi.android.tv.player.danmaku;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.net.Uri;

import com.fongmi.chaquo.Spider.Emitter;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = android.app.Application.class)
public class SpiderDanmakuBridgeTest {

    @Test
    public void actualJavaEmitterReceivesContentAndStateThroughEmitMethod() throws Exception {
        List<JSONObject> received = new ArrayList<>();
        Emitter emitter = emitter(received::add);

        emitter.emit("{\"text\":\"probe\",\"size\":42.5,\"colors\":[1,16777215]}");
        emitter.emit("{\"state\":\"ready\",\"msg\":\"connected\"}");
        emitter.emit("{\"state\":\"retrying\"}");
        emitter.emit("{\"state\":\"error\"}");

        assertEquals(4, received.size());
        assertEquals("probe", received.get(0).getString("text"));
        assertEquals(42.5, received.get(0).getDouble("size"), 0d);
        assertEquals(16777215, received.get(0).getJSONArray("colors").getInt(1));
        assertEquals("ready", received.get(1).getString("state"));
        assertEquals("retrying", received.get(2).getString("state"));
        assertEquals("error", received.get(3).getString("state"));
        detach(emitter);
    }

    @Test
    public void actualJavaEmitterRejectsInvalidJsonAndDetachesLateDelivery() throws Exception {
        List<JSONObject> received = new ArrayList<>();
        Emitter emitter = emitter(received::add);
        for (String invalid : new String[]{"{broken", "[]", "null", "3"}) {
            try {
                emitter.emit(invalid);
                fail("Invalid serialized object was accepted");
            } catch (JSONException expected) {
                assertTrue(received.isEmpty());
            }
        }
        detach(emitter);
        detach(emitter);
        emitter.emit("{\"text\":\"late\"}");
        emitter.emit("not json");
        assertTrue(received.isEmpty());
    }

    @Test
    public void bothJavaUrlHelpersEncodeOpaqueSiteKeyAndSingleIdSegment() {
        com.github.catvod.crawler.Spider spider = new com.github.catvod.crawler.Spider() {};
        spider.siteKey = "site:key/one";
        String url = spider.getDanmakuUrl("room/one");

        assertEquals("spider://site%3Akey%2Fone/room%2Fone", url);
        assertEquals(url, spider.danmakuUrl("room/one"));
        assertEquals(url, com.github.catvod.crawler.Spider.getDanmakuUrl(spider.siteKey, "room/one"));
        assertEquals(url, com.github.catvod.crawler.Spider.danmakuUrl(spider.siteKey, "room/one"));
        DanmakuUrlPolicy.SpiderSource source = DanmakuUrlPolicy.parseSpider(Uri.parse(url));
        assertEquals("site:key/one", source.siteKey());
        assertEquals("room/one", source.id());
    }

    @Test
    public void existingJavaSpiderWithoutDanmakuOverrideStillLoadsAndRejectsOnlySubscription() throws Exception {
        com.github.catvod.crawler.Spider spider = new com.github.catvod.crawler.Spider() {};
        assertEquals("", spider.homeContent(false));
        try {
            spider.danmaku("room", item -> {});
            fail("Unsupported subscription was silently accepted");
        } catch (UnsupportedOperationException expected) {
            assertTrue(expected.getMessage().contains("does not support"));
        }
    }

    private static Emitter emitter(Consumer<JSONObject> listener) throws Exception {
        Constructor<Emitter> constructor = Emitter.class.getDeclaredConstructor(Consumer.class);
        constructor.setAccessible(true);
        return constructor.newInstance(listener);
    }

    private static void detach(Emitter emitter) throws Exception {
        Method close = Emitter.class.getDeclaredMethod("close");
        close.setAccessible(true);
        close.invoke(emitter);
    }
}
