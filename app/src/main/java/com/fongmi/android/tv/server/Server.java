package com.fongmi.android.tv.server;

import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.server.impl.Process;
import com.fongmi.android.tv.service.MainProcessService;
import com.fongmi.android.tv.service.PlaybackService;
import com.fongmi.android.tv.player.PlaybackRouteRegistry;
import com.fongmi.android.tv.utils.AppExitGuard;
import com.fongmi.android.tv.utils.CrashReport;
import com.fongmi.android.tv.utils.Task;
import com.github.catvod.Proxy;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.utils.Util;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.Collections;

public class Server {

    private static final int UNKNOWN = 0;
    private static final int PUBLIC = 1;
    private static final int HELPER = 2;
    private static volatile int role = UNKNOWN;

    private volatile PlaybackService service;
    private volatile Nano nano;
    private volatile LanTlsServer lan;
    /** 上一次启动 TLS 接收失败的原因；用于在「局域网控制授权」里显示具体原因，不再静默失败。 */
    private volatile String lanError = "";
    private long lanGeneration;
    private boolean lanStarting;
    /** 端口绑定进行中：同线程重入（synchronized 可重入）会再跑一遍循环，必须挡住。 */
    private boolean starting;
    private volatile boolean manage;
    private Process mesh;
    private PlaybackRouteRegistry.Registration routeRegistration;

    private static class Loader {
        static volatile Server INSTANCE = new Server();
    }

    public static Server get() {
        return Loader.INSTANCE;
    }

    public PlaybackService getService() {
        return service;
    }

    public synchronized void setService(PlaybackService service) {
        this.service = service;
    }

    public synchronized void clearService(PlaybackService expected) {
        if (service == expected) service = null;
    }

    public boolean isRunning() {
        return nano != null;
    }

    public int getLanPort() {
        LanTlsServer ready = lan;
        return ready == null ? 0 : ready.getListeningPort();
    }

    public String getLanFingerprint() {
        LanTlsServer ready = lan;
        return ready == null ? "" : ready.fingerprint;
    }

    public String getLanError() {
        return lanError;
    }

    public String getAddress() {
        return getAddress(false);
    }

    public String getAddress(int tab) {
        return getAddress(false) + "?tab=" + tab;
    }

    public String getAddress(String path) {
        return getAddress(true) + path;
    }

    /** 本机所有可用的 IPv4 监听地址：电视常有线/无线并存，手机只有连到其中之一才通。 */
    public String getAddresses() {
        if (Proxy.getPort() <= 0) start();
        StringBuilder builder = new StringBuilder();
        try {
            for (NetworkInterface nif : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nif.isUp() || nif.isLoopback()) continue;
                for (InetAddress address : Collections.list(nif.getInetAddresses())) {
                    if (!(address instanceof Inet4Address) || address.isLoopbackAddress() || address.isLinkLocalAddress()) continue;
                    if (builder.length() > 0) builder.append(" / ");
                    builder.append("http://").append(address.getHostAddress()).append(':').append(Proxy.getPort());
                }
            }
        } catch (SocketException ignored) {
            // 枚举失败就退回单地址，不让授权页因此打不开
        }
        return builder.length() == 0 ? getAddress() : builder.toString();
    }

    public String getAddress(boolean local) {
        // 端口无效说明服务还没绑上（启动早期被退出闸门跳过，或绑定正在进行）：
        // 这里同步等到端口就绪，绝不能把 http://127.0.0.1:-1/... 这种坏地址传出去。
        if (Proxy.getPort() <= 0 && !awaitReady(1000)) {
            SpiderDebug.log("server", "address invalid port=-1 guard=%s", String.valueOf(AppExitGuard.pending()));
        }
        return "http://" + (local ? "127.0.0.1" : hostAddress()) + ":" + Proxy.getPort();
    }

    /**
     * 同步把本地服务端口等到就绪。start() 本身是同步绑定，正常情况下第一次调用就返回；
     * 只有"绑定已被别的线程在做"或"刚被退出闸门跳过"时才需要等。
     * 端口没定下来之前，任何 UrlUtil.convert 都只能拼出 : -1 的坏地址，所以调用方宁可等。
     */
    public boolean awaitReady(long timeoutMs) {
        if (Proxy.getPort() > 0) return true;
        if (AppExitGuard.pending()) {
            // 用户按返回键退出过：此时起来的进程是后台复活，不允许起服务，直接返回不等待。
            SpiderDebug.log("server", "await ready skipped: user exited");
            return false;
        }
        start();
        long deadline = SystemClock.elapsedRealtime() + Math.max(0, timeoutMs);
        while (Proxy.getPort() <= 0) {
            if (AppExitGuard.pending()) break; // 用户已退出：这是后台复活，不允许起服务
            if (SystemClock.elapsedRealtime() >= deadline) break;
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            start();
        }
        boolean ready = Proxy.getPort() > 0;
        if (!ready) SpiderDebug.log("server", "await ready failed port=-1 timeout=%s guard=%s", String.valueOf(timeoutMs), String.valueOf(AppExitGuard.pending()));
        return ready;
    }

    /** 本机对局域网上报的地址。 */
    public String getHost() {
        return hostAddress();
    }

    /**
     * 上报给其它设备的本机 IPv4。
     * <p>不能直接用 catvod 的 Util.getIp()：它按接口名取第一个 IPv4，既不过滤链路本地地址，
     * 也不管接口是否真的连通。电视上有线/无线并存或存在虚拟接口时，会把 169.254.x.x 或
     * 手机访问不到的地址上报出去——对端因此连不上接收端，表现就是“只有重试”而接收端
     * 一条请求都收不到。这里优先 192.168.*，其次 wlan 私有地址，排除回环与链路本地。
     */
    private static String hostAddress() {
        String ip192 = null;
        String wlan = null;
        String other = null;
        try {
            for (NetworkInterface nif : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nif.isUp() || nif.isLoopback()) continue;
                for (InetAddress address : Collections.list(nif.getInetAddresses())) {
                    if (!(address instanceof Inet4Address) || address.isLoopbackAddress() || address.isLinkLocalAddress()) continue;
                    String ip = address.getHostAddress();
                    if (ip == null || ip.startsWith("169.254.")) continue;
                    boolean privateNet = ip.startsWith("192.168.") || ip.startsWith("10.") || ip.startsWith("172.");
                    String name = nif.getName() == null ? "" : nif.getName();
                    // 手机同时连着 Wi-Fi 和运营商网络时会有两个 IPv4，优先 192.168.*：
                    // 浏览器的网段通常能到 192，运营商下发的 10.* 往往只在本机可用。
                    if (ip.startsWith("192.168.")) {
                        if (ip192 == null) ip192 = ip;
                    } else if (privateNet && name.startsWith("wlan")) {
                        if (wlan == null) wlan = ip;
                    } else if (privateNet) {
                        if (other == null) other = ip;
                    } else if (other == null) {
                        other = ip;
                    }
                }
            }
        } catch (SocketException ignored) {
            // 枚举失败退回旧实现，不阻塞投屏
        }
        if (ip192 != null) return ip192;
        if (wlan != null) return wlan;
        if (other != null) return other;
        return Util.getIp();
    }

    public synchronized int startLanMesh(Process handler) {
        java.util.Objects.requireNonNull(handler);
        start();
        if (nano == null) return 0;
        mesh = handler;
        nano.setMesh(handler);
        return nano.getListeningPort();
    }

    public synchronized void stopLanMesh(Process handler) {
        if (mesh != handler) return;
        mesh = null;
        if (nano != null) nano.setMesh(null);
    }

    public synchronized void startManage() {
        manage = true;
        start();
    }

    /** 管理页面是否开着（页面本身按它放行/拒绝，IPC 端点不受影响，远端控制照旧可用）。 */
    public synchronized boolean isManageEnabled() {
        return manage;
    }

    /**
     * 关掉「管理页面」这个入口。
     *
     * <p>这里只摘掉 manage 标记，<b>不能再 stop() 把 HTTP 内核一起拆掉</b>：
     * 9978 这一个内核同时承载 /m、/file、/msg、/proxy 与播放器的网页通道，
     * 拆掉它等于把正在用的代理链路一起弄死——接口 file://tvbox/xcat.json 会被转成
     * http://127.0.0.1:9978/file/…，内核没了就只能 ConnectException，刷新页面也救不回来，
     * 用户只能重启 App（实测日志：manage service stopped 之后连续 config load failed 9978）。
     * 内核的生命周期跟进程走，随 App 退出由 {@link #shutdown()} 释放。
     */
    public synchronized void stopManage() {
        manage = false;
        SpiderDebug.log("server", "manage page stopped, http core kept port=%s", String.valueOf(Proxy.getPort()));
    }

    public synchronized void start() {
        // 用户按返回键退出过：任何后台组件（JobService/WorkManager/广播）把进程拉起来时，
        // 都不许再开 HTTP 服务，否则就成了"退出了又复活、还没有界面"。
        // 界面真正打开时 HomeActivity 会先清标记，再走正常启动。
        if (AppExitGuard.pending()) {
            SpiderDebug.log("server", "skip start: user exited");
            return;
        }
        if (nano != null) {
            if (isPublicProcess() && lan == null && !lanStarting) startLan(nano, nano.getListeningPort() + LanTlsPolicy.PORT_OFFSET);
            return;
        }
        // 已经在绑定过程中又被调进来：同线程重入时 synchronized 不拦，会再跑一遍循环，
        // 第二个循环绑不上自己刚占的 9978（EADDRINUSE），于是又绑 9979——一个进程两个端口。
        if (starting) {
            SpiderDebug.log("server", "start reentered, ignored pid=%d rev=%s caller=%s", android.os.Process.myPid(), App.rev(), caller());
            return;
        }
        // 先把"正在启动"立起来：重入可能就发生在下面这条日志里（日志初始化会回调进本类）。
        starting = true;
        try {
            // 真正要起服务时才留痕（含 pid），否则事后无法判断"第二个端口"是哪个进程开的。
            SpiderDebug.log("server", "start begin role=%s pid=%d rev=%s", isPublicProcess() ? "public" : "helper", android.os.Process.myPid(), App.rev());
            if (!isPublicProcess()) {
                startHelper();
                return;
            }
            for (int i = LanTlsPolicy.FIRST_HTTP_PORT; i <= LanTlsPolicy.LAST_HTTP_PORT; i++) {
            Nano candidate = null;
            try {
                candidate = new Nano(i);
                candidate.start(500);
            } catch (Throwable e) {
                // 只有"没绑上"才换下一个端口：多半是被别的程序占了。
                if (candidate != null) {
                    try {
                        candidate.stop();
                    } catch (Throwable ignored) {
                    }
                }
                SpiderDebug.log("server", "port bind failed port=%d pid=%d rev=%s error=%s", i, android.os.Process.myPid(), App.rev(), e.toString());
                continue;
            }
            // 绑上之后才公布给本进程：用局部变量接住，避免重入时把字段覆盖成另一个实例。
            nano = candidate;
            if (mesh != null) nano.setMesh(mesh);
            // 绑上就算定下来了。后面的登记、写盘、锚点任一步抛异常都不能再试下一个端口——
            // 旧写法在这里只把 nano 置空、不关已经绑上的 socket，循环会接着绑 9979，
            // 于是同一个进程同时监听 9978 和 9979：Proxy 记的是 9979（页面显示 9979），
            // 而 9978 的 socket 还在应答 /device，发起端按 9978+1000 握手自然读不到指纹；
            // 退出时两个 socket 又同属一个进程一起释放，看起来就像"两个端口绑在一起"。
            Proxy.set(i);
            try {
                if (routeRegistration != null) routeRegistration.close();
                routeRegistration = PlaybackRouteRegistry.registerAppService(i, PlaybackRouteRegistry.AppOwner.MAIN_SERVER);
            } catch (Throwable e) {
                SpiderDebug.log("server", "route register failed port=%d error=%s", i, e.toString());
            }
            try {
                startLan(nano, i + LanTlsPolicy.PORT_OFFSET);
            } catch (Throwable e) {
                SpiderDebug.log("server", "lan start failed port=%d error=%s", i, e.toString());
            }
            try {
                // 端口绑成功就公布给辅助进程；写盘是同步的，子进程随后启动一定读得到。
                ServerPortStore.write(App.get(), i);
            } catch (Throwable e) {
                SpiderDebug.log("server", "port publish failed port=%d error=%s", i, e.toString());
            }
            SpiderDebug.log("server", "started port=%d pid=%d rev=%s", i, android.os.Process.myPid(), App.rev());
            break;
        }
        if (nano == null) SpiderDebug.log("server", "start failed all ports 9978-9998 rev=%s", App.rev());
        } finally {
            starting = false;
        }
    }

    /** 重入定位用：只要最近几层调用就够，完整栈对排查没有增量价值。 */
    private static String caller() {
        StringBuilder builder = new StringBuilder();
        try {
            StackTraceElement[] stack = new Throwable().getStackTrace();
            for (int i = 2; i < stack.length && i < 8; i++) {
                if (builder.length() > 0) builder.append(" <- ");
                builder.append(stack[i].getClassName()).append('#').append(stack[i].getMethodName());
            }
        } catch (Throwable ignored) {
        }
        return builder.toString();
    }

    /**
     * 只有默认进程对外提供服务，也只有它能占 9978..9998 段并开 TLS 接收。
     * <p>
     * 其余进程（:origin、:node、:origin_node、:playback_recovery、:error_activity）同样会在
     * Application.onCreate 里走到这里，以前它们也按 9978 起顺序试端口：谁先起谁拿 9978，
     * 默认进程只能 9979。手机扫描按端口逐个试，命中 9978 后就把 9978 当设备地址，
     * 再按 9978 + 1000 去握手，而真正开着接收端的是 9979 那个实例——于是永远「只有重试」，
     * 接收端一条日志都收不到。辅助进程改为复用主进程端口，不再自己开服务。
     */
    public static boolean isPublicProcess() {
        return processRole() == PUBLIC;
    }

    private static int processRole() {
        int cached = role;
        if (cached != UNKNOWN) return cached;
        int resolved;
        try {
            App app = App.get();
            resolved = app == null || CrashReport.isMainProcess(app) ? PUBLIC : HELPER;
        } catch (Throwable ignored) {
            // 判定失败时按旧行为处理：宁可多占一个公共端口，也不要让主进程失去对外服务。
            resolved = PUBLIC;
        }
        role = resolved;
        return resolved;
    }

    /**
     * 主进程的存活锚点：辅助进程绑定它判死，主进程结束后所有子进程跟着结束。
     * <p>
     * 只允许在有界面（Activity 前台）时调用。
     * <p>
     * 进程被系统从后台拉起时（无界面）调 startService 会被
     * BackgroundServiceStartNotAllowedException 直接拒绝，日志里那两条
     * "anchor start failed" 就是这么来的：主进程没界面，锚点也起不来。
     * 子进程判死靠的是 bindService（绑定会按需创建服务实例，不受 start 限制），
     * 所以后台阶段不需要、也不该去 start 它。
     */
    public static void startAnchor() {
        try {
            App app = App.get();
            if (app == null) return;
            app.startService(new Intent(app, MainProcessService.class));
        } catch (Throwable e) {
            SpiderDebug.log("server", "anchor start failed error=%s", e.toString());
        }
    }

    /**
     * 辅助进程只取主进程已经公布的真实端口，同步读、不做轮询，也不再自己绑 9978..9998 段。
     * 主进程不在时端口读不到，进程会被 {@link HelperProcessGuard} 结束，所以这里不需要兜底服务。
     */
    private void startHelper() {
        int port = ServerPortStore.read(App.get());
        if (port <= 0) {
            SpiderDebug.log("server", "helper has no main port yet pid=%d", android.os.Process.myPid());
            return;
        }
        Proxy.set(port);
        SpiderDebug.log("server", "helper reuses main port=%d pid=%d", port, android.os.Process.myPid());
    }

    /** 主进程退出时通知子进程的所有组件停下，返回键退出用它做“绝对结束”的前半段。 */
    public static void stopChildren(android.content.Context context) {
        if (context == null) return;
        stop(context, com.fongmi.android.tv.node.NodeService.class);
        stop(context, com.fongmi.android.tv.playback.origin.OriginSessionService.class);
        stop(context, com.fongmi.android.tv.node.OriginNodeService.class);
        stop(context, com.fongmi.android.tv.service.PlaybackService.class);
        stop(context, com.fongmi.android.tv.service.ManageService.class);
        stop(context, com.fongmi.android.tv.remote.RemoteAgentService.class);
        stop(context, com.fongmi.android.tv.share.SmbShareService.class);
        stop(context, com.fongmi.android.tv.lab.LabRuntimeService.class);
        stop(context, com.fongmi.android.tv.download.DownloadService.class);
    }

    private static void stop(android.content.Context context, Class<?> service) {
        try {
            context.stopService(new Intent(context, service));
        } catch (Throwable ignored) {
        }
    }

    private void startLan(Nano expected, int port) {
        long generation = ++lanGeneration;
        lanStarting = true;
        Task.execute(() -> {
            LanTlsServer candidate = null;
            LanTlsIdentity identity = null;
            try {
                identity = LanTlsIdentity.load();
                candidate = new LanTlsServer(port, identity);
                synchronized (this) {
                    if (nano != expected || lanGeneration != generation) return;
                    candidate.start(LanTlsPolicy.HEADER_TIMEOUT_MS);
                    lan = candidate;
                    lanError = "";
                    // 成功也要留痕：不然日志里只有失败，成功时无从判断端口和指纹是否就绪
                    SpiderDebug.log("lan", "TLS 接收已启动 port=%d pin=%s", port, identity == null ? "" : identity.fingerprint);
                    candidate = null;
                }
            } catch (Exception e) {
                lanError = e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage());
                SpiderDebug.log("lan", "TLS 接收未启动：%s", lanError);
            } finally {
                try {
                    if (candidate != null) candidate.stop();
                } finally {
                    synchronized (this) {
                        if (lanGeneration == generation) lanStarting = false;
                    }
                }
            }
        });
    }

    /**
     * 「没人再需要就收工」的条件停止：投屏、管理页面、播放服务全都不在了才真的拆内核。
     *
     * <p>只给 App 退出路径用（手机端 {@code HomeActivity.onDestroy}）。管理页面停止、
     * 投屏退出都不能走这里——它们的调用点已经把 stop() 去掉了，否则关个页面连带把
     * /file、/proxy 一起弄死（见 {@link #stopManage()}）。
     */
    public void stop() {
        Nano expected = nano;
        Task.execute(() -> {
            synchronized (this) {
                if (mesh != null) return;
                if (manage || service != null || nano != expected) return;
                stopNow();
            }
        });
    }

    public synchronized void shutdown() {
        manage = false;
        service = null;
        mesh = null;
        if (nano != null) nano.setMesh(null);
        stopNow();
        // 只有主进程公布端口；它退出后旧端口必须作废，否则下一次子进程会拿过期端口去连。
        if (isPublicProcess()) ServerPortStore.clear(App.get());
    }

    private void stopNow() {
        // 内核只该随进程退出释放：留一条日志，事后能分清「谁把它拆了」。
        SpiderDebug.log("server", "http core stopping port=%s manage=%s mesh=%s service=%s",
                String.valueOf(Proxy.getPort()), String.valueOf(manage), String.valueOf(mesh != null), String.valueOf(service != null));
        lanGeneration++;
        lanStarting = false;
        LanTlsServer previousLan = lan;
        lan = null;
        if (previousLan != null) previousLan.stop();
        if (nano != null) nano.stop();
        nano = null;
        if (routeRegistration != null) routeRegistration.close();
        routeRegistration = null;
    }
}
