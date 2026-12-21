package com.fongmi.android.tv.ui.adapter;

import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.fongmi.android.tv.databinding.ItemLegadoBookBinding;
import com.fongmi.android.tv.reader.source.LegadoBookService;

import java.util.ArrayList;
import java.util.List;

public class LegadoBookAdapter extends RecyclerView.Adapter<LegadoBookAdapter.Holder> {

    public interface OnClickListener {
        void onItemClick(LegadoBookService.BookItem item);

        void onAddClick(LegadoBookService.BookItem item);
    }

    private final List<LegadoBookService.BookItem> items = new ArrayList<>();
    private final OnClickListener listener;

    public LegadoBookAdapter(OnClickListener listener) {
        this.listener = listener;
    }

    public void append(List<LegadoBookService.BookItem> list) {
        if (list == null || list.isEmpty()) return;
        int start = items.size();
        items.addAll(list);
        notifyItemRangeInserted(start, list.size());
    }

    public void clear() {
        int size = items.size();
        items.clear();
        if (size > 0) notifyItemRangeRemoved(0, size);
    }

    public int size() {
        return items.size();
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new Holder(ItemLegadoBookBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        LegadoBookService.BookItem item = items.get(position);
        holder.binding.name.setText(TextUtils.isEmpty(item.name) ? "未命名" : item.name);
        StringBuilder meta = new StringBuilder();
        if (!TextUtils.isEmpty(item.author)) meta.append(item.author);
        if (!TextUtils.isEmpty(item.sourceName)) {
            if (meta.length() > 0) meta.append("  ·  ");
            meta.append(item.sourceName);
        }
        if (!TextUtils.isEmpty(item.lastChapter)) {
            if (meta.length() > 0) meta.append("  ·  ");
            meta.append(item.lastChapter);
        }
        holder.binding.meta.setText(meta.toString());
        holder.binding.intro.setText(item.intro == null ? "" : item.intro);
        holder.binding.intro.setVisibility(TextUtils.isEmpty(item.intro) ? android.view.View.GONE : android.view.View.VISIBLE);
        holder.binding.getRoot().setOnClickListener(v -> {
            if (listener != null) listener.onItemClick(item);
        });
        holder.binding.add.setOnClickListener(v -> {
            if (listener != null) listener.onAddClick(item);
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class Holder extends RecyclerView.ViewHolder {
        final ItemLegadoBookBinding binding;

        Holder(ItemLegadoBookBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }
}
