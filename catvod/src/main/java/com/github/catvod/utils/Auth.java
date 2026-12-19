package com.github.catvod.utils;

import com.google.common.net.HttpHeaders;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.Credentials;
import okhttp3.HttpUrl;
import okhttp3.Request;
import okhttp3.Response;

public class Auth {

    private static final Pattern DIGEST = Pattern.compile("(\\w+)=(?:\"([^\"]*)\"|([^,\\s\"]+))");

    /** In-memory authentication owned by one live source or playback item. */
    public static final class Context {
        public static final Context NONE = new Context(null, null, null, null, null);

        private final HttpUrl origin;
        private final String header;
        private final String target;
        private final String userInfo;
        private final String token;

        private Context(HttpUrl url, String header, String target, String userInfo, String token) {
            this.origin = url == null ? null : new HttpUrl.Builder().scheme(url.scheme()).host(url.host()).port(url.port()).build();
            this.header = header;
            this.target = target;
            this.userInfo = userInfo;
            this.token = token;
        }

        public static Context forPlayback(HttpUrl url, String authorization, Context source) {
            if (url == null) return NONE;
            if (authorization != null) return new Context(url, authorization, digestUri(url), null, null);
            String user = url.uri().getUserInfo();
            if (user != null) return new Context(url, basic(user), null, user, null);
            String token = url.queryParameter("auth");
            if (token != null) return new Context(url, null, null, null, token);
            return source != null && source.accepts(url) ? source : NONE;
        }

        public static Context capture(HttpUrl source, Map<String, String> headers, Response response) {
            if (source == null || !response.isSuccessful() || !sameOrigin(source, response.request().url())) return NONE;
            String sent = response.request().header(HttpHeaders.AUTHORIZATION);
            String explicit = authorization(headers);
            if (explicit != null) {
                return explicit.regionMatches(true, 0, "Basic ", 0, 6) && explicit.equals(sent)
                        ? new Context(source, explicit, null, null, null) : NONE;
            }
            String user = source.uri().getUserInfo();
            if (user != null) {
                if (basic(user).equals(sent)) return forPlayback(source, null, null);
                if (isDigest(sent) && user.split(":", 2)[0].equals(parseDigest(sent.substring(7)).get("username"))) {
                    return new Context(source, null, null, user, null);
                }
                return NONE;
            }
            String token = source.queryParameter("auth");
            return token != null && !token.isEmpty() && token.equals(response.request().url().queryParameter("auth"))
                    ? forPlayback(source, null, null) : NONE;
        }

        public Request prepare(Request request) {
            if (request.header(HttpHeaders.AUTHORIZATION) != null) return request;
            HttpUrl url = request.url();
            boolean sameOrigin = accepts(url);
            boolean digest = isDigest(header);
            if (sameOrigin && target != null && target.equals(digestUri(url)) && (!digest || "GET".equals(request.method()))) {
                return withAuthorization(request, header);
            }
            String user = url.uri().getUserInfo();
            if (user != null) return withAuthorization(request, basic(user));
            if (!sameOrigin || url.queryParameterNames().contains("auth")) return request;
            if (header != null && !digest) return withAuthorization(request, header);
            if (token != null) return request.newBuilder().url(url.newBuilder().addQueryParameter("auth", token).build()).build();
            return request;
        }

        public Request challenge(Response response) {
            if (response.code() != 401) return null;
            Request request = response.request();
            if (request.body() != null && (request.body().isOneShot() || request.body().isDuplex())) return null;
            String sent = request.header(HttpHeaders.AUTHORIZATION);
            if ((sent != null && request.tag(Generated.class) == null) || isDigest(sent)) return null;
            HttpUrl url = request.url();
            String user = url.uri().getUserInfo();
            if (user == null && accepts(url) && !url.queryParameterNames().contains("auth")) user = userInfo;
            if (user == null) return null;
            boolean basic = false;
            for (String challenge : response.headers(HttpHeaders.WWW_AUTHENTICATE)) {
                if (isDigest(challenge)) return withAuthorization(request, digest(user, challenge, request));
                basic |= challenge.regionMatches(true, 0, "Basic ", 0, 6);
            }
            return basic && sent == null ? withAuthorization(request, basic(user)) : null;
        }

        public Request redirect(Request request) {
            if (request.tag(Generated.class) == null && !isDigest(request.header(HttpHeaders.AUTHORIZATION))) return request;
            return request.newBuilder().removeHeader(HttpHeaders.AUTHORIZATION).tag(Generated.class, null).build();
        }

        private enum Generated { HEADER }

        private static Request withAuthorization(Request request, String header) {
            return request.newBuilder().header(HttpHeaders.AUTHORIZATION, header).tag(Generated.class, Generated.HEADER).build();
        }

        private boolean accepts(HttpUrl url) {
            return origin != null && sameOrigin(origin, url);
        }
    }

    public static Map<String, String> withoutAuthorization(Map<String, String> headers) {
        if (authorization(headers) == null) return headers;
        Map<String, String> filtered = new LinkedHashMap<>(headers);
        filtered.keySet().removeIf(HttpHeaders.AUTHORIZATION::equalsIgnoreCase);
        return filtered;
    }

    public static String authorization(Map<String, String> headers) {
        if (headers != null) for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (HttpHeaders.AUTHORIZATION.equalsIgnoreCase(entry.getKey())) return entry.getValue();
        }
        return null;
    }

    private static boolean sameOrigin(HttpUrl first, HttpUrl second) {
        return first.scheme().equals(second.scheme()) && first.host().equals(second.host()) && first.port() == second.port();
    }

    private static boolean isDigest(String value) {
        return value != null && value.regionMatches(true, 0, "Digest ", 0, 7);
    }

    private static String digestUri(HttpUrl url) {
        return url.encodedPath() + (url.encodedQuery() == null ? "" : "?" + url.encodedQuery());
    }

    public static String basic(String userInfo) {
        String[] parts = userInfo.split(":", 2);
        return Credentials.basic(parts[0], parts.length == 2 ? parts[1] : "", StandardCharsets.UTF_8);
    }

    public static String digest(String userInfo, String header, Request request) {
        Map<String, String> params = parseDigest(header.substring(7));
        String[] credentials = userInfo.split(":", 2);
        String username = credentials[0];
        String password = credentials.length > 1 ? credentials[1] : "";
        String realm = params.getOrDefault("realm", "");
        String nonce = params.getOrDefault("nonce", "");
        String opaque = params.get("opaque");
        String uri = digestUri(request);
        String qop = selectQop(params.get("qop"));
        String nc = "00000001";
        String cnonce = newCnonce();
        String ha1 = md5(username + ":" + realm + ":" + password);
        String ha2 = md5(request.method() + ":" + uri);
        String response = digestResponse(ha1, ha2, nonce, nc, cnonce, qop);
        return buildHeader(username, realm, nonce, uri, nc, cnonce, qop, response, opaque);
    }

    private static String digestUri(Request request) {
        String query = request.url().encodedQuery();
        String path = request.url().encodedPath();
        return query != null ? path + "?" + query : path;
    }

    private static String digestResponse(String ha1, String ha2, String nonce, String nc, String cnonce, String qop) {
        return qop.isEmpty() ? md5(ha1 + ":" + nonce + ":" + ha2) : md5(ha1 + ":" + nonce + ":" + nc + ":" + cnonce + ":" + qop + ":" + ha2);
    }

    private static String buildHeader(String username, String realm, String nonce, String uri, String nc, String cnonce, String qop, String response, String opaque) {
        List<String> fields = new ArrayList<>();
        fields.add("username=\"" + username + "\"");
        fields.add("realm=\"" + realm + "\"");
        fields.add("nonce=\"" + nonce + "\"");
        fields.add("uri=\"" + uri + "\"");
        boolean hasQop = !qop.isEmpty();
        if (hasQop) fields.add("cnonce=\"" + cnonce + "\"");
        if (hasQop) fields.add("nc=" + nc);
        if (hasQop) fields.add("qop=" + qop);
        fields.add("response=\"" + response + "\"");
        if (opaque != null) fields.add("opaque=\"" + opaque + "\"");
        return "Digest " + String.join(", ", fields);
    }

    private static String md5(String value) {
        return okio.ByteString.encodeUtf8(value).md5().hex();
    }

    private static String newCnonce() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private static String selectQop(String qop) {
        if (qop == null || qop.isEmpty()) return "";
        for (String option : qop.split(",")) if ("auth".equalsIgnoreCase(option.trim())) return "auth";
        return "";
    }

    private static Map<String, String> parseDigest(String header) {
        Map<String, String> params = new HashMap<>();
        Matcher matcher = DIGEST.matcher(header.trim());
        while (matcher.find()) {
            String key = matcher.group(1);
            String value = matcher.group(2) != null ? matcher.group(2) : matcher.group(3);
            if (value != null) params.put(key, value.trim());
        }
        return params;
    }
}
