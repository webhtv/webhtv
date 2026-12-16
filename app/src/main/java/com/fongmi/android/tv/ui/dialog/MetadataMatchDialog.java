package com.fongmi.android.tv.ui.dialog;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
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
import android.widget.LinearLayout;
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
import com.fongmi.android.tv.theme.ThemeController;
import com.fongmi.android.tv.theme.WebHtvAlertDialogBuilder;
import com.google.android.material.button.MaterialButton;
import com.fongmi.android.tv.ui.helper.MetadataCandidateRanker;
import com.fongmi.android.tv.ui.helper.MetadataMatchState;
import com.fongmi.android.tv.utils.ImgUtil;
import com.fongmi.android.tv.utils.KeyUtil;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.Task;
import com.fongmi.android.tv.utils.Util;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.EnumMap;
import java.util.Map;
import java.util.Locale;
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
    private final MetadataMatchState state = new MetadataMatchState();
    private final Map<Source, FutureTask<Void>> pending = new EnumMap<>(Source.class);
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
        this.initialQuery = query; this.changed = changed;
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
        dialog.show(); LightDialog.apply(dialog); configureMobileLayout(); configureWindow();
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
        binding.query.setText(initialQuery.title());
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
        for (Source value : Source.values()) cancelSearch(value);
    }

    private void cancelSearch(Source value) {
        state.cancel(value);
        FutureTask<Void> task = pending.remove(value);
        if (task != null) task.cancel(true);
    }

    private void configureMobileLayout() {
        if (Util.isLeanback()) return;
        binding.getRoot().setPadding(dp(20), dp(20), dp(20), dp(16));
        LinearLayout heading = (LinearLayout) binding.title.getParent();
        heading.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams titleParams = (LinearLayout.LayoutParams) binding.title.getLayoutParams();
        titleParams.width = ViewGroup.LayoutParams.MATCH_PARENT;
        titleParams.weight = 0;
        binding.title.setTextSize(20);
        binding.pinnedBadge.setTextSize(12);
        LinearLayout.LayoutParams badgeParams = (LinearLayout.LayoutParams) binding.pinnedBadge.getLayoutParams();
        badgeParams.setMarginStart(0);
        badgeParams.topMargin = dp(8);
        binding.sourceStatuses.setVisibility(View.VISIBLE);
        binding.contentScroll.setFillViewport(false);
        binding.contentScroll.getLayoutParams().height = ViewGroup.LayoutParams.WRAP_CONTENT;
        for (Source value : Source.values()) {
            MaterialButton view = (MaterialButton) button(value);
            view.setSingleLine(true);
            view.setTextSize(14);
            view.setMinimumWidth(0);
            view.setMinWidth(0);
            view.setMinHeight(dp(48));
            view.setPaddingRelative(dp(8), 0, dp(8), 0);
        }
        binding.query.setTextSize(16);
        binding.querySearch.setTextSize(14);
        binding.querySearch.setMinimumWidth(0);
        binding.querySearch.setMinWidth(0);
        binding.querySearch.setMinHeight(dp(48));
        binding.querySearch.setPaddingRelative(dp(16), 0, dp(16), 0);
        for (TextView action : new TextView[]{binding.reset, binding.cancel}) {
            action.setTextSize(14);
            action.setMinHeight(dp(48));
        }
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
            if (!Util.isLeanback()) {
                Rect dialogVisible = new Rect();
                window.getDecorView().getWindowVisibleDisplayFrame(dialogVisible);
                if (dialogVisible.height() > 0) height = Math.min(height, Math.max(1, dialogVisible.height() - dp(32)));
                Rect shellPadding = new Rect();
                if (window.getDecorView().getBackground() != null) window.getDecorView().getBackground().getPadding(shellPadding);
                int shellHeight = shellPadding.top + shellPadding.bottom;
                binding.getRoot().measure(View.MeasureSpec.makeMeasureSpec(Math.max(1, width - shellPadding.left - shellPadding.right), View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(Math.max(1, height - shellHeight), View.MeasureSpec.AT_MOST));
                height = Math.min(height, binding.getRoot().getMeasuredHeight() + shellHeight);
            }
            window.clearFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            window.setDimAmount(0);
            if (window.getAttributes().width != width || window.getAttributes().height != height) window.setLayout(width, height);
        }
    }

    private void select(Source value) {
        if (!current()) { dismiss(); return; }
        source = value;
        MetadataMatchState.Snapshot cached = state.get(source);
        if (cached != null) {
            binding.query.setText(cached.query());
            binding.query.setSelection(binding.query.length());
        }
        render();
    }

    private void render() {
        if (!current()) { dismiss(); return; }
        Availability availability = repository.availability(resource, source);
        boolean available = availability == Availability.AVAILABLE;
        MetadataMatchState.Snapshot cached = state.get(source);
        List<Candidate> results = available && cached != null ? cached.results() : Collections.emptyList();
        binding.queryLayout.setEnabled(available);
        binding.query.setEnabled(available);
        binding.querySearch.setEnabled(available);
        rows.setItems(results);
        if (!available) binding.status.setText(R.string.metadata_match_unavailable_hint);
        else if (cached == null) binding.status.setText(R.string.metadata_match_empty);
        else switch (cached.status()) {
            case SEARCHING -> binding.status.setText(activity.getString(R.string.metadata_match_searching, sourceName(source)));
            case ERROR -> binding.status.setText(R.string.metadata_match_error);
            case EMPTY -> binding.status.setText(R.string.metadata_match_empty);
            case RESULTS -> binding.status.setText(activity.getString(R.string.detail_tmdb_result_count, results.size()));
        }
        refreshSources(); refreshBadge();
        binding.query.setNextFocusUpId(button(source).getId());
        binding.querySearch.setNextFocusDownId(results.isEmpty() ? R.id.reset : R.id.recycler);
    }

    private void search() {
        String keyword = binding.query.getText() == null ? "" : binding.query.getText().toString().trim();
        if (!current() || keyword.isEmpty() || repository.availability(resource, source) != Availability.AVAILABLE) return;
        binding.query.clearFocus(); Util.hideKeyboard(binding.query);
        Source requestedSource = source;
        cancelSearch(requestedSource);
        long token = state.begin(requestedSource, keyword);
        MediaType type = requestedSource == Source.TMDB && applyNativeMatch != null ? MediaType.UNKNOWN : initialQuery.type();
        Query request = new Query(keyword, initialQuery.year(), type, initialQuery.language());
        render();
        FutureTask<Void> task = new FutureTask<>(() -> {
            List<Candidate> results;
            boolean failed = false;
            try { results = MetadataCandidateRanker.rank(request, repository.search(resource, requestedSource, request)); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); results = Collections.emptyList(); failed = true; }
            catch (Exception e) { results = Collections.emptyList(); failed = true; }
            boolean searchFailed = failed;
            List<Candidate> bounded = results == null ? Collections.emptyList() : List.copyOf(results.subList(0, Math.min(RESULT_LIMIT, results.size())));
            List<Candidate> finalResults = bounded;
            activity.runOnUiThread(() -> {
                if (!current() || dialog == null || !dialog.isShowing()) return;
                if (!state.complete(requestedSource, token, finalResults, searchFailed)) return;
                pending.remove(requestedSource);
                if (source != requestedSource) return;
                render();
                if (repository.availability(resource, requestedSource) == Availability.AVAILABLE
                        && !focusFirst()) binding.query.requestFocus();
            });
            return null;
        });
        pending.put(requestedSource, task);
        Task.largeExecutor().execute(task);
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
            view.setText(Util.isLeanback() ? sourceName(value) + " · " + status(availability) : sourceName(value));
            if (!Util.isLeanback()) {
                sourceStatus(value).setText(status(availability));
                MaterialButton button = (MaterialButton) view;
                button.setBackgroundTintList(ColorStateList.valueOf(value == source
                        ? ThemeController.current().colorPrimaryContainer() : Color.TRANSPARENT));
                button.setTextColor(value == source ? ThemeController.current().colorOnPrimaryContainer()
                        : ThemeController.current().colorOnSurfaceVariant());
            }
            view.setSelected(value == source);
            view.setContentDescription(sourceName(value) + ", " + status(availability));
        }
    }

    private TextView sourceStatus(Source value) {
        return switch (value) {
            case TMDB -> binding.statusTmdb;
            case DOUBAN -> binding.statusDouban;
            case BANGUMI -> binding.statusBangumi;
        };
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
            String metadata = candidate.subtitle();
            if (metadata.isEmpty()) metadata = year.isEmpty() ? type : year + " · " + type;
            else {
                if (!year.isEmpty() && !metadata.contains(year)) metadata += " · " + year;
                if (!metadata.contains(type)) metadata += " · " + type;
            }
            String sourceLabel = sourceName(candidate.identity().source());
            if (!metadata.contains(sourceLabel)) metadata += " · " + sourceLabel;
            if (candidate.rating() != null && candidate.rating().value() > 0) {
                String rating = String.format(Locale.ROOT, "%.1f", candidate.rating().value());
                String localRating = String.format(Locale.getDefault(), "%.1f", candidate.rating().value());
                if (!metadata.contains(rating) && !metadata.contains(localRating)) {
                    metadata += " · " + localRating + "/" + candidate.rating().scale();
                }
            }
            item.subtitle.setText(metadata);
            String overview = candidate.overview();
            item.overview.setText(overview);
            item.overview.setVisibility(overview.isEmpty() ? View.GONE : View.VISIBLE);
            boolean pinned = candidate.identity().equals(repository.pinned(resource));
            item.current.setVisibility(pinned ? View.VISIBLE : View.GONE);
            item.getRoot().setSelected(pinned);
            item.poster.setVisibility(View.VISIBLE);
            ImgUtil.load(candidate.title(), candidate.poster(), item.poster);
            item.getRoot().setContentDescription(candidate.title() + ", " + metadata + (overview.isEmpty() ? "" : ", " + overview));
            item.getRoot().setOnClickListener(v -> choose(candidate));
        }
    }
}
