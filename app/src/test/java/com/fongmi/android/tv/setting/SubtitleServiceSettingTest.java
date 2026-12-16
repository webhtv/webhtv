package com.fongmi.android.tv.setting;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.api.SubtitleQuery;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Service.Group;
import com.fongmi.android.tv.setting.SubtitleServiceSetting.Option;
import com.fongmi.android.tv.setting.SubtitleServiceSetting.Service;
import com.github.catvod.Init;
import com.github.catvod.utils.Prefers;
import com.google.gson.JsonParser;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = SubtitleServiceSettingTest.TestApp.class, qualifiers = "zh-rCN", shadows = SubtitleServiceSettingTest.ShadowBaseLoader.class)
public class SubtitleServiceSettingTest {

    public static class TestApp extends App {
        @Override
        public void onCreate() {
            Init.set(this);
        }
    }

    @org.robolectric.annotation.Implements(com.fongmi.android.tv.api.loader.BaseLoader.class)
    public static class ShadowBaseLoader {
        @org.robolectric.annotation.Implementation
        protected void __constructor__() {
        }

        @org.robolectric.annotation.Implementation
        public java.util.concurrent.Future<?> clear() {
            return java.util.concurrent.CompletableFuture.completedFuture(null);
        }

        @org.robolectric.annotation.Implementation
        public java.util.concurrent.Future<?> clear(String reason) {
            return java.util.concurrent.CompletableFuture.completedFuture(null);
        }
    }

    @Before
    public void setUp() {
        Prefers.getPrefers().edit().clear().commit();
        com.fongmi.android.tv.bean.Config cfg = new com.fongmi.android.tv.bean.Config();
        cfg.setService(com.fongmi.android.tv.bean.Service.EMPTY);
        VodConfig.get().config(cfg);
    }

    @After
    public void tearDown() {
        com.fongmi.android.tv.bean.Config cfg = new com.fongmi.android.tv.bean.Config();
        cfg.setService(com.fongmi.android.tv.bean.Service.EMPTY);
        VodConfig.get().config(cfg);
        Prefers.getPrefers().edit().clear().commit();
    }

    @Test
    public void migratesNestedAssrtOnceAndPreservesLegacyPreferencesAfterClear() {
        var prefs = Prefers.getPrefers();
        String environment = "{\"assrt\":{\"ASSRT_TOKEN\":\" nested \"},\"ASSRT_TOKEN\":\"root\"}";
        prefs.edit().putString("subtitle_source_environment", environment).putString("subtitle_assrt_token", "older").apply();

        Option migrated = SubtitleServiceSetting.getOption(Service.ASSRT);
        assertTrue(migrated.isReady());
        assertEquals("nested", migrated.token());
        assertEquals("nested", prefs.getString("subtitle_search_token", null));
        assertTrue(prefs.getBoolean("subtitle_service_assrt_enabled", false));
        assertTrue(prefs.getBoolean("subtitle_service_legacy_assrt_migrated", false));

        SubtitleServiceSetting.put(Service.ASSRT, true, "");
        assertEquals("", SubtitleServiceSetting.getToken(Service.ASSRT));
        assertFalse(SubtitleServiceSetting.getOption(Service.ASSRT).isReady());
        assertEquals(environment, prefs.getString("subtitle_source_environment", null));
        assertEquals("older", prefs.getString("subtitle_assrt_token", null));
    }

    @Test
    public void migratesRootAssrtOnDirectReadAndRespectsDisable() {
        Prefers.getPrefers().edit().putString("subtitle_source_environment", "{\"ASSRT_TOKEN\":\" root \"}")
                .putString("subtitle_assrt_token", "older").apply();
        assertEquals("root", SubtitleServiceSetting.getToken(Service.ASSRT));
        assertTrue(SubtitleServiceSetting.getOption(Service.ASSRT).isReady());
        SubtitleServiceSetting.put(Service.ASSRT, false, null);
        assertFalse(SubtitleServiceSetting.getOption(Service.ASSRT).enabled());
        assertEquals("root", SubtitleServiceSetting.getToken(Service.ASSRT));
    }

    @Test
    public void malformedEnvironmentFallsBackToStandaloneAssrtWithoutMutatingIt() {
        var prefs = Prefers.getPrefers();
        prefs.edit().putString("subtitle_source_environment", "{").putString("subtitle_assrt_token", " old ").apply();
        assertEquals("old", SubtitleServiceSetting.getToken(Service.ASSRT));
        assertTrue(SubtitleServiceSetting.getOption(Service.ASSRT).isReady());
        assertEquals(" old ", prefs.getString("subtitle_assrt_token", null));
        assertEquals("{", prefs.getString("subtitle_source_environment", null));
    }

    @Test
    public void invalidLegacyAssrtIsCheckedOnlyOnce() {
        var prefs = Prefers.getPrefers();
        prefs.edit().putString("subtitle_source_environment", "{\"assrt\":{\"ASSRT_TOKEN\":\"令牌\"},\"ASSRT_TOKEN\":123}")
                .putString("subtitle_assrt_token", "密钥").apply();
        assertFalse(SubtitleServiceSetting.getOption(Service.ASSRT).isReady());
        assertFalse(prefs.contains("subtitle_search_token"));
        assertFalse(prefs.contains("subtitle_service_assrt_enabled"));
        assertTrue(prefs.getBoolean("subtitle_service_legacy_assrt_migrated", false));
        prefs.edit().putString("subtitle_assrt_token", "late").apply();
        assertEquals("", SubtitleServiceSetting.getToken(Service.ASSRT));
    }

    @Test
    public void existingUpstreamTokenBlocksLegacyAssrt() {
        var prefs = Prefers.getPrefers();
        prefs.edit().putString("subtitle_search_token", "current").putString("subtitle_assrt_token", "old").apply();
        assertEquals("current", SubtitleServiceSetting.getOption(Service.ASSRT).token());
        assertFalse(prefs.contains("subtitle_service_assrt_enabled"));
        assertTrue(prefs.getBoolean("subtitle_service_legacy_assrt_migrated", false));
    }

    @Test
    public void explicitlyConfiguredAssrtBlocksMigrationEvenWithoutLocalToken() {
        var prefs = Prefers.getPrefers();
        for (boolean enabled : new boolean[]{false, true}) {
            prefs.edit().clear().putBoolean("subtitle_service_assrt_enabled", enabled).putString("subtitle_assrt_token", "old").apply();
            assertEquals(enabled, SubtitleServiceSetting.getOption(Service.ASSRT).enabled());
            assertEquals("", SubtitleServiceSetting.getToken(Service.ASSRT));
            assertTrue(prefs.getBoolean("subtitle_service_legacy_assrt_migrated", false));
        }
    }

    @Test
    public void disableBeforeFirstReadPreventsLegacyAssrtImport() {
        var prefs = Prefers.getPrefers();
        prefs.edit().putString("subtitle_assrt_token", "old").apply();
        SubtitleServiceSetting.put(Service.ASSRT, false, null);
        assertTrue(prefs.getBoolean("subtitle_service_legacy_assrt_migrated", false));
        assertEquals("", SubtitleServiceSetting.getToken(Service.ASSRT));
        assertFalse(SubtitleServiceSetting.getOption(Service.ASSRT).isReady());
    }

    @Test
    public void clearingConfigDropsInheritedTokensButPreservesAppOverrides() {
        var config = VodConfig.get().getConfig();
        config.setService(com.fongmi.android.tv.bean.Service.objectFrom(JsonParser.parseString("""
                {"subtitle":{"assrt":" from-config ","subdl":"default","subsource":123},
                 "translation":{"subtitle":{"targetLanguage":"zh-TW","priority":["GEMINI","OPENAI"],"GEMINI":{"key":"inherited-key","model":"gemini-2.5-flash"}},"audio":{"OPENAI":{"key":"audio-only"}}},"unknown":true}
                """)));
        assertEquals("from-config", SubtitleServiceSetting.getOption(Service.ASSRT).token());
        assertEquals("", SubtitleServiceSetting.getOption(Service.SUBSOURCE).token());
        Group translation = config.getService().getSubtitleTranslation();
        assertEquals("zh-TW", translation.getTargetLanguage());
        assertEquals(List.of("GEMINI", "OPENAI"), translation.getPriority());
        assertEquals("inherited-key", translation.getProvider("gemini").getKey());
        assertEquals("", translation.getProvider("OPENAI").getKey());
        var serialized = App.gson().toJsonTree(config.getService()).getAsJsonObject();
        assertTrue(serialized.has("translation"));
        assertTrue(serialized.getAsJsonObject("translation").has("subtitle"));
        assertFalse(serialized.getAsJsonObject("translation").has("audio"));
        assertFalse(serialized.has("unknown"));
        SubtitleServiceSetting.put(Service.SUBDL, true, "local");
        VodConfig.get().clear();
        assertFalse(SubtitleServiceSetting.getOption(Service.ASSRT).isReady());
        assertEquals("", SubtitleServiceSetting.getOption(Service.ASSRT).token());
        assertEquals("local", SubtitleServiceSetting.getOption(Service.SUBDL).token());
        VodConfig.get().config(new com.fongmi.android.tv.bean.Config());
        SubtitleServiceSetting.put(Service.SUBDL, true, "");
        assertFalse(SubtitleServiceSetting.getOption(Service.SUBDL).isReady());
    }

    @Test
    public void malformedProvidersAndUnknownTranslationFieldsAreDiscarded() {
        var bean = com.fongmi.android.tv.bean.Service.objectFrom(JsonParser.parseString("""
                {"translation":{"subtitle":{"targetLanguage":false,"priority":{},"OPENAI":{"key":{"unknown":"discard"},
                "model":" text ","unknown":"discard"},"OTHER":{"key":"discard"}},"audio":{"key":"discard"}}}
                """));
        Group group = bean.getSubtitleTranslation();
        assertEquals("", group.getTargetLanguage());
        assertTrue(group.getPriority().isEmpty());
        assertEquals("text", group.getProvider("OPENAI").getModel());
        assertEquals("", group.getProvider("OPENAI").getKey());
        assertEquals(com.fongmi.android.tv.bean.Service.Provider.EMPTY, group.getProvider("OTHER"));
        assertFalse(App.gson().toJson(bean).contains("discard"));
        assertEquals(Group.EMPTY, com.fongmi.android.tv.bean.Service.EMPTY.getSubtitleTranslation());
    }

    @Test
    public void chineseLocaleOrdersChineseServicesAndTokenlessFirst() {
        List<Service> ordered = SubtitleServiceSetting.getOptions().stream().map(Option::service).toList();
        assertEquals(9, ordered.size());
        // Chinese-named services (Shooter, Xunlei, ASSRT) come before Latin-named ones; tokenless before token-required.
        assertTrue(ordered.indexOf(Service.SHOOTER) < ordered.indexOf(Service.ASSRT));
        assertTrue(ordered.indexOf(Service.XUNLEI) < ordered.indexOf(Service.ASSRT));
        assertTrue(ordered.indexOf(Service.ASSRT) < ordered.indexOf(Service.GESTDOWN));
        assertTrue(ordered.indexOf(Service.SUBTITLEDB) < ordered.indexOf(Service.SUBDL));
        assertTrue(ordered.indexOf(Service.SUBTIS) < ordered.indexOf(Service.OPENSUBTITLES));
    }

    @Test
    public void vodConfigTokenInheritanceAndUntouchedSavePreservesConfigToken() {
        com.fongmi.android.tv.bean.Service serviceBean = com.fongmi.android.tv.bean.Service.objectFrom(JsonParser.parseString(
                "{\"subtitle\":{\"assrt\":\"cfg-assrt-token\",\"subdl\":\"cfg-subdl-key\",\"opensubtitles\":\"cfg-os-key\"}}"));
        com.fongmi.android.tv.bean.Config cfg = new com.fongmi.android.tv.bean.Config();
        cfg.setService(serviceBean);
        VodConfig.get().config(cfg);

        Option inherited = SubtitleServiceSetting.getOption(Service.ASSRT);
        assertEquals("cfg-assrt-token", inherited.token());
        assertTrue(inherited.enabled());
        assertTrue(inherited.isReady());
        assertEquals("", SubtitleServiceSetting.getToken(Service.ASSRT));

        // Saving with editedToken == null (user did not modify displayed inherited token) keeps local token unset.
        SubtitleServiceSetting.put(Service.ASSRT, false, null);
        assertEquals("", SubtitleServiceSetting.getToken(Service.ASSRT));
        Option disabled = SubtitleServiceSetting.getOption(Service.ASSRT);
        assertFalse(disabled.enabled());
        assertFalse(disabled.isReady());
        assertEquals("cfg-assrt-token", disabled.token());

        // Explicit local override replaces effective token; clearing restores inherited config token.
        SubtitleServiceSetting.put(Service.ASSRT, true, "local-override");
        assertEquals("local-override", SubtitleServiceSetting.getOption(Service.ASSRT).token());
        SubtitleServiceSetting.put(Service.ASSRT, true, "");
        assertEquals("", SubtitleServiceSetting.getToken(Service.ASSRT));
        assertEquals("cfg-assrt-token", SubtitleServiceSetting.getOption(Service.ASSRT).token());
    }

    @Test
    public void tokenValidationRejectsEmptyAndNonAsciiForHeaderAuthServices() {
        assertFalse(SubtitleServiceSetting.canEnable(Service.ASSRT, ""));
        assertFalse(SubtitleServiceSetting.canEnable(Service.ASSRT, "中文令牌"));
        assertTrue(SubtitleServiceSetting.canEnable(Service.ASSRT, "valid-ascii-token"));
        assertFalse(SubtitleServiceSetting.canEnable(Service.OPENSUBTITLES, "bad\nheader"));
        assertFalse(SubtitleServiceSetting.canEnable(Service.SUBSOURCE, "密钥"));
        assertTrue(SubtitleServiceSetting.canEnable(Service.SUBSOURCE, "subsource-key-123"));
        assertTrue(SubtitleServiceSetting.canEnable(Service.XUNLEI, null));
    }

    @Test
    public void subtitleQueryParsesEpisodesAndNormalizesNfkc() {
        SubtitleQuery q1 = SubtitleQuery.from("Severance", "S02E05");
        assertEquals("Severance", q1.title());
        assertEquals("2", q1.season());
        assertEquals("5", q1.episode());

        SubtitleQuery q2 = SubtitleQuery.from("三体", "第２季第０５集");
        assertEquals("三体", q2.title());
        assertEquals("2", q2.season());
        assertEquals("5", q2.episode());

        SubtitleQuery q3 = SubtitleQuery.from("Dune S01E03", "8");
        assertEquals("Dune", q3.title());
        assertEquals("1", q3.season());
        assertEquals("8", q3.episode());

        assertEquals("第12集", SubtitleQuery.episodeInput("第12集"));
        assertEquals("", SubtitleQuery.episodeInput("预告片"));
    }

    @Test(expected = IllegalArgumentException.class)
    public void subtitleQueryRejectsInvalidEpisodeInput() {
        SubtitleQuery.from("Movie", "invalid-ep");
    }
}
