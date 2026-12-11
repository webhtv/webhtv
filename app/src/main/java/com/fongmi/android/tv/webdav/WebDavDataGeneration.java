package com.fongmi.android.tv.webdav;

import android.util.AtomicFile;
import com.fongmi.android.tv.App;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

public final class WebDavDataGeneration {
    static final Object LOCK = new Object();
    private static boolean invalid;

    private WebDavDataGeneration() {}

    public static void duringLegacyRestore(Runnable restore) {
        synchronized (LOCK) {
            invalid = true;
            renew();
            restore.run();
        }
    }

    static String epoch() {
        synchronized (LOCK) {
            if (invalid) return renew();
            try {
                String value = new String(file().readFully(), StandardCharsets.US_ASCII);
                return UUID.fromString(value).toString().equals(value) ? value : "";
            } catch (FileNotFoundException e) {
                return renew();
            } catch (Exception e) {
                return "";
            }
        }
    }

    private static AtomicFile file() {
        return new AtomicFile(new File(App.get().getNoBackupFilesDir(), "webdav-data-epoch"));
    }

    private static String renew() {
        AtomicFile marker = null;
        FileOutputStream stream = null;
        try {
            marker = file();
            String value = UUID.randomUUID().toString();
            stream = marker.startWrite();
            stream.write(value.getBytes(StandardCharsets.US_ASCII));
            stream.getFD().sync();
            marker.finishWrite(stream);
            stream = null;
            if (!value.equals(new String(marker.readFully(), StandardCharsets.US_ASCII))) throw new IllegalStateException("Epoch not confirmed");
            invalid = false;
            return value;
        } catch (Exception e) {
            invalid = true;
            if (marker != null) {
                try { if (stream != null) marker.failWrite(stream); } catch (Exception ignored) {}
                try { marker.delete(); } catch (Exception ignored) {}
            }
            return "";
        }
    }
}
