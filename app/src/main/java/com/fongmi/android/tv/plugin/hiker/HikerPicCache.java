package com.fongmi.android.tv.plugin.hiker;

import android.text.TextUtils;

import com.github.catvod.crawler.SpiderDebug;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 网页端（{@code /webplayer/hikerpic}）规则图的取图去重与短期缓存。
 *
 * <p>漫画图集的每张图都要「按图床取密文 + 跑规则自带解密脚本」，一张图在实机上动辄几十秒。
 * 浏览器一次只并发几条连接，但它会在滚动、重排、重试时重复请求同一张图；没有去重时
 * 同一张图会被并行取好几遍、解好几遍，连接配额被自己耗光，图集看起来就是一直黑着。
 *
 * <p>这里只做三件事：
 * <ul>
 *   <li><b>同一张图同一时刻只有一份加载</b>：后到的请求挂在同一份 FutureTask 上，取完共用结果；</li>
 *   <li><b>解完的明文短期留在内存</b>：滑动来回、图集重开不再重新取图重解密；</li>
 *   <li><b>解完的明文落磁盘</b>：返回详情、重开图集、换端再看同一章时直接读盘。</li>
 * </ul>
 * 磁盘缓存放在 {@code cache/hiker_pic}，目录登记在 {@code CacheModuleId.GLIDE} 下（与 SMB 缩略图、
 * 快进预览帧同一套口径：统计、锁定、清理一起走），目录内的容量上限与淘汰由本类自管，
 * 不跟着图片缓存那个「不设上限」的开关无限长。落盘的是解密后的最终明文（不是密文）。
 */
public final class HikerPicCache {

    private static final String TAG = "hiker";

    /**
     * 内存里最多留这么多明文图：漫画单张解密后常在 1~4MB，32MB 约盖住一屏多一点。
     * 电视端那批盒子堆内存小，留太大反而会把播放器挤出去，够「滑回去不用重取」就行。
     */
    private static final long MEM_LIMIT_BYTES = 32L * 1024L * 1024L;

    /** 取一张图的上限：超过就当作这一张失败，宁可让浏览器先去取别的图，也不整屏一起卡住。 */
    private static final long WAIT_SECONDS = 45;

    /** 预取只排队这么多张：一屏加前后各两张约十来张，翻得快时允许再压一层，堆不满线程池。 */
    private static final int PREFETCH_QUEUE = 24;

    private static final Map<String, byte[]> MEM = new LinkedHashMap<String, byte[]>(16, 0.75f, true) {
        private long bytes;

        @Override
        public byte[] put(String key, byte[] value) {
            byte[] old = super.put(key, value);
            if (old != null) bytes -= old.length;
            bytes += value.length;
            return old;
        }

        @Override
        public byte[] remove(Object key) {
            byte[] old = super.remove(key);
            if (old != null) bytes -= old.length;
            return old;
        }

        @Override
        public void clear() {
            super.clear();
            bytes = 0;
        }

        @Override
        protected boolean removeEldestEntry(Map.Entry<String, byte[]> eldest) {
            if (bytes <= MEM_LIMIT_BYTES) return false;
            bytes -= eldest.getValue().length;
            return true;
        }
    };

    private static final ConcurrentHashMap<String, FutureTask<byte[]>> IN_FLIGHT = new ConcurrentHashMap<>();

    /**
     * 预取专用的小线程池：单张漫画图常有一两兆、图床单张要 3~5 秒，3 条线程只够一秒填一张，
     * 前后各两张的预取永远赶不上翻页，所以按「一屏能同时挂几条连接」给到 6 条，队列也放宽一档。
     */
    private static final int PREFETCH_THREADS = 6;
    private static final ThreadPoolExecutor PREFETCH = new ThreadPoolExecutor(PREFETCH_THREADS, PREFETCH_THREADS, 30, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(PREFETCH_QUEUE), new java.util.concurrent.ThreadFactory() {
        private final AtomicInteger seq = new AtomicInteger();

        @Override
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(runnable, "hiker-pic-prefetch-" + seq.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        }
    }, new ThreadPoolExecutor.DiscardPolicy());

    private HikerPicCache() {
    }

    /** 取一张图（明文图片字节）。同一 key 并发进来只会真正加载一次。 */
    public interface Loader {
        byte[] load();
    }

    public static byte[] get(String key, Loader loader) {
        long start = System.currentTimeMillis();
        byte[] hit = memGet(key);
        if (hit != null) {
            SpiderDebug.log(TAG, "hikerPic 内存命中 len=%d cost=%dms", hit.length, System.currentTimeMillis() - start);
            return hit;
        }
        byte[] onDisk = diskGet(key);
        if (onDisk != null) {
            // 读盘命中也回填内存：同一次浏览里后续滚动都走内存，不再碰磁盘。
            memPut(key, onDisk);
            SpiderDebug.log(TAG, "hikerPic 磁盘命中 len=%d cost=%dms", onDisk.length, System.currentTimeMillis() - start);
            return onDisk;
        }
        FutureTask<byte[]> task = new FutureTask<>(() -> {
            byte[] bytes = loader.load();
            if (bytes != null && bytes.length > 0) {
                memPut(key, bytes);
                diskPut(key, bytes);
            }
            return bytes;
        });
        FutureTask<byte[]> running = IN_FLIGHT.putIfAbsent(key, task);
        boolean owner = running == null;
        if (owner) {
            task.run();
            IN_FLIGHT.remove(key, task);
        } else {
            task = running;
        }
        try {
            byte[] bytes = task.get(WAIT_SECONDS, TimeUnit.SECONDS);
            SpiderDebug.log(TAG, "hikerPic 取图完成 len=%d 合并=%s cost=%dms",
                    bytes == null ? 0 : bytes.length, String.valueOf(!owner), System.currentTimeMillis() - start);
            return bytes;
        } catch (TimeoutException e) {
            SpiderDebug.log(TAG, "hikerPic 取图超时（>%ds），本张失败 cost=%dms", WAIT_SECONDS, System.currentTimeMillis() - start);
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (ExecutionException e) {
            SpiderDebug.log(TAG, "hikerPic 取图异常 err=%s", e.getCause() == null ? e.toString() : e.getCause().toString());
            return null;
        }
    }

    /**
     * 后台预取一张图：图集刚打开时先把首屏几张排上队，浏览器随后发出的请求就能直接命中或合并。
     * 已经在内存里、或者已经有一份请求在飞，就不再排（不会增加任何网络请求）。
     */
    public static void prefetch(String key, Loader loader) {
        if (key == null || key.isEmpty()) return;
        if (memGet(key) != null || IN_FLIGHT.containsKey(key)) return;
        try {
            PREFETCH.execute(() -> get(key, loader));
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "hikerPic 预取排队失败 err=%s", e.toString());
        }
    }

    private static byte[] memGet(String key) {
        if (key == null) return null;
        synchronized (MEM) {
            return MEM.get(key);
        }
    }

    private static void memPut(String key, byte[] value) {
        if (key == null || value == null) return;
        synchronized (MEM) {
            MEM.put(key, value);
        }
    }

    /* ---------------- 磁盘缓存：自己的目录，挂在图片缓存模块下一起统计与清理 ---------------- */

    /** 磁盘目录名：与 SmbThumbnailCache/SeekPreviewFrameCache 一样挂在 GLIDE 模块下（见 CacheModuleRegistry）。 */
    public static final String DISK_DIR = "hiker_pic";
    /** 目录自管上限：漫画单张 1~2MB，200MB 够放一百来页；到 160MB 起按最后访问时间淘汰。 */
    private static final long DISK_MAX_BYTES = 200L * 1024L * 1024L;
    private static final long DISK_TRIM_TO_BYTES = 160L * 1024L * 1024L;
    /** 单张超过这个大小就不落盘：正常漫画图一两兆，再大的多半是站点异常返回，别拿它占额度。 */
    private static final int DISK_MAX_ENTRY_BYTES = 12 * 1024 * 1024;

    private static byte[] diskGet(String key) {
        if (TextUtils.isEmpty(key)) return null;
        try {
            java.io.File file = diskFile(key);
            if (file == null || !file.isFile() || file.length() <= 0) return null;
            byte[] bytes = readAll(file);
            if (bytes == null) {
                // 文件在但读不出来（写坏/被清理截断）：删掉，下次重新取图写一份。
                //noinspection ResultOfMethodCallIgnored
                file.delete();
                return null;
            }
            // 更新访问时间：淘汰按最后使用时间挑，不做「读一次重写一次」。
            //noinspection ResultOfMethodCallIgnored
            file.setLastModified(System.currentTimeMillis());
            return bytes;
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "hikerPic 读磁盘失败 err=%s", e.toString());
            return null;
        }
    }

    private static void diskPut(String key, byte[] bytes) {
        if (TextUtils.isEmpty(key) || bytes == null || bytes.length == 0) return;
        if (bytes.length > DISK_MAX_ENTRY_BYTES) {
            SpiderDebug.log(TAG, "hikerPic 不落盘（单张过大） len=%d", bytes.length);
            return;
        }
        try {
            java.io.File file = diskFile(key);
            if (file == null) return;
            java.io.File dir = file.getParentFile();
            if (dir != null && !dir.exists() && !dir.mkdirs()) return;
            // 先写临时文件再改名：并发读到的永远是完整文件，不会读到半张图。
            java.io.File tmp = new java.io.File(file.getAbsolutePath() + ".tmp");
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(tmp)) {
                out.write(bytes);
                out.flush();
            }
            if (!tmp.renameTo(file)) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
                return;
            }
            trimDiskIfNeeded();
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "hikerPic 写磁盘失败 err=%s", e.toString());
        }
    }

    /** 目录超过上限就按最后访问时间删到目标值；只在本线程写完后做一次，不额外起线程。 */
    private static void trimDiskIfNeeded() {
        java.io.File dir = diskDir();
        if (dir == null) return;
        java.io.File[] files = dir.listFiles();
        if (files == null || files.length == 0) return;
        long total = 0;
        for (java.io.File f : files) total += f.isFile() ? f.length() : 0;
        if (total <= DISK_MAX_BYTES) return;
        java.util.Arrays.sort(files, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        for (java.io.File f : files) {
            if (total <= DISK_TRIM_TO_BYTES) break;
            long length = f.isFile() ? f.length() : 0;
            if (f.isFile() && f.delete()) total -= length;
        }
        SpiderDebug.log(TAG, "hikerPic 磁盘目录已淘汰到 %dMB", total / (1024L * 1024L));
    }

    private static java.io.File diskDir() {
        try {
            android.content.Context context = com.fongmi.android.tv.App.get();
            if (context == null) return null;
            java.io.File dir = new java.io.File(context.getCacheDir(), DISK_DIR);
            if (!dir.exists() && !dir.mkdirs()) return null;
            return dir;
        } catch (Throwable e) {
            return null;
        }
    }

    /** 一个键对应一个文件：文件名用 sha256，键里有地址、@js= 脚本和头，不能直接当文件名。 */
    private static java.io.File diskFile(String key) {
        java.io.File dir = diskDir();
        if (dir == null) return null;
        return new java.io.File(dir, sha256(key) + ".img");
    }

    private static String sha256(String key) {
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(key.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                String hex = Integer.toHexString(b & 0xFF);
                if (hex.length() == 1) out.append('0');
                out.append(hex);
            }
            return out.toString();
        } catch (Throwable e) {
            return Integer.toHexString(key.hashCode()) + "_" + key.length();
        }
    }

    private static byte[] readAll(java.io.File file) throws java.io.IOException {
        long length = file.length();
        if (length <= 0 || length > Integer.MAX_VALUE) return null;
        byte[] bytes = new byte[(int) length];
        try (java.io.FileInputStream in = new java.io.FileInputStream(file)) {
            int read = 0;
            while (read < bytes.length) {
                int n = in.read(bytes, read, bytes.length - read);
                if (n < 0) break;
                read += n;
            }
            if (read <= 0) return null;
            if (read == bytes.length) return bytes;
            byte[] trimmed = new byte[read];
            System.arraycopy(bytes, 0, trimmed, 0, read);
            return trimmed;
        }
    }
}
