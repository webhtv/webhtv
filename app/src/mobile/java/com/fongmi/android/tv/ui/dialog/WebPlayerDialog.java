package com.fongmi.android.tv.ui.dialog;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.text.InputType;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.FragmentActivity;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.server.webplayer.WebPlayerService;
import com.fongmi.android.tv.server.webplayer.WebPlayerSettings;
import com.fongmi.android.tv.server.webplayer.WebPlayerState;
import com.fongmi.android.tv.server.webplayer.WebPlayerToken;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.Util;
import com.github.catvod.crawler.SpiderDebug;
import com.google.android.material.checkbox.MaterialCheckBox;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;

/**
 * 网播服务面板：开关服务、展示并复制多个令牌链接、手动追加或自动生成令牌。
 * <p>
 * 开启后挂前台服务保活（状态栏有常驻通知）；停止后 /webplayer 立刻拒绝访问，
 * 但令牌保留，重新开启仍是原来那些链接。多个令牌同时有效，可各自删除；
 * 删除只让对应链接失效，最后一个令牌不允许删除。
 * <p>
 * 兜底：端口/地址没就绪时不显示坏链接；任何一步失败都只提示，不抛到界面线程。
 */
public final class WebPlayerDialog {

    private static final String TAG = "webplayer";

    private WebPlayerDialog() {
    }

    public static void show(FragmentActivity activity) {
        if (activity == null || activity.isFinishing()) return;
        try {
            new Panel(activity).show();
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "dialog failed: %s", e.getMessage());
            Notify.show(R.string.web_player_no_server);
        }
    }

    private static final class Panel {

        private final FragmentActivity activity;
        private final TextView status;
        private final LinearLayout links;
        private final TextView hint;
        private final Button toggle;
        private AlertDialog dialog;

        Panel(FragmentActivity activity) {
            this.activity = activity;
            status = new TextView(activity);
            status.setTextSize(15);
            status.setTypeface(Typeface.DEFAULT_BOLD);
            links = new LinearLayout(activity);
            links.setOrientation(LinearLayout.VERTICAL);
            hint = new TextView(activity);
            hint.setTextSize(12);
            hint.setTextColor(Color.parseColor("#98A2B3"));
            toggle = new Button(activity);
            toggle.setAllCaps(false);
            toggle.setOnClickListener(v -> toggleService());
        }

        void show() {
            LinearLayout root = new LinearLayout(activity);
            root.setOrientation(LinearLayout.VERTICAL);
            int pad = dp(20);
            root.setPadding(pad, dp(8), pad, 0);
            root.addView(status);
            root.addView(linkScroll());
            root.addView(hint, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            root.addView(tokenRow(), new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            root.addView(optionsRow(), new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            root.addView(serviceRow(), new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

            dialog = new MaterialAlertDialogBuilder(activity)
                    .setTitle(R.string.web_player_title)
                    .setView(root)
                    .setNegativeButton(R.string.dialog_negative, null)
                    .create();
            dialog.show();
            refresh();
        }

        private View linkScroll() {
            ScrollView scroll = new ScrollView(activity);
            scroll.setFillViewport(false);
            scroll.addView(links, new ScrollView.LayoutParams(
                    ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(210));
            params.topMargin = dp(6);
            scroll.setLayoutParams(params);
            return scroll;
        }

        private View serviceRow() {
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            params.topMargin = dp(12);
            toggle.setTextSize(16);
            toggle.setTypeface(Typeface.DEFAULT_BOLD);
            toggle.setSingleLine(true);
            row.addView(toggle, params);
            return row;
        }

        private View tokenRow() {
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1);
            params.topMargin = dp(2);
            Button custom = new Button(activity);
            custom.setAllCaps(false);
            custom.setText(R.string.web_player_token_custom);
            custom.setSingleLine(true);
            custom.setOnClickListener(v -> editToken());
            row.addView(custom, params);
            Button auto = new Button(activity);
            auto.setAllCaps(false);
            auto.setText(R.string.web_player_token_auto);
            auto.setSingleLine(true);
            auto.setOnClickListener(v -> autoToken());
            row.addView(auto, params);
            return row;
        }

        /**
         * 网播服务的两个展示开关：是否在网页端显示书架、网页端要屏蔽哪些站源。
         *
         * <p>两项都只作用于网播页面，存在独立偏好里，不动手机自己的来源屏蔽和书架数据。
         */
        private View optionsRow() {
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            params.topMargin = dp(10);

            LinearLayout books = new LinearLayout(activity);
            books.setOrientation(LinearLayout.HORIZONTAL);
            books.setGravity(Gravity.CENTER_VERTICAL);
            TextView label = new TextView(activity);
            label.setText(R.string.web_player_show_books);
            label.setTextSize(14);
            label.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            MaterialSwitch sw = new MaterialSwitch(activity);
            sw.setChecked(WebPlayerSettings.showsBooks());
            sw.setOnCheckedChangeListener((button, checked) -> WebPlayerSettings.setShowsBooks(checked));
            books.addView(label);
            books.addView(sw);

            Button block = new Button(activity);
            block.setAllCaps(false);
            block.setText(R.string.web_player_block_sites);
            block.setSingleLine(true);
            block.setOnClickListener(v -> openBlockSites());

            row.addView(books, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            row.addView(block, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            return row;
        }

        /** 网页端来源屏蔽：勾选＝网页端不显示该站源，手机端自己的来源屏蔽不受影响。 */
        private void openBlockSites() {
            java.util.List<com.fongmi.android.tv.bean.Site> sites = WebPlayerSettings.currentSites();
            if (sites.isEmpty()) {
                Notify.show(R.string.web_player_block_sites_empty);
                return;
            }
            float density = activity.getResources().getDisplayMetrics().density;
            int pad = Math.round(16 * density);
            LinearLayout box = new LinearLayout(activity);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(pad, Math.round(4 * density), pad, Math.round(4 * density));
            for (int i = 0; i < sites.size(); i++) {
                com.fongmi.android.tv.bean.Site site = sites.get(i);
                String name = TextUtils.isEmpty(site.getName()) ? site.getKey() : site.getName();
                MaterialCheckBox item = new MaterialCheckBox(activity);
                item.setText(name);
                item.setTextSize(15);
                item.setChecked(WebPlayerSettings.isSiteBlocked(site.getKey()));
                item.setPadding(0, Math.round(6 * density), 0, Math.round(6 * density));
                // 勾一下就直接落盘并生效：这个弹窗没有按钮，勾选本身就是保存动作。
                item.setOnCheckedChangeListener((button, checked) ->
                        WebPlayerSettings.setSiteBlocked(site.getKey(), checked));
                box.addView(item, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            }
            ScrollView scroll = new ScrollView(activity);
            scroll.addView(box);
            // 站点一多内容会把弹窗撑到屏幕外，列表自己滚，高度按屏幕比例封顶。
            int listHeight = Math.round(activity.getResources().getDisplayMetrics().heightPixels * 0.62f);
            scroll.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, listHeight));
            // 不挂确定/取消：勾选即时写入，点外部或返回键关掉即可。
            new MaterialAlertDialogBuilder(activity)
                    .setTitle(R.string.web_player_block_sites)
                    .setMessage(R.string.web_player_block_sites_hint)
                    .setView(scroll)
                    .show();
        }

        private void editToken() {
            EditText input = new EditText(activity);
            input.setSingleLine(true);
            input.setInputType(InputType.TYPE_CLASS_TEXT);
            input.setHint(R.string.web_player_token_hint);
            new MaterialAlertDialogBuilder(activity)
                    .setTitle(R.string.web_player_token_custom)
                    .setView(input)
                    .setPositiveButton(R.string.dialog_positive, (d, w) -> {
                        String error = WebPlayerToken.add(input.getText() == null ? "" : input.getText().toString());
                        if (!TextUtils.isEmpty(error)) {
                            Notify.show(error);
                            return;
                        }
                        Notify.show(R.string.web_player_token_added);
                        refresh();
                    })
                    .setNegativeButton(R.string.dialog_negative, null)
                    .show();
        }

        private void autoToken() {
            LinearLayout box = new LinearLayout(activity);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(dp(20), dp(8), dp(20), 0);

            TextView value = new TextView(activity);
            value.setTextSize(16);
            value.setTypeface(Typeface.DEFAULT_BOLD);
            value.setGravity(Gravity.CENTER_HORIZONTAL);
            value.setText(activity.getString(R.string.web_player_token_length_value, 6));
            box.addView(value);

            SeekBar bar = new SeekBar(activity);
            bar.setMax(58);
            bar.setProgress(0);
            bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    value.setText(activity.getString(R.string.web_player_token_length_value, 6 + progress));
                }

                @Override
                public void onStartTrackingTouch(SeekBar seekBar) {
                }

                @Override
                public void onStopTrackingTouch(SeekBar seekBar) {
                }
            });
            box.addView(bar, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

            LinearLayout range = new LinearLayout(activity);
            range.setOrientation(LinearLayout.HORIZONTAL);
            TextView min = new TextView(activity);
            min.setTextSize(12);
            min.setTextColor(Color.parseColor("#98A2B3"));
            min.setText("6");
            range.addView(min, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            TextView max = new TextView(activity);
            max.setTextSize(12);
            max.setTextColor(Color.parseColor("#98A2B3"));
            max.setGravity(Gravity.END);
            max.setText("64");
            range.addView(max, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            box.addView(range);

            new MaterialAlertDialogBuilder(activity)
                    .setTitle(R.string.web_player_token_auto)
                    .setView(box)
                    .setPositiveButton(R.string.dialog_positive, (d, w) -> {
                        // 滑块范围是 6–64：max=58 对应进度 0–58，长度 = 6 + progress。
                        int length = 6 + bar.getProgress();
                        String token = WebPlayerToken.generate(length);
                        if (TextUtils.isEmpty(token)) {
                            Notify.show(R.string.web_player_token_limit);
                            return;
                        }
                        Notify.show(R.string.web_player_token_added);
                        refresh();
                    })
                    .setNegativeButton(R.string.dialog_negative, null)
                    .show();
        }

        /** 开关显示以「服务真的在跑」为准：进程被杀后偏好里还留着 true，不能据此显示"已开启"。 */
        private boolean isOn() {
            return WebPlayerState.isEnabled() && WebPlayerService.isRunning();
        }

        private void refresh() {
            boolean enabled = isOn();
            java.util.List<String> urls = WebPlayerState.links();
            status.setText(enabled ? R.string.web_player_on : R.string.web_player_off);
            toggle.setText(enabled ? R.string.web_player_disable : R.string.web_player_enable);
            styleToggle(enabled);
            refreshLinks(urls);
            if (urls.isEmpty()) {
                hint.setText(R.string.web_player_no_server);
                return;
            }
            hint.setText(enabled ? R.string.web_player_multi_hint : R.string.web_player_off_hint);
        }

        private void styleToggle(boolean enabled) {
            int color = Color.parseColor(enabled ? "#D9534F" : "#3B82F6");
            toggle.setBackgroundTintList(ColorStateList.valueOf(color));
            toggle.setTextColor(Color.WHITE);
        }

        private void refreshLinks(java.util.List<String> urls) {
            links.removeAllViews();
            java.util.List<String> tokens = WebPlayerToken.list();
            if (urls.isEmpty()) {
                TextView empty = new TextView(activity);
                empty.setTextSize(13);
                empty.setTextColor(Color.parseColor("#98A2B3"));
                empty.setText(R.string.web_player_no_server);
                links.addView(empty);
                return;
            }
            for (int i = 0; i < urls.size(); i++) {
                String token = i < tokens.size() ? tokens.get(i) : "";
                links.addView(linkRow(i + 1, token, urls.get(i)));
            }
        }

        private View linkRow(int index, String token, String url) {
            LinearLayout block = new LinearLayout(activity);
            block.setOrientation(LinearLayout.VERTICAL);
            block.setPadding(0, dp(4), 0, dp(8));

            TextView label = new TextView(activity);
            label.setTextSize(12);
            label.setTextColor(Color.parseColor("#98A2B3"));
            label.setText(activity.getString(R.string.web_player_token_label, index));
            block.addView(label);

            TextView value = new TextView(activity);
            value.setTextSize(13);
            value.setTextColor(Color.parseColor("#98A2B3"));
            value.setTextIsSelectable(true);
            value.setText(url);
            block.addView(value);

            LinearLayout actions = new LinearLayout(activity);
            actions.setOrientation(LinearLayout.HORIZONTAL);
            actions.setGravity(Gravity.END);
            Button copy = new Button(activity);
            copy.setAllCaps(false);
            copy.setText(R.string.web_player_copy);
            copy.setSingleLine(true);
            copy.setOnClickListener(v -> copy(url));
            actions.addView(copy);
            Button delete = new Button(activity);
            delete.setAllCaps(false);
            delete.setText(R.string.web_player_token_delete);
            delete.setSingleLine(true);
            delete.setOnClickListener(v -> deleteToken(token));
            actions.addView(delete);
            block.addView(actions);
            return block;
        }

        private void deleteToken(String token) {
            if (TextUtils.isEmpty(token)) return;
            new MaterialAlertDialogBuilder(activity)
                    .setTitle(R.string.web_player_token_delete_title)
                    .setMessage(R.string.web_player_token_delete_message)
                    .setPositiveButton(R.string.dialog_positive, (d, w) -> {
                        String error = WebPlayerToken.remove(token);
                        if (!TextUtils.isEmpty(error)) {
                            Notify.show(error);
                            return;
                        }
                        Notify.show(R.string.web_player_token_delete_done);
                        // 删掉的可能是状态栏通知里那条链接，重新下发一次通知，避免通知里留着已失效的令牌。
                        if (WebPlayerService.isRunning()) WebPlayerService.start(activity);
                        refresh();
                    })
                    .setNegativeButton(R.string.dialog_negative, null)
                    .show();
        }

        private void toggleService() {
            try {
                if (isOn()) {
                    WebPlayerState.setEnabled(false);
                    WebPlayerService.stop(activity);
                } else {
                    WebPlayerState.setEnabled(true);
                    WebPlayerService.start(activity);
                }
            } catch (Throwable e) {
                SpiderDebug.log(TAG, "toggle failed: %s", e.getMessage());
            }
            refresh();
        }

        private void copy(String url) {
            try {
                if (TextUtils.isEmpty(url)) {
                    Notify.show(R.string.web_player_no_server);
                    return;
                }
                Util.copy(url);
                Notify.show(R.string.web_player_copy_done);
            } catch (Throwable e) {
                SpiderDebug.log(TAG, "copy failed: %s", e.getMessage());
                Notify.show(R.string.web_player_copy_failed);
            }
        }

        private int dp(int value) {
            return (int) (value * activity.getResources().getDisplayMetrics().density + 0.5f);
        }
    }
}
