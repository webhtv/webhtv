package com.fongmi.android.tv.api;

import android.net.Uri;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.collection.ArrayMap;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.Danmaku;
import com.fongmi.android.tv.bean.DanmakuMatchCache;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.player.danmaku.DanmakuUrlPolicy;
import com.fongmi.android.tv.setting.DanmakuSetting;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.title.MediaTitleRequest;
import com.fongmi.android.tv.title.MediaTitleResolver;
import com.fongmi.android.tv.utils.ResUtil;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.net.OkHttp;
import com.github.catvod.utils.Trans;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import okhttp3.Call;
import okhttp3.Response;
import okhttp3.ResponseBody;

public class DanmakuApi {

    private static final String TAG = DanmakuApi.class.getSimpleName();
    private static final AtomicInteger NEXT_TAG = new AtomicInteger();
    private static final Set<Call> OWNED = ConcurrentHashMap.newKeySet();
    private static final Set<OwnedSearch> SEARCHES = ConcurrentHashMap.newKeySet();

    public static final class OwnedSearch {
        private final String ownerTag;
        private final Set<Call> calls = ConcurrentHashMap.newKeySet();
        private volatile boolean canceled;
        private boolean queued, supplied;

        private OwnedSearch(String ownerTag) { this.ownerTag = ownerTag; }

        public synchronized boolean canRetry() {
            return !canceled && !queued && !supplied;
        }

        public synchronized void cancel() {
            canceled = true;
            for (Call call : calls) call.cancel();
            calls.clear();
            SEARCHES.remove(this);
        }

        private synchronized boolean enqueue(Call call, Callback callback) {
            if (canceled) { call.cancel(); return false; }
            calls.add(call);
            call.enqueue(callback);
            queued = true;
            return true;
        }

        private synchronized void deliver(Danmaku item, Consumer<Danmaku> found) {
            supplied = true;
            App.post(() -> {
                try { if (!canceled) found.accept(item); }
                finally { SEARCHES.remove(this); }
            });
        }
    }

    private final String scopedTag = TAG + "#" + NEXT_TAG.incrementAndGet();

    public static boolean canSearch() {
        return DanmakuSetting.isLoad() && DanmakuSetting.isAuto() && DanmakuSetting.hasValidApiUrl();
    }

    public static boolean canAutoSearch(List<Danmaku> siteDanmakus) {
        return canAutoSearch(null, siteDanmakus);
    }

    public static boolean canAutoSearch(Site site, List<Danmaku> siteDanmakus) {
        return canSearchCandidates(site)
                && (!DanmakuSetting.isSpiderFirst() || siteDanmakus == null || siteDanmakus.isEmpty());
    }

    public static boolean canSearchCandidates(Site site) {
        return (site == null || site.getDanmaku() != 0) && canSearch();
    }

    public static Call newCall(String name, String episode) {
        String url = DanmakuSetting.getValidApiUrl();
        if (TextUtils.isEmpty(url)) return null;
        OkHttp.cancel(TAG);
        return newCall(name, episode, url, TAG);
    }

    public Call newScopedCall(String name, String episode) {
        String url = DanmakuSetting.getValidApiUrl();
        if (TextUtils.isEmpty(url)) return null;
        cancelScoped();
        return newCall(name, episode, url, scopedTag);
    }

    public void cancelScoped() {
        OkHttp.cancel(scopedTag);
    }

    public static String readResponse(Response response) throws IOException {
        try (Response res = response) {
            ResponseBody body = res.body();
            String text = body == null ? "" : body.string();
            if (!res.isSuccessful()) throw new IOException("HTTP " + res.code() + " " + res.message());
            if (TextUtils.isEmpty(text)) throw new IOException(ResUtil.getString(R.string.error_empty));
            return text;
        }
    }

    private static Call newCall(String name, String episode, String url, String tag) {
        name = Trans.t2s(false, name);
        episode = Trans.t2s(false, episode);
        try {
            if (url.contains("{name}") || url.contains("{episode}")) {
                return OkHttp.newCall(url.replace("{name}", Uri.encode(name)).replace("{episode}", Uri.encode(episode)), tag);
            } else {
                url = getSearchUrl(url);
                if (SpiderDebug.isEnabled()) SpiderDebug.log("danmaku", "search name=%s episode=%s %s", name, episode, DanmakuUrlPolicy.logSummary(url));
                ArrayMap<String, String> params = new ArrayMap<>();
                params.put("name", name);
                params.put("episode", episode);
                return OkHttp.newCall(url, OkHttp.toBody(params), tag);
            }
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String getSearchUrl(String url) {
        Uri uri = Uri.parse(url);
        List<String> segments = uri.getPathSegments();
        if (!segments.isEmpty() && "danmaku".equalsIgnoreCase(segments.get(segments.size() - 1))) return url;
        if (segments.size() > 1) return url;
        return uri.buildUpon().appendPath("danmaku").build().toString();
    }

    public static List<Danmaku> arrayFrom(String body) {
        return normalize(Danmaku.arrayFrom(body));
    }

    private static List<Danmaku> normalize(List<Danmaku> items) {
        if (items.isEmpty()) return items;
        String api = getSearchUrl(DanmakuSetting.getValidApiUrl());
        for (Danmaku item : items) item.setUrl(normalizeUrl(api, item.getUrl()));
        return items;
    }

    private static String normalizeUrl(String api, String url) {
        String normalized = DanmakuUrlPolicy.normalize(api, url);
        if (SpiderDebug.isEnabled() && !TextUtils.equals(url, normalized)) SpiderDebug.log("danmaku", "normalize result %s", DanmakuUrlPolicy.logSummary(normalized));
        return normalized;
    }

    public static void search(String name, String episode, Consumer<Danmaku> found) {
        Call call = newCall(name, episode);
        enqueue(call, found);
    }

    public static Call searchOwned(String name, String episode, String ownerTag, Consumer<Danmaku> found) {
        String url = DanmakuSetting.getValidApiUrl();
        Call call = TextUtils.isEmpty(url) ? null : newCall(name, episode, url, ownerTag);
        if (call != null) OWNED.add(call);
        enqueue(call, found);
        return call;
    }

    private static void enqueue(Call call, Consumer<Danmaku> found) {
        if (call == null) return;
        call.enqueue(new Callback() {
            @Override
            public void onResponse(@NonNull Call call, @NonNull Response response) {
                try {
                    List<Danmaku> items = arrayFrom(readResponse(response));
                    if (items.isEmpty()) OWNED.remove(call);
                    else App.post(() -> {
                        try { if (!call.isCanceled()) found.accept(items.get(0)); }
                        finally { OWNED.remove(call); }
                    });
                } catch (Exception ignored) {
                    OWNED.remove(call);
                }
            }

            @Override
            public void onFailure(@NonNull Call call, @NonNull IOException e) {
                OWNED.remove(call);
            }
        });
    }

    public static void search(MediaTitleRequest request, Consumer<Danmaku> found) {
        OkHttp.cancel(TAG);
        searchOwned(request, TAG, found);
    }

    public static OwnedSearch searchOwned(MediaTitleRequest request, String ownerTag, Consumer<Danmaku> found) {
        OwnedSearch owner = new OwnedSearch(ownerTag);
        if (request == null || found == null) { owner.cancel(); return owner; }
        SEARCHES.add(owner);
        Danmaku cached = Setting.getDanmakuMatchCache().find(request.getSiteKey(), request.getVodId(), request.getEpisodeName());
        if (cached != null && !cached.isEmpty()) {
            owner.deliver(cached, found);
            return owner;
        }
        MediaTitleResolver resolver = new MediaTitleResolver();
        DanmakuMatchCache cache = Setting.getDanmakuMatchCache();
        List<String> manualTitles = manualSearchTitles(request, cache);
        List<String> titles = resolver.queryTitles(request, 3);
        titles.addAll(0, manualTitles);
        if (SpiderDebug.isEnabled()) SpiderDebug.log("danmaku", "resolved titles raw=%s episode=%s titles=%s", request.getRawTitle(), request.getEpisodeName(), titles);
        searchFirst(owner, titles, request.getEpisodeName(), 0, found, () -> {
            if (owner.canceled) return;
            List<String> cleanedTitles = resolver.queryCleanedTitles(request, 3);
            cleanedTitles.removeIf(title -> containsTitle(titles, title));
            if (SpiderDebug.isEnabled()) SpiderDebug.log("danmaku", "cleaned fallback titles raw=%s episode=%s titles=%s", request.getRawTitle(), request.getEpisodeName(), cleanedTitles);
            searchFirst(owner, cleanedTitles, request.getEpisodeName(), 0, found, () -> {
                if (owner.canceled) return;
                List<String> fallbackTitles = resolver.queryAiFallbackTitles(request, 3);
                fallbackTitles.removeIf(title -> containsTitle(titles, title) || containsTitle(cleanedTitles, title));
                if (SpiderDebug.isEnabled()) SpiderDebug.log("danmaku", "ai fallback titles raw=%s episode=%s titles=%s", request.getRawTitle(), request.getEpisodeName(), fallbackTitles);
                searchFirst(owner, fallbackTitles, request.getEpisodeName(), 0, found, null);
            });
        });
        return owner;
    }

    private static boolean containsTitle(List<String> titles, String title) {
        if (titles == null || TextUtils.isEmpty(title)) return false;
        for (String item : titles) if (title.equalsIgnoreCase(item)) return true;
        return false;
    }

    private static List<String> manualSearchTitles(MediaTitleRequest request, DanmakuMatchCache cache) {
        List<String> titles = new ArrayList<>();
        String siteTitle = cache.findSeriesSearchTitle(request.getSiteKey(), request.getVodId());
        if (!siteTitle.isEmpty()) titles.add(siteTitle);
        String tmdbTitle = cache.findTmdbSeasonSearchTitle(request.getTmdbId(), request.getTmdbSeasonNumber());
        if (!tmdbTitle.isEmpty() && !containsTitle(titles, tmdbTitle)) titles.add(tmdbTitle);
        return titles;
    }

    private static void searchFirst(OwnedSearch owner, List<String> titles, String episode, int index, Consumer<Danmaku> found, Runnable exhausted) {
        if (owner.canceled) return;
        if (titles == null || index >= titles.size()) {
            if (exhausted != null) exhausted.run();
            else if (!owner.canRetry()) SEARCHES.remove(owner);
            return;
        }
        String url = DanmakuSetting.getValidApiUrl();
        Call call = TextUtils.isEmpty(url) ? null : newCall(titles.get(index), episode, url, owner.ownerTag);
        if (call == null) {
            searchFirst(owner, titles, episode, index + 1, found, exhausted);
            return;
        }
        owner.enqueue(call, new Callback() {
            @Override
            public void onResponse(@NonNull Call call, @NonNull Response response) {
                owner.calls.remove(call);
                if (owner.canceled || call.isCanceled()) {
                    response.close();
                    return;
                }
                try {
                    List<Danmaku> items = arrayFrom(readResponse(response));
                    if (!items.isEmpty()) owner.deliver(items.get(0), found);
                    else searchFirst(owner, titles, episode, index + 1, found, exhausted);
                } catch (Exception e) {
                    searchFirst(owner, titles, episode, index + 1, found, exhausted);
                }
            }

            @Override
            public void onFailure(@NonNull Call call, @NonNull IOException e) {
                owner.calls.remove(call);
                if (!call.isCanceled()) searchFirst(owner, titles, episode, index + 1, found, exhausted);
            }
        });
    }

    public static void cancel() {
        OkHttp.cancel(TAG);
        for (Call call : OWNED) call.cancel();
        OWNED.clear();
        for (OwnedSearch search : SEARCHES) search.cancel();
    }

    public static void cancel(String ownerTag) {
        if (TextUtils.isEmpty(ownerTag)) return;
        for (Call call : OWNED) if (ownerTag.equals(call.request().tag())) { call.cancel(); OWNED.remove(call); }
        for (OwnedSearch search : SEARCHES) if (ownerTag.equals(search.ownerTag)) search.cancel();
        OkHttp.cancel(ownerTag);
    }
}
