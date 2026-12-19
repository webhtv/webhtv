package com.fongmi.android.tv.ui.dialog;

import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.LinearLayout;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.FragmentManager;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.DialogTranslationServiceBinding;
import com.fongmi.android.tv.setting.SubtitleTranslationSetting;
import com.fongmi.android.tv.setting.SubtitleTranslationSetting.Config;
import com.fongmi.android.tv.setting.SubtitleTranslationSetting.Option;
import com.fongmi.android.tv.setting.SubtitleTranslationSetting.Service;
import com.fongmi.android.tv.setting.TranslationModelCatalog;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.Util;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textview.MaterialTextView;

import java.util.List;

public final class TranslationServiceDialog extends BaseAlertDialog {

    public static final String RESULT = "translation_service_changed";

    private static final String TAG = "TranslationServiceDialog";
    private static final String SERVICE = "service";

    private DialogTranslationServiceBinding binding;
    private String displayedEndpoint;
    private String displayedKey;
    private String displayedModel;

    public static void show(FragmentManager manager, Service service) {
        if (manager.isStateSaved() || manager.findFragmentByTag(TAG) != null) return;
        TranslationServiceDialog dialog = new TranslationServiceDialog();
        dialog.setArguments(bundle(service));
        dialog.showNow(manager, TAG);
    }

    private static Bundle bundle(Service service) {
        Bundle args = new Bundle();
        args.putString(SERVICE, service.name());
        return args;
    }

    public static Service getService(Bundle args) {
        return Service.valueOf(args.getString(SERVICE));
    }

    private Service getService() {
        return getService(requireArguments());
    }

    @Override
    protected ViewBinding getBinding() {
        return binding;
    }

    @Override
    protected MaterialAlertDialogBuilder getBuilder() {
        MaterialAlertDialogBuilder builder = builder();
        binding = DialogTranslationServiceBinding.inflate(LayoutInflater.from(builder.getContext()));
        return builder.setTitle(getService().label)
                .setView(binding.getRoot())
                .setPositiveButton(R.string.translation_service_save, null)
                .setNegativeButton(R.string.dialog_negative, null);
    }

    @Override
    protected void initView() {
        Service service = getService();
        Option option = SubtitleTranslationSetting.getOption(service);
        Config local = SubtitleTranslationSetting.getLocalConfig(service);
        binding.serviceEnabled.setChecked(option.enabled());

        binding.serviceEndpointInput.setVisibility(service.hasEndpoint() ? View.VISIBLE : View.GONE);
        if (service == Service.CLOUDFLARE) {
            binding.serviceEndpointInput.setHint(R.string.translation_service_account_id_hint);
        } else {
            binding.serviceEndpointInput.setHint(R.string.translation_service_endpoint_hint);
        }
        displayedEndpoint = nonNull(option.config().endpoint());
        if (displayedEndpoint.isEmpty() && service != Service.CLOUDFLARE) {
            displayedEndpoint = option.config().getDefaultEndpoint();
        }
        binding.serviceEndpoint.setText(displayedEndpoint);
        binding.serviceEndpoint.setSelection(displayedEndpoint.length());

        binding.serviceKeyInput.setVisibility(service.hasKey() ? View.VISIBLE : View.GONE);
        displayedKey = nonNull(option.config().key());
        binding.serviceKey.setText(displayedKey);
        binding.serviceKey.setSelection(displayedKey.length());
        boolean hasInheritedKey = service.hasKey() && !nonNull(option.inherited().key()).isEmpty() && nonNull(local.key()).isEmpty();
        binding.serviceKeyInheritedHint.setVisibility(hasInheritedKey ? View.VISIBLE : View.GONE);

        boolean hasModel = service.hasModel();
        binding.serviceModelInput.setVisibility(hasModel ? View.VISIBLE : View.GONE);
        binding.modelsHeader.setVisibility(hasModel ? View.VISIBLE : View.GONE);
        binding.modelsList.setVisibility(hasModel ? View.VISIBLE : View.GONE);
        displayedModel = option.config().getModel();
        binding.serviceModel.setText(displayedModel);
        binding.serviceModel.setSelection(displayedModel.length());
        if (hasModel) {
            renderModels();
        }
    }

    @Override
    protected void initEvent() {
        binding.serviceEnabledRow.setOnClickListener(view -> binding.serviceEnabled.performClick());
        binding.serviceEnabled.setOnCheckedChangeListener((button, checked) -> binding.serviceEndpointInput.setError(null));
        binding.serviceEndpoint.addTextChangedListener(clearErrorWatcher(binding.serviceEndpointInput));
        binding.serviceKey.addTextChangedListener(clearErrorWatcher(binding.serviceKeyInput));
        binding.serviceModel.setOnEditorActionListener((view, action, event) -> onEditorAction(action));
        binding.refreshModels.setOnClickListener(view -> refreshModelsAsync());
    }

    private TextWatcher clearErrorWatcher(com.google.android.material.textfield.TextInputLayout layout) {
        return new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { layout.setError(null); }
            @Override public void afterTextChanged(Editable s) {}
        };
    }

    private boolean onEditorAction(int action) {
        if (action != EditorInfo.IME_ACTION_DONE) return false;
        saveAndDismiss();
        return true;
    }

    private Config currentFormConfig() {
        return new Config(getService(), readText(binding.serviceEndpoint), readText(binding.serviceKey), readText(binding.serviceModel));
    }

    private void refreshModelsAsync() {
        if (binding == null || !getService().hasModel()) return;
        TranslationModelCatalog.refresh(currentFormConfig(), () -> App.post(() -> {
            if (binding != null && isAdded()) renderModels();
        }));
    }

    private void renderModels() {
        if (binding == null) return;
        binding.modelsList.removeAllViews();
        List<String> models = TranslationModelCatalog.getModels(currentFormConfig());
        String current = readText(binding.serviceModel);
        for (String model : models) {
            MaterialTextView item = new MaterialTextView(requireContext());
            item.setText(model);
            item.setTextSize(14f);
            item.setTextColor(model.equals(current) ? 0xFF4C8DFF : 0xFFF4F6FA);
            item.setPadding(ResUtil.dp2px(12), ResUtil.dp2px(8), ResUtil.dp2px(12), ResUtil.dp2px(8));
            item.setClickable(true);
            item.setFocusable(true);
            item.setBackground(createModelBackground(model.equals(current)));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            params.bottomMargin = ResUtil.dp2px(6);
            item.setLayoutParams(params);
            item.setOnClickListener(view -> {
                binding.serviceModel.setText(model);
                binding.serviceModel.setSelection(model.length());
                renderModels();
            });
            binding.modelsList.addView(item);
        }
    }

    private static StateListDrawable createModelBackground(boolean selected) {
        int base = selected ? 0xFF283447 : 0xFF222831;
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, createBox(base, true));
        states.addState(new int[]{}, createBox(base, selected));
        return states;
    }

    private static GradientDrawable createBox(int fill, boolean stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(ResUtil.dp2px(6));
        if (stroke) d.setStroke(ResUtil.dp2px(2), 0xFF4C8DFF);
        return d;
    }

    @Override
    public void onStart() {
        super.onStart();
        AlertDialog dialog = (AlertDialog) requireDialog();
        View positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (positive != null) positive.setOnClickListener(view -> saveAndDismiss());
        Window window = dialog.getWindow();
        if (window != null) window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        if (Util.isLeanback()) {
            setWidth(0.55f);
            binding.serviceEnabled.requestFocus();
        }
    }

    private void saveAndDismiss() {
        Service service = getService();
        boolean enabled = binding.serviceEnabled.isChecked();
        String rawEndpoint = readText(binding.serviceEndpoint);
        String editedEndpoint = rawEndpoint.equals(displayedEndpoint) ? null : rawEndpoint;
        String rawKey = readText(binding.serviceKey);
        String editedKey = rawKey.equals(displayedKey) ? null : rawKey;
        String rawModel = readText(binding.serviceModel);
        String editedModel = rawModel.equals(displayedModel) ? null : rawModel;

        if (service.hasEndpoint() && !rawEndpoint.isEmpty() && !SubtitleTranslationSetting.isValidEndpoint(service, rawEndpoint)) {
            int msg = service == Service.CLOUDFLARE ? R.string.translation_service_invalid_account_id : R.string.translation_service_invalid_endpoint;
            binding.serviceEndpointInput.setError(getText(msg));
            return;
        }
        SubtitleTranslationSetting.put(service, enabled, editedEndpoint, editedKey, editedModel);
        getParentFragmentManager().setFragmentResult(RESULT, bundle(service));
        dismiss();
    }

    private static String readText(com.google.android.material.textfield.TextInputEditText view) {
        Editable text = view.getText();
        return text == null ? "" : text.toString().trim();
    }

    private static String nonNull(@Nullable String value) {
        return value == null ? "" : value;
    }

    @Override
    public void onDestroyView() {
        binding = null;
        displayedEndpoint = null;
        displayedKey = null;
        displayedModel = null;
        super.onDestroyView();
    }
}
