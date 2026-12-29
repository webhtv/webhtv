package com.fongmi.android.tv.player.extractor;

import android.net.Uri;

import com.fongmi.android.tv.ftp.FtpPlaybackProxy;
import com.fongmi.android.tv.player.Source;
import com.fongmi.android.tv.utils.UrlUtil;

import java.util.List;

/**
 * FTPS（FTP over TLS）提取器：宿主原生的 JianPian/P2Pdox 只认 {@code ftp}，Exo 也不支持 ftp 协议，
 * 所以 {@code ftps://} 由本机 {@link FtpPlaybackProxy} 转成 127.0.0.1 的 HTTP 地址再播。
 *
 * <p>只接管 ftps，{@code ftp} 仍交给 JianPian（P2Pdox 有缓存与 P2P 加速，比这里更快）。</p>
 */
public class Ftps implements Source.Extractor {

    @Override
    public boolean match(Uri uri) {
        return List.of("ftps").contains(UrlUtil.scheme(uri));
    }

    @Override
    public String fetch(String url) throws Exception {
        return FtpPlaybackProxy.createUrl(url);
    }

    @Override
    public void stop() {
    }

    @Override
    public void exit() {
    }
}
