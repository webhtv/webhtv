package com.fongmi.android.tv.server;

import com.fongmi.android.tv.Constant;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.bean.Device;
import com.fongmi.android.tv.utils.ProgressRequestBody;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.Call;
import okhttp3.CookieJar;
import okhttp3.FormBody;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okio.BufferedSink;

/** Narrow, explicit HTTP-only sender for the original unauthenticated /device + /action API. */
public final class LegacyLanPush {
    private static final long MAX_APK = 512L * 1024 * 1024;
    private static final int MAX_RESPONSE = 8192;
    private static final MediaType APK = MediaType.get("application/vnd.android.package-archive");

    private LegacyLanPush() { }

    public static Target target(Device device) throws IOException {
        if (device == null || !device.isApp()) throw new IOException("Legacy target is not a compatible app receiver");
        return target(device.getName(), device.getIp(), device.getUuid(), device.getType());
    }

    public static Target target(String name, String baseUrl, String uuid, int type) throws IOException {
        return new Target(name, baseUrl(baseUrl), uuid, type);
    }

    static Target forTesting(String name, String ip, int port, String uuid, int type) throws IOException {
        if (!"127.0.0.1".equals(ip) || port < 1 || port > 65535) throw new IOException("Invalid loopback test receiver");
        return new Target(name, HttpUrl.get("http://127.0.0.1:" + port + "/"), uuid, type);
    }

    public static final class Target {
        private final String name, uuid;
        private final HttpUrl base;
        private final int type;
        private Target(String name, HttpUrl base, String uuid, int type) throws IOException {
            if (uuid == null || !uuid.matches("[A-Za-z0-9_-]{1,128}") || (type != 0 && type != 1)) throw new IOException("Invalid legacy receiver identity");
            this.name = name == null ? "" : name;
            this.base = base;
            this.uuid = uuid;
            this.type = type;
        }
        public String name() { return name; }
        public String address() { return base.toString(); }
        public String uuid() { return uuid; }
    }

    public static final class ConfigRow {
        private final int id, type;
        private final String name, url;
        private ConfigRow(Config row) throws IOException {
            if (row == null || row.getId() <= 0 || row.getType() < 0 || row.getType() > 2) throw new IOException("Invalid configuration row");
            id = row.getId(); type = row.getType(); name = row.getName() == null ? "" : row.getName(); url = row.getUrl();
            HttpUrl parsed = url == null ? null : HttpUrl.parse(url);
            if (parsed == null || !(parsed.isHttps() || "http".equals(parsed.scheme())) || parsed.host().isEmpty()
                    || !parsed.encodedUsername().isEmpty() || !parsed.encodedPassword().isEmpty()
                    || parsed.host().equals("localhost") || parsed.host().startsWith("127.")
                    || parsed.host().equals("::1") || parsed.encodedPath().equals("/proxy")) throw new IOException("Configuration address is not a remote HTTP(S) URL");
        }
    }

    public static List<ConfigRow> configRows(List<Config> configs) throws IOException {
        if (configs == null || configs.isEmpty()) throw new IOException("No configuration addresses to send");
        ArrayList<ConfigRow> rows = new ArrayList<>(configs.size());
        for (Config config : configs) rows.add(new ConfigRow(config));
        return Collections.unmodifiableList(rows);
    }

    public interface Progress { void onProgress(long written, long total); }

    public static Operation apk(Target target, File file, String name, Progress progress) throws IOException {
        if (target == null || file == null || !file.isFile() || file.length() <= 0 || file.length() > MAX_APK
                || name == null || !name.toLowerCase(java.util.Locale.ROOT).endsWith(".apk")
                || name.indexOf('\\') >= 0 || name.indexOf('/') >= 0 || name.indexOf('\r') >= 0 || name.indexOf('\n') >= 0 || name.indexOf(0) >= 0) throw new IOException("Invalid APK file");
        return new Operation(target, file, name, progress, null);
    }

    public static Operation config(Target target, List<ConfigRow> rows) throws IOException {
        if (target == null || rows == null || rows.isEmpty()) throw new IOException("No configuration addresses to send");
        return new Operation(target, null, null, null, Collections.unmodifiableList(new ArrayList<>(rows)));
    }

    public static final class Operation {
        private final Target target;
        private final File apk;
        private final String name;
        private final Progress progress;
        private final long size, modified;
        private final List<ConfigRow> configs;
        private final AtomicBoolean started = new AtomicBoolean();
        private final AtomicBoolean cancelled = new AtomicBoolean();
        private final AtomicReference<Call> active = new AtomicReference<>();
        private Operation(Target target, File apk, String name, Progress progress, List<ConfigRow> configs) {
            this.target = target; this.apk = apk; this.name = name; this.progress = progress; this.configs = configs;
            this.size = apk == null ? 0 : apk.length(); this.modified = apk == null ? 0 : apk.lastModified();
        }
        public void cancel() {
            cancelled.set(true);
            Call call = active.get();
            if (call != null) call.cancel();
        }
        public void execute() throws IOException {
            if (!started.compareAndSet(false, true)) throw new IOException("Legacy operation already used");
            checkCancelled();
            OkHttpClient client = client(false);
            OkHttpClient transfer = null;
            try {
            HttpUrl deviceUrl = target.base.newBuilder().addPathSegment("device").build();
            Request probe = new Request.Builder().url(deviceUrl).get().build();
            try (Response response = execute(client, probe)) {
                if (response.code() != 200 || !target.uuid.equals(deviceIdentity(response.body() == null ? null : bounded(response.body().source()))))
                    throw new IOException("Legacy receiver identity or device type did not match");
            }
            checkCancelled();
            RequestBody body = apk == null ? configBody(configs) : apkBody();
            checkCancelled();
            HttpUrl action = target.base.newBuilder().addPathSegment("action")
                    .addQueryParameter("do", "sync")
                    .addQueryParameter("mode", "1").addQueryParameter("type", "backup").build();
            if (apk != null) action = target.base.newBuilder().addPathSegment("action").addQueryParameter("do", "apk").build();
            Request request = new Request.Builder().url(action).post(body).build();
            transfer = apk == null ? client : client(true);
            try (Response response = execute(transfer, request)) {
                if (response.code() != 200) throw new IOException("Legacy receiver rejected the transfer (HTTP " + response.code() + ")");
                String result = response.body() == null ? "" : bounded(response.body().source());
                if (apk != null) {
                    if (!"APK received".equals(result.trim())) throw new IOException("OK".equals(result.trim())
                            ? "接收端未确认 APK，可能不支持 APK 接收；100% 仅表示上传完成，请确认电视端正在运行支持此功能的版本"
                            : "接收端未确认 APK 接收；上传完成不代表接收成功");
                } else if (!"OK".equals(result.trim())) {
                    throw new IOException("接收端未确认配置接收；发送完成不代表接收成功");
                }
            }
            checkCancelled();
            } finally {
                active.set(null);
                if (transfer != null && transfer != client) {
                    transfer.connectionPool().evictAll();
                    transfer.dispatcher().executorService().shutdown();
                }
                client.connectionPool().evictAll();
                client.dispatcher().executorService().shutdown();
            }
        }
        private Response execute(OkHttpClient client, Request request) throws IOException {
            checkCancelled();
            Call call = client.newCall(request);
            active.set(call);
            if (cancelled.get()) { call.cancel(); throw new IOException("Legacy send canceled"); }
            return call.execute();
        }
        private RequestBody apkBody() throws IOException {
            checkFile();
            checkCancelled();
            String digest;
            try (java.io.InputStream in = new java.io.FileInputStream(apk)) {
                java.security.MessageDigest sha = java.security.MessageDigest.getInstance("SHA-256");
                byte[] block = new byte[64 * 1024]; int n;
                while ((n = in.read(block)) != -1) { checkCancelled(); sha.update(block, 0, n); }
                StringBuilder hex = new StringBuilder(); for (byte b : sha.digest()) hex.append(String.format(java.util.Locale.ROOT, "%02x", b)); digest = hex.toString();
            } catch (java.security.GeneralSecurityException e) { throw new IOException("Could not hash APK", e); }
            ProgressRequestBody monitored = new ProgressRequestBody(apk, APK, (written, total) -> { if (!cancelled.get() && progress != null) progress.onProgress(written, total); }) {
                @Override public void writeTo(BufferedSink sink) throws IOException {
                    checkFile();
                    checkCancelled();
                    super.writeTo(sink);
                }
            };
            return new MultipartBody.Builder().setType(MultipartBody.FORM)
                    .addFormDataPart("name", name).addFormDataPart("size", Long.toString(size))
                    .addFormDataPart("sha256", digest).addFormDataPart("apk", name, monitored).build();
        }
        private RequestBody configBody(List<ConfigRow> rows) throws IOException {
            checkCancelled();
            JsonObject options = new JsonObject(); options.addProperty("config", true);
            for (String key : new String[]{"spider","search","history","keep","follow","webHome","settings","loginState","remoteRelay","mpvConfig"}) options.addProperty(key, false);
            options.addProperty("paths", "");
            JsonArray configs = new JsonArray();
            for (ConfigRow row : rows) {
                checkCancelled(); JsonObject item = new JsonObject(); item.addProperty("id", row.id); item.addProperty("type", row.type);
                item.addProperty("name", row.name); item.addProperty("url", row.url); configs.add(item);
            }
            JsonObject backup = new JsonObject(); backup.add("config", configs);
            return new FormBody.Builder().add("options", options.toString()).add("backup", backup.toString()).add("force", "false").build();
        }
        private String deviceIdentity(String json) throws IOException {
            if (json == null) throw new IOException("Missing legacy device response");
            String id = null, type = null;
            java.util.Set<String> seen = new java.util.HashSet<>();
            try (JsonReader reader = new JsonReader(new java.io.StringReader(json))) {
                reader.setLenient(false);
                reader.beginObject();
                while (reader.hasNext()) {
                    String key = reader.nextName();
                    if (!seen.add(key)) throw new IOException("Duplicate legacy identity field");
                    if ("uuid".equals(key)) {
                        if (reader.peek() != JsonToken.STRING) throw new IOException("Invalid legacy UUID");
                        id = reader.nextString();
                    } else if ("type".equals(key)) {
                        if (reader.peek() != JsonToken.NUMBER) throw new IOException("Invalid legacy device type");
                        type = reader.nextString();
                    } else reader.skipValue();
                }
                reader.endObject();
                if (reader.peek() != JsonToken.END_DOCUMENT || !target.uuid.equals(id) || !Integer.toString(target.type).equals(type))
                    throw new IOException("Legacy receiver identity or device type did not match");
            } catch (RuntimeException e) { throw new IOException("Invalid legacy device JSON", e); }
            return id;
        }
        private void checkFile() throws IOException {
            if (!apk.isFile() || apk.length() != size || apk.lastModified() != modified) throw new IOException("Prepared APK changed before sending");
        }
        private void checkCancelled() throws IOException { if (cancelled.get() || Thread.currentThread().isInterrupted()) throw new IOException("Legacy send canceled"); }
    }

    private static OkHttpClient client(boolean apkTransfer) {
        long ioTimeout = apkTransfer ? Constant.TIMEOUT_SYNC_TRANSFER : TimeUnit.SECONDS.toMillis(8);
        long callTimeout = apkTransfer ? Constant.TIMEOUT_SYNC_TRANSFER : TimeUnit.SECONDS.toMillis(20);
        return new OkHttpClient.Builder().proxy(java.net.Proxy.NO_PROXY).socketFactory(directSockets()).cookieJar(CookieJar.NO_COOKIES)
                .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
                .connectTimeout(4, TimeUnit.SECONDS).readTimeout(ioTimeout, TimeUnit.MILLISECONDS)
                .writeTimeout(ioTimeout, TimeUnit.MILLISECONDS).callTimeout(callTimeout, TimeUnit.MILLISECONDS).build();
    }

    private static javax.net.SocketFactory directSockets() {
        return new javax.net.SocketFactory() {
            @Override public java.net.Socket createSocket() { return new java.net.Socket(java.net.Proxy.NO_PROXY); }
            @Override public java.net.Socket createSocket(String host, int port) throws IOException { throw new IOException("Only unconnected direct sockets are supported"); }
            @Override public java.net.Socket createSocket(String host, int port, java.net.InetAddress local, int localPort) throws IOException { throw new IOException("Only unconnected direct sockets are supported"); }
            @Override public java.net.Socket createSocket(java.net.InetAddress host, int port) throws IOException { throw new IOException("Only unconnected direct sockets are supported"); }
            @Override public java.net.Socket createSocket(java.net.InetAddress host, int port, java.net.InetAddress local, int localPort) throws IOException { throw new IOException("Only unconnected direct sockets are supported"); }
        };
    }

    private static String bounded(okio.BufferedSource source) throws IOException {
        okio.Buffer buffer = new okio.Buffer();
        while (buffer.size() <= MAX_RESPONSE && source.read(buffer, Math.min(1024, MAX_RESPONSE + 1L - buffer.size())) != -1) { }
        if (buffer.size() > MAX_RESPONSE) throw new IOException("Legacy response exceeded its limit");
        return buffer.readUtf8();
    }

    private static HttpUrl baseUrl(String value) throws IOException {
        if (value == null || !value.matches("http://(?:[0-9]{1,3}\\.){3}[0-9]{1,3}(?::[0-9]{1,5})?/?"))
            throw new IOException("Target must be a literal private IPv4 HTTP address");
        java.net.URI uri = java.net.URI.create(value);
        String host = uri.getHost();
        if (host == null) throw new IOException("Invalid IPv4 address");
        String[] parts = host.split("\\."); int[] ip = new int[4];
        for (int i = 0; i < 4; i++) {
            try { ip[i] = Integer.parseInt(parts[i]); } catch (RuntimeException e) { throw new IOException("Invalid IPv4 address", e); }
            if (ip[i] > 255 || !Integer.toString(ip[i]).equals(parts[i])) throw new IOException("Invalid IPv4 address");
        }
        boolean privateIp = ip[0] == 10 || ip[0] == 172 && ip[1] >= 16 && ip[1] <= 31 || ip[0] == 192 && ip[1] == 168;
        int port = uri.getPort() == -1 ? 9978 : uri.getPort();
        if (!privateIp || port < 9978 || port > 9998) throw new IOException("Target is outside the private legacy receiver range");
        return new HttpUrl.Builder().scheme("http").host(host).port(port).build();
    }
}
