package com.fongmi.android.tv.ui.dialog;

import android.content.Context;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.inputmethod.EditorInfo;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.ViewCompat;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.Player;
import androidx.media3.common.Tracks;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.DialogDanmakuContentBinding;
import com.fongmi.android.tv.player.PlayerManager;
import com.fongmi.android.tv.player.subtitle.SubtitleReader;
import com.fongmi.android.tv.player.subtitle.SubtitleSelection;
import com.fongmi.android.tv.player.subtitle.SubtitleSource;
import com.fongmi.android.tv.player.subtitle.SubtitleTimeline;
import com.fongmi.android.tv.ui.custom.SpaceItemDecoration;
import com.fongmi.android.tv.utils.KeyUtil;
import com.fongmi.android.tv.utils.Util;

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

final class SubtitleContentPanel implements SubtitleContentAdapter.OnItemClickListener {

    private static final long TICK_INTERVAL_MS = 500L;
    private static final long FILTER_DEBOUNCE_MS = 180L;

    interface ReaderSession {
        List<SubtitleTimeline.Cue> load(SubtitleSource source) throws IOException;
        void cancel();
    }

    interface ReaderFactory {
        ReaderSession create();
    }

    private enum State {
        IDLE, LOADING, NO_TRACK, UNSUPPORTED, EMPTY, FAILED, CONTENT
    }

    private record LoadOutcome(State state, List<SubtitleTimeline.Row> rows) {
    }

    private final DialogDanmakuContentBinding binding;
    @Nullable private final PlayerManager player;
    @Nullable private final Runnable onSeekDismiss;
    private final SubtitleContentAdapter adapter;
    private final Executor executor;
    private final boolean ownsExecutor;
    private final ReaderFactory readerFactory;
    private final Runnable tickRunnable = this::onTick;
    private final Runnable filterRunnable = this::applyFilter;
    private final Runnable playbackTraceListener = () -> refresh(false);
    private final ViewTreeObserver.OnGlobalFocusChangeListener focusListener = this::onGlobalFocusChanged;

    @Nullable private Object observedPlayer;
    @Nullable private String observedPlaybackId;
    @Nullable private SubtitleSelection inFlightSelection;
    @Nullable private SubtitleSelection loadedSelection;
    @Nullable private ReaderSession activeReader;
    private List<SubtitleTimeline.Row> allRows = Collections.emptyList();
    private State state = State.IDLE;
    private boolean loadedHasSelectedTextTrack;
    private long renderedOffsetMs;
    private String keyword = "";
    private boolean follow = true;
    private boolean running;
    private boolean released;
    private boolean traceListenerRegistered;
    private boolean locateCurrent;
    private boolean suppressTextEvents;
    private volatile int loadGeneration;

    SubtitleContentPanel(@NonNull DialogDanmakuContentBinding binding, @Nullable PlayerManager player, @Nullable Runnable onSeekDismiss) {
        this(binding, player, onSeekDismiss, createDefaultExecutor(), true, SubtitleContentPanel::createDefaultReader);
    }

    SubtitleContentPanel(@NonNull DialogDanmakuContentBinding binding, @Nullable PlayerManager player, @Nullable Runnable onSeekDismiss, @NonNull Executor executor) {
        this(binding, player, onSeekDismiss, executor, false, SubtitleContentPanel::createDefaultReader);
    }

    SubtitleContentPanel(@NonNull DialogDanmakuContentBinding binding, @Nullable PlayerManager player, @Nullable Runnable onSeekDismiss, @NonNull Executor executor, @NonNull ReaderFactory readerFactory) {
        this(binding, player, onSeekDismiss, executor, false, readerFactory);
    }

    private SubtitleContentPanel(@NonNull DialogDanmakuContentBinding binding, @Nullable PlayerManager player, @Nullable Runnable onSeekDismiss, @NonNull Executor executor, boolean ownsExecutor, @NonNull ReaderFactory readerFactory) {
        this.binding = binding;
        this.player = player;
        this.onSeekDismiss = onSeekDismiss;
        this.executor = executor;
        this.ownsExecutor = ownsExecutor;
        this.readerFactory = readerFactory;
        this.adapter = new SubtitleContentAdapter(this);
    }

    private static ExecutorService createDefaultExecutor() {
        return new ThreadPoolExecutor(0, 1, 15, TimeUnit.SECONDS, new ArrayBlockingQueue<>(1), runnable -> {
            Thread thread = new Thread(runnable, "SubtitleContent");
            thread.setDaemon(true);
            return thread;
        }, new ThreadPoolExecutor.DiscardOldestPolicy());
    }

    private static ReaderSession createDefaultReader() {
        SubtitleReader reader = new SubtitleReader();
        return new ReaderSession() {
            @Override public List<SubtitleTimeline.Cue> load(SubtitleSource source) throws IOException {
                return reader.load(source);
            }
            @Override public void cancel() {
                reader.cancel();
            }
        };
    }

    void bind() {
        released = false;
        Context context = binding.getRoot().getContext();
        binding.title.setText(R.string.subtitle_content_title);
        binding.keyword.setHint(R.string.subtitle_content_search_hint);
        binding.clear.setContentDescription(context.getString(R.string.subtitle_content_clear));
        binding.recycler.setItemAnimator(null);
        binding.recycler.setHasFixedSize(false);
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
                applyFilter();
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
        if (isPlayerAvailable() && !traceListenerRegistered) {
            traceListenerRegistered = true;
            player.addPlaybackTraceListener(playbackTraceListener);
        }
        setFollow(true);
        refresh(false);
    }

    void start() {
        if (released) return;
        running = true;
        refresh(false);
        onTick();
    }

    void stop() {
        running = false;
        App.removeCallbacks(tickRunnable, filterRunnable);
        cancelActiveLoad();
    }

    void release() {
        if (released) return;
        released = true;
        stop();
        if (traceListenerRegistered && player != null) {
            traceListenerRegistered = false;
            player.removePlaybackTraceListener(playbackTraceListener);
        }
        binding.recycler.getViewTreeObserver().removeOnGlobalFocusChangeListener(focusListener);
        binding.empty.setOnClickListener(null);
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
        applyFilter();
    }

    void retry() {
        if (released) return;
        refresh(true);
    }

    private void onTick() {
        if (released || !running) return;
        if (isPlayerAvailable()) {
            refresh(false);
            if (state == State.CONTENT && adapter.getItemCount() > 0) {
                updateOffsetIfChanged(player.getTextOffsetMs());
                int previous = adapter.getActiveIndex();
                int active = adapter.updatePlaybackPosition(player.getPosition());
                if (follow && active >= 0 && active != previous) scrollToPosition(active);
            }
        }
        App.post(tickRunnable, TICK_INTERVAL_MS);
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
        applyFilter();
        if (adapter.getItemCount() > 0) binding.recycler.requestFocus();
        else if (state == State.FAILED && binding.empty.isFocusable()) binding.empty.requestFocus();
        return true;
    }

    private void onClearClick(View view) {
        setFilterNow("");
        binding.keyword.requestFocus();
    }

    private void onCurrentClick(View view) {
        if (state == State.FAILED) {
            retry();
            return;
        }
        if (!keyword.isEmpty()) setFilterNow("");
        setFollow(true);
        locateCurrent = true;
        if (isPlayerAvailable() && state == State.CONTENT && adapter.getItemCount() > 0) {
            long positionMs = player.getPosition();
            int active = adapter.updatePlaybackPosition(positionMs);
            int target = active >= 0 ? active : adapter.nearestIndex(positionMs);
            if (target >= 0) scrollToPosition(target);
            locateCurrent = false;
        }
        refresh(false);
    }

    private void onGlobalFocusChanged(View oldFocus, View newFocus) {
        if (released || newFocus == null) return;
        if (isDescendantOf(newFocus, binding.recycler)) setFollow(false);
    }

    private static boolean isDescendantOf(View view, View ancestor) {
        for (ViewParent parent = view.getParent(); parent != null; parent = parent.getParent()) {
            if (parent == ancestor) return true;
        }
        return false;
    }

    private void setFollow(boolean enabled) {
        this.follow = enabled;
        updateFollowButton();
    }

    private void updateFollowButton() {
        Context context = binding.getRoot().getContext();
        if (state == State.FAILED) {
            binding.current.setEnabled(true);
            binding.current.setSelected(false);
            binding.current.setText(R.string.subtitle_content_retry);
            setStateDescription(context.getString(R.string.subtitle_content_retry));
            return;
        }
        binding.current.setSelected(follow && binding.current.isEnabled());
        binding.current.setText(follow ? R.string.subtitle_content_following : R.string.subtitle_content_browsing);
        setStateDescription(context.getString(follow ? R.string.subtitle_content_following : R.string.subtitle_content_browsing));
    }

    private void setStateDescription(String stateDesc) {
        if (!TextUtils.equals(ViewCompat.getStateDescription(binding.current), stateDesc)) {
            ViewCompat.setStateDescription(binding.current, stateDesc);
        }
    }

    void refresh(boolean force) {
        if (released) return;
        if (!isPlayerAvailable()) {
            cancelActiveLoad();
            resetLoadedState();
            showStaticState(State.NO_TRACK);
            return;
        }
        SubtitleSelection selection = player.getSubtitleSelection();
        if (selection == null) {
            cancelActiveLoad();
            resetLoadedState();
            showStaticState(State.NO_TRACK);
            return;
        }
        long offsetMs = player.getTextOffsetMs();
        boolean mediaChanged = observedPlaybackId != null
                && (selection.player() != observedPlayer || !Objects.equals(selection.playbackId(), observedPlaybackId));
        observedPlayer = selection.player();
        observedPlaybackId = selection.playbackId();
        if (mediaChanged) {
            clearKeywordQuietly();
            setFollow(true);
        }
        if (!force && inFlightSelection != null && Objects.equals(selection, inFlightSelection)) {
            return;
        }
        boolean noExternalSources = selection.primary() == null && selection.secondary() == null;
        boolean selectedTextTrack = noExternalSources && hasSelectedTextTrack();
        if (!force && loadedSelection != null && Objects.equals(selection, loadedSelection)
                && (!noExternalSources || selectedTextTrack == loadedHasSelectedTextTrack)) {
            updateOffsetIfChanged(offsetMs);
            return;
        }
        cancelActiveLoad();
        resetLoadedState();
        renderedOffsetMs = offsetMs;
        if (noExternalSources) {
            loadedSelection = selection;
            loadedHasSelectedTextTrack = selectedTextTrack;
            showStaticState(selectedTextTrack ? State.UNSUPPORTED : State.NO_TRACK);
            return;
        }
        SubtitleSource loadPrimary = isSupportedSource(selection.primary()) ? selection.primary() : null;
        SubtitleSource loadSecondary = isSupportedSource(selection.secondary()) ? selection.secondary() : null;
        if (loadPrimary == null && loadSecondary == null) {
            loadedSelection = selection;
            showStaticState(State.UNSUPPORTED);
            return;
        }
        int token = ++loadGeneration;
        ReaderSession reader = readerFactory.create();
        activeReader = reader;
        inFlightSelection = selection;
        showStaticState(State.LOADING);
        executor.execute(() -> {
            if (released || token != loadGeneration) return;
            LoadOutcome outcome = loadTracks(reader, loadPrimary, loadSecondary, token);
            if (released || token != loadGeneration) return;
            App.post(() -> applyLoadedResult(token, selection, outcome));
        });
    }

    private LoadOutcome loadTracks(ReaderSession reader, @Nullable SubtitleSource primary, @Nullable SubtitleSource secondary, int token) {
        List<SubtitleTimeline.Cue> primaryCues = Collections.emptyList();
        List<SubtitleTimeline.Cue> secondaryCues = Collections.emptyList();
        boolean anySucceeded = false;
        if (primary != null) {
            try {
                List<SubtitleTimeline.Cue> loaded = reader.load(primary);
                if (loaded != null) primaryCues = loaded;
                anySucceeded = true;
            } catch (IOException | RuntimeException ignored) {
            }
        }
        if (released || token != loadGeneration) return new LoadOutcome(State.IDLE, Collections.emptyList());
        if (secondary != null) {
            try {
                List<SubtitleTimeline.Cue> loaded = reader.load(secondary);
                if (loaded != null) secondaryCues = loaded;
                anySucceeded = true;
            } catch (IOException | RuntimeException ignored) {
            }
        }
        if (released || token != loadGeneration) return new LoadOutcome(State.IDLE, Collections.emptyList());
        if (!anySucceeded) return new LoadOutcome(State.FAILED, Collections.emptyList());
        List<SubtitleTimeline.Row> merged = SubtitleTimeline.merge(primaryCues, secondaryCues);
        if (merged.isEmpty()) return new LoadOutcome(State.EMPTY, Collections.emptyList());
        return new LoadOutcome(State.CONTENT, merged);
    }

    private void applyLoadedResult(int token, SubtitleSelection selection, LoadOutcome outcome) {
        if (released || token != loadGeneration) return;
        activeReader = null;
        inFlightSelection = null;
        if (!isPlayerAvailable()) {
            resetLoadedState();
            showStaticState(State.NO_TRACK);
            return;
        }
        SubtitleSelection current = player.getSubtitleSelection();
        if (!Objects.equals(selection, current)) {
            refresh(false);
            return;
        }
        loadedSelection = selection;
        loadedHasSelectedTextTrack = false;
        renderedOffsetMs = player.getTextOffsetMs();
        allRows = outcome.rows();
        if (outcome.state() != State.CONTENT) {
            showStaticState(outcome.state());
            return;
        }
        state = State.CONTENT;
        applyFilter();
    }

    private void applyFilter() {
        if (released || state != State.CONTENT) return;
        clearEmptyRetryAction();
        List<SubtitleTimeline.Row> filtered = SubtitleTimeline.filter(allRows, keyword);
        int total = allRows.size();
        adapter.setItems(filtered, keyword, renderedOffsetMs);
        Context context = binding.getRoot().getContext();
        if (filtered.isEmpty()) {
            binding.count.setText(context.getString(R.string.subtitle_content_count_filtered, 0, total));
            binding.empty.setText(R.string.subtitle_content_no_match);
            binding.empty.setVisibility(View.VISIBLE);
            binding.recycler.setVisibility(View.GONE);
            binding.current.setEnabled(true);
        } else {
            String countText = TextUtils.isEmpty(keyword.trim())
                    ? context.getString(R.string.subtitle_content_count, total)
                    : context.getString(R.string.subtitle_content_count_filtered, filtered.size(), total);
            binding.count.setText(countText);
            binding.empty.setVisibility(View.GONE);
            binding.recycler.setVisibility(View.VISIBLE);
            binding.current.setEnabled(true);
            if (isPlayerAvailable()) {
                long positionMs = player.getPosition();
                int active = adapter.updatePlaybackPosition(positionMs);
                if (follow || locateCurrent) {
                    int target = active >= 0 ? active : (locateCurrent ? adapter.nearestIndex(positionMs) : -1);
                    if (target >= 0) scrollToPosition(target);
                }
            }
        }
        locateCurrent = false;
        updateFollowButton();
    }

    private void showStaticState(State nextState) {
        this.state = nextState;
        binding.count.setText("");
        binding.recycler.setVisibility(View.GONE);
        binding.empty.setVisibility(View.VISIBLE);
        if (nextState == State.FAILED) {
            binding.empty.setText(R.string.subtitle_content_load_failed);
            binding.empty.setClickable(true);
            binding.empty.setFocusable(true);
            binding.empty.setOnClickListener(view -> retry());
            updateFollowButton();
            return;
        }
        clearEmptyRetryAction();
        binding.current.setEnabled(false);
        switch (nextState) {
            case LOADING -> binding.empty.setText(R.string.subtitle_content_loading);
            case UNSUPPORTED -> binding.empty.setText(R.string.subtitle_content_unsupported);
            case EMPTY -> binding.empty.setText(R.string.subtitle_content_empty);
            default -> binding.empty.setText(R.string.subtitle_content_no_track);
        }
        updateFollowButton();
    }

    private void clearEmptyRetryAction() {
        binding.empty.setClickable(false);
        binding.empty.setFocusable(false);
        binding.empty.setOnClickListener(null);
    }

    private void updateOffsetIfChanged(long offsetMs) {
        if (offsetMs == renderedOffsetMs) return;
        renderedOffsetMs = offsetMs;
        if (state == State.CONTENT) {
            adapter.setTimeOffsetMs(offsetMs);
            if (isPlayerAvailable()) {
                int active = adapter.updatePlaybackPosition(player.getPosition());
                if (follow && active >= 0) scrollToPosition(active);
            }
        }
    }

    private void clearKeywordQuietly() {
        if (keyword.isEmpty()) return;
        App.removeCallbacks(filterRunnable);
        suppressTextEvents = true;
        binding.keyword.setText("");
        suppressTextEvents = false;
        keyword = "";
        binding.clear.setVisibility(View.GONE);
    }

    private void cancelActiveLoad() {
        loadGeneration++;
        ReaderSession reader = activeReader;
        activeReader = null;
        inFlightSelection = null;
        if (reader != null) reader.cancel();
    }

    private void resetLoadedState() {
        loadedSelection = null;
        loadedHasSelectedTextTrack = false;
        allRows = Collections.emptyList();
        adapter.setItems(Collections.emptyList(), keyword, renderedOffsetMs);
    }

    @Override
    public void onItemClick(@NonNull SubtitleTimeline.Row row) {
        if (released || !isPlayerAvailable() || loadedSelection == null || state != State.CONTENT) return;
        SubtitleSelection current = player.getSubtitleSelection();
        if (!Objects.equals(loadedSelection, current)) {
            refresh(false);
            return;
        }
        Player nativePlayer = player.getPlayer();
        if (nativePlayer == null || !nativePlayer.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)
                || !nativePlayer.isCurrentMediaItemSeekable()) return;
        long targetMs = seekPosition(row.startMs(), player.getTextOffsetMs(), player.getDuration());
        player.seekTo(targetMs);
        if (onSeekDismiss != null) onSeekDismiss.run();
    }

    static long seekPosition(long cueStartMs, long textOffsetMs, long durationMs) {
        long shifted = saturatingAdd(cueStartMs, textOffsetMs);
        if (shifted <= 0L) return 0L;
        if (durationMs > 0L && shifted > durationMs) return durationMs;
        return shifted;
    }

    static long unshiftedPosition(long positionMs, long textOffsetMs) {
        long diff = positionMs - textOffsetMs;
        if (((positionMs ^ textOffsetMs) & (positionMs ^ diff)) < 0L) {
            return textOffsetMs >= 0L ? Long.MIN_VALUE : Long.MAX_VALUE;
        }
        return diff;
    }

    private static long saturatingAdd(long a, long b) {
        long sum = a + b;
        if (((a ^ sum) & (b ^ sum)) < 0L) return b >= 0L ? Long.MAX_VALUE : Long.MIN_VALUE;
        return sum;
    }

    private static boolean isSupportedSource(@Nullable SubtitleSource source) {
        if (source == null) return false;
        String mime = source.mimeType();
        return MimeTypes.APPLICATION_SUBRIP.equals(mime)
                || MimeTypes.TEXT_SSA.equals(mime)
                || MimeTypes.TEXT_VTT.equals(mime)
                || MimeTypes.APPLICATION_TTML.equals(mime);
    }

    private boolean hasSelectedTextTrack() {
        if (!isPlayerAvailable()) return false;
        Tracks tracks = player.getCurrentTracks();
        if (tracks == null) return false;
        for (Tracks.Group group : tracks.getGroups()) {
            if (group.getType() != C.TRACK_TYPE_TEXT) continue;
            for (int i = 0; i < group.length; i++) {
                Format format = group.getTrackFormat(i);
                if (player.isPrimarySubtitleSelected(format) || player.isSecondarySubtitleSelected(format) || group.isTrackSelected(i)) {
                    return true;
                }
            }
        }
        return false;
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
