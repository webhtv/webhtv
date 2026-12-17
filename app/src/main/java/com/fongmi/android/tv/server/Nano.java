package com.fongmi.android.tv.server;

import com.fongmi.android.tv.api.config.LiveConfig;
import com.fongmi.android.tv.bean.Device;
import com.fongmi.android.tv.server.impl.Process;
import com.fongmi.android.tv.server.process.Action;
import com.fongmi.android.tv.server.process.Cache;
import com.fongmi.android.tv.server.process.DebugLogs;
import com.fongmi.android.tv.server.process.DriveCheck;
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
import com.fongmi.android.tv.server.process.WebResourceGateway;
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

    public void setMesh(Process handler) {
        mesh = handler;
    }

    public Nano(int port) {
        super(port);
        addProcess();
    }

    private void addProcess() {
        process = new ArrayList<>();
        process.add(new Action());
        process.add(new Cache());
        process.add(new DebugLogs());
        process.add(new DriveCheck());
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
        process.add(new WebResourceGateway());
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

    public static Response error(Response.Status status, String text) {
        return newFixedLengthResponse(status, MIME_PLAINTEXT, text);
    }

    @Override
    public Response serve(IHTTPSession session) {
        String url = session.getUri().trim();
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
        for (Process process : process) if (process.isRequest(session, url)) return process.doResponse(session, url, files);
        return getAssets(url.substring(1));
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
        return !meshRoute(url) && !url.startsWith("/debug/");
    }

    private void parse(IHTTPSession session, Map<String, String> files) {
        try {
            String ct = session.getHeaders().get("content-type");
            if (ct != null) session.getHeaders().put("content-type", ct.replace("multipart/form-data", "multipart/form-data; charset=utf-8"));
            session.parseBody(files);
        } catch (Exception ignored) {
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
