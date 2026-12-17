package com.fongmi.android.tv.lanmesh;

import com.fongmi.android.tv.webdav.WebDavModule;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

public final class LanMeshSettings {
    public static final String JOIN_SCHEME = "webhtv-mesh";
    private static final int FORMAT_VERSION = 1;

    public static final class Options {
        public final boolean enabled;
        public final String groupName;
        private final byte[] groupSecret;
        public final boolean persistentService;
        public final Set<WebDavModule> modules;

        public Options(boolean enabled, String groupName, byte[] groupSecret, boolean persistentService, Set<WebDavModule> modules) {
            this.enabled = enabled;
            this.groupName = groupName == null ? "" : groupName.trim();
            this.groupSecret = groupSecret == null ? new byte[0] : groupSecret.clone();
            this.persistentService = persistentService;
            EnumSet<WebDavModule> copy = EnumSet.noneOf(WebDavModule.class);
            if (modules != null) copy.addAll(modules);
            this.modules = Collections.unmodifiableSet(copy);
        }

        public boolean hasGroup() {
            return groupSecret.length == LanMeshCrypto.SECRET_BYTES && !groupName.isEmpty();
        }

        public byte[] groupSecret() {
            return groupSecret.clone();
        }

        public String groupId() {
            if (!hasGroup()) return "";
            try { return LanMeshCrypto.deriveGroupId(groupSecret); }
            catch (Exception e) { return ""; }
        }
    }

    public static final class JoinInvite {
        public final String groupName;
        private final byte[] groupSecret;
        public final String hostHint;

        public JoinInvite(String groupName, byte[] groupSecret, String hostHint) {
            checkGroupName(groupName);
            if (groupSecret == null || groupSecret.length != LanMeshCrypto.SECRET_BYTES) throw new IllegalArgumentException("Invalid group secret");
            if (hostHint != null && !hostHint.isEmpty() && !validHostPort(hostHint)) throw new IllegalArgumentException("Invalid invite host hint");
            this.groupName = groupName.trim();
            this.groupSecret = groupSecret.clone();
            this.hostHint = hostHint == null ? "" : hostHint;
        }

        public byte[] groupSecret() { return groupSecret.clone(); }
    }

    private static Options cached;
    private static long lastSuccessMs;
    private static LanMeshCredentialStore storeOverride;

    private LanMeshSettings() {}

    static synchronized void setStoreForTest(LanMeshCredentialStore store) {
        storeOverride = store;
        cached = null;
        lastSuccessMs = 0;
    }

    private static LanMeshCredentialStore store() {
        return storeOverride != null ? storeOverride : new LanMeshCredentialStore();
    }

    public static Options defaults() {
        return new Options(false, "", new byte[0], false, EnumSet.allOf(WebDavModule.class));
    }

    public static synchronized Options get() {
        if (cached != null) return cached;
        try {
            byte[] bytes = store().read();
            if (bytes == null) return cached = defaults();
            try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
                int version = in.readInt();
                if (version != FORMAT_VERSION) throw new IllegalStateException("Unsupported LAN mesh settings version");
                boolean enabled = in.readBoolean();
                String name = in.readUTF();
                int secretLen = in.readInt();
                if (secretLen != 0 && secretLen != LanMeshCrypto.SECRET_BYTES) throw new IllegalStateException("Invalid group secret length");
                byte[] secret = new byte[secretLen];
                in.readFully(secret);
                boolean persistent = in.readBoolean();
                long success = in.readLong();
                int count = in.readInt();
                if (count < 0 || count > WebDavModule.values().length) throw new IllegalStateException("Invalid module count");
                EnumSet<WebDavModule> modules = EnumSet.noneOf(WebDavModule.class);
                for (int i = 0; i < count; i++) {
                    WebDavModule module = WebDavModule.valueOf(in.readUTF());
                    if (!modules.add(module)) throw new IllegalStateException("Duplicate LAN mesh module");
                }
                if (in.available() != 0) throw new IllegalStateException("Trailing settings bytes");
                Options options = new Options(enabled, name, secret, persistent, modules);
                Arrays.fill(secret, (byte) 0);
                validate(options);
                if (success < 0) throw new IllegalStateException("Invalid last sync time");
                lastSuccessMs = success;
                return cached = options;
            } finally {
                Arrays.fill(bytes, (byte) 0);
            }
        } catch (Exception e) {
            throw new IllegalStateException("Encrypted LAN mesh settings unavailable", e);
        }
    }

    public static synchronized void save(Options options) throws Exception {
        validate(options);
        long success = cached != null && Arrays.equals(cached.groupSecret, options.groupSecret) ? lastSuccessMs : 0;
        persist(options, success);
        lastSuccessMs = success;
        cached = options;
    }

    public static synchronized void markSuccess(long timestampMs) {
        try {
            if (timestampMs < 0) return;
            persist(get(), timestampMs);
            lastSuccessMs = timestampMs;
        } catch (Exception ignored) {}
    }

    public static synchronized long lastSuccess() {
        get();
        return lastSuccessMs;
    }

    public static synchronized Options createGroup(String groupName, boolean persistentService, Set<WebDavModule> modules) throws Exception {
        String clean = groupName == null || groupName.trim().isEmpty() ? "WebHTV Home" : groupName.trim();
        byte[] secret = LanMeshCrypto.generateGroupSecret();
        Options next = new Options(true, clean, secret, persistentService, modules == null || modules.isEmpty() ? EnumSet.allOf(WebDavModule.class) : modules);
        save(next);
        return next;
    }

    public static synchronized Options joinByPassphrase(String groupName, char[] passphrase, boolean persistentService, Set<WebDavModule> modules) throws Exception {
        byte[] secret = LanMeshCrypto.deriveGroupSecretFromPassphrase(groupName, passphrase);
        Options next = new Options(true, groupName.trim(), secret, persistentService, modules == null || modules.isEmpty() ? EnumSet.allOf(WebDavModule.class) : modules);
        save(next);
        return next;
    }

    public static synchronized Options joinWithSecret(String groupName, byte[] groupSecret, boolean persistentService, Set<WebDavModule> modules) throws Exception {
        Options next = new Options(true, groupName, groupSecret, persistentService, modules == null || modules.isEmpty() ? EnumSet.allOf(WebDavModule.class) : modules);
        save(next);
        return next;
    }

    public static synchronized void leaveGroup() throws Exception {
        Options cleared = defaults();
        persist(cleared, 0);
        lastSuccessMs = 0;
        cached = cleared;
    }

    public static void validate(Options options) {
        if (options == null) throw new IllegalArgumentException("Missing LAN mesh options");
        if (!options.groupName.isEmpty()) checkGroupName(options.groupName);
        if (options.groupSecret.length != 0 && !options.hasGroup()) throw new IllegalArgumentException("Invalid group secret or name");
        if (options.enabled && !options.hasGroup()) throw new IllegalArgumentException("Create or join a sync group first");
        if (options.enabled && options.modules.isEmpty()) throw new IllegalArgumentException("Select at least one module");
    }

    public static String buildJoinUri(Options options, String hostPort) {
        if (options == null || !options.hasGroup()) throw new IllegalStateException("No active sync group");
        if (hostPort != null && !hostPort.trim().isEmpty() && !validHostPort(hostPort.trim())) throw new IllegalArgumentException("Invalid invite host hint");
        String g = buildManualInviteKey(options);
        try {
            String n = URLEncoder.encode(options.groupName, StandardCharsets.UTF_8.name());
            StringBuilder sb = new StringBuilder();
            sb.append(JOIN_SCHEME).append("://join?v=1&g=").append(g).append("&n=").append(n);
            if (hostPort != null && !hostPort.trim().isEmpty()) {
                sb.append("&h=").append(URLEncoder.encode(hostPort.trim(), StandardCharsets.UTF_8.name()));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static JoinInvite parseJoinUri(String raw) {
        if (raw == null || containsControl(raw)) throw new IllegalArgumentException("Invalid invite URI");
        if (raw.length() > 4096) throw new IllegalArgumentException("Invite URI too long");
        URI uri;
        try { uri = URI.create(raw.trim()); }
        catch (IllegalArgumentException failure) { throw new IllegalArgumentException("Invalid invite URI"); }
        if (!JOIN_SCHEME.equalsIgnoreCase(uri.getScheme()) || !"join".equalsIgnoreCase(uri.getHost())) {
            throw new IllegalArgumentException("Not a WebHTV LAN mesh invite");
        }
        if (uri.isOpaque() || uri.getRawUserInfo() != null || uri.getPort() != -1
                || uri.getRawFragment() != null || (uri.getRawPath() != null && !uri.getRawPath().isEmpty())
                || !"join".equalsIgnoreCase(uri.getRawAuthority())) throw new IllegalArgumentException("Invalid invite URI authority");
        String query = uri.getRawQuery();
        if (query == null || query.isEmpty() || query.length() > 2048) throw new IllegalArgumentException("Missing or oversized invite parameters");
        String v = null, g = null, n = null, h = "";
        Set<String> seen = new java.util.HashSet<>();
        for (String pair : query.split("&", -1)) {
            int eq = pair.indexOf('=');
            if (eq <= 0 || eq != pair.lastIndexOf('=')) throw new IllegalArgumentException("Malformed invite parameter");
            String k = pair.substring(0, eq);
            String val = pair.substring(eq + 1);
            if (!("v".equals(k) || "g".equals(k) || "n".equals(k) || "h".equals(k)) || !seen.add(k))
                throw new IllegalArgumentException("Unknown or duplicate invite parameter");
            try { val = URLDecoder.decode(val, StandardCharsets.UTF_8.name()); }
            catch (Exception failure) { throw new IllegalArgumentException("Invalid invite encoding", failure); }
            if (val.indexOf('\uFFFD') >= 0 || containsControl(val)) throw new IllegalArgumentException("Invalid invite encoding");
            switch (k) {
                case "v" -> v = val;
                case "g" -> g = val;
                case "n" -> n = val;
                case "h" -> h = val;
            }
        }
        if (!"1".equals(v) || g == null || g.isEmpty() || n == null || n.trim().isEmpty()) {
            throw new IllegalArgumentException("Incomplete LAN mesh invite");
        }
        return decodeInvite(n, g, h);
    }

    /** The invite key is the full group secret. Share only over a trusted channel. */
    public static String buildManualInviteKey(Options options) {
        if (options == null || !options.hasGroup()) throw new IllegalStateException("No active sync group");
        validate(options);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(options.groupSecret);
    }

    public static JoinInvite parseManualInviteKey(String groupName, String encodedSecret) {
        return decodeInvite(groupName, encodedSecret, "");
    }

    private static JoinInvite decodeInvite(String groupName, String encodedSecret, String hostHint) {
        if (encodedSecret == null || encodedSecret.length() != 43) throw new IllegalArgumentException("Invalid invite key");
        byte[] secret = Base64.getUrlDecoder().decode(encodedSecret);
        try {
            if (!Base64.getUrlEncoder().withoutPadding().encodeToString(secret).equals(encodedSecret))
                throw new IllegalArgumentException("Non-canonical invite key");
            return new JoinInvite(groupName, secret, hostHint);
        } finally {
            Arrays.fill(secret, (byte) 0);
        }
    }

    private static void checkGroupName(String name) {
        if (name == null || name.length() > 64 || name.trim().isEmpty() || containsControl(name)
                || name.indexOf('\uFFFD') >= 0 || !StandardCharsets.UTF_8.newEncoder().canEncode(name))
            throw new IllegalArgumentException("Invalid group name");
    }

    public static synchronized Options joinWithManualInviteKey(String groupName, String encodedSecret,
                                                                 boolean persistentService, Set<WebDavModule> modules) throws Exception {
        JoinInvite invite = parseManualInviteKey(groupName, encodedSecret);
        return joinWithSecret(invite.groupName, invite.groupSecret, persistentService, modules);
    }

    private static boolean containsControl(String value) {
        for (int i = 0; i < value.length(); i++) if (Character.isISOControl(value.charAt(i))) return true;
        return false;
    }

    private static boolean validHostPort(String value) {
        if (value == null || value.isEmpty() || value.length() > 128 || containsControl(value)
                || value.contains("/") || value.contains("\\") || value.contains("@") || value.contains("#")
                || value.contains("?") || value.contains("%")) return false;
        for (int i = 0; i < value.length(); i++) if (Character.isWhitespace(value.charAt(i))) return false;
        int portSep = value.lastIndexOf(':');
        if (portSep < 1) return false;
        String host = value.substring(0, portSep);
        if (host.indexOf(':') >= 0 && !(host.startsWith("[") && host.endsWith("]"))) return false;
        if (!LanMeshCrypto.isPrivateLanAddress(host)) return false;
        String port = value.substring(portSep + 1);
        if (port.isEmpty() || port.length() > 5) return false;
        for (int i = 0; i < port.length(); i++) if (port.charAt(i) < '0' || port.charAt(i) > '9') return false;
        int number = Integer.parseInt(port);
        return number > 0 && number <= 65535;
    }

    private static void persist(Options value, long success) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] secret = value.groupSecret();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(FORMAT_VERSION);
            out.writeBoolean(value.enabled);
            out.writeUTF(value.groupName);
            out.writeInt(secret.length);
            out.write(secret);
            out.writeBoolean(value.persistentService);
            out.writeLong(success);
            out.writeInt(value.modules.size());
            for (WebDavModule module : value.modules) out.writeUTF(module.name());
            out.flush();
        } finally {
            Arrays.fill(secret, (byte) 0);
        }
        byte[] plain = bytes.toByteArray();
        try { store().write(plain); }
        finally { Arrays.fill(plain, (byte) 0); }
    }
}
