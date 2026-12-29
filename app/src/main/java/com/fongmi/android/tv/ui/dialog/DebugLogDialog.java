package com.fongmi.android.tv.ui.dialog;

import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import androidx.annotation.NonNull;
import androidx.appcompat.widget.LinearLayoutCompat;
import androidx.appcompat.widget.SwitchCompat;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.fragment.app.FragmentManager;
import androidx.lifecycle.Lifecycle;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.DialogDebugLogBinding;
import com.fongmi.android.tv.player.DiagnosticControls;
import com.fongmi.android.tv.server.Server;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.theme.ThemeController;
import com.fongmi.android.tv.theme.ThemeTokens;
import com.fongmi.android.tv.theme.WebHtvAlertDialogBuilder;
import com.fongmi.android.tv.ui.debug.DebugLogAdapter;
import com.fongmi.android.tv.ui.debug.DebugLogEntry;
import com.fongmi.android.tv.ui.debug.DebugLogExporter;
import com.fongmi.android.tv.ui.debug.DebugLogFloatingController;
import com.fongmi.android.tv.ui.debug.DebugLogParser;
import com.fongmi.android.tv.ui.debug.DebugLogShareAccess;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.QRCode;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.Task;
import com.github.catvod.crawler.DebugLogStore;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.crawler.diagnostics.DiagnosticCapture;
import com.github.catvod.crawler.diagnostics.DiagnosticCategories;
import com.github.catvod.crawler.diagnostics.DiagnosticLogBuffer;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textview.MaterialTextView;
import com.google.gson.JsonObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

public final class DebugLogDialog extends BaseAlertDialog {

    private static final String TAG = "DebugLogDialog";
    private static final long POLL_INTERVAL_MS = 1200L;
    private static final int MAX_UI_ENTRIES = 2500;
    private static final int MAX_UI_CHARS = 512 * 1024;

    private DialogDebugLogBinding binding;
    private Runnable onChange;
    private DebugLogAdapter adapter;
    private LinearLayoutManager layoutManager;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<DebugLogEntry> allEntries = new ArrayList<>();
    private final List<DebugLogEntry> filteredEntries = new ArrayList<>();
    private final List<SwitchCompat> categorySwitches = new ArrayList<>();

    private DebugLogParser.FilterTab activeFilter = DebugLogParser.FilterTab.ALL;
    private String searchQuery = "";
    private boolean paused;
    private boolean showRaw = true;
    private boolean stickToBottom = true;
    private boolean ignoreSwitchCallback;
    private boolean exportBusy;
    private boolean initialFocusApplied;
    private int allEntriesChars;
    private long exportToken;
    private long lastSeq = -1;
    private String lastRunId = "";
    private long lastGeneration = -1;
    private JsonObject lastHealth;
    private String lanUrl = "";
    private String localUrl = "";
    private String txtLanUrl = "";
    private String lastQrUrl = "";

    private final Runnable pollRunnable = new Runnable() {
        @Override
        public void run() {
            if (!isAdded() || binding == null) return;
            if (!paused) refreshLogs(false);
            refreshControlsStatus();
            if (binding.pageExport.getVisibility() == View.VISIBLE) refreshLanInfo();
            handler.postDelayed(this, POLL_INTERVAL_MS);
        }
    };

    public static void show(Fragment fragment) {
        show(fragment, null);
    }

    public static void show(Fragment fragment, Runnable onChange) {
        showInternal(fragment.getChildFragmentManager(), onChange);
    }

    public static void show(FragmentActivity activity) {
        Server.get().start();
        String localUrl = Server.get().getAddress("/debug/logs");
        String lanUrl = Server.get().getAddress(false) + "/debug/logs";
        String xbpqUrl = Server.get().getAddress("/proxy?do=log");
        SpiderDebug.log("debug", "logs service ready url=%s lan=%s xbpq=%s", localUrl, lanUrl, xbpqUrl);
        String message = activity.getString(R.string.debug_log_dialog_message, lanUrl, localUrl, xbpqUrl);
        MaterialTextView content = new MaterialTextView(activity);
        content.setText(message);
        // 说明文字是次要前景：跟随调色板的 onSurfaceVariant。原先硬编码 #5F6368，
        // 而承载它的 shape_shell_proxy_dialog 面板是 ?attr/colorSurfaceContainerHigh
        // （日间浅色、夜间深色），于是夜间变成深底深字（实测 2.23:1）。
        content.setTextColor(ThemeController.current().colorOnSurfaceVariant());
        content.setTextSize(14);
        content.setLineSpacing(ResUtil.dp2px(2), 1f);
        android.widget.LinearLayout panel = new android.widget.LinearLayout(activity); panel.setOrientation(android.widget.LinearLayout.VERTICAL);
        panel.addView(content);
        for (com.github.catvod.crawler.diagnostics.DiagnosticCategories.Category category : com.github.catvod.crawler.diagnostics.DiagnosticCategories.Category.values()) {
            androidx.appcompat.widget.SwitchCompat toggle = new androidx.appcompat.widget.SwitchCompat(activity);
            toggle.setText(category.title);
            // 开关标签是主要前景：跟随调色板的 onSurface（原先硬编码 #202124，夜间仅 1.19:1）。
            toggle.setTextColor(ThemeController.current().colorOnSurface());
            toggle.setPadding(0, ResUtil.dp2px(8), 0, ResUtil.dp2px(8));
            toggle.setFocusable(true);
            toggle.setChecked(com.github.catvod.crawler.diagnostics.DiagnosticCategories.accepts(com.github.catvod.crawler.DebugLogStore.categories(), category));
            toggle.setOnCheckedChangeListener((button, checked) -> com.github.catvod.crawler.DebugLogStore.setCategory(category, checked));
            panel.addView(toggle);
        }
        MaterialTextView captureNote = new MaterialTextView(activity);
        captureNote.setText("标准日志按容量轮转；深度统计只保留数值，不保存画面或声音。");
        captureNote.setTextSize(14); panel.addView(captureNote);
        android.widget.Button mark = new android.widget.Button(activity); mark.setText("标记此刻故障"); mark.setFocusable(true); panel.addView(mark);
        mark.setOnClickListener(v -> new WebHtvAlertDialogBuilder(activity).setTitle("选择当前现象")
                .setItems(com.fongmi.android.tv.player.DiagnosticControls.SYMPTOMS, (d, which) -> {
                    try { com.fongmi.android.tv.player.DiagnosticControls.mark(com.fongmi.android.tv.player.DiagnosticControls.SYMPTOMS[which]); Notify.show("已标记，继续记录后 15 秒"); }
                    catch (RuntimeException error) { Notify.show(error.getMessage()); }
                }).show());
        android.widget.Button depth = new android.widget.Button(activity); depth.setText("深度统计 60 秒"); depth.setFocusable(true); panel.addView(depth);
        depth.setOnClickListener(v -> new WebHtvAlertDialogBuilder(activity).setTitle("限时深度统计")
                .setMessage("对当前播放做少量低分辨率画面和 PCM 数值统计，不保存图像或声音。到期、切换播放或关闭诊断自动停止。")
                .setNegativeButton("取消", null).setPositiveButton("开启 60 秒", (d, which) -> {
                    try { com.fongmi.android.tv.player.DiagnosticControls.startDepth(60); Notify.show("限时统计已开启"); }
                    catch (RuntimeException error) { Notify.show(error.getMessage()); }
                }).show());
        android.widget.Button stop = new android.widget.Button(activity); stop.setText("停止深度统计"); stop.setFocusable(true); panel.addView(stop);
        stop.setOnClickListener(v -> { com.github.catvod.crawler.diagnostics.DiagnosticCapture.stop("user-stopped"); Notify.show("深度统计已停止"); });
        android.widget.ScrollView scroll = new android.widget.ScrollView(activity); scroll.addView(panel);
        // 面板内容随“显示大小/字体大小”放大后，窗口若按内容撑高就会超出屏幕：底部按钮栏被裁到屏幕外，
        // 同时 ScrollView 恰好等于内容高度，也就滚不动。这里给对话框一个不超过屏幕的高度，
        // 面板拿到剩余空间后自行滚动，按钮栏始终停在窗口底部可见位置。
        int screenHeight = ResUtil.getScreenHeight(activity);
        // 与 LightDialog 的窗口宽度算法保持一致（竖屏 0.9、横屏 0.52、上限 560dp），
        // 减掉三按钮栏那 18dp 横向内边距，测量结果才是真实换行后的高度。
        float widthFactor = ResUtil.isLand(activity) ? 0.52f : 0.9f;
        int contentWidth = Math.max(0, Math.min(Math.round(ResUtil.getScreenWidth(activity) * widthFactor), ResUtil.dp2px(560)) - ResUtil.dp2px(18) * 2);
        panel.measure(android.view.View.MeasureSpec.makeMeasureSpec(contentWidth, android.view.View.MeasureSpec.AT_MOST), android.view.View.MeasureSpec.makeMeasureSpec(0, android.view.View.MeasureSpec.UNSPECIFIED));
        // 标题、内边距与按钮栏大致占 160dp（已含大字号下的膨胀余量）；内容本身比这更矮时收窄窗口，避免小屏也撑满。
        int dialogHeight = Math.min(panel.getMeasuredHeight() + ResUtil.dp2px(160), Math.round(screenHeight * 0.82f));
        android.app.Dialog dialog = LightDialog.create(activity, activity.getString(R.string.setting_debug_log), scroll, activity.getString(R.string.debug_log_open_browser), v -> open(activity, localUrl), activity.getString(R.string.dialog_negative), null, activity.getString(R.string.debug_log_copy_url), v -> copy(activity, lanUrl), dialogHeight);
        dialog.show();
    }

    public static void show(FragmentActivity activity, Runnable onChange) {
        showInternal(activity.getSupportFragmentManager(), onChange);
    }

    private static void showInternal(FragmentManager manager, Runnable onChange) {
        if (manager == null || manager.isStateSaved()) return;
        if (manager.findFragmentByTag(TAG) != null) return;
        DebugLogDialog dialog = new DebugLogDialog();
        dialog.onChange = onChange;
        dialog.show(manager, TAG);
    }

    private static void open(FragmentActivity activity, String url) {
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException e) {
            Notify.show(R.string.debug_log_no_browser);
        }
    }

    private static void copy(FragmentActivity activity, String url) {
        ClipboardManager manager = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
        if (manager == null) return;
        manager.setPrimaryClip(ClipData.newPlainText(activity.getString(R.string.setting_debug_log), url));
        Notify.show(R.string.debug_log_url_copied);
    }

    public static String summary(Context context) {
        if (!Setting.isDebugLog()) return context.getString(R.string.debug_log_state_off);
        long diskBytes = DebugLogStore.bytes();
        if (diskBytes > 0) {
            return context.getString(R.string.debug_log_summary_kb, Math.max(1L, (diskBytes + 1023L) / 1024L));
        }
        int lines = DebugLogStore.size();
        if (lines > 0) return context.getString(R.string.debug_log_summary_lines, lines);
        return context.getString(R.string.debug_log_state_recording);
    }

    @Override
    protected ViewBinding getBinding() {
        return binding = DialogDebugLogBinding.inflate(getLayoutInflater());
    }

    @Override
    protected MaterialAlertDialogBuilder getBuilder() {
        return builder().setView(getBinding().getRoot());
    }

    @Override
    public void onStart() {
        super.onStart();
        if (getDialog() != null) {
            Window window = getDialog().getWindow();
            if (window != null) {
                window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                window.getDecorView().setPadding(0, 0, 0, 0);
                window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);
                WindowManager.LayoutParams params = window.getAttributes();
                int screenWidth = ResUtil.getScreenWidth(requireContext());
                int screenHeight = ResUtil.getScreenHeight(requireContext());
                int maxWidth = ResUtil.dp2px(1100);
                int targetWidth = (int) (screenWidth * (ResUtil.isLand(requireContext()) ? 0.94f : 0.98f));
                params.width = Math.min(targetWidth, maxWidth);
                params.height = (int) (screenHeight * 0.90f);
                window.setAttributes(params);
                window.setLayout(params.width, params.height);
                ViewGroup.LayoutParams rootParams = binding.root.getLayoutParams();
                rootParams.height = params.height;
                binding.root.setLayoutParams(rootParams);
            }
        }
        if (!initialFocusApplied) {
            initialFocusApplied = true;
            binding.tabLogs.requestFocus();
        }
        if (!paused) refreshLogs(allEntries.isEmpty());
        refreshControlsStatus();
        refreshLanInfo();
        DebugLogFloatingController.get().onDialogShown();
        handler.removeCallbacks(pollRunnable);
        handler.postDelayed(pollRunnable, POLL_INTERVAL_MS);
    }

    @Override
    public void onStop() {
        handler.removeCallbacks(pollRunnable);
        super.onStop();
    }

    @Override
    public void onDismiss(@NonNull DialogInterface dialog) {
        handler.removeCallbacks(pollRunnable);
        if (onChange != null) onChange.run();
        DebugLogFloatingController.get().onDialogDismissed(getActivity());
        super.onDismiss(dialog);
    }

    @Override
    protected void initView() {
        layoutManager = new LinearLayoutManager(requireContext());
        adapter = new DebugLogAdapter(this::showEntryDetail);
        binding.logList.setLayoutManager(layoutManager);
        binding.logList.setAdapter(adapter);
        binding.logList.setItemAnimator(null);
        binding.logList.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                int lastVisible = layoutManager.findLastVisibleItemPosition();
                stickToBottom = adapter.getItemCount() == 0 || lastVisible >= adapter.getItemCount() - 3;
            }
        });
        buildCategorySwitches();
        binding.tabGroup.check(R.id.tabLogs);
        binding.filterGroup.check(R.id.chipAll);
        showTab(R.id.tabLogs);
        updateModeButtons();
        syncCaptureSwitch();
    }

    @Override
    protected void initEvent() {
        binding.btnMinimize.setOnClickListener(v -> {
            FragmentActivity host = getActivity();
            DebugLogFloatingController.get().minimizeFromDialog(host);
            Notify.show(R.string.debug_log_minimized_hint);
            dismiss();
        });
        binding.tabGroup.addOnButtonCheckedListener((group, checkedId, checked) -> {
            if (!checked) return;
            showTab(checkedId);
        });
        binding.filterGroup.addOnButtonCheckedListener((group, checkedId, checked) -> {
            if (!checked) return;
            activeFilter = filterForChip(checkedId);
            applyFilter(false);
        });
        binding.searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override
            public void afterTextChanged(Editable s) {
                searchQuery = s == null ? "" : s.toString();
                binding.btnClearSearch.setVisibility(TextUtils.isEmpty(searchQuery) ? View.GONE : View.VISIBLE);
                applyFilter(false);
            }
        });
        binding.btnClearSearch.setOnClickListener(v -> binding.searchInput.setText(""));
        binding.btnPause.setOnClickListener(v -> {
            paused = !paused;
            updateModeButtons();
            if (!paused) {
                stickToBottom = true;
                refreshLogs(false);
            }
        });
        binding.btnRawMode.setOnClickListener(v -> {
            showRaw = !showRaw;
            updateModeButtons();
            adapter.setShowRaw(showRaw);
        });
        binding.btnBottom.setOnClickListener(v -> {
            stickToBottom = true;
            scrollToBottom();
        });
        binding.btnEmptyAction.setOnClickListener(v -> {
            if (!Setting.isDebugLog()) {
                enableCapture();
            } else {
                resetFilters();
            }
        });

        binding.switchCapture.setOnCheckedChangeListener((button, checked) -> {
            if (ignoreSwitchCallback) return;
            if (checked) {
                enableCapture();
            } else if (DebugLogStore.size() > 0 || DebugLogStore.bytes() > 0) {
                syncCaptureSwitch();
                confirmDisableCapture();
            } else {
                disableCapture();
            }
        });
        binding.switchVerbose.setOnCheckedChangeListener((button, checked) -> {
            if (ignoreSwitchCallback) return;
            DebugLogStore.setVerbose(checked);
            refreshControlsStatus();
        });
        binding.btnMark.setOnClickListener(v -> showMarkIncidentDialog());
        binding.btnDeepStart.setOnClickListener(v -> showDeepProbeConfirmDialog());
        binding.btnDeepStop.setOnClickListener(v -> {
            DiagnosticCapture.stop("user-stopped");
            Notify.show("深度统计已停止");
            refreshControlsStatus();
        });
        binding.btnFelStart.setOnClickListener(v -> showFelProbeConfirmDialog());
        binding.btnFelStop.setOnClickListener(v -> {
            DiagnosticControls.stopFelBindProbe();
            Notify.show("已请求取消 FEL 对照");
            refreshControlsStatus();
        });

        binding.btnShareTxt.setOnClickListener(v -> runExport(false, false));
        binding.btnShareZip.setOnClickListener(v -> runExport(true, false));
        binding.btnSaveLocal.setOnClickListener(v -> runExport(false, true));
        binding.btnCopyLogs.setOnClickListener(v -> copyVisibleLogs());
        binding.switchLanShare.setOnCheckedChangeListener((button, checked) -> {
            if (ignoreSwitchCallback) return;
            if (checked) {
                DebugLogShareAccess.enable();
                Notify.show("局域网日志访问已开启 15 分钟");
            } else {
                DebugLogShareAccess.disable();
                Notify.show("局域网日志访问已关闭");
            }
            lastQrUrl = "";
            refreshLanInfo();
        });
        binding.switchLanOpen.setOnCheckedChangeListener((button, checked) -> {
            if (ignoreSwitchCallback) return;
            Setting.putLogOpenAccess(checked);
            Notify.show(checked ? R.string.debug_log_lan_open_on : R.string.debug_log_lan_open_off);
            lastQrUrl = "";
            refreshLanInfo();
        });
        binding.btnCopyLan.setOnClickListener(v -> copyLanUrl(lanUrl));
        binding.btnCopyTxtUrl.setOnClickListener(v -> copyLanUrl(txtLanUrl));
        binding.btnOpenBrowser.setOnClickListener(v -> openBrowser(localUrl));

        binding.btnFooterMark.setOnClickListener(v -> showMarkIncidentDialog());
        binding.btnFooterExport.setOnClickListener(v -> {
            if (binding.pageExport.getVisibility() == View.VISIBLE) {
                runExport(false, false);
            } else {
                binding.tabGroup.check(R.id.tabExport);
            }
        });
        binding.btnFooterClear.setOnClickListener(v -> confirmClearLogs());
        binding.btnFooterClose.setOnClickListener(v -> dismiss());
    }

    private void showTab(int checkedId) {
        binding.pageLogs.setVisibility(checkedId == R.id.tabLogs ? View.VISIBLE : View.GONE);
        binding.pageControls.setVisibility(checkedId == R.id.tabControls ? View.VISIBLE : View.GONE);
        binding.pageExport.setVisibility(checkedId == R.id.tabExport ? View.VISIBLE : View.GONE);
        if (checkedId == R.id.tabControls) refreshControlsStatus();
        if (checkedId == R.id.tabExport) refreshLanInfo();
    }

    private void buildCategorySwitches() {
        binding.categoryContainer.removeAllViews();
        categorySwitches.clear();
        DiagnosticCategories.Category[] categories = DiagnosticCategories.Category.values();
        int mask = DebugLogStore.categories();
        for (int i = 0; i < categories.length; i += 2) {
            LinearLayoutCompat row = new LinearLayoutCompat(requireContext());
            row.setOrientation(LinearLayoutCompat.HORIZONTAL);
            LinearLayoutCompat.LayoutParams rowParams = new LinearLayoutCompat.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) rowParams.topMargin = ResUtil.dp2px(4);
            row.setLayoutParams(rowParams);
            row.addView(createCategorySwitch(categories[i], mask, false));
            if (i + 1 < categories.length) {
                row.addView(createCategorySwitch(categories[i + 1], mask, true));
            } else {
                View spacer = new View(requireContext());
                spacer.setLayoutParams(new LinearLayoutCompat.LayoutParams(0, 1, 1f));
                row.addView(spacer);
            }
            binding.categoryContainer.addView(row);
        }
    }

    private SwitchCompat createCategorySwitch(DiagnosticCategories.Category category, int mask, boolean endMargin) {
        SwitchCompat toggle = new SwitchCompat(requireContext());
        toggle.setText(category.title);
        toggle.setTextColor(ThemeController.current().colorOnSurface());
        toggle.setTextSize(13);
        toggle.setFocusable(true);
        toggle.setPadding(ResUtil.dp2px(4), ResUtil.dp2px(4), ResUtil.dp2px(4), ResUtil.dp2px(4));
        toggle.setChecked(DiagnosticCategories.accepts(mask, category));
        toggle.setOnCheckedChangeListener((button, checked) -> {
            DebugLogStore.setCategory(category, checked);
            refreshControlsStatus();
        });
        LinearLayoutCompat.LayoutParams params = new LinearLayoutCompat.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (endMargin) params.setMarginStart(ResUtil.dp2px(12));
        toggle.setLayoutParams(params);
        categorySwitches.add(toggle);
        return toggle;
    }

    private void syncCaptureSwitch() {
        ignoreSwitchCallback = true;
        binding.switchCapture.setChecked(Setting.isDebugLog());
        binding.switchVerbose.setEnabled(Setting.isDebugLog());
        binding.switchVerbose.setChecked(DebugLogStore.isVerbose());
        ignoreSwitchCallback = false;
    }

    private void enableCapture() {
        Setting.putDebugLog(true);
        syncCaptureSwitch();
        if (onChange != null) onChange.run();
        refreshLogs(true);
        refreshControlsStatus();
        refreshLanInfo();
    }

    private void disableCapture() {
        exportToken++;
        DebugLogShareAccess.disable();
        Setting.putDebugLog(false);
        syncCaptureSwitch();
        if (onChange != null) onChange.run();
        refreshLogs(true);
        refreshControlsStatus();
        refreshLanInfo();
    }

    private void confirmDisableCapture() {
        new WebHtvAlertDialogBuilder(requireActivity())
                .setTitle(R.string.debug_log_disable_confirm_title)
                .setMessage(R.string.debug_log_disable_confirm_message)
                .setNegativeButton(R.string.dialog_negative, null)
                .setPositiveButton(R.string.debug_log_disable_confirm_ok, (d, which) -> disableCapture())
                .show();
    }

    private void confirmClearLogs() {
        new WebHtvAlertDialogBuilder(requireActivity())
                .setTitle(R.string.debug_log_clear_confirm_title)
                .setMessage(R.string.debug_log_clear_confirm_message)
                .setNegativeButton(R.string.dialog_negative, null)
                .setPositiveButton(R.string.debug_log_footer_clear, (d, which) -> {
                    exportToken++;
                    DebugLogStore.clear();
                    if (DebugLogStore.isEnabled()) Setting.logDebugEnvironment("clear");
                    Notify.show(R.string.debug_log_cleared);
                    if (onChange != null) onChange.run();
                    refreshLogs(true);
                    refreshControlsStatus();
                })
                .show();
    }

    private void refreshLogs(boolean forceFull) {
        if (!isAdded() || binding == null) return;
        boolean enabled = Setting.isDebugLog();
        if (!enabled) {
            allEntries.clear();
            allEntriesChars = 0;
            filteredEntries.clear();
            lastSeq = -1;
            lastRunId = "";
            lastGeneration = -1;
            lastHealth = null;
            adapter.submit(filteredEntries, showRaw);
            updateErrorChipCount();
            updateHeaderStatus();
            updateEmptyState();
            return;
        }
        DiagnosticLogBuffer.Snapshot snapshot = DebugLogStore.incremental(
                forceFull ? -1 : lastSeq,
                forceFull ? "" : lastRunId,
                forceFull ? -1 : lastGeneration);
        if (snapshot == null) {
            allEntries.clear();
            allEntriesChars = 0;
            filteredEntries.clear();
            lastHealth = DebugLogStore.health();
            adapter.submit(filteredEntries, showRaw);
            updateErrorChipCount();
            updateHeaderStatus();
            updateEmptyState();
            return;
        }
        boolean changed = false;
        if (forceFull || snapshot.reset() || snapshot.gap()) {
            allEntries.clear();
            allEntriesChars = 0;
            appendParsedEntries(DebugLogParser.parseLines(snapshot.lines(), MAX_UI_ENTRIES, MAX_UI_CHARS));
            trimUiEntries();
            changed = true;
        } else if (!snapshot.lines().isEmpty()) {
            appendParsedEntries(DebugLogParser.parseLines(snapshot.lines(), MAX_UI_ENTRIES, MAX_UI_CHARS));
            trimUiEntries();
            changed = true;
        }
        lastSeq = snapshot.newestSeq();
        lastRunId = snapshot.runId();
        lastGeneration = snapshot.generation();
        lastHealth = snapshot.health();
        if (changed || forceFull) {
            applyFilter(stickToBottom);
        } else {
            updateHeaderStatus();
        }
    }

    private void appendParsedEntries(List<DebugLogEntry> parsed) {
        for (DebugLogEntry entry : parsed) {
            allEntries.add(entry);
            allEntriesChars += entry.approxChars();
        }
    }

    private void trimUiEntries() {
        int drop = 0;
        while (allEntries.size() - drop > MAX_UI_ENTRIES || (allEntriesChars > MAX_UI_CHARS && allEntries.size() - drop > 1)) {
            allEntriesChars -= allEntries.get(drop).approxChars();
            drop++;
        }
        if (drop > 0) allEntries.subList(0, drop).clear();
    }

    private void applyFilter(boolean autoScroll) {
        long anchorId = RecyclerView.NO_ID;
        int anchorOffset = 0;
        if (!autoScroll && layoutManager != null && !filteredEntries.isEmpty()) {
            int firstPos = layoutManager.findFirstVisibleItemPosition();
            if (firstPos >= 0 && firstPos < filteredEntries.size()) {
                anchorId = filteredEntries.get(firstPos).id;
                View firstView = layoutManager.findViewByPosition(firstPos);
                if (firstView != null) anchorOffset = firstView.getTop();
            }
        }
        filteredEntries.clear();
        filteredEntries.addAll(DebugLogParser.filter(allEntries, activeFilter, searchQuery));
        adapter.submit(filteredEntries, showRaw);
        updateErrorChipCount();
        updateHeaderStatus();
        updateEmptyState();
        if (autoScroll && !paused && binding.pageLogs.getVisibility() == View.VISIBLE) {
            scrollToBottom();
        } else if (anchorId != RecyclerView.NO_ID && layoutManager != null) {
            for (int i = 0; i < filteredEntries.size(); i++) {
                if (filteredEntries.get(i).id == anchorId) {
                    layoutManager.scrollToPositionWithOffset(i, anchorOffset);
                    break;
                }
            }
        }
    }

    private void scrollToBottom() {
        int count = adapter.getItemCount();
        if (count > 0) binding.logList.scrollToPosition(count - 1);
    }

    private void resetFilters() {
        searchQuery = "";
        binding.searchInput.setText("");
        activeFilter = DebugLogParser.FilterTab.ALL;
        binding.filterGroup.check(R.id.chipAll);
        applyFilter(true);
    }

    private void updateErrorChipCount() {
        int errors = DebugLogParser.countErrors(allEntries);
        binding.chipError.setText(errors > 0
                ? getString(R.string.debug_log_filter_error_count, errors)
                : getString(R.string.debug_log_filter_error));
    }

    private void updateModeButtons() {
        binding.btnPause.setText(paused ? R.string.debug_log_resume : R.string.debug_log_pause);
        binding.btnRawMode.setText(showRaw ? R.string.debug_log_mode_raw : R.string.debug_log_mode_simple);
    }

    private void updateHeaderStatus() {
        boolean enabled = Setting.isDebugLog();
        ThemeTokens tokens = ThemeController.current();
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setCornerRadius(ResUtil.dp2px(10));
        if (enabled) {
            badgeBg.setColor(tokens.colorSuccessContainer());
            binding.recordingBadge.setText(R.string.debug_log_state_recording);
            binding.recordingBadge.setTextColor(tokens.colorOnSuccessContainer());
        } else {
            badgeBg.setColor(tokens.colorSurfaceContainerHighest());
            binding.recordingBadge.setText(R.string.debug_log_state_off);
            binding.recordingBadge.setTextColor(tokens.colorOnSurfaceVariant());
        }
        binding.recordingBadge.setBackground(badgeBg);

        if (!enabled) {
            binding.headerStatus.setText(R.string.debug_log_state_off);
            return;
        }
        boolean partial = lastHealth != null && lastHealth.has("completeness")
                && "partial".equals(lastHealth.get("completeness").getAsString());
        long diskBytes = lastHealth != null && lastHealth.has("diskBytes")
                ? lastHealth.get("diskBytes").getAsLong() : DebugLogStore.bytes();
        long kb = diskBytes <= 0 ? 0 : Math.max(1L, (diskBytes + 1023L) / 1024L);
        String stateLabel = getString(partial ? R.string.debug_log_header_partial : R.string.debug_log_state_recording);
        binding.headerStatus.setText(getString(R.string.debug_log_header_status, stateLabel, filteredEntries.size(), allEntries.size(), kb));
    }

    private void updateEmptyState() {
        boolean enabled = Setting.isDebugLog();
        if (!enabled) {
            binding.logList.setVisibility(View.GONE);
            binding.emptyState.setVisibility(View.VISIBLE);
            binding.emptyMessage.setText(R.string.debug_log_empty_disabled);
            binding.btnEmptyAction.setText(R.string.debug_log_enable_now);
            binding.btnEmptyAction.setVisibility(View.VISIBLE);
            return;
        }
        if (filteredEntries.isEmpty()) {
            binding.logList.setVisibility(View.GONE);
            binding.emptyState.setVisibility(View.VISIBLE);
            boolean filtered = activeFilter != DebugLogParser.FilterTab.ALL || !TextUtils.isEmpty(searchQuery);
            binding.emptyMessage.setText(filtered ? R.string.debug_log_empty_filtered : R.string.debug_log_empty_waiting);
            binding.btnEmptyAction.setText(R.string.debug_log_reset_filter);
            binding.btnEmptyAction.setVisibility(filtered ? View.VISIBLE : View.GONE);
            return;
        }
        binding.emptyState.setVisibility(View.GONE);
        binding.logList.setVisibility(View.VISIBLE);
    }

    private void refreshControlsStatus() {
        if (!isAdded() || binding == null) return;
        syncCaptureSwitch();
        boolean enabled = Setting.isDebugLog();
        JsonObject status = DiagnosticControls.status();
        String engine = status.has("engine") ? status.get("engine").getAsString() : "暂无播放";
        long deepMs = status.has("deepRemainingMs") ? status.get("deepRemainingMs").getAsLong() : 0;
        String deepText = deepMs > 0 ? "深度统计剩余 " + ((deepMs + 999) / 1000) + " 秒" : "标准循环记录";
        binding.diagStatusText.setText(engine + " · " + deepText);

        String felState = status.has("felBindProbeState") ? status.get("felBindProbeState").getAsString() : "unavailable";
        boolean felActive = status.has("felBindProbeActive") && status.get("felBindProbeActive").getAsBoolean();
        binding.felStatusText.setText("FEL 绑定对照：" + felLabel(felState));
        binding.btnMark.setEnabled(enabled);
        binding.btnFooterMark.setEnabled(enabled);
        binding.btnDeepStart.setEnabled(enabled && !felActive);
        binding.btnDeepStop.setEnabled(deepMs > 0);
        binding.btnFelStart.setEnabled(enabled && !"unavailable".equals(felState) && !felActive && deepMs <= 0);
        binding.btnFelStop.setEnabled(felActive);

        JsonObject health = lastHealth != null ? lastHealth : DebugLogStore.health();
        if (!enabled || health == null) {
            binding.healthSummaryText.setText(getString(R.string.debug_log_state_off));
        } else {
            long diskKb = health.has("diskBytes") ? Math.max(0L, (health.get("diskBytes").getAsLong() + 1023L) / 1024L) : 0;
            long diskLimitMb = health.has("diskLimitBytes") ? Math.max(1L, health.get("diskLimitBytes").getAsLong() / (1024L * 1024L)) : 16;
            long memKb = health.has("memoryBytes") ? Math.max(0L, (health.get("memoryBytes").getAsLong() + 1023L) / 1024L) : 0;
            long dropped = (health.has("droppedNormal") ? health.get("droppedNormal").getAsLong() : 0)
                    + (health.has("droppedCritical") ? health.get("droppedCritical").getAsLong() : 0);
            long rotated = health.has("rotatedSegments") ? health.get("rotatedSegments").getAsLong() : 0;
            String completeness = health.has("completeness") ? health.get("completeness").getAsString() : "unknown";
            binding.healthSummaryText.setText("内存窗口：" + allEntries.size() + " 条（" + memKb + " KB / 1 MB）\n"
                    + "轮转磁盘：" + diskKb + " KB / " + diskLimitMb + " MB（轮转 " + rotated + " 次）\n"
                    + "丢弃：" + dropped + " 条 · 完整性：" + ("partial".equals(completeness) ? "有轮转或截断" : "当前窗口完整"));
        }
    }

    private void refreshLanInfo() {
        if (!isAdded() || binding == null) return;
        Server.get().start();
        localUrl = Server.get().getAddress("/debug/logs");
        // 免授权模式：局域网地址本身就能用，不需要带令牌；两者任一可用都显示二维码与复制按钮。
        boolean openAccess = Setting.isLogOpenAccess();
        boolean shareEnabled = DebugLogShareAccess.isEnabled();
        boolean lanUsable = openAccess || shareEnabled;
        String token = DebugLogShareAccess.token();
        String baseLanUrl = Server.get().getAddress(false) + "/debug/logs";
        String baseTxtUrl = Server.get().getAddress(false) + "/debug/logs.txt";
        lanUrl = openAccess ? baseLanUrl
                : shareEnabled ? baseLanUrl + "?" + DebugLogShareAccess.QUERY_PARAMETER + "=" + token : "";
        txtLanUrl = openAccess ? baseTxtUrl
                : shareEnabled ? baseTxtUrl + "?" + DebugLogShareAccess.QUERY_PARAMETER + "=" + token : "";
        ignoreSwitchCallback = true;
        binding.switchLanShare.setChecked(shareEnabled);
        binding.switchLanOpen.setChecked(openAccess);
        ignoreSwitchCallback = false;
        long minutes = Math.max(1L, (DebugLogShareAccess.remainingMs() + 59_999L) / 60_000L);
        binding.lanShareStatus.setText(openAccess
                ? getString(R.string.debug_log_lan_open_on)
                : shareEnabled ? getString(R.string.debug_log_lan_share_on, minutes) : getString(R.string.debug_log_lan_share_off));
        // 两个开关都关时只留「本机」地址：以前把 share_off 文案塞进局域网地址行，
        // 和二维码旁的提示叠在一起，看着像同一句话重复了两遍。
        binding.lanQrImage.setVisibility(lanUsable ? View.VISIBLE : View.GONE);
        binding.lanUrlText.setVisibility(lanUsable ? View.VISIBLE : View.GONE);
        binding.lanUrlText.setText(getString(R.string.debug_log_lan_url_label, lanUrl));
        binding.localUrlText.setText(getString(R.string.debug_log_local_url_label, localUrl));
        binding.btnCopyLan.setEnabled(lanUsable);
        binding.btnCopyTxtUrl.setEnabled(lanUsable);
        if (lanUsable && !lanUrl.equals(lastQrUrl)) {
            lastQrUrl = lanUrl;
            Bitmap qr = QRCode.getLightBitmap(lanUrl, 116, 1);
            if (qr != null) binding.lanQrImage.setImageBitmap(qr);
        }
        if (!lanUsable) lastQrUrl = "";
    }

    private void copyLanUrl(String url) {
        if (TextUtils.isEmpty(url)) {
            Notify.show(R.string.debug_log_lan_share_off);
            return;
        }
        copyText(url, getString(R.string.debug_log_url_copied));
    }

    private void showEntryDetail(DebugLogEntry entry) {
        if (!isAdded() || entry == null) return;
        MaterialTextView content = new MaterialTextView(requireContext());
        content.setText(DebugLogParser.formatDetailForDisplay(entry));
        content.setTextColor(ThemeController.current().colorOnSurface());
        content.setTextSize(13);
        content.setLineSpacing(ResUtil.dp2px(2), 1.1f);
        content.setTextIsSelectable(true);
        ScrollView scroll = new ScrollView(requireContext());
        scroll.addView(content);
        scroll.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.min(ResUtil.dp2px(360), (int) (ResUtil.getScreenHeight(requireContext()) * 0.56f))));
        LightDialog.create(requireContext(),
                getString(R.string.debug_log_entry_detail_title),
                scroll,
                getString(R.string.debug_log_copy_entry),
                v -> copyText(entry.raw, getString(R.string.debug_log_entry_copied)),
                getString(R.string.dialog_negative),
                null).show();
    }

    private void showMarkIncidentDialog() {
        if (!isAdded()) return;
        new WebHtvAlertDialogBuilder(requireActivity())
                .setTitle("选择当前故障现象")
                .setItems(DiagnosticControls.SYMPTOMS, (d, which) -> {
                    try {
                        DiagnosticControls.mark(DiagnosticControls.SYMPTOMS[which]);
                        Notify.show("已标记故障，自动保留前 30 秒与后 15 秒日志");
                        if (!paused) refreshLogs(false);
                    } catch (RuntimeException error) {
                        Notify.show(error.getMessage());
                    }
                }).show();
    }

    private void showDeepProbeConfirmDialog() {
        if (!isAdded()) return;
        new WebHtvAlertDialogBuilder(requireActivity())
                .setTitle("限时深度统计")
                .setMessage("对当前播放做少量低分辨率画面和 PCM 数值统计，不保存图像或声音。到期、切换播放或关闭诊断自动停止。")
                .setNegativeButton(R.string.dialog_negative, null)
                .setPositiveButton("开启 60 秒", (d, which) -> {
                    try {
                        DiagnosticControls.startDepth(60);
                        Notify.show("限时统计已开启");
                        refreshControlsStatus();
                    } catch (RuntimeException error) {
                        Notify.show(error.getMessage());
                    }
                }).show();
    }

    private void showFelProbeConfirmDialog() {
        if (!isAdded()) return;
        new WebHtvAlertDialogBuilder(requireActivity())
                .setTitle("FEL 绑定对照")
                .setMessage("暂时暂停当前播放，运行最多 30 秒的 FEL 绑定对照，结束后恢复播放；只记录耗时，不读取画面。")
                .setNegativeButton(R.string.dialog_negative, null)
                .setPositiveButton("开始对照", (d, which) -> {
                    try {
                        DiagnosticControls.startFelBindProbe();
                        Notify.show("已请求 FEL 绑定对照");
                        refreshControlsStatus();
                    } catch (RuntimeException error) {
                        Notify.show(error.getMessage());
                    }
                }).show();
    }

    private void runExport(boolean zip, boolean saveOnly) {
        if (exportBusy || !isAdded()) return;
        if (!Setting.isDebugLog()) {
            Notify.show("请先开启调试日志");
            return;
        }
        Context appContext = requireContext().getApplicationContext();
        final long token = exportToken;
        exportBusy = true;
        setExportButtonsEnabled(false);
        setExportFeedback(getString(R.string.debug_log_export_busy));
        Task.execute(() -> {
            try {
                File exported = zip ? DebugLogExporter.exportZip(appContext) : DebugLogExporter.exportTxt(appContext);
                String mime = zip ? DebugLogExporter.MIME_ZIP : DebugLogExporter.MIME_TXT;
                if (token != exportToken || !Setting.isDebugLog()) {
                    exported.delete();
                    handler.post(() -> finishExport(token, null, null, null, null));
                    return;
                }
                if (saveOnly) {
                    String saved = DebugLogExporter.saveToDownloads(appContext, exported, mime, exported.getName());
                    handler.post(() -> finishExport(token, appContext.getString(R.string.debug_log_saved_to, saved), null, null, null));
                    return;
                }
                Intent share = DebugLogExporter.buildShareIntent(appContext, exported, mime, appContext.getString(R.string.setting_debug_log));
                handler.post(() -> finishExport(token, appContext.getString(R.string.debug_log_saved_to, exported.getName()), share, exported, mime));
            } catch (Exception error) {
                String message = TextUtils.isEmpty(error.getMessage()) ? error.getClass().getSimpleName() : error.getMessage();
                handler.post(() -> finishExport(token, appContext.getString(R.string.debug_log_export_failed, message), null, null, null));
            }
        });
    }

    private void finishExport(long token, String message, Intent shareIntent, File exportedFile, String mimeType) {
        exportBusy = false;
        if (!isAdded() || binding == null) return;
        setExportButtonsEnabled(true);
        if (token != exportToken || !Setting.isDebugLog()) {
            if (exportedFile != null) exportedFile.delete();
            setExportFeedback("");
            return;
        }
        if (TextUtils.isEmpty(message)) return;
        setExportFeedback(message);
        Notify.show(message);
        if (shareIntent != null && getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.STARTED)) {
            try {
                startActivity(shareIntent);
            } catch (ActivityNotFoundException ignored) {
                if (exportedFile != null && mimeType != null) {
                    Context appContext = requireContext().getApplicationContext();
                    Task.execute(() -> {
                        try {
                            String saved = DebugLogExporter.saveToDownloads(appContext, exportedFile, mimeType, exportedFile.getName());
                            String fallbackMsg = appContext.getString(R.string.debug_log_share_fallback_saved, saved);
                            handler.post(() -> {
                                if (!isAdded() || binding == null) return;
                                setExportFeedback(fallbackMsg);
                                Notify.show(fallbackMsg);
                            });
                        } catch (Exception e) {
                            SpiderDebug.log("debug", "fallback save failed: %s", e.getMessage());
                        }
                    });
                }
            }
        }
    }

    private void setExportButtonsEnabled(boolean enabled) {
        binding.btnShareTxt.setEnabled(enabled);
        binding.btnShareZip.setEnabled(enabled);
        binding.btnSaveLocal.setEnabled(enabled);
        binding.btnFooterExport.setEnabled(enabled);
    }

    private void setExportFeedback(String text) {
        binding.exportFeedback.setText(text);
        binding.exportFeedback.setVisibility(TextUtils.isEmpty(text) ? View.GONE : View.VISIBLE);
    }

    private void copyVisibleLogs() {
        if (filteredEntries.isEmpty()) {
            Notify.show(R.string.debug_log_no_logs_to_copy);
            return;
        }
        DebugLogExporter.ClipboardResult result = DebugLogExporter.formatForClipboard(filteredEntries, DebugLogExporter.MAX_CLIPBOARD_CHARS);
        if (TextUtils.isEmpty(result.text())) {
            Notify.show(R.string.debug_log_no_logs_to_copy);
            return;
        }
        copyText(result.text(), getString(R.string.debug_log_logs_copied, result.entryCount()));
    }

    private void copyText(String text, String toast) {
        if (!isAdded() || TextUtils.isEmpty(text)) return;
        ClipboardManager manager = (ClipboardManager) requireContext().getSystemService(Context.CLIPBOARD_SERVICE);
        if (manager == null) return;
        manager.setPrimaryClip(ClipData.newPlainText(getString(R.string.setting_debug_log), text));
        Notify.show(toast);
    }

    private void openBrowser(String url) {
        if (!isAdded() || TextUtils.isEmpty(url)) return;
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException e) {
            Notify.show(R.string.debug_log_no_browser);
        }
    }

    private static DebugLogParser.FilterTab filterForChip(int checkedId) {
        if (checkedId == R.id.chipError) return DebugLogParser.FilterTab.ERROR;
        if (checkedId == R.id.chipDiag) return DebugLogParser.FilterTab.DIAGNOSTIC;
        if (checkedId == R.id.chipPlayer) return DebugLogParser.FilterTab.PLAYER;
        if (checkedId == R.id.chipNetwork) return DebugLogParser.FilterTab.NETWORK;
        if (checkedId == R.id.chipConsole) return DebugLogParser.FilterTab.CONSOLE;
        if (checkedId == R.id.chipApi) return DebugLogParser.FilterTab.API;
        if (checkedId == R.id.chipSystem) return DebugLogParser.FilterTab.SYSTEM;
        return DebugLogParser.FilterTab.ALL;
    }

    private static String felLabel(String state) {
        return switch (state) {
            case "ready" -> "可运行";
            case "queued" -> "等待播放器响应";
            case "armed" -> "等待下一帧";
            case "quiescing" -> "准备暂停播放";
            case "running" -> "正在测量";
            case "cancelling" -> "正在取消";
            case "completed" -> "已完成，结果见日志";
            case "cancelled" -> "已取消";
            case "failed" -> "未完成，请查看日志";
            case "timed-out" -> "已达时间上限，结果见日志";
            default -> "当前播放不支持对照";
        };
    }
}
