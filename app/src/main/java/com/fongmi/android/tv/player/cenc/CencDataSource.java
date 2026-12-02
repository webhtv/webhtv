package com.fongmi.android.tv.player.cenc;

import androidx.media3.common.C;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.TransferListener;

import com.github.catvod.crawler.SpiderDebug;

import java.io.IOException;
import java.security.GeneralSecurityException;

/**
 * 数据源层 CENC 软解密。
 * <p>
 * 包在真正的取流数据源外面：索引已登记（见 {@link CencRegistry}）时，read 到的每个字节都按
 * 所在样本就地 AES-CTR 还原，解析器与解码器只看到明文；没有登记就原样透传。
 * <p>
 * 放在这里而不是本地 HTTP 代理的原因：读多少解多少，不需要分段上限、不会出现「读完一段
 * 被当成文件结尾」的重试，seek 由 {@link DataSource#open(DataSpec)} 的 position 直接处理。
 */
public final class CencDataSource implements DataSource {

    private static final String TAG = "cenc";

    private final DataSource upstream;
    private CencRegistry.Entry entry;
    private CencCipher cipher;
    private long position;
    private long total;
    private long discard;
    private int failures;

    public CencDataSource(DataSource upstream) {
        this.upstream = upstream;
    }

    @Override
    public void addTransferListener(TransferListener transferListener) {
        upstream.addTransferListener(transferListener);
    }

    @Override
    public long open(DataSpec dataSpec) throws IOException {
        entry = CencRegistry.find(dataSpec.uri.toString());
        long opened = upstream.open(dataSpec);
        position = dataSpec.position;
        discard = 0L;
        if (entry == null) return opened;
        total = entry.index().totalSize();
        if (position > total) throw new IOException("cenc position out of range " + position + "/" + total);
        long expected = total - position;
        // 上游忽略 Range 回了整文件（200）时，本地服务位置已经在 position，必须先把前面的字节排空
        if (opened >= 0 && opened == total && expected != total) discard = position;
        cipher = null;
        try {
            cipher = new CencCipher(entry.key());
        } catch (GeneralSecurityException e) {
            throw new IOException("cenc aes init failed", e);
        }
        long length = opened >= 0
                ? (discard > 0L ? expected : opened)
                : (dataSpec.length != C.LENGTH_UNSET ? dataSpec.length : expected);
        SpiderDebug.log(TAG, "source open position=%d length=%d total=%d opened=%d discard=%d", position, length, total, opened, discard);
        return length;
    }

    @Override
    public int read(byte[] buffer, int offset, int length) throws IOException {
        if (discard > 0L) {
            while (discard > 0L) {
                int n = upstream.read(buffer, offset, (int) Math.min(discard, length));
                if (n < 0) throw new IOException("cenc discard eof rem=" + discard);
                discard -= n;
            }
        }
        int read = upstream.read(buffer, offset, length);
        if (read > 0) {
            if (entry != null) decrypt(buffer, offset, read);
            position += read;
        }
        return read;
    }

    /** 按样本区间还原 buffer 里这段明文的密文（对应文件偏移 {@link #position}）。 */
    private void decrypt(byte[] buffer, int offset, int length) throws IOException {
        CencIndex index = entry.index();
        long start = position;
        long end = start + length - 1;
        int sample = index.lowerBound(start);
        if (sample > 0 && index.offset(sample - 1) + index.size(sample - 1) > start) sample--;
        long cursor = start;
        while (sample < index.sampleCount() && cursor <= end) {
            long sampleStart = index.offset(sample);
            long sampleEnd = sampleStart + index.size(sample) - 1;
            if (sampleEnd < cursor) {
                sample++;
                continue;
            }
            long from = Math.max(cursor, sampleStart);
            long to = Math.min(end, sampleEnd);
            byte[] iv = index.iv(sample);
            if (iv == null) throw new IOException("cenc missing iv at sample " + sample);
            try {
                cipher.decrypt(iv, index.ivSize(sample), from - sampleStart, buffer, offset + (int) (from - start), (int) (to - from + 1));
            } catch (Throwable e) {
                if (failures++ == 0) SpiderDebug.log(TAG, "decrypt failed at sample=%d pos=%d error=%s", sample, from, e.toString());
                throw new IOException("cenc decrypt failed at sample " + sample, e);
            }
            cursor = to + 1;
            sample++;
        }
    }

    @Override
    public android.net.Uri getUri() {
        return upstream.getUri();
    }

    @Override
    public void close() throws IOException {
        entry = null;
        cipher = null;
        upstream.close();
    }

    /** 每次取流都新建实例，登记表按 URL 查询，命中才解密。 */
    public static final class Factory implements DataSource.Factory {

        private final DataSource.Factory upstream;

        public Factory(DataSource.Factory upstream) {
            this.upstream = upstream;
        }

        @Override
        public DataSource createDataSource() {
            return new CencDataSource(upstream.createDataSource());
        }
    }
}
