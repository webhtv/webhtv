package com.fongmi.android.tv.ui.activity;

import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.HorizontalScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.ActivityLegadoSearchBinding;
import com.fongmi.android.tv.reader.source.LegadoBookService;
import com.fongmi.android.tv.reader.source.LegadoSearchSession;
import com.fongmi.android.tv.reader.source.LegadoSource;
import com.fongmi.android.tv.reader.source.LegadoSourceStore;
import com.fongmi.android.tv.theme.WebHtvAlertDialogBuilder;
import com.fongmi.android.tv.ui.adapter.LegadoBrowseAdapter;
import com.fongmi.android.tv.ui.adapter.LegadoSearchGroupAdapter;
import com.fongmi.android.tv.ui.base.BaseActivity;
import com.fongmi.android.tv.ui.novel.ReaderToast;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 找书页：全源搜索，或从某个书源直接进源浏览。
 * 搜索结果按书名 + 作者聚合，角标是来源数；点结果先进详情页，由详情页决定收藏或阅读。
 */
public class LegadoSearchActivity extends BaseActivity
        implements LegadoSearchGroupAdapter.OnClickListener, LegadoSearchSession.Listener {

    public static final String EXTRA_SOURCE_ID = "legadoSourceId";
    public static final String EXTRA_BROWSE = "legadoBrowse";
    public static final String EXTRA_BOOK_URL = "legadoBookUrl";
    public static final String EXTRA_BOOK_NAME = "legadoBookName";
    public static final String EXTRA_BOOK_AUTHOR = "legadoBookAuthor";
    public static final String EXTRA_BOOK_COVER = "legadoBookCover";
    public static final String EXTRA_BOOK_INTRO = "legadoBookIntro";
    public static final String EXTRA_BOOK_KIND = "legadoBookKind";
    public static final String EXTRA_BOOK_WORD_COUNT = "legadoBookWordCount";
    public static final String EXTRA_BOOK_VARIABLE = "legadoBookVariable";
    public static final String EXTRA_GROUP_KEY = "legadoGroupKey";

    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    /** “更多”与最后一个分类之间留的呼吸距离；按钮宽度和 marginEnd 直接取自其 LayoutParams。 */
    private static final int CATEGORY_MORE_GAP_DP = 12;

    private ActivityLegadoSearchBinding mBinding;
    private LegadoSearchGroupAdapter mAdapter;
    private LegadoBrowseAdapter browseAdapter;
    private LegadoSource selectedSource;
    private List<LegadoBookService.Category> categories = new ArrayList<>();
    private AlertDialog categoryDialog;
    private int categoryIndex = -1;
    private int page;
    private int generation;
    private volatile boolean loading;
    private final LegadoSearchSession session = LegadoSearchSession.get();
    private final Set<String> allowedGroups = new LinkedHashSet<>();
    private final Set<String> knownGroups = new LinkedHashSet<>();
    private boolean groupFilterReady;
    private String searchKeyword = "";
    /** 电视端：遥控键接管与焦点修复只在 leanback 变体生效，手机保持原样。 */
    private boolean tvDevice;

    public static Intent browseIntent(Context context, String sourceId) {
        Intent intent = new Intent(context, LegadoSearchActivity.class);
        intent.putExtra(EXTRA_SOURCE_ID, sourceId);
        intent.putExtra(EXTRA_BROWSE, true);
        return intent;
    }

    @Override
    protected ViewBinding getBinding() {
        return mBinding = ActivityLegadoSearchBinding.inflate(getLayoutInflater());
    }

    @Override
    protected void initView(Bundle savedInstanceState) {
        mAdapter = new LegadoSearchGroupAdapter(this);
        browseAdapter = new LegadoBrowseAdapter(this::openDetail);
        mBinding.recycler.setLayoutManager(new LinearLayoutManager(this));
        mBinding.recycler.setHasFixedSize(true);
        mBinding.recycler.setAdapter(mAdapter);
        mBinding.back.setOnClickListener(v -> finish());
        mBinding.search.setOnClickListener(v -> startSearch());
        mBinding.query.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                startSearch();
                return true;
            }
            return false;
        });
        mBinding.more.setOnClickListener(v -> {
            if (selectedSource != null) loadPage(false);
            else session.stop();
        });
        mBinding.categoryMore.setOnClickListener(v -> showCategoryPicker());

        String sourceId = getIntent().getStringExtra(EXTRA_SOURCE_ID);
        boolean browse = getIntent().getBooleanExtra(EXTRA_BROWSE, false);
        session.addListener(this);
        if (browse && !TextUtils.isEmpty(sourceId)) {
            // 浏览只有当前这一个源，列表按 Legado 发现页展示书目，不再聚合“N 个书源”。
            mBinding.recycler.setAdapter(browseAdapter);
            selectedSource = LegadoSourceStore.get().find(sourceId);
            if (selectedSource == null) {
                ReaderToast.show(this, getString(R.string.reader_source_no_source));
                finish();
                return;
            }
            mBinding.searchRow.setVisibility(View.GONE);
            mBinding.filter.setVisibility(View.GONE);
            mBinding.title.setText(selectedSource.displayName());
            loadCategories();
        } else {
            mBinding.categoryBar.setVisibility(View.GONE);
            mBinding.query.requestFocus();
            mBinding.filter.setVisibility(View.VISIBLE);
            mBinding.filter.setOnClickListener(v -> showSourceFilter());
            loadFilter();
            mBinding.empty.setText(R.string.reader_source_search_hint);
            mBinding.empty.setVisibility(View.VISIBLE);
            LegadoSearchSession.Snapshot s = session.snapshot();
            if (!TextUtils.isEmpty(s.query) && !s.groups.isEmpty()) {
                mBinding.query.setText(s.query);
                searchKeyword = s.query;
                renderSession(s);
            } else {
                updateFilterLabel();
            }
        }
    }

    private void loadCategories() {
        mBinding.loading.setVisibility(View.VISIBLE);
        mBinding.loadingText.setText(R.string.reader_source_searching);
        IO.execute(() -> {
            List<LegadoBookService.Category> list = LegadoBookService.categories(selectedSource);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                mBinding.loading.setVisibility(View.GONE);
                categories = list;
                mBinding.categories.removeAllViews();
                if (list.isEmpty()) {
                    mBinding.empty.setText(R.string.reader_source_explore_empty);
                    mBinding.empty.setVisibility(View.VISIBLE);
                    return;
                }
                mBinding.categoryBar.setVisibility(View.VISIBLE);
                reserveCategoryMoreSpace();
                for (int i = 0; i < list.size(); i++) addCategoryChip(i, list.get(i).name);
                mBinding.categoryScroll.post(() -> updateCategoryMore());
                selectCategory(0, true);
            });
        });
    }

    private void addCategoryChip(int index, String name) {
        TextView chip = new TextView(this);
        chip.setText(name);
        chip.setTextSize(14);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(dp(14), 0, dp(14), 0);
        chip.setMinHeight(dp(38));
        // 分类条画在壁纸上，条目底是 28% 黑的玻璃（与直播列表同值）：选中用浅蓝
        // webhtv_reader_accent，未选中用白色 80%，两者在深色玻璃上都够亮。
        chip.setBackgroundResource(R.drawable.selector_reader_chip);
        chip.setClickable(true);
        chip.setFocusable(true);
        chip.setOnClickListener(v -> selectCategory(index, true));
        mBinding.categories.addView(chip, new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT));
        if (index > 0) ((android.widget.LinearLayout.LayoutParams) chip.getLayoutParams()).setMarginStart(dp(8));
    }

    /**
     * 给右上角的“更多”留出真实占位：它叠在 {@code category_scroll} 之上（FrameLayout 覆盖），
     * 滚动区右侧必须按“按钮宽度 + 它的 marginEnd + 一点呼吸”预留，否则最后一个分类会滑到
     * 按钮底下被挡住。此前这里写死 72dp，而按钮实际占 56dp + 20dp = 76dp，预留比占用还窄。
     * 占位直接取按钮自身的 LayoutParams（XML 里是固定 56dp），不再另存一份魔数。
     */
    private void reserveCategoryMoreSpace() {
        android.view.ViewGroup.LayoutParams lp = mBinding.categoryMore.getLayoutParams();
        int reserved = lp.width + dp(CATEGORY_MORE_GAP_DP);
        if (lp instanceof android.view.ViewGroup.MarginLayoutParams margins) reserved += margins.getMarginEnd();
        mBinding.categoryScroll.setPaddingRelative(
                mBinding.categoryScroll.getPaddingStart(),
                mBinding.categoryScroll.getPaddingTop(),
                reserved,
                mBinding.categoryScroll.getPaddingBottom());
    }

    /** 分类多到一屏放不下时，右侧露出“更多”，点开是换行的完整分类列表。 */
    private void updateCategoryMore() {
        if (categories.size() <= 1) {
            mBinding.categoryMore.setVisibility(View.GONE);
            return;
        }
        HorizontalScrollView scroll = mBinding.categoryScroll;
        // 可视区就是滚动区去掉自己左右内边距后的部分：右侧那一段正是给“更多”预留的占位。
        int viewport = scroll.getWidth() - scroll.getPaddingStart() - scroll.getPaddingEnd();
        int content = mBinding.categories.getWidth();
        mBinding.categoryMore.setVisibility(content > viewport ? View.VISIBLE : View.GONE);
    }

    private void showCategoryPicker() {
        if (categories.isEmpty()) return;
        android.widget.GridLayout grid = new android.widget.GridLayout(this);
        grid.setColumnCount(3);
        final android.widget.TextView[] firstChip = new android.widget.TextView[1];
        final android.widget.TextView[] activeChip = new android.widget.TextView[1];
        grid.setPadding(dp(12), dp(8), dp(12), dp(8));
        for (int i = 0; i < categories.size(); i++) {
            TextView chip = new TextView(this);
            chip.setText(categories.get(i).name);
            chip.setTextSize(14);
            chip.setGravity(Gravity.CENTER);
            chip.setMinHeight(dp(40));
            chip.setPadding(dp(10), 0, dp(10), 0);
            chip.setBackgroundResource(R.drawable.selector_reader_focus);
            chip.setClickable(true);
            chip.setFocusable(true);
            boolean active = i == categoryIndex;
            chip.setTextColor(active ? colorPrimary() : colorOnSurfaceVariant());
            chip.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            android.widget.GridLayout.LayoutParams params = new android.widget.GridLayout.LayoutParams();
            params.width = 0;
            params.columnSpec = android.widget.GridLayout.spec(i % 3, 1f);
            params.setMargins(dp(4), dp(4), dp(4), dp(4));
            grid.addView(chip, params);
            if (firstChip[0] == null) firstChip[0] = chip;
            if (active) activeChip[0] = chip;
            final int index = i;
            chip.setOnClickListener(v -> {
                selectCategory(index, true);
                if (categoryDialog != null && categoryDialog.isShowing()) categoryDialog.dismiss();
            });
        }
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(grid);
        scroll.setLayoutParams(new android.view.ViewGroup.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, dp(360)));
        // 平台 AlertDialog.Builder 走的是 android:alertDialogTheme，面板是直角矩形，和 App 里
        // 其它弹窗那套 Material 圆角（ThemeOverlay.WebHTV.Dialog + MaterialAlertDialog.WebHTV.Rounded，
        // 半径 22dp）不一致。用统一的 WebHtvAlertDialogBuilder 构造，圆角与配色都跟着主题。
        categoryDialog = new WebHtvAlertDialogBuilder(this)
                .setTitle("选择分类")
                .setView(scroll)
                .setNegativeButton("取消", null)
                .create();
        categoryDialog.setOnShowListener(d -> {
            // 电视端：进来先停当前分类（没有就停第一个），方向键在分类之间移动。
            android.widget.TextView target = activeChip[0] != null ? activeChip[0] : firstChip[0];
            if (target != null) target.post(target::requestFocus);
        });
        categoryDialog.show();
    }

    private void selectCategory(int index, boolean load) {
        if (index < 0 || index >= categories.size()) return;
        categoryIndex = index;
        for (int i = 0; i < mBinding.categories.getChildCount(); i++) {
            View child = mBinding.categories.getChildAt(i);
            if (!(child instanceof TextView)) continue;
            boolean active = i == index;
            ((TextView) child).setTextColor(active ? colorPrimary() : colorOnSurfaceVariant());
            ((TextView) child).setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        }
        if (load) {
            page = 0;
            mAdapter.setItems(new ArrayList<>());
            loadPage(true);
        }
    }

    private void startSearch() {
        if (selectedSource != null) return;
        String keyword = mBinding.query.getText() == null ? "" : mBinding.query.getText().toString().trim();
        if (TextUtils.isEmpty(keyword)) {
            ReaderToast.show(this, getString(R.string.reader_source_search_hint));
            return;
        }
        searchKeyword = keyword;
        if (tvDevice) {
            // 电视端提交后输入框失去焦点，否则 IME 收起时焦点会掉回左上角返回键
            mBinding.query.clearFocus();
        }
        Set<String> sourceIds = selectedSourceIds();
        LegadoSearchSession.Snapshot s = session.snapshot();
        if (session.matches(keyword, sourceIds) && (s.running || !s.groups.isEmpty())) {
            renderSession(s);
            return;
        }
        session.search(keyword, selectedSources());
    }

    private void loadPage(boolean reset) {
        if (loading) return;
        if (selectedSource != null) {
            if (categoryIndex < 0 || categoryIndex >= categories.size()) return;
            loadBrowsePage(reset);
        }
    }

    private void loadBrowsePage(boolean reset) {
        LegadoBookService.Category category = categories.get(categoryIndex);
        loading = true;
        int gen = ++generation;
        int next = reset ? 1 : page + 1;
        page = next;
        if (reset) browseAdapter.clear();
        mBinding.empty.setVisibility(View.GONE);
        mBinding.loading.setVisibility(View.VISIBLE);
        mBinding.loadingProgress.setIndeterminate(true);
        mBinding.loadingText.setText(R.string.reader_source_searching);
        mBinding.more.setVisibility(View.GONE);
        IO.execute(() -> {
            try {
                List<LegadoBookService.BookItem> books = LegadoBookService.explore(selectedSource, category.url, next);
                runOnUiThread(() -> {
                    if (gen != generation || isFinishing() || isDestroyed()) return;
                    loading = false;
                    mBinding.loading.setVisibility(View.GONE);
                    browseAdapter.append(books);
                    mBinding.empty.setText(R.string.reader_source_search_empty);
                    mBinding.empty.setVisibility(browseAdapter.size() == 0 ? View.VISIBLE : View.GONE);
                    mBinding.more.setText(R.string.reader_source_more);
                    mBinding.more.setVisibility(books.isEmpty() ? View.GONE : View.VISIBLE);
                });
            } catch (Throwable e) {
                runOnUiThread(() -> {
                    if (gen != generation || isFinishing() || isDestroyed()) return;
                    loading = false;
                    mBinding.loading.setVisibility(View.GONE);
                    mBinding.empty.setText(message(e));
                    mBinding.empty.setVisibility(View.VISIBLE);
                    mBinding.more.setVisibility(View.GONE);
                });
            }
        });
    }

    /** 当前列表焦点所在分组的 key；没落在列表上返回 null。 */
    private String focusedGroupKey() {
        if (!tvDevice || mBinding.recycler.getAdapter() != mAdapter) return null;
        View focus = getCurrentFocus();
        if (focus == null) return null;
        int pos = mBinding.recycler.getChildAdapterPosition(focus);
        if (pos < 0 || pos >= mAdapter.getItemCount()) return null;
        return mAdapter.keyAt(pos);
    }

    /**
     * 电视端焦点修复：
     * 1) 原来在某个结果上，刷新后按 key 找回同一项；
     * 2) 搜索中一直没有焦点在列表里（焦点被返回按钮/输入框占着），把焦点送进第一条结果，
     *    这样结果边搜边能选中，不必等搜索结束。
     */
    private void restoreGroupFocus(String focusedKey, boolean running) {
        if (!tvDevice) return;
        mBinding.recycler.post(() -> {
            if (isFinishing() || isDestroyed()) return;
            if (mBinding.recycler.getAdapter() != mAdapter) return;
            // 用户正停在“停止”按钮上时不要抢走焦点
            if (getCurrentFocus() == mBinding.more) return;
            if (focusedKey != null) {
                int pos = mAdapter.positionOf(focusedKey);
                if (pos >= 0) {
                    androidx.recyclerview.widget.RecyclerView.ViewHolder vh =
                            mBinding.recycler.findViewHolderForAdapterPosition(pos);
                    if (vh != null && !vh.itemView.hasFocus()) vh.itemView.requestFocus();
                    return;
                }
            }
            if (!running || mAdapter.size() == 0) return;
            // 用户还在输入框里打字时不要抢焦点
            if (mBinding.query.hasFocus()) return;
            if (mBinding.recycler.findFocus() != null) return;
            androidx.recyclerview.widget.RecyclerView.ViewHolder vh =
                    mBinding.recycler.findViewHolderForAdapterPosition(0);
            if (vh != null) {
                vh.itemView.requestFocus();
            } else {
                // 第一项还没布局出来（刚插入），滚到顶部后再试一次
                mBinding.recycler.scrollToPosition(0);
                mBinding.recycler.post(() -> {
                    androidx.recyclerview.widget.RecyclerView.ViewHolder again =
                            mBinding.recycler.findViewHolderForAdapterPosition(0);
                    if (again != null && !mBinding.query.hasFocus()) again.itemView.requestFocus();
                });
            }
        });
    }

    private void renderSession(LegadoSearchSession.Snapshot s) {
        if (s == null || isFinishing() || isDestroyed()) return;
        String focusedKey = focusedGroupKey();
        // 运行中按 key 增量刷新（不整表重建），结束时才按最终顺序整表刷新
        mAdapter.setItems(s.groups(), s.running);
        // 结束态只要还有结果也把焦点留在列表里：more 按钮刚被 GONE 掉时焦点会掉回返回键
        restoreGroupFocus(focusedKey, s.running || mAdapter.size() > 0);
        if (s.running) {
            mBinding.loading.setVisibility(View.VISIBLE);
            mBinding.loadingProgress.setIndeterminate(true);
            mBinding.loadingText.setText("正在搜索  " + s.completed + "/" + s.total
                    + " 个书源，已找到 " + s.bookCount() + " 本");
            mBinding.empty.setVisibility(View.GONE);
            mBinding.more.setText(R.string.reader_source_stop);
            mBinding.more.setVisibility(View.VISIBLE);
        } else {
            mBinding.loading.setVisibility(View.GONE);
            mBinding.more.setVisibility(View.GONE);
            if (mAdapter.size() == 0) {
                mBinding.empty.setText(s.stopped ? "已停止，没有结果" : getString(R.string.reader_source_search_empty));
                mBinding.empty.setVisibility(View.VISIBLE);
            } else {
                mBinding.empty.setVisibility(View.GONE);
            }
        }
    }

    /**
     * 电视遥控菜单键：搜索中按它等于“停止搜索”，浏览页按它等于顶部“更多”（分类列表）。
     * 手机端没有这个键，不受影响。
     */
    private boolean isMenuKey(int keyCode) {
        return keyCode == KeyEvent.KEYCODE_MENU || keyCode == KeyEvent.KEYCODE_BUTTON_MODE;
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (isMenuKey(keyCode)) {
            if (selectedSource != null) {
                // 浏览页：菜单键与“更多”按钮同一个动作，弹出换行排列的完整分类列表。
                showCategoryPicker();
                return true;
            }
            if (session.snapshot().running) {
                session.stop();
                ReaderToast.show(this, getString(R.string.reader_source_stop));
                return true;
            }
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        // 菜单键已经被当成“停止搜索”消费，抬起事件也要吞掉，否则某些遥控会再弹系统菜单
        if (isMenuKey(keyCode)) return true;
        return super.onKeyUp(keyCode, event);
    }

    @Override
    public void onSearchChanged(LegadoSearchSession.Snapshot snapshot) {
        if (selectedSource != null) return;
        if (!TextUtils.isEmpty(searchKeyword) && !TextUtils.equals(searchKeyword, snapshot.query)) return;
        renderSession(snapshot);
    }

    private Set<String> selectedSourceIds() {
        Set<String> ids = new HashSet<>();
        for (LegadoSource source : selectedSources()) ids.add(source.id());
        return ids;
    }

    private List<LegadoSource> selectedSources() {
        List<LegadoSource> out = new ArrayList<>();
        for (LegadoSource source : LegadoSourceStore.get().enabled()) {
            if (source == null) continue;
            if (!allowedGroups.isEmpty() && !matchesGroup(source)) continue;
            out.add(source);
        }
        return out;
    }

    private boolean matchesGroup(LegadoSource source) {
        String group = source.group == null ? "" : source.group.trim();
        if (group.isEmpty()) return allowedGroups.contains("未分组");
        for (String part : group.split(",")) {
            if (allowedGroups.contains(part.trim())) return true;
        }
        return false;
    }

    private void loadFilter() {
        Set<String> groups = new LinkedHashSet<>();
        for (LegadoSource source : LegadoSourceStore.get().enabled()) {
            if (source == null) continue;
            String group = source.group == null ? "" : source.group.trim();
            if (group.isEmpty()) {
                groups.add("未分组");
            } else {
                for (String part : group.split(",")) {
                    String name = part.trim();
                    if (!name.isEmpty()) groups.add(name);
                }
            }
        }
        knownGroups.clear();
        knownGroups.addAll(groups);
        if (!groupFilterReady) {
            allowedGroups.clear();
            allowedGroups.addAll(groups);
            groupFilterReady = true;
        } else {
            allowedGroups.retainAll(groups);
            if (allowedGroups.isEmpty()) allowedGroups.addAll(groups);
        }
    }

    private void showSourceFilter() {
        if (knownGroups.isEmpty()) {
            ReaderToast.show(this, "没有可筛选的书源分组");
            return;
        }
        String[] groups = knownGroups.toArray(new String[0]);
        boolean[] checked = new boolean[groups.length];
        for (int i = 0; i < groups.length; i++) checked[i] = allowedGroups.contains(groups[i]);
        AlertDialog dialog = new WebHtvAlertDialogBuilder(this)
                .setTitle("搜索书源")
                .setMultiChoiceItems(groups, checked, (d, which, isChecked) -> {
                    if (isChecked) allowedGroups.add(groups[which]);
                    else allowedGroups.remove(groups[which]);
                })
                .setPositiveButton("确定", (d, w) -> {
                    if (allowedGroups.isEmpty()) allowedGroups.addAll(knownGroups);
                    updateFilterLabel();
                    if (!TextUtils.isEmpty(searchKeyword)) {
                        session.search(searchKeyword, selectedSources());
                    }
                })
                .setNegativeButton("取消", null)
                .create();
        dialog.show();
    }

    private void updateFilterLabel() {
        int count = selectedSources().size();
        mBinding.filter.setText("书源 " + count + "/" + LegadoSourceStore.get().enabled().size());
    }

    @Override
    public void onGroupClick(LegadoSearchSession.Group group) {
        if (group == null) return;
        LegadoBookService.BookItem item = group.primary();
        if (item == null) return;
        openDetail(item);
    }

    private void openDetail(LegadoBookService.BookItem item) {
        if (item == null) return;
        Intent intent = new Intent(this, LegadoBookDetailActivity.class);
        intent.putExtra(EXTRA_SOURCE_ID, item.sourceId);
        intent.putExtra(EXTRA_BOOK_URL, item.bookUrl);
        intent.putExtra(EXTRA_BOOK_NAME, item.name);
        intent.putExtra(EXTRA_BOOK_AUTHOR, item.author);
        intent.putExtra(EXTRA_BOOK_COVER, item.coverUrl);
        intent.putExtra(EXTRA_BOOK_INTRO, item.intro);
        intent.putExtra(EXTRA_BOOK_KIND, item.kind);
        intent.putExtra(EXTRA_BOOK_WORD_COUNT, item.wordCount);
        // 列表规则 put 的变量（UC 的 bid 等）必须跟着条目走，否则详情/目录地址缺参。
        intent.putExtra(EXTRA_BOOK_VARIABLE, item.variable);
        intent.putExtra(EXTRA_GROUP_KEY, "");
        startActivity(intent);
    }

    private static String message(Throwable e) {
        if (e == null) return "";
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private int colorPrimary() {
        return getColor(R.color.webhtv_reader_accent);
    }

    private int colorOnSurfaceVariant() {
        return getColor(R.color.webhtv_on_wallpaper_variant);
    }

    private int themeColor(int attr, int fallback) {
        android.content.res.TypedArray array = getTheme().obtainStyledAttributes(new int[]{attr});
        try {
            return array.getColor(0, fallback);
        } finally {
            array.recycle();
        }
    }

    @Override
    protected void onDestroy() {
        generation++;
        if (categoryDialog != null && categoryDialog.isShowing()) categoryDialog.dismiss();
        session.removeListener(this);
        super.onDestroy();
    }
}
