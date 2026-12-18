package com.fongmi.android.tv.model;

import androidx.arch.core.executor.ArchTaskExecutor;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.Constant;
import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.exception.ExtractException;
import com.fongmi.android.tv.playback.PlaybackResult;
import com.fongmi.android.tv.playback.vod.VodPlayRequest;
import com.fongmi.android.tv.playback.vod.VodPlaybackController;
import com.fongmi.android.tv.player.karaoke.KaraokeResult;
import com.fongmi.android.tv.player.Source;
import com.fongmi.android.tv.player.extractor.Thunder;
import com.fongmi.android.tv.setting.PlayerSetting;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.setting.SiteBlockSetting;
import com.fongmi.android.tv.setting.SiteHealthStore;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.Task;
import com.google.common.util.concurrent.FluentFuture;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.common.util.concurrent.MoreExecutors;

import java.util.EnumMap;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

public class SiteViewModel extends ViewModel {

    private final MutableLiveData<Result> result;
    private final MutableLiveData<Result> player;
    private final MutableLiveData<Result> search;
    private final MutableLiveData<SearchProgress> searchProgress;
    private final MutableLiveData<Result> action;

    private final Map<TaskType, ListenableFuture<?>> futures;
    private final Map<TaskType, AtomicInteger> taskIds;
    private final List<Future<?>> searchFuture;
    private final ListeningExecutorService playerExecutor;
    private final ListeningExecutorService isolatedPlayerExecutor;
    private final VodPlaybackController playback = new VodPlaybackController();
    private Thunder.Request pendingSource;
    private Result torrentSource;
    private final AtomicInteger searchEpoch;
    private final Object searchLock;
    private final Object isolatedPlayerLock;
    private final AtomicInteger isolatedPlayerId;
    private ListeningExecutorService searchExecutor;
    private ListenableFuture<Result> isolatedPlayerFuture;
    private final Executor callbackExecutor;
    private final HomeLoader homeLoader;
    private final Consumer<String> errorNotifier;
    private boolean loadingHome;
    private KaraokeResult karaokeResult;
    private int karaokeResultAction;
    /**
     * onCleared() 会用 shutdownNow() 终止两个串行执行器。此后任何 submit 都会抛
     * RejectedExecutionException，并顺着宿主（播放页、阅读器）的调用栈冒出去打崩 App。
     * 清理后的提交一律降级为「本次请求作废」：调用方拿到取消结果或直接不发请求，
     * 宿主不再需要为 ViewModel 的生命周期兜异常。
     */
    private volatile boolean cleared;

    interface HomeLoader {
        Result load(Site site) throws Exception;
    }

    public SiteViewModel() {
        this(App::post, SiteApi::homeContent, Notify::show);
    }

    SiteViewModel(Executor callbackExecutor, HomeLoader homeLoader, Consumer<String> errorNotifier) {
        result = new MutableLiveData<>();
        player = new MutableLiveData<>();
        search = new MutableLiveData<>();
        searchProgress = new MutableLiveData<>();
        action = new MutableLiveData<>();
        searchEpoch = new AtomicInteger(0);
        searchFuture = new CopyOnWriteArrayList<>();
        searchLock = new Object();
        this.callbackExecutor = Objects.requireNonNull(callbackExecutor);
        this.homeLoader = Objects.requireNonNull(homeLoader);
        this.errorNotifier = Objects.requireNonNull(errorNotifier);
        // Player spiders can share a loopback proxy and may ignore interruption.
        // Keep resolutions serial so a canceled source fully exits before the next starts.
        playerExecutor = MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor());
        // The queue resolver must not share the foreground PLAYER slot: a late next-item
        // result must never replace or cancel the item the user explicitly selected.
        isolatedPlayerExecutor = MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor());
        isolatedPlayerLock = new Object();
        isolatedPlayerId = new AtomicInteger(0);
        futures = new EnumMap<>(TaskType.class);
        taskIds = new EnumMap<>(TaskType.class);
        for (TaskType type : TaskType.values()) taskIds.put(type, new AtomicInteger(0));
    }

    public LiveData<Result> getResult() {
        return result;
    }

    public LiveData<Result> getPlayer() {
        return player;
    }

    public LiveData<Result> getSearch() {
        return search;
    }

    public LiveData<SearchProgress> getSearchProgress() {
        return searchProgress;
    }

    public LiveData<Result> getAction() {
        return action;
    }

    public KaraokeResult getKaraokeResult() {
        return karaokeResult;
    }

    public int getKaraokeResultAction() {
        return karaokeResultAction;
    }

    public void setKaraokeResult(KaraokeResult result, int action) {
        karaokeResult = result;
        karaokeResultAction = action;
    }

    public void clearKaraokeResult() {
        karaokeResult = null;
        karaokeResultAction = 0;
    }

    public SiteViewModel init() {
        search.setValue(null);
        searchProgress.setValue(null);
        cancelDetailContent();
        result.setValue(null);
        cancelPlayerContent();
        action.setValue(null);
        return this;
    }

    public void homeContent() {
        loadingHome = true;
        loadHomeContent(VodConfig.get().getHome(), false);
    }

    public void refreshHomeContent(Site site) {
        if (site != null && !site.isEmpty()) loadHomeContent(site, true);
    }

    private void loadHomeContent(Site site, boolean notifyCategories) {
        if (cleared) return;
        AtomicInteger taskId = Objects.requireNonNull(taskIds.get(TaskType.RESULT));
        int currentId = taskId.incrementAndGet();
        ListenableFuture<?> old = futures.get(TaskType.RESULT);
        if (old != null) old.cancel(true);
        String siteKey = site == null ? "" : site.getKey();
        FluentFuture<Result> future = FluentFuture.from(Task.executor().submit(() -> homeLoader.load(site)))
                .withTimeout(Constant.TIMEOUT_VOD, TimeUnit.MILLISECONDS, Task.scheduler());
        futures.put(TaskType.RESULT, future);
        future.addCallback(Task.callback(
                value -> {
                    if (taskId.get() == currentId) onHomeContent(siteKey, value, notifyCategories);
                },
                error -> {
                    if (error instanceof CancellationException) return;
                    if (taskId.get() == currentId) handleHomeError(error);
                }
        ), callbackExecutor);
    }

    private void onHomeContent(String siteKey, Result value, boolean notifyCategories) {
        Result safe = value == null ? Result.empty() : value;
        boolean success = safe.getCode() == 0;
        if (!loadingHome && !success) return;
        loadingHome = false;
        result.setValue(safe);
        if (notifyCategories && success) RefreshEvent.homeContentLoaded(siteKey, safe);
    }

    private void handleHomeError(Throwable error) {
        boolean publish = loadingHome;
        loadingHome = false;
        String message = error instanceof ExtractException ? error.getMessage() : null;
        if (publish) result.setValue(message != null ? Result.error(message) : Result.empty());
        if (message != null) errorNotifier.accept(message);
        error.printStackTrace();
    }

    public void categoryContent(String key, String tid, String page, boolean filter, HashMap<String, String> extend) {
        execute(TaskType.RESULT, result, () -> SiteApi.categoryContent(key, tid, page, filter, extend), null, null, true);
    }

    public void action(String key, String act) {
        execute(TaskType.ACTION, action, () -> SiteApi.action(key, act));
    }

    public void detailContent(String key, String id) {
        detailContent(key, id, false);
    }

    public void detailContent(String key, String id, boolean refresh) {
        execute(TaskType.RESULT, result, () -> SiteApi.detailContent(key, id, refresh), null, null, true);
    }

    public void cancelDetailContent() {
        Objects.requireNonNull(taskIds.get(TaskType.RESULT)).incrementAndGet();
        ListenableFuture<?> future = futures.remove(TaskType.RESULT);
        if (future != null) future.cancel(true);
    }

    public void playerContent(String key, String flag, String id) {
        playerContent(key, flag, id, null);
    }

    public void playerContent(String key, String flag, String id, SiteApi.PreparedVodPlayer prepared) {
        playerContent(key, flag, id, PlayerSetting.getActivePlayer(), prepared);
    }

    public void playerContent(String key, String flag, String id, int playerType, SiteApi.PreparedVodPlayer prepared) {
        if (cleared || playerExecutor.isShutdown()) return;
        AtomicInteger epoch = Objects.requireNonNull(taskIds.get(TaskType.PLAYER));
        int generation = epoch.incrementAndGet();
        Runnable submit = () -> {
            if (cleared || playerExecutor.isShutdown() || epoch.get() != generation) return;
            playerContentOnMainThread(key, flag, id, playerType, prepared);
        };
        if (ArchTaskExecutor.getInstance().isMainThread()) submit.run();
        else callbackExecutor.execute(submit);
    }

    private void playerContentOnMainThread(String key, String flag, String id, int playerType,
                                           SiteApi.PreparedVodPlayer prepared) {
        if (cleared || playerExecutor.isShutdown()) return;
        VodPlayRequest request = VodPlayRequest.create(key, flag, id);
        playback.requestPlayer(request);
        cancelPlayerFuture(false);
        Thunder.Request source = pendingSource = Source.get().begin();
        Result previous = player.getValue();
        if (previous != null) torrentSource = previous.getTorrentFile() == null ? null : previous;
        Result cached = torrentSource;
        player.setValue(null);
        FluentFuture<Result> future;
        try {
            future = FluentFuture.from(playerExecutor.submit(() -> {
                Result next = cached == null || prepared != null ? null : cached.continueTorrent(key, flag, id);
                if (next == null) return SiteApi.resolvePlayer(Source.get(), source, request.getKey(), request.getFlag(),
                        request.getId(), playerType, prepared);
                Source.get().prepareVodPlayback(source);
                next.setUrl(Source.get().resolve(source, next, id, playerType, true));
                return next;
            }))
                    .withTimeout(Constant.TIMEOUT_VOD, TimeUnit.MILLISECONDS, Task.scheduler());
        } catch (RejectedExecutionException clearedExecutor) {
            Source.get().cancel(source);
            if (pendingSource == source) pendingSource = null;
            playback.invalidate();
            return;
        }
        futures.put(TaskType.PLAYER, future);
        future.addCallback(Task.callback(
                result -> publishPlayer(source, new PlaybackResult<>(request, result)),
                error -> {
                    Source.get().fail(source);
                    if (source.canceled() || error instanceof CancellationException) {
                        Source.get().cancel(source);
                        return;
                    }
                    Result failure = error instanceof ExtractException ? Result.error(error.getMessage()) : Result.empty();
                    App.post(() -> {
                        try {
                            if (!source.canceled() && Source.get().isCurrent(source) && playback.applyPlayback(new PlaybackResult<>(request, failure), player::setValue)) {
                                error.printStackTrace();
                            }
                        } finally {
                            Source.get().cancel(source);
                            if (pendingSource == source) pendingSource = null;
                        }
                    });
                }
        ), MoreExecutors.directExecutor());
    }

    public void adoptVodPlaylistResult(Result result, com.fongmi.android.tv.playback.vod.VodEpisodeQueue.SourceHandoff handoff) {
        if (handoff == null || cleared || playerExecutor.isShutdown()) return;
        playback.invalidate();
        torrentSource = null;
        cancelPlayerFuture();
        try {
            futures.put(TaskType.PLAYER, playerExecutor.submit(() -> SiteApi.commitExoPlaylistSource(handoff)));
        } catch (RejectedExecutionException clearedExecutor) {
            return;
        }
        player.setValue(result);
    }

    public void adoptOffsetPreloadResult(Result result) {
        if (result == null || cleared) return;
        playback.invalidate();
        torrentSource = null;
        cancelPlayerFuture();
        player.setValue(result);
    }

    public void cancelPlayerContent() {
        playback.invalidate();
        torrentSource = null;
        cancelPlayerFuture();
        player.setValue(null);
    }

    private void cancelPlayerFuture() {
        cancelPlayerFuture(true);
    }

    private void cancelPlayerFuture(boolean invalidateQueued) {
        if (invalidateQueued) Objects.requireNonNull(taskIds.get(TaskType.PLAYER)).incrementAndGet();
        if (pendingSource != null) Source.get().cancel(pendingSource);
        pendingSource = null;
        ListenableFuture<?> future = futures.remove(TaskType.PLAYER);
        if (future != null) future.cancel(true);
    }

    private void publishPlayer(Thunder.Request source, PlaybackResult<VodPlayRequest> result) {
        App.post(() -> playback.applyPlayback(result, value -> {
            try {
                Source.get().publish(source, value);
            } catch (CancellationException obsolete) {
                return;
            } finally {
                if (pendingSource == source) pendingSource = null;
            }
            player.setValue(value);
            torrentSource = value.getTorrentFile() == null ? null : value;
        }));
    }

    /** 按指定内核取播放地址：取址要按内核区分线路，所以内核必须显式传入而不是读全局默认。 */
    public void playerContent(String key, String flag, String id, int playerType) {
        playerContent(key, flag, id, playerType, null);
    }

    /**
     * Resolves one future episode without touching the foreground PLAYER LiveData/future.
     *
     * <p>There is deliberately only one isolated request at a time.  Spider implementations
     * may share a loopback proxy and may not stop immediately on interruption, so a dedicated
     * serial executor gives cancellation a safe boundary without allowing it to interfere with
     * the user's current selection.</p>
     */
    public ListenableFuture<Result> playerContentIsolated(
            String key,
            String flag,
            String id,
            int playerType,
            Consumer<Result> onSuccess,
            Consumer<Throwable> onError) {
        if (cleared) return cancelledFuture();
        int requestId = isolatedPlayerId.incrementAndGet();
        cancelIsolatedFuture();
        FluentFuture<Result> future;
        try {
            future = FluentFuture.from(isolatedPlayerExecutor.submit(
                    () -> SiteApi.playerContentIsolated(key, flag, id, playerType)))
                    .withTimeout(Constant.TIMEOUT_VOD, TimeUnit.MILLISECONDS, Task.scheduler());
        } catch (RejectedExecutionException e) {
            // 与 onCleared() 的竞态窗口：执行器已终止，本次请求作废即可。
            return cancelledFuture();
        }
        synchronized (isolatedPlayerLock) {
            isolatedPlayerFuture = future;
        }
        future.addCallback(Task.callback(
                value -> App.post(() -> {
                    if (!isCurrentIsolatedRequest(requestId, future)) return;
                    if (onSuccess != null) onSuccess.accept(value);
                    clearIsolatedFuture(requestId, future);
                }),
                error -> {
                    if (error instanceof CancellationException) return;
                    App.post(() -> {
                        if (!isCurrentIsolatedRequest(requestId, future)) return;
                        if (onError != null) onError.accept(error);
                        clearIsolatedFuture(requestId, future);
                    });
                }
        ), MoreExecutors.directExecutor());
        return future;
    }

    /** 已取消的占位 future：让「ViewModel 已清理」与「请求已作废」在调用方看来是同一件事。 */
    private ListenableFuture<Result> cancelledFuture() {
        return Futures.immediateCancelledFuture();
    }

    /** Cancels only the outstanding next-item resolver, leaving the foreground PLAYER request intact. */
    public void cancelPlayerContentIsolated() {
        isolatedPlayerId.incrementAndGet();
        cancelIsolatedFuture();
    }

    private void cancelIsolatedFuture() {
        ListenableFuture<Result> future;
        synchronized (isolatedPlayerLock) {
            future = isolatedPlayerFuture;
            isolatedPlayerFuture = null;
        }
        if (future != null) future.cancel(true);
    }

    private boolean isCurrentIsolatedRequest(int requestId, ListenableFuture<Result> future) {
        synchronized (isolatedPlayerLock) {
            return isolatedPlayerId.get() == requestId && isolatedPlayerFuture == future;
        }
    }

    private void clearIsolatedFuture(int requestId, ListenableFuture<Result> future) {
        synchronized (isolatedPlayerLock) {
            if (isolatedPlayerId.get() == requestId && isolatedPlayerFuture == future) isolatedPlayerFuture = null;
        }
    }

    public void searchContent(Site site, String keyword, boolean quick, String page) {
        long start = System.currentTimeMillis();
        execute(TaskType.RESULT, result, SearchTask.create(site, keyword, quick, page),
                result -> SiteHealthStore.recordSearch(site, true, result.getList().size(), System.currentTimeMillis() - start, ""),
                error -> SiteHealthStore.recordSearch(site, false, 0, System.currentTimeMillis() - start, error.getMessage()));
    }

    public void searchContent(List<Site> sites, String keyword, boolean quick) {
        synchronized (searchLock) {
            // 清理后不再新建搜索执行器：否则会为已死的 ViewModel 起一批无人接收的搜索。
            if (cleared) return;
            int epoch = stopSearchLocked();
            List<Site> tasks = new ArrayList<>();
            for (Site site : sites) {
                if (quick && !site.isQuickSearch()) continue;
                tasks.add(site);
            }
            int total = tasks.size();
            AtomicInteger completed = new AtomicInteger();
            searchProgress.postValue(SearchProgress.start(total));
            // A site spider may ignore interruption after its timeout. Isolate every
            // generation so an uncooperative old worker cannot starve the next search;
            // shutdownNow() remains best-effort because the JVM cannot forcibly stop it.
            ListeningExecutorService executor = searchExecutor = Task.newSearchExecutor(Setting.getSearchThread());
            for (Site site : tasks) {
                long start = System.currentTimeMillis();
                FluentFuture<Result> future = FluentFuture.from(executor.submit(SearchTask.create(site, keyword, quick))).withTimeout(Constant.TIMEOUT_SEARCH, TimeUnit.MILLISECONDS, Task.scheduler());
                searchFuture.add(future);
                future.addCallback(Task.callback(
                        result -> {
                            if (searchEpoch.get() != epoch) return;
                            SiteHealthStore.recordSearch(site, true, result.getList().size(), System.currentTimeMillis() - start, "");
                            postSearchResult(epoch, result);
                            postSearchProgress(epoch, completed, total);
                        },
                        error -> {
                            if (searchEpoch.get() != epoch) return;
                            if (error instanceof CancellationException) return;
                            SiteHealthStore.recordSearch(site, false, 0, System.currentTimeMillis() - start, error.getMessage());
                            postSearchProgress(epoch, completed, total);
                            error.printStackTrace();
                        }
                ), MoreExecutors.directExecutor());
            }
        }
    }

    private void postSearchResult(int epoch, Result result) {
        App.post(() -> {
            if (searchEpoch.get() == epoch) search.setValue(result);
        });
    }

    private void postSearchProgress(int epoch, AtomicInteger completed, int total) {
        if (searchEpoch.get() != epoch) return;
        searchProgress.postValue(SearchProgress.of(completed.incrementAndGet(), total));
    }

    private void execute(TaskType type, MutableLiveData<Result> liveData, Callable<Result> callable) {
        execute(type, liveData, callable, null, null);
    }

    private void execute(TaskType type, MutableLiveData<Result> liveData, Callable<Result> callable, Consumer<Result> onSuccess, Consumer<Throwable> onError) {
        execute(type, liveData, callable, onSuccess, onError, false);
    }

    private void execute(TaskType type, MutableLiveData<Result> liveData, Callable<Result> callable,
                         Consumer<Result> onSuccess, Consumer<Throwable> onError, boolean guardDelivery) {
        if (cleared) return;
        AtomicInteger taskId = Objects.requireNonNull(taskIds.get(type));
        int currentId = taskId.incrementAndGet();
        ListenableFuture<?> old = futures.get(type);
        if (old != null) old.cancel(true);
        ListeningExecutorService executor = type == TaskType.PLAYER ? playerExecutor : Task.executor();
        FluentFuture<Result> future;
        try {
            future = FluentFuture.from(executor.submit(callable)).withTimeout(Constant.TIMEOUT_VOD, TimeUnit.MILLISECONDS, Task.scheduler());
        } catch (RejectedExecutionException e) {
            // 与 onCleared() 的竞态窗口：执行器已终止，本次请求作废即可。
            return;
        }
        futures.put(type, future);
        future.addCallback(Task.callback(
                result -> {
                    if (taskId.get() != currentId) return;
                    if (onSuccess != null) onSuccess.accept(result);
                    publishResult(liveData, result, taskId, currentId, guardDelivery);
                },
                error -> {
                    if (taskId.get() != currentId) return;
                    if (error instanceof CancellationException) return;
                    if (onError != null) onError.accept(error);
                    Result failure = error instanceof ExtractException ? Result.error(error.getMessage()) : Result.empty();
                    publishResult(liveData, failure, taskId, currentId, guardDelivery);
                    error.printStackTrace();
                }
        ), MoreExecutors.directExecutor());
    }

    private void publishResult(MutableLiveData<Result> liveData, Result result, AtomicInteger taskId,
                               int currentId, boolean guardDelivery) {
        if (!guardDelivery) {
            liveData.postValue(result);
            return;
        }
        callbackExecutor.execute(() -> {
            if (taskId.get() == currentId) liveData.setValue(result);
        });
    }

    public int stopSearch() {
        synchronized (searchLock) {
            return stopSearchLocked();
        }
    }

    private int stopSearchLocked() {
        int epoch = searchEpoch.incrementAndGet();
        searchFuture.forEach(future -> future.cancel(true));
        searchFuture.clear();
        if (searchExecutor != null) {
            searchExecutor.shutdownNow();
            searchExecutor = null;
        }
        return epoch;
    }

    @Override
    protected void onCleared() {
        super.onCleared();
        // 必须先置位再关池：反过来会留下「池已终止但 cleared=false」的窗口。
        cleared = true;
        stopSearch();
        cancelPlayerFuture();
        cancelAllTasks();
        playback.invalidate();
        cancelPlayerContentIsolated();
        playerExecutor.shutdownNow();
        isolatedPlayerExecutor.shutdownNow();
    }

    private void cancelAllTasks() {
        for (TaskType type : TaskType.values()) {
            Objects.requireNonNull(taskIds.get(type)).incrementAndGet();
            ListenableFuture<?> future = futures.remove(type);
            if (future != null) future.cancel(true);
        }
    }

    private enum TaskType {RESULT, PLAYER, ACTION}
}
