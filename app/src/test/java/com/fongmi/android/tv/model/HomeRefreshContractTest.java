package com.fongmi.android.tv.model;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.exception.ExtractException;
import com.fongmi.android.tv.server.process.Action;

import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import fi.iki.elonen.NanoHTTPD.IHTTPSession;
import fi.iki.elonen.NanoHTTPD.Response;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = HomeRefreshContractTest.TestApp.class)
public class HomeRefreshContractTest {
    public static class TestApp extends App {
        @Override public void onCreate() { }
    }

    private final Site site = Site.get("demo", "Demo");
    private final BlockingQueue<Runnable> callbacks = new LinkedBlockingQueue<>();
    private final List<String> errors = new ArrayList<>();
    private final List<RefreshEvent> legacy = new ArrayList<>();
    private final List<RefreshEvent.HomeContent> requests = new ArrayList<>();
    private final List<RefreshEvent.HomeContentLoaded> loaded = new ArrayList<>();
    private SiteViewModel model;
    private Site previousHome;

    @Before
    public void setup() {
        previousHome = ReflectionHelpers.getField(VodConfig.get(), "home");
        ReflectionHelpers.setField(VodConfig.get(), "home", site);
        EventBus.getDefault().register(this);
    }

    @After
    public void tearDown() {
        EventBus.getDefault().unregister(this);
        ReflectionHelpers.setField(VodConfig.get(), "home", previousHome);
        if (model != null) model.onCleared();
    }

    @Subscribe public void onRefresh(RefreshEvent event) { legacy.add(event); }
    @Subscribe public void onRequest(RefreshEvent.HomeContent event) { requests.add(event); }
    @Subscribe public void onLoaded(RefreshEvent.HomeContentLoaded event) { loaded.add(event); }

    @Test
    public void missingAndEmptySiteKeysMatchAnySiteWhileExplicitKeysAreExact() {
        assertTrue(new RefreshEvent.HomeContent(null).matchesSite("demo"));
        assertTrue(new RefreshEvent.HomeContent("").matchesSite("other"));
        assertTrue(new RefreshEvent.HomeContent("demo").matchesSite("demo"));
        assertFalse(new RefreshEvent.HomeContent("demo").matchesSite("Demo"));
        assertFalse(new RefreshEvent.HomeContent("demo").matchesSite(null));
    }

    @Test
    public void homeActionReturnsHomeAndPostsOnlyTheRequestedSiteOrWildcard() throws Exception {
        assertEquals("home", refresh(Map.of("do", "refresh", "type", "home", "siteKey", "demo")));
        assertEquals("home", refresh(Map.of("do", "refresh", "type", "home")));
        assertEquals(2, requests.size());
        assertEquals("demo", requests.get(0).siteKey());
        assertNull(requests.get(1).siteKey());
        assertTrue(legacy.isEmpty());
        assertTrue(loaded.isEmpty());
    }

    @Test
    public void legacyRefreshActionsRetainTheirPayloadsAndResponses() throws Exception {
        assertEquals("OK", refresh(Map.of("do", "refresh", "type", "category")));
        assertEquals("OK", refresh(Map.of("do", "refresh", "type", "subtitle", "path", "sample.srt")));
        assertEquals("OK", refresh(Map.of("do", "refresh", "type", "danmaku", "path", "sample.xml")));
        assertEquals("OK", refresh(Map.of("do", "refresh", "type", "vod", "json", "{\"vod_id\":\"42\"}")));
        assertEquals(4, legacy.size());
        assertEquals(RefreshEvent.Type.CATEGORY, legacy.get(0).getType());
        assertEquals(RefreshEvent.Type.SUBTITLE, legacy.get(1).getType());
        assertEquals("sample.srt", legacy.get(1).getPath());
        assertEquals(RefreshEvent.Type.DANMAKU, legacy.get(2).getType());
        assertEquals("sample.xml", legacy.get(2).getPath());
        assertEquals(RefreshEvent.Type.VOD_CORE, legacy.get(3).getType());
        assertEquals("42", legacy.get(3).getVod().getId());
        assertTrue(requests.isEmpty());
    }

    private static String refresh(Map<String, String> params) throws Exception {
        IHTTPSession session = (IHTTPSession) Proxy.newProxyInstance(IHTTPSession.class.getClassLoader(),
                new Class<?>[]{IHTTPSession.class}, (proxy, method, args) -> {
                    if (method.getName().equals("getParms")) return params;
                    throw new AssertionError(method);
                });
        Action action = new Action();
        assertTrue(Action.isActionPath("/action"));
        // 明文 /action 进 handlePlaintext 前要先过「局域网控制授权」，这里只验 refresh 动作本身，
        // 所以直接调执行层 doJob（参数只来自 params，不碰 session），不伪造未配对的放行。
        java.lang.reflect.Method job = Action.class.getDeclaredMethod("doJob", String.class, Map.class, Map.class);
        job.setAccessible(true);
        try (Response response = (Response) job.invoke(action, params.get("do"), params, Map.of())) {
            assertEquals(200, response.getStatus().getRequestStatus());
            return new String(response.getData().readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    public void refreshPublishesTheSameResultAndTheRequestedSiteKey() throws Exception {
        Site other = Site.get("other", "Other");
        Result fresh = Result.empty();
        model = new SiteViewModel(callbacks::add, requested -> requested == other ? fresh : Result.empty(), errors::add);
        model.refreshHomeContent(other);
        nextCallback().run();
        assertSame(fresh, model.getResult().getValue());
        assertEquals(1, loaded.size());
        assertEquals("other", loaded.get(0).siteKey());
        assertSame(fresh, loaded.get(0).result());
        assertTrue(errors.isEmpty());
    }

    @Test
    public void refreshExceptionSilentlyPreservesExistingResult() throws Exception {
        verifyFailedRefresh(requested -> { throw new Exception("offline"); });
        assertTrue(errors.isEmpty());
    }

    @Test
    public void nonzeroRefreshCodeSilentlyPreservesExistingResult() throws Exception {
        Result failed = Result.fromJson("{\"code\":7}");
        assertEquals(7, failed.getCode().intValue());
        verifyFailedRefresh(requested -> failed);
        assertTrue(errors.isEmpty());
    }

    @Test
    public void extractionErrorNotifiesWithoutReplacingExistingResult() throws Exception {
        verifyFailedRefresh(requested -> { throw new ExtractException("bad catalog"); });
        assertEquals(List.of("bad catalog"), errors);
    }

    private void verifyFailedRefresh(SiteViewModel.HomeLoader failure) throws Exception {
        Result existing = Result.empty();
        model = new SiteViewModel(callbacks::add, requested -> requested == site ? existing : failure.load(requested), errors::add);
        model.homeContent();
        nextCallback().run();
        assertSame(existing, model.getResult().getValue());
        model.refreshHomeContent(Site.get("other", "Other"));
        nextCallback().run();
        assertSame(existing, model.getResult().getValue());
        assertTrue(loaded.isEmpty());
    }

    @Test
    public void initialFailurePublishesEmptyResultToEndLoading() throws Exception {
        model = new SiteViewModel(callbacks::add, requested -> { throw new Exception("offline"); }, errors::add);
        model.homeContent();
        nextCallback().run();
        assertNotNull(model.getResult().getValue());
        assertTrue(model.getResult().getValue().getList().isEmpty());
        assertTrue(loaded.isEmpty());
        assertTrue(errors.isEmpty());
    }

    @Test
    public void emptySiteDoesNotSupersedePendingRefresh() throws Exception {
        Result fresh = Result.empty();
        model = new SiteViewModel(callbacks::add, requested -> fresh, errors::add);
        model.refreshHomeContent(site);
        Runnable delivery = nextCallback();
        model.refreshHomeContent(new Site());
        model.refreshHomeContent(null);
        delivery.run();
        assertSame(fresh, model.getResult().getValue());
        assertEquals(1, loaded.size());
        assertEquals("demo", loaded.get(0).siteKey());
    }

    @Test
    public void clearingViewModelDiscardsQueuedRefreshDelivery() throws Exception {
        model = new SiteViewModel(callbacks::add, requested -> Result.empty(), errors::add);
        model.refreshHomeContent(site);
        Runnable delivery = nextCallback();
        var result = model.getResult();
        model.onCleared();
        model = null;
        delivery.run();
        assertNull(result.getValue());
        assertTrue(loaded.isEmpty());
        assertTrue(errors.isEmpty());
    }

    @Test
    public void refreshDiscardsQueuedCategoryDelivery() throws Exception {
        List<Site> previousSites = ReflectionHelpers.getField(VodConfig.get(), "sites");
        OkHttpClient previousClient = ReflectionHelpers.getField(com.github.catvod.net.OkHttp.get(), "client");
        OkHttpClient client = new OkHttpClient.Builder().proxy(java.net.Proxy.NO_PROXY).callTimeout(5, TimeUnit.SECONDS).build();
        try (MockWebServer server = new MockWebServer()) {
            server.start();
            ReflectionHelpers.setField(com.github.catvod.net.OkHttp.get(), "client", client);
            Site catalog = Site.get("cat", "Catalog");
            catalog.setType(1);
            catalog.setApi(server.url("/api").toString());
            ReflectionHelpers.setField(VodConfig.get(), "sites", List.of(catalog));
            server.enqueue(new MockResponse().setBody("{\"list\":[{\"vod_id\":\"1\",\"vod_name\":\"Cat\"}]}"));
            Result fresh = Result.fromJson("{\"class\":[{\"type_id\":\"1\",\"type_name\":\"Movies\"}]}");
            model = new SiteViewModel(callbacks::add, requested -> fresh, errors::add);
            model.categoryContent("cat", "1", "1", true, new HashMap<>());
            Runnable staleCategory = nextCallback();
            model.refreshHomeContent(catalog);
            Runnable refreshDelivery = nextCallback();
            staleCategory.run();
            assertNull(model.getResult().getValue());
            refreshDelivery.run();
            assertSame(fresh, model.getResult().getValue());
            assertEquals(1, loaded.size());
        } finally {
            ReflectionHelpers.setField(VodConfig.get(), "sites", previousSites);
            ReflectionHelpers.setField(com.github.catvod.net.OkHttp.get(), "client", previousClient);
            client.connectionPool().evictAll();
            client.dispatcher().executorService().shutdownNow();
        }
    }

    private Runnable nextCallback() throws InterruptedException {
        Runnable callback = callbacks.poll(5, TimeUnit.SECONDS);
        assertNotNull("Expected a home loader callback", callback);
        return callback;
    }
}
