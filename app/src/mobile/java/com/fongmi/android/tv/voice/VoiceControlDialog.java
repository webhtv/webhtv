package com.fongmi.android.tv.voice;

import android.Manifest;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.DialogVoiceControlBinding;
import com.fongmi.android.tv.bean.Device;
import com.fongmi.android.tv.server.ServerToken;
import androidx.fragment.app.DialogFragment;
import com.fongmi.android.tv.utils.NsdDeviceDiscovery;
import com.github.catvod.Proxy;
import com.github.catvod.utils.Prefers;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 手机端语音/文字控制面板。
 *
 * <p>做成应用内弹层而不是系统悬浮球：悬浮窗会盖在设备选择、配对确认这些对话框上面，点不到；
 * 放在应用内则"设备列表/配对提示"永远在上层，可以正常操作。</p>
 *
 * <p>指令原文只发一次给目标端（本机或电视），由对端解析执行，手机不参与规则判断。</p>
 */
public class VoiceControlDialog extends DialogFragment implements NsdDeviceDiscovery.Listener, RecognitionListener {

    private static final String KEY_TARGET = "voice_lan_target";
    /** 已绑定设备库：JSON 对象，IP -> {name, token, url}；按 IP 记，端口变了也不用重新配对。 */
    private static final String KEY_STORE = "voice_lan_devices";
    /** 按键区形态：0=方向盘按键 1=触摸板（触摸板是远程画面镜像；对端是手机时固定触摸板）。 */
    private static final String KEY_MODE = "voice_panel_mode";
    /** 面板位置（按屏幕宽高的比例保存，换分辨率/旋转后仍然合理）。 */
    private static final String KEY_POS_X = "voice_panel_x";
    private static final String KEY_POS_Y = "voice_panel_y";
    private static final int REQUEST_MIC = 4211;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    /** 拉画面单独一条线程，别和按键/指令抢，避免画面卡时操作也卡。 */
    private final ExecutorService frameExecutor = Executors.newSingleThreadExecutor();
    /** 设备地址 → 设备名（mDNS 注册名去掉 WebHTV- 前缀），列表里显示"名称 + IP"。 */
    private final Map<String, String> devices = new LinkedHashMap<>();

    /** 线程池可能已经被 onDestroyView 关掉，晚到的任务直接丢弃，别抛 RejectedExecutionException。 */
    private void run(Runnable task) {
        try {
            if (!executor.isShutdown()) executor.execute(task);
        } catch (Throwable ignored) {
        }
    }

    private void runFrame(Runnable task) {
        try {
            if (!frameExecutor.isShutdown()) frameExecutor.execute(task);
        } catch (Throwable ignored) {
        }
    }

    /** 面板可能已经 detach，取字符串一律走这里；拿不到就返回空串。 */
    private String str(int resId, Object... args) {
        try {
            return args == null || args.length == 0 ? getString(resId) : getString(resId, args);
        } catch (Throwable ignored) {
            return "";
        }
    }

    private DialogVoiceControlBinding binding;
    /** 当前窗口左上角坐标（gravity=TOP|START 时生效）。 */
    private int winX;
    private int winY;
    private int winWidth;
    /** 当前目标端类型：tv / mobile（来自 /voice?cmd=ping 的回包）。 */
    private String targetType = "tv";
    /** 当前面板是否为横屏形态（画面在左、按钮在右），折叠只在竖屏触控面板生效。 */
    private boolean landscape;
    /** 触控面板按钮组是否展开；默认收起，只留底部一条横条，画面撑开。 */
    private boolean sheetExpanded;
    private long lastMoveSent;
    /** 还没发出去的移动点（归一化坐标），攒一批一起发，手势才连续。 */
    private final java.util.List<int[]> pendingMoves = new java.util.ArrayList<>();
    private long lastFlushAt;
    private String targetOrientation = "landscape";
    private int lastFrameW;
    private int lastFrameH;
    /** 一帧还在路上就不要再排第二帧，否则断网/离线的设备会把单帧线程堵死。 */
    private volatile boolean frameBusy;
    /** 上一帧的序号：电视端会把"这一帧没抓出来"的缓存帧原样回过来，序号不变就说明画面没更新。 */
    private int lastFrameSeq = -1;
    /** 连续"没有新画面"的次数：累计到一定值就把旧图清掉并提示，绝不让镜像一直冻在旧画面上。 */
    private int frameStuck;
    /** 输入框内容按"指令"还是"输入"发送：0=指令（每次打开都是这个） 1=输入。仅本次打开有效，不持久化。 */
    private int inputMode = 0;
    private NsdDeviceDiscovery discovery;
    private SpeechRecognizer recognizer;

    public static VoiceControlDialog create() {
        return new VoiceControlDialog();
    }

    @NonNull
    @Override
    public android.app.Dialog onCreateDialog(@Nullable Bundle savedInstanceState) {
        return new android.app.Dialog(requireContext(), R.style.Theme_WebHTV_Dialog);
    }

    @NonNull
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        binding = DialogVoiceControlBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull android.view.View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        com.fongmi.android.tv.theme.ThemeController.bindDialog(getDialog());
        initView();
    }

    protected void initView() {
        binding.input.setOnEditorActionListener((view, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                send(binding.input.getText().toString());
                return true;
            }
            return false;
        });
        binding.speak.setOnClickListener(view -> listen());
        binding.device.setOnClickListener(view -> chooseDevice());
        binding.send.setOnClickListener(view -> send(binding.input.getText().toString()));
        binding.textMode.setOnClickListener(view -> toggleInputMode());
        key(binding.menu, "menu");
        key(binding.back, "back");
        key(binding.home, "home");
        key(binding.up, "up");
        key(binding.down, "down");
        key(binding.left, "left");
        key(binding.right, "right");
        key(binding.ok, "ok");
        binding.mode.setOnClickListener(view -> toggleMode());
        mediaKey(binding.prevEp, "prev", R.string.voice_remote_prev_ep);
        mediaKey(binding.nextEp, "next", R.string.voice_remote_next_ep);
        mediaKey(binding.volDown, "volume_down", R.string.voice_remote_vol_down);
        mediaKey(binding.volUp, "volume_up", R.string.voice_remote_vol_up);
        binding.sheetHandle.setOnClickListener(view -> {
            sheetExpanded = !sheetExpanded;
            applySheet();
        });
        // 手机远程没有按键区，用右上角这个返回代替手势返回
        key(binding.mobileBack, "back");
        applyInputMode();
        setupPad();
        updateStatus();
        probeType(Prefers.getString(KEY_TARGET, ""));
        enableDrag(binding.getRoot());
        // 打开面板就进入"等待说话"：已选好设备直接开麦，没选设备先弹设备列表。
        binding.getRoot().postDelayed(this::autoStart, 350);
    }

    /**
     * 普通 Dialog 而不是 BottomSheetDialog。
     *
     * <p>BottomSheet 的内容必须挂在全屏容器里，收窄/弹键盘时会出现通栏底色（白条）和 insets 问题；
     * 这里直接用 wrap_content、背景透明的 Dialog，窗口本身就只有面板那么大。</p>
     *
     * <p>位置：默认贴底居中；拖过之后记住上次位置（按屏幕比例存，旋转/换分辨率仍可用）。</p>
     */
    @Override
    public void onStart() {
        super.onStart();
        android.app.Dialog dialog = getDialog();
        if (dialog == null) return;
        dialog.setCanceledOnTouchOutside(false);
        android.view.Window window = dialog.getWindow();
        if (window == null) return;
        window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.setDimAmount(0.6f);
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        int screen = getResources().getDisplayMetrics().widthPixels;
        winWidth = Math.min(com.fongmi.android.tv.utils.ResUtil.dp2px(252), screen - com.fongmi.android.tv.utils.ResUtil.dp2px(24));
        window.setLayout(winWidth, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        window.setGravity(android.view.Gravity.TOP | android.view.Gravity.START);
        android.view.View root = binding == null ? null : binding.getRoot();
        if (root == null) return;
        // 控制本机时，抓帧要把这块面板本身排除掉，否则镜像里就是无限套娃
        com.fongmi.android.tv.server.process.Voice.excludeWindow(root.getRootView());
        root.post(() -> {
            int height = root.getHeight();
            int screenH = getResources().getDisplayMetrics().heightPixels;
            float savedX = Prefers.getFloat(KEY_POS_X, -1f);
            float savedY = Prefers.getFloat(KEY_POS_Y, -1f);
            if (savedX > 0f && savedY > 0f) {
                moveWindow((int) (savedX * screen), (int) (savedY * screenH), height);
            } else {
                moveWindow((screen - winWidth) / 2, screenH - height, height);
            }
            applyRemoteUi();
        });
    }

    /** 移动窗口到屏幕坐标（自动夹在屏幕范围内）。 */
    private void moveWindow(int x, int y, int height) {
        android.app.Dialog dialog = getDialog();
        if (dialog == null || dialog.getWindow() == null) return;
        android.view.Window window = dialog.getWindow();
        android.view.WindowManager.LayoutParams lp = window.getAttributes();
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int screenH = getResources().getDisplayMetrics().heightPixels;
        lp.gravity = android.view.Gravity.TOP | android.view.Gravity.START;
        lp.x = Math.max(0, Math.min(x, screenW - winWidth));
        lp.y = Math.max(0, Math.min(y, Math.max(0, screenH - height)));
        window.setAttributes(lp);
        winX = lp.x;
        winY = lp.y;
    }

    /** 按住空白处拖动整块面板；松手后按屏幕比例记住位置。 */
    private void enableDrag(android.view.View root) {
        final int slop = android.view.ViewConfiguration.get(requireContext()).getScaledTouchSlop();
        root.setOnTouchListener(new android.view.View.OnTouchListener() {
            private float downRawX;
            private float downRawY;
            private int startX;
            private int startY;
            private boolean dragging;

            @Override
            public boolean onTouch(android.view.View view, android.view.MotionEvent event) {
                switch (event.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN:
                        downRawX = event.getRawX();
                        downRawY = event.getRawY();
                        startX = winX;
                        startY = winY;
                        dragging = false;
                        return true;
                    case android.view.MotionEvent.ACTION_MOVE: {
                        int dx = (int) (event.getRawX() - downRawX);
                        int dy = (int) (event.getRawY() - downRawY);
                        if (!dragging && Math.abs(dx) + Math.abs(dy) > slop) dragging = true;
                        if (dragging) moveWindow(startX + dx, startY + dy, view.getHeight());
                        return true;
                    }
                    case android.view.MotionEvent.ACTION_UP:
                    case android.view.MotionEvent.ACTION_CANCEL:
                        if (dragging) {
                            int screenW = getResources().getDisplayMetrics().widthPixels;
                            int screenH = getResources().getDisplayMetrics().heightPixels;
                            if (screenW > 0 && screenH > 0) {
                                Prefers.put(KEY_POS_X, Math.max(0f, Math.min(1f, winX * 1f / screenW)));
                                Prefers.put(KEY_POS_Y, Math.max(0f, Math.min(1f, winY * 1f / screenH)));
                            }
                        }
                        dragging = false;
                        return true;
                    default:
                        return false;
                }
            }
        });
    }

    /** 一个遥控键：单击发一次；长按（按住约 400ms）发"按住不放"。 */
    private void key(android.view.View button, String code) {
        button.setOnClickListener(view -> nav(code, false));
        button.setOnLongClickListener(view -> {
            nav(code, true);
            return true;
        });
    }

    @Override
    public void onDestroyView() {
        // 先把排队/延迟的回调全清掉：否则 350ms 的 autoStart、frameTick、startFrames
        // 会在面板销毁后继续跑，再去 execute 已 shutdown 的线程池就是 RejectedExecutionException
        handler.removeCallbacksAndMessages(null);
        stopFrames();
        stopDiscovery();
        releaseRecognizer();
        executor.shutdownNow();
        frameExecutor.shutdownNow();
        com.fongmi.android.tv.server.process.Voice.excludeWindow(null);
        binding = null;
        super.onDestroyView();
    }

    // ---------------------------------------------------------------- 发送

    private void send(String text) {
        String target = Prefers.getString(KEY_TARGET, "");
        if (TextUtils.isEmpty(text)) {
            show(R.string.voice_overlay_empty);
            return;
        }
        if (TextUtils.isEmpty(target)) {
            chooseDevice();
            return;
        }
        show(R.string.voice_overlay_sending);
        final boolean typing = inputMode == 1;
        run(() -> {
            // 指令：交给对端解析执行；输入：只把文字打进对端的输入框
            Result result = typing ? request(target, "cmd=input&text=" + encode(text), token(target))
                    : request(target, "cmd=say&q=" + encode(text), token(target));
            handler.post(() -> handleResult(target, text, result));
        });
    }

    private void handleResult(String target, String text, Result result) {
        if (result.code == 401) {
            if (isLocal(target)) show(str(R.string.voice_overlay_failed, "401"));
            else if (needsLanPairing(result)) show(R.string.voice_pair_required);
            else pair(target, text);
            return;
        }
        if (result.code != 200) {
            show(str(R.string.voice_overlay_failed, result.code + " " + result.body));
            return;
        }
        String body = result.body == null ? "" : result.body;
        if (body.startsWith("input:")) show(R.string.voice_input_done);
        else if (body.startsWith("no-site:")) show(str(R.string.voice_site_not_found, body.substring("no-site:".length())));
        else if ("empty".equals(body)) show(R.string.voice_overlay_unrecognized);
        else show(str(R.string.voice_overlay_done, body));
    }

    /** 滑动步进用的静默版：只发键，不刷状态栏文字。 */
    private void navQuiet(String key) {
        String target = Prefers.getString(KEY_TARGET, "");
        if (TextUtils.isEmpty(target)) return;
        run(() -> request(target, "cmd=nav&k=" + key + selfParam(target), token(target)));
    }

    private void mediaKey(com.google.android.material.button.MaterialButton button, String type, int labelRes) {
        button.setOnClickListener(view -> control(type, labelRes));
    }

    /**
     * 播放控制（上一集/下一集/音量±）走 control 接口：对端在同一个地方执行，
     * 语音与按键不会各有一套行为；401 与方向键一样进配对流程。
     */
    private void control(String type, int labelRes) {
        String target = Prefers.getString(KEY_TARGET, "");
        if (TextUtils.isEmpty(target)) {
            chooseDevice();
            return;
        }
        show(R.string.voice_overlay_sending);
        run(() -> {
            Result result = request(target, "cmd=control&type=" + type + selfParam(target), token(target));
            handler.post(() -> {
                if (result.code == 401) {
                    if (isLocal(target)) show(str(R.string.voice_overlay_failed, "401"));
                    else if (needsLanPairing(result)) show(R.string.voice_pair_required);
                    else pair(target, "");
                    return;
                }
                if (result.code != 200) show(str(R.string.voice_key_failed, result.code + " " + result.body));
                else show(str(R.string.voice_nav_done, str(labelRes)));
            });
        });
    }

    /** 发一个方向/菜单键给目标设备，由它投给当前前台界面。 */
    private void nav(String key, boolean hold) {
        String target = Prefers.getString(KEY_TARGET, "");
        if (TextUtils.isEmpty(target)) {
            chooseDevice();
            return;
        }
        show(R.string.voice_overlay_sending);
        run(() -> {
            Result result = request(target, "cmd=nav&k=" + key + (hold ? "&hold=1" : "") + selfParam(target), token(target));
            handler.post(() -> {
                if (result.code == 401) {
                    if (isLocal(target)) show(str(R.string.voice_overlay_failed, "401"));
                    else if (needsLanPairing(result)) show(R.string.voice_pair_required);
                    else pair(target, "");
                    return;
                }
                if (result.code != 200) show(str(R.string.voice_key_failed, result.code + " " + result.body));
                else show(str(R.string.voice_nav_done, keyName(key)) + (hold ? str(R.string.voice_nav_hold) : ""));
            });
        });
    }

    /** 问一下目标端是电视还是手机（ping 回包 webhtv-voice:tv / webhtv-voice:mobile）。 */
    private void probeType(String target) {
        if (TextUtils.isEmpty(target)) {
            targetType = "tv";
            applyRemoteUi();
            return;
        }
        if (isLocal(target)) {
            targetType = com.fongmi.android.tv.utils.Util.isMobile() ? "mobile" : "tv";
            targetOrientation = localOrientation();
            applyRemoteUi();
            return;
        }
        run(() -> {
            Result result = request(target, "cmd=ping", "");
            handler.post(() -> {
                String body = result.body == null ? "" : result.body;
                if (body.startsWith("webhtv-voice:")) {
                    // 回包形如 webhtv-voice:tv:portrait，取第二段才是端类型
                    String[] parts = body.split(":");
                    targetType = parts.length > 1 ? parts[1].trim() : "tv";
                    targetOrientation = parts.length > 2 ? parts[2].trim() : "landscape";
                    remember(target, nameOf(target), "");
                } else if (result.code == 200) {
                    targetType = "tv";
                } else {
                    targetType = "tv";
                }
                applyRemoteUi();
            });
        });
    }

    /** 设备/发送之间的按钮：显示"指令"表示发送=执行指令，显示"输入"表示发送=填进远程输入框。 */
    private void toggleInputMode() {
        inputMode = inputMode == 1 ? 0 : 1;
        applyInputMode();
    }

    /** 每次打开面板都从"指令"开始（状态不保存）。 */
    private void applyInputMode() {
        if (binding == null) return;
        binding.textMode.setText(inputMode == 1 ? R.string.voice_mode_input : R.string.voice_mode_cmd);
    }

    private void toggleMode() {
        Prefers.put(KEY_MODE, Prefers.getInt(KEY_MODE, 0) == 0 ? 1 : 0);
        applyRemoteUi();
    }

    /**
     * 按键区形态：
     * 远程是手机 → 没有方向键语义，藏方向盘和返回行，媒体行（上下集/音量）保留；
     * 远程是电视 → 默认方向键盘，右上角可切到触摸板（模拟鼠标）。
     */
    private void applyRemoteUi() {
        if (binding == null) return;
        boolean mobile = "mobile".equals(targetType);
        int mode = Prefers.getInt(KEY_MODE, 0);
        // 手机端没有方向键语义，但一样能被触摸板"点"：固定给触控面板，不给切换按钮
        boolean touchpad = mobile || mode == 1;
        // 触摸板模式只藏方向盘：返回/媒体行是任何形态都要用的，不能跟着一起藏。
        // 手机对端没有方向键语义，但媒体行（上下集/音量）照样有用，所以按键区本身不再整块隐藏。
        int dpad = touchpad ? android.view.View.GONE : android.view.View.VISIBLE;
        binding.keyArea.setVisibility(android.view.View.VISIBLE);
        binding.dpadWrap.setVisibility(mobile ? android.view.View.GONE : dpad);
        binding.rowFirst.setVisibility(mobile ? android.view.View.GONE : android.view.View.VISIBLE);
        binding.rowMedia.setVisibility(android.view.View.VISIBLE);
        binding.pad.setVisibility(touchpad ? android.view.View.VISIBLE : android.view.View.GONE);
        applyLayout(touchpad && "tv".equals(targetType) && !padRotate());
        if (touchpad) startFrames(); else stopFrames();
        // 只有"电视端"才给按键/触摸板切换按钮；手机端固定触控面板
        binding.mode.setVisibility(TextUtils.isEmpty(Prefers.getString(KEY_TARGET, "")) || mobile ? android.view.View.GONE : android.view.View.VISIBLE);
        binding.mobileBack.setVisibility(mobile ? android.view.View.VISIBLE : android.view.View.GONE);
        binding.mode.setText(mode == 1 ? R.string.voice_mode_keys : R.string.voice_mode_touchpad);
        applySheet();
    }

    /**
     * 触控面板的按钮组折叠：竖屏触控形态下默认收起，只在底部留一条横条，画面吃满剩余高度；
     * 点横条展开完整按钮组，画面按剩余空间等比压缩；再点收回。按键形态与横屏形态不折叠。
     */
    private void applySheet() {
        if (binding == null) return;
        boolean sheetMode = binding.pad.getVisibility() == android.view.View.VISIBLE && !landscape;
        boolean collapsed = sheetMode && !sheetExpanded;
        binding.sheetHandle.setVisibility(sheetMode ? android.view.View.VISIBLE : android.view.View.GONE);
        binding.rightSide.setVisibility(collapsed ? android.view.View.GONE : android.view.View.VISIBLE);
    }

    /**
     * 布局方向：电视端切到触摸板时整块面板改成横屏——画面在左、按键和指令区在右，
     * 这样镜像能占大一点；其它情况保持竖排（画面在上、按键在下）。
     */
    private void applyLayout(boolean landscape) {
        if (binding == null) return;
        this.landscape = landscape;
        android.widget.LinearLayout body = binding.body;
        android.widget.LinearLayout right = binding.rightSide;
        android.widget.LinearLayout.LayoutParams left = (android.widget.LinearLayout.LayoutParams) binding.padWrap.getLayoutParams();
        android.widget.LinearLayout.LayoutParams rightParams = (android.widget.LinearLayout.LayoutParams) right.getLayoutParams();
        int gap = (int) com.fongmi.android.tv.utils.ResUtil.dp2px(10);
        body.setOrientation(landscape ? android.widget.LinearLayout.HORIZONTAL : android.widget.LinearLayout.VERTICAL);
        if (landscape) {
            // 横屏面板：画面铺在左、指令按钮挤成右侧一窄条，整块面板是"宽而矮"的形状
            left.width = 0;
            left.height = android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
            left.weight = 1;
            rightParams.width = (int) com.fongmi.android.tv.utils.ResUtil.dp2px(104);
            rightParams.weight = 0;
            rightParams.setMarginStart(gap);
            binding.rowSecond.setOrientation(android.widget.LinearLayout.VERTICAL);
            binding.rowFirst.setOrientation(android.widget.LinearLayout.HORIZONTAL);
            moveInputToRoot();
            moveMediaRowOut();
            moveFirstRowOut();
        } else {
            left.width = android.view.ViewGroup.LayoutParams.MATCH_PARENT;
            boolean full = binding.pad.getVisibility() == android.view.View.VISIBLE;
            // 触摸板要看画面：面板铺满整屏，触摸板独占剩余高度，画面等比放大
            left.height = full ? 0 : android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
            left.weight = full ? 1 : 0;
            // 全屏时根容器、body 都要铺满，否则 weight 只在一个 wrap_content 的高度里分配，触摸板还是小的
            binding.getRoot().setLayoutParams(new android.widget.FrameLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    full ? android.view.ViewGroup.LayoutParams.MATCH_PARENT : android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
            android.widget.LinearLayout.LayoutParams bodyParams = (android.widget.LinearLayout.LayoutParams) body.getLayoutParams();
            bodyParams.height = full ? 0 : android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
            bodyParams.weight = full ? 1 : 0;
            body.setLayoutParams(bodyParams);
            rightParams.width = android.view.ViewGroup.LayoutParams.MATCH_PARENT;
            rightParams.weight = 0;
            rightParams.setMarginStart(0);
            binding.rowSecond.setOrientation(android.widget.LinearLayout.HORIZONTAL);
            binding.rowFirst.setOrientation(android.widget.LinearLayout.HORIZONTAL);
            moveInputBack();
            moveFirstRowIn();
            moveMediaRowIn();
        }
        // 触摸板铺满整屏时，只有最外层面板留 5dp 内边距，画面容器本身不留任何内外距
        boolean edge = !landscape && left.weight == 1;
        int pad = edge ? (int) com.fongmi.android.tv.utils.ResUtil.dp2px(5) : (int) com.fongmi.android.tv.utils.ResUtil.dp2px(landscape ? 6 : 16);
        int padBottom = edge ? (int) com.fongmi.android.tv.utils.ResUtil.dp2px(5) : (int) com.fongmi.android.tv.utils.ResUtil.dp2px(16);
        left.topMargin = edge ? 0 : (int) com.fongmi.android.tv.utils.ResUtil.dp2px(8);
        left.bottomMargin = edge ? 0 : left.bottomMargin;
        if (edge) {
            // 镜像套了两层容器（padWrap + pad），两层的内边距和外边距都要清零，任何一层留着都贴不了边
            left.setMarginStart(0);
            left.setMarginEnd(0);
            binding.padWrap.setPadding(0, 0, 0, 0);
            binding.pad.setPadding(0, 0, 0, 0);
            android.view.ViewGroup.LayoutParams inner = binding.pad.getLayoutParams();
            if (inner instanceof android.view.ViewGroup.MarginLayoutParams) {
                android.view.ViewGroup.MarginLayoutParams innerMargin = (android.view.ViewGroup.MarginLayoutParams) inner;
                innerMargin.setMarginStart(0);
                innerMargin.setMarginEnd(0);
                innerMargin.topMargin = 0;
                innerMargin.bottomMargin = 0;
            }
        }
        binding.getRoot().setPadding(pad, binding.getRoot().getPaddingTop(), pad, padBottom);
        binding.padWrap.setLayoutParams(left);
        android.view.ViewGroup.LayoutParams padParams = binding.pad.getLayoutParams();
        if (padParams != null) {
            boolean full = !landscape && left.weight == 1;
            int want = full ? android.view.ViewGroup.LayoutParams.MATCH_PARENT : (int) com.fongmi.android.tv.utils.ResUtil.dp2px(190);
            if (padParams.height != want) {
                padParams.height = want;
                binding.pad.setLayoutParams(padParams);
            }
        }
        right.setLayoutParams(rightParams);
        // rowFirst（返回/菜单/首页）永远是横排：竖屏在方向盘下面，横屏铺在画面下方
        stackButtons(binding.rowFirst, false, 38, 6);
        stackButtons(binding.rowSecond, landscape, 38, 6);
        applyWindowWidth(landscape);
        if (lastFrameW > 0 && lastFrameH > 0) binding.pad.post(() -> applyPadRatio(lastFrameW, lastFrameH));
    }

    /** 横屏时「返回/菜单/首页」铺到画面正下方一整行，右侧窄栏只留四个指令按钮。 */
    private void moveFirstRowOut() {
        android.view.ViewGroup parent = (android.view.ViewGroup) binding.rowFirst.getParent();
        if (parent == null || parent.getId() == R.id.rootVoice) return;
        parent.removeView(binding.rowFirst);
        binding.rowFirst.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        android.widget.LinearLayout.LayoutParams params = new android.widget.LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = (int) com.fongmi.android.tv.utils.ResUtil.dp2px(8);
        int index = binding.getRoot().indexOfChild(binding.sheetHandle);
        binding.getRoot().addView(binding.rowFirst, index < 0 ? binding.getRoot().getChildCount() : index, params);
    }

    /** 横屏时媒体行也跟着铺到画面下方，位于返回行之上。 */
    private void moveMediaRowOut() {
        android.view.ViewGroup parent = (android.view.ViewGroup) binding.rowMedia.getParent();
        if (parent == null || parent.getId() == R.id.rootVoice) return;
        parent.removeView(binding.rowMedia);
        android.widget.LinearLayout.LayoutParams params = new android.widget.LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = (int) com.fongmi.android.tv.utils.ResUtil.dp2px(6);
        int index = binding.getRoot().indexOfChild(binding.sheetHandle);
        binding.getRoot().addView(binding.rowMedia, index < 0 ? binding.getRoot().getChildCount() : index, params);
    }

    /** 竖屏时媒体行放回按键区，排在返回行下面。 */
    private void moveMediaRowIn() {
        android.view.ViewGroup parent = (android.view.ViewGroup) binding.rowMedia.getParent();
        if (parent == binding.keyArea) return;
        if (parent != null) parent.removeView(binding.rowMedia);
        android.widget.LinearLayout.LayoutParams params = new android.widget.LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = (int) com.fongmi.android.tv.utils.ResUtil.dp2px(6);
        binding.keyArea.addView(binding.rowMedia, binding.keyArea.getChildCount(), params);
    }

    /** 竖屏时放回按键区（方向盘下面）。 */
    private void moveFirstRowIn() {
        android.view.ViewGroup parent = (android.view.ViewGroup) binding.rowFirst.getParent();
        if (parent == binding.keyArea) return;
        if (parent != null) parent.removeView(binding.rowFirst);
        android.widget.LinearLayout.LayoutParams params = new android.widget.LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = (int) com.fongmi.android.tv.utils.ResUtil.dp2px(8);
        binding.keyArea.addView(binding.rowFirst, binding.keyArea.getChildCount(), params);
    }

    /** 横屏时输入框挪到面板最底下一整行，右侧窄栏只留四个按钮。 */
    private void moveInputToRoot() {
        android.view.ViewGroup parent = (android.view.ViewGroup) binding.input.getParent();
        if (parent instanceof android.widget.LinearLayout && parent.getId() == R.id.rootVoice) return;
        if (parent == null) return;
        parent.removeView(binding.input);
        android.widget.LinearLayout root = binding.getRoot();
        android.widget.LinearLayout.LayoutParams params = new android.widget.LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = (int) com.fongmi.android.tv.utils.ResUtil.dp2px(8);
        root.addView(binding.input, root.getChildCount(), params);
    }

    /** 竖排时把输入框放回右栏（方向盘下面）。 */
    private void moveInputBack() {
        android.view.ViewGroup parent = (android.view.ViewGroup) binding.input.getParent();
        if (parent == binding.rightSide) return;
        if (parent != null) parent.removeView(binding.input);
        android.widget.LinearLayout.LayoutParams params = new android.widget.LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = (int) com.fongmi.android.tv.utils.ResUtil.dp2px(10);
        binding.rightSide.addView(binding.input, Math.min(1, binding.rightSide.getChildCount()), params);
    }

    /** 一排按钮在横屏窄栏里要竖着堆，否则三个按钮挤成一条看不到字。 */
    private void stackButtons(android.widget.LinearLayout row, boolean stack) {
        stackButtons(row, stack, 38, 6);
    }

    private void stackButtons(android.widget.LinearLayout row, boolean stack, int heightDp, int gapDp) {
        int gap = (int) com.fongmi.android.tv.utils.ResUtil.dp2px(gapDp);
        for (int i = 0; i < row.getChildCount(); i++) {
            android.view.View child = row.getChildAt(i);
            android.widget.LinearLayout.LayoutParams params = (android.widget.LinearLayout.LayoutParams) child.getLayoutParams();
            if (stack) {
                params.width = android.widget.LinearLayout.LayoutParams.MATCH_PARENT;
                params.height = (int) com.fongmi.android.tv.utils.ResUtil.dp2px(36);
                params.weight = 0;
                params.topMargin = i == 0 ? 0 : gap;
                params.bottomMargin = 0;
                params.setMarginStart(0);
                params.setMarginEnd(0);
            } else {
                params.width = 0;
                params.weight = 1;
                params.height = (int) com.fongmi.android.tv.utils.ResUtil.dp2px(38);
                params.topMargin = 0;
                params.setMarginStart(i == 0 ? 0 : (int) com.fongmi.android.tv.utils.ResUtil.dp2px(2));
                params.setMarginEnd(i == row.getChildCount() - 1 ? 0 : (int) com.fongmi.android.tv.utils.ResUtil.dp2px(2));
            }
            child.setLayoutParams(params);
        }
    }

    /** 横屏面板要更宽，否则画面太小；尺寸变了之后把窗口重新摆一次。 */
    private void applyWindowWidth(boolean landscape) {
        android.app.Dialog dialog = getDialog();
        if (dialog == null || dialog.getWindow() == null || binding == null) return;
        android.content.res.Resources resources = safeResources();
        if (resources == null) return;
        int screen = resources.getDisplayMetrics().widthPixels;
        boolean padVisible = binding.pad.getVisibility() == android.view.View.VISIBLE;
        if (padVisible && !landscape) {
            // 触摸板模式直接全屏：不然面板只有一条，画面再等比也大不了
            android.view.Window window = dialog.getWindow();
            winWidth = screen;
            winX = 0;
            winY = 0;
            window.setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT);
            android.view.WindowManager.LayoutParams attributes = window.getAttributes();
            attributes.gravity = android.view.Gravity.TOP | android.view.Gravity.START;
            attributes.x = 0;
            attributes.y = 0;
            window.setAttributes(attributes);
            return;
        }
        int width;
        if (landscape) {
            width = screen;
        } else if (padVisible) {
            // 触摸板要看画面：面板撑到屏幕宽（左右各留 6dp）
            width = screen - (int) com.fongmi.android.tv.utils.ResUtil.dp2px(12);
        } else {
            width = Math.min((int) com.fongmi.android.tv.utils.ResUtil.dp2px(252), screen - (int) com.fongmi.android.tv.utils.ResUtil.dp2px(24));
        }
        winWidth = width;
        dialog.getWindow().setLayout(winWidth, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        if (landscape) {
            winX = 0;
        } else if (padVisible) {
            winX = Math.max(0, (screen - winWidth) / 2);
        } else {
            // 方向键形态缩到右下角：右边留 12dp，纵向交给 moveWindow 贴底
            winX = Math.max(0, screen - winWidth - (int) com.fongmi.android.tv.utils.ResUtil.dp2px(12));
            winY = resources.getDisplayMetrics().heightPixels;
        }
        binding.getRoot().post(() -> moveWindow(winX, winY, binding.getRoot().getHeight()));
    }

    /** 触摸板就是远程画面的实时缩略图：直接点/拖/长按画面，等于在对端屏幕上操作。 */
    private void setupPad() {
        binding.pad.setBackground(null);
        binding.padShot.setBackground(null);
        // 手动矩阵只按"算的时候"的尺寸生效：面板展开、折叠态切换会让 padShot 变宽变高，
        // 尺寸变了必须按新尺寸重算，否则画面还按旧尺寸缩放并偏在一侧，点哪都错位
        binding.padShot.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) redrawShotMatrix();
        });
        binding.padShot.setOnTouchListener((view, event) -> {
            String target = Prefers.getString(KEY_TARGET, "");
            if (TextUtils.isEmpty(target) || binding.padShot.getWidth() <= 0 || binding.padShot.getHeight() <= 0) return false;
            int[] rect = imageRect();
            // 点到画面外的黑边就不发：以前会把 x/y 夹到 0 或 1000，
            // 等于点了远端画面最边上的控件（点标题却切了筛选，就是这么来的）
            if (rect[2] > 0 && rect[3] > 0) {
                float rawU = (event.getX() - rect[0]) / rect[2];
                float rawV = (event.getY() - rect[1]) / rect[3];
                if (rawU < -0.02f || rawU > 1.02f || rawV < -0.02f || rawV > 1.02f) return false;
            }
            float u = rect[2] <= 0 ? 0f : (event.getX() - rect[0]) / rect[2];
            float v = rect[3] <= 0 ? 0f : (event.getY() - rect[1]) / rect[3];
            int x;
            int y;
            if (padRotate()) {
                // 画面顺时针转了 90°：显示上的"右"对应原图的"下"，显示上的"下"对应原图的"左"
                x = clampNorm(v * 1000f);
                y = clampNorm((1f - u) * 1000f);
            } else {
                x = clampNorm(u * 1000f);
                y = clampNorm(v * 1000f);
            }
            // 滑动一律发真实触摸：服务端会判断落点是不是焦点式视频列表，
            // 只有那种列表（首页/Vod/收藏/历史）才转成方向键步进，其它页面照常滚动。
            switch (event.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    hideHint();
                    pendingMoves.clear();
                    lastFlushAt = 0;
                    sendTouch(target, x, y, 0); // 按下不松 = 长按
                    return true;
                case android.view.MotionEvent.ACTION_MOVE: {
                    // 一次请求能带好几个点：攒一小批再发，服务端在本机按 8ms 间隔逐点补发，
                    // 比"每帧一个 HTTP 请求"顺太多（网络一慢整段手势就断成几截）
                    pendingMoves.add(new int[]{x, y});
                    long now = android.os.SystemClock.uptimeMillis();
                    if (pendingMoves.size() >= 5 || now - lastFlushAt >= 45) flushMoves(target);
                    return true;
                }
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL:
                    flushMoves(target); // 收尾这一批，别把最后一段路丢掉
                    sendTouch(target, x, y, 2);
                    pullFrame(); // 操作完立刻刷新一帧
                    return true;
                default:
                    return false;
            }
        });
    }

    /** 本机当前的屏幕方向。 */
    private String localOrientation() {
        try {
            android.content.res.Resources resources = binding != null ? binding.getRoot().getResources() : getResources();
            return resources.getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT ? "portrait" : "landscape";
        } catch (Throwable ignored) {
            return "portrait";
        }
    }

    /**
     * 远端画面是横的、本机是竖屏时，把镜像旋转 90° 铺进竖屏（不然横画面在竖屏里只能很小）。
     * 只看方向，不看端类型：电视和手机对端一个规则。旋转后触摸坐标要跟着换算（见 setupPad）。
     */
    private boolean padRotate() {
        if (binding == null) return false;
        if (!"landscape".equals(targetOrientation)) return false;
        try {
            android.content.res.Configuration config = binding.getRoot().getResources().getConfiguration();
            return config.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 画面在触摸板里实际绘制出来的矩形（fitCenter 会留白，留白不算触摸区）。 */
    private int[] imageRect() {
        if (binding == null) return new int[]{0, 0, 0, 0};
        int vw = binding.padShot.getWidth();
        int vh = binding.padShot.getHeight();
        int fw = lastFrameW > 0 ? lastFrameW : vw;
        int fh = lastFrameH > 0 ? lastFrameH : vh;
        if (vw <= 0 || vh <= 0 || fw <= 0 || fh <= 0) return new int[]{0, 0, Math.max(1, vw), Math.max(1, vh)};
        float scale;
        int w;
        int h;
        if (padRotate()) {
            // 旋转 90° 后画面的宽高互换
            scale = Math.min(vw / (float) fh, vh / (float) fw);
            w = Math.round(fh * scale);
            h = Math.round(fw * scale);
        } else {
            scale = Math.min(vw / (float) fw, vh / (float) fh);
            w = Math.round(fw * scale);
            h = Math.round(fh * scale);
        }
        return new int[]{(vw - w) / 2, (vh - h) / 2, Math.max(1, w), Math.max(1, h)};
    }

    /** 像素 → 0~1000 的归一化坐标（对端按自己屏幕尺寸换算回像素）。 */
    private int clampNorm(float value) {
        return Math.max(0, Math.min(1000, (int) value));
    }

    private int normalize(float value, int size) {
        if (size <= 0) return 0;
        int result = (int) (value * 1000f / size);
        return Math.max(0, Math.min(1000, result));
    }

    private void hideHint() {
        if (binding != null && binding.padHint.getVisibility() != android.view.View.GONE) binding.padHint.setVisibility(android.view.View.GONE);
    }

    /** 是否在拉画面：只有触摸板可见时才拉，省带宽。 */
    private final Runnable frameTick = new Runnable() {
        @Override
        public void run() {
            pullFrame();
            if (handler != null) handler.postDelayed(this, 350);
        }
    };

    /** 换了目标设备：旧画面立刻丢掉，重新问端类型并按新设备拉帧。 */
    private void resetFrames(String target) {
        lastFrameW = 0;
        lastFrameH = 0;
        targetOrientation = "landscape";
        targetType = "tv";
        frameBusy = false;
        frameStuck = 0;
        lastFrameSeq = -1;
        stopFrames();
        if (binding == null) return;
        binding.padShot.setImageBitmap(null);
        binding.padHint.setVisibility(android.view.View.VISIBLE);
        probeType(target);
        if (binding.pad.getVisibility() == android.view.View.VISIBLE) startFrames();
        else {
            applyRemoteUi();
            if (binding.pad.getVisibility() == android.view.View.VISIBLE) startFrames();
        }
    }

    private void startFrames() {
        handler.removeCallbacks(frameTick);
        handler.post(frameTick);
    }

    private void stopFrames() {
        handler.removeCallbacks(frameTick);
        frameBusy = false;
    }

    private void pullFrame() {
        String target = Prefers.getString(KEY_TARGET, "");
        if (TextUtils.isEmpty(target) || binding == null || binding.pad.getVisibility() != android.view.View.VISIBLE) return;
        // 上一帧还在路上就别再排：离线的设备每次要等超时，排多了画面半天出不来
        if (frameBusy) return;
        frameBusy = true;
        final long started = android.os.SystemClock.uptimeMillis();
        runFrame(() -> {
            Frame frame = shot(target);
            long cost = android.os.SystemClock.uptimeMillis() - started;
            handler.post(() -> {
                frameBusy = false;
                if (frame == null) markFrameMissing(cost, "取不到画面");
                else showFrame(frame, cost);
            });
        });
    }

    private void showFrame(Frame frame, long cost) {
        // 电视端抓帧是"一次只抓一帧、抓不出来就回上一帧"：序号没变 / 带 Stale 头都说明这不是新画面
        boolean same = frame.seq > 0 && frame.seq == lastFrameSeq;
        if (frame.stale || same) {
            markFrameMissing(cost, same ? "画面未更新" : "电视端回的是缓存帧");
            return;
        }
        android.graphics.Bitmap bitmap = android.graphics.BitmapFactory.decodeByteArray(frame.data, 0, frame.data.length);
        if (bitmap == null || binding == null) {
            markFrameMissing(cost, "画面解码失败");
            return;
        }
        if (frameStuck > 0) {
            com.github.catvod.crawler.DebugLogStore.add("voice", "画面恢复更新：停滞 " + frameStuck + " 帧，seq=" + frame.seq + " 耗时=" + cost + "ms");
            frameStuck = 0;
        }
        lastFrameSeq = frame.seq;
        binding.padShot.setImageBitmap(bitmap);
        hideHint();   // 画到了就把提示文字收掉，别再压在画面上
        applyShotMatrix(bitmap);
        if (frame.width > 0 && frame.height > 0) {
            lastFrameW = frame.width;
            lastFrameH = frame.height;
            applyPadRatio(frame.width, frame.height);
        }
    }

    /**
     * 画面没拿到 / 拿到的还是上一帧：连续几次就把旧画面清掉并提示，别让用户对着冻住的图干瞪眼。
     * 以前这里什么都不做，旧的 Bitmap 会一直留在 ImageView 上，看着就像"遥控器卡死了"。
     */
    private void markFrameMissing(long cost, String reason) {
        // 不按帧写日志（抓帧 3 次/秒会把日志刷成流水），只在"开始卡住"和"卡到清图"各记一行。
        // 这两行是判断"画面为什么不动"的关键：是电视端回了缓存帧，还是序号没变。
        frameStuck++;
        if (frameStuck == 1) {
            com.github.catvod.crawler.DebugLogStore.add("voice", "画面不再更新：" + reason + "（seq=" + lastFrameSeq + "，耗时=" + cost + "ms）");
        }
        if (frameStuck < 6 || binding == null) return;
        com.github.catvod.crawler.DebugLogStore.add("voice", "画面停滞 " + frameStuck + " 帧：" + reason);
        binding.padShot.setImageBitmap(null);
        binding.padHint.setText("画面未更新，正在重试…");
        binding.padHint.setVisibility(android.view.View.VISIBLE);
    }

    /** 用当前 drawable 和当前控件尺寸重算矩阵（尺寸变化、比例变化都走这里）。 */
    private String lastSizeTag;

    private void redrawShotMatrix() {
        if (binding == null) return;
        android.graphics.drawable.Drawable drawable = binding.padShot.getDrawable();
        if (drawable instanceof android.graphics.drawable.BitmapDrawable) {
            android.graphics.Bitmap bitmap = ((android.graphics.drawable.BitmapDrawable) drawable).getBitmap();
            if (bitmap != null) applyShotMatrix(bitmap);
        }
    }

    /** 按当前是否旋转，给 ImageView 一个"旋转 90° + 等比缩放居中"的矩阵。 */
    private void applyShotMatrix(android.graphics.Bitmap bitmap) {
        if (binding == null || bitmap == null) return;
        android.widget.ImageView view = binding.padShot;
        int vw = view.getWidth();
        int vh = view.getHeight();
        int bw = bitmap.getWidth();
        int bh = bitmap.getHeight();
        if (vw <= 0 || vh <= 0 || bw <= 0 || bh <= 0) return;
        // 画面绘制用的就是 padShot 自己的宽高：它没铺满外层 pad 时，缩放和居中都会按偏小的尺寸算，
        // 画面就整体偏在一侧。这里发现差值就强行铺满，并记一行实测尺寸便于核对。
        int padW = binding.pad.getWidth();
        int padH = binding.pad.getHeight();
        boolean fixW = padW > vw + 4;
        boolean fixH = padH > vh + 4;
        if (fixW || fixH) {
            android.view.ViewGroup.LayoutParams lp = view.getLayoutParams();
            if (lp != null) {
                boolean changed = false;
                if (fixW && lp.width != android.view.ViewGroup.LayoutParams.MATCH_PARENT) {
                    lp.width = android.view.ViewGroup.LayoutParams.MATCH_PARENT;
                    changed = true;
                }
                if (fixH && lp.height != android.view.ViewGroup.LayoutParams.MATCH_PARENT) {
                    lp.height = android.view.ViewGroup.LayoutParams.MATCH_PARENT;
                    changed = true;
                }
                if (changed) view.setLayoutParams(lp);
            }
        }
        String sizeTag = vw + "x" + vh + "/pad" + padW + "x" + padH + "/root" + binding.getRoot().getWidth() + "x" + binding.getRoot().getHeight();
        if (!sizeTag.equals(lastSizeTag)) {
            lastSizeTag = sizeTag;
            com.github.catvod.crawler.DebugLogStore.add("voice", "画面尺寸 view=" + sizeTag + " 帧=" + bw + "x" + bh);
        }
        if (!padRotate()) {
            view.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            view.setImageMatrix(null);
            return;
        }
        // MATRIX 模式不会自己重置 drawable 边界：之前按 fitCenter 铺过一次的旧边界还在，
        // 矩阵却按原始帧尺寸算，旋转后的画面就会整体偏移。这里先把边界钉回帧尺寸。
        android.graphics.drawable.Drawable drawable = view.getDrawable();
        if (drawable != null) drawable.setBounds(0, 0, bw, bh);
        view.setScaleType(android.widget.ImageView.ScaleType.MATRIX);
        float scale = Math.min(vw / (float) bh, vh / (float) bw);
        android.graphics.Matrix matrix = new android.graphics.Matrix();
        matrix.postRotate(90, bw / 2f, bh / 2f);
        matrix.postScale(scale, scale, bw / 2f, bh / 2f);
        matrix.postTranslate((vw - bw) / 2f, (vh - bh) / 2f);
        view.setImageMatrix(matrix);
    }

    /** Fragment 可能已经 detach，取 Resources 一律走这里，拿不到就返回 null 让调用方跳过。 */
    private android.content.res.Resources safeResources() {
        try {
            if (binding != null) return binding.getRoot().getResources();
            return getResources();
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** 面板高度按远程画面的宽高比走，画面不拉伸，横向/纵向自动跟着变。 */
    private void applyPadRatio(int width, int height) {
        if (binding == null) return;
        android.view.ViewGroup.LayoutParams padParams = binding.pad.getLayoutParams();
        // 触摸板已经撑满剩余空间时不再按比例算高度（fitCenter 保持比例就够了）
        if (padParams != null && padParams.height == android.view.ViewGroup.LayoutParams.MATCH_PARENT) return;
        android.content.res.Resources resources = safeResources();
        if (resources == null || width <= 0 || height <= 0) return;
        int padWidth = binding.pad.getWidth();
        if (padWidth <= 0) padWidth = (int) (com.fongmi.android.tv.utils.ResUtil.dp2px(252) - com.fongmi.android.tv.utils.ResUtil.dp2px(32));
        int target = Math.round(padWidth * (padRotate() ? (width / (float) height) : (height / (float) width)));
        int min = (int) com.fongmi.android.tv.utils.ResUtil.dp2px(90);
        int max = (int) (resources.getDisplayMetrics().heightPixels * (padRotate() ? 0.46f : 0.55f));
        target = Math.max(min, Math.min(max, target));
        android.view.ViewGroup.LayoutParams params = binding.pad.getLayoutParams();
        if (params != null && params.height != target) {
            params.height = target;
            binding.pad.setLayoutParams(params);
            binding.pad.post(() -> {
                if (binding == null) return;
                android.graphics.drawable.Drawable drawable = binding.padShot.getDrawable();
                if (drawable instanceof android.graphics.drawable.BitmapDrawable) applyShotMatrix(((android.graphics.drawable.BitmapDrawable) drawable).getBitmap());
            });
        }
    }

    private Frame shot(String target) {
        HttpURLConnection connection = null;
        try {
            String url = target + "/voice?cmd=shot" + selfParam(target) + deviceParam(target) + (TextUtils.isEmpty(token(target)) ? "" : "&token=" + token(target));
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setUseCaches(false);
            connection.setConnectTimeout(1200);
            // 电视端抓帧最多等 900ms 就回上一帧，读超时压到 2s：一帧卡住不该拖住后面好几帧
            connection.setReadTimeout(2000);
            if (connection.getResponseCode() != 200) return null;
            int width = parseInt(connection.getHeaderField("X-Frame-W"));
            int height = parseInt(connection.getHeaderField("X-Frame-H"));
            int seq = parseInt(connection.getHeaderField("X-Frame-Seq"));
            boolean stale = "1".equals(connection.getHeaderField("X-Frame-Stale"));
            byte[] data = readBytes(connection.getInputStream());
            return data.length == 0 ? null : new Frame(data, width, height, seq, stale);
        } catch (Exception e) {
            return null;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private int parseInt(String value) {
        try {
            return Integer.parseInt(value);
        } catch (Exception e) {
            return 0;
        }
    }

    private byte[] readBytes(InputStream stream) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int read;
        while ((read = stream.read(buffer)) > 0) output.write(buffer, 0, read);
        return output.toByteArray();
    }

    private record Frame(byte[] data, int width, int height, int seq, boolean stale) {
    }

    /** 把攒下来的移动点一次性发过去；服务端会按 8ms 间隔逐点重放。 */
    private void flushMoves(String target) {
        if (pendingMoves.isEmpty()) return;
        StringBuilder path = new StringBuilder();
        int lastX = 0;
        int lastY = 0;
        for (int[] point : pendingMoves) {
            if (path.length() > 0) path.append(';');
            path.append(point[0]).append(',').append(point[1]);
            lastX = point[0];
            lastY = point[1];
        }
        pendingMoves.clear();
        lastFlushAt = android.os.SystemClock.uptimeMillis();
        final int x = lastX;
        final int y = lastY;
        final String batch = path.toString();
        run(() -> request(target, "cmd=touch&x=" + x + "&y=" + y + "&a=1&path=" + batch + selfParam(target), token(target)));
    }

    private void sendTouch(String target, int x, int y, int action) {
        run(() -> request(target, "cmd=touch&x=" + x + "&y=" + y + "&a=" + action + selfParam(target), token(target)));
    }

    private String keyName(String key) {
        return switch (key) {
            case "up" -> str(R.string.voice_remote_up);
            case "down" -> str(R.string.voice_remote_down);
            case "left" -> str(R.string.voice_remote_left);
            case "right" -> str(R.string.voice_remote_right);
            case "ok" -> str(R.string.voice_remote_ok);
            case "menu" -> str(R.string.voice_remote_menu);
            case "back" -> str(R.string.voice_remote_back);
            case "home" -> str(R.string.voice_remote_home);
            default -> key;
        };
    }

    /** 打开面板后的自动流程：有目标就直接等说话，没有目标先选设备。 */
    private void autoStart() {
        if (binding == null || !isAdded()) return;
        // 打开遥控器不再自动开麦，先连上设备并显示当前连接的是谁
        updateStatus();
        autoConnect();
    }

    /** 当前目标在线就直连；不在线（或本来是本机）就去挑一台在线已绑定的远程设备，没得挑才用本机。 */
    private void autoConnect() {
        String current = Prefers.getString(KEY_TARGET, "");
        if (!TextUtils.isEmpty(current) && !isLocal(current)) {
            run(() -> {
                Result result = ping(current);
                boolean online = result.code == 200 && result.body != null && result.body.startsWith("webhtv-voice:");
                handler.post(() -> {
                    if (binding == null || !isAdded()) return;
                    if (online) probeType(current);
                    else pickOnlineDevice();
                });
            });
            return;
        }
        pickOnlineDevice();
    }

    private void pickOnlineDevice() {
        final java.util.List<String> candidates = new java.util.ArrayList<>();
        org.json.JSONObject object = store();
        java.util.Iterator<String> keys = object.keys();
        while (keys.hasNext()) {
            String host = keys.next();
            org.json.JSONObject item = object.optJSONObject(host);
            if (item == null) continue;
            String url = item.optString("url", "");
            if (TextUtils.isEmpty(url)) url = "http://" + host + ":9978";
            if (isSelf(url)) continue;
            candidates.add(url);
        }
        if (candidates.isEmpty()) {
            fallbackLocal();
            return;
        }
        run(() -> {
            // 并发探活：全部一起问，900ms 超时，比逐台等 4 秒快一个数量级
            final java.util.concurrent.atomic.AtomicReference<String> found = new java.util.concurrent.atomic.AtomicReference<>();
            java.util.List<Thread> threads = new java.util.ArrayList<>();
            for (String url : candidates) {
                Thread thread = new Thread(() -> {
                    if (found.get() != null) return;
                    Result result = ping(url);
                    if (result.code == 200 && result.body != null && result.body.startsWith("webhtv-voice:")) found.compareAndSet(null, url);
                });
                thread.setDaemon(true);
                threads.add(thread);
                thread.start();
            }
            for (Thread thread : threads) {
                try {
                    thread.join(1200);
                } catch (InterruptedException ignored) {
                }
            }
            final String target = found.get();
            handler.post(() -> {
                if (binding == null || !isAdded()) return;
                if (target == null) {
                    fallbackLocal();
                    return;
                }
                Prefers.put(KEY_TARGET, target);
                resetFrames(target);
                updateStatus();
            });
        });
    }

    private void fallbackLocal() {
        String local = localTarget();
        if (TextUtils.isEmpty(local)) {
            updateStatus();
            return;
        }
        Prefers.put(KEY_TARGET, local);
        resetFrames(local);
        updateStatus();
    }

    /** 本机（这台手机自己）：127.0.0.1 走本机服务，令牌直接取本地令牌，不需要配对。 */
    /** 控制本机时要告诉服务端：绕过遥控器自己的窗口，否则按键和截图都在操作面板本身。 */
    private String selfParam(String target) {
        return isLocal(target) ? "&self=1" : "";
    }

    private boolean isLocal(String target) {
        return target != null && (target.contains("127.0.0.1") || target.contains("localhost"));
    }

    private String token(String target) {
        if (isLocal(target)) return ServerToken.get();
        // 局域网配对各下发的语音令牌优先：配对过的设备直接发指令，不再弹“允许语音控制”。
        String paired = VoicePairTokens.get(target);
        if (!TextUtils.isEmpty(paired)) return paired;
        return tokenOf(target);
    }

    /** 非本机请求带上本机设备号，服务端据此找到该设备被配对时下发的语音令牌。 */
    private String deviceParam(String target) {
        return isLocal(target) ? "" : "&device=" + Device.identityUuid();
    }

    // ---------------------------------------------------------------- 设备库

    private org.json.JSONObject store() {
        try {
            return new org.json.JSONObject(Prefers.getString(KEY_STORE, "{}"));
        } catch (Exception e) {
            return new org.json.JSONObject();
        }
    }

    private void saveStore(org.json.JSONObject object) {
        Prefers.put(KEY_STORE, object.toString());
    }

    /** 设备库按 IP 记（端口会变，换端口不用重新配对），值里同时存最近一次用到的 url。 */
    private String hostOf(String url) {
        String host = url == null ? "" : url.replace("http://", "").replace("https://", "");
        int index = host.indexOf(':');
        if (index >= 0) host = host.substring(0, index);
        index = host.indexOf('/');
        if (index >= 0) host = host.substring(0, index);
        return host.trim();
    }

    private void remember(String url, String name, String token) {
        String host = hostOf(url);
        if (TextUtils.isEmpty(host) || isLocal(url)) return;
        try {
            org.json.JSONObject object = store();
            // 老版本按完整 url 存过，迁移一把
            java.util.Iterator<String> keys = object.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                if (key.startsWith("http")) {
                    object.put(hostOf(key), object.opt(key));
                    object.remove(key);
                }
            }
            org.json.JSONObject item = object.optJSONObject(host);
            if (item == null) item = new org.json.JSONObject();
            if (!TextUtils.isEmpty(name)) item.put("name", name);
            if (!TextUtils.isEmpty(token)) item.put("token", token);
            item.put("url", url);
            object.put(host, item);
            saveStore(object);
        } catch (Exception ignored) {
        }
    }

    private String tokenOf(String url) {
        org.json.JSONObject item = store().optJSONObject(hostOf(url));
        return item == null ? "" : item.optString("token", "");
    }

    private String nameOf(String url) {
        org.json.JSONObject item = store().optJSONObject(hostOf(url));
        return item == null ? "" : item.optString("name", "");
    }

    /** 扫描到的地址是不是这台手机自己（取本机所有网卡地址比对）。 */
    private boolean isSelf(String url) {
        String host = url == null ? "" : url.replace("http://", "").replace("https://", "");
        int index = host.indexOf(':');
        if (index >= 0) host = host.substring(0, index);
        if (TextUtils.isEmpty(host)) return false;
        if ("127.0.0.1".equals(host) || "localhost".equals(host)) return true;
        try {
            java.util.Enumeration<java.net.NetworkInterface> interfaces = java.net.NetworkInterface.getNetworkInterfaces();
            while (interfaces != null && interfaces.hasMoreElements()) {
                java.net.NetworkInterface network = interfaces.nextElement();
                if (!network.isUp()) continue;
                java.util.Enumeration<java.net.InetAddress> addresses = network.getInetAddresses();
                while (addresses.hasMoreElements()) {
                    java.net.InetAddress address = addresses.nextElement();
                    if (address.isLoopbackAddress()) continue;
                    if (host.equals(address.getHostAddress())) return true;
                }
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    private String localTarget() {
        int port = Proxy.getPort();
        return port > 0 ? "http://127.0.0.1:" + port : "";
    }

    // ---------------------------------------------------------------- 配对

    /** 新版接收端在 401 里带这个原因：该机还没在「局域网控制授权」里配对，引导用户去对端配对即可。 */
    private boolean needsLanPairing(Result result) {
        return result != null && result.reason != null && result.reason.contains("pair-required");
    }

    /** 电视端弹确认框，用户同意后把令牌交回来并重发一次刚才的命令。 */
    private void pair(String target, String text) {
        show(R.string.voice_overlay_pairing);
        run(() -> {
            Result result = request(target, "cmd=pair", "");
            handler.post(() -> {
                if (result.code == 200 && !TextUtils.isEmpty(result.body)) {
                    remember(target, nameOf(target), result.body);
                    show(R.string.voice_overlay_paired);
                    if (!TextUtils.isEmpty(text)) send(text);
                } else {
                    show(str(R.string.voice_overlay_pair_failed, result.body == null ? String.valueOf(result.code) : result.body));
                }
            });
        });
    }

    // ---------------------------------------------------------------- 设备

    private void chooseDevice() {
        if (getActivity() == null || binding == null) return;
        devices.clear();
        // 先放已绑定的（历史配对过的），再等扫描结果补充
        org.json.JSONObject object = store();
        java.util.Iterator<String> keys = object.keys();
        while (keys.hasNext()) {
            String host = keys.next();
            org.json.JSONObject item = object.optJSONObject(host);
            if (item == null) continue;
            String url = item.optString("url", "");
            if (TextUtils.isEmpty(url)) url = "http://" + host + ":9978";
            devices.put(url, item.optString("name", ""));
        }
        startDiscovery();
        show(R.string.voice_overlay_scanning, devices.size());
        handler.postDelayed(() -> {
            stopDiscovery();
            if (!isAdded() || binding == null) return;
            showDeviceList();
        }, 1500);
    }

    private void showDeviceList() {
        String local = localTarget();
        List<String> labels = new ArrayList<>();
        List<String> targets = new ArrayList<>();
        List<String> names = new ArrayList<>();
        if (!TextUtils.isEmpty(local)) {
            labels.add(str(R.string.voice_overlay_local));
            targets.add(local);
            names.add(str(R.string.voice_overlay_local));
        }
        for (Map.Entry<String, String> entry : devices.entrySet()) {
            String name = TextUtils.isEmpty(entry.getValue()) ? nameOf(entry.getKey()) : entry.getValue();
            labels.add(deviceLabel(name, entry.getKey()));
            targets.add(entry.getKey());
            names.add(name);
        }
        if (labels.isEmpty()) {
            show(R.string.voice_overlay_no_device);
            return;
        }
        // 远程设备探一下在不在线，列表里标出来；本机不用探
        run(() -> {
            java.util.Map<String, Boolean> online = new java.util.HashMap<>();
            for (String target : targets) {
                if (isLocal(target)) continue;
                Result result = request(target, "cmd=ping", "");
                online.put(target, result.code == 200 && result.body != null && result.body.startsWith("webhtv-voice:"));
            }
            handler.post(() -> {
                if (!isAdded() || binding == null) return;
                presentDeviceList(labels, targets, names, online);
            });
        });
    }

    /** 列表文案：当前连接的那台标"已连接"，其它标"已绑定"，都带在线/离线。 */
    private void presentDeviceList(List<String> labels, List<String> targets, List<String> names, java.util.Map<String, Boolean> online) {
        List<String> shown = new ArrayList<>();
        String current = Prefers.getString(KEY_TARGET, "");
        for (int i = 0; i < labels.size(); i++) {
            String target = targets.get(i);
            String label = labels.get(i);
            if (isLocal(target)) {
                shown.add(label);
                continue;
            }
            boolean connected = target.equals(current);
            String state = str(connected ? R.string.voice_device_connected : R.string.voice_device_paired);
            boolean isOnline = Boolean.TRUE.equals(online.get(target));
            state += (isOnline ? str(R.string.voice_device_online) : str(R.string.voice_device_offline));
            shown.add(label + state);
        }
        android.content.Context context = getContext();
        if (context == null) return;
        new AlertDialog.Builder(context)
                .setTitle(R.string.voice_overlay_device)
                .setItems(shown.toArray(new String[0]), (dialog, which) -> {
                    String target = targets.get(which);
                    String name = names.get(which);
                    Prefers.put(KEY_TARGET, target);
                    resetFrames(target);
                    show(str(R.string.voice_overlay_selected, name));
                    if (isLocal(target)) return;
                    remember(target, name, "");
                    probeType(target);
                    // 已绑定的直接复用令牌，不再弹配对
                    if (!TextUtils.isEmpty(tokenOf(target))) return;
                    pair(target, "");
                })
                .setNegativeButton(R.string.dialog_negative, null)
                .show();
    }

    /** 列表项文案：和"一键同步"一致，第一行设备名、第二行 IP:端口。 */
    private String deviceLabel(String name, String url) {
        String host = url.replace("http://", "").replace("https://", "");
        return TextUtils.isEmpty(name) ? host : name + "\n" + host;
    }

    private void startDiscovery() {
        stopDiscovery();
        try {
            discovery = new NsdDeviceDiscovery(this);
            discovery.start();
        } catch (Exception e) {
            discovery = null;
        }
    }

    private void stopDiscovery() {
        if (discovery != null) {
            try {
                discovery.stop();
            } catch (Exception ignored) {
            }
            discovery = null;
        }
    }

    @Override
    public void onServiceFound(String url) {
        onServiceFound("", url);
    }

    @Override
    public void onServiceFound(String name, String url) {
        if (url == null) return;
        if (isSelf(url)) return; // 手机自己也在广播 mDNS，别把自己当可投的电视
        // 同一台设备换了端口：用扫到的新地址覆盖旧条目，令牌按 IP 复用，不需要重新配对
        String host = hostOf(url);
        for (java.util.Iterator<String> iterator = devices.keySet().iterator(); iterator.hasNext(); ) {
            String key = iterator.next();
            if (hostOf(key).equals(host)) iterator.remove();
        }
        devices.put(url, TextUtils.isEmpty(name) ? "" : name);
        remember(url, name, "");
        if (binding != null && devices.size() == 1 && TextUtils.isEmpty(Prefers.getString(KEY_TARGET, ""))) updateStatus();
    }

    // ---------------------------------------------------------------- 语音识别

    private void listen() {
        if (getContext() == null) return;
        if (ContextCompat.checkSelfPermission(getContext(), Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQUEST_MIC);
            return;
        }
        if (!SpeechRecognizer.isRecognitionAvailable(getContext())) {
            show(R.string.voice_overlay_no_asr);
            return;
        }
        releaseRecognizer();
        recognizer = SpeechRecognizer.createSpeechRecognizer(getContext());
        recognizer.setRecognitionListener(this);
        android.content.Intent start = new android.content.Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        start.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        start.putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.CHINA.toString());
        start.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        try {
            recognizer.startListening(start);
            show(R.string.voice_overlay_listening);
        } catch (Exception e) {
            show(R.string.voice_overlay_no_asr);
        }
    }

    private void releaseRecognizer() {
        if (recognizer == null) return;
        try {
            recognizer.cancel();
            recognizer.destroy();
        } catch (Exception ignored) {
        }
        recognizer = null;
    }

    @Override
    public void onReadyForSpeech(android.os.Bundle params) {
    }

    @Override
    public void onBeginningOfSpeech() {
    }

    @Override
    public void onRmsChanged(float rmsdB) {
    }

    @Override
    public void onBufferReceived(byte[] buffer) {
    }

    @Override
    public void onEndOfSpeech() {
    }

    @Override
    public void onError(int error) {
        show(error == SpeechRecognizer.ERROR_NO_MATCH ? R.string.voice_overlay_asr_nomatch
                : error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ? R.string.voice_overlay_asr_permission
                : R.string.voice_overlay_asr_client);
        releaseRecognizer();
    }

    @Override
    public void onResults(android.os.Bundle results) {
        String text = first(results);
        if (!TextUtils.isEmpty(text)) {
            binding.input.setText(text);
            send(text);
        } else {
            show(R.string.voice_overlay_unrecognized);
        }
        releaseRecognizer();
    }

    @Override
    public void onPartialResults(android.os.Bundle partialResults) {
        String text = first(partialResults);
        if (!TextUtils.isEmpty(text)) binding.input.setText(text);
    }

    @Override
    public void onEvent(int eventType, android.os.Bundle params) {
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        if (requestCode != REQUEST_MIC) return;
        if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) listen();
        else show(R.string.voice_overlay_mic_permission);
    }

    private String first(android.os.Bundle bundle) {
        if (bundle == null) return "";
        ArrayList<String> list = bundle.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        return list == null || list.isEmpty() ? "" : list.get(0);
    }

    // ---------------------------------------------------------------- 网络

    /** @param reason 服务端在响应头里给出的附加原因（目前用于“尚未配对，需要去对端授权”）。 */
    private record Result(int code, String body, String reason) {
    }

    /** 探活用：连接 900ms、读取 1200ms 就够，离线的设备立刻失败，不拖着自动切换。 */
    private Result ping(String base) {
        return request(base, "cmd=ping", "", 900, 1200);
    }

    private Result request(String base, String query, String token) {
        return request(base, query, token, 4000, 32000);
    }

    private Result request(String base, String query, String token, int connectMs, int readMs) {
        HttpURLConnection connection = null;
        try {
            String url = base + "/voice?" + query + deviceParam(base) + (TextUtils.isEmpty(token) ? "" : "&token=" + token);
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(connectMs);
            connection.setReadTimeout(readMs);
            connection.setRequestMethod("GET");
            int code = connection.getResponseCode();
            InputStream stream = code >= 200 && code < 300 ? connection.getInputStream() : connection.getErrorStream();
            String body = stream == null ? "" : read(stream);
            String reason = connection.getHeaderField("X-WebHtv-Voice-Reason");
            return new Result(code, body, reason == null ? "" : reason.trim());
        } catch (Exception e) {
            return new Result(-1, e.getMessage(), "");
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private String read(InputStream stream) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[2048];
        int read;
        while ((read = stream.read(buffer)) > 0) output.write(buffer, 0, read);
        return output.toString(StandardCharsets.UTF_8.name()).trim();
    }

    private static String encode(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8);
    }

    private void updateStatus() {
        String target = Prefers.getString(KEY_TARGET, "");
        if (TextUtils.isEmpty(target)) {
            show(R.string.voice_overlay_no_device);
            return;
        }
        String name = isLocal(target) ? str(R.string.voice_overlay_local) : nameOf(target);
        if (TextUtils.isEmpty(name)) name = target;
        show(str(R.string.voice_overlay_connected, name));
    }

    private void show(int resId) {
        if (binding == null) return;
        show(str(resId));
    }

    private void show(int resId, Object... args) {
        if (binding == null) return;
        show(str(resId, args));
    }

    private void show(String text) {
        if (binding == null) return;
        binding.status.setVisibility(View.VISIBLE);
        binding.status.setText(text);
    }
}
