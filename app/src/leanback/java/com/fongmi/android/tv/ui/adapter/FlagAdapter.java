package com.fongmi.android.tv.ui.adapter;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.Flag;
import com.fongmi.android.tv.databinding.AdapterFlagBinding;
import com.fongmi.android.tv.ui.custom.RecyclerSafe;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class FlagAdapter extends RecyclerView.Adapter<FlagAdapter.ViewHolder> {

    private final OnClickListener mListener;
    private final List<Flag> mItems;
    private RecyclerView mRecyclerView;
    private View.OnKeyListener keyListener;
    private int nextFocusDown;

    public FlagAdapter(OnClickListener listener) {
        mListener = listener;
        mItems = new ArrayList<>();
        nextFocusDown = R.id.episode;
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

    public void addAll(List<Flag> items) {
        List<Flag> copy = items == null ? Collections.emptyList() : new ArrayList<>(items);
        RecyclerSafe.run(mRecyclerView, () -> {
            mItems.clear();
            mItems.addAll(copy);
            notifyDataSetChanged();
        });
    }

    public void add(Flag item) {
        if (item == null) return;
        RecyclerSafe.run(mRecyclerView, () -> {
            mItems.add(item);
            notifyItemInserted(mItems.size() - 1);
        });
    }

    public void clear() {
        RecyclerSafe.run(mRecyclerView, () -> {
            mItems.clear();
            notifyDataSetChanged();
        });
    }

    public Flag get(int position) {
        if (position < 0 || position >= mItems.size()) return new Flag();
        return mItems.get(position);
    }

    public List<Flag> getItems() {
        return mItems;
    }

    public int indexOf(Flag item) {
        return mItems.indexOf(item);
    }

    public int getPosition() {
        int position = getSelectedPosition();
        return position == RecyclerView.NO_POSITION ? 0 : position;
    }

    public int getSelectedPosition() {
        for (int i = 0; i < mItems.size(); i++) if (mItems.get(i).isSelected()) return i;
        return RecyclerView.NO_POSITION;
    }

    public Flag getActivated() {
        if (mItems.isEmpty()) return new Flag();
        return mItems.get(getPosition());
    }

    public void setSelected(Flag item) {
        if (mItems.isEmpty() || item == null) return;
        if (indexOf(item) == -1) item.setFlag(mItems.get(0).getFlag());
        for (Flag flag : mItems) flag.setSelected(item);
    }

    public void toggle(Episode item) {
        int flagPosition = getPosition();
        for (int i = 0; i < mItems.size(); i++) mItems.get(i).toggle(flagPosition == i, item);
    }

    public void reverse() {
        RecyclerSafe.run(mRecyclerView, () -> {
            for (Flag flag : mItems) Collections.reverse(flag.getEpisodes());
            notifyDataSetChanged();
        });
    }

    public void setNextFocusDown(int nextFocusDown) {
        if (this.nextFocusDown == nextFocusDown) return;
        this.nextFocusDown = nextFocusDown;
        RecyclerSafe.updateChildFocusIds(mRecyclerView, R.id.text, -1, nextFocusDown);
    }

    public void setOnKeyListener(View.OnKeyListener keyListener) {
        this.keyListener = keyListener;
        RecyclerSafe.run(mRecyclerView, this::notifyDataSetChanged);
    }

    @Override
    public int getItemCount() {
        return mItems.size();
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new ViewHolder(AdapterFlagBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        Flag item = mItems.get(position);
        holder.binding.text.setText(item.getShow());
        holder.binding.text.setSelected(item.isSelected());
        holder.binding.text.setNextFocusDownId(nextFocusDown == 0 ? View.NO_ID : nextFocusDown);
        holder.binding.text.setOnKeyListener(keyListener);
        holder.binding.getRoot().setOnClickListener(v -> mListener.onItemClick(item));
    }

    @Override
    public void onViewAttachedToWindow(@NonNull ViewHolder holder) {
        super.onViewAttachedToWindow(holder);
        View target = holder.itemView.findViewById(R.id.text);
        if (target == null) target = holder.itemView;
        target.setNextFocusDownId(nextFocusDown == 0 ? View.NO_ID : nextFocusDown);
    }

    public interface OnClickListener {

        void onItemClick(Flag item);
    }

    public static class ViewHolder extends RecyclerView.ViewHolder {

        private final AdapterFlagBinding binding;

        ViewHolder(@NonNull AdapterFlagBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }
}
