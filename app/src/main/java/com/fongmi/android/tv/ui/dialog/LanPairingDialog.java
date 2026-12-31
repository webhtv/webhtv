package com.fongmi.android.tv.ui.dialog;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.lifecycle.LifecycleOwner;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.Device;
import com.fongmi.android.tv.server.LanPairingController;
import com.fongmi.android.tv.server.LanPeerStore;
import com.fongmi.android.tv.server.LanPeers;
import com.fongmi.android.tv.server.Server;
import com.fongmi.android.tv.theme.WebHtvAlertDialogBuilder;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.Util;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.Task;
import com.github.catvod.crawler.SpiderDebug;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.materialswitch.MaterialSwitch;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class LanPairingDialog {

    private LanPairingDialog() {
    }

    public static void show(Fragment fragment) {
        show(fragment, () -> {});
    }

    public static void show(Fragment fragment, Runnable refresh) {
        if (fragment.getView() != null && fragment.getActivity() != null) show(fragment.getActivity(), fragment.getViewLifecycleOwner(), refresh);
    }

    public static void show(FragmentActivity activity, Runnable refresh) {
        show(activity, activity, refresh);
    }

    /**
     * 设置页那一行的摘要。
     *
     * <p>这里原来多了一道 {@code isAttachedToWindow()} 门：只有摘要视图已经挂在窗口上才写。
     * 增强功能页的 {@code setText()} 是在 initView 里跑的，异步结果回到主线程时窗口常常还没
     * attach，那一次写就被整条丢掉、也没有第二次机会——表现就是「这一行每次看都是空的，
     * 点开对话框之后才有值」（对话框那边是另一条同步路径，所以一打开就有）。TextView 属于
     * 这一页自己的视图树，未附着时写文本不会崩，附着后照常显示，所以这里直接写。
     */
    public static void updateSummary(TextView summary) {
        TextView target = summary;
        // 走通用线程池而不是 loaderExecutor：后者是单线程，电视端开着还在加载站点/书架时，
        // 这个摘要会排在那些长任务后面，等它出结果这一页早看过了——「每次看都是空的」的另一半原因。
        Task.execute(() -> {
            String value;
            try {
                value = state(target.getContext(), read());
            } catch (RuntimeException e) {
                value = target.getContext().getString(R.string.lan_pairing_storage_error);
            }
            String text = value;
            App.post(() -> target.setText(text));
        });
    }

    private static Snapshot read() {
        LanPairingController controller = LanPeers.get();
        boolean enabled = controller.isEnabled();
        List<String> ids = new ArrayList<>(controller.partners().keySet());
        Collections.sort(ids);
        return new Snapshot(enabled, fingerprint(), Server.get().getLanError(), ids);
    }

    private static String fingerprint() {
        Server server = Server.get();
        return server.getLanPort() == 0 ? "" : server.getLanFingerprint();
    }

    private static String state(Context context, Snapshot snapshot) {
        // 免授权访问开着时，授权判定压根不看配对与接收开关：这一行必须说「免授权访问」，
        // 否则接收明明关着、控制其实全放行，列表上还写着「接收已关闭」。
        if (com.fongmi.android.tv.setting.Setting.isLanFreeAccess()) {
            return context.getString(R.string.lan_free_active);
        }
        if (!snapshot.enabled) return context.getString(R.string.lan_pairing_disabled);
        if (snapshot.fingerprint.isEmpty()) {
            // 证书没起来时把真实原因给出来，别只说“未就绪”：精简固件上常见的是 Keystore 不可用。
            return snapshot.error.isEmpty() ? context.getString(R.string.lan_pairing_not_ready)
                    : context.getString(R.string.lan_pairing_not_ready_reason, snapshot.error);
        }
        return context.getString(R.string.lan_pairing_enabled, snapshot.ids.size());
    }

    private static void show(FragmentActivity activity, LifecycleOwner owner, Runnable refresh) {
        if (!LanRemotePairDialog.visible(activity)) return;
        WebHtvAlertDialogBuilder builder = builder(activity);
        Context context = builder.getContext();
        LinearLayout content = LanRemotePairDialog.content(context);
        // 「发起配对」是主动方向（本机去找对方、由本机核对指纹并输对方屏幕上的配对码），
        // 它和下面那一整块「接收」不是一件事：放在最上面，按遥控器进页面第一下就能看到。
        MaterialButton pair = button(content, R.string.lan_pairing_pair_device);
        TextView status = LanRemotePairDialog.text(content, false);
        TextView policy = LanRemotePairDialog.text(content, false);
        policy.setText(R.string.lan_pairing_policy);
        MaterialSwitch enabled = new MaterialSwitch(context);
        enabled.setText(R.string.lan_pairing_toggle);
        content.addView(enabled);
        MaterialButton generate = button(content, R.string.lan_pairing_new_code);
        TextView code = LanRemotePairDialog.text(content, true);
        TextView digest = LanRemotePairDialog.text(content, true);
        // 配对码与指纹只有「生成配对码」之后才有内容：一开始就藏起来。
        // 空 TextView 仍然占一行高度，钉在「生成配对码」和「管理已配对设备」之间就是那一块空白。
        code.setVisibility(View.GONE);
        digest.setVisibility(View.GONE);
        MaterialButton devices = button(content, R.string.lan_pairing_entry);
        MaterialButton revokeAll = button(content, R.string.lan_pairing_revoke_all);
        // 顶部「免授权访问」：开着的时候下面这一整块跟授权有关的东西全部藏起来，只剩这个开关。
        MaterialSwitch free = new MaterialSwitch(context);
        free.setText(R.string.lan_free_toggle);
        content.addView(free, 0);
        outlineSwitch(free);
        ScrollView scroll = LanRemotePairDialog.scroll(content);
        // 尺寸收放要连窗口一起改：内容比窗口高时必须让对话框长到可用高度、余下的交给 ScrollView 滚。
        Fit fit = new Fit();
        // 配对码/指纹不参与「隐藏授权块」：它们本来就按有无内容自己显隐，
        // 一律置 VISIBLE 会在开关来回切时把两行空文本又摆回来（空白复活）。
        View[] gated = new View[]{pair, status, policy, enabled, generate, devices, revokeAll};
        Runnable applyFree = () -> {
            int visibility = free.isChecked() ? View.GONE : View.VISIBLE;
            for (View view : gated) view.setVisibility(visibility);
            boolean hasCode = code.getText() != null && code.getText().length() > 0;
            int codeVisibility = !free.isChecked() && hasCode ? View.VISIBLE : View.GONE;
            code.setVisibility(codeVisibility);
            digest.setVisibility(codeVisibility);
            // 授权块全藏起来后不能让对话框留一大片空白：容器高度跟着内容收。
            App.post(fit::apply);
        };
        free.setChecked(com.fongmi.android.tv.setting.Setting.isLanFreeAccess());
        free.setOnCheckedChangeListener((view, checked) -> {
            com.fongmi.android.tv.setting.Setting.putLanFreeAccess(checked);
            applyFree.run();
            // 设置页那一行的摘要按免授权/接收状态算，切了开关要立刻跟着变。
            refresh.run();
        });
        applyFree.run();
        // 电视端走遥控器焦点，但只加外框、不铺底色：铺浅底会把开关文字和按钮文字压住，
        // 反而比原对话框更难看清。按钮保留原有填充外观，只在聚焦时描边。
        outlineSwitch(enabled);
        outlineButton(generate);
        outlineButton(pair);
        outlineButton(devices);
        outlineButton(revokeAll);
        AlertDialog dialog = builder.setTitle(R.string.lan_pairing_entry).setView(scroll)
                .setNegativeButton(android.R.string.cancel, null).create();
        if (!LanRemotePairDialog.open(owner, dialog, refresh)) return;
        fit.bind(dialog, scroll, content);
        // 遥控器进来时焦点原本落在可选中/可聚焦的说明文字上，要连按几次方向键才走到第一个开关。
        // 这里直接把焦点放到“接收端开关”上，进页面按一下上下左右就能操作。
        // 免授权开关排在第一位，焦点直接给它。
        focusFirst(dialog, scroll, content, free);
        fit.apply();

        class Manager {
            void run(Operation operation) {
                enabled.setEnabled(false);
                generate.setEnabled(false);
                pair.setEnabled(false);
                devices.setEnabled(false);
                revokeAll.setEnabled(false);
                code.setVisibility(View.GONE);
                digest.setVisibility(View.GONE);
                status.setText(R.string.lan_pairing_loading);
                Task.execute(() -> {
                    Result result = null;
                    boolean failed = false;
                    try {
                        result = operation.run();
                    } catch (RuntimeException e) {
                        failed = true;
                    }
                    Snapshot snapshot;
                    try {
                        snapshot = read();
                    } catch (RuntimeException e) {
                        snapshot = null;
                    }
                    boolean error = failed;
                    Snapshot current = snapshot;
                    Result outcome = result;
                    App.post(() -> {
                        refresh.run();
                        if (!dialog.isShowing() || !LanRemotePairDialog.visible(activity)) return;
                        if (current == null || error) Notify.show(R.string.lan_pairing_storage_error);
                        if (current == null) {
                            status.setText(R.string.lan_pairing_storage_error);
                            return;
                        }
                        render(current);
                        if (outcome == null) return;
                        if (outcome.code != null && current.enabled && !current.fingerprint.isEmpty()) {
                            code.setText(context.getString(R.string.lan_pairing_code, outcome.code));
                            digest.setText(context.getString(R.string.lan_pairing_fingerprint, LanRemotePairDialog.grouped(current.fingerprint)));
                            code.setVisibility(View.VISIBLE);
                            digest.setVisibility(View.VISIBLE);
                        } else if (outcome.preparing) status.setText(R.string.lan_pairing_preparing);
                        if (outcome.revoked > 0) Notify.show(context.getString(R.string.lan_pairing_revoked, outcome.revoked));
                        // 状态行/配对码/指纹都会改变内容高度：生成完要重新夹一次，别让新内容落到窗口外。
                        fit.apply();
                    });
                });
            }

            void render(Snapshot snapshot) {
                status.setText(state(context, snapshot));
                enabled.setOnCheckedChangeListener(null);
                enabled.setChecked(snapshot.enabled);
                enabled.setOnCheckedChangeListener((view, checked) -> run(() -> {
                    LanPeers.get().setEnabled(checked);
                    if (checked) Server.get().start();
                    return null;
                }));
                enabled.setEnabled(true);
                generate.setEnabled(snapshot.enabled);
                // 主动配对与「接收开关」无关：本机是发起方，能不能配对只看对方是否开启接收，
                // 所以这个按钮跟着接收开关一起灰掉没有道理，这里始终可点。
                pair.setEnabled(true);
                devices.setText(context.getString(R.string.lan_pairing_manage, snapshot.ids.size()));
                devices.setEnabled(!snapshot.ids.isEmpty());
                revokeAll.setEnabled(!snapshot.ids.isEmpty());
                devices.setOnClickListener(view -> {
                    String[] ids = snapshot.ids.toArray(new String[0]);
                    Task.execute(() -> {
                        String[] labels = deviceLabels(ids);
                        App.post(() -> {
                            if (!dialog.isShowing()) return;
                            AlertDialog list = builder(activity).setTitle(R.string.lan_pairing_entry)
                                    .setItems(labels, (popup, which) -> confirm(context.getString(R.string.lan_pairing_revoke_one, labels[which]), ids[which]))
                                    .setNegativeButton(android.R.string.cancel, null).create();
                            LanRemotePairDialog.open(owner, list, null);
                        });
                    });
                });
            }

            void confirm(String message, String id) {
                AlertDialog confirmation = builder(activity).setTitle(R.string.lan_pairing_revoke_confirm).setMessage(message)
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(R.string.lan_pairing_revoke_confirm, (popup, which) -> run(() -> {
                            LanPairingController controller = LanPeers.get();
                            int count = 0;
                            if (id == null) {
                                for (String target : controller.partners().keySet()) if (controller.revoke(target)) count++;
                                if (count > 0) LanPeerStore.clearNames();
                            } else if (controller.revoke(id)) {
                                count++;
                                LanPeerStore.removeName(id);
                            }
                            return new Result(null, false, count);
                        })).create();
                LanRemotePairDialog.open(owner, confirmation, null);
            }
        }
        Manager manager = new Manager();
        pair.setOnClickListener(view -> openPairPicker(activity));
        generate.setOnClickListener(view -> manager.run(() -> {
            if (fingerprint().isEmpty()) {
                Server.get().start();
                return new Result(null, true, 0);
            }
            return new Result(LanPeers.get().issuePairingCode(), false, 0);
        }));
        revokeAll.setOnClickListener(view -> manager.confirm(context.getString(R.string.lan_pairing_revoke_all_confirm), null));
        manager.run(() -> null);
    }

    /**
     * 发起配对：直接打开「投屏」那个设备扫描框（{@code CastDialog}），不另造一套扫描界面。
     *
     * <p>那个框的扫描、列表、刷新都是现成的，选中设备后本来就会按需弹配对框
     * （{@code LanRemotePairDialog.withPairing}：已配对直接继续，未配对先核对指纹再输配对码）。
     * 这里只把它切到配对模式（{@code pairing()}）：不需要带片子，选中就是配对。
     *
     * <p>为什么用反射：{@code CastDialog} 是 leanback / mobile 各自一份的端专属类，
     * main 里直接引用会把公共代码绑到某一端上；本仓已有同样的做法（详情页开投屏框）。
     */
    private static void openPairPicker(FragmentActivity activity) {
        try {
            Class<?> clazz = Class.forName("com.fongmi.android.tv.ui.dialog.CastDialog");
            Object dialog = clazz.getMethod("create").invoke(null);
            clazz.getMethod("pairing").invoke(dialog);
            clazz.getMethod("show", FragmentActivity.class).invoke(dialog, activity);
            SpiderDebug.log("lan", "发起配对：打开设备扫描框");
        } catch (ReflectiveOperationException | RuntimeException e) {
            SpiderDebug.log("lan", "发起配对：打开设备扫描框失败 %s", e.toString());
            Notify.show(R.string.lan_pairing_pair_unavailable);
        }
    }

    private static String[] deviceLabels(String[] ids) {
        Map<String, String> discovered = new HashMap<>();
        try {
            for (Device device : Device.getAll()) if (!device.getName().isEmpty()) discovered.put(device.getUuid(), device.getName());
        } catch (RuntimeException ignored) {
            // The registry is authoritative; local discovery names are optional.
        }
        String[] labels = new String[ids.length];
        Set<String> used = new HashSet<>();
        for (int i = 0; i < ids.length; i++) {
            // 名字优先：接收时存下的（发送端上报）→ 本地发现缓存 → 实在没有就只给短号，
            // 不再把整串 64 位十六进制糊在列表里，用户根本对不上是哪台设备。
            String name = LanPeerStore.name(ids[i]);
            if (name.isEmpty()) name = discovered.getOrDefault(ids[i], "");
            String label = name.isEmpty() ? fallbackLabel(ids[i]) : name;
            // 同名设备（两台同型号）用短号区分，避免撤销时选错。
            if (!used.add(label)) label = label + " · " + shortId(ids[i]);
            labels[i] = label;
        }
        return labels;
    }

    private static String fallbackLabel(String id) {
        return ResUtil.getString(R.string.lan_pairing_unnamed, shortId(id));
    }

    private static String shortId(String id) {
        String value = id == null ? "" : id;
        return value.length() <= 8 ? value : value.substring(0, 8);
    }

    /**
     * 打开后把焦点放到第一个可操作的开关上。
     * <p>
     * 弹窗内容里的状态、策略说明、本机地址都是可选中文字，遥控器从第一个可聚焦控件开始按，
     * 要按三次方向键才落到按钮上。这里在布局完成后再请求一次焦点，并把该行滚到可见区域。
     */
    /**
     * 对话框内容区的尺寸收放。
     *
     * <p>免授权开关开着的时候，下面整块授权组件都是 GONE，容器要跟着内容收，否则开关底下
     * 就是一大片空白；可反方向也必须成立：关掉免授权、授权块整块展开后内容比窗口高，
     * 这时若还把 ScrollView 的高度钉成内容高度，它自己就再也不会滚——底部那几行
     * （管理已配对设备、撤销全部）永久落在屏幕外，遥控焦点上下也进不去。
     *
     * <p>所以两头都夹：内容短 → 窗口跟着内容收；内容长 → 停在窗口可用高度，余下的交给
     * ScrollView 滚。窗口高度必须一起改，AlertDialog 的窗口尺寸是 show 那一刻定下的，
     * 之后再怎么改内部控件也不会自己长高。
     */
    private static final class Fit {

        private AlertDialog dialog;
        private ScrollView scroll;
        private View content;
        private int chromeCache = -1;

        void bind(AlertDialog dialog, ScrollView scroll, View content) {
            this.dialog = dialog;
            this.scroll = scroll;
            this.content = content;
        }

        void apply() {
            ScrollView view = scroll;
            AlertDialog dialog = this.dialog;
            View body = content;
            if (view == null || dialog == null || body == null || !dialog.isShowing()) return;
            body.post(() -> {
                if (!dialog.isShowing()) return;
                int height = body.getHeight();
                if (height <= 0) return;
                int chrome = chrome(dialog, view);
                int available = DialogSafeArea.height(view.getContext(), dialog.getWindow());
                int target = Math.min(height, Math.max(ResUtil.dp2px(120), available - chrome));
                ViewGroup.LayoutParams params = view.getLayoutParams();
                if (params != null && params.height != target) {
                    params.height = target;
                    view.setLayoutParams(params);
                }
                Window window = dialog.getWindow();
                if (window == null) return;
                int wanted = target + chrome;
                if (window.getAttributes().height != wanted)
                    window.setLayout(WindowManager.LayoutParams.WRAP_CONTENT, wanted);
            });
        }

        /**
         * 标题栏 + 按钮条 + 面板留白：先按「窗口高度 − 内容高度」实测，量不出来（窗口已被屏幕截断，
         * 差额会是 0 或负数）再按标题栏/按钮条控件实测，两条都拿不到才用保守估值。
         */
        private int chrome(AlertDialog dialog, ScrollView view) {
            if (chromeCache > 0) return chromeCache;
            View decor = dialog.getWindow() == null ? null : dialog.getWindow().getDecorView();
            // 差额只在「内容已按窗口布局过」时才有意义：ScrollView 还没量出高度时差额会变成整个窗口高度。
            int measured = decor == null || view.getHeight() <= 0 ? 0 : decor.getHeight() - view.getHeight();
            boolean plausible = measured > ResUtil.dp2px(24) && measured < ResUtil.dp2px(400);
            if (!plausible && decor != null)
                measured = panelHeight(decor, android.R.id.title) + panelHeight(decor, android.R.id.button1);
            if (measured <= 0) measured = ResUtil.dp2px(120);
            chromeCache = measured + ResUtil.dp2px(24);
            return chromeCache;
        }

        private int panelHeight(View decor, int id) {
            View child = decor.findViewById(id);
            if (child == null) return 0;
            View parent = child.getParent() instanceof View ? (View) child.getParent() : null;
            return parent == null ? child.getHeight() : parent.getHeight();
        }
    }

    private static void focusFirst(AlertDialog dialog, ScrollView scroll, View row, View target) {
        View decor = dialog.getWindow() == null ? null : dialog.getWindow().getDecorView();
        if (decor == null) return;
        decor.post(() -> {
            if (!dialog.isShowing() || !target.isShown()) return;
            target.requestFocus();
            scroll.requestChildRectangleOnScreen(row,
                    new Rect(target.getLeft(), target.getTop(), target.getRight(), target.getBottom()), false);
        });
    }

    private static WebHtvAlertDialogBuilder builder(Context context) {
        return new WebHtvAlertDialogBuilder(context, R.style.ThemeOverlay_WebHTV_Dialog);
    }

    private static MaterialButton button(LinearLayout content, int label) {
        MaterialButton button = new MaterialButton(content.getContext());
        button.setText(label);
        content.addView(button);
        return button;
    }

    /** 开关：焦点只画外框，不给整块浅底——浅底会把开关里的文字压住。 */
    private static void outlineSwitch(View view) {
        if (!Util.isLeanback()) return;
        view.setFocusable(true);
        view.setBackgroundResource(R.drawable.selector_lan_focus);
        int horizontal = ResUtil.dp2px(12);
        int vertical = ResUtil.dp2px(6);
        view.setPadding(horizontal, vertical, horizontal, vertical);
    }

    /** 按钮：保留原本的填充外观，只在聚焦时加一圈描边。 */
    private static void outlineButton(MaterialButton button) {
        if (!Util.isLeanback()) return;
        button.setFocusable(true);
        button.setStrokeColor(ColorStateList.valueOf(0xFF1A73E8));
        button.setOnFocusChangeListener((v, focused) -> ((MaterialButton) v).setStrokeWidth(ResUtil.dp2px(focused ? 2 : 0)));
    }

    private interface Operation {
        Result run();
    }

    private record Snapshot(boolean enabled, String fingerprint, String error, List<String> ids) {
    }

    private record Result(String code, boolean preparing, int revoked) {
    }
}
