package androidx.media3.mpvplayer;

import android.app.Application;
import com.fongmi.android.tv.player.NativeLibraryDiagnostics;
import com.fongmi.android.tv.player.PlaybackDiagnosticCollector;
import com.github.catvod.crawler.DebugLogStore;
import com.github.catvod.crawler.diagnostics.DiagnosticCategories;
import com.github.catvod.crawler.diagnostics.DiagnosticEvent;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import is.xyz.mpv.MPVLib;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.List;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE, application = Application.class,
        shadows = {MpvDiagnosticCollectorTest.Store.class, MpvDiagnosticCollectorTest.Inventory.class,
                MpvDiagnosticCollectorTest.NativeCommand.class})
public class MpvDiagnosticCollectorTest {
    private MpvDiagnosticCollector collector;
    @Before public void setUp() {
        Store.events.clear(); Store.enabled = true; Store.failures = 0; Store.failEmission = false;
        NativeCommand.failure = null;
        collector = new MpvDiagnosticCollector(new MpvPropertySnapshot());
        collector.begin("p-a-1");
    }

    @Test public void submissionAndReturnKeepContextWhenStartPrecedesReturn() {
        var request = collector.loadRequested(-1);
        JsonObject submitted = last("mpv.command.result");
        collector.event(MPVLib.MpvEvent.MPV_EVENT_START_FILE, 1);
        assertEquals(fact(submitted, "operationId"), fact(last("mpv.event"), "operationId"));
        assertTrue(last("mpv.event").get("association").getAsString().contains("candidate"));
        collector.begin("p-a-2");
        collector.loadReturned(request, 0);
        JsonObject returned = last("mpv.command.result");
        assertEquals(submitted.get("eventMediaId"), returned.get("eventMediaId"));
        assertEquals(submitted.get("attemptId"), returned.get("attemptId"));
        assertEquals(fact(submitted, "operationId"), fact(returned, "operationId"));
        assertEquals("submitted", fact(submitted, "phase"));
        assertEquals("returned", fact(returned, "phase"));
        assertTrue(returned.get("association").getAsString().contains("java-load"));
        assertEquals("0", fact(returned, "errorCode"));
        assertEquals("-1", fact(returned, "durationMs"));
    }

    @Test public void nativeAsyncReplyUsesDistinctUnconfirmedDomain() {
        var request = collector.loadRequested(-1);
        String loadDomain = last("mpv.command.result").get("association").getAsString();
        collector.command("async-reply", request.id(), 0, "completed", -1);
        JsonObject reply = last("mpv.command.result");
        assertNotEquals(loadDomain, reply.get("association").getAsString());
        assertEquals("unresolved", reply.get("role").getAsString());
        assertFalse(reply.has("eventMediaId"));
    }

    @Test public void sameAttemptOverlapDoesNotPickLatest() {
        var a = collector.loadRequested(-1); var b = collector.loadRequested(-1);
        collector.loadReturned(a, 0); collector.loadReturned(b, 0);
        startUnresolved(1);
    }

    @Test public void differentAttemptOverlapRemainsUnknownAfterFailure() {
        var a = collector.loadRequested(-1); collector.begin("p-a-2");
        var b = collector.loadRequested(-1);
        collector.loadReturned(a, 0); collector.loadReturned(b, -1);
        startUnresolved(1);
    }

    @Test public void lateOldEndAndLogsCannotCloseNewController() throws Exception {
        var a = collector.loadRequested(-1); collector.loadReturned(a, 0);
        collector.event(MPVLib.MpvEvent.MPV_EVENT_START_FILE, 1);
        String oldMedia = last("mpv.event").get("eventMediaId").getAsString();
        collector.begin("p-a-2");
        collector.nativeLog("ffmpeg/video", 20, "fixture decoder error");
        JsonObject output = last("mpv.native.output");
        assertEquals(oldMedia, output.get("eventMediaId").getAsString());
        assertEquals("1", fact(output, "propertyGeneration"));
        assertTrue(output.get("association").getAsString().contains("log-media-unconfirmed"));
        collector.endFile(0, 0);
        Field log = MpvDiagnosticCollector.class.getDeclaredField("log"); log.setAccessible(true);
        assertFalse(((PlaybackDiagnosticCollector) log.get(collector)).ended());
    }

    @Test public void uncommandedSuccessorAndHooksKeepUnresolvedGeneration() {
        var a = collector.loadRequested(-1); collector.loadReturned(a, 0);
        collector.event(MPVLib.MpvEvent.MPV_EVENT_START_FILE, 1); collector.endFile(0, 0);
        startUnresolved(2); collector.begin("p-a-2");
        collector.nativeLog("ffmpeg/video", 20, "fixture NAL error");
        assertEquals("2", fact(last("mpv.native.output"), "propertyGeneration"));
        assertEquals("unresolved", last("mpv.native.output").get("role").getAsString());
        collector.nativeLog("vd", 40, "WebHTV AV-DIAG codec-candidate operation=fixture phase=begin");
        assertEquals("2", fact(last("video.candidates"), "propertyGeneration"));
        assertTrue(last("video.candidates").get("association").getAsString().contains("log-media-unconfirmed"));
    }

    @Test public void failedAndOverflowedRequestsNeverResurrect() {
        var failed = collector.loadRequested(-1); collector.loadReturned(failed, -2); startUnresolved(1);
        var overflowed = collector.loadRequested(-1);
        collector.event(MPVLib.MpvEvent.MPV_EVENT_QUEUE_OVERFLOW, 1);
        collector.loadReturned(overflowed, 0); startUnresolved(2);
    }

    @Test public void throwingNativeCommandKeepsOriginalExceptionAndInvalidatesCandidate() throws Exception {
        Class<?> unsafeClass = Class.forName("sun.misc.Unsafe");
        Field singleton = unsafeClass.getDeclaredField("theUnsafe"); singleton.setAccessible(true);
        MpvPlayer player = (MpvPlayer) unsafeClass.getMethod("allocateInstance", Class.class)
                .invoke(singleton.get(null), MpvPlayer.class);
        Field diagnostics = MpvPlayer.class.getDeclaredField("diagnostics"); diagnostics.setAccessible(true);
        diagnostics.set(player, collector);
        var command = MpvPlayer.class.getDeclaredMethod("mpvCommand", String[].class); command.setAccessible(true);
        RuntimeException failure = new IllegalStateException("fixture native failure");
        NativeCommand.failure = failure;
        InvocationTargetException thrown = assertThrows(InvocationTargetException.class,
                () -> command.invoke(player, (Object) new String[]{"loadfile", "fixture"}));
        assertSame(failure, thrown.getCause());
        assertEquals("threw", fact(last("mpv.command.result"), "phase"));
        assertEquals("unknown", last("mpv.command.result").getAsJsonObject("observed")
                .getAsJsonObject("errorCode").get("status").getAsString());
        startUnresolved(1);
    }

    @Test public void loggingFailureDoesNotBreakRequestLifecycle() {
        Store.failEmission = true;
        var request = collector.loadRequested(-1);
        collector.loadReturned(request, 0);
        collector.loadThrew(request);
        assertTrue(Store.failures > 0);
        Store.failEmission = false;
        startUnresolved(1);
    }

    @Test public void lateFailureAfterStartInvalidatesOnlyItsOwnGeneration() {
        var a = collector.loadRequested(-1); collector.event(MPVLib.MpvEvent.MPV_EVENT_START_FILE, 1);
        collector.loadReturned(a, -1);
        collector.nativeLog("ffmpeg/video", 20, "fixture NAL error");
        assertEquals("unresolved", last("mpv.native.output").get("role").getAsString());
        var b = collector.loadRequested(-1); collector.event(MPVLib.MpvEvent.MPV_EVENT_START_FILE, 2);
        collector.loadReturned(a, -1);
        collector.loadReturned(b, 0);
        collector.nativeLog("ffmpeg/video", 20, "fixture NAL error");
        assertEquals("foreground", last("mpv.native.output").get("role").getAsString());
    }

    @Test public void disabledReplacementCannotLeaveAnOlderPendingCandidate() {
        collector.loadRequested(-1); Store.enabled = false;
        var disabled = collector.loadRequested(-1); collector.loadReturned(disabled, 0);
        Store.enabled = true; startUnresolved(1);
    }

    @Test public void disabledDoesNotEmitLoadEvents() {
        Store.enabled = false; int count = Store.events.size();
        var request = collector.loadRequested(-1); collector.loadReturned(request, 0);
        collector.event(MPVLib.MpvEvent.MPV_EVENT_START_FILE, 1);
        collector.nativeLog("vd", 40, "fixture");
        assertEquals(count, Store.events.size());
    }

    private void startUnresolved(long generation) {
        collector.event(MPVLib.MpvEvent.MPV_EVENT_START_FILE, generation);
        JsonObject event = last("mpv.event");
        assertEquals("unresolved", event.get("role").getAsString());
        assertFalse(event.has("eventMediaId"));
        assertEquals("unknown", event.getAsJsonObject("observed").getAsJsonObject("operationId").get("status").getAsString());
    }
    private static JsonObject last(String name) {
        for (int i = Store.events.size() - 1; i >= 0; i--) {
            JsonObject event = Store.events.get(i);
            if (event.get("event").getAsString().equals(name)) return event;
        }
        throw new AssertionError("Missing event " + name);
    }
    private static String fact(JsonObject event, String field) {
        return event.getAsJsonObject("observed").getAsJsonObject(field).get("value").getAsString();
    }
    @Implements(DebugLogStore.class) public static class Store {
        static final List<JsonObject> events = new ArrayList<>(); static boolean enabled, failEmission; static int failures;
        @Implementation protected static boolean isEnabled() { return enabled; }
        @Implementation protected static int categories() { return DiagnosticCategories.ALL; }
        @Implementation protected static boolean categoryEnabled(DiagnosticCategories.Category category) { return enabled; }
        @Implementation protected static boolean acceptsEvent(String name) { return enabled; }
        @Implementation protected static long captureGeneration() { return 1; }
        @Implementation protected static void event(DiagnosticEvent event) {
            if (failEmission) throw new IllegalStateException("fixture log failure");
            events.add(JsonParser.parseString(event.json()).getAsJsonObject());
        }
        @Implementation protected static void collectorFailure() { failures++; }
        @Implementation protected static void collectorHealth(String id, DiagnosticEvent event, boolean partial, long generation) {}
    }
    @Implements(NativeLibraryDiagnostics.class) public static class Inventory {
        @Implementation protected static void request() {}
    }
    @Implements(MPVLib.class) public static class NativeCommand {
        static RuntimeException failure;
        @Implementation protected static int command(String[] command) { if (failure != null) throw failure; return 0; }
    }
}
