package com.fongmi.android.tv.ui.custom;

import android.content.Context;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.metadata.MetadataDetailContent;

public final class MetadataCommentsView extends LinearLayout {
    private final TextView title;
    private final TextView preview;

    public MetadataCommentsView(Context context) { this(context, null); }

    public MetadataCommentsView(Context context, AttributeSet attrs) {
        super(context, attrs);
        setOrientation(VERTICAL);
        title = new TextView(context);
        title.setText(R.string.metadata_comments_title);
        title.setTextSize(18);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        preview = new TextView(context);
        preview.setTextSize(14);
        preview.setMaxLines(5);
        preview.setEllipsize(android.text.TextUtils.TruncateAt.END);
        int gap = Math.round(12 * getResources().getDisplayMetrics().density);
        setPadding(gap, gap, gap, gap);
        addView(title, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        LayoutParams body = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        body.topMargin = gap / 2;
        addView(preview, body);
        setFocusable(true);
        setClickable(true);
        TypedValue background = new TypedValue();
        context.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, background, true);
        if (background.resourceId != 0) setBackgroundResource(background.resourceId);
        setVisibility(GONE);
    }

    public void bind(MetadataDetailContent content, Runnable openAll) {
        setVisibility(content.commentsAvailable() ? VISIBLE : GONE);
        if (!content.commentsAvailable()) { preview.setText(""); setOnClickListener(null); return; }
        StringBuilder text = new StringBuilder();
        for (var comment : content.comments().stream().limit(2).toList()) {
            if (text.length() > 0) text.append("\n\n");
            text.append(comment.author());
            if (comment.rating() > 0) text.append(" · ").append(comment.rating()).append('/').append(comment.ratingScale());
            text.append("\n").append(comment.text());
        }
        title.setText(getContext().getString(R.string.metadata_comments_title) + " · 豆瓣  ›");
        preview.setText(text);
        preview.setVisibility(text.length() == 0 ? GONE : VISIBLE);
        setOnClickListener(view -> { if (openAll != null) openAll.run(); });
    }

    public void setTextColors(int primary, int secondary) {
        title.setTextColor(primary);
        preview.setTextColor(secondary);
    }
}
