package com.fongmi.android.tv.api;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.utils.Util;
import com.github.catvod.net.OkHttp;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import java.io.IOException;
import java.net.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.TimeUnit;

import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = SiteApiRelativeCoverTest.TestApp.class)
public class SiteApiRelativeCoverTest {
    public static class TestApp extends App {
        @Override public void onCreate() { }
    }

    private final HttpUrl base = HttpUrl.get("https://example.test/catalog/api?pg=1");

    @Test
    public void relativePicturesUseTheResponseSchemeOriginAndDirectory() {
        assertResolved("/upload/a.jpg", "https://example.test/upload/a.jpg");
        assertResolved("img/a.jpg", "https://example.test/catalog/img/a.jpg");
        assertResolved("//cdn.example.com/a.jpg", "https://cdn.example.com/a.jpg");
    }

    @Test
    public void pictureHeaderSuffixesStayVerbatim() {
        for (String suffix : List.of("@Headers={\"X-Key\":\"a b\"}", "@Cookie=id=a b; key=c",
                "@Referer=https://origin.test/watch?a=1&b=2", "@User-Agent=TV Box/1.0")) {
            assertResolved("img/a.jpg" + suffix, "https://example.test/catalog/img/a.jpg" + suffix);
        }
    }

    @Test
    public void absoluteUrisAndEmptyPicturesAreUntouched() {
        for (String uri : List.of("http://EXAMPLE.test/a.jpg", "https://EXAMPLE.test:443/a.jpg",
                "data:image/png;base64,AAAA", "file:///local/a.jpg", "")) assertResolved(uri, uri);
    }

    @Test
    public void typeFourKeepsRelativePictures() {
        Site site = Site.get("demo", "Demo");
        site.setType(4);
        assertEquals("img/a.jpg", SiteApi.parseResult(site, base, body(4, "img/a.jpg")).getVod().getPic());
    }

    @Test
    public void xmlCatalogResolvesCoversAcrossEveryEndpoint() throws Exception {
        verifyCatalog(0);
    }

    @Test
    public void jsonCatalogResolvesCoversAcrossEveryEndpoint() throws Exception {
        verifyCatalog(1);
    }

    private void verifyCatalog(int type) throws Exception {
        List<Site> previousSites = ReflectionHelpers.getField(VodConfig.get(), "sites");
        OkHttpClient previousClient = ReflectionHelpers.getField(OkHttp.get(), "client");
        OkHttpClient client = new OkHttpClient.Builder().proxy(Proxy.NO_PROXY).callTimeout(5, TimeUnit.SECONDS).build();
        try (MockWebServer server = new MockWebServer()) {
            server.start();
            ReflectionHelpers.setField(OkHttp.get(), "client", client);
            Site site = Site.get("demo", "Demo");
            site.setType(type);
            site.setApi(server.url("/catalog/api").toString());
            ReflectionHelpers.setField(VodConfig.get(), "sites", List.of(site));

            server.enqueue(new MockResponse().setBody(body(type, "/upload/a.jpg")));
            assertEquals(server.url("/upload/a.jpg").toString(), SiteApi.homeContent(site).getVod().getPic());

            server.enqueue(new MockResponse().setBody(body(type, "img/a.jpg")));
            assertEquals(server.url("/catalog/img/a.jpg").toString(),
                    SiteApi.categoryContent("demo", "1", "1", false, new HashMap<>()).getVod().getPic());

            server.enqueue(new MockResponse().setResponseCode(302).setHeader("Location", "/detail/response"));
            server.enqueue(new MockResponse().setBody(body(type, "img/b.jpg")));
            assertEquals(server.url("/detail/img/b.jpg").toString(), SiteApi.detailContent("demo", "42").getVod().getPic());

            server.enqueue(new MockResponse().setBody(body(type, "//cdn.example.com/a.jpg")));
            assertEquals("http://cdn.example.com/a.jpg", SiteApi.searchContent(site, "film", false, "1").getVod().getPic());

            server.enqueue(new MockResponse().setBody(body(type, "")));
            server.enqueue(new MockResponse().setResponseCode(302).setHeader("Location", "/supplement/response"));
            server.enqueue(new MockResponse().setBody(body(type, "img/c.jpg@User-Agent=TV Box")));
            assertEquals(server.url("/supplement/img/c.jpg") + "@User-Agent=TV Box",
                    SiteApi.homeContent(site).getVod().getPic());
            assertEquals(8, server.getRequestCount());
        } finally {
            ReflectionHelpers.setField(VodConfig.get(), "sites", previousSites);
            ReflectionHelpers.setField(OkHttp.get(), "client", previousClient);
            client.connectionPool().evictAll();
            client.dispatcher().executorService().shutdownNow();
        }
    }

    private static String body(int type, String pic) {
        if (type == 0) return "<rss><list><video><id>42</id><name>Film</name><pic>" + pic + "</pic></video></list></rss>";
        return "{\"list\":[{\"vod_id\":\"42\",\"vod_name\":\"Film\",\"vod_pic\":\"" + pic + "\"}]}";
    }

    private void assertResolved(String input, String expected) {
        Vod vod = new Vod();
        vod.setPic(input);
        SiteApi.resolvePic(vod, base);
        assertEquals(expected, vod.getPic());
    }

    @Test
    public void cleanTrimsPlainTextAndAcceptsMissingDescriptions() {
        assertEquals("first  line\nsecond", Util.clean(" \n first  line\nsecond \r\n"));
        assertEquals("first  line\nsecond", Util.clean("\u00A0\u3000first  line\nsecond\u3000\u00A0"));
        assertEquals("", Util.clean(null));
        assertEquals("", Util.clean(""));
    }

    @Test
    public void homeContentRejectsHttpErrorsAndMalformedBodiesWhileAcceptingValidEmpty() throws Exception {
        OkHttpClient previousClient = ReflectionHelpers.getField(OkHttp.get(), "client");
        OkHttpClient client = new OkHttpClient.Builder().proxy(Proxy.NO_PROXY).callTimeout(5, TimeUnit.SECONDS).build();
        try (MockWebServer server = new MockWebServer()) {
            server.start();
            ReflectionHelpers.setField(OkHttp.get(), "client", client);
            for (int type : new int[]{0, 1, 4}) {
                Site site = Site.get("home-" + type, "Home " + type);
                site.setType(type);
                site.setApi(server.url("/home/" + type).toString());
                server.enqueue(new MockResponse().setResponseCode(500).setBody("server error"));
                assertHomeFails(site);
                server.enqueue(new MockResponse().setResponseCode(200).setBody("<html>502 Bad Gateway</html>"));
                assertHomeFails(site);
                server.enqueue(new MockResponse().setResponseCode(200).setBody(type == 0 ? "<rss><list/></rss>" : "{}"));
                assertTrue(SiteApi.homeContent(site).getList().isEmpty());
            }
        } finally {
            ReflectionHelpers.setField(OkHttp.get(), "client", previousClient);
            client.connectionPool().evictAll();
            client.dispatcher().executorService().shutdownNow();
        }
    }

    private static void assertHomeFails(Site site) {
        try {
            SiteApi.homeContent(site);
            fail("Expected homeContent failure for type " + site.getType());
        } catch (Exception expected) {
            assertTrue(expected.getMessage() != null || expected.getClass().getSimpleName().contains("Exception"));
        }
    }

    @Test
    public void cleanTrimsEachHtmlParagraphAndKeepsParagraphBreaks() {
        assertEquals("first\n\nsecond", Util.clean("<p>\u00A0first\u3000</p><p>\u3000second\u00A0</p>"));
    }

    @Test
    public void spiderHomeParserRejectsMalformedNonEmptyBodiesWhileAcceptingEmptyAndBlank() throws Exception {
        for (String malformed : List.of("<html>502 Bad Gateway</html>", "{bad", "null")) {
            try {
                SiteApi.parseSpiderHomeResult(malformed);
                fail("Expected IOException for malformed spider home body: " + malformed);
            } catch (IOException expected) {
                assertNotNull(expected.getMessage());
            }
        }
        for (String valid : List.of("{}", "", "   ")) {
            assertNotNull(SiteApi.parseSpiderHomeResult(valid));
        }
    }
}
