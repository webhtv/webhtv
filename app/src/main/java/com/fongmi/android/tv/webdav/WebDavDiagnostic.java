package com.fongmi.android.tv.webdav;

import java.io.IOException;
import java.util.Objects;

public final class WebDavDiagnostic {
    public enum Stage { READ_INDEX, UPLOAD_DATA, DOWNLOAD_DATA, WRITE_TEMP_INDEX, VERIFY_TEMP_INDEX, PUBLISH_INDEX, UNKNOWN }
    public enum Reason { HTTP, ETAG, VERIFY_MISMATCH, NETWORK, CANCELLED, FORMAT, UNKNOWN }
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
