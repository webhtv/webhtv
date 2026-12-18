package com.fongmi.android.tv.model;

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
import com.fongmi.android.tv.setting.SiteHealthStore;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.Task;
import com.google.common.util.concurrent.FluentFuture;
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
    private final VodPlaybackController playback = new VodPlaybackController();
    private Thunder.Request pendingSource;
    private Result torrentSource;
    private final AtomicInteger searchEpoch;
    private final Executor callbackExecutor;
    private final HomeLoader homeLoader;
    private final Consumer<String> errorNotifier;
    private boolean loadingHome;
    private KaraokeResult karaokeResult;
    private int karaokeResultAction;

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
        this.callbackExecutor = Objects.requireNonNull(callbackExecutor);
        this.homeLoader = Objects.requireNonNull(homeLoader);
        this.errorNotifier = Objects.requireNonNull(errorNotifier);
        // Player spiders can share a loopback proxy and may ignore interruption.
        // Keep resolutions serial so a canceled source fully exits before the next starts.
        playerExecutor = MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor());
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
        execute(TaskType.RESULT, result, () -> SiteApi.detailContent(key, id), null, null, true);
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
        VodPlayRequest request = VodPlayRequest.create(key, flag, id);
        playback.requestPlayer(request);
        cancelPlayerFuture();
        Thunder.Request source = pendingSource = Source.get().begin();
        Result previous = player.getValue();
        if (previous != null) torrentSource = previous;
        Result cached = torrentSource;
        player.setValue(null);
        FluentFuture<Result> future = FluentFuture.from(playerExecutor.submit(() -> {
                    int type = PlayerSetting.getPlayer();
                    Result next = cached == null || prepared != null ? null : cached.continueTorrent(key, flag, id);
                    if (next == null) return SiteApi.resolvePlayer(source, key, flag, id, type, prepared);
                    Source.get().prepareVodPlayback(source);
                    next.setUrl(Source.get().resolve(source, next, id, type, true));
                    return next;
                }))
                .withTimeout(Constant.TIMEOUT_VOD, TimeUnit.MILLISECONDS, Task.scheduler());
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
        if (handoff == null) return;
        playback.invalidate();
        torrentSource = null;
        cancelPlayerFuture();
        futures.put(TaskType.PLAYER, playerExecutor.submit(() -> SiteApi.commitExoPlaylistSource(handoff)));
        player.setValue(result);
    }

    public void adoptOffsetPreloadResult(Result result) {
        if (result == null) return;
        playback.invalidate();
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

    public void searchContent(Site site, String keyword, boolean quick, String page) {
        long start = System.currentTimeMillis();
        execute(TaskType.RESULT, result, SearchTask.create(site, keyword, quick, page),
                result -> SiteHealthStore.recordSearch(site, true, result.getList().size(), System.currentTimeMillis() - start, ""),
                error -> SiteHealthStore.recordSearch(site, false, 0, System.currentTimeMillis() - start, error.getMessage()));
    }

    public void searchContent(List<Site> sites, String keyword, boolean quick) {
        int epoch = stopSearch();
        List<Site> tasks = new ArrayList<>();
        for (Site site : sites) {
            if (quick && !site.isQuickSearch()) continue;
            tasks.add(site);
        }
        int total = tasks.size();
        AtomicInteger completed = new AtomicInteger();
        searchProgress.postValue(SearchProgress.start(total));
        for (Site site : tasks) {
            long start = System.currentTimeMillis();
            FluentFuture<Result> future = FluentFuture.from(Task.largeExecutor().submit(SearchTask.create(site, keyword, quick))).withTimeout(Constant.TIMEOUT_SEARCH, TimeUnit.MILLISECONDS, Task.scheduler());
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
        AtomicInteger taskId = Objects.requireNonNull(taskIds.get(type));
        int currentId = taskId.incrementAndGet();
        ListenableFuture<?> old = futures.get(type);
        if (old != null) old.cancel(true);
        FluentFuture<Result> future = FluentFuture.from(Task.executor().submit(callable)).withTimeout(Constant.TIMEOUT_VOD, TimeUnit.MILLISECONDS, Task.scheduler());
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
        int epoch = searchEpoch.incrementAndGet();
        searchFuture.forEach(future -> future.cancel(true));
        searchFuture.clear();
        return epoch;
    }

    @Override
    protected void onCleared() {
        super.onCleared();
        stopSearch();
        cancelPlayerFuture();
        cancelAllTasks();
        playback.invalidate();
        playerExecutor.shutdownNow();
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
