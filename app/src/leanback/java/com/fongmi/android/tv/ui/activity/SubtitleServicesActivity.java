package com.fongmi.android.tv.ui.activity;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.ActivitySubtitleServicesBinding;
import com.fongmi.android.tv.databinding.ItemSubtitleServiceBinding;
import com.fongmi.android.tv.setting.SubtitleServiceSetting;
import com.fongmi.android.tv.setting.SubtitleServiceSetting.Option;
import com.fongmi.android.tv.setting.SubtitleServiceSetting.Service;
import com.fongmi.android.tv.ui.base.BaseActivity;
import com.fongmi.android.tv.ui.dialog.SubtitleServiceDialog;
import com.fongmi.android.tv.ui.dialog.SubtitleServicesDialog;

public final class SubtitleServicesActivity extends BaseActivity {

    private ActivitySubtitleServicesBinding binding;

    public static void start(Activity activity) {
        activity.startActivity(new Intent(activity, SubtitleServicesActivity.class));
    }

    @Override
    protected ViewBinding getBinding() {
        return binding = ActivitySubtitleServicesBinding.inflate(getLayoutInflater());
    }

    @Override
    protected void initView(Bundle savedInstanceState) {
        refresh(null);
    }

    @Override
    protected void initEvent() {
        getSupportFragmentManager().setFragmentResultListener(SubtitleServiceDialog.RESULT, this, (key, result) -> refresh(SubtitleServiceDialog.getService(result)));
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh(null);
    }

    private void refresh(@Nullable Service focus) {
        binding.services.removeAllViews();
        View focusTarget = null;
        for (Option option : SubtitleServiceSetting.getOptions()) {
            ItemSubtitleServiceBinding row = ItemSubtitleServiceBinding.inflate(getLayoutInflater(), binding.services, false);
            row.getRoot().setBackgroundResource(R.drawable.selector_item);
            row.serviceName.setTextSize(18f);
            row.serviceStatus.setTextSize(16f);
            row.serviceName.setText(option.service().label);
            row.serviceStatus.setText(SubtitleServicesDialog.getStatus(option));
            row.getRoot().setOnClickListener(view -> SubtitleServiceDialog.show(getSupportFragmentManager(), option.service()));
            binding.services.addView(row.getRoot());
            if (focus == null && focusTarget == null) focusTarget = row.getRoot();
            if (option.service() == focus) focusTarget = row.getRoot();
        }
        if (focusTarget != null) {
            View target = focusTarget;
            target.post(target::requestFocus);
        }
    }
}
