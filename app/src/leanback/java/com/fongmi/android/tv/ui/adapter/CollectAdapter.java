package com.fongmi.android.tv.ui.adapter;

import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.bean.Collect;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.databinding.AdapterTypeBinding;
import com.fongmi.android.tv.ui.custom.RecyclerSafe;
import com.fongmi.android.tv.utils.ResUtil;

import java.util.ArrayList;
import java.util.List;

public class CollectAdapter extends RecyclerView.Adapter<CollectAdapter.ViewHolder> {

    private final OnClickListener listener;
    private final List<Collect> mItems;
    private RecyclerView mRecyclerView;

    public CollectAdapter(OnClickListener listener) {
        this.listener = listener;
        mItems = new ArrayList<>();
    }

    @Override
    public void onAttachedToRecyclerView(@NonNull RecyclerView recyclerView) {
        super.onAttachedToRecyclerView(recyclerView);
        mRecyclerView = recyclerView;
    }

    @Override
    public void onDetachedFromRecyclerView(@NonNull RecyclerView recyclerView) {
        if (mRecyclerView == recyclerView) mRecyclerView = null;
        super.onDetachedFromRecyclerView(recyclerView);
    }

    public interface OnClickListener {

        void onItemClick(int position, Collect item);

        default boolean onCollectKey(int position, int keyCode, KeyEvent event) {
            return false;
        }
    }

    public void add(Collect item) {
        if (item == null) return;
        RecyclerSafe.run(mRecyclerView, () -> {
            mItems.add(item);
            notifyItemInserted(mItems.size() - 1);
        });
    }

    public void add(List<Vod> items) {
        if (items == null || items.isEmpty()) return;
        List<Vod> copy = new ArrayList<>(items);
        RecyclerSafe.run(mRecyclerView, () -> {
            if (mItems.isEmpty()) return;
            mItems.get(0).getList().addAll(copy);
        });
    }

    public void clear() {
        RecyclerSafe.run(mRecyclerView, () -> {
            mItems.clear();
            notifyDataSetChanged();
        });
    }

    public Collect get(int position) {
        return mItems.get(position);
    }

    public Collect getActivated() {
        return mItems.isEmpty() ? Collect.all() : mItems.get(getPosition());
    }

    public int getPosition() {
        for (int i = 0; i < mItems.size(); i++) if (mItems.get(i).isSelected()) return i;
        return 0;
    }

    public void setSelected(int position) {
        if (position < 0 || position >= mItems.size()) return;
        int previous = -1;
        for (int i = 0; i < mItems.size(); i++) {
            if (mItems.get(i).isSelected()) {
                previous = i;
                break;
            }
        }
        if (previous == position && mItems.get(position).isSelected()) return;
        for (int i = 0; i < mItems.size(); i++) if (i != position) mItems.get(i).setSelected(false);
        mItems.get(position).setSelected(true);
        final int previousPosition = previous;
        RecyclerSafe.run(mRecyclerView, () -> {
            if (previousPosition >= 0 && previousPosition < mItems.size()) notifyItemChanged(previousPosition);
            if (position >= 0 && position < mItems.size() && position != previousPosition) notifyItemChanged(position);
        });
    }

    @Override
    public int getItemCount() {
        return mItems.size();
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new ViewHolder(AdapterTypeBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        Collect item = mItems.get(position);
        holder.binding.text.getLayoutParams().width = ResUtil.dp2px(160);
        holder.binding.text.setSingleLine(true);
        holder.binding.text.setEllipsize(android.text.TextUtils.TruncateAt.MARQUEE);
        holder.binding.text.setMarqueeRepeatLimit(-1);
        holder.binding.text.setHorizontallyScrolling(true);
        holder.binding.getRoot().setSelected(item.isSelected());
        holder.binding.getRoot().setOnClickListener(v -> {
            int adapterPosition = holder.getBindingAdapterPosition();
            if (listener != null && adapterPosition >= 0) listener.onItemClick(adapterPosition, item);
        });
        holder.binding.getRoot().setOnKeyListener((v, keyCode, event) -> {
            int adapterPosition = holder.getBindingAdapterPosition();
            return listener != null && adapterPosition >= 0 && listener.onCollectKey(adapterPosition, keyCode, event);
        });
        holder.binding.text.setText(item.getSite().getName());
        holder.binding.text.setSelected(holder.binding.text.hasFocus() || item.isSelected());
        holder.binding.text.setOnFocusChangeListener((v, hasFocus) -> holder.binding.text.setSelected(hasFocus || item.isSelected()));
    }

    public static class ViewHolder extends RecyclerView.ViewHolder {

        private final AdapterTypeBinding binding;

        ViewHolder(@NonNull AdapterTypeBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }
}
