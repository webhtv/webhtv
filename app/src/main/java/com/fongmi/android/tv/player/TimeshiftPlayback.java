package com.fongmi.android.tv.player;

import androidx.annotation.NonNull;
import androidx.media3.common.C;
import androidx.media3.common.Player;
import androidx.media3.common.Timeline;
import com.fongmi.android.tv.App;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Timeshift;
import com.fongmi.android.tv.player.engine.PlaySpec;
import com.github.catvod.net.OkHttp;
import com.github.catvod.utils.Auth;
import com.google.common.net.HttpHeaders;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.MoreExecutors;
import com.google.common.util.concurrent.SettableFuture;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.function.LongSupplier;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.HttpUrl;
import okhttp3.Request;
import okhttp3.Response;

/** Owns the source resolver request and the epoch/window mapping for one live item. */
public final class TimeshiftPlayback {
    interface Host {
        Player getPlayer();
        Object getPlaybackOwner();
        void applyTimeshift(Result result);
        default void applyTimeshift(Result result, boolean wasReplaying) { applyTimeshift(result); }
        default void onTimeshiftChanged() { }
        default void onTimeshiftError() { }
    }

    private final Host host;
    private final Call.Factory requests;
    private final LongSupplier clock;
    private final Executor callbacks;
    private final Runnable ticker = this::onWindowTick;
    private Timeshift config;
    private PlaySpec sourceSpec;
    private TimeshiftTimeline timeline;
    private Call call;
    private SettableFuture<Void> pending;
    private Object pendingOwner;
    private Player pendingPlayer;
    private long generation;
    private long epochOffset = C.TIME_UNSET;
    private boolean replaying;

    TimeshiftPlayback(PlayerManager owner) {
        this(new Host() {
            @Override public Player getPlayer() { return owner.getPlayer(); }
            @Override public Object getPlaybackOwner() { return owner.getTimeshiftOwner(); }
            @Override public void applyTimeshift(Result result) { owner.applyTimeshift(result, false); }
            @Override public void applyTimeshift(Result result, boolean wasReplaying) { owner.applyTimeshift(result, wasReplaying); }
            @Override public void onTimeshiftChanged() { owner.onTimeshiftChanged(); }
            @Override public void onTimeshiftError() { owner.onTimeshiftError(); }
        }, OkHttp.client(), System::currentTimeMillis, App::post);
    }

    TimeshiftPlayback(Host host, Call.Factory requests, LongSupplier clock, Executor callbacks) {
        this.host = host;
        this.requests = requests;
        this.clock = clock;
        this.callbacks = callbacks;
    }

    void start(PlaySpec spec) {
        clear();
        sourceSpec = spec;
        Timeshift candidate = spec == null ? null : spec.getTimeshift();
        if (candidate == null || !candidate.isValid(clock.getAsLong())) return;
        config = candidate;
        timeline = new TimeshiftTimeline(candidate, clock);
        epochOffset = C.TIME_UNSET;
        replaying = false;
        scheduleTick();
        host.onTimeshiftChanged();
    }

    public void clear() {
        boolean active = isActive();
        cancelPending();
        unscheduleTick();
        config = null;
        sourceSpec = null;
        timeline = null;
        epochOffset = C.TIME_UNSET;
        replaying = false;
        if (active) host.onTimeshiftChanged();
    }

    void onPlayerRestart() {
        cancelPending();
        if (!isActive()) return;
        if (!replaying) epochOffset = C.TIME_UNSET;
        host.onTimeshiftChanged();
    }

    void onPlaybackPlayStateChanged(boolean playWhenReady, boolean isPlaying) {
        if (!isActive() || replaying) return;
        Player player = host.getPlayer();
        if (player == null) return;
        if (!playWhenReady && !isPlaying) {
            if (epochOffset == C.TIME_UNSET && player.getPlaybackState() == Player.STATE_READY) {
                epochOffset = clock.getAsLong() - Math.max(0, player.getCurrentPosition());
                host.onTimeshiftChanged();
            }
        } else if (playWhenReady && epochOffset != C.TIME_UNSET) {
            epochOffset = C.TIME_UNSET;
            host.onTimeshiftChanged();
        }
    }

    private void onWindowTick() {
        if (!isActive()) return;
        host.onTimeshiftChanged();
        scheduleTick();
    }

    private void scheduleTick() {
        if (callbacks == null || host == null) return;
        if (App.get() != null) {
            App.removeCallbacks(ticker);
            App.post(ticker, 1000L);
        }
    }

    private void unscheduleTick() {
        if (App.get() != null) App.removeCallbacks(ticker);
    }

    private void cancelPending() {
        generation++;
        Call currentCall = call;
        if (currentCall != null) currentCall.cancel();
        SettableFuture<Void> current = pending;
        if (current != null && !current.isDone()) current.cancel(false);
        call = null;
        pending = null;
        pendingOwner = null;
        pendingPlayer = null;
    }

    public boolean isActive() { return config != null && timeline != null; }

    public boolean isReplaying() { return isActive() && replaying; }

    public long getDuration() { return isActive() ? timeline.getDuration() : 0; }

    long getWindowStartMs() { return isActive() ? timeline.getStart() : C.TIME_UNSET; }

    public long getPosition() {
        if (!isActive()) return 0;
        Player player = host.getPlayer();
        if (player == null) return getDuration();
        return positionFor(Math.max(0, player.getCurrentPosition()), player);
    }

    public long getBufferedPosition() {
        if (!isActive()) return 0;
        Player player = host.getPlayer();
        if (player == null) return getDuration();
        return positionFor(Math.max(0, player.getBufferedPosition()), player);
    }

    private long positionFor(long rawPositionMs, Player player) {
        Timeline current = player.getCurrentTimeline();
        if (current != null && !current.isEmpty()) {
            int index = player.getCurrentMediaItemIndex();
            if (index >= 0 && index < current.getWindowCount()) {
                Timeline.Window window = current.getWindow(index, new Timeline.Window());
                if (window.windowStartTimeMs != C.TIME_UNSET) {
                    return timeline.toWindowPosition(window.windowStartTimeMs + rawPositionMs);
                }
            }
        }
        if (!replaying) {
            int state = player.getPlaybackState();
            if (player.getPlayWhenReady() && state != Player.STATE_IDLE && state != Player.STATE_ENDED) {
                epochOffset = C.TIME_UNSET;
                return getDuration();
            }
        }
        if (epochOffset == C.TIME_UNSET) {
            if (player.getPlaybackState() != Player.STATE_READY) return getDuration();
            epochOffset = clock.getAsLong() - Math.max(0, player.getCurrentPosition());
        }
        return timeline.toWindowPosition(epochOffset + rawPositionMs);
    }

    public ListenableFuture<?> seekTo(long positionMs) {
        if (!isActive()) return com.google.common.util.concurrent.Futures.immediateVoidFuture();
        cancelPending();
        long epoch = timeline.getSeekEpoch(positionMs);
        SettableFuture<Void> future = SettableFuture.create();
        final long token = generation;
        final Object owner = host.getPlaybackOwner();
        final Player player = host.getPlayer();
        pending = future;
        pendingOwner = owner;
        pendingPlayer = player;
        final PlaySpec currentSpec = sourceSpec;
        final Auth.Context sourceAuth = currentSpec == null ? null : currentSpec.getAuth();
        HttpUrl resolver = HttpUrl.parse(config.getUrl(epoch));
        if (resolver == null || (!"http".equalsIgnoreCase(resolver.scheme()) && !"https".equalsIgnoreCase(resolver.scheme()))) {
            fail(token, future);
            return future;
        }
        try {
            Auth.Context auth = Auth.Context.forPlayback(resolver, null, sourceAuth);
            Request.Builder builder = new Request.Builder().url(resolver).tag(Auth.Context.class, auth);
            if (currentSpec != null && currentSpec.getHeaders() != null) {
                for (Map.Entry<String, String> entry : currentSpec.getHeaders().entrySet()) {
                    if (entry.getKey() == null || entry.getValue() == null || credential(entry.getKey())) continue;
                    builder.header(entry.getKey(), entry.getValue());
                }
            }
            Request request = builder.build();
            final Call created = requests.newCall(request);
            call = created;
            future.addListener(() -> { if (future.isCancelled()) created.cancel(); }, MoreExecutors.directExecutor());
            created.enqueue(new Callback() {
                @Override public void onFailure(@NonNull Call ignored, @NonNull IOException error) {
                    callbacks.execute(() -> fail(token, future));
                }
                @Override public void onResponse(@NonNull Call ignored, @NonNull Response response) {
                    Result result = null;
                    try (response) {
                        if (response.isSuccessful() && response.body() != null) result = direct(response.body().string(), sourceAuth);
                    } catch (Exception ignoredError) {
                        result = null;
                    }
                    Result resolved = result;
                    callbacks.execute(() -> apply(token, future, owner, player, epoch, resolved));
                }
            });
        } catch (RuntimeException error) {
            fail(token, future);
        }
        return future;
    }

    private Result direct(String json, Auth.Context sourceAuth) {
        if (json == null || json.trim().isEmpty()) return null;
        com.google.gson.JsonElement parsed;
        try {
            parsed = com.google.gson.JsonParser.parseString(json);
        } catch (RuntimeException invalid) {
            return null;
        }
        if (!parsed.isJsonObject()) return null;
        Result result = Result.fromJson(json);
        if (result == null || result.hasMsg() || result.needParse() || result.getRealUrl().isEmpty()) return null;
        if (result.getUrl().getValues().size() > 1) return null;
        result.setTimeshift(null);
        String realUrl = result.getRealUrl();
        if (!realUrl.contains("://")) return null;
        HttpUrl media = HttpUrl.parse(realUrl);
        result.setAuth(media == null ? null : Auth.Context.forPlayback(media, Auth.authorization(result.getHeader()), sourceAuth));
        return result;
    }

    private void apply(long token, SettableFuture<Void> future, Object owner, Player player, long epoch, Result result) {
        if (pending != future || token != generation) return;
        if (future.isCancelled() || host.getPlaybackOwner() != owner || host.getPlayer() != player) {
            if (!future.isDone()) future.cancel(false);
            clearPending(future);
            return;
        }
        clearPending(future);
        if (result == null) {
            host.onTimeshiftError();
            future.set(null);
            return;
        }
        boolean wasReplaying = replaying;
        replaying = epoch != 0;
        epochOffset = replaying ? epoch : C.TIME_UNSET;
        host.applyTimeshift(result, wasReplaying);
        host.onTimeshiftChanged();
        future.set(null);
    }

    private void fail(long token, SettableFuture<Void> future) {
        if (pending != future || token != generation) return;
        clearPending(future);
        host.onTimeshiftError();
        future.set(null);
    }

    private void clearPending(SettableFuture<Void> future) {
        if (pending == future) { pending = null; call = null; pendingOwner = null; pendingPlayer = null; }
    }

    private static boolean credential(String name) {
        return HttpHeaders.AUTHORIZATION.equalsIgnoreCase(name)
                || HttpHeaders.COOKIE.equalsIgnoreCase(name)
                || HttpHeaders.PROXY_AUTHORIZATION.equalsIgnoreCase(name);
    }
}
