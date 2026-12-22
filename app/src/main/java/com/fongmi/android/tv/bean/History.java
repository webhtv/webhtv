package com.fongmi.android.tv.bean;

import android.net.Uri;
import android.text.TextUtils;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.room.ColumnInfo;
import androidx.room.Entity;
import androidx.room.Ignore;
import androidx.room.PrimaryKey;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.Constant;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.db.AppDatabase;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.following.FollowingStore;
import com.fongmi.android.tv.impl.Diffable;
import com.fongmi.android.tv.smb.SmbCastSource;
import com.fongmi.android.tv.history.HistoryDisplayPolicy;
import com.fongmi.android.tv.player.VideoAspectMode;
import com.fongmi.android.tv.playback.PlaybackProgressWriter;
import com.fongmi.android.tv.playback.PlaybackDeleteTombstoneStore;
import com.fongmi.android.tv.playback.SubtitleSource;
import com.fongmi.android.tv.playback.TmdbSeasonProgressStore;
import com.fongmi.android.tv.setting.PlayerSetting;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.TmdbLanguagePolicy;
import com.fongmi.android.tv.utils.Util;
import com.fongmi.android.tv.web.WebHomeInlineVodStore;
import com.google.gson.Gson;
import com.google.gson.annotations.SerializedName;
import com.google.gson.reflect.TypeToken;

import java.io.File;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

@Entity
public class History implements Diffable<History> {

    private static final long HISTORY_REFRESH_DEBOUNCE = 500;
    /** 线路内核表用独立 Gson：历史记录在无 App 上下文的单元测试里也会被构造。 */
    private static final Gson KERNEL_JSON = new Gson();
    private static final Runnable HISTORY_REFRESH = RefreshEvent::history;
    private static final long NEAR_END_MIN_MS = TimeUnit.SECONDS.toMillis(5);
    private static final long NEAR_END_MAX_MS = TimeUnit.SECONDS.toMillis(30);
    private static final long ENDING_MIN_PLAYED_MS = TimeUnit.MINUTES.toMillis(1);
    private static final Pattern EPISODE_ONLY_NAME = Pattern.compile("^(?:第\\s*)?[0-9零〇一二三四五六七八九十百]+\\s*(?:[集话話回期章节節])$");

    @NonNull
    @PrimaryKey
    @SerializedName("key")
    private String key;
    @SerializedName("vodPic")
    private String vodPic;
    @SerializedName("wallPic")
    private String wallPic;
    @SerializedName("vodName")
    private String vodName;
    @SerializedName("vodFlag")
    private String vodFlag;
    @SerializedName("vodRemarks")
    private String vodRemarks;
    @SerializedName("episodeUrl")
    private String episodeUrl;
    @SerializedName("revSort")
    private boolean revSort;
    @SerializedName("revPlay")
    private boolean revPlay;
    @SerializedName("createTime")
    private long createTime;
    @SerializedName("opening")
    private long opening;
    @SerializedName("ending")
    private long ending;
    @SerializedName("position")
    private long position;
    @SerializedName("duration")
    private long duration;
    @SerializedName("speed")
    private float speed;
    @SerializedName("speedOverride")
    @ColumnInfo(defaultValue = "0")
    private boolean speedOverride;
    @SerializedName("scale")
    private int scale;
    @SerializedName("cid")
    private int cid;
    @SerializedName("typeName")
    private String typeName;
    @SerializedName("area")
    private String area;
    @SerializedName("actor")
    private String actor;
    @SerializedName("director")
    private String director;
    @SerializedName("year")
    private String year;
    @SerializedName("tmdbId")
    @ColumnInfo(defaultValue = "0")
    private int tmdbId;
    @SerializedName("mediaType")
    @ColumnInfo(defaultValue = "")
    private String mediaType;
    @SerializedName("legacyKey")
    @ColumnInfo(defaultValue = "")
    private String legacyKey;
    @SerializedName("tmdbSeasonNumber")
    @ColumnInfo(defaultValue = "0")
    private int tmdbSeasonNumber;
    @SerializedName("tmdbEpisodeNumber")
    @ColumnInfo(defaultValue = "0")
    private int tmdbEpisodeNumber;
    /** 锁定：该记录不能被删除或清空，只有本人在历史页手动解锁。默认不锁。 */
    @SerializedName("locked")
    @ColumnInfo(defaultValue = "0")
    private boolean locked;

    @SerializedName("player")
    @ColumnInfo(defaultValue = "-1")
    private int player = PlayerSetting.NONE;
    /**
     * 按线路（flag）记住的内核，JSON：{@code {"高清线路1":0,"高清线路2":3}}，空串表示没有线路级记录。
     *
     * <p>必须按线路分：一条历史记录只有一个 {@link #vodFlag} 且会随用户换线路改写，
     * 只存一个整剧值就会把线路 A 的选择带到线路 B。存整张表而不拆列的理由同
     * {@link #subtitleSource}——它不进 WHERE / ORDER BY，也不参与去重。
     */
    @SerializedName("kernelByFlag")
    @ColumnInfo(defaultValue = "")
    private String kernelByFlag = "";
    /**
     * 外挂字幕来源的 JSON（{@link SubtitleSource}），空串表示这条记录没有外部字幕偏好。
     *
     * <p>存整个值对象而不是拆五列：这几个字段没有一个会进 WHERE 或 ORDER BY，
     * 拆列只会让 {@link #copy()}、迁移和备份各多几行。
     */
    @SerializedName("subtitleSource")
    @ColumnInfo(defaultValue = "")
    private String subtitleSource;
    private transient long updateTime;
    private transient String playbackSourceKey;
    @SerializedName("sourceBindingKey")
    @ColumnInfo(defaultValue = "")
    private String sourceBindingKey;
    @Ignore
    private transient String displayIdentity;

    public History() {
        this.speed = 1;
        this.scale = -1;
        this.ending = C.TIME_UNSET;
        this.opening = C.TIME_UNSET;
        this.position = C.TIME_UNSET;
        this.duration = C.TIME_UNSET;
    }

    public History copy() {
        History item = new History();
        item.key = key;
        item.vodPic = vodPic;
        item.wallPic = wallPic;
        item.vodName = vodName;
        item.vodFlag = vodFlag;
        item.vodRemarks = vodRemarks;
        item.episodeUrl = episodeUrl;
        item.revSort = revSort;
        item.revPlay = revPlay;
        item.createTime = createTime;
        item.opening = opening;
        item.ending = ending;
        item.position = position;
        item.duration = duration;
        item.speed = speed;
        item.speedOverride = speedOverride;
        item.scale = scale;
        item.cid = cid;
        item.typeName = typeName;
        item.area = area;
        item.actor = actor;
        item.director = director;
        item.year = year;
        item.tmdbId = tmdbId;
        item.mediaType = mediaType;
        item.legacyKey = legacyKey;
        item.tmdbSeasonNumber = tmdbSeasonNumber;
        item.tmdbEpisodeNumber = tmdbEpisodeNumber;
        item.player = player;
        item.kernelByFlag = kernelByFlag;
        item.subtitleSource = subtitleSource;
        item.updateTime = updateTime;
        item.playbackSourceKey = playbackSourceKey;
        item.sourceBindingKey = sourceBindingKey;
        item.displayIdentity = displayIdentity;
        item.locked = locked;
        return item;
    }

    public static History objectFrom(String str) {
        return App.gson().fromJson(str, History.class);
    }

    public static List<History> arrayFrom(String str) {
        Type listType = TypeToken.getParameterized(List.class, History.class).getType();
        List<History> items = App.gson().fromJson(str, listType);
        return items == null ? Collections.emptyList() : items;
    }

    public static List<History> get() {
        return get(VodConfig.getCid());
    }

    public static List<History> getForDisplay() {
        if (!Setting.isGlobalHistoryEnabled()) return com.fongmi.android.tv.ui.novel.ReaderHistory.filterShelfBooks(get());
        boolean aggregate = Setting.isHistoryAggregationEffective();
        return com.fongmi.android.tv.ui.novel.ReaderHistory.filterShelfBooks(
                HistoryDisplayPolicy.project(AppDatabase.get().getHistoryDao().findAll(),
                        aggregate ? AppDatabase.get().getTmdbSeasonProgressDao().findAll() : Collections.emptyList(), aggregate));
    }

    public static List<History> getAll() {
        boolean aggregate = Setting.isHistoryAggregationEffective();
        return com.fongmi.android.tv.ui.novel.ReaderHistory.filterShelfBooks(
                HistoryDisplayPolicy.project(AppDatabase.get().getHistoryDao().findAll(),
                        aggregate ? AppDatabase.get().getTmdbSeasonProgressDao().findAll() : Collections.emptyList(), aggregate));
    }

    public static List<History> get(int cid) {
        List<History> items = AppDatabase.get().getHistoryDao().find(cid);
        if (!Setting.isHistoryAggregationEffective()) return items;
        return HistoryDisplayPolicy.project(items, AppDatabase.get().getTmdbSeasonProgressDao().findAll(cid), true);
    }

    public static History find(String key) {
        return AppDatabase.get().getHistoryDao().find(VodConfig.getCid(), key);
    }

    public static History find(int cid, String key) {
        return AppDatabase.get().getHistoryDao().find(cid, key);
    }

    /** 仅当原字段为空时写入封面，避免截图落库途中覆盖 TMDB 海报或更新中的播放进度。 */
    public static boolean updateVodPicIfEmpty(int cid, String key, String pic) {
        if (TextUtils.isEmpty(key) || TextUtils.isEmpty(pic)) return false;
        return AppDatabase.get().getHistoryDao().updateVodPicIfEmpty(cid, key, pic) > 0;
    }

    /** push 历史初始使用 push_image 占位图，截图成功后只替换占位图，不覆盖真实海报。 */
    public static boolean updateVodPicIfEmptyOrPlaceholder(int cid, String key, String pic, String placeholder) {
        if (TextUtils.isEmpty(key) || TextUtils.isEmpty(pic)) return false;
        return AppDatabase.get().getHistoryDao().updateVodPicIfEmptyOrPlaceholder(cid, key, pic, placeholder) > 0;
    }

    /**
     * 历史封面是否为空或不可用。push 初始占位图、空串，以及跨设备同步过来的
     * file:// 路径（远端文件不存在）都视为缺失，交给截图兜底。
     */
    public static boolean isMissingArtwork(String pic) {
        if (TextUtils.isEmpty(pic) || TextUtils.equals(pic, ResUtil.getString(R.string.push_image))) return true;
        // 历史卡片加载失败时会退化为标题首字；这类非空 HTTP 地址也必须交给截图兜底。
        if (com.fongmi.android.tv.utils.ImgUtil.isFailed(pic)) return true;
        if (!pic.startsWith("file://")) return false;
        try {
            File file = new File(Uri.parse(pic).getPath());
            return !file.isFile() || file.length() <= 0;
        } catch (Throwable ignored) {
            return true;
        }
    }

    /** 截图落库后为 file:// URI；用于历史卡片区分“推送截图”与普通推送占位。 */
    public boolean isPushSnapshot() {
        return isPushHistory() && !isMissingArtwork(vodPic) && vodPic.startsWith("file://");
    }

    public static History findPlayback(String key, String vodName, List<Flag> flags) {
        return findPlayback(key, Collections.singletonList(vodName), flags);
    }

    public static History findPlayback(String key, List<String> vodNames, List<Flag> flags) {
        return findPlayback(key, vodNames, flags, 0, "", -1);
    }

    /**
     * @param explicitTmdbItem 调用方（如从 TMDB 详情进入播放）已知的完整 TMDB 身份，优先用它跨源查找，
     *                         避免依赖尚未完成的异步匹配缓存，也避免电影与剧集数字 ID 相同时串记录。
     */
    public static History findPlayback(String key, List<String> vodNames, List<Flag> flags, TmdbItem explicitTmdbItem) {
        return findPlayback(key, vodNames, flags, explicitTmdbItem, -1);
    }

    /**
     * Season-aware playback lookup. A non-negative expectedSeason prevents a progress record from another
     * season (or an unknown-season legacy record from another source key) from being reused.
     */
    public static History findPlayback(String key, List<String> vodNames, List<Flag> flags, TmdbItem explicitTmdbItem, int expectedSeason) {
        int tmdbId = explicitTmdbItem == null ? 0 : explicitTmdbItem.getTmdbId();
        String mediaType = explicitTmdbItem == null ? "" : explicitTmdbItem.getMediaType();
        return findPlayback(key, vodNames, flags, tmdbId, mediaType, expectedSeason);
    }

    private static History findPlayback(String key, List<String> vodNames, List<Flag> flags, int explicitTmdbId, String explicitMediaType, int expectedSeason) {
        // 聚合模式：优先按完整 TMDB 身份跨源查找最新历史，命中则复用该记录并切换到当前 key。
        History aggregated = findPlaybackByTmdb(key, vodNames, flags, explicitTmdbId, explicitMediaType, expectedSeason);
        if (aggregated != null) return aggregated;
        History history = find(key);
        if (history != null) {
            History own = findPlaybackCandidate(key, Collections.singletonList(history), flags, expectedSeason);
            if (own != null) return own;
        }
        if (vodNames != null) {
            for (String vodName : vodNames) {
                if (vodName == null || vodName.isEmpty()) continue;
                history = findPlaybackCandidate(key, findByName(vodName), flags, expectedSeason);
                if (history != null) return history.cid(VodConfig.getCid());
            }
        }
        return null;
    }

    /**
     * 聚合模式下按 (mediaType, tmdbId) 跨源查找历史。
     * 优先用调用方传入的完整身份，其次从 key/剧名解析。
     * 命中当前 key 自身记录时直接返回；否则走 findPlaybackCandidate 做跨源剧集匹配
     * （按剧集名/URL 对齐源 B 的线路与集数），仅复用可续播的进度。
     */
    private static History findPlaybackByTmdb(String key, List<String> vodNames, List<Flag> flags, int explicitTmdbId, String explicitMediaType, int expectedSeason) {
        if (!Setting.isHistoryAggregationEffective()) return null;
        TmdbIdentity identity = explicitTmdbId > 0 && !normalizeMediaType(explicitMediaType).isEmpty()
                ? new TmdbIdentity(explicitTmdbId, normalizeMediaType(explicitMediaType))
                : resolveTmdbIdentity(key, vodNames);
        if (identity == null) return null;
        List<History> list = AppDatabase.get().getHistoryDao().findByTmdbIdentity(VodConfig.getCid(), identity.mediaType(), identity.tmdbId());
        if (list.isEmpty()) return null;
        if ("tv".equals(identity.mediaType())) {
            if (expectedSeason >= 0) {
                TmdbSeasonProgress progress = TmdbSeasonProgressStore.find(
                        VodConfig.getCid(), identity.mediaType(), identity.tmdbId(), expectedSeason);
                list = overlaySeasonProgress(list, progress);
            } else {
                int localSeason = knownSeasonForRoute(key, list);
                if (localSeason >= 0) {
                    TmdbSeasonProgress progress = TmdbSeasonProgressStore.find(
                            VodConfig.getCid(), identity.mediaType(), identity.tmdbId(), localSeason);
                    list = overlayLocalSeasonProgress(key, list, progress);
                }
            }
        }
        // 整剧级统一进度：不再因当前 key 命中自身记录就直接返回该源旧进度，
        // 统一交给 findPlaybackCandidate 在全部同剧记录中选「最近可续播」的那条
        // （list 已按 createTime DESC 排序），使回到任一源都续到全剧最新进度。
        return findPlaybackCandidate(key, list, flags, expectedSeason);
    }

    static List<History> overlaySeasonProgress(List<History> histories, TmdbSeasonProgress progress) {
        if (histories == null || histories.isEmpty() || progress == null
                || progress.episodeNumber <= 0 || progress.seasonNumber < 0
                || TextUtils.isEmpty(progress.sourceHistoryKey)) return histories;
        History source = null;
        for (History history : histories) {
            if (history != null && TextUtils.equals(history.getKey(), progress.sourceHistoryKey)) {
                source = history;
                break;
            }
        }
        if (source == null || source.getCid() != progress.cid || source.getTmdbId() != progress.tmdbId
                || !normalizeMediaType(source.getMediaType()).equals(normalizeMediaType(progress.mediaType))) return histories;
        History snapshot = source.copy();
        TmdbSeasonProgressStore.apply(snapshot, progress);
        List<History> result = new ArrayList<>(histories.size() + 1);
        result.add(snapshot);
        result.addAll(histories);
        return result;
    }

    static List<History> overlayLocalSeasonProgress(
            String key, List<History> histories, TmdbSeasonProgress progress) {
        if (histories == null || histories.isEmpty() || progress == null
                || !TextUtils.equals(key, progress.sourceHistoryKey)) return histories;
        for (History history : histories) {
            if (history == null || !TextUtils.equals(key, history.getKey())) continue;
            if (history.getTmdbEpisodeNumber() <= 0
                    || history.getTmdbSeasonNumber() != progress.seasonNumber) return histories;
            return overlaySeasonProgress(histories, progress);
        }
        return histories;
    }

    private static int knownSeasonForRoute(String key, List<History> histories) {
        if (TextUtils.isEmpty(key) || histories == null) return -1;
        for (History history : histories) {
            if (history != null && TextUtils.equals(key, history.getKey())
                    && history.getTmdbEpisodeNumber() > 0
                    && history.getTmdbSeasonNumber() >= 0) return history.getTmdbSeasonNumber();
        }
        return -1;
    }

    /**
     * 从 key（siteKey@@@vodId）与候选剧名解析完整 TMDB 身份。
     * 优先读当前 key 已存历史记录里的 tmdbId/mediaType（来自 DB，可靠），
     * 未命中再回退到 TmdbMatchCache 按 siteKey/vodId/名称查询（异步匹配可能尚未完成）。
     */
    private static TmdbIdentity resolveTmdbIdentity(String key, List<String> vodNames) {
        if (TextUtils.isEmpty(key)) return null;
        History existing = find(key);
        if (existing != null && existing.getTmdbId() > 0 && !normalizeMediaType(existing.getMediaType()).isEmpty()) {
            return new TmdbIdentity(existing.getTmdbId(), normalizeMediaType(existing.getMediaType()));
        }
        String[] parts = key.split(AppDatabase.SYMBOL);
        if (parts.length < 2) return null;
        String siteKey = parts[0];
        String vodId = parts[1];
        TmdbMatchCache cache = Setting.getTmdbMatchCache();
        if (vodNames != null) {
            for (String vodName : vodNames) {
                TmdbItem item = cache.find(siteKey, vodId, vodName);
                TmdbIdentity identity = tmdbIdentity(item);
                if (identity != null) return identity;
            }
        }
        TmdbItem item = cache.find(siteKey, vodId);
        return tmdbIdentity(item);
    }

    private static TmdbIdentity tmdbIdentity(TmdbItem item) {
        if (item == null || item.getTmdbId() <= 0) return null;
        String mediaType = normalizeMediaType(item.getMediaType());
        return mediaType.isEmpty() ? null : new TmdbIdentity(item.getTmdbId(), mediaType);
    }

    private static String normalizeMediaType(String value) {
        if (value == null) return "";
        String mediaType = value.trim().toLowerCase(Locale.ROOT);
        return "movie".equals(mediaType) || "tv".equals(mediaType) ? mediaType : "";
    }

    private record TmdbIdentity(int tmdbId, String mediaType) {
    }

    public static List<History> findByName(String name) {
        return findByName(VodConfig.getCid(), name);
    }

    /** 按显式 cid 查同名记录，供"推送到指定源"使用，不读取当前激活配置。 */
    public static List<History> findByName(int cid, String name) {
        try {
            return AppDatabase.get().getHistoryDao().findByName(cid, name);
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    public static void delete(int cid) {
        // 清空历史前先把本配置引用的兜底截图一并删除，避免用户还要手动清应用缓存。
        try {
            for (History item : AppDatabase.get().getHistoryDao().findAll(cid)) {
                com.fongmi.android.tv.player.PlaybackFrameSnapshot.delete(item.getVodPic());
            }
        } catch (Throwable ignored) {
        }
        int deleted = AppDatabase.get().getHistoryDao().delete(cid);
        AppDatabase.get().getTmdbSeasonProgressDao().deleteByCid(cid);
        if (deleted > 0) notifyChanged();
    }

    /**
     * 清空历史：跳过已锁定的记录，返回被跳过的条数。
     *
     * <p>锁定项本身不删；另外同一 TMDB 身份的记录会被聚合删除连带清掉，所以只要这一组里
     * 有已锁定的记录，同组的未锁定记录也一并保留，避免“删掉别的记录把锁定项带走”。
     */
    public static int deleteUnlockedForDisplay() {
        List<History> items = getForDisplay();
        java.util.Set<String> lockedIdentities = new java.util.HashSet<>();
        int skipped = 0;
        for (History item : items) {
            if (!item.isLocked()) continue;
            skipped++;
            String identity = HistoryDisplayPolicy.tmdbIdentity(item);
            if (!identity.isEmpty()) lockedIdentities.add(identity);
        }
        if (skipped == 0) {
            deleteForDisplay();
            return 0;
        }
        for (History item : items) {
            if (item.isLocked()) continue;
            String identity = HistoryDisplayPolicy.tmdbIdentity(item);
            if (!identity.isEmpty() && lockedIdentities.contains(identity)) continue;
            item.deleteDisplayItem();
        }
        return skipped;
    }

    public static void deleteForDisplay() {
        if (Setting.isGlobalHistoryEnabled()) {
            List<History> items = AppDatabase.get().getHistoryDao().findAll();
            Set<Integer> cids = new HashSet<>();
            for (History item : items) cids.add(item.getCid());
            for (TmdbSeasonProgress progress : AppDatabase.get().getTmdbSeasonProgressDao().findAll()) {
                cids.add(progress.cid);
            }
            int deleted = 0;
            for (int cid : cids) deleted += PlaybackProgressWriter.deleteAllFromUser(cid).affected;
            if (deleted > 0) notifyChanged();
        } else {
            PlaybackProgressWriter.deleteAllFromUser(VodConfig.getCid());
        }
    }

    public static void deleteAndSync(int cid) {
        PlaybackProgressWriter.deleteAllFromUser(cid);
    }

    public static void sync(List<History> targets) {
        syncTo(VodConfig.getCid(), targets);
    }

    /**
     * 把 targets 写入指定配置的历史。
     *
     * <p>与 {@link #sync(List)} 的唯一区别是 cid 显式传入：桥接推送的目标是"某个源"，
     * 而不是"安卓此刻激活的源"，按当前 cid 落库会把记录写错源、并迫使调用方切配置。
     * 同名合并也按同一个 cid 查，避免跨源串记录。
     */
    public static void syncTo(int cid, List<History> targets) {
        targets.forEach(target -> {
            if (!target.canMergeByName()) {
                target.cid(cid).save();
                return;
            }
            List<History> items = findByName(cid, target.getVodName());
            if (items.isEmpty()) target.cid(cid).save();
            else {
                long latestTime = items.stream().mapToLong(History::getCreateTime).max().orElse(0L);
                if (target.getCreateTime() > latestTime) target.cid(cid).merge(items, true).save();
            }
        });
    }

    static History findPlaybackCandidate(String key, List<History> items, List<Flag> flags) {
        return findPlaybackCandidate(key, items, flags, -1);
    }

    static History findPlaybackCandidate(String key, List<History> items, List<Flag> flags, int expectedSeason) {
        if (items == null || items.isEmpty()) return null;
        // 集数和进度按整剧聚合，线路仍优先使用当前片源自己的历史偏好。
        History local = findLocalPlaybackPreference(key, items, expectedSeason);
        History selected = null;
        for (History item : items) {
            if (isSeasonEligible(item, key, expectedSeason) && canResume(item) && matchesAnyEpisode(item, flags)) {
                selected = item;
                break;
            }
        }
        if (selected == null) {
            for (History item : items) {
                if (isSeasonEligible(item, key, expectedSeason) && canResume(item)) {
                    selected = item;
                    break;
                }
            }
        }
        if (selected == null) {
            for (History item : items) {
                if (isSeasonEligible(item, key, expectedSeason)) {
                    selected = item;
                    break;
                }
            }
        }
        if (selected == null) {
            // 同 key 放宽：季绑定漂移后仍按线路可绑定的同集续播，避免整条记录被丢弃后退化成第 1 集。
            for (History item : items) {
                if (canResume(item) && TextUtils.equals(key, item.getKey()) && matchesAnyEpisode(item, flags)) {
                    selected = item;
                    break;
                }
            }
        }
        return selected == null ? null : copyForPlaybackKey(selected, key, flags, local);
    }

    private static History findLocalPlaybackPreference(String key, List<History> items, int expectedSeason) {
        if (TextUtils.isEmpty(key)) return null;
        for (History item : items) {
            if (item != null && TextUtils.equals(key, item.getKey()) && isSeasonEligible(item, key, expectedSeason)) return item;
        }
        return null;
    }

    private static boolean isSeasonEligible(History item, String requestedKey, int expectedSeason) {
        if (item == null) return false;
        if (expectedSeason < 0) {
            boolean tmdbTv = item.getTmdbId() > 0 && "tv".equalsIgnoreCase(item.getMediaType());
            return !tmdbTv || TextUtils.equals(requestedKey, item.getKey());
        }
        int savedSeason = item.getTmdbSeasonNumber();
        boolean hasKnownSeason = savedSeason > 0 || (savedSeason == 0 && item.getTmdbEpisodeNumber() > 0);
        if (hasKnownSeason) return savedSeason == expectedSeason;
        return TextUtils.equals(requestedKey, item.getKey());
    }

    private static boolean canResume(History item) {
        return item != null && item.getPosition() > 0;
    }

    private static History copyForPlaybackKey(History item, String key, List<Flag> flags, History local) {
        History copy = item.copy();
        boolean sameRoute = TextUtils.equals(key, item.getKey());
        if (key != null && !key.isEmpty() && !TextUtils.equals(key, item.getKey())) {
            copy.playbackSourceKey = item.getKey();
            copy.setKey(key);
        }
        rebindPlaybackRoute(copy, local, flags, sameRoute);
        return copy;
    }

    private static void rebindPlaybackRoute(
            History playback, History local, List<Flag> flags, boolean sameRoute) {
        if (playback == null || flags == null || flags.isEmpty()) return;
        Flag preferred = sameRoute
                ? findStableFlag(flags, playback.getSourceBindingKey(), playback.getEpisodeUrl()) : null;
        if (preferred == null) preferred = findFlag(flags, local == null ? "" : local.getVodFlag());
        if (preferred == null) preferred = findFlag(flags, playback.getVodFlag());
        Episode episode = findMatchingEpisode(playback, preferred);
        Flag resolved = episode == null ? null : preferred;
        if (episode == null) {
            for (Flag flag : flags) {
                if (flag == null || flag == preferred) continue;
                episode = findMatchingEpisode(playback, flag);
                if (episode != null) {
                    resolved = flag;
                    break;
                }
            }
        }
        if (resolved == null) resolved = preferred != null ? preferred : firstFlag(flags);
        boolean routeChanged = !TextUtils.isEmpty(playback.getVodFlag()) && resolved != null && !TextUtils.equals(resolved.getFlag(), playback.getVodFlag());
        if (resolved != null) playback.setVodFlag(resolved.getFlag());
        playback.setSourceBindingKey(stableFlagKey(flags, resolved));
        if (episode != null) playback.setEpisodeUrl(episode.getUrl());
        // 换线路且新线路找不到该集时只清空旧 URL，避免落库成「新线路 + 旧 URL」的矛盾态。
        // 这里刻意不清 vodRemarks：URL 是线路内身份，remarks 是跨线路的集号来源，
        // matchesEpisode 在 URL 失配后会退化到 matchesNumber 用它比对，清掉反而丢掉唯一的集号线索。
        else if (routeChanged) playback.setEpisodeUrl("");
    }

    private static String stableFlagKey(List<Flag> flags, Flag target) {
        if (flags == null || target == null) return "";
        for (int i = 0; i < flags.size(); i++) {
            if (flags.get(i) == target) return Flag.stableKey(target, i);
        }
        return "";
    }

    private static Flag findStableFlag(List<Flag> flags, String key, String episodeUrl) {
        if (flags == null || TextUtils.isEmpty(key)) return null;
        Flag keyed = null;
        for (int i = 0; i < flags.size(); i++) {
            Flag flag = flags.get(i);
            if (flag != null && TextUtils.equals(key, stableFlagKey(flags, flag))) {
                keyed = flag;
                break;
            }
        }
        if (keyed != null && (TextUtils.isEmpty(episodeUrl)
                || containsEpisodeUrl(keyed, episodeUrl))) return keyed;
        Flag unique = null;
        for (Flag flag : flags) {
            if (!containsEpisodeUrl(flag, episodeUrl)) continue;
            if (unique != null) return null;
            unique = flag;
        }
        return unique;
    }

    private static boolean containsEpisodeUrl(Flag flag, String episodeUrl) {
        if (flag == null || TextUtils.isEmpty(episodeUrl) || flag.getEpisodes() == null) return false;
        for (Episode episode : flag.getEpisodes()) {
            if (episode != null && TextUtils.equals(episodeUrl, episode.getUrl())) return true;
        }
        return false;
    }

    private static Flag findFlag(List<Flag> flags, String name) {
        if (TextUtils.isEmpty(name)) return null;
        for (Flag flag : flags) if (flag != null && TextUtils.equals(name, flag.getFlag())) return flag;
        return null;
    }

    private static Flag firstFlag(List<Flag> flags) {
        for (Flag flag : flags) if (flag != null) return flag;
        return null;
    }

    private static Episode findMatchingEpisode(History history, Flag flag) {
        if (history == null || flag == null || flag.getEpisodes() == null) return null;
        for (Episode episode : flag.getEpisodes()) if (matchesEpisode(history, episode)) return episode;
        return null;
    }

    private static boolean matchesAnyEpisode(History item, List<Flag> flags) {
        if (item == null || flags == null || flags.isEmpty()) return false;
        for (Flag flag : flags) {
            if (flag == null || flag.getEpisodes() == null) continue;
            for (Episode episode : flag.getEpisodes()) if (matchesEpisode(item, episode)) return true;
        }
        return false;
    }

    private static boolean matchesEpisode(History item, Episode episode) {
        if (episode == null) return false;
        Episode saved = item.getEpisode();
        if (item.getTmdbEpisodeNumber() > 0 && episode.getTmdbEpisode() != null && episode.getTmdbEpisode().getNumber() > 0) {
            return episode.matchesNumber(saved);
        }
        String episodeUrl = item.getEpisodeUrl();
        if (!episodeUrl.isEmpty() && episodeUrl.equals(episode.getUrl())) return true;
        String remarks = item.getVodRemarks();
        boolean match = !remarks.isEmpty() && (remarks.equalsIgnoreCase(episode.getName()) || remarks.equals(episode.getDisplayName()));
        if (!match) {
            // 跨源同剧集名格式常不同（如「第2集」与「2. 众人在燕歌坊遇刺客」），严格比对会失败，
            // 退化到源自身旧记录。此处所有候选同属一个 tmdbId（同一部剧），集号即可靠同集判据，
            // 故统一交给 Episode.matchesNumber：优先使用已绑定的 TMDB 标准集号，旧记录再回退源集名提取。
            match = episode.matchesNumber(saved);
        }
        return match;
    }

    @NonNull
    public String getKey() {
        return key;
    }

    public void setKey(@NonNull String key) {
        this.key = key;
    }

    public String getVodPic() {
        // 历史卡片优先展示已落库的图片（TMDB 命中时通常是 TMDB 海报）；
        // WebHome 嗅探记录未命中 TMDB 时，用 payload 带来的网页详情图兜底。
        if (!TextUtils.isEmpty(vodPic)) return vodPic;
        if (WebHomeInlineVodStore.KEY.equals(getSiteKey())) return WebHomeInlineVodStore.getPic(getVodId());
        return vodPic;
    }

    public void setVodPic(String vodPic) {
        this.vodPic = vodPic;
    }

    public String getWallPic() {
        return wallPic == null ? "" : wallPic;
    }

    public void setWallPic(String wallPic) {
        this.wallPic = wallPic;
    }

    public String getVodName() {
        return vodName;
    }

    public void setVodName(String vodName) {
        this.vodName = vodName;
    }

    /**
     * 历史标题是否可作为稳定标题。空串、URL、纯集号以及 null/undefined 这类
     * 进度载荷占位值不算真实标题；真实标题一旦落库，后续播放进度不再覆盖它。
     */
    public static boolean isRealVodName(String name) {
        if (name == null) return false;
        String value = name.trim();
        if (value.isEmpty()) return false;
        String lower = value.toLowerCase(Locale.ROOT);
        if (lower.equals("null") || lower.equals("undefined") || value.equals("-")) return false;
        if (lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("file://")) return false;
        return !EPISODE_ONLY_NAME.matcher(value).matches();
    }

    /**
     * 与封面策略保持一致：只补空/占位标题，已有真实标题不被后续播放或远端进度覆盖。
     * 显示投影需要改标题时直接走 {@link #setVodName(String)}，不要经过这里。
     *
     * 与上游同函数的差异（有意保留）：上游在“真实标题 → 另一个真实标题”时采用新值，
     * 本项目保留已落库的真实标题，避免同一部剧在不同源之间切换时列表片名跳动。
     * 上游新加的 EPISODE_ONLY_NAME 占位过滤与本实现一致，无需重复引入。
     */
    public static String preferStableVodName(String existing, String incoming) {
        String stable = existing == null ? "" : existing;
        if (isRealVodName(stable)) return stable;
        return incoming == null ? "" : incoming;
    }

    public String getVodFlag() {
        return vodFlag;
    }

    public boolean isLocked() {
        return locked;
    }

    public void setLocked(boolean locked) {
        this.locked = locked;
    }

    /**
     * 历史页切换锁定：先改内存值（页面立即反映），再落库。
     *
     * <p>历史页显示的是聚合投影，一行可能代表同一 TMDB 身份的多条记录，所以除了这一行本身，
     * 同身份的记录也要一起锁上/解锁，否则「聚合显示的那条锁了，被合并掉的兄弟还留着」。</p>
     */
    public void applyLocked(boolean locked) {
        setLocked(locked);
        try {
            AppDatabase.get().getHistoryDao().updateLocked(getKey(), locked);
            String mediaType = normalizeMediaType(getMediaType());
            if (getTmdbId() > 0 && !mediaType.isEmpty()) {
                // 只锁同一季的记录：历史页按「剧 + 季」聚合，别的季是另一条卡片。
                AppDatabase.get().getHistoryDao().updateLockedByTmdb(getTmdbId(), mediaType, getTmdbSeasonNumber(), locked);
            }
        } catch (Throwable ignored) {
        }
    }

    public void setVodFlag(String vodFlag) {
        this.vodFlag = vodFlag;
    }

    public String getSourceBindingKey() {
        return sourceBindingKey == null ? "" : sourceBindingKey;
    }

    public void setSourceBindingKey(String sourceBindingKey) {
        this.sourceBindingKey = sourceBindingKey;
    }

    public String getVodRemarks() {
        return vodRemarks == null ? "" : vodRemarks;
    }

    public void setVodRemarks(String vodRemarks) {
        this.vodRemarks = vodRemarks;
    }

    public String getEpisodeUrl() {
        return episodeUrl == null ? "" : episodeUrl;
    }

    public void setEpisodeUrl(String episodeUrl) {
        this.episodeUrl = episodeUrl;
    }

    public boolean isRevSort() {
        return revSort;
    }

    public void setRevSort(boolean revSort) {
        this.revSort = revSort;
    }

    public boolean isRevPlay() {
        return revPlay;
    }

    public void setRevPlay(boolean revPlay) {
        this.revPlay = revPlay;
    }

    public long getCreateTime() {
        return createTime;
    }

    public void setCreateTime(long createTime) {
        this.createTime = createTime;
    }

    public long getUpdateTime() {
        return updateTime;
    }

    public void setUpdateTime(long updateTime) {
        this.updateTime = updateTime;
    }

    public History markSynced() {
        this.updateTime = System.currentTimeMillis();
        return this;
    }

    public long getOpening() {
        return opening;
    }

    public void setOpening(long opening) {
        this.opening = opening;
    }

    public long getEnding() {
        return ending;
    }

    public void setEnding(long ending) {
        this.ending = ending;
    }

    public long getPosition() {
        return position;
    }

    public void setPosition(long position) {
        this.position = position;
    }

    public long getDuration() {
        return duration;
    }

    public void setDuration(long duration) {
        this.duration = duration;
    }

    public float getSpeed() {
        return speed;
    }

    public void setSpeed(float speed) {
        this.speed = speed;
    }

    public boolean getSpeedOverride() {
        return speedOverride;
    }

    public void setSpeedOverride(boolean speedOverride) {
        this.speedOverride = speedOverride;
    }

    public boolean hasUserSpeed() {
        return speedOverride || (speed > 0 && Math.abs(speed - 1.0f) > 0.001f);
    }

    public float getPlaybackSpeed(float defaultSpeed) {
        return hasUserSpeed() && speed > 0 ? speed : defaultSpeed;
    }

    public void setUserSpeed(float speed) {
        this.speed = speed;
        this.speedOverride = true;
    }

    public int getScale() {
        return scale == -1 ? -1 : VideoAspectMode.sanitize(scale);
    }

    public void setScale(int scale) {
        this.scale = VideoAspectMode.sanitize(scale);
    }

    public int getPlayer() {
        return player;
    }

    /**
     * 实体/Gson 反序列化用的写入点，原样保存不做净化。
     * 这个字段已降级为旧版整剧值：新写入走 {@link #setKernelForFlag(String, int)}，
     * 它不再参与内核判定（v48→v49 迁移会把它清空），只为升级与备份兼容保留形状。
     */
    public void setPlayer(int player) {
        this.player = player;
    }

    public String getKernelByFlag() {
        return kernelByFlag;
    }

    public void setKernelByFlag(String kernelByFlag) {
        this.kernelByFlag = kernelByFlag == null ? "" : kernelByFlag;
    }

    /** 该线路记住的内核；没有记录返回 {@link PlayerSetting#NONE}。 */
    public int getKernelForFlag(String flag) {
        Integer kernel = kernelByFlagMap().get(Objects.toString(flag, ""));
        return kernel != null && PlayerSetting.isPlayer(kernel) ? kernel : PlayerSetting.NONE;
    }

    /** 记录用户为该线路选定的内核。 */
    public void setKernelForFlag(String flag, int kernel) {
        if (!PlayerSetting.isPlayer(kernel)) return;
        LinkedHashMap<String, Integer> map = kernelByFlagMap();
        map.put(Objects.toString(flag, ""), kernel);
        setKernelByFlagMap(map);
    }

    /**
     * 本次播放可沿用的内核：跨源聚合来的记录不沿用（内核不该跟着记录跨源走），
     * 该线路没有记录就回落到设置页的全局默认。
     */
    public int getPlaybackPlayerOrDefault(String flag) {
        if (isCrossSourcePlayback()) return PlayerSetting.getPlayer();
        int kernel = getKernelForFlag(flag);
        return PlayerSetting.isPlayer(kernel) ? kernel : PlayerSetting.getPlayer();
    }

    private LinkedHashMap<String, Integer> kernelByFlagMap() {
        if (kernelByFlag == null || kernelByFlag.trim().isEmpty()) return new LinkedHashMap<>();
        try {
            LinkedHashMap<String, Integer> map = KERNEL_JSON.fromJson(kernelByFlag, new TypeToken<LinkedHashMap<String, Integer>>() {}.getType());
            return map == null ? new LinkedHashMap<>() : map;
        } catch (Exception e) {
            // 一条脏数据不能让整条历史不可用。
            return new LinkedHashMap<>();
        }
    }

    private void setKernelByFlagMap(LinkedHashMap<String, Integer> map) {
        kernelByFlag = map == null || map.isEmpty() ? "" : KERNEL_JSON.toJson(map);
    }

    public String getSubtitleSource() {
        return subtitleSource == null ? "" : subtitleSource;
    }

    public void setSubtitleSource(String subtitleSource) {
        this.subtitleSource = subtitleSource == null ? "" : subtitleSource;
    }

    /** 解析失败返回 null，不抛——一条脏数据不能让整条历史不可用。 */
    public SubtitleSource getSubtitleSourceObject() {
        return SubtitleSource.decode(subtitleSource);
    }

    public void setSubtitleSourceObject(SubtitleSource source) {
        this.subtitleSource = SubtitleSource.encode(source);
    }

    public int getCid() {
        return cid;
    }

    public void setCid(int cid) {
        this.cid = cid;
    }

    public History cid(int cid) {
        setCid(cid);
        return this;
    }

    public String getTypeName() {
        return typeName == null ? "" : typeName;
    }

    public void setTypeName(String typeName) {
        this.typeName = typeName;
    }

    public String getArea() {
        return area == null ? "" : area;
    }

    public void setArea(String area) {
        this.area = area;
    }

    public String getActor() {
        return actor == null ? "" : actor;
    }

    public void setActor(String actor) {
        this.actor = actor;
    }

    public String getDirector() {
        return director == null ? "" : director;
    }

    public void setDirector(String director) {
        this.director = director;
    }

    public String getYear() {
        return year == null ? "" : year;
    }

    public void setYear(String year) {
        this.year = year;
    }

    public int getTmdbId() {
        return tmdbId;
    }

    public void setTmdbId(int tmdbId) {
        this.tmdbId = tmdbId;
    }

    public String getMediaType() {
        return mediaType == null ? "" : mediaType;
    }

    public void setMediaType(String mediaType) {
        this.mediaType = mediaType;
    }

    public String getLegacyKey() {
        return legacyKey == null ? "" : legacyKey;
    }

    public void setLegacyKey(String legacyKey) {
        this.legacyKey = legacyKey;
    }

    public int getTmdbSeasonNumber() {
        return tmdbSeasonNumber;
    }

    public void setTmdbSeasonNumber(int tmdbSeasonNumber) {
        this.tmdbSeasonNumber = Math.max(-1, tmdbSeasonNumber);
    }

    public int getTmdbEpisodeNumber() {
        return tmdbEpisodeNumber;
    }

    public void setTmdbEpisodeNumber(int tmdbEpisodeNumber) {
        this.tmdbEpisodeNumber = Math.max(0, tmdbEpisodeNumber);
        if (this.tmdbEpisodeNumber == 0) this.tmdbSeasonNumber = 0;
    }

    public boolean setTmdbEpisodePosition(Episode episode) {
        TmdbEpisode tmdbEpisode = episode == null ? null : episode.getTmdbEpisode();
        if (tmdbEpisode == null) {
            // 上游解析不出 TMDB 集号时不能把已确认的季号一并抹成 0：追更按季号精确匹配，
            // 归零后 watchedEpisode 永远不前进。集号可解析时沿用已确认季号（无确认则为未知季）。
            // 「已确认」= 正季号，或特别篇季 0 且本记录已有集号；裸 0/0 只是未写过，不能当成特别篇。
            int sourceNumber = episode == null ? 0 : episode.getNumber();
            if (sourceNumber <= 0) return setTmdbEpisodePosition(null, 0);
            boolean seasonConfirmed = tmdbSeasonNumber > 0
                    || tmdbSeasonNumber == 0 && tmdbEpisodeNumber > 0;
            return setTmdbEpisodePosition(seasonConfirmed ? tmdbSeasonNumber : -1, sourceNumber);
        }
        return setTmdbEpisodePosition(tmdbEpisode, tmdbEpisode.getNumber());
    }

    public boolean setTmdbEpisodePositionWithUnknownSeason(int episodeNumber) {
        return setTmdbEpisodePosition(null, Math.max(0, episodeNumber));
    }

    private boolean setTmdbEpisodePosition(TmdbEpisode tmdbEpisode, int episodeNumber) {
        int seasonNumber = tmdbEpisode == null ? -1 : tmdbEpisode.getSeasonNumber();
        return setTmdbEpisodePosition(seasonNumber, episodeNumber);
    }

    public boolean setTmdbEpisodePosition(int seasonNumber, int episodeNumber) {
        episodeNumber = Math.max(0, episodeNumber);
        seasonNumber = episodeNumber == 0 ? 0 : Math.max(-1, seasonNumber);
        if (tmdbSeasonNumber == seasonNumber && tmdbEpisodeNumber == episodeNumber) return false;
        tmdbSeasonNumber = seasonNumber;
        tmdbEpisodeNumber = episodeNumber;
        return true;
    }

    /**
     * 仅在本记录对应字段为空时补齐富集元数据（题材/地区/演员/主创/年份）。
     * 用于老记录重新播放时逐步补全，供观影报告统计使用。避免用空值覆盖已有数据。
     *
     * @return 是否有任一字段被补齐
     */
    public boolean enrichMeta(String typeName, String area, String actor, String director, String year) {
        boolean changed = false;
        if (getTypeName().isEmpty() && !android.text.TextUtils.isEmpty(typeName)) { this.typeName = typeName; changed = true; }
        if (getArea().isEmpty() && !android.text.TextUtils.isEmpty(area)) { this.area = area; changed = true; }
        if (getActor().isEmpty() && !android.text.TextUtils.isEmpty(actor)) { this.actor = actor; changed = true; }
        if (getDirector().isEmpty() && !android.text.TextUtils.isEmpty(director)) { this.director = director; changed = true; }
        if (getYear().isEmpty() && !android.text.TextUtils.isEmpty(year)) { this.year = year; changed = true; }
        return changed;
    }

    public String getSiteName() {
        if (isLocalReader()) {
            // 本地书架和 Legado 在线书都走阅读器，但来源要分清：本地书籍 / 在线书籍
            String url = getEpisodeUrl();
            return ResUtil.getString(url != null && url.startsWith("legado://")
                    ? R.string.history_source_legado : R.string.history_source_local);
        }
        if (getCid() != VodConfig.getCid()) return ResUtil.getString(R.string.history_other_config);
        // 推送截图替换占位图后，历史左上角明确标成“推送”，和普通站点来源区分开。
        if (SiteApi.PUSH.equals(getSiteKey())) return isPushSnapshot() ? ResUtil.getString(R.string.push) : "";
        // WebHome 嗅探记录使用合成键 webhome_inline，不是普通站点，不能按站点表判失效。
        if (WebHomeInlineVodStore.KEY.equals(getSiteKey())) {
            Site origin = WebHomeInlineVodStore.getOriginSite(getVodId());
            return origin.isEmpty() ? ResUtil.getString(R.string.history_source_webhome) : origin.getDisplayName();
        }
        if (VodConfig.get().getSites().isEmpty()) return "";
        Site site = VodConfig.get().getSite(getSiteKey());
        return site.isEmpty() ? ResUtil.getString(R.string.history_source_unavailable) : site.getDisplayName();
    }

    public boolean isCurrentSourceAvailable() {
        if (isLocalReader()) return true;
        if (getCid() != VodConfig.getCid()) return false;
        if (SiteApi.PUSH.equals(getSiteKey())) return true;
        // WebHome inline 记录靠内嵌 VOD 存储自洽，不依赖 VodConfig 的站点列表。
        return WebHomeInlineVodStore.KEY.equals(getSiteKey()) || !VodConfig.get().getSite(getSiteKey()).isEmpty();
    }

    public String getSiteKey() {
        return getKey().split(AppDatabase.SYMBOL)[0];
    }

    /**
     * 这条记录是否自带播放信息、不依赖任何站源配置。
     *
     * <p>本地 SMB 投屏自带 smbcast 描述符，纯推送（push_agent）自带直链，两者播放都不查站源。
     * 接收端据此跳过的“切换发送端接口”的动作——否则接收端会被切到一个自己拉不到的接口，
     * 表现为“配置取得失败”、首页站源全部消失、无法选站/刷新，而投屏的视频反而能播。
     */
    public boolean isSelfContainedCast() {
        return SmbCastSource.isDescriptor(getVodId()) || SiteApi.PUSH.equals(getSiteKey());
    }

    public String getVodId() {
        String[] parts = Objects.toString(getKey(), "").split(AppDatabase.SYMBOL);
        return parts.length > 1 ? parts[1] : "";
    }

    public Flag getFlag() {
        return Flag.create(getVodFlag());
    }

    public Episode getEpisode() {
        Episode episode = Episode.create(getVodRemarks(), getEpisodeUrl());
        if (getTmdbEpisodeNumber() > 0) {
            episode.setTmdbEpisode(new TmdbEpisode(getTmdbEpisodeNumber(), "", "", "", "", 0, 0, 0, getTmdbSeasonNumber()));
        }
        return episode;
    }

    /**
     * 是否为跨源聚合复制出的播放记录（key 已切到当前源，但进度沿用自 playbackSourceKey 指向的源）。
     * 跨源时线路名与剧集 URL 必然不同，判断"是否同一集"应改用集名而非线路/URL。
     */
    public History forPlaybackKey(String key, int cid) {
        History copy = copy();
        if (getCid() != cid || !TextUtils.equals(getKey(), key)) copy.playbackSourceKey = getKey();
        copy.setKey(key);
        copy.setCid(cid);
        return copy;
    }

    public boolean isCrossSourcePlayback() {
        return !TextUtils.isEmpty(playbackSourceKey);
    }

    public int getSiteVisible() {
        return TextUtils.isEmpty(getSiteName()) ? View.GONE : View.VISIBLE;
    }

    public boolean hasPlaybackTime() {
        return getPosition() >= 0 && getDuration() > 0;
    }

    public String getPlaybackTimeText() {
        if (!hasPlaybackTime()) return "";
        long duration = Math.max(0, getDuration());
        long position = Math.max(0, Math.min(getPosition(), duration));
        if (isLocalReader()) {
            // 书架阅读历史把 position/duration 存成「全书总进度百分比」(duration=100)，
            // 不是视频时间；旧记录仍是当前页/总页数，按比例换算后同样只显示百分比。
            long page = Math.max(1, Math.min(position, duration));
            long percent = Math.round(page * 100.0 / duration);
            return percent + "%";
        }
        return Util.timeMs(position) + " / " + Util.timeMs(duration);
    }

    /** 阅读记录：本地书架用 local://，Legado 在线书用 legado://。 */
    public boolean isLocalReader() {
        // 章节 URL 独有 local:// / legado://；旧记录没写 mediaType 时也按阅读处理。
        String url = getEpisodeUrl();
        return url != null && (url.startsWith("local://") || url.startsWith("legado://"));
    }

    public int getRevPlayText() {
        return isRevPlay() ? R.string.play_backward : R.string.play_forward;
    }

    public int getRevPlayHint() {
        return isRevPlay() ? R.string.play_backward_hint : R.string.play_forward_hint;
    }

    public boolean isPushHistory() {
        return key != null && key.startsWith(SiteApi.PUSH + AppDatabase.SYMBOL);
    }

    private boolean canMergeByName() {
        return !isPushHistory();
    }

    boolean shouldMerge(History item, boolean force) {
        if (!canMergeByName() || !item.canMergeByName()) return false;
        // 聚合模式下跨源合并由 tmdbId 统一接管：列表按 TMDB 身份折叠（HistoryDisplayPolicy），
        // 续播按 tmdbId 跨源找最新进度（findPlaybackByTmdb）。二者都要求各源记录保留在库中。
        // 而遗留的 name-merge 会 copyTo(this).delete() 物理删掉同名记录，且 delete() 在聚合模式下
        // 会按 tmdbId 级联删除（见 delete()），导致同剧的 TMDB 记录与原生记录互相覆盖、进度丢失。
        // 因此聚合生效时禁用 name-merge，改由 tmdbId 聚合处理，避免破坏跨源续播所需的多源记录。
        if (Setting.isHistoryAggregationEffective()) return false;
        if (!force && TextUtils.equals(getKey(), item.getKey())) return false;
        if (!force && TextUtils.equals(getKey(), item.playbackSourceKey)) return false;
        if (force) return true;
        if (getDuration() <= 0 || item.getDuration() <= 0) return false;
        return Math.abs(getDuration() - item.getDuration()) <= TimeUnit.MINUTES.toMillis(10);
    }

    private History copyTo(History item) {
        if (getOpening() > 0) item.setOpening(getOpening());
        if (getEnding() > 0) item.setEnding(getEnding());
        if (hasUserSpeed()) item.setUserSpeed(getSpeed());
        return this;
    }

    public boolean canSave() {
        return getPosition() > 0;
    }

    public boolean isNearEnding() {
        if (getPosition() <= 0 || getDuration() <= 0) return false;
        long threshold = Math.min(NEAR_END_MAX_MS, Math.max(NEAR_END_MIN_MS, getDuration() / 100));
        long remaining = getDuration() - getPosition();
        return remaining >= 0 && remaining <= threshold;
    }

    /**
     * 片尾时间是否已到，可判定本集播完。
     * ending 存在 History 上，主键不含集数（siteKey##vodId），因此整剧共享同一个值；
     * 而 duration 来自当前集。若某集明显更短（预告/彩蛋/番外，或源站给了错误时长），
     * 裸用 ending + position >= duration 会在刚开播、position 还很小时就成立，
     * 把用户从未看过的一集直接判为播完并跳走。这里要求：
     * 1) ending 不得超过本集时长所允许的片尾上限——用与设置端相同的
     *    Constant.getOpEdLimit(duration)，凡是本集根本设不出来的值即为跨集错配；
     * 2) 至少已播过一小段，排除开播瞬间误判。短视频按时长比例缩放该门槛，
     *    避免总时长很短时片尾永不触发。
     */
    public boolean isEndingReached(long position, long duration) {
        if (getEnding() <= 0 || duration <= 0 || position < 0) return false;
        if (getEnding() > Constant.getOpEdLimit(duration)) return false;
        if (position < Math.min(ENDING_MIN_PLAYED_MS, duration / 4)) return false;
        return getEnding() + position >= duration;
    }

    public void resetPlaybackPosition() {
        setPosition(C.TIME_UNSET);
        setDuration(C.TIME_UNSET);
    }

    public boolean canSync() {
        return System.currentTimeMillis() - getUpdateTime() > 5000;
    }

    public History merge() {
        merge(false);
        return this;
    }

    private History merge(boolean force) {
        if (!canMergeByName()) return this;
        return merge(findByName(getVodName()), force);
    }

    private History merge(List<History> items, boolean force) {
        for (History item : items) if (item.shouldMerge(this, force)) item.copyTo(this).delete();
        return this;
    }

    /**
     * 将历史记录的 key 迁移到新值。
     * 仅在 key 实际变化时删除旧 key，避免同 key 先删后写失败导致历史消失。
     * 迁移后立即 save 新 key，缩短「旧已删、新未写」窗口。
     *
     * <p>push（网盘/推送/本地文件）记录不迁移：它的 key 第二段就是那条播放地址本身
     * （见 {@link #getVodId()} 与 SiteApi#pushDetail），而从历史进入播放正是靠这一段反解
     * 出 vodId。普通站点的 vodId 是稳定的条目 id，迁移无害；push 迁移则会把记录改写成详情
     * 阶段解析出的另一条地址，那条地址往往带时效，下次从历史打开必然失败，用户只能回网盘
     * 重新找。按名合并（{@link #canMergeByName()}）已对 push 豁免，这里补齐同样的豁免。
     */
    public void replace(String key) {
        if (TextUtils.isEmpty(key) || TextUtils.equals(getKey(), key)) return;
        if (isPushHistory()) return;
        String previous = getKey();
        enrichTmdbId();
        updateTime = System.currentTimeMillis();
        setKey(key);
        History[] before = {null};
        boolean[] saved = {false};
        TmdbSeasonProgressStore.runInTransaction(() -> {
            List<PlaybackDeleteTombstone> tombstones = PlaybackDeleteTombstoneStore.snapshot();
            long deletedAt = Math.max(latestDeletion(tombstones, previous), latestDeletion(tombstones, key));
            if (!writeSurvivesDeletion(getCreateTime(), deletedAt)) return null;
            before[0] = find(getCid(), previous);
            if (before[0] != null) setVodName(preferStableVodName(before[0].getVodName(), vodName));
            if (!TextUtils.isEmpty(previous)) {
                AppDatabase.get().getTmdbSeasonProgressDao().replaceSourceHistoryKey(getCid(), previous, key);
                AppDatabase.get().getHistoryDao().delete(getCid(), previous);
                AppDatabase.get().getTrackDao().delete(previous);
            }
            AppDatabase.get().getHistoryDao().insertOrUpdatePreservingLock(this);
            TmdbSeasonProgressStore.write(this);
            saved[0] = true;
            return null;
        });
        if (saved[0] && recommendationSignalsChanged(before[0], this)) notifyChanged();
        if (saved[0]) FollowingStore.project(this);
    }

    public History save(int cid) {
        return cid(cid).merge(true).save();
    }

    /**
     * 原源租约进度写回：只按本行显式 cid/key 落库，保留删除墓碑／季进度事务，
     * 但不走当前配置的 TMDB enrich，也不新建已被删除的记录。
     */
    public History saveOriginProgress(long originPosition, long originDuration) {
        if (originPosition < 0 && originDuration <= 0) return this;
        boolean[] saved = {false};
        TmdbSeasonProgressStore.runInTransaction(() -> {
            History before = find(getCid(), getKey());
            if (before == null || before.getTmdbId() != getTmdbId()) return null;
            long deletedAt = latestDeletion(PlaybackDeleteTombstoneStore.snapshot(), getKey());
            if (!writeSurvivesDeletion(getCreateTime(), deletedAt)) return null;
            setVodName(preferStableVodName(before.getVodName(), vodName));
            position = Math.max(0, originPosition);
            if (originDuration > 0) duration = originDuration;
            createTime = updateTime = System.currentTimeMillis();
            AppDatabase.get().getHistoryDao().insertOrUpdatePreservingLock(this);
            TmdbSeasonProgressStore.write(this);
            saved[0] = true;
            return null;
        });
        if (saved[0]) notifyChanged();
        return this;
    }
    private void enrichTmdbId() {
        if (tmdbId > 0 || !Setting.isHistoryAggregationEffective()) return;
        String siteKey = getSiteKey();
        String vodId = getVodId();
        if (TextUtils.isEmpty(siteKey) || TextUtils.isEmpty(vodId)) return;
        TmdbItem item = Setting.getTmdbMatchCache().find(siteKey, vodId, getVodName(), TmdbLanguagePolicy.requestLanguage(TmdbConfig.effectiveCurrent(), Setting.getLanguage()));
        if (item != null && item.getTmdbId() > 0) {
            this.tmdbId = item.getTmdbId();
            this.mediaType = item.getMediaType();
        }
    }

    public History save() {
        return persist(false, false);
    }

    public boolean saveSnapshot(boolean mergeByName) {
        boolean[] written = {false};
        persist(true, mergeByName, written);
        return written[0];
    }

    private History persist(boolean rejectStale, boolean mergeByName) {
        return persist(rejectStale, mergeByName, null);
    }

    private History persist(boolean rejectStale, boolean mergeByName, boolean[] written) {
        enrichTmdbId();
        if (!rejectStale) updateTime = Math.max(updateTime, System.currentTimeMillis());
        History[] before = {null};
        boolean[] saved = {false};
        Runnable write = () -> TmdbSeasonProgressStore.runInTransaction(() -> {
            long deletedAt = latestDeletion(PlaybackDeleteTombstoneStore.snapshot(), getKey());
            if (!writeSurvivesDeletion(getCreateTime(), deletedAt)) return null;
            before[0] = find(getCid(), getKey());
            if (rejectStale && isOlderThanPersisted(before[0])) return null;
            if (mergeByName && canMergeByName()) {
                List<History> items = findByName(getCid(), getVodName());
                for (History item : items) {
                    if (!isOlderThanPersisted(item) && item.shouldMerge(this, false)) item.copyTo(this).delete();
                }
            }
            // 播放页退出时 mHistory 可能还带着空封面/占位图，直接整行覆盖会把
            // 详情页海报或刚写入的截图又冲掉；沿用库里已经落下的可用封面。
            if (before[0] != null) {
                setVodName(preferStableVodName(before[0].getVodName(), vodName));
                if (isMissingArtwork(vodPic) && !isMissingArtwork(before[0].getVodPic())) {
                    setVodPic(before[0].getVodPic());
                }
            }
            if (mediaIdentityChanged(before[0], this)) {
                AppDatabase.get().getTmdbSeasonProgressDao().deleteBySource(getCid(), getKey());
            }
            AppDatabase.get().getHistoryDao().insertOrUpdatePreservingLock(this);
            TmdbSeasonProgressStore.write(this);
            saved[0] = true;
            return null;
        });
        if (mergeByName && canMergeByName()) {
            synchronized (PlaybackProgressWriter.class) {
                write.run();
            }
        } else {
            write.run();
        }
        if (written != null) written[0] = saved[0];
        if (saved[0] && recommendationSignalsChanged(before[0], this)) notifyChanged();
        if (saved[0]) FollowingStore.project(this);
        return this;
    }

    private boolean isOlderThanPersisted(History persisted) {
        if (persisted == null) return false;
        long incoming = Math.max(getCreateTime(), getUpdateTime());
        return incoming > 0 && persisted.getCreateTime() > incoming;
    }

    public History delete() {
        return deleteRelated(false);
    }

    public History deleteDisplayItem() {
        return deleteRelated(Setting.isGlobalHistoryEnabled());
    }

    private History deleteRelated(boolean global) {
        boolean deleted;
        String identity = HistoryDisplayPolicy.tmdbIdentity(this);
        if (global && identity.contains(":season:") && Setting.isHistoryAggregationEffective()) {
            String mediaType = identity.substring(0, identity.indexOf(':'));
            int seasonNumber = getTmdbSeasonNumber();
            Set<Integer> cids = seasonDeleteCids(
                    AppDatabase.get().getHistoryDao().findByTmdbIdentity(mediaType, getTmdbId()),
                    AppDatabase.get().getTmdbSeasonProgressDao().findAll(),
                    mediaType, getTmdbId(), seasonNumber, getCid());
            deleted = false;
            for (Integer cid : cids) {
                History target = copy();
                target.setCid(cid);
                deleted |= PlaybackProgressWriter.deleteFromUser(target).affected > 0;
            }
            if (deleted) notifyChanged();
            return this;
        }
        List<History> relatedItems = Collections.emptyList();
        if (!identity.isEmpty() && !identity.startsWith("source:") && Setting.isHistoryAggregationEffective()) {
            String mediaType = identity.substring(0, identity.indexOf(':'));
            relatedItems = global
                    ? AppDatabase.get().getHistoryDao().findByTmdbIdentity(mediaType, getTmdbId())
                    : AppDatabase.get().getHistoryDao().findByTmdbIdentity(getCid(), mediaType, getTmdbId());
            if (!relatedItems.isEmpty() && identity.contains(":season:")) {
                List<History> seasonItems = new ArrayList<>();
                for (History item : relatedItems) {
                    if (identity.equals(HistoryDisplayPolicy.tmdbIdentity(item))) seasonItems.add(item);
                }
                relatedItems = seasonItems;
            }
        }
        if (!relatedItems.isEmpty()) {
            deleted = false;
            for (History item : relatedItems) {
                deleted |= PlaybackProgressWriter.deleteFromUser(item).affected > 0;
            }
        } else {
            deleted = PlaybackProgressWriter.deleteFromUser(this).affected > 0;
        }
        if (deleted) notifyChanged();
        return this;
    }

    private static boolean mediaIdentityChanged(History before, History after) {
        if (before == null || after == null) return false;
        return before.getTmdbId() != after.getTmdbId()
                || !TmdbSeasonProgress.normalizeMediaType(before.getMediaType()).equals(
                TmdbSeasonProgress.normalizeMediaType(after.getMediaType()));
    }

    static boolean writeSurvivesDeletion(long updatedAt, long deletedAt) {
        return deletedAt <= 0 || updatedAt > deletedAt;
    }

    private long latestDeletion(List<PlaybackDeleteTombstone> tombstones, String historyKey) {
        String value = Objects.toString(historyKey, "");
        String[] parts = value.split(AppDatabase.SYMBOL);
        String siteKey = parts.length > 0 ? parts[0] : "";
        String vodId = parts.length > 1 ? parts[1] : "";
        return PlaybackDeleteTombstoneStore.latest(tombstones, "", getCid(), value, siteKey, vodId,
                getMediaType(), getTmdbId(), getTmdbSeasonNumber());
    }

    static Set<Integer> seasonDeleteCids(
            List<History> histories,
            List<TmdbSeasonProgress> progress,
            String mediaType,
            int tmdbId,
            int seasonNumber,
            int currentCid) {
        Set<Integer> result = new HashSet<>();
        if (currentCid >= 0) result.add(currentCid);
        String normalizedMediaType = TmdbSeasonProgress.normalizeMediaType(mediaType);
        if (histories != null) {
            for (History history : histories) {
                if (history != null && history.getTmdbId() == tmdbId
                        && normalizedMediaType.equals(TmdbSeasonProgress.normalizeMediaType(history.getMediaType()))) {
                    result.add(history.getCid());
                }
            }
        }
        if (progress != null) {
            for (TmdbSeasonProgress snapshot : progress) {
                if (snapshot != null && snapshot.tmdbId == tmdbId
                        && snapshot.seasonNumber == seasonNumber
                        && normalizedMediaType.equals(TmdbSeasonProgress.normalizeMediaType(snapshot.mediaType))) {
                    result.add(snapshot.cid);
                }
            }
        }
        return result;
    }

    private static void notifyChanged() {
        App.post(HISTORY_REFRESH, HISTORY_REFRESH_DEBOUNCE);
    }

    static boolean recommendationSignalsChanged(History before, History after) {
        if (after == null || TextUtils.isEmpty(after.getVodName())) return false;
        if (before == null) return true;
        return before.getCid() != after.getCid()
                || !Objects.equals(before.getKey(), after.getKey())
                || !Objects.equals(before.getVodName(), after.getVodName())
                || !Objects.equals(before.getTypeName(), after.getTypeName())
                || !Objects.equals(before.getArea(), after.getArea())
                || !Objects.equals(before.getActor(), after.getActor())
                || !Objects.equals(before.getDirector(), after.getDirector())
                || !Objects.equals(before.getYear(), after.getYear());
    }

    public History deleteAndSync() {
        return deleteDisplayItem();
    }

    public void findEpisode(List<Flag> flags) {
        if (flags.isEmpty()) return;
        setVodFlag(flags.get(0).getFlag());
        if (!flags.get(0).getEpisodes().isEmpty()) {
            Episode episode = flags.get(0).getEpisodes().get(0);
            setVodRemarks(episode.getName());
            setEpisodeUrl(episode.getUrl());
            setTmdbEpisodePosition(episode);
        }
        if (!canMergeByName()) return;
        for (History item : findByName(getVodName())) {
            if (getPosition() > 0) break;
            for (Flag flag : flags) {
                Episode episode = flag.find(item.getEpisode(), true);
                if (episode == null) continue;
                item.copyTo(this);
                setVodFlag(flag.getFlag());
                setPosition(item.getPosition());
                setVodRemarks(episode.getName());
                setEpisodeUrl(episode.getUrl());
                if (episode.getTmdbEpisode() != null) setTmdbEpisodePosition(episode);
                else {
                    setTmdbSeasonNumber(item.getTmdbSeasonNumber());
                    setTmdbEpisodeNumber(item.getTmdbEpisodeNumber());
                }
                break;
            }
        }
    }

    @Override
    public boolean equals(@Nullable Object obj) {
        if (this == obj) return true;
        if (!(obj instanceof History it)) return false;
        return Objects.equals(getDisplayIdentity(), it.getDisplayIdentity());
    }

    @Override
    public int hashCode() {
        return Objects.hash(getDisplayIdentity());
    }

    @NonNull
    @Override
    public String toString() {
        return App.gson().toJson(this);
    }

    @Override
    public boolean isSameItem(History other) {
        return equals(other);
    }

    public String getDisplayIdentity() {
        return TextUtils.isEmpty(displayIdentity) ? getKey() : displayIdentity;
    }

    public void setDisplayIdentity(String displayIdentity) {
        this.displayIdentity = displayIdentity;
    }

    @Override
    public boolean isSameContent(History other) {
        return other != null
                && Objects.equals(getVodName(), other.getVodName())
                && Objects.equals(getVodPic(), other.getVodPic())
                && Objects.equals(getWallPic(), other.getWallPic())
                && Objects.equals(getVodFlag(), other.getVodFlag())
                && Objects.equals(getVodRemarks(), other.getVodRemarks())
                && Objects.equals(getEpisodeUrl(), other.getEpisodeUrl())
                && getPosition() == other.getPosition()
                && getDuration() == other.getDuration()
                && getCreateTime() == other.getCreateTime();
    }
}
