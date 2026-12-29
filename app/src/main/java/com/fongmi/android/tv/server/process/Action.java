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
import com.fongmi.android.tv.server.LanActionGate;
import com.fongmi.android.tv.server.LanClient;
import com.fongmi.android.tv.server.LanSyncProtocol;
import com.google.gson.JsonObject;
import com.google.gson.JsonArray;
import com.fongmi.android.tv.server.LanAccess;
import com.fongmi.android.tv.server.LanActionGate.Verdict;
import com.fongmi.android.tv.server.LanPeerAuthorization;
import com.fongmi.android.tv.server.LanPairingController;
import com.fongmi.android.tv.server.LanPeerStore;
import com.fongmi.android.tv.server.LanPeers;
import com.fongmi.android.tv.server.Nano;
import com.fongmi.android.tv.server.Server;
import com.fongmi.android.tv.service.PlaybackService;
import com.fongmi.android.tv.utils.FileUtil;
import com.fongmi.android.tv.utils.LoginStateSync;
import com.fongmi.android.tv.utils.MpvConfigSync;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.SubtitleFile;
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

public class Action {

    private static final MediaType ZIP = MediaType.parse("application/zip");
    private static final String APK_PART = "apk";

    /**
     * 明文端 {@code /action} 的路径判据。
     *
     * <p>这里与 {@link com.fongmi.android.tv.server.LanTlsPolicy#rejectPlaintext} 的分工：{@code /action} 不再被明文策略一律拒绝，
     * 交由 {@link #handlePlaintext} 做设备级授权判定；{@code /lan/pair} 仍只在 TLS 端口。
     */
    public static boolean isActionPath(String url) {
        if (url == null) return false;
        int q = url.indexOf('?');
        String path = q >= 0 ? url.substring(0, q) : url;
        return path.startsWith("/action");
    }

    /**
     * 明文端推送分派。
     *
     * <p>判据只有一套「局域网控制授权」：设备级判定（开关 + 已配对 + 凭据，或来源地址是配对时记过的地址 /
     * 本机回环）由 {@link LanAccess#check} 给出，已配对设备一律放行，未配对设备拒绝；动作本身只校验是否已知。
     * 明文与 HTTPS 共用同一套内核，不再按动作类别加第二道门。
     */
    public Response handlePlaintext(IHTTPSession session, String url, Map<String, String> files) {
        String action = session.getParms().get("do");
        // sync 要校验回调里的配对身份（见 dispatchAuthorized），明文端没有那道校验，仍只走 HTTPS。
        if ("sync".equals(action)) return Nano.error(Response.Status.FORBIDDEN, "Secure LAN transport required");
        Verdict denied = LanAccess.check(session);
        if (denied == null && !LanPeerAuthorization.knownAction(action)) {
            denied = LanActionGate.decide(LanPeerAuthorization.Decision.UNKNOWN_ACTION);
        }
        // 排查优先：合法与拒绝都记完整动作、来源和参数，不做脱敏（此前专门处理过，别回退）。
        SpiderDebug.log("action", "plaintext:%s do=%s from=%s params=%s",
                denied == null ? "allowed" : "denied:" + denied.message(), action,
                session.getRemoteIpAddress(), session.getParms());
        if (denied != null) {
            Response.Status status = Response.Status.lookup(denied.status());
            return Nano.error(status == null ? Response.Status.FORBIDDEN : status, "LAN action denied: " + denied.message());
        }
        // 名字和地址跟着真实请求一起刷新；未授权的请求走不到这一步。
        String device = LanActionGate.header(session.getHeaders(), LanActionGate.HEADER_DEVICE);
        LanPeerStore.putName(device, LanActionGate.deviceName(session.getHeaders()));
        LanPeerStore.putAddress(device, session.getRemoteIpAddress());
        return doJob(action, session.getParms(), files);
    }

    public Response dispatchAuthorized(IHTTPSession session, String action, Map<String, String> files) {
        Verdict verdict = authorize(session, action);
        // 排查优先：合法与拒绝都记完整动作和参数，不做脱敏（此前专门处理过，别回退）。
        SpiderDebug.log("action", "%s do=%s params=%s",
                verdict.allowed() ? "allowed" : "denied:" + verdict.message(), action, session.getParms());
        if (!verdict.allowed()) return Nano.error(Response.Status.FORBIDDEN, "LAN action denied");
        // 名字跟着真实请求一起刷新（改名、换机型后这里会覆盖旧值）；未授权的请求走不到这一步。
        String sender = LanActionGate.header(session.getHeaders(), LanActionGate.HEADER_DEVICE);
        LanPeerStore.putName(sender, LanActionGate.deviceName(session.getHeaders()));
        // 记住这台已配对设备最近一次请求的来源地址：手机浏览器打开本机网页时不带凭据，
        // 明文端靠这个地址把请求对应回「已配对设备」，否则已配对设备也会被当成未授权拒掉。
        LanPeerStore.putAddress(sender, session.getRemoteIpAddress());
        if ("sync".equals(action)) {
            Map<String, String> params = new java.util.HashMap<>(session.getParms());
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

    /** Deny-by-default: 开关与配对身份是唯一判据，与动作类别无关；本机自己先放行。 */
    public Verdict authorize(IHTTPSession session, String action) {
        // 时序：本机（回环或本机网卡地址）最先放行，先于开关与配对判定——本机走 TLS 端口也不能被自己挡住。
        if (LanAccess.isLocalOrigin(session.getRemoteIpAddress()))
            return LanActionGate.decide(LanPeerAuthorization.Decision.ALLOW);
        LanPairingController controller = LanPeers.get();
        String device = LanActionGate.header(session.getHeaders(), LanActionGate.HEADER_DEVICE);
        String credential = LanActionGate.header(session.getHeaders(), LanActionGate.HEADER_CREDENTIAL);
        return LanActionGate.decide(controller.authorize(action, device, credential));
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
            case "refresh" -> onRefresh(params);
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
        else if (SubtitleFile.isSubtitle(path)) RefreshEvent.subtitle(path);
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
        com.github.catvod.crawler.SpiderDebug.log("hiker", "网页设定提交到达 nameLen=%d textLen=%d",
                name == null ? 0 : name.length(), text == null ? 0 : text.length());
        if (TextUtils.isEmpty(text)) return;
        ServerEvent.setting(text, name);
    }

    private Response onRefresh(Map<String, String> params) {
        String type = params.get("type");
        String path = params.get("path");
        String json = params.get("json");
        if (TextUtils.isEmpty(type)) return Nano.ok();
        switch (type) {
            case "home" -> {
                RefreshEvent.homeContent(params.get("siteKey"));
                return Nano.ok("home");
            }
            case "live" -> RefreshEvent.live();
            case "detail" -> RefreshEvent.detail();
            case "player" -> RefreshEvent.player();
            case "category" -> RefreshEvent.category();
            case "danmaku" -> RefreshEvent.danmaku(path);
            case "subtitle" -> RefreshEvent.subtitle(path);
            case "vod" -> RefreshEvent.vod(Vod.objectFrom(json));
        }
        return Nano.ok();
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

    private static boolean legacyScopedRequest(Map<String, String> params) {
        return !params.containsKey("syncProtocol") && "history".equals(params.get("type")) && isScopedHistoryPush(params);
    }

    private Response onScopedSync(Map<String, String> params) {
        try {
            boolean force = Objects.equals(params.get("force"), "true");
            String mode = Objects.requireNonNullElse(params.get("mode"), "0");
            boolean success = true;
            if (params.get("device") != null && (mode.equals("0") || mode.equals("2"))) {
                Device device = Device.objectFrom(params.get("device"));
                if (device == null || !LanClient.paired(device.getUuid())) return Nano.error(Response.Status.FORBIDDEN, "Reciprocal LAN pairing required");
                Map<String, String> callback = new java.util.HashMap<>(params);
                callback.put("callbackMarker", "");
                success = sendHistory(device, callback, force);
            }
            if (mode.equals("0") || mode.equals("1")) syncHistory(params, force);
            return success ? Nano.ok() : Nano.error(ResUtil.getString(R.string.sync_failed));
        } catch (Exception e) { return Nano.error(ResUtil.getString(R.string.sync_failed)); }
    }

    private Response onSync(Map<String, String> params, Map<String, String> files) {
        try {
            if (legacyScopedRequest(params)) return onScopedSync(params);
            boolean legacy = LanSyncProtocol.legacyMarker(params.get("syncProtocol"));
            String type = params.get("type");
            String mode = Objects.requireNonNullElse(params.get("mode"), "0");
            if (!List.of("0", "1", "2").contains(mode) || !List.of("backup", "history", "keep").contains(Objects.toString(type, ""))) throw LanSyncProtocol.invalid("mode/type");
            if (params.containsKey("force") && !List.of("true", "false").contains(params.get("force"))) throw LanSyncProtocol.invalid("force");
            boolean force = "true".equals(params.get("force"));
            if (legacy && force) throw LanSyncProtocol.incompatible("Legacy sync is merge-only; disable force");
            SyncOptions options = "backup".equals(type)
                    ? SyncOptions.fromSync(LanSyncProtocol.options(params.get("options"), legacy))
                    : SyncOptions.fromSync(LanSyncProtocol.options("{\"" + type + "\":true}", legacy));
            if (!"backup".equals(type) && params.containsKey("options")) {
                JsonObject requested = LanSyncProtocol.options(params.get("options"), legacy);
                if (!requested.equals(options.syncJson())) throw LanSyncProtocol.incompatible("Single-domain sync only accepts its selected domain");
            }
            LanSyncProtocol.requireSelection(options.syncJson());
            if (mode.equals("2") && "history".equals(type)) LanSyncProtocol.config(params.get("config"));
            options.basicSync(legacy);
            validateParts(params, files, options, legacy);
            if (mode.equals("2") && files != null && !files.isEmpty()) throw LanSyncProtocol.invalid("callback-only file");
            Backup incoming = null;
            if (!mode.equals("2")) {
                incoming = "backup".equals(type) ? Backup.fromSync(params.get("backup"), options) : singleBackup(type, params, options);
            }
            if (mode.equals("2")) {
                if (params.containsKey("backup")) Backup.fromSync(params.get("backup"), options);
                if (params.containsKey("targets")) singleBackup(type, params, options);
            }
            Device device = null;
            if (!mode.equals("1")) {
                JsonObject raw = LanSyncProtocol.object(params.get("device"));
                LanSyncProtocol.string(raw.get("uuid"), "callback device");
                device = Device.objectFrom(raw.toString());
                if (device == null || !LanClient.paired(device.getUuid())) return Nano.error(Response.Status.FORBIDDEN, "Reciprocal LAN pairing required");
                LanSyncProtocol.Peer peer = LanClient.negotiate(OkHttp.client(Constant.TIMEOUT_SYNC_TRANSFER), device.getIp(), device.getUuid());
                JsonObject selected = peer.select(options.syncJson());
                if (peer.legacy && "backup".equals(type)) LanSyncProtocol.requireLegacyConfig(selected);
                if (!LanSyncProtocol.excluded(options.syncJson(), selected).isEmpty()) throw LanSyncProtocol.incompatible("Callback peer supports fewer selected items; choose only shared basic items");
                if (force && (peer.legacy || !peer.features.containsAll(LanSyncProtocol.FEATURES))) throw LanSyncProtocol.incompatible("Compatibility callback is merge-only; disable force");
                params = new java.util.HashMap<>(params);
                params.put("options", selected.toString());
                params.put("callbackMarker", peer.marker());
                params.put("callbackBasic", String.valueOf(peer.legacy));
                if (peer.legacy) params.put("callbackMapping",LanClient.readLegacyMapping(OkHttp.client(Constant.TIMEOUT_SYNC_TRANSFER),device.getIp(),device.getUuid(),() -> true).toString());
            }
            if (incoming != null) incoming.preflightSync();
            boolean skippedLegacyFiles=legacy && files!=null && files.containsKey(SyncFiles.PART_NAME);
            if (skippedLegacyFiles) Path.clear(new File(files.get(SyncFiles.PART_NAME)));
            if (device != null) {
                boolean success = "history".equals(type) ? sendHistory(device, params, force)
                        : "keep".equals(type) ? sendKeep(device, params, force) : sendBackup(device, params, force);
                if (!success) return Nano.error(Response.Status.CONFLICT, "Sync callback failed; check reciprocal pairing, compatible scope and local write permission");
            }
            if (incoming != null) {
                if ("backup".equals(type)) syncBackup(params, files, force, incoming, options);
                else incoming.restoreSync(force);
            }
            return skippedLegacyFiles ? Nano.ok("Basic sync complete; skipped legacy files") : Nano.ok();
        } catch (LanSyncProtocol.ProtocolException e) {
            return Nano.error(e.status == 409 ? Response.Status.CONFLICT : Response.Status.BAD_REQUEST, e.getMessage());
        } catch (Exception e) {
            SpiderDebug.log("sync", e);
            return Nano.error(Response.Status.BAD_REQUEST, "Sync validation or transfer failed; check compatible scope and pairing");
        }
    }

    private static void validateParts(Map<String, String> params, Map<String, String> files, SyncOptions options, boolean legacy) {
        if (files == null) files = Map.of();
        Map<String, Boolean> allowed = Map.of(SyncFiles.PART_NAME, options.hasSyncFiles(), MpvConfigSync.PART_NAME, options.isMpvConfig(), LoginStateSync.PART_NAME, options.isLoginState());
        for (String part : files.keySet()) {
            if (legacy && SyncFiles.PART_NAME.equals(part)) continue;
            if (legacy || !Boolean.TRUE.equals(allowed.get(part))) throw LanSyncProtocol.incompatible("Unexpected sync file; choose only supported items");
        }
        if (params.containsKey("remoteRelay")) {
            if (!options.isRemoteRelay() || legacy) throw LanSyncProtocol.incompatible("Remote relay was not selected");
            JsonObject relay = LanSyncProtocol.object(params.get("remoteRelay"));
            JsonArray profiles = LanSyncProtocol.array(relay.get("profiles") == null ? null : relay.get("profiles").toString());
            for (var value : profiles) {
                if (!value.isJsonObject()) throw LanSyncProtocol.invalid("relay profile");
                JsonObject profile = value.getAsJsonObject();
                LanSyncProtocol.string(profile.get("serverUrl"), "relay URL");
                if (profile.has("serverOrigin")) LanSyncProtocol.string(profile.get("serverOrigin"), "relay origin");
                if (profile.has("enabled")) LanSyncProtocol.bool(profile.get("enabled"), "relay enabled");
                if (profile.has("keepOnline")) LanSyncProtocol.bool(profile.get("keepOnline"), "relay keepOnline");
            }
        }
    }

    private static Backup singleBackup(String type, Map<String, String> params, SyncOptions options) {
        JsonObject root = new JsonObject();
        JsonArray targets = LanSyncProtocol.array(params.get("targets")); root.add(type, targets);
        JsonArray configs;
        if ("keep".equals(type)) configs = LanSyncProtocol.array(params.get("configs"));
        else {
            configs = new JsonArray();
            if (isScopedHistoryPush(params)) {
                Config scoped = VodSiteCatalog.findConfig(params.get("configKey"));
                if (scoped == null) throw LanSyncProtocol.invalid("config scope");
                configs.add(LanSyncProtocol.object(scoped.toString()));
                for (var target : targets) if (target.isJsonObject()) target.getAsJsonObject().addProperty("cid", scoped.getId());
            } else configs.add(LanSyncProtocol.object(params.get("config")));
        }
        root.add("config", configs); return Backup.fromSync(root.toString(), options);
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

    private boolean post(Device device, String type, FormBody.Builder body, boolean force, String marker) {
        return post(device, type, body.build(), force, marker);
    }

    private boolean post(Device device, String type, RequestBody body, boolean force, String marker) {
        try {
            try (okhttp3.Response response = LanClient.newCall(OkHttp.client(Constant.TIMEOUT_SYNC_TRANSFER), device.getIp().concat("/action?do=sync&mode=1&type=" + type + "&force=" + force + marker), device.getUuid(), body).execute()) {
                if (response.isSuccessful()) return true;
                throw new IllegalStateException(response.message());
            }
        } catch (Exception e) {
            App.post(() -> Notify.show(e.getMessage()));
            return false;
        }
    }

    private boolean sendHistory(Device device, Map<String, String> params, boolean force) {
        try {
            Config config;
            if (legacyScopedRequest(params)) {
                config = Config.find(Config.objectFrom(params.get("config")));
                if (config.getUrl() == null) config = Config.vod();
            } else {
                JsonObject raw = LanSyncProtocol.config(params.get("config"));
                String key = raw.has("interfaceKey") && !raw.get("interfaceKey").isJsonNull() ? raw.get("interfaceKey").getAsString() : "";
                config = key.isEmpty() ? null : com.fongmi.android.tv.db.AppDatabase.get().getConfigDao().findByInterfaceKey(key,raw.get("type").getAsInt());
                if (config == null) config = com.fongmi.android.tv.db.AppDatabase.get().getConfigDao().find(raw.get("url").getAsString(),raw.get("type").getAsInt());
                if (config == null) throw LanSyncProtocol.incompatible("Unknown history interface; add the matching interface locally first");
            }
            FormBody.Builder body = new FormBody.Builder();
            JsonArray configs=new JsonArray(); configs.add(LanSyncProtocol.config(config.toString()));
            JsonObject data=new JsonObject(); data.add("config",configs); data.add("history",App.gson().toJsonTree(History.get(config.getId())));
            if (params.containsKey("callbackMapping")) data=LanSyncProtocol.projectLegacy(data,LanSyncProtocol.configMapping(params.get("callbackMapping")));
            body.add("config",data.getAsJsonArray("config").get(0).toString());
            body.add("targets",data.get("history").toString());
            return post(device, "history", body, force, params.get("callbackMarker"));
        } catch (Exception e) {
            App.post(() -> Notify.show(e.getMessage()));
            return false;
        }
    }

    private boolean sendKeep(Device device, Map<String, String> params, boolean force) {
        try {
            FormBody.Builder body = new FormBody.Builder();
            JsonObject data=new JsonObject(); data.add("config",App.gson().toJsonTree(Config.findUrls())); data.add("keep",App.gson().toJsonTree(Keep.getVod()));
            if (params.containsKey("callbackMapping")) data=LanSyncProtocol.projectLegacy(data,LanSyncProtocol.configMapping(params.get("callbackMapping")));
            body.add("targets",data.get("keep").toString());
            body.add("configs",data.get("config").toString());
            return post(device, "keep", body, force, params.get("callbackMarker"));
        } catch (Exception e) {
            App.post(() -> Notify.show(e.getMessage()));
            return false;
        }
    }

    private boolean sendBackup(Device device, Map<String, String> params, boolean force) {
        try {
            SyncOptions options = SyncOptions.fromSync(LanSyncProtocol.options(params.get("options"), false)).basicSync(Boolean.parseBoolean(params.get("callbackBasic")));
            String backupJson = params.containsKey("callbackMapping") ? Backup.createSync(options).legacyJson(LanSyncProtocol.configMapping(params.get("callbackMapping"))) : Backup.createSync(options).toString();
            SyncFiles.Archive archive = options.hasSyncFiles() ? SyncFiles.createArchive(SyncFiles.getPaths(options)) : null;
            MpvConfigSync.Archive mpvArchive = options.isMpvConfig() ? MpvConfigSync.createArchive() : null;
            LoginStateSync.Archive loginArchive = options.isLoginState() ? LoginStateSync.createArchive() : null;
            try {
                return post(device, "backup", getBackupBody(options, archive, mpvArchive, loginArchive, backupJson), force, params.get("callbackMarker"));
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

    private RequestBody getBackupBody(SyncOptions options, SyncFiles.Archive archive, MpvConfigSync.Archive mpvArchive, LoginStateSync.Archive loginArchive, String backupJson) {
        if (archive == null && mpvArchive == null && loginArchive == null) {
            FormBody.Builder body = new FormBody.Builder();
            body.add("options", options.toString());
            body.add("backup", backupJson);
            if (options.isRemoteRelay()) body.add("remoteRelay", RemoteStore.exportRelayConfig());
            return body.build();
        }
        MultipartBody.Builder body = new MultipartBody.Builder().setType(MultipartBody.FORM);
        body.addFormDataPart("options", options.toString());
        body.addFormDataPart("backup", backupJson);
        if (options.isRemoteRelay()) body.addFormDataPart("remoteRelay", RemoteStore.exportRelayConfig());
        if (archive != null) body.addFormDataPart(SyncFiles.PART_NAME, archive.getFile().getName(), new ProgressRequestBody(archive.getFile(), ZIP, null));
        if (mpvArchive != null) body.addFormDataPart(MpvConfigSync.PART_NAME, mpvArchive.getFile().getName(), new ProgressRequestBody(mpvArchive.getFile(), ZIP, null));
        if (loginArchive != null) body.addFormDataPart(LoginStateSync.PART_NAME, loginArchive.getFile().getName(), new ProgressRequestBody(loginArchive.getFile(), ZIP, null));
        return body.build();
    }

    private void syncBackup(Map<String, String> params, Map<String, String> files, boolean force, Backup backup, SyncOptions options) {
        Map<String, String> parts = files == null ? Map.of() : files;
        if (options.isBasicSync() && parts.containsKey(SyncFiles.PART_NAME)) {
            Path.clear(new File(parts.get(SyncFiles.PART_NAME)));
            App.post(() -> Notify.show(R.string.sync_compat_skipped_files));
        }
        restoreSyncArchives(parts,options,(name,archive) -> {
            if (SyncFiles.PART_NAME.equals(name)) SyncFiles.restoreArchive(archive);
            else if (MpvConfigSync.PART_NAME.equals(name)) MpvConfigSync.restoreArchive(archive);
            else LoginStateSync.restoreArchive(archive);
        });
        backup.restoreSync(force);
        if (options.isRemoteRelay()) RemoteStore.importRelayConfig(params.get("remoteRelay"));
        App.post(() -> Notify.show(R.string.sync_receive_success));
    }

    private static void restoreSyncArchives(Map<String,String> files,SyncOptions options,SyncArchiveRestore restore) {
        restoreSyncArchive(files,SyncFiles.PART_NAME,options.hasSyncFiles(),restore);
        restoreSyncArchive(files,MpvConfigSync.PART_NAME,options.isMpvConfig(),restore);
        restoreSyncArchive(files,LoginStateSync.PART_NAME,options.isLoginState(),restore);
    }

    private static void restoreSyncArchive(Map<String, String> files, String name, boolean selected, SyncArchiveRestore restore) {
        String path = files.get(name);
        if (!selected || path == null) return;
        File archive = new File(path);
        try { restore.restore(name,archive); }
        catch (Exception e) { throw new IllegalArgumentException("Invalid sync archive", e); }
        finally { Path.clear(archive); }
    }

    private interface SyncArchiveRestore {
        void restore(String name,File archive) throws Exception;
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
