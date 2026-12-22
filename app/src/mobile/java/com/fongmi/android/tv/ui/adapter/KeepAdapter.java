package com.fongmi.android.tv.ui.adapter;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.fongmi.android.tv.bean.Keep;
import com.fongmi.android.tv.databinding.AdapterVodBinding;
import com.fongmi.android.tv.utils.ImgUtil;

import java.util.List;

public class KeepAdapter extends BaseDiffAdapter<Keep, KeepAdapter.ViewHolder> {

    private static final Object PAYLOAD_MARQUEE = new Object();
    private final OnClickListener listener;
    private int width, height;
    private int marqueeFirst = RecyclerView.NO_POSITION;
    private int marqueeLast = RecyclerView.NO_POSITION;
    private boolean delete;
    private boolean lock;
    /** 锁定模式下“已锁定”条目的中间锁透明度：淡显以区分状态。 */
    private static final float LOCK_ON_ALPHA = 0.5f;

    public KeepAdapter(OnClickListener listener) {
        this.listener = listener;
    }

    public interface OnClickListener {

        void onItemClick(Keep item);

        void onItemLock(Keep item);

        void onItemDelete(Keep item);

        boolean onLongClick();
    }

    public void setSize(int[] size) {
        this.width = size[0];
        this.height = size[1];
    }

    public void setMarqueeRange(int firstPosition, int lastPosition) {
        if (firstPosition == RecyclerView.NO_POSITION || lastPosition == RecyclerView.NO_POSITION || firstPosition > lastPosition) {
            firstPosition = RecyclerView.NO_POSITION;
            lastPosition = RecyclerView.NO_POSITION;
        }
        if (marqueeFirst == firstPosition && marqueeLast == lastPosition) return;
        int changedFirst = marqueeFirst == RecyclerView.NO_POSITION ? firstPosition : firstPosition == RecyclerView.NO_POSITION ? marqueeFirst : Math.min(marqueeFirst, firstPosition);
        int changedLast = Math.max(marqueeLast, lastPosition);
        marqueeFirst = firstPosition;
        marqueeLast = lastPosition;
        if (changedFirst >= 0 && changedFirst < getItemCount()) {
            changedLast = Math.min(changedLast, getItemCount() - 1);
            notifyItemRangeChanged(changedFirst, changedLast - changedFirst + 1, PAYLOAD_MARQUEE);
        }
    }

    public boolean isDelete() {
        return delete;
    }

    public void setDelete(boolean delete) {
        this.delete = delete;
        notifyItemRangeChanged(0, getItemCount());
    }

    public boolean isLock() {
        return lock;
    }

    public void setLock(boolean lock) {
        this.lock = lock;
        notifyItemRangeChanged(0, getItemCount());
    }

    @Override
    public void clear() {
        super.clear();
        setDelete(false);
        // 清空也必须尊重锁定，不能从适配器绕过去。
        Keep.deleteUnlocked();
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ViewHolder holder = new ViewHolder(AdapterVodBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
        holder.binding.getRoot().getLayoutParams().width = width;
        holder.binding.image.getLayoutParams().height = height;
        return holder;
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        Keep item = getItem(position);
        holder.binding.name.setText(item.getVodName());
        holder.setMarquee(isMarqueePosition(position));
        holder.binding.remark.setVisibility(View.GONE);
        holder.binding.site.setVisibility(View.VISIBLE);
        holder.binding.site.setText(item.getSiteName());
        holder.binding.playback.setVisibility(View.GONE);
        holder.binding.progress.setVisibility(View.GONE);
        holder.binding.delete.setVisibility(!delete ? View.GONE : View.VISIBLE);
        // 锁定模式下每个条目都显示中间锁：未锁定＝正常不透明（提示可点锁上），
        // 已锁定＝同一把锁淡显，配合右下角小锁区分状态，避免只有一条记录时看不出是否进了锁模式。
        holder.binding.lock.setVisibility(lock ? View.VISIBLE : View.GONE);
        holder.binding.lock.setAlpha(item.isLocked() ? LOCK_ON_ALPHA : 1.0f);
        holder.binding.lockBadge.setVisibility(item.isLocked() ? View.VISIBLE : View.GONE);
        ImgUtil.load(item.getVodName(), item.getVodPic(), holder.binding.image);
        setClickListener(holder.binding.getRoot(), item);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position, @NonNull List<Object> payloads) {
        if (payloads.contains(PAYLOAD_MARQUEE)) holder.setMarquee(isMarqueePosition(position));
        else super.onBindViewHolder(holder, position, payloads);
    }

    private boolean isMarqueePosition(int position) {
        return position >= marqueeFirst && position <= marqueeLast;
    }

    private void setClickListener(View root, Keep item) {
        root.setOnLongClickListener(view -> listener.onLongClick());
        root.setOnClickListener(view -> {
            if (isLock()) listener.onItemLock(item);
            else if (isDelete()) listener.onItemDelete(item);
            else listener.onItemClick(item);
        });
    }

    public class ViewHolder extends RecyclerView.ViewHolder {

        private final AdapterVodBinding binding;

        ViewHolder(@NonNull AdapterVodBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        private void setMarquee(boolean active) {
            binding.name.setSelected(active);
            binding.remark.setSelected(active);
        }
    }
}
