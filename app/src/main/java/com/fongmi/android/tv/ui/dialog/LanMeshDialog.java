package com.fongmi.android.tv.ui.dialog;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.FragmentActivity;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.DialogLanMeshBinding;
import com.fongmi.android.tv.lanmesh.LanMeshPeerStore;
import com.fongmi.android.tv.lanmesh.LanMeshService;
import com.fongmi.android.tv.lanmesh.LanMeshSettings;
import com.fongmi.android.tv.lanmesh.LanMeshSyncManager;
import com.fongmi.android.tv.playback.ViewingRecordSyncStore;
import com.fongmi.android.tv.server.Server;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.utils.Notify;

import com.fongmi.android.tv.utils.Util;
import com.fongmi.android.tv.webdav.WebDavModule;
import com.fongmi.android.tv.webdav.WebDavSettings;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.checkbox.MaterialCheckBox;

import java.lang.ref.WeakReference;
import java.text.DateFormat;
import java.util.Date;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

public final class LanMeshDialog extends BaseBottomSheetDialog {
    private static final String TAG = "lan_mesh";
    private static WeakReference<LanMeshDialog> activeDialog = new WeakReference<>(null);

    private DialogLanMeshBinding binding;
    private LanMeshSettings.Options appliedOptions;
    private ViewTreeObserver.OnTouchModeChangeListener scrimFocusListener;
    private final Map<WebDavModule, MaterialCheckBox> modules = new EnumMap<>(WebDavModule.class);
    private boolean selecting;
    private boolean manageStarted;
    private Runnable onDismissed;

    private final LanMeshSyncManager.StatusListener statusListener = this::renderStatus;

    public static LanMeshDialog create() {
        return new LanMeshDialog();
    }

    public static void show(Activity activity, Runnable onDismissed) {
        LanMeshDialog dialog = create();
        dialog.onDismissed = onDismissed;
        dialog.show(activity);
    }

    public void show(Activity activity) {
        if (!(activity instanceof FragmentActivity)) return;
        FragmentActivity host = (FragmentActivity) activity;
        if (host.getSupportFragmentManager().isStateSaved() || host.getSupportFragmentManager().findFragmentByTag(TAG) != null) return;
        showNow(host.getSupportFragmentManager(), TAG);
    }

    public static String summary(Context context) {
        try {
            LanMeshSyncManager.Status st = LanMeshSyncManager.get().status();
            if (st.groupName.isEmpty()) return context.getString(R.string.lan_mesh_summary_off);
            if (st.pausedByIncognito) return context.getString(R.string.lan_mesh_summary_paused);
            if (!st.enabled) return context.getString(R.string.lan_mesh_summary_disabled, st.groupName);
            return context.getString(R.string.lan_mesh_summary_active, st.onlineCount());
        } catch (Exception e) {
            return context.getString(R.string.lan_mesh_summary_off);
        }
    }

    public static boolean onScanResult(String raw) {
        LanMeshDialog dialog = activeDialog.get();
        if (raw == null || !raw.trim().startsWith(LanMeshSettings.JOIN_SCHEME + "://")
                || dialog == null || !dialog.isAdded() || dialog.binding == null) return false;
        try {
            LanMeshSettings.JoinInvite invite = LanMeshSettings.parseJoinUri(raw.trim());
            dialog.binding.groupName.setText(invite.groupName);
            dialog.binding.passphrase.setText(raw.trim());
            dialog.binding.status.setText(dialog.getString(R.string.lan_mesh_confirm_join, invite.groupName));
            dialog.binding.joinInviteKey.requestFocus();
        } catch (IllegalArgumentException invalid) {
            dialog.binding.status.setText(R.string.lan_mesh_invalid_invite);
        }
        return true;
    }

    @Override
    protected void setBehavior(BottomSheetDialog dialog) {
        super.setBehavior(dialog);
        dialog.setCanceledOnTouchOutside(false);
        View sheet = dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
        if (sheet != null && Util.isLeanback()) {
            sheet.setFocusable(false);
            sheet.setFocusableInTouchMode(false);
        }
        if (Util.isLeanback() && binding != null) {
            preserveTvFocusOnScrim(dialog, binding.getRoot());
            binding.enabled.requestFocus();
        }
    }

    private void preserveTvFocusOnScrim(BottomSheetDialog dialog, View content) {
        View scrim = dialog.findViewById(com.google.android.material.R.id.touch_outside);
        if (scrim == null || scrimFocusListener != null) return;
        View[] focusBeforeTouch = new View[1];
        scrimFocusListener = touchMode -> {
            focusBeforeTouch[0] = touchMode ? content.findFocus() : null;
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

    @Override
    protected ViewBinding getBinding(@NonNull LayoutInflater inflater, @Nullable ViewGroup container) {
        return binding = DialogLanMeshBinding.inflate(inflater, container, false);
    }

    @Override
    protected void initView() {
        activeDialog = new WeakReference<>(this);
        modules.put(WebDavModule.CONFIG, binding.config);
        modules.put(WebDavModule.HISTORY, binding.history);
        modules.put(WebDavModule.KEEP, binding.keep);
        modules.put(WebDavModule.TRACKS, binding.tracks);
        modules.put(WebDavModule.DEVICES, binding.devices);
        modules.put(WebDavModule.SEARCH, binding.search);
        modules.put(WebDavModule.WEB_HOME, binding.webHome);
        modules.put(WebDavModule.SETTINGS, binding.settings);
        modules.put(WebDavModule.SPIDER, binding.spider);
        modules.put(WebDavModule.LOGIN_STATE, binding.loginState);
        modules.put(WebDavModule.REMOTE_RELAY, binding.remoteRelay);
        modules.put(WebDavModule.MPV_CONFIG, binding.mpvConfig);
        modules.put(WebDavModule.WALLPAPER, binding.wallpaper);

        binding.scrollView.setFocusable(false);
        binding.scrollView.setFocusableInTouchMode(false);
        applyOptions(safeOptions());
        binding.historyWarning.setVisibility(ViewingRecordSyncStore.isEnabled() ? View.GONE : View.VISIBLE);
        updateCoexistenceAndPermissionWarnings();
        if (Util.isLeanback()) binding.scanQr.setVisibility(View.GONE);
        renderWebSetupQr();
        wireTvFocusChain();
        LanMeshSyncManager.get().addListener(statusListener);
    }

    @Override
    protected void initEvent() {
        binding.selectAll.setOnCheckedChangeListener((button, checked) -> {
            if (selecting) return;
            selecting = true;
            for (MaterialCheckBox box : modules.values()) box.setChecked(checked);
            selecting = false;
            updateCoexistenceAndPermissionWarnings();
        });
        for (MaterialCheckBox box : modules.values()) {
            box.setOnCheckedChangeListener((button, checked) -> {
                updateAllCheckbox();
                updateCoexistenceAndPermissionWarnings();
            });
        }
        binding.createGroup.setOnClickListener(v -> onCreateGroup());
        binding.joinPassphrase.setOnClickListener(v -> onJoinPassphrase());
        binding.joinInviteKey.setOnClickListener(v -> onJoinInviteKey());
        binding.scanQr.setOnClickListener(v -> startScan());
        binding.copyInvite.setOnClickListener(v -> copyInviteKey());
        binding.leaveGroup.setOnClickListener(v -> onLeaveGroup());
        binding.addPeer.setOnClickListener(v -> onAddManualPeer());
        binding.save.setOnClickListener(v -> onSave());
        binding.syncNow.setOnClickListener(v -> onSyncNow());
        binding.close.setOnClickListener(v -> dismiss());
        setupEditTextDpad(binding.groupName, binding.passphrase);
        setupEditTextDpad(binding.passphrase, binding.createGroup);
        setupEditTextDpad(binding.manualPeer, binding.addPeer);
    }

    @Override
    public void onDestroyView() {
        LanMeshSyncManager.get().removeListener(statusListener);
        if (manageStarted) {
            manageStarted = false;
            try { Server.get().stopManage(); } catch (Throwable ignored) {}
        }
        if (scrimFocusListener != null && binding != null) {
            binding.getRoot().getViewTreeObserver().removeOnTouchModeChangeListener(scrimFocusListener);
            scrimFocusListener = null;
        }
        if (activeDialog.get() == this) activeDialog.clear();
        super.onDestroyView();
        if (onDismissed != null) onDismissed.run();
    }

    private void applyOptions(LanMeshSettings.Options options) {
        appliedOptions = options;
        binding.enabled.setChecked(options.enabled);
        binding.persistent.setChecked(options.hasGroup() ? options.persistentService : Util.isLeanback());
        binding.groupName.setText(options.groupName);
        selecting = true;
        for (Map.Entry<WebDavModule, MaterialCheckBox> entry : modules.entrySet()) {
            entry.getValue().setChecked(options.modules.contains(entry.getKey()));
        }
        selecting = false;
        updateAllCheckbox();
        boolean hasGroup = options.hasGroup();
        binding.copyInvite.setVisibility(hasGroup ? View.VISIBLE : View.GONE);
        binding.leaveGroup.setVisibility(hasGroup ? View.VISIBLE : View.GONE);
        binding.syncNow.setEnabled(hasGroup);
        renderQr(options, LanMeshSyncManager.get().status().listeningPort);
        wireTvFocusChain();
    }

    private void renderStatus(LanMeshSyncManager.Status st) {
        if (binding == null || !isAdded()) return;
        LanMeshSettings.Options options = safeOptions();
        if (options != appliedOptions) applyOptions(options);
        if (!st.groupName.isEmpty() && !st.groupId.isEmpty()) {
            binding.groupInfo.setVisibility(View.VISIBLE);
            binding.groupInfo.setText(getString(R.string.lan_mesh_group_info, st.groupName, st.groupId, st.listeningPort));
        } else {
            binding.groupInfo.setVisibility(View.GONE);
        }
        renderQr(options, st.listeningPort);
        if (st.peers.isEmpty()) {
            binding.peersText.setText(R.string.lan_mesh_peers_empty);
        } else {
            StringBuilder sb = new StringBuilder();
            for (LanMeshPeerStore.Peer p : st.peers) {
                if (sb.length() > 0) sb.append("\n");
                sb.append(p.name).append(" (").append(p.host).append(":").append(p.port).append(") · ")
                        .append(getString(p.online ? R.string.lan_mesh_peer_online : R.string.lan_mesh_peer_offline));
            }
            binding.peersText.setText(sb.toString());
        }
        if (st.lastSuccessMs > 0) {
            String when = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(new Date(st.lastSuccessMs));
            binding.lastSync.setText(getString(R.string.lan_mesh_last_sync, when, st.lastReceived, st.lastDeleted, st.lastFiles));
        } else {
            binding.lastSync.setText(R.string.lan_mesh_never);
        }
        if (st.pausedByIncognito) {
            binding.status.setText(R.string.lan_mesh_summary_paused);
        } else if (!st.lastMessage.isEmpty()) {
            binding.status.setText(st.lastMessage);
        }
        binding.syncNow.setEnabled(!st.syncing && !st.groupName.isEmpty());
        updateCoexistenceAndPermissionWarnings();
        wireTvFocusChain();
    }

    private void renderQr(LanMeshSettings.Options options, int port) {
        if (binding == null) return;
        if (!options.hasGroup()) {
            binding.qrCode.setVisibility(View.GONE);
            binding.pairQrHint.setVisibility(View.GONE);
            binding.qrCode.setImageBitmap(null);
            return;
        }
        try {
            String hostHint = "";
            String ip = com.github.catvod.utils.Util.getIp();
            if (ip != null && !ip.isEmpty() && port > 0) hostHint = ip + ":" + port;
            String uri = LanMeshSettings.buildJoinUri(options, hostHint);
            Bitmap bmp = invitationBitmap(uri);
            if (bmp != null) {
                binding.qrCode.setImageBitmap(bmp);
                binding.qrCode.setVisibility(View.VISIBLE);
                binding.pairQrHint.setVisibility(View.VISIBLE);
            }
        } catch (Throwable ignored) {
            binding.qrCode.setVisibility(View.GONE);
            binding.pairQrHint.setVisibility(View.GONE);
        }
    }

    private void renderWebSetupQr() {
        if (binding == null) return;
        try {
            Server.get().startManage();
            manageStarted = true;
            String base = Server.get().getAddress(false);
            if (base == null || base.contains(":0") || base.contains("http://:")) {
                binding.webSetupSection.setVisibility(View.GONE);
                return;
            }
            String url = base + "/manage.html?view=lanMesh";
            Bitmap bmp = invitationBitmap(url);
            binding.webSetupUrl.setText(url);
            if (bmp != null) {
                binding.webSetupQr.setImageBitmap(bmp);
                binding.webSetupQr.setVisibility(View.VISIBLE);
            } else {
                binding.webSetupQr.setVisibility(View.GONE);
            }
            binding.webSetupSection.setVisibility(View.VISIBLE);
        } catch (Throwable ignored) {
            binding.webSetupSection.setVisibility(View.GONE);
        }
    }

    private java.util.List<View> focusableControls() {
        java.util.List<View> all = java.util.Arrays.asList(
                binding.enabled, binding.persistent,
                binding.groupName, binding.passphrase,
                binding.createGroup, binding.joinPassphrase, binding.joinInviteKey,
                binding.scanQr, binding.copyInvite, binding.leaveGroup,
                binding.manualPeer, binding.addPeer,
                binding.selectAll,
                binding.config, binding.history, binding.keep, binding.tracks,
                binding.devices, binding.search, binding.webHome, binding.settings,
                binding.spider, binding.loginState, binding.remoteRelay,
                binding.mpvConfig, binding.wallpaper,
                binding.save, binding.syncNow, binding.close
        );
        java.util.List<View> visible = new java.util.ArrayList<>(all.size());
        for (View v : all) {
            if (v != null && v.getVisibility() == View.VISIBLE && v.isEnabled()) visible.add(v);
        }
        return visible;
    }

    private void wireTvFocusChain() {
        if (binding == null) return;
        java.util.List<View> chain = focusableControls();
        for (int i = 0; i < chain.size(); i++) {
            View current = chain.get(i);
            View prev = i > 0 ? chain.get(i - 1) : null;
            View next = i + 1 < chain.size() ? chain.get(i + 1) : null;
            current.setNextFocusUpId(prev != null ? prev.getId() : current.getId());
            current.setNextFocusDownId(next != null ? next.getId() : current.getId());
            current.setOnFocusChangeListener((v, hasFocus) -> {
                if (hasFocus && binding != null) scrollControlIntoView(v);
            });
        }
    }

    private void setupEditTextDpad(EditText edit, View nextOnAction) {
        edit.setOnKeyListener((v, keyCode, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN || keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                java.util.List<View> chain = focusableControls();
                int idx = chain.indexOf(v);
                int targetIdx = keyCode == KeyEvent.KEYCODE_DPAD_DOWN ? idx + 1 : idx - 1;
                if (idx >= 0 && targetIdx >= 0 && targetIdx < chain.size()) {
                    hideKeyboard(v);
                    View target = chain.get(targetIdx);
                    target.requestFocus();
                    scrollControlIntoView(target);
                    return true;
                }
            }
            return false;
        });
        edit.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_NEXT && nextOnAction != null && nextOnAction.getVisibility() == View.VISIBLE) {
                nextOnAction.requestFocus();
                scrollControlIntoView(nextOnAction);
                return true;
            }
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                hideKeyboard(v);
                if (nextOnAction != null && nextOnAction.getVisibility() == View.VISIBLE) {
                    nextOnAction.requestFocus();
                    scrollControlIntoView(nextOnAction);
                }
                return true;
            }
            return false;
        });
    }

    private void scrollControlIntoView(View target) {
        if (binding == null || target == null) return;
        binding.scrollView.post(() -> {
            if (binding == null || !isAdded()) return;
            android.graphics.Rect rect = new android.graphics.Rect(0, 0, target.getWidth(), target.getHeight());
            target.requestRectangleOnScreen(rect, false);
        });
    }

    private void hideKeyboard(View v) {
        try {
            InputMethodManager imm = (InputMethodManager) v.getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(v.getWindowToken(), 0);
        } catch (Throwable ignored) {}
    }

    private static Bitmap invitationBitmap(String uri) throws com.google.zxing.WriterException {
        int size = 336;
        var hints = new java.util.EnumMap<com.google.zxing.EncodeHintType, Object>(com.google.zxing.EncodeHintType.class);
        hints.put(com.google.zxing.EncodeHintType.CHARACTER_SET, "UTF-8");
        hints.put(com.google.zxing.EncodeHintType.MARGIN, 4);
        var matrix = new com.google.zxing.MultiFormatWriter().encode(uri, com.google.zxing.BarcodeFormat.QR_CODE, size, size, hints);
        int[] pixels = new int[size * size];
        for (int y = 0; y < size; y++) for (int x = 0; x < size; x++)
            pixels[y * size + x] = matrix.get(x, y) ? android.graphics.Color.BLACK : android.graphics.Color.WHITE;
        return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888);
    }

    private void onCreateGroup() {
        try {
            String name = text(binding.groupName);
            LanMeshSettings.Options created = LanMeshSettings.createGroup(name, binding.persistent.isChecked(), selectedModules());
            binding.passphrase.setText("");
            applyOptions(created);
            LanMeshSyncManager.get().reload();
            LanMeshService.syncState(requireContext());
            binding.status.setText(getString(R.string.lan_mesh_group_info, created.groupName, created.groupId(), LanMeshSyncManager.get().status().listeningPort));
        } catch (Exception e) {
            binding.status.setText(e.getMessage());
        }
    }

    private void onJoinPassphrase() {
        char[] pass = text(binding.passphrase).toCharArray();
        try {
            LanMeshSettings.Options joined = LanMeshSettings.joinByPassphrase(text(binding.groupName), pass, binding.persistent.isChecked(), selectedModules());
            binding.passphrase.setText("");
            applyOptions(joined);
            LanMeshSyncManager.get().reload();
            LanMeshService.syncState(requireContext());
            binding.status.setText(getString(R.string.lan_mesh_group_info, joined.groupName, joined.groupId(), LanMeshSyncManager.get().status().listeningPort));
        } catch (Exception e) {
            binding.status.setText(e.getMessage());
        } finally {
            java.util.Arrays.fill(pass, '\0');
        }
    }

    private void onJoinInviteKey() {
        try {
            String raw = text(binding.passphrase);
            LanMeshSettings.Options joined;
            if (raw.startsWith(LanMeshSettings.JOIN_SCHEME + "://")) {
                LanMeshSettings.JoinInvite invite = LanMeshSettings.parseJoinUri(raw);
                joined = LanMeshSettings.joinWithSecret(invite.groupName, invite.groupSecret(), binding.persistent.isChecked(), selectedModules());
                if (!invite.hostHint.isEmpty()) {
                    String[] hp = splitHostPort(invite.hostHint);
                    if (hp != null) try { LanMeshSyncManager.get().addManualPeer(hp[0], Integer.parseInt(hp[1]), invite.groupName); } catch (Exception ignored) {}
                }
            } else {
                joined = LanMeshSettings.joinWithManualInviteKey(text(binding.groupName), raw, binding.persistent.isChecked(), selectedModules());
            }
            binding.passphrase.setText("");
            applyOptions(joined);
            LanMeshSyncManager.get().reload();
            LanMeshService.syncState(requireContext());
            binding.status.setText(getString(R.string.lan_mesh_group_info, joined.groupName, joined.groupId(), LanMeshSyncManager.get().status().listeningPort));
        } catch (Exception e) {
            binding.status.setText(e.getMessage());
        }
    }

    private void startScan() {
        try {
            Class<?> clazz = Class.forName("com.fongmi.android.tv.ui.activity.ScanActivity");
            startActivity(new Intent(requireContext(), clazz).putExtra("meshPairing", true));
        } catch (Throwable e) {
            Notify.show(R.string.lan_mesh_scan_unavailable);
        }
    }

    private void copyInviteKey() {
        try {
            LanMeshSettings.Options current = safeOptions();
            String inviteKey = LanMeshSettings.buildManualInviteKey(current);
            ClipboardManager cm = (ClipboardManager) requireContext().getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("WebHTV LAN Mesh", inviteKey));
            binding.status.setText(R.string.lan_mesh_invite_copied);
        } catch (Exception e) {
            binding.status.setText(e.getMessage());
        }
    }

    private void onLeaveGroup() {
        try {
            LanMeshService.stop(requireContext());
            LanMeshSyncManager.get().leaveGroupAndReset();
            applyOptions(LanMeshSettings.defaults());
            binding.groupName.setText("");
            binding.passphrase.setText("");
            binding.status.setText(R.string.lan_mesh_left_done);
        } catch (Exception e) {
            binding.status.setText(e.getMessage());
        }
    }

    private void onAddManualPeer() {
        try {
            String[] hp = splitHostPort(text(binding.manualPeer));
            if (hp == null) throw new IllegalArgumentException("Expected host:port");
            LanMeshSyncManager.get().addManualPeer(hp[0], Integer.parseInt(hp[1]), hp[0] + ":" + hp[1]);
            binding.manualPeer.setText("");
        } catch (Exception e) {
            binding.status.setText(e.getMessage());
        }
    }

    private boolean onSave() {
        try {
            LanMeshSettings.Options current = safeOptions();
            String name = text(binding.groupName).isEmpty() ? current.groupName : text(binding.groupName);
            LanMeshSettings.Options updated = new LanMeshSettings.Options(
                    binding.enabled.isChecked(),
                    name,
                    current.groupSecret(),
                    binding.persistent.isChecked(),
                    selectedModules());
            LanMeshSettings.save(updated);
            LanMeshSyncManager.get().reload();
            LanMeshService.syncState(requireContext());
            renderStatus(LanMeshSyncManager.get().status());
            return true;
        } catch (Exception e) {
            binding.status.setText(e.getMessage());
            return false;
        }
    }

    private void onSyncNow() {
        if (!onSave()) return;
        LanMeshSyncManager.get().syncNow((success, message) -> {
            if (binding != null && isAdded()) binding.status.setText(message);
        });
    }

    private void updateAllCheckbox() {
        if (selecting) return;
        selecting = true;
        boolean all = true;
        for (MaterialCheckBox box : modules.values()) if (!box.isChecked()) { all = false; break; }
        binding.selectAll.setChecked(all);
        selecting = false;
    }

    private void updateCoexistenceAndPermissionWarnings() {
        if (binding == null) return;
        boolean webdavActive = false;
        try { String url = WebDavSettings.get().url; webdavActive = url != null && !url.trim().isEmpty(); } catch (Exception ignored) {}
        binding.coexistenceBanner.setVisibility(webdavActive ? View.VISIBLE : View.GONE);
        Set<WebDavModule> selected = selectedModules();
        boolean wantsFiles = selected.contains(WebDavModule.SPIDER) || selected.contains(WebDavModule.LOGIN_STATE);
        boolean hasFilePerm = true;
        try { hasFilePerm = Setting.hasFileAccess(); } catch (Throwable ignored) {}
        binding.filePermissionWarning.setVisibility(wantsFiles && !hasFilePerm ? View.VISIBLE : View.GONE);
    }

    private Set<WebDavModule> selectedModules() {
        EnumSet<WebDavModule> set = EnumSet.noneOf(WebDavModule.class);
        for (Map.Entry<WebDavModule, MaterialCheckBox> entry : modules.entrySet()) {
            if (entry.getValue().isChecked()) set.add(entry.getKey());
        }
        return set;
    }

    private static LanMeshSettings.Options safeOptions() {
        try { return LanMeshSettings.get(); }
        catch (Exception e) { return LanMeshSettings.defaults(); }
    }

    private static String text(android.widget.EditText edit) {
        return edit.getText() == null ? "" : edit.getText().toString().trim();
    }

    static String[] splitHostPort(String raw) {
        if (raw == null) return null;
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return null;
        String host;
        String portStr;
        if (trimmed.startsWith("[")) {
            int close = trimmed.indexOf(']');
            if (close <= 1 || close + 2 >= trimmed.length() || trimmed.charAt(close + 1) != ':') return null;
            host = trimmed.substring(1, close);
            portStr = trimmed.substring(close + 2);
        } else {
            int colon = trimmed.lastIndexOf(':');
            if (colon <= 0 || colon == trimmed.length() - 1) return null;
            host = trimmed.substring(0, colon);
            portStr = trimmed.substring(colon + 1);
        }
        try {
            int port = Integer.parseInt(portStr);
            if (port < 1 || port > 65535) return null;
            return new String[]{host, portStr};
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
