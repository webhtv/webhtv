package com.fongmi.android.tv.player.exo;

import androidx.annotation.Nullable;
import androidx.media3.common.Format;

/** Session-local evidence for the Dolby Vision path actually used for playback. */
public final class ExoDolbyVisionPlaybackState {

    private volatile Snapshot snapshot = Snapshot.inactive();
    private volatile boolean hdr10FallbackRequested;
    private volatile boolean p81ConversionAttempted;

    public void activate(Format sourceFormat, Format outputFormat) {
        activate(sourceFormat, outputFormat, false, "");
    }

    public void activate(
            Format sourceFormat,
            Format outputFormat,
            boolean dualLayerJoined,
            String rpuElType) {
        snapshot = new Snapshot(
                true, false, false, dualLayerJoined, safeLabel(rpuElType),
                sourceFormat, outputFormat);
    }

    public void activateNative(
            Format sourceFormat,
            Format outputFormat,
            boolean dualLayerJoined,
            String rpuElType) {
        snapshot = new Snapshot(
                false, false, true, dualLayerJoined, safeLabel(rpuElType),
                sourceFormat, outputFormat);
    }

    public void activateP81(Format sourceFormat, Format outputFormat) {
        activateP81(sourceFormat, outputFormat, false, "");
    }

    public void activateP81(
            Format sourceFormat,
            Format outputFormat,
            boolean dualLayerJoined,
            String rpuElType) {
        p81ConversionAttempted = true;
        snapshot = new Snapshot(
                false, true, false, dualLayerJoined, safeLabel(rpuElType),
                sourceFormat, outputFormat);
    }

    void onPairedRpu(Format source, @Nullable String elType) {
        Snapshot current = snapshot;
        if (current.sourceFormat() != source || current.hdr10FallbackActive()) return;
        snapshot = new Snapshot(false, current.p81ConversionActive(),
                current.nativePassthroughActive(), true, safeLabel(elType),
                source, current.outputFormat());
    }

    public void updateRpuElType(@Nullable String rpuElType) {
        String label = safeLabel(rpuElType);
        if (label.isEmpty()) return;
        Snapshot current = snapshot;
        if (label.equals(current.rpuElType())) return;
        snapshot = new Snapshot(
                current.hdr10FallbackActive(),
                current.p81ConversionActive(),
                current.nativePassthroughActive(),
                current.dualLayerJoined(),
                label,
                current.sourceFormat(),
                current.outputFormat());
    }

    public void reset() {
        hdr10FallbackRequested = false;
        p81ConversionAttempted = false;
        resetAttempt();
    }

    /** Clears the active renderer/extractor snapshot while keeping a pending retry policy. */
    public void resetAttempt() {
        snapshot = Snapshot.inactive();
    }

    public void requestHdr10Fallback() {
        hdr10FallbackRequested = true;
    }

    public boolean isHdr10FallbackRequested() {
        return hdr10FallbackRequested;
    }

    /** Returns whether this playback session has attempted DV7-to-P8.1 conversion. */
    public boolean isP81ConversionAttempted() {
        return p81ConversionAttempted;
    }

    public Snapshot snapshot() {
        return snapshot;
    }

    private static String safeLabel(@Nullable String value) {
        return value == null ? "" : value.trim();
    }

    public record Snapshot(
            boolean hdr10FallbackActive,
            boolean p81ConversionActive,
            boolean nativePassthroughActive,
            boolean dualLayerJoined,
            String rpuElType,
            @Nullable Format sourceFormat,
            @Nullable Format outputFormat) {

        public Snapshot(
                boolean hdr10FallbackActive,
                boolean p81ConversionActive,
                @Nullable Format sourceFormat,
                @Nullable Format outputFormat) {
            this(hdr10FallbackActive, p81ConversionActive, false, false, "",
                    sourceFormat, outputFormat);
        }

        private static Snapshot inactive() {
            return new Snapshot(false, false, false, false, "", null, null);
        }
    }
}
