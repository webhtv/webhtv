package com.fongmi.android.tv.diagnostics;

import static org.junit.Assert.*;

import org.junit.Test;
import java.nio.file.Files;
import java.nio.file.Path;

public class StartupTraceWiringTest {
    @Test
    public void appEntryPreservesGatesRestorationAndEveryOriginalStartupCall() throws Exception {
        String body = method(read("main", "App.java"), "public void onCreate()");
        ordered(body, "SystemClock.elapsedRealtimeNanos()", "super.onCreate();", "OriginSessionBootstrap.isWorker()) return;",
                "if (lightweightProcess) return;", "try {", "PlaybackMemoryMonitor.process().initialize(this);",
                "PlaybackSystemConditionMonitor.process().initialize(this);", "Setting.applyLanguage();",
                "ThemeController.applyNightModeToApp();", "AppBranding.applyLauncherIcon(this);", "DebugLogStore.restoreEnabled();",
                "PlaybackRecoveryMonitor.logPreviousResult(this);", "Setting.logDebugEnvironment(\"restore\");", "PreviousProcessExitLogger.log(this);",
                "Notify.createChannel();", "ProxySetting.apply();", "registerActivityLifecycleCallbacks(this);", "registerContentHandlers();",
                "resumeBackgroundServices();", "warmDeviceIdentity();", "warmMediaBadgePatterns();",
                "Task.execute(PluginBootstrap::installAndReloadQuietly);", "post(() -> CacheScheduler.get().start(), 30_000L);",
                "startupOk = true;", "finally", "StartupTrace.end(\"app.on_create\", startupStart, startupOk);");
        String entry = body.substring(0, body.indexOf("try {"));
        assertFalse(entry.contains("DebugLogStore"));
        assertFalse(entry.contains("StartupTrace.begin"));
        String app = read("main", "App.java");
        assertTrue(method(app, "private void warmDeviceIdentity()").contains("Task.execute(Device::warmIdentity);"));
        ordered(method(app, "private void warmMediaBadgePatterns()"), "if (!PlayerSetting.isDisplayMediaBadges()) return;", "Task.execute(MediaBadgeCatalog::patterns);");
        ordered(method(app, "public static void resumeBackgroundServices()"), "OriginSessionBootstrap.isWorker()) return;", "removeCallbacks(get().backgroundServicesStarter);", "DanmakuSearchListFocusFixer.start();", "post(get().backgroundServicesStarter, 1200);");
    }

    @Test
    public void backgroundEachDirectCallKeepsOrderAndOwnFinallyInsideTotal() throws Exception {
        String body = method(read("main", "App.java"), "private void startBackgroundServicesNow()");
        ordered(body, "Server.get().start();", "startMultiThreadProxy();", "PlaybackRemoteSyncer.start();",
                "RemoteAgent.get().start();", "NsdDeviceDiscovery.register();", "com.fongmi.android.tv.lab.LabAutoStart.start(this);");
        String[] stages = {"server", "proxy", "sync", "remote", "nsd", "lab"};
        String[] calls = {"Server.get().start();", "startMultiThreadProxy();", "PlaybackRemoteSyncer.start();", "RemoteAgent.get().start();", "NsdDeviceDiscovery.register();", "com.fongmi.android.tv.lab.LabAutoStart.start(this);"};
        for (int i = 0; i < stages.length; i++) wrapped(body, "background." + stages[i], stages[i], calls[i]);
        wrapped(body, "background.total", "startup", "Server.get().start();");
        assertFalse(body.contains("Task.execute"));
        assertFalse(body.contains("->"));
    }

    @Test
    public void lanMeshStartupSpanIsRegisteredAndWrapped() throws Exception {
        String body = method(read("main", "App.java"), "private void startBackgroundServicesNow()");
        wrapped(body, "background.lan_mesh", "lanMesh", "com.fongmi.android.tv.lanmesh.LanMeshService.syncState(this);");
        String validator = method(read("main", "diagnostics/StartupTrace.java"), "public static void end(String stage, long start, boolean ok)");
        assertTrue("LAN mesh startup span must be registered", validator.substring(0, validator.indexOf("default ->")).contains("\"background.lan_mesh\""));
    }

    @Test
    public void homeWrapsOriginalBodiesAndOnlyMarksExistingPostedCallback() throws Exception {
        String home = read("leanback", "ui/activity/HomeActivity.java");
        String binding = method(home, "protected ViewBinding getBinding()");
        wrapped(binding, "home.inflate", "startup", "mBinding = ActivityHomeBinding.inflate(getLayoutInflater());");
        ordered(binding, "binding = mBinding = ActivityHomeBinding.inflate(getLayoutInflater());", "return binding;", "finally");
        String create = method(home, "protected void onCreate(Bundle savedInstanceState)");
        wrapped(create, "home.on_create", "startup", "super.onCreate(savedInstanceState);");
        ordered(create, "setTheme(R.style.Theme_App);", "App.resumeBackgroundServices();", "super.onCreate(savedInstanceState);");
        String init = method(home, "protected void initView(Bundle savedInstanceState)");
        wrapped(init, "home.init_view", "startup", "runAfterFirstFrame(this::initAfterFirstFrame);");
        ordered(init, "mResult = Result.empty();", "mHomeResult = Result.empty();", "mClock = Clock.create(mBinding.clock);", "setLogo();", "syncHomeSiteLock();", "mBinding.progressLayout.showProgress();", "setRecyclerView();", "setViewModel();", "setAdapter();", "runAfterFirstFrame(this::initAfterFirstFrame);");
        String after = method(home, "private void initAfterFirstFrame()");
        ordered(after, "StartupTrace.marker(\"home.after_predraw\");", "App.post(mDelayedInitConfig, 80);", "App.post(mDelayedPermissionRequest, 1800);", "App.post(mDelayedDlnaStart, 2500);");
        assertEquals(compact("private void runAfterFirstFrame(Runnable runnable) { View root = mBinding.getRoot(); root.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() { @Override public boolean onPreDraw() { if (root.getViewTreeObserver().isAlive()) root.getViewTreeObserver().removeOnPreDrawListener(this); root.post(runnable); return true; } }); }"), compact(method(home, "private void runAfterFirstFrame(Runnable runnable)")));
    }

    @Test
    public void remoteCallerAndBodyRemainInsideTheirOriginalSynchronizedMethods() throws Exception {
        String caller = method(read("main", "remote/RemoteAgent.java"), "private synchronized void start(boolean manageService)");
        wrapped(caller, "remote.reload_call", "reload", "RemoteStore.reloadFromFile();");
        ordered(caller, "StartupTrace.end(\"remote.reload_call\", reloadStart, reloadOk);", "RemoteStoreFile store = RemoteStore.get();", "catch (Throwable e)");
        String body = method(read("main", "remote/RemoteStore.java"), "public static synchronized void reloadFromFile()");
        wrapped(body, "remote.reload_body", "startup", "cache = ensure(store);");
        ordered(body, "loaded = true;", "RemoteStoreFile store = null;", "Setting.hasFileAccess()", "File file = file();", "file.exists() && file.length() > 0", "file.length() <= MAX_STORE_FILE_SIZE", "store = parse(Path.read(file));", "Prefers.put(KEY_STORE, App.gson().toJson(ensure(store)))", "if (store == null) store = parse(Prefers.getString(KEY_STORE));", "cache = ensure(store);");
        assertFalse(body.contains("catch ("));
    }

    private static void wrapped(String body, String stage, String variable, String call) {
        int start = body.indexOf("long " + variable + "Start = StartupTrace.begin();");
        assertTrue("missing start for " + stage, start >= 0);
        ordered(body.substring(start), "boolean " + variable + "Ok = false;", "try {", call,
                variable + "Ok = true;", "finally", "StartupTrace.end(\"" + stage + "\", " + variable + "Start, " + variable + "Ok);");
    }
    private static void ordered(String source, String... statements) {
        int end = 0;
        for (String statement : statements) {
            int next = source.indexOf(statement, end);
            assertTrue("missing or reordered: " + statement, next >= end);
            end = next + statement.length();
        }
    }
    private static String compact(String value) { return value.replaceAll("\\s+", ""); }
    private static String read(String set, String relative) throws Exception {
        Path path = Path.of("src", set, "java", "com", "fongmi", "android", "tv").resolve(relative);
        return Files.readString(Files.exists(path) ? path : Path.of("app").resolve(path));
    }
    private static String method(String source, String signature) {
        int start = source.indexOf(signature);
        assertTrue("missing method: " + signature, start >= 0);
        int open = source.indexOf('{', start);
        int depth = 0;
        for (int i = open; i < source.length(); i++) {
            if (source.charAt(i) == '{') depth++;
            else if (source.charAt(i) == '}' && --depth == 0) return source.substring(start, i + 1);
        }
        throw new AssertionError("unclosed method: " + signature);
    }
}
