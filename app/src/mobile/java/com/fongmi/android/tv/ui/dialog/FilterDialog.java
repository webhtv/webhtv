package com.fongmi.android.tv.ui.dialog;

import android.view.LayoutInflater;
import android.view.ViewGroup;

import java.lang.ref.WeakReference;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.bean.Filter;
import com.fongmi.android.tv.databinding.DialogFilterBinding;
import com.fongmi.android.tv.impl.FilterListener;
import com.fongmi.android.tv.ui.adapter.FilterAdapter;

import java.util.List;

public class FilterDialog extends BaseBottomSheetDialog {

    private DialogFilterBinding binding;
    private FilterListener listener;
    private List<Filter> filter;
    // 当前正在显示的筛选弹窗。分类页重新拉回新选项时（点一个值就重抓这一页），
    // 弹窗拿的是打开那一刻的快照，旧实现必须关掉重开才能看到新选项；这里留个引用就地换掉。
    private static WeakReference<FilterDialog> sShown;

    public static FilterDialog create() {
        return new FilterDialog();
    }

    public FilterDialog filter(List<Filter> filter) {
        this.filter = filter;
        return this;
    }

    /** 新一页的筛选回来了：弹窗如果开着，把选项换成新的（选中态按新的 init 走）。 */
    public static void refreshIfShown(List<Filter> filters) {
        FilterDialog dialog = sShown == null ? null : sShown.get();
        if (dialog == null || filters == null || filters.isEmpty()) return;
        dialog.applyFilters(filters);
    }

    private void applyFilters(List<Filter> filters) {
        this.filter = filters;
        if (binding == null) return;
        binding.recycler.post(() -> {
            if (binding == null || !isAdded()) return;
            if (binding.recycler.getAdapter() instanceof FilterAdapter) {
                ((FilterAdapter) binding.recycler.getAdapter()).setItems(filter);
            } else {
                binding.recycler.setAdapter(new FilterAdapter(listener, filter));
            }
        });
    }

    public void show(Fragment fragment) {
        for (Fragment f : fragment.getChildFragmentManager().getFragments()) if (f instanceof FilterDialog) return;
        show(fragment.getChildFragmentManager(), null);
        this.listener = (FilterListener) fragment;
    }

    @Override
    protected ViewBinding getBinding(@NonNull LayoutInflater inflater, @Nullable ViewGroup container) {
        return binding = DialogFilterBinding.inflate(inflater, container, false);
    }

    @Override
    protected void initView() {
        sShown = new WeakReference<>(this);
        binding.recycler.setHasFixedSize(true);
        binding.recycler.setAdapter(new FilterAdapter(listener, filter));
    }

    @Override
    public void onDestroyView() {
        if (sShown != null && sShown.get() == this) sShown = null;
        super.onDestroyView();
    }

    @Override
    protected boolean transparent() {
        return true;
    }
}
