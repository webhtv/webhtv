package com.fongmi.android.tv.ui.activity;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.ActivityReplaceRuleBinding;
import com.fongmi.android.tv.reader.source.LegadoReplaceRuleStore;
import com.fongmi.android.tv.ui.base.BaseActivity;
import com.fongmi.android.tv.ui.novel.ReaderToast;
import com.fongmi.android.tv.theme.WebHtvAlertDialogBuilder;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.legado.app.data.entities.ReplaceRule;

/** 替换净化规则管理：增删改、启停、Legado 备份导入、导出。 */
public class ReplaceRuleActivity extends BaseActivity {

    private static final int REQUEST_PICK_RULE = 3001;
    private static final int REQUEST_EXPORT_RULE = 3002;
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();

    private ActivityReplaceRuleBinding mBinding;

    @Override
    protected ViewBinding getBinding() {
        return mBinding = ActivityReplaceRuleBinding.inflate(getLayoutInflater());
    }

    @Override
    protected void initView(Bundle savedInstanceState) {
        mBinding.back.setOnClickListener(v -> finish());
        mBinding.addRule.setOnClickListener(v -> edit(null));
        mBinding.importRule.setOnClickListener(v -> startActivityForResult(new Intent(this, FileActivity.class), REQUEST_PICK_RULE));
        mBinding.exportRule.setOnClickListener(v -> export());
        refresh();
    }

    private void refresh() {
        List<ReplaceRule> rules = LegadoReplaceRuleStore.get().all();
        mBinding.list.removeAllViews();
        mBinding.empty.setVisibility(rules.isEmpty() ? View.VISIBLE : View.GONE);
        for (ReplaceRule rule : rules) mBinding.list.addView(row(rule));
    }

    private View row(ReplaceRule rule) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(6), 0, dp(6));

        TextView name = new TextView(this);
        name.setText(TextUtils.isEmpty(rule.getName()) ? rule.getPattern() : rule.getName());
        name.setTextColor(getColor(R.color.following_text_primary));
        name.setTextSize(16);
        name.setTypeface(null, android.graphics.Typeface.BOLD);
        box.addView(name);

        TextView desc = new TextView(this);
        desc.setText(scopeText(rule) + "\n" + (rule.isRegex() ? "正则" : "普通文本") + "：" + rule.getPattern()
                + " → " + rule.getReplacement());
        desc.setTextColor(getColor(R.color.following_text_secondary));
        desc.setTextSize(12);
        desc.setPadding(0, dp(4), 0, dp(4));
        box.addView(desc);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        Switch enabled = new Switch(this);
        enabled.setText(R.string.replace_rule_enabled);
        enabled.setChecked(rule.isEnabled());
        enabled.setOnCheckedChangeListener((button, checked) -> {
            rule.setEnabled(checked);
            LegadoReplaceRuleStore.get().update(rule);
        });
        actions.addView(enabled, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        TextView edit = button(R.string.replace_rule_edit);
        edit.setOnClickListener(v -> edit(rule));
        actions.addView(edit);

        TextView delete = button(R.string.replace_rule_delete);
        delete.setOnClickListener(v -> confirmDelete(rule, box));
        actions.addView(delete);
        box.addView(actions);
        return box;
    }

    private TextView button(int text) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextColor(getColor(R.color.following_text_primary));
        view.setTextSize(14);
        view.setGravity(android.view.Gravity.CENTER);
        view.setPadding(dp(14), dp(8), dp(14), dp(8));
        view.setBackgroundResource(R.drawable.selector_reader_focus);
        view.setClickable(true);
        view.setFocusable(true);
        return view;
    }

    private String scopeText(ReplaceRule rule) {
        StringBuilder sb = new StringBuilder();
        sb.append(rule.getScopeTitle() ? "标题" : "");
        if (rule.getScopeContent()) sb.append(sb.length() == 0 ? "" : "+").append("正文");
        if (sb.length() == 0) sb.append("未启用范围");
        if (!TextUtils.isEmpty(rule.getScope())) sb.append("  范围:").append(rule.getScope());
        if (!TextUtils.isEmpty(rule.getExcludeScope())) sb.append("  排除:").append(rule.getExcludeScope());
        return sb.toString();
    }

    private void edit(ReplaceRule source) {
        ReplaceRule rule = source == null ? new ReplaceRule() : copy(source);
        ScrollView scroll = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(12), dp(20), dp(8));
        scroll.addView(box);

        EditText name = field(box, "名称", rule.getName(), false);
        EditText pattern = field(box, "替换内容 / 正则", rule.getPattern(), true);
        EditText replacement = field(box, "替换为", rule.getReplacement(), true);
        EditText scope = field(box, "生效范围（书名/源名正则，空=全部）", rule.getScope(), false);
        EditText exclude = field(box, "排除范围（正则，空=不排除）", rule.getExcludeScope(), false);
        CheckBox title = check(box, "作用于标题", rule.getScopeTitle());
        CheckBox content = check(box, "作用于正文", rule.getScopeContent());
        CheckBox regex = check(box, "正则表达式", rule.isRegex());

        new WebHtvAlertDialogBuilder(this)
                .setTitle(source == null ? R.string.replace_rule_add : R.string.replace_rule_edit)
                .setView(scroll)
                .setNegativeButton(R.string.dialog_cancel, null)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    String patternValue = pattern.getText().toString();
                    if (TextUtils.isEmpty(patternValue)) {
                        ReaderToast.show(this, "替换内容不能为空");
                        return;
                    }
                    rule.setName(name.getText().toString());
                    rule.setPattern(patternValue);
                    rule.setReplacement(replacement.getText().toString());
                    rule.setScope(scope.getText().toString());
                    rule.setExcludeScope(exclude.getText().toString());
                    rule.setScopeTitle(title.isChecked());
                    rule.setScopeContent(content.isChecked());
                    rule.setRegex(regex.isChecked());
                    LegadoReplaceRuleStore store = LegadoReplaceRuleStore.get();
                    if (source == null) store.add(rule); else store.update(rule);
                    refresh();
                })
                .show();
    }

    private EditText field(LinearLayout parent, String hint, String value, boolean multiline) {
        EditText edit = new EditText(this);
        edit.setHint(hint);
        edit.setText(value == null ? "" : value);
        edit.setTextSize(14);
        edit.setSingleLine(!multiline);
        if (multiline) {
            edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
            edit.setMinLines(2);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        parent.addView(edit, lp);
        return edit;
    }

    private CheckBox check(LinearLayout parent, String text, boolean checked) {
        CheckBox box = new CheckBox(this);
        box.setText(text);
        box.setChecked(checked);
        box.setTextSize(14);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        parent.addView(box, lp);
        return box;
    }

    private ReplaceRule copy(ReplaceRule rule) {
        ReplaceRule out = new ReplaceRule();
        out.setId(rule.getId());
        out.setName(rule.getName());
        out.setGroup(rule.getGroup());
        out.setPattern(rule.getPattern());
        out.setReplacement(rule.getReplacement());
        out.setScope(rule.getScope());
        out.setScopeTitle(rule.getScopeTitle());
        out.setScopeContent(rule.getScopeContent());
        out.setExcludeScope(rule.getExcludeScope());
        out.setEnabled(rule.isEnabled());
        out.setRegex(rule.isRegex());
        out.setTimeoutMillisecond(rule.getTimeoutMillisecond());
        out.setOrder(rule.getOrder());
        return out;
    }

    private void confirmDelete(ReplaceRule rule, View row) {
        new WebHtvAlertDialogBuilder(this)
                .setTitle(R.string.replace_rule_delete)
                .setMessage(rule.getName())
                .setNegativeButton(R.string.dialog_cancel, null)
                .setPositiveButton(R.string.replace_rule_delete, (dialog, which) -> {
                    LegadoReplaceRuleStore.get().remove(rule);
                    refresh();
                })
                .show();
    }

    private void export() {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/json");
        intent.putExtra(Intent.EXTRA_TITLE, "replaceRule.json");
        startActivityForResult(intent, REQUEST_EXPORT_RULE);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != Activity.RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (requestCode == REQUEST_PICK_RULE) {
            if (uri == null || uri.getPath() == null) return;
            importRule(uri.getPath());
        } else if (requestCode == REQUEST_EXPORT_RULE) {
            if (uri == null) return;
            IO.execute(() -> {
                try {
                    LegadoReplaceRuleStore.get().exportTo(uri, getContentResolver());
                    runOnUiThread(() -> ReaderToast.show(this, "已导出 replaceRule.json"));
                } catch (Throwable e) {
                    runOnUiThread(() -> ReaderToast.show(this, "导出失败：" + e.getMessage()));
                }
            });
        }
    }

    private void importRule(String path) {
        IO.execute(() -> {
            try {
                int count = LegadoReplaceRuleStore.get().importFile(path);
                runOnUiThread(() -> {
                    ReaderToast.show(this, "已导入 " + count + " 条规则");
                    refresh();
                });
            } catch (Throwable e) {
                runOnUiThread(() -> ReaderToast.show(this, "导入失败：" + e.getMessage()));
            }
        });
    }

    private int dp(int value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
    }
}
