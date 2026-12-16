package com.fongmi.android.tv.player.subtitle;

import com.fongmi.android.tv.setting.SubtitleTranslationSetting.Config;

import java.io.IOException;
import java.util.List;

interface SubtitleTranslationProvider {
    int batchSize(Config config);

    List<String> translate(Config config, List<String> texts, String language,
            TranslationCancellation cancellation) throws IOException;

    final class RateLimited extends IOException {
        final long retryAfterMillis;

        RateLimited(long retryAfterMillis) {
            super("Subtitle translation service rate limited");
            this.retryAfterMillis = retryAfterMillis;
        }
    }

    final class PayloadTooLarge extends IOException {
        PayloadTooLarge() {
            super("Subtitle translation text exceeds the service limit");
        }
    }
}
