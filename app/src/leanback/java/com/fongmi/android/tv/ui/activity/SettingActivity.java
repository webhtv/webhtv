package com.fongmi.android.tv.ui.activity;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.Updater;
import com.fongmi.android.tv.api.config.LiveConfig;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.api.config.WallConfig;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.bean.Live;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.databinding.ActivitySettingBinding;
import com.fongmi.android.tv.db.AppDatabase;
import com.fongmi.android.tv.setting.ConfigSyncPolicy;
import com.fongmi.android.tv.event.ConfigEvent;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.impl.ConfigListener;
import com.fongmi.android.tv.impl.LiveListener;
import com.fongmi.android.tv.impl.SiteListener;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.ui.base.BaseActivity;
import com.fongmi.android.tv.ui.dialog.AboutDialog;
import com.fongmi.android.tv.ui.dialog.AppearanceDialog;
import com.fongmi.android.tv.ui.dialog.DohDialog;
import com.fongmi.android.tv.ui.dialog.HistoryDialog;
import com.fongmi.android.tv.ui.dialog.LiveDialog;
import com.fongmi.android.tv.ui.dialog.RestoreDialog;
import com.fongmi.android.tv.ui.dialog.BackupProgressDialog;
import com.fongmi.android.tv.ui.dialog.SiteDialog;
import com.fongmi.android.tv.utils.AppVersion;
import com.fongmi.android.tv.cache.CacheCenter;
import com.fongmi.android.tv.cache.CachePolicyStore;
import com.fongmi.android.tv.ui.dialog.CacheManagementDialog;
import com.fongmi.android.tv.utils.FileUtil;
import com.fongmi.android.tv.utils.FocusLoop;
import com.fongmi.android.tv.utils.KeyUtil;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.PermissionUtil;
import com.fongmi.android.tv.utils.ResUtil;
import com.github.catvod.bean.Doh;
import com.github.catvod.net.OkHttp;

import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import java.util.ArrayList;
import java.util.List;

public class SettingActivity extends BaseActivity implements ConfigListener, SiteListener, LiveListener, DohDialog.Listener {

    /**
     * 设置页的焦点网格：一行一个数组，顺序与 activity_setting.xml 的分组顺序一致。
     * 上下左右都按这张表环形跳转，跨组时不会掉进死胡同。
     */
    private static final int[][] FOCUS_GRID = {
            {R.id.vod, R.id.vodHome, R.id.vodHistory},
            {R.id.live, R.id.liveHome, R.id.liveHistory},
            {R.id.wall, R.id.wallDefault, R.id.wallRefresh},
            {R.id.enhance, R.id.player, R.id.danmaku},
            {R.id.ad},
            {R.id.subtitle, R.id.defaultLaunch},
            {R.id.tmdb, R.id.ai},
            {R.id.appearance, R.id.personal},
            {R.id.incognito, R.id.doh},
            {R.id.backup, R.id.restore},
            {R.id.cache, R.id.version}
    };

    private ActivitySettingBinding mBinding;
    private String[] defaultLaunch;

    public static void start(Activity activity) {
        activity.startActivity(new Intent(activity, SettingActivity.class));
    }

    private String getSwitch(boolean value) {
        return getString(value ? R.string.setting_on : R.string.setting_off);
    }

    private int getDohIndex() {
        return Math.max(0, VodConfig.get().getDoh().indexOf(Doh.objectFrom(Setting.getDoh())));
    }

    private String[] getDohList() {
        List<String> list = new ArrayList<>();
        for (Doh item : VodConfig.get().getDoh()) list.add(item.getName());
        return list.toArray(new String[0]);
    }

    @Override
    protected ViewBinding getBinding() {
        return mBinding = ActivitySettingBinding.inflate(getLayoutInflater());
    }

    @Override
    protected void initView(Bundle savedInstanceState) {
        setupFocusNavigation();
        mBinding.vod.requestFocus();
        mBinding.vodUrl.setText(VodConfig.getDesc());
        mBinding.liveUrl.setText(LiveConfig.getDesc());
        setWallText();
        mBinding.versionText.setText(AppVersion.fullName());
        setCacheText();
        setOtherText();
    }


    /**
     * 设置项按视觉顺序重排后，重新串一遍上下左右焦点，并在首尾成环。
     * 纯靠 XML 的 nextFocus 容易在移动控件后指向已不存在/不可见的目标，
     * 出现某几项按遥控器永远选不中，所以这里统一按实际控件顺序设置。
     */
    private void setupFocusNavigation() {
        List<View[]> all = new ArrayList<>();
        all.add(new View[]{mBinding.vod, mBinding.vodUrl, mBinding.vodHome, mBinding.vodHistory});
        all.add(new View[]{mBinding.live, mBinding.liveUrl, mBinding.liveHome, mBinding.liveHistory});
        all.add(new View[]{mBinding.wall, mBinding.wallUrl, mBinding.wallDefault, mBinding.wallRefresh});
        all.add(new View[]{mBinding.enhance, mBinding.player, mBinding.danmaku});
        all.add(new View[]{mBinding.subtitle, mBinding.ad});
        all.add(new View[]{mBinding.detail, mBinding.tmdb});
        all.add(new View[]{mBinding.defaultLaunch, mBinding.ai});
        if (mBinding.language.getVisibility() == View.VISIBLE) all.add(new View[]{mBinding.language});
        all.add(new View[]{mBinding.appearance, mBinding.personal});
        all.add(new View[]{mBinding.incognito, mBinding.doh});
        all.add(new View[]{mBinding.backup, mBinding.restore});
        all.add(new View[]{mBinding.cache, mBinding.version});

        List<View[]> rows = new ArrayList<>();
        for (View[] row : all) {
            List<View> visible = new ArrayList<>();
            for (View view : row) if (view != null && view.getVisibility() == View.VISIBLE) visible.add(view);
            if (!visible.isEmpty()) rows.add(visible.toArray(new View[0]));
        }
        int count = rows.size();
        for (int i = 0; i < count; i++) {
            View[] row = rows.get(i);
            View[] prev = rows.get((i - 1 + count) % count);
            View[] next = rows.get((i + 1) % count);
            for (int j = 0; j < row.length; j++) {
                View view = row[j];
                view.setNextFocusLeftId(j == 0 ? view.getId() : row[j - 1].getId());
                view.setNextFocusRightId(j == row.length - 1 ? view.getId() : row[j + 1].getId());
                view.setNextFocusUpId((i == 0 ? prev[0] : prev[Math.min(j, prev.length - 1)]).getId());
                view.setNextFocusDownId((i == count - 1 ? next[0] : next[Math.min(j, next.length - 1)]).getId());
            }
        }
    }

    private void setOtherText() {
        mBinding.dohText.setText(getDohList()[getDohIndex()]);
        mBinding.incognitoText.setText(getSwitch(Setting.isIncognito()));
        mBinding.defaultLaunchText.setText((defaultLaunch = ResUtil.getStringArray(R.array.select_default_launch))[Setting.getDefaultLaunch()]);
    }

    private void setCacheText() {
        if (!CachePolicyStore.isManagementEnabled()) {
            FileUtil.getCacheSize(new Callback() {
                @Override
                public void success(String result) {
                    if (mBinding != null) mBinding.cacheText.setText(result);
                }
            });
            return;
        }
        mBinding.cacheText.setText(R.string.cache_management_scanning);
        CacheCenter.get().requestSnapshot(false, snapshot -> {
            if (mBinding != null && !isFinishing() && !isDestroyed()) {
                String total = FileUtil.byteCountToDisplaySize(snapshot.totalBytes());
                long quota = snapshot.systemQuotaBytes();
                mBinding.cacheText.setText(quota > 0
                        ? getString(R.string.cache_management_inline, total, FileUtil.byteCountToDisplaySize(quota))
                        : total);
            }
        });
    }

    @Override
    protected void initEvent() {
        mBinding.vod.setOnClickListener(this::onVod);
        mBinding.doh.setOnClickListener(this::setDoh);
        mBinding.live.setOnClickListener(this::onLive);
        mBinding.wall.setOnClickListener(this::onWall);
        mBinding.cache.setOnClickListener(this::onCacheClear);
        // The plain click restores the pre-split one-key clear; the panel moved to the long press.
        // The row stays single-line by user request, so §15.2's "not long-press only" intent is a
        // recorded deviation rather than a printed hint (docs/CACHE-MGMT-01-cache-management-design.md).
        mBinding.cache.setOnLongClickListener(this::onCacheManage);
        mBinding.backup.setOnClickListener(this::onBackup);
        mBinding.enhance.setOnClickListener(this::onEnhance);
        mBinding.detail.setOnClickListener(this::onDetail);
        mBinding.tmdb.setOnClickListener(this::onTmdb);
        mBinding.ai.setOnClickListener(this::onAi);
        mBinding.ad.setOnClickListener(this::onAd);
        mBinding.player.setOnClickListener(this::onPlayer);
        mBinding.danmaku.setOnClickListener(this::onDanmaku);
        mBinding.subtitle.setOnClickListener(this::onSubtitle);
        mBinding.appearance.setOnClickListener(this::onAppearance);
        mBinding.personal.setOnClickListener(this::onPersonal);
        mBinding.restore.setOnClickListener(this::onRestore);
        mBinding.version.setOnClickListener(this::onVersion);
        mBinding.vodHome.setOnClickListener(this::onVodHome);
        mBinding.liveHome.setOnClickListener(this::onLiveHome);
        mBinding.incognito.setOnClickListener(this::setIncognito);
        mBinding.defaultLaunch.setOnClickListener(this::setDefaultLaunch);
        mBinding.vodHistory.setOnClickListener(this::onVodHistory);
        mBinding.liveHistory.setOnClickListener(this::onLiveHistory);
        mBinding.wallDefault.setOnClickListener(this::setWallDefault);
        mBinding.wallRefresh.setOnClickListener(this::setWallRefresh);
        mBinding.wallRefresh.setOnLongClickListener(this::onWallHistory);
    }

    @Override
    public void setConfig(Config config) {
        if (config == null) return;
        String url = config.getUrl();
        if (!TextUtils.isEmpty(url) && url.startsWith("file")) {
            PermissionUtil.requestFile(this, allGranted -> load(config));
        } else {
            load(config);
        }
    }

    private void load(Config config) {
        switch (config.getType()) {
            case 0:
                String previousVodUrl = VodConfig.getUrl();
                VodConfig.load(config, getCallback());
                if (ConfigSyncPolicy.shouldSyncLive(previousVodUrl, LiveConfig.getUrl())) {
                    Config liveConfig = AppDatabase.get().getConfigDao().find(config.getUrl(), 1);
                    if (liveConfig != null) LiveConfig.load(liveConfig, new Callback());
                }
                break;
            case 1:
                LiveConfig.load(config, getCallback());
                break;
            case 2:
                Setting.putWall(0);
                WallConfig.load(config, getCallback());
                break;
        }
    }

    private Callback getCallback() {
        return new Callback() {
            @Override
            public void start() {
                Notify.progress(getActivity());
            }

            @Override
            public void success() {
                Notify.dismiss();
                setCacheText();
            }

            @Override
            public void error(String msg) {
                Notify.dismiss();
                Notify.show(msg);
            }
        };
    }

    @Override
    public void setSite(Site item) {
        VodConfig.get().setHome(item);
    }

    @Override
    public void setLive(Live item) {
        LiveConfig.get().setHome(item);
    }

    private void onVod(View view) {
        HistoryDialog.create().vod().manage().show(this);
    }

    private void onLive(View view) {
        HistoryDialog.create().live().manage().show(this);
    }

    private void onWall(View view) {
        HistoryDialog.create().wall().manage().show(this);
    }

    private void onVodHome(View view) {
        SiteDialog.create().action().show(this);
    }

    private void onLiveHome(View view) {
        LiveDialog.create().action().show(this);
    }

    private void onVodHistory(View view) {
        HistoryDialog.create().vod().show(this);
    }

    private void onLiveHistory(View view) {
        HistoryDialog.create().live().show(this);
    }

    private void onPlayer(View view) {
        SettingPlayerActivity.start(this);
    }

    private void onEnhance(View view) {
        SettingEnhanceActivity.start(this);
    }

    private void onDetail(View view) {
        SettingDetailActivity.start(this);
    }

    private void onTmdb(View view) {
        SettingTmdbActivity.start(this);
    }

    private void onAi(View view) {
        SettingAiActivity.start(this);
    }

    private void onAd(View view) {
        SettingAdActivity.start(this);
    }

    private void onDanmaku(View view) {
        SettingDanmakuActivity.start(this);
    }

    private void onSubtitle(View view) {
        SettingSubtitleActivity.start(this);
    }

    private void onAppearance(View view) {
        AppearanceDialog.show(this);
    }

    private void onPersonal(View view) {
        SettingPersonalActivity.start(this);
    }

    private void onVersion(View view) {
        AboutDialog.show(this, () -> Updater.create().force().start(this));
    }

    /**
     * 菜单键等于「关于」里那颗检查更新按钮：不进弹窗，直接走同一套强制检查更新流程。
     * 方向键在整页范围内按 {@link #FOCUS_GRID} 环形跳转，到边不再卡住。
     */
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.KEYCODE_MENU) {
            if (KeyUtil.isActionUp(event)) Updater.create().force().start(this);
            return true;
        }
        if (FocusLoop.handle(this, FOCUS_GRID, FocusLoop.Mode.BOTH, event)) return true;
        return super.dispatchKeyEvent(event);
    }

    private void setWallDefault(View view) {
        Setting.putWall(Setting.nextDefaultWall());
        Setting.putWallType(0);
        setWallText();
        ConfigEvent.wall();
    }

    private void setWallRefresh(View view) {
        Setting.putWall(0);
        WallConfig.get().load(getCallback());
    }

    private boolean onWallHistory(View view) {
        HistoryDialog.create().wall().show(this);
        return true;
    }

    private void setIncognito(View view) {
        Setting.putIncognito(!Setting.isIncognito());
        mBinding.incognitoText.setText(getSwitch(Setting.isIncognito()));
    }

    private void setDefaultLaunch(View view) {
        int index = (Setting.getDefaultLaunch() + 1) % defaultLaunch.length;
        Setting.putDefaultLaunch(index);
        mBinding.defaultLaunchText.setText(defaultLaunch[index]);
    }

    private void setDoh(View view) {
        DohDialog.create().index(getDohIndex()).show(this);
    }

    @Override
    public void setDoh(Doh doh) {
        OkHttp.dns().setDoh(doh);
        Setting.putDoh(doh.toString());
        mBinding.dohText.setText(doh.getName());
    }

    /**
     * The settings row's plain click: clear every cache at once, the way this row behaved before it
     * opened the cache management panel.
     *
     * <p>The full clean runs in the background and reports itself through a notification without
     * opening the panel; the row re-reads itself when the cleanup publishes its change. With cache
     * management switched off the safe {@link FileUtil#clearCache} path is used, because the panel
     * and its cleanup engine belong to the feature that switch turns off.</p>
     */
    private void onCacheClear(View view) {
        if (!CachePolicyStore.isManagementEnabled()) {
            FileUtil.clearCache(false, new Callback() {
                @Override
                public void success() {
                    setCacheText();
                }
            });
            return;
        }
        CacheManagementDialog.cleanEverything();
    }

    /**
     * The settings row's long press: open the cache management panel (graded cleanup, module
     * limits, auto cleanup and the running state).
     *
     * <p>With the plain click now clearing everything this is the panel's only entry. The row stays
     * single-line by user request, so the gesture is not printed under the title and the panel is
     * reached by the long press alone (deviation recorded in
     * docs/CACHE-MGMT-01-cache-management-design.md). With cache management switched off there is
     * no panel to open, so the long press keeps the legacy behaviour and repeats the plain clear.</p>
     */
    private boolean onCacheManage(View view) {
        if (!CachePolicyStore.isManagementEnabled()) {
            onCacheClear(view);
            return true;
        }
        CacheManagementDialog.show(this);
        return true;
    }

    private void onBackup(View view) {
        PermissionUtil.requestFile(this, allGranted -> {
            if (!allGranted) {
                Notify.show(R.string.backup_permission_denied);
                return;
            }
            BackupProgressDialog progress = BackupProgressDialog.open(getSupportFragmentManager(), "备份应用数据");
            AppDatabase.backup(new Callback() {
                @Override
                public void success() {
                    progress.finish();
                    Notify.show(R.string.backup_success);
                }

                @Override
                public void error() {
                    progress.finish();
                    Notify.show(R.string.backup_fail);
                }
            }, progress::update);
        });
    }

    private void onRestore(View view) {
        PermissionUtil.requestFile(this, allGranted -> {
            if (!allGranted) {
                Notify.show(R.string.backup_permission_denied);
                return;
            }
            RestoreDialog.create().callback(new Callback() {
                @Override
                public void success() {
                    Notify.show(R.string.restore_success);
                    setOtherText();
                }

                @Override
                public void error() {
                    Notify.show(R.string.restore_fail);
                }
            }).show(this);
        });
    }

    private void initConfig() {
        VodConfig.get().init().load(getCallback());
        LiveConfig.get().init().load();
        WallConfig.get().init().load();
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onConfigEvent(ConfigEvent event) {
        if (event.type() == ConfigEvent.Type.WALL) {
            setWallText();
            return;
        }
        if (event.type() != ConfigEvent.Type.COMMON) return;
        mBinding.vodUrl.setText(VodConfig.getDesc());
        mBinding.liveUrl.setText(LiveConfig.getDesc());
        setWallText();
    }

    /**
     * Re-reads the cache inventory the moment a cleanup (or any other cache mutation) finishes.
     *
     * <p>Without this the settings row kept the pre-cleanup value until the user left the activity
     * and opened it again, because nothing told the row the cache had changed.</p>
     */
    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onRefreshEvent(RefreshEvent event) {
        if (event.getType() != RefreshEvent.Type.CACHE) return;
        if (mBinding == null || isFinishing() || isDestroyed()) return;
        setCacheText();
    }

    private void setWallText() {
        mBinding.wallUrl.setText(Setting.getWallDesc(WallConfig.getDesc()));
    }

}
