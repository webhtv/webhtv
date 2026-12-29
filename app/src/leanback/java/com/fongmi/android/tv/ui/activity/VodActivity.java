package com.fongmi.android.tv.ui.activity;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.leanback.widget.OnChildViewHolderSelectedListener;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewbinding.ViewBinding;
import androidx.viewpager.widget.ViewPager;

import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Cache;
import com.fongmi.android.tv.bean.Class;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.databinding.ActivityVodBinding;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.model.SiteViewModel;
import com.fongmi.android.tv.ui.adapter.CategoryPagerAdapter;
import com.fongmi.android.tv.ui.adapter.TypeAdapter;
import com.fongmi.android.tv.ui.base.BaseActivity;
import com.fongmi.android.tv.ui.fragment.FolderFragment;
import com.fongmi.android.tv.utils.KeyUtil;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.ResUtil;

import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import java.util.Objects;
import java.util.Optional;

public class VodActivity extends BaseActivity implements TypeAdapter.OnClickListener, FolderFragment.FilterHost, FolderFragment.CategoryEdgeHost {

    private ActivityVodBinding mBinding;
    private TypeAdapter mAdapter;
    private View mOldView;
    private boolean mPendingCategoryFocus;
    private int focusGeneration;
    private Runnable mPendingCategoryFocusRunnable;
    private final Runnable mSelectPage = this::selectPage;

    public static void start(Activity activity, Result result) {
        startHome(activity, VodConfig.get().getHome().getKey(), result, 0);
    }

    public static void startHome(Activity activity, String key, Result result, int position) {
        start(activity, key, result, position, true);
    }

    public static void start(Activity activity, String key, Result result) {
        start(activity, key, result, 0);
    }

    public static void start(Activity activity, String key, Result result, int position) {
        start(activity, key, result, position, false);
    }

    private static void start(Activity activity, String key, Result result, int position, boolean home) {
        start(activity, key, result, position, home, -1, null, -1);
    }

    public static void start(Activity activity, String key, Result result, int position, int historyResumeCid, String historyResumeKey, int historyResumeTargetCid) {
        start(activity, key, result, position, false, historyResumeCid, historyResumeKey, historyResumeTargetCid);
    }

    private static void start(Activity activity, String key, Result result, int position, boolean home, int historyResumeCid, String historyResumeKey, int historyResumeTargetCid) {
        // 海阔视图没有「整页 Activity」这一档了：它内嵌在首页列表区域里，由首页自己挂面板。
        // 这里以前会把入口换成独立整页的海阔视图，等于同一份页面开两处，返回还得按两次。
        if (result == null || result.getTypes().isEmpty()) return;
        Intent intent = new Intent(activity, VodActivity.class);
        intent.putExtra("key", key);
        intent.putExtra("home", home);
        intent.putExtra("result", result);
        intent.putExtra("position", Math.max(position, 0));
        intent.putExtra("historyResumeCid", historyResumeCid);
        intent.putExtra("historyResumeKey", historyResumeKey);
        intent.putExtra("historyResumeTargetCid", historyResumeTargetCid);
        activity.startActivity(intent);
    }

    private String getKey() {
        return getIntent().getStringExtra("key");
    }

    private Result getResult() {
        return getIntent().getParcelableExtra("result");
    }

    private int getHistoryResumeCid() {
        return getIntent().getIntExtra("historyResumeCid", -1);
    }

    private String getHistoryResumeKey() {
        return getIntent().getStringExtra("historyResumeKey");
    }

    private int getHistoryResumeTargetCid() {
        return getIntent().getIntExtra("historyResumeTargetCid", -1);
    }

    private int getPosition() {
        return Math.min(getIntent().getIntExtra("position", 0), Math.max(mAdapter.getItemCount() - 1, 0));
    }

    private boolean hasCategories() {
        return mAdapter != null && mAdapter.getItemCount() > 0 && mBinding.pager.getAdapter() != null;
    }

    private Class getType() {
        if (!hasCategories()) return null;
        int position = mBinding.pager.getCurrentItem();
        return position >= 0 && position < mAdapter.getItemCount() ? mAdapter.get(position) : null;
    }

    private boolean hasCategory(Class item, int position) {
        return item != null && hasCategories() && position >= 0 && position < mAdapter.getItemCount() && mAdapter.get(position) == item;
    }

    private FolderFragment getFragment() {
        return (FolderFragment) mBinding.pager.getAdapter().instantiateItem(mBinding.pager, mBinding.pager.getCurrentItem());
    }

    @Override
    protected ViewBinding getBinding() {
        return mBinding = ActivityVodBinding.inflate(getLayoutInflater());
    }

    @Override
    protected void initView(Bundle savedInstanceState) {
        setViewModel();
        setRecyclerView();
        setTypes();
        setPager();
        if (hasCategories()) selectCategory(getPosition());
    }

    private void setViewModel() {
        new ViewModelProvider(this).get(SiteViewModel.class).getAction().observe(this, result -> Notify.show(result.getMsg()));
    }

    @Override
    protected void initEvent() {
        mBinding.recycler.setOnFocusChangeListener((view, hasFocus) -> {
            if (!hasFocus) invalidatePendingFocusRequests();
        });
        mBinding.pager.addOnPageChangeListener(new ViewPager.SimpleOnPageChangeListener() {
            @Override
            public void onPageSelected(int position) {
                if (!hasCategories() || position < 0 || position >= mAdapter.getItemCount()) return;
                mBinding.recycler.setSelectedPosition(position);
                if (mPendingCategoryFocus) {
                    mPendingCategoryFocus = false;
                    final int generation = focusGeneration;
                    mPendingCategoryFocusRunnable = () -> {
                        if (generation != focusGeneration) return;
                        mPendingCategoryFocusRunnable = null;
                        if (isFinishing() || isDestroyed() || mBinding.pager.getCurrentItem() != position) return;
                        // A newly loaded page may have no cards yet; the host must reveal its header.
                        mBinding.recycler.setVisibility(View.VISIBLE);
                        mBinding.recycler.requestFocus();
                        getFragment().scrollContentToTop(generation);
                        mBinding.recycler.setSelectedPosition(position, holder -> {
                            if (generation != focusGeneration || !mBinding.recycler.hasFocus()) return;
                            if (mBinding.pager.getCurrentItem() == position && mBinding.recycler.getSelectedPosition() == position) holder.itemView.requestFocus();
                        });
                    };
                    mBinding.recycler.post(mPendingCategoryFocusRunnable);
                    return;
                }
                invalidatePendingFocusRequests();
                mBinding.recycler.requestFocus();
            }
        });
        mBinding.recycler.addOnChildViewHolderSelectedListener(new OnChildViewHolderSelectedListener() {
            @Override
            public void onChildViewHolderSelected(@NonNull RecyclerView parent, @Nullable RecyclerView.ViewHolder child, int position, int subposition) {
                onChildSelected(child);
            }
        });
    }

    private void setRecyclerView() {
        mBinding.recycler.requestFocus();
        mBinding.recycler.setHorizontalSpacing(ResUtil.dp2px(16));
        mBinding.recycler.setRowHeight(ViewGroup.LayoutParams.WRAP_CONTENT);
        mBinding.recycler.setAdapter(mAdapter = new TypeAdapter(this));
    }

    private void setTypes() {
        mAdapter.addAll(getResult().getTypes());
    }

    private void setPager() {
        mBinding.pager.setAdapter(new PageAdapter(getSupportFragmentManager()));
    }

    private void selectCategory(int position) {
        mBinding.pager.setCurrentItem(position);
        mBinding.recycler.setSelectedPosition(position);
    }

    private void onChildSelected(@Nullable RecyclerView.ViewHolder child) {
        clearCategorySelection();
        if (!hasCategories()) return;
        if ((mOldView = child != null ? child.itemView : null) == null) return;
        mOldView.setSelected(true);
        mBinding.recycler.postDelayed(mSelectPage, 100);
    }

    private void clearCategorySelection() {
        mBinding.recycler.removeCallbacks(mSelectPage);
        if (mOldView != null) mOldView.setSelected(false);
        mOldView = null;
    }

    private void selectPage() {
        int position = mBinding.recycler.getSelectedPosition();
        if (hasCategories() && position >= 0 && position < mAdapter.getItemCount()) mBinding.pager.setCurrentItem(position);
    }

    private void applyHomeContent(Result result) {
        clearCategorySelection();
        if (mBinding.pager.getAdapter() instanceof CategoryPagerAdapter adapter) adapter.clearPages(mBinding.pager);
        getIntent().putExtra("result", result);
        getIntent().putExtra("position", 0);
        Cache.clear().put(result);
        setTypes();
        setPager();
        if (hasCategories()) selectCategory(0);
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onHomeContentLoaded(RefreshEvent.HomeContentLoaded event) {
        if (getIntent().getBooleanExtra("home", false) && Objects.equals(event.siteKey(), getKey())) applyHomeContent(event.result());
    }

    private boolean isFilterVisible() {
        return Optional.ofNullable(getType()).map(Class::getFilter).orElse(false);
    }

    private void updateFilter() {
        Optional.ofNullable(getType()).ifPresent(this::updateFilter);
    }

    private void updateFilter(Class item) {
        int position = mAdapter.indexOf(item);
        if (!hasCategory(item, position)) return;
        item.setFilter(!item.getFilter());
        getFragment().toggleFilter(item.getFilter());
        mAdapter.notifyItemRangeChanged(position, 1);
    }

    @Override
    public void closeFilter() {
        if (hasCategories() && isFilterVisible()) updateFilter();
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onRefreshEvent(RefreshEvent event) {
        if (hasCategories() && event.getType() == RefreshEvent.Type.CATEGORY) getFragment().onRefresh();
    }

    @Override
    public void onItemClick(Class item) {
        invalidatePendingFocusRequests();
        int position = mAdapter.indexOf(item);
        // 与真实遥控器一致：第一次"点/按"只是选中这个分类，再点一次才切筛选面板。
        // 真实遥控器第一次按是先由框架把焦点移到这个标签（聚焦即切分类），第二次按才触发 click；
        // 触摸没有"先移焦点"这一步（触屏模式下标签不参与触摸取焦），单击就直接走 click、
        // 一上来就把筛选展开了（用户报告"第一次单击成了展开筛选"）。这里补上这一步。
        if (position >= 0 && position != mBinding.recycler.getSelectedPosition()) {
            mBinding.recycler.setSelectedPosition(position);
            return;
        }
        updateFilter(item);
    }

    @Override
    public void onRefresh(Class item) {
        if (hasCategory(item, mAdapter.indexOf(item))) getFragment().onRefresh();
    }

    @Override
    public void onLongPress(Class item) {
        if (item == null || mAdapter.indexOf(item) != mBinding.pager.getCurrentItem()) return;
        invalidatePendingFocusRequests();
        FolderFragment fragment = getFragment();
        if (fragment != null) fragment.resetFilter();
    }

    @Override
    public void onCategoryContentHorizontalEdge(Class item, int contentRow, boolean towardEnd) {
        int position = mAdapter.indexOf(item);
        int target = position + (towardEnd ? 1 : -1);
        if (position != mBinding.pager.getCurrentItem() || contentRow < 0 || target < 0 || target >= mAdapter.getItemCount()) return;
        invalidatePendingFocusRequests();
        mPendingCategoryFocus = true;
        mBinding.pager.setCurrentItem(target);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (!hasCategories()) return super.dispatchKeyEvent(event);
        if (KeyUtil.isMenuKey(event)) updateFilter();
        if (KeyUtil.isActionDown(event) && KeyUtil.isDownKey(event) && mBinding.recycler.hasFocus()) return requestContentFocus();
        return super.dispatchKeyEvent(event);
    }

    private boolean requestContentFocus() {
        invalidatePendingFocusRequests();
        FolderFragment fragment = getFragment();
        return fragment != null && fragment.requestContentFocus();
    }

    private int invalidatePendingFocusRequests() {
        focusGeneration++;
        if (mBinding != null) {
            mBinding.recycler.removeCallbacks(mSelectPage);
            if (mPendingCategoryFocusRunnable != null) mBinding.recycler.removeCallbacks(mPendingCategoryFocusRunnable);
        }
        mPendingCategoryFocusRunnable = null;
        mPendingCategoryFocus = false;
        return focusGeneration;
    }

    @Override
    protected void onBackInvoked() {
        invalidatePendingFocusRequests();
        if (!hasCategories()) super.onBackInvoked();
        else if (isFilterVisible()) updateFilter();
        else if (getFragment().canBack()) getFragment().goBack();
        else super.onBackInvoked();
    }

    @Override
    protected void onPause() {
        invalidatePendingFocusRequests();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        invalidatePendingFocusRequests();
        super.onDestroy();
    }

    class PageAdapter extends CategoryPagerAdapter {

        public PageAdapter(@NonNull FragmentManager fm) {
            super(fm);
        }

        @NonNull
        @Override
        public Fragment getItem(int position) {
            Class type = mAdapter.get(position);
            return FolderFragment.newInstance(getKey(), type, getHistoryResumeCid(), getHistoryResumeKey(), getHistoryResumeTargetCid());
        }

        @Override
        public int getCount() {
            return mAdapter.getItemCount();
        }
    }
}
