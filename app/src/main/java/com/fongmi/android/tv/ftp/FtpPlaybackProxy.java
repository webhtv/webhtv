package com.fongmi.android.tv.ftp;

import fi.iki.elonen.NanoHTTPD;

import org.apache.commons.net.ftp.FTP;
import org.apache.commons.net.ftp.FTPClient;
import org.apache.commons.net.ftp.FTPReply;
import org.apache.commons.net.ftp.FTPSClient;
import org.apache.commons.net.util.TrustManagerUtils;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * 本机 FTP/FTPS 播放代理：把 {@code ftp://} / {@code ftps://} 地址登记成短期 token，
 * 通过 127.0.0.1 上的 NanoHTTPD 暴露为 HTTP 地址，供 Exo/IJK 正常播放，并支持 Range。
 *
 * <p>为什么需要它：宿主自带的 JianPian extractor 只认 {@code ftp}（走 P2Pdox），
 * {@code ftps}（FTP over TLS）没人接；Exo 也不支持 ftp 协议。这里用 Apache Commons Net 的
 * {@code FTPSClient} 自己连服务器，按播放器的 Range 请求用 REST 定位后从该偏移流式传出，
 * 实现边下边播与拖动。服务器不支持 REST 时降级为整文件 200 响应，从头播、不能拖。</p>
 *
 * <p>不落盘、不缓存内容，token 只存进程内存且最多 16 条；播放结束即随进程失效。</p>
 */

public final class FtpPlaybackProxy {

    private static final Map<String, Target> FILES = new LinkedHashMap<>();
    private static final int MAX_FILES = 16;
    private static ProxyServer server;
    private static long lastProblemAt;

    private FtpPlaybackProxy() {
    }

    public static synchronized String createUrl(String url) throws IOException {
        ensureServer();
        Target target = Target.parse(url);
        if (target == null) throw new IOException("unsupported ftp url");
        String token = UUID.randomUUID().toString().replace("-", "");
        FILES.put(token, target);
        while (FILES.size() > MAX_FILES) FILES.remove(FILES.keySet().iterator().next());
        String name = target.name();
        // 末尾保留真实文件名与后缀：播放器/推送解析据此判断是直链，避免被当成待嗅探网页。
        return "http://127.0.0.1:" + server.getListeningPort() + "/" + token + "/"
                + encodePathSegment(name) + "?ftp=1";
    }

    private static void logProblem(String message) {
        if (!com.github.catvod.crawler.SpiderDebug.isEnabled()) return;
        long now = System.currentTimeMillis();
        synchronized (FtpPlaybackProxy.class) {
            if (now - lastProblemAt < 2000) return;
            lastProblemAt = now;
            com.github.catvod.crawler.SpiderDebug.log("ftp-proxy", "%s", message);
        }
    }

    private static String encodePathSegment(String value) {
        try {
            return URLEncoder.encode(value == null ? "media" : value, "UTF-8").replace("+", "%20");
        } catch (Exception e) {
            return "media";
        }
    }

    private static void ensureServer() throws IOException {
        if (server != null && server.getListeningPort() > 0) return;
        server = new ProxyServer();
        server.start(NanoHTTPD.SOCKET_READ_TIMEOUT, false);
    }

    private static final class ProxyServer extends NanoHTTPD {
        ProxyServer() {
            super("0.0.0.0", 0);
        }

        @Override
        public Response serve(IHTTPSession request) {
            String uri = request.getUri();
            if (uri != null && uri.indexOf('?') >= 0) uri = uri.substring(0, uri.indexOf('?'));
            String token = uri == null ? "" : uri.replaceFirst("^/", "");
            int slash = token.indexOf('/');
            if (slash >= 0) token = token.substring(0, slash);
            Target target;
            synchronized (FtpPlaybackProxy.class) {
                target = FILES.get(token);
            }
            if (target == null) return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "Not found");

            Session session = null;
            try {
                session = Session.open(target);
                long size = session.size();
                String mime = mime(target.path);
                String range = request.getHeaders().get("range");
                long start = 0;
                long end = size > 0 ? size - 1 : -1;
                boolean partial = false;
                boolean unsatisfiable = false;
                if (range != null && range.startsWith("bytes=") && size > 0) {
                    String value = range.substring(6).trim();
                    int dash = value.indexOf('-');
                    if (dash >= 0) {
                        try {
                            String head = value.substring(0, dash).trim();
                            String tail = value.substring(dash + 1).trim();
                            if (head.isEmpty()) {
                                long suffix = Long.parseLong(tail);
                                if (suffix > 0) {
                                    start = Math.max(0, size - suffix);
                                    end = size - 1;
                                    partial = true;
                                }
                            } else {
                                start = Long.parseLong(head);
                                if (!tail.isEmpty()) end = Math.min(size - 1, Long.parseLong(tail));
                                if (start >= 0 && start < size && end >= start) partial = true;
                                else if (start >= size || end < start) unsatisfiable = true;
                            }
                        } catch (Exception ignored) {
                            start = 0;
                            end = size - 1;
                            partial = false;
                        }
                        if (!partial && !unsatisfiable) {
                            start = 0;
                            end = size - 1;
                        }
                    }
                }
                if (size <= 0) {
                    session.close();
                    return newFixedLengthResponse(Response.Status.NO_CONTENT, mime, "");
                }
                if (unsatisfiable) {
                    session.close();
                    Response rejected = newFixedLengthResponse(Response.Status.RANGE_NOT_SATISFIABLE, "text/plain", "");
                    rejected.addHeader("Content-Range", "bytes */" + size);
                    logProblem("range-416 range=" + range + " size=" + size);
                    return rejected;
                }
                if (request.getMethod() == Method.HEAD) {
                    session.close();
                    Response head = newFixedLengthResponse(Response.Status.OK, mime,
                            new java.io.ByteArrayInputStream(new byte[0]), size);
                    head.addHeader("Accept-Ranges", "bytes");
                    return head;
                }

                // REST 定位：服务器不支持时会把 206 声明成假象，所以先试，失败就整文件从头给。
                InputStream stream;
                if (partial && start > 0) {
                    try {
                        stream = session.open(start);
                    } catch (Exception e) {
                        logProblem("rest-unsupported start=" + start + " : " + e.getMessage());
                        session.close();
                        session = Session.open(target);
                        if (session.size() > 0) size = session.size();
                        partial = false;
                        start = 0;
                        end = size - 1;
                        stream = session.open(0);
                    }
                } else {
                    stream = session.open(0);
                    start = 0;
                    end = size - 1;
                    partial = false;
                }

                final Session owner = session;
                final long streamStart = start;
                final long streamEnd = end;
                final long contentLength = end - start + 1;
                final InputStream input = new FilterInputStream(stream) {
                    private long position = streamStart;
                    private boolean closed;

                    @Override
                    public int read() throws IOException {
                        byte[] one = new byte[1];
                        int count = read(one, 0, 1);
                        return count < 0 ? -1 : one[0] & 255;
                    }

                    @Override
                    public int read(byte[] buffer, int offset, int length) throws IOException {
                        if (length == 0) return 0;
                        long remaining = streamEnd - position + 1;
                        if (remaining <= 0) return -1;
                        int wanted = (int) Math.min((long) length, remaining);
                        int count = super.read(buffer, offset, wanted);
                        if (count > 0) position += count;
                        return count;
                    }

                    @Override
                    public void close() throws IOException {
                        if (closed) return;
                        closed = true;
                        try {
                            super.close();
                        } finally {
                            owner.close();
                        }
                    }
                };
                Response response = newFixedLengthResponse(
                        partial ? Response.Status.PARTIAL_CONTENT : Response.Status.OK,
                        mime, input, contentLength);
                response.addHeader("Accept-Ranges", "bytes");
                response.addHeader("Cache-Control", "no-store");
                if (partial) response.addHeader("Content-Range", "bytes " + start + "-" + end + "/" + size);
                return response;
            } catch (Exception e) {
                if (session != null) session.close();
                logProblem("serve-fail " + target.host + " " + target.path + " : " + e);
                return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain",
                        "FTP read failed: " + e.getClass().getSimpleName());
            }
        }
    }

    /**
     * 一次 FTP 会话：控制连接 + 数据连接。每个 HTTP 请求各开一个，
     * 不复用长连接（FTP 控制连接不该跨线程共享，播放器本身也是按 Range 一段段来要）。
     */
    private static final class Session {
        private final FTPClient ftp;
        private final String targetPath;
        private long size = -1;

        private Session(FTPClient ftp, String targetPath) {
            this.ftp = ftp;
            this.targetPath = targetPath;
        }

        static Session open(Target target) throws IOException {
            boolean ftps = "ftps".equals(target.scheme);
            FTPClient ftp;
            if (ftps) {
                // 显式 FTPS（AUTH TLS，一般 21 端口）；隐式 FTPS 走 990，连接即握手。
                FTPSClient client = new FTPSClient(target.port == 990);
                // 影视站点的证书基本是自签或域名不匹配，播放场景按「信任但要连」处理，
                // 只影响本机到该 FTP 服务器这一段，不涉及其它流量。
                client.setTrustManager(TrustManagerUtils.getAcceptAllTrustManager());
                ftp = client;
            } else {
                ftp = new FTPClient();
            }
            ftp.setConnectTimeout(15000);
            ftp.setDefaultPort(target.port);
            ftp.setDataTimeout(60000);
            ftp.setControlEncoding("UTF-8");
            ftp.connect(target.host, target.port);
            if (!FTPReply.isPositiveCompletion(ftp.getReplyCode())) {
                ftp.disconnect();
                throw new IOException("ftp connect refused: " + ftp.getReplyCode());
            }
            if (!ftp.login(target.user, target.password)) {
                ftp.disconnect();
                throw new IOException("ftp login failed: " + ftp.getReplyCode());
            }
            ftp.setFileType(FTP.BINARY_FILE_TYPE);
            ftp.enterLocalPassiveMode();
            if (ftp instanceof FTPSClient) {
                FTPSClient client = (FTPSClient) ftp;
                client.execPBSZ(0);
                client.execPROT("P");
            }
            Session session = new Session(ftp, target.path);
            // Commons Net 的 getSize(String) 返回的是 SIZE 响应原文（String），不是数字。
            session.size = parseSize(ftp.getSize(target.path));
            return session;
        }

        long size() {
            return size;
        }

        /** SIZE 响应原文 → 字节数；服务器不支持 SIZE 或返回空时给 -1，按「大小未知」处理。 */
        private static long parseSize(String value) {
            if (value == null) return -1;
            try {
                return Long.parseLong(value.trim());
            } catch (NumberFormatException e) {
                return -1;
            }
        }

        InputStream open(long offset) throws IOException {
            if (offset > 0) ftp.setRestartOffset(offset);
            InputStream stream = ftp.retrieveFileStream(targetPath);
            if (stream == null) {
                throw new IOException("retrieveFileStream null, reply=" + ftp.getReplyCode());
            }
            return stream;
        }

        void close() {
            try {
                if (ftp.isConnected()) {
                    try {
                        ftp.completePendingCommand();
                    } catch (Exception ignored) {
                    }
                    ftp.logout();
                }
            } catch (Exception ignored) {
            } finally {
                try {
                    if (ftp.isConnected()) ftp.disconnect();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private static final class Target {
        final String scheme;
        final String host;
        final int port;
        final String user;
        final String password;
        final String path;

        private Target(String scheme, String host, int port, String user, String password, String path) {
            this.scheme = scheme;
            this.host = host;
            this.port = port;
            this.user = user;
            this.password = password;
            this.path = path;
        }

        String name() {
            int slash = path.lastIndexOf('/');
            String name = slash >= 0 ? path.substring(slash + 1) : path;
            return name.isEmpty() ? "media" : name;
        }

        /** 手工解析：ftp 地址里的中文、空格、@ 会让 java.net.URI 直接抛异常。 */
        static Target parse(String url) {
            if (url == null) return null;
            String lower = url.toLowerCase(Locale.ROOT);
            String scheme;
            int rest;
            if (lower.startsWith("ftps://")) {
                scheme = "ftps";
                rest = 7;
            } else if (lower.startsWith("ftp://")) {
                scheme = "ftp";
                rest = 6;
            } else {
                return null;
            }
            String value = url.substring(rest);
            int slash = value.indexOf('/');
            String authority = slash >= 0 ? value.substring(0, slash) : value;
            String path = slash >= 0 ? decode(value.substring(slash)) : "/";
            String user = "anonymous";
            String password = "anonymous";
            int at = authority.lastIndexOf('@');
            if (at >= 0) {
                String credentials = authority.substring(0, at);
                authority = authority.substring(at + 1);
                int colon = credentials.indexOf(':');
                if (colon >= 0) {
                    user = decode(credentials.substring(0, colon));
                    password = decode(credentials.substring(colon + 1));
                } else if (!credentials.isEmpty()) {
                    user = decode(credentials);
                    password = "";
                }
            }
            // ftps 默认按显式 AUTH TLS 的 21 端口；990 是隐式 FTPS，连接即握手。
            int port = 21;
            int colon = authority.lastIndexOf(':');
            if (colon > 0 && colon < authority.length() - 1) {
                try {
                    port = Integer.parseInt(authority.substring(colon + 1).trim());
                    authority = authority.substring(0, colon);
                } catch (NumberFormatException ignored) {
                }
            }
            if (authority.isEmpty()) return null;
            return new Target(scheme, authority, port, user, password, path);
        }

        private static String decode(String value) {
            try {
                return URLDecoder.decode(value, "UTF-8");
            } catch (Exception e) {
                return value;
            }
        }
    }

    private static String mime(String path) {
        String value = path == null ? "" : path.toLowerCase(Locale.ROOT);
        if (value.endsWith(".mp4") || value.endsWith(".m4v")) return "video/mp4";
        if (value.endsWith(".mkv")) return "video/x-matroska";
        if (value.endsWith(".ts") || value.endsWith(".m2ts")) return "video/mp2t";
        if (value.endsWith(".avi")) return "video/x-msvideo";
        if (value.endsWith(".wmv") || value.endsWith(".asf")) return "video/x-ms-wmv";
        if (value.endsWith(".rmvb") || value.endsWith(".rm")) return "application/vnd.rn-realmedia";
        if (value.endsWith(".webm")) return "video/webm";
        if (value.endsWith(".mov")) return "video/quicktime";
        if (value.endsWith(".mpg") || value.endsWith(".mpeg")) return "video/mpeg";
        if (value.endsWith(".flv")) return "video/x-flv";
        if (value.endsWith(".m3u8")) return "application/vnd.apple.mpegurl";
        if (value.endsWith(".mp3")) return "audio/mpeg";
        if (value.endsWith(".flac")) return "audio/flac";
        if (value.endsWith(".m4a")) return "audio/mp4";
        if (value.endsWith(".aac")) return "audio/aac";
        if (value.endsWith(".wav")) return "audio/wav";
        if (value.endsWith(".ogg") || value.endsWith(".opus")) return "audio/ogg";
        return "application/octet-stream";
    }
}
