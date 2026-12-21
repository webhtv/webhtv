package com.fongmi.android.tv.ui.activity;

import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.RelativeLayout;

import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.databinding.ActivityHomeBinding;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.theme.ThemeController;
import com.fongmi.android.tv.utils.Util;
import com.fongmi.android.tv.web.WebHomeChrome;
import com.fongmi.android.tv.web.WebHomeChromeOptions;
import com.fongmi.android.tv.web.WebHomeViewport;
import com.google.gson.JsonObject;

final class WebHomeChromeController {

    private static final String STATE_MODE = "webHomeChromeMode";
    private static final String STATE_PREVIOUS_MODE = "webHomeChromePreviousMode";

    interface Host {

        boolean isWebHomeChromeActive();

        void onWebHomeChromeChanged(String mode);

        void onWebHomeViewportChanged(WebHomeViewport viewport);
    }

    private final HomeActivity activity;
    private final ActivityHomeBinding binding;
    private final Host host;
    private final int navigationBaseHeight;
    private WindowInsetsCompat insets;
    private WebHomeChromeOptions options;
    private WebHomeViewport viewport;
    private String mode;
    private String previousMode;
    private int safeBottomMax;

    WebHomeChromeController(HomeActivity activity, ActivityHomeBinding binding, Host host, Bundle savedInstanceState, JsonObject startupChrome) {
        this.activity = activity;
        this.binding = binding;
        this.host = host;
        this.navigationBaseHeight = binding.navigation.getLayoutParams().height;
        if (!Setting.isWebHomeFullscreen()) {
            this.mode = WebHomeChrome.NORMAL;
            this.previousMode = WebHomeChrome.NORMAL;
            this.options = WebHomeChromeOptions.normal();
        } else if (savedInstanceState == null && startupChrome != null) {
            this.options = WebHomeChromeOptions.from(startupChrome, WebHomeChrome.EDGE);
            this.mode = WebHomeChrome.normalize(options.mode, WebHomeChrome.EDGE);
            this.previousMode = WebHomeChrome.IMMERSIVE.equals(mode) ? WebHomeChrome.NORMAL : mode;
        } else {
            this.mode = savedInstanceState == null ? WebHomeChrome.NORMAL : WebHomeChrome.normalize(savedInstanceState.getString(STATE_MODE), WebHomeChrome.NORMAL);
            this.previousMode = savedInstanceState == null ? WebHomeChrome.NORMAL : WebHomeChrome.normalize(savedInstanceState.getString(STATE_PREVIOUS_MODE), WebHomeChrome.NORMAL);
            this.options = WebHomeChromeOptions.from(null, mode);
        }
        this.viewport = WebHomeViewport.EMPTY.withChrome(mode, isImmersive());
        init();
    }

    private void init() {
        binding.getRoot().setFitsSystemWindows(false);
        ViewCompat.setOnApplyWindowInsetsListener(binding.getRoot(), (view, windowInsets) -> {
            insets = windowInsets;
            applyLayout();
            dispatchViewport();
            return windowInsets;
        });
        apply(options);
        ViewCompat.requestApplyInsets(binding.getRoot());
    }

    void save(Bundle outState) {
        outState.putString(STATE_MODE, mode);
        outState.putString(STATE_PREVIOUS_MODE, previousMode);
    }

    void applyDefault(Site site) {
        apply(WebHomeChromeOptions.fromSite(site));
    }

    void applyDefault(JsonObject chrome) {
        apply(WebHomeChromeOptions.from(chrome, WebHomeChrome.EDGE));
    }

    void setChrome(JsonObject payload) {
        apply(WebHomeChromeOptions.from(payload, mode));
    }

    void setLegacyToolbar(boolean visible) {
        apply(visible ? WebHomeChromeOptions.normal() : WebHomeChromeOptions.legacyImmersive());
    }

    void restore() {
        apply(WebHomeChromeOptions.from(null, previousMode));
    }

    void refreshLayout() {
        applySystemBars();
        applyCutoutMode();
        applyLayout();
        dispatchViewport();
    }

    boolean consumeBack() {
        if (!isActive() || !isImmersive()) return false;
        if (WebHomeChromeOptions.RESTORE_NONE.equals(options.restoreAffordance)) return false;
        restore();
        return true;
    }

    void onWindowFocusChanged(boolean hasFocus) {
        if (hasFocus && isActive() && isImmersive()) Util.hideSystemUI(activity);
    }

    void onConfigurationChanged() {
        safeBottomMax = 0;
        ViewCompat.requestApplyInsets(binding.getRoot());
        dispatchViewport();
    }

    void destroy() {
        if (isImmersive()) Util.showSystemUI(activity);
    }

    String getMode() {
        return mode;
    }

    WebHomeViewport getViewport() {
        return viewport;
    }

    private void apply(WebHomeChromeOptions next) {
        if (!Setting.isWebHomeFullscreen()) next = WebHomeChromeOptions.normal();
        String nextMode = WebHomeChrome.normalize(next.mode, WebHomeChrome.NORMAL);
        if (WebHomeChrome.IMMERSIVE.equals(nextMode) && !WebHomeChrome.IMMERSIVE.equals(mode)) previousMode = mode;
        if (!WebHomeChrome.IMMERSIVE.equals(nextMode)) previousMode = nextMode;
        mode = nextMode;
        options = next;
        refreshLayout();
        host.onWebHomeChromeChanged(mode);
    }

    private void applySystemBars() {
        String effectiveMode = effectiveMode();
        WebHomeChromeOptions effectiveOptions = isActive() ? options : WebHomeChromeOptions.normal();
        Window window = activity.getWindow();
        window.setStatusBarColor(effectiveOptions.topScrim);
        window.setNavigationBarColor(effectiveOptions.bottomScrim);
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(window, window.getDecorView());
        controller.setAppearanceLightStatusBars(useDarkIcons(effectiveOptions.statusBarStyle, effectiveOptions.topScrim));
        controller.setAppearanceLightNavigationBars(useDarkIcons(effectiveOptions.navigationBarStyle, effectiveOptions.bottomScrim));
        if (WebHomeChrome.IMMERSIVE.equals(effectiveMode)) Util.hideSystemUI(activity);
        else Util.showSystemUI(activity);
    }

    private void applyCutoutMode() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return;
        WindowManager.LayoutParams params = activity.getWindow().getAttributes();
        params.layoutInDisplayCutoutMode = WebHomeChrome.hidesNativeChrome(effectiveMode()) ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT;
        activity.getWindow().setAttributes(params);
    }

    private void applyLayout() {
        boolean active = isActive();
        boolean normal = !active || WebHomeChrome.NORMAL.equals(mode);
        binding.navigation.setVisibility(normal ? View.VISIBLE : View.GONE);
        WebHomeViewport current = buildViewport();
        int top = normal ? current.getSafeTop() : 0;
        int bottom = normal ? current.getSafeBottom() : 0;
        binding.container.setPadding(0, top, 0, 0);
        binding.navigation.setPadding(0, 0, 0, bottom);
        ViewGroup.LayoutParams params = binding.navigation.getLayoutParams();
        int height = navigationBaseHeight + bottom;
        if (params.height != height) {
            params.height = height;
            binding.navigation.setLayoutParams(params);
        }
        RelativeLayout.LayoutParams container = (RelativeLayout.LayoutParams) binding.container.getLayoutParams();
        if (binding.navigation.getVisibility() == View.VISIBLE) container.addRule(RelativeLayout.ABOVE, binding.navigation.getId());
        else container.removeRule(RelativeLayout.ABOVE);
        binding.container.setLayoutParams(container);
    }

    private void dispatchViewport() {
        viewport = buildViewport();
        host.onWebHomeViewportChanged(viewport);
    }

    private WebHomeViewport buildViewport() {
        String mode = effectiveMode();
        WebHomeViewport current = WebHomeViewport.from(insets, mode, safeBottomMax);
        safeBottomMax = Math.max(safeBottomMax, current.getSafeBottom());
        return WebHomeViewport.from(insets, mode, safeBottomMax);
    }

    private boolean isActive() {
        return host.isWebHomeChromeActive();
    }

    private String effectiveMode() {
        return isActive() ? mode : WebHomeChrome.NORMAL;
    }

    private boolean isImmersive() {
        return WebHomeChrome.IMMERSIVE.equals(mode);
    }

    /**
     * @param scrim 该侧系统栏自身的底色；TRANSPARENT 表示这一侧没有底色、露出来的是下层内容。
     *
     * <p>自动样式此前只按主题明暗取值（浅色主题 → 深色图标），但手机端每个页面底下都铺着
     * 全局壁纸（内置壁纸与用户照片都是深色），系统栏透明时透出的正是这块深色壁纸：
     * 深色图标压在深色壁纸上几乎没有对比度，标题栏文字与图标基本看不见——这与「对话框一
     * 出现就正常」的观感一致（遮罩把壁纸压暗之后对比度才回来）。所以自动样式必须看真正的
     * 底材：**系统栏透明 → 底材是恒暗的壁纸 → 用浅色（白）图标**；只有站点真的给系统栏
     * 涂了不透明底色时，才按主题明暗决定。
     *
     * <p>站点显式声明 light / dark 时不介入：那是站点对自己配色下的明确要求。
     */
    private boolean useDarkIcons(String style, int scrim) {
        if (WebHomeChromeOptions.STYLE_DARK.equals(style)) return true;
        if (WebHomeChromeOptions.STYLE_LIGHT.equals(style)) return false;
        if (Color.alpha(scrim) == 0) return false;
        return !ThemeController.isNight(activity);
    }
}
