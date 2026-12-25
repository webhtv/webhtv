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
import com.fongmi.android.tv.ui.custom.RecyclerSafe;
import com.fongmi.android.tv.ui.fragment.FolderFragment;
import com.fongmi.android.tv.utils.KeyUtil;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.ResUtil;

import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import java.util.Objects;
import java.util.Optional;

public class VodActivity extends BaseActivity implements TypeAdapter.OnClickListener {

    private ActivityVodBinding mBinding;
    private TypeAdapter mAdapter;
    private View mOldView;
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
        if (result == null || result.getTypes().isEmpty()) return;
        Intent intent = new Intent(activity, VodActivity.class);
        intent.putExtra("key", key);
        intent.putExtra("home", home);
        intent.putExtra("result", result);
        intent.putExtra("position", Math.max(position, 0));
        activity.startActivity(intent);
    }

    private String getKey() {
        return getIntent().getStringExtra("key");
    }

    private Result getResult() {
        return getIntent().getParcelableExtra("result");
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
        mBinding.pager.addOnPageChangeListener(new ViewPager.SimpleOnPageChangeListener() {
            @Override
            public void onPageSelected(int position) {
                if (!hasCategories() || position < 0 || position >= mAdapter.getItemCount()) return;
                mBinding.recycler.setSelectedPosition(position);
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
        RecyclerSafe.run(mBinding.recycler, () -> {
            int idx = mAdapter.indexOf(item);
            if (hasCategory(item, idx)) mAdapter.notifyItemRangeChanged(idx, 1);
        });
    }

    public void closeFilter() {
        if (hasCategories() && isFilterVisible()) updateFilter();
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onRefreshEvent(RefreshEvent event) {
        if (hasCategories() && event.getType() == RefreshEvent.Type.CATEGORY) getFragment().onRefresh();
    }

    @Override
    public void onItemClick(Class item) {
        updateFilter(item);
    }

    @Override
    public void onRefresh(Class item) {
        if (hasCategory(item, mAdapter.indexOf(item))) getFragment().onRefresh();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (!hasCategories()) return super.dispatchKeyEvent(event);
        if (KeyUtil.isMenuKey(event)) updateFilter();
        if (KeyUtil.isActionDown(event) && KeyUtil.isDownKey(event) && mBinding.recycler.hasFocus()) return requestContentFocus();
        return super.dispatchKeyEvent(event);
    }

    private boolean requestContentFocus() {
        FolderFragment fragment = getFragment();
        return fragment != null && fragment.requestContentFocus();
    }

    @Override
    protected void onBackInvoked() {
        if (!hasCategories()) super.onBackInvoked();
        else if (isFilterVisible()) updateFilter();
        else if (getFragment().canBack()) getFragment().goBack();
        else super.onBackInvoked();
    }

    @Override
    protected void onDestroy() {
        mBinding.recycler.removeCallbacks(mSelectPage);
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
            return FolderFragment.newInstance(getKey(), type);
        }

        @Override
        public int getCount() {
            return mAdapter.getItemCount();
        }
    }
}
