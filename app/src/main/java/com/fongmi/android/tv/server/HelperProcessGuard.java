package com.fongmi.android.tv.server;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.IBinder;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.service.MainProcessService;
import com.github.catvod.crawler.SpiderDebug;

/**
 * 辅助进程的存活守卫：主进程不在了，辅助进程立即结束。
 * <p>
 * 后台任务只允许在主进程存在时运行。这里用绑定而不是轮询：绑定成功即主进程在场；
 * 主进程退出、崩溃或被系统强停时系统会回调断开，子进程收到就 kill 自己。
 * 绑定用 {@code flags=0}（不 AUTO_CREATE），主进程服务没在运行时不会反过来把主进程拉起来。
 * <p>
 * 崩溃页（:error_activity）与崩溃恢复页（:playback_recovery）不装这个守卫——它们本来就是
 * 主进程死掉之后用来展示现场与恢复的，跟着死等于把最后的错误信息也丢掉。
 */
public final class HelperProcessGuard {

    private static final int BIND_RETRY = 3;
    private static final long BIND_RETRY_DELAY_MS = 800;

    private static volatile boolean attached;
    private static volatile boolean exited;

    private static final ServiceConnection CONNECTION = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            // 连上就什么都不用做：主进程在跑，子进程继续干活。
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            exit("main-process-disconnected");
        }

        @Override
        public void onBindingDied(ComponentName name) {
            exit("main-process-binding-died");
        }

        @Override
        public void onNullBinding(ComponentName name) {
            exit("main-process-null-binding");
        }
    };

    private HelperProcessGuard() {
    }

    public static void attach(Context context) {
        if (attached || context == null) return;
        attached = true;
        // 直接用 Application 绑定：:origin 的私有 Context 被 App 重写过，用它 bindService 不可靠。
        Context host = App.get() == null ? context : App.get();
        bind(host, 0);
    }

    private static void bind(Context context, int attempt) {
        if (exited || context == null) return;
        try {
            if (context.bindService(new Intent(context, MainProcessService.class), CONNECTION, 0)) return;
        } catch (Throwable e) {
            SpiderDebug.log("server", "helper bind failed attempt=%d error=%s", attempt, e.toString());
        }
        if (attempt + 1 >= BIND_RETRY) {
            exit("main-process-absent");
            return;
        }
        // 主进程刚启动、锚点服务还没 start 完时会有很短的空窗，给几次重试再判死。
        if (App.get() == null) {
            exit("main-process-absent");
            return;
        }
        App.post(() -> bind(context, attempt + 1), BIND_RETRY_DELAY_MS);
    }

    private static void exit(String reason) {
        if (exited) return;
        exited = true;
        SpiderDebug.log("server", "helper exiting：%s pid=%d", reason, android.os.Process.myPid());
        try {
            Server.get().shutdown();
        } catch (Throwable ignored) {
        }
        android.os.Process.killProcess(android.os.Process.myPid());
        System.exit(0);
    }
}
