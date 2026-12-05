package com.fongmi.android.tv.service;

import com.fongmi.android.tv.bean.TmdbConfig;
import com.fongmi.android.tv.metadata.MetadataComments.Kind;
import org.junit.Test;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.util.*;
import okhttp3.*;
import static org.junit.Assert.*;

public class PersonalRecommendationPeopleTest {
    private static class Gateway extends PersonalRecommendationService {
        final Map<File, String> cache = new HashMap<>();
        final List<Request> requests = new ArrayList<>();
        int reads;
        int status = 200;
        String body = "{'items':[]}";
        boolean io, cancel;
        Gateway() { super(null, new TmdbConfig()); }
        @Override protected File doubanCacheDirectory() { return new File("test-people-cache"); }
        @Override protected String readDoubanCache(File file, long ttl) { reads++; return cache.get(file); }
        @Override protected void writeDoubanCache(File file, String body) { cache.put(file, body); }
        @Override protected Response executeDoubanRequest(Request request) throws IOException {
            requests.add(request);
            if (io) throw new IOException("offline fixture");
            if (cancel) Thread.currentThread().interrupt();
            return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status)
                    .message("fixture").body(ResponseBody.create(body, MediaType.get("application/json"))).build();
        }
    }
    private static void reset() throws Exception {
        for (String name : List.of("doubanRequestBlockedUntil", "doubanLastRequestAt")) {
            var f = PersonalRecommendationService.class.getDeclaredField(name); f.setAccessible(true); f.setLong(null, 0);
        }
        var f = PersonalRecommendationService.class.getDeclaredField("doubanCooldownLoaded"); f.setAccessible(true); f.setBoolean(null, true);
    }
    private static String load(Gateway gateway, String method, Object... args) throws Exception {
        Class<?>[] types = Arrays.stream(args).map(a -> a instanceof Boolean ? boolean.class : String.class).toArray(Class<?>[]::new);
        try { return (String) PersonalRecommendationService.class.getMethod(method, types).invoke(gateway, args); }
        catch (NoSuchMethodException e) { throw new AssertionError("Missing strict people facade: " + method, e); }
        catch (InvocationTargetException e) { if (e.getCause() instanceof Exception) throw (Exception) e.getCause(); throw e; }
    }
    @Test public void endpointsAreSourceOwnedFirstWindowsAndNeverResponseCached() throws Exception {
        reset();
        try {
            Gateway g = new Gateway();
            load(g, "loadDoubanPeopleCredits", "123", false);
            load(g, "loadDoubanPeopleCredits", "123", true);
            g.body = "{'id':'7','name':'Person','type':'celebrity'}";
            load(g, "loadDoubanCelebrity", "7");
            g.body = "{'works':[],'total':0}"; load(g, "loadDoubanCelebrityWorks", "7");
            g.body = "{'photos':[],'total':0}"; load(g, "loadDoubanCelebrityPhotos", "7");
            load(g, "loadDoubanCelebrityPhotos", "7");
            assertEquals(List.of("/rexxar/api/v2/movie/123/credits", "/rexxar/api/v2/tv/123/credits",
                    "/rexxar/api/v2/celebrity/7", "/rexxar/api/v2/celebrity/7/works",
                    "/rexxar/api/v2/celebrity/7/photos", "/rexxar/api/v2/celebrity/7/photos"),
                    g.requests.stream().map(r -> r.url().encodedPath()).toList());
            assertEquals("start=0&count=50&sortby=time", g.requests.get(3).url().encodedQuery());
            assertEquals("start=0&count=24", g.requests.get(4).url().encodedQuery());
            assertEquals("https://m.douban.com/movie/subject/123/", g.requests.get(0).header("Referer"));
            assertEquals(0, g.reads); assertTrue(g.cache.isEmpty());
        } finally { reset(); }
    }
    @Test public void malformedIdentityErrorAndIoAreNotEmptySuccess() throws Exception {
        reset();
        try {
            for (String body : List.of("null", "[]", "{}", "{'items':{}}", "{'items':[], 'subject_id':'999'}",
                    "{'items':[], 'subject':{'id':'123','type':'celebrity'}}", "{'items':[], 'code':400}")) {
                Gateway g = new Gateway(); g.body = body;
                assertThrows(IOException.class, () -> load(g, "loadDoubanPeopleCredits", "123", false));
                assertEquals(0, g.reads); assertTrue(g.cache.isEmpty());
                reset();
            }
            Gateway g = new Gateway(); g.io = true;
            assertThrows(IOException.class, () -> load(g, "loadDoubanCelebrity", "7"));
            final Gateway invalid = new Gateway();
            assertThrows(IllegalArgumentException.class, () -> load(invalid, "loadDoubanCelebrity", "0"));
            assertTrue(invalid.requests.isEmpty());
        } finally { reset(); }
    }
    @Test public void peopleShareCooldownAndCancellationWithComments() throws Exception {
        reset();
        try {
            for (int code : List.of(403, 418, 429, 200)) {
                reset(); Gateway g = new Gateway(); g.status = code; g.body = "{'challenge':'captcha'}";
                assertThrows(PersonalRecommendationService.DoubanRateLimitException.class,
                        () -> load(g, "loadDoubanCelebrityPhotos", "7"));
                assertThrows(PersonalRecommendationService.DoubanRateLimitException.class,
                        () -> g.loadDoubanMetadataComments("123", false, Kind.SHORT, 0));
                assertEquals(1, g.requests.size()); assertEquals(1, g.cache.size());
                assertEquals("request_cooldown.txt", g.cache.keySet().iterator().next().getName());
            }
            reset(); Gateway g = new Gateway(); g.cancel = true;
            assertThrows(InterruptedException.class, () -> load(g, "loadDoubanPeopleCredits", "123", false));
            assertTrue(g.cache.isEmpty()); assertTrue(Thread.currentThread().isInterrupted());
        } finally { Thread.interrupted(); reset(); }
    }
    @Test public void strictSectionShapeIdentityAndPreCancellationAreValidated() throws Exception {
        reset();
        try {
            for (String body : List.of("{'id':'9','name':'Wrong'}", "{'id':'7','name':'Wrong','type':'movie'}",
                    "{'id':'7','name':'Person','subject_id':'7'}", "{'name':['Person']}", "{'name':'Person','error':'no'}")) {
                Gateway g=new Gateway(); g.body=body;
                assertThrows(IOException.class,()->load(g,"loadDoubanCelebrity","7")); reset();
            }
            for (String body : List.of("{}", "{'works':null}", "{'works':[null]}", "{'works':[],'celebrity_id':'8'}")) {
                Gateway g=new Gateway(); g.body=body;
                assertThrows(IOException.class,()->load(g,"loadDoubanCelebrityWorks","7")); reset();
            }
            Gateway g=new Gateway(); Thread.currentThread().interrupt();
            assertThrows(InterruptedException.class,()->load(g,"loadDoubanCelebrityPhotos","7"));
            assertTrue(g.requests.isEmpty()); assertTrue(g.cache.isEmpty());
        } finally { Thread.interrupted(); reset(); }
    }
    @Test public void strictSuggestionReadsBypassDiskAndUseSharedThrottle() throws Exception {
        reset();
        try {
            Gateway g=new Gateway(); g.body="[]";
            g.loadDoubanCommentsSuggestions("Film"); g.loadDoubanCommentsSuggestions("Film");
            assertEquals(2,g.requests.size()); assertEquals(0,g.reads); assertTrue(g.cache.isEmpty());
            assertEquals(750L,PersonalRecommendationService.doubanRequestDelay(1000L,1000L,750L));
            reset(); g.status=403;
            long before=System.currentTimeMillis();
            assertThrows(PersonalRecommendationService.DoubanRateLimitException.class,()->load(g,"loadDoubanCelebrity","7"));
            long until=Long.parseLong(g.cache.values().iterator().next());
            assertTrue(until>=before+30*60*1000L); assertTrue(until<=System.currentTimeMillis()+30*60*1000L);
        } finally { reset(); }
    }
    @Test public void legacyCommentsAndAbstractCacheBehaviorRemainDistinct() throws Exception {
        reset();
        try {
            Gateway g = new Gateway(); g.body = "{'interests':[]}";
            g.loadDoubanMetadataComments("123", false, Kind.SHORT, 0);
            g.loadDoubanMetadataComments("123", false, Kind.SHORT, 0);
            assertEquals(2, g.requests.size()); assertEquals(0, g.reads); assertTrue(g.cache.isEmpty());
            g.body = "{'subject':{'id':'123','title':'Film'}}";
            g.loadDoubanMetadataAbstract("123"); g.loadDoubanMetadataAbstract("123");
            assertEquals(3, g.requests.size()); assertEquals(1, g.cache.size()); assertTrue(g.reads > 0);
        } finally { reset(); }
    }
}
