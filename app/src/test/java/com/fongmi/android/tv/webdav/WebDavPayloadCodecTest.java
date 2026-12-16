package com.fongmi.android.tv.webdav;

import org.junit.Test;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import static org.junit.Assert.*;

public class WebDavPayloadCodecTest {
    @Test public void plainManifestRequiresExactPlainFramingAndHonorsLimits() throws Exception {
        byte[] payload = {1, 2, 3};
        byte[] framed = WebDavPayloadCodec.plainManifest(payload, 7);
        assertArrayEquals(payload, WebDavPayloadCodec.openPlainManifest(framed, 7));
        assertThrows(IOException.class, () -> WebDavPayloadCodec.openPlainManifest(new byte[]{'D','T','P',2,1}, 10));
        assertThrows(IOException.class, () -> WebDavPayloadCodec.openPlainManifest(new byte[]{'D','T','E',1,1}, 10));
        assertThrows(IOException.class, () -> WebDavPayloadCodec.openPlainManifest(new byte[]{'D','T','P'}, 10));
        assertThrows(IOException.class, () -> WebDavPayloadCodec.openPlainManifest(framed, 6));
        assertThrows(IOException.class, () -> WebDavPayloadCodec.plainManifest(payload, 6));
    }

    @Test public void rawStreamsEnforceLimitAndPropagateCancellation() throws Exception {
        byte[] bytes = new byte[65]; Arrays.fill(bytes, (byte) 7);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        WebDavPayloadCodec.open("object", new ByteArrayInputStream(bytes), out, bytes.length, () -> {});
        assertArrayEquals(bytes, out.toByteArray());
        assertThrows(IOException.class, () -> WebDavPayloadCodec.open("object", new ByteArrayInputStream(bytes), new ByteArrayOutputStream(), bytes.length - 1, () -> {}));
        assertThrows(IOException.class, () -> WebDavPayloadCodec.open("object", new ByteArrayInputStream(bytes), new ByteArrayOutputStream(), bytes.length, () -> { throw new IOException("cancelled"); }));
    }
}
