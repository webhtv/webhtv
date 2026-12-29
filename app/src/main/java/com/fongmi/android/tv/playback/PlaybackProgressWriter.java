package com.fongmi.android.tv.playback;

import android.text.TextUtils;

import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.PlaybackDeleteTombstone;
import com.fongmi.android.tv.bean.TmdbSeasonProgress;
import com.fongmi.android.tv.db.AppDatabase;
import com.fongmi.android.tv.db.dao.HistoryDao;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.following.FollowingStore;
import com.fongmi.android.tv.setting.Setting;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class PlaybackProgressWriter {

    enum RemoteSeasonUpsertMode {
        SKIP,
        SNAPSHOT_ONLY,
        ROUTE_AND_SNAPSHOT
    }

    private PlaybackProgressWriter() {
    }

    // Temporary or unsaved VOD configs legitimately persist local History rows with cid 0.
    // Only a deliberate user deletion may target those rows; API and sync deletes still
    // require a stable, positive config mapping.
    static boolean canDeleteCid(int cid, boolean userInitiated) {
        return cid > 0 || (userInitiated && cid == 0);
    }

    static boolean requiresSourceIdentity(PlaybackProgressDeleteInput input) {
        return input != null && !input.isAllScope() && !input.isSiteScope() && !input.isSeasonScope();
    }

    /**
     * 本机自己调进来的写入：同步开关与「本机 API 修改」开关都只管远程设备，本机不拦。
     *
     * <p>时序：调用方（PlaybackProgressApi）先判来源是不是本机，是才走这三个，不先看开关。
     */
    public static PlaybackProgressApplyResult applyFromLocalOrigin(PlaybackProgressInput input) {
        return applyInternal(input, PlaybackDeleteTombstoneStore.snapshot(), false);
    }

    public static PlaybackProgressBatchResult applyFromLocalOrigin(List<PlaybackProgressInput> inputs) {
        return applyInternal(inputs, PlaybackDeleteTombstoneStore.snapshot(), false);
    }

    public static PlaybackProgressBatchResult deleteFromLocalOrigin(List<PlaybackProgressDeleteInput> inputs) {
        PlaybackProgressBatchResult batch = new PlaybackProgressBatchResult();
        if (inputs == null || inputs.isEmpty()) return batch;
        for (PlaybackProgressDeleteInput input : inputs) batch.add(deleteInternal(input, null, false, false));
        return batch;
    }

    public static PlaybackProgressApplyResult applyFromLocalApi(PlaybackProgressInput input) {
        if (!ViewingRecordSyncStore.isEnabled()) return PlaybackProgressApplyResult.failed(input, "观影记录同步未开启");
        if (!ViewingRecordSyncStore.isLocalWriteEnabled()) return PlaybackProgressApplyResult.failed(input, "本机 API 修改未开启");
        return applyInternal(input, PlaybackDeleteTombstoneStore.snapshot(), false);
    }

    public static PlaybackProgressBatchResult applyFromLocalApi(List<PlaybackProgressInput> inputs) {
        PlaybackProgressBatchResult batch = new PlaybackProgressBatchResult();
        if (!ViewingRecordSyncStore.isEnabled()) {
            batch.add(PlaybackProgressApplyResult.failed((PlaybackProgressInput) null, "观影记录同步未开启"));
            return batch;
        }
        if (!ViewingRecordSyncStore.isLocalWriteEnabled()) {
            batch.add(PlaybackProgressApplyResult.failed((PlaybackProgressInput) null, "本机 API 修改未开启"));
            return batch;
        }
        return applyInternal(inputs, PlaybackDeleteTombstoneStore.snapshot(), false);
    }

    public static PlaybackProgressBatchResult deleteFromLocalApi(List<PlaybackProgressDeleteInput> inputs) {
        PlaybackProgressBatchResult batch = new PlaybackProgressBatchResult();
        if (!ViewingRecordSyncStore.isEnabled()) {
            batch.add(PlaybackProgressApplyResult.failed((PlaybackProgressDeleteInput) null, "观影记录同步未开启"));
            return batch;
        }
        if (!ViewingRecordSyncStore.isLocalWriteEnabled()) {
            batch.add(PlaybackProgressApplyResult.failed((PlaybackProgressDeleteInput) null, "本机 API 修改未开启"));
            return batch;
        }
        if (inputs == null || inputs.isEmpty()) return batch;
        for (PlaybackProgressDeleteInput input : inputs) batch.add(deleteInternal(input, null, false, false));
        return batch;
    }

    /** Called by the history UI for a deliberate user deletion. */
    public static PlaybackProgressApplyResult deleteFromUser(History history) {
        if (history == null) return PlaybackProgressApplyResult.failed((PlaybackProgressDeleteInput) null, "记录不存在");
        return deleteInternal(createDeleteInput(history), null, false, true);
    }

    static PlaybackProgressDeleteInput createDeleteInput(History history) {
        PlaybackProgressDeleteInput input = new PlaybackProgressDeleteInput();
        if (history == null) return input;
        input.cid = history.getCid();
        input.historyKey = history.getKey();
        input.siteKey = history.getSiteKey();
        input.vodId = history.getVodId();
        input.episodeName = history.getVodRemarks();
        if (TmdbSeasonProgressStore.isEligible(history)) {
            input.scope = "season";
            input.mediaType = history.getMediaType();
            input.tmdbId = history.getTmdbId();
            input.seasonNumber = history.getTmdbSeasonNumber();
        }
        input.deletedAt = System.currentTimeMillis();
        return input.normalize();
    }

    /** Called by the history UI for a deliberate clear-all operation. */
    public static PlaybackProgressApplyResult deleteAllFromUser(int cid) {
        PlaybackProgressDeleteInput input = new PlaybackProgressDeleteInput();
        input.cid = cid;
        input.scope = "all";
        input.confirm = true;
        input.deletedAt = System.currentTimeMillis();
        return deleteInternal(input, null, false, true);
    }

    public static PlaybackProgressBatchResult applyFromRemoteSync(List<PlaybackProgressInput> inputs, RemoteSyncConfig config) {
        PlaybackProgressBatchResult batch = new PlaybackProgressBatchResult();
        if (!ViewingRecordSyncStore.isEnabled()) {
            batch.add(PlaybackProgressApplyResult.failed((PlaybackProgressInput) null, "观影记录同步未开启"));
            return batch;
        }
        List<PlaybackDeleteTombstone> tombstones = PlaybackDeleteTombstoneStore.snapshot();
        if (inputs != null) for (PlaybackProgressInput input : inputs) {
            input = input == null ? null : input.normalize();
            if (input == null) {
                batch.add(PlaybackProgressApplyResult.failed((PlaybackProgressInput) null, "请求体不能为空"));
            } else if (config != null && !config.matchesSite(input.siteKey)) {
                batch.add(PlaybackProgressApplyResult.skipped(input, input.targetHistoryKey(targetCid(input)), "站点不匹配", 0));
            } else if (!TextUtils.isEmpty(input.configKey) && targetCid(input) <= 0) {
                batch.add(PlaybackProgressApplyResult.skipped(input, input.historyKey, "接口不匹配", 0));
            } else {
                batch.add(applyInternal(input, tombstones, true));
            }
        }
        return batch;
    }

    /** Applies delete operations from a delete-aware remote response. */
    public static PlaybackProgressBatchResult deleteFromRemoteSync(List<PlaybackProgressDeleteInput> inputs, RemoteSyncConfig config) {
        PlaybackProgressBatchResult batch = new PlaybackProgressBatchResult();
        if (!ViewingRecordSyncStore.isEnabled()) {
            batch.add(PlaybackProgressApplyResult.failed((PlaybackProgressDeleteInput) null, "观影记录同步未开启"));
            return batch;
        }
        if (inputs != null) for (PlaybackProgressDeleteInput input : inputs) {
            batch.add(deleteInternal(input, config, true, false));
        }
        return batch;
    }

    private static PlaybackProgressBatchResult applyInternal(List<PlaybackProgressInput> inputs,
                                                              List<PlaybackDeleteTombstone> tombstones,
                                                              boolean remote) {
        PlaybackProgressBatchResult batch = new PlaybackProgressBatchResult();
        if (inputs == null || inputs.isEmpty()) return batch;
        for (PlaybackProgressInput input : inputs) batch.add(applyInternal(input, tombstones, remote));
        return batch;
    }

    private static PlaybackProgressApplyResult applyInternal(PlaybackProgressInput input,
                                                             List<PlaybackDeleteTombstone> tombstones,
                                                             boolean remote) {
        History appliedHistory;
        PlaybackProgressApplyResult result;
        synchronized (PlaybackProgressWriter.class) {
            if (Setting.isIncognito()) return PlaybackProgressApplyResult.failed(input, "隐身模式不允许写入");
            if (input == null) return PlaybackProgressApplyResult.failed((PlaybackProgressInput) null, "请求体不能为空");
            input.normalize();
            int cid = targetCid(input);
            if (cid <= 0) return PlaybackProgressApplyResult.skipped(input, input.historyKey, "接口不匹配", 0);
            long remoteUpdatedAt = input.updatedAt;
            long deletedAt = PlaybackDeleteTombstoneStore.latest(tombstones, input.configKey, cid,
                    input.historyKey, input.siteKey, input.vodId,
                    input.mediaType, input.tmdbId, input.seasonNumber);
            if (remote) {
                // The caller's snapshot may have been taken just before a local delete.
                // Re-read while holding the writer lock so an in-flight tombstone wins.
                deletedAt = Math.max(deletedAt, PlaybackDeleteTombstoneStore.latest(
                        PlaybackDeleteTombstoneStore.snapshot(), input.configKey, cid,
                        input.historyKey, input.siteKey, input.vodId,
                        input.mediaType, input.tmdbId, input.seasonNumber));
            }
            if (remote && remoteUpdatedAt <= 0 && deletedAt > 0) {
                return PlaybackProgressApplyResult.skipped(input, input.historyKey, "记录已删除且远端缺少更新时间", deletedAt);
            }
            String error = input.validate(!remote || deletedAt <= 0);
            if (!TextUtils.isEmpty(error)) return PlaybackProgressApplyResult.failed(input, error);
            if (input.updatedAt <= 0) input.updatedAt = System.currentTimeMillis();
            if (deletedAt > 0 && input.updatedAt <= deletedAt) {
                return PlaybackProgressApplyResult.skipped(input, input.historyKey, "记录已被删除", deletedAt);
            }
            String requestedKey = input.targetHistoryKey(cid);
            synchronized (TmdbSeasonProgressStore.class) {
                History local = findLocal(cid, input, requestedKey);
                TmdbSeasonProgress targetSnapshot = remote && input.hasTmdbEpisodeIdentity()
                        ? TmdbSeasonProgressStore.find(cid, input.mediaType, input.tmdbId, input.seasonNumber)
                        : null;
                RemoteSeasonUpsertMode seasonMode = remote && input.hasTmdbEpisodeIdentity()
                        ? planRemoteSeasonUpsert(input, local, targetSnapshot)
                        : null;
                if (seasonMode == RemoteSeasonUpsertMode.SKIP) {
                    long freshAt = targetSnapshot == null
                            ? local == null ? 0 : local.getCreateTime()
                            : targetSnapshot.updatedAt;
                    return PlaybackProgressApplyResult.skipped(input,
                            local == null ? requestedKey : local.getKey(), "stale season progress", freshAt);
                }
                if (seasonMode == null && local != null && input.updatedAt <= local.getCreateTime()) {
                    return PlaybackProgressApplyResult.skipped(input, local.getKey(), "远端记录不新于本地", local.getCreateTime());
                }
                // Keep an existing local key when matching a legacy/base history key. This
                // avoids creating a duplicate `site@@@vod@@@cid` row solely because the
                // remote payload carries a portable cid-qualified key.
                String key = local == null ? requestedKey : local.getKey();
                History history = local == null ? new History() : local.copy();
                boolean sameEpisode = isSameEpisode(local, input);
                history.setKey(key);
                history.setCid(cid);
                history.setVodName(History.preferStableVodName(local == null ? "" : local.getVodName(), input.vodName));
                // 播放进度仍会带着内存里的空封面/占位图持续回写；这里保留库中已有的
                // 详情页海报或真实截图，避免每次进度更新都把海报冲掉。
                if (local != null && History.isMissingArtwork(input.vodPic)
                        && !History.isMissingArtwork(local.getVodPic())) {
                    history.setVodPic(local.getVodPic());
                } else {
                    history.setVodPic(input.vodPic);
                }
                history.setVodFlag(input.flag);
                applySourceBindingKey(history, input);
                history.setVodRemarks(input.episodeName);
                history.setEpisodeUrl(resolveEpisodeUrl(local, input, sameEpisode));
                applyEpisodePosition(history, local, input, sameEpisode);
                history.setPosition(input.positionMs);
                history.setDuration(input.durationMs);
                applySpeed(history, input.speed, input.speedOverride);
                history.setCreateTime(input.updatedAt);
                boolean snapshotOnly = seasonMode == RemoteSeasonUpsertMode.SNAPSHOT_ONLY;
                TmdbSeasonProgressStore.runInTransaction(() -> {
                    if (!snapshotOnly) {
                        if (hasMediaIdentityChanged(local, history)) {
                            AppDatabase.get().getTmdbSeasonProgressDao().deleteBySource(cid, history.getKey());
                        }
                        AppDatabase.get().getHistoryDao().insertOrUpdatePreservingLock(history);
                    }
                    TmdbSeasonProgressStore.write(history);
                    return null;
                });
                appliedHistory = history;
                result = local == null
                        ? PlaybackProgressApplyResult.created(input, history.getKey())
                        : PlaybackProgressApplyResult.updated(input, history.getKey());
            }
        }
        FollowingStore.project(appliedHistory);
        RefreshEvent.history();
        return result;
    }

    /**
     * 写入季集位置。入参没有 TMDB 季集身份时不把已确认的季号抹成 0（FollowingDao 按季号精确匹配，
     * 归零会让追更的 watchedEpisode 永远停住）：集号可解析时沿用本地已确认季号，其次入参季号；
     * 集号也解析不出时才保持原有清除语义。
     */
    static void applyEpisodePosition(History history, History local, PlaybackProgressInput input, boolean sameEpisode) {
        if (input.hasTmdbEpisodeIdentity()) {
            history.setTmdbId(input.tmdbId);
            history.setMediaType(input.mediaType);
            history.setTmdbEpisodePosition(input.seasonNumber, input.episodeNumber);
            return;
        }
        if (sameEpisode) return;
        if (input.episodeNumber <= 0) {
            history.setTmdbEpisodePosition(null);
            return;
        }
        boolean localSeasonConfirmed = local != null && (local.getTmdbSeasonNumber() > 0
                || local.getTmdbSeasonNumber() == 0 && local.getTmdbEpisodeNumber() > 0);
        int season = localSeasonConfirmed ? local.getTmdbSeasonNumber() : input.seasonNumber;
        history.setTmdbEpisodePosition(season, input.episodeNumber);
    }

    static boolean hasMediaIdentityChanged(History before, History after) {
        if (before == null || after == null) return false;
        return before.getTmdbId() != after.getTmdbId()
                || !TmdbSeasonProgress.normalizeMediaType(before.getMediaType()).equals(
                TmdbSeasonProgress.normalizeMediaType(after.getMediaType()));
    }

    static RemoteSeasonUpsertMode planRemoteSeasonUpsert(
            PlaybackProgressInput input, History local, TmdbSeasonProgress targetSnapshot) {
        if (input == null || !input.hasTmdbEpisodeIdentity()) return RemoteSeasonUpsertMode.ROUTE_AND_SNAPSHOT;
        if (targetSnapshot != null && input.updatedAt <= targetSnapshot.updatedAt) {
            return RemoteSeasonUpsertMode.SKIP;
        }
        boolean localIsSameMedia = local != null
                && local.getTmdbId() == input.tmdbId
                && TmdbSeasonProgress.normalizeMediaType(local.getMediaType()).equals(
                TmdbSeasonProgress.normalizeMediaType(input.mediaType));
        boolean localIsTarget = localIsSameMedia && local.getTmdbSeasonNumber() == input.seasonNumber;
        if (localIsTarget && input.updatedAt <= local.getCreateTime()) return RemoteSeasonUpsertMode.SKIP;
        if (local != null && !localIsSameMedia && input.updatedAt <= local.getCreateTime()) {
            return RemoteSeasonUpsertMode.SKIP;
        }
        if (localIsSameMedia && !localIsTarget && input.updatedAt <= local.getCreateTime()) {
            return RemoteSeasonUpsertMode.SNAPSHOT_ONLY;
        }
        return RemoteSeasonUpsertMode.ROUTE_AND_SNAPSHOT;
    }

    static boolean isSameEpisode(History local, PlaybackProgressInput input) {
        if (local == null || input == null) return false;
        return Episode.create(input.episodeName, input.episodeUrl).matchesPlayback(local.getEpisode());
    }

    /**
     * 决定这次写入要把 {@code episodeUrl} 落成什么。
     *
     * <p>为什么不能无条件写入入参：只读 API（{@code apiSafe()}）**故意不输出**
     * {@code episodeUrl}（那是带时效签名的播放地址），只输出它的指纹 {@code episodeId}。
     * 对端把刚读到的记录原样回推时就没有 {@code episodeUrl}，无条件写入会把本地那条
     * 历史已落库的播放地址抹成空串——而地址是「从历史继续播放」定位集条目的依据
     * （{@code History.getEpisode()}），抹掉后用户从历史点进去会定位不到那一集。
     *
     * <p>但也不能一律保留本地地址：对端推来的可能是**另一集**，那时留着旧地址会把
     * 上一集的地址挂到新集的进度上。所以只在能证明「同一集」时才保留：
     * 既有的 {@code sameEpisode} 容错语义，或集指纹相等
     * （非 TMDB 内容没有季集号，指纹是唯一的集身份）。
     *
     * <p>抽成静态纯函数是为了让"保留/清空"这个决策本身可被单测直接锁定——
     * 只测 {@link #sameEpisodeFingerprint} 无法阻止调用点退回无条件写入。
     */
    static String resolveEpisodeUrl(History local, PlaybackProgressInput input, boolean sameEpisode) {
        if (input == null || TextUtils.isEmpty(input.episodeUrl)) {
            if (local == null || sameEpisode || sameEpisodeFingerprint(local, input)) {
                return local == null ? "" : local.getEpisodeUrl();
            }
            return "";
        }
        return input.episodeUrl;
    }

    /**
     * 入参与本地历史是否指向**同一集**，用集指纹（{@code episodeUrl} 的 SHA-256）判定。
     *
     * <p>为什么需要它：{@link #isSameEpisode} 依赖集名或地址匹配，而只读 API
     * （{@code apiSafe()}）故意不输出 {@code episodeUrl}，对端回推时往往只有一个
     * 指纹 {@code episodeId}。没有季集号的内容（非 TMDB）就只有指纹能证明"这是同一集"，
     * 否则会误判成换集、把本地已落库的播放地址抹掉。
     *
     * <p>只在**双方都有**指纹且相等时才为真：单侧有指纹无法证明同一集
     * （对端可能是另一条线路的同名集），此时宁可保守地按换集处理。
     */
    static boolean sameEpisodeFingerprint(History local, PlaybackProgressInput input) {
        if (local == null || input == null) return false;
        String localId = PlaybackRecord.episodeId(local.getEpisodeUrl());
        String inputId = input.episodeId;
        return !TextUtils.isEmpty(localId) && !TextUtils.isEmpty(inputId) && localId.equals(inputId);
    }

    static void applySpeed(History history, float speed, Boolean speedOverride) {
        if (history == null) return;
        float value = speed <= 0 ? 1f : speed;
        if (speedOverride == null) {
            history.setSpeed(value);
        } else if (speedOverride) {
            history.setUserSpeed(value);
        } else {
            history.setSpeed(1f);
            history.setSpeedOverride(false);
        }
    }

    static void applySourceBindingKey(History history, PlaybackProgressInput input) {
        if (history == null || input == null) return;
        history.setSourceBindingKey(input.sourceBindingKey);
    }

    private record DeleteOutcome(PlaybackProgressApplyResult result, boolean notifyRefresh, boolean notifyDeleted, int cid) {
        static DeleteOutcome plain(PlaybackProgressApplyResult result) {
            return new DeleteOutcome(result, false, false, 0);
        }
    }

    static PlaybackProgressApplyResult deleteInternal(
            PlaybackProgressDeleteInput input,
            RemoteSyncConfig filter,
            boolean remote,
            boolean userInitiated) {
        DeleteOutcome outcome;
        synchronized (PlaybackProgressWriter.class) {
            if (!userInitiated && Setting.isIncognito()) {
                return PlaybackProgressApplyResult.failed(input, "隐身模式不允许清理");
            }
            if (input == null) return PlaybackProgressApplyResult.failed((PlaybackProgressDeleteInput) null, "请求体不能为空");
            input.normalize();
            if (input.hasMalformedSeasonScope()) {
                return PlaybackProgressApplyResult.failed(input, "季度删除缺少有效的 TMDB 电视剧季度身份");
            }
            if (!matchesFilter(input, filter)) return PlaybackProgressApplyResult.skipped(input, input.historyKey, "站点不匹配");
            int cid = targetCid(input, userInitiated);
            if (!canDeleteCid(cid, userInitiated)) return PlaybackProgressApplyResult.skipped(input, input.historyKey, "接口不匹配");
            if (remote && input.deletedAt <= 0) return PlaybackProgressApplyResult.failed(input, "远端删除记录缺少deletedAt");
            if (!remote && input.isAllScope() && !input.confirm) return PlaybackProgressApplyResult.failed(input, "全量清理需要confirm=true");
            if (input.isSiteScope() && TextUtils.isEmpty(input.siteKey)) return PlaybackProgressApplyResult.failed(input, "按站点清理需要siteKey");
            if (requiresSourceIdentity(input) && TextUtils.isEmpty(input.historyKey)
                    && (TextUtils.isEmpty(input.siteKey) || TextUtils.isEmpty(input.vodId))) {
                return PlaybackProgressApplyResult.failed(input, "historyKey、siteKey+vodId或siteKey不能为空");
            }
            outcome = TmdbSeasonProgressStore.runInTransaction(
                    () -> deleteInternalTransaction(input, filter, remote, userInitiated));
        }
        if (outcome.notifyRefresh) RefreshEvent.history();
        if (outcome.notifyDeleted) PlaybackEventCollector.get().onHistoryDeleted(input, outcome.cid);
        return outcome.result;
    }

    private static DeleteOutcome deleteInternalTransaction(
            PlaybackProgressDeleteInput input,
            RemoteSyncConfig filter,
            boolean remote,
            boolean userInitiated) {
        if (!userInitiated && Setting.isIncognito()) return DeleteOutcome.plain(PlaybackProgressApplyResult.failed(input, "隐身模式不允许清理"));
        if (input == null) return DeleteOutcome.plain(PlaybackProgressApplyResult.failed((PlaybackProgressDeleteInput) null, "请求体不能为空"));
        input.normalize();
        if (input.hasMalformedSeasonScope()) {
            return DeleteOutcome.plain(PlaybackProgressApplyResult.failed(input, "季度删除缺少有效的 TMDB 电视剧季度身份"));
        }
        if (!matchesFilter(input, filter)) return DeleteOutcome.plain(PlaybackProgressApplyResult.skipped(input, input.historyKey, "站点不匹配"));
        int cid = targetCid(input, userInitiated);
        if (!canDeleteCid(cid, userInitiated)) return DeleteOutcome.plain(PlaybackProgressApplyResult.skipped(input, input.historyKey, "接口不匹配"));
        if (remote && input.deletedAt <= 0) return DeleteOutcome.plain(PlaybackProgressApplyResult.failed(input, "远端删除记录缺少deletedAt"));
        if (!remote && input.isAllScope() && !input.confirm) return DeleteOutcome.plain(PlaybackProgressApplyResult.failed(input, "全量清理需要confirm=true"));
        if (input.isSiteScope() && TextUtils.isEmpty(input.siteKey)) return DeleteOutcome.plain(PlaybackProgressApplyResult.failed(input, "按站点清理需要siteKey"));
        if (requiresSourceIdentity(input) && TextUtils.isEmpty(input.historyKey)
                && (TextUtils.isEmpty(input.siteKey) || TextUtils.isEmpty(input.vodId))) {
            return DeleteOutcome.plain(PlaybackProgressApplyResult.failed(input, "historyKey、siteKey+vodId或siteKey不能为空"));
        }
        if (input.deletedAt <= 0) input.deletedAt = System.currentTimeMillis();

        // Persist the marker before touching History. If a playback write races this
        // deletion, the marker makes the stale write lose deterministically.
        PlaybackDeleteTombstoneStore.record(input, cid, filter);
        if (input.isSeasonScope()) {
            if (remote) {
                long cutoff = Math.max(input.deletedAt, PlaybackDeleteTombstoneStore.latest(
                        PlaybackDeleteTombstoneStore.snapshot(), input.configKey, cid,
                        input.historyKey, input.siteKey, input.vodId,
                        input.mediaType, input.tmdbId, input.seasonNumber));
                List<History> histories = AppDatabase.get().getHistoryDao()
                        .findByTmdbIdentity(cid, input.mediaType, input.tmdbId);
                List<TmdbSeasonProgress> snapshots = AppDatabase.get().getTmdbSeasonProgressDao()
                        .findByMedia(cid, input.mediaType, input.tmdbId);
                if (filter != null) {
                    snapshots = snapshotsForRoutes(snapshots, histories, filter);
                    histories.removeIf(item -> !filter.matchesSite(item.getSiteKey()));
                }
                if (hasNewerSeasonState(histories, snapshots, input.seasonNumber, cutoff)) {
                    return DeleteOutcome.plain(PlaybackProgressApplyResult.skipped(
                            input, resultKey(input), "本地季度进度更新于删除事件"));
                }
            }
            int affected = deleteSeason(cid, input, filter);
            PlaybackProgressApplyResult result = affected > 0
                    ? PlaybackProgressApplyResult.deleted(input, resultKey(input), affected)
                    : PlaybackProgressApplyResult.skipped(input, resultKey(input), "本地记录不存在");
            return new DeleteOutcome(result, affected > 0 && !userInitiated, userInitiated, cid);
        }
        List<PlaybackDeleteTombstone> tombstones = PlaybackDeleteTombstoneStore.snapshot();
        HistoryDao dao = AppDatabase.get().getHistoryDao();
        List<History> candidates = candidates(dao, cid, input);
        Map<String, History> progressToReconcile = new LinkedHashMap<>();
        int affected = 0;
        int newer = 0;
        long deletedAt = input.deletedAt;
        for (History history : candidates) {
            if (filter != null && !filter.matchesSite(history.getSiteKey())) continue;
            long cutoff = Math.max(deletedAt, PlaybackDeleteTombstoneStore.latest(tombstones, input.configKey, cid,
                    history.getKey(), history.getSiteKey(), history.getVodId()));
            if (remote && history.getCreateTime() > cutoff) {
                newer++;
                continue;
            }
            List<TmdbSeasonProgress> sourceSnapshots = AppDatabase.get().getTmdbSeasonProgressDao()
                    .findBySource(cid, history.getMediaType(), history.getTmdbId(), history.getKey());
            if (remote && sourceSnapshots.stream().anyMatch(snapshot -> snapshot.updatedAt > cutoff)) {
                newer++;
                continue;
            }
            AppDatabase.get().getTmdbSeasonProgressDao().deleteBySource(cid, history.getKey());
            int count = dao.delete(cid, history.getKey());
            if (count <= 0) continue;
            // 历史记录删除后它的兜底截图也不再被引用，随记录一起删除，避免长期占用应用私有目录。
            com.fongmi.android.tv.player.PlaybackFrameSnapshot.delete(history.getVodPic());
            AppDatabase.get().getTrackDao().delete(history.getKey());
            if (TmdbSeasonProgressStore.isEligible(history)) {
                String identity = history.getCid() + ":" + history.getMediaType() + ":"
                        + history.getTmdbId() + ":" + history.getTmdbSeasonNumber();
                progressToReconcile.put(identity, history);
            }
            affected += count;
        }
        for (History history : progressToReconcile.values()) {
            TmdbSeasonProgressStore.reconcile(history.getCid(), history.getMediaType(),
                    history.getTmdbId(), history.getTmdbSeasonNumber());
        }
        if (input.isAllScope() && filter == null) {
            affected += remote
                    ? AppDatabase.get().getTmdbSeasonProgressDao().deleteByCidBeforeOrAt(cid, input.deletedAt)
                    : AppDatabase.get().getTmdbSeasonProgressDao().deleteByCid(cid);
        }

        // The history screens update their adapters themselves; avoid a second refresh
        // event while a user deletion is being animated. API/remote callers still need
        // to notify other history consumers after the transaction commits.
        PlaybackProgressApplyResult result = affected > 0
                ? PlaybackProgressApplyResult.deleted(input, resultKey(input), affected)
                : newer > 0
                        ? PlaybackProgressApplyResult.skipped(input, resultKey(input), "本地记录更新于删除事件")
                        : PlaybackProgressApplyResult.skipped(input, resultKey(input), "本地记录不存在");
        return new DeleteOutcome(result, affected > 0 && !userInitiated, userInitiated, cid);
    }

    static boolean shouldRestoreAnotherSeason(PlaybackProgressDeleteInput input) {
        return input != null && input.isSeasonScope();
    }

    static boolean hasNewerSeasonState(List<History> histories,
                                       List<TmdbSeasonProgress> snapshots,
                                       int seasonNumber,
                                       long cutoff) {
        if (snapshots != null) {
            for (TmdbSeasonProgress snapshot : snapshots) {
                if (snapshot != null && snapshot.seasonNumber == seasonNumber
                        && snapshot.updatedAt > cutoff) return true;
            }
        }
        if (histories != null) {
            for (History history : histories) {
                if (history != null && history.getTmdbSeasonNumber() == seasonNumber
                        && history.getTmdbEpisodeNumber() > 0
                        && history.getCreateTime() > cutoff) return true;
            }
        }
        return false;
    }

    static List<TmdbSeasonProgress> snapshotsForRoutes(
            List<TmdbSeasonProgress> snapshots, List<History> histories, RemoteSyncConfig filter) {
        if (snapshots == null || snapshots.isEmpty() || filter == null) return snapshots == null ? List.of() : snapshots;
        Map<String, History> routes = new LinkedHashMap<>();
        if (histories != null) for (History history : histories) {
            if (history != null) routes.put(history.getKey(), history);
        }
        List<TmdbSeasonProgress> result = new ArrayList<>();
        for (TmdbSeasonProgress snapshot : snapshots) {
            History route = snapshot == null ? null : routes.get(snapshot.sourceHistoryKey);
            if (route != null && filter.matchesSite(route.getSiteKey())) result.add(snapshot);
        }
        return result;
    }

    private static int deleteSeason(int cid, PlaybackProgressDeleteInput input, RemoteSyncConfig filter) {
        return TmdbSeasonProgressStore.runInTransaction(() -> {
            String mediaType = input.mediaType;
            List<History> histories = AppDatabase.get().getHistoryDao()
                    .findByTmdbIdentity(cid, mediaType, input.tmdbId);
            List<com.fongmi.android.tv.bean.TmdbSeasonProgress> snapshots = AppDatabase.get()
                    .getTmdbSeasonProgressDao().findByMedia(cid, mediaType, input.tmdbId);
            if (filter != null) {
                snapshots = snapshotsForRoutes(snapshots, histories, filter);
                histories.removeIf(item -> !filter.matchesSite(item.getSiteKey()));
            }
            TmdbSeasonDeletePlanner.Plan plan = TmdbSeasonDeletePlanner.plan(
                    histories, snapshots, cid, mediaType, input.tmdbId, input.seasonNumber);
            boolean deleteSnapshot = filter == null;
            if (!deleteSnapshot) for (TmdbSeasonProgress snapshot : snapshots) {
                if (snapshot.seasonNumber == input.seasonNumber) {
                    deleteSnapshot = true;
                    break;
                }
            }
            int affected = deleteSnapshot ? AppDatabase.get().getTmdbSeasonProgressDao().delete(
                    cid, mediaType, input.tmdbId, input.seasonNumber) : 0;
            for (Map.Entry<String, com.fongmi.android.tv.bean.TmdbSeasonProgress> entry
                    : plan.restoreRoutes().entrySet()) {
                History route = AppDatabase.get().getHistoryDao().find(cid, entry.getKey());
                if (route == null) continue;
                TmdbSeasonProgressStore.apply(route, entry.getValue());
                AppDatabase.get().getHistoryDao().insertOrUpdatePreservingLock(route);
                affected++;
            }
            for (String key : plan.deleteRouteKeys()) {
                History route = AppDatabase.get().getHistoryDao().find(cid, key);
                int count = AppDatabase.get().getHistoryDao().delete(cid, key);
                if (count > 0) {
                    if (route != null) com.fongmi.android.tv.player.PlaybackFrameSnapshot.delete(route.getVodPic());
                    AppDatabase.get().getTrackDao().delete(key);
                }
                affected += count;
            }
            return affected;
        });
    }

    private static List<History> candidates(HistoryDao dao, int cid, PlaybackProgressDeleteInput input) {
        Map<String, History> result = new LinkedHashMap<>();
        if (!TextUtils.isEmpty(input.historyKey)) {
            History exact = dao.find(cid, input.historyKey);
            if (exact != null) result.put(exact.getKey(), exact);
            // A history key from another device normally contains a different cid suffix.
            if (result.isEmpty() && !TextUtils.isEmpty(input.siteKey) && !TextUtils.isEmpty(input.vodId)) addByItem(dao, cid, input, result);
        } else if (!TextUtils.isEmpty(input.siteKey) && !TextUtils.isEmpty(input.vodId)) {
            addByItem(dao, cid, input, result);
        } else {
            for (History history : dao.findAll(cid)) result.put(history.getKey(), history);
        }
        if (input.isSiteScope() && !TextUtils.isEmpty(input.siteKey)) {
            result.entrySet().removeIf(entry -> !TextUtils.equals(RemoteSyncConfig.normalize(entry.getValue().getSiteKey()), RemoteSyncConfig.normalize(input.siteKey)));
        }
        if (!input.isAllScope() && !input.isSiteScope() && TextUtils.isEmpty(input.historyKey)
                && (TextUtils.isEmpty(input.siteKey) || TextUtils.isEmpty(input.vodId))) result.clear();
        return new ArrayList<>(result.values());
    }

    private static void addByItem(HistoryDao dao, int cid, PlaybackProgressDeleteInput input, Map<String, History> result) {
        String baseKey = input.siteKey + AppDatabase.SYMBOL + input.vodId;
        History base = dao.find(cid, baseKey);
        if (base != null) result.put(base.getKey(), base);
        for (History item : dao.findByKeyPrefix(cid, baseKey + AppDatabase.SYMBOL)) result.put(item.getKey(), item);
    }

    private static boolean matchesFilter(PlaybackProgressDeleteInput input, RemoteSyncConfig filter) {
        if (filter == null || filter.siteKeys == null || filter.siteKeys.isEmpty()) return true;
        if (input.isAllScope() || input.isSeasonScope()) return true;
        return !TextUtils.isEmpty(input.siteKey) && filter.matchesSite(input.siteKey);
    }

    private static String resultKey(PlaybackProgressDeleteInput input) {
        if (!TextUtils.isEmpty(input.historyKey)) return input.historyKey;
        if (!TextUtils.isEmpty(input.siteKey) && !TextUtils.isEmpty(input.vodId)) return input.siteKey + AppDatabase.SYMBOL + input.vodId;
        return "";
    }

    private static History findLocal(int cid, PlaybackProgressInput input, String key) {
        History exact = AppDatabase.get().getHistoryDao().find(cid, key);
        if (exact != null) return exact;
        String baseKey = input.siteKey + AppDatabase.SYMBOL + input.vodId;
        History base = AppDatabase.get().getHistoryDao().find(cid, baseKey);
        if (base != null) return base;
        List<History> items = AppDatabase.get().getHistoryDao().findByKeyPrefix(cid, baseKey + AppDatabase.SYMBOL);
        if (items.isEmpty()) return null;
        return bestEpisodeMatch(items, input);
    }

    private static History bestEpisodeMatch(List<History> items, PlaybackProgressInput input) {
        for (History item : items) if (!TextUtils.isEmpty(input.episodeUrl) && TextUtils.equals(input.episodeUrl, item.getEpisodeUrl())) return item;
        for (History item : items) if (!TextUtils.isEmpty(input.flag) && TextUtils.equals(input.flag, item.getVodFlag()) && TextUtils.equals(input.episodeName, item.getVodRemarks())) return item;
        for (History item : items) if (TextUtils.equals(input.episodeName, item.getVodRemarks())) return item;
        return items.get(0);
    }

    private static int targetCid(PlaybackProgressInput input) {
        int cid = PlaybackConfigIdentity.cidForKey(input.configKey);
        if (cid > 0) return cid;
        if (!TextUtils.isEmpty(input.configKey)) return 0;
        return input.cid > 0 ? input.cid : VodConfig.getCid();
    }

    static int targetCid(PlaybackProgressDeleteInput input, boolean userInitiated) {
        return userInitiated ? input.cid : targetCid(input);
    }

    private static int targetCid(PlaybackProgressDeleteInput input) {
        int cid = PlaybackConfigIdentity.cidForKey(input.configKey);
        if (cid > 0) return cid;
        if (!TextUtils.isEmpty(input.configKey)) return 0;
        if (input.cid > 0) return input.cid;
        try {
            int index = input.historyKey.lastIndexOf(AppDatabase.SYMBOL);
            if (index >= 0) return Integer.parseInt(input.historyKey.substring(index + AppDatabase.SYMBOL.length()));
        } catch (Exception ignored) {
        }
        return VodConfig.getCid();
    }
}
