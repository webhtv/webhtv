package com.fongmi.android.tv.ui.adapter;

import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.databinding.AdapterRelateBinding;
import com.fongmi.android.tv.utils.ImgUtil;
import com.fongmi.android.tv.utils.ResUtil;

import java.util.ArrayList;
import java.util.List;

/**
 * 详情页「相关作品」（季）：一项一张小图标 + 名字，整行画在线路上方。
 *
 * <p>数据只有一个来源——`Vod.getRelates()`，也就是响应里与 `vod_play_from` 同级的
 * `vod_relates`。源不给就 {@link #isEmpty()}，调用方把整行 GONE 掉，详情页与以前一模一样。
 *
 * <p>{@code vod_tag=folder} 的项是二级目录，点了往下一层列表；其余项点了就地换片（同一
 * 详情页重取详情），当前项用 activated 标出来。
 */
public class RelateAdapter extends RecyclerView.Adapter<RelateAdapter.ViewHolder> {

    public interface OnClickListener {

        void onItemClick(Vod item);
    }

    private final OnClickListener mListener;
    private final List<Vod> mItems;
    private String currentId;

    public RelateAdapter(OnClickListener listener) {
        this.mListener = listener;
        this.mItems = new ArrayList<>();
        this.currentId = "";
    }

    public void addAll(List<Vod> items, String currentId) {
        mItems.clear();
        if (items != null) mItems.addAll(items);
        this.currentId = currentId == null ? "" : currentId;
        notifyDataSetChanged();
    }

    public void clear() {
        mItems.clear();
        currentId = "";
        notifyDataSetChanged();
    }

    public boolean isEmpty() {
        return mItems.isEmpty();
    }

    public List<Vod> getItems() {
        return mItems;
    }

    @Override
    public int getItemCount() {
        return mItems.size();
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new ViewHolder(AdapterRelateBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        Vod item = mItems.get(position);
        holder.item = item;
        holder.binding.text.setText(item.getName());
        // 图标是缩小版封面：宽 28dp、高 38dp，按封面比例裁切；地址为空时落文字兜底。
        bindIcon(holder);
        boolean current = !TextUtils.isEmpty(currentId) && currentId.equals(item.getId());
        holder.binding.getRoot().setActivated(current);
        holder.binding.getRoot().setSelected(current);
        // 焦点只属于电视：遥控器要走位。触屏端不参与焦点，第一次点击直接就是 onClick
        // （带了 focusableInTouchMode 的项在触摸模式下第一次按下只挪焦点、把这次点击吞掉，要点第二次）。
        boolean tv = com.fongmi.android.tv.utils.Util.isLeanback();
        holder.binding.getRoot().setFocusable(tv);
        holder.binding.getRoot().setFocusableInTouchMode(false);
        holder.binding.getRoot().setOnClickListener(v -> mListener.onItemClick(item));
    }

    /**
     * 一格真正进入窗口时补一次图标。
     *
     * <p>电视端这一行是遥控器走位在滚：屏幕外的格子先被量、被绑，图片请求也在那时发起；
     * 等它真滚进窗口时，视图可能刚被复用重绑、ImageView 上的在途请求已经被新的一次顶掉或
     * clear 掉，图标位就空着（同一个地址再取一次走 Glide 内存/磁盘缓存，代价是一次命中）。
     * 所以「进了窗口这个格子必须有图」这件事在附着时兜一次，而不是只押在 bind 那一次上。
     */
    @Override
    public void onViewAttachedToWindow(@NonNull ViewHolder holder) {
        super.onViewAttachedToWindow(holder);
        bindIcon(holder);
    }

    /** 复用的格子不许留着上一项的图标：清图同时清掉这一格记着的地址。 */
    @Override
    public void onViewRecycled(@NonNull ViewHolder holder) {
        super.onViewRecycled(holder);
        holder.item = null;
        holder.iconUrl = null;
        ImgUtil.clear(holder.binding.icon);
    }

    /**
     * 按「这一格现在属于哪一项 + 图标位有没有图」补图：有图且地址没变就不再重复发起，
     * 没图或换了项才发。bind 与 attach 共用这一处，避免两处各自判断、状态漂移。
     *
     * <p>没有封面（地址为空，或取图失败）就不留空位：图标位整个收起来，只显示名字。
     * 以前落的是 ImgUtil 的「文字兜底」——在 28×38 的框里画名字首字，实际看着就是一块空白。
     */
    private void bindIcon(ViewHolder holder) {
        Vod item = holder.item;
        if (item == null) return;
        String url = item.getPic();
        if (TextUtils.isEmpty(url)) {
            holder.iconUrl = "";
            holder.binding.icon.setVisibility(View.GONE);
            return;
        }
        boolean shown = holder.binding.icon.getVisibility() == View.VISIBLE && holder.binding.icon.getDrawable() != null;
        if (shown && TextUtils.equals(holder.iconUrl, url)) return;
        holder.iconUrl = url;
        // 事件驱动的一行取证（只在真的发起取图时打）：下次真机若还有空格子，这条能区分
        // 「没发起」「发起在 attach 补的」还是「地址为空直接收起了图标位」。
        com.github.catvod.crawler.SpiderDebug.log("relate", "图标 发起 pos=%d shown=%s url=%s", holder.getBindingAdapterPosition(), shown,
                url.length() > 96 ? url.substring(0, 96) : url);
        ImgUtil.loadOrHide(url, holder.binding.icon, ResUtil.dp2px(28), ResUtil.dp2px(38));
    }

    public static class ViewHolder extends RecyclerView.ViewHolder {

        private final AdapterRelateBinding binding;
        /** 这一格当前绑的是哪一项 / 哪一个图标地址：attach 补图时用它判断该不该再发一次。 */
        private Vod item;
        private String iconUrl;

        ViewHolder(@NonNull AdapterRelateBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }
}
