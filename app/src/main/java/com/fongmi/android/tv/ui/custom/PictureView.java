package com.fongmi.android.tv.ui.custom;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.text.TextUtils;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.DataSource;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.load.engine.GlideException;
import com.bumptech.glide.request.RequestListener;
import com.bumptech.glide.request.target.Target;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.utils.PictureLoader;
import com.fongmi.android.tv.utils.PictureUtil;
import com.fongmi.android.tv.utils.ResUtil;

import java.util.Map;

/**
 * 播放页「预览小窗」里的图片视图。
 *
 * <p>图集线路不走播放器：小窗直接显示当前这张图，点击小窗进全屏看图页（与点小窗进全屏的原有习惯一致）。
 * 这里只负责一张图 + 「第 x / y 张」的角标，翻页与保存交给全屏页。
 */
public class PictureView extends FrameLayout {

    private final ImageView image;
    private final ProgressBar progress;
    private final TextView caption;

    public PictureView(@NonNull Context context) {
        super(context);
        setBackgroundColor(Color.BLACK);
        setClickable(true);

        image = new ImageView(context);
        image.setLayoutParams(new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setBackgroundColor(Color.BLACK);
        addView(image);

        progress = new ProgressBar(context);
        progress.setIndeterminate(true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            progress.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(Color.WHITE));
        }
        LayoutParams progressParams = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        progress.setLayoutParams(progressParams);
        addView(progress);

        caption = new TextView(context);
        caption.setTextSize(13);
        caption.setTextColor(Color.WHITE);
        caption.setIncludeFontPadding(false);
        caption.setBackgroundColor(0x66000000);
        int padH = ResUtil.dp2px(10);
        int padV = ResUtil.dp2px(4);
        caption.setPadding(padH, padV, padH, padV);
        LayoutParams captionParams = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START);
        int margin = ResUtil.dp2px(10);
        captionParams.setMargins(margin, margin, margin, margin);
        caption.setLayoutParams(captionParams);
        addView(caption);
    }

    /** 绑定一张图；index 从 0 起，total 为这条线路的张数。 */
    public void bind(String url, Map<String, String> headers, String name, int index, int total) {
        showLoading();
        caption.setVisibility(VISIBLE);
        caption.setText(describe(name, index, total));
        Glide.with(this).clear(image);
        final int target = Math.max(ResUtil.getScreenWidth(), ResUtil.getScreenHeight());
        PictureLoader.load(url, headers, target, image, new PictureLoader.Callback() {
            @Override
            public void onSuccess(android.graphics.Bitmap bitmap) {
                progress.setVisibility(GONE);
                image.setImageBitmap(bitmap);
                caption.setTextColor(Color.WHITE);
            }

            @Override
            public void onError(String reason) {
                progress.setVisibility(GONE);
                caption.setText(R.string.picture_viewer_error);
            }
        });
    }

    /**
     * 绑定一张「封面」：与 {@link #bind} 同一条取图链路，但不带「第 x / y 张」计数。
     *
     * <p>播放页小窗在小说/漫画线路上显示作品封面时用这个：那是封面不是图集里的一页，
     * 标上页码会让人以为能翻。
     */
    public void bindCover(String url, Map<String, String> headers, String name) {
        showLoading();
        caption.setText(TextUtils.isEmpty(name) ? "" : name);
        caption.setVisibility(TextUtils.isEmpty(name) ? GONE : VISIBLE);
        Glide.with(this).clear(image);
        final int target = Math.max(ResUtil.getScreenWidth(), ResUtil.getScreenHeight());
        PictureLoader.load(url, headers, target, image, new PictureLoader.Callback() {
            @Override
            public void onSuccess(android.graphics.Bitmap bitmap) {
                progress.setVisibility(GONE);
                image.setImageBitmap(bitmap);
            }

            @Override
            public void onError(String reason) {
                progress.setVisibility(GONE);
                // 封面取不到不报错文案：小窗还在下面露着播放器，一行红色英文比没有图更吵。
            }
        });
    }

    private void showLoading() {
        try {
            Glide.with(this).clear(image);
        } catch (Throwable ignored) {
        }
        PictureLoader.cancel(image);
        image.setImageDrawable(null);
        progress.setVisibility(VISIBLE);
        caption.setTextColor(Color.WHITE);
    }

    private String describe(String name, int index, int total) {
        String position = getContext().getString(R.string.picture_viewer_counter, Math.max(index + 1, 1), Math.max(total, 1));
        return TextUtils.isEmpty(name) ? position : name + " · " + position;
    }
}
