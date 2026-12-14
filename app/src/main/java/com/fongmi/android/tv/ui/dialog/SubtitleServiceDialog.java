package com.fongmi.android.tv.ui.dialog;

import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.FragmentManager;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.ViewSubtitleServiceBinding;
import com.fongmi.android.tv.event.ServerEvent;
import com.fongmi.android.tv.server.Server;
import com.fongmi.android.tv.setting.SubtitleServiceSetting;
import com.fongmi.android.tv.setting.SubtitleServiceSetting.Service;
import com.fongmi.android.tv.utils.QRCode;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.Util;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

public final class SubtitleServiceDialog extends BaseAlertDialog {

    public static final String RESULT = "subtitle_service_changed";

    private static final String TAG = "SubtitleServiceDialog";
    private static final String SERVICE = "service";

    private ViewSubtitleServiceBinding binding;
    private String displayedToken;

    public static void show(FragmentManager manager, Service service) {
        if (manager.isStateSaved() || manager.findFragmentByTag(TAG) != null) return;
        SubtitleServiceDialog dialog = new SubtitleServiceDialog();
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
        binding = ViewSubtitleServiceBinding.inflate(LayoutInflater.from(builder.getContext()));
        return builder.setTitle(getService().label)
                .setView(binding.getRoot())
                .setPositiveButton(R.string.subtitle_service_save, null)
                .setNegativeButton(R.string.dialog_negative, null);
    }

    @Override
    protected void initView() {
        Service service = getService();
        var option = SubtitleServiceSetting.getOption(service);
        binding.serviceEnabled.setChecked(option.enabled());
        binding.serviceKeyInput.setVisibility(service.needsToken ? View.VISIBLE : View.GONE);
        if (service == Service.ASSRT) binding.serviceKeyInput.setHint(R.string.subtitle_service_token_hint);
        displayedToken = option.token();
        binding.serviceKey.setText(displayedToken);
        binding.serviceKey.setSelection(displayedToken.length());
        if (supportsRemoteInput()) {
            binding.remotePanel.setVisibility(View.VISIBLE);
            binding.remoteCode.setImageBitmap(QRCode.getBitmap(Server.get().getAddress(4), 160, 0));
            binding.remoteInfo.setText(ResUtil.getString(R.string.subtitle_service_remote_info, Server.get().getAddress()));
        }
    }

    @Override
    protected void initEvent() {
        binding.serviceEnabledRow.setOnClickListener(view -> binding.serviceEnabled.performClick());
        binding.serviceEnabled.setOnCheckedChangeListener((button, checked) -> binding.serviceKeyInput.setError(null));
        binding.serviceKey.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                binding.serviceKeyInput.setError(null);
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
        binding.serviceKey.setOnEditorActionListener((view, action, event) -> onEditorAction(action));
    }

    private boolean onEditorAction(int action) {
        if (action != EditorInfo.IME_ACTION_DONE) return false;
        saveAndDismiss();
        return true;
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
        if (supportsRemoteInput()) EventBus.getDefault().register(this);
    }

    @Override
    public void onStop() {
        if (supportsRemoteInput() && EventBus.getDefault().isRegistered(this)) EventBus.getDefault().unregister(this);
        super.onStop();
    }

    private boolean supportsRemoteInput() {
        return Util.isLeanback() && getService().needsToken;
    }

    private void saveAndDismiss() {
        Service service = getService();
        boolean enabled = binding.serviceEnabled.isChecked();
        String editedToken = getEditedToken();
        if (enabled && !SubtitleServiceSetting.canEnable(service, editedToken)) {
            int message = service == Service.ASSRT ? R.string.subtitle_service_invalid_token : R.string.subtitle_service_invalid_key;
            binding.serviceKeyInput.setError(getText(message));
            return;
        }
        SubtitleServiceSetting.put(service, enabled, editedToken);
        getParentFragmentManager().setFragmentResult(RESULT, bundle(service));
        dismiss();
    }

    @Nullable
    private String getEditedToken() {
        var text = binding.serviceKey.getText();
        String token = text == null ? "" : text.toString().trim();
        return token.equals(displayedToken) ? null : token;
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onServerEvent(ServerEvent event) {
        if (event.type() != ServerEvent.Type.SETTING || binding == null || !isResumed() || !supportsRemoteInput()) return;
        if (!binding.getRoot().isShown() || !binding.getRoot().hasWindowFocus() || isStateSaved()) return;
        binding.serviceKey.setText(event.text());
        binding.serviceEnabled.setChecked(true);
        saveAndDismiss();
    }

    @Override
    public void onDestroyView() {
        binding = null;
        displayedToken = null;
        super.onDestroyView();
    }
}
