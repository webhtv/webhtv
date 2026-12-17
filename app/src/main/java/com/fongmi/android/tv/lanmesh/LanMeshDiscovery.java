package com.fongmi.android.tv.lanmesh;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.ext.SdkExtensions;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CountDownLatch;

/** Provides bounded LAN proposals. Discovery data never authenticates a paired peer. */
public final class LanMeshDiscovery implements AutoCloseable {
    public static final String SERVICE_TYPE = "_webhtv-mesh._tcp.";
    public static final int UDP_PORT = 39978;
    public static final int MAX_PACKET_BYTES = 160;
    private static final int PACKET_BYTES = 4 + 1 + 8 + 8 + 2 + 8 + 8;
    private static final int MAX_PEERS = 64;
    private static final int MAX_DISCOVERY_SOURCES = 64;
    private static final long PEER_TTL_MILLIS = 150_000L;
    private static final long RESOLUTION_TIMEOUT_SECONDS = 10L;
    private static final long ANNOUNCEMENT_PERIOD_SECONDS = 45L;
    private static final long DEBOUNCE_MILLIS = 400L;
    private static final byte[] MAGIC = {'W', 'H', 'T', 'M'};
    private static final InetAddress MULTICAST_GROUP = addressUnchecked("239.255.77.77");

    public interface Listener {
        void found(String host, int port);
        default void lost(String host, int port) {}
    }

    public static final class Beacon {
        public final String groupId;
        public final String actorHash;
        public final int port;
        public final long sequence;
        public Beacon(String groupId, String actorHash, int port, long sequence) {
            this.groupId = groupId; this.actorHash = actorHash; this.port = port; this.sequence = sequence;
        }
        @Override public boolean equals(Object other) {
            if (!(other instanceof Beacon)) return false;
            Beacon that = (Beacon) other;
            return port == that.port && sequence == that.sequence && groupId.equals(that.groupId) && actorHash.equals(that.actorHash);
        }
        @Override public int hashCode() { return groupId.hashCode() * 31 + actorHash.hashCode() + port + (int) sequence; }
    }

    static final class Txt {
        final Map<String, String> values;
        final int encodedLength;
        Txt(Map<String, String> values, int encodedLength) { this.values = values; this.encodedLength = encodedLength; }
    }

    interface Callback {
        void onFound(String serviceName, String serviceType);
        void onLost(String serviceName);
        void onError();
    }
    interface ResolveCallback {
        void onResolved(String host, int port, Map<String, String> attributes);
        void onLost();
        void onFailed();
    }
    interface RegistrationCallback {
        void onSuccess();
        void onFailed();
    }
    interface PacketCallback {
        void onPacket(byte[] packet, String sourceHost);
        void onNetworkChanged();
    }
    interface Port {
        boolean modernApi();
        void acquire();
        void release();
        void register(String type, String name, int port, Map<String, String> attributes, RegistrationCallback callback);
        void updateRegistration(String type, String name, int port, Map<String, String> attributes, RegistrationCallback callback);
        void discover(String type, Callback callback);
        void resolve(String serviceName, ResolveCallback callback);
        void watch(String serviceName, ResolveCallback callback);
        void unwatch(String serviceName);
        void stop();
        void startUdp(PacketCallback callback) throws Exception;
        void refreshUdp();
        void sendUdp(byte[] packet);
        void closeUdp();
    }

    private final Object lock = new Object();
    private final CountDownLatch cleanupComplete = new CountDownLatch(1);
    private final Port port;
    private final byte[] groupSecret;
    private final String groupId;
    private final String actorHash;
    private final String serviceName;
    private final int httpPort;
    private final Listener listener;
    private volatile Thread workerThread;
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(() -> { workerThread = Thread.currentThread(); r.run(); }, "lan-mesh-discovery");
        thread.setDaemon(true); return thread;
    });
    private final Map<String, Proposal> proposals = new LinkedHashMap<>();
    private final Map<String, String> sourceEndpoints = new HashMap<>();
    private final Map<String, Long> sourceExpiry = new HashMap<>();
    private final ArrayDeque<String> pendingResolution = new ArrayDeque<>();
    private final Set<String> queuedOrWatching = new HashSet<>();
    private volatile boolean closed;
    private boolean started;
    private boolean cleaned;
    private boolean resolving;
    private LegacyResolution inFlightResolution;
    private int epoch;
    private long sequence;
    private ScheduledFuture<?> announcementTask;
    private ScheduledFuture<?> retryTask;
    private ScheduledFuture<?> sweepTask;
    private ScheduledFuture<?> debounceTask;

    public LanMeshDiscovery(Context context, byte[] groupSecret, String actorId, String deviceName, int httpPort, Listener listener) {
        this(new AndroidPort(context), groupSecret, actorId, deviceName, httpPort, listener);
    }

    LanMeshDiscovery(Port port, byte[] groupSecret, String actorId, String deviceName, int httpPort, Listener listener) {
        if (port == null || groupSecret == null || groupSecret.length != LanMeshCrypto.SECRET_BYTES)
            throw new IllegalArgumentException("Invalid LAN mesh discovery configuration");
        if (actorId == null || actorId.trim().isEmpty() || actorId.length() > 128 || httpPort <= 0 || httpPort > 65535 || listener == null)
            throw new IllegalArgumentException("Invalid LAN mesh discovery configuration");
        try {
            this.groupSecret = groupSecret.clone();
            this.groupId = LanMeshCrypto.deriveGroupId(groupSecret);
            this.actorHash = hex(Arrays.copyOf(LanMeshCrypto.sha256(actorId.getBytes(StandardCharsets.UTF_8)), 8));
        } catch (GeneralSecurityException error) {
            throw new IllegalArgumentException("Invalid LAN mesh discovery configuration", error);
        }
        this.port = port;
        this.httpPort = httpPort;
        this.listener = listener;
        this.serviceName = "WebHTV-Mesh-" + actorHash;
    }

    public void start() {
        final int token;
        synchronized (lock) {
            if (closed || started) return;
            started = true; token = epoch;
        }
        submit(token, () -> startInternal(token));
    }

    public void updateSequence(long next) {
        if (next < 0) return;
        synchronized (lock) {
            if (closed || sequence == next) return;
            sequence = next;
            if (!started) return;
            if (debounceTask != null) debounceTask.cancel(false);
            int token = epoch;
            debounceTask = worker.schedule(() -> {
                if (!valid(token)) return;
                Txt txt = buildTxt(groupId, actorHash, sequence);
                port.updateRegistration(SERVICE_TYPE, serviceName, httpPort, txt.values, new RegistrationCallback() {
                    @Override public void onSuccess() {}
                    @Override public void onFailed() { submit(token, () -> scheduleRetry(token)); }
                });
                announce(token);
            }, DEBOUNCE_MILLIS, TimeUnit.MILLISECONDS);
        }
    }

    @Override public void close() {
        boolean alreadyClosed;
        synchronized (lock) {
            alreadyClosed = closed;
            if (!closed) {
                closed = true; epoch++;
                cancelTasks();
            }
        }
        if (alreadyClosed) {
            if (Thread.currentThread() != workerThread) awaitCleanup();
            return;
        }
        if (Thread.currentThread() == workerThread) {
            clearWorkerState();
            cleanupPortOnce();
            worker.shutdown();
            return;
        }
        java.util.concurrent.Future<?> cleanup;
        try {
            cleanup = worker.submit(() -> { clearWorkerState(); cleanupPortOnce(); });
            worker.shutdown();
        } catch (java.util.concurrent.RejectedExecutionException rejected) {
            worker.shutdownNow();
            boolean interrupted = false;
            while (!worker.isTerminated()) {
                try { worker.awaitTermination(1, TimeUnit.DAYS); }
                catch (InterruptedException ignored) { interrupted = true; }
            }
            clearWorkerState(); cleanupPortOnce();
            if (interrupted) Thread.currentThread().interrupt();
            return;
        }
        boolean interrupted = false;
        while (true) {
            try { cleanup.get(); break; }
            catch (InterruptedException ignored) { interrupted = true; }
            catch (java.util.concurrent.ExecutionException ignored) { break; }
        }
        if (interrupted) Thread.currentThread().interrupt();
    }

    private void awaitCleanup() {
        boolean interrupted = false;
        while (true) {
            try { cleanupComplete.await(); break; }
            catch (InterruptedException ignored) { interrupted = true; }
        }
        if (interrupted) Thread.currentThread().interrupt();
    }

    private void clearWorkerState() {
        if (inFlightResolution != null && inFlightResolution.timeout != null) inFlightResolution.timeout.cancel(false);
        proposals.clear(); sourceEndpoints.clear(); sourceExpiry.clear();
        pendingResolution.clear(); queuedOrWatching.clear(); resolving = false; inFlightResolution = null;
    }

    void awaitIdleForTest() throws InterruptedException {
        if (closed) return;
        try { worker.submit(() -> {}).get(2, TimeUnit.SECONDS); }
        catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException | java.util.concurrent.RejectedExecutionException ignored) {}
    }

    void expireResolutionForTest() throws Exception {
        java.util.concurrent.Future<?> task = worker.submit(() -> {
            LegacyResolution active = inFlightResolution;
            if (active != null) resolutionTimedOut(active);
        });
        task.get(2, TimeUnit.SECONDS);
    }

    private void startInternal(int token) {
        if (!valid(token)) return;
        try {
            port.acquire();
            port.startUdp(new PacketCallback() {
                @Override public void onPacket(byte[] packet, String source) {
                    submit(token, () -> acceptPacket(packet, source, token));
                }
                @Override public void onNetworkChanged() {
                    submit(token, () -> { port.refreshUdp(); announce(token); });
                }
            });
            Txt txt = buildTxt(groupId, actorHash, sequence);
            port.register(SERVICE_TYPE, serviceName, httpPort, txt.values, new RegistrationCallback() {
                @Override public void onSuccess() {}
                @Override public void onFailed() { submit(token, () -> scheduleRetry(token)); }
            });
            port.discover(SERVICE_TYPE, new Callback() {
                @Override public void onFound(String name, String type) { submit(token, () -> serviceFound(name, type, token)); }
                @Override public void onLost(String name) { submit(token, () -> serviceLost(name, token)); }
                @Override public void onError() { submit(token, () -> scheduleRetry(token)); }
            });
            announce(token);
            announcementTask = worker.scheduleAtFixedRate(() -> announce(token), ANNOUNCEMENT_PERIOD_SECONDS, ANNOUNCEMENT_PERIOD_SECONDS, TimeUnit.SECONDS);
            sweepTask = worker.scheduleAtFixedRate(() -> expirePeers(token), 60, 60, TimeUnit.SECONDS);
        } catch (Exception ignored) {
            failAndCleanup(token);
        }
    }

    private void serviceFound(String name, String type, int token) {
        if (!valid(token) || !SERVICE_TYPE.equals(type) || name == null || name.length() > 128 || queuedOrWatching.contains(name)) return;
        if (queuedOrWatching.size() >= MAX_PEERS) return;
        queuedOrWatching.add(name);
        if (port.modernApi()) {
            try { port.watch(name, resolution(name, token, null)); }
            catch (RuntimeException ignored) { modernWatchFailed(name, token); }
        } else {
            pendingResolution.addLast(name); resolveNext(token);
        }
    }

    private ResolveCallback resolution(String name, int token, LegacyResolution request) {
        boolean modern = port.modernApi();
        return new ResolveCallback() {
            @Override public void onResolved(String host, int remotePort, Map<String, String> attributes) {
                submit(token, () -> {
                    if (!valid(token) || !queuedOrWatching.contains(name)) return;
                    if (modern) { acceptService(name, host, remotePort, attributes, token); return; }
                    if (!finishLegacyResolution(request)) return;
                    acceptService(name, host, remotePort, attributes, token);
                    queuedOrWatching.remove(name);
                    resolveNext(token);
                });
            }
            @Override public void onLost() { submit(token, () -> {
                if (modern) { queuedOrWatching.remove(name); serviceLost(name, token); return; }
                if (finishLegacyResolution(request)) { serviceLost(name, token); resolveNext(token); }
            }); }
            @Override public void onFailed() { submit(token, () -> {
                if (modern) modernWatchFailed(name, token);
                else if (finishLegacyResolution(request)) { queuedOrWatching.remove(name); resolveNext(token); }
            }); }
        };
    }

    private void modernWatchFailed(String name, int token) {
        if (!valid(token) || !queuedOrWatching.remove(name)) return;
        port.unwatch(name);
        scheduleRetry(token);
    }

    private boolean finishLegacyResolution(LegacyResolution request) {
        if (request == null || inFlightResolution != request || request.epoch != epoch || closed) return false;
        if (request.timeout != null) request.timeout.cancel(false);
        inFlightResolution = null; resolving = false;
        return true;
    }

    private void resolutionTimedOut(LegacyResolution request) {
        if (!finishLegacyResolution(request)) return;
        queuedOrWatching.remove(request.serviceName);
        resolveNext(request.epoch);
    }

    private void resolveNext(int token) {
        if (!valid(token) || resolving) return;
        String name;
        do {
            if (pendingResolution.isEmpty()) return;
            name = pendingResolution.removeFirst();
        } while (!queuedOrWatching.contains(name));
        LegacyResolution request = new LegacyResolution(name, token);
        inFlightResolution = request; resolving = true;
        request.timeout = worker.schedule(() -> resolutionTimedOut(request), RESOLUTION_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        try { port.resolve(name, resolution(name, token, request)); }
        catch (RuntimeException ignored) { if (finishLegacyResolution(request)) { queuedOrWatching.remove(name); resolveNext(token); } }
    }

    private void acceptService(String name, String host, int remotePort, Map<String, String> attributes, int token) {
        if (!valid(token) || remotePort <= 0 || remotePort > 65535 || attributes == null) return;
        if (!validAttributes(attributes, groupId, actorHash)) return;
        String endpoint = normalizeReachable(host);
        if (endpoint == null) return;
        addProposal("mdns:" + name, endpoint, remotePort, token);
    }

    private void acceptPacket(byte[] packet, String source, int token) {
        if (!valid(token)) return;
        Beacon beacon = decodeBeacon(groupSecret, groupId, source, packet);
        if (beacon == null || actorHash.equals(beacon.actorHash)) return;
        String host = normalizeReachable(source);
        if (host == null) return;
        addProposal("udp:" + beacon.actorHash + ":" + host + ":" + beacon.port, host, beacon.port, token);
    }

    private void addProposal(String source, String host, int remotePort, int token) {
        String endpoint = endpointKey(host, remotePort);
        String previous = sourceEndpoints.get(source);
        if (previous != null && !previous.equals(endpoint)) {
            removeSource(source, previous, token);
            if (!valid(token)) return;
        }
        if (!sourceEndpoints.containsKey(source) && sourceEndpoints.size() >= MAX_DISCOVERY_SOURCES) {
            String oldest = null; long oldestExpiry = Long.MAX_VALUE;
            for (Map.Entry<String, Long> candidate : sourceExpiry.entrySet()) {
                if (candidate.getValue() < oldestExpiry) { oldest = candidate.getKey(); oldestExpiry = candidate.getValue(); }
            }
            if (oldest == null && !sourceEndpoints.isEmpty()) oldest = sourceEndpoints.keySet().iterator().next();
            if (oldest != null) {
                String oldEndpoint = sourceEndpoints.get(oldest);
                if (oldEndpoint != null) removeSource(oldest, oldEndpoint, token);
                if (!valid(token)) return;
            }
        }
        sourceEndpoints.put(source, endpoint);
        sourceExpiry.put(source, System.currentTimeMillis() + PEER_TTL_MILLIS);
        Proposal proposal = proposals.get(endpoint);
        if (proposal == null) {
            if (proposals.size() >= MAX_PEERS) {
                String oldest = proposals.keySet().iterator().next();
                removeProposal(oldest, token);
            }
            proposal = new Proposal(host, remotePort); proposals.put(endpoint, proposal);
            notifyFound(host, remotePort, token);
            if (!valid(token)) return;
        }
        proposal.sources.add(source);
    }

    private void serviceLost(String name, int token) {
        queuedOrWatching.remove(name); pendingResolution.remove(name);
        boolean freedResolution = false;
        if (!port.modernApi() && inFlightResolution != null && inFlightResolution.serviceName.equals(name))
            freedResolution = finishLegacyResolution(inFlightResolution);
        if (port.modernApi()) port.unwatch(name);
        String source = "mdns:" + name; String endpoint = sourceEndpoints.get(source);
        if (endpoint != null) removeSource(source, endpoint, token);
        if (freedResolution) resolveNext(token);
    }

    private void removeSource(String source, String endpoint, int token) {
        sourceEndpoints.remove(source); sourceExpiry.remove(source);
        Proposal proposal = proposals.get(endpoint);
        if (proposal == null) return;
        proposal.sources.remove(source);
        if (proposal.sources.isEmpty()) removeProposal(endpoint, token);
    }

    private void removeProposal(String endpoint, int token) {
        Proposal removed = proposals.remove(endpoint);
        if (removed == null) return;
        for (String source : removed.sources) { sourceEndpoints.remove(source); sourceExpiry.remove(source); }
        notifyLost(removed.host, removed.port, token);
    }

    private void expirePeers(int token) {
        if (!valid(token)) return;
        long now = System.currentTimeMillis();
        List<String> expired = new ArrayList<>();
        for (Map.Entry<String, Long> item : sourceExpiry.entrySet()) if (item.getValue() <= now) expired.add(item.getKey());
        for (String source : expired) { String endpoint = sourceEndpoints.get(source); if (endpoint != null) removeSource(source, endpoint, token); }
    }

    private void announce(int token) {
        if (!valid(token)) return;
        try { port.sendUdp(encodeBeacon(groupSecret, new Beacon(groupId, actorHash, httpPort, sequence))); }
        catch (GeneralSecurityException ignored) {}
    }

    private void scheduleRetry(int token) {
        if (!valid(token) || retryTask != null && !retryTask.isDone()) return;
        retryTask = worker.schedule(() -> {
            if (!valid(token)) return;
            try {
                retryTask = null;
                queuedOrWatching.clear(); pendingResolution.clear(); resolving = false;
                port.register(SERVICE_TYPE, serviceName, httpPort, buildTxt(groupId, actorHash, sequence).values, new RegistrationCallback() {
                    @Override public void onSuccess() {}
                    @Override public void onFailed() { submit(token, () -> scheduleRetry(token)); }
                });
                port.discover(SERVICE_TYPE, new Callback() {
                    @Override public void onFound(String name, String type) { submit(token, () -> serviceFound(name, type, token)); }
                    @Override public void onLost(String name) { submit(token, () -> serviceLost(name, token)); }
                    @Override public void onError() { submit(token, () -> scheduleRetry(token)); }
                });
                announce(token);
            } catch (Exception ignored) { scheduleRetry(token); }
        }, 15, TimeUnit.SECONDS);
    }

    private void failAndCleanup(int token) {
        synchronized (lock) { if (epoch != token || closed) return; closed = true; epoch++; cancelTasks();
        }
        clearWorkerState(); cleanupPortOnce();
        worker.shutdownNow();
    }

    private void cleanupPortOnce() {
        synchronized (lock) { if (cleaned) { cleanupComplete.countDown(); return; } cleaned = true; }
        try {
            try { port.stop(); } catch (Exception ignored) {}
            try { port.closeUdp(); } catch (Exception ignored) {}
            try { port.release(); } catch (Exception ignored) {}
            Arrays.fill(groupSecret, (byte) 0);
        } finally {
            cleanupComplete.countDown();
        }
    }

    private void notifyFound(String host, int remotePort, int token) {
        synchronized (lock) {
            if (closed || epoch != token) return;
            try { listener.found(host, remotePort); } catch (RuntimeException ignored) {}
        }
    }
    private void notifyLost(String host, int remotePort, int token) {
        synchronized (lock) {
            if (closed || epoch != token) return;
            try { listener.lost(host, remotePort); } catch (RuntimeException ignored) {}
        }
    }
    private boolean valid(int token) { synchronized (lock) { return !closed && epoch == token; } }
    private void submit(int token, Runnable action) {
        if (!valid(token)) return;
        try { worker.execute(() -> { if (valid(token)) action.run(); }); }
        catch (java.util.concurrent.RejectedExecutionException ignored) {}
    }
    private void cancelTasks() {
        if (announcementTask != null) announcementTask.cancel(false);
        if (retryTask != null) retryTask.cancel(false);
        if (sweepTask != null) sweepTask.cancel(false);
        if (debounceTask != null) debounceTask.cancel(false);
    }

    static byte[] encodeBeacon(byte[] secret, Beacon beacon) throws GeneralSecurityException {
        if (secret == null || secret.length != LanMeshCrypto.SECRET_BYTES || beacon == null
                || !validHex(beacon.groupId, 16) || !validHex(beacon.actorHash, 16)
                || beacon.port <= 0 || beacon.port > 65535 || beacon.sequence < 0) throw new IllegalArgumentException("Invalid LAN mesh beacon");
        byte[] payload = ByteBuffer.allocate(PACKET_BYTES).put(MAGIC).put((byte) 1).put(unhex(beacon.groupId))
                .put(unhex(beacon.actorHash)).putShort((short) beacon.port).putLong(beacon.sequence).array();
        byte[] mac = LanMeshCrypto.hmacSha256(LanMeshCrypto.deriveBeaconKey(secret), Arrays.copyOf(payload, payload.length - 8));
        System.arraycopy(mac, 0, payload, payload.length - 8, 8);
        return payload;
    }

    static Beacon decodeBeacon(byte[] secret, String expectedGroup, String source, byte[] packet) {
        if (secret == null || secret.length != LanMeshCrypto.SECRET_BYTES || !validHex(expectedGroup, 16)
                || packet == null || packet.length != PACKET_BYTES || packet.length > MAX_PACKET_BYTES
                || normalizeReachable(source) == null) return null;
        try {
            ByteBuffer data = ByteBuffer.wrap(packet);
            for (byte b : MAGIC) if (data.get() != b) return null;
            if (data.get() != 1) return null;
            byte[] group = new byte[8], actor = new byte[8], suppliedMac = new byte[8];
            data.get(group); data.get(actor);
            int remotePort = data.getShort() & 0xffff; long sequence = data.getLong();
            data.get(suppliedMac);
            if (remotePort == 0 || sequence < 0 || !LanMeshCrypto.constantTimeEquals(group, unhex(expectedGroup))) return null;
            byte[] calculated = LanMeshCrypto.hmacSha256(LanMeshCrypto.deriveBeaconKey(secret), Arrays.copyOf(packet, packet.length - 8));
            if (!LanMeshCrypto.constantTimeEquals(suppliedMac, Arrays.copyOf(calculated, 8))) return null;
            return new Beacon(hex(group), hex(actor), remotePort, sequence);
        } catch (Exception ignored) { return null; }
    }

    static Txt buildTxt(String groupId, String actorHash, long sequence) {
        if (!validHex(groupId, 16) || !validHex(actorHash, 16) || sequence < 0) throw new IllegalArgumentException("Invalid discovery TXT");
        Map<String, String> values = new LinkedHashMap<>();
        values.put("v", "1"); values.put("g", groupId); values.put("a", actorHash); values.put("s", Long.toString(sequence));
        int length = 0;
        for (Map.Entry<String, String> item : values.entrySet()) {
            int size = (item.getKey() + "=" + item.getValue()).getBytes(StandardCharsets.UTF_8).length;
            if (size > 255) throw new IllegalArgumentException("Discovery TXT item too large");
            length += size + 1;
        }
        if (length > 255) throw new IllegalArgumentException("Discovery TXT record too large");
        return new Txt(Collections.unmodifiableMap(values), length);
    }

    private static boolean validAttributes(Map<String, String> attributes, String groupId, String ownActor) {
        if (attributes.size() != 4 || !"1".equals(attributes.get("v")) || !groupId.equals(attributes.get("g"))) return false;
        String actor = attributes.get("a"), seq = attributes.get("s");
        if (!validHex(actor, 16) || ownActor.equals(actor) || seq == null || !seq.matches("0|[1-9][0-9]{0,18}")) return false;
        try { return Long.parseLong(seq) >= 0; } catch (NumberFormatException ignored) { return false; }
    }

    private static String normalizeReachable(String host) {
        String value = LanMeshPeerStore.normalizeHost(host);
        if (value == null) return null;
        try {
            String address = value; int zone = address.indexOf('%'); if (zone >= 0) address = address.substring(0, zone);
            InetAddress parsed = InetAddress.getByName(address);
            return parsed.isAnyLocalAddress() || parsed.isLoopbackAddress() || parsed.isMulticastAddress() ? null : value;
        } catch (Exception ignored) { return null; }
    }

    private static String endpointKey(String host, int port) { return host.toLowerCase(java.util.Locale.ROOT) + "/" + port; }
    private static boolean validHex(String value, int length) { return value != null && value.length() == length && value.matches("[0-9a-fA-F]+"); }
    private static byte[] unhex(String value) {
        byte[] out = new byte[value.length() / 2];
        for (int i = 0; i < out.length; i++) out[i] = (byte) Integer.parseInt(value.substring(i * 2, i * 2 + 2), 16);
        return out;
    }
    private static String hex(byte[] value) {
        StringBuilder out = new StringBuilder(value.length * 2);
        for (byte b : value) out.append(String.format(java.util.Locale.ROOT, "%02x", b & 0xff));
        return out.toString();
    }
    private static InetAddress addressUnchecked(String value) {
        try { return InetAddress.getByName(value); } catch (Exception error) { throw new IllegalStateException(error); }
    }
    private static Map<String, String> textAttributes(NsdServiceInfo info) throws CharacterCodingException {
        Map<String, String> attributes = new HashMap<>();
        for (Map.Entry<String, byte[]> entry : info.getAttributes().entrySet()) {
            String value = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(entry.getValue())).toString();
            if (attributes.put(entry.getKey(), value) != null) throw new IllegalArgumentException("Duplicate TXT attribute");
        }
        return attributes;
    }

    private static final class Proposal {
        final String host; final int port; final Set<String> sources = new HashSet<>();
        Proposal(String host, int port) { this.host = host; this.port = port; }
    }

    private static final class LegacyResolution {
        final String serviceName;
        final int epoch;
        ScheduledFuture<?> timeout;
        LegacyResolution(String serviceName, int epoch) {
            this.serviceName = serviceName; this.epoch = epoch;
        }
    }

    private interface ModernNsdListener {
        void updated(NsdWatch watch, NsdServiceInfo serviceInfo);
        void lost(NsdWatch watch);
        void failed(NsdWatch watch);
        void unregistered(NsdWatch watch);
    }

    private static final class NsdWatch {
        volatile Object callback;
        volatile boolean active = true;
    }

    private static final class Api30Extensions {
        static boolean hasModernNsd() { return SdkExtensions.getExtensionVersion(33) >= 7; }
    }

    private static final class Api34Nsd {
        static void register(NsdManager manager, NsdServiceInfo service, java.util.concurrent.Executor executor,
                            NsdWatch watch, ModernNsdListener listener) {
            NsdManager.ServiceInfoCallback callback = new NsdManager.ServiceInfoCallback() {
                @Override public void onServiceUpdated(NsdServiceInfo updated) { listener.updated(watch, updated); }
                @Override public void onServiceLost() { listener.lost(watch); }
                @Override public void onServiceInfoCallbackRegistrationFailed(int error) { listener.failed(watch); }
                @Override public void onServiceInfoCallbackUnregistered() { listener.unregistered(watch); }
            };
            watch.callback = callback;
            manager.registerServiceInfoCallback(service, executor, callback);
        }

        static void unregister(NsdManager manager, NsdWatch watch) {
            Object callback = watch.callback;
            if (manager == null || callback == null) return;
            watch.active = false;
            manager.unregisterServiceInfoCallback((NsdManager.ServiceInfoCallback) callback);
        }

        static void stopResolution(NsdManager manager, NsdManager.ResolveListener listener) {
            manager.stopServiceResolution(listener);
        }
    }

    private static final class AndroidPort implements Port {
        private final Context context;
        private final NsdManager nsd;
        private final ConnectivityManager connectivity;
        private final ExecutorService nsdCallbacks = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "lan-mesh-nsd"); t.setDaemon(true); return t; });
        private final Map<String, NsdServiceInfo> services = new HashMap<>();
        private final Map<String, NsdWatch> watchers = new HashMap<>();
        private final Set<NsdManager.ResolveListener> resolvers = new HashSet<>();
        private final Map<String, UdpSocket> sockets = new HashMap<>();
        private WifiManager.MulticastLock multicastLock;
        private NsdManager.DiscoveryListener discovery;
        private NsdManager.RegistrationListener registration;
        private NsdServiceInfo pendingRegistration;
        private RegistrationCallback pendingRegistrationCallback;
        private PacketCallback packetCallback;
        private ConnectivityManager.NetworkCallback networkCallback;
        private boolean stopped;

        AndroidPort(Context context) {
            if (context == null) throw new IllegalArgumentException("Context is required");
            this.context = context.getApplicationContext();
            this.nsd = (NsdManager) this.context.getSystemService(Context.NSD_SERVICE);
            this.connectivity = (ConnectivityManager) this.context.getSystemService(Context.CONNECTIVITY_SERVICE);
        }

        @Override public boolean modernApi() {
            return Build.VERSION.SDK_INT >= 34 || Build.VERSION.SDK_INT >= 30 && Api30Extensions.hasModernNsd();
        }

        @Override public synchronized void acquire() {
            if (stopped) return;
            try {
                WifiManager wifi = (WifiManager) context.getSystemService(Context.WIFI_SERVICE);
                if (wifi != null) { multicastLock = wifi.createMulticastLock("webhtv-mesh-discovery"); multicastLock.setReferenceCounted(false); multicastLock.acquire(); }
            } catch (RuntimeException ignored) {}
        }

        @Override public synchronized void release() {
            if (multicastLock == null) return;
            try { if (multicastLock.isHeld()) multicastLock.release(); } catch (RuntimeException ignored) {}
            multicastLock = null;
        }

        @Override public synchronized void register(String type, String name, int port, Map<String, String> attributes, RegistrationCallback callback) {
            if (stopped || nsd == null) { callback.onFailed(); return; }
            queueRegistration(buildService(type, name, port, attributes), callback);
        }

        @Override public synchronized void updateRegistration(String type, String name, int port, Map<String, String> attributes, RegistrationCallback callback) {
            if (stopped || nsd == null) { callback.onFailed(); return; }
            queueRegistration(buildService(type, name, port, attributes), callback);
        }

        private NsdServiceInfo buildService(String type, String name, int port, Map<String, String> attributes) {
            NsdServiceInfo service = new NsdServiceInfo(); service.setServiceName(name); service.setServiceType(type); service.setPort(port);
            for (Map.Entry<String, String> item : attributes.entrySet()) service.setAttribute(item.getKey(), item.getValue());
            return service;
        }

        private void queueRegistration(NsdServiceInfo service, RegistrationCallback callback) {
            pendingRegistration = service; pendingRegistrationCallback = callback;
            if (registration != null) {
                try { nsd.unregisterService(registration); }
                catch (RuntimeException error) { pendingRegistration = null; pendingRegistrationCallback = null; callback.onFailed(); }
            } else registerPending();
        }

        private void registerPending() {
            if (stopped || nsd == null || pendingRegistration == null) return;
            NsdServiceInfo service = pendingRegistration; RegistrationCallback callback = pendingRegistrationCallback;
            pendingRegistration = null; pendingRegistrationCallback = null;
            NsdManager.RegistrationListener listener = new NsdManager.RegistrationListener() {
                @Override public void onServiceRegistered(NsdServiceInfo registered) { synchronized (AndroidPort.this) { if (registration == this) callback.onSuccess(); } }
                @Override public void onRegistrationFailed(NsdServiceInfo failed, int error) { synchronized (AndroidPort.this) { if (registration == this) registration = null; } callback.onFailed(); }
                @Override public void onServiceUnregistered(NsdServiceInfo unregistered) { synchronized (AndroidPort.this) { if (registration == this) registration = null; registerPending(); } }
                @Override public void onUnregistrationFailed(NsdServiceInfo failed, int error) { synchronized (AndroidPort.this) { if (registration == this) registration = null;
                    RegistrationCallback failure = pendingRegistrationCallback; pendingRegistration = null; pendingRegistrationCallback = null; if (failure != null) failure.onFailed(); } }
            };
            registration = listener;
            try { nsd.registerService(service, NsdManager.PROTOCOL_DNS_SD, listener); }
            catch (RuntimeException error) { registration = null; callback.onFailed(); }
        }

        @Override public synchronized void discover(String type, Callback callback) {
            if (stopped || nsd == null) { callback.onError(); return; }
            if (discovery != null) {
                try { nsd.stopServiceDiscovery(discovery); } catch (RuntimeException ignored) {}
                discovery = null;
            }
            for (Map.Entry<String, NsdWatch> entry : new ArrayList<>(watchers.entrySet())) unregisterWatch(entry.getKey(), entry.getValue());
            watchers.clear(); services.clear();
            discovery = new NsdManager.DiscoveryListener() {
                @Override public void onDiscoveryStarted(String startedType) {}
                @Override public void onServiceFound(NsdServiceInfo info) {
                    String name = info.getServiceName();
                    synchronized (AndroidPort.this) {
                        if (stopped || name == null || !services.containsKey(name) && services.size() >= MAX_PEERS) return;
                        services.put(name, info);
                    }
                    callback.onFound(name, info.getServiceType());
                }
                @Override public void onServiceLost(NsdServiceInfo info) {
                    String name = info.getServiceName(); synchronized (AndroidPort.this) { services.remove(name);
                        NsdWatch watcher = watchers.get(name); if (watcher != null) unregisterWatch(name, watcher); }
                    callback.onLost(name);
                }
                @Override public void onDiscoveryStopped(String stoppedType) {}
                @Override public void onStartDiscoveryFailed(String failedType, int error) { callback.onError(); }
                @Override public void onStopDiscoveryFailed(String stoppedType, int error) {}
            };
            try { nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, discovery); }
            catch (RuntimeException error) { callback.onError(); }
        }

        @Override public synchronized void resolve(String name, ResolveCallback callback) {
            NsdServiceInfo info = services.get(name); if (info == null || stopped) { callback.onFailed(); return; }
            if (resolvers.size() >= MAX_PEERS) { callback.onFailed(); return; }
            NsdManager.ResolveListener resolver = new NsdManager.ResolveListener() {
                @Override public void onResolveFailed(NsdServiceInfo failed, int error) {
                    synchronized (AndroidPort.this) { resolvers.remove(this); } callback.onFailed();
                }
                @Override public void onServiceResolved(NsdServiceInfo resolved) {
                    synchronized (AndroidPort.this) { resolvers.remove(this); }
                    try { callback.onResolved(resolved.getHost().getHostAddress(), resolved.getPort(), textAttributes(resolved)); }
                    catch (Exception ignored) { callback.onFailed(); }
                }
            };
            resolvers.add(resolver);
            try { nsd.resolveService(info, resolver); } catch (RuntimeException error) { resolvers.remove(resolver); callback.onFailed(); }
        }

        @Override public synchronized void watch(String name, ResolveCallback callback) {
            NsdServiceInfo info = services.get(name); if (info == null || stopped) { callback.onFailed(); return; }
            if (!modernApi()) { callback.onFailed(); return; }
            NsdWatch watcher = new NsdWatch(); watchers.put(name, watcher);
            try { Api34Nsd.register(nsd, info, nsdCallbacks, watcher, new ModernNsdListener() {
                @Override public void updated(NsdWatch current, NsdServiceInfo updated) {
                    if (!current.active) return;
                    try {
                        InetAddress host = updated.getHost();
                        if (host != null) callback.onResolved(host.getHostAddress(), updated.getPort(), textAttributes(updated));
                    } catch (Exception ignored) { callback.onFailed(); }
                }
                @Override public void lost(NsdWatch current) {
                    if (!removeWatch(name, current, true)) return;
                    callback.onLost();
                }
                @Override public void failed(NsdWatch current) {
                    if (!removeWatch(name, current, false)) return;
                    callback.onFailed();
                }
                @Override public void unregistered(NsdWatch current) { removeWatch(name, current, false); }
            }); }
            catch (RuntimeException error) { removeWatch(name, watcher, false); callback.onFailed(); }
        }

        @Override public synchronized void unwatch(String name) {
            NsdWatch watcher = watchers.get(name);
            if (watcher != null) unregisterWatch(name, watcher);
        }

        private synchronized void unregisterWatch(String name, NsdWatch watcher) {
            if (!removeWatch(name, watcher, true)) return;
        }

        private boolean removeWatch(String name, NsdWatch watcher, boolean unregister) {
            synchronized (this) {
                if (watchers.get(name) != watcher) { watcher.active = false; return false; }
                watchers.remove(name); watcher.active = false;
            }
            if (unregister && modernApi()) {
                try { Api34Nsd.unregister(nsd, watcher); } catch (RuntimeException ignored) {}
            }
            return true;
        }

        @Override public synchronized void stop() {
            if (stopped) return; stopped = true;
            if (discovery != null && nsd != null) { try { nsd.stopServiceDiscovery(discovery); } catch (RuntimeException ignored) {} discovery = null; }
            if (nsd != null) {
                for (Map.Entry<String, NsdWatch> entry : new ArrayList<>(watchers.entrySet())) unregisterWatch(entry.getKey(), entry.getValue());
                watchers.clear();
                if (Build.VERSION.SDK_INT >= 34) for (NsdManager.ResolveListener resolver : resolvers) try { Api34Nsd.stopResolution(nsd, resolver); } catch (RuntimeException ignored) {}
                resolvers.clear();
                if (registration != null) try { nsd.unregisterService(registration); } catch (RuntimeException ignored) {}
            }
            registration = null; pendingRegistration = null; pendingRegistrationCallback = null; services.clear();
            if (connectivity != null && networkCallback != null) { try { connectivity.unregisterNetworkCallback(networkCallback); } catch (RuntimeException ignored) {} networkCallback = null; }
            closeSockets();
            nsdCallbacks.shutdownNow();
        }

        @Override public void startUdp(PacketCallback callback) throws Exception {
            synchronized (this) { packetCallback = callback; stopped = false; }
            if (connectivity != null) {
                NetworkRequest request = new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                        .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET).build();
                networkCallback = new ConnectivityManager.NetworkCallback() {
                    @Override public void onAvailable(Network network) { callback.onNetworkChanged(); }
                    @Override public void onLost(Network network) { callback.onNetworkChanged(); }
                    @Override public void onLinkPropertiesChanged(Network network, LinkProperties properties) { callback.onNetworkChanged(); }
                };
                try { connectivity.registerNetworkCallback(request, networkCallback); } catch (RuntimeException ignored) {}
            }
            refreshUdp();
        }

        @Override public synchronized void refreshUdp() {
            if (stopped || connectivity == null || packetCallback == null) return;
            Map<String, NetworkAddress> eligible = eligibleNetworks();
            for (String key : new ArrayList<>(sockets.keySet())) if (!eligible.containsKey(key)) closeSocket(key);
            for (Map.Entry<String, NetworkAddress> item : eligible.entrySet()) if (!sockets.containsKey(item.getKey())) openSocket(item.getKey(), item.getValue());
        }

        private Map<String, NetworkAddress> eligibleNetworks() {
            Map<String, NetworkAddress> eligible = new LinkedHashMap<>();
            for (Network network : connectivity.getAllNetworks()) {
                NetworkCapabilities capabilities = connectivity.getNetworkCapabilities(network);
                if (capabilities == null || capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                        || !(capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                        || capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))) continue;
                LinkProperties properties = connectivity.getLinkProperties(network); if (properties == null) continue;
                for (LinkAddress link : properties.getLinkAddresses()) {
                    InetAddress address = link.getAddress();
                    if (!(address instanceof Inet4Address || address instanceof Inet6Address)
                            || address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isMulticastAddress()) continue;
                    String host = address.getHostAddress();
                    if (LanMeshPeerStore.normalizeHost(host) == null) continue;
                    try {
                        NetworkInterface iface = NetworkInterface.getByInetAddress(address);
                        if (iface == null || !iface.isUp() || !iface.supportsMulticast()) continue;
                    } catch (Exception ignored) { continue; }
                    eligible.put(network.getNetworkHandle() + "|" + host, new NetworkAddress(network, address, link.getPrefixLength()));
                }
            }
            return eligible;
        }

        private synchronized void openSocket(String key, NetworkAddress entry) {
            MulticastSocket socket = null;
            try {
                socket = new MulticastSocket(null); socket.setReuseAddress(true); entry.network.bindSocket(socket);
                socket.bind(new InetSocketAddress(entry.address, UDP_PORT)); socket.setTimeToLive(1); socket.setLoopbackMode(true);
                NetworkInterface iface = NetworkInterface.getByInetAddress(entry.address); socket.setNetworkInterface(iface);
                socket.joinGroup(new InetSocketAddress(multicastGroup(iface, entry.address), UDP_PORT), iface);
                UdpSocket state = new UdpSocket(socket, entry); sockets.put(key, state);
                Thread reader = new Thread(() -> receive(key, state), "lan-mesh-udp-" + Integer.toHexString(key.hashCode()));
                reader.setDaemon(true); state.reader = reader; reader.start();
            } catch (Exception ignored) { if (socket != null) socket.close(); }
        }

        private void receive(String key, UdpSocket state) {
            byte[] buffer = new byte[MAX_PACKET_BYTES + 1];
            while (!state.socket.isClosed()) {
                try {
                    DatagramPacket packet = new DatagramPacket(buffer, buffer.length); state.socket.receive(packet);
                    if (packet.getLength() > MAX_PACKET_BYTES) continue;
                    PacketCallback callback; synchronized (this) { callback = packetCallback; if (stopped) return; }
                    if (callback != null) callback.onPacket(Arrays.copyOfRange(packet.getData(), packet.getOffset(), packet.getOffset() + packet.getLength()), packet.getAddress().getHostAddress());
                } catch (IOException error) {
                    if (state.socket.isClosed()) return;
                    PacketCallback callback;
                    synchronized (this) {
                        if (stopped || sockets.get(key) != state) return;
                        closeSocket(key); callback = packetCallback;
                    }
                    if (callback != null) callback.onNetworkChanged();
                    return;
                }
            }
        }

        @Override public synchronized void sendUdp(byte[] packet) {
            if (stopped || packet == null || packet.length > MAX_PACKET_BYTES) return;
            for (UdpSocket state : sockets.values()) {
                try {
                    if (state.entry.address instanceof Inet4Address) {
                        byte[] bytes = state.entry.address.getAddress(); int prefix = state.entry.prefix;
                        if (prefix >= 1 && prefix <= 30) {
                            byte[] broadcast = bytes.clone();
                            for (int i = 0; i < 4; i++) {
                                int bit = Math.min(8, Math.max(0, prefix - i * 8)); int mask = bit == 0 ? 0 : 0xff << (8 - bit) & 0xff;
                                broadcast[i] = (byte) ((bytes[i] & mask) | (~mask & 0xff));
                            }
                            state.socket.send(new DatagramPacket(packet, packet.length, new InetSocketAddress(InetAddress.getByAddress(broadcast), UDP_PORT)));
                        }
                    }
                    NetworkInterface iface = NetworkInterface.getByInetAddress(state.entry.address);
                    InetAddress group = multicastGroup(iface, state.entry.address);
                    state.socket.send(new DatagramPacket(packet, packet.length, new InetSocketAddress(group, UDP_PORT)));
                } catch (Exception ignored) {}
            }
        }

        private static InetAddress multicastGroup(NetworkInterface iface, InetAddress local) throws Exception {
            if (local instanceof Inet4Address) return MULTICAST_GROUP;
            if (!(local instanceof Inet6Address) || iface == null || iface.getIndex() <= 0) throw new IOException("Missing IPv6 interface scope");
            byte[] group = new byte[16]; group[0] = (byte) 0xff; group[1] = 0x02; group[14] = 0x77; group[15] = 0x48;
            return Inet6Address.getByAddress(null, group, iface.getIndex());
        }

        private synchronized void closeSockets() { for (String key : new ArrayList<>(sockets.keySet())) closeSocket(key); }
        private synchronized void closeSocket(String key) { UdpSocket state = sockets.remove(key); if (state != null) state.socket.close(); }
        @Override public void closeUdp() { synchronized (this) { closeSockets(); packetCallback = null; } }

        private static final class UdpSocket {
            final MulticastSocket socket; final NetworkAddress entry; Thread reader;
            UdpSocket(MulticastSocket socket, NetworkAddress entry) { this.socket = socket; this.entry = entry; }
        }
        private static final class NetworkAddress {
            final Network network; final InetAddress address; final int prefix;
            NetworkAddress(Network network, InetAddress address, int prefix) { this.network = network; this.address = address; this.prefix = prefix; }
        }
    }
}
