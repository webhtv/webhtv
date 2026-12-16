package com.fongmi.android.tv.ui.adapter;

import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.fongmi.android.tv.databinding.ItemLegadoGroupBinding;
import com.fongmi.android.tv.reader.source.LegadoSearchSession;

import java.util.ArrayList;
import java.util.List;

/** 搜索结果按「书名 + 作者」聚合，角标是来源数，和 Legado 搜索列表一致。 */
public class LegadoSearchGroupAdapter extends RecyclerView.Adapter<LegadoSearchGroupAdapter.Holder> {

    public interface OnClickListener {
        void onGroupClick(LegadoSearchSession.Group group);
    }

    private final List<LegadoSearchSession.Group> items = new ArrayList<>();
    private final OnClickListener listener;

    public LegadoSearchGroupAdapter(OnClickListener listener) {
        this.listener = listener;
    }

    /**
     * 搜索过程中每个书源返回都会重刷一次列表，若整表 notifyDataSetChanged，
     * 电视端焦点会被整体回收落到返回按钮上，导致“搜索中选不中任何结果”。
     * 所以运行中按 key 做增量：已有的原位更新、新出现的追加；结束时才按最终顺序整表刷新。
     */
    public void setItems(List<LegadoSearchSession.Group> list, boolean reconcile) {
        List<LegadoSearchSession.Group> target = list == null ? new ArrayList<>() : list;
        if (!reconcile) {
            items.clear();
            items.addAll(target);
            notifyDataSetChanged();
            return;
        }
        // 1) 删掉已经不存在的分组（从后往前删，索引不漂移）
        for (int i = items.size() - 1; i >= 0; i--) {
            if (indexOfKey(target, items.get(i).key) < 0) {
                items.remove(i);
                notifyItemRemoved(i);
            }
        }
        // 2) 追加新分组，原位更新计数等变化
        for (int i = 0; i < target.size(); i++) {
            LegadoSearchSession.Group group = target.get(i);
            int pos = indexOfKey(items, group.key);
            if (pos < 0) {
                items.add(group);
                notifyItemInserted(items.size() - 1);
            } else {
                // Group 对象是同一实例、内部源数会原地增长，所以不能比引用，直接重绑这一项
                items.set(pos, group);
                notifyItemChanged(pos);
            }
        }
    }

    public String keyAt(int position) {
        if (position < 0 || position >= items.size()) return null;
        return items.get(position).key;
    }

    public int positionOf(String key) {
        return indexOfKey(items, key);
    }

    private int indexOfKey(List<LegadoSearchSession.Group> list, String key) {
        if (key == null) return -1;
        for (int i = 0; i < list.size(); i++) {
            if (key.equals(list.get(i).key)) return i;
        }
        return -1;
    }

    public void setItems(List<LegadoSearchSession.Group> list) {
        setItems(list, false);
    }

    public int size() {
        return items.size();
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new Holder(ItemLegadoGroupBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        LegadoSearchSession.Group group = items.get(position);
        holder.binding.name.setText(TextUtils.isEmpty(group.name) ? "未命名" : group.name);
        String author = TextUtils.isEmpty(group.author) ? "作者未知" : group.author;
        holder.binding.meta.setText(author + "  ·  " + group.sourceCount() + " 个书源");
        holder.binding.count.setText(String.valueOf(group.sourceCount()));
        holder.binding.count.setVisibility(View.VISIBLE);
        holder.binding.getRoot().setOnClickListener(v -> {
            if (listener != null) listener.onGroupClick(group);
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class Holder extends RecyclerView.ViewHolder {
        final ItemLegadoGroupBinding binding;

        Holder(ItemLegadoGroupBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }
}
