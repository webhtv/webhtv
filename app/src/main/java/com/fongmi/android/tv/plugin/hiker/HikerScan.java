package com.fongmi.android.tv.plugin.hiker;

import android.app.Activity;
import android.content.Intent;
import android.text.TextUtils;

import com.github.catvod.crawler.SpiderDebug;
import com.fongmi.hiker.service.parser.JSEngine;

/**
 * 海阔规则的扫码入口（main 源集，电视端/手机端共用）。
 *
 * <p>手册 {@code startQRScanPage()} 只是「跳到扫码界面」。宿主两端都有 {@code ScanActivity}，
 * 但它默认把结果交给「远程配对」那套流程（只认 http 开头），跟规则无关。
 * 所以这里用 {@code hikerRaw} 标记走原始结果回传：扫到什么就交回规则，
 * 由规则的动作分发处理，绝不抢宿主自己的扫码用途。
 */
public final class HikerScan {

    private static final String TAG = "hiker";

    /** 待接收结果的回调；同一时刻只允许一个扫码流程。 */
    private static volatile Callback pending;

    private HikerScan() {
    }

    public interface Callback {
        void onResult(String text);
    }

    public static void start(Activity activity) {
        if (activity == null) return;
        pending = text -> {
            SpiderDebug.log(TAG, "扫码结果 len=%d", text == null ? 0 : text.length());
            if (TextUtils.isEmpty(text)) return;
            JSEngine.getInstance().runAction(text);
        };
        try {
            Class<?> clazz = Class.forName("com.fongmi.android.tv.ui.activity.ScanActivity");
            Intent intent = new Intent(activity, clazz);
            intent.putExtra("hikerRaw", true);
            activity.startActivity(intent);
        } catch (Throwable e) {
            pending = null;
            SpiderDebug.log(TAG, "打开扫码界面失败：%s", e.toString());
        }
    }

    /** 由 ScanActivity 在 hikerRaw 模式下回调。 */
    public static boolean deliver(String text) {
        Callback callback = pending;
        pending = null;
        if (callback == null) return false;
        callback.onResult(text);
        return true;
    }
}
