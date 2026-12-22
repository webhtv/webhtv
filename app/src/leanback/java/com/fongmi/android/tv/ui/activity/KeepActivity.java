package com.fongmi.android.tv.ui.activity;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.Product;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.bean.Keep;
import com.fongmi.android.tv.databinding.ActivityKeepBinding;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.ui.adapter.KeepAdapter;
import com.fongmi.android.tv.ui.base.BaseActivity;
import com.fongmi.android.tv.ui.custom.FocusRestorer;
import com.fongmi.android.tv.ui.custom.GridRowWrap;
import com.fongmi.android.tv.ui.custom.SpaceItemDecoration;
import com.fongmi.android.tv.theme.WebHtvAlertDialogBuilder;
import com.fongmi.android.tv.utils.Notify;

import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

public class KeepActivity extends BaseActivity implements KeepAdapter.OnClickListener {

    private ActivityKeepBinding mBinding;
    private KeepAdapter mAdapter;
    private final FocusRestorer mFocusRestorer = new FocusRestorer();
    private boolean initialFocusDone;

    public static void start(Activity activity) {
        activity.startActivity(new Intent(activity, KeepActivity.class));
    }

    @Override
    protected ViewBinding getBinding() {
        return mBinding = ActivityKeepBinding.inflate(getLayoutInflater());
    }

    @Override
    protected void initView(Bundle savedInstanceState) {
        setEmptyContent();
        setRecyclerView();
        getKeep();
        mBinding.btnLock.setOnClickListener(v -> onLock());
        mBinding.btnDelete.setOnClickListener(v -> onDelete());
        mBinding.btnClear.setOnClickListener(v -> onClear());
    }

    private void onDelete() {
        // 锁定模式下按删除＝退出锁定、进入删除；两种模式互斥。
        if (mAdapter.isLock()) {
            mAdapter.setLock(false);
            if (mAdapter.getItemCount() > 0) mAdapter.setDelete(true);
        } else if (mAdapter.isDelete()) {
            new WebHtvAlertDialogBuilder(this)
                .setTitle(R.string.dialog_delete_record)
                .setMessage(R.string.dialog_delete_keep)
                .setNegativeButton(R.string.dialog_negative, null)
                .setPositiveButton(R.string.dialog_positive, (dialog, which) -> clearAll())
                .show();
        } else if (mAdapter.getItemCount() > 0) {
            mAdapter.setDelete(true);
        }
    }

    private void onClear() {
        if (mAdapter.getItemCount() > 0) {
            new WebHtvAlertDialogBuilder(this)
                .setTitle(R.string.dialog_clear_keep)
                .setMessage(R.string.dialog_clear_keep_message)
                .setNegativeButton(R.string.dialog_negative, null)
                .setPositiveButton(R.string.dialog_positive, (dialog, which) -> clearAll())
                .show();
        }
    }

    private void onLock() {
        if (mAdapter.getItems().isEmpty()) return;
        mFocusRestorer.cancel();
        if (mAdapter.isDelete()) mAdapter.setDelete(false);
        mAdapter.setLock(!mAdapter.isLock());
        restoreFocus(focusedPosition() >= 0 ? focusedPosition() : 0);
    }

    /** 清空：跳过锁定项；跳过了几条就提示几条。 */
    private void clearAll() {
        int skipped = Keep.deleteUnlocked();
        mAdapter.setDelete(false);
        getKeep();
        if (skipped > 0) Notify.show(getString(R.string.lock_clear_skipped, skipped));
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        // 收藏列表和首页分类页一致：行首再按左、行尾再按右都环跳到同一行另一端。
        if (mAdapter != null && GridRowWrap.handle(mBinding.recycler, Product.getColumn(), event)) return true;
        return super.dispatchKeyEvent(event);
    }

    /**
     * 空态内容：设计文档 §9.9 要求「标题 + 解释 + 一个主动作」。
     *
     * <p>收藏页是最典型的空态——用户第一次进来时列表必为空，此前的实现只有一句
     * {@code error_empty}（「这里什麽都没有」），既不解释为什么空，也不给出下一步。
     */
    private void setEmptyContent() {
        mBinding.progressLayout.setEmptyContent(
                R.string.keep_empty_title,
                R.string.keep_empty_description,
                R.string.keep_empty_action,
                view -> goHome());
    }

    /** 空态主按钮：回点播首页去挑一部。与 LiveActivity/VideoActivity 的回首页写法一致。 */
    private void goHome() {
        startActivity(HomeEntryActivity.intent(this).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
    }

    private void setRecyclerView() {
        mBinding.recycler.setHasFixedSize(true);
        mBinding.recycler.setItemAnimator(null);
        mBinding.recycler.setAdapter(mAdapter = new KeepAdapter(this));
        // 列表数量变化后统一驱动状态机（BaseDiffAdapter 的钩子）：注册一次，之后无论从哪条
        // 路径改动列表（单条删除、删除全部、刷新）状态都会跟着列表走，宿主不可能再忘。
        mAdapter.setOnCountChanged(count -> mBinding.progressLayout.showContent(true, count));
        mBinding.recycler.setLayoutManager(new GridLayoutManager(this, Product.getColumn()));
        mBinding.recycler.addItemDecoration(new SpaceItemDecoration(Product.getColumn(), 16));
    }

    private void getKeep() {
        int position = focusedPosition();
        Keep focused = position < 0 || position >= mAdapter.getItemCount() ? null : mAdapter.getItem(position);
        mAdapter.setItems(Keep.getVod(), () -> {
            if (mAdapter.getItemCount() == 0) {
                mAdapter.setDelete(false);
            } else if (focused != null) {
                restoreFocus(mAdapter.getItems().indexOf(focused) >= 0
                        ? mAdapter.getItems().indexOf(focused)
                        : FocusRestorer.nextPosition(position, mAdapter.getItemCount(), Product.getColumn()));
            } else if (!initialFocusDone) {
                // 首次进入且收藏非空：焦点交给第一项，不要落在右上角删除按钮。
                initialFocusDone = true;
                restoreFocus(0);
            }
        });
    }

    private int focusedPosition() {
        if (isFinishing() || isDestroyed() || !mBinding.recycler.hasFocus()) return RecyclerView.NO_POSITION;
        View focus = mBinding.recycler.getFocusedChild();
        return focus == null ? RecyclerView.NO_POSITION : mBinding.recycler.getChildAdapterPosition(focus);
    }

    private void restoreFocus(int position) {
        if (isFinishing() || isDestroyed()) return;
        mFocusRestorer.restore(mBinding.recycler, position);
    }

    private void loadConfig(Config config, Keep item) {
        VodConfig.load(config, new Callback() {
            @Override
            public void success() {
                VideoActivity.start(getActivity(), item.getSiteKey(), item.getVodId(), item.getVodName(), item.getVodPic());
            }

            @Override
            public void error(String msg) {
                Notify.show(msg);
                // 设计文档 §9.9：错误态要给出「错误色 + 原因 + 重试动作」。
                // 改动前这里只弹一个会消失的吐司，页面没有任何变化——用户既不知道原因会
                // 停留多久，也没有重试入口（只能再点一次卡片，但卡片看起来毫无反应）。
                // 重试直接复用同一条加载路径，所以重试成功与首次成功的行为完全一致。
                mBinding.progressLayout.showError(
                        R.string.error_config_load,
                        msg,
                        R.string.error_retry,
                        view -> {
                            mBinding.progressLayout.showProgress();
                            loadConfig(config, item);
                        });
            }
        });
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onRefreshEvent(RefreshEvent event) {
        if (event.getType() == RefreshEvent.Type.KEEP) getKeep();
    }

    @Override
    public void onItemClick(Keep item) {
        // 收藏点播直接进全屏，绑定到这一条 key+id，换配置/异步加载配置后仍然有效。
        VideoActivity.requestFullscreenFor(item.getSiteKey(), item.getVodId(), item.getVodName());
        Config config = Config.find(item.getCid());
        if (config == null) CollectActivity.start(this, item.getVodName());
        else if (item.getCid() != VodConfig.getCid()) loadConfig(config, item);
        else VideoActivity.start(this, item.getSiteKey(), item.getVodId(), item.getVodName(), item.getVodPic());
    }

    @Override
    public void onItemLock(Keep item) {
        item.setLocked(!item.isLocked());
        item.save();
        int index = mAdapter.getItems().indexOf(item);
        mAdapter.notifyItemChanged(index < 0 ? 0 : index);
        restoreFocus(index < 0 ? 0 : index);
    }

    @Override
    public void onItemDelete(Keep item) {
        if (item.isLocked()) {
            Notify.show(getString(R.string.toast_unlock_first));
            return;
        }
        mAdapter.remove(item.delete(), () -> {
            // 状态由 BaseDiffAdapter 的 setOnCountChanged 钩子统一驱动，这里不再手写——
            // 「手写」正是此前漏掉删除全部那条路径的原因。
            if (mAdapter.getItemCount() == 0) mAdapter.setDelete(false);
        });
    }

    @Override
    public boolean onLongClick() {
        mFocusRestorer.cancel();
        if (mAdapter.isLock()) mAdapter.setLock(false);
        mAdapter.setDelete(!mAdapter.isDelete());
        return true;
    }

    @Override
    protected void onBackInvoked() {
        mFocusRestorer.cancel();
        if (mAdapter.isLock()) mAdapter.setLock(false);
        else if (mAdapter.isDelete()) mAdapter.setDelete(false);
        else super.onBackInvoked();
    }
}
