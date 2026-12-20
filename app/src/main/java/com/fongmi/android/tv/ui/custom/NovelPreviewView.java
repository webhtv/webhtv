package com.fongmi.android.tv.ui.custom;

import android.content.Context;
import android.graphics.Color;
import android.os.Build;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.utils.ResUtil;

/**
 * 播放页「预览小窗」里的小说正文预览（与 {@link PictureView} 同构）。
 *
 * <p>小说内容同样不该交给视频播放器：一条「小说线路」的每一集是一章正文，走播放器只会得到
 * 转圈、进度条和「准备播放」。这里直接在窗口里把正文排出来（首行缩进、行距、字距按阅读习惯），
 * 点小窗进全屏阅读器按屏宽重新排版。
 */
public class NovelPreviewView extends FrameLayout {

    private final ScrollView scroll;
    private final TextView body;
    private final ProgressBar progress;
    private final TextView caption;
    private final int touchSlop;
    private float downX;
    private float downY;
    private long downAt;

    public NovelPreviewView(@NonNull Context context) {
        super(context);
        setBackgroundColor(Color.BLACK);
        setClickable(true);
        setFocusable(true);

        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();

        int padH = ResUtil.dp2px(20);
        int padV = ResUtil.dp2px(16);

        body = new TextView(context);
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        body.setTextColor(0xFFEDEDED);
        body.setLineSpacing(ResUtil.dp2px(6), 1.0f);
        body.setIncludeFontPadding(false);
        // 顶部给角标（第 x / y 章）留出一行高度，否则角标会压在正文第一行上
        body.setPadding(padH, padV + ResUtil.dp2px(26), padH, padV + ResUtil.dp2px(28));
        body.setGravity(Gravity.START);

        scroll = new ScrollView(context);
        scroll.setLayoutParams(new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(OVER_SCROLL_NEVER);
        // 预览只展示、不滚动：滚动会吃掉点击，导致「点小窗没反应」
        scroll.setEnabled(false);
        scroll.setFocusable(false);
        scroll.setClickable(false);
        body.setClickable(false);
        body.setFocusable(false);
        scroll.addView(body);
        addView(scroll);

        progress = new ProgressBar(context);
        progress.setIndeterminate(true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            progress.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(Color.WHITE));
        }
        progress.setLayoutParams(new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        addView(progress);

        caption = new TextView(context);
        caption.setTextSize(13);
        caption.setTextColor(Color.WHITE);
        caption.setIncludeFontPadding(false);
        caption.setBackgroundColor(0x66000000);
        caption.setPadding(ResUtil.dp2px(10), ResUtil.dp2px(4), ResUtil.dp2px(10), ResUtil.dp2px(4));
        LayoutParams captionParams = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START);
        int margin = ResUtil.dp2px(10);
        captionParams.setMargins(margin, margin, margin, margin);
        caption.setLayoutParams(captionParams);
        addView(caption);
    }

    /** 显示正文预览；index 从 0 起，total 为这条线路的章数。 */
    public void bind(String text, String name, int index, int total) {
        caption.setText(describe(name, index, total));
        progress.setVisibility(GONE);
        body.setText(formatted(text));
        scroll.scrollTo(0, 0);
    }

    /** 正在取正文。 */
    public void loading(String name, int index, int total) {
        caption.setText(describe(name, index, total));
        body.setText("");
        progress.setVisibility(VISIBLE);
    }

    /** 取正文失败。 */
    public void error(String name, int index, int total) {
        caption.setText(describe(name, index, total));
        progress.setVisibility(GONE);
        body.setText(R.string.picture_viewer_error);
    }

    /** 把一段正文排成「每段首行缩进两格」的阅读样式，过长时截到段落边界。 */
    public static String formatted(String text) {
        if (TextUtils.isEmpty(text)) return "";
        String source = text.replace("\r\n", "\n").replace('\r', '\n');
        StringBuilder out = new StringBuilder();
        int limit = 1400;
        for (String raw : source.split("\n")) {
            String line = raw.trim();
            if (line.isEmpty()) continue;
            if (out.length() >= limit) break;
            out.append("\u3000\u3000").append(line).append('\n');
        }
        return out.toString().trim();
    }

    private String describe(String name, int index, int total) {
        String position = getContext().getString(R.string.novel_preview_counter, Math.max(index + 1, 1), Math.max(total, 1));
        String title = TextUtils.isEmpty(name) ? position : name + " · " + position;
        return title + "  " + getContext().getString(R.string.novel_preview_fullscreen_hint);
    }

    /**
     * 点击兜底。
     *
     * <p>预览里正文由 ScrollView + TextView 承载，即使把两者都设为不响应触摸，事件仍然先落到它们身上，
     * 父容器的 onClick 有时收不到——用户反馈「点小窗不进全屏」就是这个。这里自己在父容器上判定
     * 「按下到抬起没有滑动」，直接算一次点击。
     */
    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = ev.getX();
                downY = ev.getY();
                downAt = System.currentTimeMillis();
                break;
            case MotionEvent.ACTION_UP:
                if (Math.abs(ev.getX() - downX) < touchSlop && Math.abs(ev.getY() - downY) < touchSlop
                        && System.currentTimeMillis() - downAt < 600) {
                    performClick();
                    return true;
                }
                break;
            default:
                break;
        }
        return super.dispatchTouchEvent(ev);
    }

}
