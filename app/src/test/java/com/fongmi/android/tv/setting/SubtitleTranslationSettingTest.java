package com.fongmi.android.tv.setting;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.setting.SubtitleTranslationSetting.Service;
import com.fongmi.android.tv.setting.SubtitleTranslationSetting.Config;
import com.fongmi.android.tv.setting.SubtitleTranslationSetting.Option;
import com.github.catvod.Init;
import com.github.catvod.utils.Prefers;
import com.google.gson.JsonParser;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.util.List;
import java.util.Locale;

@RunWith(RobolectricTestRunner.class)
@org.robolectric.annotation.Config(sdk = 28, application = SubtitleTranslationSettingTest.TestApp.class, qualifiers = "en-rUS", shadows = SubtitleServiceSettingTest.ShadowBaseLoader.class)
public class SubtitleTranslationSettingTest {

    private Locale savedLocale;

    public static class TestApp extends App {
        @Override
        public void onCreate() {
            Init.set(this);
        }
    }

    @Before
    public void setUp() {
        savedLocale = Locale.getDefault();
        Locale.setDefault(Locale.US);
        Prefers.getPrefers().edit().clear().commit();
        com.fongmi.android.tv.bean.Config config = new com.fongmi.android.tv.bean.Config();
        config.setService(com.fongmi.android.tv.bean.Service.EMPTY);
        VodConfig.get().config(config);
    }

    @After
    public void tearDown() {
        com.fongmi.android.tv.bean.Config config = new com.fongmi.android.tv.bean.Config();
        config.setService(com.fongmi.android.tv.bean.Service.EMPTY);
        VodConfig.get().config(config);
        Prefers.getPrefers().edit().clear().commit();
        if (savedLocale != null) Locale.setDefault(savedLocale);
    }

    @Test
    public void inheritsVodFieldsAndUntouchedSaveKeepsInheritedSecretsLocalOnly() {
        com.fongmi.android.tv.bean.Config vod = new com.fongmi.android.tv.bean.Config();
        vod.setService(com.fongmi.android.tv.bean.Service.objectFrom(JsonParser.parseString("""
                {"translation":{"subtitle":{"targetLanguage":"ja","priority":["OPENAI","DEEPL"],"DEEPL":{"key":"vod-secret","endpoint":"https://api-free.deepl.com/v2/translate"},"OPENAI":{"key":"vod-openai","model":"gpt-4.1-mini"}},"audio":{"OPENAI":{"key":"audio-secret"}}}}
                """)));
        VodConfig.get().config(vod);

        Option inherited = SubtitleTranslationSetting.getOption(Service.DEEPL);
        assertEquals("vod-secret", inherited.config().key());
        assertEquals("vod-secret", inherited.inherited().key());
        assertEquals("https://api-free.deepl.com/v2/translate", inherited.config().endpoint());
        assertTrue(inherited.isReady());

        SubtitleTranslationSetting.put(Service.DEEPL, false, null, null, null);
        assertEquals("", SubtitleTranslationSetting.getLocalConfig(Service.DEEPL).key());
        Option disabled = SubtitleTranslationSetting.getOption(Service.DEEPL);
        assertFalse(disabled.enabled());
        assertFalse(disabled.isReady());
        assertEquals("vod-secret", disabled.config().key());
        assertEquals("vod-openai", SubtitleTranslationSetting.getOption(Service.OPENAI).config().key());
    }

    @Test
    public void localValuesOverrideInheritedFieldsAndEmptyEditRestoresInheritance() {
        com.fongmi.android.tv.bean.Config vod = new com.fongmi.android.tv.bean.Config();
        vod.setService(com.fongmi.android.tv.bean.Service.objectFrom(JsonParser.parseString("{\"translation\":{\"subtitle\":{\"DEEPL\":{\"key\":\"vod-key\",\"endpoint\":\"https://vod-proxy.example.com/v2/translate\"},\"OPENAI\":{\"key\":\"vod-openai\",\"endpoint\":\"https://vod-openai.example.com/v1\"}}}}")));
        VodConfig.get().config(vod);

        // Local key must not mix with VOD custom endpoint, and must not affect other services.
        SubtitleTranslationSetting.put(Service.DEEPL, true, null, "local-key", null);
        Option local = SubtitleTranslationSetting.getOption(Service.DEEPL);
        assertEquals("local-key", local.config().key());
        assertEquals("vod-key", local.inherited().key());
        assertEquals("", local.config().endpoint());
        assertEquals("https://api.deepl.com/v2/translate", local.config().getUrl().toString());
        assertEquals("vod-openai", SubtitleTranslationSetting.getOption(Service.OPENAI).config().key());
        assertEquals("https://vod-openai.example.com/v1", SubtitleTranslationSetting.getOption(Service.OPENAI).config().endpoint());

        SubtitleTranslationSetting.put(Service.DEEPL, true, null, "", null);
        assertEquals("", SubtitleTranslationSetting.getLocalConfig(Service.DEEPL).key());
        assertEquals("vod-key", SubtitleTranslationSetting.getOption(Service.DEEPL).config().key());
        assertEquals("https://vod-proxy.example.com/v2/translate", SubtitleTranslationSetting.getOption(Service.DEEPL).config().endpoint());

        // Changing endpoint locally must not leak inherited VOD key to the new host.
        SubtitleTranslationSetting.put(Service.DEEPL, true, "https://proxy.example.com/v2/translate", null, null);
        Option changedEndpoint = SubtitleTranslationSetting.getOption(Service.DEEPL);
        assertEquals("https://proxy.example.com/v2/translate", changedEndpoint.config().endpoint());
        assertEquals("", changedEndpoint.config().key());
        assertFalse(changedEndpoint.isReady());
    }

    @Test
    public void nestedProvidersRespectPriorityAndOnlyEditedFieldsPersist() {
        VodConfig.get().getConfig().setService(com.fongmi.android.tv.bean.Service.objectFrom(JsonParser.parseString("""
                {"translation":{"subtitle":{"priority":["openai","openai",null,"unknown","cloudflare"],
                  "providers":{"openai":{"endpoint":"https://vod.example/v1","key":"cfg","model":"vod-text"},
                               "cloudflare":{"accountId":"0123456789abcdef0123456789abcdef","key":"cf"}}}}}
                """)));
        var ordered = SubtitleTranslationSetting.getOptions().stream().map(Option::service).toList();
        assertEquals(11, ordered.size());
        assertEquals(List.of(Service.OPENAI, Service.CLOUDFLARE), ordered.subList(0, 2));
        assertTrue(SubtitleTranslationSetting.getOption(Service.CLOUDFLARE).isReady());
        var service = Service.OPENAI;
        SubtitleTranslationSetting.put(service, true, null, null, "local-text");
        assertEquals(new Config(service, "", "", "local-text"), SubtitleTranslationSetting.getLocalConfig(service));
        assertEquals(new Config(service, "https://vod.example/v1", "cfg", "local-text"), SubtitleTranslationSetting.getOption(service).config());
        SubtitleTranslationSetting.put(service, true, null, null, "");
        assertEquals("vod-text", SubtitleTranslationSetting.getOption(service).config().model());
        SubtitleTranslationSetting.put(service, true, null, "local-secret", null);
        Config local = SubtitleTranslationSetting.getOption(service).config();
        assertEquals("api.openai.com", local.getUrl().host());
        assertEquals("", local.model());
        assertFalse(local.toString().contains("local-secret"));
        VodConfig.get().clear();
        assertEquals(local, SubtitleTranslationSetting.getOption(service).config());
        assertFalse(SubtitleTranslationSetting.getOption(Service.CLOUDFLARE).isReady());
    }

    @Test
    public void customRemainsVisibleAndPriorityCanMoveServices() {
        List<Service> services = SubtitleTranslationSetting.getOptions().stream().map(Option::service).toList();
        assertTrue(services.contains(Service.CUSTOM));
        assertNotNull(SubtitleTranslationSetting.getOption(Service.CUSTOM));
        assertEquals("", SubtitleTranslationSetting.getLocalConfig(Service.CUSTOM).endpoint());

        SubtitleTranslationSetting.putPriority(List.of(Service.OPENAI, Service.DEEPL));
        assertEquals(Service.OPENAI, SubtitleTranslationSetting.getOptions().get(0).service());
        assertTrue(SubtitleTranslationSetting.move(Service.DEEPL, -1));
        assertEquals(Service.DEEPL, SubtitleTranslationSetting.getOptions().get(0).service());
        assertFalse(SubtitleTranslationSetting.move(Service.DEEPL, -1));

        SubtitleTranslationSetting.put(Service.OPENAI, true, null, "openai-key", null);
        SubtitleTranslationSetting.put(Service.DEEPL, true, null, "deepl-key:fx", null);
        SubtitleTranslationSetting.put(Service.CUSTOM, true, "https://custom.example.com/v1/translate", "", null);
        List<Service> readyServices = SubtitleTranslationSetting.getReadyConfigs().stream().map(Config::service).toList();
        assertEquals(Service.DEEPL, readyServices.get(0));
        assertEquals(Service.OPENAI, readyServices.get(1));
        assertTrue(readyServices.contains(Service.CUSTOM));
    }

    @Test
    public void localTargetLanguageWinsAndClearingVodRemovesInheritedLanguage() {
        com.fongmi.android.tv.bean.Config vod = new com.fongmi.android.tv.bean.Config();
        vod.setService(com.fongmi.android.tv.bean.Service.objectFrom(JsonParser.parseString("{\"translation\":{\"subtitle\":{\"targetLanguage\":\"ko\"}}}")));
        VodConfig.get().config(vod);
        assertEquals("ko", SubtitleTranslationSetting.getTargetLanguage());
        SubtitleTranslationSetting.putTargetLanguage("fr");
        assertEquals("fr", SubtitleTranslationSetting.getTargetLanguage());
        assertTrue(SubtitleTranslationSetting.TARGET_LANGUAGES.contains("zh-CN"));
        assertEquals("French", SubtitleTranslationSetting.getLanguageDisplayName("fr"));
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE);
        assertEquals("简体中文", SubtitleTranslationSetting.getLanguageDisplayName("zh-CN"));
        assertEquals("繁体中文", SubtitleTranslationSetting.getLanguageDisplayName("zh-TW"));
        Locale.setDefault(Locale.US);

        Prefers.getPrefers().edit().remove("subtitle_translation_target_language").commit();
        VodConfig.get().clear();
        VodConfig.get().config(new com.fongmi.android.tv.bean.Config());
        assertEquals("en", SubtitleTranslationSetting.getTargetLanguage());
    }

    @Test
    public void validatesHttpsEndpointsAndCloudflareAccountIdentifiers() {
        assertTrue(SubtitleTranslationSetting.isValidEndpoint(Service.OPENAI, "https://api.openai.com/v1"));
        assertTrue(SubtitleTranslationSetting.isValidEndpoint(Service.CUSTOM, "http://127.0.0.1:8080/v1/translate"));
        assertFalse(SubtitleTranslationSetting.isValidEndpoint(Service.GEMINI, "http://generativelanguage.googleapis.com/v1beta"));
        assertFalse(SubtitleTranslationSetting.isValidEndpoint(Service.OPENAI, "https://api.openai.com/v1?key=unsafe"));
        assertFalse(SubtitleTranslationSetting.isValidEndpoint(Service.OPENAI, "https://user:pass@api.openai.com/v1"));
        assertTrue(SubtitleTranslationSetting.isValidEndpoint(Service.CLOUDFLARE, "0123456789abcdef0123456789abcdef"));
        assertFalse(SubtitleTranslationSetting.isValidEndpoint(Service.CLOUDFLARE, "not-an-account"));
        assertNull(Service.find("unknown"));
    }

    @Test
    public void resolvesStableServiceDefaultsAndCloudflareAccountUrl() {
        Config openAi = new Config(Service.OPENAI, "", "key", "").withResolvedModel();
        assertEquals("gpt-4.1-mini", openAi.getModel());
        assertEquals("https://api.openai.com/v1", openAi.getUrl().toString());
        Config cloudflare = new Config(Service.CLOUDFLARE, "0123456789abcdef0123456789abcdef", "token", "");
        assertEquals("https://api.cloudflare.com/client/v4/accounts/0123456789abcdef0123456789abcdef", cloudflare.getUrl().toString());
    }
}
