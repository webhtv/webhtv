package com.fongmi.android.tv.ui.adapter;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.databinding.AdapterQuickBinding;
import com.fongmi.android.tv.setting.SiteHealthStore;
import com.fongmi.android.tv.ui.custom.RecyclerSafe;
import com.fongmi.android.tv.utils.ResUtil;

import java.util.ArrayList;
import java.util.List;

public class QuickAdapter extends RecyclerView.Adapter<QuickAdapter.ViewHolder> {

    private final OnClickListener mListener;
    private final List<Vod> mItems;
    private RecyclerView mRecyclerView;
    private int width;
    private int nextFocusUp;
    private int nextFocusDown;

    public QuickAdapter(OnClickListener listener) {
        mListener = listener;
        mItems = new ArrayList<>();
        int space = ResUtil.dp2px(24) + ResUtil.dp2px(32);
        width = (ResUtil.getScreenWidth() - space) / 4;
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

    public void addAll(List<Vod> items) {
        if (items == null || items.isEmpty()) return;
        List<Vod> copy = new ArrayList<>(items);
        RecyclerSafe.run(mRecyclerView, () -> {
            int start = mItems.size();
            mItems.addAll(copy);
            notifyItemRangeInserted(start, copy.size());
        });
    }

    public void remove(int position) {
        RecyclerSafe.run(mRecyclerView, () -> {
            if (position < 0 || position >= mItems.size()) return;
            mItems.remove(position);
            notifyItemRemoved(position);
        });
    }

    public void clear() {
        RecyclerSafe.run(mRecyclerView, () -> {
            mItems.clear();
            notifyDataSetChanged();
        });
    }

    public void setNextFocus(int nextFocusUp, int nextFocusDown) {
        if (this.nextFocusUp == nextFocusUp && this.nextFocusDown == nextFocusDown) return;
        this.nextFocusUp = nextFocusUp;
        this.nextFocusDown = nextFocusDown;
        RecyclerSafe.updateChildFocusIds(mRecyclerView, View.NO_ID, nextFocusUp, nextFocusDown);
    }

    public void setWidth(int width) {
        if (this.width == width) return;
        this.width = width;
        RecyclerSafe.run(mRecyclerView, this::notifyDataSetChanged);
    }

    public Vod get(int position) {
        return mItems.get(position);
    }

    public int getBestPosition() {
        int position = 0;
        for (int i = 1; i < mItems.size(); i++) {
            if (SiteHealthStore.compareVods(mItems.get(i), mItems.get(position)) < 0) position = i;
        }
        return position;
    }

    @Override
    public int getItemCount() {
        return mItems.size();
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ViewHolder holder = new ViewHolder(AdapterQuickBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
        holder.binding.getRoot().getLayoutParams().width = width;
        return holder;
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        Vod item = mItems.get(position);
        holder.binding.name.setText(item.getName());
        holder.binding.site.setText(item.getSiteName());
        holder.binding.remark.setText(item.getRemarks());
        holder.binding.getRoot().setNextFocusUpId(nextFocusUp == 0 ? View.NO_ID : nextFocusUp);
        holder.binding.getRoot().setNextFocusDownId(nextFocusDown == 0 ? View.NO_ID : nextFocusDown);
        holder.binding.getRoot().setOnClickListener(v -> mListener.onItemClick(item));
    }

    @Override
    public void onViewAttachedToWindow(@NonNull ViewHolder holder) {
        super.onViewAttachedToWindow(holder);
        holder.itemView.setNextFocusUpId(nextFocusUp == 0 ? View.NO_ID : nextFocusUp);
        holder.itemView.setNextFocusDownId(nextFocusDown == 0 ? View.NO_ID : nextFocusDown);
    }

    public interface OnClickListener {

        void onItemClick(Vod item);
    }

    public static class ViewHolder extends RecyclerView.ViewHolder {

        private final AdapterQuickBinding binding;

        ViewHolder(@NonNull AdapterQuickBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }
}
