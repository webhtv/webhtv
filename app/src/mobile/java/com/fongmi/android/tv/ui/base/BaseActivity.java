package com.fongmi.android.tv.ui.base;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;

import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.view.DisplayCutout;
import android.view.View;
import android.view.ViewGroup;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.SystemBarStyle;
import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.FragmentActivity;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.Updater;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.theme.ThemeController;
import com.fongmi.android.tv.ui.activity.HomeActivity;
import com.fongmi.android.tv.ui.activity.PlaybackActivity;
import com.fongmi.android.tv.ui.audio.AudioMiniPlayer;
import com.fongmi.android.tv.ui.audio.VideoAudioMiniPlayer;
import com.fongmi.android.tv.ui.custom.CustomWallView;
import com.fongmi.android.tv.utils.ResUtil;
import com.google.android.material.color.DynamicColors;
import com.google.android.material.color.DynamicColorsOptions;

import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import java.lang.ref.WeakReference;

public abstract class BaseActivity extends AppCompatActivity {

    private static WeakReference<BaseActivity> lastBrowser = new WeakReference<>(null);
    private AudioMiniPlayer audioMiniPlayer;
    private VideoAudioMiniPlayer videoAudioMiniPlayer;

    protected abstract ViewBinding getBinding();

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(Setting.wrapDisplay(newBase));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        enableEdgeToEdge();
        enableDynamicColor();
        super.onCreate(savedInstanceState);
        ThemeController.applyFromPreferences(this);
        // getBinding() inflates on every call, so resolve it once: the root that is set as
        // content must be the same instance that initView()/initEvent() configure.
        View content = getBinding().getRoot();
        setContentView(content);
        ThemeController.bindTheme(content);
        audioMiniPlayer = new AudioMiniPlayer(this);
        EventBus.getDefault().register(this);
        initView(savedInstanceState);
        ThemeController.bindTheme(content);
        setBackCallback();
        initEvent();
    }

    @Override
    public void setContentView(View view) {
        super.setContentView(view);
        if (!customWall()) return;
        addCustomWall();
    }

    private void addCustomWall() {
        ((ViewGroup) findViewById(android.R.id.content)).addView(new CustomWallView(this, null).setMotionEnabled(customWallMotion()), 0, new ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT));
    }

    protected FragmentActivity getActivity() {
        return this;
    }

    protected boolean customWall() {
        return true;
    }

    protected boolean customWallMotion() {
        return true;
    }

    protected void initView(Bundle savedInstanceState) {
    }

    protected void initEvent() {
    }

    protected boolean isVisible(View view) {
        return view.getVisibility() == View.VISIBLE;
    }

    protected boolean isGone(View view) {
        return view.getVisibility() == View.GONE;
    }

    protected void setPadding(ViewGroup layout) {
        setPadding(layout, false);
    }

    protected void setPadding(ViewGroup layout, boolean leftOnly) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return;
        DisplayCutout cutout = ResUtil.getDisplay(this).getCutout();
        if (cutout == null) return;
        // 切口必须按所在侧避让：把四边按位或后对称写进左右，会把竖屏的顶部切口高度变成左右内缩，
        // 全屏时控制栏与底部菜单因此整体缩窄，左右露出画面黑边。
        int left = cutout.getSafeInsetLeft();
        int right = leftOnly ? 0 : cutout.getSafeInsetRight();
        layout.setPadding(left, 0, right, 0);
    }

    protected void noPadding(ViewGroup layout) {
        layout.setPadding(0, 0, 0, 0);
    }

    private void setBackCallback() {
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                onBackInvoked();
            }
        });
    }

    private void enableEdgeToEdge() {
        EdgeToEdge.enable(this, SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            getWindow().setStatusBarContrastEnforced(false);
            getWindow().setNavigationBarContrastEnforced(false);
        }
    }

    private void enableDynamicColor() {
        int color = Setting.getDynamicColor();
        if (color != 0) DynamicColors.applyToActivityIfAvailable(this, new DynamicColorsOptions.Builder().setContentBasedSource(color).build());
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onSubscribe(Object o) {
        if (o instanceof RefreshEvent event && (event.getType() == RefreshEvent.Type.LANGUAGE || event.getType() == RefreshEvent.Type.THEME)) recreate();
    }

    protected void onBackInvoked() {
        finish();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (audioMiniPlayer != null) audioMiniPlayer.onResume();
        if (!(this instanceof PlaybackActivity)) {
            lastBrowser = new WeakReference<>(this);
            if (videoAudioMiniPlayer == null) videoAudioMiniPlayer = new VideoAudioMiniPlayer(this);
            videoAudioMiniPlayer.onResume();
        }
        Updater.create().resume(this);
        if (!(this instanceof PlaybackActivity)) {
            // 照搬 hiker：回前台看一眼剪贴板，是海阔小程序分享就问要不要导入
            com.fongmi.android.tv.plugin.hiker.HikerClipboardWatcher.check(this);
        }
    }

    protected void showLastBrowser() {
        BaseActivity browser = lastBrowser.get();
        Class<?> target = browser != null && browser.getTaskId() == getTaskId() && !browser.isDestroyed() && !browser.isFinishing()
                ? browser.getClass() : HomeActivity.class;
        startActivity(new Intent(this, target).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
    }

    @Override
    protected void onPause() {
        if (audioMiniPlayer != null) audioMiniPlayer.onPause();
        if (videoAudioMiniPlayer != null) videoAudioMiniPlayer.onPause();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (audioMiniPlayer != null) audioMiniPlayer.onDestroy();
        if (videoAudioMiniPlayer != null) videoAudioMiniPlayer.onPause();
        EventBus.getDefault().unregister(this);
        super.onDestroy();
    }
}
