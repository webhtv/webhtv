package com.fongmi.android.tv.ui.custom;

import android.os.Handler;
import android.os.Looper;
import android.text.Layout;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.Nullable;
import androidx.media3.common.text.Cue;
import androidx.media3.ui.PlayerView;
import androidx.media3.ui.SubtitleView;

import com.fongmi.android.tv.player.exo.ExoUtil;
import com.fongmi.android.tv.setting.PlayerSetting;

import java.util.Collections;
import java.util.concurrent.atomic.AtomicLong;

public final class LiveSubtitleOverlay {

    private static final float LIVE_BOTTOM_PADDING_FRACTION = SubtitleView.DEFAULT_BOTTOM_PADDING_FRACTION + 0.08f;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final AtomicLong generation = new AtomicLong();
    @Nullable private PlayerView host;
    @Nullable private SubtitleView view;
    private String text = "";

    public void bind(@Nullable PlayerView target) {
        runOnMain(() -> {
            if (target == null) return;
            if (host != target) {
                detachView();
                host = target;
            }
            updateView();
        });
    }

    public void unbind(@Nullable PlayerView target) {
        runOnMain(() -> {
            if (target != null && host != null && host != target) return;
            detachView();
            host = null;
        });
    }

    public void setText(@Nullable String value) {
        long revision = generation.incrementAndGet();
        String normalized = normalize(value);
        runOnMain(() -> {
            if (generation.get() != revision) return;
            text = normalized;
            updateView();
        });
    }

    public void applyStyle() {
        runOnMain(() -> {
            if (view != null) applyStyle(view);
        });
    }

    public void clear() {
        long revision = generation.incrementAndGet();
        runOnMain(() -> {
            if (generation.get() != revision) return;
            text = "";
            detachView();
        });
    }

    private void updateView() {
        if (view == null && !text.isEmpty() && host != null) {
            SubtitleView primary = host.getSubtitleView();
            if (primary == null || !(primary.getParent() instanceof ViewGroup parent)) return;
            int index = parent.indexOfChild(primary);
            if (index < 0) return;
            while (index + 1 < parent.getChildCount() && parent.getChildAt(index + 1) instanceof SubtitleView) {
                index++;
            }
            view = new SubtitleView(host.getContext());
            applyStyle(view);
            view.setFocusable(false);
            view.setClickable(false);
            view.setSaveEnabled(false);
            view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            ViewGroup.LayoutParams original = primary.getLayoutParams();
            ViewGroup.LayoutParams params = original instanceof FrameLayout.LayoutParams lp
                    ? new FrameLayout.LayoutParams(lp)
                    : original != null ? new ViewGroup.LayoutParams(original)
                    : new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            parent.addView(view, index + 1, params);
        }
        if (view == null) return;
        applyStyle(view);
        if (text.isEmpty()) {
            view.setCues(Collections.emptyList());
        } else {
            Cue cue = new Cue.Builder()
                    .setText(text)
                    .setTextAlignment(Layout.Alignment.ALIGN_CENTER)
                    .build();
            view.setCues(Collections.singletonList(cue));
        }
    }

    private void applyStyle(SubtitleView target) {
        target.setStyle(ExoUtil.getCaptionStyle());
        target.setApplyEmbeddedStyles(false);
        target.setApplyEmbeddedFontSizes(false);
        float textSize = PlayerSetting.getSubtitleTextSize();
        target.setFractionalTextSize(textSize > 0f ? textSize : SubtitleView.DEFAULT_TEXT_SIZE_FRACTION);
        target.setBottomPosition(PlayerSetting.getSubtitlePosition());
        target.setBottomPaddingFraction(LIVE_BOTTOM_PADDING_FRACTION);
    }

    private void detachView() {
        if (view == null) return;
        view.setCues(Collections.emptyList());
        if (view.getParent() instanceof ViewGroup parent) parent.removeView(view);
        view = null;
    }

    private void runOnMain(Runnable action) {
        if (Looper.myLooper() == Looper.getMainLooper()) action.run();
        else handler.post(action);
    }

    private static String normalize(@Nullable String value) {
        if (value == null) return "";
        String trimmed = value.trim();
        return trimmed.isEmpty() ? "" : trimmed;
    }
}
