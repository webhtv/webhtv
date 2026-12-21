package com.fongmi.android.tv.player.exo;

import android.net.Uri;
import android.text.TextUtils;

import com.fongmi.android.tv.bean.Sub;
import com.fongmi.android.tv.player.PlayerHelper;
import com.fongmi.android.tv.utils.UrlUtil;

import java.io.IOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.MissingResourceException;
import java.util.Set;
import java.util.regex.Pattern;

public final class LocalSubtitleScanner {
    private static final int MAX_ENTRIES = 4096;
    private static final int MAX_TRACKS = 32;
    private static final Set<String> EXTENSIONS = Set.of("srt", "ass", "ssa", "vtt", "ttml", "dfxp");
    private static final Pattern LANGUAGE_TAG = Pattern.compile("[a-z]{2,3}(?:-[a-z]{4})?(?:-(?:[a-z]{2}|[0-9]{3}))?");

    private LocalSubtitleScanner() { }

    public static List<Sub> scan(String url) {
        if (url == null || !(url.startsWith("/") || url.startsWith("file:"))) return List.of();
        Uri uri = UrlUtil.uri(url);
        String path = uri.getPath();
        if (!uri.isHierarchical() || !TextUtils.isEmpty(uri.getAuthority()) || path == null || !path.startsWith("/")) return List.of();
        try {
            Path video = Paths.get(path);
            if (!isReadableFile(video) || video.getParent() == null) return List.of();
            String originalName = video.getFileName().toString();
            int dot = originalName.lastIndexOf('.');
            String base = (dot > 0 ? originalName.substring(0, dot) : originalName).toLowerCase(Locale.ROOT);
            return scanDirectory(video, base);
        } catch (IOException | DirectoryIteratorException | SecurityException | InvalidPathException ignored) {
            return List.of();
        }
    }

    private static List<Sub> scanDirectory(Path video, String base) throws IOException {
        List<Match> matches = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(video.getParent())) {
            int entries = 0;
            for (Path file : stream) {
                if (++entries > MAX_ENTRIES || Thread.currentThread().isInterrupted()) return List.of();
                if (file.equals(video)) continue;
                String name = file.getFileName().toString();
                String lower = name.toLowerCase(Locale.ROOT);
                int dot = lower.lastIndexOf('.');
                if (dot < 1 || !EXTENSIONS.contains(lower.substring(dot + 1))) continue;
                String stem = lower.substring(0, dot);
                String language = "";
                if (!stem.equals(base)) {
                    if (!stem.startsWith(base + ".")) continue;
                    language = languageOf(stem.substring(base.length() + 1));
                    if (language.isEmpty()) continue;
                }
                if (!isReadableFile(file)) continue;
                if (matches.size() == MAX_TRACKS) return List.of();
                Sub sub = Sub.create(name, Uri.fromFile(file.toFile()).toString(), language, PlayerHelper.getSubtitleMimeType(lower));
                matches.add(new Match(name, language.isEmpty(), sub));
            }
        }
        matches.sort(Comparator.comparing(Match::exact).reversed().thenComparing(Match::name));
        List<Sub> subs = new ArrayList<>(matches.size());
        for (Match match : matches) subs.add(match.sub());
        return Thread.currentThread().isInterrupted() ? List.of() : subs;
    }

    private static String languageOf(String tag) {
        if (!LANGUAGE_TAG.matcher(tag).matches()) return "";
        int separator = tag.indexOf('-');
        String code = separator < 0 ? tag : tag.substring(0, separator);
        return Languages.CODES.contains(code) ? Locale.forLanguageTag(tag).toLanguageTag() : "";
    }

    private static boolean isReadableFile(Path path) {
        return Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && Files.isReadable(path);
    }

    private record Match(String name, boolean exact, Sub sub) { }

    private static final class Languages {
        private static final Set<String> CODES = loadCodes();

        private static Set<String> loadCodes() {
            Set<String> codes = new HashSet<>();
            for (String code : Locale.getISOLanguages()) {
                codes.add(code);
                try {
                    codes.add(Locale.forLanguageTag(code).getISO3Language());
                } catch (MissingResourceException ignored) {
                }
            }
            return codes;
        }
    }
}
