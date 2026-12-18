package com.fongmi.android.tv.api;

import static org.junit.Assert.*;

import android.os.Parcel;
import com.fongmi.android.tv.App;
import com.fongmi.android.tv.bean.Catchup;
import com.fongmi.android.tv.bean.Channel;
import com.fongmi.android.tv.bean.EpgData;
import com.fongmi.android.tv.bean.Group;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Timeshift;
import com.fongmi.android.tv.player.engine.PlaySpec;
import com.github.catvod.Init;
import com.github.catvod.utils.Auth;
import com.google.gson.JsonParser;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import okhttp3.HttpUrl;
import okhttp3.Request;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = LiveTimeshiftContractTest.TestApp.class)
public class LiveTimeshiftContractTest {
    public static class TestApp extends App {
        @Override public void onCreate() { Init.set(this); }
    }

    @Test
    public void jsonChannelFavoriteAndLiveApiCarryCapabilityAndSourceAuth() throws Exception {
        Channel source = provider();
        Channel favorite = Channel.create(source);
        assertSame(source.getTimeshift(), favorite.getTimeshift());
        assertSame(source.getAuth(), favorite.getAuth());
        Result result = LiveApi.getUrl(favorite);
        assertSame(source.getTimeshift(), result.getTimeshift());
        assertEquals("https://stream.example.test/live.m3u8", result.getRealUrl());
        assertEquals("Fixture", result.getHeader().get("User-Agent"));
        assertSame(source.getAuth(), result.getAuth());
        PlaySpec spec = PlaySpec.from(result, "channel", null);
        assertSame(source.getTimeshift(), spec.getTimeshift());
        assertEquals("https://stream.example.test/resolve?time=1700000012345", spec.getTimeshift().getUrl(1700000012345L));
        assertEquals("Basic dXNlcjpwYXNz", spec.getAuth().prepare(new Request.Builder().url("https://stream.example.test/segment.ts").build()).header("Authorization"));
    }

    @Test
    public void copyingNewSourceWithoutCapabilityClearsFavoriteCapabilityAndAuth() {
        Channel favorite = Channel.create(provider());
        favorite.copy(channel("{\"name\":\"No timeshift\",\"urls\":[\"https://other.example.test/live.m3u8\"]}"));
        assertNull(favorite.getTimeshift());
        assertNull(favorite.getAuth());
        assertNull(favorite.result().getTimeshift());
        assertEquals("https://other.example.test/live.m3u8", favorite.result().getRealUrl());
    }

    @Test
    public void liveJsonGroupConsumerCarriesCapabilityIntoPlayableResult() {
        Channel source = Group.arrayFrom("[{\"name\":\"Fixture\",\"channel\":[{\"name\":\"Timeshift\",\"urls\":[\"https://stream.example.test/live.m3u8\"],\"timeshift\":{\"url\":\"https://stream.example.test/resolve?time=%7Btime%7D\",\"start\":1700000000000,\"window\":60000}}]}]").get(0).getChannel().get(0);
        PlaySpec spec = PlaySpec.from(Channel.create(source).result(), "channel", null);
        assertEquals("https://stream.example.test/live.m3u8", spec.getUrl());
        assertEquals("https://stream.example.test/resolve?time=1700000012345", spec.getTimeshift().getUrl(1700000012345L));
    }

    @Test
    public void ordinaryAndMalformedJsonSourcesKeepTheirOriginalLiveMedia() throws Exception {
        Channel ordinary = channel("{\"name\":\"Ordinary\",\"urls\":[\"https://stream.example.test/live.m3u8\"]}");
        assertNull(ordinary.getTimeshift());
        assertNull(LiveApi.getUrl(ordinary).getTimeshift());
        Channel invalid = channel("{\"name\":\"Invalid\",\"urls\":[\"https://stream.example.test/live.m3u8\"],\"timeshift\":{\"url\":\"https://stream.example.test/resolve?time={time}\",\"start\":1700000000000,\"window\":\"bad\"}}");
        Result result = LiveApi.getUrl(invalid);
        assertEquals("https://stream.example.test/live.m3u8", result.getRealUrl());
        assertFalse(result.getTimeshift().isValid(1700000100000L));
    }

    @Test
    public void epgClearsCapabilityBeforeRealCatchupFormattingAndKeepsAuthorization() throws Exception {
        ObservedChannel source = new ObservedChannel();
        source.copy(provider());
        CheckingCatchup catchup = new CheckingCatchup(source);
        catchup.setType("append");
        catchup.setSource("?from={utc:}&to={utcend:}");
        source.setCatchup(catchup);
        Result result = LiveApi.getUrl(source, program());
        assertNull(result.getTimeshift());
        assertEquals("https://stream.example.test/live.m3u8?from=1700000000&to=1700000060", result.getRealUrl());
        assertSame(source.getAuth(), result.getAuth());
        assertNotNull(source.getTimeshift());
        assertSame(source.getTimeshift(), LiveApi.getUrl(source).getTimeshift());
    }

    @Test
    public void epgRtspRangeAndExplicitHeadersRemainUnchanged() throws Exception {
        Channel source = channel("{\"name\":\"RTSP\",\"urls\":[\"rtsp://stream.example.test/live\"],\"header\":{\"Authorization\":\"Basic fixture\"},\"timeshift\":{\"url\":\"https://stream.example.test/resolve?time={time}\",\"start\":1700000000000,\"window\":60000},\"catchup\":{\"type\":\"append\",\"source\":\"?playseek={utc:}-{utcend:}\"}}");
        source.setAuth(Auth.Context.forPlayback(HttpUrl.get("https://stream.example.test/source.json"), "Basic dXNlcjpwYXNz", null));
        Result result = LiveApi.getUrl(source, program());
        assertNull(result.getTimeshift());
        assertNull(result.getAuth());
        assertEquals("rtsp://stream.example.test/live?playseek=1700000000-1700000060", result.getRealUrl());
        assertEquals("clock=20231114T221320Z-20231114T221420Z", result.getHeader().get("rtsp_range"));
        assertEquals("Basic fixture", result.getHeader().get("Authorization"));
    }

    @Test
    public void epgDoesNotForwardSourceAuthenticationToAnotherOrigin() throws Exception {
        Channel source = provider();
        Catchup catchup = new Catchup();
        catchup.setType("default");
        catchup.setSource("https://replay.other.test/replay?from={utc:}");
        source.setCatchup(catchup);
        Result result = LiveApi.getUrl(source, program());
        assertNull(result.getTimeshift());
        assertEquals("https://replay.other.test/replay?from=1700000000", result.getRealUrl());
        assertNull(result.getAuth().prepare(new Request.Builder().url("https://replay.other.test/segment.ts").build()).header("Authorization"));
    }

    @Test
    public void jsonRoundTripKeepsCapabilityButDoesNotPersistAuthContext() {
        Channel source = provider();
        String serializedChannel = App.gson().toJson(source);
        assertFalse(JsonParser.parseString(serializedChannel).getAsJsonObject().has("auth"));
        Channel restored = channel(serializedChannel);
        assertEquals("https://stream.example.test/resolve?time=0", restored.getTimeshift().getUrl(0));
        assertNull(restored.getAuth());
        Result result = source.result();
        result.setAuth(source.getAuth());
        String serializedResult = result.toString();
        assertFalse(JsonParser.parseString(serializedResult).getAsJsonObject().has("auth"));
        Result restoredResult = Result.objectFrom(serializedResult);
        assertEquals("https://stream.example.test/resolve?time=0", restoredResult.getTimeshift().getUrl(0));
        assertNull(restoredResult.getAuth());
        Parcel parcel = Parcel.obtain();
        try {
            result.writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            Result parceled = Result.CREATOR.createFromParcel(parcel);
            assertNull(parceled.getAuth());
            assertNull(parceled.getTimeshift());
        } finally {
            parcel.recycle();
        }
    }

    private Channel provider() {
        Channel source = channel("{\"name\":\"Timeshift\",\"urls\":[\"https://stream.example.test/live.m3u8\"],\"header\":{\"User-Agent\":\"Fixture\"},\"timeshift\":{\"url\":\"https://stream.example.test/resolve?time={time}\",\"start\":1700000000000,\"window\":60000}}");
        source.setAuth(Auth.Context.forPlayback(HttpUrl.get("https://stream.example.test/source.json"), "Basic dXNlcjpwYXNz", null));
        return source;
    }

    private Channel channel(String input) {
        return Channel.objectFrom(JsonParser.parseString(input));
    }

    private EpgData program() {
        EpgData data = new EpgData();
        data.setStartTime(1700000000000L);
        data.setEndTime(1700000060000L);
        return data;
    }

    private static class ObservedChannel extends Channel {
        private Result resolved;
        @Override public Result result() { return resolved = super.result(); }
    }

    private static class CheckingCatchup extends Catchup {
        private final ObservedChannel source;
        private CheckingCatchup(ObservedChannel source) { this.source = source; }
        @Override public String format(String url, EpgData data) {
            assertNotNull(source.resolved);
            assertNull("EPG must clear capability before formatting", source.resolved.getTimeshift());
            return super.format(url, data);
        }
    }
}
