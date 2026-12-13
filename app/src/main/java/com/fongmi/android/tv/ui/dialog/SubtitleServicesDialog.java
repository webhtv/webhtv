package com.fongmi.android.tv.ui.dialog;

import android.content.DialogInterface;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.FragmentManager;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.DialogSubtitleServicesBinding;
import com.fongmi.android.tv.databinding.ItemSubtitleServiceBinding;
import com.fongmi.android.tv.setting.SubtitleServiceSetting;
import com.fongmi.android.tv.setting.SubtitleServiceSetting.Option;
import com.fongmi.android.tv.setting.SubtitleServiceSetting.Service;
import com.fongmi.android.tv.utils.Util;

public final class SubtitleServicesDialog extends BaseBottomSheetDialog {

    public static final String RESULT = "subtitle_services_changed";
    private static final String TAG = "subtitle_services";

    private DialogSubtitleServicesBinding binding;
    private boolean changed;

    public static void show(FragmentManager manager) {
        if (!manager.isStateSaved() && manager.findFragmentByTag(TAG) == null) new SubtitleServicesDialog().show(manager, TAG);
    }

    @Override
    public void onCreate(@Nullable Bundle state) {
        super.onCreate(state);
        changed = state != null && state.getBoolean(RESULT);
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean(RESULT, changed);
    }

    @Override
    protected ViewBinding getBinding(@NonNull LayoutInflater inflater, @Nullable ViewGroup container) {
        binding = DialogSubtitleServicesBinding.inflate(inflater, container, false);
        binding.getRoot().setBackgroundColor(0xEE181A1F);
        return binding;
    }

    @Override
    protected boolean transparent() {
        return !Util.isLeanback();
    }

    @Override
    protected void initView() {
        refresh(null);
    }

    @Override
    protected void initEvent() {
        getChildFragmentManager().setFragmentResultListener(SubtitleServiceDialog.RESULT, getViewLifecycleOwner(), (key, result) -> onServiceChanged(result));
    }

    private void onServiceChanged(Bundle result) {
        changed = true;
        refresh(SubtitleServiceDialog.getService(result));
    }

    private void refresh(@Nullable Service focus) {
        binding.services.removeAllViews();
        for (Option option : SubtitleServiceSetting.getOptions()) addService(option, focus);
    }

    private void addService(Option option, @Nullable Service focus) {
        ItemSubtitleServiceBinding row = ItemSubtitleServiceBinding.inflate(getLayoutInflater(), binding.services, false);
        row.serviceName.setText(option.service().label);
        row.serviceStatus.setText(getStatus(option));
        row.getRoot().setOnClickListener(view -> SubtitleServiceDialog.show(getChildFragmentManager(), option.service()));
        binding.services.addView(row.getRoot());
        if (option.service() == focus || (focus == null && Util.isLeanback() && binding.services.getChildCount() == 1)) {
            row.getRoot().post(row.getRoot()::requestFocus);
        }
    }

    public static int getStatus(Option option) {
        if (!option.enabled()) return R.string.subtitle_service_disabled;
        return option.isReady() ? R.string.subtitle_service_enabled : R.string.subtitle_service_needs_setup;
    }

    @Override
    public void onDismiss(@NonNull DialogInterface dialog) {
        if (changed && isAdded()) getParentFragmentManager().setFragmentResult(RESULT, Bundle.EMPTY);
        super.onDismiss(dialog);
    }

    @Override
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }
}
