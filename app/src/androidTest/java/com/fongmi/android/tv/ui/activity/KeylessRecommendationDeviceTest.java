package com.fongmi.android.tv.ui.activity;

import static org.junit.Assert.*;

import android.app.Instrumentation;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.fragment.app.DialogFragment;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.bean.TmdbConfig;
import com.fongmi.android.tv.bean.TmdbItem;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.metadata.MetadataAccess;
import com.fongmi.android.tv.metadata.MetadataPreferences;
import com.fongmi.android.tv.service.AiRecommendationService;
import com.fongmi.android.tv.service.PersonalRecommendationService;
import com.fongmi.android.tv.service.TmdbService;
import com.fongmi.android.tv.setting.DetailRuntimeModePolicy;
import com.fongmi.android.tv.setting.Setting;
import com.github.catvod.utils.Prefers;
import com.google.gson.JsonObject;

import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

/** Opt-in cache-backed fixture for the isolated META-3 TV package only. */
@RunWith(AndroidJUnit4.class)
public class KeylessRecommendationDeviceTest {
    private static final String SITE = "keyless-recommendation-fixture";
    private static final String VOD = "keyless-source-movie";
    private static final String TITLE = "META3G source fixture";
    private static final String AI_TITLE = "META3G cached AI suggestion";
    private static final String DOUBAN_TITLE = "META3G cached Douban suggestion";
    private final Instrumentation ins = InstrumentationRegistry.getInstrumentation();
    private final AtomicInteger aiRequests = new AtomicInteger();
    private final AtomicInteger sourceRequests = new AtomicInteger();
    private final AtomicInteger unexpectedRequests = new AtomicInteger();
    private int expectedAiRequests;
    private final StringBuilder evidence = new StringBuilder();
    private Map<String, ?> oldPreferences;
    private boolean oldMetadataEnabled;
    private TmdbDetailActivity activity;
    private ServerSocket server;
    private Thread serverThread;
    private String base;

    @Before public void setUp() throws Exception {
        Assume.assumeTrue("inlineFixture opt-in required", "true".equals(
                InstrumentationRegistry.getArguments().getString("inlineFixture")));
        assertEquals("never run this fixture in a production package",
                "com.silent.android.webhtv.meta3etv", ins.getTargetContext().getPackageName());
        oldPreferences = new HashMap<>(Prefers.getPrefers().getAll());
        oldMetadataEnabled = MetadataPreferences.isEnabled();
        startServer();
        Setting.putIncognito(true);
        Setting.putKeyword("[]");
        MetadataPreferences.setEnabled(false);
        Setting.putTmdbConfig("{}");
        Setting.putTmdbEnabled(true);
        Setting.putPersonalRecommendation(true);
        Setting.putDetailOpenMode(Setting.DETAIL_OPEN_ENHANCED);
        Setting.putDetailThemeMode(Setting.DETAIL_STYLE_NATIVE);
        configureAi(true);
        CountDownLatch loaded = new CountDownLatch(1);
        String[] error = {null};
        ins.runOnMainSync(() -> VodConfig.load(
                Config.find(base + "/config", 0).url(base + "/config").name("META3G local fixture"),
                new Callback() {
                    @Override public void success() { loaded.countDown(); }
                    @Override public void error(String message) { error[0] = message; loaded.countDown(); }
                }));
        assertTrue("local config callback", loaded.await(15, TimeUnit.SECONDS));
        assertNull("local config load failed", error[0]);
        assertFalse("fixture site missing", VodConfig.get().getSite(SITE).isEmpty());
        assertFalse("unexpected effective TMDB credential", TmdbConfig.effectiveCurrent().isReady());
        assertFalse("unexpected subscription credential", TmdbConfig.effectiveCurrent().isTransientSubscriptionCredential());
        assertNull("fixture must not have a metadata pin",
                new MetadataPreferences().get(MetadataAccess.currentResource(SITE, VOD)));
        seedCaches();
    }

    @After public void tearDown() throws Exception {
        if (oldPreferences == null) return;
        try {
            if (activity != null) ins.runOnMainSync(activity::finish);
            ins.waitForIdleSync();
            assertEquals("unexpected AI request count", expectedAiRequests, aiRequests.get());
            assertEquals("unexpected local non-source request", 0, unexpectedRequests.get());
        } finally {
            if (server != null) server.close();
            if (serverThread != null) serverThread.join(2000);
            restorePreferences();
            File directory = evidenceDirectory();
            try (FileOutputStream out = new FileOutputStream(new File(directory, "evidence.txt"), true)) {
                out.write(evidence.toString().getBytes(StandardCharsets.UTF_8));
            }
        }
    }

    @Test public void cachedRowsWithoutKeyOrBundleAndLinksRemainNavigable() throws Exception {
        launch();
        awaitRows(true, true);
        assertKeylessDetail();
        onUi(() -> {
            assertEquals(List.of(DOUBAN_TITLE), titles("personalDoubanList"));
            assertEquals(List.of(AI_TITLE), titles("personalAiList"));
            for (String row : List.of("personalDoubanList", "personalAiList"))
                for (TmdbItem item : items(row)) assertEquals("fixture must not invent direct IDs", 0, item.getTmdbId());
            assertGenerationGuards();
        });
        focusRow("personalDoubanList");
        capture("after-douban-row");
        focusRow("personalAiList");
        capture("after-ai-row");
        verifyExternalLinks();
        evidence.append("PASS keyless exact AI + Douban, no bundle/pin, stale guards, three link rows and chooser/Back\n");
    }

    @Test public void disabledAiLeavesDoubanVisible() {
        configureAi(false);
        launch();
        awaitRows(true, false);
        assertKeylessDetail();
        evidence.append("PASS AI disabled; Douban visible\n");
    }

    @Test public void failedAiRefreshKeepsSameTitleCachedAiAndDouban() {
        expectedAiRequests = 1;
        Setting.putKeyword("[\"META3G changed search context\"]");
        Vod vod = Vod.objectFrom(vodObject().toString());
        PersonalRecommendationService service = new PersonalRecommendationService(new TmdbService(), new TmdbConfig());
        AiRecommendationService.CachedPage cached = service.loadCachedAiPage(vod, null, 20);
        assertFalse("changed keyword must invalidate exact AI fingerprint", cached.isExact());
        assertTrue("same-title fallback must retain cached items", cached.hasItems());
        assertTrue("same-title fallback must already be resolved", cached.isResolved());
        assertEquals(AI_TITLE, cached.getPage().getItems().get(0).getTitle());
        launch();
        await(() -> aiRequests.get() > 0 && detailTasksIdle(), "local AI failure and detail tasks completed");
        ins.waitForIdleSync();
        assertEquals("nonretryable fixture response", 1, aiRequests.get());
        awaitRows(true, true);
        assertKeylessDetail();
        evidence.append("PASS local AI HTTP 400 refresh leaves same-title cached AI and Douban visible\n");
    }

    private boolean detailTasksIdle() {
        Object scope = field(activity, "detailTasks");
        synchronized (field(scope, "lock")) {
            return ((Set<?>) field(scope, "futures")).isEmpty();
        }
    }

    @Test public void aggregateSwitchHidesBothSources() {
        Setting.putPersonalRecommendation(false);
        launch();
        awaitRows(false, false);
        assertKeylessDetail();
        evidence.append("PASS aggregate recommendation switch hides both sources\n");
    }

    @Test public void deniedSiteUsesCredentialFreeServiceWithBothRows() {
        JsonObject config = new JsonObject();
        config.addProperty("apiKey", "meta3g-local-dummy-key");
        config.addProperty("apiBase", base + "/tmdb");
        com.google.gson.JsonArray denied = new com.google.gson.JsonArray();
        denied.add(SITE);
        config.add("disabledSites", denied);
        Setting.putTmdbConfig(config.toString());
        assertTrue("dummy effective credential should be ready", TmdbConfig.effectiveCurrent().isReady());
        assertFalse("fixture site should be denied", TmdbConfig.effectiveCurrent().isSiteEnabled(SITE, "META3G fixture"));
        launch();
        awaitRows(true, true);
        onUi(() -> {
            assertFalse((Boolean) invoke(activity, "canMatchTmdb", new Class<?>[0]));
            Object service = invoke(activity, "personalRecommendationService", new Class<?>[0]);
            assertFalse("denied site must not leak credential into recommendation service",
                    ((TmdbConfig) field(service, "tmdbConfig")).isReady());
            assertNull(field(activity, "activeTmdbBundle"));
            assertNull(field(activity, "matchedTmdbItem"));
        });
        evidence.append("PASS site denied with ready dummy key; service credential blank; both rows visible\n");
    }

    private void configureAi(boolean enabled) {
        JsonObject config = new JsonObject();
        config.addProperty("enabled", enabled);
        config.addProperty("endpoint", base + "/ai");
        config.addProperty("protocol", "openai_responses");
        config.addProperty("apiKey", "meta3g-local-dummy-ai-key");
        config.addProperty("model", "meta3g-cache-only");
        Setting.putAiConfig(config.toString());
        assertEquals(enabled, Setting.isAiConfigReady());
    }

    private void seedCaches() {
        Vod vod = Vod.objectFrom(vodObject().toString());
        TmdbConfig config = new TmdbConfig();
        PersonalRecommendationService service = new PersonalRecommendationService(new TmdbService(), config);
        service.writeCachedDoubanPage(vod, PersonalRecommendationService.RecommendationPage.empty(
                service.doubanFingerprint(vod)).withItems(List.of(item(DOUBAN_TITLE))));
        assertEquals(DOUBAN_TITLE, service.loadDoubanPage(vod, 0, 20).getItems().get(0).getTitle());
        AiRecommendationService ai = new AiRecommendationService(new TmdbService(), config);
        invoke(ai, "writeResolvedCache", new Class<?>[]{String.class, String.class, List.class},
                service.aiFingerprint(vod, null), TITLE, List.of(item(AI_TITLE)));
        AiRecommendationService.CachedPage cached = service.loadCachedAiPage(vod, null, 20);
        assertTrue("AI seed must be exact", cached.isExact());
        assertTrue("AI seed must already be resolved", cached.isResolved());
        assertEquals(AI_TITLE, cached.getPage().getItems().get(0).getTitle());
        evidence.append("SEED exact resolved AI + Douban standard caches; no remote generation\n");
    }

    private TmdbItem item(String title) {
        return new TmdbItem(0, "movie", title, "2026", "Local cached fixture", "", "");
    }

    private void launch() {
        Intent intent = new Intent(ins.getTargetContext(), TmdbDetailActivity.class)
                .putExtra("key", SITE).putExtra("id", VOD).putExtra("name", TITLE)
                .putExtra("detail_mode", Setting.DETAIL_OPEN_ENHANCED).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        activity = (TmdbDetailActivity) ins.startActivitySync(intent);
        await(() -> field(activity, "vod") != null && !activity.isFinishing()
                && view("externalLinksContainer").isShown(), "normal local source detail rendered");
        assertTrue("fixture must load ordinary source detail", sourceRequests.get() > 0);
    }

    private void assertKeylessDetail() {
        onUi(() -> {
            assertFalse(TmdbConfig.effectiveCurrent().isReady());
            assertFalse(((TmdbConfig) field(activity, "tmdbConfig")).isReady());
            assertNull(field(activity, "activeTmdbBundle"));
            assertNull(field(activity, "matchedTmdbItem"));
            DetailRuntimeModePolicy.Decision decision = (DetailRuntimeModePolicy.Decision) field(activity, "activeRuntimeDecision");
            assertNotNull(decision);
            assertFalse("keyless detail cannot allow TMDB network", decision.networkAllowed());
            assertNull(new MetadataPreferences().get(MetadataAccess.currentResource(SITE, VOD)));
        });
    }

    private void awaitRows(boolean douban, boolean ai) {
        await(() -> rowShown("personalDoubanList", DOUBAN_TITLE) == douban
                && rowShown("personalAiList", AI_TITLE) == ai, "expected independent recommendation rows");
        onUi(() -> {
            if (!douban) assertFalse(view("personalDoubanList").isShown());
            if (!ai) assertFalse(view("personalAiList").isShown());
        });
    }

    private boolean rowShown(String id, String title) {
        return view(id).isShown() && titles(id).equals(List.of(title));
    }

    @SuppressWarnings("unchecked")
    private List<TmdbItem> items(String id) {
        RecyclerView list = (RecyclerView) view(id);
        return new ArrayList<>((List<TmdbItem>) field(list.getAdapter(), "items"));
    }

    private List<String> titles(String id) {
        List<String> result = new ArrayList<>();
        for (TmdbItem item : items(id)) result.add(item.getTitle());
        return result;
    }

    private void assertGenerationGuards() {
        Vod current = (Vod) field(activity, "vod");
        int generation = (Integer) field(activity, "loadGeneration");
        int request = (Integer) field(activity, "personalRecommendationGeneration");
        Class<?>[] signature = {Vod.class, int.class, int.class};
        assertEquals(true, invoke(activity, "isCurrentPersonalRecommendation", signature, current, generation, request));
        assertEquals(false, invoke(activity, "isCurrentPersonalRecommendation", signature, current, generation - 1, request));
        assertEquals(false, invoke(activity, "isCurrentPersonalRecommendation", signature, current, generation, request - 1));
        assertEquals(false, invoke(activity, "isCurrentPersonalRecommendation", signature,
                Vod.objectFrom(vodObject().toString()), generation, request));
        List<TmdbItem> target = new ArrayList<>(items("personalAiList"));
        invoke(activity, "applyPersonalRecommendations", new Class<?>[]{Vod.class, int.class, int.class, List.class, List.class},
                current, generation, request - 1, target, List.of(item("STALE RESULT MUST NOT RENDER")));
        assertEquals(AI_TITLE, target.get(0).getTitle());
        Setting.putPersonalRecommendation(false);
        try {
            assertEquals(false, invoke(activity, "isCurrentPersonalRecommendation", signature, current, generation, request));
        } finally {
            Setting.putPersonalRecommendation(true);
        }
    }

    private void focusRow(String id) {
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        await(() -> !view(id).isInTouchMode(), "remote input exits touch mode");
        onUi(() -> assertEquals(true, invoke(activity, "focusTmdbRecycler",
                new Class<?>[]{RecyclerView.class}, view(id))));
        try {
            await(() -> view(id).hasFocus(), "focus " + id);
        } catch (AssertionError error) {
            onUi(() -> {
                RecyclerView row = (RecyclerView) view(id);
                View card = row.getChildAt(0);
                throw new AssertionError("focus " + id + ": window=" + row.hasWindowFocus()
                        + ", touch=" + row.isInTouchMode() + ", row size=" + row.getWidth() + "x" + row.getHeight()
                        + ", card=" + (card == null ? "not laid out" : "focusable=" + card.isFocusable())
                        + ", current=" + activity.getCurrentFocus(), error);
            });
        }
    }

    private void verifyExternalLinks() throws Exception {
        onUi(() -> {
            ViewGroup links = (ViewGroup) view("externalLinksContainer");
            assertEquals(3, links.getChildCount());
            List<String> labels = new ArrayList<>();
            collectText(links, labels);
            assertEquals(List.of("豆瓣", "烂番茄", "Metacritic"), labels);
            assertTrue(links.getChildAt(0).requestFocus());
        });
        capture("after-external-links");
        key(KeyEvent.KEYCODE_DPAD_UP);
        await(() -> view("personalAiList").hasFocus(), "link Up reaches AI row");
        onUi(() -> assertTrue(((ViewGroup) view("externalLinksContainer")).getChildAt(0).requestFocus()));
        for (int i = 0; i < 3; i++) {
            final int index = i;
            await(() -> ((ViewGroup) view("externalLinksContainer")).getChildAt(index).hasFocus(), "external link focus");
            key(KeyEvent.KEYCODE_DPAD_CENTER);
            await(() -> chooser() != null && chooser().getDialog() != null
                    && chooser().getDialog().isShowing(), "TV link chooser");
            key(KeyEvent.KEYCODE_BACK);
            await(() -> chooser() == null && ((ViewGroup) view("externalLinksContainer")).getChildAt(index).hasFocus(),
                    "Back restores original external link focus");
            if (i < 2) key(KeyEvent.KEYCODE_DPAD_DOWN);
        }
    }

    private DialogFragment chooser() {
        return (DialogFragment) activity.getSupportFragmentManager().findFragmentByTag("ChoiceDialog");
    }

    private void key(int code) {
        ins.sendKeyDownUpSync(code);
        ins.waitForIdleSync();
    }

    private View view(String name) {
        int id = activity.getResources().getIdentifier(name, "id", activity.getPackageName());
        assertTrue("missing view ID " + name, id != 0);
        View view = activity.findViewById(id);
        assertNotNull("missing view " + name, view);
        return view;
    }

    private void collectText(View view, List<String> result) {
        if (view instanceof TextView text && text.getText().length() > 0) result.add(text.getText().toString());
        if (view instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) collectText(group.getChildAt(i), result);
    }

    private void await(BooleanSupplier condition, String label) {
        CountDownLatch done = new CountDownLatch(1);
        Throwable[] failure = {null};
        Handler handler = new Handler(Looper.getMainLooper());
        long deadline = SystemClock.uptimeMillis() + 15000;
        Runnable poll = new Runnable() {
            @Override public void run() {
                try {
                    if (condition.getAsBoolean()) { done.countDown(); return; }
                    if (SystemClock.uptimeMillis() >= deadline) throw new AssertionError(label);
                    handler.postDelayed(this, 50);
                } catch (Throwable error) { failure[0] = error; done.countDown(); }
            }
        };
        handler.post(poll);
        try { assertTrue(label, done.await(16, TimeUnit.SECONDS)); }
        catch (InterruptedException error) { Thread.currentThread().interrupt(); throw new AssertionError(error); }
        finally { handler.removeCallbacks(poll); }
        if (failure[0] != null) throw new AssertionError(label, failure[0]);
    }

    private void onUi(Runnable action) { ins.runOnMainSync(action); }

    private static Object field(Object target, String name) {
        try {
            Field field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(target);
        } catch (ReflectiveOperationException error) { throw new AssertionError(name, error); }
    }

    private static Object invoke(Object target, String name, Class<?>[] signature, Object... args) {
        try {
            Method method = target.getClass().getDeclaredMethod(name, signature);
            method.setAccessible(true);
            return method.invoke(target, args);
        } catch (ReflectiveOperationException error) { throw new AssertionError(name, error); }
    }

    private void capture(String name) throws Exception {
        ins.waitForIdleSync();
        Bitmap bitmap = ins.getUiAutomation().takeScreenshot();
        assertNotNull(bitmap);
        try (FileOutputStream out = new FileOutputStream(new File(evidenceDirectory(), name + ".png"))) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out));
        } finally { bitmap.recycle(); }
        evidence.append("AFTER ").append(name).append(": native theme; no reliable Before (additive visibility fixture)\n");
    }

    private File evidenceDirectory() {
        File directory = ins.getTargetContext().getExternalFilesDir("keyless-recommendation-evidence");
        assertNotNull(directory);
        assertTrue(directory.isDirectory() || directory.mkdirs());
        return directory;
    }

    @SuppressWarnings("unchecked")
    private void restorePreferences() {
        MetadataPreferences.setEnabled(oldMetadataEnabled);
        SharedPreferences.Editor editor = Prefers.getPrefers().edit().clear();
        for (Map.Entry<String, ?> entry : oldPreferences.entrySet()) {
            String key = entry.getKey(); Object value = entry.getValue();
            if (value instanceof String text) editor.putString(key, text);
            else if (value instanceof Boolean flag) editor.putBoolean(key, flag);
            else if (value instanceof Integer number) editor.putInt(key, number);
            else if (value instanceof Long number) editor.putLong(key, number);
            else if (value instanceof Float number) editor.putFloat(key, number);
            else if (value instanceof Set<?>) editor.putStringSet(key, (Set<String>) value);
            else throw new AssertionError("unsupported preference type");
        }
        assertTrue("restore isolated preferences", editor.commit());
    }

    private JsonObject vodObject() {
        JsonObject vod = new JsonObject();
        vod.addProperty("vod_id", VOD);
        vod.addProperty("vod_name", TITLE);
        vod.addProperty("vod_year", "2026");
        vod.addProperty("vod_content", "Local source detail; no bundle or direct IDs.");
        vod.addProperty("vod_play_from", "unplayed-fixture");
        vod.addProperty("vod_play_url", "Episode 1$" + base + "/unavailable.mp4");
        return vod;
    }

    private void startServer() throws Exception {
        server = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
        base = "http://127.0.0.1:" + server.getLocalPort();
        serverThread = new Thread(() -> {
            while (!server.isClosed()) try (Socket socket = server.accept()) {
                socket.setSoTimeout(3000);
                BufferedReader input = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
                String line = input.readLine();
                if (line == null) continue;
                String path = line.split(" ")[1];
                for (String header; (header = input.readLine()) != null && !header.isEmpty();) { }
                String body;
                String status = "200 OK";
                if (path.startsWith("/config")) {
                    body = "{\"sites\":[{\"key\":\"" + SITE + "\",\"name\":\"META3G fixture\",\"type\":1,\"api\":\""
                            + base + "/api\",\"searchable\":1,\"quickSearch\":1,\"filterable\":0}]}";
                } else if (path.startsWith("/api")) {
                    sourceRequests.incrementAndGet();
                    body = "{\"list\":[" + vodObject() + "],\"page\":1,\"pagecount\":1,\"total\":1}";
                } else if (path.startsWith("/ai")) {
                    aiRequests.incrementAndGet();
                    status = "400 Bad Request";
                    body = "{\"error\":{\"message\":\"META3G intentional local fixture failure\"}}";
                } else {
                    unexpectedRequests.incrementAndGet();
                    status = "404 Not Found";
                    body = "{}";
                }
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                socket.getOutputStream().write(("HTTP/1.1 " + status + "\r\nContent-Type: application/json\r\nContent-Length: "
                        + bytes.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                socket.getOutputStream().write(bytes);
                socket.getOutputStream().flush();
            } catch (Exception error) {
                if (!server.isClosed()) evidence.append("local fixture server error\n");
            }
        }, "keyless-recommendation-loopback");
        serverThread.setDaemon(true);
        serverThread.start();
    }
}
