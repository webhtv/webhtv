package com.fongmi.android.tv.player.subtitle;

import android.net.Uri;

import androidx.media3.common.MimeTypes;

public record SubtitleSource(Uri uri, String mimeType, String label) {
    public SubtitleSource {
        if (uri == null || uri.toString().trim().isEmpty() || mimeType == null || mimeType.trim().isEmpty()
                || MimeTypes.APPLICATION_MEDIA3_CUES.equals(mimeType)) {
            throw new IllegalArgumentException("Missing external subtitle URI or original MIME type");
        }
        if (label == null || label.trim().isEmpty()) label = uri.getLastPathSegment();
        if (label == null || label.trim().isEmpty()) label = mimeType;
    }
}
