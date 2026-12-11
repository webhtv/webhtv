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
    }

    private final List<ReaderBook> items = new ArrayList<>();
    private final OnClickListener listener;

    public ReaderBookAdapter(OnClickListener listener) {
        this.listener = listener;
    }

    public void setItems(List<ReaderBook> books) {
        items.clear();
        if (books != null) items.addAll(books);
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
        holder.binding.meta.setText(meta.toString());
        holder.binding.getRoot().setOnClickListener(v -> {
            if (listener != null) listener.onItemClick(book);
        });
        holder.binding.delete.setOnClickListener(v -> {
            if (listener != null) listener.onDeleteClick(book);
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
