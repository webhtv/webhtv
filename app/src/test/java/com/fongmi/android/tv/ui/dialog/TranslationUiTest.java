package com.fongmi.android.tv.ui.dialog;

import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.net.Uri;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.media3.common.MimeTypes;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.DialogTrackTranslationBinding;
import com.fongmi.android.tv.databinding.DialogTranslationServicesBinding;
import com.fongmi.android.tv.player.subtitle.SubtitleSource;
import com.fongmi.android.tv.player.subtitle.SubtitleTranslation;
import com.fongmi.android.tv.setting.DanmakuSettingTest;
import com.fongmi.android.tv.setting.SubtitleTranslationSetting;
import com.fongmi.android.tv.utils.Util;
import com.github.catvod.utils.Prefers;

import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.LooperMode;
import org.robolectric.util.ReflectionHelpers;

import java.io.File;
import java.io.FileOutputStream;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = DanmakuSettingTest.TestApp.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class TranslationUiTest {

    @Before
    public void setUp() {
        Prefers.getPrefers().edit().clear().commit();
        SubtitleTranslationSetting.put(SubtitleTranslationSetting.Service.DEEPL, true, null, "demo-key", null);
        SubtitleTranslationSetting.put(SubtitleTranslationSetting.Service.GOOGLE_GTX, true, null, null, null);
    }

    @Test
    @Config(sdk = 28, application = DanmakuSettingTest.TestApp.class, qualifiers = "zh-rCN-w360dp-h640dp-night-420dpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void captureMobileTranslationDialogs() throws Exception {
        Assume.assumeFalse("Mobile screenshot must run in mobile flavor", Util.isLeanback());
        captureTrackTranslation("track-translation-mobile-zh-night.png", 360, 560, false);
        captureTranslationServices("translation-services-mobile-zh-night.png", 360, 560, false);
    }

    @Test
    @Config(sdk = 28, application = DanmakuSettingTest.TestApp.class, qualifiers = "zh-rCN-w600dp-h480dp-night-420dpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void captureLeanbackTranslationDialogs() throws Exception {
        Assume.assumeTrue("Leanback screenshot must run in leanback flavor", Util.isLeanback());
        captureTrackTranslation("track-translation-leanback-zh-night.png", 420, 480, true);
        captureTranslationServices("translation-services-leanback-zh-night.png", 520, 480, true);
    }

    private void captureTrackTranslation(String fileName, int widthDp, int heightDp, boolean checkTvFocus) throws Exception {
        FragmentActivity activity = Robolectric.buildActivity(FragmentActivity.class).create().start().resume().get();
        activity.setTheme(R.style.Theme_App);
        TrackTranslationTest.FakeTranslationPlayer player = TrackTranslationTest.FakeTranslationPlayer.create();
        player.primary = new SubtitleSource(Uri.parse("file:///tmp/movie.en.srt"), MimeTypes.APPLICATION_SUBRIP, "English · 外挂字幕.srt");
        player.canLivePrimary = true;
        player.canLiveSecondary = true;
        player.wholeRunning = true;
        player.progress = new SubtitleTranslation.Progress(42, 120);
        player.activeService = SubtitleTranslationSetting.Service.DEEPL;
        player.lastTrack = new SubtitleTranslation.TranslatedTrack(new File("/tmp/movie.zh.srt"), MimeTypes.APPLICATION_SUBRIP, "English [zh-CN]", "zh-CN");

        Fragment sheet = Util.isLeanback()
                ? new TrackTranslationDialog.SideSheet(player, false)
                : new TrackTranslationDialog.BottomSheet(player, false);
        if (sheet instanceof TrackTranslationDialog.BottomSheet bs) bs.setShowsDialog(false);
        if (sheet instanceof TrackTranslationDialog.SideSheet ss) ss.setShowsDialog(false);
        activity.getSupportFragmentManager().beginTransaction().add(sheet, "capture-track-translation").commitNow();
        DialogTrackTranslationBinding binding = ReflectionHelpers.getField(sheet, "binding");
        View root = binding.getRoot();
        if (root.getParent() instanceof ViewGroup parent) parent.removeView(root);
        View focusTarget = checkTvFocus ? binding.wholeActions.getChildAt(0) : null;
        renderAndSave(activity, new ContextThemeWrapper(activity, R.style.Theme_App), root, fileName, widthDp, heightDp, focusTarget);
    }

    private void captureTranslationServices(String fileName, int widthDp, int heightDp, boolean checkTvFocus) throws Exception {
        FragmentActivity activity = Robolectric.buildActivity(FragmentActivity.class).create().start().resume().get();
        activity.setTheme(R.style.Theme_App);
        TranslationServicesDialog dialog = new TranslationServicesDialog();
        dialog.setShowsDialog(false);
        activity.getSupportFragmentManager().beginTransaction().add(dialog, "capture-services").commitNow();
        DialogTranslationServicesBinding binding = ReflectionHelpers.getField(dialog, "binding");
        View root = binding.getRoot();
        if (root.getParent() instanceof ViewGroup parent) parent.removeView(root);
        View focusTarget = checkTvFocus && binding.services.getChildCount() > 0 ? binding.services.getChildAt(0).findViewById(R.id.serviceItem) : null;
        renderAndSave(activity, new ContextThemeWrapper(activity, R.style.Theme_App), root, fileName, widthDp, heightDp, focusTarget);
    }

    private void renderAndSave(FragmentActivity activity, ContextThemeWrapper themed, View root, String fileName, int widthDp, int heightDp, View focusTarget) throws Exception {
        FrameLayout container = new FrameLayout(themed);
        container.setBackgroundColor(0xFF0E1117);
        float density = themed.getResources().getDisplayMetrics().density;
        int widthPx = Math.round(widthDp * density);
        int heightPx = Math.round(heightDp * density);
        container.addView(root, new ViewGroup.LayoutParams(widthPx, ViewGroup.LayoutParams.WRAP_CONTENT));
        activity.setContentView(container);
        root.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.AT_MOST));
        root.layout(0, 0, root.getMeasuredWidth(), root.getMeasuredHeight());
        assertTrue(root.getWidth() > 0 && root.getHeight() > 0);
        if (focusTarget != null) {
            int unfocused = sampleBorderPixel(focusTarget);
            focusTarget.setFocusableInTouchMode(true);
            assertTrue("TV focus target must take focus", focusTarget.requestFocus());
            int focused = sampleBorderPixel(focusTarget);
            assertNotEquals("TV focus stroke must visibly change", unfocused, focused);
        }
        File directory = new File("build/reports/subtitle-ui");
        assertTrue(directory.isDirectory() || directory.mkdirs());
        File output = new File(directory, fileName);
        Bitmap bitmap = Bitmap.createBitmap(root.getWidth(), root.getHeight(), Bitmap.Config.ARGB_8888);
        try {
            Canvas canvas = new Canvas(bitmap);
            canvas.drawColor(0xFF0E1117);
            root.draw(canvas);
            try (FileOutputStream out = new FileOutputStream(output)) {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out));
            }
        } finally {
            bitmap.recycle();
        }
        assertTrue(output.isFile() && output.length() > 0);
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
