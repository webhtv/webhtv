package com.fongmi.android.tv.ui.dialog;

import android.content.Context;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.inputmethod.EditorInfo;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.ViewCompat;
import androidx.media3.common.Player;
import androidx.media3.ui.danmaku.Danmaku;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.DialogDanmakuContentBinding;
import com.fongmi.android.tv.player.PlayerManager;
import com.fongmi.android.tv.ui.custom.SpaceItemDecoration;
import com.fongmi.android.tv.utils.KeyUtil;
import com.fongmi.android.tv.utils.Util;

import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.LongConsumer;

final class DanmakuContentPanel implements DanmakuContentAdapter.OnItemClickListener {

    private static final long TICK_INTERVAL_MS = 500L;
    private static final long FILTER_DEBOUNCE_MS = 180L;

    private final DialogDanmakuContentBinding binding;
    @Nullable private final PlayerManager player;
    @Nullable private final Runnable onSeekDismiss;
    private final DanmakuContentAdapter adapter;
    private final Executor executor;
    private final boolean ownsExecutor;
    private final Runnable tickRunnable = this::onTick;
    private final Runnable filterRunnable = () -> refresh(true);
    private final LongConsumer timeOffsetListener = this::onTimeOffsetChanged;
    private final ViewTreeObserver.OnGlobalFocusChangeListener focusListener = this::onGlobalFocusChanged;

    private List<Danmaku> observedSnapshot = Collections.emptyList();
    private long observedOffsetMs;
    @Nullable private Object observedEngine;
    @Nullable private String observedKey;
    @Nullable private String observedUrl;
    @Nullable private String observedTrace;
    @Nullable private DanmakuContent.Owner renderedOwner;
    private long renderedOffsetMs;
    private String keyword = "";
    private boolean follow = true;
    private boolean running;
    private boolean released;
    private boolean listenerRegistered;
    private boolean locateCurrent;
    private boolean suppressTextEvents;
    private volatile int generation;

    DanmakuContentPanel(@NonNull DialogDanmakuContentBinding binding, @Nullable PlayerManager player, @Nullable Runnable onSeekDismiss) {
        this(binding, player, onSeekDismiss, createDefaultExecutor(), true);
    }

    DanmakuContentPanel(@NonNull DialogDanmakuContentBinding binding, @Nullable PlayerManager player, @Nullable Runnable onSeekDismiss, @NonNull Executor executor) {
        this(binding, player, onSeekDismiss, executor, false);
    }

    private DanmakuContentPanel(@NonNull DialogDanmakuContentBinding binding, @Nullable PlayerManager player, @Nullable Runnable onSeekDismiss, @NonNull Executor executor, boolean ownsExecutor) {
        this.binding = binding;
        this.player = player;
        this.onSeekDismiss = onSeekDismiss;
        this.executor = executor;
        this.ownsExecutor = ownsExecutor;
        this.adapter = new DanmakuContentAdapter(this);
    }

    private static ExecutorService createDefaultExecutor() {
        return new ThreadPoolExecutor(0, 1, 15, TimeUnit.SECONDS, new ArrayBlockingQueue<>(1), runnable -> {
            Thread thread = new Thread(runnable, "DanmakuContent");
            thread.setDaemon(true);
            return thread;
        }, new ThreadPoolExecutor.DiscardOldestPolicy());
    }

    void bind() {
        released = false;
        binding.recycler.setItemAnimator(null);
        binding.recycler.setHasFixedSize(true);
        binding.recycler.setAdapter(adapter);
        binding.recycler.addItemDecoration(new SpaceItemDecoration(1, 8));
        binding.recycler.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(@NonNull RecyclerView recyclerView, int newState) {
                if (newState == RecyclerView.SCROLL_STATE_DRAGGING) setFollow(false);
            }
        });
        binding.recycler.getViewTreeObserver().addOnGlobalFocusChangeListener(focusListener);
        binding.current.setOnClickListener(this::onCurrentClick);
        binding.clear.setOnClickListener(this::onClearClick);
        binding.keyword.setOnKeyListener(this::onKeywordKey);
        binding.keyword.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                App.removeCallbacks(filterRunnable);
                refresh(true);
                Util.hideKeyboard(binding.keyword);
                return true;
            }
            return false;
        });
        binding.keyword.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { onKeywordChanged(s); }
            @Override public void afterTextChanged(Editable s) {}
        });
        setFollow(true);
        refresh(true);
        if (isPlayerAvailable() && !listenerRegistered) {
            listenerRegistered = true;
            player.addDanmakuTimeOffsetListener(timeOffsetListener);
        }
    }

    void start() {
        if (released) return;
        running = true;
        refresh(false);
        onTick();
    }

    void stop() {
        running = false;
        generation++;
        App.removeCallbacks(tickRunnable, filterRunnable);
    }

    void release() {
        if (released) return;
        released = true;
        stop();
        if (listenerRegistered && player != null) {
            listenerRegistered = false;
            player.removeDanmakuTimeOffsetListener(timeOffsetListener);
        }
        binding.recycler.getViewTreeObserver().removeOnGlobalFocusChangeListener(focusListener);
        binding.recycler.setAdapter(null);
        if (ownsExecutor && executor instanceof ExecutorService service) service.shutdownNow();
    }

    void setFilterNow(@Nullable String text) {
        if (released) return;
        suppressTextEvents = true;
        binding.keyword.setText(text == null ? "" : text);
        suppressTextEvents = false;
        keyword = text == null ? "" : text;
        binding.clear.setVisibility(keyword.isEmpty() ? View.GONE : View.VISIBLE);
        if (!keyword.isEmpty()) setFollow(false);
        App.removeCallbacks(filterRunnable);
        refresh(true);
    }

    private void onTick() {
        if (released || !running) return;
        if (isPlayerAvailable()) {
            refresh(false);
            int previous = adapter.getActiveIndex();
            int active = adapter.updatePlaybackPosition(player.getPosition());
            if (follow && active >= 0 && active != previous) scrollToPosition(active);
        }
        App.post(tickRunnable, TICK_INTERVAL_MS);
    }

    private void onTimeOffsetChanged(long offsetMs) {
        if (released) return;
        if (offsetMs == observedOffsetMs && (renderedOwner != null || generation > 0)) return;
        refresh(true);
    }

    private void onKeywordChanged(CharSequence s) {
        if (suppressTextEvents || released) return;
        keyword = s == null ? "" : s.toString();
        binding.clear.setVisibility(keyword.isEmpty() ? View.GONE : View.VISIBLE);
        setFollow(false);
        App.removeCallbacks(filterRunnable);
        App.post(filterRunnable, FILTER_DEBOUNCE_MS);
    }

    private boolean onKeywordKey(View view, int keyCode, KeyEvent event) {
        if (!KeyUtil.isActionDown(event)) return false;
        if (KeyUtil.isUpKey(event)) return binding.current.requestFocus();
        if (!KeyUtil.isDownKey(event)) return false;
        App.removeCallbacks(filterRunnable);
        refresh(true);
        if (adapter.getItemCount() > 0) binding.recycler.requestFocus();
        return true;
    }

    private void onClearClick(View view) {
        setFilterNow("");
        binding.keyword.requestFocus();
    }

    private void onCurrentClick(View view) {
        if (!keyword.isEmpty()) setFilterNow("");
        setFollow(true);
        locateCurrent = true;
        if (isPlayerAvailable()) {
            int active = adapter.updatePlaybackPosition(player.getPosition());
            if (active >= 0) scrollToPosition(active);
        }
        refresh(false);
    }

    private void onGlobalFocusChanged(View oldFocus, View newFocus) {
        if (released || newFocus == null) return;
        if (newFocus.getParent() == binding.recycler) setFollow(false);
    }

    private void setFollow(boolean enabled) {
        this.follow = enabled;
        Context context = binding.getRoot().getContext();
        binding.current.setSelected(enabled && binding.current.isEnabled());
        binding.current.setText(enabled ? R.string.danmaku_content_following : R.string.danmaku_content_browsing);
        String stateDesc = context.getString(enabled ? R.string.danmaku_content_following : R.string.danmaku_content_browsing);
        if (!TextUtils.equals(ViewCompat.getStateDescription(binding.current), stateDesc)) {
            ViewCompat.setStateDescription(binding.current, stateDesc);
        }
    }

    void refresh(boolean force) {
        if (released) return;
        if (!isPlayerAvailable()) {
            applyResult(++generation, Collections.emptyList(), 0, "", 0L, null);
            return;
        }
        Object engine = player.getPlayer();
        String key = player.getKey();
        String url = player.getUrl();
        String trace = player.getPlaybackTraceId();
        List<Danmaku> snapshot = player.getDanmakuItems();
        if (snapshot == null) snapshot = Collections.emptyList();
        long offsetMs = player.getDanmakuTimeOffsetMs();
        boolean mediaChanged = engine != observedEngine || !Objects.equals(key, observedKey) || !Objects.equals(url, observedUrl) || !Objects.equals(trace, observedTrace);
        if (!force && renderedOwner != null && !mediaChanged && DanmakuContent.sameItems(snapshot, observedSnapshot) && offsetMs == observedOffsetMs) {
            return;
        }
        observedEngine = engine;
        observedKey = key;
        observedUrl = url;
        observedTrace = trace;
        observedSnapshot = snapshot;
        observedOffsetMs = offsetMs;
        if (mediaChanged && !keyword.isEmpty()) {
            suppressTextEvents = true;
            binding.keyword.setText("");
            suppressTextEvents = false;
            keyword = "";
            binding.clear.setVisibility(View.GONE);
            setFollow(true);
        }
        DanmakuContent.Owner owner = new DanmakuContent.Owner(engine, key, url, snapshot, trace);
        int token = ++generation;
        String query = keyword;
        List<Danmaku> source = snapshot;
        int total = source.size();
        if (total > 0 && renderedOwner == null) {
            binding.empty.setText(R.string.danmaku_content_loading);
            binding.empty.setVisibility(View.VISIBLE);
            binding.recycler.setVisibility(View.GONE);
        }
        executor.execute(() -> {
            if (released || token != generation) return;
            List<Danmaku> filtered = DanmakuContent.filter(source, query);
            if (released || token != generation) return;
            Runnable apply = () -> applyResult(token, filtered, total, query, offsetMs, owner);
            App.post(apply);
        });
    }

    private void applyResult(int token, List<Danmaku> items, int total, String query, long offsetMs, @Nullable DanmakuContent.Owner owner) {
        if (released || token != generation) return;
        if (owner != null && (!isPlayerAvailable() || !owner.matches(player.getPlayer(), player.getKey(), player.getUrl(), player.getDanmakuItems(), player.getPlaybackTraceId())
                || offsetMs != player.getDanmakuTimeOffsetMs())) return;
        renderedOwner = owner;
        renderedOffsetMs = offsetMs;
        adapter.setItems(items, query, offsetMs);
        Context context = binding.getRoot().getContext();
        if (total == 0) {
            binding.count.setText("");
            binding.empty.setText(R.string.danmaku_content_empty);
            binding.empty.setVisibility(View.VISIBLE);
            binding.recycler.setVisibility(View.GONE);
            binding.current.setEnabled(false);
        } else if (items.isEmpty()) {
            binding.count.setText(context.getString(R.string.danmaku_content_count_filtered, 0, total));
            binding.empty.setText(R.string.danmaku_content_no_match);
            binding.empty.setVisibility(View.VISIBLE);
            binding.recycler.setVisibility(View.GONE);
            binding.current.setEnabled(true);
        } else {
            String countText = TextUtils.isEmpty(query.trim())
                    ? context.getString(R.string.danmaku_content_count, total)
                    : context.getString(R.string.danmaku_content_count_filtered, items.size(), total);
            binding.count.setText(countText);
            binding.empty.setVisibility(View.GONE);
            binding.recycler.setVisibility(View.VISIBLE);
            binding.current.setEnabled(true);
            if (isPlayerAvailable()) {
                int active = adapter.updatePlaybackPosition(player.getPosition());
                if ((follow || locateCurrent) && active >= 0) scrollToPosition(active);
            }
        }
        locateCurrent = false;
        setFollow(follow);
    }

    @Override
    public void onItemClick(@NonNull Danmaku item) {
        if (released || !isPlayerAvailable() || renderedOwner == null) return;
        if (!renderedOwner.matches(player.getPlayer(), player.getKey(), player.getUrl(), player.getDanmakuItems(), player.getPlaybackTraceId())) {
            refresh(true);
            return;
        }
        Player nativePlayer = player.getPlayer();
        if (nativePlayer == null || !nativePlayer.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)
                || !nativePlayer.isCurrentMediaItemSeekable()) return;
        long targetMs = DanmakuContent.seekPosition(item.timeMs, player.getDanmakuTimeOffsetMs(), player.getDuration());
        player.seekTo(targetMs);
        if (onSeekDismiss != null) onSeekDismiss.run();
    }

    private void scrollToPosition(int position) {
        RecyclerView.LayoutManager lm = binding.recycler.getLayoutManager();
        if (lm instanceof LinearLayoutManager linear) {
            int offset = Math.max(0, binding.recycler.getHeight() / 3);
            linear.scrollToPositionWithOffset(position, offset);
        } else {
            binding.recycler.scrollToPosition(position);
        }
    }

    private boolean isPlayerAvailable() {
        return player != null && !player.isReleased();
    }
}
