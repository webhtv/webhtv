package com.fongmi.android.tv.ui.fragment;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.FragmentSettingTmdbBinding;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.metadata.MetadataPreferences;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.ui.base.BaseFragment;
import com.fongmi.android.tv.ui.dialog.TmdbSourceDialog;
import com.fongmi.android.tv.ui.dialog.MetadataFieldRulesDialog;

public class SettingTmdbFragment extends BaseFragment {

    private FragmentSettingTmdbBinding mBinding;
    private String[] tmdbMatchMode;

    public static SettingTmdbFragment newInstance() {
        return new SettingTmdbFragment();
    }

    private String getSwitch(boolean value) {
        return getString(value ? R.string.setting_on : R.string.setting_off);
    }

    @Override
    protected ViewBinding getBinding(@NonNull LayoutInflater inflater, @Nullable ViewGroup container) {
        return mBinding = FragmentSettingTmdbBinding.inflate(inflater, container, false);
    }

    @Override
    protected void initView() {
        setText();
    }

    @Override
    protected void initEvent() {
        mBinding.metadataEnabled.setOnClickListener(this::setMetadataEnabled);
        mBinding.metadataWikidata.setOnClickListener(v -> { MetadataPreferences.setWikidataEnabled(!MetadataPreferences.isWikidataEnabled()); setText(); });
        mBinding.metadataTerms.setOnClickListener(v -> new androidx.appcompat.app.AlertDialog.Builder(requireContext()).setTitle(R.string.metadata_enrichment_terms).setMessage(R.string.metadata_enrichment_terms_body).setPositiveButton(android.R.string.ok, null).show());
        mBinding.metadataFieldRules.setOnClickListener(v -> MetadataFieldRulesDialog.show(requireActivity()));
        mBinding.tmdbSource.setOnClickListener(this::setTmdbSource);
        mBinding.tmdbMatchMode.setOnClickListener(this::setTmdbMatchMode);
        mBinding.historyAggregation.setOnClickListener(this::setHistoryAggregation);
    }

    private void setText() {
        boolean enabled = MetadataPreferences.isEnabled();
        mBinding.metadataWikidataText.setText(getSwitch(MetadataPreferences.isWikidataEnabled()));
        mBinding.metadataWikidata.setVisibility(enabled ? View.VISIBLE : View.GONE);
        mBinding.metadataSupplementalTitle.setVisibility(enabled ? View.VISIBLE : View.GONE);
        mBinding.metadataWikidata.setContentDescription(getString(R.string.setting_metadata_wikidata) + ", " + getSwitch(MetadataPreferences.isWikidataEnabled()));
        String state = getSwitch(enabled);
        mBinding.metadataEnabledText.setText(state);
        mBinding.metadataEnabled.setContentDescription(getString(R.string.setting_metadata_enabled) + ", " + state);
        mBinding.tmdbSourceText.setText(getString(Setting.isTmdbReady() ? R.string.setting_configured : R.string.setting_unconfigured));
        mBinding.tmdbMatchModeText.setText((tmdbMatchMode = getResources().getStringArray(R.array.select_tmdb_match_mode))[Setting.getTmdbMatchMode()]);
        mBinding.historyAggregation.setVisibility(Setting.isTmdbReady() ? View.VISIBLE : View.GONE);
        mBinding.historyAggregationText.setText(getSwitch(Setting.isHistoryAggregationByTmdb()));
    }

    private void setMetadataEnabled(View view) {
        MetadataPreferences.setEnabled(!MetadataPreferences.isEnabled());
        setText();
    }

    private void setTmdbSource(View view) {
        TmdbSourceDialog.create(requireActivity()).onDismiss(this::setText).show();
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
    public void onResume() {
        super.onResume();
        setText();
    }
}
