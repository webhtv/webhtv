package com.fongmi.android.tv.ui.dialog;

import android.graphics.Rect;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowManager;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.FragmentActivity;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.AdapterMetadataFieldSourceBinding;
import com.fongmi.android.tv.databinding.DialogMetadataFieldRulesBinding;
import com.fongmi.android.tv.databinding.ItemMetadataFieldSectionBinding;
import com.fongmi.android.tv.metadata.DetailMetadata.Source;
import com.fongmi.android.tv.metadata.MetadataFieldRules;
import com.fongmi.android.tv.metadata.MetadataFieldRules.Field;
import com.fongmi.android.tv.metadata.MetadataFieldRules.Mode;
import com.fongmi.android.tv.metadata.MetadataFieldRules.Origin;
import com.fongmi.android.tv.metadata.MetadataFieldRules.Rule;
import com.fongmi.android.tv.metadata.MetadataPreferences;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.theme.WebHtvAlertDialogBuilder;
import com.fongmi.android.tv.utils.Util;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

public final class MetadataFieldRulesDialog {
    private final FragmentActivity activity;
    private final DialogMetadataFieldRulesBinding binding;
    private final Map<Field, Section> sections = new EnumMap<>(Field.class);
    private AlertDialog dialog;

    public static MetadataFieldRulesDialog show(FragmentActivity activity) {
        MetadataFieldRulesDialog editor = new MetadataFieldRulesDialog(activity);
        editor.show();
        return editor;
    }

    private MetadataFieldRulesDialog(FragmentActivity activity) {
        this.activity = activity;
        binding = DialogMetadataFieldRulesBinding.inflate(LayoutInflater.from(
                new ContextThemeWrapper(activity, R.style.Theme_WebHTV_Dialog)));
    }

    private void show() {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        dialog = new WebHtvAlertDialogBuilder(activity, R.style.Theme_WebHTV_Dialog)
                .setView(binding.getRoot()).create();
        for (Field field : Field.values()) {
            Section section = new Section(field);
            sections.put(field, section);
            binding.fieldSections.addView(section.views.getRoot());
        }
        binding.offlineHint.setVisibility(MetadataPreferences.isEnabled() ? View.GONE : View.VISIBLE);
        binding.reset.setOnClickListener(v -> {
            MetadataPreferences.resetFieldRules();
            for (Section section : sections.values()) section.refresh();
            binding.reset.requestFocus();
        });
        binding.cancel.setOnClickListener(v -> dismiss());
        ViewTreeObserver.OnGlobalLayoutListener resize = () -> configureWindow(dialog, 640);
        dialog.setOnDismissListener(d -> {
            activity.getWindow().getDecorView().getViewTreeObserver().removeOnGlobalLayoutListener(resize);
            if (dialog.getWindow() != null) dialog.getWindow().getDecorView().getViewTreeObserver().removeOnGlobalLayoutListener(resize);
        });
        dialog.show();
        LightDialog.apply(dialog);
        configureWindow(dialog, 640);
        activity.getWindow().getDecorView().getViewTreeObserver().addOnGlobalLayoutListener(resize);
        if (dialog.getWindow() != null) dialog.getWindow().getDecorView().getViewTreeObserver().addOnGlobalLayoutListener(resize);
        binding.getRoot().post(() -> {
            linkFocus();
            if (!Util.isMobile()) {
                List<View[]> rows = focusRows();
                if (!rows.isEmpty()) rows.get(0)[0].requestFocus();
            }
        });
    }

    public void dismiss() {
        if (dialog != null) dialog.dismiss();
    }

    static List<Origin> displayedOrigins(Field field, Rule rule) {
        List<Origin> result = new ArrayList<>();
        for (Origin origin : rule.order()) if (MetadataFieldRules.supports(field, origin) && !result.contains(origin)) result.add(origin);
        for (Origin origin : Origin.values()) if (MetadataFieldRules.supports(field, origin) && !result.contains(origin)) result.add(origin);
        return result;
    }

    static Rule toggleSource(Field field, Rule rule, Origin origin, boolean enabled) {
        if (!MetadataFieldRules.supports(field, origin)) return rule;
        List<Origin> order = new ArrayList<>(rule.order());
        if (enabled && !order.contains(origin)) order.add(origin);
        if (!enabled) order.remove(origin);
        return new Rule(rule.mode(), order);
    }

    static Rule moveSource(Field field, Rule rule, Field targetField, Origin origin, Origin target) {
        if (field != targetField || !MetadataFieldRules.supports(field, origin) || !MetadataFieldRules.supports(field, target)) return rule;
        List<Origin> order = new ArrayList<>(rule.order());
        int from = order.indexOf(origin), to = order.indexOf(target);
        if (from < 0 || to < 0 || from == to) return rule;
        order.remove(from);
        order.add(to, origin);
        return new Rule(rule.mode(), order);
    }

    static Rule changeMode(Field field, Rule rule, Mode mode) {
        return MetadataFieldRules.supportsAggregate(field) ? new Rule(mode, rule.order()) : rule;
    }

    private final class Section {
        final Field field;
        final ItemMetadataFieldSectionBinding views;
        final SourcesAdapter adapter;
        ItemTouchHelper touchHelper;

        Section(Field field) {
            this.field = field;
            views = ItemMetadataFieldSectionBinding.inflate(LayoutInflater.from(binding.getRoot().getContext()), binding.fieldSections, false);
            views.fieldTitle.setText(fieldLabel(field));
            views.priority.setId(View.generateViewId());
            views.aggregate.setId(View.generateViewId());
            views.priority.setContentDescription(activity.getString(R.string.metadata_fields_mode_label,
                    activity.getString(fieldLabel(field)), activity.getString(R.string.metadata_fields_priority)));
            views.aggregate.setContentDescription(activity.getString(R.string.metadata_fields_mode_label,
                    activity.getString(fieldLabel(field)), activity.getString(R.string.metadata_fields_aggregate)));
            views.modeControls.setVisibility(MetadataFieldRules.supportsAggregate(field) ? View.VISIBLE : View.GONE);
            views.modeLabel.setVisibility(MetadataFieldRules.supportsAggregate(field) ? View.VISIBLE : View.GONE);
            views.priority.setOnClickListener(v -> save(changeMode(field, rule(), Mode.PRIORITY)));
            views.aggregate.setOnClickListener(v -> save(changeMode(field, rule(), Mode.AGGREGATE)));
            views.sources.setLayoutManager(new LinearLayoutManager(activity));
            views.sources.setItemAnimator(null);
            adapter = new SourcesAdapter(this);
            views.sources.setAdapter(adapter);
            if (Util.isMobile()) {
                touchHelper = new ItemTouchHelper(new ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP | ItemTouchHelper.DOWN, 0) {
                    @Override public boolean isLongPressDragEnabled() { return false; }
                    @Override public int getMovementFlags(RecyclerView recycler, RecyclerView.ViewHolder holder) {
                        return holder instanceof SourceHolder row && rule().order().contains(row.origin)
                                ? makeMovementFlags(ItemTouchHelper.UP | ItemTouchHelper.DOWN, 0) : 0;
                    }
                    @Override public boolean canDropOver(RecyclerView recycler, RecyclerView.ViewHolder current, RecyclerView.ViewHolder target) {
                        return current instanceof SourceHolder from && target instanceof SourceHolder to
                                && from.field == to.field && from.field == field
                                && rule().order().contains(from.origin) && rule().order().contains(to.origin);
                    }
                    @Override public boolean onMove(RecyclerView recycler, RecyclerView.ViewHolder current, RecyclerView.ViewHolder target) {
                        if (!canDropOver(recycler, current, target)) return false;
                        return move(((SourceHolder) current).origin, ((SourceHolder) target).origin, null);
                    }
                    @Override public void onSwiped(RecyclerView.ViewHolder holder, int direction) { }
                    @Override public void clearView(RecyclerView recycler, RecyclerView.ViewHolder holder) {
                        super.clearView(recycler, holder);
                        recycler.getParent().requestDisallowInterceptTouchEvent(false);
                        adapter.notifyItemRangeChanged(0, adapter.getItemCount());
                        binding.getRoot().post(MetadataFieldRulesDialog.this::linkFocus);
                    }
                });
                touchHelper.attachToRecyclerView(views.sources);
            }
            refresh();
        }

        Rule rule() { return MetadataPreferences.fieldRules().rule(field); }

        void save(Rule value) {
            MetadataPreferences.setFieldRules(MetadataPreferences.fieldRules().withRule(field, value));
            updateMode();
        }

        void updateMode() {
            Rule rule = rule();
            views.modeControls.check(rule.mode() == Mode.PRIORITY ? views.priority.getId() : views.aggregate.getId());
            views.modeLabel.setText(activity.getString(field == Field.RATING ? R.string.metadata_fields_mode : R.string.metadata_fields_generic_mode,
                    activity.getString(rule.mode() == Mode.PRIORITY ? R.string.metadata_fields_priority : R.string.metadata_fields_aggregate)));
            views.emptyHint.setVisibility(rule.order().isEmpty() ? View.VISIBLE : View.GONE);
        }

        void refresh() {
            updateMode();
            List<Origin> next = displayedOrigins(field, rule());
            for (int to = 0; to < next.size(); to++) {
                int from = adapter.origins.indexOf(next.get(to));
                if (from != to) {
                    Origin origin = adapter.origins.remove(from);
                    adapter.origins.add(to, origin);
                    adapter.notifyItemMoved(from, to);
                }
            }
            adapter.notifyItemRangeChanged(0, adapter.getItemCount());
            binding.getRoot().post(MetadataFieldRulesDialog.this::linkFocus);
        }

        void toggle(Origin origin, boolean enabled, View focused) {
            int from = adapter.origins.indexOf(origin);
            save(toggleSource(field, rule(), origin, enabled));
            int to = displayedOrigins(field, rule()).indexOf(origin);
            adapter.origins.remove(from);
            adapter.origins.add(to, origin);
            if (from != to) adapter.notifyItemMoved(from, to);
            adapter.notifyItemRangeChanged(0, adapter.getItemCount());
            restoreFocus(origin, focused);
        }

        boolean move(Origin origin, Origin target, View focused) {
            Rule before = rule();
            Rule after = moveSource(field, before, field, origin, target);
            if (before.equals(after)) return false;
            int from = adapter.origins.indexOf(origin), to = adapter.origins.indexOf(target);
            save(after);
            adapter.origins.remove(from);
            adapter.origins.add(to, origin);
            adapter.notifyItemMoved(from, to);
            if (focused != null) {
                adapter.notifyItemRangeChanged(0, adapter.getItemCount());
                restoreFocus(origin, focused);
            }
            return true;
        }

        void restoreFocus(Origin origin, View focused) {
            boolean hadFocus = focused != null && focused.hasFocus();
            binding.getRoot().post(() -> {
                linkFocus();
                if (!hadFocus) return;
                var holder = views.sources.findViewHolderForAdapterPosition(adapter.origins.indexOf(origin));
                if (holder instanceof SourceHolder row) {
                    View target = row.itemView.findViewById(focused.getId());
                    if (target == null || !target.isEnabled()) target = row.views.sourceEnabled;
                    target.requestFocus();
                }
            });
        }
    }

    private final class SourcesAdapter extends RecyclerView.Adapter<SourceHolder> {
        final Section section;
        final List<Origin> origins;
        final Map<Origin, Long> ids = new EnumMap<>(Origin.class);

        SourcesAdapter(Section section) {
            this.section = section;
            origins = displayedOrigins(section.field, section.rule());
            for (Origin origin : origins) ids.put(origin, (long) View.generateViewId());
            setHasStableIds(true);
        }
        @Override public long getItemId(int position) { return ids.get(origins.get(position)); }
        @Override public int getItemCount() { return origins.size(); }
        @Override public SourceHolder onCreateViewHolder(ViewGroup parent, int type) {
            return new SourceHolder(AdapterMetadataFieldSourceBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false), section.field);
        }
        @Override public void onBindViewHolder(SourceHolder holder, int position) {
            holder.origin = origins.get(position);
            Origin origin = holder.origin;
            Rule rule = section.rule();
            int index = rule.order().indexOf(origin);
            boolean enabled = index >= 0;
            String label = sourceName(origin);
            if (enabled) label = activity.getString(R.string.metadata_fields_ordered, index + 1, label);
            if (origin == Origin.IMDB) {
                if (!MetadataPreferences.isImdbEnabled()) label = activity.getString(R.string.metadata_fields_global_off, label);
            } else if (origin != Origin.SOURCE) {
                if (!MetadataPreferences.isSourceEnabled(Source.valueOf(origin.name()))) label = activity.getString(R.string.metadata_fields_global_off, label);
                else if (origin == Origin.TMDB && !Setting.isTmdbReady()) label = activity.getString(R.string.metadata_fields_unconfigured, label);
            }
            var row = holder.views;
            row.sourceEnabled.setOnCheckedChangeListener(null);
            row.sourceEnabled.setChecked(enabled);
            row.sourceEnabled.setText(label);
            row.sourceEnabled.setContentDescription(activity.getString(R.string.metadata_fields_source_label, activity.getString(fieldLabel(section.field)), label));
            row.sourceEnabled.setOnCheckedChangeListener((button, checked) -> section.toggle(origin, checked, button));
            row.moveUp.setEnabled(index > 0);
            row.moveDown.setEnabled(enabled && index < rule.order().size() - 1);
            row.moveUp.setContentDescription(activity.getString(R.string.metadata_fields_move_label, activity.getString(fieldLabel(section.field)), sourceName(origin), activity.getString(R.string.metadata_fields_up)));
            row.moveDown.setContentDescription(activity.getString(R.string.metadata_fields_move_label, activity.getString(fieldLabel(section.field)), sourceName(origin), activity.getString(R.string.metadata_fields_down)));
            row.moveUp.setOnClickListener(v -> moveBy(origin, -1, v));
            row.moveDown.setOnClickListener(v -> moveBy(origin, 1, v));
            row.dragHandle.setVisibility(Util.isMobile() ? View.VISIBLE : View.GONE);
            row.dragHandle.setAlpha(enabled ? 1f : 0.38f);
            row.dragHandle.setContentDescription(activity.getString(R.string.metadata_fields_drag_label, sourceName(origin), activity.getString(fieldLabel(section.field))));
            row.dragHandle.setOnTouchListener((v, event) -> {
                if (event.getActionMasked() != MotionEvent.ACTION_DOWN || !enabled || section.touchHelper == null) return false;
                section.views.sources.getParent().requestDisallowInterceptTouchEvent(true);
                section.touchHelper.startDrag(holder);
                return true;
            });
        }
        private void moveBy(Origin origin, int delta, View focused) {
            List<Origin> order = section.rule().order();
            int index = order.indexOf(origin), target = index + delta;
            if (index >= 0 && target >= 0 && target < order.size()) section.move(origin, order.get(target), focused);
        }
    }

    private static final class SourceHolder extends RecyclerView.ViewHolder {
        final AdapterMetadataFieldSourceBinding views;
        final Field field;
        Origin origin;
        SourceHolder(AdapterMetadataFieldSourceBinding views, Field field) {
            super(views.getRoot());
            this.views = views;
            this.field = field;
            views.sourceEnabled.setId(View.generateViewId());
            views.moveUp.setId(View.generateViewId());
            views.moveDown.setId(View.generateViewId());
        }
    }

    private List<View[]> focusRows() {
        List<View[]> rows = new ArrayList<>();
        for (Section section : sections.values()) {
            if (MetadataFieldRules.supportsAggregate(section.field)) {
                rows.add(new View[]{section.views.priority});
                rows.add(new View[]{section.views.aggregate});
            }
            for (int i = 0; i < section.adapter.getItemCount(); i++) {
                var holder = section.views.sources.findViewHolderForAdapterPosition(i);
                if (holder instanceof SourceHolder row) rows.add(new View[]{row.views.sourceEnabled, row.views.moveUp, row.views.moveDown});
            }
        }
        return rows;
    }

    private View focusTarget(View[] row, int column) {
        View target = row[Math.min(column, row.length - 1)];
        return target.isEnabled() ? target : row[0];
    }

    private void linkFocus() {
        List<View[]> rows = focusRows();
        for (int i = 0; i < rows.size(); i++) {
            View[] row = rows.get(i);
            for (int column = 0; column < row.length; column++) {
                View view = row[column];
                view.setNextFocusUpId(i == 0 ? view.getId() : focusTarget(rows.get(i - 1), column).getId());
                view.setNextFocusDownId(i == rows.size() - 1 ? R.id.reset : focusTarget(rows.get(i + 1), column).getId());
                int left = column - 1, right = column + 1;
                while (left >= 0 && !row[left].isEnabled()) left--;
                while (right < row.length && !row[right].isEnabled()) right++;
                view.setNextFocusLeftId(left >= 0 ? row[left].getId() : view.getId());
                view.setNextFocusRightId(right < row.length ? row[right].getId() : view.getId());
            }
        }
        if (!rows.isEmpty()) {
            int last = rows.get(rows.size() - 1)[0].getId();
            binding.reset.setNextFocusUpId(last);
            binding.cancel.setNextFocusUpId(last);
        }
        binding.reset.setNextFocusDownId(R.id.reset);
        binding.cancel.setNextFocusDownId(R.id.cancel);
    }

    private void configureWindow(AlertDialog value, int maxHeight) {
        if (!value.isShowing()) return;
        Rect visible = new Rect();
        activity.getWindow().getDecorView().getWindowVisibleDisplayFrame(visible);
        var metrics = activity.getResources().getDisplayMetrics();
        int width = Math.max(1, Math.min((visible.width() > 0 ? visible.width() : metrics.widthPixels) - dp(32), dp(760)));
        int height = Math.max(1, Math.min((visible.height() > 0 ? visible.height() : metrics.heightPixels) - dp(32), dp(maxHeight)));
        Window window = value.getWindow();
        if (window == null) return;
        if ((window.getAttributes().flags & WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM) != 0)
            window.clearFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
        if (window.getAttributes().softInputMode != WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        if (window.getAttributes().width != width || window.getAttributes().height != height) window.setLayout(width, height);
    }

    private int dp(int value) { return Math.round(value * activity.getResources().getDisplayMetrics().density); }
    private String sourceName(Origin origin) {
        return activity.getString(switch (origin) {
            case TMDB -> R.string.metadata_match_source_tmdb;
            case DOUBAN -> R.string.metadata_match_source_douban;
            case BANGUMI -> R.string.metadata_match_source_bangumi;
            case IMDB -> R.string.metadata_rating_imdb;
            case SOURCE -> R.string.metadata_fields_source;
        });
    }
    private int fieldLabel(Field value) {
        return switch (value) {
            case TITLE -> R.string.metadata_fields_title_field;
            case OVERVIEW -> R.string.metadata_fields_overview;
            case POSTER -> R.string.metadata_fields_poster;
            case BACKDROP -> R.string.metadata_fields_backdrop;
            case YEAR -> R.string.metadata_fields_year;
            case GENRE -> R.string.metadata_fields_genre;
            case REGION -> R.string.metadata_fields_region;
            case ACTORS -> R.string.metadata_fields_actors;
            case DIRECTORS -> R.string.metadata_fields_directors;
            case RATING -> R.string.metadata_fields_rating;
            case PHOTOS -> R.string.metadata_fields_photos;
            case COMMENTS -> R.string.metadata_comments_title;
            case PEOPLE -> R.string.metadata_people_field;
        };
    }
}
