package com.fongmi.android.tv.webdav;

import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public final class WebDavDiagnostic {
    public static final String HISTORY_SOURCE_UNAVAILABLE = "history: local history source unavailable";
    private static final String SOURCE_ABSENT = ": absent source; deletion inference disabled";

    static Set<String> localCaptureLogLines(List<String> warnings) {
        Set<String> lines = new LinkedHashSet<>();
        for (String warning : warnings) {
            if (HISTORY_SOURCE_UNAVAILABLE.equals(warning)) {
                lines.add("stage=local_capture module=history reason=source_unavailable");
            } else if ("History capture incomplete; deletion disabled".equals(warning)) {
                lines.add("stage=local_capture module=history reason=read_incomplete");
            } else {
                for (WebDavModule module : WebDavModule.values()) {
                    if ((module.id() + SOURCE_ABSENT).equals(warning)) {
                        lines.add("stage=local_capture module=" + module.id() + " reason=source_missing");
                        break;
                    }
                }
            }
        }
        return lines;
    }

    public enum Stage {
        PREPARE_LOCAL, READ_LOCAL_STATE, READ_INDEX, VERIFY_INDEX, CAPTURE_LOCAL, PREPARE_SYNC,
        UPLOAD_DATA, DOWNLOAD_DATA, WRITE_TEMP_INDEX, VERIFY_TEMP_INDEX, PUBLISH_INDEX,
        APPLY_LOCAL, SAVE_LOCAL_STATE, UNKNOWN
    }
    public enum Reason {
        HTTP, ETAG, VERIFY_MISMATCH, NETWORK, HOST, CONNECT, TIMEOUT, TLS, CANCELLED, FORMAT,
        PASSPHRASE, LOCAL_IO, BUSY, INDEX_CHANGED, MODULE_OWNERSHIP, MISSING_INDEX, UNKNOWN
    }
    public enum Etag { NOT_CHECKED, MISSING, WEAK, INVALID, STRONG }

    public final Stage stage;
    public final Reason reason;
    public final int httpStatus;
    public final Etag etag;

    public WebDavDiagnostic(Stage stage, Reason reason, int httpStatus, Etag etag) {
        this.stage = Objects.requireNonNull(stage);
        this.reason = Objects.requireNonNull(reason);
        this.httpStatus = httpStatus >= 100 && httpStatus <= 599 ? httpStatus : 0;
        this.etag = Objects.requireNonNull(etag);
    }

    static Failure failure(Stage stage, Reason reason) {
        return new Failure(new WebDavDiagnostic(stage, reason, 0, Etag.NOT_CHECKED));
    }

    static Reason networkReason(IOException failure) {
        if (failure instanceof java.net.UnknownHostException) return Reason.HOST;
        if (failure instanceof java.net.ConnectException) return Reason.CONNECT;
        if (failure instanceof java.net.SocketTimeoutException) return Reason.TIMEOUT;
        if (failure instanceof javax.net.ssl.SSLException) return Reason.TLS;
        return Reason.NETWORK;
    }

    String logLine() {
        return "stage=" + stage + " reason=" + reason
                + (httpStatus == 0 ? "" : " http=" + httpStatus)
                + (etag == Etag.NOT_CHECKED ? "" : " etag=" + etag);
    }

    public static String settingsErrorCode(Exception failure) {
        if (failure instanceof java.net.URISyntaxException) return "settings_url";
        if (!(failure instanceof IllegalArgumentException)) return "settings";
        String message = failure.getMessage();
        if ("Use an HTTP or HTTPS collection without URL credentials, query or fragment".equals(message)
                || "A valid HTTP or HTTPS WebDAV collection URL is required".equals(message)) return "settings_url";
        if ("Encryption passphrase is required".equals(message) || "Invalid sync passphrase".equals(message)) return "settings_passphrase";
        if ("Enter a username or explicitly select anonymous access".equals(message)) return "settings_username";
        if ("Invalid WebDAV credentials".equals(message)) return "settings_credentials";
        if ("Select at least one module".equals(message)) return "settings_modules";
        if ("A setting is too long".equals(message)) return "settings_length";
        return "settings";
    }

    public static WebDavDiagnostic from(Throwable failure) {
        for (int depth = 0; failure != null && depth < 8; depth++, failure = failure.getCause()) {
            if (failure instanceof Failure) return ((Failure) failure).diagnostic;
        }
        return null;
    }

    public static final class Failure extends IOException {
        public final WebDavDiagnostic diagnostic;

        public Failure(WebDavDiagnostic diagnostic) {
            super("WebDAV operation failed");
            this.diagnostic = Objects.requireNonNull(diagnostic);
        }

    }
}
