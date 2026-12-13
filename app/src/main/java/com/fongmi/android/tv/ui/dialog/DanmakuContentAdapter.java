package com.fongmi.android.tv.ui.dialog;

import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media3.ui.danmaku.Danmaku;
import androidx.recyclerview.widget.RecyclerView;

import com.fongmi.android.tv.databinding.AdapterDanmakuContentBinding;

import java.util.Collections;
import java.util.List;

final class DanmakuContentAdapter extends RecyclerView.Adapter<DanmakuContentAdapter.ViewHolder> {

    private static final int HIGHLIGHT_COLOR = 0xFF8BE9FD;

    interface OnItemClickListener {
        void onItemClick(@NonNull Danmaku item);
    }

    private final OnItemClickListener listener;
    private List<Danmaku> items = Collections.emptyList();
    private String keyword = "";
    private long timeOffsetMs;
    private int activeIndex = RecyclerView.NO_POSITION;

    DanmakuContentAdapter(@NonNull OnItemClickListener listener) {
        this.listener = listener;
    }

    void setItems(@NonNull List<Danmaku> items, @Nullable String keyword, long timeOffsetMs) {
        this.items = items;
        this.keyword = keyword == null ? "" : keyword.trim();
        this.timeOffsetMs = timeOffsetMs;
        this.activeIndex = RecyclerView.NO_POSITION;
        notifyDataSetChanged();
    }

    int updatePlaybackPosition(long positionMs) {
        int next = DanmakuContent.currentIndex(items, positionMs, timeOffsetMs);
        if (next == activeIndex) return activeIndex;
        int previous = activeIndex;
        activeIndex = next;
        if (previous >= 0 && previous < items.size()) notifyItemChanged(previous);
        if (next >= 0 && next < items.size()) notifyItemChanged(next);
        return activeIndex;
    }

    int getActiveIndex() {
        return activeIndex;
    }

    @Nullable
    Danmaku getItem(int position) {
        return position >= 0 && position < items.size() ? items.get(position) : null;
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        AdapterDanmakuContentBinding binding = AdapterDanmakuContentBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false);
        return new ViewHolder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        Danmaku item = items.get(position);
        long displayTimeMs = DanmakuContent.seekPosition(item.timeMs, timeOffsetMs, -1L);
        holder.binding.time.setText(DanmakuContent.formatTime(displayTimeMs));
        holder.binding.text.setText(highlight(item.text, keyword));
        boolean active = position == activeIndex;
        holder.binding.row.setSelected(active);
        holder.binding.row.setActivated(active);
        holder.binding.row.setOnClickListener(view -> listener.onItemClick(item));
    }

    private CharSequence highlight(String text, String query) {
        if (TextUtils.isEmpty(text)) return "";
        if (TextUtils.isEmpty(query)) return text;
        int start = DanmakuContent.indexOfIgnoreCase(text, query, 0);
        if (start < 0) return text;
        SpannableStringBuilder builder = new SpannableStringBuilder(text);
        while (start >= 0) {
            int end = start + query.length();
            builder.setSpan(new ForegroundColorSpan(HIGHLIGHT_COLOR), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            start = DanmakuContent.indexOfIgnoreCase(text, query, end);
        }
        return builder;
    }

    static final class ViewHolder extends RecyclerView.ViewHolder {
        final AdapterDanmakuContentBinding binding;

        ViewHolder(AdapterDanmakuContentBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }
}
