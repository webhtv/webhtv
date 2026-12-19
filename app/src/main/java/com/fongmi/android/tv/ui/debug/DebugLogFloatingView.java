package com.fongmi.android.tv.ui.debug;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.theme.ThemeController;
import com.fongmi.android.tv.theme.ThemeTokens;
import com.fongmi.android.tv.utils.ResUtil;
import com.google.android.material.textview.MaterialTextView;

/** In-app draggable & edge-snapping floating debug button (no SYSTEM_ALERT_WINDOW required). */
public final class DebugLogFloatingView extends LinearLayout {

    public interface Listener {
        void onExpand();
        void onDismissRequested();
        void onPositionChanged(boolean rightSide, float yRatio);
    }

    private final View statusDot;
    private final MaterialTextView labelView;
    private final int touchSlop;
    private final int edgeMarginPx;
    private Listener listener;
    private float downRawX;
    private float downRawY;
    private float startX;
    private float startY;
    private boolean dragging;
    private boolean rightSide = true;
    private float yRatio = 0.72f;
    private ValueAnimator snapAnimator;

    public DebugLogFloatingView(Context context) {
        super(context);
        this.touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        this.edgeMarginPx = ResUtil.dp2px(12);
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setBackgroundResource(R.drawable.shape_debug_log_floating);
        setElevation(ResUtil.dp2px(8));
        setPadding(ResUtil.dp2px(12), ResUtil.dp2px(8), ResUtil.dp2px(10), ResUtil.dp2px(8));
        setClickable(true);
        setFocusable(false);
        setFocusableInTouchMode(false);
        setContentDescription(context.getString(R.string.debug_log_floating_desc));

        statusDot = new View(context);
        LinearLayout.LayoutParams dotParams = new LinearLayout.LayoutParams(ResUtil.dp2px(8), ResUtil.dp2px(8));
        dotParams.setMarginEnd(ResUtil.dp2px(6));
        addView(statusDot, dotParams);

        labelView = new MaterialTextView(context);
        labelView.setText(R.string.debug_log_floating_label);
        ThemeTokens tokens = ThemeController.current();
        labelView.setTextColor(tokens.colorOnPrimary());
        labelView.setTextSize(13);
        labelView.setIncludeFontPadding(false);
        addView(labelView);

        MaterialTextView closeView = new MaterialTextView(context);
        closeView.setText("×");
        closeView.setTextColor(tokens.colorOnPrimary());
        closeView.setAlpha(0.85f);
        closeView.setTextSize(15);
        closeView.setGravity(Gravity.CENTER);
        closeView.setIncludeFontPadding(false);
        closeView.setPadding(ResUtil.dp2px(8), 0, ResUtil.dp2px(2), 0);
        closeView.setContentDescription(context.getString(R.string.debug_log_floating_close));
        closeView.setOnClickListener(v -> {
            if (listener != null) listener.onDismissRequested();
        });
        addView(closeView);

        updateRecordingState(true);
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void setAnchor(boolean rightSide, float yRatio) {
        this.rightSide = rightSide;
        this.yRatio = clampRatio(yRatio);
        post(this::applyAnchorPosition);
    }

    public void updateRecordingState(boolean recording) {
        ThemeTokens tokens = ThemeController.current();
        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        dot.setColor(recording ? tokens.colorSuccessContainer() : tokens.colorOutlineVariant());
        statusDot.setBackground(dot);
    }

    private void applyAnchorPosition() {
        ViewGroup parent = (ViewGroup) getParent();
        if (parent == null || parent.getWidth() <= 0 || parent.getHeight() <= 0) return;
        int width = getWidth();
        int height = getHeight();
        if (width <= 0 || height <= 0) return;
        float targetX = rightSide ? Math.max(edgeMarginPx, parent.getWidth() - width - edgeMarginPx) : edgeMarginPx;
        float maxY = Math.max(edgeMarginPx, parent.getHeight() - height - edgeMarginPx);
        float targetY = edgeMarginPx + (maxY - edgeMarginPx) * yRatio;
        setX(targetX);
        setY(clamp(targetY, edgeMarginPx, maxY));
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (!dragging) applyAnchorPosition();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        ViewGroup parent = (ViewGroup) getParent();
        if (parent == null) return super.onTouchEvent(event);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                if (snapAnimator != null) snapAnimator.cancel();
                downRawX = event.getRawX();
                downRawY = event.getRawY();
                startX = getX();
                startY = getY();
                dragging = false;
                return true;
            }
            case MotionEvent.ACTION_MOVE -> {
                float dx = event.getRawX() - downRawX;
                float dy = event.getRawY() - downRawY;
                if (!dragging && (Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop)) {
                    dragging = true;
                }
                if (dragging) {
                    float maxX = Math.max(edgeMarginPx, parent.getWidth() - getWidth() - edgeMarginPx);
                    float maxY = Math.max(edgeMarginPx, parent.getHeight() - getHeight() - edgeMarginPx);
                    setX(clamp(startX + dx, edgeMarginPx, maxX));
                    setY(clamp(startY + dy, edgeMarginPx, maxY));
                }
                return true;
            }
            case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragging) {
                    snapToNearestEdge(parent);
                } else if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                    performClick();
                    if (listener != null) listener.onExpand();
                }
                dragging = false;
                return true;
            }
            default -> {
                return super.onTouchEvent(event);
            }
        }
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    private void snapToNearestEdge(ViewGroup parent) {
        int parentWidth = parent.getWidth();
        int parentHeight = parent.getHeight();
        if (parentWidth <= 0 || parentHeight <= 0) return;
        float centerX = getX() + getWidth() / 2f;
        rightSide = shouldSnapRight(centerX, parentWidth);
        float targetX = rightSide ? Math.max(edgeMarginPx, parentWidth - getWidth() - edgeMarginPx) : edgeMarginPx;
        float maxY = Math.max(edgeMarginPx, parentHeight - getHeight() - edgeMarginPx);
        float spanY = Math.max(1f, maxY - edgeMarginPx);
        yRatio = clampRatio((getY() - edgeMarginPx) / spanY);
        if (listener != null) listener.onPositionChanged(rightSide, yRatio);
        snapAnimator = ValueAnimator.ofFloat(getX(), targetX);
        snapAnimator.setDuration(180);
        snapAnimator.setInterpolator(new DecelerateInterpolator());
        snapAnimator.addUpdateListener(anim -> setX((float) anim.getAnimatedValue()));
        snapAnimator.start();
    }

    static boolean shouldSnapRight(float centerX, int parentWidth) {
        return centerX >= parentWidth / 2f;
    }

    static float clampRatio(float ratio) {
        if (!Float.isFinite(ratio)) return 0.72f;
        return Math.max(0f, Math.min(1f, ratio));
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    public FrameLayout.LayoutParams defaultLayoutParams() {
        return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }
}
