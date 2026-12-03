package com.fongmi.android.tv.ui.activity;

import android.content.Context;
import android.content.Intent;

import com.fongmi.android.tv.setting.Setting;

/**
 * 首页入口选择：应用内「回首页」按当前设定的布局直接进对应 Activity。
 *
 * <p>早期版本让启动器别名指向一个转发 Activity，用来避开冷启动时多初始化一套首页；
 * 但在 Android 14 电视上出现点图标完全没反应，因此别名回到原来的 HomeActivity，
 * 这里只保留一个静态工具方法，供应用内跳转使用。</p>
 */
public final class HomeEntryActivity {

    private HomeEntryActivity() {
    }

    /**
     * 应用内回首页：直接指向当前设定的首页布局，不再经过转发层。
     */
    public static Intent intent(Context context) {
        Class<?> target = Setting.isHomeClassicLayout() ? HomeClassicActivity.class : HomeActivity.class;
        return new Intent(context, target);
    }
}
