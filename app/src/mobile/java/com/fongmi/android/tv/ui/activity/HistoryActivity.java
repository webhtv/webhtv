package com.fongmi.android.tv.ui.activity;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.Toolbar;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.Product;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.databinding.ActivityHistoryBinding;
import com.fongmi.android.tv.event.ConfigEvent;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.theme.WebHtvAlertDialogBuilder;
import com.fongmi.android.tv.ui.adapter.HistoryAdapter;
import com.fongmi.android.tv.ui.base.BaseActivity;
import com.fongmi.android.tv.ui.dialog.SyncDialog;
import com.fongmi.android.tv.ui.novel.ReaderHistory;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.MobileWindow;

import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

public class HistoryActivity extends BaseActivity implements HistoryAdapter.OnClickListener {

    private ActivityHistoryBinding mBinding;
    private HistoryAdapter mAdapter;

    public static void start(Activity activity) {
        activity.startActivity(new Intent(activity, HistoryActivity.class));
    }

    @Override
    protected ViewBinding getBinding() {
        return mBinding = ActivityHistoryBinding.inflate(getLayoutInflater());
    }

    @Override
    public void setSupportActionBar(@Nullable Toolbar toolbar) {
        super.setSupportActionBar(toolbar);
        getSupportActionBar().setDisplayHomeAsUpEnabled(true);
    }

    @Override
    protected void initView(Bundle savedInstanceState) {
        setSupportActionBar(mBinding.toolbar);
        setEmptyContent();
        setRecyclerView();
        getHistory();
    }

    /**
     * 空态内容：设计文档 §9.9 要求「标题 + 解释 + 一个主动作」。
     *
     * <p>历史页与收藏页一样，新用户第一次进来时必为空。改动前只有一句
     * {@code error_empty}（「这里什麽都没有 👀」），既不解释为什么空，也不给出下一步。
     */
    private void setEmptyContent() {
        mBinding.progressLayout.setEmptyContent(
                R.string.history_empty_title,
                R.string.history_empty_description,
                R.string.history_empty_action,
                view -> goHome());
    }

    /** 空态主按钮：回点播首页去挑一部。与收藏页/播放页的回首页写法一致。 */
    private void goHome() {
        startActivity(new Intent(this, HomeActivity.class).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
    }

    private void setRecyclerView() {
        int column = MobileWindow.isWide(this) ? Product.getColumn(this) : 3;
        mBinding.recycler.setHasFixedSize(true);
        mBinding.recycler.setLayoutManager(new GridLayoutManager(this, column));
        mBinding.recycler.setAdapter(mAdapter = new HistoryAdapter(this));
        // 列表数量变化后统一驱动状态机（BaseDiffAdapter 的钩子）：注册一次，之后无论从哪条
        // 路径改动列表（单条删除、删除全部、刷新）状态都会跟着列表走，宿主不可能再忘。
        mAdapter.setOnCountChanged(count -> mBinding.progressLayout.showContent(true, count));
        mBinding.recycler.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(@NonNull RecyclerView recyclerView, int newState) {
                recyclerView.post(() -> {
                    if (newState == RecyclerView.SCROLL_STATE_IDLE) updateMarquee();
                    else mAdapter.setMarqueeRange(RecyclerView.NO_POSITION, RecyclerView.NO_POSITION);
                });
            }
        });
        mAdapter.setSize(Product.getSpec(this, column));
    }

    private void getHistory() {
        mAdapter.setItems(History.getForDisplay(), (hasChange) -> {
            if (hasChange) mBinding.recycler.scrollToPosition(0);
            mBinding.recycler.post(this::updateMarquee);
        });
    }

    private void updateMarquee() {
        if (mBinding.recycler.getScrollState() != RecyclerView.SCROLL_STATE_IDLE) {
            mAdapter.setMarqueeRange(RecyclerView.NO_POSITION, RecyclerView.NO_POSITION);
            return;
        }
        int[] range = findMarqueeRange(mBinding.recycler);
        mAdapter.setMarqueeRange(range[0], range[1]);
    }

    private int[] findMarqueeRange(RecyclerView recyclerView) {
        int first = RecyclerView.NO_POSITION;
        int last = RecyclerView.NO_POSITION;
        int top = recyclerView.getPaddingTop();
        int bottom = recyclerView.getHeight() - recyclerView.getPaddingBottom();
        for (int i = 0; i < recyclerView.getChildCount(); i++) {
            View child = recyclerView.getChildAt(i);
            View info = child.findViewById(R.id.history_info);
            int infoTop = child.getTop() + info.getTop();
            int infoBottom = child.getTop() + info.getBottom();
            if (infoBottom <= top || infoTop >= bottom) continue;
            int position = recyclerView.getChildAdapterPosition(child);
            if (position == RecyclerView.NO_POSITION) continue;
            first = first == RecyclerView.NO_POSITION ? position : Math.min(first, position);
            last = Math.max(last, position);
        }
        return new int[]{first, last};
    }

    private void onSync() {
        SyncDialog.create().history().show(this);
    }

    private void onDelete() {
        if (mAdapter.isLock()) {
            // 删除按钮在锁定模式下按下＝退出锁定、进入删除，两种模式互斥。
            mAdapter.setLock(false);
            if (mAdapter.getItemCount() > 0) mAdapter.setDelete(true);
        } else if (mAdapter.isDelete()) {
            new WebHtvAlertDialogBuilder(this).setTitle(R.string.dialog_delete_record).setMessage(Setting.isGlobalHistoryEnabled() ? R.string.dialog_delete_global_history : R.string.dialog_delete_history).setNegativeButton(R.string.dialog_negative, null).setPositiveButton(R.string.dialog_positive, (dialog, which) -> clearAll()).show();
        } else if (mAdapter.getItemCount() > 0) {
            mAdapter.setDelete(true);
        }
    }

    private void onLock() {
        if (mAdapter.getItems().isEmpty()) return;
        if (mAdapter.isDelete()) mAdapter.setDelete(false);
        mAdapter.setLock(!mAdapter.isLock());
    }

    /** 清空：跳过锁定项，不打断用户；跳过了就提示跳过了几条。 */
    private void clearAll() {
        int skipped = History.deleteUnlockedForDisplay();
        mAdapter.setDelete(false);
        getHistory();
        if (skipped > 0) Notify.show(getString(R.string.lock_clear_skipped, skipped));
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onConfigEvent(ConfigEvent event) {
        if (event.isVod() && mAdapter != null) {
            mAdapter.notifyDataSetChanged();
        }
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onRefreshEvent(RefreshEvent event) {
        if (event.getType().equals(RefreshEvent.Type.HISTORY)) getHistory();
    }

    @Override
    public void onItemClick(History item) {
        // 本地书架历史直接回阅读器；不能先绑定视频全屏请求，否则会误走播放器。
        if (ReaderHistory.openLocal(this, item)) return;
        // 历史点播直接进全屏：请求按 key+id 绑定这一条，续播路由改道到 TMDB 详情/搜索/阅读器时不会误伤别的视频。
        VideoActivity.requestFullscreenFor(item.getSiteKey(), item.getVodId(), item.getVodName());
        HistoryResumeCoordinator.open(this, item);
    }

    @Override
    public void onItemLock(History item) {
        // 锁定模式下点一下＝切换锁定状态，不弹确认；库里同一 TMDB 身份的记录一起锁。
        item.applyLocked(!item.isLocked());
        mAdapter.notifyDataSetChanged();
        mBinding.recycler.post(this::updateMarquee);
    }

    @Override
    public void onItemDelete(History item) {
        if (item.isLocked()) {
            Notify.show(getString(R.string.toast_unlock_first));
            return;
        }
        mAdapter.remove(item.deleteDisplayItem(), () -> {
            if (mAdapter.getItemCount() == 0) mAdapter.setDelete(false);
            mBinding.recycler.post(this::updateMarquee);
        });
    }

    @Override
    public boolean onLongClick() {
        if (mAdapter.isLock()) mAdapter.setLock(false);
        mAdapter.setDelete(!mAdapter.isDelete());
        return true;
    }

    private void onClear() {
        if (mAdapter.getItemCount() > 0) {
            new WebHtvAlertDialogBuilder(this).setTitle(R.string.dialog_clear_history).setMessage(R.string.dialog_clear_history_message).setNegativeButton(R.string.dialog_negative, null).setPositiveButton(R.string.dialog_positive, (dialog, which) -> clearAll()).show();
        }
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.menu_history, menu);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        if (item.getItemId() == android.R.id.home) onBackInvoked();
        else if (item.getItemId() == R.id.delete) onDelete();
        else if (item.getItemId() == R.id.clear) onClear();
        else if (item.getItemId() == R.id.sync) onSync();
        else if (item.getItemId() == R.id.report) onReport();
        else if (item.getItemId() == R.id.lock) onLock();
        return super.onOptionsItemSelected(item);
    }

    private void onReport() {
        com.fongmi.android.tv.ui.dialog.ViewingReportRangeDialog.create(this)
                .callback(range -> com.fongmi.android.tv.ui.activity.ViewingReportActivity.start(this, range))
                .show();
    }

    @Override
    protected void onBackInvoked() {
        if (mAdapter.isLock()) mAdapter.setLock(false);
        else if (mAdapter.isDelete()) mAdapter.setDelete(false);
        else super.onBackInvoked();
    }
}
