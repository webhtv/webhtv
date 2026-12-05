package com.fongmi.android.tv.ui.dialog;

import android.graphics.Rect;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowManager;
import android.widget.TextView;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.FragmentActivity;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.DialogMetadataFieldRulesBinding;
import com.fongmi.android.tv.metadata.DetailMetadata.Source;
import com.fongmi.android.tv.metadata.MetadataFieldRules;
import com.fongmi.android.tv.metadata.MetadataFieldRules.Field;
import com.fongmi.android.tv.metadata.MetadataFieldRules.Mode;
import com.fongmi.android.tv.metadata.MetadataFieldRules.Origin;
import com.fongmi.android.tv.metadata.MetadataFieldRules.Rule;
import com.fongmi.android.tv.metadata.MetadataPreferences;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.theme.WebHtvAlertDialogBuilder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class MetadataFieldRulesDialog {
    private final FragmentActivity activity;
    private final DialogMetadataFieldRulesBinding binding;
    private final TextView[] sources;
    private AlertDialog dialog;
    private AlertDialog picker;
    private Field field = Field.TITLE;

    public static MetadataFieldRulesDialog show(FragmentActivity activity) {
        MetadataFieldRulesDialog editor = new MetadataFieldRulesDialog(activity);
        editor.show();
        return editor;
    }

    private MetadataFieldRulesDialog(FragmentActivity activity) {
        this.activity = activity;
        binding = DialogMetadataFieldRulesBinding.inflate(LayoutInflater.from(
                new ContextThemeWrapper(activity, R.style.Theme_WebHTV_Dialog)));
        sources = new TextView[]{binding.sourceTmdb, binding.sourceDouban, binding.sourceBangumi, binding.sourceLocal};
    }

    private void show() {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        dialog = builder().setView(binding.getRoot()).create();
        binding.fieldSelector.setOnClickListener(v -> chooseField());
        binding.ratingMode.setOnClickListener(v -> chooseMode());
        for (Origin origin : Origin.values()) sources[origin.ordinal()].setOnClickListener(v -> chooseSource(origin));
        binding.reset.setOnClickListener(v -> { MetadataPreferences.resetFieldRules(); refresh(binding.reset); });
        binding.cancel.setOnClickListener(v -> dismiss());
        display(dialog, 640);
        refresh(binding.fieldSelector);
    }

    public void dismiss() {
        if (picker != null) picker.dismiss();
        if (dialog != null) dialog.dismiss();
    }

    private WebHtvAlertDialogBuilder builder() {
        return new WebHtvAlertDialogBuilder(activity, R.style.Theme_WebHTV_Dialog);
    }

    private void chooseField() {
        Field[] fields = Field.values();
        String[] labels = new String[fields.length];
        for (int i = 0; i < fields.length; i++) labels[i] = activity.getString(fieldLabel(fields[i]));
        picker = builder().setTitle(R.string.metadata_fields_title)
                .setSingleChoiceItems(labels, field.ordinal(), (d, which) -> {
                    field = fields[which]; d.dismiss(); refresh(binding.fieldSelector);
                }).setNegativeButton(android.R.string.cancel, null).create();
        display(picker, 480);
    }

    private void chooseMode() {
        if (!MetadataFieldRules.supportsAggregate(field)) return;
        String[] labels = {activity.getString(R.string.metadata_fields_priority), activity.getString(R.string.metadata_fields_aggregate)};
        picker = builder().setTitle(fieldLabel(field))
                .setSingleChoiceItems(labels, rule().mode().ordinal(), (d, which) -> {
                    save(new Rule(Mode.values()[which], rule().order()), binding.ratingMode); d.dismiss();
                }).setNegativeButton(android.R.string.cancel, null).create();
        display(picker, 320);
    }

    private void chooseSource(Origin origin) {
        if (!MetadataFieldRules.supports(field, origin)) return;
        List<Origin> order = new ArrayList<>(rule().order());
        int index = order.indexOf(origin);
        List<Integer> actions = new ArrayList<>();
        if (index > 0) actions.add(R.string.metadata_fields_up);
        if (index >= 0 && index < order.size() - 1) actions.add(R.string.metadata_fields_down);
        actions.add(index >= 0 ? R.string.metadata_fields_disable : R.string.metadata_fields_enable);
        String[] labels = new String[actions.size()];
        for (int i = 0; i < actions.size(); i++) labels[i] = activity.getString(actions.get(i));
        picker = builder().setTitle(sourceName(origin)).setItems(labels, (d, which) -> {
            int action = actions.get(which);
            if (action == R.string.metadata_fields_up) Collections.swap(order, index, index - 1);
            else if (action == R.string.metadata_fields_down) Collections.swap(order, index, index + 1);
            else if (index >= 0) order.remove(origin);
            else order.add(origin);
            save(new Rule(rule().mode(), order), sources[origin.ordinal()]);
        }).setNegativeButton(android.R.string.cancel, null).create();
        display(picker, 360);
    }

    private Rule rule() { return MetadataPreferences.fieldRules().rule(field); }

    private void save(Rule value, View focused) {
        MetadataPreferences.setFieldRules(MetadataPreferences.fieldRules().withRule(field, value));
        refresh(focused);
    }

    private void refresh(View focused) {
        Rule rule = rule();
        binding.fieldSelector.setText(activity.getString(R.string.metadata_fields_field, activity.getString(fieldLabel(field))));
        binding.ratingMode.setVisibility(MetadataFieldRules.supportsAggregate(field) ? View.VISIBLE : View.GONE);
        binding.ratingMode.setText(activity.getString(field == Field.RATING
                ? R.string.metadata_fields_mode : R.string.metadata_fields_generic_mode, activity.getString(
                rule.mode() == Mode.PRIORITY ? R.string.metadata_fields_priority : R.string.metadata_fields_aggregate)));
        binding.offlineHint.setVisibility(MetadataPreferences.isEnabled() ? View.GONE : View.VISIBLE);
        List<Origin> displayed = new ArrayList<>(rule.order());
        for (Origin origin : Origin.values()) if (!displayed.contains(origin) && MetadataFieldRules.supports(field, origin)) displayed.add(origin);
        binding.sourceRows.removeAllViews();
        List<View> chain = new ArrayList<>();
        chain.add(binding.fieldSelector);
        if (MetadataFieldRules.supportsAggregate(field)) chain.add(binding.ratingMode);
        for (Origin origin : displayed) {
            TextView row = sources[origin.ordinal()];
            int index = rule.order().indexOf(origin);
            String text = index >= 0 ? activity.getString(R.string.metadata_fields_ordered, index + 1, sourceName(origin))
                    : activity.getString(R.string.metadata_fields_disabled, sourceName(origin));
            if (origin == Origin.IMDB) {
                if (!MetadataPreferences.isImdbEnabled()) text = activity.getString(R.string.metadata_fields_global_off, text);
            } else if (origin != Origin.SOURCE) {
                if (!MetadataPreferences.isSourceEnabled(Source.valueOf(origin.name()))) text = activity.getString(R.string.metadata_fields_global_off, text);
                else if (origin == Origin.TMDB && !Setting.isTmdbReady()) text = activity.getString(R.string.metadata_fields_unconfigured, text);
            }
            row.setText(text);
            binding.sourceRows.addView(row);
            chain.add(row);
        }
        for (int i = 0; i < chain.size(); i++) {
            View view = chain.get(i);
            view.setNextFocusUpId(chain.get(Math.max(0, i - 1)).getId());
            if (i == chain.size() - 1) view.setNextFocusDownId(R.id.reset);
            else view.setNextFocusDownId(chain.get(i + 1).getId());
        }
        int last = chain.get(chain.size() - 1).getId();
        binding.reset.setNextFocusUpId(last);
        binding.cancel.setNextFocusUpId(last);
        binding.reset.setNextFocusDownId(R.id.reset);
        binding.cancel.setNextFocusDownId(R.id.cancel);
        if (focused != null && focused.getVisibility() == View.VISIBLE) focused.requestFocus();
    }

    private void display(AlertDialog value, int maxHeight) {
        ViewTreeObserver.OnGlobalLayoutListener resize = () -> configureWindow(value, maxHeight);
        value.setOnDismissListener(d -> {
            activity.getWindow().getDecorView().getViewTreeObserver().removeOnGlobalLayoutListener(resize);
            if (value.getWindow() != null) value.getWindow().getDecorView().getViewTreeObserver().removeOnGlobalLayoutListener(resize);
            if (value == dialog && picker != null) picker.dismiss();
        });
        value.show();
        if (value == dialog) LightDialog.apply(value);
        if (value.getButton(AlertDialog.BUTTON_NEGATIVE) != null) {
            value.getButton(AlertDialog.BUTTON_NEGATIVE).setFocusable(true);
            value.getButton(AlertDialog.BUTTON_NEGATIVE).setFocusableInTouchMode(false);
        }
        if (value == dialog) {
            configureWindow(value, maxHeight);
            activity.getWindow().getDecorView().getViewTreeObserver().addOnGlobalLayoutListener(resize);
            if (value.getWindow() != null) value.getWindow().getDecorView().getViewTreeObserver().addOnGlobalLayoutListener(resize);
        }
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
        window.clearFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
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
