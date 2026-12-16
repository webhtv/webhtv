package com.fongmi.android.tv.player;

import androidx.media3.common.C;
import androidx.media3.common.ForwardingSimpleBasePlayer;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.common.SimpleBasePlayer;
import androidx.media3.common.util.Util;
import com.google.common.util.concurrent.ListenableFuture;
import java.util.List;

/** Adapts the active live timeshift window onto the locked Media3 SimpleBasePlayer view. */
public class TimeshiftPlayer extends ForwardingSimpleBasePlayer {

    private final TimeshiftPlayback timeshift;
    private final Object windowUid = new Object();

    public TimeshiftPlayer(Player base, TimeshiftPlayback timeshift) {
        super(base);
        this.timeshift = timeshift;
    }

    public void refresh() {
        invalidateState();
    }

    public void updatePlayer(Player base) {
        setPlayer(base);
    }

    @Override
    protected State getState() {
        State state = super.getState();
        if (timeshift == null || !timeshift.isActive()) return state;
        Player wrapped = getPlayer();
        MediaItem currentItem = wrapped.getCurrentMediaItem();
        if (currentItem == null) currentItem = MediaItem.EMPTY;
        long start = timeshift.getWindowStartMs();
        long duration = timeshift.getDuration();
        long durationUs = Util.msToUs(duration);
        // Build directly without state.getPlaylist(): Media3 throws when materializing a finished
        // VOD HLS timeline that has #EXT-X-PROGRAM-DATE-TIME (windowStartTimeMs) with null liveConfiguration.
        MediaItemData item = new MediaItemData.Builder(windowUid)
                .setMediaItem(currentItem)
                .setTracks(wrapped.getCurrentTracks())
                .setMediaMetadata(wrapped.getMediaMetadata())
                .setManifest(wrapped.getCurrentManifest())
                .setLiveConfiguration(MediaItem.LiveConfiguration.UNSET)
                .setIsDynamic(true)
                .setIsSeekable(true)
                .setPresentationStartTimeMs(start)
                .setWindowStartTimeMs(start)
                .setDefaultPositionUs(durationUs)
                .setDurationUs(durationUs)
                .setPositionInFirstPeriodUs(0)
                .setPeriods(List.of())
                .build();
        Player.Commands commands = state.availableCommands.buildUpon().addAll(
                Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
                Player.COMMAND_SEEK_TO_DEFAULT_POSITION,
                Player.COMMAND_SEEK_TO_MEDIA_ITEM,
                Player.COMMAND_SEEK_BACK,
                Player.COMMAND_SEEK_FORWARD).build();
        long pos = timeshift.getPosition();
        long buffered = timeshift.getBufferedPosition();
        State.Builder builder = state.buildUpon()
                .setPlaylist(List.of(item))
                .setCurrentMediaItemIndex(0)
                .setCurrentAd(C.INDEX_UNSET, C.INDEX_UNSET)
                .setAvailableCommands(commands)
                .setContentPositionMs(PositionSupplier.getConstant(pos))
                .setContentBufferedPositionMs(PositionSupplier.getConstant(buffered))
                .setTotalBufferedDurationMs(PositionSupplier.getConstant(Math.max(0, buffered - pos)));
        if (state.hasPositionDiscontinuity) {
            builder.setPositionDiscontinuity(state.positionDiscontinuityReason, pos);
        }
        return builder.build();
    }

    @Override
    protected ListenableFuture<?> handleSeek(int mediaItemIndex, long positionMs, int command) {
        if (timeshift != null && timeshift.isActive()
                && command != Player.COMMAND_SEEK_TO_PREVIOUS
                && command != Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM
                && command != Player.COMMAND_SEEK_TO_NEXT
                && command != Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM) {
            if (command == Player.COMMAND_SEEK_TO_MEDIA_ITEM && mediaItemIndex != 0) {
                return super.handleSeek(mediaItemIndex, positionMs, command);
            }
            if (command == Player.COMMAND_SEEK_TO_DEFAULT_POSITION) {
                return timeshift.seekTo(C.TIME_UNSET);
            }
            return timeshift.seekTo(positionMs);
        }
        return super.handleSeek(mediaItemIndex, positionMs, command);
    }
}
