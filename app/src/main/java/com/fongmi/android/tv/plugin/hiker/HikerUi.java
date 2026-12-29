package com.fongmi.android.tv.plugin.hiker;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.theme.WebHtvAlertDialogBuilder;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.QRCode;
import com.github.catvod.crawler.SpiderDebug;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.fongmi.hiker.compat.HikerHost;
import com.fongmi.hiker.service.parser.JSEngine;

/**
 * 海阔规则要的界面能力（main 源集，电视端/手机端共用）。
 *
 * <p>手册里这些接口都是「规则执行过程中弹个东西」：确认框、下拉选择、二维码、扫码，
 * 以及动作链接（{@code toast://}、{@code copy://}、{@code share://}、{@code refreshPage} …）。
 * 这里全部落到宿主已有的界面组件上——对话框统一用 {@link WebHtvAlertDialogBuilder}，
 * 二维码用 {@link QRCode}，扫码用两端都有的 {@code ScanActivity}，日志走宿主调试日志。
 */
public final class HikerUi implements HikerHost.UiBridge {

    private static final String TAG = "hiker";

    public static void install() {
        HikerHost.setUiBridge(new HikerUi());
        // 文件类 API（createQRCodeToFile / shareDirectory / getEpub*）要位图、系统分享、epub 解包，
        // 只能在 app 侧实现，跟界面桥一起注册。
        HikerHost.setFileBridge(new HikerFileBridge());
    }

    private static Activity activity() {
        Activity activity = App.activity();
        if (activity == null) activity = App.anyActivity();
        return activity;
    }

    /* ---------------- 确认框 ---------------- */

    @Override
    public void confirm(String json) {
        JsonObject object = parse(json);
        if (object == null) {
            SpiderDebug.log(TAG, "confirm 参数不是 json，已忽略：%s", safe(json));
            return;
        }
        String title = stringOf(object, "title");
        String content = stringOf(object, "content");
        String confirmJs = stringOf(object, "confirm");
        String cancelJs = stringOf(object, "cancel");
        App.post(() -> {
            Activity activity = activity();
            if (activity == null || activity.isFinishing()) {
                SpiderDebug.log(TAG, "confirm 没有可用界面，已忽略 title=%s", title);
                return;
            }
            new WebHtvAlertDialogBuilder(activity)
                    .setTitle(TextUtils.isEmpty(title) ? "提示" : title)
                    .setMessage(content)
                    .setPositiveButton(android.R.string.ok, (d, w) -> run(confirmJs))
                    .setNegativeButton(android.R.string.cancel, (d, w) -> run(cancelJs))
                    .show();
        });
    }

    /* ---------------- 下拉选择 ---------------- */

    @Override
    public void selectOptions(String json) {
        JsonObject object = parse(json);
        if (object == null) {
            SpiderDebug.log(TAG, "showSelectOptions 参数不是 json，已忽略：%s", safe(json));
            return;
        }
        String title = stringOf(object, "title");
        String js = stringOf(object, "js");
        JsonArray options = object.has("options") && object.get("options").isJsonArray()
                ? object.getAsJsonArray("options") : new JsonArray();
        String[] items = new String[options.size()];
        for (int i = 0; i < options.size(); i++) {
            JsonElement element = options.get(i);
            items[i] = element == null || element.isJsonNull() ? "" : element.getAsString();
        }
        if (items.length == 0) {
            SpiderDebug.log(TAG, "showSelectOptions 没有选项，已忽略 title=%s", title);
            return;
        }
        App.post(() -> {
            Activity activity = activity();
            if (activity == null || activity.isFinishing()) {
                SpiderDebug.log(TAG, "showSelectOptions 没有可用界面，已忽略 title=%s", title);
                return;
            }
            new WebHtvAlertDialogBuilder(activity)
                    .setTitle(TextUtils.isEmpty(title) ? "请选择" : title)
                    .setItems(items, (d, which) -> JSEngine.getInstance().runCallbackJs(js, items[which]))
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
        });
    }

    /* ---------------- 二维码 ---------------- */

    @Override
    public void qrCode(String text, boolean showInput) {
        App.post(() -> {
            Activity activity = activity();
            if (activity == null || activity.isFinishing()) {
                SpiderDebug.log(TAG, "createQRCode 没有可用界面，已忽略");
                return;
            }
            View view = LayoutInflater.from(activity).inflate(R.layout.dialog_hiker_qrcode, null, false);
            ImageView image = view.findViewById(R.id.hiker_qr_image);
            EditText input = view.findViewById(R.id.hiker_qr_input);
            // 手册：第二个参数为 true 时展示输入框，允许修改文本后再生成；false 直接生成展示
            input.setVisibility(showInput ? View.VISIBLE : View.GONE);
            if (!TextUtils.isEmpty(text)) input.setText(text);
            renderQr(text, image);
            androidx.appcompat.app.AlertDialog dialog = new WebHtvAlertDialogBuilder(activity)
                    .setTitle("二维码")
                    .setView(view)
                    .setPositiveButton(showInput ? "生成" : activity.getString(android.R.string.ok), null)
                    .setNegativeButton(android.R.string.cancel, null)
                    .create();
            dialog.show();
            if (showInput) {
                dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                    String value = input.getText() == null ? "" : input.getText().toString().trim();
                    if (TextUtils.isEmpty(value)) {
                        Notify.show("请输入内容");
                        return;
                    }
                    renderQr(value, image);
                });
            }
        });
    }

    private static void renderQr(String text, ImageView image) {
        if (TextUtils.isEmpty(text)) {
            image.setImageDrawable(null);
            return;
        }
        try {
            Bitmap bitmap = QRCode.getLightBitmap(text, 480, 1);
            image.setImageBitmap(bitmap);
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "生成二维码失败：%s", e.toString());
        }
    }

    /* ---------------- 扫码 ---------------- */

    @Override
    public void scanPage() {
        App.post(() -> {
            Activity activity = activity();
            if (activity == null || activity.isFinishing()) {
                SpiderDebug.log(TAG, "startQRScanPage 没有可用界面，已忽略");
                return;
            }
            HikerScan.start(activity);
        });
    }

    /* ---------------- 动作链接 ---------------- */

    @Override
    public boolean runAction(String url) {
        if (TextUtils.isEmpty(url)) return false;
        String value = url.trim();
        if (value.startsWith("toast://")) {
            String text = value.substring("toast://".length());
            App.post(() -> Notify.show(text));
            return true;
        }
        if (value.startsWith("copy://")) {
            String text = value.substring("copy://".length());
            copy(text);
            return true;
        }
        if (value.startsWith("share://")) {
            String text = value.substring("share://".length());
            share(text);
            return true;
        }
        if (value.startsWith("refreshPage") || value.startsWith("refreshX5WebView")) {
            // 页面刷新由宿主列表自己的刷新按钮负责，规则这次调用只做记录
            SpiderDebug.log(TAG, "动作 %s：当前列表由宿主刷新，已记录", value);
            return true;
        }
        if (value.startsWith("javascript:")) {
            SpiderDebug.log(TAG, "javascript: 动作需要网页上下文，已记录：%s", safe(value));
            return false;
        }
        SpiderDebug.log(TAG, "未识别的动作链接：%s", safe(value));
        return false;
    }

    private static void copy(String text) {
        Context context = App.get();
        ClipboardManager manager = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        if (manager == null) return;
        manager.setPrimaryClip(ClipData.newPlainText("hiker", text));
        App.post(() -> Notify.show("已复制"));
    }

    private static void share(String text) {
        App.post(() -> {
            Activity activity = activity();
            if (activity == null) return;
            Intent intent = new Intent(Intent.ACTION_SEND);
            intent.setType("text/plain");
            intent.putExtra(Intent.EXTRA_TEXT, text);
            try {
                activity.startActivity(Intent.createChooser(intent, "分享"));
            } catch (Throwable e) {
                SpiderDebug.log(TAG, "分享失败：%s", e.toString());
            }
        });
    }

    private void run(String js) {
        if (TextUtils.isEmpty(js)) return;
        JSEngine.getInstance().runCallbackJs(js, null);
    }

    private static JsonObject parse(String json) {
        if (TextUtils.isEmpty(json)) return null;
        try {
            JsonElement element = JsonParser.parseString(json);
            return element != null && element.isJsonObject() ? element.getAsJsonObject() : null;
        } catch (Throwable e) {
            return null;
        }
    }

    private static String stringOf(JsonObject object, String key) {
        JsonElement element = object.get(key);
        return element == null || element.isJsonNull() ? "" : element.getAsString();
    }

    private static String safe(String value) {
        if (value == null) return "";
        return value.length() <= 160 ? value : value.substring(0, 160) + "…";
    }
}
