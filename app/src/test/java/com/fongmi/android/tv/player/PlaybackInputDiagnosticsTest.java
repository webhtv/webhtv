package com.fongmi.android.tv.player;

import android.app.Application;
import android.os.Parcel;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.player.engine.PlaySpec;
import com.github.catvod.crawler.diagnostics.DiagnosticEvent;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import java.util.*;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = Application.class)
public class PlaybackInputDiagnosticsTest {
    static class Sink implements PlaybackInputDiagnostics.Sink {
        boolean enabled = true;
        long generation = 1;
        final List<JsonObject> events = new ArrayList<>();
        public boolean enabled() { return enabled; }
        public long generation() { return generation; }
        public void emit(DiagnosticEvent event) { events.add(JsonParser.parseString(event.json()).getAsJsonObject()); }
    }
    private final Sink sink = new Sink();
    private final PlaybackInputDiagnostics diagnostics = new PlaybackInputDiagnostics(sink);
    private Result result(String url, Map<String, String> headers) {
        Result result = new Result(); result.setUrl(url); result.setHeader(headers); return result;
    }
    private String value(int index, String key) {
        return sink.events.get(index).getAsJsonObject("observed").getAsJsonObject(key).get("value").getAsString();
    }
    private String status(int index, String key) {
        return sink.events.get(index).getAsJsonObject("observed").getAsJsonObject(key).get("status").getAsString();
    }
    @Test public void exactValuesDifferButHeaderOrderDoesNot() {
        Map<String, String> headers = new LinkedHashMap<>(); headers.put("B", "secret-b"); headers.put("A", "secret-a");
        Result first = result("https://private/path?token=secret", headers);
        diagnostics.recordSource(first, PlaybackInputDiagnostics.Branch.SPIDER);
        Map<String, String> reversed = new LinkedHashMap<>(); reversed.put("A", "secret-a"); reversed.put("B", "secret-b");
        diagnostics.recordSource(result("https://private/path?token=secret", reversed), PlaybackInputDiagnostics.Branch.SPIDER);
        assertEquals(value(0, "fingerprintDigest"), value(2, "fingerprintDigest"));
        assertEquals(value(1, "fingerprintDigest"), value(3, "fingerprintDigest"));
        reversed.put("B", "different");
        diagnostics.recordSource(result("https://private/path?token=changed", reversed), PlaybackInputDiagnostics.Branch.SPIDER);
        assertNotEquals(value(0, "fingerprintDigest"), value(4, "fingerprintDigest"));
        assertNotEquals(value(1, "fingerprintDigest"), value(5, "fingerprintDigest"));
        assertSame(headers, first.getHeader()); assertEquals(List.of("B", "A"), new ArrayList<>(headers.keySet()));
        assertEquals("https://private/path?token=secret", first.getUrl().v());
        assertFalse(sink.events.toString().contains("secret")); assertFalse(sink.events.toString().contains("private"));
    }
    @Test public void stagesUseActualFinalSpecAndKeepOperationAndTrace() {
        Result result = result("https://a/one", Map.of("A", "one"));
        diagnostics.recordSource(result, PlaybackInputDiagnostics.Branch.PREPARED_SPIDER);
        result.setUrl("https://a/two"); diagnostics.recordProcessed(result);
        PlaySpec spec = PlaySpec.from(result, "sensitive-source", null);
        spec.setUrl("https://a/three"); spec.setHeaders(Map.of("A", "three")); spec.setPlaybackTraceId("p-abc-1");
        diagnostics.recordFinal(spec, 1234);
        assertEquals("source-result-prepared-spider", value(0, "sourceStage")); assertEquals("post-source-prepared-spider", value(2, "sourceStage"));
        assertEquals("mpv-input", value(4, "sourceStage")); assertEquals("1234", value(4, "positionMs"));
        assertEquals(value(0, "operationId"), value(4, "operationId"));
        assertEquals("p-abc-1", sink.events.get(4).get("trace").getAsString());
        assertNotEquals(value(0, "fingerprintDigest"), value(2, "fingerprintDigest"));
        assertNotEquals(value(2, "fingerprintDigest"), value(4, "fingerprintDigest"));
        diagnostics.recordSource(result("https://a/three", Map.of("A", "three")), PlaybackInputDiagnostics.Branch.DIRECT);
        assertEquals(value(4, "fingerprintDigest"), value(6, "fingerprintDigest"));
        assertEquals(value(5, "fingerprintDigest"), value(7, "fingerprintDigest"));
    }
    @Test public void rotationExpiresMetadataAndUsesFreshKey() {
        Result old = result("https://a", Map.of()); diagnostics.recordSource(old, PlaybackInputDiagnostics.Branch.DIRECT);
        sink.generation++; diagnostics.recordProcessed(old); diagnostics.recordFinal(PlaySpec.from(old, "", null), 0);
        assertEquals("stale", status(2, "fingerprintDigest")); assertEquals("stale", status(4, "operationId"));
        diagnostics.recordSource(result("https://a", Map.of()), PlaybackInputDiagnostics.Branch.DIRECT);
        assertNotEquals(value(0, "fingerprintDigest"), value(6, "fingerprintDigest"));
    }
    @Test public void disabledNeverTouchesInputAndReenableDoesNotRebind() {
        Result old = result("https://a", Map.of()); diagnostics.recordSource(old, PlaybackInputDiagnostics.Branch.DIRECT);
        sink.enabled = false; sink.generation++;
        diagnostics.recordSource(new Result() { @Override public com.fongmi.android.tv.bean.Url getUrl() { throw new AssertionError("input read while disabled"); } }, PlaybackInputDiagnostics.Branch.DIRECT);
        diagnostics.recordFinal(null, 0); assertEquals(2, sink.events.size());
        sink.enabled = true; sink.generation++; diagnostics.recordProcessed(old);
        assertEquals("stale", status(2, "operationId"));
    }
    @Test public void missingOversizedAndThrowingInputsAreSafe() {
        diagnostics.recordSource(result("", Map.of()), PlaybackInputDiagnostics.Branch.DIRECT);
        assertEquals("unknown", status(0, "fingerprintDigest"));
        diagnostics.recordSource(result("x".repeat(32769), Map.of("A", "x".repeat(32769))), PlaybackInputDiagnostics.Branch.DIRECT);
        assertEquals("unknown", status(2, "fingerprintDigest")); assertEquals("unknown", status(3, "fingerprintDigest"));
        Map<String, String> many = new HashMap<>(); for (int i = 0; i < 65; i++) many.put("h" + i, "v");
        diagnostics.recordSource(result("https://a", many), PlaybackInputDiagnostics.Branch.DIRECT);
        assertEquals("unknown", status(5, "fingerprintDigest"));
        diagnostics.recordSource(new Result() { @Override public com.fongmi.android.tv.bean.Url getUrl() { throw new IllegalStateException("secret"); } }, PlaybackInputDiagnostics.Branch.DIRECT);
        assertFalse(sink.events.toString().contains("secret"));
    }
    @Test public void malformedUnicodeIsUnknownRatherThanReplacementFingerprint() {
        String high = String.valueOf((char) 0xd800), low = String.valueOf((char) 0xdc00);
        diagnostics.recordSource(result("https://x/?", Map.of("A", "?")), PlaybackInputDiagnostics.Branch.DIRECT);
        assertEquals("known", status(0, "fingerprintDigest"));
        assertEquals("known", status(1, "fingerprintDigest"));
        diagnostics.recordSource(result("https://x/" + high, Map.of("A", high)), PlaybackInputDiagnostics.Branch.DIRECT);
        assertEquals("unknown", status(2, "fingerprintDigest"));
        assertEquals("unknown", status(3, "fingerprintDigest"));
        diagnostics.recordSource(result("https://x/" + low, Map.of(low, "value")), PlaybackInputDiagnostics.Branch.DIRECT);
        assertEquals("unknown", status(4, "fingerprintDigest"));
        assertEquals("unknown", status(5, "fingerprintDigest"));
        String unicode = new String(Character.toChars(0x1f600)) + "中文";
        diagnostics.recordSource(result("https://x/" + unicode, Map.of("A", unicode)), PlaybackInputDiagnostics.Branch.DIRECT);
        diagnostics.recordSource(result("https://x/" + unicode, Map.of("A", unicode)), PlaybackInputDiagnostics.Branch.DIRECT);
        assertEquals("known", status(6, "fingerprintDigest"));
        assertEquals("known", status(7, "fingerprintDigest"));
        assertEquals(value(6, "fingerprintDigest"), value(8, "fingerprintDigest"));
        assertEquals(value(7, "fingerprintDigest"), value(9, "fingerprintDigest"));
        assertNotEquals(value(0, "fingerprintDigest"), value(6, "fingerprintDigest"));
        assertNotEquals(value(1, "fingerprintDigest"), value(7, "fingerprintDigest"));
    }
    @Test public void metadataNeverSerializesOrParcels() {
        Result result = result("https://a", Map.of()); String before = new Gson().toJson(result);
        diagnostics.recordSource(result, PlaybackInputDiagnostics.Branch.DIRECT);
        assertNotNull(result.getInputDiagnostics()); assertEquals(before, new Gson().toJson(result));
        Parcel parcel = Parcel.obtain(); result.writeToParcel(parcel, 0); parcel.setDataPosition(0);
        Result copy = Result.CREATOR.createFromParcel(parcel); assertNull(copy.getInputDiagnostics()); parcel.recycle();
    }
}
