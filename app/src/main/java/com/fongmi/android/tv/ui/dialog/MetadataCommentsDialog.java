package com.fongmi.android.tv.ui.dialog;

import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcelable;
import android.view.ContextThemeWrapper;
import android.view.KeyEvent;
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
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleOwner;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.AdapterMetadataCommentBinding;
import com.fongmi.android.tv.databinding.DialogMetadataCommentsBinding;
import com.fongmi.android.tv.event.ConfigEvent;
import com.fongmi.android.tv.metadata.DetailMetadata.Query;
import com.fongmi.android.tv.metadata.DetailMetadata.Resource;
import com.fongmi.android.tv.metadata.MetadataAccess;
import com.fongmi.android.tv.metadata.MetadataComments.Entry;
import com.fongmi.android.tv.metadata.MetadataComments.Kind;
import com.fongmi.android.tv.metadata.MetadataCommentsController;
import com.fongmi.android.tv.metadata.MetadataCommentsState;
import com.fongmi.android.tv.metadata.MetadataCommentsState.Status;
import com.fongmi.android.tv.metadata.MetadataPreferences;
import com.fongmi.android.tv.metadata.MetadataRepository;
import com.fongmi.android.tv.theme.ThemeController;
import com.fongmi.android.tv.ui.custom.MetadataCommentsStyle;
import com.fongmi.android.tv.utils.Task;
import com.github.catvod.utils.Prefers;
import java.net.URI;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

/** One modal panel for an immutable resource/query snapshot. Mutable UI state belongs to the main thread. */
public final class MetadataCommentsDialog implements DefaultLifecycleObserver {
    private final FragmentActivity activity;
    private final MetadataCommentsController controller;
    private final Kind initialKind;
    private final boolean owned;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final DialogMetadataCommentsBinding binding;
    private final LinearLayoutManager listLayout;
    private final EnumMap<Kind, Tab> tabs = new EnumMap<>(Kind.class);
    private final ViewTreeObserver.OnGlobalLayoutListener resize = this::configureWindow;
    // Preference apply can notify synchronously before MetadataPreferences increments its revision.
    private final SharedPreferences.OnSharedPreferenceChangeListener preferencesChanged = (prefs, key) -> ui.post(this::checkScope);
    private final Dialog dialog;
    private Kind kind;
    private Runnable unsubscribe;
    private boolean observing;
    private boolean closed;
    private Boolean compactMode;

    public static MetadataCommentsDialog show(FragmentActivity activity, MetadataRepository repository,
                                               Resource resource, Query query) {
        return show(activity, repository, resource, query, Task.executor(), () -> resource.equals(MetadataAccess.currentResource(resource.siteKey(), resource.vodId())));
    }

    static MetadataCommentsDialog show(FragmentActivity activity, MetadataRepository repository, Resource resource,
                                       Query query, Executor worker, BooleanSupplier resourceCurrent) {
        MetadataCommentsController controller = new MetadataCommentsController(repository, resource, query, worker,
                new Handler(Looper.getMainLooper())::post, resourceCurrent, MetadataPreferences::policyRevision);
        MetadataCommentsDialog panel = new MetadataCommentsDialog(activity, controller, Kind.SHORT, true);
        panel.open();
        return panel;
    }

    public static MetadataCommentsDialog show(FragmentActivity activity, MetadataCommentsController controller, Kind initialKind) {
        MetadataCommentsDialog panel = new MetadataCommentsDialog(activity, controller, initialKind, false);
        panel.open();
        return panel;
    }

    private MetadataCommentsDialog(FragmentActivity activity, MetadataCommentsController controller, Kind initialKind, boolean owned) {
        this.activity = activity;
        this.controller = controller;
        this.initialKind = initialKind;
        this.owned = owned;
        kind = initialKind;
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
        if (!scopeCurrent()) {
            dispose();
            return;
        }
        Window window = dialog.getWindow();
        if (window == null) {
            dispose();
            return;
        }
        var shell = LightDialog.shell(dialog.getContext());
        window.setBackgroundDrawable(shell);
        window.getDecorView().setPadding(0, 0, 0, 0);
        window.clearFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        configureWindow();
        dialog.show();
        configureWindow();
        ThemeController.bindDialog(dialog);
        shell.setTint(ThemeController.current().colorSurface() | Color.BLACK);
        MetadataCommentsStyle.action(binding.commentsPage);
        MetadataCommentsStyle.action(binding.commentsClose);
        activity.getWindow().getDecorView().getViewTreeObserver().addOnGlobalLayoutListener(resize);
        window.getDecorView().getViewTreeObserver().addOnGlobalLayoutListener(resize);
        Prefers.getPrefers().registerOnSharedPreferenceChangeListener(preferencesChanged);
        EventBus.getDefault().register(this);
        observing = true;
        activity.getLifecycle().addObserver(this);
        Runnable removeObserver = controller.observe(this::render);
        if (closed) {
            removeObserver.run();
            return;
        }
        unsubscribe = removeObserver;
        if (!binding.getRoot().isInTouchMode()) {
            (kind == Kind.SHORT ? binding.commentsShort : binding.commentsReview).requestFocus();
        }
        controller.select(kind);
    }

    public boolean isShowing() { return !closed && dialog.isShowing(); }

    public void dismiss() {
        dispose();
        dialog.dismiss();
    }

    private void dispose() {
        if (closed) return;
        closed = true;
        if (unsubscribe != null) {
            unsubscribe.run();
            unsubscribe = null;
        }
        ui.removeCallbacksAndMessages(null);
        activity.getLifecycle().removeObserver(this);
        if (observing) {
            observing = false;
            Prefers.getPrefers().unregisterOnSharedPreferenceChangeListener(preferencesChanged);
            EventBus.getDefault().unregister(this);
            activity.getWindow().getDecorView().getViewTreeObserver().removeOnGlobalLayoutListener(resize);
            if (dialog.getWindow() != null) dialog.getWindow().getDecorView().getViewTreeObserver().removeOnGlobalLayoutListener(resize);
        }
        if (owned) controller.close();
        else if (scopeCurrent() && activity.getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.STARTED)
                && controller.state().tab(initialKind).status() == Status.IDLE) controller.select(initialKind);
    }

    @Override public void onStop(LifecycleOwner owner) { dismiss(); }

    @Override public void onDestroy(LifecycleOwner owner) { dismiss(); }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onConfigEvent(ConfigEvent event) {
        if (event.isVod()) dismiss();
    }

    private boolean scopeCurrent() {
        return !activity.isFinishing() && !activity.isDestroyed() && controller.isCurrent();
    }

    private boolean checkScope() {
        if (!isShowing()) return false;
        if (scopeCurrent()) return true;
        dismiss();
        return false;
    }

    private void select(Kind next) {
        if (!checkScope() || kind == next) return;
        tabs.get(kind).scroll = listLayout.onSaveInstanceState();
        kind = next;
        Tab tab = tabs.get(next);
        binding.commentsList.setAdapter(tab.adapter);
        if (tab.scroll == null) listLayout.scrollToPosition(0);
        else listLayout.onRestoreInstanceState(tab.scroll);
        controller.select(next);
        render(controller.state());
    }

    private void request() {
        if (checkScope()) controller.request(kind);
    }

    private void render(MetadataCommentsState state) {
        if (!checkScope()) return;
        for (Kind tabKind : Kind.values()) {
            MetadataCommentsState.Tab snapshot = state.tab(tabKind);
            Tab panelTab = tabs.get(tabKind);
            panelTab.adapter.submit(snapshot.entries());
            if (snapshot.status() != Status.LOADING) panelTab.retryAction = snapshot.canRetry();
        }
        MetadataCommentsState.Tab tab = state.tab(kind);
        MetadataCommentsStyle.tab(binding.commentsShort, kind == Kind.SHORT);
        MetadataCommentsStyle.tab(binding.commentsReview, kind == Kind.REVIEW);
        int message = switch (tab.status()) {
            case IDLE, LOADING -> R.string.metadata_comments_loading;
            case READY -> 0;
            case DISABLED -> R.string.metadata_comments_disabled;
            case NO_MATCH -> R.string.metadata_comments_no_match;
            case EMPTY -> R.string.metadata_comments_empty;
            case FILTERED -> R.string.metadata_comments_filtered;
            case ERROR -> R.string.metadata_comments_error;
            case RATE_LIMITED -> R.string.metadata_comments_rate_limited;
            case UNAVAILABLE -> R.string.metadata_comments_unavailable;
        };
        binding.commentsStatus.setText(message == 0 ? "" : activity.getString(message));
        binding.commentsStatus.setVisibility(message == 0 ? View.GONE : View.VISIBLE);
        boolean retryAction = tabs.get(kind).retryAction;
        boolean showPage = state.available() && (tab.hasMore() || retryAction);
        boolean hasRows = !tab.entries().isEmpty();
        int selected = kind == Kind.SHORT ? R.id.commentsShort : R.id.commentsReview;
        int footer = showPage ? R.id.commentsPage : R.id.commentsClose;
        binding.commentsList.setVisibility(hasRows ? View.VISIBLE : View.INVISIBLE);
        binding.commentsShort.setNextFocusDownId(hasRows ? R.id.commentsList : footer);
        binding.commentsReview.setNextFocusDownId(hasRows ? R.id.commentsList : footer);
        binding.commentsPage.setNextFocusUpId(hasRows ? R.id.commentsList : selected);
        binding.commentsClose.setNextFocusUpId(hasRows ? R.id.commentsList : selected);
        binding.commentsClose.setNextFocusLeftId(showPage ? R.id.commentsPage : View.NO_ID);
        binding.commentsPage.setText(retryAction ? R.string.metadata_comments_retry : R.string.metadata_comments_more);
        if (!showPage && binding.commentsPage.hasFocus()) binding.commentsClose.requestFocus();
        binding.commentsPage.setVisibility(showPage ? View.VISIBLE : View.GONE);
    }

    private void configureWindow() {
        if (closed || dialog.getWindow() == null || (isShowing() && !checkScope())) return;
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
        float fontScale = activity.getResources().getConfiguration().fontScale;
        boolean compact = availableHeight < dp(210) * Math.max(1f, fontScale);
        int width = Math.max(1, Math.min(dp(760), availableWidth - dp(24)));
        int height = Math.max(1, Math.min(dp(520), availableHeight - dp(compact ? 0 : 24)));
        if (compactMode == null || compactMode != compact) {
            compactMode = compact;
            binding.commentsTitle.setVisibility(compact ? View.GONE : View.VISIBLE);
            binding.commentsStatus.setMaxLines(compact ? 1 : 2);
        }
        if (window.getAttributes().width != width || window.getAttributes().height != height) window.setLayout(width, height);
    }

    private boolean scrollReadingRow(View view, int keyCode, KeyEvent event) {
        if (event.getAction() != KeyEvent.ACTION_DOWN || (keyCode != KeyEvent.KEYCODE_DPAD_UP && keyCode != KeyEvent.KEYCODE_DPAD_DOWN)) return false;
        RecyclerView list = binding.commentsList;
        int viewport = list.getHeight() - list.getPaddingTop() - list.getPaddingBottom();
        if (viewport <= 0 || view.getHeight() <= viewport) return false;
        boolean down = keyCode == KeyEvent.KEYCODE_DPAD_DOWN;
        int hidden = down ? view.getBottom() - (list.getHeight() - list.getPaddingBottom()) : list.getPaddingTop() - view.getTop();
        if (hidden <= 0 || !list.canScrollVertically(down ? 1 : -1)) return false;
        int step = Math.min(hidden, Math.max(1, viewport * 2 / 3));
        binding.commentsList.scrollBy(0, down ? step : -step);
        return true;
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
        boolean retryAction;
    }

    private final class CommentAdapter extends RecyclerView.Adapter<CommentHolder> {
        private List<Entry> rows = List.of();

        void submit(List<Entry> entries) {
            if (rows.equals(entries)) return;
            int start = rows.size();
            boolean appended = entries.size() >= start && entries.subList(0, start).equals(rows);
            rows = entries;
            if (appended) notifyItemRangeInserted(start, rows.size() - start);
            else notifyDataSetChanged();
        }

        @Override public int getItemCount() { return rows.size(); }

        @Override public CommentHolder onCreateViewHolder(ViewGroup parent, int viewType) {
            var binding = AdapterMetadataCommentBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false);
            MetadataCommentsStyle.row(binding.getRoot());
            MetadataCommentsStyle.action(binding.commentOpen);
            binding.getRoot().setOnKeyListener((view, keyCode, event) -> scrollReadingRow(view, keyCode, event)
                    || (event.getAction() == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_DOWN
                    && binding.commentOpen.getVisibility() == View.VISIBLE && binding.commentOpen.requestFocus()));
            binding.commentOpen.setOnKeyListener((view, keyCode, event) -> event.getAction() == KeyEvent.ACTION_DOWN
                    && keyCode == KeyEvent.KEYCODE_DPAD_UP && binding.getRoot().requestFocus());
            return new CommentHolder(binding);
        }

        @Override public void onBindViewHolder(CommentHolder holder, int position) {
            Entry entry = rows.get(position);
            var row = holder.binding;
            row.commentTitle.setText(entry.title());
            row.commentTitle.setVisibility(entry.title().isEmpty() ? View.GONE : View.VISIBLE);
            row.commentText.setText(entry.text());
            List<String> facts = new ArrayList<>();
            facts.add(entry.author().isEmpty() ? activity.getString(R.string.metadata_comments_unknown_author) : entry.author());
            if (!entry.date().isEmpty()) facts.add(entry.date());
            var palette = ThemeController.current();
            row.commentTitle.setTextColor(palette.colorOnSurface());
            row.commentText.setTextColor(palette.colorOnSurface());
            row.commentFacts.setTextColor(palette.colorOnSurfaceVariant());
            row.commentRating.setTextColors(palette.colorOnSurface(), palette.colorOnSurfaceVariant());
            row.commentRating.bind(entry.rating(), entry.ratingScale(), activity.getString(R.string.metadata_match_source_douban));
            facts.add(activity.getString(R.string.metadata_comments_votes, entry.votes()));
            if (entry.kind() == Kind.REVIEW || entry.replies() > 0) facts.add(activity.getString(R.string.metadata_comments_replies, entry.replies()));
            row.commentFacts.setText(String.join(" · ", facts));
            URI uri = entry.kind() == Kind.REVIEW ? entry.safeExternalUri() : null;
            row.commentOpen.setVisibility(uri == null ? View.GONE : View.VISIBLE);
            row.commentOpen.setFocusable(uri != null);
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
