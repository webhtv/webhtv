package com.fongmi.android.tv;

import android.app.Activity;
import android.app.Application;

import com.fongmi.android.tv.playback.vod.isolation.VodResolveService;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.os.HandlerCompat;

import com.fongmi.android.tv.bean.Device;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.server.HelperProcessGuard;
import com.fongmi.android.tv.server.Server;
import com.fongmi.android.tv.server.proxy.MultiThreadProxy;
import com.fongmi.android.tv.cache.CacheScheduler;
import com.fongmi.android.tv.db.AppDatabase;
import com.fongmi.android.tv.diagnostics.StartupTrace;
import com.fongmi.android.tv.playback.PlaybackRemoteSyncer;
import com.fongmi.android.tv.player.MediaBadgeCatalog;
import com.fongmi.android.tv.player.PlaybackMemoryMonitor;
import com.fongmi.android.tv.reader.ReaderBookStore;
import com.fongmi.android.tv.player.PlaybackSystemConditionMonitor;
import com.fongmi.android.tv.player.mpv.PlaybackRecoveryMonitor;
import com.fongmi.android.tv.plugin.PluginBootstrap;
import com.fongmi.android.tv.plugin.PluginController;
import com.fongmi.android.tv.plugin.PluginHostEvents;
import com.fongmi.android.tv.remote.RemoteAgent;
import com.fongmi.android.tv.setting.AppBranding;
import com.fongmi.android.tv.setting.AutoBackupPolicy;
import com.fongmi.android.tv.setting.PlayerSetting;
import com.fongmi.android.tv.setting.ProxySetting;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.theme.ThemeController;
import com.fongmi.android.tv.utils.CrashReport;
import com.fongmi.android.tv.utils.DanmakuSearchListFocusFixer;
import com.fongmi.android.tv.utils.NsdDeviceDiscovery;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.PreviousProcessCrashRecovery;
import com.fongmi.android.tv.utils.PreviousProcessExitLogger;
import com.fongmi.android.tv.utils.Task;
import com.fongmi.android.tv.utils.WebViewDataDirectoryGuard;
import com.fongmi.hook.Hook;
import com.github.catvod.crawler.DebugLogStore;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.Init;
import com.google.gson.Gson;

import java.io.File;

public class App extends Application implements Application.ActivityLifecycleCallbacks {

    private static volatile App instance;

    private final Handler handler;
    private final Gson gson;
    private final long time;

    private final Runnable backgroundServicesStarter = this::startBackgroundServicesNow;

    private volatile Activity activity;
    private volatile int foregroundActivities;
    private volatile Context originContext;
    private Hook hook;
    private volatile boolean lightweightProcess = true;
    /** Only the crash page process skips language resources; recovery helpers keep the old path. */
    private volatile boolean crashPageProcess;

    /** 同一语言上语言更新连续失败的次数上限，超过后放弃该语言，避免热路径无限重试。 */
    private static final int MAX_RESOURCES_APPLY_ATTEMPTS = 3;

    private final Object resourcesLock = new Object();
    private volatile Resources resources;
    private volatile int resourcesLanguage = Integer.MIN_VALUE;
    private int resourcesFailedLanguage = Integer.MIN_VALUE;
    private int resourcesFailures;

    public App() {
        instance = this;
        gson = new Gson();
        time = System.currentTimeMillis();
        handler = HandlerCompat.createAsync(Looper.getMainLooper());
    }

    public static App get() {
        return instance;
    }

    /** 提交短哈希：日志里的版本指纹，避免"这是哪个包"的来回确认。 */
    public static String rev() {
        String revision = BuildConfig.GIT_REVISION;
        if (revision == null || revision.length() < 8) return revision == null ? "unavailable" : revision;
        return revision.substring(0, 8);
    }

    public static Gson gson() {
        return get().gson;
    }

    public static long time() {
        return get().time;
    }

    public static Activity activity() {
        return get().activity;
    }

    /**
     * 找一个仍可承载 View 的 Activity：App 退到后台时 {@link #activity()} 会被清空，
     * 但首页 Activity 往往只是 paused、并没有 destroy。WebHome 隐藏解析（剧集/冷启动链路）
     * 需要临时挂一个 1x1 WebView 时使用；临时页抓取本身已改为不依赖 Activity 的无窗口实现。
     */
    public static Activity anyActivity() {
        App app = get();
        if (app == null) return null;
        synchronized (app.trackedActivities) {
            for (java.lang.ref.WeakReference<Activity> ref : app.trackedActivities) {
                Activity activity = ref.get();
                if (activity != null && !activity.isFinishing() && !activity.isDestroyed()) return activity;
            }
        }
        return null;
    }

    /** 首页类名：退栈时永远保留，避免把主界面 finish 掉。 */
    public static final String HOME_ACTIVITY = "com.fongmi.android.tv.ui.activity.HomeActivity";

    private final java.util.List<java.lang.ref.WeakReference<Activity>> trackedActivities = new java.util.ArrayList<>();

    private void trackActivity(Activity activity) {
        if (activity == null) return;
        synchronized (trackedActivities) {
            trackedActivities.add(new java.lang.ref.WeakReference<>(activity));
        }
    }

    private void untrackActivity(Activity activity) {
        synchronized (trackedActivities) {
            trackedActivities.removeIf(ref -> ref.get() == null || ref.get() == activity);
        }
    }

    /**
     * 语音导航用：关掉除首页与本类以外的所有页面，保证"返回一次就回到首页"，不会层层叠页。
     *
     * @param keepClassName 想复用的目标页类名（复用实例才能走 onNewIntent 原地刷新），可省略
     */
    public static void finishPagesExcept(String... keepClassName) {
        App app = get();
        if (app == null) return;
        java.util.List<Activity> targets = new java.util.ArrayList<>();
        synchronized (app.trackedActivities) {
            for (java.lang.ref.WeakReference<Activity> ref : app.trackedActivities) {
                Activity activity = ref.get();
                if (activity == null || activity.isFinishing()) continue;
                String name = activity.getClass().getName();
                if (HOME_ACTIVITY.equals(name)) continue;
                boolean keep = false;
                for (String keepName : keepClassName) if (keepName != null && keepName.equals(name)) keep = true;
                if (!keep) targets.add(activity);
            }
        }
        Runnable finish = () -> {
            for (Activity activity : targets) {
                if (activity.isFinishing() || activity.isDestroyed()) continue;
                activity.finish();
            }
        };
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) finish.run();
        else post(finish);
    }

    public static boolean isForeground() {
        App app = get();
        return app != null && app.foregroundActivities > 0;
    }

    public static void post(Runnable runnable) {
        get().handler.post(runnable);
    }

    public static void post(Runnable runnable, long delayMillis) {
        get().handler.removeCallbacks(runnable);
        if (delayMillis >= 0) get().handler.postDelayed(runnable, delayMillis);
    }

    public static void removeCallbacks(Runnable runnable) {
        get().handler.removeCallbacks(runnable);
    }

    public static void removeCallbacks(Runnable... runnable) {
        for (Runnable r : runnable) get().handler.removeCallbacks(r);
    }

    public void setHook(Hook hook) {
        this.hook = hook;
    }

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        // 原源子进程必须先被识别：它的私有 Context 只在租约 open 时安装，此前不得做任何主进程初始化。
        if (com.fongmi.android.tv.playback.origin.OriginSessionBootstrap.identify(base)) return;
        boolean errorProcess = CrashReport.isErrorProcess(base);
        crashPageProcess = errorProcess;
        lightweightProcess = errorProcess || PlaybackRecoveryMonitor.isRecoveryProcess(base)
                || VodResolveService.isWorkerProcess(base);
        if (lightweightProcess) {
            if (errorProcess) Init.set(base);
            return;
        }
        CrashReport.install(base);
        // Helper processes must not publish recovery state on behalf of the default process.
        if (CrashReport.isMainProcess(base)) PreviousProcessCrashRecovery.initialize(base);
        installCrashGuard();
        WebViewDataDirectoryGuard.clearStaleLock(base);
        Init.set(base);
    }

    /** 仅原源 worker 在 lease open 后调用：持有私有 Context 并显式代理目录查询，绝不二次 setBaseContext。 */
    public void installOriginContext(Context context) {
        originContext = context;
    }

    private Context storage() {
        Context value = originContext;
        return value == null ? getBaseContext() : value;
    }

    @Override
    public Context getApplicationContext() {
        return originContext == null ? super.getApplicationContext() : originContext;
    }

    @Override public java.io.FileInputStream openFileInput(String name) throws java.io.FileNotFoundException { return storage().openFileInput(name); }
    @Override public java.io.FileOutputStream openFileOutput(String name, int mode) throws java.io.FileNotFoundException { return storage().openFileOutput(name, mode); }
    @Override public boolean deleteFile(String name) { return storage().deleteFile(name); }
    @Override public String[] fileList() { return storage().fileList(); }
    @Override public File getDataDir() { return storage().getDataDir(); }
    @Override public android.content.pm.ApplicationInfo getApplicationInfo() { return originContext == null ? super.getApplicationInfo() : originContext.getApplicationInfo(); }
    @Override public File getExternalFilesDir(String type) { return storage().getExternalFilesDir(type); }
    @Override public File[] getExternalFilesDirs(String type) { return storage().getExternalFilesDirs(type); }
    @Override public File getExternalCacheDir() { return storage().getExternalCacheDir(); }
    @Override public File[] getExternalCacheDirs() { return storage().getExternalCacheDirs(); }

    @Override
    public File getFilesDir() {
        return storage().getFilesDir();
    }

    @Override
    public File getCacheDir() {
        return storage().getCacheDir();
    }

    @Override
    public File getCodeCacheDir() {
        return storage().getCodeCacheDir();
    }

    @Override
    public File getNoBackupFilesDir() {
        return storage().getNoBackupFilesDir();
    }

    @Override
    public File getDir(String name, int mode) {
        return storage().getDir(name, mode);
    }

    @Override
    public File getDatabasePath(String name) {
        return storage().getDatabasePath(name);
    }

    @Override
    public SharedPreferences getSharedPreferences(String name, int mode) {
        return storage().getSharedPreferences(name, mode);
    }

    @Override
    public void onCreate() {
        long startupStart = SystemClock.elapsedRealtimeNanos();
        super.onCreate();
        // 与 fish 完全一致的第一行：先起本地代理服务。./ 与 clan:// 链接经 UrlUtil.convert
        // 转成 http://127.0.0.1:<port>/...，端口无效时 PQ 源 jar/ext 会拿到坏地址加载失败。
        // 只有默认进程真正起服务并把端口同步写出来，其余进程同步读这个端口复用；
        // 崩溃页与恢复页（lightweightProcess）不装存活守卫，它们本就是主进程死后的现场。
        // 主进程先把日志开关恢复：端口选择与绑定失败都发生在 Server.start() 里面，
        // 而 restoreEnabled() 原本排在它后面，导致启动期这批日志被整段丢弃——排查时看不到。
        if (Server.isPublicProcess()) {
            // 已下线的「海阔视图全屏」开关：键还留在旧设备上，启动时清一次（幂等）。
            com.fongmi.android.tv.setting.Setting.purgeHikerViewFullscreen();
            // 已下线的「WebHome 主页全屏」开关，同上（幂等）。
            com.fongmi.android.tv.setting.Setting.purgeWebHomeFullscreen();
            DebugLogStore.restoreEnabled();
            // 版本指纹写在服务启动之前：任何一份日志开头都自带 tag 与提交短哈希，
            // 排查时不必再靠"版本号对不对"来回确认装的是哪个包。
            SpiderDebug.log("build", "version=%s(%s) tag=%s rev=%s state=%s mode=%s", BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE, BuildConfig.BUILD_TAG, rev(), BuildConfig.GIT_STATE, BuildConfig.FLAVOR_mode);
        }
        Server.get().start();
        // 端口有没有真的绑上是后面所有 clan:// 转 http 地址的前提；这一步被退出闸门挡掉时
        // 端口会停在 -1，日志里必须一眼能看到，否则又只能靠现象倒推。
        if (com.fongmi.android.tv.server.Server.isPublicProcess()) {
            com.github.catvod.crawler.SpiderDebug.log("server", "port after app start=%s guard=%s", String.valueOf(com.github.catvod.Proxy.getPort()), String.valueOf(com.fongmi.android.tv.utils.AppExitGuard.pending()));
        }
        if (!Server.isPublicProcess() && !lightweightProcess) HelperProcessGuard.attach(this);
        if (com.fongmi.android.tv.playback.origin.OriginSessionBootstrap.isWorker()) return;
        if (lightweightProcess) return;
        boolean startupDebugRestored = false;
        boolean startupOk = false;
        try {
            PlaybackMemoryMonitor.process().initialize(this);
            PlaybackSystemConditionMonitor.process().initialize(this);
            Setting.applyLanguage();
            ThemeController.applyNightModeToApp();
            AppBranding.applyLauncherIcon(this);
            Config.deleteEmpty();
            SpiderDebug.setLogcatMirror(BuildConfig.DEBUG);
            DebugLogStore.restoreEnabled();
            startupDebugRestored = true;
            if (DebugLogStore.isEnabled()) {
                PlaybackRecoveryMonitor.logPreviousResult(this);
                Setting.logDebugEnvironment("restore");
                PreviousProcessExitLogger.log(this);
            }
            Notify.createChannel();
            ProxySetting.apply();
            registerActivityLifecycleCallbacks(this);
            registerContentHandlers();
            resumeBackgroundServices();
            warmDeviceIdentity();
            Task.execute(ReaderBookStore::preload);
            // 替换净化规则必须在任何正文解析之前装进 legado 的 DAO：过去只有"打开书源页/替换净化页"
            // 才会 get() 这个 store，冷启动直接续读时规则集是空的，正文净化就完全不生效。
            Task.execute(com.fongmi.android.tv.reader.source.LegadoReplaceRuleStore::get);
            warmMediaBadgePatterns();
            // 插件装载会读盘并初始化脚本引擎（阻塞），必须离开主线程；失败也已在本层吞掉。
            Task.execute(PluginBootstrap::installAndReloadQuietly);
            // 冷启动空闲时段做一次自动备份：退出流程不再备份（进程常被直接杀掉，等不到退出）。
            post(this::autoBackupOnStartup, 60_000L);
            startupOk = true;
        } finally {
            if (startupDebugRestored) StartupTrace.end("app.on_create", startupStart, startupOk);
        }
        // App 初始化已经完成：缓存调度从这里立即启动，不再等固定 30 秒。
        // 提前启动可以避开冷启动后与更新包下载/安装重叠的文件窗口。
        CacheScheduler.get().start();
    }

    /**
     * 冷启动后空闲时段的一次自动备份。
     *
     * <p>退出流程不再备份：设备上多数时候是直接杀进程，退出钩子跑不完；冷启动时数据库和配置
     * 都已可用，放在后台线程做一次即可。开关与存储权限仍由 {@link AutoBackupPolicy} 判定。</p>
     */
    private void autoBackupOnStartup() {
        if (!AutoBackupPolicy.isEffective(Setting.isAutoBackup(), Setting.hasFileAccess())) return;
        Task.execute(AppDatabase::autoBackup);
    }

    /**
     * 设备身份的首次探测要 spawn 一个 shell 子进程取 ro.serialno，再枚举两次网卡读 MAC，
     * 全是阻塞调用；过去第一次发生在播放页进场窗口里（设备实测在主线程 tid 上抓到该 shell 命令）。
     * 现在同样提前到 App 启动的后台线程，等主线程真正需要身份时缓存已就绪。
     */
    private void warmDeviceIdentity() {
        Task.execute(Device::warmIdentity);
    }

    /**
     * 徽标清单里 127 条正则的首次编译是同步的（源码注释估约 55ms），过去发生在
     * 播放页进场窗口的主线程上（debuggerd 栈：MediaBadgeCatalog.patterns
     * <- MediaBadgeResolver.addSourceBadges <- resolve <- PlayerOsdController.setMediaBadges）。
     * 现在同样提前到 App 启动的后台线程，首次渲染 OSD 时 patterns() 直接命中缓存。
     */
    private void warmMediaBadgePatterns() {
        // 总开关关上时 setMediaBadges() 会在解析前就返回，127 条正则永远不会编译，
        // 这时预热只是白白在后台跑一遍编译。
        if (!PlayerSetting.isDisplayMediaBadges()) return;
        Task.execute(MediaBadgeCatalog::patterns);
    }

    private void registerContentHandlers() {
        // 猫源动作项排最前：它的判定最便宜（只比字符串），且命中就该直接开网页，
        // 不该让音频/阅读器 handler 先按站点规则把它认走
        com.fongmi.android.tv.content.ContentDispatcher.registerHandler(new com.fongmi.android.tv.content.CatActionContentHandler());
        com.fongmi.android.tv.content.ContentDispatcher.registerHandler(new com.fongmi.android.tv.content.GameContentHandler());
        com.fongmi.android.tv.content.ContentDispatcher.registerHandler(new com.fongmi.android.tv.content.AudioContentHandler());
        com.fongmi.android.tv.content.ContentDispatcher.registerHandler(new com.fongmi.android.tv.content.ReaderContentHandler());
        registerReaderFallback();
    }

    private void registerReaderFallback() {
        Product.registerReaderFallback();
    }

    /**
     * 全局未捕获异常保护器。
     * 第三方 jar（如弹幕源）在任何线程中抛出的异常都不应导致主程序崩溃，
     * 只记录日志；应用自身代码的异常仍走默认处理器。
     */
    private void installCrashGuard() {
        final Thread.UncaughtExceptionHandler defaultHandler = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
            try {
                String msg = throwable == null ? "null" : throwable.getClass().getSimpleName() + ":" + throwable.getMessage();
                android.util.Log.e("crash-guard", "thread=" + thread.getName() + " id=" + thread.getId() + " error=" + msg, throwable);
                String stack = throwable == null ? "null" : android.util.Log.getStackTraceString(throwable);
                SpiderDebug.log("crash-guard", "thread=%s id=%d error=%s\n%s", thread.getName(), thread.getId(), msg, stack);
            } catch (Throwable ignored) {
            }
            try {
                if (throwable != null) throwable.printStackTrace();
            } catch (Throwable ignored) {
            }
            // 非主线程异常默认吞掉，避免播放器/网络后台线程的小问题打断播放；
            // 但开启调试日志时交由崩溃处理器落盘并进入崩溃页，否则调试日志永远拿不到
            // “选择打开方式后闪退”这类后台线程崩溃的现场。
            if (thread.getId() != Looper.getMainLooper().getThread().getId()
                    && !(throwable instanceof Error)
                    && !com.github.catvod.crawler.DebugLogStore.isEnabled()) {
                return;
            }
            // 后台线程的第三方 jar 异常只记录；主线程异常（包括站源抛出到 UI 线程的异常）
            // 必须交给崩溃处理器，否则用户只会看到 app 直接闪退、没有崩溃页。
            if (thread.getId() != Looper.getMainLooper().getThread().getId()
                    && isFromThirdPartyJar(throwable)) {
                return;
            }
            // 应用自身代码的主线程异常：交给默认处理器
            if (defaultHandler != null) {
                try {
                    defaultHandler.uncaughtException(thread, throwable);
                } catch (Throwable ignored) {
                }
            }
        });
    }

    /**
     * 判断异常是否来自第三方 jar（通过堆栈跟踪中的类名前缀判断）。
     */
    private boolean isFromThirdPartyJar(Throwable throwable) {
        if (throwable == null) return false;
        StackTraceElement[] stack = throwable.getStackTrace();
        if (stack == null) return false;
        for (StackTraceElement element : stack) {
            String cls = element.getClassName();
            if (cls == null) continue;
            // 第三方 jar 中的所有 spider/parser 包类（应用自身不在这两个包下）
            if (cls.startsWith("com.github.catvod.spider.")
                    || cls.startsWith("com.github.catvod.parser.")) {
                return true;
            }
        }
        // 检查 cause
        Throwable cause = throwable.getCause();
        if (cause != null && cause != throwable) {
            return isFromThirdPartyJar(cause);
        }
        return false;
    }

    @Override
    public void onTrimMemory(int level) {
        if (!lightweightProcess && !com.fongmi.android.tv.playback.origin.OriginSessionBootstrap.isWorker()) PlaybackMemoryMonitor.process().onTrimMemory(level);
        super.onTrimMemory(level);
    }

    @Override
    public void onLowMemory() {
        if (!lightweightProcess && !com.fongmi.android.tv.playback.origin.OriginSessionBootstrap.isWorker()) PlaybackMemoryMonitor.process().onLowMemory();
        super.onLowMemory();
    }

    private void startBackgroundServicesNow() {
        long startupStart = StartupTrace.begin();
        boolean startupOk = false;
        try {
            SpiderDebug.log("startup", "background services start cost=%sms", System.currentTimeMillis() - time);
            long serverStart = StartupTrace.begin();
            boolean serverOk = false;
            try {
                Server.get().start();
                serverOk = true;
            } finally {
                StartupTrace.end("background.server", serverStart, serverOk);
            }
            long proxyStart = StartupTrace.begin();
            boolean proxyOk = false;
            try {
                startMultiThreadProxy();
                proxyOk = true;
            } finally {
                StartupTrace.end("background.proxy", proxyStart, proxyOk);
            }
            long syncStart = StartupTrace.begin();
            boolean syncOk = false;
            try {
                PlaybackRemoteSyncer.start();
                syncOk = true;
            } finally {
                StartupTrace.end("background.sync", syncStart, syncOk);
            }
            long remoteStart = StartupTrace.begin();
            boolean remoteOk = false;
            try {
                RemoteAgent.get().start();
                remoteOk = true;
            } finally {
                StartupTrace.end("background.remote", remoteStart, remoteOk);
            }
            long lanMeshStart = StartupTrace.begin();
            boolean lanMeshOk = false;
            try {
                com.fongmi.android.tv.lanmesh.LanMeshService.syncState(this);
                lanMeshOk = true;
            } finally {
                StartupTrace.end("background.lan_mesh", lanMeshStart, lanMeshOk);
            }
            long nsdStart = StartupTrace.begin();
            boolean nsdOk = false;
            try {
                NsdDeviceDiscovery.register();
                nsdOk = true;
            } finally {
                StartupTrace.end("background.nsd", nsdStart, nsdOk);
            }
            long labStart = StartupTrace.begin();
            boolean labOk = false;
            try {
                com.fongmi.android.tv.lab.LabAutoStart.start(this);
                labOk = true;
            } finally {
                StartupTrace.end("background.lab", labStart, labOk);
            }
            SpiderDebug.log("startup", "background services ready cost=%sms", System.currentTimeMillis() - time);
            startupOk = true;
        } finally {
            StartupTrace.end("background.total", startupStart, startupOk);
        }
    }

    private void startMultiThreadProxy() {
        try {
            var snapshot = MultiThreadProxy.applyStored();
            SpiderDebug.log("proxy",
                    "multi-thread proxy enabled=%s ready=%s port=%s revision=%s",
                    snapshot.config().enabled(),
                    snapshot.ready(),
                    snapshot.actualPort(),
                    snapshot.configRevision());
        } catch (Exception e) {
            SpiderDebug.log("proxy", "multi-thread proxy start failed error=%s", e.getMessage());
        }
    }

    public static void resumeBackgroundServices() {
        if (com.fongmi.android.tv.playback.origin.OriginSessionBootstrap.isWorker()) return;
        removeCallbacks(get().backgroundServicesStarter);
        DanmakuSearchListFocusFixer.start();
        post(get().backgroundServicesStarter, 1200);
    }

    public static void stopBackgroundServices() {
        removeCallbacks(get().backgroundServicesStarter);
        DanmakuSearchListFocusFixer.stop();
        MultiThreadProxy.stop();
        PlaybackRemoteSyncer.stop();
        RemoteAgent.get().stop();
        com.fongmi.android.tv.lanmesh.LanMeshService.stop(get());
        NsdDeviceDiscovery.unregister();
    }

    @Override
    public PackageManager getPackageManager() {
        return hook != null ? hook : getBaseContext().getPackageManager();
    }

    @Override
    public String getPackageName() {
        return hook != null ? hook.getPackageName() : getBaseContext().getPackageName();
    }

    /**
     * 全应用的语言资源入口：{@code ResUtil} 与几乎所有界面都经由这里取 Resources，
     * 并且调用方可能来自任意线程（包括 Task 线程池），所以这里必须是非阻塞安全的。
     * <p>
     * 语言切换会把新 Configuration 写进框架自己持有的 Resources，而
     * {@code updateConfiguration} 不是线程安全的：缓存未命中时若无锁，两个线程会同时改写同一个
     * Resources，WebView 在 Android 9 挂到这个 AssetManager 上的资源包就可能被写坏。
     * 另外这条路径一旦抛异常，异常会穿透每一个取资源的调用点（含系统回调），所以更新失败只记日志并
     * 继续返回框架 Resources，让界面以系统语言降级显示，而不是把异常散播到全应用。
     * <p>
     * 更新失败时<b>不</b>把语言记成已应用：否则同一语言的后续调用会命中快路径，
     * 失败将被永久固化到下次切语言或重启。这里只缓存 Resources（避免反复 super.getResources()），
     * 语言标记留在未命中态，下次取资源时自动重试。
     * <p>
     * 但重试必须有限：{@code getResources()} 是热路径（每个 TextView 都可能调用），
     * 若该语言的更新恒定失败，无限重试等于每次取资源都重算 Configuration 并刷一条日志。
     * 因此同一语言连续失败 {@link #MAX_RESOURCES_APPLY_ATTEMPTS} 次后放弃该项语言：
     * 认领该语言、固定返回框架 Resources，让热路径恢复成一次 volatile 读。放弃状态在语言变化
     * （{@link #resourcesFailedLanguage} 随之失配）或被 {@link #invalidateResources()} 显式重置后才解除。
     */
    @Override
    @SuppressWarnings("deprecation")
    public Resources getResources() {
        if (crashPageProcess) return super.getResources();
        int language = Setting.getLanguage();
        Resources cached = resources;
        if (cached != null && resourcesLanguage == language) return cached;
        synchronized (resourcesLock) {
            if (resources != null && resourcesLanguage == language) return resources;
            if (shouldRetryResourcesApply(language)) {
                Resources resources = super.getResources();
                try {
                    Configuration configuration = Setting.wrapLanguage(getBaseContext()).getResources().getConfiguration();
                    // WebView adds its resource package to the framework-owned AssetManager on Android 9.
                    resources.updateConfiguration(configuration, resources.getDisplayMetrics());
                    resourcesFailedLanguage = Integer.MIN_VALUE;
                    resourcesFailures = 0;
                    this.resources = resources;
                    resourcesLanguage = language;
                } catch (RuntimeException e) {
                    recordResourcesApplyFailure(language, e);
                    // 失败只缓存 Resources 本身、不认领语言：下一轮同语言调用会再试一次。
                    this.resources = resources;
                    resourcesLanguage = Integer.MIN_VALUE;
                    if (resourcesFailures >= MAX_RESOURCES_APPLY_ATTEMPTS) {
                        // 放弃该语言：认领语言让热路径恢复为一次 volatile 读，避免每次取资源都重算并刷日志。
                        SpiderDebug.log("resources", "apply language gave up language=%s attempts=%d", language, resourcesFailures);
                        resourcesLanguage = language;
                    }
                }
                return resources;
            }
            // 已放弃该语言：不再重算 Configuration，直接返回框架 Resources。
            Resources fallback = this.resources != null ? this.resources : super.getResources();
            this.resources = fallback;
            resourcesLanguage = language;
            return fallback;
        }
    }

    /** 该语言是否还值得再尝试一次；同一语言连续失败到上限后放弃，直到语言变化或显式失效。 */
    private boolean shouldRetryResourcesApply(int language) {
        return resourcesFailedLanguage != language || resourcesFailures < MAX_RESOURCES_APPLY_ATTEMPTS;
    }

    private void recordResourcesApplyFailure(int language, RuntimeException e) {
        if (resourcesFailedLanguage == language) {
            resourcesFailures++;
        } else {
            resourcesFailedLanguage = language;
            resourcesFailures = 1;
        }
        SpiderDebug.log("resources", "apply language failed language=%s attempt=%d error=%s", language, resourcesFailures, e.getMessage());
    }

    public void invalidateResources() {
        synchronized (resourcesLock) {
            resources = null;
            resourcesLanguage = Integer.MIN_VALUE;
            resourcesFailedLanguage = Integer.MIN_VALUE;
            resourcesFailures = 0;
        }
    }

    @Override
    public void onActivityResumed(@NonNull Activity activity) {
        if (activity != activity()) this.activity = activity;
        PluginHostEvents.appForeground();
        PluginController.safeOnResumed(activity);
        com.fongmi.android.tv.ui.debug.DebugLogFloatingController.get().onActivityResumed(activity);
    }

    @Override
    public void onActivityPaused(@NonNull Activity activity) {
        com.fongmi.android.tv.ui.debug.DebugLogFloatingController.get().onActivityPaused(activity);
        if (activity == activity()) this.activity = null;
        PluginHostEvents.appBackground();
    }

    @Override
    public void onActivityCreated(@NonNull Activity activity, @Nullable Bundle savedInstanceState) {
        PluginHostEvents.activityCreated(activity);
        trackActivity(activity);
    }

    @Override
    public void onActivityDestroyed(@NonNull Activity activity) {
        untrackActivity(activity);
        PluginHostEvents.activityDestroyed(activity);
        PluginController.safeOnDestroyed(activity);
        com.fongmi.android.tv.ui.debug.DebugLogFloatingController.get().onActivityDestroyed(activity);
    }

    @Override
    public void onActivitySaveInstanceState(@NonNull Activity activity, @NonNull Bundle outState) {
    }

    @Override
    public void onActivityStarted(@NonNull Activity activity) {
        if (foregroundActivities++ == 0) {
            com.fongmi.android.tv.webdav.WebDavSyncManager.get().onForeground();
            com.fongmi.android.tv.lanmesh.LanMeshSyncManager.get().onForeground();
        }
    }

    @Override
    public void onActivityStopped(@NonNull Activity activity) {
        if (foregroundActivities > 0 && --foregroundActivities == 0) {
            com.fongmi.android.tv.webdav.WebDavSyncManager.get().onBackground();
            com.fongmi.android.tv.lanmesh.LanMeshSyncManager.get().onBackground();
        }
    }
}
