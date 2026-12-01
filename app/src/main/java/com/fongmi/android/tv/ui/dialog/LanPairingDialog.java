package com.fongmi.android.tv.ui.dialog;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Rect;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.lifecycle.LifecycleOwner;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.Device;
import com.fongmi.android.tv.server.LanPairingController;
import com.fongmi.android.tv.server.LanPeerStore;
import com.fongmi.android.tv.server.LanPeers;
import com.fongmi.android.tv.server.Server;
import com.fongmi.android.tv.theme.WebHtvAlertDialogBuilder;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.Util;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.Task;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.materialswitch.MaterialSwitch;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class LanPairingDialog {

    private LanPairingDialog() {
    }

    public static void show(Fragment fragment) {
        show(fragment, () -> {});
    }

    public static void show(Fragment fragment, Runnable refresh) {
        if (fragment.getView() != null && fragment.getActivity() != null) show(fragment.getActivity(), fragment.getViewLifecycleOwner(), refresh);
    }

    public static void show(FragmentActivity activity, Runnable refresh) {
        show(activity, activity, refresh);
    }

    public static void updateSummary(TextView summary) {
        Task.loaderExecutor().execute(() -> {
            String value;
            try {
                value = state(summary.getContext(), read());
            } catch (RuntimeException e) {
                value = summary.getContext().getString(R.string.lan_pairing_storage_error);
            }
            String text = value;
            App.post(() -> {
                if (summary.isAttachedToWindow()) summary.setText(text);
            });
        });
    }

    private static Snapshot read() {
        LanPairingController controller = LanPeers.get();
        boolean enabled = controller.isEnabled();
        List<String> ids = new ArrayList<>(controller.partners().keySet());
        Collections.sort(ids);
        return new Snapshot(enabled, LanPeerStore.isLocalWriteEnabled(), fingerprint(), Server.get().getLanError(), ids);
    }

    private static String fingerprint() {
        Server server = Server.get();
        return server.getLanPort() == 0 ? "" : server.getLanFingerprint();
    }

    private static String state(Context context, Snapshot snapshot) {
        if (!snapshot.enabled) return context.getString(R.string.lan_pairing_disabled);
        if (snapshot.fingerprint.isEmpty()) {
            // 证书没起来时把真实原因给出来，别只说“未就绪”：精简固件上常见的是 Keystore 不可用。
            return snapshot.error.isEmpty() ? context.getString(R.string.lan_pairing_not_ready)
                    : context.getString(R.string.lan_pairing_not_ready_reason, snapshot.error);
        }
        return context.getString(R.string.lan_pairing_enabled, snapshot.ids.size());
    }

    private static void show(FragmentActivity activity, LifecycleOwner owner, Runnable refresh) {
        if (!LanRemotePairDialog.visible(activity)) return;
        WebHtvAlertDialogBuilder builder = builder(activity);
        Context context = builder.getContext();
        LinearLayout content = LanRemotePairDialog.content(context);
        TextView status = LanRemotePairDialog.text(content, false);
        TextView policy = LanRemotePairDialog.text(content, false);
        policy.setText(R.string.lan_pairing_policy);
        MaterialSwitch enabled = new MaterialSwitch(context);
        enabled.setText(R.string.lan_pairing_toggle);
        content.addView(enabled);
        MaterialSwitch writes = new MaterialSwitch(context);
        writes.setText(R.string.lan_pairing_local_write);
        content.addView(writes);
        MaterialButton generate = button(content, R.string.lan_pairing_new_code);
        TextView code = LanRemotePairDialog.text(content, true);
        TextView digest = LanRemotePairDialog.text(content, true);
        MaterialButton devices = button(content, R.string.lan_pairing_entry);
        MaterialButton revokeAll = button(content, R.string.lan_pairing_revoke_all);
        // 电视端走遥控器焦点，但只加外框、不铺底色：铺浅底会把开关文字和按钮文字压住，
        // 反而比原对话框更难看清。按钮保留原有填充外观，只在聚焦时描边。
        outlineSwitch(enabled);
        outlineSwitch(writes);
        outlineButton(generate);
        outlineButton(devices);
        outlineButton(revokeAll);
        ScrollView scroll = LanRemotePairDialog.scroll(content);
        AlertDialog dialog = builder.setTitle(R.string.lan_pairing_entry).setView(scroll)
                .setNegativeButton(android.R.string.cancel, null).create();
        if (!LanRemotePairDialog.open(owner, dialog, refresh)) return;
        // 遥控器进来时焦点原本落在可选中/可聚焦的说明文字上，要连按几次方向键才走到第一个开关。
        // 这里直接把焦点放到“接收端开关”上，进页面按一下上下左右就能操作。
        focusFirst(dialog, scroll, content, enabled);

        class Manager {
            void run(Operation operation) {
                enabled.setEnabled(false);
                writes.setEnabled(false);
                generate.setEnabled(false);
                devices.setEnabled(false);
                revokeAll.setEnabled(false);
                code.setVisibility(View.GONE);
                digest.setVisibility(View.GONE);
                status.setText(R.string.lan_pairing_loading);
                Task.execute(() -> {
                    Result result = null;
                    boolean failed = false;
                    try {
                        result = operation.run();
                    } catch (RuntimeException e) {
                        failed = true;
                    }
                    Snapshot snapshot;
                    try {
                        snapshot = read();
                    } catch (RuntimeException e) {
                        snapshot = null;
                    }
                    boolean error = failed;
                    Snapshot current = snapshot;
                    Result outcome = result;
                    App.post(() -> {
                        refresh.run();
                        if (!dialog.isShowing() || !LanRemotePairDialog.visible(activity)) return;
                        if (current == null || error) Notify.show(R.string.lan_pairing_storage_error);
                        if (current == null) {
                            status.setText(R.string.lan_pairing_storage_error);
                            return;
                        }
                        render(current);
                        if (outcome == null) return;
                        if (outcome.code != null && current.enabled && !current.fingerprint.isEmpty()) {
                            code.setText(context.getString(R.string.lan_pairing_code, outcome.code));
                            digest.setText(context.getString(R.string.lan_pairing_fingerprint, LanRemotePairDialog.grouped(current.fingerprint)));
                            code.setVisibility(View.VISIBLE);
                            digest.setVisibility(View.VISIBLE);
                        } else if (outcome.preparing) status.setText(R.string.lan_pairing_preparing);
                        if (outcome.revoked > 0) Notify.show(context.getString(R.string.lan_pairing_revoked, outcome.revoked));
                    });
                });
            }

            void render(Snapshot snapshot) {
                status.setText(state(context, snapshot));
                enabled.setOnCheckedChangeListener(null);
                writes.setOnCheckedChangeListener(null);
                enabled.setChecked(snapshot.enabled);
                writes.setChecked(snapshot.localWrite);
                enabled.setOnCheckedChangeListener((view, checked) -> run(() -> {
                    LanPeers.get().setEnabled(checked);
                    if (checked) Server.get().start();
                    return null;
                }));
                writes.setOnCheckedChangeListener((view, checked) -> run(() -> {
                    LanPeerStore.setLocalWriteEnabled(checked);
                    return null;
                }));
                enabled.setEnabled(true);
                writes.setEnabled(true);
                generate.setEnabled(snapshot.enabled);
                devices.setText(context.getString(R.string.lan_pairing_manage, snapshot.ids.size()));
                devices.setEnabled(!snapshot.ids.isEmpty());
                revokeAll.setEnabled(!snapshot.ids.isEmpty());
                devices.setOnClickListener(view -> {
                    String[] ids = snapshot.ids.toArray(new String[0]);
                    Task.execute(() -> {
                        String[] labels = deviceLabels(ids);
                        App.post(() -> {
                            if (!dialog.isShowing()) return;
                            AlertDialog list = builder(activity).setTitle(R.string.lan_pairing_entry)
                                    .setItems(labels, (popup, which) -> confirm(context.getString(R.string.lan_pairing_revoke_one, labels[which]), ids[which]))
                                    .setNegativeButton(android.R.string.cancel, null).create();
                            LanRemotePairDialog.open(owner, list, null);
                        });
                    });
                });
            }

            void confirm(String message, String id) {
                AlertDialog confirmation = builder(activity).setTitle(R.string.lan_pairing_revoke_confirm).setMessage(message)
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(R.string.lan_pairing_revoke_confirm, (popup, which) -> run(() -> {
                            LanPairingController controller = LanPeers.get();
                            int count = 0;
                            if (id == null) {
                                for (String target : controller.partners().keySet()) if (controller.revoke(target)) count++;
                                if (count > 0) LanPeerStore.clearNames();
                            } else if (controller.revoke(id)) {
                                count++;
                                LanPeerStore.removeName(id);
                            }
                            return new Result(null, false, count);
                        })).create();
                LanRemotePairDialog.open(owner, confirmation, null);
            }
        }
        Manager manager = new Manager();
        generate.setOnClickListener(view -> manager.run(() -> {
            if (fingerprint().isEmpty()) {
                Server.get().start();
                return new Result(null, true, 0);
            }
            return new Result(LanPeers.get().issuePairingCode(), false, 0);
        }));
        revokeAll.setOnClickListener(view -> manager.confirm(context.getString(R.string.lan_pairing_revoke_all_confirm), null));
        manager.run(() -> null);
    }

    private static String[] deviceLabels(String[] ids) {
        Map<String, String> discovered = new HashMap<>();
        try {
            for (Device device : Device.getAll()) if (!device.getName().isEmpty()) discovered.put(device.getUuid(), device.getName());
        } catch (RuntimeException ignored) {
            // The registry is authoritative; local discovery names are optional.
        }
        String[] labels = new String[ids.length];
        Set<String> used = new HashSet<>();
        for (int i = 0; i < ids.length; i++) {
            // 名字优先：接收时存下的（发送端上报）→ 本地发现缓存 → 实在没有就只给短号，
            // 不再把整串 64 位十六进制糊在列表里，用户根本对不上是哪台设备。
            String name = LanPeerStore.name(ids[i]);
            if (name.isEmpty()) name = discovered.getOrDefault(ids[i], "");
            String label = name.isEmpty() ? fallbackLabel(ids[i]) : name;
            // 同名设备（两台同型号）用短号区分，避免撤销时选错。
            if (!used.add(label)) label = label + " · " + shortId(ids[i]);
            labels[i] = label;
        }
        return labels;
    }

    private static String fallbackLabel(String id) {
        return ResUtil.getString(R.string.lan_pairing_unnamed, shortId(id));
    }

    private static String shortId(String id) {
        String value = id == null ? "" : id;
        return value.length() <= 8 ? value : value.substring(0, 8);
    }

    /**
     * 打开后把焦点放到第一个可操作的开关上。
     * <p>
     * 弹窗内容里的状态、策略说明、本机地址都是可选中文字，遥控器从第一个可聚焦控件开始按，
     * 要按三次方向键才落到按钮上。这里在布局完成后再请求一次焦点，并把该行滚到可见区域。
     */
    private static void focusFirst(AlertDialog dialog, ScrollView scroll, View row, View target) {
        View decor = dialog.getWindow() == null ? null : dialog.getWindow().getDecorView();
        if (decor == null) return;
        decor.post(() -> {
            if (!dialog.isShowing() || !target.isShown()) return;
            target.requestFocus();
            scroll.requestChildRectangleOnScreen(row,
                    new Rect(target.getLeft(), target.getTop(), target.getRight(), target.getBottom()), false);
        });
    }

    private static WebHtvAlertDialogBuilder builder(Context context) {
        return new WebHtvAlertDialogBuilder(context, R.style.ThemeOverlay_WebHTV_Dialog);
    }

    private static MaterialButton button(LinearLayout content, int label) {
        MaterialButton button = new MaterialButton(content.getContext());
        button.setText(label);
        content.addView(button);
        return button;
    }

    /** 开关：焦点只画外框，不给整块浅底——浅底会把开关里的文字压住。 */
    private static void outlineSwitch(View view) {
        if (!Util.isLeanback()) return;
        view.setFocusable(true);
        view.setBackgroundResource(R.drawable.selector_lan_focus);
        int horizontal = ResUtil.dp2px(12);
        int vertical = ResUtil.dp2px(6);
        view.setPadding(horizontal, vertical, horizontal, vertical);
    }

    /** 按钮：保留原本的填充外观，只在聚焦时加一圈描边。 */
    private static void outlineButton(MaterialButton button) {
        if (!Util.isLeanback()) return;
        button.setFocusable(true);
        button.setStrokeColor(ColorStateList.valueOf(0xFF1A73E8));
        button.setOnFocusChangeListener((v, focused) -> ((MaterialButton) v).setStrokeWidth(ResUtil.dp2px(focused ? 2 : 0)));
    }

    private interface Operation {
        Result run();
    }

    private record Snapshot(boolean enabled, boolean localWrite, String fingerprint, String error, List<String> ids) {
    }

    private record Result(String code, boolean preparing, int revoked) {
    }
}
