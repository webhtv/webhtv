package com.fongmi.android.tv.ui.activity;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;

import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.ActivitySettingTmdbBinding;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.ui.base.BaseActivity;
import com.fongmi.android.tv.ui.dialog.TmdbSourceDialog;

public class SettingTmdbActivity extends BaseActivity {

    private ActivitySettingTmdbBinding mBinding;
    private String[] tmdbMatchMode;

    public static void start(Activity activity) {
        activity.startActivity(new Intent(activity, SettingTmdbActivity.class));
    }

    private String getSwitch(boolean value) {
        return getString(value ? R.string.setting_on : R.string.setting_off);
    }

    @Override
    protected ViewBinding getBinding() {
        return mBinding = ActivitySettingTmdbBinding.inflate(getLayoutInflater());
    }

    @Override
    protected void initView(Bundle savedInstanceState) {
        mBinding.tmdbSource.requestFocus();
        setText();
    }

    @Override
    protected void initEvent() {
        mBinding.tmdbSource.setOnClickListener(this::setTmdbSource);
        mBinding.tmdbMatchMode.setOnClickListener(this::setTmdbMatchMode);
        mBinding.historyAggregation.setOnClickListener(this::setHistoryAggregation);
    }

    private void setText() {
        mBinding.tmdbSourceText.setText(getString(Setting.isTmdbReady() ? R.string.setting_configured : R.string.setting_unconfigured));
        mBinding.tmdbMatchModeText.setText((tmdbMatchMode = getResources().getStringArray(R.array.select_tmdb_match_mode))[Setting.getTmdbMatchMode()]);
        mBinding.historyAggregation.setVisibility(Setting.isTmdbReady() ? View.VISIBLE : View.GONE);
        mBinding.historyAggregationText.setText(getSwitch(Setting.isHistoryAggregationByTmdb()));
    }

    private void setTmdbSource(View view) {
        TmdbSourceDialog.create(this).onDismiss(this::setText).show();
    }

    private void setTmdbMatchMode(View view) {
        Setting.putTmdbMatchMode((Setting.getTmdbMatchMode() + 1) % tmdbMatchMode.length);
        setText();
    }

    private void setHistoryAggregation(View view) {
        Setting.putHistoryAggregationByTmdb(!Setting.isHistoryAggregationByTmdb());
        RefreshEvent.history();
        setText();
    }

    @Override
    protected void onResume() {
        super.onResume();
        setText();
    }
}
