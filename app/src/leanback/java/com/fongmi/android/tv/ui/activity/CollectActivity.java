package com.fongmi.android.tv.ui.activity;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ScrollView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.leanback.widget.BaseGridView;
import androidx.leanback.widget.OnChildViewHolderSelectedListener;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewbinding.ViewBinding;

import com.bumptech.glide.Glide;
import com.fongmi.android.tv.App;
import com.fongmi.android.tv.Product;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Collect;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.playback.HistoryResumePayload;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.databinding.ActivityCollectBinding;
import com.fongmi.android.tv.model.SearchProgress;
import com.fongmi.android.tv.model.SiteViewModel;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.setting.SiteSearchScope;
import com.fongmi.android.tv.setting.SiteGroupOrderStore;
import com.fongmi.android.tv.setting.SiteHealthStore;
import com.fongmi.android.tv.ui.adapter.CollectAdapter;
import com.fongmi.android.tv.ui.adapter.SearchAdapter;
import com.fongmi.android.tv.ui.base.BaseActivity;
import com.fongmi.android.tv.ui.custom.CustomScroller;
import com.fongmi.android.tv.ui.dialog.AggregateSourceDialog;
import com.fongmi.android.tv.ui.dialog.SliderNumberDialog;
import com.fongmi.android.tv.ui.helper.TouchOptimizationHelper;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.SearchPageState;
import com.fongmi.android.tv.utils.SearchResultAggregator;
import com.fongmi.android.tv.utils.SearchResultFilter;
import com.fongmi.android.tv.utils.SearchSourceVisibility;
import com.github.catvod.crawler.SpiderDebug;
import com.google.android.material.textview.MaterialTextView;
import com.google.gson.reflect.TypeToken;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public class CollectActivity extends BaseActivity implements CollectAdapter.OnClickListener, SearchAdapter.OnClickListener, CustomScroller.Callback {

    private static final float SEARCH_CARD_RATIO = 0.72f;
    private static final int GROUP_POPUP_ITEM_HEIGHT_DP = 52;
    private static final int GROUP_POPUP_ITEM_GAP_DP = 2;
    private static final int GROUP_POPUP_MAX_ITEMS = 7;
    private static final int GROUP_POPUP_MIN_WIDTH_DP = 184;
    private static final int GROUP_POPUP_PADDING_DP = 8;

    private ActivityCollectBinding mBinding;
    private CollectAdapter mCollectAdapter;
    private SearchAdapter mSearchAdapter;
    private CustomScroller mScroller;
    private Runnable mSearchFocusRequest;
    private int mSearchFocusGeneration;
    private SiteViewModel mViewModel;
    private RecyclerView.OnScrollListener mImageScrollListener;
    private List<Site> mSites;
    private List<String> mGroups = new ArrayList<>();
    private final List<Collect> mAllCollectItems = new ArrayList<>();
    private String mFilterGroup = "";
    private PopupWindow mGroupPopup;
    private int mSimilarity;
    private boolean mAggregateMerge;
    private boolean mSearchCompleted;
    private final SearchPageState mPaging = new SearchPageState();
    private final List<Vod> mPendingItems = new ArrayList<>();
    private boolean mPendingAggregateRefresh;
    private final Map<String, List<Vod>> mAggregateSources = new HashMap<>();
    private AggregateSourceDialog mAggregateSourceDialog;
    private String mAggregateDialogGroupId = "";
    private Runnable mApplyCollect;
    private String mPendingCollectSiteKey = "";
    private String mBoundSearchSiteKey = "";
    private boolean mScrolling;
    private boolean mLeavingForPlayback;
    private final Map<String, SearchPosition> mSearchPositions = new HashMap<>();

    public static void start(Activity activity, String keyword) {
        start(activity, keyword, null, null);
    }

    public static void start(Activity activity, String keyword, String siteKey) {
        start(activity, keyword, siteKey, null, null, null);
    }

    public static void start(Activity activity, String keyword, String siteKey, String group) {
        start(activity, keyword, siteKey, group, null, null);
    }

    public static void start(Activity activity, String keyword, String siteKey, String group, String pic, String wallPic) {
        Intent intent = new Intent(activity, CollectActivity.class);
        intent.putExtra("keyword", keyword);
        intent.putExtra("siteKey", siteKey);
        intent.putExtra("group", group);
        intent.putExtra("pic", pic);
        intent.putExtra("wallPic", wallPic);
        activity.startActivity(intent);
    }

    public static void startFromHistory(Activity activity, History history) {
        startFromHistory(activity, history, history.getVodName(), VodConfig.getCid());
    }

    public static void startFromHistory(Activity activity, History history, String keyword) {
        startFromHistory(activity, history, keyword, VodConfig.getCid());
    }

    public static void startFromHistory(Activity activity, History history, String keyword, int targetCid) {
        Intent intent = new Intent(activity, CollectActivity.class);
        intent.putExtra("keyword", keyword == null || keyword.isEmpty() ? history.getVodName() : keyword);
        intent.putExtra("pic", history.getVodPic());
        intent.putExtra("wallPic", history.getWallPic());
        intent.putExtra("historyResumeCid", history.getCid());
        intent.putExtra("historyResumeKey", HistoryResumePayload.encode(history));
        intent.putExtra("historyResumeTargetCid", targetCid);
        activity.startActivity(intent);
    }

    private int getHistoryResumeCid() {
        return getIntent().getIntExtra("historyResumeCid", -1);
    }

    private String getHistoryResumeKey() {
        return Objects.toString(getIntent().getStringExtra("historyResumeKey"), "");
    }

    private int getHistoryResumeTargetCid() {
        return getIntent().getIntExtra("historyResumeTargetCid", -1);
    }

    private boolean isHistoryResume() {
        return getHistoryResumeCid() >= 0 && getHistoryResumeTargetCid() >= 0 && !getHistoryResumeKey().isEmpty();
    }

    private String getKeyword() {
        return Objects.toString(getIntent().getStringExtra("keyword"), "");
    }

    private String getSiteKey() {
        return Objects.toString(getIntent().getStringExtra("siteKey"), "");
    }

    private String getGroup() {
        return Objects.toString(getIntent().getStringExtra("group"), "");
    }

    /**
     * 实际生效的分组：结果页上的分组下拉改的就是它，直接决定这一轮把哪些站发给 worker，
     * 而不是“全部搜完再藏结果”。
     */
    private String effectiveGroup() {
        return TextUtils.isEmpty(mFilterGroup) ? getGroup() : mFilterGroup;
    }

    private String getPic() {
        return Objects.toString(getIntent().getStringExtra("pic"), "");
    }

    private String getWallPic() {
        return Objects.toString(getIntent().getStringExtra("wallPic"), "");
    }

    @Override
    protected ViewBinding getBinding() {
        return mBinding = ActivityCollectBinding.inflate(getLayoutInflater());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        getIntent().putExtras(intent);
        if (mViewModel != null) mViewModel.stopSearch();
        dismissAggregateSourceDialog();
        mFilterGroup = getGroup();
        mSimilarity = Setting.getSearchSimilarity();
        mAggregateMerge = Setting.isAggregateSearchMerge();
        saveKeyword();
        setSites();
        updateFilterControls();
        search();
        focusInitialSource();
    }

    @Override
    protected void initView(Bundle savedInstanceState) {
        mSimilarity = Setting.getSearchSimilarity();
        mFilterGroup = getGroup();
        mAggregateMerge = Setting.isAggregateSearchMerge();
        setRecyclerView();
        setViewModel();
        saveKeyword();
        setSites();
        setSearchColumn();
        updateFilterControls();
        search();
        focusInitialSource();
    }

    @Override
    protected void initEvent() {
        mBinding.searchGroup.setOnClickListener(this::showGroupPopup);
        mBinding.similarityFilter.setOnClickListener(v -> onSimilarityFilter());
        mBinding.aggregateMerge.setOnClickListener(v -> onAggregateMerge());
        mBinding.searchColumn.setOnClickListener(v -> toggleSearchColumn());
        mBinding.searchGroup.setOnKeyListener((v, keyCode, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) return mBinding.similarityFilter.requestFocus();
            if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) return focusBelowTop();
            return keyCode == KeyEvent.KEYCODE_DPAD_LEFT;
        });
        mBinding.similarityFilter.setOnKeyListener((v, keyCode, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT && mBinding.searchGroup.getVisibility() == View.VISIBLE) return mBinding.searchGroup.requestFocus();
            if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) return mBinding.aggregateMerge.getVisibility() == View.VISIBLE ? mBinding.aggregateMerge.requestFocus() : mBinding.searchColumn.requestFocus();
            if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) return focusBelowTop();
            return false;
        });
        mBinding.aggregateMerge.setOnKeyListener((v, keyCode, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) return mBinding.similarityFilter.requestFocus();
            if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) return mBinding.searchColumn.requestFocus();
            if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) return focusBelowTop();
            return false;
        });
        mBinding.searchColumn.setOnKeyListener((v, keyCode, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) return mBinding.aggregateMerge.getVisibility() == View.VISIBLE ? mBinding.aggregateMerge.requestFocus() : mBinding.similarityFilter.requestFocus();
            if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) return focusBelowTop();
            return false;
        });
    }

    private void setRecyclerView() {
        int count = getCount();
        mScroller = new CustomScroller(this);
        mCollectAdapter = new CollectAdapter(this);
        mBinding.collect.setHasFixedSize(true);
        mBinding.collect.setItemAnimator(null);
        mBinding.collect.setVerticalSpacing(ResUtil.dp2px(12));
        mBinding.collect.setAdapter(mCollectAdapter);
        mBinding.collect.addOnChildViewHolderSelectedListener(new OnChildViewHolderSelectedListener() {
            @Override
            public void onChildViewHolderSelected(@NonNull RecyclerView parent, @Nullable RecyclerView.ViewHolder child, int position, int subposition) {
                if (TouchOptimizationHelper.isTouchActive(parent)) return;
                scheduleCollect(position, 260);
            }
        });
        mBinding.collectHorizontal.setHasFixedSize(true);
        mBinding.collectHorizontal.setItemAnimator(null);
        mBinding.collectHorizontal.setHorizontalSpacing(ResUtil.dp2px(8));
        mBinding.collectHorizontal.setAdapter(mCollectAdapter);
        mBinding.collectHorizontal.addOnChildViewHolderSelectedListener(new OnChildViewHolderSelectedListener() {
            @Override
            public void onChildViewHolderSelected(@NonNull RecyclerView parent, @Nullable RecyclerView.ViewHolder child, int position, int subposition) {
                if (TouchOptimizationHelper.isTouchActive(parent)) return;
                scheduleCollect(position, 260);
            }
        });
        setSearchLayout();
        mBinding.collect.setOnKeyListener((view, keyCode, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN || keyCode != KeyEvent.KEYCODE_DPAD_RIGHT) return false;
            return focusFirstSearchResult();
        });
        mBinding.recycler.setHasFixedSize(true);
        mBinding.recycler.setItemAnimator(null);
        mBinding.recycler.setItemViewCacheSize(count * 3);
        mBinding.recycler.setLayoutManager(new GridLayoutManager(this, count));
        mBinding.recycler.addOnScrollListener(mScroller);
        mBinding.recycler.addOnScrollListener(mImageScrollListener = new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                saveSearchPosition(getActiveSiteKey());
                if (!canLoadImage()) return;
                recyclerView.post(() -> {
                    if (!canLoadImage()) return;
                    ensureSearchRows(count, 2);
                    preloadNextRows(count);
                });
            }

            @Override
            public void onScrollStateChanged(@NonNull RecyclerView recyclerView, int newState) {
                if (!canLoadImage()) return;
                boolean scrolling = newState != RecyclerView.SCROLL_STATE_IDLE;
                if (scrolling == mScrolling) return;
                mScrolling = scrolling;
                if (mScrolling) {
                    ensureSearchRows(count, 2);
                    preloadNextRows(count);
                } else {
                    Glide.with(CollectActivity.this).resumeRequests();
                    flushPendingItems();
                    ensureSearchRows(count, 2);
                    preloadNextRows(count);
                }
            }
        });
        mBinding.recycler.setAdapter(mSearchAdapter = new SearchAdapter(this, getItemWidth(count), getItemHeight(count)));
        mSearchAdapter.setMode(Setting.getSearchColumn());
    }

    private boolean canLoadImage() {
        return !isFinishing() && !isDestroyed();
    }

    private void setSearchLayout() {
        boolean horizontal = isSearchLandscape();
        mBinding.collectHorizontal.setVisibility(horizontal ? android.view.View.VISIBLE : android.view.View.GONE);
        mBinding.collect.setVisibility(horizontal ? android.view.View.GONE : android.view.View.VISIBLE);
        mBinding.recycler.setPadding(ResUtil.dp2px(horizontal ? 24 : 0), 0, ResUtil.dp2px(24), ResUtil.dp2px(24));
    }

    private void setViewModel() {
        mViewModel = new ViewModelProvider(this).get(SiteViewModel.class).init();
        mViewModel.getSearchTick().observe(this, tick -> drainSearch());
        mViewModel.getSearchProgress().observe(this, this::setSearchProgress);
        mViewModel.getResult().observe(this, this::setSearch);
    }

    private void setSearchProgress(SearchProgress progress) {
        if (progress == null) return;
        mCollectAdapter.setProgress(progress.current(), progress.total());
        mSearchCompleted = progress.total() > 0 && progress.current() >= progress.total();
        if (mSearchCompleted && mCollectAdapter.getItemCount() > 0) updateEmptyState(mCollectAdapter.getActivated());
    }

    private void saveKeyword() {
        List<String> items = Setting.getKeyword().isEmpty() ? new ArrayList<>() : App.gson().fromJson(Setting.getKeyword(), TypeToken.getParameterized(List.class, String.class).getType());
        items.remove(getKeyword());
        items.add(0, getKeyword());
        if (items.size() > 9) items.remove(9);
        Setting.putKeyword(App.gson().toJson(items));
    }

    private void setSites() {
        String siteKey = getSiteKey();
        String group = effectiveGroup();
        mSites = new ArrayList<>();
        List<Site> scopeSites = new ArrayList<>();
        for (Site site : VodConfig.get().getSites()) {
            if (!SiteSearchScope.isSearchable(site)) continue;
            if (!siteKey.isEmpty() && !site.getKey().equals(siteKey)) continue;
            scopeSites.add(site);
            // 选了分组就只把该组的站发给 worker，别再全站搜一轮。
            if (!group.isEmpty() && !site.inGroup(group)) continue;
            mSites.add(site);
        }
        if (Setting.getSearchResultSort() != 1) SiteHealthStore.sortSites(mSites);
        // 可切换的分组从作用域内的全部站来算，否则选完分组就只剩这一组、换不回去。
        mGroups = siteKey.isEmpty() ? SiteGroupOrderStore.sort(Site.getGroups(scopeSites)) : new ArrayList<>();
    }

    private boolean focusBelowTop() {
        if (isSearchLandscape()) {
            focusSelectedCollect();
            return true;
        }
        if (focusFirstResult()) return true;
        focusSelectedCollect();
        return true;
    }

    private boolean canFilterGroup() {
        return TextUtils.isEmpty(getSiteKey()) && !mGroups.isEmpty();
    }

    private boolean canAggregateMerge() {
        return TextUtils.isEmpty(getSiteKey());
    }

    private boolean isAggregateMergeActive() {
        return canAggregateMerge() && mAggregateMerge;
    }

    private String formatAggregateBadge(int count) {
        return getString(R.string.search_aggregate_source_count, count);
    }

    private String getSimilarityFilterTitle() {
        if (mSimilarity == 0) return getString(R.string.search_filter_similarity_unlimited);
        if (mSimilarity == 100) return getString(R.string.search_filter_similarity_exact);
        return getString(R.string.search_filter_similarity_value, mSimilarity);
    }

    private void updateFilterControls() {
        mBinding.searchGroup.setVisibility(canFilterGroup() ? View.VISIBLE : View.GONE);
        if (TextUtils.isEmpty(mFilterGroup)) mBinding.searchGroup.setText(R.string.search_scope_all);
        else mBinding.searchGroup.setText(mFilterGroup);
        String value = getSimilarityFilterTitle();
        mBinding.similarityFilter.setText(value);
        mBinding.similarityFilter.setSelected(mSimilarity > 0);
        mBinding.similarityFilter.setContentDescription(getString(R.string.search_filter_similarity_description, value, getString(R.string.search_filter_similarity_hint)));
        mBinding.aggregateMerge.setVisibility(canAggregateMerge() ? View.VISIBLE : View.GONE);
        mBinding.aggregateMerge.setText(mAggregateMerge ? R.string.search_aggregate_on : R.string.search_aggregate_off);
        mBinding.aggregateMerge.setSelected(mAggregateMerge);
        mBinding.aggregateMerge.setContentDescription(getString(mAggregateMerge ? R.string.search_aggregate_toggle_desc_on : R.string.search_aggregate_toggle_desc_off));
    }

    private void focusInitialSource() {
        if (mCollectAdapter.getItemCount() == 0) {
            mBinding.searchColumn.requestFocus();
            return;
        }
        BaseGridView collect = isSearchLandscape() ? mBinding.collectHorizontal : mBinding.collect;
        collect.setSelectedPosition(0, holder -> holder.itemView.requestFocus());
    }

    private void onSimilarityFilter() {
        String activeSiteKey = getActiveSiteKey();
        SliderNumberDialog.show(this, R.string.search_filter_similarity, mSimilarity, 0, 100, "%", R.string.search_filter_similarity_hint, value -> {
            mSimilarity = value;
            Setting.putSearchSimilarity(value);
            mSearchPositions.clear();
            updateFilterControls();
            applyFilters(activeSiteKey);
        });
    }

    private void onAggregateMerge() {
        String activeSiteKey = getActiveSiteKey();
        mAggregateMerge = !mAggregateMerge;
        Setting.putAggregateSearchMerge(mAggregateMerge);
        dismissAggregateSourceDialog();
        mSearchPositions.clear();
        updateFilterControls();
        applyFilters(activeSiteKey);
    }

    private void showGroupPopup(View anchor) {
        if (!canFilterGroup()) return;
        if (mGroupPopup != null) mGroupPopup.dismiss();
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundResource(R.drawable.shape_search_scope_popup);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int padding = ResUtil.dp2px(GROUP_POPUP_PADDING_DP);
        content.setPadding(padding, padding, padding, padding);
        scroll.addView(content, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        addGroupPopupItem(content, getString(R.string.search_scope_all), "");
        for (String group : mGroups) addGroupPopupItem(content, group, group);
        mGroupPopup = new PopupWindow(scroll, groupPopupWidth(anchor), groupPopupHeight(), true);
        mGroupPopup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        mGroupPopup.setOutsideTouchable(true);
        mGroupPopup.setElevation(ResUtil.dp2px(12));
        mGroupPopup.setOnDismissListener(() -> {
            mGroupPopup = null;
            anchor.requestFocus();
        });
        mGroupPopup.showAsDropDown(anchor, anchor.getWidth() - mGroupPopup.getWidth(), ResUtil.dp2px(8), Gravity.NO_GRAVITY);
    }

    private int groupPopupWidth(View anchor) {
        int width = ResUtil.getTextWidth(getString(R.string.search_scope_all), 18);
        for (String group : mGroups) width = Math.max(width, ResUtil.getTextWidth(group, 18));
        width = Math.max(ResUtil.dp2px(GROUP_POPUP_MIN_WIDTH_DP), width + ResUtil.dp2px(56));
        return Math.min(Math.max(anchor.getWidth(), width), ResUtil.getScreenWidth() - ResUtil.dp2px(48));
    }

    private int groupPopupHeight() {
        int itemHeight = ResUtil.dp2px(GROUP_POPUP_ITEM_HEIGHT_DP);
        int gap = ResUtil.dp2px(GROUP_POPUP_ITEM_GAP_DP);
        int padding = ResUtil.dp2px(GROUP_POPUP_PADDING_DP);
        int rowHeight = itemHeight + gap * 2;
        int contentHeight = (mGroups.size() + 1) * rowHeight + padding * 2;
        return Math.min(contentHeight, GROUP_POPUP_MAX_ITEMS * rowHeight + padding * 2);
    }

    private void addGroupPopupItem(LinearLayout parent, String text, String group) {
        MaterialTextView view = new MaterialTextView(this);
        view.setText(text);
        view.setTextColor(ContextCompat.getColorStateList(this, R.color.selector_search_scope_text));
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setSingleLine(true);
        view.setEllipsize(TextUtils.TruncateAt.END);
        view.setIncludeFontPadding(false);
        view.setFocusable(true);
        view.setBackgroundResource(R.drawable.selector_search_scope_item);
        int padding = ResUtil.dp2px(20);
        view.setPadding(padding, 0, padding, 0);
        view.setSelected(Objects.equals(mFilterGroup, group));
        view.setOnClickListener(v -> {
            if (mGroupPopup != null) mGroupPopup.dismiss();
            setFilterGroup(group);
        });
        int gap = ResUtil.dp2px(GROUP_POPUP_ITEM_GAP_DP);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ResUtil.dp2px(GROUP_POPUP_ITEM_HEIGHT_DP));
        params.setMargins(gap, gap, gap, gap);
        parent.addView(view, params);
        if (Objects.equals(mFilterGroup, group)) view.post(view::requestFocus);
    }

    private void setFilterGroup(String group) {
        String activeSiteKey = getActiveSiteKey();
        mSearchPositions.clear();
        mFilterGroup = Objects.toString(group, "");
        Setting.putSearchScopeGroup(mFilterGroup);
        updateFilterControls();
        // 分组换了一次就要按新范围重建站点列表并重搜，不能只把已有结果过滤一遍。
        setSites();
        search();
        if (!mFilterGroup.isEmpty()) Notify.show(getString(R.string.search_scope_group_hint, mFilterGroup));
    }

    private boolean matchFilter(Site site) {
        return TextUtils.isEmpty(mFilterGroup) || site.inGroup(mFilterGroup);
    }

    private Collect addMasterCollect(List<Vod> items) {
        Site site = items.get(0).getSite();
        Collect collect = findCollect(mAllCollectItems, site.getKey());
        if (collect == null) {
            collect = new Collect(site, new ArrayList<>());
            mAllCollectItems.add(collect);
        }
        collect.getList().addAll(items);
        return collect;
    }

    private Collect findCollect(List<Collect> items, String siteKey) {
        for (Collect item : items) if (item.getSite().getKey().equals(siteKey)) return item;
        return null;
    }

    private String getActiveSiteKey() {
        if (mCollectAdapter == null || mCollectAdapter.getItemCount() == 0) return "all";
        return mCollectAdapter.getActivated().getSite().getKey();
    }

    private List<Collect> getFilteredCollectItems(String activeSiteKey) {
        List<Collect> items = new ArrayList<>();
        List<Vod> rawAll = new ArrayList<>();
        Collect all = Collect.all();
        all.setSelected("all".equals(activeSiteKey));
        items.add(all);
        for (int i = 1; i < mAllCollectItems.size(); i++) {
            Collect raw = mAllCollectItems.get(i);
            if (!matchFilter(raw.getSite())) continue;
            List<Vod> visible = SearchResultFilter.filter(raw.getList(), getKeyword(), mSimilarity);
            if (!SearchSourceVisibility.shouldShow(!visible.isEmpty())) continue;
            Collect item = new Collect(raw.getSite(), visible);
            item.setPage(mPaging.getPage(raw.getSite().getKey()));
            item.setSelected(raw.getSite().getKey().equals(activeSiteKey));
            rawAll.addAll(visible);
            items.add(item);
        }
        if (isAggregateMergeActive()) {
            SearchResultAggregator.Result aggregated = SearchResultAggregator.aggregate(rawAll, this::formatAggregateBadge);
            mAggregateSources.clear();
            mAggregateSources.putAll(aggregated.sourceMap());
            all.getList().addAll(aggregated.items());
            refreshAggregateSourceDialog();
        } else {
            mAggregateSources.clear();
            all.getList().addAll(rawAll);
        }
        if (getSelectedCollect(items) == all) all.setSelected(true);
        return items;
    }

    private Collect getSelectedCollect(List<Collect> items) {
        for (Collect item : items) if (item.isSelected()) return item;
        return items.get(0);
    }

    private void applyFilters(String activeSiteKey) {
        removeApplyCollect();
        mPendingItems.clear();
        mPendingAggregateRefresh = false;
        List<Collect> items = getFilteredCollectItems(activeSiteKey);
        Collect activated = getSelectedCollect(items);
        mCollectAdapter.setItems(items);
        int position = items.indexOf(activated);
        mCollectAdapter.setSelected(Math.max(0, position));
        RecyclerView collect = isSearchLandscape() ? mBinding.collectHorizontal : mBinding.collect;
        if (position >= 0) {
            if (collect instanceof androidx.leanback.widget.HorizontalGridView horizontal) horizontal.setSelectedPosition(position);
            if (collect instanceof androidx.leanback.widget.VerticalGridView vertical) vertical.setSelectedPosition(position);
        }
        restoreScroller(activated.getSite().getKey());
        setSearchItemsLazy(new ArrayList<>(activated.getList()));
        updateEmptyState(activated);
        mBinding.recycler.post(this::maybeLoadSelectedPage);
    }

    private void updateEmptyState(Collect activated) {
        String siteKey = activated.getSite().getKey();
        boolean loading = "all".equals(siteKey) ? mPaging.hasPending() : mPaging.isPending(siteKey);
        boolean show = mSimilarity > 0 && mSearchCompleted && !loading && activated.getList().isEmpty() && hasRawResults(siteKey);
        if (show) {
            String text = mSimilarity == 100 ? getString(R.string.search_filter_empty_exact) : getString(R.string.search_filter_empty, mSimilarity);
            mBinding.empty.setText(text);
        }
        mBinding.empty.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    private void restoreScroller(String siteKey) {
        if (mPaging.isPending(siteKey)) return;
        mScroller.reset();
        if ("all".equals(siteKey)) return;
        mScroller.setPage(mPaging.getPage(siteKey));
        mScroller.setEnable(mPaging.getPageCount(siteKey));
    }

    private void maybeLoadNextPage(String siteKey, boolean rawPageHasItems, boolean visiblePageHasItems) {
        if (!siteKey.equals(getActiveSiteKey())) return;
        if (!mPaging.shouldContinue(siteKey, mSimilarity > 0, rawPageHasItems, visiblePageHasItems)) return;
        restoreScroller(siteKey);
        mScroller.checkMore();
        if (mPaging.isPending(siteKey)) updateEmptyState(mCollectAdapter.getActivated());
    }

    private void maybeLoadSelectedPage() {
        if (mCollectAdapter == null || mCollectAdapter.getItemCount() == 0) return;
        Collect activated = mCollectAdapter.getActivated();
        String siteKey = activated.getSite().getKey();
        Collect raw = findCollect(mAllCollectItems, siteKey);
        maybeLoadNextPage(siteKey, raw != null && !raw.getList().isEmpty(), !activated.getList().isEmpty());
    }

    private boolean hasRawResults(String siteKey) {
        if (!"all".equals(siteKey)) {
            Collect raw = findCollect(mAllCollectItems, siteKey);
            return raw != null && !raw.getList().isEmpty();
        }
        for (int i = 1; i < mAllCollectItems.size(); i++) {
            Collect raw = mAllCollectItems.get(i);
            if (matchFilter(raw.getSite()) && !raw.getList().isEmpty()) return true;
        }
        return false;
    }

    private void search() {
        mSearchCompleted = false;
        mSearchPositions.clear();
        mBoundSearchSiteKey = "";
        mPaging.clear();
        removeApplyCollect();
        mCollectAdapter.clear();
        mSearchAdapter.clear();
        mPendingItems.clear();
        mPendingAggregateRefresh = false;
        mAggregateSources.clear();
        mAllCollectItems.clear();
        mScroller.reset();
        mBinding.result.setText(getResultTitle());
        mBinding.empty.setVisibility(View.GONE);
        if (mSites.isEmpty()) return;
        mAllCollectItems.add(Collect.all());
        if (Setting.getSearchResultSort() == 1) {
            for (Site site : mSites) mAllCollectItems.add(Collect.create(site));
        }
        applyFilters("all");
        mViewModel.searchContent(mSites, getKeyword(), false);
    }

    private String getResultTitle() {
        if (!effectiveGroup().isEmpty()) return getString(R.string.search_result_group, effectiveGroup(), getKeyword());
        if (!getSiteKey().isEmpty()) return getString(R.string.search_result_current, getKeyword());
        return getString(R.string.collect_result, getKeyword());
    }

    private int getCount() {
        return Math.max(1, Setting.getSearchColumn() == SearchAdapter.MODE_GRID ? getAutoCount() : 2);
    }

    private int getAutoCount() {
        return Product.getColumn();
    }

    private boolean isSearchLandscape() {
        return Setting.getSearchUi() == 0;
    }

    private void setSearchColumn() {
        int iconRes;
        switch (Setting.getSearchColumn()) {
            case SearchAdapter.MODE_LIST: iconRes = R.drawable.ic_site_detail; break;
            case SearchAdapter.MODE_TEXT: iconRes = R.drawable.ic_site_single_column; break;
            default: iconRes = R.drawable.ic_site_double_column; break;
        }
        mBinding.searchColumn.setImageResource(iconRes);
        String description = getSearchColumnDescription();
        mBinding.searchColumn.setContentDescription(description);
    }

    private String getSearchColumnDescription() {
        String[] options = getResources().getStringArray(R.array.select_search_column);
        int column = Setting.getSearchColumn();
        String current = options[column - 1];
        String next = options[column % 3];
        return getString(R.string.setting_search_column) + ": " + current + " → " + next;
    }

    private void toggleSearchColumn() {
        Setting.putSearchColumn(Setting.getSearchColumn() % 3 + 1);
        applyMode();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_MENU) {
            toggleSearchColumn();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    private void applyMode() {
        mSearchPositions.clear();
        mBoundSearchSiteKey = "";
        int count = getCount();
        GridLayoutManager layoutManager = (GridLayoutManager) mBinding.recycler.getLayoutManager();
        if (layoutManager != null) layoutManager.setSpanCount(count);
        mBinding.recycler.setItemViewCacheSize(count * 3);
        mSearchAdapter.setSize(getItemWidth(count), getItemHeight(count));
        mSearchAdapter.setMode(Setting.getSearchColumn());
        setSearchColumn();
        mBinding.recycler.scrollToPosition(0);
    }

    private int getItemWidth(int count) {
        int width = getResultWidth();
        int spacing = ResUtil.dp2px(8) * (count - 1);
        return (width - spacing) / count;
    }

    private int getResultWidth() {
        return ResUtil.getScreenWidth() - ResUtil.dp2px(isSearchLandscape() ? 48 : 220);
    }

    private int getItemHeight(int count) {
        return (int) (getItemWidth(count) / SEARCH_CARD_RATIO);
    }

    /** 收到"有新结果"的信号就把队列里攒下的全部取走：合并多少次信号都不会漏结果。 */
    private void drainSearch() {
        if (mViewModel == null) return;
        for (Result result : mViewModel.drainSearchBacklog()) setCollect(result);
    }

    private void setCollect(Result result) {
        if (result == null || result.getList().isEmpty()) return;
        // 去播放途中不刷列表，但结果不能丢：留在队列里，回到前台再用 drainSearch 补。
        if (mLeavingForPlayback) {
            mViewModel.restoreSearchResult(result);
            return;
        }
        mPaging.recordInitial(result.getVod().getSiteKey(), result.getPageCount(), SearchPageState.pageToken(result.getList()));
        applySearchResult(result);
    }

    private void setSearch(Result result) {
        if (result == null) return;
        boolean hasItems = !result.getList().isEmpty();
        String resultSiteKey = hasItems ? result.getVod().getSiteKey() : "";
        SearchPageState.Completion completion = mPaging.complete(resultSiteKey, hasItems, result.getPageCount(), SearchPageState.pageToken(result.getList()));
        if (!completion.handled()) return;
        Collect raw = findCollect(mAllCollectItems, completion.siteKey());
        if (completion.accepted() && raw != null) raw.setPage(completion.page());
        restoreScroller(getActiveSiteKey());
        if (mLeavingForPlayback) return;
        if (!completion.accepted()) {
            if (mCollectAdapter.getItemCount() > 0) updateEmptyState(mCollectAdapter.getActivated());
            if (!completion.siteKey().equals(getActiveSiteKey())) maybeLoadSelectedPage();
            return;
        }
        applySearchResult(result);
        if (!completion.siteKey().equals(getActiveSiteKey())) maybeLoadSelectedPage();
    }

    private void applySearchResult(Result result) {
        List<Vod> rawItems = new ArrayList<>(result.getList());
        Collect raw = addMasterCollect(rawItems);
        raw.setPage(mPaging.getPage(raw.getSite().getKey()));
        if (!matchFilter(raw.getSite())) return;
        List<Vod> visible = SearchResultFilter.filter(rawItems, getKeyword(), mSimilarity);
        updateProjectedCollect(raw, visible);
        if (visible.isEmpty()) {
            updateEmptyState(mCollectAdapter.getActivated());
            maybeLoadNextPage(raw.getSite().getKey(), true, false);
            return;
        }
        String activeSiteKey = getActiveSiteKey();
        if (isAggregateMergeActive()) {
            List<Vod> rawAll = new ArrayList<>();
            for (int i = 1; i < mCollectAdapter.getItemCount(); i++) rawAll.addAll(mCollectAdapter.get(i).getList());
            SearchResultAggregator.Result aggregated = SearchResultAggregator.aggregate(rawAll, this::formatAggregateBadge);
            mAggregateSources.clear();
            mAggregateSources.putAll(aggregated.sourceMap());
            if (mCollectAdapter.getItemCount() > 0) {
                List<Vod> allList = mCollectAdapter.get(0).getList();
                allList.clear();
                allList.addAll(aggregated.items());
            }
            refreshAggregateSourceDialog();
            if ("all".equals(activeSiteKey)) syncAggregateSearchItems(aggregated.items());
            else if (raw.getSite().getKey().equals(activeSiteKey)) addSearchItems(visible);
        } else {
            mCollectAdapter.add(visible);
            if ("all".equals(activeSiteKey) || raw.getSite().getKey().equals(activeSiteKey)) addSearchItems(visible);
        }
        updateEmptyState(mCollectAdapter.getActivated());
    }

    private int getProjectedCollectPosition(String siteKey) {
        int position = 1;
        for (int i = 1; i < mAllCollectItems.size(); i++) {
            Collect item = mAllCollectItems.get(i);
            if (item.getSite().getKey().equals(siteKey)) break;
            if (mCollectAdapter.findCollectIndex(item.getSite().getKey()) >= 0) position++;
        }
        return position;
    }

    private void updateProjectedCollect(Collect raw, List<Vod> visible) {
        int index = mCollectAdapter.findCollectIndex(raw.getSite().getKey());
        if (index < 0) {
            if (visible.isEmpty()) return;
            Collect collect = new Collect(raw.getSite(), new ArrayList<>(visible));
            collect.setPage(mPaging.getPage(raw.getSite().getKey()));
            mCollectAdapter.add(getProjectedCollectPosition(raw.getSite().getKey()), collect);
        } else {
            Collect collect = mCollectAdapter.get(index);
            collect.setPage(mPaging.getPage(raw.getSite().getKey()));
            if (!visible.isEmpty()) collect.getList().addAll(visible);
            mCollectAdapter.update(index, collect);
        }
    }

    private void addSearchItems(List<Vod> items) {
        if (mScrolling) mPendingItems.addAll(items);
        else mSearchAdapter.appendSource(items, getCount() * 4);
    }

    private void syncAggregateSearchItems(List<Vod> items) {
        if (mScrolling) {
            mPendingAggregateRefresh = true;
            return;
        }
        if (mBinding.recycler.isComputingLayout()) {
            mBinding.recycler.post(() -> syncAggregateSearchItems(items));
            return;
        }
        mSearchAdapter.syncSource(items, getCount() * 4);
    }

    private void flushPendingItems() {
        if (mPendingAggregateRefresh) {
            mPendingAggregateRefresh = false;
            if (isAggregateMergeActive() && "all".equals(getActiveSiteKey()) && mCollectAdapter.getItemCount() > 0) {
                syncAggregateSearchItems(new ArrayList<>(mCollectAdapter.get(0).getList()));
            }
        }
        if (mPendingItems.isEmpty()) return;
        mSearchAdapter.appendSource(new ArrayList<>(mPendingItems), getCount() * 4);
        mPendingItems.clear();
    }

    private void focusSearchTarget(int position) {
        int generation = ++mSearchFocusGeneration;
        if (mSearchFocusRequest != null) App.removeCallbacks(mSearchFocusRequest);
        mSearchFocusRequest = () -> {
            if (generation != mSearchFocusGeneration || isFinishing() || isDestroyed()) return;
            if (!canFocusSearchResult(position)) return;
            RecyclerView.LayoutManager manager = mBinding.recycler.getLayoutManager();
            View target = manager == null ? null : manager.findViewByPosition(position);
            if (target != null) {
                alignSearchResultCard(position, target);
                requestSearchResultFocus(position, generation);
            } else {
                scrollToSearchResult(position);
                mBinding.recycler.post(() -> {
                    if (generation != mSearchFocusGeneration || isFinishing() || isDestroyed()) return;
                    View laidOutTarget = mBinding.recycler.getLayoutManager() == null ? null : mBinding.recycler.getLayoutManager().findViewByPosition(position);
                    if (laidOutTarget != null) {
                        alignSearchResultCard(position, laidOutTarget);
                        requestSearchResultFocus(position, generation);
                    }
                });
            }
        };
        App.post(mSearchFocusRequest);
    }

    private void requestSearchResultFocus(int position, int generation) {
        mBinding.recycler.post(() -> {
            if (generation != mSearchFocusGeneration || isFinishing() || isDestroyed()) return;
            View target = mBinding.recycler.getLayoutManager() == null ? null : mBinding.recycler.getLayoutManager().findViewByPosition(position);
            if (target != null) target.requestFocus();
        });
    }

    private boolean canFocusSearchResult(int position) {
        return mBinding != null && mBinding.recycler != null && mSearchAdapter != null
                && position >= 0 && position < mSearchAdapter.getItemCount();
    }

    private void scrollToSearchResult(int position) {
        RecyclerView.LayoutManager manager = mBinding.recycler.getLayoutManager();
        if (manager instanceof GridLayoutManager layoutManager) layoutManager.scrollToPosition(position);
    }

    private void alignSearchResultCard(int position, View focusedView) {
        if (focusedView == null || mBinding == null || mBinding.recycler.getHeight() <= 0) return;
        RecyclerView.LayoutManager manager = mBinding.recycler.getLayoutManager();
        if (!(manager instanceof GridLayoutManager layoutManager)) return;
        int cardHeight = focusedView.getHeight();
        if (cardHeight <= 0) return;
        int spanCount = Math.max(1, layoutManager.getSpanCount());
        int rowStart = Math.max(0, position - position % spanCount);
        int padding = ResUtil.dp2px(8);
        int bottom = mBinding.recycler.getHeight() - mBinding.recycler.getPaddingBottom() - padding;
        int offset = Math.max(mBinding.recycler.getPaddingTop(), bottom - cardHeight);
        mBinding.recycler.stopScroll();
        layoutManager.scrollToPositionWithOffset(rowStart, offset);
    }

    private void preloadNextRows(int count) {
        RecyclerView.LayoutManager manager = mBinding.recycler.getLayoutManager();
        if (!(manager instanceof GridLayoutManager layoutManager)) return;
        int first = layoutManager.findFirstVisibleItemPosition();
        int last = layoutManager.findLastVisibleItemPosition();
        if (first < 0 || last < 0) return;
        int direction = last >= first ? last + 1 : first + 1;
        ensureSearchItemsLoaded(direction, count * 2);
    }

    private void ensureSearchRows(int count, int rows) {
        RecyclerView.LayoutManager manager = mBinding.recycler.getLayoutManager();
        if (!(manager instanceof GridLayoutManager layoutManager)) return;
        int last = layoutManager.findLastVisibleItemPosition();
        if (last < 0) return;
        ensureSearchItemsLoaded(last + 1, count * rows);
    }

    private void ensureSearchItemsLoaded(int position, int count) {
        if (mBinding.recycler.isComputingLayout()) {
            mBinding.recycler.post(() -> ensureSearchItemsLoaded(position, count));
            return;
        }
        mSearchAdapter.ensureLoaded(position, count);
    }

    @Override
    public void onItemClick(int position, Collect item) {
        scheduleCollect(position, 0);
    }

    @Override
    public boolean onCollectKey(int position, int keyCode, KeyEvent event) {
        if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
        if (isSearchLandscape()) {
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                mBinding.searchColumn.requestFocus();
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) return focusFirstResult();
            if (position == 0 && keyCode == KeyEvent.KEYCODE_DPAD_LEFT) return true;
            return false;
        }
        // 横排站点的左右键交给列表导航；只有竖排站点按右键进入搜索结果。
        if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) return focusFirstSearchResult();
        // 在第一项按上键，跳转到切换按钮
        if (position == 0 && keyCode == KeyEvent.KEYCODE_DPAD_UP) {
            mBinding.searchColumn.requestFocus();
            return true;
        }
        return false;
    }

    private void scheduleCollect(int position, long delayMillis) {
        if (position < 0 || position >= mCollectAdapter.getItemCount()) return;
        saveSearchPosition(getActiveSiteKey());
        Collect item = mCollectAdapter.get(position);
        String siteKey = item.getSite().getKey();
        boolean same = siteKey.equals(getActiveSiteKey());
        mCollectAdapter.setSelected(position);
        if (!same) mBoundSearchSiteKey = "";
        restoreScroller(siteKey);
        mPendingItems.clear();
        mPendingAggregateRefresh = false;
        if (same && delayMillis > 0 && siteKey.equals(mPendingCollectSiteKey)) return;
        applyCollectDeferred(siteKey, delayMillis);
    }

    private void applyCollectDeferred(String siteKey, long delayMillis) {
        removeApplyCollect();
        mPendingCollectSiteKey = siteKey;
        mApplyCollect = () -> {
            if (isFinishing() || isDestroyed()) return;
            Collect activated = mCollectAdapter.findActivated(siteKey);
            if (activated == null) return;
            setSearchItemsLazy(new ArrayList<>(activated.getList()));
            updateEmptyState(activated);
            maybeLoadSelectedPage();
        };
        App.post(mApplyCollect, delayMillis);
    }

    private void removeApplyCollect() {
        if (mApplyCollect != null) App.removeCallbacks(mApplyCollect);
        mApplyCollect = null;
        mPendingCollectSiteKey = "";
    }

    private void setSearchItemsLazy(List<Vod> items) {
        String siteKey = getActiveSiteKey();
        mBoundSearchSiteKey = siteKey;
        SearchPosition saved = mSearchPositions.get(siteKey);
        int position = saved == null ? 0 : saved.adapterPosition;
        mSearchAdapter.setSource(items, Math.max(getCount() * 4, position + getCount()));
        mBinding.recycler.post(() -> {
            if (!siteKey.equals(getActiveSiteKey())) return;
            restoreSearchPosition(siteKey);
            ensureSearchRows(getCount(), 2);
            preloadNextRows(getCount());
        });
    }

    private void saveSearchPosition(String siteKey) {
        if (TextUtils.isEmpty(siteKey) || mBinding == null || mBinding.recycler == null) return;
        RecyclerView.LayoutManager manager = mBinding.recycler.getLayoutManager();
        if (!(manager instanceof GridLayoutManager layoutManager)) return;
        int position = layoutManager.findFirstVisibleItemPosition();
        if (position == RecyclerView.NO_POSITION) return;
        View first = layoutManager.findViewByPosition(position);
        if (first == null) return;
        int offset = first.getTop() - mBinding.recycler.getPaddingTop();
        mSearchPositions.put(siteKey, new SearchPosition(position, offset));
    }

    private void restoreSearchPosition(String siteKey) {
        RecyclerView.LayoutManager manager = mBinding.recycler.getLayoutManager();
        if (!(manager instanceof GridLayoutManager layoutManager)) return;
        int itemCount = mSearchAdapter == null ? 0 : mSearchAdapter.getItemCount();
        if (itemCount <= 0) return;
        SearchPosition saved = mSearchPositions.get(siteKey);
        int position = saved == null ? 0 : Math.min(saved.adapterPosition, itemCount - 1);
        int offset = saved == null ? 0 : saved.offset;
        layoutManager.scrollToPositionWithOffset(Math.max(0, position), offset);
    }

    private boolean focusFirstSearchResult() {
        if (mSearchAdapter == null) return false;
        String siteKey = getActiveSiteKey();
        if (!siteKey.equals(mBoundSearchSiteKey)) {
            removeApplyCollect();
            Collect activated = mCollectAdapter.findActivated(siteKey);
            if (activated == null) return false;
            setSearchItemsLazy(new ArrayList<>(activated.getList()));
            updateEmptyState(activated);
            maybeLoadSelectedPage();
        }
        if (mSearchAdapter.getItemCount() == 0) return false;
        mBinding.recycler.post(() -> {
            if (!siteKey.equals(mBoundSearchSiteKey) || !siteKey.equals(getActiveSiteKey())) return;
            restoreSearchPosition(siteKey);
            mBinding.recycler.post(() -> {
                if (!siteKey.equals(mBoundSearchSiteKey) || !siteKey.equals(getActiveSiteKey())) return;
                RecyclerView.LayoutManager manager = mBinding.recycler.getLayoutManager();
                SearchPosition saved = mSearchPositions.get(siteKey);
                int itemCount = mSearchAdapter == null ? 0 : mSearchAdapter.getItemCount();
                int position = saved == null || itemCount <= 0 ? 0 : Math.min(saved.adapterPosition, itemCount - 1);
                View target = manager == null ? null : manager.findViewByPosition(position);
                if (target != null) target.requestFocus();
                else mBinding.recycler.requestFocus();
            });
        });
        return true;
    }

    @Override
    public void onItemClick(Vod item) {
        if (isAggregateMergeActive() && "all".equals(getActiveSiteKey())) {
            List<Vod> sources = mAggregateSources.get(item.getId());
            if (sources != null && sources.size() > 1) {
                showAggregateSourceDialog(item.getId(), item.getName(), sources);
                return;
            }
        }
        openVod(item);
    }

    private void showAggregateSourceDialog(String groupId, String title, List<Vod> sources) {
        dismissAggregateSourceDialog();
        mAggregateDialogGroupId = groupId == null ? "" : groupId;
        mAggregateSourceDialog = AggregateSourceDialog.show(this, title, sortAggregateSources(sources), this::openVod, () -> {
            mAggregateSourceDialog = null;
            mAggregateDialogGroupId = "";
        });
    }

    private void refreshAggregateSourceDialog() {
        if (mAggregateSourceDialog == null || TextUtils.isEmpty(mAggregateDialogGroupId)) return;
        List<Vod> sources = mAggregateSources.get(mAggregateDialogGroupId);
        if (sources != null && !sources.isEmpty()) mAggregateSourceDialog.updateItems(sortAggregateSources(sources));
    }

    private void dismissAggregateSourceDialog() {
        AggregateSourceDialog dialog = mAggregateSourceDialog;
        mAggregateSourceDialog = null;
        mAggregateDialogGroupId = "";
        if (dialog != null && dialog.isAdded()) dialog.dismissAllowingStateLoss();
    }

    private List<Vod> sortAggregateSources(List<Vod> sources) {
        List<Vod> sorted = new ArrayList<>(sources);
        if (Setting.getSearchResultSort() != 1) sorted.sort(SiteHealthStore::compareVods);
        return sorted;
    }

    private void openVod(Vod item) {
        if (!item.isFolder() && isHistoryResume()) {
            HistoryResumeCoordinator.openSelected(this, getHistoryResumeCid(), getHistoryResumeKey(), getHistoryResumeTargetCid(), item);
            return;
        }
        long start = System.currentTimeMillis();
        setResult(Activity.RESULT_OK);
        mLeavingForPlayback = true;
        mPaging.cancelPending();
        restoreScroller(getActiveSiteKey());
        removeApplyCollect();
        SpiderDebug.log("collect-flow", "item click site=%s id=%s name=%s folder=%s", item.getSiteKey(), item.getId(), item.getName(), item.isFolder());
        if (item.isFolder()) {
            if (isHistoryResume()) VodActivity.start(this, item.getSiteKey(), Result.folder(item), 0, getHistoryResumeCid(), getHistoryResumeKey(), getHistoryResumeTargetCid());
            else VodActivity.start(this, item.getSiteKey(), Result.folder(item));
        } else {
            String pic = item.getPic().isEmpty() ? getPic() : item.getPic();
            VideoActivity.collect(this, item.getSiteKey(), item, pic, getWallPic(), getKeyword());
        }
        SpiderDebug.log("collect-flow", "activity launch requested cost=%dms", System.currentTimeMillis() - start);
        App.post(() -> {
            long cleanup = System.currentTimeMillis();
            if (mViewModel != null) mViewModel.stopSearch();
            mPendingItems.clear();
            if (canLoadImage()) Glide.with(this).pauseRequests();
            SpiderDebug.log("collect-flow", "leave cleanup cost=%dms", System.currentTimeMillis() - cleanup);
        }, 200);
    }

    @Override
    public boolean onItemKey(int position, int keyCode, KeyEvent event) {
        if (event.getAction() != KeyEvent.ACTION_DOWN || position < 0) return false;
        int count = getCount();
        if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) return onSearchDown(position, count);
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP) return onSearchUp(position, count);
        if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) return position % count == count - 1;
        return false;
    }

    private boolean onSearchUp(int position, int count) {
        if (position < count) {
            if (isSearchLandscape()) focusSelectedCollect();
            else mBinding.searchColumn.requestFocus();
            return true;
        }
        return false;
    }

    private boolean focusFirstResult() {
        return focusFirstSearchResult();
    }

    private void focusSelectedCollect() {
        RecyclerView collect = isSearchLandscape() ? mBinding.collectHorizontal : mBinding.collect;
        int position = mCollectAdapter != null ? mCollectAdapter.getPosition() : 0;
        RecyclerView.ViewHolder holder = collect.findViewHolderForAdapterPosition(position);
        if (holder != null) holder.itemView.requestFocus();
        else collect.requestFocus();
    }

    private boolean onSearchDown(int position, int count) {
        int next = position + count;
        if (next + count >= mSearchAdapter.getItemCount()) flushPendingItems();
        mSearchAdapter.ensureLoaded(next + 1, count * 3);
        boolean bottom = next >= mSearchAdapter.getItemCount();
        if (bottom) {
            mScroller.checkMore();
            return true;
        }
        focusSearchTarget(next);
        return true;
    }

    @Override
    public boolean onLoadMore(String page) {
        String siteKey = getActiveSiteKey();
        if ("all".equals(siteKey)) return false;
        Collect raw = findCollect(mAllCollectItems, siteKey);
        if (raw == null || raw.getList().isEmpty()) return false;
        int requestedPage;
        try {
            requestedPage = Integer.parseInt(page);
        } catch (NumberFormatException e) {
            return false;
        }
        if (!mPaging.begin(siteKey, requestedPage)) return false;
        try {
            mViewModel.searchContent(raw.getSite(), getKeyword(), false, page);
        } catch (RuntimeException e) {
            mPaging.cancelPending();
            restoreScroller(siteKey);
            return false;
        }
        return true;
    }

    @Override
    protected void onBackInvoked() {
        removeApplyCollect();
        mPaging.cancelPending();
        mViewModel.stopSearch();
        super.onBackInvoked();
    }

    @Override
    protected void onResume() {
        super.onResume();
        mLeavingForPlayback = false;
        drainSearch();
        if (canLoadImage()) Glide.with(this).resumeRequests();
    }

    private static final class SearchPosition {
        private final int adapterPosition;
        private final int offset;

        private SearchPosition(int adapterPosition, int offset) {
            this.adapterPosition = Math.max(0, adapterPosition);
            this.offset = offset;
        }
    }

    @Override
    protected void onDestroy() {
        if (mBinding != null) {
            mBinding.recycler.removeOnScrollListener(mScroller);
            if (mImageScrollListener != null) mBinding.recycler.removeOnScrollListener(mImageScrollListener);
        }
        if (mViewModel != null) mViewModel.stopSearch();
        mPaging.clear();
        removeApplyCollect();
        if (mGroupPopup != null) mGroupPopup.dismiss();
        dismissAggregateSourceDialog();
        mPendingItems.clear();
        mAggregateSources.clear();
        mAllCollectItems.clear();
        SiteHealthStore.flush();
        super.onDestroy();
    }
}
