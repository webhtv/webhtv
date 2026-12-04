package com.fongmi.android.tv.ui.dialog;

import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcelable;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Toast;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.FragmentActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.AdapterMetadataCommentBinding;
import com.fongmi.android.tv.databinding.DialogMetadataCommentsBinding;
import com.fongmi.android.tv.event.ConfigEvent;
import com.fongmi.android.tv.metadata.DetailMetadata.Identity;
import com.fongmi.android.tv.metadata.DetailMetadata.Query;
import com.fongmi.android.tv.metadata.DetailMetadata.Resource;
import com.fongmi.android.tv.metadata.DetailMetadata.Source;
import com.fongmi.android.tv.metadata.MetadataAccess;
import com.fongmi.android.tv.metadata.MetadataComments.Entry;
import com.fongmi.android.tv.metadata.MetadataComments.Kind;
import com.fongmi.android.tv.metadata.MetadataComments.Page;
import com.fongmi.android.tv.metadata.MetadataPreferences;
import com.fongmi.android.tv.metadata.MetadataRepository;
import com.fongmi.android.tv.service.PersonalRecommendationService.DoubanRateLimitException;
import com.fongmi.android.tv.theme.ThemeController;
import com.fongmi.android.tv.utils.Task;
import com.github.catvod.utils.Prefers;
import java.math.BigDecimal;
import java.net.URI;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.BooleanSupplier;
import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

/** One modal panel for an immutable resource/query snapshot. Mutable UI state belongs to the main thread. */
public final class MetadataCommentsDialog {
    private final FragmentActivity activity;
    private final MetadataRepository repository;
    private final Resource resource;
    private final Query query;
    private final Executor worker;
    private final BooleanSupplier resourceCurrent;
    private final Identity pin;
    private final long revision;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final DialogMetadataCommentsBinding binding;
    private final LinearLayoutManager listLayout;
    private final EnumMap<Kind, Tab> tabs = new EnumMap<>(Kind.class);
    private final ViewTreeObserver.OnGlobalLayoutListener resize = this::configureWindow;
    // Preference apply can notify synchronously before MetadataPreferences increments its revision.
    private final SharedPreferences.OnSharedPreferenceChangeListener preferencesChanged = (prefs, key) -> ui.post(this::checkScope);
    private final Dialog dialog;
    private Kind kind = Kind.SHORT;
    private Identity identity;
    private boolean resolveAgain;
    private FutureTask<Void> pending;
    private long token;
    private boolean observing;
    private boolean closed;
    private boolean available;
    private Boolean compactMode;

    public static MetadataCommentsDialog show(FragmentActivity activity, MetadataRepository repository,
                                               Resource resource, Query query) {
        return show(activity, repository, resource, query, Task.executor(), () -> resource.equals(MetadataAccess.currentResource(resource.siteKey(), resource.vodId())));
    }

    static MetadataCommentsDialog show(FragmentActivity activity, MetadataRepository repository, Resource resource,
                                       Query query, Executor worker, BooleanSupplier resourceCurrent) {
        MetadataCommentsDialog panel = new MetadataCommentsDialog(activity, repository, resource, query, worker, resourceCurrent);
        panel.open();
        return panel;
    }

    private MetadataCommentsDialog(FragmentActivity activity, MetadataRepository repository, Resource resource,
                                   Query query, Executor worker, BooleanSupplier resourceCurrent) {
        this.activity = activity;
        this.repository = repository;
        this.resource = resource;
        this.query = query;
        this.worker = worker;
        this.resourceCurrent = resourceCurrent;
        pin = repository.pinned(resource);
        revision = MetadataPreferences.policyRevision();
        var context = new ContextThemeWrapper(activity, R.style.Theme_WebHTV_Dialog);
        binding = DialogMetadataCommentsBinding.inflate(LayoutInflater.from(context));
        ViewCompat.setAccessibilityPaneTitle(binding.getRoot(), activity.getString(R.string.metadata_comments_title));
        for (Kind tabKind : Kind.values()) tabs.put(tabKind, new Tab());
        listLayout = new LinearLayoutManager(context);
        binding.commentsList.setLayoutManager(listLayout);
        binding.commentsList.setAdapter(tabs.get(kind).adapter);
        binding.commentsShort.setOnClickListener(view -> select(Kind.SHORT));
        binding.commentsReview.setOnClickListener(view -> select(Kind.REVIEW));
        binding.commentsPage.setOnClickListener(view -> request());
        binding.commentsClose.setOnClickListener(view -> dismiss());
        dialog = new Dialog(context);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setTitle(R.string.metadata_comments_title);
        dialog.setContentView(binding.getRoot());
        dialog.setCanceledOnTouchOutside(true);
        dialog.setOnDismissListener(ignored -> dispose());
    }

    private void open() {
        if (activity.isFinishing() || activity.isDestroyed() || !scopeCurrent()) return;
        Window window = dialog.getWindow();
        if (window == null) return;
        var shell = LightDialog.shell(dialog.getContext());
        window.setBackgroundDrawable(shell);
        window.getDecorView().setPadding(0, 0, 0, 0);
        window.clearFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        configureWindow();
        dialog.show();
        configureWindow();
        ThemeController.bindDialog(dialog);
        ThemeController.bindWindowBackground(shell);
        activity.getWindow().getDecorView().getViewTreeObserver().addOnGlobalLayoutListener(resize);
        window.getDecorView().getViewTreeObserver().addOnGlobalLayoutListener(resize);
        Prefers.getPrefers().registerOnSharedPreferenceChangeListener(preferencesChanged);
        EventBus.getDefault().register(this);
        observing = true;
        available = repository.commentsAvailable(resource);
        render();
        if (!binding.getRoot().isInTouchMode()) binding.commentsShort.requestFocus();
        if (available) request();
    }

    public boolean isShowing() { return !closed && dialog.isShowing(); }

    public void dismiss() {
        dispose();
        dialog.dismiss();
    }

    private void dispose() {
        if (closed) return;
        closed = true;
        cancelRequest();
        ui.removeCallbacksAndMessages(null);
        if (!observing) return;
        observing = false;
        Prefers.getPrefers().unregisterOnSharedPreferenceChangeListener(preferencesChanged);
        EventBus.getDefault().unregister(this);
        activity.getWindow().getDecorView().getViewTreeObserver().removeOnGlobalLayoutListener(resize);
        if (dialog.getWindow() != null) dialog.getWindow().getDecorView().getViewTreeObserver().removeOnGlobalLayoutListener(resize);
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onConfigEvent(ConfigEvent event) {
        if (event.isVod()) dismiss();
    }

    private boolean scopeCurrent() {
        return resourceCurrent.getAsBoolean() && revision == MetadataPreferences.policyRevision()
                && Objects.equals(pin, repository.pinned(resource));
    }

    private boolean checkScope() {
        if (!isShowing()) return false;
        if (scopeCurrent() && available == repository.commentsAvailable(resource)) return true;
        dismiss();
        return false;
    }

    private void select(Kind next) {
        if (!checkScope() || kind == next) return;
        cancelRequest();
        tabs.get(kind).scroll = listLayout.onSaveInstanceState();
        kind = next;
        Tab tab = tabs.get(next);
        binding.commentsList.setAdapter(tab.adapter);
        if (tab.scroll == null) listLayout.scrollToPosition(0);
        else listLayout.onRestoreInstanceState(tab.scroll);
        render();
        if (!tab.loaded && tab.status == 0) request();
    }

    private void cancelRequest() {
        ++token;
        if (pending != null) pending.cancel(true);
        pending = null;
    }

    private void request() {
        if (!checkScope() || pending != null || !available) return;
        Tab tab = tabs.get(kind);
        if (tab.loaded && !tab.more && !tab.retry) return;
        Kind requestedKind = kind;
        int offset = tab.offset;
        long expected = ++token;
        Identity lockedIdentity = identity;
        Identity alreadyResolved = resolveAgain ? null : lockedIdentity;
        pending = new FutureTask<>(() -> {
            Identity resolved = alreadyResolved;
            Page page = null;
            Exception failure = null;
            try {
                if (workerCurrent()) {
                    if (resolved == null) resolved = repository.resolveCommentsIdentity(resource, query);
                    if (resolved != null && (lockedIdentity == null || lockedIdentity.equals(resolved)) && workerCurrent()) {
                        page = repository.comments(resource, resolved, requestedKind, offset, query.language());
                    }
                }
            } catch (Exception e) {
                failure = e;
            }
            Identity answer = resolved;
            Page result = page;
            Exception error = failure;
            ui.post(() -> complete(expected, requestedKind, offset, answer, result, error));
            return null;
        });
        render();
        try {
            worker.execute(pending);
        } catch (RejectedExecutionException e) {
            complete(expected, requestedKind, offset, alreadyResolved, null, e);
        }
    }

    private boolean workerCurrent() {
        return !Thread.currentThread().isInterrupted() && scopeCurrent() && repository.commentsAvailable(resource);
    }

    private void complete(long expected, Kind requestedKind, int offset, Identity answer, Page page, Exception error) {
        if (expected != token || requestedKind != kind || !checkScope()) return;
        pending = null;
        Tab tab = tabs.get(kind);
        if (identity != null && answer != null && !identity.equals(answer)) {
            dismiss();
            return;
        }
        if (answer != null) identity = answer;
        tab.retry = false;
        if (error != null) {
            tab.status = failureStatus(error);
            tab.retry = true;
        } else if (answer == null && identity == null) {
            tab.loaded = true;
            tab.more = false;
            tab.status = R.string.metadata_comments_no_match;
        } else if (page == null) {
            resolveAgain = true;
            tab.status = R.string.metadata_comments_unavailable;
            tab.retry = true;
        } else if (page.kind() != requestedKind || page.offset() != offset) {
            tab.status = R.string.metadata_comments_error;
            tab.retry = true;
        } else {
            resolveAgain = false;
            int appended = tab.adapter.append(page.entries(), requestedKind);
            tab.loaded = true;
            tab.offset = page.nextOffset();
            tab.more = page.hasMore() && (appended > 0 || (offset == 0 && page.entries().isEmpty()));
            tab.status = tab.adapter.getItemCount() > 0 ? 0 : page.rawCount() == 0
                    ? R.string.metadata_comments_empty : R.string.metadata_comments_filtered;
        }
        render();
    }

    private int failureStatus(Exception error) {
        if (error instanceof DoubanRateLimitException) return R.string.metadata_comments_rate_limited;
        if (error instanceof InterruptedException) return R.string.metadata_comments_unavailable;
        return R.string.metadata_comments_error;
    }

    private void render() {
        Tab tab = tabs.get(kind);
        boolean loading = pending != null;
        binding.commentsShort.setSelected(kind == Kind.SHORT);
        binding.commentsReview.setSelected(kind == Kind.REVIEW);
        int message = !available ? R.string.metadata_comments_disabled : loading ? R.string.metadata_comments_loading : tab.status;
        binding.commentsStatus.setText(message == 0 ? "" : activity.getString(message));
        boolean showPage = available && (tab.more || tab.retry);
        boolean hasRows = tab.adapter.getItemCount() > 0;
        int selected = kind == Kind.SHORT ? R.id.commentsShort : R.id.commentsReview;
        int footer = showPage ? R.id.commentsPage : R.id.commentsClose;
        binding.commentsList.setVisibility(hasRows ? View.VISIBLE : View.INVISIBLE);
        binding.commentsShort.setNextFocusDownId(hasRows ? R.id.commentsList : footer);
        binding.commentsReview.setNextFocusDownId(hasRows ? R.id.commentsList : footer);
        binding.commentsPage.setNextFocusUpId(hasRows ? R.id.commentsList : selected);
        binding.commentsClose.setNextFocusUpId(hasRows ? R.id.commentsList : selected);
        binding.commentsClose.setNextFocusLeftId(showPage ? R.id.commentsPage : View.NO_ID);
        binding.commentsPage.setText(tab.retry ? R.string.metadata_comments_retry : R.string.metadata_comments_more);
        if (!showPage && binding.commentsPage.hasFocus()) binding.commentsClose.requestFocus();
        binding.commentsPage.setVisibility(showPage ? View.VISIBLE : View.GONE);
    }

    private void configureWindow() {
        if (closed || dialog.getWindow() == null) return;
        Window window = dialog.getWindow();
        Rect visible = new Rect();
        activity.getWindow().getDecorView().getWindowVisibleDisplayFrame(visible);
        var metrics = activity.getResources().getDisplayMetrics();
        int availableWidth = visible.width() > 0 ? visible.width() : metrics.widthPixels;
        int availableHeight = visible.height() > 0 ? visible.height() : metrics.heightPixels;
        WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(window.getDecorView());
        if (insets != null && insets.isVisible(WindowInsetsCompat.Type.ime())) {
            int aboveIme = metrics.heightPixels - insets.getInsets(WindowInsetsCompat.Type.ime()).bottom;
            if (aboveIme > 0) availableHeight = Math.min(availableHeight, aboveIme);
        }
        boolean compact = availableHeight < dp(210);
        int width = Math.max(1, Math.min(dp(760), availableWidth - dp(24)));
        int height = Math.max(1, Math.min(dp(520), availableHeight - dp(compact ? 0 : 24)));
        if (compactMode == null || compactMode != compact) {
            compactMode = compact;
            binding.commentsTitle.setVisibility(compact ? View.GONE : View.VISIBLE);
            binding.commentsStatus.setMaxLines(compact ? 1 : 2);
            binding.commentsStatus.setHeight(dp(compact ? 24 : 38));
        }
        if (window.getAttributes().width != width || window.getAttributes().height != height) window.setLayout(width, height);
    }

    private int dp(int value) { return Math.round(value * activity.getResources().getDisplayMetrics().density); }

    private void openExternal(URI uri) {
        if (uri == null || !checkScope()) return;
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(uri.toString())));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(activity, R.string.metadata_comments_no_browser, Toast.LENGTH_SHORT).show();
        }
    }

    private final class Tab {
        final CommentAdapter adapter = new CommentAdapter();
        Parcelable scroll;
        int offset, status;
        boolean loaded, more, retry;
    }

    private final class CommentAdapter extends RecyclerView.Adapter<CommentHolder> {
        private final List<Entry> rows = new ArrayList<>();
        private final Set<String> ids = new HashSet<>();

        int append(List<Entry> entries, Kind requestedKind) {
            int start = rows.size();
            for (Entry entry : entries) {
                if (entry.source() == Source.DOUBAN && entry.kind() == requestedKind && ids.add(entry.id())) rows.add(entry);
            }
            int added = rows.size() - start;
            if (added > 0) notifyItemRangeInserted(start, added);
            return added;
        }

        @Override public int getItemCount() { return rows.size(); }

        @Override public CommentHolder onCreateViewHolder(ViewGroup parent, int viewType) {
            return new CommentHolder(AdapterMetadataCommentBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
        }

        @Override public void onBindViewHolder(CommentHolder holder, int position) {
            Entry entry = rows.get(position);
            var row = holder.binding;
            row.commentKind.setText(entry.kind() == Kind.REVIEW ? R.string.metadata_comments_review : R.string.metadata_comments_short);
            row.commentTitle.setText(entry.title());
            row.commentTitle.setVisibility(entry.title().isEmpty() ? View.GONE : View.VISIBLE);
            row.commentText.setText(entry.text());
            List<String> facts = new ArrayList<>();
            facts.add(entry.author().isEmpty() ? activity.getString(R.string.metadata_comments_unknown_author) : entry.author());
            facts.add(activity.getString(R.string.metadata_match_source_douban));
            if (!entry.date().isEmpty()) facts.add(entry.date());
            facts.add(entry.ratingScale() > 0 ? activity.getString(R.string.metadata_comments_rating,
                    BigDecimal.valueOf(entry.rating()).stripTrailingZeros().toPlainString(), Integer.toString(entry.ratingScale()))
                    : activity.getString(R.string.metadata_comments_unrated));
            facts.add(activity.getString(R.string.metadata_comments_votes, entry.votes()));
            if (entry.kind() == Kind.REVIEW || entry.replies() > 0) facts.add(activity.getString(R.string.metadata_comments_replies, entry.replies()));
            row.commentFacts.setText(String.join(" · ", facts));
            URI uri = entry.safeExternalUri();
            row.commentOpen.setVisibility(uri == null ? View.GONE : View.VISIBLE);
            row.commentOpen.setOnClickListener(uri == null ? null : view -> openExternal(uri));
        }
    }

    private static final class CommentHolder extends RecyclerView.ViewHolder {
        final AdapterMetadataCommentBinding binding;
        CommentHolder(AdapterMetadataCommentBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }
}
