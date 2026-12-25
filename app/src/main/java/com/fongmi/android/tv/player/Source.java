package com.fongmi.android.tv.player;

import android.net.Uri;

import androidx.media3.common.MimeTypes;

import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.Flag;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.player.extractor.Force;
import com.fongmi.android.tv.player.extractor.JianPian;
import com.fongmi.android.tv.player.extractor.MpdEdlResolver;
import com.fongmi.android.tv.player.extractor.MpdSanitizer;
import com.fongmi.android.tv.player.extractor.Push;
import com.fongmi.android.tv.player.extractor.Strm;
import com.fongmi.android.tv.player.extractor.TVBus;
import com.fongmi.android.tv.player.extractor.Thunder;
import com.fongmi.android.tv.player.extractor.Video;
import com.fongmi.android.tv.player.extractor.Youtube;
import com.fongmi.android.tv.player.exo.LocalSubtitleScanner;
import com.fongmi.android.tv.setting.PlayerSetting;
import com.fongmi.android.tv.utils.Task;
import com.fongmi.android.tv.utils.TorrentUrl;
import com.github.catvod.crawler.SpiderDebug;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

public class Source {

    private final List<Extractor> extractors;
    private final Thunder thunder = new Thunder();
    private long sequence;
    private final ThreadLocal<InlineRequest> inline = new ThreadLocal<>();
    private final Object lifecycleLock = new Object();
    private final AtomicLong ownerSeq = new AtomicLong(0);
    private final ThreadLocal<Long> threadOwner = new ThreadLocal<>();
    private long activeOwner = 0;

    private record InlineRequest(Thunder.Request request, String id) {}

    public Source() {
        extractors = createExtractors();
    }

    Source(List<Extractor> extractors) {
        this.extractors = extractors == null ? new ArrayList<>() : new ArrayList<>(extractors);
    }

    private List<Extractor> createExtractors() {
        List<Extractor> extractors = new ArrayList<>();
        extractors.add(new Force());
        extractors.add(new JianPian());
        extractors.add(new Push());
        extractors.add(new Strm());
        extractors.add(thunder);
        extractors.add(new TVBus());
        extractors.add(new Video());
        extractors.add(new Youtube());
        return extractors;
    }

    public static Source get() {
        return Loader.INSTANCE;
    }

    public long nextOwner() {
        return ownerSeq.incrementAndGet();
    }

    public void bindOwner(long owner) {
        threadOwner.set(owner);
        synchronized (lifecycleLock) {
            activeOwner = owner;
        }
    }

    public void clearOwnerBinding() {
        threadOwner.remove();
    }

    private Extractor getExtractor(Uri uri) {
        return extractors.stream().filter(extractor -> extractor.match(uri)).findFirst().orElse(null);
    }

    private void addCallable(Iterator<Episode> iterator, List<Callable<List<Episode>>> items) {
        String url = iterator.next().getUrl();
        if (Thunder.Parser.match(url)) return;
        if (Youtube.Parser.match(url)) {
            items.add(Youtube.Parser.get(url));
            iterator.remove();
        }
    }

    public void parse(Vod vod) throws Exception {
        try (ExecutorService executor = Executors.newCachedThreadPool()) {
            for (Flag flag : vod.getFlags()) {
                List<Callable<List<Episode>>> items = new ArrayList<>();
                Iterator<Episode> iterator = flag.getEpisodes().iterator();
                while (iterator.hasNext()) addCallable(iterator, items);
                for (Future<List<Episode>> future : executor.invokeAll(items, 30, TimeUnit.SECONDS)) {
                    try {
                        flag.getEpisodes().addAll(future.get());
                    } catch (CancellationException ignored) {
                    }
                }
            }
        }
    }

    public String fetch(Result result) throws Exception {
        InlineRequest context = inline.get();
        if (context != null) return resolve(context.request(), result, context.id(), PlayerSetting.getPlayer(), false);
        return fetch(result, PlayerSetting.getPlayer(), false);
    }

    // Inline VOD resolves its own URL via fetch(Result) inside the store. Keep it in this request.
    public Result fetchInline(Thunder.Request request, String id, Callable<Result> resolve) throws Exception {
        inline.set(new InlineRequest(request, id));
        try {
            return resolve.call();
        } finally {
            inline.remove();
        }
    }

    public String fetch(Result result, int playerType) throws Exception {
        return fetch(result, playerType, true);
    }

    private String fetch(Result result, int playerType, boolean explicitPlayer) throws Exception {
        Thunder.Request request = begin();
        try {
            String url = resolve(request, result, result.getUrl().v(), playerType, explicitPlayer);
            publish(request, result, url);
            return url;
        } finally {
            thunder.cancel(request);
        }
    }

    public Thunder.Request begin() {
        synchronized (lifecycleLock) {
            checkOwner();
            sequence++;
            return thunder.begin();
        }
    }

    public void prepareVodPlayback(Thunder.Request request) {
        synchronized (lifecycleLock) {
            checkOwner();
            request.check();
            stopOtherExtractors();
        }
    }

    public void cancel(Thunder.Request request) {
        thunder.cancel(request);
    }

    public void fail(Thunder.Request request) {
        thunder.fail(request);
    }

    public boolean isCurrent(Thunder.Request request) {
        return thunder.isCurrent(request);
    }

    public void publish(Thunder.Request request, Result result) {
        publish(request, result, result.getUrl().v());
    }

    private void publish(Thunder.Request request, Result result, String url) {
        synchronized (lifecycleLock) {
            checkOwner();
            thunder.publish(request, playable(result, url));
        }
    }

    private boolean playable(Result result, String url) {
        return url != null && !url.trim().isEmpty() && result.getCode() == 0 && !result.hasMsg();
    }

    private Long checkOwner() {
        Long bound = threadOwner.get();
        if (bound != null && activeOwner != bound) throw new CancellationException("Playback source owner superseded");
        return bound;
    }

    public String resolve(Thunder.Request request, Result result, String id, int playerType, boolean explicitPlayer) throws Exception {
        request.check();
        Long bound;
        synchronized (lifecycleLock) {
            bound = checkOwner();
            if (bound == null && activeOwner == 0) activeOwner = ownerSeq.incrementAndGet();
        }
        Uri uri = result.getUrl().uri();
        String url = result.getUrl().v();
        int originalParse = result.getParse();
        Extractor extractor = getExtractor(uri);
        if (TorrentUrl.match(id) && extractor != thunder) throw new IllegalArgumentException("Torrent unavailable");
        if (extractor != null && extractor != thunder) result.setParse(0);
        if (extractor instanceof Video) result.setParse(1);
        String fetched;
        try {
            if (extractor == thunder) fetched = thunder.resolve(request, result, id);
            else fetched = extractor == null ? url : extractor.fetch(result);
        } catch (Exception e) {
            if (e instanceof CancellationException) throw e;
            ensureOwnerActive(bound, extractor);
            if (!(extractor instanceof Youtube) || originalParse != 1) throw e;
            result.setParse(1);
            return url;
        }
        ensureOwnerActive(bound, extractor);
        if (extractor instanceof Youtube && fetched.isEmpty() && originalParse == 1) {
            result.setParse(1);
            return url;
        }
        String sanitized = MpdSanitizer.sanitize(fetched);
        if (MpdSanitizer.hasLimitedYoutubeAudio(sanitized)) {
            String referer = getHeader(result.getHeader(), "Referer");
            if (referer.contains("youtube.com/watch")) {
                try {
                    sanitized = new Youtube().fetch(referer);
                    SpiderDebug.log("mpd-sanitizer", "replaced limited jar MPD with app YouTube extractor");
                } catch (Exception e) {
                    SpiderDebug.log("mpd-sanitizer", "app YouTube extractor fallback failed: %s", e.getMessage());
                }
            }
        }
        if (MpdSanitizer.isYoutube(sanitized)) {
            Map<String, String> headers = result.getHeader();
            headers.put("User-Agent", "com.google.android.youtube/21.02.35 (Linux; U; Android 14) gzip");
            result.setHeader(headers);
        }
        boolean dash = isDash(result, sanitized);
        if (playerType == PlayerSetting.MPV && dash) {
            String resolved = MpdEdlResolver.resolve(sanitized, result.getHeader());
            if (!resolved.equals(sanitized)) result.setFormat(null);
            sanitized = resolved;
        } else if (dash) {
            sanitized = avoidStaleLocalManifest(sanitized);
        }
        boolean discover = explicitPlayer && playerType == PlayerSetting.EXO && !result.needParse()
                && result.getPlayUrl().isEmpty() && result.getSubs().isEmpty();
        String locator = discover && sanitized != null ? sanitized.trim() : "";
        result.setExoLocalSubtitles(locator, discover ? LocalSubtitleScanner.scan(locator) : List.of());
        return sanitized;
    }

    private String avoidStaleLocalManifest(String url) {
        try {
            Uri uri = Uri.parse(url);
            String host = uri.getHost();
            if (!"127.0.0.1".equals(host) && !"localhost".equalsIgnoreCase(host)) return url;
            return uri.buildUpon().appendQueryParameter("player_ts", Long.toString(System.currentTimeMillis())).build().toString();
        } catch (Throwable ignored) {
            return url;
        }
    }

    private boolean isDash(Result result, String url) {
        String format = result.getFormat();
        if (MimeTypes.APPLICATION_MPD.equals(format) || "application/dash+xml".equalsIgnoreCase(format) || "dash".equalsIgnoreCase(format)) return true;
        String lower = url == null ? "" : url.toLowerCase(java.util.Locale.US);
        return lower.startsWith("data:application/dash+xml") || lower.contains(".mpd") || lower.contains("type=mpd") || lower.contains("format=mpd");
    }

    private String getHeader(Map<String, String> headers, String name) {
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (name.equalsIgnoreCase(entry.getKey())) return entry.getValue();
        }
        return "";
    }

    private void stopOtherExtractors() {
        for (Extractor extractor : extractors) if (extractor != thunder) extractor.stop();
    }

    private void stopExtractors() {
        thunder.stop();
        stopOtherExtractors();
    }

    public void stop() {
        synchronized (lifecycleLock) {
            if (checkOwner() == null) activeOwner = 0;
            stopExtractors();
        }
    }

    private void ensureOwnerActive(Long owner, Extractor extractor) {
        if (owner == null) return;
        synchronized (lifecycleLock) {
            if (activeOwner == owner) return;
            if (activeOwner == 0 && extractor != null) extractor.stop();
            throw new CancellationException("Playback source owner superseded");
        }
    }

    public boolean stopIfOwner(long owner) {
        if (owner <= 0) return false;
        synchronized (lifecycleLock) {
            if (activeOwner != owner) return false;
            activeOwner = 0;
            stopExtractors();
            return true;
        }
    }

    public void exit() {
        long exiting;
        synchronized (lifecycleLock) {
            activeOwner = 0;
            thunder.stop();
            exiting = ++sequence;
        }
        Task.execute(() -> {
            synchronized (lifecycleLock) {
                if (sequence == exiting) extractors.forEach(Extractor::exit);
            }
        });
    }

    public interface Extractor {

        default String fetch(Result result) throws Exception {
            return fetch(result.getUrl().v());
        }

        String fetch(String url) throws Exception;

        boolean match(Uri uri);

        void stop();

        void exit();
    }

    private static class Loader {
        static volatile Source INSTANCE = new Source();
    }
}
