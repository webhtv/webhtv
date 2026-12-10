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

    public enum Stage { READ_INDEX, UPLOAD_DATA, DOWNLOAD_DATA, WRITE_TEMP_INDEX, VERIFY_TEMP_INDEX, PUBLISH_INDEX, UNKNOWN }
    public enum Reason { HTTP, ETAG, VERIFY_MISMATCH, NETWORK, CANCELLED, FORMAT, MISSING_INDEX, UNKNOWN }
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
