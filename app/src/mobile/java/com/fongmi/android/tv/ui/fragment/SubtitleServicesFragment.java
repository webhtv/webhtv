package com.fongmi.android.tv.ui.fragment;

import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.FragmentSubtitleServicesBinding;
import com.fongmi.android.tv.databinding.ItemSubtitleServiceBinding;
import com.fongmi.android.tv.setting.SubtitleServiceSetting;
import com.fongmi.android.tv.setting.SubtitleServiceSetting.Option;
import com.fongmi.android.tv.ui.base.BaseFragment;
import com.fongmi.android.tv.ui.dialog.SubtitleServiceDialog;
import com.fongmi.android.tv.ui.dialog.SubtitleServicesDialog;

public final class SubtitleServicesFragment extends BaseFragment {

    private FragmentSubtitleServicesBinding binding;

    public static SubtitleServicesFragment newInstance() {
        return new SubtitleServicesFragment();
    }

    @Override
    protected ViewBinding getBinding(@NonNull LayoutInflater inflater, @Nullable ViewGroup container) {
        return binding = FragmentSubtitleServicesBinding.inflate(inflater, container, false);
    }

    @Override
    protected void initView() {
        refresh();
    }

    @Override
    protected void initEvent() {
        getChildFragmentManager().setFragmentResultListener(SubtitleServiceDialog.RESULT, getViewLifecycleOwner(), (key, result) -> refresh());
    }

    @Override
    public void onHiddenChanged(boolean hidden) {
        super.onHiddenChanged(hidden);
        if (!hidden) refresh();
    }

    @Override
    public void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        if (binding == null) return;
        binding.services.removeAllViews();
        for (Option option : SubtitleServiceSetting.getOptions()) {
            ItemSubtitleServiceBinding row = ItemSubtitleServiceBinding.inflate(getLayoutInflater(), binding.services, false);
            row.getRoot().setBackgroundResource(R.drawable.shape_item);
            ViewGroup.MarginLayoutParams lp = new ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (binding.services.getChildCount() > 0) lp.topMargin = (int) (12 * getResources().getDisplayMetrics().density);
            row.serviceName.setText(option.service().label);
            row.serviceStatus.setText(SubtitleServicesDialog.getStatus(option));
            row.getRoot().setOnClickListener(view -> SubtitleServiceDialog.show(getChildFragmentManager(), option.service()));
            binding.services.addView(row.getRoot(), lp);
        }
    }

    @Override
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }
}
