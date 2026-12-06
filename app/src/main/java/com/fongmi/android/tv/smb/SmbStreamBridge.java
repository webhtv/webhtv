package com.fongmi.android.tv.smb;

import java.io.IOException;

/**
 * 给 WebPlayerApi 用的公开入口：网页端把 SMB 文件当成和本地文件一样的
 * 可随机读的流来服务，不再绕 SmbPlaybackProxy 那套独立端口。
 * 内部仍是 SmbStreamReader（句柄池 + 预读窗口），只是换了个调用方。
 */
public final class SmbStreamBridge {

    private final SmbStreamReader reader;

    private SmbStreamBridge(SmbStreamReader reader) {
        this.reader = reader;
    }

    public static SmbStreamBridge open(String host, String share, String path,
                                       String username, String password, String domain) {
        String key = (host == null ? "" : host) + "|" + (share == null ? "" : share) + "|" + (path == null ? "" : path);
        return new SmbStreamBridge(SmbStreamReader.open(key, host, share, path, username, password, domain));
    }

    public long length() throws IOException {
        return reader.length();
    }

    public int read(long position, byte[] target, int offset, int length) throws IOException {
        return reader.read(position, target, offset, length);
    }

    public void close() {
        reader.close();
    }
}
