package com.fongmi.android.tv.ui.dialog;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.text.TextUtils;
import android.view.View;
import android.util.TypedValue;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.player.danmaku.DanmakuFonts;
import com.fongmi.android.tv.utils.FileChooser;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.Task;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.List;
import java.util.concurrent.Future;

final class DanmakuFontSelector {

    private static final String[] MIME_TYPES = {"font/*", "font/ttf", "font/otf", "application/x-font-ttf", "application/x-font-opentype", "application/octet-stream"};

    @Nullable private final Fragment fragment;
    @Nullable private final ActivityResultLauncher<Intent> launcher;
    private final Listener listener;

    @Nullable private ChipGroup group;
    @Nullable private List<DanmakuFonts.Entry> entries;
    @Nullable private Runnable onRenderedListener;
    private String selectedKey = "";
    private boolean loading;
    private boolean progressVisible;
    private boolean released;
    private long generation;
    @Nullable private Future<?> operation;
    @Nullable private DanmakuFonts.ImportCancellation importCancellation;
    @Nullable private AlertDialog progressDialog;

    DanmakuFontSelector(@Nullable Fragment fragment, @NonNull Listener listener) {
        this.fragment = fragment;
        this.listener = listener;
        this.launcher = fragment == null ? null : fragment.registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            if (result.getResultCode() != Activity.RESULT_OK || result.getData() == null || result.getData().getData() == null) return;
            importFont(result.getData().getData());
        });
    }

    void bind(@NonNull ChipGroup group, @Nullable String selectedKey) {
        cancelOperation();
        this.group = group;
        this.released = false;
        this.selectedKey = selectedKey == null ? "" : selectedKey;
        render();
        loadFonts();
    }

    void release() {
        released = true;
        cancelOperation();
        group = null;
        entries = null;
        onRenderedListener = null;
        dismissProgress();
    }

    void setOnRenderedListener(@Nullable Runnable onRenderedListener) {
        this.onRenderedListener = onRenderedListener;
    }

    private void loadFonts() {
        if (entries != null || loading) return;
        loading = true;
        long token = generation;
        if (fragment == null) {
            onLoaded(DanmakuFonts.listEntries());
            return;
        }
        operation = Task.submit(() -> {
            try {
                List<DanmakuFonts.Entry> loaded = DanmakuFonts.listEntries();
                App.post(() -> { if (token == generation) onLoaded(loaded); });
            } catch (RuntimeException error) {
                App.post(() -> { if (token == generation) onLoadFailed(error); });
            }
        });
    }

    private void onLoaded(List<DanmakuFonts.Entry> loaded) {
        loading = false;
        if (released || group == null || (fragment != null && !fragment.isAdded())) return;
        entries = List.copyOf(loaded);
        if (!TextUtils.isEmpty(selectedKey) && !containsKey(entries, selectedKey)) {
            selectedKey = "";
        }
        render();
    }

    private void onLoadFailed(RuntimeException error) {
        loading = false;
        if (released || group == null || (fragment != null && !fragment.isAdded())) return;
        render();
        Notify.show(Notify.getError(R.string.danmaku_font_load_failed, error));
    }

    private void render() {
        ChipGroup target = this.group;
        if (released || target == null || (fragment != null && !fragment.isAdded())) return;
        boolean restoreFocus = target.hasFocus();
        Context context = target.getContext();
        target.removeAllViews();
        View selectedView = addFontChip(target, context, "", context.getString(R.string.danmaku_font_default), Typeface.DEFAULT);
        List<DanmakuFonts.Entry> list = entries == null ? List.of() : entries;
        for (DanmakuFonts.Entry entry : list) {
            String label = entry.sourceLabel().isEmpty() ? entry.displayName() : entry.displayName() + " (" + entry.sourceLabel() + ")";
            View view = addFontChip(target, context, entry.storageKey(), label, entry.typeface());
            if (entry.storageKey().equals(selectedKey)) selectedView = view;
        }
        addImportChip(target, context);
        if (onRenderedListener != null) onRenderedListener.run();
        if (restoreFocus && selectedView != null) selectedView.requestFocus();
    }

    private TextView addFontChip(ChipGroup target, Context context, String key, String label, @Nullable Typeface typeface) {
        com.google.android.material.chip.Chip chip = createChip(context, label);
        // Keep selector labels readable even when the selected file lacks glyphs in the UI locale.
        boolean isSelected = key.equals(selectedKey);
        chip.setSelected(isSelected);
        chip.setOnClickListener(view -> {
            selectedKey = key;
            render();
            listener.onFontSelected(key);
        });
        target.addView(chip);
        return chip;
    }

    private void addImportChip(ChipGroup target, Context context) {
        com.google.android.material.chip.Chip chip = createChip(context, context.getString(R.string.danmaku_font_import));
        chip.setEnabled(!loading);
        chip.setFocusable(!loading);
        chip.setFocusableInTouchMode(!loading);
        chip.setOnClickListener(view -> {
            if (launcher == null || loading) return;
            FileChooser.from(launcher).show(MIME_TYPES);
        });
        target.addView(chip);
    }

    private com.google.android.material.chip.Chip createChip(Context context, String label) {
        com.google.android.material.chip.Chip chip = new com.google.android.material.chip.Chip(context);
        chip.setId(View.generateViewId());
        chip.setEnsureMinTouchTargetSize(false);
        chip.setChipMinHeight(ResUtil.dp2px(48));
        chip.setChipCornerRadius(ResUtil.dp2px(6));
        chip.setChipStrokeWidth(ResUtil.dp2px(1));
        chip.setChipBackgroundColor(new android.content.res.ColorStateList(new int[][]{new int[]{android.R.attr.state_focused}, new int[]{android.R.attr.state_selected}, new int[]{}}, new int[]{0xB35955A5, 0xA83A7088, 0x2EFFFFFF}));
        chip.setChipStrokeColor(new android.content.res.ColorStateList(new int[][]{new int[]{android.R.attr.state_focused}, new int[]{android.R.attr.state_selected}, new int[]{}}, new int[]{0xE6C7C2FF, 0xCC73DDF7, 0x24FFFFFF}));
        chip.setTextColor(0xfff5f8ff);
        chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        chip.setFocusable(true);
        chip.setFocusableInTouchMode(true);
        chip.setText(label);
        return chip;
    }

    private void importFont(Uri uri) {
        if (released || fragment == null || !fragment.isAdded() || loading) return;
        Context appContext = fragment.requireContext().getApplicationContext();
        loading = true;
        render();
        progressVisible = true;
        long token = ++generation;
        DanmakuFonts.ImportCancellation cancellation = new DanmakuFonts.ImportCancellation();
        importCancellation = cancellation;
        progressDialog = new MaterialAlertDialogBuilder(fragment.requireContext()).setMessage(R.string.danmaku_font_import).create();
        progressDialog.setOnCancelListener(dialog -> { cancelOperation(); if (!released) render(); });
        progressDialog.show();
        operation = Task.submit(() -> {
            try {
                DanmakuFonts.Entry imported = DanmakuFonts.importFromUri(appContext, uri, cancellation);
                App.post(() -> { if (token == generation) onImported(imported); });
            } catch (Exception error) {
                App.post(() -> { if (token == generation) onImportFailed(error); });
            }
        });
    }

    private void onImported(DanmakuFonts.Entry imported) {
        loading = false;
        dismissProgress();
        if (released || group == null || (fragment != null && !fragment.isAdded())) return;
        Notify.show(ResUtil.getString(R.string.danmaku_font_imported, imported.displayName()));
        selectedKey = imported.storageKey();
        entries = null;
        render();
        loadFonts();
        listener.onFontSelected(selectedKey);
    }

    private void onImportFailed(Exception error) {
        loading = false;
        dismissProgress();
        if (released || group == null || (fragment != null && !fragment.isAdded())) return;
        render();
        Notify.show(Notify.getError(R.string.danmaku_font_import_failed, error));
    }

    private void dismissProgress() {
        if (!progressVisible) return;
        progressVisible = false;
        if (progressDialog != null) progressDialog.dismiss();
        progressDialog = null;
    }

    private void cancelOperation() {
        generation++;
        if (operation != null) operation.cancel(true);
        operation = null;
        if (importCancellation != null) importCancellation.cancel();
        importCancellation = null;
        loading = false;
        dismissProgress();
    }

    private static boolean containsKey(List<DanmakuFonts.Entry> entries, String key) {
        for (DanmakuFonts.Entry entry : entries) if (entry.storageKey().equals(key)) return true;
        return false;
    }

    interface Listener {
        void onFontSelected(@NonNull String fontKey);
    }
}
