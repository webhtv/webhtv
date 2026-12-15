package com.fongmi.android.tv.ui.adapter;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.fongmi.android.tv.databinding.ItemReaderBookBinding;
import com.fongmi.android.tv.reader.ReaderBook;

import java.util.ArrayList;
import java.util.List;

public class ReaderBookAdapter extends RecyclerView.Adapter<ReaderBookAdapter.Holder> {

    public interface OnClickListener {
        void onItemClick(ReaderBook book);

        void onDeleteClick(ReaderBook book);

        void onCacheClick(ReaderBook book);

        void onSelectClick(ReaderBook book);
    }

    private final List<ReaderBook> items = new ArrayList<>();
    private final java.util.Set<String> selected = new java.util.LinkedHashSet<>();
    private final OnClickListener listener;
    private boolean selectionMode;

    public ReaderBookAdapter(OnClickListener listener) {
        this.listener = listener;
    }

    public void setItems(List<ReaderBook> books) {
        items.clear();
        if (books != null) items.addAll(books);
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
        return new Holder(ItemReaderBookBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        ReaderBook book = items.get(position);
        holder.binding.title.setText(book.title == null || book.title.isEmpty() ? "未命名" : book.title);
        StringBuilder meta = new StringBuilder();
        if (book.author != null && !book.author.isEmpty()) meta.append(book.author).append("  ·  ");
        int count = book.chapterCount();
        int at = Math.max(0, Math.min(book.lastChapter, count - 1));
        if (count > 0) meta.append("共 ").append(count).append(" 章  ·  读至第 ").append(at + 1).append(" 章");
        else meta.append("无目录");
        if (book.isLegado() && book.cachedChapters > 0) meta.append("  ·  缓存 ").append(Math.min(book.cachedChapters, count)).append("/").append(count);
        holder.binding.meta.setText(meta.toString());
        holder.binding.check.setVisibility(selectionMode ? View.VISIBLE : View.GONE);
        holder.binding.check.setChecked(selected.contains(book.id));
        holder.binding.getRoot().setOnClickListener(v -> {
            if (listener == null) return;
            if (selectionMode) listener.onSelectClick(book);
            else listener.onItemClick(book);
        });
        holder.binding.getRoot().setOnLongClickListener(v -> {
            if (listener == null) return false;
            listener.onSelectClick(book);
            return true;
        });
        holder.binding.check.setOnClickListener(v -> {
            if (listener != null) listener.onSelectClick(book);
        });
        holder.binding.delete.setOnClickListener(v -> {
            if (listener != null) listener.onDeleteClick(book);
        });
        boolean online = book.isLegado();
        holder.binding.cache.setVisibility(online && !selectionMode ? View.VISIBLE : View.GONE);
        holder.binding.delete.setVisibility(selectionMode ? View.GONE : View.VISIBLE);
        holder.binding.cache.setText(book.cachedChapters > 0 ? "继续缓存" : "缓存");
        holder.binding.cache.setOnClickListener(v -> {
            if (listener != null && online) listener.onCacheClick(book);
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class Holder extends RecyclerView.ViewHolder {
        final ItemReaderBookBinding binding;

        Holder(ItemReaderBookBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }
}
