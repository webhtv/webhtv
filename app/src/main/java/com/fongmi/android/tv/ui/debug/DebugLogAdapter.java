package com.fongmi.android.tv.ui.debug;

import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.fongmi.android.tv.databinding.ItemDebugLogEntryBinding;
import com.fongmi.android.tv.utils.ResUtil;

import java.util.ArrayList;
import java.util.List;

public final class DebugLogAdapter extends RecyclerView.Adapter<DebugLogAdapter.Holder> {

    public interface OnEntryClickListener {
        void onEntryClick(DebugLogEntry entry);
    }

    private final List<DebugLogEntry> items = new ArrayList<>();
    private final OnEntryClickListener listener;
    private boolean showRaw = true;

    public DebugLogAdapter(OnEntryClickListener listener) {
        this.listener = listener;
        setHasStableIds(true);
    }

    public void submit(List<DebugLogEntry> entries, boolean showRaw) {
        this.items.clear();
        if (entries != null) this.items.addAll(entries);
        this.showRaw = showRaw;
        notifyDataSetChanged();
    }

    public void setShowRaw(boolean showRaw) {
        if (this.showRaw == showRaw) return;
        this.showRaw = showRaw;
        notifyDataSetChanged();
    }

    @Override
    public long getItemId(int position) {
        return items.get(position).id;
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemDebugLogEntryBinding binding = ItemDebugLogEntryBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false);
        return new Holder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        holder.bind(items.get(position), showRaw, listener);
    }

    static final class Holder extends RecyclerView.ViewHolder {

        private final ItemDebugLogEntryBinding binding;

        Holder(ItemDebugLogEntryBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        void bind(DebugLogEntry entry, boolean showRaw, OnEntryClickListener listener) {
            binding.badge.setText(entry.badge);
            applyBadgeStyle(entry.severity);
            binding.title.setText(entry.title);
            binding.time.setText(entry.shortTime);
            binding.time.setVisibility(entry.shortTime.isEmpty() ? View.GONE : View.VISIBLE);
            binding.detail.setText(entry.detail);
            binding.detail.setVisibility(entry.detail.isEmpty() ? View.GONE : View.VISIBLE);
            if (showRaw && !entry.raw.equals(entry.detail)) {
                binding.rawLine.setText(entry.raw);
                binding.rawLine.setVisibility(View.VISIBLE);
            } else {
                binding.rawLine.setVisibility(View.GONE);
            }
            binding.getRoot().setOnClickListener(v -> {
                if (listener != null) listener.onEntryClick(entry);
            });
        }

        private void applyBadgeStyle(DebugLogEntry.Severity severity) {
            int bg;
            int fg;
            switch (severity) {
                case ERROR -> {
                    bg = Color.parseColor("#FCE8E6");
                    fg = Color.parseColor("#B31412");
                }
                case WARN -> {
                    bg = Color.parseColor("#FEF7E0");
                    fg = Color.parseColor("#8A4B00");
                }
                case OK -> {
                    bg = Color.parseColor("#E6F4EA");
                    fg = Color.parseColor("#137333");
                }
                default -> {
                    bg = Color.parseColor("#EDF1F5");
                    fg = Color.parseColor("#3C4043");
                }
            }
            GradientDrawable drawable = new GradientDrawable();
            drawable.setColor(bg);
            drawable.setCornerRadius(ResUtil.dp2px(10));
            binding.badge.setBackground(drawable);
            binding.badge.setTextColor(fg);
        }
    }
}
