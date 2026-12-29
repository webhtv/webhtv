package com.fongmi.android.tv.ui.adapter;

import android.content.res.ColorStateList;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.databinding.AdapterSiteBinding;
import com.fongmi.android.tv.databinding.AdapterSiteSwitchBinding;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.setting.SiteHealthStore;
import com.fongmi.android.tv.setting.SiteNameStore;
import com.fongmi.android.tv.ui.helper.SiteDialogTheme;
import com.github.catvod.crawler.SpiderDebug;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class SiteAdapter extends RecyclerView.Adapter<SiteAdapter.ViewHolder> {

    private static final int TYPE_SWITCH = 0;
    private static final int TYPE_ACTION = 1;

    private final OnClickListener listener;
    private final List<Site> allItems;
    private final List<Site> mItems;
    private final long adapterStart;
    private RecyclerView hostRecycler;
    private boolean firstBindLogged;
    private int displayLimit = Integer.MAX_VALUE;
    private int type;

    public SiteAdapter(OnClickListener listener) {
        this.adapterStart = System.currentTimeMillis();
        this.listener = listener;
        this.allItems = new ArrayList<>();
        this.mItems = new ArrayList<>();
        setHasStableIds(true);
        this.addAll();
        log("created total=%sms items=%s", cost(), mItems.size());
    }

    public interface OnClickListener {

        void onItemClick(Site item);

        boolean onItemKeyUp(int position);
    }

    public interface OnDeleteListener {

        void onDelete(Site item);
    }

    public void removeSite(Site item) {
        int position = mItems.indexOf(item);
        if (position < 0) return;
        mItems.remove(position);
        allItems.remove(item);
        if (isLayouting()) {
            // 布局期里删条目：局部移除会让 RecyclerView 用旧下标继续排布，这里排到布局之后整体刷新。
            RecyclerView recycler = hostRecycler;
            if (recycler != null) recycler.post(this::notifyDataSetChanged);
            return;
        }
        notifyItemRemoved(position);
        notifyItemRangeChanged(position, Math.max(0, getItemCount() - position));
    }

    /**
     * 面板把列表挂上来：{@link RecyclerView} 正在算布局/滚动时不能 notify
     * （{@code IllegalStateException: Cannot call this method while RecyclerView is computing a layout or scrolling}）。
     *
     * <p>TV 上这条链路是真的会踩到：删除一个站点后系统把焦点转给分组 chip，
     * 焦点回调 {@code SiteDialog.selectGroup → filter → notifyDataSetChanged} 正好发生在
     * RecyclerView 的 layout 里（removeDetachedView → clearFocus → requestFocus）。
     */
    public void attachRecycler(RecyclerView recycler) {
        this.hostRecycler = recycler;
    }

    private boolean isLayouting() {
        RecyclerView recycler = hostRecycler;
        return recycler != null && recycler.isComputingLayout();
    }

    /** 普通 notifyDataSetChanged 的安全版：布局期排到布局之后，避免把刷新塞进 layout 里。 */
    private void notifyDataSetChangedSafe() {
        RecyclerView recycler = hostRecycler;
        if (isLayouting()) {
            recycler.post(this::notifyDataSetChanged);
            return;
        }
        notifyDataSetChanged();
    }

    public void setType(int type) {
        int oldViewType = getViewType();
        this.type = type;
        if (oldViewType != getViewType()) notifyDataSetChangedSafe();
        else notifyItemRangeChanged(0, getItemCount());
    }

    public void filter(String group, String keyword) {
        String tag = group == null ? "" : group.trim();
        String text = keyword == null ? "" : keyword.trim().toLowerCase(Locale.getDefault());
        mItems.clear();
        for (Site site : allItems) {
            boolean matchGroup = site.inGroup(tag);
            boolean matchKeyword = SiteNameStore.matchesSearch(site, text);
            if (matchGroup && matchKeyword) mItems.add(site);
        }
        displayLimit = Integer.MAX_VALUE;
        notifyDataSetChangedSafe();
    }

    public void selectAll() {
        setEnable(type != 3);
    }

    public void cancelAll() {
        setEnable(type == 3);
    }

    private void addAll() {
        long collectStart = System.currentTimeMillis();
        for (Site site : VodConfig.get().getSites()) if (!site.isHide()) allItems.add(site);
        log("collect sites cost=%sms visible=%s", cost(collectStart), allItems.size());
        if (Setting.isSiteHealthDialogSort()) {
            long sortStart = System.currentTimeMillis();
            SiteHealthStore.sortSites(allItems);
            log("health sort cost=%sms visible=%s", cost(sortStart), allItems.size());
        }
        mItems.addAll(allItems);
    }

    public List<Site> getItems() {
        return mItems;
    }

    public int getTotalCount() {
        return mItems.size();
    }

    public void setDisplayLimit(int displayLimit) {
        this.displayLimit = Math.max(1, displayLimit);
    }

    public void showAll() {
        int before = getItemCount();
        displayLimit = Integer.MAX_VALUE;
        int after = getItemCount();
        if (after > before) notifyItemRangeInserted(before, after - before);
    }

    @Override
    public int getItemCount() {
        return Math.min(mItems.size(), displayLimit);
    }

    @Override
    public long getItemId(int position) {
        if (position < 0 || position >= mItems.size()) return RecyclerView.NO_ID;
        String key = mItems.get(position).getKey();
        return key == null ? position : key.hashCode();
    }

    @Override
    public int getItemViewType(int position) {
        return getViewType();
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inflater = LayoutInflater.from(parent.getContext());
        return viewType == TYPE_ACTION ? new ViewHolder(AdapterSiteBinding.inflate(inflater, parent, false)) : new ViewHolder(AdapterSiteSwitchBinding.inflate(inflater, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        Site item = mItems.get(position);
        if (!firstBindLogged) {
            firstBindLogged = true;
            log("first bind position=%s name=%s total=%sms", position, item.getName(), cost());
        }
        holder.bind(item);
    }

    private boolean getChecked(Site item) {
        if (type == 1) return item.isSearchable();
        if (type == 2) return item.isChangeable();
        return false;
    }

    private void setListener(Site item, int position) {
        if (type == 0) listener.onItemClick(item);
        if (type == 1) item.setSearchable(!item.isSearchable()).save();
        if (type == 2) item.setChangeable(!item.isChangeable()).save();
        if (type != 0) notifyItemChanged(position);
    }

    private boolean setLongListener(Site item) {
        // 网址站的长按也要进到这里：它复用同一个回调打开「站点设置」弹窗（见 SiteDialog.onDelete）。
        if (type == 0 && (item.isFile() || item.isIdjPlugin() || item.isHikerSite() || com.fongmi.android.tv.web.WebSiteStore.isWebSite(item)) && listener instanceof OnDeleteListener) {
            ((OnDeleteListener) listener).onDelete(item);
            return true;
        }
        if (type == 1) setEnable(!item.isSearchable());
        if (type == 2) setEnable(!item.isChangeable());
        return true;
    }

    private void setEnable(boolean enable) {
        if (type == 1) for (Site site : mItems) site.setSearchable(enable).save();
        if (type == 2) for (Site site : mItems) site.setChangeable(enable).save();
        notifyItemRangeChanged(0, getItemCount());
    }

    private int getViewType() {
        return type == 0 ? TYPE_SWITCH : TYPE_ACTION;
    }

    private long cost() {
        return cost(adapterStart);
    }

    private long cost(long start) {
        return System.currentTimeMillis() - start;
    }

    private void log(String msg, Object... args) {
        if (!SpiderDebug.isEnabled()) return;
        SpiderDebug.log("site-dialog", msg, args);
    }

    public class ViewHolder extends RecyclerView.ViewHolder {

        private final AdapterSiteBinding actionBinding;
        private final AdapterSiteSwitchBinding switchBinding;
        private Site item;

        ViewHolder(@NonNull AdapterSiteBinding binding) {
            super(binding.getRoot());
            this.actionBinding = binding;
            this.switchBinding = null;
            binding.getRoot().setOnClickListener(v -> click());
            binding.getRoot().setOnLongClickListener(v -> longClick());
            binding.getRoot().setOnFocusChangeListener((v, hasFocus) -> {
                binding.text.setSelected(hasFocus || isSelected());
                SiteDialogTheme.updateSiteText(binding.text, hasFocus, isSelected());
            });
            binding.getRoot().setOnKeyListener((v, keyCode, event) -> onKey(keyCode, event));
        }

        ViewHolder(@NonNull AdapterSiteSwitchBinding binding) {
            super(binding.getRoot());
            this.actionBinding = null;
            this.switchBinding = binding;
            binding.getRoot().setOnClickListener(v -> click());
            binding.getRoot().setOnLongClickListener(v -> longClick());
            binding.getRoot().setOnFocusChangeListener((v, hasFocus) -> {
                binding.text.setSelected(hasFocus || isSelected());
                SiteDialogTheme.updateSiteText(binding.text, hasFocus, isSelected());
            });
            binding.getRoot().setOnKeyListener((v, keyCode, event) -> onKey(keyCode, event));
        }

        void bind(Site item) {
            this.item = item;
            if (actionBinding != null) {
                actionBinding.text.setText(item.getDisplayName());
                actionBinding.health.setBackgroundTintList(ColorStateList.valueOf(SiteHealthStore.getColor(item)));
                actionBinding.check.setChecked(getChecked(item));
                actionBinding.text.setSelected(item.isSelected());
                actionBinding.getRoot().setSelected(item.isSelected());
                SiteDialogTheme.applySiteItem(actionBinding.getRoot(), actionBinding.text, actionBinding.check);
                SiteDialogTheme.updateSiteText(actionBinding.text, actionBinding.getRoot().hasFocus(), item.isSelected());
            } else {
                switchBinding.text.setText(item.getDisplayName());
                switchBinding.health.setBackgroundTintList(ColorStateList.valueOf(SiteHealthStore.getColor(item)));
                switchBinding.text.setSelected(item.isSelected());
                switchBinding.getRoot().setSelected(item.isSelected());
                SiteDialogTheme.applySiteItem(switchBinding.getRoot(), switchBinding.text, null);
                SiteDialogTheme.updateSiteText(switchBinding.text, switchBinding.getRoot().hasFocus(), item.isSelected());
            }
        }

        private boolean isSelected() {
            return item != null && item.isSelected();
        }

        private void click() {
            int position = getBindingAdapterPosition();
            if (position == RecyclerView.NO_POSITION || item == null) return;
            setListener(item, position);
        }

        private boolean onKey(int keyCode, android.view.KeyEvent event) {
            if (keyCode != android.view.KeyEvent.KEYCODE_DPAD_UP) return false;
            int position = getBindingAdapterPosition();
            if (position == RecyclerView.NO_POSITION) return false;
            if (event.getAction() != android.view.KeyEvent.ACTION_DOWN) return false;
            return listener.onItemKeyUp(position);
        }

        private boolean longClick() {
            return item != null && setLongListener(item);
        }
    }
}
