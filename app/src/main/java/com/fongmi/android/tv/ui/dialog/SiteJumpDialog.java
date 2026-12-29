package com.fongmi.android.tv.ui.dialog;

import android.app.Activity;
import android.os.Build;

import androidx.appcompat.app.AlertDialog;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.theme.WebHtvAlertDialogBuilder;

/**
 * 「是否跳转到该站点」的询问（main 源集，手机与电视共用）。
 *
 * <p>同一个弹窗同时服务两件事：海阔小程序导入完成后、新建网址站保存完成后。
 * 标题与「跳转」按钮复用海阔小程序那一套；正文由调用方给资源 id —— 海阔那边说「已导入」，
 * 建网址站说「已建好」，同一句型的两种事实，不混用。
 *
 * <p>只有一个站点参数：正负两个按钮的行为由调用方给，因为两条链路的后续不一样
 * （海阔导入后要顺手把首页刷新一次，建网址站后只是切站）。
 */
public final class SiteJumpDialog {

    private SiteJumpDialog() {
    }

    public static void ask(Activity activity, Site site, int messageRes, Runnable onJump, Runnable onStay) {
        if (activity == null || activity.isFinishing() || site == null || isDestroyed(activity)) {
            if (onStay != null) onStay.run();
            return;
        }
        AlertDialog dialog = new WebHtvAlertDialogBuilder(activity)
                .setTitle(R.string.hiker_import_jump_title)
                .setMessage(String.format(activity.getString(messageRes), site.getName()))
                .setPositiveButton(R.string.hiker_import_jump_positive, (d, which) -> {
                    if (onJump != null) onJump.run();
                })
                .setNegativeButton(R.string.dialog_negative, (d, which) -> {
                    if (onStay != null) onStay.run();
                })
                .create();
        // 点外部或系统收回也按「不跳转」处理，与海阔那条一致。
        dialog.setOnCancelListener(d -> {
            if (onStay != null) onStay.run();
        });
        dialog.show();
    }

    private static boolean isDestroyed(Activity activity) {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1 && activity.isDestroyed();
    }
}
