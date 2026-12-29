package com.fongmi.android.tv.ui.dialog;

import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.text.Editable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;

import androidx.annotation.NonNull;
import androidx.core.widget.TextViewCompat;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.databinding.DialogSiteBinding;
import com.fongmi.android.tv.impl.SiteListener;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.setting.SiteBlockSetting;
import com.fongmi.android.tv.setting.SiteGroupOrderStore;
import com.fongmi.android.tv.ui.adapter.SiteAdapter;
import com.fongmi.android.tv.ui.adapter.SiteGroupAdapter;
import com.fongmi.android.tv.ui.custom.CustomTextListener;
import com.fongmi.android.tv.ui.custom.SpaceItemDecoration;
import com.fongmi.android.tv.ui.helper.SiteDialogTheme;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.Util;
import com.github.catvod.utils.Path;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import android.widget.Toast;

import java.io.File;
import java.util.List;

public class SiteDialog extends BaseAlertDialog implements SiteAdapter.OnClickListener {

    private DialogSiteBinding binding;
    private SiteListener listener;
    private SiteAdapter adapter;
    private SiteGroupAdapter groupAdapter;
    private ItemTouchHelper sortTouchHelper;
    private SpaceItemDecoration itemDecoration;
    private List<String> groups;
    private String selectedGroup = "";
    private boolean search;
    private boolean change;
    private boolean block;
    private boolean groupOrderChanged;
    private int columnCount = 1;

    public static SiteDialog create() {
        return new SiteDialog();
    }

    public SiteDialog search() {
        search = true;
        return this;
    }

    public SiteDialog change() {
        change = true;
        return this;
    }

    public void show(Fragment fragment) {
        show(fragment.getChildFragmentManager(), null);
        if (fragment instanceof SiteListener) listener = (SiteListener) fragment;
    }

    @Override
    protected ViewBinding getBinding() {
        return binding = DialogSiteBinding.inflate(getLayoutInflater());
    }

    @Override
    protected MaterialAlertDialogBuilder getBuilder() {
        return builder().setView(getBinding().getRoot());
    }

    @Override
    protected void initView() {
        SiteDialogTheme theme = SiteDialogTheme.resolve(binding.getRoot().getContext(), Setting.getDynamicColor());
        binding.getRoot().setBackgroundResource(R.drawable.shape_site_dialog);
        binding.keyword.setTextColor(theme.onSurface());
        binding.keyword.setHintTextColor(theme.onSurfaceVariant());
        TextViewCompat.setCompoundDrawableTintList(binding.keyword, theme.accent());
        theme.tint(binding.block);
        theme.tint(binding.search);
        theme.tint(binding.webSite);
        adapter = new SiteAdapter(this, theme);
        groupAdapter = new SiteGroupAdapter(this::onGroupClick, theme);
        groups = getGroups();
        binding.recycler.setAdapter(adapter);
        binding.groupList.setLayoutManager(new LinearLayoutManager(requireContext(), RecyclerView.HORIZONTAL, false));
        binding.groupList.setAdapter(groupAdapter);
        adapter.search(search).change(change);
        setColumnCount(Setting.getSiteColumn());
        setGroupView();
        filter();
        binding.recycler.setItemAnimator(null);
        binding.recycler.setHasFixedSize(true);
        binding.groupList.setItemAnimator(null);
        attachSortTouchHelper();
        attachGroupSortTouchHelper();
        binding.recycler.post(() -> binding.recycler.scrollToPosition(adapter.getSelectedPosition()));
    }

    private void attachSortTouchHelper() {
        sortTouchHelper = new ItemTouchHelper(new ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP | ItemTouchHelper.DOWN | ItemTouchHelper.LEFT | ItemTouchHelper.RIGHT, 0) {
            @Override
            public boolean isLongPressDragEnabled() {
                return false;
            }

            @Override
            public boolean isItemViewSwipeEnabled() {
                return false;
            }

            @Override
            public boolean onMove(@NonNull RecyclerView recyclerView, @NonNull RecyclerView.ViewHolder source, @NonNull RecyclerView.ViewHolder target) {
                return adapter.drag(source.getBindingAdapterPosition(), target.getBindingAdapterPosition());
            }

            @Override
            public void onSwiped(@NonNull RecyclerView.ViewHolder viewHolder, int direction) {
            }
        });
        sortTouchHelper.attachToRecyclerView(binding.recycler);
    }

    private void attachGroupSortTouchHelper() {
        ItemTouchHelper helper = new ItemTouchHelper(new ItemTouchHelper.SimpleCallback(ItemTouchHelper.LEFT | ItemTouchHelper.RIGHT, 0) {
            @Override
            public boolean isLongPressDragEnabled() {
                return true;
            }

            @Override
            public boolean isItemViewSwipeEnabled() {
                return false;
            }

            @Override
            public boolean onMove(@NonNull RecyclerView recyclerView, @NonNull RecyclerView.ViewHolder source, @NonNull RecyclerView.ViewHolder target) {
                boolean moved = groupAdapter.move(source.getBindingAdapterPosition(), target.getBindingAdapterPosition());
                groupOrderChanged = groupOrderChanged || moved;
                return moved;
            }

            @Override
            public void onSelectedChanged(RecyclerView.ViewHolder viewHolder, int actionState) {
                super.onSelectedChanged(viewHolder, actionState);
                if (actionState != ItemTouchHelper.ACTION_STATE_DRAG || viewHolder == null) return;
                Util.hideKeyboard(binding.keyword);
                viewHolder.itemView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            }

            @Override
            public void clearView(@NonNull RecyclerView recyclerView, @NonNull RecyclerView.ViewHolder viewHolder) {
                super.clearView(recyclerView, viewHolder);
                if (!groupOrderChanged) return;
                groupOrderChanged = false;
                groups = groupAdapter.getItems();
                SiteGroupOrderStore.save(getAllGroups(), groups);
            }

            @Override
            public void onSwiped(@NonNull RecyclerView.ViewHolder viewHolder, int direction) {
            }
        });
        helper.attachToRecyclerView(binding.groupList);
    }

    @Override
    protected void initEvent() {
        binding.keyword.setOnEditorActionListener((textView, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) Util.hideKeyboard(binding.keyword);
            return false;
        });
        binding.keyword.addTextChangedListener(new CustomTextListener() {
            @Override
            public void afterTextChanged(Editable s) {
                filter();
                binding.recycler.scrollToPosition(0);
            }
        });
        binding.block.setOnClickListener(this::onBlockToggle);
        binding.search.setOnClickListener(this::onColumnToggle);
        binding.webSite.setOnClickListener(this::onWebSiteAdd);
    }

    private void onBlockToggle(View view) {
        Util.hideKeyboard(binding.keyword);
        block = !block;
        binding.block.setSelected(block);
        binding.block.setImageResource(block ? R.drawable.ic_site_visible : R.drawable.ic_site_hidden);
        adapter.block(block);
        groups = getGroups();
        setGroupView();
        filter();
        binding.recycler.scrollToPosition(0);
    }

    /** 新建网址站：填名称 + 网址，整站交给 WebHome 加载。 */
    private void onWebSiteAdd(View view) {
        Util.hideKeyboard(binding.keyword);
        WebSiteAddDialog.create().show(requireActivity(), new WebSiteAddDialog.Callback() {
            @Override
            public void onSaved(Site site, boolean created) {
                reloadSites(site);
                if (created) askJump(site);
            }

            @Override
            public void onDeleted(Site site) {
                reloadSites(null);
            }
        });
    }

    /** 网址站的设置入口：与新建同一个对话框（预填当前值），删除也收在里面。 */
    @Override
    public void onWebSiteClick(int position, Site item) {
        Util.hideKeyboard(binding.keyword);
        WebSiteAddDialog.create().editing(item).show(requireActivity(), new WebSiteAddDialog.Callback() {
            @Override
            public void onSaved(Site site, boolean created) {
                reloadSites(site);
            }

            @Override
            public void onDeleted(Site site) {
                reloadSites(null);
            }
        });
    }

    /**
     * 新建网址站之后问一句要不要直接进站：弹窗与文案复用海阔小程序导入后的那一个，
     * 选「跳转」就等同在面板里点中这个站点，面板收掉、首页换成它。
     */
    private void askJump(Site site) {
        if (site == null || !isAdded() || binding == null) return;
        // 时序：reloadSites 刚把面板换成刷过的清单，等这一轮布局落下去再问；
        // 否则弹窗时列表还是旧的，点「跳转」是对着旧清单切站（海阔小程序踩过这个坑）。
        binding.recycler.post(() -> {
            if (!isAdded() || binding == null) return;
            SiteJumpDialog.ask(requireActivity(), site, R.string.web_site_jump_message, () -> {
                if (listener != null) listener.setSite(site);
                if (isAdded()) dismiss();
            }, null);
        });
    }

    /**
     * 站点清单已经被 {@code VodConfig.refreshWebSites()} 重建，这里把面板跟着重读一遍：
     * 分组、搜索结果、列数都不动，只换数据，并把刚建/刚改的那一条滚进视野。
     */
    private void reloadSites(Site highlight) {
        groups = getGroups();
        setGroupView();
        adapter.reloadSites();
        filter();
        if (highlight != null) {
            int index = adapter.getItems().indexOf(highlight);
            if (index < 0) index = adapter.getSelectedPosition();
            // lambda 里只能读 final：先把落点算成一个不会再改的量
            final int position = Math.max(0, index);
            binding.recycler.post(() -> binding.recycler.scrollToPosition(position));
        }
    }

    private void onColumnToggle(View view) {
        Util.hideKeyboard(binding.keyword);
        int nextColumn = columnCount == 1 ? 2 : 1;
        Setting.putSiteColumn(nextColumn);
        setColumnCount(nextColumn);
    }

    private void setColumnCount(int count) {
        columnCount = count == 2 ? 2 : 1;
        if (itemDecoration != null) binding.recycler.removeItemDecoration(itemDecoration);
        itemDecoration = new SpaceItemDecoration(columnCount, 8);
        binding.recycler.addItemDecoration(itemDecoration);
        binding.recycler.setLayoutManager(columnCount == 1 ? new LinearLayoutManager(requireContext()) : new GridLayoutManager(requireContext(), columnCount));
        binding.search.setImageResource(columnCount == 1 ? R.drawable.ic_site_double_column : R.drawable.ic_site_single_column);
        if (adapter != null) adapter.column(columnCount);
    }

    private List<String> getGroups() {
        return SiteGroupOrderStore.sort(Site.getGroups(SiteBlockSetting.filter(VodConfig.get().getSites(), block)));
    }

    private List<String> getAllGroups() {
        return Site.getGroups(SiteBlockSetting.filter(VodConfig.get().getSites(), true));
    }

    private void setGroupView() {
        groupOrderChanged = false;
        if (groups.isEmpty()) {
            selectedGroup = "";
            groupAdapter.submit(groups, selectedGroup);
            binding.groupList.setVisibility(View.GONE);
            return;
        }
        if (!TextUtils.isEmpty(selectedGroup) && !groups.contains(selectedGroup)) selectedGroup = "";
        binding.groupList.setVisibility(View.VISIBLE);
        groupAdapter.submit(groups, selectedGroup);
    }

    private void onGroupClick(String group, View view) {
        selectedGroup = group.equals(selectedGroup) ? "" : group;
        updateGroupView();
        filter();
        binding.recycler.post(() -> binding.recycler.scrollToPosition(adapter.getSelectedPosition()));
        if (!TextUtils.isEmpty(selectedGroup)) centerGroup(view);
    }

    private void updateGroupView() {
        groupAdapter.select(selectedGroup);
    }

    private void centerGroup(View view) {
        binding.groupList.post(() -> binding.groupList.smoothScrollBy(view.getLeft() + view.getWidth() / 2 - binding.groupList.getWidth() / 2, 0));
    }

    private void filter() {
        adapter.filter(selectedGroup, binding.keyword.getText().toString());
        updateCount();
    }

    /**
     * 面板右下角的总数：没筛/没搜时就是「共 N 个站点」，分组或搜索收窄后写成「显示 X / 共 Y 个站点」。
     *
     * <p>数字直接读适配器：显示数是筛选后的条目数，总数是屏蔽开关过滤后的全部站点（与 TV 端
     * {@code SiteDialog#updateCountText} 同一口径），不做第二份统计，免得与列表对不上。
     * 走视图自己的 context 取字符串，与 TV 端一致，不依赖 Fragment 当前是否 attach。
     */
    private void updateCount() {
        if (binding == null || adapter == null) return;
        int shown = adapter.getItemCount();
        int total = adapter.getTotalCount();
        String text = shown == total
                ? binding.getRoot().getContext().getString(R.string.site_dialog_count, total)
                : binding.getRoot().getContext().getString(R.string.site_dialog_count_partial, shown, total);
        binding.count.setText(text);
        binding.count.setVisibility(shown > 0 ? View.VISIBLE : View.GONE);
    }

    @Override
    public void onTextClick(Site item) {
        if (block) {
            SiteBlockSetting.toggle(item);
            filter();
            return;
        }
        if (listener != null) listener.setSite(item);
        dismiss();
    }

    @Override
    public void onSearchClick(int position, Site item) {
        item.setSearchable(!item.isSearchable()).save();
        adapter.notifyItemChanged(position);
    }

    @Override
    public void onChangeClick(int position, Site item) {
        item.setChangeable(!item.isChangeable()).save();
        adapter.notifyItemChanged(position);
    }

    @Override
    public boolean onTextLongClick(SiteAdapter.ViewHolder holder) {
        if (sortTouchHelper == null || holder.getBindingAdapterPosition() == RecyclerView.NO_POSITION) return false;
        Util.hideKeyboard(binding.keyword);
        sortTouchHelper.startDrag(holder);
        return true;
    }

    @Override
    public boolean onSearchLongClick(Site item) {
        boolean result = !item.isSearchable();
        adapter.getItems().forEach(site -> site.setSearchable(result).save());
        adapter.notifyItemRangeChanged(0, adapter.getItemCount());
        return true;
    }

    @Override
    public boolean onChangeLongClick(Site item) {
        boolean result = !item.isChangeable();
        adapter.getItems().forEach(site -> site.setChangeable(result).save());
        adapter.notifyItemRangeChanged(0, adapter.getItemCount());
        return true;
    }

    @Override
    public void onDeleteClick(int position, Site item) {
        new MaterialAlertDialogBuilder(requireActivity(), R.style.ThemeOverlay_WebHTV_LightDialog)
                .setTitle(R.string.setting_site_delete_title)
                .setMessage(getString(R.string.setting_site_delete_message, item.getName()))
                .setPositiveButton(android.R.string.ok, (dialog, which) -> deleteFileSite(position, item))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void deleteFileSite(int position, Site item) {
        if (item.isHikerSite()) {
            deleteHikerSite(position, item);
            return;
        }
        if (item.isIdjPlugin()) {
            deleteIdjSite(position, item);
            return;
        }
        String type = item.getFileType();
        String fileName = item.getFileName();
        if (fileName.isEmpty()) return;
        String subDir = switch (type) {
            case "XBPQ" -> "sites-json";
            case "JS" -> "sites-js/api";
            case "PY" -> "sites-py";
            case "RAW" -> "sites";
            default -> "";
        };
        if (subDir.isEmpty()) return;
        File file = new File(Path.root() + "/tvbox/" + subDir, fileName);
        boolean deleted = file.exists() && file.delete();
        if (!deleted && file.exists()) {
            Toast.makeText(requireActivity(), R.string.setting_site_delete_failed, Toast.LENGTH_SHORT).show();
            return;
        }
        Site currentHome = VodConfig.get().getHome();
        List<Site> siteList = VodConfig.get().getSites();
        if (currentHome != null && currentHome.getKey().equals(item.getKey())) {
            int delIndex = -1;
            for (int i = 0; i < siteList.size(); i++) {
                if (siteList.get(i).getKey().equals(item.getKey())) {
                    delIndex = i;
                    break;
                }
            }
            Site fallbackHome = new Site();
            if (delIndex != -1 && siteList.size() > 1) {
                if (delIndex + 1 < siteList.size()) fallbackHome = siteList.get(delIndex + 1);
                else fallbackHome = siteList.get(delIndex - 1);
            }
            VodConfig.get().setHome(fallbackHome);
        }
        if (!siteList.isEmpty()) siteList.remove(item);
        Toast.makeText(requireActivity(), getString(R.string.setting_site_delete_done, item.getName()), Toast.LENGTH_SHORT).show();
        if (adapter != null) adapter.removeSite(item);
    }

    /** 海阔小程序：删掉 tvbox/hiker/&lt;id&gt; 整个目录，再按目录重算站点列表（不用重启）。 */
    private void deleteHikerSite(int position, Site item) {
        String id = item.getHikerSiteId();
        boolean deleted = !TextUtils.isEmpty(id)
                && com.fongmi.android.tv.plugin.hiker.HikerSiteStore.delete(id);
        if (!deleted) {
            Toast.makeText(requireActivity(), R.string.setting_site_delete_failed, Toast.LENGTH_SHORT).show();
            return;
        }
        com.fongmi.android.tv.api.config.VodConfig.refreshHikerSites();
        if (adapter != null) adapter.removeSite(item);
        Toast.makeText(requireActivity(), getString(R.string.setting_site_delete_done, item.getName()), Toast.LENGTH_SHORT).show();
    }

    private void deleteIdjSite(int position, Site item) {
        boolean deleted = com.fongmi.android.tv.plugin.idj.IdjPluginStore.delete(item.getIdjPluginId());
        if (!deleted) {
            Toast.makeText(requireActivity(), R.string.setting_site_delete_failed, Toast.LENGTH_SHORT).show();
            return;
        }
        removeSite(item);
        Toast.makeText(requireActivity(), getString(R.string.setting_site_delete_done, item.getName()), Toast.LENGTH_SHORT).show();
    }

    private void removeSite(Site item) {
        Site currentHome = VodConfig.get().getHome();
        List<Site> siteList = VodConfig.get().getSites();
        if (currentHome != null && currentHome.getKey().equals(item.getKey())) {
            int delIndex = -1;
            for (int i = 0; i < siteList.size(); i++) {
                if (siteList.get(i).getKey().equals(item.getKey())) {
                    delIndex = i;
                    break;
                }
            }
            Site fallbackHome = new Site();
            if (delIndex != -1 && siteList.size() > 1) {
                if (delIndex + 1 < siteList.size()) fallbackHome = siteList.get(delIndex + 1);
                else fallbackHome = siteList.get(delIndex - 1);
            }
            VodConfig.get().setHome(fallbackHome);
        }
        if (!siteList.isEmpty()) siteList.remove(item);
        if (adapter != null) adapter.removeSite(item);
    }

    @Override
    public void onStart() {
        super.onStart();
        if (adapter.getItemCount() == 0 && SiteBlockSetting.filter(VodConfig.get().getSites(), true).isEmpty()) dismiss();
        else configureWindow();
    }

    private void configureWindow() {
        if (getDialog() == null || getDialog().getWindow() == null) return;
        Window window = getDialog().getWindow();
        WindowManager.LayoutParams params = window.getAttributes();
        boolean land = ResUtil.isLand(requireContext());
        int width = Math.min(Math.round(ResUtil.getScreenWidth(requireContext()) * (land ? 0.5f : 0.92f)), ResUtil.dp2px(620));
        params.width = Math.max(width, ResUtil.dp2px(320));
        params.height = WindowManager.LayoutParams.WRAP_CONTENT;
        params.gravity = Gravity.CENTER;
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.clearFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
        window.getDecorView().setPadding(0, 0, 0, 0);
        window.setAttributes(params);
        window.setLayout(params.width, WindowManager.LayoutParams.WRAP_CONTENT);
    }
}
