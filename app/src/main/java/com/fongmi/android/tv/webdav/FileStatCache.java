package com.fongmi.android.tv.webdav;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/** Only the current run owns these immutable staged files. Metadata alone never proves equality. */
final class FileStatCache {
    private final Map<File, Snapshot> snapshots = new HashMap<>();

    private static final class Snapshot {
        final String identity, digest;
        final long size, modified;
        final File copy;

        Snapshot(File source, String identity, String digest, File copy) {
            this.identity = identity;
            this.digest = digest;
            this.size = source.length();
            this.modified = source.lastModified();
            this.copy = copy;
        }
    }

    File lookup(File source, String identity) throws IOException {
        Snapshot old = snapshots.get(source);
        if (old == null || identity.isEmpty() || !identity.equals(old.identity)
                || old.size != source.length() || old.modified != source.lastModified()
                || !old.copy.isFile() || old.size != old.copy.length()) return null;
        if (!old.digest.equals(WebDavFileIO.fingerprint(source))
                || !old.digest.equals(WebDavFileIO.fingerprint(old.copy))) return null;
        return old.copy;
    }

    void remember(File source, String identity, String digest, File copy) {
        snapshots.put(source, new Snapshot(source, identity, digest, copy));
    }

    void clear() { snapshots.clear(); }
}
