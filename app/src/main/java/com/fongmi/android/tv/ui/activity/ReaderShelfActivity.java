package com.fongmi.android.tv.ui.activity;

import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.Toast;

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
            String running = ReaderCacheSession.runningBookId();
            if (running == null) {
                // 缓存结束：把书架统计与「已缓存」标签落实下来，然后停止轮询
                pollingCache = false;
                if (!isFinishing() && !isDestroyed()) refresh();
                return;
            }
            if (mAdapter != null) mAdapter.notifyCache(running);
            mBinding.recycler.postDelayed(this, 600);
        }
    };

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
            Toast.makeText(this, R.string.reader_shelf_select_none, Toast.LENGTH_SHORT).show();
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
                        Toast.makeText(this, R.string.reader_shelf_deleted, Toast.LENGTH_SHORT).show();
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
                    Toast.makeText(this, getString(R.string.reader_shelf_import_failed, error), Toast.LENGTH_LONG).show();
                    return;
                }
                int chapters = 0;
                for (ReaderBook book : result.books()) chapters += book.chapterCount();
                Toast.makeText(this, getString(R.string.reader_shelf_import_result, result.books().size(), chapters), Toast.LENGTH_LONG).show();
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
                    Toast.makeText(this, text, Toast.LENGTH_LONG).show();
                    refresh();
                });
            } catch (Throwable e) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    mBinding.loading.setVisibility(View.GONE);
                    Toast.makeText(this, "导入书单失败：" + (e.getMessage() == null
                            ? e.getClass().getSimpleName() : e.getMessage()), Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void openSources() {
        startActivity(new Intent(this, LegadoSourceActivity.class));
    }

    private void openSearch() {
        if (LegadoSourceStore.get().count() == 0) {
            Toast.makeText(this, R.string.reader_source_no_source, Toast.LENGTH_SHORT).show();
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
                    Toast.makeText(this, getString(R.string.reader_source_import_result,
                            result.added, result.updated, result.skipped), Toast.LENGTH_LONG).show();
                    openSources();
                });
            } catch (Throwable e) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    mBinding.loading.setVisibility(View.GONE);
                    Toast.makeText(this, getString(R.string.reader_source_import_failed,
                            e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()), Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    @Override
    public void onCacheClick(ReaderBook book) {
        if (book == null || !book.isLegado()) return;
        if (ReaderCacheSession.isRunning()) {
            Toast.makeText(this, R.string.reader_cache_running_short, Toast.LENGTH_SHORT).show();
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
        Toast.makeText(this, "已清除缓存", Toast.LENGTH_SHORT).show();
        refresh();
    }

    /**
     * 整本缓存。进度不再走共用 loading 遮罩：进度条画在书架列表的那颗缓存按钮里，
     * 由 {@link ReaderCacheSession} 记在进程内，切走 App、息屏回来照旧能看到缓存到第几章。
     */
    private void cacheAll(ReaderBook book) {
        int total = book.chapterCount();
        if (total <= 0) {
            Toast.makeText(this, R.string.reader_shelf_cache_empty, Toast.LENGTH_SHORT).show();
            return;
        }
        if (LegadoOfflineCache.cachedCount(book.id) >= total) {
            Toast.makeText(this, R.string.reader_cache_full, Toast.LENGTH_SHORT).show();
            refresh();
            return;
        }
        ReaderCacheSession.start(book.id, total);
        mAdapter.notifyDataSetChanged();
        startCachePolling();
        IMPORT_EXECUTOR.execute(() -> {
            int done;
            String error = null;
            try {
                done = LegadoOfflineCache.cacheAll(book, (finished, count) -> {
                    ReaderCacheSession.update(finished, count);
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
            ReaderCacheSession.finish();
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                refresh();
                if (failure != null) Toast.makeText(this, getString(R.string.reader_cache_failed, failure), Toast.LENGTH_LONG).show();
                else if (finished >= total) Toast.makeText(this, getString(R.string.reader_cache_done, finished), Toast.LENGTH_SHORT).show();
                else Toast.makeText(this, getString(R.string.reader_cache_partial, finished, total), Toast.LENGTH_LONG).show();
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
                    Toast.makeText(this, R.string.reader_shelf_deleted, Toast.LENGTH_SHORT).show();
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
            Toast.makeText(this, R.string.reader_source_no_source, Toast.LENGTH_SHORT).show();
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
                    Toast.makeText(this, e.getMessage() == null ? "目录读取失败" : e.getMessage(),
                            Toast.LENGTH_LONG).show();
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
