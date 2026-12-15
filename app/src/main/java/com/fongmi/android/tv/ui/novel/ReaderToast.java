package com.fongmi.android.tv.ui.novel;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.fongmi.android.tv.R;

/**
 * 应用内高对比提示。
 *
 * <p>系统 Toast 在部分 ROM/深色主题下是半透明底，正文上方几乎看不清。这里直接在当前
 * Activity 的 content 根布局里放一个实底浮层：深色不透明背景、白色文字、描边和阴影，
 * 不依赖系统 Toast 的主题，也不受 WebView 背景影响。</p>
 */
public final class ReaderToast {

    private static final String TAG = "reader-contrast-toast";

    private ReaderToast() {
    }

    public static void show(Activity activity, CharSequence message) {
        if (activity == null || TextUtils.isEmpty(message)) return;
        activity.runOnUiThread(() -> {
            if (activity.isFinishing() || activity.isDestroyed()) return;
            ViewGroup root = (ViewGroup) activity.findViewById(android.R.id.content);
            if (root == null) return;
            TextView view = find(root);
            if (view == null) {
                view = create(activity);
                view.setTag(TAG);
                FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                params.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
                params.topMargin = dp(activity, 92);
                root.addView(view, params);
            }
            final TextView target = view;
            target.animate().cancel();
            Object old = target.getTag(R.id.reader_toast_timer);
            if (old instanceof Runnable) target.removeCallbacks((Runnable) old);
            target.setText(message);
            target.setVisibility(View.VISIBLE);
            target.setAlpha(0f);
            target.animate().alpha(1f).setDuration(120).start();
            final Runnable hide = () -> {
                target.animate().alpha(0f).setDuration(160)
                        .withEndAction(() -> target.setVisibility(View.GONE)).start();
            };
            target.setTag(R.id.reader_toast_timer, hide);
            target.postDelayed(hide, 1800);
        });
    }

    private static TextView find(ViewGroup root) {
        View child = root.findViewWithTag(TAG);
        return child instanceof TextView ? (TextView) child : null;
    }

    private static TextView create(Activity activity) {
        TextView view = new TextView(activity);
        view.setTextColor(Color.WHITE);
        view.setTextSize(15);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setGravity(Gravity.CENTER);
        view.setPadding(dp(activity, 22), dp(activity, 11), dp(activity, 22), dp(activity, 11));
        view.setMaxWidth(activity.getResources().getDisplayMetrics().widthPixels * 4 / 5);
        view.setElevation(dp(activity, 8));
        GradientDrawable background = new GradientDrawable();
        background.setColor(Color.BLACK);
        background.setCornerRadius(dp(activity, 22));
        background.setStroke(dp(activity, 1), 0x66FFFFFF);
        view.setBackground(background);
        return view;
    }

    private static int dp(Activity activity, int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
