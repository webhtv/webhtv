package com.fongmi.android.tv.ui.custom;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.AppCompatImageView;

/**
 * 看图页用的可缩放图片视图：双指缩放、放大后单指拖动、双击放大/还原。
 *
 * <p>基线永远是「整图 FIT_CENTER」：{@link #baseScale} 由控件尺寸与图片尺寸算出，
 * 缩放范围固定在 baseScale ~ baseScale*{@link #MAX_ZOOM_FACTOR}，手势结束不会缩出黑边、
 * 也不会比屏幕还小。
 *
 * <p>与 ViewPager2 的配合（关键）：{@code ACTION_DOWN} 一律消费，否则本控件拿不到后续的
 * POINTER_DOWN / UP，双指与双击都收不到事件（表现就是「双指不缩放、双击被单击吃掉」）；
 * 未放大时每次 MOVE 把 {@code requestDisallowInterceptTouchEvent} 置回 false，翻页仍由
 * pager 接管（它拦截时会给我们 ACTION_CANCEL，正好打断手势）。
 */
public class ZoomImageView extends AppCompatImageView {

    private static final float MAX_ZOOM_FACTOR = 4f;

    private final Matrix matrix = new Matrix();
    private final float[] values = new float[9];

    private ScaleGestureDetector scaleDetector;
    private GestureDetector tapDetector;

    private float baseScale = 1f;
    private float scale = 1f;
    private float lastX;
    private float lastY;
    private Runnable onTap;
    /** 电视端遥控器只有「点一下」：为 true 时单击就放大/还原，双击不再另做缩放。 */
    private boolean tapTogglesZoom;

    public ZoomImageView(@NonNull Context context) {
        this(context, null);
    }

    public ZoomImageView(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        setScaleType(ScaleType.MATRIX);
        scaleDetector = new ScaleGestureDetector(context, new ScaleListener());
        tapDetector = new GestureDetector(context, new TapListener());
    }

    public void setOnTap(Runnable onTap) {
        this.onTap = onTap;
    }

    public void setTapTogglesZoom(boolean tapTogglesZoom) {
        this.tapTogglesZoom = tapTogglesZoom;
    }

    @Override
    public void setImageBitmap(Bitmap bm) {
        super.setImageBitmap(bm);
        reset();
    }

    @Override
    public void setImageDrawable(@Nullable Drawable drawable) {
        super.setImageDrawable(drawable);
        reset();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        reset();
    }

    /** 回到「整图 FIT_CENTER」。翻页、换图、重新加载都调用它。 */
    public void reset() {
        Drawable drawable = getDrawable();
        if (drawable == null || getWidth() == 0 || getHeight() == 0) {
            baseScale = scale = 1f;
            return;
        }
        float iw = Math.max(drawable.getIntrinsicWidth(), 1);
        float ih = Math.max(drawable.getIntrinsicHeight(), 1);
        baseScale = Math.min(getWidth() / iw, getHeight() / ih);
        scale = baseScale;
        applyCentered(scale);
    }

    private void applyCentered(float target) {
        Drawable drawable = getDrawable();
        if (drawable == null) return;
        float iw = Math.max(drawable.getIntrinsicWidth(), 1);
        float ih = Math.max(drawable.getIntrinsicHeight(), 1);
        matrix.reset();
        matrix.setScale(target, target, 0, 0);
        matrix.postTranslate((getWidth() - iw * target) / 2f, (getHeight() - ih * target) / 2f);
        setImageMatrix(matrix);
    }

    public boolean isZoomed() {
        return scale > baseScale + 0.01f;
    }

    /** 电视端遥控器双击 OK：在放大与整图之间切换。 */
    public void toggleZoom() {
        if (getDrawable() == null) return;
        if (isZoomed()) {
            applyCentered(baseScale);
            scale = baseScale;
            return;
        }
        zoomAt(getWidth() / 2f, getHeight() / 2f, Math.min(baseScale * MAX_ZOOM_FACTOR, baseScale * 2f));
    }

    private void zoomAt(float focusX, float focusY, float target) {
        float applied = target / scale;
        if (Math.abs(applied - 1f) < 0.0001f) return;
        matrix.postScale(applied, applied, focusX, focusY);
        scale = target;
        setImageMatrix(matrix);
        drag(0, 0);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (getDrawable() == null) return super.onTouchEvent(event);
        scaleDetector.onTouchEvent(event);
        tapDetector.onTouchEvent(event);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                lastX = event.getX();
                lastY = event.getY();
                // 未放大时不抢事件：pager 仍能在 MOVE 阶段拦截走翻页
                getParent().requestDisallowInterceptTouchEvent(isZoomed());
                return true;
            case MotionEvent.ACTION_POINTER_DOWN:
                getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (isZoomed() || scaleDetector.isInProgress() || event.getPointerCount() > 1) {
                    getParent().requestDisallowInterceptTouchEvent(true);
                    drag(event.getX() - lastX, event.getY() - lastY);
                    lastX = event.getX();
                    lastY = event.getY();
                } else {
                    getParent().requestDisallowInterceptTouchEvent(false);
                }
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                getParent().requestDisallowInterceptTouchEvent(false);
                return true;
            default:
                return true;
        }
    }

    private void drag(float dx, float dy) {
        matrix.getValues(values);
        float scaleX = values[Matrix.MSCALE_X];
        float transX = values[Matrix.MTRANS_X] + dx;
        float transY = values[Matrix.MTRANS_Y] + dy;
        Drawable drawable = getDrawable();
        float iw = drawable == null ? 0 : drawable.getIntrinsicWidth();
        float ih = drawable == null ? 0 : drawable.getIntrinsicHeight();
        float contentW = iw * scaleX;
        float contentH = ih * scaleX;
        values[Matrix.MTRANS_X] = clamp(transX, getWidth() - contentW, 0);
        values[Matrix.MTRANS_Y] = clamp(transY, getHeight() - contentH, 0);
        matrix.setValues(values);
        setImageMatrix(matrix);
    }

    /** 内容比控件小时居中，比控件大时把边界卡在控件边上。 */
    private static float clamp(float value, float min, float max) {
        if (min > max) return (min + max) / 2f;
        return Math.max(min, Math.min(max, value));
    }

    private class ScaleListener extends ScaleGestureDetector.SimpleOnScaleGestureListener {

        @Override
        public boolean onScale(ScaleGestureDetector detector) {
            float target = Math.max(baseScale, Math.min(baseScale * MAX_ZOOM_FACTOR, scale * detector.getScaleFactor()));
            zoomAt(detector.getFocusX(), detector.getFocusY(), target);
            return true;
        }
    }

    private class TapListener extends GestureDetector.SimpleOnGestureListener {

        @Override
        public boolean onSingleTapConfirmed(@NonNull MotionEvent e) {
            // 电视端：一次点击就是一次缩放，不留给「双击」这套触摸手势。
            if (tapTogglesZoom) {
                toggleZoom();
                return true;
            }
            if (onTap != null) onTap.run();
            return true;
        }

        @Override
        public boolean onDoubleTap(@NonNull MotionEvent e) {
            if (tapTogglesZoom) return true;
            if (isZoomed()) {
                applyCentered(baseScale);
                scale = baseScale;
            } else {
                zoomAt(e.getX(), e.getY(), Math.min(baseScale * MAX_ZOOM_FACTOR, baseScale * 2f));
            }
            return true;
        }
    }
}
