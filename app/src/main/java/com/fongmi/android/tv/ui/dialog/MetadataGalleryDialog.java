package com.fongmi.android.tv.ui.dialog;

import android.graphics.Rect;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowManager;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.FragmentActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.DialogMetadataGalleryBinding;
import com.fongmi.android.tv.metadata.DetailMetadata;
import com.fongmi.android.tv.theme.WebHtvAlertDialogBuilder;
import com.fongmi.android.tv.ui.adapter.TmdbPhotoAdapter;
import com.fongmi.android.tv.utils.TmdbImageSelector;
import com.fongmi.android.tv.utils.Util;
import java.util.ArrayList;
import java.util.List;

/** Displays a local snapshot; source fetching belongs to the metadata session. */
public final class MetadataGalleryDialog {
    private final FragmentActivity activity;
    private final DialogMetadataGalleryBinding binding;
    private final TmdbPhotoAdapter adapter = new TmdbPhotoAdapter();
    private final ViewTreeObserver.OnGlobalLayoutListener resize = this::configureWindow;
    private List<String> photos = List.of();
    private AlertDialog dialog;

    public static MetadataGalleryDialog show(FragmentActivity activity, List<String> photos) {
        MetadataGalleryDialog gallery = new MetadataGalleryDialog(activity);
        gallery.setPhotos(photos);
        gallery.show();
        return gallery;
    }

    private MetadataGalleryDialog(FragmentActivity activity) {
        this.activity = activity;
        binding = DialogMetadataGalleryBinding.inflate(LayoutInflater.from(
                new ContextThemeWrapper(activity, R.style.Theme_WebHTV_Dialog)));
        binding.recycler.setLayoutManager(new LinearLayoutManager(activity, LinearLayoutManager.HORIZONTAL, false));
        binding.recycler.setAdapter(adapter);
        binding.recycler.addOnChildAttachStateChangeListener(new RecyclerView.OnChildAttachStateChangeListener() {
            @Override public void onChildViewAttachedToWindow(View view) {
                view.setFocusableInTouchMode(false);
                view.setNextFocusDownId(R.id.close);
            }
            @Override public void onChildViewDetachedFromWindow(View view) { }
        });
        adapter.setOnItemClickListener((url, position) -> {
            List<String> snapshot = this.photos;
            if (activity.isFinishing() || activity.isDestroyed() || dialog == null || !dialog.isShowing()
                    || position < 0 || position >= snapshot.size()
                    || !TmdbImageSelector.photoTier(snapshot.get(position)).equals(url)) return;
            PhotoViewerDialog.show(activity, snapshot, position, null);
        });
        binding.close.setOnClickListener(view -> dismiss());
    }

    public void setPhotos(List<String> values) {
        photos = DetailMetadata.normalizePhotos(values);
        List<String> thumbnails = new ArrayList<>(photos.size());
        for (String photo : photos) thumbnails.add(TmdbImageSelector.photoTier(photo));
        adapter.setItems(thumbnails);
        binding.empty.setVisibility(photos.isEmpty() ? View.VISIBLE : View.GONE);
        binding.recycler.setVisibility(photos.isEmpty() ? View.GONE : View.VISIBLE);
        binding.close.setNextFocusUpId(photos.isEmpty() ? R.id.close : R.id.recycler);
    }

    private void show() {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        dialog = new WebHtvAlertDialogBuilder(activity, R.style.Theme_WebHTV_Dialog).setView(binding.getRoot()).create();
        dialog.setOnDismissListener(ignored -> {
            activity.getWindow().getDecorView().getViewTreeObserver().removeOnGlobalLayoutListener(resize);
            if (dialog.getWindow() != null) dialog.getWindow().getDecorView().getViewTreeObserver().removeOnGlobalLayoutListener(resize);
        });
        dialog.show();
        LightDialog.apply(dialog);
        configureWindow();
        activity.getWindow().getDecorView().getViewTreeObserver().addOnGlobalLayoutListener(resize);
        if (dialog.getWindow() != null) dialog.getWindow().getDecorView().getViewTreeObserver().addOnGlobalLayoutListener(resize);
    }

    public void dismiss() {
        if (dialog != null) dialog.dismiss();
    }

    private void configureWindow() {
        if (dialog == null || !dialog.isShowing()) return;
        Rect visible = new Rect();
        activity.getWindow().getDecorView().getWindowVisibleDisplayFrame(visible);
        var metrics = activity.getResources().getDisplayMetrics();
        int width = Math.max(1, Math.min((visible.width() > 0 ? visible.width() : metrics.widthPixels) - dp(32), dp(Util.isLeanback() ? 900 : 760)));
        int height = Math.max(1, Math.min((visible.height() > 0 ? visible.height() : metrics.heightPixels) - dp(32), dp(420)));
        Window window = dialog.getWindow();
        if (window == null) return;
        window.clearFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        if (window.getAttributes().width != width || window.getAttributes().height != height) window.setLayout(width, height);
    }

    private int dp(int value) { return Math.round(value * activity.getResources().getDisplayMetrics().density); }
}
