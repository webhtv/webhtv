package com.fongmi.android.tv.service;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;

import androidx.annotation.Nullable;

/**
 * 主进程存活锚点，只为子进程判定“主进程还在不在”。
 * <p>
 * 辅助进程（:node / :origin / :origin_node）用 {@code bindService(..., 0)} 绑定它：
 * 绑定成功说明主进程在；主进程被结束、崩溃或被系统强停时，系统会回调
 * {@code onServiceDisconnected / onBindingDied}，子进程据此立即自毁，
 * 不需要轮询，也不需要猜。主进程由 {@code Server.start()} 成功后 startService 拉起。
 */
public class MainProcessService extends Service {

    private final Binder binder = new Binder();

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }

    /**
     * 不能被系统按 STICKY 重启：这个服务只是存活锚点，重启它等于把已经结束的主进程拉回来。
     */
    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (com.fongmi.android.tv.utils.AppExitGuard.pending()) {
            stopSelf();
            return START_NOT_STICKY;
        }
        return START_NOT_STICKY;
    }
}
