package com.fongmi.android.tv.ui.dialog;

import android.content.Context;
import android.graphics.Rect;
import android.util.DisplayMetrics;
import android.view.ContextThemeWrapper;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.ViewTreeObserver;
import android.view.inputmethod.EditorInfo;
import android.widget.TextView;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.FragmentActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.AdapterTmdbItemBinding;
import com.fongmi.android.tv.databinding.DialogMetadataMatchBinding;
import com.fongmi.android.tv.metadata.MetadataAccess;
import com.fongmi.android.tv.metadata.DetailMetadata.Availability;
import com.fongmi.android.tv.metadata.DetailMetadata.Candidate;
import com.fongmi.android.tv.metadata.DetailMetadata.Identity;
import com.fongmi.android.tv.metadata.DetailMetadata.MediaType;
import com.fongmi.android.tv.metadata.DetailMetadata.Query;
import com.fongmi.android.tv.metadata.DetailMetadata.Resource;
import com.fongmi.android.tv.metadata.DetailMetadata.Source;
import com.fongmi.android.tv.metadata.MetadataRepository;
import com.fongmi.android.tv.theme.WebHtvAlertDialogBuilder;
import com.fongmi.android.tv.utils.KeyUtil;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.Task;
import com.fongmi.android.tv.utils.Util;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.function.Predicate;

/** Manual, resource-scoped source match picker. */
public final class MetadataMatchDialog {
    private static final int RESULT_LIMIT = 30;
    private final FragmentActivity activity;
    private final MetadataRepository repository;
    private final Resource resource;
    private final Query initialQuery;
    private final Runnable changed;
    private final Predicate<Candidate> applyNativeMatch;
    private final DialogMetadataMatchBinding binding;
    private final Rows rows = new Rows();
    private AlertDialog dialog;
    private Source source = Source.TMDB;
    private long searchToken;
    private String text;
    private FutureTask<Void> pending;
    private final ViewTreeObserver.OnGlobalLayoutListener resizeListener = this::configureWindow;

    public static MetadataMatchDialog show(FragmentActivity activity, MetadataRepository repository,
                                           Resource resource, Query query, Runnable changed,
                                           Predicate<Candidate> applyNativeMatch) {
        MetadataMatchDialog value = new MetadataMatchDialog(activity, repository, resource, query, changed, applyNativeMatch);
        value.show(); return value;
    }

    private MetadataMatchDialog(FragmentActivity activity, MetadataRepository repository, Resource resource,
                                Query query, Runnable changed, Predicate<Candidate> applyNativeMatch) {
        this.applyNativeMatch = applyNativeMatch;
        this.activity = activity; this.repository = repository; this.resource = resource;
        this.initialQuery = query; this.changed = changed; this.text = query.title();
        Context themed = new ContextThemeWrapper(activity, R.style.Theme_WebHTV_Dialog);
        binding = DialogMetadataMatchBinding.inflate(LayoutInflater.from(themed));
    }

    private void show() {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        dialog = new WebHtvAlertDialogBuilder(activity, R.style.Theme_WebHTV_Dialog).setView(binding.getRoot()).create();
        dialog.setOnDismissListener(ignored -> {
            cancelSearch();
            activity.getWindow().getDecorView().getViewTreeObserver().removeOnGlobalLayoutListener(resizeListener);
            if (dialog.getWindow() != null) dialog.getWindow().getDecorView().getViewTreeObserver().removeOnGlobalLayoutListener(resizeListener);
        });
        dialog.show(); LightDialog.apply(dialog); configureWindow();
        activity.getWindow().getDecorView().getViewTreeObserver().addOnGlobalLayoutListener(resizeListener);
        if (dialog.getWindow() != null) dialog.getWindow().getDecorView().getViewTreeObserver().addOnGlobalLayoutListener(resizeListener);
        binding.recycler.setLayoutManager(new LinearLayoutManager(activity));
        binding.recycler.setAdapter(rows);
        binding.sourceTmdb.setText(sourceLabel(Source.TMDB));
        binding.sourceDouban.setText(sourceLabel(Source.DOUBAN));
        binding.sourceBangumi.setText(sourceLabel(Source.BANGUMI));
        binding.sourceTmdb.setOnClickListener(v -> select(Source.TMDB));
        binding.sourceDouban.setOnClickListener(v -> select(Source.DOUBAN));
        binding.sourceBangumi.setOnClickListener(v -> select(Source.BANGUMI));
        binding.query.setText(text);
        binding.query.setOnEditorActionListener((view, action, event) -> {
            if (action == EditorInfo.IME_ACTION_SEARCH || confirm(event)) { search(); return true; }
            return false;
        });
        binding.query.setOnKeyListener((view, key, event) -> {
            if (!KeyUtil.isActionDown(event)) return false;
            if (Util.isLeanback() && key == KeyEvent.KEYCODE_DPAD_CENTER) { view.requestFocus(); Util.showKeyboard(view); return true; }
            if (key == KeyEvent.KEYCODE_DPAD_DOWN) return focusFirst();
            if (key == KeyEvent.KEYCODE_DPAD_RIGHT && binding.query.getSelectionEnd() >= binding.query.length()) return binding.querySearch.requestFocus();
            return false;
        });
        binding.querySearch.setOnClickListener(v -> search());
        binding.reset.setOnClickListener(v -> reset());
        binding.cancel.setOnClickListener(v -> dismiss());
        Identity pinned = repository.pinned(resource);
        Source initial = pinned == null ? Source.TMDB : pinned.source();
        if (pinned == null) for (Source value : Source.values()) {
            if (repository.availability(resource, value) == Availability.AVAILABLE) { initial = value; break; }
        }
        select(initial);
        button(initial).requestFocus();
    }

    public void dismiss() { cancelSearch(); if (dialog != null && dialog.isShowing()) dialog.dismiss(); }

    private void cancelSearch() {
        ++searchToken;
        if (pending != null) pending.cancel(true);
        pending = null;
    }

    private void configureWindow() {
        if (dialog == null || !dialog.isShowing()) return;
        DisplayMetrics metrics = activity.getResources().getDisplayMetrics();
        Rect visible = new Rect();
        activity.getWindow().getDecorView().getWindowVisibleDisplayFrame(visible);
        int availableWidth = visible.width() > 0 ? visible.width() : metrics.widthPixels;
        int availableHeight = visible.height() > 0 ? visible.height() : metrics.heightPixels;
        int width = Math.max(1, Math.min(availableWidth - dp(32), dp(Util.isLeanback() ? 900 : 760)));
        int height = Math.max(1, Math.min(availableHeight - dp(32), dp(640)));
        Window window = dialog.getWindow();
        if (window != null) {
            window.clearFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            window.setDimAmount(0);
            if (window.getAttributes().width != width || window.getAttributes().height != height) window.setLayout(width, height);
        }
    }

    private void select(Source value) {
        cancelSearch();
        source = value;
        Availability availability = repository.availability(resource, source);

        binding.status.setText(availability == Availability.AVAILABLE ? R.string.metadata_match_empty : R.string.metadata_match_unavailable_hint);
        binding.queryLayout.setEnabled(availability == Availability.AVAILABLE);
        binding.query.setEnabled(availability == Availability.AVAILABLE);
        binding.querySearch.setEnabled(availability == Availability.AVAILABLE);
        rows.setItems(Collections.emptyList());
        refreshSources(); refreshBadge();
        binding.query.setNextFocusUpId(button(source).getId());
        binding.querySearch.setNextFocusDownId(R.id.reset);
    }

    private void search() {
        String keyword = binding.query.getText() == null ? "" : binding.query.getText().toString().trim();
        if (!current() || keyword.isEmpty() || repository.availability(resource, source) != Availability.AVAILABLE) return;
        text = keyword; binding.query.clearFocus(); Util.hideKeyboard(binding.query);
        cancelSearch();
        Source requestedSource = source; long token = searchToken;
        MediaType type = requestedSource == Source.TMDB && applyNativeMatch != null ? MediaType.UNKNOWN : initialQuery.type();
        Query request = new Query(keyword, initialQuery.year(), type, initialQuery.language());
        binding.status.setText(activity.getString(R.string.metadata_match_searching, sourceName(requestedSource)));
        rows.setItems(Collections.emptyList());
        pending = new FutureTask<>(() -> {
            List<Candidate> results;
            boolean failed = false;
            try { results = repository.search(resource, requestedSource, request); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); return null; }
            catch (Exception e) { results = Collections.emptyList(); failed = true; }
            boolean searchFailed = failed;
            List<Candidate> bounded = results == null ? Collections.emptyList() : List.copyOf(results.subList(0, Math.min(RESULT_LIMIT, results.size())));
            List<Candidate> finalResults = bounded;
            activity.runOnUiThread(() -> {
                if (!current() || dialog == null || !dialog.isShowing() || token != searchToken || source != requestedSource) return;
                if (repository.availability(resource, requestedSource) != Availability.AVAILABLE) { select(requestedSource); return; }
                rows.setItems(finalResults);
                binding.querySearch.setNextFocusDownId(finalResults.isEmpty() ? R.id.reset : R.id.recycler);
                binding.status.setText(searchFailed ? activity.getString(R.string.metadata_match_error) : finalResults.isEmpty() ? activity.getString(R.string.metadata_match_empty) : activity.getString(R.string.detail_tmdb_result_count, finalResults.size()));
                if (!focusFirst()) binding.query.requestFocus();
            });
            return null;
        });
        Task.largeExecutor().execute(pending);
    }

    private void choose(Candidate candidate) {
        if (!current()) { dismiss(); return; }
        if (!repository.pin(resource, candidate.identity())) {
            binding.status.setText(R.string.metadata_match_pin_failed); return;
        }
        dismiss(); changed.run();
        if (applyNativeMatch == null || !applyNativeMatch.test(candidate)) Notify.show(R.string.metadata_match_saved);
    }

    private void reset() {
        if (!current()) { dismiss(); return; }
        repository.clear(resource);
        dismiss(); changed.run(); Notify.show(R.string.metadata_match_cleared);
    }

    private void refreshBadge() {
        Identity pinned = repository.pinned(resource);
        binding.pinnedBadge.setText(pinned == null ? activity.getString(R.string.metadata_match_pinned_none)
                : activity.getString(R.string.metadata_match_pinned_source, sourceName(pinned.source())));
    }

    private void refreshSources() {
        for (Source value : Source.values()) {
            TextView view = button(value);
            Availability availability = repository.availability(resource, value);
            view.setText(sourceName(value) + " · " + status(availability));
            view.setSelected(value == source);
            view.setContentDescription(sourceName(value) + ", " + status(availability));
        }
    }

    private int sourceLabel(Source value) {
        return switch (value) {
            case TMDB -> R.string.metadata_match_source_tmdb;
            case DOUBAN -> R.string.metadata_match_source_douban;
            case BANGUMI -> R.string.metadata_match_source_bangumi;
        };
    }
    private String sourceName(Source value) { return activity.getString(sourceLabel(value)); }
    private String status(Availability value) {
        switch (value) {
            case NOT_CONFIGURED: return activity.getString(R.string.metadata_match_status_not_configured);
            case SITE_DISABLED: return activity.getString(R.string.metadata_match_status_site_disabled);
            case DISABLED: return activity.getString(R.string.metadata_match_status_disabled);
            default: return activity.getString(R.string.metadata_match_status_available);
        }
    }
    private TextView button(Source value) {
        return switch (value) {
            case TMDB -> binding.sourceTmdb;
            case DOUBAN -> binding.sourceDouban;
            case BANGUMI -> binding.sourceBangumi;
        };
    }
    private boolean focusFirst() {
        RecyclerView.ViewHolder holder = binding.recycler.findViewHolderForAdapterPosition(0);
        if (holder != null) return holder.itemView.requestFocus();
        if (rows.getItemCount() > 0) {
            binding.recycler.scrollToPosition(0);
            binding.recycler.post(() -> {
                if (dialog == null || !dialog.isShowing()) return;
                RecyclerView.ViewHolder first = binding.recycler.findViewHolderForAdapterPosition(0);
                if (first != null) first.itemView.requestFocus();
            });
            return true;
        }
        return false;
    }
    private boolean current() {
        return !activity.isFinishing() && !activity.isDestroyed()
                && resource.equals(MetadataAccess.currentResource(resource.siteKey(), resource.vodId()));
    }
    private boolean confirm(KeyEvent event) { return event != null && KeyUtil.isActionDown(event) &&
            (event.getKeyCode() == KeyEvent.KEYCODE_ENTER || event.getKeyCode() == KeyEvent.KEYCODE_DPAD_CENTER); }
    private int dp(int value) { return Math.round(value * activity.getResources().getDisplayMetrics().density); }

    private final class Rows extends RecyclerView.Adapter<Row> {
        private final List<Candidate> items = new ArrayList<>();
        void setItems(List<Candidate> values) { items.clear(); items.addAll(values); notifyDataSetChanged(); }
        public Row onCreateViewHolder(ViewGroup parent, int type) {
            return new Row(AdapterTmdbItemBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
        }
        public void onBindViewHolder(Row holder, int position) { holder.bind(items.get(position)); }
        public int getItemCount() { return items.size(); }
    }

    private final class Row extends RecyclerView.ViewHolder {
        private final AdapterTmdbItemBinding item;
        Row(AdapterTmdbItemBinding item) {
            super(item.getRoot());
            this.item = item;
            itemView.setFocusableInTouchMode(false);
        }
        void bind(Candidate candidate) {
            item.title.setText(candidate.title());
            String type = switch (candidate.identity().type()) {
                case MOVIE -> activity.getString(R.string.metadata_match_type_movie);
                case TV -> activity.getString(R.string.metadata_match_type_tv);
                default -> activity.getString(R.string.metadata_match_type_unknown);
            };
            String year = candidate.year() == 0 ? "" : String.valueOf(candidate.year());
            item.subtitle.setText(year.isEmpty() ? type : year + " · " + type);
            item.overview.setText(sourceName(candidate.identity().source()));
            boolean pinned = candidate.identity().equals(repository.pinned(resource));
            item.current.setVisibility(pinned ? View.VISIBLE : View.GONE);
            item.getRoot().setSelected(pinned);
            item.poster.setVisibility(View.GONE);
            item.getRoot().setContentDescription(candidate.title() + ", " + year + ", " + type + ", " + sourceName(candidate.identity().source()));
            item.getRoot().setOnClickListener(v -> choose(candidate));
        }
    }
}
