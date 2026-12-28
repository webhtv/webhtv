package com.fongmi.android.tv.player;

import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.Tracks;

import com.fongmi.android.tv.player.exo.DolbyVisionCapabilityPolicy;

/** A MIME query alone cannot tell whether the independent Profile 5 renderer was selected. */
final class Dv5PlaybackPolicy {
    enum Action { DEFAULT, KEEP, UNSUPPORTED }

    private Dv5PlaybackPolicy() {
    }

    static Action exo(Tracks tracks, boolean videoDisabled) {
        if (videoDisabled) return Action.KEEP;
        if (tracks == null) return Action.DEFAULT;
        boolean profile5 = false;
        boolean otherVideo = false;
        boolean playable = false;
        for (Tracks.Group group : tracks.getGroups()) {
            if (group.getType() != C.TRACK_TYPE_VIDEO) continue;
            for (int i = 0; i < group.length; i++) {
                Format format = group.getTrackFormat(i);
                int support = group.getTrackSupport(i);
                if (DolbyVisionCapabilityPolicy.parseDolbyVisionProfile(format) == 5) {
                    if (format.drmInitData != null || format.cryptoType != C.CRYPTO_TYPE_NONE
                            || support == C.FORMAT_UNSUPPORTED_DRM) return Action.KEEP;
                    profile5 = true;
                } else {
                    otherVideo = true;
                }
                playable |= group.isTrackSelected(i) || support == C.FORMAT_HANDLED;
            }
        }
        if (!profile5) return Action.DEFAULT;
        if (playable) return Action.KEEP;
        return otherVideo ? Action.DEFAULT : Action.UNSUPPORTED;
    }
}
