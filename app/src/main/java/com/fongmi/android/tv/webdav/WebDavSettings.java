package com.fongmi.android.tv.webdav;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.net.URI;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;

public final class WebDavSettings {
    public static final class Options {
        public final String url, username, password, passphrase;
        public final boolean anonymous, automatic, encrypted;
        public final Set<WebDavModule> modules;
        public Options(String url, String username, String password, String passphrase, boolean anonymous, boolean automatic, Set<WebDavModule> modules) {
            this(url, username, password, passphrase, anonymous, automatic, true, modules);
        }
        public Options(String url, String username, String password, String passphrase, boolean anonymous, boolean automatic, boolean encrypted, Set<WebDavModule> modules) {
            this.url = url == null ? "" : url;
            this.username = username == null ? "" : username;
            this.password = password == null ? "" : password;
            this.passphrase = passphrase == null ? "" : passphrase;
            this.anonymous = anonymous;
            this.automatic = automatic;
            this.encrypted = encrypted;
            EnumSet<WebDavModule> copy = EnumSet.noneOf(WebDavModule.class);
            if (modules != null) copy.addAll(modules);
            this.modules = Collections.unmodifiableSet(copy);
        }
    }
    private static Options cached;
    private static String device;
    private static String selectionEpoch;
    private static long success;
    private static boolean historyAllowed, incognito;

    public static Options defaults() {
        return new Options("", "", "", "", false, false, false, EnumSet.of(WebDavModule.CONFIG, WebDavModule.SPIDER,
                WebDavModule.SEARCH, WebDavModule.HISTORY, WebDavModule.KEEP, WebDavModule.WEB_HOME, WebDavModule.LOGIN_STATE));
    }
    public static synchronized Options get() {
        if (cached != null) return cached;
        try {
            byte[] bytes = new WebDavCredentialStore().read();
            if (bytes == null) {
                device = UUID.randomUUID().toString();
                selectionEpoch = UUID.randomUUID().toString();
                historyAllowed = com.fongmi.android.tv.playback.ViewingRecordSyncStore.isEnabled();
                incognito = com.fongmi.android.tv.setting.Setting.isIncognito();
                return cached = defaults();
            }
            DataInputStream input = new DataInputStream(new ByteArrayInputStream(bytes));
            try { restore(input); }
            finally { java.util.Arrays.fill(bytes, (byte)0); }
            return cached;
        } catch (Exception failure) { throw new IllegalStateException("Encrypted WebDAV settings unavailable"); }
    }
    private static void restore(DataInputStream input) throws Exception {
        int version = input.readInt();
        if (version != 1 && version != 2) throw new IllegalStateException();
        String nextDevice = input.readUTF(), nextEpoch = input.readUTF();
        boolean nextHistory = input.readBoolean(), nextIncognito = input.readBoolean();
        long nextSuccess = input.readLong();
        Options next = readOptions(input, version);
        if (input.available() != 0) throw new IllegalStateException();
        device = nextDevice; selectionEpoch = nextEpoch; historyAllowed = nextHistory;
        incognito = nextIncognito; success = nextSuccess; cached = next;
    }
    static Options validate(Options value) throws Exception {
        URI uri = new URI(value.url.trim()).normalize();
        String scheme = uri.getScheme();
        if ((!"https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme))
                || uri.getHost() == null || uri.getRawUserInfo() != null
                || uri.getRawQuery() != null || uri.getRawFragment() != null || uri.getPort() == 0 || uri.getPort() > 65535)
            throw new IllegalArgumentException("Use an HTTP or HTTPS collection without URL credentials, query or fragment");
        if (value.encrypted && value.passphrase.trim().isEmpty()) throw new IllegalArgumentException("Encryption passphrase is required");
        if (!value.anonymous && value.username.trim().isEmpty()) throw new IllegalArgumentException("Enter a username or explicitly select anonymous access");
        if (value.modules.isEmpty()) throw new IllegalArgumentException("Select at least one module");
        if (value.url.length() > 8192 || value.username.length() > 4096 || value.password.length() > 8192 || value.passphrase.length() > 8192)
            throw new IllegalArgumentException("A setting is too long");
        String normalized = uri.toASCIIString();
        if (!normalized.endsWith("/")) normalized += "/";
        return new Options(normalized, value.anonymous ? "" : value.username.trim(), value.anonymous ? "" : value.password,
                value.passphrase, value.anonymous, value.automatic, value.encrypted, value.modules);
    }
    public static void save(Options value) throws Exception {
        Options checked = validate(value);
        WebDavSyncManager.get().cancel();
        boolean modeChanged;
        synchronized (WebDavSettings.class) {
            get();
            String previousEpoch = selectionEpoch;
            modeChanged = cached.encrypted != checked.encrypted;
            boolean changed = resetsBaseline(cached, checked);
            if (changed) selectionEpoch = UUID.randomUUID().toString();
            long timestamp = changed ? 0 : success;
            try { persist(checked, timestamp); }
            catch (Exception failure) { selectionEpoch = previousEpoch; throw failure; }
            cached = checked;
            success = timestamp;
        }
        WebDavSyncManager.get().settingsChanged(modeChanged);
    }
    static void writeOptions(DataOutputStream output, Options value) throws Exception {
        output.writeUTF(value.url); output.writeUTF(value.username); output.writeUTF(value.password); output.writeUTF(value.passphrase);
        output.writeBoolean(value.anonymous); output.writeBoolean(value.automatic); output.writeBoolean(value.encrypted); output.writeInt(value.modules.size());
        for (WebDavModule module : value.modules) output.writeUTF(module.name());
    }
    static Options readOptions(DataInputStream input) throws Exception {
        return readOptions(input, 2);
    }
    private static Options readOptions(DataInputStream input, int version) throws Exception {
        String url = input.readUTF(), username = input.readUTF(), password = input.readUTF(), passphrase = input.readUTF();
        boolean anonymous = input.readBoolean(), automatic = input.readBoolean(), encrypted = version == 1 || input.readBoolean();
        EnumSet<WebDavModule> modules = EnumSet.noneOf(WebDavModule.class);
        int count = input.readInt();
        if (count < 0 || count > WebDavModule.values().length) throw new IllegalStateException();
        for (int i = 0; i < count; i++) modules.add(WebDavModule.valueOf(input.readUTF()));
        return new Options(url, username, password, passphrase, anonymous, automatic, encrypted, modules);
    }
    private static void persist(Options value, long timestamp) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream output = new DataOutputStream(bytes);
        output.writeInt(2); output.writeUTF(device); output.writeUTF(selectionEpoch); output.writeBoolean(historyAllowed); output.writeBoolean(incognito); output.writeLong(timestamp);
        writeOptions(output, value);
        output.flush();
        byte[] plain = bytes.toByteArray();
        try { new WebDavCredentialStore().write(plain); }
        finally { java.util.Arrays.fill(plain, (byte)0); }
    }
    public static synchronized long lastSuccess() { get(); return success; }
    public static synchronized String deviceId() { get(); return device; }
    static boolean resetsBaseline(Options before, Options after) {
        return !before.modules.equals(after.modules) || !before.url.equals(after.url)
                || !before.username.equals(after.username) || before.encrypted != after.encrypted
                || (after.encrypted && !before.passphrase.equals(after.passphrase));
    }
    static synchronized void invalidatePrivacyBaseline() throws Exception {
        get();
        String previous = selectionEpoch;
        selectionEpoch = UUID.randomUUID().toString();
        try { persist(cached, success); }
        catch (Exception failure) { selectionEpoch = previous; throw failure; }
        refreshHistoryEligibility();
    }
    static synchronized void refreshHistoryEligibility() throws Exception {
        get();
        boolean allowed = com.fongmi.android.tv.playback.ViewingRecordSyncStore.isEnabled();
        boolean privateMode = com.fongmi.android.tv.setting.Setting.isIncognito();
        if (historyAllowed == allowed && incognito == privateMode) return;
        String previous = selectionEpoch;
        boolean previousHistory = historyAllowed, previousIncognito = incognito;
        selectionEpoch = UUID.randomUUID().toString();
        historyAllowed = allowed; incognito = privateMode;
        try { persist(cached, success); }
        catch (Exception failure) { historyAllowed = previousHistory; incognito = previousIncognito; selectionEpoch = previous; throw failure; }
    }
    static synchronized String selectionEpoch() { get(); return selectionEpoch; }
    static synchronized void markSuccess(Options expected) throws Exception {
        if (get() != expected) return;
        long now = System.currentTimeMillis();
        persist(cached, now);
        success = now;
    }
}
