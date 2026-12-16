package com.fongmi.android.tv.bean;

import static org.junit.Assert.*;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import org.junit.Test;

public class TimeshiftTest {
    private static final long NOW = 1700000100000L;
    private final Gson gson = new Gson();

    @Test
    public void jsonResolverReplacesEpochMillisecondsAndReturnsLiveAtZero() throws Exception {
        Timeshift item = config("https://example.test/resolve?time={time}", 1700000000000L, 60000);
        assertEquals("https://example.test/resolve?time=1700000012345", url(item, 1700000012345L));
        assertEquals("https://example.test/resolve?time=0", url(item, 0));
    }

    @Test
    public void encodedTokensAreCaseInsensitiveWithoutDecodingOtherEscapes() throws Exception {
        Timeshift item = config("https://example.test/%2Fresolve?time=%7Btime%7D&again=%7bTiMe%7d", 1700000000000L, 60000);
        assertEquals("https://example.test/%2Fresolve?time=1700000012345&again=1700000012345", url(item, 1700000012345L));
    }

    @Test
    public void windowStartsAtProviderStartUntilSlidingWindowPassesIt() throws Exception {
        Timeshift item = config("https://example.test/?time={time}", 1700000070000L, 60000);
        assertTrue(valid(item, NOW));
        assertEquals(1700000070000L, start(item, NOW));
        assertEquals(1700000100000L, start(item, 1700000160000L));
    }

    @Test
    public void slidingWindowAndLargeWindowStayInMilliseconds() throws Exception {
        Timeshift item = config("https://example.test/?time={time}", 1700000000000L, 60000);
        assertEquals(1700000040000L, start(item, NOW));
        Timeshift large = config("https://example.test/?time={time}", 1, Long.MAX_VALUE);
        assertTrue(valid(large, NOW));
        assertEquals(1L, start(large, NOW));
    }

    @Test
    public void missingConfigurationHasNoUsableCapability() throws Exception {
        assertFalse(valid(json("{}"), NOW));
        assertFalse(valid(json("{\"url\":\"https://example.test/?time={time}\",\"window\":60000}"), NOW));
        assertFalse(valid(json("{\"url\":\"https://example.test/?time={time}\",\"start\":1700000000000}"), NOW));
        assertFalse(valid(json("{\"start\":1700000000000,\"window\":60000}"), NOW));
    }

    @Test
    public void rejectsNonpositiveAndFutureTimeConfiguration() throws Exception {
        for (long providerStart : new long[]{-1, 0, NOW, NOW + 1}) {
            assertFalse(valid(config("https://example.test/?time={time}", providerStart, 60000), NOW));
        }
        for (long window : new long[]{-1, 0}) {
            assertFalse(valid(config("https://example.test/?time={time}", 1700000000000L, window), NOW));
        }
    }

    @Test
    public void requiresHttpResolverHostAndTimeToken() throws Exception {
        for (String resolver : new String[]{"", "https://example.test/", "rtsp://example.test/{time}",
                "ftp://example.test/{time}", "/resolve?time={time}", "http:///resolve?time={time}",
                "https://example.test/bad space?time={time}", "https://example.test/?time=%7Btime"}) {
            assertFalse(resolver, valid(config(resolver, 1700000000000L, 60000), NOW));
        }
    }

    @Test
    public void malformedFieldsFailClosedWithoutRejectingTheJsonDocument() throws Exception {
        for (String input : new String[]{"{\"url\":\"https://example.test/?time={time}\",\"start\":\"bad\",\"window\":60000}",
                "{\"url\":\"https://example.test/?time={time}\",\"start\":1700000000000,\"window\":0.5}",
                "{\"url\":[],\"start\":1700000000000,\"window\":60000}"}) {
            assertFalse(valid(json(input), NOW));
        }
    }

    @Test
    public void invalidHttpPortsAreNotAdvertisedAsUsableCapabilities() throws Exception {
        for (String resolver : new String[]{"https://example.test:0/resolve?time={time}",
                "https://example.test:65536/resolve?time={time}"}) {
            assertFalse(valid(config(resolver, 1700000000000L, 60000), NOW));
        }
    }

    private Timeshift config(String resolver, long providerStart, long window) throws Exception {
        JsonObject input = new JsonObject();
        input.addProperty("url", resolver);
        input.addProperty("start", providerStart);
        input.addProperty("window", window);
        return json(input.toString());
    }

    private Timeshift json(String input) {
        return gson.fromJson(input, Timeshift.class);
    }

    private boolean valid(Timeshift item, long now) throws Exception {
        return item.isValid(now);
    }

    private long start(Timeshift item, long now) throws Exception {
        return item.getStart(now);
    }

    private String url(Timeshift item, long epoch) throws Exception {
        return item.getUrl(epoch);
    }
}
