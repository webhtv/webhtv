package com.fongmi.android.tv.webdav;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.URI;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

public final class WebDavSettings {
    private static final int LEGACY_STORE_VERSION = 2, PC_STORE_VERSION = 3;
    public static final class Options {
        public final String url, username, password, passphrase;
        public final boolean anonymous, automatic, encrypted;
        public final boolean pcSharing, pcHistory, pcSubscriptions, pcFavorites;
        public final Set<WebDavModule> modules;
        public Options(String url, String username, String password, String passphrase, boolean anonymous, boolean automatic, Set<WebDavModule> modules) {
            this(url, username, password, passphrase, anonymous, automatic, true, modules);
        }
        public Options(String url, String username, String password, String passphrase, boolean anonymous, boolean automatic, boolean encrypted, Set<WebDavModule> modules) {
            this(url, username, password, passphrase, anonymous, automatic, encrypted, modules, false, false, false, false);
        }
        public Options(String url, String username, String password, String passphrase, boolean anonymous, boolean automatic, boolean encrypted,
                       Set<WebDavModule> modules, boolean pcSharing, boolean pcHistory, boolean pcSubscriptions, boolean pcFavorites) {
            this.url = url == null ? "" : url;
            this.username = username == null ? "" : username;
            this.password = password == null ? "" : password;
            this.passphrase = passphrase == null ? "" : passphrase;
            this.anonymous = anonymous;
            this.automatic = automatic;
            this.encrypted = encrypted;
            this.pcSharing = pcSharing;
            this.pcHistory = pcHistory;
            this.pcSubscriptions = pcSubscriptions;
            this.pcFavorites = pcFavorites;
            EnumSet<WebDavModule> copy = EnumSet.noneOf(WebDavModule.class);
            if (modules != null) copy.addAll(modules);
            this.modules = Collections.unmodifiableSet(copy);
        }
        @Override public boolean equals(Object value) {
            if (this == value) return true;
            if (!(value instanceof Options)) return false;
            Options other = (Options)value;
            return anonymous == other.anonymous && automatic == other.automatic && encrypted == other.encrypted
                    && pcSharing == other.pcSharing && pcHistory == other.pcHistory
                    && pcSubscriptions == other.pcSubscriptions && pcFavorites == other.pcFavorites
                    && url.equals(other.url) && username.equals(other.username) && password.equals(other.password)
                    && passphrase.equals(other.passphrase) && modules.equals(other.modules);
        }
        @Override public int hashCode() {
            return Objects.hash(url, username, password, passphrase, anonymous, automatic, encrypted, modules,
                    pcSharing, pcHistory, pcSubscriptions, pcFavorites);
        }
    }
    private static Options cached;
    private static String device;
    private static String selectionEpoch, pcSelectionEpoch;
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
                pcSelectionEpoch = null;
                historyAllowed = com.fongmi.android.tv.playback.ViewingRecordSyncStore.isEnabled();
                incognito = com.fongmi.android.tv.setting.Setting.isIncognito();
                return cached = defaults();
            }
            DataInputStream input = new DataInputStream(new ByteArrayInputStream(bytes));
            try { restoreAuthorized(input, pcEpochWitness()); }
            finally { Arrays.fill(bytes, (byte)0); }
            return cached;
        } catch (Exception failure) { throw new IllegalStateException("Encrypted WebDAV settings unavailable"); }
    }
    private static void restore(DataInputStream input) throws Exception {
        int version = input.readInt();
        if (version < 1 || version > PC_STORE_VERSION) throw new IllegalStateException();
        String nextDevice = input.readUTF(), nextEpoch = input.readUTF();
        boolean nextHistory = input.readBoolean(), nextIncognito = input.readBoolean();
        long nextSuccess = input.readLong();
        Options next = readOptions(input, version);
        String nextPcEpoch = version == PC_STORE_VERSION ? input.readUTF() : null;
        if (input.available() != 0 || (nextPcEpoch != null && nextPcEpoch.isEmpty())) throw new IllegalStateException();
        device = nextDevice; selectionEpoch = nextEpoch; pcSelectionEpoch = nextPcEpoch; historyAllowed = nextHistory;
        incognito = nextIncognito; success = nextSuccess; cached = next;
    }
    static synchronized void restoreAuthorized(DataInputStream input, File witness) throws Exception {
        restore(input);
        if (!cached.pcSharing || !witnesses(witness, pcSelectionEpoch)) pcSelectionEpoch = null;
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
        boolean pcSelected = !value.encrypted && value.pcSharing && (value.pcHistory || value.pcSubscriptions || value.pcFavorites);
        if (value.modules.isEmpty() && !pcSelected) throw new IllegalArgumentException("Select at least one module");
        if (value.url.length() > 8192 || value.username.length() > 4096 || value.password.length() > 8192 || value.passphrase.length() > 8192)
            throw new IllegalArgumentException("A setting is too long");
        String normalized = uri.toASCIIString();
        if (!normalized.endsWith("/")) normalized += "/";
        return new Options(normalized, value.anonymous ? "" : value.username.trim(), value.anonymous ? "" : value.password,
                value.passphrase, value.anonymous, value.automatic, value.encrypted, value.modules,
                value.pcSharing, value.pcHistory, value.pcSubscriptions, value.pcFavorites);
    }
    public static void save(Options value) throws Exception {
        Options checked = validate(value);
        synchronized (WebDavSettings.class) {
            if (checked.equals(get())) return;
        }
        WebDavSyncManager.get().cancel();
        boolean modeChanged;
        synchronized (WebDavSettings.class) {
            get();
            String previousEpoch = selectionEpoch;
            modeChanged = cached.encrypted != checked.encrypted;
            boolean changed = resetsBaseline(cached, checked);
            if (changed) selectionEpoch = UUID.randomUUID().toString();
            long timestamp = changed ? 0 : success;
            try { persist(checked, timestamp, resetsPcBaseline(cached, checked)); }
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
        return readOptions(input, LEGACY_STORE_VERSION);
    }
    private static Options readOptions(DataInputStream input, int version) throws Exception {
        String url = input.readUTF(), username = input.readUTF(), password = input.readUTF(), passphrase = input.readUTF();
        boolean anonymous = input.readBoolean(), automatic = input.readBoolean(), encrypted = version == 1 || input.readBoolean();
        EnumSet<WebDavModule> modules = EnumSet.noneOf(WebDavModule.class);
        int count = input.readInt();
        if (count < 0 || count > WebDavModule.values().length) throw new IllegalStateException();
        for (int i = 0; i < count; i++) modules.add(WebDavModule.valueOf(input.readUTF()));
        return new Options(url, username, password, passphrase, anonymous, automatic, encrypted, modules,
                version == PC_STORE_VERSION && input.readBoolean(), version == PC_STORE_VERSION && input.readBoolean(),
                version == PC_STORE_VERSION && input.readBoolean(), version == PC_STORE_VERSION && input.readBoolean());
    }
    private static byte[] encodeSettings(Options value, long timestamp, String pcEpoch) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream output = new DataOutputStream(bytes);
        output.writeInt(value.pcSharing ? PC_STORE_VERSION : LEGACY_STORE_VERSION);
        output.writeUTF(device); output.writeUTF(selectionEpoch); output.writeBoolean(historyAllowed); output.writeBoolean(incognito); output.writeLong(timestamp);
        writeOptions(output, value);
        if (value.pcSharing) {
            output.writeBoolean(value.pcSharing); output.writeBoolean(value.pcHistory);
            output.writeBoolean(value.pcSubscriptions); output.writeBoolean(value.pcFavorites);
            output.writeUTF(pcEpoch);
        }
        output.flush();
        return bytes.toByteArray();
    }
    @FunctionalInterface interface CredentialWriter { void write(byte[] plain, boolean verify) throws Exception; }

    private static File pcEpochWitness() {
        return new File(com.fongmi.android.tv.App.get().getNoBackupFilesDir(), "webdav-pc-epoch.v1");
    }
    private static boolean witnesses(File file, String epoch) {
        if (epoch == null) return false;
        try (DataInputStream input = new DataInputStream(new FileInputStream(file))) {
            return epoch.equals(input.readUTF()) && input.read() == -1;
        } catch (IOException | RuntimeException unavailable) { return false; }
    }
    private static void revokeWitness(File file) throws IOException {
        try (FileOutputStream output = new FileOutputStream(file)) { output.getFD().sync(); }
        catch (IOException failure) { if (!file.delete()) throw failure; }
    }
    private static void writeCredentials(byte[] plain, boolean verify) throws Exception {
        WebDavCredentialStore store = new WebDavCredentialStore();
        store.write(plain);
        if (!verify) return;
        byte[] actual = store.read();
        try {
            if (!Arrays.equals(plain, actual)) throw new IOException("WebDAV settings write not confirmed");
        } finally { if (actual != null) Arrays.fill(actual, (byte)0); }
    }
    private static void persist(Options value, long timestamp, boolean rotatePc) throws Exception {
        persist(value, timestamp, rotatePc, value.pcSharing ? pcEpochWitness() : null, WebDavSettings::writeCredentials);
    }
    private static void persist(Options value, long timestamp, boolean rotatePc, File witness, CredentialWriter writer) throws Exception {
        boolean approve = value.pcSharing && (rotatePc || pcSelectionEpoch == null);
        String candidate = !value.pcSharing ? null : approve ? UUID.randomUUID().toString() : pcSelectionEpoch;
        byte[] plain = encodeSettings(value, timestamp, candidate);
        try { writer.write(plain, approve || (!value.pcSharing && cached.pcSharing)); }
        finally { Arrays.fill(plain, (byte)0); }
        if (!approve) { pcSelectionEpoch = candidate; return; }
        pcSelectionEpoch = null;
        try (FileOutputStream file = new FileOutputStream(witness); DataOutputStream output = new DataOutputStream(file)) {
            output.writeUTF(candidate);
            output.flush();
            file.getFD().sync();
        } catch (IOException | RuntimeException unavailable) { return; }
        pcSelectionEpoch = candidate;
    }
    public static synchronized long lastSuccess() { get(); return success; }
    public static synchronized String deviceId() { get(); return device; }
    static boolean resetsBaseline(Options before, Options after) {
        return !before.modules.equals(after.modules) || !before.url.equals(after.url)
                || !before.username.equals(after.username) || before.encrypted != after.encrypted
                || (after.encrypted && !before.passphrase.equals(after.passphrase));
    }
    static boolean resetsPcBaseline(Options before, Options after) {
        return !before.url.equals(after.url) || !before.username.equals(after.username) || before.encrypted != after.encrypted
                || before.pcSharing != after.pcSharing || before.pcHistory != after.pcHistory
                || before.pcSubscriptions != after.pcSubscriptions || before.pcFavorites != after.pcFavorites;
    }
    static synchronized void invalidatePrivacyBaseline() throws Exception { refreshPrivacy(true); }
    static synchronized void refreshHistoryEligibility() throws Exception { refreshPrivacy(false); }
    private static void refreshPrivacy(boolean force) throws Exception {
        get();
        boolean allowed = com.fongmi.android.tv.playback.ViewingRecordSyncStore.isEnabled();
        boolean privateMode = com.fongmi.android.tv.setting.Setting.isIncognito();
        updatePrivacyBaseline(allowed, privateMode, force, cached.pcSharing ? pcEpochWitness() : null, WebDavSettings::writeCredentials);
    }
    static synchronized void updatePrivacyBaseline(boolean allowed, boolean privateMode, boolean force,
                                                   File witness, CredentialWriter writer) throws Exception {
        if (!force && historyAllowed == allowed && incognito == privateMode) {
            if (cached.pcSharing && pcSelectionEpoch == null) {
                try { persist(cached, success, true, witness, writer); }
                catch (Exception unavailable) { /* PC remains unauthorized; Android settings are already current. */ }
            }
            return;
        }
        Exception revokeFailure = null;
        if (cached.pcSharing) {
            // Revoke before the credential write: a failed write must not resurrect this epoch on restart.
            pcSelectionEpoch = null;
            try { revokeWitness(witness); }
            catch (IOException | RuntimeException unavailable) { revokeFailure = unavailable; }
        }
        String previous = selectionEpoch;
        boolean previousHistory = historyAllowed, previousIncognito = incognito;
        selectionEpoch = UUID.randomUUID().toString();
        historyAllowed = allowed; incognito = privateMode;
        try { persist(cached, success, true, witness, writer); }
        catch (Exception failure) {
            historyAllowed = previousHistory; incognito = previousIncognito; selectionEpoch = previous;
            if (revokeFailure != null) failure.addSuppressed(revokeFailure);
            throw failure;
        }
    }
    static synchronized String selectionEpoch() { get(); return selectionEpoch; }
    static synchronized String pcSelectionEpoch() {
        get();
        if (pcSelectionEpoch == null || !cached.pcSharing || cached.encrypted || incognito)
            throw new IllegalStateException("PC sharing baseline unavailable");
        return pcSelectionEpoch;
    }
    static synchronized String cachedPcFavoriteEpoch() {
        if (cached == null || cached.encrypted || !cached.pcSharing || !cached.pcFavorites || incognito
                || cached.url.isEmpty() || pcSelectionEpoch == null || pcSelectionEpoch.isEmpty()) return null;
        try { return com.fongmi.android.tv.setting.Setting.isIncognito() ? null : pcSelectionEpoch; }
        catch (RuntimeException unavailable) { return null; }
    }
    static synchronized void markSuccess(Options expected) throws Exception {
        if (get() != expected) return;
        long now = System.currentTimeMillis();
        persist(cached, now, false);
        success = now;
    }
}
