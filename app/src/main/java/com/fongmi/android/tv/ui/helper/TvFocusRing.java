package com.fongmi.android.tv.ui.helper;

import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;

import androidx.appcompat.widget.Toolbar;

import com.fongmi.android.tv.R;

/**
 * 给「Toolbar 的返回箭头」补上遥控聚焦环。
 *
 * <p>Toolbar 的导航按钮是 AppCompat 在内部 new 出来的 AppCompatImageButton，
 * 它的背景固定是 {@code ?attr/selectableItemBackgroundBorderless}：只有触摸按下态，
 * 遥控器把焦点移上去时画面没有任何变化，电视上等于看不见焦点。<p>
 *
 * <p>这个按钮没有对外 id，只能按「Toolbar 里的可点击 ImageView 子 View」去认：
 * 正常 Toolbar 除了导航按钮不会塞别的 ImageView，认到多个就都补上，行为一致。<p>
 *
 * <p>必须放在 setNavigationIcon / setSupportActionBar 之后调用，否则子 View 还没建出来。<p>
 */
public final class TvFocusRing {

    private TvFocusRing() {
    }

    public static void decorateNavigation(Toolbar toolbar) {
        if (toolbar == null) return;
        for (int i = 0; i < toolbar.getChildCount(); i++) {
            View child = toolbar.getChildAt(i);
            if (!isIconButton(child)) continue;
            child.setFocusable(true);
            child.setBackgroundResource(R.drawable.selector_tv_focus_ring);
        }
    }

    private static boolean isIconButton(View view) {
        if (!(view instanceof ImageView)) return false;
        if (!view.isClickable()) return false;
        // Toolbar 里的 Logo / 标题等不是可点击控件；可点击的图标才是导航按钮或自定义动作
        return !(view instanceof ViewGroup);
    }
}
