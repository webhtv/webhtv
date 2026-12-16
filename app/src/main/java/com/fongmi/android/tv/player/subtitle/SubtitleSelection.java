package com.fongmi.android.tv.player.subtitle;

import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.Tracks;

import com.fongmi.android.tv.player.exo.ass.AssInput;

import java.util.List;
import java.util.function.Predicate;

public record SubtitleSelection(@Nullable Object player, String playbackId, long revision,
                                @Nullable SubtitleSource primary, @Nullable SubtitleSource secondary) {

    public static SubtitleSelection fromExo(Object player, String playbackId, long revision, @Nullable MediaItem item,
                                            Tracks tracks, Predicate<Format> primary, Predicate<Format> secondary) {
        if (item == null || item.localConfiguration == null || item.localConfiguration.subtitleConfigurations.isEmpty()) {
            return new SubtitleSelection(player, playbackId, revision, null, null);
        }
        List<MediaItem.SubtitleConfiguration> configs = item.localConfiguration.subtitleConfigurations;
        Tracks.Group first = null;
        Tracks.Group second = null;
        for (Tracks.Group group : tracks.getGroups()) {
            if (group.getType() != C.TRACK_TYPE_TEXT || !group.isSelected()) continue;
            for (int i = 0; i < group.length; i++) {
                if (!group.isTrackSelected(i)) continue;
                Format format = group.getTrackFormat(i);
                boolean isPrimary = primary.test(format);
                boolean isSecondary = secondary.test(format);
                if ((isPrimary && (isSecondary || first != null)) || (isSecondary && second != null)) {
                    return new SubtitleSelection(player, playbackId, revision, null, null);
                }
                if (isPrimary) first = group;
                if (isSecondary) second = group;
            }
        }
        return new SubtitleSelection(player, playbackId, revision, source(configs, first), source(configs, second));
    }

    @Nullable
    private static SubtitleSource source(List<MediaItem.SubtitleConfiguration> configs, @Nullable Tracks.Group match) {
        if (match == null || match.length != 1) return null;
        Format format = match.getTrackFormat(0);
        String groupId = match.getMediaTrackGroup().id;
        int separator = groupId.indexOf(':');
        // DefaultMediaSourceFactory keeps the main stream at child 0 and sidecars at 1..N.
        int index = separator < 0 ? assIndex(format.id) : number(groupId.substring(0, separator)) - 1;
        if (index < 0 || index >= configs.size()) return null;
        MediaItem.SubtitleConfiguration config = configs.get(index);
        String mime = config.mimeType;
        if (mime == null || mime.trim().isEmpty() || MimeTypes.APPLICATION_MEDIA3_CUES.equals(mime)
                || config.uri.toString().trim().isEmpty()) return null;
        String id = format.id;
        if (separator >= 0) {
            String prefix = (index + 1) + ":";
            if (!groupId.startsWith(prefix)) return null;
            if (id != null && id.startsWith(prefix)) id = id.substring(prefix.length());
        }
        if (MimeTypes.TEXT_SSA.equals(mime)) {
            if (!(AssInput.EXTERNAL_ID_PREFIX + index).equals(id) || !id.equals(config.id)) return null;
        } else if (id != null && !id.isEmpty()) {
            return null;
        }
        if (MimeTypes.APPLICATION_MEDIA3_CUES.equals(format.sampleMimeType)) {
            if (format.codecs != null && !mime.equals(format.codecs)) return null;
        } else if (!mime.equals(format.sampleMimeType)) return null;
        return new SubtitleSource(config.uri, mime, config.label);
    }

    private static int assIndex(@Nullable String id) {
        return id != null && id.startsWith(AssInput.EXTERNAL_ID_PREFIX)
                ? number(id.substring(AssInput.EXTERNAL_ID_PREFIX.length())) : -1;
    }

    private static int number(String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }
}
