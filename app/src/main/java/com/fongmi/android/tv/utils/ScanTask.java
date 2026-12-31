package com.fongmi.android.tv.utils;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.bean.Device;
import com.fongmi.android.tv.server.Server;
import com.github.catvod.net.OkHttp;
import com.github.catvod.Proxy;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Response;

public class ScanTask {

    private static final int PORT_START = 9978;
    private static final int PORT_END = 9998;
    private static final int PARALLELISM = 64;

    private final CopyOnWriteArrayList<Future<?>> future;
    private final ExecutorService executor;
    private final OkHttpClient client;
    private Listener listener;
    private volatile boolean stopped;

    public ScanTask(Listener listener) {
        this.client = OkHttp.client(500);
        this.executor = Executors.newFixedThreadPool(PARALLELISM);
        this.future = new CopyOnWriteArrayList<>();
        this.listener = listener;
    }

    public void start() {
        if (stopped) return;
        Server.get().start();
        Task.execute(() -> {
            if (stopped) return;
            scanInternal();
        });
    }

    /**
     * 只扫同网设备，不顺手把本机服务拉起来。
     *
     * <p>「局域网控制授权 · 发起配对」用这一条：本机是发起方，自己开不开接收与这次配对无关，
     * 开接收是用户的显式动作（开关），不能因为点了一次「发起配对」被悄悄打开。
     */
    public void startScanOnly() {
        if (stopped) return;
        Task.execute(() -> {
            if (stopped) return;
            scanInternal();
        });
    }

    private void scanInternal() {
        List<String> localIps = getLocalIps();
        List<String> localUrls = getLocalUrls(localIps);
        List<Device> devices = Device.getAll().stream().filter(device -> device.isApp() && !Device.get().equals(device)).toList();
        List<String> bases = getBase(localIps);
        List<String> urls = new ArrayList<>(getUrl(bases, PORT_START));
        run(devices, urls, true, localUrls);
        run(List.of(), getUrl(bases, PORT_START + 1, PORT_END), false, localUrls);
    }

    public void start(String url) {
        if (stopped) return;
        Server.get().start();
        Task.execute(() -> { if (!stopped) submit(url, null, null, getLocalUrls(getLocalIps())); });
    }

    public void stop() {
        stopped = true;
        listener = null;
        OkHttp.cancel(client, "scan");
        future.forEach(f -> f.cancel(true));
        future.clear();
        executor.shutdownNow();
    }

    private void run(List<Device> devices, List<String> urls, boolean notifyFinish, List<String> localUrls) {
        AtomicInteger count = new AtomicInteger(devices.size() + urls.size());
        if (notifyFinish && count.get() == 0) finish();
        for (Device device : devices) submit(device.getIp(), device, notifyFinish ? count : null, localUrls);
        for (String url : urls) submit(url, null, notifyFinish ? count : null, localUrls);
    }

    private void submit(String url, Device source, AtomicInteger count, List<String> localUrls) {
        if (stopped || executor.isShutdown() || executor.isTerminated()) {
            if (count != null && count.decrementAndGet() == 0) finish();
            return;
        }
        try {
            future.add(executor.submit(() -> {
                try {
                    if (!stopped) findDevice(url, source, localUrls);
                } finally {
                    if (count != null && count.decrementAndGet() == 0) finish();
                }
            }));
        } catch (RejectedExecutionException ignored) {
            if (count != null && count.decrementAndGet() == 0) finish();
        }
    }

    private List<String> getBase(List<String> ips) {
        return ips.stream().map(ip -> "http://" + ip.substring(0, ip.lastIndexOf(".") + 1)).distinct().toList();
    }

    private List<String> getLocalUrls(List<String> ips) {
        return ips.stream().map(ip -> "http://" + ip + ":" + Proxy.getPort()).toList();
    }

    private List<String> getUrl(List<String> bases, int port) {
        return bases.stream().flatMap(base -> IntStream.range(1, 256).mapToObj(i -> base + i + ":" + port)).distinct().toList();
    }

    private List<String> getUrl(List<String> bases, int startPort, int endPort) {
        return IntStream.rangeClosed(startPort, endPort).boxed().flatMap(port -> getUrl(bases, port).stream()).distinct().toList();
    }

    private List<String> getLocalIps() {
        LinkedHashSet<String> ips = new LinkedHashSet<>();
        try {
            for (var en = NetworkInterface.getNetworkInterfaces(); en.hasMoreElements(); ) {
                NetworkInterface nif = en.nextElement();
                if (!nif.isUp() || nif.isLoopback()) continue;
                for (var addresses = nif.getInetAddresses(); addresses.hasMoreElements(); ) {
                    InetAddress addr = addresses.nextElement();
                    if (!addr.isLoopbackAddress() && addr instanceof Inet4Address) ips.add(addr.getHostAddress());
                }
            }
        } catch (Exception ignored) {
        }
        return new ArrayList<>(ips);
    }

    private boolean isLocal(String url, List<String> localUrls) {
        return localUrls.contains(url) || url.equals(Server.get().getAddress(true));
    }

    /**
     * /device 响应里带着对方自己上报的地址，端口才是它真正在监听的那个。
     * <p>
     * 同一台机器上可能有多个进程各起一套本地服务（如后台常驻的 Manage/Remote 进程与前台进程），
     * 端口从 9978 起被占就顺延：先起的占 9978，后起的只能 9979。扫描是按端口逐个试的，
     * 命中 9978 就把 9978 存成设备地址，可该进程若没有可用的接收端，手机按 9978 + 1000 去握手
     * 就永远失败，而真正能接收的那个实例在 9979 上一条日志都收不到。
     * 因此以响应自报的地址为准，只接受与扫描地址同主机、端口在允许段内、根路径的地址；
     * 其余一律回退到扫描地址，保持原有行为。
     */
    private static String reportedAddress(String scanned, String value) {
        HttpUrl legacy = HttpUrl.parse(scanned);
        HttpUrl reported = value == null ? null : HttpUrl.parse(value);
        if (legacy == null || reported == null) return scanned;
        if (!"http".equals(reported.scheme()) || !reported.host().equals(legacy.host())) return scanned;
        if (reported.port() < PORT_START || reported.port() > PORT_END) return scanned;
        if (!"/".equals(reported.encodedPath()) || reported.query() != null) return scanned;
        return "http://" + reported.host() + ":" + reported.port();
    }

    private void findDevice(String url, Device source, List<String> localUrls) {
        if (isLocal(url, localUrls)) return;
        try (Response res = OkHttp.newCall(client, url.concat("/device"), "scan").execute()) {
            if (!res.isSuccessful() || res.body() == null) throw new IllegalStateException();
            Device device = Device.objectFrom(res.body().string());
            if (device != null) device.setIp(reportedAddress(url, device.getIp()));
            if (source != null && (device == null || !source.equals(device))) lost(source);
            if (Device.get().equals(device)) return;
            if (device != null) App.post(() -> {
                if (listener != null) listener.onFind(device.save());
            });
        } catch (Exception ignored) {
            if (source != null) lost(source);
        }
    }

    private void lost(Device device) {
        Device.delete(device);
        App.post(() -> {
            if (listener != null) listener.onLost(device);
        });
    }

    private void finish() {
        App.post(() -> {
            if (listener != null) listener.onFinish();
        });
    }

    public interface Listener {

        void onFind(Device device);

        default void onLost(Device device) {
        }

        default void onFinish() {
        }
    }
}
