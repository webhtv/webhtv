package com.fongmi.android.tv.ui.activity;

import android.app.PendingIntent;
import android.app.SearchManager;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Process;
import android.text.TextUtils;
import android.view.MenuItem;
import android.view.View;
import android.widget.RelativeLayout;

import androidx.annotation.NonNull;
import androidx.core.content.pm.ShortcutInfoCompat;
import androidx.core.content.pm.ShortcutManagerCompat;
import androidx.core.graphics.ColorUtils;
import androidx.core.graphics.drawable.IconCompat;
import androidx.lifecycle.ViewModelProvider;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.config.LiveConfig;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.api.config.WallConfig;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.databinding.ActivityHomeBinding;
import com.fongmi.android.tv.event.ConfigEvent;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.event.ServerEvent;
import com.fongmi.android.tv.event.StateEvent;
import com.fongmi.android.tv.following.FollowingScheduler;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.lab.LabActivity;
import com.fongmi.android.tv.lab.LabConfig;
import com.fongmi.android.tv.model.SiteViewModel;
import com.fongmi.android.tv.player.Source;
import com.fongmi.android.tv.receiver.ShortcutReceiver;
import com.fongmi.android.tv.server.Server;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.ui.base.BaseActivity;
import com.fongmi.android.tv.ui.custom.FragmentStateManager;
import com.fongmi.android.tv.ui.fragment.SettingEnhanceFragment;
import com.fongmi.android.tv.ui.fragment.SettingAdFragment;
import com.fongmi.android.tv.ui.fragment.SettingAiFragment;
import com.fongmi.android.tv.ui.fragment.SettingDetailFragment;
import com.fongmi.android.tv.ui.fragment.SettingTmdbFragment;
import com.fongmi.android.tv.ui.fragment.SettingDanmakuFragment;
import com.fongmi.android.tv.ui.fragment.SettingFragment;
import com.fongmi.android.tv.ui.fragment.SettingPersonalFragment;
import com.fongmi.android.tv.ui.fragment.SettingPlayerFragment;
import com.fongmi.android.tv.ui.fragment.SettingSubtitleFragment;
import com.fongmi.android.tv.ui.fragment.SubtitleServicesFragment;
import com.fongmi.android.tv.ui.fragment.VodFragment;
import com.fongmi.android.tv.utils.AppExitGuard;
import com.fongmi.android.tv.utils.CrashRestartMode;
import com.fongmi.android.tv.utils.PreviousProcessCrashRecovery;
import com.fongmi.android.tv.utils.FileChooser;
import com.fongmi.android.tv.utils.MobileWindow;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.PermissionUtil;
import com.fongmi.android.tv.utils.Task;
import com.fongmi.android.tv.utils.UrlUtil;
import com.fongmi.android.tv.utils.Util;
import com.fongmi.android.tv.web.WebHomeViewport;
import com.github.catvod.net.OkHttp;
import com.google.android.material.navigation.NavigationBarView;
import com.google.gson.JsonObject;

import java.util.List;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

public class HomeActivity extends BaseActivity implements NavigationBarView.OnItemSelectedListener, WebHomeChromeController.Host {

    public static final String EXTRA_NAV_POSITION = "nav_position";
    private static final String STATE_RETURN_VOD_FROM_ENHANCE = "returnVodFromEnhance";
    private static final String STATE_CURRENT_POSITION = "currentPosition";

    private FragmentStateManager mManager;
    private ActivityHomeBinding mBinding;
    private WebHomeChromeController mChrome;
    /** 海阔视图铺过的底色是否还在；只在「铺过」时才复位，免得洗掉 WebHome 站点自己的 scrim。 */
    private boolean hikerBackdropPainted;
    /** 铺底色实际刷上去的颜色：状态栏要拿它当「真实底色」定图标深浅，透明时才是真透明。 */
    private int hikerBackdropColor = Color.TRANSPARENT;
    /** 底栏原来的着色（selector_nav：未选中写死白色），铺底色时换成深墨，收起时按原样还回去。 */
    private ColorStateList navIconTint;
    private ColorStateList navTextTint;
    private Config mStartupConfig;
    private boolean mStartupActionDone;
    private boolean wideWindow;
    private int currentPosition;
    private boolean returnVodFromEnhance;
    private int subtitleServicesReturnPosition = 2;

    @Override
    protected ViewBinding getBinding() {
        mBinding = ActivityHomeBinding.inflate(getLayoutInflater());
        navIconTint = mBinding.navigation.getItemIconTintList();
        navTextTint = mBinding.navigation.getItemTextColor();
        return mBinding;
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        checkAction(intent);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        setTheme(R.style.Theme_App);
        super.onCreate(savedInstanceState);
        // 界面真起来了，说明是用户主动打开：清掉上次"用户退出"标记，让常驻服务恢复正常。
        AppExitGuard.clear();
        // 主进程 App.onCreate 里可能因为后台启动限制没起来锚点服务，界面起来后补一次（幂等）。
        Server.get().start();
        Server.startAnchor();
    }

    @Override
    protected void initView(Bundle savedInstanceState) {
        new ViewModelProvider(this).get(SiteViewModel.class).getAction().observe(this, result -> Notify.show(result.getMsg()));
        wideWindow = MobileWindow.isWide(this);
        returnVodFromEnhance = savedInstanceState != null && savedInstanceState.getBoolean(STATE_RETURN_VOD_FROM_ENHANCE);
        currentPosition = savedInstanceState == null ? 0 : savedInstanceState.getInt(STATE_CURRENT_POSITION, 0);
        mStartupConfig = Config.vod();
        mChrome = new WebHomeChromeController(this, mBinding, this, savedInstanceState, null);
        mBinding.getRoot().addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> checkWindowShape(right - left, bottom - top));
        mBinding.navigation.setOnItemSelectedListener(this);
        setNavigation();
        PermissionUtil.requestFile(this, allGranted -> PermissionUtil.requestNotify(this));
        FollowingScheduler.ensurePeriodic(this);
        FollowingScheduler.enqueueDueNow(this);
        initFragment(savedInstanceState);
        if (savedInstanceState == null && getIntent().hasExtra(EXTRA_NAV_POSITION)) checkAction(getIntent());
        initConfig();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 从直播/书架/SMB 回到首页时重新铺一次：别的导航上不铺，这里补回来。
        syncHikerBackdrop();
        if (mBinding.navigation.getMenu().findItem(R.id.smb).isVisible() != Setting.isSmbEntryEnabled()
                || mBinding.navigation.getMenu().findItem(R.id.reader).isVisible() != Setting.isReaderEntryEnabled()) setNavigation();
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        outState.putBoolean(STATE_RETURN_VOD_FROM_ENHANCE, returnVodFromEnhance);
        outState.putInt(STATE_CURRENT_POSITION, currentPosition);
        if (mChrome != null) mChrome.save(outState);
        super.onSaveInstanceState(outState);
    }

    @Override
    protected void initEvent() {
        mBinding.navigation.findViewById(R.id.live).setOnLongClickListener(this::addShortcut);
    }

    private void checkAction(Intent intent) {
        PreviousProcessCrashRecovery.checkBeforeConfig(this, () -> handleAction(intent));
    }

    private void handleAction(Intent intent) {
        if (intent.hasExtra(EXTRA_NAV_POSITION)) {
            change(intent.getIntExtra(EXTRA_NAV_POSITION, 0));
            intent.removeExtra(EXTRA_NAV_POSITION);
        } else if (Intent.ACTION_SEND.equals(intent.getAction())) {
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

    private void initFragment(Bundle savedInstanceState) {
        mManager = new FragmentStateManager(mBinding.container, getSupportFragmentManager(), position -> switch (position) {
            case 0 -> VodFragment.newInstance();
            case 1 -> SettingFragment.newInstance();
            case 2 -> SettingPlayerFragment.newInstance();
            case 3 -> SettingEnhanceFragment.newInstance();
            case 4 -> SettingDanmakuFragment.newInstance();
            case 5 -> SettingPersonalFragment.newInstance();
            case 6 -> SettingSubtitleFragment.newInstance();
            case 7 -> SettingTmdbFragment.newInstance();
            case 8 -> SettingAiFragment.newInstance();
            case 9 -> SettingAdFragment.newInstance();
            case 10 -> SettingDetailFragment.newInstance();
            case 11 -> SubtitleServicesFragment.newInstance();
            default -> null;
        });
        if (savedInstanceState == null) change(0);
        else restorePosition(currentPosition);
    }

    private void restorePosition(int position) {
        setNavigation();
        syncNavigationSelection();
        changeFragment(position <= 0 ? 0 : position);
    }

    private void initConfig() {
        PreviousProcessCrashRecovery.checkBeforeConfig(this, this::loadConfig);
    }

    private void loadConfig() {
        if (CrashRestartMode.consume()) {
            checkAction(getIntent());
            StateEvent.empty();
            return;
        }
        VodConfig.get().config(mStartupConfig == null ? Config.vod() : mStartupConfig).load(getCallback());
        LiveConfig.get().init().load();
        WallConfig.get().init();
    }

    private Callback getCallback() {
        return new Callback() {
            @Override
            public void success() {
                checkAction(getIntent());
                runStartupAction();
            }

            /**
             * 还没有配置任何内容源（重置应用、重装或恢复出厂后的首次启动）。
             *
             * <p>这不是失败：没有地址可请求、没有失败原因、重试也永远不会成功。改动前
             * {@code BaseConfig} 把它当 {@code error("")} 抛出来，首页便显示「内容源加载失败 /
             * 重试」——一个不存在的故障加一个点了没用的按钮。这里改发「未配置」状态：
             * 不接管首页，由 {@code VodFragment} 收起状态浮层、保留底部导航；添加接口仍走
             * 既有的「设置 → 点播」管理面板（{@code HistoryDialog} 的「添加」）。
             */
            @Override
            public void noConfig() {
                resetVodChrome();
                checkAction(getIntent());
                StateEvent.noConfig();
            }

            @Override
            public void error(String msg) {
                resetVodChrome();
                checkAction(getIntent());
                runStartupAction();
                // 失败发 ERROR（带原因），不发 EMPTY（EMPTY 现在渲染全屏空态）：消费方收到
                // ERROR 只收起浮层与转圈、回到原生首页，顶栏与切换内容源照常可用，失败由吐司提示。
                StateEvent.error(msg);
                Notify.show(msg);
            }
        };
    }

    private void runStartupAction() {
        if (mStartupActionDone) return;
        mStartupActionDone = true;
        switch (Setting.getDefaultLaunch()) {
            case Setting.DEFAULT_LAUNCH_LIVE:
                openLive();
                break;
            case Setting.DEFAULT_LAUNCH_RECENT:
                List<History> history = History.get();
                if (!history.isEmpty()) {
                    History first = history.get(0);
                    // 和点击历史走同一分流：本地小说回阅读器，视频才走播放器，
                    // 在线小说也要先交给 NovelRouter，不能直接 startFullscreen。
                    HistoryResumeCoordinator.open(this, first, () -> VideoActivity.startFullscreen(this, first));
                }
                break;
            default:
                break;
        }
    }

    private void loadLive(String url) {
        LiveConfig.load(Config.find(url, 1), new Callback() {
            @Override
            public void success() {
                openLive();
            }
        });
    }

    private void setNavigation() {
        mBinding.navigation.getMenu().findItem(R.id.vod).setVisible(true);
        mBinding.navigation.getMenu().findItem(R.id.setting).setVisible(true);
        // 底栏固定五项：影视 / 直播 / 书架 / SMB / 设置。实验室只在增强设置里打开，
        // 关注不占底栏；菜单里不再放这两项，避免超过 BottomNavigationView 的项数上限。
        mBinding.navigation.getMenu().findItem(R.id.live).setVisible(LiveConfig.hasUrl());
        MenuItem reader = mBinding.navigation.getMenu().findItem(R.id.reader);
        if (reader != null) reader.setVisible(Setting.isReaderEntryEnabled());
        MenuItem smb = mBinding.navigation.getMenu().findItem(R.id.smb);
        if (smb != null) {
            androidx.core.view.MenuItemCompat.setIconTintList(smb, null);
            smb.setVisible(Setting.isSmbEntryEnabled());
        }
        syncNavigationSelection();
    }

    private boolean openLive() {
        LiveActivity.start(this);
        return false;
    }

    private boolean addShortcut(View view) {
        ShortcutInfoCompat info = new ShortcutInfoCompat.Builder(this, getString(R.string.nav_live)).setIcon(IconCompat.createWithResource(this, R.mipmap.ic_launcher)).setIntent(new Intent(Intent.ACTION_VIEW, null, this, LiveActivity.class)).setShortLabel(getString(R.string.nav_live)).build();
        PendingIntent pendingIntent = PendingIntent.getBroadcast(this, 0, new Intent(this, ShortcutReceiver.class).setAction(ShortcutReceiver.ACTION), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        ShortcutManagerCompat.requestPinShortcut(this, info, pendingIntent.getIntentSender());
        return true;
    }

    public void change(int position) {
        if (position != 3) returnVodFromEnhance = false;
        setNavigationVisible(true);
        if (position < 2) selectNavigation(position);
        else changeFragment(position);
    }

    public void openSubtitleServices(int returnPosition) {
        subtitleServicesReturnPosition = returnPosition;
        change(11);
    }

    public void setNavigationVisible(boolean visible) {
        RelativeLayout.LayoutParams params = (RelativeLayout.LayoutParams) mBinding.container.getLayoutParams();
        if (visible) {
            params.addRule(RelativeLayout.ABOVE, R.id.navigation);
            mBinding.navigation.setVisibility(View.VISIBLE);
        } else {
            params.removeRule(RelativeLayout.ABOVE);
            mBinding.navigation.setVisibility(View.GONE);
        }
        mBinding.container.setLayoutParams(params);
        mBinding.getRoot().requestApplyInsets();
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onConfigEvent(ConfigEvent event) {
        switch (event.type()) {
            case VOD:
                RefreshEvent.home();
                break;
            case COMMON:
                setNavigation();
                break;
            case BOOT:
                LiveActivity.start(this);
                break;
        }
    }


    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onServerEvent(ServerEvent event) {
        if (event.type() == ServerEvent.Type.PUSH) VideoActivity.push(this, event.text(), event.name());
        if (event.type() == ServerEvent.Type.SEARCH) SearchActivity.startFresh(this, event.text());
    }

    @Override
    public boolean onNavigationItemSelected(@NonNull MenuItem item) {
        returnVodFromEnhance = false;
        setNavigationVisible(true);
        if (item.getItemId() == R.id.setting) return changeFragment(1);
        if (item.getItemId() == R.id.vod) {
            boolean changed = changeFragment(0);
            syncHikerBackdrop();
            return changed;
        }
        if (item.getItemId() == R.id.live) {
            setHikerBackdrop(false, Color.TRANSPARENT);
            return openLive();
        }
        if (item.getItemId() == R.id.reader) {
            setHikerBackdrop(false, Color.TRANSPARENT);
            startActivity(new Intent(this, ReaderShelfActivity.class));
            syncNavigationSelection();
            return false;
        }
        if (item.getItemId() == R.id.smb) {
            setHikerBackdrop(false, Color.TRANSPARENT);
            SmbBrowserActivity.start(this);
            syncNavigationSelection();
            return false;
        }
        return false;
    }

    private void selectNavigation(int position) {
        int itemId = position == 0 ? R.id.vod : R.id.setting;
        if (mBinding.navigation.getSelectedItemId() == itemId) changeFragment(position);
        else mBinding.navigation.setSelectedItemId(itemId);
    }

    private void syncNavigationSelection() {
        int itemId = currentPosition == 0 ? R.id.vod : R.id.setting;
        if (mBinding.navigation.getSelectedItemId() == itemId) return;
        mBinding.navigation.setOnItemSelectedListener(null);
        mBinding.navigation.setSelectedItemId(itemId);
        mBinding.navigation.setOnItemSelectedListener(this);
    }

    private boolean changeFragment(int position) {
        boolean changed = mManager.change(position);
        if (changed) currentPosition = position;
        refreshWebHomeChromeLayout();
        // 只要不是点播页，铺的底色就该收回去（设置页、以及从设置页回到点播都由 syncHikerBackdrop 收口）。
        if (position != 0) setHikerBackdrop(false, Color.TRANSPARENT);
        return changed;
    }

    private boolean isSettingSubPageVisible() {
        return mManager.isVisible(2) || mManager.isVisible(3) || mManager.isVisible(4) || mManager.isVisible(5) || mManager.isVisible(6) || mManager.isVisible(7) || mManager.isVisible(8) || mManager.isVisible(9) || mManager.isVisible(10);
    }

    private void refreshWebHomeChromeLayout() {
        if (mChrome != null) mChrome.refreshLayout();
    }

    private void resetVodChrome() {
        if (mChrome != null) mChrome.setLegacyToolbar(true);
    }

    public void applyWebHomeDefaultChrome(Site site) {
        if (mChrome != null) mChrome.applyDefault(site);
    }

    public void setWebHomeChrome(JsonObject payload) {
        if (mChrome != null) mChrome.setChrome(payload);
    }

    public void restoreWebHomeChrome() {
        if (mChrome != null) mChrome.restore();
    }

    public void setWebHomeLegacyToolbar(boolean visible) {
        if (mChrome != null) mChrome.setLegacyToolbar(visible);
    }

    /**
     * 海阔视图铺底色：把这一块内容区的底色刷到状态栏与底部导航条上，不动 WebView 的尺寸。
     *
     * <p>只有「点播选中 + 当前源是海阔视图」时才铺（{@link #isWebHomeChromeActive()}）。切到直播/书架/设置、
     * 换源、切回原生列表时一律按 {@code on=false} 恢复：底色是内容区的延伸，不是外壳主题。
     */
    public void setHikerBackdrop(boolean on, int fallbackColor) {
        boolean paint = on && isWebHomeChromeActive();
        // 只在「自己铺过」时才去清：WebHome 站点可以自带 scrim，那不是这里该洗的。
        if (paint) hikerBackdropPainted = true;
        else if (!hikerBackdropPainted) return;
        else hikerBackdropPainted = false;
        // 站点自己报过系统栏底色就用它（那才是它页面的底色），没报过才用宿主深浅色兜底。
        int color = paint ? resolveBackdropColor(fallbackColor) : Color.TRANSPARENT;
        hikerBackdropColor = color;
        mBinding.navigation.setBackgroundColor(color);
        // 底栏的前景也得跟着底色走：selector_nav 把未选中项写死成白色，浅色页面底色（纯白）上等于看不见。
        // 只在底色确实浅的时候换，深色底色沿用原着色，收起时一律还原，不动别处的主题。
        boolean lightSurface = paint && Color.alpha(color) != 0 && ColorUtils.calculateLuminance(color) > 0.5;
        ColorStateList tint = lightSurface ? navLightInk() : navIconTint;
        mBinding.navigation.setItemIconTintList(tint);
        mBinding.navigation.setItemTextColor(lightSurface ? tint : navTextTint);
        if (mChrome != null) mChrome.setBarScrim(color);
    }

    @Override
    public int webHomeBackdropColor() {
        return hikerBackdropPainted ? hikerBackdropColor : Color.TRANSPARENT;
    }

    /** 铺底色时实际该用的颜色：站点 scrim 优先，没给就用调用方传进来的宿主深浅色。 */
    public int resolveBackdropColor(int fallbackColor) {
        return mChrome == null ? fallbackColor : mChrome.backdropScrim(fallbackColor);
    }

    /**
     * 浅色底上的底栏着色：选中色取主题的 {@code colorPrimary}（不写死），未选中换成深墨。
     *
     * <p>只改未选中那一项：{@code selector_nav} 里它是 {@code @color/white}，浅色底上不可见。
     */
    private ColorStateList navLightInk() {
        // 选中色不去引任何 attr 常量，直接沿用原始 selector_nav 里已经解析好的选中色
        // （它就是 ?attr/colorPrimary）；实在取不到才回落到主题快照的 PRIMARY 槽。
        int accent = 0;
        if (navIconTint != null) accent = navIconTint.getColorForState(new int[]{android.R.attr.state_checked}, 0);
        if (accent == 0) accent = com.fongmi.android.tv.theme.ThemeController.current().colorPrimary();
        return new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{accent, 0x8A000000});
    }

    /** 让点播页按当前状态重铺一次（回到点播、深浅色变化），不是海阔视图就复位。 */
    private void syncHikerBackdrop() {
        if (mManager == null) return;
        if (mManager.getFragment(0) instanceof VodFragment fragment) fragment.syncHikerBackdrop();
    }

    public void openVod() {
        resetVodChrome();
        setNavigationVisible(true);
        mBinding.navigation.setSelectedItemId(R.id.vod);
        VodFragment fragment = (VodFragment) mManager.getFragment(0);
        if (fragment != null) fragment.openVodHome();
    }

    /**
     * 导入后跳到刚导入的站点：只把页面切回点播首页，不再取一次首页。
     *
     * <p>换源那一步（{@code VodConfig.setHome}）已经发过 {@code RefreshEvent.home()}，
     * 这里再走 {@link #openVod()} 就会让同一个站点连取两次（首页闪一下、多一次请求）。
     */
    public void showVodAfterJump() {
        resetVodChrome();
        setNavigationVisible(true);
        mBinding.navigation.setSelectedItemId(R.id.vod);
        changeFragment(0);
    }

    public void openEnhanceFromVod() {
        returnVodFromEnhance = true;
        setNavigationVisible(true);
        changeFragment(3);
    }

    public String getWebHomeChromeMode() {
        return mChrome == null ? "normal" : mChrome.getMode();
    }

    public WebHomeViewport getWebHomeViewport() {
        return mChrome == null ? WebHomeViewport.EMPTY : mChrome.getViewport();
    }

    @Override
    public boolean isWebHomeChromeActive() {
        return mManager != null && mManager.isVisible(0);
    }

    @Override
    public void onWebHomeChromeChanged(String mode) {
        if (mManager == null) return;
        VodFragment fragment = (VodFragment) mManager.getFragment(0);
        if (fragment != null) fragment.applyWebHomeChrome(mode);
    }

    @Override
    public void onWebHomeViewportChanged(WebHomeViewport viewport) {
        if (mManager == null) return;
        VodFragment fragment = (VodFragment) mManager.getFragment(0);
        if (fragment != null) fragment.applyWebHomeViewport(viewport);
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // 深浅色切换已经不在这个回调里了：清单没声明 uiMode，系统会直接重建首页，
        // DayNight 资源、外观、海阔视图一起重新起（跟随系统只有重建才换表）。
        // 这里只剩旋转/尺寸这类「声明了、不重建」的配置：把主题快照和系统栏颜色跟上新配置。
        com.fongmi.android.tv.theme.ThemeController.applyFromPreferences(this);
        if (mChrome != null) mChrome.onConfigurationChanged();
        App.post(this::checkWindowShape, 100);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (mChrome != null) mChrome.onWindowFocusChanged(hasFocus);
    }

    private void checkWindowShape() {
        checkWindowShape(MobileWindow.getWidth(this), MobileWindow.getHeight(this));
    }

    private void checkWindowShape(int width, int height) {
        if (width <= 0 || height <= 0) return;
        boolean wide = width > height;
        if (wideWindow != wide) {
            wideWindow = wide;
            RefreshEvent.home();
        }
    }

    @Override
    protected void onBackInvoked() {
        if (mChrome != null && mChrome.consumeBack()) {
            return;
        } else if (!mBinding.navigation.getMenu().findItem(R.id.vod).isVisible()) {
            setNavigation();
        } else if (returnVodFromEnhance && mManager.isVisible(3)) {
            returnVodFromEnhance = false;
            change(0);
        } else if (mManager.isVisible(11)) {
            change(subtitleServicesReturnPosition);
        } else if (isSettingSubPageVisible()) {
            change(1);
        } else if (mManager.isVisible(1)) {
            change(0);
        } else if (mManager.canBack(0)) {
            // 根页面返回 = 真正退出（与 fish 一致）：先停子进程组件，再停本进程服务，最后结束进程。
            // 顺序不能反——先杀自己，就没人去通知 :node / :origin / :origin_node 停了。
            // 退出不再清理缓存、不再备份：两者都改为冷启动后空闲时段各跑一次（进程常被直接杀掉）。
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
    }

    @Override
    protected void onDestroy() {
        PreviousProcessCrashRecovery.release(this);
        if (mChrome != null) mChrome.destroy();
        LiveConfig.get().clear();
        VodConfig.get().clear("mobile-home-destroy");
        OkHttp.get().clear();
        Source.get().exit();
        Server.get().stop();
        super.onDestroy();
    }
}
