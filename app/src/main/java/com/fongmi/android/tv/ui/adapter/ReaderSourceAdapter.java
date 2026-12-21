package com.fongmi.android.tv.ui.adapter;

import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.fongmi.android.tv.databinding.ItemReaderSourceBinding;
import com.fongmi.android.tv.reader.source.LegadoSource;
import com.fongmi.android.tv.utils.RowFocusChain;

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
    /** 列表第一条按上键要落到的地方（顶部第二行的"选择"），由 Activity 注入。 */
    private View firstRowUpTarget;

    public ReaderSourceAdapter(OnClickListener listener) {
        this.listener = listener;
    }

    public void setFirstRowUpTarget(View target) {
        this.firstRowUpTarget = target;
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
        // 整行与行内两个按钮之间补左右通路：整行右键进"停用/启用"，按钮左键回整行。
        // 第一条再额外接管上键：默认几何会跳过顶部第二行（过滤/选择）落到顶部按钮行。
        RowFocusChain.bind(holder.binding.getRoot(), position == 0 ? firstRowUpTarget : null,
                holder.binding.toggle, holder.binding.delete);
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
