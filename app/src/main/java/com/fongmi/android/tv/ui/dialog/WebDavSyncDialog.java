package com.fongmi.android.tv.ui.dialog;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.FragmentActivity;
import androidx.viewbinding.ViewBinding;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.DialogWebdavSyncBinding;
import com.fongmi.android.tv.playback.ViewingRecordSyncStore;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.webdav.WebDavConflict;
import com.fongmi.android.tv.webdav.WebDavModule;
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
    private final Map<WebDavModule, MaterialCheckBox> modules = new EnumMap<>(WebDavModule.class);
    private final Map<String, WebDavConflict.Choice> choices = new HashMap<>();
    private final Map<String, String> conflictVersions = new HashMap<>();
    private int conflicts, viewGeneration;
    private boolean selecting, ownsOperation, storeAvailable;
    public static WebDavSyncDialog create() { return new WebDavSyncDialog(); }
    public void show(Activity activity) {
        if (!(activity instanceof FragmentActivity)) return;
        FragmentActivity host = (FragmentActivity) activity;
        if (host.getSupportFragmentManager().isStateSaved() || host.getSupportFragmentManager().findFragmentByTag(TAG) != null) return;
        showNow(host.getSupportFragmentManager(), TAG);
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
            binding.endpoint.setText(options.url); binding.username.setText(options.username);
            binding.password.setText(options.password); binding.passphrase.setText(options.passphrase);
            binding.anonymous.setChecked(options.anonymous); binding.automatic.setChecked(options.automatic);
            for (Map.Entry<WebDavModule, MaterialCheckBox> entry : modules.entrySet()) entry.getValue().setChecked(options.modules.contains(entry.getKey()));
            long time = WebDavSettings.lastSuccess();
            if (time > 0) binding.lastSuccess.setText(getString(R.string.webdav_last_success, DateFormat.getDateTimeInstance().format(new Date(time))));
            storeAvailable = true;
        } catch (Exception unavailable) { binding.status.setText(R.string.webdav_load_failed); }
        binding.save.setEnabled(storeAvailable); binding.sync.setEnabled(storeAvailable);
        binding.cancel.setEnabled(false); binding.resolve.setVisibility(View.GONE);
        binding.historyWarning.setVisibility(ViewingRecordSyncStore.isEnabled() ? View.GONE : View.VISIBLE);
        if (Setting.isIncognito()) binding.status.setText(R.string.webdav_privacy_paused);
        else if (WebDavSyncManager.get().isRunning()) binding.status.setText(R.string.webdav_busy);
        updateAll();
    }
    @Override protected void initEvent() {
        binding.anonymous.setOnCheckedChangeListener((button, checked) -> updateAnonymous());
        updateAnonymous();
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
            ownsOperation = false;
            setWorking(false);
            binding.status.setText(R.string.webdav_cancelled);
            clearConflicts();
        });
        binding.close.setOnClickListener(view -> dismiss());
    }
    static void configureTvFields(DialogWebdavSyncBinding view) {
        View[] fields = {view.endpoint, view.username, view.password, view.passphrase, view.anonymous};
        for (int i = 0; i < fields.length - 1; i++) {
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
    private boolean save() {
        EnumSet<WebDavModule> selected = EnumSet.noneOf(WebDavModule.class);
        for (Map.Entry<WebDavModule, MaterialCheckBox> entry : modules.entrySet()) if (entry.getValue().isChecked()) selected.add(entry.getKey());
        try {
            WebDavSettings.save(new WebDavSettings.Options(binding.endpoint.getText().toString(), binding.username.getText().toString(),
                    binding.password.getText().toString(), binding.passphrase.getText().toString(), binding.anonymous.isChecked(), binding.automatic.isChecked(), selected));
            binding.status.setText(R.string.webdav_saved);
            clearConflicts();
            return true;
        } catch (Exception failure) { binding.status.setText(R.string.webdav_save_failed); return false; }
    }
    private void run(boolean resolve) {
        if (WebDavSyncManager.get().isRunning()) { binding.status.setText(R.string.webdav_busy); return; }
        int generation = viewGeneration;
        ownsOperation = true;
        setWorking(true);
        binding.status.setText(R.string.webdav_running);
        WebDavSyncManager.Callback callback = result -> {
            if (binding == null || generation != viewGeneration || !isAdded()) return;
            ownsOperation = false;
            setWorking(false);
            render(result);
        };
        if (resolve) WebDavSyncManager.get().resolve(choices, callback);
        else WebDavSyncManager.get().sync(callback);
    }
    private void setWorking(boolean working) {
        binding.save.setEnabled(!working && storeAvailable); binding.sync.setEnabled(!working && storeAvailable);
        binding.resolve.setEnabled(!working && choices.size() == conflicts);
        binding.cancel.setEnabled(working && ownsOperation);
    }
    private void clearConflicts() {
        choices.clear(); conflictVersions.clear(); conflicts = 0;
        binding.conflicts.removeAllViews(); binding.resolve.setVisibility(View.GONE);
    }
    private void render(WebDavRunResult result) {
        if (!result.success && result.conflicts.isEmpty() && conflicts > 0) {
            binding.status.setText(errorText(result.message));
            return;
        }
        Map<String, WebDavConflict.Choice> previousChoices = new HashMap<>(choices);
        Map<String, String> previousVersions = new HashMap<>(conflictVersions);
        clearConflicts();
        boolean complete = result.success && result.conflicts.isEmpty() && result.warnings.isEmpty();
        binding.status.setText(binding.getRoot().getContext().getString(complete ? R.string.webdav_success : errorText(result.message)) + "\n"
                + getString(R.string.webdav_result, result.uploaded, result.downloaded, result.deleted) + "\n"
                + getString(R.string.webdav_pending, result.conflicts.size(), result.warnings.size()));
        if (complete) {
            long last = WebDavSettings.lastSuccess();
            if (last > 0) binding.lastSuccess.setText(getString(R.string.webdav_last_success, DateFormat.getDateTimeInstance().format(new Date(last))));
        }
        if (!result.warnings.isEmpty()) {
            boolean named = false;
            for (WebDavModule module : WebDavModule.values()) {
                for (String warning : result.warnings) if (warning != null && warning.contains(module.id())) {
                    addLabel(getString(R.string.webdav_warning_module, modules.get(module).getText())); named = true; break;
                }
            }
            if (!named) addLabel(getString(R.string.webdav_warning_other));
        }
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
    static int errorText(String code) {
        if ("credentials".equals(code)) return R.string.webdav_error_credentials;
        if ("passphrase".equals(code)) return R.string.webdav_error_passphrase;
        if ("network".equals(code)) return R.string.webdav_error_network;
        if ("server".equals(code)) return R.string.webdav_error_server;
        if ("cancelled".equals(code)) return R.string.webdav_cancelled;
        if ("refresh".equals(code) || "Conflict versions changed. Sync again to refresh conflicts.".equals(code)) return R.string.webdav_error_refresh;
        if ("settings".equals(code)) return R.string.webdav_save_failed;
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
        RadioButton button = new RadioButton(requireContext());
        button.setId(View.generateViewId()); button.setText(label); button.setTextColor(Color.rgb(32,33,36));
        button.setMinHeight((int)(48 * getResources().getDisplayMetrics().density)); button.setSaveEnabled(false);
        button.setButtonTintList(androidx.core.content.ContextCompat.getColorStateList(requireContext(), R.color.dialog_checkbox_tint));
        return button;
    }
    private void addLabel(String text) {
        TextView label = new TextView(requireContext()); label.setText(text); label.setTextColor(Color.rgb(32,33,36));
        label.setTextSize(16); label.setPadding(0,16,0,8); binding.conflicts.addView(label);
    }
    @Override public void onSaveInstanceState(@NonNull Bundle state) {
        super.onSaveInstanceState(state);
        state.remove("android:view_state");
    }
    @Override public void onDestroyView() {
        viewGeneration++;
        modules.clear(); choices.clear(); conflictVersions.clear(); binding = null;
        super.onDestroyView();
    }
}
