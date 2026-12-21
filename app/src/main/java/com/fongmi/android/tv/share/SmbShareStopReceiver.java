package com.fongmi.android.tv.share;

import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.github.catvod.crawler.SpiderDebug;

/**
 * 通知栏「停止分享」：停掉前台服务即触发 onDestroy 里的 stopServer，
 * 再撤一次通知，避免部分 ROM 把常驻通知留在状态栏。
 */
public class SmbShareStopReceiver extends BroadcastReceiver {

    public static final String ACTION_STOP = "com.fongmi.android.tv.smb.STOP";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !ACTION_STOP.equals(intent.getAction())) return;
        try {
            SmbShareService.stop(context);
            NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager != null) manager.cancel(SmbShareService.NOTIFY_ID);
            SpiderDebug.log("smb", "share stopped from notification");
        } catch (Throwable e) {
            SpiderDebug.log("smb", "notification stop failed: %s", e.getMessage());
        }
    }
}
