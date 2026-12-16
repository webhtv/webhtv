package com.fongmi.android.tv.webdav;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Environment;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import com.github.catvod.utils.Prefers;
import android.system.StructStat;
import com.fongmi.android.tv.App;
import com.fongmi.android.tv.gitcloud.secure.GitCloudTokenStore;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.utils.LoginStateSync;
import com.fongmi.android.tv.utils.SyncFiles;
import com.github.catvod.utils.Path;
import com.google.gson.JsonObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

public final class WebDavFileAdapter implements WebDavAdapter, AutoCloseable {
    interface Access {
        File app(); File shared(); File staging(); String packageName();
        List<String> sharedPaths(boolean spider, boolean custom) throws Exception;
        default Set<String> explicitSharedPaths() throws Exception { return Collections.emptySet(); }
        default boolean sharedSourcePresent(File root, File path) throws Exception {
            if (!root.isDirectory() || !root.canRead() || !root.canExecute()) throw new IOException("Shared storage unavailable");
            return path.exists();
        }
        List<String> learned() throws Exception;
        boolean excludedShared(String path); boolean excludedLogin(String path);
        String generation(File root) throws Exception;
        Map<String, String> tokens() throws Exception;
        boolean token(String key, String expected, String replacement) throws Exception;
        Map<String, ?> preferences(String name) throws Exception;
        boolean preferences(String name, Map<String, ?> expected, Map<String, ?> replacement) throws Exception;
        boolean canceled();
        default void setApplyAllowed(java.util.function.BooleanSupplier allowed) {}
    }

    private final Access access;
    private final List<File> stages = new ArrayList<>();
    private final FileStatCache cache = new FileStatCache();
    private final List<File> successfulRecovery = new ArrayList<>();

    private long stagedBytes;
    private java.util.function.BooleanSupplier applyAllowed = () -> true;
    private final List<String> warnings = new ArrayList<>();

    public WebDavFileAdapter() { this(new AndroidAccess()); }
    WebDavFileAdapter(Access access) { this.access = access; }
    void setApplyAllowed(java.util.function.BooleanSupplier allowed) { applyAllowed = Objects.requireNonNull(allowed); access.setApplyAllowed(allowed); }

    @Override public synchronized WebDavSnapshot capture(Set<WebDavModule> modules) throws Exception {
        check();
        List<String> learned = access.learned();
        Map<String, WebDavItem> items = new LinkedHashMap<>();
        Set<String> active = new HashSet<>();
        Map<String, WebDavModule> absentImplicitRoots = new LinkedHashMap<>();
        Set<String> explicit = modules.contains(WebDavModule.SPIDER) ? access.explicitSharedPaths() : Collections.emptySet();
        warnings.clear();
        for (Source source : sources(modules, learned)) {
            File file = WebDavFileIO.resolve(source.root, source.path);
            boolean shared = source.kind.equals("shared");
            String rootGeneration = shared ? access.generation(source.root) : "";
            boolean present = shared ? access.sharedSourcePresent(source.root, file) : file.exists();
            if (!present && shared && implicitDefault(source.path, explicit)) {
                if (source.root.list() == null) throw new IOException("Shared storage cannot be enumerated");
                if (rootGeneration.isEmpty() || !rootGeneration.equals(access.generation(source.root))) throw new IOException("Shared storage changed during capture");
                absentImplicitRoots.put("file/shared/" + source.path, source.module);
                continue;
            }
            if (!present && source.kind.equals("mpv")) {
                WebDavFileIO.fingerprint(file);
                absentImplicitRoots.put("file/mpv", source.module);
                continue;
            }
            if (!present && !(source.login && source.app && preferenceName("app/" + source.path) != null && !access.preferences(preferenceName("app/" + source.path)).isEmpty())) {
                WebDavFileIO.fingerprint(file);
                if (source.login) { String absentBinding = binding(source, learned); if (!absentBinding.isEmpty()) active.add(absentBinding); }
                warnings.add(source.module.id() + ": absent source; deletion inference disabled");
                continue;
            }
            String binding = binding(source, learned);
            if (!binding.isEmpty()) active.add(binding);
            walk(source, source.path, modules, learned, binding, items);
            if (!binding.equals(binding(source, learned))) throw new IOException("Source root changed during capture; retry sync");
        }
        if (modules.contains(WebDavModule.LOGIN_STATE)) {
            String binding = generation(new File(access.app(), "shared_prefs"), "tokens");
            if (!binding.isEmpty()) active.add(binding);
            for (Map.Entry<String, String> token : access.tokens().entrySet()) {
                String key = "secret/gitToken/" + encode(token.getKey());
                items.put(key, new WebDavItem(key, WebDavModule.LOGIN_STATE, token.getValue().getBytes(StandardCharsets.UTF_8), 0, binding));
            }
        }
        for (WebDavItem item : items.values()) if (!item.binding.isEmpty()) active.add(item.binding);
        check();
        return new WebDavSnapshot(items, modules, warnings, active, Collections.emptySet(), absentImplicitRoots);
    }

    private void walk(Source source, String path, Set<WebDavModule> modules, List<String> learned, String binding, Map<String, WebDavItem> items) throws Exception {
        check();
        File file = WebDavFileIO.resolve(source.root, path);
        String portable = source.app ? "app/" + path : "sdcard/" + path;
        if (!source.app && under(file.getCanonicalPath(), access.app().getCanonicalPath())) return;
        if (source.kind.equals("wallpaper") && !path.equals("files") && !path.startsWith("files/wallpaper_")) return;
        if (blocked(portable) || (!source.app && access.excludedShared(path)) || (source.login && access.excludedLogin(portable))) return;
        if (file.isDirectory()) {
            if (!file.canRead()) throw new IOException(source.module.id() + ": unreadable directory");
            File[] children = file.listFiles();
            if (children == null) throw new IOException(source.module.id() + ": cannot enumerate directory");
            Arrays.sort(children, Comparator.comparing(File::getName));
            for (File child : children) walk(source, path + "/" + child.getName(), modules, learned, binding, items);
            return;
        }
        Source owner = owner(portable, modules, learned);
        if (owner == null || !WebDavModule.enables(owner.key(portable), owner.module, modules) || !owner.kind.equals(source.kind)) return;
        String key = owner.key(portable);
        if (items.containsKey(key)) return;
        binding = binding(owner, learned);
        if (items.size() >= 20000) throw new IOException("File sync exceeds 20000 entries; narrow selected paths");
        byte[] data = null;
        File staged = null;
        String pref = preferenceName(portable);
        if (pref != null) { Map<String, ?> live = access.preferences(pref); if (live.isEmpty()) return; data = WebDavFilePreferences.encode(live); }
        else { staged = stage(file); }
        items.put(key, data == null ? new WebDavItem(key, owner.module, staged, file.lastModified(), binding) : new WebDavItem(key, owner.module, data, file.lastModified(), binding));
    }

    @Override public synchronized WebDavApplyResult apply(Map<String, WebDavItem> upserts, Set<String> deletes, WebDavSnapshot expected) throws Exception {
        Set<String> applied = new HashSet<>();
        List<String> errors = new ArrayList<>();
        Set<String> keys = new LinkedHashSet<>(upserts.keySet()); keys.addAll(deletes);
        for (String key : keys) {
            check();
            try {
                if (upserts.containsKey(key) && deletes.contains(key)) throw new IOException("Duplicate file operation");
                WebDavItem incoming = upserts.get(key), before = expected.items.get(key);
                if (incoming != null && !key.equals(incoming.key)) throw new IOException("File key mismatch");
                WebDavModule module = incoming == null ? before == null ? null : before.module : incoming.module;
                if (module == null || !WebDavModule.enables(key, module, expected.completeModules)) throw new IOException("File module not selected or incomplete");
                boolean success;
                checkApply();
                if (key.startsWith("secret/gitToken/")) {
                    if (module != WebDavModule.LOGIN_STATE) throw new IOException("Wrong token owner");
                    String name = decode(key.substring("secret/gitToken/".length()));
                    success = access.token(name, before == null ? null : text(before), incoming == null ? null : text(incoming));
                } else {
                    String portable = portable(key);
                    List<String> learned = access.learned();
                    Source owner = owner(portable, expected.completeModules, learned);
                    if (owner == null || !owner.key(portable).equals(key) || owner.module != module || blocked(portable)) throw new IOException("File ownership changed or path forbidden");
                    if (before != null && !before.binding.isEmpty() && !before.binding.equals(binding(owner, learned))) throw new IOException("File source generation changed");
                    String pref = preferenceName(portable);
                    if (pref != null) {
                        Map<String, ?> old = before == null ? Collections.emptyMap() : WebDavFilePreferences.decode(bytes(before));
                        Map<String, ?> next = incoming == null ? Collections.emptyMap() : WebDavFilePreferences.decode(bytes(incoming));
                        success = access.preferences(pref, old, next);
                    } else {
                        String relative = portable.substring(portable.indexOf('/') + 1);
                        File target = WebDavFileIO.resolve(owner.root, relative);
                        if (owner.kind.equals("shared")) access.sharedSourcePresent(owner.root, target);
                        String hash = before == null ? "" : hash(before);
                        if (!WebDavFileIO.matches(target, hash)) success = false;
                        else {
                            File rollback = target.exists() ? recovery(target) : null;
                            checkApply();
                            if (incoming == null) success = WebDavFileIO.delete(owner.root, relative, hash, () -> applyAllowed.getAsBoolean() && !access.canceled());
                            else {
                                File payload = incoming.file;
                                if (payload == null) { payload = newStage(); try (FileOutputStream out = new FileOutputStream(payload)) { out.write(incoming.data); } }
                                success = WebDavFileIO.replace(owner.root, relative, payload, hash, incoming.modifiedAt, () -> applyAllowed.getAsBoolean() && !access.canceled(), owner.app ? access.staging() : null);
                                if (success && !hash(incoming).equals(WebDavFileIO.fingerprint(target))) success = false;
                            }
                            if (success && incoming == null && target.exists()) success = false;
                            if (success && rollback != null) { successfulRecovery.add(rollback); successfulRecovery.add(new File(rollback.getPath() + ".path")); }
                            if (!success && rollback != null) errors.add(module.id() + ": local change detected; original retained in private WebDAV recovery");
                        }
                    }
                }
                if (success) applied.add(key); else errors.add(module.id() + ": local change or failed apply; retry required");
            } catch (Exception error) {
                if (error instanceof InterruptedIOException || Thread.currentThread().isInterrupted()) throw error;
                errors.add("File/secret apply failed: " + safeError(error));
            }
        }
        return new WebDavApplyResult(applied, errors);
    }

    private boolean implicitDefault(String path, Set<String> explicit) {
        return !explicit.contains(path) && Arrays.asList(SyncFiles.DEFAULT_PATHS.split("\n")).contains(path);
    }

    private List<Source> sources(Set<WebDavModule> modules, List<String> learned) throws Exception {
        List<Source> result = new ArrayList<>();
        for (String path : access.sharedPaths(modules.contains(WebDavModule.SPIDER), modules.contains(WebDavModule.CONFIG) || modules.contains(WebDavModule.WEB_HOME)))
            result.add(new Source(false, false, "shared", sharedModule(path, modules), access.shared(), path));
        if (modules.contains(WebDavModule.MPV_CONFIG)) result.add(new Source(true, false, "mpv", WebDavModule.MPV_CONFIG, access.app(), "files/mpv"));
        if (modules.contains(WebDavModule.WALLPAPER)) result.add(new Source(true, false, "wallpaper", WebDavModule.WALLPAPER, access.app(), "files"));
        if (modules.contains(WebDavModule.LOGIN_STATE)) for (String path : learned) {
            if (!path.startsWith("app/") && !path.startsWith("sdcard/")) throw new IOException("Invalid learned login root");
            boolean app = path.startsWith("app/");
            result.add(new Source(app, true, "login", WebDavModule.LOGIN_STATE, app ? access.app() : access.shared(), path.substring(path.indexOf('/') + 1)));
        }
        return result;
    }

    private Source owner(String portable, Set<WebDavModule> modules, List<String> learned) throws Exception {
        if (blocked(portable)) return null;
        boolean app = portable.startsWith("app/");
        if (!app && !portable.startsWith("sdcard/")) return null;
        String path = portable.substring(portable.indexOf('/') + 1);
        File root = app ? access.app() : access.shared();
        File resolved = WebDavFileIO.resolve(root, path);
        if (!app && under(resolved.getCanonicalPath(), access.app().getCanonicalPath())) return null;
        if (app && under(path, "files/mpv")) return new Source(true, false, "mpv", WebDavModule.MPV_CONFIG, root, "files/mpv");
        if (app && path.startsWith("files/wallpaper_")) return new Source(true, false, "wallpaper", WebDavModule.WALLPAPER, root, "files");
        for (String selected : learned) if (under(portable, selected) && !access.excludedLogin(portable)) return new Source(app, true, "login", WebDavModule.LOGIN_STATE, root, selected.substring(selected.indexOf('/') + 1));
        if (!app && !access.excludedShared(path)) for (String selected : access.sharedPaths(modules.contains(WebDavModule.SPIDER), modules.contains(WebDavModule.CONFIG) || modules.contains(WebDavModule.WEB_HOME)))
            if (under(path, selected)) return new Source(false, false, "shared", sharedModule(path, modules), root, selected);
        return null;
    }

    private static WebDavModule sharedModule(String path, Set<WebDavModule> modules) {
        return under(path, "TV/CustomCsp") ? WebDavModule.CONFIG : WebDavModule.SPIDER;
    }

    private boolean blocked(String portable) {
        String lower = portable.toLowerCase(Locale.ROOT);
        if (lower.startsWith("app/shared_prefs/") && !lower.endsWith(".xml")) return true;
        for (String segment : lower.split("/")) if (segment.equals("webdav") || segment.startsWith(".webdav-") || segment.startsWith("webdav_") || segment.startsWith("webdav-")) return true;
        if (lower.startsWith("app/no_backup/") || lower.equals("app/no_backup") || lower.startsWith("app/databases/") || lower.equals("app/databases")) return true;
        if (lower.equals("app/files/git_cloud_token.key") || lower.equals("app/git_cloud_tokens.json")) return true;
        if (lower.equals("app/shared_prefs/git_cloud_tokens.xml") || lower.equals("app/shared_prefs/" + access.packageName().toLowerCase(Locale.ROOT) + "_preferences.xml")) return true;
        if (lower.equals("app/files/mpv/subfont.ttf")) return true;
        if (under(lower, "app/files/wallpaper_cache")) return true;
        return false;
    }

    private String binding(Source source, List<String> learned) throws Exception {
        File selected = WebDavFileIO.resolve(source.root, source.path);
        File guard = selected.isDirectory() ? selected : selected.getParentFile();
        String scope = source.kind + ":" + source.path + ":" + String.join("\n", learned) + ":" + String.join("\n", access.sharedPaths(true, true));
        return generation(guard, scope);
    }

    private String generation(File root, String scope) throws Exception {
        if (!root.exists()) return "";
        if (!root.canRead()) throw new IOException("Unreadable source generation");
        return "file:" + access.generation(root) + ":" + WebDavFileIO.copy(new ByteArrayInputStream(scope.getBytes(StandardCharsets.UTF_8)), null);
    }

    private File stage(File file) throws Exception {
        String identity = access.generation(file);
        File previous = cache.lookup(file, identity);
        if (previous != null) return previous;
        if ((stagedBytes += file.length()) > 1024L * 1024 * 1024) throw new IOException("File staging exceeds 1 GiB; narrow selected paths");
        File result = newStage();
        String digest = WebDavFileIO.stage(file, result);
        cache.remember(file, identity, digest, result);
        return result;
    }
    private File newStage() throws IOException {
        File root = access.staging(); if (!root.isDirectory() && !root.mkdirs()) throw new IOException("Cannot create private sync staging");
        File result = File.createTempFile("payload-", ".stage", root); stages.add(result); return result;
    }
    private File recovery(File file) throws IOException {
        File root = new File(access.staging().getParentFile(), "webdav-file-recovery");
        if (!root.isDirectory() && !root.mkdirs()) throw new IOException("Cannot preserve local recovery copy");
        File[] existing = root.listFiles(); if (existing == null) throw new IOException("Cannot inspect local recovery storage");
        long retained = 0; for (File item : existing) retained += item.length();
        if (retained + file.length() > 1024L * 1024 * 1024 || existing.length >= 40000) throw new IOException("WebDAV recovery storage full; review retained originals before retry");
        File copy = File.createTempFile("original-", ".bin", root); WebDavFileIO.stage(file, copy);
        try (FileOutputStream out = new FileOutputStream(copy.getPath() + ".path")) { out.write(file.getCanonicalPath().getBytes(StandardCharsets.UTF_8)); out.getFD().sync(); }
        return copy;
    }
    private void checkApply() throws InterruptedIOException { check(); if (!applyAllowed.getAsBoolean()) throw new InterruptedIOException("WebDAV operation no longer allowed"); }
    private void check() throws InterruptedIOException { if (access.canceled() || Thread.currentThread().isInterrupted()) throw new InterruptedIOException("WebDAV canceled or private mode active"); }
    private static String safeError(Exception e) { return e instanceof IOException ? e.getMessage() : "storage or credential operation failed"; }
    private static boolean under(String path, String root) { return path.equals(root) || path.startsWith(root + "/"); }
    private static String preferenceName(String path) throws IOException {
        if (!path.startsWith("app/shared_prefs/")) return null;
        String name = path.substring("app/shared_prefs/".length());
        if (!name.endsWith(".xml") || name.contains("/")) throw new IOException("Invalid shared preference file");
        return name.substring(0, name.length() - 4);
    }
    private static String encode(String key) { return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(key.getBytes(StandardCharsets.UTF_8)); }
    private static String decode(String key) throws IOException {
        try { String value = new String(java.util.Base64.getUrlDecoder().decode(key), StandardCharsets.UTF_8); if (value.isEmpty() || !encode(value).equals(key)) throw new IOException("Invalid token key"); return value; }
        catch (IllegalArgumentException e) { throw new IOException("Invalid token key", e); }
    }
    private static String portable(String key) throws IOException {
        if (key.startsWith("file/shared/")) return "sdcard/" + key.substring(12);
        if (key.startsWith("file/mpv/")) return "app/files/mpv/" + key.substring(9);
        if (key.startsWith("file/wallpaper/")) return "app/files/" + key.substring(15);
        if (key.startsWith("file/login/")) return key.substring(11);
        throw new IOException("Unknown file kind");
    }
    private static String hash(WebDavItem item) throws IOException { try (InputStream in = input(item)) { return WebDavFileIO.copy(in, null); } }
    private static InputStream input(WebDavItem item) throws IOException { return item.file == null ? new ByteArrayInputStream(item.data) : new FileInputStream(item.file); }
    private static byte[] bytes(WebDavItem item) throws IOException {
        try (InputStream in = input(item); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192]; int count; while ((count = in.read(buffer)) != -1) { if (out.size() + count > 16 * 1024 * 1024) throw new IOException("Preference or token payload exceeds 16 MiB"); out.write(buffer, 0, count); } return out.toByteArray();
        }
    }
    private static String text(WebDavItem item) throws IOException { return new String(bytes(item), StandardCharsets.UTF_8); }
    synchronized void finish(boolean success) {
        if (success && applyAllowed.getAsBoolean() && !access.canceled() && !Thread.currentThread().isInterrupted())
            for (File file : successfulRecovery) if (file.exists()) file.delete();
        successfulRecovery.clear();
    }
    @Override public synchronized void close() {
        cache.clear();
        successfulRecovery.clear();
        for (File stage : stages) if (stage.exists()) stage.delete();
        stages.clear();
        stagedBytes = 0;
    }

    private static final class Source {
        final boolean app, login; final String kind, path; final WebDavModule module; final File root;
        Source(boolean app, boolean login, String kind, WebDavModule module, File root, String path) { this.app = app; this.login = login; this.kind = kind; this.module = module; this.root = root; this.path = path; }
        String key(String portable) {
            if (kind.equals("shared")) return "file/shared/" + portable.substring(7);
            if (kind.equals("mpv")) return "file/mpv/" + portable.substring("app/files/mpv/".length());
            if (kind.equals("wallpaper")) return "file/wallpaper/" + portable.substring("app/files/".length());
            return "file/login/" + portable;
        }
    }

    private static final class AndroidAccess implements Access {
        private java.util.function.BooleanSupplier allowed = () -> true;
        public void setApplyAllowed(java.util.function.BooleanSupplier allowed) { this.allowed = allowed; }
        private void checkAllowed() throws InterruptedIOException { if (!allowed.getAsBoolean() || canceled() || Thread.currentThread().isInterrupted()) throw new InterruptedIOException("WebDAV operation no longer allowed"); }
        public File app() { return new File(App.get().getApplicationInfo().dataDir); }
        public File shared() { return Path.root(); }
        public File staging() { return new File(App.get().getNoBackupFilesDir(), "webdav-file-stage"); }
        public String packageName() { return App.get().getPackageName(); }
        public List<String> sharedPaths(boolean spider, boolean custom) throws Exception {
            return SyncFiles.getUnionPathsStrict(spider ? configuredPaths() : null, spider, custom);
        }
        private String configuredPaths() throws IOException {
            try { return Prefers.getPrefers().getString("sync_paths", null); }
            catch (RuntimeException e) { throw new IOException("Shared paths unavailable"); }
        }
        public Set<String> explicitSharedPaths() throws Exception {
            String configured = configuredPaths();
            Set<String> paths = new HashSet<>();
            if (configured != null) for (String line : configured.split("[\r\n]+")) paths.add(line.trim());
            return paths;
        }
        public boolean sharedSourcePresent(File root, File path) throws Exception {
            try {
                String state = Environment.getExternalStorageState(root);
                if (!Environment.MEDIA_MOUNTED.equals(state) && !Environment.MEDIA_MOUNTED_READ_ONLY.equals(state))
                    throw new IOException("Shared storage unavailable");
                if (!root.isDirectory() || !root.canRead() || !root.canExecute()) throw new IOException("Shared storage unavailable");
                try {
                    StructStat entry = Os.lstat(path.getPath());
                    if (OsConstants.S_ISLNK(entry.st_mode)) throw new IOException("Symlink sync path blocked");
                    return true;
                }
                catch (ErrnoException e) {
                    if (e.errno == OsConstants.ENOENT && !path.equals(root)) return false;
                    throw new IOException("Shared source unavailable");
                }
            } catch (RuntimeException e) { throw new IOException("Shared storage unavailable"); }
        }
        public List<String> learned() throws Exception { return LoginStateSync.learnedPathsStrict(); }
        public boolean excludedShared(String path) { return SyncFiles.isExcludedFromStrictSync(path); }
        public boolean excludedLogin(String path) { return LoginStateSync.isExcludedFromStrictSync(path); }
        public String generation(File root) throws Exception { StructStat stat = Os.stat(root.getCanonicalPath()); return root.getCanonicalPath() + ":" + stat.st_dev + ":" + stat.st_ino; }
        public Map<String, String> tokens() throws Exception {
            JsonObject tokens = GitCloudTokenStore.exportTokensStrict(); Map<String, String> result = new TreeMap<>();
            for (String key : tokens.keySet()) result.put(key, tokens.get(key).getAsString()); return result;
        }
        public boolean token(String key, String expected, String replacement) throws Exception { checkAllowed(); return GitCloudTokenStore.applyTokenStrict(key, expected, replacement, () -> allowed.getAsBoolean() && !canceled()); }
        public Map<String, ?> preferences(String name) { return App.get().getSharedPreferences(name, Context.MODE_PRIVATE).getAll(); }
        public boolean preferences(String name, Map<String, ?> expected, Map<String, ?> replacement) throws Exception {
            SharedPreferences prefs = App.get().getSharedPreferences(name, Context.MODE_PRIVATE);
            synchronized (prefs) {
                if (WebDavFilePreferences.merge(prefs.getAll(), expected, replacement) == null) return false;
                SharedPreferences.Editor edit = prefs.edit();
                for (String key : expected.keySet()) if (!replacement.containsKey(key)) edit.remove(key);
                for (Map.Entry<String, ?> entry : replacement.entrySet()) {
                    Object value = entry.getValue(); String key = entry.getKey();
                    if (value instanceof String) edit.putString(key, (String) value);
                    else if (value instanceof Integer) edit.putInt(key, (Integer) value);
                    else if (value instanceof Long) edit.putLong(key, (Long) value);
                    else if (value instanceof Float) edit.putFloat(key, (Float) value);
                    else if (value instanceof Boolean) edit.putBoolean(key, (Boolean) value);
                    else if (value instanceof Set) { Set<String> set = new HashSet<>(); for (Object v : (Set<?>) value) set.add((String) v); edit.putStringSet(key, set); }
                    else throw new IOException("Unsupported preference type");
                }
                if (!prefs.getAll().equals(expected)) return false;
                checkAllowed();
                if (!edit.commit()) throw new IOException("Preference commit failed");
                return prefs.getAll().equals(replacement);
            }
        }
        public boolean canceled() { return Setting.isIncognito(); }
    }
}
