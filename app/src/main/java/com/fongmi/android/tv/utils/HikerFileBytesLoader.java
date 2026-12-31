package com.fongmi.android.tv.utils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.bumptech.glide.Priority;
import com.bumptech.glide.load.DataSource;
import com.bumptech.glide.load.Options;
import com.bumptech.glide.load.data.DataFetcher;
import com.bumptech.glide.load.model.ModelLoader;
import com.bumptech.glide.load.model.ModelLoaderFactory;
import com.bumptech.glide.load.model.MultiModelLoaderFactory;
import com.github.catvod.crawler.SpiderDebug;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.Arrays;

/**
 * 规则图的磁盘缓存读取器：{@code File} → {@link HikerImageBytes}。
 *
 * <p>Glide 的磁盘缓存命中时，交给解码层的是缓存文件本身（{@code File}）。如果不给「文件 → 我们自己的数据类」
 * 这条装载器，Glide 会退回 {@code File → InputStream/ByteBuffer}，那正是我们刻意绕开的
 * ImageDecoder / VideoDecoder(MMR) 那条通用解码链——缓存命中反而会把老问题带回来。
 *
 * <p>只认 Glide 图片缓存目录里的文件（{@code image_manager_disk_cache}），仓库里其它 {@code File} 装载
 * 不受影响、不会因为这条装载器改变走向。
 */
public final class HikerFileBytesLoader implements ModelLoader<File, HikerImageBytes> {

    /** OkGlideModule 里 InternalCacheDiskCacheFactory 用的目录名。 */
    static final String CACHE_DIR = "image_manager_disk_cache";

    static boolean isCacheFile(@Nullable File file) {
        if (file == null) return false;
        if (!file.isFile() || file.length() <= 0) return false;
        String path = file.getAbsolutePath();
        return path.contains(CACHE_DIR + File.separator) || path.contains(CACHE_DIR + '/');
    }

    @Nullable
    @Override
    public LoadData<HikerImageBytes> buildLoadData(@NonNull File file, int width, int height, @NonNull Options options) {
        if (!isCacheFile(file)) return null;
        return new LoadData<>(new FileKey(file), new Fetcher(file));
    }

    @Override
    public boolean handles(@NonNull File file) {
        return isCacheFile(file);
    }

    private static final class FileKey implements com.bumptech.glide.load.Key {

        private final String key;

        private FileKey(File file) {
            this.key = "hiker-file#" + file.getAbsolutePath();
        }

        @Override
        public void updateDiskCacheKey(@NonNull MessageDigest messageDigest) {
            messageDigest.update(key.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof FileKey && key.equals(((FileKey) o).key);
        }

        @Override
        public int hashCode() {
            return key.hashCode();
        }
    }

    private static final class Fetcher implements DataFetcher<HikerImageBytes> {

        private final File file;

        private Fetcher(File file) {
            this.file = file;
        }

        @Override
        public void loadData(@NonNull Priority priority, @NonNull DataCallback<? super HikerImageBytes> callback) {
            byte[] bytes;
            try {
                bytes = read(file);
            } catch (Throwable e) {
                SpiderDebug.log("hiker", "规则图缓存 读取失败 file=%s err=%s", file.getName(), e.toString());
                callback.onLoadFailed(new IOException("hiker cache read failed", e));
                return;
            }
            if (bytes.length == 0) {
                callback.onLoadFailed(new IOException("hiker cache empty"));
                return;
            }
            SpiderDebug.log("hiker", "规则图缓存 命中 file=%s 明文=%dB 魔数=%s",
                    file.getName(), bytes.length, HikerImageBytes.magicOf(bytes));
            callback.onDataReady(new HikerImageBytes(bytes, HikerImageBytes.magicOf(bytes), bytes.length));
        }

        private static byte[] read(File file) throws IOException {
            long length = file.length();
            if (length <= 0 || length > Integer.MAX_VALUE) return new byte[0];
            byte[] bytes = new byte[(int) length];
            int read = 0;
            try (FileInputStream input = new FileInputStream(file)) {
                while (read < bytes.length) {
                    int n = input.read(bytes, read, bytes.length - read);
                    if (n <= 0) break;
                    read += n;
                }
            }
            return read == bytes.length ? bytes : Arrays.copyOf(bytes, read);
        }

        @Override
        public void cleanup() {
        }

        @Override
        public void cancel() {
        }

        @NonNull
        @Override
        public Class<HikerImageBytes> getDataClass() {
            return HikerImageBytes.class;
        }

        @NonNull
        @Override
        public DataSource getDataSource() {
            return DataSource.LOCAL;
        }
    }

    public static final class Factory implements ModelLoaderFactory<File, HikerImageBytes> {

        @NonNull
        @Override
        public ModelLoader<File, HikerImageBytes> build(@NonNull MultiModelLoaderFactory multiFactory) {
            return new HikerFileBytesLoader();
        }

        @Override
        public void teardown() {
        }
    }
}
