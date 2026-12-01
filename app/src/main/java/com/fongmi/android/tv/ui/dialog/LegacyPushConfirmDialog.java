package com.fongmi.android.tv.ui.dialog;

import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.FragmentActivity;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.Device;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.util.function.BooleanSupplier;

public final class LegacyPushConfirmDialog {
    private LegacyPushConfirmDialog() { }

    public static Pending chooseApk(FragmentActivity activity, Device device, String fileName, BooleanSupplier active,
                                    Runnable secure, Runnable legacy, Runnable canceled) {
        Pending pending = new Pending(activity, active, canceled);
        if (!pending.active()) return pending;
        Device target = snapshot(device);
        int[] choice = {0};
        pending.dialog = new MaterialAlertDialogBuilder(activity).setTitle(R.string.legacy_push_choose_title)
                .setSingleChoiceItems(new String[]{activity.getString(R.string.legacy_push_secure), activity.getString(R.string.legacy_push_unpaired)}, 0,
                        (dialog, which) -> choice[0] = which)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    if (!pending.active()) return;
                    if (choice[0] == 0) { pending.closed = true; secure.run(); }
                    else pending.warn(activity.getString(R.string.legacy_push_apk_warning, label(target), target.getIp(), fileName), legacy);
                }).setNegativeButton(android.R.string.cancel, (d, w) -> pending.cancel())
                .setOnCancelListener(d -> pending.cancel()).show();
        return pending;
    }

    public static Pending confirmConfig(FragmentActivity activity, Device target, BooleanSupplier active, Runnable confirmed, Runnable canceled) {
        Pending pending = new Pending(activity, active, canceled);
        pending.warn(activity.getString(R.string.legacy_push_config_warning, label(target), target.getIp()), confirmed);
        return pending;
    }

    public static final class Pending implements AutoCloseable {
        private final FragmentActivity activity;
        private final BooleanSupplier valid;
        private final Runnable canceled;
        private AlertDialog dialog;
        private boolean closed;
        private Pending(FragmentActivity activity, BooleanSupplier valid, Runnable canceled) {
            this.activity = activity; this.valid = valid; this.canceled = canceled;
        }
        private boolean active() {
            return !closed && valid.getAsBoolean() && !activity.isFinishing() && !activity.isDestroyed()
                    && !activity.getSupportFragmentManager().isStateSaved();
        }
        private void warn(String message, Runnable confirmed) {
            if (!active()) return;
            dialog = new MaterialAlertDialogBuilder(activity).setTitle(R.string.legacy_push_unpaired_title)
                    .setMessage(message + "\n\n" + activity.getString(R.string.legacy_push_identity_warning))
                    .setPositiveButton(R.string.legacy_push_send, (d, w) -> {
                        if (!active()) return;
                        closed = true;
                        confirmed.run();
                    }).setNegativeButton(android.R.string.cancel, (d, w) -> cancel())
                    .setOnCancelListener(d -> cancel()).show();
        }
        private void cancel() {
            if (closed) return;
            closed = true;
            canceled.run();
        }
        @Override public void close() {
            closed = true;
            if (dialog != null) dialog.dismiss();
        }
    }

    public static Device snapshot(Device device) {
        Device copy = new Device();
        copy.setUuid(device.getUuid()); copy.setName(device.getName());
        copy.setIp(device.getIp()); copy.setType(device.getType());
        return copy;
    }

    private static String label(Device target) { return target.getName().isEmpty() ? target.getUuid() : target.getName(); }
}
