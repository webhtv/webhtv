package com.fongmi.android.tv.ui.adapter;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.databinding.AdapterEpisodeBinding;
import com.fongmi.android.tv.ui.custom.RecyclerSafe;
import com.fongmi.android.tv.utils.EpisodeTitleCompact;
import com.fongmi.android.tv.utils.ResUtil;

import java.util.ArrayList;
import java.util.List;

public class EpisodeAdapter extends RecyclerView.Adapter<EpisodeAdapter.ViewHolder> {

    private final OnClickListener mListener;
    private final List<Episode> mItems;
    private final int maxWidth;
    private final int spacing;
    private RecyclerView mRecyclerView;
    private View.OnKeyListener keyListener;
    private int nextFocusDown;
    private int nextFocusUp;
    private int column;

    public EpisodeAdapter(OnClickListener listener) {
        this(listener, ResUtil.getScreenWidth() - ResUtil.dp2px(48));
    }

    public EpisodeAdapter(OnClickListener listener, int maxWidth) {
        mListener = listener;
        mItems = new ArrayList<>();
        this.maxWidth = Math.max(ResUtil.dp2px(240), maxWidth);
        spacing = ResUtil.dp2px(8);
        column = 1;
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

    public void addAll(List<Episode> items) {
        List<Episode> copy = items == null ? new ArrayList<>() : new ArrayList<>(items);
        EpisodeTitleCompact.apply(copy);
        RecyclerSafe.run(mRecyclerView, () -> {
            mItems.clear();
            mItems.addAll(copy);
            notifyDataSetChanged();
        });
    }

    public void clear() {
        RecyclerSafe.run(mRecyclerView, () -> {
            mItems.clear();
            notifyDataSetChanged();
        });
    }

    public int getPosition() {
        for (int i = 0; i < mItems.size(); i++) if (mItems.get(i).isSelected()) return i;
        return 0;
    }

    public int getSelectedPosition() {
        for (int i = 0; i < mItems.size(); i++) if (mItems.get(i).isSelected()) return i;
        return RecyclerView.NO_POSITION;
    }

    public int indexOf(Episode item) {
        return mItems.indexOf(item);
    }

    public void notifySelectionChanged(int oldPosition, int newPosition) {
        RecyclerSafe.run(mRecyclerView, () -> {
            int count = getItemCount();
            if (oldPosition >= 0 && oldPosition < count) notifyItemChanged(oldPosition);
            if (newPosition >= 0 && newPosition < count && newPosition != oldPosition) notifyItemChanged(newPosition);
        });
    }

    public Episode getActivated() {
        return mItems.isEmpty() ? new Episode() : mItems.get(getPosition());
    }

    public Episode getNext() {
        if (mItems.isEmpty()) return new Episode();
        int current = getPosition();
        int max = getItemCount() - 1;
        current = ++current > max ? max : current;
        return mItems.get(current);
    }

    public Episode getPrev() {
        if (mItems.isEmpty()) return new Episode();
        int current = getPosition();
        current = --current < 0 ? 0 : current;
        return mItems.get(current);
    }

    public void setNextFocusDown(int nextFocusDown) {
        if (this.nextFocusDown == nextFocusDown) return;
        this.nextFocusDown = nextFocusDown;
        updateAttachedFocusIds();
    }

    public void setNextFocusUp(int nextFocusUp) {
        if (this.nextFocusUp == nextFocusUp) return;
        this.nextFocusUp = nextFocusUp;
        updateAttachedFocusIds();
    }

    private void updateAttachedFocusIds() {
        if (mRecyclerView == null) return;
        int count = getItemCount();
        for (int i = 0; i < mRecyclerView.getChildCount(); i++) {
            View child = mRecyclerView.getChildAt(i);
            RecyclerView.ViewHolder holder = child == null ? null : mRecyclerView.getChildViewHolder(child);
            if (!(holder instanceof ViewHolder vh)) continue;
            int pos = holder.getBindingAdapterPosition();
            if (pos == RecyclerView.NO_POSITION) continue;
            vh.binding.text.setNextFocusUpId(pos < column && nextFocusUp != 0 ? nextFocusUp : View.NO_ID);
            vh.binding.text.setNextFocusDownId(pos >= count - column && nextFocusDown != 0 ? nextFocusDown : View.NO_ID);
        }
    }

    public void setOnKeyListener(View.OnKeyListener keyListener) {
        this.keyListener = keyListener;
        RecyclerSafe.run(mRecyclerView, this::notifyDataSetChanged);
    }

    public void setColumn(int column) {
        column = Math.max(1, column);
        if (this.column == column) return;
        this.column = column;
    }

    public int getColumn() {
        return column;
    }

    public static int getColumn(List<Episode> items) {
        return getColumn(items, ResUtil.getScreenWidth() - ResUtil.dp2px(48));
    }

    public static int getColumn(List<Episode> items, int maxWidth) {
        int maxTextWidth = 0;
        maxWidth = Math.max(ResUtil.dp2px(240), maxWidth);
        int spacing = ResUtil.dp2px(8);
        int padding = ResUtil.dp2px(40);
        EpisodeTitleCompact.apply(items);
        for (Episode item : items) maxTextWidth = Math.max(maxTextWidth, ResUtil.getTextWidth(item.getDisplayName(), 16) + padding);
        for (int candidate : new int[]{8, 6, 5, 4, 3, 2}) {
            int width = (maxWidth - spacing * (candidate - 1)) / candidate;
            if (maxTextWidth <= width) return candidate;
        }
        return 2;
    }

    private int getWidth() {
        return (maxWidth - spacing * (column - 1)) / column;
    }

    @Override
    public int getItemCount() {
        return mItems.size();
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new ViewHolder(AdapterEpisodeBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        Episode item = mItems.get(position);
        holder.binding.text.getLayoutParams().width = getWidth();
        holder.binding.text.setNextFocusUpId(position < column && nextFocusUp != 0 ? nextFocusUp : View.NO_ID);
        holder.binding.text.setNextFocusDownId(position >= getItemCount() - column && nextFocusDown != 0 ? nextFocusDown : View.NO_ID);
        holder.binding.text.setSelected(item.isSelected());
        holder.binding.text.setText(item.getDisplayName());
        holder.binding.text.setOnKeyListener(keyListener);
        holder.binding.getRoot().setOnClickListener(v -> mListener.onItemClick(item));
    }

    @Override
    public void onViewAttachedToWindow(@NonNull ViewHolder holder) {
        super.onViewAttachedToWindow(holder);
        int position = holder.getBindingAdapterPosition();
        if (position == RecyclerView.NO_POSITION) return;
        View target = holder.itemView.findViewById(R.id.text);
        if (target == null) target = holder.itemView;
        target.setNextFocusUpId(position < column && nextFocusUp != 0 ? nextFocusUp : View.NO_ID);
        target.setNextFocusDownId(position >= getItemCount() - column && nextFocusDown != 0 ? nextFocusDown : View.NO_ID);
    }

    public interface OnClickListener {

        void onItemClick(Episode item);
    }

    public static class ViewHolder extends RecyclerView.ViewHolder {

        private final AdapterEpisodeBinding binding;

        ViewHolder(@NonNull AdapterEpisodeBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }
}
