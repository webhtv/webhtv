package com.fongmi.android.tv.ui.fragment;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.FragmentTransaction;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.Class;
import com.fongmi.android.tv.bean.Filter;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Value;
import com.fongmi.android.tv.databinding.FragmentFolderBinding;
import com.fongmi.android.tv.ui.base.BaseFragment;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;

public class FolderFragment extends BaseFragment {

    private Class mType;

    public static FolderFragment newInstance(String key, Class type, int y) {
        return newInstance(key, type, y, -1, null, -1);
    }

    public static FolderFragment newInstance(String key, Class type, int y, int historyResumeCid, String historyResumeKey, int historyResumeTargetCid) {
        Bundle args = new Bundle();
        args.putInt("y", y);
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

    private int getY() {
        return getArguments().getInt("y");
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

    private VodFragment getParent() {
        return (VodFragment) getParentFragment();
    }

    private TypeFragment getChild() {
        return (TypeFragment) getChildFragmentManager().findFragmentById(R.id.container);
    }

    @Override
    protected ViewBinding getBinding(@NonNull LayoutInflater inflater, @Nullable ViewGroup container) {
        return FragmentFolderBinding.inflate(inflater, container, false);
    }

    @Override
    protected void initView() {
        mType = getType();
        getChildFragmentManager().beginTransaction().replace(R.id.container, TypeFragment.newInstance(getKey(), mType.getTypeId(), mType.getStyle(), getExtend(), mType.isFolder(), getY(), getHistoryResumeCid(), getHistoryResumeKey(), getHistoryResumeTargetCid())).commit();
    }

    private HashMap<String, String> getExtend() {
        HashMap<String, String> extend = new HashMap<>();
        for (Filter filter : mType.getFilters()) if (filter.getInit() != null) extend.put(filter.getKey(), filter.getInit());
        return extend;
    }

    public void openFolder(String typeId, HashMap<String, String> extend) {
        TypeFragment next = TypeFragment.newInstance(getKey(), typeId, mType.getStyle(), new HashMap<>(extend), mType.isFolder(), getY(), getHistoryResumeCid(), getHistoryResumeKey(), getHistoryResumeTargetCid());
        // 这一层是「点海报推出来的目录页」：它可能是目录，也可能是详情形态（歌单/专辑/听书/短剧）。
        // 打上标记，让它在首屏回来前先不画列表、判出形态再决定是显示还是直接撤层开详情。
        next.getArguments().putBoolean("pushed", true);
        FragmentTransaction ft = getChildFragmentManager().beginTransaction();
        Optional.ofNullable(getChild()).ifPresent(ft::hide);
        ft.add(R.id.container, next);
        ft.addToBackStack(null);
        ft.commit();
    }

    public Result getResult() {
        return getParent().getResult();
    }

    public void onRefresh() {
        Optional.ofNullable(getChild()).ifPresent(TypeFragment::onRefresh);
    }

    public void scrollToTop() {
        Optional.ofNullable(getChild()).ifPresent(TypeFragment::scrollToTop);
    }

    public List<Filter> getFilters() {
        return Optional.ofNullable(getChild()).map(TypeFragment::getFilters).orElse(Collections.emptyList());
    }

    public void setFilter(String key, Value value) {
        Optional.ofNullable(getChild()).ifPresent(f -> f.setFilter(key, value));
    }

    /** 分类页刚拿到自己的筛选：让上级重算筛选按钮的显隐，并刷新正开着的筛选弹窗。 */
    public void onFilterGroupsChanged() {
        Optional.ofNullable(getParent()).ifPresent(VodFragment::onFilterGroupsChanged);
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
}
