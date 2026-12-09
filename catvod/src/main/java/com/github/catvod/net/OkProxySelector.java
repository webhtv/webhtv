package com.github.catvod.net;

import com.github.catvod.bean.Proxy;
import com.github.catvod.crawler.DebugEventLimiter;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.utils.Util;

import java.io.IOException;
import java.net.Authenticator;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import okhttp3.HttpUrl;

public class OkProxySelector extends ProxySelector {

    private static final long DEBUG_LOG_INTERVAL_MS = TimeUnit.SECONDS.toMillis(30);

    private final List<Proxy> proxy;
    private final ProxySelector system;
    private final DebugEventLimiter debugLogLimiter;
    private volatile int generation;

    public OkProxySelector() {
        proxy = new CopyOnWriteArrayList<>();
        system = ProxySelector.getDefault();
        debugLogLimiter = new DebugEventLimiter(64);
        Authenticator.setDefault(new ProxyAuthenticator(this));
    }

    public synchronized void addAll(List<Proxy> items) {
        if (items.isEmpty()) return;
        Authenticator.setDefault(new ProxyAuthenticator(this));
        items.forEach(Proxy::init);
        proxy.addAll(items);
        proxy.sort(null);
        if (SpiderDebug.isEnabled()) SpiderDebug.log("proxy", "selector add rules=%s total=%s", items.size(), proxy.size());
    }

    public synchronized void remove(String name) {
        int before = proxy.size();
        proxy.removeIf(item -> item.getName().equals(name));
        int removed = before - proxy.size();
        if (removed > 0) {
            generation++;
            if (SpiderDebug.isEnabled()) SpiderDebug.log("proxy", "selector remove name=%s removed=%s total=%s", name, removed, proxy.size());
        }
    }

    public synchronized void clear() {
        Authenticator.setDefault(null);
        proxy.clear();
        generation++;
        if (SpiderDebug.isEnabled()) SpiderDebug.log("proxy", "selector clear");
    }

    public List<Proxy> getProxy() {
        return proxy;
    }

    private List<java.net.Proxy> fallback(URI uri) {
        return system != null ? system.select(uri) : List.of(java.net.Proxy.NO_PROXY);
    }

    @Override
    public List<java.net.Proxy> select(URI uri) {
        String host = uri.getHost();
        return getProxies(uri, host, find(host), null);
    }

    Policy policy(HttpUrl url, Policy previous) {
        int currentGeneration = generation;
        String host = url.host();
        URI uri = url.uri();
        Match match = find(host);
        Proxy inherited = match == null && canInherit(host, previous, currentGeneration) ? previous.rule : null;
        Proxy rule = match == null ? inherited : match.rule();
        return new Policy(url, rule, getProxies(uri, host, match, inherited), this, currentGeneration);
    }

    private boolean canInherit(String host, Policy previous, int currentGeneration) {
        return previous != null && previous.rule != null && previous.generation == currentGeneration
                && proxy.contains(previous.rule) && !previous.rule.getProxies().isEmpty() && !isLoopback(host);
    }

    private boolean isLocal(String host) {
        return "127.0.0.1".equals(host) || "localhost".equalsIgnoreCase(host);
    }

    private boolean isLoopback(String host) {
        return isLocal(host) || host.endsWith(".localhost") || (host.startsWith("127.") && host.matches("127(?:\\.[0-9]{1,3}){3}"))
                || "::1".equals(host) || "0:0:0:0:0:0:0:1".equals(host);
    }

    private Match find(String host) {
        if (host == null || isLocal(host)) return null;
        for (Proxy item : proxy) {
            for (String rule : item.getHosts()) {
                if (matches(host, rule)) return new Match(item, rule);
            }
        }
        return null;
    }

    private List<java.net.Proxy> getProxies(URI uri, String host, Match match, Proxy inherited) {
        if (match != null) {
            Proxy item = match.rule();
            List<java.net.Proxy> selected = item.getProxies().isEmpty() ? fallback(uri, "empty-proxy") : item.getProxies();
            logSelection(uri, "hit", host, match.pattern(), item.getName(), selected.size());
            return selected;
        }
        if (inherited != null) {
            List<java.net.Proxy> selected = inherited.getProxies();
            logSelection(uri, "inherited", host, "", inherited.getName(), selected.size());
            return selected;
        }
        if (proxy.isEmpty()) return fallback(uri, "no-rule");
        if (host == null) return fallback(uri, "no-host");
        if (isLocal(host)) return fallback(uri, "local-target");
        return fallback(uri, "no-match");
    }

    private record Match(Proxy rule, String pattern) { }

    private List<java.net.Proxy> fallback(URI uri, String reason) {
        List<java.net.Proxy> selected = fallback(uri);
        logFallback(uri, reason, selected.size());
        return selected;
    }

    private boolean matches(String host, String rule) {
        return "*".equals(rule) || Util.containOrMatch(host, rule);
    }

    @Override
    public void connectFailed(URI uri, SocketAddress socketAddress, IOException e) {
        logConnectFailed(uri, socketAddress, e);
        if (system != null) system.connectFailed(uri, socketAddress, e);
    }

    private void logSelection(URI uri, String reason, String host, String rule, String name, int count) {
        if (!SpiderDebug.isEnabled()) return;
        DebugEventLimiter.Decision decision = acquire("select", reason, uri, null);
        if (!decision.allowed()) return;
        SpiderDebug.log("proxy", "select hit uri=%s host=%s ruleHash=%s nameHash=%s proxyCount=%s suppressed=%s", OkHttpLogPolicy.redactUri(uri), OkHttpLogPolicy.redactHost(host), OkHttpLogPolicy.redactHost(rule), OkHttpLogPolicy.redactHost(name), count, decision.suppressedCount());
    }

    private void logFallback(URI uri, String reason, int count) {
        if (!SpiderDebug.isEnabled()) return;
        DebugEventLimiter.Decision decision = acquire("fallback", reason, uri, null);
        if (!decision.allowed()) return;
        SpiderDebug.log("proxy", "select fallback reason=%s uri=%s proxyCount=%s suppressed=%s", reason, OkHttpLogPolicy.redactUri(uri), count, decision.suppressedCount());
    }

    private void logConnectFailed(URI uri, SocketAddress address, IOException error) {
        if (!SpiderDebug.isEnabled()) return;
        String addressType = address == null ? "none" : address.getClass().getSimpleName();
        DebugEventLimiter.Decision decision = acquire("failure", addressType, uri, error);
        if (!decision.allowed()) return;
        SpiderDebug.log("proxy", "connectFailed uri=%s addressType=%s error=%s suppressed=%s", OkHttpLogPolicy.redactUri(uri), addressType, OkHttpLogPolicy.errorChain(error), decision.suppressedCount());
    }

    private DebugEventLimiter.Decision acquire(String event, String detail, URI uri, Throwable error) {
        String scheme = uri == null || uri.getScheme() == null ? "" : uri.getScheme();
        String host = uri == null || uri.getHost() == null ? "" : uri.getHost();
        String errorType = error == null ? "" : error.getClass().getName();
        String key = event + '|' + detail + '|' + scheme + '|' + host + '|' + errorType;
        long nowMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime());
        return debugLogLimiter.acquire(key, nowMs, DEBUG_LOG_INTERVAL_MS);
    }

    static final class Policy extends ProxySelector {

        private final Proxy rule;
        private final List<java.net.Proxy> proxies;
        private final OkProxySelector selector;
        private final int generation;
        private final String scheme;
        private final String host;
        private final int port;

        private Policy(HttpUrl url, Proxy rule, List<java.net.Proxy> proxies, OkProxySelector selector, int generation) {
            this.scheme = url.scheme();
            this.host = url.host();
            this.port = url.port();
            this.rule = rule;
            this.proxies = List.copyOf(proxies);
            this.selector = selector;
            this.generation = generation;
        }

        Proxy rule() {
            return rule;
        }

        @Override
        public List<java.net.Proxy> select(URI uri) {
            return proxies;
        }

        @Override
        public void connectFailed(URI uri, SocketAddress socketAddress, IOException e) {
            selector.connectFailed(uri, socketAddress, e);
        }

        @Override
        public boolean equals(Object object) {
            if (!(object instanceof Policy other)) return false;
            return rule == other.rule && selector == other.selector && generation == other.generation && port == other.port && scheme.equals(other.scheme) && host.equals(other.host) && proxies.equals(other.proxies);
        }

        @Override
        public int hashCode() {
            return Objects.hash(System.identityHashCode(rule), System.identityHashCode(selector), generation, scheme, host, port, proxies);
        }
    }
}
