package com.fongmi.android.tv.bean;

import com.github.catvod.utils.Auth;
import android.os.Parcel;
import android.os.Parcelable;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.gson.DanmakuAdapter;
import com.fongmi.android.tv.gson.FilterAdapter;
import com.fongmi.android.tv.gson.HeaderAdapter;
import com.fongmi.android.tv.gson.MsgAdapter;
import com.fongmi.android.tv.gson.UrlAdapter;
import com.fongmi.android.tv.setting.DanmakuSetting;
import com.fongmi.android.tv.utils.Util;
import com.fongmi.android.tv.utils.TorrentUrl;
import com.github.catvod.utils.Trans;
import com.google.gson.JsonElement;
import com.google.gson.annotations.JsonAdapter;
import com.google.gson.annotations.SerializedName;

import org.json.JSONObject;
import org.simpleframework.xml.ElementList;
import org.simpleframework.xml.Path;
import org.simpleframework.xml.Root;
import org.simpleframework.xml.core.Persister;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Root(name = "rss", strict = false)
public class Result implements Parcelable {

    private transient Auth.Context auth;
    private transient List<Episode> resolvedEpisodes;
    /**
     * 内容源把这一页判成「详情形态」时给的详情入口（目前只有海阔规则的页面会用）：
     * 前端拿到就直按这个条目打开详情，不再先画一层海报墙，层级与点击本身一致。
     * 不能加 transient：Gson 会跳过 transient 字段，这个标记就永远读不进来。
     * 取用后由 getOpenDetail 当场清空，避免跟着 copy/缓存漂到别的请求上。
     */
    @SerializedName("open_detail")
    private String openDetail;

    private transient boolean thunderStream;
    private transient java.io.File torrentFile;

    /** 这一页是不是「详情形态」，是的话返回详情入口（vod_id），否则空串。消耗式：读完即清。 */
    public String getOpenDetail() {
        String value = TextUtils.isEmpty(openDetail) ? "" : openDetail;
        openDetail = null;
        return value;
    }

    public java.io.File getTorrentFile() {
        return torrentFile;
    }

    public void setTorrentFile(java.io.File file) {
        torrentFile = file;
    }

    public Result continueTorrent(String key, String flag, String selection) {
        if (torrentFile == null || !getKey().equals(key) || !getFlag().equals(flag) || !TorrentUrl.match(selection)) return null;
        if (getResolvedEpisodes().stream().noneMatch(episode -> selection.equals(episode.getUrl()))) return null;
        if (!torrentFile.isFile()) return null;
        Result next = objectFrom(toString());
        next.setTorrentFile(torrentFile);
        next.setUrl(selection);
        return next;
    }

    public List<Episode> getResolvedEpisodes() {
        return resolvedEpisodes == null ? List.of() : resolvedEpisodes;
    }

    public void setResolvedEpisodes(List<Episode> episodes) {
        resolvedEpisodes = episodes;
    }

    public void useThunderStream() {
        // Torrent download credentials belong to the origin, never to the local player URL.
        header = new HashMap<>();
        auth = null;
        parse = 0;
        jx = 0;
        playUrl = "";
        thunderStream = true;
    }

    public boolean isThunderStream() {
        return thunderStream;
    }

    public Auth.Context getAuth() {
        return auth;
    }

    public void setAuth(Auth.Context auth) {
        this.auth = auth;
    }

    private transient com.fongmi.android.tv.player.PlaybackInputDiagnostics.Metadata inputDiagnostics;

    public com.fongmi.android.tv.player.PlaybackInputDiagnostics.Metadata getInputDiagnostics() {
        return inputDiagnostics;
    }

    public void setInputDiagnostics(com.fongmi.android.tv.player.PlaybackInputDiagnostics.Metadata metadata) {
        inputDiagnostics = metadata;
    }

    @Path("class")
    @ElementList(entry = "ty", required = false, inline = true)
    @SerializedName("class")
    private List<Class> types;

    @Path("list")
    @ElementList(entry = "video", required = false, inline = true)
    @SerializedName("list")
    private List<Vod> list;

    @SerializedName("filters")
    @JsonAdapter(FilterAdapter.class)
    private LinkedHashMap<String, List<Filter>> filters;

    /**
     * 海阔（hiker）页面里「本页子类/榜档」那一行：不再当筛选值用，而是按**目录层**交付——
     * 点一项就是进一层新的目录页（该层若还有子类行，再进一层），层层嵌套、返回逐层退回。
     * 其它类型源不会写这个字段，读到的永远是空列表，不影响原有的分类栏/筛选。
     */
    @SerializedName("subdirs")
    private LinkedHashMap<String, List<Class>> subdirs;

    @SerializedName("url")
    @JsonAdapter(UrlAdapter.class)
    private Url url;

    @SerializedName("header")
    @JsonAdapter(HeaderAdapter.class)
    private Map<String, String> header;

    @SerializedName("msg")
    @JsonAdapter(MsgAdapter.class)
    private String msg;

    /**
     * XBPQ（ad 仓库里的 XBPQ spide）返回的阅读内容：漫画是图片地址数组，小说是正文文本。
     * 原生 Result 只认 url/playUrl，这个字段不接住的话两类阅读内容都会当成「空地址」被丢掉。
     */
    @SerializedName("content")
    private JsonElement content;

    @SerializedName("danmaku")
    @JsonAdapter(DanmakuAdapter.class)
    private List<Danmaku> danmaku;

    @SerializedName("subs")
    private List<Sub> subs;
    private transient ExoLocalSubtitles exoLocalSubtitles;
    @SerializedName("playUrl")
    private String playUrl;
    @SerializedName("artwork")
    private String artwork;
    @SerializedName("jxFrom")
    private String jxFrom;
    @SerializedName("flag")
    private String flag;
    @SerializedName("desc")
    private String desc;
    @SerializedName("lrc")
    private String lrc;
    @SerializedName("format")
    private String format;
    @SerializedName("click")
    private String click;
    @SerializedName("key")
    private String key;
    @SerializedName("position")
    private Long position;
    @SerializedName("pagecount")
    private Integer pagecount;
    @SerializedName("parse")
    private Integer parse;
    @SerializedName("code")
    private Integer code;
    @SerializedName("jx")
    private Integer jx;
    @SerializedName("drm")
    private Drm drm;
    @SerializedName("timeshift")
    private Timeshift timeshift;
    /**
     * 本集自带的嗅探规则（海阔 video:// 的 extra：videoRules / videoExcludeRules / blockRules…）。
     * 播放页起播时交给 WebView 嗅探器，按「本次播放」生效，不放到全局状态里。
     */
    @SerializedName("playerRule")
    private String playerRule;

    public Result() {
    }

    public String getPlayerRule() {
        return playerRule;
    }

    public void setPlayerRule(String playerRule) {
        this.playerRule = playerRule;
    }

    @Nullable
    public Timeshift getTimeshift() {
        return timeshift;
    }

    public void setTimeshift(@Nullable Timeshift timeshift) {
        this.timeshift = timeshift;
    }

    protected Result(Parcel in) {
        this.types = new ArrayList<>();
        in.readList(this.types, Class.class.getClassLoader());
    }

    public static Result objectFrom(String str) {
        try {
            return App.gson().fromJson(str, Result.class);
        } catch (Exception e) {
            return empty();
        }
    }

    public static Result fromJson(String str) {
        Result result = objectFrom(str);
        return result == null ? empty() : result.trans();
    }

    public static Result fromXml(String str) {
        try {
            return new Persister().read(Result.class, str, false).trans();
        } catch (Exception e) {
            return empty();
        }
    }

    public static Result fromType(int type, String str) {
        return type == 0 ? fromXml(str) : fromJson(str);
    }

    public static Result fromObject(JSONObject object) {
        return object == null ? empty() : objectFrom(object.toString());
    }

    public static Result empty() {
        return new Result();
    }

    public static Result playbackSnapshot(Result source, String url, Map<String, String> header, String format, Drm drm, List<Sub> subs) {
        Result result = copy(source);
        boolean resolved = !TextUtils.isEmpty(url);
        if (resolved) {
            result.url = Url.create().add(url);
            result.playUrl = "";
            result.parse = 0;
            result.jx = 0;
        }
        if (resolved || header != null) result.header = header == null ? new HashMap<>() : new HashMap<>(header);
        if (resolved || format != null) result.format = format;
        if (resolved || drm != null) result.drm = drm;
        if (resolved || subs != null) result.subs = subs == null ? new ArrayList<>() : new ArrayList<>(subs);
        return result;
    }

    private static Result copy(Result source) {
        if (source == null) return empty();
        Result result = new Result();
        result.types = source.types == null ? null : new ArrayList<>(source.types);
        result.list = source.list == null ? null : new ArrayList<>(source.list);
        result.filters = source.filters == null ? null : new LinkedHashMap<>(source.filters);
        result.url = copy(source.url);
        result.header = source.header == null ? null : new HashMap<>(source.header);
        result.msg = source.msg;
        result.danmaku = source.danmaku == null ? null : new ArrayList<>(source.danmaku);
        result.subs = source.subs == null ? null : new ArrayList<>(source.subs);
        result.playUrl = source.playUrl;
        result.artwork = source.artwork;
        result.jxFrom = source.jxFrom;
        result.flag = source.flag;
        result.desc = source.desc;
        result.lrc = source.lrc;
        result.format = source.format;
        result.click = source.click;
        result.key = source.key;
        result.position = source.position;
        result.pagecount = source.pagecount;
        result.parse = source.parse;
        result.code = source.code;
        result.jx = source.jx;
        result.drm = source.drm;
        return result;
    }

    private static Url copy(Url source) {
        if (source == null) return null;
        Url result = Url.create();
        source.getValues().forEach(value -> result.getValues().add(value.copy()));
        return result.getValues().isEmpty() ? result : result.set(source.getPosition());
    }

    public static Result error(String msg) {
        Result result = new Result();
        result.setParse(0);
        result.setMsg(msg);
        return result;
    }

    public static Result folder(Vod item) {
        Result result = new Result();
        Class type = new Class();
        type.setTypeFlag("1");
        type.setTypeId(item.getId());
        type.setTypeName(item.getName());
        result.setTypes(Arrays.asList(type));
        return result;
    }

    public static Result type(String json) {
        Result result = new Result();
        result.setTypes(Arrays.asList(Class.objectFrom(json)));
        return result.trans();
    }

    public static Result list(List<Vod> items) {
        Result result = new Result();
        result.setList(items);
        return result;
    }

    public static Result vod(Vod item) {
        return list(Arrays.asList(item));
    }

    public List<Class> getTypes() {
        return types == null ? Collections.emptyList() : types;
    }

    public void setTypes(List<Class> types) {
        this.types = types;
    }

    public List<Vod> getList() {
        return list == null ? Collections.emptyList() : list;
    }

    public void setList(List<Vod> list) {
        this.list = list;
    }

    public LinkedHashMap<String, List<Filter>> getFilters() {
        return filters == null ? new LinkedHashMap<>() : filters;
    }

    /** 这一页（这个分类）下的子类目录层：点一项就进一层新的目录页，层层嵌套、返回逐层退回。 */
    public List<Class> getSubDirs(String typeId) {
        if (subdirs == null || typeId == null) return java.util.Collections.emptyList();
        List<Class> dirs = subdirs.get(typeId);
        return dirs == null ? java.util.Collections.emptyList() : dirs;
    }

    public Url getUrl() {
        return url == null ? Url.create() : url;
    }

    public void setUrl(String url) {
        this.url = getUrl().replace(url);
    }

    public String getMsg() {
        return TextUtils.isEmpty(msg) || getCode() != 0 ? "" : msg;
    }

    public void setMsg(String msg) {
        this.msg = msg;
    }

    public List<Sub> getSubs() {
        return subs == null ? new ArrayList<>() : new ArrayList<>(subs);
    }

    public void setSubs(List<Sub> subs) {
        if (getSubs().isEmpty()) this.subs = subs;
    }

    public Map<String, String> getHeader() {
        return header == null ? new HashMap<>() : header;
    }

    public void setHeader(Map<String, String> header) {
        if (getHeader().isEmpty()) this.header = header;
    }

    public String getPlayUrl() {
        return TextUtils.isEmpty(playUrl) ? "" : playUrl;
    }

    public void setPlayUrl(String playUrl) {
        this.playUrl = playUrl;
    }

    public String getArtwork() {
        return TextUtils.isEmpty(artwork) ? "" : artwork;
    }

    public String getJxFrom() {
        return TextUtils.isEmpty(jxFrom) ? "" : jxFrom;
    }

    public String getFlag() {
        return TextUtils.isEmpty(flag) ? "" : flag;
    }

    public void setFlag(String flag) {
        this.flag = flag;
    }

    public String getDesc() {
        return TextUtils.isEmpty(desc) ? "" : Util.clean(desc);
    }

    public String getLrc() {
        return TextUtils.isEmpty(lrc) ? "" : lrc;
    }

    public void setLrc(String lrc) {
        this.lrc = lrc;
    }

    public List<Danmaku> getDanmaku() {
        return !DanmakuSetting.isLoad() || danmaku == null ? new ArrayList<>() : danmaku;
    }

    public String getFormat() {
        return format;
    }

    public void setFormat(String format) {
        this.format = format;
    }

    public String getClick() {
        return TextUtils.isEmpty(click) ? "" : click;
    }

    public void setClick(String click) {
        this.click = click;
    }

    public String getKey() {
        return TextUtils.isEmpty(key) ? "" : key;
    }

    public void setKey(String key) {
        this.key = key;
    }

    public Long getPosition() {
        return position;
    }

    public Integer getPageCount() {
        return pagecount == null ? 0 : pagecount;
    }

    public Integer getParse() {
        return parse == null ? 0 : parse;
    }

    public void setParse(Integer parse) {
        this.parse = parse;
    }

    public Integer getCode() {
        return code == null ? 0 : code;
    }

    public Integer getJx() {
        return jx == null ? 0 : jx;
    }

    public Drm getDrm() {
        return drm;
    }

    public void setDrm(Drm drm) {
        this.drm = drm;
    }

    public boolean hasMsg() {
        return !getMsg().isEmpty();
    }

    public boolean hasArtwork() {
        return !getArtwork().isEmpty();
    }

    public boolean hasPosition() {
        return getPosition() != null;
    }

    public boolean hasDesc() {
        return !getDesc().isEmpty();
    }

    public boolean shouldUseParse() {
        if (thunderStream || !VodConfig.hasParse()) return false;
        return (getPlayUrl().isEmpty() && VodConfig.get().getFlags().contains(getFlag())) || getJx() == 1;
    }

    public void setExoLocalSubtitles(String url, List<Sub> subs) {
        exoLocalSubtitles = subs.isEmpty() ? null : new ExoLocalSubtitles(url, List.copyOf(subs));
    }

    public List<Sub> getExoLocalSubtitles(String url) {
        ExoLocalSubtitles local = exoLocalSubtitles;
        return local != null && local.url().equals(url) ? local.subs() : List.of();
    }

    private record ExoLocalSubtitles(String url, List<Sub> subs) { }

    public boolean needParse() {
        return getParse() == 1 || getJx() == 1;
    }

    public String getRealUrl() {
        return getPlayUrl() + getUrl().v();
    }

    public Style getStyle(Style style) {
        return getList().isEmpty() ? Style.rect() : getList().get(0).getStyle(style);
    }

    public Vod getVod() {
        return getList().isEmpty() ? new Vod() : getList().get(0);
    }

    public Result clear() {
        getList().clear();
        return this;
    }

    public JsonElement getContent() {
        return content;
    }

    public Result trans() {
        if (Trans.pass()) return this;
        getTypes().forEach(Class::trans);
        getList().forEach(Vod::trans);
        getSubs().forEach(Sub::trans);
        return this;
    }

    @NonNull
    @Override
    public String toString() {
        return App.gson().toJson(this);
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(Parcel dest, int flags) {
        dest.writeList(this.types);
    }

    public static final Creator<Result> CREATOR = new Creator<>() {
        @Override
        public Result createFromParcel(Parcel source) {
            return new Result(source);
        }

        @Override
        public Result[] newArray(int size) {
            return new Result[size];
        }
    };
}
