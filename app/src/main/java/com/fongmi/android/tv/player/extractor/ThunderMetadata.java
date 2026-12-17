package com.fongmi.android.tv.player.extractor;

import android.net.Uri;

import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.utils.TorrentUrl;
import com.fongmi.android.tv.utils.UrlUtil;
import com.github.catvod.utils.Path;
import com.xunlei.downloadlib.XLTaskHelper;
import com.xunlei.downloadlib.parameter.GetTaskId;
import com.xunlei.downloadlib.parameter.TorrentFileInfo;
import com.xunlei.downloadlib.parameter.TorrentInfo;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

final class ThunderMetadata {
    private static final Pattern RAW = Pattern.compile("^magnet:/*\\?", Pattern.CASE_INSENSITIVE);
    private static final Pattern BTIH = Pattern.compile("(?:^|&)xt=urn:(?:btih:(?:[0-9a-f]{40}|[a-z2-7]{32})|btmh:1220[0-9a-f]{64})(?:&|$)", Pattern.CASE_INSENSITIVE);
    // Keep two of the SDK’s twenty slots free for playback and replacement.
    private static final Semaphore SLOTS = new Semaphore(18, true);
    private static int users;
    private static boolean exiting;

    static synchronized void retain() {
        users++;
    }

    static synchronized void cancelExit() {
        exiting = false;
    }

    static synchronized void drop() {
        if (--users == 0 && exiting) releaseWhenIdle();
    }

    static synchronized void releaseWhenIdle() {
        exiting = users != 0;
        if (!exiting) XLTaskHelper.get().release();
    }

    record Media(String url, String name, int index, File torrent) {}

    static Media resolve(String url, Result result, String id, TorrentUrl selected, Thunder.Request owner) throws Exception {
        String scheme = UrlUtil.scheme(url);
        boolean raw = RAW.matcher(url).find();
        if ("ed2k".equals(scheme)) {
            if (selected != null) throw new IllegalArgumentException("Torrent unavailable");
            return new Media(url, UrlUtil.getName(url), -1, null);
        }
        while (!SLOTS.tryAcquire(Math.min(owner.remaining(), TimeUnit.MILLISECONDS.toNanos(100)), TimeUnit.NANOSECONDS)) {
            owner.check();
        }
        retain();
        File folder = null;
        boolean keep = false;
        try {
            owner.remaining();
            if (result.getTorrentFile() != null) return select(result.getTorrentFile(), result, id, selected, false);
            if ("magnet".equals(scheme) && !raw) {
                Uri uri = Uri.parse(url);
                File torrent = legacyFile(uri);
                TorrentUrl legacy = TorrentUrl.selection(uri, id);
                return select(torrent, result, id, selected == null ? legacy : selected, true);
            }
            if (raw) {
                String query = RAW.matcher(url).replaceFirst("");
                if (!BTIH.matcher(query).find()) throw new IllegalArgumentException("Invalid magnet");
                url = "magnet:?" + query;
            }
            boolean parse = raw || "thunder".equals(scheme);
            if (!parse && !Thunder.Parser.isTorrent(url)) throw new IllegalArgumentException("Torrent unavailable");
            folder = Thunder.directory();
            Media media = parse ? parse(url, folder, result, id, selected, owner)
                    : download(url, folder, result, id, selected, owner);
            keep = media.torrent() != null;
            return media;
        } finally {
            try {
                // Only this invocation owns the newly-created UUID folder. Cached/legacy torrents are never cleared.
                if (folder != null && !keep) Path.clear(folder);
            } finally {
                try {
                    drop();
                } finally {
                    SLOTS.release();
                }
            }
        }
    }

    private static Media parse(String url, File folder, Result result, String id, TorrentUrl selected, Thunder.Request owner) throws Exception {
        XLTaskHelper sdk = XLTaskHelper.get();
        GetTaskId task = sdk.parse(url, folder);
        if (task == null) throw new IllegalArgumentException("Torrent unavailable");
        try {
            owner.remaining();
            String resolved = task.getRealUrl();
            if (resolved == null || resolved.trim().isEmpty()) throw new IllegalArgumentException("Torrent unavailable");
            if (Thunder.Parser.isTorrent(resolved)) return download(resolved, folder, result, id, selected, owner);
            if (!RAW.matcher(resolved).find()) {
                if (selected != null || !List.of("ed2k", "http", "https", "ftp").contains(UrlUtil.scheme(resolved)))
                    throw new IllegalArgumentException("Torrent unavailable");
                return new Media(resolved, task.getFileName(), -1, null);
            }
            File torrent = TorrentUrl.resolve(folder, task.getFileName());
            if (task.getTaskId() <= 0) throw new IOException("Unable to start metadata task");
            while (Thunder.status(sdk.getTaskInfo(task)) != 2) owner.pause();
            owner.remaining();
            return select(torrent, result, id, selected, false);
        } finally {
            if (task.getTaskId() > 0) sdk.stopTask(task);
        }
    }

    private static Media download(String url, File folder, Result result, String id, TorrentUrl selected, Thunder.Request owner) throws Exception {
        File target = new File(folder, "source.torrent");
        ThunderDownload.copy(url, result, target, owner);
        owner.remaining();
        return select(target, result, id, selected, false);
    }

    private static File legacyFile(Uri uri) throws IOException {
        String path = uri.getPath();
        if (path == null || !path.startsWith("/") || !"".equals(uri.getAuthority()) || path.contains("\\"))
            throw new IllegalArgumentException("Invalid torrent URI");
        File root = Path.thunder().getCanonicalFile();
        File torrent = new File(path);
        File parent = torrent.getParentFile();
        if (parent == null || !root.equals(parent.getParentFile()) || !torrent.equals(torrent.getCanonicalFile())
                || !torrent.getName().endsWith(".torrent") || !torrent.isFile())
            throw new IllegalArgumentException("Invalid torrent location");
        return torrent;
    }

    private static Media select(File torrent, Result result, String id, TorrentUrl selected, boolean legacy) throws Exception {
        if (!torrent.isFile() || torrent.length() == 0) throw new IOException("Missing torrent file");
        if (!torrent.equals(torrent.getCanonicalFile()) || !Path.thunder().getCanonicalFile().equals(torrent.getParentFile().getParentFile()))
            throw new IllegalArgumentException("Invalid torrent location");
        TorrentInfo info = XLTaskHelper.get().getTorrentInfo(torrent);
        if (info == null || info.mSubFileInfo == null) throw new IOException("Invalid torrent");
        File directory = torrent.getParentFile();
        if (info.mMultiFileBaseFolder != null && !info.mMultiFileBaseFolder.isEmpty())
            TorrentUrl.resolve(directory, info.mMultiFileBaseFolder);
        HashSet<Integer> indices = new HashSet<>();
        for (TorrentFileInfo file : info.mSubFileInfo) {
            if (file == null || file.getFileIndex() < 0 || !indices.add(file.getFileIndex()))
                throw new IllegalArgumentException("Invalid torrent index");
            TorrentUrl.resolve(directory, path(file));
        }
        List<Episode> episodes = new ArrayList<>();
        Media target = null;
        boolean leafOnly = legacy || selected != null && selected.legacy();
        for (TorrentFileInfo file : info.getMedias()) {
            TorrentUrl item = new TorrentUrl(id, path(file), file.getFileIndex());
            Episode episode = Episode.create(file.getFileName(), file.getSize(), item.url());
            episodes.add(episode);
            if (selected == null ? target == null : selected.index() == item.index() && (selected.name().equals(item.name())
                    || leafOnly && selected.name().equals(file.getFileName()))) {
                target = new Media(null, item.name(), item.index(), torrent);
                episode.setSelected(true);
            }
        }
        if (target == null) throw new IllegalArgumentException("Selected torrent file unavailable");
        result.setResolvedEpisodes(episodes);
        result.setTorrentFile(torrent);
        return target;
    }

    private static String path(TorrentFileInfo file) {
        String name = file.getFileName();
        return file.mSubPath == null || file.mSubPath.isEmpty() ? name : file.mSubPath + "/" + name;
    }
}
