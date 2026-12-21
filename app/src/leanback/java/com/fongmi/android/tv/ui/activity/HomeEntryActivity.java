package com.fongmi.android.tv.ui.activity;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.setting.Setting;
import com.github.catvod.crawler.SpiderDebug;

/**
 * 首页入口（启动器别名指向这里）。
 *
 * <p>按当前设定的布局交给真正的首页：定制布局落到 {@link HomeClassicActivity}，原生布局落到
 * {@link HomeActivity}。本类不建界面、不加载配置。</p>
 *
 * <p>转交采用"逐级尝试 + 自证结果"，不靠事后猜：每次尝试后等 600ms 看本页有没有被目标页盖住
 * （onStop 即目标已入栈），没盖住就换下一种启动方式，并把 attempt / kind / 结果一起落日志。
 * 三种方式全失败时直接拉起原生首页（带 force_native）保证界面一定出现，不会出现"闪一下退出"。</p>
 */
public class HomeEntryActivity extends Activity {

    /** 单次尝试后等目标页起来的观察窗口。 */
    private static final long SETTLE_MS = 1200;
    /** 整个转交流程的总兜底，超时也要收掉本页。 */
    private static final long FINISH_FALLBACK_MS = 6000;

    private boolean mHandedOff;
    /** 目标页已经盖住本页（onStop 到达），说明该次尝试真的生效了。 */
    private boolean mCovered;
    private int mAttempt;

    private final Runnable mFinishFallback = () -> {
        if (!isFinishing() && !isDestroyed()) {
            SpiderDebug.log("startup", "home entry finish fallback attempt=%d covered=%s", mAttempt, String.valueOf(mCovered));
            finish();
        }
    };

    private final Runnable mCheckAttempt = () -> {
        if (isFinishing() || isDestroyed() || mCovered) return;
        SpiderDebug.log("startup", "home entry attempt=%d not-covered", mAttempt);
        if (mAttempt >= 3) {
            // 三种启动方式都没把目标页拉起来：至少把原生首页拉起来，别让用户面对黑屏。
            SpiderDebug.log("startup", "home entry all attempts failed, fallback native");
            try {
                startActivity(new Intent(this, HomeActivity.class).putExtra(HomeActivity.EXTRA_FORCE_NATIVE, true));
            } catch (Throwable e) {
                SpiderDebug.log("startup", "home entry fallback native failed type=%s msg=%s", e.getClass().getSimpleName(), String.valueOf(e.getMessage()));
            }
            return;
        }
        attempt();
    };

    /**
     * 应用内回首页：直接指向当前设定的首页布局，不经过本类。
     */
    public static Intent intent(Context context) {
        Class<?> target = Setting.isHomeClassicLayout() ? HomeClassicActivity.class : HomeActivity.class;
        return new Intent(context, target);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 转交不放在 onCreate：此刻本页还不可见，Android 10+ 对"从不可见界面发起 Activity 启动"
        // 会按后台启动处理（MIUI 更严），被拦时 startActivity 不抛异常、目标页连日志都没有。
    }

    @Override
    protected void onPostResume() {
        super.onPostResume();
        if (mHandedOff) return;
        mHandedOff = true;
        App.post(mFinishFallback, FINISH_FALLBACK_MS);
        attempt();
    }

    /** 按顺序尝试三种启动方式，每种的差异都是可验证的假设：干净 Intent / 继承启动器 Intent / 带 NEW_TASK。 */
    private void attempt() {
        mAttempt++;
        Class<?> target = target();
        String kind;
        Intent intent;
        switch (mAttempt) {
            case 1:
                // 假设 A：继承来的启动器 Intent（带 NEW_TASK|RESET_TASK_IF_NEEDED）是干扰项，先试干净 Intent。
                kind = "clean";
                intent = new Intent(this, target);
                break;
            case 2:
                // 假设 B：目标页不接受"非启动器来源"的启动，走回原样拷贝。
                kind = "copy-launcher";
                intent = new Intent(getIntent()).setClass(this, target);
                break;
            default:
                // 假设 C：进程内 task 归属导致目标被并入已存在的任务，显式 NEW_TASK 再试一次。
                kind = "new-task";
                intent = new Intent(this, target).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                break;
        }
        SpiderDebug.log("startup", "home entry attempt=%d kind=%s target=%s", mAttempt, kind, target.getSimpleName());
        try {
            startActivity(intent);
            overridePendingTransition(0, 0);
        } catch (Throwable e) {
            SpiderDebug.log("startup", "home entry attempt=%d kind=%s failed type=%s msg=%s", mAttempt, kind, e.getClass().getSimpleName(), String.valueOf(e.getMessage()));
        }
        App.post(mCheckAttempt, SETTLE_MS);
    }

    @Override
    protected void onStop() {
        super.onStop();
        // 目标首页已经把本页盖住，说明它真的起来了，这时候退出最安全。
        mCovered = true;
        if (!isFinishing()) {
            SpiderDebug.log("startup", "home entry covered attempt=%d, finish entry", mAttempt);
            finish();
        }
    }

    @Override
    protected void onDestroy() {
        App.post(mFinishFallback, -1);
        App.post(mCheckAttempt, -1);
        super.onDestroy();
    }

    private Class<?> target() {
        return Setting.isHomeClassicLayout() ? HomeClassicActivity.class : HomeActivity.class;
    }
}
