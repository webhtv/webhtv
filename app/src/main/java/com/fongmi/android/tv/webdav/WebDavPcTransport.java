package com.fongmi.android.tv.webdav;

import java.io.IOException;
import java.util.function.BooleanSupplier;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;

public final class WebDavPcTransport {
    private static final WebDavTransport.NamedFile FILE = new WebDavTransport.NamedFile(
            "webhtv-pc-sync-v1.json", WebDavPcSyncCodec.MAX_DOCUMENT_BYTES,
            MediaType.get("application/json; charset=utf-8"), true);
    private final WebDavTransport transport;

    public WebDavPcTransport(String directoryUrl, String username, String password) {
        transport = new WebDavTransport(directoryUrl, username, password, false);
    }

    WebDavPcTransport(OkHttpClient client, String directoryUrl, String username, String password) {
        transport = new WebDavTransport(client, directoryUrl, username, password, false);
    }

    public void cancel() { transport.cancel(); }

    public void setRequestsAllowed(BooleanSupplier guard) { transport.setRequestsAllowed(guard); }

    void checkAllowed() throws IOException { transport.checkAllowed(); }

    WebDavTransport.Fetched fetch(WebDavCrypto.Check check) throws IOException {
        return transport.fetchNamed(FILE, guarded(check));
    }

    boolean publish(byte[] bytes, String previous, WebDavCrypto.Check check) throws IOException {
        return transport.publishNamed(FILE, bytes, previous, guarded(check));
    }

    private WebDavCrypto.Check guarded(WebDavCrypto.Check check) {
        return () -> {
            check.run();
            checkAllowed();
        };
    }
}
