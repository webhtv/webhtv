package com.fongmi.android.tv.utils;

import com.github.catvod.utils.Prefers;

/**
 * 记录"用户主动退出"这件事，用来挡住系统对 START_STICKY 服务的自动重启。
 * <p>
 * 返回键退出会把常驻服务 stopService + 结束进程，但 ManageService / RemoteAgentService /
 * SmbShareService / LabRuntimeService 都返回 START_STICKY，进程一死系统就把它们重新拉起，
 * 新进程里 Application.onCreate 又会开 HTTP 服务——表现就是"退出了，过一会儿又活了、还没界面"。
 * 这些服务的 onStartCommand 开头读这个标记，命中就 stopSelf 走 START_NOT_STICKY。
 * <p>
 * 标记只在界面真正起来时清除，所以被服务重启拉起的进程不会自己把标记抹掉。
 */
public final class AppExitGuard {

    private static final String KEY = "app_exit_pending";

    private AppExitGuard() {
    }

    public static void mark() {
        Prefers.put(KEY, true);
    }

    public static void clear() {
        if (Prefers.getBoolean(KEY)) Prefers.put(KEY, false);
    }

    public static boolean pending() {
        return Prefers.getBoolean(KEY);
    }
}
