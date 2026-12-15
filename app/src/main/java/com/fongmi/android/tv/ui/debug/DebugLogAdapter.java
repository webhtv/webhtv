package com.fongmi.android.tv.ui.debug;

import android.graphics.drawable.GradientDrawable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.fongmi.android.tv.databinding.ItemDebugLogEntryBinding;
import com.fongmi.android.tv.theme.ThemeController;
import com.fongmi.android.tv.theme.ThemeTokens;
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
            ThemeTokens tokens = ThemeController.current();
            int bg;
            int fg;
            switch (severity) {
                case ERROR -> {
                    bg = tokens.colorErrorContainer();
                    fg = tokens.colorOnErrorContainer();
                }
                case WARN -> {
                    bg = tokens.colorWarningContainer();
                    fg = tokens.colorOnWarningContainer();
                }
                case OK -> {
                    bg = tokens.colorSuccessContainer();
                    fg = tokens.colorOnSuccessContainer();
                }
                default -> {
                    bg = tokens.colorSurfaceContainerHighest();
                    fg = tokens.colorOnSurfaceVariant();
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
