package com.fongmi.android.tv.ui.custom;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.metadata.MetadataCommentRating;

public final class MetadataCommentRatingView extends LinearLayout {
    private final Stars stars;
    private final TextView score;
    private int primaryColor;
    private int secondaryColor;
    private boolean rated;

    public MetadataCommentRatingView(Context context) { this(context, null); }

    public MetadataCommentRatingView(Context context, AttributeSet attrs) {
        super(context, attrs);
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setFocusable(false);
        setClickable(false);
        setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        stars = new Stars(context);
        stars.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        addView(stars, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        score = new TextView(context);
        score.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        score.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        score.setFontFeatureSettings("tnum");
        score.setSingleLine(true);
        score.setFocusable(false);
        score.setClickable(false);
        score.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        addView(score, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        primaryColor = MetadataCommentsStyle.color(context, com.google.android.material.R.attr.colorOnSurface, R.color.webhtv_color_on_surface);
        secondaryColor = MetadataCommentsStyle.color(context, com.google.android.material.R.attr.colorOnSurfaceVariant, R.color.webhtv_color_on_surface_variant);
        bind(0, 10, "");
    }

    public void bind(double rating, int ratingScale, String sourceLabel) {
        MetadataCommentRating value = MetadataCommentRating.of(rating, ratingScale);
        rated = value.isRated();
        stars.halfStars = value.halfStars();
        stars.setVisibility(rated ? VISIBLE : GONE);
        stars.invalidate();
        score.setText(rated ? getContext().getString(R.string.metadata_comments_score_ten, value.scoreText())
                : getContext().getString(R.string.metadata_comments_unrated));
        score.setTextColor(rated ? primaryColor : secondaryColor);
        String description = rated ? getContext().getString(R.string.metadata_comments_rating_description, value.scoreText())
                : getContext().getString(R.string.metadata_comments_unrated);
        String source = sourceLabel == null ? "" : sourceLabel.trim();
        setContentDescription(source.isEmpty() ? description : source + " " + description);
        requestLayout();
    }

    public void setTextColors(int primary, int secondary) {
        primaryColor = primary;
        secondaryColor = secondary;
        score.setTextColor(rated ? primary : secondary);
        stars.outlineColor = secondary;
        stars.invalidate();
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int available = MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED ? Integer.MAX_VALUE
                : MeasureSpec.getSize(widthMeasureSpec) - getPaddingLeft() - getPaddingRight();
        int numberWidth = (int) Math.ceil(score.getPaint().measureText(rated ? "10.0 /10" : score.getText().toString()));
        score.setMinWidth(rated ? numberWidth : 0);
        boolean stack = rated && stars.desiredWidth() + dp(8) + numberWidth > available;
        setOrientation(stack ? VERTICAL : HORIZONTAL);
        setGravity(stack ? Gravity.START : Gravity.CENTER_VERTICAL);
        LayoutParams params = (LayoutParams) score.getLayoutParams();
        params.setMarginStart(rated && !stack ? dp(8) : 0);
        params.setMarginEnd(0);
        params.topMargin = rated && stack ? dp(8) : 0;
        params.resolveLayoutDirection(getLayoutDirection());
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private final class Stars extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private int halfStars;
        private int outlineColor;

        Stars(Context context) {
            super(context);
            setFocusable(false);
            setClickable(false);
            outlineColor = MetadataCommentsStyle.color(context, com.google.android.material.R.attr.colorOnSurfaceVariant, R.color.webhtv_color_on_surface_variant);
        }

        private float size() {
            return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 16, getResources().getDisplayMetrics());
        }

        int desiredWidth() { return (int) Math.ceil(size() * 5 + dp(2) * 4); }

        @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            setMeasuredDimension(resolveSize(desiredWidth(), widthMeasureSpec), resolveSize((int) Math.ceil(size()), heightMeasureSpec));
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float size = Math.min(size(), (getWidth() - dp(2) * 4) / 5f);
            if (size <= 0) return;
            int amber = Color.luminance(primaryColor) > 0.5 ? 0xFFF4B942 : 0xFF946000;
            float stroke = Math.max(1, dp(1));
            for (int star = 0; star < 5; star++) {
                float left = star * (size + dp(2));
                float centerX = left + size / 2;
                float centerY = getHeight() / 2f;
                float radius = (size - stroke * 2) / 2;
                path.reset();
                for (int point = 0; point < 10; point++) {
                    double angle = Math.PI * point / 5 - Math.PI / 2;
                    float r = point % 2 == 0 ? radius : radius * 0.45f;
                    float x = centerX + (float) Math.cos(angle) * r;
                    float y = centerY + (float) Math.sin(angle) * r;
                    if (point == 0) path.moveTo(x, y); else path.lineTo(x, y);
                }
                path.close();
                int filled = Math.min(2, Math.max(0, halfStars - star * 2));
                if (filled > 0) {
                    int save = canvas.save();
                    if (filled == 1) canvas.clipRect(left, 0, centerX, getHeight());
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(amber);
                    canvas.drawPath(path, paint);
                    canvas.restoreToCount(save);
                }
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(stroke);
                paint.setStrokeJoin(Paint.Join.ROUND);
                paint.setColor(filled == 2 ? amber : outlineColor);
                canvas.drawPath(path, paint);
            }
        }
    }
}
