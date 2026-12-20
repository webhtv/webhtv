package com.fongmi.android.tv.player.extractor;

import android.net.Uri;

import com.fongmi.android.tv.Constant;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.exception.ExtractException;
import com.fongmi.android.tv.player.Source;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.TorrentUrl;
import com.fongmi.android.tv.utils.UrlUtil;
import com.github.catvod.utils.Path;
import com.xunlei.downloadlib.XLTaskHelper;
import com.xunlei.downloadlib.parameter.GetTaskId;
import com.xunlei.downloadlib.parameter.XLTaskInfo;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;

public class Thunder implements Source.Extractor {
    private Request current;
    private GetTaskId playing;

    @Override
    public boolean match(Uri uri) {
        return List.of("magnet", "thunder", "ed2k").contains(UrlUtil.scheme(uri)) || Parser.isTorrent(uri.toString());
    }

    @Override
    public String fetch(String url) throws Exception {
        Result result = new Result();
        result.setUrl(url);
        return fetch(result);
    }

    @Override
    public String fetch(Result result) throws Exception {
        Request request = begin();
        try {
            String url = resolve(request, result, result.getUrl().v());
            publish(request, true);
            return url;
        } finally {
            cancel(request);
        }
    }

    public synchronized Request begin() {
        if (Thread.currentThread().isInterrupted()) throw new CancellationException();
        ThunderMetadata.cancelExit();
        cancel(current);
        return current = new Request();
    }

    public synchronized void cancel(Request request) {
        if (request == null || request != current) return;
        current = null;
        request.cancel();
        if (request.pending != null) discard(request.pending);
    }

    public synchronized void fail(Request request) {
        if (request != current) return;
        request.failed = true;
        GetTaskId task = request.pending;
        request.pending = null;
        if (task != null) discard(task);
    }

    public synchronized boolean isCurrent(Request request) {
        return request != null && request == current;
    }

    public synchronized void publish(Request request, boolean playable) {
        request.check();
        if (request != current) throw new CancellationException();
        if (!playable) {
            cancel(request);
            return;
        }
        GetTaskId previous = playing;
        playing = request.pending;
        current = null;
        if (previous != null) discard(previous);
    }

    public String resolve(Request request, Result result, String id) throws Exception {
        request.check();
        String url = result.getUrl().v();
        TorrentUrl selected = TorrentUrl.match(id) ? TorrentUrl.from(id) : null;
        if (TorrentUrl.match(url)) {
            TorrentUrl target = TorrentUrl.from(url);
            if (selected == null) selected = target;
            url = target.id();
        }
        // deleteTask recursively deletes all downloads under the task path, even siblings.
        File directory = directory();
        try {
            ThunderMetadata.Media media = ThunderMetadata.resolve(url, result, TorrentUrl.original(id), selected, request);
            if (media.torrent() == null && List.of("http", "https").contains(UrlUtil.scheme(media.url()))) {
                request.remaining();
                return media.url();
            }
            GetTaskId task = create(request, media, directory);
            File file;
            if (media.torrent() != null) {
                // The legacy helper dereferences a null filename in getTaskInfo(BT).
                // Use a nonexistent status path to obtain the real parent status.
                if (task.getFileName() == null) task.mFileName = ".status-" + UUID.randomUUID();
                int index = media.index();
                while (true) {
                    request.remaining();
                    status(XLTaskHelper.get().getTaskInfo(task));
                    request.check();
                    if (status(XLTaskHelper.get().getBtSubTaskInfo(task, index).mTaskInfo) != 0) break;
                    request.pause();
                }
                file = TorrentUrl.resolve(directory, media.name());
            } else {
                file = TorrentUrl.resolve(directory, task.getFileName());
                status(XLTaskHelper.get().getTaskInfo(task));
            }
            request.remaining();
            String local = XLTaskHelper.get().getLocalUrl(file);
            request.remaining();
            if (local == null || local.trim().isEmpty()) throw new IOException("Missing local stream");
            result.useThunderStream();
            return local;
        } finally {
            if (request.pending == null) Path.clear(directory);
        }
    }

    private GetTaskId create(Request request, ThunderMetadata.Media media, File directory) throws Exception {
        request.remaining();
        ThunderMetadata.retain();
        boolean owned = false;
        try {
            XLTaskHelper sdk = XLTaskHelper.get();
            GetTaskId task = media.torrent() == null ? sdk.addThunderTask(media.url(), directory)
                    : sdk.addTorrentTask(media.torrent(), directory, media.index());
            if (task == null || task.getTaskId() <= 0) throw new IOException("Thunder task failed");
            synchronized (this) {
                if (request == current) {
                    request.pending = task;
                    owned = true;
                    return task;
                }
            }
            sdk.deleteTask(task);
            throw new CancellationException();
        } finally {
            if (!owned) ThunderMetadata.drop();
        }
    }

    static File directory() throws IOException {
        File root = Path.thunder();
        if (!root.getCanonicalFile().getParentFile().equals(Path.cache().getCanonicalFile()))
            throw new IllegalArgumentException("Invalid Thunder root");
        File directory = TorrentUrl.resolve(root, UUID.randomUUID().toString());
        if (!directory.mkdir()) throw new IOException("Could not create Thunder directory");
        return directory;
    }

    private static void discard(GetTaskId task) {
        try {
            XLTaskHelper.get().deleteTask(task);
            Path.clear(task.getSavePath());
        } finally {
            ThunderMetadata.drop();
        }
    }

    static int status(XLTaskInfo info) throws ExtractException {
        if (info == null) throw new ExtractException("Missing Thunder task status");
        if (info.mTaskStatus == 3) throw new ExtractException(info.getErrorMsg());
        if (info.mTaskStatus < 0 || info.mTaskStatus > 2) throw new ExtractException("Unexpected Thunder status");
        return info.mTaskStatus;
    }

    @Override
    public synchronized void stop() {
        try {
            cancel(current);
        } finally {
            GetTaskId previous = playing;
            playing = null;
            if (previous != null) discard(previous);
        }
    }

    @Override
    public synchronized void exit() {
        try {
            stop();
        } finally {
            ThunderMetadata.releaseWhenIdle();
        }
    }

    public static final class Request {
        private final long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Constant.TIMEOUT_VOD);
        private volatile boolean canceled;
        private volatile boolean failed;
        private GetTaskId pending;
        private Call download;

        public void check() {
            if (canceled || failed || Thread.currentThread().isInterrupted()) throw new CancellationException();
        }

        public boolean canceled() {
            return canceled;
        }

        long remaining() throws ExtractException {
            check();
            long left = deadline - System.nanoTime();
            if (left <= 0) throw new ExtractException(ResUtil.getString(R.string.error_play_timeout));
            return left;
        }

        void pause() throws Exception {
            TimeUnit.NANOSECONDS.sleep(Math.min(remaining(), TimeUnit.MILLISECONDS.toNanos(100)));
        }

        synchronized void attach(Call call) {
            check();
            download = call;
        }

        synchronized void detach() {
            download = null;
        }

        private synchronized void cancel() {
            canceled = true;
            if (download != null) download.cancel();
        }
    }

    public record Parser(String url) implements Callable<List<Episode>> {
        public static boolean match(String url) {
            return List.of("magnet", "thunder", "ed2k").contains(UrlUtil.scheme(url)) || isTorrent(url);
        }

        public static Parser get(String url) {
            return new Parser(url);
        }

        public static boolean isTorrent(String url) {
            Uri uri = Uri.parse(url);
            if (!List.of("", "file", "http", "https", "content").contains(UrlUtil.scheme(uri))) return false;
            String path = uri.getLastPathSegment();
            return path != null && path.split(";", 2)[0].toLowerCase(Locale.ROOT).endsWith(".torrent");
        }

        @Override
        public List<Episode> call() throws Exception {
            Result result = new Result();
            ThunderMetadata.Media media = ThunderMetadata.resolve(TorrentUrl.original(url), result, TorrentUrl.original(url),
                    TorrentUrl.match(url) ? TorrentUrl.from(url) : null, new Request());
            if (media.torrent() != null) return result.getResolvedEpisodes();
            return List.of(Episode.create(media.name(), media.url()));
        }
    }
}
