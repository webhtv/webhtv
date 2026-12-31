package com.fongmi.android.tv.server;

import com.fongmi.android.tv.server.LanActionGate.Verdict;
import com.github.catvod.crawler.SpiderDebug;

import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

import fi.iki.elonen.NanoHTTPD.IHTTPSession;
import fi.iki.elonen.NanoHTTPD.Response;

/**
 * 局域网控制授权的统一入口。
 *
 * <p>{@code /action} 由 {@link com.fongmi.android.tv.server.process.Action} 做动作级判定；其它能读本机数据、
 * 能改本机状态的通路（文件列表/上传/删除、消息与嗅探、中转设置、PC 管理端）都先过这里做设备级判定。
 *
 * <p>判据与配对完全一致，与动作类别无关、明文与 HTTPS 共用：已配对设备（凭据匹配，或来源地址是配对时
 * 记下的地址）与本机回环放行，其余一律拒绝。设备身份只来自配对，不用局域网「发现」。
 */
public final class LanAccess {

    /** 本机网卡地址集合的缓存时长：热点、切网、VPN 会换地址，过期重算。 */
    private static final long OWN_ADDRESS_TTL_MS = 30_000L;

    /** 取不到网卡地址时缩短重试间隔，别让刚开机/刚切网的几分钟一直认不出本机。 */
    private static final long OWN_ADDRESS_RETRY_MS = 5_000L;

    private static volatile Set<String> ownAddresses = Collections.emptySet();
    private static volatile long ownAddressesAt = 0L;

    private LanAccess() {
    }

    /**
     * 本机自己发起的请求。
     *
     * <p>本机读自己的配置、字幕、备份、代理，来源地址是回环；手机/电视自己访问自己时也常写成
     * {@code http://192.168.x.x:<port>/...}，来源就是本机网卡地址，同样不算「网络上的其它设备」。
     */
    public static boolean isLocalOrigin(String address) {
        if (isLoopback(address)) return true;
        String normalized = normalize(address);
        return !normalized.isEmpty() && ownAddresses().contains(normalized);
    }

    /** 设备级结论；{@code null} 表示放行。 */
    public static Verdict check(IHTTPSession session) {
        // 本机先放行：本机读自己的配置、字幕、备份可能走 127.0.0.1，也可能走本机的 192.168.x.x，
        // 这些来源在设备上只可能是本机自己，不需要配对，也不受接收开关影响。
        String address = session.getRemoteIpAddress();
        if (isLocalOrigin(address)) return null;
        // 免授权开关开着：本机之外照样放行，不看是否配对、也不要求带凭据。
        if (com.fongmi.android.tv.setting.Setting.isLanFreeAccess()) return null;
        LanPairingController controller = LanPeers.get();
        if (!controller.isEnabled()) return LanActionGate.decide(LanPeerAuthorization.Decision.DISABLED);
        String device = LanActionGate.header(session.getHeaders(), LanActionGate.HEADER_DEVICE);
        String credential = LanActionGate.header(session.getHeaders(), LanActionGate.HEADER_CREDENTIAL);
        LanPeerAuthorization.Decision paired = controller.authorizeDevice(device, credential);
        if (paired == LanPeerAuthorization.Decision.ALLOW) {
            LanPeerStore.putName(device, LanActionGate.deviceName(session.getHeaders()));
            LanPeerStore.putAddress(device, address);
            return null;
        }
        if (!pairedDeviceAt(address).isEmpty()) return null;
        return LanActionGate.decide(paired);
    }

    /** 不通过时直接返回 403 响应，通过返回 {@code null}。 */
    public static Response deny(IHTTPSession session) {
        Verdict verdict = check(session);
        if (verdict == null) return null;
        SpiderDebug.log("lan-access", "denied:%s from=%s path=%s", verdict.message(),
                session.getRemoteIpAddress(), session.getUri());
        Response.Status status = Response.Status.lookup(verdict.status());
        return Nano.error(status == null ? Response.Status.FORBIDDEN : status, "LAN action denied: " + verdict.message());
    }

    /** 来源地址对应的已配对设备 uuid，认不出返回空串。 */
    public static String pairedDeviceAt(String address) {
        if (address == null || address.isEmpty()) return "";
        return LanPeerStore.pairedDeviceAt(address);
    }

    public static boolean isLoopback(String address) {
        String value = normalize(address);
        if (value.isEmpty()) return false;
        return "127.0.0.1".equals(value) || "::1".equals(value) || "0:0:0:0:0:0:0:1".equals(value)
                || value.startsWith("127.") || "localhost".equals(value);
    }

    /** 去空白、去 IPv6 的 {@code %wlan0} 作用域、去方括号，统一小写比较。 */
    private static String normalize(String address) {
        if (address == null) return "";
        String value = address.trim();
        int zone = value.indexOf('%');
        if (zone >= 0) value = value.substring(0, zone);
        if (value.length() > 1 && value.startsWith("[") && value.endsWith("]"))
            value = value.substring(1, value.length() - 1);
        return value.toLowerCase(Locale.ROOT);
    }

    private static Set<String> ownAddresses() {
        long now = System.currentTimeMillis();
        Set<String> cached = ownAddresses;
        if (fresh(cached, now)) return cached;
        synchronized (LanAccess.class) {
            cached = ownAddresses;
            now = System.currentTimeMillis();
            if (fresh(cached, now)) return cached;
            Set<String> collected = collectOwnAddresses();
            ownAddresses = collected;
            ownAddressesAt = now;
            return collected;
        }
    }

    private static boolean fresh(Set<String> cached, long now) {
        if (ownAddressesAt == 0L) return false;
        long ttl = cached.isEmpty() ? OWN_ADDRESS_RETRY_MS : OWN_ADDRESS_TTL_MS;
        return now - ownAddressesAt < ttl;
    }

    /** 遍历本机上所有非回环、已启用的网卡地址（含 IPv6 链路本地地址），取不到就返回空集合。 */
    private static Set<String> collectOwnAddresses() {
        Set<String> out = new HashSet<>();
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            if (interfaces == null) return out;
            for (NetworkInterface item : Collections.list(interfaces)) {
                if (item == null || !item.isUp() || item.isLoopback()) continue;
                for (InetAddress inet : Collections.list(item.getInetAddresses())) {
                    if (inet == null) continue;
                    String value = normalize(inet.getHostAddress());
                    if (!value.isEmpty()) out.add(value);
                }
            }
        } catch (Exception e) {
            SpiderDebug.log("lan-access", "own addresses unavailable: %s", e.getMessage());
        }
        return out;
    }
}
