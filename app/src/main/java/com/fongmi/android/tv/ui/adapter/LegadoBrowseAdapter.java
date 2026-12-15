package com.fongmi.android.tv.ui.adapter;

import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.ItemLegadoBrowseBinding;
import com.fongmi.android.tv.reader.source.LegadoBookService;

import java.util.ArrayList;
import java.util.List;

/** 发现/分类列表：和 Legado 一样一条书目，显示封面、书名、作者、分类和最新章节。 */
public class LegadoBrowseAdapter extends RecyclerView.Adapter<LegadoBrowseAdapter.Holder> {

    public interface OnClickListener {
        void onBookClick(LegadoBookService.BookItem item);
    }

    private final List<LegadoBookService.BookItem> items = new ArrayList<>();
    private final OnClickListener listener;

    public LegadoBrowseAdapter(OnClickListener listener) {
        this.listener = listener;
    }

    public void append(List<LegadoBookService.BookItem> list) {
        int start = items.size();
        if (list != null) items.addAll(list);
        notifyItemRangeInserted(start, items.size() - start);
    }

    public void clear() {
        items.clear();
        notifyDataSetChanged();
    }

    public int size() {
        return items.size();
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new Holder(ItemLegadoBrowseBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        LegadoBookService.BookItem item = items.get(position);
        holder.binding.name.setText(TextUtils.isEmpty(item.name) ? "未命名" : item.name);
        holder.binding.author.setText(TextUtils.isEmpty(item.author) ? "作者未知" : item.author);
        String intro = TextUtils.isEmpty(item.intro) ? "" : item.intro.replaceAll("<[^>]+>", "").trim();
        holder.binding.intro.setText(intro);
        holder.binding.intro.setVisibility(TextUtils.isEmpty(intro) ? View.GONE : View.VISIBLE);
        String meta = LegadoBookService.metaLine(item.wordCount, item.kind);
        holder.binding.meta.setText(meta);
        holder.binding.meta.setVisibility(TextUtils.isEmpty(meta) ? View.GONE : View.VISIBLE);
        holder.binding.latest.setText(TextUtils.isEmpty(item.lastChapter) ? "最新章节：暂无" : "最新：" + item.lastChapter);
        if (TextUtils.isEmpty(item.coverUrl)) {
            holder.binding.cover.setImageResource(R.drawable.ic_logo);
        } else {
            Glide.with(holder.binding.cover).load(item.coverUrl)
                    .placeholder(R.drawable.ic_logo)
                    .error(R.drawable.ic_logo)
                    .diskCacheStrategy(DiskCacheStrategy.ALL)
                    .into(holder.binding.cover);
        }
        holder.binding.getRoot().setOnClickListener(v -> {
            if (listener != null) listener.onBookClick(item);
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class Holder extends RecyclerView.ViewHolder {
        final ItemLegadoBrowseBinding binding;

        Holder(ItemLegadoBrowseBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }
}
