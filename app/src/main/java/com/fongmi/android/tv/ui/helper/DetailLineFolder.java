package com.fongmi.android.tv.ui.helper;

import android.app.Activity;
import android.text.Layout;
import android.text.Selection;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.StaticLayout;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.ClickableSpan;
import android.view.View;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.theme.WebHtvAlertDialogBuilder;
import com.fongmi.android.tv.ui.custom.CustomMovement;
import com.fongmi.android.tv.utils.ResUtil;

/**
 * 演员/导演行折叠显示：按控件宽度裁剪，末尾留一个可点的省略号，点它弹窗看完整名单。
 *
 * <p>选择弹窗而不是行内展开，是因为行内展开会把下面的简介/线路/选集整体往下推；
 * 省略号是真实字符（不是 ellipsize 画出来的），所以手机能点、遥控器也能在它上面按确认键。
 * 原文本里的源站超链接 span 原样保留，点名字仍然走跳转，不会被省略号抢走。
 */
public final class DetailLineFolder {

    private DetailLineFolder() {
    }

    /** 在写入完整文本后调用：把完整文本留在 tag 上，之后折叠都从这个原文重建。 */
    public static void remember(TextView view) {
        view.setTag(R.id.tag_full_detail_line, view.getText());
    }

    /** 折叠成 maxLines 行；放得下就原样显示，放不下就裁剪并追加可点的省略号。 */
    public static void collapse(TextView view, int maxLines, boolean director) {
        CharSequence full = (CharSequence) view.getTag(R.id.tag_full_detail_line);
        if (full == null || view.getWidth() <= 0) return;
        view.setSingleLine(maxLines == 1);
        view.setMaxLines(maxLines);
        view.setEllipsize(null);
        view.setText(fit(view, full, maxLines, director), TextView.BufferType.SPANNABLE);
        CustomMovement.bind(view);
        view.setOnFocusChangeListener((v, focused) -> {
            if (focused) selectFirst((TextView) v);
        });
        // 换源/切集刷新会重设文本，选区随之清空；焦点还在这行时要补回来，否则按 OK 又变没反应
        if (view.hasFocus()) selectFirst(view);
    }

    /** 焦点进入这一行时默认选中第一个名字：按 OK 直接跳转，按右键才往后面的名字和省略号走。 */
    private static void selectFirst(TextView view) {
        if (!(view.getText() instanceof Spannable text)) return;
        int a = Selection.getSelectionStart(text);
        int b = Selection.getSelectionEnd(text);
        if (Math.min(a, b) >= 0 && a != b) return;
        int start = Integer.MAX_VALUE;
        int end = 0;
        for (ClickableSpan span : text.getSpans(0, text.length(), ClickableSpan.class)) {
            int from = text.getSpanStart(span);
            if (from < start) {
                start = from;
                end = text.getSpanEnd(span);
            }
        }
        if (start == Integer.MAX_VALUE) return;
        Selection.setSelection(text, start, end);
    }

    private static CharSequence fit(TextView view, CharSequence full, int maxLines, boolean director) {
        int width = available(view);
        if (width <= 0 || full.length() == 0) return full;
        if (layout(view, full, width).getLineCount() <= maxLines) return full;
        // 二分找"加上省略号后仍不超过 maxLines 行"的最长前缀，避免每次 setText 都线性测量
        int lo = 0;
        int hi = full.length();
        while (lo < hi) {
            int mid = (lo + hi + 1) / 2;
            if (measuredLines(view, full, mid, maxLines, width)) lo = mid;
            else hi = mid - 1;
        }
        int cut = snapToName(full, lo);
        // 去掉名字之间剩下的分隔符，让省略号紧跟在最后一个名字后面
        while (cut > 0 && isSeparator(full.charAt(cut - 1))) cut--;
        // 但别把“演员：”这类标签也去掉：连第一个名字都放不下时保留标签 + 省略号
        int label = labelEnd(full);
        if (cut < label) cut = label;
        SpannableStringBuilder builder = new SpannableStringBuilder(full, 0, cut);
        builder.append("…");
        builder.setSpan(new ClickableSpan() {
            @Override public void onClick(@NonNull View widget) {
                if (widget.getContext() instanceof Activity activity) {
                    show(activity, full, director);
                }
            }
        }, builder.length() - 1, builder.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return builder;
    }

    private static boolean measuredLines(TextView view, CharSequence text, int end, int maxLines, int width) {
        SpannableStringBuilder probe = new SpannableStringBuilder(text, 0, end);
        probe.append("…");
        return layout(view, probe, width).getLineCount() <= maxLines;
    }

    private static Layout layout(TextView view, CharSequence text, int width) {
        TextPaint paint = view.getPaint();
        return StaticLayout.Builder.obtain(text, 0, text.length(), paint, width)
                .setIncludePad(false)
                .setBreakStrategy(view.getBreakStrategy())
                .setHyphenationFrequency(view.getHyphenationFrequency())
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .build();
    }

    private static int available(TextView view) {
        return view.getWidth() - view.getPaddingLeft() - view.getPaddingRight();
    }

    /** 裁剪点若落在某个名字中间，退回到这个名字的开头：宁可少显示一个，也不露出半个名字。 */
    private static int snapToName(CharSequence text, int cut) {
        if (cut <= 0 || !(text instanceof Spanned)) return cut;
        for (ClickableSpan span : ((Spanned) text).getSpans(0, text.length(), ClickableSpan.class)) {
            int start = ((Spanned) text).getSpanStart(span);
            int end = ((Spanned) text).getSpanEnd(span);
            if (cut > start && cut < end) return start;
        }
        return cut;
    }

    private static boolean isSeparator(char c) {
        return "，,、/|·:：;； \u3000".indexOf(c) >= 0;
    }

    /** 第一个可点击名字之前的标签长度（“演员：”），裁剪不能越过它。 */
    private static int labelEnd(CharSequence text) {
        if (!(text instanceof Spanned)) return 0;
        int label = 0;
        for (ClickableSpan span : ((Spanned) text).getSpans(0, text.length(), ClickableSpan.class)) {
            int start = ((Spanned) text).getSpanStart(span);
            if (start > 0) label = label == 0 ? start : Math.min(label, start);
        }
        return label;
    }

    private static void show(Activity activity, CharSequence full, boolean director) {
        TextView text = new TextView(activity);
        text.setTextSize(15);
        text.setText(full, TextView.BufferType.SPANNABLE);
        text.setMovementMethod(CustomMovement.getInstance());
        // 电视上方向键要先能进到这段文本，才能在名字/其余内容之间移动
        text.setFocusable(true);
        text.setFocusableInTouchMode(false);
        text.setOnFocusChangeListener((v, focused) -> {
            if (focused) selectFirst((TextView) v);
        });
        int horizontal = ResUtil.dp2px(20);
        text.setPadding(horizontal, ResUtil.dp2px(8), horizontal, ResUtil.dp2px(8));
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(text);
        new WebHtvAlertDialogBuilder(activity, R.style.ThemeOverlay_WebHTV_Dialog)
                .setTitle(activity.getString(director ? R.string.detail_director_all : R.string.detail_actor_all))
                .setView(scroll)
                .setPositiveButton(android.R.string.ok, null)
                .create()
                .show();
    }
}
