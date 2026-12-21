package com.fongmi.android.tv.webdav;

public final class WebDavConflict {
    public enum Choice { LOCAL, REMOTE }

    public final String key;
    public final WebDavModule module;
    public final String localVersion, remoteVersion, description;
    public final boolean localMatches, localDeleted, remoteDeleted;
    public final long localModifiedAt, remoteModifiedAt;

    public WebDavConflict(String key, WebDavModule module, String localVersion, String remoteVersion, String description) {
        this(key, module, localVersion, remoteVersion, description, true, 0, 0, false, false);
    }

    public WebDavConflict(String key, WebDavModule module, String localVersion, String remoteVersion, String description,
            boolean localMatches, long localModifiedAt, long remoteModifiedAt, boolean localDeleted, boolean remoteDeleted) {
        this.key = key;
        this.module = module;
        this.localVersion = localVersion;
        this.remoteVersion = remoteVersion;
        this.description = description;
        this.localMatches = localMatches;
        this.localModifiedAt = localModifiedAt;
        this.remoteModifiedAt = remoteModifiedAt;
        this.localDeleted = localDeleted;
        this.remoteDeleted = remoteDeleted;
    }
}
