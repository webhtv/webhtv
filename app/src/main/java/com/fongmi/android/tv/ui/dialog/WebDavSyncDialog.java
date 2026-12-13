package com.fongmi.android.tv.ui.dialog;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.fragment.app.FragmentManager;
import androidx.viewbinding.ViewBinding;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.DialogWebdavSyncBinding;
import com.fongmi.android.tv.playback.ViewingRecordSyncStore;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.webdav.WebDavConflict;
import com.fongmi.android.tv.webdav.WebDavDiagnostic;
import com.fongmi.android.tv.webdav.WebDavModule;
import com.fongmi.android.tv.webdav.WebDavPcRunResult;
import com.fongmi.android.tv.webdav.WebDavRunResult;
import com.fongmi.android.tv.webdav.WebDavSettings;
import com.fongmi.android.tv.webdav.WebDavSyncManager;
import com.google.android.material.checkbox.MaterialCheckBox;
import java.text.DateFormat;
import java.util.Date;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;

public final class WebDavSyncDialog extends BaseBottomSheetDialog {
    private static final String TAG = "webdav_sync";
    private DialogWebdavSyncBinding binding;
    private ViewTreeObserver.OnTouchModeChangeListener scrimFocusListener;
    private final Map<WebDavModule, MaterialCheckBox> modules = new EnumMap<>(WebDavModule.class);
    private final Map<String, WebDavConflict.Choice> choices = new HashMap<>();
    private final Map<String, String> conflictVersions = new HashMap<>();
    private int conflicts, viewGeneration, operationGeneration;
    private androidx.appcompat.app.AlertDialog rebuildConfirmation;
    private String[] conflictForm;
    private WebDavSettings.Options conflictOptions;
    private boolean selecting, ownsOperation, storeAvailable, permissionPending;
    private final WebDavSyncManager.Callback backgroundObserver = result -> {
        if (binding == null || !isAdded() || ownsOperation) return;
        if (result == null || "cancelled".equals(result.message) || "busy".equals(result.message)) return;
        setWorking(false);
        render(result);
    };
    public static WebDavSyncDialog create() { return new WebDavSyncDialog(); }
    public void show(Activity activity) {
        if (!(activity instanceof FragmentActivity)) return;
        FragmentActivity host = (FragmentActivity) activity;
        if (host.getSupportFragmentManager().isStateSaved() || host.getSupportFragmentManager().findFragmentByTag(TAG) != null) return;
        showNow(host.getSupportFragmentManager(), TAG);
    }
    @Override protected void setBehavior(com.google.android.material.bottomsheet.BottomSheetDialog dialog) {
        super.setBehavior(dialog);
        if (com.fongmi.android.tv.utils.Util.isLeanback()) {
            dialog.setCanceledOnTouchOutside(false);
            if (binding != null) {
                preserveTvFocusOnScrim(dialog, binding.getRoot());
                binding.endpoint.requestFocus();
            }
        }
    }
    private void preserveTvFocusOnScrim(com.google.android.material.bottomsheet.BottomSheetDialog dialog, View content) {
        View scrim = dialog.findViewById(com.google.android.material.R.id.touch_outside);
        if (scrim == null || scrimFocusListener != null) return;
        View[] focusBeforeTouch = new View[1];
        scrimFocusListener = touchMode -> {
            focusBeforeTouch[0] = touchMode ? content.findFocus() : null;
            // Keep the snapshot only for the gesture that entered touch mode.
            if (focusBeforeTouch[0] != null) content.post(() -> focusBeforeTouch[0] = null);
        };
        content.getViewTreeObserver().addOnTouchModeChangeListener(scrimFocusListener);
        scrim.setOnTouchListener((view, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN && content.findFocus() == null) {
                View focused = focusBeforeTouch[0];
                if (focused != null && focused.isShown() && focused.isEnabled()) focused.requestFocusFromTouch();
            }
            return false;
        });
    }
    @Override protected ViewBinding getBinding(@NonNull LayoutInflater inflater, @Nullable ViewGroup container) {
        return binding = DialogWebdavSyncBinding.inflate(inflater, container, false);
    }
    @Override protected void initView() {
        viewGeneration++;
        if (com.fongmi.android.tv.utils.Util.isLeanback()) configureTvFields(binding);
        binding.title.setTextSize(20);
        binding.title.setTypeface(null, android.graphics.Typeface.BOLD);
        modules.put(WebDavModule.CONFIG, binding.config); modules.put(WebDavModule.HISTORY, binding.history);
        modules.put(WebDavModule.KEEP, binding.keep); modules.put(WebDavModule.TRACKS, binding.tracks);
        modules.put(WebDavModule.DEVICES, binding.devices); modules.put(WebDavModule.SEARCH, binding.search);
        modules.put(WebDavModule.WEB_HOME, binding.webHome); modules.put(WebDavModule.SETTINGS, binding.settings);
        modules.put(WebDavModule.SPIDER, binding.spider); modules.put(WebDavModule.LOGIN_STATE, binding.loginState);
        modules.put(WebDavModule.REMOTE_RELAY, binding.remoteRelay); modules.put(WebDavModule.MPV_CONFIG, binding.mpvConfig);
        modules.put(WebDavModule.WALLPAPER, binding.wallpaper);
        try {
            WebDavSettings.Options options = WebDavSettings.get();
            applyOptions(options);
            updateLastSuccess();
            storeAvailable = true;
        } catch (Exception unavailable) { binding.status.setText(R.string.webdav_load_failed); }
        binding.save.setEnabled(storeAvailable); binding.sync.setEnabled(storeAvailable);
        binding.cancel.setEnabled(false); binding.resolve.setVisibility(View.GONE);
        refreshHistorySyncState();
        if (Setting.isIncognito()) binding.status.setText(R.string.webdav_privacy_paused);
        else if (WebDavSyncManager.get().isRunning()) binding.status.setText(R.string.webdav_busy);
        WebDavSyncManager.get().addCompletionListener(backgroundObserver);
        updateAll();
    }
    @Override public void onResume() {
        super.onResume();
        refreshHistorySyncState();
        if (WebDavSyncManager.get().isRunning()) binding.status.setText(ownsOperation ? R.string.webdav_running : R.string.webdav_busy);
    }
    @Override protected void initEvent() {
        binding.anonymous.setOnCheckedChangeListener((button, checked) -> updateAnonymous());
        updateAnonymous();
        binding.encrypted.setOnCheckedChangeListener((button, checked) -> updateEncryption());
        binding.pcSharing.setOnCheckedChangeListener((button, checked) -> updatePcOptions());
        updateEncryption();
        binding.openViewingRecordSync.setOnClickListener(view -> openViewingRecordSyncSettings());
        binding.selectAll.setOnCheckedChangeListener((button, checked) -> {
            if (selecting) return;
            selecting = true;
            for (MaterialCheckBox box : modules.values()) box.setChecked(checked);
            selecting = false;
        });
        for (MaterialCheckBox box : modules.values()) box.setOnCheckedChangeListener((button, checked) -> updateAll());
        binding.save.setOnClickListener(view -> save());
        binding.sync.setOnClickListener(view -> {
            if (WebDavSyncManager.get().isRunning()) { binding.status.setText(R.string.webdav_busy); return; }
            if (save()) run(false);
        });
        binding.resolve.setOnClickListener(view -> run(true));
        binding.cancel.setOnClickListener(view -> {
            if (!ownsOperation) return;
            WebDavSyncManager.get().cancel();
            operationGeneration++;
            ownsOperation = false;
            setWorking(false);
            binding.status.setText(R.string.webdav_cancelled);
            clearConflicts();
        });
        binding.close.setOnClickListener(view -> dismiss());
    }
    static void configureTvFields(DialogWebdavSyncBinding view) {
        View[] fields = {view.endpoint, view.username, view.password, view.encrypted, view.passphrase, view.anonymous,
                view.automatic, view.pcSharing, view.pcHistory, view.pcSubscriptions, view.pcFavorites,
                view.openViewingRecordSync, view.selectAll};
        for (int i = 0; i < fields.length; i++) {
            final int index = i;
            fields[i].setOnKeyListener((field, key, event) -> {
                int step = key == android.view.KeyEvent.KEYCODE_DPAD_DOWN ? 1 : key == android.view.KeyEvent.KEYCODE_DPAD_UP ? -1 : 0;
                if (step == 0) return false;
                for (int next = index + step; next >= 0 && next < fields.length; next += step) {
                    View target = fields[next];
                    if (!target.isEnabled() || target.getVisibility() != View.VISIBLE) continue;
                    return event.getAction() != android.view.KeyEvent.ACTION_DOWN || target.requestFocus();
                }
                return false;
            });
        }
    }
    private void applyOptions(WebDavSettings.Options options) {
        binding.endpoint.setText(options.url); binding.username.setText(options.username);
        binding.password.setText(options.password); binding.passphrase.setText(options.passphrase);
        binding.anonymous.setChecked(options.anonymous); binding.automatic.setChecked(options.automatic);
        binding.encrypted.setChecked(options.encrypted);
        binding.pcSharing.setChecked(options.pcSharing);
        binding.pcHistory.setChecked(options.pcHistory);
        binding.pcSubscriptions.setChecked(options.pcSubscriptions);
        binding.pcFavorites.setChecked(options.pcFavorites);
        updateEncryption();
        for (Map.Entry<WebDavModule, MaterialCheckBox> entry : modules.entrySet()) entry.getValue().setChecked(options.modules.contains(entry.getKey()));
    }
    private void updateEncryption() {
        boolean encrypted = binding.encrypted.isChecked();
        if (!encrypted && binding.passphrase.hasFocus()) binding.encrypted.requestFocus();
        binding.passphraseLabel.setVisibility(encrypted ? View.VISIBLE : View.GONE);
        binding.passphrase.setVisibility(encrypted ? View.VISIBLE : View.GONE);
        binding.passphrase.setEnabled(encrypted);
        updatePcOptions();
    }
    private void updatePcOptions() {
        boolean encrypted = binding.encrypted.isChecked();
        boolean sharing = binding.pcSharing.isChecked();
        boolean childEnabled = !encrypted && sharing;
        MaterialCheckBox[] categories = {binding.pcHistory, binding.pcSubscriptions, binding.pcFavorites};
        if (encrypted && binding.pcSharing.hasFocus()) binding.encrypted.requestFocus();
        if (!childEnabled) for (MaterialCheckBox box : categories) {
            if (box.hasFocus()) (encrypted ? binding.encrypted : binding.pcSharing).requestFocus();
        }
        binding.pcSharing.setEnabled(!encrypted);
        binding.pcSharing.setFocusable(!encrypted);
        for (MaterialCheckBox box : categories) {
            box.setEnabled(childEnabled);
            box.setFocusable(childEnabled);
        }
        binding.pcWarning.setText(encrypted ? R.string.webdav_pc_encryption_blocked : R.string.webdav_pc_warning);
        binding.pcWarning.setVisibility(encrypted || sharing ? View.VISIBLE : View.GONE);
    }
    private void refreshHistorySyncState() {
        if (binding == null) return;
        boolean enabled = ViewingRecordSyncStore.isEnabled();
        if (enabled && binding.openViewingRecordSync.hasFocus()) focusAfterHistoryResumed();
        binding.historyWarning.setVisibility(enabled ? View.GONE : View.VISIBLE);
        binding.openViewingRecordSync.setVisibility(enabled ? View.GONE : View.VISIBLE);
        binding.openViewingRecordSync.setEnabled(!enabled);
        binding.openViewingRecordSync.setFocusable(!enabled);
        binding.pcHistory.setText(enabled ? R.string.webdav_pc_history : R.string.webdav_pc_history_paused);
        binding.history.setText(enabled ? R.string.webdav_history : R.string.webdav_history_paused);
    }
    private void focusAfterHistoryResumed() {
        if (binding == null) return;
        if (binding.pcHistory.isEnabled() && binding.pcHistory.isFocusable()) binding.pcHistory.requestFocus();
        else binding.selectAll.requestFocus();
    }
    private void openViewingRecordSyncSettings() {
        FragmentActivity host = getActivity();
        if (binding == null || !isAdded() || host == null || host.isFinishing() || host.isDestroyed()) return;
        FragmentManager fm = host.getSupportFragmentManager();
        if (fm.isStateSaved()) return;
        for (Fragment fragment : fm.getFragments()) {
            if (fragment instanceof ViewingRecordSyncDialog && fragment.isAdded()) return;
        }
        int generation = viewGeneration;
        ViewingRecordSyncDialog.show(host, () -> onViewingRecordSyncClosed(generation));
    }
    private void onViewingRecordSyncClosed(int generation) {
        if (binding == null || generation != viewGeneration || !isAdded()) return;
        refreshHistorySyncState();
        if (ViewingRecordSyncStore.isEnabled()) focusAfterHistoryResumed();
        else binding.openViewingRecordSync.requestFocus();
    }
    private void updateAnonymous() {
        binding.username.setEnabled(!binding.anonymous.isChecked());
        binding.password.setEnabled(!binding.anonymous.isChecked());
    }
    private void updateAll() {
        if (selecting) return;
        selecting = true;
        boolean all = true;
        for (MaterialCheckBox box : modules.values()) all &= box.isChecked();
        binding.selectAll.setChecked(all);
        selecting = false;
    }
    private WebDavSettings.Options readOptions() {
        EnumSet<WebDavModule> selected = EnumSet.noneOf(WebDavModule.class);
        for (Map.Entry<WebDavModule, MaterialCheckBox> entry : modules.entrySet()) if (entry.getValue().isChecked()) selected.add(entry.getKey());
        return new WebDavSettings.Options(binding.endpoint.getText().toString(), binding.username.getText().toString(),
                binding.password.getText().toString(), binding.encrypted.isChecked() ? binding.passphrase.getText().toString() : "", binding.anonymous.isChecked(),
                binding.automatic.isChecked(), binding.encrypted.isChecked(), selected, binding.pcSharing.isChecked(), binding.pcHistory.isChecked(),
                binding.pcSubscriptions.isChecked(), binding.pcFavorites.isChecked());
    }
    private boolean save() {
        try {
            WebDavSettings.save(readOptions());
            updateLastSuccess();
            binding.status.setText(R.string.webdav_saved);
            clearConflicts();
            return true;
        } catch (Exception failure) {
            binding.status.setText(errorText(WebDavDiagnostic.settingsErrorCode(failure)));
            return false;
        }
    }
    private void updateLastSuccess() {
        long time = WebDavSettings.lastSuccess();
        binding.lastSuccess.setText(time > 0
                ? binding.getRoot().getContext().getString(R.string.webdav_last_success, DateFormat.getDateTimeInstance().format(new Date(time)))
                : binding.getRoot().getContext().getString(R.string.webdav_never));
    }
    private boolean canResolve() {
        try {
            if (conflictOptions != null && conflictOptions == WebDavSettings.get()
                    && java.util.Arrays.equals(conflictForm, formState())) return true;
        } catch (Exception unavailable) { }
        clearConflicts();
        binding.status.setText(R.string.webdav_error_refresh);
        return false;
    }
    static boolean needsFilePermission(java.util.Set<WebDavModule> selected, java.util.List<String> learned, boolean granted) {
        if (granted) return false;
        if (selected.contains(WebDavModule.CONFIG) || selected.contains(WebDavModule.WEB_HOME) || selected.contains(WebDavModule.SPIDER)) return true;
        if (selected.contains(WebDavModule.LOGIN_STATE)) for (String path : learned) if (path.startsWith("sdcard/")) return true;
        return false;
    }
    private String[] formState() {
        StringBuilder selected = new StringBuilder();
        for (Map.Entry<WebDavModule, MaterialCheckBox> entry : modules.entrySet()) if (entry.getValue().isChecked()) selected.append(entry.getKey().name()).append(';');
        return new String[]{binding.endpoint.getText().toString(), binding.username.getText().toString(), binding.password.getText().toString(),
                binding.passphrase.getText().toString(), String.valueOf(binding.anonymous.isChecked()), String.valueOf(binding.automatic.isChecked()), String.valueOf(binding.encrypted.isChecked()), selected.toString(),
                String.valueOf(binding.pcSharing.isChecked()), String.valueOf(binding.pcHistory.isChecked()),
                String.valueOf(binding.pcSubscriptions.isChecked()), String.valueOf(binding.pcFavorites.isChecked()),
                Setting.getSyncPaths(), Setting.getLoginStatePaths()};
    }
    private void run(boolean resolve) {
        if (binding == null || permissionPending || ownsOperation) return;
        if (resolve && !canResolve()) return;
        if (WebDavSyncManager.get().isRunning()) { binding.status.setText(R.string.webdav_busy); return; }
        int generation = viewGeneration;
        WebDavSettings.Options saved;
        String[] form;
        try { saved = WebDavSettings.get(); form = formState(); }
        catch (Exception unavailable) { binding.status.setText(R.string.webdav_source_check_failed); return; }
        boolean requiresPermission;
        try {
            java.util.List<String> learned = saved.modules.contains(WebDavModule.LOGIN_STATE)
                    ? com.fongmi.android.tv.utils.LoginStateSync.learnedPathsStrict() : java.util.Collections.emptyList();
            requiresPermission = needsFilePermission(saved.modules, learned, Setting.hasFileAccess());
        } catch (Exception unavailable) {
            onFileProblem(generation, saved, form, resolve, "source_check_failed");
            return;
        }
        if (!requiresPermission) { startRun(resolve); return; }
        permissionPending = true;
        setWorking(true);
        binding.status.setText(R.string.webdav_permission_needed);
        try {
            com.fongmi.android.tv.utils.PermissionUtil.requestFile(this, granted -> onFilePermission(generation, saved, form, granted, resolve));
        } catch (Exception unavailable) {
            permissionPending = false;
            setWorking(false);
            binding.status.setText(R.string.webdav_source_check_failed);
        }
    }
    private void onFilePermission(int generation, WebDavSettings.Options saved, String[] form, boolean granted, boolean resolve) {
        if (binding == null || generation != viewGeneration || !isAdded() || !permissionPending) return;
        permissionPending = false;
        setWorking(false);
        if (!granted) {
            onFileProblem(generation, saved, form, resolve, "permission_denied");
            return;
        }
        try {
            if (!matchesSavedForm(saved, form)) {
                binding.status.setText(R.string.webdav_selection_changed); return;
            }
        } catch (Exception unavailable) { binding.status.setText(R.string.webdav_source_check_failed); return; }
        startRun(resolve);
    }
    private boolean matchesSavedForm(WebDavSettings.Options saved, String[] form) {
        return WebDavSettings.get() == saved && java.util.Arrays.equals(form, formState());
    }
    private void onFileProblem(int generation, WebDavSettings.Options saved, String[] form, boolean resolve, String reason) {
        if (binding == null || generation != viewGeneration || !isAdded()) return;
        binding.status.setText(errorText(reason));
        if (resolve || saved == null || !saved.pcSharing || saved.encrypted || !(saved.pcHistory || saved.pcFavorites || saved.pcSubscriptions)) return;
        try { if (!matchesSavedForm(saved, form)) return; }
        catch (Exception unavailable) { return; }
        startRun(false, false, saved, reason);
    }
    private void startRun(boolean resolve) {
        startRun(resolve, false);
    }
    private void startRun(boolean resolve, boolean rebuild) {
        startRun(resolve, rebuild, null, null);
    }
    private void startRun(boolean resolve, boolean rebuild, WebDavSettings.Options pcOnly, String androidReason) {
        if (resolve && !canResolve()) return;
        if (WebDavSyncManager.get().isRunning()) { binding.status.setText(R.string.webdav_busy); return; }
        int generation = viewGeneration;
        dismissRebuildConfirmation();
        int operation = ++operationGeneration;
        String[] startedForm = formState();
        WebDavSettings.Options startedOptions;
        try { startedOptions = WebDavSettings.get(); }
        catch (Exception unavailable) { binding.status.setText(R.string.webdav_source_check_failed); return; }
        ownsOperation = true;
        setWorking(true);
        binding.status.setText(R.string.webdav_running);
        WebDavSyncManager.Callback callback = result -> {
            if (binding == null || generation != viewGeneration || operation != operationGeneration || !ownsOperation || !isAdded()) return;
            ownsOperation = false;
            setWorking(false);
            render(result);
            if (conflicts > 0) { conflictForm = startedForm; conflictOptions = startedOptions; }
            if (!rebuild && "missing_index".equals(result.message)) confirmRebuild(generation, startedForm, startedOptions);
        };
        if (pcOnly != null) WebDavSyncManager.get().syncPcWithoutFiles(pcOnly, androidReason, callback);
        else if (rebuild) WebDavSyncManager.get().rebuild(callback);
        else if (resolve) WebDavSyncManager.get().resolve(choices, callback);
        else WebDavSyncManager.get().sync(callback);
    }
    private boolean canRebuild(int generation, String[] form, WebDavSettings.Options options) {
        if (binding == null || generation != viewGeneration || !isAdded() || !isResumed() || permissionPending || ownsOperation || WebDavSyncManager.get().isRunning()) return false;
        try { return java.util.Arrays.equals(form, formState()) && options.equals(WebDavSettings.get()); }
        catch (Exception unavailable) { return false; }
    }
    private void confirmRebuild(int generation, String[] form, WebDavSettings.Options options) {
        if (!canRebuild(generation, form, options)) return;
        dismissRebuildConfirmation();
        android.graphics.drawable.GradientDrawable surface = new android.graphics.drawable.GradientDrawable();
        surface.setColor(Color.WHITE);
        surface.setCornerRadius(24 * getResources().getDisplayMetrics().density);
        androidx.appcompat.app.AlertDialog confirmation = new com.google.android.material.dialog.MaterialAlertDialogBuilder(requireActivity(), R.style.ThemeOverlay_WebHTV_LightDialog)
                .setBackground(surface).setTitle(R.string.webdav_rebuild_title).setMessage(R.string.webdav_rebuild_message)
                .setNegativeButton(android.R.string.cancel, null).setPositiveButton(R.string.webdav_rebuild_confirm, null).create();
        if (com.fongmi.android.tv.utils.Util.isLeanback()) confirmation.setCanceledOnTouchOutside(false);
        rebuildConfirmation = confirmation;
        confirmation.setOnDismissListener(dialog -> { if (rebuildConfirmation == confirmation) rebuildConfirmation = null; });
        confirmation.setOnShowListener(dialog -> {
            TextView title = confirmation.findViewById(androidx.appcompat.R.id.alertTitle);
            TextView message = confirmation.findViewById(android.R.id.message);
            if (title != null) { title.setTextColor(Color.rgb(32, 33, 36)); title.setTextSize(22); title.setTypeface(null, android.graphics.Typeface.BOLD); }
            if (message != null) { message.setTextColor(Color.rgb(60, 64, 67)); message.setTextSize(17); message.setLineSpacing(0, 1.2f); }
            android.widget.Button cancel = confirmation.getButton(android.content.DialogInterface.BUTTON_NEGATIVE);
            android.widget.Button rebuild = confirmation.getButton(android.content.DialogInterface.BUTTON_POSITIVE);
            styleRebuildButton(cancel);
            styleRebuildButton(rebuild);
            cancel.setNextFocusRightId(rebuild.getId());
            rebuild.setNextFocusLeftId(cancel.getId());
            confirmation.setOnKeyListener((ignored, key, event) -> {
                if (key != android.view.KeyEvent.KEYCODE_DPAD_LEFT && key != android.view.KeyEvent.KEYCODE_DPAD_RIGHT) return false;
                if (event.getAction() == android.view.KeyEvent.ACTION_DOWN)
                    (key == android.view.KeyEvent.KEYCODE_DPAD_LEFT ? cancel : rebuild).requestFocus();
                return true;
            });
            cancel.post(() -> { if (rebuildConfirmation == confirmation && confirmation.isShowing()) cancel.requestFocus(); });
            rebuild.setOnClickListener(view -> {
                if (rebuildConfirmation != confirmation) return;
                dismissRebuildConfirmation();
                if (!canRebuild(generation, form, options)) return;
                try {
                    java.util.List<String> learned = options.modules.contains(WebDavModule.LOGIN_STATE) ? com.fongmi.android.tv.utils.LoginStateSync.learnedPathsStrict() : java.util.Collections.emptyList();
                    if (needsFilePermission(options.modules, learned, Setting.hasFileAccess())) { binding.status.setText(R.string.webdav_permission_needed); return; }
                    startRun(false, true);
                } catch (Exception unavailable) { binding.status.setText(R.string.webdav_source_check_failed); }
            });
        });
        confirmation.show();
    }
    private void styleRebuildButton(android.widget.Button button) {
        float density = getResources().getDisplayMetrics().density;
        button.setFocusable(true);
        button.setFocusableInTouchMode(true);
        button.setAllCaps(false);
        button.setTextSize(16);
        button.setMinimumHeight(Math.round(48 * density));
        button.setMinimumWidth(Math.round(112 * density));
        button.setPadding(Math.round(16 * density), 0, Math.round(16 * density), 0);
        button.setBackgroundResource(R.drawable.selector_webdav_rebuild_button);
        androidx.core.view.ViewCompat.setBackgroundTintList(button, null);
        button.setTextColor(androidx.core.content.ContextCompat.getColorStateList(button.getContext(), R.color.selector_webdav_rebuild_button_text));
    }
    private void dismissRebuildConfirmation() {
        androidx.appcompat.app.AlertDialog confirmation = rebuildConfirmation;
        rebuildConfirmation = null;
        if (confirmation != null) confirmation.dismiss();
    }
    @Override public void onPause() { dismissRebuildConfirmation(); super.onPause(); }
    private void setWorking(boolean working) {
        binding.save.setEnabled(!working && storeAvailable); binding.sync.setEnabled(!working && storeAvailable);
        binding.resolve.setEnabled(!working && choices.size() == conflicts);
        binding.cancel.setEnabled(working && ownsOperation);
    }
    private void clearConflicts() {
        choices.clear(); conflictVersions.clear(); conflicts = 0;
        conflictForm = null; conflictOptions = null;
        binding.conflicts.removeAllViews(); binding.resolve.setVisibility(View.GONE);
    }
    private void render(WebDavRunResult result) {
        android.content.Context context = binding.getRoot().getContext();
        refreshHistorySyncState();
        // A completion posted before a newer run started must not replace the in-flight copy.
        if (WebDavSyncManager.get().isRunning()) { binding.status.setText(R.string.webdav_running); return; }
        boolean androidComplete = result.androidSyncRan && result.success && result.conflicts.isEmpty() && result.warnings.isEmpty() && !result.historyPaused;
        boolean fullComplete = androidComplete && (result.pc == null || !result.pc.historyPaused);
        String status;
        if (result.androidSyncRan) {
            boolean androidPausedOnly = result.success && result.conflicts.isEmpty() && result.warnings.isEmpty() && result.historyPaused;
            String summary = context.getString(androidComplete ? R.string.webdav_success
                    : androidPausedOnly ? R.string.webdav_success_history_paused : errorText(result.message));
            if (result.pc != null) summary = context.getString(R.string.webdav_android_summary, summary);
            if (result.historyPaused && !androidPausedOnly) summary += "\n" + context.getString(R.string.webdav_history_paused_run);
            if ("recovery_metadata".equals(result.message)) summary += "\n" + context.getString(R.string.webdav_rebuild_metadata_warning);
            if (result.diagnostic != null) summary += "\n" + diagnosticDetails(context, result.diagnostic);
            String counts = result.countsConfirmed
                    ? result.uploaded == 0 && result.downloaded == 0 && result.deleted == 0
                        ? context.getString(R.string.webdav_result_none)
                        : context.getString(R.string.webdav_result, result.uploaded, result.downloaded, result.deleted)
                    : context.getString(R.string.webdav_result_unknown);
            counts += "\n" + (result.transferCountsConfirmed
                    ? context.getString(R.string.webdav_result_transfers, result.uploadedFiles, result.downloadedFiles)
                    : context.getString(R.string.webdav_result_transfers_unknown));
            status = summary + "\n" + counts;
        } else status = context.getString(R.string.webdav_android_not_selected);
        String pcStatus = result.pc == null ? "" : "\n" + pcDetails(context, result.pc);
        if (result.androidSyncRan && !result.success && result.conflicts.isEmpty() && conflicts > 0
                && !"WebDAV sync completed with warnings".equals(result.message)) {
            binding.status.setText(status + pcStatus);
            return;
        }
        Map<String, WebDavConflict.Choice> previousChoices = new HashMap<>(choices);
        Map<String, String> previousVersions = new HashMap<>(conflictVersions);
        clearConflicts();
        if (result.androidSyncRan && result.countsConfirmed) status += "\n" + context.getString(R.string.webdav_pending, result.conflicts.size(), result.warnings.size());
        binding.status.setText(status + pcStatus);
        if (fullComplete) updateLastSuccess();
        if (!result.warnings.isEmpty()) addLabel(warningDetails(requireContext(), result.warnings));
        conflicts = result.conflicts.size();
        if (conflicts > 0) {
            addLabel(getString(R.string.webdav_conflict_help));
            addLabel(getString(R.string.webdav_more_versions));
        }
        int index = 0;
        for (WebDavConflict conflict : result.conflicts) {
            addLabel(getString(R.string.webdav_conflict, modules.get(conflict.module).getText(), ++index));
            RadioGroup group = new RadioGroup(requireContext());
            group.setOrientation(RadioGroup.VERTICAL); group.setSaveEnabled(false);
            RadioButton local = choice(conflict.localMatches ? R.string.webdav_this_device : R.string.webdav_cloud_a);
            RadioButton remote = choice(conflict.localMatches ? R.string.webdav_other_version : R.string.webdav_cloud_b);
            local.append("\n" + version(conflict.localVersion, conflict.localModifiedAt, conflict.localDeleted));
            remote.append("\n" + version(conflict.remoteVersion, conflict.remoteModifiedAt, conflict.remoteDeleted));
            group.addView(local); group.addView(remote); binding.conflicts.addView(group);
            String versions = conflict.localVersion + "/" + conflict.remoteVersion;
            conflictVersions.put(conflict.key, versions);
            group.setOnCheckedChangeListener((parent, checked) -> {
                choices.put(conflict.key, checked == local.getId() ? WebDavConflict.Choice.LOCAL : WebDavConflict.Choice.REMOTE);
                binding.resolve.setEnabled(choices.size() == conflicts && !WebDavSyncManager.get().isRunning());
            });
            WebDavConflict.Choice previous = previousChoices.get(conflict.key);
            if (previous != null && versions.equals(previousVersions.get(conflict.key)))
                group.check(previous == WebDavConflict.Choice.LOCAL ? local.getId() : remote.getId());
        }
        binding.resolve.setVisibility(conflicts == 0 ? View.GONE : View.VISIBLE);
        binding.resolve.setEnabled(conflicts > 0 && choices.size() == conflicts);
    }
    private static String pcDetails(android.content.Context context, WebDavPcRunResult pc) {
        String summary = context.getString(!pc.success ? R.string.webdav_pc_failure
                : pc.conflicts > 0 ? R.string.webdav_pc_partial
                : pc.historyPaused ? R.string.webdav_pc_success_history_paused : R.string.webdav_pc_success);
        if (!pc.success) {
            int reason = switch (pc.diagnostic == null ? "" : pc.diagnostic) {
                case "pc_cancelled" -> R.string.webdav_cancelled;
                case "pc_privacy" -> pc.historyPaused ? R.string.webdav_pc_privacy_history_paused : R.string.webdav_pc_privacy;
                case "pc_etag" -> R.string.webdav_pc_etag;
                case "pc_format" -> R.string.webdav_pc_format;
                case "pc_read" -> R.string.webdav_pc_read;
                case "pc_write" -> R.string.webdav_pc_write;
                case "pc_verify" -> R.string.webdav_pc_verify;
                case "pc_conflict" -> R.string.webdav_pc_conflict;
                case "pc_local", "pc_journal" -> R.string.webdav_pc_local;
                case "pc_settings" -> R.string.webdav_pc_setup;
                default -> 0;
            };
            if (reason != 0) summary += "\n" + context.getString(reason);
        }
        if (pc.historyPaused && ((pc.success && pc.conflicts > 0) || (!pc.success && !"pc_privacy".equals(pc.diagnostic)))) {
            summary += "\n" + context.getString(R.string.webdav_pc_history_paused_run);
        }
        return summary + "\n" + context.getString(R.string.webdav_pc_counts, pc.uploaded, pc.downloaded, pc.deleted, pc.skipped, pc.conflicts);
    }
    static String warningDetails(android.content.Context context, java.util.List<String> warnings) {
        Map<String, Integer> counts = new java.util.LinkedHashMap<>();
        for (String warning : warnings) {
            int reason = R.string.webdav_warning_unknown;
            int module = R.string.webdav_warning_scope;
            String body = warning == null ? "" : warning;
            WebDavModule[] values = WebDavModule.values();
            int[] labels = {R.string.webdav_config, R.string.webdav_history, R.string.webdav_keep, R.string.webdav_tracks,
                    R.string.webdav_devices, R.string.webdav_search, R.string.webdav_web_home, R.string.webdav_settings,
                    R.string.webdav_spider, R.string.webdav_login_state, R.string.webdav_remote_relay, R.string.webdav_mpv_config, R.string.webdav_wallpaper};
            for (int i = 0; i < values.length; i++) if (body.startsWith(values[i].id() + ": ")) {
                module = labels[i]; body = body.substring(values[i].id().length() + 2); break;
            }
            if (WebDavDiagnostic.HISTORY_SOURCE_UNAVAILABLE.equals(warning)) reason = R.string.webdav_warning_history_source;
            else if (body.equals("absent source; deletion inference disabled") || body.equals("A missing item had no continuous verified source; no deletion was inferred")) reason = R.string.webdav_warning_missing;
            else if (body.equals("local change detected; original retained in private WebDAV recovery")) reason = R.string.webdav_warning_recovery;
            else if (body.equals("local change or failed apply; retry required") || body.equals("Some local changes were not acknowledged; retry after reviewing the local data")) reason = R.string.webdav_warning_changed;
            else if (body.startsWith("File/secret apply failed: ") || body.startsWith("Data item pending (")) reason = R.string.webdav_warning_apply;
            else if (body.equals("History synchronization disabled by privacy settings")) { module = R.string.webdav_history; reason = R.string.webdav_warning_privacy; }
            else if (body.equals("Source configuration capture incomplete")) { module = R.string.webdav_config; reason = R.string.webdav_warning_capture; }
            else if (body.equals("Preference capture incomplete") || body.equals("A typed preference could not be captured")) { module = R.string.webdav_settings; reason = R.string.webdav_warning_capture; }
            else if (body.equals("Relay capture incomplete")) { module = R.string.webdav_remote_relay; reason = R.string.webdav_warning_capture; }
            else if (body.equals("Some selected modules were incomplete and were left unchanged")) reason = R.string.webdav_warning_selected_incomplete;
            else if (body.equals("Some selected modules were incomplete; only verified history items could sync")) reason = R.string.webdav_warning_partial_history;
            else {
                String[] tables = {"Config", "History", "Keep", "Track", "Device"};
                for (int i = 0; i < tables.length; i++) if (body.equals(tables[i] + " capture incomplete; deletion disabled")) { module = labels[i]; reason = R.string.webdav_warning_capture; break; }
            }
            String text = context.getString(module) + ": " + context.getString(reason);
            counts.put(text, counts.containsKey(text) ? counts.get(text) + 1 : 1);
        }
        StringBuilder result = new StringBuilder();
        for (Map.Entry<String, Integer> entry : counts.entrySet()) {
            if (result.length() > 0) result.append('\n');
            result.append(entry.getKey());
            if (entry.getValue() > 1) result.append(context.getString(R.string.webdav_warning_count, entry.getValue()));
        }
        return result.toString();
    }
    static String diagnosticDetails(android.content.Context context, WebDavDiagnostic diagnostic) {
        int step;
        switch (diagnostic.stage) {
            case PREPARE_LOCAL: step = R.string.webdav_step_prepare_local; break;
            case READ_LOCAL_STATE: step = R.string.webdav_step_read_local_state; break;
            case VERIFY_INDEX: step = R.string.webdav_step_verify_index; break;
            case CAPTURE_LOCAL: step = R.string.webdav_step_capture_local; break;
            case PREPARE_SYNC: step = R.string.webdav_step_prepare_sync; break;
            case APPLY_LOCAL: step = R.string.webdav_step_apply_local; break;
            case SAVE_LOCAL_STATE: step = R.string.webdav_step_save_local_state; break;
            case READ_INDEX: step = R.string.webdav_step_read_index; break;
            case UPLOAD_DATA: step = R.string.webdav_step_upload_data; break;
            case DOWNLOAD_DATA: step = R.string.webdav_step_download_data; break;
            case WRITE_TEMP_INDEX: step = R.string.webdav_step_write_temp_index; break;
            case VERIFY_TEMP_INDEX: step = R.string.webdav_step_verify_temp_index; break;
            case PUBLISH_INDEX: step = R.string.webdav_step_publish_index; break;
            default: step = R.string.webdav_step_unknown; break;
        }
        String text = context.getString(R.string.webdav_diagnostic_step, context.getString(step));
        if (diagnostic.httpStatus > 0) text += " · HTTP " + diagnostic.httpStatus;
        int etag;
        switch (diagnostic.etag) {
            case MISSING: etag = R.string.webdav_etag_missing; break;
            case WEAK: etag = R.string.webdav_etag_weak; break;
            case INVALID: etag = R.string.webdav_etag_invalid; break;
            case STRONG: etag = R.string.webdav_etag_strong; break;
            default: etag = 0; break;
        }
        if (etag != 0) text += " · " + context.getString(etag);
        int action;
        switch (diagnostic.reason) {
            case MISSING_INDEX: action = R.string.webdav_error_missing_index; break;
            case ETAG: action = R.string.webdav_action_etag; break;
            case NETWORK: action = R.string.webdav_action_network; break;
            case HOST: action = R.string.webdav_action_host; break;
            case CONNECT: action = R.string.webdav_action_connect; break;
            case TIMEOUT: action = R.string.webdav_action_timeout; break;
            case TLS: action = R.string.webdav_action_tls; break;
            case PASSPHRASE: action = R.string.webdav_error_passphrase; break;
            case BUSY: action = R.string.webdav_busy; break;
            case INDEX_CHANGED: action = R.string.webdav_action_index_changed; break;
            case MODULE_OWNERSHIP: action = R.string.webdav_action_module_ownership; break;
            case LOCAL_IO:
                switch (diagnostic.stage) {
                    case CAPTURE_LOCAL: action = R.string.webdav_action_capture_local; break;
                    case APPLY_LOCAL: action = R.string.webdav_action_apply_local; break;
                    default: action = R.string.webdav_action_local_storage; break;
                }
                break;
            case CANCELLED: action = R.string.webdav_cancelled; break;
            case VERIFY_MISMATCH: action = R.string.webdav_error_verification; break;
            case FORMAT: action = R.string.webdav_error_format; break;
            case HTTP:
                switch (diagnostic.httpStatus) {
                    case 401: case 403: action = R.string.webdav_error_credentials; break;
                    case 405: case 501: action = R.string.webdav_action_method; break;
                    case 412: action = R.string.webdav_action_concurrent; break;
                    case 423: action = R.string.webdav_action_locked; break;
                    case 507: action = R.string.webdav_action_space; break;
                    default: action = R.string.webdav_action_http; break;
                }
                break;
            default: action = R.string.webdav_action_unknown; break;
        }
        return text + "\n" + context.getString(action);
    }
    static int errorText(String code) {
        if ("WebDAV sync completed with warnings".equals(code)) return R.string.webdav_partial;
        if ("WebDAV sync has conflicts".equals(code)) return R.string.webdav_conflicts_pending;
        if ("credentials".equals(code)) return R.string.webdav_error_credentials;
        if ("passphrase".equals(code)) return R.string.webdav_error_passphrase;
        if ("missing_index".equals(code)) return R.string.webdav_error_missing_index;
        if ("network".equals(code)) return R.string.webdav_error_network;
        if ("server".equals(code)) return R.string.webdav_error_server;
        if ("http".equals(code)) return R.string.webdav_error_http;
        if ("verification".equals(code)) return R.string.webdav_error_verification;
        if ("format".equals(code)) return R.string.webdav_error_format;
        if ("cancelled".equals(code)) return R.string.webdav_cancelled;
        if ("refresh".equals(code) || "Conflict versions changed. Sync again to refresh conflicts.".equals(code)) return R.string.webdav_error_refresh;
        if ("settings_url".equals(code)) return R.string.webdav_settings_url;
        if ("settings_username".equals(code)) return R.string.webdav_settings_username;
        if ("settings_passphrase".equals(code)) return R.string.webdav_settings_passphrase;
        if ("settings_credentials".equals(code)) return R.string.webdav_settings_credentials;
        if ("settings_modules".equals(code)) return R.string.webdav_settings_modules;
        if ("settings_length".equals(code)) return R.string.webdav_settings_length;
        if ("settings".equals(code)) return R.string.webdav_save_failed;
        if ("permission_denied".equals(code)) return R.string.webdav_permission_denied;
        if ("source_check_failed".equals(code)) return R.string.webdav_source_check_failed;
        if ("busy".equals(code)) return R.string.webdav_busy;
        return R.string.webdav_failed;
    }
    private String version(String id, long modifiedAt, boolean deleted) {
        String fingerprint = id == null ? "—" : id.replaceAll("[^a-fA-F0-9]", "");
        if (fingerprint.length() > 12) fingerprint = fingerprint.substring(0, 12);
        String time = modifiedAt > 0 ? DateFormat.getDateTimeInstance().format(new Date(modifiedAt)) : getString(R.string.webdav_unknown_time);
        return getString(R.string.webdav_version_details, time, fingerprint, getString(deleted ? R.string.webdav_deleted : R.string.webdav_present));
    }
    private RadioButton choice(int label) {
        RadioButton button = new RadioButton(binding.getRoot().getContext());
        button.setId(View.generateViewId()); button.setText(label);
        button.setTextColor(com.google.android.material.color.MaterialColors.getColor(button, com.google.android.material.R.attr.colorOnSurface));
        button.setMinHeight((int)(48 * button.getResources().getDisplayMetrics().density)); button.setSaveEnabled(false);
        button.setButtonTintList(androidx.core.content.ContextCompat.getColorStateList(button.getContext(), R.color.dialog_checkbox_tint));
        return button;
    }
    private void addLabel(String text) {
        TextView label = new TextView(binding.getRoot().getContext()); label.setText(text);
        label.setTextColor(com.google.android.material.color.MaterialColors.getColor(label, com.google.android.material.R.attr.colorOnSurface));
        label.setTextSize(16); label.setPadding(0,16,0,8); binding.conflicts.addView(label);
    }
    @Override public void onSaveInstanceState(@NonNull Bundle state) {
        super.onSaveInstanceState(state);
        state.remove("android:view_state");
    }
    @Override public void onDismiss(@NonNull android.content.DialogInterface dialog) {
        dismissRebuildConfirmation();
        operationGeneration++;
        permissionPending = false;
        super.onDismiss(dialog);
    }
    @Override public void onDestroyView() {
        WebDavSyncManager.get().removeCompletionListener(backgroundObserver);
        dismissRebuildConfirmation();
        operationGeneration++;
        viewGeneration++;
        permissionPending = false;
        ownsOperation = false;
        if (scrimFocusListener != null && binding != null) {
            binding.getRoot().getViewTreeObserver().removeOnTouchModeChangeListener(scrimFocusListener);
        }
        scrimFocusListener = null;
        modules.clear(); choices.clear(); conflictVersions.clear(); binding = null;
        super.onDestroyView();
    }
}
