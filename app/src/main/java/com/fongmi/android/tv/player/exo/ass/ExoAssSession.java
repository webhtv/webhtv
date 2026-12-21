package com.fongmi.android.tv.player.exo.ass;

import android.content.Context;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;
import android.util.Log;
import android.view.Surface;

import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.text.CueGroup;
import androidx.media3.exoplayer.source.MediaPeriod;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.WrappingMediaSource;
import androidx.media3.exoplayer.text.TextRenderer;
import androidx.media3.exoplayer.upstream.Allocator;
import androidx.media3.ui.PlayerView;

import java.io.File;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * One engine-owned, optional ASS session. Playback callbacks only publish bounded input or time.
 * A single lazy worker owns libass, EGL and all native teardown. UI detach retains the full script.
 */
public final class ExoAssSession implements TextRenderer.Observer {
    public enum State { COMPAT, PREPARING, ACTIVE, FALLBACK, DISABLED }

    private static final String TAG = "ExoAss";
    private static final long FRAME_INTERVAL_NS = 16_666_667L;
    private final Context context;
    private final boolean tunneling;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Object lock = new Object();
    private final Runnable workerTask = this::drain;
    private final Runnable uiTask = this::refreshHost;
    private final long[] renderTimes = new long[4096];
    private final long[] uploadTimes = new long[4096];
    private final long[] swapTimes = new long[4096];
    @Nullable private TextRenderer.Stream stream;
    @Nullable private TextRenderer.Stream displayingStream;
    @Nullable private StreamState readingState;
    @Nullable private StreamState displayingState;
    private final IdentityHashMap<AssFontSet, FontOwner> fontOwners = new IdentityHashMap<>();
    private final Map<Long, FontOwner> windowFontOwners = new HashMap<>();
    @Nullable private Format videoFormat;
    @Nullable private byte[] script;
    @Nullable private AssPacketInput packets;
    @Nullable private AssFontSet fonts;
    @Nullable private AssSurfaceHost host;
    @Nullable private Surface surface;
    @Nullable private HandlerThread thread;
    @Nullable private Handler worker;
    private int width, height;
    private long generation, surfaceEpoch, layoutEpoch, policyEpoch, revision, clockVersion;
    private long positionUs = C.TIME_UNSET, textOffsetUs;
    private long handledRevision = -1, handledClock = -1;
    private boolean enabled = true, ended, released, releaseComplete, posted, running, uiPosted;
    private boolean nativeAlive;
    private State state = State.COMPAT;
    private String failure = "";
    private long frames, scripts, staleFrames, maxRenderUs, renderedTimeMs;

    // Worker-only state. None of these fields is accessed by the UI/playback threads.
    private long handle, loadedStream = -1, connectedSurfaceEpoch = -1, renderedRevision = -1;
    private long submittedRevision = -1;
    private volatile long lastStartNs;
    private String fontConfig;
    private AssFontSet.Snapshot loadedFonts;
    private int loadedPacketCount;
    private int slowFrames;
    private final long[] nativeStats = new long[6];

    /** Both ARM flavors package libass; native loading stays lazy until ASS is admitted. */
    public static ExoAssSession createIfEnabled(Context context, boolean tunneling) {
        return new ExoAssSession(context, tunneling);
    }

    ExoAssSession(Context context, boolean tunneling) {
        this.context = context.getApplicationContext();
        this.tunneling = tunneling;
    }

    @Nullable public AssFontSet createMediaFonts() {
        synchronized (lock) {
            return enabled && !released ? new AssFontSet(this::onFontsChanged) : null;
        }
    }

    public MediaSource bindMediaSource(MediaSource source, @Nullable AssFontSet fonts) {
        if (fonts == null) return source;
        synchronized (lock) {
            if (released) {
                fonts.close();
                return source;
            }
            FontOwner owner = new FontOwner(fonts);
            return new FontBoundMediaSource(this, source, owner);
        }
    }

    private void onFontsChanged(AssFontSet changed) {
        synchronized (lock) {
            FontOwner owner = fontOwners.get(changed);
            if (released || owner == null || owner.released) return;
            boolean activeChanged = false;
            for (StreamState slot : new StreamState[]{readingState, displayingState}) {
                if (slot == null || slot.owner != owner) continue;
                AssFontSet.Snapshot snapshot = changed.snapshot();
                String reason = changed.failure();
                boolean changedState = slot.fonts != snapshot
                        || !reason.isEmpty() && !reason.equals(slot.failure);
                slot.fonts = snapshot;
                if (!reason.isEmpty()) slot.failure = reason;
                activeChanged |= slot == displayingState && changedState;
            }
            if (activeChanged) {
                syncDisplayingStateLocked();
                invalidateLocked();
            }
        }
    }

    private void prepareMediaFonts(FontOwner owner) {
        synchronized (lock) {
            if (released) {
                owner.released = true;
                owner.fonts.close();
            } else {
                if (owner.released) {
                    owner.fonts.resetForSourcePreparation();
                    owner.released = false;
                }
                fontOwners.put(owner.fonts, owner);
            }
        }
    }

    private void registerPeriod(FontOwner owner, long windowSequence) {
        synchronized (lock) {
            if (released || owner.released) return;
            owner.periodCounts.merge(windowSequence, 1, Integer::sum);
            windowFontOwners.put(windowSequence, owner);
        }
    }

    private void releasePeriod(FontOwner owner, long windowSequence) {
        synchronized (lock) {
            Integer count = owner.periodCounts.get(windowSequence);
            if (count == null) return;
            if (count > 1) owner.periodCounts.put(windowSequence, count - 1);
            else {
                owner.periodCounts.remove(windowSequence);
                if (windowFontOwners.get(windowSequence) == owner) windowFontOwners.remove(windowSequence);
            }
        }
    }

    private void releaseMediaFonts(FontOwner owner) {
        synchronized (lock) {
            if (owner.released) return;
            boolean activeChanged = false;
            boolean presentationChanged = false;
            for (StreamState slot : new StreamState[]{readingState, displayingState}) {
                if (slot == null || slot.owner != owner) continue;
                AssFontSet.Snapshot snapshot = owner.fonts.snapshot();
                String reason = owner.fonts.failure();
                if (slot == displayingState) presentationChanged = slot.fonts != snapshot
                        || !reason.isEmpty() && !reason.equals(slot.failure);
                slot.fonts = snapshot;
                if (!reason.isEmpty()) slot.failure = reason;
                slot.owner = null;
                activeChanged |= slot == displayingState;
            }
            owner.released = true;
            fontOwners.remove(owner.fonts);
            windowFontOwners.values().removeIf(candidate -> candidate == owner);
            owner.periodCounts.clear();
            owner.fonts.close();
            if (activeChanged) {
                syncDisplayingStateLocked();
                if (presentationChanged) invalidateLocked();
            }
        }
    }

    private static final class FontOwner {
        final AssFontSet fonts;
        final Map<Long, Integer> periodCounts = new HashMap<>();
        boolean released;

        FontOwner(AssFontSet fonts) { this.fonts = fonts; }
    }

    private static final class StreamState {
        final TextRenderer.Stream stream;
        @Nullable FontOwner owner;
        AssFontSet.Snapshot fonts;
        @Nullable byte[] script;
        @Nullable AssPacketInput packets;
        String failure;
        String runtimeFailure = "";

        StreamState(TextRenderer.Stream stream, @Nullable FontOwner owner) {
            this.stream = stream;
            this.owner = owner;
            fonts = owner == null ? AssFontSet.EMPTY : owner.fonts.snapshot();
            failure = owner == null ? "" : owner.fonts.failure();
            packets = isPacketized(stream.format) ? new AssPacketInput() : null;
        }
    }

    private static final class FontBoundMediaSource extends WrappingMediaSource {
        private final ExoAssSession session;
        private final FontOwner owner;
        private final IdentityHashMap<MediaPeriod, Long> periods = new IdentityHashMap<>();

        FontBoundMediaSource(ExoAssSession session, MediaSource source, FontOwner owner) {
            super(source);
            this.session = session;
            this.owner = owner;
        }

        @Override
        protected void prepareSourceInternal() {
            session.prepareMediaFonts(owner);
            try {
                super.prepareSourceInternal();
            } catch (RuntimeException | Error error) {
                session.releaseMediaFonts(owner);
                throw error;
            }
        }

        @Override
        public MediaPeriod createPeriod(MediaSource.MediaPeriodId id, Allocator allocator, long startPositionUs) {
            long sequence = id.windowSequenceNumber;
            session.registerPeriod(owner, sequence);
            try {
                MediaPeriod period = super.createPeriod(id, allocator, startPositionUs);
                periods.put(period, sequence);
                return period;
            } catch (RuntimeException | Error error) {
                session.releasePeriod(owner, sequence);
                throw error;
            }
        }

        @Override
        public void releasePeriod(MediaPeriod period) {
            Long sequence = periods.remove(period);
            try {
                super.releasePeriod(period);
            } finally {
                if (sequence != null) session.releasePeriod(owner, sequence);
            }
        }

        @Override
        protected void releaseSourceInternal() {
            session.releaseMediaFonts(owner);
            super.releaseSourceInternal();
        }
    }

    public void attach(PlayerView view) {
        checkMain();
        synchronized (lock) {
            if (released || host != null && host.view() == view) return;
        }
        detach();
        synchronized (lock) {
            host = new AssSurfaceHost(this, view);
            postUiLocked();
        }
    }

    public void detach() {
        checkMain();
        AssSurfaceHost previous;
        synchronized (lock) { previous = host; }
        if (previous != null) previous.release();
        synchronized (lock) {
            host = null;
            surface = null;
            surfaceEpoch++;
            invalidateLocked();
        }
    }

    /** Session kill switch; immediately restores compatible Cue output without recreating Exo. */
    public void setEnabled(boolean enabled) {
        synchronized (lock) {
            if (released || this.enabled == enabled) return;
            this.enabled = enabled;
            policyEpoch++;
            if (enabled && displayingState != null) displayingState.runtimeFailure = "";
            syncDisplayingStateLocked();
            invalidateLocked();
        }
    }

    public void release() {
        checkMain();
        detach();
        synchronized (lock) {
            if (released) return;
            released = true;
            for (FontOwner owner : fontOwners.values()) { owner.released = true; owner.fonts.close(); }
            fontOwners.clear();
            windowFontOwners.clear();
            readingState = displayingState = null;
            fonts = null;
            script = null;
            packets = null;
            stream = displayingStream = null;
            invalidateLocked();
            if (worker == null) releaseComplete = true;
        }
    }

    /** Called by a multicast of the existing video metadata listener, without replacing analytics. */
    public void onVideoFrame(Format format) {
        synchronized (lock) {
            if (released || format.equals(videoFormat)) return;
            videoFormat = format;
            layoutEpoch++;
            invalidateLocked();
        }
    }

    @Override
    public void onStream(TextRenderer.Stream stream, long generation) {
        synchronized (lock) {
            if (released) return;
            FontOwner owner = windowFontOwners.get(stream.mediaPeriodId.windowSequenceNumber);
            readingState = new StreamState(stream, owner);
            this.stream = stream;
            this.generation = generation;
            ended = false;
            Log.i(TAG, "input stream=" + stream.sequence + " kind="
                    + (readingState.packets != null ? "media3-ssa" : isExternal(stream.format) ? "full-ass" : "compat"));
            if (displayingState == null) invalidateLocked();
        }
    }

    @Override
    public void onReset(TextRenderer.Stream stream, long generation, long positionUs) {
        synchronized (lock) {
            if (released || readingState == null || readingState.stream.sequence != stream.sequence) return;
            this.generation = generation;
            this.positionUs = positionUs;
            displayingState = readingState;
            ended = false;
            syncDisplayingStateLocked();
            // Complete scripts and packets survive seeks; ReadOrder deduplicates preroll.
            invalidateLocked();
        }
    }

    @Override
    public void onSample(TextRenderer.Stream stream, long generation, Format format, ByteBuffer data, long timeUs) {
        synchronized (lock) {
            StreamState slot = readingState;
            if (released || slot == null || slot.stream.sequence != stream.sequence
                    || generation != this.generation || !slot.failure.isEmpty()
                    || slot == displayingState && !failure.isEmpty()) return;
            try {
                if (slot.packets != null && isPacketized(format)) {
                    if (data.hasRemaining() && slot.packets.add(data, timeUs, stream.offsetUs) && slot == displayingState) {
                        clockVersion++;
                        scheduleLocked(true);
                    }
                    return;
                }
                if (!isExternal(format) || slot.script != null) return;
                slot.script = AssInput.copy(data);
                scripts++;
                if (slot == displayingState) {
                    syncDisplayingStateLocked();
                    invalidateLocked();
                }
            } catch (IllegalArgumentException | ArithmeticException error) {
                slot.failure = error.getMessage() == null ? "unknown" : error.getMessage();
                if (slot == displayingState) failLocked(slot.failure);
            }
        }
    }

    @Override
    public void onClock(TextRenderer.Stream readingStream, @Nullable TextRenderer.Stream displayingStream,
                        long generation, long positionUs, long textOffsetUs, boolean started, boolean ended) {
        synchronized (lock) {
            if (released || stream == null || stream.sequence != readingStream.sequence || generation != this.generation) return;
            StreamState nextDisplayed = null;
            if (displayingStream != null) {
                if (readingState != null && readingState.stream.sequence == displayingStream.sequence) nextDisplayed = readingState;
                else if (this.displayingState != null && this.displayingState.stream.sequence == displayingStream.sequence)
                    nextDisplayed = this.displayingState;
            }
            boolean switched = nextDisplayed != null && nextDisplayed != this.displayingState;
            boolean control = this.ended != ended || switched || this.textOffsetUs != textOffsetUs;
            boolean changed = this.positionUs != positionUs || control;
            if (switched) {
                this.displayingState = nextDisplayed;
                syncDisplayingStateLocked();
            }
            this.positionUs = positionUs;
            this.textOffsetUs = textOffsetUs;
            this.ended = ended;
            if (control) invalidateLocked();
            if (changed) {
                clockVersion++;
                scheduleLocked(false);
            }
        }
    }

    @Override
    public void onCues(@Nullable TextRenderer.Stream displayingStream, long generation, CueGroup cues) {
        // The original TextRenderer still delivers every CueGroup to PlayerView. Its SubtitleView
        // stays current while hidden, so restoration needs no seek, network reload or reparse.
    }

    @Override
    public void onDisabled(long generation) {
        synchronized (lock) {
            if (released) return;
            this.generation = generation;
            readingState = displayingState = null;
            stream = displayingStream = null;
            script = null;
            packets = null;
            fonts = null;
            failure = "";
            ended = false;
            invalidateLocked();
        }
    }

    void setSurface(AssSurfaceHost owner, @Nullable Surface surface, int width, int height, boolean recreated) {
        checkMain();
        synchronized (lock) {
            if (host != owner || released) return;
            boolean replaced = this.surface != surface || recreated;
            boolean resized = this.width != width || this.height != height;
            if (!replaced && !resized) return;
            this.surface = surface;
            this.width = width;
            this.height = height;
            if (replaced) surfaceEpoch++;
            if (resized) layoutEpoch++;
            invalidateLocked();
        }
    }

    private static boolean isExternal(Format format) {
        return MimeTypes.TEXT_SSA.equals(format.sampleMimeType) && format.cryptoType == C.CRYPTO_TYPE_NONE
                && format.initializationData.isEmpty() && AssInput.isExternalId(format.id);
    }

    private static boolean isPacketized(Format format) {
        return MimeTypes.TEXT_SSA.equals(format.sampleMimeType) && format.cryptoType == C.CRYPTO_TYPE_NONE
                && AssPacketInput.matches(format.initializationData);
    }

    private boolean admittedLocked() {
        StreamState active = displayingState;
        if (!enabled || released || ended || active == null
                || !(isExternal(active.stream.format) || isPacketized(active.stream.format))
                || !failure.isEmpty() || tunneling || videoFormat == null) return false;
        return AssVideoPolicy.supports(videoFormat);
    }

    private boolean renderableLocked() {
        return admittedLocked() && (script != null || packets != null && packets.size() > 0)
                && surface != null && width > 0 && height > 0
                && positionUs != C.TIME_UNSET && displayingStream != null;
    }

    private void syncDisplayingStateLocked() {
        StreamState active = displayingState;
        displayingStream = active == null ? null : active.stream;
        script = active == null ? null : active.script;
        packets = active == null ? null : active.packets;
        fonts = active == null || active.owner == null ? null : active.owner.fonts;
        failure = active == null ? "" : !active.runtimeFailure.isEmpty() ? active.runtimeFailure : active.failure;
    }

    private void invalidateLocked() {
        revision++;
        state = released || !enabled || displayingState == null ? State.DISABLED
                : !failure.isEmpty() ? State.FALLBACK : admittedLocked() ? State.PREPARING : State.COMPAT;
        postUiLocked();
        scheduleLocked(true);
    }

    private void failLocked(String reason) {
        failure = reason == null ? "unknown" : reason;
        if (displayingState != null) displayingState.runtimeFailure = failure;
        Log.w(TAG, "fallback reason=" + failure + " generation=" + generation);
        invalidateLocked();
    }

    private void scheduleLocked(boolean control) {
        if (!control && !renderableLocked()) return;
        if (worker == null) {
            if (!renderableLocked()) return;
            // Rendering is foreground playback work. BACKGROUND also applies Android's
            // background scheduling policy; it is not just a label for a non-UI thread.
            thread = new HandlerThread("ExoAss", Process.THREAD_PRIORITY_DEFAULT);
            thread.start();
            worker = new Handler(thread.getLooper());
        }
        if (running || posted) return;
        posted = true;
        long delayMs = control ? 0 : Math.max(0, (lastStartNs + FRAME_INTERVAL_NS - System.nanoTime() + 999_999) / 1_000_000);
        worker.postDelayed(workerTask, delayMs);
    }

    private void postUiLocked() {
        if (uiPosted) return;
        uiPosted = true;
        main.post(uiTask);
    }

    private void refreshHost() {
        checkMain();
        AssSurfaceHost current;
        boolean admitted;
        boolean active;
        synchronized (lock) {
            uiPosted = false;
            current = host;
            admitted = admittedLocked();
            active = state == State.ACTIVE;
        }
        if (current != null) current.update(admitted, active);
    }

    private record Request(long revision, long clockVersion, long stream, long generation,
                           long surfaceEpoch, long layoutEpoch, long policyEpoch,
                           boolean admitted, boolean renderable, boolean released,
                           byte[] script, boolean packetized, List<AssPacketInput.Packet> chunks, int packetCount,
                           Surface surface, int width, int height,
                           Format video, long positionUs, long streamOffsetUs, long textOffsetUs,
                           AssFontSet.Snapshot fonts) { }

    private Request requestLocked() {
        StreamState active = displayingState;
        AssFontSet.Snapshot currentFonts = active == null ? AssFontSet.EMPTY : active.fonts;
        boolean replay = handle == 0 || active == null || loadedStream != active.stream.sequence || loadedFonts != currentFonts;
        List<AssPacketInput.Packet> chunks = packets == null ? List.of() : packets.after(replay ? 0 : loadedPacketCount);
        return new Request(revision, clockVersion, active == null ? -1 : active.stream.sequence, generation,
                surfaceEpoch, layoutEpoch, policyEpoch, admittedLocked(), renderableLocked(), released,
                packets == null ? script : active.stream.format.initializationData.get(1), packets != null,
                chunks, packets == null ? 0 : packets.size(),
                surface, width, height, videoFormat, positionUs, active == null ? 0 : active.stream.offsetUs, textOffsetUs,
                currentFonts);
    }

    private void drain() {
        Request request;
        synchronized (lock) {
            posted = false;
            running = true;
            request = requestLocked();
        }
        try {
            if (request.released || !request.admitted
                    || handle != 0 && (loadedStream != request.stream || loadedFonts != request.fonts)) {
                destroyNative();
            }
            if (request.released) return;
            if (!request.renderable) {
                if (handle != 0 && connectedSurfaceEpoch != request.surfaceEpoch) {
                    AssNative.setSurface(handle, null);
                    connectedSurfaceEpoch = request.surfaceEpoch;
                }
                return;
            }
            if (handle == 0) {
                AssNative.ensureLoaded();
                fontConfig = AssFonts.prepare(context);
                handle = AssNative.create(fontConfig, request.fonts.names(), request.fonts.data());
                if (handle == 0) throw new IllegalStateException("native-init");
                loadedFonts = request.fonts;
                synchronized (lock) { nativeAlive = true; }
            }
            if (loadedStream != request.stream) {
                boolean loaded = request.packetized
                        ? AssNative.loadHeader(handle, AssInput.normalizeHeader(request.script))
                        : AssNative.load(handle, AssInput.normalize(request.script));
                if (!loaded) throw new IllegalStateException("script-rejected");
                loadedStream = request.stream;
                loadedPacketCount = 0;
            }
            for (AssPacketInput.Packet packet : request.chunks)
                if (!AssNative.chunk(handle, packet.data(), packet.startMs(), packet.durationMs()))
                    throw new IllegalStateException("packet-rejected");
            loadedPacketCount = request.packetCount;
            if (connectedSurfaceEpoch != request.surfaceEpoch) {
                if (!AssNative.setSurface(handle, request.surface)) throw new IllegalStateException("surface-init");
                connectedSurfaceEpoch = request.surfaceEpoch;
            }
            long timeMs = AssInput.timeMs(request.positionUs, request.streamOffsetUs, request.textOffsetUs);
            int space = AssVideoPolicy.colorSpace(request.video);
            int range = AssVideoPolicy.colorRange(request.video);
            double aspect = request.video.pixelWidthHeightRatio > 0 ? request.video.pixelWidthHeightRatio : 1.0;
            lastStartNs = System.nanoTime();
            int result = AssNative.render(handle, timeMs, request.width, request.height,
                    request.video.width, request.video.height, aspect, space, range,
                    renderedRevision != request.revision, nativeStats);
            if (result < 0) throw new IllegalStateException(result == -2 ? "render-budget" : "render-surface");
            renderedRevision = request.revision;
            synchronized (lock) {
                int slot = (int) (frames % renderTimes.length);
                renderTimes[slot] = nativeStats[0]; uploadTimes[slot] = nativeStats[1]; swapTimes[slot] = nativeStats[2];
                frames++;
                maxRenderUs = Math.max(maxRenderUs, nativeStats[0]);
                renderedTimeMs = timeMs;
                if (revision != request.revision || released) { staleFrames++; return; }
                slowFrames = nativeStats[0] + nativeStats[1] > 33_334 ? slowFrames + 1 : 0;
                if (nativeStats[0] > 100_000 || slowFrames >= 3) {
                    failLocked("render-time-budget");
                    return;
                }
            }
            if (result > 0 && submittedRevision != request.revision) {
                submittedRevision = request.revision;
                main.post(() -> {
                    synchronized (lock) {
                        if (released || revision != request.revision || !renderableLocked()) return;
                        state = State.ACTIVE;
                        Log.i(TAG, "active stream=" + request.stream + " generation=" + request.generation
                                + " surface=" + request.surfaceEpoch + " layout=" + request.layoutEpoch
                                + " input=" + (request.packetized ? "media3-ssa" : "full-ass")
                                + " packets=" + request.packetCount + " fonts=" + request.fonts.names().length);
                        postUiLocked();
                    }
                });
            }
        } catch (Exception | LinkageError error) {
            synchronized (lock) {
                if (!released && revision == request.revision) failLocked(error.getMessage());
            }
        } finally {
            synchronized (lock) {
                running = false;
                handledRevision = request.revision;
                handledClock = request.clockVersion;
                if (request.released) {
                    releaseComplete = true;
                    if (thread != null) thread.quitSafely();
                    Log.i(TAG, "released frames=" + frames + " stale=" + staleFrames);
                } else if (revision != handledRevision || clockVersion != handledClock) {
                    scheduleLocked(revision != handledRevision);
                }
            }
        }
    }

    private void destroyNative() {
        if (handle != 0) AssNative.destroy(handle);
        handle = 0;
        loadedStream = connectedSurfaceEpoch = renderedRevision = submittedRevision = -1;
        loadedFonts = null;
        loadedPacketCount = 0;
        slowFrames = 0;
        if (fontConfig != null) new File(fontConfig).delete();
        fontConfig = null;
        synchronized (lock) { nativeAlive = false; }
    }

    /** Deterministic recoverable failure hook for the prototype test harness. */
    void injectFailure(String reason) {
        synchronized (lock) { if (!released) failLocked("injected-" + reason); }
    }

    public record Diagnostics(State state, String failure, long frames, long renderP95Us,
                              long uploadP95Us, long swapP95Us, long maxRenderUs, long staleFrames,
                              long scripts, long timeMs, long generation, long surfaceEpoch,
                              long layoutEpoch, long stream, boolean nativeAlive, boolean releaseComplete,
                              boolean workerAlive, int workerTid,
                              int fontCount, int fontBytes, int packetCount, int packetBytes) { }

    public Diagnostics diagnostics() {
        synchronized (lock) {
            int count = (int) Math.min(frames, renderTimes.length);
            return new Diagnostics(state, failure, frames, percentile(renderTimes, count),
                    percentile(uploadTimes, count), percentile(swapTimes, count), maxRenderUs, staleFrames,
                    scripts, renderedTimeMs, generation, surfaceEpoch, layoutEpoch,
                    displayingState == null ? -1 : displayingState.stream.sequence, nativeAlive, releaseComplete,
                    thread != null && thread.isAlive(), thread == null ? -1 : thread.getThreadId(),
                    displayingState == null ? 0 : displayingState.fonts.names().length,
                    displayingState == null ? 0 : displayingState.fonts.bytes(),
                    packets == null ? 0 : packets.size(), packets == null ? 0 : packets.bytes());
        }
    }

    private static long percentile(long[] values, int count) {
        if (count == 0) return 0;
        long[] copy = Arrays.copyOf(values, count);
        Arrays.sort(copy);
        return copy[Math.min(count - 1, (int) Math.ceil(count * .95) - 1)];
    }

    private static void checkMain() {
        if (Looper.myLooper() != Looper.getMainLooper()) throw new IllegalStateException("ASS host requires main thread");
    }
}
