package com.fongmi.android.tv.ui.audio;

import android.app.Activity;
import android.graphics.Rect;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.bumptech.glide.Glide;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.utils.ImgUtil;

import java.lang.ref.WeakReference;
import java.util.function.Consumer;

public final class VideoAudioMiniPlayer {
    private final Activity host;
    private final AudioMiniSession session = AudioMiniSession.INSTANCE;
    private final Runnable refresh = this::render;
    private final ViewTreeObserver.OnGlobalLayoutListener layout = this::updateBounds;
    private final Rect bounds = new Rect();
    private final int[] location = new int[2];
    private final int touchSlop;
    private WeakReference<AudioMiniSession.Owner> displayed = new WeakReference<>(null);
    private AudioMiniSession.Track rendered;
    private ViewGroup content;
    private LinearLayout panel;
    private float downX, downY, startX, startY;
    private float fractionX = 1, fractionY = 1;
    private boolean dragged;

    public VideoAudioMiniPlayer(Activity host) {
        this.host = host;
        touchSlop = ViewConfiguration.get(host).getScaledTouchSlop();
    }

    public void onResume() {
        session.listen(refresh);
    }

    public void onPause() {
        session.unlisten(refresh);
        removePanel();
    }

    private void render() {
        AudioMiniSession.Owner owner = session.owner();
        AudioMiniSession.Track track = owner == null ? null : owner.miniTrack();
        if (track == null || owner != displayed.get()) removePanel();
        if (track == null || track.equals(rendered)) return;
        if (panel == null) attach(owner);
        TextView title = panel.findViewById(R.id.audioMiniTitle);
        TextView artist = panel.findViewById(R.id.audioMiniSubtitle);
        title.setText(track.title());
        artist.setText(track.artist());
        boolean hasArtist = !TextUtils.isEmpty(track.artist());
        artist.setVisibility(hasArtist ? View.VISIBLE : View.GONE);
        String description = hasArtist ? track.title() + ", " + track.artist() : track.title();
        panel.findViewById(R.id.audioMiniInfo).setContentDescription(host.getString(R.string.audio_mini_expand, description));
        ImageButton play = panel.findViewById(R.id.audioMiniPlay);
        play.setImageResource(track.playing() ? androidx.media3.ui.R.drawable.exo_icon_pause : androidx.media3.ui.R.drawable.exo_icon_play);
        play.setContentDescription(host.getString(track.playing() ? R.string.pause : R.string.play));
        setAvailable(R.id.audioMiniPrev, track.previous());
        setAvailable(R.id.audioMiniNext, track.next());
        updateCover(track.artwork());
        rendered = track;
        updateBounds();
    }

    private void attach(AudioMiniSession.Owner owner) {
        displayed = new WeakReference<>(owner);
        content = host.findViewById(android.R.id.content);
        panel = (LinearLayout) LayoutInflater.from(host).inflate(R.layout.view_video_audio_mini_player, content, false);
        bind(R.id.audioMiniInfo, current -> current.miniExpand(host));
        bind(R.id.audioMiniPrev, AudioMiniSession.Owner::miniPrevious);
        bind(R.id.audioMiniPlay, AudioMiniSession.Owner::miniToggle);
        bind(R.id.audioMiniNext, AudioMiniSession.Owner::miniNext);
        bind(R.id.audioMiniClose, AudioMiniSession.Owner::miniClose);
        panel.findViewById(R.id.audioMiniInfo).setOnTouchListener(this::onTouch);
        panel.setOnTouchListener(this::onTouch);
        ViewCompat.setOnApplyWindowInsetsListener(panel, (view, insets) -> {
            updateBounds();
            return insets;
        });
        content.getViewTreeObserver().addOnGlobalLayoutListener(layout);
        content.addView(panel);
        ViewCompat.requestApplyInsets(panel);
    }

    private void bind(int id, Consumer<AudioMiniSession.Owner> action) {
        View pagePanel = panel;
        panel.findViewById(id).setOnClickListener(view -> {
            if (pagePanel == panel && view.isEnabled()) session.act(displayed.get(), action);
        });
    }

    private void setAvailable(int id, boolean available) {
        View button = panel.findViewById(id);
        button.setVisibility(available ? View.VISIBLE : View.GONE);
        button.setEnabled(available);
    }

    private void updateCover(String artwork) {
        String previous = rendered == null ? null : rendered.artwork();
        if (TextUtils.equals(artwork, previous)) return;
        ImageView cover = panel.findViewById(R.id.audioMiniCover);
        if (TextUtils.isEmpty(artwork)) {
            if (!TextUtils.isEmpty(previous)) Glide.with(cover).clear(cover);
            cover.setImageResource(R.drawable.artwork);
        } else {
            Glide.with(cover).load(ImgUtil.getUrl(artwork)).centerCrop()
                    .placeholder(R.drawable.artwork).error(R.drawable.artwork).into(cover);
        }
    }

    private void removePanel() {
        if (panel == null) return;
        if (rendered != null && !TextUtils.isEmpty(rendered.artwork())) {
            Glide.with(panel).clear((ImageView) panel.findViewById(R.id.audioMiniCover));
        }
        content.getViewTreeObserver().removeOnGlobalLayoutListener(layout);
        ViewCompat.setOnApplyWindowInsetsListener(panel, null);
        content.removeView(panel);
        panel = null;
        content = null;
        rendered = null;
        displayed.clear();
    }

    private void updateBounds() {
        if (panel == null || rendered == null || content.getWidth() == 0) return;
        WindowInsetsCompat window = ViewCompat.getRootWindowInsets(content);
        Insets insets = window == null ? Insets.NONE : window.getInsets(WindowInsetsCompat.Type.systemBars()
                | WindowInsetsCompat.Type.displayCutout() | WindowInsetsCompat.Type.ime());
        View decor = host.getWindow().getDecorView();
        content.getLocationInWindow(location);
        int x = location[0], y = location[1];
        int left = Math.max(content.getPaddingLeft(), insets.left - x);
        int top = Math.max(content.getPaddingTop(), insets.top - y);
        int right = Math.max(content.getPaddingRight(), insets.right - Math.max(0, decor.getWidth() - x - content.getWidth()));
        int bottom = Math.max(content.getPaddingBottom(), insets.bottom - Math.max(0, decor.getHeight() - y - content.getHeight()));
        bounds.set(left, top, content.getWidth() - right, content.getHeight() - bottom);
        View nav = content.findViewById(R.id.navigation);
        if (nav != null && nav.isShown() && nav.getHeight() > 0) {
            nav.getLocationInWindow(location);
            bounds.bottom = Math.min(bounds.bottom, location[1] - y);
        }
        bounds.inset(dp(8), dp(8));
        int width = Math.min(dp(480), bounds.width());
        if (width <= 0) {
            panel.setVisibility(View.INVISIBLE);
            return;
        }
        int buttons = 2 + (rendered.previous() ? 1 : 0) + (rendered.next() ? 1 : 0);
        setStacked(width < dp(144 + buttons * 48));
        ViewGroup.LayoutParams params = panel.getLayoutParams();
        if (params.width != width) {
            params.width = width;
            panel.setLayoutParams(params);
        }
        if (panel.getWidth() != width || panel.getHeight() == 0 || panel.getHeight() > bounds.height()) {
            panel.setVisibility(View.INVISIBLE);
            return;
        }
        panel.setX(bounds.left + fractionX * (bounds.width() - width));
        panel.setY(bounds.top + fractionY * (bounds.height() - panel.getHeight()));
        panel.setVisibility(View.VISIBLE);
    }

    private void setStacked(boolean stacked) {
        int orientation = stacked ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL;
        if (panel.getOrientation() == orientation) return;
        panel.setOrientation(orientation);
        View info = panel.findViewById(R.id.audioMiniInfo);
        LinearLayout.LayoutParams meta = (LinearLayout.LayoutParams) info.getLayoutParams();
        meta.width = stacked ? ViewGroup.LayoutParams.MATCH_PARENT : 0;
        meta.weight = stacked ? 0 : 1;
        info.setLayoutParams(meta);
        View actions = panel.findViewById(R.id.audioMiniActions);
        ViewGroup.LayoutParams row = actions.getLayoutParams();
        row.width = stacked ? ViewGroup.LayoutParams.MATCH_PARENT : ViewGroup.LayoutParams.WRAP_CONTENT;
        actions.setLayoutParams(row);
    }

    private int dp(int value) {
        return Math.round(value * host.getResources().getDisplayMetrics().density);
    }

    private boolean onTouch(View view, MotionEvent event) {
        if (panel == null) return false;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                downX = event.getRawX();
                downY = event.getRawY();
                startX = panel.getX();
                startY = panel.getY();
                dragged = false;
                view.setPressed(true);
                return true;
            }
            case MotionEvent.ACTION_MOVE -> {
                float dx = event.getRawX() - downX, dy = event.getRawY() - downY;
                if (Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop) dragged = true;
                if (dragged) {
                    view.setPressed(false);
                    int rangeX = bounds.width() - panel.getWidth();
                    int rangeY = bounds.height() - panel.getHeight();
                    if (rangeX > 0) fractionX = clamp((startX + dx - bounds.left) / rangeX);
                    if (rangeY > 0) fractionY = clamp((startY + dy - bounds.top) / rangeY);
                    panel.setX(bounds.left + Math.max(0, rangeX) * fractionX);
                    panel.setY(bounds.top + Math.max(0, rangeY) * fractionY);
                }
                return true;
            }
            case MotionEvent.ACTION_UP -> {
                view.setPressed(false);
                if (!dragged && view.isClickable()) view.performClick();
                return true;
            }
            case MotionEvent.ACTION_CANCEL -> { view.setPressed(false); return true; }
            default -> { return false; }
        }
    }

    private static float clamp(float value) {
        return Math.max(0, Math.min(1, value));
    }
}
