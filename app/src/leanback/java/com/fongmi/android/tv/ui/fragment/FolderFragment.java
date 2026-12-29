package com.fongmi.android.tv.ui.fragment;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.FragmentTransaction;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.Cache;
import com.fongmi.android.tv.bean.Class;
import com.fongmi.android.tv.bean.Filter;
import com.fongmi.android.tv.databinding.FragmentFolderBinding;
import com.fongmi.android.tv.ui.base.BaseFragment;

import java.util.HashMap;
import java.util.Optional;

public class FolderFragment extends BaseFragment {

    public interface FilterHost {

        void closeFilter();
    }

    public interface ScrollHeaderHost {

        int[] getScrollHeaderIds();

        void onScrollHeaderVisibilityChanged(boolean visible);
    }

    public interface CategoryEdgeHost {

        void onCategoryContentHorizontalEdge(Class item, int contentRow, boolean towardEnd);
    }

    private FragmentFolderBinding mBinding;
    private Boolean pendingFilterVisible;
    private Integer pendingContentRow;
    private boolean pendingScrollToTop;
    private int focusGeneration;
    private int scrollGeneration;
    private Class mType;

    public static FolderFragment newInstance(String key, Class type) {
        return newInstance(key, type, -1, null, -1);
    }

    public static FolderFragment newInstance(String key, Class type, int historyResumeCid, String historyResumeKey, int historyResumeTargetCid) {
        Bundle args = new Bundle();
        args.putString("key", key);
        args.putParcelable("type", type);
        args.putInt("historyResumeCid", historyResumeCid);
        args.putString("historyResumeKey", historyResumeKey);
        args.putInt("historyResumeTargetCid", historyResumeTargetCid);
        FolderFragment fragment = new FolderFragment();
        fragment.setArguments(args);
        return fragment;
    }

    private String getKey() {
        return getArguments().getString("key");
    }

    public Class getType() {
        return getArguments().getParcelable("type");
    }

    public int getHistoryResumeCid() {
        return getArguments().getInt("historyResumeCid", -1);
    }

    public String getHistoryResumeKey() {
        return getArguments().getString("historyResumeKey");
    }

    public int getHistoryResumeTargetCid() {
        return getArguments().getInt("historyResumeTargetCid", -1);
    }

    private TypeFragment getChild() {
        return (TypeFragment) getChildFragmentManager().findFragmentById(R.id.container);
    }

    private FilterHost getParent() {
        return getActivity() instanceof FilterHost host ? host : null;
    }

    @Override
    protected ViewBinding getBinding(@NonNull LayoutInflater inflater, @Nullable ViewGroup container) {
        return mBinding = FragmentFolderBinding.inflate(inflater, container, false);
    }

    @Override
    protected void initView() {
        mType = getType();
        FragmentTransaction transaction = getChildFragmentManager().beginTransaction().replace(R.id.container, TypeFragment.newInstance(getKey(), mType.getTypeId(), mType.getStyle(), getExtend(), mType.isFolder(), getHistoryResumeCid(), getHistoryResumeKey(), getHistoryResumeTargetCid()));
        transaction.runOnCommit(this::applyPendingFilter);
        transaction.runOnCommit(this::applyPendingContentFocus);
        transaction.runOnCommit(this::applyPendingScrollToTop);
        transaction.commit();
    }

    private HashMap<String, String> getExtend() {
        HashMap<String, String> extend = new HashMap<>();
        for (Filter filter : Cache.get(mType)) if (filter.getInit() != null) extend.put(filter.getKey(), filter.getInit());
        return extend;
    }

    public void openFolder(String typeId, HashMap<String, String> extend) {
        TypeFragment next = TypeFragment.newInstance(getKey(), typeId, mType.getStyle(), new HashMap<>(extend), mType.isFolder(), getHistoryResumeCid(), getHistoryResumeKey(), getHistoryResumeTargetCid());
        // 这一层是「点海报推出来的目录页」：它可能是目录，也可能是详情形态（歌单/专辑/听书/短剧）。
        // 打上标记，让它在首屏回来前先不画列表、判出形态再决定是显示还是直接撤层开详情。
        next.getArguments().putBoolean("pushed", true);
        FragmentTransaction ft = getChildFragmentManager().beginTransaction();
        Optional.ofNullable(getParent()).ifPresent(FilterHost::closeFilter);
        Optional.ofNullable(getChild()).ifPresent(ft::hide);
        ft.add(R.id.container, next);
        ft.addToBackStack(null);
        ft.commit();
    }

    public void toggleFilter(boolean visible) {
        pendingFilterVisible = visible;
        applyPendingFilter();
    }

    private void applyPendingFilter() {
        if (pendingFilterVisible == null) return;
        TypeFragment child = getChild();
        if (child == null) return;
        child.toggleFilter(pendingFilterVisible);
        pendingFilterVisible = null;
    }

    public int[] getScrollHeaderIds() {
        return getActivity() instanceof ScrollHeaderHost host ? host.getScrollHeaderIds() : new int[]{R.id.recycler};
    }

    public void onScrollHeaderVisibilityChanged(boolean visible) {
        if (getActivity() instanceof ScrollHeaderHost host) host.onScrollHeaderVisibilityChanged(visible);
    }

    public void onContentHorizontalEdge(int contentRow, boolean towardEnd) {
        if (getChildFragmentManager().getBackStackEntryCount() > 0) return;
        if (getActivity() instanceof CategoryEdgeHost host) host.onCategoryContentHorizontalEdge(mType, contentRow, towardEnd);
    }

    public boolean requestContentFocus() {
        TypeFragment child = getChild();
        return child != null && child.requestContentFocus();
    }

    public void requestContentFocus(int contentRow) {
        requestContentFocus(contentRow, ++focusGeneration);
    }

    public void requestContentFocus(int contentRow, int generation) {
        pendingContentRow = Math.max(0, contentRow);
        focusGeneration = generation;
        applyPendingContentFocus();
    }

    private void applyPendingContentFocus() {
        if (pendingContentRow == null) return;
        TypeFragment child = getChild();
        if (child == null) return;
        child.requestContentFocus(pendingContentRow, focusGeneration);
        pendingContentRow = null;
    }

    public void scrollContentToTop() {
        scrollContentToTop(++scrollGeneration);
    }

    public void scrollContentToTop(int generation) {
        pendingScrollToTop = true;
        scrollGeneration = generation;
        applyPendingScrollToTop();
    }

    private void applyPendingScrollToTop() {
        if (!pendingScrollToTop) return;
        TypeFragment child = getChild();
        if (child == null) return;
        child.scrollContentToTop(scrollGeneration);
        pendingScrollToTop = false;
    }

    public void clearContentFocusRequest() {
        pendingContentRow = null;
        pendingScrollToTop = false;
        focusGeneration++;
        scrollGeneration++;
        TypeFragment child = getChild();
        if (child != null) child.clearContentFocusRequest();
    }

    public void onRefresh() {
        Optional.ofNullable(getChild()).ifPresent(TypeFragment::onRefresh);
    }

    public boolean resetFilter() {
        TypeFragment child = getChild();
        return child != null && child.resetFilter();
    }

    public boolean canBack() {
        return getChildFragmentManager().getBackStackEntryCount() > 0;
    }

    public void goBack() {
        getChildFragmentManager().popBackStack();
    }

    /**
     * 撤掉为「点海报」推出来的这一层：规则在目录层就直接给了详情（剧集/线路），宿主已在该层
     * 直接开详情，这层只剩一张「共 N 集」的卡，留着会让详情/播放返回落在这张卡上。
     */
    public void dropPushedLayer() {
        if (!canBack() || isRemoving() || !isAdded()) return;
        getChildFragmentManager().popBackStack();
    }

    @Override
    public void setUserVisibleHint(boolean isVisibleToUser) {
        super.setUserVisibleHint(isVisibleToUser);
        if (mBinding != null && !isVisibleToUser) {
            clearContentFocusRequest();
            Optional.ofNullable(getChild()).ifPresent(f -> f.setUserVisibleHint(false));
        }
    }

    @Override
    public void onDestroyView() {
        clearContentFocusRequest();
        super.onDestroyView();
    }
}
