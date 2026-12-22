package com.fongmi.android.tv.ui.adapter;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.fongmi.android.tv.Product;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.databinding.AdapterVodBinding;
import com.fongmi.android.tv.ui.helper.TvFocusScale;
import com.fongmi.android.tv.utils.ImgUtil;
import com.fongmi.android.tv.utils.ResUtil;

public class HistoryAdapter extends BaseDiffAdapter<History, HistoryAdapter.ViewHolder> {

    private final OnClickListener listener;
    private int width, height;
    private boolean delete;
    private boolean lock;
    /** 锁定模式下“已锁定”条目的中间锁透明度：淡显以区分状态。 */
    private static final float LOCK_ON_ALPHA = 0.5f;

    public HistoryAdapter(OnClickListener listener) {
        this.listener = listener;
        setLayoutSize();
    }

    public interface OnClickListener {

        void onItemClick(History item);

        void onItemLock(History item);

        void onItemDelete(History item, int position);

        boolean onLongClick();
    }

    private void setLayoutSize() {
        int space = ResUtil.dp2px(48) + ResUtil.dp2px(16 * (Product.getColumn() - 1));
        int base = ResUtil.getScreenWidth() - space;
        width = base / Product.getColumn();
        height = (int) (width / 0.75f);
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
        History.deleteUnlockedForDisplay();
    }

    private void setClickListener(ViewHolder holder, History item) {
        View root = holder.itemView;
        root.setOnLongClickListener(view -> listener.onLongClick());
        root.setOnClickListener(view -> {
            if (isLock()) listener.onItemLock(item);
            else if (isDelete()) listener.onItemDelete(item, holder.getBindingAdapterPosition());
            else listener.onItemClick(item);
        });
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
        History item = getItem(position);
        String remark = item.getVodRemarks();
        boolean same = item.getVodName().equals(remark);
        setClickListener(holder, item);
        holder.binding.name.setText(item.getVodName());
        holder.binding.site.setText(item.getSiteName());
        holder.binding.remark.setText(remark);
        holder.setMarquee(holder.itemView.hasFocus());
        holder.binding.site.setVisibility(item.getSiteVisible());
        holder.binding.playback.setText(item.getPlaybackTimeText());
        holder.binding.playback.setVisibility(!delete && item.hasPlaybackTime() ? View.VISIBLE : View.GONE);
        setProgress(holder.binding, item);
        holder.binding.delete.setVisibility(!delete ? View.GONE : View.VISIBLE);
        // 锁定模式下每个条目都显示中间锁：未锁定＝正常不透明（提示可点锁上），
        // 已锁定＝同一把锁淡显，配合右下角小锁区分状态，避免只有一条记录时看不出是否进了锁模式。
        holder.binding.lock.setVisibility(lock ? View.VISIBLE : View.GONE);
        holder.binding.lock.setAlpha(item.isLocked() ? LOCK_ON_ALPHA : 1.0f);
        holder.binding.lockBadge.setVisibility(item.isLocked() ? View.VISIBLE : View.GONE);
        holder.binding.remark.setVisibility(same ? View.INVISIBLE : View.VISIBLE);
        ImgUtil.load(item.getVodName(), item.getVodPic(), holder.binding.image);
    }

    private void setProgress(AdapterVodBinding binding, History item) {
        int duration = (int) Math.min(Integer.MAX_VALUE, Math.max(0, item.getDuration()));
        int progress = (int) Math.min(Integer.MAX_VALUE, Math.max(0, item.getPosition()));
        binding.progress.setVisibility(View.VISIBLE);
        binding.progress.setMax(duration > 0 ? duration : 1);
        binding.progress.setProgress(duration > 0 ? Math.min(progress, duration) : 0, true);
    }

    public class ViewHolder extends RecyclerView.ViewHolder {

        private final AdapterVodBinding binding;

        public ViewHolder(@NonNull AdapterVodBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
            setFocusListener();
        }

        private void setFocusListener() {
            itemView.setOnFocusChangeListener((v, hasFocus) -> {
                setMarquee(hasFocus);
                TvFocusScale.apply(v, hasFocus);
                v.setTranslationZ(hasFocus ? 10f : 0f);
            });
        }

        private void setMarquee(boolean active) {
            binding.name.setSelected(active);
            binding.remark.setSelected(active);
        }
    }
}
