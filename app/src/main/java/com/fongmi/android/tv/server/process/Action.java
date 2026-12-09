package com.fongmi.android.tv.server.process;

import android.text.TextUtils;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.Constant;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.api.config.VodSiteCatalog;
import com.fongmi.android.tv.bean.Backup;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.bean.Device;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.Keep;
import com.fongmi.android.tv.bean.SyncOptions;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.event.CastEvent;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.event.ServerEvent;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.remote.RemoteStore;
import com.fongmi.android.tv.server.Nano;
import com.fongmi.android.tv.server.Server;
import com.fongmi.android.tv.server.impl.Process;
import com.fongmi.android.tv.service.PlaybackService;
import com.fongmi.android.tv.utils.FileUtil;
import com.fongmi.android.tv.utils.LoginStateSync;
import com.fongmi.android.tv.utils.MpvConfigSync;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.ProgressRequestBody;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.SyncFiles;
import com.fongmi.android.tv.utils.Task;
import com.github.catvod.net.OkHttp;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.utils.Path;

import java.io.File;
import java.io.FileInputStream;
import java.security.MessageDigest;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

import fi.iki.elonen.NanoHTTPD.IHTTPSession;
import fi.iki.elonen.NanoHTTPD.Response;
import okhttp3.FormBody;
import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.RequestBody;

public class Action implements Process {

    private static final MediaType ZIP = MediaType.parse("application/zip");
    private static final String APK_PART = "apk";

    @Override
    public boolean isRequest(IHTTPSession session, String url) {
        return url.startsWith("/action");
    }

    @Override
    public Response doResponse(IHTTPSession session, String url, Map<String, String> files) {
        return Nano.error(Response.Status.FORBIDDEN, "Secure LAN transport required");
    }

    public Response dispatchAuthorized(IHTTPSession session, String action, Map<String, String> files) {
        Verdict verdict = authorize(session, action);
        // 排查优先：合法与拒绝都记完整动作和参数，不做脱敏（此前专门处理过，别回退）。
        SpiderDebug.log("action", "%s do=%s params=%s",
                verdict.allowed() ? "allowed" : "denied:" + verdict.message(), action, session.getParms());
        if (!verdict.allowed()) return Nano.error(Response.Status.FORBIDDEN, "LAN action denied");
        // 名字跟着真实请求一起刷新（改名、换机型后这里会覆盖旧值）；未授权的请求走不到这一步。
        LanPeerStore.putName(LanActionGate.header(session.getHeaders(), LanActionGate.HEADER_DEVICE),
                LanActionGate.deviceName(session.getHeaders()));
        if ("sync".equals(action)) {
            Map<String, String> params = new java.util.HashMap<>(session.getParms());
            String sender = LanActionGate.header(session.getHeaders(), LanActionGate.HEADER_DEVICE);
            if (!legacyScopedRequest(params) && params.containsKey("device") && !"1".equals(params.get("mode"))) {
                try {
                    JsonObject callback = LanSyncProtocol.object(params.get("device"));
                    if (!sender.equals(LanSyncProtocol.string(callback.get("uuid"), "callback identity")))
                        return Nano.error(Response.Status.FORBIDDEN, "Callback device must match the paired sender");
                } catch (LanSyncProtocol.ProtocolException e) {
                    return Nano.error(Response.Status.BAD_REQUEST, e.getMessage());
                }
            }
            return onSync(params, files);
        }
        return doJob(action, session.getParms(), files);
    }

    /** Deny-by-default: the switch, the peer identity and the local write permission are checked here. */
    public Verdict authorize(IHTTPSession session, String action) {
        LanPairingController controller = LanPeers.get();
        String device = LanActionGate.header(session.getHeaders(), LanActionGate.HEADER_DEVICE);
        String credential = LanActionGate.header(session.getHeaders(), LanActionGate.HEADER_CREDENTIAL);
        boolean localWrite = controller.isEnabled() && isLocalWriteEnabled();
        return LanActionGate.decide(controller.authorize(action, device, credential, localWrite));
    }

    private static boolean isLocalWriteEnabled() {
        return LanPeerStore.isLocalWriteEnabled();
    }

    private Response doJob(String param, Map<String, String> params, Map<String, String> files) {
        return switch (param) {
            case "file" -> {
                onFile(params);
                yield Nano.ok();
            }
            case "push" -> {
                onPush(params);
                yield Nano.ok();
            }
            case "cast" -> {
                onCast(params);
                yield Nano.ok();
            }
            case "sync" -> onSync(params, files);
            case "apk" -> onApk(params, files);
            case "apk_url" -> onApkUrl(params);
            case "search" -> {
                onSearch(params);
                yield Nano.ok();
            }
            case "setting" -> {
                onSetting(params);
                yield Nano.ok();
            }
            case "refresh" -> {
                onRefresh(params);
                yield Nano.ok();
            }
            case "control" -> {
                onControl(params);
                yield Nano.ok();
            }
            case "danmaku" -> {
                onDanmaku(params);
                yield Nano.ok();
            }
            default -> Nano.ok();
        };
    }

    private void onFile(Map<String, String> params) {
        String path = params.get("path");
        if (TextUtils.isEmpty(path)) return;
        if (path.endsWith(".apk")) FileUtil.openFile(Path.local(path));
        else if (path.endsWith(".srt") || path.endsWith(".ssa") || path.endsWith(".ass")) RefreshEvent.subtitle(path);
        else ServerEvent.setting(path);
    }

    private void onPush(Map<String, String> params) {
        String url = params.get("url");
        if (TextUtils.isEmpty(url)) return;
        ServerEvent.push(url, params.get("name"));
    }

    private void onSearch(Map<String, String> params) {
        String word = params.get("word");
        if (TextUtils.isEmpty(word)) return;
        ServerEvent.search(word);
    }

    private void onSetting(Map<String, String> params) {
        String text = params.get("text");
        String name = params.get("name");
        if (TextUtils.isEmpty(text)) return;
        ServerEvent.setting(text, name);
    }

    private void onRefresh(Map<String, String> params) {
        String type = params.get("type");
        String path = params.get("path");
        String json = params.get("json");
        if (TextUtils.isEmpty(type)) return;
        switch (type) {
            case "home" -> RefreshEvent.home();
            case "live" -> RefreshEvent.live();
            case "detail" -> RefreshEvent.detail();
            case "player" -> RefreshEvent.player();
            case "category" -> RefreshEvent.category();
            case "danmaku" -> RefreshEvent.danmaku(path);
            case "subtitle" -> RefreshEvent.subtitle(path);
            case "vod" -> RefreshEvent.vod(Vod.objectFrom(json));
        }
    }

    private void onControl(Map<String, String> params) {
        String type = params.get("type");
        PlaybackService service = Server.get().getService();
        if (service == null || TextUtils.isEmpty(type)) return;
        switch (type) {
            case "play" -> App.post(() -> service.player().play());
            case "pause" -> App.post(() -> service.player().pause());
            case "stop" -> App.post(service::dispatchStop);
            case "prev" -> App.post(service::dispatchPrev);
            case "next" -> App.post(service::dispatchNext);
            case "repeat" -> App.post(service::dispatchRepeat);
            case "replay" -> App.post(service::dispatchReplay);
        }
    }

    private void onDanmaku(Map<String, String> params) {
        String text = params.get("text");
        PlaybackService service = Server.get().getService();
        if (service == null || TextUtils.isEmpty(text)) return;
        App.post(() -> service.player().sendDanmaku(text));
    }

    private void onCast(Map<String, String> params) {
        Config config = Config.objectFrom(params.get("config"));
        Device device = Device.objectFrom(params.get("device"));
        History history = History.objectFrom(params.get("history"));
        // 投屏自带播放信息（本地 SMB 描述符、纯推送直链）时不需要站源：
        // 绝不能把发送端的接口 Config.find 插进接收端数据库，更不该让它成为接收端的活动接口，
        // 否则接收端会被切到一个自己拉不到的接口，首页站源全空、报“配置取得失败”。
        if (history != null && history.isSelfContainedCast()) config = VodConfig.get().getConfig();
        CastEvent.post(Config.find(config), device, history);
    }

    private Response onSync(Map<String, String> params, Map<String, String> files) {
        try {
            String type = params.get("type");
            boolean force = Objects.equals(params.get("force"), "true");
            String mode = Objects.requireNonNullElse(params.get("mode"), "0");
            boolean success = true;
            if (params.get("device") != null && (mode.equals("0") || mode.equals("2"))) {
                Device device = Device.objectFrom(params.get("device"));
                if ("history".equals(type)) success = sendHistory(device, params);
                else if ("keep".equals(type)) success = sendKeep(device);
                else if ("backup".equals(type)) success = sendBackup(device, params);
            }
            if (mode.equals("0") || mode.equals("1")) {
                if ("history".equals(type)) syncHistory(params, force);
                else if ("keep".equals(type)) syncKeep(params, force);
                else if ("backup".equals(type)) syncBackup(params, files, force);
            }
            return success ? Nano.ok() : Nano.error(ResUtil.getString(R.string.sync_failed));
        } catch (Exception e) {
            SpiderDebug.log("sync", e);
            return Nano.error(Response.Status.BAD_REQUEST, "Sync validation or transfer failed; check compatible scope and pairing");
        }
    }

    private Response onApk(Map<String, String> params, Map<String, String> files) {
        File target = null;
        try {
            if (files == null || !files.containsKey(APK_PART)) throw new IllegalArgumentException("Missing APK file");
            String name = sanitizeApkName(params.get("name"));
            if (!name.toLowerCase(Locale.ROOT).endsWith(".apk")) throw new IllegalArgumentException("Invalid APK name");
            File source = new File(files.get(APK_PART));
            long expectedSize = parseLong(params.get("size"));
            if (!source.isFile() || source.length() <= 0) throw new IllegalArgumentException("Empty APK file");
            if (expectedSize > 0 && source.length() != expectedSize) throw new IllegalArgumentException("APK size mismatch");
            String expectedSha256 = params.get("sha256");
            if (!TextUtils.isEmpty(expectedSha256) && !expectedSha256.equalsIgnoreCase(sha256(source))) throw new IllegalArgumentException("APK checksum mismatch");
            if (App.get().getPackageManager().getPackageArchiveInfo(source.getAbsolutePath(), 0) == null) throw new IllegalArgumentException("Invalid APK package");
            long available = FileUtil.getAvailableStorageSpace(Path.cache());
            if (available > 0 && source.length() + 16L * 1024 * 1024 > available) throw new IllegalStateException("Insufficient storage");
            target = Path.cache("pushed-" + System.currentTimeMillis() + ".apk");
            Path.copy(source, target);
            if (target.length() != source.length()) throw new IllegalStateException("APK copy incomplete");
            File installFile = target;
            Device senderDevice = Device.objectFrom(params.get("device"));
            String sender = senderDevice == null ? "" : senderDevice.getName();
            SpiderDebug.log("apk-push", "received name=%s size=%d sender=%s", name, target.length(), sender);
            App.post(() -> {
                try {
                    FileUtil.openFile(installFile);
                } catch (Exception e) {
                    Path.clear(installFile);
                    Notify.show(e.getMessage());
                }
            });
            Task.schedule(() -> Path.clear(installFile), 30, TimeUnit.MINUTES);
            return Nano.ok("APK received");
        } catch (Exception e) {
            if (target != null) Path.clear(target);
            SpiderDebug.log("apk-push", e);
            return Nano.error(Response.Status.BAD_REQUEST, e.getMessage());
        }
    }

    private Response onApkUrl(Map<String, String> params) {
        try {
            Device senderDevice = Device.objectFrom(params.get("device"));
            String sender = senderDevice == null ? "" : senderDevice.getName();
            ApkUrlPush.StartResult result = ApkUrlPush.get().start(params.get("url"), sender);
            if (result == ApkUrlPush.StartResult.BUSY) return Nano.error(Response.Status.CONFLICT, ResUtil.getString(R.string.apk_push_url_busy));
            return Nano.ok("APK URL accepted");
        } catch (IllegalArgumentException e) {
            return Nano.error(Response.Status.BAD_REQUEST, e.getMessage());
        } catch (Exception e) {
            SpiderDebug.log("apk-push-url", e);
            return Nano.error(ResUtil.getString(R.string.apk_push_url_schedule_failed));
        }
    }

    private String sanitizeApkName(String name) {
        if (TextUtils.isEmpty(name)) return "app.apk";
        return name.replace('\\', '_').replace('/', '_').replace('\u0000', '_').trim();
    }

    private long parseLong(String value) {
        try {
            return Long.parseLong(value);
        } catch (Exception ignored) {
            return 0;
        }
    }

    private String sha256(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (FileInputStream input = new FileInputStream(file)) {
            byte[] buffer = new byte[64 * 1024];
            int count;
            while ((count = input.read(buffer)) != -1) digest.update(buffer, 0, count);
        }
        StringBuilder result = new StringBuilder();
        for (byte value : digest.digest()) result.append(String.format(Locale.ROOT, "%02x", value));
        return result.toString();
    }

    private boolean post(Device device, String type, FormBody.Builder body) {
        return post(device, type, body.build());
    }

    private boolean post(Device device, String type, RequestBody body) {
        try {
            try (okhttp3.Response response = OkHttp.newCall(OkHttp.client(Constant.TIMEOUT_SYNC_TRANSFER), device.getIp().concat("/action?do=sync&mode=0&type=" + type), body).execute()) {
                if (response.isSuccessful()) return true;
                throw new IllegalStateException(response.message());
            }
        } catch (Exception e) {
            App.post(() -> Notify.show(e.getMessage()));
            return false;
        }
    }

    private boolean sendHistory(Device device, Map<String, String> params) {
        try {
            Config config = Config.find(Config.objectFrom(params.get("config")));
            if (config.getUrl() == null) config = Config.vod();
            FormBody.Builder body = new FormBody.Builder();
            body.add("config", config.toString());
            body.add("targets", App.gson().toJson(History.get(config.getId())));
            return post(device, "history", body);
        } catch (Exception e) {
            App.post(() -> Notify.show(e.getMessage()));
            return false;
        }
    }

    private boolean sendKeep(Device device) {
        try {
            FormBody.Builder body = new FormBody.Builder();
            body.add("targets", App.gson().toJson(Keep.getVod()));
            body.add("configs", App.gson().toJson(Config.findUrls()));
            return post(device, "keep", body);
        } catch (Exception e) {
            App.post(() -> Notify.show(e.getMessage()));
            return false;
        }
    }

    private boolean sendBackup(Device device, Map<String, String> params) {
        try {
            SyncOptions options = SyncOptions.objectFrom(params.get("options"));
            SyncFiles.Archive archive = SyncFiles.hasPaths(options) ? SyncFiles.createArchive(SyncFiles.getPaths(options)) : null;
            MpvConfigSync.Archive mpvArchive = options.isMpvConfig() ? MpvConfigSync.createArchive() : null;
            LoginStateSync.Archive loginArchive = options.isLoginState() ? LoginStateSync.createArchive() : null;
            try {
                return post(device, "backup", getBackupBody(options, archive, mpvArchive, loginArchive));
            } finally {
                if (archive != null) archive.delete();
                if (mpvArchive != null) mpvArchive.delete();
                if (loginArchive != null) loginArchive.delete();
            }
        } catch (Exception e) {
            App.post(() -> Notify.show(e.getMessage()));
            return false;
        }
    }

    private RequestBody getBackupBody(SyncOptions options, SyncFiles.Archive archive, MpvConfigSync.Archive mpvArchive, LoginStateSync.Archive loginArchive) {
        if (archive == null && mpvArchive == null && loginArchive == null) {
            FormBody.Builder body = new FormBody.Builder();
            body.add("options", options.toString());
            body.add("backup", Backup.create(options).toString());
            if (options.isRemoteRelay()) body.add("remoteRelay", RemoteStore.exportRelayConfig());
            return body.build();
        }
        MultipartBody.Builder body = new MultipartBody.Builder().setType(MultipartBody.FORM);
        body.addFormDataPart("options", options.toString());
        body.addFormDataPart("backup", Backup.create(options).toString());
        if (options.isRemoteRelay()) body.addFormDataPart("remoteRelay", RemoteStore.exportRelayConfig());
        if (archive != null) body.addFormDataPart(SyncFiles.PART_NAME, archive.getFile().getName(), new ProgressRequestBody(archive.getFile(), ZIP, null));
        if (mpvArchive != null) body.addFormDataPart(MpvConfigSync.PART_NAME, mpvArchive.getFile().getName(), new ProgressRequestBody(mpvArchive.getFile(), ZIP, null));
        if (loginArchive != null) body.addFormDataPart(LoginStateSync.PART_NAME, loginArchive.getFile().getName(), new ProgressRequestBody(loginArchive.getFile(), ZIP, null));
        return body.build();
    }

    private void syncBackup(Map<String, String> params, Map<String, String> files, boolean force) {
        Backup backup = Backup.objectFrom(params.get("backup"));
        SyncOptions options = SyncOptions.objectFrom(params.get("options"));
        if (SyncFiles.hasPaths(options) && files.containsKey(SyncFiles.PART_NAME)) {
            File archive = new File(files.get(SyncFiles.PART_NAME));
            try {
                SyncFiles.restoreArchive(archive);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            } finally {
                Path.clear(archive);
            }
        }
        if (options.isMpvConfig() && files.containsKey(MpvConfigSync.PART_NAME)) {
            File archive = new File(files.get(MpvConfigSync.PART_NAME));
            try {
                MpvConfigSync.restoreArchive(archive);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            } finally {
                Path.clear(archive);
            }
        }
        if (options.isLoginState() && files.containsKey(LoginStateSync.PART_NAME)) {
            File archive = new File(files.get(LoginStateSync.PART_NAME));
            try {
                LoginStateSync.restoreArchive(archive);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            } finally {
                Path.clear(archive);
            }
        }
        backup.restore(options, force);
        if (options.isRemoteRelay()) RemoteStore.importRelayConfig(params.get("remoteRelay"));
        App.post(() -> Notify.show(R.string.sync_receive_success));
    }

    public void syncHistory(Map<String, String> params, boolean force) {
        List<History> targets = History.arrayFrom(params.get("targets"));
        if (isScopedHistoryPush(params)) {
            pushScopedHistory(params.get("configKey"), targets, force);
            return;
        }
        Config config = Config.find(Config.objectFrom(params.get("config")));
        if (config.getUrl() == null) return;
        if (config.getUrl().equals(VodConfig.getUrl())) {
            if (force) History.delete(config.getId());
            History.sync(targets);
            RefreshEvent.history();
        } else {
            VodConfig.load(config, getCallback(targets, force, config.getId()));
        }
    }

    /**
     * 新协议：按配置标识把历史推送到<b>那一个源</b>。
     *
     * <p>不读也不新建 config 行之外的任何状态：不调用 VodConfig.load（那会把安卓端当前
     * 激活源切走，用户明确要求安卓只当运行容器），历史直接写目标配置的 cid。
     */
    static void pushScopedHistory(String configKey, List<History> targets, boolean force) {
        pushScopedHistory(VodSiteCatalog.findConfig(configKey), targets, force, SCOPED_SINK);
    }

    /**
     * 落库接缝：cid 只由解析出的配置决定，绝不读 VodConfig.getCid()。
     *
     * <p>抽出接缝是为了让单测能在不碰 Room 的前提下断言"写到了哪个 cid"——这正是
     * 桥接推送唯一要保证的契约，也是改回激活配置 cid 时唯一会变红的地方。
     */
    static void pushScopedHistory(Config config, List<History> targets, boolean force, ScopedHistorySink sink) {
        int cid = config.getId();
        if (force) sink.clear(cid);
        sink.write(cid, targets);
        sink.refresh();
    }

    /** 历史落库动作。生产实现直接写 Room；单测替换成记录器。 */
    interface ScopedHistorySink {

        void clear(int cid);

        void write(int cid, List<History> targets);

        void refresh();
    }

    private static final ScopedHistorySink SCOPED_SINK = new ScopedHistorySink() {
        @Override
        public void clear(int cid) {
            History.delete(cid);
        }

        @Override
        public void write(int cid, List<History> targets) {
            History.syncTo(cid, targets);
        }

        @Override
        public void refresh() {
            RefreshEvent.history();
        }
    };

    /** configKey 非空即走按源隔离的新协议；空则表示旧客户端，仍按 config.url 解析。 */
    static boolean isScopedHistoryPush(Map<String, String> params) {
        if (params == null) return false;
        String key = params.get("configKey");
        return key != null && !key.trim().isEmpty();
    }

    private Callback getCallback(List<History> targets, boolean force, int cid) {
        return new Callback() {
            @Override
            public void success() {
                if (force) History.delete(cid);
                History.sync(targets);
                RefreshEvent.history();
            }

            @Override
            public void error(String msg) {
                Notify.show(msg);
            }
        };
    }

    private void syncKeep(Map<String, String> params, boolean force) {
        List<Keep> targets = Keep.arrayFrom(params.get("targets"));
        List<Config> configs = Config.arrayFrom(params.get("configs"));
        if (TextUtils.isEmpty(VodConfig.getUrl()) && !configs.isEmpty()) {
            VodConfig.load(Config.find(configs.get(0)), getCallback(configs, targets, force));
        } else {
            if (force) Keep.deleteAll();
            Keep.sync(configs, targets);
            RefreshEvent.keep();
        }
    }

    private Callback getCallback(List<Config> configs, List<Keep> targets, boolean force) {
        return new Callback() {
            @Override
            public void success() {
                if (force) Keep.deleteAll();
                Keep.sync(configs, targets);
                RefreshEvent.keep();
            }

            @Override
            public void error(String msg) {
                Notify.show(msg);
            }
        };
    }
}
