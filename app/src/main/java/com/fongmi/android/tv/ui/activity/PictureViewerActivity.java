package com.fongmi.android.tv.ui.activity;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.DataSource;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.load.engine.GlideException;
import com.bumptech.glide.request.RequestListener;
import com.bumptech.glide.request.target.Target;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.utils.KeyUtil;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.ui.custom.ZoomImageView;
import com.fongmi.android.tv.utils.PictureLoader;
import com.fongmi.android.tv.utils.PictureUtil;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.TmdbImageSaver;
import com.fongmi.android.tv.utils.Util;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 图集浏览页（mobile / leanback 共用，位于 main source set）。
 *
 * <p>为什么要有它：一条「图集」线路的每一集其实是一张图（{@code 图1..图N} → jpg 地址），
 * 交给播放器就会变成「N 集、每集 15 秒」的剧：加载圈、进度条、网速、「准备播放：图1」、
 * 「已经是最后一集了」全都串味。这里把图片接管成真正的看图页。
 *
 * <p>交互对齐 TMDB 图集（{@code PhotoViewerDialog}）：全屏、左右翻、点击显隐控制栏、保存、旋转；
 * 电视端左右方向键翻图、上键聚焦保存、返回退出。
 *
 * <p>退出后回到详情页：图集与视频线路常在同一源里，看完还要回去挑别的线路，
 * 所以它只做播放页小窗的「全屏」，不结束播放页本身。
 */
public class PictureViewerActivity extends AppCompatActivity {

    private static final String EXTRA_SITE_KEY = "picture_site_key";
    private static final String EXTRA_FLAG = "picture_flag";
    private static final String EXTRA_TITLE = "picture_title";
    private static final String EXTRA_INDEX = "picture_index";
    private static final String EXTRA_URL = "picture_url";
    private static final String EXTRA_HEADERS = "picture_headers";
    private static final String EXTRA_EPISODES_KEY = "picture_episodes_key";

    private static final String PREFIX = "webhtv_pic_";

    private static final int IDLE = 0;
    private static final int LOADING = 1;
    private static final int READY = 2;
    private static final int FAILED = 3;

    /** Intent 不能带大对象，章节表走静态缓存（对齐 AudioActivity 的做法）。 */
    private static final Map<String, ArrayList<Episode>> CACHE = new LinkedHashMap<>();

    private final List<Page> pages = new ArrayList<>();
    private final Set<Integer> inFlight = new HashSet<>();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable hideBarRunnable = () -> setBarVisible(false);

    private ExecutorService executor;
    private static final long DOUBLE_KEY_WINDOW = 400;
    private long lastCenterKeyAt;
    private ViewPager2 pager;
    private PageAdapter adapter;
    private TextView counter;
    private LinearLayout bar;
    private TextView barSave;

    private String siteKey = "";
    private String flag = "";
    private String title = "";
    private int current;

    /** 「上次看到第几张」：退出后播放页接着看同一张，再次进入也从这一张开始。 */
    private static final java.util.Map<String, Integer> LAST_INDEX = new java.util.HashMap<>();

    private String viewerKey() {
        return (siteKey == null ? "" : siteKey) + "|" + (flag == null ? "" : flag) + "|" + (title == null ? "" : title);
    }

    /** 这本书上次看到第几张；没有记录返回 -1。 */
    public static int rememberedIndex(String siteKey, String flag, String title) {
        String key = (siteKey == null ? "" : siteKey) + "|" + (flag == null ? "" : flag) + "|" + (title == null ? "" : title);
        synchronized (LAST_INDEX) {
            Integer value = LAST_INDEX.get(key);
            return value == null ? -1 : value;
        }
    }

    private static class Page {

        private final Episode episode;
        private int state = IDLE;
        private String url = "";
        private Map<String, String> headers;

        private Page(Episode episode) {
            this.episode = episode;
        }
    }

    public static void start(Activity activity, String siteKey, String flag, String title, List<Episode> episodes, int index, String url, Map<String, String> headers) {
        if (activity == null || episodes == null || episodes.isEmpty()) return;
        int start = index < 0 || index >= episodes.size() ? 0 : index;
        Intent intent = new Intent(activity, PictureViewerActivity.class);
        intent.putExtra(EXTRA_SITE_KEY, siteKey == null ? "" : siteKey);
        intent.putExtra(EXTRA_FLAG, flag == null ? "" : flag);
        intent.putExtra(EXTRA_TITLE, title == null ? "" : title);
        intent.putExtra(EXTRA_INDEX, start);
        intent.putExtra(EXTRA_URL, PictureUtil.stripHeaders(url));
        if (headers != null && !headers.isEmpty()) intent.putExtra(EXTRA_HEADERS, new HashMap<>(headers));
        intent.putExtra(EXTRA_EPISODES_KEY, cache(episodes));
        activity.startActivity(intent);
    }

    private static synchronized String cache(List<Episode> episodes) {
        String key = "picture_" + System.nanoTime();
        CACHE.put(key, new ArrayList<>(episodes));
        while (CACHE.size() > 4) {
            String first = CACHE.keySet().iterator().next();
            CACHE.remove(first);
        }
        return key;
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        readIntent();
        if (pages.isEmpty()) {
            finish();
            return;
        }
        executor = Executors.newSingleThreadExecutor();
        initWindow();
        setContentView(buildRoot());
        updateCounter(current);
        ensure(current, false);
        preloadNearby(current);
    }

    private void readIntent() {
        Intent intent = getIntent();
        siteKey = intent.getStringExtra(EXTRA_SITE_KEY);
        flag = intent.getStringExtra(EXTRA_FLAG);
        title = intent.getStringExtra(EXTRA_TITLE);
        siteKey = siteKey == null ? "" : siteKey;
        flag = flag == null ? "" : flag;
        title = title == null ? "" : title;
        ArrayList<Episode> episodes = null;
        String cacheKey = intent.getStringExtra(EXTRA_EPISODES_KEY);
        if (cacheKey != null) synchronized (PictureViewerActivity.class) { episodes = CACHE.get(cacheKey); }
        if (episodes == null || episodes.isEmpty()) return;
        for (Episode episode : episodes) pages.add(new Page(episode));
        current = Math.max(0, Math.min(intent.getIntExtra(EXTRA_INDEX, 0), pages.size() - 1));
        Page page = pages.get(current);
        page.url = PictureUtil.stripHeaders(intent.getStringExtra(EXTRA_URL));
        page.state = PictureUtil.isPictureUrl(page.url) ? READY : IDLE;
        @SuppressWarnings("unchecked") Map<String, String> headers = (Map<String, String>) intent.getSerializableExtra(EXTRA_HEADERS);
        page.headers = merge(page.episode == null ? "" : page.episode.getUrl(), headers);
    }

    private Map<String, String> merge(String inlineUrl, Map<String, String> headers) {
        Map<String, String> result = PictureUtil.inlineHeaders(inlineUrl);
        if (headers != null) for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (!TextUtils.isEmpty(entry.getKey()) && entry.getValue() != null) result.put(entry.getKey(), entry.getValue());
        }
        return result;
    }

    private void initWindow() {
        getWindow().setBackgroundDrawableResource(android.R.color.black);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    private View buildRoot() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        pager = new ViewPager2(this);
        pager.setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        pager.setBackgroundColor(Color.BLACK);
        adapter = new PageAdapter();
        pager.setAdapter(adapter);
        pager.setOffscreenPageLimit(1);
        pager.setOrientation(ViewPager2.ORIENTATION_VERTICAL);
        pager.setCurrentItem(current, false);
        pager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageSelected(int position) {
                current = position;
                updateCounter(position);
                ensure(position, false);
                preloadNearby(position);
            }
        });
        root.addView(pager);
        bar = buildBar();
        bar.setVisibility(View.GONE);
        root.addView(bar);
        root.addView(buildCounter());
        return root;
    }

    private LinearLayout buildBar() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        layout.setBackgroundColor(0x99000000);
        int padH = ResUtil.dp2px(18);
        int padV = ResUtil.dp2px(8);
        layout.setPadding(padH, padV, padH, padV);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP);
        layout.setLayoutParams(params);

        TextView label = new TextView(this);
        label.setText(title);
        label.setTextSize(16);
        label.setTextColor(Color.WHITE);
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.END);
        label.setIncludeFontPadding(false);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        label.setLayoutParams(labelParams);
        layout.addView(label);

        if (!Util.isLeanback()) layout.addView(buildAction(R.string.detail_image_rotate, v -> toggleOrientation()));
        barSave = buildAction(R.string.detail_image_save, v -> saveCurrent());
        layout.addView(barSave);
        if (Util.isLeanback()) {
            barSave.setFocusable(true);
            barSave.setFocusableInTouchMode(true);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) barSave.setDefaultFocusHighlightEnabled(false);
        }
        return layout;
    }

    /** 页码常驻显示，只有工具栏按钮跟着点屏幕显隐。 */
    private TextView buildCounter() {
        counter = new TextView(this);
        counter.setTextSize(14);
        counter.setTextColor(Color.WHITE);
        counter.setIncludeFontPadding(false);
        int padH = ResUtil.dp2px(10);
        int padV = ResUtil.dp2px(4);
        counter.setPadding(padH, padV, padH, padV);
        counter.setBackgroundColor(0x66000000);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.START);
        int margin = ResUtil.dp2px(10);
        params.setMargins(margin, margin, margin, margin);
        counter.setLayoutParams(params);
        return counter;
    }

    private TextView buildAction(int textRes, View.OnClickListener listener) {
        TextView view = new TextView(this);
        view.setText(textRes);
        view.setTextSize(16);
        view.setTextColor(Color.WHITE);
        view.setGravity(Gravity.CENTER);
        view.setIncludeFontPadding(false);
        int padH = ResUtil.dp2px(16);
        int padV = ResUtil.dp2px(8);
        view.setPadding(padH, padV, padH, padV);
        view.setBackgroundResource(R.drawable.selector_photo_viewer_save);
        view.setOnClickListener(listener);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        int margin = ResUtil.dp2px(6);
        params.setMargins(margin, 0, 0, 0);
        view.setLayoutParams(params);
        return view;
    }

    private void setBarVisible(boolean visible) {
        if (bar == null) return;
        bar.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    /** 工具栏跟控制栏一样：默认不显示，点一下才出来，过几秒自己收回去。 */
    private void toggleBar() {
        if (bar == null) return;
        handler.removeCallbacks(hideBarRunnable);
        boolean show = bar.getVisibility() != View.VISIBLE;
        setBarVisible(show);
        if (show && !Util.isLeanback()) handler.postDelayed(hideBarRunnable, 4000);
        if (!show && Util.isLeanback() && pager != null) pager.requestFocus();
    }

    /**
     * 电视端没有触摸，双击缩放用遥控器「双击 OK」：两次 OK 间隔在 400ms 内即视为双击，
     * 在放大与整图之间切换；单击 OK 仍然走 pager 的默认处理（不出工具栏，保持原行为）。
     */
    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
            long now = SystemClock.uptimeMillis();
            if (now - lastCenterKeyAt <= DOUBLE_KEY_WINDOW) {
                lastCenterKeyAt = 0;
                ZoomImageView image = currentZoomImage();
                if (image != null) {
                    image.toggleZoom();
                    return true;
                }
            }
            lastCenterKeyAt = now;
        }
        return super.onKeyDown(keyCode, event);
    }

    private ZoomImageView currentZoomImage() {
        if (pager == null || pager.getChildCount() == 0) return null;
        View child = pager.getChildAt(0);
        if (!(child instanceof RecyclerView)) return null;
        RecyclerView.ViewHolder holder = ((RecyclerView) child).findViewHolderForAdapterPosition(current);
        return holder instanceof PageHolder ? ((PageHolder) holder).image : null;
    }

    /** 电视端把焦点交给保存按钮时也要把工具栏亮出来。 */
    private void showBar() {
        if (bar == null) return;
        handler.removeCallbacks(hideBarRunnable);
        setBarVisible(true);
    }

    private void updateCounter(int position) {
        synchronized (LAST_INDEX) {
            LAST_INDEX.put(viewerKey(), position);
        }
        if (counter == null) return;
        counter.setText(getString(R.string.picture_viewer_counter, position + 1, pages.size()));
    }

    /** 解析第 index 张图：play_url 本身是图片就直接用，否则问一次 playerContent。 */
    private void ensure(int index, boolean force) {
        if (index < 0 || index >= pages.size() || executor == null) return;
        Page page = pages.get(index);
        if (!force && (page.state == READY || page.state == LOADING)) return;
        if (inFlight.contains(index)) return;
        String direct = page.episode == null ? "" : PictureUtil.stripHeaders(page.episode.getUrl());
        if (PictureUtil.isPictureUrl(direct)) {
            page.url = direct;
            page.headers = PictureUtil.inlineHeaders(page.episode.getUrl());
            page.state = READY;
            refresh(index);
            preload(index);
            return;
        }
        page.state = LOADING;
        refresh(index);
        inFlight.add(index);
        String episodeUrl = page.episode == null ? "" : page.episode.getUrl();
        executor.submit(() -> {
            Result result = null;
            try {
                result = SiteApi.playerContent(siteKey, flag, episodeUrl);
            } catch (Throwable ignored) {
            }
            final String url = result == null ? "" : PictureUtil.stripHeaders(result.getUrl().v());
            final Map<String, String> headers = result == null ? new HashMap<>() : merge(episodeUrl, result.getHeader());
            final boolean ok = PictureUtil.isPictureUrl(url);
            handler.post(() -> {
                inFlight.remove(index);
                if (isFinishing() || isDestroyed() || index >= pages.size()) return;
                Page target = pages.get(index);
                if (ok) {
                    target.url = url;
                    target.headers = headers;
                    target.state = READY;
                } else {
                    target.state = FAILED;
                }
                refresh(index);
                if (ok) preload(index);
            });
        });
    }

    private void refresh(int index) {
        if (adapter == null || index < 0 || index >= pages.size()) return;
        // 不要在 onBindViewHolder 里同步 notify（会触发 RecyclerView 布局期内更新），统一转主线程排一次
        handler.post(() -> {
            if (adapter == null || isFinishing() || isDestroyed() || index >= pages.size()) return;
            adapter.notifyItemChanged(index);
        });
    }

    private void preloadNearby(int position) {
        // 预载后两张：单张还要十几秒，只备一张等于用户一翻页就得等。
        // 再多就没意义了——队列是顺序的，堆太多只会让退出后的尾巴更长。
        preload(position + 1);
        preload(position + 2);
    }

    private void preload(int index) {
        if (index < 0 || index >= pages.size()) return;
        Page page = pages.get(index);
        if (page.state != READY) {
            ensure(index, false);
            return;
        }
        if (TextUtils.isEmpty(page.url)) return;
        PictureLoader.load(this, page.url, page.headers, targetDim(), null, null);
    }

    private int targetDim() {
        return Math.max(getResources().getDisplayMetrics().widthPixels, getResources().getDisplayMetrics().heightPixels);
    }

    private Object model(Page page) {
        return PictureUtil.glideModel(page.url, page.headers);
    }

    private void move(int delta) {
        if (pager == null) return;
        int target = current + delta;
        if (target < 0 || target >= pages.size()) return;
        pager.setCurrentItem(target, true);
    }

    private void saveCurrent() {
        if (current < 0 || current >= pages.size()) return;
        Page page = pages.get(current);
        if (page.state != READY || TextUtils.isEmpty(page.url)) {
            Notify.show(R.string.picture_viewer_error);
            return;
        }
        Notify.show(R.string.detail_image_saving);
        TmdbImageSaver.save(this, page.url, page.headers, PREFIX, new TmdbImageSaver.Callback() {
            @Override
            public void success(String name) {
                Notify.show(getString(R.string.detail_image_save_success, name));
            }

            @Override
            public void error(String message) {
                String prefix = getString(R.string.detail_image_save_failed);
                Notify.show(TextUtils.isEmpty(message) || prefix.equals(message) ? prefix : prefix + "\n" + message);
            }
        });
    }

    private void toggleOrientation() {
        int actual = getResources().getConfiguration().orientation;
        if (actual == Configuration.ORIENTATION_PORTRAIT) setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
        else setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (Util.isLeanback() && KeyUtil.isActionDown(event) && !pages.isEmpty()) {
            if (KeyUtil.isUpKey(event)) {
                if (bar != null && bar.hasFocus()) return super.dispatchKeyEvent(event);
                move(-1);
                return true;
            }
            if (KeyUtil.isDownKey(event)) {
                if (bar != null && bar.hasFocus()) {
                    if (pager != null) pager.requestFocus();
                    return true;
                }
                move(1);
                return true;
            }
            if (KeyUtil.isLeftKey(event)) {
                showBar();
                if (barSave != null) barSave.requestFocus();
                return true;
            }
            if (KeyUtil.isEnterKey(event) && (bar == null || !bar.hasFocus())) {
                toggleBar();
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(hideBarRunnable);
        if (executor != null) executor.shutdownNow();
        // 断开本页名下的在途图片连接：否则退出后排队中的预载还在跑，日志一直刷 image ok/fail
        PictureLoader.cancelOwner(this);
        super.onDestroy();
    }

    private Object getOwner() {
        return this;
    }

    private class PageAdapter extends RecyclerView.Adapter<PageHolder> {

        @NonNull
        @Override
        public PageHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            FrameLayout cell = new FrameLayout(parent.getContext());
            cell.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            cell.setBackgroundColor(Color.BLACK);

            ZoomImageView image = new ZoomImageView(parent.getContext());
            image.setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            image.setBackgroundColor(Color.BLACK);
            image.setOnTap(PictureViewerActivity.this::toggleBar);
            cell.addView(image);

            ProgressBar progress = new ProgressBar(parent.getContext());
            progress.setIndeterminate(true);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) progress.setIndeterminateTintList(ColorStateList.valueOf(Color.WHITE));
            FrameLayout.LayoutParams progressParams = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
            progress.setLayoutParams(progressParams);
            cell.addView(progress);

            TextView error = new TextView(parent.getContext());
            error.setTextSize(15);
            error.setTextColor(Color.WHITE);
            error.setGravity(Gravity.CENTER);
            FrameLayout.LayoutParams errorParams = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
            error.setLayoutParams(errorParams);
            error.setVisibility(View.GONE);
            cell.addView(error);

            return new PageHolder(cell, image, progress, error);
        }

        @Override
        public void onBindViewHolder(@NonNull PageHolder holder, int position) {
            Page page = pages.get(position);
            PictureLoader.cancel(holder.image);
            holder.image.reset();
            holder.image.setImageDrawable(null);
            holder.error.setVisibility(View.GONE);
            holder.progress.setVisibility(View.VISIBLE);
            if (page.state == FAILED) {
                showError(holder);
                return;
            }
            if (page.state == IDLE) ensure(position, false);
            if (page.state == READY) {
                bindImage(holder, page);
                return;
            }
        }

        @Override
        public int getItemCount() {
            return pages.size();
        }

        private void showError(PageHolder holder) {
            holder.progress.setVisibility(View.GONE);
            holder.error.setText(R.string.picture_viewer_error);
            holder.error.setVisibility(View.VISIBLE);
            holder.error.setOnClickListener(v -> {
                int index = current;
                if (index < 0 || index >= pages.size()) return;
                ensure(index, true);
            });
        }

        private void bindImage(PageHolder holder, Page page) {
            holder.error.setVisibility(View.GONE);
            holder.progress.setVisibility(View.VISIBLE);
            PictureLoader.load(getOwner(), page.url, page.headers, targetDim(), holder.image, new PictureLoader.Callback() {
                @Override
                public void onSuccess(android.graphics.Bitmap bitmap) {
                    holder.progress.setVisibility(View.GONE);
                    holder.image.setImageBitmap(bitmap);
                    page.state = READY;
                }

                @Override
                public void onError(String reason) {
                    holder.progress.setVisibility(View.GONE);
                    page.state = FAILED;
                    showError(holder);
                }
            });
        }
    }

    private static class PageHolder extends RecyclerView.ViewHolder {

        private final ZoomImageView image;
        private final ProgressBar progress;
        private final TextView error;

        private PageHolder(@NonNull View itemView, ZoomImageView image, ProgressBar progress, TextView error) {
            super(itemView);
            this.image = image;
            this.progress = progress;
            this.error = error;
        }
    }
}
