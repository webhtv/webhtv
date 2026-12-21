package com.fongmi.android.tv.utils;

import android.net.Uri;

import com.github.catvod.utils.Util;

import java.io.File;
import java.io.IOException;
import java.util.List;

/** Persistent identity contains the original episode id, never a temporary SDK path. */
public record TorrentUrl(String id, String name, int index, boolean legacy) {
    private static final String PREFIX = "magnet://file?";

    public TorrentUrl(String id, String name, int index) {
        this(id, name, index, false);
    }

    public TorrentUrl {
        if (id == null || id.isEmpty() || match(id) || index < 0) throw new IllegalArgumentException("Invalid torrent selection");
        validate(name);
    }

    public static boolean match(String url) {
        return url != null && url.regionMatches(true, 0, PREFIX, 0, PREFIX.length());
    }

    public static TorrentUrl from(String url) {
        if (!match(url)) throw new IllegalArgumentException("Invalid torrent selection");
        Uri uri = Uri.parse(url);
        return selection(uri, field(uri, "id"));
    }

    public static TorrentUrl selection(Uri uri, String id) {
        if (uri.getFragment() != null) throw new IllegalArgumentException("Invalid torrent selection");
        String index = field(uri, "index");
        if (!index.matches("[0-9]+")) throw new IllegalArgumentException("Invalid torrent index");
        return new TorrentUrl(id, field(uri, "name"), Integer.parseInt(index), "1".equals(uri.getQueryParameter("legacy")));
    }

    private static String field(Uri uri, String key) {
        List<String> values = uri.getQueryParameters(key);
        if (values.size() != 1) throw new IllegalArgumentException("Missing or duplicate torrent field");
        return uri.getQueryParameter(key);
    }

    public static String original(String url) {
        return match(url) ? from(url).id() : url;
    }

    public static String restore(String saved, String id) {
        if (saved == null || saved.isEmpty()) return null;
        try {
            if (match(id)) return sameHistory(saved, id) ? id : null;
            if (match(saved)) return original(saved).equals(id) ? saved : null;
            Uri uri = Uri.parse(saved);
            if (!"magnet".equalsIgnoreCase(uri.getScheme()) || uri.getPath() == null) return null;
            File parent = new File(uri.getPath()).getParentFile();
            if (parent == null || !parent.getName().equals(Util.md5(id))) return null;
            // Earlier SDK identities stored only the leaf, even in nested torrents.
            TorrentUrl legacy = selection(uri, id);
            return new TorrentUrl(legacy.id(), legacy.name(), legacy.index(), true).url();
        } catch (IllegalArgumentException invalidHistory) {
            return null;
        }
    }

    public static boolean sameHistory(String saved, String current) {
        if (saved == null || current == null) return false;
        if (saved.equals(current)) return true;
        if (!match(current)) return false;
        try {
            TorrentUrl selected = from(current);
            String restored = restore(saved, selected.id());
            if (restored == null) return false;
            TorrentUrl previous = from(restored);
            if (!previous.id().equals(selected.id()) || previous.index() != selected.index()) return false;
            if (previous.name().equals(selected.name())) return true;
            return previous.legacy() && !previous.name().contains("/")
                    && previous.name().equals(selected.name().substring(selected.name().lastIndexOf('/') + 1));
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    public String url() {
        var uri = new Uri.Builder().scheme("magnet").authority("file").appendQueryParameter("id", id)
                .appendQueryParameter("name", name).appendQueryParameter("index", Integer.toString(index));
        return (legacy ? uri.appendQueryParameter("legacy", "1") : uri).build().toString();
    }

    private static void validate(String relative) {
        if (relative == null || relative.contains("\\") || relative.indexOf(0) >= 0
                || (relative.length() >= 2 && Character.isLetter(relative.charAt(0)) && relative.charAt(1) == ':'))
            throw new IllegalArgumentException("Invalid torrent path");
        for (String component : relative.split("/", -1)) {
            if (component.isEmpty() || component.equals(".") || component.equals(".."))
                throw new IllegalArgumentException("Invalid torrent path component");
        }
    }

    public static File resolve(File root, String relative) throws IOException {
        validate(relative);
        File file = new File(root.getCanonicalFile(), relative);
        if (!file.equals(file.getCanonicalFile())) throw new IllegalArgumentException("Invalid torrent link");
        return file;
    }
}
