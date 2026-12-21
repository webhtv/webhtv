package com.fongmi.android.tv.ui.custom;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.TextView;

import com.fongmi.android.tv.R;

public final class MetadataCommentsStyle {
    private MetadataCommentsStyle() { }

    public static void tab(TextView view, boolean selected) {
        control(view);
        view.setSelected(selected);
        view.setBackground(background(view.getContext(), true, false));
    }

    public static void action(TextView view) {
        control(view);
        view.setBackground(background(view.getContext(), false, false));
    }

    public static void row(View view) {
        view.setBackground(background(view.getContext(), false, true));
    }

    private static void control(TextView view) {
        Context context = view.getContext();
        view.setMinimumWidth(dp(context, 48));
        view.setMinimumHeight(dp(context, 48));
        view.setPaddingRelative(dp(context, 16), dp(context, 10), dp(context, 16), dp(context, 10));
        view.setGravity(Gravity.CENTER);
        view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        int primary = color(context, com.google.android.material.R.attr.colorOnSurface, R.color.webhtv_color_on_surface);
        int secondary = color(context, com.google.android.material.R.attr.colorOnSurfaceVariant, R.color.webhtv_color_on_surface_variant);
        view.setTextColor(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled}, new int[]{}},
                new int[]{secondary, primary}));
    }

    private static StateListDrawable background(Context context, boolean tab, boolean row) {
        int surface = color(context, com.google.android.material.R.attr.colorSurfaceContainer, R.color.webhtv_color_surface_container);
        int selected = color(context, com.google.android.material.R.attr.colorSurfaceContainerHighest, R.color.webhtv_color_surface_container_highest);
        int focus = color(context, androidx.appcompat.R.attr.colorPrimary, R.color.webhtv_color_primary);
        int outline = color(context, com.google.android.material.R.attr.colorOutlineVariant, R.color.webhtv_color_outline_variant);
        int selectedOutline = color(context, com.google.android.material.R.attr.colorOnSurfaceVariant, R.color.webhtv_color_on_surface_variant);
        StateListDrawable result = new StateListDrawable();
        result.addState(new int[]{-android.R.attr.state_enabled}, shape(context, row ? Color.TRANSPARENT : surface, 0, 0));
        if (tab) result.addState(new int[]{android.R.attr.state_focused, android.R.attr.state_selected}, shape(context, selected, focus, 2));
        result.addState(new int[]{android.R.attr.state_focused}, shape(context, surface, focus, 2));
        result.addState(new int[]{android.R.attr.state_pressed}, shape(context, selected, focus, 2));
        if (tab) result.addState(new int[]{android.R.attr.state_selected}, shape(context, selected, selectedOutline, 1));
        result.addState(new int[]{}, shape(context, row ? Color.TRANSPARENT : surface, row ? 0 : outline, row ? 0 : 1));
        return result;
    }

    private static GradientDrawable shape(Context context, int fill, int stroke, int width) {
        GradientDrawable result = new GradientDrawable();
        result.setColor(fill);
        result.setCornerRadius(dp(context, 12));
        if (width > 0) result.setStroke(dp(context, width), stroke);
        return result;
    }

    static int color(Context context, int attribute, int fallback) {
        TypedValue value = new TypedValue();
        if (context.getTheme().resolveAttribute(attribute, value, true)) {
            if (value.resourceId != 0) return context.getColor(value.resourceId);
            if (value.type >= TypedValue.TYPE_FIRST_COLOR_INT && value.type <= TypedValue.TYPE_LAST_COLOR_INT) return value.data;
        }
        return context.getColor(fallback);
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
