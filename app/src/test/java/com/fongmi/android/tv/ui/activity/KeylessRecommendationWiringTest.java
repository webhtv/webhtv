package com.fongmi.android.tv.ui.activity;

import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.TmdbConfig;
import com.fongmi.android.tv.bean.TmdbItem;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.databinding.ActivityTmdbDetailBinding;
import com.fongmi.android.tv.service.PersonalRecommendationService;
import com.fongmi.android.tv.setting.DetailRuntimeModePolicy;
import com.fongmi.android.tv.setting.Setting;
import com.github.catvod.Init;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.util.ReflectionHelpers;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.List;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = 28, application = KeylessRecommendationWiringTest.QuietApp.class)
public class KeylessRecommendationWiringTest {
    public static class QuietApp extends App {
        @Override public void onCreate() { Init.set(this); }
    }

    private TmdbDetailActivity activity;
    private Vod vod;

    @Before public void setUp() throws Exception {
        Init.set(RuntimeEnvironment.getApplication());
        activity = Robolectric.buildActivity(TmdbDetailActivity.class).get();
        activity.setTheme(R.style.Theme_Base);
        invoke("initModeController", new Class<?>[0]);
        vod = new Vod();
        vod.setName("无钥匙电影");
        ReflectionHelpers.setField(activity, "vod", vod);
        ReflectionHelpers.setField(activity, "tmdbConfig", new TmdbConfig());
        Setting.putPersonalRecommendation(true);
    }

    @Test public void titleSearchLinksRenderWithoutMatchedTmdbDetail() throws Exception {
        ActivityTmdbDetailBinding binding = linkBinding();
        invoke("bindExternalLinks", new Class<?>[0]);
        assertEquals(View.VISIBLE, binding.externalLinksTitle.getVisibility());
        assertEquals(3, binding.externalLinksContainer.getChildCount());
        String[] names = {"豆瓣", "烂番茄", "Metacritic"};
        for (int i = 0; i < names.length; i++) {
            android.view.ViewGroup row = (android.view.ViewGroup) binding.externalLinksContainer.getChildAt(i);
            assertEquals(names[i], ((TextView) row.getChildAt(0)).getText().toString());
            assertTrue(row.isFocusable());
            assertTrue(row.isClickable());
        }
    }

    @Test public void missingTitleDoesNotCreateEmptySearchLinks() throws Exception {
        vod.setName("");
        ActivityTmdbDetailBinding binding = linkBinding();
        invoke("bindExternalLinks", new Class<?>[0]);
        assertEquals(0, binding.externalLinksContainer.getChildCount());
        assertEquals(View.GONE, binding.externalLinksTitle.getVisibility());
    }

    @Test public void siteDisabledRecommendationServiceCannotReuseEffectiveTmdbCredentials() throws Exception {
        TmdbConfig ready = TmdbConfig.objectFrom("{\"apiKey\":\"fixture-not-a-real-key\"}");
        ReflectionHelpers.setField(activity, "tmdbConfig", ready);
        ReflectionHelpers.setField(activity, "activeRuntimeDecision", new DetailRuntimeModePolicy.Decision(1, true, false));
        PersonalRecommendationService service = (PersonalRecommendationService) invoke("personalRecommendationService", new Class<?>[0]);
        TmdbConfig effective = ReflectionHelpers.getField(service, "tmdbConfig");
        assertFalse(effective.isReady());
        assertTrue(ready.isReady());
    }

    @Test public void keylessRequestAcceptsOnlyCurrentTitleGenerationAndRequest() throws Exception {
        ReflectionHelpers.setField(activity, "loadGeneration", 7);
        ReflectionHelpers.setField(activity, "personalRecommendationGeneration", 2);
        assertTrue(current(vod, 7, 2));
        assertFalse(current(new Vod(), 7, 2));
        assertFalse(current(vod, 6, 2));
        assertFalse(current(vod, 7, 1));
        Setting.putPersonalRecommendation(false);
        assertFalse(current(vod, 7, 2));
    }

    @Test public void sameVodRetitleInvalidatesOldRecommendationRequest() throws Exception {
        seedRows();
        String before = vod.getName();
        vod.setName("修正后的影片");
        Setting.putPersonalRecommendation(false);
        invoke("reloadPersonalRecommendationsAfterMatch", new Class<?>[]{TmdbItem.class, String.class}, null, before);
        assertEquals(1, (int) ReflectionHelpers.getField(activity, "personalRecommendationGeneration"));
        assertTrue(((List<?>) ReflectionHelpers.getField(activity, "personalAiItems")).isEmpty());
        assertTrue(((List<?>) ReflectionHelpers.getField(activity, "personalDoubanItems")).isEmpty());
        Setting.putPersonalRecommendation(true);
        assertFalse(current(vod, 0, 0));
        assertTrue(current(vod, 0, 1));
    }

    @Test public void changedMatchedIdentityInvalidatesEvenUnchangedTitle() throws Exception {
        seedRows();
        TmdbItem previous = new TmdbItem(1, "movie", vod.getName(), "", "", "", "");
        ReflectionHelpers.setField(activity, "matchedTmdbItem", new TmdbItem(2, "movie", vod.getName(), "", "", "", ""));
        Setting.putPersonalRecommendation(false);
        invoke("reloadPersonalRecommendationsAfterMatch", new Class<?>[]{TmdbItem.class, String.class}, previous, vod.getName());
        assertEquals(1, (int) ReflectionHelpers.getField(activity, "personalRecommendationGeneration"));
        assertTrue(((List<?>) ReflectionHelpers.getField(activity, "personalAiItems")).isEmpty());
    }

    @Test public void sameIdentityMetadataCompletionPreservesRowsAndRequest() throws Exception {
        seedRows();
        ReflectionHelpers.setField(activity, "personalRecommendationGeneration", 1);
        ReflectionHelpers.setField(activity, "personalRecommendationLoadGeneration", 0);
        TmdbItem previous = new TmdbItem(1, "movie", vod.getName(), "", "", "", "");
        ReflectionHelpers.setField(activity, "matchedTmdbItem", new TmdbItem(1, "movie", vod.getName(), "", "new metadata", "", ""));
        invoke("reloadPersonalRecommendationsAfterMatch", new Class<?>[]{TmdbItem.class, String.class}, previous, vod.getName());
        assertEquals(1, (int) ReflectionHelpers.getField(activity, "personalRecommendationGeneration"));
        assertEquals(1, ((List<?>) ReflectionHelpers.getField(activity, "personalAiItems")).size());
        assertEquals(1, ((List<?>) ReflectionHelpers.getField(activity, "personalDoubanItems")).size());
    }

    @Test public void cancelledInitialBindStillStartsRecommendationsOnSameMatch() throws Exception {
        ReflectionHelpers.setField(activity, "loadGeneration", 2);
        ReflectionHelpers.setField(activity, "personalRecommendationLoadGeneration", 1);
        ReflectionHelpers.setField(activity, "personalRecommendationGeneration", 3);
        Setting.putPersonalRecommendation(false);
        invoke("reloadPersonalRecommendationsAfterMatch", new Class<?>[]{TmdbItem.class, String.class}, null, vod.getName());
        assertEquals(4, (int) ReflectionHelpers.getField(activity, "personalRecommendationGeneration"));
        assertEquals(2, (int) ReflectionHelpers.getField(activity, "personalRecommendationLoadGeneration"));
    }

    private void seedRows() {
        TmdbItem item = new TmdbItem(0, "movie", "缓存推荐", "", "", "", "");
        ((List<TmdbItem>) ReflectionHelpers.getField(activity, "personalAiItems")).add(item);
        ((List<TmdbItem>) ReflectionHelpers.getField(activity, "personalDoubanItems")).add(item);
    }

    private ActivityTmdbDetailBinding linkBinding() throws Exception {
        Constructor<?> constructor = ActivityTmdbDetailBinding.class.getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        ActivityTmdbDetailBinding binding = (ActivityTmdbDetailBinding) constructor.newInstance(new Object[constructor.getParameterCount()]);
        ReflectionHelpers.setField(binding, "externalLinksContainer", new LinearLayout(activity));
        ReflectionHelpers.setField(binding, "externalLinksTitle", new TextView(activity));
        ReflectionHelpers.setField(activity, "binding", binding);
        return binding;
    }

    private boolean current(Vod current, int generation, int request) throws Exception {
        return (boolean) invoke("isCurrentPersonalRecommendation", new Class<?>[]{Vod.class, int.class, int.class}, current, generation, request);
    }

    private Object invoke(String name, Class<?>[] types, Object... args) throws Exception {
        Method method = TmdbDetailActivity.class.getDeclaredMethod(name, types);
        method.setAccessible(true);
        return method.invoke(activity, args);
    }
}
