package com.fongmi.android.tv.ui.custom;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.net.Uri;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.widget.NestedScrollView;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.metadata.MetadataComments.Entry;
import com.fongmi.android.tv.metadata.MetadataComments.Kind;
import com.fongmi.android.tv.metadata.MetadataCommentsState;
import com.fongmi.android.tv.metadata.MetadataCommentsState.Status;
import com.fongmi.android.tv.metadata.MetadataCommentsState.Tab;

import java.net.URI;
import java.util.List;
import java.util.function.Consumer;

public final class MetadataCommentsView extends LinearLayout {
    private static final int TV_PREVIEW_LIMIT = 3;
    private static final int PHONE_PREVIEW_LIMIT = 5;

    private final TextView title;
    private final TextView shortTab;
    private final TextView reviewTab;
    private final TextView status;
    private final LinearLayout entries;
    private final TextView action;
    private MetadataCommentsState state = MetadataCommentsState.INACTIVE;
    private Kind selected = Kind.SHORT;
    private boolean tv;
    private Consumer<Kind> select;
    private Consumer<Kind> page;
    private Consumer<Kind> more;
    private Runnable match;
    private int primaryColor;
    private int secondaryColor;
    private int upId = NO_ID;
    private int downId = NO_ID;
    private int actionLabel;

    public MetadataCommentsView(Context context) { this(context, null); }

    public MetadataCommentsView(Context context, AttributeSet attrs) {
        super(context, attrs);
        setOrientation(VERTICAL);
        setPadding(dp(12), dp(12), dp(12), dp(12));
        setVisibility(GONE);

        title = text(18, true);
        title.setText(R.string.metadata_comments_title);
        addView(title, row(0));

        LinearLayout tabs = new LinearLayout(context);
        addView(tabs, row(8));
        shortTab = control(R.string.metadata_comments_short);
        reviewTab = control(R.string.metadata_comments_review);
        tabs.addView(shortTab);
        LayoutParams secondTab = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        secondTab.setMarginStart(dp(8));
        tabs.addView(reviewTab, secondTab);
        shortTab.setOnClickListener(view -> select(Kind.SHORT));
        reviewTab.setOnClickListener(view -> select(Kind.REVIEW));
        shortTab.setNextFocusRightId(reviewTab.getId());
        reviewTab.setNextFocusLeftId(shortTab.getId());
        shortTab.setOnKeyListener(this::onTabKey);
        reviewTab.setOnKeyListener(this::onTabKey);

        status = text(14, false);
        status.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        addView(status, row(8));
        entries = new LinearLayout(context);
        entries.setOrientation(VERTICAL);
        addView(entries, row(0));
        action = control(R.string.metadata_comments_more);
        MetadataCommentsStyle.action(action);
        LayoutParams actionParams = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        actionParams.topMargin = dp(8);
        addView(action, actionParams);
        action.setOnClickListener(view -> runAction());
        action.setOnFocusChangeListener((view, focused) -> {
            if (focused && isViewMoreAction(view)) requestMoreContextOnScreen();
        });
        setTextColors(title.getCurrentTextColor(), status.getCurrentTextColor());
    }

    public void bind(MetadataCommentsState state, boolean tv, Consumer<Kind> select, Consumer<Kind> page,
                     Consumer<Kind> more, Runnable match) {
        this.state = state;
        this.tv = tv;
        this.select = select;
        this.page = page;
        this.more = more;
        this.match = match;
        if (!state.available() || (state.shortComments().entries().isEmpty() && state.reviews().entries().isEmpty())) {
            setVisibility(GONE);
            selected = Kind.SHORT;
            actionLabel = 0;
            entries.removeAllViews();
            return;
        }
        if (getVisibility() != VISIBLE && state.shortComments().entries().isEmpty()) selected = Kind.REVIEW;
        setVisibility(VISIBLE);
        render();
    }

    public void setTextColors(int primary, int secondary) {
        primaryColor = primary;
        secondaryColor = secondary;
        title.setTextColor(primary);
        MetadataCommentsStyle.tab(shortTab, shortTab.isSelected());
        MetadataCommentsStyle.tab(reviewTab, reviewTab.isSelected());
        MetadataCommentsStyle.action(action);
        status.setTextColor(secondary);
        for (int i = 0; i < entries.getChildCount(); i++) {
            ((EntryRow) entries.getChildAt(i)).updateColors();
        }
    }

    public int getEntryFocusId() {
        return (selected == Kind.SHORT ? shortTab : reviewTab).getId();
    }

    public boolean isViewMoreAction(View target) {
        return tv && target == action && actionLabel == R.string.metadata_comments_view_more;
    }

    public boolean handlesContextualFocus(View target) {
        return isViewMoreAction(target)
                || (tv && target instanceof EntryRow row && row.getParent() == entries && row.isFocusable())
                || (tv && target != null && target.getParent() instanceof EntryRow row
                && row.getParent() == entries && target == row.open);
    }

    private void requestMoreContextOnScreen() {
        for (int i = entries.getChildCount() - 1; i >= 0; i--) {
            EntryRow row = (EntryRow) entries.getChildAt(i);
            if (row.getVisibility() != VISIBLE) continue;
            requestContextOnScreen(row, action);
            return;
        }
    }

    private void requestContextOnScreen(EntryRow row, View target) {
        ViewGroup viewport = scrollViewport();
        if (viewport == null) return;
        boolean clipsPadding = viewport.getClipToPadding();
        int topPadding = clipsPadding ? viewport.getPaddingTop() : 0;
        int bottomPadding = clipsPadding ? viewport.getPaddingBottom() : 0;
        int viewportHeight = viewport.getHeight() - topPadding - bottomPadding;
        if (viewportHeight <= 0) return;
        Rect context = boundsOf(target);
        Rect rowBounds = boundsOf(row);
        if (context.bottom - rowBounds.top > viewportHeight && row.body.getVisibility() == VISIBLE) {
            rowBounds = boundsOf(row.body);
        }
        context.left = Math.min(context.left, rowBounds.left);
        context.right = Math.max(context.right, rowBounds.right);
        // ScrollView checks the full height even when it clips children to padding.
        context.top = Math.max(rowBounds.top, context.bottom - viewportHeight) - topPadding;
        context.bottom += bottomPadding;
        requestRectangleOnScreen(context, true);
    }

    private Rect boundsOf(View child) {
        Rect bounds = new Rect();
        child.getDrawingRect(bounds);
        offsetDescendantRectToMyCoords(child, bounds);
        return bounds;
    }

    private ViewGroup scrollViewport() {
        ViewParent parent = getParent();
        while (parent instanceof View view) {
            if (view instanceof NestedScrollView || view instanceof ScrollView) return (ViewGroup) view;
            parent = view.getParent();
        }
        return null;
    }

    public void setVerticalFocusLinks(int upId, int downId) {
        this.upId = upId;
        this.downId = downId;
        if (tv && state.available()) updateVerticalFocusLinks();
    }

    private boolean onTabKey(View view, int keyCode, KeyEvent event) {
        if (!tv || (keyCode != KeyEvent.KEYCODE_DPAD_LEFT && keyCode != KeyEvent.KEYCODE_DPAD_RIGHT)) return false;
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            TextView target = keyCode == KeyEvent.KEYCODE_DPAD_LEFT ? shortTab : reviewTab;
            if (target != view && target.requestFocus()) target.performClick();
        }
        return true;
    }

    private void select(Kind kind) {
        if (!state.available() || kind == selected) return;
        selected = kind;
        actionLabel = 0;
        render();
        if (select != null) select.accept(kind);
    }

    private void render() {
        boolean shortSelected = selected == Kind.SHORT;
        updateTab(shortTab, shortSelected);
        updateTab(reviewTab, !shortSelected);
        title.setTextSize(tv ? 20 : 18);
        status.setTextSize(tv ? 16 : 14);
        Tab tab = state.tab(selected);
        int statusLabel = switch (tab.status()) {
            case IDLE, LOADING -> R.string.metadata_comments_loading;
            case DISABLED -> R.string.metadata_comments_disabled;
            case NO_MATCH -> R.string.metadata_comments_no_match;
            case EMPTY -> R.string.metadata_comments_empty;
            case FILTERED -> R.string.metadata_comments_filtered;
            case ERROR -> R.string.metadata_comments_error;
            case RATE_LIMITED -> R.string.metadata_comments_rate_limited;
            case UNAVAILABLE -> R.string.metadata_comments_unavailable;
            case READY -> 0;
        };
        status.setVisibility(statusLabel == 0 ? GONE : VISIBLE);
        if (statusLabel != 0) status.setText(statusLabel);
        renderEntries(tab.entries());
        actionLabel = actionFor(tab);
        action.setTextSize(tv ? 16 : 14);
        action.setVisibility(actionLabel == 0 ? GONE : VISIBLE);
        if (actionLabel != 0) action.setText(actionLabel);
        if (tv) updateVerticalFocusLinks();
    }

    private void updateTab(TextView tab, boolean active) {
        tab.setTextSize(tv ? 16 : 14);
        MetadataCommentsStyle.tab(tab, active);
    }

    private void renderEntries(List<Entry> list) {
        int limit = tv ? TV_PREVIEW_LIMIT : more != null ? PHONE_PREVIEW_LIMIT : list.size();
        int count = Math.min(limit, list.size());
        for (int i = 0; i < count; i++) {
            EntryRow row;
            if (i < entries.getChildCount()) row = (EntryRow) entries.getChildAt(i);
            else {
                row = new EntryRow();
                entries.addView(row, row(12));
            }
            row.setVisibility(VISIBLE);
            row.bind(list.get(i));
        }
        for (int i = count; i < entries.getChildCount(); i++) entries.getChildAt(i).setVisibility(GONE);
    }

    private int actionFor(Tab tab) {
        if (tab.status() == Status.NO_MATCH) return match == null ? 0 : R.string.metadata_comments_match;
        if (tab.status() == Status.DISABLED) return 0;
        if (tab.status() == Status.LOADING && actionLabel != 0) return actionLabel;
        if (tab.canRetry() && page != null) return R.string.metadata_comments_retry;
        if (more != null && (tab.hasMore() || !tab.entries().isEmpty())) return R.string.metadata_comments_view_more;
        return !tv && page != null && tab.hasMore() ? R.string.metadata_comments_more : 0;
    }

    private void runAction() {
        if (!state.available() || state.tab(selected).status() == Status.LOADING) return;
        if (actionLabel == R.string.metadata_comments_match && match != null) match.run();
        else if (actionLabel == R.string.metadata_comments_view_more && more != null) more.accept(selected);
        else if ((actionLabel == R.string.metadata_comments_more || actionLabel == R.string.metadata_comments_retry) && page != null) page.accept(selected);
    }

    private void updateVerticalFocusLinks() {
        shortTab.setNextFocusUpId(upId);
        reviewTab.setNextFocusUpId(upId);
        View previous = null;
        for (int i = 0; i < entries.getChildCount(); i++) {
            EntryRow row = (EntryRow) entries.getChildAt(i);
            if (row.getVisibility() != VISIBLE) continue;
            if (row.isFocusable()) previous = linkAfter(previous, row);
            if (row.open.getVisibility() == VISIBLE) previous = linkAfter(previous, row.open);
        }
        if (action.getVisibility() == VISIBLE) previous = linkAfter(previous, action);
        if (previous == null) {
            shortTab.setNextFocusDownId(downId);
            reviewTab.setNextFocusDownId(downId);
        } else {
            previous.setNextFocusDownId(downId);
        }
    }

    private View linkAfter(View previous, View current) {
        if (previous == null) {
            shortTab.setNextFocusDownId(current.getId());
            reviewTab.setNextFocusDownId(current.getId());
        } else {
            previous.setNextFocusDownId(current.getId());
        }
        current.setNextFocusUpId(previous == null ? getEntryFocusId() : previous.getId());
        return current;
    }

    private TextView text(int size, boolean bold) {
        TextView view = new TextView(getContext());
        view.setTextSize(size);
        if (bold) view.setTypeface(null, Typeface.BOLD);
        return view;
    }

    private TextView control(int label) {
        TextView view = text(14, false);
        view.setText(label);
        view.setId(View.generateViewId());
        view.setFocusable(true);
        return view;
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private LayoutParams row(int topMargin) {
        LayoutParams params = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(topMargin);
        return params;
    }

    private final class EntryRow extends LinearLayout {
        private final TextView reviewTitle;
        private final TextView facts;
        private final MetadataCommentRatingView rating;
        private final TextView body;
        private final TextView open;
        private Entry entry;
        private boolean preview;
        private URI original;

        EntryRow() {
            super(MetadataCommentsView.this.getContext());
            setId(View.generateViewId());
            setOrientation(VERTICAL);
            setOnFocusChangeListener((view, focused) -> {
                if (focused && tv) requestContextOnScreen(this, view);
            });
            reviewTitle = text(16, true);
            facts = text(13, false);
            rating = new MetadataCommentRatingView(getContext());
            body = text(16, false);
            body.setId(View.generateViewId());
            body.setPadding(dp(6), dp(4), dp(6), dp(4));
            open = control(R.string.metadata_comments_open);
            MetadataCommentsStyle.action(open);
            addView(reviewTitle, row(0));
            addView(facts, row(6));
            addView(rating, row(6));
            addView(body, row(6));
            LayoutParams openParams = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
            openParams.topMargin = dp(6);
            addView(open, openParams);
            updateColors();
            open.setOnClickListener(view -> openOriginal());
            open.setOnFocusChangeListener((view, focused) -> {
                if (focused && tv) requestContextOnScreen(this, view);
            });
        }

        void updateColors() {
            reviewTitle.setTextColor(primaryColor);
            facts.setTextColor(secondaryColor);
            rating.setTextColors(primaryColor, secondaryColor);
            body.setTextColor(primaryColor);
            MetadataCommentsStyle.action(open);
        }

        void bind(Entry value) {
            if (value.equals(entry) && preview == tv) return;
            entry = value;
            preview = tv;
            reviewTitle.setText(value.title());
            reviewTitle.setVisibility(value.kind() == Kind.REVIEW && !value.title().isEmpty() ? VISIBLE : GONE);
            reviewTitle.setTextSize(tv ? 18 : 16);
            reviewTitle.setMaxLines(tv ? 1 : Integer.MAX_VALUE);
            reviewTitle.setEllipsize(tv ? TextUtils.TruncateAt.END : null);
            facts.setTextSize(tv ? 15 : 13);
            String byline = value.author().isEmpty() ? getContext().getString(R.string.metadata_comments_unknown_author) : value.author();
            if (!value.date().isEmpty()) byline += " · " + value.date();
            facts.setText(byline);
            int sourceLabel = switch (value.source()) {
                case DOUBAN -> R.string.metadata_match_source_douban;
                case TMDB -> R.string.metadata_match_source_tmdb;
                case BANGUMI -> R.string.metadata_match_source_bangumi;
            };
            rating.bind(value.rating(), value.ratingScale(), getContext().getString(sourceLabel));
            body.setText(value.text());
            body.setVisibility(value.text().isEmpty() ? GONE : VISIBLE);
            body.setTextSize(tv ? 18 : 16);
            boolean shortRow = tv && value.kind() == Kind.SHORT;
            setFocusable(shortRow);
            body.setFocusable(false);
            setPadding(shortRow ? dp(6) : 0, shortRow ? dp(4) : 0, shortRow ? dp(6) : 0, shortRow ? dp(4) : 0);
            body.setPadding(shortRow ? 0 : dp(6), shortRow ? 0 : dp(4), shortRow ? 0 : dp(6), shortRow ? 0 : dp(4));
            if (shortRow) MetadataCommentsStyle.row(this);
            else setBackground(null);
            body.setMaxLines(tv ? 3 : Integer.MAX_VALUE);
            body.setEllipsize(tv ? TextUtils.TruncateAt.END : null);
            original = value.kind() == Kind.REVIEW ? value.safeExternalUri() : null;
            open.setTextSize(tv ? 16 : 14);
            open.setVisibility(original == null ? GONE : VISIBLE);
        }

        private void openOriginal() {
            if (!state.available() || original == null) return;
            try {
                getContext().startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(original.toString())));
            } catch (ActivityNotFoundException e) {
                Toast.makeText(getContext(), R.string.metadata_comments_no_browser, Toast.LENGTH_SHORT).show();
            }
        }
    }
}
