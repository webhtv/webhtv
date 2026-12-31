package com.fongmi.android.tv.ui.dialog;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.text.TextUtils;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;


import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.event.ServerEvent;
import com.fongmi.android.tv.lab.LabFileBrowserDialog;
import com.fongmi.android.tv.plugin.hiker.HikerCloudPaste;
import com.fongmi.android.tv.plugin.hiker.HikerSiteStore;
import com.fongmi.android.tv.server.Server;
import com.fongmi.android.tv.theme.WebHtvAlertDialogBuilder;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.QRCode;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.Util;
import com.github.catvod.crawler.SpiderDebug;
import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;


import java.io.File;

/**
 * 海阔小程序导入入口（文件 / 明文口令 / 云剪贴板）。删除统一走站点管理对话框
 * （与文件源、iDuanJu 插件站点同一套删除入口，见 SiteDialog）。
 *
 * <p>三种导入最终都落到 {@link HikerSiteStore} 的同一套目录结构：
 * 文件（json/txt/zip 小程序包）、口令文本（rule://… 或 ￥home_rule￥…￥）、
 * 粘贴框（手打或扫码输入；剪贴板监听是自动的，不在这个菜单里）。
 * 弹窗统一用 {@link WebHtvAlertDialogBuilder}，跟随 app 主题。
 */
public final class HikerImportDialog {

    private static final String TAG = "hiker";
    private static final int ACT_FILE = 0;
    private static final int ACT_PASTE = 1;
    private static final int ACT_EXPORT = 4;
    private static final int ACT_FILES_MULTI = 5;
    private static final int ACT_DIR = 6;
    private static final int ACT_EXPORT_MULTI = 9;

    public interface Callback {
        /** 站点列表变了，页面跟着刷新摘要。 */
        void onChanged();

        /**
         * 用户确认「跳转到刚导入的站点」之后调用：当前页面自己回到点播首页。
         * 手机端是切回首页、电视端是结束增强功能页——{@code setHome} 只切源并刷新首页数据，
         * 不会替你翻页，设置页上确认跳转后仍停在设置页就是这个原因。
         * 不实现也行：自动识别剪贴板那条路径本来就在首页。
         */
        default void onJumped() {
        }
    }

    private HikerImportDialog() {
    }

    public static void show(Activity activity, Callback callback) {
        // 剪贴板导入不再单列：剪贴板监听是自动的（HikerClipboardWatcher 在首页自己识别云口令/分享口令）。
        // 扫码也不再单列：电视端原来的「扫码导入」走的是本机网页，实测无效；扫码输入现在放在粘贴框里。
        java.util.List<String> labels = new java.util.ArrayList<>();
        java.util.List<Integer> actions = new java.util.ArrayList<>();
        labels.add(activity.getString(R.string.hiker_import_file));
        actions.add(ACT_FILE);
        labels.add("批量导入文件（多选）");
        actions.add(ACT_FILES_MULTI);
        labels.add("批量导入目录");
        actions.add(ACT_DIR);
        labels.add(activity.getString(R.string.hiker_import_paste));
        actions.add(ACT_PASTE);
        labels.add("单个导出");
        actions.add(ACT_EXPORT);
        labels.add("多选导出（支持全选）");
        actions.add(ACT_EXPORT_MULTI);
        new WebHtvAlertDialogBuilder(activity)
                .setTitle(R.string.hiker_import_title)
                .setItems(labels.toArray(new String[0]), (dialog, which) -> {
                    if (which < 0 || which >= actions.size()) return;
                    switch (actions.get(which)) {
                        case ACT_FILE:
                            pickFile(activity, callback);
                            break;
                        case ACT_FILES_MULTI:
                            pickFilesMulti(activity, callback);
                            break;
                        case ACT_DIR:
                            pickDir(activity, callback);
                            break;
                        case ACT_PASTE:
                            pasteText(activity, callback);
                            break;
                        case ACT_EXPORT_MULTI:
                            exportMulti(activity);
                            break;
                        default:
                            exportMenu(activity);
                    }
                })
                .setNegativeButton(R.string.dialog_negative, null)
                .show();
    }

    private static void pickFile(Activity activity, Callback callback) {
        SpiderDebug.log(TAG, "import entry=file");
        new LabFileBrowserDialog(activity, false, path -> {
            SpiderDebug.log(TAG, "import file picked path=%s", path);
            if (TextUtils.isEmpty(path)) return;
            runImport(activity, false, "file", () -> HikerSiteStore.importFile(new File(path)), outcome -> {
                reportImport(activity, "file", outcome);
                if (outcome.error == null && !outcome.ids.isEmpty()) afterImport(activity, outcome.ids, callback);
            });
        }).show();
    }

    /** 多选文件：勾好后一次导入多个小程序包/分享文本，汇总提示总数。 */
    private static void pickFilesMulti(Activity activity, Callback callback) {
        SpiderDebug.log(TAG, "import entry=files-multi");
        LabFileBrowserDialog.multi(activity, paths -> importFiles(activity, paths, callback)).show();
    }

    private static void importFiles(Activity activity, java.util.List<String> paths, Callback callback) {
        SpiderDebug.log(TAG, "import files multi count=%d", paths == null ? 0 : paths.size());
        if (paths == null || paths.isEmpty()) return;
        // 批量：同名冲突时第一个弹框带「全部覆盖/全部跳过」，选完后这一批不再逐条问；
        // 单条失败或被跳过都只影响那一条，后面的文件继续导。
        runImport(activity, true, "files-multi", () -> {
            java.util.List<String> ids = new java.util.ArrayList<>();
            int failed = 0;
            String firstError = null;
            for (String path : paths) {
                try {
                    ids.addAll(HikerSiteStore.importFile(new File(path)));
                } catch (Throwable e) {
                    failed++;
                    if (firstError == null) firstError = e.getMessage();
                    SpiderDebug.log(TAG, "import files multi 第 %d/%d 个失败 path=%s msg=%s", failed, paths.size(), path, e.getMessage());
                }
            }
            SpiderDebug.log(TAG, "import files multi 文件=%d 失败=%d", paths.size(), failed);
            // 一份都没导进来才算失败：跳过的条数由 skipped() 带出去，不能当成解析失败
            if (ids.isEmpty() && failed > 0 && HikerSiteStore.skipped() == 0) {
                throw new IllegalArgumentException(TextUtils.isEmpty(firstError) ? "没有解析出任何规则" : firstError);
            }
            return ids;
        }, outcome -> {
            reportImport(activity, "files-multi", outcome);
            if (outcome.error == null && !outcome.ids.isEmpty()) afterImport(activity, outcome.ids, callback);
        });
    }

    /** 批量导入目录：目录里的 zip/txt/json 全部导一遍。 */
    private static void pickDir(Activity activity, Callback callback) {
        SpiderDebug.log(TAG, "import entry=dir");
        new LabFileBrowserDialog(activity, true, dir -> {
            SpiderDebug.log(TAG, "import dir picked path=%s", dir);
            if (TextUtils.isEmpty(dir)) return;
            runImport(activity, true, "dir", () -> HikerSiteStore.importDir(new File(dir)), outcome -> {
                reportImport(activity, "dir", outcome);
                if (outcome.error == null && !outcome.ids.isEmpty()) afterImport(activity, outcome.ids, callback);
            });
        }).show();
    }

    /**
     * 粘贴口令 / 规则文本：手打、粘贴、以及电视端扫码远程输入，最后都落在同一个输入框里。
     *
     * <p>电视端遥控器打不进一长串口令，所以照「网址站新增 / 多仓添加」那套现成模块的形状排：
     * 左边二维码（本机网页地址），右边是支持换行的输入框，右下角「取消 / 确定」。
     * 手机扫码打开本机网页、在网页里把整段口令或规则文本填好提交，{@link PasteReceiver}
     * 收到后就按行追加进右边这个输入框（可以连续提交多条），由用户点「确定」再走同一条导入链路。
     * 手机端自己有键盘也能粘贴，只给输入框，不显示二维码。
     */
    private static void pasteText(Activity activity, Callback callback) {
        SpiderDebug.log(TAG, "import entry=paste leanback=%b", Util.isLeanback());
        int pad = Math.round(16 * activity.getResources().getDisplayMetrics().density);
        EditText input = new EditText(activity);
        input.setText(clipboardText(activity));
        input.setHint(R.string.hiker_import_hint);
        input.setGravity(android.view.Gravity.TOP | android.view.Gravity.START);

        if (!Util.isLeanback()) {
            input.setMinLines(8);
            LinearLayout box = new LinearLayout(activity);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(pad, pad / 2, pad, 0);
            box.addView(input, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            showPasteDialog(activity, box, input, callback, null);
            return;
        }

        String address = Server.get().getAddress(4);
        SpiderDebug.log(TAG, "import paste 网页输入地址=%s", address);
        boolean hasWeb = !TextUtils.isEmpty(address) && !address.contains(":0") && !address.contains(":-1");

        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad / 2, pad, 0);
        if (hasWeb) {
            // 左二维码 + 右输入框（网址站新增对话框的同一套排布，尺寸取同一档）
            LinearLayout content = new LinearLayout(activity);
            content.setOrientation(LinearLayout.HORIZONTAL);

            int qrSize = ResUtil.dp2px(168);
            ImageView qr = new ImageView(activity);
            qr.setScaleType(ImageView.ScaleType.CENTER_CROP);
            Bitmap bitmap = QRCode.getLightBitmap(address, 200, 0);
            if (bitmap != null) qr.setImageBitmap(bitmap);
            content.addView(qr, new LinearLayout.LayoutParams(qrSize, qrSize));

            LinearLayout right = new LinearLayout(activity);
            right.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            rp.leftMargin = ResUtil.dp2px(12);
            right.setLayoutParams(rp);

            TextView info = new TextView(activity);
            info.setText(address);
            info.setTextSize(12);
            info.setSingleLine(true);
            right.addView(info, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

            TextView hint = new TextView(activity);
            hint.setText("手机扫码打开上面的地址，在网页里填入口令或规则文本（支持换行、可连续提交多条），填好在这里确认导入。");
            hint.setTextSize(13);
            hint.setLineSpacing(ResUtil.dp2px(3), 1f);
            LinearLayout.LayoutParams hintParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            hintParams.topMargin = ResUtil.dp2px(4);
            right.addView(hint, hintParams);

            input.setMinLines(4);
            LinearLayout.LayoutParams inputParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, ResUtil.dp2px(200));
            inputParams.topMargin = ResUtil.dp2px(8);
            right.addView(input, inputParams);

            content.addView(right);
            box.addView(content, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            showPasteDialog(activity, box, input, callback, new PasteReceiver(activity, input));
            return;
        }
        // 本机网页不可用（服务没起 / 地址异常）：只给输入框，别让二维码变成打不开的死码
        SpiderDebug.log(TAG, "import paste 服务地址不可用，只给输入框");
        input.setMinLines(6);
        box.addView(input, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        showPasteDialog(activity, box, input, callback, null);
    }

    /** 弹粘贴输入框；{@code receiver} 非空时随对话框生命周期注册/摘掉网页提交接收器。 */
    private static void showPasteDialog(Activity activity, android.view.View view, EditText input,
                                       Callback callback, PasteReceiver receiver) {
        // 不能把链式结果赋给子类变量：setTitle/setView 等返回的是父类 MaterialAlertDialogBuilder，
        // 只有 new 出来的这个实例才是 WebHtvAlertDialogBuilder（主题绑定在它覆盖的 create() 上）。
        WebHtvAlertDialogBuilder builder = new WebHtvAlertDialogBuilder(activity);
        builder.setTitle(R.string.hiker_import_paste)
                .setView(view)
                .setPositiveButton(R.string.dialog_positive,
                        (dialog, which) -> importText(activity, input.getText() == null ? "" : input.getText().toString(), callback))
                .setNegativeButton(R.string.dialog_negative, null);
        if (receiver != null) {
            EventBus.getDefault().register(receiver);
            builder.setOnDismissListener(dialog -> {
                if (EventBus.getDefault().isRegistered(receiver)) EventBus.getDefault().unregister(receiver);
            });
        }
        builder.show();
    }

    /**
     * 电视端网页提交回来的文本（{@code /action?do=setting}）：只填进右边输入框，不直接导入。
     *
     * <p>扫码输入和网址站新增用的是同一个现成模块，这里做的事就是把网页那边提交的整段文本
     * 按行追加到输入框——一次一页，可连续提交多条，最后由用户点「确定」统一导入。
     */
    private static final class PasteReceiver {
        private final java.lang.ref.WeakReference<Activity> activity;
        private final java.lang.ref.WeakReference<EditText> input;

        PasteReceiver(Activity activity, EditText input) {
            this.activity = new java.lang.ref.WeakReference<>(activity);
            this.input = new java.lang.ref.WeakReference<>(input);
        }

        @Subscribe(threadMode = ThreadMode.MAIN)
        public void onServerSetting(ServerEvent event) {
            if (event == null || event.type() != ServerEvent.Type.SETTING) return;
            String text = event.text() == null ? "" : event.text();
            Activity target = activity.get();
            EditText box = input.get();
            SpiderDebug.log(TAG, "import paste 收到网页文本 len=%d activity=%b", text.trim().length(), target != null);
            if (target == null || box == null || TextUtils.isEmpty(text.trim())) return;
            fillBox(target, box, text);
        }
    }

    /**
     * 网页提交的整段文本原样填进输入框：**内部换行必须保留**。
     *
     * <p>手机在网页上打的是一整段（一条多行规则 JSON、一串按行排列的口令），这里只剪掉首尾空白，
     * 中间的换行一个都不动——按行拆开再用某种分隔符拼回去才是把多行截断的那类做法。
     * 提交一次填一次（覆盖），要加内容就再在网页里编辑提交。
     */
    private static void fillBox(Activity activity, EditText input, String text) {
        if (activity == null || input == null || TextUtils.isEmpty(text)) return;
        if (activity.isFinishing() || activity.isDestroyed()) return;
        String content = text.replace("\r\n", "\n").replace('\r', '\n').trim();
        if (content.isEmpty()) return;
        int lines = 1;
        for (int i = 0; i < content.length(); i++) if (content.charAt(i) == '\n') lines++;
        input.setText(content);
        input.setSelection(content.length());
        SpiderDebug.log(TAG, "import paste 网页文本已填入 len=%d 行数=%d", content.length(), lines);
    }

    private static void importText(Activity activity, String text, Callback callback) {
        importText(activity, text, callback, 0);
    }

    /**
     * 云剪贴板口令（{@code 云6oooole/xxxxxx/…}）本身不是规则文本，先联网换回原文再走原流程。
     *
     * <p>取内容是网络请求，不能留在 UI 线程；{@code depth} 只用来挡住「口令里套口令」的环形内容。
     */
    private static void importText(Activity activity, String text, Callback callback, int depth) {
        if (HikerCloudPaste.canParse(text)) {
            if (depth >= 2) {
                SpiderDebug.log(TAG, "import text 云剪贴板套娃过深，放弃");
                Notify.show(R.string.hiker_import_failed);
                return;
            }
            SpiderDebug.log(TAG, "import text 云剪贴板口令 len=%d depth=%d 口令数=%d", text.length(), depth, HikerCloudPaste.codes(text).size());
            // 读取过程不弹提示，取不到内容也只记日志：用户点了导入就一路走到成功为止
            new Thread(() -> {
                // 批量分享时整段有几条口令：逐条取内容，再逐份导入（取不到的跳过）
                java.util.List<String> contents = HikerCloudPaste.fetchAll(text);
                activity.runOnUiThread(() -> {
                    if (contents.isEmpty()) {
                        SpiderDebug.log(TAG, "import text 云剪贴板没有取到内容，口令可能已失效");
                        Notify.show(activity.getString(R.string.hiker_import_failed) + "：云剪贴板没有取到内容，口令可能已失效");
                        return;
                    }
                    // 取回来的就是明文规则，直接批量导入（不再递归，避免口令套口令）
                    importContents(activity, contents, callback);
                });
            }, "hiker-cloud-import").start();
            return;
        }
        // 解析口令、写规则都在后台线程做：一是别卡住界面，二是「同名已存在」要弹框询问，
        // 询问要在后台线程等主线程的回答，留在 UI 线程调就会自己等自己。
        // 粘贴的是一串合集口令（一次带多份规则）时按批量处理，询问里才给得出「全部覆盖/全部跳过」。
        int pasteCount = HikerSiteStore.pasteCount(text);
        SpiderDebug.log(TAG, "import text pastes=%d", pasteCount);
        runImport(activity, pasteCount > 1, "text", () -> HikerSiteStore.importText(text), outcome -> {
            reportImport(activity, "text", outcome);
            if (outcome.error == null && !outcome.ids.isEmpty()) afterImport(activity, outcome.ids, callback);
        });
    }

    /** 多份规则内容一次导完：合并 id，提示总数，只做一次收尾（重建列表 + 问是否跳转）。 */
    private static void importContents(Activity activity, java.util.List<String> contents, Callback callback) {
        runImport(activity, true, "contents", () -> HikerSiteStore.importTexts(contents), outcome -> {
            reportImport(activity, "contents", outcome);
            if (outcome.error == null && !outcome.ids.isEmpty()) afterImport(activity, outcome.ids, callback);
        });
    }

    private static String clipboardText(Context context) {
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

    // ---------------------------------------------------------------- 导出

    /**
     * 导出已导入的小程序：先选一条规则，再选「复制分享口令 / 保存小程序包」。
     *
     * <p>口令是海阔自己的分享格式（{@code rule://…￥home_rule￥<规则 JSON>}），海阔本体
     * 粘进导入就能用，跨设备迁移也走它；小程序包是 zip（rule.json + 插件 js），
     * 规则引用 {@code hiker://files/xxx.js} 时只有包才搬得动。
     */
    private static void exportMenu(Activity activity) {
        java.util.List<String[]> rules = HikerSiteStore.list();
        if (rules.isEmpty()) {
            Notify.show(R.string.hiker_import_none);
            return;
        }
        String[] titles = new String[rules.size()];
        for (int i = 0; i < rules.size(); i++) titles[i] = rules.get(i)[1];
        SpiderDebug.log(TAG, "export menu count=%d", titles.length);
        new WebHtvAlertDialogBuilder(activity)
                .setTitle(R.string.hiker_export_title)
                .setItems(titles, (dialog, which) -> {
                    if (which < 0 || which >= rules.size()) return;
                    showExportActions(activity, rules.get(which)[0], titles[which]);
                })
                .setNegativeButton(R.string.dialog_negative, null)
                .show();
    }

    private static void showExportActions(Activity activity, String id, String title) {
        // 剪贴板只放云口令（短）：本地口令是 home_rule_v2 + 整份规则 base64，
        // 单条青花瓷就 80 万字符，setPrimaryClip 必抛 TransactionTooLargeException（实测 2.8MB 被拒）。
        // 长口令改用「导出到文件」，云服务在点下去之后再选。
        String[] actions = {
                "复制云口令到剪贴板（短）",
                "导出云口令到文件（短）",
                "导出本地口令到文件（长）",
                "保存小程序包（zip）"
        };
        new WebHtvAlertDialogBuilder(activity)
                .setTitle(title)
                .setItems(actions, (dialog, which) -> {
                    if (which == 0) askCloudService(activity, title, service -> uploadCloud(activity, id, title, service));
                    else if (which == 1) askCloudService(activity, title, service -> saveCloudText(activity, id, title, service));
                    else if (which == 2) saveShareFile(activity, id, title);
                    else savePackage(activity, id, title);
                })
                .setNegativeButton(R.string.dialog_negative, null)
                .show();
    }

    /**
     * 导出到云剪贴板：内容仍是海阔口径的分享口令，只是不再整段贴给别人，而是上传后只给出短口令。
     *
     * @param service 0 走云6（pasteme）、1 走云2（textdb 文本库）、2 走云1（pastebin）、3 走云9（txtpad）
     */
    private static void uploadCloud(Activity activity, String id, String title, int service) {
        new Thread(() -> {
            String code = "";
            String message;
            try {
                String command = HikerSiteStore.exportCommand(id);
                if (TextUtils.isEmpty(command)) {
                    message = "上传云剪贴板失败：规则读不出来";
                } else {
                    if (service == 1) code = HikerCloudPaste.uploadNetcut(command);
                    else if (service == 2) code = HikerCloudPaste.uploadPaste(command, title);
                    else if (service == 3) code = HikerCloudPaste.uploadTxtpad(command);
                    else code = HikerCloudPaste.upload(command, "");
                    message = TextUtils.isEmpty(code) ? "上传云剪贴板失败" : "云口令已复制到剪贴板";
                }
            } catch (Throwable e) {
                SpiderDebug.log(TAG, "export cloud fail id=%s msg=%s", id, e.getMessage());
                message = "上传云剪贴板失败：" + e.getMessage();
            }
            final String value = code;
            final String text = message;
            activity.runOnUiThread(() -> {
                if (!TextUtils.isEmpty(value)) {
                    try {
                        ClipboardManager manager = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
                        String clip = withMiniProgram(value, title);
                        if (manager != null) manager.setPrimaryClip(ClipData.newPlainText("hiker", clip));
                        SpiderDebug.log(TAG, "export cloud ok id=%s title=%s len=%d", id, title, clip.length());
                    } catch (Throwable e) {
                        SpiderDebug.log(TAG, "export cloud clipboard fail id=%s msg=%s", id, e.getMessage());
                    }
                }
                Notify.show(text);
            });
        }, "hiker-cloud-export").start();
    }

    /**
     * 云剪贴口令复制给人时带一行「小程序：&lt;名字&gt;」：照海阔导出的口径，
     * 对方粘回去一眼能看出这是哪个小程序。
     *
     * <p>导入侧按行首（{@code rule://} 或「海阔视界规则分享」）切段，这条备注行不参与解析，
     * 所以加它不会把自家导入弄坏，多条口令拼在一段里也能整段导回。
     */
    private static String withMiniProgram(String code, String title) {
        String name = title == null ? "" : title.trim();
        return TextUtils.isEmpty(name) ? code : code + "\n小程序：" + name;
    }

    /**
     * 多选导出：先勾选要导出的小程序，再选动作（导出包 / 复制口令）。
     *
     * <p>「导出全部」是全量，「导出选中的」是勾哪几个导哪几个，其余逻辑（重名补后缀、失败跳过）
     * 与全部导出完全一样。
     */
    /**
     * 多选导出：勾选要导出的小程序（列表首行是「全选」，再点一次变「全不选」），下一步选动作。
     *
     * <p>用自绘列表而不是 {@code setMultiChoiceItems}：后者只有确认/取消两个按钮，放不了「全选」。
     * 勾选状态存在 ListView 自己的 choiceMode 里，确认时按位置读回来，与列表顺序一一对应。
     *
     * <p>电视端焦点：把「全选」做成列表<b>首行</b>而不是列表外面的按钮——遥控器上下键从全选直接
     * 走到每一条，焦点高亮与条目共用同一套样式，不用在列表内和列表外之间来回跳；
     * 底栏只留「下一步/取消」两个按钮，焦点从列表最后一次下键就到底栏。
     */
    private static void exportMulti(Activity activity) {
        java.util.List<String[]> rules = HikerSiteStore.list();
        if (rules.isEmpty()) {
            Notify.show(R.string.hiker_import_none);
            return;
        }
        String[] titles = new String[rules.size()];
        for (int i = 0; i < rules.size(); i++) titles[i] = rules.get(i)[1];
        SpiderDebug.log(TAG, "export multi menu count=%d", titles.length);

        java.util.List<String> rows = new java.util.ArrayList<>();
        rows.add("全选");
        rows.addAll(java.util.Arrays.asList(titles));

        int pad = ResUtil.dp2px(12);
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, 0, pad, 0);

        ListView list = new ListView(activity);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(activity,
                android.R.layout.simple_list_item_multiple_choice, rows);
        list.setAdapter(adapter);
        list.setChoiceMode(ListView.CHOICE_MODE_MULTIPLE);
        list.setOnItemClickListener((parent, view, position, id) -> {
            if (position != 0) return;
            // 多选模式下点首行会被系统勾上，立刻清掉：它只当按钮用，不参与「导出哪几个」的统计
            list.setItemChecked(0, false);
            boolean allChecked = isAllChecked(list, titles.length);
            boolean target = !allChecked;
            for (int i = 1; i <= titles.length; i++) list.setItemChecked(i, target);
            // 首行文案直接改适配器持有的那份 List 再 notify：ArrayAdapter#set 是 API 26 才有的重载，
            // 打包环境解析不到（CI 编译报 cannot find symbol），这里不依赖它。
            rows.set(0, allChecked ? "全选" : "全不选");
            adapter.notifyDataSetChanged();
            // notify 会让列表重排一次，勾选状态按位置恢复；万一没恢复回来，这里按目标值补一遍（幂等）
            for (int i = 1; i <= titles.length; i++) {
                if (list.isItemChecked(i) != target) list.setItemChecked(i, target);
            }
            SpiderDebug.log(TAG, "export multi 全选 toggle %b", target);
        });
        box.addView(list, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, ResUtil.dp2px(320)));

        new WebHtvAlertDialogBuilder(activity)
                .setTitle("勾选要导出的小程序")
                .setView(box)
                .setPositiveButton("下一步", (d, w) -> {
                    java.util.List<String[]> picked = new java.util.ArrayList<>();
                    for (int i = 1; i <= titles.length; i++) if (list.isItemChecked(i)) picked.add(rules.get(i - 1));
                    if (picked.isEmpty()) {
                        Notify.show("还没有勾选小程序");
                        return;
                    }
                    showMultiExportActions(activity, picked);
                })
                .setNegativeButton(R.string.dialog_negative, null)
                .show();
    }

    /** 首行是「全选」，条目从第 1 个位置开始，所以判断范围是 1..count。 */
    private static boolean isAllChecked(ListView list, int count) {
        for (int i = 1; i <= count; i++) {
            if (!list.isItemChecked(i)) return false;
        }
        return true;
    }

    private static void showMultiExportActions(Activity activity, java.util.List<String[]> picked) {
        String[] actions = {
                "导出为小程序包（zip）",
                "复制云口令到剪贴板（短）",
                "导出云口令到文件（短）",
                "导出本地口令到文件（长）"
        };
        final String count = "共 " + picked.size() + " 个";
        SpiderDebug.log(TAG, "export multi actions count=%d", picked.size());
        new WebHtvAlertDialogBuilder(activity)
                .setTitle(count)
                .setItems(actions, (dialog, which) -> {
                    if (which == 0) exportPackages(activity, picked);
                    else if (which == 1) askCloudService(activity, count, service -> uploadMulti(activity, picked, service, true));
                    else if (which == 2) askCloudService(activity, count, service -> uploadMulti(activity, picked, service, false));
                    else writeLocalCodes(activity, picked);
                })
                .setNegativeButton(R.string.dialog_negative, null)
                .show();
    }

    /** 整段本地长口令写文件（剪贴板装不下长口令，这条路只产出 .txt）。 */
    private static void writeLocalCodes(Activity activity, java.util.List<String[]> rules) {
        int[] count = new int[1];
        String text = localCommandsText(rules, count);
        if (count[0] == 0) {
            Notify.show(R.string.hiker_export_failed);
            return;
        }
        writeCodesFile(activity, text, count[0], "hiker-codes");
    }

    /** 把这几条规则拼成一整段本地长口令；{@code count[0]} 记成功条数。 */
    private static String localCommandsText(java.util.List<String[]> rules, int[] count) {
        StringBuilder sb = new StringBuilder();
        for (String[] item : rules) {
            String command;
            try {
                command = HikerSiteStore.exportCommand(item[0]);
            } catch (Throwable e) {
                SpiderDebug.log(TAG, "export local command fail id=%s msg=%s", item[0], e.getMessage());
                continue;
            }
            if (TextUtils.isEmpty(command)) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(withMiniProgram(command, item[1]));
            count[0]++;
        }
        return sb.toString();
    }

    /** 把勾中的这几个导出成小程序包（后台线程，失败项跳过）。 */
    private static void exportPackages(Activity activity, java.util.List<String[]> picked) {
        java.util.List<String> ids = new java.util.ArrayList<>();
        for (String[] item : picked) ids.add(item[0]);
        final int total = ids.size();
        new Thread(() -> {
            String message;
            try {
                java.util.List<File> out = HikerSiteStore.exportPackages(ids);
                String dir = out.get(0).getParent();
                int failed = total - out.size();
                message = "已导出 " + out.size() + " 个小程序包到 " + dir
                        + (failed > 0 ? "，另有 " + failed + " 个导出失败" : "");
                SpiderDebug.log(TAG, "export multi 总数=%d 成功=%d dir=%s", total, out.size(), dir);
            } catch (Throwable e) {
                SpiderDebug.log(TAG, "export multi fail msg=%s", e.getMessage());
                message = activity.getString(R.string.hiker_export_failed) + "：" + e.getMessage();
            }
            final String text = message;
            activity.runOnUiThread(() -> Notify.show(text));
        }, "hiker-export-multi").start();
    }

    /** 云剪贴板服务清单，下标与 {@link #uploadOne} 的分派一一对应。 */
    private static final String[] CLOUD_SERVICES = {
            "云6oooole（pasteme，最常用）",
            "云2oooole（文本库）",
            "云1oooole（pastebin）",
            "云9oooole（txtpad）"
    };

    private interface ServicePick {
        void onPick(int service);
    }

    /**
     * 让用户挑一个云剪贴板服务。
     *
     * <p>剪贴板里只放云口令（{@code 云6oooole/xxxxxx/xxx} 这种几十字节的短口令），
     * 本地长口令（home_rule_v2 + 整份规则 base64）不再往剪贴板里塞 —— 它一定撞 Binder 单事务上限。
     * 落到哪家服务由用户点，和单条导出的原做法一致。
     */
    private static void askCloudService(Activity activity, String title, ServicePick pick) {
        new WebHtvAlertDialogBuilder(activity)
                .setTitle(title == null ? "选择云剪贴板" : title)
                .setItems(CLOUD_SERVICES, (dialog, which) -> pick.onPick(which))
                .setNegativeButton(R.string.dialog_negative, null)
                .show();
    }

    /** 把单条规则上传到指定云剪贴板服务，返回短口令（空串表示上传失败）。 */
    private static String uploadOne(String id, String title, int service) throws Exception {
        String command = HikerSiteStore.exportCommand(id);
        if (TextUtils.isEmpty(command)) return "";
        if (service == 1) return HikerCloudPaste.uploadNetcut(command);
        if (service == 2) return HikerCloudPaste.uploadPaste(command, title);
        if (service == 3) return HikerCloudPaste.uploadTxtpad(command);
        return HikerCloudPaste.upload(command, "");
    }

    /**
     * 多选口令：逐条上传云剪贴板拿短口令，再一次性输出（进剪贴板或写成 .txt）。
     *
     * <p>上传要联网、一条一请求，整段放后台线程；完成后回主线程给结果。
     * 个别条目上传失败就跳过并报数量，不因为一条失败把整批作废（也不会再出现「导出失败」）。
     */
    private static void uploadMulti(Activity activity, java.util.List<String[]> picked, int service, boolean toClipboard) {
        final int total = picked.size();
        final int index = Math.max(0, Math.min(service, CLOUD_SERVICES.length - 1));
        final String serviceName = CLOUD_SERVICES[index];
        Notify.show("正在上传云剪贴板（" + serviceName + "）…");
        new Thread(() -> {
            StringBuilder sb = new StringBuilder();
            int ok = 0;
            int fail = 0;
            for (String[] item : picked) {
                String code = "";
                try {
                    code = uploadOne(item[0], item[1], index);
                } catch (Throwable e) {
                    SpiderDebug.log(TAG, "export cloud multi 失败 id=%s msg=%s", item[0], e.getMessage());
                }
                if (TextUtils.isEmpty(code)) {
                    fail++;
                    continue;
                }
                if (sb.length() > 0) sb.append('\n');
                sb.append(withMiniProgram(code, item[1]));
                ok++;
            }
            final String text = sb.toString();
            final int success = ok;
            final int failed = fail;
            SpiderDebug.log(TAG, "export cloud multi total=%d ok=%d fail=%d service=%s", total, success, failed, serviceName);
            activity.runOnUiThread(() -> {
                if (success == 0) {
                    Notify.show("上传云剪贴板失败");
                    return;
                }
                String tail = failed > 0 ? "，" + failed + " 条上传失败" : "";
                if (!toClipboard) {
                    writeCodesFile(activity, text, success, "hiker-cloud-codes");
                    return;
                }
                try {
                    ClipboardManager manager = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
                    if (manager == null) throw new IllegalStateException("no clipboard");
                    manager.setPrimaryClip(ClipData.newPlainText("hiker", text));
                    SpiderDebug.log(TAG, "export cloud multi ok count=%d len=%d", success, text.length());
                    Notify.show("已复制 " + success + " 条云口令到剪贴板" + tail);
                } catch (Throwable e) {
                    // setPrimaryClip 不声明受检异常，超限只能按类型判：
                    // 云口令本身很短，走到这里只可能是条目极多，改落文件，不给「导出失败」。
                    if (e instanceof android.os.TransactionTooLargeException) {
                        SpiderDebug.log(TAG, "export cloud multi clipboard too large len=%d msg=%s", text.length(), e.getMessage());
                        writeCodesFile(activity, text, success, "hiker-cloud-codes",
                                "剪贴板放不下这段口令（超出系统限制）");
                        return;
                    }
                    SpiderDebug.log(TAG, "export cloud multi clipboard fail msg=%s", e.getMessage());
                    Notify.show(R.string.hiker_export_failed);
                }
            });
        }, "hiker-cloud-export-multi").start();
    }

    /** 单条：上传成云口令后写成 .txt（内容 = 短口令 + 一行「小程序：名字」）。 */
    private static void saveCloudText(Activity activity, String id, String title, int service) {
        Notify.show("正在上传云剪贴板…");
        new Thread(() -> {
            String message;
            try {
                String code = uploadOne(id, title, service);
                if (TextUtils.isEmpty(code)) throw new IllegalStateException("上传云剪贴板失败");
                File out = HikerSiteStore.exportText(withMiniProgram(code, title),
                        TextUtils.isEmpty(title) ? "hiker-cloud" : title);
                SpiderDebug.log(TAG, "export cloud file ok id=%s path=%s", id, out.getAbsolutePath());
                message = "云口令已写成文件：" + out.getAbsolutePath();
            } catch (Throwable e) {
                SpiderDebug.log(TAG, "export cloud file fail id=%s msg=%s", id, e.getMessage());
                message = "导出云口令失败：" + e.getMessage();
            }
            final String text = message;
            activity.runOnUiThread(() -> Notify.show(text));
        }, "hiker-cloud-export").start();
    }

    /**
     * 整段口令落成 {@code tvbox/hiker-export/*.txt} 并把路径提示出来。
     *
     * <p>这是剪贴板装不下时唯一不会失败、也不丢内容的出口：这份 .txt 能被导入侧
     * 「批量导入文件（可多选）」原样读回，也能整份发给别人。
     */
    private static void writeCodesFile(Activity activity, String text, int count, String prefix) {
        writeCodesFile(activity, text, count, prefix, null);
    }

    /**
     * @param fallbackReason 非空表示这是「剪贴板装不下」的兜底落盘，提示里必须先说清原因，
     *                       否则用户会以为「复制到剪贴板」这个功能本身就是写文件
     */
    private static void writeCodesFile(Activity activity, String text, int count, String prefix, String fallbackReason) {
        String name = prefix + "-" + count + "-" + new java.text.SimpleDateFormat("yyMMdd-HHmm", java.util.Locale.US).format(new java.util.Date());
        try {
            File out = HikerSiteStore.exportText(text, name);
            SpiderDebug.log(TAG, "export codes file count=%d len=%d path=%s 原因=%s",
                    count, text.length(), out.getAbsolutePath(),
                    TextUtils.isEmpty(fallbackReason) ? "用户主动导出" : "剪贴板超限兜底");
            String head = TextUtils.isEmpty(fallbackReason) ? "口令共 " + count + " 条已写成文件："
                    : fallbackReason + "，已改为写入文件：";
            Notify.show(head + out.getAbsolutePath());
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "export codes file fail msg=%s", e.getMessage());
            Notify.show(R.string.hiker_export_failed);
        }
    }

    /**
     * 保存成分享文件（.txt）：内容就是海阔分享出来的那段文本（home_rule_v2 + base64），
     * 跟用户之间互相传的那种文件完全一样，能直接发人、也能被导入侧原样吃下。
     */
    private static void saveShareFile(Activity activity, String id, String title) {
        new Thread(() -> {
            String message;
            try {
                File out = HikerSiteStore.exportShareFile(id);
                message = String.format(activity.getString(R.string.hiker_export_done), out.getAbsolutePath());
            } catch (Throwable e) {
                SpiderDebug.log(TAG, "export share file fail id=%s msg=%s", id, e.getMessage());
                message = activity.getString(R.string.hiker_export_failed) + "：" + e.getMessage();
            }
            final String text = message;
            activity.runOnUiThread(() -> Notify.show(text));
        }, "hiker-export").start();
    }

    /** 打包要读整个小程序目录、写 zip，放后台线程；结果回主线程提示。 */
    private static void savePackage(Activity activity, String id, String title) {
        new Thread(() -> {
            String message;
            try {
                File out = HikerSiteStore.exportPackage(id);
                message = String.format(activity.getString(R.string.hiker_export_done), out.getAbsolutePath());
            } catch (Throwable e) {
                SpiderDebug.log(TAG, "export package fail id=%s msg=%s", id, e.getMessage());
                message = activity.getString(R.string.hiker_export_failed) + "：" + e.getMessage();
            }
            final String text = message;
            activity.runOnUiThread(() -> Notify.show(text));
        }, "hiker-export").start();
    }

    // ---------------------------------------------------------------- 导入：同名覆盖一律先问

    /** 一次导入要干的活（在后台线程跑）。 */
    private interface ImportJob {
        java.util.List<String> run() throws Throwable;
    }

    /** 一次导入的结果：成功 id、失败原因、被用户跳过（同名已存在）的条数。 */
    private static final class ImportOutcome {
        final java.util.List<String> ids = new java.util.ArrayList<>();
        Throwable error;
        int skipped;
    }

    /**
     * 在后台线程执行导入，期间「同名小程序已存在」一律先弹框问，绝不静默覆盖。
     *
     * <p>批量入口（多选文件、目录、一贴多条口令）额外给「全部覆盖 / 全部跳过」，选完后这一批不再逐条问；
     * 单条选择「跳过」只影响这一条，循环照常往下走 —— 批量导入不因为某一条被跳过而中断。
     *
     * <p>询问钩子是 {@link HikerSiteStore} 上的静态钩子，装完必须在 finally 里卸掉（否则后面的调用方
     * 会拿到一个指向已经关掉的对话框的钩子）。
     */
    private static void runImport(Activity activity, boolean batch, String tag, ImportJob job, java.util.function.Consumer<ImportOutcome> done) {
        final ConflictPrompt prompt = new ConflictPrompt(activity, batch);
        HikerSiteStore.resetSkipped();
        HikerSiteStore.setConflictHandler(prompt);
        new Thread(() -> {
            ImportOutcome outcome = new ImportOutcome();
            try {
                java.util.List<String> ids = job.run();
                if (ids != null) outcome.ids.addAll(ids);
            } catch (Throwable e) {
                outcome.error = e;
            } finally {
                outcome.skipped = HikerSiteStore.skipped();
                HikerSiteStore.setConflictHandler(null);
            }
            SpiderDebug.log(TAG, "import run tag=%s ids=%d skipped=%d error=%s", tag, outcome.ids.size(), outcome.skipped, outcome.error == null ? "" : outcome.error.getMessage());
            activity.runOnUiThread(() -> {
                if (activity.isFinishing()) return;
                done.accept(outcome);
            });
        }, "hiker-import").start();
    }

    /** 导入结果的统一文案：成功条数 + 被跳过的条数（跳过的原因写清楚，别让人以为没导进来）。 */
    private static String importSummary(Activity activity, int ids, int skipped) {
        String text = String.format(activity.getString(R.string.hiker_import_done), ids);
        if (skipped > 0) text += "，跳过 " + skipped + " 条（同名已存在）";
        return text;
    }

    /** 成功 / 失败都给结果；一条也没导进来但确实跳过过时，不能报「导入失败」。 */
    private static void reportImport(Activity activity, String tag, ImportOutcome outcome) {
        if (outcome.error != null) {
            String reason = TextUtils.isEmpty(outcome.error.getMessage()) ? "规则内容无法识别" : outcome.error.getMessage();
            SpiderDebug.log(TAG, "import %s fail msg=%s", tag, reason);
            Notify.show(activity.getString(R.string.hiker_import_failed) + "：" + reason);
            return;
        }
        SpiderDebug.log(TAG, "import %s ok ids=%d skipped=%d", tag, outcome.ids.size(), outcome.skipped);
        Notify.show(importSummary(activity, outcome.ids.size(), outcome.skipped));
    }

    /** 同名已存在的询问：单条给「覆盖 / 跳过」，批量再加「全部覆盖 / 全部跳过（本批）」。 */
    private static final class ConflictPrompt implements HikerSiteStore.ConflictHandler {

        private static final int ASK_COVER = 0;
        private static final int ASK_SKIP = 1;
        private static final int ASK_ALL_COVER = 2;
        private static final int ASK_ALL_SKIP = 3;

        private final Activity activity;
        private final boolean batch;
        private int batchDecision = -1;

        ConflictPrompt(Activity activity, boolean batch) {
            this.activity = activity;
            this.batch = batch;
        }

        @Override
        public int decide(String id, String title, String existingTitle) {
            int picked = batchDecision >= 0 ? -1 : ask(title, existingTitle);
            int result;
            if (batchDecision >= 0) {
                result = batchDecision;
            } else {
                result = (picked == ASK_COVER || picked == ASK_ALL_COVER) ? DECIDE_OVERWRITE : DECIDE_SKIP;
                if (batch && picked >= ASK_ALL_COVER) batchDecision = result;
            }
            SpiderDebug.log(TAG, "import conflict decide id=%s batch=%s picked=%d result=%s", id, batch, picked, result == DECIDE_OVERWRITE ? "overwrite" : "skip");
            return result;
        }

        /** 后台线程在这里等着：弹框要回主线程，结果靠 latch 传回来。返回 -1 表示对话框被取消（按跳过处理）。 */
        private int ask(String title, String existingTitle) {
            if (activity == null || activity.isFinishing()) {
                // 界面已经没了：宁可不写，也不替用户决定覆盖
                SpiderDebug.log(TAG, "import conflict ask skip reason=activity-gone title=%s", title);
                return ASK_SKIP;
            }
            final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
            final java.util.concurrent.atomic.AtomicInteger picked = new java.util.concurrent.atomic.AtomicInteger(-1);
            // 「跳过」排第一项：电视遥控器默认焦点落在第一项，误按一次确定最多是「这条没导入」，
            // 而不是「把用户已有的那条覆盖掉」。顺序与常量语义靠 pickMap 对齐。
            final CharSequence[] items = batch
                    ? new CharSequence[]{"跳过这一条", "覆盖这一条", "全部跳过（本次导入）", "全部覆盖（本次导入）"}
                    : new CharSequence[]{"跳过", "覆盖"};
            final int[] pickMap = batch
                    ? new int[]{ASK_SKIP, ASK_COVER, ASK_ALL_SKIP, ASK_ALL_COVER}
                    : new int[]{ASK_SKIP, ASK_COVER};
            final String name = TextUtils.isEmpty(title) ? existingTitle : title;
            activity.runOnUiThread(() -> {
                try {
                    String message = "「" + name + "」已经在了";
                    if (!TextUtils.isEmpty(existingTitle) && !TextUtils.equals(existingTitle, title)) message += "（现有：" + existingTitle + "）";
                    message += "，要用这次导入的内容覆盖它吗？";
                    androidx.appcompat.app.AlertDialog dialog = new WebHtvAlertDialogBuilder(activity)
                            .setTitle("同名小程序已存在")
                            .setMessage(message)
                            .setItems(items, (d, which) -> picked.set(which >= 0 && which < pickMap.length ? pickMap[which] : ASK_SKIP))
                            .setNegativeButton(R.string.dialog_negative, (d, which) -> picked.set(ASK_SKIP))
                            .show();
                    // 点外部/返回键收回也按「跳过」：一定要把后台线程放出来，不能让它一直等
                    dialog.setOnDismissListener(d -> latch.countDown());
                } catch (Throwable e) {
                    SpiderDebug.log(TAG, "import conflict ask fail title=%s msg=%s", title, e.getMessage());
                    latch.countDown();
                }
            });
            try {
                if (!latch.await(180, java.util.concurrent.TimeUnit.SECONDS)) {
                    SpiderDebug.log(TAG, "import conflict ask timeout title=%s", title);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return picked.get();
        }
    }

    /**
     * 剪贴板自动识别到的口令：与手点导入走同一套（含同名覆盖询问），成功后由调用方记 mark。
     */
    public static void importClipboard(Activity activity, java.util.List<String> contents, Runnable onSuccess) {
        if (activity == null || contents == null || contents.isEmpty()) return;
        runImport(activity, true, "clipboard", () -> HikerSiteStore.importTexts(contents), outcome -> {
            reportImport(activity, "clipboard", outcome);
            if (outcome.error != null || outcome.ids.isEmpty()) return;
            if (onSuccess != null) onSuccess.run();
            afterImport(activity, outcome.ids, null);
        });
    }

    /**
     * 导入成功后问一句「是否跳转到该站点」，确认后把它设为首页源（等价海阔里点进刚导入的小程序）。
     * 站点从刷新后的站点列表里按 key 取，拿不到对象就不问（宁可不跳，也不能把 home 指到一个不在列表里的站点）。
     */
    /** @return 是否真的弹了询问（没弹时调用方要自己补一次首页刷新）。 */
    private static boolean askJump(Activity activity, java.util.List<String> ids, Callback callback) {
        if (activity == null || activity.isFinishing() || ids == null || ids.size() != 1) return false;
        Site site = null;
        String key = "HIKER_" + ids.get(0);
        for (Site item : VodConfig.get().getSites()) {
            if (item != null && key.equals(item.getKey())) {
                site = item;
                break;
            }
        }
        if (site == null) {
            SpiderDebug.log(TAG, "askJump site not found key=%s", key);
            return false;
        }
        final Site target = site;
        SpiderDebug.log(TAG, "askJump ask key=%s name=%s", key, target.getName());
        SiteJumpDialog.ask(activity, target, R.string.hiker_import_jump_message, () -> {
            SpiderDebug.log(TAG, "askJump go key=%s", key);
            // setHome 内部会发一次首页刷新，这一次就是导入后的重载
            VodConfig.get().setHome(target);
            // 页面还停在增强功能里：由调用方把自己带回点播首页
            if (callback != null) {
                try {
                    callback.onJumped();
                } catch (Throwable e) {
                    SpiderDebug.log(TAG, "jump back fail msg=%s", e.getMessage());
                }
            }
        }, HikerImportDialog::refreshHome);
        // 点外部或系统收回也按「不跳转」处理：站点列表已经重建，总得把首页刷一次
        return true;
    }

    /**
     * 导入成功后的统一收尾（设置里的三个入口和回到前台自动识别剪贴板都走这里）。
     *
     * <p>顺序：只重建站点列表（不通知首页）→ 问「是否跳转」→ 用户回答之后再刷新首页一次。
     * 反过来先刷新首页就会两件事同帧发生：首页一边重载、提示一边弹出，提示被压住看不见，
     * 用户只能自己去站点栏选。一次导入多条时不问（没有默认目标，不替用户挑），直接刷新首页。
     */
    public static void afterImport(Activity activity, java.util.List<String> ids, Callback callback) {
        VodConfig.refreshHikerSites(false);
        if (callback != null) {
            try {
                callback.onChanged();
            } catch (Throwable e) {
                SpiderDebug.log(TAG, "import callback fail msg=%s", e.getMessage());
            }
        }
        // 弹了就等用户回答：跳转由 setHome 自己刷一次，取消/点外部也补一次刷新
        if (askJump(activity, ids, callback)) return;
        refreshHome();
    }

    /**
     * 站点列表已重建、用户也回答了「不跳转」时的收口。事件组合与
     * {@link VodConfig#refreshHikerSites()} 保持一致（日志 logo、历史、站点栏都要跟着更新），
     * 只是时机推迟到用户回答之后。
     */
    private static void refreshHome() {
        com.fongmi.android.tv.event.ConfigEvent.vod();
        com.fongmi.android.tv.event.RefreshEvent.home();
    }

    /** 给设置项用的摘要文字。 */
    public static String summary(Context context) {
        File root = HikerSiteStore.root();
        File[] files = root.listFiles(File::isDirectory);
        int count = 0;
        if (files != null) for (File dir : files) if (new File(dir, "rule.json").exists()) count++;
        return String.format(context.getString(R.string.hiker_import_count), count);
    }
}
