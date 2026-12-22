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
import com.fongmi.android.tv.exception.ExtractException;
import com.fongmi.android.tv.player.Source;
import com.fongmi.android.tv.player.karaoke.KaraokeResult;
import com.fongmi.android.tv.setting.SiteHealthStore;
import com.fongmi.android.tv.utils.Task;
import com.github.catvod.net.OkHttp;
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
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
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
    private final AtomicInteger searchEpoch;
    private final Object playerLifecycleLock;
    private final AtomicLong activePlayerSourceOwner;
    private final AtomicLong boundPlayerSourceOwner;
    private volatile int activePlayerResultId;
    private KaraokeResult karaokeResult;
    private int karaokeResultAction;

    public SiteViewModel() {
        result = new MutableLiveData<>();
        player = new MutableLiveData<>();
        search = new MutableLiveData<>();
        searchProgress = new MutableLiveData<>();
        action = new MutableLiveData<>();
        searchEpoch = new AtomicInteger(0);
        playerLifecycleLock = new Object();
        activePlayerSourceOwner = new AtomicLong(0L);
        boundPlayerSourceOwner = new AtomicLong(0L);
        searchFuture = new CopyOnWriteArrayList<>();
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
        result.setValue(null);
        player.setValue(null);
        action.setValue(null);
        return this;
    }

    public void homeContent() {
        execute(TaskType.RESULT, result, () -> SiteApi.homeContent(VodConfig.get().getHome()));
    }

    public void categoryContent(String key, String tid, String page, boolean filter, HashMap<String, String> extend) {
        execute(TaskType.RESULT, result, () -> SiteApi.categoryContent(key, tid, page, filter, extend));
    }

    public void action(String key, String act) {
        execute(TaskType.ACTION, action, () -> SiteApi.action(key, act));
    }

    public void detailContent(String key, String id) {
        detailContent(key, id, true);
    }

    public void detailContent(String key, String id, boolean stopActivePlayer) {
        if (stopActivePlayer) stopPlayer();
        execute(TaskType.RESULT, result, () -> SiteApi.detailContent(key, id));
    }

    public int getCurrentTaskIdForResult() {
        return Objects.requireNonNull(taskIds.get(TaskType.RESULT)).get();
    }

    public int getCurrentPlayerTaskId() {
        return Objects.requireNonNull(taskIds.get(TaskType.PLAYER)).get();
    }

    public Result getActivePlayerValue() {
        int currentId = getCurrentPlayerTaskId();
        return activePlayerResultId != 0 && activePlayerResultId == currentId ? player.getValue() : null;
    }

    public void stopPlayer() {
        long pendingOwner;
        long boundOwner;
        ListenableFuture<?> old;
        synchronized (playerLifecycleLock) {
            pendingOwner = activePlayerSourceOwner.getAndSet(0L);
            boundOwner = boundPlayerSourceOwner.getAndSet(0L);
            AtomicInteger taskId = taskIds.get(TaskType.PLAYER);
            if (taskId != null) taskId.incrementAndGet();
            activePlayerResultId = 0;
            old = futures.remove(TaskType.PLAYER);
        }
        if (old != null) old.cancel(true);
        if (boundOwner > 0 || pendingOwner > 0) {
            Task.execute(() -> {
                if (boundOwner > 0) stopSource(boundOwner);
                if (pendingOwner > 0 && pendingOwner != boundOwner) stopSource(pendingOwner);
            });
        }
    }

    public void playerContent(String key, String flag, String id) {
        execute(TaskType.PLAYER, player, () -> SiteApi.playerContent(key, flag, id));
    }

    protected void postToMain(Runnable action) {
        App.post(action);
    }

    protected long nextSourceOwner() {
        return Source.get().nextOwner();
    }

    protected void bindSourceOwner(long owner) {
        Source.get().bindOwner(owner);
    }

    protected void clearSourceOwnerBinding() {
        Source.get().clearOwnerBinding();
    }

    protected boolean stopSource(long owner) {
        return Source.get().stopIfOwner(owner);
    }

    protected void recordSearch(Site site, boolean success, int count, long cost, String error) {
        SiteHealthStore.recordSearch(site, success, count, cost, error);
    }

    public void searchContent(Site site, String keyword, boolean quick, String page) {
        SearchTask task = SearchTask.create(site, keyword, quick, page);
        execute(TaskType.RESULT, result, task,
                value -> {
                    if (task.hasStarted()) recordSearch(site, true, value.getList().size(), task.elapsedMillis(), "");
                },
                error -> {
                    if (task.hasStarted()) recordSearch(site, false, 0, task.elapsedMillis(), error.getMessage());
                });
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
        postSearchProgressStart(epoch, total);
        long outerTimeoutMs = Math.max(TimeUnit.SECONDS.toMillis(45), Constant.TIMEOUT_SEARCH_SITE * 3);
        for (Site site : tasks) {
            SearchTask task = SearchTask.create(site, keyword, quick, "1", () -> searchEpoch.get() != epoch || Thread.currentThread().isInterrupted());
            FluentFuture<Result> future = FluentFuture.from(Task.largeExecutor().submit(task)).withTimeout(outerTimeoutMs, TimeUnit.MILLISECONDS, Task.scheduler());
            searchFuture.add(future);
            future.addCallback(Task.callback(
                    result -> {
                        if (searchEpoch.get() != epoch) return;
                        if (task.hasStarted()) {
                            recordSearch(site, true, result.getList().size(), task.elapsedMillis(), "");
                        }
                        postSearchResult(epoch, result);
                        postSearchProgress(epoch, completed, total);
                    },
                    error -> {
                        if (searchEpoch.get() != epoch) return;
                        if (error instanceof CancellationException) return;
                        if (task.hasStarted()) {
                            recordSearch(site, false, 0, task.elapsedMillis(), error.getMessage());
                        }
                        postSearchProgress(epoch, completed, total);
                        error.printStackTrace();
                    }
            ), MoreExecutors.directExecutor());
        }
    }

    private void postSearchResult(int epoch, Result result) {
        postToMain(() -> {
            if (searchEpoch.get() == epoch) search.setValue(result);
        });
    }

    void postSearchProgressStart(int epoch, int total) {
        postToMain(() -> {
            if (searchEpoch.get() == epoch) searchProgress.setValue(SearchProgress.start(total));
        });
    }

    void postSearchProgress(int epoch, AtomicInteger completed, int total) {
        if (searchEpoch.get() != epoch) return;
        completed.incrementAndGet();
        postToMain(() -> {
            if (searchEpoch.get() == epoch) searchProgress.setValue(SearchProgress.of(completed.get(), total));
        });
    }

    int currentSearchEpochForTest() {
        return searchEpoch.get();
    }

    private void execute(TaskType type, MutableLiveData<Result> liveData, Callable<Result> callable) {
        execute(type, liveData, callable, null, null);
    }

    protected void execute(TaskType type, MutableLiveData<Result> liveData, Callable<Result> callable, Consumer<Result> onSuccess, Consumer<Throwable> onError) {
        AtomicInteger taskId = Objects.requireNonNull(taskIds.get(type));
        if (type == TaskType.PLAYER) {
            executePlayerTask(taskId, liveData, callable, onSuccess, onError);
            return;
        }
        int currentId = taskId.incrementAndGet();
        ListenableFuture<?> old = futures.get(type);
        if (old != null) old.cancel(true);
        submitTask(type, taskId, currentId, liveData, callable, onSuccess, onError);
    }

    private void executePlayerTask(AtomicInteger taskId, MutableLiveData<Result> liveData, Callable<Result> callable, Consumer<Result> onSuccess, Consumer<Throwable> onError) {
        synchronized (playerLifecycleLock) {
            int currentId = taskId.incrementAndGet();
            long sourceOwner = nextSourceOwner();
            activePlayerResultId = 0;
            activePlayerSourceOwner.set(sourceOwner);
            Callable<Result> playerCallable = () -> {
                synchronized (playerLifecycleLock) {
                    if (taskId.get() != currentId || activePlayerSourceOwner.get() != sourceOwner) {
                        throw new CancellationException("Playback task superseded");
                    }
                    bindSourceOwner(sourceOwner);
                    boundPlayerSourceOwner.set(sourceOwner);
                }
                try {
                    return callable.call();
                } finally {
                    clearSourceOwnerBinding();
                }
            };
            ListenableFuture<?> old = futures.get(TaskType.PLAYER);
            submitTask(TaskType.PLAYER, taskId, currentId, liveData, playerCallable, onSuccess, onError);
            if (old != null) old.cancel(true);
        }
    }

    private void submitTask(TaskType type, AtomicInteger taskId, int currentId, MutableLiveData<Result> liveData, Callable<Result> callable, Consumer<Result> onSuccess, Consumer<Throwable> onError) {
        ListeningExecutorService executor = type == TaskType.PLAYER ? playerExecutor : Task.executor();
        FluentFuture<Result> future = FluentFuture.from(executor.submit(callable)).withTimeout(Constant.TIMEOUT_VOD, TimeUnit.MILLISECONDS, Task.scheduler());
        futures.put(type, future);
        future.addCallback(Task.callback(
                result -> {
                    if (taskId.get() != currentId) return;
                    if (onSuccess != null) onSuccess.accept(result);
                    deliverResult(type, taskId, currentId, liveData, result);
                },
                error -> {
                    if (taskId.get() != currentId) return;
                    if (error instanceof CancellationException) return;
                    if (onError != null) onError.accept(error);
                    Result errorResult = error instanceof ExtractException ? Result.error(error.getMessage()) : Result.empty();
                    deliverResult(type, taskId, currentId, liveData, errorResult);
                    error.printStackTrace();
                }
        ), MoreExecutors.directExecutor());
    }

    private void deliverResult(TaskType type, AtomicInteger taskId, int currentId, MutableLiveData<Result> liveData, Result value) {
        postToMain(() -> {
            if (taskId.get() != currentId) return;
            if (type == TaskType.PLAYER) activePlayerResultId = currentId;
            liveData.setValue(value);
        });
    }

    void submitPlayerTaskForTest(Callable<Result> callable) {
        execute(TaskType.PLAYER, player, callable, null, null);
    }

    void awaitPlayerExecutorIdleForTest() throws Exception {
        playerExecutor.submit(() -> null).get(3, TimeUnit.SECONDS);
    }

    public int stopSearch() {
        int epoch = searchEpoch.incrementAndGet();
        searchFuture.forEach(future -> future.cancel(true));
        searchFuture.clear();
        OkHttp.cancel("search");
        return epoch;
    }

    @Override
    protected void onCleared() {
        super.onCleared();
        stopSearch();
        stopPlayer();
        futures.values().forEach(future -> future.cancel(true));
        playerExecutor.shutdownNow();
    }

    protected enum TaskType {RESULT, PLAYER, ACTION}
}
