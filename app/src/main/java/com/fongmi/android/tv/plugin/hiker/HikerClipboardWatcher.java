package com.fongmi.android.tv.plugin.hiker;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.text.TextUtils;

import androidx.appcompat.app.AlertDialog;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.theme.WebHtvAlertDialogBuilder;
import com.fongmi.android.tv.ui.dialog.HikerImportDialog;
import com.fongmi.android.tv.utils.Notify;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.utils.Prefers;

import java.util.List;

/**
 * 照搬 hiker 的剪贴板自动识别：回到前台时看一眼剪贴板，发现是海阔小程序分享就弹窗问要不要导入。
 *
 * <p>规则和 hiker 一致的几条：同一条内容只问一次（记在 preferences 里），
 * 已经导入过且内容没变化的直接跳过，用户点取消也不再反复弹。
 */
public final class HikerClipboardWatcher {

    private static final String TAG = "hiker";
    private static final String KEY_HANDLED = "hiker_clip_handled";
    /** 等窗口拿到焦点再读剪贴板（Android 10+ 的读取前提）。 */
    private static final long CLIPBOARD_DELAY_MS = 600L;

    private static long lastCheckAt;
    private static boolean prompting;
    /** 取云剪贴板要联网，放单线程里做，别把 UI 线程卡住。 */
    private static final java.util.concurrent.ExecutorService CLOUD =
            java.util.concurrent.Executors.newSingleThreadExecutor();

    private HikerClipboardWatcher() {
    }

    /** 在 Activity 的 onResume 里调用；没有剪贴板权限/内容也会安全返回。 */
    public static void check(Activity activity) {
        if (activity == null || activity.isFinishing() || !Setting.isHikerSitesEnabled()) return;
        long now = System.currentTimeMillis();
        if (now - lastCheckAt < 800) return;
        lastCheckAt = now;
        // Android 10 起只允许「拥有窗口焦点」的应用读剪贴板，onResume 阶段读到的常常是空，
        // 所以等这一帧窗口真正拿到焦点后再读（海阔也是回到前台稍后才问）。
        android.view.View decor = activity.getWindow() == null ? null : activity.getWindow().getDecorView();
        if (decor == null) return;
        decor.postDelayed(() -> inspect(activity), CLIPBOARD_DELAY_MS);
    }

    private static void inspect(Activity activity) {
        if (prompting) return;
        try {
            if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
            if (!Setting.isHikerSitesEnabled()) return;
            String text = clipboard(activity);
            // 云剪贴板口令（云6oooole/xxxxxx/… 这类）：它本身不是规则文本，得先联网换回原文。
            // 但联网是"把这条口令发给第三方站点"，不能用户没同意就先发——所以先问一句，
            // 确认了才去取。这道判断必须放在 clipboardRuleTitle 之前，口令直接认会一律认不出。
            if (HikerCloudPaste.canParse(text)) {
                confirmCloud(activity, text);
                return;
            }
            prompt(activity, text);
        } catch (Throwable e) {
            prompting = false;
            SpiderDebug.log(TAG, "clipboard check failed: %s", e.getMessage());
        }
    }

    /**
     * 识别到云剪贴板口令：先问「要不要导入」，用户点导入才联网取内容。
     *
     * <p>口令本身不是规则，标题要取回来才知道，所以这一步的 mark 用口令本身算，
     * 避免同一口令反复弹窗；取回原文后不再二次确认，直接导入。
     */
    private static void confirmCloud(Activity activity, String code) {
        try {
            String service = HikerCloudPaste.serviceName(code);
            String mark = "cloud#" + code.trim().hashCode();
            SpiderDebug.log(TAG, "clipboard 云剪贴板口令 service=%s len=%d", service, code.length());
            if (mark.equals(Prefers.getString(KEY_HANDLED))) {
                SpiderDebug.log(TAG, "clipboard skip handled cloud service=%s", service);
                return;
            }
            prompting = true;
            AlertDialog dialog = new WebHtvAlertDialogBuilder(activity)
                    .setTitle(R.string.hiker_clipboard_title)
                    .setMessage(R.string.hiker_clipboard_cloud_message)
                    .setPositiveButton(R.string.hiker_clipboard_import, (d, w) -> resolveCloud(activity, code, mark))
                    .setNegativeButton(R.string.dialog_negative, (d, w) -> Prefers.put(KEY_HANDLED, mark))
                    .create();
            dialog.setOnDismissListener(d -> prompting = false);
            dialog.setOnCancelListener(d -> prompting = false);
            dialog.show();
        } catch (Throwable e) {
            prompting = false;
            SpiderDebug.log(TAG, "clipboard 云剪贴板询问失败: %s", e.getMessage());
        }
    }

    /** 用户确认后才走这里：联网换回原文（一条或多条），回到主线程直接导入（不再问第二次）。 */
    private static void resolveCloud(Activity activity, String code, String mark) {
        java.util.List<String> codes = HikerCloudPaste.codes(code);
        SpiderDebug.log(TAG, "clipboard 云剪贴板取内容 len=%d 口令数=%d", code.length(), codes.size());
        CLOUD.execute(() -> {
            // 批量分享时整段里有好几条口令：逐条取内容，再逐份导入；取不到的跳过。
            java.util.List<String> contents = HikerCloudPaste.fetchAll(code);
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                if (contents.isEmpty()) {
                    SpiderDebug.log(TAG, "clipboard 云剪贴板没有取到内容，口令可能已失效 service=%s", HikerCloudPaste.serviceName(code));
                    prompting = false;
                    Notify.show("导入失败：云剪贴板没有取到内容，口令可能已失效");
                    return;
                }
                try {
                    importNow(activity, contents, mark);
                } catch (Throwable e) {
                    prompting = false;
                    SpiderDebug.log(TAG, "clipboard 云剪贴板导入失败: %s", e.getMessage());
                    Notify.show("导入失败：" + (TextUtils.isEmpty(e.getMessage()) ? "规则内容无法识别" : e.getMessage()));
                }
            });
        });
    }

    private static void prompt(Activity activity, String text) {
        try {
            String title = HikerSiteStore.clipboardRuleTitle(text);
            int pasteCount = HikerSiteStore.pasteCount(text);
            SpiderDebug.log(TAG, "clipboard check len=%d title=%s 口令数=%d", text.length(), title, pasteCount);
            if (TextUtils.isEmpty(title)) return;
            String mark = title + "#" + text.trim().hashCode();
            if (mark.equals(Prefers.getString(KEY_HANDLED))) {
                SpiderDebug.log(TAG, "clipboard skip handled title=%s", title);
                return;
            }
            // 多段口令时 isImported 只看得到第一份，判「都导过了」会漏掉新加的那几份，所以只在单段时用它
            if (pasteCount <= 1 && HikerSiteStore.isImported(text)) {
                // 已经导入过、内容也没变，直接把这条记下，以后不再打扰
                Prefers.put(KEY_HANDLED, mark);
                SpiderDebug.log(TAG, "clipboard rule already imported title=%s", title);
                return;
            }
            prompting = true;
            // 一次贴了好几份分享口令时，提示里说清「共 N 个」，否则只报第一个名字会让人以为就导了一个
            String message = pasteCount > 1
                    ? String.format("检测到 %d 个小程序分享口令（第一个：%s），是否全部导入？", pasteCount, title)
                    : activity.getString(R.string.hiker_clipboard_message, title);
            AlertDialog dialog = new WebHtvAlertDialogBuilder(activity)
                    .setTitle(R.string.hiker_clipboard_title)
                    .setMessage(message)
                    .setPositiveButton(R.string.hiker_clipboard_import, (d, w) -> importNow(activity, text, mark))
                    .setNegativeButton(R.string.dialog_negative, (d, w) -> Prefers.put(KEY_HANDLED, mark))
                    .create();
            // 取消、点外部、被系统收回都要复位，否则一次异常会让整个进程再也不提示
            dialog.setOnDismissListener(d -> prompting = false);
            dialog.setOnCancelListener(d -> prompting = false);
            dialog.show();
            SpiderDebug.log(TAG, "clipboard prompt title=%s", title);
        } catch (Throwable e) {
            prompting = false;
            SpiderDebug.log(TAG, "clipboard check failed: %s", e.getMessage());
        }
    }

    private static void importNow(Activity activity, String text, String mark) {
        importNow(activity, java.util.Collections.singletonList(text), mark);
    }

    /**
     * 导入一份或多份规则内容。
     *
     * <p>云剪贴板批量分享时一次贴好几条口令，换回来的就是好几份规则：逐份导入后合并 id，
     * 提示里给的是「一共导进来多少个」，与单条导入同一个收尾（重建站点列表 → 问是否跳转）。
     */
    private static void importNow(Activity activity, java.util.List<String> contents, String mark) {
        try {
            java.util.List<String> ids = HikerSiteStore.importTexts(contents);
            // 只有真的导进来了才记 mark：导入失败（网络、口令不完整）下次还得再问一遍
            Prefers.put(KEY_HANDLED, mark);
            SpiderDebug.log(TAG, "clipboard import ok count=%d 份数=%d", ids.size(), contents.size());
            Notify.show(String.format(activity.getString(R.string.hiker_import_done), ids.size()));
            // 与设置里的导入入口同一个收尾：先重建站点列表，再问是否跳转，回答后才刷新首页
            HikerImportDialog.afterImport(activity, ids, null);
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "clipboard import failed: %s", e.getMessage());
            // 无论成功失败都要给出结果，失败时把原因写清楚
            String reason = TextUtils.isEmpty(e.getMessage()) ? "规则内容无法识别" : e.getMessage();
            Notify.show("导入失败：" + reason);
        }
    }

    private static String clipboard(Context context) {
        try {
            ClipboardManager manager = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
            if (manager == null || !manager.hasPrimaryClip()) return "";
            ClipData clip = manager.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) return "";
            CharSequence text = clip.getItemAt(0).coerceToText(context);
            return text == null ? "" : text.toString();
        } catch (Throwable e) {
            return "";
        }
    }
}
