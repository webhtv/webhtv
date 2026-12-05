package com.fongmi.android.tv.ui.activity;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;

import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.ActivitySettingTmdbBinding;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.metadata.DetailMetadata;
import com.fongmi.android.tv.metadata.MetadataPreferences;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.ui.base.BaseActivity;
import com.fongmi.android.tv.ui.dialog.TmdbSourceDialog;
import com.fongmi.android.tv.ui.dialog.MetadataFieldRulesDialog;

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
        mBinding.metadataEnabled.requestFocus();
        setText();
    }

    @Override
    protected void initEvent() {
        mBinding.metadataEnabled.setOnClickListener(this::setMetadataEnabled);
        mBinding.metadataDouban.setOnClickListener(this::setMetadataDouban);
        mBinding.metadataBangumi.setOnClickListener(this::setMetadataBangumi);
        mBinding.metadataImdb.setOnClickListener(v -> { MetadataPreferences.setImdbEnabled(!MetadataPreferences.isImdbEnabled()); setText(); });
        mBinding.metadataWikidata.setOnClickListener(v -> { MetadataPreferences.setWikidataEnabled(!MetadataPreferences.isWikidataEnabled()); setText(); });
        mBinding.metadataTerms.setOnClickListener(v -> new androidx.appcompat.app.AlertDialog.Builder(this).setTitle(R.string.metadata_enrichment_terms).setMessage(R.string.metadata_enrichment_terms_body).setPositiveButton(android.R.string.ok, null).show());
        mBinding.metadataFieldRules.setOnClickListener(v -> MetadataFieldRulesDialog.show(this));
        mBinding.tmdbSource.setOnClickListener(this::setTmdbSource);
        mBinding.tmdbMatchMode.setOnClickListener(this::setTmdbMatchMode);
        mBinding.historyAggregation.setOnClickListener(this::setHistoryAggregation);
    }

    private void setText() {
        boolean enabled = MetadataPreferences.isEnabled();
        mBinding.metadataImdbText.setText(getSwitch(MetadataPreferences.isImdbEnabled()));
        mBinding.metadataWikidataText.setText(getSwitch(MetadataPreferences.isWikidataEnabled()));
        mBinding.metadataImdb.setVisibility(enabled ? View.VISIBLE : View.GONE);
        mBinding.metadataWikidata.setVisibility(enabled ? View.VISIBLE : View.GONE);
        mBinding.metadataImdb.setContentDescription(getString(R.string.setting_metadata_imdb) + ", " + getSwitch(MetadataPreferences.isImdbEnabled()));
        mBinding.metadataWikidata.setContentDescription(getString(R.string.setting_metadata_wikidata) + ", " + getSwitch(MetadataPreferences.isWikidataEnabled()));
        String state = getSwitch(enabled);
        mBinding.metadataEnabledText.setText(state);
        mBinding.metadataEnabled.setContentDescription(getString(R.string.setting_metadata_enabled) + ", " + state);
        state = getSwitch(MetadataPreferences.isSourceEnabled(DetailMetadata.Source.DOUBAN));
        mBinding.metadataDoubanText.setText(state);
        mBinding.metadataDouban.setContentDescription(getString(R.string.setting_metadata_douban) + ", " + state);
        state = getSwitch(MetadataPreferences.isSourceEnabled(DetailMetadata.Source.BANGUMI));
        mBinding.metadataBangumiText.setText(state);
        mBinding.metadataBangumi.setContentDescription(getString(R.string.setting_metadata_bangumi) + ", " + state);
        mBinding.metadataDouban.setVisibility(enabled ? View.VISIBLE : View.GONE);
        mBinding.metadataBangumi.setVisibility(enabled ? View.VISIBLE : View.GONE);
        mBinding.metadataEnabled.setNextFocusDownId(enabled ? R.id.metadataDouban : R.id.metadataTerms);
        mBinding.metadataFieldRules.setNextFocusUpId(R.id.metadataTerms);
        mBinding.metadataTerms.setNextFocusUpId(enabled ? R.id.metadataWikidata : R.id.metadataEnabled);
        mBinding.tmdbSource.setNextFocusUpId(R.id.metadataFieldRules);
        mBinding.tmdbMatchMode.setNextFocusDownId(Setting.isTmdbReady() ? R.id.historyAggregation : R.id.tmdbMatchMode);
        mBinding.tmdbSourceText.setText(getString(Setting.isTmdbReady() ? R.string.setting_configured : R.string.setting_unconfigured));
        mBinding.tmdbMatchModeText.setText((tmdbMatchMode = getResources().getStringArray(R.array.select_tmdb_match_mode))[Setting.getTmdbMatchMode()]);
        mBinding.historyAggregation.setVisibility(Setting.isTmdbReady() ? View.VISIBLE : View.GONE);
        mBinding.historyAggregationText.setText(getSwitch(Setting.isHistoryAggregationByTmdb()));
    }

    private void setMetadataEnabled(View view) {
        MetadataPreferences.setEnabled(!MetadataPreferences.isEnabled());
        setText();
    }

    private void setMetadataDouban(View view) {
        if (!MetadataPreferences.isEnabled()) return;
        MetadataPreferences.setSourceEnabled(DetailMetadata.Source.DOUBAN, !MetadataPreferences.isSourceEnabled(DetailMetadata.Source.DOUBAN));
        setText();
    }

    private void setMetadataBangumi(View view) {
        if (!MetadataPreferences.isEnabled()) return;
        MetadataPreferences.setSourceEnabled(DetailMetadata.Source.BANGUMI, !MetadataPreferences.isSourceEnabled(DetailMetadata.Source.BANGUMI));
        setText();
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
