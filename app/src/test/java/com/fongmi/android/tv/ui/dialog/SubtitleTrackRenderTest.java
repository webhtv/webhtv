package com.fongmi.android.tv.ui.dialog;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.fragment.app.FragmentActivity;
import androidx.media3.common.C;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.Track;
import com.fongmi.android.tv.databinding.DialogTrackBinding;
import com.fongmi.android.tv.setting.DanmakuSettingTest;
import com.fongmi.android.tv.ui.adapter.TrackAdapter;
import com.fongmi.android.tv.ui.custom.SpaceItemDecoration;
import com.fongmi.android.tv.utils.Util;

import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.LooperMode;

import java.io.File;
import java.io.FileOutputStream;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = DanmakuSettingTest.TestApp.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class SubtitleTrackRenderTest {

    @Test
    @Config(sdk = 28, application = DanmakuSettingTest.TestApp.class, qualifiers = "zh-rCN-w360dp-h640dp-night-420dpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void captureMobileNarrowTrackAfter() throws Exception {
        Assume.assumeFalse("Mobile screenshot must run in mobile flavor", Util.isLeanback());
        captureTrack("track-mobile-zh-night-after.png", 360, 640, false);
    }

    @Test
    @Config(sdk = 28, application = DanmakuSettingTest.TestApp.class, qualifiers = "zh-rCN-w600dp-h480dp-night-420dpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void captureLeanbackTrackAfter() throws Exception {
        Assume.assumeTrue("Leanback screenshot must run in leanback flavor", Util.isLeanback());
        captureTrack("track-leanback-zh-night-after.png", 600, 480, true);
    }

    private void captureTrack(String fileName, int widthDp, int maxHeightDp, boolean focusContentAction) throws Exception {
        FragmentActivity activity = Robolectric.buildActivity(FragmentActivity.class).create().start().resume().get();
        activity.setTheme(R.style.Theme_App);
        ContextThemeWrapper themed = new ContextThemeWrapper(activity, R.style.Theme_App);
        DialogTrackBinding binding = DialogTrackBinding.inflate(LayoutInflater.from(themed));
        TrackAdapter adapter = new TrackAdapter(item -> {});
        Track off = Track.disabled(C.TRACK_TYPE_TEXT, themed.getString(R.string.play_track_disable_subtitle));
        off.setSelected(false);
        Track primary = new Track(C.TRACK_TYPE_TEXT, "简体中文 · 外挂字幕.srt", "text/srt");
        primary.setSelected(true);
        Track secondary = new Track(C.TRACK_TYPE_TEXT, "English · 双语对照.ass", "text/x-ssa");
        secondary.setSelected(false);
        adapter.replaceAll(List.of(off, primary, secondary));

        binding.recycler.setItemAnimator(null);
        binding.recycler.setHasFixedSize(true);
        binding.recycler.setAdapter(adapter);
        binding.recycler.addItemDecoration(new SpaceItemDecoration(1, 16));
        binding.title.setText(themed.getResources().getStringArray(R.array.select_track)[C.TRACK_TYPE_TEXT - 1]);
        binding.secondary.setVisibility(View.VISIBLE);
        binding.actions.setVisibility(View.VISIBLE);
        binding.content.setVisibility(View.VISIBLE);
        binding.translate.setVisibility(View.VISIBLE);
        binding.search.setVisibility(View.VISIBLE);
        binding.choose.setVisibility(View.VISIBLE);
        binding.subtitle.setVisibility(View.VISIBLE);
        binding.offset.setVisibility(View.VISIBLE);
        binding.recycler.setVisibility(View.VISIBLE);

        FrameLayout container = new FrameLayout(themed);
        container.setBackgroundColor(0xFF0E1117);
        View root = binding.getRoot();
        float density = themed.getResources().getDisplayMetrics().density;
        int widthPx = Math.round(widthDp * density);
        int maxHeightPx = Math.round(maxHeightDp * density);
        container.addView(root, new ViewGroup.LayoutParams(widthPx, ViewGroup.LayoutParams.WRAP_CONTENT));
        activity.setContentView(container);

        root.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(maxHeightPx, View.MeasureSpec.AT_MOST));
        root.layout(0, 0, root.getMeasuredWidth(), root.getMeasuredHeight());

        assertEquals(widthPx, root.getWidth());
        assertTrue(root.getHeight() > 0);
        assertTrue("title must stay spacious on narrow phone", binding.title.getWidth() >= widthPx / 2);
        assertTrue("title must not ellipsize", binding.title.getLayout() != null && binding.title.getLayout().getEllipsisCount(0) == 0);
        assertTrue("content entry must have visible bounds", binding.content.getWidth() > 0 && binding.content.getHeight() > 0);
        assertEquals("translate action visible", View.VISIBLE, binding.translate.getVisibility());
        assertTrue("translate action has visible bounds", binding.translate.getWidth() > 0 && binding.translate.getHeight() > 0);
        assertTrue("all 6 actions fit inside viewport without overflow",
                binding.offset.getRight() <= binding.actions.getWidth() - binding.actions.getPaddingEnd());

        if (focusContentAction) {
            int unfocusedPixel = sampleBorderPixel(binding.content);
            binding.content.setFocusableInTouchMode(true);
            assertTrue("content entry must take TV focus", binding.content.requestFocus());
            int focusedPixel = sampleBorderPixel(binding.content);
            assertNotEquals("TV focus border must visibly change", unfocusedPixel, focusedPixel);
            int translateBorder = sampleBorderPixel(binding.translate);
            binding.translate.setFocusableInTouchMode(true);
            assertTrue("translate must take TV focus", binding.translate.requestFocus());
            assertNotEquals("translate focus border must visibly change", translateBorder, sampleBorderPixel(binding.translate));
        }

        File directory = new File("build/reports/subtitle-ui");
        assertTrue(directory.isDirectory() || directory.mkdirs());
        File output = new File(directory, fileName);
        Bitmap bitmap = Bitmap.createBitmap(root.getWidth(), root.getHeight(), Bitmap.Config.ARGB_8888);
        try {
            Canvas canvas = new Canvas(bitmap);
            canvas.drawColor(0xFF0E1117);
            root.draw(canvas);
            assertEquals(themed.getString(R.string.play_track_secondary_subtitle), binding.secondary.getText().toString());
            Rect label = new Rect();
            binding.secondary.getDrawingRect(label);
            binding.getRoot().offsetDescendantRectToMyCoords(binding.secondary, label);
            label.inset(8, 8);
            int bright = 0;
            for (int y = label.top; y < label.bottom; y++) {
                for (int x = label.left; x < label.right; x++) {
                    if (Color.red(bitmap.getPixel(x, y)) > 180) bright++;
                }
            }
            assertTrue("Secondary label must be visible: " + binding.secondary.getLayout().getLineWidth(0)
                    + "px, bounds=" + label + ", bright=" + bright, bright > 100);
            try (FileOutputStream stream = new FileOutputStream(output)) {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream));
            }
            assertTrue(output.length() > 0);
        } finally {
            bitmap.recycle();
        }
    }

    private static int sampleBorderPixel(View view) {
        Bitmap bitmap = Bitmap.createBitmap(view.getWidth(), view.getHeight(), Bitmap.Config.ARGB_8888);
        try {
            view.draw(new Canvas(bitmap));
            return bitmap.getPixel(view.getWidth() / 2, 1);
        } finally {
            bitmap.recycle();
        }
    }
}
