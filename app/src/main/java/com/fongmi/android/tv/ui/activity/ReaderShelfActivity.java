package com.fongmi.android.tv.ui.activity;

import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;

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
import com.fongmi.android.tv.reader.source.ReaderCacheSession;
import com.fongmi.android.tv.ui.adapter.ReaderBookAdapter;
import com.fongmi.android.tv.ui.base.BaseActivity;
import com.fongmi.android.tv.ui.novel.ReaderHistory;
import com.fongmi.android.tv.ui.web.WebReaderActivity;
import com.fongmi.android.tv.theme.WebHtvAlertDialogBuilder;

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
    /**
     * 整本缓存的线程池：不同书源的书各占一条线程同时缓存，不设上限（同一书源仍由
     * {@link ReaderCacheSession#start} 拦成单个任务，避免同站点并发被限速/封 IP）。
     * 不跟 IMPORT_EXECUTOR 共用，否则「一边导入一边缓存」又会互相排队。
     */
    private static final ExecutorService CACHE_EXECUTOR = Executors.newCachedThreadPool(r -> {
        Thread thread = new Thread(r, "reader-cache");
        thread.setDaemon(true);
        return thread;
    });

    private ActivityReaderShelfBinding mBinding;
    private ReaderBookAdapter mAdapter;
    private final List<ReaderBook> allBooks = new ArrayList<>();
    private final Set<String> selectedIds = new LinkedHashSet<>();
    private boolean selectionMode;
    private String filterText = "";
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
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 从阅读器返回时刷新「读至第几章」，否则列表还是打开前的进度。
        if (mAdapter != null) refresh();
        // 缓存可能在后台还在跑（切走 App / 息屏前开始的），回来接着把按钮上的进度刷出来
        if (ReaderCacheSession.isRunning()) startCachePolling();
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
            java.util.List<String> running = ReaderCacheSession.runningBookIds();
            if (running.isEmpty()) {
                // 全部缓存结束：把书架统计与「已缓存」标签落实下来，然后停止轮询
                pollingCache = false;
                if (!isFinishing() && !isDestroyed()) refresh();
                return;
            }
            // 多本并行时要逐行刷新，只刷 runningBookId() 会漏掉同时在跑的其它书
            if (mAdapter != null) for (String id : running) mAdapter.notifyCache(id);
            mBinding.recycler.postDelayed(this, 600);
        }
    };

    /* ---------------- 页面提示（Snackbar） ---------------- */

    /**
     * 书架页提示统一走 Snackbar。
     *
     * 系统 Toast 在这台设备上是不带底色的浮字，和书架列表的文字叠在一起根本看不清；
     * Snackbar 有实心底板、贴在页面底部，不会和列表内容糊在一起。
     */
    private void toast(CharSequence text) {
        showBar(text, com.google.android.material.snackbar.Snackbar.LENGTH_SHORT);
    }

    private void toast(int resId) {
        showBar(getString(resId), com.google.android.material.snackbar.Snackbar.LENGTH_SHORT);
    }

    private void toastLong(CharSequence text) {
        showBar(text, com.google.android.material.snackbar.Snackbar.LENGTH_LONG);
    }

    private void toastLong(int resId) {
        showBar(getString(resId), com.google.android.material.snackbar.Snackbar.LENGTH_LONG);
    }

    private void showBar(CharSequence text, int duration) {
        if (text == null || isFinishing() || isDestroyed()) return;
        View root = mBinding.getRoot();
        // 导入/缓存回调大多已经 runOnUiThread，但调用方可能来自后台线程，
        // Snackbar 只能在主线程 show，这里统一兜住。
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            root.post(() -> showBar(text, duration));
            return;
        }
        com.google.android.material.snackbar.Snackbar.make(root, text, duration).show();
    }

    private void refresh() {
        List<ReaderBook> books = ReaderBookStore.get().recent(500);
        allBooks.clear();
        allBooks.addAll(books);
        selectedIds.retainAll(bookIds(books));
        applyFilter();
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

    private void applyFilter() {
        List<ReaderBook> visible = new ArrayList<>();
        for (ReaderBook book : allBooks) {
            if (book == null) continue;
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
            if (book != null && (filterText.isEmpty() || matches(book, filterText))) visible.add(book);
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

    private void importFile(String path) {
        if (LegadoShelfImporter.looksLikeShelf(path)) {
            importShelf(path);
            return;
        }
        importPercent = -1;
        mBinding.loading.setVisibility(View.VISIBLE);
        mBinding.loadingProgress.setIndeterminate(true);
        mBinding.loadingProgress.setProgress(0);
        mBinding.loadingText.setText(R.string.reader_shelf_importing);
        IMPORT_EXECUTOR.execute(() -> {
            LocalBookImporter.Result result = LocalBookImporter.importFile(path, (percent, message) -> {
                if (percent == importPercent && percent < 100) return;
                importPercent = percent;
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || mBinding.loading.getVisibility() != View.VISIBLE) return;
                    mBinding.loadingProgress.setIndeterminate(false);
                    mBinding.loadingProgress.setProgress(percent);
                    mBinding.loadingText.setText(message);
                });
            });
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                mBinding.loading.setVisibility(View.GONE);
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
        });
    }

    /** Legado 备份里的书架（bookshelf.json）导入：只落书目，章节等打开时再拉。 */
    private void importShelf(String path) {
        mBinding.loading.setVisibility(View.VISIBLE);
        mBinding.loadingProgress.setIndeterminate(true);
        mBinding.loadingText.setText("正在导入书单");
        IMPORT_EXECUTOR.execute(() -> {
            try {
                LegadoShelfImporter.Result result = LegadoShelfImporter.importFile(path);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    mBinding.loading.setVisibility(View.GONE);
                    String text = "导入书单：新增 " + result.added + "，更新 " + result.updated
                            + (result.skipped > 0 ? "，跳过 " + result.skipped + "（书源不存在）" : "");
                    toastLong(text);
                    refresh();
                });
            } catch (Throwable e) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    mBinding.loading.setVisibility(View.GONE);
                    toastLong("导入书单失败：" + (e.getMessage() == null
                            ? e.getClass().getSimpleName() : e.getMessage()));
                });
            }
        });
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
        // 这本书正在缓存 → 点按钮＝收尾：把正在缓存的这一章缓存完就停。
        // 别的书在缓存不影响这本书：不同书源可以再起一个缓存线程并行跑，同一书源会被 start() 拦住。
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
            new AlertDialog.Builder(this)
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
        if (!ReaderCacheSession.start(book.id, book.sourceId, total)) {
            // 这本书已在缓存，或它所属的书源已经有一个缓存任务在跑（同源并发容易被封）
            toast(ReaderCacheSession.isRunning(book.id)
                    ? R.string.reader_cache_running_short
                    : R.string.reader_cache_parallel_limit);
            return;
        }
        mAdapter.notifyDataSetChanged();
        startCachePolling();
        CACHE_EXECUTOR.execute(() -> {
            int done;
            String error = null;
            try {
                done = LegadoOfflineCache.cacheAll(book, (finished, count) -> {
                    ReaderCacheSession.update(book.id, finished, count);
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        mAdapter.notifyCache(book.id);
                    });
                    return true;
                });
            } catch (Throwable e) {
                done = LegadoOfflineCache.cachedCount(book.id);
                error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            }
            final int finished = done;
            final String failure = error;
            // 停止标记要在 finish() 之前取走：finish 会把它清掉
            final boolean stopped = ReaderCacheSession.stopRequested(book.id);
            ReaderCacheSession.finish(book.id);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                refresh();
                if (stopped) toast(getString(R.string.reader_cache_stopped, finished, total));
                else if (failure != null) toastLong(getString(R.string.reader_cache_failed, failure));
                else if (finished >= total) toast(getString(R.string.reader_cache_done, finished));
                else toastLong(getString(R.string.reader_cache_partial, finished, total));
            });
        });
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
