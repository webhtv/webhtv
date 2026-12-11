package com.fongmi.android.tv.player.cenc;

import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.net.OkHttp;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * 非分片 MP4（moov 采样表）的 CENC 样本索引。
 * <p>
 * media3 的 Mp4Extractor 只在分片 MP4（traf）里解析加密信息，走采样表这条路径时从不输出
 * cryptoData，所以"直链 + ClearKey 交给 Exo 解密"必然失败（表现为 Invalid NAL length）。
 * 这里按 ISO 23001-7 自己解析一遍：从 tenc 取方案/IV 长度，从 senc 取每样本 IV，
 * 用 stsz/stco/stsc 还原每个样本的绝对文件偏移，交给本地代理按样本解密。
 */
public final class CencIndex {

    private static final String TAG = "cenc";
    private static final int HEAD_STEP = 512 * 1024;
    private static final int MAX_HEAD = 16 * 1024 * 1024;

    private final long total;
    private final long[] offsets;
    private final int[] sizes;
    private final byte[][] ivs;
    private final int[] ivSizes;
    private final int cipherSuite;

    private CencIndex(long total, long[] offsets, int[] sizes, byte[][] ivs, int[] ivSizes, int cipherSuite) {
        this.total = total;
        this.offsets = offsets;
        this.sizes = sizes;
        this.ivs = ivs;
        this.ivSizes = ivSizes;
        this.cipherSuite = cipherSuite;
    }

    public long totalSize() {
        return total;
    }

    public int sampleCount() {
        return offsets.length;
    }

    public long offset(int index) {
        return offsets[index];
    }

    public int size(int index) {
        return sizes[index];
    }

    public byte[] iv(int index) {
        return ivs[index];
    }

    public int ivSize(int index) {
        return ivSizes[index];
    }

    public int cipherSuite() {
        return cipherSuite;
    }

    /** 第一个起点 >= position 的样本下标（二分）。 */
    public int lowerBound(long position) {
        int lo = 0;
        int hi = offsets.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (offsets[mid] < position) lo = mid + 1;
            else hi = mid;
        }
        return lo;
    }

    // ---------------------------------------------------------------- build

    public static CencIndex build(String url, Map<String, String> headers) throws IOException {
        long[] totalOut = new long[]{-1};
        byte[] head = fetch(url, 0, HEAD_STEP - 1, headers, totalOut);
        long total = totalOut[0];
        if (total <= 0) throw new IOException("unknown content length");
        int moovOffset = -1;
        int moovEnd = -1;
        long needed = Math.min(total, HEAD_STEP);
        for (int round = 0; round < 6; round++) {
            Box moov = findTopLevel(head, "moov");
            if (moov != null && moov.end <= head.length) {
                moovOffset = moov.offset;
                moovEnd = moov.end;
                break;
            }
            if (moov != null) needed = moov.end;
            if (needed >= total) needed = total;
            if (needed > MAX_HEAD) throw new IOException("moov beyond head limit " + needed);
            if (head.length >= needed) throw new IOException("moov truncated");
            head = fetch(url, 0, needed - 1, headers, null);
        }
        if (moovOffset < 0) throw new IOException("moov not found");
        Parsed parsed = parseMoov(head, moovOffset, moovEnd);
        if (parsed.samples.isEmpty()) throw new IOException("no encrypted sample");
        parsed.samples.sort((a, b) -> Long.compare(a.offset, b.offset));
        int count = parsed.samples.size();
        long[] offsets = new long[count];
        int[] sizes = new int[count];
        byte[][] ivs = new byte[count][];
        int[] ivSizes = new int[count];
        for (int i = 0; i < count; i++) {
            Sample sample = parsed.samples.get(i);
            offsets[i] = sample.offset;
            sizes[i] = sample.size;
            ivs[i] = sample.iv;
            ivSizes[i] = sample.ivSize;
        }
        SpiderDebug.log(TAG, "index samples=%d suite=%d total=%d moov=%d-%d subsample=%s", count, parsed.cipherSuite, total, moovOffset, moovEnd, parsed.hasSubsample);
        return new CencIndex(total, offsets, sizes, ivs, ivSizes, parsed.cipherSuite);
    }

    static byte[] fetch(String url, long start, long end, Map<String, String> headers, long[] totalOut) throws IOException {
        Request.Builder builder = new Request.Builder().url(url).get().header("Range", "bytes=" + start + "-" + end);
        if (headers != null) {
            for (Map.Entry<String, String> entry : headers.entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null) continue;
                builder.header(entry.getKey(), entry.getValue());
            }
        }
        OkHttpClient client = OkHttp.client();
        Response response = client.newCall(builder.build()).execute();
        try (ResponseBody body = response.body()) {
            if (response.code() != 206 && response.code() != 200) throw new IOException("http " + response.code());
            if (totalOut != null && totalOut[0] <= 0) totalOut[0] = resolveTotal(response, start);
            if (body == null) return new byte[0];
            long limit = end - start + 1;
            InputStream in = body.byteStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream((int) Math.min(limit, 4 * 1024 * 1024));
            byte[] buffer = new byte[64 * 1024];
            long count = 0;
            int read;
            while (count < limit && (read = in.read(buffer, 0, (int) Math.min(buffer.length, limit - count))) > 0) {
                out.write(buffer, 0, read);
                count += read;
            }
            return out.toByteArray();
        } finally {
            response.close();
        }
    }

    private static long resolveTotal(Response response, long start) {
        String contentRange = response.header("Content-Range");
        if (contentRange != null) {
            int slash = contentRange.lastIndexOf('/');
            if (slash > 0) {
                try {
                    return Long.parseLong(contentRange.substring(slash + 1).trim());
                } catch (NumberFormatException ignored) {
                }
            }
        }
        String contentLength = response.header("Content-Length");
        if (contentLength != null) {
            try {
                return Long.parseLong(contentLength.trim()) + (response.code() == 206 ? start : 0);
            } catch (NumberFormatException ignored) {
            }
        }
        return -1;
    }

    // ---------------------------------------------------------------- boxes

    static final class Box {

        final String type;
        final int offset;
        final int end;

        Box(String type, int offset, int end) {
            this.type = type;
            this.offset = offset;
            this.end = end;
        }

        int body() {
            return offset + 8;
        }

        int size() {
            return end - offset;
        }
    }

    static List<Box> children(byte[] data, int start, int end) {
        List<Box> list = new ArrayList<>();
        int i = start;
        while (i + 8 <= end) {
            long size = readUInt32(data, i);
            String type = new String(data, i + 4, 4, StandardCharsets.ISO_8859_1);
            int header = 8;
            long realSize = size;
            if (size == 1) {
                if (i + 16 > end) break;
                realSize = readUInt64(data, i + 8);
                header = 16;
            } else if (size == 0) {
                realSize = end - i;
            }
            if (realSize < header || i + realSize > end) break;
            list.add(new Box(type, i, (int) (i + realSize)));
            i += (int) realSize;
        }
        return list;
    }

    static Box find(List<Box> boxes, String type) {
        for (Box box : boxes) if (type.equals(box.type)) return box;
        return null;
    }

    static Box findTopLevel(byte[] data, String type) {
        int i = 0;
        while (i + 8 <= data.length) {
            long size = readUInt32(data, i);
            String name = new String(data, i + 4, 4, StandardCharsets.ISO_8859_1);
            long realSize = size == 0 ? data.length - i : size == 1 ? readUInt64(data, i + 8) : size;
            if (realSize < 8) return null;
            int boxEnd = (int) Math.min(Integer.MAX_VALUE, i + realSize);
            if (type.equals(name)) return new Box(name, i, boxEnd);
            if (boxEnd > data.length) return null;
            i = boxEnd;
        }
        return null;
    }

    static long readUInt32(byte[] data, int offset) {
        return ((long) (data[offset] & 0xff) << 24) | ((data[offset + 1] & 0xff) << 16) | ((data[offset + 2] & 0xff) << 8) | (data[offset + 3] & 0xff);
    }

    static long readUInt64(byte[] data, int offset) {
        return (readUInt32(data, offset) << 32) | readUInt32(data, offset + 4);
    }

    static int readInt32(byte[] data, int offset) {
        return (int) readUInt32(data, offset);
    }

    static int readUInt16(byte[] data, int offset) {
        return ((data[offset] & 0xff) << 8) | (data[offset + 1] & 0xff);
    }

    // ---------------------------------------------------------------- stbl

    static final class Sample {

        long offset;
        int size;
        byte[] iv;
        int ivSize;
    }

    static final class Parsed {

        final List<Sample> samples = new ArrayList<>();
        int cipherSuite = 1;
        boolean hasSubsample;
    }

    private static Parsed parseMoov(byte[] data, int moovOffset, int moovEnd) {
        Parsed parsed = new Parsed();
        for (Box trak : children(data, moovOffset + 8, moovEnd)) {
            if (!"trak".equals(trak.type)) continue;
            Box mdia = find(children(data, trak.body(), trak.end), "mdia");
            if (mdia == null) continue;
            Box minf = find(children(data, mdia.body(), mdia.end), "minf");
            if (minf == null) continue;
            Box stbl = find(children(data, minf.body(), minf.end), "stbl");
            if (stbl == null) continue;
            List<Box> stblChildren = children(data, stbl.body(), stbl.end);
            Track track = new Track();
            if (!readProtection(data, stblChildren, track)) continue;
            if (!readSizes(data, find(stblChildren, "stsz"), track)) continue;
            if (!readChunks(data, find(stblChildren, "stco"), find(stblChildren, "co64"), find(stblChildren, "stsc"), track)) continue;
            readIvs(data, find(stblChildren, "senc"), track, parsed);
            parsed.cipherSuite = track.cipherSuite;
            parsed.samples.addAll(track.expand());
        }
        return parsed;
    }

    /**
     * 判断这条轨是不是加密轨并取壳信息。
     * <p>
     * 不拿 tenc 的 isProtected 当判据：现网文件里这个字段的字节偏移并不统一
     * （FullBox 之后可能多出一个保留字节），按字段位置读会把加密轨判成明文轨。
     * 可靠的判据是 sinf（保护信息盒）是否存在。
     * <p>
     * sample entry 的子盒起点按上报的 entry 类型取：视频 78、音频 28；
     * 现网两类都有，个别封装类型字段也不规范，所以两个起点都试，认到 sinf 为止。
     */
    private static boolean readProtection(byte[] data, List<Box> stbl, Track track) {
        Box stsd = find(stbl, "stsd");
        if (stsd == null) return false;
        // stsd: FullBox(4) + entry_count(4) 之后才是 sample entry
        for (Box entry : children(data, stsd.body() + 8, stsd.end)) {
            int audioStart = entry.body() + 28;
            int videoStart = entry.body() + 78;
            Box sinf = find(children(data, videoStart, entry.end), "sinf");
            if (sinf == null) sinf = find(children(data, audioStart, entry.end), "sinf");
            if (sinf == null) continue;
            track.encrypted = true;
            List<Box> sinfChildren = children(data, sinf.body(), sinf.end);
            Box schm = find(sinfChildren, "schm");
            if (schm != null) {
                String scheme = new String(data, schm.body() + 4, 4, StandardCharsets.ISO_8859_1);
                track.cipherSuite = "cbcs".equals(scheme) || "cbc1".equals(scheme) ? 2 : 1;
            }
            List<Box> holder = sinfChildren;
            Box schi = find(sinfChildren, "schi");
            if (schi != null) holder = children(data, schi.body(), schi.end);
            Box tenc = find(holder, "tenc");
            if (tenc == null) tenc = find(sinfChildren, "tenc");
            if (tenc != null) readTenc(data, tenc, track);
            return true;
        }
        return false;
    }

    /**
     * tenc 里的 isProtected/ivSize 位置按规范应在 FullBox 之后第一个字节起，
     * 但现网文件并不一致，所以按候选位置找"看起来像 IV 长度的那一对"。
     * IV 长度最终以 senc 实际布局为准，这里的值只是兜底。
     */
    private static void readTenc(byte[] data, Box tenc, Track track) {
        int base = tenc.body();
        int end = Math.min(tenc.end, base + 40);
        for (int p = base + 4; p + 18 <= end; p++) {
            int ivSize = data[p + 1] & 0xff;
            if (ivSize != 8 && ivSize != 16) continue;
            int protectedFlag = data[p] & 0xff;
            if (protectedFlag > 1) continue;
            track.ivSize = ivSize;
            track.kid = Arrays.copyOfRange(data, p + 2, p + 18);
            return;
        }
    }

    private static boolean readSizes(byte[] data, Box stsz, Track track) {
        if (stsz == null) return false;
        int p = stsz.body();
        long fixed = readUInt32(data, p + 4);
        int count = readInt32(data, p + 8);
        if (count <= 0 || count > 5_000_000) return false;
        track.count = count;
        track.sizes = new int[count];
        if (fixed > 0) {
            Arrays.fill(track.sizes, (int) fixed);
            return true;
        }
        int q = p + 12;
        for (int i = 0; i < count; i++, q += 4) {
            if (q + 4 > stsz.end) return false;
            track.sizes[i] = readInt32(data, q);
        }
        return true;
    }

    private static boolean readChunks(byte[] data, Box stco, Box co64, Box stsc, Track track) {
        if (stsc == null) return false;
        Box chunks = stco != null ? stco : co64;
        if (chunks == null) return false;
        boolean wide = co64 != null;
        int p = chunks.body();
        int chunkCount = readInt32(data, p + 4);
        if (chunkCount <= 0) return false;
        long[] offsets = new long[chunkCount];
        int q = p + 8;
        for (int i = 0; i < chunkCount; i++) {
            offsets[i] = wide ? readUInt64(data, q) : readUInt32(data, q);
            q += wide ? 8 : 4;
        }
        int s = stsc.body();
        int entryCount = readInt32(data, s + 4);
        if (entryCount <= 0) return false;
        int[][] entries = new int[entryCount][2];
        int r = s + 8;
        for (int i = 0; i < entryCount; i++, r += 12) {
            entries[i][0] = readInt32(data, r);
            entries[i][1] = readInt32(data, r + 4);
        }
        track.chunkOffsets = offsets;
        track.entries = entries;
        return true;
    }

    private static void readIvs(byte[] data, Box senc, Track track, Parsed parsed) {
        if (senc == null || track.count <= 0) return;
        int p = senc.body();
        int flags = (int) (readUInt32(data, p) & 0xffffff);
        boolean hasSubsample = (flags & 0x2) != 0;
        int count = readInt32(data, p + 4);
        if (count <= 0 || count > track.count) count = track.count;
        int body = senc.end - (p + 8);
        // senc 的实际字节数直接决定每样本 IV 的长度，比信 tenc 里的字段可靠
        if (!hasSubsample && count > 0) {
            int size = body / count;
            if (body % count == 0 && (size == 8 || size == 16)) track.ivSize = size;
        }
        int q = p + 8;
        track.ivs = new byte[count][];
        track.subsample = new boolean[count];
        for (int i = 0; i < count; i++) {
            if (q + track.ivSize > senc.end) break;
            track.ivs[i] = Arrays.copyOfRange(data, q, q + track.ivSize);
            q += track.ivSize;
            if (hasSubsample) {
                if (q + 2 > senc.end) break;
                int subs = readUInt16(data, q);
                q += 2 + subs * 6;
                track.subsample[i] = subs > 0;
                if (subs > 0) parsed.hasSubsample = true;
            }
        }
    }

    static final class Track {

        int[] sizes;
        int count;
        long[] chunkOffsets;
        int[][] entries;
        byte[][] ivs;
        boolean[] subsample;
        byte[] kid;
        boolean encrypted;
        int ivSize;
        int cipherSuite = 1;

        List<Sample> expand() {
            List<Sample> list = new ArrayList<>();
            if (sizes == null || chunkOffsets == null || entries == null) return list;
            if (!encrypted || ivSize <= 0) return list;
            int entry = 0;
            int index = 0;
            for (int chunk = 0; chunk < chunkOffsets.length && index < count; chunk++) {
                while (entry + 1 < entries.length && entries[entry + 1][0] <= chunk + 1) entry++;
                int perChunk = entries[entry][1];
                long offset = chunkOffsets[chunk];
                for (int k = 0; k < perChunk && index < count; k++, index++) {
                    Sample sample = new Sample();
                    sample.offset = offset;
                    sample.size = sizes[index];
                    sample.ivSize = ivSize;
                    sample.iv = ivs != null && index < ivs.length ? ivs[index] : null;
                    offset += sizes[index];
                    list.add(sample);
                }
            }
            return list;
        }
    }
}
