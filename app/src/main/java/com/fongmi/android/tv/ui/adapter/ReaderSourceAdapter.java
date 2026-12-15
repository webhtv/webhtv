package com.fongmi.android.tv.ui.adapter;

import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.fongmi.android.tv.databinding.ItemReaderSourceBinding;
import com.fongmi.android.tv.reader.source.LegadoSource;

import java.util.ArrayList;
import java.util.List;

public class ReaderSourceAdapter extends RecyclerView.Adapter<ReaderSourceAdapter.Holder> {

    public interface OnClickListener {
        void onItemClick(LegadoSource source);

        void onToggleClick(LegadoSource source);

        void onDeleteClick(LegadoSource source);

        void onSelectClick(LegadoSource source);
    }

    private final List<LegadoSource> items = new ArrayList<>();
    private final java.util.Set<String> selected = new java.util.LinkedHashSet<>();
    private final OnClickListener listener;
    private boolean selectionMode;

    public ReaderSourceAdapter(OnClickListener listener) {
        this.listener = listener;
    }

    public void setItems(List<LegadoSource> sources) {
        items.clear();
        if (sources != null) items.addAll(sources);
        notifyDataSetChanged();
    }

    public void setSelectionMode(boolean enabled) {
        if (selectionMode == enabled) return;
        selectionMode = enabled;
        notifyDataSetChanged();
    }

    public void setSelectedIds(java.util.Collection<String> ids) {
        selected.clear();
        if (ids != null) selected.addAll(ids);
        notifyDataSetChanged();
    }

    public int size() {
        return items.size();
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new Holder(ItemReaderSourceBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        LegadoSource source = items.get(position);
        holder.binding.name.setText(TextUtils.isEmpty(source.name) ? "未命名书源" : source.name);
        StringBuilder meta = new StringBuilder();
        if (!TextUtils.isEmpty(source.group)) meta.append(source.group).append("  ·  ");
        if (!TextUtils.isEmpty(source.url)) meta.append(source.url);
        holder.binding.meta.setText(meta.toString());
        holder.binding.getRoot().setAlpha(source.enabled ? 1f : 0.5f);
        holder.binding.toggle.setText(source.enabled ? "停用" : "启用");
        holder.binding.check.setVisibility(selectionMode ? View.VISIBLE : View.GONE);
        holder.binding.check.setChecked(selected.contains(source.id()));
        holder.binding.getRoot().setOnClickListener(v -> {
            if (listener == null) return;
            if (selectionMode) listener.onSelectClick(source);
            else listener.onItemClick(source);
        });
        holder.binding.getRoot().setOnLongClickListener(v -> {
            if (listener == null) return false;
            listener.onSelectClick(source);
            return true;
        });
        holder.binding.check.setOnClickListener(v -> {
            if (listener != null) listener.onSelectClick(source);
        });
        holder.binding.toggle.setOnClickListener(v -> {
            if (listener != null) listener.onToggleClick(source);
        });
        holder.binding.delete.setOnClickListener(v -> {
            if (listener != null) listener.onDeleteClick(source);
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class Holder extends RecyclerView.ViewHolder {
        final ItemReaderSourceBinding binding;

        Holder(ItemReaderSourceBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }
}
