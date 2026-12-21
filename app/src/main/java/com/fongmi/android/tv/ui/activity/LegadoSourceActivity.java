package com.fongmi.android.tv.ui.activity;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.ui.novel.ReaderToast;
import com.fongmi.android.tv.databinding.ActivityReaderSourceBinding;
import com.fongmi.android.tv.reader.source.LegadoSource;
import com.fongmi.android.tv.reader.source.LegadoSourceStore;
import com.fongmi.android.tv.ui.adapter.ReaderSourceAdapter;
import com.fongmi.android.tv.ui.base.BaseActivity;
import com.fongmi.android.tv.theme.WebHtvAlertDialogBuilder;
import com.fongmi.android.tv.utils.RowFocusChain;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 书源管理：导入 Legado JSON、启停、删除、进入源浏览。 */
public class LegadoSourceActivity extends BaseActivity implements ReaderSourceAdapter.OnClickListener {

    private static final int REQUEST_PICK_SOURCE = 2001;
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();

    private ActivityReaderSourceBinding mBinding;
    private ReaderSourceAdapter mAdapter;
    private final List<LegadoSource> allSources = new ArrayList<>();
    private final Set<String> selectedIds = new LinkedHashSet<>();
    private boolean selectionMode;
    private String filterText = "";

    @Override
    protected ViewBinding getBinding() {
        return mBinding = ActivityReaderSourceBinding.inflate(getLayoutInflater());
    }

    @Override
    protected void initView(Bundle savedInstanceState) {
        mAdapter = new ReaderSourceAdapter(this);
        mBinding.recycler.setLayoutManager(new LinearLayoutManager(this));
        mBinding.recycler.setHasFixedSize(true);
        mBinding.recycler.setAdapter(mAdapter);
        mBinding.back.setOnClickListener(v -> finish());
        mBinding.importSource.setOnClickListener(v -> startActivityForResult(new Intent(this, FileActivity.class), REQUEST_PICK_SOURCE));
        mBinding.replaceRule.setOnClickListener(v -> startActivity(new Intent(this, ReplaceRuleActivity.class)));
        mBinding.filter.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(android.text.Editable s) {
                filterText = s == null ? "" : s.toString().trim().toLowerCase(Locale.getDefault());
                applyFilter();
            }
        });
        mBinding.selectMode.setOnClickListener(v -> setSelectionMode(!selectionMode));
        mBinding.selectAll.setOnClickListener(v -> selectAllVisible());
        mBinding.invert.setOnClickListener(v -> invertVisible());
        mBinding.deleteSelected.setOnClickListener(v -> deleteSelected());
        // 只有第二行（过滤框 / "选择"）按 ↓ 直接进"列表第一条的整行"，避免落到几何最近的"删除书源"。
        // 第一行（替换净化 / 导入书源）不能挂这条：否则会跳过第二行直接进列表，上下顺序就断了。
        RowFocusChain.bindEntry(mBinding.selectMode, mBinding.recycler);
        RowFocusChain.bindEntry(mBinding.filter, mBinding.recycler);
        // 反过来：列表第一条按 ↑ 回第二行的"选择"，不然会跳过第二行落到顶部按钮行。
        mAdapter.setFirstRowUpTarget(mBinding.selectMode);
        refresh();
    }

    private void refresh() {
        mBinding.loading.setVisibility(View.VISIBLE);
        mBinding.loadingText.setText(R.string.reader_source_loading);
        IO.execute(() -> {
            List<LegadoSource> sources = LegadoSourceStore.get().all();
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                mBinding.loading.setVisibility(View.GONE);
                allSources.clear();
                allSources.addAll(sources);
                selectedIds.retainAll(sourceIds(sources));
                applyFilter();
                if (allSources.isEmpty()) mBinding.importSource.requestFocus();
            });
        });
    }

    private static Set<String> sourceIds(List<LegadoSource> sources) {
        Set<String> ids = new LinkedHashSet<>();
        for (LegadoSource source : sources) if (source != null) ids.add(source.id());
        return ids;
    }

    private void applyFilter() {
        List<LegadoSource> visible = new ArrayList<>();
        for (LegadoSource source : allSources) {
            if (source == null) continue;
            if (filterText.isEmpty() || matches(source, filterText)) visible.add(source);
        }
        mAdapter.setSelectionMode(selectionMode);
        mAdapter.setSelectedIds(selectedIds);
        mAdapter.setItems(visible);
        if (visible.isEmpty()) {
            mBinding.empty.setText(allSources.isEmpty() ? R.string.reader_source_empty : R.string.reader_source_filter_empty);
            mBinding.empty.setVisibility(View.VISIBLE);
        } else {
            mBinding.empty.setVisibility(View.GONE);
        }
        updateBatchBar();
    }

    private boolean matches(LegadoSource source, String keyword) {
        return contains(source.name, keyword) || contains(source.url, keyword) || contains(source.group, keyword);
    }

    private boolean contains(String value, String keyword) {
        return value != null && value.toLowerCase(Locale.getDefault()).contains(keyword);
    }

    private void setSelectionMode(boolean enabled) {
        selectionMode = enabled;
        if (!enabled) selectedIds.clear();
        mAdapter.setSelectionMode(selectionMode);
        mAdapter.setSelectedIds(selectedIds);
        mBinding.selectMode.setText(selectionMode ? R.string.reader_source_select_done : R.string.reader_source_select_mode);
        updateBatchBar();
    }

    private void updateBatchBar() {
        mBinding.batchBar.setVisibility(selectionMode ? View.VISIBLE : View.GONE);
        mBinding.batchCount.setText(getString(R.string.reader_source_batch_count, selectedIds.size(), allSources.size()));
        mBinding.selectAll.setText(R.string.reader_source_select_all);
    }

    private void toggleSelected(LegadoSource source) {
        if (source == null) return;
        String id = source.id();
        if (!selectedIds.remove(id)) selectedIds.add(id);
        setSelectionMode(true);
        mAdapter.setSelectedIds(selectedIds);
    }

    private List<LegadoSource> visibleSources() {
        List<LegadoSource> visible = new ArrayList<>();
        for (LegadoSource source : allSources) {
            if (source != null && (filterText.isEmpty() || matches(source, filterText))) visible.add(source);
        }
        return visible;
    }

    private void selectAllVisible() {
        for (LegadoSource source : visibleSources()) selectedIds.add(source.id());
        setSelectionMode(true);
        mAdapter.setSelectedIds(selectedIds);
    }

    private void invertVisible() {
        for (LegadoSource source : visibleSources()) {
            String id = source.id();
            if (!selectedIds.remove(id)) selectedIds.add(id);
        }
        setSelectionMode(true);
        mAdapter.setSelectedIds(selectedIds);
    }

    private void deleteSelected() {
        if (selectedIds.isEmpty()) {
            ReaderToast.show(this, getString(R.string.reader_source_select_none));
            return;
        }
        List<String> ids = new ArrayList<>(selectedIds);
        new WebHtvAlertDialogBuilder(this)
                .setTitle(R.string.reader_source_delete_selected)
                .setMessage(getString(R.string.reader_source_batch_delete_message, ids.size()))
                .setNegativeButton(R.string.dialog_cancel, null)
                .setPositiveButton(R.string.reader_source_delete, (dialog, which) -> IO.execute(() -> {
                    LegadoSourceStore.get().removeAll(ids);
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        selectedIds.clear();
                        selectionMode = false;
                        refresh();
                    });
                }))
                .show();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_PICK_SOURCE || resultCode != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null || uri.getPath() == null) return;
        importSource(uri.getPath());
    }

    private void importSource(String path) {
        mBinding.loading.setVisibility(View.VISIBLE);
        mBinding.loadingProgress.setIndeterminate(true);
        mBinding.loadingText.setText(R.string.reader_source_importing);
        IO.execute(() -> {
            try {
                LegadoSourceStore.ImportResult result = LegadoSourceStore.get().importFile(path);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    mBinding.loading.setVisibility(View.GONE);
                    ReaderToast.show(this, getString(R.string.reader_source_import_result,
                            result.added, result.updated, result.skipped));
                    refresh();
                });
            } catch (Throwable e) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    mBinding.loading.setVisibility(View.GONE);
                    ReaderToast.show(this, getString(R.string.reader_source_import_failed,
                            e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
                });
            }
        });
    }

    @Override
    public void onItemClick(LegadoSource source) {
        if (source == null) return;
        if (selectionMode) {
            toggleSelected(source);
            return;
        }
        if (!source.enabled) {
            ReaderToast.show(this, getString(R.string.reader_source_disabled));
            return;
        }
        startActivity(LegadoSearchActivity.browseIntent(this, source.id()));
    }

    @Override
    public void onSelectClick(LegadoSource source) {
        toggleSelected(source);
    }

    @Override
    public void onToggleClick(LegadoSource source) {
        LegadoSourceStore.get().setEnabled(source.id(), !source.enabled);
        refresh();
    }

    @Override
    public void onDeleteClick(LegadoSource source) {
        new WebHtvAlertDialogBuilder(this)
                .setTitle(R.string.reader_source_delete)
                .setMessage(getString(R.string.reader_source_delete_message, source.displayName()))
                .setNegativeButton(R.string.dialog_cancel, null)
                .setPositiveButton(R.string.reader_source_delete, (dialog, which) -> {
                    LegadoSourceStore.get().remove(source.id());
                    selectedIds.remove(source.id());
                    refresh();
                })
                .show();
    }
}
