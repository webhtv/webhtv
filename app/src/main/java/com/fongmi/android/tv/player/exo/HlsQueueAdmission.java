package com.fongmi.android.tv.player.exo;

import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist;

import java.util.function.Predicate;

public final class HlsQueueAdmission {

    private HlsQueueAdmission() {}

    public static boolean isPlayableVod(HlsMediaPlaylist playlist, Predicate<String> safeTarget) {
        if (!playlist.hasEndTag || playlist.protectionSchemes != null
                || playlist.segments.isEmpty() && playlist.trailingParts.stream().noneMatch(part -> !part.isPreload)) return false;
        for (var segment : playlist.segments) {
            if (!safeSegment(segment, safeTarget)) return false;
            for (var part : segment.parts) if (!safeSegment(part, safeTarget)) return false;
        }
        for (var part : playlist.trailingParts) if (!safeSegment(part, safeTarget)) return false;
        return true;
    }

    private static boolean safeSegment(HlsMediaPlaylist.SegmentBase segment, Predicate<String> safeTarget) {
        if (!safeResource(segment, safeTarget)) return false;
        return segment.initializationSegment == null || safeResource(segment.initializationSegment, safeTarget);
    }

    private static boolean safeResource(HlsMediaPlaylist.SegmentBase resource, Predicate<String> safeTarget) {
        return resource.drmInitData == null && safeTarget.test(resource.url)
                && (resource.fullSegmentEncryptionKeyUri == null || safeTarget.test(resource.fullSegmentEncryptionKeyUri));
    }
}
