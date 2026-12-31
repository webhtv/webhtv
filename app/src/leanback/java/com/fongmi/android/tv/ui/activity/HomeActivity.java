package com.fongmi.android.tv.ui.activity;

import android.annotation.SuppressLint;
import android.app.SearchManager;
import android.content.Intent;
import android.os.Bundle;
import android.os.Process;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewTreeObserver;
import android.webkit.WebView;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentTransaction;
import androidx.leanback.widget.ArrayObjectAdapter;
import androidx.leanback.widget.FocusHighlight;
import androidx.leanback.widget.HorizontalGridView;
import androidx.leanback.widget.ItemBridgeAdapter;
import androidx.leanback.widget.ListRow;
import androidx.leanback.widget.OnChildViewHolderSelectedListener;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.Product;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.config.CastConfigMatch;
import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.api.config.LiveConfig;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.api.config.WallConfig;
import com.fongmi.android.tv.bean.Cache;
import com.fongmi.android.tv.bean.Class;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.bean.Func;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.HomeButton;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.bean.Style;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.databinding.ActivityHomeBinding;
import com.fongmi.android.tv.diagnostics.StartupTrace;
import com.fongmi.android.tv.db.AppDatabase;
import com.fongmi.android.tv.setting.ConfigSyncPolicy;
import com.fongmi.android.tv.event.CastEvent;
import com.fongmi.android.tv.event.ConfigEvent;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.event.ServerEvent;
import com.fongmi.android.tv.following.FollowingPlaybackBridge;
import com.fongmi.android.tv.following.FollowingScheduler;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.impl.ConfigListener;
import com.fongmi.android.tv.model.SiteViewModel;
import com.fongmi.android.tv.player.Source;
import com.fongmi.android.tv.server.Server;
import com.fongmi.android.tv.service.DLNARendererService;
import com.fongmi.android.tv.ui.activity.SmbBrowserActivity;
import com.fongmi.android.tv.setting.AppBranding;
import com.fongmi.android.tv.setting.CustomCspSetting;
import com.fongmi.android.tv.plugin.hiker.HikerViewPanel;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.setting.SiteViewSetting;
import com.fongmi.android.tv.theme.WebHtvAlertDialogBuilder;
import com.fongmi.android.tv.ui.adapter.BaseDiffCallback;
import com.fongmi.android.tv.ui.adapter.TypeAdapter;
import com.fongmi.android.tv.ui.base.BaseActivity;
import com.fongmi.android.tv.ui.helper.TouchOptimizationHelper;
import com.fongmi.android.tv.ui.custom.CustomRowPresenter;
import com.fongmi.android.tv.ui.custom.CustomSelector;
import com.fongmi.android.tv.ui.custom.CustomTitleView;
import com.fongmi.android.tv.ui.dialog.CustomCspDialog;
import com.fongmi.android.tv.ui.dialog.HistoryDialog;
import com.fongmi.android.tv.ui.dialog.MultiRepoDialog;
import com.fongmi.android.tv.ui.dialog.HomeMenuDialog;
import com.fongmi.android.tv.ui.dialog.SiteDialog;
import com.fongmi.android.tv.ui.dialog.SiteViewDialog;
import com.fongmi.android.tv.ui.fragment.FolderFragment;
import com.fongmi.android.tv.ui.presenter.FuncPresenter;
import com.fongmi.android.tv.ui.presenter.HeaderPresenter;
import com.fongmi.android.tv.ui.presenter.HistoryPresenter;
import com.fongmi.android.tv.ui.presenter.ProgressPresenter;
import com.fongmi.android.tv.ui.presenter.VodPresenter;
import com.fongmi.android.tv.utils.AppExitGuard;
import com.fongmi.android.tv.utils.Clock;
import com.fongmi.android.tv.utils.CrashRestartMode;
import com.fongmi.android.tv.utils.PreviousProcessCrashRecovery;
import com.fongmi.android.tv.utils.FileChooser;
import com.fongmi.android.tv.utils.KeyUtil;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.PermissionUtil;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.Task;
import com.fongmi.android.tv.utils.UrlUtil;
import com.fongmi.android.tv.utils.Util;
import com.fongmi.android.tv.web.HomeWebController;
import com.fongmi.android.tv.web.WebHomeChrome;
import com.fongmi.android.tv.web.WebHomeExtractMode;
import com.fongmi.android.tv.web.WebExtractSpider;
import com.fongmi.android.tv.web.WebSiteStore;
import com.fongmi.android.tv.web.WebHomeChromeOptions;
import com.fongmi.android.tv.web.WebHomeTarget;

import com.fongmi.android.tv.web.WebHomeViewport;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.net.OkHttp;
import com.github.catvod.utils.Json;
import com.github.catvod.utils.Prefers;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.common.collect.Lists;
import com.google.gson.JsonObject;

import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public class HomeActivity extends BaseActivity implements CustomTitleView.Listener, VodPresenter.OnClickListener, FuncPresenter.OnClickListener, HistoryPresenter.OnClickListener, TypeAdapter.OnClickListener, HomeWebController.Listener, ConfigListener, HomeMenuDialog.Listener, FolderFragment.FilterHost, FolderFragment.ScrollHeaderHost, FolderFragment.CategoryEdgeHost {

    private static final String TV_NORMAL = "tv-normal";
    private static final String TV_TOOLBAR_HIDDEN = "tv-toolbar-hidden";
    private static final String TV_OVERLAY = "tv-overlay";
    private static final String TV_FULL = "tv-full";
    private static final long TYPE_SWITCH_DELAY_MS = 100;
    private static final long CONFIRM_LONG_PRESS_MS = 550;

    /** 首页推荐行缓存：「点播」进分类页时认的是首页拉到的这批推荐，不在分类页另起一轮请求。 */
    public static List<Vod> sRecommendCache = new ArrayList<>();
    /** 首页里点中的推荐卡片：进分类页后由列表第一行自动打开它，随用随清。 */
    public static Vod sPendingVideo = null;

    private ActivityHomeBinding mBinding;
    private ArrayObjectAdapter mHistoryAdapter;
    private ArrayObjectAdapter mFuncAdapter;
    private ArrayObjectAdapter mAdapter;
    private HistoryPresenter mPresenter;
    private SiteViewModel mViewModel;
    private TypeAdapter mTypeAdapter;
    private FolderFragment mFolder;
    private HomeWebController mWeb;
    /** 海阔视图内嵌面板：与 WebHome 同一块 overlay 位置，布局与顶栏完全一致。 */
    private HikerViewPanel mHiker;
    private WebView mHomeWeb;
    private Result mResult;
    private Result mHomeResult;
    private Clock mClock;
    private View mSelectedTypeView;
    private Class mCurrentType;
    private int mPendingTypePosition = -1;
    private String mCategorySiteKey = "";
    private String webChromeMode = TV_NORMAL;
    private boolean webToolbarVisible = true;
    private boolean toolbarRequestedVisible = true;
    /** 网页抽取进行中：一次只跑一份，避免切站/重进叠出多个预算。 */
    private boolean extracting;
    private boolean loadingHomeCategory;
    /**
     * 上一次自动推进海阔视图的源 key。
     *
     * <p>电视端与手机端同一套语义：进这个源自动推一次海阔页面；用户按返回退出后停在这里
     * 的入口上，不再自动弹回去。所以要记「已经为哪个源推过」，不用布尔位——换到别的源再
     * 回来，仍然应该自动进。
     */
    /**
     * 配置重载期间的首页刷新防抖，与定制布局同一套判据：首启、手动刷新、刚加载完 1 秒内
     * 到来的 VOD 事件都不要再发一次 HOME，否则首页会取两遍、闪一下（失败回滚也是这条路径）。
     */
    private boolean configInitStarted;
    private boolean refreshingConfig;
    private boolean homeContentShown;
    private long homeLoadedAt;
    private boolean pendingOpenVod; // 手动点击"点播"后等待数据加载完成再进分类页
    private boolean webConfirmKeyDown;
    private boolean webConfirmLongPress;
    private boolean mTypeSelectionFromTouch;
    private boolean mPendingCategoryCleanup;
    private boolean mPendingContentRefresh;
    private boolean mPendingContentRefreshForceNative;
    private boolean mStartupActionDone;
    /** 首页菜单里「首页按钮」段的条目数，用于把弹窗位置反查成按钮/刷新/分类。 */
    private int mMenuButtonCount;
    /** 菜单里「视图设置」的下标；-1 表示本菜单没有插入。 */
    private int mMenuViewSettingIndex = -1;
    private int focusGeneration;
    private Runnable mPendingTypeUpdate;
    private boolean mTypeUpdatePosted;
    private Runnable mPendingCategoryFocus;
    private final Runnable mTypeSwitch = this::switchType;
    private final Runnable mWebConfirmLongPress = this::triggerWebFocusedLongPress;
    private final Runnable mDelayedInitConfig = this::initConfig;

    /** 定制布局下本实例只是跳板：不建界面、不排任务、销毁时也不拆公共装载层。 */
    private boolean mBridgeOnly;
    /** 兜底：转交彻底失败时用本标记让本类放弃跳板、直接渲染原生首页，界面一定出得来。 */
    public static final String EXTRA_FORCE_NATIVE = "home_force_native";
    /** 转交目标页后最多等这么久再退出，兜住"目标页没起来/onStop 没回调"的极端情况。 */
    private static final long BRIDGE_FINISH_FALLBACK_MS = 5000;
    /** 单次转交后等目标页起来的观察窗口。 */
    private static final long BRIDGE_SETTLE_MS = 1200;
    private boolean mBridgeHandedOff;
    private boolean mBridgeCovered;
    private int mBridgeAttempt;
    private final Runnable mBridgeFinish = () -> {
        if (!isFinishing() && !isDestroyed()) finish();
    };
    private final Runnable mBridgeCheck = () -> {
        if (isFinishing() || isDestroyed() || mBridgeCovered) return;
        SpiderDebug.log("startup", "home bridge attempt=%d not-covered", mBridgeAttempt);
        if (mBridgeAttempt >= 2) {
            // 转交两种方式都没把定制首页拉起来：本实例改渲染原生首页，保证界面可用。
            SpiderDebug.log("startup", "home bridge all attempts failed, render native");
            mBridgeOnly = false;
            getIntent().putExtra(EXTRA_FORCE_NATIVE, true);
            recreate();
            return;
        }
        bridgeAttempt();
    };
    private final Runnable mDelayedPermissionRequest = () -> {
        if (!isFinishing() && !isDestroyed()) PermissionUtil.requestFile(this, allGranted -> PermissionUtil.requestNotify(this));
    };
    private final Runnable mDelayedDlnaStart = () -> {
        if (!isFinishing() && !isDestroyed()) DLNARendererService.start(this);
    };

    private Site getHome() {
        return VodConfig.get().getHome();
    }

    private Config getConfig() {
        return VodConfig.get().getConfig();
    }

    @Override
    protected ViewBinding getBinding() {
        long startupStart = StartupTrace.begin();
        boolean startupOk = false;
        try {
            ActivityHomeBinding binding = mBinding = ActivityHomeBinding.inflate(getLayoutInflater());
            startupOk = true;
            return binding;
        } finally {
            StartupTrace.end("home.inflate", startupStart, startupOk);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        checkAction(intent);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        // 首页布局：本文件是原生（上游那套分类页），定制布局在 HomeClassicActivity。
        // 启动器别名直接指向本类；切到定制布局时在这里转交 HomeClassicActivity（外部 Intent 也走这条路）。
        long startupStart = StartupTrace.begin();
        boolean startupOk = false;
        try {
            setTheme(R.style.Theme_App);
            App.resumeBackgroundServices();
            // super.onCreate 必须第一个走：它负责 setContentView 与界面初始化。
            // 早期版本把“切定制布局”放在它前面就 finish，系统判为未调用父类，
            // 直接抛 SuperNotCalledException 崩在启动期（电视端表现为无法启动）。
            super.onCreate(savedInstanceState);
            if (Setting.isHomeClassicLayout() && !isForceNative()) {
                // 外部入口（搜索、打开视频、历史快捷方式、桌面缓存的旧组件）仍可能直接落到本类，这里按设置转交。
                // 转交不在 onCreate 里做（此刻本页还不可见，Android 10+ 会按后台启动拦掉，目标页连日志都没有），
                // 交给 onPostResume；目标页入栈后再退出，任务栈不会出现空窗口。
                mBridgeOnly = true;
                SpiderDebug.log("startup", "home bridge pending layout=classic fallback=%sms", String.valueOf(BRIDGE_FINISH_FALLBACK_MS));
                return;
            }
            // 界面真起来了，说明是用户主动打开：清掉上次"用户退出"标记，让常驻服务恢复正常。
            AppExitGuard.clear();
            // 主进程 App.onCreate 里可能因为后台启动限制没起来锚点服务，界面起来后补一次；
            // 同步等到端口就绪再继续，避免后续配置加载拿到 http://127.0.0.1:-1 坏地址。
            if (!Server.get().awaitReady(2000)) SpiderDebug.log("startup", "home server not ready");
            Server.startAnchor();
            if (Prefers.getBoolean("skip_startup", false)) {
                Prefers.remove("skip_startup");
                mStartupActionDone = true;
            }
            startupOk = true;
        } finally {
            StartupTrace.end("home.on_create", startupStart, startupOk);
        }
    }

    @Override
    protected void initView(Bundle savedInstanceState) {
        long startupStart = StartupTrace.begin();
        boolean startupOk = false;
        try {
            mBridgeOnly = Setting.isHomeClassicLayout() && !isForceNative();
            if (mBridgeOnly) {
                // 定制布局由 HomeClassicActivity 承载：这里只做转交，不再建分类页/推荐位，
                // 也不注册首帧回调，避免两套首页同时装载配置与 jar。
                SpiderDebug.log("startup", "home bridge-only skip initView layout=classic");
                startupOk = true;
                return;
            }
            SpiderDebug.log("startup", "home initView start cost=%sms", System.currentTimeMillis() - App.time());
            mResult = Result.empty();
            mHomeResult = Result.empty();
            mClock = Clock.create(mBinding.clock);
            setLogo();
            mBinding.progressLayout.showProgress();
            setRecyclerView();
            setViewModel();
            setAdapter();
            runAfterFirstFrame(this::initAfterFirstFrame);
            SpiderDebug.log("startup", "home initView end cost=%sms", System.currentTimeMillis() - App.time());
            startupOk = true;
        } finally {
            StartupTrace.end("home.init_view", startupStart, startupOk);
        }
    }

    private void initAfterFirstFrame() {
        if (mBridgeOnly) return;
        StartupTrace.marker("home.after_predraw");
        SpiderDebug.log("startup", "home first frame cost=%sms", System.currentTimeMillis() - App.time());
        App.post(mDelayedInitConfig, 80);
        App.post(mDelayedPermissionRequest, 1800);
        App.post(mDelayedDlnaStart, 2500);
    }

    private void runAfterFirstFrame(Runnable runnable) {
        View root = mBinding.getRoot();
        root.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                if (root.getViewTreeObserver().isAlive()) root.getViewTreeObserver().removeOnPreDrawListener(this);
                root.post(runnable);
                return true;
            }
        });
    }

    @Override
    protected void initEvent() {
        mBinding.title.setListener(this);
        mBinding.toolbar.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            syncNativeContentInset();
            syncWebOverlayLayout();
        });
        mBinding.typeRecycler.setOnFocusChangeListener((view, hasFocus) -> {
            if (!hasFocus) {
                invalidatePendingFocusRequests();
                if (mFolder != null) mFolder.clearContentFocusRequest();
            } else if (isCategoryVisible() && mFolder != null) {
                mFolder.scrollContentToTop();
            }
        });
        mBinding.recycler.addOnChildViewHolderSelectedListener(new OnChildViewHolderSelectedListener() {
            @Override
            public void onChildViewHolderSelected(@NonNull RecyclerView parent, @Nullable RecyclerView.ViewHolder child, int position, int subposition) {
                if (!isCategoryVisible()) {
                    boolean headerVisible = isTopRow(position);
                    updateTypeRecyclerVisibility(headerVisible);
                    updateToolbarVisibility(headerVisible);
                }
                if (mPresenter.isDelete()) setHistoryDelete(false);
            }
        });
        mBinding.typeRecycler.addOnChildViewHolderSelectedListener(new OnChildViewHolderSelectedListener() {
            @Override
            public void onChildViewHolderSelected(@NonNull RecyclerView parent, @Nullable RecyclerView.ViewHolder child, int position, int subposition) {
                if (mSelectedTypeView != null) mSelectedTypeView.setSelected(false);
                if (child == null) return;
                mSelectedTypeView = child.itemView;
                mSelectedTypeView.setSelected(true);
                if (parent.hasFocus()) updateToolbarVisibility(true);
                mTypeSelectionFromTouch = TouchOptimizationHelper.isTouchActive(parent);
                if (Setting.isHomeVodAutoLoad() && !mTypeSelectionFromTouch) scheduleTypeSwitch(position);
            }
        });
    }

    /**
     * 类型栏的结构性修改（换 adapter 数据）在 RecyclerView 正在计算布局时必须让路：布局
     * 过程中增删子 View 会让某个子 View 拿不到 ViewHolder，RecyclerView 随后在
     * dispatchLayoutStep1 里崩溃。
     *
     * <p>这是类型栏结构性写入的唯一入口。本方法自己决定「立即执行」还是「入槽延后」，并且
     * 两个分支都由本方法负责真正调用 {@code update}：调用方只允许写一句裸语句
     * {@code runTypeMutation(...)}，不得再自己执行目标，也不得把本方法当成判定条件去决定
     * 是否重复执行。（历史上它返回 boolean，于是非延后路径「方法内 run 一次 + 调用方再 run
     * 一次」造成双执行，属于真缺陷，不是风格问题。）
     *
     * <p>单槽合并成立的前提是「写入均为整表替换」：槽位里只允许放整体覆盖 adapter 数据的
     * 写入，后来的写入直接顶掉先前的，所以被顶掉的旧写入不需要单独执行，也不需要任何代际号。
     *
     * <p>延后不是一次性的：投递到下一帧动画时布局仍可能没结束，所以闭包必须像
     * {@code BaseActivity#postRecyclerUpdate} 那样重新复查 {@link #isTypeLayoutBusy()}，
     * 未就绪就把同一个 Runnable 再挂一帧。
     *
     * <p>排队语义是「单槽合并 + 必执行」，不是「代际号丢弃」：丢弃式代际号会让一次布局中的
     * 写入被随后的焦点失效静默作废，类型栏就永久空白。这里的待写入只有一个槽位
     * （{@link #mPendingTypeUpdate}），后来的写入直接覆盖先前的，因此旧写入不会盖掉新写入；
     * 排队只允许存在一个 runner（{@link #mTypeUpdatePosted}），它执行时取出并执行槽位里的
     * 最新写入，所以最新写入必然落地，不会变成无人执行的孤儿。丢弃只发生在一种情况下：
     * 宿主正在结束或已销毁（{@code isFinishing() || isDestroyed()}）时，那时的 adapter
     * 写入没有任何意义。
     */
    private void runTypeMutation(Runnable update) {
        final RecyclerView view = mBinding.typeRecycler;
        if (!isTypeLayoutBusy()) {
            // 这次写入立刻落地，此前排队的那次已被它取代，必须清掉，否则旧数据会在下一帧
            // 覆盖刚刚同步写入的新数据。
            mPendingTypeUpdate = null;
            update.run();
            return;
        }
        // 单槽合并：后写者覆盖前者，这就是「旧不盖新」的全部实现，不需要任何代际号。
        mPendingTypeUpdate = update;
        // 同一时刻只允许一个 runner 在排队；已在排队时它执行时自然读到刚放进去的最新写入。
        if (mTypeUpdatePosted) return;
        mTypeUpdatePosted = true;
        view.postOnAnimation(new Runnable() {
            @Override
            public void run() {
                mTypeUpdatePosted = false;
                // 宿主正在结束或已销毁：此时的 adapter 写入没有任何意义，丢弃是安全的。
                if (!canDeferFragmentWork()) {
                    mPendingTypeUpdate = null;
                    return;
                }
                if (isTypeLayoutBusy()) {
                    mTypeUpdatePosted = true;
                    view.postOnAnimation(this);
                    return;
                }
                // 取出并执行槽位里的最新写入：它必然被执行，不会被静默丢弃。
                Runnable pending = mPendingTypeUpdate;
                mPendingTypeUpdate = null;
                if (pending != null) pending.run();
            }
        });
    }

    /**
     * 布局忙碌判定：类型栏自己或内容行 recycler 正在算布局时，结构性写入都必须让路。
     * 单点定义，避免同一个条件在守卫里出现两遍、改一处漏一处。
     */
    private boolean isTypeLayoutBusy() {
        return mBinding.typeRecycler.isComputingLayout() || mBinding.recycler.isComputingLayout();
    }

    private void scheduleTypeSwitch(int position) {
        mPendingTypePosition = position;
        mBinding.typeRecycler.removeCallbacks(mTypeSwitch);
        mBinding.typeRecycler.postDelayed(mTypeSwitch, TYPE_SWITCH_DELAY_MS);
    }

    private void resumeTypeSwitch() {
        if (!Setting.isHomeVodAutoLoad() || mTypeSelectionFromTouch || mBinding.typeRecycler.getVisibility() != View.VISIBLE) return;
        int position = mBinding.typeRecycler.getSelectedPosition();
        if (position >= 0) scheduleTypeSwitch(position);
    }

    private void switchType() {
        int position = mPendingTypePosition;
        if (isFinishing() || isDestroyed() || getSupportFragmentManager().isStateSaved()) return;
        if (!Setting.isHomeVodAutoLoad() || position < 0 || position >= mTypeAdapter.getItemCount()) return;
        Class item = mTypeAdapter.get(position);
        if (item.isHome()) showHomeContent();
        else showCategoryContent(item);
    }

    @Override
    public void onCategoryContentHorizontalEdge(Class item, int contentRow, boolean towardEnd) {
        if (!isCurrentCategory(item) || contentRow < 0) return;
        mTypeSelectionFromTouch = false;
        item = getAdjacentCategory(item, towardEnd);
        if (item == null) return;
        mBinding.typeRecycler.removeCallbacks(mTypeSwitch);
        int position = mTypeAdapter.indexOf(item);
        mBinding.typeRecycler.setSelectedPosition(position);
        focusCategoryButton(item);
    }

    private Class getAdjacentCategory(Class item, boolean towardEnd) {
        int position = mTypeAdapter.indexOf(item);
        int target = position + (towardEnd ? 1 : -1);
        if (position < 0 || target < 0 || target >= mTypeAdapter.getItemCount()) return null;
        Class candidate = mTypeAdapter.get(target);
        return candidate.isHome() ? null : candidate;
    }

    private void focusFirstCard(Class item) {
        showCategoryContent(item);
        getSupportFragmentManager().executePendingTransactions();
        if (mFolder != null && isCurrentCategory(item)) mFolder.requestContentFocus(0, focusGeneration);
    }

    private void focusCategoryButton(Class item) {
        if (item == null || getSupportFragmentManager().isStateSaved()) return;
        showCategoryContent(item);
        // Complete the switch before checking the new page; otherwise the posted callback can
        // run while the target fragment is not added yet and drop the header/focus restoration.
        getSupportFragmentManager().executePendingTransactions();
        final int generation = ++focusGeneration;
        mPendingCategoryFocus = () -> {
            if (generation != focusGeneration) return;
            mPendingCategoryFocus = null;
            if (isFinishing() || isDestroyed() || !isCurrentCategory(item) || mFolder == null) return;
            int position = mTypeAdapter.indexOf(item);
            if (position < 0 || mBinding.typeRecycler.getSelectedPosition() != position) return;
            mBinding.typeRecycler.setVisibility(View.VISIBLE);
            updateToolbarVisibility(true);
            mBinding.typeRecycler.requestFocus();
            mFolder.scrollContentToTop(generation);
            mBinding.typeRecycler.setSelectedPosition(position, holder -> {
                if (generation != focusGeneration || !mBinding.typeRecycler.hasFocus()) return;
                if (isCurrentCategory(item) && mBinding.typeRecycler.getSelectedPosition() == position) {
                    holder.itemView.requestFocus();
                }
            });
        };
        mBinding.typeRecycler.post(mPendingCategoryFocus);
    }

    private void invalidatePendingFocusRequests() {
        focusGeneration++;
        if (mBinding != null && mPendingCategoryFocus != null) {
            mBinding.typeRecycler.removeCallbacks(mPendingCategoryFocus);
        }
        if (mBinding != null) mBinding.typeRecycler.removeCallbacks(mTypeSwitch);
        mPendingCategoryFocus = null;
    }

    private void showHomeContent() {
        invalidatePendingFocusRequests();
        mCurrentType = null;
        // 分类页里的滚动隐藏是分类页的临时状态，不该跨内容模式留下来：否则在分类页往下滚过
        // 再返回首页，记录下来的“不想显示”会让首页工具条一直藏着（CustomVerticalGridView
        // 会把 typeRecycler 和 toolbar 一起藏掉并回调到这里）。
        toolbarRequestedVisible = true;
        mBinding.progressLayout.setVisibility(View.VISIBLE);
        mBinding.categoryContainer.setVisibility(View.GONE);
        applyToolbarVisibility();
        if (mFolder != null && mFolder.isAdded() && !mFolder.isHidden()) {
            mFolder.clearContentFocusRequest();
            mFolder.setUserVisibleHint(false);
            // 这条路径也会从选中监听（updateTypeRecyclerVisibility）进来，同样可能
            // 落在已保存状态窗口里；本地可见性状态照旧清，事务则只在能提交时才提交。
            if (canCommitFragmentTransaction()) getSupportFragmentManager().beginTransaction().hide(mFolder).commit();
        }
    }

    private void showCategoryContent(Class item) {
        showCategoryContent(item, false);
    }

    private void showCategoryContent(Class item, boolean toggleFilter) {
        if (getSupportFragmentManager().isStateSaved()) {
            invalidatePendingFocusRequests();
            return;
        }
        final int generation = ++focusGeneration;
        if (mBinding != null && mPendingCategoryFocus != null) mBinding.typeRecycler.removeCallbacks(mPendingCategoryFocus);
        mPendingCategoryFocus = null;
        if (mFolder != null) mFolder.clearContentFocusRequest();
        getSupportFragmentManager().executePendingTransactions();
        if (item == null || item.isHome()) {
            showHomeContent();
            return;
        }
        if (isCurrentCategory(item)) {
            if (toggleFilter) updateFilter(item);
            return;
        }
        boolean keepTypeFocus = mBinding.typeRecycler.hasFocus();
        applyTvChrome(TV_NORMAL);
        if (mWeb != null) mWeb.hide();
        hideWebOverlay();
        mBinding.progressLayout.setVisibility(View.GONE);
        mBinding.categoryContainer.setVisibility(View.VISIBLE);

        String tag = "home-category:" + mCategorySiteKey + ":" + item.getTypeId();
        Fragment existing = getSupportFragmentManager().findFragmentByTag(tag);
        FolderFragment target = existing instanceof FolderFragment ? (FolderFragment) existing : FolderFragment.newInstance(getHome().getKey(), item);
        if (target == mFolder && target.isAdded() && !target.isHidden()) {
            mCurrentType = item;
            applyToolbarVisibility();
            if (toggleFilter) updateFilter(item);
            return;
        }

        FragmentTransaction transaction = getSupportFragmentManager().beginTransaction();
        if (mFolder != null && mFolder.isAdded()) {
            mFolder.clearContentFocusRequest();
            mFolder.setUserVisibleHint(false);
            transaction.hide(mFolder);
        }
        if (target.isAdded()) transaction.show(target);
        else transaction.add(R.id.categoryContainer, target, tag);
        target.setUserVisibleHint(true);
        transaction.runOnCommit(() -> {
            if (generation != focusGeneration || target != mFolder || !isCurrentCategory(item)) return;
            target.scrollContentToTop(generation);
            restoreTypeFocus(keepTypeFocus, item);
            if (toggleFilter && target == mFolder && isCurrentCategory(item)) updateFilter(item);
        });
        transaction.commit();
        mFolder = target;
        mCurrentType = item;
        applyToolbarVisibility();
    }

    private void restoreTypeFocus(boolean keepTypeFocus, Class item) {
        if (!keepTypeFocus) return;
        int position = mTypeAdapter.indexOf(item);
        if (!isCategoryVisible() || position < 0 || mBinding.typeRecycler.getSelectedPosition() != position) return;
        mBinding.typeRecycler.setVisibility(View.VISIBLE);
        updateToolbarVisibility(true);
        mBinding.typeRecycler.requestFocus();
    }

    private void syncCategorySite() {
        String key = getHome().getKey();
        if (TextUtils.equals(mCategorySiteKey, key)) return;
        mCategorySiteKey = key;
        clearCategoryContent();
    }

    /**
     * 宿主已保存状态、正在结束或已销毁时不能再提交 Fragment 事务。
     *
     * <p>首页的分类页重建由**进程级**单例 {@code VodConfig} 的加载回调驱动
     * （{@code BaseConfig.loadConfig()} 用 {@code App.post(callback::success)} 投递），
     * 回调与 Activity 生命周期无关：外观页改主题色/主题模式/UI 缩放都会
     * {@code recreate()}，而配置加载可能在这个重建窗口里才返回。此前
     * {@link #clearCategoryContent()} 无条件 {@code commit()}，于是这条延迟回调在
     * 已保存状态上抛 {@code IllegalStateException: Can not perform this action after
     * onSaveInstanceState} 并崩溃（见 docs/CRASH-FRAGMENT-STATE-20261022.md）。
     *
     * <p>判定条件与文件内既有的 4 处守卫（{@code switchType}、
     * {@code focusCategoryButton}、{@code showCategoryContent}、
     * {@code openCustomCsp}）保持一致。
     */
    private boolean canCommitFragmentTransaction() {
        return !isFinishing() && !isDestroyed() && !getSupportFragmentManager().isStateSaved();
    }

    /**
     * 宿主仍然存活、只是被保存了状态（例如配置回调在用户切走之后才返回）时，
     * 被 {@link #canCommitFragmentTransaction()} 拒绝的工作要推迟到回到前台补做；
     * 正在结束或已销毁的实例没有可恢复的宿主，直接丢弃。
     */
    private boolean canDeferFragmentWork() {
        return !isFinishing() && !isDestroyed();
    }

    private void clearCategoryContent() {
        invalidatePendingFocusRequests();
        mBinding.typeRecycler.removeCallbacks(mTypeSwitch);
        // 换源时不需要额外作废上一站点在途的写入：清理本身是最后一次写入，单槽合并让
        // 它直接覆盖先前排队的那次（后写者胜）。
        clearStaleSiteTypes();
        mCurrentType = null;
        mFolder = null;
        toolbarRequestedVisible = true;
        mBinding.progressLayout.setVisibility(View.VISIBLE);
        mBinding.categoryContainer.setVisibility(View.GONE);
        applyToolbarVisibility();
        // 状态清理是纯内存赋值，与能否提交事务无关；这里必须已经丢弃 mFolder，
        // 否则 isCurrentCategory() 会把一个即将消失的 Fragment 当成当前分类。
        if (!canCommitFragmentTransaction()) {
            // 这次移除不能丢：旧站点的分类页（含子 Fragment）会一直留在容器里，
            // 等容器再次可见就会和新站点的页面叠加。
            if (canDeferFragmentWork()) mPendingCategoryCleanup = true;
            return;
        }
        removeCategoryFragments();
    }

    /** 移除所有已加入的分类页；调用方必须先通过 {@link #canCommitFragmentTransaction()}。 */
    private void removeCategoryFragments() {
        FragmentTransaction transaction = null;
        for (Fragment fragment : getSupportFragmentManager().getFragments()) {
            if (!(fragment instanceof FolderFragment folder)) continue;
            folder.clearContentFocusRequest();
            if (transaction == null) transaction = getSupportFragmentManager().beginTransaction();
            transaction.remove(fragment);
        }
        if (transaction != null) transaction.commit();
    }

    private void clearStaleSiteTypes() {
        // Site switching starts asynchronously. Remove the old type row immediately so stale
        // category buttons cannot be mistaken for the newly selected site during loading.
        // 隐藏与选中的撤销是纯状态量，必须同步做完：延后它们会让旧分类按钮至少多活一帧，
        // 期间它仍然可见、可聚焦，switchType() 还会按旧 adapter 判定并打开旧 Class。
        mPendingTypePosition = -1;
        mBinding.typeRecycler.setVisibility(View.GONE);
        // 只有真正的结构性写入（adapter 换数据）需要让路：这条链路
        // （clearCategoryContent ← syncCategorySite ← 站点切换）就是目标崩溃场景。
        runTypeMutation(this::clearStaleTypeItems);
    }

    /** 清空旧站点的分类按钮；结构性修改只允许经 {@link #runTypeMutation(Runnable)} 这条守卫进入。 */
    private void clearStaleTypeItems() {
        mTypeAdapter.addAll(Collections.emptyList());
    }

    private void updateToolbarVisibility(boolean visible) {
        toolbarRequestedVisible = visible;
        applyToolbarVisibility();
    }

    /**
     * 首页顶部工具条（logo + 站点名 + 时钟）只属于首页内容。
     *
     * <p>点播内联分类页要和关闭「默认加载点播」后 VodActivity 分类页保持一致：那边只有分类按钮行 +
     * 内容容器，没有这条工具条（见 {@code app/src/leanback/res/layout/activity_vod.xml}），所以分类页
     * 把工具条藏起来；分类按钮行照旧留在顶部，方向键还能继续切分类。首页里按最近一次滚动请求
     * 恢复，切换内容模式时（离开或回到首页）这个请求会复位成显示。
     */
    private void applyToolbarVisibility() {
        boolean show = toolbarRequestedVisible && webToolbarVisible && !isCategoryVisible();
        mBinding.toolbar.setVisibility(show ? View.VISIBLE : View.GONE);
        syncNativeContentInset();
        syncWebOverlayLayout();
    }

    private void syncNativeContentInset() {
        // 工具条藏掉后首页内容贴到顶部；分类页的分类按钮行需要自己的留白，与 VodActivity 分类页一致。
        // 三臂的单位都是 px（getPaddingTop/setPadding 和 toolbarHeight 都是 px），别在这里改成 dp。
        int top = isToolbarVisible() ? toolbarHeight() : (isCategoryVisible() ? getResources().getDimensionPixelSize(R.dimen.webhtv_space_6) : 0);
        if (mBinding.nativeContent.getPaddingTop() == top) return;
        mBinding.nativeContent.setPadding(mBinding.nativeContent.getPaddingLeft(), top, mBinding.nativeContent.getPaddingRight(), mBinding.nativeContent.getPaddingBottom());
    }

    private void syncWebOverlayLayout() {
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) mBinding.webOverlay.getLayoutParams();
        int top = constrainWebBelowToolbar() ? toolbarHeight() : 0;
        if (params.topMargin == top) return;
        params.topMargin = top;
        mBinding.webOverlay.setLayoutParams(params);
    }

    private boolean constrainWebBelowToolbar() {
        return (TV_NORMAL.equals(webChromeMode) || TV_OVERLAY.equals(webChromeMode)) && isToolbarVisible();
    }

    private boolean isToolbarVisible() {
        return mBinding.toolbar.getVisibility() == View.VISIBLE;
    }

    private int toolbarHeight() {
        int height = mBinding.toolbar.getHeight();
        if (height <= 0) height = mBinding.toolbar.getMeasuredHeight();
        return height > 0 ? height : ResUtil.dp2px(80);
    }

    private boolean isTopRow(int position) {
        int history = mAdapter.indexOf(R.string.home_recent);
        return history == -1 || position < history;
    }

    private void checkAction(Intent intent) {
        PreviousProcessCrashRecovery.checkBeforeConfig(this, () -> handleAction(intent));
    }

    private void handleAction(Intent intent) {
        if (Intent.ACTION_SEND.equals(intent.getAction())) {
            VideoActivity.push(this, intent.getStringExtra(Intent.EXTRA_TEXT));
        } else if (Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null) {
            PermissionUtil.requestFile(this, allGranted -> checkType(intent));
        } else if (Intent.ACTION_SEARCH.equals(intent.getAction())) {
            String keyword = intent.getStringExtra(SearchManager.QUERY);
            if (!TextUtils.isEmpty(keyword)) SearchActivity.start(this, keyword);
        }
    }

    private void checkType(Intent intent) {
        if ("text/plain".equals(intent.getType()) || UrlUtil.path(intent.getData()).endsWith(".m3u")) {
            loadLive("file:/" + FileChooser.getPathFromUri(intent.getData()));
        } else {
            VideoActivity.push(this, intent.getData().toString());
        }
    }

    @SuppressLint("RestrictedApi")
    private void setRecyclerView() {
        CustomSelector selector = new CustomSelector();
        selector.addPresenter(Integer.class, new HeaderPresenter());
        selector.addPresenter(String.class, new ProgressPresenter());
        selector.addPresenter(Vod.class, new VodPresenter(this, Style.list()));
        // 首页三条卡片行统一读设计系统的 TV 卡片间距 token（§6「TV 横向间距 20dp」）。
        // 此前是硬编码 16dp，而 webhtv_size_tv_card_gap 只声明、从未被引用。
        int tvCardGap = ResUtil.dpOf(R.dimen.webhtv_size_tv_card_gap);
        selector.addPresenter(ListRow.class, new CustomRowPresenter(tvCardGap), VodPresenter.class);
        // 功能区按钮少且默认就溢出一屏，左右到头环绕才能连续换焦；点播/历史行是长列表，
        // 环绕会把滚动位置甩回另一端，所以只有这一行开启。
        selector.addPresenter(ListRow.class, new CustomRowPresenter(tvCardGap).setWrapFocus(true), FuncPresenter.class);
        selector.addPresenter(ListRow.class, new CustomRowPresenter(tvCardGap, FocusHighlight.ZOOM_FACTOR_SMALL, HorizontalGridView.FOCUS_SCROLL_ALIGNED), HistoryPresenter.class);
        mBinding.recycler.setAdapter(new ItemBridgeAdapter(mAdapter = new ArrayObjectAdapter(selector)));
        mBinding.recycler.setVerticalSpacing(ResUtil.dp2px(16));
        mBinding.typeRecycler.setHorizontalSpacing(ResUtil.dp2px(16));
        mBinding.typeRecycler.setRowHeight(android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        mBinding.typeRecycler.setAdapter(mTypeAdapter = new TypeAdapter(this));
    }

    private void setWebView() {
        try {
            SpiderDebug.log("startup", "webview create start cost=%sms", System.currentTimeMillis() - App.time());
            WebView webView = getHomeWeb();
            if (webView == null) {
                SpiderDebug.log("startup", "webview unavailable, web home disabled");
                return;
            }
            mWeb = new HomeWebController(this, webView, this);
            mWeb.setViewport(tvViewport(webChromeMode));
            mBinding.webMode.setOnClickListener(v -> toggleWebMode());
            mBinding.webMode.setOnLongClickListener(v -> retryWebHomeExtract());
            SpiderDebug.log("startup", "webview create end cost=%sms", System.currentTimeMillis() - App.time());
        } catch (Throwable e) {
            SpiderDebug.log("startup", "webview init failed: %s", e.toString());
            mHomeWeb = null;
            mWeb = null;
        }
    }

    private void ensureWebView() {
        if (mWeb == null) setWebView();
    }

    private WebView getHomeWeb() {
        if (mHomeWeb != null) return mHomeWeb;
        try {
            mHomeWeb = new WebView(this);
            mHomeWeb.setFocusable(true);
            mHomeWeb.setFocusableInTouchMode(true);
            mHomeWeb.setVisibility(View.GONE);
            mBinding.webOverlay.addView(mHomeWeb, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            return mHomeWeb;
        } catch (Throwable e) {
            SpiderDebug.log("startup", "webview construction failed: %s", e.toString());
            mHomeWeb = null;
            return null;
        }
    }

    private void setViewModel() {
        mViewModel = new ViewModelProvider(this).get(SiteViewModel.class);
        mViewModel.getAction().observe(this, result -> Notify.show(result.getMsg()));
        mViewModel.getResult().observe(this, result -> {
            boolean categoryResult = isHomeCategoryResult(result);
            if (!categoryResult) {
                Cache.clear().put(result);
                setTypes(mHomeResult = result);
            }
            mResult = result;
            clearRecommendRows();
            addVideo(result);
            // 如果用户手动点击了"点播"按钮，数据加载完成后自动进入分类页
            if (pendingOpenVod && !result.getTypes().isEmpty()) {
                pendingOpenVod = false;
                openCategory(result.getTypes().get(0));
            }
        });
    }

    private boolean isHomeCategoryResult(Result result) {
        return loadingHomeCategory && result.getTypes().isEmpty();
    }

    private void setAdapter() {
        mHistoryAdapter = new ArrayObjectAdapter(mPresenter = new HistoryPresenter(this));
        mAdapter.add(new ListRow(mFuncAdapter = new ArrayObjectAdapter(new FuncPresenter(this))));
        if (Setting.isHomeHistory()) mAdapter.add(R.string.home_recent);
        mAdapter.add(R.string.home_recommend);
    }

    private void setTitle() {
        mBinding.title.setText(AppBranding.getDisplayName(this, getHome().getDisplayName(), getConfig().getName()));
    }

    private void initConfig() {
        initConfig(false);
    }

    private void initConfig(boolean force) {
        // 与定制布局一致的一次性门槛：首帧主动 init 之后，权限回调等路径还会再调一次，
        // 不设门槛首页会 load 两遍配置（列表出现→消失→再出现）。force 给用户主动刷新用，
        // 否则点刷新/菜单刷新会被这个门槛直接吞掉，表现为刷新没反应。
        if (configInitStarted && !force) return;
        configInitStarted = true;
        PreviousProcessCrashRecovery.checkBeforeConfig(this, this::loadConfig);
    }

    /**
     * 首页刷新（菜单「刷新」）：与定制布局一致，整条配置重建（重新下载、重新解析站点/解析器/规则），
     * 再走加载回调 showContent() 重新取首页数据。旧实现只 mWeb.reload()/getVideo()，
     * 接口内容或 jar 变了之后刷新拿不到新东西。
     */
    private void refreshHome() {
        refreshingConfig = true;
        showHomeProgress();
        initConfig(true);
    }

    /**
     * 首页进入加载态：居中转圈 + 收起内容。分类行在 progressLayout 之外，
     * 三态切不到它，必须单独收起，否则刷新时会出现「列表都收走了、分类还在」的割裂画面。
     */
    private void showHomeProgress() {
        mBinding.typeRecycler.setVisibility(View.GONE);
        mBinding.progressLayout.showProgress();
        mBinding.progressLayout.hideContent();
    }

    private void loadConfig() {
        if (CrashRestartMode.consume()) {
            SpiderDebug.log("startup", "skip config load once after crash restart");
            showContent();
            return;
        }
        SpiderDebug.log("startup", "config load start cost=%sms", System.currentTimeMillis() - App.time());
        VodConfig.get().init().load(getCallback());
        LiveConfig.get().init().load();
        WallConfig.get().init();
    }

    private Callback getCallback() {
        return new Callback() {
            @Override
            public void success() {
                SpiderDebug.log("startup", "config load success cost=%sms", System.currentTimeMillis() - App.time());
                refreshingConfig = false;
                showContent();
            }

            /**
             * 还没有配置任何内容源（重置应用、重装或恢复出厂后的首次启动）。
             *
             * <p>这不是失败：没有地址可请求、没有失败原因、重试也永远不会成功。改动前
             * {@code BaseConfig} 把它当 {@code error("")} 抛出来，首页便显示「内容源加载失败 /
             * 重试」——一个不存在的故障加一个点了没用的按钮。这里改走「未配置」状态：
             * 不接管首页、直接进入内容态（导航恢复）；添加接口仍走既有的
             * 「设置 → 点播」里的管理面板（`HistoryDialog` 的「添加」→ `ConfigDialog`）。
             */
            @Override
            public void noConfig() {
                SpiderDebug.log("startup", "no vod config configured");
                refreshingConfig = false;
                showNoConfig();
            }

            @Override
            public void error(String msg) {
                SpiderDebug.log("startup", "config load error cost=%sms msg=%s", System.currentTimeMillis() - App.time(), msg);
                Notify.show(msg);
                refreshingConfig = false;
                // 失败不接管首页：点播/直播/设置这一行是首页列表的第一行，全屏状态浮层会把它
                // 整块藏起来（ProgressLayout 把内容视图置为 INVISIBLE），用户连切换内容源和进
                // 设置都做不到；吐司几秒后消失，页面上也没有任何恢复入口。这里回到内容态，
                // 失败只由吐司提示。
                showContent();
            }
        };
    }

    /**
     * 还没有配置内容源：这不是失败，所以**不接管首页**。
     *
     * <p>点播/直播/设置这一行不是独立导航栏，而是首页列表的第一行（{@link #setFunc()}
     * 往 {@code mFuncAdapter} 里填按钮）；一旦走 {@code progressLayout.showEmpty()}，
     * {@code ProgressLayout} 会把内容视图整块 INVISIBLE，导航行跟着消失——新装用户只剩一个
     * 「添加接口」按钮，连设置都进不去。因此这里照常进入内容态（导航恢复）；导航行仍只由
     * {@code HomeButton.getVisibleButtons()} 构成，不再额外插入「添加接口」入口（添加接口走
     * 既有的「设置 → 点播」管理面板）。
     */
    private void showNoConfig() {
        showContent();
    }

    private void showContent() {
        SpiderDebug.log("startup", "home showContent start cost=%sms", System.currentTimeMillis() - App.time());
        mBinding.progressLayout.showContent();
        checkAction(getIntent());
        setTitle();
        setLogo();
        setFunc();
        getHistory();
        getVideo();
        setFocus();
        homeContentShown = true;
        homeLoadedAt = android.os.SystemClock.elapsedRealtime();
        App.post(this::prewarmWebView, 1500);
        SpiderDebug.log("startup", "home showContent end cost=%sms", System.currentTimeMillis() - App.time());
        runStartupAction();
    }

    /**
     * 启动默认直达（直播 / 最近播放）：与「经典」布局共用同一套设置项与判据，两种首页表现一致。
     */
    private void runStartupAction() {
        if (mStartupActionDone) return;
        if (shouldSkipStartup()) return;
        mStartupActionDone = true;
        switch (Setting.getDefaultLaunch()) {
            case Setting.DEFAULT_LAUNCH_LIVE:
                LiveActivity.start(this);
                break;
            case Setting.DEFAULT_LAUNCH_RECENT:
                List<History> history = History.get();
                if (history.isEmpty()) break;
                History first = history.get(0);
                SpiderDebug.log("startup", "recent launch key=%s name=%s time=%d | total=%d",
                        first.getKey(), first.getVodName(), first.getCreateTime(), history.size());
                for (int i = 1; i < Math.min(3, history.size()); i++) {
                    SpiderDebug.log("startup", "recent alt[%d] key=%s name=%s time=%d",
                            i, history.get(i).getKey(), history.get(i).getVodName(), history.get(i).getCreateTime());
                }
                // 和点击历史走同一分流：本地小说回阅读器，在线小说走 NovelRouter，
                // 只有视频才进播放器；不能在这里直接 startFullscreen。
                HistoryResumeCoordinator.open(this, first, () -> VideoActivity.startFullscreen(this, first));
                break;
            default:
                break;
        }
    }

    private void prewarmWebView() {
        if (isFinishing() || mWeb != null) return;
        boolean hasWebHome = VodConfig.get().getSites().stream().anyMatch(Site::hasHomePage);
        if (!hasWebHome) return;
        SpiderDebug.log("startup", "webview prewarm start cost=%sms", System.currentTimeMillis() - App.time());
        ensureWebView();
        SpiderDebug.log("startup", "webview prewarm end cost=%sms", System.currentTimeMillis() - App.time());
    }

    private void loadLive(String url) {
        LiveConfig.load(Config.find(url, 1), new Callback() {
            @Override
            public void success() {
                LiveActivity.start(getActivity());
            }
        });
    }

    private void setFocus() {
        mBinding.title.setSelected(true);
        mBinding.title.setFocusable(true);
        if (!mBinding.title.hasFocus()) mBinding.recycler.requestFocus();
    }

    private void getVideo() {
        getVideo(false);
    }

    private void getVideo(boolean forceNative) {
        syncCategorySite();
        // 这次刷新打给的是一个已经过去（已保存状态）的窗口：重建后的实例会由
        // initAfterFirstFrame → initConfig 自己加载。继续重排只会再撞一次事务守卫。
        if (!canCommitFragmentTransaction()) {
            // 没有重建、只是被保存了状态时这次刷新不能丢：回到前台（onResume）再补。
            if (canDeferFragmentWork()) {
                mPendingContentRefresh = true;
                mPendingContentRefreshForceNative |= forceNative;
            }
            return;
        }
        // 海阔视图：这个源整站由规则自己渲染，首页这一层的分类/网格没有意义。
        // 判据与手机端同一份（HikerViewEntry），且不看 forceNative——「回退到原生列表」
        // 的那几条路径也不能把一个配了海阔视图的源拉回网格。
        if (com.fongmi.android.tv.plugin.hiker.HikerViewEntry.enabled(getHome().getKey())) {
            showHikerPage(getHome());
            return;
        }
        // 不是海阔源：收起海阔面板，并把 showHikerPage 封掉的列表焦点还回来，否则整页方向键都动不了。
        hideHikerPage();
        mBinding.recycler.setDescendantFocusability(android.view.ViewGroup.FOCUS_AFTER_DESCENDANTS);
        if (!forceNative && WebHomeTarget.canLoad(getHome())) {
            ensureWebView();
        }
        if (!forceNative && mWeb != null && mWeb.load(getHome())) {
            mBinding.typeRecycler.setVisibility(View.GONE);
            mBinding.recycler.setVisibility(View.GONE);
            if (mWeb.isReady()) {
                mBinding.progressLayout.showContent();
                showWebOverlay();
                maybeExtractHome(false);
            } else {
                hideWebOverlay();
                mBinding.progressLayout.showProgress();
            }
            applyWebHomeBackdrop();
            syncWebModeButton();
            return;
        }
        if (mWeb != null) mWeb.hide();
        hideWebOverlay();
        syncWebModeButton();
        applyWebHomeBackdrop();
        applyTvChrome(TV_NORMAL);
        mBinding.recycler.setVisibility(View.VISIBLE);
        mResult = Result.empty();
        mHomeResult = Result.empty();
        loadingHomeCategory = false;
        if (!Setting.isHomeVodAutoLoad()) mBinding.typeRecycler.setVisibility(View.GONE);
        if (mAdapter.indexOf("progress") == -1) {
            clearRecommendRows();
            mAdapter.add("progress");
        }
        mViewModel.homeContent();
    }

    /**
     * 海阔视图：这个源整站由规则自己渲染，首页这一层的分类/网格没有意义。
     *
     * <p>面板（{@link HikerViewPanel}）直接放进 overlay，和 WebHome 是同一块位置、同一套顶栏与底部导航。
     *
     * <p>焦点：overlay 盖住网格时，底层列表仍可聚焦，方向键一按焦点就钻进去、屏幕上却没有焦点框。
     * 所以期间把 recycler 的焦点整块封住，焦点交给网页。
     */
    private void showHikerPage(Site home) {
        boolean same = mHiker != null && TextUtils.equals(mHiker.getSiteKey(), home.getKey());
        if (!same) {
            destroyHikerPage(true);
            mHiker = new HikerViewPanel(this, home.getKey(), home.getApi(), mHikerListener);
            mBinding.hikerOverlay.removeAllViews();
            mBinding.hikerOverlay.addView(mHiker, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        }
        mBinding.hikerOverlay.setVisibility(View.VISIBLE);
        if (mWeb != null) mWeb.hide();
        hideWebOverlay();
        applyWebHomeBackdrop();
        mBinding.recycler.setDescendantFocusability(android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        applyHikerChrome();
        SpiderDebug.log("hiker", "hikerView 电视内嵌 key=%s", home.getKey());
    }

    /** 收起海阔面板但不丢会话：切回同源时页面还停在原处。 */
    private void hideHikerPage() {
        if (mHiker == null) return;
        mBinding.hikerOverlay.setVisibility(View.GONE);
        // 退出海阔视图就恢复：顶栏那条带回到透明，壁纸照旧。
        applyHikerBackdrop(false);
        // 面板收掉后 chrome 交回常态，后面的 WebHome / 原生列表都按 NORMAL 摆位。
        applyTvChrome(TV_NORMAL);
    }

    private void destroyHikerPage(boolean releaseSession) {
        applyHikerBackdrop(false);
        if (mHiker != null) {
            mBinding.hikerOverlay.removeAllViews();
            mHiker.destroy(releaseSession);
            mHiker = null;
        }
        mBinding.hikerOverlay.setVisibility(View.GONE);
    }

    /** WebHome 站点自己报的系统栏底色；0 表示没报，铺底色时退回宿主深浅色。 */
    private int webHomeScrim;

    private boolean isWebHomeVisible() {
        return mWeb != null && mWeb.isVisible();
    }

    private boolean isHikerVisible() {
        return mHiker != null && mBinding.hikerOverlay.getVisibility() == View.VISIBLE;
    }

    /** 海阔视图占的是列表区域：顶栏与底部导航照常显示（与首页其他页同一套 chrome）。 */
    private void applyHikerChrome() {
        applyTvChrome(TV_NORMAL);
        syncHikerOverlayLayout();
        applyHikerBackdrop(true);
        if (mHiker != null && mHiker.webView() != null) mHiker.webView().requestFocus();
    }

    /**
     * 海阔视图铺底色：电视没有状态栏也没有底部导航，会露出壁纸的只有顶栏那一条空档，
     * 所以只把工具条那条带的背景刷成页面底色。
     *
     * <p>底色取自规则模板里写死的 {@code --bg}（{@code assets/hiker-view/style.css}：深 {@code #121212} /
     * 浅 {@code #ffffff}），和面板的 isNight() 同一来源，不需要取样。WebView 的尺寸一点不动，
     * 不是海阔视图（换源、切视图、回原生列表）就恢复透明。
     */
    private void applyHikerBackdrop(boolean on) {
        applyContentBackdrop(on, 0);
    }

    /**
     * WebHome 铺底色：和海阔视图同一条带（电视只有顶栏会露出壁纸），但底色优先取站点 chrome
     * 自己报的 scrim——那才是它页面的底色；站点没报才退回 {@link #hikerPageBackground()}。
     */
    private void applyWebHomeBackdrop() {
        applyContentBackdrop(isWebHomeVisible(), webHomeScrim);
    }

    private void applyContentBackdrop(boolean on, int scrim) {
        int color = on ? (android.graphics.Color.alpha(scrim) != 0 ? scrim : hikerPageBackground()) : android.graphics.Color.TRANSPARENT;
        mBinding.toolbar.setBackgroundColor(color);
        // 顶栏的字（站点名、时钟）写死白色：浅色页面的底色是纯白，白底白字就看不见了。
        // 按底色算出来的亮度决定墨色，不按深浅色开关猜（底色可被规则改写）；透明时回到白色。
        boolean lightSurface = android.graphics.Color.alpha(color) != 0
                && androidx.core.graphics.ColorUtils.calculateLuminance(color) > 0.5;
        int ink = lightSurface ? 0xDE000000 : 0xFFFFFFFF;
        mBinding.title.setTextColor(ink);
        mBinding.clock.setTextColor(ink);
    }

    private int hikerPageBackground() {
        boolean night = (getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        return night ? 0xFF121212 : 0xFFFFFFFF;
    }

    private void syncHikerOverlayLayout() {
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) mBinding.hikerOverlay.getLayoutParams();
        int top = constrainWebBelowToolbar() ? toolbarHeight() : 0;
        if (params.topMargin == top) return;
        params.topMargin = top;
        mBinding.hikerOverlay.setLayoutParams(params);
    }

    /** 返回键先给海阔视图：层级是「页面浮层 → 页面栈上一层 → 到底了退全屏 → 非全屏才退出」。 */
    private boolean consumeHikerBack() {
        if (!isHikerVisible() || mHiker == null) return false;
        mHiker.back();
        return true;
    }

    private void onHikerExit() {
        // 页面栈到底：这一次返回不再由海阔视图消费，走首页自己的退出流程。
        exitHome();
    }

    private final HikerViewPanel.Listener mHikerListener = new HikerViewPanel.Listener() {

        @Override
        public com.fongmi.android.tv.plugin.hiker.HikerViewBridge.Host host() {
            return mHikerHost;
        }

        @Override
        public void onExitRequested() {
            runOnUiThread(HomeActivity.this::onHikerExit);
        }

        @Override
        public boolean isNight() {
            try {
                return (getResources().getConfiguration().uiMode
                        & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                        == android.content.res.Configuration.UI_MODE_NIGHT_YES;
            } catch (Throwable e) {
                return true;
            }
        }
    };

    private final com.fongmi.android.tv.plugin.hiker.HikerViewBridge.Host mHikerHost =
            new com.fongmi.android.tv.plugin.hiker.HikerViewBridge.Host() {

        @Override
        public void onPlay(String url, org.json.JSONObject header, String name) {
            java.util.Map<String, String> headers = new java.util.LinkedHashMap<>();
            if (header != null) {
                java.util.Iterator<String> it = header.keys();
                while (it.hasNext()) {
                    String key = it.next();
                    headers.put(key, header.optString(key));
                }
            }
            String playUrl = com.fongmi.android.tv.plugin.hiker.HikerPlay.resolve(url, headers);
            runOnUiThread(() -> {
                try {
                    com.fongmi.android.tv.ui.activity.VideoActivity.push(HomeActivity.this,
                            com.fongmi.android.tv.utils.Sniffer.pushPayload(playUrl, headers, name), name);
                } catch (Throwable e) {
                    SpiderDebug.log("hiker", "hikerView 起播失败 url=%s err=%s",
                            com.fongmi.android.tv.utils.Sniffer.pushUrl(url), e.toString());
                    com.fongmi.android.tv.utils.Notify.show(R.string.hiker_view_play_failed);
                }
            });
        }

        @Override
        public void onPlayVod(String vodId, String name, String pic, String episodeUrl) {
            Site home = getHome();
            if (home == null) return;
            final String siteKey = home.getKey();
            runOnUiThread(() -> {
                try {
                    com.fongmi.android.tv.ui.activity.VideoActivity.startEpisode(HomeActivity.this, siteKey, vodId, name, pic, "", episodeUrl);
                } catch (Throwable e) {
                    SpiderDebug.log("hiker", "hikerView 起播失败 vod=%s episode=%s err=%s",
                            vodId, episodeUrl, e.toString());
                    com.fongmi.android.tv.utils.Notify.show(R.string.hiker_view_play_failed);
                }
            });
        }

        @Override
        public void onRead(org.json.JSONObject launch) {
            // 正文（小说）交给宿主阅读器：书架、目录、进度、翻章都在那边，与原生视图同一个页面。
            final android.app.Activity activity = HomeActivity.this;
            if (activity == null || launch == null) return;
            activity.runOnUiThread(() -> com.fongmi.android.tv.ui.novel.NovelRouter.openHikerReader(activity, launch));
        }

        @Override
        public void onMediaHeaders(org.json.JSONObject header) {
            // 请求头由面板自己存，页面里的图片要按它去代取。
        }

        @Override
        public void onToast(String text) {
            if (!TextUtils.isEmpty(text)) com.fongmi.android.tv.utils.Notify.show(text);
        }

        @Override
        public void onExternal(String url) {
            if (TextUtils.isEmpty(url)) return;
            try {
                startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)));
            } catch (Throwable e) {
                com.fongmi.android.tv.utils.Notify.show(R.string.hiker_view_failed);
            }
        }

        @Override
        public void onExit() {
            onHikerExit();
        }
    };

    private void showWebOverlay() {
        mBinding.webOverlay.setVisibility(View.VISIBLE);
        syncWebOverlayLayout();
    }

    private void hideWebOverlay() {
        mBinding.webOverlay.setVisibility(View.GONE);
    }

    private void setTypes(Result result) {
        if (result.getTypes().isEmpty()) {
            // 守卫自己负责执行或入槽；这里直接返回，绝不能自己再执行一次目标。
            runTypeMutation(this::clearTypes);
            return;
        }
        sRecommendCache = result.getList().isEmpty() ? new ArrayList<>() : new ArrayList<>(result.getList());
        List<Class> items = new ArrayList<>();
        if (Setting.isHomeVodAutoLoad()) items.add(createHomeType());
        items.addAll(result.getTypes());
        runTypeMutation(() -> applyTypes(items));
    }

    private void clearTypes() {
        mTypeAdapter.addAll(Collections.emptyList());
        mBinding.typeRecycler.setVisibility(View.GONE);
        showHomeContent();
    }

    private void applyTypes(List<Class> items) {
        mTypeAdapter.addAll(items);
        if (Setting.isHomeVodAutoLoad()) {
            mBinding.typeRecycler.setSelectedPosition(0);
            scheduleTypeSwitch(0);
        }
        updateTypeRecyclerVisibility();
    }

    private Class createHomeType() {
        Class home = new Class();
        home.setTypeId("home");
        home.setTypeName(getString(R.string.home));
        return home;
    }

    private void updateTypeRecyclerVisibility() {
        updateTypeRecyclerVisibility(true);
    }

    /**
     * 分类标题行常驻：只要当前站点有分类（且开了首页自动加载），这一行就一直在顶部，
     * 不再随首页列表滚动到哪一行而整行消失（旧行为只在推荐/首页行被选中时才露出来，
     * 用户看到的就是"原生布局没有分类标题这一行，只能从菜单进"）。
     * 参数 headerVisible 仍由调用方给出，但只影响工具条的显隐。
     */
    private void updateTypeRecyclerVisibility(boolean headerVisible) {
        boolean enabled = mTypeAdapter.getItemCount() > 0 && Setting.isHomeVodAutoLoad();
        mBinding.typeRecycler.setVisibility(enabled ? View.VISIBLE : View.GONE);
        if (!enabled) showHomeContent();
    }

    private void syncTypeItems() {
        boolean enabled = Setting.isHomeVodAutoLoad();
        boolean hasHome = mTypeAdapter.getItemCount() > 0 && mTypeAdapter.get(0).isHome();
        if (mHomeResult != null && !mHomeResult.getTypes().isEmpty() && enabled != hasHome) setTypes(mHomeResult);
        else updateTypeRecyclerVisibility();
    }

    private void addVideo(Result result) {
        if (!loadingHomeCategory && result.getList().isEmpty() && !result.getTypes().isEmpty()) {
            Class type = result.getTypes().get(0);
            SpiderDebug.log("home", "home list empty, auto open first category key=%s tid=%s", getHome().getKey(), type.getTypeId());
            loadingHomeCategory = true;
            mAdapter.add("progress");
            mViewModel.categoryContent(getHome().getKey(), type.getTypeId(), "1", true, new java.util.HashMap<>());
            return;
        }
        loadingHomeCategory = false;
        Style style = SiteViewSetting.apply(getHome().getKey(), result.getStyle(getHome().getStyle()));
        if (style.isList()) mAdapter.addAll(mAdapter.size(), result.getList());
        else addGrid(result.getList(), style);
    }

    private void clearRecommendRows() {
        mAdapter.remove("progress");
        int index = getRecommendIndex();
        if (mAdapter.size() > index) mAdapter.removeItems(index, mAdapter.size() - index);
    }

    private void addGrid(List<Vod> items, Style style) {
        List<ListRow> rows = new ArrayList<>();
        VodPresenter presenter = new VodPresenter(this, style);
        for (List<Vod> part : Lists.partition(items, Product.getColumn(style))) {
            ArrayObjectAdapter adapter = new ArrayObjectAdapter(presenter);
            adapter.addAll(0, part);
            rows.add(new ListRow(adapter));
        }
        mAdapter.addAll(mAdapter.size(), rows);
    }

    private void setFunc() {
        List<Func> items = new ArrayList<>();
        for (com.fongmi.android.tv.bean.HomeButton button : com.fongmi.android.tv.bean.HomeButton.getVisibleButtons()) {
            items.add(Func.create(button.getResId()));
        }
        mFuncAdapter.setItems(items, new BaseDiffCallback<Func>());
    }

    private void refreshFollowingCount() {
        FollowingPlaybackBridge.refreshUnreadCountAsync(unread -> {
            if (!isFinishing() && !isDestroyed()) setFunc();
        });
    }

    private void getHistory() {
        getHistory(false);
    }

    private void getHistory(boolean renew) {
        if (!Setting.isHomeHistory()) {
            removeHistoryRows();
            return;
        }
        int headerIndex = mAdapter.indexOf(R.string.home_recent);
        if (headerIndex == -1) mAdapter.add(getRecommendHeaderIndex(), R.string.home_recent);
        List<History> items = History.getForDisplay();
        int historyIndex = getHistoryIndex();
        int recommendIndex = getRecommendIndex();
        boolean exist = recommendIndex - historyIndex == 2;
        if (renew) mHistoryAdapter = new ArrayObjectAdapter(mPresenter = new HistoryPresenter(this));
        if ((items.isEmpty() && exist) || (renew && exist)) mAdapter.removeItems(historyIndex, 1);
        if ((!items.isEmpty() && !exist) || (renew && exist)) mAdapter.add(historyIndex, new ListRow(mHistoryAdapter));
        mHistoryAdapter.setItems(items, new BaseDiffCallback<History>());
    }

    private void removeHistoryRows() {
        int headerIndex = mAdapter.indexOf(R.string.home_recent);
        if (headerIndex == -1) return;
        int recommendIndex = mAdapter.indexOf(R.string.home_recommend);
        mAdapter.removeItems(headerIndex, recommendIndex - headerIndex);
        mHistoryAdapter.clear();
        mPresenter.setDelete(false);
    }

    private int getRecommendHeaderIndex() {
        return mAdapter.indexOf(R.string.home_recommend);
    }

    private void setHistoryDelete(boolean delete) {
        mPresenter.setDelete(delete);
        mHistoryAdapter.notifyArrayItemRangeChanged(0, mHistoryAdapter.size());
    }

    private void clearHistory() {
        if (!Setting.isGlobalHistoryEnabled()) {
            performClearHistory();
            return;
        }
        new WebHtvAlertDialogBuilder(this)
                .setTitle(R.string.dialog_delete_record)
                .setMessage(R.string.dialog_delete_global_history)
                .setNegativeButton(R.string.dialog_negative, null)
                .setPositiveButton(R.string.dialog_positive, (dialog, which) -> performClearHistory())
                .show();
    }

    private void performClearHistory() {
        mAdapter.removeItems(getHistoryIndex(), 1);
        History.deleteForDisplay();
        mPresenter.setDelete(false);
        mHistoryAdapter.clear();
    }

    private int getHistoryIndex() {
        return mAdapter.indexOf(R.string.home_recent) + 1;
    }

    private int getRecommendIndex() {
        return mAdapter.indexOf(R.string.home_recommend) + 1;
    }

    private void setLogo() {
        AppBranding.applyLogo(mBinding.logo);
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onConfigEvent(ConfigEvent event) {
        switch (event.type()) {
            case VOD:
                // 与定制布局同一套防抖判据：手动刷新期间由 refreshHome 的加载回调收口，
                // 首启时 showContent 自己会取一次，刚加载完 1 秒内到达的事件也跳过——
                // 否则每次配置重载（含投屏失败回滚）都会把首页清空再取一遍，界面闪一下。
                if (!refreshingConfig && homeContentShown
                        && android.os.SystemClock.elapsedRealtime() - homeLoadedAt > 1000) {
                    RefreshEvent.history();
                    RefreshEvent.home();
                }
                setLogo();
                break;
            case COMMON:
                setFunc();
                break;
            case BOOT:
                LiveActivity.start(this);
                break;
        }
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onRefreshEvent(RefreshEvent event) {
        switch (event.getType()) {
            case HOME:
                setTitle();
                getHistory();
                dismissStateIfConfigured();
                SpiderDebug.log("site-dialog", "home refresh start key=%s homePage=%s", getHome().getKey(), getHome().hasHomePage());
                if (mWeb != null && mWeb.isVisible()) {
                    if (!mWeb.load(getHome(), true)) getVideo(true);
                } else {
                    getVideo();
                }
                SpiderDebug.log("site-dialog", "home refresh end key=%s", getHome().getKey());
                break;
            case HISTORY:
                getHistory();
                break;
            case SIZE:
                if (mWeb != null && mWeb.isVisible()) return;
                getVideo();
                getHistory(true);
                break;
        }
    }

    /**
     * 状态浮层只会被「又一次启动 / 点重试」收掉，而配置可能在别的路径上变得可用：
     * 恢复备份、远程指令切换接口、设置页切换接口、接收推送接口。这些路径发的是
     * {@link RefreshEvent#home()} 而不是重新走 {@link #showContent()}，于是用户在这些页面上
     * 操作完回到首页，首页仍顶着那张状态卡，**必须杀进程冷启动才恢复**。
     *
     * <p>这里把「配置真的可用了」当成收卡的唯一判据：HOME 刷新意味着首页马上会重新拉内容，
     * 此时若还停在空态/错误态就直接收起，不依赖任何调用方记得收。
     */
    private void dismissStateIfConfigured() {
        if (VodConfig.get().getSites().isEmpty()) return;
        if (!mBinding.progressLayout.isEmpty() && !mBinding.progressLayout.isError()) return;
        mBinding.progressLayout.showContent();
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onServerEvent(ServerEvent event) {
        switch (event.type()) {
            case SEARCH:
                SearchActivity.start(this, event.text());
                break;
            case PUSH:
                VideoActivity.push(this, event.text());
                break;
        }
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onCastEvent(CastEvent event) {
        // 与定制布局一致：正在播放时先退出播放页，等它收干净（播放器、弹幕、trickplay 线程）
        // 再分发，否则投屏会叠出第二个播放器，返回后还回到旧片。
        if (App.activity() instanceof VideoActivity video) {
            video.finishVideoForCast();
            App.post(() -> dispatchCast(event), 300);
        } else {
            dispatchCast(event);
        }
    }

    private void dispatchCast(CastEvent event) {
        History history = event.history();
        if (history == null) return;
        // 判等必须按接口地址（含地址别名），不能按 Config.equals：它只比数据库主键 id，
        // 两端 id 必然不同，真机上表现为每次投屏都重载配置。发送端的接口在本机加载失败过
        // 也直接在当前接口播，不再切——否则会每次投屏都 clear→失败→回滚走一遍。
        // 不再 save(VodConfig.getCid())：播放页 createHistory() 本来就按当前 cid 落库
        // （History.find 也按当前 cid 查），而 save(cid) 会先走一次 force 同名合并，
        // 对非 push 历史会删掉接收端同名的另一条记录。与定制布局保持一致。
        if (!CastConfigMatch.needsSwitch(history, event.config())) {
            VideoActivity.cast(this, history);
        } else {
            VodConfig.load(event.config(), getCallback(event));
        }
    }

    private Callback getCallback(CastEvent event) {
        return new Callback() {
            @Override
            public void success() {
                History history = event.history();
                if (history == null) return;
                // 已经判过一次了：加载成功或回滚成功都直接播，绝不再回到事件分发。
                // 回到分发会形成「判定要切→加载→失败→回滚→成功→再判定」的自激环，
                // 实测 0.37 秒一轮、36 秒 96 次，弹窗不停闪且永远播不出来。
                VideoActivity.cast(HomeActivity.this, history);
            }

            @Override
            public void error(String msg) {
                Notify.show(msg);
            }
        };
    }

    @Override
    public void onItemClick(Func item) {
        if (item.getResId() == R.string.home_vod) {
            // mHomeResult 才可靠保存首页分类（mResult 可能被分类内容结果覆盖）
            Result homeResult = mHomeResult != null && !mHomeResult.getTypes().isEmpty() ? mHomeResult : mResult;
            if (homeResult.getTypes().isEmpty()) {
                // 内容未加载（如 Web 站源首页未拉取原生分类），强制加载原生数据后自动进分类页
                pendingOpenVod = true;
                getVideo(true);
            } else {
                // 内容已加载，进入第一个分类
                openCategory(homeResult.getTypes().get(0));
            }
        } else if (item.getResId() == R.string.home_live) LiveActivity.start(this);
        else if (item.getResId() == R.string.home_keep) KeepActivity.start(this);
        else if (item.getResId() == R.string.home_following) FollowingActivity.start(this, null);
        else if (item.getResId() == R.string.home_push) PushActivity.start(this);
        else if (item.getResId() == R.string.home_search) SearchActivity.start(this);
        else if (item.getResId() == R.string.home_setting) SettingActivity.start(this);
        else if (item.getResId() == R.string.home_cast) PushActivity.start(this, 3);
        else if (item.getResId() == R.string.home_history_button) HistoryActivity.start(this);
        else if (item.getResId() == R.string.home_custom_csp) openCustomCsp();
        else if (item.getResId() == R.string.home_smb_order) SmbBrowserActivity.start(this);
        else if (item.getResId() == R.string.home_reader) startActivity(new Intent(this, ReaderShelfActivity.class));
        else if (item.getResId() == R.string.multi_repo) MultiRepoDialog.show(this);
    }

    private void openCustomCsp() {
        PermissionUtil.requestFile(this, granted -> {
            if (isFinishing() || isDestroyed() || getSupportFragmentManager().isStateSaved()) return;
            if (granted) CustomCspDialog.show(this, this::setFunc);
            else Notify.show(R.string.setting_custom_csp_permission_required);
        });
    }

    @Override
    public boolean onLongClick(Func item) {
        if (item.getResId() != R.string.home_search) return false;
        SearchActivity.start(this, "", getHome().getKey());
        return true;
    }

    private boolean isCategoryVisible() {
        return mCurrentType != null && mBinding.categoryContainer.getVisibility() == View.VISIBLE;
    }

    private boolean isCurrentCategory(Class item) {
        return item != null && item.equals(mCurrentType) && mFolder != null && mFolder.isAdded() && !mFolder.isHidden() && isCategoryVisible();
    }

    private boolean isFilterVisible() {
        return isCategoryVisible() && mCurrentType.getFilter();
    }

    private void updateFilter(Class item) {
        if (item == null || item.isHome() || !isCurrentCategory(item)) return;
        item.setFilter(!item.getFilter());
        mFolder.toggleFilter(item.getFilter());
        int position = mTypeAdapter.indexOf(item);
        if (position >= 0) mTypeAdapter.notifyItemRangeChanged(position, 1);
    }

    @Override
    public void closeFilter() {
        if (isFilterVisible()) updateFilter(mCurrentType);
    }

    @Override
    public int[] getScrollHeaderIds() {
        return new int[]{R.id.typeRecycler, R.id.toolbar};
    }

    @Override
    public void onScrollHeaderVisibilityChanged(boolean visible) {
        updateToolbarVisibility(visible);
    }

    /** 首页菜单里「视图设置」要的分类表：优先首页结果的类型（含名字与标识）。 */
    private java.util.List<Class> menuTypes() {
        Result result = mHomeResult != null && !mHomeResult.getTypes().isEmpty() ? mHomeResult : mResult;
        return result == null ? null : result.getTypes();
    }

    private void openCategory(Class item) {
        if (Setting.isHomeVodAutoLoad()) {
            int position = mTypeAdapter.indexOf(item);
            if (position >= 0) {
                mBinding.typeRecycler.setSelectedPosition(position);
                mBinding.typeRecycler.requestFocus();
                scheduleTypeSwitch(position);
                return;
            }
        }
        Result result = mHomeResult == null || mHomeResult.getTypes().isEmpty() ? mResult : mHomeResult;
        VodActivity.startHome(this, getHome().getKey(), result, result.getTypes().indexOf(item));
    }

    @Override
    public void onItemClick(Class item) {
        mTypeSelectionFromTouch = false;
        if (item.isHome()) showHomeContent();
        else if (isCurrentCategory(item)) updateFilter(item);
        else {
            mBinding.typeRecycler.removeCallbacks(mTypeSwitch);
            showCategoryContent(item, true);
        }
    }

    @Override
    public void onRefresh(Class item) {
        if (item.isHome()) onRefresh();
        else if (mFolder != null && item.equals(mCurrentType)) mFolder.onRefresh();
    }

    @Override
    public void onLongPress(Class item) {
        if (item == null || item.isHome() || !isCurrentCategory(item)) return;
        mFolder.resetFilter();
    }

    @Override
    public void onItemClick(Vod item) {
        if (item.isAction()) com.fongmi.android.tv.content.ActionCardHelper.handleAction(this, getHome().getKey(), item.getAction());
        else if (getHome().isIndex()) CollectActivity.start(this, item.getName());
        else VideoActivity.start(this, getHome().getKey(), item, null);
    }

    @Override
    public boolean onLongClick(Vod item) {
        if (item.isAction()) return false;
        CollectActivity.start(this, item.getName());
        return true;
    }

    @Override
    public void onItemClick(History item) {
        HistoryResumeCoordinator.open(this, item);
    }

    @Override
    public void onItemDelete(History item) {
        mHistoryAdapter.remove(item.deleteDisplayItem());
        if (mHistoryAdapter.size() > 0) return;
        mAdapter.removeItems(getHistoryIndex(), 1);
        mPresenter.setDelete(false);
    }

    @Override
    public boolean onLongClick() {
        if (mPresenter.isDelete()) confirmClearHistory();
        else {
            setHistoryDelete(true);
            Notify.show("单按删除单条，再次长按可清空全部，按返回退出");
        }
        return true;
    }

    private void confirmClearHistory() {
        new MaterialAlertDialogBuilder(this)
                .setTitle("清空观看记录")
                .setMessage("确定要清空全部最近观看记录吗？")
                .setNegativeButton(android.R.string.cancel, (d, w) -> setHistoryDelete(false))
                .setPositiveButton(android.R.string.ok, (d, w) -> clearHistory())
                .show();
    }

    @Override
    public void showDialog() {
        long start = System.currentTimeMillis();
        SpiderDebug.log("site-dialog", "open requested cost=%sms", System.currentTimeMillis() - App.time());
        SiteDialog.create().show(this);
        SpiderDebug.log("site-dialog", "show returned delay=%sms", System.currentTimeMillis() - start);
    }

    private void onHomeMenuKey() {
        int index = Setting.getHomeMenuKey();
        if (index == 0) showHomeMenu();
        else onHomeMenuItem(index);
    }

    /**
     * 首页菜单：选站 / 首页按钮（与按钮行同源、同一份排序）/ 刷新 / 分类页入口。
     * 本地 SMB 与多仓已并入首页按钮目录（id 10、11），不再单独拼固定项。
     */

    /** 视图设置能不能改：普通站点一直能改；WebHome 站点只对网址站放开（其余整站由网页渲染，没有海报形态可调）。 */
    private boolean canEditViewSetting() {
        Site home = getHome();
        if (home == null || TextUtils.isEmpty(home.getKey())) return false;
        if (!WebExtractSpider.matches(home.getApi())) return true;
        return WebSiteStore.isWebKey(home.getKey());
    }

    private void showHomeMenu() {
        String[] buttons = HomeButton.labels();
        boolean hasRecommend = mHomeResult != null && !mHomeResult.getList().isEmpty();
        List<Class> types = mHomeResult == null ? new ArrayList<>() : mHomeResult.getTypes();
        List<String> items = new ArrayList<>();
        items.add(ResUtil.getString(R.string.home_switch));
        // 「视图设置」排在「设置」按钮前；本源的按钮配置里没有设置项时补在按钮区末尾。
        // 只对能改的源插入：WebHome 站点整站由网页渲染（除网址站），没有海报形态可调。
        boolean showViewSetting = canEditViewSetting();
        String settingLabel = ResUtil.getString(R.string.home_setting);
        mMenuViewSettingIndex = -1;
        for (String button : buttons) {
            if (showViewSetting && mMenuViewSettingIndex < 0 && settingLabel.equals(button)) {
                mMenuViewSettingIndex = items.size();
                items.add(ResUtil.getString(R.string.site_view));
            }
            items.add(button);
        }
        if (showViewSetting && mMenuViewSettingIndex < 0) {
            mMenuViewSettingIndex = items.size();
            items.add(ResUtil.getString(R.string.site_view));
        }
        // 按钮区条目数（含视图设置）；刷新项固定落在 mMenuButtonCount + 1。
        mMenuButtonCount = items.size() - 1;
        items.add(ResUtil.getString(R.string.home_refresh));
        if (hasRecommend) items.add(ResUtil.getString(R.string.home_recommend));
        for (Class type : types) items.add(type.getTypeName());
        HomeMenuDialog.create().items(items.toArray(new String[0])).show(this);
    }

    @Override
    public void onHomeMenu(int which) {
        if (which == 0) {
            SiteDialog.create().action().show(this);
            return;
        }
        if (which == mMenuViewSettingIndex) {
            SiteViewDialog.show(this, getHome().getKey(), menuTypes(), RefreshEvent::home);
            return;
        }
        if (which <= mMenuButtonCount) {
            // 视图设置插在按钮区里，它后面的按钮下标要前移一位。
            int buttonIndex = which - 1 - (mMenuViewSettingIndex > 0 && which > mMenuViewSettingIndex ? 1 : 0);
            HomeButton button = HomeButton.at(buttonIndex);
            if (button != null) onItemClick(Func.create(button.getResId()));
            return;
        }
        if (which == mMenuButtonCount + 1) {
            onRefresh();
            return;
        }
        int categoryIndex = which - mMenuButtonCount - 2;
        boolean hasRecommend = mHomeResult != null && !mHomeResult.getList().isEmpty();
        List<Class> types = mHomeResult == null ? new ArrayList<>() : mHomeResult.getTypes();
        if (hasRecommend && categoryIndex == 0) {
            getVideo();
            return;
        }
        int realIndex = hasRecommend ? categoryIndex - 1 : categoryIndex;
        if (realIndex >= 0 && realIndex < types.size()) openCategory(types.get(realIndex));
    }

    /**
     * 执行 select_home_menu_key 中某一项对应的动作，下标 1..11（0 是「选项弹窗」自身，不会走到这里）。
     * 这是本仓首页菜单自己的分发方法，不是任何接口的回调。
     */
    private void onHomeMenuItem(int index) {
        switch (index) {
            case 1 -> SiteDialog.create().action().show(this);
            case 2 -> HistoryDialog.create().vod().show(this);
            case 3 -> LiveActivity.start(this);
            case 4 -> HistoryActivity.start(this);
            case 5 -> SearchActivity.start(this);
            case 6 -> PushActivity.start(this);
            case 7 -> PushActivity.start(this, 3);
            case 8 -> KeepActivity.start(this);
            case 9 -> SettingActivity.start(this);
            case 10 -> FollowingActivity.start(this, null);
            case 11 -> openCustomCsp();
        }
    }

    @Override
    public void onRefresh() {
        refreshHome();
    }

    @Override
    public void reloadConfig() {
        VodConfig.get().clear("leanback-home-reload").config(getConfig()).load(new Callback() {
            @Override
            public void start() {
                mBinding.progressLayout.showProgress();
            }

            @Override
            public void success() {
                showContent();
            }

            @Override
            public void error(String msg) {
                Notify.show(msg);
                showContent();
            }
        });
    }

    @Override
    public void setConfig(Config config) {
        if (config.getType() != 0) return;
        if (config.getUrl().startsWith("file")) {
            PermissionUtil.requestFile(this, allGranted -> loadVodConfig(config));
        } else {
            loadVodConfig(config);
        }
    }

    private void loadVodConfig(Config config) {
        String previousVodUrl = VodConfig.getUrl();
        VodConfig.load(config, getCallback());
        if (!ConfigSyncPolicy.shouldSyncLive(previousVodUrl, LiveConfig.getUrl())) return;
        Config liveConfig = AppDatabase.get().getConfigDao().find(config.getUrl(), 1);
        if (liveConfig != null) LiveConfig.load(liveConfig, new Callback());
    }

    @Override
    public void setSite(Site item) {
        SpiderDebug.log("site-dialog", "set site key=%s name=%s homePage=%s", item.getKey(), item.getName(), item.hasHomePage());
        VodConfig.get().setHome(item);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (KeyUtil.isMenuKey(event)) {
            if (isCategoryVisible()) updateFilter(mCurrentType);
            else onHomeMenuKey();
            return true;
        }
        if (mWeb != null && mWeb.isVisible() && mBinding.webOverlay.getVisibility() == View.VISIBLE) {
            if (KeyUtil.isBackKey(event)) {
                if (KeyUtil.isActionUp(event)) onBackInvoked();
                return true;
            }
            if (mBinding.toolbar.hasFocus()) {
                if (KeyUtil.isActionDown(event) && KeyUtil.isDownKey(event)) return requestWebFocus();
                return super.dispatchKeyEvent(event);
            }
            if (KeyUtil.isEnterKey(event)) return dispatchWebConfirmKey(event);
            if (KeyUtil.isUpKey(event) && isToolbarVisible()) return super.dispatchKeyEvent(event);
            if (mWeb.dispatchKeyEvent(event)) return true;
            return super.dispatchKeyEvent(event);
        }
        if (KeyUtil.isActionDown(event) & KeyUtil.isUpKey(event) && mBinding.typeRecycler.hasFocus()) return requestTitleFocus();
        if (KeyUtil.isActionDown(event) & KeyUtil.isDownKey(event) && mBinding.typeRecycler.hasFocus()) return requestContentFocus();
        if (KeyUtil.isActionDown(event) & KeyUtil.isUpKey(event) && mBinding.recycler.hasFocus() && mBinding.typeRecycler.getVisibility() == View.VISIBLE) updateToolbarVisibility(true);
        if (KeyUtil.isActionDown(event) & KeyUtil.isDownKey(event) && getCurrentFocus() == mBinding.title) return requestHomeFocus();
        return super.dispatchKeyEvent(event);
    }

    private boolean dispatchWebConfirmKey(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            if (!webConfirmKeyDown) {
                webConfirmKeyDown = true;
                webConfirmLongPress = false;
                mBinding.webOverlay.postDelayed(mWebConfirmLongPress, CONFIRM_LONG_PRESS_MS);
            }
            if (event.isLongPress() || event.getRepeatCount() > 0) triggerWebFocusedLongPress();
            return true;
        }
        if (event.getAction() == KeyEvent.ACTION_UP) {
            mBinding.webOverlay.removeCallbacks(mWebConfirmLongPress);
            boolean click = webConfirmKeyDown && !webConfirmLongPress && !event.isCanceled();
            webConfirmKeyDown = false;
            webConfirmLongPress = false;
            if (click && mWeb != null) mWeb.dispatchFocusedClick();
            return true;
        }
        return true;
    }

    private void triggerWebFocusedLongPress() {
        if (!webConfirmKeyDown || webConfirmLongPress || mWeb == null) return;
        mBinding.webOverlay.removeCallbacks(mWebConfirmLongPress);
        webConfirmLongPress = mWeb.dispatchFocusedLongPress();
    }

    private void cancelWebConfirmKey() {
        if (mBinding != null) mBinding.webOverlay.removeCallbacks(mWebConfirmLongPress);
        webConfirmKeyDown = false;
        webConfirmLongPress = false;
    }

    private boolean requestTitleFocus() {
        updateToolbarVisibility(true);
        mBinding.title.setFocusable(true);
        return mBinding.title.requestFocus();
    }

    private boolean requestHomeFocus() {
        if (mBinding.typeRecycler.getVisibility() == View.VISIBLE) return mBinding.typeRecycler.requestFocus();
        return requestContentFocus();
    }

    private boolean requestWebFocus() {
        return mWeb != null && mWeb.isVisible() && mWeb.requestFocus("toolbar-down");
    }

    private boolean requestContentFocus() {
        if (isCategoryVisible()) {
            invalidatePendingFocusRequests();
            if (mFolder == null) return false;
            mFolder.clearContentFocusRequest();
            return mFolder.requestContentFocus();
        }
        if (mBinding.recycler.getVisibility() != View.VISIBLE || mBinding.recycler.getChildCount() == 0) return false;
        View child = mBinding.recycler.getFocusedChild();
        if (child == null) child = mBinding.recycler.getChildAt(0);
        return child != null && child.requestFocus();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 跳板实例（定制布局经由 HomeClassicActivity 承载）不创建 mClock，
        // 也不运行任何首页运行态逻辑；此前这里无条件 mClock.start()，
        // 导致定制布局冷启动必崩（Unable to resume activity: Clock.start on null）。
        if (mBridgeOnly) return;
        mClock.start();
        if (mWeb != null) mWeb.onResume();
        FollowingScheduler.ensurePeriodic(this);
        FollowingScheduler.enqueueDueNow(this);
        setFunc();
        refreshFollowingCount();
        syncTypeItems();
        resumeTypeSwitch();
        resumeDeferredFragmentWork();
    }

    /** 回到前台后补做在「已保存状态」窗口里被推迟的分类页清理与首页内容刷新。 */
    private void resumeDeferredFragmentWork() {
        if (!canCommitFragmentTransaction()) return;
        if (mPendingCategoryCleanup) {
            mPendingCategoryCleanup = false;
            removeCategoryFragments();
        }
        if (!mPendingContentRefresh) return;
        mPendingContentRefresh = false;
        boolean forceNative = mPendingContentRefreshForceNative;
        mPendingContentRefreshForceNative = false;
        getVideo(forceNative);
    }

    @Override
    protected void onPause() {
        if (mBridgeOnly) {
            super.onPause();
            return;
        }
        invalidatePendingFocusRequests();
        if (mFolder != null) mFolder.clearContentFocusRequest();
        mBinding.typeRecycler.removeCallbacks(mTypeSwitch);
        cancelWebConfirmKey();
        if (mWeb != null) mWeb.onPause();
        super.onPause();
        mClock.stop();
    }

    @Override
    public void onTitleLeft() {
        focusContentFromTitle();
    }

    @Override
    public void onTitleRight() {
        focusContentFromTitle();
    }

    /**
     * 原生布局没有独立的功能按钮栏（点播/直播/设置是列表的第一行），
     * 标题左右键因此不再环跳到按钮栏，而是把焦点交给内容列表。
     */
    private void focusContentFromTitle() {
        mBinding.title.setFocusable(true);
        mBinding.recycler.post(() -> mBinding.recycler.requestFocus());
    }

    @Override
    protected void onBackInvoked() {
        if (consumeHikerBack()) {
            return;
        } else if (mWeb != null && mWeb.isVisible() && mWeb.handleBack()) {
            return;
        } else if (mWeb != null && mWeb.isVisible() && consumeTvFullscreenBack()) {
            return;
        } else if (mWeb != null && mWeb.isVisible()) {
            exitHome();
            return;
        } else if (isCategoryVisible()) {
            if (isFilterVisible()) closeFilter();
            else if (mFolder != null && mFolder.canBack()) mFolder.goBack();
            else selectHomeType();
        } else if (mBinding.progressLayout.isProgress()) {
            showContent();
        } else if (mPresenter.isDelete()) {
            setHistoryDelete(false);
        } else if (mBinding.recycler.getSelectedPosition() != 0) {
            mBinding.recycler.scrollToPosition(0);
        } else {
            exitHome();
        }
    }

    private void selectHomeType() {
        if (mTypeAdapter.getItemCount() == 0 || !mTypeAdapter.get(0).isHome()) {
            showHomeContent();
            return;
        }
        mBinding.typeRecycler.setSelectedPosition(0);
        mBinding.typeRecycler.requestFocus();
        showHomeContent();
    }

    private boolean consumeTvFullscreenBack() {
        if (!TV_FULL.equals(webChromeMode) && !TV_TOOLBAR_HIDDEN.equals(webChromeMode)) return false;
        applyTvChrome(TV_NORMAL);
        requestTitleFocus();
        return true;
    }

    private void exitHome() {
        confirmExitHome();
    }

    /**
     * 返回键直接退出，不弹确认框：先销毁界面给出即时反馈，然后彻底结束进程。
     * 退出不再清理缓存、不再备份：两者都改为冷启动后空闲时段各跑一次（进程常被直接杀掉）。
     * 想进后台请用 Home 键，返回键即真正退出。
     */
    private void confirmExitHome() {
        // 返回键即真正退出，要求“结束它一切工作”：先停子进程组件，再停本进程服务，最后结束进程。
        // 顺序不能反——先把自己杀掉，就没人去通知 :node / :origin / :origin_node 停了。
        // 先立“用户退出”标记：常驻服务都是 START_STICKY，进程一死系统会拉起来；
        // 服务 onStartCommand 看到这个标记就 stopSelf，否则会“退出了又复活、还没界面”。
        AppExitGuard.mark();
        Server.stopChildren(this);
        Server.get().shutdown();
        finish();
        App.post(() -> {
            Process.killProcess(Process.myPid());
            System.exit(0);
        }, 300);
    }

    @Override
    protected void onStop() {
        super.onStop();
        // 跳板实例：目标首页已经把本页盖住（说明它真的进来了），这时候才退出，任务栈里始终有目标页。
        if (mBridgeOnly) {
            mBridgeCovered = true;
            if (!isFinishing()) {
                SpiderDebug.log("startup", "home bridge covered attempt=%d, finish bridge", mBridgeAttempt);
                finish();
            }
        }
    }

    @Override
    protected void onPostResume() {
        super.onPostResume();
        if (!mBridgeOnly || mBridgeHandedOff) return;
        mBridgeHandedOff = true;
        App.post(mBridgeFinish, BRIDGE_FINISH_FALLBACK_MS);
        bridgeAttempt();
    }

    private boolean isForceNative() {
        Intent intent = getIntent();
        return intent != null && intent.getBooleanExtra(EXTRA_FORCE_NATIVE, false);
    }

    /** 与入口页同样的逐级尝试：干净 Intent / 原样拷贝启动器 Intent；都不行则由调用方改渲染原生。 */
    private void bridgeAttempt() {
        mBridgeAttempt++;
        String kind = mBridgeAttempt == 1 ? "clean" : "copy-launcher";
        Intent intent = mBridgeAttempt == 1 ? new Intent(this, HomeClassicActivity.class) : new Intent(getIntent()).setClass(this, HomeClassicActivity.class);
        SpiderDebug.log("startup", "home bridge attempt=%d kind=%s", mBridgeAttempt, kind);
        try {
            startActivity(intent);
            overridePendingTransition(0, 0);
        } catch (Throwable e) {
            SpiderDebug.log("startup", "home bridge attempt=%d kind=%s failed type=%s msg=%s", mBridgeAttempt, kind, e.getClass().getSimpleName(), String.valueOf(e.getMessage()));
        }
        App.post(mBridgeCheck, BRIDGE_SETTLE_MS);
    }

    private void cancelPendingStartupTasks() {
        App.removeCallbacks(mDelayedInitConfig, mDelayedPermissionRequest, mDelayedDlnaStart);
    }

    @Override
    protected void onDestroy() {
        if (mBridgeOnly) {
            // 跳板实例不持有任何首页资源：只放掉启动闸门，别动 VodConfig/BaseLoader/Server，
            // 否则会把真正在跑的 HomeClassicActivity 正在使用的 jar 装载一起清掉（XBPQ PQ 站点即因此全灭）。
            App.post(mBridgeFinish, -1);
            App.post(mBridgeCheck, -1);
            PreviousProcessCrashRecovery.release(this);
            cancelPendingStartupTasks();
            super.onDestroy();
            return;
        }
        PreviousProcessCrashRecovery.release(this);
        invalidatePendingFocusRequests();
        if (mFolder != null) mFolder.clearContentFocusRequest();
        mBinding.typeRecycler.removeCallbacks(mTypeSwitch);
        cancelPendingStartupTasks();
        if (mWeb != null) mWeb.destroy();
        DLNARendererService.stop(this);
        // 公共单例（LiveConfig/VodConfig/BaseLoader/OkHttp/Source/Server）归进程与显式路径所有，不归首页生命周期：
        // 退出走 confirmExitHome 的 Server.shutdown + killProcess，换配置走 reloadConfig 的 clear(reason)。
        // 在这里随手清会误伤刚刚接手首页的新实例（切布局时 XBPQ jar 装载与 PQ 站点因此全灭）。
        SpiderDebug.log("startup", "home destroy native keep shared");
        super.onDestroy();
    }

    @Override
    public void onWebLoading() {
        cancelWebConfirmKey();
        hideWebOverlay();
        mBinding.progressLayout.showProgress();
    }

    @Override
    public void onWebReady() {
        showWebOverlay();
        mBinding.progressLayout.showContent();
        mBinding.typeRecycler.setVisibility(View.GONE);
        mBinding.recycler.setVisibility(View.GONE);
        applyWebHomeBackdrop();
        syncWebModeButton();
        // 页面就绪后试一次抽取：抽成就切原生网格（getVideo(true)），抽不成留在网页
        maybeExtractHome(false);
    }

    /**
     * 网址站「网页 → 原生列表」：同一个 WebView 读结构，抽成走 {@link #getVideo(boolean) getVideo(true)}。
     * 页面不重建、不 reload，回退时原页还在，切换不回首页。
     */
    private void maybeExtractHome(boolean manual) {
        Site home = getHome();
        // 只对网址站（api 就是抽取本身）动手：配置里的其它 WebHome 站点没有抽取链路
        if (home == null || !com.fongmi.android.tv.web.WebExtractSpider.matches(home.getApi())) return;
        if (extracting) return;
        if (!manual && !WebHomeExtractMode.wantNative(home.getKey())) {
            SpiderDebug.log("webhome-extract", "skip reason=want-native-off key=%s failed=%s view=%s", home.getKey(), String.valueOf(WebHomeExtractMode.failed(home.getKey())), WebHomeExtractMode.lastView(home.getKey()));
            return;
        }
        final String key = home.getKey();
        extracting = true;
        new Thread(() -> {
            boolean usable = com.fongmi.android.tv.web.WebExtractSpider.probe(home);
            runOnUiThread(() -> {
                extracting = false;
                Site current = getHome();
                if (current == null || !TextUtils.equals(key, current.getKey())) return;
                if (usable) {
                    WebHomeExtractMode.markUsable(key);
                    WebHomeExtractMode.setWantNative(key, true);
                    // 页面只隐藏：按切换按钮回来还是这一页
                    if (mWeb != null) mWeb.hide();
                    getVideo(true);
                    syncWebModeButton();
                } else {
                    WebHomeExtractMode.markFailed(key);
                    if (manual) Notify.show(R.string.webhome_extract_failed);
                }
            });
        }, "webhome-extract").start();
    }

    /**
     * 长按两态按钮：清掉这个站的「抽不成」记忆后立刻重试一次抽取（网页态才有效）。
     * 失败记忆在 SharedPreferences 里，清缓存清不到，所以留这个显式的单站重试入口。
     */
    private boolean retryWebHomeExtract() {
        Site home = getHome();
        if (home == null || !com.fongmi.android.tv.web.WebExtractSpider.matches(home.getApi())) return false;
        // 列表态长按不做事：吞掉这次长按，免得松手时又被当成普通点击切回网页
        if (mWeb == null || mBinding.webOverlay.getVisibility() != View.VISIBLE) return true;
        if (extracting) return true;
        WebHomeExtractMode.clearFailed(home.getKey());
        com.github.catvod.crawler.SpiderDebug.log("webhome-extract", "retry key=%s manual=true", home.getKey());
        Notify.show(R.string.webhome_extract_retry);
        maybeExtractHome(true);
        return true;
    }

    /** 工具条上的两态按钮：网页→列表（试抽取）、列表→网页（原页恢复）。 */
    private void toggleWebMode() {
        Site home = getHome();
        // 只对网址站（api 就是抽取本身）动手：配置里的其它 WebHome 站点没有抽取链路
        if (home == null || !com.fongmi.android.tv.web.WebExtractSpider.matches(home.getApi())) return;
        boolean webShown = mWeb != null && mBinding.webOverlay.getVisibility() == View.VISIBLE;
        if (webShown) {
            maybeExtractHome(true);
            return;
        }
        WebHomeExtractMode.setWantNative(home.getKey(), false);
        if (mWeb != null && !TextUtils.isEmpty(mWeb.getCurrentUrl())) {
            mWeb.show();
            showWebOverlay();
            mBinding.progressLayout.showContent();
            mBinding.typeRecycler.setVisibility(View.GONE);
            mBinding.recycler.setVisibility(View.GONE);
            applyWebHomeBackdrop();
            setTitle();
            syncWebModeButton();
            return;
        }
        getVideo(false);
        syncWebModeButton();
    }

    /** 两态按钮浮在列表区域右上角：上边距跟着顶栏高度走，顶栏收起时贴到安全区。 */

    /** 两态按钮跟着「当前站是否有首页页面 + 当前是网页还是列表」走。 */
    private void syncWebModeButton() {
        if (mBinding == null || mBinding.webMode == null) return;
        Site home = getHome();
        boolean show = home != null && com.fongmi.android.tv.web.WebExtractSpider.matches(home.getApi());
        mBinding.webMode.setVisibility(show ? View.VISIBLE : View.GONE);
        if (!show) return;
        boolean web = mBinding.webOverlay.getVisibility() == View.VISIBLE;
        mBinding.webMode.setImageResource(web ? R.drawable.ic_web_mode_list : R.drawable.ic_web_mode_web);
        mBinding.webMode.setContentDescription(getString(
                web ? R.string.webhome_mode_to_native : R.string.webhome_mode_to_web));
    }

    @Override
    public void onWebError() {
        applyTvChrome(TV_NORMAL);
        if (mWeb != null) mWeb.hide();
        hideWebOverlay();
        applyWebHomeBackdrop();
        syncWebModeButton();
        mBinding.recycler.setVisibility(View.VISIBLE);
        getVideo(true);
    }

    @Override
    public void setToolbar(boolean visible) {
        // 全屏档取消：工具条不再收起。
        applyTvChrome(TV_NORMAL);
    }

    @Override
    public void applyDefaultChrome(Site site) {
        // 全屏档取消：站点给的 mode 不再决定摆位，只取它的 scrim 作页面底色。
        webHomeScrim = site == null ? 0 : WebHomeChromeOptions.fromSite(site).topScrim;
        applyTvChrome(TV_NORMAL);
        applyWebHomeBackdrop();
    }

    @Override
    public void setChrome(JsonObject payload) {
        // 同上：只取 scrim，摆位恒 normal。
        webHomeScrim = WebHomeChromeOptions.from(payload, WebHomeChrome.NORMAL).topScrim;
        applyTvChrome(TV_NORMAL);
        applyWebHomeBackdrop();
    }

    @Override
    public void restoreChrome() {
        applyTvChrome(TV_NORMAL);
    }

    @Override
    public WebHomeViewport getViewport() {
        return tvViewport(webChromeMode);
    }

    @Override
    public void openVod() {
        applyTvChrome(TV_NORMAL);
        if (mWeb != null) mWeb.hide();
        applyWebHomeBackdrop();
        hideWebOverlay();
        getVideo(true);
    }

    @Override
    public void openSite() {
        showDialog();
    }

    @Override
    public void openSetting() {
        SettingActivity.start(this);
    }

    private void applyTvChrome(String mode) {
        webChromeMode = mode;
        webToolbarVisible = TV_NORMAL.equals(mode) || TV_OVERLAY.equals(mode);
        updateToolbarVisibility(webToolbarVisible);
        syncWebOverlayLayout();
        if (mWeb != null) mWeb.setViewport(tvViewport(mode));
    }




    private WebHomeViewport tvViewport(String mode) {
        return WebHomeViewport.fixed(ResUtil.dp2px(28), ResUtil.dp2px(48), ResUtil.dp2px(28), ResUtil.dp2px(48), mode);
    }

}
