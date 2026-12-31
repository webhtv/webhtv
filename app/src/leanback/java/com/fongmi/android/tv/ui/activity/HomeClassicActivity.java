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
import androidx.leanback.widget.ArrayObjectAdapter;
import androidx.leanback.widget.ItemBridgeAdapter;
import androidx.leanback.widget.ListRow;
import androidx.leanback.widget.OnChildViewHolderSelectedListener;
import androidx.lifecycle.ViewModelProvider;
import androidx.leanback.widget.HorizontalGridView;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.Product;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.config.CastConfigMatch;
import com.fongmi.android.tv.api.config.LiveConfig;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.api.config.WallConfig;
import com.fongmi.android.tv.bean.Cache;
import com.fongmi.android.tv.bean.Class;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.bean.Func;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.bean.Style;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.databinding.ActivityHomeClassicBinding;
import com.fongmi.android.tv.event.CastEvent;
import com.fongmi.android.tv.event.ConfigEvent;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.event.ServerEvent;
import com.fongmi.android.tv.following.FollowingScheduler;
import com.fongmi.android.tv.following.FollowingSettings;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.model.SiteViewModel;
import com.fongmi.android.tv.player.Source;
import com.fongmi.android.tv.server.Server;
import com.fongmi.android.tv.service.DLNARendererService;
import com.fongmi.android.tv.setting.AppBranding;
import com.fongmi.android.tv.plugin.hiker.HikerViewPanel;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.setting.SiteViewSetting;
import com.fongmi.android.tv.utils.Task;
import com.fongmi.android.tv.ui.adapter.BaseDiffCallback;
import com.fongmi.android.tv.ui.adapter.TypeAdapter;
import com.fongmi.android.tv.ui.base.BaseActivity;
import com.fongmi.android.tv.ui.activity.VodActivity;
import com.fongmi.android.tv.ui.custom.CustomRowPresenter;
import com.fongmi.android.tv.ui.custom.CustomSelector;
import com.fongmi.android.tv.ui.custom.CustomTitleView;
import com.fongmi.android.tv.ui.dialog.HomeMenuDialog;
import com.fongmi.android.tv.ui.dialog.MultiRepoDialog;
import com.fongmi.android.tv.ui.dialog.SiteDialog;
import com.fongmi.android.tv.ui.dialog.SiteViewDialog;
import com.fongmi.android.tv.ui.presenter.FuncPresenter;
import com.fongmi.android.tv.ui.presenter.HeaderPresenter;
import com.fongmi.android.tv.ui.presenter.ProgressPresenter;
import com.fongmi.android.tv.ui.presenter.VodPresenter;
import com.fongmi.android.tv.utils.AppExitGuard;
import com.fongmi.android.tv.utils.Clock;
import com.fongmi.android.tv.utils.CrashRestartMode;
import com.fongmi.android.tv.utils.PreviousProcessCrashRecovery;
import com.fongmi.android.tv.utils.FileChooser;
import com.fongmi.android.tv.utils.ImgUtil;
import com.fongmi.android.tv.utils.KeyUtil;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.PermissionUtil;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.UrlUtil;
import com.fongmi.android.tv.utils.Util;
import com.fongmi.android.tv.web.HomeWebController;
import com.fongmi.android.tv.web.WebHomeChrome;
import com.fongmi.android.tv.web.WebHomeExtractMode;
import com.fongmi.android.tv.web.WebExtractSpider;
import com.fongmi.android.tv.web.WebSiteStore;
import com.fongmi.android.tv.web.WebHomeChromeOptions;
import com.github.catvod.utils.Prefers;
import com.fongmi.android.tv.web.WebHomeViewport;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.net.OkHttp;
import com.github.catvod.utils.Json;
import com.google.common.collect.Lists;
import com.google.gson.JsonObject;

import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

public class HomeClassicActivity extends BaseActivity implements CustomTitleView.Listener, VodPresenter.OnClickListener, FuncPresenter.OnClickListener, FuncPresenter.OnBoundaryListener, TypeAdapter.OnClickListener, HomeWebController.Listener, HomeMenuDialog.Listener {

    private static final String TV_NORMAL = "tv-normal";
    private static final String TV_TOOLBAR_HIDDEN = "tv-toolbar-hidden";
    /** 网页抽取进行中：一次只跑一份。 */
    private boolean extracting;
    private static final String TV_OVERLAY = "tv-overlay";
    private static final String TV_FULL = "tv-full";

    private ActivityHomeClassicBinding mBinding;
    private ArrayObjectAdapter mFuncAdapter;
    private ArrayObjectAdapter mAdapter;
    private SiteViewModel mViewModel;
    private TypeAdapter mTypeAdapter;
    private HomeWebController mWeb;
    /** 海阔视图内嵌面板：与 WebHome 同一块 overlay 位置，布局与顶栏完全一致。 */
    private HikerViewPanel mHiker;
    private WebView mHomeWeb;
    private Result mResult;
    private Result mHomeResult;
    private Clock mClock;
    private String webChromeMode = TV_NORMAL;
    private boolean webToolbarVisible = true;
    private boolean loadingHomeCategory;
    /** 上一次自动推进海阔视图的源 key；换源才重新自动进，退出后停在入口上不弹回。 */
    private boolean configInitStarted;
    // 手动刷新期间置真：这一轮配置重载由 refreshHome() 收口（居中转圈 + 回调 showContent()->getVideo()），
    // 不让 ConfigEvent.VOD 再发一次 HOME，否则首页会 getVideo 两遍，表现为闪一下。
    private boolean refreshingConfig;
    private boolean homeContentShown;
    private long homeLoadedAt;
    private boolean mStartupActionDone;
    private int mMenuButtonCount;
    /** 菜单里「视图设置」的下标；-1 表示本菜单没有插入。 */
    private int mMenuViewSettingIndex = -1;
    /** 首页按钮行的内容宽度（由子项几何算出），0 表示还没算出来。 */
    private int funcContentWidth;
    private int funcFitAttempts;


    private Site getHome() {
        return VodConfig.get().getHome();
    }

    private Config getConfig() {
        return VodConfig.get().getConfig();
    }

    @Override
    protected ViewBinding getBinding() {
        return mBinding = ActivityHomeClassicBinding.inflate(getLayoutInflater());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        checkAction(intent);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        setTheme(R.style.Theme_App);
        super.onCreate(savedInstanceState);
        // 界面真起来了，说明是用户主动打开：清掉上次"用户退出"标记，让常驻服务恢复正常。
        AppExitGuard.clear();
        // 主进程 App.onCreate 里可能因为后台启动限制没起来锚点服务，界面起来后补一次；
        // 这里同步等到端口真正就绪再继续，后面所有配置加载都依赖真实端口（曾因 -1 坏地址导致 PQ 全灭）。
        if (!Server.get().awaitReady(2000)) SpiderDebug.log("startup", "home classic server not ready");
        Server.startAnchor();
        if (Prefers.getBoolean("skip_startup", false)) {
            Prefers.remove("skip_startup");
            mStartupActionDone = true;
        }
    }

    @Override
    protected void initView(Bundle savedInstanceState) {
        SpiderDebug.log("startup", "home initView start cost=%sms", System.currentTimeMillis() - App.time());
        mResult = Result.empty();
        mHomeResult = Result.empty();
        mClock = Clock.create(mBinding.clock);
        showHomeProgress();
        setRecyclerView();
        setViewModel();
        setAdapter();
        runAfterFirstFrame(this::initAfterFirstFrame);
        SpiderDebug.log("startup", "home initView end cost=%sms", System.currentTimeMillis() - App.time());
    }

    private void initAfterFirstFrame() {
        SpiderDebug.log("startup", "home first frame cost=%sms", System.currentTimeMillis() - App.time());
        App.post(this::initConfig, 80);
        App.post(() -> PermissionUtil.requestFile(this, allGranted -> {
            PermissionUtil.requestNotify(this);
            if (allGranted) initConfig();
        }), 1800);
        App.post(() -> DLNARendererService.start(this), 2500);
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
    }

    private void updateToolbarVisibility(boolean visible) {
        mBinding.toolbar.setVisibility(visible && webToolbarVisible ? View.VISIBLE : View.GONE);
        syncNativeContentInset();
        syncWebOverlayLayout();
    }

    private void syncNativeContentInset() {
        int top = isToolbarVisible() ? toolbarHeight() : 0;
        if (mBinding.nativeContent.getPaddingTop() != top) {
            mBinding.nativeContent.setPadding(mBinding.nativeContent.getPaddingLeft(), top, mBinding.nativeContent.getPaddingRight(), mBinding.nativeContent.getPaddingBottom());
        }
        // progressLayout 本身就在 nativeContent 内，已经避开了顶部工具栏；
        // 再叠加 top*3 的 margin 会让转圈在工具栏测量完成后突然位移，保持 0 即可。
        mBinding.progressLayout.setProgressTopOffset(0);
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
        selector.addPresenter(ListRow.class, new CustomRowPresenter(16), VodPresenter.class);
        mBinding.recycler.setAdapter(new ItemBridgeAdapter(mAdapter = new ArrayObjectAdapter(selector)));
        mBinding.recycler.setVerticalSpacing(ResUtil.dp2px(16));
        mBinding.typeRecycler.setHorizontalSpacing(ResUtil.dp2px(16));
        mBinding.typeRecycler.setRowHeight(android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        mBinding.typeRecycler.setAdapter(mTypeAdapter = new TypeAdapter(this));
        FuncPresenter funcPresenter = new FuncPresenter(this);
        funcPresenter.setOnBoundaryListener(this);
        mBinding.funcRecycler.setAdapter(new ItemBridgeAdapter(mFuncAdapter = new ArrayObjectAdapter(funcPresenter)));
        mBinding.funcRecycler.setHorizontalSpacing(ResUtil.dp2px(4));
        mBinding.funcRecycler.setRowHeight(ResUtil.dp2px(40));
        // 容器宽度由权重决定（标题与时钟之间的全部余量），按钮行在容器内按内容宽度居中；
        // 容器尺寸变化时重新算一次，保证居中基准跟着变。
        mBinding.funcContainer.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            if (right - left != oldRight - oldLeft) view.post(this::fitFuncWidth);
        });
        mBinding.funcRecycler.getAdapter().registerAdapterDataObserver(new RecyclerView.AdapterDataObserver() {
            @Override
            public void onChanged() {
                onFuncItemsChanged();
            }

            @Override
            public void onItemRangeInserted(int positionStart, int itemCount) {
                onFuncItemsChanged();
            }

            @Override
            public void onItemRangeRemoved(int positionStart, int itemCount) {
                onFuncItemsChanged();
            }
        });
    }

    private void onFuncItemsChanged() {
        funcContentWidth = 0;
        scheduleFuncFit();
    }

    private void scheduleFuncFit() {
        funcFitAttempts = 0;
        mBinding.funcContainer.post(this::fitFuncWidth);
    }

    /**
     * 让按钮行在容器内居中。容器宽度已由 FrameLayout 权重锁死（标题之后、时钟之前的全部余量），
     * 这里只负责算按钮行自身的宽度：读已排好的子项几何宽度得到内容宽，夹到容器可用宽度。
     * 不能依赖 wrap_content 的测量值 —— 在定宽父容器里它会被量成整行宽，居中就失效了。
     */
    private void fitFuncWidth() {
        FrameLayout container = mBinding.funcContainer;
        HorizontalGridView recycler = mBinding.funcRecycler;
        int available = container.getWidth() - container.getPaddingStart() - container.getPaddingEnd();
        if (available <= 0) return;
        RecyclerView.Adapter<?> adapter = recycler.getAdapter();
        int itemCount = adapter == null ? 0 : adapter.getItemCount();
        int childCount = recycler.getChildCount();
        if (itemCount == 0) {
            funcContentWidth = 0;
        } else if (childCount >= itemCount) {
            int first = recycler.getChildAt(0).getLeft();
            int last = recycler.getChildAt(childCount - 1).getRight();
            if (last > first) funcContentWidth = last - first;
        }
        int target = funcContentWidth > 0 ? Math.min(funcContentWidth, available) : available;
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) recycler.getLayoutParams();
        if (params.width != target) {
            params.width = target;
            recycler.setLayoutParams(params);
        }
        // 首次进来时子项可能还没排版完，等一帧再算；超过次数就按可用宽度先铺满。
        if (itemCount > 0 && funcContentWidth <= 0 && ++funcFitAttempts < 4) recycler.post(this::fitFuncWidth);
    }

    private void setWebView() {
        SpiderDebug.log("startup", "webview create start cost=%sms", System.currentTimeMillis() - App.time());
        mWeb = new HomeWebController(this, getHomeWeb(), this);
        mWeb.setViewport(tvViewport(webChromeMode));
        // 经典版以前只给按钮换了图标和显隐，没接过点击：两态按钮是个死按钮。
        mBinding.webMode.setOnClickListener(v -> toggleWebMode());
        mBinding.webMode.setOnLongClickListener(v -> retryWebHomeExtract());
        SpiderDebug.log("startup", "webview create end cost=%sms", System.currentTimeMillis() - App.time());
    }

    private void ensureWebView() {
        if (mWeb == null) setWebView();
    }

    private WebView getHomeWeb() {
        if (mHomeWeb != null) return mHomeWeb;
        mHomeWeb = new WebView(this);
        mHomeWeb.setFocusable(true);
        mHomeWeb.setFocusableInTouchMode(true);
        mHomeWeb.setVisibility(View.GONE);
        mBinding.webOverlay.addView(mHomeWeb, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        return mHomeWeb;
    }

    private void setViewModel() {
        mViewModel = new ViewModelProvider(this).get(SiteViewModel.class);
        mViewModel.getResult().observe(this, result -> {
            boolean categoryResult = isHomeCategoryResult(result);
            mAdapter.remove("progress");
            if (!categoryResult) {
                Cache.clear().put(result);
                setTypes(mHomeResult = result);
            }
            mResult = result;
            addVideo(result);
            // addVideo 在首页为空时会转去加载第一个分类，此时仍处于加载中，不能提前收转圈。
            if (!loadingHomeCategory) mBinding.progressLayout.showContent();
        });
    }

    private boolean isHomeCategoryResult(Result result) {
        return loadingHomeCategory && result.getTypes().isEmpty();
    }

    private void setAdapter() {
    }

    private void setTitle() {
        mBinding.title.setText(AppBranding.getDisplayName(this, getHome().getDisplayName(), getConfig().getName()));
    }

    private void initConfig() {
        initConfig(false);
    }

    private void initConfig(boolean force) {
        initConfig(force, false);
    }

    private void initConfig(boolean force, boolean refresh) {
        // initAfterFirstFrame 会先主动 initConfig，随后权限回调在已授权设备上还会再调一次；
        // 不设门槛时首页会 load 两遍配置，表现为列表出现→消失→重新出现。
        // force 给「用户主动刷新」用：刷新必须能穿透这个一次性门槛，否则点刷新/长按标题
        // 直接被 return 掉，表现就是刷新失效。
        if (configInitStarted && !force) return;
        configInitStarted = true;
        PreviousProcessCrashRecovery.checkBeforeConfig(this, () -> loadConfig(refresh));
    }

    /**
     * 首页刷新（下拉菜单的「刷新」按钮、长按标题）：重新初始化配置（重新下载、重新解析站点/解析器/规则），
     * 然后由加载回调 showContent() 重新取首页数据。转圈统一用启动时那个居中的 progressLayout。
     */
    private void refreshHome() {
        refreshingConfig = true;
        showHomeProgress();
        initConfig(true, true);
    }

    /**
     * 首页进入加载态：居中转圈 + 收起内容。
     * 分类行（typeRecycler）在 progressLayout 之外，三态切不到它，必须单独收起来，
     * 否则刷新时会出现「视频列表都收走了、分类还在」的割裂画面。
     * hideContent() 把刚被改回 VISIBLE 的子视图重新压回隐藏——否则旧列表会在转圈期间闪一下
     * （清 adapter 之前 RecyclerView 还挂着旧行）。
     */
    private void showHomeProgress() {
        mBinding.typeRecycler.setVisibility(View.GONE);
        mBinding.progressLayout.showProgress();
        mBinding.progressLayout.hideContent();
    }

    /** 配置整体重建（换配置、导入备份等）：仍走完整的 init()。 */
    private void reloadConfigNow() {
        showHomeProgress();
        initConfig(true, false);
    }

    private void loadConfig() {
        loadConfig(false);
    }

    private void loadConfig(boolean refresh) {
        if (CrashRestartMode.consume()) {
            SpiderDebug.log("startup", "skip config load once after crash restart");
            showContent();
            return;
        }
        SpiderDebug.log("startup", "config load start cost=%sms refresh=%s", System.currentTimeMillis() - App.time(), refresh);
        // 手动刷新与启动用同一条初始化链路：clear() 销毁 jar/js/py 加载器后由这一次 load 重新建立，
        // 和刚启动时一样，历史播放照样能用。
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

            @Override
            public void error(String msg) {
                SpiderDebug.log("startup", "config load error cost=%sms msg=%s", System.currentTimeMillis() - App.time(), msg);
                Notify.show(msg);
                refreshingConfig = false;
                showContent();
            }
        };
    }

    private void showContent() {
        SpiderDebug.log("startup", "home showContent start cost=%sms", System.currentTimeMillis() - App.time());
        // 数据真正回来之前保持 initView 里的居中转圈；不要在这里提前切成空列表，
        // 否则会由列表顶部的第二个 progress 行接替，看起来像转圈突然跳到工具栏下面。
        checkAction(getIntent());
        setTitle();
        setLogo();
        setFunc();
        getVideo();
        setFocus();
        homeContentShown = true;
        homeLoadedAt = android.os.SystemClock.elapsedRealtime();
        App.post(this::prewarmWebView, 1500);
        SpiderDebug.log("startup", "home showContent end cost=%sms", System.currentTimeMillis() - App.time());
        runStartupAction();
    }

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
                if (!history.isEmpty()) {
                    History first = history.get(0);
                    // 诊断用：打印启动选中的那条历史，以及排序紧随其后的两条。
                    // 若这里的 vodName 与实际播放的片子不一致，说明 DB 里存在
                    // key(id) 与 vodName 不匹配的行 —— 本次播放会把它改对，
                    // 所以事后查历史看不到问题，只有开机自动启动时才暴露。
                    SpiderDebug.log("startup", "recent launch key=%s name=%s time=%d | total=%d",
                            first.getKey(), first.getVodName(), first.getCreateTime(), history.size());
                    for (int i = 1; i < Math.min(3, history.size()); i++) {
                        SpiderDebug.log("startup", "recent alt[%d] key=%s name=%s time=%d",
                                i, history.get(i).getKey(), history.get(i).getVodName(), history.get(i).getCreateTime());
                    }
                    String siteKey = first.getSiteKey();
                    // 和点击历史走同一分流：本地小说回阅读器，在线小说走 NovelRouter，
                    // 只有视频才进播放器；不能在这里直接 startFullscreen。
                    HistoryResumeCoordinator.open(this, first, () -> VideoActivity.startFullscreen(this, first));
                }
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
        mBinding.title.requestFocus();
    }

    private void getVideo() {
        getVideo(false);
    }

    private void getVideo(boolean forceNative) {
        // 海阔视图：整站由规则自己渲染，经典首页这一层的分类/推荐没有意义。
        // 判据与手机端、新版首页同一份，不看 forceNative。
        if (com.fongmi.android.tv.plugin.hiker.HikerViewEntry.enabled(getHome().getKey())) {
            showHikerPage(getHome());
            return;
        }
        // 不是海阔源：收起海阔面板，并把 showHikerPage 封掉的列表焦点还回来。
        hideHikerPage();
        mBinding.recycler.setDescendantFocusability(android.view.ViewGroup.FOCUS_AFTER_DESCENDANTS);
        if (!forceNative && getHome().hasHomePage()) {
            ensureWebView();
        }
        if (!forceNative && mWeb != null && mWeb.load(getHome())) {
            mBinding.typeRecycler.setVisibility(View.GONE);
            mBinding.recycler.setVisibility(View.GONE);
            mBinding.progressLayout.showContent();
            showWebOverlay();
            applyWebHomeBackdrop();
            syncWebModeButton();
            maybeExtractHome(false);
            return;
        }
        if (mWeb != null) mWeb.hide();
        hideWebOverlay();
        applyWebHomeBackdrop();
        syncWebModeButton();
        applyTvChrome(TV_NORMAL);
        showHomeProgress();
        mResult = Result.empty();
        mHomeResult = Result.empty();
        loadingHomeCategory = false;
        clearRecommendRows();
        mViewModel.homeContent();
    }

    /**
     * 海阔视图：整站由规则自己渲染，经典首页这一层的分类/推荐没有意义。
     *
     * <p>面板直接放进 overlay，与 WebHome 是同一块位置、同一套顶栏与底部导航。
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
        mBinding.typeRecycler.setVisibility(View.GONE);
        applyHikerChrome();
        SpiderDebug.log("hiker", "hikerView 电视经典内嵌 key=%s", home.getKey());
    }

    private void hideHikerPage() {
        if (mHiker == null) return;
        mBinding.hikerOverlay.setVisibility(View.GONE);
        // 退出海阔视图就恢复：顶栏那条带回到透明，壁纸照旧。
        applyHikerBackdrop(false);
        // 面板收掉后把 chrome 交回常态，后面的 WebHome / 原生列表都按 NORMAL 摆位。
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
     * 所以只把工具条那条带的背景刷成页面底色，WebView 的尺寸一点不动。
     *
     * <p>底色取自规则模板里写死的 {@code --bg}（{@code assets/hiker-view/style.css}：深 {@code #121212} /
     * 浅 {@code #ffffff}），与面板的 isNight() 同一来源。换源、切视图、回原生列表就恢复透明。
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
            runOnUiThread(HomeClassicActivity.this::onHikerExit);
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
                    com.fongmi.android.tv.ui.activity.VideoActivity.push(HomeClassicActivity.this,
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
                    com.fongmi.android.tv.ui.activity.VideoActivity.startEpisode(HomeClassicActivity.this, siteKey, vodId, name, pic, "", episodeUrl);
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
            final android.app.Activity activity = HomeClassicActivity.this;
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
            mTypeAdapter.addAll(java.util.Collections.emptyList());
            mBinding.typeRecycler.setVisibility(View.GONE);
            return;
        }
        List<Class> types = new ArrayList<>();
        if (!result.getList().isEmpty()) {
            Class recommend = new Class();
            recommend.setTypeName(ResUtil.getString(R.string.home_recommend));
            types.add(recommend);
        }
        types.addAll(result.getTypes());
        mTypeAdapter.addAll(types);
        mBinding.typeRecycler.setVisibility(View.VISIBLE);
    }

    private void addVideo(Result result) {
        if (!loadingHomeCategory && result.getList().isEmpty() && !result.getTypes().isEmpty()) {
            Class type = result.getTypes().get(0);
            SpiderDebug.log("home", "home list empty, auto open first category key=%s tid=%s", getHome().getKey(), type.getTypeId());
            loadingHomeCategory = true;
            // 首个分类还在路上时继续用 progressLayout 的居中转圈，列表顶部不再插 progress 行。
            showHomeProgress();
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
        // 按钮行宽度不在这里决定：setWebView() 里注册的观察器会在条目变化后调用
        // fitFuncWidth()，按内容宽度居中；容器宽度由 FrameLayout 权重锁死，
        // 按钮再多也只会被裁剪/横向滚动，右侧时钟的位置与可见性不受影响。
        mBinding.funcRecycler.requestLayout();
        scheduleFuncFit();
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
                RefreshEvent.history();
                // 首次配置加载由 showContent() 自己触发 getVideo()；这里再发一次 HOME
                // 会让首页列表先出现、再被清空重载，表现为启动时刷新两次。
                // 手动刷新时这次重载由 refreshHome() 的加载回调收口，这里再发 HOME 会让首页取两遍、闪一下。
                if (!refreshingConfig && homeContentShown && android.os.SystemClock.elapsedRealtime() - homeLoadedAt > 1000) RefreshEvent.home();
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
                SpiderDebug.log("site-dialog", "home refresh start key=%s homePage=%s", getHome().getKey(), getHome().hasHomePage());
                if (mWeb != null && mWeb.isVisible()) {
                    if (!mWeb.load(getHome(), true)) getVideo(true);
                } else {
                    getVideo();
                }
                SpiderDebug.log("site-dialog", "home refresh end key=%s", getHome().getKey());
                break;
            case SIZE:
                getVideo();
                break;
        }
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onServerEvent(ServerEvent event) {
        switch (event.type()) {
            case SEARCH:
                SearchActivity.startFresh(this, event.text());
                break;
            case PUSH:
                VideoActivity.push(this, event.text(), event.name());
                break;
        }
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onCastEvent(CastEvent event) {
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
        // 本地 SMB / 纯推送这类自带地址的投屏不需要任何站源：直接播，绝不切换接收端接口。
        // 同一份接口（按 url / 地址别名判等）同样直接播：旧逻辑按数据库 id 判等，两端 id 必然
        // 不同，结果每次投屏都重载配置——重载先 clear 清空站点，失败就把首页变成空页面。
        // 跨接口则跟着投屏端切换，切不动（发送端的接口本机取不到）由 VodConfig 回滚原接口后
        // 回调 success，这里仍然继续播。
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
                // 已经判过一次了：加载成功或回滚成功都直接播，不再回到事件分发。
                // 回到 onCastEvent 会形成「要切→加载→失败→回滚→成功→再判定」的自激环，
                // 之前只靠 failedBefore 兜住才没转起来，不应该依赖这层运气。
                History history = event.history();
                if (history == null) return;
                VideoActivity.cast(HomeClassicActivity.this, history);
            }

            @Override
            public void error(String msg) {
                Notify.show(msg);
            }
        };
    }

    @Override
    public void onItemClick(Func item) {
        if (item.getResId() == R.string.home_vod) startFirstCategory();
        else if (item.getResId() == R.string.home_live) LiveActivity.start(this);
        else if (item.getResId() == R.string.home_keep) KeepActivity.start(this);
        else if (item.getResId() == R.string.home_history) HistoryActivity.start(this);
        else if (item.getResId() == R.string.home_push) PushActivity.start(this);
        else if (item.getResId() == R.string.home_search) SearchActivity.start(this);
        else if (item.getResId() == R.string.home_following) FollowingActivity.start(this);
        else if (item.getResId() == R.string.home_setting) SettingActivity.start(this);
        else if (item.getResId() == R.string.home_cast) PushActivity.start(this, 3);
        else if (item.getResId() == R.string.home_history_button) HistoryActivity.start(this);
        else if (item.getResId() == R.string.home_custom_csp) openCustomCsp();
        else if (item.getResId() == R.string.home_smb_order) SmbBrowserActivity.start(this);
        else if (item.getResId() == R.string.home_reader) startActivity(new Intent(this, ReaderShelfActivity.class));
        else if (item.getResId() == R.string.multi_repo) MultiRepoDialog.show(this);
    }

    /** 「点播」按钮：内容已加载就进第一个分类，没加载就先拉一次原生数据再进。 */
    private void startFirstCategory() {
        Result result = mHomeResult == null || mHomeResult.getTypes().isEmpty() ? mResult : mHomeResult;
        if (result == null || result.getTypes().isEmpty()) return;
        onItemClick(result.getTypes().get(0));
    }

    private void openCustomCsp() {
        PermissionUtil.requestFile(this, granted -> {
            if (isFinishing() || isDestroyed()) return;
            if (granted) com.fongmi.android.tv.ui.dialog.CustomCspDialog.show(this, this::setFunc);
            else Notify.show(R.string.setting_custom_csp_permission_required);
        });
    }

    @Override
    public boolean onLongClick(Func item) {
        if (item.getResId() != R.string.home_search) return false;
        SearchActivity.start(this, "", getHome().getKey());
        return true;
    }

    /** 首页菜单里「视图设置」要的分类表：优先首页结果的类型（含名字与标识）。 */
    private java.util.List<Class> menuTypes() {
        Result result = mHomeResult != null && !mHomeResult.getTypes().isEmpty() ? mHomeResult : mResult;
        return result == null ? null : result.getTypes();
    }

    @Override
    public void onItemClick(Class item) {
        Result result = mHomeResult == null || mHomeResult.getTypes().isEmpty() ? mResult : mHomeResult;
        boolean hasRecommend = mHomeResult != null && !mHomeResult.getList().isEmpty();
        int typeIndex = mTypeAdapter.indexOf(item);
        int realIndex = hasRecommend ? typeIndex - 1 : typeIndex;
        if (hasRecommend) {
            HomeActivity.sRecommendCache = new ArrayList<>(mHomeResult.getList());
            List<Class> types = new ArrayList<>();
            Class recommend = new Class();
            recommend.setTypeId("home");
            recommend.setTypeName(ResUtil.getString(R.string.home_recommend));
            types.add(recommend);
            types.addAll(result.getTypes());
            Result merged = new Result();
            merged.setTypes(types);
            VodActivity.start(this, getHome().getKey(), merged, hasRecommend && item.getTypeName().equals(ResUtil.getString(R.string.home_recommend)) ? 0 : realIndex + 1);
        } else {
            VodActivity.start(this, getHome().getKey(), result, realIndex);
        }
    }

    @Override
    public void onLongPress(Class item) {
    }

    @Override
    public void onRefresh(Class item) {
        onItemClick(item);
    }

    @Override
    public void onItemClick(Vod item) {
        if (item.isAction()) {
            mViewModel.action(getHome().getKey(), item.getAction());
            return;
        }
        boolean hasRecommend = mHomeResult != null && !mHomeResult.getList().isEmpty();
        if (hasRecommend) {
            HomeActivity.sRecommendCache = new ArrayList<>(mHomeResult.getList());
            HomeActivity.sPendingVideo = item;
            List<Class> types = new ArrayList<>();
            Class recommend = new Class();
            recommend.setTypeId("home");
            recommend.setTypeName(ResUtil.getString(R.string.home_recommend));
            types.add(recommend);
            types.addAll(mHomeResult.getTypes());
            Result merged = new Result();
            merged.setTypes(types);
            VodActivity.start(this, getHome().getKey(), merged, 0);
        } else {
            if (item.isFolder()) {
                Class type = new Class();
                type.setTypeId(item.getId());
                type.setTypeName(item.getName());
                Result result = new Result();
                result.setTypes(java.util.Collections.singletonList(type));
                VodActivity.start(this, getHome().getKey(), result);
            } else if (getHome().isIndex()) {
                CollectActivity.start(this, item.getName());
            } else {
                VideoActivity.start(this, getHome().getKey(), item.getId(), item.getName(), item.getPic());
            }
        }
    }

    @Override
    public boolean onLongClick(Vod item) {
        if (item.isAction()) return false;
        CollectActivity.start(this, item.getName());
        return true;
    }

    @Override
    public void showDialog() {
        long start = System.currentTimeMillis();
        SpiderDebug.log("site-dialog", "open requested cost=%sms", System.currentTimeMillis() - App.time());
        SiteDialog.create().show(this);
        SpiderDebug.log("site-dialog", "show returned delay=%sms", System.currentTimeMillis() - start);
    }

    /**
     * 首页菜单：选站 / 首页按钮（与按钮行同源、同一份排序）/ 刷新 / 分类页入口。
     *
     * <p>以前这里单独拼「本地SMB」「多仓」两个固定项，现在它们已并入首页按钮目录（id 10、11），
     * 由同一份配置决定显示与顺序，菜单与按钮行不会再各说各话。
     */

    /** 视图设置能不能改：普通站点一直能改；WebHome 站点只对网址站放开（其余整站由网页渲染，没有海报形态可调）。 */
    private boolean canEditViewSetting() {
        Site home = getHome();
        if (home == null || TextUtils.isEmpty(home.getKey())) return false;
        if (!WebExtractSpider.matches(home.getApi())) return true;
        return WebSiteStore.isWebKey(home.getKey());
    }

    private void showHomeMenu() {
        String[] buttons = com.fongmi.android.tv.bean.HomeButton.labels();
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
            showDialog();
            return;
        }
        if (which == mMenuViewSettingIndex) {
            SiteViewDialog.show(this, getHome().getKey(), menuTypes(), RefreshEvent::home);
            return;
        }
        if (which <= mMenuButtonCount) {
            // 视图设置插在按钮区里，它后面的按钮下标要前移一位。
            int buttonIndex = which - 1 - (mMenuViewSettingIndex > 0 && which > mMenuViewSettingIndex ? 1 : 0);
            com.fongmi.android.tv.bean.HomeButton button = com.fongmi.android.tv.bean.HomeButton.at(buttonIndex);
            if (button != null) onItemClick(Func.create(button.getResId()));
            return;
        }
        if (which == mMenuButtonCount + 1) {
            refreshHome();
            return;
        }
        int categoryIndex = which - mMenuButtonCount - 2;
        boolean hasRecommend = mHomeResult != null && !mHomeResult.getList().isEmpty();
        List<Class> types = mHomeResult == null ? new ArrayList<>() : mHomeResult.getTypes();
        if (hasRecommend) {
            if (categoryIndex == 0) {
                getVideo();
                return;
            }
            onItemClick(types.get(categoryIndex - 1));
            return;
        }
        if (categoryIndex >= 0 && categoryIndex < types.size()) onItemClick(types.get(categoryIndex));
    }

    @Override
    public void onTitleLeft() {
        focusLastFunc();
    }

    @Override
    public void onTitleRight() {
        focusFirstFunc();
    }

    @Override
    public boolean onLeftBoundary() {
        mBinding.title.setFocusable(true);
        mBinding.title.post(() -> mBinding.title.requestFocus());
        return true;
    }

    @Override
    public boolean onRightBoundary() {
        mBinding.title.setFocusable(true);
        mBinding.title.post(() -> mBinding.title.requestFocus());
        return true;
    }

    private void focusFirstFunc() {
        focusFuncAt(0);
    }

    private void focusLastFunc() {
        focusFuncAt(mFuncAdapter.size() - 1);
    }

    /**
     * 把焦点放到按钮行的第 position 项。按钮行宽度有限，条目多时最后几个不会预先布局，
     * 直接 findViewHolderForAdapterPosition 会拿到 null、看起来像"环形跳转失灵"。
     * 所以先让网格把目标项选中并滚动到位，等它真的挂上再请求焦点；一次没挂上就退一格再试。
     */
    private void focusFuncAt(int position) {
        int count = mFuncAdapter.size();
        if (count <= 0) return;
        int target = Math.max(0, Math.min(position, count - 1));
        HorizontalGridView recycler = mBinding.funcRecycler;
        recycler.post(() -> {
            recycler.setSelectedPosition(target);
            recycler.post(() -> requestFuncFocus(recycler, target, 0));
        });
    }

    private void requestFuncFocus(HorizontalGridView recycler, int target, int attempt) {
        if (isFinishing() || isDestroyed()) return;
        RecyclerView.ViewHolder holder = recycler.findViewHolderForAdapterPosition(target);
        if (holder != null && holder.itemView.requestFocus()) return;
        if (attempt >= 2) {
            // 目标项仍没布局出来（例如整行宽度不够）：退到已布局的相邻项，至少不把焦点丢在原地。
            int neighbor = target - 1;
            RecyclerView.ViewHolder near = neighbor >= 0 ? recycler.findViewHolderForAdapterPosition(neighbor) : null;
            if (near != null) near.itemView.requestFocus();
            return;
        }
        recycler.scrollToPosition(target);
        recycler.postDelayed(() -> requestFuncFocus(recycler, target, attempt + 1), 80);
    }

    @Override
    public void onRefresh() {
        refreshHome();
    }

    @Override
    public void reloadConfig() {
        reloadConfigNow();
    }

    @Override
    public void setSite(Site item) {
        SpiderDebug.log("site-dialog", "set site key=%s name=%s homePage=%s", item.getKey(), item.getName(), item.hasHomePage());
        VodConfig.get().setHome(item);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (KeyUtil.isMenuKey(event)) {
            showHomeMenu();
            return true;
        }
        // 标题栏按钮组左右不环形：直播再往左、设置再往右都回到标题，
        // 否则会在按钮组里首尾互相跳（直播←→设置）。
        if (KeyUtil.isActionDown(event) && mBinding.funcRecycler.hasFocus() && (KeyUtil.isLeftKey(event) || KeyUtil.isRightKey(event))) {
            View funcFocus = getCurrentFocus();
            View funcItem = funcFocus == null ? null : mBinding.funcRecycler.findContainingItemView(funcFocus);
            int position = funcItem == null ? -1 : mBinding.funcRecycler.getChildAdapterPosition(funcItem);
            int count = mFuncAdapter.size();
            if (KeyUtil.isLeftKey(event) && position == 0 && count > 0) {
                requestTitleFocus();
                return true;
            }
            if (KeyUtil.isRightKey(event) && position == count - 1 && count > 0) {
                requestTitleFocus();
                return true;
            }
        }
        // 视频列表/筛选左右环形跳转（放在最前面，确保在VerticalGridView处理之前消费）
        if (KeyUtil.isActionDown(event) && (KeyUtil.isLeftKey(event) || KeyUtil.isRightKey(event))) {
            View focus = getCurrentFocus();
            if (focus != null && mBinding.recycler.getVisibility() == View.VISIBLE) {
                HorizontalGridView grid = findHorizontalGridView(focus);
                // 标题栏按钮组也是 HorizontalGridView，别被下面这段"列表首尾环形"逻辑抓走，
                // 否则直播按左会跑到设置、设置按右会跑到直播。
                if (grid == mBinding.funcRecycler) grid = null;
                if (grid != null && grid.getAdapter() != null) {
                    int position = grid.getSelectedPosition();
                    int count = grid.getAdapter().getItemCount();
                    if (count > 1 && position >= 0) {
                        if (KeyUtil.isLeftKey(event) && position == 0) {
                            grid.setSelectedPosition(count - 1);
                            return true;
                        }
                        if (KeyUtil.isRightKey(event) && position == count - 1) {
                            grid.setSelectedPosition(0);
                            return true;
                        }
                    }
                }
            }
        }
        if (mWeb != null && mWeb.isVisible()) {
            if (KeyUtil.isBackKey(event)) {
                if (KeyUtil.isActionUp(event)) onBackInvoked();
                return true;
            }
            if (mBinding.toolbar.hasFocus()) {
                if (KeyUtil.isActionDown(event) && KeyUtil.isDownKey(event)) return requestWebFocus();
                return super.dispatchKeyEvent(event);
            }
            if (KeyUtil.isUpKey(event) && isToolbarVisible()) return super.dispatchKeyEvent(event);
            if (mWeb.dispatchKeyEvent(event)) return true;
            return super.dispatchKeyEvent(event);
        }
        if (KeyUtil.isActionDown(event) & KeyUtil.isLeftKey(event) && mBinding.typeRecycler.hasFocus()) {
            if (mBinding.typeRecycler.getSelectedPosition() == 0 && mTypeAdapter.getItemCount() > 1) {
                mBinding.typeRecycler.setSelectedPosition(mTypeAdapter.getItemCount() - 1);
                return true;
            }
        }
        if (KeyUtil.isActionDown(event) & KeyUtil.isRightKey(event) && mBinding.typeRecycler.hasFocus()) {
            if (mBinding.typeRecycler.getSelectedPosition() == mTypeAdapter.getItemCount() - 1 && mTypeAdapter.getItemCount() > 1) {
                mBinding.typeRecycler.setSelectedPosition(0);
                return true;
            }
        }
        if (KeyUtil.isActionDown(event) & KeyUtil.isUpKey(event) && mBinding.typeRecycler.hasFocus()) return requestTitleFocus();
        if (KeyUtil.isActionDown(event) & KeyUtil.isDownKey(event) && mBinding.typeRecycler.hasFocus()) {
            if (mBinding.recycler.getVisibility() == View.VISIBLE && mBinding.recycler.getChildCount() > 0) return requestContentFocus();
            return true;
        }
        if (KeyUtil.isActionDown(event) & KeyUtil.isDownKey(event) && (getCurrentFocus() == mBinding.title || mBinding.funcRecycler.hasFocus())) {
            if (hasHomeContent()) {
                return requestHomeFocus();
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private HorizontalGridView findHorizontalGridView(View view) {
        View parent = view;
        while (parent != null) {
            if (parent instanceof HorizontalGridView) return (HorizontalGridView) parent;
            if (!(parent.getParent() instanceof View)) break;
            parent = (View) parent.getParent();
        }
        return null;
    }

    private boolean hasHomeContent() {
        return mBinding.typeRecycler.getVisibility() == View.VISIBLE || mBinding.recycler.getChildCount() > 0;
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
        if (mBinding.recycler.getVisibility() != View.VISIBLE || mBinding.recycler.getChildCount() == 0) return false;
        View child = mBinding.recycler.getFocusedChild();
        if (child == null) child = mBinding.recycler.getChildAt(0);
        return child != null && child.requestFocus();
    }

    @Override
    protected void onResume() {
        super.onResume();
        mClock.start();
        if (mWeb != null) mWeb.onResume();
        FollowingScheduler.ensurePeriodic(this);
        FollowingScheduler.enqueueDueNow(this);
    }

    @Override
    protected void onPause() {
        if (mWeb != null) mWeb.onPause();
        super.onPause();
        mClock.stop();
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
        } else if (mBinding.progressLayout.isProgress()) {
            showContent();
        } else if (mBinding.recycler.hasFocus()) {
            mBinding.typeRecycler.requestFocus();
        } else {
            exitHome();
        }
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
     * 返回键直接退出（与 fish 一致，不弹确认框）：先销毁界面给出即时反馈，然后彻底结束进程。
     * 退出不再清理缓存、不再备份：两者都改为冷启动后空闲时段各跑一次（进程常被直接杀掉）。
     * 想进后台请用 Home 键，返回键即真正退出。
     */
    private void confirmExitHome() {
        // 返回键即真正退出，要求“结束它一切工作”：先停子进程组件，再停本进程服务，最后结束进程。
        // 顺序不能反——先把自己杀掉，就没人去通知 :node / :origin / :origin_node 停了。
        // 先立"用户退出"标记：常驻服务都是 START_STICKY，进程一死系统会拉起来；
        // 服务 onStartCommand 看到这个标记就 stopSelf，否则会"退出了又复活、还没界面"。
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
    protected void onDestroy() {
        PreviousProcessCrashRecovery.release(this);
        if (mWeb != null) mWeb.destroy();
        DLNARendererService.stop(this);
        // 公共单例不归首页生命周期：切布局时新首页先起来、本实例后销毁，在这里清 VodConfig/BaseLoader
        // 会把新首页刚装配好的 XBPQ jar 装载与 27 条 PQ 站点一起清空。退出走 confirmExitHome 的显式全停。
        SpiderDebug.log("startup", "home destroy classic keep shared");
        super.onDestroy();
    }

    @Override
    public void onWebLoading() {
        showWebOverlay();
        mBinding.typeRecycler.setVisibility(View.GONE);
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
        maybeExtractHome(false);
    }

    /** 网址站「网页 → 原生列表」：同一个 WebView 读结构，抽成走 {@code getVideo(true)}。 */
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

    /** 工具条上的两态按钮：网页→列表（试抽取）、列表→网页（原页恢复，不重新加载）。 */
    /**
     * 长按两态按钮：清掉这个站的「抽不成」记忆后立刻重试一次抽取（网页态才有效）。
     * 失败记忆在 SharedPreferences 里，清缓存清不到，所以留这个显式的单站重试入口。
     */
    private boolean retryWebHomeExtract() {
        Site home = getHome();
        if (home == null || !com.fongmi.android.tv.web.WebExtractSpider.matches(home.getApi())) return false;
        // 列表态长按不做事：吞掉这次长按，免得松手时又被当成普通点击切回网页
        boolean webShown = mWeb != null && mBinding.webOverlay.getVisibility() == View.VISIBLE;
        if (!webShown) return true;
        if (extracting) return true;
        WebHomeExtractMode.clearFailed(home.getKey());
        com.github.catvod.crawler.SpiderDebug.log("webhome-extract", "retry key=%s manual=true", home.getKey());
        Notify.show(R.string.webhome_extract_retry);
        maybeExtractHome(true);
        return true;
    }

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
