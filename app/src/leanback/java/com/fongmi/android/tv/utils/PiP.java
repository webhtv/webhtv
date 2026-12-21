package com.fongmi.android.tv.utils;

import android.annotation.TargetApi;
import android.app.Activity;
import android.app.PictureInPictureParams;
import android.app.RemoteAction;
import android.content.pm.PackageManager;
import android.graphics.Rect;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.util.Rational;
import android.view.View;

import androidx.annotation.DrawableRes;
import androidx.annotation.StringRes;
import androidx.media3.ui.R;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.event.ActionEvent;
import com.fongmi.android.tv.player.VideoAspectMode;
import com.fongmi.android.tv.receiver.ActionReceiver;
import com.fongmi.android.tv.setting.BackgroundPlaybackPolicy;
import com.fongmi.android.tv.setting.PlayerSetting;

import java.util.ArrayList;
import java.util.List;

public class PiP {

    private PictureInPictureParams.Builder builder;
    private float viewportAspectRatio;

    public static boolean noPiP() {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !App.get().getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE);
    }

    public PiP() {
        if (noPiP()) return;
        this.builder = new PictureInPictureParams.Builder();
    }

    @TargetApi(Build.VERSION_CODES.O)
    private RemoteAction buildRemoteAction(Activity activity, @DrawableRes int icon, @StringRes int title, String action) {
        return new RemoteAction(Icon.createWithResource(activity, icon), activity.getString(title), "", ActionReceiver.getPendingIntent(activity, action));
    }

    private RemoteAction getPlayPauseAction(Activity activity, boolean play) {
        if (play) return buildRemoteAction(activity, R.drawable.exo_icon_pause, R.string.exo_controls_pause_description, ActionEvent.PAUSE);
        return buildRemoteAction(activity, R.drawable.exo_icon_play, R.string.exo_controls_play_description, ActionEvent.PLAY);
    }

    public void update(Activity activity, View view) {
        try {
            if (noPiP()) return;
            Rect rect = new Rect();
            view.getGlobalVisibleRect(rect);
            updateViewportAspectRatio(rect.width(), rect.height());
            builder.setSourceRectHint(rect);
            activity.setPictureInPictureParams(builder.build());
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public void update(Activity activity, boolean play) {
        try {
            if (noPiP()) return;
            List<RemoteAction> actions = new ArrayList<>();
            actions.add(buildRemoteAction(activity, com.fongmi.android.tv.R.drawable.ic_action_audio, R.string.exo_controls_hide, ActionEvent.AUDIO));
            actions.add(getPlayPauseAction(activity, play));
            actions.add(buildRemoteAction(activity, R.drawable.exo_icon_next, R.string.exo_controls_next_description, ActionEvent.NEXT));
            activity.setPictureInPictureParams(builder.setActions(actions).build());
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    /**
     * 按「当前是否真有可显示的画面」设置系统切后台自动画中画。
     *
     * <p>只拦 onUserLeaveHint 不够：Android 12+ 的 autoEnter 一旦被早前的播放设成 true，
     * 之后进后台系统自己就开 PiP。图集/小说这类没有画面的形态必须显式关掉。
     */
    public void setAutoEnterEnabled(Activity activity, boolean enabled) {
        try {
            if (noPiP() || activity == null) return;
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return;
            builder.setAutoEnterEnabled(enabled && BackgroundPlaybackPolicy.shouldUsePictureInPicture(PlayerSetting.getBackground(), false));
            activity.setPictureInPictureParams(builder.build());
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public boolean enter(Activity activity, int width, int height, int scale) {
        return enter(activity, width, height, scale, false);
    }

    public boolean enter(Activity activity, int width, int height, int scale, boolean force) {
        try {
            if (noPiP() || activity.isInPictureInPictureMode() || (!force && !BackgroundPlaybackPolicy.shouldUsePictureInPicture(PlayerSetting.getBackground(), false))) return false;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) builder.setSeamlessResizeEnabled(true);
            float viewportRatio = VideoAspectMode.isValidRatio(viewportAspectRatio) ? viewportAspectRatio : getViewportRatio(activity);
            VideoAspectMode.Spec spec = VideoAspectMode.resolve(scale, viewportRatio, PlayerSetting.getCustomAspectRatio());
            builder.setAspectRatio(spec.hasTargetAspectRatio() ? getRational(spec.targetAspectRatio()) : getRational(width, height));
            return activity.enterPictureInPictureMode(builder.build());
        } catch (Exception e) {
            e.printStackTrace();
            return false;
        }
    }

    private void updateViewportAspectRatio(int width, int height) {
        viewportAspectRatio = width > 0 && height > 0 ? (float) width / height : 0f;
    }

    private float getViewportRatio(Activity activity) {
        View decor = activity.getWindow().getDecorView();
        int width = decor.getWidth();
        int height = decor.getHeight();
        if (width <= 0 || height <= 0) {
            width = activity.getResources().getDisplayMetrics().widthPixels;
            height = activity.getResources().getDisplayMetrics().heightPixels;
        }
        return width > 0 && height > 0 ? (float) width / height : 0f;
    }

    private Rational getRational(float ratio) {
        return getRational(Math.max(1, Math.round(ratio * 10000f)), 10000);
    }

    private Rational getRational(int width, int height) {
        if (width <= 0 || height <= 0) return new Rational(16, 9);
        Rational limitWide = new Rational(239, 100);
        Rational limitTall = new Rational(100, 239);
        Rational rational = new Rational(width, height);
        if (rational.isInfinite()) return new Rational(16, 9);
        if (rational.floatValue() > limitWide.floatValue()) return limitWide;
        if (rational.floatValue() < limitTall.floatValue()) return limitTall;
        return rational;
    }
}
