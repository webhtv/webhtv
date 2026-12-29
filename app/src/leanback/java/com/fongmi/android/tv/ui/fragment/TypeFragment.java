package com.fongmi.android.tv.ui.fragment;

import android.annotation.SuppressLint;
import android.os.Bundle;
import android.graphics.Color;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.leanback.widget.ArrayObjectAdapter;
import androidx.leanback.widget.FocusHighlight;
import androidx.leanback.widget.HorizontalGridView;
import androidx.leanback.widget.ItemBridgeAdapter;
import androidx.leanback.widget.ListRow;
import androidx.leanback.widget.ListRowPresenter;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.Product;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Cache;
import com.fongmi.android.tv.bean.Filter;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.bean.Style;
import com.fongmi.android.tv.bean.Value;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.databinding.FragmentTypeBinding;
import com.fongmi.android.tv.model.SiteViewModel;
import com.fongmi.android.tv.setting.SiteViewSetting;
import com.fongmi.android.tv.ui.activity.CollectActivity;
import com.fongmi.android.tv.ui.activity.HistoryResumeCoordinator;
import com.fongmi.android.tv.ui.activity.HomeActivity;
import com.fongmi.android.tv.ui.activity.VideoActivity;
import com.fongmi.android.tv.ui.base.BaseFragment;
import com.fongmi.android.tv.ui.custom.CustomRowPresenter;
import com.fongmi.android.tv.ui.custom.CustomScroller;
import com.fongmi.android.tv.ui.custom.CustomSelector;
import com.fongmi.android.tv.ui.presenter.FilterPresenter;
import com.fongmi.android.tv.ui.presenter.VodPresenter;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.ResUtil;
import com.google.common.collect.Lists;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

public class TypeFragment extends BaseFragment implements CustomScroller.Callback, VodPresenter.OnClickListener, SwipeRefreshLayout.OnRefreshListener {

    private HashMap<String, String> mExtends;
    private FragmentTypeBinding mBinding;
    private ArrayObjectAdapter mAdapter;
    private ArrayObjectAdapter mLast;
    private CustomScroller mScroller;
    private SiteViewModel mViewModel;
    private List<Filter> mFilters;
    private Integer pendingContentRow;
    private int contentFocusGeneration;
    private int scrollGeneration;
    private boolean headerVisible;
    private boolean filterVisible;

    public static TypeFragment newInstance(String key, String typeId, Style style, HashMap<String, String> extend, boolean folder) {
        return newInstance(key, typeId, style, extend, folder, -1, null, -1);
    }

    public static TypeFragment newInstance(String key, String typeId, Style style, HashMap<String, String> extend, boolean folder, int historyResumeCid, String historyResumeKey, int historyResumeTargetCid) {
        Bundle args = new Bundle();
        args.putString("key", key);
        args.putString("typeId", typeId);
        args.putBoolean("folder", folder);
        args.putParcelable("style", style);
        args.putSerializable("extend", extend);
        args.putInt("historyResumeCid", historyResumeCid);
        args.putString("historyResumeKey", historyResumeKey);
        args.putInt("historyResumeTargetCid", historyResumeTargetCid);
        TypeFragment fragment = new TypeFragment();
        fragment.setArguments(args);
        return fragment;
    }

    private String getKey() {
        return getArguments().getString("key");
    }

    private String getTypeId() {
        return getArguments().getString("typeId");
    }

    private boolean isFolder() {
        return getArguments().getBoolean("folder");
    }

    private int getHistoryResumeCid() {
        return getArguments().getInt("historyResumeCid", -1);
    }

    private String getHistoryResumeKey() {
        return getArguments().getString("historyResumeKey");
    }

    private int getHistoryResumeTargetCid() {
        return getArguments().getInt("historyResumeTargetCid", -1);
    }

    private boolean isHistoryResume() {
        return getHistoryResumeCid() >= 0 && getHistoryResumeTargetCid() >= 0 && getHistoryResumeKey() != null && !getHistoryResumeKey().isEmpty();
    }

    private Style getStyle() {
        // 「视图设置」按源覆盖海报比例；文件夹列表保持列表形态，不受影响。
        return SiteViewSetting.apply(getKey(), getTypeId(), isFolder() ? Style.list() : getSite().getStyle(getArguments().getParcelable("style")));
    }

    private HashMap<String, String> getExtend() {
        return (HashMap<String, String>) getArguments().getSerializable("extend");
    }

    private List<Filter> getFilter() {
        String typeId = getTypeId();
        if (!Cache.contains(typeId) && getParent() != null && getParent().getType() != null) typeId = getParent().getType().getTypeId();
        return Cache.copy(typeId);
    }

    private Site getSite() {
        return VodConfig.get().getSite(getKey());
    }

    private FolderFragment getParent() {
        return ((FolderFragment) getParentFragment());
    }

    /** 这一层是「点海报才推出来的目录页」：详情形态的判定只在这种层上做，首页/分类页不动。 */
    private boolean isPushedLayer() {
        return getArguments() != null && getArguments().getBoolean("pushed", false);
    }

    @Override
    protected ViewBinding getBinding(@NonNull LayoutInflater inflater, @Nullable ViewGroup container) {
        return mBinding = FragmentTypeBinding.inflate(inflater, container, false);
    }

    /** 这一层是「目录」还是「详情形态」已经判过了：只有点海报推出来的那一层才需要判。 */
    private boolean mShapeDecided;

    @Override
    protected void initView() {
        mScroller = new CustomScroller(this);
        mExtends = getExtend();
        mFilters = getFilter();
        setRecyclerView();
        setViewModel();
        setFilters();
        getVideo();
    }

    @Override
    protected void initEvent() {
        mBinding.swipeLayout.setOnRefreshListener(this);
        mBinding.recycler.addOnScrollListener(mScroller);
    }

    @SuppressLint("RestrictedApi")
    private void setRecyclerView() {
        CustomSelector selector = new CustomSelector();
        selector.addPresenter(Vod.class, new VodPresenter(this, Style.list()));
        // 卡片行按到最左/最右时在本行内环跳到另一端。此前边界键交给 edgeListener 由 VodActivity 切到
        // 相邻分类，用户反馈"想继续在同列表里翻，不该整个分类换掉"，所以改走行内环绕。
        selector.addPresenter(ListRow.class, new CustomRowPresenter(ResUtil.dpOf(R.dimen.webhtv_size_tv_card_gap), this::onContentHorizontalEdge).setWrapFocus(true), VodPresenter.class);
        selector.addPresenter(ListRow.class, new CustomRowPresenter(8, FocusHighlight.ZOOM_FACTOR_NONE, HorizontalGridView.FOCUS_SCROLL_ALIGNED, true), FilterPresenter.class);
        mBinding.recycler.setAdapter(new ItemBridgeAdapter(mAdapter = new ArrayObjectAdapter(selector)));
        mBinding.recycler.setHeader(getActivity(), getParent().getScrollHeaderIds());
        mBinding.recycler.setHeaderVisibilityListener(getParent()::onScrollHeaderVisibilityChanged);
        mBinding.recycler.setVerticalSpacing(ResUtil.dp2px(16));
    }

    private void setViewModel() {
        mViewModel = new ViewModelProvider(this).get(SiteViewModel.class);
        mViewModel.getResult().observe(getViewLifecycleOwner(), this::setAdapter);
    }

    private void setFilters() {
        // 有当前生效值就按它标；没有（刚拿到新选项）就按规则自己标的底色标，别整组空着。
        for (Filter filter : mFilters) filter.markSelected(mExtends.get(filter.getKey()));
    }

    private void setClick(ArrayObjectAdapter adapter, String key, Value item) {
        for (int i = 0; i < adapter.size(); i++) ((Value) adapter.get(i)).setSelected(item);
        adapter.notifyArrayItemRangeChanged(0, adapter.size());
        if (item.isSelected()) mExtends.put(key, item.getV());
        else mExtends.remove(key);
        onRefresh();
    }

    private void getVideo() {
        mLast = null;
        checkFilter();
        mScroller.reset();
        if ("home".equals(getTypeId())) {
            Result result = new Result();
            result.setList(HomeActivity.sRecommendCache);
            setAdapter(result);
            return;
        }
        getVideo(getTypeId(), "1");
    }

    private void getVideo(String typeId, String page) {
        mViewModel.categoryContent(getKey(), typeId, page, true, mExtends);
    }

    private void setAdapter(Result result) {
        boolean first = mScroller.first();
        boolean flag = mExtends.isEmpty();
        int size = result.getList().size();
        // 推出来的这一层先判形态（open_detail 是消耗式的，先取出来再交给 openDetailIfAsked）：
        // 是详情形态就一直不画那张「共 N 集」的卡，接着开详情并撤层；是普通目录才把列表放出来。
        String openDetail = result == null ? null : result.getOpenDetail();
        boolean detailShape = openDetail != null && !openDetail.isEmpty();
        boolean deciding = isPushedLayer() && !mShapeDecided;
        if (deciding) mShapeDecided = true;
        if (deciding && detailShape) {
            // 目录层直接就是详情形态（歌单/专辑/听书/短剧）：保持中间转圈，不画那张「共 N 集」的卡，
            // 紧接着 openDetailIfAsked 会开详情并撤掉这一层，用户看到的是「点海报 → 详情」。
            mBinding.progressLayout.showProgress();
        } else {
            mBinding.progressLayout.showContent(first & flag, size);
        }
        mBinding.swipeLayout.setRefreshing(false);
        mScroller.endLoading(result);
        applyFiltersFromResult(result);
        renderSubDirs(result);
        if (size > 0) {
            addVideo(result);
            applyPendingContentFocus();
        }
        if ("home".equals(getTypeId()) && HomeActivity.sPendingVideo != null) {
            Vod pending = HomeActivity.sPendingVideo;
            HomeActivity.sPendingVideo = null;
            mBinding.recycler.post(() -> onItemClick(pending));
        }
        openDetailIfAsked(result, openDetail);
    }

    /**
     * 本页子类/榜档那一行 → **目录层入口**（列表上方一条横向 chip 条，电视端可直接用遥控聚焦）。
     *
     * <p>点一项就进一层新的目录页（{@code openFolder} 推一层），那一层里若还有子类行，
     * 同样在它上方再出这一条、再推一层 —— 层层嵌套，返回键逐层退回，不在本页本地重算。
     * 它不是筛选入口：原生筛选弹窗不动。
     */
    private void renderSubDirs(Result result) {
        LinearLayout row = mBinding.subDirRow;
        row.removeAllViews();
        List<com.fongmi.android.tv.bean.Class> dirs = result == null
                ? java.util.Collections.<com.fongmi.android.tv.bean.Class>emptyList() : result.getSubDirs(getTypeId());
        mBinding.subDirScroll.setVisibility(dirs.isEmpty() ? View.GONE : View.VISIBLE);
        if (dirs.isEmpty()) return;
        int padH = ResUtil.dp2px(16);
        int padV = ResUtil.dp2px(8);
        int gap = ResUtil.dp2px(10);
        for (com.fongmi.android.tv.bean.Class dir : dirs) {
            if (dir == null || TextUtils.isEmpty(dir.getTypeName())) continue;
            TextView chip = new TextView(requireContext());
            chip.setText(dir.getTypeName());
            chip.setTextSize(16);
            chip.setTextColor(Color.WHITE);
            chip.setGravity(Gravity.CENTER);
            chip.setSingleLine(true);
            chip.setEllipsize(TextUtils.TruncateAt.END);
            chip.setPadding(padH, padV, padH, padV);
            chip.setBackgroundResource(R.drawable.bg_sub_dir_chip);
            chip.setFocusable(true);
            chip.setFocusableInTouchMode(true);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = gap;
            chip.setLayoutParams(lp);
            chip.setOnClickListener(v -> {
                FolderFragment parent = getParent();
                if (parent == null) return;
                parent.openFolder(dir.getTypeId(), new HashMap<>(mExtends));
            });
            row.addView(chip);
        }
    }

    /**
     * 规则这一页其实已经是详情（目录层直接给出了剧集/线路）时，响应里带 {@code open_detail}：
     * 收到就直接按这条卡进详情，不把一张「共 N 集」的卡留在列表里等用户点。
     * {@code Result.getOpenDetail()} 读一次即清空，重复观察不会反复弹详情。
     */
    private void openDetailIfAsked(Result result, String openDetail) {
        // open_detail 是消耗式的（读一次即清），所以判形态那次读到的值原样带过来；
        // 这里不再读一次——再读就是空串，详情永远开不起来。
        if (openDetail == null || openDetail.isEmpty()) return;
        if (result.getList().isEmpty()) return;
        Vod vod = result.getList().get(0);
        com.github.catvod.crawler.SpiderDebug.log("hiker", "原生列表收到详情形态，直接进详情 name=%s id=%s",
                vod.getName(), openDetail.length() > 64 ? openDetail.substring(0, 64) : openDetail);
        FolderFragment parent = getParent();
        // 这一层是「点海报才推出来的目录页」时，规则已经直接在目录层给出剧集/线路，宿主接着开详情，
        // 于是这层只会剩一张「共 N 集」的卡。开着它就等于多垫了一层：从详情返回落在这张卡上，
        // 还要再按一次返回才回列表。开详情的同时把这层撤掉，返回直接回列表。
        boolean dropLayer = isPushedLayer() && parent != null;
        mBinding.recycler.post(() -> {
            onItemClick(vod);
            if (dropLayer) parent.dropPushedLayer();
        });
    }

    private void addVideo(Result result) {
        Style style = SiteViewSetting.apply(getKey(), getTypeId(), result.getStyle(getStyle()));
        if (style.isList()) mAdapter.addAll(mAdapter.size(), result.getList());
        else addGrid(result.getList(), style);
        checkMore();
    }

    /**
     * 分类页自己 push 出来的筛选行：写回缓存，必要时补到列表顶部。
     *
     * <p>海阔的筛选是「进分类页现拉」的，宿主不再为每个分类各预跑一次首页脚本（那等于进站先多点
     * 四五次请求，容易被站点当成异常），而是跟着这一页的列表一起拿到。
     */
    private void applyFiltersFromResult(Result result) {
        if (result == null || result.getFilters() == null || result.getFilters().isEmpty()) return;
        List<Filter> groups = result.getFilters().get(getTypeId());
        if (groups == null || groups.isEmpty()) return;
        if (sameFilterContent(mFilters, groups)) return;
        Cache.put(getTypeId(), groups);
        if (filterVisible) hideFilter();
        mFilters = Cache.copy(getTypeId());
        setFilters();
        if (filterVisible && !mFilters.isEmpty()) showFilter();
    }

    /**
     * 比的是整组内容，不只是分组键：切换子类后本页的「分类」组键常常没变、里面的选项整排换了，
     * 只比键就会判成「没变」，筛选条永远停在上一页的选项（必须退出重进才刷新）。
     */
    private boolean sameFilterContent(List<Filter> a, List<Filter> b) {
        if (a == null || b == null || a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            Filter x = a.get(i);
            Filter y = b.get(i);
            if (x == null || y == null) return false;
            if (!TextUtils.equals(x.getKey(), y.getKey())) return false;
            if (!TextUtils.equals(x.getName(), y.getName())) return false;
            List<Value> vx = x.getValue() == null ? java.util.Collections.<Value>emptyList() : x.getValue();
            List<Value> vy = y.getValue() == null ? java.util.Collections.<Value>emptyList() : y.getValue();
            if (vx.size() != vy.size()) return false;
            for (int j = 0; j < vx.size(); j++) {
                if (vx.get(j) == null || vy.get(j) == null) return false;
                if (!TextUtils.equals(vx.get(j).getN(), vy.get(j).getN())) return false;
                if (!TextUtils.equals(vx.get(j).getV(), vy.get(j).getV())) return false;
                // 「哪一项是选中的」也算内容：那一排 chip 的地址可能完全一样，只有规则标的底色随点击变，
                // 漏比这一位就会判成「没变」而不写回，筛选条停在上一页的选中项。
                if (vx.get(j).isRuleSelected() != vy.get(j).isRuleSelected()) return false;
            }
        }
        return true;
    }

    private void checkMore() {
        if (mScroller.isDisable() || mAdapter.size() >= 5) return;
        mScroller.checkMore();
    }

    private boolean checkLastSize(List<Vod> items, Style style) {
        if (mLast == null || items.isEmpty()) return false;
        int size = Product.getColumn(style) - mLast.size();
        if (size == 0) return false;
        size = Math.min(size, items.size());
        mLast.addAll(mLast.size(), items.subList(0, size));
        addGrid(items.subList(size, items.size()), style);
        return true;
    }

    private void addGrid(List<Vod> items, Style style) {
        if (checkLastSize(items, style)) return;
        List<ListRow> rows = new ArrayList<>();
        VodPresenter presenter = new VodPresenter(this, style);
        for (List<Vod> part : Lists.partition(items, Product.getColumn(style))) {
            mLast = new ArrayObjectAdapter(presenter);
            mLast.addAll(0, part);
            rows.add(new ListRow(mLast));
        }
        mAdapter.addAll(mAdapter.size(), rows);
    }

    private ListRow getRow(Filter filter) {
        FilterPresenter presenter = new FilterPresenter(filter.getKey());
        ArrayObjectAdapter adapter = new ArrayObjectAdapter(presenter);
        presenter.setOnClickListener((key, item) -> setClick(adapter, key, item));
        adapter.setItems(filter.getValue(), null);
        return new ListRow(adapter);
    }

    private void showFilter() {
        List<ListRow> rows = new ArrayList<>();
        for (Filter filter : mFilters) rows.add(getRow(filter));
        mBinding.recycler.postDelayed(() -> mBinding.recycler.scrollToPosition(0), 48);
        mAdapter.addAll(0, rows);
    }

    private void hideFilter() {
        mAdapter.removeItems(0, mFilters.size());
    }

    public void toggleFilter(boolean visible) {
        if (mFilters.isEmpty()) return;
        this.filterVisible = visible;
        if (visible) showFilter();
        else hideFilter();
    }

    private void checkFilter() {
        int adapterSize = mAdapter.size();
        int filterSize = filterVisible ? mFilters.size() : 0;
        if (adapterSize > filterSize) mAdapter.removeItems(filterSize, mAdapter.size() - filterSize);
        if (adapterSize == 0) mBinding.progressLayout.showProgress();
        else mBinding.swipeLayout.setRefreshing(true);
    }

    public boolean resetFilter() {
        if (mFilters.isEmpty()) return false;
        boolean changed = !mExtends.isEmpty();
        for (Filter filter : mFilters) {
            for (Value value : filter.getValue()) {
                if (value.isSelected()) changed = true;
                value.setSelected(false);
            }
        }
        mExtends.clear();
        if (changed) {
            // Rebuilding the rows is what makes the chips render as unselected; skip it when
            // nothing was selected so a no-op long press does not scroll the panel back to row 0.
            if (filterVisible) {
                hideFilter();
                showFilter();
            }
            onRefresh();
            Notify.show(R.string.filter_reset);
        }
        return changed;
    }

    public void onRefresh() {
        getVideo();
    }

    @Override
    public void onItemClick(Vod item) {
        if (item.isAction()) {
            com.fongmi.android.tv.content.ActionCardHelper.handleAction(requireActivity(), getKey(), item.getAction());
        } else if (item.isFolder()) {
            getParent().openFolder(item.getId(), mExtends);
            headerVisible = mBinding.recycler.isHeaderVisible();
        } else {
            if (getSite().isIndex()) {
                if (isHistoryResume()) HistoryResumeCoordinator.openSearch(requireActivity(), getHistoryResumeCid(), getHistoryResumeKey(), getHistoryResumeTargetCid(), item.getName());
                else CollectActivity.start(requireActivity(), item.getName());
            } else if (isHistoryResume()) {
                item.setSite(getSite());
                HistoryResumeCoordinator.openSelected(requireActivity(), getHistoryResumeCid(), getHistoryResumeKey(), getHistoryResumeTargetCid(), item);
            } else {
                VideoActivity.start(requireActivity(), getKey(), item, isFolder() ? item.getName() : null);
            }
        }
    }

    @Override
    public boolean onLongClick(Vod item) {
        if (item.isAction() || item.isFolder()) return false;
        CollectActivity.start(requireActivity(), item.getName());
        return true;
    }

    @Override
    public boolean onLoadMore(String page) {
        getVideo(getTypeId(), page);
        return true;
    }

    @Override
    public void onHiddenChanged(boolean hidden) {
        super.onHiddenChanged(hidden);
        if (hidden) {
            scrollGeneration++;
            contentFocusGeneration++;
            pendingContentRow = null;
            mBinding.recycler.showHeader();
        } else {
            if (headerVisible) mBinding.recycler.showHeader();
            else mBinding.recycler.hideHeader();
            mBinding.recycler.requestFocus();
            applyPendingContentFocus();
        }
    }

    private void onContentHorizontalEdge(boolean towardEnd) {
        int contentRow = getContentRow();
        if (contentRow >= 0) getParent().onContentHorizontalEdge(contentRow, towardEnd);
    }

    private int getContentRow() {
        return mBinding.recycler.getSelectedPosition() - (filterVisible ? mFilters.size() : 0);
    }

    public boolean requestContentFocus() {
        if (mBinding == null || !mBinding.progressLayout.isContent() || mAdapter == null || mAdapter.size() == 0) return false;
        View child = mBinding.recycler.getFocusedChild();
        if (child == null && mBinding.recycler.getChildCount() > 0) child = mBinding.recycler.getChildAt(0);
        if (child != null) return child.requestFocus();
        return mBinding.recycler.requestFocus();
    }

    public void scrollContentToTop() {
        scrollContentToTop(++scrollGeneration);
    }

    public void scrollContentToTop(int generation) {
        if (mBinding == null || mAdapter == null) return;
        int target = filterVisible ? mFilters.size() : 0;
        scrollGeneration = generation;
        mBinding.recycler.post(() -> {
            if (generation != scrollGeneration || mBinding == null || mAdapter == null || mAdapter.size() <= target || !isVisible() || getParentFragment() == null || !getParentFragment().isVisible()) return;
            mBinding.recycler.showHeader();
            mBinding.recycler.scrollToPosition(target);
        });
    }

    public void requestContentFocus(int contentRow) {
        requestContentFocus(contentRow, contentFocusGeneration + 1);
    }

    public void requestContentFocus(int contentRow, int generation) {
        pendingContentRow = Math.max(0, contentRow);
        contentFocusGeneration = generation;
        applyPendingContentFocus();
    }

    public void clearContentFocusRequest() {
        pendingContentRow = null;
        contentFocusGeneration++;
        scrollGeneration++;
    }

    private void applyPendingContentFocus() {
        if (pendingContentRow == null || mBinding == null || mAdapter == null || !mBinding.progressLayout.isContent()) return;
        if (!isVisible() || getParentFragment() == null || !getParentFragment().isVisible()) return;
        int filterOffset = filterVisible ? mFilters.size() : 0;
        int contentCount = mAdapter.size() - filterOffset;
        if (contentCount <= 0) return;
        int target = filterOffset + Math.min(pendingContentRow, contentCount - 1);
        int generation = contentFocusGeneration;
        pendingContentRow = null;
        mBinding.recycler.showHeader();
        mBinding.recycler.setSelectedPosition(target, holder -> focusFirstCard(holder, generation));
    }

    private void focusFirstCard(RecyclerView.ViewHolder holder, int generation) {
        if (generation != contentFocusGeneration || !isVisible() || getParentFragment() == null || !getParentFragment().isVisible()) return;
        if (holder instanceof ItemBridgeAdapter.ViewHolder bridge && bridge.getViewHolder() instanceof ListRowPresenter.ViewHolder row) {
            HorizontalGridView grid = row.getGridView();
            if (grid.getAdapter() != null && grid.getAdapter().getItemCount() > 0) {
                grid.setSelectedPosition(0, item -> {
                    if (generation == contentFocusGeneration && isVisible() && getParentFragment() != null && getParentFragment().isVisible()) item.itemView.requestFocus();
                });
                return;
            }
        }
        holder.itemView.requestFocus();
    }

    @Override
    public void onDestroyView() {
        pendingContentRow = null;
        contentFocusGeneration++;
        scrollGeneration++;
        super.onDestroyView();
    }

}
