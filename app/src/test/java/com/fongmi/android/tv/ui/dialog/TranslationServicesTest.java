package com.fongmi.android.tv.ui.dialog;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.text.InputType;
import android.view.View;

import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.FragmentActivity;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Service;
import com.fongmi.android.tv.databinding.DialogTranslationServiceBinding;
import com.fongmi.android.tv.databinding.DialogTranslationServicesBinding;
import com.fongmi.android.tv.setting.DanmakuSettingTest;
import com.fongmi.android.tv.setting.SubtitleTranslationSetting;
import com.fongmi.android.tv.setting.SubtitleTranslationSetting.Option;
import com.github.catvod.utils.Prefers;
import com.google.gson.JsonParser;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.util.ReflectionHelpers;

import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = DanmakuSettingTest.TestApp.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class TranslationServicesTest {

    @Before
    public void setUp() {
        Prefers.getPrefers().edit().clear().commit();
        com.fongmi.android.tv.bean.Config config = new com.fongmi.android.tv.bean.Config();
        config.setService(Service.EMPTY);
        VodConfig.get().config(config);
    }

    @After
    public void tearDown() {
        setUp();
    }

    @Test
    public void listsAllElevenServicesIncludingCustomAndMovesPriority() {
        FragmentActivity activity = Robolectric.buildActivity(FragmentActivity.class).create().start().resume().get();
        activity.setTheme(R.style.Theme_App);

        TranslationServicesDialog dialog = new TranslationServicesDialog();
        dialog.setShowsDialog(false);
        activity.getSupportFragmentManager().beginTransaction().add(dialog, "translation-services").commitNow();

        DialogTranslationServicesBinding binding = ReflectionHelpers.getField(dialog, "binding");
        assertNotNull(binding);
        assertEquals(SubtitleTranslationSetting.Service.values().length, binding.services.getChildCount());
        assertEquals(11, binding.services.getChildCount());
        List<Option> initial = SubtitleTranslationSetting.getOptions();
        assertTrue(initial.stream().anyMatch(o -> o.service() == SubtitleTranslationSetting.Service.CUSTOM));

        SubtitleTranslationSetting.Service first = initial.get(0).service();
        SubtitleTranslationSetting.Service second = initial.get(1).service();
        View secondRow = binding.services.getChildAt(1);
        View moveUp = secondRow.findViewById(R.id.moveUp);
        assertNotNull(moveUp);
        assertTrue(moveUp.isEnabled());
        moveUp.performClick();

        List<Option> moved = SubtitleTranslationSetting.getOptions();
        assertEquals(second, moved.get(0).service());
        assertEquals(first, moved.get(1).service());
    }

    @Test
    public void serviceDialogMasksPasswordPreservesInheritedSecretAndRejectsInvalidEndpoint() {
        com.fongmi.android.tv.bean.Config vod = new com.fongmi.android.tv.bean.Config();
        vod.setService(Service.objectFrom(JsonParser.parseString(
                "{\"translation\":{\"subtitle\":{\"OPENAI\":{\"key\":\"vod-secret-key\",\"endpoint\":\"https://api.openai.com/v1/chat/completions\",\"model\":\"gpt-4.1-mini\"}}}}")));
        VodConfig.get().config(vod);

        FragmentActivity activity = Robolectric.buildActivity(FragmentActivity.class).create().start().resume().get();
        activity.setTheme(R.style.Theme_App);

        TranslationServiceDialog.show(activity.getSupportFragmentManager(), SubtitleTranslationSetting.Service.OPENAI);
        TranslationServiceDialog dialog = (TranslationServiceDialog) activity.getSupportFragmentManager().findFragmentByTag("TranslationServiceDialog");
        assertNotNull(dialog);
        DialogTranslationServiceBinding binding = ReflectionHelpers.getField(dialog, "binding");
        assertNotNull(binding);
        int inputType = binding.serviceKey.getInputType();
        assertEquals(InputType.TYPE_TEXT_VARIATION_PASSWORD, inputType & InputType.TYPE_MASK_VARIATION);
        assertEquals(View.VISIBLE, binding.serviceKeyInheritedHint.getVisibility());
        assertEquals(View.VISIBLE, binding.serviceModelInput.getVisibility());
        assertTrue(binding.modelsList.getChildCount() > 0);

        // Untouched save keeps inherited secret out of local preferences.
        binding.serviceEnabled.setChecked(false);
        AlertDialog alert = (AlertDialog) dialog.requireDialog();
        alert.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        activity.getSupportFragmentManager().executePendingTransactions();
        assertEquals("", SubtitleTranslationSetting.getLocalConfig(SubtitleTranslationSetting.Service.OPENAI).key());
        assertFalse(SubtitleTranslationSetting.getOption(SubtitleTranslationSetting.Service.OPENAI).enabled());
        assertEquals("vod-secret-key", SubtitleTranslationSetting.getOption(SubtitleTranslationSetting.Service.OPENAI).config().key());

        // Invalid endpoint displays error and prevents saving.
        TranslationServiceDialog.show(activity.getSupportFragmentManager(), SubtitleTranslationSetting.Service.CUSTOM);
        TranslationServiceDialog customDialog = (TranslationServiceDialog) activity.getSupportFragmentManager().findFragmentByTag("TranslationServiceDialog");
        assertNotNull(customDialog);
        DialogTranslationServiceBinding customBinding = ReflectionHelpers.getField(customDialog, "binding");
        customBinding.serviceEndpoint.setText("ftp://bad-endpoint");
        AlertDialog customAlert = (AlertDialog) customDialog.requireDialog();
        customAlert.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        assertNotNull(customBinding.serviceEndpointInput.getError());
        assertTrue(customDialog.isAdded());
    }
}
