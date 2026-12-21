package com.fongmi.android.tv.player.engine;

import com.github.catvod.utils.Auth;
import android.net.Uri;

import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.MediaMetadata;

import com.fongmi.android.tv.bean.Danmaku;
import com.fongmi.android.tv.bean.Drm;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Timeshift;
import com.fongmi.android.tv.bean.Sub;
import com.fongmi.android.tv.player.PlayerHelper;
import com.fongmi.android.tv.player.PlaybackRoute;
import com.fongmi.android.tv.player.PlaybackTrace;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.utils.UrlUtil;
import com.google.common.net.HttpHeaders;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public class PlaySpec {

    private transient Auth.Context auth;
    private Timeshift timeshift;

    @Nullable
    public Timeshift getTimeshift() {
        return timeshift;
    }

    public Auth.Context getAuth() {
        return auth;
    }

    private Map<String, String> headers;
    private final List<Danmaku> danmakus;
    private MediaMetadata metadata;
    private List<Sub> subs;
    private List<Sub> exoLocalSubtitles = List.of();
    private Result parseResult;
    private String format;
    private String key;
    private PlaybackRoute.Resolution playbackRoute = PlaybackRoute.resolve(null);
    private String playbackTraceId = PlaybackTrace.NONE;
    private String url;
    private Drm drm;
    private boolean cencLocal;
    private boolean parseSource;
    private boolean parseUseParse;

    public static PlaySpec from(String key, String url, Map<String, String> headers, MediaMetadata metadata) {
        return new PlaySpec(key, url, headers, null, null, null, null, metadata);
    }

    public static PlaySpec from(Result result, String key, MediaMetadata metadata) {
        String url = result.getRealUrl();
        PlaySpec spec = new PlaySpec(key, url, result.getHeader(), result.getFormat(), result.getDrm(), validSubtitles(result), result.getDanmaku(), metadata).setSource(result, false, false);
        spec.exoLocalSubtitles = result.getExoLocalSubtitles(url);
        return spec;
    }

    public static PlaySpec fromParse(Result result, String key, MediaMetadata metadata) {
        return fromParse(result, key, metadata, false);
    }

    public static PlaySpec fromParse(Result result, String key, MediaMetadata metadata, boolean useParse) {
        return new PlaySpec(key, null, null, result.getFormat(), result.getDrm(), validSubtitles(result), result.getDanmaku(), metadata).setSource(result, true, useParse);
    }

    private static List<Sub> validSubtitles(Result result) {
        List<Sub> subs = result.getSubs();
        subs.removeIf(sub -> sub == null || sub.isEmpty());
        return subs;
    }

    private PlaySpec(String key, String url, Map<String, String> headers, String format, Drm drm, List<Sub> subs, List<Danmaku> danmakus, MediaMetadata metadata) {
        this(key, url, headers, format, drm, subs, danmakus, metadata, true);
    }

    private PlaySpec(String key, String url, Map<String, String> headers, String format, Drm drm, List<Sub> subs, List<Danmaku> danmakus, MediaMetadata metadata, boolean resetDanmakuSelection) {
        this.key = key;
        setUrl(url);
        this.drm = drm;
        this.subs = subs;
        this.format = format;
        this.headers = copyHeaders(headers);
        this.danmakus = initDanmakus(danmakus, resetDanmakuSelection);
        this.metadata = metadata;
    }

    private static Map<String, String> copyHeaders(Map<String, String> headers) {
        return headers == null ? null : new HashMap<>(headers);
    }

    private static List<Danmaku> initDanmakus(List<Danmaku> items, boolean resetSelection) {
        List<Danmaku> copies = new ArrayList<>();
        if (items != null) {
            for (Danmaku item : items) {
                if (item == null || item.isEmpty() || copies.contains(item)) continue;
                Danmaku copy = item.copy();
                if (resetSelection) copy.setSelected(false);
                copies.add(copy);
            }
        }
        if (resetSelection && !copies.isEmpty()) copies.get(0).setSelected(true);
        return copies;
    }

    public String getKey() {
        return key;
    }

    public void setKey(String key) {
        this.key = key;
    }

    public String getUrl() {
        return url;
    }

    public void setUrl(String url) {
        if (!Objects.equals(this.url, url)) exoLocalSubtitles = List.of();
        this.url = url;
        this.playbackRoute = PlaybackRoute.resolve(url);
    }

    public Uri getUri() {
        return UrlUtil.uri(url);
    }

    public Map<String, String> getHeaders() {
        return headers;
    }

    public void setHeaders(Map<String, String> headers) {
        this.headers = copyHeaders(headers);
    }

    public String getFormat() {
        return format;
    }

    public void setFormat(String format) {
        this.format = format;
    }

    public PlaySpec copyWithFormat(String format) {
        return copyWithFormat(format, headers);
    }

    PlaySpec forExo(String format) {
        return copyWithFormat(format, auth == null ? headers : Auth.withoutAuthorization(headers));
    }

    private PlaySpec copyWithFormat(String format, Map<String, String> headers) {
        PlaySpec copy = new PlaySpec(key, url, headers, format, drm, subs, danmakus, metadata, false).setSource(parseResult, parseSource, parseUseParse);
        copy.auth = auth;
        copy.timeshift = timeshift;
        copy.exoLocalSubtitles = exoLocalSubtitles;
        copy.playbackRoute = playbackRoute;
        copy.playbackTraceId = playbackTraceId;
        return copy;
    }

    public PlaySpec copyForPlayback(String playbackUrl, Map<String, String> playbackHeaders) {
        PlaySpec copy = new PlaySpec(key, playbackUrl, playbackHeaders, format, drm, subs, danmakus, metadata)
                .setSource(parseResult, parseSource, parseUseParse);
        copy.playbackTraceId = playbackTraceId;
        return copy;
    }

    public PlaybackRoute.Resolution getPlaybackRoute() {
        return playbackRoute;
    }

    public void refreshPlaybackRoute() {
        playbackRoute = PlaybackRoute.resolve(url);
    }

    public String getPlaybackTraceId() {
        return PlaybackTrace.normalize(playbackTraceId);
    }

    public void setPlaybackTraceId(String playbackTraceId) {
        this.playbackTraceId = PlaybackTrace.normalize(playbackTraceId);
    }

    public Drm getDrm() {
        return drm;
    }

    public void setDrm(Drm drm) {
        this.drm = drm;
    }

    /** 是否已把"直链 + 内联 ClearKey"换成本机解密地址。 */
    public boolean isCencLocal() {
        return cencLocal;
    }

    public void setCencLocal(boolean cencLocal) {
        this.cencLocal = cencLocal;
    }

    public List<Sub> getExoLocalSubtitles() {
        return subs == null || subs.isEmpty() ? exoLocalSubtitles : List.of();
    }

    public List<Sub> getSubs() {
        return subs;
    }

    public List<Danmaku> getDanmakus() {
        return Collections.unmodifiableList(danmakus);
    }

    public MediaMetadata getMetadata() {
        return metadata;
    }

    public void setMetadata(MediaMetadata metadata) {
        this.metadata = metadata;
    }

    public Result getParseResult() {
        return parseResult;
    }

    public boolean isParseUseParse() {
        return parseUseParse;
    }

    public boolean isParseSource() {
        return parseSource;
    }

    public boolean canReparse() {
        return parseResult != null;
    }

    private PlaySpec setSource(Result result, boolean parseSource, boolean useParse) {
        this.auth = result == null ? null : result.getAuth();
        this.timeshift = result == null ? null : result.getTimeshift();
        this.parseResult = result;
        this.parseSource = parseSource;
        this.parseUseParse = useParse;
        return this;
    }

    public PlaySpec checkUa() {
        if (headers == null) headers = new HashMap<>();
        if (headers.keySet().stream().noneMatch(HttpHeaders.USER_AGENT::equalsIgnoreCase)) headers.put(HttpHeaders.USER_AGENT, PlayerHelper.getUa());
        return this;
    }

    public void setSub(Sub sub) {
        if (subs == null) subs = new ArrayList<>();
        if (sub == null || sub.isEmpty()) return;
        subs.removeIf(item -> item == null || item.isEmpty() || sub.equals(item));
        clearForcedSubtitles();
        if (sub.getRawFlag() == 0) sub.setFlag(C.SELECTION_FLAG_DEFAULT);
        subs.add(0, sub);
    }

    private void clearForcedSubtitles() {
        for (Sub item : subs) {
            if (item.getRawFlag() == 0 || (item.getRawFlag() & (C.SELECTION_FLAG_DEFAULT | C.SELECTION_FLAG_FORCED)) != 0) {
                item.setFlag(C.SELECTION_FLAG_AUTOSELECT);
            }
        }
    }

    public void setDanmaku(Danmaku item) {
        if (item == null || item.isEmpty()) {
            danmakus.forEach(danmaku -> danmaku.setSelected(false));
            return;
        }
        int index = danmakus.indexOf(item);
        if (index < 0) {
            danmakus.add(0, item.copy());
            index = 0;
        }
        for (int i = 0; i < danmakus.size(); i++) {
            danmakus.get(i).setSelected(i == index);
        }
    }

    public void addDanmaku(Danmaku item) {
        if (item == null || item.isEmpty() || danmakus.contains(item)) return;
        Danmaku copy = item.copy();
        copy.setSelected(false);
        danmakus.add(copy);
    }
}
