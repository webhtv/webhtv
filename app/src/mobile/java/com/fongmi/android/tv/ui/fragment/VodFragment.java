package com.fongmi.android.tv.ui.fragment;

import android.net.Uri;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.core.graphics.ColorUtils;
import androidx.annotation.Nullable;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.lifecycle.ViewModelProvider;
import androidx.viewbinding.ViewBinding;
import androidx.viewpager.widget.ViewPager;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.ui.custom.CustomFabBehavior;
import com.fongmi.android.tv.bean.Class;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.bean.Device;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.bean.Value;
import com.fongmi.android.tv.databinding.FragmentVodBinding;
import com.fongmi.android.tv.event.CastEvent;
import com.fongmi.android.tv.event.ConfigEvent;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.event.StateEvent;
import com.fongmi.android.tv.following.FollowingPlaybackBridge;
import com.fongmi.android.tv.following.FollowingSettings;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.impl.ConfigListener;
import com.fongmi.android.tv.impl.FilterListener;
import com.fongmi.android.tv.impl.SiteListener;
import com.fongmi.android.tv.lab.LabActivity;
import com.fongmi.android.tv.lab.LabConfig;
import com.fongmi.android.tv.model.SiteViewModel;
import com.fongmi.android.tv.plugin.hiker.HikerViewEntry;
import com.fongmi.android.tv.plugin.hiker.HikerViewPanel;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.setting.AppBranding;
import com.fongmi.android.tv.ui.activity.HomeActivity;
import com.fongmi.android.tv.ui.activity.DownloadManagerActivity;
import com.fongmi.android.tv.ui.activity.FollowingActivity;
import com.fongmi.android.tv.ui.activity.HistoryActivity;
import com.fongmi.android.tv.ui.activity.KeepActivity;
import com.fongmi.android.tv.ui.activity.SearchActivity;
import com.fongmi.android.tv.ui.adapter.CategoryPagerAdapter;
import com.fongmi.android.tv.ui.adapter.TypeAdapter;
import com.fongmi.android.tv.ui.base.BaseFragment;
import com.fongmi.android.tv.ui.dialog.ApkPushDialog;
import com.fongmi.android.tv.ui.dialog.ApkPushMethodDialog;
import com.fongmi.android.tv.ui.dialog.ApkPushUrlDialog;
import com.fongmi.android.tv.ui.dialog.BackupProgressDialog;
import com.fongmi.android.tv.ui.dialog.FilterDialog;
import com.fongmi.android.tv.ui.dialog.HistoryDialog;
import com.fongmi.android.tv.ui.dialog.LinkDialog;
import com.fongmi.android.tv.ui.dialog.MultiRepoDialog;
import com.fongmi.android.tv.ui.dialog.OneKeySyncDialog;
import com.fongmi.android.tv.ui.dialog.PushPlayDialog;
import com.fongmi.android.tv.ui.dialog.PushPlayUrlDialog;
import com.fongmi.android.tv.ui.dialog.ReceiveDialog;
import com.fongmi.android.tv.ui.dialog.SiteDialog;
import com.fongmi.android.tv.ui.dialog.SiteViewDialog;
import com.fongmi.android.tv.ui.dialog.TypeDialog;
import com.fongmi.android.tv.ui.dialog.WebPlayerDialog;
import com.fongmi.android.tv.utils.ImgUtil;
import com.fongmi.android.tv.voice.VoiceControlDialog;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.ConfigDownload;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.web.HomeWebController;
import com.fongmi.android.tv.web.WebHomeChrome;
import com.fongmi.android.tv.web.WebHomeExtractMode;
import com.fongmi.android.tv.web.WebExtractSpider;
import com.fongmi.android.tv.web.WebHomeViewport;
import com.fongmi.android.tv.web.WebSiteStore;
import com.google.android.material.badge.BadgeDrawable;
import com.google.android.material.badge.BadgeUtils;
import com.google.gson.JsonObject;

import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import java.util.List;

public class VodFragment extends BaseFragment implements ConfigListener, SiteListener, FilterListener, TypeAdapter.OnClickListener, HomeWebController.Listener {

    private final ActivityResultLauncher<String[]> apkLauncher = registerForActivityResult(new ActivityResultContracts.OpenDocument(), this::onApkSelected);

    private FragmentVodBinding mBinding;
    private SiteViewModel mViewModel;
    private HomeWebController mWeb;
    private TypeAdapter mAdapter;
    private BadgeDrawable followingBadge;
    private Result mResult;
    private String mChromeMode = WebHomeChrome.NORMAL;
    private int mHomeWebTopMargin;
    /** 海阔视图的铺底色是否已生效；只在「铺过」时才去复位，免得把 WebHome 站点自己的 scrim 洗掉。 */
    private boolean mHikerBackdropApplied;
    private Device pendingApkDevice;
    /** 网页抽取正在进行：一次只跑一份，免得切站/重进时叠出多个预算。 */
    private boolean mExtracting;
    /** 海阔视图这一次进页面已经拉起过没有：避免 loadHome 被反复触发时叠出多个页面。 */
    /** 海阔视图内嵌面板：海阔源直接在列表区域渲染，不套宿主的顶栏与工具条。 */
    private HikerViewPanel mHiker;
    /** 海阔页面栈已经到底、这次返回该交回首页的退出流程（只对紧接着的那一次返回生效）。 */
    private boolean mHikerExitPassthrough;

    public static VodFragment newInstance() {
        return new VodFragment();
    }

    private FolderFragment getFragment() {
        return (FolderFragment) mBinding.pager.getAdapter().instantiateItem(mBinding.pager, mBinding.pager.getCurrentItem());
    }

    private Site getHome() {
        return VodConfig.get().getHome();
    }

    private Config getConfig() {
        return VodConfig.get().getConfig();
    }

    @Override
    protected ViewBinding getBinding(@NonNull LayoutInflater inflater, @Nullable ViewGroup container) {
        return mBinding = FragmentVodBinding.inflate(inflater, container, false);
    }

    @Override
    protected void initView() {
        EventBus.getDefault().register(this);
        mBinding.title.setSelected(true);
        mHomeWebTopMargin = ((ViewGroup.MarginLayoutParams) mBinding.homeWeb.getLayoutParams()).topMargin;
        setRecyclerView();
        setWebView();
        setViewModel();
        showProgress();
        setTitle();
        setLogo();
        updateToolbarMenu();
    }

    @Override
    protected void initEvent() {
        mBinding.top.setOnClickListener(this::onTop);
        mBinding.logo.setOnClickListener(this::onLogo);
        mBinding.logo.setOnLongClickListener(this::reloadConfig);
        mBinding.link.setOnClickListener(this::onLink);
        mBinding.typeMore.setOnClickListener(this::onTypeMore);
        mBinding.title.setOnClickListener(this::onSite);
        mBinding.title.setOnLongClickListener(this::reloadConfig);
        mBinding.typeMore.setOnTouchListener(this::onTypeMoreTouch);
        mBinding.typeMore.setOnClickListener(this::onTypeMore);
        mBinding.filter.setOnClickListener(this::onFilter);
        mBinding.filter.setOnLongClickListener(this::onLink);
        mBinding.toolbar.setOnMenuItemClickListener(this::onMenuItemClick);
        mBinding.webMode.setOnClickListener(v -> toggleWebMode());
        mBinding.webMode.setOnLongClickListener(v -> retryWebHomeExtract());
        mBinding.toolbar.post(this::setSearchLongClick);
        mBinding.appBar.addOnOffsetChangedListener((appBarLayout, verticalOffset) -> {
            int range = appBarLayout.getTotalScrollRange();
            if (range <= 0) return;
            float factor = Math.abs(verticalOffset * 1f / range);
            int padding = (int) (ResUtil.dp2px(12) * factor);
            if (mBinding.type.getPaddingTop() == padding) return;
            mBinding.type.setPadding(mBinding.type.getPaddingStart(), padding, mBinding.type.getPaddingEnd(), mBinding.type.getPaddingBottom());
        });
        mBinding.pager.addOnPageChangeListener(new ViewPager.SimpleOnPageChangeListener() {
            @Override
            public void onPageSelected(int position) {
                mBinding.type.smoothScrollToPosition(position);
                mAdapter.setSelected(position);
                setFabVisible(position);
            }
        });
    }

    private void updateTypeMoreVisible() {
        if (mBinding.type.getWidth() == 0 || mBinding.typeBar.getWidth() == 0) {
            mBinding.type.post(this::updateTypeMoreVisible);
            return;
        }
        int typeWidth = mBinding.typeBar.getWidth() - mBinding.typeBar.getPaddingStart() - mBinding.typeBar.getPaddingEnd();
        boolean visible = mAdapter.getItemCount() > 0 && mBinding.type.computeHorizontalScrollRange() > typeWidth;
        mBinding.typeMore.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    private void setRecyclerView() {
        mBinding.type.setHasFixedSize(true);
        mBinding.type.setItemAnimator(null);
        mBinding.type.setAdapter(mAdapter = new TypeAdapter(this));
        setPager();
    }

    private void setPager() {
        mBinding.pager.setAdapter(new PageAdapter(getChildFragmentManager()));
    }

    private void clearPages() {
        for (Fragment child : getChildFragmentManager().getFragments()) {
            if (child instanceof FilterDialog dialog) dialog.dismissAllowingStateLoss();
        }
        if (mBinding.pager.getAdapter() instanceof PageAdapter adapter) adapter.clearPages(mBinding.pager);
    }

    private void setCategories(Result result) {
        clearPages();
        // 海阔源的首页内容就挂在规则自己的分类下（首项通常叫「精选推荐」）：宿主别再补一个「推荐」，
        // 那会变成规则里根本没有的分类，和站点自己的分类并排出现在分类栏。
        Site home = getHome();
        mAdapter.setHomeEnabled(home == null || !home.isHikerSite());
        mAdapter.setItems(mResult = result);
        setPager();
        setFabVisible(0);
        mBinding.typeMore.setVisibility(View.GONE);
        mBinding.type.post(this::updateTypeMoreVisible);
    }

    private void setWebView() {
        mWeb = new HomeWebController(requireActivity(), mBinding.homeWeb, this);
        syncWebHomeChrome();
    }

    private void setViewModel() {
        mViewModel = new ViewModelProvider(this).get(SiteViewModel.class);
        mViewModel.getResult().observe(getViewLifecycleOwner(), this::setAdapter);
    }

    private void setAdapter(Result result) {
        if (mWeb != null && mWeb.isVisible()) return;
        setCategories(result);
        updateToolbarMenu();
        hideProgress();
        showContent();
    }

    private void setFabVisible(int position) {
        if (isNativeChromeHidden()) {
            mBinding.top.setVisibility(View.GONE);
            mBinding.link.setVisibility(View.GONE);
            mBinding.filter.setVisibility(View.GONE);
            return;
        }
        if (mAdapter.getItemCount() == 0) {
            mBinding.top.setVisibility(View.INVISIBLE);
            mBinding.link.setVisibility(View.VISIBLE);
            mBinding.filter.setVisibility(View.GONE);
        } else if (!mAdapter.get(position).getFilters().isEmpty()) {
            mBinding.top.setVisibility(View.INVISIBLE);
            mBinding.link.setVisibility(View.GONE);
            CustomFabBehavior.reveal(mBinding.filter);
        } else if (position == 0 || mAdapter.get(position).getFilters().isEmpty()) {
            mBinding.top.setVisibility(View.INVISIBLE);
            mBinding.filter.setVisibility(View.GONE);
            CustomFabBehavior.reveal(mBinding.link);
        }
    }

    private void setTitle() {
        mBinding.title.setText(AppBranding.getDisplayName(requireContext(), getHome().getDisplayName(), getConfig().getName()));
    }

    private void onTop(View view) {
        if (mAdapter.getItemCount() > 0) {
            FolderFragment fragment = getFragment();
            if (fragment != null) fragment.scrollToTop();
        }
        mBinding.top.setVisibility(View.INVISIBLE);
        if (mBinding.filter.getVisibility() == View.INVISIBLE) CustomFabBehavior.reveal(mBinding.filter);
        else if (mBinding.link.getVisibility() == View.INVISIBLE) CustomFabBehavior.reveal(mBinding.link);
    }

    private boolean onLink(View view) {
        LinkDialog.show(this);
        return true;
    }

    private void onTypeMore(View view) {
        if (mAdapter.getItemCount() > 0) TypeDialog.create().items(mAdapter.getItems()).show(this);
    }

    private boolean onTypeMoreTouch(View view, MotionEvent event) {
        if (event.getAction() == MotionEvent.ACTION_DOWN) {
            view.animate().cancel();
            view.animate().scaleX(1.06f).scaleY(1.06f).setDuration(80).start();
        } else if (event.getAction() == MotionEvent.ACTION_UP || event.getAction() == MotionEvent.ACTION_CANCEL) {
            view.animate().cancel();
            view.animate().scaleX(1.0f).scaleY(1.0f).setDuration(120).start();
        }
        return false;
    }

    private void onLogo(View view) {
        HistoryDialog.create().vod().readOnly().show(this);
    }

    private void onSite(View view) {
        SiteDialog.create().change().show(this);
    }

    private boolean reloadConfig(View view) {
        VodConfig.get().clear("mobile-vod-reload").config(getConfig()).load(new Callback() {
            @Override
            public void start() {
                showProgress();
                hideContent();
            }

            @Override
            public void success() {
                hideProgress();
                showContent();
            }

            @Override
            public void error(String msg) {
                Notify.dismiss();
                Notify.show(msg);
                hideProgress();
                showContent();
            }
        });
        return true;
    }

    private void onFilter(View view) {
        if (mAdapter.getItemCount() == 0) return;
        FolderFragment fragment = getFragment();
        if (fragment != null) FilterDialog.create().filter(fragment.getFilters()).show(this);
    }

    /** 分类页刚拿到自己的筛选：重算漏斗按钮的显隐（首页那份可能本来就没有）。 */
    public void onFilterGroupsChanged() {
        refreshFilterButton();
    }

    /** 分类页刚拿到自己的筛选：重算当前页该显示「筛选」还是「链接」。 */
    public void refreshFilterButton() {
        if (mAdapter == null || mAdapter.getItemCount() == 0) return;
        if (mBinding == null || mBinding.pager.getAdapter() == null) return;
        setFabVisible(mBinding.pager.getCurrentItem());
    }

    private boolean onMenuItemClick(MenuItem item) {
        if (item.getItemId() == R.id.multi_repo) {
            MultiRepoDialog.show(requireActivity());
        } else if (item.getItemId() == R.id.refresh) {
            if (mWeb != null && mWeb.isVisible()) mWeb.reload();
            else homeContent();
        } else if (item.getItemId() == R.id.keep) KeepActivity.start(requireActivity());
        else if (item.getItemId() == R.id.search) {
            if (com.fongmi.android.tv.setting.Setting.isVoiceSearchLongPress()) SearchActivity.start(requireActivity());
            else openVoiceControl();
        }
        else if (item.getItemId() == R.id.history) HistoryActivity.start(requireActivity());
        else if (item.getItemId() == R.id.sync) OneKeySyncDialog.create().show(requireActivity());
        else if (item.getItemId() == R.id.push_apk) ApkPushDialog.create().listener(this::onApkDeviceSelected).show(requireActivity());
        else if (item.getItemId() == R.id.push_play) PushPlayDialog.create().listener(this::onPushPlayDeviceSelected).show(requireActivity());
        else if (item.getItemId() == R.id.download_config) downloadConfig();
        else if (item.getItemId() == R.id.enhance && homeActivity() != null) homeActivity().openEnhanceFromVod();
        else if (item.getItemId() == R.id.web_player) WebPlayerDialog.show(requireActivity());
        else if (item.getItemId() == R.id.smb_service) com.fongmi.android.tv.ui.activity.SmbBrowserActivity.startShare(requireActivity());
        else if (item.getItemId() == R.id.download_manager) DownloadManagerActivity.start(requireActivity());
        else if (item.getItemId() == R.id.following) FollowingActivity.start(requireActivity(), null);
        else if (item.getItemId() == R.id.lab) LabActivity.start(requireActivity());
        else if (item.getItemId() == R.id.view_setting)
            SiteViewDialog.show(requireActivity(), getHome().getKey(), getResult().getTypes(), RefreshEvent::home);
        else return false;
        return true;
    }

    private void onApkSelected(Uri uri) {
        Device device = pendingApkDevice;
        pendingApkDevice = null;
        if (uri != null && device != null) ApkPushDialog.create(device, uri).show(requireActivity());
    }

    private void onApkDeviceSelected(Device device) {
        App.post(() -> {
            if (!isAdded()) return;
            ApkPushMethodDialog.create(device).listener(new ApkPushMethodDialog.Listener() {
                @Override
                public void onLocal(Device device) {
                    selectLocalApk(device);
                }

                @Override
                public void onLink(Device device) {
                    ApkPushUrlDialog.create(device).show(requireActivity());
                }
            }).show(requireActivity());
        });
    }

    private void selectLocalApk(Device device) {
        pendingApkDevice = device;
        App.post(() -> {
            if (isAdded()) apkLauncher.launch(new String[]{"application/vnd.android.package-archive", "application/octet-stream"});
        });
    }

    private void onPushPlayDeviceSelected(Device device) {
        App.post(() -> {
            if (isAdded()) PushPlayUrlDialog.create(device).show(requireActivity());
        });
    }

    private void updateToolbarMenu() {
        Menu menu = mBinding.toolbar.getMenu();
        MenuItem download = menu.findItem(R.id.download_config);
        if (download != null) download.setVisible(ConfigDownload.shouldShow(VodConfig.getUrl()));
        MenuItem following = menu.findItem(R.id.following);
        if (following != null) following.setVisible(FollowingSettings.isEnabled());
        MenuItem lab = menu.findItem(R.id.lab);
        if (lab != null) lab.setVisible(LabConfig.get().getNavEntry());
        // 视图设置按源生效，没有首页源时没有意义。WebHome 站点整站由网页渲染、用户改不了海报形态，
        // 原先一律不显示；只对「网址站」（用户自建、可能抽成原生列表的那类）放开，且它的效果只落在
        // 原生列表上——网页态由站点整页渲染，这一档选了也不会有可见变化。
        MenuItem viewSetting = menu.findItem(R.id.view_setting);
        if (viewSetting != null) viewSetting.setVisible(canEditViewSetting());
        syncWebModeButton();
        updateFollowingBadge();
    }

    /**
     * 关注未读角标同步到首页“更多（三点）”上；底栏已不放关注项。
     * 角标挂在 Toolbar 的 top-end，视觉位置就是最右侧三点按钮。
     */
    private void updateFollowingBadge() {
        if (mBinding == null || mBinding.toolbar == null) return;
        if (followingBadge == null) {
            followingBadge = BadgeDrawable.create(requireContext());
            BadgeUtils.attachBadgeDrawable(followingBadge, mBinding.toolbar, R.id.more_actions, null);
        }
        if (!FollowingSettings.isEnabled()) {
            followingBadge.setVisible(false);
            return;
        }
        applyFollowingBadge(FollowingPlaybackBridge.cachedUnreadCount());
        FollowingPlaybackBridge.refreshUnreadCountAsync(unread -> {
            if (isAdded() && !isDetached() && getActivity() != null) applyFollowingBadge(unread);
        });
    }

    private void applyFollowingBadge(int unread) {
        if (followingBadge == null) return;
        if (unread > 0) {
            followingBadge.setNumber(unread);
            followingBadge.setVisible(true);
        } else {
            followingBadge.setVisible(false);
        }
    }

    private void downloadConfig() {
        String url = VodConfig.getUrl();
        if (!ConfigDownload.shouldShow(url)) return;
        String title = getString(R.string.menu_download_config);
        BackupProgressDialog dialog = BackupProgressDialog.open(getChildFragmentManager(), title);
        ConfigDownload.start(url, new ConfigDownload.Listener() {
            @Override
            public void onProgress(String stage, int current, int total) {
                int percent = total <= 0 ? 0 : Math.min(100, current * 100 / total);
                dialog.update(stage, percent, current, total);
            }
            @Override
            public void onSuccess(String dirName) {
                dialog.finish();
                if (!isAdded()) return;
                Notify.show(getString(R.string.config_download_success, dirName));
            }
            @Override
            public void onError(String msg) {
                dialog.finish();
                if (!isAdded()) return;
                Notify.show(getString(R.string.config_download_failed, msg));
            }
        });
    }

    /** 顶部搜索按钮：单击/长按的分工每次点击时重新读设置，改完设置立刻生效，不用重进页面。 */
    private void setSearchLongClick() {
        View search = mBinding.toolbar.findViewById(R.id.search);
        if (search == null) return;
        search.setOnClickListener(view -> {
            if (com.fongmi.android.tv.setting.Setting.isVoiceSearchLongPress()) SearchActivity.start(requireActivity());
            else openVoiceControl();
        });
        search.setOnLongClickListener(view -> {
            if (com.fongmi.android.tv.setting.Setting.isVoiceSearchLongPress()) openVoiceControl();
            else SearchActivity.start(requireActivity());
            return true;
        });
    }

    private void openVoiceControl() {
        // 已经开着就别再开一个（连点/长按会叠出多层，镜像里还会照到自己，越套越深）
        androidx.fragment.app.Fragment existing = getChildFragmentManager().findFragmentByTag("voice_control");
        if (existing != null && existing.isAdded()) return;
        VoiceControlDialog.create().show(getChildFragmentManager(), "voice_control");
    }

    private void showProgress() {
        mBinding.progress.getRoot().setVisibility(View.VISIBLE);
    }

    private void hideProgress() {
        mBinding.progress.getRoot().setVisibility(View.GONE);
    }

    private void hideContent() {
        mBinding.type.setVisibility(View.INVISIBLE);
        mBinding.typeMore.setVisibility(View.INVISIBLE);
        mBinding.pager.setVisibility(View.INVISIBLE);
    }

    private void showContent() {
        mBinding.type.setVisibility(View.VISIBLE);
        updateTypeMoreVisible();
        mBinding.pager.setVisibility(View.VISIBLE);
    }

    private void homeContent() {
        requestNormalChrome();
        showProgress();
        if (mWeb != null) mWeb.hide();
        applyWebHomeBackdrop(false);
        updateToolbarMenu();
        setCategories(Result.empty());
        mViewModel.homeContent();
    }

    private void loadHome() {
        Site home = getHome();
        setTitle();
        if (home != null && HikerViewEntry.enabled(home.getKey())) {
            showHikerPage(home);
            return;
        }
        hideHikerPage();
        if (mWeb != null && mWeb.load(home)) {
            clearPagerTypes();
            hideProgress();
            hideNativeContent();
            // 页面已经在手里（没有重新加载，也就不会有 onWebReady）：这里补一次抽取判断
            if (mWeb.isReady()) maybeExtract(false);
        } else {
            showNativeContent();
            homeContent();
        }
    }

    /**
     * 海阔视图：这个源整站由规则自己渲染，宿主的分类/列表在这条路上没有意义。
     *
     * <p>面板（{@link HikerViewPanel}）放在宿主的列表区域里，顶栏和底部导航沿用首页这一套，
     * 返回键也按首页的层级走。
     */
    private void showHikerPage(Site home) {
        boolean same = mHiker != null && TextUtils.equals(mHiker.getSiteKey(), home.getKey());
        if (!same) {
            destroyHikerPage(true);
            mHiker = new HikerViewPanel(requireActivity(), home.getKey(), home.getApi(), mHikerListener);
            mBinding.hikerView.removeAllViews();
            mBinding.hikerView.addView(mHiker, new android.widget.FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        // 以前的占位卡（标题+说明+进入按钮）从这里彻底退场：列表区域直接就是海阔视图。
        mHikerExitPassthrough = false;
        mBinding.state.setVisibility(View.GONE);
        mBinding.hikerView.setVisibility(View.VISIBLE);
        if (mWeb != null) mWeb.hide();
        applyWebHomeBackdrop(false);
        hideNativeContent();
        applyHikerChrome();
        updateToolbarMenu();
        // 首页的进度圈属于「拉分类 → 铺列表」那条流程：海阔源不走那条路，没人会替它收尾，
        // 启动/换源时就一直转（切到非海阔源、首页加载完才停）。这一页由规则自己渲染，这里直接收掉。
        hideProgress();
    }

    /** 收起海阔视图但不丢会话：切回同一个源时页面还停在原处（页面栈与滚动位置都在会话里）。 */
    private void hideHikerPage() {
        if (mHiker == null) return;
        mBinding.hikerView.setVisibility(View.GONE);
        mHikerExitPassthrough = false;
        // 退出海阔视图就恢复：工具条带与系统栏回到透明，壁纸照旧。
        applyHikerBackdrop(false);
        // chrome 交给接下来的加载路径决定：WebHome 按站点自己的模式摆位（可能是 edge），
        // 原生列表走 showNativeContent()/homeContent() 里的 requestNormalChrome()。
        // 这里顺手改一次，会把 WebHome 记住的全屏模式洗成常态。
    }

    /** 彻底拆掉面板；换源或离开页面时用，{@code releaseSession} 决定要不要连页面栈一起丢。 */
    private void destroyHikerPage(boolean releaseSession) {
        applyHikerBackdrop(false);
        if (mHiker != null) {
            mBinding.hikerView.removeAllViews();
            mHiker.destroy(releaseSession);
            mHiker = null;
        }
        mBinding.hikerView.setVisibility(View.GONE);
    }

    private boolean isHikerVisible() {
        return mHiker != null && mBinding.hikerView.getVisibility() == View.VISIBLE;
    }

    /** WebHome 占着列表区域时的判据（海阔视图另有自己的判据）。 */
    /** 视图设置能不能改：普通站点一直能改；WebHome 站点只对网址站放开（其余由网页整页渲染，没有海报形态可调）。 */
    private boolean canEditViewSetting() {
        if (getHome() == null || TextUtils.isEmpty(getHome().getKey())) return false;
        if (!WebExtractSpider.matches(getHome().getApi())) return true;
        return WebSiteStore.isWebKey(getHome().getKey());
    }

    private boolean isWebHomeVisible() {
        return mWeb != null && mWeb.isVisible();
    }

    /**
     * 海阔视图摆位：它占的是宿主列表区域，顶栏与底部导航照常显示。
     *
     * <p>面板与 homeWeb 用同一个上边距（{@code ?attr/actionBarSize}），所以页面从顶栏下方开始，
     * 不会越过列表区域顶到状态栏底下。以前这里把 appBar 整条收起、面板 topMargin 置 0，
     * 面板就顶到了屏幕最上沿，看着像全屏（顶栏和底栏都不在）。
     */
    private void applyHikerChrome() {
        requestNormalChrome();
        mBinding.appBar.setExpanded(true, false);
        mBinding.appBar.setVisibility(View.VISIBLE);
        ViewGroup.LayoutParams params = mBinding.hikerView.getLayoutParams();
        if (params instanceof ViewGroup.MarginLayoutParams margins && margins.topMargin != mHomeWebTopMargin) {
            margins.topMargin = mHomeWebTopMargin;
            mBinding.hikerView.setLayoutParams(margins);
        }
        updateToolbarMenu();
        applyHikerBackdrop(true);
    }

    /**
     * 海阔视图铺底色：把页面底色延伸到工具条那一条与状态栏、底部导航条上，不动 WebView 的尺寸。
     *
     * <p>页面底色是规则模板里写死的 {@code --bg}（{@code assets/hiker-view/style.css}：
     * 深色 {@code #121212} / 浅色 {@code #ffffff}），与面板的 isNight() 同一个来源，
     * 所以这里不需要取样、也不会有渐变对不上的问题。
     *
     * <p>只铺「这一块内容区周围那一圈空档」：工具条带（appBar 背景）、状态栏与系统导航条
     * （由 {@code WebHomeChromeController} 的系统栏底色接管）。它不是外壳主题：切到原生列表、
     * 换源、切视图一律由 {@link #applyHikerBackdrop(boolean)} 的 false 一侧恢复透明。
     */
    private void applyHikerBackdrop(boolean on) {
        applyContentBackdrop(on);
    }

    /**
     * WebHome 铺底色：和海阔视图同一套 —— 工具条那条带刷成页面底色，状态栏与底部导航条交给
     * {@code HomeActivity.setHikerBackdrop}。底色优先用站点 chrome 里自己报的 scrim（那才是它
     * 页面的底色），站点没报才退回宿主的深浅色（{@link #hikerPageBackground()}）。
     */
    private void applyWebHomeBackdrop(boolean on) {
        applyContentBackdrop(on);
    }

    private void applyContentBackdrop(boolean on) {
        int base = on ? hikerPageBackground() : android.graphics.Color.TRANSPARENT;
        HomeActivity activity = homeActivity();
        int color = on && activity != null ? activity.resolveBackdropColor(base) : base;
        if (mBinding != null) {
            mBinding.appBar.setBackgroundColor(color);
            applyHikerBarInk(color);
        }
        // 没铺过就别去清系统栏：站点可以自己带 scrim，那是它的事，不是这里的。
        if (!on && !mHikerBackdropApplied) return;
        mHikerBackdropApplied = on;
        if (activity != null) activity.setHikerBackdrop(on, base);
    }

    /**
     * 工具条前景跟着底色明暗走。
     *
     * <p>菜单图标在 {@code menu_vod.xml} 里写死 {@code app:iconTint="@color/white"}、标题也是白字，
     * 而海阔视图浅色页面的底色是纯白（{@code style.css --bg #ffffff}）—— 白底白字就什么都看不见。
     * 这里按底色实际的相对亮度决定墨色，不按深浅色开关猜：底色可被规则/用户改写，只有算出来的亮度
     * 才能保证对比；收起（透明）时回到白色，也就是 menu_vod 本来的样子。
     */
    private void applyHikerBarInk(int background) {
        if (mBinding == null || mBinding.toolbar == null) return;
        boolean lightSurface = android.graphics.Color.alpha(background) != 0 && ColorUtils.calculateLuminance(background) > 0.5;
        int ink = lightSurface ? 0xDE000000 : 0xFFFFFFFF;
        mBinding.title.setTextColor(ink);
        Menu menu = mBinding.toolbar.getMenu();
        // 不能只改 Drawable 的 tint：menu_vod.xml 给这几项写了 app:iconTint="@color/white"，
        // AppCompat 的 MenuItemImpl.setIcon() 会拿它自己的 iconTintList 重新染一遍 ——
        // 我们 setTint 完再 setIcon 回去，颜色又被染回白色，浅色底上图标就整片看不见。
        // 所以直接改 MenuItem 的 iconTintList（AppCompat 之后每次取 icon 都按它来染）。
        android.content.res.ColorStateList inkList = android.content.res.ColorStateList.valueOf(ink);
        for (int i = 0; i < menu.size(); i++) {
            MenuItem item = menu.getItem(i);
            androidx.core.view.MenuItemCompat.setIconTintList(item, inkList);
            android.graphics.drawable.Drawable icon = item.getIcon();
            if (icon == null) continue;
            icon = icon.mutate();
            icon.setTint(ink);
            item.setIcon(icon);
        }
    }

    /** 规则模板的页面底色（与页面自身同一份 --bg）。 */
    private int hikerPageBackground() {
        return mHikerListener.isNight() ? 0xFF121212 : 0xFFFFFFFF;
    }

    /**
     * 回到点播、或深浅色变了以后重铺一次；当前不是海阔视图（原生列表/WebHome）就复位。
     *
     * <p>宿主底栏是全局导航，只有「点播选中 + 海阔视图可见」才该铺；其余位置由
     * {@code HomeActivity.setHikerBackdrop} 的 active 判据挡掉。
     */
    public void syncHikerBackdrop() {
        if (mBinding == null) return;
        applyContentBackdrop(isHikerVisible() || isWebHomeVisible());
    }

    /**
     * 首页返回键先问海阔视图。
     *
     * <p>面板自己逐层退（页面里的浮层 → 上一页 → …），退到根时回调 {@link #onHikerExit()}，
     * 那一次交回首页走退出流程。
     *
     * @return true 表示这次返回已经被海阔视图消费
     */
    public boolean onHikerBack() {
        if (!isHikerVisible() || mHiker == null) return false;
        mHiker.back();
        return true;
    }

    /**
     * 页面栈到底了：这一次返回不再由海阔视图消费，交回首页那条既有的返回流程
     * （首页根页面就是「退出 App」，该停的服务、该立的退出标记都在那里）。
     * 直接 finish() 会绕过那套收尾，进程常驻服务还会被系统拉起来。
     */
    private void onHikerExit() {
        HomeActivity activity = homeActivity();
        if (activity == null) return;
        mHikerExitPassthrough = true;
        com.github.catvod.crawler.SpiderDebug.log("hiker", "海阔视图页面栈到底，返回交回首页退出流程");
        activity.getOnBackPressedDispatcher().onBackPressed();
    }

    private final HikerViewPanel.Listener mHikerListener = new HikerViewPanel.Listener() {

        @Override
        public com.fongmi.android.tv.plugin.hiker.HikerViewBridge.Host host() {
            return mHikerHost;
        }

        @Override
        public void onExitRequested() {
            if (getActivity() == null) return;
            getActivity().runOnUiThread(VodFragment.this::onHikerExit);
        }

        @Override
        public boolean isNight() {
            try {
                return (getResources().getConfiguration().uiMode
                        & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                        == android.content.res.Configuration.UI_MODE_NIGHT_YES;
            } catch (Throwable e) {
                return false;
            }
        }
    };

    /** 海阔视图的起播/外跳：和整页形态共用同一套做法，区别只是这里用 Fragment 的身份。 */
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
            // VideoActivity.push 要 FragmentActivity（它要挂结果回调），getActivity() 正好是它。
            final androidx.fragment.app.FragmentActivity activity = getActivity();
            if (activity == null) return;
            activity.runOnUiThread(() -> {
                try {
                    com.fongmi.android.tv.ui.activity.VideoActivity.push(activity,
                            com.fongmi.android.tv.utils.Sniffer.pushPayload(playUrl, headers, name), name);
                } catch (Throwable e) {
                    com.github.catvod.crawler.SpiderDebug.log("hiker", "hikerView 起播失败 url=%s err=%s",
                            com.fongmi.android.tv.utils.Sniffer.pushUrl(url), e.toString());
                    com.fongmi.android.tv.utils.Notify.show(R.string.hiker_view_play_failed);
                }
            });
        }

        @Override
        public void onPlayVod(String vodId, String name, String pic, String episodeUrl) {
            final android.app.Activity activity = getActivity();
            Site home = getHome();
            if (activity == null || home == null) return;
            final String siteKey = home.getKey();
            activity.runOnUiThread(() -> {
                try {
                    com.fongmi.android.tv.ui.activity.VideoActivity.startEpisode(activity, siteKey, vodId, name, pic, "", episodeUrl);
                } catch (Throwable e) {
                    com.github.catvod.crawler.SpiderDebug.log("hiker", "hikerView 起播失败 vod=%s episode=%s err=%s",
                            vodId, episodeUrl, e.toString());
                    com.fongmi.android.tv.utils.Notify.show(R.string.hiker_view_play_failed);
                }
            });
        }

        @Override
        public void onRead(org.json.JSONObject launch) {
            // 正文（小说）交给宿主阅读器：书架、目录、进度、翻章都在那边，与原生视图同一个页面。
            final android.app.Activity activity = getActivity();
            if (activity == null || launch == null) return;
            activity.runOnUiThread(() -> com.fongmi.android.tv.ui.novel.NovelRouter.openHikerReader(activity, launch));
        }

        @Override
        public void onMediaHeaders(org.json.JSONObject header) {
            // 请求头由面板自己存（页面里的图片要按它去代取），这里不用做别的。
        }

        @Override
        public void onToast(String text) {
            if (!TextUtils.isEmpty(text)) com.fongmi.android.tv.utils.Notify.show(text);
        }

        @Override
        public void onExternal(String url) {
            final android.app.Activity activity = getActivity();
            if (TextUtils.isEmpty(url) || activity == null) return;
            try {
                activity.startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(url)));
            } catch (Throwable e) {
                com.fongmi.android.tv.utils.Notify.show(R.string.hiker_view_failed);
            }
        }

        @Override
        public void onExit() {
            onHikerExit();
        }
    };

    private void clearPagerTypes() {
        clearPages();
        mAdapter.setItems(Result.empty());
        setPager();
        mBinding.typeMore.setVisibility(View.GONE);
    }

    public Result getResult() {
        return mResult == null ? new Result() : mResult;
    }

    private void setLogo() {
        AppBranding.applyLogo(mBinding.logo);
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onConfigEvent(ConfigEvent event) {
        if (event.type() == ConfigEvent.Type.VOD) setLogo();
    }

    /**
     * 状态浮层只能被「又一次启动 / 点重试」收掉，而配置可能在别的路径上变得可用：
     * 恢复备份、远程指令切换接口、设置页切换接口、接收推送接口。这些路径发的是
     * {@link RefreshEvent#home()} 而不是 StateEvent，于是用户在这些页面上操作完回到首页，
     * 首页仍顶着那张状态卡，**必须杀进程冷启动才恢复**（用户反馈的"杀进程后重进才行"）。
     *
     * <p>这里把「配置真的可用了」当成收卡的唯一判据：HOME 刷新意味着本 Fragment 马上会
     * 重新加载首页内容，此时若还处在空态/错误态就直接收起，不依赖任何调用方记得收。
     */
    private void dismissStateIfConfigured() {
        if (mBinding.state.getVisibility() != View.VISIBLE) return;
        if (VodConfig.get().getSites().isEmpty()) return;
        hideState();
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onHomeContent(RefreshEvent.HomeContent event) {
        Site site = getHome();
        if (!event.matchesSite(site.getKey())) return;
        if (mWeb != null && mWeb.isVisible()) {
            if (!mWeb.load(site, true)) {
                showNativeContent();
                homeContent();
            }
            return;
        }
        mViewModel.refreshHomeContent(site);
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onRefreshEvent(RefreshEvent event) {
        switch (event.getType()) {
            case HOME:
                dismissStateIfConfigured();
                Site home = getHome();
                if (home != null && HikerViewEntry.enabled(home.getKey())) {
                    // 海阔源整站由规则自己渲染：WebHome 那条加载链路对它不成立，
                    // 先看 mWeb 是否可见会把换到海阔源的请求吃掉（停在原生列表、进不了面板）。
                    if (mWeb != null) mWeb.hide();
                    setTitle();
                    showHikerPage(home);
                    break;
                }
                if (mWeb != null && mWeb.isVisible()) {
                    requestNormalChrome();
                    setTitle();
                    if (!mWeb.load(home, true)) {
                        showNativeContent();
                        homeContent();
                    }
                } else {
                    loadHome();
                }
                break;
            case SIZE:
                if (mWeb != null && mWeb.isVisible()) return;
                homeContent();
                break;
            case CATEGORY:
                if (mWeb != null && mWeb.isVisible()) return;
                if (mAdapter.getItemCount() > 0) getFragment().onRefresh();
                break;
        }
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onStateEvent(StateEvent event) {
        switch (event.type()) {
            case EMPTY:
                // 空态：确实没有内容（与"加载失败"是两件事）。
                // 改动前这里只 hideProgress()，于是首页同样是一片空白。
                hideProgress();
                showEmpty();
                break;
            case PROGRESS:
                hideState();
                showProgress();
                break;
            case CONTENT:
                hideState();
                break;
            case ERROR:
                // 失败不接管整屏：全屏错误态会把顶栏（含内容源切换）一起盖掉，用户既切不了源
                // 也进不去设置，而吐司几秒后消失，页面上没有任何恢复入口。这里只收起转圈与
                // 浮层、回到原生首页，失败原因由吐司提示。
                hideProgress();
                hideState();
                showNativeContent();
                break;
            case NO_CONFIG:
                // 还没配接口：不是失败，所以不给"重试"（它永远不会成功），也不接管首页——
                // 收起状态浮层回到原生内容态，底部导航照常可用；添加接口走既有的
                // 「设置 → 点播」管理面板。
                hideProgress();
                showNoConfig();
                break;
        }
    }

    /**
     * 显示空态：设计文档 §9.9 要求「标题 + 解释 + 一个主动作」。
     *
     * <p>它表达的是"确实没有内容"：标题不用错误色，也没有失败原因。主动作复用
     * {@link #homeContent()}。
     */
    private void showEmpty() {
        mBinding.state.setVisibility(View.VISIBLE);
        mBinding.state.setEmptyContent(
                R.string.home_empty_title,
                R.string.home_empty_description,
                R.string.home_empty_action,
                view -> homeContent());
        mBinding.state.showEmpty();
    }

    /**
     * 还没配接口：这不是失败，也不该由本 Fragment 独占整屏。
     *
     * <p>配置为空时首页仍然是"正常首页"：底部导航（点播/设置）照常可用，只是没有内容。
     * 状态浮层只留给"确实没有内容"（EMPTY），不用来接管配置加载失败。
     */
    private void showNoConfig() {
        hideState();
        showNativeContent();
    }

    /** 收起状态浮层，回到正常内容。 */
    private void hideState() {
        mBinding.state.setVisibility(View.GONE);
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onCastEvent(CastEvent event) {
        ReceiveDialog.create().event(event).show(this);
    }

    @Override
    public void setConfig(Config config) {
        VodConfig.load(config, new Callback() {
            @Override
            public void start() {
                showProgress();
                hideContent();
                setTitle();
                setLogo();
            }

            @Override
            public void error(String msg) {
                Notify.dismiss();
                Notify.show(msg);
                showContent();
            }
        });
    }

    @Override
    public void setSite(Site item) {
        VodConfig.get().setHome(item);
    }

    @Override
    public void onItemClick(int position, Class item) {
        if (position < 0 || position >= mAdapter.getItemCount() || mAdapter.get(position) != item) return;
        mBinding.pager.setCurrentItem(position);
        mAdapter.setSelected(position);
    }

    @Override
    public void setFilter(String key, Value value) {
        if (mAdapter.getItemCount() > 0) {
            FolderFragment fragment = getFragment();
            if (fragment != null) fragment.setFilter(key, value);
        }
    }

    @Override
    public boolean canBack() {
        // 海阔视图在场时返回归它：页面浮层 → 页面栈上一层 → 到底了才交回首页退出 App。
        // 面板是异步逐层退的（要等页面答完「有没有浮层」），所以这一次必须算已消费。
        if (mHiker != null && isHikerVisible()) {
            if (mHikerExitPassthrough) {
                // 页面栈已经到底、这一次是「交回首页」的那次重放：直接交给退出流程，
                // 不再往下退分类/退列表页——那几层都被面板盖着，退了也看不见，只像按键失灵。
                mHikerExitPassthrough = false;
                return true;
            } else {
                onHikerBack();
                return false;
            }
        }
        if (mWeb != null && mWeb.handleBack()) return false;
        if (isNativeChromeHidden()) {
            requestNormalChrome();
            return false;
        }
        if (mBinding.pager.getAdapter() == null || mBinding.pager.getAdapter().getCount() == 0) return true;
        if (!getFragment().canBack()) return true;
        getFragment().goBack();
        return false;
    }

    @Override
    public void onDestroyView() {
        requestNormalChrome();
        // 视图销毁就把面板拆掉（WebView 不拆会漏）；会话留着，回来还在原页面。
        destroyHikerPage(false);
        if (mWeb != null) mWeb.destroy();
        followingBadge = null;
        EventBus.getDefault().unregister(this);
        super.onDestroyView();
    }

    @Override
    public void onResume() {
        super.onResume();
        if (mWeb != null) mWeb.onResume();
        updateToolbarMenu();
    }

    @Override
    public void onPause() {
        if (mWeb != null) mWeb.onPause();
        super.onPause();
    }

    @Override
    public void onWebLoading() {
        showProgress();
    }

    @Override
    public void onWebReady() {
        // 页面换了新的一轮，上一轮抽取不论怎么结束的都不该再挡着
        mExtracting = false;
        hideProgress();
        applyWebHomeBackdrop(true);
        // 菜单跟着 WebHome 显隐走：视图设置由站点自己管，这里要把它从工具条上撤掉。
        updateToolbarMenu();
        // 页面就绪后试一次抽取：能抽成原生列表就切过去，抽不成留在网页（先网页、后列表）。
        maybeExtract(false);
    }

    /**
     * 右上角那个浮层按钮：只在网址站上出现，图标按当前是网页还是列表两态。
     *
     * <p>它和筛选漏斗一样是列表区域上的浮层，不占顶栏标题的位置；网页态下也浮在网页之上，
     * 因为 WebView 在布局里排在浮层之前，浮层天然画在它上面。
     */
    private void syncWebModeButton() {
        if (mBinding == null || mBinding.webMode == null) return;
        Site home = getHome();
        boolean show = home != null && WebExtractSpider.matches(home.getApi());
        mBinding.webMode.setVisibility(show ? View.VISIBLE : View.GONE);
        if (!show) return;
        boolean web = isWebHomeVisible();
        mBinding.webMode.setImageResource(web ? R.drawable.ic_web_mode_list : R.drawable.ic_web_mode_web);
        mBinding.webMode.setContentDescription(getString(
                web ? R.string.webhome_mode_to_native : R.string.webhome_mode_to_web));
    }

    /**
     * 网址站「网页 → 原生列表」提升：在同一个 WebView 上读页面结构，抽成就换原生列表。
     *
     * <p>三个不变量：
     * <ol>
     *   <li>WebView 不重建、不 reload —— 只显示/隐藏，回退时页面还停在原处（切换不回首页）；</li>
     *   <li>抽取跑在后台线程，10 秒预算用尽就按当前结果收工，主线程不陪着等；</li>
     *   <li>失败一律静默留在网页，同时把这个站记成「抽不成」，下次进站不再白等一遍。</li>
     * </ol>
     */
    private void maybeExtract(boolean manual) {
        Site home = getHome();
        // 只对网址站（api 就是抽取本身）动手：配置里带的其它 WebHome 站点没有抽取链路，
        // 抽成了也拿不到原生数据，切过去只会是一个空列表。
        // 取值链路以前每个出口都是静默 return，日志里没有一行记录时根本分不清「没触发」还是
        // 「触发后没用」，所以每个出口各留一行 reason，结果那行把 usable 带出来。
        if (home == null || !WebExtractSpider.matches(home.getApi())) {
            com.github.catvod.crawler.SpiderDebug.log("webhome-extract", "skip reason=not-address-site key=%s api=%s", home == null ? "" : home.getKey(), home == null ? "" : home.getApi());
            return;
        }
        if (mExtracting) {
            com.github.catvod.crawler.SpiderDebug.log("webhome-extract", "skip reason=busy key=%s", home.getKey());
            return;
        }
        if (!manual && !WebHomeExtractMode.wantNative(home.getKey())) {
            com.github.catvod.crawler.SpiderDebug.log("webhome-extract", "skip reason=want-native-off key=%s failed=%s view=%s", home.getKey(), String.valueOf(WebHomeExtractMode.failed(home.getKey())), WebHomeExtractMode.lastView(home.getKey()));
            return;
        }
        final String key = home.getKey();
        mExtracting = true;
        com.github.catvod.crawler.SpiderDebug.log("webhome-extract", "start key=%s manual=%s", key, String.valueOf(manual));
        // 取值会走网络（XBPQ 要抓这个站的页面），必须开在后台线程上，别卡住主线程
        new Thread(() -> {
            // 数据源是内置 XBPQ（不是 WebView 里的脚本）：这里只是问它一句「这个站首页有没有条目」
            boolean usable = WebExtractSpider.probe(home);
            com.github.catvod.crawler.SpiderDebug.log("webhome-extract", "result key=%s usable=%s", key, String.valueOf(usable));
            App.post(() -> {
                mExtracting = false;
                if (!isAdded() || getHome() == null || !TextUtils.equals(key, getHome().getKey())) return;
                if (usable) {
                    WebHomeExtractMode.markUsable(key);
                    WebHomeExtractMode.setWantNative(key, true);
                    // 网页留在原处只是隐藏：用户按切换按钮回来时还是这一页
                    if (mWeb != null) mWeb.hide();
                    applyWebHomeBackdrop(false);
                    showNativeContent();
                    homeContent();
                    updateToolbarMenu();
                } else {
                    WebHomeExtractMode.markFailed(key);
                    if (manual) Notify.show(R.string.webhome_extract_failed);
                }
            });
        }, "webhome-extract").start();
    }

    /**
     * 长按两态按钮：先清掉这个站的「抽不成」记忆，再立刻重试一次抽取。
     *
     * <p>只清 failed、不动 want —— 用户在网页态长按就是想再试一把；失败的记忆本来会
     * 让下次进站直接停在网页，清掉后至少这一次是干净的重试。列表态长按没有意义，不处理。
     */
    private boolean retryWebHomeExtract() {
        Site home = getHome();
        if (home == null || !WebExtractSpider.matches(home.getApi())) return false;
        // 列表态长按不做事：吞掉这次长按，免得松手时又被当成普通点击切回网页
        if (!isWebHomeVisible()) return true;
        if (mExtracting) return true;
        WebHomeExtractMode.clearFailed(home.getKey());
        com.github.catvod.crawler.SpiderDebug.log("webhome-extract", "retry key=%s manual=true", home.getKey());
        Notify.show(R.string.webhome_extract_retry);
        maybeExtract(true);
        return true;
    }

    /** 工具条上的两态按钮：网页→列表（试抽取）、列表→网页（原页恢复，不重新加载）。 */
    private void toggleWebMode() {
        Site home = getHome();
        if (home == null || !WebExtractSpider.matches(home.getApi())) return;
        if (isWebHomeVisible()) {
            maybeExtract(true);
            return;
        }
        WebHomeExtractMode.setWantNative(home.getKey(), false);
        if (mWeb == null) return;
        hideNativeContent();
        if (!TextUtils.isEmpty(mWeb.getCurrentUrl())) {
            mWeb.show();
            applyWebHomeBackdrop(true);
            requestNormalChrome();
            setTitle();
            updateToolbarMenu();
            return;
        }
        if (mWeb.load(home)) {
            applyWebHomeBackdrop(true);
            hideNativeContent();
            updateToolbarMenu();
        } else {
            showNativeContent();
            homeContent();
        }
    }

    @Override
    public void onWebError() {
        applyWebHomeBackdrop(false);
        requestNormalChrome();
        showNativeContent();
        homeContent();
    }

    @Override
    public void setToolbar(boolean visible) {
        HomeActivity activity = homeActivity();
        if (activity != null) activity.setWebHomeLegacyToolbar(visible);
        else applyWebHomeChrome(WebHomeChrome.NORMAL);
    }

    @Override
    public void applyDefaultChrome(Site site) {
        HomeActivity activity = homeActivity();
        if (activity != null) activity.applyWebHomeDefaultChrome(site);
    }

    @Override
    public void setChrome(JsonObject payload) {
        HomeActivity activity = homeActivity();
        if (activity != null) activity.setWebHomeChrome(payload);
    }

    @Override
    public void restoreChrome() {
        HomeActivity activity = homeActivity();
        if (activity != null) activity.restoreWebHomeChrome();
    }

    @Override
    public WebHomeViewport getViewport() {
        HomeActivity activity = homeActivity();
        return activity == null ? WebHomeViewport.EMPTY : activity.getWebHomeViewport();
    }

    @Override
    public void openVod() {
        HomeActivity activity = homeActivity();
        if (activity != null) activity.openVod();
    }

    @Override
    public void openSite() {
        SiteDialog.create().change().show(this);
    }

    @Override
    public void openSetting() {
        if (getActivity() instanceof HomeActivity) ((HomeActivity) getActivity()).change(1);
    }

    private void hideNativeContent() {
        mBinding.appBar.setExpanded(true, false);
        boolean hidden = isNativeChromeHidden();
        mBinding.appBar.setVisibility(hidden ? View.GONE : View.VISIBLE);
        setHomeWebTopMargin(hidden ? 0 : mHomeWebTopMargin);
        mBinding.type.setVisibility(View.GONE);
        mBinding.typeMore.setVisibility(View.GONE);
        mBinding.pager.setVisibility(View.GONE);
        mBinding.filter.setVisibility(View.GONE);
        mBinding.link.setVisibility(View.GONE);
        mBinding.top.setVisibility(View.GONE);
        updateToolbarMenu();
    }

    private void showNativeContent() {
        hideHikerPage();
        requestNormalChrome();
        mBinding.type.setVisibility(View.VISIBLE);
        updateTypeMoreVisible();
        mBinding.pager.setVisibility(View.VISIBLE);
        if (mWeb != null) mWeb.hide();
        applyWebHomeBackdrop(false);
        updateToolbarMenu();
    }

    public void applyWebHomeChrome(String mode) {
        mChromeMode = WebHomeChrome.normalize(mode, WebHomeChrome.NORMAL);
        boolean hidden = isNativeChromeHidden();
        mBinding.appBar.setExpanded(true, false);
        mBinding.appBar.setVisibility(hidden ? View.GONE : View.VISIBLE);
        setHomeWebTopMargin(hidden ? 0 : mHomeWebTopMargin);
        updateToolbarMenu();
        if (isWebHomeVisible()) applyWebHomeBackdrop(true);
        if (hidden) {
            mBinding.type.setVisibility(View.GONE);
            mBinding.typeMore.setVisibility(View.GONE);
            mBinding.pager.setVisibility(View.GONE);
            mBinding.filter.setVisibility(View.GONE);
            mBinding.link.setVisibility(View.GONE);
            mBinding.top.setVisibility(View.GONE);
        }
    }

    public void applyWebHomeViewport(WebHomeViewport viewport) {
        if (mWeb != null) mWeb.setViewport(viewport);
    }

    public void openVodHome() {
        homeContent();
    }

    private void setHomeWebTopMargin(int margin) {
        if (mWeb != null) mWeb.setTopMargin(margin);
    }

    private void requestNormalChrome() {
        HomeActivity activity = homeActivity();
        if (activity != null) activity.setWebHomeLegacyToolbar(true);
        else applyWebHomeChrome(WebHomeChrome.NORMAL);
    }

    private boolean isNativeChromeHidden() {
        return WebHomeChrome.hidesNativeChrome(mChromeMode);
    }

    private void syncWebHomeChrome() {
        HomeActivity activity = homeActivity();
        if (activity == null) return;
        applyWebHomeChrome(activity.getWebHomeChromeMode());
        applyWebHomeViewport(activity.getWebHomeViewport());
    }

    private HomeActivity homeActivity() {
        return getActivity() instanceof HomeActivity ? (HomeActivity) getActivity() : null;
    }


    class PageAdapter extends CategoryPagerAdapter {

        public PageAdapter(@NonNull FragmentManager fm) {
            super(fm);
        }

        @NonNull
        @Override
        public Fragment getItem(int position) {
            Class type = mAdapter.get(position);
            return FolderFragment.newInstance(getHome().getKey(), type, 4);
        }

        @Override
        public int getCount() {
            return mAdapter.getItemCount();
        }
    }
}
