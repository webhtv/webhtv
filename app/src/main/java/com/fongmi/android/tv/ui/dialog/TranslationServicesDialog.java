package com.fongmi.android.tv.ui.dialog;

import android.content.DialogInterface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.FragmentManager;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.DialogTranslationServicesBinding;
import com.fongmi.android.tv.databinding.ItemTranslationServiceBinding;
import com.fongmi.android.tv.setting.SubtitleTranslationSetting;
import com.fongmi.android.tv.setting.SubtitleTranslationSetting.Option;
import com.fongmi.android.tv.setting.SubtitleTranslationSetting.Service;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.Util;

import java.util.List;

public final class TranslationServicesDialog extends BaseBottomSheetDialog {

    public static final String RESULT = "translation_services_changed";
    private static final String TAG = "translation_services";
    private static final int SURFACE_PANEL = 0xFF171A20;
    private static final int SURFACE_ROW = 0xFF222831;
    private static final int SURFACE_FOCUS = 0xFF4C8DFF;

    private DialogTranslationServicesBinding binding;
    private boolean changed;

    public static void show(FragmentManager manager) {
        if (!manager.isStateSaved() && manager.findFragmentByTag(TAG) == null) new TranslationServicesDialog().show(manager, TAG);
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
        binding = DialogTranslationServicesBinding.inflate(inflater, container, false);
        binding.getRoot().setBackgroundColor(SURFACE_PANEL);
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
        getChildFragmentManager().setFragmentResultListener(TranslationServiceDialog.RESULT, getViewLifecycleOwner(), (key, result) -> onServiceChanged(result));
    }

    private void onServiceChanged(Bundle result) {
        changed = true;
        refresh(TranslationServiceDialog.getService(result));
    }

    private void refresh(@Nullable Service focus) {
        binding.services.removeAllViews();
        List<Option> options = SubtitleTranslationSetting.getOptions();
        for (int i = 0; i < options.size(); i++) {
            addService(options.get(i), i, options.size(), focus);
        }
    }

    private void addService(Option option, int index, int count, @Nullable Service focus) {
        ItemTranslationServiceBinding row = ItemTranslationServiceBinding.inflate(getLayoutInflater(), binding.services, false);
        row.serviceRow.setBackground(createSurfaceBackground(SURFACE_ROW, false));
        row.serviceItem.setBackground(createFocusableBackground(SURFACE_ROW));
        row.moveUp.setBackground(createFocusableBackground(0xFF2B3240));
        row.moveDown.setBackground(createFocusableBackground(0xFF2B3240));
        row.serviceName.setText(option.service().label);
        row.serviceStatus.setText(getStatus(option));
        row.serviceItem.setOnClickListener(view -> TranslationServiceDialog.show(getChildFragmentManager(), option.service()));
        boolean canUp = index > 0;
        boolean canDown = index < count - 1;
        row.moveUp.setEnabled(canUp);
        row.moveUp.setAlpha(canUp ? 1f : 0.35f);
        row.moveUp.setOnClickListener(view -> moveService(option.service(), -1));
        row.moveDown.setEnabled(canDown);
        row.moveDown.setAlpha(canDown ? 1f : 0.35f);
        row.moveDown.setOnClickListener(view -> moveService(option.service(), 1));
        binding.services.addView(row.getRoot());
        if (option.service() == focus || (focus == null && Util.isLeanback() && index == 0)) {
            row.serviceItem.post(row.serviceItem::requestFocus);
        }
    }

    private void moveService(Service service, int delta) {
        SubtitleTranslationSetting.move(service, delta);
        changed = true;
        refresh(service);
    }

    public static int getStatus(Option option) {
        if (!option.enabled()) return R.string.translation_service_status_disabled;
        return option.isReady() ? R.string.translation_service_status_ready : R.string.translation_service_status_needs_setup;
    }

    private static GradientDrawable createSurfaceBackground(int fillColor, boolean focused) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fillColor);
        drawable.setCornerRadius(ResUtil.dp2px(8));
        if (focused) drawable.setStroke(ResUtil.dp2px(2), SURFACE_FOCUS);
        return drawable;
    }

    private static StateListDrawable createFocusableBackground(int fillColor) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, createSurfaceBackground(fillColor, true));
        states.addState(new int[]{android.R.attr.state_pressed}, createSurfaceBackground(0xFF2F3848, true));
        states.addState(new int[]{}, createSurfaceBackground(fillColor, false));
        return states;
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
