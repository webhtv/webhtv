package com.fongmi.android.tv.player.exo;

import androidx.media3.common.PlaybackParameters;

/** Application-thread requests and playback-thread readiness share one monotonic generation. */
public final class ExoAudioSpeedTransition {
    public static final class Request {
        private final long generation;
        private final PlaybackParameters parameters;
        private final ExoAudioSpeedTransition owner;

        private Request(long generation, PlaybackParameters parameters, ExoAudioSpeedTransition owner) {
            this.generation = generation;
            this.parameters = parameters;
            this.owner = owner;
        }

        public long generation() { return generation; }
        public PlaybackParameters parameters() { return parameters; }
        public boolean isCurrent() { return owner.isCurrent(this); }
    }

    private long generation;
    private boolean pending;

    public synchronized Request request(PlaybackParameters parameters) {
        return new Request(++generation, parameters, this);
    }

    public synchronized boolean isCurrent(Request request) {
        return request.owner == this && request.generation() == generation;
    }

    public synchronized void begin(Request request) {
        if (isCurrent(request)) pending = true;
    }

    public synchronized boolean complete(Request request) {
        if (!isCurrent(request)) return false;
        pending = false;
        return true;
    }

    public synchronized boolean pending() {
        return pending;
    }

    public synchronized void invalidate() {
        generation++;
        pending = false;
    }
}
