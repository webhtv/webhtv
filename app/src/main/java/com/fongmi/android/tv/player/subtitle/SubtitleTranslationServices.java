package com.fongmi.android.tv.player.subtitle;

import com.fongmi.android.tv.setting.SubtitleTranslationSetting.Config;
import com.fongmi.android.tv.setting.SubtitleTranslationSetting.Service;

import java.io.IOException;
import java.util.List;
import java.util.Locale;

import okhttp3.OkHttpClient;

public final class SubtitleTranslationServices {
    private SubtitleTranslationServices() {}

    public static SubtitleTranslationProvider provider(Config config) {
        if (config == null || config.service() == null) throw new IllegalArgumentException("Missing translation service");
        return switch (config.service()) {
            case MYMEMORY, GOOGLE_GTX -> new PublicSubtitleTranslationApi();
            case CUSTOM -> new CustomSubtitleTranslation();
            default -> new SubtitleTranslationApi();
        };
    }

    public static List<String> translate(Config config, List<String> texts, String language,
            TranslationCancellation cancellation) throws IOException {
        return provider(config).translate(config, texts, language, cancellation);
    }

    public static int batchSize(Config config) {
        if (config == null || config.service() == null) return 1;
        return switch (config.service()) {
            case MYMEMORY, GOOGLE_GTX -> 1;
            case GEMINI -> 8;
            case CLOUDFLARE -> config.getModel().toLowerCase(Locale.ROOT).contains("m2m100") ? 1 : 8;
            case DEEPL, OPENAI, CLAUDE, DEEPSEEK, DOUBAO, INDEX_TRANSLATE, CUSTOM -> 16;
        };
    }

    static final class Router implements SubtitleTranslationProvider {
        private final PublicSubtitleTranslationApi publicApi;
        private final SubtitleTranslationApi api;
        private final CustomSubtitleTranslation customApi;

        Router() {
            OkHttpClient shared = SubtitleTranslationApi.defaultClient();
            this.publicApi = new PublicSubtitleTranslationApi(shared);
            this.api = new SubtitleTranslationApi(shared);
            this.customApi = new CustomSubtitleTranslation(shared);
        }

        Router(OkHttpClient client) {
            this.publicApi = new PublicSubtitleTranslationApi(client);
            this.api = new SubtitleTranslationApi(client);
            this.customApi = new CustomSubtitleTranslation(client);
        }

        @Override
        public int batchSize(Config config) {
            return SubtitleTranslationServices.batchSize(config);
        }

        @Override
        public List<String> translate(Config config, List<String> texts, String language,
                TranslationCancellation cancellation) throws IOException {
            if (config == null || config.service() == null) throw new IOException("Missing translation service");
            return switch (config.service()) {
                case MYMEMORY, GOOGLE_GTX -> publicApi.translate(config, texts, language, cancellation);
                case CUSTOM -> customApi.translate(config, texts, language, cancellation);
                default -> api.translate(config, texts, language, cancellation);
            };
        }
    }
}
