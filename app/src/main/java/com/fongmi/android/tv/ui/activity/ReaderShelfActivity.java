package com.fongmi.android.tv.ui.activity;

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
import com.fongmi.android.tv.ui.adapter.ReaderBookAdapter;
import com.fongmi.android.tv.ui.base.BaseActivity;
import com.fongmi.android.tv.ui.novel.ReaderHistory;
import com.fongmi.android.tv.ui.web.WebReaderActivity;
import com.fongmi.android.tv.theme.WebHtvAlertDialogBuilder;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 书架：列出本地导入的小说，导入入口走现有文件选择器，打开书籍走阅读器。 */
public class ReaderShelfActivity extends BaseActivity implements ReaderBookAdapter.OnClickListener {

    private static final int REQUEST_PICK_FILE = 1001;
    private static final ExecutorService IMPORT_EXECUTOR = Executors.newSingleThreadExecutor();

    private ActivityReaderShelfBinding mBinding;
    private ReaderBookAdapter mAdapter;
    private int importPercent = -1;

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
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 从阅读器返回时刷新「读至第几章」，否则列表还是打开前的进度。
        if (mAdapter != null) refresh();
    }

    private void refresh() {
        List<ReaderBook> books = ReaderBookStore.get().recent(500);
        mAdapter.setItems(books);
        mBinding.empty.setVisibility(books.isEmpty() ? View.VISIBLE : View.GONE);
        mBinding.loading.setVisibility(View.GONE);
        mBinding.recycler.post(() -> {
            if (!books.isEmpty()) {
                View first = mBinding.recycler.getLayoutManager() == null ? null
                        : ((LinearLayoutManager) mBinding.recycler.getLayoutManager()).findViewByPosition(0);
                if (first != null) first.requestFocus();
            } else {
                mBinding.importBook.requestFocus();
            }
        });
    }

    private void pickFile() {
        // 复用现有文件页：电视/手机都返回选中文件的 URI，不新增第二套文件浏览逻辑。
        startActivityForResult(new Intent(this, FileActivity.class), REQUEST_PICK_FILE);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_PICK_FILE || resultCode != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null || uri.getPath() == null) return;
        importFile(uri.getPath());
    }

    private void importFile(String path) {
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

    @Override
    public void onDeleteClick(ReaderBook book) {
        if (book == null) return;
        String title = book.title == null || book.title.isEmpty() ? getString(R.string.reader_shelf_untitled) : book.title;
        new WebHtvAlertDialogBuilder(this)
                .setTitle(R.string.reader_shelf_delete)
                .setMessage(getString(R.string.reader_shelf_delete_message, title))
                .setNegativeButton(R.string.dialog_cancel, null)
                .setPositiveButton(R.string.reader_shelf_delete, (dialog, which) -> {
                    ReaderHistory.deleteBook(book);
                    refresh();
                    Toast.makeText(this, R.string.reader_shelf_deleted, Toast.LENGTH_SHORT).show();
                })
                .show();
    }

    @Override
    public void onItemClick(ReaderBook book) {
        if (book == null) return;
        ReaderBookStore.get().markOpen(book.id);
        Intent intent = new Intent(this, WebReaderActivity.class);
        intent.putExtra(WebReaderActivity.EXTRA_READER_BOOK_ID, book.id);
        intent.putExtra(WebReaderActivity.EXTRA_READER_CHAPTER, book.lastChapter);
        startActivity(intent);
    }
}
