package com.fongmi.android.tv.server.webplayer;

import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.github.catvod.crawler.SpiderDebug;

/**
 * 通知栏里的「停止服务」按钮：不经过 App 界面，直接把开关关掉并停掉前台服务。
 * 开关与通知是两处状态，必须一起改：只 stopService 的话 Prefers 里还是 true，
 * 下次进 App 会显示"已开启"却连不上端口。
 */
public class WebPlayerStopReceiver extends BroadcastReceiver {

    public static final String ACTION_STOP = "com.fongmi.android.tv.webplayer.STOP";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !ACTION_STOP.equals(intent.getAction())) return;
        try {
            WebPlayerState.setEnabled(false);
            WebPlayerService.stop(context);
            NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager != null) manager.cancel(WebPlayerService.NOTIFY_ID);
            SpiderDebug.log("webplayer", "service stopped from notification");
        } catch (Throwable e) {
            SpiderDebug.log("webplayer", "notification stop failed: %s", e.getMessage());
        }
    }
}
