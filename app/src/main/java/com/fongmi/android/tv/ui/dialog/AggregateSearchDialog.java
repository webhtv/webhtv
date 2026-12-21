package com.fongmi.android.tv.ui.dialog;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowManager;

import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.databinding.DialogAggregateSearchBinding;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.theme.WebHtvAlertDialogBuilder;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.SearchScopePolicy;
import com.fongmi.android.tv.utils.Util;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.List;

public class AggregateSearchDialog extends BaseAlertDialog {

    private DialogAggregateSearchBinding binding;
    private Runnable manageSitesAction;
    private Runnable callback;
    private ViewTreeObserver.OnWindowFocusChangeListener windowFocusListener;
    private View observedDecor;
    private boolean defaultAll;
    private boolean mergeResult;

    public static String summary(Context context) {
        String scope = context.getString(Setting.isAggregateSearch()
                ? R.string.setting_aggregate_search_scope_all
                : R.string.setting_aggregate_search_scope_current);
        String mode = context.getString(Setting.isAggregateSearchMerge()
                ? R.string.setting_aggregate_search_mode_merge
                : R.string.setting_aggregate_search_mode_flat);
        return context.getString(R.string.setting_aggregate_search_summary, scope, mode);
    }

    public static void show(Fragment fragment, Runnable manageSitesAction, Runnable callback) {
        AggregateSearchDialog dialog = new AggregateSearchDialog();
        dialog.manageSitesAction = manageSitesAction;
        dialog.callback = callback;
        dialog.show(fragment.getChildFragmentManager(), null);
    }

    public static void show(FragmentActivity activity, Runnable manageSitesAction, Runnable callback) {
        AggregateSearchDialog dialog = new AggregateSearchDialog();
        dialog.manageSitesAction = manageSitesAction;
        dialog.callback = callback;
        dialog.show(activity.getSupportFragmentManager(), null);
    }

    @Override
    protected ViewBinding getBinding() {
        return binding = DialogAggregateSearchBinding.inflate(getLayoutInflater());
    }

    @Override
    protected MaterialAlertDialogBuilder getBuilder() {
        return new WebHtvAlertDialogBuilder(requireActivity(), R.style.ThemeOverlay_WebHTV_Dialog).setView(getBinding().getRoot());
    }

    @Override
    public void onStart() {
        super.onStart();
        if (getDialog() == null) return;
        Window window = getDialog().getWindow();
        if (window == null) return;
        WindowManager.LayoutParams params = window.getAttributes();
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.getDecorView().setPadding(0, 0, 0, 0);
        params.width = (int) (DialogSafeArea.width(requireActivity(), window) * (ResUtil.isLand(requireContext()) ? 0.48f : 0.92f));
        params.height = WindowManager.LayoutParams.WRAP_CONTENT;
        window.setAttributes(params);
        window.setLayout(params.width, params.height);
        attachWindowFocusRefresh(window.getDecorView());
        binding.defaultAll.requestFocus();
    }

    private void attachWindowFocusRefresh(View decor) {
        detachWindowFocusRefresh();
        if (decor == null) return;
        observedDecor = decor;
        windowFocusListener = hasFocus -> {
            if (hasFocus) updateSiteCount();
        };
        decor.getViewTreeObserver().addOnWindowFocusChangeListener(windowFocusListener);
    }

    private void detachWindowFocusRefresh() {
        if (observedDecor != null && windowFocusListener != null) {
            ViewTreeObserver observer = observedDecor.getViewTreeObserver();
            if (observer.isAlive()) observer.removeOnWindowFocusChangeListener(windowFocusListener);
        }
        observedDecor = null;
        windowFocusListener = null;
    }

    @Override
    protected void initView() {
        defaultAll = Setting.isAggregateSearch();
        mergeResult = Setting.isAggregateSearchMerge();
        binding.manageSites.setFocusableInTouchMode(!Util.isMobile());
        updateButton(binding.defaultAll, defaultAll);
        updateButton(binding.mergeResult, mergeResult);
        updateSiteCount();
    }

    @Override
    protected void initEvent() {
        binding.defaultAll.setOnClickListener(view -> {
            defaultAll = !defaultAll;
            updateButton(binding.defaultAll, defaultAll);
        });
        binding.mergeResult.setOnClickListener(view -> {
            mergeResult = !mergeResult;
            updateButton(binding.mergeResult, mergeResult);
        });
        binding.manageSites.setOnClickListener(view -> onManageSites());
        binding.negative.setOnClickListener(view -> dismiss());
        binding.positive.setOnClickListener(view -> onPositive());
    }

    @Override
    public void onResume() {
        super.onResume();
        updateSiteCount();
    }

    @Override
    public void onDestroyView() {
        detachWindowFocusRefresh();
        super.onDestroyView();
    }

    private void updateButton(MaterialButton button, boolean enabled) {
        button.setChecked(enabled);
        button.setText(enabled ? R.string.setting_enable : R.string.setting_disable);
    }

    private void updateSiteCount() {
        if (binding == null || !isAdded()) return;
        List<Site> sites = VodConfig.get().getSites();
        int total = SearchScopePolicy.countVisibleSites(sites);
        int searchable = SearchScopePolicy.countSearchableSites(sites);
        if (total > 0) {
            binding.manageSitesCount.setText(searchable + " / " + total);
            binding.manageSitesCount.setVisibility(View.VISIBLE);
            binding.manageSites.setContentDescription(getString(R.string.setting_aggregate_search_sites_count, searchable, total));
        } else {
            binding.manageSitesCount.setVisibility(View.GONE);
            binding.manageSites.setContentDescription(getString(R.string.setting_aggregate_search_sites));
        }
    }

    private void onManageSites() {
        List<Site> sites = VodConfig.get().getSites();
        if (SearchScopePolicy.countVisibleSites(sites) <= 0) {
            Notify.show(R.string.setting_aggregate_search_sites_empty);
            return;
        }
        if (manageSitesAction != null) manageSitesAction.run();
    }

    private void onPositive() {
        Setting.putAggregateSearch(defaultAll);
        Setting.putAggregateSearchMerge(mergeResult);
        if (callback != null) callback.run();
        dismiss();
    }
}
