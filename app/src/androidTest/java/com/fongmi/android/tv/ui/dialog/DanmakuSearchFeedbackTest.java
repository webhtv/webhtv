package com.fongmi.android.tv.ui.dialog;

import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.DanmakuApi;
import com.fongmi.android.tv.bean.Danmaku;
import com.fongmi.android.tv.setting.DanmakuSetting;
import com.fongmi.android.tv.ui.activity.AppBrandingActivity;
import com.github.catvod.utils.Prefers;

import org.junit.Test;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.function.BooleanSupplier;

import okhttp3.Call;
import okhttp3.MediaType;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;
import okio.BufferedSource;

import static org.junit.Assert.*;

public class DanmakuSearchFeedbackTest {
    @Test public void loadingIsReadableAndDuplicateImeActionIsIgnored() throws Exception {
        try (Endpoint endpoint = new Endpoint(); ActivityScenario<AppBrandingActivity> scenario = launch()) {
            DanmakuSearchInputDialog dialog = open(scenario, false);
            tap(scenario, field(dialog, "search"));
            try (Socket request = endpoint.acceptSearch()) {
                drawn(scenario, dialog);
                capture("loading");
                scenario.onActivity(activity -> {
                    TextView button = field(dialog, "search");
                    TextView status = field(dialog, "statusText");
                    assertEquals(activity.getString(R.string.danmaku_search_waiting), status.getText().toString());
                    assertEquals(activity.getString(R.string.danmaku_search_busy), button.getText().toString());
                    assertEquals(View.ACCESSIBILITY_LIVE_REGION_POLITE, status.getAccessibilityLiveRegion());
                    assertFalse(button.isEnabled());
                    assertVisible(status);
                    Call active = field(dialog, "activeCall");
                    assertNotNull(active);
                    ((EditText) field(dialog, "input")).onEditorAction(EditorInfo.IME_ACTION_SEARCH);
                    assertSame(active, field(dialog, "activeCall"));
                });
                respond(request, 200, "[]");
            }
            awaitEnabled(scenario, dialog);
            drawn(scenario, dialog);
            capture("empty");
            scenario.onActivity(activity -> assertStatus(activity, dialog, R.string.danmaku_search_empty, R.string.play_search));
        }
    }

    @Test public void failedSearchOffersVisibleRetry() throws Exception {
        try (Endpoint endpoint = new Endpoint(); ActivityScenario<AppBrandingActivity> scenario = launch()) {
            DanmakuSearchInputDialog dialog = open(scenario, false);
            tap(scenario, field(dialog, "search"));
            try (Socket request = endpoint.acceptSearch()) {
                respond(request, 503, "[]");
            }
            awaitEnabled(scenario, dialog);
            drawn(scenario, dialog);
            capture("error");
            scenario.onActivity(activity -> assertStatus(activity, dialog, R.string.danmaku_search_failed, R.string.error_retry));
            tap(scenario, field(dialog, "search"));
            try (Socket request = endpoint.acceptSearch()) {
                respond(request, 200, "[]");
            }
            awaitEnabled(scenario, dialog);
            drawn(scenario, dialog);
            scenario.onActivity(activity -> assertStatus(activity, dialog, R.string.danmaku_search_empty, R.string.play_search));
        }
    }

    @Test public void unreadableResponseOffersRetry() throws Exception {
        try (Endpoint endpoint = new Endpoint(); ActivityScenario<AppBrandingActivity> scenario = launch()) {
            DanmakuSearchInputDialog dialog = open(scenario, false);
            tap(scenario, field(dialog, "search"));
            try (Socket request = endpoint.acceptSearch()) {
                write(request, "HTTP/1.1 200 OK\r\nContent-Length: 128\r\nConnection: close\r\n\r\n[]");
            }
            awaitEnabled(scenario, dialog);
            drawn(scenario, dialog);
            scenario.onActivity(activity -> assertStatus(activity, dialog, R.string.danmaku_search_failed, R.string.error_retry));
        }
    }

    @Test public void staleResponseClosesBodyWithoutUpdatingDismissedDialog() throws Exception {
        try (Endpoint endpoint = new Endpoint(); ActivityScenario<AppBrandingActivity> scenario = launch()) {
            DanmakuSearchInputDialog dialog = open(scenario, false);
            tap(scenario, field(dialog, "search"));
            try (Socket ignored = endpoint.acceptSearch()) {
                Call stale = field(dialog, "activeCall");
                scenario.onActivity(activity -> dialog.dismissNow());
                assertTrue(stale.isCanceled());
                ClosingBody body = new ClosingBody();
                dialog.onResponse(stale, new Response.Builder().request(stale.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(body).build());
                InstrumentationRegistry.getInstrumentation().waitForIdleSync();
                assertTrue("discarded responses still release their body", body.closed);
                assertNull(dialog.getDialog());
                assertNull(field(dialog, "activeCall"));
            }
        }
    }

    @Test public void dismissingDoesNotCancelAnIndependentAutoSearch() throws Exception {
        try (Endpoint endpoint = new Endpoint(); ActivityScenario<AppBrandingActivity> scenario = launch()) {
            Call automatic = DanmakuApi.searchOwned("Example", "", "feedback-independent", item -> {});
            assertNotNull(automatic);
            try (Socket request = endpoint.acceptSearch()) {
                DanmakuSearchInputDialog dialog = open(scenario, false);
                scenario.onActivity(activity -> dialog.dismissNow());
                assertFalse("dismiss only cancels the dialog's request", automatic.isCanceled());
                respond(request, 200, "[]");
            } finally { automatic.cancel(); }
        }
    }

    @Test public void submissionCancelsPendingKeyboardShow() throws Exception {
        try (Endpoint endpoint = new Endpoint(); ActivityScenario<AppBrandingActivity> scenario = launch()) {
            DanmakuSearchInputDialog dialog = open(scenario, false);
            CountDownLatch delayedFrame = new CountDownLatch(1);
            scenario.onActivity(activity -> {
                EditText input = field(dialog, "input");
                input.postDelayed(field(dialog, "showKeyboard"), 250);
                ((View) field(dialog, "search")).performClick();
                input.postDelayed(delayedFrame::countDown, 350);
            });
            try (Socket request = endpoint.acceptSearch()) {
                assertTrue("delayed IME callback deadline passed", delayedFrame.await(5, TimeUnit.SECONDS));
                assertFalse("pending show cannot reopen the keyboard", keyboardShown());
                respond(request, 200, "[]");
            }
            awaitEnabled(scenario, dialog);
        }
    }

    @Test public void successRestoresSearchAndShowsResults() throws Exception {
        try (Endpoint endpoint = new Endpoint(); ActivityScenario<AppBrandingActivity> scenario = launch()) {
            DanmakuSearchInputDialog dialog = open(scenario, false);
            tap(scenario, field(dialog, "search"));
            try (Socket request = endpoint.acceptSearch()) {
                respond(request, 200, "[{\"name\":\"Episode 1\",\"url\":\"/comment/1\"}]");
            }
            awaitEnabled(scenario, dialog);
            drawn(scenario, dialog);
            capture("results");
            scenario.onActivity(activity -> {
                assertEquals(activity.getString(R.string.play_search), ((TextView) field(dialog, "search")).getText().toString());
                assertEquals(View.GONE, ((View) field(dialog, "statusRow")).getVisibility());
                RecyclerView recycler = field(dialog, "recycler");
                assertEquals(View.VISIBLE, recycler.getVisibility());
                assertTrue(recycler.getAdapter().getItemCount() > 0);
            });
        }
    }

    @Test public void oneTouchSwitchesSourceAndUpdatesEpisodes() throws Exception {
        try (Endpoint endpoint = new Endpoint(); ActivityScenario<AppBrandingActivity> scenario = launch()) {
            DanmakuSearchInputDialog dialog = open(scenario, false);
            submitResults(scenario, endpoint, dialog, "[{\"name\":\"Alpha\",\"url\":\"/comment/1\",\"source\":\"first\"},"
                    + "{\"name\":\"Beta\",\"url\":\"/comment/2\",\"source\":\"second\"}]");
            LinearLayout tabs = field(dialog, "sourceTabs");
            View[] target = new View[1];
            scenario.onActivity(activity -> {
                assertEquals(2, tabs.getChildCount());
                target[0] = tabs.getChildAt(tabs.getChildAt(0).isSelected() ? 1 : 0);
                assertFalse(target[0].isSelected());
            });
            tap(scenario, target[0]);
            drawn(scenario, dialog);
            scenario.onActivity(activity -> {
                String label = ((TextView) target[0]).getText().toString();
                View selected = tabs.getChildAt(tabs.getChildAt(0).isSelected() ? 0 : 1);
                assertTrue(selected.isSelected());
                assertEquals("One touch must switch sources, not just move focus", label, ((TextView) selected).getText().toString());
                RecyclerView recycler = field(dialog, "recycler");
                assertEquals(label.startsWith("first") ? "Alpha" : "Beta", ((TextView) recycler.getChildAt(0)).getText().toString());
            });
        }
    }

    @Test public void oneTouchSelectsEpisode() throws Exception {
        try (Endpoint endpoint = new Endpoint(); ActivityScenario<AppBrandingActivity> scenario = launch()) {
            DanmakuSearchInputDialog dialog = open(scenario, false);
            Danmaku[] picked = new Danmaku[1];
            scenario.onActivity(activity -> recordEpisodeSelection(dialog, picked));
            submitResults(scenario, endpoint, dialog, "[{\"name\":\"Alpha\",\"url\":\"/comment/1\"},"
                    + "{\"name\":\"Beta\",\"url\":\"/comment/2\"}]");
            RecyclerView recycler = field(dialog, "recycler");
            View[] target = new View[1];
            scenario.onActivity(activity -> {
                assertEquals(2, recycler.getChildCount());
                target[0] = recycler.getChildAt(1);
                assertFalse(target[0].isFocused());
            });
            tap(scenario, target[0]);
            scenario.onActivity(activity -> {
                assertNotNull("One touch must select the episode, not just move focus", picked[0]);
                assertEquals(((TextView) target[0]).getText().toString(), picked[0].getName());
            });
        }
    }

    private static void recordEpisodeSelection(DanmakuSearchInputDialog dialog, Danmaku[] picked) {
        Object adapter = field(dialog, "adapter");
        try {
            Field listener = adapter.getClass().getDeclaredField("listener");
            listener.setAccessible(true);
            Class<?> type = listener.getType();
            listener.set(adapter, Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> {
                picked[0] = (Danmaku) args[0];
                return null;
            }));
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    private static void submitResults(ActivityScenario<AppBrandingActivity> scenario, Endpoint endpoint, DanmakuSearchInputDialog dialog, String body) throws Exception {
        tap(scenario, field(dialog, "search"));
        try (Socket request = endpoint.acceptSearch()) {
            respond(request, 200, body);
        }
        awaitEnabled(scenario, dialog);
        drawn(scenario, dialog);
    }

    @Test public void blankInputAndInvalidConfigurationDoNotEnqueue() throws Exception {
        try (Endpoint endpoint = new Endpoint(); ActivityScenario<AppBrandingActivity> scenario = launch()) {
            DanmakuSearchInputDialog dialog = open(scenario, false);
            EditText input = field(dialog, "input");
            scenario.onActivity(activity -> input.setText("   "));
            tap(scenario, field(dialog, "search"));
            scenario.onActivity(activity -> {
                assertNotNull("first tap validates the keyword", input.getError());
                assertEquals(activity.getString(R.string.danmaku_search_keyword_required), input.getError().toString());
                assertNull(field(dialog, "activeCall"));
                assertEquals(View.GONE, ((View) field(dialog, "resultFrame")).getVisibility());
                DanmakuSetting.putApiUrl("not-an-http-url");
                input.setText("Example");
            });
            tap(scenario, field(dialog, "search"));
            drawn(scenario, dialog);
            scenario.onActivity(activity -> {
                assertNull(field(dialog, "activeCall"));
                assertStatus(activity, dialog, R.string.danmaku_api_invalid, R.string.error_retry);
            });
        }
    }

    @Test public void touchSearchRemainsReachableWithRealKeyboard() throws Exception {
        try (Endpoint endpoint = new Endpoint(); ActivityScenario<AppBrandingActivity> scenario = launch()) {
            DanmakuSearchInputDialog dialog = open(scenario, true);
            await("software keyboard is visible", DanmakuSearchFeedbackTest::keyboardShown);

            drawn(scenario, dialog);
            capture("keyboard");
            scenario.onActivity(activity -> {
                assertVisible(field(dialog, "input"));
                assertVisible(field(dialog, "search"));
            });
            tap(scenario, field(dialog, "search"));
            try (Socket request = endpoint.acceptSearch()) {
                drawn(scenario, dialog);
                scenario.onActivity(activity -> assertVisible(field(dialog, "statusRow")));
                await("software keyboard is dismissed", () -> !keyboardShown());
                capture("keyboard-submitted");
                respond(request, 200, "[]");
            }
            awaitEnabled(scenario, dialog);
        }
    }

    private static boolean keyboardShown() {
        String state = shellOutput("dumpsys input_method");
        if (!state.contains("mInputShown=true") || !state.contains("mShowInputRequested=true")) return false;
        String windows = shellOutput("dumpsys window windows");
        int ime = windows.indexOf(" InputMethod}:\n");
        if (ime < 0) return false;
        int next = windows.indexOf("\n  Window #", ime);
        String window = windows.substring(ime, next < 0 ? windows.length() : next);
        if (!window.contains("Surface: shown=true")) return false;
        Matcher frame = Pattern.compile("mFrame=\\[(-?\\d+),(-?\\d+)\\]\\[(-?\\d+),(-?\\d+)\\]").matcher(window);
        return frame.find() && Integer.parseInt(frame.group(4)) > Integer.parseInt(frame.group(2));
    }

    private static String shellOutput(String command) {
        ParcelFileDescriptor result = InstrumentationRegistry.getInstrumentation().getUiAutomation().executeShellCommand(command);
        try (BufferedReader lines = new BufferedReader(new InputStreamReader(new ParcelFileDescriptor.AutoCloseInputStream(result), StandardCharsets.UTF_8))) {
            StringBuilder output = new StringBuilder();
            for (String line; (line = lines.readLine()) != null; ) output.append(line).append('\n');
            return output.toString();
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    private static ActivityScenario<AppBrandingActivity> launch() {
        return ActivityScenario.launch(AppBrandingActivity.class);
    }

    private static DanmakuSearchInputDialog open(ActivityScenario<AppBrandingActivity> scenario, boolean showIme) throws InterruptedException {
        DanmakuSearchInputDialog dialog = DanmakuSearchInputDialog.create();
        scenario.onActivity(activity -> {
            dialog.showNow(activity.getSupportFragmentManager(), "danmaku-feedback-test");
            ((TextView) field(dialog, "input")).setText("Example");
            if (!showIme) {
                View input = field(dialog, "input");
                input.removeCallbacks(field(dialog, "showKeyboard"));
                com.fongmi.android.tv.utils.Util.hideKeyboard(input);
                dialog.requireDialog().getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
            }
        });
        boolean[] ready = new boolean[1];
        await("dialog window has focus and Search is bound", () -> {
            scenario.onActivity(activity -> {
                View button = field(dialog, "search");
                ready[0] = button.hasWindowFocus() && button.hasOnClickListeners();
            });
            return ready[0];
        });
        drawn(scenario, dialog);
        return dialog;
    }

    private static void assertStatus(AppBrandingActivity activity, DanmakuSearchInputDialog dialog, int message, int action) {
        TextView status = field(dialog, "statusText");
        TextView button = field(dialog, "search");
        assertEquals(activity.getString(message), status.getText().toString());
        assertEquals(activity.getString(action), button.getText().toString());
        assertTrue(button.isEnabled());
        assertEquals(View.GONE, ((View) field(dialog, "progress")).getVisibility());
        assertVisible(status);
    }

    private static void assertVisible(View view) {
        Rect bounds = new Rect();
        assertTrue("view is globally visible", view.getGlobalVisibleRect(bounds));
        assertEquals(view.getHeight(), bounds.height());
        assertEquals(view.getWidth(), bounds.width());
    }

    private static void tap(ActivityScenario<AppBrandingActivity> scenario, View view) {
        int[] center = new int[2];
        scenario.onActivity(activity -> {
            assertVisible(view);
            view.getLocationOnScreen(center);
            center[0] += view.getWidth() / 2;
            center[1] += view.getHeight() / 2;
        });
        long now = SystemClock.uptimeMillis();
        for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
            MotionEvent motion = MotionEvent.obtain(now, SystemClock.uptimeMillis(), action, center[0], center[1], 0);
            motion.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            try { InstrumentationRegistry.getInstrumentation().sendPointerSync(motion); }
            finally { motion.recycle(); }
        }
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
    }

    private static void awaitEnabled(ActivityScenario<AppBrandingActivity> scenario, DanmakuSearchInputDialog dialog) {
        boolean[] enabled = new boolean[1];
        await("search button is re-enabled", () -> {
            scenario.onActivity(activity -> enabled[0] = ((View) field(dialog, "search")).isEnabled());
            return enabled[0];
        });
    }

    private static void await(String message, BooleanSupplier condition) {
        long deadline = SystemClock.uptimeMillis() + TimeUnit.SECONDS.toMillis(5);
        while (!condition.getAsBoolean()) {
            assertTrue(message, SystemClock.uptimeMillis() < deadline);
            SystemClock.sleep(25);
        }
    }

    private static void drawn(ActivityScenario<AppBrandingActivity> scenario, DanmakuSearchInputDialog dialog) throws InterruptedException {
        CountDownLatch latch = new CountDownLatch(1);
        scenario.onActivity(activity -> {
            View decor = dialog.requireDialog().getWindow().getDecorView();
            decor.getViewTreeObserver().addOnDrawListener(new ViewTreeObserver.OnDrawListener() {
                @Override public void onDraw() {
                    decor.post(() -> decor.getViewTreeObserver().removeOnDrawListener(this));
                    decor.postOnAnimation(() -> decor.postOnAnimation(latch::countDown));
                }
            });
            decor.invalidate();
        });
        assertTrue("draw completed", latch.await(5, TimeUnit.SECONDS));
    }

    private static void capture(String name) throws IOException {
        String phase = InstrumentationRegistry.getArguments().getString("phase", "after");
        File dir = new File(InstrumentationRegistry.getInstrumentation().getTargetContext().getExternalFilesDir(null), "danmaku-feedback");
        assertTrue(dir.isDirectory() || dir.mkdirs());
        Bitmap bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull(bitmap);
        try (FileOutputStream stream = new FileOutputStream(new File(dir, phase + "-" + name + ".png"))) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream));
        } finally { bitmap.recycle(); }
    }

    @SuppressWarnings("unchecked") private static <T> T field(Object target, String name) {
        try { Field f = target.getClass().getDeclaredField(name); f.setAccessible(true); return (T) f.get(target); }
        catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    private static void respond(Socket socket, int status, String body) throws IOException {
        write(socket, "HTTP/1.1 " + status + (status == 200 ? " OK" : " Unavailable") + "\r\nContent-Type: application/json\r\nContent-Length: " + body.length() + "\r\nConnection: close\r\n\r\n" + body);
    }

    private static void write(Socket socket, String result) throws IOException {
        socket.getOutputStream().write(result.getBytes(StandardCharsets.UTF_8));
        socket.getOutputStream().flush();
    }

    private static final class Endpoint implements AutoCloseable {
        private static final String API_KEY = "danmaku_api_url";
        private final boolean configured = Prefers.contains(API_KEY);
        private final String original = DanmakuSetting.getApiUrl();
        private final ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));

        Endpoint() throws IOException {
            server.setSoTimeout(5000);
            DanmakuSetting.putApiUrl("http://127.0.0.1:" + server.getLocalPort() + "/search?name={name}");
        }

        Socket acceptSearch() throws IOException {
            Socket socket = server.accept();
            try {
                socket.setSoTimeout(5000);
                BufferedReader request = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
                assertEquals("GET /search?name=Example HTTP/1.1", request.readLine());
                for (String line; (line = request.readLine()) != null && !line.isEmpty(); ) { }
                return socket;
            } catch (IOException | AssertionError error) {
                socket.close();
                throw error;
            }
        }

        @Override public void close() throws IOException {
            if (configured) DanmakuSetting.putApiUrl(original);
            else Prefers.remove(API_KEY);
            server.close();
        }
    }

    private static final class ClosingBody extends ResponseBody {
        boolean closed;
        private final Buffer buffer = new Buffer().writeUtf8("[]");
        @Override public MediaType contentType() { return MediaType.parse("application/json"); }
        @Override public long contentLength() { return 2; }
        @Override public BufferedSource source() { return buffer; }
        @Override public void close() { closed = true; super.close(); }
    }
}
