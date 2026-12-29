package com.fongmi.android.tv.server;

import com.fongmi.android.tv.api.config.LiveConfig;
import com.fongmi.android.tv.bean.Device;
import com.fongmi.android.tv.server.impl.Process;
import com.fongmi.android.tv.server.process.Action;
import com.fongmi.android.tv.server.process.Cache;
import com.fongmi.android.tv.server.process.DebugLogs;
import com.fongmi.android.tv.server.process.DriveCheck;
import com.fongmi.android.tv.server.process.HikerProxy;
import com.fongmi.android.tv.server.process.Local;
import com.fongmi.android.tv.server.process.M3u8;
import com.fongmi.android.tv.server.process.Manage;
import com.fongmi.android.tv.server.process.Media;
import com.fongmi.android.tv.server.process.Parse;
import com.fongmi.android.tv.server.process.PlaybackHistoryApi;
import com.fongmi.android.tv.server.process.PlaybackProgressApi;
import com.fongmi.android.tv.server.process.PlaybackRecordApi;
import com.fongmi.android.tv.server.process.Proxy;
import com.fongmi.android.tv.server.process.CatMessage;
import com.fongmi.android.tv.server.process.ConfigImport;
import com.fongmi.android.tv.server.process.RemoteTrustSetup;
import com.fongmi.android.tv.server.process.SpiderApi;
import com.fongmi.android.tv.server.process.VodApi;
import com.fongmi.android.tv.server.process.Voice;
import com.fongmi.android.tv.server.process.WebResourceGateway;
import com.fongmi.android.tv.server.webplayer.WebPlayerApi;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.utils.Asset;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import fi.iki.elonen.NanoHTTPD;

public class Nano extends NanoHTTPD {

    private static final String INDEX = "index.html";

    private List<Process> process;
    private volatile Process mesh;
    /** 明文端 /action 的分派器；不进 process 列表，因为它要读 body 里的 do 才能走授权判定。 */
    private final Action action = new Action();

    public void setMesh(Process handler) {
        mesh = handler;
    }

    public Nano(int port) {
        super(port);
        addProcess();
    }

    private void addProcess() {
        process = new ArrayList<>();
        process.add(new Cache());
        process.add(new DebugLogs());
        process.add(new DriveCheck());
        process.add(new HikerProxy());
        process.add(new Local());
        process.add(new M3u8());
        process.add(new Manage());
        process.add(new Media());
        process.add(new Parse());
        process.add(new PlaybackProgressApi());
        process.add(new PlaybackHistoryApi());
        process.add(new PlaybackRecordApi());
        process.add(new Proxy());
        process.add(new CatMessage());
        process.add(new RemoteTrustSetup());
        process.add(new SpiderApi());
        process.add(new VodApi());
        process.add(new Voice());
        process.add(new WebResourceGateway());
        process.add(new WebPlayerApi());
    }

    public static Response ok() {
        return ok("OK");
    }

    public static Response ok(String text) {
        return newFixedLengthResponse(Response.Status.OK, MIME_PLAINTEXT, text);
    }

    public static Response error(String text) {
        return error(Response.Status.INTERNAL_ERROR, text);
    }


    public static Response jpeg(byte[] bytes, int width, int height) {
        return jpeg(bytes, width, height, 0, false);
    }

    /**
     * @param seq   帧序号：客户端据此判断"这次拿到的是不是新画面"
     * @param stale true 表示电视端这次没抓出新的，回的是上一帧缓存
     */
    public static Response jpeg(byte[] bytes, int width, int height, int seq, boolean stale) {
        Response response = newFixedLengthResponse(Response.Status.OK, "image/jpeg", new java.io.ByteArrayInputStream(bytes), bytes.length);
        response.addHeader("X-Frame-W", String.valueOf(width));
        response.addHeader("X-Frame-H", String.valueOf(height));
        response.addHeader("X-Frame-Seq", String.valueOf(seq));
        if (stale) response.addHeader("X-Frame-Stale", "1");
        response.addHeader("Cache-Control", "no-store");
        return response;
    }

    public static Response error(Response.Status status, String text) {
        return newFixedLengthResponse(status, MIME_PLAINTEXT, text);
    }

    @Override
    public Response serve(IHTTPSession session) {
        try {
            String url = session.getUri().trim();
            if (LanTlsPolicy.rejectPlaintext(url)) {
                Response denied = error(Response.Status.FORBIDDEN, "Secure LAN transport required");
                denied.closeConnection(true);
                return denied;
            }
            // 「停止页面」只关管理页面本身：内核留着给 /file、/proxy、播放通道用，
            // 但页面必须真的不可再访问，否则等于没关（内核还活着时 /m 仍会照常出界面）。
            if (("/m".equals(url) || "/manage.html".equals(url)) && !Server.get().isManageEnabled()) {
                return error(Response.Status.FORBIDDEN, "管理页面已关闭");
            }
            if (meshRoute(url)) {
                Process handler = mesh;
                Response response = handler != null && handler.isRequest(session, url)
                        ? handler.doResponse(session, url, java.util.Collections.emptyMap())
                        : error(Response.Status.NOT_FOUND, "");
                response.addHeader("Cache-Control", "no-store");
                response.closeConnection(true);
                return response;
            }
            Map<String, String> files = new HashMap<>();
            boolean pcImport = ConfigImport.PATH.equals(url);
            if (pcImport) {
                // 限制必须先于通用 parseBody：未知长度、分块或超大请求体不得被读取。
                ConfigImport.Rejection rejection = ConfigImport.bodyGuard(session.getMethod().name(), session.getHeaders());
                if (rejection != null) return reject(rejection);
            }
            if (session.getMethod() == Method.POST && shouldParseBody(url)) parse(session, files);
            if (pcImport) SpiderDebug.log("server", "%s %s bodyLength=%s pcMark=%s", session.getMethod(), url,
                    session.getHeaders().get("content-length"), session.getHeaders().containsKey(ConfigImport.PC_HEADER));
            else if (shouldLogRequest(url)) SpiderDebug.log("server", "%s %s params=%s", session.getMethod(), url, session.getParms());
            if (url.startsWith("/tvbus")) return ok(LiveConfig.getResp());
            if (url.startsWith("/device")) return ok(Device.get().toString());
            // 实验室模板从外部目录下载脚本；未放置离线包时退回内置版本，不覆盖用户脚本。
            if ("/file/WebHTV/EnvFiles/T4Proxy.js".equals(url)
                    && !com.github.catvod.utils.Path.local(url.substring(5)).isFile()) {
                return getAssets("VodPlus/EnvFiles/T4Proxy.js");
            }
            // 明文端 /action：判定走「局域网控制授权」的设备级判定（开关 + 已配对 + 凭据），
            // 浏览器不带凭据时按来源地址回认已配对设备；扫码输入走的正是这条路。
            // 判定要读 body 里的 do，所以放在 parse 之后；其余动作仍是 403。
            if (Action.isActionPath(url)) return action.handlePlaintext(session, url, files);
            for (Process process : process) if (process.isRequest(session, url)) return process.doResponse(session, url, files);
            return getAssets(url.substring(1));
        } catch (Throwable t) {
            SpiderDebug.log("server", "serve error: %s", t.getMessage());
            return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, MIME_PLAINTEXT, "Server Error");
        }
    }

    private Response reject(ConfigImport.Rejection rejection) {
        Response.Status status = Response.Status.lookup(rejection.getStatus());
        return newFixedLengthResponse(status == null ? Response.Status.BAD_REQUEST : status, MIME_PLAINTEXT, rejection.getMessage());
    }

    private static boolean meshRoute(String url) {
        return url.equals("/p2p") || url.startsWith("/p2p/");
    }

    private boolean shouldParseBody(String url) {
        if (meshRoute(url)) return false;
        return !"/api/playback/progress".equals(url)
                && !"/api/playback/progress/batch".equals(url)
                && !"/api/playback/progress/delete".equals(url)
                && !"/playback/progress".equals(url)
                && !"/playback/progress/batch".equals(url)
                && !"/playback/progress/delete".equals(url);
    }

    private boolean shouldLogRequest(String url) {
        if (meshRoute(url)) return false;
        // /voice 是遥控与镜像通道：抓帧 3 次/秒、触摸移动十几批/秒，逐条记账会在几分钟内写满日志。
        // 这条通道自己的关键日志（按键投递失败、出帧慢、抓帧未完成等）由 Voice 内部按需记。
        if (url.startsWith("/voice")) return false;
        // 浏览器/播放器会自己反复请求 favicon、图标和根路径，这些没有任何信息量，只会挤掉有用日志
        if (url.startsWith("/favicon")) return false;
        if ("/".equals(url)) return false;
        return !url.startsWith("/debug/");
    }

    private void parse(IHTTPSession session, Map<String, String> files) {
        try {
            String ct = session.getHeaders().get("content-type");
            if (ct != null) {
                ct = ct.replace("multipart/form-data", "multipart/form-data; charset=utf-8");
                // NanoHTTPD 对没有 charset 的请求体默认按 ASCII 解码，中文会变成 U+FFFD。
                // JSON 统一按 UTF-8：网页端历史/收藏里含中文站点名，按 ASCII 解码会直接破坏站点键。
                if (ct.toLowerCase(java.util.Locale.US).startsWith("application/json")
                        && !ct.toLowerCase(java.util.Locale.US).contains("charset=")) {
                    ct += "; charset=utf-8";
                }
                session.getHeaders().put("content-type", ct);
            }
            session.parseBody(files);
        } catch (Throwable ignored) {
        }
    }

    private Response getAssets(String path) {
        try {
            if (path.isEmpty()) path = INDEX;
            if ("m".equals(path)) path = "manage.html";
            InputStream is = Asset.open(path);
            return newFixedLengthResponse(Response.Status.OK, getMimeTypeForFile(path), is, -1);
        } catch (Exception e) {
            return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_HTML, null, 0);
        }
    }
}
