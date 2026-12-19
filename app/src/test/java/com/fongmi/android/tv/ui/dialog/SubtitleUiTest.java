package com.fongmi.android.tv.ui.dialog;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.text.InputType;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;

import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.FragmentActivity;
import androidx.media3.common.C;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.databinding.DialogSubtitleSearchBinding;
import com.fongmi.android.tv.databinding.ViewSubtitleServiceBinding;
import com.fongmi.android.tv.event.ServerEvent;
import com.fongmi.android.tv.setting.DanmakuSettingTest;
import com.fongmi.android.tv.setting.SubtitleServiceSetting;
import com.fongmi.android.tv.setting.SubtitleServiceSetting.Service;
import com.fongmi.android.tv.utils.Util;
import com.github.catvod.utils.Prefers;
import com.google.gson.JsonParser;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.LooperMode;
import org.robolectric.util.ReflectionHelpers;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = DanmakuSettingTest.TestApp.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class SubtitleUiTest {
    @Test
    public void inheritedKeyStaysMaskedAndLocalEditsCanBeCleared() {
        Prefers.getPrefers().edit().clear().commit();
        var config = new com.fongmi.android.tv.bean.Config();
        config.setService(com.fongmi.android.tv.bean.Service.objectFrom(JsonParser.parseString(
                "{\"subtitle\":{\"subdl\":\"inherited\"}}")));
        VodConfig.get().config(config);
        FragmentActivity activity = Robolectric.buildActivity(FragmentActivity.class).setup().get();
        activity.setTheme(R.style.Theme_App);
        var manager = activity.getSupportFragmentManager();
        try {
            SubtitleServiceDialog.show(manager, Service.SUBDL);
            var dialog = (SubtitleServiceDialog) manager.findFragmentByTag("SubtitleServiceDialog");
            ViewSubtitleServiceBinding binding = ReflectionHelpers.getField(dialog, "binding");
            assertEquals("inherited", binding.serviceKey.getText().toString());
            assertEquals(InputType.TYPE_TEXT_VARIATION_PASSWORD, binding.serviceKey.getInputType() & InputType.TYPE_MASK_VARIATION);
            binding.serviceEnabledRow.performClick();
            save(dialog);
            assertFalse(SubtitleServiceSetting.getOption(Service.SUBDL).enabled());
            assertEquals("", SubtitleServiceSetting.getToken(Service.SUBDL));
            dialog.onServerEvent(new ServerEvent(ServerEvent.Type.SETTING, "late", ""));
            assertEquals("", SubtitleServiceSetting.getToken(Service.SUBDL));
            SubtitleServiceSetting.put(Service.SUBDL, true, "custom");
            SubtitleServiceDialog.show(manager, Service.SUBDL);
            dialog = (SubtitleServiceDialog) manager.findFragmentByTag("SubtitleServiceDialog");
            binding = ReflectionHelpers.getField(dialog, "binding");
            assertEquals("custom", binding.serviceKey.getText().toString());
            binding.serviceKey.setText("");
            save(dialog);
            assertEquals("", SubtitleServiceSetting.getToken(Service.SUBDL));
            assertEquals("inherited", SubtitleServiceSetting.getOption(Service.SUBDL).token());
            assertTrue(SubtitleServiceSetting.getOption(Service.SUBDL).isReady());
        } finally {
            VodConfig.get().config(new com.fongmi.android.tv.bean.Config());
            Prefers.getPrefers().edit().clear().commit();
        }
    }

    private static void save(SubtitleServiceDialog dialog) {
        var manager = dialog.getParentFragmentManager();
        ((AlertDialog) dialog.requireDialog()).getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        manager.executePendingTransactions();
    }

    @Test
    public void allNineFocusableRowsOpenTheirOwnEditorAndCancelWithoutSaving() {
        Prefers.getPrefers().edit().clear().commit();
        FragmentActivity activity = Robolectric.buildActivity(FragmentActivity.class).setup().get();
        activity.setTheme(R.style.Theme_App);
        var services = new SubtitleServicesDialog();
        services.setShowsDialog(false);
        activity.getSupportFragmentManager().beginTransaction().add(android.R.id.content, services).commitNow();
        ViewGroup rows = services.requireView().findViewById(R.id.services);
        var options = SubtitleServiceSetting.getOptions();
        assertEquals(9, rows.getChildCount());
        var manager = services.getChildFragmentManager();
        for (int index = 0; index < rows.getChildCount(); index++) {
            View row = rows.getChildAt(index);
            assertTrue(row.isFocusable());
            assertTrue(row.performClick());
            var editor = (SubtitleServiceDialog) manager.findFragmentByTag("SubtitleServiceDialog");
            assertEquals(options.get(index).service(), SubtitleServiceDialog.getService(editor.requireArguments()));
            var dialog = (androidx.appcompat.app.AlertDialog) editor.requireDialog();
            if ((index & 1) == 0) dialog.onBackPressed();
            else dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_NEGATIVE).performClick();
            org.robolectric.shadows.ShadowLooper.idleMainLooper();
            manager.executePendingTransactions();
            assertFalse(editor.isAdded());
        }
        assertEquals(options, SubtitleServiceSetting.getOptions());
    }

    @Test
    public void serviceDialogPersistsEnabledProviderAndTokenThroughVisibleControls() {
        Prefers.getPrefers().edit().clear().commit();
        FragmentActivity activity = Robolectric.buildActivity(FragmentActivity.class).create().start().resume().get();
        activity.setTheme(R.style.Theme_App);
        SubtitleServiceDialog.show(activity.getSupportFragmentManager(), Service.ASSRT);
        SubtitleServiceDialog dialog = (SubtitleServiceDialog) activity.getSupportFragmentManager().findFragmentByTag("SubtitleServiceDialog");
        assertNotNull(dialog);
        ViewSubtitleServiceBinding binding = ReflectionHelpers.getField(dialog, "binding");
        assertEquals(View.VISIBLE, binding.serviceKeyInput.getVisibility());
        binding.serviceKey.setText("test-token-123");
        binding.serviceEnabled.setChecked(true);
        save(dialog);
        assertTrue(SubtitleServiceSetting.getOption(Service.ASSRT).isReady());
        assertEquals("test-token-123", SubtitleServiceSetting.getToken(Service.ASSRT));
    }

    @Test
    public void trackDialogExposesSubtitleSearchActionAndOpensSearchForSamePlayer() {
        FragmentActivity activity = Robolectric.buildActivity(FragmentActivity.class).create().start().resume().get();
        activity.setTheme(R.style.Theme_App);
        SubtitleSearchDialogTest.TestPlayer player = new SubtitleSearchDialogTest.TestPlayer();
        TrackDialog dialog = TrackDialog.create().player(player).type(C.TRACK_TYPE_TEXT);
        dialog.setShowsDialog(false);
        activity.getSupportFragmentManager().beginTransaction().add(dialog, "track-dialog").commitNow();
        var binding = ReflectionHelpers.<com.fongmi.android.tv.databinding.DialogTrackBinding>getField(dialog, "binding");
        assertEquals(View.VISIBLE, binding.search.getVisibility());
        assertEquals(View.VISIBLE, binding.choose.getVisibility());
        binding.search.performClick();
        activity.getSupportFragmentManager().executePendingTransactions();
        assertTrue(activity.getSupportFragmentManager().getFragments().stream().anyMatch(SubtitleSearchDialog.class::isInstance));
    }

    @Test
    @Config(sdk = 28, application = DanmakuSettingTest.TestApp.class, qualifiers = "zh-rCN-w600dp-h760dp-night-420dpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void searchFormUsesChineseNightLayoutAndExportsOptionalFlavorCapture() throws Exception {
        var configuration = RuntimeEnvironment.getApplication().getResources().getConfiguration();
        assertEquals(android.content.res.Configuration.UI_MODE_NIGHT_YES, configuration.uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK);
        assertEquals("zh", configuration.getLocales().get(0).getLanguage());
        FragmentActivity activity = Robolectric.buildActivity(FragmentActivity.class).create().start().resume().get();
        activity.setTheme(R.style.Theme_App);
        SubtitleSearchDialog dialog = SubtitleSearchDialog.create().player(new SubtitleSearchDialogTest.TestPlayer());
        dialog.setShowsDialog(false);
        activity.getSupportFragmentManager().beginTransaction().add(dialog, "subtitle-search-capture").commitNow();
        DialogSubtitleSearchBinding binding = ReflectionHelpers.getField(dialog, "binding");
        binding.keyword.setText("藏海传");
        binding.episode.setText("第 21 集");
        assertTrue(binding.keyword.getText().length() > 0);
        assertTrue(binding.episode.getText().length() > 0);
        assertTrue(binding.searchButton.isClickable());
        SubtitleSearchDialogTest.deliver(dialog, com.fongmi.android.tv.bean.SubtitleSearchItem.result(Service.XUNLEI, 7, "藏海传 第21集.srt", "/tmp/藏海传.srt", "简体中文"));
        assertEquals(1, binding.recycler.getAdapter().getItemCount());

        String captures = System.getenv("WEBHTV_SUBTITLE_CAPTURES");
        if (captures == null || captures.isBlank()) return;
        File directory = new File(captures);
        assertTrue("capture directory must be created by the lead: " + directory, directory.isDirectory());
        View root = binding.getRoot();
        float density = root.getResources().getDisplayMetrics().density;
        int width = Math.round(600 * density);
        int height = Math.round(760 * density);
        root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.AT_MOST));
        root.layout(0, 0, width, root.getMeasuredHeight());
        Bitmap bitmap = Bitmap.createBitmap(width, root.getHeight(), Bitmap.Config.ARGB_8888);
        File output = new File(directory, "subtitle-search-" + (Util.isLeanback() ? "leanback" : "mobile") + "-zh-night.png");
        try {
            root.draw(new Canvas(bitmap));
            try (FileOutputStream stream = new FileOutputStream(output)) { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)); }
            assertTrue(output.length() > 0);
        } finally { bitmap.recycle(); }
    }

    @Test
    public void subtitleSettingsExposeOnlyUpstreamServicesInBothFlavors() throws Exception {
        Path src = Files.isDirectory(Path.of("src/leanback")) ? Path.of("src") : Path.of("app/src");
        for (String layout : new String[]{"leanback/res/layout/activity_setting_subtitle.xml", "mobile/res/layout/fragment_setting_subtitle.xml"}) {
            String xml = Files.readString(src.resolve(layout));
            assertTrue(layout, xml.contains("@+id/subtitleServices"));
            assertFalse(layout, xml.contains("@+id/subtitleAssrtToken"));
            assertFalse(layout, xml.contains("@string/player_subtitle_source"));
        }
        for (String controller : new String[]{"leanback/java/com/fongmi/android/tv/ui/activity/SettingSubtitleActivity.java",
                "mobile/java/com/fongmi/android/tv/ui/fragment/SettingSubtitleFragment.java"}) {
            String java = Files.readString(src.resolve(controller));
            assertFalse(controller, java.contains("SubtitleProviderRegistry"));
            assertFalse(controller, java.contains("subtitleAssrtToken"));
            assertTrue(controller, java.contains("subtitleServices.setOnClickListener"));
        }
    }
}
