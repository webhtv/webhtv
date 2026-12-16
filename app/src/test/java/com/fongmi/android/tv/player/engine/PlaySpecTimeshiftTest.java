package com.fongmi.android.tv.player.engine;

import static org.junit.Assert.*;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Timeshift;
import com.github.catvod.Init;
import com.github.catvod.utils.Auth;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import java.util.Map;
import okhttp3.HttpUrl;
import okhttp3.Request;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = PlaySpecTimeshiftTest.TestApp.class)
public class PlaySpecTimeshiftTest {
    public static class TestApp extends App {
        @Override public void onCreate() { Init.set(this); }
    }

    @Test
    public void fromResultCarriesJsonProviderCapabilityAndScopedAuthToPlayback() {
        Result result = provider();
        PlaySpec spec = PlaySpec.from(result, "channel", null);
        assertSame(result.getTimeshift(), spec.getTimeshift());
        assertEquals("https://stream.example.test/resolve?time=1700000012345", spec.getTimeshift().getUrl(1700000012345L));
        assertSame(result.getAuth(), spec.getAuth());
        assertEquals("Basic dXNlcjpwYXNz", spec.getAuth().prepare(new Request.Builder().url("https://stream.example.test/segment.ts").build()).header("Authorization"));
        assertEquals("https://stream.example.test/live.m3u8", spec.getUrl());
        assertEquals("Fixture", spec.getHeaders().get("User-Agent"));
        assertSame(result, spec.getParseResult());
    }

    @Test
    public void bothParseConstructorsKeepProviderCapabilityAndAuth() {
        Result result = provider();
        for (PlaySpec spec : new PlaySpec[]{PlaySpec.fromParse(result, "channel", null), PlaySpec.fromParse(result, "channel", null, true)}) {
            assertSame(result.getTimeshift(), spec.getTimeshift());
            assertSame(result.getAuth(), spec.getAuth());
            assertSame(result, spec.getParseResult());
            assertTrue(spec.isParseSource());
            assertNull(spec.getUrl());
        }
    }

    @Test
    public void formatRetryKeepsSnapshotCapabilityAndAuthAfterParsedResultChanges() {
        Result result = provider();
        PlaySpec spec = PlaySpec.fromParse(result, "channel", null, true);
        Timeshift provider = result.getTimeshift();
        spec.setUrl("https://stream.example.test/segment.m3u8");
        spec.setHeaders(Map.of("Referer", "https://stream.example.test/"));
        spec.setPlaybackTraceId("p-1a-2");
        result.setTimeshift(null);
        PlaySpec retry = spec.copyWithFormat("application/x-mpegURL");
        assertSame(provider, retry.getTimeshift());
        assertSame(result.getAuth(), retry.getAuth());
        assertSame(spec.getPlaybackRoute(), retry.getPlaybackRoute());
        assertEquals("p-1a-2", retry.getPlaybackTraceId());
        assertEquals("https://stream.example.test/segment.m3u8", retry.getUrl());
        assertEquals("https://stream.example.test/", retry.getHeaders().get("Referer"));
        assertTrue(retry.isParseUseParse());
        assertTrue(retry.isParseSource());
    }

    @Test
    public void absentAndInvalidCapabilitiesDoNotChangeExistingPlaybackInputs() {
        Result absent = Result.objectFrom("{\"url\":\"https://stream.example.test/live.m3u8\"}");
        for (PlaySpec spec : new PlaySpec[]{PlaySpec.from(absent, "channel", null), PlaySpec.fromParse(absent, "channel", null),
                PlaySpec.from("channel", "https://stream.example.test/live.m3u8", Map.of(), null)}) {
            assertNull(spec.getTimeshift());
            assertNull(spec.copyWithFormat("video/mp2t").getTimeshift());
        }
        Result invalid = Result.objectFrom("{\"url\":\"https://stream.example.test/live.m3u8\",\"timeshift\":{\"url\":\"https://stream.example.test/resolve?time={time}\",\"start\":\"bad\",\"window\":60000}}");
        PlaySpec spec = PlaySpec.from(invalid, "channel", null);
        assertEquals("https://stream.example.test/live.m3u8", spec.getUrl());
        assertFalse(spec.getTimeshift().isValid(1700000100000L));
    }

    private Result provider() {
        Result result = Result.objectFrom("{\"url\":\"https://stream.example.test/live.m3u8\",\"header\":{\"User-Agent\":\"Fixture\"},\"timeshift\":{\"url\":\"https://stream.example.test/resolve?time={time}\",\"start\":1700000000000,\"window\":60000}}");
        result.setAuth(Auth.Context.forPlayback(HttpUrl.get("https://stream.example.test/source.json"), "Basic dXNlcjpwYXNz", null));
        return result;
    }
}
