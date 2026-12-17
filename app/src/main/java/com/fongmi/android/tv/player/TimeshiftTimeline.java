package com.fongmi.android.tv.player;

import androidx.media3.common.C;

import com.fongmi.android.tv.bean.Timeshift;

import java.util.function.LongSupplier;

final class TimeshiftTimeline {
    private final Timeshift config;
    private final LongSupplier clock;

    TimeshiftTimeline(Timeshift config, LongSupplier clock) {
        this.config = config;
        this.clock = clock;
    }

    long now() {
        return clock.getAsLong();
    }

    long getStart() {
        return config.getStart(now());
    }

    long getEnd() {
        return now();
    }

    long getDuration() {
        return Math.max(0, getEnd() - getStart());
    }

    long clampPosition(long positionMs) {
        return Math.max(0, Math.min(positionMs, getDuration()));
    }

    long getSeekEpoch(long positionMs) {
        if (positionMs == C.TIME_UNSET || positionMs >= getDuration()) return 0;
        return getStart() + clampPosition(positionMs);
    }

    long toWindowPosition(long epochMs) {
        return clampPosition(epochMs - getStart());
    }
}
