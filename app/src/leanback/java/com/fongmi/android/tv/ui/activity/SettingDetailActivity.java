package com.fongmi.android.tv.ui.activity;

import android.app.Activity;
import androidx.appcompat.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;

import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.ActivitySettingDetailBinding;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.theme.WebHtvAlertDialogBuilder;
import com.fongmi.android.tv.ui.base.BaseActivity;
import com.fongmi.android.tv.ui.dialog.LightDialog;

public class SettingDetailActivity extends BaseActivity {

    private static final int[] DETAIL_OPEN_MODES = {Setting.DETAIL_OPEN_ORIGINAL_ENHANCED, Setting.DETAIL_OPEN_FUSION, Setting.DETAIL_OPEN_ENHANCED, Setting.DETAIL_OPEN_PLAYER, Setting.DETAIL_OPEN_DIRECT};
    private static final int[] DETAIL_THEME_MODES = {Setting.DETAIL_STYLE_NATIVE, Setting.DETAIL_STYLE_PROFILE, Setting.DETAIL_STYLE_CINEMA};

    private ActivitySettingDetailBinding mBinding;

    public static void start(Activity activity) {
        activity.startActivity(new Intent(activity, SettingDetailActivity.class));
    }

    private String getSwitch(boolean value) {
        return getString(value ? R.string.setting_on : R.string.setting_off);
    }

    @Override
    protected ViewBinding getBinding() {
        return mBinding = ActivitySettingDetailBinding.inflate(getLayoutInflater());
    }

    @Override
    protected void initView(Bundle savedInstanceState) {
        mBinding.detailInteractionMode.requestFocus();
        setText();
    }

    @Override
    protected void initEvent() {
        mBinding.detailInteractionMode.setOnClickListener(this::setDetailOpenMode);
        mBinding.detailThemeMode.setOnClickListener(this::setDetailThemeMode);
        mBinding.detailBackdropSlide.setOnClickListener(this::setDetailBackdropSlide);
        mBinding.detailEpisodeFileSize.setOnClickListener(this::setTmdbEpisodeFileSize);
    }

    private void setText() {
        mBinding.detailInteractionModeText.setText(getDetailOpenModeText());
        mBinding.detailThemeModeText.setText(getDetailThemeModeText());
        mBinding.detailBackdropSlideText.setText(getSwitch(Setting.isTmdbDetailBackdropSlide()));
        mBinding.detailEpisodeFileSizeText.setText(getSwitch(Setting.isTmdbEpisodeFileSize()));
    }

    private void setDetailBackdropSlide(View view) {
        Setting.putTmdbDetailBackdropSlide(!Setting.isTmdbDetailBackdropSlide());
        setText();
    }

    private String getDetailOpenModeText() {
        String[] labels = getDetailOpenModes();
        int mode = Setting.getDetailOpenMode();
        for (int i = 0; i < DETAIL_OPEN_MODES.length; i++) if (DETAIL_OPEN_MODES[i] == mode) return labels[i];
        return labels[0];
    }

    private String[] getDetailOpenModes() {
        return new String[]{getString(R.string.setting_detail_open_original_enhanced), getString(R.string.setting_detail_open_fusion), getString(R.string.setting_detail_open_enhanced), getString(R.string.setting_detail_open_player), getString(R.string.setting_detail_open_direct)};
    }

    private String getDetailThemeModeText() {
        String[] labels = getDetailThemeModes();
        int mode = Setting.getDetailThemeMode();
        for (int i = 0; i < DETAIL_THEME_MODES.length; i++) if (DETAIL_THEME_MODES[i] == mode) return labels[i];
        return labels[0];
    }

    private String[] getDetailThemeModes() {
        return new String[]{getString(R.string.setting_detail_theme_native), getString(R.string.setting_detail_theme_profile), getString(R.string.setting_detail_theme_cinema)};
    }

    private void setDetailOpenMode(View view) {
        AlertDialog alert = new WebHtvAlertDialogBuilder(this, R.style.Theme_WebHTV_Dialog).setTitle(R.string.setting_detail_open_mode).setNegativeButton(R.string.dialog_negative, null).setSingleChoiceItems(getDetailOpenModes(), getDetailOpenModeIndex(), (dialog, which) -> {
            int mode = DETAIL_OPEN_MODES[which];
            Setting.putDetailOpenMode(mode);
            setText();
            dialog.dismiss();
        }).show();
        LightDialog.apply(alert);
    }

    private int getDetailOpenModeIndex() {
        int mode = Setting.getDetailOpenMode();
        for (int i = 0; i < DETAIL_OPEN_MODES.length; i++) if (DETAIL_OPEN_MODES[i] == mode) return i;
        return 0;
    }

    private void setDetailThemeMode(View view) {
        AlertDialog alert = new WebHtvAlertDialogBuilder(this, R.style.Theme_WebHTV_Dialog).setTitle(R.string.setting_detail_theme_mode).setNegativeButton(R.string.dialog_negative, null).setSingleChoiceItems(getDetailThemeModes(), getDetailThemeModeIndex(), (dialog, which) -> {
            Setting.putDetailThemeMode(DETAIL_THEME_MODES[which]);
            setText();
            dialog.dismiss();
        }).show();
        LightDialog.apply(alert);
    }

    private int getDetailThemeModeIndex() {
        int mode = Setting.getDetailThemeMode();
        for (int i = 0; i < DETAIL_THEME_MODES.length; i++) if (DETAIL_THEME_MODES[i] == mode) return i;
        return 0;
    }

    private void setTmdbEpisodeFileSize(View view) {
        Setting.putTmdbEpisodeFileSize(!Setting.isTmdbEpisodeFileSize());
        setText();
    }

    @Override
    protected void onResume() {
        super.onResume();
        setText();
    }
}
