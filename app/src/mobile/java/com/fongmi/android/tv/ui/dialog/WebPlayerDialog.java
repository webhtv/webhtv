package com.fongmi.android.tv.ui.dialog;

import android.graphics.Color;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.text.InputType;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.FragmentActivity;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.server.webplayer.WebPlayerService;
import com.fongmi.android.tv.server.webplayer.WebPlayerState;
import com.fongmi.android.tv.server.webplayer.WebPlayerToken;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.Util;
import com.github.catvod.crawler.SpiderDebug;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

/**
 * 网播服务面板：开关服务、展示并复制带令牌的链接、重新生成令牌。
 * <p>
 * 开启后挂前台服务保活（状态栏有常驻通知）；停止后 /webplayer 立刻拒绝访问，
 * 但令牌保留，重新开启仍是同一个链接，除非用户手动「重新生成令牌」。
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
        private final TextView link;
        private final TextView hint;
        private final Button toggle;
        private AlertDialog dialog;

        Panel(FragmentActivity activity) {
            this.activity = activity;
            status = new TextView(activity);
            status.setTextSize(15);
            status.setTypeface(Typeface.DEFAULT_BOLD);
            link = new TextView(activity);
            link.setTextSize(13);
            link.setTextColor(Color.parseColor("#98A2B3"));
            link.setPadding(0, dp(10), 0, dp(10));
            link.setTextIsSelectable(true);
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
            root.addView(link);
            root.addView(hint, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            root.addView(buttonRow(), new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            root.addView(tokenRow(), new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

            dialog = new MaterialAlertDialogBuilder(activity)
                    .setTitle(R.string.web_player_title)
                    .setView(root)
                    .setNegativeButton(R.string.dialog_negative, null)
                    .create();
            dialog.show();
            refresh();
        }

        private View buttonRow() {
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1);
            params.topMargin = dp(6);
            toggle.setSingleLine(true);
            row.addView(toggle, params);
            Button copy = new Button(activity);
            copy.setAllCaps(false);
            copy.setText(R.string.web_player_copy);
            copy.setSingleLine(true);
            copy.setOnClickListener(v -> copy());
            row.addView(copy, params);
            Button regen = new Button(activity);
            regen.setAllCaps(false);
            regen.setText(R.string.web_player_regen);
            regen.setSingleLine(true);
            regen.setOnClickListener(v -> regenerate());
            row.addView(regen, params);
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

        private void editToken() {
            EditText input = new EditText(activity);
            input.setSingleLine(true);
            input.setInputType(InputType.TYPE_CLASS_TEXT);
            input.setHint(R.string.web_player_token_hint);
            input.setText(WebPlayerToken.get());
            new MaterialAlertDialogBuilder(activity)
                    .setTitle(R.string.web_player_token_custom)
                    .setView(input)
                    .setPositiveButton(R.string.dialog_positive, (d, w) -> {
                        String error = WebPlayerToken.set(input.getText() == null ? "" : input.getText().toString());
                        if (!TextUtils.isEmpty(error)) {
                            Notify.show(error);
                            return;
                        }
                        Notify.show(R.string.web_player_token_done);
                        refresh();
                        restartForToken();
                    })
                    .setNegativeButton(R.string.dialog_negative, null)
                    .show();
        }

        private void autoToken() {
            EditText input = new EditText(activity);
            input.setSingleLine(true);
            input.setInputType(InputType.TYPE_CLASS_NUMBER);
            input.setHint(R.string.web_player_token_length_hint);
            input.setText("16");
            new MaterialAlertDialogBuilder(activity)
                    .setTitle(R.string.web_player_token_auto)
                    .setView(input)
                    .setPositiveButton(R.string.dialog_positive, (d, w) -> {
                        int length;
                        try {
                            length = Integer.parseInt(input.getText().toString().trim());
                        } catch (Throwable e) {
                            Notify.show(R.string.web_player_token_length_error);
                            return;
                        }
                        String token = WebPlayerToken.generate(length);
                        if (TextUtils.isEmpty(token)) {
                            Notify.show(R.string.web_player_no_server);
                            return;
                        }
                        Notify.show(R.string.web_player_token_done);
                        refresh();
                        restartForToken();
                    })
                    .setNegativeButton(R.string.dialog_negative, null)
                    .show();
        }

        private void restartForToken() {
            // 通知里挂的是旧链接，开着服务时重启一次让状态栏和浏览器链接都换成新令牌。
            if (WebPlayerState.isEnabled()) WebPlayerService.start(activity);
        }

        /** 开关显示以「服务真的在跑」为准：进程被杀后偏好里还留着 true，不能据此显示"已开启"。 */
        private boolean isOn() {
            return WebPlayerState.isEnabled() && WebPlayerService.isRunning();
        }

        private void refresh() {
            boolean enabled = isOn();
            String url = WebPlayerState.link();
            status.setText(enabled ? R.string.web_player_on : R.string.web_player_off);
            toggle.setText(enabled ? R.string.web_player_disable : R.string.web_player_enable);
            if (TextUtils.isEmpty(url)) {
                link.setText(R.string.web_player_no_server);
                hint.setText(R.string.web_player_keep_hint);
                return;
            }
            link.setText(url);
            hint.setText(enabled ? R.string.web_player_keep_hint : R.string.web_player_off_hint);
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

        private void copy() {
            try {
                String url = WebPlayerState.link();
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

        private void regenerate() {
            try {
                String token = WebPlayerToken.regenerate();
                if (TextUtils.isEmpty(token)) {
                    Notify.show(R.string.web_player_no_server);
                    return;
                }
                Notify.show(R.string.web_player_regen_done);
                refresh();
                restartForToken();
            } catch (Throwable e) {
                SpiderDebug.log(TAG, "regenerate failed: %s", e.getMessage());
                Notify.show(R.string.web_player_no_server);
            }
        }

        private int dp(int value) {
            return (int) (value * activity.getResources().getDisplayMetrics().density + 0.5f);
        }
    }
}
