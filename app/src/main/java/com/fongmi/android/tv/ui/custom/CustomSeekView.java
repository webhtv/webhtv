package com.fongmi.android.tv.ui.custom;

import android.content.Context;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.common.util.Util;
import androidx.media3.ui.DefaultTimeBar;
import androidx.media3.ui.TimeBar;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.player.cache.PlaybackDiskBufferStore;
import com.github.catvod.crawler.SpiderDebug;

import java.util.Formatter;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

public class CustomSeekView extends FrameLayout implements Player.Listener, TimeBar.OnScrubListener {

    public interface SeekListener {
        /** @param targetMs 本次跳转的目标位置，供宿主用「位置是否真到目标」判定生效。 */
        void onSeekStarted(long targetMs);

        /** 上游的「只知道开始了、不知道目标」入口，转发成带目标位置的那一个。 */
        default void onSeekStarted() {
            onSeekStarted(C.TIME_UNSET);
        }

        default void onSeekDispatched() {}
    }

    private static final String TAG = "CustomSeekView";
    private static final int MAX_UPDATE_INTERVAL_MS = 1000;
    private static final int MIN_UPDATE_INTERVAL_MS = 200;
    private static final long DISK_RANGE_GAP_TOLERANCE_MS = 2000;
    private static final long PAUSED_BUFFER_LOG_INTERVAL_MS = 5000;
    private static final long DURATION_FALLBACK_LOG_INTERVAL_MS = 5000;
    private static final long SEEK_POSITION_TOLERANCE_MS = 1500;
    private static final long SEEK_POSITION_HOLD_TIMEOUT_MS = 30000;

    private final StringBuilder timeBuilder = new StringBuilder();
    private final Formatter timeFormatter = new Formatter(timeBuilder, Locale.getDefault());
    private final TextView positionView;
    private final TextView durationView;
    private final DefaultTimeBar timeBar;
    private final Runnable runnable;
    private long currentDuration;
    private long currentPosition;
    private long currentBuffered;
    private boolean scrubbing;
    private boolean attached;
    private Player player;
    private SeekListener seekListener;
    private Player progressPlayer;
    private LongSupplier durationFallback;
    private long lastDurationFallbackLogAtMs;
    private long lastPausedBufferLogAtMs;
    private long lastPausedBufferedPosition;
    private long lastBufferReadLogAtMs;
    private long lastBufferReadEffectiveMs = -1;
    private long pendingSeekPosition = C.TIME_UNSET;
    private long pendingSeekOrigin = C.TIME_UNSET;
    private long pendingSeekDeadlineMs;

    public CustomSeekView(Context context) {
        this(context, null);
    }

    public CustomSeekView(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public CustomSeekView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        LayoutInflater.from(context).inflate(R.layout.view_control_seek, this);
        positionView = findViewById(R.id.position);
        durationView = findViewById(R.id.duration);
        timeBar = findViewById(R.id.timeBar);
        runnable = this::updateProgress;
        timeBar.addListener(this);
        // Make this view focusable and delegate to timeBar
        setFocusable(true);
        setFocusableInTouchMode(false);
        setDescendantFocusability(ViewGroup.FOCUS_BEFORE_DESCENDANTS);
        resetView();
    }

    public void setPlayer(Player player) {
        if (this.player != null) this.player.removeListener(this);
        clearPendingSeek();
        this.player = player;
        if (player != null) player.addListener(this);
        if (attached) updateTimeline();
    }

    public void setSeekListener(SeekListener seekListener) {
        this.seekListener = seekListener;
    }

    /**
     * Supplies the last known total duration while the engine has not published
     * one yet. A positive engine duration always wins over this fallback.
     * A {@code null} supplier or a returned value {@code <= 0} means no fallback.
     */
    public void setDurationFallback(@Nullable LongSupplier durationFallback) {
        this.durationFallback = durationFallback;
        lastDurationFallbackLogAtMs = 0;
        if (attached) updateTimeline();
    }

    /**
     * Uses the in-process engine for timeline reads while commands continue to
     * go through the MediaController. MediaSession does not continuously send
     * buffered-position-only changes while playback is paused, which otherwise
     * leaves native-player buffer bars stale until playback resumes.
     */
    public void setProgressPlayer(@Nullable Player progressPlayer) {
        if (this.progressPlayer == progressPlayer) return;
        this.progressPlayer = progressPlayer;
        lastPausedBufferLogAtMs = 0;
        lastPausedBufferedPosition = 0;
        if (SpiderDebug.isEnabled()) {
            SpiderDebug.log("playback-progress", "action=bind source=%s",
                    progressPlayer == null ? "controller" : "direct-engine");
        }
        if (attached) updateTimeline();
    }

    @Nullable
    private Player getProgressPlayer() {
        return progressPlayer != null ? progressPlayer : player;
    }

    private String stringToTime(long time) {
        return Util.getStringForTime(timeBuilder, timeFormatter, time);
    }

    private long resolveDuration(Player progress) {
        long duration = progress.getDuration();
        if (duration > 0) return duration;
        LongSupplier fallbackSource = durationFallback;
        if (fallbackSource == null) return 0;
        long fallback;
        try {
            fallback = fallbackSource.getAsLong();
        } catch (Throwable ignored) {
            return 0;
        }
        if (fallback <= 0) return 0;
        long now = SystemClock.elapsedRealtime();
        if (SpiderDebug.isEnabled() && now - lastDurationFallbackLogAtMs >= DURATION_FALLBACK_LOG_INTERVAL_MS) {
            lastDurationFallbackLogAtMs = now;
            SpiderDebug.log("playback-progress", "action=duration-fallback source=%s durationMs=%d",
                    progress == player ? "controller" : "direct-engine", fallback);
        }
        return fallback;
    }

    private void updateTimeline() {
        Player progress = getProgressPlayer();
        if (!attached || progress == null) return;
        long duration = resolveDuration(progress);
        currentDuration = duration;
        setKeyTimeIncrement(duration);
        timeBar.setDuration(duration);
        durationView.setText(stringToTime(duration));
        updateProgress();
    }

    private void updateProgress() {
        removeCallbacks(runnable);
        Player progress = getProgressPlayer();
        if (!attached || progress == null) return;
        long reportedPosition = Math.max(0, progress.getCurrentPosition());
        long position = stableSeekPosition(reportedPosition);
        if (progress.getDuration() >= 0 && !progress.isCurrentMediaItemLive() && !progress.isPlayingAd())
            position = Math.min(position, progress.getDuration());
        long buffered = effectiveBufferedPosition(progress);
        long duration = resolveDuration(progress);
        if (duration != currentDuration) {
            currentDuration = duration;
            setKeyTimeIncrement(duration);
            timeBar.setDuration(duration);
            durationView.setText(stringToTime(duration));
        }
        if (position != currentPosition) {
            currentPosition = position;
            if (!scrubbing) {
                timeBar.setPosition(position);
                positionView.setText(stringToTime(position));
            }
        }
        if (buffered != currentBuffered) {
            currentBuffered = buffered;
            timeBar.setBufferedPosition(buffered);
        }
        logPausedBufferProgress(progress, position, buffered);
        if (progress.isPlaying()) {
            postDelayed(runnable, delayMs(progress, position));
        } else {
            postDelayed(runnable, MAX_UPDATE_INTERVAL_MS);
        }
    }

    private long effectiveBufferedPosition(Player progress) {
        long buffered = Math.max(0, progress.getBufferedPosition());
        String mediaKey = PlaybackDiskBufferStore.mediaKey(progress.getCurrentMediaItem());
        long diskBuffered = PlaybackDiskBufferStore.process().contiguousEnd(
                mediaKey, buffered, DISK_RANGE_GAP_TOLERANCE_MS);
        long effective = Math.max(buffered, diskBuffered);
        long duration = resolveDuration(progress);
        long bounded = duration > 0 ? Math.min(effective, duration) : effective;
        long now = SystemClock.elapsedRealtime();
        if (SpiderDebug.isEnabled()
                && (bounded != lastBufferReadEffectiveMs
                || now - lastBufferReadLogAtMs >= PAUSED_BUFFER_LOG_INTERVAL_MS)) {
            lastBufferReadLogAtMs = now;
            lastBufferReadEffectiveMs = bounded;
            SpiderDebug.log("playback-progress",
                    "action=buffer-read source=%s positionMs=%d nativeBufferedMs=%d diskBufferedMs=%d effectiveBufferedMs=%d key=%s",
                    progress == player ? "controller" : "direct-engine",
                    Math.max(0, progress.getCurrentPosition()), buffered, diskBuffered, bounded,
                    Integer.toHexString(mediaKey == null ? 0 : mediaKey.hashCode()));
        }
        return bounded;
    }

    private void logPausedBufferProgress(Player progress, long position, long buffered) {
        if (progress.isPlaying() || buffered <= lastPausedBufferedPosition) return;
        long now = SystemClock.elapsedRealtime();
        if (lastPausedBufferLogAtMs > 0
                && now - lastPausedBufferLogAtMs < PAUSED_BUFFER_LOG_INTERVAL_MS) return;
        lastPausedBufferLogAtMs = now;
        lastPausedBufferedPosition = buffered;
        if (SpiderDebug.isEnabled()) {
            SpiderDebug.log("playback-progress",
                    "mode=paused source=%s positionMs=%d bufferedPositionMs=%d bufferedDurationMs=%d",
                    progress == player ? "controller" : "direct-engine",
                    position, buffered, Math.max(0, buffered - position));
        }
    }

    private void resetView() {
        clearPendingSeek();
        positionView.setText("00:00");
        durationView.setText("00:00");
        timeBar.setPosition(currentPosition = 0);
        timeBar.setDuration(currentDuration = 0);
        timeBar.setBufferedPosition(currentBuffered = 0);
    }

    private void setKeyTimeIncrement(long duration) {
        if (duration > TimeUnit.HOURS.toMillis(3)) {
            timeBar.setKeyTimeIncrement(TimeUnit.MINUTES.toMillis(5));
        } else if (duration > TimeUnit.MINUTES.toMillis(30)) {
            timeBar.setKeyTimeIncrement(TimeUnit.MINUTES.toMillis(1));
        } else if (duration > TimeUnit.MINUTES.toMillis(15)) {
            timeBar.setKeyTimeIncrement(TimeUnit.SECONDS.toMillis(30));
        } else if (duration > TimeUnit.MINUTES.toMillis(10)) {
            timeBar.setKeyTimeIncrement(TimeUnit.SECONDS.toMillis(15));
        } else if (duration > 0) {
            timeBar.setKeyTimeIncrement(TimeUnit.SECONDS.toMillis(10));
        }
    }

    private long delayMs(Player progress, long position) {
        float speed = progress.getPlaybackParameters().speed;
        long mediaTimeUntilNextFullSecondMs = 1000 - position % 1000;
        long mediaTimeDelayMs = Math.min(timeBar.getPreferredUpdateDelay(), mediaTimeUntilNextFullSecondMs);
        long delayMs = (long) (mediaTimeDelayMs / Math.max(speed, 0.1f));
        return Util.constrainValue(delayMs, MIN_UPDATE_INTERVAL_MS, MAX_UPDATE_INTERVAL_MS);
    }

    private void seekToTimeBarPosition(long positionMs) {
        Player commandPlayer = player;
        if (commandPlayer == null) {
            updateProgress();
            return;
        }
        if (seekListener != null) seekListener.onSeekStarted(positionMs);
        beginPendingSeek(positionMs);
        SpiderDebug.log("playback-seek", "phase=command_dispatch source=time_bar fromMs=%d targetMs=%d",
                pendingSeekOrigin, positionMs);
        commandPlayer.seekTo(positionMs);
        if (seekListener != null) seekListener.onSeekDispatched();
        updateProgress();
        commandPlayer.play();
    }

    public void previewSeekPosition(long positionMs) {
        Player progress = getProgressPlayer();
        long duration = currentDuration > 0 ? currentDuration : progress == null ? 0 : Math.max(0, progress.getDuration());
        long position = duration > 0 ? Util.constrainValue(positionMs, 0, duration) : Math.max(0, positionMs);
        removeCallbacks(runnable);
        if (!scrubbing) clearPendingSeek();
        scrubbing = true;
        timeBar.setPosition(position);
        positionView.setText(stringToTime(position));
    }

    /**
     * 任意跳转（原生快进、点缩略图、续播补跳）都先把屏显钉在目标点。
     *
     * <p>引擎在 seek 期间有一段时间会报 0，界面据此刷新就会看到「转圈时当前时间变 00:00、
     * 转完才跳回目标」。这里复用已有的 pending 机制，把屏显锁住，直到引擎真正到位或超时。</p>
     */
    public void pinSeekPosition(long positionMs) {
        Player progress = getProgressPlayer();
        long duration = currentDuration > 0 ? currentDuration : progress == null ? 0 : Math.max(0, progress.getDuration());
        long position = duration > 0 ? Util.constrainValue(positionMs, 0, duration) : Math.max(0, positionMs);
        scrubbing = false;
        beginPendingSeek(position);
        removeCallbacks(runnable);
        postDelayed(runnable, MIN_UPDATE_INTERVAL_MS);
    }

    public void commitSeekPreview(long positionMs) {
        Player progress = getProgressPlayer();
        long duration = currentDuration > 0 ? currentDuration : progress == null ? 0 : Math.max(0, progress.getDuration());
        long position = duration > 0 ? Util.constrainValue(positionMs, 0, duration) : Math.max(0, positionMs);
        scrubbing = false;
        beginPendingSeek(position);
        removeCallbacks(runnable);
        postDelayed(runnable, MIN_UPDATE_INTERVAL_MS);
    }

    private void beginPendingSeek(long targetPosition) {
        Player progress = getProgressPlayer();
        long origin = progress == null ? currentPosition : Math.max(0, progress.getCurrentPosition());
        pendingSeekOrigin = origin;
        pendingSeekPosition = Math.max(0, targetPosition);
        pendingSeekDeadlineMs = SystemClock.elapsedRealtime() + SEEK_POSITION_HOLD_TIMEOUT_MS;
        currentPosition = pendingSeekPosition;
        timeBar.setPosition(pendingSeekPosition);
        positionView.setText(stringToTime(pendingSeekPosition));
    }

    private long stableSeekPosition(long reportedPosition) {
        if (pendingSeekPosition == C.TIME_UNSET) return reportedPosition;
        if (SystemClock.elapsedRealtime() >= pendingSeekDeadlineMs || hasReachedPendingSeek(reportedPosition)) {
            clearPendingSeek();
            return reportedPosition;
        }
        return pendingSeekPosition;
    }

    private boolean hasReachedPendingSeek(long reportedPosition) {
        long delta = pendingSeekPosition - pendingSeekOrigin;
        if (Math.abs(delta) <= SEEK_POSITION_TOLERANCE_MS) {
            return Math.abs(reportedPosition - pendingSeekPosition) <= SEEK_POSITION_TOLERANCE_MS;
        }
        if (delta > 0) return reportedPosition >= pendingSeekPosition - SEEK_POSITION_TOLERANCE_MS;
        return reportedPosition <= pendingSeekPosition + SEEK_POSITION_TOLERANCE_MS;
    }

    private void clearPendingSeek() {
        pendingSeekPosition = C.TIME_UNSET;
        pendingSeekOrigin = C.TIME_UNSET;
        pendingSeekDeadlineMs = 0;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        attached = true;
        // Sync focus navigation from parent to timeBar
        int nextFocusUpId = getNextFocusUpId();
        int nextFocusDownId = getNextFocusDownId();
        Log.d(TAG, "onAttachedToWindow - nextFocusUpId: " + nextFocusUpId + ", nextFocusDownId: " + nextFocusDownId);
        if (nextFocusUpId != NO_ID) {
            timeBar.setNextFocusUpId(nextFocusUpId);
            Log.d(TAG, "Set timeBar nextFocusUpId to: " + nextFocusUpId);
        }
        if (nextFocusDownId != NO_ID) {
            timeBar.setNextFocusDownId(nextFocusDownId);
            Log.d(TAG, "Set timeBar nextFocusDownId to: " + nextFocusDownId);
        }
        updateTimeline();
    }

    @Override
    public boolean requestFocus(int direction, android.graphics.Rect previouslyFocusedRect) {
        Log.d(TAG, "requestFocus called with direction: " + direction);
        // Delegate focus to timeBar
        if (timeBar != null && timeBar.getVisibility() == VISIBLE) {
            return timeBar.requestFocus(direction, previouslyFocusedRect);
        }
        return super.requestFocus(direction, previouslyFocusedRect);
    }

    @Override
    protected void onDetachedFromWindow() {
        attached = false;
        removeCallbacks(runnable);
        super.onDetachedFromWindow();
    }

    @Override
    public void onMediaItemTransition(@Nullable MediaItem mediaItem, int reason) {
        resetView();
    }

    @Override
    public void onScrubStart(@NonNull TimeBar timeBar, long position) {
        clearPendingSeek();
        scrubbing = true;
        positionView.setText(stringToTime(position));
    }

    @Override
    public void onScrubMove(@NonNull TimeBar timeBar, long position) {
        positionView.setText(stringToTime(position));
    }

    @Override
    public void onScrubStop(@NonNull TimeBar timeBar, long position, boolean canceled) {
        scrubbing = false;
        if (!canceled) seekToTimeBarPosition(position);
        else updateProgress();
    }
}
