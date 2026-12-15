package com.fongmi.android.tv.ui.dialog;

import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

import com.fongmi.android.tv.databinding.AdapterSubtitleContentBinding;
import com.fongmi.android.tv.player.subtitle.SubtitleTimeline;

import java.util.Collections;
import java.util.List;
import java.util.Locale;

final class SubtitleContentAdapter extends RecyclerView.Adapter<SubtitleContentAdapter.ViewHolder> {

    private static final int HIGHLIGHT_COLOR = 0xFF8BE9FD;

    interface OnItemClickListener {
        void onItemClick(@NonNull SubtitleTimeline.Row row);
    }

    private final OnItemClickListener listener;
    private List<SubtitleTimeline.Row> items = Collections.emptyList();
    private String keyword = "";
    private long timeOffsetMs;
    private int activeIndex = RecyclerView.NO_POSITION;

    SubtitleContentAdapter(@NonNull OnItemClickListener listener) {
        this.listener = listener;
    }

    void setItems(@NonNull List<SubtitleTimeline.Row> items, @Nullable String keyword, long timeOffsetMs) {
        this.items = items;
        this.keyword = keyword == null ? "" : keyword.trim();
        this.timeOffsetMs = timeOffsetMs;
        this.activeIndex = RecyclerView.NO_POSITION;
        notifyDataSetChanged();
    }

    void setTimeOffsetMs(long timeOffsetMs) {
        if (this.timeOffsetMs == timeOffsetMs) return;
        this.timeOffsetMs = timeOffsetMs;
        notifyDataSetChanged();
    }

    int updatePlaybackPosition(long positionMs) {
        long cueTimeMs = SubtitleContentPanel.unshiftedPosition(positionMs, timeOffsetMs);
        int next = SubtitleTimeline.currentIndex(items, cueTimeMs);
        if (next == activeIndex) return activeIndex;
        int previous = activeIndex;
        activeIndex = next;
        if (previous >= 0 && previous < items.size()) notifyItemChanged(previous);
        if (next >= 0 && next < items.size()) notifyItemChanged(next);
        return activeIndex;
    }

    int nearestIndex(long positionMs) {
        if (items.isEmpty()) return RecyclerView.NO_POSITION;
        long cueTimeMs = SubtitleContentPanel.unshiftedPosition(positionMs, timeOffsetMs);
        int low = 0;
        int high = items.size();
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (items.get(mid).startMs() <= cueTimeMs) low = mid + 1;
            else high = mid;
        }
        return Math.max(0, low - 1);
    }

    int getActiveIndex() {
        return activeIndex;
    }

    @Nullable
    SubtitleTimeline.Row getItem(int position) {
        return position >= 0 && position < items.size() ? items.get(position) : null;
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        AdapterSubtitleContentBinding binding = AdapterSubtitleContentBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false);
        return new ViewHolder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        SubtitleTimeline.Row row = items.get(position);
        long displayTimeMs = SubtitleContentPanel.seekPosition(row.startMs(), timeOffsetMs, -1L);
        holder.binding.time.setText(formatTime(displayTimeMs));
        boolean hasPrimary = row.primary() != null;
        boolean hasSecondary = row.secondary() != null;
        if (hasPrimary) {
            holder.binding.primary.setVisibility(View.VISIBLE);
            holder.binding.primary.setText(highlight(row.primary().text(), keyword));
        } else {
            holder.binding.primary.setVisibility(View.GONE);
            holder.binding.primary.setText("");
        }
        if (hasSecondary) {
            holder.binding.secondary.setVisibility(View.VISIBLE);
            holder.binding.secondary.setText(highlight(row.secondary().text(), keyword));
            ViewGroup.LayoutParams params = holder.binding.secondary.getLayoutParams();
            if (params instanceof ViewGroup.MarginLayoutParams margins) {
                int topMargin = hasPrimary ? holder.secondaryTopMargin : 0;
                if (margins.topMargin != topMargin) {
                    margins.topMargin = topMargin;
                    holder.binding.secondary.setLayoutParams(margins);
                }
            }
        } else {
            holder.binding.secondary.setVisibility(View.GONE);
            holder.binding.secondary.setText("");
        }
        boolean active = position == activeIndex;
        holder.binding.row.setSelected(active);
        holder.binding.row.setActivated(active);
        holder.binding.row.setOnClickListener(view -> listener.onItemClick(row));
    }

    static String formatTime(long timeMs) {
        long clamped = Math.max(0L, timeMs);
        long totalSeconds = clamped / 1000L;
        long hours = totalSeconds / 3600L;
        long minutes = (totalSeconds / 60L) % 60L;
        long seconds = totalSeconds % 60L;
        if (hours > 0L) return String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds);
        return String.format(Locale.ROOT, "%02d:%02d", minutes, seconds);
    }

    private static CharSequence highlight(@Nullable String text, String query) {
        if (TextUtils.isEmpty(text)) return "";
        if (TextUtils.isEmpty(query)) return text;
        int start = indexOfIgnoreCase(text, query, 0);
        if (start < 0) return text;
        SpannableStringBuilder builder = new SpannableStringBuilder(text);
        while (start >= 0) {
            int end = start + query.length();
            builder.setSpan(new ForegroundColorSpan(HIGHLIGHT_COLOR), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            start = indexOfIgnoreCase(text, query, end);
        }
        return builder;
    }

    private static int indexOfIgnoreCase(String text, String query, int fromIndex) {
        int limit = text.length() - query.length();
        for (int i = Math.max(0, fromIndex); i <= limit; i++) {
            if (text.regionMatches(true, i, query, 0, query.length())) return i;
        }
        return -1;
    }

    static final class ViewHolder extends RecyclerView.ViewHolder {
        final AdapterSubtitleContentBinding binding;
        final int secondaryTopMargin;

        ViewHolder(AdapterSubtitleContentBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
            ViewGroup.LayoutParams params = binding.secondary.getLayoutParams();
            this.secondaryTopMargin = params instanceof ViewGroup.MarginLayoutParams margins ? margins.topMargin : 0;
        }
    }
}
