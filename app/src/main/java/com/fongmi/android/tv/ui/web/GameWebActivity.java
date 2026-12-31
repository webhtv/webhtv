package com.fongmi.android.tv.ui.web;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.ProgressBar;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.fongmi.android.tv.R;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 实验室：小游戏内置 WebView 容器。
 *
 * 与 WebReaderActivity（加载本地 reader.html 模板渲染 novel:// 数据）不同，
 * 本页直接 loadUrl 远程游戏地址（H5 / 模拟器站），全屏沉浸运行。
 * 卡片 vod_id 内嵌 JSON 的 url / header（含自定义 UA）在此消费。
 */
public class GameWebActivity extends AppCompatActivity {

    public static final String EXTRA_URL = "url";
    public static final String EXTRA_TITLE = "title";
    public static final String EXTRA_UA = "ua";
    public static final String EXTRA_HEADERS = "headers"; // HashMap<String,String> 序列化
    /** 海阔的「在网页里执行这段 JS」：给了它就不 load 远程地址，只在 about:blank 里跑脚本。 */
    public static final String EXTRA_SCRIPT = "script";

    private WebView webView;
    private ProgressBar progress;
    private View loading;
    private String loadUrl = "";
    private String ua = "";
    private Map<String, String> extraHeaders = new HashMap<>();
    private boolean renderedGone;
    /** focus.js 的脚本正文：只在第一次注入时读资产，之后复用。 */
    private String focusJs;
    /** 上面那段脚本是否已经跑过（about:blank 只该跑一次，document.write 不会触发新的 onPageFinished）。 */
    private boolean scriptDone;
    private String script = "";

    public static void start(android.app.Activity activity, String url, String title, String ua, Map<String, String> headers) {
        Intent it = new Intent(activity, GameWebActivity.class);
        it.putExtra(EXTRA_URL, url == null ? "" : url);
        it.putExtra(EXTRA_TITLE, title == null ? "" : title);
        it.putExtra(EXTRA_UA, ua == null ? "" : ua);
        if (headers != null) it.putExtra(EXTRA_HEADERS, new HashMap<>(headers));
        activity.startActivity(it);
    }

    /**
     * 用内置 WebView 执行一段「网页脚本」（海阔的 {@code javascript:document.write(...)}）。
     *
     * <p>规则用它把文章本体写进网页：网易新闻、每日一文的正文都是这个形态，
     * 正文里的视频也要靠真正的网页上下文才能播，所以不能当富文本渲染。
     */
    public static void startScript(android.app.Activity activity, String script, String title) {
        Intent it = new Intent(activity, GameWebActivity.class);
        it.putExtra(EXTRA_SCRIPT, script == null ? "" : script);
        it.putExtra(EXTRA_TITLE, title == null ? "" : title);
        activity.startActivity(it);
    }

    @SuppressLint({"SetJavaScriptEnabled"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_web_reader);
        applyImmersive();

        // 兼容 Android 13+ enableOnBackInvokedCallback：手势/系统返回直接关闭游戏页
        getOnBackPressedDispatcher().addCallback(this, new androidx.activity.OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                finish();
            }
        });

        Intent it = getIntent();
        loadUrl = it.getStringExtra(EXTRA_URL) == null ? "" : it.getStringExtra(EXTRA_URL);
        script = it.getStringExtra(EXTRA_SCRIPT) == null ? "" : it.getStringExtra(EXTRA_SCRIPT);
        ua = it.getStringExtra(EXTRA_UA) == null ? "" : it.getStringExtra(EXTRA_UA);
        String title = it.getStringExtra(EXTRA_TITLE) == null ? "" : it.getStringExtra(EXTRA_TITLE);
        if (!title.isEmpty()) setTitle(title);
        //noinspection unchecked
        Map<String, String> headers = (Map<String, String>) it.getSerializableExtra(EXTRA_HEADERS);
        if (headers != null) extraHeaders.putAll(headers);
        // UA 单独传递优先；否则从 headers 里取
        if (ua.isEmpty() && extraHeaders.containsKey("User-Agent")) ua = extraHeaders.get("User-Agent");

        webView = findViewById(R.id.web_view);
        progress = findViewById(R.id.progress);
        loading = findViewById(R.id.loading);
        webView.setBackgroundColor(0xFF101010);

        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setSupportZoom(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setMediaPlaybackRequiresUserGesture(false); // 游戏音频自动播放
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW); // 禁用混合内容
        }
        if (!ua.isEmpty()) s.setUserAgentString(ua);

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                if (progress != null) {
                    if (newProgress >= 100) progress.setVisibility(View.GONE);
                    else { progress.setVisibility(View.VISIBLE); progress.setProgress(newProgress); }
                }
            }
        });
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                hideLoading();
                if (!script.isEmpty() && !scriptDone) {
                    // 先跑脚本（它 document.write 出来的就是正文），再补遥控焦点：
                    // 焦点要在内容生成之后收集，否则拿到的是空的可聚焦集合。
                    scriptDone = true;
                    String js = script.startsWith("javascript:") ? script.substring("javascript:".length()) : script;
                    try {
                        view.evaluateJavascript(js, value -> injectTvFocus(view));
                        return;
                    } catch (Throwable e) {
                        com.github.catvod.crawler.SpiderDebug.log("hiker", "网页脚本执行失败 err=%s", e.toString());
                    }
                }
                // 电视遥控焦点：与海阔视图同一份脚本（assets/hiker-view/focus.js）。
                // 网页里既没有鼠标也没有 Tab 键，不注入就只能用 WebView 默认的「按方向键滚一屏」，
                // 页内的链接/按钮根本选不到，和海阔视图里同一张网页的手感就是两样。
                injectTvFocus(view);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String target = request.getUrl() == null ? "" : request.getUrl().toString();
                return !isWebUrl(target); // 游戏内网页跳转留在容器，外部 scheme 不交给 WebView
            }

            @Override
            public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                // 游戏页渲染进程崩溃：避免整 app 闪退，直接关闭游戏页
                renderedGone = true;
                Toast.makeText(GameWebActivity.this, "游戏页面已崩溃退出", Toast.LENGTH_SHORT).show();
                finish();
                return true;
            }
        });

        if (!script.isEmpty()) {
            // 只有脚本、没有地址：about:blank 打底，页面就绪后由 onPageFinished 把脚本跑进去
            webView.loadUrl("about:blank");
            return;
        }
        if (!isWebUrl(loadUrl)) {
            Toast.makeText(this, loadUrl.isEmpty() ? "游戏地址为空" : "网页地址无效", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        if (extraHeaders.isEmpty()) webView.loadUrl(loadUrl);
        else webView.loadUrl(loadUrl, extraHeaders);
    }

    private void hideLoading() {
        if (loading != null) loading.setVisibility(View.GONE);
    }

    /**
     * 把海阔视图那份焦点脚本注入当前网页，并补一段焦点样式。
     *
     * <p>只在电视端注入：触屏端没有方向键事件，注入上去只会给页面多挂一份 keydown 与查询，
     * 改变的是它自己的点击语义，得不偿失。
     *
     * <p>{@code tv-generic} 是给 focus.js 看的标记：海阔视图的页面自带 {@code .focusable}/{@code .chips}
     * 这些结构，随便一张网页没有这些类名，可聚焦集合只剩 button/input，方向键等于没有焦点可用。
     * focus.js 看到这个标记就把普通 {@code a[href]} 也算作可聚焦项（见 focus.js 里的同名判断）。
     */
    private void injectTvFocus(WebView view) {
        if (view == null || !com.fongmi.android.tv.utils.Util.isLeanback()) return;
        if (focusJs == null) focusJs = readAsset("hiker-view/focus.js");
        if (android.text.TextUtils.isEmpty(focusJs)) return;
        String css = "a:focus,button:focus,input:focus,textarea:focus,select:focus,[tabindex]:focus{"
                + "outline:none;box-shadow:inset 0 0 0 3px #109d58;background:rgba(16,157,88,.22);}";
        String js = "(function(){var d=document;d.documentElement.classList.add('tv-mode');"
                + "d.documentElement.classList.add('tv-generic');"
                + "var s=d.createElement('style');s.textContent=" + org.json.JSONObject.quote(css) + ";"
                + "(d.head||d.documentElement).appendChild(s);"
                + focusJs
                + "\ntry{HikerFocus.install();HikerFocus.focusFirst();}catch(e){}})()";
        try {
            view.evaluateJavascript(js, null);
        } catch (Throwable ignore) {
        }
    }

    /** 读 assets 里的脚本文本（focus.js 有十几 KB，注入前只读一次）。 */
    private String readAsset(String path) {
        try (java.io.InputStream in = getAssets().open(path)) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toString("UTF-8");
        } catch (Throwable e) {
            return "";
        }
    }

    private static boolean isWebUrl(String url) {
        if (url == null) return false;
        String value = url.trim().toLowerCase(Locale.ROOT);
        return value.startsWith("http://") || value.startsWith("https://");
    }

    private void applyImmersive() {
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); // 玩游戏保持常亮
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Android 11+ / targetSdk 35+：FLAG_FULLSCREEN 已失效，必须用 InsetsController 隐藏系统栏
            try {
                getWindow().setDecorFitsSystemWindows(false);
                android.view.WindowInsetsController c = getWindow().getInsetsController();
                if (c != null) {
                    c.hide(android.view.WindowInsets.Type.statusBars() | android.view.WindowInsets.Type.navigationBars());
                    c.setSystemBarsBehavior(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                }
            } catch (Throwable ignore) {}
        } else {
            try {
                int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
                getWindow().getDecorView().setSystemUiVisibility(flags);
            } catch (Throwable ignore) {}
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                WindowManager.LayoutParams lp = getWindow().getAttributes();
                lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
                getWindow().setAttributes(lp);
            } catch (Throwable ignore) {}
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        // WebView 加载/游戏交互后焦点变化会把系统栏重新拉出来，必须重新隐藏
        if (hasFocus) applyImmersive();
    }

    @Override
    protected void onDestroy() {
        if (webView != null && !renderedGone) {
            webView.loadUrl("about:blank");
            webView.destroy();
        }
        super.onDestroy();
    }
}
