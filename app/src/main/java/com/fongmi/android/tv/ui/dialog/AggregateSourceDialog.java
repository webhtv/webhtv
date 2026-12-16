package com.fongmi.android.tv.ui.dialog;

import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;

import androidx.annotation.NonNull;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewbinding.ViewBinding;

import com.bumptech.glide.Glide;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.databinding.AdapterAggregateSourceBinding;
import com.fongmi.android.tv.databinding.DialogAggregateSourceBinding;
import com.fongmi.android.tv.theme.WebHtvAlertDialogBuilder;
import com.fongmi.android.tv.utils.ImgUtil;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.Util;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.List;

public class AggregateSourceDialog extends BaseAlertDialog {

    public interface Listener {
        void onSelect(Vod item);
    }

    private DialogAggregateSourceBinding binding;
    private SourceAdapter adapter;
    private Listener listener;
    private Runnable dismissCallback;
    private String title = "";
    private List<Vod> items = new ArrayList<>();

    public static AggregateSourceDialog show(FragmentActivity activity, String title, List<Vod> items, Listener listener, Runnable dismissCallback) {
        AggregateSourceDialog dialog = create(title, items, listener, dismissCallback);
        dialog.show(activity.getSupportFragmentManager(), null);
        return dialog;
    }

    public static AggregateSourceDialog show(Fragment fragment, String title, List<Vod> items, Listener listener, Runnable dismissCallback) {
        AggregateSourceDialog dialog = create(title, items, listener, dismissCallback);
        dialog.show(fragment.getChildFragmentManager(), null);
        return dialog;
    }

    private static AggregateSourceDialog create(String title, List<Vod> items, Listener listener, Runnable dismissCallback) {
        AggregateSourceDialog dialog = new AggregateSourceDialog();
        dialog.title = title == null ? "" : title;
        dialog.items = items == null ? new ArrayList<>() : new ArrayList<>(items);
        dialog.listener = listener;
        dialog.dismissCallback = dismissCallback;
        return dialog;
    }

    public void updateItems(List<Vod> updated) {
        items = updated == null ? new ArrayList<>() : new ArrayList<>(updated);
        if (binding == null || adapter == null || !isAdded()) return;
        binding.subtitle.setText(getString(R.string.search_aggregate_sources_subtitle, items.size()));
        adapter.update(items);
        updateWindowBounds();
    }

    @Override
    protected ViewBinding getBinding() {
        return binding = DialogAggregateSourceBinding.inflate(getLayoutInflater());
    }

    @Override
    protected MaterialAlertDialogBuilder getBuilder() {
        return new WebHtvAlertDialogBuilder(requireActivity(), R.style.ThemeOverlay_WebHTV_Dialog).setView(getBinding().getRoot());
    }

    @Override
    public void onStart() {
        super.onStart();
        updateWindowBounds();
        binding.recycler.post(() -> {
            if (binding == null || adapter == null || adapter.getItemCount() == 0) return;
            RecyclerView.ViewHolder first = binding.recycler.findViewHolderForAdapterPosition(0);
            if (first != null) first.itemView.requestFocus();
            else binding.close.requestFocus();
        });
    }

    private void updateWindowBounds() {
        if (getDialog() == null || !isAdded()) return;
        Window window = getDialog().getWindow();
        if (window == null) return;
        boolean land = ResUtil.isLand(requireContext());
        WindowManager.LayoutParams params = window.getAttributes();
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.getDecorView().setPadding(0, 0, 0, 0);
        params.width = (int) (DialogSafeArea.width(requireActivity(), window) * (land ? 0.54f : 0.92f));
        int maxHeight = (int) (DialogSafeArea.height(requireActivity(), window) * (land ? 0.80f : 0.76f));
        int desiredHeight = ResUtil.dp2px(176) + Math.max(1, items.size()) * ResUtil.dp2px(88);
        params.height = Math.min(maxHeight, desiredHeight);
        window.setAttributes(params);
        window.setLayout(params.width, params.height);
    }

    @Override
    protected void initView() {
        binding.title.setText(title);
        binding.subtitle.setText(getString(R.string.search_aggregate_sources_subtitle, items.size()));
        binding.recycler.setItemAnimator(null);
        binding.recycler.setLayoutManager(new LinearLayoutManager(requireContext()));
        binding.recycler.setAdapter(adapter = new SourceAdapter(title, items, item -> {
            dismissAllowingStateLoss();
            if (listener != null) listener.onSelect(item);
        }));
    }

    @Override
    protected void initEvent() {
        binding.close.setOnClickListener(v -> dismiss());
    }

    @Override
    public void onDismiss(@NonNull DialogInterface dialog) {
        super.onDismiss(dialog);
        if (dismissCallback != null) dismissCallback.run();
    }

    private static final class SourceAdapter extends RecyclerView.Adapter<SourceAdapter.Holder> {

        private final String dialogTitle;
        private final List<Vod> data = new ArrayList<>();
        private final Listener listener;

        SourceAdapter(String dialogTitle, List<Vod> initial, Listener listener) {
            this.dialogTitle = dialogTitle == null ? "" : dialogTitle.trim();
            if (initial != null) data.addAll(initial);
            this.listener = listener;
        }

        void update(List<Vod> updated) {
            int oldSize = data.size();
            int newSize = updated == null ? 0 : updated.size();
            int common = Math.min(oldSize, newSize);
            for (int i = 0; i < common; i++) {
                Vod next = updated.get(i);
                if (!data.get(i).isSameItem(next) || !data.get(i).isSameContent(next)) {
                    data.set(i, next);
                    notifyItemChanged(i);
                }
            }
            if (newSize > oldSize) {
                data.addAll(updated.subList(oldSize, newSize));
                notifyItemRangeInserted(oldSize, newSize - oldSize);
            } else if (newSize < oldSize) {
                data.subList(newSize, oldSize).clear();
                notifyItemRangeRemoved(newSize, oldSize - newSize);
            }
        }

        @Override
        public int getItemCount() {
            return data.size();
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new Holder(AdapterAggregateSourceBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            holder.bind(dialogTitle, data.get(position), listener);
        }

        @Override
        public void onViewRecycled(@NonNull Holder holder) {
            Glide.with(holder.binding.image).clear(holder.binding.image);
        }

        static final class Holder extends RecyclerView.ViewHolder {

            private final AdapterAggregateSourceBinding binding;

            Holder(@NonNull AdapterAggregateSourceBinding binding) {
                super(binding.getRoot());
                this.binding = binding;
                binding.getRoot().setFocusableInTouchMode(!Util.isMobile());
                binding.site.setMarqueeRepeatLimit(-1);
                binding.getRoot().setOnFocusChangeListener((v, hasFocus) -> {
                    binding.site.setEllipsize(hasFocus ? TextUtils.TruncateAt.MARQUEE : TextUtils.TruncateAt.END);
                    binding.site.setSelected(hasFocus);
                });
            }

            void bind(String dialogTitle, Vod item, Listener listener) {
                String siteName = item.getSiteName();
                String vodName = item.getName();
                binding.site.setText(TextUtils.isEmpty(siteName) ? vodName : siteName);
                boolean showVariantName = !TextUtils.isEmpty(vodName) && !vodName.equalsIgnoreCase(dialogTitle) && !TextUtils.isEmpty(siteName);
                binding.name.setText(vodName);
                binding.name.setVisibility(showVariantName ? View.VISIBLE : View.GONE);
                binding.remark.setText(item.getRemarks());
                binding.remark.setVisibility(item.getRemarkVisible());
                binding.getRoot().setOnClickListener(v -> {
                    if (listener != null) listener.onSelect(item);
                });
                ImgUtil.load(item.getName(), item.getPic(), binding.image);
            }
        }
    }
}
