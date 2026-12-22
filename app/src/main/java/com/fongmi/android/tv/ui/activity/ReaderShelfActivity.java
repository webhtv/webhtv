package com.fongmi.android.tv.ui.activity;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.ActivityReaderShelfBinding;
import com.fongmi.android.tv.reader.LocalBookImporter;
import com.fongmi.android.tv.reader.ReaderBook;
import com.fongmi.android.tv.reader.ReaderBookStore;
import com.fongmi.android.tv.reader.source.LegadoBookService;
import com.fongmi.android.tv.reader.source.LegadoOfflineCache;
import com.fongmi.android.tv.reader.source.LegadoShelfImporter;
import com.fongmi.android.tv.reader.source.LegadoSourceStore;
import com.fongmi.android.tv.reader.source.ReaderCacheRunner;
import com.fongmi.android.tv.reader.source.ReaderCacheSession;
import com.fongmi.android.tv.ui.adapter.ReaderBookAdapter;
import com.fongmi.android.tv.ui.base.BaseActivity;
import com.fongmi.android.tv.ui.novel.ReaderHistory;
import com.fongmi.android.tv.ui.novel.ReaderToast;
import com.fongmi.android.tv.ui.web.WebReaderActivity;
import com.fongmi.android.tv.theme.WebHtvAlertDialogBuilder;
import com.fongmi.android.tv.utils.RowFocusChain;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 书架：列出本地导入的小说，导入入口走现有文件选择器，打开书籍走阅读器。 */
public class ReaderShelfActivity extends BaseActivity implements ReaderBookAdapter.OnClickListener {

    private static final int REQUEST_PICK_FILE = 1001;
    private static final int REQUEST_PICK_SOURCE = 1002;
    private static final ExecutorService IMPORT_EXECUTOR = Executors.newSingleThreadExecutor();
    private ActivityReaderShelfBinding mBinding;
    private ReaderBookAdapter mAdapter;
    private final List<ReaderBook> allBooks = new ArrayList<>();
    private final Set<String> selectedIds = new LinkedHashSet<>();
    private boolean selectionMode;
    private String filterText = "";
    /** 来源筛选：空串=全部，其余取 ReaderBook.TYPE_LOCAL / TYPE_LEGADO / TYPE_SITE。 */
    private String sourceFilter = "";
    private int importPercent = -1;
    private boolean pollingCache;

    @Override
    protected ViewBinding getBinding() {
        return mBinding = ActivityReaderShelfBinding.inflate(getLayoutInflater());
    }

    @Override
    protected void initView(Bundle savedInstanceState) {
        mAdapter = new ReaderBookAdapter(this);
        mBinding.recycler.setLayoutManager(new LinearLayoutManager(this));
        mBinding.recycler.setHasFixedSize(true);
        mBinding.recycler.setAdapter(mAdapter);
        mBinding.back.setOnClickListener(v -> finish());
        mBinding.importBook.setOnClickListener(v -> pickFile());
        mBinding.sources.setOnClickListener(v -> openSources());
        mBinding.sourceSearch.setOnClickListener(v -> openSearch());
        // 替换净化规则入口：从书源界面移到书架顶栏（找书之后），书是本地还是书源都在同一个地方改规则。
        mBinding.replaceRule.setOnClickListener(v -> startActivity(new Intent(this, ReplaceRuleActivity.class)));
        mBinding.cacheAllBooks.setOnClickListener(v -> cacheShelf());
        mBinding.filter.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(android.text.Editable s) {
                filterText = s == null ? "" : s.toString().trim().toLowerCase(Locale.getDefault());
                applyFilter();
            }
        });
        mBinding.filterAll.setOnClickListener(v -> setSourceFilter(""));
        mBinding.filterLocal.setOnClickListener(v -> setSourceFilter(ReaderBook.TYPE_LOCAL));
        mBinding.filterLegado.setOnClickListener(v -> setSourceFilter(ReaderBook.TYPE_LEGADO));
        mBinding.filterSite.setOnClickListener(v -> setSourceFilter(ReaderBook.TYPE_SITE));
        mBinding.selectMode.setOnClickListener(v -> setSelectionMode(!selectionMode));
        mBinding.selectAll.setOnClickListener(v -> selectAllVisible());
        mBinding.invert.setOnClickListener(v -> invertVisible());
        mBinding.deleteSelected.setOnClickListener(v -> deleteSelected());
        // 书架页同一条通路：只有第二行（过滤框/缓存全部/选择）↓ 直接进列表第一条整行。
        // 第一行（导入/书源/找书/净化）不挂，否则会跳过第二行进列表。
        RowFocusChain.bindEntry(mBinding.selectMode, mBinding.recycler);
        RowFocusChain.bindEntry(mBinding.cacheAllBooks, mBinding.recycler);
        RowFocusChain.bindEntry(mBinding.filter, mBinding.recycler);
        RowFocusChain.bindEntry(mBinding.filterAll, mBinding.recycler);
        RowFocusChain.bindEntry(mBinding.filterLocal, mBinding.recycler);
        RowFocusChain.bindEntry(mBinding.filterLegado, mBinding.recycler);
        RowFocusChain.bindEntry(mBinding.filterSite, mBinding.recycler);
        // 列表第一条按 ↑ 回第二行的"选择"，避免跳过第二行落到顶部按钮行。
        mAdapter.setFirstRowUpTarget(mBinding.selectMode);
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 从阅读器返回时刷新「读至第几章」，否则列表还是打开前的进度。
        if (mAdapter != null) refresh();
        // 缓存可能在后台还在跑（切走 App / 息屏前开始的），回来接着把按钮上的进度刷出来
        if (ReaderCacheSession.hasTasks()) startCachePolling();
    }

    @Override
    protected void onPause() {
        super.onPause();
        stopCachePolling();
    }

    /**
     * 缓存进度轮询。后台线程只负责把进度写进 {@link ReaderCacheSession}，
     * 这里在页面可见时按会话状态刷新那一行按钮——页面被重建时旧的 runOnUiThread 回调已经失效，
     * 轮询能在新页面上把进度接上。
     */
    private void startCachePolling() {
        if (pollingCache) return;
        pollingCache = true;
        mBinding.recycler.post(cachePoller);
    }

    private void stopCachePolling() {
        pollingCache = false;
        mBinding.recycler.removeCallbacks(cachePoller);
    }

    private final Runnable cachePoller = new Runnable() {
        @Override
        public void run() {
            if (!pollingCache) return;
            flushNotices();
            java.util.List<String> ids = ReaderCacheSession.bookIds();
            if (ids.isEmpty()) {
                // 队列清空：把书架统计与「已缓存」标签落实下来，然后停止轮询
                pollingCache = false;
                if (!isFinishing() && !isDestroyed()) refresh();
                return;
            }
            // 多本并行时要逐行刷新；排队中的也要刷，否则按钮不会切成「等待」
            if (mAdapter != null) for (String id : ids) mAdapter.notifyCache(id);
            mBinding.recycler.postDelayed(this, 600);
        }
    };

    /* ---------------- 页面提示 ---------------- */

    /**
     * 书架页提示走 {@link ReaderToast} 的底部正中样式。
     *
     * 之前这里用的是 Snackbar：贴在页面底部、宽度横贯整屏，短句（"已加入缓存"这类）两侧
     * 空出一大片，看起来像一条空条而不是提示。改回宽度跟着文字走的提示条，位置仍在底部
     * 水平居中，实心底板 + 白字，不会被列表文字糊掉。
     */
    private void toast(CharSequence text) {
        ReaderToast.showBottom(this, text);
    }

    private void toast(int resId) {
        ReaderToast.showBottom(this, getString(resId));
    }

    private void toastLong(CharSequence text) {
        ReaderToast.showBottomLong(this, text);
    }

    private void toastLong(int resId) {
        ReaderToast.showBottomLong(this, getString(resId));
    }

    /** 把后台缓存结束时留下的提示（被停止 / 连续无进展）弹一次。 */
    private void flushNotices() {
        if (isFinishing() || isDestroyed()) return;
        for (String notice : ReaderCacheSession.drainNotices()) toastLong(notice);
    }

    private void refresh() {
        // 全量列出：书架里有多少本就显示多少本，不再截 500 本（否则末尾的书只有网页端看得到）。
        List<ReaderBook> books = ReaderBookStore.get().all();
        allBooks.clear();
        allBooks.addAll(books);
        selectedIds.retainAll(bookIds(books));
        applyFilter();
        flushNotices();
        mBinding.loading.setVisibility(View.GONE);
        if (selectionMode && allBooks.isEmpty()) setSelectionMode(false);
        mBinding.recycler.post(() -> {
            if (!allBooks.isEmpty()) {
                View first = mBinding.recycler.getLayoutManager() == null ? null
                        : ((LinearLayoutManager) mBinding.recycler.getLayoutManager()).findViewByPosition(0);
                if (first != null) first.requestFocus();
            } else {
                mBinding.importBook.requestFocus();
            }
        });
    }

    private static Set<String> bookIds(List<ReaderBook> books) {
        Set<String> ids = new LinkedHashSet<>();
        for (ReaderBook book : books) if (book != null && book.id != null) ids.add(book.id);
        return ids;
    }

    /** 切换来源筛选；同一时间只有一个来源生效，和搜索框是「与」的关系。 */
    private void setSourceFilter(String type) {
        sourceFilter = type == null ? "" : type;
        applyFilter();
    }

    private void updateSourceChips() {
        styleSourceChip(mBinding.filterAll, sourceFilter.isEmpty());
        styleSourceChip(mBinding.filterLocal, ReaderBook.TYPE_LOCAL.equals(sourceFilter));
        styleSourceChip(mBinding.filterLegado, ReaderBook.TYPE_LEGADO.equals(sourceFilter));
        styleSourceChip(mBinding.filterSite, ReaderBook.TYPE_SITE.equals(sourceFilter));
    }

    private void styleSourceChip(TextView chip, boolean on) {
        if (chip == null) return;
        chip.setTypeface(null, on ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
        chip.setBackgroundResource(on ? R.drawable.selector_reader_chip_on : R.drawable.selector_reader_chip);
    }

    private boolean matchesSource(ReaderBook book) {
        if (sourceFilter.isEmpty()) return true;
        String type = book.type == null || book.type.isEmpty() ? ReaderBook.TYPE_LOCAL : book.type;
        return sourceFilter.equals(type);
    }

    private void applyFilter() {
        updateSourceChips();
        mBinding.shelfCount.setText(getString(R.string.reader_shelf_total, allBooks.size()));
        List<ReaderBook> visible = new ArrayList<>();
        for (ReaderBook book : allBooks) {
            if (book == null) continue;
            if (!matchesSource(book)) continue;
            if (filterText.isEmpty() || matches(book, filterText)) visible.add(book);
        }
        mAdapter.setSelectionMode(selectionMode);
        mAdapter.setSelectedIds(selectedIds);
        mAdapter.setItems(visible);
        if (visible.isEmpty()) {
            mBinding.emptyText.setText(allBooks.isEmpty() ? R.string.reader_shelf_empty_title : R.string.reader_shelf_filter_empty);
            mBinding.empty.setVisibility(View.VISIBLE);
        } else {
            mBinding.empty.setVisibility(View.GONE);
        }
        updateBatchBar();
    }

    private boolean matches(ReaderBook book, String keyword) {
        return contains(book.title, keyword) || contains(book.author, keyword);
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
        mBinding.batchCount.setText(getString(R.string.reader_source_batch_count, selectedIds.size(), allBooks.size()));
        mBinding.selectAll.setText(R.string.reader_source_select_all);
    }

    private void toggleSelected(ReaderBook book) {
        if (book == null || book.id == null) return;
        if (!selectedIds.remove(book.id)) selectedIds.add(book.id);
        setSelectionMode(true);
        mAdapter.setSelectedIds(selectedIds);
    }

    private List<ReaderBook> visibleBooks() {
        List<ReaderBook> visible = new ArrayList<>();
        for (ReaderBook book : allBooks) {
            if (book == null || !matchesSource(book)) continue;
            if (filterText.isEmpty() || matches(book, filterText)) visible.add(book);
        }
        return visible;
    }

    private void selectAllVisible() {
        for (ReaderBook book : visibleBooks()) if (book.id != null) selectedIds.add(book.id);
        setSelectionMode(true);
        mAdapter.setSelectedIds(selectedIds);
    }

    private void invertVisible() {
        for (ReaderBook book : visibleBooks()) {
            if (book == null || book.id == null) continue;
            if (!selectedIds.remove(book.id)) selectedIds.add(book.id);
        }
        setSelectionMode(true);
        mAdapter.setSelectedIds(selectedIds);
    }

    private void deleteSelected() {
        if (selectedIds.isEmpty()) {
            toast(R.string.reader_shelf_select_none);
            return;
        }
        List<ReaderBook> targets = new ArrayList<>();
        for (ReaderBook book : allBooks) {
            if (book != null && book.id != null && selectedIds.contains(book.id)) targets.add(book);
        }
        new WebHtvAlertDialogBuilder(this)
                .setTitle(R.string.reader_shelf_delete)
                .setMessage(getString(R.string.reader_shelf_batch_delete_message, targets.size()))
                .setNegativeButton(R.string.dialog_cancel, null)
                .setPositiveButton(R.string.reader_shelf_delete, (dialog, which) -> IMPORT_EXECUTOR.execute(() -> {
                    for (ReaderBook book : targets) {
                        LegadoOfflineCache.clear(book.id);
                        ReaderHistory.deleteBook(book);
                    }
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        selectedIds.clear();
                        selectionMode = false;
                        refresh();
                        toast(R.string.reader_shelf_deleted);
                    });
                }))
                .show();
    }

    private void pickFile() {
        // 复用现有文件页：电视/手机都返回选中文件的 URI，不新增第二套文件浏览逻辑。
        startActivityForResult(new Intent(this, FileActivity.class), REQUEST_PICK_FILE);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null || uri.getPath() == null) return;
        if (requestCode == REQUEST_PICK_FILE) importFile(uri.getPath());
        else if (requestCode == REQUEST_PICK_SOURCE) importSources(uri.getPath());
    }

    /**
     * 选完文件后的统一入口。
     *
     * <p>判断「是不是 Legado 书单」、扫压缩包目录都要过一遍包索引，一律放在导入线程里做；
     * 在主线程上碰 1GB 的压缩包就会直接触发「应用无响应」。
     */
    private void importFile(String path) {
        if (path == null || path.isEmpty()) return;
        showBusy(getString(R.string.reader_shelf_importing));
        IMPORT_EXECUTOR.execute(() -> {
            boolean shelf;
            try {
                shelf = LegadoShelfImporter.looksLikeShelf(path);
            } catch (Throwable e) {
                shelf = false;
            }
            if (shelf) {
                importShelfWorker(path);
            } else if (path.toLowerCase(Locale.ROOT).endsWith(".zip")) {
                scanZipWorker(path);
            } else {
                importBookWorker(path, null);
            }
        });
    }

    private void showBusy(String text) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            mBinding.loading.setVisibility(View.VISIBLE);
            mBinding.loadingProgress.setIndeterminate(true);
            mBinding.loadingProgress.setProgress(0);
            mBinding.loadingText.setText(text);
        });
    }

    private void hideBusy() {
        if (isFinishing() || isDestroyed()) return;
        mBinding.loading.setVisibility(View.GONE);
    }

    /** 导入正文：{@code selected} 为 null 时按整包/整文件导入，否则只导压缩包里选中的节点。 */
    private void importBookWorker(String path, List<String> selected) {
        importPercent = -1;
        LocalBookImporter.Progress progress = (percent, message) -> {
            if (percent == importPercent && percent < 100) return;
            importPercent = percent;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || mBinding.loading.getVisibility() != View.VISIBLE) return;
                mBinding.loadingProgress.setIndeterminate(false);
                mBinding.loadingProgress.setProgress(percent);
                mBinding.loadingText.setText(message);
            });
        };
        LocalBookImporter.Result result = selected == null
                ? LocalBookImporter.importFile(path, progress)
                : LocalBookImporter.importSelection(path, selected, progress);
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            hideBusy();
            if (result.books().isEmpty()) {
                String error = result.errors().isEmpty() ? getString(R.string.reader_shelf_import_none) : result.errors().get(0);
                toastLong(getString(R.string.reader_shelf_import_failed, error));
                return;
            }
            int chapters = 0;
            for (ReaderBook book : result.books()) chapters += book.chapterCount();
            toastLong(getString(R.string.reader_shelf_import_result, result.books().size(), chapters));
            refresh();
        });
    }

    /** 压缩包只扫中央目录，把可导入的目录/文件列出来，让人像文件管理器一样挑着导。 */
    private void scanZipWorker(String path) {
        List<LocalBookImporter.PackNode> nodes;
        try {
            nodes = LocalBookImporter.scan(path);
        } catch (Throwable e) {
            String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                hideBusy();
                toastLong("读取压缩包失败：" + message);
            });
            return;
        }
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            hideBusy();
            if (nodes.isEmpty()) {
                toastLong(getString(R.string.reader_shelf_import_none));
                return;
            }
            showZipPicker(path, nodes);
        });
    }

    /**
     * 压缩包多选面板：目录 = 一本（里面直接放着的文件当章节），文件 = 一本。
     *
     * <p>子文件夹单独成行，选不选由人决定，不会再把里面的章节顺手打成上千本书。
     */
    private void showZipPicker(String path, List<LocalBookImporter.PackNode> nodes) {
        ZipPickerAdapter adapter = new ZipPickerAdapter(nodes, getResources().getDisplayMetrics().density);
        AlertDialog dialog = new WebHtvAlertDialogBuilder(this)
                .setTitle(R.string.reader_shelf_pick_title)
                .setAdapter(adapter, (d, w) -> { })
                .setPositiveButton(R.string.reader_shelf_pick_import, (d, w) -> {
                    List<String> selected = adapter.selected();
                    if (selected.isEmpty()) {
                        toastLong(R.string.reader_shelf_pick_empty);
                        return;
                    }
                    showBusy(getString(R.string.reader_shelf_importing));
                    IMPORT_EXECUTOR.execute(() -> importBookWorker(path, selected));
                })
                .setNeutralButton(R.string.reader_shelf_pick_select_all, null)
                .setNegativeButton(R.string.reader_shelf_pick_cancel, null)
                .create();
        dialog.show();
        // 目录行单击＝展开/收起，文件行单击＝勾选；勾选框自己也能点，两件事不冲突。
        dialog.getListView().setOnItemClickListener((parent, view, position, id) -> adapter.toggleExpand(position));
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            boolean selectAll = !adapter.allVisibleSelected();
            adapter.selectVisible(selectAll);
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setText(selectAll
                    ? R.string.reader_shelf_pick_clear_all : R.string.reader_shelf_pick_select_all);
        });
    }

    /**
     * 压缩包内容的选择列表：目录默认折叠，点一下展开，几千个章节才不会一铺到底。
     *
     * <p>勾目录 = 一本（里面直接放着的文件当章节），勾文件 = 一本；都在同一棵树里选。
     * 「全选 / 清空」只作用于当前展开出来的行，避免一下子勾上几万项。
     */
    private static final class ZipPickerAdapter extends BaseAdapter {

        private final List<LocalBookImporter.PackNode> all;
        private final List<LocalBookImporter.PackNode> visible = new ArrayList<>();
        private final Set<String> expanded = new LinkedHashSet<>();
        private final Set<String> selected = new LinkedHashSet<>();
        /** 目录下直接包含的文件总大小：判断「这目录是不是就一本小说」一眼看大小最省事。 */
        private final java.util.Map<String, Long> dirBytes = new java.util.LinkedHashMap<>();
        private final float density;

        ZipPickerAdapter(List<LocalBookImporter.PackNode> nodes, float density) {
            this.all = nodes;
            this.density = density;
            for (LocalBookImporter.PackNode node : nodes) {
                if (node.dir || node.size <= 0) continue;
                dirBytes.merge(parentPath(node.path), node.size, Long::sum);
            }
            rebuild();
        }

        private void rebuild() {
            visible.clear();
            for (LocalBookImporter.PackNode node : all) {
                if (ancestorsExpanded(node.path)) visible.add(node);
            }
            notifyDataSetChanged();
        }

        private boolean ancestorsExpanded(String path) {
            String parent = parentPath(path);
            while (!parent.isEmpty()) {
                if (!expanded.contains(parent)) return false;
                parent = parentPath(stripSlash(parent));
            }
            return true;
        }

        private static String parentPath(String path) {
            if (path == null || path.isEmpty()) return "";
            String trimmed = path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
            int slash = trimmed.lastIndexOf('/');
            return slash < 0 ? "" : trimmed.substring(0, slash + 1);
        }

        private static String stripSlash(String dirPath) {
            return dirPath.endsWith("/") ? dirPath.substring(0, dirPath.length() - 1) : dirPath;
        }

        void toggleExpand(int position) {
            LocalBookImporter.PackNode node = position >= 0 && position < visible.size() ? visible.get(position) : null;
            if (node == null) return;
            if (!node.dir) {
                toggleSelected(node);
                return;
            }
            if (!expanded.remove(node.path)) expanded.add(node.path);
            rebuild();
        }

        private void toggleSelected(LocalBookImporter.PackNode node) {
            if (!selected.remove(node.path)) selected.add(node.path);
            notifyDataSetChanged();
        }

        void selectVisible(boolean value) {
            for (LocalBookImporter.PackNode node : visible) {
                if (value) selected.add(node.path);
                else selected.remove(node.path);
            }
            notifyDataSetChanged();
        }

        boolean allVisibleSelected() {
            if (visible.isEmpty()) return false;
            for (LocalBookImporter.PackNode node : visible) {
                if (!selected.contains(node.path)) return false;
            }
            return true;
        }

        List<String> selected() {
            return new ArrayList<>(selected);
        }

        @Override
        public int getCount() {
            return visible.size();
        }

        @Override
        public LocalBookImporter.PackNode getItem(int position) {
            return visible.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            LocalBookImporter.PackNode node = visible.get(position);
            LinearLayout row = new LinearLayout(parent.getContext());
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            int pad = (int) (10 * density);
            row.setPadding((int) (density * (6 + node.depth * 18)), pad, pad, pad);

            TextView arrow = new TextView(parent.getContext());
            arrow.setText(node.dir ? (expanded.contains(node.path) ? "▾" : "▸") : " ");
            arrow.setTextSize(16);
            arrow.setGravity(Gravity.CENTER);
            if (node.dir) {
                // 电视上没有触摸：把箭头做成可聚焦的小按钮，D-pad 移过来一按就能展开/收起。
                arrow.setFocusable(true);
                arrow.setClickable(true);
                arrow.setOnClickListener(v -> toggleExpand(position));
            }
            row.addView(arrow, new LinearLayout.LayoutParams(
                    (int) (26 * density), (int) (34 * density)));

            CheckBox box = new CheckBox(parent.getContext());
            box.setChecked(selected.contains(node.path));
            box.setOnClickListener(v -> {
                if (box.isChecked()) selected.add(node.path);
                else selected.remove(node.path);
            });
            row.addView(box, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            TextView label = new TextView(parent.getContext());
            label.setText(nameOf(node));
            label.setTextSize(15);
            label.setSingleLine(true);
            label.setEllipsize(android.text.TextUtils.TruncateAt.END);
            row.addView(label, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            // 大小单独一列右对齐：长文件名被截断时也不会把大小吃掉。
            TextView size = new TextView(parent.getContext());
            size.setText(sizeOf(node));
            size.setTextSize(13);
            size.setAlpha(0.6f);
            size.setSingleLine(true);
            size.setPadding((int) (8 * density), 0, 0, 0);
            row.addView(size, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return row;
        }

        private String nameOf(LocalBookImporter.PackNode node) {
            if (node.dir) return node.name + "/" + (node.chapters > 0 ? "  （" + node.chapters + " 章）" : "");
            return node.name;
        }

        /** 文件显示自身大小；目录显示它下面直接放着的文件合计。 */
        private String sizeOf(LocalBookImporter.PackNode node) {
            if (node.dir) return formatSize(dirBytes.getOrDefault(node.path, 0L));
            return formatSize(node.size);
        }
    }

    private static String formatSize(long bytes) {
        if (bytes <= 0) return "";
        if (bytes < 1024) return bytes + "B";
        if (bytes < 1024 * 1024) return String.format(Locale.ROOT, "%.0fKB", bytes / 1024.0);
        return String.format(Locale.ROOT, "%.1fMB", bytes / (1024.0 * 1024.0));
    }

    /** Legado 备份里的书架（bookshelf.json）导入：只落书目，章节等打开时再拉。 */
    private void importShelfWorker(String path) {
        showBusy("正在导入书单");
        try {
            LegadoShelfImporter.Result result = LegadoShelfImporter.importFile(path);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                hideBusy();
                String text = "导入书单：新增 " + result.added + "，更新 " + result.updated
                        + (result.skipped > 0 ? "，跳过 " + result.skipped + "（书源不存在）" : "");
                toastLong(text);
                refresh();
            });
        } catch (Throwable e) {
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                hideBusy();
                toastLong("导入书单失败：" + (e.getMessage() == null
                        ? e.getClass().getSimpleName() : e.getMessage()));
            });
        }
    }

    private void openSources() {
        startActivity(new Intent(this, LegadoSourceActivity.class));
    }

    private void openSearch() {
        if (LegadoSourceStore.get().count() == 0) {
            toast(R.string.reader_source_no_source);
            return;
        }
        startActivity(new Intent(this, LegadoSearchActivity.class));
    }

    private void importSources(String path) {
        mBinding.loading.setVisibility(View.VISIBLE);
        mBinding.loadingProgress.setIndeterminate(true);
        mBinding.loadingText.setText(R.string.reader_source_importing);
        IMPORT_EXECUTOR.execute(() -> {
            try {
                LegadoSourceStore.ImportResult result = LegadoSourceStore.get().importFile(path);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    mBinding.loading.setVisibility(View.GONE);
                    toastLong(getString(R.string.reader_source_import_result,
                            result.added, result.updated, result.skipped));
                    openSources();
                });
            } catch (Throwable e) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    mBinding.loading.setVisibility(View.GONE);
                    toastLong(getString(R.string.reader_source_import_failed,
                            e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
                });
            }
        });
    }

    @Override
    public void onCacheClick(ReaderBook book) {
        if (book == null || !book.isLegado()) return;
        // 排队中点一下＝撤出队列；正在缓存点一下＝把当前这一章缓存完就停。
        if (ReaderCacheSession.isQueued(book.id)) {
            ReaderCacheRunner.cancel(book.id);
            mAdapter.notifyCache(book.id);
            toast(R.string.reader_cache_cancel_queued);
            return;
        }
        if (ReaderCacheSession.isRunning(book.id)) {
            if (ReaderCacheSession.stopRequested(book.id)) {
                toast(R.string.reader_cache_stopping);
                return;
            }
            new WebHtvAlertDialogBuilder(this)
                    .setTitle(book.title == null ? "缓存" : book.title)
                    .setMessage(getString(R.string.reader_cache_stop_confirm,
                            ReaderCacheSession.done(book.id), ReaderCacheSession.total(book.id)))
                    .setPositiveButton(R.string.reader_cache_stop_now, (d, which) -> {
                        ReaderCacheSession.requestStop(book.id);
                        mAdapter.notifyCache(book.id);
                        toast(R.string.reader_cache_stopping);
                    })
                    .setNegativeButton(R.string.dialog_cancel, null)
                    .show();
            return;
        }
        // 磁盘上的真实缓存数才是「缓存到哪了」的依据，书架里的统计字段可能还没刷新
        int cached = LegadoOfflineCache.cachedCount(book.id);
        int total = book.chapterCount();
        if (total > 0 && cached >= total) {
            // 已缓存完：只保留清除入口，不再给「继续缓存」这种让人以为没缓存完的选项
            new WebHtvAlertDialogBuilder(this)
                    .setTitle(book.title == null ? "缓存" : book.title)
                    .setItems(new String[]{"清除本书缓存（已缓存 " + cached + " 章）"}, (d, which) -> clearCache(book))
                    .setNegativeButton(R.string.dialog_cancel, null)
                    .show();
            return;
        }
        if (cached > 0) {
            // 和 Legado 一样，单本书可以手动清缓存：源站正文出错时能丢掉错内容重拉。
            new WebHtvAlertDialogBuilder(this)
                    .setTitle(book.title == null ? "缓存" : book.title)
                    .setItems(new String[]{"继续缓存剩余章节", "清除本书缓存（已缓存 " + cached + " 章）"},
                            (d, which) -> {
                                if (which == 0) cacheAll(book);
                                else clearCache(book);
                            })
                    .setNegativeButton("取消", null)
                    .show();
            return;
        }
        cacheAll(book);
    }

    private void clearCache(ReaderBook book) {
        LegadoOfflineCache.clear(book.id);
        toast("已清除缓存");
        refresh();
    }

    /**
     * 整本缓存。进度不再走共用 loading 遮罩：进度条画在书架列表的那颗缓存按钮里，
     * 由 {@link ReaderCacheSession} 记在进程内，切走 App、息屏回来照旧能看到缓存到第几章。
     *
     * <p>同书源已经有任务在跑时不再提示「同一书源同时只缓存一本」，直接排到该源队尾：
     * 按钮自己切成「等待」，等前面那本结束自动接棒，用户不需要反复点。</p>
     */
    private void cacheAll(ReaderBook book) {
        int total = book.chapterCount();
        if (total <= 0) {
            toast(R.string.reader_shelf_cache_empty);
            return;
        }
        if (LegadoOfflineCache.cachedCount(book.id) >= total) {
            toast(R.string.reader_cache_full);
            refresh();
            return;
        }
        // 入队即返回：同源空闲立刻开跑，同源在忙就排队（不提示、不报错）
        ReaderCacheRunner.enqueue(book);
        mAdapter.notifyCache(book.id);
        startCachePolling();
    }

    /**
     * 一键缓存：书架上所有还没缓存完的在线书一起入队。
     * 不同书源各自并行，同一书源自动排队，非人为中断由 {@link ReaderCacheRunner} 自己续。
     */
    private void cacheShelf() {
        int queued = 0;
        for (ReaderBook book : allBooks) {
            if (book == null || !book.isLegado()) continue;
            int total = book.chapterCount();
            if (total <= 0) continue;
            if (ReaderCacheSession.isRunning(book.id) || ReaderCacheSession.isQueued(book.id)) continue;
            if (book.cachedChapters >= total) continue;
            if (ReaderCacheRunner.enqueue(book) != ReaderCacheSession.STATE_EXISTS) queued++;
        }
        if (queued == 0) {
            toast(R.string.reader_cache_queue_empty);
            return;
        }
        mAdapter.notifyDataSetChanged();
        startCachePolling();
        toast(getString(R.string.reader_cache_queued, queued));
    }

    @Override
    public void onDeleteClick(ReaderBook book) {
        if (book == null) return;
        String title = book.title == null || book.title.isEmpty() ? getString(R.string.reader_shelf_untitled) : book.title;
        new WebHtvAlertDialogBuilder(this)
                .setTitle(R.string.reader_shelf_delete)
                .setMessage(getString(R.string.reader_shelf_delete_message, title))
                .setNegativeButton(R.string.dialog_cancel, null)
                .setPositiveButton(R.string.reader_shelf_delete, (dialog, which) -> {
                    LegadoOfflineCache.clear(book.id);
                    ReaderHistory.deleteBook(book);
                    refresh();
                    toast(R.string.reader_shelf_deleted);
                })
                .show();
    }

    @Override
    public void onItemClick(ReaderBook book) {
        if (book == null) return;
        if (selectionMode) {
            toggleSelected(book);
            return;
        }
        ReaderBookStore.get().markOpen(book.id);
        if (book.isLegado() && book.chapterCount() == 0) {
            openImported(book);
            return;
        }
        openBook(book);
    }

    /** 备份导入的书只有书目，第一次打开时补详情和目录。 */
    private void openImported(ReaderBook book) {
        com.fongmi.android.tv.reader.source.LegadoSource source =
                LegadoSourceStore.get().find(book.sourceId);
        if (source == null) {
            toast(R.string.reader_source_no_source);
            return;
        }
        LegadoBookService.BookItem item = new LegadoBookService.BookItem();
        item.sourceId = book.sourceId;
        item.sourceName = source.displayName();
        item.name = book.title;
        item.author = book.author;
        item.bookUrl = book.bookUrl;
        item.coverUrl = book.cover;
        item.intro = book.intro;
        item.lastChapter = book.latestChapterTitle;
        item.variable = book.variable;
        mBinding.loading.setVisibility(View.VISIBLE);
        mBinding.loadingProgress.setIndeterminate(true);
        mBinding.loadingText.setText("正在读取目录");
        IMPORT_EXECUTOR.execute(() -> {
            try {
                LegadoBookService.BookDetail detail = LegadoBookService.loadDetail(source, item);
                ReaderBookStore.get().upsert(detail.book);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    mBinding.loading.setVisibility(View.GONE);
                    openBook(detail.book);
                });
            } catch (Throwable e) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    mBinding.loading.setVisibility(View.GONE);
                    toastLong(e.getMessage() == null ? "目录读取失败" : e.getMessage());
                });
            }
        });
    }

    private void openBook(ReaderBook book) {
        Intent intent = new Intent(this, WebReaderActivity.class);
        intent.putExtra(WebReaderActivity.EXTRA_READER_BOOK_ID, book.id);
        intent.putExtra(WebReaderActivity.EXTRA_READER_CHAPTER, book.lastChapter);
        startActivity(intent);
    }

    @Override
    public void onSelectClick(ReaderBook book) {
        toggleSelected(book);
    }
}
